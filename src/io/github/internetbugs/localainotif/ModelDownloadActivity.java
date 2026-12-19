package io.github.internetbugs.localainotif;

import android.Manifest;
import android.app.Activity;
import android.app.Dialog;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Bundle;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.HapticFeedbackConstants;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import java.io.File;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import io.github.internetbugs.localainotif.HyperSettingsUi.CapsuleStyle;
import io.github.internetbugs.localainotif.ModelDownloadManager.State;

/**
 * HyperOS secondary page for downloading, inspecting, activating, and deleting
 * on-device MNN-LLM models.
 */
public final class ModelDownloadActivity extends Activity implements ModelDownloadManager.Listener {
    private static final UiText IN_USE = Messages.MODEL_IN_USE;
    private static final UiText IMPORT_HINT = Messages.IMPORT_HINT;
    private static final int REQ_POST_NOTIFICATIONS = 1001;
    private static final int REQ_MODEL_FOLDER = 1002;

    private static final List<String> DOWNLOAD_SOURCES = Arrays.asList(
            Config.DOWNLOAD_SOURCE_MODELSCOPE,
            Config.DOWNLOAD_SOURCE_HF_MIRROR,
            Config.DOWNLOAD_SOURCE_HUGGINGFACE);

    private record ModelRowHolder(
            ModelCatalog.ModelSpec spec,
            LinearLayout row,
            TextView meta,
            TextView actionBtn,
            LinearLayout progressTray,
            HyperSettingsUi.HyperProgressBar progressBar,
            TextView progressText,
            TextView speedText,
            TextView cancelLink) {}

    private HyperSettingsUi.Palette mPalette;
    private ModelDownloadManager mManager;

    private HyperSettingsUi.StatusDotView mStatusDot;
    private TextView mStatusTitle;
    private TextView mStatusBadge;
    private TextView mStatusDesc;
    private TextView mStorageText;

    private final Map<String, ModelRowHolder> mRowHolders = new LinkedHashMap<>();
    private HyperSettingsUi.NavRowParts mSourceRow;
    private HyperSettingsUi.NavRowParts mImportRow;
    private LinearLayout mLocalCard;
    private View mCatalogTitle;
    private LinearLayout mCatalogCard;
    private List<File> mLocalModels = List.of();
    private Map<File, Long> mModelSizes = Map.of();
    private long mAvailableBytes = -1;
    private int mInventoryGeneration;
    private HyperSettingsUi.SwitchRowParts mWifiOnlyRow;

    private String mActiveModelPath = Config.DEFAULT_MODEL_PATH;
    private boolean mEngineLoaded;
    private boolean mEngineLoading;
    private String mActiveBackend = "";
    private int mHexagonArch;
    private String mFallbackReason = "";
    private boolean mAlwaysLoadModel = Config.DEFAULT_ALWAYS_LOAD_MODEL;
    private String mDownloadSource = Config.DEFAULT_DOWNLOAD_SOURCE;
    private boolean mWifiOnly = Config.DEFAULT_WIFI_ONLY_DOWNLOAD;
    private boolean mSwitchBusy;
    private boolean mRequestedNotifPerm;
    private boolean mEngineReceiverRegistered;

    private final BroadcastReceiver mEngineStateReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            if (!isFinishing() && !isDestroyed()) {
                refreshConfigAndUi();
            }
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        boolean isDark = HyperSettingsUi.applyTheme(this);
        super.onCreate(savedInstanceState);

        mPalette = HyperSettingsUi.Palette.of(isDark);
        HyperSettingsUi.configureEdgeToEdge(this, mPalette);
        mManager = ModelDownloadManager.getInstance(this);

