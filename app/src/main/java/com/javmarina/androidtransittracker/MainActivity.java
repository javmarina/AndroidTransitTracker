package com.javmarina.androidtransittracker;

import android.content.res.Configuration;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.format.DateFormat;
import android.view.RoundedCorner;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowInsets;
import android.widget.TextView;

import androidx.activity.EdgeToEdge;
import androidx.annotation.ColorInt;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.content.ContextCompat;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowCompat;
import androidx.core.view.WindowInsetsAnimationCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.core.view.WindowInsetsControllerCompat;
import androidx.lifecycle.ViewModelProvider;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.google.android.material.button.MaterialButton;
import com.google.android.material.color.MaterialColors;
import com.google.android.material.floatingactionbutton.FloatingActionButton;
import com.google.android.material.snackbar.Snackbar;
import com.javmarina.androidtransittracker.adapter.ArrivalInfoAdapter;
import com.javmarina.androidtransittracker.model.ArrivalInfo;
import com.javmarina.androidtransittracker.ui.AddStationBottomSheet;
import com.javmarina.androidtransittracker.ui.StationManagerBottomSheet;

import java.time.Instant;
import java.util.Date;
import java.util.List;

public class MainActivity extends AppCompatActivity {

    private static final long UI_TICK_IMMINENT_MS = 5_000L;
    private static final long UI_TICK_NORMAL_MS = 15_000L;
    private static final long UI_TICK_IDLE_MS = 30_000L;
    private static final long UI_TICK_IMMINENT_WINDOW_SECONDS = 2L * 60L;
    private static final long UI_TICK_NORMAL_WINDOW_SECONDS = 60L * 60L;
    private static final long FAB_HIDE_AFTER_BARS_MS = 1_500L;
    private static final long LEGACY_BARS_AUTO_HIDE_MS = 4_000L;

    private View mRootView;
    private RecyclerView mRecyclerView;
    private View mEmptyStateContainer;
    private TextView mEmptyView;
    private MaterialButton mAddStationEmptyButton;
    private View mLoadingStateContainer;
    private TextView mLoadingTitleText;
    private TextView mLoadingDetailText;
    private View mStatusFooterDivider;
    private View mStatusFooter;
    private int mStatusFooterBasePaddingStart;
    private int mStatusFooterBasePaddingTop;
    private int mStatusFooterBasePaddingEnd;
    private int mStatusFooterBasePaddingBottom;
    private View mStatusDotView;
    private GradientDrawable mStatusDotDrawable;
    private TextView mStatusTextView;
    private TextView mClockTextView;
    @ColorInt
    private int mDefaultStatusTextColor;
    private FloatingActionButton mManageStationsFab;
    private int mFabBaseMarginBottom;
    private int mFabBaseMarginEnd;
    private ArrivalInfoAdapter mAdapter;
    private TransitViewModel mViewModel;
    @Nullable
    private TransitViewModel.UiState mLastUiState;

    private final Handler mMainHandler = new Handler(Looper.getMainLooper());
    private final Runnable mHideFabRunnable = () -> {
        if (!isFinishing() && !isDestroyed() && !isMultiWindow()) {
            mManageStationsFab.hide();
        }
    };
    private final Runnable mLegacyRehideBarsRunnable = () -> {
        if (!isFinishing() && !isDestroyed() && !isMultiWindow()) {
            updateSystemBarsVisibility(false);
            mManageStationsFab.hide();
        }
    };
    private final Runnable mUiTickRunnable = new Runnable() {
        @Override
        public void run() {
            if (isFinishing() || isDestroyed()) {
                return;
            }
            mViewModel.pruneExpiredArrivals();
            mAdapter.refreshRemainingTimes();
            updateStatusFooter();
            mMainHandler.postDelayed(this, computeUiTickIntervalMs());
        }
    };

    @Override
    protected void onCreate(@Nullable final Bundle savedInstanceState) {
        EdgeToEdge.enable(this);
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);

