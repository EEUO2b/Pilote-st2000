package fr.pilote.st2000

/**
 * Commandes envoyées au pilote : datagramme SeaTalk 0x86 « keystroke » avec X=1,
 * comme le fait la télécommande Z101 (référence : Thomas Knauf, SeaTalk Technical Reference).
 *
 *   86 11 05 FA = -1°    86 11 06 F9 = -10°    86 11 07 F8 = +1°    86 11 08 F7 = +10°
 *   86 11 01 FE = Auto   86 11 02 FD = Standby   86 11 03 FC = Track   86 11 23 DC = Wind (Standby + Auto)
 *
 * Sources : Thomas Knauf, SeaTalk Technical Reference, et son addendum (documentation SeaTalk1 d'OpenCPN),
 * qui précise que la valeur de X n'est pas prise en compte par le calculateur du pilote.
 *
 * - Track : depuis Auto, et seulement si des données de navigation (datagramme 85) sont présentes sur le bus.
 * - Wind : le code 23 DC correspond à « Standby + Auto ensemble », le geste qui active le mode Vane sur
 *   les têtes ST6000/ST6001. À valider sur ton ST2000+ (il faut un anémomètre SeaTalk sur le bus).
 */
enum class PilotCommand(val label: String, val datagram: List<Int>) {
    AUTO("Auto", listOf(0x86, 0x11, 0x01, 0xFE)),
    STANDBY("Standby", listOf(0x86, 0x11, 0x02, 0xFD)),
    TRACK("Track", listOf(0x86, 0x11, 0x03, 0xFC)),
    VANE("Wind", listOf(0x86, 0x11, 0x23, 0xDC)),
    MINUS_1("-1°", listOf(0x86, 0x11, 0x05, 0xFA)),
    MINUS_10("-10°", listOf(0x86, 0x11, 0x06, 0xF9)),
    PLUS_1("+1°", listOf(0x86, 0x11, 0x07, 0xF8)),
    PLUS_10("+10°", listOf(0x86, 0x11, 0x08, 0xF7)),
}

enum class PilotMode(val label: String) {
    STANDBY("Standby"),
    AUTO("Auto"),
    VANE("Wind"),
    TRACK("Track"),
}

/** Contenu utile du datagramme 0x84 (cap, cap visé, mode, barre). */
data class PilotFrame(
    val heading: Int,
    val target: Int,
    val mode: PilotMode,
    /** Angle de barre en degrés, positif = à droite (tribord). */
    val rudder: Int,
)

object SeaTalkCodec {

    /** Checksum NMEA 0183 : XOR des caractères entre '$' et '*'. */
    fun checksum(body: String): Int {
        var cs = 0
        for (c in body) cs = cs xor c.code
        return cs and 0xFF
    }

    /**
     * Encode un datagramme SeaTalk en phrase `$STALK,86,11,07,F8*hh`.
     * C'est le format d'encapsulation SeaTalk-dans-NMEA utilisé par plusieurs passerelles et
     * logiciels (Signal K, OpenCPN). Si ta passerelle attend autre chose, c'est ici qu'il faut adapter.
     */
    fun toStalk(datagram: List<Int>): String {
        val body = "STALK," + datagram.joinToString(",") { "%02X".format(it) }
        return "\$" + body + "*" + "%02X".format(checksum(body))
    }

    /** Décode une ligne `$STALK,...` en octets SeaTalk, ou null si ce n'est pas une phrase STALK valide. */
    fun parseStalk(line: String): List<Int>? {
        val t = line.trim()
        if (!t.startsWith("\$STALK,")) return null
        val star = t.indexOf('*')
        val body = if (star > 0) t.substring(1, star) else t.substring(1)
        if (star > 0 && t.length >= star + 3) {
            val expected = t.substring(star + 1, star + 3).toIntOrNull(16) ?: return null
            if (expected != checksum(body)) return null
        }
        val bytes = body.removePrefix("STALK,").split(',').map { it.trim().toIntOrNull(16) ?: return null }
        return bytes.takeIf { list -> list.isNotEmpty() && list.all { it in 0..255 } }
    }

    /** Cap en degrés à partir des champs U (quartet fort de l'attribut) et VW, communs aux datagrammes 84 et 9C. */
    private fun headingOf(u: Int, vw: Int): Int =
        ((u and 0x3) * 90 + (vw and 0x3F) * 2 + Integer.bitCount(u and 0xC)) % 360

    /** Datagramme 9C `9C U1 VW RR` : cap compas et position de barre (seul le cap est utilisé ici). */
    fun decodeHeading9C(b: List<Int>): Int? {
        if (b.size < 4 || b[0] != 0x9C) return null
        return headingOf((b[1] shr 4) and 0xF, b[2])
    }

    /**
     * Datagramme 10 `10 01 XX YY` : angle du vent apparent, en degrés à droite de l'étrave (0-359).
     * Décodage best-effort d'après la référence SeaTalk de Thomas Knauf (reprise par OpenCPN/Signal K) :
     * angle = (XX + YY*256) / 2. Non testé sur le bus du bateau ; à valider avec le journal des trames.
     */
    fun decodeApparentWindAngle(b: List<Int>): Double? {
        if (b.size < 4 || b[0] != 0x10) return null
        return ((b[2] + b[3] * 256) / 2.0).mod(360.0)
    }

    /**
     * Datagramme 11 `11 01 XX YY` : vitesse du vent apparent en nœuds, XX = partie entière (7 bits),
     * les 4 bits de poids faible de YY = dixièmes. Best-effort ; le bit d'unité m/s (bit 7 de XX) est
     * ignoré ici faute de confirmation. À valider avec le journal des trames si les valeurs semblent fausses.
     */
    fun decodeApparentWindSpeed(b: List<Int>): Double? {
        if (b.size < 4 || b[0] != 0x11) return null
        return (b[2] and 0x7F) + (b[3] and 0x0F) / 10.0
    }

    /**
     * Datagramme 84 : `84 U6 VW XY 0Z 0M RR SS TT`
     *  - cap        = (U & 3) * 90 + (VW & 0x3F) * 2 + nombre de bits à 1 dans (U & 0xC)
     *  - cap visé   = (deux bits de poids fort de VW) * 90 + XY / 2
     *  - mode       : Z & 2 = Auto, Z & 4 = Vent, Z & 8 = Route, sinon Standby
     *  - barre      = RR (signé, positif = à droite)
     */
    fun decodePilotFrame(b: List<Int>): PilotFrame? {
        if (b.size < 9 || b[0] != 0x84) return null
        val u = (b[1] shr 4) and 0xF
        val vw = b[2]
        val xy = b[3]
        val z = b[4] and 0x0F
        val heading = headingOf(u, vw)
        val target = (((vw shr 6) and 0x3) * 90 + xy / 2) % 360
        val mode = when {
            (z and 0x8) != 0 -> PilotMode.TRACK
            (z and 0x4) != 0 -> PilotMode.VANE
            (z and 0x2) != 0 -> PilotMode.AUTO
            else -> PilotMode.STANDBY
        }
        val rudder = b[6].let { if (it > 127) it - 256 else it }
        return PilotFrame(heading, target, mode, rudder)
    }
}
