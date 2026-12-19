package com.goodnight.policy;

import android.content.Context;

import com.goodnight.model.AppControlRule;
import com.goodnight.model.ControlDecision;
import com.goodnight.model.ControlMode;
import com.goodnight.model.ManagedAppDisplayItem;
import com.goodnight.model.ScheduleTimeRange;

import java.lang.reflect.InvocationTargetException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

/**
 * 最高权限管控调度门面：协调规则持久化、锁定校验与三项互斥模式执行引擎。
 */
public final class DeviceControlManager {

    private static final Object CONTROL_LOCK = new Object();
    private static final ThreadPoolExecutor BACKGROUND_EXECUTOR = createBackgroundExecutor();

    private static ThreadPoolExecutor createBackgroundExecutor() {
        ThreadPoolExecutor executor = new ThreadPoolExecutor(
                1,
                1,
                10L,
                TimeUnit.SECONDS,
                new LinkedBlockingQueue<>()
        );
        executor.allowCoreThreadTimeOut(true);
        return executor;
    }

    public static void executeBackground(Runnable task) {
        BACKGROUND_EXECUTOR.execute(task);
    }

    public static final class OperationResult {
        private final boolean success;
        private final String errorMessage;

        private OperationResult(boolean success, String errorMessage) {
            this.success = success;
            this.errorMessage = errorMessage;
        }

        public static OperationResult ok() {
            return new OperationResult(true, null);
        }

        public static OperationResult fail(String message) {
            return new OperationResult(false, message);
        }

        public boolean isSuccess() {
            return success;
        }

        public String getErrorMessage() {
            return errorMessage;
        }
    }

    public static final class DashboardSnapshot {
        public final boolean deviceOwner;
        public final boolean globalActionsLocked;
        public final ControlPolicyCalculator.LockEligibility lockEligibility;
        public final List<ManagedAppDisplayItem> items;
        public final List<String> unfrozenNames;

        public DashboardSnapshot(
                boolean deviceOwner,
                boolean globalActionsLocked,
                ControlPolicyCalculator.LockEligibility lockEligibility,
                List<ManagedAppDisplayItem> items,
                List<String> unfrozenNames
        ) {
            this.deviceOwner = deviceOwner;
            this.globalActionsLocked = globalActionsLocked;
            this.lockEligibility = lockEligibility;
            this.items = Collections.unmodifiableList(new ArrayList<>(items));
            this.unfrozenNames = Collections.unmodifiableList(new ArrayList<>(unfrozenNames));
        }
    }

    private final Context context;
    private final ControlRuleStore store;
    private final PackageSuspensionBridge bridge;
    private final TimedQuotaEngine timedEngine;
    private final ScheduledFreezeEngine scheduledEngine;

    public DeviceControlManager(Context context) {
        this.context = context.getApplicationContext();
        this.store = ControlRuleStore.getInstance(this.context);
        this.bridge = new PackageSuspensionBridge(this.context);
        this.timedEngine = new TimedQuotaEngine(this.context, this.store, this.bridge);
        this.scheduledEngine = new ScheduledFreezeEngine(this.context, this.store, this.bridge);
    }

    public boolean isDeviceOwner() {
        return bridge.isDeviceOwner();
    }

    public boolean isGlobalActionsLocked() {
        return store.isGlobalActionsLocked();
    }

    public ControlPolicyCalculator.LockEligibility getLockEligibility() {
        return ControlPolicyCalculator.checkLockEligibility(
                store.isGlobalActionsLocked(), store.getAllRules());
    }

    public String buildAdbActivateCommand() {
        return bridge.buildAdbActivateCommand();
    }

    public List<AppControlRule> getAllRules() {
        return store.getAllRules();
    }

    public AppControlRule getRule(String packageName) {
        return store.getRule(packageName);
    }

    /**
     * 立即应用或切换单个应用的互斥管控方案（已锁定时拒绝修改）。
     */
    public OperationResult applyRule(
            String packageName,
            ControlMode targetMode,
            List<ScheduleTimeRange> scheduleRanges
    ) {
        synchronized (CONTROL_LOCK) {
            if (!bridge.isDeviceOwner()) {
                return OperationResult.fail("尚未激活最高权限");
            }
            if (bridge.isSelfPackage(packageName)) {
                return OperationResult.fail("不能对晚安喵自身启用管控");
            }
            AppControlRule existing = store.getRule(packageName);
            if (!ControlPolicyCalculator.canModifyRule(existing)) {
                return OperationResult.fail("该应用设置已锁定，不可修改");
            }
            return applyRuleInternal(existing, packageName, targetMode, scheduleRanges);
        }
    }