        mRootView = findViewById(R.id.main);
        mRecyclerView = findViewById(R.id.recyclerView);
        mEmptyStateContainer = findViewById(R.id.emptyStateContainer);
        mEmptyView = findViewById(R.id.emptyView);
        mAddStationEmptyButton = findViewById(R.id.addStationEmptyButton);
        mLoadingStateContainer = findViewById(R.id.loadingStateContainer);
        mLoadingTitleText = findViewById(R.id.loadingTitleText);
        mLoadingDetailText = findViewById(R.id.loadingDetailText);
        mStatusFooterDivider = findViewById(R.id.statusFooterDivider);
        mStatusFooter = findViewById(R.id.statusFooter);
        mStatusFooterBasePaddingStart = mStatusFooter.getPaddingStart();
        mStatusFooterBasePaddingTop = mStatusFooter.getPaddingTop();
        mStatusFooterBasePaddingEnd = mStatusFooter.getPaddingEnd();
        mStatusFooterBasePaddingBottom = mStatusFooter.getPaddingBottom();
        mStatusDotView = findViewById(R.id.statusDotView);
        mStatusTextView = findViewById(R.id.statusTextView);
        mClockTextView = findViewById(R.id.clockTextView);
        mManageStationsFab = findViewById(R.id.manageStationsFab);

        mStatusDotDrawable = new GradientDrawable();
        mStatusDotDrawable.setShape(GradientDrawable.OVAL);
        mStatusDotView.setBackground(mStatusDotDrawable);
        mDefaultStatusTextColor = MaterialColors.getColor(
                mStatusTextView,
                com.google.android.material.R.attr.colorOnSurfaceVariant
        );

        final ViewGroup.MarginLayoutParams fabLp =
                (ViewGroup.MarginLayoutParams) mManageStationsFab.getLayoutParams();
        mFabBaseMarginBottom = fabLp.bottomMargin;
        mFabBaseMarginEnd = fabLp.getMarginEnd();

        ViewCompat.setOnApplyWindowInsetsListener(mRootView, (view, windowInsets) -> {
            final boolean inMultiWindow = isMultiWindow();
            final int insetTypes = inMultiWindow
                    ? WindowInsetsCompat.Type.systemBars() | WindowInsetsCompat.Type.displayCutout()
                    : WindowInsetsCompat.Type.displayCutout();
            final Insets insets = windowInsets.getInsets(insetTypes);
            view.setPadding(insets.left, insets.top, insets.right, insets.bottom);
            updateStatusFooterPadding(windowInsets, insets);

            final Insets barInsets = windowInsets.getInsets(WindowInsetsCompat.Type.systemBars());
            updateFabMargins(inMultiWindow ? 0 : barInsets.bottom, inMultiWindow ? 0 : barInsets.right);

            onSystemBarsVisibilityChanged(areSystemBarsVisible(windowInsets), inMultiWindow);
            return WindowInsetsCompat.CONSUMED;
        });
        ViewCompat.setWindowInsetsAnimationCallback(
                mRootView,
                new WindowInsetsAnimationCompat.Callback(
                        WindowInsetsAnimationCompat.Callback.DISPATCH_MODE_CONTINUE_ON_SUBTREE
                ) {
                    @NonNull
                    @Override
                    public WindowInsetsCompat onProgress(
                            @NonNull final WindowInsetsCompat insets,
                            @NonNull final List<WindowInsetsAnimationCompat> runningAnimations
                    ) {
                        for (final WindowInsetsAnimationCompat animation : runningAnimations) {
                            if ((animation.getTypeMask() & WindowInsetsCompat.Type.systemBars()) != 0) {
                                onSystemBarsVisibilityChanged(
                                        areSystemBarsVisible(insets),
                                        isMultiWindow()
                                );
                                break;
                            }
                        }
                        return insets;
                    }

                    @Override
                    public void onEnd(@NonNull final WindowInsetsAnimationCompat animation) {
                        if ((animation.getTypeMask() & WindowInsetsCompat.Type.systemBars()) != 0) {
                            final WindowInsetsCompat rootInsets =
                                    ViewCompat.getRootWindowInsets(mRootView);
                            if (rootInsets != null) {
                                onSystemBarsVisibilityChanged(
                                        areSystemBarsVisible(rootInsets),
                                        isMultiWindow()
                                );
                            }
                        }
                    }
                }
        );
        setupLegacySystemUiListener();
        updateSystemBarsVisibility(isMultiWindow());
        if (isMultiWindow()) {
            mManageStationsFab.show();
        } else {
            mManageStationsFab.hide();
        }

