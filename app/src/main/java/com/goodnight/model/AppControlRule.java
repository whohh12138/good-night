package com.goodnight.model;

import java.util.Collections;
import java.util.List;
import java.util.Objects;

/**
 * 单个应用的管控规则模型：三项管控方案（完全禁止、3/5 分钟、定时段冻结）互斥单选。
 */
public final class AppControlRule {

    private final String packageName;
    private final ControlMode mode;
    private final List<ScheduleTimeRange> scheduleRanges;
    private final int observerId;
    private final long unfreezeAtMillis;
    private final boolean locked;
    private final String lastError;
    private final long updatedAtMillis;

    public AppControlRule(
            String packageName,
            ControlMode mode,
            List<ScheduleTimeRange> scheduleRanges,
            int observerId,
            long unfreezeAtMillis,
            boolean locked,
            String lastError,
            long updatedAtMillis
    ) {
        this.packageName = Objects.requireNonNull(packageName, "packageName");
        this.mode = mode == null ? ControlMode.NONE : mode;
        this.scheduleRanges = this.mode == ControlMode.SCHEDULED_FREEZE
                ? ScheduleTimeRange.normalize(scheduleRanges)
                : Collections.emptyList();
        this.observerId = observerId;
        this.unfreezeAtMillis = this.mode == ControlMode.TIMED_QUOTA
                ? Math.max(0L, unfreezeAtMillis)
                : 0L;
        this.locked = locked;
        this.lastError = lastError;
        this.updatedAtMillis = updatedAtMillis;
    }

    public String getPackageName() {
        return packageName;
    }

    public ControlMode getMode() {
        return mode;
    }

    public List<ScheduleTimeRange> getScheduleRanges() {
        return scheduleRanges;
    }

    public boolean isBlockOpen() {
        return mode == ControlMode.BLOCK_OPEN;
    }

    public boolean isTimedControlEnabled() {
        return mode == ControlMode.TIMED_QUOTA;
    }

    public boolean isScheduledFreezeEnabled() {
        return mode == ControlMode.SCHEDULED_FREEZE;
    }

    public int getObserverId() {
        return observerId;
    }

    public long getUnfreezeAtMillis() {
        return unfreezeAtMillis;
    }

    public boolean isLocked() {
        return locked;
    }

    public String getLastError() {
        return lastError;
    }

    public long getUpdatedAtMillis() {
        return updatedAtMillis;
    }

    public boolean hasAnyRule() {
        if (mode == ControlMode.SCHEDULED_FREEZE) {
            return !scheduleRanges.isEmpty();
        }
        return mode != ControlMode.NONE;
    }

    public boolean isInCooldown() {
        return mode == ControlMode.TIMED_QUOTA && unfreezeAtMillis > 0L;
    }

    public AppControlRule withUnfreezeAt(long nextUnfreezeAtMillis, long updatedAtMillis) {
        return new AppControlRule(
                packageName,
                mode,
                scheduleRanges,
                observerId,
                nextUnfreezeAtMillis,
                locked,
                lastError,
                updatedAtMillis
        );
    }

    public AppControlRule withLocked(boolean nextLocked) {
        return new AppControlRule(
                packageName,
                mode,
                scheduleRanges,
                observerId,
                unfreezeAtMillis,
                nextLocked,
                lastError,
                updatedAtMillis
        );
    }

    public AppControlRule withLastError(String error) {
        return new AppControlRule(
                packageName,
                mode,
                scheduleRanges,
                observerId,
                unfreezeAtMillis,
                locked,
                error,
                updatedAtMillis
        );
    }
}
