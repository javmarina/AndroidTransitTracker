package com.javmarina.gtfs

import com.javmarina.gtfs.internal.AndroidSqlDatabase
import com.javmarina.gtfs.internal.GtfsSchema
import com.javmarina.gtfs.internal.RealtimeEngine
import com.javmarina.gtfs.internal.SqlDatabase
import com.javmarina.gtfs.internal.SqlDatabaseOpener
import com.javmarina.gtfs.internal.StaticScheduleEngine
import com.javmarina.gtfs.model.Arrival
import com.javmarina.gtfs.model.ArrivalQuery
import com.javmarina.gtfs.model.DirectionOption
import com.javmarina.gtfs.model.FeedMetadata
import com.javmarina.gtfs.model.Route
import com.javmarina.gtfs.model.Stop
import java.io.Closeable
import java.io.File
import java.io.IOException
import java.time.ZoneId
import java.util.concurrent.locks.ReentrantReadWriteLock
import kotlin.concurrent.read
import kotlin.concurrent.write

/**
 * Read-only handle to an imported GTFS SQLite database, providing low-memory indexed lookups
 * and unified static + GTFS-Realtime arrival queries.
 *
 * All methods are synchronous and thread-safe for concurrent reads; call them from a background
 * thread (e.g. ExecutorService or Dispatchers.IO).
 */
