package com.javmarina.androidtransittracker.data;

import android.content.Context;
import android.net.Uri;
import android.util.Log;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.javmarina.androidtransittracker.BuildConfig;
import com.javmarina.androidtransittracker.model.TransitSystem;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public final class TransitSystemRepository {

    private static final String TAG = "TransitSystemRepository";
    private static final String CONFIG_ASSET_PATH = "transit_systems.json";

    private static final String KEY_SYSTEMS = "systems";
    private static final String FIELD_ID = "id";
    private static final String FIELD_NAME = "name";
    private static final String FIELD_CITY = "city";
    private static final String FIELD_ASSET_PATH = "assetPath";
    private static final String FIELD_STATIC_URL = "staticUrl";
    private static final String FIELD_REALTIME_URL = "realtimeUrl";

    private static final Pattern PLACEHOLDER_PATTERN = Pattern.compile("\\$\\{([^\\}]+)\\}");

    private static final class LoadedConfig {
        final List<TransitSystem> systems;
        final Map<String, TransitSystem> byId;

        LoadedConfig(@NonNull final List<TransitSystem> systems) {
            this.systems = Collections.unmodifiableList(systems);
            final Map<String, TransitSystem> map = new LinkedHashMap<>();
            for (final TransitSystem system : systems) {
                map.put(system.getId(), system);
            }
            this.byId = Collections.unmodifiableMap(map);
        }
    }

    private static volatile LoadedConfig sLoadedConfig;

    private TransitSystemRepository() {
    }

    @NonNull
    public static List<TransitSystem> getSystems(@NonNull final Context context) {
        return getConfig(context).systems;
    }

    @Nullable
    public static TransitSystem findById(
            @NonNull final Context context,
            @NonNull final String id
    ) {
        return getConfig(context).byId.get(id);
    }

    @NonNull
    public static TransitSystem getById(
            @NonNull final Context context,
            @NonNull final String id
    ) {
        final TransitSystem system = findById(context, id);
        if (system == null) {
            throw new IllegalArgumentException("No such system: " + id);
        }
        return system;
    }

    public static boolean isKnownSystem(
            @NonNull final Context context,
            @NonNull final String id
    ) {
        return getConfig(context).byId.containsKey(id);
    }

    @NonNull
    private static LoadedConfig getConfig(@NonNull final Context context) {
        LoadedConfig config = sLoadedConfig;
        if (config == null) {
            synchronized (TransitSystemRepository.class) {
                config = sLoadedConfig;
                if (config == null) {
                    config = loadFromAssets(context.getApplicationContext());
                    sLoadedConfig = config;
                }
            }
        }
        return config;
    }

    @NonNull
    private static LoadedConfig loadFromAssets(@NonNull final Context appContext) {
        try {
            final String json = readAssetText(appContext, CONFIG_ASSET_PATH);
            final List<TransitSystem> systems = parseSystems(json, buildPlaceholderValues());
            return new LoadedConfig(systems);
        } catch (final IOException | JSONException e) {
            Log.e(TAG, "Failed to load transit systems from " + CONFIG_ASSET_PATH, e);
            throw new IllegalStateException("Failed to load transit systems configuration", e);
        }
    }

    @NonNull
    static List<TransitSystem> parseSystems(
            @NonNull final String json,
            @NonNull final Map<String, String> placeholders
    ) throws JSONException {
        final JSONObject root = new JSONObject(json);
        final JSONArray array = root.getJSONArray(KEY_SYSTEMS);
        final List<TransitSystem> systems = new ArrayList<>(array.length());

        for (int i = 0; i < array.length(); i++) {
            final JSONObject obj = array.getJSONObject(i);
            final String id = obj.optString(FIELD_ID, "").trim();
            final String name = obj.optString(FIELD_NAME, "").trim();
            if (id.isEmpty() || name.isEmpty()) {
                Log.w(TAG, "Skipping transit system entry at index " + i + " with missing id or name");
                continue;
            }
            final String city = obj.optString(FIELD_CITY, "").trim();
            final String assetPath = obj.optString(FIELD_ASSET_PATH, "").trim();
            final String staticUrl = resolveUrl(obj.optString(FIELD_STATIC_URL, "").trim(), placeholders);
            final String realtimeUrl = resolveUrl(obj.optString(FIELD_REALTIME_URL, "").trim(), placeholders);

            systems.add(new TransitSystem(name, id, city, assetPath, staticUrl, realtimeUrl));
        }

        return systems;
    }

    @NonNull
    private static Map<String, String> buildPlaceholderValues() {
        final Map<String, String> values = new HashMap<>();
        values.put("TMB_APP_ID", BuildConfig.TMB_APP_ID);
        values.put("TMB_APP_KEY", BuildConfig.TMB_APP_KEY);
        return values;
    }

    @NonNull
    private static String resolveUrl(
            @NonNull final String template,
            @NonNull final Map<String, String> placeholders
    ) {
        if (template.isEmpty()) {
            return "";
        }
        final Matcher matcher = PLACEHOLDER_PATTERN.matcher(template);
        final StringBuffer resolved = new StringBuffer();
        while (matcher.find()) {
            final String key = matcher.group(1);
            final String value = key != null ? placeholders.get(key) : null;
            if (value == null || value.isEmpty()) {
                return "";
            }
            matcher.appendReplacement(resolved, Matcher.quoteReplacement(Uri.encode(value)));
        }
        matcher.appendTail(resolved);
        return resolved.toString();
    }

    @NonNull
    private static String readAssetText(
            @NonNull final Context context,
            @NonNull final String assetPath
    ) throws IOException {
        try (InputStream input = context.getAssets().open(assetPath);
             ByteArrayOutputStream output = new ByteArrayOutputStream()) {
            final byte[] buffer = new byte[4096];
            int bytesRead;
            while ((bytesRead = input.read(buffer)) != -1) {
                output.write(buffer, 0, bytesRead);
            }
            return output.toString(StandardCharsets.UTF_8.name());
        }
    }
}
