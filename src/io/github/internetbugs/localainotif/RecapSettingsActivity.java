package io.github.internetbugs.localainotif;

import android.app.Activity;
import android.os.Bundle;
import android.view.HapticFeedbackConstants;
import android.view.View;
import android.widget.LinearLayout;

import java.util.ArrayList;
import java.util.List;

/** HyperOS secondary settings page for single-notification AI recaps. */
public final class RecapSettingsActivity extends Activity {
    private HyperSettingsUi.Palette mPalette;
    private HyperSettingsUi.RecapPreviewView mPreview;
    private HyperSettingsUi.SwitchRowParts mMasterRow;
    private HyperSettingsUi.SwitchRowParts mScreenOnRow;
    private HyperSettingsUi.NavRowParts mMinLengthRow;

    private boolean mEnabled = Config.DEFAULT_NOTIFICATION_RECAP;
    private boolean mScreenOn = Config.DEFAULT_RECAP_SCREEN_ON;
    private int mMinLength = Config.DEFAULT_RECAP_MIN_LENGTH;
    private boolean mMinLengthBusy;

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
                this, mPalette, Messages.RECAP_SETTINGS.get(), true);
        LinearLayout content = shell.content;
        mPreview = new HyperSettingsUi.RecapPreviewView(this, mPalette);
        mPreview.setPreviewEnabled(mEnabled, false);
        HyperSettingsUi.addFeaturePreview(content, mPalette, mPreview,
                Messages.RECAP_DESCRIPTION.get());
        LinearLayout masterCard = HyperSettingsUi.createGroupCard(this, mPalette, 0);
        mMasterRow = HyperSettingsUi.createSwitchRow(
                this,
                mPalette,
                Messages.ENABLE_RECAP.get(),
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
            delta.putBoolean(Config.KEY_NOTIFICATION_RECAP, target);
            saveConfig(delta, () -> mMasterRow.setBusy(false), () -> {
                applyMasterVisual(!target, true);
                mMasterRow.setBusy(false);
            }, Messages.SAVE_RECAP_FAILED.get());
        });
        masterCard.addView(mMasterRow.row);
        content.addView(masterCard);

        content.addView(HyperSettingsUi.createSmallTitle(
                this, mPalette, Messages.RECAP_RULES.get(), 16));

        LinearLayout detailCard = HyperSettingsUi.createGroupCard(this, mPalette, 0);
        mScreenOnRow = HyperSettingsUi.createSwitchRow(
                this,
                mPalette,
                Messages.RECAP_SCREEN_ON.get(),
                Messages.RECAP_SCREEN_ON_HINT.get(),
                mScreenOn,
                true,
                false);
        mScreenOnRow.row.setOnClickListener(view -> {
            if (mScreenOnRow.isBusy()) return;
            boolean target = !mScreenOnRow.toggle.isChecked();
            view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
            applyScreenOnVisual(target, true);
            mScreenOnRow.setBusy(true);
            Bundle delta = new Bundle();
            delta.putBoolean(Config.KEY_RECAP_SCREEN_ON, target);
            saveConfig(delta, () -> mScreenOnRow.setBusy(false), () -> {
                applyScreenOnVisual(!target, true);
                mScreenOnRow.setBusy(false);
            }, Messages.SAVE_SETTINGS_FAILED.get());
        });
        detailCard.addView(mScreenOnRow.row);
        detailCard.addView(HyperSettingsUi.createInsetDivider(this, mPalette));

        mMinLengthRow = HyperSettingsUi.createDropdownRow(
                this,
                mPalette,
                Messages.RECAP_MIN_LENGTH.get(),
                Messages.RECAP_MIN_LENGTH_HINT.get(),
                formatRecapMinLength(mMinLength),
                false,
                true);
        mMinLengthRow.row.setOnClickListener(view -> showRecapMinLengthMenu());
        detailCard.addView(mMinLengthRow.row);
        content.addView(detailCard);

        content.addView(HyperSettingsUi.createFooter(
                this,
                mPalette,
                Messages.CHANGES_IMMEDIATE.get()));

        updateDetailAlpha();
        return shell.root;
    }

    private void showRecapMinLengthMenu() {
        if (mMinLengthBusy || mMinLengthRow == null) return;
        List<HyperSettingsUi.ChoiceItem> items = new ArrayList<>();
        int selected = -1;
        for (int option : Config.RECAP_MIN_LENGTH_OPTIONS) {
            if (option == mMinLength) selected = items.size();
            items.add(new HyperSettingsUi.ChoiceItem(UiText.withDefault(
                    formatRecapMinLength(option), option == Config.DEFAULT_RECAP_MIN_LENGTH)));
        }
        HyperSettingsUi.showChoiceMenu(this, mPalette, mMinLengthRow.row, items, selected, index -> {
            if (index < 0 || index >= Config.RECAP_MIN_LENGTH_OPTIONS.length) return;
            int target = Config.RECAP_MIN_LENGTH_OPTIONS[index];
            if (target == mMinLength) return;
            int previous = mMinLength;
            setRecapMinLengthVisual(target);
            saveRecapMinLength(target, previous);
        });
    }

    private void saveRecapMinLength(int target, int previous) {
        mMinLengthBusy = true;
        if (mMinLengthRow != null) mMinLengthRow.row.setClickable(false);
        Bundle delta = new Bundle();
        delta.putInt(Config.KEY_RECAP_MIN_LENGTH, target);
        HyperSettingsUi.saveConfigAsync(
                this, HyperSettingsUi.FEATURE_IO, null, delta,
                result -> {
                    mMinLengthBusy = false;
                    if (mMinLengthRow != null) mMinLengthRow.row.setClickable(true);
                    applyConfig(result, false);
                },
                () -> {
                    mMinLengthBusy = false;
                    if (mMinLengthRow != null) mMinLengthRow.row.setClickable(true);
                    setRecapMinLengthVisual(previous);
                },
                Messages.SAVE_MIN_LENGTH_FAILED.get());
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

    private void saveConfig(Bundle delta, Runnable onSuccess, Runnable onFailure, String errorToast) {
        HyperSettingsUi.saveConfigAsync(
                this, HyperSettingsUi.FEATURE_IO, null, delta,
                result -> {
                    if (onSuccess != null) onSuccess.run();
                    applyConfig(result, true);
                },
                onFailure,
                errorToast);
    }

    private void applyConfig(Bundle config, boolean animate) {
        if (mMasterRow == null || !mMasterRow.isBusy()) {
            mEnabled = config.getBoolean(
                    Config.KEY_NOTIFICATION_RECAP, Config.DEFAULT_NOTIFICATION_RECAP);
            applyMasterVisual(mEnabled, animate);
        }
        if (mScreenOnRow == null || !mScreenOnRow.isBusy()) {
            mScreenOn = config.getBoolean(Config.KEY_RECAP_SCREEN_ON, Config.DEFAULT_RECAP_SCREEN_ON);
            if (mScreenOnRow != null) mScreenOnRow.toggle.setChecked(mScreenOn, animate);
        }
        if (!mMinLengthBusy) {
            setRecapMinLengthVisual(config.getInt(
                    Config.KEY_RECAP_MIN_LENGTH, Config.DEFAULT_RECAP_MIN_LENGTH));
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
        updateDetailAlpha();
    }

    private void applyScreenOnVisual(boolean enabled, boolean animate) {
        mScreenOn = enabled;
        if (mScreenOnRow != null) mScreenOnRow.toggle.setChecked(enabled, animate);
    }

    private void setRecapMinLengthVisual(int minLength) {
        mMinLength = Config.sanitizeRecapMinLength(minLength);
        if (mMinLengthRow != null) {
            mMinLengthRow.value.setText(formatRecapMinLength(mMinLength));
            mMinLengthRow.value.setVisibility(View.VISIBLE);
        }
    }

    private void updateDetailAlpha() {
        boolean dimmed = !mEnabled;
        if (mScreenOnRow != null) HyperSettingsUi.setRowDimmed(mScreenOnRow.row, dimmed);
        if (mMinLengthRow != null) HyperSettingsUi.setRowDimmed(mMinLengthRow.row, dimmed);
    }

    private static String formatRecapMinLength(int minLength) {
        return UiText.characters(Config.sanitizeRecapMinLength(minLength));
    }
}
