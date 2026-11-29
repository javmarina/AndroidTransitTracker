package com.javmarina.gtfs.internal

import com.javmarina.gtfs.model.Arrival
import com.javmarina.gtfs.model.ArrivalQuery
import com.javmarina.gtfs.model.DirectionOption
import com.javmarina.gtfs.model.FeedMetadata
import com.javmarina.gtfs.model.Route
import com.javmarina.gtfs.model.Stop
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/**
 * Executes indexed SQLite lookups and static timetable queries (including post-midnight
 * trips and GTFS `frequencies.txt` headway expansion).
 */
internal class StaticScheduleEngine(
    private val db: SqlDatabase,
    val metadata: FeedMetadata
) {
    private val serviceCalendar = ServiceCalendar(db, metadata)
    val zoneId: ZoneId = try {
        ZoneId.of(metadata.timezone)
    } catch (_: Exception) {
        ZoneId.systemDefault()
    }

    internal data class TripLookupInfo(
        val tripPk: Int,
        val tripId: String,
        val route: Route,
        val headsign: String,
        val directionId: Int?,
        val terminalStop: Stop?
    )

    // --- Route lookups ---

    fun getRoute(routeId: String): Route? {
        db.rawQuery(
            "SELECT route_id, short_name, long_name, route_type, color, text_color FROM routes WHERE route_id = ? LIMIT 1",
            arrayOf(routeId)
        ).use { c ->
            return if (c.moveToNext()) readRoute(c, 0) else null
        }
    }

    fun getRoutePk(routeId: String): Int? {
        db.rawQuery("SELECT pk FROM routes WHERE route_id = ? LIMIT 1", arrayOf(routeId)).use { c ->
            return if (c.moveToNext()) c.getInt(0) else null
        }
    }

    fun findRoutesByShortName(shortName: String): List<Route> {
        val result = ArrayList<Route>()
        db.rawQuery(
            "SELECT route_id, short_name, long_name, route_type, color, text_color FROM routes WHERE short_name = ? COLLATE NOCASE ORDER BY route_id",
            arrayOf(shortName)
        ).use { c ->
            while (c.moveToNext()) {
                result.add(readRoute(c, 0))
            }
        }
        return result
    }

    fun getAllRoutes(): List<Route> {
        val result = ArrayList<Route>()
        db.rawQuery(
            "SELECT route_id, short_name, long_name, route_type, color, text_color FROM routes ORDER BY short_name, route_id"
        ).use { c ->
            while (c.moveToNext()) {
                result.add(readRoute(c, 0))
            }
        }
        return result
    }

    // --- Stop lookups ---

    fun getStop(stopId: String): Stop? {
        db.rawQuery(
            "SELECT stop_id, stop_code, stop_name, stop_lat, stop_lon, location_type, parent_station, platform_code FROM stops WHERE stop_id = ? LIMIT 1",
            arrayOf(stopId)
        ).use { c ->
            return if (c.moveToNext()) readStop(c, 0) else null
        }
    }

    fun findStopsByName(query: String, exactMatch: Boolean, limit: Int): List<Stop> {
        val result = ArrayList<Stop>()
        val sql = if (exactMatch) {
            "SELECT stop_id, stop_code, stop_name, stop_lat, stop_lon, location_type, parent_station, platform_code FROM stops WHERE stop_name = ? COLLATE NOCASE ORDER BY location_type DESC, stop_id LIMIT ?"
        } else {
            "SELECT stop_id, stop_code, stop_name, stop_lat, stop_lon, location_type, parent_station, platform_code FROM stops WHERE stop_name LIKE ? COLLATE NOCASE ORDER BY location_type DESC, stop_name, stop_id LIMIT ?"
        }
        val arg = if (exactMatch) query else "%$query%"
        db.rawQuery(sql, arrayOf(arg, limit.toString())).use { c ->
            while (c.moveToNext()) {
                result.add(readStop(c, 0))
            }
        }
        return result
    }

    fun getChildStops(parentStationId: String): List<Stop> {
        val result = ArrayList<Stop>()
        db.rawQuery(
            "SELECT stop_id, stop_code, stop_name, stop_lat, stop_lon, location_type, parent_station, platform_code FROM stops WHERE parent_station = ? ORDER BY platform_code, stop_id",
            arrayOf(parentStationId)
        ).use { c ->
            while (c.moveToNext()) {
                result.add(readStop(c, 0))
            }
        }
        return result
    }

    fun getAllStops(): List<Stop> {
        val result = ArrayList<Stop>()
        db.rawQuery(
            "SELECT stop_id, stop_code, stop_name, stop_lat, stop_lon, location_type, parent_station, platform_code FROM stops ORDER BY stop_name, stop_id"
        ).use { c ->
            while (c.moveToNext()) {
                result.add(readStop(c, 0))
            }
        }
        return result
    }

    /**
     * Lists distinct stops served by [routeId], collapsing platform child stops to their parent
     * station when a parent station row exists in `stops`.
     */
    fun getStopsForRoute(routeId: String): List<Stop> {
        val routePk = getRoutePk(routeId) ?: return emptyList()
        val sql = """
            SELECT DISTINCT
                COALESCE(p.stop_id, s.stop_id) AS stop_id,
                COALESCE(p.stop_code, s.stop_code) AS stop_code,
                COALESCE(p.stop_name, s.stop_name) AS stop_name,
                COALESCE(p.stop_lat, s.stop_lat) AS stop_lat,
                COALESCE(p.stop_lon, s.stop_lon) AS stop_lon,
                COALESCE(p.location_type, s.location_type) AS location_type,
                COALESCE(p.parent_station, s.parent_station) AS parent_station,
                COALESCE(p.platform_code, s.platform_code) AS platform_code
            FROM trips t
            INNER JOIN stop_times st ON st.trip_pk = t.pk
            INNER JOIN stops s ON s.pk = st.stop_pk
            LEFT JOIN stops p ON p.stop_id = s.parent_station
            WHERE t.route_pk = ?
            ORDER BY stop_name COLLATE NOCASE, stop_id
        """.trimIndent()
        val result = ArrayList<Stop>()
        db.rawQuery(sql, arrayOf(routePk.toString())).use { c ->
            while (c.moveToNext()) {
                result.add(readStop(c, 0))
            }
        }
        return result
    }

    /**
     * Expands a stop_id to its own primary key plus all child stops whose `parent_station = stopId`.
     */
    fun expandStopPks(stopId: String): List<Int> {
        val pks = ArrayList<Int>(4)
        db.rawQuery(
            "SELECT pk FROM stops WHERE stop_id = ? OR parent_station = ?",
            arrayOf(stopId, stopId)
        ).use { c ->
            while (c.moveToNext()) {
                pks.add(c.getInt(0))
            }
        }
        return pks
    }

    /**
     * Expands a stop_id to its own stop_id plus all child stop_ids whose `parent_station = stopId`.
     */
    fun expandStopIds(stopId: String): Set<String> {
        val ids = HashSet<String>(4)
        db.rawQuery(
            "SELECT stop_id FROM stops WHERE stop_id = ? OR parent_station = ?",
            arrayOf(stopId, stopId)
        ).use { c ->
            while (c.moveToNext()) {
                c.getString(0)?.let { ids.add(it) }
            }
        }
        if (ids.isEmpty()) ids.add(stopId)
        return ids
    }

    /**
     * Lists distinct directions/destinations reachable from [stopId] (optionally filtered by [routeId]).
     */
    fun getDirections(stopId: String, routeId: String?): List<DirectionOption> {
        val stopPks = expandStopPks(stopId)
        if (stopPks.isEmpty()) return emptyList()

        val routePk = if (routeId != null) getRoutePk(routeId) ?: return emptyList() else null
        val stopPlaceholders = placeholders(stopPks.size)

        val sql = StringBuilder(
            """
            SELECT DISTINCT
                ds.stop_id, ds.stop_code, ds.stop_name, ds.stop_lat, ds.stop_lon, ds.location_type, ds.parent_station, ds.platform_code,
                t.headsign, t.direction_id
            FROM stop_times st
            INNER JOIN trips t ON t.pk = st.trip_pk
            INNER JOIN stops ds ON ds.pk = t.terminal_stop_pk
            WHERE st.stop_pk IN ($stopPlaceholders)
            """.trimIndent()
        )
        val args = ArrayList<String>(stopPks.size + 1)
        for (pk in stopPks) args.add(pk.toString())
        if (routePk != null) {
            sql.append(" AND t.route_pk = ?")
            args.add(routePk.toString())
        }
        sql.append(" ORDER BY ds.stop_name, t.headsign")

        val options = ArrayList<DirectionOption>()
        db.rawQuery(sql.toString(), args.toTypedArray()).use { c ->
            while (c.moveToNext()) {
                val destStop = readStop(c, 0)
                val headsign = c.getString(8).orEmpty()
                val dirId = if (c.isNull(9)) null else c.getInt(9)
                options.add(DirectionOption(destStop, headsign, dirId))
            }
        }
        return options
    }

    // --- Trip / RT support lookups ---

    fun getTripInfo(tripId: String): TripLookupInfo? {
        val sql = """
            SELECT
                t.pk, t.trip_id, t.headsign, t.direction_id,
                r.route_id, r.short_name, r.long_name, r.route_type, r.color, r.text_color,
                ds.stop_id, ds.stop_code, ds.stop_name, ds.stop_lat, ds.stop_lon, ds.location_type, ds.parent_station, ds.platform_code
            FROM trips t
            INNER JOIN routes r ON r.pk = t.route_pk
            LEFT JOIN stops ds ON ds.pk = t.terminal_stop_pk
            WHERE t.trip_id = ?
            LIMIT 1
        """.trimIndent()

        db.rawQuery(sql, arrayOf(tripId)).use { c ->
            if (!c.moveToNext()) return null
            val tripPk = c.getInt(0)
            val id = c.getString(1).orEmpty()
            val headsign = c.getString(2).orEmpty()
            val dirId = if (c.isNull(3)) null else c.getInt(3)
            val route = readRoute(c, 4)
            val terminalStop = if (c.isNull(10)) null else readStop(c, 10)
            return TripLookupInfo(tripPk, id, route, headsign, dirId, terminalStop)
        }
    }

    fun getScheduledArrivalSeconds(tripPk: Int, stopId: String): Int? {
        val sql = """
            SELECT st.arrival_sec
            FROM stop_times st
            INNER JOIN stops s ON s.pk = st.stop_pk
            WHERE st.trip_pk = ? AND s.stop_id = ?
            LIMIT 1
        """.trimIndent()
        db.rawQuery(sql, arrayOf(tripPk.toString(), stopId)).use { c ->
            return if (c.moveToNext()) c.getInt(0) else null
        }
    }

    /**
     * Checks whether [routeId] has any static trip serving [stopId] (and optionally terminating at
     * [destinationStopId]). Used to disambiguate GTFS-RT trips that omit `route_id` and are absent
     * from an outdated static zip.
     */
    fun routeServesStop(routeId: String, stopId: String, destinationStopId: String?): Boolean {
        val routePk = getRoutePk(routeId) ?: return false
        val stopPks = expandStopPks(stopId)
        if (stopPks.isEmpty()) return false
        val destPks = if (destinationStopId != null) expandStopPks(destinationStopId) else emptyList()

        val sql = StringBuilder(
            """
            SELECT 1
            FROM stop_times st
            INNER JOIN trips t ON t.pk = st.trip_pk
            WHERE t.route_pk = ? AND st.stop_pk IN (${placeholders(stopPks.size)})
            """.trimIndent()
        )
        val args = ArrayList<String>()
        args.add(routePk.toString())
        for (pk in stopPks) args.add(pk.toString())
        if (destPks.isNotEmpty()) {
            sql.append(" AND t.terminal_stop_pk IN (${placeholders(destPks.size)})")
            for (pk in destPks) args.add(pk.toString())
        }
        sql.append(" LIMIT 1")

        db.rawQuery(sql.toString(), args.toTypedArray()).use { c ->
            return c.moveToNext()
        }
    }

    // --- Static schedule arrival query ---

    fun queryStaticArrivals(
        query: ArrivalQuery,
        nowEpochSeconds: Long,
        lookbackSeconds: Long = 0L
    ): List<Arrival> {
        val stopPks = expandStopPks(query.stopId)
        if (stopPks.isEmpty()) return emptyList()

        val routePk = if (query.routeId != null) {
            getRoutePk(query.routeId) ?: return emptyList()
        } else {
            null
        }

        val destPks = if (query.destinationStopId != null) {
            expandStopPks(query.destinationStopId).also { if (it.isEmpty()) return emptyList() }
        } else {
            null
        }

        val windowStartEpoch = nowEpochSeconds - lookbackSeconds
        val windowEndEpoch = nowEpochSeconds + query.windowSeconds

        val zonedNow = Instant.ofEpochSecond(nowEpochSeconds).atZone(zoneId)
        val today = zonedNow.toLocalDate()
        val serviceDates = listOf(today.minusDays(1), today, today.plusDays(1))

        val arrivals = ArrayList<Arrival>()

        for (serviceDate in serviceDates) {
            val dayMidnightEpoch = GtfsTime.serviceDayMidnightEpochSeconds(serviceDate, zoneId)
            val rawMinSec = windowStartEpoch - dayMidnightEpoch
            val rawMaxSec = windowEndEpoch - dayMidnightEpoch

            // Skip service days that cannot overlap the query window
            if (rawMaxSec < 0 || rawMinSec > MAX_GTFS_SERVICE_SECONDS) continue

            val minSec = rawMinSec.coerceAtLeast(0L).toInt()
            val maxSec = rawMaxSec.coerceAtMost(MAX_GTFS_SERVICE_SECONDS.toLong()).toInt()

            val active = serviceCalendar.getActiveServices(serviceDate, query.allowExpiredFallback)
            if (active.serviceIds.isEmpty()) continue

            queryRegularTripsForDay(
                stopPks = stopPks,
                routePk = routePk,
                destPks = destPks,
                directionId = query.directionId,
                serviceIds = active.serviceIds,
                dayMidnightEpoch = dayMidnightEpoch,
                minSec = minSec,
                maxSec = maxSec,
                out = arrivals
            )

            if (metadata.hasFrequencies) {
                queryFrequencyTripsForDay(
                    stopPks = stopPks,
                    routePk = routePk,
                    destPks = destPks,
                    directionId = query.directionId,
                    serviceIds = active.serviceIds,
                    dayMidnightEpoch = dayMidnightEpoch,
                    minSec = minSec,
                    maxSec = maxSec,
                    out = arrivals
                )
            }
        }

        arrivals.sortBy { it.arrivalTimeEpochSeconds }
        return arrivals
    }

    private fun queryRegularTripsForDay(
        stopPks: List<Int>,
        routePk: Int?,
        destPks: List<Int>?,
        directionId: Int?,
        serviceIds: Set<String>,
        dayMidnightEpoch: Long,
        minSec: Int,
        maxSec: Int,
        out: MutableList<Arrival>
    ) {
        val inlineServicesInSql = serviceIds.size <= MAX_SQL_IN_SERVICES

        val sql = StringBuilder(
            """
            SELECT
                st.arrival_sec,
                t.trip_id, t.headsign, t.service_id,
                r.route_id, r.short_name, r.long_name, r.route_type, r.color, r.text_color,
                bs.stop_id, bs.stop_code, bs.stop_name, bs.stop_lat, bs.stop_lon, bs.location_type, bs.parent_station, bs.platform_code,
                ds.stop_id, ds.stop_code, ds.stop_name, ds.stop_lat, ds.stop_lon, ds.location_type, ds.parent_station, ds.platform_code
            FROM stop_times st
            INNER JOIN trips t ON t.pk = st.trip_pk
            INNER JOIN routes r ON r.pk = t.route_pk
            INNER JOIN stops bs ON bs.pk = st.stop_pk
            LEFT JOIN stops ds ON ds.pk = t.terminal_stop_pk
            WHERE st.stop_pk IN (${placeholders(stopPks.size)})
              AND st.arrival_sec BETWEEN ? AND ?
            """.trimIndent()
        )

        val args = ArrayList<String>(stopPks.size + 8 + if (inlineServicesInSql) serviceIds.size else 0)
        for (pk in stopPks) args.add(pk.toString())
        args.add(minSec.toString())
        args.add(maxSec.toString())

        if (routePk != null) {
            sql.append(" AND t.route_pk = ?")
            args.add(routePk.toString())
        }
        if (destPks != null) {
            sql.append(" AND t.terminal_stop_pk IN (${placeholders(destPks.size)})")
            for (pk in destPks) args.add(pk.toString())
        }
        if (directionId != null) {
            sql.append(" AND t.direction_id = ?")
            args.add(directionId.toString())
        }
        if (inlineServicesInSql) {
            sql.append(" AND t.service_id IN (${placeholders(serviceIds.size)})")
            for (sid in serviceIds) args.add(sid)
        }
        if (metadata.hasFrequencies) {
            sql.append(" AND NOT EXISTS (SELECT 1 FROM frequencies f WHERE f.trip_pk = t.pk)")
        }

        db.rawQuery(sql.toString(), args.toTypedArray()).use { c ->
            while (c.moveToNext()) {
                val serviceId = c.getString(3).orEmpty()
                if (!inlineServicesInSql && serviceId !in serviceIds) continue

                val arrSec = c.getInt(0)
                val arrivalEpoch = dayMidnightEpoch + arrSec
                val tripId = c.getString(1).orEmpty()
                val headsign = c.getString(2).orEmpty()
                val route = readRoute(c, 4)
                val boardStop = readStop(c, 10)
                val destStop = if (c.isNull(18)) null else readStop(c, 18)

                out.add(
                    Arrival(
                        arrivalTimeEpochSeconds = arrivalEpoch,
                        scheduledTimeEpochSeconds = arrivalEpoch,
                        delaySeconds = null,
                        isLive = false,
                        route = route,
                        stop = boardStop,
                        destination = destStop,
                        tripId = tripId,
                        tripHeadsign = headsign
                    )
                )
            }
        }
    }

    private fun queryFrequencyTripsForDay(
        stopPks: List<Int>,
        routePk: Int?,
        destPks: List<Int>?,
        directionId: Int?,
        serviceIds: Set<String>,
        dayMidnightEpoch: Long,
        minSec: Int,
        maxSec: Int,
        out: MutableList<Arrival>
    ) {
        val sql = StringBuilder(
            """
            SELECT
                f.start_sec, f.end_sec, f.headway_sec,
                st.arrival_sec, t.first_departure_sec,
                t.trip_id, t.headsign, t.service_id,
                r.route_id, r.short_name, r.long_name, r.route_type, r.color, r.text_color,
                bs.stop_id, bs.stop_code, bs.stop_name, bs.stop_lat, bs.stop_lon, bs.location_type, bs.parent_station, bs.platform_code,
                ds.stop_id, ds.stop_code, ds.stop_name, ds.stop_lat, ds.stop_lon, ds.location_type, ds.parent_station, ds.platform_code
            FROM frequencies f
            INNER JOIN trips t ON t.pk = f.trip_pk
            INNER JOIN stop_times st ON st.trip_pk = t.pk
            INNER JOIN routes r ON r.pk = t.route_pk
            INNER JOIN stops bs ON bs.pk = st.stop_pk
            LEFT JOIN stops ds ON ds.pk = t.terminal_stop_pk
            WHERE st.stop_pk IN (${placeholders(stopPks.size)})
            """.trimIndent()
        )

        val args = ArrayList<String>()
        for (pk in stopPks) args.add(pk.toString())

        if (routePk != null) {
            sql.append(" AND t.route_pk = ?")
            args.add(routePk.toString())
        }
        if (destPks != null) {
            sql.append(" AND t.terminal_stop_pk IN (${placeholders(destPks.size)})")
            for (pk in destPks) args.add(pk.toString())
        }
        if (directionId != null) {
            sql.append(" AND t.direction_id = ?")
            args.add(directionId.toString())
        }

        db.rawQuery(sql.toString(), args.toTypedArray()).use { c ->
            while (c.moveToNext()) {
                val serviceId = c.getString(7).orEmpty()
                if (serviceId !in serviceIds) continue

                val startSec = c.getInt(0)
                val endSec = c.getInt(1)
                val headwaySec = c.getInt(2)
                if (headwaySec <= 0 || endSec <= startSec) continue

                val templateArrSec = c.getInt(3)
                val firstDepSec = if (c.isNull(4)) templateArrSec else c.getInt(4)
                val offset = (templateArrSec - firstDepSec).coerceAtLeast(0)

                val tripId = c.getString(5).orEmpty()
                val headsign = c.getString(6).orEmpty()
                val route = readRoute(c, 8)
                val boardStop = readStop(c, 14)
                val destStop = if (c.isNull(22)) null else readStop(c, 22)

                // Compute first k such that startSec + k * headwaySec + offset >= minSec
                val firstK = if (minSec <= startSec + offset) {
                    0
                } else {
                    (minSec - (startSec + offset) + headwaySec - 1) / headwaySec
                }

                var k = firstK
                while (true) {
                    val depAtOrigin = startSec + k * headwaySec
                    if (depAtOrigin >= endSec) break
                    val arrSec = depAtOrigin + offset
                    if (arrSec > maxSec) break
                    if (arrSec >= minSec) {
                        val arrivalEpoch = dayMidnightEpoch + arrSec
                        out.add(
                            Arrival(
                                arrivalTimeEpochSeconds = arrivalEpoch,
                                scheduledTimeEpochSeconds = arrivalEpoch,
                                delaySeconds = null,
                                isLive = false,
                                route = route,
                                stop = boardStop,
                                destination = destStop,
                                tripId = "$tripId@$depAtOrigin",
                                tripHeadsign = headsign
                            )
                        )
                    }
                    k++
                }
            }
        }
    }

    private fun readRoute(c: SqlCursor, offset: Int): Route {
        return Route(
            routeId = c.getString(offset).orEmpty(),
            shortName = c.getString(offset + 1).orEmpty(),
            longName = c.getString(offset + 2).orEmpty(),
            type = c.getInt(offset + 3),
            color = c.getString(offset + 4).orEmpty(),
            textColor = c.getString(offset + 5).orEmpty()
        )
    }

    private fun readStop(c: SqlCursor, offset: Int): Stop {
        return Stop(
            stopId = c.getString(offset).orEmpty(),
            code = c.getString(offset + 1).orEmpty(),
            name = c.getString(offset + 2).orEmpty(),
            latitude = if (c.isNull(offset + 3)) null else c.getDouble(offset + 3),
            longitude = if (c.isNull(offset + 4)) null else c.getDouble(offset + 4),
            locationType = c.getInt(offset + 5),
            parentStation = if (c.isNull(offset + 6)) null else c.getString(offset + 6),
            platformCode = c.getString(offset + 7).orEmpty()
        )
    }

    private fun placeholders(count: Int): String {
        if (count <= 0) return ""
        val sb = StringBuilder(count * 2 - 1)
        for (i in 0 until count) {
            if (i > 0) sb.append(',')
            sb.append('?')
        }
        return sb.toString()
    }

    companion object {
        private const val MAX_GTFS_SERVICE_SECONDS = 36 * 3600
        private const val MAX_SQL_IN_SERVICES = 400
    }
}
