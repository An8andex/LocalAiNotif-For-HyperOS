package io.github.an8andex.hyperdigest;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ValueAnimator;
import android.content.Context;
import android.content.res.Configuration;
import android.graphics.Canvas;
import android.graphics.Rect;
import android.graphics.Typeface;
import android.os.Bundle;
import android.os.SystemClock;
import android.service.notification.StatusBarNotification;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.TextUtils;
import android.util.Log;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewParent;
import android.view.ViewTreeObserver;
import android.view.animation.PathInterpolator;
import android.widget.TextView;

import java.lang.ref.WeakReference;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.WeakHashMap;
import java.util.function.Consumer;
import java.util.regex.Pattern;

import static io.github.an8andex.hyperdigest.SystemUiPrioritySection.requireField;
import static io.github.an8andex.hyperdigest.SystemUiPrioritySection.requireMethod;

/**
 * Renders the Nebula Aurora AI summary presentation over collapsed notification group slots inside
 * NotificationChildrenContainer, dynamically adapting the collapsed card height to fit the full
 * summary text without truncation while keeping native card surfaces, icons, clipping, and
 * priority frames seamlessly aligned:
 * <ul>
 *   <li><b>Thinking Scanlight</b>: While local LLM inference is actively running ({@code inFlight}),
 *       original single-line notifications remain 100% readable while a softly feathered, 14-degree
 *       tilted Nebula Aurora scanlight wave glides over the text slot (after a 250ms debounce).</li>
 *   <li><b>Wave Wash Reveal (~720ms)</b>: When a new or updated summary arrives, a soft Nebula
 *       light wave sweeps across the text zone—smoothly dissolving the raw lines underneath while
 *       illuminating and uncovering the new AI summary behind the wavefront.</li>
 *   <li><b>Frameless Nebula Prefix &amp; Cool-Tinted Ink</b>: Inline self-drawn dual 4-point
 *       Nebula sparkles + gradient SemiBold "AI 摘要" + 0.8dp fading vertical hairline, followed
 *       by ~16% Nebula-tinted high-contrast body text auto-calibrated for dark/lockscreen vs light
 *       shade cards.</li>
 *   <li><b>Revisit Micro-Glint (~550ms)</b>: When an already-revealed summary re-enters visibility
 *       after screen-off or shade close, a subtle sheen sweeps across the inline emblem only.</li>
 *   <li><b>Group transitions</b>: Native notification content handles expansion, collapse, and
 *       drag. The summary resumes once the group has settled in its collapsed state.</li>
 * </ul>
 *
 * 本机核对(OS 4.0.3.0 / Android 17,2026-11-23):全部反射符号命中;
 * ExpandableNotificationRow.setIsSummaryWithChildren 在本机不存在(hookRow 循环按名过滤,天然跳过);
 * NotificationEntry.mSbn 实际类型为 MIUI ExpandedNotification,继承 StatusBarNotification,cast 安全。
 */
final class SystemUiGroupText {
    private static final String TAG = "LocalAiNotif";
    /** Collapsed group summaries grow up to this many lines before falling back to ellipsis. */
    static final int MAX_ADAPTIVE_LINES = 9;
    private static final Pattern GROUP_PREFIX_PATTERN =
            Pattern.compile("^.+?\\s+\\d+\\s*条(?:新)?通知\\s*[:：]\\s*");
    private static final int MAX_REVEALED_CACHE = 64;
    private static final long REVISIT_HIDDEN_DEBOUNCE_MS = 450L;
    private static final long REVISIT_GLINT_COOLDOWN_MS = 1200L;

    private final ModuleMain module;
    private final Class<?> rowClass;
    private final Method getEntry;
    private final Method getChildren;
    private final Method getParent;
    private final Method getChildrenContainer;
    private final Method getSingleLine;
    private final Method shouldShowPublic;
    private final Method isGroupExpanded;
    private final Method isGroupExpansionChanging;
    private final Method notifyHeightChanged;
    private final Method setMeasuredDimensionMethod;
    private final Method showingAsLowPriority;
    private final Method isBundle;
    private final Method getCollapsedHeaderMargin;
    private final Method getMaxAllowedVisibleChildren;
    private final Method getHybridTextView;
    private final Method showMiuiStyle;
    private final Field sbnField;
    private final Field showingPublic;
    private final Field containingRow;
    private final Field attachedChildrenField;
    private final Field childrenExpandedField;
    private final Field userSwipingField;
    private final Field childPaddingField;
    private final Field headerTranslationField;
    private final Field minSingleLineHeightField;
    private final Field collapsedBottomPaddingField;
    private final Field realHeightField;
    private final Field overflowNumberField;
    private final Field injectorField;
    private final Field overflowMarginEndField;
    private final Field miuiAppIconSizeField;

