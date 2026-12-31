package com.javmarina.androidtransittracker;

import android.app.Application;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.NetworkRequest;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.text.TextUtils;
import android.util.Log;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.util.Consumer;
import androidx.lifecycle.AndroidViewModel;
import androidx.lifecycle.LiveData;
import androidx.lifecycle.MutableLiveData;

import com.javmarina.androidtransittracker.data.FilterStore;
import com.javmarina.androidtransittracker.data.GtfsDataRepository;
import com.javmarina.androidtransittracker.data.ResolvingRealtimeFetcher;
import com.javmarina.androidtransittracker.data.SelectedSystemsStore;
import com.javmarina.androidtransittracker.data.TransitSystemRepository;
import com.javmarina.androidtransittracker.model.ArrivalInfo;
import com.javmarina.androidtransittracker.model.Filter;
import com.javmarina.androidtransittracker.model.TransitSystem;
import com.javmarina.gtfs.GtfsFeed;
import com.javmarina.gtfs.RealtimeSnapshot;
import com.javmarina.gtfs.model.Arrival;
import com.javmarina.gtfs.model.ArrivalQuery;
import com.javmarina.gtfs.model.DirectionOption;
import com.javmarina.gtfs.model.FeedMetadata;
import com.javmarina.gtfs.model.ImportStage;
import com.javmarina.gtfs.model.Route;
import com.javmarina.gtfs.model.Stop;

import java.io.IOException;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.stream.Collectors;

public class TransitViewModel extends AndroidViewModel {

    private static final String TAG = "TransitViewModel";
    private static final long REALTIME_IMMINENT_REFRESH_MS = 30_000L;
    private static final long REALTIME_MODERATE_REFRESH_MS = 60_000L;
    private static final long IDLE_REFRESH_MS = 5L * 60_000L;
    private static final long STATIC_MIN_REFRESH_MS = 60_000L;
    private static final long STATIC_MAX_REFRESH_MS = 10L * 60_000L;
    private static final long ERROR_BACKOFF_BASE_MS = 30_000L;
    private static final long ERROR_BACKOFF_MAX_MS = 5L * 60_000L;
    private static final long IMMINENT_ARRIVAL_WINDOW_SECONDS = 15L * 60L;
    private static final long MODERATE_ARRIVAL_WINDOW_SECONDS = 60L * 60L;
    private static final int MAX_ARRIVALS_PER_FILTER = 3;

    public interface StatusCallback {
        void onStatus(@NonNull String title, @Nullable String detail);
    }

    public static final class UiState {
        private final List<ArrivalInfo> arrivals;
        private final boolean loading;
        private final boolean hasFilters;
        @Nullable
        private final String loadingTitle;
        @Nullable
        private final String loadingDetail;
        private final long lastUpdatedEpochSeconds;
        private final boolean offline;
        private final boolean hasError;
        private final boolean hasExpiredFeed;

        public UiState(
                @NonNull final List<ArrivalInfo> arrivals,
                final boolean loading,
                final boolean hasFilters,
                @Nullable final String loadingTitle,
                @Nullable final String loadingDetail,
                final long lastUpdatedEpochSeconds,
                final boolean offline,
                final boolean hasError,
                final boolean hasExpiredFeed
        ) {
            this.arrivals = Collections.unmodifiableList(new ArrayList<>(arrivals));
            this.loading = loading;
            this.hasFilters = hasFilters;
            this.loadingTitle = loadingTitle;
            this.loadingDetail = loadingDetail;
            this.lastUpdatedEpochSeconds = lastUpdatedEpochSeconds;
            this.offline = offline;
            this.hasError = hasError;
            this.hasExpiredFeed = hasExpiredFeed;
        }

        @NonNull
        public List<ArrivalInfo> getArrivals() {
            return arrivals;
        }

        public boolean isLoading() {
            return loading;
        }

        public boolean hasFilters() {
            return hasFilters;
        }

        @Nullable
        public String getLoadingTitle() {
            return loadingTitle;
        }

        @Nullable
        public String getLoadingDetail() {
            return loadingDetail;
        }

        public long getLastUpdatedEpochSeconds() {
            return lastUpdatedEpochSeconds;
        }

        public boolean isOffline() {
            return offline;
        }

        public boolean hasError() {
            return hasError;
        }

        public boolean hasExpiredFeed() {
            return hasExpiredFeed;
        }
    }

    public static final class PickerDirection {
        @NonNull
        private final String destinationStopId;
        @NonNull
        private final String displayLabel;

        public PickerDirection(
                @NonNull final String destinationStopId,
                @NonNull final String displayLabel
        ) {
            this.destinationStopId = destinationStopId;
            this.displayLabel = displayLabel;
        }

