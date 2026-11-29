package com.javmarina.gtfs.internal

import java.time.LocalDate
import java.time.ZoneId

/**
 * Allocation-free parsers and date helpers for GTFS time/date formats.
 */
internal object GtfsTime {

    const val SECONDS_PER_DAY = 86_400

    /**
     * Parses a GTFS time string ("HH:MM:SS" or "H:MM:SS", supporting hours >= 24)
     * into seconds since service-day midnight. Returns -1 if blank or malformed.
     */
    fun parseTimeToSeconds(raw: String): Int {
        var start = 0
        var end = raw.length
        while (start < end && raw[start] <= ' ') start++
        while (end > start && raw[end - 1] <= ' ') end--
        if (end - start < 7) return -1

        val firstColon = raw.indexOf(':', start)
        if (firstColon <= start || firstColon >= end - 4) return -1
        val secondColon = raw.indexOf(':', firstColon + 1)
        if (secondColon <= firstColon + 1 || secondColon >= end - 1) return -1

        val hours = parseNonNegativeInt(raw, start, firstColon)
        val minutes = parseNonNegativeInt(raw, firstColon + 1, secondColon)
        val seconds = parseNonNegativeInt(raw, secondColon + 1, end)
        if (hours < 0 || minutes !in 0..59 || seconds !in 0..59) return -1

        return hours * 3600 + minutes * 60 + seconds
    }

    /**
     * Parses a GTFS date ("YYYYMMDD") into an integer (e.g. 20260323), or -1 if invalid.
     */
    fun parseDateToInt(raw: String): Int {
        var start = 0
        var end = raw.length
        while (start < end && raw[start] <= ' ') start++
        while (end > start && raw[end - 1] <= ' ') end--
        if (end - start != 8) return -1
        val value = parseNonNegativeInt(raw, start, end)
        if (value < 19000101) return -1
        val month = (value / 100) % 100
        val day = value % 100
        if (month !in 1..12 || day !in 1..31) return -1
        return value
    }

    fun localDateToInt(date: LocalDate): Int {
        return date.year * 10000 + date.monthValue * 100 + date.dayOfMonth
    }

    fun intToLocalDate(yyyymmdd: Int): LocalDate {
        val year = yyyymmdd / 10000
        val month = (yyyymmdd / 100) % 100
        val day = yyyymmdd % 100
        return LocalDate.of(year, month, day)
    }

    /**
     * GTFS defines service-day midnight as "noon minus 12 hours" in the agency's timezone
     * so times remain consistent across Daylight Saving Time transitions.
     */
    fun serviceDayMidnightEpochSeconds(serviceDate: LocalDate, zoneId: ZoneId): Long {
        return serviceDate.atTime(12, 0).atZone(zoneId).minusHours(12).toEpochSecond()
    }

    /**
     * Normalizes a GTFS route hex color to 6 uppercase hex characters without a leading '#'.
     */
    fun normalizeHexColor(raw: String, defaultHex: String): String {
        val cleaned = raw.trim().removePrefix("#").uppercase()
        if (cleaned.length != 6) return defaultHex
        for (c in cleaned) {
            val valid = (c in '0'..'9') || (c in 'A'..'F')
            if (!valid) return defaultHex
        }
        return cleaned
    }

    /**
     * Converts [java.time.DayOfWeek] (MONDAY=1..SUNDAY=7) to a single bit (bit 0=Mon .. bit 6=Sun).
     */
    fun dayOfWeekBit(date: LocalDate): Int = 1 shl (date.dayOfWeek.value - 1)

    private fun parseNonNegativeInt(s: String, start: Int, end: Int): Int {
        if (start >= end) return -1
        var acc = 0
        for (i in start until end) {
            val d = s[i] - '0'
            if (d !in 0..9) return -1
            acc = acc * 10 + d
        }
        return acc
    }
}
