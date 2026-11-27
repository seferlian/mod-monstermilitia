package com.monstermilitia.config;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import com.monstermilitia.MonsterMilitiaMod;

/**
 * Parsed form of the {@code active_days}, {@code active_time} and {@code active_dimID} options.
 *
 * <p>Supported formats:</p>
 * <ul>
 *     <li>{@code active_days}: moon phase numbers, either {@code 0}, {@code 0,4}, {@code 1-3} or
 *     any mix of them. Minecraft has eight moon phases, {@code 0} is the full moon and the rest
 *     follow the vanilla moon phase ({@code WorldProvider#getMoonPhase(long)}). Empty means
 *     "every day".</li>
 *     <li>{@code active_time}: time ranges of the day, either in ticks ({@code 13000-23000}), as
 *     clock time ({@code 19:00-05:00}) or any mix of them. A range may wrap around midnight.
 *     Empty means "the whole day".</li>
 *     <li>{@code active_dimID}: dimension ids, negative ids are allowed ({@code -1} is the
 *     Nether). Empty means "every dimension".</li>
 * </ul>
 *
 * <p>Invalid entries are skipped with a warning; when a non-empty option ends up without a single
 * valid entry it is treated as "not restricted", so a typo cannot silently disable the mod.</p>
 */
public final class Schedule {

    /** 24000 ticks per Minecraft day. */
    public static final long TICKS_PER_DAY = 24000L;
    /** Minecraft cycles through eight moon phases, {@code 0} is the full moon. */
    public static final int PHASES_PER_CYCLE = 8;

    private final boolean[] phases;
    private final boolean everyPhase;
    private final List<int[]> times;
    private final int[] dimensions;

    private Schedule(boolean[] phases, boolean everyPhase, List<int[]> times, int[] dimensions) {
        this.phases = phases;
        this.everyPhase = everyPhase;
        this.times = times;
        this.dimensions = dimensions;
    }

    /** A schedule without any restriction. */
    public static Schedule always() {
        return new Schedule(null, true, Collections.<int[]>emptyList(), new int[0]);
    }

    public static Schedule parse(String[] dayValues, String[] timeValues, String[] dimensionValues) {
        boolean[] phaseTable = new boolean[PHASES_PER_CYCLE];
        boolean everyPhase = true;
        for (String value : entries(dayValues)) {
            if (parsePhases(value, phaseTable)) {
                everyPhase = false;
            }
        }

        List<int[]> timeRanges = new ArrayList<>();
        for (String value : entries(timeValues)) {
            int[] range = parseTimeRange(value);
            if (range != null) {
                timeRanges.add(range);
            }
        }

        List<Integer> dimensionList = new ArrayList<>();
        for (String value : entries(dimensionValues)) {
            try {
                int dimension = Integer.parseInt(value.trim());
                if (!dimensionList.contains(dimension)) {
                    dimensionList.add(dimension);
                }
            } catch (NumberFormatException e) {
                warn("active_dimID", value, "not a dimension id");
            }
        }
        int[] dimensionArray = new int[dimensionList.size()];
        for (int i = 0; i < dimensionArray.length; i++) {
            dimensionArray[i] = dimensionList.get(i);
        }

        return new Schedule(phaseTable, everyPhase, timeRanges, dimensionArray);
    }

    /** @return whether the given moon phase ({@code 0..7}, {@code 0} is the full moon) is active */
    public boolean isPhaseActive(int phase) {
        if (this.everyPhase) {
            return true;
        }
        if (phase < 0 || phase >= PHASES_PER_CYCLE) {
            return true;
        }
        return this.phases[phase];
    }

    /** @return whether the given time of the day (0..23999) is inside one of the ranges */
    public boolean isTimeActive(long dayTime) {
        if (this.times.isEmpty()) {
            return true;
        }
        for (int[] range : this.times) {
            if (range[0] <= range[1]) {
                if (dayTime >= range[0] && dayTime <= range[1]) {
                    return true;
                }
            } else if (dayTime >= range[0] || dayTime <= range[1]) {
                // The range wraps around midnight, e.g. 19:00-05:00.
                return true;
            }
        }
        return false;
    }

