package com.javmarina.androidtransittracker.model;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.util.Objects;

public class Filter {
    @NonNull
    private final String system;
    @NonNull
    private final String station;
    @NonNull
    private final String route;
    @NonNull
    private final String direction;

    @NonNull
    private final String stationName;
    @NonNull
    private final String routeDisplayName;
    @NonNull
    private final String directionName;
    @Nullable
    private final String routeColor;
    @Nullable
    private final String routeTextColor;

    public Filter(
            @NonNull final String system,
            @NonNull final String station,
            @NonNull final String route,
            @NonNull final String direction
    ) {
        this(system, station, route, direction, station, route, direction, null, null);
    }

    public Filter(
            @NonNull final String system,
            @NonNull final String station,
            @NonNull final String route,
            @NonNull final String direction,
            @Nullable final String stationName,
            @Nullable final String routeDisplayName,
            @Nullable final String directionName,
            @Nullable final String routeColor,
            @Nullable final String routeTextColor
    ) {
        this.system = system;
        this.station = station;
        this.route = route;
        this.direction = direction;
        this.stationName = stationName != null && !stationName.isEmpty() ? stationName : station;
        this.routeDisplayName = routeDisplayName != null && !routeDisplayName.isEmpty() ? routeDisplayName : route;
        this.directionName = directionName != null && !directionName.isEmpty() ? directionName : direction;
        this.routeColor = routeColor != null && !routeColor.isEmpty() ? routeColor : null;
        this.routeTextColor = routeTextColor != null && !routeTextColor.isEmpty() ? routeTextColor : null;
    }

    @NonNull
    public String getSystem() {
        return system;
    }

    @NonNull
    public String getStation() {
        return station;
    }

    @NonNull
    public String getRoute() {
        return route;
    }

    @NonNull
    public String getDirection() {
        return direction;
    }

    @NonNull
    public String getStationName() {
        return stationName;
    }

    @NonNull
    public String getRouteDisplayName() {
        return routeDisplayName;
    }

    @NonNull
    public String getDirectionName() {
        return directionName;
    }

    @Nullable
    public String getRouteColor() {
        return routeColor;
    }

    @Nullable
    public String getRouteTextColor() {
        return routeTextColor;
    }

    @NonNull
    public Filter withDisplayMetadata(
            @Nullable final String stationName,
            @Nullable final String routeDisplayName,
            @Nullable final String directionName,
            @Nullable final String routeColor,
            @Nullable final String routeTextColor
    ) {
        return new Filter(
                system,
                station,
                route,
                direction,
                stationName,
                routeDisplayName,
                directionName,
                routeColor,
                routeTextColor
        );
    }

    @Override
    public boolean equals(final Object o) {
        if (this == o) return true;
        if (o == null || getClass() != o.getClass()) return false;
        final Filter filter = (Filter) o;
        return system.equals(filter.system)
                && station.equals(filter.station)
                && route.equals(filter.route)
                && direction.equals(filter.direction);
    }

    @Override
    public int hashCode() {
        return Objects.hash(system, station, route, direction);
    }
}
