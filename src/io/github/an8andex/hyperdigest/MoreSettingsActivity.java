package io.github.an8andex.hyperdigest;

import android.app.Activity;
import android.content.Intent;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.os.Bundle;
import android.view.HapticFeedbackConstants;
import android.view.View;
import android.widget.LinearLayout;

import java.io.File;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.Executor;
import java.util.concurrent.Executors;

/** HyperOS settings hub for local models, inference, and general options. */
public final class MoreSettingsActivity extends Activity {
    private static final Executor OPTION_IO = Executors.newSingleThreadExecutor();

    private HyperSettingsUi.Palette mPalette;
    private HyperSettingsUi.NavRowParts mModelRow;
    private HyperSettingsUi.NavRowParts mInferenceRow;
    private HyperSettingsUi.NavRowParts mApiRow;
    private LinearLayout mModelCard;
    private LinearLayout mGeneralCard;
    private HyperSettingsUi.NavRowParts mIdleRow;
    private HyperSettingsUi.SwitchRowParts mAiGlowRow;
    private HyperSettingsUi.NavRowParts mDigestRow;
    private View mModelDivider;
    private View mApiDivider;
    private HyperSettingsUi.NavRowParts mGlowStyleRow;
    private ModuleLanguageRow mLanguageRow;

    private boolean mGlowStyleBusy;
    private String mInferenceEngine = Config.DEFAULT_INFERENCE_ENGINE;
    private String mGlowStyle = Config.DEFAULT_GLOW_STYLE;
    private Bundle mLastConfig;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        boolean isDark = HyperSettingsUi.applyTheme(this);
        super.onCreate(savedInstanceState);

        mPalette = HyperSettingsUi.Palette.of(isDark);
        HyperSettingsUi.configureEdgeToEdge(this, mPalette);

        Bundle state = savedInstanceState != null ? savedInstanceState : Bundle.EMPTY;
        mInferenceEngine = Config.sanitizeInferenceEngine(
                state.getString(Config.KEY_INFERENCE_ENGINE, Config.DEFAULT_INFERENCE_ENGINE));
        mGlowStyle = Config.sanitizeGlowStyle(
                state.getString(Config.KEY_GLOW_STYLE, Config.DEFAULT_GLOW_STYLE));

