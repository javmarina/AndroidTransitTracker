package com.javmarina.androidtransittracker.ui;

import android.content.res.Configuration;
import android.os.Build;
import android.os.Bundle;
import android.text.Editable;
import android.text.TextWatcher;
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
import androidx.recyclerview.widget.GridLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.google.android.material.appbar.MaterialToolbar;
import com.google.android.material.button.MaterialButton;
import com.google.android.material.textfield.TextInputEditText;
import com.javmarina.androidtransittracker.R;
import com.javmarina.androidtransittracker.adapter.TransitSystemPickerAdapter;
import com.javmarina.androidtransittracker.data.SelectedSystemsStore;
import com.javmarina.androidtransittracker.data.TransitSystemRepository;
import com.javmarina.androidtransittracker.model.TransitSystem;
import com.javmarina.androidtransittracker.util.TextNormalizationUtils;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

public class TransitSystemPickerActivity extends AppCompatActivity {

    private static final String STATE_SELECTED_IDS = "selected_system_ids";

    private static final class IndexedSystem {
        @NonNull
        final TransitSystem system;
        @NonNull
        final String sortCity;
        @NonNull
        final String sortName;
        @NonNull
        final String searchableText;

        IndexedSystem(@NonNull final TransitSystem system) {
            this.system = system;
            this.sortCity = TextNormalizationUtils.normalizeForSearch(system.getCity());
            this.sortName = TextNormalizationUtils.normalizeForSearch(system.getName());
            this.searchableText = this.sortName
                    + " "
                    + this.sortCity
                    + " "
                    + TextNormalizationUtils.normalizeForSearch(system.getId());
        }
    }

    private SelectedSystemsStore mSelectedSystemsStore;
    private TransitSystemPickerAdapter mAdapter;
    private MaterialToolbar mToolbar;
    private TextInputEditText mSearchEditText;
    private RecyclerView mRecyclerView;
    private TextView mEmptyText;

    private final List<IndexedSystem> mAllSystems = new ArrayList<>();
    private final Set<String> mDraftSelectedIds = new LinkedHashSet<>();

    @Override
    protected void onCreate(@Nullable final Bundle savedInstanceState) {
        EdgeToEdge.enable(this);
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_transit_system_picker);

        mSelectedSystemsStore = new SelectedSystemsStore(this);

        final View rootView = findViewById(R.id.transitSystemPickerRoot);
        mToolbar = findViewById(R.id.pickerToolbar);
        final MaterialButton saveButton = findViewById(R.id.saveSystemsButton);
        mSearchEditText = findViewById(R.id.systemSearchEditText);
        mRecyclerView = findViewById(R.id.systemsRecyclerView);
        mEmptyText = findViewById(R.id.systemsEmptyText);

        final int baseListPaddingLeft = mRecyclerView.getPaddingLeft();
        final int baseListPaddingTop = mRecyclerView.getPaddingTop();
        final int baseListPaddingRight = mRecyclerView.getPaddingRight();
        final int baseListPaddingBottom = mRecyclerView.getPaddingBottom();

        ViewCompat.setOnApplyWindowInsetsListener(rootView, (v, windowInsets) -> {
            final int barInsetTypes = isMultiWindow()
                    ? WindowInsetsCompat.Type.systemBars()
                            | WindowInsetsCompat.Type.displayCutout()
                            | WindowInsetsCompat.Type.ime()
                    : WindowInsetsCompat.Type.displayCutout() | WindowInsetsCompat.Type.ime();
            final Insets insets = windowInsets.getInsets(barInsetTypes);
            v.setPadding(insets.left, insets.top, insets.right, 0);
            mRecyclerView.setPadding(
                    baseListPaddingLeft,
                    baseListPaddingTop,
                    baseListPaddingRight,
                    baseListPaddingBottom + insets.bottom
            );
            return WindowInsetsCompat.CONSUMED;
        });
        updateSystemBarsVisibility(isMultiWindow());

        loadAllSystems();
        initDraftSelection(savedInstanceState);

