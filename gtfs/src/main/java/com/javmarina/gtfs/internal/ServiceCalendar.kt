package com.javmarina.gtfs.internal

import com.javmarina.gtfs.model.FeedMetadata
import java.time.LocalDate
import java.time.temporal.ChronoUnit

/**
 * Resolves active GTFS service IDs for a given date from `calendar` and `calendar_dates`,
 * with optional same-weekday fallback when a static feed's dates have expired.
 */
internal class ServiceCalendar(
    private val db: SqlDatabase,
    private val metadata: FeedMetadata
) {

    data class ActiveServices(
        val requestedDate: LocalDate,
        val effectiveDate: LocalDate,
        val serviceIds: Set<String>,
        val usedExpiredFallback: Boolean
    )

    fun getActiveServices(date: LocalDate, allowExpiredFallback: Boolean): ActiveServices {
        val exact = queryExactDate(date)
        if (exact.isNotEmpty() || !allowExpiredFallback) {
            return ActiveServices(date, date, exact, usedExpiredFallback = false)
        }

        val minDateInt = metadata.minServiceDate
        val maxDateInt = metadata.maxServiceDate
        if (minDateInt == null || maxDateInt == null) {
            return ActiveServices(date, date, emptySet(), usedExpiredFallback = false)
        }

        val minDate = GtfsTime.intToLocalDate(minDateInt)
        val maxDate = GtfsTime.intToLocalDate(maxDateInt)
        val targetDow = date.dayOfWeek

        // Only apply expired-feed fallback if date is outside the feed's active date span
        // or if the feed has no exact match on this date.
        val isAfterFeed = date.isAfter(maxDate)
        val isBeforeFeed = date.isBefore(minDate)

        // Anchor to nearest date inside [minDate, maxDate] with the same DayOfWeek
        var candidate = when {
            isAfterFeed -> findPreviousOrSameDayOfWeek(maxDate, targetDow)
            isBeforeFeed -> findNextOrSameDayOfWeek(minDate, targetDow)
            else -> date.minusWeeks(1)
        }

        val stepDays = if (isBeforeFeed) 7L else -7L
        for (attempt in 0 until 8) {
            if (candidate.isBefore(minDate) || candidate.isAfter(maxDate)) break
            val services = queryExactDate(candidate)
            if (services.isNotEmpty()) {
                return ActiveServices(date, candidate, services, usedExpiredFallback = true)
            }
            candidate = candidate.plusDays(stepDays)
        }

        // Last resort for very narrow feeds (e.g. < 7 days): pick the closest date with active services
        val nearest = findNearestActiveDate(date, minDate, maxDate)
        if (nearest != null) {
            val services = queryExactDate(nearest)
            if (services.isNotEmpty()) {
                return ActiveServices(date, nearest, services, usedExpiredFallback = true)
            }
        }

        return ActiveServices(date, date, emptySet(), usedExpiredFallback = false)
    }

    private fun queryExactDate(date: LocalDate): Set<String> {
        val dateInt = GtfsTime.localDateToInt(date)
        val dowBit = GtfsTime.dayOfWeekBit(date)
        val active = HashSet<String>()

        db.rawQuery(
            "SELECT service_id FROM calendar WHERE start_date <= ? AND end_date >= ? AND (days_mask & ?) != 0",
            arrayOf(dateInt.toString(), dateInt.toString(), dowBit.toString())
        ).use { cursor ->
            while (cursor.moveToNext()) {
                cursor.getString(0)?.let { active.add(it) }
            }
        }

        db.rawQuery(
            "SELECT service_id, exception_type FROM calendar_dates WHERE date = ?",
            arrayOf(dateInt.toString())
        ).use { cursor ->
            while (cursor.moveToNext()) {
                val serviceId = cursor.getString(0) ?: continue
                when (cursor.getInt(1)) {
                    1 -> active.add(serviceId)
                    2 -> active.remove(serviceId)
                }
            }
        }

        return active
    }

    private fun findNearestActiveDate(
        target: LocalDate,
        minDate: LocalDate,
        maxDate: LocalDate
    ): LocalDate? {
        val targetInt = GtfsTime.localDateToInt(target)
        val candidates = ArrayList<LocalDate>(4)

        db.rawQuery(
            "SELECT MAX(date) FROM calendar_dates WHERE exception_type = 1 AND date <= ?",
            arrayOf(targetInt.toString())
        ).use { c ->
            if (c.moveToNext() && !c.isNull(0)) {
                candidates.add(GtfsTime.intToLocalDate(c.getInt(0)))
            }
        }
        db.rawQuery(
            "SELECT MIN(date) FROM calendar_dates WHERE exception_type = 1 AND date >= ?",
            arrayOf(targetInt.toString())
        ).use { c ->
            if (c.moveToNext() && !c.isNull(0)) {
                candidates.add(GtfsTime.intToLocalDate(c.getInt(0)))
            }
        }
        candidates.add(maxDate)
        candidates.add(minDate)

        return candidates.minByOrNull { kotlin.math.abs(ChronoUnit.DAYS.between(target, it)) }
    }

    private fun findPreviousOrSameDayOfWeek(from: LocalDate, target: java.time.DayOfWeek): LocalDate {
        val diff = (from.dayOfWeek.value - target.value + 7) % 7
        return from.minusDays(diff.toLong())
    }

    private fun findNextOrSameDayOfWeek(from: LocalDate, target: java.time.DayOfWeek): LocalDate {
        val diff = (target.value - from.dayOfWeek.value + 7) % 7
        return from.plusDays(diff.toLong())
    }
}
