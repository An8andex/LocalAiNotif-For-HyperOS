package io.github.an8andex.hyperdigest;

import android.app.Activity;
import android.app.Dialog;
import android.content.ActivityNotFoundException;
import android.content.BroadcastReceiver;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.graphics.Canvas;
import android.graphics.Outline;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.style.BackgroundColorSpan;
import android.text.style.ForegroundColorSpan;
import android.text.style.RelativeSizeSpan;
import android.text.style.TypefaceSpan;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.HapticFeedbackConstants;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewOutlineProvider;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONException;

import java.io.File;
import java.io.IOException;
import java.lang.reflect.Method;
import java.util.List;

/**
 * HyperOS-styled About page:
 * centered brand hero header, entry visibility controls (System Settings entry &
 * Hide Launcher Icon with anti-lockout bottom-sheet confirmations), project metadata
 * (author, GPL-3.0 sheet, GitHub repo, Releases check), and dual-track LSPosed
 * runtime environment / diagnostics card.
 */
public final class AboutActivity extends Activity {
    private static final String REPO_URL = ReleaseUpdate.REPO_URL;
    private static final String RELEASES_URL = REPO_URL + "/releases";
    private static final String LICENSE_URL = REPO_URL + "/blob/main/LICENSE";
    private static final String DEVELOPER_NAME = "酥鱼 (InternetBugs) · An8andex";
    private static final long HOOK_PROBE_TIMEOUT_MS = 750L;
    private static final int REQUEST_CODE_SAVE_LOG_AS = 1042;
    private static final String STATE_PENDING_LOG_PATH = "state_pending_log_path";
    private static final String DEFAULT_EXPORT_LOG_SUMMARY =
            "汇总诊断信息与各进程运行日志，自动隐藏通知标题。";

    private final Handler mMainHandler = new Handler(Looper.getMainLooper());
    private HyperSettingsUi.Palette mPalette;

    private HyperSettingsUi.SwitchRowParts mSystemEntryRow;
    private HyperSettingsUi.SwitchRowParts mHideIconRow;
    private HyperSettingsUi.NavRowParts mUpdateRow;
    private HyperSettingsUi.NavRowParts mModuleStatusRow;
    private HyperSettingsUi.NavRowParts mDeviceRow;
    private HyperSettingsUi.NavRowParts mModelStatusRow;
    private HyperSettingsUi.NavRowParts mExportLogRow;

    private boolean mShowInSystemSettings = Config.DEFAULT_SHOW_IN_SYSTEM_SETTINGS;
    private boolean mSystemEntryBusy;
    private boolean mLogExportBusy;
    private boolean mSystemHookActive;
    private int mSystemHookVersionCode;
    private String mSystemHookFramework = "";
    private boolean mHookProbePending;
    private Bundle mLastConfig;
    private ModelCatalog.ActiveSize mActiveSize;
    private Dialog mUpdateDialog;
    private Dialog mExportDialog;
    private String mPendingSaveLogPath;

    private boolean mReceiversRegistered;
    private final Runnable mHookProbeTimeout = () -> {
        if (isFinishing() || isDestroyed()) return;
        mHookProbePending = false;
        refreshConfigAndProbe(false);
    };

    private final BroadcastReceiver mStateReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            if (isFinishing() || isDestroyed()) return;
            String action = intent != null ? intent.getAction() : null;
            if (Config.ACTION_HOOK_STATE_CHANGED.equals(action)) {
                mMainHandler.removeCallbacks(mHookProbeTimeout);
                mHookProbePending = false;
                refreshConfigAndProbe(false);
            } else if (Config.ACTION_ENGINE_STATE_CHANGED.equals(action)) {
                refreshConfigAndProbe(false);
            }
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        boolean isDark = HyperSettingsUi.applyTheme(this);
        super.onCreate(savedInstanceState);
        DiagnosticLog.initProcess("app");
        DiagnosticLog.enableFileSink(this, "app.log");
        if (savedInstanceState != null) {
            mPendingSaveLogPath = savedInstanceState.getString(STATE_PENDING_LOG_PATH);
        }

        mPalette = HyperSettingsUi.Palette.of(isDark);
        HyperSettingsUi.configureEdgeToEdge(this, mPalette);

