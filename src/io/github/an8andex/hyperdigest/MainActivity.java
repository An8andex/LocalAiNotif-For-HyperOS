package io.github.an8andex.hyperdigest;

import android.app.Activity;
import android.app.Dialog;
import android.content.BroadcastReceiver;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

public final class MainActivity extends Activity {
    private HyperSettingsUi.Palette mPalette;
    private HyperSettingsUi.PageShell mPage;
    private HyperSettingsUi.ModuleStatusCard mStatusCard;
    private int mVersionCode = Config.MODULE_VERSION_CODE;
    private boolean mProbePending;
    private final Runnable mProbeTimeout = () -> {
        mProbePending = false;
        refreshConfigFromProvider(false);
    };
    private final BroadcastReceiver mHookReceiver = new BroadcastReceiver() {
        @Override public void onReceive(Context context, Intent intent) {
            if (isFinishing() || isDestroyed()) return;
            mStatusCard.removeCallbacks(mProbeTimeout);
            mProbePending = false;
            refreshConfigFromProvider(false);
        }
    };

    private HyperSettingsUi.FeatureRow mSummaryRow;
    private HyperSettingsUi.FeatureRow mRecapRow;
    private HyperSettingsUi.FeatureRow mPriorityRow;
    private HyperSettingsUi.FeatureRow mPromotionRow;
    private HyperSettingsUi.FeatureRow mReduceRow;
    private boolean mReceiversRegistered;
    private int mReduceRevision;
    private Bundle mLastConfig;
    private boolean mQqInviteChecked;
    private Dialog mQqDialog;
    private Dialog mUpdatePromptDialog;
    private ReleaseUpdate mPendingUpdate;
    private String mPendingUpdateInstalled;
    private String mPendingUpdateChannel;
    private static long sLastAutoUpdateCheckMs;

    private final BroadcastReceiver mReduceStateReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            if (isFinishing() || isDestroyed()) return;
            ++mReduceRevision;
            renderReduce(intent.getBooleanExtra(ReduceInterruptions.EXTRA_ACTIVE, false),
                    intent.getBooleanExtra(ReduceInterruptions.EXTRA_LOCK_SCREEN_ONLY,
                            Config.DEFAULT_REDUCE_LOCK_SCREEN_ONLY));
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        boolean isDark = HyperSettingsUi.applyTheme(this);
        super.onCreate(savedInstanceState);
        DiagnosticLog.initProcess("app");
        DiagnosticLog.enableFileSink(this, "app.log");
        if (forwardPromotionIntent(getIntent())) return;

        mPalette = HyperSettingsUi.Palette.of(isDark);
        HyperSettingsUi.configureEdgeToEdge(this, mPalette);

