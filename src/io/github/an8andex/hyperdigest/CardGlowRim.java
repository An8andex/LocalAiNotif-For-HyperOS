package io.github.an8andex.hyperdigest;

import android.app.Notification;
import android.content.res.Configuration;
import android.graphics.BlendMode;
import android.graphics.Canvas;
import android.os.Bundle;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.animation.ValueAnimator;
import android.graphics.Color;
import android.graphics.Path;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.SweepGradient;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.LayerDrawable;
import android.os.SystemClock;
import android.service.notification.StatusBarNotification;
import android.util.Log;
import android.view.View;

import java.lang.ref.WeakReference;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.Objects;
import java.util.WeakHashMap;

/** Draws in the native notification background's canvas, with the same clip and view transform. */
final class CardGlowRim {
    private static final String TAG = "LocalAi.CardGlowRim";
    private static final String ROW_PACKAGE = "com.android.systemui.statusbar.notification.row.";
    // A ring whose colours all share a similar luminance looks motionless when rotated: the eye
    // only tracks a moving bright feature. The fused palette now carries two heads: a warm
    // near-white at 0/1 and a cool moon-white at 0.5, with alternating peach/rose and
    // cyan/indigo bands between them. The colour stops are slightly brighter (78%) than before
    // while both heads stay brighter still, so the twin lights read as travelling around the rim.
    private static final int[] DARK_COLORS = {
            0xEBFFFFFF, 0xC8FF8FB8, 0xC8FFB38F, 0xC89A8CFF, 0xC872DFFF,
            0xE8EAF8FF, 0xC85C9CFF, 0xC8FF83AD, 0xC8FF9E57, 0xC8FFD2B0, 0xEBFFFFFF
    };
    private static final int[] LIGHT_COLORS = {
            0xEBF2FBFF, 0xC8D94F8A, 0xC8F2A35C, 0xC86A5BE0, 0xC8159DD7,
            0xE4E4F2FF, 0xC82B75F0, 0xC8E85C7B, 0xC8F3A46C, 0xC8FFD2B0, 0xEBFFFFFF
    };
    /** Warm head at 0/1, cool head at 0.5, so the gradient closes without a seam. */
    private static final float[] COLOR_POSITIONS = {
            0f, 0.05f, 0.16f, 0.28f, 0.40f, 0.50f, 0.60f, 0.70f, 0.80f, 0.90f, 1f
    };

    // Three stacked strokes read as light; a single hairline reads as a drawn border.
    // Each layer breathes between its own min and max width, so the bloom visibly swells outward.
    private static final float OUTER_MIN_DP = 4.5f;
    private static final float OUTER_DP = 9.0f;
    private static final float MID_MIN_DP = 3.0f;
    private static final float MID_DP = 5.5f;
    private static final float CORE_MIN_DP = 1.2f;
    private static final float CORE_DP = 1.9f;
    private static final float PEAK_DP = 11f;
    private static final int DARK_OUTER_ALPHA = 48;
    private static final int DARK_MID_ALPHA = 112;
    private static final int DARK_CORE_ALPHA = 255;
    private static final int LIGHT_OUTER_ALPHA = 36;
    private static final int LIGHT_MID_ALPHA = 88;
    private static final int LIGHT_CORE_ALPHA = 242;
    private static final int PEAK_ALPHA = 32;
    /** Dark ring drawn under the bright edge on light surfaces, so it separates from a busy wallpaper. */
    private static final int SEPARATION_ALPHA = 30;
    /** Below these the outline would vanish entirely, so the dip stops here. */
    private static final float OUTER_FLOOR = 0.10f;
    private static final float MID_FLOOR = 0.18f;
    private static final float CORE_FLOOR = 0.30f;
    // All accesses are on the SystemUI view thread. Values keep only weak references to views.
    private static final WeakHashMap<View, CardGlowRim> ACTIVE = new WeakHashMap<>();
    private static final WeakHashMap<View, WeakReference<View>> ROW_OF_BG = new WeakHashMap<>();
    private static volatile Access access;

    private record EffectInfo(NotificationEffect.Spec spec, long fxId, long fxAt) {}

    private static View rowOfBackground(View bg) {
        if (bg == null) return null;
        WeakReference<View> cached = ROW_OF_BG.get(bg);
        if (cached != null && cached.get() != null) return cached.get();
        View current = bg;
        for (int depth = 0; depth < 8 && current != null; depth++) {
            String name = current.getClass().getName();
            if (name.endsWith("ExpandableNotificationRow")) {
                ROW_OF_BG.put(bg, new WeakReference<>(current));
                return current;
            }
            if (!(current.getParent() instanceof View parent)) break;
            current = parent;
        }
        return null;
    }

