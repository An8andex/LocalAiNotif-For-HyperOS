package io.github.an8andex.hyperdigest;

import java.time.ZonedDateTime;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;

/**
 * Pure scheduling helpers for the beta idle-window batching feature. Kept free of Android
 * types so the window selection, keyword matching and limit calculations can be unit tested.
 */
final class IdleSchedule {
    static final int BUCKETS = 24;
    static final int QUIET_WINDOW_HOURS = 5;
    static final int LEARN_MIN_HOURS = 48;
    static final int LEARN_MIN_SAMPLES = 100;
    static final int MAX_KEYWORDS = 50;
    static final int MAX_KEYWORD_LENGTH = 24;
    static final int MAX_KEYWORDS_CHARS = 1600;
    static final int[] MAX_WAIT_OPTIONS = {0, 2, 4, 6, 8, 12};
    static final int[] MAX_BACKLOG_OPTIONS = {0, 10, 20, 30, 50};
    static final int DEFAULT_AUTO_MAX_WAIT_HOURS = 6;
    static final int DEFAULT_AUTO_MAX_BACKLOG = 20;

    private IdleSchedule() {}

    static boolean isLearned(int samples, long firstSampleAtMs, long nowMs) {
        return samples >= LEARN_MIN_SAMPLES && firstSampleAtMs > 0
                && nowMs - firstSampleAtMs >= LEARN_MIN_HOURS * 3_600_000L;
    }

    static int progressHours(long firstSampleAtMs, long nowMs) {
        if (firstSampleAtMs <= 0 || nowMs <= firstSampleAtMs) return 0;
        long hours = (nowMs - firstSampleAtMs) / 3_600_000L;
        return (int) Math.max(0, Math.min(LEARN_MIN_HOURS, hours));
    }

    /**
     * Picks the quietest contiguous window on a circular 24-hour clock. Ties are resolved by
     * preferring windows that overlap the night hours (22:00-06:00).
     */
    static int[] chooseQuietWindow(int[] buckets) {
        int[] values = new int[BUCKETS];
        for (int i = 0; i < BUCKETS; i++) {
            values[i] = buckets != null && i < buckets.length ? Math.max(0, buckets[i]) : 0;
        }
        int bestStart = 1;
        long bestSum = Long.MAX_VALUE;
        int bestNight = -1;
        for (int start = 0; start < BUCKETS; start++) {
            long sum = 0;
            int night = 0;
            for (int k = 0; k < QUIET_WINDOW_HOURS; k++) {
                int hour = (start + k) % BUCKETS;
                sum += values[hour];
                if (hour >= 22 || hour < 6) night++;
            }
            if (sum < bestSum || (sum == bestSum && night > bestNight)) {
                bestSum = sum;
                bestStart = start;
                bestNight = night;
            }
        }
        return new int[]{bestStart, QUIET_WINDOW_HOURS};
    }

    static boolean inWindow(int start, int length, int hour) {
        if (length <= 0) return false;
        if (length >= 24) return true;
        int s = ((start % 24) + 24) % 24;
        int h = ((hour % 24) + 24) % 24;
        for (int k = 0; k < length; k++) {
            if ((s + k) % 24 == h) return true;
        }
        return false;
    }

    /** Delay until the next quiet-window start, or 0 when already inside the window. */
    static long millisUntilWindowStart(int start, int length, ZonedDateTime now) {
        if (inWindow(start, length, now.getHour())) return 0L;
        int s = ((start % 24) + 24) % 24;
        int diffHours = (s - now.getHour() + 24) % 24;
        ZonedDateTime target = now.plusHours(diffHours)
                .withMinute(0).withSecond(0).withNano(0);
        long millis = ChronoUnit.MILLIS.between(now, target);
        return Math.max(1000L, millis);
    }

    static int autoMaxWaitHours(int windowHours) {
        if (windowHours <= 0) return DEFAULT_AUTO_MAX_WAIT_HOURS;
        return Math.max(2, Math.min(8, windowHours));
    }

    static int autoMaxBacklog(int samples, long firstSampleAtMs, long nowMs) {
        if (samples <= 0 || firstSampleAtMs <= 0 || nowMs <= firstSampleAtMs) {
            return DEFAULT_AUTO_MAX_BACKLOG;
        }
        double days = Math.max(1.0, (nowMs - firstSampleAtMs) / 86_400_000.0);
        int perDay = (int) Math.round(samples / days);
        return Math.max(10, Math.min(30, 10 + perDay / 25));
    }

    static int sanitizeMaxWaitHours(int hours) {
        for (int option : MAX_WAIT_OPTIONS) {
            if (option == hours) return hours;
        }
        return 0;
    }

    static int sanitizeMaxBacklog(int groups) {
        for (int option : MAX_BACKLOG_OPTIONS) {
            if (option == groups) return groups;
        }
        return 0;
    }

    static boolean matchesKeyword(String title, String text, List<String> keywords) {
        if (keywords == null || keywords.isEmpty()) return false;
        String haystack = ((title == null ? "" : title) + "\n" + (text == null ? "" : text))
                .toLowerCase(Locale.ROOT);
        for (String raw : keywords) {
            if (raw == null) continue;
            String keyword = raw.trim().toLowerCase(Locale.ROOT);
            if (!keyword.isEmpty() && haystack.contains(keyword)) return true;
        }
        return false;
    }

    static List<String> parseKeywords(String raw) {
        ArrayList<String> out = new ArrayList<>();
        if (raw == null) return out;
        LinkedHashSet<String> seen = new LinkedHashSet<>();
        for (String line : raw.split("\\r?\\n")) {
            String trimmed = line.trim();
            if (trimmed.isEmpty()) continue;
            if (trimmed.length() > MAX_KEYWORD_LENGTH) {
                trimmed = trimmed.substring(0, MAX_KEYWORD_LENGTH);
            }
            if (seen.add(trimmed.toLowerCase(Locale.ROOT))) out.add(trimmed);
            if (out.size() >= MAX_KEYWORDS) break;
        }
        return out;
    }

    static String normalizeKeywords(String raw) {
        return String.join("\n", parseKeywords(raw));
    }
}
