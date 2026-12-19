package com.goodnight.policy;

import com.goodnight.model.AppControlRule;
import com.goodnight.model.ControlMode;
import com.goodnight.model.ScheduleTimeRange;

import java.util.Calendar;
import java.util.List;
import java.util.TimeZone;

/**
 * 纯 Java 定时段冻结时间计算器：负责时段命中判断及全局最近冻结开始时刻计算。
 */
public final class ScheduleCalculator {

    private ScheduleCalculator() {
    }

    public static boolean isInRange(ScheduleTimeRange range, int currentMinuteOfDay) {
        int start = range.getStartMinute();
        int end = range.getEndMinute();
        if (start < end) {
            return currentMinuteOfDay >= start && currentMinuteOfDay < end;
        }
        // 跨零点区间（如 23:00 - 07:00）
        return currentMinuteOfDay >= start || currentMinuteOfDay < end;
    }

    public static boolean isInAnyRange(List<ScheduleTimeRange> ranges, long nowMillis) {
        return isInAnyRange(ranges, nowMillis, TimeZone.getDefault());
    }

    public static boolean isInAnyRange(
            List<ScheduleTimeRange> ranges,
            long nowMillis,
            TimeZone timeZone
    ) {
        if (ranges == null || ranges.isEmpty()) {
            return false;
        }
        int currentMinute = getMinuteOfDay(nowMillis, timeZone);
        for (ScheduleTimeRange range : ranges) {
            if (isInRange(range, currentMinute)) {
                return true;
            }
        }
        return false;
    }

    public static long nextStartMillis(
            ScheduleTimeRange range,
            long nowMillis,
            TimeZone timeZone
    ) {
        Calendar cal = Calendar.getInstance(timeZone);
        cal.setTimeInMillis(nowMillis);
        cal.set(Calendar.HOUR_OF_DAY, range.getStartMinute() / 60);
        cal.set(Calendar.MINUTE, range.getStartMinute() % 60);
        cal.set(Calendar.SECOND, 0);
        cal.set(Calendar.MILLISECOND, 0);
        if (cal.getTimeInMillis() <= nowMillis) {
            cal.add(Calendar.DAY_OF_MONTH, 1);
        }
        return cal.getTimeInMillis();
    }

    /**
     * 计算所有「定时段冻结」规则中，距离当前最近的下一个开始时刻；若无则返回 0。
     */
    public static long findGlobalNextStartMillis(List<AppControlRule> rules, long nowMillis) {
        return findGlobalNextStartMillis(rules, nowMillis, TimeZone.getDefault());
    }

    public static long findGlobalNextStartMillis(
            List<AppControlRule> rules,
            long nowMillis,
            TimeZone timeZone
    ) {
        if (rules == null || rules.isEmpty()) {
            return 0L;
        }
        long minMillis = Long.MAX_VALUE;
        for (AppControlRule rule : rules) {
            if (rule.getMode() != ControlMode.SCHEDULED_FREEZE) {
                continue;
            }
            for (ScheduleTimeRange range : rule.getScheduleRanges()) {
                long candidate = nextStartMillis(range, nowMillis, timeZone);
                if (candidate < minMillis) {
                    minMillis = candidate;
                }
            }
        }
        return minMillis == Long.MAX_VALUE ? 0L : minMillis;
    }

    /**
     * 获取该应用接下来最近一次冻结开始的分钟数（用于界面展示「待 HH:mm 冻结」）。
     */
    public static int findNextStartMinute(List<ScheduleTimeRange> ranges, long nowMillis) {
        return findNextStartMinute(ranges, nowMillis, TimeZone.getDefault());
    }

    public static int findNextStartMinute(
            List<ScheduleTimeRange> ranges,
            long nowMillis,
            TimeZone timeZone
    ) {
        if (ranges == null || ranges.isEmpty()) {
            return -1;
        }
        long minMillis = Long.MAX_VALUE;
        int bestStartMinute = -1;
        for (ScheduleTimeRange range : ranges) {
            long candidate = nextStartMillis(range, nowMillis, timeZone);
            if (candidate < minMillis) {
                minMillis = candidate;
                bestStartMinute = range.getStartMinute();
            }
        }
        return bestStartMinute;
    }

    private static int getMinuteOfDay(long nowMillis, TimeZone timeZone) {
        Calendar cal = Calendar.getInstance(timeZone);
        cal.setTimeInMillis(nowMillis);
        return cal.get(Calendar.HOUR_OF_DAY) * 60 + cal.get(Calendar.MINUTE);
    }
}