        mToolbar.setNavigationOnClickListener(v -> finish());
        saveButton.setOnClickListener(v -> {
            mSelectedSystemsStore.saveSelectedSystemIds(new ArrayList<>(mDraftSelectedIds));
            setResult(RESULT_OK);
            finish();
        });

        mAdapter = new TransitSystemPickerAdapter(this::toggleSystem);
        final int spanCount = Math.max(1, getResources().getInteger(R.integer.system_picker_span_count));
        mRecyclerView.setLayoutManager(new GridLayoutManager(this, spanCount));
        mRecyclerView.setHasFixedSize(false);
        mRecyclerView.setAdapter(mAdapter);

        mSearchEditText.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(final CharSequence s, final int start, final int count, final int after) {
            }

            @Override
            public void onTextChanged(final CharSequence s, final int start, final int before, final int count) {
                applyFilter();
            }

            @Override
            public void afterTextChanged(final Editable s) {
            }
        });

        updateSelectionSubtitle();
        applyFilter();
    }

    @Override
    protected void onSaveInstanceState(@NonNull final Bundle outState) {
        super.onSaveInstanceState(outState);
        outState.putStringArrayList(STATE_SELECTED_IDS, new ArrayList<>(mDraftSelectedIds));
    }

    @Override
    public void onWindowFocusChanged(final boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (hasFocus) {
            updateSystemBarsVisibility(isMultiWindow());
        }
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

    private void loadAllSystems() {
        mAllSystems.clear();
        for (final TransitSystem system : TransitSystemRepository.getSystems(this)) {
            mAllSystems.add(new IndexedSystem(system));
        }
        mAllSystems.sort(
                Comparator.comparing((IndexedSystem s) -> s.sortCity)
                        .thenComparing(s -> s.sortName)
        );
    }

    private void initDraftSelection(@Nullable final Bundle savedInstanceState) {
        mDraftSelectedIds.clear();
        if (savedInstanceState != null) {
            final ArrayList<String> restored = savedInstanceState.getStringArrayList(STATE_SELECTED_IDS);
            if (restored != null) {
                mDraftSelectedIds.addAll(restored);
                return;
            }
        }
        mDraftSelectedIds.addAll(mSelectedSystemsStore.loadSelectedSystemIds());
    }

    private void toggleSystem(@NonNull final TransitSystem system) {
        final String id = system.getId();
        if (!mDraftSelectedIds.remove(id)) {
            mDraftSelectedIds.add(id);
        }
        updateSelectionSubtitle();
        applyFilter();
    }

    private void updateSelectionSubtitle() {
        final int count = mDraftSelectedIds.size();
        if (count > 0) {
            mToolbar.setSubtitle(getResources().getQuantityString(
                    R.plurals.selected_systems_count,
                    count,
                    count
            ));
        } else {
            mToolbar.setSubtitle(null);
        }
    }

    private void applyFilter() {
        final CharSequence raw = mSearchEditText.getText();
        final String normalizedQuery = TextNormalizationUtils.normalizeForSearch(
                raw != null ? raw.toString().trim() : ""
        );
        final String[] tokens = normalizedQuery.isEmpty()
                ? new String[0]
                : normalizedQuery.split("\\s+");

        final List<TransitSystemPickerAdapter.Item> filtered = new ArrayList<>();
        for (final IndexedSystem indexed : mAllSystems) {
            if (matchesAllTokens(indexed.searchableText, tokens)) {
                filtered.add(new TransitSystemPickerAdapter.Item(
                        indexed.system,
                        mDraftSelectedIds.contains(indexed.system.getId())
                ));
            }
        }

        mAdapter.submitList(filtered);
        final boolean isEmpty = filtered.isEmpty();
        mEmptyText.setVisibility(isEmpty ? View.VISIBLE : View.GONE);
        mRecyclerView.setVisibility(isEmpty ? View.GONE : View.VISIBLE);
    }

    private static boolean matchesAllTokens(
            @NonNull final String searchableText,
            @NonNull final String[] tokens
    ) {
        for (final String token : tokens) {
            if (!token.isEmpty() && !searchableText.contains(token)) {
                return false;
            }
        }
        return true;
    }
}