    private final WeakHashMap<ViewGroup, WeakReference<OverlayState>> overlays = new WeakHashMap<>();
    private final Set<View> hiddenHybrids = Collections.newSetFromMap(new WeakHashMap<>());
    private Set<ViewGroup> checkedAfterReload;
    private volatile boolean disposed;
    private final Runnable glowStyleListener = this::onGlowStyleChanged;
    private final Map<String, String> revealedSummaries = new LinkedHashMap<>(32, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<String, String> eldest) {
            return size() > MAX_REVEALED_CACHE;
        }
    };

    private enum Mode {
        NONE,
        THINKING,
        SUMMARY
    }

    private record GroupState(Mode mode, String groupKey, String versionFp, String summaryText, String deviceName) {
        static final GroupState NONE = new GroupState(Mode.NONE, null, null, null, null);
    }

    private static volatile SystemUiGroupText sInstance;

    static void install(ModuleMain module, ClassLoader loader) {
        try {
            sInstance = new SystemUiGroupText(module, loader);
            DiagnosticLog.xposed(module, Log.INFO, TAG, "Hooked merged group summary view (Nebula Aurora)");
        } catch (Exception e) {
            DiagnosticLog.xposed(module, Log.ERROR, TAG, "Failed to hook merged group summary view", e);
        }
    }

    static Object captureHotReloadState() {
        SystemUiGroupText inst = sInstance;
        if (inst == null) return null;
        return new Object[]{
                new LinkedHashMap<>(inst.revealedSummaries),
                new ArrayList<>(inst.overlays.keySet())
        };
    }

    static void onHotReloading() {
        SystemUiGroupText inst = sInstance;
        sInstance = null;
        if (inst == null) return;
        inst.disposed = true;
        ModuleMain.runOnMainSync(inst::teardownOnMain);
    }

    static void restoreAfterHotReload(Object state) {
        SystemUiGroupText inst = sInstance;
        if (inst == null || inst.disposed) return;
        // Older snapshots omit containers. Inspect each live container on its first bind only.
        inst.checkedAfterReload = Collections.newSetFromMap(new WeakHashMap<>());
        for (Object item : ModuleMain.restoreRevealCache(state, inst.revealedSummaries)) {
            if (!(item instanceof ViewGroup container)) continue;
            try {
                Object parent = inst.containingRow.get(container);
                if (parent == null || inst.getChildrenContainer.invoke(parent) != container) continue;
                inst.update(parent, false);
                container.requestLayout();
                container.invalidate();
            } catch (Exception e) {
                DiagnosticLog.w(TAG, "Failed to restore group summary after hot reload", e);
            }
        }
    }

    private void teardownOnMain() {
        for (ViewGroup container : new ArrayList<>(overlays.keySet())) {
            OverlayState state = overlayFor(container);
            if (state == null) continue;
            try {
                state.view.resetAllVisuals();
                state.view.setVisibility(View.GONE);
                container.removeView(state.view);
            } catch (Exception e) {
                DiagnosticLog.w(TAG, "Failed to detach group summary", e);
            }
        }
        overlays.clear();
        for (View hybrid : new ArrayList<>(hiddenHybrids)) {
            try {
                restoreSingleLine(hybrid);
            } catch (Exception e) {
                DiagnosticLog.w(TAG, "Failed to restore original notification line", e);
            }
        }
        hiddenHybrids.clear();
    }

    private static void removeStaleOverlays(ViewGroup container) {
        // Each reload uses a new class loader. Detaching the old view also unregisters
        // its pre-draw listener and cancels its animations in onDetachedFromWindow.
        for (int i = container.getChildCount() - 1; i >= 0; i--) {
            View child = container.getChildAt(i);
            if (child != null && !(child instanceof NebulaSummaryView)
                    && NebulaSummaryView.class.getName().equals(child.getClass().getName())) {
                child.setVisibility(View.GONE);
                container.removeViewAt(i);
            }
        }
    }

    private SystemUiGroupText(ModuleMain module, ClassLoader loader) throws Exception {
        this.module = module;
        rowClass = loader.loadClass("com.android.systemui.statusbar.notification.row.ExpandableNotificationRow");
        Class<?> containerClass = loader.loadClass(
                "com.android.systemui.statusbar.notification.stack.NotificationChildrenContainer");
        Class<?> hybridClass = loader.loadClass(
                "com.android.systemui.statusbar.notification.row.HybridNotificationView");
        Class<?> entryClass = loader.loadClass(
                "com.android.systemui.statusbar.notification.collection.NotificationEntry");

        getEntry = requireMethod(rowClass, "getEntry");
        getChildren = requireMethod(rowClass, "getAttachedChildren");
        getParent = requireMethod(rowClass, "getNotificationParent");
        getChildrenContainer = requireMethod(rowClass, "getChildrenContainer");
        getSingleLine = requireMethod(rowClass, "getSingleLineView");
        shouldShowPublic = requireMethod(rowClass, "shouldShowPublic");
        showingPublic = ModuleMain.findField(rowClass, "mShowingPublic");
        isGroupExpanded = ModuleMain.findMethod(rowClass, "isGroupExpanded");
        isGroupExpansionChanging = ModuleMain.findMethod(rowClass, "isGroupExpansionChanging");
        notifyHeightChanged = ModuleMain.findMethod(rowClass, "notifyHeightChanged", String.class, boolean.class);
        setMeasuredDimensionMethod = ModuleMain.findMethod(View.class, "setMeasuredDimension", int.class, int.class);
        sbnField = requireField(entryClass, "mSbn");

        containingRow = requireField(containerClass, "mContainingNotification");
        attachedChildrenField = ModuleMain.findField(containerClass, "mAttachedChildren");
        childrenExpandedField = ModuleMain.findField(containerClass, "mChildrenExpanded");
        userSwipingField = ModuleMain.findField(containerClass, "mIsUserSwipingToExpandRow");
        childPaddingField = requireField(containerClass, "mChildPadding");
        headerTranslationField = requireField(containerClass, "mCurrentHeaderTranslation");
        minSingleLineHeightField = requireField(containerClass, "mMinSingleLineHeight");
        collapsedBottomPaddingField = ModuleMain.findField(containerClass, "mCollapsedBottomPadding");
        realHeightField = ModuleMain.findField(containerClass, "mRealHeight");
        overflowNumberField = requireField(containerClass, "mOverflowNumber");
        injectorField = ModuleMain.findField(containerClass, "mInjector");
        Field marginEnd = null;
        Field appIconSize = null;
        if (injectorField != null) {
            Class<?> injectorType = injectorField.getType();
            marginEnd = ModuleMain.findField(injectorType, "mOverflowNumberMarginEnd");
            appIconSize = ModuleMain.findField(injectorType, "mMiuiAppIconSize");
        }
        overflowMarginEndField = marginEnd;
        miuiAppIconSizeField = appIconSize;

        showingAsLowPriority = requireMethod(containerClass, "showingAsLowPriority");
        isBundle = ModuleMain.findMethod(containerClass, "isBundle");
        getCollapsedHeaderMargin = requireMethod(containerClass, "getCollapsedHeaderMargin");
        getMaxAllowedVisibleChildren = requireMethod(
                containerClass, "getMaxAllowedVisibleChildren", boolean.class);

        getHybridTextView = requireMethod(hybridClass, "getTextView");

        Method miuiStyleMethod = null;
        try {
            Class<?> helper = loader.loadClass("com.miui.systemui.notification.NotificationSettingsHelper");
            miuiStyleMethod = ModuleMain.findMethod(helper, "showMiuiStyle");
        } catch (Throwable ignored) {}
        showMiuiStyle = miuiStyleMethod;

        hookHybridView(hybridClass);
        hookContainer(containerClass);
        hookContainerHeight(containerClass);
        hookRow(rowClass);
        GlowStyle.addListener(glowStyleListener);
    }

    private void onGlowStyleChanged() {
        if (disposed) return;
        boolean xiaoAi = GlowStyle.isXiaoAi();
        List<ViewGroup> snapshot = new ArrayList<>(overlays.keySet());
        for (ViewGroup container : snapshot) {
            OverlayState state = overlayFor(container);
            if (state == null) continue;
            state.view.setGlowStyle(xiaoAi);
            if (state.mode == Mode.NONE) continue;
            try {
                Object parent = containingRow.get(container);
                if (parent != null) {
                    update(parent, false);
                    if (state.mode == Mode.SUMMARY && container.isShown()
                            && state.view.getVisibility() == View.VISIBLE && !state.view.isRevealing()) {
                        state.view.startBadgeGlint(550L, 0.78f);
                    }
                }
            } catch (Throwable e) {
                DiagnosticLog.xposed(module, Log.WARN, TAG, "Failed to live-refresh group summary glow style", e);
            }
        }
    }

    private void hookHybridView(Class<?> hybridClass) {
        for (Method method : hybridClass.getDeclaredMethods()) {
            if (!method.getName().equals("bind")) continue;
            method.setAccessible(true);
            module.hook(method).intercept(chain -> {
                Object result = chain.proceed();
                try {
                    Object row = findRow((View) chain.getThisObject());
                    if (row == null) return result;
                    Object parent = getParent.invoke(row);
                    if (parent != null) update(parent, false);
                } catch (Exception e) {
                    DiagnosticLog.xposed(module, Log.ERROR, TAG, "Failed to refresh bound group summary", e);
                }
                return result;
            });
        }
    }

    private void hookContainer(Class<?> containerClass) {
        for (Method method : containerClass.getDeclaredMethods()) {
            String name = method.getName();
            if (!name.equals("onMeasure") && !name.equals("onLayout")
                    && !name.equals("updateState") && !name.equals("onNotificationUpdated")
                    && !name.equals("updateChildrenAppearance") && !name.equals("removeNotification")
                    && !name.equals("onConfigurationChanged")) continue;
            method.setAccessible(true);
            module.hook(method).intercept(chain -> {
                if (name.equals("onMeasure")) {
                    try {
                        ViewGroup container = (ViewGroup) chain.getThisObject();
                        OverlayState preState = overlayFor(container);
                        if (preState != null && preState.mode == Mode.SUMMARY && preState.showingCollapsedContent) {
                            int preWidth = View.MeasureSpec.getSize((Integer) chain.getArg(0));
                            if (preWidth > 0 && (preState.adaptiveHeight <= 0
                                    || preState.measuredWidth != preWidth
                                    || preState.measuredTextVersion != preState.textVersion)) {
                                measureOverlay(container, preState, preWidth, false, true);
                            }
                        }
                    } catch (Exception e) {
                        DiagnosticLog.xposed(module, Log.ERROR, TAG, "Failed pre-measuring adaptive summary height", e);
                    }
                }
                Object result = chain.proceed();
                try {
                    ViewGroup container = (ViewGroup) chain.getThisObject();
                    switch (name) {
                        case "onMeasure" -> {
                            OverlayState state = overlayFor(container);
                            if (state != null && state.showingCollapsedContent) {
                                int widthSpec = (Integer) chain.getArg(0);
                                int heightSpec = (Integer) chain.getArg(1);
                                int width = View.MeasureSpec.getSize(widthSpec);
                                measureOverlay(container, state, width, false, true);
                                ensureContainerMeasuredHeight(container, state, heightSpec);
                            }
                        }
                        case "onLayout" -> {
                            OverlayState state = overlayFor(container);
                            if (state != null && state.showingCollapsedContent) {
                                int width = (Integer) chain.getArg(3) - (Integer) chain.getArg(1);
                                measureOverlay(container, state, width, true, true);
                            }
                        }
                        case "removeNotification" -> {
                            Object removed = chain.getArg(0);
                            if (removed != null) restoreSingleLine((View) getSingleLine.invoke(removed));
                            update(containingRow.get(container), false);
                        }
                        default -> update(containingRow.get(container), false);
                    }
                } catch (Exception e) {
                    DiagnosticLog.xposed(module, Log.ERROR, TAG, "Failed in container hook: " + name, e);
                }
                return result;
            });
        }
    }

    private void hookContainerHeight(Class<?> containerClass) {
        for (Method method : containerClass.getDeclaredMethods()) {
            String name = method.getName();
            if (method.getParameterCount() != 0) continue;
            boolean intrinsic = name.equals("getIntrinsicHeight");
            boolean collapsedNoHeader = name.equals("getCollapsedHeightWithoutHeader");
            if (!intrinsic && !collapsedNoHeader
                    && !name.equals("getCollapsedHeight")
                    && !name.equals("getMinHeight")) continue;
            method.setAccessible(true);
            module.hook(method).intercept(chain -> {
                ViewGroup container = (ViewGroup) chain.getThisObject();
                OverlayState state = overlayFor(container);
                if (state == null || state.mode != Mode.SUMMARY || state.adaptiveHeight <= 0) {
                    return chain.proceed();
                }
                try {
                    if (intrinsic) {
                        if (childrenExpandedField != null && childrenExpandedField.getBoolean(container)) {
                            return chain.proceed();
                        }
                        if (userSwipingField != null && userSwipingField.getBoolean(container)) {
                            return chain.proceed();
                        }
                    }
                    if (!canUseAdaptiveCollapsedHeight(container)) {
                        return chain.proceed();
                    }
                    if (collapsedNoHeader) {
                        return Math.max(1, state.adaptiveHeight - headerTranslationField.getInt(container));
                    }
                    return state.adaptiveHeight;
                } catch (Exception e) {
                    DiagnosticLog.xposed(module, Log.ERROR, TAG, "Failed in adaptive height hook: " + name, e);
                    return chain.proceed();
                }
            });
        }
    }

    private boolean canUseAdaptiveCollapsedHeight(ViewGroup container) throws Exception {
        if ((Boolean) showingAsLowPriority.invoke(container)) return false;
        if (isBundle != null && (Boolean) isBundle.invoke(container)) return false;
        if (attachedChildrenField != null
                && attachedChildrenField.get(container) instanceof List<?> list && list.size() < 2) {
            return false;
        }
        Object parent = containingRow.get(container);
        return parent != null && !needsPublicView(parent);
    }

    private void hookRow(Class<?> rowClass) {
        for (Method method : rowClass.getDeclaredMethods()) {
            String name = method.getName();
            if (!name.equals("addChildNotification") && !name.equals("onNotificationUpdated")
                    && !name.equals("setHideSensitive") && !name.equals("setHideSensitiveForIntrinsicHeight")
                    && !name.equals("setSensitive")
                    && !name.equals("setIsSummaryWithChildren")
                    && !name.equals("onExpansionChanged")) continue;
            method.setAccessible(true);
            module.hook(method).intercept(chain -> {
                Object result = chain.proceed();
                try {
                    Object row = chain.getThisObject();
                    Object parent = getParent.invoke(row);
                    update(parent == null ? row : parent, false);
                } catch (Exception e) {
                    DiagnosticLog.xposed(module, Log.ERROR, TAG, "Failed to refresh group summary row state", e);
                }
                return result;
            });
        }
    }

    private Object findRow(View view) {
        ViewParent parent = view.getParent();
        while (parent != null) {
            if (rowClass.isInstance(parent)) return parent;
            parent = parent.getParent();
        }
        return null;
    }

    private StatusBarNotification sbn(Object row) throws Exception {
        Object entry = getEntry.invoke(row);
        return entry == null ? null : (StatusBarNotification) sbnField.get(entry);
    }

    private int maxCollapsedSlots(ViewGroup container) throws Exception {
        return Math.max(2, (Integer) getMaxAllowedVisibleChildren.invoke(container, true));
    }

    private boolean needsPublicView(Object row) throws ReflectiveOperationException {
        return (Boolean) shouldShowPublic.invoke(row)
                || (showingPublic != null && showingPublic.getBoolean(row));
    }

    private boolean needsPublicView(Object parent, List<?> children) throws ReflectiveOperationException {
        if (needsPublicView(parent)) return true;
        for (Object child : children) {
            if (needsPublicView(child)) return true;
        }
        return false;
    }

    private GroupState resolveState(ViewGroup container, Object parent, List<?> children,
            OverlayState overlay) throws Exception {
        if (container == null || parent == null || children == null || children.size() < 2) {
            return GroupState.NONE;
        }
        if ((Boolean) showingAsLowPriority.invoke(container)) return GroupState.NONE;
        if (isBundle != null && (Boolean) isBundle.invoke(container)) return GroupState.NONE;
        StatusBarNotification summary = sbn(parent);
        if (summary == null) return GroupState.NONE;

        Bundle extras = summary.getNotification().extras;
        String summaryText = extras.getString(GroupSummaryData.SUMMARY);
        String summaryFp = extras.getString(GroupSummaryData.FINGERPRINT);
        String thinkingFp = extras.getString(GroupSummaryData.SUMMARIZING_FP);
        boolean hasSummaryCandidate = summaryText != null && !summaryText.isBlank() && summaryFp != null;
        boolean hasThinkingCandidate = thinkingFp != null && !thinkingFp.isBlank();
        if (!hasSummaryCandidate && !hasThinkingCandidate) return GroupState.NONE;
        if (needsPublicView(parent)) return GroupState.NONE;

        boolean priorityGroup = PriorityNotification.isGroupSummary(summary);
        GroupSummaryData.SummarySource source = new GroupSummaryData.SummarySource(summary);
        ArrayList<StatusBarNotification> active = overlay == null
                ? new ArrayList<>(children.size()) : overlay.versionChildren;
        if (active.size() != children.size()) {
            active.clear();
            if (overlay != null) overlay.versionFingerprint = null;
        }
        for (int index = 0; index < children.size(); index++) {
            Object child = children.get(index);
            if (needsPublicView(child)) return GroupState.NONE;
            StatusBarNotification notification = sbn(child);
            if (notification == null || !summary.getGroupKey().equals(notification.getGroupKey())
                    || !source.accepts(notification)) {
                return GroupState.NONE;
            }
            if (priorityGroup && !PriorityNotification.isMarked(notification)) return GroupState.NONE;
            if (index == active.size()) {
                active.add(notification);
            } else if (active.get(index) != notification) {
                active.set(index, notification);
                overlay.versionFingerprint = null;
            }
        }
        String currentFp = overlay != null ? overlay.versionFingerprint : null;
        if (currentFp == null) {
            currentFp = GroupSummaryData.versionFingerprint(active);
            if (overlay != null) overlay.versionFingerprint = currentFp;
        }
        if (hasSummaryCandidate && currentFp.equals(summaryFp)) {
            return new GroupState(Mode.SUMMARY, summary.getGroupKey(), currentFp, summaryText, source.deviceName());
        }
        if (hasThinkingCandidate && currentFp.equals(thinkingFp)) {
            return new GroupState(Mode.THINKING, summary.getGroupKey(), currentFp, null, null);
        }
        return GroupState.NONE;
    }

    private boolean isGroupStablyCollapsed(ViewGroup container, Object parent)
            throws ReflectiveOperationException {
        return (childrenExpandedField == null || !childrenExpandedField.getBoolean(container))
                && (isGroupExpanded == null || !Boolean.TRUE.equals(isGroupExpanded.invoke(parent)))
                && (isGroupExpansionChanging == null
                        || !Boolean.TRUE.equals(isGroupExpansionChanging.invoke(parent)))
                && (userSwipingField == null || !userSwipingField.getBoolean(container));
    }

    private boolean canShowCollapsedContent(ViewGroup container, Object parent, View hybrid)
            throws ReflectiveOperationException {
        return hybrid != null && hybrid.getVisibility() == View.VISIBLE
                && isGroupStablyCollapsed(container, parent);
    }

    private void update(Object parent, boolean deferHeightNotify) throws Exception {
        if (disposed) return;
        if (parent == null) {
            logStateOnce("update-skip", "parent=null");
            return;
        }
        ViewGroup container = (ViewGroup) getChildrenContainer.invoke(parent);
        if (container == null && hiddenHybrids.isEmpty()) return;
        List<?> children = (List<?>) getChildren.invoke(parent);
        logStateOnce("update", "children=" + (children == null ? -1 : children.size())
                + " container=" + (container == null ? "null" : container.getWidth() + "x" + container.getHeight()));
        if (container == null) {
            if (children != null) {
                for (Object child : children) restoreSingleLine((View) getSingleLine.invoke(child));
            }
            return;
        }

        if (checkedAfterReload != null && checkedAfterReload.add(container)) {
            removeStaleOverlays(container);
        }
        OverlayState state = overlayFor(container);
        GroupState resolved = resolveState(container, parent, children, state);
        logStateOnce("resolve", "mode=" + resolved.mode + " text=" + (resolved.summaryText != null));
        if (resolved.mode == Mode.NONE) {
            clearOverlay(container, parent, state, children, deferHeightNotify);
            return;
        }

        View hybrid0 = (View) getSingleLine.invoke(children.get(0));
        if (state == null) {
            if (hybrid0 == null) return;
            state = createOverlay(container);
        }

        boolean returningToSummary = state.mode == Mode.SUMMARY && !state.showingCollapsedContent
                && state.rawText != null;
        state.mode = resolved.mode;
        if (resolved.mode != Mode.SUMMARY) state.rim.clear();
        state.showingCollapsedContent = canShowCollapsedContent(container, parent, hybrid0);
        if (!state.showingCollapsedContent) {
            // Give the original lines back to SystemUI before it draws the transition.
            state.view.setVisibility(View.INVISIBLE);
            state.view.cancelTransientVisuals();
            for (Object child : children) restoreSingleLine((View) getSingleLine.invoke(child));
            return;
        }

        state.activeSlots = Math.min(children.size(), maxCollapsedSlots(container));
        if (resolved.mode == Mode.THINKING) {
            // Keep original single-line notifications completely readable underneath the scan wave.
            for (int i = 0; i < children.size(); i++) {
                restoreSingleLine((View) getSingleLine.invoke(children.get(i)));
            }
            state.rawText = null;
            state.deviceName = null;
            if (state.view.length() != 0) state.view.setText(null);
            if (state.view.getContentDescription() != null) state.view.setContentDescription(null);
            syncAdaptiveHeight(container, parent, state, 0, deferHeightNotify);

            TextView refText = (TextView) getHybridTextView.invoke(hybrid0);
            boolean darkSurface = NebulaSummaryVisuals.isDarkSurface(container, refText);
            state.view.setGlowStyle(GlowStyle.isXiaoAi());
            state.view.enterThinkingMode(darkSurface, container.isShown());
            state.view.setVisibility(View.VISIBLE);
            layoutOrRequest(container, state, deferHeightNotify);
            return;
        }

        // Mode.SUMMARY
        String revealToken = resolved.versionFp + "#" + resolved.summaryText.hashCode();
        boolean isFreshReveal = !revealToken.equals(revealedSummaries.get(resolved.groupKey));
        revealedSummaries.put(resolved.groupKey, revealToken);

        boolean animatorsEnabled = ValueAnimator.areAnimatorsEnabled();
        boolean canAnimateWash = isFreshReveal
                && container.isShown()
                && animatorsEnabled;
        if (canAnimateWash) {
            state.pendingWashToken = null;
        } else if (isFreshReveal && animatorsEnabled) {
            // Shade closed, mid-animation, or the card is not on screen yet: keep the reveal
            // pending so the summary still lights up the first time it is actually seen.
            state.pendingWashToken = revealToken;
        } else if (!isFreshReveal) {
            state.pendingWashToken = null;
        }

        syncStyleAndText(container, state, hybrid0, resolved, MAX_ADAPTIVE_LINES);

        if ((isFreshReveal || returningToSummary) && container.isShown() && animatorsEnabled) {
            state.view.startReveal(!isFreshReveal);
        } else if (!state.view.isRevealing() || isFreshReveal) {
            if (isFreshReveal && !container.isShown()) {
                state.wasVisibleOnScreen = false;
                state.lastHiddenUptimeMs = SystemClock.uptimeMillis() - REVISIT_HIDDEN_DEBOUNCE_MS;
            }
            state.view.enterSteadySummaryMode();
        }

        syncSummaryLines(state, children, hybrid0);
        for (int index = state.activeSlots; index < children.size(); index++) {
            restoreSingleLine((View) getSingleLine.invoke(children.get(index)));
        }
        state.view.setVisibility(View.VISIBLE);
        layoutOrRequest(container, state, deferHeightNotify);
    }

    private void layoutOrRequest(ViewGroup container, OverlayState state, boolean deferHeightNotify)
            throws Exception {
        if (container.getWidth() > 0) {
            measureOverlay(container, state, container.getWidth(), true, deferHeightNotify);
            return;
        }
        if (state.mode == Mode.SUMMARY) {
            int fallbackWidth = resolveFallbackWidth(container, containingRow.get(container));
            if (fallbackWidth > 0) {
                measureOverlay(container, state, fallbackWidth, false, deferHeightNotify);
            }
        }
        container.requestLayout();
    }

    private static int resolveFallbackWidth(ViewGroup container, Object parent) {
        int w = container.getMeasuredWidth();
        if (w > 0) return w;
        if (parent instanceof View parentView) {
            w = parentView.getWidth();
            if (w > 0) return w;
            w = parentView.getMeasuredWidth();
            if (w > 0) return w;
            if (parentView.getParent() instanceof View stackView) {
                int stackW = stackView.getWidth()
                        - stackView.getPaddingLeft() - stackView.getPaddingRight();
                if (stackW > 0) return stackW;
            }
        }
        return 0;
    }

    /**
     * Computes {@code child}'s top offset inside {@code ancestor} using unscaled local view
     * hierarchy coordinates (immune to parent row {@code scaleY} / {@code extScaleY} during
     * HyperOS panel pull-down animations).
     */
    private static int localTopInAncestor(View child, ViewGroup ancestor) {
        if (child == null || ancestor == null) return -1;
        float y = 0f;
        View current = child;
        while (current != null && current != ancestor) {
            y += current.getTop() + current.getTranslationY();
            ViewParent vp = current.getParent();
            if (!(vp instanceof View parentView)) return -1;
            current = parentView;
        }
        return current == ancestor ? Math.round(y) : -1;
    }

    private void syncSummaryLines(OverlayState state, List<?> children, View first)
            throws ReflectiveOperationException {
        float alpha = state.view.originalLineAlpha();
        int slots = Math.min(state.activeSlots, children.size());
        for (int index = 0; index < slots; index++) {
            View hybrid = index == 0 ? first : (View) getSingleLine.invoke(children.get(index));
            setSingleLineAlpha(hybrid, alpha);
        }
    }

    private void clearOverlay(ViewGroup container, Object parent, OverlayState state,
            List<?> children, boolean deferHeightNotify) throws ReflectiveOperationException {
        if (state != null) state.rim.clear();
        if (state != null && (state.mode != Mode.NONE || state.rawText != null || state.adaptiveHeight != 0)) {
            state.mode = Mode.NONE;
            state.showingCollapsedContent = false;
            state.rawText = null;
            state.deviceName = null;
            state.activeSlots = 0;
            state.measuredWidth = 0;
            state.measuredTextHeight = 0;
            state.wasVisibleOnScreen = false;
            state.view.resetAllVisuals();
            state.view.setVisibility(View.GONE);
            state.view.setText(null);
            state.view.setContentDescription(null);
            state.versionChildren.clear();
            state.versionFingerprint = null;
            syncAdaptiveHeight(container, parent, state, 0, deferHeightNotify);
        }
        if (children != null && !hiddenHybrids.isEmpty()) {
            for (Object child : children) restoreSingleLine((View) getSingleLine.invoke(child));
        }
    }

    private OverlayState overlayFor(ViewGroup container) {
        WeakReference<OverlayState> reference = overlays.get(container);
        OverlayState state = reference == null ? null : reference.get();
        return state != null && state.view.getParent() == container ? state : null;
    }

    private OverlayState createOverlay(ViewGroup container) {
        GlowStyle.initInSystemUi(container.getContext());
        NebulaSummaryView view = new NebulaSummaryView(container.getContext());
        view.setClickable(false);
        view.setLongClickable(false);
        view.setFocusable(false);
        view.setSingleLine(false);
        view.setEllipsize(TextUtils.TruncateAt.END);
        view.setGravity(Gravity.CENTER_VERTICAL | Gravity.START);
        view.setTextDirection(View.TEXT_DIRECTION_LOCALE);
        float density = container.getResources().getDisplayMetrics().density;
        view.setLineSpacing(Math.round(2.4f * density), 1f);
        view.setVisibility(View.GONE);
        overlays.put(container, new WeakReference<>(view.state));
        container.addView(view);
        return view.state;
    }

    private void beforeOverlayDraw(ViewGroup container, OverlayState state) {
        if (disposed || state.mode == Mode.NONE || state != overlayFor(container)) return;
        Object parent = null;
        List<?> children = null;
        boolean canDraw = false;
        try {
            parent = containingRow.get(container);
            if (parent != null) {
                children = (List<?>) getChildren.invoke(parent);
                canDraw = children != null && children.size() >= 2 && !needsPublicView(parent, children);
            }
        } catch (Exception e) {
            DiagnosticLog.xposed(module, Log.ERROR, TAG, "Failed to check group summary privacy on pre-draw", e);
        }
        try {
            if (!canDraw) {
                clearOverlay(container, parent, state, children, true);
                return;
            }
            View hybrid = (View) getSingleLine.invoke(children.get(0));
            boolean show = canShowCollapsedContent(container, parent, hybrid);
            if (show != state.showingCollapsedContent) {
                update(parent, true);
            } else if (show && container.getWidth() > 0) {
                if (state.mode == Mode.SUMMARY) syncSummaryLines(state, children, hybrid);
                measureOverlay(container, state, container.getWidth(), true, true);
                maybePlayPendingWash(container, state);
                if (state.mode == Mode.SUMMARY) syncSummaryLines(state, children, hybrid);
                logSummaryLayoutOnce(container, state);
                state.rim.update(parent instanceof View row ? row : null,
                        state.mode == Mode.SUMMARY && state.view.isShown()
                                && state.view.getAlpha() > 0.02f, state.darkSurface);
            } else {
                state.rim.clear();
            }
            syncRevisitVisibility(container, state);
        } catch (Exception e) {
            state.rim.clear();
            DiagnosticLog.xposed(module, Log.ERROR, TAG, "Failed to update group summary on pre-draw", e);
        }
    }

    private void syncRevisitVisibility(ViewGroup container, OverlayState state) {
        boolean visibleNow = state.showingCollapsedContent && container.isShown();
        if (state.mode == Mode.THINKING) {
            state.view.setThinkingVisible(visibleNow);
            state.wasVisibleOnScreen = visibleNow;
            return;
        }
        if (state.mode != Mode.SUMMARY) return;

        if (!visibleNow) {
            if (state.wasVisibleOnScreen) {
                state.wasVisibleOnScreen = false;
                state.lastHiddenUptimeMs = SystemClock.uptimeMillis();
            }
            if (!container.isShown()) {
                state.view.cancelTransientVisuals();
            }
            return;
        }

        if (!state.wasVisibleOnScreen) {
            state.wasVisibleOnScreen = true;
            long now = SystemClock.uptimeMillis();
            boolean wasHiddenLongEnough = state.lastHiddenUptimeMs > 0L
                    && (now - state.lastHiddenUptimeMs) >= REVISIT_HIDDEN_DEBOUNCE_MS;
            boolean outsideCooldown = (now - state.lastRevisitGlintMs) >= REVISIT_GLINT_COOLDOWN_MS;
            if (wasHiddenLongEnough && outsideCooldown && !state.view.isRevealing()) {
                state.lastRevisitGlintMs = now;
                state.view.startBadgeGlint(550L, 0.72f);
            }
        }
    }

    /**
     * Plays the Wave Wash reveal for a summary that finished while the shade was closed or the
     * card was still off screen. HyperOS 4.0.8 can deliver the group summary before the first
     * visible layout pass, which previously left the card permanently in steady mode.
     */
    private void maybePlayPendingWash(ViewGroup container, OverlayState state) {
        if (state.pendingWashToken == null || state.mode != Mode.SUMMARY) return;
        if (state.view.isRevealing()) return;
        if (!container.isShown() || !state.view.isShown() || state.view.getAlpha() < 0.25f) return;
        if (!state.view.isAttachedToWindow()) return;
        state.pendingWashToken = null;
        state.view.startReveal(false);
    }

    private static final java.util.Map<String, Integer> STATE_LOG_SEEN = new java.util.concurrent.ConcurrentHashMap<>();
    private static final java.util.Map<String, Integer> STATE_LOG_COUNT = new java.util.concurrent.ConcurrentHashMap<>();

    /** Logs a decision point once per distinct key (max 3 times) so exports stay readable. */
    private static void logStateOnce(String key, String detail) {
        int seen = STATE_LOG_COUNT.merge(key, 1, Integer::sum);
        if (seen > 3) return;
        String last = key + "=" + detail;
        Integer previous = STATE_LOG_SEEN.put(key, detail.hashCode());
        if (previous != null && previous == detail.hashCode()) return;
        DiagnosticLog.i(TAG, "Group summary state[" + key + "#" + seen + "]: " + detail);
    }

    /** Emits one INFO line per rendered summary so field logs show the real layout numbers. */
    private void logSummaryLayoutOnce(ViewGroup container, OverlayState state) {
        if (state.mode != Mode.SUMMARY) return;
        if (state.lastLoggedTextVersion == state.textVersion) return;
        state.lastLoggedTextVersion = state.textVersion;
        DiagnosticLog.i(TAG, "Group summary layout: adaptiveH=" + state.adaptiveHeight
                + " textH=" + state.measuredTextHeight + " containerH=" + container.getHeight()
                + " containerW=" + container.getWidth() + " viewH=" + state.view.getHeight()
                + " lines=" + state.view.getLineCount() + " maxLines=" + state.view.getMaxLines()
                + " animators=" + ValueAnimator.areAnimatorsEnabled()
                + " pendingWash=" + (state.pendingWashToken != null));
    }

    private void syncStyleAndText(ViewGroup container, OverlayState state, View hybrid0,
            GroupState resolved, int maxLines) throws Exception {
        TextView refText = (TextView) getHybridTextView.invoke(hybrid0);
        boolean darkSurface = NebulaSummaryVisuals.isDarkSurface(container, refText);
        boolean xiaoAi = GlowStyle.isXiaoAi();
        int baseInk = refText != null ? refText.getCurrentTextColor()
                : (darkSurface ? 0xD9FFFFFF : 0xCC000000);
        int tintedInk = NebulaSummaryVisuals.tintSummaryBodyColor(baseInk, darkSurface, xiaoAi);

        boolean layoutSpecChanged = false;
        if (refText != null) {
            if (state.view.getTextSize() != refText.getTextSize()) {
                state.view.setTextSize(TypedValue.COMPLEX_UNIT_PX, refText.getTextSize());
                layoutSpecChanged = true;
            }
            if (state.view.getIncludeFontPadding() != refText.getIncludeFontPadding()) {
                state.view.setIncludeFontPadding(refText.getIncludeFontPadding());
                layoutSpecChanged = true;
            }
            Typeface tf = refText.getTypeface();
            Typeface upright = tf != null && tf.isItalic() ? Typeface.create(tf, Typeface.NORMAL) : tf;
            if (!Objects.equals(state.view.getTypeface(), upright)) {
                state.view.setTypeface(upright);
                layoutSpecChanged = true;
            }
        }
        if (state.view.getCurrentTextColor() != tintedInk) {
            state.view.setTextColor(tintedInk);
        }
        float density = container.getResources().getDisplayMetrics().density;
        state.view.setLineSpacing(Math.round(3.0f * density), 1f);
        if (state.view.getMaxLines() != maxLines) {
            state.view.setMaxLines(maxLines);
            layoutSpecChanged = true;
        }

        Configuration cfg = container.getResources().getConfiguration();
        float fontScale = cfg.fontScale;
        int nightMask = cfg.uiMode & Configuration.UI_MODE_NIGHT_MASK;
        float textSizePx = state.view.getTextSize();
        boolean labelChanged = state.view.badgeSpan.refreshLabel();
        boolean appearanceChanged = labelChanged || state.darkSurface != darkSurface
                || state.xiaoAiStyle != xiaoAi
                || state.fontScale != fontScale
                || state.nightMask != nightMask
                || Math.abs(state.textSizePx - textSizePx) > 0.5f;

        if (!resolved.summaryText.equals(state.rawText) || !Objects.equals(resolved.deviceName, state.deviceName)
                || appearanceChanged) {
            boolean metricChanged = labelChanged || state.fontScale != fontScale
                    || Math.abs(state.textSizePx - textSizePx) > 0.5f;
            state.rawText = resolved.summaryText;
            state.deviceName = resolved.deviceName;
            state.darkSurface = darkSurface;
            state.xiaoAiStyle = xiaoAi;
            state.fontScale = fontScale;
            state.nightMask = nightMask;
            state.textSizePx = textSizePx;
            if (metricChanged) state.collapsedTop = 0;
            state.view.setDarkSurface(darkSurface);
            state.view.setGlowStyle(xiaoAi);
            String displayText = formatForDisplay(resolved.summaryText, isMiuiStyle());
            if (resolved.deviceName != null) {
                displayText = Messages.FROM_DEVICE.get() + resolved.deviceName + " · " + displayText;
            }
            state.view.setText(state.view.buildSummarySpannable(displayText));
            state.view.setContentDescription(Messages.SUMMARY.describe(displayText));
            layoutSpecChanged = true;
        }
        if (layoutSpecChanged) {
            state.textVersion++;
        }
    }

    static String formatForDisplay(String summaryText, boolean miuiStyle) {
        if (summaryText == null) return "";
        String trimmed = summaryText.trim();
        if (trimmed.isEmpty()) return "";
        String stripped = GROUP_PREFIX_PATTERN.matcher(trimmed).replaceFirst("").trim();
        String base = stripped.isEmpty() ? trimmed : stripped;
        if (base.indexOf('\n') < 0 && base.indexOf('\r') < 0) {
            return base;
        }
        String[] rawLines = base.split("\\r?\\n");
        ArrayList<String> parts = new ArrayList<>(rawLines.length);
        for (String raw : rawLines) {
            String line = raw.trim();
            if (!line.isEmpty()) parts.add(line);
        }
        if (parts.isEmpty()) return base;
        boolean cjk = GroupSummaryData.isCjkPrimary(base);
        return String.join(cjk ? "；" : " ", parts);
    }

    static int computeAdaptiveCardHeight(int textHeight, int topPad, int bottomPad, int minCardHeight) {
        if (textHeight <= 0) return 0;
        return Math.max(minCardHeight, topPad + textHeight + bottomPad);
    }

    private void measureOverlay(ViewGroup container, OverlayState state, int containerWidth,
            boolean layout, boolean deferHeightNotify) throws Exception {
        if (state.mode == Mode.SUMMARY) {
            measureAdaptiveSummary(container, state, containerWidth, layout, deferHeightNotify);
            return;
        }
        Rect rect = bounds(container, state, containerWidth);
        if (rect == null) return;
        int w = rect.width();
        int h = rect.height();
        if (!layout || state.view.getMeasuredWidth() != w || state.view.getMeasuredHeight() != h) {
            state.view.measure(
                    View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(h, View.MeasureSpec.EXACTLY));
        }
        if (layout && (state.view.getLeft() != rect.left || state.view.getTop() != rect.top
                || state.view.getRight() != rect.right || state.view.getBottom() != rect.bottom)) {
            state.view.layout(rect.left, rect.top, rect.right, rect.bottom);
        }
    }

    private void measureAdaptiveSummary(ViewGroup container, OverlayState state, int containerWidth,
            boolean layout, boolean deferHeightNotify) throws Exception {
        Object parent = containingRow.get(container);
        if (parent == null || containerWidth <= 0) return;
        List<?> children = (List<?>) getChildren.invoke(parent);
        if (children == null || children.size() < 2) return;
        View hybrid0 = (View) getSingleLine.invoke(children.get(0));
        if (hybrid0 == null) return;

        int maxVisible = maxCollapsedSlots(container);
        if (!resolveHorizontalBounds(container, hybrid0, children, containerWidth, maxVisible, state.horizBounds)) {
            return;
        }
        int left = state.horizBounds[0];
        int right = state.horizBounds[1];
        int w = right - left;

        float density = container.getResources().getDisplayMetrics().density;
        if (container.isShown() && hybrid0.getHeight() > 0 && isGroupStablyCollapsed(container, parent)) {
            int measuredTop = localTopInAncestor(hybrid0, container);
            if (measuredTop > 0 && measuredTop < Math.round(96f * density)) {
                state.collapsedTop = measuredTop;
            }
        }

        boolean miuiStyle = isMiuiStyle();
        int topPad = state.collapsedTop > 0
                ? state.collapsedTop
                : (miuiStyle
                        ? Math.round(13f * density)
                        : (Integer) getCollapsedHeaderMargin.invoke(container)
                                + headerTranslationField.getInt(container));
        int rawBotPad = collapsedBottomPaddingField != null
                ? Math.round(collapsedBottomPaddingField.getFloat(container)) : 0;
        int bottomPad = miuiStyle
                ? topPad
                : (rawBotPad > 0 ? rawBotPad : Math.round(14f * density));

        if (state.measuredWidth != w || state.measuredTextVersion != state.textVersion
                || state.measuredTextHeight <= 0) {
            state.view.measure(
                    View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
            state.measuredWidth = w;
            state.measuredTextVersion = state.textVersion;
            state.measuredTextHeight = state.view.getMeasuredHeight();
        }
        int textH = state.measuredTextHeight;
        if (textH <= 0) return;

        int minCardH = minAdaptiveCardHeight(container, density, topPad, bottomPad);
        int adaptiveH = computeAdaptiveCardHeight(textH, topPad, bottomPad, minCardH);
        int boxH = Math.max(textH, adaptiveH - topPad - bottomPad);

        syncAdaptiveHeight(container, parent, state, adaptiveH, deferHeightNotify);

        if (!layout || state.view.getMeasuredWidth() != w || state.view.getMeasuredHeight() != boxH) {
            state.view.measure(
                    View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(boxH, View.MeasureSpec.EXACTLY));
        }
        int bottom = topPad + boxH;
        state.bounds.set(left, topPad, right, bottom);
        if (layout && (state.view.getLeft() != left || state.view.getTop() != topPad
                || state.view.getRight() != right || state.view.getBottom() != bottom)) {
            state.view.layout(left, topPad, right, bottom);
        }
    }

    private int minAdaptiveCardHeight(ViewGroup container, float density, int topPad, int bottomPad) {
        if (!isMiuiStyle()) {
            int singleH = 0;
            try {
                singleH = minSingleLineHeightField.getInt(container);
            } catch (Throwable ignored) {}
            return topPad + Math.max(singleH, Math.round(20f * density)) + bottomPad;
        }
        int iconSpan = Math.round(40f * density);
        try {
            if (injectorField != null) {
                Object inj = injectorField.get(container);
                if (inj != null && miuiAppIconSizeField != null) {
                    int sz = miuiAppIconSizeField.getInt(inj);
                    if (sz > 0) iconSpan = sz;
                }
            }
        } catch (Throwable ignored) {}
        return Math.max(Math.round(64f * density), iconSpan + Math.round(30f * density));
    }

    private void syncAdaptiveHeight(ViewGroup container, Object parent, OverlayState state,
            int nextHeight, boolean deferNotify) {
        state.adaptiveHeight = nextHeight;
        if (state.reportedAdaptiveHeight == nextHeight) return;
        state.reportedAdaptiveHeight = nextHeight;
        if (container == null) return;
        if (deferNotify || container.isInLayout()) {
            if (!container.isAttachedToWindow()) {
                container.requestLayout();
                return;
            }
            if (!state.heightNotifyScheduled) {
                state.heightNotifyScheduled = true;
                container.post(() -> {
                    state.heightNotifyScheduled = false;
                    if (disposed || state != overlayFor(container)) return;
                    try {
                        notifyRowHeightChanged(container, containingRow.get(container));
                    } catch (Throwable e) {
                        DiagnosticLog.xposed(module, Log.WARN, TAG, "Failed to post adaptive summary height update", e);
                    }
                });
            }
        } else {
            notifyRowHeightChanged(container, parent);
        }
    }

    private void notifyRowHeightChanged(ViewGroup container, Object parent) {
        container.requestLayout();
        if (notifyHeightChanged == null || parent == null) return;
        try {
            boolean animate = container.isShown()
                    && !PriorityShadeRevealAnimator.isPanelOpening()
                    && ValueAnimator.areAnimatorsEnabled();
            notifyHeightChanged.invoke(parent, "LocalAiNotif.summary", animate);
        } catch (Throwable e) {
            DiagnosticLog.xposed(module, Log.WARN, TAG, "Failed to notify row height change", e);
        }
    }

    private void ensureContainerMeasuredHeight(ViewGroup container, OverlayState state, int heightSpec) {
        if (state.mode != Mode.SUMMARY || state.adaptiveHeight <= 0) return;
        int measuredH = container.getMeasuredHeight();
        if (measuredH >= state.adaptiveHeight) return;
        int mode = View.MeasureSpec.getMode(heightSpec);
        int specSize = View.MeasureSpec.getSize(heightSpec);
        int targetH = mode == View.MeasureSpec.EXACTLY
                ? specSize
                : (mode == View.MeasureSpec.AT_MOST ? Math.min(specSize, state.adaptiveHeight) : state.adaptiveHeight);
        if (targetH <= measuredH) return;
        try {
            if (realHeightField != null && realHeightField.getInt(container) < state.adaptiveHeight) {
                realHeightField.setInt(container, state.adaptiveHeight);
            }
            if (setMeasuredDimensionMethod != null) {
                setMeasuredDimensionMethod.invoke(container, container.getMeasuredWidth(), targetH);
            }
        } catch (Throwable e) {
            DiagnosticLog.xposed(module, Log.WARN, TAG, "Failed to expand container measured height", e);
        }
    }

    private boolean resolveHorizontalBounds(ViewGroup container, View hybrid0, List<?> children,
            int containerWidth, int maxVisible, int[] out) throws Exception {
        boolean rtl = container.getLayoutDirection() == View.LAYOUT_DIRECTION_RTL;
        int startPad = hybrid0.getPaddingStart();
        int endPad = hybrid0.getPaddingEnd();
        int left = rtl ? endPad : startPad;
        int right = containerWidth - (rtl ? startPad : endPad);

        View overflow = (View) overflowNumberField.get(container);
        if (overflow != null && overflow.getVisibility() != View.GONE
                && overflow.getMeasuredWidth() > 0 && children.size() > maxVisible) {
            int margin = 0;
            if (injectorField != null && overflowMarginEndField != null) {
                Object inj = injectorField.get(container);
                if (inj != null) margin = overflowMarginEndField.getInt(inj);
            }
            int indent = overflow.getMeasuredWidth() + margin;
            if (rtl) left += indent;
            else right -= indent;
        }
        out[0] = left;
        out[1] = right;
        return right > left;
    }

    private Rect bounds(ViewGroup container, OverlayState state, int containerWidth) throws Exception {
        Object parent = containingRow.get(container);
        if (parent == null || containerWidth <= 0) return null;
        List<?> children = (List<?>) getChildren.invoke(parent);
        if (children == null || children.size() < 2) return null;
        View hybrid0 = (View) getSingleLine.invoke(children.get(0));
        if (hybrid0 == null) return null;

        int maxVisible = maxCollapsedSlots(container);
        int slots = Math.min(children.size(), maxVisible);
        if (!resolveHorizontalBounds(container, hybrid0, children, containerWidth, maxVisible, state.horizBounds)) {
            return null;
        }
        int left = state.horizBounds[0];
        int right = state.horizBounds[1];

        View hybridLast = (View) getSingleLine.invoke(children.get(slots - 1));
        if (container.isShown() && hybrid0.getHeight() > 0
                && hybridLast != null && hybridLast.getHeight() > 0
                && isGroupStablyCollapsed(container, parent)) {
            int measuredTop = localTopInAncestor(hybrid0, container);
            int lastTop = localTopInAncestor(hybridLast, container);
            int measuredBottom = lastTop >= 0 ? lastTop + hybridLast.getHeight() : -1;
            if (measuredTop > 0 && measuredBottom > measuredTop) {
                state.collapsedTop = measuredTop;
                state.collapsedBottom = measuredBottom;
                state.cachedSlots = slots;
            }
        }
        if (state.cachedSlots == slots && state.collapsedBottom > state.collapsedTop) {
            state.bounds.set(left, state.collapsedTop, right, state.collapsedBottom);
            return state.bounds;
        }

        int gap = childPaddingField.getInt(container);
        int fallbackH = minSingleLineHeightField.getInt(container);
        int height = 0;
        for (int i = 0; i < slots; i++) {
            if (i > 0) height += gap;
            View h = (View) getSingleLine.invoke(children.get(i));
            int slotH = h != null && h.getMeasuredHeight() > 0 ? h.getMeasuredHeight()
                    : (h != null && h.getHeight() > 0 ? h.getHeight() : fallbackH);
            height += slotH;
        }
        if (height <= 0) return null;
        int top = isMiuiStyle()
                ? Math.round(13f * container.getResources().getDisplayMetrics().density)
                : (Integer) getCollapsedHeaderMargin.invoke(container)
                        + headerTranslationField.getInt(container);
        state.bounds.set(left, top, right, top + height);
        return state.bounds;
    }

    private boolean isMiuiStyle() {
        if (showMiuiStyle != null) {
            try {
                return (Boolean) showMiuiStyle.invoke(null);
            } catch (Throwable ignored) {}
        }
        return true;
    }

    private void setSingleLineAlpha(View hybrid, float alpha) {
        if (hybrid == null) return;
        hiddenHybrids.add(hybrid);
        if (hybrid.getAlpha() != alpha) hybrid.setAlpha(alpha);
        if (hybrid.getImportantForAccessibility()
                != View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS) {
            hybrid.setImportantForAccessibility(
                    View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
        }
    }

    private void restoreSingleLine(View hybrid) {
        if (hybrid == null || !hiddenHybrids.remove(hybrid)) return;
        hybrid.setAlpha(1f);
        hybrid.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_AUTO);
    }

    private static final class OverlayState {
        final NebulaSummaryView view;
        final Rect bounds = new Rect();
        final int[] horizBounds = new int[2];
        final ArrayList<StatusBarNotification> versionChildren = new ArrayList<>();
        String versionFingerprint;
        Mode mode = Mode.NONE;
        String rawText;
        String deviceName;
        boolean darkSurface;
        boolean xiaoAiStyle = GlowStyle.isXiaoAi();
        float fontScale;
        float textSizePx;
        int nightMask = -1;
        int collapsedTop;
        int collapsedBottom;
        int cachedSlots;
        int activeSlots;
        int textVersion;
        int measuredTextVersion;
        int measuredWidth;
        int measuredTextHeight;
        int adaptiveHeight;
        int reportedAdaptiveHeight;
        boolean heightNotifyScheduled;
        boolean showingCollapsedContent;
        boolean wasVisibleOnScreen;
        long lastHiddenUptimeMs;
        long lastRevisitGlintMs;
        final CardGlowRim.Binding rim = new CardGlowRim.Binding(true);
        // Armed when a fresh summary lands while the shade is not on screen, so the wave wash
        // can still play the first time the card actually becomes visible.
        String pendingWashToken;
        long lastLoggedTextVersion = -1;

        OverlayState(NebulaSummaryView view) {
            this.view = view;
        }
    }

    // ---------------------------------------------------------------- custom Nebula summary view

    private final class NebulaSummaryView extends TextView implements ViewTreeObserver.OnPreDrawListener {
        private final OverlayState state = new OverlayState(this);
        private static final long THINKING_DEBOUNCE_MS = 140L;
        private static final long THINKING_FADE_IN_MS = 200L;
        private static final long THINKING_CYCLE_MS = 1450L;
        private static final long WAVE_WASH_DURATION_MS = 880L;
        private static final long COLLAPSE_FADE_MS = 150L;

        private static final PathInterpolator THINKING_EASE =
                new PathInterpolator(0.38f, 0.0f, 0.22f, 1.0f);
        private static final PathInterpolator WASH_EASE =
                new PathInterpolator(0.32f, 0.0f, 0.22f, 1.0f);
        private static final PathInterpolator GLINT_EASE =
                new PathInterpolator(0.25f, 0.9f, 0.35f, 1.0f);

        private final float density;
        private final NebulaSummaryVisuals.InlineBadgeSpan badgeSpan;
        private final NebulaSummaryVisuals.WaveWashRenderer washRenderer =
                new NebulaSummaryVisuals.WaveWashRenderer();
        private final Consumer<Canvas> superDrawer = c -> super.onDraw(c);

        private boolean thinkingMode;
        private boolean darkSurface = true;
        private boolean xiaoAiStyle = GlowStyle.isXiaoAi();

        // Thinking scanlight state
        private boolean thinkingDesiredVisible;
        private boolean thinkingScheduled;
        private float thinkingFadeAlpha;
        private float thinkingPhase;
        private ValueAnimator thinkingFadeAnimator;
        private ValueAnimator thinkingScanAnimator;
        private final Runnable startThinkingRunnable = this::beginThinkingVisuals;

        private boolean collapseFade;
        private float revealProgress = 1f;
        private ValueAnimator revealAnimator;

        // Badge micro-glint state
        private float badgeGlintProgress = -1f;
        private float badgeGlintIntensity;
        private float sparkleBloom;
        private ValueAnimator glintAnimator;

        NebulaSummaryView(Context context) {
            super(context);
            density = context.getResources().getDisplayMetrics().density;
            badgeSpan = NebulaSummaryVisuals.InlineBadgeSpan.forGroupSummary(density);
        }

        void setDarkSurface(boolean dark) {
            if (darkSurface != dark) {
                darkSurface = dark;
                badgeSpan.setDarkSurface(dark);
                washRenderer.invalidateStyle();
                invalidate();
            }
        }

        void setGlowStyle(boolean xiaoAi) {
            if (xiaoAiStyle != xiaoAi) {
                xiaoAiStyle = xiaoAi;
                badgeSpan.setXiaoAiStyle(xiaoAi);
                washRenderer.invalidateStyle();
                invalidate();
            }
        }

        boolean isRevealing() {
            return revealAnimator != null;
        }

        float originalLineAlpha() {
            return collapseFade ? 1f - revealProgress : Math.max(0f, 1f - revealProgress / 0.44f);
        }

        CharSequence buildSummarySpannable(String summaryText) {
            SpannableStringBuilder ssb = new SpannableStringBuilder();
            ssb.append('\uFFFC');
            ssb.append(summaryText);
            ssb.setSpan(badgeSpan, 0, 1, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            return ssb;
        }

        void enterThinkingMode(boolean dark, boolean visible) {
            if (thinkingMode && darkSurface == dark && thinkingDesiredVisible == visible) {
                setThinkingVisible(visible);
                return;
            }
            setDarkSurface(dark);
            cancelReveal();
            cancelGlintAnimator();
            thinkingMode = true;
            thinkingDesiredVisible = visible;
            if (!ValueAnimator.areAnimatorsEnabled() || !visible) {
                stopThinkingAnimators();
                invalidate();
                return;
            }
            if (!thinkingScheduled && thinkingScanAnimator == null) {
                thinkingScheduled = true;
                removeCallbacks(startThinkingRunnable);
                postDelayed(startThinkingRunnable, THINKING_DEBOUNCE_MS);
            }
            invalidate();
        }

        void setThinkingVisible(boolean visible) {
            if (!thinkingMode) return;
            thinkingDesiredVisible = visible;
            if (!visible) {
                stopThinkingAnimators();
            } else if (ValueAnimator.areAnimatorsEnabled() && !thinkingScheduled && thinkingScanAnimator == null) {
                thinkingScheduled = true;
                removeCallbacks(startThinkingRunnable);
                postDelayed(startThinkingRunnable, THINKING_DEBOUNCE_MS);
            }
        }

        private void beginThinkingVisuals() {
            thinkingScheduled = false;
            if (!thinkingMode || !thinkingDesiredVisible || !isAttachedToWindow()
                    || !ValueAnimator.areAnimatorsEnabled()) {
                return;
            }
            if (thinkingFadeAnimator != null) thinkingFadeAnimator.cancel();
            thinkingFadeAnimator = ValueAnimator.ofFloat(thinkingFadeAlpha, 1f);
            thinkingFadeAnimator.setDuration(THINKING_FADE_IN_MS);
            thinkingFadeAnimator.setInterpolator(WASH_EASE);
            thinkingFadeAnimator.addUpdateListener(anim -> {
                thinkingFadeAlpha = (float) anim.getAnimatedValue();
                invalidate();
            });
            thinkingFadeAnimator.start();

            if (thinkingScanAnimator != null && thinkingScanAnimator.isRunning()) return;
            thinkingScanAnimator = ValueAnimator.ofFloat(0f, 1f);
            thinkingScanAnimator.setDuration(THINKING_CYCLE_MS);
            thinkingScanAnimator.setRepeatCount(ValueAnimator.INFINITE);
            thinkingScanAnimator.setInterpolator(THINKING_EASE);
            thinkingScanAnimator.addUpdateListener(anim -> {
                thinkingPhase = (float) anim.getAnimatedValue();
                invalidate();
            });
            thinkingScanAnimator.start();
        }

        void enterSteadySummaryMode() {
            if (!thinkingMode && !isRevealing()) return;
            thinkingMode = false;
            stopThinkingAnimators();
            cancelReveal();
            invalidate();
        }

        void startReveal(boolean fromCollapse) {
            thinkingMode = false;
            stopThinkingAnimators();
            cancelGlintAnimator();
            cancelReveal();
            if (!ValueAnimator.areAnimatorsEnabled() || !isAttachedToWindow()) return;

            collapseFade = fromCollapse;
            revealProgress = 0f;
            if (collapseFade) setAlpha(0f);
            revealAnimator = ValueAnimator.ofFloat(0f, 1f);
            revealAnimator.setDuration(collapseFade ? COLLAPSE_FADE_MS : WAVE_WASH_DURATION_MS);
            if (!collapseFade) revealAnimator.setInterpolator(WASH_EASE);
            revealAnimator.addUpdateListener(anim -> {
                revealProgress = (float) anim.getAnimatedValue();
                if (collapseFade) {
                    setAlpha(revealProgress);
                    return;
                }
                // Sparkle blooms right as the wave sweeps across the inline emblem.
                float badgeWindow = Math.min(1f, revealProgress / 0.56f);
                sparkleBloom = NebulaSummaryVisuals.smoothEnvelope(badgeWindow, 0.34f);
                badgeGlintProgress = badgeWindow < 1f ? badgeWindow : -1f;
                badgeGlintIntensity = sparkleBloom;
                invalidate();
            });
            revealAnimator.addListener(new AnimatorListenerAdapter() {
                @Override
                public void onAnimationEnd(Animator animation) {
                    revealAnimator = null;
                    revealProgress = 1f;
                    if (collapseFade) setAlpha(1f);
                    collapseFade = false;
                    sparkleBloom = 0f;
                    badgeGlintProgress = -1f;
                    badgeGlintIntensity = 0f;
                    invalidate();
                }
            });
            revealAnimator.start();
        }

        void startBadgeGlint(long durationMs, float peakIntensity) {
            if (thinkingMode || isRevealing() || !ValueAnimator.areAnimatorsEnabled()
                    || !isAttachedToWindow()) {
                return;
            }
            cancelGlintAnimator();
            glintAnimator = ValueAnimator.ofFloat(0f, 1f);
            glintAnimator.setDuration(durationMs);
            glintAnimator.setInterpolator(GLINT_EASE);
            glintAnimator.addUpdateListener(anim -> {
                float t = (float) anim.getAnimatedValue();
                badgeGlintProgress = t;
                float env = NebulaSummaryVisuals.smoothEnvelope(t, 0.30f);
                badgeGlintIntensity = env * peakIntensity;
                sparkleBloom = env * peakIntensity * 0.85f;
                invalidate();
            });
            glintAnimator.addListener(new AnimatorListenerAdapter() {
                @Override
                public void onAnimationEnd(Animator animation) {
                    badgeGlintProgress = -1f;
                    badgeGlintIntensity = 0f;
                    sparkleBloom = 0f;
                    glintAnimator = null;
                    invalidate();
                }
            });
            glintAnimator.start();
        }

        void cancelTransientVisuals() {
            stopThinkingAnimators();
            cancelGlintAnimator();
            cancelReveal();
        }

        void resetAllVisuals() {
            thinkingMode = false;
            thinkingDesiredVisible = false;
            cancelTransientVisuals();
        }

        private void stopThinkingAnimators() {
            thinkingScheduled = false;
            removeCallbacks(startThinkingRunnable);
            if (thinkingFadeAnimator != null) {
                thinkingFadeAnimator.cancel();
                thinkingFadeAnimator = null;
            }
            if (thinkingScanAnimator != null) {
                thinkingScanAnimator.cancel();
                thinkingScanAnimator = null;
            }
            thinkingFadeAlpha = 0f;
            thinkingPhase = 0f;
        }

        private void cancelReveal() {
            if (revealAnimator != null) revealAnimator.cancel();
        }

        private void cancelGlintAnimator() {
            if (glintAnimator != null) {
                glintAnimator.cancel();
                glintAnimator = null;
            }
            badgeGlintProgress = -1f;
            badgeGlintIntensity = 0f;
            sparkleBloom = 0f;
        }

        @Override
        public void onVisibilityAggregated(boolean isVisible) {
            super.onVisibilityAggregated(isVisible);
            if (!isVisible) {
                state.rim.clear();
                cancelTransientVisuals();
            } else if (thinkingMode && thinkingDesiredVisible && ValueAnimator.areAnimatorsEnabled()
                    && !thinkingScheduled && thinkingScanAnimator == null) {
                thinkingScheduled = true;
                removeCallbacks(startThinkingRunnable);
                postDelayed(startThinkingRunnable, THINKING_DEBOUNCE_MS);
            }
        }

        @Override
        protected void onAttachedToWindow() {
            super.onAttachedToWindow();
            getViewTreeObserver().addOnPreDrawListener(this);
        }

        @Override
        public boolean onPreDraw() {
            if (getParent() instanceof ViewGroup container) beforeOverlayDraw(container, state);
            return true;
        }

        @Override
        protected void onDetachedFromWindow() {
            state.heightNotifyScheduled = false;
            state.rim.clear();
            getViewTreeObserver().removeOnPreDrawListener(this);
            cancelTransientVisuals();
            super.onDetachedFromWindow();
        }

        @Override
        protected void onDraw(Canvas canvas) {
            float w = getWidth();
            float h = getHeight();
            if (w <= 0f || h <= 0f) return;

            boolean rtl = getLayoutDirection() == LAYOUT_DIRECTION_RTL;

            if (thinkingMode) {
                washRenderer.drawThinking(canvas, 0f, 0f, w, h, density, rtl,
                        thinkingFadeAlpha, thinkingPhase, darkSurface, xiaoAiStyle);
                return;
            }

            badgeSpan.syncAnimationState(
                    darkSurface, xiaoAiStyle, 1f, sparkleBloom,
                    badgeGlintProgress, badgeGlintIntensity);

            if (!isRevealing() || collapseFade) {
                super.onDraw(canvas);
                return;
            }

            washRenderer.drawWashReveal(canvas, w, h, getLayout(), density, rtl, revealProgress,
                    darkSurface, xiaoAiStyle, 1f, superDrawer);
        }
    }
}
