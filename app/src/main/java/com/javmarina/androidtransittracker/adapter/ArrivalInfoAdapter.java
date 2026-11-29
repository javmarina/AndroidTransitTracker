package com.javmarina.androidtransittracker.adapter;

import android.content.Context;
import android.content.res.Resources;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.text.TextUtils;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.TextView;

import androidx.annotation.ColorInt;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.graphics.ColorUtils;
import androidx.core.view.ViewCompat;
import androidx.recyclerview.widget.DiffUtil;
import androidx.recyclerview.widget.ListAdapter;
import androidx.recyclerview.widget.RecyclerView;

import com.javmarina.androidtransittracker.R;
import com.javmarina.androidtransittracker.model.ArrivalInfo;

import java.time.Instant;
import java.util.List;

public class ArrivalInfoAdapter extends ListAdapter<ArrivalInfo, ArrivalInfoAdapter.ViewHolder> {

    private static final Object PAYLOAD_TIME_UPDATE = new Object();
    private static final double MIN_LARGE_TEXT_CONTRAST = 3.0;
    @ColorInt
    private static final int DEFAULT_ROUTE_BACKGROUND_COLOR = 0xFF424242;
    @ColorInt
    private static final int DEFAULT_ROUTE_TEXT_COLOR = Color.WHITE;

    public static class ViewHolder extends RecyclerView.ViewHolder {
        private final TextView routeTextView;
        private final TextView timeTextView;
        private final TextView stationNameTextView;
        private final TextView destinationTextView;
        private final ImageView liveImageView;
        private final GradientDrawable routeBadgeBackground;

        public ViewHolder(@NonNull final View view) {
            super(view);
            ViewCompat.setScreenReaderFocusable(view, true);
            routeTextView = view.findViewById(R.id.routeTextView);
            timeTextView = view.findViewById(R.id.timeTextView);
            stationNameTextView = view.findViewById(R.id.stationNameTextView);
            destinationTextView = view.findViewById(R.id.destinationTextView);
            liveImageView = view.findViewById(R.id.liveImageView);

            routeBadgeBackground = new GradientDrawable();
            routeBadgeBackground.setShape(GradientDrawable.RECTANGLE);
            routeBadgeBackground.setCornerRadius(
                    view.getResources().getDimension(R.dimen.route_badge_corner_radius)
            );
            routeTextView.setBackground(routeBadgeBackground);
        }

        public TextView getRouteTextView() {
            return routeTextView;
        }

        public TextView getTimeTextView() {
            return timeTextView;
        }

        public TextView getStationNameTextView() {
            return stationNameTextView;
        }

        public TextView getDestinationTextView() {
            return destinationTextView;
        }

        public ImageView getLiveImageView() {
            return liveImageView;
        }

        public GradientDrawable getRouteBadgeBackground() {
            return routeBadgeBackground;
        }
    }

    public ArrivalInfoAdapter() {
        super(DIFF_CALLBACK);
    }

    public void refreshRemainingTimes() {
        final int count = getItemCount();
        if (count > 0) {
            notifyItemRangeChanged(0, count, PAYLOAD_TIME_UPDATE);
        }
    }

    private static final DiffUtil.ItemCallback<ArrivalInfo> DIFF_CALLBACK = new DiffUtil.ItemCallback<>() {
        @Override
        public boolean areItemsTheSame(@NonNull final ArrivalInfo oldItem, @NonNull final ArrivalInfo newItem) {
            return oldItem.getRoute().getRouteId().equals(newItem.getRoute().getRouteId()) &&
                    oldItem.getStation().getStopId().equals(newItem.getStation().getStopId()) &&
                    oldItem.getDestinationKey().equals(newItem.getDestinationKey());
        }

        @Override
        public boolean areContentsTheSame(@NonNull final ArrivalInfo oldItem, @NonNull final ArrivalInfo newItem) {
            return oldItem.equals(newItem);
        }
    };

    @NonNull
    @Override
    public ArrivalInfoAdapter.ViewHolder onCreateViewHolder(@NonNull final ViewGroup viewGroup, final int viewType) {
        final View view = LayoutInflater.from(viewGroup.getContext())
                .inflate(R.layout.list_item, viewGroup, false);

        return new ArrivalInfoAdapter.ViewHolder(view);
    }

