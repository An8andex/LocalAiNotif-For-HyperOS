package io.github.internetbugs.localainotif;

import static io.github.internetbugs.localainotif.UiText.tr;

import android.app.Activity;
import android.app.BroadcastOptions;
import android.app.StatusBarManager;
import android.content.BroadcastReceiver;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.HapticFeedbackConstants;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.Toast;

import java.io.File;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.Executor;
import java.util.concurrent.Executors;

public final class MainActivity extends Activity implements ModelDownloadManager.Listener {
    private static final UiText FILTER_PROMOTIONS = new UiText(
            "噪音过滤",
            "Filter promotions");
    private static final UiText REDUCE_SUMMARY = new UiText(
            "开启系统勿扰，由 AI 放行重要通知。",
            "Turn on Do Not Disturb and let AI allow priority notifications through.");
    private static final UiText ADD_TILE_MANUALLY = new UiText(
            "请在控制中心编辑页面手动添加「减少干扰」",
            "Edit Control center to add Reduce interruptions manually");
    private static final UiText AUTO_HARDWARE_SUMMARY = new UiText(
            "优先使用已验证的 NPU，异常时回退 CPU。",
            "Use a verified NPU when available. Switch to the CPU if it fails.");
    private static final UiText KEEP_LOADED_SUMMARY = new UiText(
            "保持模型常驻内存，通知到达时免冷启动。",
            "Keep the model in memory so it’s ready when notifications arrive.");
    private static final UiText LOAD_ON_DEMAND_SUMMARY = new UiText(
            "关闭时按需加载，空闲 3 分钟无推理后自动释放内存。",
            "When off, load the model as needed and free memory after 3 minutes of inactivity.");
    private static final UiText SAVE_BACKEND_ERROR = new UiText(
            "无法保存推理后端设置",
            "Couldn’t save backend settings");

    private static final Executor OPTION_IO = Executors.newSingleThreadExecutor();
    private static final String STATE_PRIORITY_ENABLED = "state_priority_enabled";
    private static final String STATE_GROUP_SUMMARY = "state_group_summary";
    private static final String STATE_RECAP_SCREEN_ON = "state_recap_screen_on";
    private static final String STATE_RECAP_MIN_LENGTH = "state_recap_min_length";
    private static final String STATE_REDUCE_ENABLED = "state_reduce_enabled";
    private static final String STATE_REDUCE_LOCK_ONLY = "state_reduce_lock_only";
    private static final String STATE_ALWAYS_LOAD_MODEL = "state_always_load_model";
    private static final String STATE_GLOW_STYLE = "state_glow_style";

    private HyperSettingsUi.Palette mPalette;
    private HyperSettingsUi.SummaryPreviewView mSummaryPreview;
    private HyperSettingsUi.RecapPreviewView mRecapPreview;
    private HyperSettingsUi.PriorityPreviewView mPriorityPreview;
    private HyperSettingsUi.ReducePreviewView mReducePreview;
    private HyperSettingsUi.SwitchRowParts mSummaryRow;
    private HyperSettingsUi.NavRowParts mSummaryAdvancedRow;
    private HyperSettingsUi.SwitchRowParts mRecapRow;
    private HyperSettingsUi.SwitchRowParts mRecapScreenOnRow;
    private HyperSettingsUi.NavRowParts mRecapMinLengthRow;
    private HyperSettingsUi.SwitchRowParts mPriorityRow;
    private HyperSettingsUi.SwitchRowParts mPromotionRow;
    private HyperSettingsUi.PromotionPreviewView mPromotionPreview;
    private HyperSettingsUi.PageShell mPage;
    private View mPromotionHeading;
    private HyperSettingsUi.SwitchRowParts mReduceRow;
    private HyperSettingsUi.SwitchRowParts mReduceLockOnlyRow;
    private HyperSettingsUi.SwitchRowParts mReduceIconsRow;
    private HyperSettingsUi.SwitchRowParts mReduceSoundsRow;
    private HyperSettingsUi.SwitchRowParts mReduceVolumeRow;
    private HyperSettingsUi.NavRowParts mReduceTileRow;
    private HyperSettingsUi.SwitchRowParts mDisableReduceLockscreenRow;
    private HyperSettingsUi.NavRowParts mMnnBackendRow;
    private View mMnnBackendDivider;
    private HyperSettingsUi.NavRowParts mModelRow;
    private HyperSettingsUi.NavRowParts mBackendRow;
    private HyperSettingsUi.SwitchRowParts mAlwaysLoadRow;
    private HyperSettingsUi.NavRowParts mGlowStyleRow;
    private ModelDownloadManager mDownloadManager;

    private boolean mRecapMinLengthBusy;
    private boolean mReduceVolumeBusy;
    private int mVolumeRequestSequence;
    private final Handler mMainHandler = new Handler(Looper.getMainLooper());
    private Runnable mVolumeRequestTimeout;
    private boolean mMnnBackendBusy;
    private String mMnnBackend = Config.DEFAULT_INFERENCE_BACKEND;
    private boolean mBackendBusy;
    private boolean mGlowStyleBusy;
    private int mRecapMinLength = Config.DEFAULT_RECAP_MIN_LENGTH;
    private String mInferenceEngine = Config.DEFAULT_INFERENCE_ENGINE;
    private String mGlowStyle = Config.DEFAULT_GLOW_STYLE;
    private boolean mEngineReceiverRegistered;
    private boolean mReduceReceiverRegistered;
    private Bundle mLastConfig;
    private ModelCatalog.ActiveSize mActiveSize;