    /**
     * 重试执行已有规则（包括已锁定但上次执行出错的规则），不改变方案与锁定状态。
     */
    public OperationResult retryRule(String packageName) {
        synchronized (CONTROL_LOCK) {
            if (!bridge.isDeviceOwner()) {
                return OperationResult.fail("尚未激活最高权限");
            }
            AppControlRule existing = store.getRule(packageName);
            if (existing == null) {
                return OperationResult.fail("未找到该应用的管控规则");
            }
            return applyRuleInternal(
                    existing,
                    packageName,
                    existing.getMode(),
                    existing.getScheduleRanges()
            );
        }
    }

    private OperationResult applyRuleInternal(
            AppControlRule existing,
            String packageName,
            ControlMode targetMode,
            List<ScheduleTimeRange> scheduleRanges
    ) {
        long now = System.currentTimeMillis();
        ControlDecision decision = ControlPolicyCalculator.evaluateModeUpdate(
                existing, targetMode, scheduleRanges, now);
        if (!decision.shouldKeepRule()) {
            return removeRule(packageName);
        }

        ControlMode effectiveMode = targetMode == null ? ControlMode.NONE : targetMode;
        boolean installed = bridge.isInstalled(packageName);
        try {
            timedEngine.unregisterIfLeaving(existing, effectiveMode);
            switch (effectiveMode) {
                case BLOCK_OPEN:
                    applyBlockRule(existing, packageName, installed, decision, now);
                    if (decision.shouldRescheduleAlarm()) {
                        scheduledEngine.syncAlarm(store.getAllRules(), now);
                    }
                    break;
                case TIMED_QUOTA:
                    timedEngine.apply(existing, packageName, installed, decision, now);
                    if (decision.shouldRescheduleAlarm()) {
                        scheduledEngine.syncAlarm(store.getAllRules(), now);
                    }
                    break;
                case SCHEDULED_FREEZE:
                    scheduledEngine.apply(
                            existing, packageName, scheduleRanges, installed, decision, now);
                    break;
                case NONE:
                default:
                    return removeRule(packageName);
            }
            syncTimeProtection();
            return OperationResult.ok();
        } catch (Exception | LinkageError e) {
            String err = formatThrowable(e);
            AppControlRule current = store.getRule(packageName);
            if (current != null) {
                store.saveRuleSync(current.withLastError(err));
            } else if (existing != null) {
                store.saveRuleSync(existing.withLastError(err));
            }
            return OperationResult.fail(err);
        }
    }

    private void applyBlockRule(
            AppControlRule existing,
            String packageName,
            boolean installed,
            ControlDecision decision,
            long nowMillis
    ) {
        int observerId = existing != null ? existing.getObserverId() : 0;
        boolean keepLocked = existing != null && existing.isLocked();
        AppControlRule targetRule = new AppControlRule(
                packageName,
                ControlMode.BLOCK_OPEN,
                Collections.emptyList(),
                observerId,
                0L,
                keepLocked,
                null,
                nowMillis
        );
        try {
            if (installed) {
                bridge.ensureUninstallBlocked(packageName, decision.shouldBlockUninstall());
                bridge.ensureSuspended(packageName, decision.shouldSuspendPackage());
            }
            store.saveRuleSync(targetRule);
        } catch (Exception | LinkageError e) {
            store.saveRuleSync(targetRule.withLastError(formatThrowable(e)));
            throw e;
        }
    }

    /**
     * 恢复并持久化一条旧规则（例如「撤销移除」时恢复）。
     */
    public OperationResult restoreRule(AppControlRule snapshot) {
        synchronized (CONTROL_LOCK) {
            if (snapshot == null) {
                return OperationResult.fail("规则为空");
            }
            OperationResult result = applyRule(
                    snapshot.getPackageName(),
                    snapshot.getMode(),
                    snapshot.getScheduleRanges()
            );
            if (result.isSuccess()) {
                try {
                    timedEngine.restoreCooldownIfNeeded(snapshot, System.currentTimeMillis());
                } catch (Exception | LinkageError e) {
                    return OperationResult.fail(formatThrowable(e));
                }
            }
            return result;
        }
    }

