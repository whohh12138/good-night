package com.goodnight.ui;

import android.content.Context;
import android.content.res.Resources;
import android.os.Bundle;
import android.text.format.DateFormat;
import android.util.TypedValue;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.fragment.app.Fragment;
import androidx.fragment.app.FragmentActivity;
import androidx.fragment.app.FragmentManager;

import com.goodnight.R;
import com.goodnight.model.AppControlRule;
import com.goodnight.model.ControlMode;
import com.goodnight.model.ScheduleTimeRange;
import com.goodnight.policy.DeviceControlManager;
import com.goodnight.policy.InstalledAppsRepository;
import com.google.android.material.bottomsheet.BottomSheetDialog;
import com.google.android.material.button.MaterialButton;
import com.google.android.material.chip.Chip;
import com.google.android.material.chip.ChipGroup;
import com.google.android.material.switchmaterial.SwitchMaterial;
import com.google.android.material.timepicker.MaterialTimePicker;
import com.google.android.material.timepicker.TimeFormat;

import java.util.ArrayList;
import java.util.Calendar;
import java.util.Collections;
import java.util.List;
import java.util.function.IntConsumer;

/**
 * 单应用管控规则底部弹窗：三项互斥开关（完全禁止 / 3/5 分钟 / 定时段冻结），锁定时转为只读态。
 */
public final class AppRuleBottomSheet {

    public interface OnRuleActionListener {
        DeviceControlManager.OperationResult onApplyImmediate(
                String packageName,
                ControlMode targetMode,
                List<ScheduleTimeRange> scheduleRanges
        );

        DeviceControlManager.OperationResult onRemoveImmediate(String packageName);

        AppControlRule getLatestRule(String packageName);
    }

    private AppRuleBottomSheet() {
    }

    public static void showForManager(
            FragmentActivity activity,
            DeviceControlManager controlManager,
            InstalledAppsRepository appsRepository,
            String packageName,
            String appLabel,
            Runnable onChanged
    ) {
        show(
                activity,
                appsRepository,
                packageName,
                appLabel,
                controlManager.getRule(packageName),
                new OnRuleActionListener() {
                    @Override
                    public DeviceControlManager.OperationResult onApplyImmediate(
                            String pkg,
                            ControlMode targetMode,
                            List<ScheduleTimeRange> scheduleRanges
                    ) {
                        DeviceControlManager.OperationResult result =
                                controlManager.applyRule(pkg, targetMode, scheduleRanges);
                        onChanged.run();
                        return result;
                    }

                    @Override
                    public DeviceControlManager.OperationResult onRemoveImmediate(String pkg) {
                        DeviceControlManager.OperationResult result = controlManager.removeRule(pkg);
                        onChanged.run();
                        return result;
                    }

                    @Override
                    public AppControlRule getLatestRule(String pkg) {
                        return controlManager.getRule(pkg);
                    }
                }
        );
    }