    private final BroadcastReceiver mEngineStateReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            if (!isFinishing() && !isDestroyed()) {
                refreshConfigFromProvider();
            }
        }
    };

    private final BroadcastReceiver mReduceStateReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            if (isFinishing() || isDestroyed()) return;
            boolean active = intent.getBooleanExtra(ReduceInterruptions.EXTRA_ACTIVE, false);
            boolean lockOnly = intent.getBooleanExtra(
                    ReduceInterruptions.EXTRA_LOCK_SCREEN_ONLY, Config.DEFAULT_REDUCE_LOCK_SCREEN_ONLY);
            if (!mReduceRow.isBusy()) {
                setReduceVisual(active, true);
            }
            if (mReduceLockOnlyRow != null && mReduceLockOnlyRow.row.isClickable()) {
                mReduceLockOnlyRow.toggle.setChecked(lockOnly, true);
            }
            if (mReduceVolumeRow != null && !mReduceVolumeBusy
                    && intent.hasExtra(Config.KEY_REDUCE_VOLUME_SHORTCUT)) {
                mReduceVolumeRow.toggle.setChecked(intent.getBooleanExtra(
                        Config.KEY_REDUCE_VOLUME_SHORTCUT, Config.DEFAULT_REDUCE_VOLUME_SHORTCUT), true);
            }
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        boolean isDark = HyperSettingsUi.applyTheme(this);
        super.onCreate(savedInstanceState);
        DiagnosticLog.initProcess("app");
        DiagnosticLog.enableFileSink(this, "app.log");

        mPalette = HyperSettingsUi.Palette.of(isDark);
        HyperSettingsUi.configureEdgeToEdge(this, mPalette);
        mDownloadManager = ModelDownloadManager.getInstance(this);

        Bundle state = savedInstanceState != null ? savedInstanceState : Bundle.EMPTY;
        mRecapMinLength = Config.sanitizeRecapMinLength(
                state.getInt(STATE_RECAP_MIN_LENGTH, Config.DEFAULT_RECAP_MIN_LENGTH));
        mInferenceEngine = Config.sanitizeInferenceEngine(
                state.getString(Config.KEY_INFERENCE_ENGINE, Config.DEFAULT_INFERENCE_ENGINE));
        mGlowStyle = Config.sanitizeGlowStyle(state.getString(STATE_GLOW_STYLE, Config.DEFAULT_GLOW_STYLE));
        GlowStyle.setCurrent(mGlowStyle);

        setContentView(buildContentView(state));
        showRequestedSection(getIntent());
        refreshConfigFromProvider();
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        String pageTitle = resolvePageTitle(intent);
        setTitle(pageTitle);
        if (mPage != null) {
            mPage.largeTitle.setText(pageTitle);
            mPage.collapsedTitle.setText(pageTitle);
        }
        showRequestedSection(intent);
    }

    private void showRequestedSection(Intent intent) {
        if (intent == null || !Config.ACTION_PROMOTION_SETTINGS.equals(intent.getAction())) {
            return;
        }
        if (mPromotionHeading.getTop() > 0) {
            mPage.scrollView.post(() -> mPage.scrollView.scrollTo(
                    0, Math.max(0, mPromotionHeading.getTop() - dp(72))));
            return;
        }
        mPromotionHeading.addOnLayoutChangeListener(new View.OnLayoutChangeListener() {
            @Override
            public void onLayoutChange(
                    View v, int left, int top, int right, int bottom,
                    int oldLeft, int oldTop, int oldRight, int oldBottom) {
                if (top <= 0) return;
                v.removeOnLayoutChangeListener(this);
                mPage.scrollView.post(() -> mPage.scrollView.scrollTo(
                        0, Math.max(0, top - dp(72))));
            }
        });
    }

    @Override
    protected void onStart() {
        super.onStart();
        if (mDownloadManager != null) {
            mDownloadManager.addListener(this);
        }
        if (!mEngineReceiverRegistered) {
            registerReceiver(
                    mEngineStateReceiver,
                    new IntentFilter(Config.ACTION_ENGINE_STATE_CHANGED),
                    Context.RECEIVER_NOT_EXPORTED);
            mEngineReceiverRegistered = true;
        }
        if (!mReduceReceiverRegistered) {
            // Only system_server (which holds STATUS_BAR_SERVICE) may publish Reduce state.
            registerReceiver(
                    mReduceStateReceiver,
                    new IntentFilter(ReduceInterruptions.ACTION_STATE_CHANGED),
                    ReduceInterruptions.STATE_SENDER_PERMISSION,
                    null,
                    Context.RECEIVER_EXPORTED);
            mReduceReceiverRegistered = true;
        }
        renderModelEntry();
    }

    @Override
    protected void onResume() {
        super.onResume();
        refreshConfigFromProvider();
    }

    @Override
    protected void onStop() {
        if (mEngineReceiverRegistered) {
            unregisterReceiver(mEngineStateReceiver);
            mEngineReceiverRegistered = false;
        }
        if (mReduceReceiverRegistered) {
            unregisterReceiver(mReduceStateReceiver);
            mReduceReceiverRegistered = false;
        }
        if (mDownloadManager != null) {
            mDownloadManager.removeListener(this);
        }
        super.onStop();
    }

    @Override
    protected void onDestroy() {
        ++mVolumeRequestSequence;
        if (mVolumeRequestTimeout != null) {
            mMainHandler.removeCallbacks(mVolumeRequestTimeout);
            mVolumeRequestTimeout = null;
        }
        super.onDestroy();
    }

    @Override
    protected void onSaveInstanceState(Bundle outState) {
        super.onSaveInstanceState(outState);
        saveSwitchState(outState, Config.KEY_PROMOTION_FILTER, mPromotionRow);
        saveSwitchState(outState, STATE_PRIORITY_ENABLED, mPriorityRow);
        saveSwitchState(outState, STATE_GROUP_SUMMARY, mSummaryRow);
        saveSwitchState(outState, Config.KEY_NOTIFICATION_RECAP, mRecapRow);
        saveSwitchState(outState, STATE_RECAP_SCREEN_ON, mRecapScreenOnRow);
        outState.putInt(STATE_RECAP_MIN_LENGTH, mRecapMinLength);
        saveSwitchState(outState, STATE_REDUCE_ENABLED, mReduceRow);
        saveSwitchState(outState, STATE_REDUCE_LOCK_ONLY, mReduceLockOnlyRow);
        saveSwitchState(outState, STATE_ALWAYS_LOAD_MODEL, mAlwaysLoadRow);
        outState.putString(Config.KEY_INFERENCE_ENGINE, mInferenceEngine);
        saveSwitchState(outState, Config.KEY_REDUCE_FILTER_ICONS, mReduceIconsRow);
        saveSwitchState(outState, Config.KEY_REDUCE_NORMAL_SOUNDS, mReduceSoundsRow);
        saveSwitchState(outState, Config.KEY_REDUCE_VOLUME_SHORTCUT, mReduceVolumeRow);
        saveSwitchState(outState, Config.KEY_DISABLE_REDUCE_LOCKSCREEN, mDisableReduceLockscreenRow);
        outState.putString(STATE_GLOW_STYLE, mGlowStyle);
    }

    private static void saveSwitchState(Bundle state, String key, HyperSettingsUi.SwitchRowParts row) {
        if (row != null) state.putBoolean(key, row.toggle.isChecked());
    }

    @Override
    public void onDownloadStateChanged() {
        if (mDownloadManager == null || isFinishing() || isDestroyed()) return;
        renderModelEntry();
        if (mDownloadManager.getActiveSnapshot() == null) {
            refreshConfigFromProvider();
        }
    }

    private View buildContentView(Bundle state) {
        Intent launchIntent = getIntent();
        boolean showBackButton = isFromSystemSettings(launchIntent)
                || (launchIntent != null && Config.ACTION_PROMOTION_SETTINGS.equals(launchIntent.getAction()));
        String pageTitle = resolvePageTitle(launchIntent);
        setTitle(pageTitle);
        HyperSettingsUi.PageShell shell = HyperSettingsUi.buildPageShell(
                this, mPalette, pageTitle, showBackButton);
        mPage = shell;
        LinearLayout content = shell.content;

        // 1. Section: AI 摘要 (preview + toggle + subpage unified inside one 18dp squircle card)
        content.addView(HyperSettingsUi.createSmallTitle(this, mPalette, UiText.SUMMARY.get(), 2));

        LinearLayout summaryCard = HyperSettingsUi.createGroupCard(this, mPalette, 0);

        boolean initialSummary = state.getBoolean(STATE_GROUP_SUMMARY, Config.DEFAULT_GROUP_SUMMARY);
        mSummaryPreview = new HyperSettingsUi.SummaryPreviewView(this, mPalette);
        mSummaryPreview.setPreviewEnabled(initialSummary, false);
        summaryCard.addView(HyperSettingsUi.createPreviewWrapper(this, mSummaryPreview));

        mSummaryRow = HyperSettingsUi.createSwitchRow(
                this,
                mPalette,
                UiText.SUMMARY.get(),
                tr("将同一应用的多条折叠通知汇总为简明摘要。",
                        "Combine grouped notifications from the same app into a short summary."),
                initialSummary,
                false,
                false);
        bindSwitch(mSummaryRow, Config.KEY_GROUP_SUMMARY, this::setSummaryVisual,
                true, tr("无法保存 AI 摘要设置", "Couldn’t save AI summary settings"));
        summaryCard.addView(mSummaryRow.row);
        summaryCard.addView(HyperSettingsUi.createInsetDivider(this, mPalette));

        mSummaryAdvancedRow = HyperSettingsUi.createNavRow(
                this,
                mPalette,
                tr("摘要触发设置", "Summary settings"),
                summarySubtitle(Config.DEFAULT_SUMMARIZE_SCREEN_ON,
                        Config.DEFAULT_MIN_LENGTH, Config.DEFAULT_WAIT_SECONDS),
                null,
                false,
                false,
                true);
        mSummaryAdvancedRow.row.setOnClickListener(v ->
                startActivity(new Intent(this, SummarySettingsActivity.class)));
        summaryCard.addView(mSummaryAdvancedRow.row);
        content.addView(summaryCard);

        // 2. Section: AI 概括 (dedicated preview + toggle + screen-on + min-length threshold)
        content.addView(HyperSettingsUi.createSmallTitle(this, mPalette, UiText.RECAP.get(), 20));
        content.addView(buildRecapCard(
                state.getBoolean(Config.KEY_NOTIFICATION_RECAP, Config.DEFAULT_NOTIFICATION_RECAP),
                state.getBoolean(STATE_RECAP_SCREEN_ON, Config.DEFAULT_RECAP_SCREEN_ON)));

        // 2. Section: 重要通知 (preview + toggle unified inside one 18dp squircle card)
        content.addView(HyperSettingsUi.createSmallTitle(this, mPalette, UiText.PRIORITY.get(), 20));

        LinearLayout priorityCard = HyperSettingsUi.createGroupCard(this, mPalette, 0);

        boolean initialPriority = state.getBoolean(STATE_PRIORITY_ENABLED, Config.DEFAULT_PRIORITY_ENABLED);
        mPriorityPreview = new HyperSettingsUi.PriorityPreviewView(this, mPalette);
        mPriorityPreview.setPreviewEnabled(initialPriority, false);
        priorityCard.addView(HyperSettingsUi.createPreviewWrapper(this, mPriorityPreview));

        mPriorityRow = HyperSettingsUi.createSwitchRow(
                this,
                mPalette,
                UiText.PRIORITY.get(),
                tr("在锁屏和通知中心置顶显示重要通知。",
                        "Pin important notifications to the top of the lock screen and notification center."),
                initialPriority,
                false,
                true);
        bindSwitch(mPriorityRow, Config.KEY_PRIORITY_ENABLED, this::setPriorityVisual,
                true, tr("无法保存重要通知设置", "Couldn’t save priority notification settings"));
        priorityCard.addView(mPriorityRow.row);
        content.addView(priorityCard);

        mPromotionHeading = HyperSettingsUi.createSmallTitle(this, mPalette, FILTER_PROMOTIONS.get(), 20);
        content.addView(mPromotionHeading);
        content.addView(buildPromotionCard(state.getBoolean(
                Config.KEY_PROMOTION_FILTER, Config.DEFAULT_PROMOTION_FILTER)));

        // 3. Section: 减少干扰 (preview + master toggle + lock-screen-only + QS tile shortcut)
        content.addView(HyperSettingsUi.createSmallTitle(this, mPalette, UiText.REDUCE.get(), 20));

        LinearLayout reduceCard = HyperSettingsUi.createGroupCard(this, mPalette, 12);

        boolean initialReduce = state.getBoolean(STATE_REDUCE_ENABLED, Config.DEFAULT_REDUCE_ENABLED);
        mReducePreview = new HyperSettingsUi.ReducePreviewView(this, mPalette);
        mReducePreview.setReduceEnabled(initialReduce, false);
        reduceCard.addView(HyperSettingsUi.createPreviewWrapper(this, mReducePreview));

        mReduceRow = HyperSettingsUi.createSwitchRow(
                this,
                mPalette,
                UiText.REDUCE.get(),
                REDUCE_SUMMARY.get(),
                initialReduce,
                false,
                false);
        bindSwitch(mReduceRow, Config.KEY_REDUCE_ENABLED, this::setReduceVisual,
                true, tr("无法保存减少干扰设置", "Couldn’t save Reduce interruptions settings"));
        reduceCard.addView(mReduceRow.row);
        reduceCard.addView(HyperSettingsUi.createInsetDivider(this, mPalette));

        mReduceLockOnlyRow = HyperSettingsUi.createSwitchRow(
                this,
                mPalette,
                tr("仅锁屏时生效", "Only when locked"),
                tr("亮屏解锁使用手机时保持正常提醒，息屏或锁屏时拦截打扰。",
                        "Silence alerts only when the screen is off or the phone is locked."),
                state.getBoolean(STATE_REDUCE_LOCK_ONLY, Config.DEFAULT_REDUCE_LOCK_SCREEN_ONLY),
                false,
                false);
        bindSwitchOption(mReduceLockOnlyRow, Config.KEY_REDUCE_LOCK_SCREEN_ONLY);
        reduceCard.addView(mReduceLockOnlyRow.row);
        reduceCard.addView(HyperSettingsUi.createInsetDivider(this, mPalette));

        mReduceIconsRow = HyperSettingsUi.createSwitchRow(this, mPalette,
                tr("仅显示已放行通知的图标", "Show only allowed icons"),
                tr("隐藏未放行的通知图标。模式图标在解锁时移到左侧首位，锁屏时显示在右侧。",
                        "Hide icons for silenced notifications. The mode icon appears on the left when unlocked and on the right when locked."),
                state.getBoolean(Config.KEY_REDUCE_FILTER_ICONS, Config.DEFAULT_REDUCE_FILTER_ICONS), false, false);
        bindSwitchOption(mReduceIconsRow, Config.KEY_REDUCE_FILTER_ICONS);
        reduceCard.addView(mReduceIconsRow.row);
        reduceCard.addView(HyperSettingsUi.createInsetDivider(this, mPalette));

        mReduceSoundsRow = HyperSettingsUi.createSwitchRow(this, mPalette,
                tr("保留应用内声音和系统音效", "Keep app and system sounds"),
                tr("音乐、游戏和触摸音效按原设置播放。普通通知静音，重要通知放行后可响铃。",
                        "Music, games and touch sounds play as usual. Only priority notifications can make a sound."),
                state.getBoolean(Config.KEY_REDUCE_NORMAL_SOUNDS), false, false);
        bindSwitchOption(mReduceSoundsRow, Config.KEY_REDUCE_NORMAL_SOUNDS);
        reduceCard.addView(mReduceSoundsRow.row);
        reduceCard.addView(HyperSettingsUi.createInsetDivider(this, mPalette));

        mReduceVolumeRow = HyperSettingsUi.createSwitchRow(this, mPalette,
                tr("侧边音量面板显示快捷开关", "Show in volume panel"),
                tr("在音量面板中显示减少干扰开关和定时。",
                        "Add a switch and timer for Reduce interruptions to the volume panel."),
                state.getBoolean(Config.KEY_REDUCE_VOLUME_SHORTCUT, Config.DEFAULT_REDUCE_VOLUME_SHORTCUT), false, false);
        mReduceVolumeRow.row.setOnClickListener(view -> {
            if (mReduceVolumeBusy) return;
            view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
            requestVolumeShortcut(!mReduceVolumeRow.toggle.isChecked(), false);
        });
        reduceCard.addView(mReduceVolumeRow.row);
        reduceCard.addView(HyperSettingsUi.createInsetDivider(this, mPalette));

        mReduceTileRow = HyperSettingsUi.createNavRow(
                this,
                mPalette,
                tr("添加到控制中心", "Add to Control center"),
                tr("在下拉控制中心快速切换，与系统勿扰互斥。",
                        "Toggle this mode from Control center. It can’t run alongside regular Do Not Disturb."),
                tr("添加", "Add"),
                false,
                false,
                true);
        mReduceTileRow.row.setOnClickListener(v -> requestAddReduceTile());
        reduceCard.addView(mReduceTileRow.row);
        content.addView(reduceCard);

        LinearLayout lockscreenCard = HyperSettingsUi.createGroupCard(this, mPalette, 0);
        mDisableReduceLockscreenRow = HyperSettingsUi.createSwitchRow(this, mPalette,
                tr("关闭锁屏修改", "Disable lock screen changes"),
                tr("锁屏 Hook 逻辑较复杂，容易与其他模块冲突。开启后将关闭「减少干扰」的锁屏修改，重启系统界面后生效。",
                        "Turn off lock screen changes for Reduce interruptions if they conflict with other modules. Restart System UI to apply."),
                state.getBoolean(Config.KEY_DISABLE_REDUCE_LOCKSCREEN, Config.DEFAULT_DISABLE_REDUCE_LOCKSCREEN),
                true, true);
        bindSwitchOption(mDisableReduceLockscreenRow, Config.KEY_DISABLE_REDUCE_LOCKSCREEN);
        lockscreenCard.addView(mDisableReduceLockscreenRow.row);
        content.addView(lockscreenCard);

        // 4. Section: 本地模型
        content.addView(HyperSettingsUi.createSmallTitle(
                this, mPalette, UiText.MODELS.get(), 20));
        LinearLayout modelCard = HyperSettingsUi.createGroupCard(this, mPalette, 0);
        boolean mimoSupported = Config.supportsMimoBackend();
        mBackendRow = HyperSettingsUi.createNavRow(
                this,
                mPalette,
                tr("推理后端", "Inference engine"),
                mimoSupported
                        ? tr("每次请求都使用所选的本地模型。",
                        "Use the selected model for every request.")
                        : tr("小米系统模型仅支持玄戒芯片与小米 18 系列设备。",
                        "Xiaomi’s built-in model requires a device with an XRING chip or a Xiaomi 18 series phone."),
                inferenceEngineLabel(mInferenceEngine),
                false,
                true,
                false);
        if (mimoSupported) {
            mBackendRow.row.setOnClickListener(v -> showInferenceEngineDialog());
        } else {
            mBackendRow.row.setClickable(false);
            mBackendRow.row.setFocusable(false);
            mBackendRow.chevron.setVisibility(View.GONE);
        }
        modelCard.addView(mBackendRow.row);
        modelCard.addView(HyperSettingsUi.createInsetDivider(this, mPalette));

        mModelRow = HyperSettingsUi.createNavRow(
                this,
                mPalette,
                UiText.MODEL.get(),
                tr("正在检测本地模型状态…", "Checking for a local model…"),
                tr("检查中", "Checking"),
                true,
                false,
                false);
        modelCard.addView(mModelRow.row);

        mMnnBackendDivider = HyperSettingsUi.createInsetDivider(this, mPalette);
        modelCard.addView(mMnnBackendDivider);
        mMnnBackendRow = HyperSettingsUi.createDropdownRow(
                this,
                mPalette,
                tr("MNN 硬件后端", "MNN hardware"),
                AUTO_HARDWARE_SUMMARY.get(),
                Config.backendShortLabel(mMnnBackend),
                false,
                false);
        mMnnBackendRow.row.setOnClickListener(v -> showMnnBackendMenu());
        modelCard.addView(mMnnBackendRow.row);
        modelCard.addView(HyperSettingsUi.createInsetDivider(this, mPalette));

        boolean initialAlwaysLoad = state.getBoolean(STATE_ALWAYS_LOAD_MODEL, Config.DEFAULT_ALWAYS_LOAD_MODEL);
        mAlwaysLoadRow = HyperSettingsUi.createSwitchRow(
                this,
                mPalette,
                tr("始终加载 AI 模型", "Keep AI model loaded"),
                initialAlwaysLoad
                        ? KEEP_LOADED_SUMMARY.get()
                        : LOAD_ON_DEMAND_SUMMARY.get(),
                initialAlwaysLoad,
                false,
                true);
        bindSwitch(mAlwaysLoadRow, Config.KEY_ALWAYS_LOAD_MODEL, this::setAlwaysLoadVisual,
                true, tr("无法保存模型常驻设置", "Couldn’t save model loading settings"));
        modelCard.addView(mAlwaysLoadRow.row);
        content.addView(modelCard);

        // 5. Section: 其他
        content.addView(HyperSettingsUi.createSmallTitle(this, mPalette, tr("其他", "Other"), 20));
        LinearLayout otherCard = HyperSettingsUi.createGroupCard(this, mPalette, 0);
        mGlowStyleRow = HyperSettingsUi.createDropdownRow(
                this,
                mPalette,
                tr("光效风格", "Glow style"),
                null,
                GlowStyle.displayLabel(mGlowStyle),
                true,
                false);
        mGlowStyleRow.row.setOnClickListener(v -> showGlowStyleMenu());
        otherCard.addView(mGlowStyleRow.row);
        otherCard.addView(HyperSettingsUi.createInsetDivider(this, mPalette));

        HyperSettingsUi.NavRowParts aboutRow = HyperSettingsUi.createNavRow(
                this,
                mPalette,
                UiText.ABOUT.get(),
                null,
                resolveVersionDisplay(),
                false,
                false,
                true);
        aboutRow.row.setOnClickListener(v ->
                startActivity(new Intent(this, AboutActivity.class)));
        otherCard.addView(aboutRow.row);
        content.addView(otherCard);

        // 6. Footer guidance note
        content.addView(HyperSettingsUi.createFooter(
                this,
                mPalette,
                tr("请在 LSPosed 中启用本模块并重启设备。所有通知识别与摘要均在本地完成，不上传任何数据。",
                        "Enable this module in LSPosed and restart your phone. Notifications are classified and summarized on your device. No data is uploaded.")));

        applySummaryDependentAlpha(initialSummary);
        setInferenceEngineVisual(mInferenceEngine);
        setGlowStyleVisual(mGlowStyle, false);
        return shell.root;
    }

    private LinearLayout buildRecapCard(boolean enabled, boolean screenOn) {
        LinearLayout card = HyperSettingsUi.createGroupCard(this, mPalette, 0);

        mRecapPreview = new HyperSettingsUi.RecapPreviewView(this, mPalette);
        mRecapPreview.setPreviewEnabled(enabled, false);
        card.addView(HyperSettingsUi.createPreviewWrapper(this, mRecapPreview));

        mRecapRow = HyperSettingsUi.createSwitchRow(
                this,
                mPalette,
                UiText.RECAP.get(),
                tr("自动提炼单条长通知要点，展开后可查看完整原文。",
                        "Show the key points of a long notification. Expand it to read the original."),
                enabled,
                false,
                false);
        bindSwitch(mRecapRow, Config.KEY_NOTIFICATION_RECAP, this::setRecapVisual,
                true, tr("无法保存 AI 概括设置", "Couldn’t save AI recap settings"));
        card.addView(mRecapRow.row);
        card.addView(HyperSettingsUi.createInsetDivider(this, mPalette));

        mRecapScreenOnRow = HyperSettingsUi.createSwitchRow(
                this,
                mPalette,
                tr("亮屏时概括", "Recap while the screen is on"),
                tr("关闭后仅在息屏时生成新概括，亮屏期间保持原文。",
                        "Turn this off to keep the original text on screen and generate recaps only when the screen is off."),
                screenOn,
                false,
                false);
        bindSwitchOption(mRecapScreenOnRow, Config.KEY_RECAP_SCREEN_ON);
        card.addView(mRecapScreenOnRow.row);
        card.addView(HyperSettingsUi.createInsetDivider(this, mPalette));

        mRecapMinLengthRow = HyperSettingsUi.createDropdownRow(
                this,
                mPalette,
                tr("触发字数门槛", "Minimum length"),
                tr("正文超过此字数时自动概括，英文按约 2 字母折 1 字。",
                        "Recap notifications longer than this. Roughly two English letters count as one character."),
                formatRecapMinLength(mRecapMinLength),
                false,
                true);
        mRecapMinLengthRow.row.setOnClickListener(v -> showRecapMinLengthMenu());
        card.addView(mRecapMinLengthRow.row);
        return card;
    }

    private LinearLayout buildPromotionCard(boolean enabled) {
        LinearLayout card = HyperSettingsUi.createGroupCard(this, mPalette, 0);

        mPromotionPreview = new HyperSettingsUi.PromotionPreviewView(this, mPalette);
        mPromotionPreview.setPreviewEnabled(enabled, false);
        card.addView(HyperSettingsUi.createPreviewWrapper(this, mPromotionPreview));

        mPromotionRow = HyperSettingsUi.createSwitchRow(
                this,
                mPalette,
                FILTER_PROMOTIONS.get(),
                tr("将识别出的广告收进「推广通知」，锁屏时隐藏。", "Move ads to Promotions and hide them on the lock screen."),
                enabled,
                false,
                true);
        bindSwitch(mPromotionRow, Config.KEY_PROMOTION_FILTER, this::setPromotionVisual,
                false, tr("无法保存噪音过滤设置", "Couldn’t save promotion filter settings"));
        card.addView(mPromotionRow.row);
        return card;
    }

    private void setPromotionVisual(boolean enabled, boolean animate) {
        if (mPromotionRow != null) {
            mPromotionRow.toggle.setChecked(enabled, animate);
        }
        if (mPromotionPreview != null) {
            mPromotionPreview.setPreviewEnabled(enabled, animate);
        }
    }

    private void setSummaryVisual(boolean enabled, boolean animate) {
        if (mSummaryRow != null) {
            mSummaryRow.toggle.setChecked(enabled, animate);
        }
        if (mSummaryPreview != null) {
            mSummaryPreview.setPreviewEnabled(enabled, animate);
        }
        applySummaryDependentAlpha(enabled);
    }

    private void setRecapVisual(boolean enabled, boolean animate) {
        if (mRecapRow != null) {
            mRecapRow.toggle.setChecked(enabled, animate);
        }
        if (mRecapPreview != null) {
            mRecapPreview.setPreviewEnabled(enabled, animate);
        }
    }

    private void showRecapMinLengthMenu() {
        if (mRecapMinLengthBusy || mRecapMinLengthRow == null) return;
        int selected = 0;
        List<HyperSettingsUi.ChoiceItem> items = new ArrayList<>();
        for (int option : Config.RECAP_MIN_LENGTH_OPTIONS) {
            if (option == mRecapMinLength) selected = items.size();
            items.add(new HyperSettingsUi.ChoiceItem(UiText.withDefault(
                    formatRecapMinLength(option), option == Config.DEFAULT_RECAP_MIN_LENGTH)));
        }
        HyperSettingsUi.showChoiceMenu(this, mPalette, mRecapMinLengthRow.row, items, selected, idx -> {
            if (idx < 0 || idx >= Config.RECAP_MIN_LENGTH_OPTIONS.length) return;
            int target = Config.RECAP_MIN_LENGTH_OPTIONS[idx];
            if (target == mRecapMinLength) return;
            int previous = mRecapMinLength;
            setRecapMinLengthVisual(target);
            saveRecapMinLength(target, previous);
        });
    }

    private void setRecapMinLengthVisual(int minLength) {
        mRecapMinLength = Config.sanitizeRecapMinLength(minLength);
        if (mRecapMinLengthRow != null) {
            mRecapMinLengthRow.value.setText(formatRecapMinLength(mRecapMinLength));
            mRecapMinLengthRow.value.setVisibility(View.VISIBLE);
        }
    }

    private static String formatRecapMinLength(int minLength) {
        return UiText.characters(Config.sanitizeRecapMinLength(minLength));
    }

    private void setPriorityVisual(boolean enabled, boolean animate) {
        if (mPriorityRow != null) {
            mPriorityRow.toggle.setChecked(enabled, animate);
        }
        if (mPriorityPreview != null) {
            mPriorityPreview.setPreviewEnabled(enabled, animate);
        }
    }

    private void setReduceVisual(boolean enabled, boolean animate) {
        if (mReduceRow != null) {
            mReduceRow.toggle.setChecked(enabled, animate);
        }
        if (mReducePreview != null) {
            mReducePreview.setReduceEnabled(enabled, animate);
        }
        renderReduceSubtitle();
    }

    private void renderReduceSubtitle() {
        if (mReduceRow == null) return;
        boolean modelReady = mLastConfig != null && mLastConfig.getBoolean(Config.KEY_MODEL_READY);
        if (!modelReady) {
            mReduceRow.summary.setText(Config.isMimoBackend(mInferenceEngine)
                    ? tr("使用系统勿扰规则。系统模型就绪后可智能放行重要通知。",
                            "Do Not Disturb rules apply. AI can let priority notifications through once the system model is ready.")
                    : tr("使用系统勿扰规则。下载模型后可智能放行重要通知。",
                            "Do Not Disturb rules apply. Download a model to let priority notifications through."));
        } else {
            mReduceRow.summary.setText(REDUCE_SUMMARY.get());
        }
    }

    private void requestAddReduceTile() {
        StatusBarManager sbm = getSystemService(StatusBarManager.class);
        if (sbm == null) {
            Toast.makeText(this, ADD_TILE_MANUALLY.get(), Toast.LENGTH_SHORT).show();
            return;
        }
        try {
            sbm.requestAddTileService(
                    new ComponentName(this, ReduceInterruptionsTileService.class),
                    UiText.REDUCE.get(),
                    ReduceInterruptions.createTileIcon(this),
                    getMainExecutor(),
                    resultCode -> {
                        if (isFinishing() || isDestroyed()) return;
                        if (resultCode == StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ADDED) {
                            Toast.makeText(this, tr("已添加到控制中心",
                                    "Added to Control center"), Toast.LENGTH_SHORT).show();
                        } else if (resultCode == StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ALREADY_ADDED) {
                            Toast.makeText(this, tr("控制中心已包含「减少干扰」开关",
                                    "Reduce interruptions is already in Control center"), Toast.LENGTH_SHORT).show();
                        } else if (resultCode != StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_NOT_ADDED) {
                            Toast.makeText(this, ADD_TILE_MANUALLY.get(), Toast.LENGTH_SHORT).show();
                        }
                    });
        } catch (RuntimeException e) {
            Toast.makeText(this, ADD_TILE_MANUALLY.get(), Toast.LENGTH_SHORT).show();
        }
    }

    private void setAlwaysLoadVisual(boolean enabled, boolean animate) {
        if (mAlwaysLoadRow != null) {
            mAlwaysLoadRow.toggle.setChecked(enabled, animate);
        }
        renderAlwaysLoadSubtitle(enabled);
    }

    private void showInferenceEngineDialog() {
        if (mBackendBusy) return;
        int selected = Config.isMimoBackend(mInferenceEngine) ? 0 : 1;
        List<HyperSettingsUi.ChoiceItem> items = Arrays.asList(
                new HyperSettingsUi.ChoiceItem(
                        inferenceEngineLabel(Config.INFERENCE_BACKEND_MIMO),
                        tr("使用 HyperOS 内置模型，无需另行下载模型",
                                "Use the built-in HyperOS model without a separate download")),
                new HyperSettingsUi.ChoiceItem(
                        inferenceEngineLabel(Config.INFERENCE_BACKEND_MNN),
                        tr("使用模块私有目录中下载的本地模型", "Use a model stored in the app’s private folder"))
        );
        HyperSettingsUi.showChoiceMenu(this, mPalette, mBackendRow.row, items, selected, index -> {
            String target = index == 0
                    ? Config.INFERENCE_BACKEND_MIMO : Config.INFERENCE_BACKEND_MNN;
            if (target.equals(mInferenceEngine)) return;
            String previous = mInferenceEngine;
            setInferenceEngineVisual(target);
            saveInferenceEngine(target, previous);
        });
    }

    private void setInferenceEngineVisual(String backend) {
        mInferenceEngine = Config.sanitizeInferenceEngine(backend);
        if (mMnnBackendRow != null) {
            int visibility = Config.isMimoBackend(mInferenceEngine) ? View.GONE : View.VISIBLE;
            mMnnBackendRow.row.setVisibility(visibility);
            mMnnBackendDivider.setVisibility(visibility);
        }
        if (mBackendRow != null) {
            mBackendRow.value.setText(inferenceEngineLabel(mInferenceEngine));
            mBackendRow.value.setVisibility(View.VISIBLE);
        }
        renderModelEntry();
        renderAlwaysLoadSubtitle(mAlwaysLoadRow != null && mAlwaysLoadRow.toggle.isChecked());
        renderReduceSubtitle();
    }

    private static String inferenceEngineLabel(String backend) {
        return Config.isMimoBackend(backend)
                ? tr("小米系统模型", "Xiaomi model") : tr("MNN 本地模型", "Local MNN");
    }

    private void saveInferenceEngine(String target, String previous) {
        mBackendBusy = true;
        if (mBackendRow != null) mBackendRow.row.setClickable(false);
        renderAlwaysLoadSubtitle(mAlwaysLoadRow != null && mAlwaysLoadRow.toggle.isChecked());
        Bundle input = new Bundle();
        input.putString(Config.KEY_INFERENCE_ENGINE, target);
        HyperSettingsUi.saveConfigAsync(this, OPTION_IO, null, input,
                result -> {
                    mBackendBusy = false;
                    if (mBackendRow != null) mBackendRow.row.setClickable(true);
                    applyConfigBundle(result, true);
                },
                () -> {
                    mBackendBusy = false;
                    if (mBackendRow != null) mBackendRow.row.setClickable(true);
                    setInferenceEngineVisual(previous);
                },
                SAVE_BACKEND_ERROR.get());
    }

    private void showMnnBackendMenu() {
        if (mMnnBackendBusy || mMnnBackendRow == null) return;
        int selected = 0;
        for (int i = 0; i < Config.INFERENCE_BACKEND_OPTIONS.length; i++) {
            if (Config.INFERENCE_BACKEND_OPTIONS[i].equals(mMnnBackend)) {
                selected = i;
                break;
            }
        }
        int hexArch = mLastConfig != null ? mLastConfig.getInt(Config.KEY_HEXAGON_ARCH, 0) : 0;
        boolean hexSupported = mLastConfig != null
                && mLastConfig.getBoolean(Config.KEY_HEXAGON_SUPPORTED, false);
        boolean hexExperimental = hexSupported && hexArch > 0
                && !Config.isHexagonAutoVerified(hexArch);
        String autoDesc = hexExperimental
                ? String.format(java.util.Locale.ROOT,
                        tr("当前 Hexagon v%02x 默认跳过 NPU，优先使用 Vulkan GPU 和 CPU",
                                "Skip the Hexagon v%02x NPU by default and use the Vulkan GPU or CPU"), hexArch)
                : tr("已验证的 NPU 异常时回退 CPU，其他平台优先尝试 Vulkan GPU",
                        "Try a verified NPU first and switch to CPU on failure. On other devices, try the Vulkan GPU first.");
        String hexTitle = hexSupported && hexArch > 0
                ? String.format(java.util.Locale.ROOT, "Hexagon NPU (v%02x)", hexArch)
                : "Hexagon NPU";
        String hexDesc;
        if (hexExperimental) {
            hexDesc = tr("实验性支持，异常或超时后回退 CPU", "Experimental. Switch to CPU on errors or timeouts.");
        } else if (hexSupported) {
            hexDesc = tr("优先使用高通 NPU，连续超时后暂用 CPU 并自动重试",
                    "Use the Qualcomm NPU. After repeated timeouts, use the CPU temporarily and retry.");
        } else {
            hexDesc = tr("当前设备不支持，选择后将使用 CPU", "Unsupported on this device. The CPU will be used.");
        }
        List<HyperSettingsUi.ChoiceItem> items = Arrays.asList(
                new HyperSettingsUi.ChoiceItem(tr("自动（推荐）", "Auto (recommended)"), autoDesc),
                new HyperSettingsUi.ChoiceItem(hexTitle, hexDesc),
                new HyperSettingsUi.ChoiceItem(
                        "Vulkan GPU",
                        tr("使用 GPU 计算加速，不可用或异常时自动回退 CPU",
                                "Use GPU acceleration and switch to CPU if unavailable or if it fails")),
                new HyperSettingsUi.ChoiceItem(
                        "CPU",
                        tr("仅使用处理器推理，兼容全部设备", "Use the CPU only. Works on all devices."))
        );
        HyperSettingsUi.showChoiceMenu(this, mPalette, mMnnBackendRow.row, items, selected, idx -> {
            if (idx < 0 || idx >= Config.INFERENCE_BACKEND_OPTIONS.length) return;
            String target = Config.INFERENCE_BACKEND_OPTIONS[idx];
            String fallback = mLastConfig != null
                    ? mLastConfig.getString(Config.KEY_BACKEND_FALLBACK_REASON, "")
                    : "";
            if (target.equals(mMnnBackend) && fallback.isEmpty()) return;
            String previous = mMnnBackend;
            setMnnBackendVisual(target);
            saveMnnBackend(target, previous);
        });
    }

    private void setMnnBackendVisual(String backend) {
        mMnnBackend = Config.sanitizeInferenceBackend(backend);
        if (mMnnBackendRow != null) {
            mMnnBackendRow.value.setText(Config.backendShortLabel(mMnnBackend));
            mMnnBackendRow.value.setVisibility(View.VISIBLE);
        }
        renderMnnBackendSubtitle();
    }

    private void saveMnnBackend(String target, String previous) {
        mMnnBackendBusy = true;
        if (mMnnBackendRow != null) mMnnBackendRow.row.setClickable(false);
        Bundle input = new Bundle();
        input.putString(Config.KEY_INFERENCE_BACKEND, target);
        HyperSettingsUi.saveConfigAsync(this, OPTION_IO, null, input,
                finalResult -> {
                    mMnnBackendBusy = false;
                    if (mMnnBackendRow != null) mMnnBackendRow.row.setClickable(true);
                    applyConfigBundle(finalResult, true);
                },
                () -> {
                    mMnnBackendBusy = false;
                    if (mMnnBackendRow != null) mMnnBackendRow.row.setClickable(true);
                    setMnnBackendVisual(previous);
                },
                SAVE_BACKEND_ERROR.get());
    }

    private void renderMnnBackendSubtitle() {
        if (mMnnBackendRow == null) return;
        boolean engineLoaded = mLastConfig != null && mLastConfig.getBoolean(Config.KEY_ENGINE_LOADED, false);
        boolean engineLoading = mLastConfig != null && mLastConfig.getBoolean(Config.KEY_ENGINE_LOADING, false);
        String active = mLastConfig != null ? mLastConfig.getString(Config.KEY_ACTIVE_BACKEND, "") : "";
        int hexArch = mLastConfig != null ? mLastConfig.getInt(Config.KEY_HEXAGON_ARCH, 0) : 0;
        String fallback = mLastConfig != null
                ? mLastConfig.getString(Config.KEY_BACKEND_FALLBACK_REASON, "")
                : "";

        String subtitle;
        if (engineLoading) {
            subtitle = tr("正在初始化推理后端…", "Starting the inference engine…");
        } else if (engineLoaded && !active.isEmpty()) {
            String activeLabel = Config.formatActiveBackendLabel(active, hexArch);
            subtitle = tr("当前使用 ", "Using ") + activeLabel
                    + (fallback.isEmpty() ? "" : UiText.inParentheses(fallback));
        } else if (!fallback.isEmpty()) {
            subtitle = fallback + tr("，下次推理将自动回退。", ". The next request will use a fallback backend.");
        } else {
            subtitle = switch (mMnnBackend) {
                case Config.BACKEND_HEXAGON -> (mLastConfig != null
                        && mLastConfig.getBoolean(Config.KEY_HEXAGON_SUPPORTED, false)
                        && hexArch > 0)
                        ? String.format(java.util.Locale.ROOT,
                                tr("已选择 Hexagon NPU (v%02x)，异常或超时自动回退。",
                                        "Hexagon NPU (v%02x) selected. Switch automatically on errors or timeouts."), hexArch)
                        : tr("优先尝试高通 Hexagon NPU，不可用或超时自动回退。",
                                "Try the Qualcomm Hexagon NPU first. Switch automatically if unavailable or unresponsive.");
                case Config.BACKEND_VULKAN -> tr("使用 Vulkan GPU 加速，不可用时自动回退 CPU。",
                        "Use the Vulkan GPU and switch to CPU if unavailable.");
                case Config.BACKEND_CPU -> tr("仅使用 CPU 推理，兼容全部设备。", "Use the CPU only. Works on all devices.");
                default -> AUTO_HARDWARE_SUMMARY.get();
            };
        }
        mMnnBackendRow.summary.setText(subtitle);
        mMnnBackendRow.summary.setVisibility(View.VISIBLE);
    }

    private void showGlowStyleMenu() {
        if (mGlowStyleBusy || mGlowStyleRow == null) return;
        int selected = Config.isXiaoAiGlow(mGlowStyle) ? 0 : 1;
        List<HyperSettingsUi.ChoiceItem> items = Arrays.asList(
                new HyperSettingsUi.ChoiceItem(
                        GlowStyle.displayLabel(Config.GLOW_STYLE_XIAOAI),
                        tr("暖橙、粉红与电光紫蓝霓虹光效", "Neon orange, pink, violet and electric blue")),
                new HyperSettingsUi.ChoiceItem(
                        GlowStyle.displayLabel(Config.GLOW_STYLE_NEBULA),
                        tr("经典天青、晴空蓝与冰紫液态玻璃", "Liquid glass in cyan, sky blue and icy violet"))
        );
        HyperSettingsUi.showChoiceMenu(this, mPalette, mGlowStyleRow.row, items, selected, index -> {
            String target = index == 0 ? Config.GLOW_STYLE_XIAOAI : Config.GLOW_STYLE_NEBULA;
            if (target.equals(mGlowStyle)) return;
            String previous = mGlowStyle;
            setGlowStyleVisual(target, true);
            saveGlowStyle(target, previous);
        });
    }

    private void setGlowStyleVisual(String style, boolean replayDemo) {
        String normalized = Config.sanitizeGlowStyle(style);
        mGlowStyle = normalized;
        GlowStyle.setCurrent(normalized);
        if (mGlowStyleRow != null) {
            mGlowStyleRow.value.setText(GlowStyle.displayLabel(normalized));
            mGlowStyleRow.value.setVisibility(View.VISIBLE);
        }
        boolean xiaoAi = Config.isXiaoAiGlow(normalized);
        if (mSummaryPreview != null) mSummaryPreview.setGlowStyle(xiaoAi, replayDemo);
        if (mRecapPreview != null) mRecapPreview.setGlowStyle(xiaoAi, replayDemo);
        if (mPriorityPreview != null) mPriorityPreview.setGlowStyle(xiaoAi, replayDemo);
        if (mReducePreview != null) mReducePreview.setGlowStyle(xiaoAi, replayDemo);
        if (mPromotionPreview != null) mPromotionPreview.setGlowStyle(xiaoAi, replayDemo);
    }

    private void saveGlowStyle(String target, String previous) {
        mGlowStyleBusy = true;
        if (mGlowStyleRow != null) mGlowStyleRow.row.setClickable(false);
        Bundle input = new Bundle();
        input.putString(Config.KEY_GLOW_STYLE, target);
        HyperSettingsUi.saveConfigAsync(this, OPTION_IO, null, input,
                finalResult -> {
                    mGlowStyleBusy = false;
                    if (mGlowStyleRow != null) mGlowStyleRow.row.setClickable(true);
                    mLastConfig = finalResult;
                    String actual = Config.sanitizeGlowStyle(
                            finalResult.getString(Config.KEY_GLOW_STYLE, target));
                    if (!actual.equals(mGlowStyle)) {
                        setGlowStyleVisual(actual, false);
                    }
                },
                () -> {
                    mGlowStyleBusy = false;
                    if (mGlowStyleRow != null) mGlowStyleRow.row.setClickable(true);
                    setGlowStyleVisual(previous, false);
                },
                tr("无法保存光效风格设置", "Couldn’t save glow style"));
    }

    private void applySummaryDependentAlpha(boolean summaryEnabled) {
        if (mSummaryAdvancedRow != null) {
            float alpha = summaryEnabled ? 1.0f : 0.62f;
            mSummaryAdvancedRow.title.setAlpha(alpha);
            mSummaryAdvancedRow.summary.setAlpha(alpha);
        }
    }

    private void refreshConfigFromProvider() {
        refreshConfigFromProvider(false);
    }

    private void refreshConfigFromProvider(boolean animate) {
        OPTION_IO.execute(() -> {
            Bundle result = HyperSettingsUi.callGetConfig(this);
            ModelCatalog.ActiveSize size = ModelCatalog.ActiveSize.read(result);
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()) return;
                if (result != null) {
                    mActiveSize = size;
                    applyConfigBundle(result, animate);
                } else {
                    renderModelEntry();
                }
            });
        });
    }

    private interface SwitchVisual {
        void update(boolean enabled, boolean animate);
    }

    private void bindSwitchOption(HyperSettingsUi.SwitchRowParts row, String key) {
        bindSwitch(row, key, row.toggle::setChecked, false, tr("无法保存设置", "Couldn’t save settings"));
    }

    private void bindSwitch(HyperSettingsUi.SwitchRowParts row, String key, SwitchVisual visual,
            boolean refreshAll, String errorToast) {
        row.row.setOnClickListener(view -> {
            if (row.isBusy() || !view.isClickable()) return;
            if (row == mAlwaysLoadRow && (mBackendBusy || Config.isMimoBackend(mInferenceEngine))) return;
            boolean target = !row.toggle.isChecked();
            view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
            visual.update(target, true);
            row.setBusy(true);
            Bundle input = new Bundle();
            input.putBoolean(key, target);
            HyperSettingsUi.saveConfigAsync(this, OPTION_IO, null, input,
                    result -> {
                        row.setBusy(false);
                        if (refreshAll) {
                            applyConfigBundle(result, true);
                        } else {
                            mLastConfig = result;
                            visual.update(result.getBoolean(key, target), true);
                        }
                        if (row == mDisableReduceLockscreenRow && result.getBoolean(key, !target) == target) {
                            showSystemUiRestartDialog();
                        }
                    },
                    () -> {
                        row.setBusy(false);
                        visual.update(!target, true);
                    },
                    errorToast);
        });
    }

    private void showSystemUiRestartDialog() {
        HyperSettingsUi.showMessageSheet(this, mPalette, tr("重启系统界面？", "Restart System UI?"),
                tr("设置已保存，重启系统界面后生效。重启时状态栏和导航栏会短暂消失。",
                        "Settings saved. Restart System UI to apply them. The status and navigation bars will disappear briefly."),
                true, tr("稍后重启", "Later"), tr("立即重启系统界面", "Restart now"), HyperSettingsUi.CapsuleStyle.PRIMARY_BLUE,
                this::requestSystemUiRestart);
    }

    private void requestSystemUiRestart() {
        Intent restart = new Intent(Config.ACTION_RESTART_SYSTEM_UI)
                .setPackage("com.android.systemui")
                .addFlags(Intent.FLAG_RECEIVER_REGISTERED_ONLY | Intent.FLAG_RECEIVER_FOREGROUND);
        Bundle options = BroadcastOptions.makeBasic().setShareIdentityEnabled(true).toBundle();
        try {
            sendOrderedBroadcast(restart, null, options, new BroadcastReceiver() {
                @Override public void onReceive(Context context, Intent intent) {
                    if (getResultCode() != RESULT_OK) showRestartFailure();
                }
            }, mMainHandler, RESULT_CANCELED, null, null);
        } catch (RuntimeException error) {
            showRestartFailure();
        }
    }

    private void showRestartFailure() {
        if (isFinishing() || isDestroyed()) return;
        Toast.makeText(this, tr("设置已保存，请手动重启系统界面或手机",
                "Settings saved. Restart System UI or your phone to apply them."), Toast.LENGTH_LONG).show();
    }

    private void saveRecapMinLength(int target, int previous) {
        mRecapMinLengthBusy = true;
        if (mRecapMinLengthRow != null) mRecapMinLengthRow.row.setClickable(false);
        Bundle input = new Bundle();
        input.putInt(Config.KEY_RECAP_MIN_LENGTH, target);
        HyperSettingsUi.saveConfigAsync(this, OPTION_IO, null, input,
                finalResult -> {
                    mRecapMinLengthBusy = false;
                    if (mRecapMinLengthRow != null) mRecapMinLengthRow.row.setClickable(true);
                    applyConfigBundle(finalResult, false);
                },
                () -> {
                    mRecapMinLengthBusy = false;
                    if (mRecapMinLengthRow != null) mRecapMinLengthRow.row.setClickable(true);
                    setRecapMinLengthVisual(previous);
                },
                tr("无法保存触发字数门槛设置", "Couldn’t save the minimum length"));
    }

    private void requestVolumeShortcut(boolean visible, boolean confirmed) {
        mReduceVolumeBusy = true;
        mReduceVolumeRow.row.setClickable(false);
        int sequence = ++mVolumeRequestSequence;
        if (mVolumeRequestTimeout != null) {
            mMainHandler.removeCallbacks(mVolumeRequestTimeout);
        }
        Runnable timeout = () -> {
            if (sequence != mVolumeRequestSequence || isFinishing() || isDestroyed()) return;
            ++mVolumeRequestSequence;
            mVolumeRequestTimeout = null;
            mReduceVolumeBusy = false;
            mReduceVolumeRow.row.setClickable(true);
            Toast.makeText(this, tr("无法连接系统服务，请稍后重试",
                    "Can’t connect to the system service. Try again later."), Toast.LENGTH_SHORT).show();
            refreshConfigFromProvider(true);
        };
        mVolumeRequestTimeout = timeout;
        mMainHandler.postDelayed(timeout, 10_000L);
        Intent intent = new Intent(ReduceInterruptions.ACTION_VOLUME_SHORTCUT)
                .setPackage("android")
                .addFlags(Intent.FLAG_RECEIVER_REGISTERED_ONLY)
                .putExtra(Config.KEY_REDUCE_VOLUME_SHORTCUT, visible)
                .putExtra(ReduceInterruptions.EXTRA_VOLUME_CONFIRMED, confirmed);
        Bundle options = BroadcastOptions.makeBasic().setShareIdentityEnabled(true).toBundle();
        sendOrderedBroadcast(intent, null, options, new BroadcastReceiver() {
            @Override
            public void onReceive(Context context, Intent result) {
                if (sequence != mVolumeRequestSequence || isFinishing() || isDestroyed()) return;
                mMainHandler.removeCallbacks(timeout);
                if (mVolumeRequestTimeout == timeout) mVolumeRequestTimeout = null;
                mReduceVolumeBusy = false;
                mReduceVolumeRow.row.setClickable(true);
                int code = getResultCode();
                if (code == ReduceInterruptions.VOLUME_RESULT_CONFIRM) {
                    HyperSettingsUi.showConfirmDialog(MainActivity.this, mPalette,
                            tr("隐藏侧边音量面板快捷开关？", "Hide the volume panel switch?"),
                            tr("当前减少干扰正在定时运行。隐藏后将取消定时，模式会持续开启，直到手动关闭。",
                                    "This will cancel the timer. Reduce interruptions will stay on until you turn it off manually."),
                            tr("隐藏并取消定时", "Hide switch"), false, () -> requestVolumeShortcut(false, true));
                } else if (code == ReduceInterruptions.VOLUME_RESULT_OK) {
                    mReduceVolumeRow.toggle.setChecked(visible, true);
                    refreshConfigFromProvider(true);
                } else if (code == ReduceInterruptions.VOLUME_RESULT_ERROR) {
                    Toast.makeText(MainActivity.this, tr("无法保存音量面板设置",
                            "Couldn’t save volume panel settings"), Toast.LENGTH_SHORT).show();
                    refreshConfigFromProvider(true);
                } else {
                    Toast.makeText(MainActivity.this, tr("系统服务未就绪，请重启手机后重试",
                            "System service unavailable. Restart your phone and try again."), Toast.LENGTH_SHORT).show();
                    refreshConfigFromProvider(true);
                }
            }
        }, mMainHandler, 0, null, null);
    }

    private void applyConfigBundle(Bundle config, boolean animate) {
        mLastConfig = config;
        if (!mBackendBusy) {
            setInferenceEngineVisual(config.getString(
                    Config.KEY_INFERENCE_ENGINE, mInferenceEngine));
        }
        if (mPromotionRow != null && mPromotionRow.row.isClickable()) {
            boolean enabled = config.getBoolean(Config.KEY_PROMOTION_FILTER, Config.DEFAULT_PROMOTION_FILTER);
            setPromotionVisual(enabled, animate);
        }
        if (!mRecapRow.isBusy()) {
            boolean recap = config.getBoolean(Config.KEY_NOTIFICATION_RECAP, Config.DEFAULT_NOTIFICATION_RECAP);
            setRecapVisual(recap, animate);
        }
        if (mRecapScreenOnRow != null && mRecapScreenOnRow.row.isClickable()) {
            mRecapScreenOnRow.toggle.setChecked(config.getBoolean(
                    Config.KEY_RECAP_SCREEN_ON, Config.DEFAULT_RECAP_SCREEN_ON), animate);
        }
        if (!mRecapMinLengthBusy) {
            setRecapMinLengthVisual(config.getInt(
                    Config.KEY_RECAP_MIN_LENGTH, Config.DEFAULT_RECAP_MIN_LENGTH));
        }
        boolean priority = config.getBoolean(Config.KEY_PRIORITY_ENABLED, Config.DEFAULT_PRIORITY_ENABLED);
        boolean summary = config.getBoolean(Config.KEY_GROUP_SUMMARY, Config.DEFAULT_GROUP_SUMMARY);
        boolean reduce = config.getBoolean(Config.KEY_REDUCE_ENABLED, Config.DEFAULT_REDUCE_ENABLED);
        boolean reduceLockOnly = config.getBoolean(
                Config.KEY_REDUCE_LOCK_SCREEN_ONLY, Config.DEFAULT_REDUCE_LOCK_SCREEN_ONLY);
        boolean alwaysLoad = config.getBoolean(Config.KEY_ALWAYS_LOAD_MODEL, Config.DEFAULT_ALWAYS_LOAD_MODEL);
        if (!mPriorityRow.isBusy()) {
            setPriorityVisual(priority, animate);
        }
        if (!mSummaryRow.isBusy()) {
            setSummaryVisual(summary, animate);
        }
        if (!mReduceRow.isBusy()) {
            setReduceVisual(reduce, animate);
        } else {
            renderReduceSubtitle();
        }
        if (mReduceLockOnlyRow != null && mReduceLockOnlyRow.row.isClickable()) {
            mReduceLockOnlyRow.toggle.setChecked(reduceLockOnly, animate);
        }
        if (mReduceIconsRow.row.isClickable()) {
            mReduceIconsRow.toggle.setChecked(config.getBoolean(
                    Config.KEY_REDUCE_FILTER_ICONS, Config.DEFAULT_REDUCE_FILTER_ICONS), animate);
        }
        if (mReduceSoundsRow.row.isClickable()) {
            mReduceSoundsRow.toggle.setChecked(config.getBoolean(Config.KEY_REDUCE_NORMAL_SOUNDS, false), animate);
        }
        if (!mReduceVolumeBusy) {
            mReduceVolumeRow.toggle.setChecked(config.getBoolean(
                    Config.KEY_REDUCE_VOLUME_SHORTCUT, Config.DEFAULT_REDUCE_VOLUME_SHORTCUT), animate);
        }
        if (!mDisableReduceLockscreenRow.isBusy()) {
            mDisableReduceLockscreenRow.toggle.setChecked(config.getBoolean(
                    Config.KEY_DISABLE_REDUCE_LOCKSCREEN, Config.DEFAULT_DISABLE_REDUCE_LOCKSCREEN), animate);
        }
        if (!mAlwaysLoadRow.isBusy()) {
            setAlwaysLoadVisual(alwaysLoad, animate);
        }
        if (!mMnnBackendBusy) {
            setMnnBackendVisual(config.getString(
                    Config.KEY_INFERENCE_BACKEND, Config.DEFAULT_INFERENCE_BACKEND));
        } else {
            renderMnnBackendSubtitle();
        }
        if (!mGlowStyleBusy) {
            String glowStyle = Config.sanitizeGlowStyle(
                    config.getString(Config.KEY_GLOW_STYLE, Config.DEFAULT_GLOW_STYLE));
            setGlowStyleVisual(glowStyle, false);
        }
        renderSummaryAdvancedSubtitle(config);
        renderModelEntry();
    }

    private void renderAlwaysLoadSubtitle(boolean alwaysLoad) {
        if (mAlwaysLoadRow == null) return;
        boolean mimo = Config.isMimoBackend(mInferenceEngine);
        mAlwaysLoadRow.row.setClickable(!mimo && !mAlwaysLoadRow.isBusy() && !mBackendBusy);
        mAlwaysLoadRow.row.setAlpha(mimo ? 0.62f : 1.0f);
        if (mimo) {
            mAlwaysLoadRow.summary.setText(tr("系统模型由 HyperOS 管理，无需模块保持模型常驻。",
                    "HyperOS manages the built-in model and decides when to keep it in memory."));
            return;
        }
        boolean modelReady = mLastConfig != null && mLastConfig.getBoolean(Config.KEY_MODEL_READY);
        boolean engineLoaded = mLastConfig != null
                && mLastConfig.getBoolean(Config.KEY_ENGINE_LOADED, false);
        boolean engineLoading = mLastConfig != null
                && mLastConfig.getBoolean(Config.KEY_ENGINE_LOADING, false);

        String subtitle;
        if (alwaysLoad) {
            if (!modelReady) {
                subtitle = tr("已开启，下载或启用模型后将自动常驻内存。",
                        "The model will stay in memory once downloaded or enabled.");
            } else if (engineLoading) {
                subtitle = tr("正在将模型加载至内存…", "Loading the model into memory…");
            } else if (engineLoaded) {
                subtitle = tr("模型已常驻内存，通知到达时免冷启动。",
                        "The model is in memory and ready for incoming notifications.");
            } else {
                subtitle = KEEP_LOADED_SUMMARY.get();
            }
        } else {
            if (engineLoading) {
                subtitle = tr("按需加载中，空闲 3 分钟无推理后自动释放内存。",
                        "Loading on demand. Memory will be freed after 3 minutes of inactivity.");
            } else if (engineLoaded) {
                subtitle = tr("当前已按需加载，空闲 3 分钟无推理后自动释放内存。",
                        "Loaded on demand. Memory will be freed after 3 minutes of inactivity.");
            } else {
                subtitle = LOAD_ON_DEMAND_SUMMARY.get();
            }
        }
        mAlwaysLoadRow.summary.setText(subtitle);
    }

    private void renderSummaryAdvancedSubtitle(Bundle config) {
        if (mSummaryAdvancedRow == null) return;
        boolean screenOn = config.getBoolean(Config.KEY_SUMMARIZE_SCREEN_ON, Config.DEFAULT_SUMMARIZE_SCREEN_ON);
        int minLen = config.getInt(Config.KEY_MIN_LENGTH, Config.DEFAULT_MIN_LENGTH);
        int waitSec = config.getInt(Config.KEY_WAIT_SECONDS, Config.DEFAULT_WAIT_SECONDS);

        mSummaryAdvancedRow.summary.setText(summarySubtitle(screenOn, minLen, waitSec));
        mSummaryAdvancedRow.summary.setVisibility(View.VISIBLE);
    }

    private static String summarySubtitle(boolean screenOn, int minLen, int waitSec) {
        StringBuilder sb = new StringBuilder();
        sb.append(screenOn ? tr("亮屏时生效", "Screen on or off") : tr("仅息屏生效", "Screen off only"));
        if (minLen > 0) {
            sb.append(tr("，超过 ", ", over ")).append(UiText.characters(minLen));
        } else {
            sb.append(tr("，不限字数", ", no length limit"));
        }
        if (waitSec > 0) {
            sb.append(tr("，等待 ", ", delay ")).append(UiText.seconds(waitSec));
        }
        return sb.toString();
    }

    private void renderModelEntry() {
        if (mModelRow == null) return;
        if (Config.isMimoBackend(mInferenceEngine)) {
            String status = mLastConfig == null ? MiMoProtocol.DISCONNECTED
                    : mLastConfig.getString(MiMoProtocol.KEY_MODEL_STATUS, MiMoProtocol.DISCONNECTED);
            boolean ready = MiMoProtocol.isReady(status);
            mModelRow.row.setOnClickListener(null);
            mModelRow.row.setClickable(false);
            mModelRow.row.setFocusable(false);
            mModelRow.chevron.setVisibility(View.GONE);
            mModelRow.title.setText(tr("模型状态", "Model status"));
            mModelRow.statusDot.setVisibility(View.VISIBLE);
            mModelRow.statusDot.setColor(ready ? mPalette.statusReady : mPalette.statusWarn);
            mModelRow.value.setVisibility(View.VISIBLE);
            mModelRow.value.setTextColor(ready ? mPalette.textSecondary : mPalette.accent);
            mModelRow.value.setText(MiMoProtocol.modelLabel(status));
            mModelRow.summary.setVisibility(View.VISIBLE);
            mModelRow.summary.setText(MiMoProtocol.modelDescription(status));
            return;
        }

        mModelRow.row.setOnClickListener(v ->
                startActivity(new Intent(this, ModelDownloadActivity.class)));
        mModelRow.row.setClickable(true);
        mModelRow.row.setFocusable(true);
        mModelRow.chevron.setVisibility(View.VISIBLE);
        mModelRow.title.setText(UiText.MODEL.get());
        ModelDownloadManager.Snapshot activeDl = mDownloadManager != null
                ? mDownloadManager.getActiveSnapshot()
                : null;
        if (activeDl != null) {
            ModelCatalog.ModelSpec dlSpec = ModelCatalog.findById(activeDl.modelId);
            String name = dlSpec != null ? dlSpec.displayName : UiText.MODEL.get();
            mModelRow.statusDot.setVisibility(View.VISIBLE);
            mModelRow.statusDot.setColor(mPalette.accent);
            mModelRow.value.setVisibility(View.VISIBLE);
            mModelRow.value.setTextColor(mPalette.accent);
            if (activeDl.state == ModelDownloadManager.State.VERIFYING) {
                mModelRow.value.setText(UiText.VERIFYING.get());
                mModelRow.summary.setText(tr("正在校验 ", "Verifying ") + name);
            } else if (activeDl.state == ModelDownloadManager.State.FETCHING_META) {
                mModelRow.value.setText(tr("准备中", "Preparing"));
                mModelRow.summary.setText(tr("正在准备下载 ", "Preparing to download ") + name);
            } else {
                mModelRow.value.setText(activeDl.progressPercent() + "%");
                String speed = ModelCatalog.formatSpeed(activeDl.speedBytesPerSec);
                mModelRow.summary.setText(tr("正在下载 ", "Downloading ") + name + (speed.isEmpty() ? "" : UiText.inParentheses(speed)));
            }
            mModelRow.summary.setVisibility(View.VISIBLE);
            return;
        }

        String modelPath = mLastConfig != null
                ? mLastConfig.getString(Config.KEY_MODEL_PATH, Config.DEFAULT_MODEL_PATH)
                : Config.DEFAULT_MODEL_PATH;
        File dir = new File(modelPath);
        boolean ready = mLastConfig != null && mLastConfig.getBoolean(Config.KEY_MODEL_READY);
        ModelCatalog.ModelSpec matched = ModelCatalog.findByPath(this, modelPath);

        mModelRow.statusDot.setVisibility(View.VISIBLE);
        mModelRow.value.setVisibility(View.VISIBLE);
        mModelRow.summary.setVisibility(View.VISIBLE);

        if (ready) {
            String displayName = matched != null ? matched.displayName : dir.getName();
            mModelRow.statusDot.setColor(mPalette.statusReady);
            mModelRow.value.setTextColor(mPalette.textSecondary);
            mModelRow.value.setText(displayName);
            mModelRow.summary.setText(mActiveSize != null && modelPath.equals(mActiveSize.path())
                    ? tr("已就绪，占用 ", "Ready · ") + ModelCatalog.formatBytes(mActiveSize.bytes()) : tr("已就绪", "Ready"));
        } else {
            mModelRow.statusDot.setColor(mPalette.statusWarn);
            mModelRow.value.setTextColor(mPalette.accent);
            mModelRow.value.setText(tr("去下载", "Download"));
            mModelRow.summary.setText(tr("未下载模型，下载后启用端侧 AI 识别与摘要。",
                    "Download a model to enable on-device classification and summaries."));
        }
    }

    private String resolvePageTitle(Intent intent) {
        if (isFromSystemSettings(intent)) {
            return tr("端侧AI通知总结", "LocalAiNotif");
        }
        return HyperSettingsUi.resolveAppTitle(this);
    }

    private static boolean isFromSystemSettings(Intent intent) {
        return intent != null && intent.getBooleanExtra(Config.EXTRA_FROM_SYSTEM_SETTINGS, false);
    }

    private String resolveVersionDisplay() {
        try {
            PackageInfo info = getPackageManager().getPackageInfo(getPackageName(), 0);
            if (info.versionName != null && !info.versionName.isEmpty()) {
                return "v" + info.versionName;
            }
        } catch (PackageManager.NameNotFoundException ignored) {
        }
        return "v" + Config.MODULE_VERSION_NAME;
    }

    private int dp(float value) {
        return HyperSettingsUi.dp(this, value);
    }
}
