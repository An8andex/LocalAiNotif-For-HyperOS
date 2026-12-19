package io.github.internetbugs.localainotif;

import static io.github.internetbugs.localainotif.UiText.fmt;
import static io.github.internetbugs.localainotif.UiText.tr;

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
    private static final UiText IN_USE = new UiText("使用中", "In use");
    private static final UiText IMPORT_HINT = new UiText("选择包含 config.json 的 MNN 模型文件夹",
            "Choose an MNN model folder containing config.json");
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
                this, mPalette, UiText.MODELS.get(), true);
        LinearLayout content = shell.content;

        // 1. Current on-device status card
        LinearLayout statusCard = HyperSettingsUi.createGroupCard(this, mPalette, 0);
        statusCard.setPadding(dp(16), dp(16), dp(16), dp(16));

        LinearLayout statusHeader = HyperSettingsUi.createCenteredRow(this);

        mStatusDot = new HyperSettingsUi.StatusDotView(this, mPalette.statusWarn);
        LinearLayout.LayoutParams dotLp = new LinearLayout.LayoutParams(dp(8), dp(8));
        dotLp.setMarginEnd(dp(8));
        statusHeader.addView(mStatusDot, dotLp);

        mStatusTitle = HyperSettingsUi.createLabel(this, tr("检测模型中…", "Checking models…"), 17f, 500, mPalette.textPrimary);
        statusHeader.addView(mStatusTitle, HyperSettingsUi.weightedParams(dp(8)));

        mStatusBadge = HyperSettingsUi.createCapsuleButton(
                this, mPalette, UiText.NOT_DOWNLOADED.get(), CapsuleStyle.SOFT_AMBER_TAG);
        mStatusBadge.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
        mStatusBadge.setMinWidth(0);
        mStatusBadge.setMinimumHeight(dp(24));
        mStatusBadge.setPadding(dp(10), 0, dp(10), 0);
        statusHeader.addView(mStatusBadge, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, dp(24)));

        statusCard.addView(statusHeader);

        mStatusDesc = HyperSettingsUi.createText(this, tr("正在检查应用私有目录中的 MNN 模型…",
                "Looking for MNN models in app storage…"),
                13.5f, 400, mPalette.textSecondary);
        mStatusDesc.setLineSpacing(dp(3), 1.0f);
        statusCard.addView(mStatusDesc, HyperSettingsUi.fullWidthParams(dp(8)));

        mStorageText = HyperSettingsUi.createLabel(this, null, 12.5f, 400, mPalette.textTertiary);
        statusCard.addView(mStorageText, HyperSettingsUi.fullWidthParams(dp(6)));

        content.addView(statusCard);

        content.addView(HyperSettingsUi.createSmallTitle(this, mPalette, tr("设备上的模型", "On this device"), 18));
        mLocalCard = HyperSettingsUi.createGroupCard(this, mPalette, 0);
        content.addView(mLocalCard);

        // 2. Preset models grouped card
        mCatalogTitle = HyperSettingsUi.createSmallTitle(this, mPalette, tr("可下载模型", "Available to download"), 18);
        content.addView(mCatalogTitle);
        mCatalogCard = HyperSettingsUi.createGroupCard(this, mPalette, 0);
        content.addView(mCatalogCard);
        for (ModelCatalog.ModelSpec spec : ModelCatalog.PRESETS) {
            mRowHolders.put(spec.id, buildModelRow(spec));
        }
        buildLocalRows();
        renderImportStatus();

        // 3. Download preferences grouped card
        content.addView(HyperSettingsUi.createSmallTitle(this, mPalette, tr("下载设置", "Download settings"), 18));
        LinearLayout prefCard = HyperSettingsUi.createGroupCard(this, mPalette, 0);

        mSourceRow = HyperSettingsUi.createDropdownRow(
                this,
                mPalette,
                tr("下载源", "Download source"),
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
                tr("仅在 Wi-Fi 下下载", "Download over Wi-Fi only"),
                tr("使用移动网络开始下载前弹出确认，避免消耗大额流量。", "Ask before using mobile data for large downloads."),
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
                tr("模型仅保存在本机。下载可在后台继续，切换模型后会自动重载推理引擎。",
                        "Models stay on this device. Downloads can continue in the background. Switching models reloads the inference engine automatically.")));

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
                        dir.getName(), null, selected ? IN_USE.get() : tr("已导入", "Imported"), false,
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
        mImportRow = HyperSettingsUi.createNavRow(this, mPalette, tr("导入本地模型", "Import local model"),
                IMPORT_HINT.get(), null, false, mLocalModels.isEmpty(), true);
        mImportRow.row.setOnClickListener(view -> {
            Intent pick = new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE);
            try {
                startActivityForResult(pick, REQ_MODEL_FOLDER);
            } catch (android.content.ActivityNotFoundException error) {
                Toast.makeText(this, tr("无法打开系统文件选择器",
                        "Couldn’t open the file picker"), Toast.LENGTH_SHORT).show();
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
                ? tr("正在复制模型文件…", "Copying model files…") : IMPORT_HINT.get());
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
                this, mPalette, tr("下载", "Download"), CapsuleStyle.SOFT_BLUE);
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

        TextView cancelLink = HyperSettingsUi.createLabel(this, UiText.CANCEL.get(), 12.5f, 500, mPalette.textSecondary);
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
            Toast.makeText(this, tr("当前无网络连接，请检查网络后重试",
                    "No connection. Check your network and try again."), Toast.LENGTH_SHORT).show();
            return;
        }
        if (mWifiOnly && !mManager.isOnUnmeteredWifi()) {
            String approx = ModelCatalog.formatBytes(spec.estimatedSizeBytes);
            HyperSettingsUi.showConfirmDialog(
                    this,
                    mPalette,
                    tr("当前使用移动网络", "Use mobile data?"),
                    fmt("已开启「仅在 Wi-Fi 下下载」。继续下载 %s 预计消耗约 %s 移动流量。",
                            "Wi-Fi only is on. Downloading %s will use about %s of mobile data.",
                            spec.displayName, approx),
                    tr("继续下载", "Continue"),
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
                fmt("取消下载 %s？", "Cancel the download of %s?", spec.displayName),
                tr("取消后会删除已下载的临时缓存文件，后续需重新下载。",
                        "This deletes the partial download. You’ll need to start over next time."),
                tr("取消下载", "Stop download"),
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
                spec == null ? tr("本机 MNN 模型", "Local MNN model") : spec.detailDescription.get(),
                14f, 400, mPalette.textSecondary);
        detail.setLineSpacing(dp(3.5f), 1.0f);
        sheet.addView(detail, HyperSettingsUi.fullWidthParams(dp(10)));

        LinearLayout specBox = HyperSettingsUi.createSheetInfoBox(this, mPalette);
        if (spec != null) addSpecLine(specBox, tr("量化格式", "Quantization"), spec.quantizationLabel);
        addSpecLine(specBox, tr("磁盘占用", "Storage used"), installed
                ? ModelCatalog.formatBytes(mModelSizes.get(dir))
                : spec == null ? tr("文件缺失", "Files missing")
                        : tr("约 ", "About ") + ModelCatalog.formatBytes(spec.estimatedSizeBytes));
        if (spec != null) {
            addSpecLine(specBox, tr("推理峰值内存", "Peak memory"), spec.peakRamLabel.get());
            addSpecLine(specBox, tr("响应速度", "Response time"), spec.speedLabel.get());
            if (spec.npuSummaryRamLabel != null) {
                addSpecLine(specBox, tr("NPU 摘要后内存", "NPU memory after summary"), spec.npuSummaryRamLabel.get());
            }
        }
        if (source != null) addPathLine(specBox, tr("原文件夹", "Original folder"), LocalModels.sourceLabel(source));
        addPathLine(specBox, tr("模块保存位置", "App storage"), "files/" + getFilesDir().toPath().relativize(dir.toPath()));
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
                addActionButton(actions, dialog, tr("暂停下载", "Pause download"), CapsuleStyle.SECONDARY_GRAY,
                        () -> mManager.pauseDownload(spec.id));
            } else {
                addActionButton(actions, dialog, tr("继续下载", "Resume download"), CapsuleStyle.PRIMARY_BLUE,
                        () -> initiateDownloadWithNetworkCheck(spec));
            }
            addActionButton(actions, dialog, tr("取消并清理缓存", "Cancel and clear cache"), CapsuleStyle.DANGER_SOFT,
                    () -> confirmCancelDownload(spec));
        } else if (installed) {
            long sizeBytes = mModelSizes.get(dir);
            if (active) {
                addActionButton(actions, dialog, tr("重载推理引擎", "Reload engine"), CapsuleStyle.SOFT_BLUE,
                        this::reloadEngine);
            } else {
                addActionButton(actions, dialog, tr("设为当前模型", "Use this model"), CapsuleStyle.PRIMARY_BLUE,
                        () -> activateModel(dir, name));
            }
            addActionButton(actions, dialog, source == null
                    ? tr("查看模型文件夹", "View model folder") : tr("查看原文件夹", "View original folder"),
                    CapsuleStyle.SECONDARY_GRAY,
                    () -> new ModelFolderDialog(this, mPalette, source == null ? Uri.fromFile(dir) : source).show());
            String deleteText = (source != null || spec == null
                    ? tr("删除导入的模型", "Delete imported model")
                    : tr("删除模型文件", "Delete model files"))
                    + fmt("（释放 %s）", " (free up %s)", ModelCatalog.formatBytes(sizeBytes));
            addActionButton(actions, dialog, deleteText, CapsuleStyle.DANGER_SOFT,
                    () -> confirmDeleteModel(dir, name, active));
        } else if (spec != null) {
            addActionButton(actions, dialog, tr("下载此模型", "Download model"), CapsuleStyle.PRIMARY_BLUE,
                    () -> initiateDownloadWithNetworkCheck(spec));
        }

        addActionButton(actions, dialog, UiText.CLOSE.get(), CapsuleStyle.SECONDARY_GRAY, null);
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
        button.setMinimumHeight(dp(46));
        boolean closeOnly = action == null;
        if (closeOnly || container.getChildCount() > 0) lp.topMargin = dp(10);
        container.addView(button, lp);
    }

    private void confirmDeleteModel(File dir, String name, boolean wasActive) {
        String note = tr("仅删除模块保存的副本，手机上的原文件夹和文件会保留。",
                "Only the app’s copy will be deleted. Your original folder and files will stay on the device.");
        if (wasActive) {
            File fallback = ModelCatalog.modelDir(this, ModelCatalog.RECOMMENDED);
            note += !ModelCatalog.canonicalOrAbsolute(dir).equals(ModelCatalog.canonicalOrAbsolute(fallback))
                    && mModelSizes.containsKey(fallback)
                    ? fmt("删除后将切回 %s。", " The app will switch back to %s.", ModelCatalog.RECOMMENDED.displayName)
                    : tr("删除后当前模型将卸载。", " The current model will be unloaded.");
        }
        HyperSettingsUi.showConfirmDialog(
                this,
                mPalette,
                fmt("删除 %s？", "Delete %s?", name),
                note,
                tr("删除", "Delete"),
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
                if (config == null) throw new java.io.IOException(tr("无法读取当前模型",
                        "Couldn’t read the current model"));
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
                        throw new java.io.IOException(tr("副本已移除，重置引擎失败",
                                "Copy removed, but the engine couldn’t be reset"));
                }
                message = cleared ? tr("已删除 ", "Deleted ") + name : tr("已移除模型，部分缓存待清理",
                        "Model removed. Some cached files remain.");
            } catch (java.io.IOException | RuntimeException error) {
                message = tr("删除操作未完成：", "Couldn’t finish deleting the model. ") + error.getLocalizedMessage();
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
            Toast.makeText(this, tr("模型文件不完整，请重新下载",
                    "Incomplete model files. Download the model again."), Toast.LENGTH_SHORT).show();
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
                    Toast.makeText(this, tr("已切换至 ", "Switched to ") + displayName,
                            Toast.LENGTH_SHORT).show();
                } else {
                    Toast.makeText(this, tr("切换模型失败", "Couldn’t switch models"), Toast.LENGTH_SHORT).show();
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
                        ? tr("已重置引擎，正在重新加载模型", "Engine reset. Reloading model…")
                        : tr("已释放旧引擎，下次推理时自动重新加载", "Engine unloaded. It will reload on the next request.");
                Toast.makeText(
                        this,
                        finalOk ? okMsg : tr("重载引擎失败", "Couldn’t reload the engine"),
                        Toast.LENGTH_SHORT).show();
                refreshConfigAndUi();
            });
        }, "LocalAiNotif-reset-engine").start();
    }

    private void showSourceMenu() {
        if (mSourceRow == null) return;
        List<HyperSettingsUi.ChoiceItem> items = Arrays.asList(
                new HyperSettingsUi.ChoiceItem(tr("魔搭社区（ModelScope）", "ModelScope"), tr("国内高速直连，推荐默认使用",
                        "Direct connection in China (recommended)")),
                new HyperSettingsUi.ChoiceItem("HF-Mirror", tr("Hugging Face 国内镜像站",
                        "Hugging Face mirror in China")),
                new HyperSettingsUi.ChoiceItem("Hugging Face", tr("官方源，需稳定国际网络",
                        "Official source. Requires a reliable connection."))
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
                tr("无法保存下载设置", "Couldn’t save download settings"));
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
                engineNote = tr("正在加载推理引擎至内存", "Loading the inference engine");
            } else if (mEngineLoaded) {
                String activeLabel = Config.formatActiveBackendLabel(mActiveBackend, mHexagonArch);
                String backendTag = activeLabel.isEmpty() ? "" : " · " + activeLabel;
                engineNote = (mAlwaysLoadModel
                        ? tr("推理引擎已常驻内存就绪", "Engine ready and kept in memory")
                        : tr("推理引擎已按需加载（空闲 3 分钟自动释放）",
                                "Loaded on demand. Memory is freed after 3 minutes of inactivity")) + backendTag;
            } else {
                engineNote = mAlwaysLoadModel
                        ? tr("已开启始终加载，等待引擎常驻就绪", "Waiting for the engine to load and stay in memory")
                        : tr("文件已就绪，收到通知时按需加载并在空闲 3 分钟后释放",
                                "Ready to load when a notification arrives. Memory is freed after 3 minutes of inactivity");
            }
            String fallbackNote = mFallbackReason != null && !mFallbackReason.isEmpty()
                    ? UiText.inParentheses(mFallbackReason)
                    : "";
            String prefix = matched != null ? "" : tr("检测到自定义本地模型，", "Custom model · ");
            mStatusDesc.setText(prefix + engineNote + fallbackNote
                    + fmt("，占用 %s。", " · %s on disk", ModelCatalog.formatBytes(sizeBytes)));
        } else {
            mStatusDot.setColor(mPalette.statusWarn);
            mStatusTitle.setText(tr("未部署端侧模型", "No model selected"));
            mStatusBadge.setText(UiText.NOT_DOWNLOADED.get());
            HyperSettingsUi.applyCapsuleStyle(
                    this, mPalette, mStatusBadge, CapsuleStyle.SOFT_AMBER_TAG, 12f);
            mStatusDesc.setText(mLocalModels.isEmpty() ? tr("导入本地模型或下载预设模型，即可启用通知分类与 AI 摘要。",
                    "Import or download a model to classify and summarize notifications.")
                    : tr("请选择设备上的模型，用于通知分类与 AI 摘要。",
                            "Select a model on this device to classify and summarize notifications."));
        }

        long avail = mAvailableBytes;
        if (avail >= 0L) {
            mStorageText.setText(tr("设备可用存储 ", "Available storage · ") + ModelCatalog.formatBytes(avail));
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
                    setModelAction(holder, tr("下载", "Download"), CapsuleStyle.SOFT_BLUE);
                } else {
                    holder.meta.setText(fmt("已下载 %s，点击查看说明或管理",
                            "%s downloaded. Tap to view details or manage.", ModelCatalog.formatBytes(size)));
                    boolean active = isActivePath(dir);
                    setModelAction(holder, active ? IN_USE.get() : tr("启用", "Enable"),
                            active ? CapsuleStyle.SOFT_GREEN_TAG : CapsuleStyle.SOFT_BLUE);
                }
                return;
            }
            case FETCHING_META -> {
                setModelAction(holder, tr("暂停", "Pause"), CapsuleStyle.SECONDARY_GRAY);
                holder.progressBar.setState(0, true, false);
                holder.progressText.setText(fmt("正在从 %s 获取文件清单…", "Getting file list from %s…",
                        ModelCatalog.sourceDisplayName(snap.source)));
            }
            case DOWNLOADING -> {
                setModelAction(holder, tr("暂停", "Pause"), CapsuleStyle.SECONDARY_GRAY);
                holder.progressBar.setState(snap.progressPercent(), snap.totalBytes <= 0L, false);
                String filePart = snap.totalFiles > 0
                        ? fmt("（%d/%d 文件）", " (%d/%d files)", snap.completedFiles, snap.totalFiles) : "";
                holder.progressText.setText(downloadSizeText(snap) + filePart);
                speed = ModelCatalog.formatSpeed(snap.speedBytesPerSec);
            }
            case VERIFYING -> {
                setModelAction(holder, UiText.VERIFYING.get(), CapsuleStyle.SECONDARY_GRAY);
                holder.progressBar.setState(100, true, false);
                holder.progressText.setText(tr("正在校验模型文件完整性…", "Verifying model files…"));
                textColor = mPalette.accent;
            }
            case PAUSED, FAILED -> {
                boolean failed = snap.state == State.FAILED;
                setModelAction(holder, failed ? tr("重试", "Retry") : tr("继续", "Resume"), CapsuleStyle.PRIMARY_BLUE);
                holder.progressBar.setState(snap.progressPercent(), false, true);
                if (failed) {
                    holder.progressText.setText(snap.errorMessage != null ? snap.errorMessage.get() : tr("下载失败，可点击重试",
                            "Download failed. Tap to retry."));
                    textColor = mPalette.danger;
                } else {
                    holder.progressText.setText(tr("已暂停，", "Paused · ") + downloadSizeText(snap));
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
