package com.goodnight.model;

/**
 * 规则计算引擎输出的期望管控动作与最终状态。
 */
public final class ControlDecision {

    private final boolean keepRule;
    private final boolean blockUninstall;
    private final boolean suspendPackage;
    private final boolean registerObserver;
    private final boolean unregisterObserver;
    private final boolean rescheduleAlarm;
    private final long nextUnfreezeAtMillis;

    public ControlDecision(
            boolean keepRule,
            boolean blockUninstall,
            boolean suspendPackage,
            boolean registerObserver,
            boolean unregisterObserver,
            boolean rescheduleAlarm,
            long nextUnfreezeAtMillis
    ) {
        this.keepRule = keepRule;
        this.blockUninstall = blockUninstall;
        this.suspendPackage = suspendPackage;
        this.registerObserver = registerObserver;
        this.unregisterObserver = unregisterObserver;
        this.rescheduleAlarm = rescheduleAlarm;
        this.nextUnfreezeAtMillis = Math.max(0L, nextUnfreezeAtMillis);
    }

    public boolean shouldKeepRule() {
        return keepRule;
    }

    public boolean shouldBlockUninstall() {
        return blockUninstall;
    }

    public boolean shouldSuspendPackage() {
        return suspendPackage;
    }

    public boolean shouldRegisterObserver() {
        return registerObserver;
    }

    public boolean shouldUnregisterObserver() {
        return unregisterObserver;
    }

    public boolean shouldRescheduleAlarm() {
        return rescheduleAlarm;
    }

    public long getNextUnfreezeAtMillis() {
        return nextUnfreezeAtMillis;
    }
}
