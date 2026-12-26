package io.github.an8andex.hyperdigest;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Model-inferred adaptive glow descriptors shared by the classifier, system_server and the
 * SystemUI renderers. Pure Java so the effect rules and gradient generation can be unit tested.
 */
final class NotificationEffect {
    static final String FX_ALERT = "alert";
    static final String FX_SOFT = "soft";
    static final String FX_SWEEP = "sweep";
    static final String FX_PULSE = "pulse";
    static final String FX_CALM = "calm";
    static final String FX_DIGEST = "digest";

    static final String EXTRA_FX = "localai.fx";
    static final String EXTRA_GLOW = "localai.fx_glow";
    static final String EXTRA_FX_ID = "localai.fx_id";
    static final String EXTRA_FX_AT = "localai.fx_at";
    static final String EXTRA_DIGEST = "localai.digest";
    static final String EXTRA_DIGEST_AT = "localai.digest_at";

    static final String FX_LIST = "localai_fx_list";
    static final String GLOW_LIST = "localai_glow_list";

    static final String[] FX_VALUES = {FX_ALERT, FX_SOFT, FX_SWEEP, FX_PULSE, FX_CALM};
    static final String[] PALETTES = {"crimson", "amber", "rose", "cyan", "violet", "emerald"};
    static final String DIGEST_PALETTE = "gold";
    static final int MAX_LIGHTS = 6;

    private NotificationEffect() {}

    record Spec(String fx, String palette, int lights, long seed, boolean digest) {
        float sweepOffsetPhase() {
            return (float) ((seed >>> 8) & 0xFFFF) / 65536f;
        }

        int colorShift() {
            return (int) ((seed >>> 24) % 360);
        }
    }

    static String sanitizeFx(String raw) {
        if (raw == null) return null;
        String value = raw.trim().toLowerCase(Locale.ROOT);
        for (String candidate : FX_VALUES) {
            if (candidate.equals(value)) return value;
        }
        if (FX_DIGEST.equals(value)) return FX_DIGEST;
        return null;
    }

    static String fallbackFx(boolean important, boolean promotion) {
        if (promotion) return FX_SOFT;
        if (important) return FX_ALERT;
        return FX_CALM;
    }

    static int parseLights(String raw, boolean digest) {
        if (raw == null) return 0;
        try {
            int value = Integer.parseInt(raw.trim());
            int min = digest ? 4 : 1;
            int max = digest ? 6 : 3;
            if (value >= min && value <= max) return value;
        } catch (NumberFormatException ignored) {
        }
        return 0;
    }

    static boolean validPalette(String raw) {
        if (raw == null) return false;
        String value = raw.trim().toLowerCase(Locale.ROOT);
        for (String palette : PALETTES) {
            if (palette.equals(value)) return true;
        }
        return DIGEST_PALETTE.equals(value);
    }

    static String sanitizePalette(String raw) {
        if (raw == null) return null;
        String value = raw.trim().toLowerCase(Locale.ROOT);
        return validPalette(value) ? value : null;
    }

    /** Parses "rose-2" (palette-lights). Returns null when malformed. */
    static String[] splitGlow(String raw) {
        if (raw == null) return null;
        String value = raw.trim().toLowerCase(Locale.ROOT);
        if (value.isEmpty()) return null;
        int dash = value.lastIndexOf('-');
        if (dash <= 0 || dash >= value.length() - 1) return null;
        return new String[]{value.substring(0, dash), value.substring(dash + 1)};
    }

    static String encodeGlow(String palette, int lights) {
        return palette + "-" + lights;
    }

    /** True when writing the resolved effect would change the extras already on the card. */
    static boolean effectChanged(String previousFx, String previousGlow, String nextFx, String nextGlow) {
        return !java.util.Objects.equals(previousFx, nextFx)
                || !java.util.Objects.equals(previousGlow, nextGlow);
    }

    static long seedFor(String key, long postTime, String fx, String palette, int lights) {
        long h = 0xcbf29ce484222325L;
        String input = (key == null ? "" : key) + "@" + postTime + "#" + fx + "/" + palette + "/" + lights;
        for (int i = 0; i < input.length(); i++) {
            h ^= input.charAt(i);
            h *= 0x100000001b3L;
        }
        return h == 0L ? 1L : h;
    }

