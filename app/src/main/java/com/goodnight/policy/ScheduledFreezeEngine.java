package com.goodnight.policy;

import android.app.AlarmManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;

import com.goodnight.AdminReceiver;
import com.goodnight.model.AppControlRule;
import com.goodnight.model.ControlDecision;
import com.goodnight.model.ControlMode;
import com.goodnight.model.ScheduleTimeRange;

import java.util.List;

/**
 * 「定时段冻结与全局唯一开始闹钟」执行引擎：
 * 仅负责时段命中批量冻结、唯一 AlarmManager 开始闹钟调度及 onResume 时段外解冻，与 3/5 分钟完全解耦。
 */
final class ScheduledFreezeEngine {

    private static final int SCHEDULE_ALARM_REQUEST_CODE = 2001;

    private final Context context;
    private final ControlRuleStore store;
    private final PackageSuspensionBridge bridge;

    ScheduledFreezeEngine(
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
            List<ScheduleTimeRange> scheduleRanges,
            boolean installed,
            ControlDecision decision,
            long nowMillis
    ) {
        boolean keepLocked = existing != null && existing.isLocked();
        int observerId = existing != null ? existing.getObserverId() : 0;
        AppControlRule targetRule = new AppControlRule(
                packageName,
                ControlMode.SCHEDULED_FREEZE,
                scheduleRanges,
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
            syncAlarm(store.getAllRules(), nowMillis);
        } catch (Exception | LinkageError e) {
            store.saveRuleSync(targetRule.withLastError(DeviceControlManager.formatThrowable(e)));
            throw e;
        }
    }

    void onAlarmTriggered(long nowMillis) {
        List<AppControlRule> rules = store.getAllRules();
        for (AppControlRule rule : rules) {
            if (!ControlPolicyCalculator.shouldFreezeForSchedule(rule, nowMillis)) {
                continue;
            }
            String pkg = rule.getPackageName();
            if (!bridge.isInstalled(pkg)) {
                continue;
            }
            try {
                bridge.ensureSuspended(pkg, true);
                if (rule.getLastError() != null) {
                    store.saveRuleSync(rule.withLastError(null));
                }
            } catch (Exception | LinkageError e) {
                store.saveRuleSync(rule.withLastError(DeviceControlManager.formatThrowable(e)));
            }
        }
        syncAlarm(store.getAllRules(), nowMillis);
    }

    void reconcileRule(AppControlRule rule, long nowMillis) {
        String pkg = rule.getPackageName();
        if (!bridge.isInstalled(pkg)) {
            return;
        }
        try {
            bridge.ensureUninstallBlocked(pkg, true);
            if (ControlPolicyCalculator.shouldFreezeForSchedule(rule, nowMillis)) {
                bridge.ensureSuspended(pkg, true);
            }
            if (rule.getLastError() != null) {
                store.saveRuleSync(rule.withLastError(null));
            }
        } catch (Exception | LinkageError e) {
            store.saveRuleSync(rule.withLastError(DeviceControlManager.formatThrowable(e)));
        }
    }

    boolean syncRuleOnResume(AppControlRule rule, long nowMillis) {
        if (rule.getMode() != ControlMode.SCHEDULED_FREEZE) {
            return false;
        }
        String pkg = rule.getPackageName();
        if (!bridge.isInstalled(pkg)) {
            return false;
        }
        try {
            boolean unfrozen = false;
            if (ControlPolicyCalculator.shouldFreezeForSchedule(rule, nowMillis)) {
                bridge.ensureSuspended(pkg, true);
            } else if (ControlPolicyCalculator.shouldUnfreezeScheduledOnResume(rule, nowMillis)) {
                unfrozen = bridge.ensureSuspended(pkg, false);
            }
            if (rule.getLastError() != null) {
                store.saveRuleSync(rule.withLastError(null));
            }
            return unfrozen;
        } catch (Exception | LinkageError e) {
            store.saveRuleSync(rule.withLastError(DeviceControlManager.formatThrowable(e)));
            return false;
        }
    }

    void syncAlarm(List<AppControlRule> rules, long nowMillis) {
        AlarmManager am = context.getSystemService(AlarmManager.class);
        if (am == null) {
            return;
        }
        Intent intent = new Intent(context, AdminReceiver.class)
                .setAction(AdminReceiver.ACTION_SCHEDULE_FREEZE_START);
        long nextStartMillis = ScheduleCalculator.findGlobalNextStartMillis(rules, nowMillis);
        if (nextStartMillis <= 0L) {
            PendingIntent existing = PendingIntent.getBroadcast(
                    context,
                    SCHEDULE_ALARM_REQUEST_CODE,
                    intent,
                    PendingIntent.FLAG_NO_CREATE | PendingIntent.FLAG_IMMUTABLE
            );
            if (existing != null) {
                am.cancel(existing);
                existing.cancel();
            }
            return;
        }
        PendingIntent pi = PendingIntent.getBroadcast(
                context,
                SCHEDULE_ALARM_REQUEST_CODE,
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE
        );
        if (am.canScheduleExactAlarms()) {
            am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, nextStartMillis, pi);
        } else {
            am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, nextStartMillis, pi);
        }
    }
}
