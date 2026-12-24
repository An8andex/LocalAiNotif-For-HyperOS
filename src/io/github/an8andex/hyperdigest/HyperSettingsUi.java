package io.github.an8andex.hyperdigest;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ArgbEvaluator;
import android.animation.ValueAnimator;
import android.app.Activity;
import android.app.Application;
import android.app.Dialog;
import android.content.Context;
import android.content.res.Configuration;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ColorFilter;
import android.graphics.Insets;
import android.graphics.LinearGradient;
import android.graphics.Matrix;
import android.graphics.Outline;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.RuntimeShader;
import android.graphics.Shader;
import android.graphics.SweepGradient;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.StateListDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.HapticFeedbackConstants;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewOutlineProvider;
import android.view.ViewTreeObserver;
import android.view.Window;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.animation.LinearInterpolator;
import android.view.animation.PathInterpolator;
import android.widget.Checkable;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.PopupWindow;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.util.List;
import java.util.concurrent.Executor;
import java.util.concurrent.Executors;
import java.util.function.Consumer;

/**
 * Pure-View Xiaomi HyperOS design system helpers shared by LocalAiNotif settings pages.
 */
final class HyperSettingsUi {
    // A quick return from a feature page must read the configuration after its pending save;
    // two workers keep long IPC calls from blocking every settings page.
    static final Executor FEATURE_IO = Executors.newFixedThreadPool(2, r -> {
        Thread t = new Thread(r, "LocalAiNotif-settings-io");
        t.setDaemon(true);
        return t;
    });
    static final Uri PROVIDER = Uri.parse("content://" + Config.AUTHORITY);
    private static final PathInterpolator HYPER_EASE = new PathInterpolator(0.22f, 1.0f, 0.36f, 1.0f);
    private static final PathInterpolator MENU_EXIT_EASE = new PathInterpolator(0.4f, 0f, 1f, 1f);

    private HyperSettingsUi() {}

    static String resolveAppTitle(Context context) {
        int labelRes = context.getApplicationInfo().labelRes;
        if (labelRes != 0) {
            try {
                return context.getString(labelRes);
            } catch (RuntimeException ignored) {
            }
        }
        CharSequence label = context.getApplicationInfo().nonLocalizedLabel;
        return label != null && label.length() > 0 ? label.toString() : Messages.APP_NAME.get();
    }

    static Bundle callGetConfig(Context context) {
        try {
            return context.getContentResolver().call(PROVIDER, "get_config", null, null);
        } catch (RuntimeException ignored) {
            return null;
        }
    }

    static Bundle callSetConfig(Context context, Bundle delta) {
        try {
            Bundle result = context.getContentResolver().call(PROVIDER, Config.METHOD_SET_CONFIG, null, delta);
            if (result != null && !"0".equals(result.getString("status"))) {
                return null;
            }
            return result;
        } catch (RuntimeException ignored) {
            return null;
        }
    }

    static void saveConfigAsync(
            Activity activity,
            Executor executor,
            String threadName,
            Bundle delta,
            Consumer<Bundle> onSuccess,
            Runnable onFailure,
            String errorToast) {
        Runnable task = () -> {
            Bundle result = callSetConfig(activity, delta);
            activity.runOnUiThread(() -> {
                if (activity.isFinishing() || activity.isDestroyed()) return;
                if (result != null) {
                    if (onSuccess != null) onSuccess.accept(result);
                } else {
                    if (onFailure != null) onFailure.run();
                    if (errorToast != null) {
                        Toast.makeText(activity, errorToast, Toast.LENGTH_SHORT).show();
                    }
                }
            });
        };
        if (executor != null) {
            executor.execute(task);
        } else {
            new Thread(task, threadName != null ? threadName : "LocalAiNotif-save-cfg").start();
        }
    }

    /** The caption belongs to the illustration. The switch below has its own touch target. */
    static TextView addFeaturePreview(LinearLayout content, Palette palette, View preview, String text) {
        Context context = content.getContext();
        LinearLayout card = createGroupCard(context, palette, 12);
        FrameLayout wrap = new FrameLayout(context);
        wrap.setPadding(dp(context, 16), dp(context, 16), dp(context, 16), dp(context, 4));
        wrap.addView(preview, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        card.addView(wrap, fullWidthParams(0));
        TextView caption = createLabel(context, text, 13f, 400, palette.textSecondary);
        caption.setGravity(Gravity.CENTER_HORIZONTAL);
        caption.setLineSpacing(dp(context, 3), 1f);
        caption.setPadding(dp(context, 16), dp(context, 8), dp(context, 16), dp(context, 16));
        card.addView(caption, fullWidthParams(0));
        content.addView(card);
        return caption;
    }

    static final class Palette {
        final boolean dark;
        final int background;
        final int cardBackground;
        final int cardShadow;
        final int cardPressed;
        final int dialogBackground;
        final int textPrimary;
        final int textSecondary;
        final int textTertiary;
        final int accent;
        final int accentPressed;
        final int accentSoftBg;
        final int badgeAccentText;
        final int accentSoftPressed;
        final int secondaryBtnBg;
        final int secondaryBtnPressed;
        final int statusReady;
        final int statusReadyBg;
        final int statusWarn;
        final int statusWarnBg;
        final int danger;
        final int dangerSoftBg;
        final int dangerSoftPressed;
        final int switchOffTrack;
        final int switchThumb;
        final int divider;

        final int previewStageBg;
        final int previewStageBorder;
        final int previewNormalCard;
        final int previewNormalIcon;
        final int previewSkeletonPrimary;
        final int previewSkeletonSecondary;
        final int previewNebulaCyan;
        final int previewNebulaAzure;
        final int previewNebulaViolet;
        final int previewNebulaMoon;
        final int previewNebulaCard;
        final int previewNebulaBadgeText;
        final int previewNebulaPillBg;
        final int previewNebulaIconBg;
        final int previewNebulaLinePrimary;
        final int previewNebulaLineSecondary;

        private Palette(boolean dark) {
            this.dark = dark;
            background = dark ? 0xFF000000 : 0xFFF7F7F7;
            cardBackground = dark ? 0xFF1F1F1F : 0xFFFFFFFF;
            cardShadow = dark ? Color.TRANSPARENT : 0x1B000000;
            cardPressed = dark ? 0xFF2B2B2B : 0xFFEDEDED;
            dialogBackground = dark ? 0xFF242424 : 0xFFFFFFFF;
            textPrimary = dark ? 0xE6FFFFFF : 0xE6000000;
            textSecondary = dark ? 0x8CFFFFFF : 0x99000000;
            textTertiary = dark ? 0x66FFFFFF : 0x99000000;
            accent = dark ? 0xFF1E67D6 : 0xFF2B6FE0;
            accentPressed = dark ? 0xFF1959BD : 0xFF1E5FC8;
            accentSoftBg = dark ? 0x261E67D6 : 0x1F2B6FE0;
            badgeAccentText = dark ? 0xFF8ABBFF : 0xFF206ADF;
            accentSoftPressed = dark ? 0x3D1E67D6 : 0x332B6FE0;
            secondaryBtnBg = dark ? 0xFF2E2E30 : 0xFFF0F2F5;
            secondaryBtnPressed = dark ? 0xFF3C3C3E : 0xFFE2E6EC;
            statusReady = dark ? 0xFF34C77B : 0xFF19A866;
            statusReadyBg = dark ? 0x2134C77B : 0x1719A866;
            statusWarn = dark ? 0xFFFFD484 : 0xFFC9860D;
            statusWarnBg = dark ? 0x26F4C15C : 0x1FF4C15C;
            danger = dark ? 0xFFFF5C58 : 0xFFE53935;
            dangerSoftBg = dark ? 0x24FF5C58 : 0x14E53935;
            dangerSoftPressed = dark ? 0x38FF5C58 : 0x24E53935;
            switchOffTrack = dark ? 0xFF3E3E3E : 0xFFE0E0E0;
            switchThumb = 0xFFFFFFFF;
            divider = dark ? 0x1AFFFFFF : 0x14000000;

            previewStageBg = dark ? 0xFF121212 : 0xFFF2F3F5;
            previewStageBorder = dark ? 0x14FFFFFF : 0x0D000000;
            previewNormalCard = dark ? 0xFF232323 : 0xFFFFFFFF;
            previewNormalIcon = dark ? 0xFF343434 : 0xFFE5E7EB;
            previewSkeletonPrimary = dark ? 0xFF474747 : 0xFFD0D4DC;
            previewSkeletonSecondary = dark ? 0xFF343434 : 0xFFE7E9EE;
            previewNebulaCyan = dark ? 0xFF5CE1FF : 0xFF1CA3EC;
            previewNebulaAzure = dark ? 0xFF3D8BFF : 0xFF2B75F0;
            previewNebulaViolet = dark ? 0xFFA17DFF : 0xFF7458F2;
            previewNebulaMoon = dark ? 0xFFEDF6FF : 0xFFD6E9FF;
            previewNebulaCard = dark ? 0xFF1C2230 : 0xFFFFFFFF;
            previewNebulaBadgeText = dark ? 0xFFDCEEFF : 0xFF1F4ED8;
            previewNebulaPillBg = dark ? 0x2B5CE1FF : 0x1A2B75F0;
            previewNebulaIconBg = dark ? 0x2B5CE1FF : 0x1C2B75F0;
            previewNebulaLinePrimary = dark ? 0xB0D8EEFF : 0x80203A6E;
            previewNebulaLineSecondary = dark ? 0x57BBD9FF : 0x42203A6E;
        }

        static Palette of(boolean dark) {
            return new Palette(dark);
        }
    }

    enum CapsuleStyle {
        PRIMARY_BLUE,
        SOFT_BLUE,
        SECONDARY_GRAY,
        SOFT_GREEN_TAG,
        SOFT_AMBER_TAG,
        DANGER_SOFT
    }

    static final class PageShell {
        final FrameLayout root;
        final ScrollView scrollView;
        final LinearLayout content;
        final TextView largeTitle;
        final TextView collapsedTitle;

        PageShell(
                FrameLayout root,
                ScrollView scrollView,
                LinearLayout content,
                TextView largeTitle,
                TextView collapsedTitle) {
            this.root = root;
            this.scrollView = scrollView;
            this.content = content;
            this.largeTitle = largeTitle;
            this.collapsedTitle = collapsedTitle;
        }
    }

    static boolean isNightMode(Context context) {
        int mask = context.getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK;
        return mask == Configuration.UI_MODE_NIGHT_YES;
    }

    static boolean applyTheme(Activity activity) {
        boolean isDark = isNightMode(activity);
        activity.setTheme(isDark
                ? android.R.style.Theme_DeviceDefault_NoActionBar
                : android.R.style.Theme_DeviceDefault_Light_NoActionBar);
        return isDark;
    }

    @SuppressWarnings("deprecation")
    static void configureEdgeToEdge(Activity activity, Palette palette) {
        Window window = activity.getWindow();
        window.setDecorFitsSystemWindows(false);
        window.setStatusBarColor(Color.TRANSPARENT);
        window.setNavigationBarColor(Color.TRANSPARENT);
        window.setNavigationBarContrastEnforced(false);

        View decor = window.getDecorView();
        decor.post(() -> {
            WindowInsetsController controller = window.getInsetsController();
            if (controller == null) {
                return;
            }
            int lightFlags = WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS
                    | WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS;
            controller.setSystemBarsAppearance(palette.dark ? 0 : lightFlags, lightFlags);
        });
    }

    /**
     * Builds the canonical HyperOS settings page chrome:
     * collapsing 32sp large title, 56dp sticky bar (with optional back button for subpages),
     * 560dp responsive max-width centering, and full Edge-to-Edge WindowInsets padding.
     */
    static PageShell buildPageShell(
            Activity activity,
            Palette palette,
            String title,
            boolean showBackButton) {
        FrameLayout root = new FrameLayout(activity);
        root.setBackgroundColor(palette.background);

        ScrollView scrollView = new ScrollView(activity);
        scrollView.setFillViewport(true);
        scrollView.setClipToPadding(false);
        scrollView.setVerticalScrollBarEnabled(false);

        FrameLayout maxWidthWrapper = new FrameLayout(activity);
        LinearLayout content = new PageContent(activity, palette);

        boolean landscape = activity.getResources().getConfiguration().orientation
                == Configuration.ORIENTATION_LANDSCAPE;
        int largeTitleTopDp;
        if (showBackButton) {
            largeTitleTopDp = landscape ? 60 : 66;
        } else {
            largeTitleTopDp = landscape ? 16 : 44;
        }

        TextView largeTitle = createLabel(activity, title, 32f, 500, palette.textPrimary);
        largeTitle.setLetterSpacing(-0.01f);
        LinearLayout.LayoutParams largeTitleLp = fullWidthParams(0);
        largeTitleLp.setMargins(dp(activity, 28), dp(activity, largeTitleTopDp),
                dp(activity, 28), dp(activity, 20));
        content.addView(largeTitle, largeTitleLp);

        int screenWidthPx = activity.getResources().getDisplayMetrics().widthPixels;
        int maxContentWidthPx = dp(activity, 560);
        int contentWidth = screenWidthPx > maxContentWidthPx
                ? maxContentWidthPx
                : ViewGroup.LayoutParams.MATCH_PARENT;
        FrameLayout.LayoutParams contentLp = new FrameLayout.LayoutParams(
                contentWidth, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER_HORIZONTAL);
        maxWidthWrapper.addView(content, contentLp);
        scrollView.addView(maxWidthWrapper, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        root.addView(scrollView, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        // Floating HyperOS 4 top bar: progressive vertical fade scrim (no hard divider),
        // floating circular '<' back button, and horizontally centered collapsed title.
        FrameLayout stickyTopBar = new FrameLayout(activity);

        TopBarScrimDrawable topBarScrim = new TopBarScrimDrawable(
                activity, palette.background, palette.dark, 56f, 24f);
        View topBarScrimView = new View(activity);
        topBarScrimView.setBackground(topBarScrim);
        topBarScrimView.setAlpha(0f);
        topBarScrimView.setVisibility(View.INVISIBLE);
        topBarScrimView.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        stickyTopBar.addView(topBarScrimView, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(activity, 56 + 24), Gravity.TOP));

        FrameLayout topBarContainer = new FrameLayout(activity);
        FrameLayout topBarSlot = new FrameLayout(activity);

        if (showBackButton) {
            BackArrowView backBtn = new BackArrowView(activity, palette);
            backBtn.setContentDescription(Messages.BACK.get());
            backBtn.setOnClickListener(v -> activity.finish());
            FrameLayout.LayoutParams backLp = new FrameLayout.LayoutParams(
                    dp(activity, 48), dp(activity, 48),
                    Gravity.START | Gravity.CENTER_VERTICAL);
            backLp.setMarginStart(dp(activity, 8));
            topBarSlot.addView(backBtn, backLp);
        }

        TextView collapsedTitle = createLabel(activity, title, 17.5f, 500, palette.textPrimary);
        collapsedTitle.setSingleLine(true);
        collapsedTitle.setEllipsize(TextUtils.TruncateAt.END);
        collapsedTitle.setGravity(Gravity.CENTER);
        collapsedTitle.setAlpha(0f);
        collapsedTitle.setVisibility(View.INVISIBLE);
        FrameLayout.LayoutParams collapsedLp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.CENTER);
        int titleSafeMargin = dp(activity, showBackButton ? 64 : 28);
        collapsedLp.setMarginStart(titleSafeMargin);
        collapsedLp.setMarginEnd(titleSafeMargin);
        topBarSlot.addView(collapsedTitle, collapsedLp);

        topBarContainer.addView(topBarSlot, new FrameLayout.LayoutParams(
                contentWidth, dp(activity, 56), Gravity.CENTER_HORIZONTAL));
        stickyTopBar.addView(topBarContainer, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP));

        root.addView(stickyTopBar, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP));

        int fadeStart = showBackButton ? dp(activity, 12) : dp(activity, largeTitleTopDp);
        int fadeEnd = fadeStart + dp(activity, 36);
        int scrimStart = showBackButton ? 0 : Math.max(0, fadeStart - dp(activity, 12));
        int scrimEnd = showBackButton ? dp(activity, 28) : fadeEnd;
        float titleRisePx = dpF(activity, 4f);
        scrollView.setOnScrollChangeListener((v, scrollX, scrollY, oldScrollX, oldScrollY) -> {
            float progress = Math.max(0f, Math.min(1f,
                    (scrollY - fadeStart) / (float) Math.max(1, fadeEnd - fadeStart)));
            float scrimProgress = Math.max(0f, Math.min(1f,
                    (scrollY - scrimStart) / (float) Math.max(1, scrimEnd - scrimStart)));
            topBarScrimView.setVisibility(scrimProgress > 0.001f ? View.VISIBLE : View.INVISIBLE);
            topBarScrimView.setAlpha(scrimProgress);
            collapsedTitle.setVisibility(progress > 0.001f ? View.VISIBLE : View.INVISIBLE);
            collapsedTitle.setAlpha(progress);
            collapsedTitle.setTranslationY(titleRisePx * (1f - progress));
            largeTitle.setAlpha(1f - progress * 0.85f);
        });

        root.setOnApplyWindowInsetsListener((view, insets) -> {
            Insets bars = insets.getInsets(
                    WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
            scrollView.setPadding(bars.left, bars.top, bars.right, bars.bottom);
            topBarContainer.setPadding(bars.left, bars.top, bars.right, 0);
            topBarScrim.setTopInsetPx(bars.top);
            ViewGroup.LayoutParams scrimLp = topBarScrimView.getLayoutParams();
            int desiredScrimH = bars.top + dp(activity, 56 + 24);
            if (scrimLp != null && scrimLp.height != desiredScrimH) {
                scrimLp.height = desiredScrimH;
                topBarScrimView.setLayoutParams(scrimLp);
            }
            return insets;
        });

        return new PageShell(root, scrollView, content, largeTitle, collapsedTitle);
    }

    static TextView createText(Context context, CharSequence text, float sizeSp, int weight, int color) {
        TextView view = new TextView(context);
        if (text != null) view.setText(text);
        view.setTextSize(TypedValue.COMPLEX_UNIT_SP, sizeSp);
        view.setTypeface(typeface(weight));
        view.setTextColor(color);
        return view;
    }

    static TextView createLabel(Context context, CharSequence text, float sizeSp, int weight, int color) {
        TextView view = createText(context, text, sizeSp, weight, color);
        view.setIncludeFontPadding(false);
        return view;
    }