class GtfsFeed internal constructor(
    private val db: SqlDatabase,
    val metadata: FeedMetadata
) : Closeable {

    private val staticEngine = StaticScheduleEngine(db, metadata)
    private val realtimeEngine = RealtimeEngine(staticEngine)
    private val defaultFetcher: RealtimeFetcher = DefaultRealtimeFetcher()
    private val lifecycleLock = ReentrantReadWriteLock()
    @Volatile
    private var closed = false

    // --- Metadata & Lookup Helpers ---

    fun getRoute(routeId: String): Route? = lifecycleLock.read {
        if (closed) null else staticEngine.getRoute(routeId)
    }

    fun findRoutesByShortName(shortName: String): List<Route> = lifecycleLock.read {
        if (closed) emptyList() else staticEngine.findRoutesByShortName(shortName)
    }

    fun getAllRoutes(): List<Route> = lifecycleLock.read {
        if (closed) emptyList() else staticEngine.getAllRoutes()
    }

    fun getStop(stopId: String): Stop? = lifecycleLock.read {
        if (closed) null else staticEngine.getStop(stopId)
    }

    @JvmOverloads
    fun findStopsByName(
        query: String,
        exactMatch: Boolean = false,
        limit: Int = 50
    ): List<Stop> = lifecycleLock.read {
        if (closed) emptyList() else staticEngine.findStopsByName(query, exactMatch, limit)
    }

    fun getChildStops(parentStationId: String): List<Stop> = lifecycleLock.read {
        if (closed) emptyList() else staticEngine.getChildStops(parentStationId)
    }

    fun getAllStops(): List<Stop> = lifecycleLock.read {
        if (closed) emptyList() else staticEngine.getAllStops()
    }

    fun getStopsForRoute(routeId: String): List<Stop> = lifecycleLock.read {
        if (closed) emptyList() else staticEngine.getStopsForRoute(routeId)
    }

    @JvmOverloads
    fun getDirections(stopId: String, routeId: String? = null): List<DirectionOption> = lifecycleLock.read {
        if (closed) emptyList() else staticEngine.getDirections(stopId, routeId)
    }

    // --- GTFS-Realtime Fetching ---

    /**
     * Downloads and parses a GTFS-Realtime protobuf feed, throwing [IOException] on failure.
     * Reuse the returned [RealtimeSnapshot] across multiple [getUpcomingArrivals] calls in the
     * same refresh cycle to avoid duplicate network requests.
     */
    @JvmOverloads
    @Throws(IOException::class)
    fun fetchRealtimeOrThrow(
        realtimeUrl: String,
        fetcher: RealtimeFetcher = defaultFetcher
    ): RealtimeSnapshot {
        val bytes = fetcher.fetch(realtimeUrl)
        return RealtimeSnapshot.fromBytes(bytes)
    }

    /**
     * Downloads and parses a GTFS-Realtime protobuf feed, returning null if the fetch or parse fails.
     */
    @JvmOverloads
    fun fetchRealtime(
        realtimeUrl: String,
        fetcher: RealtimeFetcher = defaultFetcher
    ): RealtimeSnapshot? {
        return try {
            fetchRealtimeOrThrow(realtimeUrl, fetcher)
        } catch (_: IOException) {
            null
        } catch (_: RuntimeException) {
            null
        }
    }

    // --- Unified Arrivals API ---

    /**
     * Returns upcoming arrivals matching [query] as of [nowEpochSeconds], merging [realtimeSnapshot]
     * onto static timetables when provided and falling back to static schedules otherwise.
     */
    @JvmOverloads
    fun getUpcomingArrivals(
        query: ArrivalQuery,
        nowEpochSeconds: Long = System.currentTimeMillis() / 1000L,
        realtimeSnapshot: RealtimeSnapshot? = null
    ): List<Arrival> = lifecycleLock.read {
        if (closed) emptyList() else realtimeEngine.getUpcomingArrivals(query, nowEpochSeconds, realtimeSnapshot)
    }

    /**
     * Convenience method that fetches [realtimeUrl] (if non-blank) and merges it with static
     * schedules, automatically falling back to static arrivals if the realtime fetch fails.
     */
    @JvmOverloads
    fun getUpcomingArrivalsFromUrl(
        query: ArrivalQuery,
        realtimeUrl: String?,
        nowEpochSeconds: Long = System.currentTimeMillis() / 1000L,
        fetcher: RealtimeFetcher = defaultFetcher
    ): List<Arrival> {
        val snapshot = if (!realtimeUrl.isNullOrBlank()) {
            fetchRealtime(realtimeUrl, fetcher)
        } else {
            null
        }
        return getUpcomingArrivals(query, nowEpochSeconds, snapshot)
    }

    override fun close() {
        lifecycleLock.write {
            if (!closed) {
                closed = true
                db.close()
            }
        }
    }

    companion object {
        @JvmStatic
        @Throws(IOException::class)
        fun open(dbFile: File): GtfsFeed = openInternal(dbFile, AndroidSqlDatabase.OPENER)

        internal fun openInternal(dbFile: File, opener: SqlDatabaseOpener): GtfsFeed {
            if (!dbFile.exists()) {
                throw IOException("GTFS database does not exist: ${dbFile.absolutePath}")
            }
            val db = opener.open(dbFile, readOnly = true)
            try {
                val metadata = readMetadata(db)
                    ?: throw IOException("Invalid GTFS database (missing metadata): ${dbFile.absolutePath}")
                return GtfsFeed(db, metadata)
            } catch (e: Exception) {
                db.close()
                throw if (e is IOException) e else IOException("Failed to open GTFS database", e)
            }
        }

        internal fun readSchemaVersion(db: SqlDatabase): Int? {
            return try {
                db.rawQuery(
                    "SELECT value FROM metadata WHERE key = ?",
                    arrayOf(GtfsSchema.META_SCHEMA_VERSION)
                ).use { c ->
                    if (c.moveToNext()) c.getString(0)?.toIntOrNull() else null
                }
            } catch (_: Exception) {
                null
            }
        }

        internal fun readMetadata(db: SqlDatabase): FeedMetadata? {
            val map = HashMap<String, String>()
            try {
                db.rawQuery("SELECT key, value FROM metadata").use { c ->
                    while (c.moveToNext()) {
                        val k = c.getString(0) ?: continue
                        val v = c.getString(1).orEmpty()
                        map[k] = v
                    }
                }
            } catch (_: Exception) {
                return null
            }

            val schemaVersion = map[GtfsSchema.META_SCHEMA_VERSION]?.toIntOrNull()
            if (schemaVersion != GtfsSchema.SCHEMA_VERSION) return null

            val feedId = map[GtfsSchema.META_FEED_ID] ?: return null
            val fingerprint = map[GtfsSchema.META_FINGERPRINT] ?: return null
            val importedAt = map[GtfsSchema.META_IMPORTED_AT]?.toLongOrNull() ?: 0L
            val timezone = map[GtfsSchema.META_TIMEZONE]?.takeIf { it.isNotBlank() }
                ?: ZoneId.systemDefault().id
            val minDate = map[GtfsSchema.META_MIN_DATE]?.toIntOrNull()
            val maxDate = map[GtfsSchema.META_MAX_DATE]?.toIntOrNull()
            val feedVersion = map[GtfsSchema.META_FEED_VERSION].orEmpty()
            val hasFreq = map[GtfsSchema.META_HAS_FREQUENCIES] == "1"

            return FeedMetadata(
                feedId = feedId,
                fingerprint = fingerprint,
                importedAtEpochSeconds = importedAt,
                timezone = timezone,
                minServiceDate = minDate,
                maxServiceDate = maxDate,
                feedVersion = feedVersion,
                hasFrequencies = hasFreq
            )
        }
    }
}
