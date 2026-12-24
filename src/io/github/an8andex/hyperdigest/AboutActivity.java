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
    private static final UiText DEVELOPER_NAME = Messages.DEVELOPER_NAME;
    private static final long HOOK_PROBE_TIMEOUT_MS = 750L;
    private static final int REQUEST_CODE_SAVE_LOG_AS = 1042;
    private static final String STATE_PENDING_LOG_PATH = "state_pending_log_path";

    private final Handler mMainHandler = new Handler(Looper.getMainLooper());
    private HyperSettingsUi.Palette mPalette;

    private HyperSettingsUi.SwitchRowParts mSystemEntryRow;
    private HyperSettingsUi.SwitchRowParts mHideIconRow;
    private HyperSettingsUi.NavRowParts mUpdateRow;
    private HyperSettingsUi.NavRowParts mUpdateChannelRow;
    private HyperSettingsUi.SwitchRowParts mAutoUpdateRow;
    private boolean mUpdateChannelBusy;
    private boolean mAutoUpdateBusy;
    private HyperSettingsUi.NavRowParts mModuleStatusRow;
    private HyperSettingsUi.NavRowParts mDeviceRow;
    private HyperSettingsUi.NavRowParts mModelStatusRow;
    private HyperSettingsUi.NavRowParts mDiagnosticsRow;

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
    private Dialog mDiagnosticsDialog;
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
            Toast.makeText(this, Messages.LOG_CACHE_EXPIRED.get(), Toast.LENGTH_SHORT).show();
            return;
        }
        Uri destination = data.getData();
        File source = new File(cachedPath);
        setExportLogStatus(Messages.SAVING_LOGS.get(), true);
        new Thread(() -> {
            try {
                LogExporter.copyToUri(getApplicationContext(), source, destination);
                runOnUiThread(() -> {
                    if (isFinishing() || isDestroyed()) return;
                    setExportLogStatus(Messages.LOGS_SAVED_TO_LOCATION.get(), false);
                    Toast.makeText(this, Messages.LOGS_SAVED.get(), Toast.LENGTH_SHORT).show();
                });
            } catch (IOException | RuntimeException e) {
                DiagnosticLog.w("LocalAiNotif", "Failed to save log via SAF", e);
                runOnUiThread(() -> {
                    if (isFinishing() || isDestroyed()) return;
                    setExportLogStatus(Messages.SAVE_FAILED_RETRY.get(), false);
                    Toast.makeText(this, Messages.SAVE_LOGS_FAILED.get(), Toast.LENGTH_SHORT).show();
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
        if (mDiagnosticsDialog != null && mDiagnosticsDialog.isShowing()) {
            mDiagnosticsDialog.dismiss();
        }
        mDiagnosticsDialog = null;
        super.onDestroy();
    }

    private View buildContentView() {
        HyperSettingsUi.PageShell shell = HyperSettingsUi.buildPageShell(
                this, mPalette, Messages.ABOUT.get(), true);
        // Use HyperOS classic centered hero header at top; collapsed sticky "关于" fades in on scroll.
        shell.largeTitle.setVisibility(View.GONE);
        LinearLayout content = shell.content;

        content.addView(buildHeroHeader());

        // Group 1: 入口设置
        content.addView(HyperSettingsUi.createSmallTitle(this, mPalette, Messages.APP_SHORTCUTS.get(), 8));
        LinearLayout entryCard = HyperSettingsUi.createGroupCard(this, mPalette, 0);

        mSystemEntryRow = HyperSettingsUi.createSwitchRow(
                this,
                mPalette,
                Messages.SHOW_IN_SETTINGS.get(),
                Messages.SHOW_IN_SETTINGS_HINT.get(),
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
                Messages.HIDE_LAUNCHER_ICON.get(),
                buildHideIconSubtitle(mShowInSystemSettings),
                iconHidden,
                false,
                true);
        mHideIconRow.row.setOnClickListener(this::onHideIconClicked);
        entryCard.addView(mHideIconRow.row);
        content.addView(entryCard);

        // Group 2: 项目信息
        content.addView(HyperSettingsUi.createSmallTitle(this, mPalette, Messages.PROJECT.get(), 20));
        LinearLayout projectCard = HyperSettingsUi.createGroupCard(this, mPalette, 0);

        HyperSettingsUi.NavRowParts devRow = HyperSettingsUi.createNavRow(
                this, mPalette, Messages.DEVELOPER.get(), null, DEVELOPER_NAME.get(), false, true, false);
        makeStaticInfoRow(devRow);
        projectCard.addView(devRow.row);
        projectCard.addView(HyperSettingsUi.createInsetDivider(this, mPalette));

        HyperSettingsUi.NavRowParts licenseRow = HyperSettingsUi.createNavRow(
                this, mPalette, Messages.LICENSE.get(), null, "GPL-3.0", false, false, false);
        licenseRow.row.setOnClickListener(v -> showLicenseBottomSheet());
        projectCard.addView(licenseRow.row);
        projectCard.addView(HyperSettingsUi.createInsetDivider(this, mPalette));

        HyperSettingsUi.NavRowParts repoRow = HyperSettingsUi.createNavRow(
                this, mPalette, Messages.GITHUB_REPOSITORY.get(), null, null, false, false, false);
        HyperSettingsUi.setWrappingPathValue(this, repoRow, "An8andex/LocalAiNotif-For-HyperOS");
        repoRow.row.setOnClickListener(v -> openExternalUrl(REPO_URL));
        projectCard.addView(repoRow.row);
        projectCard.addView(HyperSettingsUi.createInsetDivider(this, mPalette));

        mUpdateChannelRow = HyperSettingsUi.createDropdownRow(
                this, mPalette, Messages.UPDATE_CHANNEL.get(), Messages.UPDATE_CHANNEL_HINT.get(),
                channelLabel(Config.defaultUpdateChannel()), false, false);
        mUpdateChannelRow.row.setOnClickListener(v -> showUpdateChannelMenu());
        projectCard.addView(mUpdateChannelRow.row);
        projectCard.addView(HyperSettingsUi.createInsetDivider(this, mPalette));

        mAutoUpdateRow = HyperSettingsUi.createSwitchRow(
                this, mPalette, Messages.UPDATE_AUTO_CHECK.get(), Messages.UPDATE_AUTO_CHECK_HINT.get(),
                Config.DEFAULT_UPDATE_AUTO_CHECK, false, false);
        mAutoUpdateRow.row.setOnClickListener(v -> toggleAutoUpdate());
        projectCard.addView(mAutoUpdateRow.row);
        projectCard.addView(HyperSettingsUi.createInsetDivider(this, mPalette));

        mUpdateRow = HyperSettingsUi.createNavRow(
                this, mPalette, Messages.CHECK_UPDATES.get(), Messages.CHECK_UPDATES_HINT.get(), null, false, false, true);
        mUpdateRow.summary.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        mUpdateRow.row.setOnClickListener(view -> checkForUpdate());
        projectCard.addView(mUpdateRow.row);
        content.addView(projectCard);

        // Group 3: 运行环境
        content.addView(HyperSettingsUi.createSmallTitle(this, mPalette, Messages.SYSTEM_INFO.get(), 20));
        LinearLayout envCard = HyperSettingsUi.createGroupCard(this, mPalette, 0);

        mModuleStatusRow = HyperSettingsUi.createNavRow(
                this, mPalette, Messages.LSPOSED_STATUS.get(), Messages.CHECKING_MODULE.get(), Messages.CHECKING.get(), true, true, false);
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
            Toast.makeText(this, Messages.RECHECKING_MODULE.get(), Toast.LENGTH_SHORT).show();
        });
        envCard.addView(mModuleStatusRow.row);
        envCard.addView(HyperSettingsUi.createInsetDivider(this, mPalette));

        mDeviceRow = HyperSettingsUi.createNavRow(
                this, mPalette, Messages.DEVICE_SYSTEM.get(), "", null, false, false, false);
        makeStaticInfoRow(mDeviceRow);
        envCard.addView(mDeviceRow.row);
        envCard.addView(HyperSettingsUi.createInsetDivider(this, mPalette));

        mModelStatusRow = HyperSettingsUi.createNavRow(
                this, mPalette, Messages.MODEL_ENGINE.get(),
                Messages.CHECKING_MODEL.get(), Messages.CHECKING.get(), true, false, false);
        makeStaticInfoRow(mModelStatusRow);
        envCard.addView(mModelStatusRow.row);
        envCard.addView(HyperSettingsUi.createInsetDivider(this, mPalette));

        mDiagnosticsRow = HyperSettingsUi.createNavRow(
                this, mPalette, Messages.DIAGNOSTICS_AND_LOGS.get(), Messages.DIAGNOSTICS_HINT.get(),
                null, false, false, true);
        mDiagnosticsRow.summary.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        mDiagnosticsRow.row.setOnClickListener(this::showDiagnostics);
        envCard.addView(mDiagnosticsRow.row);
        content.addView(envCard);

        // Footer: Privacy & offline commitment
        content.addView(HyperSettingsUi.createFooter(
                this,
                mPalette,
                Messages.PRIVACY_HINT.get()));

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
            copyToClipboard(Messages.APP_VERSION.get(),
                    HyperSettingsUi.resolveAppTitle(this) + " " + versionPillText, Messages.VERSION_COPIED.get());
        });
        LinearLayout.LayoutParams pillLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        pillLp.topMargin = dp(8);
        hero.addView(versionPill, pillLp);

        TextView tagline = HyperSettingsUi.createText(this, Messages.ABOUT_TAGLINE.get(),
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
                    Messages.HIDE_SHORTCUT_TITLE.get(),
                    Messages.HIDE_SHORTCUT_WARNING.get(),
                    Messages.HIDE_SHORTCUT.get(),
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
                Messages.SAVE_SHORTCUT_FAILED.get());
    }

    private void onHideIconClicked(View view) {
        boolean currentlyHidden = isLauncherIconHidden();
        if (!currentlyHidden) {
            String message = mShowInSystemSettings
                    ? Messages.LAUNCHER_HIDDEN_HINT.get()
                    : Messages.HIDE_LAUNCHER_WARNING.get();
            HyperSettingsUi.showConfirmDialog(
                    this,
                    mPalette,
                    Messages.HIDE_LAUNCHER_ICON.get(),
                    message,
                    Messages.HIDE_ICON.get(),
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
            Toast.makeText(this, hidden ? Messages.ICON_HIDDEN.get() : Messages.ICON_RESTORED.get(), Toast.LENGTH_SHORT).show();
        } catch (RuntimeException e) {
            renderLauncherIconState(true);
            Toast.makeText(this, Messages.ICON_CHANGE_FAILED.get(), Toast.LENGTH_SHORT).show();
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
                ? Messages.OPEN_FROM_SETTINGS.get()
                : Messages.OPEN_FROM_LSPOSED.get();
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
        if (mUpdateChannelRow != null && !mUpdateChannelBusy) {
            mUpdateChannelRow.value.setText(channelLabel(currentUpdateChannel()));
        }
        if (mAutoUpdateRow != null && !mAutoUpdateBusy) {
            mAutoUpdateRow.toggle.setChecked(config.getBoolean(
                    Config.KEY_UPDATE_AUTO_CHECK, Config.DEFAULT_UPDATE_AUTO_CHECK), animate);
        }
        renderModuleStatus();
        renderModelStatus();
    }

    private String currentUpdateChannel() {
        if (mLastConfig == null) return Config.defaultUpdateChannel();
        return Config.sanitizeUpdateChannel(mLastConfig.getString(
                Config.KEY_UPDATE_CHANNEL, Config.defaultUpdateChannel()));
    }

    private static String channelLabel(String channel) {
        return Config.UPDATE_CHANNEL_BETA.equals(Config.sanitizeUpdateChannel(channel))
                ? Messages.UPDATE_CHANNEL_BETA.get() : Messages.UPDATE_CHANNEL_STABLE.get();
    }

    private void showUpdateChannelMenu() {
        if (mUpdateChannelBusy || mUpdateChannelRow == null) return;
        String current = currentUpdateChannel();
        List<HyperSettingsUi.ChoiceItem> items = List.of(
                new HyperSettingsUi.ChoiceItem(Messages.UPDATE_CHANNEL_STABLE.get(),
                        Messages.UPDATE_CHANNEL_STABLE_HINT.get()),
                new HyperSettingsUi.ChoiceItem(Messages.UPDATE_CHANNEL_BETA.get(),
                        Messages.UPDATE_CHANNEL_BETA_HINT.get()));
        int selected = Config.UPDATE_CHANNEL_BETA.equals(current) ? 1 : 0;
        HyperSettingsUi.showChoiceMenu(this, mPalette, mUpdateChannelRow.row, items, selected, index -> {
            String target = index == 1 ? Config.UPDATE_CHANNEL_BETA : Config.UPDATE_CHANNEL_STABLE;
            if (target.equals(current)) return;
            saveUpdateChannel(target);
        });
    }

    private void saveUpdateChannel(String channel) {
        mUpdateChannelBusy = true;
        if (mUpdateChannelRow != null) mUpdateChannelRow.row.setClickable(false);
        Bundle input = new Bundle();
        input.putString(Config.KEY_UPDATE_CHANNEL, channel);
        HyperSettingsUi.saveConfigAsync(this, null, "LocalAiNotif-save-update-channel", input,
                result -> {
                    mUpdateChannelBusy = false;
                    if (mUpdateChannelRow != null) mUpdateChannelRow.row.setClickable(true);
                    applyConfigBundle(result, true);
                },
                () -> {
                    mUpdateChannelBusy = false;
                    if (mUpdateChannelRow != null) mUpdateChannelRow.row.setClickable(true);
                },
                Messages.SAVE_UPDATE_SETTINGS_FAILED.get());
    }

    private void toggleAutoUpdate() {
        if (mAutoUpdateBusy || mAutoUpdateRow == null) return;
        boolean target = !mAutoUpdateRow.toggle.isChecked();
        mAutoUpdateBusy = true;
        mAutoUpdateRow.row.setClickable(false);
        mAutoUpdateRow.toggle.setChecked(target, true);
        Bundle input = new Bundle();
        input.putBoolean(Config.KEY_UPDATE_AUTO_CHECK, target);
        HyperSettingsUi.saveConfigAsync(this, null, "LocalAiNotif-save-auto-update", input,
                result -> {
                    mAutoUpdateBusy = false;
                    mAutoUpdateRow.row.setClickable(true);
                    applyConfigBundle(result, true);
                },
                () -> {
                    mAutoUpdateBusy = false;
                    mAutoUpdateRow.row.setClickable(true);
                    mAutoUpdateRow.toggle.setChecked(!target, true);
                },
                Messages.SAVE_UPDATE_SETTINGS_FAILED.get());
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
            mModuleStatusRow.value.setText(Messages.ACTIVE.get());
            mModuleStatusRow.summary.setText(resolveFrameworkDisplay() + Messages.SYSTEM_HOOKS_ACTIVE.get());
        } else if (mHookProbePending) {
            mModuleStatusRow.statusDot.setColor(mPalette.accent);
            mModuleStatusRow.value.setTextColor(mPalette.accent);
            mModuleStatusRow.value.setText(Messages.CHECKING.get());
            mModuleStatusRow.summary.setText(Messages.CHECKING_HOOKS.get());
        } else if (mSystemHookActive) {
            mModuleStatusRow.statusDot.setColor(mPalette.statusWarn);
            mModuleStatusRow.value.setTextColor(mPalette.statusWarn);
            mModuleStatusRow.value.setText(Messages.RESTART_NEEDED.get());
            mModuleStatusRow.summary.setText(Messages.HOOKS_OUTDATED.get());
        } else if (selfHooked) {
            mModuleStatusRow.statusDot.setColor(mPalette.statusWarn);
            mModuleStatusRow.value.setTextColor(mPalette.statusWarn);
            mModuleStatusRow.value.setText(Messages.RESTART_NEEDED.get());
            mModuleStatusRow.summary.setText(
                    ModuleStatus.formatFrameworkSummary() + Messages.SERVICE_INACTIVE.get());
        } else {
            mModuleStatusRow.statusDot.setColor(mPalette.danger);
            mModuleStatusRow.value.setTextColor(mPalette.danger);
            mModuleStatusRow.value.setText(Messages.INACTIVE.get());
            mModuleStatusRow.summary.setText(Messages.ENABLE_MODULE_HINT.get());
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
                    ? Messages.LOADING.get()
                    : (loaded
                            ? (Messages.ENGINE_LOADED.get() + (activeLabel.isEmpty() ? "" : " · " + activeLabel))
                            : Messages.ENGINE_IDLE.get());
            mModelStatusRow.statusDot.setColor(mPalette.statusReady);
            mModelStatusRow.value.setTextColor(mPalette.textSecondary);
            mModelStatusRow.value.setText(displayName);
            String size = mActiveSize != null && modelPath.equals(mActiveSize.path())
                    ? UiText.inParentheses(ModelCatalog.formatBytes(mActiveSize.bytes())) : "";
            mModelStatusRow.summary.setText(Messages.READY.get() + size + " · " + engineState);
        } else {
            mModelStatusRow.statusDot.setColor(mPalette.statusWarn);
            mModelStatusRow.value.setTextColor(mPalette.statusWarn);
            mModelStatusRow.value.setText(Messages.NOT_DOWNLOADED.get());
            mModelStatusRow.summary.setText(Messages.NO_MODEL_CONFIGURED.get());
        }
    }

    private void showLicenseBottomSheet() {
        HyperSettingsUi.showMessageSheet(this, mPalette, Messages.LICENSE_NAME.get(),
                Messages.LICENSE_TEXT.get(),
                false, Messages.CLOSE.get(), Messages.VIEW_GITHUB.get(), HyperSettingsUi.CapsuleStyle.PRIMARY_BLUE,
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
        setUpdateStatus(Messages.CHECKING_UPDATES.get(), true);
        new Thread(() -> {
            try {
                PackageInfo info = getPackageManager().getPackageInfo(getPackageName(), 0);
                String installed = info.versionName != null ? info.versionName : Config.MODULE_VERSION_NAME;
                String channel = currentUpdateChannel();
                DiagnosticLog.d("LocalAiNotif", "Manual update check installed=" + installed
                        + " channel=" + channel);
                ReleaseUpdate update = ReleaseUpdate.check(installed, channel);
                DiagnosticLog.d("LocalAiNotif", "Manual update check result="
                        + (update == null ? "none" : update.tag));
                runOnUiThread(() -> {
                    if (isFinishing() || isDestroyed()) return;
                    if (update == null) {
                        setUpdateStatus(Messages.UP_TO_DATE.format(installed), false);
                        return;
                    }
                    setUpdateStatus(Messages.NEW_VERSION_PREFIX.get() + update.tag, false);
                    if (!hasWindowFocus()) return;
                    showUpdateDialog(update, installed);
                });
            } catch (IOException | JSONException | PackageManager.NameNotFoundException | RuntimeException failure) {
                DiagnosticLog.w("LocalAiNotif", "Manual update check failed: " + failure);
                runOnUiThread(() -> {
                    if (isFinishing() || isDestroyed()) return;
                    setUpdateStatus(Messages.CHECK_FAILED_RETRY.get(), false);
                    if (hasWindowFocus()) showUpdateFallback(Messages.VERSION_UNAVAILABLE.get(), RELEASES_URL);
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
        LinearLayout sheet = createDetailSheet(Messages.UPDATE_AVAILABLE.get(), update.tag);
        String channelText = Messages.UPDATE_CHANNEL_USED.format(channelLabel(currentUpdateChannel()));
        TextView meta = HyperSettingsUi.createText(this, channelText + "\n" + (downloadable
                ? Messages.INSTALLED_APK.format(installedVersion, ModelCatalog.formatBytes(update.size))
                : Messages.INSTALLED_NO_APK.format(installedVersion)),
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
                notesContent.addView(createNoteHeadingView(Messages.RELEASE_NOTES.get(), 2, true));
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
                    ? Messages.NO_RELEASE_NOTES.get()
                    : Messages.NO_RELEASE_DETAILS.get(),
                    13.5f, 400, mPalette.textSecondary);
            emptyNotes.setLineSpacing(dp(3f), 1.0f);
            sheet.addView(emptyNotes, HyperSettingsUi.fullWidthParams(dp(12)));
        }

        if (downloadable || !blocks.isEmpty()) {
            addSheetHint(sheet, dialog, downloadable
                    ? Messages.APK_DOWNLOAD_HINT.get()
                    : Messages.APK_UNAVAILABLE.get(),
                    8, downloadable ? Messages.RELEASES.get() : null, 4, () -> openExternalUrl(releaseUrl));
        }

        sheet.addView(HyperSettingsUi.createSheetButtons(this, mPalette, dialog, Messages.CANCEL.get(), null,
                downloadable ? Messages.DOWNLOAD.get() : Messages.RELEASES.get(), HyperSettingsUi.CapsuleStyle.PRIMARY_BLUE,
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
        setUpdateStatus(Messages.PREPARING_DOWNLOAD.get(), true);
        new Thread(() -> {
            try {
                ReleaseUpdate.DownloadState state = ReleaseUpdate.download(getApplicationContext(), update);
                String status = switch (state) {
                    case QUEUED -> Messages.UPDATE_QUEUED.format(update.tag);
                    case IN_PROGRESS -> Messages.UPDATE_DOWNLOADING.format(update.tag);
                    case ALREADY_DOWNLOADED -> Messages.UPDATE_DOWNLOADED.format(update.tag);
                    case INTEGRITY_FAILED -> Messages.UPDATE_INTEGRITY_FAILED.get();
                };
                runOnUiThread(() -> {
                    if (isFinishing() || isDestroyed()) return;
                    setUpdateStatus(status, false);
                });
            } catch (IOException | RuntimeException failure) {
                runOnUiThread(() -> {
                    if (isFinishing() || isDestroyed()) return;
                    setUpdateStatus(Messages.UPDATE_START_FAILED.get(), false);
                    if (hasWindowFocus()) showUpdateFallback(Messages.DOWNLOAD_SERVICE_UNAVAILABLE.get(),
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
        HyperSettingsUi.showConfirmDialog(this, mPalette, Messages.CHECK_UPDATES.get(), message,
                Messages.RELEASES.get(), false,
                () -> openExternalUrl(url));
    }

    private void openExternalUrl(String url) {
        Intent intent = new Intent(Intent.ACTION_VIEW, Uri.parse(url));
        intent.addCategory(Intent.CATEGORY_BROWSABLE);
        try {
            startActivity(intent);
        } catch (ActivityNotFoundException e) {
            copyToClipboard(Messages.LINK.get(), url, Messages.LINK_COPIED.get());
        }
    }

    private void copyToClipboard(String label, String text, String toastMessage) {
        ClipboardManager cm = getSystemService(ClipboardManager.class);
        if (cm != null) {
            cm.setPrimaryClip(ClipData.newPlainText(label, text));
            Toast.makeText(this, toastMessage, Toast.LENGTH_SHORT).show();
        }
    }

    private void showDiagnostics(View view) {
        if (mLogExportBusy || (mDiagnosticsDialog != null && mDiagnosticsDialog.isShowing())) return;
        view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
        String title = Messages.DIAGNOSTICS_TITLE.get();
        String details = buildDiagnosticsDetails();
        String diagnostics = title + "\n" + details;

        Dialog dialog = HyperSettingsUi.createBottomSheetDialog(this);
        LinearLayout sheet = HyperSettingsUi.createDetailSheet(this, mPalette, title, null);
        LinearLayout preview = HyperSettingsUi.createSheetInfoBox(this, mPalette);
        TextView text = HyperSettingsUi.createText(this, details, 13.5f, 400, mPalette.textPrimary);
        text.setLineSpacing(dp(3), 1f);
        preview.addView(text);
        sheet.addView(preview);
        addSheetHint(sheet, dialog, Messages.EXPORT_LOGS_HINT.get(), 10, null, 0, null);
        sheet.addView(HyperSettingsUi.createSheetButtons(this, mPalette, dialog, Messages.COPY_DIAGNOSTICS.get(),
                () -> copyToClipboard(title, diagnostics, Messages.DIAGNOSTICS_COPIED.get()),
                Messages.EXPORT_LOGS.get(), HyperSettingsUi.CapsuleStyle.PRIMARY_BLUE,
                () -> exportLogs(diagnostics)), HyperSettingsUi.fullWidthParams(dp(16)));
        showDiagnosticsSheet(dialog, sheet);
    }

    private void exportLogs(String uiDiagnostics) {
        if (mLogExportBusy) return;
        setExportLogStatus(Messages.GATHERING_LOGS.get(), true);
        new Thread(() -> {
            try {
                LogExporter.ExportResult result =
                        LogExporter.collect(getApplicationContext(), uiDiagnostics);
                runOnUiThread(() -> {
                    if (isFinishing() || isDestroyed()) return;
                    mPendingSaveLogPath = result.file.getAbsolutePath();
                    setExportLogStatus(Messages.DIAGNOSTICS_HINT.get(), false);
                    showExportLogDialog(result);
                });
            } catch (IOException | RuntimeException e) {
                DiagnosticLog.e("LocalAiNotif", "Failed to collect diagnostic logs", e);
                runOnUiThread(() -> {
                    if (isFinishing() || isDestroyed()) return;
                    setExportLogStatus(Messages.COLLECT_FAILED.get(), false);
                    Toast.makeText(this, Messages.EXPORT_FAILED.get(), Toast.LENGTH_SHORT).show();
                });
            }
        }, "LocalAiNotif-export-log").start();
    }

    private void setExportLogStatus(String summaryText, boolean busy) {
        mLogExportBusy = busy;
        if (mDiagnosticsRow == null) return;
        mDiagnosticsRow.row.setEnabled(!busy);
        mDiagnosticsRow.summary.setText(summaryText);
    }

    private void showExportLogDialog(LogExporter.ExportResult result) {
        Dialog dialog = HyperSettingsUi.createBottomSheetDialog(this);
        LinearLayout sheet = createDetailSheet(Messages.EXPORT_DIALOG.get(), ModelCatalog.formatBytes(result.sizeBytes));
        TextView fileMeta = HyperSettingsUi.createText(this, null, 13f, 400, mPalette.textSecondary);
        fileMeta.setLineSpacing(dp(2.5f), 1.0f);
        HyperSettingsUi.setPathText(fileMeta, result.fileName);
        sheet.addView(fileMeta, HyperSettingsUi.fullWidthParams(dp(8)));

        LinearLayout summaryCard = HyperSettingsUi.createSheetInfoBox(this, mPalette);
        addExportSummaryRow(
                summaryCard,
                Messages.DIAGNOSTICS_SETTINGS.get(),
                result.providerResponded ? Messages.INCLUDED.get() : Messages.PARTIAL_DIAGNOSTICS.get(),
                result.providerResponded ? mPalette.statusReady : mPalette.statusWarn);

        boolean sysOk = addProcessReport(summaryCard, Messages.SYSTEM_HOOKS.get(),
                result.reportOf(LogExporter.PROC_SYSTEM_SERVER));
        boolean uiOk = addProcessReport(summaryCard, Messages.SYSTEM_UI_HOOKS.get(),
                result.reportOf(LogExporter.PROC_SYSTEM_UI));

        String inferenceText = result.inferenceHistoryLines > 0
                ? Messages.SAVED_LIVE_LINES.format(result.inferenceHistoryLines, result.appLogcatLines)
                : Messages.LIVE_LINES.format(result.appLogcatLines);
        addExportSummaryRow(
                summaryCard,
                Messages.INFERENCE_LOGS.get(),
                inferenceText,
                (result.inferenceHistoryLines > 0 || result.appLogcatLines > 0)
                        ? mPalette.statusReady
                        : mPalette.textSecondary);

        if (result.crashLines > 0) {
            addExportSummaryRow(
                    summaryCard,
                    Messages.CRASH_LOGS.get(),
                    Messages.LINES_CAPTURED.format(result.crashLines),
                    mPalette.danger);
        }
        LogExporter.ProcessReport settingsRep = result.reportOf(LogExporter.PROC_SETTINGS);
        LogExporter.ProcessReport miuiNotifRep = result.reportOf(LogExporter.PROC_MIUI_NOTIF);
        int extraEntries = (settingsRep != null && settingsRep.responded ? settingsRep.entryCount : 0)
                + (miuiNotifRep != null && miuiNotifRep.responded ? miuiNotifRep.entryCount : 0);
        if ((settingsRep != null && settingsRep.responded) || (miuiNotifRep != null && miuiNotifRep.responded)) {
            addExportSummaryRow(
                    summaryCard,
                    Messages.OTHER_HOOKS.get(),
                    Messages.ENTRY_COUNT.format(extraEntries),
                    mPalette.statusReady);
        }

        sheet.addView(summaryCard);
        addSheetHint(sheet, dialog, (!sysOk || !uiOk)
                ? Messages.LOGS_PRIVACY_REBOOT.get()
                : Messages.LOGS_PRIVACY.get(),
                10, Messages.SAVE_AS.get(), 6, () -> launchSaveLogAsPicker(result.fileName));
        sheet.addView(HyperSettingsUi.createSheetButtons(this, mPalette, dialog, Messages.SHARE.get(),
                () -> shareExportedLog(result), Messages.SAVE_DOWNLOADS.get(), HyperSettingsUi.CapsuleStyle.PRIMARY_BLUE,
                () -> saveExportedLogToDownloads(result)), HyperSettingsUi.fullWidthParams(dp(16)));

        showDiagnosticsSheet(dialog, sheet);
    }

    private void showDiagnosticsSheet(Dialog dialog, LinearLayout sheet) {
        dialog.setOnDismissListener(d -> {
            if (mDiagnosticsDialog == dialog) {
                mDiagnosticsDialog = null;
            }
        });
        mDiagnosticsDialog = dialog;
        ScrollView scroll = new ScrollView(this);
        scroll.addView(sheet);
        HyperSettingsUi.attachBottomSheetContent(this, dialog, scroll);
        dialog.show();
    }

    private boolean addProcessReport(LinearLayout container, String label, LogExporter.ProcessReport report) {
        boolean responded = report != null && report.responded;
        addExportSummaryRow(container, label, responded
                        ? Messages.ENTRY_COUNT.format(report.entryCount) : Messages.NO_RESPONSE.get(),
                responded ? mPalette.statusReady : mPalette.statusWarn);
        return responded;
    }

    private void addExportSummaryRow(LinearLayout container, String labelText, String statusText, int statusColor) {
        LinearLayout row = HyperSettingsUi.createCenteredRow(this);

        TextView label = HyperSettingsUi.createLabel(this, labelText, 13.5f, 400, mPalette.textSecondary);
        row.addView(label, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        TextView status = HyperSettingsUi.createLabel(this, statusText, 13.5f, 500, statusColor);
        status.setMaxWidth(Math.min(dp(190), getResources().getDisplayMetrics().widthPixels / 2));
        status.setGravity(Gravity.END);
        LinearLayout.LayoutParams statusLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        statusLp.setMarginStart(dp(12));
        row.addView(status, statusLp);

        container.addView(row, HyperSettingsUi.fullWidthParams(container.getChildCount() == 0 ? 0 : dp(9)));
    }

    private void saveExportedLogToDownloads(LogExporter.ExportResult result) {
        setExportLogStatus(Messages.SAVING_DOWNLOADS.get(), true);
        new Thread(() -> {
            try {
                String savedPath = LogExporter.saveToDownloads(
                        getApplicationContext(), result.file, result.fileName);
                runOnUiThread(() -> {
                    if (isFinishing() || isDestroyed()) return;
                    setExportLogStatus(Messages.SAVED_TO.get() + savedPath, false);
                    Toast.makeText(this, Messages.SAVED_DOWNLOADS.get(), Toast.LENGTH_LONG).show();
                });
            } catch (IOException | RuntimeException e) {
                DiagnosticLog.e("LocalAiNotif", "Failed to save log to Downloads", e);
                runOnUiThread(() -> {
                    if (isFinishing() || isDestroyed()) return;
                    setExportLogStatus(Messages.SAVE_FAILED_RETRY.get(), false);
                    Toast.makeText(this, Messages.SAVE_DOWNLOADS_FAILED.get(), Toast.LENGTH_SHORT).show();
                });
            }
        }, "LocalAiNotif-save-log-downloads").start();
    }

    private void shareExportedLog(LogExporter.ExportResult result) {
        try {
            startActivity(LogExporter.createShareIntent(result.file, result.fileName));
        } catch (RuntimeException e) {
            DiagnosticLog.w("LocalAiNotif", "Failed to share exported log", e);
            Toast.makeText(this, Messages.SHARE_UNAVAILABLE.get(), Toast.LENGTH_SHORT).show();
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
            Toast.makeText(this, Messages.FILE_PICKER_UNAVAILABLE.get(), Toast.LENGTH_SHORT).show();
        }
    }

    private String buildDiagnosticsDetails() {
        StringBuilder sb = new StringBuilder();
        sb.append(Messages.DIAGNOSTICS_VERSION.get()).append(resolveFullVersionLabel()).append('\n');
        sb.append("build=").append(ModuleVersion.DEBUG ? "debug" : "release").append('\n');
        sb.append(Messages.DIAGNOSTICS_FRAMEWORK.get()).append(resolveFrameworkDisplay()).append('\n');
        sb.append(Messages.DIAGNOSTICS_HOOK.get())
                .append(ModuleStatus.isSelfHooked() ? Messages.HOOK_ACTIVE.get() : Messages.HOOK_INACTIVE.get()).append('\n');
        sb.append("system_server Hook: ")
                .append(isCurrentSystemHookVerified()
                        ? Messages.HOOK_RUNNING.get() + mSystemHookVersionCode + ")"
                        : (mSystemHookActive ? Messages.HOOK_OUTDATED.get() : Messages.HOOK_MISSING.get()))
                .append('\n');
        sb.append(Messages.DIAGNOSTICS_DEVICE.get()).append(buildDeviceSummary()).append('\n');
        if (mModelStatusRow != null) {
            sb.append(Messages.DIAGNOSTICS_MODEL.get())
                    .append(mModelStatusRow.value.getText())
                    .append(" / ")
                    .append(mModelStatusRow.summary.getText())
                    .append('\n');
        }
        sb.append(Messages.DIAGNOSTICS_BACKEND.get()).append(buildBackendDiagnosticsSummary()).append('\n');
        sb.append(Messages.DIAGNOSTICS_SHORTCUT.get())
                .append(mShowInSystemSettings ? Messages.ON.get() : Messages.OFF.get()).append('\n');
        sb.append(Messages.DIAGNOSTICS_ICON.get())
                .append(isLauncherIconHidden() ? Messages.ON.get() : Messages.OFF.get());
        return sb.toString();
    }

    private String buildBackendDiagnosticsSummary() {
        if (mLastConfig == null) return Messages.UNKNOWN.get();
        String pref = Config.sanitizeInferenceBackend(
                mLastConfig.getString(Config.KEY_INFERENCE_BACKEND, Config.DEFAULT_INFERENCE_BACKEND));
        String active = mLastConfig.getString(Config.KEY_ACTIVE_BACKEND, "");
        int hexArch = mLastConfig.getInt(Config.KEY_HEXAGON_ARCH, 0);
        String fallback = mLastConfig.getString(Config.KEY_BACKEND_FALLBACK_REASON, "");
        String activeLabel = Config.formatActiveBackendLabel(active, hexArch);
        StringBuilder sb = new StringBuilder();
        sb.append(Messages.PREFERRED_BACKEND.get()).append(Config.backendShortLabel(pref));
        sb.append(Messages.ACTIVE_BACKEND.get()).append(activeLabel.isEmpty() ? Messages.NOT_LOADED.get() : activeLabel);
        sb.append(", DSP=").append(hexArch > 0 ? String.format(java.util.Locale.ROOT, "v%02x", hexArch) : Messages.NONE.get());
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
