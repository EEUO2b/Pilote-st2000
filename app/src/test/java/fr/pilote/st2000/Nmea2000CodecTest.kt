package fr.pilote.st2000

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class Nmea2000CodecTest {

    private fun hex(b: ByteArray): String = Nmea2000Codec.toHex(b)

    @Test
    fun commandCanIdIsPgn126208Global() {
        // PGN 126208 = 0x1ED00 : DP=1, PF=0xED, PS=0xFF (destination globale), priorité 3, SA=0x01.
        assertEquals(0x0EEDFF01.toInt(), Nmea2000Codec.commandCanId())
    }

    @Test
    fun commandPayloadEmbedsSeatalkKeystroke() {
        assertEquals(listOf(0x01, 0x86, 0x11, 0x01, 0xFE), Nmea2000Codec.commandPayload(PilotCommand.AUTO))
        assertEquals(listOf(0x01, 0x86, 0x11, 0x02, 0xFD), Nmea2000Codec.commandPayload(PilotCommand.STANDBY))
    }

    @Test
    fun shortPayloadFitsInSingleCanFrame() {
        val frames = Nmea2000Codec.commandFrames(PilotCommand.AUTO)
        assertEquals(1, frames.size)
        // 4 octets d'identifiant 29 bits (poids fort d'abord) + 8 octets de données, complétés de zéros.
        assertEquals("0E ED FF 01 01 86 11 01 FE 00 00 00", hex(frames[0]))
    }

    @Test
    fun longPayloadUsesFastPacket() {
        val frames = Nmea2000Codec.frames(Nmea2000Codec.commandCanId(), (1..9).toList())
        assertEquals(2, frames.size)
        // Première trame : 0x80 | 9 = 0x89, puis 7 octets de données.
        assertEquals("0E ED FF 01 89 01 02 03 04 05 06 07", hex(frames[0]))
        // Seconde trame : compteur 1, puis les 2 octets restants.
        assertEquals("0E ED FF 01 01 08 09 00 00 00 00 00", hex(frames[1]))
    }

    @Test
    fun parseHexAcceptsSpacesAndCase() {
        assertEquals(listOf(0x01, 0x86, 0x11, 0x07, 0xF8), Nmea2000Codec.parseHex("01 86 11 07 F8"))
        assertEquals(listOf(0x01, 0x86, 0x11, 0x07, 0xF8), Nmea2000Codec.parseHex("0186110 7f8"))
        assertNull(Nmea2000Codec.parseHex("01 86 ZZ"))
        assertNull(Nmea2000Codec.parseHex("012"))
        assertNull(Nmea2000Codec.parseHex(""))
    }

    @Test
    fun framesRejectEmptyOrTooLongPayload() {
        assertTrue(try { Nmea2000Codec.frames(Nmea2000Codec.commandCanId(), emptyList()); false } catch (e: IllegalArgumentException) { true })
        assertTrue(try { Nmea2000Codec.frames(Nmea2000Codec.commandCanId(), List(224) { 0 }); false } catch (e: IllegalArgumentException) { true })
    }
}
