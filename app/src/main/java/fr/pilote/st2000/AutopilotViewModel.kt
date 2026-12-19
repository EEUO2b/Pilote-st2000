package fr.pilote.st2000

import android.app.Application
import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.IOException
import java.io.InputStream
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.net.SocketAddress
import java.net.SocketTimeoutException
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import kotlin.math.roundToInt

enum class Link { CONNECTING, CONNECTED, DISCONNECTED }

enum class Protocol { TCP, UDP }

data class UiState(
    val host: String,
    val port: Int,
    val protocol: Protocol,
    /** Port local d'écoute, utilisé seulement en UDP. */
    val listenPort: Int,
    /** Liaison entièrement en binaire NMEA 2000 / SeaTalkNG (trames CAN brutes des deux côtés). */
    val nmea2000: Boolean = false,
    val link: Link = Link.DISCONNECTED,
    val frame: PilotFrame? = null,
    val lastFrameAt: Long = 0L,
    val lastRx: String = "",
    val lastTx: String = "",
    val error: String? = null,
    /** Mode démo : données simulées, aucune liaison réelle avec une passerelle. */
    val demo: Boolean = false,
    /** Meilleur cap disponible (compas du pilote ou NMEA) et son origine. */
    val compass: Int? = null,
    val compassKind: CompassKind = CompassKind.PILOT,
    val compassAt: Long = 0L,
    /** Route et vitesse fond issues du GPS (phrases NMEA RMC / VTG). */
    val gps: GpsData? = null,
    /** Vent apparent (phrases NMEA MWV/VWR, ou datagrammes SeaTalk 10/11 en secours). */
    val windApparent: WindData? = null,
    /** Vent réel : reçu directement (NMEA MWV/VWT) si la passerelle le fournit, sinon calculé. */
    val windTrue: WindData? = null,
    /** Température de l'eau en °C (phrase NMEA MTW). */
    val waterTemp: Double? = null,
    val waterTempAt: Long = 0L,
)

class AutopilotViewModel(app: Application) : AndroidViewModel(app) {

    private val prefs = app.getSharedPreferences("gateway", Context.MODE_PRIVATE)

    private val _ui = MutableStateFlow(loadState())
    val ui: StateFlow<UiState> = _ui

    private val _theme = MutableStateFlow(loadTheme())
    val themeMode: StateFlow<ThemeMode> = _theme

    /** Affichage des messages de diagnostic (dernier envoi, état du pilote non partagé) sur l'écran principal. */
    private val _showLogs = MutableStateFlow(prefs.getBoolean("showLogs", true))
    val showLogs: StateFlow<Boolean> = _showLogs

    /** Affichage de la boussole (sinon le cap s'affiche en grands chiffres) et sa taille relative (1,0 = normale). */
    private val _showCompass = MutableStateFlow(prefs.getBoolean("showCompass", true))
    val showCompass: StateFlow<Boolean> = _showCompass
    private val _compassScale = MutableStateFlow(prefs.getFloat("compassScale", 1f).coerceIn(0.5f, 1.4f))
    val compassScale: StateFlow<Float> = _compassScale

    /** Taille de tout le bloc d'instruments (boussole, cap, vitesse, légende) : 1,0 = normale. */
    private val _blockScale = MutableStateFlow(prefs.getFloat("blockScale", 1f).coerceIn(0.7f, 1.5f))
    val blockScale: StateFlow<Float> = _blockScale

    /**
     * Option développeur (désactivée par défaut) : permet de faire glisser le bloc principal pour
     * remplacer la boussole par la rose des vents et la vitesse du bateau. N'affecte pas l'écran
     * principal par défaut.
     */
    private val _devWindSwipe = MutableStateFlow(prefs.getBoolean("devWindSwipe", false))
    val devWindSwipe: StateFlow<Boolean> = _devWindSwipe

    /** Option développeur (désactivée par défaut) : boutons de virement de bord à l'écran principal. */
    private val _devTackButtons = MutableStateFlow(prefs.getBoolean("devTackButtons", false))
    val devTackButtons: StateFlow<Boolean> = _devTackButtons

    /** Synchronisation avec une montre Garmin (PiloteWatch), désactivée par défaut. Voir GarminBridge.kt. */
    private val garminBridge = GarminBridge(
        app = app,
        onCommand = { cmd -> send(cmd) },
        onTack = { toPort -> tack(toPort) },
    )
    val garminStatus: StateFlow<GarminStatus> = garminBridge.status
    private val _garminEnabled = MutableStateFlow(prefs.getBoolean("garminEnabled", false))
    val garminEnabled: StateFlow<Boolean> = _garminEnabled