    private static CardGlowRim maybeCreateEffectRim(View bg) {
        Access current = access;
        if (current == null || bg == null) return null;
        try {
            View row = rowOfBackground(bg);
            if (row == null) return null;
            StatusBarNotification sbn = current.sbnOf(row);
            if (sbn == null) return null;
            Bundle extras = sbn.getNotification().extras;
            if (extras == null) return null;
            boolean digest = extras.getBoolean(NotificationEffect.EXTRA_DIGEST, false);
            boolean adaptive = GlowStyle.isAiGlowEnabled();
            String fx = extras.getString(NotificationEffect.EXTRA_FX);
            if (!digest && (!adaptive || fx == null)) return null;
            String glow = extras.getString(NotificationEffect.EXTRA_GLOW, "");
            if (digest && !adaptive) {
                fx = NotificationEffect.FX_DIGEST;
                glow = "";
            }
            if (!bg.isShown() || bg.getWidth() <= 0) return null;
            // Ordinary notifications no longer keep a persistent fused rim. Only the one-shot
            // model-inferred intro is drawn; calm or expired effects never create a rim.
            // Digest notifications are exempt: they keep their fused rim like summaries/recaps.
            NotificationEffect.Spec spec = NotificationEffect.resolve(sbn.getKey(), sbn.getPostTime(),
                    fx, glow, PriorityNotification.isMarked(sbn), PromotionNotification.isMarked(sbn), digest);
            if (!digest && !effectIntroActive(spec, extras)) return null;
            if (PrioritySectionFrame.isSuppressedBackground(bg)
                    || PrioritySectionFrame.isForcedVisibleHostBackground(bg)
                    || PrioritySectionFrame.isNonHostDockedRow(row)) return null;
            CardGlowRim rim = new CardGlowRim(row, bg);
            ACTIVE.put(bg, rim);
            DiagnosticLog.d(TAG, "effect rim created fx=" + fx + " digest=" + digest);
            return rim;
        } catch (Throwable ignored) {
            return null;
        }
    }

    static void install(ModuleMain module, ClassLoader loader) {
        if (access != null) return; // idempotent: a second call would draw every rim twice
        try {
            Class<?> row = loader.loadClass(ROW_PACKAGE + "ExpandableNotificationRow");
            Class<?> background = loader.loadClass(ROW_PACKAGE + "NotificationBackgroundView");
            Access candidate = new Access(row, background);
            Method draw = background.getDeclaredMethod("onDraw", Canvas.class);
            draw.setAccessible(true);
            module.hook(draw).intercept(chain -> {
                Object result = chain.proceed();
                // Nothing may escape into the host's draw pass: an exception here restarts
                // SystemUI. readFace already degrades internally; this is the outer net.
                Object bgObj = chain.getThisObject();
                CardGlowRim rim = ACTIVE.get(bgObj);
                if (rim == null && bgObj instanceof View bgView && chain.getArg(0) instanceof Canvas) {
                    rim = maybeCreateEffectRim(bgView);
                }
                if (rim != null && chain.getArg(0) instanceof Canvas canvas) {
                    try {
                        rim.draw(canvas);
                    } catch (Throwable failure) {
                        rim.abandon(failure);
                    }
                }
                return result;
            });
            access = candidate;
            DiagnosticLog.xposed(module, Log.INFO, TAG, "Installed notification card edge glow");
        } catch (ReflectiveOperationException | RuntimeException failure) {
            DiagnosticLog.xposed(module, Log.WARN, TAG, "Notification card geometry unavailable", failure);
        }
    }

    /** One owner for the group summary and one for recap, so either can leave independently. */
    static final class Binding {
        private final boolean group;
        private CardGlowRim rim;
        private boolean dark;

        Binding(boolean group) {
            this.group = group;
        }

        void update(View row, boolean visible, boolean darkSurface) {
            View card = visible && access != null && row != null && row.isAttachedToWindow()
                    ? access.backgroundOf(row) : null;
            if (card == null) {
                clear();
                return;
            }
            if (rim == null || rim.card.get() != card || rim.row.get() != row) {
                clear();
                CardGlowRim target = ACTIVE.get(card);
                if (target == null || target.row.get() != row) {
                    // The card view was recycled onto a different row. Any orphan left in ACTIVE
                    // keeps two infinite animators alive, so stop it before it is replaced.
                    if (target != null && target.group == null && target.recap == null) {
                        target.stopAnimators();
                    }
                    target = new CardGlowRim(row, card);
                    ACTIVE.put(card, target);
                }
                rim = target;
                if (group) rim.group = this;
                else rim.recap = this;
            }
            dark = darkSurface;
            rim.refresh();
            rim.setAnimating(visible && ValueAnimator.areAnimatorsEnabled());
        }

        void clear() {
            CardGlowRim previous = rim;
            if (previous == null) return;
            rim = null;
            if (group && previous.group == this) previous.group = null;
            if (!group && previous.recap == this) previous.recap = null;
            if (previous.group != null || previous.recap != null) {
                previous.refresh();
                return;
            }
            previous.setAnimating(false);
            View card = previous.card.get();
            if (card == null) return;
            if (ACTIVE.get(card) == previous) ACTIVE.remove(card);
            // Repaint even when this rim was already displaced from ACTIVE: otherwise the last
            // glowing frame stays on screen until something else happens to redraw the card.
            card.invalidate();
        }
    }

    private record Face(CardGlowGeometry.Bounds bounds, float topRadius, float bottomRadius,
            float density, boolean dark) {}

