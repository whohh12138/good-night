package com.goodnight.model;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;

/**
 * 定时段冻结的时间区间（本地分钟表示 0..1439，支持跨零点如 23:00 - 07:00）。
 */
public final class ScheduleTimeRange {

    public static final int MINUTES_PER_DAY = 24 * 60;

    private final int startMinute;
    private final int endMinute;

    public ScheduleTimeRange(int startMinute, int endMinute) {
        if (startMinute < 0 || startMinute >= MINUTES_PER_DAY) {
            throw new IllegalArgumentException("无效开始时间: " + startMinute);
        }
        if (endMinute < 0 || endMinute >= MINUTES_PER_DAY) {
            throw new IllegalArgumentException("无效结束时间: " + endMinute);
        }
        if (startMinute == endMinute) {
            throw new IllegalArgumentException("开始与结束时间不能相同");
        }
        this.startMinute = startMinute;
        this.endMinute = endMinute;
    }

    public int getStartMinute() {
        return startMinute;
    }

    public int getEndMinute() {
        return endMinute;
    }

    public boolean isOvernight() {
        return startMinute > endMinute;
    }

    public String format() {
        return formatMinute(startMinute) + " - " + formatMinute(endMinute);
    }

    public String formatCompact() {
        return formatMinute(startMinute) + "-" + formatMinute(endMinute);
    }

    public static String formatMinute(int minuteOfDay) {
        int hour = minuteOfDay / 60;
        int minute = minuteOfDay % 60;
        return String.format(Locale.US, "%02d:%02d", hour, minute);
    }

    public static List<ScheduleTimeRange> normalize(List<ScheduleTimeRange> raw) {
        if (raw == null || raw.isEmpty()) {
            return Collections.emptyList();
        }
        Set<ScheduleTimeRange> unique = new LinkedHashSet<>(raw);
        List<ScheduleTimeRange> sorted = new ArrayList<>(unique);
        sorted.sort(Comparator.comparingInt(ScheduleTimeRange::getStartMinute)
                .thenComparingInt(ScheduleTimeRange::getEndMinute));
        return Collections.unmodifiableList(sorted);
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) {
            return true;
        }
        if (!(o instanceof ScheduleTimeRange)) {
            return false;
        }
        ScheduleTimeRange that = (ScheduleTimeRange) o;
        return startMinute == that.startMinute && endMinute == that.endMinute;
    }

    @Override
    public int hashCode() {
        return Objects.hash(startMinute, endMinute);
    }
}
