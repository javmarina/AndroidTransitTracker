package com.javmarina.androidtransittracker.data;

import android.content.Context;

import com.conveyal.gtfs.GTFSFeed;
import com.javmarina.androidtransittracker.model.TransitSystem;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.HashMap;
import java.util.Map;


public class GtfsDataRepository {

    private static final Map<String, GTFSFeed> gtfsFeedMap = new HashMap<>();

    public static GTFSFeed getGtfsFeed(final Context context, final TransitSystem transitSystem) {
        if (!gtfsFeedMap.containsKey(transitSystem.getId())) {
            loadGtfsData(context, transitSystem);
        }
        return gtfsFeedMap.get(transitSystem.getId());
    }

    private static void loadGtfsData(final Context context, final TransitSystem transitSystem) {
        final File gtfsFile = new File(context.getCacheDir(), transitSystem.getPath());
        if (!gtfsFile.exists()) {
            copyGtfsFromAssets(context, transitSystem.getPath(), gtfsFile);
        }

        try {
            final GTFSFeed feed = GTFSFeed.fromFile(gtfsFile.getAbsolutePath());
            gtfsFeedMap.put(transitSystem.getId(), feed);
        } catch (RuntimeException e) {
            e.printStackTrace();
        }
    }

    private static void copyGtfsFromAssets(final Context context, final String fileName, final File gtfsFile) {
        try (final InputStream in = context.getAssets().open(fileName);
             final OutputStream out = new FileOutputStream(gtfsFile)) {
            copyStream(in, out);
        } catch (IOException e) {
            e.printStackTrace();
        }
    }

    private static void copyStream(final InputStream in, final OutputStream out) throws IOException {
        final byte[] buffer = new byte[1024];
        int read;
        while ((read = in.read(buffer)) != -1) {
            out.write(buffer, 0, read);
        }
    }
}
