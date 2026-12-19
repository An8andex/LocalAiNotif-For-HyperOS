package io.github.internetbugs.localainotif;

import android.app.Activity;
import android.os.Bundle;
import android.view.HapticFeedbackConstants;
import android.view.View;
import android.widget.LinearLayout;

/** HyperOS settings page for priority notifications. */
public final class PrioritySettingsActivity extends Activity {
    private HyperSettingsUi.Palette mPalette;
    private HyperSettingsUi.PriorityPreviewView mPreview;
    private HyperSettingsUi.SwitchRowParts mMasterRow;
    private boolean mEnabled = Config.DEFAULT_PRIORITY_ENABLED;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        boolean isDark = HyperSettingsUi.applyTheme(this);
        super.onCreate(savedInstanceState);

        mPalette = HyperSettingsUi.Palette.of(isDark);
        HyperSettingsUi.configureEdgeToEdge(this, mPalette);

        setContentView(buildContentView());
    }

    @Override
    protected void onResume() {
        super.onResume();
        loadConfig();
    }

    private View buildContentView() {
        HyperSettingsUi.PageShell shell = HyperSettingsUi.buildPageShell(
                this, mPalette, Messages.PRIORITY.get(), true);
        LinearLayout content = shell.content;
        mPreview = new HyperSettingsUi.PriorityPreviewView(this, mPalette);
        mPreview.setPreviewEnabled(mEnabled, false);
        HyperSettingsUi.addFeaturePreview(content, mPalette, mPreview,
                Messages.PRIORITY_DESCRIPTION.get());
        LinearLayout masterCard = HyperSettingsUi.createGroupCard(this, mPalette, 0);
        mMasterRow = HyperSettingsUi.createSwitchRow(
                this,
                mPalette,
                Messages.ENABLE_PRIORITY.get(),
                null,
                mEnabled,
                true,
                true);
        mMasterRow.row.setOnClickListener(view -> {
            if (mMasterRow.isBusy()) return;
            boolean target = !mMasterRow.toggle.isChecked();
            view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
            applyMasterVisual(target, true);
            mMasterRow.setBusy(true);
            Bundle delta = new Bundle();
            delta.putBoolean(Config.KEY_PRIORITY_ENABLED, target);
            saveConfig(delta, !target);
        });
        masterCard.addView(mMasterRow.row);
        content.addView(masterCard);

        content.addView(HyperSettingsUi.createFooter(
                this,
                mPalette,
                Messages.CHANGES_IMMEDIATE.get()));
        return shell.root;
    }

    private void loadConfig() {
        HyperSettingsUi.FEATURE_IO.execute(() -> {
            Bundle result = HyperSettingsUi.callGetConfig(this);
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed() || result == null) return;
                applyConfig(result, false);
            });
        });
    }

    private void saveConfig(Bundle delta, boolean previous) {
        HyperSettingsUi.saveConfigAsync(
                this, HyperSettingsUi.FEATURE_IO, null, delta,
                result -> {
                    mMasterRow.setBusy(false);
                    applyConfig(result, true);
                },
                () -> {
                    applyMasterVisual(previous, true);
                    mMasterRow.setBusy(false);
                },
                Messages.SAVE_PRIORITY_FAILED.get());
    }

    private void applyConfig(Bundle config, boolean animate) {
        if (mMasterRow == null || !mMasterRow.isBusy()) {
            mEnabled = config.getBoolean(Config.KEY_PRIORITY_ENABLED, Config.DEFAULT_PRIORITY_ENABLED);
            applyMasterVisual(mEnabled, animate);
        }
        if (mPreview != null) {
            String glowStyle = config.getString(Config.KEY_GLOW_STYLE, Config.DEFAULT_GLOW_STYLE);
            mPreview.setGlowStyle(Config.isXiaoAiGlow(glowStyle), false);
        }
    }

    private void applyMasterVisual(boolean enabled, boolean animate) {
        mEnabled = enabled;
        if (mMasterRow != null) mMasterRow.toggle.setChecked(enabled, animate);
        if (mPreview != null) mPreview.setPreviewEnabled(enabled, animate);
    }
}
