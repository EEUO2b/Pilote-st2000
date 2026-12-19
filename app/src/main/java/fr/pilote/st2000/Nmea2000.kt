package fr.pilote.st2000

import kotlin.math.roundToInt

/**
 * État partiel du pilote reçu en NMEA 2000 (PGN propriétaires Raymarine ou standard) :
 * chaque PGN ne porte qu'une partie de l'état, le ViewModel les fusionne dans un [PilotFrame].
 */
data class N2kPilotUpdate(
    val heading: Int? = null,
    val target: Int? = null,
    val mode: PilotMode? = null,
    val rudder: Int? = null,
) : NmeaUpdate

/**
 * Commandes NMEA 2000 pour un pilote Raymarine Evolution (ACU-100/200/300/400).
 *
 * L'ACU-200 ne parle pas SeaTalk1 : sur un bus NMEA 2000 (SeaTalkNG), il se pilote par le PGN
 * 126208 « ISO Command ». La charge utile retenue ici embarque le datagramme SeaTalk 0x86
 * « keystroke » du pilote (les mêmes octets que [PilotCommand]), que l'ACU Evolution interprète
 * nativement — c'est la correspondance la plus souvent citée dans les communautés OpenCPN /
 * canboat pour commander un Evolution depuis NMEA 2000. À VALIDER sur ton ACU-200 (logger N2K
 * + journal des trames) : si ton ACU attend une autre charge, c'est UNIQUEMENT dans
 * [commandPayload] qu'il faut corriger.
 *
 * Encodage sur le fil (trame CAN « brute » 12 octets, format utilisé par les passerelles N2K
 * en mode raw sur TCP/UDP) : 4 octets d'identifiant 29 bits, puis 8 octets de données.
 * Identifiant = priorité(3 bits) | DP(1) | PF(8) | PS(8) | SA(8).
 * PGN 126208 = 0x1ED00 → DP=1, PF=0xED (237, format PDU1), PS=0xFF (destination globale).
 * Une charge de plus de 7 octets est segmentée en « fast-packet » : la première trame a son
 * premier octet de données à 0x80 | taille totale, les suivantes un compteur 1, 2, 3… et
 * 7 octets de données chacune.
 */
object Nmea2000Codec {

    const val PGN_COMMAND = 126208

    /** Priorité CAN des commandes (3 = haute priorité, comme les autres commandes ISO 11783). */
    private const val PRIORITY = 3

    /** Adresse source (SA) de l'émetteur sur le bus ; la passerelle peut la réécrire. */
    const val SOURCE_ADDRESS = 0x01

    /**
     * Charge utile du PGN 126208 pour une commande pilote : groupe « Command » (0x01) suivi
     * du datagramme SeaTalk 0x86. À valider sur l'ACU-200, voir l'en-tête de ce fichier.
     */
    fun commandPayload(cmd: PilotCommand): List<Int> = listOf(0x01) + cmd.datagram

    /** Identifiant CAN 29 bits d'un PGN envoyé en destination globale (PS=0xFF). */
    fun canId(pgn: Int, ps: Int = 0xFF): Int {
        val pf = (pgn shr 8) and 0xFF
        val dp = (pgn shr 16) and 0x1
        return (PRIORITY shl 26) or (dp shl 25) or (pf shl 16) or (ps shl 8) or SOURCE_ADDRESS
    }

    /** Identifiant CAN 29 bits du PGN 126208 envoyé en destination globale (PS=0xFF). */
    fun commandCanId(): Int = canId(PGN_COMMAND)

    /** Trames CAN 12 octets à émettre pour une commande pilote (voir [frames]). */
    fun commandFrames(cmd: PilotCommand): List<ByteArray> = frames(commandCanId(), commandPayload(cmd))

    /** PGN 126720 « Seatalk1 » : transporte aussi les commandes de configuration du pilote (id 0x6C). */
    const val PGN_SEATALK1 = 126720

    /** Commandes de configuration du pilote (canboat SEATALK_COMMAND, id 0x6C dans le PGN 126720). */
    const val CMD_HULL_TYPE = 22
    const val CMD_DRIVE_TYPE = 23

