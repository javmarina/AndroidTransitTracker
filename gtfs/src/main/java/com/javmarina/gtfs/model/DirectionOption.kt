package com.javmarina.gtfs.model

/**
 * Represents a travel direction / destination available for a route (optionally at a specific stop),
 * useful for UI pickers.
 */
data class DirectionOption(
    val destinationStop: Stop,
    val headsign: String,
    val directionId: Int?
) {
    val displayLabel: String
        get() = headsign.ifEmpty { destinationStop.name }
}