    public static void show(
            FragmentActivity activity,
            InstalledAppsRepository appsRepository,
            String packageName,
            String appLabel,
            AppControlRule existingRule,
            OnRuleActionListener listener
    ) {
        if (activity == null || activity.isFinishing() || activity.isDestroyed()) {
            return;
        }

        BottomSheetDialog dialog = new BottomSheetDialog(activity);
        View root = LayoutInflater.from(activity).inflate(R.layout.bottom_sheet_app_rule, null);
        dialog.setContentView(root);
        UiInsetsHelper.prepareBottomSheet(dialog, root);

        ImageView ivIcon = root.findViewById(R.id.iv_sheet_icon);
        TextView tvName = root.findViewById(R.id.tv_sheet_app_name);
        TextView tvPkg = root.findViewById(R.id.tv_sheet_package);

        View cardBlock = root.findViewById(R.id.card_rule_block);
        View cardTimed = root.findViewById(R.id.card_rule_timed);
        View cardScheduled = root.findViewById(R.id.card_rule_scheduled);
        View rowScheduledHeader = root.findViewById(R.id.row_scheduled_header);

        SwitchMaterial switchBlock = root.findViewById(R.id.switch_block_open);
        SwitchMaterial switchTimed = root.findViewById(R.id.switch_timed_control);
        SwitchMaterial switchScheduled = root.findViewById(R.id.switch_scheduled_freeze);

        View layoutScheduleEditor = root.findViewById(R.id.layout_schedule_editor);
        ChipGroup chipGroupRanges = root.findViewById(R.id.chip_group_ranges);
        MaterialButton btnAddTimeRange = root.findViewById(R.id.btn_add_time_range);

        TextView tvCooldownNote = root.findViewById(R.id.tv_cooldown_note);
        TextView tvSheetError = root.findViewById(R.id.tv_sheet_error);
        TextView tvLockedBanner = root.findViewById(R.id.tv_locked_banner);

        appsRepository.bindIcon(ivIcon, packageName);
        tvName.setText(appLabel);
        tvPkg.setText(packageName);

        ControlMode initialMode = existingRule != null ? existingRule.getMode() : ControlMode.NONE;
        List<ScheduleTimeRange> currentRanges = new ArrayList<>(
                existingRule != null ? existingRule.getScheduleRanges() : Collections.emptyList());
        boolean isLocked = existingRule != null && existingRule.isLocked();

        final ControlMode[] currentMode = {initialMode};
        final boolean[] isSyncing = {false};

        Runnable syncSwitches = () -> {
            isSyncing[0] = true;
            switchBlock.setChecked(currentMode[0] == ControlMode.BLOCK_OPEN);
            switchTimed.setChecked(currentMode[0] == ControlMode.TIMED_QUOTA);
            switchScheduled.setChecked(currentMode[0] == ControlMode.SCHEDULED_FREEZE);
            isSyncing[0] = false;
        };

        Runnable refreshDynamicViews = new Runnable() {
            @Override
            public void run() {
                AppControlRule latest = listener.getLatestRule(packageName);
                bindCooldownNote(activity, tvCooldownNote, latest);
                boolean showScheduleEditor = currentMode[0] == ControlMode.SCHEDULED_FREEZE;
                layoutScheduleEditor.setVisibility(showScheduleEditor ? View.VISIBLE : View.GONE);
                renderRangeChips(
                        activity,
                        chipGroupRanges,
                        currentRanges,
                        isLocked,
                        range -> pickAndSaveTimeRange(
                                activity,
                                range,
                                packageName,
                                listener,
                                currentMode,
                                currentRanges,
                                syncSwitches,
                                this,
                                tvSheetError
                        ),
                        range -> removeRangeAndApply(
                                range,
                                packageName,
                                listener,
                                currentMode,
                                currentRanges,
                                syncSwitches,
                                this,
                                tvSheetError
                        )
                );
            }
        };

        syncSwitches.run();

        if (isLocked) {
            refreshDynamicViews.run();
            tvLockedBanner.setVisibility(View.VISIBLE);
            switchBlock.setEnabled(false);
            switchTimed.setEnabled(false);
            switchScheduled.setEnabled(false);
            cardBlock.setClickable(false);
            cardTimed.setClickable(false);
            rowScheduledHeader.setClickable(false);
            btnAddTimeRange.setVisibility(View.GONE);
            cardBlock.setAlpha(0.75f);
            cardTimed.setAlpha(0.75f);
            cardScheduled.setAlpha(0.75f);
            dialog.show();
            return;
        }

        refreshDynamicViews.run();

        Runnable applySimpleModeChange = () -> {
            // 切换其他简单开关时先清空错误提示
            tvSheetError.setVisibility(View.GONE);
        };

        cardBlock.setOnClickListener(v -> switchBlock.toggle());
        cardTimed.setOnClickListener(v -> switchTimed.toggle());
        rowScheduledHeader.setOnClickListener(v -> switchScheduled.toggle());

        switchBlock.setOnCheckedChangeListener((buttonView, isChecked) -> {
            if (isSyncing[0]) {
                return;
            }
            applySimpleModeChange.run();
            applyExclusiveMode(
                    isChecked ? ControlMode.BLOCK_OPEN : ControlMode.NONE,
                    Collections.emptyList(),
                    packageName,
                    listener,
                    currentMode,
                    currentRanges,
                    syncSwitches,
                    refreshDynamicViews,
                    tvSheetError
            );
        });

        switchTimed.setOnCheckedChangeListener((buttonView, isChecked) -> {
            if (isSyncing[0]) {
                return;
            }
            applySimpleModeChange.run();
            applyExclusiveMode(
                    isChecked ? ControlMode.TIMED_QUOTA : ControlMode.NONE,
                    Collections.emptyList(),
                    packageName,
                    listener,
                    currentMode,
                    currentRanges,
                    syncSwitches,
                    refreshDynamicViews,
                    tvSheetError
            );
        });

        Runnable launchAddRangeFlow = () -> pickAndSaveTimeRange(
                activity,
                null,
                packageName,
                listener,
                currentMode,
                currentRanges,
                syncSwitches,
                refreshDynamicViews,
                tvSheetError
        );

        switchScheduled.setOnCheckedChangeListener((buttonView, isChecked) -> {
            if (isSyncing[0]) {
                return;
            }
            tvSheetError.setVisibility(View.GONE);
            if (!isChecked) {
                applyExclusiveMode(
                        ControlMode.NONE,
                        Collections.emptyList(),
                        packageName,
                        listener,
                        currentMode,
                        currentRanges,
                        syncSwitches,
                        refreshDynamicViews,
                        tvSheetError
                );
                return;
            }
            if (currentRanges.isEmpty()) {
                // 首次启用定时段冻结但尚未选择任何时间段时，先弹 24 小时起止时间选择器
                launchAddRangeFlow.run();
            } else {
                applyExclusiveMode(
                        ControlMode.SCHEDULED_FREEZE,
                        new ArrayList<>(currentRanges),
                        packageName,
                        listener,
                        currentMode,
                        currentRanges,
                        syncSwitches,
                        refreshDynamicViews,
                        tvSheetError
                );
            }
        });

        btnAddTimeRange.setOnClickListener(v -> launchAddRangeFlow.run());

        dialog.show();
    }