    /**
     * Trames d'une commande de configuration du pilote (type de coque, type de drive…) : PGN 126720,
     * charge `3B 9F 6C <commande> 00 <valeur> FF×8` — même layout que les messages de configuration
     * diffusés par l'ACU (variante canboat « seatalk1PilotHullType »), envoyée comme les keystrokes.
     * Reverse-engineering communautaire : à valider sur l'ACU-200.
     */
    fun configFrames(command: Int, value: Int): List<ByteArray> {
        val payload = listOf(0x3B, 0x9F, 0x6C, command and 0xFF, 0x00, value and 0xFF) + List(8) { 0xFF }
        return frames(canId(PGN_SEATALK1), payload)
    }

    /**
     * Segmente [payload] en trames CAN de 12 octets (4 d'identifiant + 8 de données) pour
     * [canId] : une seule trame si la charge tient en 8 octets, sinon fast-packet.
     */
    fun frames(canId: Int, payload: List<Int>): List<ByteArray> {
        val data = payload.map { it and 0xFF }
        require(data.isNotEmpty() && data.size <= 223) { "Charge NMEA 2000 invalide : ${data.size} octets" }
        val id = ByteArray(4) { i -> ((canId shr (8 * (3 - i))) and 0xFF).toByte() }
        return if (data.size <= 8) {
            val f = ByteArray(12)
            System.arraycopy(id, 0, f, 0, 4)
            for (i in data.indices) f[4 + i] = data[i].toByte()
            listOf(f)
        } else {
            // Fast-packet : premier octet de données = 0x80 | taille, puis compteur 1, 2, 3…
            val out = ArrayList<ByteArray>()
            var offset = 0
            var seq = 1
            while (offset < data.size) {
                val f = ByteArray(12)
                System.arraycopy(id, 0, f, 0, 4)
                f[4] = (if (offset == 0) 0x80 or data.size else seq++ and 0x0F).toByte()
                val n = minOf(7, data.size - offset)
                for (i in 0 until n) f[5 + i] = data[offset + i].toByte()
                out.add(f)
                offset += n
            }
            out
        }
    }

    /** Affichage hex d'une trame ou d'un envoi complet, ex. « 0E ED FF 01 01 86 11 01 FE 00 00 00 ». */
    fun toHex(bytes: ByteArray): String = bytes.joinToString(" ") { "%02X".format(it) }

    /**
     * Charge utile saisie en hex dans le journal des trames (espaces/virgules acceptés, ex.
     * « 01 86 11 07 F8 » ou « 0186110 7F8 »), ou null si la saisie n'est pas de l'hex valide.
     */
    fun parseHex(text: String): List<Int>? {
        val clean = text.filter { it.isLetterOrDigit() }
        if (clean.isEmpty() || clean.length % 2 != 0) return null
        val out = ArrayList<Int>(clean.length / 2)
        var i = 0
        while (i < clean.length) {
            val v = clean.substring(i, i + 2).toIntOrNull(16) ?: return null
            out.add(v)
            i += 2
        }
        return out
    }

    /** Identifiant CAN 29 bits lu en tête d'une trame 12 octets (4 octets, poids fort d'abord). */
    fun canIdOf(frame: ByteArray): Int {
        require(frame.size >= 4) { "Trame CAN trop courte : ${frame.size} octets" }
        return ((frame[0].toInt() and 0xFF) shl 24) or ((frame[1].toInt() and 0xFF) shl 16) or
            ((frame[2].toInt() and 0xFF) shl 8) or (frame[3].toInt() and 0xFF)
    }

    /**
     * PGN porté par un identifiant CAN 29 bits : format PDU1 (PF < 240) → PGN = DP | PF<<8
     * (PS = destination, exclu du PGN) ; format PDU2 (PF ≥ 240) → PGN = DP | PF<<8 | PS.
     */
    fun pgnOf(canId: Int): Int {
        val pf = (canId shr 16) and 0xFF
        val ps = (canId shr 8) and 0xFF
        val dp = (canId shr 25) and 0x1
        return if (pf < 240) (dp shl 16) or (pf shl 8) else (dp shl 16) or (pf shl 8) or ps
    }

    private fun u16(d: ByteArray, off: Int): Int =
        (d[off].toInt() and 0xFF) or ((d[off + 1].toInt() and 0xFF) shl 8)

