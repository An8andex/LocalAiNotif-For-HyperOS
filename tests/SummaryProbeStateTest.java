package io.github.internetbugs.localainotif;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.stream.IntStream;

/** JVM regression tests for the provider's real probe state transitions. */
public final class SummaryProbeStateTest {
    public static void main(String[] args) throws InterruptedException {
        completesOnlyAfterAClaimedGenerationReportsWriteback();
        allowsOneClaimAndOneGenerationAcrossRetries();
        expiresWithoutObservationAndRejectsLateSuccess();
        expiresAClaimedRunWithoutAcceptingLateWriteback();
        rejectsOldReportsAfterAnotherRunOrProviderRestart();
        releasesAnUnpostedRunAndPreservesExplicitFailures();
        matchesOnlyTheAppAndExactNotificationIdentity();
        System.out.println("SummaryProbeStateTest OK (7 cases)");
    }

    private static void completesOnlyAfterAClaimedGenerationReportsWriteback() {
        AtomicLong clock = new AtomicLong(100);
        SummaryProbeState state = new SummaryProbeState(clock::get);
        var run = state.start();
        require(run.phase() == SummaryProbeState.Phase.WAITING, "start alone only waits");
        require(!state.report(run.token(), SummaryProbeState.Outcome.SUCCESS), "unclaimed success is ignored");
        require(state.claim(run.token()) != null, "observed record can be claimed");
        require(!state.report(run.token(), SummaryProbeState.Outcome.SUCCESS), "claim alone cannot succeed");
        require(state.beginGeneration(run.token()), "claimed probe can generate");
        require(state.get(run.token()).phase() == SummaryProbeState.Phase.RUNNING, "generation alone cannot succeed");
        require(state.report(run.token(), SummaryProbeState.Outcome.SUCCESS), "writeback can complete");
        require(!state.report(run.token(), SummaryProbeState.Outcome.INFERENCE_FAILED), "terminal result is immutable");
        require(state.get(run.token()).outcome() == SummaryProbeState.Outcome.SUCCESS, "success remains readable");
    }

    private static void allowsOneClaimAndOneGenerationAcrossRetries() throws InterruptedException {
        SummaryProbeState state = new SummaryProbeState(() -> 0L);
        var run = state.start();
        require(state.start() == null, "duplicate start is busy");
        require(state.claim("old") == null, "old token cannot claim a current run");
        require(countWinners(() -> state.claim(run.token()) != null) == 1, "only one claim wins");
        require(countWinners(() -> state.beginGeneration(run.token())) == 1, "only one generation wins");
    }

    private static void expiresWithoutObservationAndRejectsLateSuccess() {
        AtomicLong clock = new AtomicLong(1);
        SummaryProbeState state = new SummaryProbeState(clock::get);
        var run = state.start();
        clock.set(run.deadlineElapsed());
        require(state.get(run.token()).outcome() == SummaryProbeState.Outcome.NOT_OBSERVED,
                "unobserved notification times out distinctly");
        require(state.claim(run.token()) == null, "expired run cannot claim");
        require(!state.report(run.token(), SummaryProbeState.Outcome.SUCCESS), "expired run cannot succeed");
    }

    private static void expiresAClaimedRunWithoutAcceptingLateWriteback() {
        AtomicLong clock = new AtomicLong(1);
        SummaryProbeState state = new SummaryProbeState(clock::get);
        var run = state.start();
        require(state.claim(run.token()) != null && state.beginGeneration(run.token()), "generation begins");
        clock.set(run.deadlineElapsed());
        require(!state.report(run.token(), SummaryProbeState.Outcome.SUCCESS), "report checks deadline without UI polling");
        require(state.get(run.token()).outcome() == SummaryProbeState.Outcome.DEADLINE, "observed timeout is retained");
    }

