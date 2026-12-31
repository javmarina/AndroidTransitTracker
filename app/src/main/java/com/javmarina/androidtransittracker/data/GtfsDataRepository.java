package com.javmarina.androidtransittracker.data;

import android.content.Context;
import android.os.SystemClock;
import android.text.TextUtils;
import android.util.Log;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.javmarina.androidtransittracker.model.TransitSystem;
import com.javmarina.gtfs.DefaultRealtimeFetcher;
import com.javmarina.gtfs.GtfsFeed;
import com.javmarina.gtfs.GtfsRepository;
import com.javmarina.gtfs.model.FeedMetadata;
import com.javmarina.gtfs.model.ImportProgressListener;
import com.javmarina.gtfs.model.ImportStage;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;

public final class GtfsDataRepository {

    public interface LoadProgressListener {
        void onDownloading();
        void onImportProgress(@NonNull ImportStage stage, int rowsProcessed);
    }

    private static final String TAG = "GtfsDataRepository";
    private static final long REMOTE_REFRESH_INTERVAL_SECONDS = TimeUnit.DAYS.toSeconds(7);
    private static final long FAILED_REFRESH_COOLDOWN_MS = TimeUnit.MINUTES.toMillis(10);

    private static volatile GtfsRepository sRepository;
    private static final ConcurrentHashMap<String, Long> sLastFailedRefreshMs = new ConcurrentHashMap<>();

    private GtfsDataRepository() {
    }

    private static GtfsRepository getRepository(@NonNull final Context context) {
        if (sRepository == null) {
            synchronized (GtfsDataRepository.class) {
                if (sRepository == null) {
                    sRepository = new GtfsRepository(context.getApplicationContext());
                }
            }
        }
        return sRepository;
    }

    @Nullable
    public static GtfsFeed getGtfsFeed(
            @NonNull final Context context,
            @NonNull final TransitSystem transitSystem
    ) {
        return getGtfsFeed(context, transitSystem, null);
    }

    @Nullable
    public static GtfsFeed getGtfsFeed(
            @NonNull final Context context,
            @NonNull final TransitSystem transitSystem,
            @Nullable final LoadProgressListener listener
    ) {
        final GtfsRepository repository = getRepository(context);
        final String feedId = transitSystem.getId();
        final ImportProgressListener importListener = listener != null
                ? listener::onImportProgress
                : null;

        if (!TextUtils.isEmpty(transitSystem.getStaticUrl())) {
            final GtfsFeed existing = repository.openExisting(feedId);
            if (existing != null && !needsRemoteRefresh(existing, feedId)) {
                return existing;
            }
            if (listener != null) {
                listener.onDownloading();
            }
            try {
                final GtfsFeed updated = repository.importFromUrl(
                        feedId,
                        transitSystem.getStaticUrl(),
                        new DefaultRealtimeFetcher(30_000, 60_000),
                        importListener
                );
                sLastFailedRefreshMs.remove(feedId);
                return updated;
            } catch (final Exception e) {
                Log.w(TAG, "Failed to download/import GTFS feed for " + feedId, e);
                if (existing != null) {
                    sLastFailedRefreshMs.put(feedId, SystemClock.elapsedRealtime());
                    return existing;
                }
            }
        }

        if (!TextUtils.isEmpty(transitSystem.getAssetPath())) {
            try {
                return repository.openFromAsset(
                        context.getApplicationContext(),
                        feedId,
                        transitSystem.getAssetPath(),
                        importListener
                );
            } catch (final Exception e) {
                Log.e(TAG, "Failed to open bundled GTFS feed for " + feedId, e);
            }
        }

        return null;
    }

    public static void pruneUnusedFeeds(
            @NonNull final Context context,
            @NonNull final Set<String> activeSystemIds
    ) {
        final GtfsRepository repository = getRepository(context);
        final int removed = repository.deleteUnusedFeeds(activeSystemIds);
        sLastFailedRefreshMs.keySet().removeIf(id -> !activeSystemIds.contains(id));
        if (removed > 0) {
            Log.i(TAG, "Removed " + removed + " unused GTFS feed database(s)");
        }
    }

    private static boolean needsRemoteRefresh(@NonNull final GtfsFeed feed, @NonNull final String feedId) {
        final Long lastFailure = sLastFailedRefreshMs.get(feedId);
        if (lastFailure != null && (SystemClock.elapsedRealtime() - lastFailure) < FAILED_REFRESH_COOLDOWN_MS) {
            return false;
        }
        final FeedMetadata meta = feed.getMetadata();
        final long nowSeconds = Instant.now().getEpochSecond();
        if (nowSeconds - meta.getImportedAtEpochSeconds() >= REMOTE_REFRESH_INTERVAL_SECONDS) {
            return true;
        }
        final Integer maxServiceDate = meta.getMaxServiceDate();
        if (maxServiceDate != null) {
            final ZoneId zone = safeZoneId(meta.getTimezone());
            final LocalDate today = LocalDate.now(zone);
            final int todayInt = today.getYear() * 10000 + today.getMonthValue() * 100 + today.getDayOfMonth();
            return todayInt > maxServiceDate;
        }
        return false;
    }

    @NonNull
    private static ZoneId safeZoneId(@NonNull final String timezone) {
        try {
            return ZoneId.of(timezone);
        } catch (final RuntimeException e) {
            return ZoneId.systemDefault();
        }
    }
}