    private final WeakReference<View> row;
    private final WeakReference<View> card;
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path outer = new Path();
    private final Path mid = new Path();
    private final Path peak = new Path();
    private final Path edge = new Path();
    private final float[] radii = new float[8];
    private final Rect clip = new Rect();
    private final RectF mappedClip = new RectF();
    private final Matrix rowToGlobal = new Matrix();
    private final Matrix cardToGlobal = new Matrix();
    private final Matrix globalToCard = new Matrix();
    private final Matrix rowToCard = new Matrix();
    private final Matrix sweepMatrix = new Matrix();
    private float sweepPhase;
    private float breathPhase;
    /** Phase each rhythm had when its animator last started, so a restart resumes from there. */
    private float sweepOffset;
    private float breathOffset;
    private long animStartUptime;
    private float sweepCenterX;
    private float sweepCenterY;
    private ValueAnimator sweepAnimator;
    private ValueAnimator breathAnimator;
    private boolean animating;
    private boolean reportedFailure;
    private Binding group;
    private Binding recap;
    private Face preparedFace;
    private Face paintedFace;
    private NotificationEffect.Spec currentSpec;
    private String lastShaderSignature = "";
    private long lastFxId = Long.MIN_VALUE;
    private long fxStartUptime = Long.MIN_VALUE;
    private ValueAnimator introAnimator;
    private final Paint flashPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private static final long SWEEP_PERIOD_MS = 4_600L;
    private static final long BREATH_PERIOD_MS = 3_000L;
    /** Exponent < 1 dwells on the bright phase, so it reads as breathing rather than a sine wobble. */
    private static final float BREATH_SHAPE = 0.7f;
    /** Static value used when the system asks for reduced motion. */
    private static final float BREATH_STATIC = 0.78f;
    /**
     * Angular-speed modulation of the travelling head. The head runs at 1 ± 2π·warp of its mean
     * speed: slowest on the top edge, where the summary text sits, and fastest along the bottom.
     */
    private static final float SWEEP_WARP = 0.03f;
    /** Time the rim takes to blend from its static pose into the live breath after a restart. */
    private static final long BREATH_EASE_IN_MS = 700L;

    private CardGlowRim(View row, View card) {
        this.row = new WeakReference<>(row);
        this.card = new WeakReference<>(card);
        paint.setStyle(Paint.Style.STROKE);
        flashPaint.setStyle(Paint.Style.STROKE);
        flashPaint.setStrokeJoin(Paint.Join.ROUND);
    }

    // Frame recording may reuse the child RenderNode when the row's clip animates. Only request
    // a new drawing when visibility or the effective geometry for that node actually changes.
    private void refresh() {
        View bg = card.get();
        View owner = row.get();
        if (bg == null || owner == null || ACTIVE.get(bg) != this) return;
        Face next = readFace(owner, bg, false);
        if (!Objects.equals(preparedFace, next)) {
            preparedFace = next;
            bg.invalidate();
        }
    }