        @NonNull
        public String getDestinationStopId() {
            return destinationStopId;
        }

        @NonNull
        public String getDisplayLabel() {
            return displayLabel;
        }
    }

    private final FilterStore mFilterStore;
    private final SelectedSystemsStore mSelectedSystemsStore;
    private final List<Filter> mFilters;
    private final MutableLiveData<List<Filter>> mFiltersLiveData;
    private final MutableLiveData<List<TransitSystem>> mSelectedSystemsLiveData;
    private final MutableLiveData<UiState> mUiState;
    private final MutableLiveData<String> mErrorMessage = new MutableLiveData<>();

    private final Handler mMainHandler = new Handler(Looper.getMainLooper());
    private final ResolvingRealtimeFetcher mRealtimeFetcher = new ResolvingRealtimeFetcher();
    private final ScheduledExecutorService mNetworkExecutor =
            Executors.newSingleThreadScheduledExecutor();
    private final ExecutorService mPickerExecutor = Executors.newSingleThreadExecutor();
    @Nullable
    private ScheduledFuture<?> mNetworkFuture;
    private long mScheduleGeneration = 0L;
    private final AtomicBoolean mIsActive = new AtomicBoolean(false);
    private volatile long mLastRefreshElapsedMs = 0L;
    private volatile long mNextRefreshIntervalMs = REALTIME_MODERATE_REFRESH_MS;
    private volatile long mLastUpdatedEpochSeconds = 0L;
    private volatile boolean mLastRefreshHadError = false;
    private volatile boolean mHasExpiredFeed = false;
    private volatile boolean mIsOffline = false;
    private int mConsecutiveErrors = 0;

    @Nullable
    private final ConnectivityManager mConnectivityManager;
    private boolean mNetworkCallbackRegistered = false;
    private boolean mWasNetworkLost = false;

    private final ConnectivityManager.NetworkCallback mNetworkCallback =
            new ConnectivityManager.NetworkCallback() {
                @Override
                public void onAvailable(@NonNull final Network network) {
                    mIsOffline = false;
                    publishStatusFlagsUpdate();
                    if (mIsActive.get() && (mWasNetworkLost || mLastRefreshHadError)) {
                        mWasNetworkLost = false;
                        triggerImmediateRefresh();
                    }
                }

                @Override
                public void onLost(@NonNull final Network network) {
                    mWasNetworkLost = true;
                    mIsOffline = !isNetworkConnected();
                    publishStatusFlagsUpdate();
                }
            };

    public TransitViewModel(@NonNull final Application application) {
        super(application);
        mFilterStore = new FilterStore(application);
        mSelectedSystemsStore = new SelectedSystemsStore(application);
        mFilters = new ArrayList<>(mFilterStore.loadFilters());
        mFiltersLiveData = new MutableLiveData<>(Collections.unmodifiableList(new ArrayList<>(mFilters)));
        mSelectedSystemsLiveData = new MutableLiveData<>(resolveSystems(application, mSelectedSystemsStore.loadSelectedSystemIds()));
        mConnectivityManager = application.getSystemService(ConnectivityManager.class);
        mIsOffline = !isNetworkConnected();
        final boolean hasFilters = !mFilters.isEmpty();
        mUiState = new MutableLiveData<>(
                new UiState(
                        Collections.emptyList(),
                        hasFilters,
                        hasFilters,
                        hasFilters ? application.getString(R.string.loading_arrivals) : null,
                        null,
                        0L,
                        mIsOffline,
                        false,
                        false
                )
        );
        scheduleUnusedFeedsCleanup();
        GtfsDataRepository.ensureNightlyRefreshScheduled(
                application,
                this::collectActiveTransitSystems,
                this::triggerImmediateRefresh
        );
    }

    @NonNull
    public LiveData<UiState> getUiState() {
        return mUiState;
    }

    @NonNull
    public LiveData<List<Filter>> getFilters() {
        return mFiltersLiveData;
    }

    @NonNull
    public LiveData<List<TransitSystem>> getSelectedSystems() {
        return mSelectedSystemsLiveData;
    }

    @NonNull
    public List<TransitSystem> getAllTransitSystems() {
        return TransitSystemRepository.getSystems(getApplication());
    }

    public void setSelectedSystemIds(@NonNull final List<String> systemIds) {
        mSelectedSystemsStore.saveSelectedSystemIds(systemIds);
        mSelectedSystemsLiveData.setValue(resolveSystems(getApplication(), systemIds));
        scheduleUnusedFeedsCleanup();
    }

    public void reloadSelectedSystems() {
        mSelectedSystemsLiveData.setValue(
                resolveSystems(getApplication(), mSelectedSystemsStore.loadSelectedSystemIds())
        );
        scheduleUnusedFeedsCleanup();
    }

