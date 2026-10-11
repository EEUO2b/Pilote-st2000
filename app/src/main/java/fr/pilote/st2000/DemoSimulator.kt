package fr.pilote.st2000

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Mode démo : simule une passerelle complète sans bateau, en injectant dans [onLine] les mêmes
 * trames qu'une vraie passerelle enverrait — trame SeaTalk 84 du pilote (cap, cap visé, mode,
 * barre) et phrases NMEA VTG/RMC (route et vitesse fond), MWV (vent apparent) et MTW (température
 * de l'eau). Le reste de l'appli ne fait aucune différence, y compris le pont vers la montre
 * Garmin : elle reçoit l'état simulé, et ses commandes agissent dessus.
 *
 * Les commandes envoyées en mode démo ne partent jamais sur le bus : elles appellent [command],
 * qui ajuste l'état simulé (cap visé, mode) comme le ferait le vrai pilote.
 */
class DemoSimulator(private val onLine: (String) -> Unit) {

    private var job: Job? = null

    /** Temps simulé, en secondes depuis le démarrage du mode démo. */
    private var t = 0.0

    // État du « bateau » : cap, cap visé par le pilote, mode, angle de barre (positif = tribord).
    private var heading = 47.0
    private var target = 47.0
    private var mode = PilotMode.STANDBY
    private var rudder = 0.0

    // Environnement simulé : vent apparent et température de l'eau.
    private var windAngle = 305.0
    private var windSpeed = 14.5
    private var waterTemp = 18.7

    /** Position simulée : au large de Bastia, qui avance selon le cap et la vitesse du bateau. */
    private var lat = 42.7028
    private var lon = 9.4374

    fun start(scope: CoroutineScope) {
        stop()
        job = scope.launch {
            while (isActive) {
                step()
                emit()
                delay(1_000)
            }
        }
    }

    fun stop() {
        job?.cancel()
        job = null
    }

    /** Commande du pilote reçue pendant le mode démo : appliquée à l'état simulé. */
    fun command(cmd: PilotCommand) {
        val h = heading.roundToInt().mod(360)
        when (cmd) {
            PilotCommand.STANDBY -> {
                mode = PilotMode.STANDBY
                rudder = 0.0
                target = h.toDouble()
            }
            PilotCommand.AUTO -> {
                mode = PilotMode.AUTO
                target = h.toDouble()
            }
            PilotCommand.TRACK -> if (mode != PilotMode.STANDBY) mode = PilotMode.TRACK
            PilotCommand.VANE -> {
                mode = PilotMode.VANE
                target = h.toDouble()
            }
            PilotCommand.MINUS_1 -> adjust(-1.0)
            PilotCommand.MINUS_10 -> adjust(-10.0)
            PilotCommand.PLUS_1 -> adjust(1.0)
            PilotCommand.PLUS_10 -> adjust(10.0)
        }
    }

    /** ±1° / ±10° : décale le cap visé ; depuis Standby, le pilote passe en Auto comme le vrai. */
    private fun adjust(delta: Double) {
        if (mode == PilotMode.STANDBY) mode = PilotMode.AUTO
        target = (target + delta).mod(360.0)
    }

    /** Fait vivre la simulation pendant une seconde. */
    private fun step() {
        t += 1.0
        val diff = ((target - heading + 540.0).mod(360.0)) - 180.0
        when (mode) {
            PilotMode.AUTO, PilotMode.VANE, PilotMode.TRACK -> {
                // Le pilote corrige : la barre suit l'écart de cap, le bateau tourne.
                rudder = (diff * 0.3).coerceIn(-20.0, 20.0)
                heading = (heading + rudder * 0.15).mod(360.0)
                // En mode Track, le cap visé dérive doucement : le pilote suit une « route ».
                if (mode == PilotMode.TRACK) target = (target + 0.06 * sin(t / 20.0)).mod(360.0)
            }
            PilotMode.STANDBY -> {
                // Cap libre : légère dérive irrégulière, la barre reste au milieu.
                heading = (heading + 0.35 * sin(t / 9.0) - 0.12).mod(360.0)
                target = heading
                rudder = 0.0
            }
        }
        // Le vent tourne lentement, sa vitesse oscille ; la température de l'eau varie à peine.
        windAngle = (windAngle + 0.5 + 0.4 * sin(t / 45.0)).mod(360.0)
        windSpeed = 14.5 + 2.5 * sin(t / 90.0)
        waterTemp = 18.7 + 0.2 * sin(t / 300.0)
        // Le bateau avance à 5,6 nœuds selon son cap : la position GPS évolue.
        val rad = Math.toRadians(heading)
        lat += 5.6 * cos(rad) / 3600.0 / 60.0
        lon += 5.6 * sin(rad) / 3600.0 / (60.0 * cos(Math.toRadians(lat)))
    }

    /** Injecte les trames d'une seconde de navigation simulée. */
    private fun emit() {
        val tick = t.roundToInt()
        onLine(pilotFrame())
        onLine(vtg())
        if (tick % 2 == 0) onLine(mwv())
        if (tick % 5 == 0) onLine(rmc())
        if (tick % 10 == 0) onLine(mtw())
    }

    /**
     * Trame SeaTalk 84 (cap, cap visé, mode, barre), encodée pour être décodée par
     * SeaTalkCodec.decodePilotFrame — l'encodeur est l'exact symétrique du décodeur.
     */
    private fun pilotFrame(): String {
        val h = heading.roundToInt().mod(360)
        val tgt = target.roundToInt().mod(360)
        val u = h / 90 + if (h % 2 == 1) 8 else 0
        val vw = (((tgt / 90) and 0x3) shl 6) or ((h % 90) / 2)
        val xy = (tgt % 90) * 2
        val z = when (mode) {
            PilotMode.STANDBY -> 0x0
            PilotMode.AUTO -> 0x2
            PilotMode.VANE -> 0x4
            PilotMode.TRACK -> 0x8
        }
        val rr = rudder.roundToInt().coerceIn(-20, 20).let { if (it < 0) it + 256 else it }
        return SeaTalkCodec.toStalk(
            listOf(0x84, (u shl 4) or 0x6, vw and 0xFF, xy and 0xFF, z, 0x00, rr, 0x00, 0x00),
        )
    }

    private fun vtg(): String = sentence(
        "GPVTG,%03d,T,%03d,M,5.6,N,10.37,K,A".format(Locale.US, heading.roundToInt().mod(360), heading.roundToInt().mod(360)),
    )

    private fun mwv(): String = sentence(
        "IIMWV,%.0f,R,%.1f,N,A".format(Locale.US, windAngle, windSpeed),
    )

    private fun rmc(): String {
        val time = LocalTime.now().format(DateTimeFormatter.ofPattern("HHmmss"))
        val date = LocalDate.now().format(DateTimeFormatter.ofPattern("ddMMyy"))
        val latDeg = lat.toInt()
        val latMin = (lat - latDeg) * 60.0
        val lonDeg = lon.toInt()
        val lonMin = (lon - lonDeg) * 60.0
        return sentence(
            "GPRMC,%s,A,%02d%07.3f,N,%03d%07.3f,E,5.6,%03d,%s,,,A".format(
                Locale.US, time, latDeg, latMin, lonDeg, lonMin, heading.roundToInt().mod(360), date,
            ),
        )
    }

    private fun mtw(): String = sentence("IIMTW,%.1f,C".format(Locale.US, waterTemp))

    /** Ajoute le checksum NMEA à un corps de phrase (le '$' initial non compris). */
    private fun sentence(body: String): String =
        "$" + body + "*" + "%02X".format(SeaTalkCodec.checksum(body))
}
