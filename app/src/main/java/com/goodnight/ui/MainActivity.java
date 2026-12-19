package com.goodnight.ui;

import android.content.DialogInterface;
import android.content.Intent;
import android.os.Bundle;
import android.text.TextUtils;
import android.view.MenuItem;
import android.view.View;
import android.widget.ImageView;
import android.widget.TextView;

import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.content.ContextCompat;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.goodnight.R;
import com.goodnight.model.AppControlRule;
import com.goodnight.model.ManagedAppDisplayItem;
import com.goodnight.policy.ControlPolicyCalculator;
import com.goodnight.policy.DeviceControlManager;
import com.goodnight.policy.InstalledAppsRepository;
import com.google.android.material.appbar.MaterialToolbar;
import com.google.android.material.button.MaterialButton;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.android.material.snackbar.Snackbar;

import java.util.List;

/**
 * 晚安喵主控界面：整页一屏展示，仅中间已管控应用列表支持滚动。
 */
public class MainActivity extends AppCompatActivity implements ManagedAppAdapter.OnManagedAppListener {

    private DeviceControlManager controlManager;
    private InstalledAppsRepository appsRepository;
    private ManagedAppAdapter managedAdapter;
    private int refreshGeneration = 0;

    private View rootView;
    private MaterialToolbar toolbarMain;
    private ImageView ivOwnerIcon;
    private TextView tvOwnerTitle;
    private TextView tvOwnerBadge;
    private TextView tvOwnerSummary;
    private MaterialButton btnActivationGuide;

    private TextView tvManagedCount;
    private View layoutManagedArea;
    private View layoutEmptyManaged;
    private View layoutBgAddHint;
    private RecyclerView rvManagedApps;

