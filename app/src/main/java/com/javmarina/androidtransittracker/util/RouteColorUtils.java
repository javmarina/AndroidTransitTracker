package com.javmarina.androidtransittracker.util;

import android.graphics.Color;
import android.text.TextUtils;

import androidx.annotation.ColorInt;
import androidx.annotation.Nullable;
import androidx.core.graphics.ColorUtils;

public final class RouteColorUtils {

    private static final double MIN_LARGE_TEXT_CONTRAST = 3.0;
    @ColorInt
    public static final int DEFAULT_ROUTE_BACKGROUND_COLOR = 0xFF424242;
    @ColorInt
    public static final int DEFAULT_ROUTE_TEXT_COLOR = Color.WHITE;

    private RouteColorUtils() {
    }

    @ColorInt
    public static int parseColor(@Nullable final String hexColor, @ColorInt final int fallbackColor) {
        if (TextUtils.isEmpty(hexColor)) {
            return fallbackColor;
        }
        try {
            final String normalized = hexColor.startsWith("#") ? hexColor : '#' + hexColor;
            return Color.parseColor(normalized);
        } catch (final IllegalArgumentException e) {
            return fallbackColor;
        }
    }

    @ColorInt
    public static int ensureAccessibleTextColor(
            @ColorInt final int preferredTextColor,
            @ColorInt final int backgroundColor
    ) {
        final int opaqueBg = ColorUtils.setAlphaComponent(backgroundColor, 255);
        final int opaquePreferred = ColorUtils.setAlphaComponent(preferredTextColor, 255);
        if (ColorUtils.calculateContrast(opaquePreferred, opaqueBg) >= MIN_LARGE_TEXT_CONTRAST) {
            return opaquePreferred;
        }
        final double contrastWithWhite = ColorUtils.calculateContrast(Color.WHITE, opaqueBg);
        final double contrastWithBlack = ColorUtils.calculateContrast(Color.BLACK, opaqueBg);
        return contrastWithWhite >= contrastWithBlack ? Color.WHITE : Color.BLACK;
    }
}
