package com.goodnight;

import com.goodnight.model.AppControlRule;
import com.goodnight.model.ControlDecision;
import com.goodnight.model.ControlMode;
import com.goodnight.model.ScheduleTimeRange;
import com.goodnight.policy.ControlPolicyCalculator;

import org.junit.Test;

import java.util.Arrays;
import java.util.Calendar;
import java.util.Collections;
import java.util.List;
import java.util.TimeZone;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * 验证互斥三模式（完全禁止 / 3/5 分钟 / 定时段冻结）、广播恢复判断及锁定状态流转逻辑。
 */
public class ControlPolicyCalculatorTest {

    private static final TimeZone TZ = TimeZone.getTimeZone("Asia/Shanghai");

    private static long millisAt(int year, int month, int day, int hour, int minute) {
        Calendar cal = Calendar.getInstance(TZ);
        cal.clear();
        cal.set(year, month, day, hour, minute, 0);
        return cal.getTimeInMillis();
    }

    @Test
    public void blockOnly_freezesAndBlocksUninstallWithoutObserverOrAlarm() {
        ControlDecision decision = ControlPolicyCalculator.evaluateModeUpdate(
                null, ControlMode.BLOCK_OPEN, Collections.emptyList(), 1_000L, TZ);

        assertTrue(decision.shouldKeepRule());
        assertTrue(decision.shouldBlockUninstall());
        assertTrue(decision.shouldSuspendPackage());
        assertFalse(decision.shouldRegisterObserver());
        assertFalse(decision.shouldUnregisterObserver());
        assertFalse(decision.shouldRescheduleAlarm());
        assertEquals(0L, decision.getNextUnfreezeAtMillis());
    }

    @Test
    public void timedOnly_keepsUninstallBlockedAndRegistersObserver() {
        ControlDecision decision = ControlPolicyCalculator.evaluateModeUpdate(
                null, ControlMode.TIMED_QUOTA, Collections.emptyList(), 1_000L, TZ);

        assertTrue(decision.shouldKeepRule());
        assertTrue(decision.shouldBlockUninstall());
        assertFalse(decision.shouldSuspendPackage());
        assertTrue(decision.shouldRegisterObserver());
        assertFalse(decision.shouldUnregisterObserver());
        assertFalse(decision.shouldRescheduleAlarm());
        assertEquals(0L, decision.getNextUnfreezeAtMillis());
    }

    @Test
    public void switchFromTimedToBlock_freezesAndUnregistersPreviousObserver() {
        AppControlRule existingTimed = new AppControlRule(
                "com.example.video", ControlMode.TIMED_QUOTA,
                Collections.emptyList(), 101, 0L, false, null, 1_000L);

        ControlDecision decision = ControlPolicyCalculator.evaluateModeUpdate(
                existingTimed, ControlMode.BLOCK_OPEN, Collections.emptyList(), 2_000L, TZ);

        assertTrue(decision.shouldKeepRule());
        assertTrue(decision.shouldBlockUninstall());
        assertTrue(decision.shouldSuspendPackage());
        assertFalse(decision.shouldRegisterObserver());
        assertTrue(decision.shouldUnregisterObserver());
        assertFalse(decision.shouldRescheduleAlarm());
        assertEquals(0L, decision.getNextUnfreezeAtMillis());
    }

    @Test
    public void switchFromTimedToScheduled_unregistersObserverAndReschedulesAlarm() {
        AppControlRule existingTimed = new AppControlRule(
                "com.example.video", ControlMode.TIMED_QUOTA,
                Collections.emptyList(), 101, 0L, false, null, 1_000L);
        List<ScheduleTimeRange> ranges = Collections.singletonList(
                new ScheduleTimeRange(23 * 60, 7 * 60));

        long insideWindow = millisAt(2026, Calendar.DECEMBER, 17, 23, 30);
        ControlDecision inDecision = ControlPolicyCalculator.evaluateModeUpdate(
                existingTimed, ControlMode.SCHEDULED_FREEZE, ranges, insideWindow, TZ);
        assertTrue(inDecision.shouldKeepRule());
        assertTrue(inDecision.shouldBlockUninstall());
        assertTrue(inDecision.shouldSuspendPackage());
        assertTrue(inDecision.shouldUnregisterObserver());
        assertTrue(inDecision.shouldRescheduleAlarm());

        long outsideWindow = millisAt(2026, Calendar.DECEMBER, 17, 12, 0);
        ControlDecision outDecision = ControlPolicyCalculator.evaluateModeUpdate(
                existingTimed, ControlMode.SCHEDULED_FREEZE, ranges, outsideWindow, TZ);
        assertTrue(outDecision.shouldKeepRule());
        assertTrue(outDecision.shouldBlockUninstall());
        assertFalse(outDecision.shouldSuspendPackage());
        assertTrue(outDecision.shouldUnregisterObserver());
        assertTrue(outDecision.shouldRescheduleAlarm());
    }

