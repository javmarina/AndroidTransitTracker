package com.javmarina.androidtransittracker;

import android.app.Application;
import android.net.ConnectivityManager;
import android.net.Network;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.text.TextUtils;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.util.Consumer;
import androidx.lifecycle.AndroidViewModel;
import androidx.lifecycle.LiveData;
import androidx.lifecycle.MutableLiveData;

import com.javmarina.androidtransittracker.data.FilterStore;
import com.javmarina.androidtransittracker.data.GtfsDataRepository;
import com.javmarina.androidtransittracker.model.ArrivalInfo;
import com.javmarina.androidtransittracker.model.Filter;
import com.javmarina.androidtransittracker.model.TransitSystem;
import com.javmarina.gtfs.GtfsFeed;
import com.javmarina.gtfs.RealtimeSnapshot;
import com.javmarina.gtfs.model.Arrival;
import com.javmarina.gtfs.model.ArrivalQuery;
import com.javmarina.gtfs.model.DirectionOption;
import com.javmarina.gtfs.model.Route;
import com.javmarina.gtfs.model.Stop;

import java.io.IOException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.stream.Collectors;

public class TransitViewModel extends AndroidViewModel {

    private static final long NETWORK_REFRESH_SECONDS = 60L;
    private static final long NETWORK_REFRESH_MS = NETWORK_REFRESH_SECONDS * 1000L;

    public static final class UiState {
        private final List<ArrivalInfo> arrivals;
        private final boolean loading;
        private final boolean hasFilters;