    /**
     * Mode permanent (Réglages → Développeur), désactivé par défaut : démarre/arrête
     * PilotForegroundService, qui garde cette même instance de ViewModel (donc la connexion à la
     * passerelle et le pont Garmin) active même l'appli fermée, avec une notification visible en
     * permanence — contrainte Android pour tout service de premier plan, pas un choix de présentation.
     */
    private val _permanentMode = MutableStateFlow(prefs.getBoolean("permanentMode", false))
    val permanentMode: StateFlow<Boolean> = _permanentMode

    /**
     * Mode démo (Réglages → Configuration) : simule une passerelle complète — pilote ST2000,
     * GPS, anémomètre, sonde de température — sans bateau. Les trames sont injectées comme si
     * elles venaient d'une vraie passerelle (via handleLine), donc tout le reste fonctionne à
     * l'identique : écran, journal des trames, montre Garmin. Les commandes modifient l'état
     * simulé au lieu d'être envoyées sur le bus.
     */
    private val _demo = MutableStateFlow(prefs.getBoolean("demo", false))
    val demo: StateFlow<Boolean> = _demo
    private val demoSimulator = DemoSimulator { line -> handleLine(line) }

    /** Source de la vitesse et de la route fond : trames NMEA de la passerelle ou GPS interne du téléphone. */
    private val _gpsSource = MutableStateFlow(loadGpsSource())
    val gpsSource: StateFlow<GpsSource> = _gpsSource

    /**
     * Option « Activer le NMEA 2000 / SeaTalkNG » (Réglages → Configuration), désactivée par
     * défaut : la liaison entière passe en binaire NMEA 2000 pour un pilote Raymarine
     * Evolution (ACU-200) qui ne comprend pas le SeaTalk1 — envoi des commandes en PGN 126208
     * et réception de trames CAN brutes de 12 octets (fast-packet réassemblés, PGN 127250 cap,
     * 130306 vent, 128259 vitesse ; voir Nmea2000.kt). La passerelle doit relayer les trames
     * N2K brutes dans les deux sens (mode raw). Changement pris en compte par reconnexion.
     */
    private val _nmea2000 = MutableStateFlow(prefs.getBoolean("nmea2000", false))
    val nmea2000: StateFlow<Boolean> = _nmea2000

    fun setNmea2000(enabled: Boolean) {
        prefs.edit().putBoolean("nmea2000", enabled).apply()
        _nmea2000.value = enabled
        _ui.update { it.copy(nmea2000 = enabled) }
        connect()
        if (enabled) sendBoatConfig()
    }

    /**
     * Réglage du bateau pour l'ACU-200 (Réglages → Configuration, section NMEA 2000) : type de
     * coque et type de drive, persistés et envoyés comme commandes de configuration (PGN 126720,
     * id 0x6C — voir Nmea2000Codec.configFrames) quand le mode NMEA 2000 est actif.
     */
    private val _hullType = MutableStateFlow(prefs.getInt("hullType", -1))
    val hullType: StateFlow<Int> = _hullType
    private val _driveType = MutableStateFlow(prefs.getInt("driveType", -1))
    val driveType: StateFlow<Int> = _driveType

    fun setHullType(code: Int) {
        prefs.edit().putInt("hullType", code).apply()
        _hullType.value = code
        if (_nmea2000.value) transmitN2k("Type de coque", Nmea2000Codec.configFrames(Nmea2000Codec.CMD_HULL_TYPE, code))
    }

    fun setDriveType(code: Int) {
        prefs.edit().putInt("driveType", code).apply()
        _driveType.value = code
        if (_nmea2000.value) transmitN2k("Type de barre", Nmea2000Codec.configFrames(Nmea2000Codec.CMD_DRIVE_TYPE, code))
    }

    /** Renvoie la configuration bateau mémorisée à l'ACU-200 (activation du mode N2K, reconnexion). */
    private fun sendBoatConfig() {
        val h = _hullType.value
        if (h >= 0) transmitN2k("Type de coque", Nmea2000Codec.configFrames(Nmea2000Codec.CMD_HULL_TYPE, h))
        val d = _driveType.value
        if (d >= 0) transmitN2k("Type de barre", Nmea2000Codec.configFrames(Nmea2000Codec.CMD_DRIVE_TYPE, d))
    }

    private val phoneGps = PhoneGps(app) { gps -> _ui.update { it.copy(gps = gps) } }
    private val _locationGranted = MutableStateFlow(phoneGps.hasPermission())
    val locationGranted: StateFlow<Boolean> = _locationGranted
    private var foreground = false

