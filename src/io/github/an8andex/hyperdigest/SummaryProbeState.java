package io.github.an8andex.hyperdigest;

import java.util.UUID;
import java.util.function.LongSupplier;

/** In-memory, provider-owned state. A new provider cannot resume an old probe. */
final class SummaryProbeState {
    static final String PACKAGE = "io.github.an8andex.hyperdigest";
    static final String CHANNEL = "localai_selftest";
    static final int NOTIFICATION_ID = 0x4C41494E;
    static final String EXTRA_TOKEN = "localai.test_token";
    static final String METHOD_CLAIM = "claim_summary_test";
    static final String METHOD_CANCEL = "cancel_unposted_summary_test";
    static final String TOKEN = "token";
    static final String POSTING_UID = "posting_uid";
    static final String DEADLINE = "deadline_elapsed";
    static final String PHASE = "phase";
    static final String OUTCOME = "outcome";
    /** Resolved at post time so the test notification follows the module language. */
    static String title() {
        return Messages.PROBE_NOTIFICATION_TITLE.get();
    }

    static final long TIMEOUT_MS = 90_000L;
    static final long DISPLAY_MS = 30_000L;

    enum Phase {
        WAITING("waiting"), RUNNING("started"), SUCCESS("success"), FAILED("fail"), TIMEOUT("timeout");
        final String wireValue;
        Phase(String wireValue) { this.wireValue = wireValue; }
    }

    enum Outcome {
        SUCCESS, NOT_OBSERVED, DEADLINE, POST_FAILED, RECORD_CHANGED, INFERENCE_FAILED, WRITEBACK_FAILED;

        static Outcome fromReport(String value) {
            if (value == null) return null;
            return switch (value) {
                case "SUCCESS" -> SUCCESS;
                case "RECORD_CHANGED" -> RECORD_CHANGED;
                case "INFERENCE_FAILED" -> INFERENCE_FAILED;
                case "WRITEBACK_FAILED" -> WRITEBACK_FAILED;
                default -> null;
            };
        }
    }

    record Run(String token, long deadlineElapsed, Phase phase, Outcome outcome) {
        boolean pending() { return phase == Phase.WAITING || phase == Phase.RUNNING; }
    }

    private final LongSupplier elapsedRealtime;
    private Run active;
    private boolean generationStarted;

    SummaryProbeState(LongSupplier elapsedRealtime) {
        this.elapsedRealtime = elapsedRealtime;
    }

    synchronized Run start() {
        long now = elapsedRealtime.getAsLong();
        expire(now);
        if (active != null && active.pending()) return null;
        active = new Run(UUID.randomUUID().toString(), now + TIMEOUT_MS, Phase.WAITING, null);
        generationStarted = false;
        return active;
    }

    synchronized Run get(String token) {
        expire(elapsedRealtime.getAsLong());
        return matches(token) ? active : null;
    }

    synchronized Run claim(String token) {
        Run run = get(token);
        if (run == null || run.phase() != Phase.WAITING) return null;
        return transition(Phase.RUNNING, null);
    }

    synchronized boolean beginGeneration(String token) {
        Run run = get(token);
        if (run == null || run.phase() != Phase.RUNNING || generationStarted) return false;
        generationStarted = true;
        return true;
    }

    synchronized boolean report(String token, Outcome outcome) {
        Run run = get(token);
        if (run == null || run.phase() != Phase.RUNNING || outcome == null) return false;
        switch (outcome) {
            case SUCCESS -> {
                if (!generationStarted) return false;
                transition(Phase.SUCCESS, outcome);
            }
            case RECORD_CHANGED, INFERENCE_FAILED, WRITEBACK_FAILED -> transition(Phase.FAILED, outcome);
            default -> { return false; }
        }
        return true;
    }

    synchronized boolean postFailed(String token) {
        Run run = get(token);
        if (run == null || run.phase() != Phase.WAITING) return false;
        transition(Phase.FAILED, Outcome.POST_FAILED);
        return true;
    }

    private void expire(long now) {
        if (active == null || !active.pending() || now < active.deadlineElapsed()) return;
        transition(Phase.TIMEOUT, active.phase() == Phase.WAITING ? Outcome.NOT_OBSERVED : Outcome.DEADLINE);
    }

    private Run transition(Phase phase, Outcome outcome) {
        active = new Run(active.token(), active.deadlineElapsed(), phase, outcome);
        return active;
    }

    private boolean matches(String token) {
        return active != null && active.token().equals(token);
    }

    static boolean matchesNotification(String pkg, String opPkg, String channel, int id, String tag, String token) {
        return PACKAGE.equals(pkg) && PACKAGE.equals(opPkg) && CHANNEL.equals(channel)
                && id == NOTIFICATION_ID && tag != null && tag.length() == 36 && tag.equals(token);
    }

    static String body(String token) {
        return Messages.PROBE_NOTIFICATION_BODY.format(token.substring(0, 8));
    }
}
