package io.github.an8andex.hyperdigest;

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
                this, mPalette, "摘要设置", true);
        LinearLayout content = shell.content;

        // Group 1: 触发时机
        content.addView(HyperSettingsUi.createSmallTitle(this, mPalette, "触发时机", 4));
        LinearLayout timingCard = HyperSettingsUi.createGroupCard(this, mPalette, 0);

        mScreenOnRow = HyperSettingsUi.createSwitchRow(
                this,
                mPalette,
                "亮屏时生成摘要",
                "关闭后仅在息屏时生成摘要，亮屏期间保持原文。",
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
                "合并等待时间",
                "收到通知后延迟汇总，减少短时间内重复推理。",
                formatWait(mWaitSeconds),
                false,
                false);
        mWaitRow.row.setOnClickListener(view -> showNumberMenu(
                view, Config.KEY_WAIT_SECONDS, WAIT_OPTIONS, () -> mWaitSeconds,
                value -> value == 0 ? "立即触发（0 秒）" : formatWait(value)));
        timingCard.addView(mWaitRow.row);
        timingCard.addView(HyperSettingsUi.createInsetDivider(this, mPalette));

        mThresholdRow = HyperSettingsUi.createDropdownRow(
                this,
                mPalette,
                "最小触发数量",
                "待处理通知达到设定数量后再启动调度。",
                formatThreshold(mThreshold),
                false,
                true);
        mThresholdRow.row.setOnClickListener(view -> showNumberMenu(
                view, Config.KEY_NOTIFICATION_THRESHOLD, THRESHOLD_OPTIONS, () -> mThreshold,
                value -> formatThreshold(value) + (value == Config.DEFAULT_NOTIFICATION_THRESHOLD ? "（默认）" : "")));
        timingCard.addView(mThresholdRow.row);
        content.addView(timingCard);

        // Group 2: 内容门槛
        content.addView(HyperSettingsUi.createSmallTitle(this, mPalette, "内容门槛", 18));
        LinearLayout scopeCard = HyperSettingsUi.createGroupCard(this, mPalette, 0);

        mMinLengthRow = HyperSettingsUi.createDropdownRow(
                this,
                mPalette,
                "最小字数门槛",
                "普通折叠通知总正文超过此字数才生成摘要，重要通知不受限制。",
                formatMinLength(mMinLength),
                true,
                true);
        mMinLengthRow.row.setOnClickListener(view -> showNumberMenu(
                view, Config.KEY_MIN_LENGTH, MIN_LENGTH_OPTIONS, () -> mMinLength,
                value -> value == 0 ? "不限制（0 字）"
                        : formatMinLength(value) + (value == Config.DEFAULT_MIN_LENGTH ? "（默认）" : "")));
        scopeCard.addView(mMinLengthRow.row);
        content.addView(scopeCard);

        content.addView(HyperSettingsUi.createFooter(
                this,
                mPalette,
                "修改后会立即同步至系统通知服务，无需重启设备。"));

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
                "无法保存摘要设置");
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
        return seconds <= 0 ? "立即触发" : seconds + " 秒";
    }

    private static String formatThreshold(int threshold) {
        return threshold + " 条";
    }

    private static String formatMinLength(int minLength) {
        return minLength <= 0 ? "不限制" : minLength + " 字";
    }
}
