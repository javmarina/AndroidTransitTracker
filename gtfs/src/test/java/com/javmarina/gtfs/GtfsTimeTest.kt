package com.javmarina.gtfs

import com.javmarina.gtfs.internal.GtfsTime
import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime

class GtfsTimeTest {

    @Test
    fun parsesStandardAndPostMidnightTimes() {
        assertEquals(0, GtfsTime.parseTimeToSeconds("00:00:00"))
        assertEquals(5 * 3600 + 37 * 60, GtfsTime.parseTimeToSeconds("05:37:00"))
        assertEquals(9 * 3600 + 5 * 60 + 30, GtfsTime.parseTimeToSeconds("9:05:30"))
        assertEquals(25 * 3600 + 15 * 60 + 45, GtfsTime.parseTimeToSeconds("25:15:45"))
        assertEquals(-1, GtfsTime.parseTimeToSeconds(""))
        assertEquals(-1, GtfsTime.parseTimeToSeconds("12:65:00"))
        assertEquals(-1, GtfsTime.parseTimeToSeconds("bad"))
    }

    @Test
    fun parsesDatesAndRoundTrips() {
        assertEquals(20260323, GtfsTime.parseDateToInt("20260323"))
        assertEquals(LocalDate.of(2026, 3, 23), GtfsTime.intToLocalDate(20260323))
        assertEquals(20260323, GtfsTime.localDateToInt(LocalDate.of(2026, 3, 23)))
        assertEquals(-1, GtfsTime.parseDateToInt("20261301"))
        assertEquals(-1, GtfsTime.parseDateToInt("short"))
    }

    @Test
    fun handlesDstServiceDayMidnight() {
        // Europe/Madrid spring forward: 2026-03-29 clocks jump 02:00 -> 03:00 (UTC+1 -> UTC+2)
        // GTFS noon minus 12 hours: 12:00 CEST - 12h = 00:00 CEST (= 2026-03-28 22:00 UTC),
        // so 08:00:00 in GTFS maps to 08:00 CEST (06:00 UTC).
        val madrid = ZoneId.of("Europe/Madrid")
        val midnight = GtfsTime.serviceDayMidnightEpochSeconds(LocalDate.of(2026, 3, 29), madrid)
        val eightAm = ZonedDateTime.of(2026, 3, 29, 8, 0, 0, 0, madrid).toEpochSecond()
        assertEquals(eightAm, midnight + 8 * 3600)
    }

    @Test
    fun normalizesHexColors() {
        assertEquals("005A97", GtfsTime.normalizeHexColor("#005a97", "FFFFFF"))
        assertEquals("EF7900", GtfsTime.normalizeHexColor(" ef7900 ", "FFFFFF"))
        assertEquals("FFFFFF", GtfsTime.normalizeHexColor("", "FFFFFF"))
        assertEquals("000000", GtfsTime.normalizeHexColor("ZZZZZZ", "000000"))
    }
}
