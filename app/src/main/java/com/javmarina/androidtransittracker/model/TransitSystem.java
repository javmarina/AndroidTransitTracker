package com.javmarina.androidtransittracker.model;

public class TransitSystem {

    public static final TransitSystem[] SYSTEMS = {
            new TransitSystem("FGC", "FGC", "fgc_gtfs.zip", "https://dadesobertes.fgc.cat/explore/dataset/trip-updates-gtfs_realtime/files/735985017f62fd33b2fe46e31ce53829/download/"),
            new TransitSystem("TMB", "TMB", "tmb_gtfs.zip", ""),
            new TransitSystem("Trambaix", "TBX", "TBX.zip", "")
    };

    private final String name;
    private final String id;
    private final String path;
    private final String realtimeUrl;

    public static TransitSystem getById(final String name) {
        for (final TransitSystem system : SYSTEMS) {
            if (system.id.equals(name)) {
                return system;
            }
        }
        throw new IllegalArgumentException("No such system: " + name);
    }

    public TransitSystem(final String name, final String id, final String path, final String realtimeUrl) {
        this.name = name;
        this.id = id;
        this.path = path;
        this.realtimeUrl = realtimeUrl;
    }

    public String getName() {
        return name;
    }

    public String getId() {
        return id;
    }

    public String getPath() {
        return path;
    }

    public String getRealtimeUrl() {
        return realtimeUrl;
    }
}
