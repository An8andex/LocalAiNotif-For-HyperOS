package io.github.an8andex.hyperdigest;

import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;

/** Pure helpers for the fixed-time message digest schedule. */
final class DigestSchedule {
    static final int MAX_TIMES = 4;

    private DigestSchedule() {}

    /** Parses "HH:mm" into minutes after midnight, or -1 when invalid. */
    static int parseTime(String raw) {
        if (raw == null) return -1;
        String value = raw.trim();
        int colon = value.indexOf(':');
        if (colon <= 0 || colon != value.lastIndexOf(':')) return -1;
        try {
            int hour = Integer.parseInt(value.substring(0, colon).trim());
            int minute = Integer.parseInt(value.substring(colon + 1).trim());
            if (hour < 0 || hour > 23 || minute < 0 || minute > 59) return -1;
            return hour * 60 + minute;
        } catch (NumberFormatException e) {
            return -1;
        }
    }

    static String formatTime(int minutes) {
        int normalized = ((minutes % 1440) + 1440) % 1440;
        return String.format(Locale.ROOT, "%02d:%02d", normalized / 60, normalized % 60);
    }

    /** Number of valid HH:mm lines, including entries beyond the four-time cap. */
    static int countValidTimes(String raw) {
        if (raw == null) return 0;
        int count = 0;
        for (String line : raw.split("\\r?\\n")) {
            if (parseTime(line) >= 0) count++;
        }
        return count;
    }

    /** Whether the raw input lists more valid HH:mm entries than the four-time cap. */
    static boolean exceedsMaxTimes(String raw) {
        return countValidTimes(raw) > MAX_TIMES;
    }

    /** One time per line, deduplicated, sorted and capped at four entries. */
    static List<Integer> parseTimes(String raw) {
        ArrayList<Integer> out = new ArrayList<>();
        if (raw == null) return out;
        LinkedHashSet<Integer> unique = new LinkedHashSet<>();
        for (String line : raw.split("\\r?\\n")) {
            int minutes = parseTime(line);
            if (minutes >= 0) unique.add(minutes);
        }
        List<Integer> sorted = new ArrayList<>(unique);
        sorted.sort(Integer::compareTo);
        for (int minutes : sorted) {
            if (out.size() >= MAX_TIMES) break;
            out.add(minutes);
        }
        return out;
    }

    static String normalizeTimes(String raw) {
        List<Integer> times = parseTimes(raw);
        StringBuilder out = new StringBuilder();
        for (int minutes : times) {
            if (out.length() > 0) out.append('\n');
            out.append(formatTime(minutes));
        }
        return out.toString();
    }

    static long nextTriggerAt(List<Integer> times, long nowMillis, ZoneId zone) {
        if (times == null || times.isEmpty()) return -1L;
        ZonedDateTime now = ZonedDateTime.ofInstant(java.time.Instant.ofEpochMilli(nowMillis), zone);
        long best = Long.MAX_VALUE;
        for (int minutes : times) {
            int hour = minutes / 60;
            int minute = minutes % 60;
            ZonedDateTime candidate = now.withHour(hour).withMinute(minute).withSecond(0).withNano(0);
            if (!candidate.isAfter(now)) candidate = candidate.plusDays(1);
            long millis = candidate.toInstant().toEpochMilli();
            if (millis < best) best = millis;
        }
        return best == Long.MAX_VALUE ? -1L : best;
    }

    static long nextTriggerAt(List<Integer> times, long nowMillis) {
        return nextTriggerAt(times, nowMillis, ZoneId.systemDefault());
    }
}
