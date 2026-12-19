package io.github.an8andex.hyperdigest;

/** Regression cases for the rim's sweep warp, phase wrap and restart easing. */
final class CardGlowMotionTest {
    public static void main(String[] args) {
        sweepStaysMonotonicAndClosesTheLoop();
        sweepSlowsOnTheTopEdge();
        phaseWrapStaysInRange();
        restartEasingIsSmooth();
        System.out.println("CardGlowMotionTest passed");
    }

    private static void sweepStaysMonotonicAndClosesTheLoop() {
        float previous = CardGlowRim.sweepAngle(0f);
        float slowest = Float.MAX_VALUE;
        float fastest = 0f;
        int steps = 20_000;
        for (int i = 1; i <= steps; i++) {
            float phase = i / (float) steps;
            float angle = CardGlowRim.sweepAngle(phase);
            float speed = (angle - previous) * steps;
            require(speed > 0f, "sweep must never move backwards at phase " + phase);
            slowest = Math.min(slowest, speed);
            fastest = Math.max(fastest, speed);
            previous = angle;
        }
        require(Math.abs(slowest - 360f * (1f - 2f * (float) Math.PI * 0.03f)) < 0.5f,
                "slowest speed " + slowest);
        require(Math.abs(fastest - 360f * (1f + 2f * (float) Math.PI * 0.03f)) < 0.5f,
                "fastest speed " + fastest);
        float loop = CardGlowRim.sweepAngle(1f) - CardGlowRim.sweepAngle(0f);
        require(Math.abs(loop - 360f) < 1e-3f, "the sweep must close exactly one turn, got " + loop);
    }

    private static void sweepSlowsOnTheTopEdge() {
        float top = CardGlowRim.sweepAngle(0.75f);
        require(Math.abs(top - 270f) < 1e-3f, "phase 0.75 must sit on the top edge, got " + top);
        float before = CardGlowRim.sweepAngle(0.74f);
        float after = CardGlowRim.sweepAngle(0.76f);
        float nearTop = (after - before) / 0.02f;
        float bottom = (CardGlowRim.sweepAngle(0.26f) - CardGlowRim.sweepAngle(0.24f)) / 0.02f;
        require(nearTop < bottom, "the head must linger on top: " + nearTop + " vs " + bottom);
    }

    private static void phaseWrapStaysInRange() {
        for (float raw : new float[]{-2.25f, -0.1f, 0f, 0.37f, 0.999f, 1f, 1.4f, 7.8f}) {
            float wrapped = CardGlowRim.wrapPhase(raw);
            require(wrapped >= 0f && wrapped < 1f, "wrap(" + raw + ") = " + wrapped);
        }
        require(CardGlowRim.wrapPhase(0.37f) == 0.37f, "values inside the range stay untouched");
        require(Math.abs(CardGlowRim.wrapPhase(1.4f) - 0.4f) < 1e-6f, "wrap keeps the fraction");
    }

    private static void restartEasingIsSmooth() {
        require(CardGlowRim.easeIn(-5L) == 0f, "negative elapsed time stays at the static pose");
        require(CardGlowRim.easeIn(0L) == 0f, "a restart starts at the static pose");
        require(CardGlowRim.easeIn(700L) == 1f, "the blend completes at 700ms");
        require(CardGlowRim.easeIn(5_000L) == 1f, "long running rims stay fully animated");
        float previous = -1f;
        for (long elapsed = 0; elapsed <= 700; elapsed += 10) {
            float value = CardGlowRim.easeIn(elapsed);
            require(value >= previous && value <= 1f, "easing must rise monotonically");
            previous = value;
        }
        require(Math.abs(CardGlowRim.easeIn(350L) - 0.5f) < 1e-3f, "halfway blends half");
    }

    private static void require(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
