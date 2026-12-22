package io.github.an8andex.hyperdigest;

import android.app.Activity;
import android.app.Dialog;
import android.content.Context;
import android.os.Bundle;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Third-party OpenAI-compatible endpoint settings for v2.3.0.
 *
 * <p>Engine choice lives in the shared inference-engine preference (local / system MiMo / API),
 * so switching to the API stops all local inference by definition. Every value is round-tripped
 * through the :inference provider; the API key is write-only and never read back.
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
    private static final String K_KEY_SET = Config.KEY_API_KEY_SET;

    private HyperSettingsUi.Palette palette;
    private HyperSettingsUi.SwitchRowParts noThinkRow;
    private HyperSettingsUi.NavRowParts engineRow, urlRow, modelRow, promptRow, maxRow, tempRow, keyRow, testRow;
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
        testRow.value.setText(running ? "进行中" : "开始");
    }

    private View buildView() {
        HyperSettingsUi.PageShell shell = HyperSettingsUi.buildPageShell(this, palette, "第三方 API", true);
        LinearLayout content = shell.content;

        content.addView(HyperSettingsUi.createSmallTitle(this, palette, "推理引擎", 4));
        LinearLayout engineCard = HyperSettingsUi.createGroupCard(this, palette, 0);
        engineRow = HyperSettingsUi.createNavRow(this, palette, "摘要引擎",
                "第三方 API 同时承担摘要、概括与重要通知分类。通知内容会发送给所配置的服务商。",
                "本地模型", false, true, true);
        engineRow.row.setOnClickListener(v -> showEngineDialog());
        engineCard.addView(engineRow.row);
        content.addView(engineCard);

        content.addView(HyperSettingsUi.createSmallTitle(this, palette, "服务参数", 18));
        LinearLayout api = HyperSettingsUi.createGroupCard(this, palette, 0);
        urlRow = nav(api, "HTTPS 地址", "仅接受 HTTPS；填写服务根地址或完整的 /v1/chat/completions。", "输入");
        modelRow = nav(api, "模型名称", "必填，例如 deepseek-chat，由所选服务商决定。", "未填写");
        promptRow = nav(api, "模型提示词", "留空使用内置提示词；作用于摘要、概括与重要通知分类。", "内置");
        maxRow = nav(api, "最大输出 tokens", "64–2048，默认 256。", "256");
        tempRow = nav(api, "温度", "0–2，默认 0.3；越低越稳定。", "0.3");
        keyRow = nav(api, "API 密钥", "密钥加密保存，输入 clear 可清除。更换服务主机或端口后需重新填写。", "未设置");
        content.addView(api);

        content.addView(HyperSettingsUi.createSmallTitle(this, palette, "输出行为", 18));
        LinearLayout behavior = HyperSettingsUi.createGroupCard(this, palette, 0);
        noThinkRow = HyperSettingsUi.createSwitchRow(this, palette, "关闭思考",
                "向支持的服务发送非思考参数，摘要更快、更省 Token。", true, true, true);
        noThinkRow.row.setOnClickListener(v -> toggleNoThink());
        behavior.addView(noThinkRow.row);
        content.addView(behavior);

        content.addView(HyperSettingsUi.createSmallTitle(this, palette, "自检", 18));
        LinearLayout test = HyperSettingsUi.createGroupCard(this, palette, 0);
        testRow = HyperSettingsUi.createNavRow(this, palette, "发送测试通知",
                "发一条真实通知并验证摘要链路，区分成功、失败与超时未生效。", "开始", false, true, true);
        testRow.row.setOnClickListener(v -> SummaryProbeUi.run(this));
        test.addView(testRow.row);
        content.addView(test);

        content.addView(HyperSettingsUi.createFooter(this, palette,
                "开启第三方 API 后，通知正文会发送给你配置的服务商，可能产生费用；密钥仅保存在本机。"));
        return shell.root;
    }

    private HyperSettingsUi.NavRowParts nav(LinearLayout card, String title, String summary, String value) {
        boolean first = card.getChildCount() == 0;
        if (!first) card.addView(HyperSettingsUi.createInsetDivider(this, palette));
        HyperSettingsUi.NavRowParts row = HyperSettingsUi.createNavRow(
                this, palette, title, summary, value, false, first, false);
        row.row.setOnClickListener(v -> edit(title));
        card.addView(row.row);
        return row;
    }

    // ---- engine -------------------------------------------------------------

    private void showEngineDialog() {
        if (busy) return;
        List<HyperSettingsUi.ChoiceItem> items = new ArrayList<>();
        items.add(new HyperSettingsUi.ChoiceItem("本地模型", "端侧 MNN 离线推理，不联网"));
        if (Config.supportsMimoBackend()) {
            items.add(new HyperSettingsUi.ChoiceItem("系统 MiMo", "调用小爱 AI 服务，不占用本机内存"));
        }
        items.add(new HyperSettingsUi.ChoiceItem("第三方 API", "OpenAI 兼容接口，本地模型停止运行"));

        String current = config.getString(K_ENGINE, Config.DEFAULT_INFERENCE_ENGINE);
        int selected = 0;
        int index = 0;
        for (int i = 0; i < items.size(); i++) {
            String value = engineValueAt(i);
            if (value.equals(current)) selected = i;
        }
        HyperSettingsUi.showChoiceMenu(this, palette, engineRow.row, items, selected, picked -> {
            String engine = engineValueAt(picked);
            if (engine.equals(current)) return;
            if (Config.isRemoteBackend(engine) && !isApiConfigured()) {
                toast("请先填写 HTTPS 地址、模型名称与 API 密钥");
                return;
            }
            busy = true;
            Bundle delta = new Bundle();
            delta.putString(K_ENGINE, engine);
            saveEngine(delta);
        });
    }

    private String engineValueAt(int index) {
        if (index == 0) return Config.INFERENCE_BACKEND_MNN;
        if (Config.supportsMimoBackend()) {
            return index == 1 ? Config.INFERENCE_BACKEND_MIMO : Config.INFERENCE_BACKEND_REMOTE;
        }
        return Config.INFERENCE_BACKEND_REMOTE;
    }

    // ---- fields --------------------------------------------------------------

    private void edit(String title) {
        if (busy) return;
        String key = title.equals("HTTPS 地址") ? K_URL
                : title.equals("模型名称") ? K_MODEL
                : title.equals("模型提示词") ? K_PROMPT
                : title.equals("最大输出 tokens") ? K_MAX
                : title.equals("温度") ? K_TEMP : K_KEY;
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
            input.setHint(config.getBoolean(K_KEY_SET, false) ? "已设置，输入以替换；clear 清除" : "粘贴 API 密钥");
        } else if (key.equals(K_MAX)) {
            input.setInputType(InputType.TYPE_CLASS_NUMBER);
        } else if (key.equals(K_TEMP)) {
            input.setInputType(InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL);
        } else if (key.equals(K_PROMPT)) {
            input.setHint("留空使用内置提示词");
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
        TextView cancel = HyperSettingsUi.createSheetButton(this, palette, "取消",
                HyperSettingsUi.CapsuleStyle.SECONDARY_GRAY);
        TextView save = HyperSettingsUi.createSheetButton(this, palette, "保存",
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
                toast("请输入 64–2048 之间的数值");
                return;
            }
            if (parsed < 64 || parsed > Config.API_MAX_TOKENS_LIMIT) {
                toast("请输入 64–2048 之间的数值");
                return;
            }
            delta.putInt(key, parsed);
        } else if (key.equals(K_TEMP)) {
            float parsed;
            try {
                parsed = Float.parseFloat(value);
            } catch (RuntimeException bad) {
                toast("请输入 0–2 之间的温度");
                return;
            }
            if (!(parsed >= 0f && parsed <= 2f)) {
                toast("请输入 0–2 之间的温度");
                return;
            }
            delta.putFloat(key, parsed);
        } else if (key.equals(K_KEY)) {
            if ("clear".equalsIgnoreCase(value)) delta.putString(key, "");
            else if (value.isEmpty()) return;
            else delta.putString(key, value);
        } else if (key.equals(K_MODEL) && value.isEmpty()) {
            toast("请填写模型名称");
            return;
        } else if (key.equals(K_URL) && !value.isEmpty() && !value.startsWith("https://")) {
            toast("地址必须使用 HTTPS");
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

    // ---- IPC -----------------------------------------------------------------

    private void load() {
        busy = true;
        noThinkRow.row.setClickable(false);
        new Thread(() -> {
            Bundle cfg = null;
            try {
                cfg = getContentResolver().call(HyperSettingsUi.PROVIDER, Config.METHOD_GET_API_CONFIG, null, null);
            } catch (RuntimeException ignored) {
            }
            final Bundle result = cfg;
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()) return;
                busy = false;
                noThinkRow.row.setClickable(true);
                if (result != null && "0".equals(result.getString("status"))) apply(result);
            });
        }, "LocalAiNotif-api-load").start();
    }

    private void saveApi(Bundle delta) {
        busy = true;
        noThinkRow.row.setClickable(false);
        new Thread(() -> {
            Bundle reply = null;
            try {
                reply = getContentResolver().call(HyperSettingsUi.PROVIDER, Config.METHOD_SET_API_CONFIG, null, delta);
            } catch (RuntimeException ignored) {
            }
            final Bundle result = reply;
            runOnUiThread(() -> {
                busy = false;
                if (isFinishing() || isDestroyed()) return;
                noThinkRow.row.setClickable(true);
                if (result != null && "0".equals(result.getString("status"))) {
                    apply(result);
                } else {
                    noThinkRow.toggle.setChecked(config.getBoolean(K_NO_THINK, Config.DEFAULT_API_NO_THINK), true);
                    String reason = result == null ? null : result.getString("reason");
                    toast(reason == null ? "保存失败，请检查输入" : "保存失败：" + reason);
                }
            });
        }, "LocalAiNotif-api-save").start();
    }

    private void saveEngine(Bundle delta) {
        new Thread(() -> {
            Bundle reply = null;
            try {
                reply = getContentResolver().call(HyperSettingsUi.PROVIDER, "set_config", null, delta);
            } catch (RuntimeException ignored) {
            }
            final Bundle result = reply;
            runOnUiThread(() -> {
                busy = false;
                if (isFinishing() || isDestroyed()) return;
                if (result != null && "0".equals(result.getString("status"))) {
                    config.putString(K_ENGINE, delta.getString(K_ENGINE));
                    render();
                } else {
                    toast("切换引擎失败");
                }
            });
        }, "LocalAiNotif-engine-save").start();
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
        if (engineRow != null) engineRow.value.setText(Config.inferenceEngineLabel(engine));

        if (urlRow != null) {
            String url = config.getString(K_URL, "");
            urlRow.value.setText(url.isEmpty() ? "未填写" : "已填写");
        }
        if (modelRow != null) {
            String model = config.getString(K_MODEL, "");
            modelRow.value.setText(model.isEmpty() ? "未填写" : model);
        }
        if (promptRow != null) {
            String prompt = config.getString(K_PROMPT, "");
            promptRow.value.setText(prompt.trim().isEmpty() ? "内置" : "已自定义");
        }
        if (maxRow != null) {
            maxRow.value.setText(String.valueOf(config.getInt(K_MAX, Config.DEFAULT_API_MAX_TOKENS)));
        }
        if (tempRow != null) {
            tempRow.value.setText(String.format(Locale.ROOT, "%.1f",
                    config.getFloat(K_TEMP, Config.DEFAULT_API_TEMPERATURE)));
        }
        if (keyRow != null) {
            keyRow.value.setText(config.getBoolean(K_KEY_SET, false) ? "已设置" : "未设置");
        }
        if (noThinkRow != null && !busy) {
            noThinkRow.toggle.setChecked(config.getBoolean(K_NO_THINK, Config.DEFAULT_API_NO_THINK), false);
        }
    }

    private boolean isApiConfigured() {
        return !config.getString(K_URL, "").isEmpty()
                && !config.getString(K_MODEL, "").isEmpty()
                && config.getBoolean(K_KEY_SET, false);
    }

    private int dp(int value) {
        return HyperSettingsUi.dp(this, value);
    }

    private void toast(String text) {
        Toast.makeText(this, text, Toast.LENGTH_SHORT).show();
    }
}