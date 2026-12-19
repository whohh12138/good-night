package com.goodnight.policy;

import android.app.PendingIntent;
import android.app.usage.UsageStatsManager;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;

import com.goodnight.AdminReceiver;
import com.goodnight.model.AppControlRule;
import com.goodnight.model.ControlDecision;
import com.goodnight.model.ControlMode;

import org.lsposed.hiddenapibypass.HiddenApiBypass;

import java.util.Collections;
import java.util.concurrent.TimeUnit;

/**
 * 「3/5 分钟」管控执行引擎：独立维护累计使用监听注册、5 分钟冷却冻结与 onResume 解冻，
 * 与定时段冻结及闹钟调度完全解耦。
 */
final class TimedQuotaEngine {

    private final Context context;
    private final ControlRuleStore store;
    private final PackageSuspensionBridge bridge;

    TimedQuotaEngine(
            Context context,
            ControlRuleStore store,
            PackageSuspensionBridge bridge
    ) {
        this.context = context.getApplicationContext();
        this.store = store;
        this.bridge = bridge;
    }

    void apply(
            AppControlRule existing,
            String packageName,
            boolean installed,
            ControlDecision decision,
            long nowMillis
    ) throws Exception {
        int observerId = existing != null && existing.getObserverId() > 0
                ? existing.getObserverId()
                : store.allocateObserverIdIfNeeded(packageName);
        boolean keepLocked = existing != null && existing.isLocked();
        AppControlRule targetRule = new AppControlRule(
                packageName,
                ControlMode.TIMED_QUOTA,
                Collections.emptyList(),
                observerId,
                decision.getNextUnfreezeAtMillis(),
                keepLocked,
                null,
                nowMillis
        );
        try {
            if (installed) {
                bridge.ensureUninstallBlocked(packageName, decision.shouldBlockUninstall());
                bridge.ensureSuspended(packageName, decision.shouldSuspendPackage());
                if (decision.shouldRegisterObserver()) {
                    registerObserver(packageName, observerId);
                }
            }
            store.saveRuleSync(targetRule);
        } catch (Exception | LinkageError e) {
            store.saveRuleSync(targetRule.withLastError(DeviceControlManager.formatThrowable(e)));
            throw e;
        }
    }

    void restoreCooldownIfNeeded(AppControlRule snapshot, long nowMillis) throws Exception {
        if (snapshot.getMode() != ControlMode.TIMED_QUOTA
                || snapshot.getUnfreezeAtMillis() <= nowMillis) {
            return;
        }
        AppControlRule current = store.getRule(snapshot.getPackageName());
        if (current == null) {
            return;
        }
        unregisterObserver(current.getPackageName(), current.getObserverId());
        store.saveRuleSync(current.withUnfreezeAt(snapshot.getUnfreezeAtMillis(), nowMillis));
        if (bridge.isInstalled(snapshot.getPackageName())) {
            bridge.ensureSuspended(snapshot.getPackageName(), true);
        }
    }

    void unregisterIfLeaving(AppControlRule existing, ControlMode nextMode) throws Exception {
        if (existing != null
                && existing.getMode() == ControlMode.TIMED_QUOTA
                && nextMode != ControlMode.TIMED_QUOTA
                && existing.getObserverId() > 0) {
            unregisterObserver(existing.getPackageName(), existing.getObserverId());
        }
    }

    void onUsageLimitReached(String packageName, long nowMillis) {
        if (packageName == null || packageName.isEmpty()) {
            return;
        }
        AppControlRule rule = store.getRule(packageName);
        if (!ControlPolicyCalculator.shouldTriggerCooldown(rule)) {
            return;
        }
        long until = nowMillis + ControlPolicyCalculator.COOLDOWN_MILLIS;
        store.saveRuleSync(rule.withUnfreezeAt(until, nowMillis).withLastError(null));
        if (bridge.isInstalled(packageName)) {
            bridge.ensureSuspended(packageName, true);
        }
        cancelUsageCallbackToken(packageName, rule.getObserverId());
    }

