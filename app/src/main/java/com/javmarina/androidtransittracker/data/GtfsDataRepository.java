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

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;

public final class GtfsDataRepository {

    public interface LoadProgressListener {
        void onDownloading();
        void onImportProgress(@NonNull ImportStage stage, int rowsProcessed);
    }

    public interface ActiveSystemsProvider {
        @NonNull
        List<TransitSystem> getActiveSystems();
    }

    private static final String TAG = "GtfsDataRepository";
    private static final long REMOTE_REFRESH_INTERVAL_SECONDS = TimeUnit.DAYS.toSeconds(1);
    private static final long NIGHTLY_MIN_AGE_SECONDS = TimeUnit.HOURS.toSeconds(20);
    private static final long FAILED_REFRESH_COOLDOWN_MS = TimeUnit.MINUTES.toMillis(10);
    private static final LocalTime NIGHTLY_REFRESH_TIME = LocalTime.of(3, 0);
    private static final long MIN_SCHEDULE_DELAY_MS = TimeUnit.MINUTES.toMillis(1);

    private static volatile GtfsRepository sRepository;
    private static final ConcurrentHashMap<String, Long> sLastFailedRefreshMs = new ConcurrentHashMap<>();
    private static final Set<String> sInFlightRefreshes = ConcurrentHashMap.newKeySet();

    private static final ScheduledExecutorService sBackgroundExecutor =
            Executors.newSingleThreadScheduledExecutor(runnable -> {
                final Thread thread = new Thread(runnable, "gtfs-bg-refresh");
                thread.setPriority(Thread.MIN_PRIORITY);
                thread.setDaemon(true);
                return thread;
            });

    private static final Object sSchedulerLock = new Object();
    @Nullable
    private static ScheduledFuture<?> sNightlyFuture;
    @Nullable
    private static volatile ActiveSystemsProvider sActiveSystemsProvider;
    @Nullable
    private static volatile Runnable sOnFeedUpdatedListener;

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

    /**
     * Schedules a daily nighttime background refresh (at 03:00 local time) for all active transit
     * systems. Safe to call repeatedly; updates the active systems provider and callback.
     */
    public static void ensureNightlyRefreshScheduled(
            @NonNull final Context context,
            @NonNull final ActiveSystemsProvider provider,
            @Nullable final Runnable onFeedUpdated
    ) {
        final Context appContext = context.getApplicationContext();
        sActiveSystemsProvider = provider;
        sOnFeedUpdatedListener = onFeedUpdated;
        synchronized (sSchedulerLock) {
            if (sNightlyFuture == null || sNightlyFuture.isCancelled() || sNightlyFuture.isDone()) {
                scheduleNextNightlyRunLocked(appContext);
            }
        }
    }

    private static void scheduleNextNightlyRunLocked(@NonNull final Context appContext) {
        final long delayMs = computeDelayUntilNextNightlyRefreshMs();
        sNightlyFuture = sBackgroundExecutor.schedule(
                () -> runNightlyRefresh(appContext),
                delayMs,
                TimeUnit.MILLISECONDS
        );
    }

    static long computeDelayUntilNextNightlyRefreshMs() {
        final ZoneId zone = ZoneId.systemDefault();
        final ZonedDateTime now = ZonedDateTime.now(zone);
        ZonedDateTime nextRun = now.toLocalDate().atTime(NIGHTLY_REFRESH_TIME).atZone(zone);
        if (!nextRun.isAfter(now)) {
            nextRun = nextRun.plusDays(1);
        }
        final long delayMs = Duration.between(now, nextRun).toMillis();
        return Math.max(MIN_SCHEDULE_DELAY_MS, delayMs);
    }

