package com.javmarina.androidtransittracker.ui;

import android.app.Dialog;
import android.os.Bundle;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.animation.DecelerateInterpolator;
import android.widget.HorizontalScrollView;
import android.widget.TextView;

import androidx.activity.ComponentDialog;
import androidx.activity.OnBackPressedCallback;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.view.WindowCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.core.view.WindowInsetsControllerCompat;
import androidx.lifecycle.ViewModelProvider;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.google.android.material.bottomsheet.BottomSheetBehavior;
import com.google.android.material.bottomsheet.BottomSheetDialog;
import com.google.android.material.bottomsheet.BottomSheetDialogFragment;
import com.google.android.material.button.MaterialButton;
import com.google.android.material.chip.Chip;
import com.google.android.material.chip.ChipGroup;
import com.google.android.material.snackbar.Snackbar;
import com.google.android.material.textfield.TextInputEditText;
import com.google.android.material.textfield.TextInputLayout;
import com.javmarina.androidtransittracker.R;
import com.javmarina.androidtransittracker.TransitViewModel;
import com.javmarina.androidtransittracker.adapter.PickerOptionAdapter;
import com.javmarina.androidtransittracker.data.TransitSystemRepository;
import com.javmarina.androidtransittracker.model.Filter;
import com.javmarina.androidtransittracker.model.TransitSystem;
import com.javmarina.gtfs.model.Route;
import com.javmarina.gtfs.model.Stop;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

public class AddStationBottomSheet extends BottomSheetDialogFragment {

    public static final String TAG = "AddStationBottomSheet";

    private static final String STATE_STEP = "step";
    private static final String STATE_SYSTEM_ID = "system_id";
    private static final String STATE_ROUTE_ID = "route_id";
    private static final String STATE_ROUTE_DISPLAY = "route_display";
    private static final String STATE_ROUTE_COLOR = "route_color";
    private static final String STATE_ROUTE_TEXT_COLOR = "route_text_color";
    private static final String STATE_STOP_ID = "stop_id";
    private static final String STATE_STOP_NAME = "stop_name";

    private static final int STEP_ROUTE = 0;
    private static final int STEP_STOP = 1;
    private static final int STEP_DIRECTION = 2;

    private static final long FADE_OUT_MS = 90L;
    private static final long FADE_IN_MS = 140L;
    private static final long LOADING_INDICATOR_DELAY_MS = 180L;

    private TransitViewModel mViewModel;
    private PickerOptionAdapter mAdapter;

    private MaterialButton mStepBackButton;
    private TextView mStepTitleText;
    private HorizontalScrollView mSystemChipsScroll;
    private ChipGroup mSystemChipGroup;
    private TextView mSelectionSummaryText;
    private TextInputLayout mSearchInputLayout;
    private TextInputEditText mSearchEditText;
    private RecyclerView mRecyclerView;
    private View mLoadingContainer;
    private TextView mLoadingTitle;
    private TextView mLoadingDetail;
    private TextView mEmptyText;

    private int mCurrentStep = STEP_ROUTE;
    @Nullable
    private TransitSystem mSelectedSystem;
    @Nullable
    private String mSelectedRouteId;
    @Nullable
    private String mSelectedRouteDisplayName;
    @Nullable
    private String mSelectedRouteColor;
    @Nullable
    private String mSelectedRouteTextColor;
    @Nullable
    private String mSelectedStopId;
    @Nullable
    private String mSelectedStopName;

    private List<Route> mLoadedRoutes = Collections.emptyList();
    private List<Stop> mLoadedStops = Collections.emptyList();
    private List<TransitViewModel.PickerDirection> mLoadedDirections = Collections.emptyList();
    private int mRequestGeneration = 0;
    private boolean mSuppressSearchWatcher = false;
    private boolean mIsFadingOut = false;
    @Nullable
    private List<PickerOptionAdapter.Option> mPendingRevealOptions;
    @Nullable
    private Runnable mDeferredLoadingRunnable;
    @Nullable
    private String mPendingLoadingTitle;
    @Nullable
    private String mPendingLoadingDetail;

    private final OnBackPressedCallback mStepBackCallback = new OnBackPressedCallback(false) {
        @Override
        public void handleOnBackPressed() {
            navigateBackStep();
        }
    };

