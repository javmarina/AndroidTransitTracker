package com.javmarina.androidtransittracker.model;

import androidx.annotation.NonNull;

import java.util.Objects;

public class TransitSystem {

    @NonNull
    private final String name;
    @NonNull
    private final String id;
    @NonNull
    private final String city;
    @NonNull
    private final String assetPath;
    @NonNull
    private final String staticUrl;
    @NonNull
    private final String realtimeUrl;

    public TransitSystem(
            @NonNull final String name,
            @NonNull final String id,
            @NonNull final String assetPath,
            @NonNull final String staticUrl,
            @NonNull final String realtimeUrl
    ) {
        this(name, id, "", assetPath, staticUrl, realtimeUrl);
    }

    public TransitSystem(
            @NonNull final String name,
            @NonNull final String id,
            @NonNull final String city,
            @NonNull final String assetPath,
            @NonNull final String staticUrl,
            @NonNull final String realtimeUrl
    ) {
        this.name = name;
        this.id = id;
        this.city = city;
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
    public String getCity() {
        return city;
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

    @Override
    public boolean equals(final Object o) {
        if (this == o) return true;
        if (o == null || getClass() != o.getClass()) return false;
        final TransitSystem that = (TransitSystem) o;
        return id.equals(that.id)
                && name.equals(that.name)
                && city.equals(that.city)
                && assetPath.equals(that.assetPath)
                && staticUrl.equals(that.staticUrl)
                && realtimeUrl.equals(that.realtimeUrl);
    }

    @Override
    public int hashCode() {
        return Objects.hash(id, name, city, assetPath, staticUrl, realtimeUrl);
    }
}