    private void draw(Canvas canvas) {
        View owner = row.get();
        View bg = card.get();
        if (owner == null || bg == null) return;
        EffectInfo effect = readEffect(owner);
        // Digest notifications keep their persistent fused rim (like summaries/recaps), so they
        // are not "effectOnly" even when no Binding claimed the card.
        boolean effectOnly = group == null && recap == null
                && (effect == null || !effect.spec().digest());
        if (effectOnly && effect == null) {
            // The adaptive switch was turned off or the row was recycled without an effect.
            removeEffectRim(bg, "no effect or AI glow off");
            return;
        }
        updateEffectTrigger(effect);
        if (effectOnly && fxStartUptime == Long.MIN_VALUE) {
            removeEffectRim(bg, "intro finished or reduced motion");
            return;
        }
        Face face = readFace(owner, bg, true);
        if (face == null) {
            if (!effectOnly) setAnimating(false);
            return;
        }
        // Summary/recap/digest rims keep their continuous sweep. Ordinary notification rims only
        // run a finite one-shot intro and then disappear to avoid idle animators.
        if (!effectOnly && !animating && ValueAnimator.areAnimatorsEnabled()) setAnimating(true);

        float density = face.density;
        float outerMax = OUTER_DP * (effectOnly ? 1f : 1f) * density;
        float midMax = MID_DP * density;
        float coreMax = CORE_DP * density;
        float peakMax = PEAK_DP * density;
        String signature = currentSpec == null ? "" : NotificationEffect.signature(currentSpec);
        if (!face.equals(paintedFace) || !signature.equals(lastShaderSignature)) {
            paintedFace = face;
            lastShaderSignature = signature;
            setPath(outer, CardGlowGeometry.inside(face.bounds, face.topRadius, face.bottomRadius, outerMax));
            setPath(mid, CardGlowGeometry.inside(face.bounds, face.topRadius, face.bottomRadius, midMax));
            setPath(edge, CardGlowGeometry.inside(face.bounds, face.topRadius, face.bottomRadius, coreMax));
            setPath(peak, CardGlowGeometry.inside(face.bounds, face.topRadius, face.bottomRadius, peakMax));
            var bounds = face.bounds;
            sweepCenterX = (bounds.left() + bounds.right()) / 2f;
            sweepCenterY = (bounds.top() + bounds.bottom()) / 2f;
            int[] colors = currentSpec != null
                    ? NotificationEffect.buildColors(currentSpec, face.dark)
                    : (face.dark ? DARK_COLORS : LIGHT_COLORS);
            float[] positions = currentSpec != null
                    ? NotificationEffect.buildPositions(currentSpec)
                    : COLOR_POSITIONS;
            paint.setShader(new SweepGradient(sweepCenterX, sweepCenterY, colors, positions));
        }
        if (edge.isEmpty()) return;
        if (effectOnly) {
            // No persistent fused rim for ordinary notifications: flash once and disappear.
            drawIntroOverlay(canvas, face, density);
            return;
        }
        if (paint.getShader() != null) {
            sweepMatrix.reset();
            // The head keeps its last angle while the rim is idle, so a card that comes back into
            // view resumes its sweep instead of snapping the light to one side.
            float basePhase = sweepPhase;
            if (currentSpec != null) {
                basePhase = wrapPhase(sweepPhase + currentSpec.sweepOffsetPhase());
            }
            sweepMatrix.setRotate(sweepAngle(basePhase), sweepCenterX, sweepCenterY);
            paint.getShader().setLocalMatrix(sweepMatrix);
        }

        // Breathing moves brightness and thickness together. Alpha alone reads as a dimmer switch;
        // a swelling radius is what actually looks like the card inhaling. A restarted rim blends
        // in from its static pose, so becoming visible never pops the glow to full brightness.
        float breath = BREATH_STATIC;
        if (animating && !effectOnly) {
            breath = lerp(BREATH_STATIC, breathValue(),
                    easeIn(SystemClock.uptimeMillis() - animStartUptime));
        }
        float outerW = lerp(OUTER_MIN_DP * density, outerMax, breath);
        float midW = lerp(MID_MIN_DP * density, midMax, breath);
        float coreW = lerp(CORE_MIN_DP * density, coreMax, breath);

        // SCREEN adds the glow to whatever is behind it, which is how light behaves and the only
        // reliable way to stay visible over a busy wallpaper. Light surfaces keep normal blending
        // and get a dark separation ring instead, or the bright edge would wash out.
        paint.setStyle(Paint.Style.STROKE);
        paint.setBlendMode(face.dark ? BlendMode.SCREEN : BlendMode.SRC_OVER);
        if (!face.dark) {
            // The paint still carries the sweep shader here, and a shader overrides the paint
            // colour. Without detaching it this "dark separation ring" was really the coloured
            // sweep drawn again at 10% alpha, which is exactly what it was meant to prevent.
            Shader sweep = paint.getShader();
            paint.setShader(null);
            paint.setColor(Color.BLACK);
            paint.setStrokeWidth(coreMax + 2f * density);
            paint.setAlpha(SEPARATION_ALPHA);
            canvas.drawPath(edge, paint);
            paint.setShader(sweep);
        }

        float peakStrength = peakFactor(breath);
        if (peakStrength > 0.01f) {
            paint.setStrokeWidth(peakMax);
            paint.setAlpha(Math.round(PEAK_ALPHA * peakStrength));
            canvas.drawPath(peak, paint);
        }

        paint.setStrokeWidth(outerW);
        paint.setAlpha(Math.round((face.dark ? DARK_OUTER_ALPHA : LIGHT_OUTER_ALPHA)
                * lerp(OUTER_FLOOR, 1f, breath)));
        canvas.drawPath(outer, paint);

        paint.setStrokeWidth(midW);
        paint.setAlpha(Math.round((face.dark ? DARK_MID_ALPHA : LIGHT_MID_ALPHA)
                * lerp(MID_FLOOR, 1f, breath)));
        canvas.drawPath(mid, paint);

        paint.setBlendMode(BlendMode.SRC_OVER);
        paint.setStrokeWidth(coreW);
        paint.setAlpha(Math.round((face.dark ? DARK_CORE_ALPHA : LIGHT_CORE_ALPHA)
                * lerp(CORE_FLOOR, 1f, breath)));
        canvas.drawPath(edge, paint);

        drawIntroOverlay(canvas, face, density);
    }

    private void drawIntroOverlay(Canvas canvas, Face face, float density) {
        if (currentSpec == null || fxStartUptime == Long.MIN_VALUE) return;
        long elapsed = SystemClock.uptimeMillis() - fxStartUptime;
        if (elapsed < 0 || elapsed >= NotificationEffect.durationMs(currentSpec)) {
            fxStartUptime = Long.MIN_VALUE;
            return;
        }
        float envelope = NotificationEffect.flashEnvelope(currentSpec, elapsed);
        if (envelope <= 0.005f) return;
        int color = NotificationEffect.flashColor(currentSpec, face.dark);
        flashPaint.setColor(color);
        flashPaint.setBlendMode(face.dark ? BlendMode.SCREEN : BlendMode.SRC_OVER);
        float strength = Math.min(1f, envelope);
        float boost = currentSpec.digest() ? 1.45f : 1.15f;
        flashPaint.setStrokeWidth(lerp(OUTER_MIN_DP, OUTER_DP * boost, strength) * density);
        flashPaint.setAlpha(clampAlpha(strength * (face.dark ? 205 : 160)));
        canvas.drawPath(outer, flashPaint);
        flashPaint.setStrokeWidth(lerp(MID_MIN_DP, MID_DP * boost, strength) * density);
        flashPaint.setAlpha(clampAlpha(strength * (face.dark ? 240 : 205)));
        canvas.drawPath(mid, flashPaint);
        flashPaint.setStrokeWidth(lerp(CORE_MIN_DP, CORE_DP * boost, strength) * density);
        flashPaint.setAlpha(clampAlpha(strength * 255));
        canvas.drawPath(edge, flashPaint);
        if (currentSpec.digest()) {
            flashPaint.setStrokeWidth(lerp(CORE_MIN_DP, CORE_DP * 2.4f, strength) * density);
            flashPaint.setAlpha(clampAlpha(strength * 150));
            canvas.drawPath(peak, flashPaint);
        }
    }

    private static int clampAlpha(float value) {
        return Math.max(0, Math.min(255, Math.round(value)));
    }

    private static float lerp(float from, float to, float t) {
        return from + (to - from) * t;
    }