    private static void rejectsOldReportsAfterAnotherRunOrProviderRestart() {
        SummaryProbeState state = new SummaryProbeState(() -> 1L);
        var old = state.start();
        state.claim(old.token());
        state.beginGeneration(old.token());
        state.report(old.token(), SummaryProbeState.Outcome.SUCCESS);
        var current = state.start();
        require(!old.token().equals(current.token()), "new test has a different nonce");
        require(!state.report(old.token(), SummaryProbeState.Outcome.SUCCESS), "old report is harmless");
        require(state.get(current.token()).phase() == SummaryProbeState.Phase.WAITING, "current state is unchanged");
        SummaryProbeState restarted = new SummaryProbeState(() -> 1L);
        require(restarted.get(old.token()) == null && restarted.claim(old.token()) == null
                && !restarted.beginGeneration(old.token())
                && !restarted.report(old.token(), SummaryProbeState.Outcome.SUCCESS), "restart cannot restore a stale result");
    }

    private static void releasesAnUnpostedRunAndPreservesExplicitFailures() {
        SummaryProbeState state = new SummaryProbeState(() -> 1L);
        var run = state.start();
        require(state.postFailed(run.token()), "posting failure closes a waiting run");
        require(state.get(run.token()).outcome() == SummaryProbeState.Outcome.POST_FAILED, "posting failure remains readable");
        var next = state.start();
        state.claim(next.token());
        require(!state.postFailed(next.token()), "app cannot overwrite a claimed run");
        require(state.report(next.token(), SummaryProbeState.Outcome.RECORD_CHANGED), "system can report explicit failure before inference");
        require(!state.report(next.token(), SummaryProbeState.Outcome.SUCCESS), "explicit failure is terminal");
    }

    private static void matchesOnlyTheAppAndExactNotificationIdentity() {
        String token = "827085a3-756a-4e94-8463-52fc071090d9";
        require(SummaryProbeState.matchesNotification(SummaryProbeState.PACKAGE, SummaryProbeState.PACKAGE,
                SummaryProbeState.CHANNEL, SummaryProbeState.NOTIFICATION_ID, token, token), "normal test post matches");
        require(!SummaryProbeState.matchesNotification("unrelated", SummaryProbeState.PACKAGE,
                SummaryProbeState.CHANNEL, SummaryProbeState.NOTIFICATION_ID, token, token), "other packages are excluded");
        require(!SummaryProbeState.matchesNotification(SummaryProbeState.PACKAGE, "delegated",
                SummaryProbeState.CHANNEL, SummaryProbeState.NOTIFICATION_ID, token, token), "delegated posts are excluded");
        require(!SummaryProbeState.matchesNotification(SummaryProbeState.PACKAGE, SummaryProbeState.PACKAGE,
                "different_channel", SummaryProbeState.NOTIFICATION_ID, token, token), "other channels are excluded");
        require(!SummaryProbeState.matchesNotification(SummaryProbeState.PACKAGE, SummaryProbeState.PACKAGE,
                SummaryProbeState.CHANNEL, 1, token, token), "other IDs are excluded");
        require(!SummaryProbeState.matchesNotification(SummaryProbeState.PACKAGE, SummaryProbeState.PACKAGE,
                SummaryProbeState.CHANNEL, SummaryProbeState.NOTIFICATION_ID, token, null), "missing marker is excluded");
        require(!SummaryProbeState.matchesNotification(SummaryProbeState.PACKAGE, SummaryProbeState.PACKAGE,
                SummaryProbeState.CHANNEL, SummaryProbeState.NOTIFICATION_ID, "elsewhere", "elsewhere"), "malformed nonce is excluded");
    }

    private static int countWinners(java.util.function.BooleanSupplier contender) throws InterruptedException {
        CountDownLatch start = new CountDownLatch(1);
        AtomicInteger winners = new AtomicInteger();
        var threads = IntStream.range(0, 8).mapToObj(index -> new Thread(() -> {
            try {
                start.await();
                if (contender.getAsBoolean()) winners.incrementAndGet();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        })).toList();
        threads.forEach(Thread::start);
        start.countDown();
        for (Thread thread : threads) thread.join();
        return winners.get();
    }

    private static void require(boolean condition, String description) {
        if (!condition) throw new AssertionError(description);
    }
}
