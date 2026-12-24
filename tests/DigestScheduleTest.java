package io.github.an8andex.hyperdigest;

import java.time.ZoneId;
import java.util.List;

/** Offline regression checks for the fixed-time message digest schedule. */
final class DigestScheduleTest {
    public static void main(String[] args) {
        parsesAndNormalizesTimes();
        computesNextTrigger();
        System.out.println("DigestScheduleTest passed");
    }

    private static void parsesAndNormalizesTimes() {
        require(DigestSchedule.parseTime("21:00") == 1260, "21:00 parses");
        require(DigestSchedule.parseTime("00:05") == 5, "00:05 parses");
        require(DigestSchedule.parseTime("24:00") == -1, "24:00 invalid");
        require(DigestSchedule.parseTime("12:60") == -1, "12:60 invalid");
        require(DigestSchedule.parseTime("abc") == -1, "non-time invalid");
        require(DigestSchedule.parseTimes("21:00\n08:30\n21:00\n\nbad").equals(List.of(510, 1260)),
                "dedupes, sorts and drops invalid lines");
        require(DigestSchedule.parseTimes("01:00\n02:00\n03:00\n04:00\n05:00").size() == 4,
                "caps at four times");
        require("08:30\n21:00".equals(DigestSchedule.normalizeTimes("21:00\n8:30\n21:00")),
                "normalizes to HH:mm lines");
        require(DigestSchedule.normalizeTimes("").isEmpty(), "empty stays empty");
        require(DigestSchedule.countValidTimes("01:00\n02:00\n03:00\n04:00\n05:00") == 5,
                "counts valid times before the four-time cap");
        require(DigestSchedule.countValidTimes("bad\n21:00") == 1,
                "ignores invalid lines when counting");
        require(DigestSchedule.exceedsMaxTimes("01:00\n02:00\n03:00\n04:00\n05:00"),
                "five valid times exceed the cap");
        require(!DigestSchedule.exceedsMaxTimes("01:00\n02:00\n03:00\n04:00\nbad"),
                "four valid times plus an invalid line are accepted");
        require(!DigestSchedule.exceedsMaxTimes(""), "empty input is accepted");
        require(!DigestSchedule.exceedsMaxTimes("bad"), "all-invalid input is not a too-many-times error");
    }

    private static void computesNextTrigger() {
        ZoneId shanghai = ZoneId.of("Asia/Shanghai");
        long now = java.time.ZonedDateTime.of(2026, 12, 23, 20, 15, 0, 0, shanghai)
                .toInstant().toEpochMilli();
        long next = DigestSchedule.nextTriggerAt(List.of(21 * 60), now, shanghai);
        long expect = java.time.ZonedDateTime.of(2026, 12, 23, 21, 0, 0, 0, shanghai)
                .toInstant().toEpochMilli();
        require(next == expect, "same-day future time");

        long late = java.time.ZonedDateTime.of(2026, 12, 23, 22, 0, 0, 0, shanghai)
                .toInstant().toEpochMilli();
        long tomorrow = DigestSchedule.nextTriggerAt(List.of(21 * 60), late, shanghai);
        long expectTomorrow = java.time.ZonedDateTime.of(2026, 12, 24, 21, 0, 0, 0, shanghai)
                .toInstant().toEpochMilli();
        require(tomorrow == expectTomorrow, "wraps to next day after the slot");

        long multiple = DigestSchedule.nextTriggerAt(List.of(8 * 60, 21 * 60), now, shanghai);
        require(multiple == expect, "picks the earliest upcoming slot");

        require(DigestSchedule.nextTriggerAt(List.of(), now, shanghai) == -1L,
                "empty schedule has no trigger");
    }

    private static void require(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
