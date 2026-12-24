package com.javmarina.androidtransittracker.data;

import android.content.Context;
import android.content.SharedPreferences;
import android.util.Log;

import androidx.annotation.NonNull;

import org.json.JSONArray;
import org.json.JSONException;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

public final class SelectedSystemsStore {

    private static final String TAG = "SelectedSystemsStore";
    private static final String PREFS_NAME = "transit_tracker_prefs";
    private static final String KEY_SELECTED_SYSTEMS = "selected_transit_systems_v1";

    private final Context mAppContext;
    private final SharedPreferences mPrefs;

    public SelectedSystemsStore(@NonNull final Context context) {
        mAppContext = context.getApplicationContext();
        mPrefs = mAppContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
    }

    /**
     * Returns the user's selected transit system IDs in order, or an empty list if none
     * have been selected yet.
     */
    @NonNull
    public List<String> loadSelectedSystemIds() {
        final String raw = mPrefs.getString(KEY_SELECTED_SYSTEMS, null);
        if (raw == null || raw.isEmpty()) {
            return new ArrayList<>();
        }

        final Set<String> result = new LinkedHashSet<>();
        try {
            final JSONArray array = new JSONArray(raw);
            for (int i = 0; i < array.length(); i++) {
                final String id = array.optString(i, "").trim();
                if (!id.isEmpty() && TransitSystemRepository.isKnownSystem(mAppContext, id)) {
                    result.add(id);
                }
            }
        } catch (final JSONException e) {
            Log.e(TAG, "Failed to parse selected transit systems", e);
            return new ArrayList<>();
        }
        return new ArrayList<>(result);
    }

    public void saveSelectedSystemIds(@NonNull final List<String> systemIds) {
        final Set<String> unique = new LinkedHashSet<>(systemIds);
        final JSONArray array = new JSONArray();
        for (final String id : unique) {
            if (id != null && !id.isEmpty()) {
                array.put(id);
            }
        }
        mPrefs.edit().putString(KEY_SELECTED_SYSTEMS, array.toString()).apply();
    }
}