    private fun angleDeg(raw: Int): Double = Math.toDegrees(raw * 0.0001).mod(360.0)

    /**
     * Décode les PGN reçus utiles à l'affichage. Sources : définitions canboat (Apache-2.0,
     * reverse-engineering de captures réelles EV-1/ACU, github.com/canboat/canboat database/pgns)
     * pour les PGN propriétaires Raymarine, spécification NMEA 2000 pour les standard :
     *  - 127250 « Vessel Heading » : [0]=SID, [1..2]=cap en rad (0,0001), [7]=référence (0=vrai, 1=magn.)
     *  - 130306 « Wind Data »      : [0]=SID, [1..2]=vitesse en m/s (0,01), [3..4]=angle en rad (0,0001),
     *                                [5]=référence (2=apparent, sinon réel)
     *  - 128259 « Speed »          : [0]=SID, [1..2]=vitesse sur l'eau en m/s (0,01) → SOG de secours
     *  - 65379 « Seatalk: Pilot Mode » (Raymarine) : [2..3]=mode u16 (0x0000=Standby, 0x0040=Auto,
     *                                0x0100=Wind, 0x0180/0x0181=Track)
     *  - 65359 « Seatalk: Pilot Heading » : [2]=SID, [3..4]=cap vrai, [5..6]=cap magn. (rad, 0,0001 ;
     *                                0xFFFF = inconnu) — cap compas du pilote
     *  - 65360 « Seatalk: Pilot Locked Heading » : idem, cap verrouillé (cap visé)
     *  - 126720 « Seatalk1 … » (Fast) : [2]=0xF0, puis à partir de [4] un datagramme SeaTalk1 brut
     *                                (0x84 = état pilote, 0x9C = cap + barre) — décodé par SeaTalkCodec
     *  - 127245 « Rudder » : [4..5]=position de barre i16 (rad, 0,0001 ; 0x7FFF = inconnu),
     *                                sinon [2..3]=angle ordonné
     */
    fun decodePgn(pgn: Int, data: ByteArray): NmeaUpdate? = when (pgn) {
        127250 -> if (data.size >= 8) {
            HeadingUpdate(Math.toDegrees(u16(data, 1) * 0.0001).mod(360.0), magnetic = (data[7].toInt() and 0xFF) == 1)
        } else null
        130306 -> if (data.size >= 6) {
            val speedMs = u16(data, 1) * 0.01
            val angle = Math.toDegrees(u16(data, 3) * 0.0001).mod(360.0)
            WindUpdate(angle, speedMs * 1.943844, apparent = (data[5].toInt() and 0xFF) == 2)
        } else null
        128259 -> if (data.size >= 3) {
            GpsUpdate(cog = null, sog = u16(data, 1) * 0.01 * 1.943844, valid = true)
        } else null
        65379 -> if (data.size >= 4) {
            when (u16(data, 2)) {
                0x0000 -> N2kPilotUpdate(mode = PilotMode.STANDBY)
                0x0040 -> N2kPilotUpdate(mode = PilotMode.AUTO)
                0x0100 -> N2kPilotUpdate(mode = PilotMode.VANE)
                0x0180, 0x0181 -> N2kPilotUpdate(mode = PilotMode.TRACK)
                else -> null
            }
        } else null
        65359 -> if (data.size >= 7) {
            val magnetic = u16(data, 5)
            val true_ = u16(data, 3)
            val raw = if (magnetic != 0xFFFF) magnetic else if (true_ != 0xFFFF) true_ else null
            raw?.let { N2kPilotUpdate(heading = angleDeg(it).roundToInt() % 360) }
        } else null
        65360 -> if (data.size >= 7) {
            val magnetic = u16(data, 5)
            val true_ = u16(data, 3)
            val raw = if (magnetic != 0xFFFF) magnetic else if (true_ != 0xFFFF) true_ else null
            raw?.let { N2kPilotUpdate(target = angleDeg(it).roundToInt() % 360) }
        } else null
        126720 -> if (data.size >= 5 && (data[2].toInt() and 0xFF) == 0xF0) {
            // Datagramme SeaTalk1 encapsulé à partir de l'octet 4 (ex. 84 = état pilote, 9C = cap+barre).
            val stalk = data.copyOfRange(4, data.size).map { it.toInt() and 0xFF }
            when (stalk.firstOrNull()) {
                0x84 -> SeaTalkCodec.decodePilotFrame(stalk)?.let {
                    N2kPilotUpdate(heading = it.heading, target = it.target, mode = it.mode, rudder = it.rudder)
                }
                0x9C -> {
                    val h = SeaTalkCodec.decodeHeading9C(stalk)
                    val r = stalk.getOrNull(3)?.let { if (it > 127) it - 256 else it }
                    if (h != null || r != null) N2kPilotUpdate(heading = h, rudder = r) else null
                }
                else -> null
            }
        } else null
        127245 -> if (data.size >= 6) {
            var raw = i16(data, 4)
            if (raw == 0x7FFF) raw = i16(data, 2)
            if (raw != 0x7FFF) N2kPilotUpdate(rudder = (Math.toDegrees(raw * 0.0001)).roundToInt()) else null
        } else null
        else -> null
    }

