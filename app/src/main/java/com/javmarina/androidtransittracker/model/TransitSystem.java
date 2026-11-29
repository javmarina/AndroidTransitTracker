package com.javmarina.androidtransittracker.model;

import android.net.Uri;
import android.text.TextUtils;

import androidx.annotation.NonNull;

import com.javmarina.androidtransittracker.BuildConfig;

public class TransitSystem {

    private static final String FGC_STATIC_URL = "https://www.fgc.cat/google/google_transit.zip";
    private static final String FGC_REALTIME_RECORDS_URL =
            "https://dadesobertes.fgc.cat/api/explore/v2.1/catalog/datasets/trip-updates-gtfs_realtime/records?limit=1";
    private static final String TBX_STATIC_URL = "https://opendata.tram.cat/GTFS/zip/TBX.zip";
    private static final String TBS_STATIC_URL = "https://opendata.tram.cat/GTFS/zip/TBS.zip";

    public static final TransitSystem[] SYSTEMS = {
            new TransitSystem("FGC", "FGC", "", FGC_STATIC_URL, FGC_REALTIME_RECORDS_URL),
            new TransitSystem("TMB", "TMB", "tmb_gtfs.zip", buildTmbStaticUrl(), ""),
            new TransitSystem("Trambaix", "TBX", "", TBX_STATIC_URL, ""),
            new TransitSystem("Trambesòs", "TBS", "", TBS_STATIC_URL, "")
    };

    @NonNull
    private static String buildTmbStaticUrl() {
        if (TextUtils.isEmpty(BuildConfig.TMB_APP_ID) || TextUtils.isEmpty(BuildConfig.TMB_APP_KEY)) {
            return "";
        }
        return "https://api.tmb.cat/v1/static/datasets/gtfs.zip?app_id="
                + Uri.encode(BuildConfig.TMB_APP_ID)
                + "&app_key="
                + Uri.encode(BuildConfig.TMB_APP_KEY);
    }

    @NonNull
    private final String name;
    @NonNull
    private final String id;
    @NonNull
    private final String assetPath;
    @NonNull
    private final String staticUrl;
    @NonNull
    private final String realtimeUrl;

    @NonNull
    public static TransitSystem getById(@NonNull final String id) {
        for (final TransitSystem system : SYSTEMS) {
            if (system.id.equals(id)) {
                return system;
            }
        }
        throw new IllegalArgumentException("No such system: " + id);
    }

    public TransitSystem(
            @NonNull final String name,
            @NonNull final String id,
            @NonNull final String assetPath,
            @NonNull final String staticUrl,
            @NonNull final String realtimeUrl
    ) {
        this.name = name;
        this.id = id;
        this.assetPath = assetPath;
        this.staticUrl = staticUrl;
        this.realtimeUrl = realtimeUrl;
    }

    @NonNull
    public String getName() {
        return name;
    }

    @NonNull
    public String getId() {
        return id;
    }

    @NonNull
    public String getAssetPath() {
        return assetPath;
    }

    @NonNull
    public String getStaticUrl() {
        return staticUrl;
    }

    @NonNull
    public String getRealtimeUrl() {
        return realtimeUrl;
    }
}
