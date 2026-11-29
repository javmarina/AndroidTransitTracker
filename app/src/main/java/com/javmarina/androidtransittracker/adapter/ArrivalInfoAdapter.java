package com.javmarina.androidtransittracker.adapter;

import android.content.Context;
import android.graphics.Color;
import android.text.TextUtils;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.TextView;

import androidx.annotation.ColorInt;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.recyclerview.widget.DiffUtil;
import androidx.recyclerview.widget.ListAdapter;
import androidx.recyclerview.widget.RecyclerView;

import com.javmarina.androidtransittracker.R;
import com.javmarina.androidtransittracker.model.ArrivalInfo;

import java.time.Instant;
import java.util.List;

public class ArrivalInfoAdapter extends ListAdapter<ArrivalInfo, ArrivalInfoAdapter.ViewHolder> {

    private static final Object PAYLOAD_TIME_UPDATE = new Object();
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

        public ViewHolder(final View view) {
            super(view);
            routeTextView = view.findViewById(R.id.routeTextView);
            timeTextView = view.findViewById(R.id.timeTextView);
            stationNameTextView = view.findViewById(R.id.stationNameTextView);
            destinationTextView = view.findViewById(R.id.destinationTextView);
            liveImageView = view.findViewById(R.id.liveImageView);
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
            bindRemainingTime(viewHolder, getItem(position));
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

        viewHolder.getRouteTextView().setTextColor(
                parseRouteColor(arrivalInfo.getRoute().getTextColor(), DEFAULT_ROUTE_TEXT_COLOR)
        );
        viewHolder.getRouteTextView().setBackgroundColor(
                parseRouteColor(arrivalInfo.getRoute().getColor(), DEFAULT_ROUTE_BACKGROUND_COLOR)
        );

        bindRemainingTime(viewHolder, arrivalInfo);
    }

    private static void bindRemainingTime(
            @NonNull final ArrivalInfoAdapter.ViewHolder viewHolder,
            @NonNull final ArrivalInfo arrivalInfo
    ) {
        final Context context = viewHolder.itemView.getContext();
        final long currentTimeInSeconds = Instant.now().getEpochSecond();
        final long remainingTimeInSeconds = arrivalInfo.getArrivalTime() - currentTimeInSeconds;
        final long remainingTimeInMinutes = remainingTimeInSeconds / 60;

        final String rightText;
        if (remainingTimeInMinutes <= 0) {
            rightText = context.getString(R.string.status_departed);
        } else if (remainingTimeInMinutes > 60) {
            final long hours = remainingTimeInMinutes / 60;
            final long minutes = remainingTimeInMinutes % 60;
            rightText = context.getString(R.string.time_hours_minutes, hours, minutes);
        } else {
            rightText = context.getString(R.string.time_minutes, (int) remainingTimeInMinutes);
        }
        viewHolder.getTimeTextView().setText(rightText);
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
}