    // Fragments du vent apparent reçus séparément en SeaTalk brut (datagramme 10 = angle, 11 = vitesse),
    // à combiner. Non utilisés si la passerelle traduit déjà le vent en phrases NMEA (MWV/VWR).
    private var stalkWindAngle: Double? = null
    private var stalkWindSpeed: Double? = null

    // Journal de diagnostic : dernière trame reçue de chaque type, et dernières commandes envoyées.
    private val rxByType = LinkedHashMap<String, String>()
    private var lastRxEmit = 0L
    private val _rxTypes = MutableStateFlow<Map<String, String>>(emptyMap())
    val rxTypes: StateFlow<Map<String, String>> = _rxTypes
    private val _txLog = MutableStateFlow<List<String>>(emptyList())
    val txLog: StateFlow<List<String>> = _txLog

    private var job: Job? = null

    /** Reassembly des fast-packet N2K reçus (une seule liaison à la fois, donc un seul flux). */
    private val n2kReassembler = FastPacketReassembler()

    /** Dernier état pilote connu reçu en N2K (les PGN 65379/65359/65360/126720/127245 sont partiels). */
    private var n2kPilot = N2kPilotUpdate()

    @Volatile
    private var tcpSocket: Socket? = null

    @Volatile
    private var udpSocket: DatagramSocket? = null

    /** Fonction d'envoi de la liaison active (TCP ou UDP), null si aucune liaison. */
    @Volatile
    private var sender: ((ByteArray) -> Unit)? = null
    private val writeLock = Any()

    init {
        connect()
        if (_garminEnabled.value) {
            garminBridge.setEnabled(true)
        }
        if (_permanentMode.value) {
            PilotForegroundService.start(getApplication<Application>())
        }
    }

    private fun loadState(): UiState {
        val port = prefs.getInt("port", DEFAULT_PORT)
        val protocol = runCatching { Protocol.valueOf(prefs.getString("protocol", "TCP") ?: "TCP") }
            .getOrDefault(Protocol.TCP)
        return UiState(
            host = prefs.getString("host", DEFAULT_HOST) ?: DEFAULT_HOST,
            port = port,
            protocol = protocol,
            listenPort = prefs.getInt("listenPort", port),
            nmea2000 = prefs.getBoolean("nmea2000", false),
        )
    }

    private fun loadTheme(): ThemeMode =
        runCatching { ThemeMode.valueOf(prefs.getString("theme", "SYSTEM") ?: "SYSTEM") }
            .getOrDefault(ThemeMode.SYSTEM)

    fun setShowCompass(show: Boolean) {
        prefs.edit().putBoolean("showCompass", show).apply()
        _showCompass.value = show
    }

    private fun loadGpsSource(): GpsSource =
        runCatching { GpsSource.valueOf(prefs.getString("gpsSource", "NMEA") ?: "NMEA") }
            .getOrDefault(GpsSource.NMEA)

    fun setGpsSource(source: GpsSource) {
        prefs.edit().putString("gpsSource", source.name).apply()
        _gpsSource.value = source
        _ui.update { it.copy(gps = null) }
        refreshPhoneGps()
    }

    /** Appelé quand l'appli passe au premier plan ou en arrière-plan : le GPS du téléphone ne tourne qu'au premier plan. */
    fun setForeground(isForeground: Boolean) {
        foreground = isForeground
        refreshPhoneGps()
    }

    /** Démarre ou arrête le GPS du téléphone selon la source choisie, l'autorisation et l'état de l'appli. */
    fun refreshPhoneGps() {
        _locationGranted.value = phoneGps.hasPermission()
        if (foreground && _gpsSource.value == GpsSource.PHONE) phoneGps.start() else phoneGps.stop()
    }

    fun setBlockScale(scale: Float) {
        val v = scale.coerceIn(0.7f, 1.5f)
        prefs.edit().putFloat("blockScale", v).apply()
        _blockScale.value = v
    }

    fun setCompassScale(scale: Float) {
        val v = scale.coerceIn(0.5f, 1.4f)
        prefs.edit().putFloat("compassScale", v).apply()
        _compassScale.value = v
    }

    fun setShowLogs(show: Boolean) {
        prefs.edit().putBoolean("showLogs", show).apply()
        _showLogs.value = show
    }

    /** Active ou coupe le mode démo ; recâble la liaison (simulateur ou passerelle réelle). */
    fun setDemo(enabled: Boolean) {
        prefs.edit().putBoolean("demo", enabled).apply()
        _demo.value = enabled
        _ui.update { it.copy(demo = enabled, frame = null, lastFrameAt = 0L, error = null) }
        connect()
    }

