package com.javmarina.androidtransittracker;

import android.os.Bundle;
import android.text.TextUtils;
import android.view.View;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.Nullable;
import androidx.appcompat.app.AppCompatActivity;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.javmarina.androidtransittracker.adapter.ArrivalInfoAdapter;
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
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.Set;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;


public class MainActivity extends AppCompatActivity {

    private static final Filter[] FILTERS = {
            //new Filter("FGC", "RB", "S1", "NA"),
            new Filter("FGC", "RB2", "S1", "PC2"),
            new Filter("FGC", "MN1", "S2", "PN1"),
            new Filter("TBX", "1101", "T1", "Bon Viatge"),  // 1101 = Francesc Macià
            new Filter("TMB", "Hospital Clínic", "L5", "Cornellà Centre"),
            //new Filter("TMB", "Hospital Clínic", "L5", "Vall d'Hebron"),
    };

    private RecyclerView mRecyclerView;
    private TextView mEmptyView;
    private ProgressBar mLoadingSpinner;
    private ArrivalInfoAdapter mAdapter;
    private boolean mIsLoading = true;

    private ScheduledExecutorService mNetworkExecutor;
    @Nullable
    private ScheduledFuture<?> mNetworkFuture;
    private Runnable mNetworkRunnable;

    private ScheduledExecutorService mUiUpdateExecutor;
    @Nullable
    private ScheduledFuture<?> mUiUpdateFuture;
    private Runnable mUiUpdateRunnable;

    @Override
    protected void onCreate(final Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);

        mRecyclerView = findViewById(R.id.recyclerView);
        mEmptyView = findViewById(R.id.emptyView);
        mLoadingSpinner = findViewById(R.id.loadingSpinner);
        mRecyclerView.setLayoutManager(new LinearLayoutManager(this));

        mAdapter = new ArrivalInfoAdapter();
        mRecyclerView.setAdapter(mAdapter);

        setupNetworkRunnable();
        setupUiUpdateRunnable();

        updateUi(new ArrayList<>());
    }

    private void updateUi(final List<ArrivalInfo> data) {
        mAdapter.submitList(data);
        if (data.isEmpty()) {
            mRecyclerView.setVisibility(View.GONE);
            if (mIsLoading) {
                mLoadingSpinner.setVisibility(View.VISIBLE);
                mEmptyView.setVisibility(View.GONE);
            } else {
                mLoadingSpinner.setVisibility(View.GONE);
                mEmptyView.setVisibility(View.VISIBLE);
            }
        } else {
            mLoadingSpinner.setVisibility(View.GONE);
            mEmptyView.setVisibility(View.GONE);
            mRecyclerView.setVisibility(View.VISIBLE);
        }
    }

    private void setupNetworkRunnable() {
        mNetworkExecutor = Executors.newSingleThreadScheduledExecutor();
        mNetworkRunnable = () -> {
            mIsLoading = true;
            runOnUiThread(() -> updateUi(mAdapter.getCurrentList()));

            final Collection<ArrivalInfo> arrivals = new ArrayList<>();
            final long nowSeconds = System.currentTimeMillis() / 1000;

            final Set<TransitSystem> systems = Arrays.stream(FILTERS)
                    .map(Filter::getSystem)
                    .collect(Collectors.toSet())
                    .stream()
                    .map(TransitSystem::getById)
                    .collect(Collectors.toSet());

            for (final TransitSystem transitSystem : systems) {
                final GtfsFeed gtfsFeed = GtfsDataRepository.getGtfsFeed(this, transitSystem);
                if (gtfsFeed == null) {
                    runOnUiThread(() -> Toast.makeText(
                            this,
                            getString(R.string.error_loading, transitSystem.getName()),
                            Toast.LENGTH_LONG
                    ).show());
                    continue;
                }

                RealtimeSnapshot realtimeSnapshot = null;
                if (!TextUtils.isEmpty(transitSystem.getRealtimeUrl())) {
                    try {
                        realtimeSnapshot = gtfsFeed.fetchRealtimeOrThrow(transitSystem.getRealtimeUrl());
                    } catch (final IOException e) {
                        runOnUiThread(() -> Toast.makeText(
                                this,
                                getString(R.string.error_loading, transitSystem.getName()),
                                Toast.LENGTH_LONG
                        ).show());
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

            final long currentSeconds = System.currentTimeMillis() / 1000;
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

            mIsLoading = false;
            runOnUiThread(() -> updateUi(data));
        };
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

    private void setupUiUpdateRunnable() {
        mUiUpdateExecutor = Executors.newSingleThreadScheduledExecutor();
        mUiUpdateRunnable = () -> {
            final List<ArrivalInfo> currentList = new ArrayList<>(mAdapter.getCurrentList());
            final long currentTimeSeconds = System.currentTimeMillis() / 1000;
            final boolean listChanged = currentList.removeIf(arrivalInfo -> arrivalInfo.getArrivalTime() < currentTimeSeconds);

            if (listChanged) {
                runOnUiThread(() -> updateUi(currentList));
            }
        };
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (mNetworkFuture == null || mNetworkFuture.isDone()) {
            mNetworkFuture = mNetworkExecutor.scheduleWithFixedDelay(mNetworkRunnable, 0, 60, TimeUnit.SECONDS);
        }
        if (mUiUpdateFuture == null || mUiUpdateFuture.isDone()) {
            mUiUpdateFuture = mUiUpdateExecutor.scheduleWithFixedDelay(mUiUpdateRunnable, 0, 60, TimeUnit.SECONDS);
        }
    }

    @Override
    protected void onPause() {
        super.onPause();
        if (mNetworkFuture != null) {
            mNetworkFuture.cancel(false);
            mNetworkFuture = null;
        }
        if (mUiUpdateFuture != null) {
            mUiUpdateFuture.cancel(false);
            mUiUpdateFuture = null;
        }
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        if (mNetworkExecutor != null) {
            mNetworkExecutor.shutdownNow();
        }
        if (mUiUpdateExecutor != null) {
            mUiUpdateExecutor.shutdownNow();
        }
    }
}
