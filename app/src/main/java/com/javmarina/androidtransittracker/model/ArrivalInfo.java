package com.javmarina.androidtransittracker.model;

import androidx.annotation.Nullable;

import com.javmarina.gtfs.model.Arrival;
import com.javmarina.gtfs.model.Route;
import com.javmarina.gtfs.model.Stop;

import java.util.Objects;

public class ArrivalInfo {
    private final long arrivalTime;
    private final Route route;
    private final Stop station;
    @Nullable
    private final Stop destination;
    private final String destinationName;
    private final boolean live;

    public ArrivalInfo(
            final long arrivalTime,
            final Route route,
            final Stop station,
            @Nullable final Stop destination,
            final String destinationName,
            final boolean live
    ) {
        this.arrivalTime = arrivalTime;
        this.route = route;
        this.station = station;
        this.destination = destination;
        this.destinationName = destinationName;
        this.live = live;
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

    @Override
    public boolean equals(final Object o) {
        if (this == o) return true;
        if (o == null || getClass() != o.getClass()) return false;
        final ArrivalInfo that = (ArrivalInfo) o;
        return arrivalTime == that.arrivalTime &&
                live == that.live &&
                route.getRouteId().equals(that.route.getRouteId()) &&
                station.getStopId().equals(that.station.getStopId()) &&
                getDestinationKey().equals(that.getDestinationKey());
    }

    @Override
    public int hashCode() {
        return Objects.hash(
                arrivalTime,
                route.getRouteId(),
                station.getStopId(),
                getDestinationKey(),
                live
        );
    }
}