    /** Shaped so the bright phase lingers and the dim phase drops away quickly. */
    private float breathValue() {
        float raw = 0.5f + 0.5f * (float) Math.cos(breathPhase * Math.PI * 2f);
        return (float) Math.pow(raw, BREATH_SHAPE);
    }

    /**
     * Maps the linear sweep phase to degrees. The sine term lets the head linger on the top edge
     * and hurry along the bottom while staying monotonic, and it still closes the loop at exactly
     * 360° so the wrap has no seam.
     */
    static float sweepAngle(float phase) {
        return 360f * (phase + SWEEP_WARP * (float) Math.sin((phase - 0.25f) * Math.PI * 2f));
    }

    static float wrapPhase(float phase) {
        float wrapped = phase - (float) Math.floor(phase);
        return wrapped >= 1f ? 0f : wrapped;
    }

    static float easeIn(long elapsedMs) {
        if (elapsedMs >= BREATH_EASE_IN_MS) return 1f;
        if (elapsedMs <= 0L) return 0f;
        float u = elapsedMs / (float) BREATH_EASE_IN_MS;
        return u * u * (3f - 2f * u);
    }

    /** Only lights up near the peak, so the extra bloom reads as a pulse, not a constant haze. */
    private static float peakFactor(float breath) {
        float t = (breath - 0.85f) / 0.15f;
        return Math.max(0f, Math.min(1f, t));
    }

    /**
     * Two independent animators, each with its own whole-cycle period. A single shared animator
     * deriving both phases from a common period only works when both turn counts are integers —
     * 13800/4600 is 3 but 13800/3000 is 4.6, so the breath phase jumped at every wrap. Two
     * animators cost one extra invalidate call per frame, which View coalesces into one draw.
     */
    private EffectInfo readEffect(View owner) {
        Access current = access;
        if (current == null) return null;
        try {
            StatusBarNotification sbn = current.sbnOf(owner);
            if (sbn == null) return null;
            Bundle extras = sbn.getNotification().extras;
            if (extras == null) return null;
            boolean digest = extras.getBoolean(NotificationEffect.EXTRA_DIGEST, false);
            boolean adaptive = GlowStyle.isAiGlowEnabled();
            String fx = extras.getString(NotificationEffect.EXTRA_FX);
            if (!digest && (!adaptive || fx == null)) return null;
            String glow = extras.getString(NotificationEffect.EXTRA_GLOW, "");
            if (digest && !adaptive) {
                fx = NotificationEffect.FX_DIGEST;
                glow = "";
            }
            boolean important = PriorityNotification.isMarked(sbn);
            boolean promotion = PromotionNotification.isMarked(sbn);
            NotificationEffect.Spec spec = NotificationEffect.resolve(sbn.getKey(), sbn.getPostTime(),
                    fx, glow, important, promotion, digest);
            long fxId = extras.getLong(NotificationEffect.EXTRA_FX_ID, 0L);
            long fxAt = extras.getLong(NotificationEffect.EXTRA_FX_AT, 0L);
            return new EffectInfo(spec, fxId, fxAt);
        } catch (Throwable ignored) {
            return null;
        }
    }

    private void updateEffectTrigger(EffectInfo effect) {
        if (effect == null) {
            currentSpec = null;
            return;
        }
        currentSpec = effect.spec();
        if (effect.fxId() == lastFxId) return;
        lastFxId = effect.fxId();
        long age = effect.fxAt() > 0 ? SystemClock.elapsedRealtime() - effect.fxAt() : Long.MAX_VALUE;
        boolean fresh = effectIntroActive(effect.spec(), effect.fxAt());
        boolean animate = fresh && ValueAnimator.areAnimatorsEnabled();
        DiagnosticLog.d(TAG, "effect fx=" + effect.spec().fx() + " palette=" + effect.spec().palette()
                + " lights=" + effect.spec().lights() + " animate=" + animate
                + " fresh=" + fresh + " ageMs=" + age);
        if (!animate) {
            fxStartUptime = Long.MIN_VALUE;
            return;
        }
        long elapsed = Math.max(0L, Math.min(age, NotificationEffect.durationMs(effect.spec())));
        fxStartUptime = SystemClock.uptimeMillis() - elapsed;
        cancelIntroAnimator();
        introAnimator = ValueAnimator.ofFloat(0f, 1f);
        introAnimator.setDuration(NotificationEffect.durationMs(effect.spec()));
        introAnimator.setInterpolator(new android.view.animation.LinearInterpolator());
        introAnimator.addUpdateListener(animation -> {
            View view = card.get();
            if (view != null) view.invalidate();
        });
        introAnimator.addListener(new android.animation.AnimatorListenerAdapter() {
            @Override public void onAnimationEnd(android.animation.Animator animation) {
                fxStartUptime = Long.MIN_VALUE;
                View view = card.get();
                if (view != null) view.invalidate();
            }
        });
        introAnimator.start();
    }

    private static boolean effectIntroActive(NotificationEffect.Spec spec, Bundle extras) {
        if (!NotificationEffect.hasIntro(spec)) return false;
        long fxAt = extras.getLong(NotificationEffect.EXTRA_FX_AT, 0L);
        return fxAt > 0 && effectIntroActive(spec, fxAt);
    }

    private static boolean effectIntroActive(NotificationEffect.Spec spec, long fxAt) {
        return NotificationEffect.introActive(spec, fxAt, SystemClock.elapsedRealtime());
    }

