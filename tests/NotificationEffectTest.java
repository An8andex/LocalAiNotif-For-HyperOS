package io.github.an8andex.hyperdigest;

/** Offline checks for model-driven effect vocabulary, glow gradients and fallbacks. */
final class NotificationEffectTest {
    public static void main(String[] args) {
        parsesFxAndGlow();
        fallbackUsesSemanticsAndVariesPerNotification();
        digestAlwaysHasRichGlow();
        gradientMatchesLightCountAndCloses();
        flashEnvelopeIsFiniteAndBounded();
        introActiveUsesDurationWindow();
        System.out.println("NotificationEffectTest passed");
    }

    private static void parsesFxAndGlow() {
        require("alert".equals(NotificationEffect.sanitizeFx(" ALERT ", true)), "fx is case-insensitive");
        require(NotificationEffect.sanitizeFx("unknown", true) == null, "unknown fx is rejected");
        require("crimson".equals(NotificationEffect.sanitizePalette("Crimson")), "palette validated");
        require(NotificationEffect.sanitizePalette("neon") == null, "unknown palette rejected");
        String[] parts = NotificationEffect.splitGlow("rose-2");
        require(parts != null && "rose".equals(parts[0]) && "2".equals(parts[1]), "glow splits");
        require(NotificationEffect.splitGlow("rose-9") != null, "split accepts numeric suffix");
        require(NotificationEffect.parseLights("2", false) == 2, "ordinary lights 1..3");
        require(NotificationEffect.parseLights("4", false) == 0, "ordinary lights reject 4");
        require(NotificationEffect.parseLights("4", true) == 4, "digest lights 4..6");
        require(NotificationEffect.parseLights("7", true) == 0, "digest lights reject 7");
    }

    private static void fallbackUsesSemanticsAndVariesPerNotification() {
        NotificationEffect.Spec alert = NotificationEffect.resolve("k1", 100L, null, null, true, false, false);
        require("alert".equals(alert.fx()), "important falls back to alert");
        NotificationEffect.Spec promo = NotificationEffect.resolve("k2", 100L, null, null, false, true, false);
        require("soft".equals(promo.fx()), "promotion falls back to soft");
        NotificationEffect.Spec normal = NotificationEffect.resolve("k3", 100L, null, null, false, false, false);
        require("calm".equals(normal.fx()), "normal falls back to calm");
        NotificationEffect.Spec promoPulse = NotificationEffect.resolve("k4", 100L, "pulse", "rose-2", false, true, false);
        require("soft".equals(promoPulse.fx()), "promotion is clamped to the weak flash");
        require("rose".equals(promoPulse.palette()) && promoPulse.lights() == 2,
                "promotion keeps the model palette and light count");
        NotificationEffect.Spec importantCalm = NotificationEffect.resolve("k5", 100L, "calm", "cyan-3", true, false, false);
        require("alert".equals(importantCalm.fx()), "important is not allowed to become invisible");

        NotificationEffect.Spec a = NotificationEffect.resolve("keyA", 100L, "sweep", "rose-2", false, false, false);
        NotificationEffect.Spec b = NotificationEffect.resolve("keyB", 100L, "sweep", "rose-2", false, false, false);
        require("rose".equals(a.palette()) && a.lights() == 2, "model choice is kept");
        require(a.seed() != b.seed(), "different notifications get different seeds");

        NotificationEffect.Spec f1 = NotificationEffect.resolve("x", 1L, null, null, false, false, false);
        NotificationEffect.Spec f2 = NotificationEffect.resolve("y", 2L, null, null, false, false, false);
        boolean varied = !f1.palette().equals(f2.palette()) || f1.lights() != f2.lights()
                || f1.seed() != f2.seed();
        require(varied, "deterministic fallback still differs per notification");
    }