        setContentView(buildContentView());
        refreshConfigAndUi();
    }

    @Override
    protected void onStart() {
        super.onStart();
        mManager.addListener(this);
        if (!mEngineReceiverRegistered) {
            registerReceiver(
                    mEngineStateReceiver,
                    new IntentFilter(Config.ACTION_ENGINE_STATE_CHANGED),
                    Context.RECEIVER_NOT_EXPORTED);
            mEngineReceiverRegistered = true;
        }
        renderAll();
    }

    @Override
    protected void onResume() {
        super.onResume();
        refreshConfigAndUi();
    }

    @Override
    protected void onStop() {
        if (mEngineReceiverRegistered) {
            unregisterReceiver(mEngineStateReceiver);
            mEngineReceiverRegistered = false;
        }
        mManager.removeListener(this);
        super.onStop();
    }

    @Override
    public void onDownloadStateChanged() {
        if (isFinishing() || isDestroyed()) return;
        String notice = mManager.consumeLastCompletionNotice();
        if (notice != null) {
            Toast.makeText(this, notice, Toast.LENGTH_LONG).show();
            refreshConfigAndUi();
        } else {
            renderAll();
        }
    }

    private View buildContentView() {
        HyperSettingsUi.PageShell shell = HyperSettingsUi.buildPageShell(
                this, mPalette, Messages.MODELS.get(), true);
        LinearLayout content = shell.content;

        // 1. Current on-device status card
        LinearLayout statusCard = HyperSettingsUi.createGroupCard(this, mPalette, 0);
        statusCard.setPadding(dp(16), dp(16), dp(16), dp(16));

        LinearLayout statusHeader = HyperSettingsUi.createCenteredRow(this);

        mStatusDot = new HyperSettingsUi.StatusDotView(this, mPalette.statusWarn);
        LinearLayout.LayoutParams dotLp = new LinearLayout.LayoutParams(dp(8), dp(8));
        dotLp.setMarginEnd(dp(8));
        statusHeader.addView(mStatusDot, dotLp);

        mStatusTitle = HyperSettingsUi.createLabel(this, Messages.CHECKING_MODELS.get(), 17f, 500, mPalette.textPrimary);
        statusHeader.addView(mStatusTitle, HyperSettingsUi.weightedParams(dp(8)));

        mStatusBadge = HyperSettingsUi.createCapsuleButton(
                this, mPalette, Messages.NOT_DOWNLOADED.get(), CapsuleStyle.SOFT_AMBER_TAG);
        mStatusBadge.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
        mStatusBadge.setMinWidth(0);
        mStatusBadge.setMinimumHeight(dp(24));
        mStatusBadge.setPadding(dp(10), 0, dp(10), 0);
        statusHeader.addView(mStatusBadge, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, dp(24)));

        statusCard.addView(statusHeader);

        mStatusDesc = HyperSettingsUi.createText(this, Messages.FINDING_MODELS.get(),
                13.5f, 400, mPalette.textSecondary);
        mStatusDesc.setLineSpacing(dp(3), 1.0f);
        statusCard.addView(mStatusDesc, HyperSettingsUi.fullWidthParams(dp(8)));

        mStorageText = HyperSettingsUi.createLabel(this, null, 12.5f, 400, mPalette.textTertiary);
        statusCard.addView(mStorageText, HyperSettingsUi.fullWidthParams(dp(6)));

        content.addView(statusCard);

        content.addView(HyperSettingsUi.createSmallTitle(this, mPalette, Messages.ON_DEVICE.get(), 18));
        mLocalCard = HyperSettingsUi.createGroupCard(this, mPalette, 0);
        content.addView(mLocalCard);

        // 2. Preset models grouped card
        mCatalogTitle = HyperSettingsUi.createSmallTitle(this, mPalette, Messages.AVAILABLE_DOWNLOADS.get(), 18);
        content.addView(mCatalogTitle);
        mCatalogCard = HyperSettingsUi.createGroupCard(this, mPalette, 0);
        content.addView(mCatalogCard);
        for (ModelCatalog.ModelSpec spec : ModelCatalog.PRESETS) {
            mRowHolders.put(spec.id, buildModelRow(spec));
        }
        buildLocalRows();
        renderImportStatus();

        // 3. Download preferences grouped card
        content.addView(HyperSettingsUi.createSmallTitle(this, mPalette, Messages.DOWNLOAD_SETTINGS.get(), 18));
        LinearLayout prefCard = HyperSettingsUi.createGroupCard(this, mPalette, 0);

        mSourceRow = HyperSettingsUi.createDropdownRow(
                this,
                mPalette,
                Messages.DOWNLOAD_SOURCE.get(),
                ModelCatalog.sourceDisplaySubtitle(mDownloadSource),
                ModelCatalog.sourceDisplayName(mDownloadSource),
                true,
                false);
        mSourceRow.row.setOnClickListener(v -> showSourceMenu());
        prefCard.addView(mSourceRow.row);
        prefCard.addView(HyperSettingsUi.createInsetDivider(this, mPalette));

        mWifiOnlyRow = HyperSettingsUi.createSwitchRow(
                this,
                mPalette,
                Messages.WIFI_ONLY.get(),
                Messages.WIFI_ONLY_HINT.get(),
                mWifiOnly,
                false,
                true);
        mWifiOnlyRow.row.setOnClickListener(v -> {
            if (mWifiOnlyRow.isBusy()) return;
            boolean target = !mWifiOnlyRow.toggle.isChecked();
            v.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
            mWifiOnlyRow.toggle.setChecked(target, true);
            mWifiOnlyRow.setBusy(true);
            Bundle delta = new Bundle();
            delta.putBoolean(Config.KEY_WIFI_ONLY_DOWNLOAD, target);
            saveDownloadPrefs(delta, () -> {
                mWifiOnly = target;
                mWifiOnlyRow.setBusy(false);
            }, () -> {
                mWifiOnlyRow.toggle.setChecked(!target, true);
                mWifiOnlyRow.setBusy(false);
            });
        });
        prefCard.addView(mWifiOnlyRow.row);
        content.addView(prefCard);

        // 4. Footer guidance
        content.addView(HyperSettingsUi.createFooter(
                this,
                mPalette,
                Messages.MODEL_STORAGE_HINT.get()));

        return shell.root;
    }

    private void buildLocalRows() {
        mLocalCard.removeAllViews();
        mCatalogCard.removeAllViews();
        List<ModelCatalog.ModelSpec> available = new ArrayList<>(ModelCatalog.PRESETS);
        for (File dir : mLocalModels) {
            ModelCatalog.ModelSpec preset = ModelCatalog.findByPath(this, dir.getPath());
            if (preset != null) {
                available.remove(preset);
                addPresetRow(mLocalCard, preset, false);
            } else {
                boolean selected = isActivePath(dir);
                HyperSettingsUi.NavRowParts row = HyperSettingsUi.createNavRow(this, mPalette,
                        dir.getName(), null, selected ? IN_USE.get() : Messages.IMPORTED.get(), false,
                        mLocalCard.getChildCount() == 0, false);
                row.row.setOnClickListener(view -> showModelDetailSheet(null, dir));
                mLocalCard.addView(row.row);
            }
            mLocalCard.addView(HyperSettingsUi.createInsetDivider(this, mPalette));
        }
        for (int index = 0; index < available.size(); index++) {
            if (index > 0) mCatalogCard.addView(HyperSettingsUi.createInsetDivider(this, mPalette));
            addPresetRow(mCatalogCard, available.get(index), index + 1 == available.size());
        }
        int visibility = available.isEmpty() ? View.GONE : View.VISIBLE;
        mCatalogTitle.setVisibility(visibility);
        mCatalogCard.setVisibility(visibility);
        mImportRow = HyperSettingsUi.createNavRow(this, mPalette, Messages.IMPORT_MODEL.get(),
                IMPORT_HINT.get(), null, false, mLocalModels.isEmpty(), true);
        mImportRow.row.setOnClickListener(view -> {
            Intent pick = new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE);
            try {
                startActivityForResult(pick, REQ_MODEL_FOLDER);
            } catch (android.content.ActivityNotFoundException error) {
                Toast.makeText(this, Messages.PICKER_FAILED.get(), Toast.LENGTH_SHORT).show();
            }
        });
        mLocalCard.addView(mImportRow.row);
    }

    private void addPresetRow(LinearLayout card, ModelCatalog.ModelSpec spec, boolean last) {
        View row = mRowHolders.get(spec.id).row;
        row.setBackground(HyperSettingsUi.createRowBackground(this, mPalette, 18f,
                card.getChildCount() == 0, last, true));
        card.addView(row);
    }

    private void renderImportStatus() {
        boolean importing = mManager.isImporting();
        mImportRow.row.setEnabled(!importing);
        mImportRow.summary.setText(importing
                ? Messages.COPYING_MODEL.get() : IMPORT_HINT.get());
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == REQ_MODEL_FOLDER && resultCode == RESULT_OK && data != null
                && data.getData() != null) mManager.importLocalModel(data.getData());
    }

    private ModelRowHolder buildModelRow(ModelCatalog.ModelSpec spec) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.VERTICAL);
        row.setPadding(dp(16), dp(16), dp(16), dp(16));
        row.setClickable(true);
        row.setFocusable(true);
        row.setOnClickListener(v -> showModelDetailSheet(spec));

        // Top horizontal block: left info + right capsule action
        LinearLayout topRow = HyperSettingsUi.createCenteredRow(this);

        LinearLayout infoCol = new LinearLayout(this);
        infoCol.setOrientation(LinearLayout.VERTICAL);

        LinearLayout nameLine = HyperSettingsUi.createCenteredRow(this);

        TextView nameView = HyperSettingsUi.createLabel(this, spec.displayName, 16.5f, 500, mPalette.textPrimary);
        nameLine.addView(nameView, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        if (spec.badgeText != null) {
            TextView tag = HyperSettingsUi.createInlineBadge(this, mPalette, spec.badgeText.get(), true);
            LinearLayout.LayoutParams tagLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            tagLp.setMarginStart(dp(7));
            nameLine.addView(tag, tagLp);
        }
        infoCol.addView(nameLine, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        TextView summaryView = HyperSettingsUi.createText(this, spec.shortSummary.get(), 13.5f, 400, mPalette.textSecondary);
        summaryView.setLineSpacing(dp(2.5f), 1.0f);
        infoCol.addView(summaryView, HyperSettingsUi.fullWidthParams(dp(5)));

        TextView metaView = HyperSettingsUi.createText(this, spec.specFootnote.get(), 12f, 400, mPalette.textTertiary);
        metaView.setLineSpacing(dp(2f), 1.0f);
        infoCol.addView(metaView, HyperSettingsUi.fullWidthParams(dp(4)));

        topRow.addView(infoCol, HyperSettingsUi.weightedParams(dp(12)));

        TextView actionBtn = HyperSettingsUi.createCapsuleButton(
                this, mPalette, Messages.DOWNLOAD_BUTTON.get(), CapsuleStyle.SOFT_BLUE);
        actionBtn.setClickable(true);
        actionBtn.setFocusable(true);
        actionBtn.setOnClickListener(v -> onPrimaryActionClick(spec, v));
        topRow.addView(actionBtn, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, dp(32)));

        row.addView(topRow);

        // Expandable download progress tray (shown only during active/paused/failed states)
        LinearLayout tray = new LinearLayout(this);
        tray.setOrientation(LinearLayout.VERTICAL);
        tray.setVisibility(View.GONE);

        HyperSettingsUi.HyperProgressBar progressBar =
                new HyperSettingsUi.HyperProgressBar(this, mPalette);
        tray.addView(progressBar, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(4.5f)));

        LinearLayout statsRow = HyperSettingsUi.createCenteredRow(this);

        TextView progressText = HyperSettingsUi.createLabel(this, null, 12f, 400, mPalette.textSecondary);
        statsRow.addView(progressText, HyperSettingsUi.weightedParams(dp(8)));

        TextView speedText = HyperSettingsUi.createLabel(this, null, 12f, 400, mPalette.textTertiary);
        LinearLayout.LayoutParams speedLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        speedLp.setMarginEnd(dp(10));
        statsRow.addView(speedText, speedLp);

        TextView cancelLink = HyperSettingsUi.createLabel(this, Messages.CANCEL.get(), 12.5f, 500, mPalette.textSecondary);
        cancelLink.setPadding(dp(6), dp(3), dp(2), dp(3));
        cancelLink.setClickable(true);
        cancelLink.setFocusable(true);
        cancelLink.setOnClickListener(v -> confirmCancelDownload(spec));
        statsRow.addView(cancelLink);

        tray.addView(statsRow, HyperSettingsUi.fullWidthParams(dp(7)));
        row.addView(tray, HyperSettingsUi.fullWidthParams(dp(12)));

        return new ModelRowHolder(
                spec, row, metaView, actionBtn,
                tray, progressBar, progressText, speedText, cancelLink);
    }

    private void onPrimaryActionClick(ModelCatalog.ModelSpec spec, View anchor) {
        anchor.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
        State state = mManager.getSnapshot(spec.id).state;
        if (canPause(state)) {
            mManager.pauseDownload(spec.id);
        } else if (state == State.IDLE && ModelCatalog.isInstalled(this, spec)) {
            File dir = ModelCatalog.modelDir(this, spec);
            if (mModelSizes.containsKey(dir) && isActivePath(dir)) {
                showModelDetailSheet(spec, dir);
            } else {
                activateModel(dir, spec.displayName);
            }
        } else if (state != State.VERIFYING) {
            initiateDownloadWithNetworkCheck(spec);
        }
    }

    private static boolean canPause(State state) {
        return state == State.FETCHING_META || state == State.DOWNLOADING;
    }

    private boolean isActivePath(File dir) {
        return ModelCatalog.canonicalOrAbsolute(dir)
                .equals(ModelCatalog.canonicalOrAbsolute(new File(mActiveModelPath)));
    }

    private void initiateDownloadWithNetworkCheck(ModelCatalog.ModelSpec spec) {
        if (!mManager.hasActiveNetwork()) {
            Toast.makeText(this, Messages.NO_CONNECTION.get(), Toast.LENGTH_SHORT).show();
            return;
        }
        if (mWifiOnly && !mManager.isOnUnmeteredWifi()) {
            String approx = ModelCatalog.formatBytes(spec.estimatedSizeBytes);
            HyperSettingsUi.showConfirmDialog(
                    this,
                    mPalette,
                    Messages.MOBILE_DATA_TITLE.get(),
                    Messages.MOBILE_DATA_WARNING.format(spec.displayName, approx),
                    Messages.CONTINUE_DOWNLOAD.get(),
                    false,
                    () -> startDownloadNow(spec));
            return;
        }
        startDownloadNow(spec);
    }

    private void startDownloadNow(ModelCatalog.ModelSpec spec) {
        maybeRequestNotificationPermission();
        String err = mManager.startDownload(spec.id, mDownloadSource);
        if (err != null) {
            Toast.makeText(this, err, Toast.LENGTH_SHORT).show();
        }
    }

    private void maybeRequestNotificationPermission() {
        if (mRequestedNotifPerm) return;
        if (checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
                != PackageManager.PERMISSION_GRANTED) {
            mRequestedNotifPerm = true;
            requestPermissions(
                    new String[]{Manifest.permission.POST_NOTIFICATIONS},
                    REQ_POST_NOTIFICATIONS);
        }
    }

    private void confirmCancelDownload(ModelCatalog.ModelSpec spec) {
        HyperSettingsUi.showConfirmDialog(
                this,
                mPalette,
                Messages.CANCEL_DOWNLOAD_TITLE.format(spec.displayName),
                Messages.CANCEL_DOWNLOAD_WARNING.get(),
                Messages.STOP_DOWNLOAD.get(),
                true,
                () -> mManager.cancelDownload(spec.id));
    }

    private void showModelDetailSheet(ModelCatalog.ModelSpec spec) {
        showModelDetailSheet(spec, ModelCatalog.modelDir(this, spec));
    }

    private void showModelDetailSheet(ModelCatalog.ModelSpec spec, File dir) {
        State state = spec == null ? State.IDLE : mManager.getSnapshot(spec.id).state;
        String name = spec == null ? dir.getName() : spec.displayName;
        Uri source = LocalModels.source(dir);
        boolean installed = mModelSizes.containsKey(dir);
        boolean active = installed && isActivePath(dir);

        Dialog dialog = HyperSettingsUi.createBottomSheetDialog(this);
        TextView badge = null;
        if (active) {
            badge = HyperSettingsUi.createInlineBadge(this, mPalette, IN_USE.get(), false);
        } else if (spec != null && spec.badgeText != null) {
            badge = HyperSettingsUi.createInlineBadge(this, mPalette, spec.badgeText.get(), true);
        }
        LinearLayout sheet = HyperSettingsUi.createDetailSheet(this, mPalette, name, badge);

        TextView detail = HyperSettingsUi.createText(this,
                spec == null ? Messages.LOCAL_MODEL.get() : spec.detailDescription.get(),
                14f, 400, mPalette.textSecondary);
        detail.setLineSpacing(dp(3.5f), 1.0f);
        sheet.addView(detail, HyperSettingsUi.fullWidthParams(dp(10)));

        LinearLayout specBox = HyperSettingsUi.createSheetInfoBox(this, mPalette);
        if (spec != null) addSpecLine(specBox, Messages.QUANTIZATION.get(), spec.quantizationLabel);
        addSpecLine(specBox, Messages.STORAGE_USED.get(), installed
                ? ModelCatalog.formatBytes(mModelSizes.get(dir))
                : spec == null ? Messages.MISSING_FILES.get()
                        : Messages.APPROXIMATE.get() + ModelCatalog.formatBytes(spec.estimatedSizeBytes));
        if (spec != null) {
            addSpecLine(specBox, Messages.PEAK_MEMORY.get(), spec.peakRamLabel.get());
            addSpecLine(specBox, Messages.RESPONSE_TIME.get(), spec.speedLabel.get());
            if (spec.npuSummaryRamLabel != null) {
                addSpecLine(specBox, Messages.NPU_AFTER_SUMMARY.get(), spec.npuSummaryRamLabel.get());
            }
        }
        if (source != null) addPathLine(specBox, Messages.SOURCE_FOLDER.get(), LocalModels.sourceLabel(source));
        addPathLine(specBox, Messages.APP_STORAGE.get(), "files/" + getFilesDir().toPath().relativize(dir.toPath()));
        sheet.addView(specBox);
        if (spec != null && spec.measurementNote != null) {
            TextView note = HyperSettingsUi.createFooter(this, mPalette, spec.measurementNote.get());
            sheet.addView(note, HyperSettingsUi.fullWidthParams(dp(8)));
        }

        // Contextual actions
        LinearLayout actions = new LinearLayout(this);
        actions.setOrientation(LinearLayout.VERTICAL);
        boolean downloading = canPause(state);
        boolean resumable = state == State.PAUSED || state == State.FAILED;
        if (downloading || resumable) {
            if (downloading) {
                addActionButton(actions, dialog, Messages.PAUSE_DOWNLOAD.get(), CapsuleStyle.SECONDARY_GRAY,
                        () -> mManager.pauseDownload(spec.id));
            } else {
                addActionButton(actions, dialog, Messages.RESUME_DOWNLOAD.get(), CapsuleStyle.PRIMARY_BLUE,
                        () -> initiateDownloadWithNetworkCheck(spec));
            }
            addActionButton(actions, dialog, Messages.CLEAR_DOWNLOAD.get(), CapsuleStyle.DANGER_SOFT,
                    () -> confirmCancelDownload(spec));
        } else if (installed) {
            long sizeBytes = mModelSizes.get(dir);
            if (active) {
                addActionButton(actions, dialog, Messages.RELOAD_ENGINE.get(), CapsuleStyle.SOFT_BLUE,
                        this::reloadEngine);
            } else {
                addActionButton(actions, dialog, Messages.USE_MODEL.get(), CapsuleStyle.PRIMARY_BLUE,
                        () -> activateModel(dir, name));
            }
            addActionButton(actions, dialog, source == null
                    ? Messages.VIEW_MODEL_FOLDER.get() : Messages.VIEW_SOURCE_FOLDER.get(),
                    CapsuleStyle.SECONDARY_GRAY,
                    () -> new ModelFolderDialog(this, mPalette, source == null ? Uri.fromFile(dir) : source).show());
            String deleteText = (source != null || spec == null
                    ? Messages.DELETE_IMPORTED.get()
                    : Messages.DELETE_FILES.get())
                    + Messages.FREE_UP.format(ModelCatalog.formatBytes(sizeBytes));
            addActionButton(actions, dialog, deleteText, CapsuleStyle.DANGER_SOFT,
                    () -> confirmDeleteModel(dir, name, active));
        } else if (spec != null) {
            addActionButton(actions, dialog, Messages.DOWNLOAD_MODEL.get(), CapsuleStyle.PRIMARY_BLUE,
                    () -> initiateDownloadWithNetworkCheck(spec));
        }

        addActionButton(actions, dialog, Messages.CLOSE.get(), CapsuleStyle.SECONDARY_GRAY, null);
        sheet.addView(actions, HyperSettingsUi.fullWidthParams(dp(16)));
        android.widget.ScrollView scroll = new android.widget.ScrollView(this);
        scroll.addView(sheet);
        HyperSettingsUi.attachBottomSheetContent(this, dialog, scroll);
        dialog.show();
    }

    private void addPathLine(LinearLayout parent, String label, String path) {
        TextView caption = new TextView(this);
        caption.setPadding(0, dp(8), 0, dp(3));
        caption.setText(label);
        caption.setTextSize(12.5f);
        caption.setTextColor(mPalette.textSecondary);
        parent.addView(caption);
        TextView value = new TextView(this);
        value.setTextSize(13.5f);
        value.setTextColor(mPalette.textPrimary);
        value.setLineSpacing(dp(2), 1f);
        HyperSettingsUi.setPathText(value, path);
        parent.addView(value, HyperSettingsUi.fullWidthParams(0));
    }

    private void addSpecLine(LinearLayout parent, String label, String value) {
        LinearLayout line = HyperSettingsUi.createCenteredRow(this);

        TextView caption = HyperSettingsUi.createLabel(this, label, 12.5f, 400, mPalette.textSecondary);
        line.addView(caption, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        TextView content = HyperSettingsUi.createLabel(this, value, 12.5f, 500, mPalette.textPrimary);
        content.setGravity(Gravity.END);
        content.setMaxWidth(Math.min(dp(265), getResources().getDisplayMetrics().widthPixels / 2));
        line.addView(content);

        parent.addView(line, HyperSettingsUi.fullWidthParams(parent.getChildCount() == 0 ? 0 : dp(7)));
    }

    private void addActionButton(LinearLayout container, Dialog dialog, String label,
            CapsuleStyle style, Runnable action) {
        TextView button = HyperSettingsUi.createSheetButton(this, mPalette, label, style);
        button.setOnClickListener(view -> {
            dialog.dismiss();
            if (action != null) action.run();
        });
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        boolean closeOnly = action == null;
        if (closeOnly || container.getChildCount() > 0) lp.topMargin = dp(10);
        container.addView(button, lp);
    }

    private void confirmDeleteModel(File dir, String name, boolean wasActive) {
        String note = Messages.DELETE_COPY_WARNING.get();
        if (wasActive) {
            File fallback = ModelCatalog.modelDir(this, ModelCatalog.RECOMMENDED);
            note += !ModelCatalog.canonicalOrAbsolute(dir).equals(ModelCatalog.canonicalOrAbsolute(fallback))
                    && mModelSizes.containsKey(fallback)
                    ? Messages.SWITCH_BACK.format(ModelCatalog.RECOMMENDED.displayName)
                    : Messages.UNLOAD_AFTER_DELETE.get();
        }
        HyperSettingsUi.showConfirmDialog(
                this,
                mPalette,
                Messages.DELETE_MODEL_TITLE.format(name),
                note,
                Messages.DELETE.get(),
                true,
                () -> deleteModelAsync(dir, name));
    }

    private void deleteModelAsync(File dir, String name) {
        if (mSwitchBusy) return;
        mSwitchBusy = true;
        new Thread(() -> {
            String message;
            try {
                Bundle config = getContentResolver().call(HyperSettingsUi.PROVIDER, "get_config", null, null);
                if (config == null) throw new java.io.IOException(Messages.READ_MODEL_FAILED.get());
                File current = new File(config.getString(Config.KEY_MODEL_PATH, Config.DEFAULT_MODEL_PATH));
                boolean active = ModelCatalog.canonicalOrAbsolute(current).equals(ModelCatalog.canonicalOrAbsolute(dir));
                if (active) {
                    try {
                        getContentResolver().call(HyperSettingsUi.PROVIDER, Config.METHOD_RESET_ENGINE, null, null);
                    } catch (RuntimeException ignored) {
                    }
                }
                boolean cleared = LocalModels.deleteCopy(this, dir);
                if (active) {
                    Bundle input = new Bundle();
                    input.putString(Config.KEY_MODEL_PATH, ModelCatalog.modelDir(this, ModelCatalog.RECOMMENDED).getAbsolutePath());
                    Bundle result = getContentResolver().call(HyperSettingsUi.PROVIDER, Config.METHOD_SET_MODEL_PATH, null, input);
                    if (result == null || !"0".equals(result.getString("status")))
                        throw new java.io.IOException(Messages.REMOVED_RESET_FAILED.get());
                }
                message = cleared ? Messages.DELETED_PREFIX.get() + name : Messages.CACHE_LEFT.get();
            } catch (java.io.IOException | RuntimeException error) {
                message = Messages.DELETE_FAILED.get() + error.getLocalizedMessage();
            }
            String resultMessage = message;
            runOnUiThread(() -> {
                mSwitchBusy = false;
                if (isFinishing() || isDestroyed()) return;
                Toast.makeText(this, resultMessage, Toast.LENGTH_SHORT).show();
                refreshConfigAndUi();
            });
        }, "LocalAiNotif-delete-model").start();
    }

    private void activateModel(File dir, String displayName) {
        if (mSwitchBusy) return;
        if (!mModelSizes.containsKey(dir)) {
            Toast.makeText(this, Messages.INCOMPLETE_FILES.get(), Toast.LENGTH_SHORT).show();
            return;
        }
        mSwitchBusy = true;
        new Thread(() -> {
            Bundle res = null;
            try {
                Bundle input = new Bundle();
                input.putString(Config.KEY_MODEL_PATH, dir.getAbsolutePath());
                if (ModelCatalog.isModelDirValid(dir)) {
                    res = getContentResolver().call(HyperSettingsUi.PROVIDER, Config.METHOD_SET_MODEL_PATH, null, input);
                }
                if (res != null && !"0".equals(res.getString("status"))) {
                    res = null;
                }
            } catch (RuntimeException ignored) {
            }
            Bundle finalRes = res;
            runOnUiThread(() -> {
                mSwitchBusy = false;
                if (isFinishing() || isDestroyed()) return;
                if (finalRes != null) {
                    applyConfig(finalRes, false);
                    Toast.makeText(this, Messages.SWITCHED_TO.get() + displayName,
                            Toast.LENGTH_SHORT).show();
                } else {
                    Toast.makeText(this, Messages.SWITCH_FAILED.get(), Toast.LENGTH_SHORT).show();
                }
            });
        }, "LocalAiNotif-activate-model").start();
    }

    private void reloadEngine() {
        boolean shouldPreload = mAlwaysLoadModel;
        new Thread(() -> {
            boolean ok = false;
            try {
                Bundle input = new Bundle();
                input.putBoolean(Config.KEY_RESET_PRELOAD, shouldPreload);
                input.putBoolean(Config.KEY_CLEAR_TRIPPED_BACKENDS, true);
                Bundle res = getContentResolver().call(HyperSettingsUi.PROVIDER, Config.METHOD_RESET_ENGINE, null, input);
                ok = res != null && "0".equals(res.getString("status"));
            } catch (RuntimeException ignored) {
            }
            boolean finalOk = ok;
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()) return;
                String okMsg = shouldPreload
                        ? Messages.ENGINE_RELOADING.get()
                        : Messages.ENGINE_UNLOADED.get();
                Toast.makeText(
                        this,
                        finalOk ? okMsg : Messages.RELOAD_FAILED.get(),
                        Toast.LENGTH_SHORT).show();
                refreshConfigAndUi();
            });
        }, "LocalAiNotif-reset-engine").start();
    }

    private void showSourceMenu() {
        if (mSourceRow == null) return;
        List<HyperSettingsUi.ChoiceItem> items = Arrays.asList(
                new HyperSettingsUi.ChoiceItem(Messages.SOURCE_MODELSCOPE.get(), Messages.SOURCE_MODELSCOPE_HINT.get()),
                new HyperSettingsUi.ChoiceItem("HF-Mirror", Messages.SOURCE_MIRROR_HINT.get()),
                new HyperSettingsUi.ChoiceItem("Hugging Face", Messages.SOURCE_HF_HINT.get())
        );
        int selected = Math.max(0, DOWNLOAD_SOURCES.indexOf(mDownloadSource));
        HyperSettingsUi.showChoiceMenu(this, mPalette, mSourceRow.row, items, selected, idx -> {
            String target = DOWNLOAD_SOURCES.get(idx);
            if (target.equals(mDownloadSource)) return;
            Bundle delta = new Bundle();
            delta.putString(Config.KEY_DOWNLOAD_SOURCE, target);
            saveDownloadPrefs(delta, () -> {
                mDownloadSource = target;
                renderSourceRow();
            }, null);
        });
    }

    private void refreshConfigAndUi() {
        int generation = ++mInventoryGeneration;
        new Thread(() -> {
            List<File> localModels = LocalModels.list(this);
            Bundle result = HyperSettingsUi.callGetConfig(this);
            Map<File, Long> sizes = new HashMap<>();
            for (File model : localModels) sizes.put(model, ModelCatalog.directorySizeBytes(model));
            File active = new File(result == null ? Config.DEFAULT_MODEL_PATH
                    : result.getString(Config.KEY_MODEL_PATH, Config.DEFAULT_MODEL_PATH));
            if (!sizes.containsKey(active) && ModelCatalog.isModelDirValid(active)) {
                sizes.put(active, ModelCatalog.directorySizeBytes(active));
            }
            long available = ModelCatalog.availableStorageBytes(this);
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed() || generation != mInventoryGeneration) return;
                mLocalModels = localModels;
                mModelSizes = sizes;
                mAvailableBytes = available;
                if (result != null) {
                    applyConfig(result, false);
                } else {
                    buildLocalRows();
                    renderAll();
                }
            });
        }, "LocalAiNotif-model-load-cfg").start();
    }

    private void saveDownloadPrefs(Bundle delta, Runnable onSuccess, Runnable onFailure) {
        HyperSettingsUi.saveConfigAsync(
                this, null, "LocalAiNotif-model-save-cfg", delta,
                result -> {
                    applyConfig(result, true);
                    if (onSuccess != null) onSuccess.run();
                },
                onFailure,
                Messages.SAVE_DOWNLOAD_FAILED.get());
    }

    private void applyConfig(Bundle config, boolean animate) {
        mActiveModelPath = config.getString(Config.KEY_MODEL_PATH, Config.DEFAULT_MODEL_PATH);
        mEngineLoaded = config.getBoolean(Config.KEY_ENGINE_LOADED, false);
        mEngineLoading = config.getBoolean(Config.KEY_ENGINE_LOADING, false);
        mActiveBackend = config.getString(Config.KEY_ACTIVE_BACKEND, "");
        mHexagonArch = config.getInt(Config.KEY_HEXAGON_ARCH, 0);
        mFallbackReason = config.getString(Config.KEY_BACKEND_FALLBACK_REASON, "");
        mAlwaysLoadModel = config.getBoolean(Config.KEY_ALWAYS_LOAD_MODEL, Config.DEFAULT_ALWAYS_LOAD_MODEL);
        mDownloadSource = config.getString(Config.KEY_DOWNLOAD_SOURCE, Config.DEFAULT_DOWNLOAD_SOURCE);
        mWifiOnly = config.getBoolean(Config.KEY_WIFI_ONLY_DOWNLOAD, Config.DEFAULT_WIFI_ONLY_DOWNLOAD);
        if (mWifiOnlyRow != null && !mWifiOnlyRow.isBusy()) {
            mWifiOnlyRow.toggle.setChecked(mWifiOnly, animate);
        }
        buildLocalRows();
        renderAll();
    }

    private void renderAll() {
        renderImportStatus();
        renderStatusCard();
        renderSourceRow();
        for (ModelRowHolder holder : mRowHolders.values()) renderModelRow(holder);
    }

    private void renderStatusCard() {
        File activeDir = new File(mActiveModelPath);
        boolean ready = mModelSizes.containsKey(activeDir);
        ModelCatalog.ModelSpec matched = ModelCatalog.findByPath(this, mActiveModelPath);

        if (ready) {
            long sizeBytes = mModelSizes.get(activeDir);
            String title = matched != null ? matched.displayName : activeDir.getName();
            mStatusDot.setColor(mPalette.statusReady);
            mStatusTitle.setText(title);
            mStatusBadge.setText(IN_USE.get());
            HyperSettingsUi.applyCapsuleStyle(
                    this, mPalette, mStatusBadge, CapsuleStyle.SOFT_GREEN_TAG, 12f);
            String engineNote;
            if (mEngineLoading) {
                engineNote = Messages.ENGINE_LOADING.get();
            } else if (mEngineLoaded) {
                String activeLabel = Config.formatActiveBackendLabel(mActiveBackend, mHexagonArch);
                String backendTag = activeLabel.isEmpty() ? "" : " · " + activeLabel;
                engineNote = (mAlwaysLoadModel
                        ? Messages.ENGINE_RESIDENT.get()
                        : Messages.ENGINE_ON_DEMAND.get()) + backendTag;
            } else {
                engineNote = mAlwaysLoadModel
                        ? Messages.ENGINE_WAITING.get()
                        : Messages.ENGINE_LOAD_ON_NOTIFICATION.get();
            }
            String fallbackNote = mFallbackReason != null && !mFallbackReason.isEmpty()
                    ? UiText.inParentheses(mFallbackReason)
                    : "";
            String prefix = matched != null ? "" : Messages.CUSTOM_MODEL.get();
            mStatusDesc.setText(prefix + engineNote + fallbackNote
                    + Messages.MODEL_DISK_SIZE.format(ModelCatalog.formatBytes(sizeBytes)));
        } else {
            mStatusDot.setColor(mPalette.statusWarn);
            mStatusTitle.setText(Messages.NO_MODEL_SELECTED.get());
            mStatusBadge.setText(Messages.NOT_DOWNLOADED.get());
            HyperSettingsUi.applyCapsuleStyle(
                    this, mPalette, mStatusBadge, CapsuleStyle.SOFT_AMBER_TAG, 12f);
            mStatusDesc.setText(mLocalModels.isEmpty() ? Messages.IMPORT_OR_DOWNLOAD.get()
                    : Messages.CHOOSE_LOCAL_MODEL.get());
        }

        long avail = mAvailableBytes;
        if (avail >= 0L) {
            mStorageText.setText(Messages.AVAILABLE_STORAGE.get() + ModelCatalog.formatBytes(avail));
            mStorageText.setVisibility(View.VISIBLE);
        } else {
            mStorageText.setVisibility(View.GONE);
        }
    }

    private void renderSourceRow() {
        if (mSourceRow == null) return;
        mSourceRow.value.setText(ModelCatalog.sourceDisplayName(mDownloadSource));
        mSourceRow.value.setVisibility(View.VISIBLE);
        mSourceRow.summary.setText(ModelCatalog.sourceDisplaySubtitle(mDownloadSource));
        mSourceRow.summary.setVisibility(View.VISIBLE);
    }

    private void renderModelRow(ModelRowHolder holder) {
        ModelCatalog.ModelSpec spec = holder.spec;
        ModelDownloadManager.Snapshot snap = mManager.getSnapshot(spec.id);
        boolean verifying = snap.state == State.VERIFYING;
        holder.actionBtn.setEnabled(!verifying);
        holder.progressTray.setVisibility(snap.state == State.IDLE ? View.GONE : View.VISIBLE);

        int textColor = mPalette.textSecondary;
        String speed = "";
        switch (snap.state) {
            case IDLE -> {
                File dir = ModelCatalog.modelDir(this, spec);
                Long size = mModelSizes.get(dir);
                if (size == null) {
                    holder.meta.setText(spec.specFootnote.get());
                    setModelAction(holder, Messages.DOWNLOAD_BUTTON.get(), CapsuleStyle.SOFT_BLUE);
                } else {
                    holder.meta.setText(Messages.MODEL_DOWNLOAD_SIZE.format(ModelCatalog.formatBytes(size)));
                    boolean active = isActivePath(dir);
                    setModelAction(holder, active ? IN_USE.get() : Messages.ENABLE.get(),
                            active ? CapsuleStyle.SOFT_GREEN_TAG : CapsuleStyle.SOFT_BLUE);
                }
                return;
            }
            case FETCHING_META -> {
                setModelAction(holder, Messages.PAUSE.get(), CapsuleStyle.SECONDARY_GRAY);
                holder.progressBar.setState(0, true, false);
                holder.progressText.setText(Messages.GETTING_FILE_LIST.format(ModelCatalog.sourceDisplayName(snap.source)));
            }
            case DOWNLOADING -> {
                setModelAction(holder, Messages.PAUSE.get(), CapsuleStyle.SECONDARY_GRAY);
                holder.progressBar.setState(snap.progressPercent(), snap.totalBytes <= 0L, false);
                String filePart = snap.totalFiles > 0
                        ? Messages.FILE_PROGRESS.format(snap.completedFiles, snap.totalFiles) : "";
                holder.progressText.setText(downloadSizeText(snap) + filePart);
                speed = ModelCatalog.formatSpeed(snap.speedBytesPerSec);
            }
            case VERIFYING -> {
                setModelAction(holder, Messages.VERIFYING.get(), CapsuleStyle.SECONDARY_GRAY);
                holder.progressBar.setState(100, true, false);
                holder.progressText.setText(Messages.VERIFYING_FILES.get());
                textColor = mPalette.accent;
            }
            case PAUSED, FAILED -> {
                boolean failed = snap.state == State.FAILED;
                setModelAction(holder, failed ? Messages.RETRY.get() : Messages.RESUME.get(), CapsuleStyle.PRIMARY_BLUE);
                holder.progressBar.setState(snap.progressPercent(), false, true);
                if (failed) {
                    holder.progressText.setText(snap.errorMessage != null ? snap.errorMessage.get() : Messages.DOWNLOAD_FAILED_RETRY.get());
                    textColor = mPalette.danger;
                } else {
                    holder.progressText.setText(Messages.PAUSED_PREFIX.get() + downloadSizeText(snap));
                }
            }
        }
        holder.meta.setText(spec.specFootnote.get());
        holder.progressText.setTextColor(textColor);
        holder.speedText.setText(speed);
        holder.cancelLink.setVisibility(verifying ? View.GONE : View.VISIBLE);
    }

    private void setModelAction(ModelRowHolder holder, String label, CapsuleStyle style) {
        holder.actionBtn.setText(label);
        HyperSettingsUi.applyCapsuleStyle(this, mPalette, holder.actionBtn, style, 16f);
    }

    private static String downloadSizeText(ModelDownloadManager.Snapshot snap) {
        return ModelCatalog.formatBytes(snap.downloadedBytes) + " / " + ModelCatalog.formatBytes(snap.totalBytes);
    }

    private int dp(float value) {
        return HyperSettingsUi.dp(this, value);
    }
}
