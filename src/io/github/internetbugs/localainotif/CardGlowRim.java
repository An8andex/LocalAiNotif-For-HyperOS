package io.github.internetbugs.localainotif;

import android.graphics.Canvas;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.animation.ValueAnimator;
import android.graphics.Path;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.SweepGradient;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.LayerDrawable;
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
    // Six fused anchors (aurora cyan -> azure -> periwinkle -> violet -> coral -> peach) cycled
    // back to the first colour so the sweep gradient closes without a visible seam.
    private static final int[] DARK_COLORS = {
            0xFF72DFFF, 0xFF668CFF, 0xFF9A8CFF, 0xFFB983FF,
            0xFFFF83AD, 0xFFFFBC8F, 0xFF72DFFF
    };
    private static final int[] LIGHT_COLORS = {
            0xFF159DD7, 0xFF4672E0, 0xFF6A5BE0, 0xFF8B52D6,
            0xFFE05186, 0xFFF3A46C, 0xFF159DD7
    };
    // All accesses are on the SystemUI view thread. Values keep only weak references to views.
    private static final WeakHashMap<View, CardGlowRim> ACTIVE = new WeakHashMap<>();
    private static Access access;

    static void install(ModuleMain module, ClassLoader loader) {
        try {
            Class<?> row = loader.loadClass(ROW_PACKAGE + "ExpandableNotificationRow");
            Class<?> background = loader.loadClass(ROW_PACKAGE + "NotificationBackgroundView");
            Access candidate = new Access(row, background);
            Method draw = background.getDeclaredMethod("onDraw", Canvas.class);
            draw.setAccessible(true);
            module.hook(draw).intercept(chain -> {
                Object result = chain.proceed();
                CardGlowRim rim = ACTIVE.get(chain.getThisObject());
                if (rim != null && chain.getArg(0) instanceof Canvas canvas) rim.draw(canvas);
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
            if (card != null && ACTIVE.get(card) == previous) {
                ACTIVE.remove(card);
                card.invalidate();
            }
        }
    }

    private record Face(CardGlowGeometry.Bounds bounds, float topRadius, float bottomRadius,
            float density, boolean dark) {}

    private final WeakReference<View> row;
    private final WeakReference<View> card;
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path halo = new Path();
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
    private float sweepCenterX;
    private float sweepCenterY;
    private ValueAnimator sweepAnimator;
    private boolean animating;
    private Binding group;
    private Binding recap;
    private Face preparedFace;
    private Face paintedFace;
    /** One full turn of the gradient; slow enough to read as a living sheen, not a spinner. */
    private static final long SWEEP_PERIOD_MS = 7_200L;

    private CardGlowRim(View row, View card) {
        this.row = new WeakReference<>(row);
        this.card = new WeakReference<>(card);
        paint.setStyle(Paint.Style.STROKE);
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
        Face face = readFace(owner, bg, true);
        if (face == null) {
            setAnimating(false);
            return;
        }
        // Ordinary cards never go through Binding.update, so the rim starts its own animation the
        // first time it actually paints. Visibility is already proven by being inside draw().
        if (!animating && ValueAnimator.areAnimatorsEnabled()) setAnimating(true);
        float glowWidth = 3f * face.density;
        float edgeWidth = face.density;
        if (!face.equals(paintedFace)) {
            paintedFace = face;
            setPath(halo, CardGlowGeometry.inside(face.bounds, face.topRadius, face.bottomRadius, glowWidth));
            setPath(edge, CardGlowGeometry.inside(face.bounds, face.topRadius, face.bottomRadius, edgeWidth));
            var bounds = face.bounds;
            sweepCenterX = (bounds.left() + bounds.right()) / 2f;
            sweepCenterY = (bounds.top() + bounds.bottom()) / 2f;
            paint.setShader(new SweepGradient(sweepCenterX, sweepCenterY,
                    face.dark ? DARK_COLORS : LIGHT_COLORS, null));
        }
        if (edge.isEmpty()) return;
        if (paint.getShader() != null) {
            sweepMatrix.reset();
            if (animating && sweepPhase != 0f) {
                sweepMatrix.setRotate(sweepPhase * 360f, sweepCenterX, sweepCenterY);
            }
            paint.getShader().setLocalMatrix(sweepMatrix);
        }
        // Breathing keeps its own cadence: two full cycles per rotation, so the rim swells and
        // settles roughly every 3.6s instead of pulsing in lock-step with the sweep.
        float breath = 1f;
        if (animating) {
            breath = 0.5f + 0.5f * (float) Math.cos(sweepPhase * Math.PI * 4f);
        }
        paint.setStrokeWidth(glowWidth);
        // The halo carries most of the swell: it fades far down so the dim phase is unmistakable,
        // while the crisp edge only dips a little and never looks like it switched off.
        paint.setAlpha(Math.round((face.dark ? 60 : 48) * (0.34f + 0.66f * breath)));
        canvas.drawPath(halo, paint);
        paint.setStrokeWidth(edgeWidth);
        paint.setAlpha(Math.round((face.dark ? 225 : 205) * (0.60f + 0.40f * breath)));
        canvas.drawPath(edge, paint);
    }

    /** Drives the gradient rotation. Only runs while the rim is actually visible. */
    private void setAnimating(boolean on) {
        if (on == animating) return;
        animating = on;
        if (on) {
            if (sweepAnimator == null) {
                sweepAnimator = ValueAnimator.ofFloat(0f, 1f);
                sweepAnimator.setDuration(SWEEP_PERIOD_MS);
                sweepAnimator.setRepeatCount(ValueAnimator.INFINITE);
                sweepAnimator.setInterpolator(new android.view.animation.LinearInterpolator());
                sweepAnimator.addUpdateListener(animation -> {
                    sweepPhase = (float) animation.getAnimatedValue();
                    View view = card.get();
                    if (view != null) view.invalidate();
                });
            }
            if (!sweepAnimator.isStarted()) sweepAnimator.start();
        } else {
            if (sweepAnimator != null) sweepAnimator.cancel();
            sweepPhase = 0f;
            View view = card.get();
            if (view != null) view.invalidate();
        }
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
        if (source == null || !bg.isShown() || bg.getWidth() <= 0 || access.backgroundOf(owner) != bg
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
            return new Face(bounds, topRadius, bottomRadius, density, source.dark);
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