    private static void digestAlwaysHasRichGlow() {
        NotificationEffect.Spec digest = NotificationEffect.resolve("d", 1L, "alert", "rose-1", true, false, true);
        require("digest".equals(digest.fx()), "digest always uses digest effect");
        require(digest.digest(), "digest flag is preserved");
        require(digest.lights() >= 4 && digest.lights() <= 6, "digest has 4..6 white heads");
        require(NotificationEffect.durationMs(digest) == 1200, "digest intro is 1200ms");
        require(NotificationEffect.flashIntensity(digest) > 0.9f, "digest flash is strongest");
    }

    private static void gradientMatchesLightCountAndCloses() {
        for (int lights = 1; lights <= 6; lights++) {
            NotificationEffect.Spec spec = new NotificationEffect.Spec(
                    NotificationEffect.FX_SWEEP, "cyan", lights, 123456789L, false);
            int[] colors = NotificationEffect.buildColors(spec, true);
            float[] positions = NotificationEffect.buildPositions(spec);
            require(colors.length == positions.length, "colors and positions lengths match for " + lights);
            require(colors.length == 3 * lights + 1, "3 points per light head");
            require(colors[0] == colors[colors.length - 1], "gradient closes without seam");
            for (int i = 1; i < positions.length; i++) {
                require(positions[i] > positions[i - 1], "positions strictly increase");
            }
            require(positions[0] == 0f && positions[positions.length - 1] == 1f, "positions span 0..1");
        }
        NotificationEffect.Spec one = new NotificationEffect.Spec("sweep", "cyan", 1, 1L, false);
        NotificationEffect.Spec two = new NotificationEffect.Spec("sweep", "cyan", 2, 1L, false);
        require(NotificationEffect.buildColors(one, true).length != NotificationEffect.buildColors(two, true).length,
                "different light counts produce different gradients");
    }

    private static void flashEnvelopeIsFiniteAndBounded() {
        NotificationEffect.Spec alert = new NotificationEffect.Spec(
                NotificationEffect.FX_ALERT, "crimson", 2, 7L, false);
        require(NotificationEffect.durationMs(alert) == 900, "alert duration");
        require(NotificationEffect.flashEnvelope(alert, 0) == 0f, "flash starts at zero");
        require(NotificationEffect.flashEnvelope(alert, 900) == 0f, "flash ends at zero");
        float max = 0f;
        for (long t = 0; t <= 900; t += 10) {
            float v = NotificationEffect.flashEnvelope(alert, t);
            require(v >= 0f && v <= 1f, "flash bounded");
            max = Math.max(max, v);
        }
        require(max > 0.4f, "alert flash is visible");
        NotificationEffect.Spec calm = new NotificationEffect.Spec(
                NotificationEffect.FX_CALM, "cyan", 1, 1L, false);
        require(!NotificationEffect.hasIntro(calm), "calm has no intro");
        require(NotificationEffect.flashEnvelope(calm, 100) == 0f, "calm envelope is zero");
    }

    private static void introActiveUsesDurationWindow() {
        NotificationEffect.Spec alert = new NotificationEffect.Spec(
                NotificationEffect.FX_ALERT, "crimson", 1, 1L, false);
        require(NotificationEffect.introActive(alert, 1000L, 1000L), "age 0 is active");
        require(NotificationEffect.introActive(alert, 1000L, 1000L + 899L), "age duration-1 is active");
        require(!NotificationEffect.introActive(alert, 1000L, 1000L + 900L), "age duration expires");
        require(!NotificationEffect.introActive(alert, 0L, 1000L), "fxAt 0 is inactive");
        NotificationEffect.Spec calm = new NotificationEffect.Spec(
                NotificationEffect.FX_CALM, "crimson", 1, 1L, false);
        require(!NotificationEffect.introActive(calm, 1000L, 1000L), "calm has no intro");
        NotificationEffect.Spec digest = new NotificationEffect.Spec(
                NotificationEffect.FX_DIGEST, "gold", 4, 1L, true);
        require(NotificationEffect.introActive(digest, 1000L, 1000L + 1199L),
                "digest window is 1200ms");
        require(!NotificationEffect.introActive(digest, 1000L, 1000L + 1200L),
                "digest expires at 1200ms");
    }

    private static void require(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
