package fr.pilote.st2000

import android.app.Application
import com.garmin.android.connectiq.ConnectIQ
import com.garmin.android.connectiq.IQApp
import com.garmin.android.connectiq.IQDevice
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * État affiché dans Réglages → Montre Garmin. Chaque valeur décrit où le pont bloque, pour que le
 * bouton « Activer » donne un retour utile même quand la montre n'est pas prête.
 */
enum class GarminStatus(val label: String) {
    DISABLED("Désactivée"),
    STARTING("Connexion à Garmin Connect Mobile..."),
    SDK_UNAVAILABLE("Garmin Connect Mobile introuvable ou pas lancé"),
    NO_DEVICE("Aucune montre appairée dans Garmin Connect Mobile"),
    APP_NOT_INSTALLED("PiloteWatch n'est pas installée sur la montre"),
    DEVICE_NOT_CONNECTED("Montre appairée mais pas connectée (Bluetooth)"),
    READY("Montre connectée"),
}

/**
 * Pont Bluetooth entre Pilote ST2000 et l'appli Connect IQ « PiloteWatch » (projet séparé) sur la
 * montre Garmin, via le Connect IQ Mobile SDK de Garmin — qui relaie les messages par Garmin Connect
 * Mobile, déjà utilisé pour synchroniser la montre. La montre ne se connecte jamais directement à la
 * passerelle WiFi du bateau ; ce pont reste silencieux (jamais d'exception propagée) tant qu'il est
 * désactivé ou que la montre n'est pas joignable, pour ne jamais gêner le contrôle du pilote.
 *
 * AVERTISSEMENT : cette classe s'appuie sur le Connect IQ Mobile SDK de Garmin
 * (com.garmin.connectiq:ciq-companion-app-sdk), dont je n'ai pas pu vérifier chaque signature par
 * compilation (pas de réseau ni d'accès au SDK ici). Le nom et la forme des méthodes utilisées sont
 * corroborés par plusieurs exemples indépendants (voir le README de PiloteWatch), sauf
 * `getApplicationInfo`, moins bien documenté publiquement — si une erreur de compilation apparaît
 * ici, c'est le premier endroit à vérifier avec l'autocomplétion d'Android Studio.
 */
