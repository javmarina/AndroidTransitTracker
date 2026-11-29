package com.javmarina.gtfs.model

/**
 * Metadata stored inside an imported GTFS SQLite database.
 */
data class FeedMetadata(
    val feedId: String,
    val fingerprint: String,
    val importedAtEpochSeconds: Long,
    val timezone: String,
    val minServiceDate: Int?,
    val maxServiceDate: Int?,
    val feedVersion: String,
    val hasFrequencies: Boolean
)
