package io.github.an8andex.hyperdigest;

import android.app.Activity;
import android.app.Dialog;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.net.Uri;
import android.os.Bundle;
import android.text.InputType;
import android.view.Gravity;
import android.view.HapticFeedbackConstants;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Beta settings page for idle-window batching. The page follows the shared HyperOS card layout
 * and exposes the learning progress, hourly activity chart, keywords and limits. All state lives in
 * the provider so system_server sees the same values through {@code get_config}.
 */
public final class IdleScheduleActivity extends Activity {
    private HyperSettingsUi.Palette mPalette;
    private HyperSettingsUi.SwitchRowParts mMasterRow;
    private HyperSettingsUi.SwitchRowParts mClassifyRow;
    private HyperSettingsUi.SwitchRowParts mKeywordsEnabledRow;
    private HyperSettingsUi.NavRowParts mStatusRow;
    private HyperSettingsUi.NavRowParts mWindowRow;
    private HyperSettingsUi.NavRowParts mKeywordsRow;
    private HyperSettingsUi.NavRowParts mWaitRow;
    private HyperSettingsUi.NavRowParts mBacklogRow;
    private HyperSettingsUi.NavRowParts mResetRow;
    private ActivityBarView mChart;

    private boolean mEnabled;
    private boolean mClassify;
    private boolean mKeywordsEnabled;
    private boolean mLearned;
    private String mKeywords = "";
    private int mWindowStart = -1;
    private int mWindowHours;
    private int mProgressHours;
    private int mSamples;
    private int mMaxWaitHours;
    private int mMaxBacklog;
    private int mAutoMaxWaitHours = IdleSchedule.DEFAULT_AUTO_MAX_WAIT_HOURS;
    private int mAutoMaxBacklog = IdleSchedule.DEFAULT_ADAPTIVE_BACKLOG;
    private int mDailyMessages;
    private int[] mBuckets = new int[IdleSchedule.BUCKETS];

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
        loadData();
    }

    private View buildContentView() {
        String pageTitle = Messages.IDLE_TITLE.get();
        setTitle(pageTitle);
        HyperSettingsUi.PageShell shell = HyperSettingsUi.buildPageShell(
                this, mPalette, pageTitle, true);
        LinearLayout content = shell.content;

        LinearLayout masterCard = HyperSettingsUi.createGroupCard(this, mPalette, 0);
        mMasterRow = HyperSettingsUi.createSwitchRow(this, mPalette,
                Messages.IDLE_MASTER_TITLE.get(), Messages.IDLE_MASTER_HINT.get(),
                false, true, true);
        mMasterRow.row.setOnClickListener(v -> {
            if (mMasterRow.isBusy()) return;
            boolean target = !mMasterRow.toggle.isChecked();
            v.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
            mMasterRow.toggle.setChecked(target, true);
            mMasterRow.setBusy(true);
            saveConfig(delta(Config.KEY_BETA_IDLE_ENABLED, target),
                    () -> mMasterRow.setBusy(false),
                    () -> {
                        mMasterRow.toggle.setChecked(!target, true);
                        mMasterRow.setBusy(false);
                    });
        });
        masterCard.addView(mMasterRow.row);
        content.addView(masterCard);

        content.addView(HyperSettingsUi.createSmallTitle(
                this, mPalette, Messages.IDLE_STATUS_SECTION.get(), 16));
        LinearLayout statusCard = HyperSettingsUi.createGroupCard(this, mPalette, 0);
        mStatusRow = HyperSettingsUi.createNavRow(this, mPalette,
                Messages.IDLE_STATUS_TITLE.get(), null, "", false, true, false);
        mStatusRow.chevron.setVisibility(View.GONE);
        mStatusRow.row.setClickable(false);
        mStatusRow.row.setFocusable(false);
        statusCard.addView(mStatusRow.row);
        statusCard.addView(HyperSettingsUi.createInsetDivider(this, mPalette));
        mWindowRow = HyperSettingsUi.createNavRow(this, mPalette,
                Messages.IDLE_WINDOW_TITLE.get(), null, "", false, false, true);
        mWindowRow.chevron.setVisibility(View.GONE);
        mWindowRow.row.setClickable(false);
        mWindowRow.row.setFocusable(false);
        statusCard.addView(mWindowRow.row);
        content.addView(statusCard);

        content.addView(HyperSettingsUi.createSmallTitle(
                this, mPalette, Messages.IDLE_CHART_TITLE.get(), 16));
        LinearLayout chartCard = HyperSettingsUi.createGroupCard(this, mPalette, 0);
        mChart = new ActivityBarView(this, mPalette);
        LinearLayout.LayoutParams chartLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, HyperSettingsUi.dp(this, 132));
        chartLp.setMargins(HyperSettingsUi.dp(this, 10), HyperSettingsUi.dp(this, 12),
                HyperSettingsUi.dp(this, 10), HyperSettingsUi.dp(this, 8));
        chartCard.addView(mChart, chartLp);
        content.addView(chartCard);
        content.addView(HyperSettingsUi.createFooter(
                this, mPalette, Messages.IDLE_CHART_HINT.get()));

        content.addView(HyperSettingsUi.createSmallTitle(
                this, mPalette, Messages.IDLE_BEHAVIOR_SECTION.get(), 16));
        LinearLayout behaviorCard = HyperSettingsUi.createGroupCard(this, mPalette, 0);
        mClassifyRow = HyperSettingsUi.createSwitchRow(this, mPalette,
                Messages.IDLE_CLASSIFY_TITLE.get(), Messages.IDLE_CLASSIFY_HINT.get(),
                false, true, false);
        mClassifyRow.row.setOnClickListener(v -> {
            if (mClassifyRow.isBusy()) return;
            boolean target = !mClassifyRow.toggle.isChecked();
            v.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
            mClassifyRow.toggle.setChecked(target, true);
            mClassifyRow.setBusy(true);
            saveConfig(delta(Config.KEY_BETA_IDLE_CLASSIFY, target),
                    () -> mClassifyRow.setBusy(false),
                    () -> {
                        mClassifyRow.toggle.setChecked(!target, true);
                        mClassifyRow.setBusy(false);
                    });
        });
        behaviorCard.addView(mClassifyRow.row);
        behaviorCard.addView(HyperSettingsUi.createInsetDivider(this, mPalette));

        mKeywordsEnabledRow = HyperSettingsUi.createSwitchRow(this, mPalette,
                Messages.IDLE_KEYWORDS_TITLE.get(), Messages.IDLE_KEYWORDS_HINT.get(),
                true, false, false);
        mKeywordsEnabledRow.row.setOnClickListener(v -> {
            if (mKeywordsEnabledRow.isBusy()) return;
            boolean target = !mKeywordsEnabledRow.toggle.isChecked();
            v.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
            mKeywordsEnabledRow.toggle.setChecked(target, true);
            mKeywordsEnabledRow.setBusy(true);
            saveConfig(delta(Config.KEY_BETA_IDLE_KEYWORDS_ENABLED, target),
                    () -> mKeywordsEnabledRow.setBusy(false),
                    () -> {
                        mKeywordsEnabledRow.toggle.setChecked(!target, true);
                        mKeywordsEnabledRow.setBusy(false);
                    });
        });
        behaviorCard.addView(mKeywordsEnabledRow.row);
        behaviorCard.addView(HyperSettingsUi.createInsetDivider(this, mPalette));

        mKeywordsRow = HyperSettingsUi.createNavRow(this, mPalette,
                Messages.IDLE_KEYWORDS_EDIT_TITLE.get(), Messages.IDLE_KEYWORDS_EDIT_HINT.get(),
                "", false, false, true);
        mKeywordsRow.row.setOnClickListener(v -> showKeywordsEditor());
        behaviorCard.addView(mKeywordsRow.row);
        content.addView(behaviorCard);

        content.addView(HyperSettingsUi.createSmallTitle(
                this, mPalette, Messages.IDLE_LIMITS_SECTION.get(), 16));
        LinearLayout limitsCard = HyperSettingsUi.createGroupCard(this, mPalette, 0);
        mWaitRow = HyperSettingsUi.createDropdownRow(this, mPalette,
                Messages.IDLE_MAX_WAIT_TITLE.get(), Messages.IDLE_MAX_WAIT_HINT.get(),
                "", true, false);
        mWaitRow.row.setOnClickListener(v -> showLimitMenu(true));
        limitsCard.addView(mWaitRow.row);
        limitsCard.addView(HyperSettingsUi.createInsetDivider(this, mPalette));
        mBacklogRow = HyperSettingsUi.createDropdownRow(this, mPalette,
                Messages.IDLE_BACKLOG_TITLE.get(), Messages.IDLE_BACKLOG_HINT.get(),
                "", false, true);
        mBacklogRow.row.setOnClickListener(v -> showLimitMenu(false));
        limitsCard.addView(mBacklogRow.row);
        content.addView(limitsCard);

        content.addView(HyperSettingsUi.createSmallTitle(
                this, mPalette, Messages.IDLE_DATA_SECTION.get(), 16));
        LinearLayout dataCard = HyperSettingsUi.createGroupCard(this, mPalette, 8);
        mResetRow = HyperSettingsUi.createNavRow(this, mPalette,
                Messages.IDLE_RESET_TITLE.get(), Messages.IDLE_RESET_HINT.get(),
                "", false, true, true);
        mResetRow.row.setOnClickListener(v -> confirmReset());
        dataCard.addView(mResetRow.row);
        content.addView(dataCard);

        content.addView(HyperSettingsUi.createFooter(this, mPalette, Messages.IDLE_FOOTER.get()));
        render();
        return shell.root;
    }

    private Bundle delta(String key, boolean value) {
        Bundle delta = new Bundle();
        delta.putBoolean(key, value);
        return delta;
    }

    private Bundle delta(String key, int value) {
        Bundle delta = new Bundle();
        delta.putInt(key, value);
        return delta;
    }

    private void showLimitMenu(boolean wait) {
        List<HyperSettingsUi.ChoiceItem> items = new ArrayList<>();
        int[] options = wait ? IdleSchedule.MAX_WAIT_OPTIONS : IdleSchedule.MAX_BACKLOG_OPTIONS;
        int current = wait ? mMaxWaitHours : mMaxBacklog;
        int selected = -1;
        for (int option : options) {
            if (option == current) selected = items.size();
            items.add(new HyperSettingsUi.ChoiceItem(limitLabel(wait, option)));
        }
        HyperSettingsUi.showChoiceMenu(this, mPalette,
                wait ? mWaitRow.row : mBacklogRow.row, items, selected, index -> {
                    int target = options[index];
                    if (target == (wait ? mMaxWaitHours : mMaxBacklog)) return;
                    String key = wait
                            ? Config.KEY_BETA_IDLE_MAX_WAIT_HOURS : Config.KEY_BETA_IDLE_MAX_BACKLOG;
                    saveConfig(delta(key, target), null, null);
                });
    }

    private String limitLabel(boolean wait, int value) {
        if (wait) {
            if (value == 0) return Messages.IDLE_AUTO_WAIT.format(mAutoMaxWaitHours);
            return Messages.IDLE_HOURS.format(value);
        }
        if (value == 0) return Messages.IDLE_AUTO_BACKLOG.format(mAutoMaxBacklog);
        return Messages.IDLE_GROUPS.format(value);
    }

    private void showKeywordsEditor() {
        if (mMasterRow.isBusy()) return;
        final Dialog sheet = HyperSettingsUi.createBottomSheetDialog(this);
        LinearLayout card = HyperSettingsUi.createDialogCard(this, mPalette);
        card.setPadding(dp(16), dp(16), dp(16), dp(12));

        TextView heading = new TextView(this);
        heading.setText(Messages.IDLE_KEYWORDS_EDIT_TITLE.get());
        heading.setGravity(Gravity.CENTER);
        heading.setTextColor(mPalette.textPrimary);
        heading.setTextSize(17f);
        card.addView(heading, new LinearLayout.LayoutParams(-1, -2));

        final EditText input = new EditText(this);
        input.setTextColor(mPalette.textPrimary);
        input.setHintTextColor(mPalette.textTertiary);
        input.setSingleLine(false);
        input.setMinLines(6);
        input.setMaxLines(12);
        input.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE);
        input.setHint(Messages.IDLE_KEYWORDS_EDIT_HINT.get());
        input.setText(mKeywords);
        input.setSelection(input.getText().length());
        LinearLayout.LayoutParams inputLp = new LinearLayout.LayoutParams(-1, -2);
        inputLp.topMargin = dp(12);
        card.addView(input, inputLp);

        LinearLayout buttons = new LinearLayout(this);
        buttons.setOrientation(LinearLayout.HORIZONTAL);
        TextView cancel = HyperSettingsUi.createSheetButton(this, mPalette,
                Messages.CANCEL.get(), HyperSettingsUi.CapsuleStyle.SECONDARY_GRAY);
        TextView save = HyperSettingsUi.createSheetButton(this, mPalette,
                Messages.SAVE.get(), HyperSettingsUi.CapsuleStyle.PRIMARY_BLUE);
        buttons.addView(cancel, new LinearLayout.LayoutParams(0, dp(46), 1f));
        LinearLayout.LayoutParams saveLp = new LinearLayout.LayoutParams(0, dp(46), 1f);
        saveLp.leftMargin = dp(10);
        buttons.addView(save, saveLp);
        LinearLayout.LayoutParams buttonsLp = new LinearLayout.LayoutParams(-1, -2);
        buttonsLp.topMargin = dp(12);
        card.addView(buttons, buttonsLp);

        cancel.setOnClickListener(v -> sheet.dismiss());
        save.setOnClickListener(v -> {
            String raw = input.getText() == null ? "" : input.getText().toString();
            List<String> parsed = IdleSchedule.parseKeywords(raw);
            if (raw.trim().split("\\r?\\n").length > IdleSchedule.MAX_KEYWORDS) {
                ToastHelper.show(this, Messages.IDLE_TOO_MANY_KEYWORDS.format(IdleSchedule.MAX_KEYWORDS));
                return;
            }
            String normalized = String.join("\n", parsed);
            if (normalized.length() > IdleSchedule.MAX_KEYWORDS_CHARS) {
                ToastHelper.show(this, Messages.IDLE_TOO_MANY_KEYWORDS.format(IdleSchedule.MAX_KEYWORDS));
                return;
            }
            sheet.dismiss();
            Bundle delta = new Bundle();
            delta.putString(Config.KEY_BETA_IDLE_KEYWORDS, normalized);
            saveConfig(delta, null, null);
        });
        HyperSettingsUi.attachBottomSheetContent(this, sheet, card);
        sheet.show();
    }

    private void confirmReset() {
        HyperSettingsUi.showConfirmDialog(this, mPalette,
                Messages.IDLE_RESET_CONFIRM_TITLE.get(), Messages.IDLE_RESET_CONFIRM_BODY.get(),
                Messages.IDLE_RESET_ACTION.get(), true, this::resetLearning);
    }

    private void resetLearning() {
        HyperSettingsUi.FEATURE_IO.execute(() -> {
            Bundle result = null;
            try {
                result = getContentResolver().call(Uri.parse("content://" + Config.AUTHORITY),
                        Config.METHOD_RESET_IDLE_LEARNING, null, null);
            } catch (RuntimeException ignored) {
            }
            final Bundle reply = result;
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()) return;
                if (reply != null && "0".equals(reply.getString("status"))) {
                    ToastHelper.show(this, Messages.IDLE_RESET_DONE.get());
                    applyConfig(reply);
                    loadData();
                } else {
                    ToastHelper.show(this, Messages.IDLE_SAVE_FAILED.get());
                }
            });
        });
    }

    private void saveConfig(Bundle delta, Runnable onSuccess, Runnable onFailure) {
        HyperSettingsUi.saveConfigAsync(this, HyperSettingsUi.FEATURE_IO, null, delta,
                result -> {
                    if (onSuccess != null) onSuccess.run();
                    applyConfig(result);
                },
                () -> {
                    if (onFailure != null) onFailure.run();
                },
                Messages.IDLE_SAVE_FAILED.get());
    }

    private void loadData() {
        HyperSettingsUi.FEATURE_IO.execute(() -> {
            Bundle config = HyperSettingsUi.callGetConfig(this);
            Bundle idle = null;
            try {
                idle = getContentResolver().call(Uri.parse("content://" + Config.AUTHORITY),
                        Config.METHOD_GET_IDLE_LEARNING, null, null);
            } catch (RuntimeException ignored) {
            }
            final Bundle cfgResult = config;
            final Bundle idleResult = idle;
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()) return;
                if (cfgResult != null) applyConfig(cfgResult);
                if (idleResult != null && "0".equals(idleResult.getString("status"))) {
                    applyLearning(idleResult);
                }
            });
        });
    }

    private void applyConfig(Bundle config) {
        mEnabled = config.getBoolean(Config.KEY_BETA_IDLE_ENABLED, Config.DEFAULT_BETA_IDLE_ENABLED);
        mClassify = config.getBoolean(Config.KEY_BETA_IDLE_CLASSIFY, Config.DEFAULT_BETA_IDLE_CLASSIFY);
        mKeywordsEnabled = config.getBoolean(Config.KEY_BETA_IDLE_KEYWORDS_ENABLED,
                Config.DEFAULT_BETA_IDLE_KEYWORDS_ENABLED);
        mKeywords = config.getString(Config.KEY_BETA_IDLE_KEYWORDS, "");
        mMaxWaitHours = IdleSchedule.sanitizeMaxWaitHours(config.getInt(
                Config.KEY_BETA_IDLE_MAX_WAIT_HOURS, Config.DEFAULT_BETA_IDLE_MAX_WAIT_HOURS));
        mMaxBacklog = IdleSchedule.sanitizeMaxBacklog(config.getInt(
                Config.KEY_BETA_IDLE_MAX_BACKLOG, Config.DEFAULT_BETA_IDLE_MAX_BACKLOG));
        mLearned = config.getBoolean(Config.KEY_BETA_IDLE_LEARNED, false);
        mWindowStart = config.getInt(Config.KEY_BETA_IDLE_WINDOW_START, -1);
        mWindowHours = config.getInt(Config.KEY_BETA_IDLE_WINDOW_HOURS, 0);
        mProgressHours = config.getInt(Config.KEY_BETA_IDLE_PROGRESS_HOURS, 0);
        mSamples = config.getInt(Config.KEY_BETA_IDLE_SAMPLE_COUNT, 0);
        render();
    }

    private void applyLearning(Bundle idle) {
        int[] buckets = idle.getIntArray("buckets");
        if (buckets != null) {
            mBuckets = new int[IdleSchedule.BUCKETS];
            System.arraycopy(buckets, 0, mBuckets, 0, Math.min(buckets.length, mBuckets.length));
        }
        mAutoMaxWaitHours = idle.getInt("auto_max_wait_hours", mAutoMaxWaitHours);
        mAutoMaxBacklog = idle.getInt("auto_max_backlog", mAutoMaxBacklog);
        mDailyMessages = idle.getInt("daily_messages", mDailyMessages);
        render();
    }

    private void render() {
        if (mMasterRow == null) return;
        mMasterRow.toggle.setChecked(mEnabled, false);
        mClassifyRow.toggle.setChecked(mClassify, false);
        mKeywordsEnabledRow.toggle.setChecked(mKeywordsEnabled, false);
        List<String> parsed = IdleSchedule.parseKeywords(mKeywords);
        mKeywordsRow.value.setText(Messages.IDLE_KEYWORDS_COUNT.format(parsed.size()));

        boolean active = mEnabled && mLearned && mWindowStart >= 0 && mWindowHours > 0;
        if (active) {
            mStatusRow.value.setText(Messages.IDLE_STATE_ACTIVE.get());
            mStatusRow.summary.setText(Messages.IDLE_WINDOW_VALUE.format(
                    windowLabel(mWindowStart, mWindowHours)));
            mStatusRow.summary.setVisibility(View.VISIBLE);
        } else if (mEnabled) {
            mStatusRow.value.setText(Messages.IDLE_STATE_LEARNING.get());
            mStatusRow.summary.setText(Messages.IDLE_LEARNING_PROGRESS.format(
                    mProgressHours, mSamples));
            mStatusRow.summary.setVisibility(View.VISIBLE);
        } else {
            mStatusRow.value.setText(Messages.IDLE_STATE_OFF.get());
            mStatusRow.summary.setText(Messages.IDLE_OFF_HINT.get());
            mStatusRow.summary.setVisibility(View.VISIBLE);
        }
        if (mLearned && mWindowStart >= 0 && mWindowHours > 0) {
            mWindowRow.value.setText(windowLabel(mWindowStart, mWindowHours));
        } else {
            mWindowRow.value.setText(Messages.IDLE_WINDOW_NONE.get());
        }
        if (mLearned && mDailyMessages > 0) {
            mStatusRow.summary.setText(Messages.IDLE_DAILY_MESSAGES.format(mDailyMessages)
                    + " · " + Messages.IDLE_WINDOW_VALUE.format(windowLabel(mWindowStart, mWindowHours)));
        }
        mWaitRow.value.setText(limitLabel(true, mMaxWaitHours));
        mBacklogRow.value.setText(limitLabel(false, mMaxBacklog));
        mChart.setData(mBuckets, active ? mWindowStart : -1, mWindowHours);
        HyperSettingsUi.setRowDimmed(mClassifyRow.row, !mEnabled);
        HyperSettingsUi.setRowDimmed(mKeywordsEnabledRow.row, !mEnabled);
        HyperSettingsUi.setRowDimmed(mKeywordsRow.row, !mEnabled);
        HyperSettingsUi.setRowDimmed(mWaitRow.row, !mEnabled);
        HyperSettingsUi.setRowDimmed(mBacklogRow.row, !mEnabled);
    }

    private static String windowLabel(int start, int hours) {
        int end = (start + hours) % 24;
        return String.format(Locale.ROOT, "%02d:00–%02d:00", start, end);
    }

    private int dp(int value) {
        return HyperSettingsUi.dp(this, value);
    }

    /** Small pure-Canvas 24-hour bar chart in the shared HyperOS palette. */
    private static final class ActivityBarView extends View {
        private final HyperSettingsUi.Palette palette;
        private final Paint barPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint windowPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint labelPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path path = new Path();
        private final RectF rect = new RectF();
        private int[] buckets = new int[IdleSchedule.BUCKETS];
        private int windowStart = -1;
        private int windowHours;
        private float density;

        ActivityBarView(Context context, HyperSettingsUi.Palette palette) {
            super(context);
            this.palette = palette;
            this.density = context.getResources().getDisplayMetrics().density;
            labelPaint.setColor(palette.textTertiary);
            labelPaint.setTextSize(9.5f * density);
            labelPaint.setTextAlign(Paint.Align.CENTER);
            windowPaint.setColor(palette.accentSoftBg);
            barPaint.setColor(palette.accent);
        }

        void setData(int[] values, int quietStart, int quietHours) {
            if (values != null) {
                this.buckets = new int[IdleSchedule.BUCKETS];
                System.arraycopy(values, 0, this.buckets, 0,
                        Math.min(values.length, this.buckets.length));
            }
            this.windowStart = quietStart;
            this.windowHours = quietHours;
            invalidate();
        }

        @Override
        protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            int count = IdleSchedule.BUCKETS;
            float padBottom = 16f * density;
            float padTop = 4f * density;
            float w = getWidth();
            float h = getHeight() - padBottom - padTop;
            if (w <= 0 || h <= 0) return;
            float slot = w / count;
            float barWidth = Math.max(2f * density, slot * 0.56f);
            int max = 1;
            for (int value : buckets) max = Math.max(max, value);

            if (windowStart >= 0 && windowHours > 0) {
                // Quiet window may wrap past midnight; draw in at most two runs.
                for (int i = 0; i < count; i++) {
                    int hour = (windowStart + i) % count;
                    int cell = hour;
                    rect.set(cell * slot, padTop, (cell + 1) * slot, padTop + h);
                    canvas.drawRoundRect(rect, 4f * density, 4f * density, windowPaint);
                    if (i + 1 >= windowHours) break;
                }
            }

            for (int i = 0; i < count; i++) {
                float valueRatio = (float) buckets[i] / (float) max;
                float barH = Math.max(1.5f * density, h * valueRatio);
                float left = i * slot + (slot - barWidth) / 2f;
                float top = padTop + h - barH;
                rect.set(left, top, left + barWidth, padTop + h);
                int alpha = buckets[i] <= 0 ? 70 : 255;
                barPaint.setAlpha(alpha);
                path.reset();
                path.addRoundRect(rect, barWidth / 2f, barWidth / 2f, Path.Direction.CW);
                canvas.drawPath(path, barPaint);
            }
            barPaint.setAlpha(255);
            float baseline = getHeight() - 2f * density;
            for (int hour = 0; hour < count; hour += 6) {
                float cx = (hour + 0.5f) * slot;
                canvas.drawText(String.format(Locale.ROOT, "%02d", hour), cx, baseline, labelPaint);
            }
        }
    }

    private static final class ToastHelper {
        private ToastHelper() {}

        static void show(Context context, String text) {
            android.widget.Toast.makeText(context, text, android.widget.Toast.LENGTH_SHORT).show();
        }
    }
}