        mRecyclerView.setLayoutManager(new LinearLayoutManager(this));
        mAdapter = new ArrivalInfoAdapter();
        mRecyclerView.setAdapter(mAdapter);

        mAddStationEmptyButton.setOnClickListener(v -> showAddStationSheet());
        mManageStationsFab.setOnClickListener(v -> {
            if (!isMultiWindow()) {
                mMainHandler.removeCallbacks(mHideFabRunnable);
                mManageStationsFab.hide();
            }
            showStationManagerSheet();
        });

        mViewModel = new ViewModelProvider(this).get(TransitViewModel.class);
        mViewModel.getUiState().observe(this, this::renderUiState);
        mViewModel.getErrorMessage().observe(this, errorMessage -> {
            if (errorMessage != null) {
                final Snackbar snackbar = Snackbar.make(mRootView, errorMessage, Snackbar.LENGTH_LONG);
                snackbar.setAnchorView(
                        mManageStationsFab.getVisibility() == View.VISIBLE
                                ? mManageStationsFab
                                : mStatusFooterDivider
                );
                snackbar.show();
                mViewModel.clearErrorMessage();
            }
        });
        updateStatusFooter();
    }

    @Override
    protected void onStart() {
        super.onStart();
        mViewModel.startUpdates();
        updateStatusFooter();
        mMainHandler.removeCallbacks(mUiTickRunnable);
        mMainHandler.postDelayed(mUiTickRunnable, computeUiTickIntervalMs());
    }

    @Override
    protected void onStop() {
        super.onStop();
        mMainHandler.removeCallbacks(mUiTickRunnable);
        mViewModel.stopUpdates();
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        mMainHandler.removeCallbacks(mUiTickRunnable);
        mMainHandler.removeCallbacks(mHideFabRunnable);
        mMainHandler.removeCallbacks(mLegacyRehideBarsRunnable);
    }

    @Override
    public void onWindowFocusChanged(final boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (hasFocus) {
            final boolean inMultiWindow = isMultiWindow();
            updateSystemBarsVisibility(inMultiWindow);
            if (!inMultiWindow) {
                final WindowInsetsCompat rootInsets = ViewCompat.getRootWindowInsets(mRootView);
                if (rootInsets != null && areSystemBarsVisible(rootInsets)) {
                    onSystemBarsVisibilityChanged(true, false);
                } else {
                    mMainHandler.removeCallbacks(mHideFabRunnable);
                    mMainHandler.removeCallbacks(mLegacyRehideBarsRunnable);
                    mManageStationsFab.hide();
                }
            }
        }
    }

    private static boolean areSystemBarsVisible(@NonNull final WindowInsetsCompat windowInsets) {
        return windowInsets.isVisible(WindowInsetsCompat.Type.statusBars())
                || windowInsets.isVisible(WindowInsetsCompat.Type.navigationBars());
    }

    private boolean isMultiWindow() {
        return Build.VERSION.SDK_INT >= Build.VERSION_CODES.N && isInMultiWindowMode();
    }

    @Override
    public void onMultiWindowModeChanged(
            final boolean isInMultiWindowMode,
            @NonNull final Configuration newConfig
    ) {
        super.onMultiWindowModeChanged(isInMultiWindowMode, newConfig);
        updateSystemBarsVisibility(isInMultiWindowMode);
        if (isInMultiWindowMode) {
            mMainHandler.removeCallbacks(mHideFabRunnable);
            mMainHandler.removeCallbacks(mLegacyRehideBarsRunnable);
            mManageStationsFab.show();
        } else {
            mManageStationsFab.hide();
        }
    }

    private void updateSystemBarsVisibility(final boolean inMultiWindow) {
        final WindowInsetsControllerCompat controller =
                WindowCompat.getInsetsController(getWindow(), getWindow().getDecorView());
        if (inMultiWindow) {
            controller.show(WindowInsetsCompat.Type.systemBars());
        } else {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                controller.setSystemBarsBehavior(
                        WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
                );
            } else {
                controller.setSystemBarsBehavior(WindowInsetsControllerCompat.BEHAVIOR_DEFAULT);
            }
            controller.hide(WindowInsetsCompat.Type.systemBars());
        }
    }

    @SuppressWarnings("deprecation")
    private void setupLegacySystemUiListener() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            return;
        }
        getWindow().getDecorView().setOnSystemUiVisibilityChangeListener(visibility -> {
            final boolean barsVisible = (visibility & View.SYSTEM_UI_FLAG_FULLSCREEN) == 0;
            onSystemBarsVisibilityChanged(barsVisible, isMultiWindow());
        });
    }

    private void onSystemBarsVisibilityChanged(final boolean barsVisible, final boolean inMultiWindow) {
        if (inMultiWindow) {
            mMainHandler.removeCallbacks(mHideFabRunnable);
            mMainHandler.removeCallbacks(mLegacyRehideBarsRunnable);
            mManageStationsFab.show();
            return;
        }
        if (barsVisible) {
            mMainHandler.removeCallbacks(mHideFabRunnable);
            mManageStationsFab.show();
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) {
                mMainHandler.removeCallbacks(mLegacyRehideBarsRunnable);
                mMainHandler.postDelayed(mLegacyRehideBarsRunnable, LEGACY_BARS_AUTO_HIDE_MS);
            }
        } else if (mManageStationsFab.getVisibility() == View.VISIBLE) {
            mMainHandler.removeCallbacks(mHideFabRunnable);
            mMainHandler.postDelayed(mHideFabRunnable, FAB_HIDE_AFTER_BARS_MS);
        }
    }

    private void updateStatusFooterPadding(
            @NonNull final WindowInsetsCompat windowInsets,
            @NonNull final Insets rootInsets
    ) {
        int cornerBottomInset = 0;
        RoundedCorner bottomLeft = null;
        RoundedCorner bottomRight = null;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            final WindowInsets platformInsets = windowInsets.toWindowInsets();
            if (platformInsets != null) {
                bottomLeft = platformInsets.getRoundedCorner(RoundedCorner.POSITION_BOTTOM_LEFT);
                bottomRight = platformInsets.getRoundedCorner(RoundedCorner.POSITION_BOTTOM_RIGHT);
                cornerBottomInset = Math.max(
                        computeCornerSafeInset(bottomLeft),
                        computeCornerSafeInset(bottomRight)
                );
            }
        }

        final int extraBottom = Math.max(0, cornerBottomInset - rootInsets.bottom);
        final int targetBottom = mStatusFooterBasePaddingBottom + extraBottom;
        final int effectiveBottom = rootInsets.bottom + targetBottom;

        final int leftCornerInset = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
                ? Math.max(0, computeCornerHorizontalInset(bottomLeft, effectiveBottom) - rootInsets.left)
                : 0;
        final int rightCornerInset = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
                ? Math.max(0, computeCornerHorizontalInset(bottomRight, effectiveBottom) - rootInsets.right)
                : 0;

        final boolean isRtl = mStatusFooter.getLayoutDirection() == View.LAYOUT_DIRECTION_RTL;
        final int targetStart = Math.max(
                mStatusFooterBasePaddingStart,
                isRtl ? rightCornerInset : leftCornerInset
        );
        final int targetEnd = Math.max(
                mStatusFooterBasePaddingEnd,
                isRtl ? leftCornerInset : rightCornerInset
        );

        if (mStatusFooter.getPaddingStart() != targetStart
                || mStatusFooter.getPaddingTop() != mStatusFooterBasePaddingTop
                || mStatusFooter.getPaddingEnd() != targetEnd
                || mStatusFooter.getPaddingBottom() != targetBottom) {
            mStatusFooter.setPaddingRelative(
                    targetStart,
                    mStatusFooterBasePaddingTop,
                    targetEnd,
                    targetBottom
            );
        }
    }

    private static int computeCornerSafeInset(@Nullable final RoundedCorner corner) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S || corner == null) {
            return 0;
        }
        final int radius = corner.getRadius();
        if (radius <= 0) {
            return 0;
        }
        return (int) Math.ceil(radius * (1.0 - Math.sqrt(0.5)));
    }

    private static int computeCornerHorizontalInset(
            @Nullable final RoundedCorner corner,
            final int verticalOffsetPx
    ) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S || corner == null) {
            return 0;
        }
        final int radius = corner.getRadius();
        if (radius <= 0 || verticalOffsetPx >= radius) {
            return 0;
        }
        final double dy = radius - verticalOffsetPx;
        return (int) Math.ceil(radius - Math.sqrt((double) radius * radius - dy * dy));
    }

    private void updateFabMargins(final int extraBottom, final int extraEnd) {
        final ViewGroup.MarginLayoutParams lp =
                (ViewGroup.MarginLayoutParams) mManageStationsFab.getLayoutParams();
        final int targetBottom = mFabBaseMarginBottom + extraBottom;
        final int targetEnd = mFabBaseMarginEnd + extraEnd;
        if (lp.bottomMargin != targetBottom || lp.getMarginEnd() != targetEnd) {
            lp.bottomMargin = targetBottom;
            lp.setMarginEnd(targetEnd);
            mManageStationsFab.setLayoutParams(lp);
        }
    }

    private void showStationManagerSheet() {
        if (getSupportFragmentManager().findFragmentByTag(StationManagerBottomSheet.TAG) == null) {
            new StationManagerBottomSheet().show(
                    getSupportFragmentManager(),
                    StationManagerBottomSheet.TAG
            );
        }
    }

    private void showAddStationSheet() {
        if (getSupportFragmentManager().findFragmentByTag(AddStationBottomSheet.TAG) == null) {
            new AddStationBottomSheet().show(
                    getSupportFragmentManager(),
                    AddStationBottomSheet.TAG
            );
        }
    }

    private void renderUiState(@NonNull final TransitViewModel.UiState state) {
        mLastUiState = state;
        updateStatusFooter();
        mMainHandler.removeCallbacks(mUiTickRunnable);
        mMainHandler.postDelayed(mUiTickRunnable, computeUiTickIntervalMs());
        final List<ArrivalInfo> arrivals = state.getArrivals();
        mAdapter.submitList(arrivals, mAdapter::refreshRemainingTimes);
        if (arrivals.isEmpty()) {
            mRecyclerView.setVisibility(View.GONE);
            if (!state.hasFilters()) {
                mLoadingStateContainer.setVisibility(View.GONE);
                mEmptyStateContainer.setVisibility(View.VISIBLE);
                mEmptyView.setText(R.string.no_stations_configured);
                mAddStationEmptyButton.setVisibility(View.VISIBLE);
            } else if (state.isLoading()) {
                mLoadingStateContainer.setVisibility(View.VISIBLE);
                final String title = state.getLoadingTitle();
                mLoadingTitleText.setText(title != null && !title.isEmpty()
                        ? title
                        : getString(R.string.loading_arrivals));
                final String detail = state.getLoadingDetail();
                if (detail != null && !detail.isEmpty()) {
                    mLoadingDetailText.setText(detail);
                    mLoadingDetailText.setVisibility(View.VISIBLE);
                } else {
                    mLoadingDetailText.setVisibility(View.GONE);
                }
                mEmptyStateContainer.setVisibility(View.GONE);
            } else {
                mLoadingStateContainer.setVisibility(View.GONE);
                mEmptyStateContainer.setVisibility(View.VISIBLE);
                mEmptyView.setText(R.string.no_data_available);
                mAddStationEmptyButton.setVisibility(View.GONE);
            }
        } else {
            mLoadingStateContainer.setVisibility(View.GONE);
            mEmptyStateContainer.setVisibility(View.GONE);
            mRecyclerView.setVisibility(View.VISIBLE);
        }
    }

    private void updateStatusFooter() {
        mClockTextView.setText(DateFormat.getTimeFormat(this).format(new Date()));

        final TransitViewModel.UiState state = mLastUiState;
        if (state == null || !state.hasFilters()) {
            mStatusDotView.setVisibility(View.GONE);
            mStatusTextView.setText(R.string.no_stations_configured);
            mStatusTextView.setTextColor(mDefaultStatusTextColor);
            return;
        }

        mStatusDotView.setVisibility(View.VISIBLE);
        final long lastUpdated = state.getLastUpdatedEpochSeconds();
        final String relativeAge = lastUpdated > 0 ? formatRelativeAge(lastUpdated) : null;

        if (state.isOffline()) {
            mStatusDotDrawable.setColor(ContextCompat.getColor(this, R.color.urgency_imminent_accent));
            mStatusTextView.setTextColor(ContextCompat.getColor(this, R.color.urgency_imminent_text));
            mStatusTextView.setText(relativeAge != null
                    ? getString(R.string.status_offline_ago, relativeAge)
                    : getString(R.string.status_offline));
        } else if (state.hasError()) {
            mStatusDotDrawable.setColor(ContextCompat.getColor(this, R.color.urgency_imminent_accent));
            mStatusTextView.setTextColor(ContextCompat.getColor(this, R.color.urgency_imminent_text));
            mStatusTextView.setText(relativeAge != null
                    ? getString(R.string.status_update_error_ago, relativeAge)
                    : getString(R.string.status_update_error));
        } else if (state.hasExpiredFeed()) {
            mStatusDotDrawable.setColor(ContextCompat.getColor(this, R.color.urgency_soon_accent));
            mStatusTextView.setTextColor(ContextCompat.getColor(this, R.color.urgency_soon_text));
            mStatusTextView.setText(relativeAge != null
                    ? getString(R.string.status_schedule_expired_ago, relativeAge)
                    : getString(R.string.status_schedule_expired));
        } else if (lastUpdated > 0) {
            mStatusDotDrawable.setColor(ContextCompat.getColor(this, R.color.live_indicator_tint));
            mStatusTextView.setTextColor(mDefaultStatusTextColor);
            final long elapsedSeconds = Math.max(0L, Instant.now().getEpochSecond() - lastUpdated);
            if (elapsedSeconds < 60L) {
                mStatusTextView.setText(R.string.status_updated_just_now);
            } else {
                mStatusTextView.setText(getString(R.string.status_updated_ago, relativeAge));
            }
        } else {
            mStatusDotDrawable.setColor(mDefaultStatusTextColor);
            mStatusTextView.setTextColor(mDefaultStatusTextColor);
            mStatusTextView.setText(R.string.status_updating);
        }
    }

    @NonNull
    private String formatRelativeAge(final long epochSeconds) {
        final long elapsedSeconds = Math.max(0L, Instant.now().getEpochSecond() - epochSeconds);
        final long minutes = elapsedSeconds / 60L;
        if (minutes < 1L) {
            return getString(R.string.status_updated_just_now);
        }
        if (minutes < 60L) {
            return getString(R.string.time_ago_minutes, (int) minutes);
        }
        final int hours = (int) (minutes / 60L);
        return getString(R.string.time_ago_hours, hours);
    }

    private long computeUiTickIntervalMs() {
        final TransitViewModel.UiState state = mLastUiState;
        if (state == null || state.getArrivals().isEmpty()) {
            return UI_TICK_IDLE_MS;
        }
        final long nowSeconds = Instant.now().getEpochSecond();
        long soonestRemaining = Long.MAX_VALUE;
        for (final ArrivalInfo arrival : state.getArrivals()) {
            final long remaining = arrival.getArrivalTime() - nowSeconds;
            if (remaining < soonestRemaining) {
                soonestRemaining = remaining;
            }
        }
        if (soonestRemaining <= UI_TICK_IMMINENT_WINDOW_SECONDS) {
            return UI_TICK_IMMINENT_MS;
        }
        if (soonestRemaining <= UI_TICK_NORMAL_WINDOW_SECONDS) {
            return UI_TICK_NORMAL_MS;
        }
        return UI_TICK_IDLE_MS;
    }
}