    private View rowReleaseAll;
    private TextView tvReleaseAllBadge;
    private View rowOwnerAction;
    private ImageView ivOwnerRowIcon;
    private TextView tvOwnerRowTitle;
    private TextView tvOwnerRowBadge;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);

        rootView = findViewById(R.id.root_main);
        UiInsetsHelper.applySystemBarPadding(rootView);

        controlManager = new DeviceControlManager(this);
        appsRepository = InstalledAppsRepository.getInstance(this);

        bindViews();
        setupManagedList();
        bindActions();
    }

    @Override
    protected void onResume() {
        super.onResume();
        refreshDashboardAsync(true);
    }

    @Override
    protected void onDestroy() {
        refreshGeneration++;
        rvManagedApps.setAdapter(null);
        super.onDestroy();
    }

    private void bindViews() {
        toolbarMain = findViewById(R.id.toolbar_main);
        ivOwnerIcon = findViewById(R.id.iv_owner_icon);
        tvOwnerTitle = findViewById(R.id.tv_owner_title);
        tvOwnerBadge = findViewById(R.id.tv_owner_badge);
        tvOwnerSummary = findViewById(R.id.tv_owner_summary);
        btnActivationGuide = findViewById(R.id.btn_activation_guide);

        tvManagedCount = findViewById(R.id.tv_managed_count);
        layoutManagedArea = findViewById(R.id.layout_managed_area);
        layoutEmptyManaged = findViewById(R.id.layout_empty_managed);
        layoutBgAddHint = findViewById(R.id.layout_bg_add_hint);
        rvManagedApps = findViewById(R.id.rv_managed_apps);

        rowReleaseAll = findViewById(R.id.row_release_all);
        tvReleaseAllBadge = findViewById(R.id.tv_release_all_badge);
        rowOwnerAction = findViewById(R.id.row_owner_action);
        ivOwnerRowIcon = findViewById(R.id.iv_owner_row_icon);
        tvOwnerRowTitle = findViewById(R.id.tv_owner_row_title);
        tvOwnerRowBadge = findViewById(R.id.tv_owner_row_badge);
    }

    private void setupManagedList() {
        managedAdapter = new ManagedAppAdapter(appsRepository, this);
        rvManagedApps.setLayoutManager(new LinearLayoutManager(this));
        rvManagedApps.setAdapter(managedAdapter);

        // 当应用较少且列表下方有足够空白时，显示半透明背景添加提示；空间不足时自动隐藏避免裁切
        View.OnLayoutChangeListener hintVisibilityUpdater =
                (v, left, top, right, bottom, oldLeft, oldTop, oldRight, oldBottom) ->
                        updateBgAddHintVisibility();
        layoutManagedArea.addOnLayoutChangeListener(hintVisibilityUpdater);
        rvManagedApps.addOnLayoutChangeListener(hintVisibilityUpdater);
    }

    private void updateBgAddHintVisibility() {
        if (rvManagedApps.getVisibility() != View.VISIBLE
                || layoutManagedArea.getWidth() <= 0
                || layoutManagedArea.getHeight() <= 0) {
            layoutBgAddHint.setVisibility(View.GONE);
            return;
        }
        layoutBgAddHint.measure(
                View.MeasureSpec.makeMeasureSpec(layoutManagedArea.getWidth(), View.MeasureSpec.AT_MOST),
                View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
        );
        int bufferPx = Math.round(8 * getResources().getDisplayMetrics().density);
        int requiredHeight = layoutBgAddHint.getMeasuredHeight() + bufferPx;
        int remaining = layoutManagedArea.getHeight() - rvManagedApps.getBottom();
        int targetVisibility = remaining >= requiredHeight ? View.VISIBLE : View.GONE;
        if (layoutBgAddHint.getVisibility() != targetVisibility) {
            layoutBgAddHint.setVisibility(targetVisibility);
        }
    }

    private void bindActions() {
        View.OnClickListener openPicker = v -> {
            if (!ensureDeviceOwner()) {
                return;
            }
            startActivity(new Intent(this, AppPickerActivity.class));
        };
        findViewById(R.id.btn_add_app).setOnClickListener(openPicker);
        layoutManagedArea.setOnClickListener(openPicker);
        layoutEmptyManaged.setOnClickListener(openPicker);
        btnActivationGuide.setOnClickListener(v -> showActivationGuide());

        toolbarMain.setOnMenuItemClickListener(item -> {
            if (item.getItemId() == R.id.action_lock_settings) {
                onLockSettingsClicked();
                return true;
            }
            return false;
        });
        rowReleaseAll.setOnClickListener(v -> confirmReleaseAll());
        rowOwnerAction.setOnClickListener(v -> onOwnerRowClicked());
    }

    // ---------------------------------------------------------------- UI 刷新

    private void refreshDashboardAsync(boolean checkUnfreeze) {
        final int gen = ++refreshGeneration;
        // 主线程首帧零 Binder 快速绑定缓存快照，随后后台线程异步核对真实系统状态
        applyDashboardSnapshot(controlManager.buildCachedDashboardSnapshot());

        appsRepository.executeBackground(() -> {
            DeviceControlManager.DashboardSnapshot snapshot =
                    controlManager.refreshDashboardSync(checkUnfreeze);
            appsRepository.postToMain(() -> {
                if (isFinishing() || isDestroyed() || gen != refreshGeneration) {
                    return;
                }
                if (!snapshot.unfrozenNames.isEmpty()) {
                    Snackbar.make(
                            rootView,
                            getString(R.string.msg_unfrozen_apps,
                                    TextUtils.join("、", snapshot.unfrozenNames)),
                            Snackbar.LENGTH_LONG
                    ).show();
                }
                applyDashboardSnapshot(snapshot);
            });
        });
    }

    private void applyDashboardSnapshot(DeviceControlManager.DashboardSnapshot snapshot) {
        refreshOwnerHeader(snapshot.deviceOwner, snapshot.items.size());
        refreshManagedSection(snapshot.items);
        refreshSecurityRows(
                snapshot.deviceOwner, snapshot.globalActionsLocked, snapshot.lockEligibility);
    }

    private void refreshOwnerHeader(boolean isOwner, int managedCount) {
        if (isOwner) {
            ivOwnerIcon.setImageResource(R.drawable.ic_shield_check);
            ivOwnerIcon.setColorFilter(ContextCompat.getColor(this, R.color.state_ok));
            tvOwnerTitle.setText(R.string.owner_status_active_title);
            UiStyleHelper.stylePill(tvOwnerBadge, R.string.owner_status_active_badge,
                    R.color.state_ok, R.color.state_ok_soft);
            tvOwnerSummary.setText(getString(R.string.owner_status_active_summary, managedCount));
            btnActivationGuide.setVisibility(View.GONE);
        } else {
            ivOwnerIcon.setImageResource(R.drawable.ic_shield_alert);
            ivOwnerIcon.setColorFilter(ContextCompat.getColor(this, R.color.state_warn));
            tvOwnerTitle.setText(R.string.owner_status_inactive_title);
            UiStyleHelper.stylePill(tvOwnerBadge, R.string.owner_status_inactive_badge,
                    R.color.state_warn, R.color.state_warn_soft);
            tvOwnerSummary.setText(R.string.owner_status_inactive_summary);
            btnActivationGuide.setVisibility(View.VISIBLE);
        }
    }

    private void refreshManagedSection(List<ManagedAppDisplayItem> items) {
        tvManagedCount.setText(getString(R.string.managed_count_format, items.size()));
        managedAdapter.submitList(items, () -> rvManagedApps.post(this::updateBgAddHintVisibility));

        boolean empty = items.isEmpty();
        layoutEmptyManaged.setVisibility(empty ? View.VISIBLE : View.GONE);
        rvManagedApps.setVisibility(empty ? View.GONE : View.VISIBLE);
        if (empty) {
            layoutBgAddHint.setVisibility(View.GONE);
        }
    }

    private void refreshSecurityRows(
            boolean isOwner,
            boolean globalLocked,
            ControlPolicyCalculator.LockEligibility lockEligibility
    ) {
        MenuItem lockMenuItem = toolbarMain.getMenu().findItem(R.id.action_lock_settings);
        if (lockMenuItem != null) {
            if (lockEligibility == ControlPolicyCalculator.LockEligibility.ALREADY_LOCKED) {
                lockMenuItem.setTitle(R.string.menu_lock_settings_locked);
            } else if (lockEligibility == ControlPolicyCalculator.LockEligibility.CAN_LOCK && globalLocked) {
                lockMenuItem.setTitle(R.string.menu_lock_settings_has_new);
            } else {
                lockMenuItem.setTitle(R.string.menu_lock_settings_danger);
            }
        }

        if (globalLocked) {
            tvReleaseAllBadge.setVisibility(View.VISIBLE);
            UiStyleHelper.stylePill(tvReleaseAllBadge, R.string.badge_locked,
                    R.color.state_warn, R.color.state_warn_soft);
            rowReleaseAll.setAlpha(0.6f);
        } else {
            tvReleaseAllBadge.setVisibility(View.GONE);
            rowReleaseAll.setAlpha(1.0f);
        }

        if (isOwner) {
            ivOwnerRowIcon.setImageResource(R.drawable.ic_shield_alert);
            ivOwnerRowIcon.setColorFilter(ContextCompat.getColor(this, R.color.state_danger));
            tvOwnerRowTitle.setText(R.string.item_owner_remove_title);
            if (globalLocked) {
                tvOwnerRowBadge.setVisibility(View.VISIBLE);
                UiStyleHelper.stylePill(tvOwnerRowBadge, R.string.badge_locked,
                        R.color.state_warn, R.color.state_warn_soft);
                rowOwnerAction.setAlpha(0.6f);
            } else {
                tvOwnerRowBadge.setVisibility(View.GONE);
                rowOwnerAction.setAlpha(1.0f);
            }
        } else {
            ivOwnerRowIcon.setImageResource(R.drawable.ic_shield_check);
            ivOwnerRowIcon.setColorFilter(ContextCompat.getColor(this, R.color.brand_primary));
            tvOwnerRowTitle.setText(R.string.item_owner_activate_title);
            tvOwnerRowBadge.setVisibility(View.GONE);
            rowOwnerAction.setAlpha(1.0f);
        }
    }

    // ---------------------------------------------------------------- 已管控应用列表回调

    @Override
    public void onCardClick(ManagedAppDisplayItem item) {
        if (!ensureDeviceOwner()) {
            return;
        }
        AppRuleBottomSheet.showForManager(
                this,
                controlManager,
                appsRepository,
                item.getPackageName(),
                item.getLabel(),
                () -> refreshDashboardAsync(false)
        );
    }

    @Override
    public void onRemoveClick(ManagedAppDisplayItem item) {
        if (!ensureDeviceOwner()) {
            return;
        }
        if (item.getRule().isLocked()) {
            Snackbar.make(rootView,
                    getString(R.string.msg_rule_locked_blocked, item.getLabel()),
                    Snackbar.LENGTH_SHORT).show();
            return;
        }
        removeWithUndo(item);
    }

    @Override
    public void onCheckUnfreezeClick() {
        refreshDashboardAsync(true);
    }

    @Override
    public void onErrorDetailClick(ManagedAppDisplayItem item) {
        new MaterialAlertDialogBuilder(this)
                .setTitle(getString(R.string.dialog_error_detail_title, item.getLabel()))
                .setMessage(item.getRule().getLastError())
                .setPositiveButton(R.string.action_close, null)
                .show();
    }

    @Override
    public void onRetryClick(ManagedAppDisplayItem item) {
        if (!ensureDeviceOwner()) {
            return;
        }
        DeviceControlManager.OperationResult result = controlManager.retryRule(item.getPackageName());
        refreshDashboardAsync(false);
        if (result.isSuccess()) {
            Snackbar.make(rootView, getString(R.string.msg_rule_saved, item.getLabel()), Snackbar.LENGTH_SHORT).show();
        } else {
            Snackbar.make(rootView, result.getErrorMessage(), Snackbar.LENGTH_LONG).show();
        }
    }

    private void removeWithUndo(ManagedAppDisplayItem item) {
        AppControlRule snapshot = item.getRule();
        DeviceControlManager.OperationResult result = controlManager.removeRule(item.getPackageName());
        refreshDashboardAsync(false);
        if (!result.isSuccess()) {
            Snackbar.make(rootView, result.getErrorMessage(), Snackbar.LENGTH_LONG).show();
            return;
        }
        Snackbar.make(rootView, getString(R.string.msg_rule_removed, item.getLabel()), Snackbar.LENGTH_LONG)
                .setAction(R.string.action_undo, v -> {
                    DeviceControlManager.OperationResult restored = controlManager.restoreRule(snapshot);
                    refreshDashboardAsync(false);
                    if (!restored.isSuccess()) {
                        Snackbar.make(rootView, restored.getErrorMessage(), Snackbar.LENGTH_LONG).show();
                    }
                })
                .show();
    }

    // ---------------------------------------------------------------- 设备与安全设置

    private void onLockSettingsClicked() {
        if (!ensureDeviceOwner()) {
            return;
        }
        ControlPolicyCalculator.LockEligibility eligibility = controlManager.getLockEligibility();
        if (eligibility == ControlPolicyCalculator.LockEligibility.NEED_AT_LEAST_ONE_APP) {
            Snackbar.make(rootView, R.string.msg_lock_need_app, Snackbar.LENGTH_SHORT).show();
            return;
        }
        if (eligibility == ControlPolicyCalculator.LockEligibility.ALREADY_LOCKED) {
            Snackbar.make(rootView, R.string.msg_all_already_locked, Snackbar.LENGTH_SHORT).show();
            return;
        }

        // 第一步：说明本次锁定范围
        ConfirmActionDialog.show(
                this,
                R.drawable.ic_lock,
                R.color.state_warn,
                R.string.dialog_lock_settings_title,
                new int[]{
                        R.string.dialog_lock_settings_b1,
                        R.string.dialog_lock_settings_b2,
                        R.string.dialog_lock_settings_b3
                },
                R.string.dialog_lock_settings_next,
                false,
                this::confirmLockSettingsExtremeDanger
        );
    }

    private void confirmLockSettingsExtremeDanger() {
        // 第二步：极度危险不可逆风险二次确认
        ConfirmActionDialog.show(
                this,
                R.drawable.ic_warning,
                R.color.state_danger,
                R.string.dialog_lock_danger_title,
                new int[]{
                        R.string.dialog_lock_danger_b1,
                        R.string.dialog_lock_danger_b2,
                        R.string.dialog_lock_danger_b3
                },
                R.string.dialog_lock_danger_confirm,
                true,
                () -> {
                    DeviceControlManager.OperationResult result = controlManager.lockCurrentSettings();
                    refreshDashboardAsync(false);
                    if (result.isSuccess()) {
                        Snackbar.make(rootView, R.string.msg_settings_locked, Snackbar.LENGTH_SHORT).show();
                    } else {
                        Snackbar.make(rootView, result.getErrorMessage(), Snackbar.LENGTH_LONG).show();
                    }
                }
        );
    }

    private void confirmReleaseAll() {
        if (!ensureDeviceOwner()) {
            return;
        }
        if (controlManager.isGlobalActionsLocked()) {
            Snackbar.make(rootView, R.string.msg_global_action_locked, Snackbar.LENGTH_SHORT).show();
            return;
        }
        ConfirmActionDialog.show(
                this,
                R.drawable.ic_lock_open,
                R.color.brand_primary,
                R.string.dialog_release_all_title,
                new int[]{
                        R.string.dialog_release_all_b1,
                        R.string.dialog_release_all_b2
                },
                R.string.dialog_release_all_confirm,
                false,
                () -> {
                    DeviceControlManager.OperationResult result = controlManager.releaseAllRestrictions();
                    refreshDashboardAsync(false);
                    if (result.isSuccess()) {
                        Snackbar.make(rootView, R.string.msg_release_all_done, Snackbar.LENGTH_SHORT).show();
                    } else {
                        Snackbar.make(rootView, R.string.msg_release_partial_fail, Snackbar.LENGTH_LONG).show();
                    }
                }
        );
    }

    private void onOwnerRowClicked() {
        if (!controlManager.isDeviceOwner()) {
            showActivationGuide();
            return;
        }
        if (controlManager.isGlobalActionsLocked()) {
            Snackbar.make(rootView, R.string.msg_global_action_locked, Snackbar.LENGTH_SHORT).show();
            return;
        }
        AlertDialog dialog = new MaterialAlertDialogBuilder(this)
                .setTitle(R.string.dialog_remove_owner_title)
                .setMessage(R.string.dialog_remove_owner_message)
                .setPositiveButton(R.string.dialog_remove_owner_confirm, (d, which) -> {
                    DeviceControlManager.OperationResult result = controlManager.removeDeviceOwner();
                    refreshDashboardAsync(false);
                    if (result.isSuccess()) {
                        Snackbar.make(rootView, R.string.msg_owner_removed, Snackbar.LENGTH_SHORT).show();
                    } else {
                        String msg = result.getErrorMessage() == null
                                ? getString(R.string.msg_owner_remove_blocked)
                                : getString(R.string.msg_owner_remove_failed, result.getErrorMessage());
                        Snackbar.make(rootView, msg, Snackbar.LENGTH_LONG).show();
                    }
                })
                .setNegativeButton(R.string.action_cancel, null)
                .create();
        dialog.show();
        dialog.getButton(DialogInterface.BUTTON_POSITIVE)
                .setTextColor(ContextCompat.getColor(this, R.color.state_danger));
    }

    private boolean ensureDeviceOwner() {
        if (controlManager.isDeviceOwner()) {
            return true;
        }
        showActivationGuide();
        return false;
    }

    private void showActivationGuide() {
        ActivationGuideBottomSheet.show(this, rootView, controlManager.buildAdbActivateCommand());
    }
}
