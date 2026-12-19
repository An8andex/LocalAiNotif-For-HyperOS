package io.github.internetbugs.localainotif;

import android.app.Activity;
import android.os.Bundle;
import android.view.HapticFeedbackConstants;
import android.view.View;
import android.widget.LinearLayout;

import java.util.ArrayList;
import java.util.List;
import java.util.function.IntFunction;
import java.util.function.IntSupplier;

/**
 * HyperOS secondary settings page for AI summary trigger timing, length threshold,
 * and app coverage.
 */
public final class SummarySettingsActivity extends Activity {
    private static final int[] WAIT_OPTIONS = {0, 5, 15, 30, 60};
    private static final int[] THRESHOLD_OPTIONS = {1, 2, 3, 5};
    private static final int[] MIN_LENGTH_OPTIONS = {0, 10, 15, 30, 50};

    private HyperSettingsUi.Palette mPalette;
    private HyperSettingsUi.SummaryPreviewView mPreview;
    private HyperSettingsUi.SwitchRowParts mMasterRow;
    private HyperSettingsUi.SwitchRowParts mScreenOnRow;
    private HyperSettingsUi.NavRowParts mWaitRow;
    private HyperSettingsUi.NavRowParts mThresholdRow;
    private HyperSettingsUi.NavRowParts mMinLengthRow;