    private void scheduleUnusedFeedsCleanup() {
        if (mPickerExecutor.isShutdown()) {
            return;
        }
        final Set<String> activeIds = collectActiveSystemIds();
        final Application app = getApplication();
        mPickerExecutor.execute(() -> GtfsDataRepository.pruneUnusedFeeds(app, activeIds));
    }

    @NonNull
    private Set<String> collectActiveSystemIds() {
        final Set<String> activeIds = new HashSet<>(mSelectedSystemsStore.loadSelectedSystemIds());
        synchronized (mFilters) {
            for (final Filter filter : mFilters) {
                activeIds.add(filter.getSystem());
            }
        }
        return activeIds;
    }

    @NonNull
    private List<TransitSystem> collectActiveTransitSystems() {
        final Application app = getApplication();
        final Set<String> activeIds = collectActiveSystemIds();
        final List<TransitSystem> systems = new ArrayList<>(activeIds.size());
        for (final String id : activeIds) {
            final TransitSystem system = TransitSystemRepository.findById(app, id);
            if (system != null) {
                systems.add(system);
            }
        }
        return systems;
    }

    @NonNull
    private static List<TransitSystem> resolveSystems(
            @NonNull final Application application,
            @NonNull final List<String> systemIds
    ) {
        final List<TransitSystem> resolved = new ArrayList<>(systemIds.size());
        for (final String id : systemIds) {
            final TransitSystem system = TransitSystemRepository.findById(application, id);
            if (system != null && !resolved.contains(system)) {
                resolved.add(system);
            }
        }
        return Collections.unmodifiableList(resolved);
    }

    @NonNull
    public LiveData<String> getErrorMessage() {
        return mErrorMessage;
    }

    public void clearErrorMessage() {
        mErrorMessage.setValue(null);
    }

    /**
     * Adds [filter] if not already tracked. Returns true if added, false if it was a duplicate.
     */
    public boolean addFilter(@NonNull final Filter filter) {
        final List<Filter> snapshot;
        synchronized (mFilters) {
            if (mFilters.contains(filter)) {
                return false;
            }
            mFilters.add(filter);
            snapshot = new ArrayList<>(mFilters);
        }
        persistAndNotifyFilters(snapshot);
        triggerImmediateRefresh();
        return true;
    }

    /**
     * Removes [filter] and returns its previous index (or -1 if not found).
     */
    public int removeFilter(@NonNull final Filter filter) {
        final int removedIndex;
        final List<Filter> snapshot;
        synchronized (mFilters) {
            removedIndex = mFilters.indexOf(filter);
            if (removedIndex < 0) {
                return -1;
            }
            mFilters.remove(removedIndex);
            snapshot = new ArrayList<>(mFilters);
        }
        persistAndNotifyFilters(snapshot);
        if (snapshot.isEmpty()) {
            mLastRefreshElapsedMs = 0L;
            mLastUpdatedEpochSeconds = 0L;
            mLastRefreshHadError = false;
            mHasExpiredFeed = false;
            mUiState.setValue(new UiState(
                    Collections.emptyList(),
                    false,
                    false,
                    null,
                    null,
                    0L,
                    mIsOffline,
                    false,
                    false
            ));
        } else {
            triggerImmediateRefresh();
        }
        return removedIndex;
    }

    public void restoreFilter(final int index, @NonNull final Filter filter) {
        final List<Filter> snapshot;
        synchronized (mFilters) {
            if (mFilters.contains(filter)) {
                return;
            }
            final int safeIndex = Math.max(0, Math.min(index, mFilters.size()));
            mFilters.add(safeIndex, filter);
            snapshot = new ArrayList<>(mFilters);
        }
        persistAndNotifyFilters(snapshot);
        triggerImmediateRefresh();
    }

    private void persistAndNotifyFilters(@NonNull final List<Filter> snapshot) {
        mFilterStore.saveFilters(snapshot);
        mFiltersLiveData.postValue(Collections.unmodifiableList(snapshot));
    }

    // --- Async picker queries ---

