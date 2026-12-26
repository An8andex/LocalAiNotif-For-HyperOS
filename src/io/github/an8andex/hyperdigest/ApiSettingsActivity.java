package io.github.an8andex.hyperdigest;

import android.app.Activity;
import android.app.Dialog;
import android.os.Bundle;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import java.util.Locale;

/**
 * Third-party OpenAI-compatible endpoint settings.
 *
 * <p>Engine choice lives in Inference settings and this page is only reachable while the
 * third-party API engine is active. Every value is round-tripped through the :inference provider;
 * the API key is write-only and never read back.
 */
public final class ApiSettingsActivity extends Activity implements SummaryProbeUi.Host {
    private static final String K_ENGINE = Config.KEY_INFERENCE_ENGINE;
    private static final String K_URL = Config.KEY_API_URL;
    private static final String K_KEY = Config.KEY_API_KEY;
    private static final String K_MODEL = Config.KEY_API_MODEL;
    private static final String K_PROMPT = Config.KEY_API_PROMPT;
    private static final String K_MAX = Config.KEY_API_MAX_TOKENS;
    private static final String K_TEMP = Config.KEY_API_TEMPERATURE;
    private static final String K_NO_THINK = Config.KEY_API_NO_THINK;
    private static final String K_PRIVACY_MASK = Config.KEY_API_PRIVACY_MASK;
    private static final String K_KEY_SET = Config.KEY_API_KEY_SET;

    private HyperSettingsUi.Palette palette;
    private HyperSettingsUi.SwitchRowParts noThinkRow, privacyRow;
    private HyperSettingsUi.NavRowParts urlRow, modelRow, promptRow, maxRow, tempRow, keyRow, testRow;
    private Bundle config = new Bundle();
    private boolean busy;

    @Override
    protected void onCreate(Bundle state) {
        boolean dark = HyperSettingsUi.applyTheme(this);
        super.onCreate(state);
        palette = HyperSettingsUi.Palette.of(dark);
        HyperSettingsUi.configureEdgeToEdge(this, palette);
        setContentView(buildView());
        SummaryProbeUi.attach(this);
        load();
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        SummaryProbeUi.onPermissionResult(this, requestCode, grantResults);
    }

    @Override
    protected void onDestroy() {
        SummaryProbeUi.detach(this);
        super.onDestroy();
    }

    @Override
    public Activity activity() {
        return this;
    }

    @Override
    public void setProbeBusy(boolean running) {
        if (testRow == null) return;
        testRow.row.setClickable(!running);
        testRow.value.setText(running ? Messages.TEST_RUNNING.get() : Messages.TEST_START.get());
    }

