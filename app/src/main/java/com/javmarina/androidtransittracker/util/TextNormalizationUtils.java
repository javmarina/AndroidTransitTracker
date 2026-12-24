package com.javmarina.androidtransittracker.util;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.text.Normalizer;
import java.util.Locale;
import java.util.regex.Pattern;

public final class TextNormalizationUtils {

    private static final Pattern DIACRITICS_PATTERN = Pattern.compile("\\p{M}+");

    private TextNormalizationUtils() {
    }

    /**
     * Normalizes text for case- and accent-insensitive matching (e.g. "Málaga" -> "malaga").
     */
    @NonNull
    public static String normalizeForSearch(@Nullable final String input) {
        if (input == null || input.isEmpty()) {
            return "";
        }
        final String decomposed = Normalizer.normalize(input, Normalizer.Form.NFD);
        return DIACRITICS_PATTERN.matcher(decomposed)
                .replaceAll("")
                .toLowerCase(Locale.ROOT);
    }
}
