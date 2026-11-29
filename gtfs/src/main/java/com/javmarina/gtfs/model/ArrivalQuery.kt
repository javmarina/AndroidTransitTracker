package com.javmarina.gtfs.model

/**
 * Query parameters for fetching upcoming arrivals.
 *
 * [stopId] may be either a platform stop_id or a parent_station stop_id (parent stations
 * automatically expand to match all child platforms). The same applies to [destinationStopId].
 */
data class ArrivalQuery @JvmOverloads constructor(
    val stopId: String,
    val routeId: String? = null,
    val destinationStopId: String? = null,
    val directionId: Int? = null,
    val limit: Int = DEFAULT_LIMIT,
    val windowSeconds: Long = DEFAULT_WINDOW_SECONDS,
    val allowExpiredFallback: Boolean = true
) {
    init {
        require(stopId.isNotBlank()) { "stopId must not be blank" }
        require(limit > 0) { "limit must be positive" }
        require(windowSeconds > 0) { "windowSeconds must be positive" }
    }

    class Builder(private val stopId: String) {
        private var routeId: String? = null
        private var destinationStopId: String? = null
        private var directionId: Int? = null
        private var limit: Int = DEFAULT_LIMIT
        private var windowSeconds: Long = DEFAULT_WINDOW_SECONDS
        private var allowExpiredFallback: Boolean = true

        fun routeId(routeId: String?) = apply { this.routeId = routeId }
        fun destinationStopId(destinationStopId: String?) = apply { this.destinationStopId = destinationStopId }
        fun directionId(directionId: Int?) = apply { this.directionId = directionId }
        fun limit(limit: Int) = apply { this.limit = limit }
        fun windowSeconds(windowSeconds: Long) = apply { this.windowSeconds = windowSeconds }
        fun allowExpiredFallback(allow: Boolean) = apply { this.allowExpiredFallback = allow }

        fun build(): ArrivalQuery = ArrivalQuery(
            stopId = stopId,
            routeId = routeId,
            destinationStopId = destinationStopId,
            directionId = directionId,
            limit = limit,
            windowSeconds = windowSeconds,
            allowExpiredFallback = allowExpiredFallback
        )
    }

    companion object {
        const val DEFAULT_LIMIT = 5
        const val DEFAULT_WINDOW_SECONDS = 7200L

        @JvmStatic
        fun builder(stopId: String): Builder = Builder(stopId)
    }
}
