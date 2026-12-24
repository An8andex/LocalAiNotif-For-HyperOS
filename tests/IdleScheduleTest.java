package io.github.an8andex.hyperdigest;

import java.time.ZonedDateTime;
import java.util.List;

/** Offline regression tests for the beta idle-window scheduling helpers. */
final class IdleScheduleTest {
    public static void main(String[] args) {
        learnsOnlyAfterEnoughTimeAndSamples();
        picksQuietestCircularWindow();
        detectsWindowsAcrossMidnight();
        computesNextWindowDelay();
        limitsAndSanitizers();
        adaptiveBacklogIsBounded();
        countsAreSanitizedAndSplit();
        keywordMatchingAndNormalization();
        System.out.println("IdleScheduleTest passed");
    }

    private static void learnsOnlyAfterEnoughTimeAndSamples() {
        long now = 100_000_000_000L;
        long first = now - 47 * 3_600_000L;
        require(!IdleSchedule.isLearned(200, first, now), "47 h is not enough learning time");
        first = now - 48 * 3_600_000L;
        require(IdleSchedule.isLearned(100, first, now), "48 h and 100 samples completes learning");
        require(!IdleSchedule.isLearned(99, first, now), "fewer than 100 samples is not enough");
        require(!IdleSchedule.isLearned(200, 0L, now), "missing first sample timestamp is not learned");
        require(IdleSchedule.progressHours(first, now) == 48, "progress clamps to 48 h");
        require(IdleSchedule.progressHours(now - 10 * 3_600_000L, now) == 10, "progress counts elapsed hours");
    }

    private static void picksQuietestCircularWindow() {
        int[] buckets = new int[24];
        for (int i = 0; i < 24; i++) buckets[i] = 50;
        buckets[1] = 0; buckets[2] = 0; buckets[3] = 0; buckets[4] = 0; buckets[5] = 0;
        int[] window = IdleSchedule.chooseQuietWindow(buckets);
        require(window[0] == 1 && window[1] == IdleSchedule.QUIET_WINDOW_HOURS,
                "picks the quietest 5-hour window, got start=" + window[0]);

        int[] allZero = new int[24];
        int[] fallback = IdleSchedule.chooseQuietWindow(allZero);
        require(fallback[0] >= 22 || fallback[0] < 6, "ties prefer night hours, got " + fallback[0]);

        int[] wrap = new int[24];
        for (int i = 0; i < 24; i++) wrap[i] = 80;
        wrap[23] = 0; wrap[0] = 0; wrap[1] = 0; wrap[2] = 0; wrap[3] = 0;
        int[] around = IdleSchedule.chooseQuietWindow(wrap);
        require(around[0] == 23, "handles a window crossing midnight, got " + around[0]);
    }

    private static void detectsWindowsAcrossMidnight() {
        require(IdleSchedule.inWindow(23, 5, 23), "23:00 inside 23-04");
        require(IdleSchedule.inWindow(23, 5, 2), "02:00 inside 23-04");
        require(!IdleSchedule.inWindow(23, 5, 4), "04:00 outside 23-04");
        require(IdleSchedule.inWindow(1, 24, 12), "full-day window contains all hours");
        require(!IdleSchedule.inWindow(1, 0, 1), "empty window contains nothing");
    }

    private static void computesNextWindowDelay() {
        ZonedDateTime inside = ZonedDateTime.of(2026, 12, 24, 2, 30, 0, 0, java.time.ZoneId.of("Asia/Shanghai"));
        require(IdleSchedule.millisUntilWindowStart(1, 5, inside) == 0L, "already inside window");

        ZonedDateTime before = ZonedDateTime.of(2026, 12, 24, 22, 15, 0, 0, java.time.ZoneId.of("Asia/Shanghai"));
        long delay = IdleSchedule.millisUntilWindowStart(1, 5, before);
        require(delay == (2 * 60 + 45) * 60_000L, "delay to 01:00 is 2h45m, got " + delay);

        ZonedDateTime after = ZonedDateTime.of(2026, 12, 24, 6, 0, 0, 0, java.time.ZoneId.of("Asia/Shanghai"));
        long wrapDelay = IdleSchedule.millisUntilWindowStart(23, 5, after);
        require(wrapDelay == 17 * 3_600_000L, "delay wraps to 23:00, got " + wrapDelay);
    }

