package com.javmarina.gtfs

import com.google.transit.realtime.GtfsRealtime
import com.javmarina.gtfs.model.ArrivalQuery
import com.javmarina.gtfs.model.ImportStage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.OutputStream
import java.nio.charset.StandardCharsets
import java.time.ZoneId
import java.time.ZonedDateTime
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class GtfsFeedEngineTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private val madrid = ZoneId.of("Europe/Madrid")

    private fun epoch(year: Int, month: Int, day: Int, hour: Int, minute: Int, second: Int = 0): Long {
        return ZonedDateTime.of(year, month, day, hour, minute, second, 0, madrid).toEpochSecond()
    }

    private fun buildSyntheticZip(name: String, files: Map<String, String>): File {
        val zipFile = File(tempFolder.root, name)
        ZipOutputStream(FileOutputStream(zipFile)).use { zos ->
            for ((fileName, content) in files) {
                zos.putNextEntry(ZipEntry(fileName))
                zos.write(content.toByteArray(StandardCharsets.UTF_8))
                zos.closeEntry()
            }
        }
        return zipFile
    }

    private fun sampleFeedFiles(): Map<String, String> = linkedMapOf(
        "agency.txt" to """
            agency_id,agency_name,agency_url,agency_timezone
            A1,Test Transit,https://example.com,Europe/Madrid
        """.trimIndent(),
        "routes.txt" to """
            route_id,route_short_name,route_long_name,route_type,route_color,route_text_color
            R1,L1,Line One,1,CE1126,FFFFFF
            R2,L2,Frequent Line,1,93248F,FFFFFF
        """.trimIndent(),
        "stops.txt" to """
            stop_id,stop_code,stop_name,stop_lat,stop_lon,location_type,parent_station,platform_code
            ST_A,A,Central Station,41.38,2.16,1,,
            ST_A1,A1,Central Station,41.38,2.16,0,ST_A,1
            ST_A2,A2,Central Station,41.38,2.16,0,ST_A,2
            ST_B,B,Midtown,41.39,2.17,0,,
            ST_C,C,North Terminal,41.40,2.18,1,,
            ST_C1,C1,North Terminal,41.40,2.18,0,ST_C,1
        """.trimIndent(),
        "calendar.txt" to """
            service_id,monday,tuesday,wednesday,thursday,friday,saturday,sunday,start_date,end_date
            WKDAY,1,1,1,1,1,0,0,20260501,20260531
            WKEND,0,0,0,0,0,1,1,20260501,20260531
        """.trimIndent(),
        // 2026-05-04 is Monday (WKDAY); remove WKDAY on 2026-05-05 (Tuesday holiday) and add WKEND instead
        "calendar_dates.txt" to """
            service_id,date,exception_type
            WKDAY,20260505,2
            WKEND,20260505,1
        """.trimIndent(),
        "trips.txt" to """
            route_id,service_id,trip_id,trip_headsign,direction_id
            R1,WKDAY,T_WD_1,Northbound,0
            R1,WKDAY,T_WD_2,Northbound,0
            R1,WKDAY,T_WD_LATE,Late Night,0
            R1,WKEND,T_WE_1,Weekend North,0
            R2,WKDAY,T_FREQ_1,Freq North,0
        """.trimIndent(),
        "frequencies.txt" to """
            trip_id,start_time,end_time,headway_secs,exact_times
            T_FREQ_1,08:00:00,10:00:00,600,1
        """.trimIndent(),
        // Put stop_times out of order intentionally to test zip handling
        "stop_times.txt" to """
            trip_id,arrival_time,departure_time,stop_id,stop_sequence
            T_WD_1,08:10:00,08:10:00,ST_A1,1
            T_WD_1,08:15:00,08:15:00,ST_B,2
            T_WD_1,08:25:00,08:25:00,ST_C1,3
            T_WD_2,08:30:00,08:30:00,ST_A1,1
            T_WD_2,08:35:00,08:35:00,ST_B,2
            T_WD_2,08:45:00,08:45:00,ST_C1,3
            T_WD_LATE,24:15:00,24:15:00,ST_A1,1
            T_WD_LATE,24:25:00,24:25:00,ST_C1,2
            T_WE_1,08:20:00,08:20:00,ST_A1,1
            T_WE_1,08:35:00,08:35:00,ST_C1,2
            T_FREQ_1,00:00:00,00:00:00,ST_A2,1
            T_FREQ_1,00:04:00,00:04:00,ST_B,2
            T_FREQ_1,00:12:00,00:12:00,ST_C1,3
        """.trimIndent()
    )

    @Test
    fun calendarsExceptionsParentStationAndDirectionsWork() {
        val zip = buildSyntheticZip("synth.zip", sampleFeedFiles())
        val repo = GtfsRepository(File(tempFolder.root, "db"), JdbcSqlDatabase.OPENER)
        val stages = ArrayList<ImportStage>()

        repo.use {
            val feed = repo.openFromFile("synth", zip) { stage, _ -> stages.add(stage) }
            assertTrue(stages.contains(ImportStage.PARSING_STOP_TIMES))
            assertTrue(stages.contains(ImportStage.COMPLETED))

            // Parent station ST_A expands to ST_A1/ST_A2; parent destination ST_C expands to ST_C1
            val mondayMorning = epoch(2026, 5, 4, 8, 0)
            val arrivals = feed.getUpcomingArrivals(
                ArrivalQuery.builder("ST_A")
                    .routeId("R1")
                    .destinationStopId("ST_C")
                    .build(),
                nowEpochSeconds = mondayMorning
            )
            assertEquals(2, arrivals.size)
            assertEquals("T_WD_1", arrivals[0].tripId)
            assertEquals(epoch(2026, 5, 4, 8, 10), arrivals[0].arrivalTimeEpochSeconds)
            assertEquals("ST_C1", arrivals[0].destination?.stopId)
            assertEquals("T_WD_2", arrivals[1].tripId)

            // Holiday exception on Tuesday 2026-05-05: WKDAY removed, WKEND added
            val tuesdayHoliday = epoch(2026, 5, 5, 8, 0)
            val holidayArrivals = feed.getUpcomingArrivals(
                ArrivalQuery.builder("ST_A").routeId("R1").build(),
                nowEpochSeconds = tuesdayHoliday
            )
            assertEquals(1, holidayArrivals.size)
            assertEquals("T_WE_1", holidayArrivals[0].tripId)
            assertEquals(epoch(2026, 5, 5, 8, 20), holidayArrivals[0].arrivalTimeEpochSeconds)

            // UI lookup helpers
            assertEquals("R1", feed.findRoutesByShortName("L1").single().routeId)
            assertTrue(feed.findStopsByName("Central", exactMatch = false).any { it.stopId == "ST_A" })
            val directions = feed.getDirections("ST_A", "R1")
            assertTrue(directions.any { it.destinationStop.stopId == "ST_C1" })
        }
    }

    @Test
    fun postMidnightTripsBelongToPreviousServiceDay() {
        val zip = buildSyntheticZip("postmid.zip", sampleFeedFiles())
        GtfsRepository(File(tempFolder.root, "db_pm"), JdbcSqlDatabase.OPENER).use { repo ->
            val feed = repo.openFromFile("postmid", zip)
            // Tuesday 2026-05-05 at 00:05 AM -> Monday 2026-05-04's 24:15:00 trip arrives in 10 minutes!
            val earlyTuesday = epoch(2026, 5, 5, 0, 5)
            val arrivals = feed.getUpcomingArrivals(
                ArrivalQuery.builder("ST_A").routeId("R1").build(),
                nowEpochSeconds = earlyTuesday
            )
            assertEquals(1, arrivals.size)
            assertEquals("T_WD_LATE", arrivals[0].tripId)
            assertEquals(epoch(2026, 5, 5, 0, 15), arrivals[0].arrivalTimeEpochSeconds)
        }
    }

    @Test
    fun frequenciesTxtExpandsWithStopOffset() {
        val zip = buildSyntheticZip("freq.zip", sampleFeedFiles())
        GtfsRepository(File(tempFolder.root, "db_freq"), JdbcSqlDatabase.OPENER).use { repo ->
            val feed = repo.openFromFile("freq", zip)
            // Query at ST_B (4 minutes offset from ST_A2) at Monday 08:10 -> expect 08:14, 08:24, 08:34
            val now = epoch(2026, 5, 4, 8, 10)
            val arrivals = feed.getUpcomingArrivals(
                ArrivalQuery.builder("ST_B").routeId("R2").limit(3).build(),
                nowEpochSeconds = now
            )
            assertEquals(3, arrivals.size)
            assertEquals(epoch(2026, 5, 4, 8, 14), arrivals[0].arrivalTimeEpochSeconds)
            assertEquals(epoch(2026, 5, 4, 8, 24), arrivals[1].arrivalTimeEpochSeconds)
            assertEquals(epoch(2026, 5, 4, 8, 34), arrivals[2].arrivalTimeEpochSeconds)
        }
    }

    @Test
    fun expiredFeedFallbackRespectsFlagAndWeekday() {
        val zip = buildSyntheticZip("expired.zip", sampleFeedFiles())
        GtfsRepository(File(tempFolder.root, "db_exp"), JdbcSqlDatabase.OPENER).use { repo ->
            val feed = repo.openFromFile("expired", zip)
            // Saturday 2026-08-01 (well after May 2026 feed end)
            val futureSaturday = epoch(2026, 8, 1, 8, 0)

            val strict = feed.getUpcomingArrivals(
                ArrivalQuery.builder("ST_A").routeId("R1").allowExpiredFallback(false).build(),
                nowEpochSeconds = futureSaturday
            )
            assertTrue(strict.isEmpty())

            val fallback = feed.getUpcomingArrivals(
                ArrivalQuery.builder("ST_A").routeId("R1").allowExpiredFallback(true).build(),
                nowEpochSeconds = futureSaturday
            )
            assertEquals(1, fallback.size)
            assertEquals("T_WE_1", fallback[0].tripId)
            assertEquals(epoch(2026, 8, 1, 8, 20), fallback[0].arrivalTimeEpochSeconds)
        }
    }

    @Test
    fun realtimeMergeHandlesDelaysCancellationsSkippedAddedTripsAndFallback() {
        val zip = buildSyntheticZip("rt.zip", sampleFeedFiles())
        GtfsRepository(File(tempFolder.root, "db_rt"), JdbcSqlDatabase.OPENER).use { repo ->
            val feed = repo.openFromFile("rt", zip)
            // Monday 2026-05-04 08:12 (T_WD_1 was scheduled at 08:10, T_WD_2 at 08:30)
            val now = epoch(2026, 5, 4, 8, 12)

            val rtMessage = GtfsRealtime.FeedMessage.newBuilder()
                .setHeader(
                    GtfsRealtime.FeedHeader.newBuilder()
                        .setGtfsRealtimeVersion("2.0")
                        .setTimestamp(now)
                )
                // T_WD_1 delayed by +6 min (360s) -> arrives 08:16 (even though scheduled 08:10 is in past!)
                .addEntity(
                    GtfsRealtime.FeedEntity.newBuilder()
                        .setId("e1")
                        .setTripUpdate(
                            GtfsRealtime.TripUpdate.newBuilder()
                                .setTrip(GtfsRealtime.TripDescriptor.newBuilder().setTripId("T_WD_1"))
                                .addStopTimeUpdate(
                                    GtfsRealtime.TripUpdate.StopTimeUpdate.newBuilder()
                                        .setStopId("ST_A1")
                                        .setArrival(GtfsRealtime.TripUpdate.StopTimeEvent.newBuilder().setDelay(360))
                                )
                                .addStopTimeUpdate(
                                    GtfsRealtime.TripUpdate.StopTimeUpdate.newBuilder().setStopId("ST_C1")
                                )
                        )
                )
                // T_WD_2 is CANCELED
                .addEntity(
                    GtfsRealtime.FeedEntity.newBuilder()
                        .setId("e2")
                        .setTripUpdate(
                            GtfsRealtime.TripUpdate.newBuilder()
                                .setTrip(
                                    GtfsRealtime.TripDescriptor.newBuilder()
                                        .setTripId("T_WD_2")
                                        .setScheduleRelationship(GtfsRealtime.TripDescriptor.ScheduleRelationship.CANCELED)
                                )
                        )
                )
                // Added extra trip not in static GTFS, explicit arrival at 08:22
                .addEntity(
                    GtfsRealtime.FeedEntity.newBuilder()
                        .setId("e3")
                        .setTripUpdate(
                            GtfsRealtime.TripUpdate.newBuilder()
                                .setTrip(
                                    GtfsRealtime.TripDescriptor.newBuilder()
                                        .setTripId("T_ADDED_99")
                                        .setRouteId("R1")
                                )
                                .addStopTimeUpdate(
                                    GtfsRealtime.TripUpdate.StopTimeUpdate.newBuilder()
                                        .setStopId("ST_A1")
                                        .setArrival(
                                            GtfsRealtime.TripUpdate.StopTimeEvent.newBuilder()
                                                .setTime(epoch(2026, 5, 4, 8, 22))
                                        )
                                )
                                .addStopTimeUpdate(
                                    GtfsRealtime.TripUpdate.StopTimeUpdate.newBuilder().setStopId("ST_C1")
                                )
                        )
                )
                .build()

            val snapshot = RealtimeSnapshot.fromBytes(rtMessage.toByteArray(), now)
            val arrivals = feed.getUpcomingArrivals(
                ArrivalQuery.builder("ST_A").routeId("R1").destinationStopId("ST_C").build(),
                nowEpochSeconds = now,
                realtimeSnapshot = snapshot
            )

            assertEquals(2, arrivals.size)
            // First: delayed T_WD_1 at 08:16
            assertEquals("T_WD_1", arrivals[0].tripId)
            assertTrue(arrivals[0].isLive)
            assertEquals(epoch(2026, 5, 4, 8, 16), arrivals[0].arrivalTimeEpochSeconds)
            assertEquals(360, arrivals[0].delaySeconds)
            // Second: added T_ADDED_99 at 08:22 (T_WD_2 was canceled!)
            assertEquals("T_ADDED_99", arrivals[1].tripId)
            assertTrue(arrivals[1].isLive)
            assertEquals(epoch(2026, 5, 4, 8, 22), arrivals[1].arrivalTimeEpochSeconds)

            // Fallback to static when fetcher throws IOException
            val failingFetcher = RealtimeFetcher { throw IOException("offline") }
            val fallback = feed.getUpcomingArrivalsFromUrl(
                ArrivalQuery.builder("ST_A").routeId("R1").destinationStopId("ST_C").build(),
                realtimeUrl = "https://offline.example/rt",
                nowEpochSeconds = now,
                fetcher = failingFetcher
            )
            assertEquals(1, fallback.size)
            assertEquals("T_WD_2", fallback[0].tripId)
            assertFalse(fallback[0].isLive)
        }
    }

    @Test
    fun repositoryReusesCachedDbUntilFingerprintChanges() {
        val zip = buildSyntheticZip("cache.zip", sampleFeedFiles())
        val dbDir = File(tempFolder.root, "db_cache")

        var importCount = 0
        GtfsRepository(dbDir, JdbcSqlDatabase.OPENER).use { repo ->
            val feed1 = repo.openFromFile("feed", zip, fingerprint = "v1") { stage, _ ->
                if (stage == ImportStage.COMPLETED) importCount++
            }
            assertNotNull(feed1.getRoute("R1"))
            assertEquals(1, importCount)
        }

        // Reopen in a brand-new repository instance with same fingerprint -> zero re-import!
        GtfsRepository(dbDir, JdbcSqlDatabase.OPENER).use { repo ->
            val feed2 = repo.openFromFile("feed", zip, fingerprint = "v1") { stage, _ ->
                if (stage == ImportStage.COMPLETED) importCount++
            }
            assertNotNull(feed2.getRoute("R1"))
            assertEquals(1, importCount)

            // Bump fingerprint -> triggers atomic re-import
            val feed3 = repo.openFromFile("feed", zip, fingerprint = "v2") { stage, _ ->
                if (stage == ImportStage.COMPLETED) importCount++
            }
            assertEquals("v2", feed3.metadata.fingerprint)
            assertEquals(2, importCount)
        }
    }

    @Test
    fun importFromUrlStreamsDirectlyToDiskWithoutBufferingByteArray() {
        val zip = buildSyntheticZip("streamed.zip", sampleFeedFiles())
        val dbDir = File(tempFolder.root, "db_stream")
        var streamedCalled = false

        val streamingFetcher = object : RealtimeFetcher {
            override fun fetch(url: String): ByteArray {
                throw AssertionError("importFromUrl must stream via fetchToOutputStream instead of fetch()")
            }

            override fun fetchToOutputStream(url: String, output: OutputStream) {
                streamedCalled = true
                zip.inputStream().use { it.copyTo(output) }
            }
        }

        GtfsRepository(dbDir, JdbcSqlDatabase.OPENER).use { repo ->
            val feed = repo.importFromUrl("streamed", "https://example.com/gtfs.zip", streamingFetcher)
            assertTrue(streamedCalled)
            assertNotNull(feed.getRoute("R1"))
        }
    }

    @Test
    fun deleteUnusedFeedsRemovesOnlyInactiveDatabases() {
        val zip = buildSyntheticZip("prune.zip", sampleFeedFiles())
        val dbDir = File(tempFolder.root, "db_prune")

        GtfsRepository(dbDir, JdbcSqlDatabase.OPENER).use { repo ->
            repo.openFromFile("keep_me", zip, fingerprint = "v1")
            repo.openFromFile("drop_open", zip, fingerprint = "v1")
            repo.openFromFile("drop_closed", zip, fingerprint = "v1")
        }

        GtfsRepository(dbDir, JdbcSqlDatabase.OPENER).use { repo ->
            assertNotNull(repo.openExisting("keep_me"))
            assertNotNull(repo.openExisting("drop_open"))
            // Leave drop_closed unopened on disk to verify disk-only pruning as well

            val removed = repo.deleteUnusedFeeds(setOf("keep_me"))
            assertEquals(2, removed)
            assertNotNull(repo.openExisting("keep_me"))
            assertEquals(null, repo.openExisting("drop_open"))
            assertEquals(null, repo.openExisting("drop_closed"))
            assertTrue(File(dbDir, "keep_me.db").exists())
            assertFalse(File(dbDir, "drop_open.db").exists())
            assertFalse(File(dbDir, "drop_closed.db").exists())
        }
    }
}
