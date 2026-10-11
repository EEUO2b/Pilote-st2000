package fr.pilote.st2000

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NmeaTest {

    @Test
    fun parseRmc() {
        val u = Nmea.parse("\$GPRMC,123519,A,4807.038,N,01131.000,E,022.4,084.4,230394,003.1,W*6A") as GpsUpdate
        assertEquals(84.4, u.cog!!, 0.01)
        assertEquals(22.4, u.sog!!, 0.01)
        assertTrue(u.valid)
    }

    @Test
    fun parseRmcWithoutFix() {
        val u = Nmea.parse("\$GPRMC,123519,V,,,,,,,230394,,*33") as GpsUpdate
        assertEquals(false, u.valid)
        assertNull(u.cog)
    }

    @Test
    fun parseVtg() {
        val u = Nmea.parse("\$GPVTG,054.7,T,034.4,M,005.5,N,010.2,K*48") as GpsUpdate
        assertEquals(54.7, u.cog!!, 0.01)
        assertEquals(5.5, u.sog!!, 0.01)
    }

    @Test
    fun parseHdt() {
        val u = Nmea.parse("\$HEHDT,274.07,T*19") as HeadingUpdate
        assertEquals(274.07, u.degrees, 0.001)
        assertEquals(false, u.magnetic)
    }

    @Test
    fun rejectBadChecksumAndStalk() {
        assertNull(Nmea.parse("\$GPRMC,123519,A,4807.038,N,01131.000,E,022.4,084.4,230394,003.1,W*00"))
        assertNull(Nmea.parse("\$STALK,84,76,C7,28,02,00,FE,00,08"))
    }

    @Test
    fun decodeHeading9C() {
        // même codage que le datagramme 84 : 285° = U=7, VW=07
        assertEquals(285, SeaTalkCodec.decodeHeading9C(listOf(0x9C, 0x71, 0x07, 0x00)))
    }

    @Test
    fun parseMwvApparent() {
        val u = Nmea.parse("\$WIMWV,045.0,R,12.5,N,A*14") as WindUpdate
        assertEquals(45.0, u.angleDeg, 0.01)
        assertEquals(12.5, u.speedKnots, 0.01)
        assertTrue(u.apparent)
    }

    @Test
    fun parseMwvTrue() {
        val u = Nmea.parse("\$WIMWV,120.0,T,8.0,N,A*2E") as WindUpdate
        assertEquals(120.0, u.angleDeg, 0.01)
        assertEquals(false, u.apparent)
    }

    @Test
    fun parseMwvInvalidIgnored() {
        assertNull(Nmea.parse("\$WIMWV,045.0,R,12.5,N,V*03"))
    }

    @Test
    fun parseVwr() {
        // côté R : l'angle 0-360 est identique à l'angle 0-180 fourni.
        val u = Nmea.parse("\$IIVWR,090.0,R,10.0,N,,,,*77") as WindUpdate
        assertEquals(90.0, u.angleDeg, 0.01)
        assertEquals(10.0, u.speedKnots, 0.01)
        assertTrue(u.apparent)
    }

    @Test
    fun parseVwtLeftSide() {
        // côté L (bâbord) : l'angle 0-180 est reflété en 360-angle.
        val u = Nmea.parse("\$IIVWT,100.0,L,7.5,N,,,,*54") as WindUpdate
        assertEquals(260.0, u.angleDeg, 0.01)
        assertEquals(false, u.apparent)
    }

    @Test
    fun parseMtw() {
        val u = Nmea.parse("\$IIMTW,18.4,C*1E") as WaterTempUpdate
        assertEquals(18.4, u.celsius, 0.01)
    }

    @Test
    fun windMathComputesTrueWind() {
        // Vent apparent 45° tribord avant à 15 nd, bateau à 6 nd : vent réel attendu ≈ 32,6° / 19,7 nd.
        val (angle, speed) = WindMath.trueWind(45.0, 15.0, 6.0)
        assertEquals(32.57, angle, 0.05)
        assertEquals(19.70, speed, 0.05)
    }

    @Test
    fun decodeApparentWindAngleAndSpeed() {
        // 134° codé sur 2 octets (XX=12, YY=1 → (12+1*256)/2 = 134)
        assertEquals(134.0, SeaTalkCodec.decodeApparentWindAngle(listOf(0x10, 0x01, 12, 1))!!, 0.01)
        // 12,3 nœuds : XX=12 (partie entière), YY bits 0-3 = 3 (dixièmes)
        assertEquals(12.3, SeaTalkCodec.decodeApparentWindSpeed(listOf(0x11, 0x01, 12, 3))!!, 0.01)
    }
}
