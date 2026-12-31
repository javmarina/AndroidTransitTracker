package com.javmarina.androidtransittracker.adapter;

import android.content.Context;
import android.content.res.Resources;
import android.graphics.drawable.GradientDrawable;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.TextView;

import androidx.annotation.ColorInt;
import androidx.annotation.NonNull;
import androidx.core.content.ContextCompat;
import androidx.core.graphics.ColorUtils;
import androidx.core.view.ViewCompat;
import androidx.recyclerview.widget.DiffUtil;
import androidx.recyclerview.widget.ListAdapter;
import androidx.recyclerview.widget.RecyclerView;

import com.google.android.material.card.MaterialCardView;
import com.google.android.material.color.MaterialColors;
import com.javmarina.androidtransittracker.R;
import com.javmarina.androidtransittracker.model.ArrivalInfo;
import com.javmarina.androidtransittracker.util.RouteColorUtils;

import java.time.Instant;
import java.util.List;

public class ArrivalInfoAdapter extends ListAdapter<ArrivalInfo, ArrivalInfoAdapter.ViewHolder> {

    private static final Object PAYLOAD_TIME_UPDATE = new Object();
    private static final long URGENCY_IMMINENT_MAX_SECONDS = 3L * 60L;
    private static final long URGENCY_SOON_MAX_SECONDS = 8L * 60L;
    private static final float URGENCY_IMMINENT_SURFACE_BLEND = 0.12f;
    private static final float URGENCY_SOON_SURFACE_BLEND = 0.10f;
    private static final int URGENCY_IMMINENT_STROKE_ALPHA = 96;
    private static final int URGENCY_SOON_STROKE_ALPHA = 80;

    public static class ViewHolder extends RecyclerView.ViewHolder {
        private final MaterialCardView cardView;
        private final TextView routeTextView;
        private final TextView timeTextView;
        private final TextView nextTimesTextView;
        private final TextView stationNameTextView;
        private final TextView destinationTextView;
        private final ImageView liveImageView;
        private final GradientDrawable routeBadgeBackground;
        @ColorInt
        private final int baseCardColor;
        @ColorInt
        private final int baseTimeTextColor;
        @ColorInt
        private final int soonAccentColor;
        @ColorInt
        private final int soonTextColor;
        @ColorInt
        private final int imminentAccentColor;
        @ColorInt
        private final int imminentTextColor;
        private final int urgencyStrokeWidthPx;