    private static void applyExclusiveMode(
            ControlMode targetMode,
            List<ScheduleTimeRange> candidateRanges,
            String packageName,
            OnRuleActionListener listener,
            ControlMode[] currentMode,
            List<ScheduleTimeRange> currentRanges,
            Runnable syncSwitches,
            Runnable refreshDynamicViews,
            TextView tvSheetError
    ) {
        List<ScheduleTimeRange> normalized = ScheduleTimeRange.normalize(candidateRanges);
        DeviceControlManager.OperationResult result = targetMode == ControlMode.NONE
                ? listener.onRemoveImmediate(packageName)
                : listener.onApplyImmediate(packageName, targetMode, normalized);

        if (!result.isSuccess()) {
            tvSheetError.setText(result.getErrorMessage());
            tvSheetError.setVisibility(View.VISIBLE);
        } else {
            currentMode[0] = targetMode;
            currentRanges.clear();
            if (targetMode == ControlMode.SCHEDULED_FREEZE) {
                currentRanges.addAll(normalized);
            }
            tvSheetError.setVisibility(View.GONE);
        }
        syncSwitches.run();
        refreshDynamicViews.run();
    }

    private static void pickAndSaveTimeRange(
            FragmentActivity activity,
            ScheduleTimeRange original,
            String packageName,
            OnRuleActionListener listener,
            ControlMode[] currentMode,
            List<ScheduleTimeRange> currentRanges,
            Runnable syncSwitches,
            Runnable refreshDynamicViews,
            TextView tvSheetError
    ) {
        tvSheetError.setVisibility(View.GONE);
        promptTimeRange(activity, original, picked -> {
            if (picked == null || picked.equals(original)) {
                syncSwitches.run();
                refreshDynamicViews.run();
                return;
            }
            List<ScheduleTimeRange> candidateRanges = new ArrayList<>(currentRanges);
            if (original != null) {
                candidateRanges.remove(original);
            }
            if (candidateRanges.contains(picked)) {
                tvSheetError.setText(R.string.msg_duplicate_time_range);
                tvSheetError.setVisibility(View.VISIBLE);
                syncSwitches.run();
                refreshDynamicViews.run();
                return;
            }
            candidateRanges.add(picked);
            applyExclusiveMode(
                    ControlMode.SCHEDULED_FREEZE,
                    candidateRanges,
                    packageName,
                    listener,
                    currentMode,
                    currentRanges,
                    syncSwitches,
                    refreshDynamicViews,
                    tvSheetError
            );
        }, () -> {
            tvSheetError.setText(R.string.msg_same_time_invalid);
            tvSheetError.setVisibility(View.VISIBLE);
            syncSwitches.run();
            refreshDynamicViews.run();
        });
    }