    /** @return whether the dimension is whitelisted (an empty whitelist allows all dimensions) */
    public boolean isDimensionActive(int dimension) {
        if (this.dimensions.length == 0) {
            return true;
        }
        for (int allowed : this.dimensions) {
            if (allowed == dimension) {
                return true;
            }
        }
        return false;
    }

    private static List<String> entries(String[] values) {
        List<String> result = new ArrayList<>();
        if (values == null) {
            return result;
        }
        for (String value : values) {
            if (value == null) {
                continue;
            }
            for (String part : value.split(",")) {
                String token = part.trim();
                if (!token.isEmpty()) {
                    result.add(token);
                }
            }
        }
        return result;
    }

    /** @return {@code true} if at least one moon phase was added to {@code target} */
    private static boolean parsePhases(String value, boolean[] target) {
        int dash = value.indexOf('-', 1);
        if (dash > 0) {
            int from = parsePhase(value.substring(0, dash));
            int to = parsePhase(value.substring(dash + 1));
            if (from < 0 || to < 0) {
                return false;
            }
            if (from > to) {
                int swap = from;
                from = to;
                to = swap;
            }
            for (int phase = from; phase <= to; phase++) {
                target[phase] = true;
            }
            return true;
        }
        int phase = parsePhase(value);
        if (phase < 0) {
            return false;
        }
        target[phase] = true;
        return true;
    }

    private static int parsePhase(String value) {
        try {
            int phase = Integer.parseInt(value.trim());
            if (phase >= 0 && phase < PHASES_PER_CYCLE) {
                return phase;
            }
            warn("active_days", value, "moon phase must be between 0 and " + (PHASES_PER_CYCLE - 1));
        } catch (NumberFormatException e) {
            warn("active_days", value, "not a moon phase number");
        }
        return -1;
    }

    private static int[] parseTimeRange(String value) {
        int dash = value.indexOf('-', 1);
        if (dash < 0) {
            warn("active_time", value, "expected a range like 13000-23000 or 19:00-05:00");
            return null;
        }
        int start = parseTime(value.substring(0, dash));
        int end = parseTime(value.substring(dash + 1));
        if (start < 0 || end < 0) {
            return null;
        }
        if (start == TICKS_PER_DAY) {
            start = 0;
        }
        return new int[]{start, end};
    }

    /** Accepts ticks (0..23999) and clock time ({@code HH:MM}, the end may be 24000). */
    private static int parseTime(String value) {
        String token = value.trim();
        int colon = token.indexOf(':');
        try {
            if (colon > 0) {
                int hours = Integer.parseInt(token.substring(0, colon).trim());
                int minutes = Integer.parseInt(token.substring(colon + 1).trim());
                if (hours < 0 || hours > 24 || minutes < 0 || minutes > 59) {
                    warn("active_time", value, "clock time out of range");
                    return -1;
                }
                return normalizeTime(hours * 1000 + (minutes * 1000) / 60, value);
            }
            return normalizeTime(Integer.parseInt(token), value);
        } catch (NumberFormatException e) {
            warn("active_time", value, "not a tick or clock time");
            return -1;
        }
    }

    private static int normalizeTime(int ticks, String value) {
        if (ticks < 0 || ticks > TICKS_PER_DAY) {
            warn("active_time", value, "time must be between 0 and " + TICKS_PER_DAY);
            return -1;
        }
        // 24000 is kept as an end point, so "0-24000" covers the whole day.
        return ticks;
    }

    private static void warn(String key, String value, String reason) {
        MonsterMilitiaMod.LOGGER.warn("Monster Militia config '{}': ignoring '{}' - {}", key, value, reason);
    }
}