        setContentView(buildContentView());
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        if (forwardPromotionIntent(intent)) return;
        String pageTitle = Messages.SETTINGS_ENTRY.get();
        setTitle(pageTitle);
        if (mPage != null) {
            mPage.largeTitle.setText(pageTitle);
            mPage.collapsedTitle.setText(pageTitle);
        }
    }

    private boolean forwardPromotionIntent(Intent intent) {
        if (intent == null || !Config.ACTION_PROMOTION_SETTINGS.equals(intent.getAction())) {
            return false;
        }
        startActivity(new Intent(this, PromotionSettingsActivity.class));
        finish();
        return true;
    }

    @Override
    protected void onStart() {
        super.onStart();
        if (mStatusCard != null && !mReceiversRegistered) {
            registerReceiver(mHookReceiver, new IntentFilter(Config.ACTION_HOOK_STATE_CHANGED),
                    Context.RECEIVER_NOT_EXPORTED);
            // Only system_server (which holds STATUS_BAR_SERVICE) may publish Reduce state.
            registerReceiver(
                    mReduceStateReceiver,
                    new IntentFilter(ReduceInterruptions.ACTION_STATE_CHANGED),
                    ReduceInterruptions.STATE_SENDER_PERMISSION,
                    null,
                    Context.RECEIVER_EXPORTED);
            mReceiversRegistered = true;
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (mStatusCard == null) return;
        refreshConfigFromProvider(true);
    }

    @Override
    protected void onStop() {
        if (mReceiversRegistered) {
            mStatusCard.removeCallbacks(mProbeTimeout);
            mProbePending = false;
            unregisterReceiver(mHookReceiver);
            unregisterReceiver(mReduceStateReceiver);
            mReceiversRegistered = false;
        }
        super.onStop();
    }

    private View buildContentView() {
        Intent launchIntent = getIntent();
        String pageTitle = Messages.SETTINGS_ENTRY.get();
        setTitle(pageTitle);
        HyperSettingsUi.PageShell shell = HyperSettingsUi.buildPageShell(
                this, mPalette, pageTitle, isFromSystemSettings(launchIntent));
        mPage = shell;
        LinearLayout content = shell.content;

        String version = Config.MODULE_VERSION_NAME;
        try {
            PackageInfo info = getPackageManager().getPackageInfo(getPackageName(), 0);
            mVersionCode = (int) info.getLongVersionCode();
            if (info.versionName != null) version = info.versionName;
        } catch (PackageManager.NameNotFoundException ignored) {
        }
        mStatusCard = new HyperSettingsUi.ModuleStatusCard(this, mPalette, "v" + version);
        mStatusCard.setOnClickListener(v -> startActivity(new Intent(this, AboutActivity.class)));
        content.addView(mStatusCard);

        content.addView(HyperSettingsUi.createSmallTitle(this, mPalette, Messages.NOTIFICATION_CONTENT.get(), 4));
        LinearLayout summaries = HyperSettingsUi.createGroupCard(this, mPalette, 0);
        mSummaryRow = addEntry(summaries, Messages.SUMMARY, Messages.SUMMARY_HINT,
                SummarySettingsActivity.class, false);
        mRecapRow = addEntry(summaries, Messages.RECAP, Messages.RECAP_HINT,
                RecapSettingsActivity.class, true);
        content.addView(summaries);

        content.addView(HyperSettingsUi.createSmallTitle(this, mPalette, Messages.NOTIFICATION_ALERTS.get(), 16));
        LinearLayout alerts = HyperSettingsUi.createGroupCard(this, mPalette, 12);
        mPriorityRow = addEntry(alerts, Messages.PRIORITY, Messages.PRIORITY_HINT,
                PrioritySettingsActivity.class, false);
        mPromotionRow = addEntry(alerts, Messages.FILTER_PROMOTIONS, Messages.PROMOTION_HINT,
                PromotionSettingsActivity.class, false);
        mReduceRow = addEntry(alerts, Messages.REDUCE_INTERRUPTIONS, Messages.REDUCE_HINT,
                ReduceSettingsActivity.class, true);
        content.addView(alerts);

        LinearLayout more = HyperSettingsUi.createGroupCard(this, mPalette, 28);
        addEntry(more, Messages.MORE_SETTINGS, Messages.GENERAL_SETTINGS_ENTRY,
                MoreSettingsActivity.class, true);
        content.addView(more);
        return shell.root;
    }

    private HyperSettingsUi.FeatureRow addEntry(LinearLayout card, UiText title, UiText description,
            Class<? extends Activity> destination, boolean last) {
        boolean first = card.getChildCount() == 0;
        if (!first) card.addView(HyperSettingsUi.createInsetDivider(this, mPalette));
        HyperSettingsUi.FeatureRow entry = HyperSettingsUi.createFeatureRow(this, mPalette,
                title.get(), description.get(), first, last);
        entry.row().setOnClickListener(v -> startActivity(new Intent(this, destination)));
        card.addView(entry.row());
        return entry;
    }

    private void renderModuleStatus(Bundle config, boolean allowProbe) {
        if (config == null) {
            mStatusCard.show(HyperSettingsUi.ModuleStatusCard.State.WARNING,
                    Messages.NO_RESPONSE.get(), Messages.SERVICE_CONNECTION_ERROR.get());
            return;
        }
        boolean active = config.getBoolean(Config.KEY_SYSTEM_HOOK_ACTIVE);
        if (active && config.getInt(Config.KEY_SYSTEM_HOOK_VERSION_CODE) == mVersionCode) {
            mStatusCard.removeCallbacks(mProbeTimeout);
            mProbePending = false;
            String framework = ModuleStatus.isSelfHooked() ? ModuleStatus.formatFrameworkSummary()
                    : config.getString(Config.KEY_SYSTEM_HOOK_FRAMEWORK);
            mStatusCard.show(HyperSettingsUi.ModuleStatusCard.State.READY, Messages.MODULE_ACTIVE.get(),
                    framework == null || framework.isEmpty() ? "LSPosed" : framework);
            return;
        }
        if (mProbePending) return;
        // As in About, only ask the system service when its version has not been verified.
        if (allowProbe) {
            try {
                sendBroadcast(new Intent(Config.ACTION_PING_SYSTEM_HOOK).setPackage("android"));
                mProbePending = true;
                mStatusCard.postDelayed(mProbeTimeout, 750L);
                return;
            } catch (RuntimeException ignored) {
            }
        }
        if (active || ModuleStatus.isSelfHooked()) {
            mStatusCard.show(HyperSettingsUi.ModuleStatusCard.State.WARNING, Messages.RESTART_NEEDED.get(),
                    active ? Messages.HOOKS_OUTDATED.get()
                            : ModuleStatus.formatFrameworkSummary() + Messages.SERVICE_INACTIVE.get());
        } else {
            mStatusCard.show(HyperSettingsUi.ModuleStatusCard.State.WARNING,
                    Messages.MODULE_INACTIVE.get(), Messages.ACTIVATE_HINT.get());
        }
    }

    private void refreshConfigFromProvider(boolean allowProbe) {
        int reduceRevision = mReduceRevision;
        HyperSettingsUi.FEATURE_IO.execute(() -> {
            Bundle result = HyperSettingsUi.callGetConfig(this);
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed() || !mReceiversRegistered) return;
                renderModuleStatus(result, allowProbe);
                if (result == null) return;
                mLastConfig = result;
                maybeShowQqInvite(result);
                maybeAutoCheckUpdate(result);
                mSummaryRow.showStatus(result.getBoolean(
                        Config.KEY_GROUP_SUMMARY, Config.DEFAULT_GROUP_SUMMARY));
                int minimum = result.getInt(Config.KEY_MIN_LENGTH, Config.DEFAULT_MIN_LENGTH);
                mSummaryRow.summary().setText(minimum > 0
                        ? Messages.SUMMARY_LENGTH_HINT.format(minimum) : Messages.SUMMARY_UNLIMITED_HINT.get());
                mRecapRow.showStatus(result.getBoolean(
                        Config.KEY_NOTIFICATION_RECAP, Config.DEFAULT_NOTIFICATION_RECAP));
                int recapMinimum = Config.sanitizeRecapMinLength(result.getInt(
                        Config.KEY_RECAP_MIN_LENGTH, Config.DEFAULT_RECAP_MIN_LENGTH));
                mRecapRow.summary().setText(Messages.RECAP_LENGTH_HINT.format(recapMinimum));
                mPriorityRow.showStatus(result.getBoolean(
                        Config.KEY_PRIORITY_ENABLED, Config.DEFAULT_PRIORITY_ENABLED));
                mPromotionRow.showStatus(result.getBoolean(
                        Config.KEY_PROMOTION_FILTER, Config.DEFAULT_PROMOTION_FILTER));
                // A newer change from the tile or the volume panel wins over this read.
                if (reduceRevision == mReduceRevision) {
                    renderReduce(result.getBoolean(Config.KEY_REDUCE_ENABLED, Config.DEFAULT_REDUCE_ENABLED),
                            result.getBoolean(Config.KEY_REDUCE_LOCK_SCREEN_ONLY,
                                    Config.DEFAULT_REDUCE_LOCK_SCREEN_ONLY));
                }
            });
        });
    }

    private void maybeShowQqInvite(Bundle config) {
        if (mQqInviteChecked || config == null || isFinishing() || isDestroyed()) return;
        if (isFromSystemSettings(getIntent())) {
            mQqInviteChecked = true;
            return;
        }
        long now = System.currentTimeMillis();
        long last = config.getLong(Config.KEY_QQ_GROUP_LAST_SHOWN_MS, 0L);
        if (last > 0 && now >= last && now - last < Config.QQ_GROUP_INVITE_INTERVAL_MS) {
            mQqInviteChecked = true;
            return;
        }
        mQqInviteChecked = true;
        Bundle delta = new Bundle();
        delta.putLong(Config.KEY_QQ_GROUP_LAST_SHOWN_MS, now);
        HyperSettingsUi.saveConfigAsync(this, HyperSettingsUi.FEATURE_IO, null, delta, null, null, null);
        if (mStatusCard != null) {
            mStatusCard.postDelayed(() -> {
                if (!isFinishing() && !isDestroyed()) showQqInviteDialog();
            }, 300L);
        }
    }

    private void showQqInviteDialog() {
        if (isFinishing() || isDestroyed() || (mQqDialog != null && mQqDialog.isShowing())) return;
        Dialog dialog = HyperSettingsUi.createBottomSheetDialog(this);
        LinearLayout sheet = HyperSettingsUi.createDetailSheet(
                this, mPalette, Messages.QQ_INVITE_TITLE.get(), null);
        TextView body = HyperSettingsUi.createText(this, Messages.QQ_INVITE_BODY.get(),
                14f, 400, mPalette.textSecondary);
        body.setLineSpacing(HyperSettingsUi.dp(this, 3), 1f);
        sheet.addView(body, HyperSettingsUi.fullWidthParams(HyperSettingsUi.dp(this, 10)));

        TextView number = HyperSettingsUi.createText(this, Config.QQ_GROUP_NUMBER,
                22f, 600, mPalette.accent);
        number.setGravity(Gravity.CENTER);
        number.setPadding(HyperSettingsUi.dp(this, 16), HyperSettingsUi.dp(this, 12),
                HyperSettingsUi.dp(this, 16), HyperSettingsUi.dp(this, 12));
        number.setBackground(HyperSettingsUi.createPillDrawable(this,
                mPalette.accentSoftBg, mPalette.accentSoftPressed, 14f, true));
        number.setClickable(true);
        number.setFocusable(true);
        number.setOnClickListener(v -> {
            dialog.dismiss();
            openQqGroup();
        });
        sheet.addView(number, HyperSettingsUi.fullWidthParams(HyperSettingsUi.dp(this, 12)));

        TextView hint = HyperSettingsUi.createText(this, Messages.QQ_INVITE_HINT.get(),
                12.5f, 400, mPalette.textSecondary);
        hint.setGravity(Gravity.CENTER);
        hint.setLineSpacing(HyperSettingsUi.dp(this, 2), 1f);
        sheet.addView(hint, HyperSettingsUi.fullWidthParams(HyperSettingsUi.dp(this, 8)));

        TextView close = HyperSettingsUi.createSheetButton(this, mPalette,
                Messages.CLOSE.get(), HyperSettingsUi.CapsuleStyle.SECONDARY_GRAY);
        close.setOnClickListener(v -> dialog.dismiss());
        LinearLayout.LayoutParams closeLp = HyperSettingsUi.fullWidthParams(HyperSettingsUi.dp(this, 16));
        sheet.addView(close, closeLp);

        dialog.setOnDismissListener(d -> {
            if (mQqDialog == dialog) mQqDialog = null;
            showPendingUpdateIfAny();
        });
        mQqDialog = dialog;
        HyperSettingsUi.attachBottomSheetContent(this, dialog, sheet);
        dialog.show();
    }

    private void openQqGroup() {
        Uri uri = Uri.parse("mqqapi://card/show_pslcard?src_type=internal&version=1&uin="
                + Config.QQ_GROUP_NUMBER + "&card_type=group&source=qrcode");
        try {
            startActivity(new Intent(Intent.ACTION_VIEW, uri)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        } catch (RuntimeException failure) {
            ClipboardManager clipboard = getSystemService(ClipboardManager.class);
            if (clipboard != null) {
                clipboard.setPrimaryClip(ClipData.newPlainText("QQ group", Config.QQ_GROUP_NUMBER));
            }
            Toast.makeText(this, Messages.QQ_OPEN_FAILED.get(), Toast.LENGTH_LONG).show();
        }
    }

    private void maybeAutoCheckUpdate(Bundle config) {
        if (config == null || isFinishing() || isDestroyed()) return;
        if (!config.getBoolean(Config.KEY_UPDATE_AUTO_CHECK, Config.DEFAULT_UPDATE_AUTO_CHECK)) return;
        long now = System.currentTimeMillis();
        if (sLastAutoUpdateCheckMs > 0 && now >= sLastAutoUpdateCheckMs
                && now - sLastAutoUpdateCheckMs < 5L * 60L * 1000L) return;
        sLastAutoUpdateCheckMs = now;
        String channel = Config.sanitizeUpdateChannel(config.getString(
                Config.KEY_UPDATE_CHANNEL, Config.defaultUpdateChannel()));
        String installed = installedVersion();
        DiagnosticLog.d("LocalAiNotif", "Auto update check installed=" + installed
                + " channel=" + channel);
        new Thread(() -> {
            try {
                ReleaseUpdate update = ReleaseUpdate.check(installed, channel);
                DiagnosticLog.d("LocalAiNotif", "Auto update check result="
                        + (update == null ? "none" : update.tag));
                if (update == null) return;
                runOnUiThread(() -> {
                    if (isFinishing() || isDestroyed()) return;
                    queueUpdatePrompt(update, installed, channel);
                });
            } catch (Exception failure) {
                DiagnosticLog.w("LocalAiNotif", "Auto update check failed: " + failure);
            }
        }, "LocalAiNotif-auto-update").start();
    }

    private void queueUpdatePrompt(ReleaseUpdate update, String installed, String channel) {
        if (mQqDialog != null && mQqDialog.isShowing()) {
            mPendingUpdate = update;
            mPendingUpdateInstalled = installed;
            mPendingUpdateChannel = channel;
            return;
        }
        showUpdatePrompt(update, installed, channel);
    }

    private void showPendingUpdateIfAny() {
        if (mPendingUpdate == null || isFinishing() || isDestroyed()) return;
        if (mQqDialog != null && mQqDialog.isShowing()) return;
        ReleaseUpdate update = mPendingUpdate;
        String installed = mPendingUpdateInstalled;
        String channel = mPendingUpdateChannel;
        mPendingUpdate = null;
        showUpdatePrompt(update, installed, channel);
    }

    private void showUpdatePrompt(ReleaseUpdate update, String installed, String channel) {
        if (update == null || isFinishing() || isDestroyed()) return;
        if (mUpdatePromptDialog != null && mUpdatePromptDialog.isShowing()) return;
        boolean downloadable = update.downloadUrl != null;
        StringBuilder message = new StringBuilder();
        message.append(Messages.UPDATE_CHANNEL_USED.format(channelLabel(channel))).append('\n');
        message.append(downloadable
                ? Messages.INSTALLED_APK.format(installed, ModelCatalog.formatBytes(update.size))
                : Messages.INSTALLED_NO_APK.format(installed));
        if (update.notes != null && !update.notes.isBlank()) {
            message.append("\n\n").append(Messages.RELEASE_NOTES.get()).append('\n');
            String notes = update.notes.length() > 3000
                    ? update.notes.substring(0, 3000) + "…" : update.notes;
            message.append(notes);
        }
        Dialog dialog = HyperSettingsUi.showMessageSheet(this, mPalette,
                Messages.UPDATE_AVAILABLE.get(), message.toString(), false,
                Messages.CANCEL.get(),
                downloadable ? Messages.DOWNLOAD.get() : Messages.RELEASES.get(),
                HyperSettingsUi.CapsuleStyle.PRIMARY_BLUE,
                downloadable ? () -> downloadUpdateFromPrompt(update)
                        : () -> openExternalUrl(ReleaseUpdate.REPO_URL + "/releases/tag/" + update.tag));
        mUpdatePromptDialog = dialog;
        dialog.setOnDismissListener(d -> {
            if (mUpdatePromptDialog == dialog) mUpdatePromptDialog = null;
        });
    }

    private void downloadUpdateFromPrompt(ReleaseUpdate update) {
        new Thread(() -> {
            try {
                ReleaseUpdate.DownloadState state = ReleaseUpdate.download(getApplicationContext(), update);
                String text = switch (state) {
                    case QUEUED -> Messages.UPDATE_QUEUED.format(update.tag);
                    case IN_PROGRESS -> Messages.UPDATE_DOWNLOADING.format(update.tag);
                    case ALREADY_DOWNLOADED -> Messages.UPDATE_DOWNLOADED.format(update.tag);
                    case INTEGRITY_FAILED -> Messages.UPDATE_INTEGRITY_FAILED.get();
                };
                runOnUiThread(() -> {
                    if (!isFinishing() && !isDestroyed()) {
                        Toast.makeText(this, text, Toast.LENGTH_SHORT).show();
                    }
                });
            } catch (Exception failure) {
                runOnUiThread(() -> {
                    if (!isFinishing() && !isDestroyed()) {
                        Toast.makeText(this, Messages.UPDATE_START_FAILED.get(), Toast.LENGTH_SHORT).show();
                    }
                });
            }
        }, "LocalAiNotif-download-update").start();
    }

    private void openExternalUrl(String url) {
        try {
            startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url)));
        } catch (RuntimeException ignored) {
        }
    }

    private String installedVersion() {
        try {
            PackageInfo info = getPackageManager().getPackageInfo(getPackageName(), 0);
            return info.versionName != null ? info.versionName : Config.MODULE_VERSION_NAME;
        } catch (PackageManager.NameNotFoundException ignored) {
            return Config.MODULE_VERSION_NAME;
        }
    }

    private static String channelLabel(String channel) {
        return Config.UPDATE_CHANNEL_BETA.equals(Config.sanitizeUpdateChannel(channel))
                ? Messages.UPDATE_CHANNEL_BETA.get() : Messages.UPDATE_CHANNEL_STABLE.get();
    }

    private void renderReduce(boolean enabled, boolean lockOnly) {
        mReduceRow.showStatus(enabled);
        mReduceRow.summary().setText(lockOnly ? Messages.REDUCE_LOCK_HINT.get() : Messages.REDUCE_ALWAYS_HINT.get());
    }

    private static boolean isFromSystemSettings(Intent intent) {
        return intent != null && intent.getBooleanExtra(Config.EXTRA_FROM_SYSTEM_SETTINGS, false);
    }
}