        setContentView(buildContentView());
    }

    @Override
    protected void onResume() {
        super.onResume();
        refreshConfigFromProvider();
    }

    @Override
    protected void onSaveInstanceState(Bundle outState) {
        super.onSaveInstanceState(outState);
        outState.putString(Config.KEY_INFERENCE_ENGINE, mInferenceEngine);
        outState.putString(Config.KEY_GLOW_STYLE, mGlowStyle);
    }

    private View buildContentView() {
        String pageTitle = Messages.MORE_SETTINGS.get();
        setTitle(pageTitle);
        HyperSettingsUi.PageShell shell = HyperSettingsUi.buildPageShell(
                this, mPalette, pageTitle, true);
        LinearLayout content = shell.content;

        content.addView(HyperSettingsUi.createSmallTitle(
                this, mPalette, Messages.MODELS.get(), 2));
        LinearLayout modelCard = HyperSettingsUi.createGroupCard(this, mPalette, 0);
        mModelCard = modelCard;

        mModelRow = HyperSettingsUi.createNavRow(
                this,
                mPalette,
                Messages.MODEL_MANAGEMENT.get(),
                Messages.MODEL_MANAGEMENT_HINT.get(),
                Messages.CHECKING_SHORT.get(),
                true,
                true,
                false);
        mModelRow.row.setOnClickListener(v ->
                startActivity(new Intent(this, ModelDownloadActivity.class)));
        modelCard.addView(mModelRow.row);
        mModelDivider = HyperSettingsUi.createInsetDivider(this, mPalette);
        modelCard.addView(mModelDivider);

        mInferenceRow = HyperSettingsUi.createNavRow(
                this,
                mPalette,
                Messages.INFERENCE_SETTINGS.get(),
                Messages.INFERENCE_SETTINGS_HINT.get(),
                inferenceEngineLabel(mInferenceEngine),
                false,
                false,
                false);
        mInferenceRow.row.setOnClickListener(v ->
                startActivity(new Intent(this, InferenceSettingsActivity.class)));
        modelCard.addView(mInferenceRow.row);
        mApiDivider = HyperSettingsUi.createInsetDivider(this, mPalette);
        modelCard.addView(mApiDivider);

        mApiRow = HyperSettingsUi.createNavRow(
                this,
                mPalette,
                Messages.THIRD_PARTY_API.get(),
                Messages.THIRD_PARTY_API_HINT.get(),
                Messages.API_NOT_CONFIGURED.get(),
                false,
                false,
                true);
        mApiRow.row.setOnClickListener(v ->
                startActivity(new Intent(this, ApiSettingsActivity.class)));
        modelCard.addView(mApiRow.row);
        content.addView(modelCard);

        content.addView(HyperSettingsUi.createSmallTitle(
                this, mPalette, Messages.GENERAL.get(), 20));
        LinearLayout generalCard = HyperSettingsUi.createGroupCard(this, mPalette, 28);
        mGeneralCard = generalCard;

        // Fork: the fused XiaoAi + Nebula glow is the only style, so this row only states it.
        mIdleRow = HyperSettingsUi.createNavRow(
                this,
                mPalette,
                Messages.IDLE_TITLE.get(),
                Messages.IDLE_ROW_HINT.get(),
                Messages.IDLE_STATE_OFF.get(),
                false,
                false,
                false);
        mIdleRow.row.setOnClickListener(v ->
                startActivity(new Intent(this, IdleScheduleActivity.class)));

        mGlowStyleRow = HyperSettingsUi.createNavRow(
                this,
                mPalette,
                Messages.GLOW_FUSION.get(),
                Messages.GLOW_FUSION_HINT.get(),
                null,
                false,
                false,
                false);
        mGlowStyleRow.row.setClickable(false);
        mGlowStyleRow.row.setFocusable(false);
        mGlowStyleRow.chevron.setVisibility(View.GONE);
        generalCard.addView(mGlowStyleRow.row);
        generalCard.addView(HyperSettingsUi.createInsetDivider(this, mPalette));

        mAiGlowRow = HyperSettingsUi.createSwitchRow(
                this,
                mPalette,
                Messages.AI_GLOW_TITLE.get(),
                Messages.AI_GLOW_HINT.get(),
                Config.DEFAULT_AI_GLOW_ENABLED,
                false,
                false);
        mAiGlowRow.row.setOnClickListener(v -> toggleAiGlow());
        generalCard.addView(mAiGlowRow.row);
        generalCard.addView(HyperSettingsUi.createInsetDivider(this, mPalette));

        mLanguageRow = new ModuleLanguageRow(this, mPalette, OPTION_IO);
        generalCard.addView(mLanguageRow.view());
        generalCard.addView(HyperSettingsUi.createInsetDivider(this, mPalette));

        generalCard.addView(mIdleRow.row);
        generalCard.addView(HyperSettingsUi.createInsetDivider(this, mPalette));

        mDigestRow = HyperSettingsUi.createNavRow(
                this,
                mPalette,
                Messages.DIGEST_TITLE.get(),
                Messages.DIGEST_ROW_HINT.get(),
                Messages.DIGEST_STATE_OFF.get(),
                false,
                false,
                false);
        mDigestRow.row.setOnClickListener(v ->
                startActivity(new Intent(this, DigestSettingsActivity.class)));
        generalCard.addView(mDigestRow.row);
        generalCard.addView(HyperSettingsUi.createInsetDivider(this, mPalette));

        HyperSettingsUi.NavRowParts aboutRow = HyperSettingsUi.createNavRow(
                this,
                mPalette,
                Messages.ABOUT.get(),
                null,
                resolveVersionDisplay(),
                false,
                false,
                true);
        aboutRow.row.setOnClickListener(v ->
                startActivity(new Intent(this, AboutActivity.class)));
        generalCard.addView(aboutRow.row);
        content.addView(generalCard);

        setInferenceEngineVisual(mInferenceEngine);
        setGlowStyleVisual(mGlowStyle);
        return shell.root;
    }

    private void setGlowStyleVisual(String style) {
        String normalized = Config.sanitizeGlowStyle(style);
        mGlowStyle = normalized;
        GlowStyle.setCurrent(normalized);
        if (mGlowStyleRow != null) {
            mGlowStyleRow.value.setText(GlowStyle.displayLabel(normalized));
            mGlowStyleRow.value.setVisibility(View.VISIBLE);
        }
    }

    private void refreshConfigFromProvider() {
        OPTION_IO.execute(() -> {
            Bundle result = HyperSettingsUi.callGetConfig(this);
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()) return;
                if (result != null) {
                    applyConfigBundle(result);
                } else {
                    renderModelEntry();
                }
            });
        });
    }

    private void applyConfigBundle(Bundle config) {
        mLastConfig = config;
        mLanguageRow.bind(config);
        setInferenceEngineVisual(config.getString(
                Config.KEY_INFERENCE_ENGINE, mInferenceEngine));
        if (!mGlowStyleBusy) {
            setGlowStyleVisual(Config.sanitizeGlowStyle(
                    config.getString(Config.KEY_GLOW_STYLE, Config.DEFAULT_GLOW_STYLE)));
        }
        renderModelEntry();
        renderIdleRow(config);
        renderAiGlowRow(config);
        renderDigestRow(config);
    }

    private void toggleAiGlow() {
        if (mAiGlowRow == null || mAiGlowRow.isBusy()) return;
        boolean target = !mAiGlowRow.toggle.isChecked();
        mAiGlowRow.row.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
        mAiGlowRow.toggle.setChecked(target, true);
        mAiGlowRow.setBusy(true);
        Bundle delta = new Bundle();
        delta.putBoolean(Config.KEY_AI_GLOW_ENABLED, target);
        HyperSettingsUi.saveConfigAsync(this, OPTION_IO, null, delta,
                result -> {
                    mAiGlowRow.setBusy(false);
                    applyConfigBundle(result);
                },
                () -> {
                    mAiGlowRow.toggle.setChecked(!target, true);
                    mAiGlowRow.setBusy(false);
                },
                Messages.DIGEST_SAVE_FAILED.get());
    }

    private void renderAiGlowRow(Bundle config) {
        if (mAiGlowRow == null || config == null || mAiGlowRow.isBusy()) return;
        mAiGlowRow.toggle.setChecked(config.getBoolean(
                Config.KEY_AI_GLOW_ENABLED, Config.DEFAULT_AI_GLOW_ENABLED), false);
    }

    private void renderDigestRow(Bundle config) {
        if (mDigestRow == null || config == null) return;
        boolean enabled = config.getBoolean(Config.KEY_DIGEST_ENABLED, Config.DEFAULT_DIGEST_ENABLED);
        mDigestRow.value.setText(enabled
                ? Messages.DIGEST_STATE_ON.get() : Messages.DIGEST_STATE_OFF.get());
    }

    private void renderIdleRow(Bundle config) {
        if (mIdleRow == null || config == null) return;
        boolean enabled = config.getBoolean(Config.KEY_BETA_IDLE_ENABLED,
                Config.DEFAULT_BETA_IDLE_ENABLED);
        boolean learned = config.getBoolean(Config.KEY_BETA_IDLE_LEARNED, false);
        if (!enabled) mIdleRow.value.setText(Messages.IDLE_STATE_OFF.get());
        else if (learned) mIdleRow.value.setText(Messages.IDLE_STATE_ACTIVE.get());
        else mIdleRow.value.setText(Messages.IDLE_STATE_LEARNING.get());
    }

    private void setInferenceEngineVisual(String backend) {
        mInferenceEngine = Config.sanitizeInferenceEngine(backend);
        if (mInferenceRow != null) {
            mInferenceRow.value.setText(inferenceEngineLabel(mInferenceEngine));
            mInferenceRow.value.setVisibility(View.VISIBLE);
        }
        // Each mode only lists the settings it can actually use: local models and their management
        // row for on-device engines, the endpoint page for the third-party API.
        boolean remote = Config.isRemoteBackend(mInferenceEngine);
        if (mModelRow != null) mModelRow.row.setVisibility(remote ? View.GONE : View.VISIBLE);
        if (mModelDivider != null) mModelDivider.setVisibility(remote ? View.GONE : View.VISIBLE);
        if (mApiRow != null) {
            mApiRow.row.setVisibility(remote ? View.VISIBLE : View.GONE);
            mApiRow.value.setVisibility(View.VISIBLE);
            boolean ready = mLastConfig != null
                    && Config.isRemoteBackend(mLastConfig.getString(Config.KEY_INFERENCE_ENGINE))
                    && mLastConfig.getBoolean(Config.KEY_SUMMARY_READY);
            mApiRow.value.setText(ready
                    ? Messages.API_CONFIGURED.get() : Messages.API_NOT_CONFIGURED.get());
        }
        if (mApiDivider != null) mApiDivider.setVisibility(remote ? View.VISIBLE : View.GONE);
        HyperSettingsUi.refreshCardCorners(mModelCard, mPalette);
        HyperSettingsUi.refreshCardCorners(mGeneralCard, mPalette);
    }

    private static String inferenceEngineLabel(String backend) {
        if (Config.isRemoteBackend(backend)) return Messages.ENGINE_REMOTE.get();
        return Config.isMimoBackend(backend)
                ? Messages.XIAOMI_MODEL.get() : Messages.LOCAL_MNN.get();
    }

    private void renderModelEntry() {
        if (mModelRow == null || Config.isRemoteBackend(mInferenceEngine)) return;
        mModelRow.statusDot.setVisibility(View.VISIBLE);
        mModelRow.value.setVisibility(View.VISIBLE);

        mModelRow.row.setOnClickListener(v ->
                startActivity(new Intent(this, ModelDownloadActivity.class)));
        mModelRow.title.setText(Messages.MODEL_MANAGEMENT.get());

        if (Config.isMimoBackend(mInferenceEngine)) {
            String status = mLastConfig == null ? MiMoProtocol.DISCONNECTED
                    : mLastConfig.getString(MiMoProtocol.KEY_MODEL_STATUS, MiMoProtocol.DISCONNECTED);
            boolean ready = MiMoProtocol.isReady(status);
            mModelRow.statusDot.setColor(ready ? mPalette.statusReady : mPalette.statusWarn);
            mModelRow.value.setTextColor(ready ? mPalette.textSecondary : mPalette.accent);
            mModelRow.value.setText(MiMoProtocol.modelLabel(status));
            return;
        }

        String modelPath = mLastConfig != null
                ? mLastConfig.getString(Config.KEY_MODEL_PATH, Config.DEFAULT_MODEL_PATH)
                : Config.DEFAULT_MODEL_PATH;
        File dir = new File(modelPath);
        boolean ready = mLastConfig != null && mLastConfig.getBoolean(Config.KEY_MODEL_READY);
        mModelRow.statusDot.setColor(ready ? mPalette.statusReady : mPalette.statusWarn);
        mModelRow.value.setTextColor(ready ? mPalette.textSecondary : mPalette.accent);
        if (ready) {
            ModelCatalog.ModelSpec matched = ModelCatalog.findByPath(this, modelPath);
            mModelRow.value.setText(matched != null ? matched.displayName : dir.getName());
        } else {
            mModelRow.value.setText(Messages.NOT_DOWNLOADED.get());
        }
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
}
