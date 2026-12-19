package io.github.internetbugs.localainotif;

import android.app.Activity;
import android.app.BroadcastOptions;
import android.app.StatusBarManager;
import android.content.BroadcastReceiver;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.HapticFeedbackConstants;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

/** HyperOS secondary settings page for Reduce Interruptions. */
public final class ReduceSettingsActivity extends Activity {
    private static final UiText REDUCE_SUMMARY = Messages.REDUCE_HINT;
    private static final UiText ADD_TILE_MANUALLY = Messages.ADD_TILE_MANUALLY;

    private static final String STATE_REDUCE_ENABLED = "state_reduce_enabled";
    private static final String STATE_REDUCE_LOCK_ONLY = "state_reduce_lock_only";
    private static final String STATE_GLOW_STYLE = "state_glow_style";

    private final Handler mMainHandler = new Handler(Looper.getMainLooper());

    private HyperSettingsUi.Palette mPalette;
    private HyperSettingsUi.ReducePreviewView mReducePreview;
    private TextView mPreviewCaption;
    private HyperSettingsUi.SwitchRowParts mReduceRow;
    private HyperSettingsUi.SwitchRowParts mReduceLockOnlyRow;
    private HyperSettingsUi.SwitchRowParts mReduceIconsRow;
    private HyperSettingsUi.SwitchRowParts mReduceSoundsRow;
    private HyperSettingsUi.SwitchRowParts mReduceVolumeRow;
    private HyperSettingsUi.NavRowParts mReduceTileRow;
    private HyperSettingsUi.SwitchRowParts mDisableReduceLockscreenRow;

    private Bundle mLastConfig;
    private String mInferenceEngine = Config.DEFAULT_INFERENCE_ENGINE;
    private String mGlowStyle = Config.DEFAULT_GLOW_STYLE;
    private boolean mEngineReceiverRegistered;
    private boolean mReduceReceiverRegistered;
    private boolean mReduceVolumeBusy;
    private int mVolumeRequestSequence;
    private Runnable mVolumeRequestTimeout;