    private boolean mGroupSummary = Config.DEFAULT_GROUP_SUMMARY;
    private boolean mScreenOn = Config.DEFAULT_SUMMARIZE_SCREEN_ON;
    private int mWaitSeconds = Config.DEFAULT_WAIT_SECONDS;
    private int mThreshold = Config.DEFAULT_NOTIFICATION_THRESHOLD;
    private int mMinLength = Config.DEFAULT_MIN_LENGTH;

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
                this, mPalette, Messages.SUMMARY_SETTINGS.get(), true);
        LinearLayout content = shell.content;

        mPreview = new HyperSettingsUi.SummaryPreviewView(this, mPalette);
        mPreview.setPreviewEnabled(mGroupSummary, false);
        HyperSettingsUi.addFeaturePreview(content, mPalette, mPreview,
                Messages.SUMMARY_DESCRIPTION.get());
        LinearLayout masterCard = HyperSettingsUi.createGroupCard(this, mPalette, 0);
        mMasterRow = HyperSettingsUi.createSwitchRow(
                this,
                mPalette,
                Messages.ENABLE_SUMMARY.get(),
                null,
                mGroupSummary,
                true,
                true);
        mMasterRow.row.setOnClickListener(view -> {
            if (mMasterRow.isBusy()) return;
            boolean target = !mMasterRow.toggle.isChecked();
            view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
            applyMasterVisual(target, true);
            mMasterRow.setBusy(true);
            Bundle delta = new Bundle();
            delta.putBoolean(Config.KEY_GROUP_SUMMARY, target);
            saveConfig(delta, () -> mMasterRow.setBusy(false), () -> {
                applyMasterVisual(!target, true);
                mMasterRow.setBusy(false);
            });
        });
        masterCard.addView(mMasterRow.row);
        content.addView(masterCard);

        // Group 1: 触发时机
        content.addView(HyperSettingsUi.createSmallTitle(this, mPalette, Messages.TIMING.get(), 16));
        LinearLayout timingCard = HyperSettingsUi.createGroupCard(this, mPalette, 0);

        mScreenOnRow = HyperSettingsUi.createSwitchRow(
                this,
                mPalette,
                Messages.SUMMARY_SCREEN_ON.get(),
                Messages.SUMMARY_SCREEN_ON_HINT.get(),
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
            delta.putBoolean(Config.KEY_SUMMARIZE_SCREEN_ON, target);
            saveConfig(delta, () -> mScreenOnRow.setBusy(false), () -> {
                applyScreenOnVisual(!target, true);
                mScreenOnRow.setBusy(false);
            });
        });
        timingCard.addView(mScreenOnRow.row);
        timingCard.addView(HyperSettingsUi.createInsetDivider(this, mPalette));

        mWaitRow = HyperSettingsUi.createDropdownRow(
                this,
                mPalette,
                Messages.SUMMARY_DELAY.get(),
                Messages.SUMMARY_DELAY_HINT.get(),
                formatWait(mWaitSeconds),
                false,
                false);
        mWaitRow.row.setOnClickListener(view -> showNumberMenu(
                view, Config.KEY_WAIT_SECONDS, WAIT_OPTIONS, () -> mWaitSeconds,
                value -> value == 0 ? Messages.IMMEDIATE_SECONDS.get() : formatWait(value)));
        timingCard.addView(mWaitRow.row);
        timingCard.addView(HyperSettingsUi.createInsetDivider(this, mPalette));

        mThresholdRow = HyperSettingsUi.createDropdownRow(
                this,
                mPalette,
                Messages.SUMMARY_THRESHOLD.get(),
                Messages.SUMMARY_THRESHOLD_HINT.get(),
                formatThreshold(mThreshold),
                false,
                true);
        mThresholdRow.row.setOnClickListener(view -> showNumberMenu(
                view, Config.KEY_NOTIFICATION_THRESHOLD, THRESHOLD_OPTIONS, () -> mThreshold,
                value -> UiText.withDefault(formatThreshold(value), value == Config.DEFAULT_NOTIFICATION_THRESHOLD)));
        timingCard.addView(mThresholdRow.row);
        content.addView(timingCard);

        // Group 2: 内容门槛
        content.addView(HyperSettingsUi.createSmallTitle(this, mPalette, Messages.CONTENT.get(), 16));
        LinearLayout scopeCard = HyperSettingsUi.createGroupCard(this, mPalette, 0);

        mMinLengthRow = HyperSettingsUi.createDropdownRow(
                this,
                mPalette,
                Messages.SUMMARY_MIN_LENGTH.get(),
                Messages.SUMMARY_MIN_LENGTH_HINT.get(),
                formatMinLength(mMinLength),
                true,
                true);
        mMinLengthRow.row.setOnClickListener(view -> showNumberMenu(
                view, Config.KEY_MIN_LENGTH, MIN_LENGTH_OPTIONS, () -> mMinLength,
                value -> value == 0 ? Messages.NO_LIMIT_CHARACTERS.get()
                        : UiText.withDefault(formatMinLength(value), value == Config.DEFAULT_MIN_LENGTH)));
        scopeCard.addView(mMinLengthRow.row);
        content.addView(scopeCard);

        content.addView(HyperSettingsUi.createFooter(
                this,
                mPalette,
                Messages.CHANGES_IMMEDIATE.get()));

        updateDetailAlpha();
        return shell.root;
    }

    private void applyMasterVisual(boolean enabled, boolean animate) {
        mGroupSummary = enabled;
        if (mMasterRow != null) mMasterRow.toggle.setChecked(enabled, animate);
        if (mPreview != null) mPreview.setPreviewEnabled(enabled, animate);
        updateDetailAlpha();
    }

    private void applyScreenOnVisual(boolean enabled, boolean animate) {
        mScreenOn = enabled;
        if (mScreenOnRow != null) mScreenOnRow.toggle.setChecked(enabled, animate);
    }

    private void updateDetailAlpha() {
        boolean dimmed = !mGroupSummary;
        if (mScreenOnRow != null) HyperSettingsUi.setRowDimmed(mScreenOnRow.row, dimmed);
        if (mWaitRow != null) HyperSettingsUi.setRowDimmed(mWaitRow.row, dimmed);
        if (mThresholdRow != null) HyperSettingsUi.setRowDimmed(mThresholdRow.row, dimmed);
        if (mMinLengthRow != null) HyperSettingsUi.setRowDimmed(mMinLengthRow.row, dimmed);
    }

    private void showNumberMenu(View anchor, String key, int[] options,
            IntSupplier current, IntFunction<String> label) {
        List<HyperSettingsUi.ChoiceItem> items = new ArrayList<>(options.length);
        int value = current.getAsInt();
        int selected = -1;
        for (int option : options) {
            if (option == value) selected = items.size();
            items.add(new HyperSettingsUi.ChoiceItem(label.apply(option)));
        }
        HyperSettingsUi.showChoiceMenu(this, mPalette, anchor, items, selected, index -> {
            int target = options[index];
            if (target == current.getAsInt()) return;
            Bundle delta = new Bundle();
            delta.putInt(key, target);
            saveConfig(delta, null, null);
        });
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

    private void saveConfig(Bundle delta, Runnable onSuccess, Runnable onFailure) {
        HyperSettingsUi.saveConfigAsync(
                this, HyperSettingsUi.FEATURE_IO, null, delta,
                result -> {
                    if (onSuccess != null) onSuccess.run();
                    applyConfig(result, true);
                },
                onFailure,
                Messages.SAVE_SUMMARY_SETTINGS_FAILED.get());
    }

    private void applyConfig(Bundle config, boolean animate) {
        if (mMasterRow == null || !mMasterRow.isBusy()) {
            mGroupSummary = config.getBoolean(Config.KEY_GROUP_SUMMARY, Config.DEFAULT_GROUP_SUMMARY);
            applyMasterVisual(mGroupSummary, animate);
        }
        if (mScreenOnRow == null || !mScreenOnRow.isBusy()) {
            mScreenOn = config.getBoolean(
                    Config.KEY_SUMMARIZE_SCREEN_ON, Config.DEFAULT_SUMMARIZE_SCREEN_ON);
            if (mScreenOnRow != null) mScreenOnRow.toggle.setChecked(mScreenOn, animate);
        }
        mWaitSeconds = config.getInt(Config.KEY_WAIT_SECONDS, Config.DEFAULT_WAIT_SECONDS);
        mThreshold = config.getInt(Config.KEY_NOTIFICATION_THRESHOLD, Config.DEFAULT_NOTIFICATION_THRESHOLD);
        mMinLength = config.getInt(Config.KEY_MIN_LENGTH, Config.DEFAULT_MIN_LENGTH);

        if (mWaitRow != null) mWaitRow.value.setText(formatWait(mWaitSeconds));
        if (mThresholdRow != null) mThresholdRow.value.setText(formatThreshold(mThreshold));
        if (mMinLengthRow != null) mMinLengthRow.value.setText(formatMinLength(mMinLength));
        if (mPreview != null) {
            String glowStyle = config.getString(Config.KEY_GLOW_STYLE, Config.DEFAULT_GLOW_STYLE);
            mPreview.setGlowStyle(Config.isXiaoAiGlow(glowStyle), false);
        }
    }

    private static String formatWait(int seconds) {
        return seconds <= 0 ? Messages.IMMEDIATELY.get() : UiText.seconds(seconds);
    }

    private static String formatThreshold(int threshold) {
        return threshold + (threshold == 1 ? Messages.NOTIFICATION_SINGULAR.get() : Messages.NOTIFICATION_PLURAL.get());
    }

    private static String formatMinLength(int minLength) {
        return minLength <= 0 ? Messages.NO_LIMIT.get() : UiText.characters(minLength);
    }
}
