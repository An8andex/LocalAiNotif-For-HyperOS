package io.github.an8andex.hyperdigest;

import android.app.Activity;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.os.Bundle;
import android.view.HapticFeedbackConstants;
import android.view.View;
import android.widget.LinearLayout;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.Executor;
import java.util.concurrent.Executors;

/** HyperOS settings page for inference engine, MNN hardware, and model loading. */
public final class InferenceSettingsActivity extends Activity {
    private static final UiText AUTO_HARDWARE_SUMMARY = Messages.BACKEND_AUTO_HINT;
    private static final UiText KEEP_LOADED_SUMMARY = Messages.KEEP_LOADED_HINT;
    private static final UiText LOAD_ON_DEMAND_SUMMARY = Messages.ON_DEMAND_HINT;
    private static final UiText SAVE_BACKEND_ERROR = Messages.SAVE_BACKEND_FAILED;

    private static final Executor OPTION_IO = Executors.newSingleThreadExecutor();
    private static final String STATE_ALWAYS_LOAD_MODEL = "state_always_load_model";

    private HyperSettingsUi.Palette mPalette;
    private HyperSettingsUi.NavRowParts mMnnBackendRow;
    private View mMnnBackendDivider;
    private HyperSettingsUi.NavRowParts mBackendRow;
    private HyperSettingsUi.SwitchRowParts mAlwaysLoadRow;

    private boolean mMnnBackendBusy;
    private String mMnnBackend = Config.DEFAULT_INFERENCE_BACKEND;
    private boolean mBackendBusy;
    private String mInferenceEngine = Config.DEFAULT_INFERENCE_ENGINE;
    private boolean mEngineReceiverRegistered;
    private Bundle mLastConfig;

    private final BroadcastReceiver mEngineStateReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            if (!isFinishing() && !isDestroyed()) {
                refreshConfigFromProvider();
            }
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        boolean isDark = HyperSettingsUi.applyTheme(this);
        super.onCreate(savedInstanceState);

        mPalette = HyperSettingsUi.Palette.of(isDark);
        HyperSettingsUi.configureEdgeToEdge(this, mPalette);

        Bundle state = savedInstanceState != null ? savedInstanceState : Bundle.EMPTY;
        mInferenceEngine = Config.sanitizeInferenceEngine(
                state.getString(Config.KEY_INFERENCE_ENGINE, Config.DEFAULT_INFERENCE_ENGINE));
        mMnnBackend = Config.sanitizeInferenceBackend(
                state.getString(Config.KEY_INFERENCE_BACKEND, Config.DEFAULT_INFERENCE_BACKEND));

