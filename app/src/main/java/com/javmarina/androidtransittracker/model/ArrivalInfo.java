package com.javmarina.androidtransittracker.model;


import com.conveyal.gtfs.model.Route;
import com.conveyal.gtfs.model.Stop;

import java.util.Objects;

public class ArrivalInfo {
    private final long arrivalTime;
    private final Route route;
    private final Stop station;
    private final Stop destination;
    private final boolean live;

    public ArrivalInfo(final long arrivalTime, final Route route, final Stop station, final Stop destination, final boolean live) {
        this.arrivalTime = arrivalTime;
        this.route = route;
        this.station = station;
        this.destination = destination;
        this.live = live;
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

    public Stop getDestination() {
        return destination;
    }

    public boolean isLive() {
        return live;
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (o == null || getClass() != o.getClass()) return false;
        ArrivalInfo that = (ArrivalInfo) o;
        return arrivalTime == that.arrivalTime &&
                route.route_id.equals(that.route.route_id) &&
                station.stop_id.equals(that.station.stop_id) &&
                destination.stop_id.equals(that.destination.stop_id) &&
                live == that.live;
    }

    @Override
    public int hashCode() {
        return Objects.hash(arrivalTime, route.route_id, station.stop_id, destination.stop_id, live);
    }
}
