package io.github.internetbugs.localainotif;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.os.SystemClock;
import android.util.TypedValue;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewTreeObserver;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.Locale;

/** Positions the Reduce Interruptions label alongside the keyguard count or in the stack. */
final class ReduceLockPillView extends View implements ViewTreeObserver.OnPreDrawListener {
    private final View header;
    private final LockIslandPlacement islands = new LockIslandPlacement();
    private final RectF placement = islands.bounds;
    private final RectF mediaBounds = new RectF();
    private View dndSlotRow;
    private long dndMissAt;
    private float cachedOfficialGap = -1f;
    private long lastDiagAt;
    private ReduceLockPillView floatingLabel;
    // Where the floating copy is actually drawn, eased toward each frame's target seat.
    private float shownX;
    private float shownY;
    private boolean hasShownPos;
    private final Path logoPath = new Path();
    private final Paint logoPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint textPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final String label;
    private final float logoSize;
    private final float iconTextGap;
    private final float padTop;
    private final float padBottom;

    ReduceLockPillView(Context context, View header) {
        super(context);
        this.header = header;
        float density = context.getResources().getDisplayMetrics().density;
        String language = context.getResources().getConfiguration().getLocales().get(0).getLanguage();
        label = "zh".equals(language) ? "减少干扰" : "Reduce Interruptions";

        logoSize = 20.5f * density;
        iconTextGap = 5.5f * density;
        padTop = 5f * density;
        padBottom = 8f * density;

        textPaint.setTypeface(Typeface.create(Typeface.DEFAULT, 500, false));
        // Official num_state_view sizes 15dp (not sp): match the row exactly, no font scale.
        textPaint.setTextSize(TypedValue.applyDimension(
                TypedValue.COMPLEX_UNIT_DIP, 15f, context.getResources().getDisplayMetrics()));
        textPaint.setLetterSpacing(0.01f);
        textPaint.setColor(0xF2FFFFFF);
        textPaint.setShadowLayer(1.6f * density, 0f, 0.6f * density, 0x50000000);
        logoPaint.setColor(textPaint.getColor());

        setClickable(false);
        setFocusable(false);
        setContentDescription(label);
    }

