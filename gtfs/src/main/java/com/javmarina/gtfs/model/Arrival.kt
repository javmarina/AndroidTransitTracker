package com.javmarina.gtfs.model

/**
 * An upcoming transit arrival resolved from GTFS-Realtime and/or static GTFS timetables.
 */
data class Arrival(
    val arrivalTimeEpochSeconds: Long,
    val scheduledTimeEpochSeconds: Long?,
    val delaySeconds: Int?,
    val isLive: Boolean,
    val route: Route,
    val stop: Stop,
    val destination: Stop?,
    val tripId: String,
    val tripHeadsign: String
) {
    /** Seconds remaining until arrival at [nowEpochSeconds] (may be negative if already passed). */
    fun waitingSeconds(nowEpochSeconds: Long): Long = arrivalTimeEpochSeconds - nowEpochSeconds

    /** Display name for the destination, preferring the terminal stop name then trip headsign. */
    val destinationDisplayName: String
        get() = destination?.name?.ifEmpty { tripHeadsign } ?: tripHeadsign
}