    private static void runNightlyRefresh(@NonNull final Context appContext) {
        try {
            final ActiveSystemsProvider provider = sActiveSystemsProvider;
            if (provider != null) {
                boolean anyUpdated = false;
                for (final TransitSystem system : provider.getActiveSystems()) {
                    if (refreshSystemInternal(appContext, system, NIGHTLY_MIN_AGE_SECONDS)) {
                        anyUpdated = true;
                    }
                }
                if (anyUpdated) {
                    notifyFeedUpdated();
                }
            }
        } catch (final RuntimeException e) {
            Log.e(TAG, "Unexpected error during nightly GTFS refresh", e);
        } finally {
            synchronized (sSchedulerLock) {
                scheduleNextNightlyRunLocked(appContext);
            }
        }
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
        final Context appContext = context.getApplicationContext();
        final GtfsRepository repository = getRepository(appContext);
        final String feedId = transitSystem.getId();
        final ImportProgressListener importListener = listener != null
                ? listener::onImportProgress
                : null;

        if (!TextUtils.isEmpty(transitSystem.getStaticUrl())) {
            final GtfsFeed existing = repository.openExisting(feedId);
            if (existing != null) {
                if (needsRemoteRefresh(existing, feedId, REMOTE_REFRESH_INTERVAL_SECONDS)) {
                    enqueueBackgroundRefresh(appContext, transitSystem);
                }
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
            }
        }

        if (!TextUtils.isEmpty(transitSystem.getAssetPath())) {
            try {
                return repository.openFromAsset(
                        appContext,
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

    private static void enqueueBackgroundRefresh(
            @NonNull final Context appContext,
            @NonNull final TransitSystem transitSystem
    ) {
        final String feedId = transitSystem.getId();
        if (!sInFlightRefreshes.add(feedId)) {
            return;
        }
        sBackgroundExecutor.execute(() -> {
            try {
                if (refreshSystemInternal(appContext, transitSystem, REMOTE_REFRESH_INTERVAL_SECONDS)) {
                    notifyFeedUpdated();
                }
            } finally {
                sInFlightRefreshes.remove(feedId);
            }
        });
    }

    private static boolean refreshSystemInternal(
            @NonNull final Context appContext,
            @NonNull final TransitSystem transitSystem,
            final long minAgeSeconds
    ) {
        final String staticUrl = transitSystem.getStaticUrl();
        if (TextUtils.isEmpty(staticUrl)) {
            return false;
        }
        final String feedId = transitSystem.getId();
        final GtfsRepository repository = getRepository(appContext);
        final GtfsFeed existing = repository.openExisting(feedId);
        if (existing != null && !needsRemoteRefresh(existing, feedId, minAgeSeconds)) {
            return false;
        }
        final String previousFingerprint = existing != null ? existing.getMetadata().getFingerprint() : null;
        try {
            final GtfsFeed updated = repository.importFromUrl(
                    feedId,
                    staticUrl,
                    new DefaultRealtimeFetcher(30_000, 60_000),
                    null
            );
            sLastFailedRefreshMs.remove(feedId);
            final boolean changed = previousFingerprint == null
                    || !previousFingerprint.equals(updated.getMetadata().getFingerprint());
            Log.i(TAG, "Background GTFS refresh completed for " + feedId + " (changed=" + changed + ")");
            return changed;
        } catch (final Exception e) {
            Log.w(TAG, "Background GTFS refresh failed for " + feedId, e);
            sLastFailedRefreshMs.put(feedId, SystemClock.elapsedRealtime());
            return false;
        }
    }

    private static void notifyFeedUpdated() {
        final Runnable listener = sOnFeedUpdatedListener;
        if (listener != null) {
            listener.run();
        }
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

    private static boolean needsRemoteRefresh(
            @NonNull final GtfsFeed feed,
            @NonNull final String feedId,
            final long refreshIntervalSeconds
    ) {
        final Long lastFailure = sLastFailedRefreshMs.get(feedId);
        if (lastFailure != null && (SystemClock.elapsedRealtime() - lastFailure) < FAILED_REFRESH_COOLDOWN_MS) {
            return false;
        }
        final FeedMetadata meta = feed.getMetadata();
        final long nowSeconds = Instant.now().getEpochSecond();
        if (nowSeconds - meta.getImportedAtEpochSeconds() >= refreshIntervalSeconds) {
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