    /**
     * 停止单个应用的全部管控并从列表移除（已锁定时拒绝移除）。
     */
    public OperationResult removeRule(String packageName) {
        synchronized (CONTROL_LOCK) {
            if (!bridge.isDeviceOwner()) {
                return OperationResult.fail("尚未激活最高权限");
            }
            AppControlRule existing = store.getRule(packageName);
            if (!ControlPolicyCalculator.canModifyRule(existing)) {
                return OperationResult.fail("该应用设置已锁定，不可移除");
            }
            try {
                timedEngine.unregisterIfLeaving(existing, ControlMode.NONE);
                if (bridge.isInstalled(packageName)) {
                    bridge.ensureSuspended(packageName, false);
                    bridge.ensureUninstallBlocked(packageName, false);
                }
                store.removeRuleSync(packageName);
                if (existing != null && existing.isScheduledFreezeEnabled()) {
                    scheduledEngine.syncAlarm(store.getAllRules(), System.currentTimeMillis());
                }
                syncTimeProtection();
                return OperationResult.ok();
            } catch (Exception | LinkageError e) {
                String err = formatThrowable(e);
                if (existing != null) {
                    store.saveRuleSync(existing.withLastError(err));
                }
                return OperationResult.fail(err);
            }
        }
    }

    /**
     * 锁定当前所有已管控应用规则以及「全部解除冻结」「移除最高权限」入口。
     */
    public OperationResult lockCurrentSettings() {
        synchronized (CONTROL_LOCK) {
            if (!bridge.isDeviceOwner()) {
                return OperationResult.fail("尚未激活最高权限");
            }
            ControlPolicyCalculator.LockEligibility eligibility = getLockEligibility();
            if (eligibility == ControlPolicyCalculator.LockEligibility.NEED_AT_LEAST_ONE_APP) {
                return OperationResult.fail("至少添加 1 个应用后再锁定");
            }
            if (eligibility == ControlPolicyCalculator.LockEligibility.ALREADY_LOCKED) {
                return OperationResult.fail("当前所有设置均已锁定");
            }
            try {
                store.lockCurrentSettingsSync();
                return OperationResult.ok();
            } catch (Exception e) {
                return OperationResult.fail(formatThrowable(e));
            }
        }
    }

    /**
     * 3/5 分钟累计使用到达广播：仅处理该应用的 5 分钟冷却冻结，不涉及定时段与闹钟。
     */
    public void onUsageLimitReached(String packageName) {
        synchronized (CONTROL_LOCK) {
            if (!bridge.isDeviceOwner()) {
                return;
            }
            timedEngine.onUsageLimitReached(packageName, System.currentTimeMillis());
        }
    }

    /**
     * 唯一「定时段冻结」开始闹钟到达：仅批量冻结当前在时段内的定时应用并预约下一开始时刻。
     */
    public void onScheduleAlarmTriggered() {
        synchronized (CONTROL_LOCK) {
            if (!bridge.isDeviceOwner()) {
                return;
            }
            scheduledEngine.onAlarmTriggered(System.currentTimeMillis());
        }
    }

    /**
     * 系统时间或时区跳变：仅核对定时段补冻结并校准精确开始闹钟，不影响正在计时的 3/5 分钟监听。
     */
    public void reconcileScheduleAndAlarm() {
        synchronized (CONTROL_LOCK) {
            if (!bridge.isDeviceOwner()) {
                return;
            }
            long now = System.currentTimeMillis();
            List<AppControlRule> rules = store.getAllRules();
            for (AppControlRule rule : rules) {
                if (rule.getMode() == ControlMode.SCHEDULED_FREEZE) {
                    scheduledEngine.reconcileRule(rule, now);
                }
            }
            scheduledEngine.syncAlarm(store.getAllRules(), now);
            syncTimeProtectionSafely();
        }
    }

    /**
     * 常规后台状态核对（Service 拉起 / 充电 / 电量恢复）：
     * 直接补冻结、覆盖精确闹钟，3/5 分钟先测 FLAG_NO_CREATE（null 才补）。
     */
    public void reconcileAllStates() {
        reconcileAllStates(false);
    }

    /**
     * 高危场景强制核对（退出省电 / 覆盖升级）：直接强补 3/5 分钟监听并补冻结、补精确闹钟。
     */
    public void reconcileAllStatesForceObservers() {
        reconcileAllStates(true);
    }

