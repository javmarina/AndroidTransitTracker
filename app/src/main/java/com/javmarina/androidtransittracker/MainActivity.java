package com.javmarina.androidtransittracker;

import android.content.res.Configuration;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.View;
import android.widget.TextView;

import androidx.activity.EdgeToEdge;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.core.view.WindowInsetsControllerCompat;
import androidx.lifecycle.ViewModelProvider;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.google.android.material.button.MaterialButton;
import com.google.android.material.floatingactionbutton.FloatingActionButton;
import com.google.android.material.snackbar.Snackbar;
import com.javmarina.androidtransittracker.adapter.ArrivalInfoAdapter;
import com.javmarina.androidtransittracker.model.ArrivalInfo;
import com.javmarina.androidtransittracker.ui.AddStationBottomSheet;
import com.javmarina.androidtransittracker.ui.StationManagerBottomSheet;

import java.util.List;

public class MainActivity extends AppCompatActivity {

    private static final long UI_TICK_INTERVAL_MS = 15_000L;

    private View mRootView;
    private RecyclerView mRecyclerView;
    private View mEmptyStateContainer;
    private TextView mEmptyView;
    private MaterialButton mAddStationEmptyButton;
    private View mLoadingStateContainer;
    private TextView mLoadingTitleText;
    private TextView mLoadingDetailText;
    private FloatingActionButton mManageStationsFab;
    private ArrivalInfoAdapter mAdapter;
    private TransitViewModel mViewModel;

    private final Handler mMainHandler = new Handler(Looper.getMainLooper());
    private final Runnable mUiTickRunnable = new Runnable() {
        @Override
        public void run() {
            if (isFinishing() || isDestroyed()) {
                return;
            }
            mViewModel.pruneExpiredArrivals();
            mAdapter.refreshRemainingTimes();
            mMainHandler.postDelayed(this, UI_TICK_INTERVAL_MS);
        }
    };

    @Override
    protected void onCreate(@Nullable final Bundle savedInstanceState) {
        EdgeToEdge.enable(this);
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);

        mRootView = findViewById(R.id.main);
        ViewCompat.setOnApplyWindowInsetsListener(mRootView, (view, windowInsets) -> {
            final int insetTypes = isInMultiWindowMode()
                    ? WindowInsetsCompat.Type.systemBars() | WindowInsetsCompat.Type.displayCutout()
                    : WindowInsetsCompat.Type.displayCutout();
            final Insets insets = windowInsets.getInsets(insetTypes);
            view.setPadding(insets.left, insets.top, insets.right, insets.bottom);
            return WindowInsetsCompat.CONSUMED;
        });
        updateSystemBarsVisibility(isInMultiWindowMode());

        mRecyclerView = findViewById(R.id.recyclerView);
        mEmptyStateContainer = findViewById(R.id.emptyStateContainer);
        mEmptyView = findViewById(R.id.emptyView);
        mAddStationEmptyButton = findViewById(R.id.addStationEmptyButton);
        mLoadingStateContainer = findViewById(R.id.loadingStateContainer);
        mLoadingTitleText = findViewById(R.id.loadingTitleText);
        mLoadingDetailText = findViewById(R.id.loadingDetailText);
        mManageStationsFab = findViewById(R.id.manageStationsFab);

        mRecyclerView.setLayoutManager(new LinearLayoutManager(this));
        mAdapter = new ArrivalInfoAdapter();
        mRecyclerView.setAdapter(mAdapter);

        mAddStationEmptyButton.setOnClickListener(v -> showAddStationSheet());
        mManageStationsFab.setOnClickListener(v -> showStationManagerSheet());

        mViewModel = new ViewModelProvider(this).get(TransitViewModel.class);
        mViewModel.getUiState().observe(this, this::renderUiState);
        mViewModel.getErrorMessage().observe(this, errorMessage -> {
            if (errorMessage != null) {
                Snackbar.make(mRootView, errorMessage, Snackbar.LENGTH_LONG)
                        .setAnchorView(mManageStationsFab)
                        .show();
                mViewModel.clearErrorMessage();
            }
        });
    }

    @Override
    protected void onStart() {
        super.onStart();
        mViewModel.startUpdates();
        mMainHandler.removeCallbacks(mUiTickRunnable);
        mMainHandler.postDelayed(mUiTickRunnable, UI_TICK_INTERVAL_MS);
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
    }

    @Override
    public void onWindowFocusChanged(final boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (hasFocus) {
            updateSystemBarsVisibility(isInMultiWindowMode());
        }
    }

    @Override
    public void onMultiWindowModeChanged(
            final boolean isInMultiWindowMode,
            @NonNull final Configuration newConfig
    ) {
        super.onMultiWindowModeChanged(isInMultiWindowMode, newConfig);
        updateSystemBarsVisibility(isInMultiWindowMode);
    }

    private void updateSystemBarsVisibility(final boolean inMultiWindow) {
        final WindowInsetsControllerCompat controller =
                WindowCompat.getInsetsController(getWindow(), getWindow().getDecorView());
        if (inMultiWindow) {
            controller.show(WindowInsetsCompat.Type.systemBars());
        } else {
            controller.setSystemBarsBehavior(
                    WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            );
            controller.hide(WindowInsetsCompat.Type.systemBars());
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
}