    @Test
    public void switchFromScheduledToTimed_reschedulesAlarmAndStartsObserver() {
        List<ScheduleTimeRange> ranges = Collections.singletonList(
                new ScheduleTimeRange(23 * 60, 7 * 60));
        AppControlRule existingScheduled = new AppControlRule(
                "com.example.video", ControlMode.SCHEDULED_FREEZE,
                ranges, 0, 0L, false, null, 1_000L);

        ControlDecision decision = ControlPolicyCalculator.evaluateModeUpdate(
                existingScheduled, ControlMode.TIMED_QUOTA, Collections.emptyList(), 2_000L, TZ);

        assertTrue(decision.shouldKeepRule());
        assertTrue(decision.shouldBlockUninstall());
        assertFalse(decision.shouldSuspendPackage());
        assertTrue(decision.shouldRegisterObserver());
        assertFalse(decision.shouldUnregisterObserver());
        assertTrue(decision.shouldRescheduleAlarm());
    }

    @Test
    public void modifyScheduleRange_updatesSuspensionAndRequestsAlarmReschedule() {
        AppControlRule existingScheduled = new AppControlRule(
                "com.example.video", ControlMode.SCHEDULED_FREEZE,
                Collections.singletonList(new ScheduleTimeRange(23 * 60, 7 * 60)),
                0, 0L, false, null, 1_000L);
        List<ScheduleTimeRange> daytimeOnly = Collections.singletonList(
                new ScheduleTimeRange(9 * 60, 12 * 60));

        long atMidnight = millisAt(2026, Calendar.DECEMBER, 18, 0, 15);
        ControlDecision movedOutside = ControlPolicyCalculator.evaluateModeUpdate(
                existingScheduled, ControlMode.SCHEDULED_FREEZE, daytimeOnly, atMidnight, TZ);
        assertTrue(movedOutside.shouldKeepRule());
        assertTrue(movedOutside.shouldBlockUninstall());
        assertFalse(movedOutside.shouldSuspendPackage());
        assertTrue(movedOutside.shouldRescheduleAlarm());

        long atTenAm = millisAt(2026, Calendar.DECEMBER, 18, 10, 0);
        ControlDecision movedInside = ControlPolicyCalculator.evaluateModeUpdate(
                existingScheduled, ControlMode.SCHEDULED_FREEZE, daytimeOnly, atTenAm, TZ);
        assertTrue(movedInside.shouldSuspendPackage());
        assertTrue(movedInside.shouldRescheduleAlarm());
    }

    @Test
    public void scheduledWithEmptyRanges_fallsBackToRemovalAndUnregistersPriorObserver() {
        AppControlRule existingTimed = new AppControlRule(
                "com.example.video", ControlMode.TIMED_QUOTA,
                Collections.emptyList(), 101, 0L, false, null, 1_000L);

        ControlDecision decision = ControlPolicyCalculator.evaluateModeUpdate(
                existingTimed, ControlMode.SCHEDULED_FREEZE, Collections.emptyList(), 2_000L, TZ);

        assertFalse(decision.shouldKeepRule());
        assertFalse(decision.shouldBlockUninstall());
        assertFalse(decision.shouldSuspendPackage());
        assertTrue(decision.shouldUnregisterObserver());
    }

    @Test
    public void timedReapply_preservesUnexpiredCooldownAndResumesAfterExpiry() {
        long unfreezeAt = 300_000L;
        AppControlRule cooling = new AppControlRule(
                "com.example.video", ControlMode.TIMED_QUOTA,
                Collections.emptyList(), 101, unfreezeAt, false, null, 1_000L);

        ControlDecision active = ControlPolicyCalculator.evaluateModeUpdate(
                cooling, ControlMode.TIMED_QUOTA, Collections.emptyList(), 200_000L, TZ);
        assertTrue(active.shouldSuspendPackage());
        assertFalse(active.shouldRegisterObserver());
        assertEquals(unfreezeAt, active.getNextUnfreezeAtMillis());

        ControlDecision expired = ControlPolicyCalculator.evaluateModeUpdate(
                cooling, ControlMode.TIMED_QUOTA, Collections.emptyList(), 300_000L, TZ);
        assertFalse(expired.shouldSuspendPackage());
        assertTrue(expired.shouldRegisterObserver());
        assertEquals(0L, expired.getNextUnfreezeAtMillis());
    }

