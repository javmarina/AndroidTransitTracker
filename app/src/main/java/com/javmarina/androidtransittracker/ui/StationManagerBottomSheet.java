package com.javmarina.androidtransittracker.ui;

import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.lifecycle.ViewModelProvider;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.google.android.material.bottomsheet.BottomSheetDialogFragment;
import com.google.android.material.button.MaterialButton;
import com.google.android.material.snackbar.Snackbar;
import com.javmarina.androidtransittracker.R;
import com.javmarina.androidtransittracker.TransitViewModel;
import com.javmarina.androidtransittracker.adapter.TrackedFilterAdapter;
import com.javmarina.androidtransittracker.model.Filter;

public class StationManagerBottomSheet extends BottomSheetDialogFragment {

    public static final String TAG = "StationManagerBottomSheet";

    private TransitViewModel mViewModel;
    private TrackedFilterAdapter mAdapter;

    @Nullable
    @Override
    public View onCreateView(
            @NonNull final LayoutInflater inflater,
            @Nullable final ViewGroup container,
            @Nullable final Bundle savedInstanceState
    ) {
        return inflater.inflate(R.layout.bottom_sheet_station_manager, container, false);
    }

    @Override
    public void onViewCreated(@NonNull final View view, @Nullable final Bundle savedInstanceState) {
        super.onViewCreated(view, savedInstanceState);

        mViewModel = new ViewModelProvider(requireActivity()).get(TransitViewModel.class);

        final RecyclerView recyclerView = view.findViewById(R.id.filtersRecyclerView);
        final TextView emptyText = view.findViewById(R.id.emptyFiltersText);
        final MaterialButton addButton = view.findViewById(R.id.addStationButton);

        mAdapter = new TrackedFilterAdapter(filter -> handleRemoveFilter(view, filter));
        recyclerView.setLayoutManager(new LinearLayoutManager(requireContext()));
        recyclerView.setAdapter(mAdapter);

        addButton.setOnClickListener(v -> {
            if (getParentFragmentManager().findFragmentByTag(AddStationBottomSheet.TAG) == null) {
                new AddStationBottomSheet().show(getParentFragmentManager(), AddStationBottomSheet.TAG);
            }
        });

        mViewModel.getFilters().observe(getViewLifecycleOwner(), filters -> {
            mAdapter.submitList(filters);
            final boolean isEmpty = filters == null || filters.isEmpty();
            emptyText.setVisibility(isEmpty ? View.VISIBLE : View.GONE);
            recyclerView.setVisibility(isEmpty ? View.GONE : View.VISIBLE);
        });
    }

    private void handleRemoveFilter(@NonNull final View anchor, @NonNull final Filter filter) {
        final int removedIndex = mViewModel.removeFilter(filter);
        if (removedIndex < 0) {
            return;
        }
        final String message = getString(
                R.string.station_removed,
                filter.getRouteDisplayName(),
                filter.getStationName()
        );
        Snackbar.make(anchor, message, Snackbar.LENGTH_LONG)
                .setAction(R.string.undo, v -> mViewModel.restoreFilter(removedIndex, filter))
                .show();
    }
}
