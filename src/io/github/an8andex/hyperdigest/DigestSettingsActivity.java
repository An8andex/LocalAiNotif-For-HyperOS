package io.github.an8andex.hyperdigest;

import android.Manifest;
import android.app.Activity;
import android.app.Dialog;
import android.app.NotificationManager;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.text.InputType;
import android.view.Gravity;
import android.view.HapticFeedbackConstants;
import android.view.View;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Locale;

/** Settings page for the beta fixed-time message digest. */
public final class DigestSettingsActivity extends Activity {
    private static final int REQUEST_NOTIFICATIONS = 0x4d47;

    private HyperSettingsUi.Palette mPalette;
    private HyperSettingsUi.SwitchRowParts mMasterRow;
    private HyperSettingsUi.SwitchRowParts mPromotionsRow;
    private HyperSettingsUi.NavRowParts mTimesRow;
    private HyperSettingsUi.NavRowParts mStatusRow;
    private HyperSettingsUi.NavRowParts mLastRow;
    private HyperSettingsUi.NavRowParts mPermissionRow;
    private HyperSettingsUi.NavRowParts mHistoryRow;
    private HyperSettingsUi.NavRowParts mTestRow;
    private int mHistoryCount = -1;

    private boolean mEnabled;
    private boolean mIncludePromotions;
    private String mTimes = Config.DEFAULT_DIGEST_TIMES;
    private long mLastAt;
    private int mLastCount;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        boolean dark = HyperSettingsUi.applyTheme(this);
        super.onCreate(savedInstanceState);
        mPalette = HyperSettingsUi.Palette.of(dark);
        HyperSettingsUi.configureEdgeToEdge(this, mPalette);
        setContentView(buildView());
    }

    @Override
    protected void onResume() {
        super.onResume();
        loadConfig();
        loadHistoryCount();
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == REQUEST_NOTIFICATIONS) render();
    }

    private View buildView() {
        String pageTitle = Messages.DIGEST_TITLE.get();
        setTitle(pageTitle);
        HyperSettingsUi.PageShell shell = HyperSettingsUi.buildPageShell(
                this, mPalette, pageTitle, true);
        LinearLayout content = shell.content;

        LinearLayout masterCard = HyperSettingsUi.createGroupCard(this, mPalette, 0);
        mMasterRow = HyperSettingsUi.createSwitchRow(this, mPalette,
                Messages.DIGEST_MASTER_TITLE.get(), Messages.DIGEST_MASTER_HINT.get(),
                false, true, true);
        mMasterRow.row.setOnClickListener(v -> {
            if (mMasterRow.isBusy()) return;
            boolean target = !mMasterRow.toggle.isChecked();
            v.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
            mMasterRow.toggle.setChecked(target, true);
            mMasterRow.setBusy(true);
            saveConfig(boolDelta(Config.KEY_DIGEST_ENABLED, target),
                    () -> mMasterRow.setBusy(false),
                    () -> {
                        mMasterRow.toggle.setChecked(!target, true);
                        mMasterRow.setBusy(false);
                    });
        });
        masterCard.addView(mMasterRow.row);
        content.addView(masterCard);

        content.addView(HyperSettingsUi.createSmallTitle(
                this, mPalette, Messages.DIGEST_STATUS_SECTION.get(), 16));
        LinearLayout statusCard = HyperSettingsUi.createGroupCard(this, mPalette, 0);
        mStatusRow = staticRow(statusCard,
                Messages.DIGEST_NEXT_TITLE.get(), null, Messages.DIGEST_NEXT_NONE.get(), true, false);
        statusCard.addView(HyperSettingsUi.createInsetDivider(this, mPalette));
        mLastRow = staticRow(statusCard,
                Messages.DIGEST_LAST_TITLE.get(), null, Messages.DIGEST_LAST_NONE.get(), false, false);
        statusCard.addView(HyperSettingsUi.createInsetDivider(this, mPalette));
        mPermissionRow = staticRow(statusCard,
                Messages.DIGEST_PERMISSION_TITLE.get(), Messages.DIGEST_PERMISSION_HINT.get(),
                Messages.DIGEST_PERMISSION_OFF.get(), false, false);
        mPermissionRow.row.setOnClickListener(v -> requestNotificationPermission());
        statusCard.addView(HyperSettingsUi.createInsetDivider(this, mPalette));
        mHistoryRow = HyperSettingsUi.createNavRow(this, mPalette,
                Messages.DIGEST_HISTORY_TITLE.get(), Messages.DIGEST_HISTORY_HINT.get(),
                Messages.DIGEST_HISTORY_VIEW.get(), false, false, true);
        mHistoryRow.row.setOnClickListener(v ->
                startActivity(new Intent(this, DigestHistoryActivity.class)));
        statusCard.addView(mHistoryRow.row);
        content.addView(statusCard);

        content.addView(HyperSettingsUi.createSmallTitle(
                this, mPalette, Messages.DIGEST_PUSH_SECTION.get(), 16));
        LinearLayout pushCard = HyperSettingsUi.createGroupCard(this, mPalette, 0);
        mTimesRow = HyperSettingsUi.createNavRow(this, mPalette,
                Messages.DIGEST_TIMES_TITLE.get(), Messages.DIGEST_TIMES_HINT.get(),
                "", false, true, false);
        mTimesRow.row.setOnClickListener(v -> showTimesEditor());
        pushCard.addView(mTimesRow.row);
        pushCard.addView(HyperSettingsUi.createInsetDivider(this, mPalette));
        mPromotionsRow = HyperSettingsUi.createSwitchRow(this, mPalette,
                Messages.DIGEST_PROMOTIONS_TITLE.get(), Messages.DIGEST_PROMOTIONS_HINT.get(),
                false, false, true);
        mPromotionsRow.row.setOnClickListener(v -> {
            if (mPromotionsRow.isBusy()) return;
            boolean target = !mPromotionsRow.toggle.isChecked();
            v.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
            mPromotionsRow.toggle.setChecked(target, true);
            mPromotionsRow.setBusy(true);
            saveConfig(boolDelta(Config.KEY_DIGEST_INCLUDE_PROMOTIONS, target),
                    () -> mPromotionsRow.setBusy(false),
                    () -> {
                        mPromotionsRow.toggle.setChecked(!target, true);
                        mPromotionsRow.setBusy(false);
                    });
        });
        pushCard.addView(mPromotionsRow.row);
        content.addView(pushCard);

        LinearLayout testCard = HyperSettingsUi.createGroupCard(this, mPalette, 8);
        mTestRow = HyperSettingsUi.createNavRow(this, mPalette,
                Messages.DIGEST_TEST_TITLE.get(), Messages.DIGEST_TEST_HINT.get(),
                Messages.DIGEST_TEST_VALUE.get(), false, true, true);
        mTestRow.row.setOnClickListener(v -> runDigestNow());
        testCard.addView(mTestRow.row);
        content.addView(testCard);

        content.addView(HyperSettingsUi.createFooter(this, mPalette, Messages.DIGEST_FOOTER.get()));
        render();
        return shell.root;
    }

    private HyperSettingsUi.NavRowParts staticRow(LinearLayout card, String title, String summary,
            String value, boolean roundTop, boolean roundBottom) {
        HyperSettingsUi.NavRowParts row = HyperSettingsUi.createNavRow(this, mPalette,
                title, summary, value, false, roundTop, roundBottom);
        row.chevron.setVisibility(View.GONE);
        row.row.setClickable(false);
        row.row.setFocusable(false);
        card.addView(row.row);
        return row;
    }

    private Bundle boolDelta(String key, boolean value) {
        Bundle delta = new Bundle();
        delta.putBoolean(key, value);
        return delta;
    }

    private void showTimesEditor() {
        final Dialog sheet = HyperSettingsUi.createBottomSheetDialog(this);
        LinearLayout card = HyperSettingsUi.createDialogCard(this, mPalette);
        card.setPadding(dp(16), dp(16), dp(16), dp(12));

        TextView heading = new TextView(this);
        heading.setText(Messages.DIGEST_TIMES_TITLE.get());
        heading.setGravity(Gravity.CENTER);
        heading.setTextColor(mPalette.textPrimary);
        heading.setTextSize(17f);
        card.addView(heading, new LinearLayout.LayoutParams(-1, -2));

        final EditText input = new EditText(this);
        input.setTextColor(mPalette.textPrimary);
        input.setHintTextColor(mPalette.textTertiary);
        input.setSingleLine(false);
        input.setMinLines(4);
        input.setMaxLines(8);
        input.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE);
        input.setHint(Messages.DIGEST_TIMES_HINT.get());
        input.setText(mTimes);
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
            List<Integer> parsed = DigestSchedule.parseTimes(raw);
            if (!raw.trim().isEmpty() && parsed.isEmpty()) {
                Toast.makeText(this, Messages.DIGEST_INVALID_TIME.get(), Toast.LENGTH_SHORT).show();
                return;
            }
            if (DigestSchedule.countValidTimes(raw) > DigestSchedule.MAX_TIMES) {
                Toast.makeText(this, Messages.DIGEST_TOO_MANY_TIMES.get(), Toast.LENGTH_SHORT).show();
                return;
            }
            String normalized = DigestSchedule.normalizeTimes(raw);
            sheet.dismiss();
            Bundle delta = new Bundle();
            delta.putString(Config.KEY_DIGEST_TIMES, normalized);
            saveConfig(delta, null, null);
        });
        HyperSettingsUi.attachBottomSheetContent(this, sheet, card);
        sheet.show();
    }

    private boolean notificationsEnabled() {
        NotificationManager nm = getSystemService(NotificationManager.class);
        return nm != null && nm.areNotificationsEnabled();
    }

    private void requestNotificationPermission() {
        if (notificationsEnabled()) {
            Toast.makeText(this, Messages.DIGEST_PERMISSION_ON.get(), Toast.LENGTH_SHORT).show();
            return;
        }
        if (Build.VERSION.SDK_INT >= 33) {
            requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, REQUEST_NOTIFICATIONS);
        } else {
            startActivity(new Intent(android.provider.Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                    .putExtra(android.provider.Settings.EXTRA_APP_PACKAGE, getPackageName()));
        }
    }

    private void runDigestNow() {
        if (!mEnabled) {
            Toast.makeText(this, Messages.DIGEST_ENABLE_FIRST.get(), Toast.LENGTH_SHORT).show();
            return;
        }
        if (!notificationsEnabled()) {
            Toast.makeText(this, Messages.DIGEST_PERMISSION_OFF.get(), Toast.LENGTH_SHORT).show();
            return;
        }
        sendBroadcast(new Intent(Config.ACTION_DIGEST_NOW).setPackage("android"));
        Toast.makeText(this, Messages.DIGEST_TRIGGERED.get(), Toast.LENGTH_SHORT).show();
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
                Messages.DIGEST_SAVE_FAILED.get());
    }

    private void loadHistoryCount() {
        HyperSettingsUi.FEATURE_IO.execute(() -> {
            int count = 0;
            try {
                Bundle reply = getContentResolver().call(
                        Uri.parse("content://" + Config.AUTHORITY),
                        Config.METHOD_GET_DIGEST_HISTORY, null, null);
                if (reply != null && "0".equals(reply.getString("status"))) {
                    count = new org.json.JSONArray(reply.getString("history", "[]")).length();
                }
            } catch (RuntimeException | org.json.JSONException ignored) {
            }
            final int resolved = count;
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()) return;
                mHistoryCount = resolved;
                render();
            });
        });
    }

    private void loadConfig() {
        HyperSettingsUi.FEATURE_IO.execute(() -> {
            Bundle result = HyperSettingsUi.callGetConfig(this);
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed() || result == null) return;
                applyConfig(result);
            });
        });
    }

    private void applyConfig(Bundle config) {
        mEnabled = config.getBoolean(Config.KEY_DIGEST_ENABLED, Config.DEFAULT_DIGEST_ENABLED);
        mIncludePromotions = config.getBoolean(Config.KEY_DIGEST_INCLUDE_PROMOTIONS,
                Config.DEFAULT_DIGEST_INCLUDE_PROMOTIONS);
        mTimes = config.getString(Config.KEY_DIGEST_TIMES, Config.DEFAULT_DIGEST_TIMES);
        mLastAt = config.getLong(Config.KEY_DIGEST_LAST_AT, 0L);
        mLastCount = config.getInt(Config.KEY_DIGEST_LAST_COUNT, 0);
        render();
    }

    private void render() {
        if (mMasterRow == null) return;
        mMasterRow.toggle.setChecked(mEnabled, false);
        mPromotionsRow.toggle.setChecked(mIncludePromotions, false);
        List<Integer> times = DigestSchedule.parseTimes(mTimes);
        mTimesRow.value.setText(times.isEmpty() ? Messages.DIGEST_TIMES_EMPTY.get() : mTimes.replace("\n", "  "));
        if (mEnabled && !times.isEmpty()) {
            long next = DigestSchedule.nextTriggerAt(times, System.currentTimeMillis());
            mStatusRow.value.setText(next > 0 ? formatMillis(next) : Messages.DIGEST_NEXT_NONE.get());
        } else {
            mStatusRow.value.setText(mEnabled
                    ? Messages.DIGEST_NEXT_NONE.get() : Messages.DIGEST_STATE_OFF.get());
        }
        if (mLastAt > 0) {
            mLastRow.value.setText(Messages.DIGEST_LAST_VALUE.format(formatMillis(mLastAt), mLastCount));
        } else {
            mLastRow.value.setText(Messages.DIGEST_LAST_NONE.get());
        }
        boolean permission = notificationsEnabled();
        mPermissionRow.value.setText(permission
                ? Messages.DIGEST_PERMISSION_ON.get() : Messages.DIGEST_PERMISSION_OFF.get());
        mTestRow.row.setClickable(mEnabled);
        mTestRow.row.setAlpha(mEnabled ? 1f : 0.5f);
        HyperSettingsUi.setRowDimmed(mPromotionsRow.row, !mEnabled);
        if (mHistoryRow != null) {
            mHistoryRow.value.setText(mHistoryCount < 0
                    ? Messages.DIGEST_HISTORY_VIEW.get()
                    : Messages.DIGEST_HISTORY_COUNT.format(mHistoryCount));
        }
    }

    private static String formatMillis(long millis) {
        return DateTimeFormatter.ofPattern("MM-dd HH:mm", Locale.ROOT)
                .format(Instant.ofEpochMilli(millis).atZone(ZoneId.systemDefault()));
    }

    private int dp(int value) {
        return HyperSettingsUi.dp(this, value);
    }
}