    static Spec resolve(String key, long postTime, String modelFx, String modelGlow,
            boolean important, boolean promotion, boolean digest) {
        String fx = sanitizeFx(modelFx);
        if (fx == null) fx = digest ? FX_DIGEST : fallbackFx(important, promotion);
        if (FX_DIGEST.equals(fx) && !digest) fx = important ? FX_ALERT : FX_CALM;
        if (digest && !FX_DIGEST.equals(fx)) fx = FX_DIGEST;
        if (!digest) {
            // Keep the user-facing contract: promotions always use the weak flash, and an
            // important notification never degrades to an invisible effect.
            if (promotion) fx = FX_SOFT;
            else if (important && (FX_CALM.equals(fx) || FX_SOFT.equals(fx))) fx = FX_ALERT;
        }
        String palette = null;
        int lights = 0;
        String[] parts = splitGlow(modelGlow);
        if (parts != null) {
            palette = sanitizePalette(parts[0]);
            lights = parseLights(parts[1], digest);
        }
        long seed = seedFor(key, postTime, fx, palette == null ? "" : palette, lights);
        if (palette == null) {
            palette = digest ? DIGEST_PALETTE : PALETTES[(int) Math.floorMod(seed >>> 12, PALETTES.length)];
        }
        if (lights == 0) {
            if (digest) lights = 4 + (int) Math.floorMod(seed >>> 20, 3);
            else lights = 1 + (int) Math.floorMod(seed >>> 20, 3);
        }
        lights = Math.max(1, Math.min(MAX_LIGHTS, lights));
        return new Spec(fx, palette, lights, seed, digest || FX_DIGEST.equals(fx));
    }

    static boolean hasIntro(Spec spec) {
        return spec != null && !FX_CALM.equals(spec.fx()) && durationMs(spec) > 0;
    }

    static int durationMs(Spec spec) {
        if (spec == null) return 0;
        return switch (spec.fx()) {
            case FX_ALERT -> 900;
            case FX_SOFT -> 600;
            case FX_SWEEP -> 700;
            case FX_PULSE -> 800;
            case FX_DIGEST -> 1200;
            default -> 0;
        };
    }

    /**
     * Whether the one-shot intro for {@code spec} is still within its {@link #durationMs(Spec)}
     * window. Shared by the card rim and priority section renderers so both use one freshness rule.
     */
    static boolean introActive(Spec spec, long fxAt, long nowElapsed) {
        if (!hasIntro(spec) || fxAt <= 0) return false;
        long age = nowElapsed - fxAt;
        return age >= 0 && age < durationMs(spec);
    }

    static int pulseCount(Spec spec) {
        if (spec == null) return 0;
        return switch (spec.fx()) {
            case FX_ALERT -> 2;
            case FX_SOFT -> 1;
            case FX_SWEEP -> 1;
            case FX_PULSE -> 2;
            case FX_DIGEST -> 3;
            default -> 0;
        };
    }

    static float flashIntensity(Spec spec) {
        if (spec == null) return 0f;
        return switch (spec.fx()) {
            case FX_ALERT -> 0.90f;
            case FX_SOFT -> 0.26f;
            case FX_SWEEP -> 0.55f;
            case FX_PULSE -> 0.48f;
            case FX_DIGEST -> 0.95f;
            default -> 0f;
        };
    }

    /** One-shot envelope: pulses times a gentle decay, exactly zero at duration end. */
    static float flashEnvelope(Spec spec, long elapsedMs) {
        if (spec == null || !hasIntro(spec)) return 0f;
        if (elapsedMs <= 0 || elapsedMs >= durationMs(spec)) return 0f;
        float progress = elapsedMs / (float) durationMs(spec);
        int pulses = Math.max(1, pulseCount(spec));
        float local = (progress * pulses) % 1f;
        float pulse = (float) Math.sin(local * Math.PI);
        return Math.max(0f, pulse * (1f - 0.25f * progress) * flashIntensity(spec));
    }

    static int flashColor(Spec spec, boolean dark) {
        if (spec == null) return dark ? 0xFFFFFFFF : 0xFF000000;
        return switch (spec.fx()) {
            case FX_ALERT -> dark ? 0xFFFF4058 : 0xFFD81432;
            case FX_SOFT -> dark ? 0xFFDCE6F2 : 0xFF8E99A8;
            case FX_SWEEP -> dark ? 0xFFA6EDFF : 0xFF1E90D8;
            case FX_PULSE -> paletteAccent(spec.palette(), dark);
            case FX_DIGEST -> dark ? 0xFFFFC46B : 0xFFD97A12;
            default -> paletteAccent(spec.palette(), dark);
        };
    }