    private void removeEffectRim(View bg, String reason) {
        DiagnosticLog.d(TAG, "effect rim removed (" + reason + ")");
        ACTIVE.remove(bg);
        stopAnimators();
        bg.invalidate();
    }

    private void cancelIntroAnimator() {
        if (introAnimator != null) {
            introAnimator.cancel();
            introAnimator = null;
        }
    }

    private void setAnimating(boolean on) {
        if (on == animating) return;
        animating = on;
        if (on) {
            // Resume both rhythms where they stopped: restarting at the seam would jump the head
            // and the breath to their extremes in the first frame.
            sweepOffset = sweepPhase;
            breathOffset = breathPhase;
            animStartUptime = SystemClock.uptimeMillis();
            if (sweepAnimator == null) {
                sweepAnimator = rhythmAnimator(SWEEP_PERIOD_MS, value -> {
                    if (!stillOwned()) return;
                    sweepPhase = wrapPhase(sweepOffset + value);
                    invalidateCard();
                });
            }
            if (breathAnimator == null) {
                breathAnimator = rhythmAnimator(BREATH_PERIOD_MS, value -> {
                    if (!stillOwned()) return;
                    breathPhase = wrapPhase(breathOffset + value);
                    invalidateCard();
                });
            }
            if (!sweepAnimator.isStarted()) sweepAnimator.start();
            if (!breathAnimator.isStarted()) breathAnimator.start();
        } else {
            stopAnimators();
        }
    }

    /**
     * Cheap liveness probe run on every animation frame. A detached or replaced card must not keep
     * two infinite animators awake: the global AnimationHandler would hold this rim forever and
     * wake the Choreographer every frame for a view nobody draws.
     */
    private boolean stillOwned() {
        View view = card.get();
        if (view == null || !view.isAttachedToWindow() || ACTIVE.get(view) != this) {
            // Cancel outside the animation callback to avoid re-entering the animator that is
            // currently delivering this very frame.
            if (view != null) view.post(this::stopAnimators);
            else stopAnimators();
            return false;
        }
        return true;
    }

    private void stopAnimators() {
        if (sweepAnimator != null) sweepAnimator.cancel();
        if (breathAnimator != null) breathAnimator.cancel();
        cancelIntroAnimator();
        animating = false;
        // Keep both phases: the next start resumes from here instead of from the seam.
        invalidateCard();
    }

    /** Last-resort handler for a drawing failure: stop touching this card and log once. */
    void abandon(Throwable failure) {
        if (!reportedFailure) {
            reportedFailure = true;
            DiagnosticLog.w(TAG, "Card glow disabled for one card after a draw failure", failure);
        }
        stopAnimators();
        View view = card.get();
        if (view != null) ACTIVE.remove(view);
    }

    private ValueAnimator rhythmAnimator(long period, java.util.function.Consumer<Float> onFrame) {
        ValueAnimator animator = ValueAnimator.ofFloat(0f, 1f);
        animator.setDuration(period);
        animator.setRepeatCount(ValueAnimator.INFINITE);
        animator.setInterpolator(new android.view.animation.LinearInterpolator());
        animator.addUpdateListener(animation -> onFrame.accept((float) animation.getAnimatedValue()));
        return animator;
    }

    private void invalidateCard() {
        View view = card.get();
        if (view != null) view.invalidate();
    }

    private void setPath(Path path, CardGlowGeometry.Stroke stroke) {
        path.rewind();
        if (stroke == null) return;
        var bounds = stroke.bounds();
        for (int i = 0; i < radii.length; i++) radii[i] = i < 4 ? stroke.topRadius() : stroke.bottomRadius();
        path.addRoundRect(bounds.left(), bounds.top(), bounds.right(), bounds.bottom(), radii, Path.Direction.CW);
    }

