package com.javmarina.gtfs.model

/**
 * High-level stages emitted while importing a GTFS zip into SQLite.
 */
enum class ImportStage {
    PREPARING,
    PARSING_ROUTES,
    PARSING_STOPS,
    PARSING_CALENDAR,
    PARSING_TRIPS,
    PARSING_FREQUENCIES,
    PARSING_STOP_TIMES,
    FINALIZING_TRIPS,
    CREATING_INDEXES,
    COMPLETED
}

/**
 * Optional callback notified during GTFS zip import.
 */
fun interface ImportProgressListener {
    fun onProgress(stage: ImportStage, rowsProcessed: Int)
}
