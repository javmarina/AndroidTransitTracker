package com.javmarina.androidtransittracker.adapter;

import android.content.Context;
import android.graphics.drawable.GradientDrawable;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.DiffUtil;
import androidx.recyclerview.widget.ListAdapter;
import androidx.recyclerview.widget.RecyclerView;

import com.google.android.material.button.MaterialButton;
import com.javmarina.androidtransittracker.R;
import com.javmarina.androidtransittracker.data.TransitSystemRepository;
import com.javmarina.androidtransittracker.model.Filter;
import com.javmarina.androidtransittracker.model.TransitSystem;
import com.javmarina.androidtransittracker.util.RouteColorUtils;

import java.util.Objects;

public class TrackedFilterAdapter extends ListAdapter<Filter, TrackedFilterAdapter.ViewHolder> {

    public interface OnRemoveClickListener {
        void onRemoveClick(@NonNull Filter filter);
    }

    @NonNull
    private final OnRemoveClickListener mRemoveClickListener;

    public TrackedFilterAdapter(@NonNull final OnRemoveClickListener removeClickListener) {
        super(DIFF_CALLBACK);
        mRemoveClickListener = removeClickListener;
    }

    private static final DiffUtil.ItemCallback<Filter> DIFF_CALLBACK = new DiffUtil.ItemCallback<>() {
        @Override
        public boolean areItemsTheSame(@NonNull final Filter oldItem, @NonNull final Filter newItem) {
            return oldItem.equals(newItem);
        }

        @Override
        public boolean areContentsTheSame(@NonNull final Filter oldItem, @NonNull final Filter newItem) {
            return oldItem.equals(newItem)
                    && oldItem.getStationName().equals(newItem.getStationName())
                    && oldItem.getRouteDisplayName().equals(newItem.getRouteDisplayName())
                    && oldItem.getDirectionName().equals(newItem.getDirectionName())
                    && Objects.equals(oldItem.getRouteColor(), newItem.getRouteColor())
                    && Objects.equals(oldItem.getRouteTextColor(), newItem.getRouteTextColor());
        }
    };

    static final class ViewHolder extends RecyclerView.ViewHolder {
        private final TextView routeBadge;
        private final TextView stationText;
        private final TextView subtitleText;
        private final MaterialButton removeButton;
        private final GradientDrawable badgeBackground;

        ViewHolder(@NonNull final View itemView) {
            super(itemView);
            routeBadge = itemView.findViewById(R.id.filterRouteBadge);
            stationText = itemView.findViewById(R.id.filterStationText);
            subtitleText = itemView.findViewById(R.id.filterSubtitleText);
            removeButton = itemView.findViewById(R.id.removeFilterButton);

            badgeBackground = new GradientDrawable();
            badgeBackground.setShape(GradientDrawable.RECTANGLE);
            badgeBackground.setCornerRadius(10f * itemView.getResources().getDisplayMetrics().density);
            routeBadge.setBackground(badgeBackground);
        }
    }

    @NonNull
    @Override
    public ViewHolder onCreateViewHolder(@NonNull final ViewGroup parent, final int viewType) {
        final View view = LayoutInflater.from(parent.getContext())
                .inflate(R.layout.item_tracked_filter, parent, false);
        return new ViewHolder(view);
    }

    @Override
    public void onBindViewHolder(@NonNull final ViewHolder holder, final int position) {
        final Filter filter = getItem(position);
        final Context context = holder.itemView.getContext();

        holder.routeBadge.setText(filter.getRouteDisplayName());
        final int bgColor = RouteColorUtils.parseColor(
                filter.getRouteColor(),
                RouteColorUtils.DEFAULT_ROUTE_BACKGROUND_COLOR
        );
        final int rawTextColor = RouteColorUtils.parseColor(
                filter.getRouteTextColor(),
                RouteColorUtils.DEFAULT_ROUTE_TEXT_COLOR
        );
        holder.badgeBackground.setColor(bgColor);
        holder.routeBadge.setTextColor(RouteColorUtils.ensureAccessibleTextColor(rawTextColor, bgColor));

        holder.stationText.setText(filter.getStationName());
        final TransitSystem transitSystem = TransitSystemRepository.findById(context, filter.getSystem());
        final String systemDisplay = transitSystem != null ? transitSystem.getName() : filter.getSystem();
        holder.subtitleText.setText(
                context.getString(R.string.filter_subtitle, systemDisplay, filter.getDirectionName())
        );

        holder.removeButton.setContentDescription(
                context.getString(R.string.remove_station, filter.getRouteDisplayName(), filter.getStationName())
        );
        holder.removeButton.setOnClickListener(v -> mRemoveClickListener.onRemoveClick(filter));
    }
}
