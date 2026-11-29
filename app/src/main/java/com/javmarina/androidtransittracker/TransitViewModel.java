package com.javmarina.androidtransittracker;

import android.app.Application;
import android.net.ConnectivityManager;
import android.net.Network;
import android.os.SystemClock;
import android.text.TextUtils;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.lifecycle.AndroidViewModel;
import androidx.lifecycle.LiveData;
import androidx.lifecycle.MutableLiveData;

import com.javmarina.androidtransittracker.data.GtfsDataRepository;
import com.javmarina.androidtransittracker.model.ArrivalInfo;
import com.javmarina.androidtransittracker.model.Filter;
import com.javmarina.androidtransittracker.model.TransitSystem;
import com.javmarina.gtfs.GtfsFeed;
import com.javmarina.gtfs.RealtimeSnapshot;
import com.javmarina.gtfs.model.Arrival;
import com.javmarina.gtfs.model.ArrivalQuery;
import com.javmarina.gtfs.model.Route;
import com.javmarina.gtfs.model.Stop;

import java.io.IOException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Set;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.stream.Collectors;

public class TransitViewModel extends AndroidViewModel {

    private static final long NETWORK_REFRESH_SECONDS = 60L;
    private static final long NETWORK_REFRESH_MS = NETWORK_REFRESH_SECONDS * 1000L;

    private static final Filter[] FILTERS = {
            //new Filter("FGC", "RB", "S1", "NA"),
            new Filter("FGC", "RB2", "S1", "PC2"),
            new Filter("FGC", "MN1", "S2", "PN1"),
            new Filter("TBX", "1101", "T1", "Bon Viatge"),  // 1101 = Francesc Macià
            new Filter("TMB", "Hospital Clínic", "L5", "Cornellà Centre"),
            //new Filter("TMB", "Hospital Clínic", "L5", "Vall d'Hebron"),
    };

    public static final class UiState {
        private final List<ArrivalInfo> arrivals;
        private final boolean loading;

        public UiState(@NonNull final List<ArrivalInfo> arrivals, final boolean loading) {
            this.arrivals = Collections.unmodifiableList(new ArrayList<>(arrivals));
            this.loading = loading;
        }

        @NonNull
        public List<ArrivalInfo> getArrivals() {
            return arrivals;
        }

        public boolean isLoading() {
            return loading;
        }
    }

    private final MutableLiveData<UiState> mUiState =
            new MutableLiveData<>(new UiState(Collections.emptyList(), true));
    private final MutableLiveData<String> mErrorMessage = new MutableLiveData<>();

    private final ScheduledExecutorService mNetworkExecutor =
            Executors.newSingleThreadScheduledExecutor();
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
        mConnectivityManager = application.getSystemService(ConnectivityManager.class);
    }

    @NonNull
    public LiveData<UiState> getUiState() {
        return mUiState;
    }

    @NonNull
    public LiveData<String> getErrorMessage() {
        return mErrorMessage;
    }

    public void clearErrorMessage() {
        mErrorMessage.setValue(null);
    }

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
            mUiState.setValue(new UiState(filtered, current.isLoading()));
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
        final Application app = getApplication();
        final UiState previous = mUiState.getValue();
        final List<ArrivalInfo> existing = previous != null
                ? previous.getArrivals()
                : Collections.emptyList();
        mUiState.postValue(new UiState(existing, true));

        final Collection<ArrivalInfo> arrivals = new ArrayList<>();
        final long nowSeconds = Instant.now().getEpochSecond();
        boolean hadError = false;

        final Set<TransitSystem> systems = Arrays.stream(FILTERS)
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

            for (final Filter filter : FILTERS) {
                if (!filter.getSystem().equals(transitSystem.getId())) {
                    continue;
                }

                final String stopId = resolveStopId(gtfsFeed, filter.getStation());
                final String routeId = resolveRouteId(gtfsFeed, filter.getRoute());
                final String destinationStopId = resolveStopId(gtfsFeed, filter.getDirection());
                if (stopId == null || routeId == null || destinationStopId == null) {
                    continue;
                }

                final ArrivalQuery query = ArrivalQuery.builder(stopId)
                        .routeId(routeId)
                        .destinationStopId(destinationStopId)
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
        mUiState.postValue(new UiState(data, false));
    }

    @Nullable
    private static String resolveStopId(final GtfsFeed feed, final String idOrName) {
        final Stop exactId = feed.getStop(idOrName);
        if (exactId != null) {
            return exactId.getStopId();
        }
        final List<Stop> byName = feed.findStopsByName(idOrName, true, 1);
        return byName.isEmpty() ? null : byName.get(0).getStopId();
    }

    @Nullable
    private static String resolveRouteId(final GtfsFeed feed, final String idOrShortName) {
        final Route exactId = feed.getRoute(idOrShortName);
        if (exactId != null) {
            return exactId.getRouteId();
        }
        final List<Route> byShortName = feed.findRoutesByShortName(idOrShortName);
        return byShortName.isEmpty() ? null : byShortName.get(0).getRouteId();
    }

    @Override
    protected void onCleared() {
        mIsActive.set(false);
        unregisterNetworkCallback();
        cancelPolling();
        mNetworkExecutor.shutdownNow();
    }
}