    private fun i16(d: ByteArray, off: Int): Int {
        val v = u16(d, off)
        return if (v > 32767) v - 65536 else v
    }
}

/** Type de coque du bateau (valeurs canboat SEATALK_PILOT_HULL_TYPE, commande 0x6C/22). */
enum class HullType(val label: String, val code: Int) {
    SAIL("Voilier", 0),
    SAIL_SLOW("Voilier (virage lent)", 1),
    SAIL_CAT("Voilier catamaran", 2),
    POWER_SLOW("Moteur (virage lent)", 3),
    POWER_FAST("Moteur (virage rapide)", 4),
    POWER("Moteur", 8);

    companion object {
        fun fromCode(code: Int): HullType? = values().firstOrNull { it.code == code }
    }
}

/**
 * Type de barre (commande 0x6C/23). Les codes numériques ne sont pas documentés publiquement :
 * ordre du menu dockside du p70, À VALIDER sur l'ACU-200.
 */
enum class DriveType(val label: String, val code: Int) {
    HYDRO_T1("Hydraulique Type 1", 0),
    HYDRO_T2("Hydraulique Type 2", 1),
    HYDRO_T3("Hydraulique Type 3", 2),
    LINEAR("Mécanique linéaire", 3),
    ROTARY("Mécanique rotatif", 4),
    STERN("Stern drive I/O", 5);

    companion object {
        fun fromCode(code: Int): DriveType? = values().firstOrNull { it.code == code }
    }
}

/**
 * Reconstitue les messages NMEA 2000 « fast-packet » reçus trame par trame (8 octets de données
 * chacun) : une trame dont le premier octet a son bit 7 à 1 démarre un message (0x80 | taille
 * totale), les suivantes portent un compteur 1, 2, 3… ; une trame sans bit 7 et sans message
 * en cours est un message complet à elle seule (≤ 8 octets).
 */
class FastPacketReassembler {
    private var pending: ArrayList<Int>? = null
    private var total = 0
    private var expectedSeq = 0

    /** Abandonne un éventuel message en cours de réception (nouvelle connexion, changement de mode). */
    fun reset() {
        pending = null
    }

    /** Retourne (PGN, charge utile) quand un message est complet, sinon null. */
    fun feed(pgn: Int, data: ByteArray): Pair<Int, List<Int>>? {
        if (data.size < 8) return null
        val b0 = data[0].toInt() and 0xFF
        return if (b0 and 0x80 != 0) {
            total = b0 and 0x7F
            expectedSeq = 1
            pending = ArrayList(data.copyOfRange(1, 8).map { it.toInt() and 0xFF })
            if (pending!!.size >= total) finish(pgn) else null
        } else if (pending != null && (b0 and 0x0F) == expectedSeq) {
            data.copyOfRange(1, 8).forEach { pending!!.add(it.toInt() and 0xFF) }
            expectedSeq++
            if (pending!!.size >= total) finish(pgn) else null
        } else {
            pending = null
            pgn to data.map { it.toInt() and 0xFF }
        }
    }

    private fun finish(pgn: Int): Pair<Int, List<Int>>? {
        val p = pending ?: return null
        pending = null
        return pgn to p.take(total)
    }
}
