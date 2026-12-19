package io.github.internetbugs.localainotif;

import android.app.Activity;
import android.content.Intent;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.os.Bundle;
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
    private HyperSettingsUi.NavRowParts mGlowStyleRow;
    private ModuleLanguageRow mLanguageRow;
    private OutputLanguageRow mOutputLanguageRow;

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
        modelCard.addView(HyperSettingsUi.createInsetDivider(this, mPalette));

        mInferenceRow = HyperSettingsUi.createNavRow(
                this,
                mPalette,
                Messages.INFERENCE_SETTINGS.get(),
                Messages.INFERENCE_SETTINGS_HINT.get(),
                inferenceEngineLabel(mInferenceEngine),
                false,
                false,
                true);
        mInferenceRow.row.setOnClickListener(v ->
                startActivity(new Intent(this, InferenceSettingsActivity.class)));
        modelCard.addView(mInferenceRow.row);
        content.addView(modelCard);

        content.addView(HyperSettingsUi.createSmallTitle(
                this, mPalette, Messages.GENERAL.get(), 20));
        LinearLayout generalCard = HyperSettingsUi.createGroupCard(this, mPalette, 28);

        mGlowStyleRow = HyperSettingsUi.createDropdownRow(
                this,
                mPalette,
                Messages.GLOW_STYLE.get(),
                null,
                GlowStyle.displayLabel(mGlowStyle),
                true,
                false);
        mGlowStyleRow.row.setOnClickListener(v -> showGlowStyleMenu());
        generalCard.addView(mGlowStyleRow.row);
        generalCard.addView(HyperSettingsUi.createInsetDivider(this, mPalette));

        mLanguageRow = new ModuleLanguageRow(this, mPalette, OPTION_IO);
        generalCard.addView(mLanguageRow.view());
        generalCard.addView(HyperSettingsUi.createInsetDivider(this, mPalette));

        mOutputLanguageRow = new OutputLanguageRow(this, mPalette, OPTION_IO);
        generalCard.addView(mOutputLanguageRow.view());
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

    private void showGlowStyleMenu() {
        if (mGlowStyleBusy || mGlowStyleRow == null) return;
        int selected = Config.isXiaoAiGlow(mGlowStyle) ? 0 : 1;
        List<HyperSettingsUi.ChoiceItem> items = Arrays.asList(
                new HyperSettingsUi.ChoiceItem(
                        GlowStyle.displayLabel(Config.GLOW_STYLE_XIAOAI),
                        Messages.GLOW_XIAOAI_HINT.get()),
                new HyperSettingsUi.ChoiceItem(
                        GlowStyle.displayLabel(Config.GLOW_STYLE_NEBULA),
                        Messages.GLOW_NEBULA_HINT.get())
        );
        HyperSettingsUi.showChoiceMenu(this, mPalette, mGlowStyleRow.row, items, selected, index -> {
            String target = index == 0 ? Config.GLOW_STYLE_XIAOAI : Config.GLOW_STYLE_NEBULA;
            if (target.equals(mGlowStyle)) return;
            String previous = mGlowStyle;
            setGlowStyleVisual(target);
            saveGlowStyle(target, previous);
        });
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

    private void saveGlowStyle(String target, String previous) {
        mGlowStyleBusy = true;
        if (mGlowStyleRow != null) mGlowStyleRow.row.setClickable(false);
        Bundle input = new Bundle();
        input.putString(Config.KEY_GLOW_STYLE, target);
        HyperSettingsUi.saveConfigAsync(this, OPTION_IO, null, input,
                finalResult -> {
                    mGlowStyleBusy = false;
                    if (mGlowStyleRow != null) mGlowStyleRow.row.setClickable(true);
                    applyConfigBundle(finalResult);
                },
                () -> {
                    mGlowStyleBusy = false;
                    if (mGlowStyleRow != null) mGlowStyleRow.row.setClickable(true);
                    setGlowStyleVisual(previous);
                },
                Messages.SAVE_GLOW_FAILED.get());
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
        mOutputLanguageRow.bind(config);
        setInferenceEngineVisual(config.getString(
                Config.KEY_INFERENCE_ENGINE, mInferenceEngine));
        if (!mGlowStyleBusy) {
            setGlowStyleVisual(Config.sanitizeGlowStyle(
                    config.getString(Config.KEY_GLOW_STYLE, Config.DEFAULT_GLOW_STYLE)));
        }
        renderModelEntry();
    }

    private void setInferenceEngineVisual(String backend) {
        mInferenceEngine = Config.sanitizeInferenceEngine(backend);
        if (mInferenceRow != null) {
            mInferenceRow.value.setText(inferenceEngineLabel(mInferenceEngine));
            mInferenceRow.value.setVisibility(View.VISIBLE);
        }
    }

    private static String inferenceEngineLabel(String backend) {
        return Config.isMimoBackend(backend)
                ? Messages.XIAOMI_MODEL.get() : Messages.LOCAL_MNN.get();
    }

    private void renderModelEntry() {
        if (mModelRow == null) return;
        mModelRow.statusDot.setVisibility(View.VISIBLE);
        mModelRow.value.setVisibility(View.VISIBLE);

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