    private View buildView() {
        HyperSettingsUi.PageShell shell = HyperSettingsUi.buildPageShell(
                this, palette, Messages.THIRD_PARTY_API.get(), true);
        LinearLayout content = shell.content;

        content.addView(HyperSettingsUi.createSmallTitle(
                this, palette, Messages.API_SERVICE_PARAMS.get(), 4));
        LinearLayout api = HyperSettingsUi.createGroupCard(this, palette, 0);
        urlRow = nav(api, K_URL, Messages.API_URL_TITLE.get(),
                Messages.API_URL_HINT.get(), Messages.API_INPUT_PLACEHOLDER.get());
        modelRow = nav(api, K_MODEL, Messages.API_MODEL_TITLE.get(),
                Messages.API_MODEL_HINT.get(), Messages.API_VALUE_NOT_SET.get());
        promptRow = nav(api, K_PROMPT, Messages.MODEL_PROMPT.get(),
                Messages.MODEL_PROMPT_HINT.get(), Messages.PROMPT_BUILTIN.get());
        maxRow = nav(api, K_MAX, Messages.API_MAX_TITLE.get(),
                Messages.API_MAX_HINT.get(), String.valueOf(Config.DEFAULT_API_MAX_TOKENS));
        tempRow = nav(api, K_TEMP, Messages.API_TEMP_TITLE.get(),
                Messages.API_TEMP_HINT.get(),
                String.format(Locale.ROOT, "%.1f", Config.DEFAULT_API_TEMPERATURE));
        keyRow = nav(api, K_KEY, Messages.API_KEY_TITLE.get(),
                Messages.API_KEY_HINT.get(), Messages.API_KEY_VALUE_NOT_SET.get());
        content.addView(api);

        content.addView(HyperSettingsUi.createSmallTitle(
                this, palette, Messages.API_OUTPUT_SECTION.get(), 18));
        LinearLayout behavior = HyperSettingsUi.createGroupCard(this, palette, 0);
        noThinkRow = HyperSettingsUi.createSwitchRow(this, palette,
                Messages.API_NO_THINK_TITLE.get(), Messages.API_NO_THINK_HINT.get(),
                true, true, false);
        noThinkRow.row.setOnClickListener(v -> toggleNoThink());
        behavior.addView(noThinkRow.row);
        behavior.addView(HyperSettingsUi.createInsetDivider(this, palette));
        privacyRow = HyperSettingsUi.createSwitchRow(this, palette,
                Messages.API_PRIVACY_TITLE.get(), Messages.API_PRIVACY_HINT.get(),
                false, false, true);
        privacyRow.row.setOnClickListener(v -> togglePrivacyMask());
        behavior.addView(privacyRow.row);
        content.addView(behavior);

        content.addView(HyperSettingsUi.createSmallTitle(
                this, palette, Messages.API_SELF_TEST_SECTION.get(), 18));
        LinearLayout test = HyperSettingsUi.createGroupCard(this, palette, 0);
        testRow = HyperSettingsUi.createNavRow(this, palette,
                Messages.SEND_TEST_NOTIFICATION.get(), Messages.SEND_TEST_HINT.get(),
                Messages.TEST_START.get(), false, true, true);
        testRow.row.setOnClickListener(v -> SummaryProbeUi.run(this));
        test.addView(testRow.row);
        content.addView(test);

        content.addView(HyperSettingsUi.createFooter(this, palette, Messages.API_FOOTER.get()));
        return shell.root;
    }

    private HyperSettingsUi.NavRowParts nav(LinearLayout card, String key, String title,
            String summary, String value) {
        boolean first = card.getChildCount() == 0;
        if (!first) card.addView(HyperSettingsUi.createInsetDivider(this, palette));
        HyperSettingsUi.NavRowParts row = HyperSettingsUi.createNavRow(
                this, palette, title, summary, value, false, first, false);
        row.row.setOnClickListener(v -> edit(key, title));
        card.addView(row.row);
        return row;
    }

    // ---- fields --------------------------------------------------------------

    private void edit(String key, String title) {
        if (busy) return;
        final Dialog sheet = HyperSettingsUi.createBottomSheetDialog(this);
        LinearLayout card = HyperSettingsUi.createDialogCard(this, palette);
        card.setPadding(dp(16), dp(16), dp(16), dp(12));

        TextView heading = new TextView(this);
        heading.setText(title);
        heading.setGravity(Gravity.CENTER);
        heading.setTextColor(palette.textPrimary);
        heading.setTextSize(17f);
        card.addView(heading, new LinearLayout.LayoutParams(-1, -2));

        final EditText input = new EditText(this);
        input.setTextColor(palette.textPrimary);
        input.setHintTextColor(palette.textTertiary);
        if (key.equals(K_PROMPT)) {
            input.setSingleLine(false);
            input.setMinLines(4);
            input.setMaxLines(8);
            input.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE);
        } else {
            input.setSingleLine(true);
            input.setInputType(InputType.TYPE_CLASS_TEXT);
        }
        if (key.equals(K_KEY)) {
            input.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
            input.setHint(config.getBoolean(K_KEY_SET, false)
                    ? Messages.API_KEY_HINT_SET.get() : Messages.API_KEY_HINT_NEW.get());
        } else if (key.equals(K_MAX)) {
            input.setInputType(InputType.TYPE_CLASS_NUMBER);
            input.setText(String.valueOf(config.getInt(K_MAX, Config.DEFAULT_API_MAX_TOKENS)));
            input.setSelection(input.getText().length());
        } else if (key.equals(K_TEMP)) {
            input.setInputType(InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL);
            input.setText(String.format(Locale.ROOT, "%.1f",
                    config.getFloat(K_TEMP, Config.DEFAULT_API_TEMPERATURE)));
            input.setSelection(input.getText().length());
        } else if (key.equals(K_PROMPT)) {
            input.setHint(Messages.API_PROMPT_LEAVE_EMPTY.get());
            input.setText(config.getString(key, ""));
            input.setSelection(input.getText().length());
        } else {
            input.setText(config.getString(key, ""));
            input.setSelection(input.getText().length());
        }
        LinearLayout.LayoutParams inputLp = new LinearLayout.LayoutParams(-1, -2);
        inputLp.topMargin = dp(12);
        card.addView(input, inputLp);