    private Face readFace(View owner, View bg, boolean afterNativeDraw) {
        Binding source = group != null ? group : recap;
        if (!bg.isShown() || bg.getWidth() <= 0 || access.backgroundOf(owner) != bg
                || PrioritySectionFrame.isSuppressedBackground(bg)
                || PrioritySectionFrame.isForcedVisibleHostBackground(bg)
                || PrioritySectionFrame.isNonHostDockedRow(owner)) return null;
        try {
            if (flag(access.expandingApp, bg) || flag(access.appearing, owner) || access.isRearStacked(owner)) return null;
            if (!(access.drawable.get(bg) instanceof Drawable drawable)) return null;
            int height = number(access.actualHeight.invoke(bg), 0);
            int width = number(access.actualWidth.invoke(bg), 0);
            Object injector = value(access.backgroundInjector, bg);
            int top = Math.max(number(access.clipTop, bg), number(access.topOverlap, bg));
            int bottom = Math.max(number(access.clipBottom, bg), number(access.bottomOverlap, bg));
            bottom = Math.max(bottom, number(access.backgroundExtClip, injector));
            CardGlowGeometry.Bounds bounds = CardGlowGeometry.nativeBounds(
                    bg.getWidth(), width, height, bg.getLayoutDirection() == View.LAYOUT_DIRECTION_RTL,
                    top, bottom);
            // SUMMARY outline mode can use a shorter native glass face than the Java view.
            if (value(access.outlineMode, injector) instanceof Enum<?> mode
                    && "SUMMARY".equals(mode.name()) && !flag(access.outlineAnimating, injector)) {
                int summaryHeight = number(access.summaryHeight, injector);
                if (summaryHeight > 0) bounds = capBottom(bounds, summaryHeight);
            }
            if (afterNativeDraw) bounds = bounds.intersect(asBounds(drawable.getBounds()));
            if (bg.getClipBounds(clip)) bounds = bounds.intersect(asBounds(clip));
            bounds = clipToRow(owner, bg, bounds);
            if (bounds == null || !bounds.hasArea()) return null;

            float density = bg.getResources().getDisplayMetrics().density;
            float defaultRadius = numberFloat(access.bgRadius, owner, 22f * density);
            float[] corners = value(access.backgroundRadii, bg) instanceof float[] c ? c : null;
            float topRadius = corners != null && corners.length >= 8 ? corners[0] : defaultRadius;
            float bottomRadius = corners != null && corners.length >= 8 ? corners[4] : defaultRadius;
            if (flag(access.materialEnabled, injector)) {
                topRadius = defaultRadius;
                bottomRadius = defaultRadius;
            } else if (flag(access.fixedCorners, bg) || corners == null) {
                Drawable layer = drawable;
                if (drawable instanceof LayerDrawable layers && layers.getNumberOfLayers() > 0) {
                    layer = layers.getDrawable(0);
                }
                if (layer instanceof GradientDrawable gradient) {
                    float[] nativeCorners = gradient.getCornerRadii();
                    topRadius = nativeCorners == null ? gradient.getCornerRadius() : nativeCorners[0];
                    bottomRadius = nativeCorners == null ? topRadius : nativeCorners[4];
                }
            }
            boolean dark = source != null ? source.dark
                    : (bg.getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK)
                    == Configuration.UI_MODE_NIGHT_YES;
            return new Face(bounds, topRadius, bottomRadius, density, dark);
        } catch (ReflectiveOperationException | RuntimeException ignored) {
            // A vendor layout with unavailable geometry keeps its native card.
            return null;
        }
    }

    private CardGlowGeometry.Bounds clipToRow(View owner, View bg, CardGlowGeometry.Bounds bounds)
            throws ReflectiveOperationException {
        boolean clipped = owner.getClipBounds(clip);
        int extClip = number(access.rowExtClip, owner);
        if (!clipped && extClip <= 0) return bounds;
        if (clipped) mappedClip.set(clip);
        else mappedClip.set(0, 0, owner.getWidth(), owner.getHeight());
        if (extClip > 0) {
            int nativeHeight = number(access.rowActualHeight.invoke(owner), owner.getHeight());
            int rowBottomClip = Math.max(extClip, number(access.rowClipBottom, owner));
            int nativeBottom = Math.max(number(access.minClipHeight, owner), nativeHeight - rowBottomClip);
            mappedClip.bottom = Math.min(mappedClip.bottom, nativeBottom);
        }
        if (mappedClip.isEmpty()) return null;
        // The projected rectangle accounts for the background's independent HyperOS transform.
        rowToGlobal.reset();
        cardToGlobal.reset();
        owner.transformMatrixToGlobal(rowToGlobal);
        bg.transformMatrixToGlobal(cardToGlobal);
        if (!cardToGlobal.invert(globalToCard)) return null;
        rowToCard.setConcat(globalToCard, rowToGlobal);
        if (!rowToCard.mapRect(mappedClip)) return null;
        return bounds.intersect(new CardGlowGeometry.Bounds(mappedClip.left, mappedClip.top,
                mappedClip.right, mappedClip.bottom));
    }

    private static CardGlowGeometry.Bounds asBounds(Rect rect) {
        return new CardGlowGeometry.Bounds(rect.left, rect.top, rect.right, rect.bottom);
    }

    private static CardGlowGeometry.Bounds capBottom(CardGlowGeometry.Bounds bounds, float bottom) {
        return new CardGlowGeometry.Bounds(bounds.left(), bounds.top(), bounds.right(),
                Math.min(bounds.bottom(), bottom));
    }

    private static Object value(Field field, Object owner) throws IllegalAccessException {
        return field == null || owner == null ? null : field.get(owner);
    }

    private static boolean flag(Field field, Object owner) throws IllegalAccessException {
        return Boolean.TRUE.equals(value(field, owner));
    }

    private static int number(Field field, Object owner) throws IllegalAccessException {
        return number(value(field, owner), 0);
    }

    private static int number(Object value, int fallback) {
        return value instanceof Number n ? n.intValue() : fallback;
    }

    private static float numberFloat(Field field, Object owner, float fallback) throws IllegalAccessException {
        Object value = value(field, owner);
        return value instanceof Number n ? n.floatValue() : fallback;
    }

    /** Cached discovery of native card geometry, with optional HyperOS stacking extensions. */
    private static final class Access {
        final Method actualHeight, actualWidth, rowActualHeight, rowInjector, groupParent;
        final Field background, drawable, backgroundRadii, materialEnabled, fixedCorners, bgRadius;
        final Field clipTop, clipBottom, topOverlap, bottomOverlap, expandingApp, appearing;
        final Field backgroundInjector, backgroundExtClip, summaryHeight, outlineMode, outlineAnimating;
        final Field rowExtClip, rowClipBottom, minClipHeight;
        final Field stackingProgress, hiddenInStack, lastNotif, lastFocus;
        final Method getEntry;
        final Field entrySbn;
        /** Newer HyperOS keeps the stacking curve in a dedicated info object, not on the injector. */
        final java.lang.reflect.Method stackingInfoMethod;
        final Field stackingInfoProgress;

