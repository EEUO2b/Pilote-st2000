package fr.pilote.st2000

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SeaTalkCodecTest {

    @Test
    fun encodeKeystrokes() {
        assertEquals("\$STALK,86,11,07,F8*36", SeaTalkCodec.toStalk(PilotCommand.PLUS_1.datagram))
        assertEquals("\$STALK,86,11,05,FA*4D", SeaTalkCodec.toStalk(PilotCommand.MINUS_1.datagram))
        assertEquals("\$STALK,86,11,01,FE*4D", SeaTalkCodec.toStalk(PilotCommand.AUTO.datagram))
        assertEquals("\$STALK,86,11,02,FD*4F", SeaTalkCodec.toStalk(PilotCommand.STANDBY.datagram))
        assertEquals("\$STALK,86,11,03,FC*49", SeaTalkCodec.toStalk(PilotCommand.TRACK.datagram))
        assertEquals("\$STALK,86,11,23,DC*49", SeaTalkCodec.toStalk(PilotCommand.VANE.datagram))
    }

    @Test
    fun parseRoundTrip() {
        val line = SeaTalkCodec.toStalk(PilotCommand.PLUS_10.datagram)
        assertEquals(PilotCommand.PLUS_10.datagram, SeaTalkCodec.parseStalk(line))
    }

    @Test
    fun parseRejectsBadChecksumAndOtherSentences() {
        assertNull(SeaTalkCodec.parseStalk("\$STALK,86,11,07,F8*00"))
        assertNull(SeaTalkCodec.parseStalk("\$GPRMC,123519,A,4807.038,N,01131.000,E,022.4,084.4,230394,003.1,W*6A"))
    }

    @Test
    fun decodeAutoFrame() {
        // cap 285°, cap visé 290°, Auto, barre 2° à gauche
        val frame = SeaTalkCodec.decodePilotFrame(
            listOf(0x84, 0x76, 0xC7, 0x28, 0x02, 0x00, 0xFE, 0x00, 0x08)
        )!!
        assertEquals(285, frame.heading)
        assertEquals(290, frame.target)
        assertEquals(PilotMode.AUTO, frame.mode)
        assertEquals(-2, frame.rudder)
    }

    @Test
    fun decodeStandbyFrame() {
        val frame = SeaTalkCodec.decodePilotFrame(
            listOf(0x84, 0x76, 0xC7, 0x28, 0x00, 0x00, 0x00, 0x00, 0x08)
        )!!
        assertEquals(PilotMode.STANDBY, frame.mode)
    }
}