    @Test
    public void turnOffScheduled_removesRuleAndRequestsAlarmReschedule() {
        List<ScheduleTimeRange> ranges = Collections.singletonList(
                new ScheduleTimeRange(9 * 60, 12 * 60));
        AppControlRule existingScheduled = new AppControlRule(
                "com.example.video", ControlMode.SCHEDULED_FREEZE,
                ranges, 0, 0L, false, null, 1_000L);

        ControlDecision decision = ControlPolicyCalculator.evaluateModeUpdate(
                existingScheduled, ControlMode.NONE, Collections.emptyList(), 2_000L, TZ);

        assertFalse(decision.shouldKeepRule());
        assertFalse(decision.shouldBlockUninstall());
        assertFalse(decision.shouldSuspendPackage());
        assertFalse(decision.shouldUnregisterObserver());
        assertTrue(decision.shouldRescheduleAlarm());
    }

    @Test
    public void cooldownAndScheduleChecks_respectModeBoundaries() {
        List<ScheduleTimeRange> ranges = Collections.singletonList(
                new ScheduleTimeRange(23 * 60, 7 * 60));
        AppControlRule watchingLocked = new AppControlRule(
                "pkg.a", ControlMode.TIMED_QUOTA,
                Collections.emptyList(), 100, 0L, true, null, 1_000L);
        AppControlRule coolingLocked = new AppControlRule(
                "pkg.a", ControlMode.TIMED_QUOTA,
                Collections.emptyList(), 100, 50_000L, true, null, 1_000L);
        AppControlRule blockRule = new AppControlRule(
                "pkg.b", ControlMode.BLOCK_OPEN,
                Collections.emptyList(), 0, 0L, true, null, 1_000L);
        AppControlRule scheduledRule = new AppControlRule(
                "pkg.c", ControlMode.SCHEDULED_FREEZE,
                ranges, 0, 0L, true, null, 1_000L);

        assertTrue(ControlPolicyCalculator.shouldTriggerCooldown(watchingLocked));
        assertFalse(ControlPolicyCalculator.shouldTriggerCooldown(coolingLocked));
        assertFalse(ControlPolicyCalculator.shouldTriggerCooldown(blockRule));
        assertFalse(ControlPolicyCalculator.shouldTriggerCooldown(scheduledRule));

        assertFalse(ControlPolicyCalculator.isTimedCooldownDue(coolingLocked, 49_999L));
        assertTrue(ControlPolicyCalculator.isTimedCooldownDue(coolingLocked, 50_000L));
        assertFalse(ControlPolicyCalculator.isTimedCooldownDue(blockRule, 60_000L));
        assertFalse(ControlPolicyCalculator.isTimedCooldownDue(scheduledRule, 60_000L));

        assertTrue(ControlPolicyCalculator.shouldRegisterObserverOnReconcile(watchingLocked));
        assertFalse(ControlPolicyCalculator.shouldRegisterObserverOnReconcile(coolingLocked));
        assertFalse(ControlPolicyCalculator.shouldRegisterObserverOnReconcile(blockRule));
        assertFalse(ControlPolicyCalculator.shouldRegisterObserverOnReconcile(scheduledRule));

        long atMidnight = millisAt(2026, Calendar.DECEMBER, 18, 0, 30);
        long atNoon = millisAt(2026, Calendar.DECEMBER, 18, 12, 0);
        assertTrue(ControlPolicyCalculator.shouldFreezeForSchedule(scheduledRule, atMidnight, TZ));
        assertFalse(ControlPolicyCalculator.shouldUnfreezeScheduledOnResume(scheduledRule, atMidnight, TZ));

        assertFalse(ControlPolicyCalculator.shouldFreezeForSchedule(scheduledRule, atNoon, TZ));
        assertTrue(ControlPolicyCalculator.shouldUnfreezeScheduledOnResume(scheduledRule, atNoon, TZ));

        assertFalse(ControlPolicyCalculator.shouldUnfreezeScheduledOnResume(blockRule, atNoon, TZ));
        assertFalse(ControlPolicyCalculator.shouldFreezeForSchedule(watchingLocked, atMidnight, TZ));

        // 后台拉起核对：只补冻结（完全禁止 / 未到期 3/5 分钟 / 处于时段内定时冻结），不触发解冻
        assertTrue(ControlPolicyCalculator.shouldEnsureTimedFreezeOnReconcile(coolingLocked, 49_999L));
        assertFalse(ControlPolicyCalculator.shouldEnsureTimedFreezeOnReconcile(coolingLocked, 50_000L));
        assertFalse(ControlPolicyCalculator.shouldEnsureTimedFreezeOnReconcile(watchingLocked, 49_999L));

        assertTrue(ControlPolicyCalculator.shouldEnsureFrozenOnReconcile(blockRule, atNoon, TZ));
        assertFalse(ControlPolicyCalculator.shouldEnsureFrozenOnReconcile(watchingLocked, 49_999L, TZ));
        assertTrue(ControlPolicyCalculator.shouldEnsureFrozenOnReconcile(coolingLocked, 49_999L, TZ));
        assertFalse(ControlPolicyCalculator.shouldEnsureFrozenOnReconcile(coolingLocked, 50_000L, TZ));
        assertTrue(ControlPolicyCalculator.shouldEnsureFrozenOnReconcile(scheduledRule, atMidnight, TZ));
        assertFalse(ControlPolicyCalculator.shouldEnsureFrozenOnReconcile(scheduledRule, atNoon, TZ));

        // 3/5 分钟补监听策略：高危强制补，常规场景仅当 FLAG_NO_CREATE 令牌丢失（hasCallbackToken=false）才补
        assertTrue(ControlPolicyCalculator.shouldReRegisterTimedObserver(watchingLocked, false, false));
        assertFalse(ControlPolicyCalculator.shouldReRegisterTimedObserver(watchingLocked, false, true));
        assertTrue(ControlPolicyCalculator.shouldReRegisterTimedObserver(watchingLocked, true, true));
        assertFalse(ControlPolicyCalculator.shouldReRegisterTimedObserver(coolingLocked, true, false));
        assertFalse(ControlPolicyCalculator.shouldReRegisterTimedObserver(blockRule, true, false));
        assertFalse(ControlPolicyCalculator.shouldReRegisterTimedObserver(scheduledRule, true, false));
    }