        public ViewHolder(@NonNull final View view) {
            super(view);
            ViewCompat.setScreenReaderFocusable(view, true);
            cardView = view instanceof MaterialCardView ? (MaterialCardView) view : null;
            routeTextView = view.findViewById(R.id.routeTextView);
            timeTextView = view.findViewById(R.id.timeTextView);
            nextTimesTextView = view.findViewById(R.id.nextTimesTextView);
            stationNameTextView = view.findViewById(R.id.stationNameTextView);
            destinationTextView = view.findViewById(R.id.destinationTextView);
            liveImageView = view.findViewById(R.id.liveImageView);

            final Context context = view.getContext();
            baseCardColor = MaterialColors.getColor(
                    view,
                    com.google.android.material.R.attr.colorSurfaceContainer
            );
            baseTimeTextColor = MaterialColors.getColor(
                    view,
                    com.google.android.material.R.attr.colorOnSurface
            );
            soonAccentColor = ContextCompat.getColor(context, R.color.urgency_soon_accent);
            soonTextColor = ContextCompat.getColor(context, R.color.urgency_soon_text);
            imminentAccentColor = ContextCompat.getColor(context, R.color.urgency_imminent_accent);
            imminentTextColor = ContextCompat.getColor(context, R.color.urgency_imminent_text);
            urgencyStrokeWidthPx = Math.max(
                    1,
                    Math.round(view.getResources().getDisplayMetrics().density)
            );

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

        public TextView getNextTimesTextView() {
            return nextTimesTextView;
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

        final int bgColor = RouteColorUtils.parseColor(
                arrivalInfo.getRoute().getColor(),
                RouteColorUtils.DEFAULT_ROUTE_BACKGROUND_COLOR
        );
        final int rawTextColor = RouteColorUtils.parseColor(
                arrivalInfo.getRoute().getTextColor(),
                RouteColorUtils.DEFAULT_ROUTE_TEXT_COLOR
        );
        final int accessibleTextColor = RouteColorUtils.ensureAccessibleTextColor(rawTextColor, bgColor);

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

        final String rightText;
        String spokenDescription;
        final String routeName = arrivalInfo.getRoute().getDisplayName();
        final String stationName = arrivalInfo.getStation().getName();
        final String destinationName = arrivalInfo.getDestinationName();

        if (remainingTimeInSeconds <= 0) {
            rightText = context.getString(R.string.status_departed);
            spokenDescription = context.getString(
                    arrivalInfo.isLive() ? R.string.a11y_arrival_departed_live : R.string.a11y_arrival_departed,
                    routeName,
                    stationName,
                    destinationName
            );
        } else {
            rightText = formatShortRemainingTime(context, remainingTimeInSeconds);
            final String spokenTime = formatSpokenRemainingTime(context, res, remainingTimeInSeconds);
            spokenDescription = context.getString(
                    arrivalInfo.isLive() ? R.string.a11y_arrival_in_live : R.string.a11y_arrival_in,
                    routeName,
                    stationName,
                    destinationName,
                    spokenTime
            );
        }

        viewHolder.getTimeTextView().setText(rightText);
        applyUrgencyStyling(viewHolder, remainingTimeInSeconds);

        final List<ArrivalInfo.UpcomingTime> nextArrivals = arrivalInfo.getNextArrivals();
        final TextView nextTimesView = viewHolder.getNextTimesTextView();
        if (nextArrivals.isEmpty()) {
            nextTimesView.setVisibility(View.GONE);
            nextTimesView.setText("");
        } else {
            final String separator = context.getString(R.string.next_arrivals_separator);
            final StringBuilder visualBuilder = new StringBuilder();
            final StringBuilder spokenBuilder = new StringBuilder();
            for (final ArrivalInfo.UpcomingTime next : nextArrivals) {
                final long nextRemainingSeconds = next.getArrivalTime() - currentTimeInSeconds;
                if (nextRemainingSeconds <= 0) {
                    continue;
                }
                if (visualBuilder.length() > 0) {
                    visualBuilder.append(separator);
                    spokenBuilder.append(", ");
                }
                visualBuilder.append(formatShortRemainingTime(context, nextRemainingSeconds));
                spokenBuilder.append(formatSpokenRemainingTime(context, res, nextRemainingSeconds));
            }
            if (visualBuilder.length() > 0) {
                nextTimesView.setText(visualBuilder.toString());
                nextTimesView.setVisibility(View.VISIBLE);
                spokenDescription = context.getString(
                        R.string.a11y_next_arrivals,
                        spokenDescription,
                        spokenBuilder.toString()
                );
            } else {
                nextTimesView.setVisibility(View.GONE);
                nextTimesView.setText("");
            }
        }

        viewHolder.itemView.setContentDescription(spokenDescription);
    }

    @NonNull
    private static String formatShortRemainingTime(
            @NonNull final Context context,
            final long remainingSeconds
    ) {
        if (remainingSeconds < 60) {
            return context.getString(R.string.time_less_than_minute);
        }
        final long remainingMinutes = remainingSeconds / 60;
        if (remainingMinutes > 60) {
            final int hours = (int) (remainingMinutes / 60);
            final int minutes = (int) (remainingMinutes % 60);
            return context.getString(R.string.time_hours_minutes, hours, minutes);
        }
        return context.getString(R.string.time_minutes, (int) remainingMinutes);
    }

    @NonNull
    private static String formatSpokenRemainingTime(
            @NonNull final Context context,
            @NonNull final Resources res,
            final long remainingSeconds
    ) {
        if (remainingSeconds < 60) {
            return context.getString(R.string.a11y_less_than_minute);
        }
        final long remainingMinutes = remainingSeconds / 60;
        if (remainingMinutes > 60) {
            final int hours = (int) (remainingMinutes / 60);
            final int minutes = (int) (remainingMinutes % 60);
            final String hoursSpoken = res.getQuantityString(R.plurals.a11y_hours, hours, hours);
            if (minutes > 0) {
                final String minutesSpoken = res.getQuantityString(R.plurals.a11y_minutes, minutes, minutes);
                return context.getString(R.string.a11y_hours_and_minutes, hoursSpoken, minutesSpoken);
            }
            return hoursSpoken;
        }
        final int minutes = (int) remainingMinutes;
        return res.getQuantityString(R.plurals.a11y_minutes, minutes, minutes);
    }

    private static void applyUrgencyStyling(
            @NonNull final ArrivalInfoAdapter.ViewHolder viewHolder,
            final long remainingSeconds
    ) {
        final int cardColor;
        final int timeColor;
        final int strokeColor;
        final int strokeWidth;

        if (remainingSeconds <= URGENCY_IMMINENT_MAX_SECONDS) {
            cardColor = ColorUtils.blendARGB(
                    viewHolder.baseCardColor,
                    viewHolder.imminentAccentColor,
                    URGENCY_IMMINENT_SURFACE_BLEND
            );
            timeColor = viewHolder.imminentTextColor;
            strokeColor = ColorUtils.setAlphaComponent(
                    viewHolder.imminentAccentColor,
                    URGENCY_IMMINENT_STROKE_ALPHA
            );
            strokeWidth = viewHolder.urgencyStrokeWidthPx;
        } else if (remainingSeconds <= URGENCY_SOON_MAX_SECONDS) {
            cardColor = ColorUtils.blendARGB(
                    viewHolder.baseCardColor,
                    viewHolder.soonAccentColor,
                    URGENCY_SOON_SURFACE_BLEND
            );
            timeColor = viewHolder.soonTextColor;
            strokeColor = ColorUtils.setAlphaComponent(
                    viewHolder.soonAccentColor,
                    URGENCY_SOON_STROKE_ALPHA
            );
            strokeWidth = viewHolder.urgencyStrokeWidthPx;
        } else {
            cardColor = viewHolder.baseCardColor;
            timeColor = viewHolder.baseTimeTextColor;
            strokeColor = 0;
            strokeWidth = 0;
        }

        if (viewHolder.cardView != null) {
            viewHolder.cardView.setCardBackgroundColor(cardColor);
            viewHolder.cardView.setStrokeWidth(strokeWidth);
            if (strokeWidth > 0) {
                viewHolder.cardView.setStrokeColor(strokeColor);
            }
        }
        viewHolder.getTimeTextView().setTextColor(timeColor);
    }
}