    /**
     * 后台状态核对（只补防卸载、补冻结、补精确闹钟及按需补监听；绝不在后台主动解冻）。
     */
    public void reconcileAllStates(boolean forceTimedObserverReRegister) {
        synchronized (CONTROL_LOCK) {
            if (!bridge.isDeviceOwner()) {
                return;
            }
            long now = System.currentTimeMillis();
            List<AppControlRule> rules = store.getAllRules();
            if (rules.isEmpty()) {
                scheduledEngine.syncAlarm(rules, now);
                syncTimeProtectionSafely();
                return;
            }
            for (AppControlRule rule : rules) {
                switch (rule.getMode()) {
                    case BLOCK_OPEN:
                        reconcileBlockRule(rule);
                        break;
                    case TIMED_QUOTA:
                        timedEngine.reconcileRule(rule, now, forceTimedObserverReRegister);
                        break;
                    case SCHEDULED_FREEZE:
                        scheduledEngine.reconcileRule(rule, now);
                        break;
                    case NONE:
                    default:
                        break;
                }
            }
            scheduledEngine.syncAlarm(store.getAllRules(), now);
            syncTimeProtectionSafely();
        }
    }

    private void reconcileBlockRule(AppControlRule rule) {
        String pkg = rule.getPackageName();
        if (!bridge.isInstalled(pkg)) {
            return;
        }
        try {
            bridge.ensureUninstallBlocked(pkg, true);
            bridge.ensureSuspended(pkg, true);
            if (rule.getLastError() != null) {
                store.saveRuleSync(rule.withLastError(null));
            }
        } catch (Exception | LinkageError e) {
            store.saveRuleSync(rule.withLastError(formatThrowable(e)));
        }
    }

    /**
     * 仅在 MainActivity.onResume() 调用：统一解冻到期冷却与时段外定时应用并校准全局开始闹钟。
     */
    public List<String> syncOnResume() {
        synchronized (CONTROL_LOCK) {
            if (!bridge.isDeviceOwner()) {
                return Collections.emptyList();
            }
            long now = System.currentTimeMillis();
            List<AppControlRule> rules = store.getAllRules();
            if (rules.isEmpty()) {
                scheduledEngine.syncAlarm(rules, now);
                syncTimeProtectionSafely();
                return Collections.emptyList();
            }
            List<String> unfrozenNames = new ArrayList<>();
            for (AppControlRule rule : rules) {
                if (rule.getMode() == ControlMode.TIMED_QUOTA) {
                    if (timedEngine.unfreezeIfDueOnResume(rule, now)) {
                        unfrozenNames.add(bridge.resolveAppLabel(rule.getPackageName()));
                    }
                } else if (rule.getMode() == ControlMode.SCHEDULED_FREEZE) {
                    if (scheduledEngine.syncRuleOnResume(rule, now)) {
                        unfrozenNames.add(bridge.resolveAppLabel(rule.getPackageName()));
                    }
                }
            }
            scheduledEngine.syncAlarm(store.getAllRules(), now);
            syncTimeProtectionSafely();
            return unfrozenNames;
        }
    }

    /**
     * 记录后台事件发生的异常信息到对应应用规则上（若规则存在）。
     */
    public String recordBackgroundError(String packageName, Throwable error) {
        String message = formatThrowable(error);
        if (packageName != null && !packageName.isEmpty()) {
            AppControlRule rule = store.getRule(packageName);
            if (rule != null) {
                try {
                    store.saveRuleSync(rule.withLastError(message));
                } catch (Exception ignored) {
                    // 忽略二次保存错误，直接返回原始错误描述
                }
            }
        }
        return message;
    }

    /**
     * 全部解除冻结：若未锁定设置，则取消注册所有 3/5 分钟监听、取消精确闹钟、
     * 去掉禁止修改系统时间与时区限制、解冻并解除防卸载所有应用并清空管控列表。
     */
    public OperationResult releaseAllRestrictions() {
        synchronized (CONTROL_LOCK) {
            if (!bridge.isDeviceOwner()) {
                return OperationResult.fail("尚未激活最高权限");
            }
            if (store.isGlobalActionsLocked()) {
                return OperationResult.fail("设置已锁定，无法执行全部解除冻结");
            }
            boolean allSucceeded = true;
            StringBuilder errors = new StringBuilder();

            for (AppControlRule rule : store.getAllRules()) {
                OperationResult r = removeRule(rule.getPackageName());
                if (!r.isSuccess()) {
                    allSucceeded = false;
                    appendError(errors, bridge.resolveAppLabel(rule.getPackageName()), r.getErrorMessage());
                }
            }

            List<AppControlRule> remaining = store.getAllRules();
            scheduledEngine.syncAlarm(remaining, System.currentTimeMillis());
            try {
                bridge.syncTimeProtection(ControlPolicyCalculator.shouldEnforceTimeProtection(remaining));
            } catch (Exception | LinkageError e) {
                allSucceeded = false;
                appendError(errors, null, formatThrowable(e));
            }

            if (allSucceeded) {
                store.clearAllSync();
                scheduledEngine.syncAlarm(Collections.emptyList(), System.currentTimeMillis());
                return OperationResult.ok();
            }
            return OperationResult.fail(errors.toString());
        }
    }