    /**
     * 核对 3/5 分钟规则：
     * - 未到期冷却：直接补冻结并补防卸载；
     * - 监听中：高危恢复场景（forceReRegisterObserver=true）直接强补，否则先用 FLAG_NO_CREATE 探测令牌（null 才补）。
     */
    void reconcileRule(AppControlRule rule, long nowMillis, boolean forceReRegisterObserver) {
        String pkg = rule.getPackageName();
        if (!bridge.isInstalled(pkg)) {
            return;
        }
        AppControlRule working = rule;
        try {
            bridge.ensureUninstallBlocked(pkg, true);
            if (ControlPolicyCalculator.shouldEnsureTimedFreezeOnReconcile(working, nowMillis)) {
                bridge.ensureSuspended(pkg, true);
            }
            if (ControlPolicyCalculator.shouldRegisterObserverOnReconcile(working)) {
                int observerId = working.getObserverId() > 0
                        ? working.getObserverId()
                        : store.allocateObserverIdIfNeeded(pkg);
                if (observerId != working.getObserverId()) {
                    working = new AppControlRule(
                            pkg,
                            working.getMode(),
                            working.getScheduleRanges(),
                            observerId,
                            working.getUnfreezeAtMillis(),
                            working.isLocked(),
                            working.getLastError(),
                            working.getUpdatedAtMillis()
                    );
                    store.saveRuleSync(working);
                }
                if (ControlPolicyCalculator.shouldReRegisterTimedObserver(
                        working,
                        forceReRegisterObserver,
                        hasUsageCallbackToken(pkg, observerId))) {
                    registerObserver(pkg, observerId);
                }
            }
            if (working.getLastError() != null) {
                store.saveRuleSync(working.withLastError(null));
            }
        } catch (Exception | LinkageError e) {
            store.saveRuleSync(working.withLastError(DeviceControlManager.formatThrowable(e)));
        }
    }

    boolean unfreezeIfDueOnResume(AppControlRule rule, long nowMillis) {
        if (!ControlPolicyCalculator.isTimedCooldownDue(rule, nowMillis)) {
            return false;
        }
        String pkg = rule.getPackageName();
        try {
            boolean installed = bridge.isInstalled(pkg);
            if (installed) {
                bridge.ensureSuspended(pkg, false);
            }
            AppControlRule updated = rule.withUnfreezeAt(0L, nowMillis).withLastError(null);
            store.saveRuleSync(updated);
            if (installed && updated.getObserverId() > 0) {
                registerObserver(pkg, updated.getObserverId());
            }
            return true;
        } catch (Exception | LinkageError e) {
            store.saveRuleSync(rule.withLastError(DeviceControlManager.formatThrowable(e)));
            return false;
        }
    }

    private Intent buildUsageCallbackIntent(String packageName) {
        return new Intent(context, AdminReceiver.class)
                .setAction(AdminReceiver.ACTION_APP_USAGE_LIMIT)
                .setData(Uri.parse("package:" + packageName))
                .putExtra(AdminReceiver.EXTRA_PACKAGE_NAME, packageName);
    }

    private boolean hasUsageCallbackToken(String packageName, int observerId) {
        if (observerId <= 0) {
            return false;
        }
        return PendingIntent.getBroadcast(
                context,
                observerId,
                buildUsageCallbackIntent(packageName),
                PendingIntent.FLAG_NO_CREATE | PendingIntent.FLAG_IMMUTABLE
        ) != null;
    }

    private void cancelUsageCallbackToken(String packageName, int observerId) {
        if (observerId <= 0) {
            return;
        }
        PendingIntent existing = PendingIntent.getBroadcast(
                context,
                observerId,
                buildUsageCallbackIntent(packageName),
                PendingIntent.FLAG_NO_CREATE | PendingIntent.FLAG_IMMUTABLE
        );
        if (existing != null) {
            existing.cancel();
        }
    }

    private void registerObserver(String packageName, int observerId) throws Exception {
        allowUsageApi();
        UsageStatsManager usm = context.getSystemService(UsageStatsManager.class);
        if (usm == null) {
            throw new IllegalStateException("无法获取 UsageStatsManager");
        }
        PendingIntent callback = PendingIntent.getBroadcast(
                context,
                observerId,
                buildUsageCallbackIntent(packageName),
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE
        );
        UsageStatsManager.class.getDeclaredMethod(
                        "registerAppUsageObserver",
                        int.class, String[].class, long.class, TimeUnit.class, PendingIntent.class)
                .invoke(
                        usm,
                        observerId,
                        new String[]{packageName},
                        ControlPolicyCalculator.USAGE_LIMIT_MINUTES,
                        TimeUnit.MINUTES,
                        callback
                );
    }

    private void unregisterObserver(String packageName, int observerId) throws Exception {
        if (observerId <= 0) {
            return;
        }
        allowUsageApi();
        UsageStatsManager usm = context.getSystemService(UsageStatsManager.class);
        if (usm != null) {
            UsageStatsManager.class.getDeclaredMethod("unregisterAppUsageObserver", int.class)
                    .invoke(usm, observerId);
        }
        cancelUsageCallbackToken(packageName, observerId);
    }

    private static void allowUsageApi() {
        if (!HiddenApiBypass.addHiddenApiExemptions("Landroid/app/usage/UsageStatsManager;")) {
            throw new IllegalStateException("setHiddenApiExemptions 失败");
        }
    }
}
