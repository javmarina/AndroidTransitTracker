package com.javmarina.androidtransittracker.model;


public class Filter {
    private final String system;
    private final String station;
    private final String route;
    private final String direction;

    public Filter(final String system, final String station, final String route, final String direction) {
        this.system = system;
        this.station = station;
        this.route = route;
        this.direction = direction;
    }

    public String getSystem() {
        return system;
    }

    public String getStation() {
        return station;
    }

    public String getRoute() {
        return route;
    }

    public String getDirection() {
        return direction;
    }
}
