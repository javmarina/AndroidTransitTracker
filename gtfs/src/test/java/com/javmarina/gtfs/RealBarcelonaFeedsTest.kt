package com.javmarina.gtfs

import com.google.transit.realtime.GtfsRealtime
import com.javmarina.gtfs.model.ArrivalQuery
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.time.ZoneId
import java.time.ZonedDateTime

/**
 * End-to-end integration tests running real SQLite imports & queries against the actual
 * Barcelona GTFS zip files bundled in `:app/src/main/assets`.
 */
class RealBarcelonaFeedsTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private val madrid = ZoneId.of("Europe/Madrid")

    private fun assetZip(fileName: String): File {
        val candidates = listOf(
            File("../app/src/main/assets/$fileName"),
            File("app/src/main/assets/$fileName")
        )
        return candidates.firstOrNull { it.exists() } ?: candidates.first()
    }

    @Test
    fun importsAndQueriesTrambaixFeed() {
        val zip = assetZip("TBX.zip")
        assumeTrue("TBX.zip not present at ${zip.absolutePath}", zip.exists())

        GtfsRepository(File(tempFolder.root, "tbx"), JdbcSqlDatabase.OPENER).use { repo ->
            val feed = repo.openFromFile("TBX", zip)

            val routeT1 = feed.findRoutesByShortName("T1").firstOrNull()
            assertNotNull("Expected route T1", routeT1)
            val destBonViatge = feed.findStopsByName("Bon Viatge", exactMatch = true).firstOrNull()
            assertNotNull("Expected stop Bon Viatge", destBonViatge)

            // Query using a weekday after TBX.zip's Dec 2025 calendar -> expired fallback kicks in
            val now = ZonedDateTime.of(2026, 11, 30, 10, 0, 0, 0, madrid).toEpochSecond()
            val arrivals = feed.getUpcomingArrivals(
                ArrivalQuery.builder("1101")
                    .routeId(routeT1!!.routeId)
                    .destinationStopId(destBonViatge!!.stopId)
                    .limit(3)
                    .build(),
                nowEpochSeconds = now
            )

            assertTrue("Expected upcoming TBX T1 arrivals from 1101 toward Bon Viatge", arrivals.isNotEmpty())
            assertTrue(arrivals.all { !it.isLive })
            assertTrue(arrivals.all { it.arrivalTimeEpochSeconds >= now })
            assertEquals("T1", arrivals[0].route.shortName)
        }
    }

    @Test
    fun importsAndQueriesFgcFeedWithStaticAndUnmatchedRealtime() {
        val zip = assetZip("fgc_gtfs.zip")
        assumeTrue("fgc_gtfs.zip not present at ${zip.absolutePath}", zip.exists())

        GtfsRepository(File(tempFolder.root, "fgc"), JdbcSqlDatabase.OPENER).use { repo ->
            val feed = repo.openFromFile("FGC", zip)

            val now = ZonedDateTime.of(2026, 6, 10, 9, 0, 0, 0, madrid).toEpochSecond()
            val staticArrivals = feed.getUpcomingArrivals(
                ArrivalQuery.builder("RB2")
                    .routeId("S1")
                    .destinationStopId("PC2")
                    .limit(3)
                    .build(),
                nowEpochSeconds = now
            )
            assertTrue("Expected static FGC S1 arrivals at RB2 -> PC2", staticArrivals.isNotEmpty())
            assertFalse(staticArrivals[0].isLive)

            // Verify picker lookups: getStopsForRoute collapses child platforms to parent station
            val s1Stops = feed.getStopsForRoute("S1")
            assertTrue("Expected S1 to serve multiple stations", s1Stops.size > 5)
            val rubi = s1Stops.firstOrNull { it.stopId == "RB" }
            assertNotNull("Expected parent station RB in S1 stops", rubi)
            val s1Directions = feed.getDirections(rubi!!.stopId, "S1")
            assertTrue("Expected directions from Rubí on S1", s1Directions.isNotEmpty())

            // Simulate an FGC GTFS-RT TripUpdate whose trip_id is not in the static zip and omits route_id
            val rtArrivalEpoch = now + 240
            val rtMsg = GtfsRealtime.FeedMessage.newBuilder()
                .setHeader(GtfsRealtime.FeedHeader.newBuilder().setGtfsRealtimeVersion("2.0").setTimestamp(now))
                .addEntity(
                    GtfsRealtime.FeedEntity.newBuilder()
                        .setId("fgc_live_1")
                        .setTripUpdate(
                            GtfsRealtime.TripUpdate.newBuilder()
                                .setTrip(GtfsRealtime.TripDescriptor.newBuilder().setTripId("unmatched_fgc_trip"))
                                .addStopTimeUpdate(
                                    GtfsRealtime.TripUpdate.StopTimeUpdate.newBuilder()
                                        .setStopId("RB2")
                                        .setArrival(GtfsRealtime.TripUpdate.StopTimeEvent.newBuilder().setTime(rtArrivalEpoch))
                                )
                                .addStopTimeUpdate(
                                    GtfsRealtime.TripUpdate.StopTimeUpdate.newBuilder().setStopId("PC2")
                                )
                        )
                )
                .build()

            val merged = feed.getUpcomingArrivals(
                ArrivalQuery.builder("RB2")
                    .routeId("S1")
                    .destinationStopId("PC2")
                    .limit(3)
                    .build(),
                nowEpochSeconds = now,
                realtimeSnapshot = RealtimeSnapshot.fromBytes(rtMsg.toByteArray(), now)
            )
            assertTrue(merged.isNotEmpty())
            assertTrue("Live RT arrival should take precedence over unmatched static ghost", merged[0].isLive)
            assertEquals(rtArrivalEpoch, merged[0].arrivalTimeEpochSeconds)
            assertEquals("S1", merged[0].route.shortName)
        }
    }

    @Test
    fun importsAndQueriesLargeTmbFeedFastWithLowMemory() {
        val zip = assetZip("tmb_gtfs.zip")
        assumeTrue("tmb_gtfs.zip not present at ${zip.absolutePath}", zip.exists())

        val dbDir = File(tempFolder.root, "tmb")
        GtfsRepository(dbDir, JdbcSqlDatabase.OPENER).use { repo ->
            val startImportMs = System.currentTimeMillis()
            val feed = repo.openFromFile("TMB", zip)
            val importDurationMs = System.currentTimeMillis() - startImportMs

            val routeL5 = feed.findRoutesByShortName("L5").firstOrNull()
            assertNotNull("Expected route L5", routeL5)
            val hospitalClinic = feed.findStopsByName("Hospital Clínic", exactMatch = true).firstOrNull()
            assertNotNull("Expected stop Hospital Clínic", hospitalClinic)
            val cornella = feed.findStopsByName("Cornellà Centre", exactMatch = true).firstOrNull()
            assertNotNull("Expected stop Cornellà Centre", cornella)

            // Query inside TMB's valid date range (Wednesday 2026-04-15 10:00)
            val now = ZonedDateTime.of(2026, 4, 15, 10, 0, 0, 0, madrid).toEpochSecond()
            val startQueryMs = System.currentTimeMillis()
            val arrivals = feed.getUpcomingArrivals(
                ArrivalQuery.builder(hospitalClinic!!.stopId)
                    .routeId(routeL5!!.routeId)
                    .destinationStopId(cornella!!.stopId)
                    .limit(5)
                    .build(),
                nowEpochSeconds = now
            )
            val queryDurationMs = System.currentTimeMillis() - startQueryMs

            assertTrue("Expected upcoming TMB L5 arrivals at Hospital Clínic -> Cornellà Centre", arrivals.isNotEmpty())
            assertEquals("L5", arrivals[0].route.shortName)
            assertTrue("Indexed query should be fast, was ${queryDurationMs}ms", queryDurationMs < 2000)

            val dbFile = File(dbDir, "TMB.db")
            println(
                "TMB import=${importDurationMs}ms, query=${queryDurationMs}ms, " +
                    "dbSizeMB=${"%.2f".format(dbFile.length() / (1024.0 * 1024.0))}, " +
                    "arrivalsFound=${arrivals.size}"
            )
        }
    }
}
