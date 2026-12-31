package com.javmarina.androidtransittracker.ui;

import android.app.Activity;
import android.app.Dialog;
import android.content.Intent;
import android.os.Build;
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
import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.constraintlayout.widget.Group;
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
import com.javmarina.androidtransittracker.model.Filter;
import com.javmarina.androidtransittracker.model.TransitSystem;
import com.javmarina.androidtransittracker.util.TextNormalizationUtils;
import com.javmarina.gtfs.model.Route;
import com.javmarina.gtfs.model.Stop;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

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
    private MaterialButton mManageSystemsButton;
    private TextView mStepTitleText;
    private Group mNoSystemsGroup;
    private MaterialButton mAddSystemsEmptyButton;
    private HorizontalScrollView mSystemChipsScroll;
    private ChipGroup mSystemChipGroup;
    private TextView mSelectionSummaryText;
    private TextInputLayout mSearchInputLayout;
    private TextInputEditText mSearchEditText;
    private View mPickerAreaSpacer;
    private RecyclerView mRecyclerView;
    private View mLoadingIndicator;
    private TextView mLoadingTitle;
    private TextView mLoadingDetail;
    private TextView mEmptyText;

    private int mCurrentStep = STEP_ROUTE;
    private List<TransitSystem> mAvailableSystems = Collections.emptyList();
    @Nullable
    private TransitSystem mSelectedSystem;
    @Nullable
    private String mPendingSavedSystemId;
    private boolean mHasRenderedInitialSystems = false;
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

    private final ActivityResultLauncher<Intent> mSystemPickerLauncher =
            registerForActivityResult(
                    new ActivityResultContracts.StartActivityForResult(),
                    result -> {
                        if (result.getResultCode() == Activity.RESULT_OK && mViewModel != null) {
                            mViewModel.reloadSelectedSystems();
                        }
                    }
            );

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
        final boolean inMultiWindow = Build.VERSION.SDK_INT >= Build.VERSION_CODES.N
                && requireActivity().isInMultiWindowMode();
        if (window != null && !inMultiWindow) {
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
        mManageSystemsButton = view.findViewById(R.id.manageSystemsButton);
        mStepTitleText = view.findViewById(R.id.stepTitleText);
        mNoSystemsGroup = view.findViewById(R.id.noSystemsGroup);
        mAddSystemsEmptyButton = view.findViewById(R.id.addSystemsEmptyButton);
        mSystemChipsScroll = view.findViewById(R.id.systemChipsScroll);
        mSystemChipGroup = view.findViewById(R.id.systemChipGroup);
        mSelectionSummaryText = view.findViewById(R.id.selectionSummaryText);
        mSearchInputLayout = view.findViewById(R.id.searchInputLayout);
        mSearchEditText = view.findViewById(R.id.searchEditText);
        mPickerAreaSpacer = view.findViewById(R.id.pickerAreaSpacer);
        mRecyclerView = view.findViewById(R.id.pickerRecyclerView);
        mLoadingIndicator = view.findViewById(R.id.pickerLoadingIndicator);
        mLoadingTitle = view.findViewById(R.id.pickerLoadingTitle);
        mLoadingDetail = view.findViewById(R.id.pickerLoadingDetail);
        mEmptyText = view.findViewById(R.id.pickerEmptyText);

        restoreState(savedInstanceState);

        mAdapter = new PickerOptionAdapter(this::onOptionSelected);
        mRecyclerView.setLayoutManager(new LinearLayoutManager(requireContext()));
        mRecyclerView.setItemAnimator(null);
        mRecyclerView.setAdapter(mAdapter);

        mStepBackButton.setOnClickListener(v -> navigateBackStep());
        mManageSystemsButton.setOnClickListener(v -> openTransitSystemPicker());
        mAddSystemsEmptyButton.setOnClickListener(v -> openTransitSystemPicker());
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

        mHasRenderedInitialSystems = false;
        mViewModel.getSelectedSystems().observe(getViewLifecycleOwner(), this::onSelectedSystemsChanged);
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
        if (savedInstanceState == null) {
            return;
        }
        mCurrentStep = savedInstanceState.getInt(STATE_STEP, STEP_ROUTE);
        mPendingSavedSystemId = savedInstanceState.getString(STATE_SYSTEM_ID);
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

    private void openTransitSystemPicker() {
        mSystemPickerLauncher.launch(new Intent(requireContext(), TransitSystemPickerActivity.class));
    }

    private void onSelectedSystemsChanged(@Nullable final List<TransitSystem> systems) {
        mAvailableSystems = systems != null ? systems : Collections.emptyList();
        if (mAvailableSystems.isEmpty()) {
            ++mRequestGeneration;
            hideLoading();
            mSelectedSystem = null;
            mPendingSavedSystemId = null;
            mSelectedRouteId = null;
            mSelectedRouteDisplayName = null;
            mSelectedRouteColor = null;
            mSelectedRouteTextColor = null;
            mSelectedStopId = null;
            mSelectedStopName = null;
            mCurrentStep = STEP_ROUTE;
            mHasRenderedInitialSystems = false;
            renderNoSystemsState();
            return;
        }

        TransitSystem resolved = null;
        if (mPendingSavedSystemId != null) {
            resolved = findInList(mAvailableSystems, mPendingSavedSystemId);
            mPendingSavedSystemId = null;
        }
        if (resolved == null && mSelectedSystem != null) {
            resolved = findInList(mAvailableSystems, mSelectedSystem.getId());
        }

        final boolean systemChanged = resolved == null
                || mSelectedSystem == null
                || !resolved.getId().equals(mSelectedSystem.getId());
        if (resolved == null) {
            resolved = mAvailableSystems.get(0);
            mSelectedRouteId = null;
            mSelectedRouteDisplayName = null;
            mSelectedRouteColor = null;
            mSelectedRouteTextColor = null;
            mSelectedStopId = null;
            mSelectedStopName = null;
            mCurrentStep = STEP_ROUTE;
        }
        mSelectedSystem = resolved;

        mNoSystemsGroup.setVisibility(View.GONE);
        mPickerAreaSpacer.setVisibility(View.INVISIBLE);
        setupSystemChips();

        if (!mHasRenderedInitialSystems || systemChanged) {
            mHasRenderedInitialSystems = true;
            renderCurrentStep(true, false);
        } else {
            mManageSystemsButton.setVisibility(mCurrentStep == STEP_ROUTE ? View.VISIBLE : View.GONE);
        }
    }

    @Nullable
    private static TransitSystem findInList(
            @NonNull final List<TransitSystem> systems,
            @NonNull final String id
    ) {
        for (final TransitSystem system : systems) {
            if (system.getId().equals(id)) {
                return system;
            }
        }
        return null;
    }

    private void renderNoSystemsState() {
        mStepBackCallback.setEnabled(false);
        mStepBackButton.setVisibility(View.GONE);
        mManageSystemsButton.setVisibility(View.GONE);
        mStepTitleText.setText(R.string.add_station);
        mSystemChipsScroll.setVisibility(View.GONE);
        mSelectionSummaryText.setVisibility(View.GONE);
        mSearchInputLayout.setVisibility(View.GONE);
        mPickerAreaSpacer.setVisibility(View.GONE);
        mRecyclerView.setVisibility(View.GONE);
        mEmptyText.setVisibility(View.GONE);
        mLoadingIndicator.setVisibility(View.GONE);
        mLoadingTitle.setVisibility(View.GONE);
        mLoadingDetail.setVisibility(View.GONE);
        mNoSystemsGroup.setVisibility(View.VISIBLE);
    }

    private void setupSystemChips() {
        mSystemChipGroup.removeAllViews();
        for (final TransitSystem system : mAvailableSystems) {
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
        if (mAvailableSystems.isEmpty() || mSelectedSystem == null) {
            renderNoSystemsState();
            return;
        }
        mStepBackCallback.setEnabled(mCurrentStep != STEP_ROUTE);
        mStepBackButton.setVisibility(mCurrentStep == STEP_ROUTE ? View.GONE : View.VISIBLE);
        mManageSystemsButton.setVisibility(mCurrentStep == STEP_ROUTE ? View.VISIBLE : View.GONE);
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
            if (!isAdded() || generation != mRequestGeneration || mAvailableSystems.isEmpty()) {
                return;
            }
            if (!mIsFadingOut) {
                showLoadingNow(mPendingLoadingTitle, mPendingLoadingDetail);
            }
        };
        mLoadingIndicator.postDelayed(mDeferredLoadingRunnable, LOADING_INDICATOR_DELAY_MS);
    }

    private void updateLoadingStatus(@NonNull final String title, @Nullable final String detail) {
        mPendingLoadingTitle = title;
        mPendingLoadingDetail = detail;
        if (mLoadingIndicator.getVisibility() == View.VISIBLE) {
            applyLoadingText(title, detail);
        }
    }

    private void showLoadingNow(@Nullable final String title, @Nullable final String detail) {
        applyLoadingText(title, detail);
        mLoadingIndicator.setVisibility(View.VISIBLE);
        mLoadingTitle.setVisibility(View.VISIBLE);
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
        mLoadingIndicator.setVisibility(View.GONE);
        mLoadingTitle.setVisibility(View.GONE);
        mLoadingDetail.setVisibility(View.GONE);
    }

    private void cancelPendingLoading() {
        if (mDeferredLoadingRunnable != null && mLoadingIndicator != null) {
            mLoadingIndicator.removeCallbacks(mDeferredLoadingRunnable);
        }
        mDeferredLoadingRunnable = null;
    }

    private void applySearchFilter(final boolean animateReveal) {
        final CharSequence rawQuery = mSearchEditText.getText();
        final String query = TextNormalizationUtils.normalizeForSearch(
                rawQuery != null ? rawQuery.toString().trim() : ""
        );

        final List<PickerOptionAdapter.Option> options = new ArrayList<>();

        if (mCurrentStep == STEP_ROUTE) {
            for (final Route route : mLoadedRoutes) {
                final String badge = route.getDisplayName();
                final String longName = route.getLongName();
                if (!query.isEmpty()
                        && !TextNormalizationUtils.normalizeForSearch(badge).contains(query)
                        && !TextNormalizationUtils.normalizeForSearch(longName).contains(query)) {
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
                        && !TextNormalizationUtils.normalizeForSearch(name).contains(query)
                        && !TextNormalizationUtils.normalizeForSearch(code).contains(query)) {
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
