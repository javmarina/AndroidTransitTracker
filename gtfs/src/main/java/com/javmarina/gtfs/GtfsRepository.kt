package com.javmarina.gtfs

import android.content.Context
import com.javmarina.gtfs.internal.AndroidSqlDatabase
import com.javmarina.gtfs.internal.GtfsSchema
import com.javmarina.gtfs.internal.GtfsZipImporter
import com.javmarina.gtfs.internal.SqlDatabaseOpener
import com.javmarina.gtfs.model.ImportProgressListener
import java.io.BufferedOutputStream
import java.io.Closeable
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.security.DigestOutputStream
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap

/**
 * Manages persistent per-feed SQLite databases and open [GtfsFeed] handles.
 *
 * Feeds are imported once on first use (or whenever the source zip's fingerprint changes) and
 * reopened instantaneously on subsequent app launches with minimal RAM.
 */
class GtfsRepository internal constructor(
    private val storageDir: File,
    private val dbOpener: SqlDatabaseOpener
) : Closeable {

    private val importer = GtfsZipImporter(dbOpener)
    private val openFeeds = ConcurrentHashMap<String, GtfsFeed>()
    private val feedLocks = ConcurrentHashMap<String, Any>()
    private val importLocks = ConcurrentHashMap<String, Any>()

    /**
     * Creates a repository storing SQLite databases under [storageDir].
     */
    constructor(storageDir: File) : this(storageDir, AndroidSqlDatabase.OPENER)

    /**
     * Creates a repository storing SQLite databases under `noBackupFilesDir/gtfs` (recommended
     * for Android apps so large imported indexes aren't uploaded to Auto Backup).
     */
    constructor(context: Context) : this(
        File(context.applicationContext.noBackupFilesDir, DEFAULT_DIR_NAME),
        AndroidSqlDatabase.OPENER
    )

    /**
     * Opens a GTFS feed backed by a zip file in Android's `assets/` folder.
     * Re-imports automatically if the asset zip content has changed since the last import.
     */
    @JvmOverloads
    @Throws(IOException::class)
    fun openFromAsset(
        context: Context,
        feedId: String,
        assetPath: String,
        progressListener: ImportProgressListener? = null
    ): GtfsFeed {
        val appContext = context.applicationContext
        val fingerprint = appContext.assets.open(assetPath).use { computeSha256(it) }
        return openOrImport(feedId, fingerprint) { dbFile ->
            importer.importFromStreamSupplier(
                streamSupplier = { appContext.assets.open(assetPath) },
                targetDbFile = dbFile,
                feedId = feedId,
                fingerprint = fingerprint,
                progressListener = progressListener
            )
        }
    }

    /**
     * Opens a GTFS feed backed by a local zip [File] (e.g. a downloaded feed).
     * Re-imports automatically when [fingerprint] (defaulting to file length + lastModified) changes.
     */
    @JvmOverloads
    @Throws(IOException::class)
    fun openFromFile(
        feedId: String,
        zipFile: File,
        fingerprint: String? = null,
        progressListener: ImportProgressListener? = null
    ): GtfsFeed {
        if (!zipFile.exists()) {
            throw IOException("GTFS zip file not found: ${zipFile.absolutePath}")
        }
        val effectiveFingerprint = fingerprint ?: "${zipFile.length()}:${zipFile.lastModified()}"
        return openOrImport(feedId, effectiveFingerprint) { dbFile ->
            importer.importFromFile(
                zipFile = zipFile,
                targetDbFile = dbFile,
                feedId = feedId,
                fingerprint = effectiveFingerprint,
                progressListener = progressListener
            )
        }
    }

    /**
     * Downloads a GTFS static zip from [url] directly to disk (without buffering the archive in
     * RAM) and imports it atomically, replacing any previous version.
     */
    @JvmOverloads
    @Throws(IOException::class)
    fun importFromUrl(
        feedId: String,
        url: String,
        fetcher: RealtimeFetcher = DefaultRealtimeFetcher(30_000, 60_000),
        progressListener: ImportProgressListener? = null
    ): GtfsFeed {
        if (!storageDir.exists()) storageDir.mkdirs()
        val tempZip = File(storageDir, "${sanitizeFileName(feedId)}.download.zip.tmp")
        try {
            val digest = MessageDigest.getInstance("SHA-256")
            DigestOutputStream(
                BufferedOutputStream(FileOutputStream(tempZip), STREAM_BUFFER_BYTES),
                digest
            ).use { out ->
                fetcher.fetchToOutputStream(url, out)
                out.flush()
            }
            val fingerprint = digest.digest().joinToString("") { "%02x".format(it) }
            return openFromFile(feedId, tempZip, fingerprint, progressListener)
        } finally {
            tempZip.delete()
        }
    }

    /**
     * Opens an already-imported feed without requiring its source zip, or returns null if not imported yet.
     * Returns cached handles lock-free so readers are never blocked by background re-imports.
     */
    fun openExisting(feedId: String): GtfsFeed? {
        openFeeds[feedId]?.let { return it }
        val lock = lockFor(feedId)
        synchronized(lock) {
            openFeeds[feedId]?.let { return it }
            val dbFile = dbFileFor(feedId)
            if (!dbFile.exists()) return null
            return try {
                GtfsFeed.openInternal(dbFile, dbOpener).also { openFeeds[feedId] = it }
            } catch (_: IOException) {
                null
            }
        }
    }

    /**
     * Closes and deletes the persisted SQLite database for [feedId].
     */
    fun deleteFeed(feedId: String) {
        val lock = lockFor(feedId)
        synchronized(lock) {
            openFeeds.remove(feedId)?.close()
            GtfsZipImporter.deleteDbAndSidecars(dbFileFor(feedId))
        }
    }

    /**
     * Closes and deletes every stored GTFS database whose feed ID is not in [activeFeedIds].
     * Returns the number of feed databases removed.
     */
    fun deleteUnusedFeeds(activeFeedIds: Set<String>): Int {
        var deletedCount = 0
        for (feedId in openFeeds.keys.toList()) {
            if (feedId !in activeFeedIds) {
                deleteFeed(feedId)
                deletedCount++
            }
        }

        val activeDbNames = activeFeedIds.mapTo(HashSet(activeFeedIds.size)) {
            "${sanitizeFileName(it)}.db"
        }
        val files = storageDir.listFiles() ?: return deletedCount
        for (file in files) {
            val name = file.name
            if (!name.endsWith(".db")) continue
            if (name in activeDbNames) continue
            val inferredId = name.removeSuffix(".db")
            synchronized(lockFor(inferredId)) {
                if (file.exists()) {
                    openFeeds.remove(inferredId)?.close()
                    GtfsZipImporter.deleteDbAndSidecars(file)
                    deletedCount++
                }
            }
        }
        return deletedCount
    }

    override fun close() {
        for (feedId in openFeeds.keys.toList()) {
            synchronized(lockFor(feedId)) {
                openFeeds.remove(feedId)?.close()
            }
        }
    }

    private fun openOrImport(
        feedId: String,
        fingerprint: String,
        doImport: (File) -> Unit
    ): GtfsFeed {
        val importLock = importLockFor(feedId)
        synchronized(importLock) {
            openFeeds[feedId]?.let { cached ->
                if (cached.metadata.fingerprint == fingerprint) {
                    return cached
                }
            }

            if (!storageDir.exists()) storageDir.mkdirs()
            val dbFile = dbFileFor(feedId)

            if (dbFile.exists() && isUpToDate(dbFile, fingerprint)) {
                val previous: GtfsFeed?
                val fresh: GtfsFeed
                synchronized(lockFor(feedId)) {
                    openFeeds[feedId]?.let { cached ->
                        if (cached.metadata.fingerprint == fingerprint) {
                            return cached
                        }
                    }
                    fresh = GtfsFeed.openInternal(dbFile, dbOpener)
                    previous = openFeeds.put(feedId, fresh)
                }
                previous?.close()
                return fresh
            }

            // Build the new database into a staging file outside the short swap lock so
            // existing readers continue querying the previous feed without blocking.
            val stagingFile = File(storageDir, "${sanitizeFileName(feedId)}.staging.db")
            GtfsZipImporter.deleteDbAndSidecars(stagingFile)
            var swapped = false
            try {
                doImport(stagingFile)
                val previous: GtfsFeed?
                val fresh: GtfsFeed
                synchronized(lockFor(feedId)) {
                    GtfsZipImporter.deleteDbAndSidecars(dbFile)
                    if (!stagingFile.renameTo(dbFile)) {
                        stagingFile.copyTo(dbFile, overwrite = true)
                        stagingFile.delete()
                    }
                    swapped = true
                    fresh = GtfsFeed.openInternal(dbFile, dbOpener)
                    previous = openFeeds.put(feedId, fresh)
                }
                previous?.close()
                return fresh
            } finally {
                if (!swapped) {
                    GtfsZipImporter.deleteDbAndSidecars(stagingFile)
                }
            }
        }
    }

    private fun isUpToDate(dbFile: File, expectedFingerprint: String): Boolean {
        return try {
            dbOpener.open(dbFile, readOnly = true).use { db ->
                val meta = GtfsFeed.readMetadata(db) ?: return false
                val schemaVer = GtfsFeed.readSchemaVersion(db)
                schemaVer == GtfsSchema.SCHEMA_VERSION && meta.fingerprint == expectedFingerprint
            }
        } catch (_: Exception) {
            false
        }
    }

    private fun dbFileFor(feedId: String): File = File(storageDir, "${sanitizeFileName(feedId)}.db")

    private fun lockFor(feedId: String): Any = feedLocks.computeIfAbsent(feedId) { Any() }

    private fun importLockFor(feedId: String): Any = importLocks.computeIfAbsent(feedId) { Any() }

    private fun sanitizeFileName(raw: String): String {
        return raw.replace(Regex("[^a-zA-Z0-9._-]"), "_")
    }

    private fun computeSha256(stream: InputStream): String {
        val digest = MessageDigest.getInstance("SHA-256")
        val buffer = ByteArray(64 * 1024)
        while (true) {
            val read = stream.read(buffer)
            if (read <= 0) break
            digest.update(buffer, 0, read)
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    companion object {
        private const val DEFAULT_DIR_NAME = "gtfs_feeds"
        private const val STREAM_BUFFER_BYTES = 64 * 1024
    }
}
