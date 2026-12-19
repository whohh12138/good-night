package com.goodnight.policy;

import com.goodnight.model.AppControlRule;
import com.goodnight.model.ControlDecision;
import com.goodnight.model.ControlMode;
import com.goodnight.model.ScheduleTimeRange;

import java.util.List;
import java.util.TimeZone;

/**
 * 纯 Java 管控策略计算器：负责三项互斥方案（完全禁止、3/5 分钟、定时段冻结）及锁定状态的流转计算。
 */
public final class ControlPolicyCalculator {

    public static final long USAGE_LIMIT_MINUTES = 3L;
    public static final long COOLDOWN_MILLIS = 5L * 60L * 1000L;

    public enum LockEligibility {
        NEED_AT_LEAST_ONE_APP,
        CAN_LOCK,
        ALREADY_LOCKED
    }

    private ControlPolicyCalculator() {
    }

    public static ControlDecision evaluateModeUpdate(
            AppControlRule existing,
            ControlMode targetMode,
            List<ScheduleTimeRange> targetRanges,
            long nowMillis
    ) {
        return evaluateModeUpdate(existing, targetMode, targetRanges, nowMillis, TimeZone.getDefault());
    }

    /**
     * 计算将某个应用切换到指定互斥方案时的期望动作（只要处于任一管控中一律禁止卸载）。
     */
    public static ControlDecision evaluateModeUpdate(
            AppControlRule existing,
            ControlMode targetMode,
            List<ScheduleTimeRange> targetRanges,
            long nowMillis,
            TimeZone timeZone
    ) {
        ControlMode effectiveMode = targetMode == null ? ControlMode.NONE : targetMode;
        if (effectiveMode == ControlMode.SCHEDULED_FREEZE
                && (targetRanges == null || targetRanges.isEmpty())) {
            effectiveMode = ControlMode.NONE;
        }

        boolean wasTimed = existing != null && existing.getMode() == ControlMode.TIMED_QUOTA;
        boolean wasScheduled = existing != null && existing.getMode() == ControlMode.SCHEDULED_FREEZE;
        boolean shouldUnregisterObserver = wasTimed
                && existing.getObserverId() > 0
                && effectiveMode != ControlMode.TIMED_QUOTA;
        boolean shouldRescheduleAlarm = wasScheduled || effectiveMode == ControlMode.SCHEDULED_FREEZE;

        switch (effectiveMode) {
            case BLOCK_OPEN:
                return new ControlDecision(
                        true,
                        true,
                        true,
                        false,
                        shouldUnregisterObserver,
                        shouldRescheduleAlarm,
                        0L
                );

            case TIMED_QUOTA:
                long existingCooldown = wasTimed ? existing.getUnfreezeAtMillis() : 0L;
                boolean stillInCooldown = existingCooldown > 0L && nowMillis < existingCooldown;
                if (stillInCooldown) {
                    return new ControlDecision(
                            true,
                            true,
                            true,
                            false,
                            false,
                            shouldRescheduleAlarm,
                            existingCooldown
                    );
                }
                return new ControlDecision(
                        true,
                        true,
                        false,
                        true,
                        false,
                        shouldRescheduleAlarm,
                        0L
                );

            case SCHEDULED_FREEZE:
                boolean inWindow = ScheduleCalculator.isInAnyRange(targetRanges, nowMillis, timeZone);
                return new ControlDecision(
                        true,
                        true,
                        inWindow,
                        false,
                        shouldUnregisterObserver,
                        true,
                        0L
                );

            case NONE:
            default:
                return new ControlDecision(
                        false,
                        false,
                        false,
                        false,
                        wasTimed && existing.getObserverId() > 0,
                        wasScheduled,
                        0L
                );
        }
    }

    /**
     * 判断当前规则是否允许修改或移除（已锁定的应用不可修改或移除）。
     */
    public static boolean canModifyRule(AppControlRule existing) {
        return existing == null || !existing.isLocked();
    }

    /**
     * 判断当前是否可执行「锁定设置」：至少要有 1 个管控应用；若新增了未锁定应用或全局未锁定则可锁定。
     */
    public static LockEligibility checkLockEligibility(
            boolean globalActionsLocked,
            List<AppControlRule> rules
    ) {
        if (rules == null || rules.isEmpty()) {
            return LockEligibility.NEED_AT_LEAST_ONE_APP;
        }
        if (!globalActionsLocked) {
            return LockEligibility.CAN_LOCK;
        }
        for (AppControlRule rule : rules) {
            if (!rule.isLocked()) {
                return LockEligibility.CAN_LOCK;
            }
        }
        return LockEligibility.ALREADY_LOCKED;
    }

