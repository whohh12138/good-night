package com.goodnight;

import com.goodnight.model.AppControlRule;
import com.goodnight.model.ControlMode;
import com.goodnight.model.ScheduleTimeRange;
import com.goodnight.policy.ScheduleCalculator;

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
 * 验证定时段冻结区间模型（含跨零点、排序去重）与全局唯一开始闹钟时间计算。
 */
public class ScheduleCalculatorTest {

    private static final TimeZone TZ = TimeZone.getTimeZone("Asia/Shanghai");

    private static long millisAt(int year, int month, int day, int hour, int minute, int second) {
        Calendar cal = Calendar.getInstance(TZ);
        cal.clear();
        cal.set(year, month, day, hour, minute, second);
        return cal.getTimeInMillis();
    }

    @Test
    public void sameDayRange_respectsHalfOpenInterval() {
        ScheduleTimeRange daytime = new ScheduleTimeRange(9 * 60, 12 * 60 + 30);

        assertFalse(ScheduleCalculator.isInRange(daytime, 8 * 60 + 59));
        assertTrue(ScheduleCalculator.isInRange(daytime, 9 * 60));
        assertTrue(ScheduleCalculator.isInRange(daytime, 12 * 60 + 29));
        assertFalse(ScheduleCalculator.isInRange(daytime, 12 * 60 + 30));
    }

    @Test
    public void overnightRange_wrapsMidnightCleanly() {
        ScheduleTimeRange overnight = new ScheduleTimeRange(23 * 60, 7 * 60);

        assertFalse(ScheduleCalculator.isInRange(overnight, 22 * 60 + 59));
        assertTrue(ScheduleCalculator.isInRange(overnight, 23 * 60));
        assertTrue(ScheduleCalculator.isInRange(overnight, 23 * 60 + 59));
        assertTrue(ScheduleCalculator.isInRange(overnight, 0));
        assertTrue(ScheduleCalculator.isInRange(overnight, 6 * 60 + 59));
        assertFalse(ScheduleCalculator.isInRange(overnight, 7 * 60));
    }

    @Test
    public void multipleRanges_detectsMembershipAcrossWindows() {
        List<ScheduleTimeRange> ranges = Arrays.asList(
                new ScheduleTimeRange(8 * 60, 9 * 60),
                new ScheduleTimeRange(23 * 60, 7 * 60)
        );

        assertTrue(ScheduleCalculator.isInAnyRange(
                ranges, millisAt(2026, Calendar.DECEMBER, 17, 8, 30, 0), TZ));
        assertFalse(ScheduleCalculator.isInAnyRange(
                ranges, millisAt(2026, Calendar.DECEMBER, 17, 15, 0, 0), TZ));
        assertTrue(ScheduleCalculator.isInAnyRange(
                ranges, millisAt(2026, Calendar.DECEMBER, 18, 2, 15, 0), TZ));
    }

    @Test
    public void nextStartMillis_picksTodayOrTomorrowDependingOnCurrentTime() {
        ScheduleTimeRange morning = new ScheduleTimeRange(9 * 60, 11 * 60);

        long before = millisAt(2026, Calendar.DECEMBER, 17, 8, 59, 59);
        assertEquals(
                millisAt(2026, Calendar.DECEMBER, 17, 9, 0, 0),
                ScheduleCalculator.nextStartMillis(morning, before, TZ)
        );

        long exact = millisAt(2026, Calendar.DECEMBER, 17, 9, 0, 0);
        assertEquals(
                millisAt(2026, Calendar.DECEMBER, 18, 9, 0, 0),
                ScheduleCalculator.nextStartMillis(morning, exact, TZ)
        );
    }

    @Test
    public void findGlobalNextStartMillis_returnsEarliestScheduledStartAcrossApps() {
        AppControlRule blockApp = new AppControlRule(
                "pkg.block", ControlMode.BLOCK_OPEN,
                Collections.emptyList(), 0, 0L, false, null, 1L);
        AppControlRule appA = new AppControlRule(
                "pkg.a", ControlMode.SCHEDULED_FREEZE,
                Arrays.asList(
                        new ScheduleTimeRange(8 * 60, 9 * 60),
                        new ScheduleTimeRange(23 * 60, 7 * 60)
                ),
                0, 0L, false, null, 2L);
        AppControlRule appB = new AppControlRule(
                "pkg.b", ControlMode.SCHEDULED_FREEZE,
                Collections.singletonList(new ScheduleTimeRange(13 * 60 + 30, 14 * 60)),
                0, 0L, false, null, 3L);

        long now = millisAt(2026, Calendar.DECEMBER, 17, 10, 0, 0);
        long globalNext = ScheduleCalculator.findGlobalNextStartMillis(
                Arrays.asList(blockApp, appA, appB), now, TZ);

        assertEquals(millisAt(2026, Calendar.DECEMBER, 17, 13, 30, 0), globalNext);
        assertEquals(0L, ScheduleCalculator.findGlobalNextStartMillis(
                Collections.singletonList(blockApp), now, TZ));

        assertEquals(23 * 60, ScheduleCalculator.findNextStartMinute(appA.getScheduleRanges(), now, TZ));
    }

    @Test(expected = IllegalArgumentException.class)
    public void sameStartAndEndMinute_throwsException() {
        new ScheduleTimeRange(10 * 60, 10 * 60);
    }

    @Test
    public void normalize_deduplicatesAndSortsRanges() {
        ScheduleTimeRange late = new ScheduleTimeRange(23 * 60, 7 * 60);
        ScheduleTimeRange morning = new ScheduleTimeRange(8 * 60, 9 * 60);
        List<ScheduleTimeRange> normalized = ScheduleTimeRange.normalize(
                Arrays.asList(late, morning, late));

        assertEquals(2, normalized.size());
        assertEquals(morning, normalized.get(0));
        assertEquals(late, normalized.get(1));
    }
}