        LinearLayout buttons = new LinearLayout(this);
        buttons.setOrientation(LinearLayout.HORIZONTAL);
        TextView cancel = HyperSettingsUi.createSheetButton(this, palette, Messages.CANCEL.get(),
                HyperSettingsUi.CapsuleStyle.SECONDARY_GRAY);
        TextView save = HyperSettingsUi.createSheetButton(this, palette, Messages.SAVE.get(),
                HyperSettingsUi.CapsuleStyle.PRIMARY_BLUE);
        buttons.addView(cancel, new LinearLayout.LayoutParams(0, dp(46), 1f));
        LinearLayout.LayoutParams saveLp = new LinearLayout.LayoutParams(0, dp(46), 1f);
        saveLp.leftMargin = dp(10);
        buttons.addView(save, saveLp);
        LinearLayout.LayoutParams buttonsLp = new LinearLayout.LayoutParams(-1, -2);
        buttonsLp.topMargin = dp(12);
        card.addView(buttons, buttonsLp);

        cancel.setOnClickListener(v -> sheet.dismiss());
        save.setOnClickListener(v -> {
            String value = input.getText() == null ? "" : input.getText().toString().trim();
            sheet.dismiss();
            saveField(key, value);
        });
        HyperSettingsUi.attachBottomSheetContent(this, sheet, card);
        sheet.show();
    }

    private void saveField(String key, String value) {
        if (busy) return;
        Bundle delta = new Bundle();
        if (key.equals(K_MAX)) {
            int parsed;
            try {
                parsed = Integer.parseInt(value);
            } catch (RuntimeException bad) {
                toast(Messages.API_INVALID_TOKENS.get());
                return;
            }
            if (parsed < 64 || parsed > Config.API_MAX_TOKENS_LIMIT) {
                toast(Messages.API_INVALID_TOKENS.get());
                return;
            }
            delta.putInt(key, parsed);
        } else if (key.equals(K_TEMP)) {
            float parsed;
            try {
                parsed = Float.parseFloat(value);
            } catch (RuntimeException bad) {
                toast(Messages.API_INVALID_TEMPERATURE.get());
                return;
            }
            if (!(parsed >= 0f && parsed <= 2f)) {
                toast(Messages.API_INVALID_TEMPERATURE.get());
                return;
            }
            delta.putFloat(key, parsed);
        } else if (key.equals(K_KEY)) {
            if ("clear".equalsIgnoreCase(value)) delta.putString(key, "");
            else if (value.isEmpty()) return;
            else delta.putString(key, value);
        } else if (key.equals(K_MODEL) && value.isEmpty()) {
            toast(Messages.API_MODEL_REQUIRED.get());
            return;
        } else if (key.equals(K_URL) && !value.isEmpty() && !value.startsWith("https://")) {
            toast(Messages.API_INVALID_HTTPS.get());
            return;
        } else {
            delta.putString(key, value);
        }
        saveApi(delta);
    }

    private void toggleNoThink() {
        if (busy) return;
        boolean target = !noThinkRow.toggle.isChecked();
        noThinkRow.row.performHapticFeedback(4);
        noThinkRow.toggle.setChecked(target, true);
        Bundle delta = new Bundle();
        delta.putBoolean(K_NO_THINK, target);
        saveApi(delta);
    }

    private void togglePrivacyMask() {
        if (busy) return;
        boolean target = !privacyRow.toggle.isChecked();
        privacyRow.row.performHapticFeedback(4);
        privacyRow.toggle.setChecked(target, true);
        Bundle delta = new Bundle();
        delta.putBoolean(K_PRIVACY_MASK, target);
        saveApi(delta);
    }

    private void setSwitchRowsClickable(boolean clickable) {
        if (noThinkRow != null) noThinkRow.row.setClickable(clickable);
        if (privacyRow != null) privacyRow.row.setClickable(clickable);
    }

    // ---- IPC -----------------------------------------------------------------

    private void load() {
        busy = true;
        setSwitchRowsClickable(false);
        new Thread(() -> {
            Bundle cfg = null;
            try {
                cfg = getContentResolver().call(
                        HyperSettingsUi.PROVIDER, Config.METHOD_GET_API_CONFIG, null, null);
            } catch (RuntimeException ignored) {
            }
            final Bundle result = cfg;
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()) return;
                busy = false;
                setSwitchRowsClickable(true);
                if (result != null && "0".equals(result.getString("status"))) apply(result);
            });
        }, "LocalAiNotif-api-load").start();
    }

    private void saveApi(Bundle delta) {
        busy = true;
        setSwitchRowsClickable(false);
        new Thread(() -> {
            Bundle reply = null;
            try {
                reply = getContentResolver().call(
                        HyperSettingsUi.PROVIDER, Config.METHOD_SET_API_CONFIG, null, delta);
            } catch (RuntimeException ignored) {
            }
            final Bundle result = reply;
            runOnUiThread(() -> {
                busy = false;
                if (isFinishing() || isDestroyed()) return;
                setSwitchRowsClickable(true);
                if (result != null && "0".equals(result.getString("status"))) {
                    apply(result);
                } else {
                    noThinkRow.toggle.setChecked(
                            config.getBoolean(K_NO_THINK, Config.DEFAULT_API_NO_THINK), true);
                    privacyRow.toggle.setChecked(
                            config.getBoolean(K_PRIVACY_MASK, Config.DEFAULT_API_PRIVACY_MASK), true);
                    String reason = result == null ? null : result.getString("reason");
                    toast(reason == null ? Messages.API_SAVE_FAILED.get()
                            : Messages.API_SAVE_FAILED_DETAIL.format(reason));
                }
            });
        }, "LocalAiNotif-api-save").start();
    }

    private void apply(Bundle b) {
        config = b;
        render();
    }

    private void render() {
        String engine = config.getString(K_ENGINE, Config.DEFAULT_INFERENCE_ENGINE);
        // This page only configures the third-party endpoint. Local modes keep their own settings,
        // so a page reached with a stale entry, or after switching back to a local engine, closes.
        if (!Config.isRemoteBackend(engine)) {
            finish();
            return;
        }

        if (urlRow != null) {
            String url = config.getString(K_URL, "");
            urlRow.value.setText(url.isEmpty()
                    ? Messages.API_VALUE_NOT_SET.get() : Messages.API_VALUE_SET.get());
        }
        if (modelRow != null) {
            String model = config.getString(K_MODEL, "");
            modelRow.value.setText(model.isEmpty() ? Messages.API_VALUE_NOT_SET.get() : model);
        }
        if (promptRow != null) {
            String prompt = config.getString(K_PROMPT, "");
            promptRow.value.setText(prompt.trim().isEmpty()
                    ? Messages.PROMPT_BUILTIN.get() : Messages.PROMPT_CUSTOM.get());
        }
        if (maxRow != null) {
            maxRow.value.setText(String.valueOf(config.getInt(K_MAX, Config.DEFAULT_API_MAX_TOKENS)));
        }
        if (tempRow != null) {
            tempRow.value.setText(String.format(Locale.ROOT, "%.1f",
                    config.getFloat(K_TEMP, Config.DEFAULT_API_TEMPERATURE)));
        }
        if (keyRow != null) {
            keyRow.value.setText(config.getBoolean(K_KEY_SET, false)
                    ? Messages.API_KEY_VALUE_SET.get() : Messages.API_KEY_VALUE_NOT_SET.get());
        }
        if (noThinkRow != null && !busy) {
            noThinkRow.toggle.setChecked(
                    config.getBoolean(K_NO_THINK, Config.DEFAULT_API_NO_THINK), false);
        }
        if (privacyRow != null && !busy) {
            privacyRow.toggle.setChecked(
                    config.getBoolean(K_PRIVACY_MASK, Config.DEFAULT_API_PRIVACY_MASK), false);
        }
    }

    private int dp(int value) {
        return HyperSettingsUi.dp(this, value);
    }

    private void toast(String text) {
        Toast.makeText(this, text, Toast.LENGTH_SHORT).show();
    }
}
