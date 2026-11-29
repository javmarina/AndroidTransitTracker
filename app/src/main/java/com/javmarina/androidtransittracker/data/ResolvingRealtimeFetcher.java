package com.javmarina.androidtransittracker.data;

import androidx.annotation.NonNull;

import com.javmarina.gtfs.DefaultRealtimeFetcher;
import com.javmarina.gtfs.RealtimeFetcher;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.ConcurrentHashMap;

/**
 * {@link RealtimeFetcher} that supports both direct GTFS-RT protobuf URLs and Opendatasoft
 * Explore API v2.1 dataset record URLs (e.g. FGC's {@code /records?limit=1} endpoint).
 *
 * <p>For Opendatasoft URLs, it resolves and caches {@code results[0].file.url} in memory so
 * subsequent refreshes perform a single HTTP request, automatically re-resolving the file URL
 * if the remote attachment ID ever changes.
 */
public final class ResolvingRealtimeFetcher implements RealtimeFetcher {

    private final RealtimeFetcher mDelegate;
    private final ConcurrentHashMap<String, String> mResolvedUrlCache = new ConcurrentHashMap<>();

    public ResolvingRealtimeFetcher() {
        this(new DefaultRealtimeFetcher());
    }

    public ResolvingRealtimeFetcher(@NonNull final RealtimeFetcher delegate) {
        mDelegate = delegate;
    }

    @NonNull
    @Override
    public byte[] fetch(@NonNull final String url) throws IOException {
        if (!isOpendatasoftRecordsUrl(url)) {
            return mDelegate.fetch(url);
        }

        final String cached = mResolvedUrlCache.get(url);
        if (cached != null) {
            try {
                return mDelegate.fetch(cached);
            } catch (final IOException firstFailure) {
                // Attachment ID may have rotated; re-resolve once before failing
                mResolvedUrlCache.remove(url, cached);
                final String refreshed = resolveOpendatasoftFileUrl(url);
                if (refreshed.equals(cached)) {
                    throw firstFailure;
                }
                mResolvedUrlCache.put(url, refreshed);
                return mDelegate.fetch(refreshed);
            }
        }

        final String resolved = resolveOpendatasoftFileUrl(url);
        mResolvedUrlCache.put(url, resolved);
        return mDelegate.fetch(resolved);
    }

    private static boolean isOpendatasoftRecordsUrl(@NonNull final String url) {
        return url.contains("/api/explore/v2.1/catalog/datasets/") && url.contains("/records");
    }

    @NonNull
    private String resolveOpendatasoftFileUrl(@NonNull final String recordsUrl) throws IOException {
        final byte[] jsonBytes = mDelegate.fetch(recordsUrl);
        final String json = new String(jsonBytes, StandardCharsets.UTF_8);
        try {
            final JSONObject root = new JSONObject(json);
            final JSONArray results = root.optJSONArray("results");
            if (results != null && results.length() > 0) {
                final JSONObject first = results.optJSONObject(0);
                final JSONObject file = first != null ? first.optJSONObject("file") : null;
                final String fileUrl = file != null ? file.optString("url", "") : "";
                if (!fileUrl.isEmpty()) {
                    return fileUrl;
                }
            }
        } catch (final JSONException e) {
            throw new IOException("Invalid Opendatasoft JSON response from " + recordsUrl, e);
        }
        throw new IOException("No GTFS-RT file URL found in " + recordsUrl);
    }
}