    @Test
    public void lockRules_enforceNeedAppAndIncrementalLocking() {
        AppControlRule unlocked = new AppControlRule(
                "pkg.new", ControlMode.SCHEDULED_FREEZE,
                Collections.singletonList(new ScheduleTimeRange(22 * 60, 6 * 60)),
                0, 0L, false, null, 1_000L);
        AppControlRule locked = unlocked.withLocked(true);

        assertTrue(ControlPolicyCalculator.canModifyRule(null));
        assertTrue(ControlPolicyCalculator.canModifyRule(unlocked));
        assertFalse(ControlPolicyCalculator.canModifyRule(locked));

        assertEquals(ControlPolicyCalculator.LockEligibility.NEED_AT_LEAST_ONE_APP,
                ControlPolicyCalculator.checkLockEligibility(false, Collections.emptyList()));
        assertEquals(ControlPolicyCalculator.LockEligibility.CAN_LOCK,
                ControlPolicyCalculator.checkLockEligibility(false, Collections.singletonList(unlocked)));
        assertEquals(ControlPolicyCalculator.LockEligibility.ALREADY_LOCKED,
                ControlPolicyCalculator.checkLockEligibility(true, Collections.singletonList(locked)));
        // 已锁定过全局设置后新增未锁定的定时应用时，允许再次点击锁定设置
        assertEquals(ControlPolicyCalculator.LockEligibility.CAN_LOCK,
                ControlPolicyCalculator.checkLockEligibility(true, Arrays.asList(locked, unlocked)));
    }

    @Test
    public void timeProtection_enforcedWheneverTimedOrScheduledRuleExists() {
        AppControlRule blockOnly = new AppControlRule(
                "pkg.block", ControlMode.BLOCK_OPEN,
                Collections.emptyList(), 0, 0L, false, null, 1_000L);
        AppControlRule timedOnly = new AppControlRule(
                "pkg.timed", ControlMode.TIMED_QUOTA,
                Collections.emptyList(), 100, 0L, false, null, 1_000L);
        AppControlRule scheduledOnly = new AppControlRule(
                "pkg.sch", ControlMode.SCHEDULED_FREEZE,
                Collections.singletonList(new ScheduleTimeRange(23 * 60, 7 * 60)),
                0, 0L, false, null, 1_000L);

        assertFalse(ControlPolicyCalculator.shouldEnforceTimeProtection(Collections.emptyList()));
        assertFalse(ControlPolicyCalculator.shouldEnforceTimeProtection(Collections.singletonList(blockOnly)));
        assertTrue(ControlPolicyCalculator.shouldEnforceTimeProtection(Collections.singletonList(timedOnly)));
        assertTrue(ControlPolicyCalculator.shouldEnforceTimeProtection(Collections.singletonList(scheduledOnly)));
        assertTrue(ControlPolicyCalculator.shouldEnforceTimeProtection(Arrays.asList(blockOnly, scheduledOnly)));
        assertTrue(ControlPolicyCalculator.shouldEnforceTimeProtection(Arrays.asList(blockOnly, timedOnly)));
    }
}