        setContentView(buildContentView(state));
    }

    @Override
    protected void onStart() {
        super.onStart();
        if (!mEngineReceiverRegistered) {
            registerReceiver(
                    mEngineStateReceiver,
                    new IntentFilter(Config.ACTION_ENGINE_STATE_CHANGED),
                    Context.RECEIVER_NOT_EXPORTED);
            mEngineReceiverRegistered = true;
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        refreshConfigFromProvider();
    }

    @Override
    protected void onStop() {
        if (mEngineReceiverRegistered) {
            unregisterReceiver(mEngineStateReceiver);
            mEngineReceiverRegistered = false;
        }
        super.onStop();
    }

    @Override
    protected void onSaveInstanceState(Bundle outState) {
        super.onSaveInstanceState(outState);
        if (mAlwaysLoadRow != null) {
            outState.putBoolean(STATE_ALWAYS_LOAD_MODEL, mAlwaysLoadRow.toggle.isChecked());
        }
        outState.putString(Config.KEY_INFERENCE_ENGINE, mInferenceEngine);
        outState.putString(Config.KEY_INFERENCE_BACKEND, mMnnBackend);
    }

    private View buildContentView(Bundle state) {
        String pageTitle = Messages.INFERENCE_SETTINGS.get();
        setTitle(pageTitle);
        HyperSettingsUi.PageShell shell = HyperSettingsUi.buildPageShell(
                this, mPalette, pageTitle, true);
        LinearLayout content = shell.content;
        LinearLayout card = HyperSettingsUi.createGroupCard(this, mPalette, 28);

        boolean mimoSupported = Config.supportsMimoBackend();
        mBackendRow = HyperSettingsUi.createNavRow(
                this,
                mPalette,
                Messages.INFERENCE_ENGINE.get(),
                mimoSupported
                        ? Messages.ENGINE_CHOICE_HINT.get()
                        : Messages.XIAOMI_REQUIRED.get(),
                inferenceEngineLabel(mInferenceEngine),
                false,
                true,
                false);
        mBackendRow.row.setOnClickListener(v -> showInferenceEngineDialog());
        card.addView(mBackendRow.row);
        card.addView(HyperSettingsUi.createInsetDivider(this, mPalette));

        mMnnBackendRow = HyperSettingsUi.createDropdownRow(
                this,
                mPalette,
                Messages.MNN_HARDWARE.get(),
                AUTO_HARDWARE_SUMMARY.get(),
                Config.backendShortLabel(mMnnBackend),
                false,
                false);
        mMnnBackendRow.row.setOnClickListener(v -> showMnnBackendMenu());
        card.addView(mMnnBackendRow.row);

        mMnnBackendDivider = HyperSettingsUi.createInsetDivider(this, mPalette);
        card.addView(mMnnBackendDivider);

        boolean initialAlwaysLoad = state.getBoolean(
                STATE_ALWAYS_LOAD_MODEL, Config.DEFAULT_ALWAYS_LOAD_MODEL);
        mAlwaysLoadRow = HyperSettingsUi.createSwitchRow(
                this,
                mPalette,
                Messages.KEEP_LOADED.get(),
                initialAlwaysLoad ? KEEP_LOADED_SUMMARY.get() : LOAD_ON_DEMAND_SUMMARY.get(),
                initialAlwaysLoad,
                false,
                true);
        bindAlwaysLoadRow();
        card.addView(mAlwaysLoadRow.row);
        content.addView(card);

        setMnnBackendVisual(mMnnBackend);
        setInferenceEngineVisual(mInferenceEngine);
        setAlwaysLoadVisual(initialAlwaysLoad, false);
        return shell.root;
    }

    private void bindAlwaysLoadRow() {
        HyperSettingsUi.SwitchRowParts row = mAlwaysLoadRow;
        row.row.setOnClickListener(view -> {
            if (row.isBusy() || !view.isClickable()) return;
            if (mBackendBusy || !Config.runsLocalModel(mInferenceEngine)) return;
            boolean target = !row.toggle.isChecked();
            view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
            setAlwaysLoadVisual(target, true);
            row.setBusy(true);
            Bundle input = new Bundle();
            input.putBoolean(Config.KEY_ALWAYS_LOAD_MODEL, target);
            HyperSettingsUi.saveConfigAsync(this, OPTION_IO, null, input,
                    result -> {
                        row.setBusy(false);
                        applyConfigBundle(result, true);
                    },
                    () -> {
                        row.setBusy(false);
                        setAlwaysLoadVisual(!target, true);
                    },
                    Messages.SAVE_LOADING_FAILED.get());
        });
    }

    private void setAlwaysLoadVisual(boolean enabled, boolean animate) {
        if (mAlwaysLoadRow != null) {
            mAlwaysLoadRow.toggle.setChecked(enabled, animate);
        }
        renderAlwaysLoadSubtitle(enabled);
    }

    private void showInferenceEngineDialog() {
        if (mBackendBusy) return;
        List<HyperSettingsUi.ChoiceItem> items = new ArrayList<>();
        items.add(new HyperSettingsUi.ChoiceItem(
                inferenceEngineLabel(Config.INFERENCE_BACKEND_MNN),
                Messages.LOCAL_OPTION_HINT.get()));
        if (Config.supportsMimoBackend()) {
            items.add(new HyperSettingsUi.ChoiceItem(
                    inferenceEngineLabel(Config.INFERENCE_BACKEND_MIMO),
                    Messages.XIAOMI_OPTION_HINT.get()));
        }
        items.add(new HyperSettingsUi.ChoiceItem(
                inferenceEngineLabel(Config.INFERENCE_BACKEND_REMOTE),
                Messages.ENGINE_REMOTE_HINT.get()));
        int selected = 0;
        for (int i = 0; i < items.size(); i++) {
            if (engineValueAt(i).equals(mInferenceEngine)) selected = i;
        }
        HyperSettingsUi.showChoiceMenu(this, mPalette, mBackendRow.row, items, selected, index -> {
            String target = engineValueAt(index);
            if (target.equals(mInferenceEngine)) return;
            String previous = mInferenceEngine;
            setInferenceEngineVisual(target);
            saveInferenceEngine(target, previous);
        });
    }

    private String engineValueAt(int index) {
        if (index == 0) return Config.INFERENCE_BACKEND_MNN;
        if (Config.supportsMimoBackend()) {
            return index == 1 ? Config.INFERENCE_BACKEND_MIMO : Config.INFERENCE_BACKEND_REMOTE;
        }
        return Config.INFERENCE_BACKEND_REMOTE;
    }

    private void setInferenceEngineVisual(String backend) {
        mInferenceEngine = Config.sanitizeInferenceEngine(backend);
        if (mMnnBackendRow != null) {
            int visibility = Config.runsLocalModel(mInferenceEngine) ? View.VISIBLE : View.GONE;
            mMnnBackendRow.row.setVisibility(visibility);
            mMnnBackendDivider.setVisibility(visibility);
        }
        if (mBackendRow != null) {
            mBackendRow.value.setText(inferenceEngineLabel(mInferenceEngine));
            mBackendRow.value.setVisibility(View.VISIBLE);
        }
        renderAlwaysLoadSubtitle(mAlwaysLoadRow != null && mAlwaysLoadRow.toggle.isChecked());
    }

    private static String inferenceEngineLabel(String backend) {
        if (Config.isRemoteBackend(backend)) return Messages.ENGINE_REMOTE.get();
        return Config.isMimoBackend(backend)
                ? Messages.XIAOMI_MODEL.get() : Messages.LOCAL_MNN.get();
    }

    private void saveInferenceEngine(String target, String previous) {
        mBackendBusy = true;
        if (mBackendRow != null) mBackendRow.row.setClickable(false);
        renderAlwaysLoadSubtitle(mAlwaysLoadRow != null && mAlwaysLoadRow.toggle.isChecked());
        Bundle input = new Bundle();
        input.putString(Config.KEY_INFERENCE_ENGINE, target);
        HyperSettingsUi.saveConfigAsync(this, OPTION_IO, null, input,
                result -> {
                    mBackendBusy = false;
                    if (mBackendRow != null) mBackendRow.row.setClickable(true);
                    applyConfigBundle(result, true);
                },
                () -> {
                    mBackendBusy = false;
                    if (mBackendRow != null) mBackendRow.row.setClickable(true);
                    setInferenceEngineVisual(previous);
                },
                SAVE_BACKEND_ERROR.get());
    }

    private void showMnnBackendMenu() {
        if (mMnnBackendBusy || mMnnBackendRow == null) return;
        int selected = 0;
        for (int i = 0; i < Config.INFERENCE_BACKEND_OPTIONS.length; i++) {
            if (Config.INFERENCE_BACKEND_OPTIONS[i].equals(mMnnBackend)) {
                selected = i;
                break;
            }
        }
        int hexArch = mLastConfig != null ? mLastConfig.getInt(Config.KEY_HEXAGON_ARCH, 0) : 0;
        boolean hexSupported = mLastConfig != null
                && mLastConfig.getBoolean(Config.KEY_HEXAGON_SUPPORTED, false);
        boolean hexExperimental = hexSupported && hexArch > 0
                && !Config.isHexagonAutoVerified(hexArch);
        String autoDesc = hexExperimental
                ? String.format(java.util.Locale.ROOT,
                        Messages.SKIP_HEXAGON_HINT.get(), hexArch)
                : Messages.VERIFIED_NPU_HINT.get();
        String hexTitle = hexSupported && hexArch > 0
                ? String.format(java.util.Locale.ROOT, "Hexagon NPU (v%02x)", hexArch)
                : "Hexagon NPU";
        String hexDesc;
        if (hexExperimental) {
            hexDesc = Messages.EXPERIMENTAL_NPU_HINT.get();
        } else if (hexSupported) {
            hexDesc = Messages.QUALCOMM_NPU_HINT.get();
        } else {
            hexDesc = Messages.NPU_UNSUPPORTED.get();
        }
        List<HyperSettingsUi.ChoiceItem> items = Arrays.asList(
                new HyperSettingsUi.ChoiceItem(Messages.AUTO_RECOMMENDED.get(), autoDesc),
                new HyperSettingsUi.ChoiceItem(hexTitle, hexDesc),
                new HyperSettingsUi.ChoiceItem(
                        "Vulkan GPU",
                        Messages.GPU_HINT.get()),
                new HyperSettingsUi.ChoiceItem(
                        "CPU",
                        Messages.CPU_ONLY_HINT.get())
        );
        HyperSettingsUi.showChoiceMenu(this, mPalette, mMnnBackendRow.row, items, selected, idx -> {
            if (idx < 0 || idx >= Config.INFERENCE_BACKEND_OPTIONS.length) return;
            String target = Config.INFERENCE_BACKEND_OPTIONS[idx];
            String fallback = mLastConfig != null
                    ? mLastConfig.getString(Config.KEY_BACKEND_FALLBACK_REASON, "")
                    : "";
            if (target.equals(mMnnBackend) && fallback.isEmpty()) return;
            String previous = mMnnBackend;
            setMnnBackendVisual(target);
            saveMnnBackend(target, previous);
        });
    }

    private void setMnnBackendVisual(String backend) {
        mMnnBackend = Config.sanitizeInferenceBackend(backend);
        if (mMnnBackendRow != null) {
            mMnnBackendRow.value.setText(Config.backendShortLabel(mMnnBackend));
            mMnnBackendRow.value.setVisibility(View.VISIBLE);
        }
        renderMnnBackendSubtitle();
    }

    private void saveMnnBackend(String target, String previous) {
        mMnnBackendBusy = true;
        if (mMnnBackendRow != null) mMnnBackendRow.row.setClickable(false);
        Bundle input = new Bundle();
        input.putString(Config.KEY_INFERENCE_BACKEND, target);
        HyperSettingsUi.saveConfigAsync(this, OPTION_IO, null, input,
                finalResult -> {
                    mMnnBackendBusy = false;
                    if (mMnnBackendRow != null) mMnnBackendRow.row.setClickable(true);
                    applyConfigBundle(finalResult, true);
                },
                () -> {
                    mMnnBackendBusy = false;
                    if (mMnnBackendRow != null) mMnnBackendRow.row.setClickable(true);
                    setMnnBackendVisual(previous);
                },
                SAVE_BACKEND_ERROR.get());
    }

    private void renderMnnBackendSubtitle() {
        if (mMnnBackendRow == null) return;
        boolean engineLoaded = mLastConfig != null && mLastConfig.getBoolean(Config.KEY_ENGINE_LOADED, false);
        boolean engineLoading = mLastConfig != null && mLastConfig.getBoolean(Config.KEY_ENGINE_LOADING, false);
        String active = mLastConfig != null ? mLastConfig.getString(Config.KEY_ACTIVE_BACKEND, "") : "";
        int hexArch = mLastConfig != null ? mLastConfig.getInt(Config.KEY_HEXAGON_ARCH, 0) : 0;
        String fallback = mLastConfig != null
                ? mLastConfig.getString(Config.KEY_BACKEND_FALLBACK_REASON, "")
                : "";

        String subtitle;
        if (engineLoading) {
            subtitle = Messages.ENGINE_STARTING.get();
        } else if (engineLoaded && !active.isEmpty()) {
            String activeLabel = Config.formatActiveBackendLabel(active, hexArch);
            subtitle = Messages.USING_BACKEND.get() + activeLabel
                    + (fallback.isEmpty() ? "" : UiText.inParentheses(fallback));
        } else if (!fallback.isEmpty()) {
            subtitle = fallback + Messages.FALLBACK_NEXT.get();
        } else {
            subtitle = switch (mMnnBackend) {
                case Config.BACKEND_HEXAGON -> (mLastConfig != null
                        && mLastConfig.getBoolean(Config.KEY_HEXAGON_SUPPORTED, false)
                        && hexArch > 0)
                        ? String.format(java.util.Locale.ROOT,
                                Messages.HEXAGON_SELECTED.get(), hexArch)
                        : Messages.HEXAGON_HINT.get();
                case Config.BACKEND_VULKAN -> Messages.VULKAN_HINT.get();
                case Config.BACKEND_CPU -> Messages.CPU_HINT.get();
                default -> AUTO_HARDWARE_SUMMARY.get();
            };
        }
        mMnnBackendRow.summary.setText(subtitle);
        mMnnBackendRow.summary.setVisibility(View.VISIBLE);
    }

    private void refreshConfigFromProvider() {
        refreshConfigFromProvider(false);
    }

    private void refreshConfigFromProvider(boolean animate) {
        OPTION_IO.execute(() -> {
            Bundle result = HyperSettingsUi.callGetConfig(this);
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed() || result == null) return;
                applyConfigBundle(result, animate);
            });
        });
    }

    private void applyConfigBundle(Bundle config, boolean animate) {
        mLastConfig = config;
        if (!mBackendBusy) {
            setInferenceEngineVisual(config.getString(
                    Config.KEY_INFERENCE_ENGINE, mInferenceEngine));
        }
        boolean alwaysLoad = config.getBoolean(
                Config.KEY_ALWAYS_LOAD_MODEL, Config.DEFAULT_ALWAYS_LOAD_MODEL);
        if (!mAlwaysLoadRow.isBusy()) {
            setAlwaysLoadVisual(alwaysLoad, animate);
        }
        if (!mMnnBackendBusy) {
            setMnnBackendVisual(config.getString(
                    Config.KEY_INFERENCE_BACKEND, Config.DEFAULT_INFERENCE_BACKEND));
        } else {
            renderMnnBackendSubtitle();
        }
    }

    private void renderAlwaysLoadSubtitle(boolean alwaysLoad) {
        if (mAlwaysLoadRow == null) return;
        boolean local = Config.runsLocalModel(mInferenceEngine);
        mAlwaysLoadRow.row.setClickable(local && !mAlwaysLoadRow.isBusy() && !mBackendBusy);
        mAlwaysLoadRow.row.setAlpha(local ? 1.0f : 0.62f);
        if (Config.isRemoteBackend(mInferenceEngine)) {
            mAlwaysLoadRow.summary.setText(Messages.REMOTE_NO_LOCAL_MODEL.get());
            return;
        }
        if (!local) {
            mAlwaysLoadRow.summary.setText(Messages.SYSTEM_MODEL_MANAGED.get());
            return;
        }
        boolean modelReady = mLastConfig != null && mLastConfig.getBoolean(Config.KEY_MODEL_READY);
        boolean engineLoaded = mLastConfig != null
                && mLastConfig.getBoolean(Config.KEY_ENGINE_LOADED, false);
        boolean engineLoading = mLastConfig != null
                && mLastConfig.getBoolean(Config.KEY_ENGINE_LOADING, false);

        String subtitle;
        if (alwaysLoad) {
            if (!modelReady) {
                subtitle = Messages.PRELOAD_AFTER_INSTALL.get();
            } else if (engineLoading) {
                subtitle = Messages.LOADING_MODEL.get();
            } else if (engineLoaded) {
                subtitle = Messages.MODEL_RESIDENT.get();
            } else {
                subtitle = KEEP_LOADED_SUMMARY.get();
            }
        } else {
            if (engineLoading) {
                subtitle = Messages.IDLE_ON_DEMAND.get();
            } else if (engineLoaded) {
                subtitle = Messages.LOADED_ON_DEMAND.get();
            } else {
                subtitle = LOAD_ON_DEMAND_SUMMARY.get();
            }
        }
        mAlwaysLoadRow.summary.setText(subtitle);
    }
}
