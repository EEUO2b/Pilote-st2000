package fr.pilote.st2000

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

    /** Identifiant CAN 29 bits du PGN 126208 envoyé en destination globale (PS=0xFF). */
    fun commandCanId(): Int {
        val pf = (PGN_COMMAND shr 8) and 0xFF
        val dp = (PGN_COMMAND shr 16) and 0x1
        return (PRIORITY shl 26) or (dp shl 25) or (pf shl 16) or (0xFF shl 8) or SOURCE_ADDRESS
    }

    /** Trames CAN 12 octets à émettre pour une commande pilote (voir [frames]). */
    fun commandFrames(cmd: PilotCommand): List<ByteArray> = frames(commandCanId(), commandPayload(cmd))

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
}