        setContentView(buildContentView());
        renderLauncherIconState(false);
        renderModuleStatus();
        renderDeviceInfo();
        renderModelStatus();
        refreshConfigAndProbe(true);
    }

    @Override
    protected void onStart() {
        super.onStart();
        if (!mReceiversRegistered) {
            IntentFilter filter = new IntentFilter();
            filter.addAction(Config.ACTION_HOOK_STATE_CHANGED);
            filter.addAction(Config.ACTION_ENGINE_STATE_CHANGED);
            registerReceiver(mStateReceiver, filter, Context.RECEIVER_NOT_EXPORTED);
            mReceiversRegistered = true;
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        renderLauncherIconState(false);
        refreshConfigAndProbe(true);
    }

    @Override
    protected void onStop() {
        mMainHandler.removeCallbacks(mHookProbeTimeout);
        if (mReceiversRegistered) {
            unregisterReceiver(mStateReceiver);
            mReceiversRegistered = false;
        }
        super.onStop();
    }

    @Override
    protected void onSaveInstanceState(Bundle outState) {
        super.onSaveInstanceState(outState);
        if (mPendingSaveLogPath != null) {
            outState.putString(STATE_PENDING_LOG_PATH, mPendingSaveLogPath);
        }
    }

    @Override
    @SuppressWarnings("deprecation")
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode != REQUEST_CODE_SAVE_LOG_AS || resultCode != RESULT_OK
                || data == null || data.getData() == null) {
            return;
        }
        String cachedPath = mPendingSaveLogPath;
        if (cachedPath == null || cachedPath.isEmpty()) {
            Toast.makeText(this, "日志缓存已失效，请重新导出", Toast.LENGTH_SHORT).show();
            return;
        }
        Uri destination = data.getData();
        File source = new File(cachedPath);
        setExportLogStatus("正在保存日志…", "保存中…", true);
        new Thread(() -> {
            try {
                LogExporter.copyToUri(getApplicationContext(), source, destination);
                runOnUiThread(() -> {
                    if (isFinishing() || isDestroyed()) return;
                    setExportLogStatus("日志已保存到选定位置。", "导出", false);
                    Toast.makeText(this, "已保存运行日志", Toast.LENGTH_SHORT).show();
                });
            } catch (IOException | RuntimeException e) {
                DiagnosticLog.w("LocalAiNotif", "Failed to save log via SAF", e);
                runOnUiThread(() -> {
                    if (isFinishing() || isDestroyed()) return;
                    setExportLogStatus("保存失败，点按重试。", "导出", false);
                    Toast.makeText(this, "保存日志失败", Toast.LENGTH_SHORT).show();
                });
            }
        }, "LocalAiNotif-save-log-saf").start();
    }

    @Override
    protected void onDestroy() {
        if (mUpdateDialog != null && mUpdateDialog.isShowing()) {
            mUpdateDialog.dismiss();
        }
        mUpdateDialog = null;
        if (mExportDialog != null && mExportDialog.isShowing()) {
            mExportDialog.dismiss();
        }
        mExportDialog = null;
        super.onDestroy();
    }

    private View buildContentView() {
        HyperSettingsUi.PageShell shell = HyperSettingsUi.buildPageShell(
                this, mPalette, "关于", true);
        // Use HyperOS classic centered hero header at top; collapsed sticky "关于" fades in on scroll.
        shell.largeTitle.setVisibility(View.GONE);
        LinearLayout content = shell.content;

        content.addView(buildHeroHeader());

        // Group 1: 入口设置
        content.addView(HyperSettingsUi.createSmallTitle(this, mPalette, "入口设置", 8));
        LinearLayout entryCard = HyperSettingsUi.createGroupCard(this, mPalette, 0);

        mSystemEntryRow = HyperSettingsUi.createSwitchRow(
                this,
                mPalette,
                "在系统设置中显示入口",
                "在系统「通知与状态栏」的「小米超级岛」下方显示入口。",
                mShowInSystemSettings,
                true,
                false);
        mSystemEntryRow.row.setOnClickListener(this::onSystemEntryClicked);
        entryCard.addView(mSystemEntryRow.row);
        entryCard.addView(HyperSettingsUi.createInsetDivider(this, mPalette));

        boolean iconHidden = isLauncherIconHidden();
        mHideIconRow = HyperSettingsUi.createSwitchRow(
                this,
                mPalette,
                "隐藏桌面图标",
                buildHideIconSubtitle(mShowInSystemSettings),
                iconHidden,
                false,
                true);
        mHideIconRow.row.setOnClickListener(this::onHideIconClicked);
        entryCard.addView(mHideIconRow.row);
        content.addView(entryCard);

        // Group 2: 项目信息
        content.addView(HyperSettingsUi.createSmallTitle(this, mPalette, "项目信息", 20));
        LinearLayout projectCard = HyperSettingsUi.createGroupCard(this, mPalette, 0);

        HyperSettingsUi.NavRowParts devRow = HyperSettingsUi.createNavRow(
                this, mPalette, "开发者", null, DEVELOPER_NAME, false, true, false);
        makeStaticInfoRow(devRow);
        projectCard.addView(devRow.row);
        projectCard.addView(HyperSettingsUi.createInsetDivider(this, mPalette));

        HyperSettingsUi.NavRowParts licenseRow = HyperSettingsUi.createNavRow(
                this, mPalette, "开源协议", null, "GPL-3.0", false, false, false);
        licenseRow.row.setOnClickListener(v -> showLicenseBottomSheet());
        projectCard.addView(licenseRow.row);
        projectCard.addView(HyperSettingsUi.createInsetDivider(this, mPalette));

        HyperSettingsUi.NavRowParts repoRow = HyperSettingsUi.createNavRow(
                this, mPalette, "GitHub 仓库", null, null, false, false, false);
        HyperSettingsUi.setWrappingPathValue(this, repoRow, "An8andex/LocalAiNotif-For-HyperOS");
        repoRow.row.setOnClickListener(v -> openExternalUrl(REPO_URL));
        projectCard.addView(repoRow.row);
        projectCard.addView(HyperSettingsUi.createInsetDivider(this, mPalette));

        mUpdateRow = HyperSettingsUi.createNavRow(
                this, mPalette, "检查更新", "检查是否有新的正式版。", null, false, false, true);
        mUpdateRow.summary.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        mUpdateRow.row.setOnClickListener(view -> checkForUpdate());
        projectCard.addView(mUpdateRow.row);
        content.addView(projectCard);

        // Group 3: 运行环境
        content.addView(HyperSettingsUi.createSmallTitle(this, mPalette, "运行环境", 20));
        LinearLayout envCard = HyperSettingsUi.createGroupCard(this, mPalette, 0);

        mModuleStatusRow = HyperSettingsUi.createNavRow(
                this, mPalette, "LSPosed 模块状态", "正在检测模块激活状态…", "检测中", true, true, false);
        mModuleStatusRow.chevron.setVisibility(View.GONE);
        LinearLayout.LayoutParams statusValLp =
                (LinearLayout.LayoutParams) mModuleStatusRow.value.getLayoutParams();
        if (statusValLp != null) {
            statusValLp.setMarginEnd(0);
            mModuleStatusRow.value.setLayoutParams(statusValLp);
        }
        mModuleStatusRow.row.setOnClickListener(v -> {
            v.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
            refreshConfigAndProbe(true);
            Toast.makeText(this, "正在重新检测模块状态…", Toast.LENGTH_SHORT).show();
        });
        envCard.addView(mModuleStatusRow.row);
        envCard.addView(HyperSettingsUi.createInsetDivider(this, mPalette));

        mDeviceRow = HyperSettingsUi.createNavRow(
                this, mPalette, "设备与系统", "", null, false, false, false);
        makeStaticInfoRow(mDeviceRow);
        envCard.addView(mDeviceRow.row);
        envCard.addView(HyperSettingsUi.createInsetDivider(this, mPalette));

        mModelStatusRow = HyperSettingsUi.createNavRow(
                this, mPalette, "当前模型与引擎", "正在检测模型状态…", "检测中", true, false, false);
        makeStaticInfoRow(mModelStatusRow);
        envCard.addView(mModelStatusRow.row);
        envCard.addView(HyperSettingsUi.createInsetDivider(this, mPalette));

        HyperSettingsUi.NavRowParts copyDiagRow = HyperSettingsUi.createNavRow(
                this, mPalette, "复制诊断信息", "汇总版本、模块状态、系统与模型信息，便于反馈问题。",
                "复制", false, false, false);
        copyDiagRow.value.setTextColor(mPalette.accent);
        copyDiagRow.row.setOnClickListener(v -> {
            v.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
            copyToClipboard("HyperDigest 诊断信息", buildDiagnosticsText(), "已复制诊断信息");
        });
        envCard.addView(copyDiagRow.row);
        envCard.addView(HyperSettingsUi.createInsetDivider(this, mPalette));

        mExportLogRow = HyperSettingsUi.createNavRow(
                this, mPalette, "导出日志", DEFAULT_EXPORT_LOG_SUMMARY,
                "导出", false, false, true);
        mExportLogRow.value.setTextColor(mPalette.accent);
        mExportLogRow.summary.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        mExportLogRow.row.setOnClickListener(v -> onExportLogClicked());
        envCard.addView(mExportLogRow.row);
        content.addView(envCard);

        // Footer: Privacy & offline commitment
        content.addView(HyperSettingsUi.createFooter(
                this,
                mPalette,
                "所有通知分类与摘要均在设备本地通过端侧模型完成，不上传任何隐私数据，无需云端 API。"));

        return shell.root;
    }

    private View buildHeroHeader() {
        LinearLayout hero = new LinearLayout(this);
        hero.setOrientation(LinearLayout.VERTICAL);
        hero.setGravity(Gravity.CENTER_HORIZONTAL);
        LinearLayout.LayoutParams heroLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        heroLp.setMargins(dp(28), dp(68), dp(28), dp(20));
        hero.setLayoutParams(heroLp);

        Drawable appIcon = null;
        try {
            appIcon = getApplicationInfo().loadIcon(getPackageManager());
        } catch (RuntimeException ignored) {
        }
        SquircleIconView iconView = new SquircleIconView(this, appIcon, dpF(16f));
        LinearLayout.LayoutParams iconLp = new LinearLayout.LayoutParams(dp(72), dp(72));
        hero.addView(iconView, iconLp);

        TextView appTitle = HyperSettingsUi.createLabel(this, HyperSettingsUi.resolveAppTitle(this),
                21f, 500, mPalette.textPrimary);
        appTitle.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams titleLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        titleLp.topMargin = dp(14);
        hero.addView(appTitle, titleLp);

        String versionPillText = resolveFullVersionLabel();
        TextView versionPill = new TextView(this);
        versionPill.setText(versionPillText);
        versionPill.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
        versionPill.setTypeface(HyperSettingsUi.typeface(500));
        versionPill.setIncludeFontPadding(false);
        versionPill.setPadding(dp(11), dp(4.5f), dp(11), dp(4.5f));
        versionPill.setClickable(true);
        versionPill.setFocusable(true);
        HyperSettingsUi.applyCapsuleStyle(
                this, mPalette, versionPill, HyperSettingsUi.CapsuleStyle.SOFT_BLUE, 12f);
        versionPill.setOnClickListener(v -> {
            v.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
            copyToClipboard("应用版本", HyperSettingsUi.resolveAppTitle(this) + " " + versionPillText, "已复制版本信息");
        });
        LinearLayout.LayoutParams pillLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        pillLp.topMargin = dp(8);
        hero.addView(versionPill, pillLp);

        TextView tagline = HyperSettingsUi.createText(this, "本地端侧与云端大模型驱动的 HyperOS 智能通知模块",
                13.5f, 400, mPalette.textSecondary);
        tagline.setGravity(Gravity.CENTER);
        tagline.setLineSpacing(dp(3), 1.0f);
        hero.addView(tagline, HyperSettingsUi.fullWidthParams(dp(10)));

        return hero;
    }

    private void onSystemEntryClicked(View view) {
        if (mSystemEntryBusy) return;
        boolean target = !mSystemEntryRow.toggle.isChecked();
        if (!target && isLauncherIconHidden()) {
            HyperSettingsUi.showConfirmDialog(
                    this,
                    mPalette,
                    "关闭系统设置入口",
                    "当前已隐藏桌面图标。关闭系统设置入口后，后续仅能从「LSPosed 管理器」重新打开本应用。",
                    "仍要关闭",
                    true,
                    () -> commitSystemEntryToggle(false));
            return;
        }
        view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
        commitSystemEntryToggle(target);
    }

    private void commitSystemEntryToggle(boolean target) {
        mSystemEntryBusy = true;
        if (mSystemEntryRow != null) {
            mSystemEntryRow.row.setClickable(false);
            mSystemEntryRow.toggle.setChecked(target, true);
        }
        Bundle input = new Bundle();
        input.putBoolean(Config.KEY_SHOW_IN_SYSTEM_SETTINGS, target);
        HyperSettingsUi.saveConfigAsync(this, null, "LocalAiNotif-save-system-entry", input,
                finalResult -> {
                    mSystemEntryBusy = false;
                    if (mSystemEntryRow != null) mSystemEntryRow.row.setClickable(true);
                    applyConfigBundle(finalResult, true);
                },
                () -> {
                    mSystemEntryBusy = false;
                    if (mSystemEntryRow != null) {
                        mSystemEntryRow.row.setClickable(true);
                        mSystemEntryRow.toggle.setChecked(!target, true);
                    }
                },
                "无法保存入口设置");
    }

    private void onHideIconClicked(View view) {
        boolean currentlyHidden = isLauncherIconHidden();
        if (!currentlyHidden) {
            String message = mShowInSystemSettings
                    ? "隐藏后桌面将不再显示应用图标，你仍可从「系统设置 › 通知与状态栏 › 端侧AI通知总结」或「LSPosed 管理器」重新打开。"
                    : "当前未开启系统设置入口。隐藏桌面图标后，你仅能从「LSPosed 管理器」重新打开本应用。";
            HyperSettingsUi.showConfirmDialog(
                    this,
                    mPalette,
                    "隐藏桌面图标",
                    message,
                    "确认隐藏",
                    !mShowInSystemSettings,
                    () -> applyLauncherIconHidden(true));
        } else {
            view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
            applyLauncherIconHidden(false);
        }
    }

    private void applyLauncherIconHidden(boolean hidden) {
        try {
            PackageManager pm = getPackageManager();
            ComponentName alias = new ComponentName(this, Config.LAUNCHER_ALIAS_CLASS);
            pm.setComponentEnabledSetting(
                    alias,
                    hidden
                            ? PackageManager.COMPONENT_ENABLED_STATE_DISABLED
                            : PackageManager.COMPONENT_ENABLED_STATE_ENABLED,
                    PackageManager.DONT_KILL_APP);
            renderLauncherIconState(true);
            Toast.makeText(this, hidden ? "已隐藏桌面图标" : "已恢复桌面图标", Toast.LENGTH_SHORT).show();
        } catch (RuntimeException e) {
            renderLauncherIconState(true);
            Toast.makeText(this, "切换桌面图标失败", Toast.LENGTH_SHORT).show();
        }
    }

    private boolean isLauncherIconHidden() {
        try {
            int state = getPackageManager().getComponentEnabledSetting(
                    new ComponentName(this, Config.LAUNCHER_ALIAS_CLASS));
            return state == PackageManager.COMPONENT_ENABLED_STATE_DISABLED;
        } catch (RuntimeException ignored) {
            return false;
        }
    }

    private void renderLauncherIconState(boolean animate) {
        if (mHideIconRow == null) return;
        mHideIconRow.toggle.setChecked(isLauncherIconHidden(), animate);
        mHideIconRow.summary.setText(buildHideIconSubtitle(mShowInSystemSettings));
    }

    private static String buildHideIconSubtitle(boolean systemEntryEnabled) {
        return systemEntryEnabled
                ? "隐藏桌面启动图标，可从「系统设置 › 通知与状态栏」或 LSPosed 管理器打开。"
                : "隐藏桌面启动图标，隐藏后可从「LSPosed 管理器」重新打开。";
    }

    private void refreshConfigAndProbe(boolean allowPing) {
        new Thread(() -> {
            Bundle config = HyperSettingsUi.callGetConfig(this);
            ModelCatalog.ActiveSize size = ModelCatalog.ActiveSize.read(config);
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()) return;
                if (config != null) {
                    mActiveSize = size;
                    applyConfigBundle(config, false);
                } else {
                    renderModuleStatus();
                    renderModelStatus();
                }
                if (allowPing && !isCurrentSystemHookVerified() && !mHookProbePending) {
                    triggerSystemHookProbe();
                }
            });
        }, "LocalAiNotif-about-load").start();
    }

    private void triggerSystemHookProbe() {
        mHookProbePending = true;
        renderModuleStatus();
        try {
            sendBroadcast(new Intent(Config.ACTION_PING_SYSTEM_HOOK).setPackage("android"));
        } catch (RuntimeException ignored) {
        }
        mMainHandler.removeCallbacks(mHookProbeTimeout);
        mMainHandler.postDelayed(mHookProbeTimeout, HOOK_PROBE_TIMEOUT_MS);
    }

    private void applyConfigBundle(Bundle config, boolean animate) {
        mLastConfig = config;
        mShowInSystemSettings = config.getBoolean(
                Config.KEY_SHOW_IN_SYSTEM_SETTINGS, Config.DEFAULT_SHOW_IN_SYSTEM_SETTINGS);
        mSystemHookActive = config.getBoolean(Config.KEY_SYSTEM_HOOK_ACTIVE, false);
        mSystemHookVersionCode = config.getInt(Config.KEY_SYSTEM_HOOK_VERSION_CODE, 0);
        String fw = config.getString(Config.KEY_SYSTEM_HOOK_FRAMEWORK);
        mSystemHookFramework = fw != null ? fw : "";
        if (isCurrentSystemHookVerified()) {
            mMainHandler.removeCallbacks(mHookProbeTimeout);
            mHookProbePending = false;
        }
        if (!mSystemEntryBusy && mSystemEntryRow != null) {
            mSystemEntryRow.toggle.setChecked(mShowInSystemSettings, animate);
        }
        if (mHideIconRow != null) {
            mHideIconRow.summary.setText(buildHideIconSubtitle(mShowInSystemSettings));
        }
        renderModuleStatus();
        renderModelStatus();
    }

    private boolean isCurrentSystemHookVerified() {
        return mSystemHookActive && mSystemHookVersionCode == resolveCurrentVersionCode();
    }

    private String resolveFrameworkDisplay() {
        if (ModuleStatus.isSelfHooked()) {
            return ModuleStatus.formatFrameworkSummary();
        }
        if (mSystemHookFramework != null && !mSystemHookFramework.isEmpty()) {
            return mSystemHookFramework;
        }
        return "LSPosed";
    }

    private void renderModuleStatus() {
        if (mModuleStatusRow == null) return;
        boolean selfHooked = ModuleStatus.isSelfHooked();
        boolean currentSystemVerified = isCurrentSystemHookVerified();
        mModuleStatusRow.statusDot.setVisibility(View.VISIBLE);
        mModuleStatusRow.value.setVisibility(View.VISIBLE);
        mModuleStatusRow.summary.setVisibility(View.VISIBLE);

        if (currentSystemVerified) {
            mModuleStatusRow.statusDot.setColor(mPalette.statusReady);
            mModuleStatusRow.value.setTextColor(mPalette.statusReady);
            mModuleStatusRow.value.setText("已激活");
            mModuleStatusRow.summary.setText(resolveFrameworkDisplay() + " · 系统 Hook 运行中");
        } else if (mHookProbePending) {
            mModuleStatusRow.statusDot.setColor(mPalette.accent);
            mModuleStatusRow.value.setTextColor(mPalette.accent);
            mModuleStatusRow.value.setText("检测中");
            mModuleStatusRow.summary.setText("正在探测 LSPosed 与系统服务 Hook 状态…");
        } else if (mSystemHookActive) {
            mModuleStatusRow.statusDot.setColor(mPalette.statusWarn);
            mModuleStatusRow.value.setTextColor(mPalette.statusWarn);
            mModuleStatusRow.value.setText("需软重启");
            mModuleStatusRow.summary.setText("旧版系统 Hook 运行中，更新模块后请软重启使新版生效。");
        } else if (selfHooked) {
            mModuleStatusRow.statusDot.setColor(mPalette.statusWarn);
            mModuleStatusRow.value.setTextColor(mPalette.statusWarn);
            mModuleStatusRow.value.setText("需软重启");
            mModuleStatusRow.summary.setText(
                    ModuleStatus.formatFrameworkSummary() + " 已注入本应用，但系统服务尚未加载，请软重启设备。");
        } else {
            mModuleStatusRow.statusDot.setColor(mPalette.danger);
            mModuleStatusRow.value.setTextColor(mPalette.danger);
            mModuleStatusRow.value.setText("未激活");
            mModuleStatusRow.summary.setText("未检测到模块生效，请在 LSPosed 管理器中启用并软重启设备。");
        }
    }

    private void renderDeviceInfo() {
        if (mDeviceRow == null) return;
        mDeviceRow.summary.setText(buildDeviceSummary());
        mDeviceRow.summary.setVisibility(View.VISIBLE);
    }

    private void renderModelStatus() {
        if (mModelStatusRow == null) return;
        String modelPath = mLastConfig != null
                ? mLastConfig.getString(Config.KEY_MODEL_PATH, Config.DEFAULT_MODEL_PATH)
                : Config.DEFAULT_MODEL_PATH;
        File dir = new File(modelPath);
        boolean ready = mLastConfig != null && mLastConfig.getBoolean(Config.KEY_MODEL_READY);
        boolean loaded = mLastConfig != null && mLastConfig.getBoolean(Config.KEY_ENGINE_LOADED, false);
        boolean loading = mLastConfig != null && mLastConfig.getBoolean(Config.KEY_ENGINE_LOADING, false);
        ModelCatalog.ModelSpec matched = ModelCatalog.findByPath(this, modelPath);

        mModelStatusRow.statusDot.setVisibility(View.VISIBLE);
        mModelStatusRow.value.setVisibility(View.VISIBLE);
        mModelStatusRow.summary.setVisibility(View.VISIBLE);

        if (mLastConfig != null && Config.isMimoBackend(mLastConfig.getString(Config.KEY_INFERENCE_ENGINE))) {
            String status = mLastConfig.getString(MiMoProtocol.KEY_MODEL_STATUS, MiMoProtocol.DISCONNECTED);
            mModelStatusRow.statusDot.setColor(ready ? mPalette.statusReady : mPalette.statusWarn);
            mModelStatusRow.value.setTextColor(ready ? mPalette.textSecondary : mPalette.statusWarn);
            mModelStatusRow.value.setText(MiMoProtocol.modelLabel(status));
            mModelStatusRow.summary.setText(MiMoProtocol.modelDescription(status));
            return;
        }

        if (ready) {
            String displayName = matched != null ? matched.displayName : dir.getName();
            String activeBackend = mLastConfig != null
                    ? mLastConfig.getString(Config.KEY_ACTIVE_BACKEND, "")
                    : "";
            int hexArch = mLastConfig != null ? mLastConfig.getInt(Config.KEY_HEXAGON_ARCH, 0) : 0;
            String activeLabel = Config.formatActiveBackendLabel(activeBackend, hexArch);
            String engineState = loading
                    ? "正在加载"
                    : (loaded
                            ? ("引擎已加载" + (activeLabel.isEmpty() ? "" : " · " + activeLabel))
                            : "引擎待机");
            mModelStatusRow.statusDot.setColor(mPalette.statusReady);
            mModelStatusRow.value.setTextColor(mPalette.textSecondary);
            mModelStatusRow.value.setText(displayName);
            String size = mActiveSize != null && modelPath.equals(mActiveSize.path())
                    ? "（" + ModelCatalog.formatBytes(mActiveSize.bytes()) + "）" : "";
            mModelStatusRow.summary.setText("已就绪" + size + " · " + engineState);
        } else {
            mModelStatusRow.statusDot.setColor(mPalette.statusWarn);
            mModelStatusRow.value.setTextColor(mPalette.statusWarn);
            mModelStatusRow.value.setText("未下载");
            mModelStatusRow.summary.setText("尚未下载或配置本地端侧模型。");
        }
    }

    private void showLicenseBottomSheet() {
        HyperSettingsUi.showMessageSheet(this, mPalette, "GNU GPL v3.0 开源协议",
                "HyperDigest 依据 GNU General Public License v3.0 发布。\n\n"
                        + "• 你可以自由使用、学习、修改与再分发本项目源代码。\n"
                        + "• 基于本项目的修改或衍生作品须同样以 GPL-3.0 协议开放源码，并保留原作者版权与协议声明。\n"
                        + "• 本软件按「现状」提供，不附带任何明示或暗示的担保。",
                false, "关闭", "在 GitHub 查看全文", HyperSettingsUi.CapsuleStyle.PRIMARY_BLUE,
                () -> openExternalUrl(LICENSE_URL));
    }

    private LinearLayout createDetailSheet(String title, String badgeText) {
        TextView badge = HyperSettingsUi.createInlineBadge(this, mPalette, badgeText, true);
        badge.setSingleLine(true);
        return HyperSettingsUi.createDetailSheet(this, mPalette, title, badge);
    }

    private void addSheetHint(LinearLayout sheet, Dialog dialog, String text, int topDp,
            String linkText, int linkGapDp, Runnable action) {
        LinearLayout row = HyperSettingsUi.createCenteredRow(this);
        TextView hint = HyperSettingsUi.createText(this, text, 12.5f, 400, mPalette.textSecondary);
        hint.setLineSpacing(dp(2), 1.0f);
        row.addView(hint, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        if (linkText != null) {
            TextView link = HyperSettingsUi.createText(this, linkText, 12.5f, 500, mPalette.accent);
            link.setBackground(HyperSettingsUi.createPillDrawable(this, 0, mPalette.accentSoftBg, 8f, true));
            link.setPadding(dp(8), dp(6), dp(8), dp(6));
            link.setClickable(true);
            link.setFocusable(true);
            link.setOnClickListener(HyperSettingsUi.dismissAndRun(dialog, action));
            LinearLayout.LayoutParams linkLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            linkLp.setMarginStart(dp(linkGapDp));
            row.addView(link, linkLp);
        }
        sheet.addView(row, HyperSettingsUi.fullWidthParams(dp(topDp)));
    }

    private void checkForUpdate() {
        mUpdateRow.row.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
        setUpdateStatus("正在检查更新…", true);
        new Thread(() -> {
            try {
                PackageInfo info = getPackageManager().getPackageInfo(getPackageName(), 0);
                String installed = info.versionName != null ? info.versionName : Config.MODULE_VERSION_NAME;
                ReleaseUpdate update = ReleaseUpdate.check(installed);
                runOnUiThread(() -> {
                    if (isFinishing() || isDestroyed()) return;
                    if (update == null) {
                        setUpdateStatus("当前版本 v" + installed + " 无需更新。", false);
                        return;
                    }
                    setUpdateStatus("发现新版本 " + update.tag, false);
                    if (!hasWindowFocus()) return;
                    showUpdateDialog(update, installed);
                });
            } catch (IOException | JSONException | PackageManager.NameNotFoundException | RuntimeException failure) {
                runOnUiThread(() -> {
                    if (isFinishing() || isDestroyed()) return;
                    setUpdateStatus("检查失败，点按重试。", false);
                    if (hasWindowFocus()) showUpdateFallback("暂时无法获取版本信息，可前往发布页查看。", RELEASES_URL);
                });
            }
        }, "LocalAiNotif-check-update").start();
    }

    private void showUpdateDialog(ReleaseUpdate update, String installedVersion) {
        if (mUpdateDialog != null && mUpdateDialog.isShowing()) {
            mUpdateDialog.dismiss();
        }
        boolean downloadable = update.downloadUrl != null;
        String releaseUrl = REPO_URL + "/releases/tag/" + update.tag;
        List<ReleaseUpdate.NoteBlock> blocks = ReleaseUpdate.parseNotes(update.notes);

        Dialog dialog = HyperSettingsUi.createBottomSheetDialog(this);
        LinearLayout sheet = createDetailSheet("发现新版本", update.tag);
        TextView meta = HyperSettingsUi.createText(this, downloadable
                ? "当前版本 v" + installedVersion + " · 安装包 " + ModelCatalog.formatBytes(update.size)
                : "当前版本 v" + installedVersion + " · 暂未提供直链安装包",
                13.5f, 400, mPalette.textSecondary);
        meta.setLineSpacing(dp(2.5f), 1.0f);
        sheet.addView(meta, HyperSettingsUi.fullWidthParams(dp(8)));

        if (!blocks.isEmpty()) {
            FrameLayout notesCard = new FrameLayout(this);
            notesCard.setBackground(new HyperSettingsUi.SquircleDrawable(
                    mPalette.previewStageBg, dpF(14f), dpF(14f), mPalette.previewStageBorder, dpF(0.8f)));
            notesCard.setOutlineProvider(new ViewOutlineProvider() {
                @Override
                public void getOutline(View view, Outline outline) {
                    outline.setRoundRect(0, 0, view.getWidth(), view.getHeight(), dpF(14f));
                }
            });
            notesCard.setClipToOutline(true);

            int screenH = getResources().getDisplayMetrics().heightPixels;
            int maxNotesH = Math.max(dp(110), Math.min(dp(360), Math.round(screenH * 0.42f)));
            MaxHeightScrollView scroll = new MaxHeightScrollView(this, maxNotesH);
            scroll.setVerticalScrollBarEnabled(true);
            scroll.setScrollBarStyle(View.SCROLLBARS_INSIDE_OVERLAY);
            scroll.setVerticalFadingEdgeEnabled(true);
            scroll.setFadingEdgeLength(dp(16));
            scroll.setOverScrollMode(View.OVER_SCROLL_IF_CONTENT_SCROLLS);

            LinearLayout notesContent = new LinearLayout(this);
            notesContent.setOrientation(LinearLayout.VERTICAL);
            notesContent.setPadding(dp(14), dp(12), dp(14), dp(12));

            ReleaseUpdate.NoteBlockType prevType = null;
            if (blocks.get(0).type() != ReleaseUpdate.NoteBlockType.HEADING) {
                notesContent.addView(createNoteHeadingView("更新内容", 2, true));
                prevType = ReleaseUpdate.NoteBlockType.HEADING;
            }
            for (ReleaseUpdate.NoteBlock block : blocks) {
                addNoteBlockView(notesContent, block, prevType);
                prevType = block.type();
            }

            scroll.addView(notesContent, new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            notesCard.addView(scroll, new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

            sheet.addView(notesCard, HyperSettingsUi.fullWidthParams(dp(14)));
        } else {
            TextView emptyNotes = HyperSettingsUi.createText(this, downloadable
                    ? "此版本暂无更新说明。"
                    : "此版本暂未提供可下载的安装包，也暂无更新说明，可前往发布页查看。",
                    13.5f, 400, mPalette.textSecondary);
            emptyNotes.setLineSpacing(dp(3f), 1.0f);
            sheet.addView(emptyNotes, HyperSettingsUi.fullWidthParams(dp(12)));
        }

        if (downloadable || !blocks.isEmpty()) {
            addSheetHint(sheet, dialog, downloadable
                    ? "安装包将保存到系统「下载」文件夹。"
                    : "此版本暂未提供可下载的安装包，可前往发布页查看。",
                    8, downloadable ? "查看发布页" : null, 4, () -> openExternalUrl(releaseUrl));
        }

        sheet.addView(HyperSettingsUi.createSheetButtons(this, mPalette, dialog, "取消", null,
                downloadable ? "下载更新" : "查看发布页", HyperSettingsUi.CapsuleStyle.PRIMARY_BLUE,
                downloadable ? () -> downloadUpdate(update) : () -> openExternalUrl(releaseUrl)),
                HyperSettingsUi.fullWidthParams(dp(16)));

        dialog.setOnDismissListener(d -> {
            if (mUpdateDialog == dialog) {
                mUpdateDialog = null;
            }
        });
        mUpdateDialog = dialog;
        HyperSettingsUi.attachBottomSheetContent(this, dialog, sheet);
        dialog.show();
    }

    private TextView createNoteHeadingView(CharSequence text, int level, boolean first) {
        TextView view = HyperSettingsUi.createLabel(this, text, level <= 2 ? 14.5f : 13.5f,
                500, mPalette.textPrimary);
        view.setLineSpacing(dp(2.5f), 1.0f);
        LinearLayout.LayoutParams lp = HyperSettingsUi.fullWidthParams(first ? 0 : dp(14));
        lp.bottomMargin = dp(6);
        view.setLayoutParams(lp);
        return view;
    }

    private void addNoteBlockView(
            LinearLayout container,
            ReleaseUpdate.NoteBlock block,
            ReleaseUpdate.NoteBlockType prevType) {
        boolean first = container.getChildCount() == 0;
        switch (block.type()) {
            case HEADING -> container.addView(createNoteHeadingView(
                    formatNoteSpans(block.spans(), true), block.level(), first));
            case DIVIDER -> {
                View divider = new View(this);
                divider.setBackgroundColor(mPalette.divider);
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, Math.max(1, dp(0.5f)));
                lp.topMargin = dp(10);
                lp.bottomMargin = dp(10);
                container.addView(divider, lp);
            }
            case QUOTE -> {
                LinearLayout row = new LinearLayout(this);
                row.setOrientation(LinearLayout.HORIZONTAL);
                View bar = new View(this);
                bar.setBackground(new HyperSettingsUi.SquircleDrawable(
                        HyperSettingsUi.withAlpha(mPalette.accent, 0.55f), dpF(1.5f), dpF(1.5f), 0, 0f));
                LinearLayout.LayoutParams barLp = new LinearLayout.LayoutParams(
                        dp(2.5f), ViewGroup.LayoutParams.MATCH_PARENT);
                barLp.topMargin = dp(2);
                barLp.bottomMargin = dp(2);
                barLp.setMarginEnd(dp(10));
                row.addView(bar, barLp);

                TextView text = HyperSettingsUi.createText(this, formatNoteSpans(block.spans(), false),
                        13f, 400, mPalette.textSecondary);
                text.setLineSpacing(dp(3f), 1.0f);
                row.addView(text, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

                int gap = prevType == ReleaseUpdate.NoteBlockType.QUOTE ? dp(4) : dp(8);
                container.addView(row, HyperSettingsUi.fullWidthParams(first ? 0 : gap));
            }
            case BULLET -> {
                LinearLayout row = new LinearLayout(this);
                row.setOrientation(LinearLayout.HORIZONTAL);

                int level = block.level();
                float textSp = level == 0 ? 13.5f : 13f;
                int lineSpacingPx = dp(level == 0 ? 3.5f : 3f);

                String markerText = block.marker() != null
                        ? block.marker()
                        : (level == 0 ? "•" : "–");
                TextView marker = HyperSettingsUi.createText(this, markerText, textSp, 500,
                        level == 0 ? mPalette.textSecondary : mPalette.textTertiary);
                marker.setLineSpacing(lineSpacingPx, 1.0f);
                marker.setMinWidth(dp(block.marker() != null ? 18 : 12));
                LinearLayout.LayoutParams markerLp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                markerLp.setMarginEnd(dp(4));
                row.addView(marker, markerLp);

                TextView body = HyperSettingsUi.createText(this, formatNoteSpans(block.spans(), false),
                        textSp, 400, mPalette.textSecondary);
                body.setLineSpacing(lineSpacingPx, 1.0f);
                row.addView(body, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

                LinearLayout.LayoutParams rowLp = HyperSettingsUi.fullWidthParams(0);
                rowLp.setMarginStart(level == 0 ? 0 : (level == 1 ? dp(14) : dp(26)));
                if (!first && prevType != ReleaseUpdate.NoteBlockType.HEADING) {
                    rowLp.topMargin = level == 0 ? dp(7) : dp(4);
                }
                container.addView(row, rowLp);
            }
            case PARAGRAPH -> {
                TextView body = HyperSettingsUi.createText(this, formatNoteSpans(block.spans(), false),
                        13.5f, 400, mPalette.textSecondary);
                body.setLineSpacing(dp(3.5f), 1.0f);
                LinearLayout.LayoutParams lp = HyperSettingsUi.fullWidthParams(0);
                if (!first && prevType != ReleaseUpdate.NoteBlockType.HEADING) {
                    lp.topMargin = dp(8);
                }
                if (block.level() > 0) {
                    lp.setMarginStart(dp(8));
                }
                container.addView(body, lp);
            }
        }
    }

    private CharSequence formatNoteSpans(List<ReleaseUpdate.InlineSpan> spans, boolean isHeading) {
        SpannableStringBuilder sb = new SpannableStringBuilder();
        int codeBg = mPalette.dark ? 0x1AFFFFFF : 0x0E000000;
        for (ReleaseUpdate.InlineSpan span : spans) {
            String text = span.text();
            if (text.isEmpty()) continue;
            if (span.style() == ReleaseUpdate.InlineStyle.CODE && text.length() >= 16) {
                text = text.replace("/", "/\u200B").replace("\\", "\\\u200B");
            } else if (span.style() == ReleaseUpdate.InlineStyle.PLAIN
                    && (text.contains("https://") || text.contains("http://"))) {
                text = text.replace("/", "/\u200B");
            }
            int start = sb.length();
            sb.append(text);
            int end = sb.length();
            if (span.style() == ReleaseUpdate.InlineStyle.BOLD) {
                sb.setSpan(new TypefaceSpan(HyperSettingsUi.typeface(isHeading ? 600 : 500)),
                        start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                if (!isHeading) {
                    sb.setSpan(new ForegroundColorSpan(mPalette.textPrimary),
                            start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                }
            } else if (span.style() == ReleaseUpdate.InlineStyle.CODE) {
                sb.setSpan(new BackgroundColorSpan(codeBg), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                sb.setSpan(new ForegroundColorSpan(mPalette.textPrimary),
                        start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                sb.setSpan(new RelativeSizeSpan(0.94f), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                if (isAsciiPrintable(span.text())) {
                    sb.setSpan(new TypefaceSpan(Typeface.MONOSPACE),
                            start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                }
            }
        }
        return sb;
    }

    private static boolean isAsciiPrintable(String text) {
        for (int i = 0; i < text.length(); i++) {
            char ch = text.charAt(i);
            if (ch < 0x20 || ch > 0x7E) return false;
        }
        return !text.isEmpty();
    }

    private void downloadUpdate(ReleaseUpdate update) {
        setUpdateStatus("正在准备下载…", true);
        new Thread(() -> {
            try {
                ReleaseUpdate.DownloadState state = ReleaseUpdate.download(getApplicationContext(), update);
                String status = switch (state) {
                    case QUEUED -> "已开始下载 " + update.tag + "，可在系统「下载」中查看。";
                    case IN_PROGRESS -> "正在下载 " + update.tag + "，可在系统「下载」中查看。";
                    case ALREADY_DOWNLOADED -> "已下载 " + update.tag + "，可在系统「下载」中打开。";
                };
                runOnUiThread(() -> {
                    if (isFinishing() || isDestroyed()) return;
                    setUpdateStatus(status, false);
                });
            } catch (IOException | RuntimeException failure) {
                runOnUiThread(() -> {
                    if (isFinishing() || isDestroyed()) return;
                    setUpdateStatus("无法开始下载，点按重试。", false);
                    if (hasWindowFocus()) showUpdateFallback("系统下载服务不可用，可前往发布页下载。",
                            REPO_URL + "/releases/tag/" + update.tag);
                });
            }
        }, "LocalAiNotif-download-update").start();
    }

    private void setUpdateStatus(String text, boolean busy) {
        mUpdateRow.row.setEnabled(!busy);
        mUpdateRow.summary.setText(text);
    }

    private void showUpdateFallback(String message, String url) {
        HyperSettingsUi.showConfirmDialog(this, mPalette, "检查更新", message, "查看发布页", false,
                () -> openExternalUrl(url));
    }

    private void openExternalUrl(String url) {
        Intent intent = new Intent(Intent.ACTION_VIEW, Uri.parse(url));
        intent.addCategory(Intent.CATEGORY_BROWSABLE);
        try {
            startActivity(intent);
        } catch (ActivityNotFoundException e) {
            copyToClipboard("链接", url, "未找到浏览器，已复制链接");
        }
    }

    private void copyToClipboard(String label, String text, String toastMessage) {
        ClipboardManager cm = getSystemService(ClipboardManager.class);
        if (cm != null) {
            cm.setPrimaryClip(ClipData.newPlainText(label, text));
            Toast.makeText(this, toastMessage, Toast.LENGTH_SHORT).show();
        }
    }

    private void onExportLogClicked() {
        if (mLogExportBusy || mExportLogRow == null) return;
        mExportLogRow.row.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
        setExportLogStatus("正在汇总诊断信息与各进程运行日志…", "采集中…", true);
        String uiDiagnostics = buildDiagnosticsText();
        new Thread(() -> {
            try {
                LogExporter.ExportResult result =
                        LogExporter.collect(getApplicationContext(), uiDiagnostics);
                runOnUiThread(() -> {
                    if (isFinishing() || isDestroyed()) return;
                    mPendingSaveLogPath = result.file.getAbsolutePath();
                    setExportLogStatus(DEFAULT_EXPORT_LOG_SUMMARY, "导出", false);
                    showExportLogDialog(result);
                });
            } catch (IOException | RuntimeException e) {
                DiagnosticLog.e("LocalAiNotif", "Failed to collect diagnostic logs", e);
                runOnUiThread(() -> {
                    if (isFinishing() || isDestroyed()) return;
                    setExportLogStatus("采集失败，点按重试。", "导出", false);
                    Toast.makeText(this, "导出日志失败", Toast.LENGTH_SHORT).show();
                });
            }
        }, "LocalAiNotif-export-log").start();
    }

    private void setExportLogStatus(String summaryText, String valueText, boolean busy) {
        mLogExportBusy = busy;
        if (mExportLogRow == null) return;
        mExportLogRow.row.setEnabled(!busy);
        mExportLogRow.summary.setText(summaryText);
        mExportLogRow.value.setText(valueText);
    }

    private void showExportLogDialog(LogExporter.ExportResult result) {
        if (mExportDialog != null && mExportDialog.isShowing()) {
            mExportDialog.dismiss();
        }
        Dialog dialog = HyperSettingsUi.createBottomSheetDialog(this);
        LinearLayout sheet = createDetailSheet("导出运行日志", ModelCatalog.formatBytes(result.sizeBytes));
        TextView fileMeta = HyperSettingsUi.createText(this, null, 13f, 400, mPalette.textSecondary);
        fileMeta.setLineSpacing(dp(2.5f), 1.0f);
        HyperSettingsUi.setPathText(fileMeta, result.fileName);
        sheet.addView(fileMeta, HyperSettingsUi.fullWidthParams(dp(8)));

        LinearLayout summaryCard = HyperSettingsUi.createSheetInfoBox(this, mPalette);
        addExportSummaryRow(
                summaryCard,
                "诊断与配置状态",
                result.providerResponded ? "已包含" : "部分（引擎未响应）",
                result.providerResponded ? mPalette.statusReady : mPalette.statusWarn);

        boolean sysOk = addProcessReport(summaryCard, "系统服务 Hook", result.reportOf(LogExporter.PROC_SYSTEM_SERVER));
        boolean uiOk = addProcessReport(summaryCard, "系统界面 Hook", result.reportOf(LogExporter.PROC_SYSTEM_UI));

        String inferenceText = result.inferenceHistoryLines > 0
                ? ("历史 " + result.inferenceHistoryLines + " 行 · 实时 " + result.appLogcatLines + " 行")
                : ("实时 " + result.appLogcatLines + " 行");
        addExportSummaryRow(
                summaryCard,
                "推理与原生日志",
                inferenceText,
                (result.inferenceHistoryLines > 0 || result.appLogcatLines > 0)
                        ? mPalette.statusReady
                        : mPalette.textSecondary);

        if (result.crashLines > 0) {
            addExportSummaryRow(
                    summaryCard,
                    "崩溃日志",
                    "捕获 " + result.crashLines + " 行",
                    mPalette.danger);
        }
        LogExporter.ProcessReport settingsRep = result.reportOf(LogExporter.PROC_SETTINGS);
        LogExporter.ProcessReport miuiNotifRep = result.reportOf(LogExporter.PROC_MIUI_NOTIF);
        int extraEntries = (settingsRep != null && settingsRep.responded ? settingsRep.entryCount : 0)
                + (miuiNotifRep != null && miuiNotifRep.responded ? miuiNotifRep.entryCount : 0);
        if ((settingsRep != null && settingsRep.responded) || (miuiNotifRep != null && miuiNotifRep.responded)) {
            addExportSummaryRow(
                    summaryCard,
                    "其他系统 Hook",
                    "已采集 " + extraEntries + " 条",
                    mPalette.statusReady);
        }

        sheet.addView(summaryCard);
        addSheetHint(sheet, dialog, (!sysOk || !uiOk)
                ? "已隐藏通知标题。更新模块后软重启可采集完整 Hook 日志。"
                : "已自动隐藏通知标题，不含通知正文与摘要。",
                10, "另存为…", 6, () -> launchSaveLogAsPicker(result.fileName));
        sheet.addView(HyperSettingsUi.createSheetButtons(this, mPalette, dialog, "分享",
                () -> shareExportedLog(result), "保存到下载", HyperSettingsUi.CapsuleStyle.PRIMARY_BLUE,
                () -> saveExportedLogToDownloads(result)), HyperSettingsUi.fullWidthParams(dp(16)));

        dialog.setOnDismissListener(d -> {
            if (mExportDialog == dialog) {
                mExportDialog = null;
            }
        });
        mExportDialog = dialog;
        HyperSettingsUi.attachBottomSheetContent(this, dialog, sheet);
        dialog.show();
    }

    private boolean addProcessReport(LinearLayout container, String label, LogExporter.ProcessReport report) {
        boolean responded = report != null && report.responded;
        addExportSummaryRow(container, label, responded ? "已采集 " + report.entryCount + " 条" : "未响应",
                responded ? mPalette.statusReady : mPalette.statusWarn);
        return responded;
    }

    private void addExportSummaryRow(LinearLayout container, String labelText, String statusText, int statusColor) {
        LinearLayout row = HyperSettingsUi.createCenteredRow(this);

        TextView label = HyperSettingsUi.createLabel(this, labelText, 13.5f, 400, mPalette.textSecondary);
        row.addView(label, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        TextView status = HyperSettingsUi.createLabel(this, statusText, 13.5f, 500, statusColor);
        LinearLayout.LayoutParams statusLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        statusLp.setMarginStart(dp(12));
        row.addView(status, statusLp);

        container.addView(row, HyperSettingsUi.fullWidthParams(container.getChildCount() == 0 ? 0 : dp(9)));
    }

    private void saveExportedLogToDownloads(LogExporter.ExportResult result) {
        setExportLogStatus("正在保存到「下载」文件夹…", "保存中…", true);
        new Thread(() -> {
            try {
                String savedPath = LogExporter.saveToDownloads(
                        getApplicationContext(), result.file, result.fileName);
                runOnUiThread(() -> {
                    if (isFinishing() || isDestroyed()) return;
                    setExportLogStatus("已保存到 " + savedPath, "导出", false);
                    Toast.makeText(this, "已保存到「下载/LocalAiNotif」文件夹", Toast.LENGTH_LONG).show();
                });
            } catch (IOException | RuntimeException e) {
                DiagnosticLog.e("LocalAiNotif", "Failed to save log to Downloads", e);
                runOnUiThread(() -> {
                    if (isFinishing() || isDestroyed()) return;
                    setExportLogStatus("保存失败，点按重试。", "导出", false);
                    Toast.makeText(this, "保存到下载失败，可尝试「另存为」", Toast.LENGTH_SHORT).show();
                });
            }
        }, "LocalAiNotif-save-log-downloads").start();
    }

    private void shareExportedLog(LogExporter.ExportResult result) {
        try {
            startActivity(LogExporter.createShareIntent(result.file, result.fileName));
        } catch (RuntimeException e) {
            DiagnosticLog.w("LocalAiNotif", "Failed to share exported log", e);
            Toast.makeText(this, "无法打开分享菜单，请使用「保存到下载」", Toast.LENGTH_SHORT).show();
        }
    }

    @SuppressWarnings("deprecation")
    private void launchSaveLogAsPicker(String fileName) {
        Intent intent = new Intent(Intent.ACTION_CREATE_DOCUMENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.setType("text/plain");
        intent.putExtra(Intent.EXTRA_TITLE, fileName);
        try {
            startActivityForResult(intent, REQUEST_CODE_SAVE_LOG_AS);
        } catch (RuntimeException e) {
            DiagnosticLog.w("LocalAiNotif", "Failed to launch SAF create document picker", e);
            Toast.makeText(this, "系统未提供文件选择器，请使用「保存到下载」", Toast.LENGTH_SHORT).show();
        }
    }

    private String buildDiagnosticsText() {
        StringBuilder sb = new StringBuilder();
        sb.append("LocalAiNotif 诊断信息\n");
        sb.append("版本: ").append(resolveFullVersionLabel()).append('\n');
        sb.append("LSPosed 框架: ").append(resolveFrameworkDisplay()).append('\n');
        sb.append("LSPosed 自注入: ").append(ModuleStatus.isSelfHooked() ? "已注入" : "未注入").append('\n');
        sb.append("system_server Hook: ")
                .append(isCurrentSystemHookVerified()
                        ? "运行中 (code=" + mSystemHookVersionCode + ")"
                        : (mSystemHookActive ? "旧版运行中（需软重启）" : "未检测到"))
                .append('\n');
        sb.append("设备与系统: ").append(buildDeviceSummary()).append('\n');
        if (mModelStatusRow != null) {
            sb.append("模型与引擎: ")
                    .append(mModelStatusRow.value.getText())
                    .append(" / ")
                    .append(mModelStatusRow.summary.getText())
                    .append('\n');
        }
        sb.append("推理后端: ").append(buildBackendDiagnosticsSummary()).append('\n');
        sb.append("系统设置入口: ").append(mShowInSystemSettings ? "开启" : "关闭").append('\n');
        sb.append("隐藏桌面图标: ").append(isLauncherIconHidden() ? "开启" : "关闭");
        return sb.toString();
    }

    private String buildBackendDiagnosticsSummary() {
        if (mLastConfig == null) return "未知";
        String pref = Config.sanitizeInferenceBackend(
                mLastConfig.getString(Config.KEY_INFERENCE_BACKEND, Config.DEFAULT_INFERENCE_BACKEND));
        String active = mLastConfig.getString(Config.KEY_ACTIVE_BACKEND, "");
        int hexArch = mLastConfig.getInt(Config.KEY_HEXAGON_ARCH, 0);
        String fallback = mLastConfig.getString(Config.KEY_BACKEND_FALLBACK_REASON, "");
        String activeLabel = Config.formatActiveBackendLabel(active, hexArch);
        StringBuilder sb = new StringBuilder();
        sb.append("偏好=").append(Config.backendShortLabel(pref));
        sb.append(", 当前=").append(activeLabel.isEmpty() ? "未加载" : activeLabel);
        sb.append(", DSP=").append(hexArch > 0 ? String.format(java.util.Locale.ROOT, "v%02x", hexArch) : "无");
        if (fallback != null && !fallback.isEmpty()) {
            sb.append(" (").append(fallback).append(')');
        }
        return sb.toString();
    }

    private String buildDeviceSummary() {
        String market = getSystemProperty("ro.product.marketname");
        String device = !market.isEmpty() ? market : Build.MODEL;
        String osInc = getSystemProperty("ro.mi.os.version.incremental");
        String osName = getSystemProperty("ro.mi.os.version.name");
        String hyperOs = !osInc.isEmpty() ? osInc : osName;

        StringBuilder sb = new StringBuilder();
        if (device != null && !device.isEmpty()) {
            sb.append(device).append(" · ");
        }
        sb.append("Android ").append(Build.VERSION.RELEASE)
                .append(" (API ").append(Build.VERSION.SDK_INT).append(')');
        if (!hyperOs.isEmpty()) {
            sb.append(" · HyperOS ").append(hyperOs.startsWith("OS") ? hyperOs.substring(2) : hyperOs);
        }
        return sb.toString();
    }

    private static String getSystemProperty(String key) {
        try {
            Class<?> sp = Class.forName("android.os.SystemProperties");
            Method get = sp.getDeclaredMethod("get", String.class, String.class);
            Object val = get.invoke(null, key, "");
            return val != null ? val.toString().trim() : "";
        } catch (Throwable ignored) {
            return "";
        }
    }

    private int resolveCurrentVersionCode() {
        try {
            PackageInfo info = getPackageManager().getPackageInfo(getPackageName(), 0);
            return (int) info.getLongVersionCode();
        } catch (PackageManager.NameNotFoundException ignored) {
            return Config.MODULE_VERSION_CODE;
        }
    }

    private String resolveFullVersionLabel() {
        try {
            PackageInfo info = getPackageManager().getPackageInfo(getPackageName(), 0);
            String name = info.versionName != null ? info.versionName : Config.MODULE_VERSION_NAME;
            return "v" + name + " (" + info.getLongVersionCode() + ")";
        } catch (PackageManager.NameNotFoundException ignored) {
            return "v" + Config.MODULE_VERSION_NAME;
        }
    }

    private void makeStaticInfoRow(HyperSettingsUi.NavRowParts parts) {
        parts.chevron.setVisibility(View.GONE);
        parts.row.setClickable(false);
        parts.row.setFocusable(false);
        parts.row.setBackground(null);
        LinearLayout.LayoutParams lp = (LinearLayout.LayoutParams) parts.value.getLayoutParams();
        if (lp != null) {
            lp.setMarginEnd(0);
            parts.value.setLayoutParams(lp);
        }
    }

    private int dp(float value) {
        return HyperSettingsUi.dp(this, value);
    }

    private float dpF(float value) {
        return HyperSettingsUi.dpF(this, value);
    }

    private static final class SquircleIconView extends View {
        private final Drawable mDrawable;
        private final float mRadiusPx;
        private final Path mClipPath = new Path();
        private final RectF mBoundsF = new RectF();

        SquircleIconView(Context context, Drawable drawable, float radiusPx) {
            super(context);
            mDrawable = drawable != null ? drawable.mutate() : null;
            mRadiusPx = radiusPx;
            setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        }

        @Override
        protected void onSizeChanged(int w, int h, int oldw, int oldh) {
            super.onSizeChanged(w, h, oldw, oldh);
            mBoundsF.set(0f, 0f, w, h);
            HyperSettingsUi.buildSquirclePath(mBoundsF, mRadiusPx, mClipPath);
            if (mDrawable != null) {
                mDrawable.setBounds(0, 0, w, h);
            }
        }

        @Override
        protected void onDraw(Canvas canvas) {
            if (mDrawable == null || mClipPath.isEmpty()) return;
            int save = canvas.save();
            canvas.clipPath(mClipPath);
            mDrawable.draw(canvas);
            canvas.restoreToCount(save);
        }
    }

    private static final class MaxHeightScrollView extends ScrollView {
        private final int mMaxHeightPx;

        MaxHeightScrollView(Context context, int maxHeightPx) {
            super(context);
            mMaxHeightPx = maxHeightPx;
        }

        @Override
        protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
            int mode = MeasureSpec.getMode(heightMeasureSpec);
            int size = MeasureSpec.getSize(heightMeasureSpec);
            int maxHeight = mode == MeasureSpec.UNSPECIFIED ? mMaxHeightPx : Math.min(size, mMaxHeightPx);
            super.onMeasure(widthMeasureSpec, MeasureSpec.makeMeasureSpec(maxHeight, MeasureSpec.AT_MOST));
        }
    }
}