    public void loadRoutesForSystem(
            @NonNull final TransitSystem system,
            @Nullable final StatusCallback statusCallback,
            @NonNull final Consumer<List<Route>> callback
    ) {
        if (mPickerExecutor.isShutdown()) {
            return;
        }
        final Application app = getApplication();
        mPickerExecutor.execute(() -> {
            if (statusCallback != null) {
                final String openingTitle = app.getString(R.string.loading_opening_feed, system.getName());
                mMainHandler.post(() -> statusCallback.onStatus(openingTitle, null));
            }
            final GtfsDataRepository.LoadProgressListener progressListener = statusCallback != null
                    ? new GtfsDataRepository.LoadProgressListener() {
                        @Override
                        public void onDownloading() {
                            final String title = app.getString(R.string.loading_downloading_feed, system.getName());
                            mMainHandler.post(() -> statusCallback.onStatus(title, null));
                        }

                        @Override
                        public void onImportProgress(@NonNull final ImportStage stage, final int rowsProcessed) {
                            final String title = app.getString(R.string.loading_importing_feed, system.getName());
                            final String detail = formatImportStage(app, stage, rowsProcessed);
                            mMainHandler.post(() -> statusCallback.onStatus(title, detail));
                        }
                    }
                    : null;

            final GtfsFeed feed = GtfsDataRepository.getGtfsFeed(app, system, progressListener);
            final List<Route> routes = feed != null ? feed.getAllRoutes() : Collections.emptyList();
            mMainHandler.post(() -> callback.accept(routes));
        });
    }

    public void loadStopsForRoute(
            @NonNull final TransitSystem system,
            @NonNull final String routeId,
            @NonNull final Consumer<List<Stop>> callback
    ) {
        if (mPickerExecutor.isShutdown()) {
            return;
        }
        mPickerExecutor.execute(() -> {
            final GtfsFeed feed = GtfsDataRepository.getGtfsFeed(getApplication(), system);
            final List<Stop> stops = feed != null ? feed.getStopsForRoute(routeId) : Collections.emptyList();
            mMainHandler.post(() -> callback.accept(stops));
        });
    }

    public void loadDirectionsForStopAndRoute(
            @NonNull final TransitSystem system,
            @NonNull final String stopId,
            @NonNull final String routeId,
            @NonNull final Consumer<List<PickerDirection>> callback
    ) {
        if (mPickerExecutor.isShutdown()) {
            return;
        }
        mPickerExecutor.execute(() -> {
            final GtfsFeed feed = GtfsDataRepository.getGtfsFeed(getApplication(), system);
            final List<PickerDirection> directions = feed != null
                    ? resolveDistinctDirections(feed, stopId, routeId)
                    : Collections.emptyList();
            mMainHandler.post(() -> callback.accept(directions));
        });
    }

    @NonNull
    private static List<PickerDirection> resolveDistinctDirections(
            @NonNull final GtfsFeed feed,
            @NonNull final String stopId,
            @NonNull final String routeId
    ) {
        final List<DirectionOption> raw = feed.getDirections(stopId, routeId);
        final Map<String, PickerDirection> byDestId = new LinkedHashMap<>();
        for (final DirectionOption option : raw) {
            final Stop dest = option.getDestinationStop();
            final String parentId = dest.getParentStation();
            final Stop canonicalDest = (parentId != null && !parentId.isEmpty())
                    ? feed.getStop(parentId)
                    : null;
            final Stop resolvedDest = canonicalDest != null ? canonicalDest : dest;
            final String destKey = resolvedDest.getStopId();
            if (!byDestId.containsKey(destKey)) {
                final String label = !option.getHeadsign().isEmpty()
                        ? option.getHeadsign()
                        : resolvedDest.getName();
                byDestId.put(destKey, new PickerDirection(destKey, label));
            }
        }
        if (byDestId.size() > 1) {
            byDestId.remove(stopId);
        }
        return new ArrayList<>(byDestId.values());
    }

    // --- Lifecycle & refresh ---

    public void startUpdates() {
        if (!mIsActive.compareAndSet(false, true)) {
            return;
        }
        mIsOffline = !isNetworkConnected();
        registerNetworkCallback();

        final long nowElapsed = SystemClock.elapsedRealtime();
        final long currentIntervalMs = mNextRefreshIntervalMs;
        final long elapsedSinceLast = mLastRefreshElapsedMs == 0L
                ? currentIntervalMs
                : nowElapsed - mLastRefreshElapsedMs;
        final long initialDelayMs = (mLastRefreshHadError || elapsedSinceLast >= currentIntervalMs)
                ? 0L
                : currentIntervalMs - elapsedSinceLast;

        scheduleRefreshIn(initialDelayMs);
    }

    public void stopUpdates() {
        if (!mIsActive.compareAndSet(true, false)) {
            return;
        }
        unregisterNetworkCallback();
        cancelPolling();
    }

