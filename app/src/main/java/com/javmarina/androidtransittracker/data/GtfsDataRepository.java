package com.javmarina.androidtransittracker.data;

import android.content.Context;
import android.util.Log;

import androidx.annotation.Nullable;

import com.javmarina.androidtransittracker.model.TransitSystem;
import com.javmarina.gtfs.GtfsFeed;
import com.javmarina.gtfs.GtfsRepository;

import java.io.IOException;

public final class GtfsDataRepository {

    private static final String TAG = "GtfsDataRepository";
    private static volatile GtfsRepository sRepository;

    private GtfsDataRepository() {
    }

    private static GtfsRepository getRepository(final Context context) {
        if (sRepository == null) {
            synchronized (GtfsDataRepository.class) {
                if (sRepository == null) {
                    sRepository = new GtfsRepository(context.getApplicationContext());
                }
            }
        }
        return sRepository;
    }

    @Nullable
    public static GtfsFeed getGtfsFeed(final Context context, final TransitSystem transitSystem) {
        try {
            return getRepository(context).openFromAsset(
                    context.getApplicationContext(),
                    transitSystem.getId(),
                    transitSystem.getPath()
            );
        } catch (final IOException e) {
            Log.e(TAG, "Failed to open GTFS feed for " + transitSystem.getId(), e);
            return null;
        }
    }
}
