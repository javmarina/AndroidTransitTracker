package com.javmarina.androidtransittracker.adapter;

import android.graphics.drawable.GradientDrawable;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.recyclerview.widget.DiffUtil;
import androidx.recyclerview.widget.ListAdapter;
import androidx.recyclerview.widget.RecyclerView;

import com.javmarina.androidtransittracker.R;
import com.javmarina.androidtransittracker.util.RouteColorUtils;

import java.util.Objects;

public class PickerOptionAdapter extends ListAdapter<PickerOptionAdapter.Option, PickerOptionAdapter.ViewHolder> {

    public static final class Option {
        @NonNull
        private final String id;
        @Nullable
        private final String badgeText;
        @Nullable
        private final String badgeBgHex;
        @Nullable
        private final String badgeTextHex;
        @NonNull
        private final String primaryText;
        @Nullable
        private final String secondaryText;

        public Option(
                @NonNull final String id,
                @Nullable final String badgeText,
                @Nullable final String badgeBgHex,
                @Nullable final String badgeTextHex,
                @NonNull final String primaryText,
                @Nullable final String secondaryText
        ) {
            this.id = id;
            this.badgeText = badgeText;
            this.badgeBgHex = badgeBgHex;
            this.badgeTextHex = badgeTextHex;
            this.primaryText = primaryText;
            this.secondaryText = secondaryText;
        }

        @NonNull
        public String getId() {
            return id;
        }

        @Nullable
        public String getBadgeText() {
            return badgeText;
        }

        @NonNull
        public String getPrimaryText() {
            return primaryText;
        }

        @Override
        public boolean equals(final Object o) {
            if (this == o) return true;
            if (o == null || getClass() != o.getClass()) return false;
            final Option option = (Option) o;
            return id.equals(option.id)
                    && Objects.equals(badgeText, option.badgeText)
                    && Objects.equals(badgeBgHex, option.badgeBgHex)
                    && Objects.equals(badgeTextHex, option.badgeTextHex)
                    && primaryText.equals(option.primaryText)
                    && Objects.equals(secondaryText, option.secondaryText);
        }

        @Override
        public int hashCode() {
            return Objects.hash(id, badgeText, badgeBgHex, badgeTextHex, primaryText, secondaryText);
        }
    }

    public interface OnOptionClickListener {
        void onOptionClick(@NonNull Option option);
    }

    @NonNull
    private final OnOptionClickListener mClickListener;

    public PickerOptionAdapter(@NonNull final OnOptionClickListener clickListener) {
        super(DIFF_CALLBACK);
        mClickListener = clickListener;
    }

    private static final DiffUtil.ItemCallback<Option> DIFF_CALLBACK = new DiffUtil.ItemCallback<>() {
        @Override
        public boolean areItemsTheSame(@NonNull final Option oldItem, @NonNull final Option newItem) {
            return oldItem.id.equals(newItem.id);
        }

        @Override
        public boolean areContentsTheSame(@NonNull final Option oldItem, @NonNull final Option newItem) {
            return oldItem.equals(newItem);
        }
    };

    static final class ViewHolder extends RecyclerView.ViewHolder {
        private final TextView badgeText;
        private final TextView primaryText;
        private final TextView secondaryText;
        private final GradientDrawable badgeBackground;

        ViewHolder(@NonNull final View itemView) {
            super(itemView);
            badgeText = itemView.findViewById(R.id.optionBadgeText);
            primaryText = itemView.findViewById(R.id.optionPrimaryText);
            secondaryText = itemView.findViewById(R.id.optionSecondaryText);

            badgeBackground = new GradientDrawable();
            badgeBackground.setShape(GradientDrawable.RECTANGLE);
            badgeBackground.setCornerRadius(8f * itemView.getResources().getDisplayMetrics().density);
            badgeText.setBackground(badgeBackground);
        }
    }

    @NonNull
    @Override
    public ViewHolder onCreateViewHolder(@NonNull final ViewGroup parent, final int viewType) {
        final View view = LayoutInflater.from(parent.getContext())
                .inflate(R.layout.item_picker_option, parent, false);
        return new ViewHolder(view);
    }

    @Override
    public void onBindViewHolder(@NonNull final ViewHolder holder, final int position) {
        final Option option = getItem(position);

        if (option.badgeText != null && !option.badgeText.isEmpty()) {
            holder.badgeText.setVisibility(View.VISIBLE);
            holder.badgeText.setText(option.badgeText);
            final int bgColor = RouteColorUtils.parseColor(
                    option.badgeBgHex,
                    RouteColorUtils.DEFAULT_ROUTE_BACKGROUND_COLOR
            );
            final int rawTextColor = RouteColorUtils.parseColor(
                    option.badgeTextHex,
                    RouteColorUtils.DEFAULT_ROUTE_TEXT_COLOR
            );
            holder.badgeBackground.setColor(bgColor);
            holder.badgeText.setTextColor(RouteColorUtils.ensureAccessibleTextColor(rawTextColor, bgColor));
        } else {
            holder.badgeText.setVisibility(View.GONE);
        }

        holder.primaryText.setText(option.primaryText);
        if (option.secondaryText != null && !option.secondaryText.isEmpty()) {
            holder.secondaryText.setVisibility(View.VISIBLE);
            holder.secondaryText.setText(option.secondaryText);
        } else {
            holder.secondaryText.setVisibility(View.GONE);
        }

        holder.itemView.setOnClickListener(v -> mClickListener.onOptionClick(option));
    }
}