    static LinearLayout.LayoutParams fullWidthParams(int topMarginPx) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = topMarginPx;
        return lp;
    }

    static LinearLayout.LayoutParams weightedParams(int endMarginPx) {
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        params.setMarginEnd(endMarginPx);
        return params;
    }

    static LinearLayout createCenteredRow(Context context) {
        LinearLayout row = new LinearLayout(context);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        return row;
    }

    static TextView createSmallTitle(Context context, Palette palette, String text, int topMarginDp) {
        TextView view = createLabel(context, text, 13f, 500, palette.textSecondary);
        LinearLayout.LayoutParams lp = fullWidthParams(0);
        lp.setMargins(dp(context, 28), dp(context, topMarginDp), dp(context, 28), dp(context, 8));
        view.setLayoutParams(lp);
        return view;
    }

    static TextView createFooter(Context context, Palette palette, String text) {
        TextView footer = createText(context, text, 13f, 400, palette.textSecondary);
        footer.setLineSpacing(dp(context, 3), 1.0f);
        LinearLayout.LayoutParams lp = fullWidthParams(0);
        lp.setMargins(dp(context, 28), dp(context, 14), dp(context, 28), dp(context, 28));
        footer.setLayoutParams(lp);
        return footer;
    }

    /** Draw outside each card's bounds, once per group, beneath the individual press states. */
    private static final class PageContent extends LinearLayout {
        private final Paint shadow = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path outline = new Path();
        private final RectF bounds = new RectF();
        private final float radius;

        PageContent(Context context, Palette palette) {
            super(context);
            setOrientation(VERTICAL);
            radius = dpF(context, 18);
            setWillNotDraw(palette.cardShadow == Color.TRANSPARENT);
            shadow.setColor(palette.cardBackground);
            shadow.setShadowLayer(dpF(context, 10), 0, dpF(context, 2), palette.cardShadow);
        }

        @Override protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            for (int i = 0; i < getChildCount(); i++) {
                View child = getChildAt(i);
                if (!(child instanceof GroupCard) || child.getVisibility() != VISIBLE) continue;
                bounds.set(child.getLeft(), child.getTop(), child.getRight(), child.getBottom());
                buildSquirclePath(bounds, radius, outline);
                canvas.drawPath(outline, shadow);
            }
        }
    }

    private static class GroupCard extends LinearLayout {
        GroupCard(Context context, int bottomMarginDp) {
            super(context);
            setOrientation(VERTICAL);
            LinearLayout.LayoutParams lp = fullWidthParams(0);
            lp.setMargins(dp(context, 12), 0, dp(context, 12), dp(context, bottomMarginDp));
            setLayoutParams(lp);
        }
    }

    static LinearLayout createGroupCard(Context context, Palette palette, int bottomMarginDp) {
        LinearLayout card = new GroupCard(context, bottomMarginDp);
        card.setBackground(createCardBackground(context, palette, 18f, false));
        return card;
    }

    /**
     * Re-applies first/last visible row corners after rows are shown or hidden. Rows paint their
     * own background, so hiding a leading or trailing row otherwise leaves a square corner on the
     * new edge of the card. Dividers and preview blocks are left untouched.
     */
    static void refreshCardCorners(LinearLayout card, Palette palette) {
        if (card == null || palette == null) return;
        int first = -1;
        int last = -1;
        for (int i = 0; i < card.getChildCount(); i++) {
            View child = card.getChildAt(i);
            if (!isCardRow(child) || child.getVisibility() != View.VISIBLE) continue;
            if (first < 0) first = i;
            last = i;
        }
        for (int i = 0; i < card.getChildCount(); i++) {
            View child = card.getChildAt(i);
            if (!isCardRow(child)) continue;
            child.setBackground(createRowBackground(child.getContext(), palette, 18f,
                    i == first, i == last, true));
        }
    }

    private static boolean isCardRow(View child) {
        return child != null && child.getBackground() instanceof StateListDrawable;
    }

    /** The large status mark is clipped by the same outline used for the card background. */
    static final class ModuleStatusCard extends GroupCard {
        enum State { CHECKING, READY, WARNING }

        private final Palette palette;
        private final TextView title;
        private final TextView detail;
        private final Path clip = new Path();
        private final Paint ink;
        private State state;

        ModuleStatusCard(Context context, Palette palette, String version) {
            super(context, 12);
            this.palette = palette;
            ink = createIconPaint(context, palette.accent, 8f);
            setGravity(Gravity.CENTER_VERTICAL);
            setFocusable(true);
            setWillNotDraw(false);
            setMinimumHeight(dp(context, 108));
            setPaddingRelative(dp(context, 16), dp(context, 14), dp(context, 82), dp(context, 14));
            title = createLabel(context, null, 19f, 600, palette.textPrimary);
            addView(title, fullWidthParams(0));
            addView(createLabel(context, version, 13.5f, 400, palette.textSecondary),
                    fullWidthParams(dp(context, 3)));
            detail = createLabel(context, null, 13.5f, 400, palette.textPrimary);
            detail.setLineSpacing(dp(context, 3), 1f);
            addView(detail, fullWidthParams(dp(context, 12)));
            show(State.CHECKING, Messages.CHECKING.get(), Messages.CHECKING_MODULE.get());
        }

        void show(State next, String heading, String description) {
            title.setText(heading);
            detail.setText(description);
            if (state == next) return;
            state = next;
            int color = switch (next) {
                case READY -> palette.statusReady;
                case WARNING -> palette.statusWarn;
                case CHECKING -> palette.accent;
            };
            int fill = switch (next) {
                case READY -> palette.statusReadyBg;
                case WARNING -> palette.statusWarnBg;
                case CHECKING -> palette.accentSoftBg;
            };
            ink.setColor(color);
            int surface = blendColor(palette.cardBackground, fill | 0xFF000000,
                    Color.alpha(fill) / 255f);
            setBackground(createPillDrawable(getContext(), surface,
                    blendColor(surface, color, 0.1f), 18f, true));
            invalidate();
        }

        @Override public CharSequence getAccessibilityClassName() {
            return "android.widget.Button";
        }

        @Override protected void onSizeChanged(int w, int h, int oldw, int oldh) {
            super.onSizeChanged(w, h, oldw, oldh);
            buildSquirclePath(new RectF(0, 0, w, h), dpF(getContext(), 18f), clip);
        }

        @Override protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            int save = canvas.save();
            canvas.clipPath(clip);
            float r = dpF(getContext(), 40f);
            float cx = getLayoutDirection() == LAYOUT_DIRECTION_RTL ? r * .68f : getWidth() - r * .68f;
            float cy = getHeight() - r * .60f;
            canvas.translate(cx, cy);
            canvas.drawCircle(0, 0, r, ink);
            if (state == State.READY) {
                canvas.drawLine(-.48f * r, .02f * r, -.16f * r, .34f * r, ink);
                canvas.drawLine(-.16f * r, .34f * r, .5f * r, -.34f * r, ink);
            } else if (state == State.WARNING) {
                canvas.drawLine(0, -.46f * r, 0, .05f * r, ink);
                canvas.drawPoint(0, .4f * r, ink);
            } else {
                canvas.drawLine(0, -.48f * r, 0, 0, ink);
                canvas.drawLine(0, 0, .35f * r, .20f * r, ink);
            }
            canvas.restoreToCount(save);
        }
    }

    static View createInsetDivider(Context context, Palette palette) {
        View divider = new View(context);
        divider.setBackgroundColor(palette.divider);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, Math.max(1, dp(context, 0.5f)));
        lp.setMargins(dp(context, 16), 0, dp(context, 16), 0);
        divider.setLayoutParams(lp);
        return divider;
    }

    static void setRowDimmed(View row, boolean dimmed) {
        if (row != null) row.setAlpha(dimmed ? 0.62f : 1.0f);
    }

    static Typeface typeface(int weight) {
        return Typeface.create(Typeface.DEFAULT, weight, false);
    }

    static float dpF(Context context, float value) {
        return value * context.getResources().getDisplayMetrics().density;
    }

    static int dp(Context context, float value) {
        return Math.round(dpF(context, value));
    }

    static Drawable createCardBackground(Context context, Palette palette, float radiusDp, boolean interactive) {
        return createRowBackground(context, palette, radiusDp, true, true, interactive);
    }

    static Drawable createRowBackground(
            Context context,
            Palette palette,
            float radiusDp,
            boolean roundTop,
            boolean roundBottom,
            boolean interactive) {
        float topR = roundTop ? dpF(context, radiusDp) : 0f;
        float bottomR = roundBottom ? dpF(context, radiusDp) : 0f;
        return createSquircleBackground(palette.cardBackground, palette.cardPressed, topR, bottomR, interactive);
    }

    private static Drawable createMenuRowBackground(Palette palette) {
        ColorDrawable normal = new ColorDrawable(Color.TRANSPARENT);
        ColorDrawable pressed = new ColorDrawable(palette.dark ? 0x16FFFFFF : 0x0F000000);
        return makePressStates(normal, pressed);
    }

    static Drawable createPillDrawable(Context context, int fillColor, int pressedColor, float radiusDp, boolean interactive) {
        float radius = dpF(context, radiusDp);
        return createSquircleBackground(fillColor, pressedColor, radius, radius, interactive);
    }

    private static Drawable createSquircleBackground(
            int fillColor, int pressedColor, float topRadius, float bottomRadius, boolean interactive) {
        Drawable normal = new SquircleDrawable(fillColor, topRadius, bottomRadius, 0, 0f);
        if (!interactive) return normal;
        return makePressStates(normal, new SquircleDrawable(pressedColor, topRadius, bottomRadius, 0, 0f));
    }

    private static StateListDrawable makePressStates(Drawable normal, Drawable pressed) {
        StateListDrawable states = new StateListDrawable();
        states.setExitFadeDuration(120);
        states.addState(new int[]{android.R.attr.state_pressed, android.R.attr.state_enabled}, pressed);
        states.addState(new int[]{android.R.attr.state_activated, android.R.attr.state_enabled}, pressed);
        states.addState(new int[]{android.R.attr.state_focused, android.R.attr.state_enabled}, pressed);
        states.addState(new int[]{}, normal);
        return states;
    }

    static void buildSquirclePath(RectF rect, float radius, Path out) {
        buildSquirclePath(rect, radius, radius, out);
    }

    static void buildSquirclePath(RectF rect, float topRadius, float bottomRadius, Path out) {
        out.reset();
        float width = rect.width();
        float height = rect.height();
        if (width <= 0f || height <= 0f) {
            return;
        }
        float halfMin = Math.min(width, height) * 0.5f;
        float dt = Math.max(0f, Math.min(topRadius * 1.20f, halfMin));
        float db = Math.max(0f, Math.min(bottomRadius * 1.20f, halfMin));
        float k = 0.30f;
        float ct = dt * k;
        float cb = db * k;
        float l = rect.left;
        float t = rect.top;
        float r = rect.right;
        float b = rect.bottom;

        out.moveTo(l + dt, t);
        out.lineTo(r - dt, t);
        if (dt > 0f) {
            out.cubicTo(r - ct, t, r, t + ct, r, t + dt);
        }
        out.lineTo(r, b - db);
        if (db > 0f) {
            out.cubicTo(r, b - cb, r - cb, b, r - db, b);
        }
        out.lineTo(l + db, b);
        if (db > 0f) {
            out.cubicTo(l + cb, b, l, b - cb, l, b - db);
        }
        out.lineTo(l, t + dt);
        if (dt > 0f) {
            out.cubicTo(l, t + ct, l + ct, t, l + dt, t);
        }
        out.close();
    }

    static int blendColor(int from, int to, float fraction) {
        float t = Math.max(0f, Math.min(1f, fraction));
        int a = Math.round(Color.alpha(from) + (Color.alpha(to) - Color.alpha(from)) * t);
        int r = Math.round(Color.red(from) + (Color.red(to) - Color.red(from)) * t);
        int g = Math.round(Color.green(from) + (Color.green(to) - Color.green(from)) * t);
        int b = Math.round(Color.blue(from) + (Color.blue(to) - Color.blue(from)) * t);
        return Color.argb(a, r, g, b);
    }

    static int withAlpha(int color, float alphaScale) {
        int alpha = Math.round(Color.alpha(color) * Math.max(0f, Math.min(1f, alphaScale)));
        return Color.argb(alpha, Color.red(color), Color.green(color), Color.blue(color));
    }

    static final class SwitchRowParts {
        final LinearLayout row;
        final TextView summary;
        final HyperSwitchView toggle;
        private boolean mBusy;

        SwitchRowParts(LinearLayout row, TextView summary, HyperSwitchView toggle) {
            this.row = row;
            this.summary = summary;
            this.toggle = toggle;
        }

        boolean isBusy() {
            return mBusy;
        }

        void setBusy(boolean busy) {
            mBusy = busy;
            row.setClickable(!busy);
        }
    }

    private static LinearLayout createInteractiveRow(
            Context context, Palette palette, boolean roundTop, boolean roundBottom, int minHeightDp) {
        LinearLayout row = createCenteredRow(context);
        row.setBackground(createRowBackground(context, palette, 18f, roundTop, roundBottom, true));
        row.setPadding(dp(context, 16), dp(context, 16), dp(context, 16), dp(context, 16));
        row.setMinimumHeight(dp(context, minHeightDp));
        row.setClickable(true);
        row.setFocusable(true);
        return row;
    }

    private static TextView addRowSummary(Context context, Palette palette,
            LinearLayout parent, String text) {
        TextView summary = createText(context, text, 13.5f, 400, palette.textSecondary);
        summary.setLineSpacing(dp(context, 3), 1.0f);
        parent.addView(summary, fullWidthParams(dp(context, 5)));
        return summary;
    }

    static SwitchRowParts createSwitchRow(
            Context context,
            Palette palette,
            String titleText,
            String summaryText,
            boolean initialChecked,
            boolean roundTop,
            boolean roundBottom) {
        LinearLayout row = createInteractiveRow(context, palette, roundTop, roundBottom,
                TextUtils.isEmpty(summaryText) ? 60 : 72);
        LinearLayout textCol = new LinearLayout(context);
        textCol.setOrientation(LinearLayout.VERTICAL);
        textCol.addView(createLabel(context, titleText, 16.5f, 500, palette.textPrimary));
        TextView summary = addRowSummary(context, palette, textCol, summaryText);
        if (TextUtils.isEmpty(summaryText)) summary.setVisibility(View.GONE);
        row.addView(textCol, weightedParams(dp(context, 16)));

        HyperSwitchView toggle = new HyperSwitchView(context, palette);
        toggle.setChecked(initialChecked, false);
        toggle.setDuplicateParentStateEnabled(true);
        toggle.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        row.addView(toggle, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        row.setAccessibilityDelegate(new View.AccessibilityDelegate() {
            @Override
            @SuppressWarnings("deprecation")
            public void onInitializeAccessibilityNodeInfo(View host, AccessibilityNodeInfo info) {
                super.onInitializeAccessibilityNodeInfo(host, info);
                info.setClassName("android.widget.Switch");
                info.setCheckable(true);
                info.setChecked(toggle.isChecked());
            }
        });

        return new SwitchRowParts(row, summary, toggle);
    }

    record FeatureRow(LinearLayout row, TextView summary, TextView badge, Palette palette) {
        void showStatus(boolean enabled) {
            row.setStateDescription(enabled ? Messages.FEATURE_ON.get() : Messages.FEATURE_OFF.get());
            String label = enabled ? Messages.FEATURE_BADGE_ON.get() : Messages.FEATURE_BADGE_OFF.get();
            if (TextUtils.equals(badge.getText(), label)) return;
            badge.setText(label);
            badge.setTextColor(enabled ? palette.badgeAccentText : palette.textSecondary);
            int fill = enabled ? palette.accentSoftBg : palette.secondaryBtnBg;
            badge.setBackground(createPillDrawable(row.getContext(), fill, fill, 6f, false));
            badge.setVisibility(View.VISIBLE);
        }
    }

    static FeatureRow createFeatureRow(Context context, Palette palette, String name,
            String description, boolean roundTop, boolean roundBottom) {
        LinearLayout row = createInteractiveRow(context, palette, roundTop, roundBottom, 72);
        row.setPadding(dp(context, 16), dp(context, 11), dp(context, 16), dp(context, 11));
        LinearLayout labels = new LinearLayout(context);
        labels.setOrientation(LinearLayout.VERTICAL);
        LinearLayout titleLine = createCenteredRow(context);
        titleLine.setBaselineAligned(false);
        int wrap = ViewGroup.LayoutParams.WRAP_CONTENT;
        // Let a long title wrap while keeping the badge next to a short title.
        titleLine.addView(createLabel(context, name, 16.5f, 500, palette.textPrimary),
                new LinearLayout.LayoutParams(wrap, wrap, 1f));
        TextView badge = createLabel(context, null, 11.5f, 500, palette.textSecondary);
        badge.setVisibility(View.GONE);
        badge.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        badge.setGravity(Gravity.CENTER);
        badge.setMinHeight(dp(context, 18));
        badge.setPadding(dp(context, 6), dp(context, 1), dp(context, 6), dp(context, 1));
        LinearLayout.LayoutParams badgeLp = new LinearLayout.LayoutParams(wrap, wrap);
        badgeLp.setMarginStart(dp(context, 8));
        titleLine.addView(badge, badgeLp);
        labels.addView(titleLine, wrap, wrap);
        TextView summary = addRowSummary(context, palette, labels, description);
        row.addView(labels, weightedParams(dp(context, 8)));
        row.addView(new ChevronView(context, palette.textTertiary), dp(context, 16), dp(context, 16));
        return new FeatureRow(row, summary, badge, palette);
    }

    static final class NavRowParts {
        final LinearLayout row;
        final TextView title;
        final TextView summary;
        final StatusDotView statusDot;
        final TextView value;
        final View chevron;

        NavRowParts(
                LinearLayout row,
                TextView title,
                TextView summary,
                StatusDotView statusDot,
                TextView value,
                View chevron) {
            this.row = row;
            this.title = title;
            this.summary = summary;
            this.statusDot = statusDot;
            this.value = value;
            this.chevron = chevron;
        }
    }

    static NavRowParts createNavRow(
            Context context,
            Palette palette,
            String titleText,
            String summaryText,
            String valueText,
            boolean withStatusDot,
            boolean roundTop,
            boolean roundBottom) {
        return createIndicatorRow(
                context, palette, titleText, summaryText, valueText,
                withStatusDot, roundTop, roundBottom, false);
    }

    /**
     * HyperOS 4 dropdown preference row with trailing current value and up/down double chevron.
     */
    static NavRowParts createDropdownRow(
            Context context,
            Palette palette,
            String titleText,
            String summaryText,
            String valueText,
            boolean roundTop,
            boolean roundBottom) {
        return createIndicatorRow(
                context, palette, titleText, summaryText, valueText,
                false, roundTop, roundBottom, true);
    }

    private static NavRowParts createIndicatorRow(
            Context context,
            Palette palette,
            String titleText,
            String summaryText,
            String valueText,
            boolean withStatusDot,
            boolean roundTop,
            boolean roundBottom,
            boolean dropdown) {
        int minH = summaryText != null && !summaryText.isEmpty() ? 72 : 58;
        LinearLayout row = createInteractiveRow(context, palette, roundTop, roundBottom, minH);
        row.setOrientation(LinearLayout.VERTICAL);
        LinearLayout titleLine = createCenteredRow(context);
        TextView title = createLabel(context, titleText, 16.5f, 500, palette.textPrimary);
        titleLine.addView(title, weightedParams(dp(context, 12)));
        row.addView(titleLine, fullWidthParams(0));
        TextView summary = addRowSummary(context, palette, row, summaryText);
        if (TextUtils.isEmpty(summaryText)) summary.setVisibility(View.GONE);

        StatusDotView dot = null;
        if (withStatusDot) {
            dot = new StatusDotView(context, palette.statusWarn);
            LinearLayout.LayoutParams dotLp = new LinearLayout.LayoutParams(
                    dp(context, 7), dp(context, 7));
            dotLp.setMarginEnd(dp(context, 6));
            titleLine.addView(dot, dotLp);
        }

        TextView value = createLabel(context, null, 14f, 400, palette.textSecondary);
        // Leave room for the title even with long model names or large fonts.
        value.setMaxWidth(Math.min(dp(context, 180), context.getResources().getDisplayMetrics().widthPixels / 3));
        value.setGravity(Gravity.END);
        if (valueText != null && !valueText.isEmpty()) {
            value.setText(valueText);
        } else {
            value.setVisibility(View.GONE);
        }
        LinearLayout.LayoutParams valueLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        valueLp.setMarginEnd(dp(context, 6));
        titleLine.addView(value, valueLp);

        View indicator = dropdown ? new DropdownChevronView(context, palette.textTertiary)
                : new ChevronView(context, palette.textTertiary);
        titleLine.addView(indicator, new LinearLayout.LayoutParams(
                dp(context, 16), dp(context, dropdown ? 18 : 16)));

        return new NavRowParts(row, title, summary, dot, value, indicator);
    }

    record ChoiceItem(String label, String subtitle) {
        ChoiceItem(String label) {
            this(label, null);
        }

        boolean hasSubtitle() {
            return subtitle != null && !subtitle.isEmpty();
        }
    }

    interface IntSelectionCallback {
        void onSelected(int index);
    }

    /**
     * HyperOS 4 native floating anchored dropdown option menu (no dim scrim, no header/cancel,
     * right-aligned to the 28dp content edge, auto-flips upward near the bottom edge, and keeps
     * the anchor row highlighted while open).
     */
    static PopupWindow showChoiceMenu(
            Activity activity,
            Palette palette,
            View anchor,
            List<ChoiceItem> items,
            int selectedIndex,
            IntSelectionCallback callback) {
        if (activity == null || anchor == null || items == null || items.isEmpty()
                || activity.isFinishing() || activity.isDestroyed()
                || !anchor.isAttachedToWindow() || anchor.getWindowToken() == null
                || anchor.isActivated()) {
            return null;
        }

        boolean hasSubtitles = false;
        for (ChoiceItem item : items) {
            if (item.hasSubtitle()) {
                hasSubtitles = true;
                break;
            }
        }

        FrameLayout backdrop = new FrameLayout(activity);
        backdrop.setClipChildren(false);
        backdrop.setClipToPadding(false);
        backdrop.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);

        SquircleMenuCard card = new SquircleMenuCard(activity, palette, 20f);
        card.setClickable(true);
        card.setVisibility(View.INVISIBLE);

        ScrollView scroll = new ScrollView(activity);
        scroll.setVerticalScrollBarEnabled(false);
        scroll.setOverScrollMode(View.OVER_SCROLL_IF_CONTENT_SCROLLS);

        LinearLayout list = new LinearLayout(activity);
        list.setOrientation(LinearLayout.VERTICAL);
        scroll.addView(list, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        card.addView(scroll, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        backdrop.addView(card, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.TOP | Gravity.LEFT));

        AnimatedMenuPopup popup = new AnimatedMenuPopup(activity, anchor, backdrop, card);

        int padStart = dp(activity, 20);
        int padEnd = dp(activity, 18);
        int textCheckGap = dp(activity, 16);
        int checkSize = dp(activity, 18);
        int chromeWidthPx = padStart + textCheckGap + checkSize + padEnd + dp(activity, 4);
        float maxNaturalRowWidthPx = 0f;

        for (int i = 0; i < items.size(); i++) {
            final int index = i;
            ChoiceItem item = items.get(i);
            boolean selected = i == selectedIndex;
            boolean isFirst = i == 0;
            boolean isLast = i == items.size() - 1;
            boolean itemHasSub = item.hasSubtitle();

            LinearLayout row = createCenteredRow(activity);
            row.setBackground(createMenuRowBackground(palette));
            int padTop = dp(activity, (itemHasSub ? 11 : 13) + (isFirst ? 6 : 0));
            int padBottom = dp(activity, (itemHasSub ? 11 : 13) + (isLast ? 6 : 0));
            row.setPadding(padStart, padTop, padEnd, padBottom);
            row.setMinimumHeight(dp(activity,
                    (itemHasSub ? 56 : 48) + (isFirst ? 6 : 0) + (isLast ? 6 : 0)));
            row.setClickable(true);
            row.setFocusable(true);

            LinearLayout col = new LinearLayout(activity);
            col.setOrientation(LinearLayout.VERTICAL);

            TextView label = createLabel(activity, item.label, hasSubtitles ? 15.5f : 16f,
                    selected ? 500 : 400, selected ? palette.accent : palette.textPrimary);
            col.addView(label);

            float textW = label.getPaint().measureText(item.label);

            if (itemHasSub) {
                TextView sub = createText(activity, item.subtitle, 12.5f, 400, palette.textSecondary);
                sub.setLineSpacing(dp(activity, 2), 1.0f);
                col.addView(sub, fullWidthParams(dp(activity, 3)));
                textW = Math.max(textW, sub.getPaint().measureText(item.subtitle));
            }

            maxNaturalRowWidthPx = Math.max(maxNaturalRowWidthPx, textW + chromeWidthPx);

            row.addView(col, weightedParams(textCheckGap));

            CheckMarkView check = new CheckMarkView(activity, palette.accent);
            check.setVisibility(selected ? View.VISIBLE : View.INVISIBLE);
            row.addView(check, new LinearLayout.LayoutParams(checkSize, checkSize));

            row.setAccessibilityDelegate(new View.AccessibilityDelegate() {
                @Override
                @SuppressWarnings("deprecation")
                public void onInitializeAccessibilityNodeInfo(View host, AccessibilityNodeInfo info) {
                    super.onInitializeAccessibilityNodeInfo(host, info);
                    info.setCheckable(true);
                    info.setChecked(selected);
                }
            });

            row.setOnClickListener(v -> {
                if (popup.isDismissing()) return;
                v.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
                popup.dismiss();
                if (callback != null) callback.onSelected(index);
            });
            list.addView(row, fullWidthParams(0));
        }

        backdrop.setOnTouchListener((v, event) -> {
            if (event.getAction() == MotionEvent.ACTION_DOWN) {
                popup.dismiss();
                return true;
            }
            return false;
        });

        final boolean menuHasSubtitles = hasSubtitles;
        final float desiredNaturalWidthPx = maxNaturalRowWidthPx;
        backdrop.getViewTreeObserver().addOnPreDrawListener(new ViewTreeObserver.OnPreDrawListener() {
            @Override
            public boolean onPreDraw() {
                if (!popup.isShowing()) {
                    if (backdrop.getViewTreeObserver().isAlive()) {
                        backdrop.getViewTreeObserver().removeOnPreDrawListener(this);
                    }
                    return true;
                }
                int backdropW = backdrop.getWidth();
                int backdropH = backdrop.getHeight();
                if (backdropW <= 0 || backdropH <= 0) {
                    return true;
                }
                if (backdrop.getViewTreeObserver().isAlive()) {
                    backdrop.getViewTreeObserver().removeOnPreDrawListener(this);
                }

                int[] rootLoc = new int[2];
                int[] anchorLoc = new int[2];
                int[] decorLoc = new int[2];
                backdrop.getLocationOnScreen(rootLoc);
                anchor.getLocationOnScreen(anchorLoc);
                View decor = activity.getWindow().getDecorView();
                decor.getLocationOnScreen(decorLoc);

                WindowInsets rootInsets = decor.getRootWindowInsets();
                Insets bars = rootInsets != null
                        ? rootInsets.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout())
                        : Insets.NONE;
                int edgePad = dp(activity, 12);
                int safeLeft = Math.max(edgePad, (decorLoc[0] + bars.left) - rootLoc[0] + edgePad);
                int safeTop = Math.max(edgePad, (decorLoc[1] + bars.top) - rootLoc[1] + edgePad);
                int safeRight = Math.min(backdropW - edgePad,
                        (decorLoc[0] + decor.getWidth() - bars.right) - rootLoc[0] - edgePad);
                int safeBottom = Math.min(backdropH - edgePad,
                        (decorLoc[1] + decor.getHeight() - bars.bottom) - rootLoc[1] - edgePad);
                if (safeRight <= safeLeft) {
                    safeLeft = edgePad;
                    safeRight = Math.max(edgePad + dp(activity, 160), backdropW - edgePad);
                }
                if (safeBottom <= safeTop) {
                    safeTop = edgePad;
                    safeBottom = Math.max(edgePad + dp(activity, 120), backdropH - edgePad);
                }

                int availW = safeRight - safeLeft;
                int minW = dp(activity, menuHasSubtitles ? 224 : 200);
                int maxW = Math.min(dp(activity, menuHasSubtitles ? 280 : 264), availW);
                int cardW = Math.min(maxW, Math.max(Math.min(minW, maxW), (int) Math.ceil(desiredNaturalWidthPx)));

                list.measure(
                        View.MeasureSpec.makeMeasureSpec(cardW, View.MeasureSpec.EXACTLY),
                        View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
                int naturalH = list.getMeasuredHeight();

                int anchorRight = (anchorLoc[0] - rootLoc[0]) + anchor.getWidth();
                int anchorTop = anchorLoc[1] - rootLoc[1];
                int anchorH = Math.max(1, anchor.getHeight());
                int anchorBottom = anchorTop + anchorH;

                int desiredLeft = anchorRight - dp(activity, 16) - cardW;
                int popupLeft = Math.max(safeLeft, Math.min(desiredLeft, safeRight - cardW));

                int overlapInset = Math.min(dp(activity, 15), Math.round(anchorH * 0.28f));
                int downTop = anchorTop + overlapInset;
                int upBottom = anchorBottom - overlapInset;
                int spaceBelow = Math.max(0, safeBottom - downTop);
                int spaceAbove = Math.max(0, upBottom - safeTop);
                int maxSafeH = Math.max(dp(activity, 100), safeBottom - safeTop);

                boolean openUpward;
                int finalH;
                int popupTop;
                if (naturalH <= spaceBelow) {
                    openUpward = false;
                    finalH = naturalH;
                    popupTop = downTop;
                } else if (naturalH <= spaceAbove) {
                    openUpward = true;
                    finalH = naturalH;
                    popupTop = upBottom - finalH;
                } else {
                    openUpward = spaceAbove > spaceBelow;
                    int bestSpace = Math.max(spaceBelow, spaceAbove);
                    finalH = Math.min(naturalH, Math.min(maxSafeH, Math.max(dp(activity, 120), bestSpace)));
                    popupTop = openUpward ? (upBottom - finalH) : downTop;
                }
                popupTop = Math.max(safeTop, Math.min(popupTop, safeBottom - finalH));

                FrameLayout.LayoutParams cardLp = new FrameLayout.LayoutParams(
                        cardW, finalH, Gravity.TOP | Gravity.LEFT);
                cardLp.leftMargin = popupLeft;
                cardLp.topMargin = popupTop;
                card.setLayoutParams(cardLp);
                popup.setOpenUpward(openUpward);
                card.setVisibility(View.VISIBLE);

                card.setPivotX(Math.max(cardW * 0.5f, cardW - dpF(activity, 24f)));
                card.setPivotY(openUpward
                        ? Math.max(0f, finalH - dpF(activity, 20f))
                        : Math.min(finalH, dpF(activity, 20f)));

                if (ValueAnimator.areAnimatorsEnabled()) {
                    card.setAlpha(0f);
                    card.setScaleX(0.84f);
                    card.setScaleY(0.84f);
                    card.setTranslationY(dpF(activity, openUpward ? 8f : -8f));
                    card.animate()
                            .alpha(1f)
                            .scaleX(1f)
                            .scaleY(1f)
                            .translationY(0f)
                            .setDuration(220L)
                            .setInterpolator(HYPER_EASE)
                            .start();
                } else {
                    card.setAlpha(1f);
                    card.setScaleX(1f);
                    card.setScaleY(1f);
                    card.setTranslationY(0f);
                }

                if (finalH < naturalH && selectedIndex >= 0 && selectedIndex < list.getChildCount()) {
                    scroll.post(() -> {
                        View sel = list.getChildAt(selectedIndex);
                        if (sel != null) {
                            scroll.scrollTo(0, Math.max(0, sel.getTop() - dp(activity, 12)));
                        }
                    });
                }
                return false;
            }
        });

        anchor.setActivated(true);
        try {
            popup.showAtLocation(anchor, Gravity.NO_GRAVITY, 0, 0);
        } catch (RuntimeException ignored) {
            popup.dismissImmediately();
            return null;
        }
        return popup;
    }

    /**
     * HyperOS floating bottom-anchored confirmation dialog.
     */
    static Dialog showConfirmDialog(
            Activity activity,
            Palette palette,
            String titleText,
            String messageText,
            String confirmText,
            boolean destructive,
            Runnable onConfirm) {
        return showMessageSheet(activity, palette, titleText, messageText, true, Messages.CANCEL.get(), confirmText,
                destructive ? CapsuleStyle.DANGER_SOFT : CapsuleStyle.PRIMARY_BLUE, onConfirm);
    }

    static Dialog showMessageSheet(Activity activity, Palette palette, String titleText, String messageText,
            boolean centered, String closeText, String actionText, CapsuleStyle style, Runnable action) {
        Dialog dialog = createBottomSheetDialog(activity);
        LinearLayout sheet = createDialogCard(activity, palette);
        TextView title = createLabel(activity, titleText, 17.5f, 500, palette.textPrimary);
        title.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams titleLp = fullWidthParams(0);
        titleLp.setMargins(dp(activity, 22), dp(activity, 22), dp(activity, 22), dp(activity, centered ? 10 : 12));
        sheet.addView(title, titleLp);

        TextView msg = createText(activity, messageText, 14f, 400, palette.textSecondary);
        msg.setLineSpacing(dp(activity, centered ? 3 : 4), 1.0f);
        if (centered) msg.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams msgLp = fullWidthParams(0);
        msgLp.setMargins(dp(activity, 24), 0, dp(activity, 24), dp(activity, 20));
        sheet.addView(msg, msgLp);

        LinearLayout.LayoutParams rowLp = fullWidthParams(0);
        rowLp.setMargins(dp(activity, 20), 0, dp(activity, 20), dp(activity, 20));
        sheet.addView(createSheetButtons(activity, palette, dialog, closeText, null, actionText, style, action), rowLp);

        ScrollView scroll = new ScrollView(activity);
        scroll.addView(sheet);
        attachBottomSheetContent(activity, dialog, scroll);
        dialog.show();
        return dialog;
    }

    static void setPathText(TextView view, String path) {
        view.setSingleLine(false);
        view.setHorizontallyScrolling(false);
        view.setBreakStrategy(android.text.Layout.BREAK_STRATEGY_SIMPLE);
        view.setTextDirection(View.TEXT_DIRECTION_LTR);
        view.setText(path.replace("/", "/\u200B").replace("\\", "\\\u200B"));
        view.setContentDescription(path);
    }

    static void setWrappingPathValue(Context context, NavRowParts parts, String path) {
        if (parts.title.getParent() instanceof View textCol) {
            LinearLayout.LayoutParams textLp = (LinearLayout.LayoutParams) textCol.getLayoutParams();
            if (textLp != null) {
                textLp.width = ViewGroup.LayoutParams.WRAP_CONTENT;
                textLp.weight = 0f;
                textCol.setLayoutParams(textLp);
            }
        }
        LinearLayout.LayoutParams valueLp = (LinearLayout.LayoutParams) parts.value.getLayoutParams();
        if (valueLp != null) {
            valueLp.width = 0;
            valueLp.weight = 1f;
            parts.value.setLayoutParams(valueLp);
        }
        parts.value.setMaxWidth(Integer.MAX_VALUE);
        parts.value.setGravity(Gravity.END);
        parts.value.setLineSpacing(dp(context, 2), 1.0f);
        parts.value.setHyphenationFrequency(android.text.Layout.HYPHENATION_FREQUENCY_NONE);
        setPathText(parts.value, path);
        parts.value.setBreakStrategy(android.text.Layout.BREAK_STRATEGY_BALANCED);
        parts.value.setVisibility(View.VISIBLE);
    }

    static Dialog createBottomSheetDialog(Activity activity) {
        Dialog dialog = new Dialog(activity);
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
        dialog.setCanceledOnTouchOutside(true);
        return dialog;
    }

    static LinearLayout createDialogCard(Context context, Palette palette) {
        LinearLayout sheet = new LinearLayout(context);
        sheet.setOrientation(LinearLayout.VERTICAL);
        sheet.setBackground(new SquircleDrawable(
                palette.dialogBackground, dpF(context, 22f), dpF(context, 22f), 0, 0f));
        return sheet;
    }

    static LinearLayout createDetailSheet(Context context, Palette palette, String titleText, TextView badge) {
        LinearLayout sheet = createDialogCard(context, palette);
        sheet.setPadding(dp(context, 20), dp(context, 22), dp(context, 20), dp(context, 20));
        LinearLayout header = createCenteredRow(context);
        TextView title = createLabel(context, titleText, 19f, 500, palette.textPrimary);
        header.addView(title, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        if (badge != null) {
            LinearLayout.LayoutParams badgeLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            badgeLp.setMarginStart(dp(context, 8));
            header.addView(badge, badgeLp);
        }
        sheet.addView(header, fullWidthParams(0));
        return sheet;
    }

    static LinearLayout createSheetInfoBox(Context context, Palette palette) {
        LinearLayout box = new LinearLayout(context);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setBackground(new SquircleDrawable(palette.previewStageBg,
                dpF(context, 14f), dpF(context, 14f), palette.previewStageBorder, dpF(context, 0.8f)));
        box.setPadding(dp(context, 14), dp(context, 12), dp(context, 14), dp(context, 12));
        box.setLayoutParams(fullWidthParams(dp(context, 14)));
        return box;
    }

    static View.OnClickListener dismissAndRun(Dialog dialog, Runnable action) {
        return view -> {
            view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
            dialog.dismiss();
            if (action != null) action.run();
        };
    }

    static LinearLayout createSheetButtons(Context context, Palette palette, Dialog dialog,
            String secondaryText, Runnable onSecondary, String primaryText, CapsuleStyle style, Runnable onPrimary) {
        LinearLayout buttons = new LinearLayout(context);
        buttons.setOrientation(LinearLayout.HORIZONTAL);
        buttons.setGravity(Gravity.CENTER_VERTICAL);
        TextView secondary = createSheetButton(context, palette, secondaryText, CapsuleStyle.SECONDARY_GRAY);
        secondary.setOnClickListener(onSecondary == null ? view -> dialog.dismiss() : dismissAndRun(dialog, onSecondary));
        LinearLayout.LayoutParams left = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        left.setMarginEnd(dp(context, 10));
        buttons.addView(secondary, left);
        TextView primary = createSheetButton(context, palette, primaryText, style);
        primary.setOnClickListener(dismissAndRun(dialog, onPrimary));
        buttons.addView(primary, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        return buttons;
    }

    static void attachBottomSheetContent(Activity activity, Dialog dialog, View sheetCard) {
        FrameLayout wrapper = new FrameLayout(activity);
        int padH = dp(activity, 12);
        int padB = dp(activity, 12);
        wrapper.setPadding(padH, 0, padH, padB);
        wrapper.addView(sheetCard, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        dialog.setContentView(wrapper);

        Window window = dialog.getWindow();
        if (window != null) {
            window.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
            window.setGravity(Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
            int screenW = activity.getResources().getDisplayMetrics().widthPixels;
            int maxW = dp(activity, 520);
            window.setLayout(Math.min(screenW, maxW), ViewGroup.LayoutParams.WRAP_CONTENT);
            window.setDimAmount(isNightMode(activity) ? 0.65f : 0.36f);
        }
    }

    private static TextView createButtonLabel(Context context, String text, float sizeSp) {
        TextView btn = new TextView(context);
        btn.setText(text);
        btn.setGravity(Gravity.CENTER);
        btn.setTextSize(TypedValue.COMPLEX_UNIT_SP, sizeSp);
        btn.setTypeface(typeface(500));
        btn.setIncludeFontPadding(false);
        return btn;
    }

    static TextView createSheetButton(Context context, Palette palette, String text, CapsuleStyle style) {
        TextView btn = createButtonLabel(context, text, 15f);
        btn.setMinimumHeight(dp(context, 46));
        btn.setClickable(true);
        btn.setFocusable(true);
        applyCapsuleStyle(context, palette, btn, style, 23f);
        return btn;
    }

    static TextView createCapsuleButton(Context context, Palette palette, String text, CapsuleStyle style) {
        TextView btn = createButtonLabel(context, text, 13.5f);
        btn.setMinWidth(dp(context, 68));
        btn.setMinimumHeight(dp(context, 32));
        btn.setPadding(dp(context, 14), 0, dp(context, 14), 0);
        applyCapsuleStyle(context, palette, btn, style, 16f);
        return btn;
    }

    static void applyCapsuleStyle(
            Context context,
            Palette palette,
            TextView view,
            CapsuleStyle style,
            float radiusDp) {
        view.setTextColor(switch (style) {
            case PRIMARY_BLUE -> Color.WHITE;
            case SOFT_BLUE -> palette.accent;
            case SOFT_GREEN_TAG -> palette.statusReady;
            case SOFT_AMBER_TAG -> palette.statusWarn;
            case DANGER_SOFT -> palette.danger;
            case SECONDARY_GRAY -> palette.textPrimary;
        });
        String styleKey = style.name() + ":" + radiusDp;
        if (styleKey.equals(view.getTag())) return;
        view.setTag(styleKey);
        view.setBackground(switch (style) {
            case PRIMARY_BLUE -> createPillDrawable(context, palette.accent, palette.accentPressed, radiusDp, true);
            case SOFT_BLUE -> createPillDrawable(context, palette.accentSoftBg, palette.accentSoftPressed, radiusDp, true);
            case SOFT_GREEN_TAG -> createPillDrawable(context, palette.statusReadyBg, palette.statusReadyBg, radiusDp, false);
            case SOFT_AMBER_TAG -> createPillDrawable(context, palette.statusWarnBg, palette.statusWarnBg, radiusDp, false);
            case DANGER_SOFT -> createPillDrawable(context, palette.dangerSoftBg, palette.dangerSoftPressed, radiusDp, true);
            case SECONDARY_GRAY -> createPillDrawable(context, palette.secondaryBtnBg, palette.secondaryBtnPressed, radiusDp, true);
        });
    }

    static TextView createInlineBadge(Context context, Palette palette, String text, boolean accent) {
        TextView badge = createLabel(context, text, 11f, 500, accent ? palette.accent : palette.statusReady);
        badge.setPadding(dp(context, 7), dp(context, 2.5f), dp(context, 7), dp(context, 2.5f));
        badge.setBackground(createPillDrawable(
                context,
                accent ? palette.accentSoftBg : palette.statusReadyBg,
                accent ? palette.accentSoftBg : palette.statusReadyBg,
                7f,
                false));
        return badge;
    }

    static final class SquircleDrawable extends Drawable {
        private final Paint mFillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint mStrokePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path mPath = new Path();
        private final RectF mBoundsF = new RectF();
        private final int mBaseFillColor;
        private final int mBaseStrokeColor;
        private final float mTopRadius;
        private final float mBottomRadius;
        private final float mStrokeWidth;
        private int mDrawableAlpha = 255;

        SquircleDrawable(
                int fillColor,
                float topRadiusPx,
                float bottomRadiusPx,
                int strokeColor,
                float strokeWidthPx) {
            mBaseFillColor = fillColor;
            mBaseStrokeColor = strokeColor;
            mTopRadius = topRadiusPx;
            mBottomRadius = bottomRadiusPx;
            mStrokeWidth = strokeWidthPx;
            mFillPaint.setStyle(Paint.Style.FILL);
            mStrokePaint.setStyle(Paint.Style.STROKE);
            mStrokePaint.setStrokeWidth(strokeWidthPx);
            applyEffectiveAlpha();
        }

        private void applyEffectiveAlpha() {
            int fillA = (Color.alpha(mBaseFillColor) * mDrawableAlpha) / 255;
            mFillPaint.setColor(Color.argb(
                    fillA,
                    Color.red(mBaseFillColor),
                    Color.green(mBaseFillColor),
                    Color.blue(mBaseFillColor)));
            int strokeA = (Color.alpha(mBaseStrokeColor) * mDrawableAlpha) / 255;
            mStrokePaint.setColor(Color.argb(
                    strokeA,
                    Color.red(mBaseStrokeColor),
                    Color.green(mBaseStrokeColor),
                    Color.blue(mBaseStrokeColor)));
        }

        @Override
        protected void onBoundsChange(Rect bounds) {
            super.onBoundsChange(bounds);
            float inset = mStrokeWidth * 0.5f;
            mBoundsF.set(
                    bounds.left + inset,
                    bounds.top + inset,
                    bounds.right - inset,
                    bounds.bottom - inset);
            buildSquirclePath(mBoundsF, mTopRadius, mBottomRadius, mPath);
        }

        @Override
        public void draw(Canvas canvas) {
            if (!mPath.isEmpty()) {
                if (Color.alpha(mFillPaint.getColor()) > 0) {
                    canvas.drawPath(mPath, mFillPaint);
                }
                if (mStrokeWidth > 0f && Color.alpha(mStrokePaint.getColor()) > 0) {
                    canvas.drawPath(mPath, mStrokePaint);
                }
            }
        }

        @Override
        public void setAlpha(int alpha) {
            mDrawableAlpha = Math.max(0, Math.min(255, alpha));
            applyEffectiveAlpha();
            invalidateSelf();
        }

        @Override
        public void setColorFilter(ColorFilter colorFilter) {
            mFillPaint.setColorFilter(colorFilter);
            mStrokePaint.setColorFilter(colorFilter);
            invalidateSelf();
        }

        @Override
        @SuppressWarnings("deprecation")
        public int getOpacity() {
            return PixelFormat.TRANSLUCENT;
        }
    }

    private static Paint createIconPaint(Context context, int color, float widthDp) {
        Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        paint.setStyle(Paint.Style.STROKE);
        paint.setColor(color);
        paint.setStrokeWidth(dpF(context, widthDp));
        paint.setStrokeCap(Paint.Cap.ROUND);
        paint.setStrokeJoin(Paint.Join.ROUND);
        return paint;
    }

    private abstract static class PathIconView extends View {
        private final Paint mPaint;
        private final Path mPath = new Path();

        PathIconView(Context context, int color, float widthDp) {
            super(context);
            mPaint = createIconPaint(context, color, widthDp);
            setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        }

        @Override
        protected final void onDraw(Canvas canvas) {
            if (getWidth() <= 0 || getHeight() <= 0) return;
            mPath.reset();
            buildPath(mPath, getWidth(), getHeight());
            canvas.drawPath(mPath, mPaint);
        }

        abstract void buildPath(Path path, float width, float height);
    }

    static final class ChevronView extends PathIconView {
        ChevronView(Context context, int color) {
            super(context, color, 1.6f);
        }

        @Override
        void buildPath(Path path, float width, float height) {
            float cx = width * 0.52f;
            float cy = height * 0.5f;
            float dx = dpF(getContext(), 2.8f);
            float dy = dpF(getContext(), 4.6f);
            path.moveTo(cx - dx, cy - dy);
            path.lineTo(cx + dx, cy);
            path.lineTo(cx - dx, cy + dy);
        }
    }

    /**
     * HyperOS 4 stacked up/down double chevron indicator for dropdown preference rows.
     */
    static final class DropdownChevronView extends PathIconView {
        DropdownChevronView(Context context, int color) {
            super(context, color, 1.55f);
        }

        @Override
        void buildPath(Path path, float width, float height) {
            float cx = width * 0.5f;
            float cy = height * 0.5f;
            float dx = dpF(getContext(), 3.8f);
            float dy = dpF(getContext(), 3.5f);
            float gapHalf = dpF(getContext(), 2.5f);
            path.moveTo(cx - dx, cy - gapHalf);
            path.lineTo(cx, cy - gapHalf - dy);
            path.lineTo(cx + dx, cy - gapHalf);
            path.moveTo(cx - dx, cy + gapHalf);
            path.lineTo(cx, cy + gapHalf + dy);
            path.lineTo(cx + dx, cy + gapHalf);
        }
    }

    /**
     * Floating continuous-curvature squircle surface for HyperOS 4 anchored dropdown menus,
     * pairing hardware elevation shadow with exact squircle child clipping and a subtle hairline rim.
     */
    private static final class SquircleMenuCard extends FrameLayout {
        private final float mRadiusPx;
        private final Paint mFillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint mStrokePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path mClipPath = new Path();
        private final Path mStrokePath = new Path();
        private final RectF mBoundsF = new RectF();

        SquircleMenuCard(Context context, Palette palette, float radiusDp) {
            super(context);
            mRadiusPx = dpF(context, radiusDp);
            mFillPaint.setStyle(Paint.Style.FILL);
            mFillPaint.setColor(palette.dark ? 0xFF2B2B2E : palette.dialogBackground);
            mStrokePaint.setStyle(Paint.Style.STROKE);
            mStrokePaint.setColor(palette.dark ? 0x1FFFFFFF : 0x0C000000);
            mStrokePaint.setStrokeWidth(dpF(context, palette.dark ? 0.7f : 0.65f));
            setWillNotDraw(false);
            setElevation(dpF(context, palette.dark ? 22f : 20f));
            setOutlineAmbientShadowColor(palette.dark ? 0xFF000000 : 0xD0000000);
            setOutlineSpotShadowColor(palette.dark ? 0xFF000000 : 0x7A000000);
            setOutlineProvider(new ViewOutlineProvider() {
                @Override
                public void getOutline(View view, Outline outline) {
                    int w = view.getWidth();
                    int h = view.getHeight();
                    if (w > 0 && h > 0) {
                        outline.setRoundRect(0, 0, w, h, mRadiusPx);
                        outline.setAlpha(1f);
                    }
                }
            });
        }

        @Override
        protected void onSizeChanged(int w, int h, int oldw, int oldh) {
            super.onSizeChanged(w, h, oldw, oldh);
            if (w <= 0 || h <= 0) {
                mClipPath.reset();
                mStrokePath.reset();
                return;
            }
            mBoundsF.set(0f, 0f, w, h);
            buildSquirclePath(mBoundsF, mRadiusPx, mClipPath);
            float inset = mStrokePaint.getStrokeWidth() * 0.5f;
            mBoundsF.set(inset, inset, w - inset, h - inset);
            buildSquirclePath(mBoundsF, Math.max(0f, mRadiusPx - inset), mStrokePath);
            invalidateOutline();
        }

        @Override
        protected void onDraw(Canvas canvas) {
            if (!mClipPath.isEmpty()) {
                canvas.drawPath(mClipPath, mFillPaint);
            }
        }

        @Override
        protected void dispatchDraw(Canvas canvas) {
            if (mClipPath.isEmpty()) {
                super.dispatchDraw(canvas);
                return;
            }
            int save = canvas.save();
            canvas.clipPath(mClipPath);
            super.dispatchDraw(canvas);
            canvas.restoreToCount(save);
            if (!mStrokePath.isEmpty()) {
                canvas.drawPath(mStrokePath, mStrokePaint);
            }
        }
    }

    /**
     * Lifecycle-safe HyperOS 4 dropdown popup with spring-eased collapse animation and
     * automatic anchor highlight synchronization.
     */
    private static final class AnimatedMenuPopup extends PopupWindow {
        private final Activity mActivity;
        private final View mAnchor;
        private final View mCard;
        private final Application.ActivityLifecycleCallbacks mLifecycleCallbacks;
        private boolean mOpenUpward;
        private boolean mDismissing;
        private boolean mCallbackRegistered;

        AnimatedMenuPopup(Activity activity, View anchor, View backdrop, View card) {
            super(backdrop, ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT, true);
            mActivity = activity;
            mAnchor = anchor;
            mCard = card;
            setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
            setFocusable(true);
            setTouchable(true);
            setOutsideTouchable(true);
            setTouchModal(true);
            setClippingEnabled(true);
            setIsLaidOutInScreen(true);
            setAnimationStyle(0);

            mLifecycleCallbacks = new Application.ActivityLifecycleCallbacks() {
                @Override public void onActivityCreated(Activity a, Bundle b) {}
                @Override public void onActivityStarted(Activity a) {}
                @Override public void onActivityResumed(Activity a) {}
                @Override public void onActivityPaused(Activity a) {}
                @Override public void onActivityStopped(Activity a) {}
                @Override public void onActivitySaveInstanceState(Activity a, Bundle b) {}

                @Override
                public void onActivityPreDestroyed(Activity a) {
                    if (a == mActivity) {
                        dismissImmediately();
                    }
                }

                @Override
                public void onActivityDestroyed(Activity a) {
                    if (a == mActivity) {
                        dismissImmediately();
                    }
                }
            };
            activity.registerActivityLifecycleCallbacks(mLifecycleCallbacks);
            mCallbackRegistered = true;

            setOnDismissListener(() -> {
                mAnchor.setActivated(false);
                if (mCallbackRegistered) {
                    mCallbackRegistered = false;
                    mActivity.unregisterActivityLifecycleCallbacks(mLifecycleCallbacks);
                }
            });
        }

        void setOpenUpward(boolean openUpward) {
            mOpenUpward = openUpward;
        }

        boolean isDismissing() {
            return mDismissing;
        }

        void dismissImmediately() {
            mDismissing = true;
            mCard.animate().cancel();
            mAnchor.setActivated(false);
            if (isShowing()) {
                super.dismiss();
            } else if (mCallbackRegistered) {
                mCallbackRegistered = false;
                mActivity.unregisterActivityLifecycleCallbacks(mLifecycleCallbacks);
            }
        }

        @Override
        public void dismiss() {
            if (mDismissing) return;
            mDismissing = true;
            mAnchor.setActivated(false);
            if (!isShowing() || !ValueAnimator.areAnimatorsEnabled() || !mCard.isAttachedToWindow()) {
                mCard.animate().cancel();
                if (isShowing()) {
                    super.dismiss();
                }
                return;
            }
            float endShift = dpF(mActivity, mOpenUpward ? 6f : -6f);
            mCard.animate().cancel();
            mCard.animate()
                    .alpha(0f)
                    .scaleX(0.88f)
                    .scaleY(0.88f)
                    .translationY(endShift)
                    .setDuration(135L)
                    .setInterpolator(MENU_EXIT_EASE)
                    .withEndAction(() -> {
                        if (isShowing()) {
                            AnimatedMenuPopup.super.dismiss();
                        }
                    })
                    .start();
        }
    }

    /**
     * Progressive translucent vertical fade veil for the HyperOS 4 floating top bar.
     * Avoids a harsh solid slab or hard hairline divider while keeping status-bar icons
     * and the centered collapsed title cleanly legible over scrolled content.
     */
    static final class TopBarScrimDrawable extends Drawable {
        private final Paint mPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final int mBaseColor;
        private final boolean mDark;
        private final float mBarHeightPx;
        private final float mSkirtHeightPx;
        private int mTopInsetPx;
        private int mDrawableAlpha = 255;

        TopBarScrimDrawable(
                Context context,
                int baseColor,
                boolean dark,
                float barHeightDp,
                float skirtHeightDp) {
            mBaseColor = baseColor;
            mDark = dark;
            mBarHeightPx = dpF(context, barHeightDp);
            mSkirtHeightPx = dpF(context, skirtHeightDp);
        }

        void setTopInsetPx(int topInsetPx) {
            int clamped = Math.max(0, topInsetPx);
            if (mTopInsetPx != clamped) {
                mTopInsetPx = clamped;
                rebuildShader(getBounds());
                invalidateSelf();
            }
        }

        @Override
        protected void onBoundsChange(Rect bounds) {
            super.onBoundsChange(bounds);
            rebuildShader(bounds);
        }

        private void rebuildShader(Rect bounds) {
            float totalH = bounds.height();
            if (totalH <= 1f) {
                mPaint.setShader(null);
                return;
            }
            float s1 = clampStop(mTopInsetPx / totalH, 0.01f, 0.68f);
            float s2 = clampStop((mTopInsetPx + mBarHeightPx * 0.70f) / totalH, s1 + 0.01f, 0.85f);
            float s3 = clampStop((mTopInsetPx + mBarHeightPx) / totalH, s2 + 0.01f, 0.92f);
            float s4 = clampStop((mTopInsetPx + mBarHeightPx + mSkirtHeightPx * 0.50f) / totalH, s3 + 0.01f, 0.98f);
            int[] colors = {
                    withAlpha(mBaseColor, 0.98f),
                    withAlpha(mBaseColor, 0.97f),
                    withAlpha(mBaseColor, mDark ? 0.95f : 0.94f),
                    withAlpha(mBaseColor, mDark ? 0.74f : 0.72f),
                    withAlpha(mBaseColor, mDark ? 0.28f : 0.26f),
                    withAlpha(mBaseColor, 0f)
            };
            float[] stops = {0f, s1, s2, s3, s4, 1f};
            mPaint.setShader(new LinearGradient(
                    0f, bounds.top, 0f, bounds.bottom, colors, stops, Shader.TileMode.CLAMP));
        }

        private static float clampStop(float value, float min, float max) {
            return Math.max(min, Math.min(max, value));
        }

        @Override
        public void draw(Canvas canvas) {
            if (mPaint.getShader() != null) {
                mPaint.setAlpha(mDrawableAlpha);
                canvas.drawRect(getBounds(), mPaint);
            }
        }

        @Override
        public void setAlpha(int alpha) {
            mDrawableAlpha = Math.max(0, Math.min(255, alpha));
            invalidateSelf();
        }

        @Override
        public void setColorFilter(ColorFilter colorFilter) {
            mPaint.setColorFilter(colorFilter);
            invalidateSelf();
        }

        @Override
        @SuppressWarnings("deprecation")
        public int getOpacity() {
            return PixelFormat.TRANSLUCENT;
        }
    }

    private abstract static class PressFeedbackView extends View {
        private final long mPressDuration;
        private final boolean mPressOnFocus;
        private ValueAnimator mPressAnimator;
        float mPressFraction;

        PressFeedbackView(Context context, long pressDuration, boolean pressOnFocus) {
            super(context);
            mPressDuration = pressDuration;
            mPressOnFocus = pressOnFocus;
        }

        @Override
        protected void drawableStateChanged() {
            super.drawableStateChanged();
            float target = (isPressed() || (mPressOnFocus && isFocused())) && isEnabled() ? 1f : 0f;
            if (!ValueAnimator.areAnimatorsEnabled() || !isAttachedToWindow()) {
                cancelPressAnimator();
                if (mPressFraction != target) {
                    mPressFraction = target;
                    invalidate();
                }
                return;
            }
            if (Math.abs(mPressFraction - target) < 0.01f) {
                return;
            }
            cancelPressAnimator();
            mPressAnimator = ValueAnimator.ofFloat(mPressFraction, target);
            mPressAnimator.setDuration(target > 0f ? mPressDuration : 140L);
            mPressAnimator.setInterpolator(HYPER_EASE);
            mPressAnimator.addUpdateListener(anim -> {
                mPressFraction = (float) anim.getAnimatedValue();
                invalidate();
            });
            mPressAnimator.start();
        }

        @Override
        protected void onDetachedFromWindow() {
            cancelPressAnimator();
            super.onDetachedFromWindow();
        }

        private void cancelPressAnimator() {
            if (mPressAnimator != null) {
                mPressAnimator.cancel();
                mPressAnimator = null;
            }
        }
    }

    /**
     * HyperOS 4 floating circular back pill button with soft diffused elevation and thin '<' chevron.
     */
    static final class BackArrowView extends PressFeedbackView {
        private static final float CIRCLE_RADIUS_DP = 20f;

        private final Palette mPalette;
        private final Paint mFillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint mRimPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint mShadowPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private float mRimTop = Float.NaN;
        private float mRimBottom = Float.NaN;
        private final Paint mIconPaint;
        private final Path mPath = new Path();

        BackArrowView(Context context, Palette palette) {
            super(context, 85L, true);
            mPalette = palette;
            mFillPaint.setStyle(Paint.Style.FILL);
            mRimPaint.setStyle(Paint.Style.STROKE);
            mRimPaint.setStrokeWidth(dpF(context, palette.dark ? 0.75f : 0.65f));
            mShadowPaint.setStyle(Paint.Style.FILL);
            mIconPaint = createIconPaint(context, palette.textPrimary, 1.9f);
            setClickable(true);
            setFocusable(true);
        }

        @Override
        protected void onDraw(Canvas canvas) {
            float w = getWidth();
            float h = getHeight();
            if (w <= 0f || h <= 0f) return;

            float cx = w * 0.5f;
            float cy = h * 0.5f;
            float radius = Math.min(dpF(getContext(), CIRCLE_RADIUS_DP), Math.min(w, h) * 0.5f - dpF(getContext(), 2f));
            if (radius <= 0f) return;

            float scale = 1f - 0.055f * mPressFraction;
            canvas.save();
            canvas.scale(scale, scale, cx, cy);

            // Pure hardware-accelerated soft diffused elevation halo
            float shadowY = cy + dpF(getContext(), 1.5f);
            if (mPalette.dark) {
                mShadowPaint.setColor(0x18000000);
                canvas.drawCircle(cx, shadowY, radius + dpF(getContext(), 2.2f), mShadowPaint);
                mShadowPaint.setColor(0x28000000);
                canvas.drawCircle(cx, shadowY, radius + dpF(getContext(), 1.0f), mShadowPaint);
            } else {
                mShadowPaint.setColor(0x04000000);
                canvas.drawCircle(cx, shadowY, radius + dpF(getContext(), 3.2f), mShadowPaint);
                mShadowPaint.setColor(0x06000000);
                canvas.drawCircle(cx, shadowY, radius + dpF(getContext(), 2.1f), mShadowPaint);
                mShadowPaint.setColor(0x08000000);
                canvas.drawCircle(cx, shadowY, radius + dpF(getContext(), 1.1f), mShadowPaint);
                mShadowPaint.setColor(0x0A000000);
                canvas.drawCircle(cx, shadowY, radius + dpF(getContext(), 0.3f), mShadowPaint);
            }

            // Frosted circular glass pill surface
            int normalFill = mPalette.dark ? 0xEB2A2A2D : 0xF7FFFFFF;
            int pressedFill = mPalette.dark ? 0xFF3A3A3E : 0xFFE8EAEE;
            mFillPaint.setColor(blendColor(normalFill, pressedFill, mPressFraction));
            canvas.drawCircle(cx, cy, radius, mFillPaint);

            // Delicate hairline specular rim
            if (mPalette.dark) {
                if (mRimTop != cy - radius || mRimBottom != cy + radius) {
                    mRimTop = cy - radius;
                    mRimBottom = cy + radius;
                    mRimPaint.setShader(new LinearGradient(0, mRimTop, 0, mRimBottom,
                            0x30FFFFFF, 0x12FFFFFF, Shader.TileMode.CLAMP));
                }
                mRimPaint.setAlpha(255);
            } else {
                mRimPaint.setShader(null);
                mRimPaint.setColor(0x14000000);
            }
            canvas.drawCircle(cx, cy, radius - mRimPaint.getStrokeWidth() * 0.5f, mRimPaint);

            // Optically centered thin left chevron '<'
            float iconCx = cx - dpF(getContext(), 1.0f);
            float dx = dpF(getContext(), 3.3f);
            float dy = dpF(getContext(), 6.5f);
            mPath.reset();
            mPath.moveTo(iconCx + dx, cy - dy);
            mPath.lineTo(iconCx - dx, cy);
            mPath.lineTo(iconCx + dx, cy + dy);
            canvas.drawPath(mPath, mIconPaint);

            canvas.restore();
        }
    }

    static final class CheckMarkView extends PathIconView {
        CheckMarkView(Context context, int color) {
            super(context, color, 2f);
        }

        @Override
        void buildPath(Path path, float width, float height) {
            path.moveTo(width * 0.16f, height * 0.52f);
            path.lineTo(width * 0.42f, height * 0.76f);
            path.lineTo(width * 0.86f, height * 0.26f);
        }
    }

    static final class StatusDotView extends View {
        private final Paint mPaint = new Paint(Paint.ANTI_ALIAS_FLAG);

        StatusDotView(Context context, int color) {
            super(context);
            mPaint.setStyle(Paint.Style.FILL);
            mPaint.setColor(color);
            setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        }

        void setColor(int color) {
            if (mPaint.getColor() != color) {
                mPaint.setColor(color);
                invalidate();
            }
        }

        @Override
        protected void onDraw(Canvas canvas) {
            float r = Math.min(getWidth(), getHeight()) * 0.5f;
            if (r > 0f) {
                canvas.drawCircle(getWidth() * 0.5f, getHeight() * 0.5f, r, mPaint);
            }
        }
    }

    /**
     * Clean 4dp HyperOS capsule progress bar supporting determinate progress and indeterminate sweep.
     */
    static final class HyperProgressBar extends View {
        private final Palette mPalette;
        private final Paint mTrackPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint mFillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF mRect = new RectF();

        private float mProgress;
        private boolean mIndeterminate;
        private float mSweepPhase;
        private ValueAnimator mIndeterminateAnimator;

        HyperProgressBar(Context context, Palette palette) {
            super(context);
            mPalette = palette;
            mTrackPaint.setStyle(Paint.Style.FILL);
            mTrackPaint.setColor(palette.switchOffTrack);
            mFillPaint.setStyle(Paint.Style.FILL);
            mFillPaint.setColor(palette.accent);
            setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        }

        void setState(int percent, boolean indeterminate, boolean muted) {
            mFillPaint.setColor(muted ? mPalette.textTertiary : mPalette.accent);
            mProgress = Math.max(0f, Math.min(1f, percent / 100f));
            if (mIndeterminate != indeterminate) {
                mIndeterminate = indeterminate;
                if (indeterminate) {
                    startIndeterminate();
                } else {
                    stopIndeterminate();
                }
            }
            invalidate();
        }

        private void startIndeterminate() {
            stopIndeterminate();
            if (!ValueAnimator.areAnimatorsEnabled() || !isAttachedToWindow()) {
                mSweepPhase = 0.35f;
                return;
            }
            mIndeterminateAnimator = ValueAnimator.ofFloat(0f, 1f);
            mIndeterminateAnimator.setDuration(1150L);
            mIndeterminateAnimator.setRepeatCount(ValueAnimator.INFINITE);
            mIndeterminateAnimator.setInterpolator(new LinearInterpolator());
            mIndeterminateAnimator.addUpdateListener(anim -> {
                mSweepPhase = (float) anim.getAnimatedValue();
                invalidate();
            });
            mIndeterminateAnimator.start();
        }

        private void stopIndeterminate() {
            if (mIndeterminateAnimator != null) {
                mIndeterminateAnimator.cancel();
                mIndeterminateAnimator = null;
            }
        }

        @Override
        protected void onAttachedToWindow() {
            super.onAttachedToWindow();
            if (mIndeterminate) {
                startIndeterminate();
            }
        }

        @Override
        protected void onDetachedFromWindow() {
            stopIndeterminate();
            super.onDetachedFromWindow();
        }

        @Override
        protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
            int desiredH = dp(getContext(), 4.5f);
            int width = MeasureSpec.getSize(widthMeasureSpec);
            setMeasuredDimension(width, resolveSize(desiredH, heightMeasureSpec));
        }

        @Override
        protected void onDraw(Canvas canvas) {
            float w = getWidth();
            float h = getHeight();
            if (w <= 0f || h <= 0f) return;
            float r = h * 0.5f;

            mRect.set(0f, 0f, w, h);
            canvas.drawRoundRect(mRect, r, r, mTrackPaint);

            if (mIndeterminate) {
                float barW = w * 0.32f;
                float start = (w + barW) * mSweepPhase - barW;
                float clampedL = Math.max(0f, start);
                float clampedR = Math.min(w, start + barW);
                if (clampedR > clampedL) {
                    mRect.set(clampedL, 0f, clampedR, h);
                    canvas.drawRoundRect(mRect, r, r, mFillPaint);
                }
            } else if (mProgress > 0.002f) {
                float fillW = Math.max(h, w * mProgress);
                mRect.set(0f, 0f, Math.min(w, fillW), h);
                canvas.drawRoundRect(mRect, r, r, mFillPaint);
            }
        }
    }

    /**
     * Authentic HyperOS 50dp x 28dp capsule switch with spring-eased glide and tactile thumb stretch.
     */
    static final class HyperSwitchView extends PressFeedbackView implements Checkable {
        private static final float WIDTH_DP = 50f;
        private static final float HEIGHT_DP = 28f;
        private static final float THUMB_DIAMETER_DP = 22f;
        private static final float THUMB_MARGIN_DP = 3f;
        private static final float PRESS_STRETCH_DP = 2.5f;

        private final Palette mPalette;
        private final ArgbEvaluator mArgbEvaluator = new ArgbEvaluator();
        private final Paint mTrackPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint mThumbPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint mShadowPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF mTrackRect = new RectF();
        private final RectF mThumbRect = new RectF();

        private boolean mChecked;
        private float mProgress;
        private ValueAnimator mToggleAnimator;

        HyperSwitchView(Context context, Palette palette) {
            super(context, 90L, false);
            mPalette = palette;
            mTrackPaint.setStyle(Paint.Style.FILL);
            mThumbPaint.setStyle(Paint.Style.FILL);
            mThumbPaint.setColor(palette.switchThumb);
            mShadowPaint.setStyle(Paint.Style.FILL);
        }

        @Override
        protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
            int w = dp(getContext(), WIDTH_DP);
            int h = dp(getContext(), HEIGHT_DP);
            setMeasuredDimension(resolveSize(w, widthMeasureSpec), resolveSize(h, heightMeasureSpec));
        }

        @Override
        public void setChecked(boolean checked) {
            setChecked(checked, false);
        }

        void setChecked(boolean checked, boolean animate) {
            boolean changed = mChecked != checked;
            mChecked = checked;
            float target = checked ? 1f : 0f;
            if (!animate || !ValueAnimator.areAnimatorsEnabled() || !isAttachedToWindow()) {
                cancelToggleAnimator();
                mProgress = target;
                invalidate();
                return;
            }
            if (!changed && (mProgress == target
                    || (mToggleAnimator != null && mToggleAnimator.isRunning()))) {
                return;
            }
            cancelToggleAnimator();
            mToggleAnimator = ValueAnimator.ofFloat(mProgress, target);
            mToggleAnimator.setDuration(220L);
            mToggleAnimator.setInterpolator(HYPER_EASE);
            mToggleAnimator.addUpdateListener(anim -> {
                mProgress = (float) anim.getAnimatedValue();
                invalidate();
            });
            mToggleAnimator.start();
        }

        @Override
        public boolean isChecked() {
            return mChecked;
        }

        @Override
        public void toggle() {
            setChecked(!mChecked, true);
        }

        @Override
        public void setEnabled(boolean enabled) {
            super.setEnabled(enabled);
            setAlpha(enabled ? 1.0f : 0.45f);
        }

        @Override
        protected void onDraw(Canvas canvas) {
            float width = getWidth();
            float height = getHeight();
            if (width <= 0f || height <= 0f) {
                return;
            }

            int trackColor = (int) mArgbEvaluator.evaluate(
                    mProgress, mPalette.switchOffTrack, mPalette.accent);
            mTrackPaint.setColor(trackColor);
            mTrackRect.set(0f, 0f, width, height);
            float trackRadius = height * 0.5f;
            canvas.drawRoundRect(mTrackRect, trackRadius, trackRadius, mTrackPaint);

            float margin = dpF(getContext(), THUMB_MARGIN_DP);
            float baseDiameter = Math.min(dpF(getContext(), THUMB_DIAMETER_DP), height - margin * 2f);
            float stretch = dpF(getContext(), PRESS_STRETCH_DP) * mPressFraction;
            float thumbWidth = baseDiameter + stretch;
            float travel = Math.max(0f, width - margin * 2f - thumbWidth);
            float thumbLeft = margin + travel * mProgress;
            float thumbTop = (height - baseDiameter) * 0.5f;
            float thumbRadius = baseDiameter * 0.5f;

            float shadowOffsetY = dpF(getContext(), 0.8f);
            float shadowSpread = dpF(getContext(), 0.8f);
            mShadowPaint.setColor(mPalette.dark ? 0x33000000 : 0x1A000000);
            mThumbRect.set(
                    thumbLeft - shadowSpread * 0.5f,
                    thumbTop + shadowOffsetY,
                    thumbLeft + thumbWidth + shadowSpread * 0.5f,
                    thumbTop + baseDiameter + shadowOffsetY + shadowSpread * 0.5f);
            canvas.drawRoundRect(mThumbRect, thumbRadius, thumbRadius, mShadowPaint);

            mThumbRect.set(thumbLeft, thumbTop, thumbLeft + thumbWidth, thumbTop + baseDiameter);
            canvas.drawRoundRect(mThumbRect, thumbRadius, thumbRadius, mThumbPaint);
        }

        @Override
        @SuppressWarnings("deprecation")
        public void onInitializeAccessibilityNodeInfo(AccessibilityNodeInfo info) {
            super.onInitializeAccessibilityNodeInfo(info);
            info.setClassName("android.widget.Switch");
            info.setCheckable(true);
            info.setChecked(mChecked);
        }

        @Override
        protected void onDetachedFromWindow() {
            cancelToggleAnimator();
            super.onDetachedFromWindow();
        }

        private void cancelToggleAnimator() {
            if (mToggleAnimator != null) {
                mToggleAnimator.cancel();
                mToggleAnimator = null;
            }
        }
    }

    private abstract static class PreviewView extends View {
        static final float MAX_STAGE_WIDTH_DP = 320f;

        final Palette mPalette;
        private final float mStageHeightDp;
        final Paint mFillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        final Paint mStrokePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        final Path mStagePath = new Path();
        final Path mCardPath = new Path();
        final Path mIconPath = new Path();
        final Path mSparklePath = new Path();
        final RectF mRect = new RectF();
        final Matrix transform = new Matrix();
        final float[] coefficients = {1, 0, 0, 0, 1, 0, 0, 0, 1};
        boolean mXiaoAiGlow = Config.isXiaoAiGlow(Config.DEFAULT_GLOW_STYLE);
        LinearGradient sparkle;
        boolean mEnabled;
        float mProgress;
        private ValueAnimator mAnimator;

        PreviewView(Context context, Palette palette, float stageHeightDp) {
            super(context);
            mPalette = palette;
            mStageHeightDp = stageHeightDp;
            mFillPaint.setStyle(Paint.Style.FILL);
            mStrokePaint.setStyle(Paint.Style.STROKE);
            setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
            rebuildSparkle(palette);
        }

        final void rebuildSparkle(Palette palette) {
            if (mXiaoAiGlow) {
                sparkle = linear(
                        new float[]{0f, 0.34f, 0.68f, 1f},
                        palette.dark ? 0xFFFFA552 : 0xFFEA641C,
                        palette.dark ? 0xFFFF5C9E : 0xFFD92B77,
                        palette.dark ? 0xFFC185FF : 0xFF7D45EC,
                        palette.dark ? 0xFF66B8FF : 0xFF1E70EB);
            } else {
                sparkle = linear(null, palette.previewNebulaCyan, palette.previewNebulaViolet);
            }
        }

        final void setGlowStyle(boolean xiaoAi, boolean replayDemo) {
            boolean changed = mXiaoAiGlow != xiaoAi;
            mXiaoAiGlow = xiaoAi;
            if (changed || replayDemo) {
                onGlowStyleChanged(replayDemo);
                invalidate();
            }
        }

        protected void onGlowStyleChanged(boolean replayDemo) {}

        protected void cancelSecondaryAnimator() {}

        final void setPreviewEnabled(boolean enabled, boolean animate,
                Runnable onTurnedOn, Runnable onCancelEffect) {
            boolean changed = mEnabled != enabled;
            mEnabled = enabled;
            float target = enabled ? 1f : 0f;
            if (!animate || !ValueAnimator.areAnimatorsEnabled() || !isAttachedToWindow()) {
                cancelAnimator();
                if (onCancelEffect != null) onCancelEffect.run();
                mProgress = target;
                invalidate();
                return;
            }
            if (!changed && (mProgress == target
                    || (mAnimator != null && mAnimator.isRunning()))) {
                return;
            }
            cancelAnimator();
            if (!enabled && onCancelEffect != null) {
                onCancelEffect.run();
            }
            mAnimator = ValueAnimator.ofFloat(mProgress, target);
            mAnimator.setDuration(280L);
            mAnimator.setInterpolator(HYPER_EASE);
            mAnimator.addUpdateListener(anim -> {
                mProgress = (float) anim.getAnimatedValue();
                invalidate();
            });
            mAnimator.start();
            if (enabled && changed && onTurnedOn != null) {
                onTurnedOn.run();
            }
        }

        @Override
        protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
            int desiredH = dp(getContext(), mStageHeightDp);
            int width = MeasureSpec.getSize(widthMeasureSpec);
            setMeasuredDimension(width, resolveSize(desiredH, heightMeasureSpec));
        }

        @Override
        protected void onDetachedFromWindow() {
            cancelAnimator();
            cancelSecondaryAnimator();
            super.onDetachedFromWindow();
        }

        final void cancelAnimator() {
            if (mAnimator != null) {
                mAnimator.cancel();
                mAnimator = null;
            }
        }

        final float drawStage(Canvas canvas, float totalW, float totalH) {
            float stageW = Math.min(totalW, dpF(getContext(), MAX_STAGE_WIDTH_DP));
            float stageLeft = (totalW - stageW) * 0.5f;
            float stageRight = stageLeft + stageW;
            float strokeHalf = dpF(getContext(), 0.5f);
            mRect.set(stageLeft + strokeHalf, strokeHalf, stageRight - strokeHalf, totalH - strokeHalf);
            buildSquirclePath(mRect, dpF(getContext(), 14f), mStagePath);
            mFillPaint.setShader(null);
            mFillPaint.setColor(mPalette.previewStageBg);
            canvas.drawPath(mStagePath, mFillPaint);
            mStrokePaint.setShader(null);
            mStrokePaint.setColor(mPalette.previewStageBorder);
            mStrokePaint.setStrokeWidth(dpF(getContext(), 1f));
            canvas.drawPath(mStagePath, mStrokePaint);
            return stageLeft;
        }

        final void drawLightCardShadow(Canvas canvas, int shadowColor, float dyDp) {
            if (!mPalette.dark) {
                mFillPaint.setColor(shadowColor);
                canvas.save();
                canvas.translate(0f, dpF(getContext(), dyDp));
                canvas.drawPath(mCardPath, mFillPaint);
                canvas.restore();
            }
        }

        final void drawGradientSparkle(
                Canvas canvas, float cx, float cy, float r, float alphaScale, float glowBoost) {
            NebulaSummaryVisuals.buildSparklePath(cx, cy, r, mSparklePath);
            mFillPaint.setAlpha(Math.round(255 * alphaScale));
            mFillPaint.setShader(line(sparkle, cx - r, cy - r, cx + r, cy + r));
            canvas.drawPath(mSparklePath, mFillPaint);
            mFillPaint.setShader(null);
            if (glowBoost > 0.02f) {
                mFillPaint.setColor(withAlpha(0xFFFFFFFF, 0.55f * glowBoost * alphaScale));
                canvas.drawPath(mSparklePath, mFillPaint);
            }
        }

        static float lerp(float a, float b, float t) {
            return a + (b - a) * t;
        }

        static LinearGradient linear(float[] stops, int... colors) {
            return new LinearGradient(0, 0, 1, 0, colors, stops, Shader.TileMode.CLAMP);
        }

        Shader line(Shader shader, float left, float top, float right, float bottom) {
            float dx = right - left;
            float dy = bottom - top;
            coefficients[0] = coefficients[4] = dx;
            coefficients[1] = -dy;
            coefficients[2] = left;
            coefficients[3] = dy;
            coefficients[5] = top;
            transform.setValues(coefficients);
            shader.setLocalMatrix(transform);
            return shader;
        }

        Shader sweep(Shader shader, float cx, float cy, float angle) {
            transform.setRotate(angle);
            transform.postTranslate(cx, cy);
            shader.setLocalMatrix(transform);
            return shader;
        }
    }

    private abstract static class OneShotPreviewView extends PreviewView {
        private final long mEffectDuration;
        private ValueAnimator mEffectAnimator;
        float mEffectProgress;
        float mEffectBoost;

        OneShotPreviewView(Context context, Palette palette, float stageHeightDp, long effectDuration) {
            super(context, palette, stageHeightDp);
            mEffectDuration = effectDuration;
        }

        abstract void rebuildShaders();

        @Override
        protected final void onGlowStyleChanged(boolean replayDemo) {
            rebuildSparkle(mPalette);
            rebuildShaders();
            if (replayDemo && mEnabled) startEffect();
        }

        final void setPreviewEnabled(boolean enabled, boolean animate) {
            setPreviewEnabled(enabled, animate, this::startEffect, this::cancelSecondaryAnimator);
        }

        private void startEffect() {
            if (!ValueAnimator.areAnimatorsEnabled() || !isAttachedToWindow()) return;
            cancelSecondaryAnimator();
            mEffectAnimator = ValueAnimator.ofFloat(0f, 1f);
            mEffectAnimator.setDuration(mEffectDuration);
            mEffectAnimator.setInterpolator(HYPER_EASE);
            mEffectAnimator.addUpdateListener(anim -> {
                mEffectProgress = (float) anim.getAnimatedValue();
                mEffectBoost = NebulaSummaryVisuals.smoothEnvelope(mEffectProgress, 0.24f);
                invalidate();
            });
            mEffectAnimator.addListener(new AnimatorListenerAdapter() {
                @Override
                public void onAnimationEnd(Animator animation) {
                    resetEffect();
                    invalidate();
                }
            });
            mEffectAnimator.start();
        }

        @Override
        protected final void cancelSecondaryAnimator() {
            if (mEffectAnimator != null) mEffectAnimator.cancel();
            resetEffect();
        }

        private void resetEffect() {
            mEffectAnimator = null;
            mEffectProgress = 0f;
            mEffectBoost = 0f;
        }
    }

    /** Shared Wave Wash & inline AI badge base for {@link SummaryPreviewView} and {@link RecapPreviewView}. */
    private abstract static class WashPreviewView extends OneShotPreviewView {
        final Paint mBadgeTextPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        final Paint mGlintTextPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        final Paint mWavePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        final Matrix mShaderMatrix = new Matrix();

        LinearGradient badge, sparkleBadge, sheen, hairline;
        Shader wave;

        WashPreviewView(Context context, Palette palette, float stageHeightDp) {
            super(context, palette, stageHeightDp, 780L);
            rebuildShaders();
            mWavePaint.setStyle(Paint.Style.FILL);
            mBadgeTextPaint.setTypeface(typeface(600));
            mBadgeTextPaint.setTextSize(dpF(context, 9.2f));
            mBadgeTextPaint.setLetterSpacing(0.015f);
            mGlintTextPaint.setTypeface(typeface(600));
            mGlintTextPaint.setTextSize(dpF(context, 9.2f));
            mGlintTextPaint.setLetterSpacing(0.015f);
        }

        @Override
        final void rebuildShaders() {
            badge = NebulaSummaryVisuals.createHorizontalBadgeGradient(0, 1, mPalette.dark, mXiaoAiGlow);
            sparkleBadge = NebulaSummaryVisuals.createHorizontalBadgeGradient(0, 1, mPalette.dark, mXiaoAiGlow);
            sheen = NebulaSummaryVisuals.createGlintSheenGradient(1, mPalette.dark, mXiaoAiGlow);
            hairline = NebulaSummaryVisuals.createHairlineGradient(0, 1, mPalette.dark, mXiaoAiGlow);
            wave = NebulaSummaryVisuals.createFeatheredWaveShader(1, 0, 1, mPalette.dark, mXiaoAiGlow);
        }

        final float drawInlineBadgePrefix(Canvas canvas, float textLeft, float lineMidY,
                float s, boolean singleSparkle, String label) {
            if (s <= 0.05f) return 0f;
            float sparkleR = dpF(getContext(), singleSparkle ? 3.8f : 3.6f) * (0.72f + 0.28f * s);
            float sparkleW;
            if (singleSparkle) {
                sparkleW = NebulaSummaryVisuals.drawSingleSparkle(
                        canvas, textLeft, lineMidY, sparkleR, mPalette.dark, mXiaoAiGlow,
                        s, mEffectBoost,
                        line(sparkleBadge, textLeft, lineMidY - sparkleR,
                                textLeft + NebulaSummaryVisuals.singleSparkleWidth(sparkleR), lineMidY + sparkleR),
                        mFillPaint, mSparklePath);
            } else {
                sparkleW = NebulaSummaryVisuals.drawDualSparkle(
                        canvas, textLeft, lineMidY, sparkleR, mPalette.dark, mXiaoAiGlow,
                        s, mEffectBoost,
                        line(sparkleBadge, textLeft, lineMidY - sparkleR,
                                textLeft + NebulaSummaryVisuals.dualSparkleWidth(sparkleR), lineMidY + sparkleR),
                        mFillPaint, mSparklePath);
            }

            float labelX = textLeft + sparkleW + dpF(getContext(), singleSparkle ? 2.4f : 2.6f);
            float labelW = mBadgeTextPaint.measureText(label);
            float labelBase = lineMidY - (mBadgeTextPaint.ascent() + mBadgeTextPaint.descent()) * 0.5f;

            mBadgeTextPaint.setShader(line(badge, labelX, 0, labelX + labelW, 0));
            mBadgeTextPaint.setAlpha(NebulaSummaryVisuals.clamp255(Math.round(255f * s)));
            canvas.drawText(label, labelX, labelBase, mBadgeTextPaint);
            mBadgeTextPaint.setShader(null);

            if (mEffectBoost > 0.01f) {
                float sheenW = Math.max(dpF(getContext(), 18f), labelW * 0.7f);
                float sheenLeft = (textLeft - sheenW) + (sparkleW + labelW + sheenW * 2f) * mEffectProgress;
                mGlintTextPaint.setShader(line(sheen, sheenLeft, 0, sheenLeft + sheenW, 0));
                mGlintTextPaint.setAlpha(NebulaSummaryVisuals.clamp255(Math.round(255f * mEffectBoost * s)));
                canvas.drawText(label, labelX, labelBase, mGlintTextPaint);
                mGlintTextPaint.setShader(null);
            }

            float hx = labelX + labelW + dpF(getContext(), 4.0f);
            float halfH = dpF(getContext(), 4.2f);
            mStrokePaint.setStrokeCap(Paint.Cap.ROUND);
            mStrokePaint.setStrokeWidth(dpF(getContext(), 0.75f));
            transform.setScale(1, 2 * halfH);
            transform.postTranslate(0, lineMidY - halfH);
            hairline.setLocalMatrix(transform);
            mStrokePaint.setShader(hairline);
            mStrokePaint.setAlpha(NebulaSummaryVisuals.clamp255(Math.round(255f * s)));
            canvas.drawLine(hx, lineMidY - halfH, hx, lineMidY + halfH, mStrokePaint);
            mStrokePaint.setShader(null);

            return (hx - textLeft + dpF(getContext(), 4.4f)) * s;
        }

        final void drawPreviewWash(Canvas canvas, float textLeft, float textRight,
                float zoneTop, float zoneBot, float s) {
            if (s <= 0.10f || mEffectBoost <= 0.01f) return;
            float textMaxW = Math.max(0f, textRight - textLeft);
            float bandW = Math.max(dpF(getContext(), 44f), textMaxW * 0.38f);
            float waveX = (textLeft - bandW * 0.35f) + (textMaxW + bandW * 0.7f) * mEffectProgress;
            NebulaSummaryVisuals.drawTiltedNebulaWave(
                    canvas, textLeft - dpF(getContext(), 2f), zoneTop,
                    textRight + dpF(getContext(), 2f), zoneBot,
                    waveX, bandW, mEffectBoost * s, mPalette.dark, wave, mShaderMatrix, mWavePaint);
        }
    }

    /**
     * Dedicated HyperOS illustration for "AI 摘要":
     * 3 separate notifications smoothly collapse into a clean Apple-Intelligence-minimal stack card
     * featuring the frameless Nebula Aurora dual-sparkle + "AI 摘要" inline prefix, subtle
     * Nebula-tinted summary lines, and a one-shot Wave Wash sweep when toggled ON.
     */
    static final class SummaryPreviewView extends WashPreviewView {
        private final String mSummaryLabel = Messages.SUMMARY.get();
        private final String mCountLabel = Messages.PREVIEW_ALERTS.get();

        private final Paint mCountPaint = new Paint(Paint.ANTI_ALIAS_FLAG);

        SummaryPreviewView(Context context, Palette palette) {
            super(context, palette, 166f);
            mCountPaint.setTypeface(typeface(500));
            mCountPaint.setTextSize(dpF(context, 9.4f));
        }

        @Override
        protected void onDraw(Canvas canvas) {
            float totalW = getWidth();
            float totalH = getHeight();
            if (totalW <= 0f || totalH <= 0f) return;

            float s = mProgress;
            float stageLeft = drawStage(canvas, totalW, totalH);
            float stageRight = totalW - stageLeft;

            float padH = dpF(getContext(), 16f);
            float left = stageLeft + padH;
            float right = stageRight - padH;
            float cardRadius = dpF(getContext(), 12f);

            // OFF state: 3 separate raw cards from same app
            float rawCardH = dpF(getContext(), 38f);
            float rawGap = dpF(getContext(), 8f);
            float rawTotalH = rawCardH * 3f + rawGap * 2f;
            float rawStartY = (totalH - rawTotalH) * 0.5f;

            // ON state: 1 clean Apple-minimal AI-summarized card with 2 folded depth cards underneath
            float mergedH = dpF(getContext(), 76f);
            float stackPeek1 = dpF(getContext(), 7f);
            float stackPeek2 = dpF(getContext(), 13f);
            float mergedTop = (totalH - (mergedH + stackPeek2)) * 0.5f;

            // Draw Card 3 (back-most folded layer when ON)
            float c3Inset = dpF(getContext(), 16f) * s;
            float c3Top = lerp(rawStartY + (rawCardH + rawGap) * 2f, mergedTop + mergedH - rawCardH + stackPeek2, s);
            drawLayerCard(canvas, left + c3Inset, c3Top, right - c3Inset, c3Top + rawCardH,
                    cardRadius - dpF(getContext(), 2f) * s,
                    lerp(1f, mPalette.dark ? 0.42f : 0.60f, s),
                    1f - s, 0.36f, 0.62f);

            // Draw Card 2 (middle folded layer when ON)
            float c2Inset = dpF(getContext(), 8f) * s;
            float c2Top = lerp(rawStartY + rawCardH + rawGap, mergedTop + mergedH - rawCardH + stackPeek1, s);
            drawLayerCard(canvas, left + c2Inset, c2Top, right - c2Inset, c2Top + rawCardH,
                    cardRadius - dpF(getContext(), 1f) * s,
                    lerp(1f, mPalette.dark ? 0.68f : 0.84f, s),
                    1f - s, 0.44f, 0.70f);

            // Draw Card 1 (primary card -> transitions cleanly into frameless Nebula AI Summary card)
            float c1Top = lerp(rawStartY, mergedTop, s);
            float c1H = lerp(rawCardH, mergedH, s);
            drawPrimarySummaryCard(canvas, left, c1Top, right, c1Top + c1H, cardRadius, s);
        }

        private void drawLayerCard(
                Canvas canvas,
                float left, float top, float right, float bottom,
                float radius,
                float cardAlpha,
                float contentAlpha,
                float line1Ratio,
                float line2Ratio) {
            mRect.set(left, top, right, bottom);
            buildSquirclePath(mRect, radius, mCardPath);
            mFillPaint.setShader(null);
            drawLightCardShadow(canvas, withAlpha(0x0A000000, cardAlpha), 0.75f);
            mFillPaint.setColor(withAlpha(mPalette.previewNormalCard, cardAlpha));
            canvas.drawPath(mCardPath, mFillPaint);

            if (contentAlpha <= 0.04f) return;
            float cardH = bottom - top;
            float iconSize = dpF(getContext(), 20f);
            float iconLeft = left + dpF(getContext(), 10f);
            float iconTop = top + (cardH - iconSize) * 0.5f;
            mRect.set(iconLeft, iconTop, iconLeft + iconSize, iconTop + iconSize);
            buildSquirclePath(mRect, dpF(getContext(), 6f), mIconPath);
            mFillPaint.setColor(withAlpha(mPalette.previewNormalIcon, contentAlpha));
            canvas.drawPath(mIconPath, mFillPaint);

            float textLeft = iconLeft + iconSize + dpF(getContext(), 9f);
            float textMaxW = Math.max(0f, right - dpF(getContext(), 12f) - textLeft);
            float l1H = dpF(getContext(), 5f);
            float l2H = dpF(getContext(), 4.2f);
            float gap = dpF(getContext(), 5f);
            float linesTop = top + (cardH - (l1H + gap + l2H)) * 0.5f;

            mFillPaint.setColor(withAlpha(mPalette.previewSkeletonPrimary, contentAlpha));
            mRect.set(textLeft, linesTop, textLeft + textMaxW * line1Ratio, linesTop + l1H);
            canvas.drawRoundRect(mRect, l1H * 0.5f, l1H * 0.5f, mFillPaint);

            mFillPaint.setColor(withAlpha(mPalette.previewSkeletonSecondary, contentAlpha));
            mRect.set(textLeft, linesTop + l1H + gap, textLeft + textMaxW * line2Ratio, linesTop + l1H + gap + l2H);
            canvas.drawRoundRect(mRect, l2H * 0.5f, l2H * 0.5f, mFillPaint);
        }

        private void drawPrimarySummaryCard(
                Canvas canvas,
                float left, float top, float right, float bottom,
                float radius,
                float s) {
            float cardH = bottom - top;
            mRect.set(left, top, right, bottom);
            buildSquirclePath(mRect, radius, mCardPath);

            // Clean neutral card surface (Apple Intelligence minimal restraint: no colored card border)
            mFillPaint.setShader(null);
            drawLightCardShadow(canvas, 0x0D000000, 1f);
            mFillPaint.setColor(mPalette.previewNormalCard);
            canvas.drawPath(mCardPath, mFillPaint);

            // Neutral app icon squircle (card chrome stays native and calm)
            float iconSize = lerp(dpF(getContext(), 20f), dpF(getContext(), 25f), s);
            float iconLeft = left + dpF(getContext(), 11f);
            float iconTop = lerp(top + (cardH - iconSize) * 0.5f, top + dpF(getContext(), 13f), s);
            mRect.set(iconLeft, iconTop, iconLeft + iconSize, iconTop + iconSize);
            buildSquirclePath(mRect, dpF(getContext(), 7.2f), mIconPath);
            mFillPaint.setColor(mPalette.previewNormalIcon);
            canvas.drawPath(mIconPath, mFillPaint);

            float textLeft = iconLeft + iconSize + dpF(getContext(), 10f);
            float textRight = right - dpF(getContext(), 12f);
            float textMaxW = Math.max(0f, textRight - textLeft);

            // Header row: native app title skeleton bar + subtle "3 条" count badge when ON
            float headerLineH = dpF(getContext(), 5.4f);
            float headerY = lerp(top + (cardH - dpF(getContext(), 14.2f)) * 0.5f, top + dpF(getContext(), 15f), s);
            mFillPaint.setColor(mPalette.previewSkeletonPrimary);
            mRect.set(textLeft, headerY, textLeft + textMaxW * lerp(0.42f, 0.38f, s), headerY + headerLineH);
            canvas.drawRoundRect(mRect, headerLineH * 0.5f, headerLineH * 0.5f, mFillPaint);

            if (s > 0.05f) {
                mCountPaint.setColor(withAlpha(mPalette.textTertiary, s));
                float cw = mCountPaint.measureText(mCountLabel);
                float cBase = (headerY + headerLineH * 0.5f) - (mCountPaint.ascent() + mCountPaint.descent()) * 0.5f;
                canvas.drawText(mCountLabel, textRight - cw, cBase, mCountPaint);
            } else {
                float timeW = dpF(getContext(), 16f);
                float timeH = dpF(getContext(), 4f);
                float timeTop = headerY + (headerLineH - timeH) * 0.5f;
                mFillPaint.setColor(withAlpha(mPalette.previewSkeletonSecondary, 1f - s));
                mRect.set(textRight - timeW, timeTop, textRight, timeTop + timeH);
                canvas.drawRoundRect(mRect, timeH * 0.5f, timeH * 0.5f, mFillPaint);
            }

            // Summary line 1: inline frameless [✦✦ AI 摘要 | ] + subtle Nebula-tinted summary bar
            float sumLineH = dpF(getContext(), 4.8f);
            float sumLine1Y = lerp(headerY + headerLineH + dpF(getContext(), 5f), top + dpF(getContext(), 36f), s);
            float prefixAdvance = drawInlineBadgePrefix(
                    canvas, textLeft, sumLine1Y + sumLineH * 0.5f, s, false, mSummaryLabel);

            int nebulaLine1 = NebulaSummaryVisuals.tintSummaryBodyColor(
                    mPalette.previewSkeletonPrimary, mPalette.dark, mXiaoAiGlow);
            int nebulaLine2 = NebulaSummaryVisuals.tintSummaryBodyColor(
                    mPalette.previewSkeletonSecondary, mPalette.dark, mXiaoAiGlow);

            mFillPaint.setShader(null);
            mFillPaint.setColor(blendColor(mPalette.previewSkeletonSecondary, nebulaLine1, s));
            float s1Start = textLeft + prefixAdvance;
            float s1End = Math.min(textRight, s1Start + Math.max(0f, textRight - s1Start) * lerp(0.68f, 0.94f, s));
            mRect.set(s1Start, sumLine1Y, s1End, sumLine1Y + sumLineH);
            canvas.drawRoundRect(mRect, sumLineH * 0.5f, sumLineH * 0.5f, mFillPaint);

            // Summary line 2 (fades in smoothly aligned to textLeft just like wrapped real TextView)
            float sumLine2Y = sumLine1Y + sumLineH + dpF(getContext(), 7.5f);
            if (s > 0.05f) {
                mFillPaint.setColor(withAlpha(nebulaLine2, s));
                mRect.set(textLeft, sumLine2Y, textLeft + textMaxW * 0.72f, sumLine2Y + sumLineH);
                canvas.drawRoundRect(mRect, sumLineH * 0.5f, sumLineH * 0.5f, mFillPaint);
            }

            drawPreviewWash(canvas, textLeft, textRight,
                    sumLine1Y - dpF(getContext(), 6f), sumLine2Y + sumLineH + dpF(getContext(), 6f), s);
        }
    }

    /**
     * Dedicated HyperOS settings illustration for "AI 概括":
     * OFF shows a tall, dense 5-line single long notification card; ON smoothly condenses
     * the card vertically into a sleek compact card with single-sparkle "✦ AI 概括 |" and
     * 1-2 tinted summary lines, playing a 780ms tilted optical Wave Wash sweep on toggle
     * or glow style switch.
     */
    static final class RecapPreviewView extends WashPreviewView {
        private final String mRecapLabel = Messages.RECAP.get();
        private static final float[] LONG_LINE_RATIOS = {0.96f, 0.92f, 0.88f, 0.94f, 0.62f};

        RecapPreviewView(Context context, Palette palette) {
            super(context, palette, 166f);
        }

        @Override
        protected void onDraw(Canvas canvas) {
            float totalW = getWidth();
            float totalH = getHeight();
            if (totalW <= 0f || totalH <= 0f) return;

            float s = mProgress;
            float stageLeft = drawStage(canvas, totalW, totalH);
            float stageRight = totalW - stageLeft;

            float padH = dpF(getContext(), 16f);
            float left = stageLeft + padH;
            float right = stageRight - padH;
            float cardRadius = dpF(getContext(), 12f);

            // OFF: tall dense 5-line single card; ON: sleek condensed 2-line single card
            float cardH = lerp(dpF(getContext(), 124f), dpF(getContext(), 76f), s);
            float cardTop = (totalH - cardH) * 0.5f;

            mRect.set(left, cardTop, right, cardTop + cardH);
            buildSquirclePath(mRect, cardRadius, mCardPath);

            // Clean neutral single notification surface (no colored border)
            mFillPaint.setShader(null);
            drawLightCardShadow(canvas, 0x0D000000, 1f);
            mFillPaint.setColor(mPalette.previewNormalCard);
            canvas.drawPath(mCardPath, mFillPaint);

            int cardClip = canvas.save();
            canvas.clipPath(mCardPath);

            // App icon squircle
            float iconSize = dpF(getContext(), 25f);
            float iconLeft = left + dpF(getContext(), 11f);
            float iconTop = cardTop + dpF(getContext(), 13f);
            mRect.set(iconLeft, iconTop, iconLeft + iconSize, iconTop + iconSize);
            buildSquirclePath(mRect, dpF(getContext(), 7.2f), mIconPath);
            mFillPaint.setColor(mPalette.previewNormalIcon);
            canvas.drawPath(mIconPath, mFillPaint);

            float textLeft = iconLeft + iconSize + dpF(getContext(), 10f);
            float textRight = right - dpF(getContext(), 12f);
            float textMaxW = Math.max(0f, textRight - textLeft);

            // Header row: title skeleton bar + subtle time pill
            float headerLineH = dpF(getContext(), 5.4f);
            float headerY = cardTop + dpF(getContext(), 15f);
            mFillPaint.setColor(mPalette.previewSkeletonPrimary);
            mRect.set(textLeft, headerY, textLeft + textMaxW * 0.42f, headerY + headerLineH);
            canvas.drawRoundRect(mRect, headerLineH * 0.5f, headerLineH * 0.5f, mFillPaint);

            float timeW = dpF(getContext(), 16f);
            float timeH = dpF(getContext(), 4f);
            float timeTop = headerY + (headerLineH - timeH) * 0.5f;
            mFillPaint.setColor(mPalette.previewSkeletonSecondary);
            mRect.set(textRight - timeW, timeTop, textRight, timeTop + timeH);
            canvas.drawRoundRect(mRect, timeH * 0.5f, timeH * 0.5f, mFillPaint);

            // Line 1: transitions from raw long paragraph start to [✦ AI 概括 | concise tinted bar]
            float rawLineH = dpF(getContext(), 4.4f);
            float line1H = lerp(rawLineH, dpF(getContext(), 4.8f), s);
            float line1Y = lerp(headerY + headerLineH + dpF(getContext(), 9f), cardTop + dpF(getContext(), 36f), s);
            float prefixAdvance = drawInlineBadgePrefix(
                    canvas, textLeft, line1Y + line1H * 0.5f, s, true, mRecapLabel);

            int tintedLine1 = NebulaSummaryVisuals.tintSummaryBodyColor(
                    mPalette.previewSkeletonPrimary, mPalette.dark, mXiaoAiGlow);
            int tintedLine2 = NebulaSummaryVisuals.tintSummaryBodyColor(
                    mPalette.previewSkeletonSecondary, mPalette.dark, mXiaoAiGlow);

            mFillPaint.setShader(null);
            mFillPaint.setColor(blendColor(mPalette.previewSkeletonSecondary, tintedLine1, s));
            float l1Start = textLeft + prefixAdvance;
            float l1Ratio = lerp(LONG_LINE_RATIOS[0], 0.94f, s);
            float l1End = Math.min(textRight, l1Start + Math.max(0f, textRight - l1Start) * l1Ratio);
            mRect.set(l1Start, line1Y, l1End, line1Y + line1H);
            canvas.drawRoundRect(mRect, line1H * 0.5f, line1H * 0.5f, mFillPaint);

            // Line 2: transitions from raw dense line 2 into concise tinted line 2
            float rawGap = dpF(getContext(), 7.2f);
            float line2Y = line1Y + line1H + lerp(rawGap, dpF(getContext(), 7.5f), s);
            mFillPaint.setColor(blendColor(mPalette.previewSkeletonSecondary, tintedLine2, s));
            float l2Ratio = lerp(LONG_LINE_RATIOS[1], 0.68f, s);
            mRect.set(textLeft, line2Y, textLeft + textMaxW * l2Ratio, line2Y + line1H);
            canvas.drawRoundRect(mRect, line1H * 0.5f, line1H * 0.5f, mFillPaint);

            // Lines 3..5: dense long-message body lines that smoothly collapse & fade away when ON
            float extraAlpha = Math.max(0f, Math.min(1f, 1f - s * 1.45f));
            if (extraAlpha > 0.02f) {
                float step = rawLineH + rawGap;
                mFillPaint.setColor(withAlpha(mPalette.previewSkeletonSecondary, extraAlpha));
                for (int idx = 2; idx < LONG_LINE_RATIOS.length; idx++) {
                    float ly = line2Y + step * (idx - 1) - dpF(getContext(), 8f) * s;
                    mRect.set(textLeft, ly, textLeft + textMaxW * LONG_LINE_RATIOS[idx], ly + rawLineH);
                    canvas.drawRoundRect(mRect, rawLineH * 0.5f, rawLineH * 0.5f, mFillPaint);
                }
            }

            drawPreviewWash(canvas, textLeft, textRight,
                    line1Y - dpF(getContext(), 6f), line2Y + line1H + dpF(getContext(), 6f), s);

            canvas.restoreToCount(cardClip);
        }
    }

    /**
     * Dedicated HyperOS settings illustration for "重要通知":
     * Apple Intelligence-inspired unified merged card with internal hairlines, shared bottom
     * "[Apple Intelligence 7-lobe icon] 重要通知" Footer, and crisp perimeter-only dual-style glow.
     */
    static final class PriorityPreviewView extends OneShotPreviewView {
        private final String mPriorityLabel = Messages.PRIORITY.get();
        private static final float[] RIM_STOPS = {0f, 0.25f, 0.50f, 0.75f, 1f};
        private static final float[] COMET_STOPS = {0f, 0.68f, 0.80f, 0.88f, 0.95f, 1f};
        private static final float[] AURA_WIDTHS_DP = {9.6f, 6.2f, 3.4f, 1.6f};
        private static final float[] AURA_ALPHAS_DARK = {0.045f, 0.095f, 0.165f, 0.235f};
        private static final float[] AURA_ALPHAS_LIGHT = {0.025f, 0.055f, 0.095f, 0.140f};

        private final Paint mAuraPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint mIconPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint mTextPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path mAppleLogoPath = new Path();
        private SweepGradient cardRim, aura, comet;

        PriorityPreviewView(Context context, Palette palette) {
            super(context, palette, 216f, 1250L);
            rebuildShaders();
            mStrokePaint.setStrokeJoin(Paint.Join.ROUND);
            mAuraPaint.setStyle(Paint.Style.STROKE);
            mAuraPaint.setStrokeJoin(Paint.Join.ROUND);
            mTextPaint.setTypeface(typeface(500));
            mTextPaint.setTextSize(dpF(context, 9.8f));
        }

        @Override
        void rebuildShaders() {
            boolean dark = mPalette.dark;
            if (mXiaoAiGlow) {
                int orange = dark ? 0xFFFF9E57 : GlowStyle.XIAOAI_LIGHT_ORANGE;
                int rose = dark ? 0xFFFF6BB8 : GlowStyle.XIAOAI_LIGHT_ROSE;
                int violet = dark ? 0xFFC280FF : GlowStyle.XIAOAI_LIGHT_VIOLET;
                int blue = dark ? 0xFF5CA8FF : GlowStyle.XIAOAI_LIGHT_BLUE;
                cardRim = new SweepGradient(0, 0, new int[]{
                        withAlpha(orange, dark ? .94f : .86f),
                        withAlpha(rose, dark ? .92f : .84f),
                        withAlpha(violet, dark ? .92f : .85f),
                        withAlpha(blue, dark ? .92f : .84f),
                        withAlpha(orange, dark ? .94f : .86f)}, RIM_STOPS);
                aura = new SweepGradient(0, 0, new int[]{orange, rose, violet, blue, orange}, RIM_STOPS);
                comet = new SweepGradient(0, 0, new int[]{0, 0, withAlpha(orange, .76f),
                        withAlpha(0xFFFFF6F2, .95f), withAlpha(rose, .76f), 0}, COMET_STOPS);
            } else {
                int cyan = mPalette.previewNebulaCyan;
                int azure = mPalette.previewNebulaAzure;
                int violet = mPalette.previewNebulaViolet;
                int moon = mPalette.previewNebulaMoon;
                cardRim = new SweepGradient(0, 0, new int[]{
                        withAlpha(cyan, dark ? .92f : .85f),
                        withAlpha(azure, dark ? .88f : .82f),
                        withAlpha(violet, dark ? .90f : .84f),
                        withAlpha(moon, dark ? .94f : .78f),
                        withAlpha(cyan, dark ? .92f : .85f)}, RIM_STOPS);
                aura = new SweepGradient(0, 0, new int[]{cyan, azure, violet, moon, cyan}, RIM_STOPS);
                comet = new SweepGradient(0, 0, new int[]{0, 0, withAlpha(cyan, .74f),
                        withAlpha(0xFFFFFFFF, .95f), withAlpha(violet, .72f), 0}, COMET_STOPS);
            }
        }

        @Override
        protected void onDraw(Canvas canvas) {
            float totalW = getWidth();
            float totalH = getHeight();
            if (totalW <= 0f || totalH <= 0f) return;

            float p = mProgress;
            float stageLeft = drawStage(canvas, totalW, totalH);
            float stageRight = totalW - stageLeft;

            float outerPadH = dpF(getContext(), 16f);
            float cardLeft = stageLeft + outerPadH;
            float cardRight = stageRight - outerPadH;
            float rowH = dpF(getContext(), 41f);
            float normalGap = dpF(getContext(), 9f);
            float footerH = dpF(getContext(), 28f);
            float sectionGap = dpF(getContext(), 14f);
            float cardRadius = dpF(getContext(), 13.5f);

            // OFF layout: 3 ordinary independent cards
            float offTotalH = rowH * 3f + normalGap * 2f;
            float offStartY = (totalH - offTotalH) * 0.5f;

            // ON layout: 1 unified merged priority card (2 rows + shared bottom Footer) + 1 ordinary card below
            float mergedH = rowH * 2f + footerH;
            float onTotalH = mergedH + sectionGap + rowH;
            float onStartY = Math.max(dpF(getContext(), 12f), (totalH - onTotalH) * 0.5f);

            float card1Y = lerp(offStartY, onStartY, p);
            float card2Y = lerp(offStartY + rowH + normalGap, onStartY + rowH, p);
            float card3Y = lerp(offStartY + (rowH + normalGap) * 2f, onStartY + mergedH + sectionGap, p);

            int activeCardFill = mPalette.dark ? 0xFF1F1E24 : 0xFFFFFFFF;
            int mergedFill = blendColor(mPalette.previewNormalCard, activeCardFill, p);
            int pIconBg = blendColor(mPalette.previewNormalIcon,
                    mPalette.dark ? 0xFF33313B : 0xFFE9ECF2, p);
            int pLine1 = blendColor(mPalette.previewSkeletonPrimary,
                    mPalette.dark ? 0xE6FFFFFF : 0xCC181B24, p);
            int pLine2 = blendColor(mPalette.previewSkeletonSecondary,
                    mPalette.dark ? 0x7AFFFFFF : 0x62181B24, p);

            // 1. Unified merged card backdrop + perimeter glow (fades in as cards merge)
            if (p < 0.995f) {
                float sepAlpha = 1f - p;
                drawCardShell(canvas, cardLeft, card1Y, cardRight, card1Y + rowH,
                        cardRadius, withAlpha(mPalette.previewNormalCard, sepAlpha));
                drawCardShell(canvas, cardLeft, card2Y, cardRight, card2Y + rowH,
                        cardRadius, withAlpha(mPalette.previewNormalCard, sepAlpha));
            }
            if (p > 0.02f) {
                float curMergedBot = card2Y + rowH + footerH * p;
                mRect.set(cardLeft, card1Y, cardRight, curMergedBot);
                buildSquirclePath(mRect, cardRadius, mCardPath);
                float cx = mRect.centerX();
                float cy = mRect.centerY();
                float rot = -28f + mEffectProgress * 360f;

                // 1a. Crisp Figma-calibrated Gaussian-feathered outer halo purely outside card
                int haloSaved = canvas.save();
                canvas.clipOutPath(mCardPath);
                mAuraPaint.setShader(sweep(aura, cx, cy, rot));
                float[] alphas = mPalette.dark ? AURA_ALPHAS_DARK : AURA_ALPHAS_LIGHT;
                for (int i = 0; i < AURA_WIDTHS_DP.length; i++) {
                    float a = alphas[i] * (1f + 0.45f * mEffectBoost) * p;
                    mAuraPaint.setStrokeWidth(dpF(getContext(), AURA_WIDTHS_DP[i]));
                    mAuraPaint.setAlpha(Math.min(255, Math.round(a * 255f)));
                    canvas.drawPath(mCardPath, mAuraPaint);
                }
                canvas.restoreToCount(haloSaved);
                mAuraPaint.setShader(null);

                // 1b. Clean unobstructed card surface (zero muddy inward color bleed)
                drawCardShell(canvas, cardLeft, card1Y, cardRight, curMergedBot,
                        cardRadius, withAlpha(mergedFill, p));
            }

            // 2. Priority row 1 & row 2 skeleton contents
            drawSkeletonRowContent(canvas, cardLeft, card1Y, cardRight, card1Y + rowH,
                    pIconBg, pLine1, pLine2, 0.48f, 0.78f);
            drawSkeletonRowContent(canvas, cardLeft, card2Y, cardRight, card2Y + rowH,
                    pIconBg, pLine1, pLine2, 0.40f, 0.68f);

            // 3. Internal hairlines + shared bottom "[7-lobe icon] 重要通知" Footer
            if (p > 0.04f) {
                float contentInset = dpF(getContext(), 11f);
                float lineL = cardLeft + contentInset;
                float lineR = cardRight - contentInset;
                int hairlineColor = mPalette.dark ? 0x2EFFFFFF : 0x1A000000;
                mStrokePaint.setShader(null);
                mStrokePaint.setStrokeCap(Paint.Cap.BUTT);
                mStrokePaint.setStrokeWidth(dpF(getContext(), 0.65f));
                mStrokePaint.setColor(withAlpha(hairlineColor, p));

                canvas.drawLine(lineL, card2Y, lineR, card2Y, mStrokePaint);
                float footerTop = card2Y + rowH;
                canvas.drawLine(lineL, footerTop, lineR, footerTop, mStrokePaint);

                float footerCenterY = footerTop + (footerH * p) * 0.5f;
                float logoSize = dpF(getContext(), 11.2f);
                float logoGap = dpF(getContext(), 4.8f);
                int inkColor = mPalette.dark ? 0xD8FFFFFF : 0x9E000000;
                mIconPaint.setColor(withAlpha(inkColor, p));
                ReduceInterruptions.drawAppleIntelMono(
                        canvas, lineL, footerCenterY - logoSize * 0.5f, logoSize,
                        mIconPaint, 1.85f, mAppleLogoPath);
                if (mEffectBoost > 0.01f) {
                    int glint = mXiaoAiGlow
                            ? (mPalette.dark ? 0xFFFFB28A : 0xFFE53882)
                            : (mPalette.dark ? 0xFF8BEAFF : 0xFF3D8BFF);
                    mIconPaint.setColor(withAlpha(glint, 0.55f * mEffectBoost * p));
                    ReduceInterruptions.drawAppleIntelMono(
                            canvas, lineL, footerCenterY - logoSize * 0.5f, logoSize,
                            mIconPaint, 2.0f, mAppleLogoPath);
                }

                mTextPaint.setColor(withAlpha(inkColor, p));
                float baseline = footerCenterY - (mTextPaint.ascent() + mTextPaint.descent()) * 0.5f;
                canvas.drawText(mPriorityLabel, lineL + logoSize + logoGap, baseline, mTextPaint);

                // 4. Crisp thin glass rim around the unified merged card
                float curMergedBot = card2Y + rowH + footerH * p;
                float rimInset = dpF(getContext(), 0.4f);
                mRect.set(cardLeft + rimInset, card1Y + rimInset,
                        cardRight - rimInset, curMergedBot - rimInset);
                buildSquirclePath(mRect, Math.max(0f, cardRadius - rimInset), mCardPath);
                float cx = mRect.centerX();
                float cy = mRect.centerY();
                float rot = -28f + mEffectProgress * 360f;

                mStrokePaint.setAlpha(Math.round(255 * p));
                mStrokePaint.setShader(sweep(cardRim, cx, cy, rot));
                mStrokePaint.setStrokeWidth(dpF(getContext(), 1.25f));
                canvas.drawPath(mCardPath, mStrokePaint);

                mStrokePaint.setShader(null);
                mStrokePaint.setColor(withAlpha(mPalette.dark ? 0x52FFFFFF : 0x38FFFFFF, p));
                mStrokePaint.setStrokeWidth(dpF(getContext(), 0.45f));
                canvas.drawPath(mCardPath, mStrokePaint);

                if (mEffectBoost > 0.01f) {
                    mStrokePaint.setAlpha(Math.round(255 * p * mEffectBoost));
                    mStrokePaint.setShader(sweep(comet, cx, cy, -110f + mEffectProgress * 360f));
                    mStrokePaint.setStrokeWidth(dpF(getContext(), 1.5f));
                    canvas.drawPath(mCardPath, mStrokePaint);
                }
                mStrokePaint.setShader(null);
            }

            // 5. Third notification card (ordinary notification separated cleanly below)
            drawNormalCard(
                    canvas,
                    cardLeft, card3Y, cardRight, card3Y + rowH,
                    cardRadius,
                    0.34f, 0.58f,
                    lerp(1.0f, 0.78f, p));
        }

        private void drawCardShell(Canvas canvas, float left, float top, float right, float bottom,
                                   float radius, int fillColor) {
            mRect.set(left, top, right, bottom);
            buildSquirclePath(mRect, radius, mCardPath);
            mFillPaint.setShader(null);
            drawLightCardShadow(canvas, withAlpha(0x0A000000, Color.alpha(fillColor) / 255f), 0.7f);
            mFillPaint.setColor(fillColor);
            canvas.drawPath(mCardPath, mFillPaint);
        }

        private void drawSkeletonRowContent(
                Canvas canvas,
                float left, float top, float right, float bottom,
                int iconBg,
                int linePrimaryColor,
                int lineSecondaryColor,
                float line1Ratio,
                float line2Ratio) {
            float rowH = bottom - top;
            float iconSize = dpF(getContext(), 21.5f);
            float iconLeft = left + dpF(getContext(), 11f);
            float iconTop = top + (rowH - iconSize) * 0.5f;
            mRect.set(iconLeft, iconTop, iconLeft + iconSize, iconTop + iconSize);
            buildSquirclePath(mRect, dpF(getContext(), 6.5f), mIconPath);
            mFillPaint.setShader(null);
            mFillPaint.setColor(iconBg);
            canvas.drawPath(mIconPath, mFillPaint);

            float textLeft = iconLeft + iconSize + dpF(getContext(), 9f);
            float textMaxW = Math.max(0f, right - dpF(getContext(), 12f) - textLeft);
            float line1H = dpF(getContext(), 5.2f);
            float line2H = dpF(getContext(), 4.2f);
            float lineGap = dpF(getContext(), 5.2f);
            float linesTop = top + (rowH - (line1H + lineGap + line2H)) * 0.5f;

            mFillPaint.setColor(linePrimaryColor);
            mRect.set(textLeft, linesTop, textLeft + textMaxW * line1Ratio, linesTop + line1H);
            canvas.drawRoundRect(mRect, line1H * 0.5f, line1H * 0.5f, mFillPaint);

            float timeW = dpF(getContext(), 15f);
            float timeH = dpF(getContext(), 3.8f);
            float timeTop = linesTop + (line1H - timeH) * 0.5f;
            mFillPaint.setColor(withAlpha(lineSecondaryColor, 0.85f));
            mRect.set(right - dpF(getContext(), 11f) - timeW, timeTop,
                    right - dpF(getContext(), 11f), timeTop + timeH);
            canvas.drawRoundRect(mRect, timeH * 0.5f, timeH * 0.5f, mFillPaint);

            mFillPaint.setColor(lineSecondaryColor);
            float line2Top = linesTop + line1H + lineGap;
            mRect.set(textLeft, line2Top, textLeft + textMaxW * line2Ratio, line2Top + line2H);
            canvas.drawRoundRect(mRect, line2H * 0.5f, line2H * 0.5f, mFillPaint);
        }

        private void drawNormalCard(
                Canvas canvas,
                float left, float top, float right, float bottom,
                float radius,
                float line1Ratio,
                float line2Ratio,
                float alphaScale) {
            drawCardShell(canvas, left, top, right, bottom, radius,
                    withAlpha(mPalette.previewNormalCard, alphaScale));
            drawSkeletonRowContent(canvas, left, top, right, bottom,
                    withAlpha(mPalette.previewNormalIcon, alphaScale),
                    withAlpha(mPalette.previewSkeletonPrimary, alphaScale),
                    withAlpha(mPalette.previewSkeletonSecondary, alphaScale),
                    line1Ratio, line2Ratio);
        }
    }

    /**
     * Dedicated HyperOS settings illustration for "减少干扰" (Reduce Interruptions):
     * when enabled, displays the Apple Intelligence style iridescent 7-lobe focus pill,
     * highlights the VIP notification breaking through with alerts, and softly dims ordinary
     * notifications while keeping them visible in the notification list.
     */
    static final class ReducePreviewView extends PreviewView {
        private final String mModeLabel = Messages.REDUCE_INTERRUPTIONS.get();
        private final String mAllowLabel = Messages.PREVIEW_ALLOWED.get();

        private final ReduceInterruptions.AppleIntelIridescentPainter mAppleIconPainter;
        private final Paint mPillBorderPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint mPillTextPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint mBadgeTextPaint = new Paint(Paint.ANTI_ALIAS_FLAG);

        private SweepGradient mPillBorderSweep;
        private LinearGradient mPillTextFallback;
        private final RuntimeShader mPillTextShader = GlowStyle.createIslandTextGlowShader();

        private SweepGradient aura, cardRim;
        private float mShimmerPhaseDeg;
        private ValueAnimator mShimmerAnimator;

        ReducePreviewView(Context context, Palette palette) {
            super(context, palette, 178f);
            mAppleIconPainter = new ReduceInterruptions.AppleIntelIridescentPainter(true);
            rebuildShaders();
            mPillBorderPaint.setStyle(Paint.Style.STROKE);
            mPillBorderPaint.setStrokeWidth(dpF(context, 1.35f));
            mPillTextPaint.setTypeface(typeface(600));
            mPillTextPaint.setTextSize(dpF(context, 9.6f));
            mBadgeTextPaint.setTypeface(typeface(600));
            mBadgeTextPaint.setTextSize(dpF(context, 8.8f));
        }

        private void rebuildShaders() {
            float[] stops = {0, .24f, .50f, .74f, 1};
            boolean dark = mPalette.dark;
            if (mXiaoAiGlow) {
                int orange = dark ? GlowStyle.XIAOAI_DARK_ORANGE : GlowStyle.XIAOAI_LIGHT_ORANGE;
                int blue = dark ? GlowStyle.XIAOAI_DARK_BLUE : GlowStyle.XIAOAI_LIGHT_BLUE;
                int rose = dark ? GlowStyle.XIAOAI_DARK_ROSE : GlowStyle.XIAOAI_LIGHT_ROSE;
                int violet = dark ? GlowStyle.XIAOAI_DARK_VIOLET : GlowStyle.XIAOAI_LIGHT_VIOLET;
                aura = new SweepGradient(0, 0, new int[]{orange, blue, rose, violet, orange}, stops);
                cardRim = new SweepGradient(0, 0, new int[]{
                        withAlpha(orange, dark ? .94f : .88f),
                        withAlpha(blue, dark ? .90f : .84f),
                        withAlpha(rose, dark ? .92f : .86f),
                        withAlpha(violet, dark ? .92f : .86f),
                        withAlpha(orange, dark ? .94f : .88f)}, stops);
                mPillBorderSweep = new SweepGradient(0, 0, new int[]{
                        GlowStyle.XIAOAI_DARK_ORANGE, GlowStyle.XIAOAI_DARK_BLUE,
                        GlowStyle.XIAOAI_DARK_ROSE, GlowStyle.XIAOAI_DARK_VIOLET,
                        GlowStyle.XIAOAI_DARK_ORANGE}, stops);
                mPillTextFallback = linear(new float[]{0f, 0.34f, 0.68f, 1f},
                        0xFFFFB876, 0xFFFF86C2, 0xFFCC9EFF, 0xFF7FC8FF);
            } else {
                int cyan = mPalette.previewNebulaCyan;
                int azure = mPalette.previewNebulaAzure;
                int violet = mPalette.previewNebulaViolet;
                int moon = mPalette.previewNebulaMoon;
                aura = new SweepGradient(0, 0, new int[]{cyan, azure, violet, moon, cyan}, stops);
                cardRim = new SweepGradient(0, 0, new int[]{withAlpha(cyan, dark ? .84f : .78f),
                        withAlpha(azure, dark ? .80f : .74f), withAlpha(violet, dark ? .84f : .78f),
                        withAlpha(moon, dark ? .86f : .65f), withAlpha(cyan, dark ? .84f : .78f)}, stops);
                mPillBorderSweep = new SweepGradient(0, 0, new int[]{
                        GlowStyle.NEBULA_DARK_CYAN, GlowStyle.NEBULA_DARK_AZURE,
                        GlowStyle.NEBULA_DARK_VIOLET, GlowStyle.NEBULA_DARK_MOON,
                        GlowStyle.NEBULA_DARK_CYAN}, stops);
                mPillTextFallback = linear(new float[]{0f, 0.38f, 0.72f, 1f},
                        0xFF80EEFF, 0xFF8EC8FF, 0xFFCCB2FF, 0xFFEDF8FF);
            }
        }

        @Override
        protected void onGlowStyleChanged(boolean replayDemo) {
            rebuildSparkle(mPalette);
            rebuildShaders();
            if (replayDemo) {
                syncShimmerState();
            }
        }

        void setReduceEnabled(boolean enabled, boolean animate) {
            setPreviewEnabled(enabled, animate, null, null);
            syncShimmerState();
        }

        private void syncShimmerState() {
            if (!mEnabled || !isAttachedToWindow() || !ValueAnimator.areAnimatorsEnabled()) {
                cancelSecondaryAnimator();
                return;
            }
            if (mShimmerAnimator != null && mShimmerAnimator.isRunning()) {
                return;
            }
            mShimmerAnimator = ValueAnimator.ofFloat(0f, 360f);
            mShimmerAnimator.setDuration(7200L);
            mShimmerAnimator.setRepeatCount(ValueAnimator.INFINITE);
            mShimmerAnimator.setInterpolator(new LinearInterpolator());
            mShimmerAnimator.addUpdateListener(anim -> {
                mShimmerPhaseDeg = (float) anim.getAnimatedValue();
                invalidate();
            });
            mShimmerAnimator.start();
        }

        @Override
        protected void onAttachedToWindow() {
            super.onAttachedToWindow();
            syncShimmerState();
        }

        @Override
        protected void cancelSecondaryAnimator() {
            if (mShimmerAnimator != null) {
                mShimmerAnimator.cancel();
                mShimmerAnimator = null;
            }
            mShimmerPhaseDeg = 0f;
        }

        @Override
        protected void onDraw(Canvas canvas) {
            float totalW = getWidth();
            float totalH = getHeight();
            if (totalW <= 0f || totalH <= 0f) return;

            float r = mProgress;
            float stageLeft = drawStage(canvas, totalW, totalH);
            float stageRight = totalW - stageLeft;
            float stageW = stageRight - stageLeft;

            float padH = dpF(getContext(), 14f);
            float left = stageLeft + padH;
            float right = stageRight - padH;
            float cardRadius = dpF(getContext(), 11f);
            float cardH = dpF(getContext(), 38f);
            float cardGap = dpF(getContext(), 8f);

            // OFF vertical layout: 3 ordinary interrupting cards centered
            float offTotalH = cardH * 3f + cardGap * 2f;
            float offStartY = (totalH - offTotalH) * 0.5f;

            // ON vertical layout: top "减少干扰" Apple Intelligence pill + 1 breakthrough card + 2 quiet cards
            float pillH = dpF(getContext(), 22f);
            float pillGap = dpF(getContext(), 9f);
            float onTotalH = pillH + pillGap + cardH * 3f + cardGap * 2f;
            float onTop = Math.max(dpF(getContext(), 9f), (totalH - onTotalH) * 0.5f);

            // 1. Top "减少干扰" Super Island glow pill (pure-black island + flowing style border & glowing text)
            if (r > 0.02f) {
                float iconSize = dpF(getContext(), 15.5f);
                float labelW = mPillTextPaint.measureText(mModeLabel);
                float pillPadStart = dpF(getContext(), 7.5f);
                float pillPadEnd = dpF(getContext(), 9.5f);
                float iconTextGap = dpF(getContext(), 4.0f);
                float pillW = pillPadStart + iconSize + iconTextGap + labelW + pillPadEnd;
                float pillLeft = stageLeft + (stageW - pillW) * 0.5f;
                float pillTop = lerp(onTop - dpF(getContext(), 6f), onTop, r);
                float pillRight = pillLeft + pillW;
                float pillCx = (pillLeft + pillRight) * 0.5f;
                float pillCy = pillTop + pillH * 0.5f;
                float pillR = pillH * 0.5f;

                mRect.set(pillLeft, pillTop, pillRight, pillTop + pillH);
                float pillRot = -32f + mShimmerPhaseDeg;

                // Soft outward island plasma halo
                mStrokePaint.setShader(sweep(mPillBorderSweep, pillCx, pillCy, pillRot));
                mStrokePaint.setStrokeWidth(dpF(getContext(), 4.4f));
                mStrokePaint.setAlpha(Math.round((mPalette.dark ? 0.16f : 0.13f) * r * 255f));
                canvas.drawRoundRect(mRect, pillR, pillR, mStrokePaint);
                mStrokePaint.setStrokeWidth(dpF(getContext(), 2.2f));
                mStrokePaint.setAlpha(Math.round((mPalette.dark ? 0.24f : 0.20f) * r * 255f));
                canvas.drawRoundRect(mRect, pillR, pillR, mStrokePaint);
                mStrokePaint.setShader(null);
                mStrokePaint.setAlpha(255);

                // Authentic pure-black Super Island pill body
                mFillPaint.setShader(null);
                mFillPaint.setColor(withAlpha(0xFF0A0A0E, r));
                canvas.drawRoundRect(mRect, pillR, pillR, mFillPaint);

                // Vivid Super XiaoAi / Nebula glowing pill rim
                mPillBorderPaint.setShader(sweep(mPillBorderSweep, pillCx, pillCy, pillRot));
                mPillBorderPaint.setStrokeWidth(dpF(getContext(), 1.35f));
                mPillBorderPaint.setAlpha(Math.round(255f * r));
                canvas.drawRoundRect(mRect, pillR, pillR, mPillBorderPaint);
                mPillBorderPaint.setShader(null);

                mAppleIconPainter.draw(
                        canvas,
                        pillLeft + pillPadStart,
                        pillTop + (pillH - iconSize) * 0.5f,
                        iconSize,
                        1.72f,
                        0.06f,
                        mShimmerPhaseDeg,
                        r);

                // Flowing gradient + soft white sweep highlight on "减少干扰" text
                float textX = pillLeft + pillPadStart + iconSize + iconTextGap;
                float baseline = pillCy - (mPillTextPaint.ascent() + mPillTextPaint.descent()) * 0.5f;
                if (mPillTextShader != null) {
                    float cycle = (mShimmerPhaseDeg % 360f) / 360f;
                    float sheenT = (cycle * 3f) % 1f;
                    float sheenPos = -0.35f + 1.70f * sheenT;
                    mPillTextShader.setFloatUniform("uOriginX", textX);
                    mPillTextShader.setFloatUniform("uWidth", Math.max(labelW, 1f));
                    mPillTextShader.setFloatUniform("uPhase", cycle * 2f);
                    mPillTextShader.setFloatUniform("uSheenPos", sheenPos);
                    mPillTextShader.setFloatUniform("uStyle", GlowStyle.paletteBlend());
                    mPillTextShader.setFloatUniform("uDark", 1f);
                    mPillTextPaint.setShader(mPillTextShader);
                } else {
                    mPillTextPaint.setShader(line(mPillTextFallback, textX, 0f, textX + labelW, 0f));
                }
                mPillTextPaint.setAlpha(Math.round(255f * r));
                mPillTextPaint.setShadowLayer(
                        dpF(getContext(), 2.8f), 0f, 0f,
                        withAlpha(GlowStyle.islandTextShadowColor(mXiaoAiGlow), r));
                canvas.drawText(mModeLabel, textX, baseline, mPillTextPaint);
                mPillTextPaint.clearShadowLayer();
                mPillTextPaint.setShader(null);
            }

            float cardsStartY = lerp(offStartY, onTop + pillH + pillGap, r);

            // 2. Card 1: VIP breakthrough notification (stays crisp, highlighted & alerts)
            float c1Top = cardsStartY;
            drawBreakthroughCard(canvas, left, c1Top, right, c1Top + cardH, cardRadius, r);

            // 3. Card 2: Ordinary notification (remains in list, softly silenced)
            float c2Top = c1Top + cardH + cardGap;
            drawQuietCard(canvas, left, c2Top, right, c2Top + cardH, cardRadius,
                    0.40f, 0.68f, lerp(1.0f, 0.56f, r), r);

            // 4. Card 3: Ordinary notification (remains in list, softly silenced)
            float c3Top = c2Top + cardH + cardGap;
            drawQuietCard(canvas, left, c3Top, right, c3Top + cardH, cardRadius,
                    0.34f, 0.54f, lerp(1.0f, 0.40f, r), r);
        }

        private void drawBreakthroughCard(
                Canvas canvas,
                float left, float top, float right, float bottom,
                float radius,
                float r) {
            float cardH = bottom - top;
            mRect.set(left, top, right, bottom);
            buildSquirclePath(mRect, radius, mCardPath);
            float cx = mRect.centerX();
            float cy = mRect.centerY();

            // Subtle outward-clipped glow on VIP breakthrough card
            float cardRot = -32f;
            if (r > 0.04f) {
                mStrokePaint.setShader(sweep(aura, cx, cy, cardRot));
                int saved = canvas.save();
                canvas.clipOutPath(mCardPath);
                mStrokePaint.setStrokeWidth(dpF(getContext(), mXiaoAiGlow ? 7.2f : 6.0f));
                mStrokePaint.setAlpha(Math.round((mPalette.dark ? (mXiaoAiGlow ? 0.11f : 0.09f) : 0.07f) * r * 255f));
                canvas.drawPath(mCardPath, mStrokePaint);
                mStrokePaint.setStrokeWidth(dpF(getContext(), mXiaoAiGlow ? 3.4f : 3.0f));
                mStrokePaint.setAlpha(Math.round((mPalette.dark ? (mXiaoAiGlow ? 0.18f : 0.14f) : 0.11f) * r * 255f));
                canvas.drawPath(mCardPath, mStrokePaint);
                canvas.restoreToCount(saved);
                mStrokePaint.setShader(null);
                mStrokePaint.setAlpha(255);
            }

            mFillPaint.setShader(null);
            drawLightCardShadow(canvas, 0x0D000000, 0.9f);

            int activeCardFill = mXiaoAiGlow
                    ? (mPalette.dark ? 0xFF191822 : 0xFFFFFFFF)
                    : mPalette.previewNebulaCard;
            mFillPaint.setColor(blendColor(mPalette.previewNormalCard, activeCardFill, r));
            canvas.drawPath(mCardPath, mFillPaint);

            if (mXiaoAiGlow && mPalette.dark && r > 0.04f) {
                int innerSaved = canvas.save();
                canvas.clipPath(mCardPath);
                mStrokePaint.setShader(sweep(aura, cx, cy, cardRot));
                mStrokePaint.setStrokeWidth(dpF(getContext(), 5.8f));
                mStrokePaint.setAlpha(Math.round(0.11f * r * 255f));
                canvas.drawPath(mCardPath, mStrokePaint);
                mStrokePaint.setShader(null);
                canvas.restoreToCount(innerSaved);
            }

            if (r > 0.04f) {
                mStrokePaint.setAlpha(Math.round(255 * r));
                mStrokePaint.setShader(sweep(cardRim, cx, cy, cardRot));
                mStrokePaint.setStrokeWidth(dpF(getContext(), mXiaoAiGlow ? 1.45f : 1.2f));
                canvas.drawPath(mCardPath, mStrokePaint);
                mStrokePaint.setShader(null);
            }

            float iconSize = dpF(getContext(), 21f);
            float iconLeft = left + dpF(getContext(), 10f);
            float iconTop = top + (cardH - iconSize) * 0.5f;
            mRect.set(iconLeft, iconTop, iconLeft + iconSize, iconTop + iconSize);
            buildSquirclePath(mRect, dpF(getContext(), 6.5f), mIconPath);
            int activeIconBg = mXiaoAiGlow
                    ? (mPalette.dark ? 0x2AB86BFF : 0x1A8C46F2)
                    : mPalette.previewNebulaIconBg;
            mFillPaint.setColor(blendColor(mPalette.previewNormalIcon, activeIconBg, r));
            canvas.drawPath(mIconPath, mFillPaint);

            if (r > 0.05f) {
                drawGradientSparkle(canvas, iconLeft + iconSize * 0.5f, iconTop + iconSize * 0.5f,
                        dpF(getContext(), 4.5f), r, 0f);
            }

            float textLeft = iconLeft + iconSize + dpF(getContext(), 9f);
            float rightEdge = right - dpF(getContext(), 10f);
            float badgeW = mBadgeTextPaint.measureText(mAllowLabel) + dpF(getContext(), 12f);
            float textMaxW = Math.max(0f, rightEdge - textLeft - badgeW * r - dpF(getContext(), 6f));

            float l1H = dpF(getContext(), 5.2f);
            float l2H = dpF(getContext(), 4.3f);
            float gap = dpF(getContext(), 5.2f);
            float linesTop = top + (cardH - (l1H + gap + l2H)) * 0.5f;

            int activeLine1 = mXiaoAiGlow
                    ? (mPalette.dark ? 0xC8F0ECFF : 0xB8282438)
                    : mPalette.previewNebulaLinePrimary;
            int activeLine2 = mXiaoAiGlow
                    ? (mPalette.dark ? 0x68D6CEE8 : 0x5C3A324E)
                    : mPalette.previewNebulaLineSecondary;
            mFillPaint.setShader(null);
            mFillPaint.setColor(blendColor(mPalette.previewSkeletonPrimary, activeLine1, r));
            mRect.set(textLeft, linesTop, textLeft + textMaxW * 0.62f, linesTop + l1H);
            canvas.drawRoundRect(mRect, l1H * 0.5f, l1H * 0.5f, mFillPaint);

            mFillPaint.setColor(blendColor(mPalette.previewSkeletonSecondary, activeLine2, r));
            mRect.set(textLeft, linesTop + l1H + gap, textLeft + textMaxW * 0.92f, linesTop + l1H + gap + l2H);
            canvas.drawRoundRect(mRect, l2H * 0.5f, l2H * 0.5f, mFillPaint);

            if (r > 0.06f) {
                float pillH = dpF(getContext(), 15f);
                float pillLeft = rightEdge - badgeW;
                float pillTop = top + (cardH - pillH) * 0.5f;
                mRect.set(pillLeft, pillTop, rightEdge, pillTop + pillH);
                int badgePillBg = mXiaoAiGlow
                        ? (mPalette.dark ? 0x2BFF6EA8 : 0x1AE52B7A)
                        : mPalette.previewNebulaPillBg;
                int badgeTextCol = mXiaoAiGlow
                        ? (mPalette.dark ? 0xFFFFD8EC : 0xFFC42068)
                        : mPalette.previewNebulaBadgeText;
                mFillPaint.setColor(withAlpha(badgePillBg, r));
                canvas.drawRoundRect(mRect, pillH * 0.5f, pillH * 0.5f, mFillPaint);

                mBadgeTextPaint.setColor(withAlpha(badgeTextCol, r));
                float base = (pillTop + pillH * 0.5f) - (mBadgeTextPaint.ascent() + mBadgeTextPaint.descent()) * 0.5f;
                float tw = mBadgeTextPaint.measureText(mAllowLabel);
                canvas.drawText(mAllowLabel, pillLeft + (badgeW - tw) * 0.5f, base, mBadgeTextPaint);
            } else {
                float dotR = dpF(getContext(), 3f);
                mFillPaint.setColor(withAlpha(mPalette.accent, 1f - r));
                canvas.drawCircle(rightEdge - dotR, top + cardH * 0.5f, dotR, mFillPaint);
            }
        }

        private void drawQuietCard(
                Canvas canvas,
                float left, float top, float right, float bottom,
                float radius,
                float line1Ratio,
                float line2Ratio,
                float alphaScale,
                float r) {
            float cardH = bottom - top;
            mRect.set(left, top, right, bottom);
            buildSquirclePath(mRect, radius, mCardPath);

            drawLightCardShadow(canvas, withAlpha(0x09000000, alphaScale), 0.7f);
            mFillPaint.setColor(withAlpha(mPalette.previewNormalCard, alphaScale));
            canvas.drawPath(mCardPath, mFillPaint);

            float iconSize = dpF(getContext(), 20f);
            float iconLeft = left + dpF(getContext(), 10f);
            float iconTop = top + (cardH - iconSize) * 0.5f;
            mRect.set(iconLeft, iconTop, iconLeft + iconSize, iconTop + iconSize);
            buildSquirclePath(mRect, dpF(getContext(), 6f), mIconPath);
            mFillPaint.setColor(withAlpha(mPalette.previewNormalIcon, alphaScale));
            canvas.drawPath(mIconPath, mFillPaint);

            float textLeft = iconLeft + iconSize + dpF(getContext(), 9f);
            float rightEdge = right - dpF(getContext(), 12f);
            float textMaxW = Math.max(0f, rightEdge - textLeft - dpF(getContext(), 20f));
            float l1H = dpF(getContext(), 5f);
            float l2H = dpF(getContext(), 4.2f);
            float gap = dpF(getContext(), 5f);
            float linesTop = top + (cardH - (l1H + gap + l2H)) * 0.5f;

            mFillPaint.setColor(withAlpha(mPalette.previewSkeletonPrimary, alphaScale));
            mRect.set(textLeft, linesTop, textLeft + textMaxW * line1Ratio, linesTop + l1H);
            canvas.drawRoundRect(mRect, l1H * 0.5f, l1H * 0.5f, mFillPaint);

            mFillPaint.setColor(withAlpha(mPalette.previewSkeletonSecondary, alphaScale));
            mRect.set(textLeft, linesTop + l1H + gap, textLeft + textMaxW * line2Ratio, linesTop + l1H + gap + l2H);
            canvas.drawRoundRect(mRect, l2H * 0.5f, l2H * 0.5f, mFillPaint);

            float cy = top + cardH * 0.5f;
            if (r < 0.95f) {
                float dotR = dpF(getContext(), 3f);
                mFillPaint.setColor(withAlpha(mPalette.accent, (1f - r) * 0.85f));
                canvas.drawCircle(rightEdge - dotR, cy, dotR, mFillPaint);
            }
            if (r > 0.05f) {
                float cx = rightEdge - dpF(getContext(), 4.5f);
                float sr = dpF(getContext(), 4.2f);
                mStrokePaint.setColor(withAlpha(mPalette.textTertiary, r * alphaScale));
                mStrokePaint.setStrokeWidth(dpF(getContext(), 1.3f));
                mStrokePaint.setStrokeCap(Paint.Cap.ROUND);
                canvas.drawCircle(cx, cy, sr, mStrokePaint);
                canvas.drawLine(cx - sr * 0.65f, cy - sr * 0.65f, cx + sr * 0.65f, cy + sr * 0.65f, mStrokePaint);
            }
        }
    }

    /**
     * Dedicated HyperOS settings illustration for "噪音过滤" (Promotion / Noise Filtering):
     * 1 ordinary notification stays crisp at the top while 2 promotional notifications smoothly
     * fold and tuck into the native-style "推广通知" entrance bar with a mini app icon strip,
     * Nebula sparkle badge, rounded chevron, and a one-shot Nebula sheen sweep when toggled ON.
     */
    static final class PromotionPreviewView extends OneShotPreviewView {
        private final String mPromotionTitle = Messages.PROMOTIONS.get();
        private final String mAdTagLabel = Messages.PREVIEW_AD.get();

        private final Paint mTagPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint mTitlePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint mWavePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path mChevronPath = new Path();
        private final Matrix mShaderMatrix = new Matrix();

        private final LinearGradient divider;
        private LinearGradient dividerGlow, rim;
        private Shader wave;

        PromotionPreviewView(Context context, Palette palette) {
            super(context, palette, 172f, 760L);
            divider = linear(null, 0, palette.dark ? 0x33FFFFFF : 0x1F000000, 0);
            rebuildShaders();
            mWavePaint.setStyle(Paint.Style.FILL);
            mTagPaint.setTypeface(typeface(500));
            mTagPaint.setTextSize(dpF(context, 8.2f));
            mTitlePaint.setTypeface(typeface(500));
            mTitlePaint.setTextSize(dpF(context, 10.0f));
        }

        @Override
        void rebuildShaders() {
            boolean dark = mPalette.dark;
            if (mXiaoAiGlow) {
                dividerGlow = linear(null, 0,
                        withAlpha(dark ? 0xFFFF689A : 0xFFE52B7A, dark ? .52f : .38f), 0);
                rim = linear(new float[]{0f, 0.34f, 0.68f, 1f},
                        withAlpha(dark ? GlowStyle.XIAOAI_DARK_ORANGE : GlowStyle.XIAOAI_LIGHT_ORANGE, .68f),
                        withAlpha(dark ? GlowStyle.XIAOAI_DARK_ROSE : GlowStyle.XIAOAI_LIGHT_ROSE, .64f),
                        withAlpha(dark ? GlowStyle.XIAOAI_DARK_VIOLET : GlowStyle.XIAOAI_LIGHT_VIOLET, .64f),
                        withAlpha(dark ? GlowStyle.XIAOAI_DARK_BLUE : GlowStyle.XIAOAI_LIGHT_BLUE, .66f));
            } else {
                dividerGlow = linear(null, 0, withAlpha(mPalette.previewNebulaCyan, dark ? .52f : .40f), 0);
                rim = linear(null, withAlpha(mPalette.previewNebulaCyan, .64f),
                        withAlpha(mPalette.previewNebulaAzure, .56f), withAlpha(mPalette.previewNebulaViolet, .64f));
            }
            wave = NebulaSummaryVisuals.createFeatheredWaveShader(1, 0, 1, dark, mXiaoAiGlow);
        }

        @Override
        protected void onDraw(Canvas canvas) {
            float totalW = getWidth();
            float totalH = getHeight();
            if (totalW <= 0f || totalH <= 0f) return;

            float p = mProgress;
            float stageLeft = drawStage(canvas, totalW, totalH);
            float stageRight = totalW - stageLeft;

            float padH = dpF(getContext(), 14f);
            float left = stageLeft + padH;
            float right = stageRight - padH;
            float cardRadius = dpF(getContext(), 11f);
            float cardH = dpF(getContext(), 38f);
            float cardGap = dpF(getContext(), 8f);

            // OFF vertical layout: 3 notification cards (1 normal + 2 ad cards) centered
            float offTotalH = cardH * 3f + cardGap * 2f;
            float offStartY = (totalH - offTotalH) * 0.5f;

            // ON vertical layout: 1 normal card + subtle divider + folded "推广通知" entrance bar + 2 tucked peeks
            float dividerGap = dpF(getContext(), 16f);
            float entranceH = dpF(getContext(), 42f);
            float stackPeek1 = dpF(getContext(), 5.5f);
            float stackPeek2 = dpF(getContext(), 10.5f);
            float onTotalH = cardH + dividerGap + entranceH + stackPeek2;
            float onStartY = (totalH - onTotalH) * 0.5f;
            float entranceTop = onStartY + cardH + dividerGap;

            float c3Inset = dpF(getContext(), 14.5f) * p;
            float c3Top = lerp(offStartY + (cardH + cardGap) * 2f, entranceTop + entranceH - cardH + stackPeek2, p);
            drawAdCard(canvas, left + c3Inset, c3Top, right - c3Inset, c3Top + cardH,
                    cardRadius - dpF(getContext(), 1.8f) * p,
                    lerp(1f, mPalette.dark ? 0.38f : 0.58f, p),
                    Math.max(0f, 1f - p * 1.35f), 0.36f, 0.58f);

            float c2Inset = dpF(getContext(), 7.5f) * p;
            float c2Top = lerp(offStartY + cardH + cardGap, entranceTop + entranceH - cardH + stackPeek1, p);
            drawAdCard(canvas, left + c2Inset, c2Top, right - c2Inset, c2Top + cardH,
                    cardRadius - dpF(getContext(), 0.9f) * p,
                    lerp(1f, mPalette.dark ? 0.64f : 0.82f, p),
                    Math.max(0f, 1f - p * 1.35f), 0.44f, 0.68f);

            float c1Top = lerp(offStartY, onStartY, p);
            drawNormalCard(canvas, left, c1Top, right, c1Top + cardH, cardRadius, 0.46f, 0.76f);

            if (p > 0.04f) {
                float divY = c1Top + cardH + dividerGap * 0.5f;
                float divInset = dpF(getContext(), 16f);
                float dl = left + divInset;
                float dr = right - divInset;
                mStrokePaint.setAlpha(Math.round(255 * p * (1 - mEffectBoost)));
                mStrokePaint.setStrokeCap(Paint.Cap.ROUND);
                mStrokePaint.setStrokeWidth(dpF(getContext(), 0.75f));
                mStrokePaint.setShader(line(divider, dl, divY, dr, divY));
                canvas.drawLine(dl, divY, dr, divY, mStrokePaint);
                if (mEffectBoost > 0) {
                    mStrokePaint.setShader(line(dividerGlow, dl, divY, dr, divY));
                    mStrokePaint.setAlpha(Math.round(255 * p * mEffectBoost));
                    canvas.drawLine(dl, divY, dr, divY, mStrokePaint);
                }
                mStrokePaint.setShader(null);
            }

            if (p > 0.08f) {
                float entAlpha = Math.max(0f, Math.min(1f, (p - 0.08f) / 0.92f));
                float entTop = lerp(offStartY + cardH + cardGap, entranceTop, p);
                drawPromotionEntranceBar(canvas, left, entTop, right, entTop + entranceH, cardRadius, entAlpha);
            }
        }

        private void drawNormalCard(
                Canvas canvas,
                float left, float top, float right, float bottom,
                float radius,
                float line1Ratio,
                float line2Ratio) {
            float cardH = bottom - top;
            mRect.set(left, top, right, bottom);
            buildSquirclePath(mRect, radius, mCardPath);

            mFillPaint.setShader(null);
            drawLightCardShadow(canvas, 0x0B000000, 0.75f);
            mFillPaint.setColor(mPalette.previewNormalCard);
            canvas.drawPath(mCardPath, mFillPaint);

            float iconSize = dpF(getContext(), 20f);
            float iconLeft = left + dpF(getContext(), 10f);
            float iconTop = top + (cardH - iconSize) * 0.5f;
            mRect.set(iconLeft, iconTop, iconLeft + iconSize, iconTop + iconSize);
            buildSquirclePath(mRect, dpF(getContext(), 6f), mIconPath);
            mFillPaint.setColor(mPalette.previewNormalIcon);
            canvas.drawPath(mIconPath, mFillPaint);

            float textLeft = iconLeft + iconSize + dpF(getContext(), 9f);
            float rightEdge = right - dpF(getContext(), 12f);
            float textMaxW = Math.max(0f, rightEdge - textLeft);
            float l1H = dpF(getContext(), 5.1f);
            float l2H = dpF(getContext(), 4.2f);
            float gap = dpF(getContext(), 5.1f);
            float linesTop = top + (cardH - (l1H + gap + l2H)) * 0.5f;

            mFillPaint.setColor(mPalette.previewSkeletonPrimary);
            mRect.set(textLeft, linesTop, textLeft + textMaxW * line1Ratio, linesTop + l1H);
            canvas.drawRoundRect(mRect, l1H * 0.5f, l1H * 0.5f, mFillPaint);

            float timeW = dpF(getContext(), 15f);
            float timeH = dpF(getContext(), 3.8f);
            float timeTop = linesTop + (l1H - timeH) * 0.5f;
            mFillPaint.setColor(withAlpha(mPalette.previewSkeletonSecondary, 0.9f));
            mRect.set(rightEdge - timeW, timeTop, rightEdge, timeTop + timeH);
            canvas.drawRoundRect(mRect, timeH * 0.5f, timeH * 0.5f, mFillPaint);

            mFillPaint.setColor(mPalette.previewSkeletonSecondary);
            float line2Top = linesTop + l1H + gap;
            mRect.set(textLeft, line2Top, textLeft + textMaxW * line2Ratio, line2Top + l2H);
            canvas.drawRoundRect(mRect, l2H * 0.5f, l2H * 0.5f, mFillPaint);
        }

        private void drawAdCard(
                Canvas canvas,
                float left, float top, float right, float bottom,
                float radius,
                float cardAlpha,
                float contentAlpha,
                float line1Ratio,
                float line2Ratio) {
            float cardH = bottom - top;
            mRect.set(left, top, right, bottom);
            buildSquirclePath(mRect, radius, mCardPath);

            mFillPaint.setShader(null);
            drawLightCardShadow(canvas, withAlpha(0x0A000000, cardAlpha), 0.7f);
            mFillPaint.setColor(withAlpha(mPalette.previewNormalCard, cardAlpha));
            canvas.drawPath(mCardPath, mFillPaint);

            if (contentAlpha <= 0.03f) return;

            float iconSize = dpF(getContext(), 20f);
            float iconLeft = left + dpF(getContext(), 10f);
            float iconTop = top + (cardH - iconSize) * 0.5f;
            mRect.set(iconLeft, iconTop, iconLeft + iconSize, iconTop + iconSize);
            buildSquirclePath(mRect, dpF(getContext(), 6f), mIconPath);
            mFillPaint.setColor(withAlpha(mPalette.previewNormalIcon, contentAlpha));
            canvas.drawPath(mIconPath, mFillPaint);

            float textLeft = iconLeft + iconSize + dpF(getContext(), 9f);
            float rightEdge = right - dpF(getContext(), 10f);
            float tagTextW = mTagPaint.measureText(mAdTagLabel);
            float tagW = tagTextW + dpF(getContext(), 10f);
            float tagH = dpF(getContext(), 14.5f);
            float textMaxW = Math.max(0f, rightEdge - tagW - dpF(getContext(), 8f) - textLeft);

            float l1H = dpF(getContext(), 5.0f);
            float l2H = dpF(getContext(), 4.2f);
            float gap = dpF(getContext(), 5.0f);
            float linesTop = top + (cardH - (l1H + gap + l2H)) * 0.5f;

            mFillPaint.setColor(withAlpha(mPalette.previewSkeletonPrimary, contentAlpha * 0.92f));
            mRect.set(textLeft, linesTop, textLeft + textMaxW * line1Ratio, linesTop + l1H);
            canvas.drawRoundRect(mRect, l1H * 0.5f, l1H * 0.5f, mFillPaint);

            mFillPaint.setColor(withAlpha(mPalette.previewSkeletonSecondary, contentAlpha * 0.92f));
            float line2Top = linesTop + l1H + gap;
            mRect.set(textLeft, line2Top, textLeft + textMaxW * line2Ratio, line2Top + l2H);
            canvas.drawRoundRect(mRect, l2H * 0.5f, l2H * 0.5f, mFillPaint);

            float tagLeft = rightEdge - tagW;
            float tagTop = top + (cardH - tagH) * 0.5f;
            int tagBg = mPalette.dark ? 0x16FFFFFF : 0x0E000000;
            mFillPaint.setColor(withAlpha(tagBg, contentAlpha));
            mRect.set(tagLeft, tagTop, rightEdge, tagTop + tagH);
            canvas.drawRoundRect(mRect, tagH * 0.5f, tagH * 0.5f, mFillPaint);

            mTagPaint.setColor(withAlpha(mPalette.textTertiary, contentAlpha));
            float base = (tagTop + tagH * 0.5f) - (mTagPaint.ascent() + mTagPaint.descent()) * 0.5f;
            canvas.drawText(mAdTagLabel, tagLeft + (tagW - tagTextW) * 0.5f, base, mTagPaint);
        }

        private void drawPromotionEntranceBar(
                Canvas canvas,
                float left, float top, float right, float bottom,
                float radius,
                float alpha) {
            float barH = bottom - top;
            float cy = top + barH * 0.5f;
            mRect.set(left, top, right, bottom);
            buildSquirclePath(mRect, radius, mCardPath);

            mFillPaint.setShader(null);
            drawLightCardShadow(canvas, withAlpha(0x0C000000, alpha), 0.85f);
            mFillPaint.setColor(withAlpha(mPalette.previewNormalCard, alpha));
            canvas.drawPath(mCardPath, mFillPaint);

            mStrokePaint.setAlpha(255);
            mStrokePaint.setStrokeWidth(dpF(getContext(), 0.85f));
            if (mEffectBoost > 0.02f) {
                mStrokePaint.setShader(line(rim, left, top, right, bottom));
                mStrokePaint.setAlpha(Math.round(255 * (.21875f + .78125f * mEffectBoost) * alpha));
            } else {
                mStrokePaint.setShader(null);
                mStrokePaint.setColor(withAlpha(mPalette.previewStageBorder, alpha * 1.25f));
            }
            canvas.drawPath(mCardPath, mStrokePaint);
            mStrokePaint.setShader(null);

            float iconSize = dpF(getContext(), 20f);
            float iconLeft = left + dpF(getContext(), 10f);
            float iconTop = cy - iconSize * 0.5f;
            mRect.set(iconLeft, iconTop, iconLeft + iconSize, iconTop + iconSize);
            buildSquirclePath(mRect, dpF(getContext(), 6.2f), mIconPath);
            int promoIconBg = mXiaoAiGlow
                    ? (mPalette.dark ? 0x2AB86BFF : 0x1A8C46F2)
                    : mPalette.previewNebulaIconBg;
            mFillPaint.setColor(withAlpha(promoIconBg, alpha));
            canvas.drawPath(mIconPath, mFillPaint);

            drawGradientSparkle(canvas, iconLeft + iconSize * 0.5f, cy,
                    dpF(getContext(), 4.3f), alpha, mEffectBoost * 0.7f);

            float labelX = iconLeft + iconSize + dpF(getContext(), 8.5f);
            mTitlePaint.setColor(withAlpha(mPalette.textPrimary, alpha * 0.92f));
            float baseline = cy - (mTitlePaint.ascent() + mTitlePaint.descent()) * 0.5f;
            canvas.drawText(mPromotionTitle, labelX, baseline, mTitlePaint);

            float chevronRight = right - dpF(getContext(), 11f);
            float chevDx = dpF(getContext(), 2.5f);
            float chevDy = dpF(getContext(), 4.2f);
            float chevCx = chevronRight - chevDx;
            mChevronPath.reset();
            mChevronPath.moveTo(chevCx - chevDx, cy - chevDy);
            mChevronPath.lineTo(chevCx + chevDx, cy);
            mChevronPath.lineTo(chevCx - chevDx, cy + chevDy);
            mStrokePaint.setShader(null);
            mStrokePaint.setStrokeWidth(dpF(getContext(), 1.45f));
            mStrokePaint.setStrokeCap(Paint.Cap.ROUND);
            mStrokePaint.setStrokeJoin(Paint.Join.ROUND);
            mStrokePaint.setColor(withAlpha(mPalette.textTertiary, alpha));
            canvas.drawPath(mChevronPath, mStrokePaint);

            float miniSize = dpF(getContext(), 14f);
            float miniGap = dpF(getContext(), 4f);
            float miniRadius = dpF(getContext(), 4.2f);
            float mini2Right = chevCx - chevDx - dpF(getContext(), 7f);
            float mini2Left = mini2Right - miniSize;
            float mini1Left = mini2Left - miniGap - miniSize;
            float miniTop = cy - miniSize * 0.5f;

            drawMiniAppIcon(canvas, mini1Left, miniTop, miniSize, miniRadius, alpha, true);
            drawMiniAppIcon(canvas, mini2Left, miniTop, miniSize, miniRadius, alpha, false);

            if (mEffectBoost > 0.01f) {
                float barW = right - left;
                float bandW = Math.max(dpF(getContext(), 48f), barW * 0.36f);
                float waveX = (left - bandW * 0.35f) + (barW + bandW * 0.7f) * mEffectProgress;
                int saved = canvas.save();
                canvas.clipPath(mCardPath);
                NebulaSummaryVisuals.drawTiltedNebulaWave(
                        canvas, left, top, right, bottom,
                        waveX, bandW, mEffectBoost * alpha * 0.78f,
                        mPalette.dark, wave, mShaderMatrix, mWavePaint);
                canvas.restoreToCount(saved);
            }
        }

        private void drawMiniAppIcon(
                Canvas canvas,
                float left, float top, float size, float radius,
                float alpha,
                boolean primary) {
            mRect.set(left, top, left + size, top + size);
            buildSquirclePath(mRect, radius, mIconPath);
            mFillPaint.setShader(null);
            mFillPaint.setColor(withAlpha(mPalette.previewNormalIcon, alpha));
            canvas.drawPath(mIconPath, mFillPaint);

            float inset = size * 0.30f;
            mFillPaint.setColor(withAlpha(
                    mPalette.previewSkeletonPrimary,
                    alpha * (primary ? 0.88f : 0.66f)));
            if (primary) {
                float innerR = (size - inset * 2f) * 0.5f;
                canvas.drawCircle(left + size * 0.5f, top + size * 0.5f, innerR, mFillPaint);
            } else {
                mRect.set(left + inset, top + inset, left + size - inset, top + size - inset);
                float r = dpF(getContext(), 1.6f);
                canvas.drawRoundRect(mRect, r, r, mFillPaint);
            }
        }
    }
}
