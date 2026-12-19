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
    private HyperSettingsUi.SwitchRowParts mScreenOnRow;
    private HyperSettingsUi.NavRowParts mWaitRow;
    private HyperSettingsUi.NavRowParts mThresholdRow;
    private HyperSettingsUi.NavRowParts mMinLengthRow;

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
        loadConfig();
    }

    private View buildContentView() {
        HyperSettingsUi.PageShell shell = HyperSettingsUi.buildPageShell(
                this, mPalette, Messages.SUMMARY_SETTINGS.get(), true);
        LinearLayout content = shell.content;

        // Group 1: 触发时机
        content.addView(HyperSettingsUi.createSmallTitle(this, mPalette, Messages.TIMING.get(), 4));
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
            mScreenOnRow.toggle.setChecked(target, true);
            mScreenOnRow.setBusy(true);
            Bundle delta = new Bundle();
            delta.putBoolean(Config.KEY_SUMMARIZE_SCREEN_ON, target);
            saveConfig(delta, () -> mScreenOnRow.setBusy(false), () -> {
                mScreenOnRow.toggle.setChecked(!target, true);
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
        content.addView(HyperSettingsUi.createSmallTitle(this, mPalette, Messages.CONTENT.get(), 18));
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

        return shell.root;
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
        new Thread(() -> {
            Bundle result = HyperSettingsUi.callGetConfig(this);
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed() || result == null) return;
                applyConfig(result, false);
            });
        }, "LocalAiNotif-summary-load").start();
    }

    private void saveConfig(Bundle delta, Runnable onSuccess, Runnable onFailure) {
        HyperSettingsUi.saveConfigAsync(
                this, null, "LocalAiNotif-summary-save", delta,
                result -> {
                    applyConfig(result, true);
                    if (onSuccess != null) onSuccess.run();
                },
                onFailure,
                Messages.SAVE_SUMMARY_SETTINGS_FAILED.get());
    }

    private void applyConfig(Bundle config, boolean animate) {
        mScreenOn = config.getBoolean(Config.KEY_SUMMARIZE_SCREEN_ON, Config.DEFAULT_SUMMARIZE_SCREEN_ON);
        mWaitSeconds = config.getInt(Config.KEY_WAIT_SECONDS, Config.DEFAULT_WAIT_SECONDS);
        mThreshold = config.getInt(Config.KEY_NOTIFICATION_THRESHOLD, Config.DEFAULT_NOTIFICATION_THRESHOLD);
        mMinLength = config.getInt(Config.KEY_MIN_LENGTH, Config.DEFAULT_MIN_LENGTH);

        if (mScreenOnRow != null) mScreenOnRow.toggle.setChecked(mScreenOn, animate);
        if (mWaitRow != null) mWaitRow.value.setText(formatWait(mWaitSeconds));
        if (mThresholdRow != null) mThresholdRow.value.setText(formatThreshold(mThreshold));
        if (mMinLengthRow != null) mMinLengthRow.value.setText(formatMinLength(mMinLength));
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