    public static boolean shouldTriggerCooldown(AppControlRule rule) {
        return rule != null
                && rule.getMode() == ControlMode.TIMED_QUOTA
                && rule.getUnfreezeAtMillis() == 0L;
    }

    public static boolean isTimedCooldownDue(AppControlRule rule, long nowMillis) {
        return rule != null
                && rule.getMode() == ControlMode.TIMED_QUOTA
                && rule.getUnfreezeAtMillis() > 0L
                && nowMillis >= rule.getUnfreezeAtMillis();
    }

    public static boolean shouldRegisterObserverOnReconcile(AppControlRule rule) {
        return rule != null
                && rule.getMode() == ControlMode.TIMED_QUOTA
                && rule.getUnfreezeAtMillis() == 0L;
    }

    /**
     * 判断后台核对时是否需要补挂「3/5 分钟」监听：
     * 高危恢复场景（forceReRegister=true，如退出省电/覆盖升级）直接强补；
     * 其余场景先探测 FLAG_NO_CREATE 回调令牌，仅当令牌缺失（hasCallbackToken=false）时才补挂。
     */
    public static boolean shouldReRegisterTimedObserver(
            AppControlRule rule,
            boolean forceReRegister,
            boolean hasCallbackToken
    ) {
        return shouldRegisterObserverOnReconcile(rule)
                && (forceReRegister || !hasCallbackToken);
    }

    /**
     * 判断「3/5 分钟」应用是否处于未到期的 5 分钟冻结期内（后台核对时应确保维持冻结）。
     */
    public static boolean shouldEnsureTimedFreezeOnReconcile(AppControlRule rule, long nowMillis) {
        return rule != null
                && rule.getMode() == ControlMode.TIMED_QUOTA
                && rule.getUnfreezeAtMillis() > 0L
                && nowMillis < rule.getUnfreezeAtMillis();
    }

    public static boolean shouldEnsureFrozenOnReconcile(AppControlRule rule, long nowMillis) {
        return shouldEnsureFrozenOnReconcile(rule, nowMillis, TimeZone.getDefault());
    }

    /**
     * 判断当前规则集合是否需要锁定系统时间与时区（只要存在任一定时段冻结或 3/5 分钟即锁定）。
     */
    public static boolean shouldEnforceTimeProtection(List<AppControlRule> rules) {
        if (rules == null || rules.isEmpty()) {
            return false;
        }
        for (AppControlRule rule : rules) {
            if (rule == null) {
                continue;
            }
            ControlMode mode = rule.getMode();
            if (mode == ControlMode.SCHEDULED_FREEZE || mode == ControlMode.TIMED_QUOTA) {
                return true;
            }
        }
        return false;
    }

    /**
     * 后台核对（DeviceAdminService 拉起 / 系统电源与升级广播）时判断应用当前是否应处于冻结状态。
     */
    public static boolean shouldEnsureFrozenOnReconcile(
            AppControlRule rule,
            long nowMillis,
            TimeZone timeZone
    ) {
        if (rule == null) {
            return false;
        }
        switch (rule.getMode()) {
            case BLOCK_OPEN:
                return true;
            case TIMED_QUOTA:
                return shouldEnsureTimedFreezeOnReconcile(rule, nowMillis);
            case SCHEDULED_FREEZE:
                return shouldFreezeForSchedule(rule, nowMillis, timeZone);
            case NONE:
            default:
                return false;
        }
    }

    public static boolean shouldFreezeForSchedule(AppControlRule rule, long nowMillis) {
        return shouldFreezeForSchedule(rule, nowMillis, TimeZone.getDefault());
    }

    public static boolean shouldFreezeForSchedule(
            AppControlRule rule,
            long nowMillis,
            TimeZone timeZone
    ) {
        return rule != null
                && rule.getMode() == ControlMode.SCHEDULED_FREEZE
                && ScheduleCalculator.isInAnyRange(rule.getScheduleRanges(), nowMillis, timeZone);
    }

    public static boolean shouldUnfreezeScheduledOnResume(AppControlRule rule, long nowMillis) {
        return shouldUnfreezeScheduledOnResume(rule, nowMillis, TimeZone.getDefault());
    }

    public static boolean shouldUnfreezeScheduledOnResume(
            AppControlRule rule,
            long nowMillis,
            TimeZone timeZone
    ) {
        return rule != null
                && rule.getMode() == ControlMode.SCHEDULED_FREEZE
                && !ScheduleCalculator.isInAnyRange(rule.getScheduleRanges(), nowMillis, timeZone);
    }
}