        public UiState(
                @NonNull final List<ArrivalInfo> arrivals,
                final boolean loading,
                final boolean hasFilters
        ) {
            this.arrivals = Collections.unmodifiableList(new ArrayList<>(arrivals));
            this.loading = loading;
            this.hasFilters = hasFilters;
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
    private final List<Filter> mFilters;
    private final MutableLiveData<List<Filter>> mFiltersLiveData;
    private final MutableLiveData<UiState> mUiState;
    private final MutableLiveData<String> mErrorMessage = new MutableLiveData<>();

    private final Handler mMainHandler = new Handler(Looper.getMainLooper());
    private final ScheduledExecutorService mNetworkExecutor =
            Executors.newSingleThreadScheduledExecutor();
    private final ExecutorService mPickerExecutor = Executors.newSingleThreadExecutor();
    @Nullable
    private ScheduledFuture<?> mNetworkFuture;
    private final AtomicBoolean mIsActive = new AtomicBoolean(false);
    private volatile long mLastRefreshElapsedMs = 0L;
    private volatile boolean mLastRefreshHadError = false;

    @Nullable
    private final ConnectivityManager mConnectivityManager;
    private boolean mNetworkCallbackRegistered = false;
    private boolean mWasNetworkLost = false;

    private final ConnectivityManager.NetworkCallback mNetworkCallback =
            new ConnectivityManager.NetworkCallback() {
                @Override
                public void onAvailable(@NonNull final Network network) {
                    if (mIsActive.get() && (mWasNetworkLost || mLastRefreshHadError)) {
                        mWasNetworkLost = false;
                        triggerImmediateRefresh();
                    }
                }

                @Override
                public void onLost(@NonNull final Network network) {
                    mWasNetworkLost = true;
                }
            };

    public TransitViewModel(@NonNull final Application application) {
        super(application);
        mFilterStore = new FilterStore(application);
        mFilters = new ArrayList<>(mFilterStore.loadFilters());
        mFiltersLiveData = new MutableLiveData<>(Collections.unmodifiableList(new ArrayList<>(mFilters)));
        mUiState = new MutableLiveData<>(
                new UiState(Collections.emptyList(), !mFilters.isEmpty(), !mFilters.isEmpty())
        );
        mConnectivityManager = application.getSystemService(ConnectivityManager.class);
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
            mUiState.setValue(new UiState(Collections.emptyList(), false, false));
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
            @NonNull final Consumer<List<Route>> callback
    ) {
        if (mPickerExecutor.isShutdown()) {
            return;
        }
        mPickerExecutor.execute(() -> {
            final GtfsFeed feed = GtfsDataRepository.getGtfsFeed(getApplication(), system);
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
        registerNetworkCallback();

        final long nowElapsed = SystemClock.elapsedRealtime();
        final long elapsedSinceLast = mLastRefreshElapsedMs == 0L
                ? NETWORK_REFRESH_MS
                : nowElapsed - mLastRefreshElapsedMs;
        final long initialDelayMs = (mLastRefreshHadError || elapsedSinceLast >= NETWORK_REFRESH_MS)
                ? 0L
                : NETWORK_REFRESH_MS - elapsedSinceLast;

        schedulePolling(initialDelayMs);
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
        final List<ArrivalInfo> filtered = new ArrayList<>(current.getArrivals());
        final boolean changed = filtered.removeIf(info -> info.getArrivalTime() < nowSeconds);
        if (changed) {
            mUiState.setValue(new UiState(filtered, current.isLoading(), current.hasFilters()));
        }
    }

    private synchronized void schedulePolling(final long initialDelayMs) {
        cancelPolling();
        if (mNetworkExecutor.isShutdown()) {
            return;
        }
        mNetworkFuture = mNetworkExecutor.scheduleWithFixedDelay(
                this::refreshArrivals,
                initialDelayMs,
                NETWORK_REFRESH_MS,
                TimeUnit.MILLISECONDS
        );
    }

    private synchronized void cancelPolling() {
        if (mNetworkFuture != null) {
            mNetworkFuture.cancel(false);
            mNetworkFuture = null;
        }
    }

    private void triggerImmediateRefresh() {
        if (mIsActive.get()) {
            schedulePolling(0L);
        }
    }

    private void registerNetworkCallback() {
        if (mConnectivityManager != null && !mNetworkCallbackRegistered) {
            try {
                mConnectivityManager.registerDefaultNetworkCallback(mNetworkCallback);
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

    private void refreshArrivals() {
        final List<Filter> activeFilters;
        synchronized (mFilters) {
            activeFilters = new ArrayList<>(mFilters);
        }

        if (activeFilters.isEmpty()) {
            mLastRefreshElapsedMs = SystemClock.elapsedRealtime();
            mLastRefreshHadError = false;
            mUiState.postValue(new UiState(Collections.emptyList(), false, false));
            return;
        }

        final Application app = getApplication();
        final UiState previous = mUiState.getValue();
        final List<ArrivalInfo> existing = previous != null
                ? previous.getArrivals()
                : Collections.emptyList();
        mUiState.postValue(new UiState(existing, true, true));

        final Collection<ArrivalInfo> arrivals = new ArrayList<>();
        final long nowSeconds = Instant.now().getEpochSecond();
        boolean hadError = false;
        boolean metadataEnriched = false;
        final List<Filter> updatedFilters = new ArrayList<>(activeFilters);

        final Set<TransitSystem> systems = activeFilters.stream()
                .map(Filter::getSystem)
                .collect(Collectors.toSet())
                .stream()
                .map(TransitSystem::getById)
                .collect(Collectors.toSet());

        for (final TransitSystem transitSystem : systems) {
            final GtfsFeed gtfsFeed = GtfsDataRepository.getGtfsFeed(app, transitSystem);
            if (gtfsFeed == null) {
                hadError = true;
                mErrorMessage.postValue(app.getString(R.string.error_loading, transitSystem.getName()));
                continue;
            }

            RealtimeSnapshot realtimeSnapshot = null;
            if (!TextUtils.isEmpty(transitSystem.getRealtimeUrl())) {
                try {
                    realtimeSnapshot = gtfsFeed.fetchRealtimeOrThrow(transitSystem.getRealtimeUrl());
                } catch (final IOException e) {
                    hadError = true;
                    mErrorMessage.postValue(app.getString(R.string.error_loading, transitSystem.getName()));
                }
            }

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
                        .limit(1)
                        .build();

                final List<Arrival> upcoming = gtfsFeed.getUpcomingArrivals(
                        query,
                        nowSeconds,
                        realtimeSnapshot
                );
                for (final Arrival arrival : upcoming) {
                    arrivals.add(ArrivalInfo.fromArrival(arrival));
                }
            }
        }

        if (metadataEnriched) {
            applyEnrichedMetadata(updatedFilters);
        }

        final long currentSeconds = Instant.now().getEpochSecond();
        final ArrayList<ArrivalInfo> data = new ArrayList<>(arrivals.size());
        if (!arrivals.isEmpty()) {
            final Collection<ArrivalInfo> uniqueArrivals = new ArrayList<>(
                    arrivals.stream()
                            .filter(arrival -> arrival.getArrivalTime() >= currentSeconds)
                            .collect(Collectors.toMap(
                                    arrival -> arrival.getRoute().getRouteId() + '_'
                                            + arrival.getStation().getStopId() + '_'
                                            + arrival.getDestinationKey(),
                                    arrival -> arrival,
                                    (a1, a2) -> a1.getArrivalTime() < a2.getArrivalTime() ? a1 : a2
                            )).values()
            );
            data.addAll(uniqueArrivals);
            data.trimToSize();
            data.sort(Comparator.comparingLong(ArrivalInfo::getArrivalTime));
        }

        mLastRefreshElapsedMs = SystemClock.elapsedRealtime();
        mLastRefreshHadError = hadError;
        final boolean stillHasFilters;
        synchronized (mFilters) {
            stillHasFilters = !mFilters.isEmpty();
        }
        mUiState.postValue(new UiState(stillHasFilters ? data : Collections.emptyList(), false, stillHasFilters));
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