    @Override protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        if (header != null) getViewTreeObserver().addOnPreDrawListener(this);
    }

    @Override protected void onDetachedFromWindow() {
        if (header != null) getViewTreeObserver().removeOnPreDrawListener(this);
        removeFloatingLabel();
        islands.clearRowOffset();
        dndSlotRow = null;
        dndMissAt = 0L;
        cachedOfficialGap = -1f;
        super.onDetachedFromWindow();
    }

    @Override public boolean onPreDraw() {
        if (!SystemUiReduceInterruptions.lockPillShowing()) {
            islands.clearRowOffset();
            detachFloatingLabel();
            // The stack can retain the injected header until its next list rebuild.
            setSeatCollapsed(true);
            return true;
        }
        if (getWidth() == 0 || getHeight() == 0
                || !(header.getParent() instanceof ViewGroup stack)
                || !(stack.getParent() instanceof ViewGroup host)) {
            islands.clearRowOffset();
            removeFloatingLabel();
            return true;
        }

        View player = findMediaCard(stack);
        PrioritySectionFrame frame = SystemUiPrioritySection.frameFor(stack);
        if (!placeByCount(stack, host, player, frame)) {
            islands.clearRowOffset();
            placeInStack(stack, host, player, frame);
        }
        return true;
    }

    private void placeInStack(ViewGroup stack, ViewGroup host, View player, PrioritySectionFrame frame) {
        islands.map(this, host, 0f, 0f, getWidth(), getHeight());
        float originalY = placement.top;
        float x = placement.left;
        float y = originalY;
        float alpha = header.getAlpha() * stack.getAlpha();
        mapMedia(player, host);
        if (player != null) {
            x = mediaBounds.centerX() - getWidth() / 2f;
            y = mediaBounds.bottom + (cachedOfficialGap >= 0f ? cachedOfficialGap : dp(getContext(), 8));
            alpha = player.getAlpha() * stack.getAlpha();
        }

        if (frame != null && header.isShown()) {
            y = Math.min(y, abovePriorityCards(frame, stack, host, padBottom));
        }
        float safeY = avoidMediaAndIslands(host, x, x + getWidth(), y, padBottom);
        if (player == null && safeY >= originalY - 0.5f) {
            removeFloatingLabel();
            return;
        }
        // The stack clips content outside the injected header's bounds.
        if (safeY < y || y < originalY) hasShownPos = false;
        showFloatingLabel(host, x, safeY, alpha, 1f, 1f);
        if (player != null && diagDue()) {
            diagDump("belowMedia", null, player, host, x, safeY, -1f);
        }
    }

    private void mapMedia(View player, ViewGroup host) {
        if (player == null) {
            mediaBounds.setEmpty();
            return;
        }
        islands.map(player, host, 0f, 0f, player.getWidth(), player.getHeight());
        mediaBounds.set(placement);
    }

    private float abovePriorityCards(PrioritySectionFrame frame, ViewGroup stack, ViewGroup host,
            float bottomPadding) {
        float top = frame.firstVisiblePriorityTop();
        if (!Float.isFinite(top)) return Float.POSITIVE_INFINITY;
        islands.map(stack, host, 0f, top, stack.getWidth(), top);
        return placement.top - dp(getContext(), 4) - getHeight() + bottomPadding;
    }

    private float avoidMediaAndIslands(ViewGroup host, float left, float right, float y,
            float bottomPadding) {
        float top = islands.safeTop(host, left, right, y, getHeight());
        // Lifting above a lower island can put the label inside the player. Once above
        // the player, only higher islands can still obstruct it.
        if (!mediaBounds.isEmpty() && top < mediaBounds.bottom
                && top + getHeight() - bottomPadding > mediaBounds.top) {
            float above = mediaBounds.top - dp(getContext(), 4) - getHeight() + bottomPadding;
            top = islands.safeTop(host, left, right, above, getHeight());
        }
        return top;
    }

    private boolean overlapsPriorityCard(PrioritySectionFrame frame, ViewGroup stack, ViewGroup host,
            float left, float right, float y) {
        if (frame == null) return false;
        float margin = dp(getContext(), 4);
        islands.map(host, stack, left, y - margin, right, y + getHeight() + margin);
        return frame.overlapsVisiblePriorityRow(placement.top, placement.bottom);
    }

    private boolean placeByCount(ViewGroup stack, ViewGroup stackHost, View player,
            PrioritySectionFrame frame) {
        View captured = SystemUiReduceInterruptions.keyguardZenRowInstance();
        // With an island, even an empty row marks the shortcut position in full-screen AOD.
        boolean allowEmptyRow = LockIslandPlacement.hasIsland(stackHost);
        boolean zenRowCaptured = usableRow(captured, allowEmptyRow)
                && captured.getWindowToken() != null
                && captured.getWindowToken().equals(stackHost.getWindowToken());
        View row = zenRowCaptured ? captured : findFallbackRow(allowEmptyRow);
        if (row == null || !(row.getParent() instanceof ViewGroup host)) return false;

        // HyperOS scales the count's parent independently of the stack in full-screen AOD.
        mapMedia(player, host);
        islands.mapNativeRow(row, host);
        float y = placement.centerY() - getHeight() / 2f;
        float rowTop = placement.top;
        float rowLeft = placement.left;
        float rowRight = placement.right;
        if (!mediaBounds.isEmpty() && y + getHeight() - padBottom > mediaBounds.top
                && y + padTop < mediaBounds.bottom) return false;
        // A native row can sit below the notifications. Only leave it if a card covers it.
        if (overlapsPriorityCard(frame, stack, host, rowLeft, rowRight, y)) return false;

        View[] trio = KeyguardZenRow.findTrio(row);
        View zen = trio[0];
        View divider = trio[1];
        View count = trio[2];
        boolean withCount = zenRowCaptured && KeyguardZenRow.isCollapseHookInstalled()
                && count != null && count.isShown() && count.getWidth() > 0
                && count.getAlpha() > 0f && count.getTransitionAlpha() > 0f
                && (!(count instanceof TextView text) || text.length() > 0);
        float x = (rowLeft + rowRight - getWidth()) / 2f;
        float shift = 0f;
        float gap = -1f;
        String seat = "slotCentre";
        if (withCount) {
            // HyperOS reapplies its count-only centring offset after onMeasure.
            if (count.getTranslationX() != 0f) count.setTranslationX(0f);
            boolean hasDivider = divider != null && divider.isShown() && divider.getWidth() > 0;
            // The stock divider already includes 10dp of padding on each side.
            gap = hasDivider ? 0f : countGap(zen, count);
            shift = (getWidth() + gap) / 2f;
            if (hasDivider) shift += 0.9f * getResources().getDisplayMetrics().density;
            View anchor = hasDivider ? divider : count;
            x = rowLeft + shift + anchor.getLeft() - getWidth() - gap;
            seat = "zenSeat";
        } else if (count == null && row instanceof ViewGroup group) {
            float contentLeft = firstVisibleContentLeft(group);
            if (contentLeft >= 0f) {
                x = rowLeft + contentLeft - getWidth() - dp(getContext(), 8);
                seat = "contentLeft";
            }
        }
        x = Math.max(x, dp(getContext(), 12));
        float groupRight = withCount ? Math.max(x + getWidth(), rowRight + shift) : x + getWidth();
        if (cachedOfficialGap < 0f && zenRowCaptured && player != null && rowTop >= mediaBounds.bottom) {
            // Save the gap in stack host coordinates for frames without a count row.
            islands.map(host, stackHost, rowLeft, mediaBounds.bottom, rowRight, rowTop);
            cachedOfficialGap = placement.height();
        }

        float bottomPadding = withCount ? 0f : padBottom;
        float safeY = avoidMediaAndIslands(host, x, groupRight, y, bottomPadding);
        if (safeY < y && overlapsPriorityCard(frame, stack, host, x, groupRight, safeY)) {
            float above = abovePriorityCards(frame, stack, host, bottomPadding);
            safeY = avoidMediaAndIslands(host, x, groupRight, Math.min(safeY, above), bottomPadding);
        }
        if (safeY < y) hasShownPos = false;
        islands.map(host, stackHost, x, safeY, x + getWidth(), safeY + getHeight());
        float scaleX = placement.width() / getWidth();
        float scaleY = placement.height() / getHeight();
        showFloatingLabel(stackHost, placement.left, placement.top,
                header.getAlpha() * stack.getAlpha() * row.getTransitionAlpha(), scaleX, scaleY);
        islands.offsetRow(row, shift, withCount ? safeY - y : 0f);
        if (diagDue()) diagDump(seat, row, player, host, x, safeY, gap);
        return true;
    }

    private float countGap(View zen, View count) {
        if (zen != null && zen.isShown() && count.getLeft() > zen.getRight()) {
            return count.getLeft() - zen.getRight();
        }
        return dp(getContext(), 20);
    }

    /** 2s throttle shared by both placement diagnostic sites. */
    private boolean diagDue() {
        if (!KeyguardZenRow.TRACE_LAYOUT) return false;
        long now = SystemClock.uptimeMillis();
        if (now - lastDiagAt < 2000L) return false;
        lastDiagAt = now;
        return true;
    }

    private static View findMediaCard(ViewGroup stack) {
        if (stack.getAlpha() <= 0f) return null;
        for (int i = 0; i < stack.getChildCount(); i++) {
            View child = stack.getChildAt(i);
            if (child.getClass().getName().endsWith(".MiuiMediaHeaderView")
                    && child.isShown() && child.getAlpha() > 0f && child.getTransitionAlpha() > 0f
                    && child.getWidth() > 0 && child.getHeight() > 0) return child;
        }
        return null;
    }

    private static String visName(View view) {
        int v = view.getVisibility();
        return v == VISIBLE ? "V" : v == INVISIBLE ? "I" : v == GONE ? "G" : String.valueOf(v);
    }

    /** Two decimals for the diagnostic line; Locale.ROOT keeps logcat parseable. */
    private static String f2(float value) {
        return String.format(Locale.ROOT, "%.2f", value);
    }

    /** Field diagnostic: row + trio children + pill seat + media card, one log line. */
    private void diagDump(String branch, View row, View media, ViewGroup host,
            float x, float y, float gap) {
        StringBuilder sb = new StringBuilder("[ReduceRowDiag] branch=").append(branch);
        if (row != null) {
            sb.append(" row=").append(row.getClass().getName())
                    .append('|').append(row.getWidth()).append('x').append(row.getHeight())
                    .append("|shown=").append(row.isShown());
            islands.map(row, host, 0f, 0f, row.getWidth(), row.getHeight());
            sb.append(" rowTop=").append(Math.round(placement.top))
                    .append(" rowBottom=").append(Math.round(placement.bottom))
                    .append(" rowAbsLR=").append(Math.round(placement.left)).append('/')
                    .append(Math.round(placement.right))
                    .append(" rowTransX=").append(Math.round(row.getTranslationX()))
                    .append(" transA=").append(f2(row.getTransitionAlpha()));
            Class<?> rowSuper = row.getClass().getSuperclass();
            sb.append(" super=").append(rowSuper == null ? "?" : rowSuper.getSimpleName())
                    .append("|isLinear=").append(row instanceof LinearLayout)
                    .append("|childCount=")
                    .append(row instanceof ViewGroup rowGroup ? rowGroup.getChildCount() : -1);
            String[] names = {"zen", "divider", "count"};
            View[] trio = KeyguardZenRow.findTrio(row);
            for (int i = 0; i < trio.length; i++) {
                View child = trio[i];
                sb.append(' ').append(names[i]).append('=');
                if (child == null) {
                    sb.append("null");
                    continue;
                }
                sb.append(child.getClass().getSimpleName()).append('|').append(visName(child))
                        .append("|shown=").append(child.isShown())
                        .append("|left=").append(child.getLeft())
                        .append("|w=").append(child.getWidth());
                if (i == 1) {
                    sb.append("|alpha=").append(f2(child.getAlpha()))
                            .append(" scale=").append(f2(child.getScaleX()));
                }
                if (child instanceof TextView text) {
                    sb.append("|text=").append(text.getText());
                    if (i == 1) sb.append('|').append(KeyguardZenRow.textMetrics(text));
                    if (i == 2) {
                        sb.append("|scrollX=").append(text.getScrollX())
                                .append("|ellipsize=").append(text.getEllipsize())
                                .append("|textSizePx=")
                                .append(Math.round(text.getTextSize()))
                                .append("|padLR=").append(text.getPaddingLeft())
                                .append('/').append(text.getPaddingRight());
                    }
                }
            }
            if (trio[2] != null) {
                islands.map(trio[2], host, 0f, 0f, trio[2].getWidth(), trio[2].getHeight());
                sb.append(" countAbsLR=").append(Math.round(placement.left)).append('/')
                        .append(Math.round(placement.right));
            }
        } else {
            sb.append(" row=null");
        }
        sb.append(" pill=").append(Math.round(x)).append(',').append(Math.round(y))
                .append(' ').append(getWidth()).append('x').append(getHeight())
                .append(" gap=").append(Math.round(gap))
                .append(" shownXY=").append(String.format(Locale.ROOT, "%.1f,%.1f", shownX, shownY));
        if (media != null) {
            islands.map(media, host, 0f, 0f, media.getWidth(), media.getHeight());
            sb.append(" mediaTop=").append(Math.round(placement.top))
                    .append(" mediaBottom=").append(Math.round(placement.bottom))
                    .append(" mediaShown=").append(media.isShown());
        } else {
            sb.append(" media=absent");
        }
        sb.append(" cachedGap=").append(Math.round(cachedOfficialGap));
        DiagnosticLog.i("LocalAiNotif", sb.toString());
    }

    private static boolean usableRow(View row, boolean allowEmpty) {
        return row != null && row.isShown() && row.getHeight() > 0
                && (row.getWidth() > 0 || allowEmpty);
    }

    private View findFallbackRow(boolean allowEmpty) {
        View root = getRootView();
        if (usableRow(dndSlotRow, allowEmpty) && dndSlotRow.getRootView() == root) return dndSlotRow;
        // Throttle full-tree searches on ROMs without a matching count row.
        long now = SystemClock.uptimeMillis();
        if (dndMissAt != 0L && now - dndMissAt < 500L) return null;
        dndSlotRow = findDndSlot(root, allowEmpty);
        dndMissAt = dndSlotRow == null ? now : 0L;
        return dndSlotRow;
    }

    private static View findDndSlot(View view, boolean allowEmptyRow) {
        if (view.getClass().getName().contains("NotificationNumState")) {
            return usableRow(view, allowEmptyRow) ? view : null;
        }
        if (view instanceof ViewGroup group) {
            for (int i = 0; i < group.getChildCount(); i++) {
                View found = findDndSlot(group.getChildAt(i), allowEmptyRow);
                if (found != null) return found;
            }
        }
        return null;
    }

    /** Left edge, relative to {@code row}, of the leftmost visible laid-out descendant.
     *  Read-only geometry walk; -1 when the row shows no content at all. */
    private static float firstVisibleContentLeft(ViewGroup row) {
        return firstVisibleContentLeft(row, 0f);
    }

    private static float firstVisibleContentLeft(ViewGroup parent, float parentLeftInRow) {
        float best = Float.POSITIVE_INFINITY;
        for (int i = 0; i < parent.getChildCount(); i++) {
            View child = parent.getChildAt(i);
            // isShown() skips GONE/INVISIBLE chains; a zero-width node anchors nothing.
            if (!child.isShown() || child.getWidth() <= 0) continue;
            float childLeft = parentLeftInRow + child.getLeft() - parent.getScrollX();
            best = Math.min(best, childLeft);
            if (child instanceof ViewGroup group) {
                float inner = firstVisibleContentLeft(group, childLeft);
                if (inner >= 0f) best = Math.min(best, inner);
            }
        }
        return Float.isInfinite(best) ? -1f : best;
    }

    private void showFloatingLabel(ViewGroup host, float x, float y, float alpha,
            float scaleX, float scaleY) {
        if (floatingLabel == null || floatingLabel.getParent() != host) {
            detachFloatingLabel();
            floatingLabel = new ReduceLockPillView(getContext(), null);
            floatingLabel.setPivotX(0f);
            floatingLabel.setPivotY(0f);
            floatingLabel.setOnClickListener(v -> performClick());
            host.addView(floatingLabel, getWidth(), getHeight());
        }
        // Never interpolate through a card when moving between the two sides of it.
        if (!hasShownPos || !ValueAnimator.areAnimatorsEnabled() || Math.abs(y - shownY) >= getHeight()
                || scaleX != 1f || scaleY != 1f
                || floatingLabel.getScaleX() != scaleX || floatingLabel.getScaleY() != scaleY) {
            shownX = x;
            shownY = y;
            hasShownPos = true;
        } else {
            // The official row swaps seats in a single frame when its loading state ends
            // (centred blank slot -> settled zen seat), so the pill eases instead of jumping:
            // 0.30/frame settles in 4-6 frames, close to HYPER_EASE's launch speed.
            shownX += (x - shownX) * 0.30f;
            shownY += (y - shownY) * 0.30f;
            if (Math.abs(x - shownX) < 0.5f && Math.abs(y - shownY) < 0.5f) {
                shownX = x;
                shownY = y;
            } else {
                // Pre-draw only re-runs on a traversal; keep the ease alive until it settles.
                floatingLabel.postInvalidateOnAnimation();
            }
        }
        floatingLabel.setX(shownX);
        floatingLabel.setY(shownY);
        floatingLabel.setScaleX(scaleX);
        floatingLabel.setScaleY(scaleY);
        floatingLabel.setAlpha(alpha);
        floatingLabel.setClickable(isClickable());
        setSeatCollapsed(true);
    }

    /**
     * Hides the injected seat row entirely while the label floats: the official keyguard has
     * no blank band between clock and media card, and INVISIBLE alone keeps the ~40dp seat
     * height. Only the seat instance (header != null) owns that row; floating copies are
     * added straight to the host and never collapse it.
     */
    private void setSeatCollapsed(boolean collapsed) {
        if (getVisibility() != (collapsed ? INVISIBLE : VISIBLE)) {
            setVisibility(collapsed ? INVISIBLE : VISIBLE);
        }
        if (header != null && getParent() instanceof ViewGroup seatRow
                && seatRow.getVisibility() != (collapsed ? GONE : VISIBLE)) {
            seatRow.setVisibility(collapsed ? GONE : VISIBLE);
        }
    }

    private void removeFloatingLabel() {
        detachFloatingLabel();
        setSeatCollapsed(false);
    }

    private void detachFloatingLabel() {
        if (floatingLabel != null && floatingLabel.getParent() instanceof ViewGroup parent) {
            parent.removeView(floatingLabel);
        }
        floatingLabel = null;
        hasShownPos = false;
    }

    @Override
    protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        Paint.FontMetrics fm = textPaint.getFontMetrics();
        float textH = fm.descent - fm.ascent;
        float width = logoSize + iconTextGap + textPaint.measureText(label);
        float height = getPaddingTop() + padTop + Math.max(logoSize, textH)
                + padBottom + getPaddingBottom();
        setMeasuredDimension(
                resolveSize(Math.round(width) + getPaddingLeft() + getPaddingRight(), widthMeasureSpec),
                resolveSize(Math.round(height), heightMeasureSpec));
    }

    @Override
    protected void onDraw(Canvas canvas) {
        Paint.FontMetrics fm = textPaint.getFontMetrics();
        float contentTop = getPaddingTop() + padTop;
        float contentBottom = getHeight() - getPaddingBottom() - padBottom;
        float centerY = (contentTop + contentBottom) * 0.5f;

        float logoLeft = getPaddingLeft();
        float logoTop = centerY - logoSize * 0.5f;
        ReduceInterruptions.drawAppleIntelMono(canvas, logoLeft, logoTop, logoSize,
                logoPaint, 1.78f, logoPath);

        float textX = logoLeft + logoSize + iconTextGap;
        float baseline = centerY - (fm.ascent + fm.descent) * 0.5f;
        canvas.drawText(label, textX, baseline, textPaint);
    }

    private static int dp(Context context, int value) {
        return Math.round(value * context.getResources().getDisplayMetrics().density);
    }
}
