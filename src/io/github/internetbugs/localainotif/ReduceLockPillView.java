package io.github.internetbugs.localainotif;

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
    private View mediaHeader;
    private View dndSlotRow;
    private long dndMissAt;
    private float cachedOfficialGap = -1f;
    private long lastDiagAt;
    private View shiftedRow;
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
        clearRowShift();
        mediaHeader = null;
        dndSlotRow = null;
        dndMissAt = 0L;
        cachedOfficialGap = -1f;
        super.onDetachedFromWindow();
    }

    @Override public boolean onPreDraw() {
        // Neither this view nor the pill writes the row's content: KeyguardZenRow keeps the
        // system's own off state (reduce + DND both on) and collapses zeroed measure slots
        // only. This pill is positioned against that row's laid-out slot as the anchor.
        if (!SystemUiReduceInterruptions.lockPillShowing()) {
            removeFloatingLabel();
            return true;
        }
        if (placeOwnPillOnDndSlot()) return true;
        // The trio path did not complete (no row or a throttled miss): the user-approved
        // slide must never outlive the pill - clear it before the fallbacks run.
        clearRowShift();
        if (getWidth() == 0
                || !(header.getParent() instanceof ViewGroup stack)
                || !(stack.getParent() instanceof ViewGroup host)) {
            removeFloatingLabel();
            return true;
        }
        islands.map(this, host, 0f, 0f, getWidth(), getHeight());
        float x = placement.left;
        float y = placement.top;
        float originalY = y;
        float labelAlpha = header.getAlpha() * stack.getAlpha();
        boolean belowMedia = false;
        float mediaTop = 0f;
        float mediaBottom = 0f;
        // Copy-the-official [4]: with no row on the device the official group is GONE and
        // its seat is under the media card, so the pill takes that same seat. It must not
        // depend on the optional HyperMusicCover module being installed - gating it there
        // made this path dead on every other device.
        if (mediaHeader == null || mediaHeader.getParent() != stack) {
            mediaHeader = null;
            for (int i = 0; i < stack.getChildCount(); i++) {
                View child = stack.getChildAt(i);
                if (child.getClass().getName().endsWith(".MiuiMediaHeaderView")) {
                    mediaHeader = child;
                    break;
                }
            }
        }
        if (mediaHeader != null && mediaHeader.isShown() && mediaHeader.getAlpha() > 0f
                && mediaHeader.getHeight() > 0 && stack.getAlpha() > 0f) {
            // Map the card's bottom edge into host space; the offset self-calibrates from
            // the official row/card gap (:1857 sample), dp(8) only seeds before that.
            islands.map(mediaHeader, host, 0f, 0f, mediaHeader.getWidth(),
                    mediaHeader.getHeight());
            mediaTop = placement.top;
            mediaBottom = placement.bottom;
            x = placement.centerX() - getWidth() / 2f;
            y = mediaBottom + (cachedOfficialGap >= 0f
                    ? cachedOfficialGap : dp(getContext(), 8));
            labelAlpha = mediaHeader.getAlpha() * stack.getAlpha();
            belowMedia = true;
        }

        PrioritySectionFrame frame = SystemUiPrioritySection.frameFor(stack);
        float cardTop = frame == null ? Float.POSITIVE_INFINITY : frame.firstVisiblePriorityTop();
        if (Float.isFinite(cardTop) && header.isShown()) {
            // Full-screen AOD scales the stack and offsets it for burn-in protection.
            islands.map(stack, host, 0f, cardTop, stack.getWidth(), cardTop);
            float maxY = placement.top - dp(getContext(), 4) - getHeight() + padBottom;
            y = Math.min(y, maxY);
        }
        if (belowMedia && y < mediaBottom) {
            y = mediaTop - dp(getContext(), 4) - getHeight() + padBottom;
            // Jump directly across an occupied card instead of sliding through its controls.
            if (hasShownPos && shownY + getHeight() - padBottom > mediaTop) hasShownPos = false;
        }
        float safeY = islands.safeTop(host, x, x + getWidth(), y, getHeight());
        if (safeY < y) hasShownPos = false;
        y = safeY;
        if (belowMedia || y < originalY - 0.5f) {
            // The notification stack clips content outside the injected header's bounds.
            showFloatingLabel(host, x, y, labelAlpha, 1f, 1f);
            if (belowMedia && diagDue()) {
                diagDump("belowMedia", null, mediaHeader, host, x, y, -1f);
            }
        } else {
            removeFloatingLabel();
        }
        return true;
    }

    /**
     * Matches the keyguard's DND / notification-count row across HyperOS builds instead of one
     * exact class name: shipped names differ (and are obfuscated on some ROMs), so the simple
     * name is checked for the stable part only. Missing it simply falls back to the media-card
     * placement, which is why this is a lookup and not a hard dependency.
     */
    private static boolean isDndRow(View view) {
        String name = view.getClass().getName();
        return name.contains("NotificationNumState");
    }

    /** Places this module's pill on the official zen item's seat inside the collapsed
     *  [zen][divider][count] row; only with that proven, else the slot's centre. */
    private boolean placeOwnPillOnDndSlot() {
        if (!(header.getParent() instanceof ViewGroup stack)
                || !(stack.getParent() instanceof ViewGroup stackHost)) return false;
        // A 0-sized pill would pin a 0x0 floating label to the host that never gets rebuilt.
        if (getWidth() == 0 || getHeight() == 0) return false;
        // Preferred source: the live row KeyguardZenRow captured from its own collector hook.
        // The tree-scan cache stays as the cross-ROM fallback for builds where it never fired.
        View captured = SystemUiReduceInterruptions.keyguardZenRowInstance();
        // Same-window guard: a captured row from a previous keyguard window must not anchor
        // the trio path across unrelated view roots.
        // With an island and no count, HyperOS lays out a zero-width row at its real
        // centre. Its Y is still the shortcut row, even when the clock takes the full screen.
        boolean allowEmptyRow = LockIslandPlacement.hasIsland(stackHost);
        boolean zenRowCaptured = captured != null && captured.isShown()
                && (captured.getWidth() > 0 || allowEmptyRow) && captured.getHeight() > 0
                && captured.getWindowToken() != null
                && captured.getWindowToken().equals(stackHost.getWindowToken());
        View row = zenRowCaptured ? captured : null;
        if (row == null) {
            View windowRoot = this;
            while (windowRoot.getParent() instanceof View ancestor) windowRoot = ancestor;
            // The matched row rarely changes: re-run the full-tree DFS only after it goes stale
            // (detached, hidden or zeroed by a GONE relayout, or moved to another window root).
            // Misses are throttled so ROMs without the row skip the DFS for 500ms after a miss.
            row = dndSlotRow;
            if (row == null || !row.isAttachedToWindow() || !row.isShown()
                    || (row.getWidth() <= 0 && !allowEmptyRow)
                    || row.getHeight() <= 0 || !isDescendantOf(row, windowRoot)) {
                long now = SystemClock.uptimeMillis();
                if (dndMissAt != 0L && now - dndMissAt < 500L) return false;
                row = findDndSlot(windowRoot, allowEmptyRow);
                dndSlotRow = row;
                dndMissAt = row == null ? now : 0L;
            }
            if (row == null) return false;
        }
        // Compute the whole group in the count's local space. HyperOS animates this
        // parent independently of the notification stack in full-screen AOD.
        if (!(row.getParent() instanceof ViewGroup host)) return false;
        islands.mapNativeRow(row, host);
        float labelCenterY = placement.centerY();
        View player = findMediaCard(stack);
        if (player != null && player.isShown() && player.getAlpha() > 0f && player.getHeight() > 0) {
            islands.map(player, host, 0f, 0f, player.getWidth(), player.getHeight());
            float labelTop = labelCenterY - getHeight() / 2f;
            if (labelTop + getHeight() - padBottom > placement.top
                    && labelTop + padTop < placement.bottom) return false;
            islands.mapNativeRow(row, host);
        }
        // A native count row may legitimately sit BELOW the notification cards. Fall
        // back to the existing collision avoidance only when the label would cover one.
        PrioritySectionFrame frame = SystemUiPrioritySection.frameFor(stack);
        if (frame != null) {
            float centre = placement.centerY();
            float halfHeight = getHeight() / 2f + dp(getContext(), 4);
            islands.map(host, stack, placement.left, centre - halfHeight,
                    placement.right, centre + halfHeight);
            if (frame.overlapsVisiblePriorityRow(placement.top, placement.bottom)) return false;
            islands.mapNativeRow(row, host);
        }
        // Copy-the-official rules (num_state_view.xml, group gravity=center_horizontal):
        // [1] with the collapse hook proven on this exact captured row, the pill takes the
        //     suppressed zen item's own seat. The divider is restored VISIBLE by
        //     KeyguardZenRow (user-approved), and zen is collapsed to 0 width, so
        //     divider.getLeft() is the pill's right edge. Truth source: the 10:28 official
        //     lockscreen sample, zoomed - the bar reads visually balanced between the pill
        //     and the count, because the divider itself carries 10dp (30px) padding on each
        //     side. (The earlier "74/11 px" reading was water-surface glare contamination,
        //     retracted.) So the pill anchor sits G = 0 right at the divider's view edge;
        //     the row slides by (pillW + G)/2, so [pill][divider][count] centres where the
        //     official trio used to. A DFS-sourced or uncollapsed row keeps a width hole
        //     there, so it must NOT anchor;
        //     [2] without a usable divider (null / invisible / zero width) the pill falls
        //     back to count.left - width - 20dp with the (width+gap)/2 slide; [3] otherwise
        //     the pill is the group's only member and follows center_horizontal through
        //     the slot centre; [4] an unidentifiable trio (leaf row / renamed children)
        //     anchors on the leftmost real content instead.
        View[] trio = KeyguardZenRow.findTrio(row);
        View zen = trio[0];
        View divider = trio[1];
        View count = trio[2];
        float x;
        // Diagnostic branch markers + user-approved row-slide bookkeeping.
        float usedGap = -1f;
        // Optical centre compensation: residual pill-ink / count-bearing delta once the
        // official count-only translationX is cancelled -> ~2.7px = 0.9dp; divider branch only.
        float opticalShift = 0f;
        String seat = "slotCentre";
        boolean zenSeat = false;
        if (zenRowCaptured && KeyguardZenRow.isCollapseHookInstalled()
                && count != null && count.isShown() && count.getWidth() > 0
                && count.getAlpha() > 0f && count.getTransitionAlpha() > 0f
                && (!(count instanceof TextView text) || text.length() > 0)) {
            // The official OnLayoutChangeListener re-injects count.tx = -count.left/2
            // (-34.5px) AFTER measure, so KeyguardZenRow's measure-time zero is overwritten.
            // preDraw runs after layout and that listener every frame, so this zero is the
            // one that sticks; the official re-injection only ever survives one frame.
            if (count.getTranslationX() != 0f) count.setTranslationX(0f);
            if (divider != null && divider.isShown() && divider.getWidth() > 0) {
                // Official divider seat: zen is collapsed to 0 width, so the divider
                // starts at the row's left edge. The divider's own 10dp (30px) left
                // padding supplies the visual gap, so the pill's right edge sits flush
                // against the divider view edge: G = 0 (10:28 official sample, zoomed
                // visual balance). Pivot (pillW + G)/2 keeps the trio centred on the
                // screen midline, independent of the divider/count widths.
                float gap = 0f;
                // Optical centre compensation: with the official count-only translationX
                // cancelled by KeyguardZenRow, the only residual left is the pill ink start
                // (6px) against the count's trailing bearing -> ~2.7px @480dpi = 0.9dp,
                // density-scaled here because dp() only takes ints.
                opticalShift = 0.9f * getResources().getDisplayMetrics().density;
                row.setTranslationX((getWidth() + gap) / 2f + opticalShift);
                shiftedRow = row;
                // Re-map after the shift: placement (and divider's absolute seat) must
                // reflect it.
                islands.mapNativeRow(row, host);
                x = placement.left + divider.getLeft() - getWidth() - gap;
                usedGap = gap;
            } else {
                float gap = dp(getContext(), 20);
                if (zen != null && zen.isShown()) {
                    float measured = count.getLeft() - zen.getRight();
                    if (measured > 0f) gap = measured;
                }
                // User-approved count-position adjustment: slide the whole row by half
                // the ink group, so [pill][gap][count] centres exactly where the official
                // trio used to. Pivot (pillW+gap)/2 is independent of the count's width,
                // language and device. Translation lives on the row itself; the trio
                // children are never written to.
                row.setTranslationX((getWidth() + gap) / 2f);
                shiftedRow = row;
                // Re-map after the shift: placement (and count's absolute seat) must
                // reflect it.
                islands.mapNativeRow(row, host);
                x = placement.left + count.getLeft() - getWidth() - gap;
                usedGap = gap;
            }
            seat = "zenSeat";
            zenSeat = true;
        } else if (count != null) {
            clearRowShift(); // no pill without the row: an old slide must not linger
            islands.mapNativeRow(row, host);
            // Count hidden in place (expanded shade) or no proven collapse: the pill is the
            // group's only member, so it centres with it. A hidden child's stale getLeft
            // would otherwise jitter the label between frames.
            x = placement.centerX() - getWidth() / 2f;
        } else {
            clearRowShift(); // same rule: no pill-with-this-row means no lingering slide
            islands.mapNativeRow(row, host);
            float contentLeft = row instanceof ViewGroup group ? firstVisibleContentLeft(group) : -1f;
            x = contentLeft >= 0f
                    ? placement.left + contentLeft - getWidth() - dp(getContext(), 8)
                    : placement.centerX() - getWidth() / 2f;
            if (contentLeft >= 0f) seat = "contentLeft";
        }
        x = Math.max(x, dp(getContext(), 12));
        float y = placement.centerY() - getHeight() / 2f;
        float groupRight = zenSeat ? Math.max(x + getWidth(), placement.right) : x + getWidth();
        if (cachedOfficialGap < 0f && zenRowCaptured && row.isShown()) {
            // Copy-the-official calibration: while both the official row and the media card
            // are on screen, remember their real vertical gap for the future no-row fallback
            // (mapToHost clobbers placement, so this runs after the row maths above).
            for (int i = 0; i < stack.getChildCount(); i++) {
                View child = stack.getChildAt(i);
                if (!child.getClass().getName().endsWith(".MiuiMediaHeaderView")
                        || !child.isShown() || child.getHeight() <= 0
                        || child.getAlpha() <= 0f) continue;
                float rowTop = placement.top;
                islands.map(child, host, 0f, child.getHeight(), child.getWidth(),
                        child.getHeight());
                float sample = rowTop - placement.bottom;
                if (sample >= 0f) cachedOfficialGap = sample;
                break;
            }
        }
        float safeY = islands.safeTop(host, x, groupRight, y, getHeight());
        if (safeY < y) hasShownPos = false;
        islands.map(host, stackHost, x, safeY, x + getWidth(), safeY + getHeight());
        float scaleX = placement.width() / getWidth();
        float scaleY = placement.height() / getHeight();
        showFloatingLabel(stackHost, placement.left, placement.top,
                header.getAlpha() * stack.getAlpha() * row.getTransitionAlpha(), scaleX, scaleY);
        islands.lift(row, host, zenSeat ? safeY - y : 0f);
        if (zenSeat) {
            // showFloatingLabel may have dropped the old copy through removeFloatingLabel,
            // which resets the approved slide; x was computed on the shifted placement, so
            // re-assert before drawing (same value => no extra invalidation, converges).
            row.setTranslationX((getWidth() + usedGap) / 2f + opticalShift);
            shiftedRow = row;
        }
        // Kept on purpose: one throttled line per 2s describing the live row state, so
        // reports like "减少干扰 › 通知 without digits" are decidable from logcat alone.
        if (diagDue()) diagDump(seat, row, findMediaCard(stack), host, x, safeY, usedGap);
        return true;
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
        for (int i = 0; i < stack.getChildCount(); i++) {
            View child = stack.getChildAt(i);
            if (child.getClass().getName().endsWith(".MiuiMediaHeaderView")) return child;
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

    /** True while {@code view} still hangs under {@code root} (O(depth) walk, not a re-scan). */
    private static boolean isDescendantOf(View view, View root) {
        View current = view;
        while (current.getParent() instanceof View parent) {
            if (parent == root) return true;
            current = parent;
        }
        return false;
    }

    private static View findDndSlot(View view, boolean allowEmptyRow) {
        if (view == null) return null;
        // The DND row may be a leaf View rather than a ViewGroup on some builds. A GONE or
        // un-laid-out row is no anchor: report it missing so the media-card fallback still runs.
        if (isDndRow(view)) {
            return view.isShown() && (view.getWidth() > 0 || allowEmptyRow)
                    && view.getHeight() > 0 ? view : null;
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
            removeFloatingLabel();
            floatingLabel = new ReduceLockPillView(getContext(), null);
            floatingLabel.setPivotX(0f);
            floatingLabel.setPivotY(0f);
            floatingLabel.setOnClickListener(v -> performClick());
            host.addView(floatingLabel, getWidth(), getHeight());
        }
        if (!hasShownPos || scaleX != 1f || scaleY != 1f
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
        if (floatingLabel != null && floatingLabel.getParent() instanceof ViewGroup parent) {
            parent.removeView(floatingLabel);
        }
        floatingLabel = null;
        hasShownPos = false; // next appearance lands on its target at once, no cross-scene slide
        setSeatCollapsed(false);
        clearRowShift(); // pill gone: the official row returns to Xiaomi's own seat
    }

    /**
     * Cancels the user-approved row slide (zenSeat branch) on the tracked row and the
     * cached fallback instance alike. Only ever touches the row's own translationX, never
     * the trio children.
     */
    private void clearRowShift() {
        islands.clearLift();
        if (shiftedRow != null && shiftedRow.getTranslationX() != 0f) {
            shiftedRow.setTranslationX(0f);
        }
        shiftedRow = null;
        View cached = dndSlotRow;
        if (cached != null && cached.getTranslationX() != 0f) cached.setTranslationX(0f);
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