    @NonNull
    @Override
    public Dialog onCreateDialog(@Nullable final Bundle savedInstanceState) {
        final Dialog dialog = super.onCreateDialog(savedInstanceState);
        applyImmersiveInsetsIfNeeded(dialog);
        if (dialog instanceof BottomSheetDialog) {
            final BottomSheetDialog bottomSheetDialog = (BottomSheetDialog) dialog;
            bottomSheetDialog.setOnShowListener(d -> {
                applyImmersiveInsetsIfNeeded(bottomSheetDialog);
                final View sheet = bottomSheetDialog.findViewById(
                        com.google.android.material.R.id.design_bottom_sheet
                );
                if (sheet != null) {
                    final BottomSheetBehavior<View> behavior = BottomSheetBehavior.from(sheet);
                    behavior.setSkipCollapsed(true);
                    behavior.setState(BottomSheetBehavior.STATE_EXPANDED);
                }
            });
        }
        if (dialog instanceof ComponentDialog) {
            ((ComponentDialog) dialog).getOnBackPressedDispatcher().addCallback(this, mStepBackCallback);
        }
        return dialog;
    }

    private void applyImmersiveInsetsIfNeeded(@NonNull final Dialog dialog) {
        final Window window = dialog.getWindow();
        if (window != null && !requireActivity().isInMultiWindowMode()) {
            final WindowInsetsControllerCompat controller =
                    WindowCompat.getInsetsController(window, window.getDecorView());
            controller.setSystemBarsBehavior(
                    WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            );
            controller.hide(WindowInsetsCompat.Type.systemBars());
        }
    }

    @Nullable
    @Override
    public View onCreateView(
            @NonNull final LayoutInflater inflater,
            @Nullable final ViewGroup container,
            @Nullable final Bundle savedInstanceState
    ) {
        return inflater.inflate(R.layout.bottom_sheet_add_station, container, false);
    }

