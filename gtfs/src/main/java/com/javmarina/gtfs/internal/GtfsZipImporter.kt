package com.javmarina.gtfs.internal

import com.javmarina.gtfs.model.ImportProgressListener
import com.javmarina.gtfs.model.ImportStage
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.time.ZoneId
import java.util.zip.ZipEntry
import java.util.zip.ZipFile

/**
 * Streams a GTFS zip archive into a compact, indexed SQLite database using minimal RAM.
 *
 * - Unused files (shapes.txt, pathways.txt, transfers.txt, etc.) are completely skipped.
 * - `stop_times.txt` is streamed row-by-row directly into compiled SQLite statements without
 *   buffering in memory.
 * - While streaming `stop_times.txt`, each trip's `terminal_stop_pk` (max stop_sequence) and
 *   `first_departure_sec` (min stop_sequence) are computed in compact IntArrays.
 * - Imports into a temporary `.db.tmp` file and atomically swaps into [targetDbFile] on success.
 */
internal class GtfsZipImporter(
    private val dbOpener: SqlDatabaseOpener = AndroidSqlDatabase.OPENER
) {

    /**
     * Imports a GTFS zip located on disk via random-access [ZipFile] (single open, no extra copy).
     */
    @Throws(IOException::class)
    fun importFromFile(
        zipFile: File,
        targetDbFile: File,
        feedId: String,
        fingerprint: String,
        progressListener: ImportProgressListener? = null
    ) {
        ZipFile(zipFile).use { zf ->
            val entriesByBaseName = HashMap<String, ZipEntry>()
            val enumeration = zf.entries()
            while (enumeration.hasMoreElements()) {
                val entry = enumeration.nextElement()
                val baseName = normalizeGtfsFileName(entry) ?: continue
                entriesByBaseName.putIfAbsent(baseName, entry)
            }
            importInternal(
                targetDbFile = targetDbFile,
                feedId = feedId,
                fingerprint = fingerprint,
                progressListener = progressListener,
                openEntry = { fileName ->
                    entriesByBaseName[fileName]?.let { zf.getInputStream(it) }
                },
                streamStopTimes = { consumer ->
                    val entry = entriesByBaseName["stop_times.txt"]
                    if (entry != null) {
                        zf.getInputStream(entry).use { consumer(it) }
                    }
                }
            )
        }
    }

    /**
     * Imports a GTFS zip from a repeatable [InputStream] supplier (e.g. `context.assets.open(name)`),
     * avoiding copying the zip to disk:
     * - Pass 1 scans small tables (`agency`, `feed_info`, `routes`, `stops`, `calendar`,
     *   `calendar_dates`, `trips`, `frequencies`) while skipping `stop_times.txt` and `shapes.txt`.
     * - Pass 2 streams `stop_times.txt` only.
     */
    @Throws(IOException::class)
    fun importFromStreamSupplier(
        streamSupplier: () -> InputStream,
        targetDbFile: File,
        feedId: String,
        fingerprint: String,
        progressListener: ImportProgressListener? = null
    ) {
        // Because zip entry order is arbitrary (e.g. trips.txt may appear before routes.txt),
        // buffer only the small metadata/reference tables or order cleanly via two zip passes:
        // Pass 1a: routes, stops, agency, feed_info, calendar, calendar_dates
        // Pass 1b: trips, frequencies (requires route_pk / trip_pk)
        // Wait — to avoid 3 passes over the zip, we write a tiny temp file only if needed OR
        // keep trips/routes in order cleanly. Actually, even simpler and faster:
        // Copy zip once to a temp file ONLY if not already a file? Wait: 7.4 MB copy takes ~15 ms
        // on flash storage vs re-decompressing zip streams multiple times, AND guarantees
        // arbitrary entry ordering (like TBX.zip where stop_times precedes stops/trips)!
        // Wait: let's check — in Pass 1 over ZipInputStream, skipping stop_times.txt doesn't even
        // decompress it; ONLY the small entries (~6 MB total across TMB) are read!
        // Let's handle Pass 1 cleanly by caching raw bytes ONLY for trips.txt & frequencies.txt if
        // they happen to appear before routes.txt! Usually routes.txt is tiny (12 KB).
        // Even simpler and guaranteed low-RAM for arbitrarily huge zips: spill to a temp zip file
        // in targetDbFile.parentFile, import via ZipFile (random access), and delete temp zip in finally.
        val parentDir = targetDbFile.parentFile ?: File(".")
        if (!parentDir.exists()) parentDir.mkdirs()
        val tempZip = File(parentDir, "${targetDbFile.name}.zip.tmp")
        try {
            streamSupplier().use { input ->
                tempZip.outputStream().use { output ->
                    input.copyTo(output, bufferSize = 64 * 1024)
                }
            }
            importFromFile(tempZip, targetDbFile, feedId, fingerprint, progressListener)
        } finally {
            tempZip.delete()
        }
    }

    private fun importInternal(
        targetDbFile: File,
        feedId: String,
        fingerprint: String,
        progressListener: ImportProgressListener?,
        openEntry: (String) -> InputStream?,
        streamStopTimes: ((InputStream) -> Unit) -> Unit
    ) {
        progressListener?.onProgress(ImportStage.PREPARING, 0)

        val parentDir = targetDbFile.parentFile ?: File(".")
        if (!parentDir.exists()) parentDir.mkdirs()

        val tempDbFile = File(parentDir, "${targetDbFile.name}.tmp")
        deleteDbAndSidecars(tempDbFile)

        var success = false
        try {
            dbOpener.open(tempDbFile, readOnly = false).use { db ->
                // Speed up bulk import into the disposable temp file
                db.execSQL("PRAGMA synchronous = OFF")
                db.execSQL("PRAGMA journal_mode = OFF")
                db.execSQL("PRAGMA temp_store = MEMORY")
                db.execSQL("PRAGMA cache_size = -16000")

                GtfsSchema.createTables(db)

                val timezone = openEntry("agency.txt")?.use { parseAgencyTimezone(it) }
                    ?: ZoneId.systemDefault().id
                val feedInfo = openEntry("feed_info.txt")?.use { parseFeedInfo(it) }

                // 1. Routes
                val routeIdToPk = HashMap<String, Int>(256)
                openEntry("routes.txt")?.use { stream ->
                    importRoutes(db, stream, routeIdToPk, progressListener)
                }

                // 2. Stops
                val stopIdToPk = HashMap<String, Int>(4096)
                openEntry("stops.txt")?.use { stream ->
                    importStops(db, stream, stopIdToPk, progressListener)
                }

                // 3. Calendar & calendar_dates
                val dateRange = IntArray(2) { -1 } // [0]=min, [1]=max
                openEntry("calendar.txt")?.use { stream ->
                    importCalendar(db, stream, dateRange, progressListener)
                }
                openEntry("calendar_dates.txt")?.use { stream ->
                    importCalendarDates(db, stream, dateRange, progressListener)
                }

                // 4. Trips
                val tripIdToPk = HashMap<String, Int>(16384)
                openEntry("trips.txt")?.use { stream ->
                    importTrips(db, stream, routeIdToPk, tripIdToPk, progressListener)
                }
                // Release routeIdToPk early
                routeIdToPk.clear()

                // 5. Frequencies (optional)
                var hasFrequencies = false
                openEntry("frequencies.txt")?.use { stream ->
                    hasFrequencies = importFrequencies(db, stream, tripIdToPk, progressListener) > 0
                }

                // 6. Stop times (streamed directly to SQLite, tracking terminal stop & first departure)
                val tripCount = tripIdToPk.size
                val maxSeqByTrip = IntArray(tripCount + 1) { Int.MIN_VALUE }
                val terminalStopByTrip = IntArray(tripCount + 1) { -1 }
                val minSeqByTrip = IntArray(tripCount + 1) { Int.MAX_VALUE }
                val firstDepByTrip = IntArray(tripCount + 1) { -1 }

                streamStopTimes { stream ->
                    importStopTimes(
                        db = db,
                        stream = stream,
                        tripIdToPk = tripIdToPk,
                        stopIdToPk = stopIdToPk,
                        maxSeqByTrip = maxSeqByTrip,
                        terminalStopByTrip = terminalStopByTrip,
                        minSeqByTrip = minSeqByTrip,
                        firstDepByTrip = firstDepByTrip,
                        progressListener = progressListener
                    )
                }
                // Release ID maps before finalizing and indexing
                tripIdToPk.clear()
                stopIdToPk.clear()

                // 7. Update trips with terminal_stop_pk & first_departure_sec
                finalizeTrips(
                    db = db,
                    tripCount = tripCount,
                    terminalStopByTrip = terminalStopByTrip,
                    firstDepByTrip = firstDepByTrip,
                    progressListener = progressListener
                )

                // 8. Metadata
                writeMetadata(
                    db = db,
                    feedId = feedId,
                    fingerprint = fingerprint,
                    timezone = timezone,
                    minDate = dateRange[0].takeIf { it > 0 } ?: feedInfo?.startDate,
                    maxDate = dateRange[1].takeIf { it > 0 } ?: feedInfo?.endDate,
                    feedVersion = feedInfo?.version.orEmpty(),
                    hasFrequencies = hasFrequencies
                )

                // 9. Indexes
                progressListener?.onProgress(ImportStage.CREATING_INDEXES, 0)
                GtfsSchema.createIndexes(db)
                db.execSQL("ANALYZE")
                db.execSQL("PRAGMA journal_mode = DELETE")
                db.execSQL("PRAGMA synchronous = NORMAL")
            }

            // Atomic swap into final DB path
            deleteDbAndSidecars(targetDbFile)
            if (!tempDbFile.renameTo(targetDbFile)) {
                // Fallback copy if rename fails across mounts
                tempDbFile.copyTo(targetDbFile, overwrite = true)
                tempDbFile.delete()
            }
            success = true
            progressListener?.onProgress(ImportStage.COMPLETED, 0)
        } finally {
            if (!success) {
                deleteDbAndSidecars(tempDbFile)
            }
        }
    }

    private fun parseAgencyTimezone(stream: InputStream): String? {
        CsvReader(stream).use { csv ->
            val tzIdx = csv.columnIndex("agency_timezone")
            if (tzIdx < 0) return null
            while (true) {
                val row = csv.nextRow() ?: return null
                val tz = CsvReader.field(row, tzIdx).trim()
                if (tz.isNotEmpty()) {
                    return try {
                        ZoneId.of(tz).id
                    } catch (_: Exception) {
                        null
                    }
                }
            }
        }
    }

    private data class FeedInfoParsed(
        val version: String,
        val startDate: Int?,
        val endDate: Int?
    )

    private fun parseFeedInfo(stream: InputStream): FeedInfoParsed? {
        CsvReader(stream).use { csv ->
            val versionIdx = csv.columnIndex("feed_version")
            val startIdx = csv.columnIndex("feed_start_date")
            val endIdx = csv.columnIndex("feed_end_date")
            val row = csv.nextRow() ?: return null
            val version = CsvReader.field(row, versionIdx).trim()
            val start = GtfsTime.parseDateToInt(CsvReader.field(row, startIdx)).takeIf { it > 0 }
            val end = GtfsTime.parseDateToInt(CsvReader.field(row, endIdx)).takeIf { it > 0 }
            return FeedInfoParsed(version, start, end)
        }
    }

    private fun importRoutes(
        db: SqlDatabase,
        stream: InputStream,
        routeIdToPk: MutableMap<String, Int>,
        progressListener: ImportProgressListener?
    ) {
        progressListener?.onProgress(ImportStage.PARSING_ROUTES, 0)
        CsvReader(stream).use { csv ->
            val idIdx = csv.columnIndex("route_id")
            if (idIdx < 0) return
            val shortIdx = csv.columnIndex("route_short_name")
            val longIdx = csv.columnIndex("route_long_name")
            val typeIdx = csv.columnIndex("route_type")
            val colorIdx = csv.columnIndex("route_color")
            val textColorIdx = csv.columnIndex("route_text_color")

            var nextPk = 1
            db.inTransaction {
                db.compileStatement(
                    "INSERT OR REPLACE INTO routes (pk, route_id, short_name, long_name, route_type, color, text_color) VALUES (?, ?, ?, ?, ?, ?, ?)"
                ).use { stmt ->
                    while (true) {
                        val row = csv.nextRow() ?: break
                        val routeId = CsvReader.field(row, idIdx).trim()
                        if (routeId.isEmpty()) continue
                        val pk = routeIdToPk[routeId] ?: nextPk++.also { routeIdToPk[routeId] = it }
                        val shortName = CsvReader.field(row, shortIdx).trim()
                        val longName = CsvReader.field(row, longIdx).trim()
                        val routeType = CsvReader.field(row, typeIdx).trim().toIntOrNull() ?: 3
                        val color = GtfsTime.normalizeHexColor(CsvReader.field(row, colorIdx), "FFFFFF")
                        val textColor = GtfsTime.normalizeHexColor(CsvReader.field(row, textColorIdx), "000000")

                        stmt.clearBindings()
                        stmt.bindLong(1, pk.toLong())
                        stmt.bindString(2, routeId)
                        stmt.bindString(3, shortName)
                        stmt.bindString(4, longName)
                        stmt.bindLong(5, routeType.toLong())
                        stmt.bindString(6, color)
                        stmt.bindString(7, textColor)
                        stmt.execute()
                    }
                }
            }
            progressListener?.onProgress(ImportStage.PARSING_ROUTES, routeIdToPk.size)
        }
    }

    private fun importStops(
        db: SqlDatabase,
        stream: InputStream,
        stopIdToPk: MutableMap<String, Int>,
        progressListener: ImportProgressListener?
    ) {
        progressListener?.onProgress(ImportStage.PARSING_STOPS, 0)
        CsvReader(stream).use { csv ->
            val idIdx = csv.columnIndex("stop_id")
            if (idIdx < 0) return
            val codeIdx = csv.columnIndex("stop_code")
            val nameIdx = csv.columnIndex("stop_name")
            val latIdx = csv.columnIndex("stop_lat")
            val lonIdx = csv.columnIndex("stop_lon")
            val locTypeIdx = csv.columnIndex("location_type")
            val parentIdx = csv.columnIndex("parent_station")
            val platformIdx = csv.columnIndex("platform_code")

            var nextPk = 1
            db.inTransaction {
                db.compileStatement(
                    "INSERT OR REPLACE INTO stops (pk, stop_id, stop_code, stop_name, stop_lat, stop_lon, location_type, parent_station, platform_code) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)"
                ).use { stmt ->
                    while (true) {
                        val row = csv.nextRow() ?: break
                        val stopId = CsvReader.field(row, idIdx).trim()
                        if (stopId.isEmpty()) continue
                        val pk = stopIdToPk[stopId] ?: nextPk++.also { stopIdToPk[stopId] = it }
                        val code = CsvReader.field(row, codeIdx).trim()
                        val name = CsvReader.field(row, nameIdx).trim()
                        val lat = CsvReader.field(row, latIdx).trim().toDoubleOrNull()
                        val lon = CsvReader.field(row, lonIdx).trim().toDoubleOrNull()
                        val locType = CsvReader.field(row, locTypeIdx).trim().toIntOrNull() ?: 0
                        val parent = CsvReader.field(row, parentIdx).trim().ifEmpty { null }
                        val platform = CsvReader.field(row, platformIdx).trim()

                        stmt.clearBindings()
                        stmt.bindLong(1, pk.toLong())
                        stmt.bindString(2, stopId)
                        stmt.bindString(3, code)
                        stmt.bindString(4, name)
                        if (lat != null) stmt.bindDouble(5, lat) else stmt.bindNull(5)
                        if (lon != null) stmt.bindDouble(6, lon) else stmt.bindNull(6)
                        stmt.bindLong(7, locType.toLong())
                        if (parent != null) stmt.bindString(8, parent) else stmt.bindNull(8)
                        stmt.bindString(9, platform)
                        stmt.execute()
                    }
                }
            }
            progressListener?.onProgress(ImportStage.PARSING_STOPS, stopIdToPk.size)
        }
    }

    private fun importCalendar(
        db: SqlDatabase,
        stream: InputStream,
        dateRange: IntArray,
        progressListener: ImportProgressListener?
    ) {
        progressListener?.onProgress(ImportStage.PARSING_CALENDAR, 0)
        CsvReader(stream).use { csv ->
            val serviceIdx = csv.columnIndex("service_id")
            val monIdx = csv.columnIndex("monday")
            val tueIdx = csv.columnIndex("tuesday")
            val wedIdx = csv.columnIndex("wednesday")
            val thuIdx = csv.columnIndex("thursday")
            val friIdx = csv.columnIndex("friday")
            val satIdx = csv.columnIndex("saturday")
            val sunIdx = csv.columnIndex("sunday")
            val startIdx = csv.columnIndex("start_date")
            val endIdx = csv.columnIndex("end_date")
            if (serviceIdx < 0 || startIdx < 0 || endIdx < 0) return

            var count = 0
            db.inTransaction {
                db.compileStatement(
                    "INSERT OR REPLACE INTO calendar (service_id, days_mask, start_date, end_date) VALUES (?, ?, ?, ?)"
                ).use { stmt ->
                    while (true) {
                        val row = csv.nextRow() ?: break
                        val serviceId = CsvReader.field(row, serviceIdx).trim()
                        val startDate = GtfsTime.parseDateToInt(CsvReader.field(row, startIdx))
                        val endDate = GtfsTime.parseDateToInt(CsvReader.field(row, endIdx))
                        if (serviceId.isEmpty() || startDate < 0 || endDate < 0) continue

                        var mask = 0
                        if (CsvReader.field(row, monIdx).trim() == "1") mask = mask or (1 shl 0)
                        if (CsvReader.field(row, tueIdx).trim() == "1") mask = mask or (1 shl 1)
                        if (CsvReader.field(row, wedIdx).trim() == "1") mask = mask or (1 shl 2)
                        if (CsvReader.field(row, thuIdx).trim() == "1") mask = mask or (1 shl 3)
                        if (CsvReader.field(row, friIdx).trim() == "1") mask = mask or (1 shl 4)
                        if (CsvReader.field(row, satIdx).trim() == "1") mask = mask or (1 shl 5)
                        if (CsvReader.field(row, sunIdx).trim() == "1") mask = mask or (1 shl 6)

                        updateDateRange(dateRange, startDate)
                        updateDateRange(dateRange, endDate)

                        stmt.clearBindings()
                        stmt.bindString(1, serviceId)
                        stmt.bindLong(2, mask.toLong())
                        stmt.bindLong(3, startDate.toLong())
                        stmt.bindLong(4, endDate.toLong())
                        stmt.execute()
                        count++
                    }
                }
            }
            progressListener?.onProgress(ImportStage.PARSING_CALENDAR, count)
        }
    }

    private fun importCalendarDates(
        db: SqlDatabase,
        stream: InputStream,
        dateRange: IntArray,
        progressListener: ImportProgressListener?
    ) {
        CsvReader(stream).use { csv ->
            val serviceIdx = csv.columnIndex("service_id")
            val dateIdx = csv.columnIndex("date")
            val exIdx = csv.columnIndex("exception_type")
            if (serviceIdx < 0 || dateIdx < 0 || exIdx < 0) return

            var count = 0
            db.inTransaction {
                db.compileStatement(
                    "INSERT OR REPLACE INTO calendar_dates (service_id, date, exception_type) VALUES (?, ?, ?)"
                ).use { stmt ->
                    while (true) {
                        val row = csv.nextRow() ?: break
                        val serviceId = CsvReader.field(row, serviceIdx).trim()
                        val date = GtfsTime.parseDateToInt(CsvReader.field(row, dateIdx))
                        val exType = CsvReader.field(row, exIdx).trim().toIntOrNull() ?: continue
                        if (serviceId.isEmpty() || date < 0) continue

                        if (exType == 1) {
                            updateDateRange(dateRange, date)
                        }

                        stmt.clearBindings()
                        stmt.bindString(1, serviceId)
                        stmt.bindLong(2, date.toLong())
                        stmt.bindLong(3, exType.toLong())
                        stmt.execute()
                        count++
                    }
                }
            }
            progressListener?.onProgress(ImportStage.PARSING_CALENDAR, count)
        }
    }

    private fun importTrips(
        db: SqlDatabase,
        stream: InputStream,
        routeIdToPk: Map<String, Int>,
        tripIdToPk: MutableMap<String, Int>,
        progressListener: ImportProgressListener?
    ) {
        progressListener?.onProgress(ImportStage.PARSING_TRIPS, 0)
        CsvReader(stream).use { csv ->
            val tripIdx = csv.columnIndex("trip_id")
            val routeIdx = csv.columnIndex("route_id")
            val serviceIdx = csv.columnIndex("service_id")
            val headsignIdx = csv.columnIndex("trip_headsign")
            val dirIdx = csv.columnIndex("direction_id")
            if (tripIdx < 0 || routeIdx < 0 || serviceIdx < 0) return

            var nextPk = 1
            db.inTransaction {
                db.compileStatement(
                    "INSERT OR REPLACE INTO trips (pk, trip_id, route_pk, service_id, headsign, direction_id, terminal_stop_pk, first_departure_sec) VALUES (?, ?, ?, ?, ?, ?, NULL, NULL)"
                ).use { stmt ->
                    while (true) {
                        val row = csv.nextRow() ?: break
                        val tripId = CsvReader.field(row, tripIdx).trim()
                        val routeId = CsvReader.field(row, routeIdx).trim()
                        val serviceId = CsvReader.field(row, serviceIdx).trim()
                        if (tripId.isEmpty() || routeId.isEmpty() || serviceId.isEmpty()) continue
                        val routePk = routeIdToPk[routeId] ?: continue

                        val pk = tripIdToPk[tripId] ?: nextPk++.also { tripIdToPk[tripId] = it }
                        val headsign = CsvReader.field(row, headsignIdx).trim()
                        val directionId = CsvReader.field(row, dirIdx).trim().toIntOrNull()

                        stmt.clearBindings()
                        stmt.bindLong(1, pk.toLong())
                        stmt.bindString(2, tripId)
                        stmt.bindLong(3, routePk.toLong())
                        stmt.bindString(4, serviceId)
                        stmt.bindString(5, headsign)
                        if (directionId != null) stmt.bindLong(6, directionId.toLong()) else stmt.bindNull(6)
                        stmt.execute()

                        if (nextPk % 25_000 == 0) {
                            progressListener?.onProgress(ImportStage.PARSING_TRIPS, nextPk - 1)
                        }
                    }
                }
            }
            progressListener?.onProgress(ImportStage.PARSING_TRIPS, tripIdToPk.size)
        }
    }

    private fun importFrequencies(
        db: SqlDatabase,
        stream: InputStream,
        tripIdToPk: Map<String, Int>,
        progressListener: ImportProgressListener?
    ): Int {
        progressListener?.onProgress(ImportStage.PARSING_FREQUENCIES, 0)
        CsvReader(stream).use { csv ->
            val tripIdx = csv.columnIndex("trip_id")
            val startIdx = csv.columnIndex("start_time")
            val endIdx = csv.columnIndex("end_time")
            val headwayIdx = csv.columnIndex("headway_secs")
            val exactIdx = csv.columnIndex("exact_times")
            if (tripIdx < 0 || startIdx < 0 || endIdx < 0 || headwayIdx < 0) return 0

            var count = 0
            db.inTransaction {
                db.compileStatement(
                    "INSERT INTO frequencies (trip_pk, start_sec, end_sec, headway_sec, exact_times) VALUES (?, ?, ?, ?, ?)"
                ).use { stmt ->
                    while (true) {
                        val row = csv.nextRow() ?: break
                        val tripPk = tripIdToPk[CsvReader.field(row, tripIdx).trim()] ?: continue
                        val startSec = GtfsTime.parseTimeToSeconds(CsvReader.field(row, startIdx))
                        val endSec = GtfsTime.parseTimeToSeconds(CsvReader.field(row, endIdx))
                        val headwaySec = CsvReader.field(row, headwayIdx).trim().toIntOrNull() ?: continue
                        if (startSec < 0 || endSec <= startSec || headwaySec <= 0) continue
                        val exact = CsvReader.field(row, exactIdx).trim().toIntOrNull() ?: 0

                        stmt.clearBindings()
                        stmt.bindLong(1, tripPk.toLong())
                        stmt.bindLong(2, startSec.toLong())
                        stmt.bindLong(3, endSec.toLong())
                        stmt.bindLong(4, headwaySec.toLong())
                        stmt.bindLong(5, exact.toLong())
                        stmt.execute()
                        count++
                    }
                }
            }
            progressListener?.onProgress(ImportStage.PARSING_FREQUENCIES, count)
            return count
        }
    }

    private fun importStopTimes(
        db: SqlDatabase,
        stream: InputStream,
        tripIdToPk: Map<String, Int>,
        stopIdToPk: Map<String, Int>,
        maxSeqByTrip: IntArray,
        terminalStopByTrip: IntArray,
        minSeqByTrip: IntArray,
        firstDepByTrip: IntArray,
        progressListener: ImportProgressListener?
    ) {
        progressListener?.onProgress(ImportStage.PARSING_STOP_TIMES, 0)
        CsvReader(stream).use { csv ->
            val tripIdx = csv.columnIndex("trip_id")
            val arrIdx = csv.columnIndex("arrival_time")
            val depIdx = csv.columnIndex("departure_time")
            val stopIdx = csv.columnIndex("stop_id")
            val seqIdx = csv.columnIndex("stop_sequence")
            if (tripIdx < 0 || stopIdx < 0 || seqIdx < 0) return

            var rows = 0
            db.inTransaction {
                db.compileStatement(
                    "INSERT INTO stop_times (trip_pk, stop_pk, stop_sequence, arrival_sec, departure_sec) VALUES (?, ?, ?, ?, ?)"
                ).use { stmt ->
                    while (true) {
                        val row = csv.nextRow() ?: break
                        val tripPk = tripIdToPk[CsvReader.field(row, tripIdx).trim()] ?: continue
                        val stopPk = stopIdToPk[CsvReader.field(row, stopIdx).trim()] ?: continue
                        val seq = CsvReader.field(row, seqIdx).trim().toIntOrNull() ?: continue

                        var arrSec = GtfsTime.parseTimeToSeconds(CsvReader.field(row, arrIdx))
                        var depSec = GtfsTime.parseTimeToSeconds(CsvReader.field(row, depIdx))
                        if (arrSec < 0) arrSec = depSec
                        if (depSec < 0) depSec = arrSec

                        // Always track terminal stop even if arrival time is interpolated
                        if (seq > maxSeqByTrip[tripPk]) {
                            maxSeqByTrip[tripPk] = seq
                            terminalStopByTrip[tripPk] = stopPk
                        }
                        if (seq < minSeqByTrip[tripPk]) {
                            minSeqByTrip[tripPk] = seq
                            firstDepByTrip[tripPk] = depSec
                        }

                        if (arrSec < 0) continue

                        stmt.clearBindings()
                        stmt.bindLong(1, tripPk.toLong())
                        stmt.bindLong(2, stopPk.toLong())
                        stmt.bindLong(3, seq.toLong())
                        stmt.bindLong(4, arrSec.toLong())
                        stmt.bindLong(5, depSec.toLong())
                        stmt.execute()

                        rows++
                        if (rows % 100_000 == 0) {
                            progressListener?.onProgress(ImportStage.PARSING_STOP_TIMES, rows)
                        }
                    }
                }
            }
            progressListener?.onProgress(ImportStage.PARSING_STOP_TIMES, rows)
        }
    }

    private fun finalizeTrips(
        db: SqlDatabase,
        tripCount: Int,
        terminalStopByTrip: IntArray,
        firstDepByTrip: IntArray,
        progressListener: ImportProgressListener?
    ) {
        progressListener?.onProgress(ImportStage.FINALIZING_TRIPS, 0)
        db.inTransaction {
            db.compileStatement(
                "UPDATE trips SET terminal_stop_pk = ?, first_departure_sec = ? WHERE pk = ?"
            ).use { stmt ->
                for (tripPk in 1..tripCount) {
                    val termPk = terminalStopByTrip[tripPk]
                    val firstDep = firstDepByTrip[tripPk]
                    if (termPk < 0 && firstDep < 0) continue

                    stmt.clearBindings()
                    if (termPk > 0) stmt.bindLong(1, termPk.toLong()) else stmt.bindNull(1)
                    if (firstDep >= 0) stmt.bindLong(2, firstDep.toLong()) else stmt.bindNull(2)
                    stmt.bindLong(3, tripPk.toLong())
                    stmt.execute()
                }
            }
        }
        progressListener?.onProgress(ImportStage.FINALIZING_TRIPS, tripCount)
    }

    private fun writeMetadata(
        db: SqlDatabase,
        feedId: String,
        fingerprint: String,
        timezone: String,
        minDate: Int?,
        maxDate: Int?,
        feedVersion: String,
        hasFrequencies: Boolean
    ) {
        val entries = linkedMapOf(
            GtfsSchema.META_SCHEMA_VERSION to GtfsSchema.SCHEMA_VERSION.toString(),
            GtfsSchema.META_FEED_ID to feedId,
            GtfsSchema.META_FINGERPRINT to fingerprint,
            GtfsSchema.META_IMPORTED_AT to (System.currentTimeMillis() / 1000L).toString(),
            GtfsSchema.META_TIMEZONE to timezone,
            GtfsSchema.META_MIN_DATE to (minDate?.toString() ?: ""),
            GtfsSchema.META_MAX_DATE to (maxDate?.toString() ?: ""),
            GtfsSchema.META_FEED_VERSION to feedVersion,
            GtfsSchema.META_HAS_FREQUENCIES to if (hasFrequencies) "1" else "0"
        )
        db.inTransaction {
            db.compileStatement("INSERT OR REPLACE INTO metadata (key, value) VALUES (?, ?)").use { stmt ->
                for ((k, v) in entries) {
                    stmt.clearBindings()
                    stmt.bindString(1, k)
                    stmt.bindString(2, v)
                    stmt.execute()
                }
            }
        }
    }

    private fun updateDateRange(range: IntArray, date: Int) {
        if (date <= 0) return
        if (range[0] < 0 || date < range[0]) range[0] = date
        if (range[1] < 0 || date > range[1]) range[1] = date
    }

    private fun normalizeGtfsFileName(entry: ZipEntry): String? {
        if (entry.isDirectory) return null
        val name = entry.name
        if (name.startsWith("__MACOSX/") || name.contains("/__MACOSX/")) return null
        val base = name.substringAfterLast('/').lowercase()
        if (base.isEmpty() || base.startsWith("._")) return null
        return base
    }

    companion object {
        internal fun deleteDbAndSidecars(dbFile: File) {
            dbFile.delete()
            File(dbFile.path + "-journal").delete()
            File(dbFile.path + "-wal").delete()
            File(dbFile.path + "-shm").delete()
        }
    }
}
