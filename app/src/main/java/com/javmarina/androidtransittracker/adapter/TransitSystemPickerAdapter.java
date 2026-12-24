package com.javmarina.androidtransittracker.adapter;

import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.TextView;

import androidx.annotation.ColorInt;
import androidx.annotation.NonNull;
import androidx.recyclerview.widget.DiffUtil;
import androidx.recyclerview.widget.ListAdapter;
import androidx.recyclerview.widget.RecyclerView;

import com.google.android.material.card.MaterialCardView;
import com.google.android.material.checkbox.MaterialCheckBox;
import com.google.android.material.color.MaterialColors;
import com.javmarina.androidtransittracker.R;
import com.javmarina.androidtransittracker.model.TransitSystem;

public class TransitSystemPickerAdapter
        extends ListAdapter<TransitSystemPickerAdapter.Item, TransitSystemPickerAdapter.ViewHolder> {

    public static final class Item {
        @NonNull
        private final TransitSystem system;
        private final boolean selected;

        public Item(@NonNull final TransitSystem system, final boolean selected) {
            this.system = system;
            this.selected = selected;
        }

        @NonNull
        public TransitSystem getSystem() {
            return system;
        }

        public boolean isSelected() {
            return selected;
        }
    }

    public interface OnToggleListener {
        void onToggle(@NonNull TransitSystem system);
    }

    @NonNull
    private final OnToggleListener mToggleListener;

    public TransitSystemPickerAdapter(@NonNull final OnToggleListener toggleListener) {
        super(DIFF_CALLBACK);
        mToggleListener = toggleListener;
    }

    private static final DiffUtil.ItemCallback<Item> DIFF_CALLBACK = new DiffUtil.ItemCallback<>() {
        @Override
        public boolean areItemsTheSame(@NonNull final Item oldItem, @NonNull final Item newItem) {
            return oldItem.getSystem().getId().equals(newItem.getSystem().getId());
        }

        @Override
        public boolean areContentsTheSame(@NonNull final Item oldItem, @NonNull final Item newItem) {
            return oldItem.isSelected() == newItem.isSelected()
                    && oldItem.getSystem().equals(newItem.getSystem());
        }
    };

    static final class ViewHolder extends RecyclerView.ViewHolder {
        private final MaterialCardView cardView;
        private final TextView nameText;
        private final TextView cityText;
        private final ImageView liveIcon;
        private final MaterialCheckBox checkBox;
        @ColorInt
        private final int colorOnSurface;
        @ColorInt
        private final int colorOnSurfaceVariant;
        @ColorInt
        private final int colorOnSecondaryContainer;
        private final int strokeWidthUncheckedPx;
        private final int strokeWidthCheckedPx;

        ViewHolder(@NonNull final View itemView) {
            super(itemView);
            cardView = (MaterialCardView) itemView;
            nameText = itemView.findViewById(R.id.systemNameText);
            cityText = itemView.findViewById(R.id.systemCityText);
            liveIcon = itemView.findViewById(R.id.systemLiveIcon);
            checkBox = itemView.findViewById(R.id.systemCheckBox);

            colorOnSurface = MaterialColors.getColor(
                    itemView,
                    com.google.android.material.R.attr.colorOnSurface
            );
            colorOnSurfaceVariant = MaterialColors.getColor(
                    itemView,
                    com.google.android.material.R.attr.colorOnSurfaceVariant
            );
            colorOnSecondaryContainer = MaterialColors.getColor(
                    itemView,
                    com.google.android.material.R.attr.colorOnSecondaryContainer
            );
            final float density = itemView.getResources().getDisplayMetrics().density;
            strokeWidthUncheckedPx = Math.max(1, Math.round(density));
            strokeWidthCheckedPx = Math.max(2, Math.round(2f * density));
        }
    }

    @NonNull
    @Override
    public ViewHolder onCreateViewHolder(@NonNull final ViewGroup parent, final int viewType) {
        final View view = LayoutInflater.from(parent.getContext())
                .inflate(R.layout.item_transit_system_option, parent, false);
        return new ViewHolder(view);
    }

    @Override
    public void onBindViewHolder(@NonNull final ViewHolder holder, final int position) {
        final Item item = getItem(position);
        final TransitSystem system = item.getSystem();
        final boolean selected = item.isSelected();

        holder.cardView.setChecked(selected);
        holder.cardView.setStrokeWidth(
                selected ? holder.strokeWidthCheckedPx : holder.strokeWidthUncheckedPx
        );
        holder.nameText.setText(system.getName());
        holder.nameText.setTextColor(
                selected ? holder.colorOnSecondaryContainer : holder.colorOnSurface
        );

        if (!system.getCity().isEmpty()) {
            holder.cityText.setText(system.getCity());
            holder.cityText.setTextColor(
                    selected ? holder.colorOnSecondaryContainer : holder.colorOnSurfaceVariant
            );
            holder.cityText.setVisibility(View.VISIBLE);
        } else {
            holder.cityText.setVisibility(View.GONE);
        }

        holder.liveIcon.setVisibility(system.getRealtimeUrl().isEmpty() ? View.GONE : View.VISIBLE);
        holder.checkBox.setChecked(selected);
        holder.itemView.setOnClickListener(v -> mToggleListener.onToggle(system));
    }
}