    fun setDevWindSwipe(enabled: Boolean) {
        prefs.edit().putBoolean("devWindSwipe", enabled).apply()
        _devWindSwipe.value = enabled
    }

    fun setDevTackButtons(enabled: Boolean) {
        prefs.edit().putBoolean("devTackButtons", enabled).apply()
        _devTackButtons.value = enabled
    }

    fun setGarminEnabled(enabled: Boolean) {
        prefs.edit().putBoolean("garminEnabled", enabled).apply()
        _garminEnabled.value = enabled
        garminBridge.setEnabled(enabled)
    }

    fun setPermanentMode(enabled: Boolean) {
        prefs.edit().putBoolean("permanentMode", enabled).apply()
        _permanentMode.value = enabled
        val app = getApplication<Application>()
        if (enabled) {
            PilotForegroundService.start(app)
        } else {
            PilotForegroundService.stop(app)
        }
    }

    fun setTheme(mode: ThemeMode) {
        prefs.edit().putString("theme", mode.name).apply()
        _theme.value = mode
    }

    fun saveSettings(host: String, port: Int, protocol: Protocol, listenPort: Int) {
        prefs.edit()
            .putString("host", host)
            .putInt("port", port)
            .putString("protocol", protocol.name)
            .putInt("listenPort", listenPort)
            .apply()
        _ui.update {
            it.copy(
                host = host,
                port = port,
                protocol = protocol,
                listenPort = listenPort,
                frame = null,
                lastFrameAt = 0L,
                lastRx = "",
                error = null,
                compass = null,
                gps = null,
                windApparent = null,
                windTrue = null,
                waterTemp = null,
                waterTempAt = 0L,
            )
        }
        stalkWindAngle = null
        stalkWindSpeed = null
        synchronized(rxByType) { rxByType.clear() }
        _rxTypes.value = emptyMap()
        connect()
    }

    fun send(cmd: PilotCommand) {
        tackJob?.cancel()
        if (_demo.value) {
            demoSend(cmd)
        } else if (_nmea2000.value) {
            transmitN2k(cmd.label, Nmea2000Codec.commandFrames(cmd))
        } else {
            transmit(cmd.label, SeaTalkCodec.toStalk(cmd.datagram))
        }
    }

    /** Commande en mode démo : appliquée à l'état simulé, journalisée comme un vrai envoi. */
    private fun demoSend(cmd: PilotCommand) {
        demoSimulator.command(cmd)
        logTx(cmd.label, SeaTalkCodec.toStalk(cmd.datagram) + "  (démo)")
    }

    /** Journalise un envoi sur l'écran (lastTx) et dans le journal des trames. */
    private fun logTx(label: String, sentence: String) {
        _ui.update { it.copy(lastTx = "$label  $sentence", error = null) }
        val stamp = LocalTime.now().format(TIME_FORMAT)
        _txLog.update { listOf("$stamp  $label  $sentence") + it.take(14) }
    }

    private var tackJob: Job? = null

    /**
     * Virement de bord (depuis la montre, voir GarminBridge.kt) : il n'existe pas de commande
     * SeaTalk native confirmée pour un virement direct de 90° en un seul datagramme (non
     * documentée dans la référence SeaTalk utilisée pour ce projet). Neuf envois de ±10° à la
     * suite, espacés d'une courte pause, reproduisent le même virement avec des commandes déjà
     * éprouvées sur ce pilote. N'importe quelle autre commande (bouton de l'écran, ou un autre
     * appui sur la montre) annule la suite en cours via send(), pour que Standby par exemple
     * arrête bien le virement tout de suite plutôt que de laisser filer les envois restants.
     */
    fun tack(toPort: Boolean) {
        tackJob?.cancel()
        tackJob = viewModelScope.launch {
            val step = if (toPort) PilotCommand.MINUS_10 else PilotCommand.PLUS_10
            repeat(9) {
                if (_demo.value) demoSend(step)
                else if (_nmea2000.value) transmitN2k(step.label, Nmea2000Codec.commandFrames(step))
                else transmit(step.label, SeaTalkCodec.toStalk(step.datagram))
                delay(150)
            }
        }
    }