    public void pruneExpiredArrivals() {
        final UiState current = mUiState.getValue();
        if (current == null || current.getArrivals().isEmpty()) {
            return;
        }
        final long nowSeconds = Instant.now().getEpochSecond();
        final List<ArrivalInfo> currentList = current.getArrivals();
        final List<ArrivalInfo> filtered = new ArrayList<>(currentList.size());
        boolean changed = false;
        boolean droppedCard = false;
        for (final ArrivalInfo info : currentList) {
            final ArrivalInfo pruned = info.pruneExpired(nowSeconds);
            if (pruned != info) {
                changed = true;
            }
            if (pruned != null) {
                filtered.add(pruned);
            } else {
                droppedCard = true;
            }
        }
        if (changed) {
            filtered.sort(Comparator.comparingLong(ArrivalInfo::getArrivalTime));
            mUiState.setValue(new UiState(
                    filtered,
                    current.isLoading(),
                    current.hasFilters(),
                    current.getLoadingTitle(),
                    current.getLoadingDetail(),
                    mLastUpdatedEpochSeconds,
                    mIsOffline,
                    mLastRefreshHadError,
                    mHasExpiredFeed
            ));
            if (droppedCard) {
                triggerImmediateRefresh();
            }
        }
    }

    private boolean isNetworkConnected() {
        if (mConnectivityManager == null) {
            return true;
        }
        try {
            final Network active = mConnectivityManager.getActiveNetwork();
            if (active == null) {
                return false;
            }
            final NetworkCapabilities caps = mConnectivityManager.getNetworkCapabilities(active);
            return caps != null && caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET);
        } catch (final RuntimeException e) {
            return true;
        }
    }

    private void publishStatusFlagsUpdate() {
        final UiState current = mUiState.getValue();
        if (current == null) {
            return;
        }
        mUiState.postValue(new UiState(
                current.getArrivals(),
                current.isLoading(),
                current.hasFilters(),
                current.getLoadingTitle(),
                current.getLoadingDetail(),
                mLastUpdatedEpochSeconds,
                mIsOffline,
                mLastRefreshHadError,
                mHasExpiredFeed
        ));
    }

    private synchronized void scheduleRefreshIn(final long delayMs) {
        cancelPolling();
        if (mNetworkExecutor.isShutdown() || !mIsActive.get() || delayMs < 0L) {
            return;
        }
        final long generation = ++mScheduleGeneration;
        mNetworkFuture = mNetworkExecutor.schedule(
                () -> runScheduledRefresh(generation),
                delayMs,
                TimeUnit.MILLISECONDS
        );
    }

    private synchronized void scheduleNextIfCurrent(final long generation, final long nextDelayMs) {
        if (generation != mScheduleGeneration || mNetworkExecutor.isShutdown() || !mIsActive.get()) {
            return;
        }
        if (nextDelayMs < 0L) {
            mNetworkFuture = null;
            return;
        }
        mNextRefreshIntervalMs = nextDelayMs;
        mNetworkFuture = mNetworkExecutor.schedule(
                () -> runScheduledRefresh(generation),
                nextDelayMs,
                TimeUnit.MILLISECONDS
        );
    }

    private synchronized void cancelPolling() {
        ++mScheduleGeneration;
        if (mNetworkFuture != null) {
            mNetworkFuture.cancel(false);
            mNetworkFuture = null;
        }
    }

    private void triggerImmediateRefresh() {
        if (mIsActive.get()) {
            scheduleRefreshIn(0L);
        }
    }

    private void runScheduledRefresh(final long generation) {
        final long nextDelayMs = safeRefreshArrivals();
        scheduleNextIfCurrent(generation, nextDelayMs);
    }

    private void registerNetworkCallback() {
        if (mConnectivityManager != null && !mNetworkCallbackRegistered) {
            try {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                    mConnectivityManager.registerDefaultNetworkCallback(mNetworkCallback);
                } else {
                    final NetworkRequest request = new NetworkRequest.Builder()
                            .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                            .build();
                    mConnectivityManager.registerNetworkCallback(request, mNetworkCallback);
                }
                mNetworkCallbackRegistered = true;
            } catch (final RuntimeException ignored) {
                // Ignore if system exceeds network callback limit
            }
        }
    }

    private void unregisterNetworkCallback() {
        if (mConnectivityManager != null && mNetworkCallbackRegistered) {
            try {
                mConnectivityManager.unregisterNetworkCallback(mNetworkCallback);
            } catch (final IllegalArgumentException ignored) {
                // Callback was already unregistered
            }
            mNetworkCallbackRegistered = false;
        }
    }

    private void postLoadingStatus(
            @NonNull final List<ArrivalInfo> existing,
            @NonNull final String title,
            @Nullable final String detail
    ) {
        mUiState.postValue(new UiState(
                existing,
                true,
                true,
                title,
                detail,
                mLastUpdatedEpochSeconds,
                mIsOffline,
                mLastRefreshHadError,
                mHasExpiredFeed
        ));
    }

    private long safeRefreshArrivals() {
        try {
            return refreshArrivals();
        } catch (final RuntimeException e) {
            Log.e(TAG, "Unexpected error refreshing arrivals", e);
            mLastRefreshElapsedMs = SystemClock.elapsedRealtime();
            mLastRefreshHadError = true;
            mIsOffline = !isNetworkConnected();
            final UiState prev = mUiState.getValue();
            final List<ArrivalInfo> existing = prev != null ? prev.getArrivals() : Collections.emptyList();
            final boolean hasFilters;
            synchronized (mFilters) {
                hasFilters = !mFilters.isEmpty();
            }
            mUiState.postValue(new UiState(
                    existing,
                    false,
                    hasFilters,
                    null,
                    null,
                    mLastUpdatedEpochSeconds,
                    mIsOffline,
                    true,
                    mHasExpiredFeed
            ));
            return computeNextRefreshDelayMs(
                    hasFilters,
                    true,
                    true,
                    existing,
                    Instant.now().getEpochSecond()
            );
        }
    }

    private long refreshArrivals() {
        final List<Filter> activeFilters;
        synchronized (mFilters) {
            activeFilters = new ArrayList<>(mFilters);
        }

        mIsOffline = !isNetworkConnected();

        if (activeFilters.isEmpty()) {
            mLastRefreshElapsedMs = SystemClock.elapsedRealtime();
            mLastUpdatedEpochSeconds = 0L;
            mLastRefreshHadError = false;
            mHasExpiredFeed = false;
            mConsecutiveErrors = 0;
            mUiState.postValue(new UiState(
                    Collections.emptyList(),
                    false,
                    false,
                    null,
                    null,
                    0L,
                    mIsOffline,
                    false,
                    false
            ));
            return -1L;
        }

        final Application app = getApplication();
        final UiState previous = mUiState.getValue();
        final List<ArrivalInfo> existing = previous != null
                ? previous.getArrivals()
                : Collections.emptyList();
        postLoadingStatus(existing, app.getString(R.string.loading_arrivals), null);

        final Map<String, List<Arrival>> arrivalsByKey = new LinkedHashMap<>();
        final long nowSeconds = Instant.now().getEpochSecond();
        boolean hadError = false;
        boolean hasExpiredFeed = false;
        boolean hasRealtimeSystem = false;
        boolean metadataEnriched = false;
        final List<Filter> updatedFilters = new ArrayList<>(activeFilters);

        final Set<TransitSystem> systems = activeFilters.stream()
                .map(Filter::getSystem)
                .collect(Collectors.toSet())
                .stream()
                .map(id -> TransitSystemRepository.findById(app, id))
                .filter(Objects::nonNull)
                .collect(Collectors.toSet());

        for (final TransitSystem transitSystem : systems) {
            postLoadingStatus(
                    existing,
                    app.getString(R.string.loading_opening_feed, transitSystem.getName()),
                    null
            );

            final GtfsFeed gtfsFeed = GtfsDataRepository.getGtfsFeed(
                    app,
                    transitSystem,
                    new GtfsDataRepository.LoadProgressListener() {
                        @Override
                        public void onDownloading() {
                            postLoadingStatus(
                                    existing,
                                    app.getString(R.string.loading_downloading_feed, transitSystem.getName()),
                                    null
                            );
                        }

                        @Override
                        public void onImportProgress(@NonNull final ImportStage stage, final int rowsProcessed) {
                            postLoadingStatus(
                                    existing,
                                    app.getString(R.string.loading_importing_feed, transitSystem.getName()),
                                    formatImportStage(app, stage, rowsProcessed)
                            );
                        }
                    }
            );
            if (gtfsFeed == null) {
                hadError = true;
                mErrorMessage.postValue(app.getString(R.string.error_loading, transitSystem.getName()));
                continue;
            }
            if (isFeedExpired(gtfsFeed)) {
                hasExpiredFeed = true;
            }

            RealtimeSnapshot realtimeSnapshot = null;
            if (!TextUtils.isEmpty(transitSystem.getRealtimeUrl())) {
                hasRealtimeSystem = true;
                postLoadingStatus(
                        existing,
                        app.getString(R.string.loading_fetching_realtime, transitSystem.getName()),
                        null
                );
                try {
                    realtimeSnapshot = gtfsFeed.fetchRealtimeOrThrow(
                            transitSystem.getRealtimeUrl(),
                            mRealtimeFetcher
                    );
                } catch (final IOException e) {
                    hadError = true;
                    mErrorMessage.postValue(app.getString(R.string.error_loading, transitSystem.getName()));
                }
            }

            postLoadingStatus(existing, app.getString(R.string.loading_computing_arrivals), null);
            for (int i = 0; i < updatedFilters.size(); i++) {
                final Filter filter = updatedFilters.get(i);
                if (!filter.getSystem().equals(transitSystem.getId())) {
                    continue;
                }

                final Stop resolvedStop = resolveStop(gtfsFeed, filter.getStation());
                final Route resolvedRoute = resolveRoute(gtfsFeed, filter.getRoute());
                final Stop resolvedDest = resolveStop(gtfsFeed, filter.getDirection());
                if (resolvedStop == null || resolvedRoute == null || resolvedDest == null) {
                    continue;
                }

                if (filter.getRouteColor() == null) {
                    updatedFilters.set(i, filter.withDisplayMetadata(
                            resolvedStop.getName(),
                            resolvedRoute.getDisplayName(),
                            resolvedDest.getName(),
                            resolvedRoute.getColor(),
                            resolvedRoute.getTextColor()
                    ));
                    metadataEnriched = true;
                }

                final ArrivalQuery query = ArrivalQuery.builder(resolvedStop.getStopId())
                        .routeId(resolvedRoute.getRouteId())
                        .destinationStopId(resolvedDest.getStopId())
                        .limit(MAX_ARRIVALS_PER_FILTER)
                        .build();

                final List<Arrival> upcoming = gtfsFeed.getUpcomingArrivals(
                        query,
                        nowSeconds,
                        realtimeSnapshot
                );
                for (final Arrival arrival : upcoming) {
                    final String destKey = arrival.getDestination() != null
                            ? arrival.getDestination().getStopId()
                            : arrival.getDestinationDisplayName();
                    final String key = arrival.getRoute().getRouteId() + '_'
                            + arrival.getStop().getStopId() + '_'
                            + destKey;
                    arrivalsByKey.computeIfAbsent(key, k -> new ArrayList<>()).add(arrival);
                }
            }
        }

        if (metadataEnriched) {
            applyEnrichedMetadata(updatedFilters);
        }

        final long currentSeconds = Instant.now().getEpochSecond();
        final ArrayList<ArrivalInfo> data = new ArrayList<>(arrivalsByKey.size());
        for (final List<Arrival> group : arrivalsByKey.values()) {
            final List<Arrival> valid = new ArrayList<>(group.size());
            for (final Arrival arrival : group) {
                if (arrival.getArrivalTimeEpochSeconds() >= currentSeconds) {
                    valid.add(arrival);
                }
            }
            if (valid.isEmpty()) {
                continue;
            }
            valid.sort(Comparator.comparingLong(Arrival::getArrivalTimeEpochSeconds));
            final List<Arrival> deduped = new ArrayList<>(Math.min(valid.size(), MAX_ARRIVALS_PER_FILTER));
            long lastTimestamp = Long.MIN_VALUE;
            for (final Arrival arrival : valid) {
                if (arrival.getArrivalTimeEpochSeconds() != lastTimestamp) {
                    deduped.add(arrival);
                    lastTimestamp = arrival.getArrivalTimeEpochSeconds();
                    if (deduped.size() >= MAX_ARRIVALS_PER_FILTER) {
                        break;
                    }
                }
            }
            if (!deduped.isEmpty()) {
                data.add(ArrivalInfo.fromArrivals(deduped));
            }
        }
        data.trimToSize();
        data.sort(Comparator.comparingLong(ArrivalInfo::getArrivalTime));

        mLastRefreshElapsedMs = SystemClock.elapsedRealtime();
        mLastRefreshHadError = hadError;
        mHasExpiredFeed = hasExpiredFeed;
        mIsOffline = !isNetworkConnected();
        if (!hadError) {
            mLastUpdatedEpochSeconds = currentSeconds;
        }
        final boolean stillHasFilters;
        synchronized (mFilters) {
            stillHasFilters = !mFilters.isEmpty();
        }
        mUiState.postValue(new UiState(
                stillHasFilters ? data : Collections.emptyList(),
                false,
                stillHasFilters,
                null,
                null,
                stillHasFilters ? mLastUpdatedEpochSeconds : 0L,
                mIsOffline,
                stillHasFilters && hadError,
                stillHasFilters && hasExpiredFeed
        ));
        scheduleUnusedFeedsCleanup();
        return computeNextRefreshDelayMs(
                stillHasFilters,
                hasRealtimeSystem,
                hadError,
                data,
                currentSeconds
        );
    }

    private long computeNextRefreshDelayMs(
            final boolean hasFilters,
            final boolean hasRealtimeSystem,
            final boolean hadError,
            @NonNull final List<ArrivalInfo> arrivals,
            final long nowSeconds
    ) {
        if (!hasFilters) {
            mConsecutiveErrors = 0;
            return -1L;
        }
        if (hadError) {
            mConsecutiveErrors = Math.min(mConsecutiveErrors + 1, 5);
            final long backoffMs = ERROR_BACKOFF_BASE_MS << (mConsecutiveErrors - 1);
            return Math.min(ERROR_BACKOFF_MAX_MS, backoffMs);
        }
        mConsecutiveErrors = 0;

        long soonestRemainingSeconds = Long.MAX_VALUE;
        for (final ArrivalInfo arrival : arrivals) {
            final long remaining = Math.max(0L, arrival.getArrivalTime() - nowSeconds);
            if (remaining < soonestRemainingSeconds) {
                soonestRemainingSeconds = remaining;
            }
        }

        if (hasRealtimeSystem) {
            if (soonestRemainingSeconds <= IMMINENT_ARRIVAL_WINDOW_SECONDS) {
                return REALTIME_IMMINENT_REFRESH_MS;
            }
            if (soonestRemainingSeconds <= MODERATE_ARRIVAL_WINDOW_SECONDS) {
                return REALTIME_MODERATE_REFRESH_MS;
            }
            return IDLE_REFRESH_MS;
        }

        if (arrivals.isEmpty()) {
            return IDLE_REFRESH_MS;
        }
        final long msUntilSoonestExpires = (soonestRemainingSeconds + 2L) * 1000L;
        return Math.max(STATIC_MIN_REFRESH_MS, Math.min(STATIC_MAX_REFRESH_MS, msUntilSoonestExpires));
    }

    private static boolean isFeedExpired(@NonNull final GtfsFeed feed) {
        final FeedMetadata meta = feed.getMetadata();
        final Integer maxServiceDate = meta.getMaxServiceDate();
        if (maxServiceDate == null) {
            return false;
        }
        ZoneId zone;
        try {
            zone = ZoneId.of(meta.getTimezone());
        } catch (final RuntimeException e) {
            zone = ZoneId.systemDefault();
        }
        final LocalDate today = LocalDate.now(zone);
        final int todayInt = today.getYear() * 10000 + today.getMonthValue() * 100 + today.getDayOfMonth();
        return todayInt > maxServiceDate;
    }

    @Nullable
    private static String formatImportStage(
            @NonNull final Application app,
            @NonNull final ImportStage stage,
            final int rowsProcessed
    ) {
        switch (stage) {
            case PREPARING:
                return app.getString(R.string.import_stage_preparing);
            case PARSING_ROUTES:
                return app.getString(R.string.import_stage_routes);
            case PARSING_STOPS:
                return app.getString(R.string.import_stage_stops);
            case PARSING_CALENDAR:
                return app.getString(R.string.import_stage_calendar);
            case PARSING_TRIPS:
                return app.getString(R.string.import_stage_trips);
            case PARSING_FREQUENCIES:
                return app.getString(R.string.import_stage_frequencies);
            case PARSING_STOP_TIMES:
                return rowsProcessed > 0
                        ? app.getResources().getQuantityString(
                                R.plurals.import_stage_stop_times_rows,
                                rowsProcessed,
                                rowsProcessed
                        )
                        : app.getString(R.string.import_stage_stop_times);
            case FINALIZING_TRIPS:
                return app.getString(R.string.import_stage_finalizing);
            case CREATING_INDEXES:
                return app.getString(R.string.import_stage_indexes);
            case COMPLETED:
            default:
                return null;
        }
    }

    private void applyEnrichedMetadata(@NonNull final List<Filter> enriched) {
        final List<Filter> snapshot;
        synchronized (mFilters) {
            boolean changed = false;
            for (final Filter enrichedFilter : enriched) {
                final int idx = mFilters.indexOf(enrichedFilter);
                if (idx >= 0 && mFilters.get(idx).getRouteColor() == null && enrichedFilter.getRouteColor() != null) {
                    mFilters.set(idx, enrichedFilter);
                    changed = true;
                }
            }
            if (!changed) {
                return;
            }
            snapshot = new ArrayList<>(mFilters);
        }
        persistAndNotifyFilters(snapshot);
    }

    @Nullable
    private static Stop resolveStop(@NonNull final GtfsFeed feed, @NonNull final String idOrName) {
        final Stop exactId = feed.getStop(idOrName);
        if (exactId != null) {
            return exactId;
        }
        final List<Stop> byName = feed.findStopsByName(idOrName, true, 1);
        return byName.isEmpty() ? null : byName.get(0);
    }

    @Nullable
    private static Route resolveRoute(@NonNull final GtfsFeed feed, @NonNull final String idOrShortName) {
        final Route exactId = feed.getRoute(idOrShortName);
        if (exactId != null) {
            return exactId;
        }
        final List<Route> byShortName = feed.findRoutesByShortName(idOrShortName);
        return byShortName.isEmpty() ? null : byShortName.get(0);
    }

    @Override
    protected void onCleared() {
        mIsActive.set(false);
        unregisterNetworkCallback();
        cancelPolling();
        mNetworkExecutor.shutdownNow();
        mPickerExecutor.shutdownNow();
    }
}
