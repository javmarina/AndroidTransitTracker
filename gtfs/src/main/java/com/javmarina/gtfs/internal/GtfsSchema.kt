package com.javmarina.gtfs.internal

/**
 * Compact SQLite schema for static GTFS timetables.
 *
 * Uses integer primary/foreign keys for routes, stops, and trips so the largest table
 * (`stop_times`, often 1M+ rows) stores 5 integers per row with zero repeated string IDs.
 */
internal object GtfsSchema {

    const val SCHEMA_VERSION = 1

    const val META_SCHEMA_VERSION = "schema_version"
    const val META_FEED_ID = "feed_id"
    const val META_FINGERPRINT = "fingerprint"
    const val META_IMPORTED_AT = "imported_at"
    const val META_TIMEZONE = "timezone"
    const val META_MIN_DATE = "min_service_date"
    const val META_MAX_DATE = "max_service_date"
    const val META_FEED_VERSION = "feed_version"
    const val META_HAS_FREQUENCIES = "has_frequencies"

    val TABLE_STATEMENTS: List<String> = listOf(
        """
        CREATE TABLE metadata (
            key TEXT PRIMARY KEY,
            value TEXT NOT NULL
        )
        """.trimIndent(),
        """
        CREATE TABLE routes (
            pk INTEGER PRIMARY KEY,
            route_id TEXT NOT NULL UNIQUE,
            short_name TEXT NOT NULL,
            long_name TEXT NOT NULL,
            route_type INTEGER NOT NULL,
            color TEXT NOT NULL,
            text_color TEXT NOT NULL
        )
        """.trimIndent(),
        """
        CREATE TABLE stops (
            pk INTEGER PRIMARY KEY,
            stop_id TEXT NOT NULL UNIQUE,
            stop_code TEXT NOT NULL,
            stop_name TEXT NOT NULL,
            stop_lat REAL,
            stop_lon REAL,
            location_type INTEGER NOT NULL,
            parent_station TEXT,
            platform_code TEXT NOT NULL
        )
        """.trimIndent(),
        """
        CREATE TABLE calendar (
            service_id TEXT PRIMARY KEY,
            days_mask INTEGER NOT NULL,
            start_date INTEGER NOT NULL,
            end_date INTEGER NOT NULL
        )
        """.trimIndent(),
        """
        CREATE TABLE calendar_dates (
            service_id TEXT NOT NULL,
            date INTEGER NOT NULL,
            exception_type INTEGER NOT NULL,
            PRIMARY KEY (date, service_id)
        )
        """.trimIndent(),
        """
        CREATE TABLE trips (
            pk INTEGER PRIMARY KEY,
            trip_id TEXT NOT NULL UNIQUE,
            route_pk INTEGER NOT NULL,
            service_id TEXT NOT NULL,
            headsign TEXT NOT NULL,
            direction_id INTEGER,
            terminal_stop_pk INTEGER,
            first_departure_sec INTEGER
        )
        """.trimIndent(),
        """
        CREATE TABLE stop_times (
            trip_pk INTEGER NOT NULL,
            stop_pk INTEGER NOT NULL,
            stop_sequence INTEGER NOT NULL,
            arrival_sec INTEGER NOT NULL,
            departure_sec INTEGER NOT NULL
        )
        """.trimIndent(),
        """
        CREATE TABLE frequencies (
            trip_pk INTEGER NOT NULL,
            start_sec INTEGER NOT NULL,
            end_sec INTEGER NOT NULL,
            headway_sec INTEGER NOT NULL,
            exact_times INTEGER NOT NULL
        )
        """.trimIndent()
    )

    /** Created AFTER bulk import for maximum write throughput. */
    val INDEX_STATEMENTS: List<String> = listOf(
        "CREATE INDEX idx_routes_short_name ON routes(short_name COLLATE NOCASE)",
        "CREATE INDEX idx_stops_parent ON stops(parent_station)",
        "CREATE INDEX idx_stops_name ON stops(stop_name COLLATE NOCASE)",
        "CREATE INDEX idx_trips_route ON trips(route_pk)",
        "CREATE INDEX idx_trips_service ON trips(service_id)",
        "CREATE INDEX idx_stop_times_stop_arr ON stop_times(stop_pk, arrival_sec, trip_pk)",
        "CREATE INDEX idx_stop_times_trip_stop ON stop_times(trip_pk, stop_pk)",
        "CREATE INDEX idx_frequencies_trip ON frequencies(trip_pk)"
    )

    fun createTables(db: SqlDatabase) {
        for (sql in TABLE_STATEMENTS) {
            db.execSQL(sql)
        }
    }

    fun createIndexes(db: SqlDatabase) {
        for (sql in INDEX_STATEMENTS) {
            db.execSQL(sql)
        }
    }
}