    /**
     * Envoi d'une trame saisie à la main (diagnostic). Si la phrase commence par '$' et n'a pas de
     * checksum, il est ajouté.
     */
    fun sendRaw(text: String) {
        val t = text.trim()
        if (t.isEmpty()) return
        if (_demo.value) {
            logTx("Libre", t + "  (démo, non envoyée)")
            return
        }
        // En mode NMEA 2000, la saisie est une charge utile PGN 126208 en hex (diagnostic).
        if (_nmea2000.value) {
            val payload = Nmea2000Codec.parseHex(t)
            if (payload == null) {
                _ui.update { it.copy(error = "Hex invalide : octets attendus, ex. « 01 86 11 07 F8 »") }
                return
            }
            transmitN2k("Libre", Nmea2000Codec.frames(Nmea2000Codec.commandCanId(), payload))
            return
        }
        val sentence =
            if (t.startsWith("$") && !t.contains('*')) {
                t + "*" + "%02X".format(SeaTalkCodec.checksum(t.substring(1)))
            } else {
                t
            }
        transmit("Libre", sentence)
    }

    private fun transmit(label: String, sentence: String) {
        val payload = (sentence + "\r\n").toByteArray(Charsets.US_ASCII)
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val tx = sender
                if (tx == null) {
                    _ui.update { it.copy(error = "Non connecté : commande non envoyée") }
                    return@launch
                }
                synchronized(writeLock) { tx(payload) }
                _ui.update { it.copy(lastTx = label + "  " + sentence, error = null) }
                val stamp = LocalTime.now().format(TIME_FORMAT)
                _txLog.update { listOf("$stamp  $label  $sentence") + it.take(14) }
            } catch (e: Exception) {
                _ui.update { it.copy(error = "Envoi impossible : " + (e.message ?: e.javaClass.simpleName)) }
            }
        }
    }

    /**
     * Envoi NMEA 2000 : les trames CAN (12 octets chacune, voir Nmea2000Codec) sont concaténées
     * en un seul write — en TCP elles forment le flux, en UDP un datagramme par commande.
     * Journalisé en hex dans le journal des trames.
     */
    private fun transmitN2k(label: String, frames: List<ByteArray>) {
        val payload = frames.fold(ByteArray(0)) { acc, f -> acc + f }
        val display = frames.joinToString(" ") { Nmea2000Codec.toHex(it) }
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val tx = sender
                if (tx == null) {
                    _ui.update { it.copy(error = "Non connecté : commande non envoyée") }
                    return@launch
                }
                synchronized(writeLock) { tx(payload) }
                _ui.update { it.copy(lastTx = "$label  N2K $display", error = null) }
                val stamp = LocalTime.now().format(TIME_FORMAT)
                _txLog.update { listOf("$stamp  $label  N2K $display") + it.take(14) }
            } catch (e: Exception) {
                _ui.update { it.copy(error = "Envoi impossible : " + (e.message ?: e.javaClass.simpleName)) }
            }
        }
    }

    private fun connect() {
        job?.cancel()
        stopTransport()
        n2kReassembler.reset()
        n2kPilot = N2kPilotUpdate()

        if (_demo.value) {
            // Mode démo : pas de socket, le simulateur injecte les trames via handleLine().
            _ui.update { it.copy(link = Link.CONNECTED, error = null) }
            demoSimulator.start(viewModelScope)
            return
        }
        demoSimulator.stop()
        job = viewModelScope.launch(Dispatchers.IO) {
            while (isActive) {
                val st = _ui.value
                try {
                    _ui.update { it.copy(link = Link.CONNECTING) }
                    when (st.protocol) {
                        Protocol.TCP -> runTcp(st.host, st.port)
                        Protocol.UDP -> runUdp(st.host, st.port, st.listenPort)
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    if (isActive) {
                        _ui.update { it.copy(error = e.message ?: e.javaClass.simpleName) }
                    }
                }
                if (!isActive) break
                _ui.update { it.copy(link = Link.DISCONNECTED) }
                delay(2_000)
            }
        }
    }

    /** Liaison TCP : se connecte à la passerelle et lit les lignes reçues jusqu'à coupure. */
    private fun CoroutineScope.runTcp(host: String, port: Int) {
        val sock = openTcpSocket(host, port)
        try {
            tcpSocket = sock
            val out = sock.getOutputStream()
            sender = { bytes ->
                out.write(bytes)
                out.flush()
            }
            _ui.update { it.copy(link = Link.CONNECTED, error = null) }
            val inp = sock.getInputStream()
            if (_nmea2000.value) {
                // Réception N2K brute : flux de trames CAN de 12 octets (4 id + 8 données).
                val idBuf = ByteArray(4)
                val dataBuf = ByteArray(8)
                while (isActive) {
                    if (!readFully(inp, idBuf)) break
                    if (!readFully(inp, dataBuf)) break
                    handleN2kFrame(idBuf + dataBuf)
                }
            } else {
                val reader = inp.bufferedReader(Charsets.US_ASCII)
                while (isActive) {
                    val line = reader.readLine() ?: break
                    handleLine(line)
                }
            }
        } finally {
            if (tcpSocket === sock) {
                tcpSocket = null
                sender = null
            }
            try {
                sock.close()
            } catch (_: Exception) {
            }
        }
    }

    /**
     * Liaison UDP : écoute sur [listenPort] (trames envoyées par la passerelle vers le téléphone,
     * en unicast ou en broadcast) et envoie les commandes depuis la même socket vers [host]:[port].
     * Si [host] est vide, les commandes sont envoyées à la dernière adresse ayant émis une trame.
     */
    private fun CoroutineScope.runUdp(host: String, port: Int, listenPort: Int) {
        // Force le trafic de l'appli sur le Wi-Fi, même si celui-ci n'a pas d'accès Internet.
        val cm = getApplication<Application>().getSystemService(ConnectivityManager::class.java)
        findWifi(cm)?.let { cm.bindProcessToNetwork(it) }

        val fixedDest: InetAddress? = if (host.isNotBlank()) InetAddress.getByName(host) else null
        var learnedDest: InetAddress? = null

        val ds = DatagramSocket(null as SocketAddress?)
        try {
            ds.reuseAddress = true
            ds.broadcast = true
            ds.bind(InetSocketAddress(listenPort))
            ds.soTimeout = 1_000
            udpSocket = ds
            sender = { bytes ->
                val dest = fixedDest ?: learnedDest
                    ?: throw IOException("Adresse de la passerelle inconnue : aucune trame reçue pour l'instant")
                ds.send(DatagramPacket(bytes, bytes.size, dest, port))
            }
            _ui.update { it.copy(link = Link.CONNECTED, error = null) }

            val buf = ByteArray(2048)
            val packet = DatagramPacket(buf, buf.size)
            while (isActive) {
                try {
                    packet.length = buf.size
                    ds.receive(packet)
                    learnedDest = packet.address
                    if (_nmea2000.value) {
                        // Réception N2K brute : le datagramme contient des trames CAN de 12 octets.
                        var off = 0
                        while (off + 12 <= packet.length) {
                            handleN2kFrame(packet.data.copyOfRange(off, off + 12))
                            off += 12
                        }
                    } else {
                        String(packet.data, 0, packet.length, Charsets.US_ASCII)
                            .lineSequence()
                            .filter { it.isNotBlank() }
                            .forEach { handleLine(it) }
                    }
                } catch (_: SocketTimeoutException) {
                    // Aucune trame pendant 1 s : on reboucle pour rester réactif à l'annulation.
                }
            }
        } finally {
            if (udpSocket === ds) {
                udpSocket = null
                sender = null
            }
            ds.close()
        }
    }

    /** Clé de regroupement du journal : `STALK 84`, `\$GPRMC`, etc. */
    private fun lineKey(line: String): String {
        val parts = line.trim().substringBefore('*').split(',')
        val head = parts[0].ifBlank { "?" }
        return if (head == "\$STALK" && parts.size > 1) "STALK " + parts[1].uppercase() else head.take(12)
    }

    private fun handleLine(line: String) {
        val now = System.currentTimeMillis()
        synchronized(rxByType) {
            rxByType[lineKey(line)] = line.trim().take(120)
            if (now - lastRxEmit > 500) {
                lastRxEmit = now
                _rxTypes.value = rxByType.toSortedMap()
            }
        }
        val stalk = SeaTalkCodec.parseStalk(line)
        val frame = stalk?.let { SeaTalkCodec.decodePilotFrame(it) }
        val pilotHeading = frame?.heading ?: stalk?.let { SeaTalkCodec.decodeHeading9C(it) }
        val nmea = if (stalk == null) Nmea.parse(line) else null

        // Vent apparent en SeaTalk brut (datagrammes 10/11), reçus en deux trames séparées à combiner.
        // Ignoré dès que des phrases NMEA de vent arrivent (celles-ci sont prioritaires, voir plus bas).
        stalk?.let { SeaTalkCodec.decodeApparentWindAngle(it) }?.let { stalkWindAngle = it }
        stalk?.let { SeaTalkCodec.decodeApparentWindSpeed(it) }?.let { stalkWindSpeed = it }
        val stalkWind: WindUpdate? = if (stalk != null && (stalk.getOrNull(0) == 0x10 || stalk.getOrNull(0) == 0x11)) {
            val a = stalkWindAngle
            val s = stalkWindSpeed
            if (a != null && s != null) WindUpdate(a, s, apparent = true) else null
        } else {
            null
        }

        _ui.update { st ->
            var n = st.copy(lastRx = line.take(90))
            if (frame != null) n = n.copy(frame = frame, lastFrameAt = now)
            if (pilotHeading != null) {
                n = n.copy(compass = pilotHeading, compassKind = CompassKind.PILOT, compassAt = now)
            }
            when (nmea) {
                is GpsUpdate -> {
                    // Ignoré quand la source choisie est le GPS du téléphone.
                    if (_gpsSource.value == GpsSource.NMEA) {
                        n = n.copy(gps = GpsData(nmea.cog?.roundToInt()?.mod(360), nmea.sog, now, nmea.valid))
                    }
                }
                is HeadingUpdate -> {
                    // Le compas du pilote reste prioritaire tant qu'il partage son cap.
                    val pilotFresh = n.compassKind == CompassKind.PILOT && now - n.compassAt < 5_000
                    if (!pilotFresh) {
                        n = n.copy(
                            compass = nmea.degrees.roundToInt().mod(360),
                            compassKind = if (nmea.magnetic) CompassKind.NMEA_MAG else CompassKind.NMEA_TRUE,
                            compassAt = now,
                        )
                    }
                }
                is WindUpdate -> {
                    val w = WindData(nmea.angleDeg.roundToInt().mod(360), nmea.speedKnots, now)
                    n = if (nmea.apparent) n.copy(windApparent = w) else n.copy(windTrue = w)
                }
                is WaterTempUpdate -> n = n.copy(waterTemp = nmea.celsius, waterTempAt = now)
                // Jamais produit sur la voie texte ; traité dans applyN2k (voie N2K binaire).
                is N2kPilotUpdate -> Unit
                null -> Unit
            }
            // Vent apparent en SeaTalk brut : seulement si aucune phrase NMEA de vent n'est arrivée pour cette ligne.
            if (nmea !is WindUpdate && stalkWind != null) {
                n = n.copy(windApparent = WindData(stalkWind.angleDeg.roundToInt().mod(360), stalkWind.speedKnots, now))
            }
            // Vent réel calculé si aucune valeur directe (MWV/VWT) récente n'est disponible.
            val currentTrue = n.windTrue
            val trueFresh = currentTrue != null && !currentTrue.computed && now - currentTrue.at < 8_000
            if (!trueFresh) {
                val wa = n.windApparent
                val waAngle = wa?.angleDeg
                val waSpeed = wa?.speedKnots
                val boatSpeed = n.gps?.takeIf { now - it.at < 10_000 }?.sog
                n = if (wa != null && waAngle != null && waSpeed != null && now - wa.at < 8_000 && boatSpeed != null) {
                    val (angle, speed) = WindMath.trueWind(waAngle.toDouble(), waSpeed, boatSpeed)
                    n.copy(windTrue = WindData(angle.roundToInt().mod(360), speed, now, computed = true))
                } else if (currentTrue?.computed == true) {
                    n.copy(windTrue = null)
                } else {
                    n
                }
            }
            n
        }
        garminBridge.pushStatus(_ui.value, now)
    }

    /**
     * Réception d'une trame CAN brute N2K (12 octets : 4 d'identifiant + 8 de données), quand
     * l'option « Décoder les trames N2K brutes reçues » est active. Journalisée en hex sous
     * « N2K <pgn> », réassemblée si fast-packet, puis décodée via Nmea2000Codec.decodePgn.
     */
    private fun handleN2kFrame(frame: ByteArray) {
        val now = System.currentTimeMillis()
        val canId = Nmea2000Codec.canIdOf(frame)
        val pgn = Nmea2000Codec.pgnOf(canId)
        synchronized(rxByType) {
            rxByType["N2K $pgn"] = Nmea2000Codec.toHex(frame)
            if (now - lastRxEmit > 500) {
                lastRxEmit = now
                _rxTypes.value = rxByType.toSortedMap()
            }
        }
        val complete = n2kReassembler.feed(pgn, frame.copyOfRange(4, 12))
        if (complete != null) {
            val update = Nmea2000Codec.decodePgn(complete.first, ByteArray(complete.second.size) { complete.second[it].toByte() })
            if (update != null) applyN2k(update, now)
            garminBridge.pushStatus(_ui.value, now)
        }
    }

    /** Applique un PGN décodé à l'état affiché (mêmes règles que les phrases NMEA texte). */
    private fun applyN2k(nmea: NmeaUpdate, now: Long) {
        _ui.update { st ->
            var n = st
            when (nmea) {
                is GpsUpdate -> {
                    if (_gpsSource.value == GpsSource.NMEA) {
                        n = n.copy(gps = GpsData(nmea.cog?.roundToInt()?.mod(360), nmea.sog, now, nmea.valid))
                    }
                }
                is HeadingUpdate -> {
                    val pilotFresh = n.compassKind == CompassKind.PILOT && now - n.compassAt < 5_000
                    if (!pilotFresh) {
                        n = n.copy(
                            compass = nmea.degrees.roundToInt().mod(360),
                            compassKind = if (nmea.magnetic) CompassKind.NMEA_MAG else CompassKind.NMEA_TRUE,
                            compassAt = now,
                        )
                    }
                }
                is WindUpdate -> {
                    val w = WindData(nmea.angleDeg.roundToInt().mod(360), nmea.speedKnots, now)
                    n = if (nmea.apparent) n.copy(windApparent = w) else n.copy(windTrue = w)
                }
                is WaterTempUpdate -> n = n.copy(waterTemp = nmea.celsius, waterTempAt = now)
                is N2kPilotUpdate -> {
                    // Fusionne les morceaux d'état pilote reçus en N2K (mode, cap, cap visé, barre).
                    n2kPilot = N2kPilotUpdate(
                        heading = nmea.heading ?: n2kPilot.heading,
                        target = nmea.target ?: n2kPilot.target,
                        mode = nmea.mode ?: n2kPilot.mode,
                        rudder = nmea.rudder ?: n2kPilot.rudder,
                    )
                    n = n.copy(
                        frame = PilotFrame(
                            heading = n2kPilot.heading ?: 0,
                            target = n2kPilot.target ?: 0,
                            mode = n2kPilot.mode ?: PilotMode.STANDBY,
                            rudder = n2kPilot.rudder ?: 0,
                        ),
                        lastFrameAt = now,
                    )
                    if (nmea.heading != null) {
                        n = n.copy(compass = nmea.heading, compassKind = CompassKind.PILOT, compassAt = now)
                    }
                }
            }
            // Vent réel calculé si aucune valeur directe récente, comme pour le vent NMEA texte.
            val currentTrue = n.windTrue
            val trueFresh = currentTrue != null && !currentTrue.computed && now - currentTrue.at < 8_000
            if (!trueFresh) {
                val wa = n.windApparent
                val boatSpeed = n.gps?.takeIf { now - it.at < 10_000 }?.sog
                if (wa?.angleDeg != null && wa.speedKnots != null && now - wa.at < 8_000 && boatSpeed != null) {
                    val (angle, speed) = WindMath.trueWind(wa.angleDeg.toDouble(), wa.speedKnots, boatSpeed)
                    n = n.copy(windTrue = WindData(angle.roundToInt().mod(360), speed, now, computed = true))
                }
            }
            n
        }
    }

    /** Lit exactement [buf.size] octets ; false si la socket est fermée avant. */
    private fun readFully(inp: InputStream, buf: ByteArray): Boolean {
        var off = 0
        while (off < buf.size) {
            val r = inp.read(buf, off, buf.size - off)
            if (r < 0) return false
            off += r
        }
        return true
    }

    private fun findWifi(cm: ConnectivityManager): Network? =
        cm.allNetworks.firstOrNull { network ->
            cm.getNetworkCapabilities(network)?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true
        }

    /**
     * Ouvre la socket TCP en la forçant sur le Wi-Fi : sans cela, Android peut router le trafic
     * vers la 4G/5G quand le Wi-Fi de la passerelle n'a pas d'accès Internet.
     */
    private fun openTcpSocket(host: String, port: Int): Socket {
        val cm = getApplication<Application>().getSystemService(ConnectivityManager::class.java)
        val wifi = findWifi(cm)
        val s: Socket = wifi?.socketFactory?.createSocket() ?: Socket()
        s.tcpNoDelay = true
        s.soTimeout = 30_000
        s.connect(InetSocketAddress(host, port), 3_000)
        return s
    }

    private fun stopTransport() {
        sender = null
        try {
            tcpSocket?.close()
        } catch (_: Exception) {
        }
        try {
            udpSocket?.close()
        } catch (_: Exception) {
        }
        tcpSocket = null
        udpSocket = null
    }

    override fun onCleared() {
        phoneGps.stop()
        job?.cancel()
        stopTransport()
        demoSimulator.stop()
        garminBridge.setEnabled(false)
    }

    companion object {
        const val DEFAULT_HOST = "192.168.1.1"
        const val DEFAULT_PORT = 2000
        private val TIME_FORMAT: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm:ss")
    }
}
