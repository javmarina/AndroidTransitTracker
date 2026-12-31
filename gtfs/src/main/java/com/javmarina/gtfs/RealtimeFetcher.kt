package com.javmarina.gtfs

import com.google.transit.realtime.GtfsRealtime
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.OutputStream
import java.net.HttpURLConnection
import java.net.URI

/**
 * Pluggable HTTP transport for downloading GTFS static zips and GTFS-Realtime protobuf feeds.
 */
fun interface RealtimeFetcher {
    @Throws(IOException::class)
    fun fetch(url: String): ByteArray

    /**
     * Streams the response body from [url] directly into [output] without buffering the full
     * payload in memory.
     */
    @Throws(IOException::class)
    fun fetchToOutputStream(url: String, output: OutputStream) {
        output.write(fetch(url))
    }
}

/**
 * Zero-dependency [RealtimeFetcher] backed by [HttpURLConnection].
 */
class DefaultRealtimeFetcher @JvmOverloads constructor(
    private val connectTimeoutMs: Int = DEFAULT_TIMEOUT_MS,
    private val readTimeoutMs: Int = DEFAULT_TIMEOUT_MS
) : RealtimeFetcher {

    @Throws(IOException::class)
    override fun fetch(url: String): ByteArray {
        val out = ByteArrayOutputStream()
        fetchToOutputStream(url, out)
        return out.toByteArray()
    }

    @Throws(IOException::class)
    override fun fetchToOutputStream(url: String, output: OutputStream) {
        val parsedUrl = try {
            URI.create(url).toURL()
        } catch (e: IllegalArgumentException) {
            throw IOException("Invalid GTFS URL: $url", e)
        }
        val connection = (parsedUrl.openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = connectTimeoutMs
            readTimeout = readTimeoutMs
            instanceFollowRedirects = true
            setRequestProperty("User-Agent", USER_AGENT)
        }
        try {
            val status = connection.responseCode
            if (status !in 200..299) {
                throw IOException("HTTP $status fetching GTFS feed from $url")
            }
            connection.inputStream.use { input ->
                input.copyTo(output, bufferSize = STREAM_BUFFER_BYTES)
            }
        } finally {
            connection.disconnect()
        }
    }

    companion object {
        const val DEFAULT_TIMEOUT_MS = 10_000
        private const val STREAM_BUFFER_BYTES = 64 * 1024
        private const val USER_AGENT =
            "Mozilla/5.0 (Linux; Android) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.0.0 Mobile Safari/537.36"
    }
}

/**
 * A parsed GTFS-Realtime protobuf snapshot that can be reused across multiple queries
 * in the same refresh cycle without re-downloading the feed.
 */
class RealtimeSnapshot internal constructor(
    val feedMessage: GtfsRealtime.FeedMessage,
    val fetchedAtEpochSeconds: Long
) {
    companion object {
        @JvmStatic
        @JvmOverloads
        @Throws(IOException::class)
        fun fromBytes(
            bytes: ByteArray,
            fetchedAtEpochSeconds: Long = System.currentTimeMillis() / 1000L
        ): RealtimeSnapshot {
            val message = GtfsRealtime.FeedMessage.parseFrom(bytes)
            return RealtimeSnapshot(message, fetchedAtEpochSeconds)
        }
    }
}
