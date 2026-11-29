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

import com.conveyal.gtfs.GTFSFeed;
import com.conveyal.gtfs.model.Route;
import com.conveyal.gtfs.model.Stop;
import com.conveyal.gtfs.model.StopTime;
import com.conveyal.gtfs.model.Trip;
import com.google.transit.realtime.GtfsRealtime;
import com.javmarina.androidtransittracker.adapter.ArrivalInfoAdapter;
import com.javmarina.androidtransittracker.data.GtfsDataRepository;
import com.javmarina.androidtransittracker.model.ArrivalInfo;
import com.javmarina.androidtransittracker.model.Filter;
import com.javmarina.androidtransittracker.model.TransitSystem;

import java.io.IOException;
import java.net.URL;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Calendar;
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
            new Filter("TBX", "1101", "T1", "Bon Viatge"),  // 1101 = Frances Macia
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

            final Set<TransitSystem> systems = Arrays.stream(FILTERS)
                    .map(Filter::getSystem)
                    .collect(Collectors.toSet())
                    .stream()
                    .map(TransitSystem::getById)
                    .collect(Collectors.toSet());

            for (final TransitSystem transitSystem : systems) {
                final GTFSFeed gtfsFeed = GtfsDataRepository.getGtfsFeed(this, transitSystem);

                if (TextUtils.isEmpty(transitSystem.getRealtimeUrl())) {
                    // Load static calendar info
                    for (final Filter filter : FILTERS) {
                        if (!filter.getSystem().equals(transitSystem.getId())) {
                            continue;
                        }
                        final Route route = gtfsFeed.routes.values()
                                .stream()
                                .filter(route1 -> filter.getRoute().equals(route1.route_short_name))
                                .findFirst()
                                .orElse(null);
                        if (route == null) {
                            continue;
                        }

                        final Stop stop = gtfsFeed.stops.values()
                                .stream()
                                .filter(stop1 -> filter.getStation().equals(stop1.stop_id))
                                .findFirst()
                                .orElse(null);
                        if (stop == null) {
                            continue;
                        }

                        final Stop destination = gtfsFeed.stops.values()
                                .stream()
                                .filter(stop1 -> filter.getDirection().equals(stop1.stop_name))
                                .findFirst()
                                .orElse(null);
                        if (destination == null) {
                            continue;
                        }

                        final List<Trip> route_trips = gtfsFeed.trips.values()
                                .stream()
                                .filter(trip -> trip.route_id.equals(route.route_id))
                                .collect(Collectors.toList());

                        for (final Trip trip : route_trips) {
                            final List<StopTime> tripStopTimes = gtfsFeed.stop_times.values()
                                    .stream()
                                    .filter(stopTime -> stopTime.trip_id.equals(trip.trip_id))
                                    .collect(Collectors.toList());

                            final List<StopTime> stopTimes = tripStopTimes.stream()
                                    .filter(stopTime -> stopTime.stop_id.equals(stop.stop_id))
                                    .collect(Collectors.toList());

                            for (final StopTime stopTime : stopTimes) {
                                // stopTime.arrivalTime is an integer that is seconds since midnight
                                // Convert that to seconds since epoch (using Today)
                                final Calendar today = Calendar.getInstance();
                                today.set(Calendar.HOUR_OF_DAY, 0);
                                today.set(Calendar.MINUTE, 0);
                                today.set(Calendar.SECOND, 0);
                                today.set(Calendar.MILLISECOND, 0);
                                final long todayMidnightSeconds = today.getTimeInMillis() / 1000;
                                final long arrivalTime = todayMidnightSeconds + stopTime.arrival_time;

                                final long diff = arrivalTime - System.currentTimeMillis() / 1000;
                                if (diff < 0) {
                                    continue;
                                }

                                arrivals.add(new ArrivalInfo(
                                        arrivalTime,
                                        route,
                                        stop,
                                        destination,
                                        false
                                ));
                            }
                        }
                    }
                } else {
                    try {
                        final URL url = new URL(transitSystem.getRealtimeUrl());

                        final GtfsRealtime.FeedMessage feed = GtfsRealtime.FeedMessage.parseFrom(url.openStream());
                        for (final GtfsRealtime.FeedEntity entity : feed.getEntityList()) {
                            if (!entity.hasTripUpdate()) {
                                continue;
                            }
                            final GtfsRealtime.TripUpdate tripUpdate = entity.getTripUpdate();
                            final List<GtfsRealtime.TripUpdate.StopTimeUpdate> stopTimeUpdates = tripUpdate.getStopTimeUpdateList();
                            if (stopTimeUpdates.isEmpty()) {
                                continue;
                            }

                            // Get route from GTFS
                            //final String tripId = tripUpdate.getTrip().getTripId();
                            // The trip from the GTFS-RT feed might not be in the static GTFS feed if the
                            // static feed is old, or if it is an added trip.
                            // TODO: fix this
                            /*if (!gtfsFeed.trips.containsKey(tripId)) {
                                continue;
                            }*/
                            /*final Trip trip = gtfsFeed.trips.getOrDefault(tripId, null);
                            Route route = null;
                            if (trip != null) {
                                route = gtfsFeed.routes.get(trip.route_id);
                            }*/

                            final String destinationId = stopTimeUpdates.get(stopTimeUpdates.size() - 1).getStopId();
                            for (final GtfsRealtime.TripUpdate.StopTimeUpdate stopTimeUpdate : tripUpdate.getStopTimeUpdateList()) {
                                if (!stopTimeUpdate.hasArrival()) {
                                    continue;
                                }

                                for (final Filter filter : FILTERS) {
                                    if (!filter.getSystem().equals(transitSystem.getId())) {
                                        continue;
                                    }
                                    if (!filter.getStation().equals(stopTimeUpdate.getStopId())) {
                                        continue;
                                    }
                                    // TODO: Use route_short_name for filtering, as it's more likely to be what's in the Filter object
                                    /*if (!filter.getRoute().equals(route.route_short_name)) {
                                        continue;
                                    }*/
                                    final Route route = gtfsFeed.routes.values()
                                            .stream()
                                            .filter(route1 -> filter.getRoute().equals(route1.route_short_name))
                                            .findFirst()
                                            .orElse(null);
                                    if (route == null) {
                                        continue;
                                    }
                                    if (!filter.getDirection().equals(destinationId)) {
                                        continue;
                                    }
                                    final Stop stop = gtfsFeed.stops.get(stopTimeUpdate.getStopId());
                                    final Stop destination = gtfsFeed.stops.get(destinationId);

                                    final ArrivalInfo info = new ArrivalInfo(
                                            stopTimeUpdate.getArrival().getTime(),
                                            route,
                                            stop,
                                            destination,
                                            true
                                    );
                                    arrivals.add(info);
                                    break;
                                }
                            }
                        }

                    } catch (final IOException e) {
                        runOnUiThread(() -> Toast.makeText(this, getString(R.string.error_loading, transitSystem.getName()), Toast.LENGTH_LONG).show());
                    }
                }
            }

            final long nowSeconds = System.currentTimeMillis() / 1000;
            final ArrayList<ArrivalInfo> data = new ArrayList<>(arrivals.size());
            if (!arrivals.isEmpty()) {
                final Collection<ArrivalInfo> uniqueArrivals = new ArrayList<>(
                        arrivals.stream()
                                .filter(arrival -> arrival.getArrivalTime() >= nowSeconds)
                                .collect(Collectors.toMap(
                                        arrival -> arrival.getRoute().route_id + '_' + arrival.getStation().stop_id + '_' + arrival.getDestination().stop_id,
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
}