    @Override
    public void onBindViewHolder(
            @NonNull final ArrivalInfoAdapter.ViewHolder viewHolder,
            final int position,
            @NonNull final List<Object> payloads
    ) {
        if (!payloads.isEmpty() && payloads.contains(PAYLOAD_TIME_UPDATE)) {
            bindRemainingTimeAndA11y(viewHolder, getItem(position));
            return;
        }
        super.onBindViewHolder(viewHolder, position, payloads);
    }

    @Override
    public void onBindViewHolder(@NonNull final ArrivalInfoAdapter.ViewHolder viewHolder, final int position) {
        final Context context = viewHolder.itemView.getContext();
        final ArrivalInfo arrivalInfo = getItem(position);
        viewHolder.getRouteTextView().setText(arrivalInfo.getRoute().getDisplayName());
        viewHolder.getStationNameTextView().setText(arrivalInfo.getStation().getName());
        viewHolder.getDestinationTextView().setText(
                context.getString(R.string.direction_station, arrivalInfo.getDestinationName())
        );

        viewHolder.getLiveImageView().setVisibility(arrivalInfo.isLive() ? View.VISIBLE : View.GONE);

        final int bgColor = parseRouteColor(arrivalInfo.getRoute().getColor(), DEFAULT_ROUTE_BACKGROUND_COLOR);
        final int rawTextColor = parseRouteColor(arrivalInfo.getRoute().getTextColor(), DEFAULT_ROUTE_TEXT_COLOR);
        final int accessibleTextColor = ensureAccessibleTextColor(rawTextColor, bgColor);

        viewHolder.getRouteBadgeBackground().setColor(bgColor);
        viewHolder.getRouteTextView().setTextColor(accessibleTextColor);

        bindRemainingTimeAndA11y(viewHolder, arrivalInfo);
    }

    private static void bindRemainingTimeAndA11y(
            @NonNull final ArrivalInfoAdapter.ViewHolder viewHolder,
            @NonNull final ArrivalInfo arrivalInfo
    ) {
        final Context context = viewHolder.itemView.getContext();
        final Resources res = context.getResources();
        final long currentTimeInSeconds = Instant.now().getEpochSecond();
        final long remainingTimeInSeconds = arrivalInfo.getArrivalTime() - currentTimeInSeconds;
        final long remainingTimeInMinutes = remainingTimeInSeconds / 60;

        final String rightText;
        final String spokenDescription;
        final String routeName = arrivalInfo.getRoute().getDisplayName();
        final String stationName = arrivalInfo.getStation().getName();
        final String destinationName = arrivalInfo.getDestinationName();

        if (remainingTimeInMinutes <= 0) {
            rightText = context.getString(R.string.status_departed);
            spokenDescription = context.getString(
                    arrivalInfo.isLive() ? R.string.a11y_arrival_departed_live : R.string.a11y_arrival_departed,
                    routeName,
                    stationName,
                    destinationName
            );
        } else {
            final String spokenTime;
            if (remainingTimeInMinutes > 60) {
                final int hours = (int) (remainingTimeInMinutes / 60);
                final int minutes = (int) (remainingTimeInMinutes % 60);
                rightText = context.getString(R.string.time_hours_minutes, hours, minutes);
                final String hoursSpoken = res.getQuantityString(R.plurals.a11y_hours, hours, hours);
                if (minutes > 0) {
                    final String minutesSpoken = res.getQuantityString(R.plurals.a11y_minutes, minutes, minutes);
                    spokenTime = context.getString(R.string.a11y_hours_and_minutes, hoursSpoken, minutesSpoken);
                } else {
                    spokenTime = hoursSpoken;
                }
            } else {
                final int minutes = (int) remainingTimeInMinutes;
                rightText = context.getString(R.string.time_minutes, minutes);
                spokenTime = res.getQuantityString(R.plurals.a11y_minutes, minutes, minutes);
            }
            spokenDescription = context.getString(
                    arrivalInfo.isLive() ? R.string.a11y_arrival_in_live : R.string.a11y_arrival_in,
                    routeName,
                    stationName,
                    destinationName,
                    spokenTime
            );
        }

        viewHolder.getTimeTextView().setText(rightText);
        viewHolder.itemView.setContentDescription(spokenDescription);
    }

    @ColorInt
    private static int parseRouteColor(@Nullable final String hexColor, @ColorInt final int fallbackColor) {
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
    private static int ensureAccessibleTextColor(@ColorInt final int preferredTextColor, @ColorInt final int backgroundColor) {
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
