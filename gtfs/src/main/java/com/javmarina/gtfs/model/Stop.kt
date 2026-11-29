package com.javmarina.gtfs.model

/**
 * A stop, platform, or parent station from GTFS stops.txt.
 */
data class Stop(
    val stopId: String,
    val code: String,
    val name: String,
    val latitude: Double?,
    val longitude: Double?,
    val locationType: Int,
    val parentStation: String?,
    val platformCode: String
) {
    val isParentStation: Boolean
        get() = locationType == LOCATION_TYPE_STATION

    companion object {
        const val LOCATION_TYPE_STOP = 0
        const val LOCATION_TYPE_STATION = 1
        const val LOCATION_TYPE_ENTRANCE_EXIT = 2
    }
}