    static int paletteAccent(String palette, boolean dark) {
        return switch (palette == null ? "" : palette) {
            case "crimson" -> dark ? 0xFFFF5A6E : 0xFFD61F3F;
            case "amber" -> dark ? 0xFFFFC15A : 0xFFC97812;
            case "rose" -> dark ? 0xFFFF7AB8 : 0xFFC93D7A;
            case "cyan" -> dark ? 0xFF72E4FF : 0xFF148FC2;
            case "violet" -> dark ? 0xFFB08CFF : 0xFF6A4BD8;
            case "emerald" -> dark ? 0xFF5FF0C0 : 0xFF1A9E76;
            case "gold" -> dark ? 0xFFFFB347 : 0xFFC77A10;
            default -> dark ? 0xFF72DFFF : 0xFF159DD7;
        };
    }

    static int paletteSecondary(String palette, boolean dark) {
        // Blend each accent with the fused rose/cyan anchors so the adaptive palette still
        // belongs to the HyperDigest fused look.
        int accent = paletteAccent(palette, dark);
        int fused = dark ? 0xFFFF7AB8 : 0xFFE0468A;
        return mix(accent, fused, 0.42f);
    }

    static int paletteTertiary(String palette, boolean dark) {
        int accent = paletteAccent(palette, dark);
        int fused = dark ? 0xFF72DFFF : 0xFF159DD7;
        return mix(accent, fused, 0.35f);
    }

    private static int mix(int from, int to, float amount) {
        int a = (from >>> 24) & 0xFF;
        int r = Math.round(((from >> 16) & 0xFF) + (((to >> 16) & 0xFF) - ((from >> 16) & 0xFF)) * amount);
        int g = Math.round(((from >> 8) & 0xFF) + (((to >> 8) & 0xFF) - ((from >> 8) & 0xFF)) * amount);
        int b = Math.round((from & 0xFF) + ((to & 0xFF) - (from & 0xFF)) * amount);
        return (a << 24) | (clamp(r) << 16) | (clamp(g) << 8) | clamp(b);
    }

    private static int clamp(int value) {
        return Math.max(0, Math.min(255, value));
    }

    private static int withAlpha(int color, int alpha) {
        return (clamp(alpha) << 24) | (color & 0x00FFFFFF);
    }

    /**
     * Builds a seamless sweep gradient with {@code spec.lights()} white heads and palette bands
     * between them. First and last colours are identical so rotating the sweep never shows a seam.
     */
    static int[] buildColors(Spec spec, boolean dark) {
        int heads = Math.max(1, Math.min(MAX_LIGHTS, spec == null ? 1 : spec.lights()));
        int primary = paletteAccent(spec == null ? "cyan" : spec.palette(), dark);
        int secondary = paletteSecondary(spec == null ? "cyan" : spec.palette(), dark);
        int tertiary = paletteTertiary(spec == null ? "cyan" : spec.palette(), dark);
        int headColor = dark ? 0xEBFFFFFF : 0xEBF5FBFF;
        int headSoft = dark ? 0xCDE4F4FF : 0xCDDFF1FF;
        int bandAlpha = spec != null && spec.digest() ? 0xE0 : 0xC8;
        int subAlpha = spec != null && spec.digest() ? 0xD8 : 0xBC;
        boolean swap = spec != null && ((spec.seed() >>> 4) & 1L) == 1L;
        int[] colors = new int[3 * heads + 1];
        int idx = 0;
        for (int i = 0; i < heads; i++) {
            colors[idx++] = headColor;
            colors[idx++] = withAlpha(swap ? secondary : primary, bandAlpha);
            colors[idx++] = withAlpha(swap ? primary : tertiary, subAlpha);
            if (i == heads - 1) {
                // Next loop writes the closing head at 1.0.
                colors[idx++] = headSoft;
            }
        }
        colors[colors.length - 1] = headColor;
        return colors;
    }

    static float[] buildPositions(Spec spec) {
        int heads = Math.max(1, Math.min(MAX_LIGHTS, spec == null ? 1 : spec.lights()));
        float[] positions = new float[3 * heads + 1];
        int idx = 0;
        for (int i = 0; i < heads; i++) {
            float base = (float) i / heads;
            float step = 1f / heads;
            positions[idx++] = base;
            positions[idx++] = Math.min(1f, base + step * 0.30f);
            positions[idx++] = Math.min(1f, base + step * 0.62f);
            if (i == heads - 1) positions[idx++] = 1f;
        }
        positions[positions.length - 1] = 1f;
        return positions;
    }

    /** Stable small string used by renderers to detect a new effect assignment. */
    static String signature(Spec spec) {
        if (spec == null) return "";
        return spec.fx() + ":" + spec.palette() + ":" + spec.lights() + ":" + spec.seed();
    }
}