class GarminBridge(
    private val app: Application,
    /** Appelé quand une commande arrive de la montre — brancher sur AutopilotViewModel.send(). */
    private val onCommand: (PilotCommand) -> Unit,
    /** Appelé pour un virement de bord (true = bâbord/gauche, false = tribord/droite) — AutopilotViewModel.tack(). */
    private val onTack: (Boolean) -> Unit,
) {

    // Doit correspondre à l'id déclaré dans manifest.xml du projet PiloteWatch.
    private val appId = "97e8767a-bce8-4f36-8787-d07433d4b2da"

    private val connectIQ: ConnectIQ = ConnectIQ.getInstance(app, ConnectIQ.IQConnectType.WIRELESS)

    private val _status = MutableStateFlow(GarminStatus.DISABLED)
    val status: StateFlow<GarminStatus> = _status

    private var sdkReady = false
    private var device: IQDevice? = null
    private var iqApp: IQApp? = null
    private var commandsRegistered = false
    private var lastPushMs = 0L

    fun setEnabled(enabled: Boolean) {
        if (enabled) start() else stop()
    }

    private fun start() {
        if (_status.value != GarminStatus.DISABLED) return
        _status.value = GarminStatus.STARTING
        try {
            connectIQ.initialize(app, true, object : ConnectIQ.ConnectIQListener {
                override fun onSdkReady() {
                    sdkReady = true
                    findDevice()
                }

                override fun onInitializeError(status: ConnectIQ.IQSdkErrorStatus) {
                    _status.value = GarminStatus.SDK_UNAVAILABLE
                }

                override fun onSdkShutDown() {
                    sdkReady = false
                }
            })
        } catch (e: Exception) {
            _status.value = GarminStatus.SDK_UNAVAILABLE
        }
    }

    private fun stop() {
        try {
            device?.let { connectIQ.unregisterForEvents(it) }
        } catch (e: Exception) {
        }
        sdkReady = false
        device = null
        iqApp = null
        commandsRegistered = false
        _status.value = GarminStatus.DISABLED
    }

    private fun findDevice() {
        val devices = try {
            connectIQ.connectedDevices ?: emptyList()
        } catch (e: Exception) {
            emptyList()
        }
        val d = devices.firstOrNull()
        if (d == null) {
            _status.value = GarminStatus.NO_DEVICE
            return
        }
        device = d
        try {
            connectIQ.registerForDeviceEvents(d, object : ConnectIQ.IQDeviceEventListener {
                override fun onDeviceStatusChanged(device: IQDevice, status: IQDevice.IQDeviceStatus) {
                    onDeviceStatus(device, status)
                }
            })
        } catch (e: Exception) {
        }
        onDeviceStatus(d, d.status)
    }

    private fun onDeviceStatus(d: IQDevice, deviceStatus: IQDevice.IQDeviceStatus) {
        if (deviceStatus != IQDevice.IQDeviceStatus.CONNECTED) {
            _status.value = GarminStatus.DEVICE_NOT_CONNECTED
            return
        }
        val existing = iqApp
        if (existing != null) {
            registerForCommands(d, existing)
            _status.value = GarminStatus.READY
            return
        }
        try {
            connectIQ.getApplicationInfo(appId, d, object : ConnectIQ.IQApplicationInfoListener {
                override fun onApplicationInfoReceived(receivedApp: IQApp) {
                    iqApp = receivedApp
                    registerForCommands(d, receivedApp)
                    _status.value = GarminStatus.READY
                }

                override fun onApplicationNotInstalled(applicationId: String) {
                    _status.value = GarminStatus.APP_NOT_INSTALLED
                }
            })
        } catch (e: Exception) {
        }
    }

    private fun registerForCommands(d: IQDevice, a: IQApp) {
        if (commandsRegistered) return
        commandsRegistered = true
        try {
            connectIQ.registerForAppEvents(d, a, object : ConnectIQ.IQApplicationEventListener {
                override fun onMessageReceived(
                    device: IQDevice,
                    app: IQApp,
                    message: MutableList<Any>,
                    status: ConnectIQ.IQMessageStatus,
                ) {
                    val cmdName = (message.firstOrNull() as? Map<*, *>)?.get("cmd") as? String ?: return
                    when (cmdName) {
                        "TACK_PORT" -> onTack(true)
                        "TACK_STARBOARD" -> onTack(false)
                        else -> runCatching { PilotCommand.valueOf(cmdName) }.getOrNull()?.let(onCommand)
                    }
                }
            })
        } catch (e: Exception) {
        }
    }

    /**
     * Pousse l'état courant vers la montre, au plus une fois par seconde — les messages Bluetooth
     * AppMessage ne sont pas faits pour un flux continu comme les trames NMEA. Ne fait rien tant que
     * la montre n'est pas prête ; ne transmet que les champs disponibles et frais (voir README de
     * PiloteWatch pour le détail des clés), pour que la montre affiche « -- » plutôt qu'une valeur
     * périmée sur ce qui manque.
     */
    fun pushStatus(ui: UiState, now: Long) {
        val d = device
        val a = iqApp
        if (d == null || a == null || _status.value != GarminStatus.READY) return
        if (now - lastPushMs < 1000) return

        val payload = HashMap<String, Any>()
        if (ui.compass != null && now - ui.compassAt < 8_000) {
            payload["hdg"] = ui.compass
        }
        val frame = ui.frame
        if (frame != null && now - ui.lastFrameAt < 8_000) {
            payload["mode"] = frame.mode.name
        }
        val gps = ui.gps
        if (gps != null && gps.fix && gps.sog != null && now - gps.at < 10_000) {
            payload["sog"] = gps.sog
        }
        val wa = ui.windApparent
        val waAngle = wa?.angleDeg
        val waSpeed = wa?.speedKnots
        if (wa != null && waAngle != null && waSpeed != null && now - wa.at < 8_000) {
            payload["awa"] = waAngle
            payload["aws"] = waSpeed
        }
        val wt = ui.windTrue
        val wtAngle = wt?.angleDeg
        val wtSpeed = wt?.speedKnots
        if (wt != null && wtAngle != null && wtSpeed != null && now - wt.at < 8_000) {
            payload["twa"] = wtAngle
            payload["tws"] = wtSpeed
            payload["twc"] = wt.computed
        }
        if (payload.isEmpty()) return
        lastPushMs = now

        try {
            connectIQ.sendMessage(d, a, payload, object : ConnectIQ.IQSendMessageListener {
                override fun onMessageStatus(device: IQDevice, app: IQApp, status: ConnectIQ.IQMessageStatus) {
                    // Pas de suivi particulier : le prochain envoi, une seconde plus tard au plus
                    // tard, rattrape une éventuelle perte.
                }
            })
        } catch (e: Exception) {
            // Garmin Connect Mobile a peut-être été fermé entretemps ; on retentera au prochain appel.
        }
    }
}
