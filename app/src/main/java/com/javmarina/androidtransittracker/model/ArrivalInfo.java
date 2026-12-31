package com.javmarina.androidtransittracker.model;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.javmarina.gtfs.model.Arrival;
import com.javmarina.gtfs.model.Route;
import com.javmarina.gtfs.model.Stop;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Objects;

public class ArrivalInfo {

    public static final class UpcomingTime {
        private final long arrivalTime;
        private final boolean live;

        public UpcomingTime(final long arrivalTime, final boolean live) {
            this.arrivalTime = arrivalTime;
            this.live = live;
        }

        public long getArrivalTime() {
            return arrivalTime;
        }

        public boolean isLive() {
            return live;
        }

        @Override
        public boolean equals(final Object o) {
            if (this == o) return true;
            if (o == null || getClass() != o.getClass()) return false;
            final UpcomingTime that = (UpcomingTime) o;
            return arrivalTime == that.arrivalTime && live == that.live;
        }

        @Override
        public int hashCode() {
            return Objects.hash(arrivalTime, live);
        }
    }

    private final long arrivalTime;
    private final Route route;
    private final Stop station;
    @Nullable
    private final Stop destination;
    private final String destinationName;
    private final boolean live;
    @NonNull
    private final List<UpcomingTime> nextArrivals;

    public ArrivalInfo(
            final long arrivalTime,
            final Route route,
            final Stop station,
            @Nullable final Stop destination,
            final String destinationName,
            final boolean live
    ) {
        this(arrivalTime, route, station, destination, destinationName, live, Collections.emptyList());
    }

    public ArrivalInfo(
            final long arrivalTime,
            final Route route,
            final Stop station,
            @Nullable final Stop destination,
            final String destinationName,
            final boolean live,
            @NonNull final List<UpcomingTime> nextArrivals
    ) {
        this.arrivalTime = arrivalTime;
        this.route = route;
        this.station = station;
        this.destination = destination;
        this.destinationName = destinationName;
        this.live = live;
        this.nextArrivals = nextArrivals.isEmpty()
                ? Collections.emptyList()
                : Collections.unmodifiableList(new ArrayList<>(nextArrivals));
    }

    public static ArrivalInfo fromArrival(final Arrival arrival) {
        return new ArrivalInfo(
                arrival.getArrivalTimeEpochSeconds(),
                arrival.getRoute(),
                arrival.getStop(),
                arrival.getDestination(),
                arrival.getDestinationDisplayName(),
                arrival.isLive()
        );
    }

    public static ArrivalInfo fromArrivals(@NonNull final List<Arrival> arrivals) {
        final Arrival primary = arrivals.get(0);
        final List<UpcomingTime> next;
        if (arrivals.size() > 1) {
            next = new ArrayList<>(arrivals.size() - 1);
            for (int i = 1; i < arrivals.size(); i++) {
                final Arrival a = arrivals.get(i);
                next.add(new UpcomingTime(a.getArrivalTimeEpochSeconds(), a.isLive()));
            }
        } else {
            next = Collections.emptyList();
        }
        return new ArrivalInfo(
                primary.getArrivalTimeEpochSeconds(),
                primary.getRoute(),
                primary.getStop(),
                primary.getDestination(),
                primary.getDestinationDisplayName(),
                primary.isLive(),
                next
        );
    }

    public long getArrivalTime() {
        return arrivalTime;
    }

    public Route getRoute() {
        return route;
    }

    public Stop getStation() {
        return station;
    }

    @Nullable
    public Stop getDestination() {
        return destination;
    }

    public String getDestinationName() {
        return destinationName;
    }

    public String getDestinationKey() {
        return destination != null ? destination.getStopId() : destinationName;
    }

    public boolean isLive() {
        return live;
    }

    @NonNull
    public List<UpcomingTime> getNextArrivals() {
        return nextArrivals;
    }

    /**
     * Drops any expired arrival timestamps, promoting the earliest remaining next arrival into
     * the primary slot if the primary has already passed. Returns null if all arrivals expired.
     */
    @Nullable
    public ArrivalInfo pruneExpired(final long nowSeconds) {
        final boolean primaryExpired = arrivalTime < nowSeconds;
        boolean anyNextExpired = false;
        for (final UpcomingTime next : nextArrivals) {
            if (next.arrivalTime < nowSeconds) {
                anyNextExpired = true;
                break;
            }
        }
        if (!primaryExpired && !anyNextExpired) {
            return this;
        }

        final List<UpcomingTime> remaining = new ArrayList<>(1 + nextArrivals.size());
        if (!primaryExpired) {
            remaining.add(new UpcomingTime(arrivalTime, live));
        }
        for (final UpcomingTime next : nextArrivals) {
            if (next.arrivalTime >= nowSeconds) {
                remaining.add(next);
            }
        }
        if (remaining.isEmpty()) {
            return null;
        }
        final UpcomingTime newPrimary = remaining.get(0);
        final List<UpcomingTime> newNext = remaining.size() > 1
                ? remaining.subList(1, remaining.size())
                : Collections.emptyList();
        return new ArrivalInfo(
                newPrimary.arrivalTime,
                route,
                station,
                destination,
                destinationName,
                newPrimary.live,
                newNext
        );
    }

    @Override
    public boolean equals(final Object o) {
        if (this == o) return true;
        if (o == null || getClass() != o.getClass()) return false;
        final ArrivalInfo that = (ArrivalInfo) o;
        return arrivalTime == that.arrivalTime &&
                live == that.live &&
                route.getRouteId().equals(that.route.getRouteId()) &&
                station.getStopId().equals(that.station.getStopId()) &&
                getDestinationKey().equals(that.getDestinationKey()) &&
                nextArrivals.equals(that.nextArrivals);
    }

    @Override
    public int hashCode() {
        return Objects.hash(
                arrivalTime,
                route.getRouteId(),
                station.getStopId(),
                getDestinationKey(),
                live,
                nextArrivals
        );
    }
}