    @Override
    public void onViewCreated(@NonNull final View view, @Nullable final Bundle savedInstanceState) {
        super.onViewCreated(view, savedInstanceState);

        mViewModel = new ViewModelProvider(requireActivity()).get(TransitViewModel.class);

        mStepBackButton = view.findViewById(R.id.stepBackButton);
        mStepTitleText = view.findViewById(R.id.stepTitleText);
        mSystemChipsScroll = view.findViewById(R.id.systemChipsScroll);
        mSystemChipGroup = view.findViewById(R.id.systemChipGroup);
        mSelectionSummaryText = view.findViewById(R.id.selectionSummaryText);
        mSearchInputLayout = view.findViewById(R.id.searchInputLayout);
        mSearchEditText = view.findViewById(R.id.searchEditText);
        mRecyclerView = view.findViewById(R.id.pickerRecyclerView);
        mLoadingContainer = view.findViewById(R.id.pickerLoadingContainer);
        mLoadingTitle = view.findViewById(R.id.pickerLoadingTitle);
        mLoadingDetail = view.findViewById(R.id.pickerLoadingDetail);
        mEmptyText = view.findViewById(R.id.pickerEmptyText);

        restoreState(savedInstanceState);

        mAdapter = new PickerOptionAdapter(this::onOptionSelected);
        mRecyclerView.setLayoutManager(new LinearLayoutManager(requireContext()));
        mRecyclerView.setItemAnimator(null);
        mRecyclerView.setAdapter(mAdapter);

        mStepBackButton.setOnClickListener(v -> navigateBackStep());
        mSearchEditText.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(final CharSequence s, final int start, final int count, final int after) {
            }

            @Override
            public void onTextChanged(final CharSequence s, final int start, final int before, final int count) {
                if (!mSuppressSearchWatcher) {
                    applySearchFilter(false);
                }
            }

            @Override
            public void afterTextChanged(final Editable s) {
            }
        });

        setupSystemChips();
        renderCurrentStep(true, false);
    }

    @Override
    public void onDestroyView() {
        super.onDestroyView();
        cancelPendingLoading();
        if (mRecyclerView != null) {
            mRecyclerView.animate().cancel();
        }
        if (mEmptyText != null) {
            mEmptyText.animate().cancel();
        }
        mPendingRevealOptions = null;
        mIsFadingOut = false;
    }

    @Override
    public void onSaveInstanceState(@NonNull final Bundle outState) {
        super.onSaveInstanceState(outState);
        outState.putInt(STATE_STEP, mCurrentStep);
        if (mSelectedSystem != null) {
            outState.putString(STATE_SYSTEM_ID, mSelectedSystem.getId());
        }
        outState.putString(STATE_ROUTE_ID, mSelectedRouteId);
        outState.putString(STATE_ROUTE_DISPLAY, mSelectedRouteDisplayName);
        outState.putString(STATE_ROUTE_COLOR, mSelectedRouteColor);
        outState.putString(STATE_ROUTE_TEXT_COLOR, mSelectedRouteTextColor);
        outState.putString(STATE_STOP_ID, mSelectedStopId);
        outState.putString(STATE_STOP_NAME, mSelectedStopName);
    }

    private void restoreState(@Nullable final Bundle savedInstanceState) {
        final List<TransitSystem> systems = TransitSystemRepository.getSystems(requireContext());
        if (!systems.isEmpty()) {
            mSelectedSystem = systems.get(0);
        }
        if (savedInstanceState == null) {
            return;
        }
        mCurrentStep = savedInstanceState.getInt(STATE_STEP, STEP_ROUTE);
        final String systemId = savedInstanceState.getString(STATE_SYSTEM_ID);
        if (systemId != null) {
            final TransitSystem restored = TransitSystemRepository.findById(requireContext(), systemId);
            if (restored != null) {
                mSelectedSystem = restored;
            }
        }
        mSelectedRouteId = savedInstanceState.getString(STATE_ROUTE_ID);
        mSelectedRouteDisplayName = savedInstanceState.getString(STATE_ROUTE_DISPLAY);
        mSelectedRouteColor = savedInstanceState.getString(STATE_ROUTE_COLOR);
        mSelectedRouteTextColor = savedInstanceState.getString(STATE_ROUTE_TEXT_COLOR);
        mSelectedStopId = savedInstanceState.getString(STATE_STOP_ID);
        mSelectedStopName = savedInstanceState.getString(STATE_STOP_NAME);

        if (mCurrentStep == STEP_STOP && mSelectedRouteId == null) {
            mCurrentStep = STEP_ROUTE;
        } else if (mCurrentStep == STEP_DIRECTION && (mSelectedRouteId == null || mSelectedStopId == null)) {
            mCurrentStep = STEP_ROUTE;
        }
    }

    private void setupSystemChips() {
        mSystemChipGroup.removeAllViews();
        for (final TransitSystem system : TransitSystemRepository.getSystems(requireContext())) {
            final Chip chip = new Chip(requireContext());
            chip.setId(View.generateViewId());
            chip.setText(system.getName());
            chip.setCheckable(true);
            chip.setCheckedIconVisible(false);
            chip.setTag(system.getId());
            if (mSelectedSystem != null && system.getId().equals(mSelectedSystem.getId())) {
                chip.setChecked(true);
            }
            chip.setOnClickListener(v -> {
                if (mSelectedSystem == null || !system.getId().equals(mSelectedSystem.getId())) {
                    mSelectedSystem = system;
                    mSelectedRouteId = null;
                    mSelectedRouteDisplayName = null;
                    mSelectedRouteColor = null;
                    mSelectedRouteTextColor = null;
                    mSelectedStopId = null;
                    mSelectedStopName = null;
                    mCurrentStep = STEP_ROUTE;
                    clearSearchText();
                    renderCurrentStep(true, true);
                }
            });
            mSystemChipGroup.addView(chip);
        }
    }

    private void navigateBackStep() {
        if (mCurrentStep == STEP_DIRECTION) {
            mSelectedStopId = null;
            mSelectedStopName = null;
            mCurrentStep = STEP_STOP;
            clearSearchText();
            renderCurrentStep(mLoadedStops.isEmpty(), true);
        } else if (mCurrentStep == STEP_STOP) {
            mSelectedRouteId = null;
            mSelectedRouteDisplayName = null;
            mSelectedRouteColor = null;
            mSelectedRouteTextColor = null;
            mCurrentStep = STEP_ROUTE;
            clearSearchText();
            renderCurrentStep(mLoadedRoutes.isEmpty(), true);
        } else {
            dismiss();
        }
    }

    private void renderCurrentStep(final boolean reloadData, final boolean animateTransition) {
        mStepBackCallback.setEnabled(mCurrentStep != STEP_ROUTE);
        mStepBackButton.setVisibility(mCurrentStep == STEP_ROUTE ? View.GONE : View.VISIBLE);
        mSystemChipsScroll.setVisibility(mCurrentStep == STEP_ROUTE ? View.VISIBLE : View.GONE);

        if (mCurrentStep == STEP_ROUTE) {
            mStepTitleText.setText(R.string.select_line_title);
            mSelectionSummaryText.setVisibility(View.GONE);
            mSearchInputLayout.setVisibility(View.VISIBLE);
            mSearchInputLayout.setHint(getString(R.string.search_lines_hint));
        } else if (mCurrentStep == STEP_STOP) {
            mStepTitleText.setText(R.string.select_station_title);
            mSelectionSummaryText.setVisibility(View.VISIBLE);
            mSelectionSummaryText.setText(getString(
                    R.string.selection_summary_line,
                    mSelectedSystem != null ? mSelectedSystem.getName() : "",
                    mSelectedRouteDisplayName != null ? mSelectedRouteDisplayName : ""
            ));
            mSearchInputLayout.setVisibility(View.VISIBLE);
            mSearchInputLayout.setHint(getString(R.string.search_stations_hint));
        } else {
            mStepTitleText.setText(R.string.select_direction_title);
            mSelectionSummaryText.setVisibility(View.VISIBLE);
            mSelectionSummaryText.setText(getString(
                    R.string.selection_summary_station,
                    mSelectedSystem != null ? mSelectedSystem.getName() : "",
                    mSelectedRouteDisplayName != null ? mSelectedRouteDisplayName : "",
                    mSelectedStopName != null ? mSelectedStopName : ""
            ));
            mSearchInputLayout.setVisibility(View.GONE);
        }

        if (animateTransition) {
            startListFadeOut();
        } else {
            mIsFadingOut = false;
            mPendingRevealOptions = null;
            mRecyclerView.animate().cancel();
            mEmptyText.animate().cancel();
        }

        if (mCurrentStep == STEP_ROUTE) {
            if (reloadData) {
                loadRoutes();
            } else {
                applySearchFilter(animateTransition);
            }
        } else if (mCurrentStep == STEP_STOP) {
            if (reloadData) {
                loadStops();
            } else {
                applySearchFilter(animateTransition);
            }
        } else {
            if (reloadData) {
                loadDirections();
            } else {
                applySearchFilter(animateTransition);
            }
        }
    }

    private void startListFadeOut() {
        mPendingRevealOptions = null;
        mRecyclerView.animate().cancel();
        mEmptyText.animate().cancel();

        final View activeView = mRecyclerView.getVisibility() == View.VISIBLE
                ? mRecyclerView
                : (mEmptyText.getVisibility() == View.VISIBLE ? mEmptyText : null);

        if (activeView == null || activeView.getAlpha() <= 0.05f) {
            mIsFadingOut = false;
            mRecyclerView.setAlpha(0f);
            mEmptyText.setAlpha(0f);
            return;
        }

        mIsFadingOut = true;
        activeView.animate()
                .alpha(0f)
                .setDuration(FADE_OUT_MS)
                .withEndAction(() -> {
                    if (!isAdded()) {
                        return;
                    }
                    mIsFadingOut = false;
                    if (mPendingRevealOptions != null) {
                        final List<PickerOptionAdapter.Option> ready = mPendingRevealOptions;
                        mPendingRevealOptions = null;
                        commitAndFadeInOptions(ready);
                    } else if (mDeferredLoadingRunnable == null && mPendingLoadingTitle != null) {
                        showLoadingNow(mPendingLoadingTitle, mPendingLoadingDetail);
                    }
                })
                .start();
    }

    private void loadRoutes() {
        if (mSelectedSystem == null) {
            return;
        }
        final int generation = ++mRequestGeneration;
        scheduleLoading(getString(R.string.loading_opening_feed, mSelectedSystem.getName()), null);
        mViewModel.loadRoutesForSystem(
                mSelectedSystem,
                (title, detail) -> {
                    if (!isAdded() || generation != mRequestGeneration) {
                        return;
                    }
                    updateLoadingStatus(title, detail);
                },
                routes -> {
                    if (!isAdded() || generation != mRequestGeneration) {
                        return;
                    }
                    mLoadedRoutes = routes;
                    hideLoading();
                    applySearchFilter(true);
                }
        );
    }

    private void loadStops() {
        if (mSelectedSystem == null || mSelectedRouteId == null) {
            return;
        }
        final int generation = ++mRequestGeneration;
        scheduleLoading(getString(R.string.import_stage_stops), null);
        mViewModel.loadStopsForRoute(mSelectedSystem, mSelectedRouteId, stops -> {
            if (!isAdded() || generation != mRequestGeneration) {
                return;
            }
            mLoadedStops = stops;
            hideLoading();
            applySearchFilter(true);
        });
    }

    private void loadDirections() {
        if (mSelectedSystem == null || mSelectedRouteId == null || mSelectedStopId == null) {
            return;
        }
        final int generation = ++mRequestGeneration;
        scheduleLoading(getString(R.string.loading_arrivals), null);
        mViewModel.loadDirectionsForStopAndRoute(
                mSelectedSystem,
                mSelectedStopId,
                mSelectedRouteId,
                directions -> {
                    if (!isAdded() || generation != mRequestGeneration) {
                        return;
                    }
                    mLoadedDirections = directions;
                    hideLoading();
                    applySearchFilter(true);
                }
        );
    }

    private void scheduleLoading(@NonNull final String title, @Nullable final String detail) {
        cancelPendingLoading();
        mPendingLoadingTitle = title;
        mPendingLoadingDetail = detail;
        final int generation = mRequestGeneration;
        mDeferredLoadingRunnable = () -> {
            mDeferredLoadingRunnable = null;
            if (!isAdded() || generation != mRequestGeneration) {
                return;
            }
            if (!mIsFadingOut) {
                showLoadingNow(mPendingLoadingTitle, mPendingLoadingDetail);
            }
        };
        mLoadingContainer.postDelayed(mDeferredLoadingRunnable, LOADING_INDICATOR_DELAY_MS);
    }

    private void updateLoadingStatus(@NonNull final String title, @Nullable final String detail) {
        mPendingLoadingTitle = title;
        mPendingLoadingDetail = detail;
        if (mLoadingContainer.getVisibility() == View.VISIBLE) {
            applyLoadingText(title, detail);
        }
    }

    private void showLoadingNow(@Nullable final String title, @Nullable final String detail) {
        applyLoadingText(title, detail);
        mLoadingContainer.setVisibility(View.VISIBLE);
        mRecyclerView.setVisibility(View.GONE);
        mEmptyText.setVisibility(View.GONE);
    }

    private void applyLoadingText(@Nullable final String title, @Nullable final String detail) {
        mLoadingTitle.setText(title != null && !title.isEmpty()
                ? title
                : getString(R.string.loading_arrivals));
        if (detail != null && !detail.isEmpty()) {
            mLoadingDetail.setText(detail);
            mLoadingDetail.setVisibility(View.VISIBLE);
        } else {
            mLoadingDetail.setVisibility(View.GONE);
        }
    }

    private void hideLoading() {
        cancelPendingLoading();
        mPendingLoadingTitle = null;
        mPendingLoadingDetail = null;
        mLoadingContainer.setVisibility(View.GONE);
    }

    private void cancelPendingLoading() {
        if (mDeferredLoadingRunnable != null && mLoadingContainer != null) {
            mLoadingContainer.removeCallbacks(mDeferredLoadingRunnable);
        }
        mDeferredLoadingRunnable = null;
    }

    private void applySearchFilter(final boolean animateReveal) {
        final CharSequence rawQuery = mSearchEditText.getText();
        final String query = rawQuery != null
                ? rawQuery.toString().trim().toLowerCase(Locale.getDefault())
                : "";

        final List<PickerOptionAdapter.Option> options = new ArrayList<>();

        if (mCurrentStep == STEP_ROUTE) {
            for (final Route route : mLoadedRoutes) {
                final String badge = route.getDisplayName();
                final String longName = route.getLongName();
                if (!query.isEmpty()
                        && !badge.toLowerCase(Locale.getDefault()).contains(query)
                        && !longName.toLowerCase(Locale.getDefault()).contains(query)) {
                    continue;
                }
                final String primary = !longName.isEmpty() ? longName : badge;
                options.add(new PickerOptionAdapter.Option(
                        route.getRouteId(),
                        badge,
                        route.getColor(),
                        route.getTextColor(),
                        primary,
                        null
                ));
            }
        } else if (mCurrentStep == STEP_STOP) {
            for (final Stop stop : mLoadedStops) {
                final String name = stop.getName();
                final String code = stop.getCode();
                if (!query.isEmpty()
                        && !name.toLowerCase(Locale.getDefault()).contains(query)
                        && !code.toLowerCase(Locale.getDefault()).contains(query)) {
                    continue;
                }
                final String secondary = (!code.isEmpty() && !code.equals(name)) ? code : null;
                options.add(new PickerOptionAdapter.Option(
                        stop.getStopId(),
                        null,
                        null,
                        null,
                        name,
                        secondary
                ));
            }
        } else {
            for (final TransitViewModel.PickerDirection direction : mLoadedDirections) {
                options.add(new PickerOptionAdapter.Option(
                        direction.getDestinationStopId(),
                        null,
                        null,
                        null,
                        getString(R.string.direction_station, direction.getDisplayLabel()),
                        null
                ));
            }
        }

        if (animateReveal) {
            if (mIsFadingOut) {
                mPendingRevealOptions = options;
            } else {
                commitAndFadeInOptions(options);
            }
        } else {
            mPendingRevealOptions = null;
            mAdapter.submitList(options);
            final boolean isEmpty = options.isEmpty();
            mEmptyText.setAlpha(1f);
            mRecyclerView.setAlpha(1f);
            mEmptyText.setVisibility(isEmpty ? View.VISIBLE : View.GONE);
            mRecyclerView.setVisibility(isEmpty ? View.GONE : View.VISIBLE);
        }
    }

    private void commitAndFadeInOptions(@NonNull final List<PickerOptionAdapter.Option> options) {
        final boolean isEmpty = options.isEmpty();
        mAdapter.submitList(null);
        mAdapter.submitList(options, () -> {
            if (!isAdded()) {
                return;
            }
            mRecyclerView.scrollToPosition(0);
            final View target = isEmpty ? mEmptyText : mRecyclerView;
            final View other = isEmpty ? mRecyclerView : mEmptyText;
            other.animate().cancel();
            other.setVisibility(View.GONE);
            target.animate().cancel();
            target.setAlpha(0f);
            target.setVisibility(View.VISIBLE);
            target.animate()
                    .alpha(1f)
                    .setDuration(FADE_IN_MS)
                    .setInterpolator(new DecelerateInterpolator())
                    .start();
        });
    }

    private void onOptionSelected(@NonNull final PickerOptionAdapter.Option option) {
        if (mCurrentStep == STEP_ROUTE) {
            for (final Route route : mLoadedRoutes) {
                if (route.getRouteId().equals(option.getId())) {
                    mSelectedRouteId = route.getRouteId();
                    mSelectedRouteDisplayName = route.getDisplayName();
                    mSelectedRouteColor = route.getColor();
                    mSelectedRouteTextColor = route.getTextColor();
                    break;
                }
            }
            if (mSelectedRouteId != null) {
                mCurrentStep = STEP_STOP;
                clearSearchText();
                renderCurrentStep(true, true);
            }
        } else if (mCurrentStep == STEP_STOP) {
            for (final Stop stop : mLoadedStops) {
                if (stop.getStopId().equals(option.getId())) {
                    mSelectedStopId = stop.getStopId();
                    mSelectedStopName = stop.getName();
                    break;
                }
            }
            if (mSelectedStopId != null) {
                mCurrentStep = STEP_DIRECTION;
                clearSearchText();
                renderCurrentStep(true, true);
            }
        } else {
            String directionLabel = option.getId();
            for (final TransitViewModel.PickerDirection direction : mLoadedDirections) {
                if (direction.getDestinationStopId().equals(option.getId())) {
                    directionLabel = direction.getDisplayLabel();
                    break;
                }
            }
            if (mSelectedSystem != null && mSelectedRouteId != null && mSelectedStopId != null) {
                final Filter filter = new Filter(
                        mSelectedSystem.getId(),
                        mSelectedStopId,
                        mSelectedRouteId,
                        option.getId(),
                        mSelectedStopName,
                        mSelectedRouteDisplayName,
                        directionLabel,
                        mSelectedRouteColor,
                        mSelectedRouteTextColor
                );
                final boolean added = mViewModel.addFilter(filter);
                final View activityRoot = requireActivity().findViewById(R.id.main);
                if (activityRoot != null) {
                    final String feedback = added
                            ? getString(R.string.station_added, filter.getRouteDisplayName(), filter.getStationName())
                            : getString(R.string.station_already_added);
                    Snackbar.make(activityRoot, feedback, Snackbar.LENGTH_SHORT).show();
                }
                dismiss();
            }
        }
    }

    private void clearSearchText() {
        if (mSearchEditText != null && mSearchEditText.getText() != null && mSearchEditText.getText().length() > 0) {
            mSuppressSearchWatcher = true;
            mSearchEditText.setText("");
            mSuppressSearchWatcher = false;
        }
    }
}
