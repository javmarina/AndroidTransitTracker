package com.javmarina.androidtransittracker.data;

import android.content.Context;
import android.content.SharedPreferences;
import android.util.Log;

import androidx.annotation.NonNull;

import com.javmarina.androidtransittracker.model.Filter;
import com.javmarina.androidtransittracker.model.TransitSystem;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

public final class FilterStore {

    private static final String TAG = "FilterStore";
    private static final String PREFS_NAME = "transit_tracker_prefs";
    private static final String KEY_FILTERS = "tracked_filters_v1";

    private static final String FIELD_SYSTEM = "system";
    private static final String FIELD_STATION = "station";
    private static final String FIELD_ROUTE = "route";
    private static final String FIELD_DIRECTION = "direction";
    private static final String FIELD_STATION_NAME = "stationName";
    private static final String FIELD_ROUTE_DISPLAY_NAME = "routeDisplayName";
    private static final String FIELD_DIRECTION_NAME = "directionName";
    private static final String FIELD_ROUTE_COLOR = "routeColor";
    private static final String FIELD_ROUTE_TEXT_COLOR = "routeTextColor";

    private final SharedPreferences mPrefs;

    public FilterStore(@NonNull final Context context) {
        mPrefs = context.getApplicationContext().getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
    }

    @NonNull
    public static List<Filter> defaultFilters() {
        return Arrays.asList(
                new Filter("FGC", "RB2", "S1", "PC2", "Rubí", "S1", "Pl. Catalunya", null, null),
                new Filter("FGC", "MN1", "S2", "PN1", "Mira-sol", "S2", "Sabadell Parc del Nord", null, null),
                new Filter("TBX", "1101", "T1", "Bon Viatge", "Francesc Macià", "T1", "Bon Viatge", null, null),
                new Filter("TMB", "Hospital Clínic", "L5", "Cornellà Centre", "Hospital Clínic", "L5", "Cornellà Centre", null, null)
        );
    }

    @NonNull
    public List<Filter> loadFilters() {
        if (!mPrefs.contains(KEY_FILTERS)) {
            final List<Filter> defaults = new ArrayList<>(defaultFilters());
            saveFilters(defaults);
            return defaults;
        }

        final String raw = mPrefs.getString(KEY_FILTERS, null);
        if (raw == null || raw.isEmpty()) {
            return new ArrayList<>();
        }

        final List<Filter> result = new ArrayList<>();
        try {
            final JSONArray array = new JSONArray(raw);
            for (int i = 0; i < array.length(); i++) {
                final JSONObject obj = array.optJSONObject(i);
                if (obj == null) {
                    continue;
                }
                final String system = obj.optString(FIELD_SYSTEM, "");
                final String station = obj.optString(FIELD_STATION, "");
                final String route = obj.optString(FIELD_ROUTE, "");
                final String direction = obj.optString(FIELD_DIRECTION, "");
                if (system.isEmpty() || station.isEmpty() || route.isEmpty() || direction.isEmpty()) {
                    continue;
                }
                if (!isKnownSystem(system)) {
                    continue;
                }
                final Filter filter = new Filter(
                        system,
                        station,
                        route,
                        direction,
                        obj.optString(FIELD_STATION_NAME, station),
                        obj.optString(FIELD_ROUTE_DISPLAY_NAME, route),
                        obj.optString(FIELD_DIRECTION_NAME, direction),
                        obj.optString(FIELD_ROUTE_COLOR, ""),
                        obj.optString(FIELD_ROUTE_TEXT_COLOR, "")
                );
                if (!result.contains(filter)) {
                    result.add(filter);
                }
            }
        } catch (final JSONException e) {
            Log.e(TAG, "Failed to parse stored filters, falling back to defaults", e);
            return new ArrayList<>(defaultFilters());
        }
        return result;
    }

    public void saveFilters(@NonNull final List<Filter> filters) {
        final JSONArray array = new JSONArray();
        for (final Filter filter : filters) {
            try {
                final JSONObject obj = new JSONObject();
                obj.put(FIELD_SYSTEM, filter.getSystem());
                obj.put(FIELD_STATION, filter.getStation());
                obj.put(FIELD_ROUTE, filter.getRoute());
                obj.put(FIELD_DIRECTION, filter.getDirection());
                obj.put(FIELD_STATION_NAME, filter.getStationName());
                obj.put(FIELD_ROUTE_DISPLAY_NAME, filter.getRouteDisplayName());
                obj.put(FIELD_DIRECTION_NAME, filter.getDirectionName());
                if (filter.getRouteColor() != null) {
                    obj.put(FIELD_ROUTE_COLOR, filter.getRouteColor());
                }
                if (filter.getRouteTextColor() != null) {
                    obj.put(FIELD_ROUTE_TEXT_COLOR, filter.getRouteTextColor());
                }
                array.put(obj);
            } catch (final JSONException e) {
                Log.e(TAG, "Failed to serialize filter", e);
            }
        }
        mPrefs.edit().putString(KEY_FILTERS, array.toString()).apply();
    }

    private static boolean isKnownSystem(@NonNull final String systemId) {
        for (final TransitSystem system : TransitSystem.SYSTEMS) {
            if (system.getId().equals(systemId)) {
                return true;
            }
        }
        return false;
    }
}
