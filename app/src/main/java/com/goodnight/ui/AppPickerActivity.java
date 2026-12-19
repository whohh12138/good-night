package com.goodnight.ui;

import android.os.Bundle;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.View;
import android.widget.EditText;
import android.widget.TextView;

import androidx.appcompat.app.AppCompatActivity;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.goodnight.R;
import com.goodnight.model.AppControlRule;
import com.goodnight.model.InstalledAppInfo;
import com.goodnight.policy.DeviceControlManager;
import com.goodnight.policy.InstalledAppsRepository;
import com.google.android.material.appbar.MaterialToolbar;
import com.google.android.material.chip.ChipGroup;
import com.google.android.material.snackbar.Snackbar;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * 手机已安装应用选择页：支持名称/包名搜索与筛选，点击任意应用即可自由配置两项管控能力。
 */
public class AppPickerActivity extends AppCompatActivity {

    private enum FilterMode {
        USER_ONLY,
        ALL_LAUNCHABLE,
        MANAGED_ONLY
    }

    private DeviceControlManager controlManager;
    private InstalledAppsRepository appsRepository;
    private InstalledAppAdapter adapter;

    private View rootView;
    private View layoutLoading;
    private TextView tvEmpty;
    private RecyclerView rvApps;

    private final List<InstalledAppInfo> allApps = new ArrayList<>();
    private final Map<String, Boolean> managedLockedMap = new HashMap<>();
    private FilterMode currentFilter = FilterMode.USER_ONLY;
    private String searchQuery = "";

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_app_picker);

        rootView = findViewById(R.id.root_picker);
        UiInsetsHelper.applySystemBarPadding(rootView);

        controlManager = new DeviceControlManager(this);
        appsRepository = InstalledAppsRepository.getInstance(this);

        MaterialToolbar toolbar = findViewById(R.id.toolbar);
        toolbar.setNavigationOnClickListener(v -> finish());

        layoutLoading = findViewById(R.id.layout_loading);
        tvEmpty = findViewById(R.id.tv_empty);
        rvApps = findViewById(R.id.rv_apps);

        adapter = new InstalledAppAdapter(appsRepository, this::onAppClicked);
        rvApps.setLayoutManager(new LinearLayoutManager(this));
        rvApps.setAdapter(adapter);

        EditText etSearch = findViewById(R.id.et_search);
        etSearch.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {
            }

            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {
                searchQuery = s == null ? "" : s.toString().trim().toLowerCase(Locale.ROOT);
                applyFilter();
            }

            @Override
            public void afterTextChanged(Editable s) {
            }
        });

        ChipGroup chipGroup = findViewById(R.id.chip_group_filter);
        chipGroup.setOnCheckedStateChangeListener((group, checkedIds) -> {
            if (checkedIds.isEmpty()) {
                return;
            }
            int id = checkedIds.get(0);
            if (id == R.id.chip_all_apps) {
                currentFilter = FilterMode.ALL_LAUNCHABLE;
            } else if (id == R.id.chip_managed_apps) {
                currentFilter = FilterMode.MANAGED_ONLY;
            } else {
                currentFilter = FilterMode.USER_ONLY;
            }
            applyFilter();
        });

        refreshManagedSet();
        loadInstalledApps();
    }

    @Override
    protected void onDestroy() {
        rvApps.setAdapter(null);
        rvApps.getRecycledViewPool().clear();
        allApps.clear();
        appsRepository.trimPickerCaches(managedLockedMap.keySet());
        managedLockedMap.clear();
        super.onDestroy();
    }

    private void loadInstalledApps() {
        layoutLoading.setVisibility(View.VISIBLE);
        tvEmpty.setVisibility(View.GONE);
        appsRepository.loadLaunchableAppsAsync(apps -> {
            if (isFinishing() || isDestroyed()) {
                return;
            }
            layoutLoading.setVisibility(View.GONE);
            allApps.clear();
            allApps.addAll(apps);
            applyFilter();
        });
    }

    private void refreshManagedSet() {
        managedLockedMap.clear();
        for (AppControlRule rule : controlManager.getAllRules()) {
            managedLockedMap.put(rule.getPackageName(), rule.isLocked());
        }
    }

    private void applyFilter() {
        List<InstalledAppAdapter.PickerItem> filtered = new ArrayList<>();
        for (InstalledAppInfo app : allApps) {
            Boolean lockedObj = managedLockedMap.get(app.getPackageName());
            boolean isManaged = lockedObj != null;
            boolean isLocked = Boolean.TRUE.equals(lockedObj);
            if (currentFilter == FilterMode.USER_ONLY && app.isSystemApp()) {
                continue;
            }
            if (currentFilter == FilterMode.MANAGED_ONLY && !isManaged) {
                continue;
            }
            if (!searchQuery.isEmpty()) {
                boolean matchLabel = app.getLabel().toLowerCase(Locale.ROOT).contains(searchQuery);
                boolean matchPkg = app.getPackageName().toLowerCase(Locale.ROOT).contains(searchQuery);
                if (!matchLabel && !matchPkg) {
                    continue;
                }
            }
            filtered.add(new InstalledAppAdapter.PickerItem(app, isManaged, isLocked));
        }
        adapter.submitList(filtered);
        if (layoutLoading.getVisibility() != View.VISIBLE) {
            tvEmpty.setVisibility(filtered.isEmpty() ? View.VISIBLE : View.GONE);
        }
    }

    private void onAppClicked(InstalledAppInfo app) {
        if (!controlManager.isDeviceOwner()) {
            Snackbar.make(rootView, R.string.msg_activate_first, Snackbar.LENGTH_SHORT).show();
            return;
        }
        AppRuleBottomSheet.showForManager(
                this,
                controlManager,
                appsRepository,
                app.getPackageName(),
                app.getLabel(),
                () -> {
                    refreshManagedSet();
                    applyFilter();
                }
        );
    }
}