    private void syncTimeProtection() {
        bridge.syncTimeProtection(
                ControlPolicyCalculator.shouldEnforceTimeProtection(store.getAllRules()));
    }

    private void syncTimeProtectionSafely() {
        try {
            syncTimeProtection();
        } catch (Exception | LinkageError ignored) {
            // 后台自检/首页解冻期间若系统属性暂时不可写，不阻断解冻与闹钟校准
        }
    }

    private static void appendError(StringBuilder errors, String prefix, String msg) {
        if (errors.length() > 0) {
            errors.append("；");
        }
        if (prefix != null && !prefix.isEmpty()) {
            errors.append(prefix).append("：");
        }
        errors.append(msg);
    }

    public OperationResult removeDeviceOwner() {
        synchronized (CONTROL_LOCK) {
            if (!bridge.isDeviceOwner()) {
                return OperationResult.fail("尚未激活最高权限");
            }
            if (store.isGlobalActionsLocked()) {
                return OperationResult.fail("设置已锁定，无法移除最高权限");
            }
            OperationResult released = releaseAllRestrictions();
            if (!released.isSuccess()) {
                return OperationResult.fail("未能全部解除冻结，未移除最高权限");
            }
            try {
                bridge.clearDeviceOwner();
                return OperationResult.ok();
            } catch (Exception e) {
                return OperationResult.fail(formatThrowable(e));
            }
        }
    }

    public DashboardSnapshot buildCachedDashboardSnapshot() {
        boolean deviceOwner = bridge.isDeviceOwner();
        boolean globalActionsLocked = store.isGlobalActionsLocked();
        List<AppControlRule> rules = store.getAllRules();
        long now = System.currentTimeMillis();
        InstalledAppsRepository repo = InstalledAppsRepository.getInstance(context);
        List<ManagedAppDisplayItem> items = new ArrayList<>(rules.size());

        for (AppControlRule rule : rules) {
            String pkg = rule.getPackageName();
            String cachedLabel = repo.getCachedLabel(pkg);
            String label = (cachedLabel != null && !cachedLabel.isEmpty()) ? cachedLabel : pkg;
            boolean suspendedHint = ControlPolicyCalculator.shouldEnsureFrozenOnReconcile(rule, now);
            items.add(new ManagedAppDisplayItem(
                    rule, label, true, suspendedHint, true, false));
        }

        return new DashboardSnapshot(
                deviceOwner,
                globalActionsLocked,
                ControlPolicyCalculator.checkLockEligibility(globalActionsLocked, rules),
                items,
                Collections.emptyList()
        );
    }

    public DashboardSnapshot refreshDashboardSync(boolean checkUnfreeze) {
        boolean deviceOwner = bridge.isDeviceOwner();
        List<String> unfrozenNames = checkUnfreeze ? syncOnResume() : Collections.emptyList();
        boolean globalActionsLocked = store.isGlobalActionsLocked();
        List<AppControlRule> rules = store.getAllRules();
        List<ManagedAppDisplayItem> items = new ArrayList<>(rules.size());
        for (AppControlRule rule : rules) {
            items.add(bridge.buildDisplayItem(rule, deviceOwner));
        }
        return new DashboardSnapshot(
                deviceOwner,
                globalActionsLocked,
                ControlPolicyCalculator.checkLockEligibility(globalActionsLocked, rules),
                items,
                unfrozenNames
        );
    }

    public static String formatThrowable(Throwable error) {
        Throwable cause = error;
        while (cause instanceof InvocationTargetException && cause.getCause() != null) {
            cause = cause.getCause();
        }
        if (cause.getCause() != null && cause != error) {
            cause = cause.getCause();
        }
        String msg = cause.getMessage();
        return cause.getClass().getSimpleName() + (msg != null && !msg.isEmpty() ? " " + msg : "");
    }
}