    private final BroadcastReceiver mEngineStateReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            if (!isFinishing() && !isDestroyed()) {
                refreshConfigFromProvider();
            }
        }
    };

    private final BroadcastReceiver mReduceStateReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            if (isFinishing() || isDestroyed()) return;
            boolean active = intent.getBooleanExtra(ReduceInterruptions.EXTRA_ACTIVE, false);
            boolean lockOnly = intent.getBooleanExtra(
                    ReduceInterruptions.EXTRA_LOCK_SCREEN_ONLY,
                    Config.DEFAULT_REDUCE_LOCK_SCREEN_ONLY);
            if (mReduceRow != null && !mReduceRow.isBusy()) {
                setReduceVisual(active, true);
            }
            if (mReduceLockOnlyRow != null && mReduceLockOnlyRow.row.isClickable()) {
                mReduceLockOnlyRow.toggle.setChecked(lockOnly, true);
            }
            if (mReduceVolumeRow != null && !mReduceVolumeBusy
                    && intent.hasExtra(Config.KEY_REDUCE_VOLUME_SHORTCUT)) {
                mReduceVolumeRow.toggle.setChecked(intent.getBooleanExtra(
                        Config.KEY_REDUCE_VOLUME_SHORTCUT,
                        Config.DEFAULT_REDUCE_VOLUME_SHORTCUT), true);
            }
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        boolean isDark = HyperSettingsUi.applyTheme(this);
        super.onCreate(savedInstanceState);

        mPalette = HyperSettingsUi.Palette.of(isDark);
        HyperSettingsUi.configureEdgeToEdge(this, mPalette);
        setTitle(Messages.REDUCE_INTERRUPTIONS.get());

        Bundle state = savedInstanceState == null ? Bundle.EMPTY : savedInstanceState;
        mInferenceEngine = Config.sanitizeInferenceEngine(state.getString(
                Config.KEY_INFERENCE_ENGINE, Config.DEFAULT_INFERENCE_ENGINE));
        mGlowStyle = Config.sanitizeGlowStyle(state.getString(
                STATE_GLOW_STYLE, Config.DEFAULT_GLOW_STYLE));
        setContentView(buildContentView(state));
    }

    @Override
    protected void onStart() {
        super.onStart();
        if (!mEngineReceiverRegistered) {
            registerReceiver(mEngineStateReceiver,
                    new IntentFilter(Config.ACTION_ENGINE_STATE_CHANGED),
                    Context.RECEIVER_NOT_EXPORTED);
            mEngineReceiverRegistered = true;
        }
        if (!mReduceReceiverRegistered) {
            registerReceiver(mReduceStateReceiver,
                    new IntentFilter(ReduceInterruptions.ACTION_STATE_CHANGED),
                    ReduceInterruptions.STATE_SENDER_PERMISSION,
                    null,
                    Context.RECEIVER_EXPORTED);
            mReduceReceiverRegistered = true;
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
        if (mReduceReceiverRegistered) {
            unregisterReceiver(mReduceStateReceiver);
            mReduceReceiverRegistered = false;
        }
        super.onStop();
    }

    @Override
    protected void onDestroy() {
        ++mVolumeRequestSequence;
        if (mVolumeRequestTimeout != null) {
            mMainHandler.removeCallbacks(mVolumeRequestTimeout);
            mVolumeRequestTimeout = null;
        }
        mReduceVolumeBusy = false;
        super.onDestroy();
    }

    @Override
    protected void onSaveInstanceState(Bundle outState) {
        super.onSaveInstanceState(outState);
        if (mReduceRow != null) {
            outState.putBoolean(STATE_REDUCE_ENABLED, mReduceRow.toggle.isChecked());
        }
        if (mReduceLockOnlyRow != null) {
            outState.putBoolean(STATE_REDUCE_LOCK_ONLY, mReduceLockOnlyRow.toggle.isChecked());
        }
        if (mReduceIconsRow != null) {
            outState.putBoolean(Config.KEY_REDUCE_FILTER_ICONS, mReduceIconsRow.toggle.isChecked());
        }
        if (mReduceSoundsRow != null) {
            outState.putBoolean(Config.KEY_REDUCE_NORMAL_SOUNDS, mReduceSoundsRow.toggle.isChecked());
        }
        if (mReduceVolumeRow != null) {
            outState.putBoolean(Config.KEY_REDUCE_VOLUME_SHORTCUT, mReduceVolumeRow.toggle.isChecked());
        }
        if (mDisableReduceLockscreenRow != null) {
            outState.putBoolean(Config.KEY_DISABLE_REDUCE_LOCKSCREEN,
                    mDisableReduceLockscreenRow.toggle.isChecked());
        }
        outState.putString(Config.KEY_INFERENCE_ENGINE, mInferenceEngine);
        outState.putString(STATE_GLOW_STYLE, mGlowStyle);
    }

    private View buildContentView(Bundle state) {
        HyperSettingsUi.PageShell shell = HyperSettingsUi.buildPageShell(
                this, mPalette, Messages.REDUCE_INTERRUPTIONS.get(), true);
        LinearLayout content = shell.content;

        boolean reduce = state.getBoolean(STATE_REDUCE_ENABLED, Config.DEFAULT_REDUCE_ENABLED);
        boolean lockOnly = state.getBoolean(
                STATE_REDUCE_LOCK_ONLY, Config.DEFAULT_REDUCE_LOCK_SCREEN_ONLY);
        boolean icons = state.getBoolean(Config.KEY_REDUCE_FILTER_ICONS, Config.DEFAULT_REDUCE_FILTER_ICONS);
        boolean sounds = state.getBoolean(Config.KEY_REDUCE_NORMAL_SOUNDS, false);
        boolean volume = state.getBoolean(
                Config.KEY_REDUCE_VOLUME_SHORTCUT, Config.DEFAULT_REDUCE_VOLUME_SHORTCUT);
        boolean disableLockscreen = state.getBoolean(
                Config.KEY_DISABLE_REDUCE_LOCKSCREEN, Config.DEFAULT_DISABLE_REDUCE_LOCKSCREEN);

        mReducePreview = new HyperSettingsUi.ReducePreviewView(this, mPalette);
        mReducePreview.setGlowStyle(Config.isXiaoAiGlow(mGlowStyle), false);
        mPreviewCaption = HyperSettingsUi.addFeaturePreview(content, mPalette, mReducePreview,
                REDUCE_SUMMARY.get());
        LinearLayout masterCard = HyperSettingsUi.createGroupCard(this, mPalette, 0);
        mReduceRow = HyperSettingsUi.createSwitchRow(
                this,
                mPalette,
                Messages.ENABLE_REDUCE.get(),
                null,
                reduce,
                true,
                true);
        bindSwitch(mReduceRow, Config.KEY_REDUCE_ENABLED, this::setReduceVisual, true,
                Messages.SAVE_REDUCE_FAILED.get());
        masterCard.addView(mReduceRow.row);
        content.addView(masterCard);

        content.addView(HyperSettingsUi.createSmallTitle(
                this, mPalette, Messages.INTERRUPTION_RULES.get(), 16));
        LinearLayout reduceCard = HyperSettingsUi.createGroupCard(this, mPalette, 0);
        mReduceLockOnlyRow = HyperSettingsUi.createSwitchRow(
                this,
                mPalette,
                Messages.REDUCE_LOCK_ONLY.get(),
                Messages.REDUCE_LOCK_ONLY_HINT.get(),
                lockOnly,
                true,
                false);
        bindSwitchOption(mReduceLockOnlyRow, Config.KEY_REDUCE_LOCK_SCREEN_ONLY);
        reduceCard.addView(mReduceLockOnlyRow.row);
        reduceCard.addView(HyperSettingsUi.createInsetDivider(this, mPalette));

        mReduceIconsRow = HyperSettingsUi.createSwitchRow(
                this,
                mPalette,
                Messages.REDUCE_FILTER_ICONS.get(),
                Messages.REDUCE_FILTER_ICONS_HINT.get(),
                icons,
                false,
                false);
        bindSwitchOption(mReduceIconsRow, Config.KEY_REDUCE_FILTER_ICONS);
        reduceCard.addView(mReduceIconsRow.row);
        reduceCard.addView(HyperSettingsUi.createInsetDivider(this, mPalette));

        mReduceSoundsRow = HyperSettingsUi.createSwitchRow(
                this,
                mPalette,
                Messages.REDUCE_SOUNDS.get(),
                Messages.REDUCE_SOUNDS_HINT.get(),
                sounds,
                false,
                false);
        bindSwitchOption(mReduceSoundsRow, Config.KEY_REDUCE_NORMAL_SOUNDS);
        reduceCard.addView(mReduceSoundsRow.row);
        reduceCard.addView(HyperSettingsUi.createInsetDivider(this, mPalette));

        mReduceVolumeRow = HyperSettingsUi.createSwitchRow(
                this,
                mPalette,
                Messages.VOLUME_SHORTCUT.get(),
                Messages.VOLUME_SHORTCUT_HINT.get(),
                volume,
                false,
                false);
        mReduceVolumeRow.row.setOnClickListener(view -> {
            if (mReduceVolumeBusy || !view.isClickable()) return;
            view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
            requestVolumeShortcut(!mReduceVolumeRow.toggle.isChecked(), false);
        });
        reduceCard.addView(mReduceVolumeRow.row);
        reduceCard.addView(HyperSettingsUi.createInsetDivider(this, mPalette));

        mReduceTileRow = HyperSettingsUi.createNavRow(
                this,
                mPalette,
                Messages.ADD_TILE.get(),
                Messages.ADD_TILE_HINT.get(),
                Messages.ADD.get(),
                false,
                false,
                true);
        mReduceTileRow.row.setOnClickListener(view -> requestAddReduceTile());
        reduceCard.addView(mReduceTileRow.row);
        content.addView(reduceCard);

        content.addView(HyperSettingsUi.createSmallTitle(
                this, mPalette, Messages.LOCK_COMPAT.get(), 16));

        LinearLayout lockscreenCard = HyperSettingsUi.createGroupCard(this, mPalette, 0);
        mDisableReduceLockscreenRow = HyperSettingsUi.createSwitchRow(
                this,
                mPalette,
                Messages.DISABLE_LOCK.get(),
                Messages.DISABLE_LOCK_HINT.get(),
                disableLockscreen,
                true,
                true);
        bindSwitchOption(mDisableReduceLockscreenRow, Config.KEY_DISABLE_REDUCE_LOCKSCREEN);
        lockscreenCard.addView(mDisableReduceLockscreenRow.row);
        content.addView(lockscreenCard);

        content.addView(HyperSettingsUi.createFooter(
                this,
                mPalette,
                Messages.REDUCE_ACTIVATE_HINT.get()));

        setReduceVisual(reduce, false);
        return shell.root;
    }

    private void setReduceVisual(boolean enabled, boolean animate) {
        if (mReduceRow != null) {
            mReduceRow.toggle.setChecked(enabled, animate);
        }
        if (mReducePreview != null) {
            mReducePreview.setReduceEnabled(enabled, animate);
        }
        updateDetailDim(enabled);
        renderPreviewCaption();
    }

    private void updateDetailDim(boolean masterEnabled) {
        HyperSettingsUi.setRowDimmed(mReduceLockOnlyRow.row, !masterEnabled);
        HyperSettingsUi.setRowDimmed(mReduceIconsRow.row, !masterEnabled);
        HyperSettingsUi.setRowDimmed(mReduceSoundsRow.row, !masterEnabled);
        HyperSettingsUi.setRowDimmed(mReduceVolumeRow.row, !masterEnabled);
        HyperSettingsUi.setRowDimmed(mReduceTileRow.row, !masterEnabled);
        HyperSettingsUi.setRowDimmed(mDisableReduceLockscreenRow.row, !masterEnabled);
    }

    private void renderPreviewCaption() {
        if (mPreviewCaption == null) return;
        boolean modelReady = mLastConfig != null && mLastConfig.getBoolean(Config.KEY_MODEL_READY);
        if (!modelReady) {
            mPreviewCaption.setText(Config.isMimoBackend(mInferenceEngine)
                    ? Messages.REDUCE_READY_HINT.get()
                    : Messages.REDUCE_NO_MODEL_HINT.get());
        } else {
            mPreviewCaption.setText(REDUCE_SUMMARY.get());
        }
    }

    private void applyGlowStyle(String style) {
        mGlowStyle = Config.sanitizeGlowStyle(style);
        if (mReducePreview != null) {
            mReducePreview.setGlowStyle(Config.isXiaoAiGlow(mGlowStyle), false);
        }
    }

    private void refreshConfigFromProvider() {
        refreshConfigFromProvider(false);
    }

    private void refreshConfigFromProvider(boolean animate) {
        HyperSettingsUi.FEATURE_IO.execute(() -> {
            Bundle result = HyperSettingsUi.callGetConfig(this);
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()) return;
                if (result != null) {
                    applyConfigBundle(result, animate);
                }
            });
        });
    }

    private interface SwitchVisual {
        void update(boolean enabled, boolean animate);
    }

    private void bindSwitchOption(HyperSettingsUi.SwitchRowParts row, String key) {
        bindSwitch(row, key, row.toggle::setChecked, false,
                Messages.SAVE_SETTINGS_FAILED.get());
    }

    private void bindSwitch(HyperSettingsUi.SwitchRowParts row, String key, SwitchVisual visual,
            boolean refreshAll, String errorToast) {
        row.row.setOnClickListener(view -> {
            if (row.isBusy() || !view.isClickable()) return;
            boolean target = !row.toggle.isChecked();
            view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
            visual.update(target, true);
            row.setBusy(true);
            Bundle input = new Bundle();
            input.putBoolean(key, target);
            HyperSettingsUi.saveConfigAsync(ReduceSettingsActivity.this, HyperSettingsUi.FEATURE_IO, null, input,
                    result -> {
                        if (isFinishing() || isDestroyed()) return;
                        row.setBusy(false);
                        if (refreshAll) {
                            applyConfigBundle(result, true);
                        } else {
                            mLastConfig = result;
                            visual.update(result.getBoolean(key, target), true);
                            applyGlowStyle(result.getString(
                                    Config.KEY_GLOW_STYLE, mGlowStyle));
                            renderPreviewCaption();
                        }
                        if (row == mDisableReduceLockscreenRow
                                && result.getBoolean(key, !target) == target) {
                            showSystemUiRestartDialog();
                        }
                    },
                    () -> {
                        if (isFinishing() || isDestroyed()) return;
                        row.setBusy(false);
                        visual.update(!target, true);
                    },
                    errorToast);
        });
    }

    private void applyConfigBundle(Bundle config, boolean animate) {
        if (config == null || isFinishing() || isDestroyed()) return;
        mLastConfig = config;
        mInferenceEngine = Config.sanitizeInferenceEngine(config.getString(
                Config.KEY_INFERENCE_ENGINE, mInferenceEngine));
        applyGlowStyle(config.getString(Config.KEY_GLOW_STYLE, mGlowStyle));

        boolean reduce = config.getBoolean(
                Config.KEY_REDUCE_ENABLED, Config.DEFAULT_REDUCE_ENABLED);
        if (mReduceRow != null && !mReduceRow.isBusy()) {
            setReduceVisual(reduce, animate);
        } else {
            updateDetailDim(mReduceRow != null && mReduceRow.toggle.isChecked());
            renderPreviewCaption();
        }
        if (mReduceLockOnlyRow != null && mReduceLockOnlyRow.row.isClickable()) {
            mReduceLockOnlyRow.toggle.setChecked(config.getBoolean(
                    Config.KEY_REDUCE_LOCK_SCREEN_ONLY,
                    Config.DEFAULT_REDUCE_LOCK_SCREEN_ONLY), animate);
        }
        if (mReduceIconsRow != null && mReduceIconsRow.row.isClickable()) {
            mReduceIconsRow.toggle.setChecked(config.getBoolean(
                    Config.KEY_REDUCE_FILTER_ICONS, Config.DEFAULT_REDUCE_FILTER_ICONS), animate);
        }
        if (mReduceSoundsRow != null && mReduceSoundsRow.row.isClickable()) {
            mReduceSoundsRow.toggle.setChecked(config.getBoolean(
                    Config.KEY_REDUCE_NORMAL_SOUNDS, false), animate);
        }
        if (mReduceVolumeRow != null && !mReduceVolumeBusy) {
            mReduceVolumeRow.toggle.setChecked(config.getBoolean(
                    Config.KEY_REDUCE_VOLUME_SHORTCUT,
                    Config.DEFAULT_REDUCE_VOLUME_SHORTCUT), animate);
        }
        if (mDisableReduceLockscreenRow != null && !mDisableReduceLockscreenRow.isBusy()) {
            mDisableReduceLockscreenRow.toggle.setChecked(config.getBoolean(
                    Config.KEY_DISABLE_REDUCE_LOCKSCREEN,
                    Config.DEFAULT_DISABLE_REDUCE_LOCKSCREEN), animate);
        }
    }

    private void requestAddReduceTile() {
        StatusBarManager sbm = getSystemService(StatusBarManager.class);
        if (sbm == null) {
            Toast.makeText(this, ADD_TILE_MANUALLY.get(), Toast.LENGTH_SHORT).show();
            return;
        }
        try {
            sbm.requestAddTileService(
                    new ComponentName(this, ReduceInterruptionsTileService.class),
                    Messages.REDUCE_INTERRUPTIONS.get(),
                    ReduceInterruptions.createTileIcon(this),
                    getMainExecutor(),
                    resultCode -> {
                        if (isFinishing() || isDestroyed()) return;
                        if (resultCode == StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ADDED) {
                            Toast.makeText(ReduceSettingsActivity.this,
                                    Messages.TILE_ADDED.get(),
                                    Toast.LENGTH_SHORT).show();
                        } else if (resultCode == StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ALREADY_ADDED) {
                            Toast.makeText(ReduceSettingsActivity.this,
                                    Messages.TILE_EXISTS.get(),
                                    Toast.LENGTH_SHORT).show();
                        } else if (resultCode != StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_NOT_ADDED) {
                            Toast.makeText(ReduceSettingsActivity.this, ADD_TILE_MANUALLY.get(),
                                    Toast.LENGTH_SHORT).show();
                        }
                    });
        } catch (RuntimeException e) {
            if (!isFinishing() && !isDestroyed()) {
                Toast.makeText(this, ADD_TILE_MANUALLY.get(), Toast.LENGTH_SHORT).show();
            }
        }
    }

    private void requestVolumeShortcut(boolean visible, boolean confirmed) {
        if (mReduceVolumeBusy || isFinishing() || isDestroyed()) return;
        mReduceVolumeBusy = true;
        mReduceVolumeRow.row.setClickable(false);
        int sequence = ++mVolumeRequestSequence;
        if (mVolumeRequestTimeout != null) {
            mMainHandler.removeCallbacks(mVolumeRequestTimeout);
        }
        Runnable timeout = () -> {
            if (sequence != mVolumeRequestSequence || isFinishing() || isDestroyed()) return;
            ++mVolumeRequestSequence;
            mVolumeRequestTimeout = null;
            mReduceVolumeBusy = false;
            mReduceVolumeRow.row.setClickable(true);
            Toast.makeText(ReduceSettingsActivity.this,
                    Messages.SERVICE_CONNECTION_ERROR.get(),
                    Toast.LENGTH_SHORT).show();
            refreshConfigFromProvider(true);
        };
        mVolumeRequestTimeout = timeout;
        mMainHandler.postDelayed(timeout, 10_000L);
        Intent intent = new Intent(ReduceInterruptions.ACTION_VOLUME_SHORTCUT)
                .setPackage("android")
                .addFlags(Intent.FLAG_RECEIVER_REGISTERED_ONLY)
                .putExtra(Config.KEY_REDUCE_VOLUME_SHORTCUT, visible)
                .putExtra(ReduceInterruptions.EXTRA_VOLUME_CONFIRMED, confirmed);
        Bundle options = BroadcastOptions.makeBasic().setShareIdentityEnabled(true).toBundle();
        sendOrderedBroadcast(intent, null, options, new BroadcastReceiver() {
            @Override
            public void onReceive(Context context, Intent result) {
                if (sequence != mVolumeRequestSequence || isFinishing() || isDestroyed()) return;
                mMainHandler.removeCallbacks(timeout);
                if (mVolumeRequestTimeout == timeout) mVolumeRequestTimeout = null;
                mReduceVolumeBusy = false;
                mReduceVolumeRow.row.setClickable(true);
                int code = getResultCode();
                if (code == ReduceInterruptions.VOLUME_RESULT_CONFIRM) {
                    HyperSettingsUi.showConfirmDialog(ReduceSettingsActivity.this, mPalette,
                            Messages.HIDE_VOLUME_TITLE.get(),
                            Messages.HIDE_VOLUME_WARNING.get(),
                            Messages.HIDE_VOLUME.get(), false,
                            () -> requestVolumeShortcut(false, true));
                } else if (code == ReduceInterruptions.VOLUME_RESULT_OK) {
                    mReduceVolumeRow.toggle.setChecked(visible, true);
                    refreshConfigFromProvider(true);
                } else if (code == ReduceInterruptions.VOLUME_RESULT_ERROR) {
                    Toast.makeText(ReduceSettingsActivity.this,
                            Messages.SAVE_VOLUME_FAILED.get(),
                            Toast.LENGTH_SHORT).show();
                    refreshConfigFromProvider(true);
                } else {
                    Toast.makeText(ReduceSettingsActivity.this,
                            Messages.SERVICE_UNAVAILABLE.get(),
                            Toast.LENGTH_SHORT).show();
                    refreshConfigFromProvider(true);
                }
            }
        }, mMainHandler, 0, null, null);
    }

    private void showSystemUiRestartDialog() {
        if (isFinishing() || isDestroyed()) return;
        HyperSettingsUi.showMessageSheet(ReduceSettingsActivity.this, mPalette,
                Messages.RESTART_SYSTEM_UI.get(),
                Messages.RESTART_SYSTEM_UI_HINT.get(),
                true, Messages.LATER.get(), Messages.RESTART_NOW.get(),
                HyperSettingsUi.CapsuleStyle.PRIMARY_BLUE, this::requestSystemUiRestart);
    }

    private void requestSystemUiRestart() {
        Intent restart = new Intent(Config.ACTION_RESTART_SYSTEM_UI)
                .setPackage("com.android.systemui")
                .addFlags(Intent.FLAG_RECEIVER_REGISTERED_ONLY | Intent.FLAG_RECEIVER_FOREGROUND);
        Bundle options = BroadcastOptions.makeBasic().setShareIdentityEnabled(true).toBundle();
        try {
            sendOrderedBroadcast(restart, null, options, new BroadcastReceiver() {
                @Override
                public void onReceive(Context context, Intent intent) {
                    if (getResultCode() != RESULT_OK) showRestartFailure();
                }
            }, mMainHandler, RESULT_CANCELED, null, null);
        } catch (RuntimeException error) {
            showRestartFailure();
        }
    }

    private void showRestartFailure() {
        if (isFinishing() || isDestroyed()) return;
        Toast.makeText(ReduceSettingsActivity.this,
                Messages.RESTART_SYSTEM_UI_FAILED.get(),
                Toast.LENGTH_LONG).show();
    }
}