    private static void removeRangeAndApply(
            ScheduleTimeRange target,
            String packageName,
            OnRuleActionListener listener,
            ControlMode[] currentMode,
            List<ScheduleTimeRange> currentRanges,
            Runnable syncSwitches,
            Runnable refreshDynamicViews,
            TextView tvSheetError
    ) {
        List<ScheduleTimeRange> nextRanges = new ArrayList<>(currentRanges);
        nextRanges.remove(target);
        ControlMode nextMode = nextRanges.isEmpty() ? ControlMode.NONE : ControlMode.SCHEDULED_FREEZE;
        applyExclusiveMode(
                nextMode,
                nextRanges,
                packageName,
                listener,
                currentMode,
                currentRanges,
                syncSwitches,
                refreshDynamicViews,
                tvSheetError
        );
    }

    private static void renderRangeChips(
            Context context,
            ChipGroup chipGroup,
            List<ScheduleTimeRange> ranges,
            boolean locked,
            java.util.function.Consumer<ScheduleTimeRange> onEdit,
            java.util.function.Consumer<ScheduleTimeRange> onRemove
    ) {
        chipGroup.removeAllViews();
        for (ScheduleTimeRange range : ranges) {
            Chip chip = new Chip(context);
            chip.setText(range.format());
            chip.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f);
            chip.setIncludeFontPadding(false);
            chip.setEnsureMinTouchTargetSize(false);
            chip.setCheckable(false);
            chip.setClickable(!locked);
            chip.setFocusable(!locked);
            chip.setCloseIconVisible(!locked);
            if (!locked) {
                chip.setOnClickListener(v -> onEdit.accept(range));
                chip.setOnCloseIconClickListener(v -> onRemove.accept(range));
            }
            chipGroup.addView(chip);
        }
    }

    private static void promptTimeRange(
            FragmentActivity activity,
            ScheduleTimeRange initialRange,
            java.util.function.Consumer<ScheduleTimeRange> onResult,
            Runnable onSameTimeInvalid
    ) {
        int defaultStartHour;
        int defaultStartMinute;
        if (initialRange != null) {
            defaultStartHour = initialRange.getStartMinute() / 60;
            defaultStartMinute = initialRange.getStartMinute() % 60;
        } else {
            Calendar now = Calendar.getInstance();
            defaultStartHour = now.get(Calendar.HOUR_OF_DAY);
            defaultStartMinute = now.get(Calendar.MINUTE);
        }

        showTimePicker(
                activity,
                "picker_start",
                R.string.picker_start_time_title,
                defaultStartHour,
                defaultStartMinute,
                startTotalMinute -> {
                    int defaultEndHour;
                    int defaultEndMinute;
                    if (initialRange != null) {
                        defaultEndHour = initialRange.getEndMinute() / 60;
                        defaultEndMinute = initialRange.getEndMinute() % 60;
                    } else {
                        defaultEndHour = ((startTotalMinute / 60) + 1) % 24;
                        defaultEndMinute = startTotalMinute % 60;
                    }
                    showTimePicker(
                            activity,
                            "picker_end",
                            R.string.picker_end_time_title,
                            defaultEndHour,
                            defaultEndMinute,
                            endTotalMinute -> {
                                if (startTotalMinute == endTotalMinute) {
                                    onSameTimeInvalid.run();
                                    return;
                                }
                                onResult.accept(new ScheduleTimeRange(startTotalMinute, endTotalMinute));
                            },
                            () -> onResult.accept(null)
                    );
                },
                () -> onResult.accept(null)
        );
    }

    private static void showTimePicker(
            FragmentActivity activity,
            String tag,
            int titleRes,
            int initialHour,
            int initialMinute,
            IntConsumer onConfirmedMinuteOfDay,
            Runnable onCancelled
    ) {
        FragmentManager fm = activity.getSupportFragmentManager();
        if (activity.isFinishing() || activity.isDestroyed()
                || fm.findFragmentByTag(tag) != null) {
            onCancelled.run();
            return;
        }
        MaterialTimePicker picker = new MaterialTimePicker.Builder()
                .setTimeFormat(TimeFormat.CLOCK_24H)
                .setInputMode(MaterialTimePicker.INPUT_MODE_CLOCK)
                .setHour(initialHour)
                .setMinute(initialMinute)
                .setTitleText(titleRes)
                .build();

        FragmentManager.FragmentLifecycleCallbacks dialLockCallback =
                new FragmentManager.FragmentLifecycleCallbacks() {
                    @Override
                    public void onFragmentViewCreated(
                            @NonNull FragmentManager manager,
                            @NonNull Fragment f,
                            @NonNull View v,
                            Bundle savedInstanceState
                    ) {
                        if (f == picker) {
                            lockPickerToClockDialOnly(v);
                        }
                    }

                    @Override
                    public void onFragmentDestroyed(
                            @NonNull FragmentManager manager,
                            @NonNull Fragment f
                    ) {
                        if (f == picker) {
                            manager.unregisterFragmentLifecycleCallbacks(this);
                        }
                    }
                };
        fm.registerFragmentLifecycleCallbacks(dialLockCallback, false);

        final boolean[] confirmed = {false};
        picker.addOnPositiveButtonClickListener(v -> {
            confirmed[0] = true;
            onConfirmedMinuteOfDay.accept(picker.getHour() * 60 + picker.getMinute());
        });
        picker.addOnDismissListener(dialog -> {
            fm.unregisterFragmentLifecycleCallbacks(dialLockCallback);
            if (!confirmed[0]) {
                onCancelled.run();
            }
        });
        picker.show(fm, tag);
    }

    /**
     * 隐藏切换键盘图标并禁用时/分数字的双击切换手输手势，保证仅能通过圆盘选择时间。
     */
    private static void lockPickerToClockDialOnly(View view) {
        if (view == null) {
            return;
        }
        int id = view.getId();
        if (id != View.NO_ID) {
            try {
                String entryName = view.getResources().getResourceEntryName(id);
                if ("material_timepicker_mode_button".equals(entryName)) {
                    view.setVisibility(View.INVISIBLE);
                    view.setEnabled(false);
                    view.setClickable(false);
                    view.setOnClickListener(null);
                    return;
                }
                if ("material_hour_tv".equals(entryName)
                        || "material_minute_tv".equals(entryName)) {
                    view.setOnTouchListener(null);
                }
            } catch (Resources.NotFoundException ignored) {
                // 忽略动态生成的无名称视图
            }
        }
        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++) {
                lockPickerToClockDialOnly(group.getChildAt(i));
            }
        }
    }

    private static void bindCooldownNote(
            Context context,
            TextView tvCooldownNote,
            AppControlRule rule
    ) {
        if (rule != null && rule.isTimedControlEnabled() && rule.getUnfreezeAtMillis() > 0L) {
            CharSequence formatted = DateFormat.format("MM-dd HH:mm:ss", rule.getUnfreezeAtMillis());
            tvCooldownNote.setText(context.getString(R.string.badge_timed_cooldown_at, formatted));
            tvCooldownNote.setVisibility(View.VISIBLE);
        } else {
            tvCooldownNote.setVisibility(View.GONE);
        }
    }
}
