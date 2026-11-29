package com.javmarina.gtfs.internal

import com.google.transit.realtime.GtfsRealtime
import com.javmarina.gtfs.RealtimeSnapshot
import com.javmarina.gtfs.model.Arrival
import com.javmarina.gtfs.model.ArrivalQuery
import com.javmarina.gtfs.model.Route
import com.javmarina.gtfs.model.Stop
import java.time.Instant

/**
 * Merges GTFS-Realtime `TripUpdate` entities onto static timetable arrivals:
 * - Applies explicit realtime arrival/departure timestamps or relative delays.
 * - Drops CANCELED trips and SKIPPED stop time updates.
 * - Includes ADDED or unmatched RT trips (even when a static feed is slightly stale).
 * - Automatically falls back to static arrivals (`isLive = false`) when RT is absent or does not
 *   cover a trip.
 */
internal class RealtimeEngine(
    private val staticEngine: StaticScheduleEngine
) {

    fun getUpcomingArrivals(
        query: ArrivalQuery,
        nowEpochSeconds: Long,
        realtimeSnapshot: RealtimeSnapshot?
    ): List<Arrival> {
        // Look back 15 minutes in static schedule so delayed trains whose scheduled arrival
        // already passed can still be shifted forward by a GTFS-RT update.
        val lookbackSeconds = if (realtimeSnapshot != null) RT_DELAY_LOOKBACK_SECONDS else 0L
        val staticArrivals = staticEngine.queryStaticArrivals(query, nowEpochSeconds, lookbackSeconds)

        if (realtimeSnapshot == null) {
            return staticArrivals
                .asSequence()
                .filter { it.arrivalTimeEpochSeconds >= nowEpochSeconds }
                .take(query.limit)
                .toList()
        }

        val queriedStopIds = staticEngine.expandStopIds(query.stopId)
        val queriedDestIds = query.destinationStopId?.let { staticEngine.expandStopIds(it) }
        val queriedRoute = query.routeId?.let { staticEngine.getRoute(it) }

        val mergedByKey = LinkedHashMap<TripStopKey, Arrival>(staticArrivals.size + 16)
        for (arrival in staticArrivals) {
            mergedByKey[TripStopKey(arrival.tripId, arrival.stop.stopId)] = arrival
        }

        val canceledTrips = HashSet<String>()
        val skippedKeys = HashSet<TripStopKey>()
        var liveAddedCount = 0
        var matchedStaticTripCount = 0
        var maxLiveEpoch = Long.MIN_VALUE

        val feedMessage = realtimeSnapshot.feedMessage
        val nowLocalDate = Instant.ofEpochSecond(nowEpochSeconds).atZone(staticEngine.zoneId).toLocalDate()
        val todayMidnightEpoch = GtfsTime.serviceDayMidnightEpochSeconds(nowLocalDate, staticEngine.zoneId)

        for (entity in feedMessage.entityList) {
            if (!entity.hasTripUpdate()) continue
            val tripUpdate = entity.tripUpdate
            val tripDesc = tripUpdate.trip
            val tripId = tripDesc.tripId.orEmpty()

            if (tripDesc.hasScheduleRelationship() &&
                tripDesc.scheduleRelationship == GtfsRealtime.TripDescriptor.ScheduleRelationship.CANCELED
            ) {
                if (tripId.isNotEmpty()) canceledTrips.add(tripId)
                continue
            }

            val stopTimeUpdates = tripUpdate.stopTimeUpdateList
            if (stopTimeUpdates.isEmpty()) continue

            val rtLastStopId = stopTimeUpdates.last().stopId?.takeIf { it.isNotEmpty() }
            var staticTripInfo: StaticScheduleEngine.TripLookupInfo? = null
            var staticTripLoaded = false

            for (stu in stopTimeUpdates) {
                val stuStopId = stu.stopId.orEmpty()
                if (stuStopId !in queriedStopIds) continue

                val key = TripStopKey(tripId, stuStopId)
                if (stu.hasScheduleRelationship() &&
                    stu.scheduleRelationship == GtfsRealtime.TripUpdate.StopTimeUpdate.ScheduleRelationship.SKIPPED
                ) {
                    skippedKeys.add(key)
                    continue
                }

                val existingStatic = mergedByKey[key]
                if (!staticTripLoaded && tripId.isNotEmpty()) {
                    staticTripInfo = staticEngine.getTripInfo(tripId)
                    staticTripLoaded = true
                }

                // Resolve destination stop (prefer RT last stop if found in stops, else static terminal)
                val destinationStop: Stop? = when {
                    rtLastStopId != null -> staticEngine.getStop(rtLastStopId)
                        ?: existingStatic?.destination
                        ?: staticTripInfo?.terminalStop
                    else -> existingStatic?.destination ?: staticTripInfo?.terminalStop
                }

                // Check destination filter
                if (queriedDestIds != null) {
                    val destId = rtLastStopId ?: destinationStop?.stopId
                    if (destId == null || destId !in queriedDestIds) continue
                }

                // Check direction_id filter
                if (query.directionId != null) {
                    val effectiveDir = when {
                        tripDesc.hasDirectionId() -> tripDesc.directionId
                        staticTripInfo?.directionId != null -> staticTripInfo.directionId
                        else -> null
                    }
                    if (effectiveDir != null && effectiveDir != query.directionId) continue
                }

                // Resolve route
                val route = resolveRouteForRt(
                    tripDesc = tripDesc,
                    existingStatic = existingStatic,
                    staticTripInfo = staticTripInfo,
                    queriedRoute = queriedRoute,
                    boardStopId = stuStopId,
                    destinationStopId = rtLastStopId ?: destinationStop?.stopId
                ) ?: continue

                // Check route filter
                if (query.routeId != null && route.routeId != query.routeId) continue

                // Resolve scheduled time (for delay calculation)
                val scheduledEpoch: Long? = existingStatic?.scheduledTimeEpochSeconds
                    ?: computeScheduledEpoch(tripDesc, staticTripInfo, stuStopId, todayMidnightEpoch)

                // Compute live arrival timestamp
                val resolvedTiming = resolveRtTiming(tripUpdate, stu, scheduledEpoch) ?: continue

                val boardStop = existingStatic?.stop
                    ?: staticEngine.getStop(stuStopId)
                    ?: continue

                val headsign = existingStatic?.tripHeadsign
                    ?: staticTripInfo?.headsign
                    ?: destinationStop?.name.orEmpty()

                val effectiveKey = if (tripId.isNotEmpty()) {
                    key
                } else {
                    TripStopKey("rt:${entity.id}:${resolvedTiming.arrivalEpoch}", stuStopId)
                }

                if (existingStatic != null || staticTripInfo != null) {
                    matchedStaticTripCount++
                }
                liveAddedCount++
                if (resolvedTiming.arrivalEpoch > maxLiveEpoch) {
                    maxLiveEpoch = resolvedTiming.arrivalEpoch
                }

                mergedByKey[effectiveKey] = Arrival(
                    arrivalTimeEpochSeconds = resolvedTiming.arrivalEpoch,
                    scheduledTimeEpochSeconds = scheduledEpoch,
                    delaySeconds = resolvedTiming.delaySeconds,
                    isLive = true,
                    route = route,
                    stop = boardStop,
                    destination = destinationStop,
                    tripId = tripId.ifEmpty { entity.id },
                    tripHeadsign = headsign
                )
            }
        }

        // If RT provided live arrivals but none of their trip_ids matched static trips (e.g. agency
        // regenerated trip_ids since the static zip was published), suppress static ghost arrivals
        // inside the live RT horizon so they don't duplicate or shadow live trains.
        val suppressStaticUpToEpoch = if (liveAddedCount > 0 && matchedStaticTripCount == 0) {
            maxLiveEpoch + UNMATCHED_RT_SUPPRESSION_BUFFER_SECONDS
        } else {
            Long.MIN_VALUE
        }

        val windowEnd = nowEpochSeconds + query.windowSeconds
        return mergedByKey.entries
            .asSequence()
            .filter { (key, arrival) ->
                key !in skippedKeys &&
                    key.tripId !in canceledTrips &&
                    arrival.arrivalTimeEpochSeconds in nowEpochSeconds..windowEnd &&
                    (arrival.isLive || arrival.arrivalTimeEpochSeconds > suppressStaticUpToEpoch)
            }
            .map { it.value }
            .sortedBy { it.arrivalTimeEpochSeconds }
            .take(query.limit)
            .toList()
    }

    private fun resolveRouteForRt(
        tripDesc: GtfsRealtime.TripDescriptor,
        existingStatic: Arrival?,
        staticTripInfo: StaticScheduleEngine.TripLookupInfo?,
        queriedRoute: Route?,
        boardStopId: String,
        destinationStopId: String?
    ): Route? {
        if (existingStatic != null) return existingStatic.route
        if (staticTripInfo != null) return staticTripInfo.route

        val rtRouteId = tripDesc.routeId.orEmpty().trim()
        if (rtRouteId.isNotEmpty()) {
            return staticEngine.getRoute(rtRouteId)
                ?: staticEngine.findRoutesByShortName(rtRouteId).firstOrNull()
                ?: Route(
                    routeId = rtRouteId,
                    shortName = rtRouteId,
                    longName = "",
                    type = 3,
                    color = "FFFFFF",
                    textColor = "000000"
                )
        }

        // RT omitted route_id AND trip_id is missing from static (e.g. stale static zip or added trip).
        // If caller queried a specific route, verify that route serves this stop/destination pair.
        if (queriedRoute != null) {
            val matchesDest = staticEngine.routeServesStop(queriedRoute.routeId, boardStopId, destinationStopId)
            if (matchesDest) return queriedRoute
            if (destinationStopId != null && staticEngine.routeServesStop(queriedRoute.routeId, boardStopId, null)) {
                return queriedRoute
            }
        }

        return null
    }

    private fun computeScheduledEpoch(
        tripDesc: GtfsRealtime.TripDescriptor,
        staticTripInfo: StaticScheduleEngine.TripLookupInfo?,
        stopId: String,
        todayMidnightEpoch: Long
    ): Long? {
        if (staticTripInfo == null) return null
        val arrSec = staticEngine.getScheduledArrivalSeconds(staticTripInfo.tripPk, stopId) ?: return null
        val startDateInt = if (tripDesc.hasStartDate()) GtfsTime.parseDateToInt(tripDesc.startDate) else -1
        val midnightEpoch = if (startDateInt > 0) {
            GtfsTime.serviceDayMidnightEpochSeconds(GtfsTime.intToLocalDate(startDateInt), staticEngine.zoneId)
        } else {
            todayMidnightEpoch
        }
        return midnightEpoch + arrSec
    }

    private data class ResolvedTiming(
        val arrivalEpoch: Long,
        val delaySeconds: Int?
    )

    private fun resolveRtTiming(
        tripUpdate: GtfsRealtime.TripUpdate,
        stu: GtfsRealtime.TripUpdate.StopTimeUpdate,
        scheduledEpoch: Long?
    ): ResolvedTiming? {
        val event = when {
            stu.hasArrival() -> stu.arrival
            stu.hasDeparture() -> stu.departure
            else -> null
        }

        if (event != null) {
            if (event.hasTime() && event.time > 0L) {
                val delay = when {
                    event.hasDelay() -> event.delay
                    scheduledEpoch != null -> (event.time - scheduledEpoch).toInt()
                    else -> null
                }
                return ResolvedTiming(event.time, delay)
            }
            if (event.hasDelay() && scheduledEpoch != null) {
                return ResolvedTiming(scheduledEpoch + event.delay, event.delay)
            }
        }

        if (tripUpdate.hasDelay() && scheduledEpoch != null) {
            return ResolvedTiming(scheduledEpoch + tripUpdate.delay, tripUpdate.delay)
        }

        return null
    }

    private data class TripStopKey(val tripId: String, val stopId: String)

    companion object {
        private const val RT_DELAY_LOOKBACK_SECONDS = 15L * 60L
        private const val UNMATCHED_RT_SUPPRESSION_BUFFER_SECONDS = 10L * 60L
    }
}