    private static void limitsAndSanitizers() {
        require(IdleSchedule.autoMaxWaitHours(5) == 5, "auto wait follows window length");
        require(IdleSchedule.autoMaxWaitHours(1) == 2, "auto wait lower bound is 2 h");
        require(IdleSchedule.autoMaxWaitHours(24) == 8, "auto wait upper bound is 8 h");
        long now = 50 * 86_400_000L;
        require(IdleSchedule.autoMaxBacklog(50000000, 1L, now) == 50, "auto backlog saturates at 50");
        require(IdleSchedule.autoMaxBacklog(0, 0L, now) == IdleSchedule.DEFAULT_ADAPTIVE_BACKLOG,
                "auto backlog falls back to default");
        require(IdleSchedule.adaptiveBacklogForDailyMessages(0) == 20, "default before learning");
        require(IdleSchedule.adaptiveBacklogForDailyMessages(24) == 10, "low traffic clamps to 10");
        require(IdleSchedule.adaptiveBacklogForDailyMessages(960) == 20, "daily 960 maps to 20");
        require(IdleSchedule.adaptiveBacklogForDailyMessages(240000) == 50, "high traffic clamps to 50");
        require(IdleSchedule.sanitizeMaxWaitHours(4) == 4, "allowed wait option kept");
        require(IdleSchedule.sanitizeMaxWaitHours(3) == 0, "unknown wait option becomes auto");
        require(IdleSchedule.sanitizeMaxBacklog(20) == 20, "allowed backlog option kept");
        require(IdleSchedule.sanitizeMaxBacklog(15) == 0, "unknown backlog option becomes auto");
    }

    private static void adaptiveBacklogIsBounded() {
        long now = 50 * 86_400_000L;
        require(IdleSchedule.autoMaxBacklog(20 * 50, now - 50 * 86_400_000L, now) >= 10,
                "adaptive backlog respects lower bound");
        require(IdleSchedule.autoMaxBacklog(100000, 1L, now) <= 50,
                "adaptive backlog respects upper bound");
        int[] buckets = new int[24];
        buckets[9] = 120; buckets[18] = 80;
        require(IdleSchedule.dailyMessageRate(buckets, 200, now - 86_400_000L, now) == 200,
                "daily message rate uses message totals");
        require(IdleSchedule.dailyMessageRate(buckets, 0, 0L, now) == 0,
                "daily message rate is zero before learning");
        require(IdleSchedule.adaptiveBacklogForDailyMessages(480) == 10,
                "daily 480 rounds to lower bound");
        require(IdleSchedule.adaptiveBacklogForDailyMessages(2400) == 50,
                "daily 2400 clamps to upper bound");
        require(IdleSchedule.adaptiveBacklogForDailyMessages(1200) == 25,
                "adaptive backlog grows with daily volume");
    }

    private static void countsAreSanitizedAndSplit() {
        int[] counts = new int[IdleSchedule.BUCKETS];
        counts[3] = -5;
        counts[4] = 2_000_000;
        counts[5] = 7;
        int[] clean = IdleSchedule.sanitizeCounts(counts);
        require(clean[3] == 0, "negative counts drop to zero");
        require(clean[4] == 1_000_000, "oversized counts are capped");
        require(clean[5] == 7, "regular counts are kept");
        require(IdleSchedule.sumCounts(clean) == 1_000_007, "counts are summed");
        require(IdleSchedule.sumCounts(null) == 0, "missing counts sum to zero");
        require(IdleSchedule.sumCounts(IdleSchedule.sanitizeCounts(null)) == 0,
                "missing counts sanitize to zeros");
        // The daily rate uses the message volume only, so promotions never inflate the threshold.
        long now = 50 * 86_400_000L;
        int[] messageBuckets = new int[IdleSchedule.BUCKETS];
        messageBuckets[9] = 60;
        require(IdleSchedule.dailyMessageRate(messageBuckets, 60, now - 86_400_000L, now) == 60,
                "daily rate uses the promotion-free message volume");
        require(IdleSchedule.dailyMessageRate(null, 0, now - 86_400_000L, now) == 0,
                "promotion-only days do not raise the message rate");
        require(IdleSchedule.adaptiveBacklogForDailyMessages(
                IdleSchedule.dailyMessageRate(null, 0, now, now)) == IdleSchedule.DEFAULT_ADAPTIVE_BACKLOG,
                "no message volume keeps the default threshold");
    }

    private static void keywordMatchingAndNormalization() {
        List<String> keywords = IdleSchedule.parseKeywords("验证码\n 取件码 \n\n\nOTP\notp\n");
        require(keywords.size() == 3, "duplicates collapse and empty lines drop, got " + keywords);
        require(IdleSchedule.matchesKeyword("银行", "您的验证码是 123456", keywords),
                "Chinese keyword matches body");
        require(IdleSchedule.matchesKeyword("OTP from Bank", "", keywords),
                "English keyword ignores case");
        require(!IdleSchedule.matchesKeyword("聊天", "今天吃什么", keywords),
                "unrelated notification does not match");
        require(!IdleSchedule.matchesKeyword("标题", "正文", List.of()),
                "empty keyword list never matches");

        StringBuilder many = new StringBuilder();
        for (int i = 0; i < 80; i++) many.append("kw").append(i).append('\n');
        require(IdleSchedule.parseKeywords(many.toString()).size() == IdleSchedule.MAX_KEYWORDS,
                "keyword list is capped at 50");
        String longWord = "x".repeat(80);
        List<String> truncated = IdleSchedule.parseKeywords(longWord);
        require(truncated.get(0).length() == IdleSchedule.MAX_KEYWORD_LENGTH,
                "single keyword length is capped");
    }

    private static void require(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