        Access(Class<?> row, Class<?> bg) throws NoSuchFieldException, NoSuchMethodException {
            background = ModuleMain.findField(row, "mBackgroundNormal");
            drawable = ModuleMain.findField(bg, "mBackground");
            if (background == null || drawable == null) throw new NoSuchFieldException("notification background");
            actualHeight = bg.getDeclaredMethod("getActualHeight");
            actualWidth = bg.getDeclaredMethod("getActualWidth");
            actualHeight.setAccessible(true);
            actualWidth.setAccessible(true);
            rowActualHeight = ModuleMain.findMethod(row, "getActualHeight");
            if (rowActualHeight == null) throw new NoSuchMethodException("row height");
            bgRadius = ModuleMain.findField(row, "mBgRadius");
            backgroundRadii = ModuleMain.findField(bg, "mCornerRadii");
            fixedCorners = ModuleMain.findField(bg, "mDontModifyCorners");
            clipTop = ModuleMain.findField(bg, "mClipTopAmount");
            clipBottom = ModuleMain.findField(bg, "mClipBottomAmount");
            topOverlap = ModuleMain.findField(bg, "mTopOverlap");
            bottomOverlap = ModuleMain.findField(bg, "mBottomOverlap");
            expandingApp = ModuleMain.findField(bg, "mExpandAnimationRunning");
            appearing = ModuleMain.findField(row, "mDrawingAppearAnimation");
            backgroundInjector = ModuleMain.findField(bg, "mNotificationBackgroundViewInjector");
            Class<?> bgInjector = backgroundInjector == null ? null : backgroundInjector.getType();
            backgroundExtClip = ModuleMain.findField(bgInjector, "extClipBottomAmount");
            summaryHeight = ModuleMain.findField(bgInjector, "summaryHeight");
            outlineMode = ModuleMain.findField(bgInjector, "outlineMode");
            outlineAnimating = ModuleMain.findField(bgInjector, "outlineIsAnimating");
            materialEnabled = ModuleMain.findField(bgInjector, "lastMaterialEnabled");
            rowExtClip = ModuleMain.findField(row, "mExtClipBottomAmount");
            rowClipBottom = ModuleMain.findField(row, "mClipBottomAmount");
            minClipHeight = ModuleMain.findField(row, "mMinimumHeightForClipping");
            rowInjector = ModuleMain.findMethod(row, "getInjector");
            groupParent = ModuleMain.findMethod(row, "getNotificationParent");
            Class<?> injector = rowInjector == null ? null : rowInjector.getReturnType();
            stackingProgress = ModuleMain.findField(injector, "stackingProgress");
            hiddenInStack = ModuleMain.findField(injector, "shouldHideDueToStacking");
            lastNotif = ModuleMain.findField(injector, "isLastNotif");
            lastFocus = ModuleMain.findField(injector, "isLastFocusNotif");
            Method entryGetter = ModuleMain.findMethod(row, "getEntry");
            Field sbnHolder = null;
            if (entryGetter != null) {
                entryGetter.setAccessible(true);
                sbnHolder = ModuleMain.findField(entryGetter.getReturnType(), "mSbn");
                if (sbnHolder != null) sbnHolder.setAccessible(true);
            }
            getEntry = entryGetter;
            entrySbn = sbnHolder;
            java.lang.reflect.Method infoGetter = null;
            Field infoProgress = null;
            if (stackingProgress == null && injector != null) {
                for (Method candidate : injector.getMethods()) {
                    if (candidate.getParameterCount() != 0) continue;
                    Class<?> type = candidate.getReturnType();
                    if (type == null || type.isPrimitive()) continue;
                    Field progress = ModuleMain.findField(type, "progress");
                    if (progress != null && progress.getType() == float.class) {
                        infoGetter = candidate;
                        infoProgress = progress;
                        break;
                    }
                }
            }
            stackingInfoMethod = infoGetter;
            stackingInfoProgress = infoProgress;
        }

        View backgroundOf(View row) {
            try {
                return background.get(row) instanceof View view ? view : null;
            } catch (ReflectiveOperationException | RuntimeException ignored) {
                return null;
            }
        }

        StatusBarNotification sbnOf(View row) throws ReflectiveOperationException {
            if (row == null || getEntry == null || entrySbn == null) return null;
            Object entry = getEntry.invoke(row);
            if (entry == null) return null;
            Object sbn = entrySbn.get(entry);
            return sbn instanceof StatusBarNotification status ? status : null;
        }

        boolean isRearStacked(View row) throws ReflectiveOperationException {
            if (rowInjector == null || (stackingProgress == null && stackingInfoMethod == null)) return false;
            Object injector = rowInjector.invoke(row);
            if (flag(hiddenInStack, injector)) return true;
            Object parent = groupParent != null ? groupParent.invoke(row) : null;
            Object leader = parent != null ? rowInjector.invoke(parent) : injector;
            boolean first = flag(lastNotif, leader) || flag(lastFocus, leader);
            float progress;
            if (stackingProgress != null) {
                progress = numberFloat(stackingProgress, injector, 0f);
            } else {
                // HyperOS 4.0.8+: read the curve from the stacking-info snapshot instead.
                Object info = stackingInfoMethod.invoke(injector);
                if (info == null) return false;
                Object value = stackingInfoProgress.get(info);
                progress = value instanceof Number n ? n.floatValue() : 0f;
            }
            return CardGlowGeometry.isRearStacked(progress, first);
        }
    }
}
