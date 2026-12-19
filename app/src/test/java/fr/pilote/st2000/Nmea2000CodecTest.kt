package fr.pilote.st2000

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.assertFalse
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

    @Test
    fun pgnOfHandlesPdu1AndPdu2() {
        // PDU1 (PF=0xED < 240) : PS exclu du PGN. PDU2 (PF=0xF6 ≥ 240) : PS = extension de groupe.
        assertEquals(126208, Nmea2000Codec.pgnOf(0x0EEDFF01.toInt()))
        assertEquals(128767, Nmea2000Codec.pgnOf(0x0EF6FF01.toInt()))
    }

    @Test
    fun decodeHeadingPgn127250() {
        // cap 90° (15708 x 0,0001 rad), référence 0 = vrai
        val u = Nmea2000Codec.decodePgn(127250, byteArrayOf(0, 0x5C, 0x3D, 0, 0, 0, 0, 0)) as HeadingUpdate
        assertEquals(90.0, u.degrees, 0.01)
        assertFalse(u.magnetic)
    }

    @Test
    fun decodeWindPgn130306() {
        // 5 m/s (500 x 0,01), angle 90°, référence 2 = apparent
        val u = Nmea2000Codec.decodePgn(130306, byteArrayOf(0, 0xF4.toByte(), 0x01, 0x5C, 0x3D, 0x02)) as WindUpdate
        assertEquals(90.0, u.angleDeg, 0.01)
        assertEquals(9.71922, u.speedKnots, 0.001)
        assertTrue(u.apparent)
    }

    @Test
    fun decodeSpeedPgn128259() {
        // 2,5 m/s sur l'eau -> nœuds, sans route (cog null)
        val u = Nmea2000Codec.decodePgn(128259, byteArrayOf(0, 0xFA.toByte(), 0x00)) as GpsUpdate
        assertEquals(null, u.cog)
        assertEquals(4.85961, u.sog!!, 0.001)
        assertTrue(u.valid)
    }

    @Test
    fun reassemblerSingleFrame() {
        val r = FastPacketReassembler()
        val out = r.feed(127250, byteArrayOf(1, 2, 3, 4, 5, 6, 7, 8))
        assertEquals(127250 to listOf(1, 2, 3, 4, 5, 6, 7, 8), out)
    }

    @Test
    fun reassemblerFastPacketAcrossTwoFrames() {
        val r = FastPacketReassembler()
        // 9 octets : première trame 0x89 (0x80 | 9) + 7 données, seconde compteur 1 + 2 données.
        assertNull(r.feed(130306, byteArrayOf(0x89.toByte(), 1, 2, 3, 4, 5, 6, 7)))
        assertEquals(130306 to listOf(1, 2, 3, 4, 5, 6, 7, 8, 9), r.feed(130306, byteArrayOf(1, 8, 9, 0, 0, 0, 0, 0)))
    }
}
