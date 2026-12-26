package io.github.an8andex.hyperdigest;

import android.app.Notification;
import android.content.ComponentName;
import android.content.Context;
import android.content.BroadcastReceiver;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.ServiceConnection;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.IBinder;
import android.os.PowerManager;
import android.os.SystemClock;
import android.service.notification.StatusBarNotification;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.time.LocalDateTime;
import java.time.ZonedDateTime;
import java.util.ArrayDeque;
import java.util.Arrays;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.FutureTask;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Supplier;

final class NotificationSummaries {
    private static final String TAG = "LocalAiNotif";
    // 分类开关:key 与默认值统一放 Config,与 provider get_config 透出的一致。
    private static final boolean DEFAULT_CLASSIFY_ENABLED = Config.DEFAULT_CLASSIFY_ENABLED;
    private static final Comparator<Entry> REQUEST_ORDER =
            Comparator.comparingLong((Entry entry) -> entry.when)
                    .thenComparing(entry -> entry.sbn.getKey());
    private final ExecutorService executor = Executors.newFixedThreadPool(3);
    private final HandlerThread workerThread;
    private final Context context;
    private final Handler handler;
    private final List<BroadcastReceiver> receivers = new ArrayList<>();
    private volatile boolean disposed;
    private final Object service;
    private final Object lock;
    private final Object listeners;
    private final Field records;
    private final Map<?, ?> recordsByKey;
    private final Method getSbn;
    private final Method notifyPosted;

    private final AsyncConfig config;
    private final PowerManager power;
    private static final long TRANSIENT_RETRY_DELAY_MS = 15_000L;

    private record PendingTransientRetry(long dueUptimeMillis, Runnable unlock) {}

    private final Map<String, Long> presented = new HashMap<>();
    private final Map<String, Entry> entriesByKey = new HashMap<>();
    private final Map<String, String> attempted = new HashMap<>();
    private final Map<String, String> submittedItems = new HashMap<>();
    private final Set<String> inFlight = new HashSet<>();
    private final Set<String> observedSummaryProbes = new HashSet<>(); // Handler-owned.
    private final Map<String, CachedGroup> cachedGroups = new HashMap<>();
    private final Map<String, PriorityDecision> priorityDecisions = new HashMap<>();
    private final Set<String> classificationInFlight = new HashSet<>();
    private final Map<String, Long> promotionAttempts = new HashMap<>();
    private final Map<String, Object> recapAttempts = new HashMap<>();
    private final Map<String, String> retriedTransientBatches = new HashMap<>();
    private final Map<String, Object> retriedTransientRecaps = new HashMap<>();
    private final Map<String, Long> retriedTransientPromotions = new HashMap<>();
    private final ArrayDeque<PendingTransientRetry> pendingTransientRetries = new ArrayDeque<>();
    private final Runnable delayedTransientRetryRunner = this::drainTransientRetries;
    private record SummaryConfig(String engine, String modelPath, long revision, boolean ready) {
        static SummaryConfig from(Bundle settings) {
            return new SummaryConfig(settings.getString(Config.KEY_INFERENCE_ENGINE, Config.DEFAULT_INFERENCE_ENGINE),
                    settings.getString(Config.KEY_MODEL_PATH, Config.DEFAULT_MODEL_PATH),
                    settings.getLong(Config.KEY_SUMMARY_REVISION, Config.DEFAULT_SUMMARY_REVISION),
                    settings.getBoolean(Config.KEY_MODEL_READY));
        }
    }

    private SummaryConfig summaryConfig;
    private long summaryGeneration;
    private SummaryConfig recapConfig;
    private boolean clearTranslatedRecaps;
    private long recapGeneration;
    private boolean recapInFlight;
    private String recapInFlightKey;
    private Object recapInFlightRecord;
    private boolean promotionEnabled;
    private boolean modelReady;
    private boolean classificationReady;
    // Beta idle-window batching state. All diagnostics/state stays on the notification handler.
    private boolean betaIdleEnabled;
    private boolean betaIdleLearned;
    private boolean betaIdleClassify;
    private boolean betaIdleKeywordsEnabled = true;
    private List<String> betaIdleKeywords = List.of();
    private int betaIdleWindowStart = -1;
    private int betaIdleWindowHours = 0;
    private int betaIdleMaxWaitHours;
    private int betaIdleMaxBacklog;
    private int betaIdleAutoWaitHours = IdleSchedule.DEFAULT_AUTO_MAX_WAIT_HOURS;
    private int betaIdleAutoMaxBacklog = IdleSchedule.DEFAULT_ADAPTIVE_BACKLOG;
    private long betaIdlePendingSince = -1L;
    private int betaIdlePendingItems;
    private int betaIdlePendingRecapItems;
    private int betaIdleFailureStreak;
    private long betaIdleLastFlushMs;
    private final Set<String> betaIdleSeenKeys = new HashSet<>();
    private final int[] betaIdlePendingActivity = new int[IdleSchedule.BUCKETS];
    /** Per-hour counts of notifications that are not promotions (the message volume). */
    private final int[] betaIdlePendingMessageActivity = new int[IdleSchedule.BUCKETS];
    /** Per-hour counts of promotions, reported separately from the message volume. */
    private final int[] betaIdlePendingPromotionActivity = new int[IdleSchedule.BUCKETS];
    private final Runnable betaIdleWake = () -> {
        if (!disposed) refresh();
    };
    private final SummaryScheduler scheduler;
    // Fixed-time message digest (Beta). Cache lives only in system_server memory.
    private static final int DIGEST_MAX_CACHE = 200;
    private static final int DIGEST_MAX_ITEMS = 50;
    private static final int DIGEST_TEXT_CLIP = 300;
    private boolean digestEnabled;
    private boolean digestIncludePromotions;
    private List<Integer> digestTimes = List.of();
    private boolean digestInFlight;
    private final Map<String, DigestItem> digestItems = new LinkedHashMap<>();
    private final Map<String, String> appLabelCache = new HashMap<>();
    private final DigestScheduler digestScheduler;

    private static final class DigestItem {
        final String key;
        final String packageName;
        final String appLabel;
        final String title;
        final String text;
        final long postTime;
        final boolean important;
        final boolean promotion;

        DigestItem(String key, String packageName, String appLabel, String title, String text,
                long postTime, boolean important, boolean promotion) {
            this.key = key;
            this.packageName = packageName;
            this.appLabel = appLabel;
            this.title = title;
            this.text = text;
            this.postTime = postTime;
            this.important = important;
            this.promotion = promotion;
        }
    }
    private final PriorityGroups priorityGroups;
    private final ReduceInterruptionsController reduceController;
    private final String frameworkSummary;
    private final AtomicBoolean refreshPending = new AtomicBoolean();
    private final AtomicLong listRevision = new AtomicLong();
    private volatile boolean priorityEnabled = Config.DEFAULT_PRIORITY_ENABLED;
    private boolean configReady;
    private final AtomicBoolean keepAliveBound = new AtomicBoolean();
    /** Temporary bind that only exists to start :inference so its provider can be queried. */
    private boolean warmBound;
    private final ServiceConnection warmConnection = new ServiceConnection() {
        @Override public void onServiceConnected(ComponentName name, IBinder service) {
            DiagnosticLog.i(TAG, "Provider warm-up connected");
        }
        @Override public void onServiceDisconnected(ComponentName name) { }
    };
    private final Runnable retryKeepAlive = () -> {
        if (configReady) updateModelKeepAlive(shouldKeepModelAlive(settings()));
    };
    private final ServiceConnection keepAliveConnection = new ServiceConnection() {
        @Override
        public void onServiceConnected(ComponentName name, IBinder service) {
            DiagnosticLog.i(TAG, "Model keep-alive service connected");
        }

        @Override
        public void onServiceDisconnected(ComponentName name) {
            DiagnosticLog.w(TAG, "Model keep-alive service disconnected; waiting for reconnect");
        }

        @Override
        public void onBindingDied(ComponentName name) {
            postResult(() -> {
                releaseModelKeepAlive();
                DiagnosticLog.w(TAG, "Model keep-alive binding died; scheduling rebind");
                handler.removeCallbacks(retryKeepAlive);
                if (configReady && shouldKeepModelAlive(settings())) {
                    handler.postDelayed(retryKeepAlive, 2000L);
                }
            });
        }

        @Override
        public void onNullBinding(ComponentName name) {
            postResult(NotificationSummaries.this::releaseModelKeepAlive);
        }
    };

    NotificationSummaries(ModuleMain module, Context context, Object service,
            ClassLoader loader, Supplier<Bundle> config, Bundle restoredState) throws Exception {
        this.context = context;
        this.service = service;
        this.frameworkSummary = formatFrameworkSummary(module);
        power = context.getSystemService(PowerManager.class);
        Class<?> nms = service.getClass();
        Class<?> record = loader.loadClass("com.android.server.notification.NotificationRecord");
        lock = ModuleMain.findField(nms, "mNotificationLock").get(service);
        records = ModuleMain.findField(nms, "mNotificationList");
        recordsByKey = (Map<?, ?>) ModuleMain.findField(nms, "mNotificationsByKey").get(service);
        listeners = ModuleMain.findField(nms, "mListeners").get(service);

        getSbn = ModuleMain.findMethod(record, "getSbn");
        notifyPosted = ModuleMain.findMethod(listeners.getClass(), "notifyPostedLocked", record, record);
        PriorityGroups grouping = null;
        try {
            grouping = new PriorityGroups(module, service, lock, record, getSbn, listeners, notifyPosted);
        } catch (Exception e) {
            DiagnosticLog.w(TAG, "Failed to set up native priority groups", e);
        }
        priorityGroups = grouping;
        workerThread = new HandlerThread("LocalAiNotif-notifications");
        workerThread.start();
        handler = new Handler(workerThread.getLooper());
        ReduceInterruptionsController reduce = null;
        try {
            reduce = new ReduceInterruptionsController(module, context, service, loader,
                    lock, records, recordsByKey, listeners, getSbn, notifyPosted,
                    handler, this::dispatchPendingClassifications, this::onReduceStateMirrored);
        } catch (Exception e) {
            DiagnosticLog.w(TAG, "Failed to initialize Reduce Interruptions controller", e);
        }
        reduceController = reduce;
        this.config = new AsyncConfig(handler, Executors.newSingleThreadExecutor(), config,
                this::onAsyncConfigUpdated);
        this.config.setOnFailure(this::warmProviderProcess);
        scheduler = new SummaryScheduler(context, handler, this.config, this::prepareDispatch);
        digestScheduler = new DigestScheduler(context, handler, this::onDigestAlarm);
        // Restore before a broadcast or the first config fetch can trigger a scan.
        if (restoredState != null) restoreHotReloadState(restoredState);
        wakeInferenceProcess();
        android.content.IntentFilter filter = new android.content.IntentFilter();
        filter.addAction(android.content.Intent.ACTION_SCREEN_ON);
        filter.addAction(android.content.Intent.ACTION_SCREEN_OFF);
        filter.addAction(android.content.Intent.ACTION_USER_UNLOCKED);
        filter.addAction(Config.ACTION_CONFIG_CHANGED);
        filter.addAction(Config.ACTION_PING_SYSTEM_HOOK);
        filter.addAction(Config.ACTION_DIGEST_NOW);
        BroadcastReceiver systemReceiver = new android.content.BroadcastReceiver() {
            @Override
            public void onReceive(Context context, android.content.Intent intent) {
                if (disposed) return;
                String action = intent.getAction();
                if (Config.ACTION_PING_SYSTEM_HOOK.equals(action)) {
                    reportHookActiveAsync();
                } else if (Config.ACTION_DIGEST_NOW.equals(action)) {
                    NotificationSummaries.this.config.refresh();
                    triggerDigestNow("manual");
                } else if (Config.ACTION_CONFIG_CHANGED.equals(action)
                        || Intent.ACTION_USER_UNLOCKED.equals(action)) {
                    NotificationSummaries.this.config.refresh();
                    if (Intent.ACTION_USER_UNLOCKED.equals(action)) {
                        reportHookActiveAsync();
                    }
                } else {
                    refresh();
                }
            }
        };
        receivers.add(systemReceiver);
        context.registerReceiver(systemReceiver, filter, Config.PERMISSION_INTERNAL_BROADCAST,
                handler, Context.RECEIVER_EXPORTED);
        BroadcastReceiver presentedReceiver = new BroadcastReceiver() {
            @Override public void onReceive(Context ignored, Intent intent) {
                if (disposed) return;
                ArrayList<String> keys = intent.getStringArrayListExtra(NotificationPresentation.KEYS);
                long[] times = intent.getLongArrayExtra(NotificationPresentation.TIMES);
                if (keys == null || times == null || keys.size() != times.length) return;
                synchronized (lock) {
                    try {
                        for (int index = 0; index < keys.size(); index++) {
                            String key = keys.get(index);
                            Object record = recordsByKey.get(key);
                            if (record != null && ((StatusBarNotification) getSbn.invoke(record)).getPostTime() == times[index]) {
                                presented.put(key, times[index]);
                            }
                        }
                    } catch (ReflectiveOperationException e) {
                        DiagnosticLog.w(TAG, "Failed to match rendered notifications", e);
                    }
                }
                refresh();
            }
        };
        receivers.add(presentedReceiver);
        context.registerReceiver(presentedReceiver, new IntentFilter(NotificationPresentation.ACTION), "android.permission.STATUS_BAR_SERVICE",
                handler, Context.RECEIVER_EXPORTED);
        handler.post(this.config::refresh);
        reportHookActiveAsync();
    }

    Bundle exportHotReloadState() {
        // Only the notification handler may iterate the dispatcher's mutable caches.
        Bundle state = new Bundle();
        FutureTask<Bundle> snapshot = new FutureTask<>(this::snapshotResults);
        if (handler.getLooper().isCurrentThread()) {
            snapshot.run();
        } else if (!handler.postAtFrontOfQueue(snapshot)) {
            snapshot.cancel(false);
        }
        if (!snapshot.isCancelled()) {
            try {
                state = snapshot.get(500, TimeUnit.MILLISECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            } catch (ExecutionException | TimeoutException e) {
                DiagnosticLog.w(TAG, "Could not snapshot notification results for hot reload", e);
            } finally {
                snapshot.cancel(false);
            }
        }
        if (priorityGroups != null) {
            state.putBundle("priority_groups", priorityGroups.exportHotReloadState());
        }
        if (reduceController != null) {
            state.putBundle("reduce_controller", reduceController.exportHotReloadState());
        }
        return state;
    }

    private Bundle snapshotResults() {
        Bundle state = new Bundle();
        state.putBoolean("priority_enabled", priorityEnabled);
        state.putBoolean("model_ready", modelReady);
        state.putBoolean("promotion_enabled", promotionEnabled);
        putTimes(state, "presented", presented);

        // An interrupted request has no worker in the next generation. It must be eligible
        // for dispatch again, including requests waiting for a transient retry.
        Map<String, String> completed = new HashMap<>(attempted);
        completed.keySet().removeAll(inFlight);
        retriedTransientBatches.forEach(completed::remove);
        ReduceInterruptionsController.putStringMap(state, "attempted", completed);

        ArrayList<String> keys = new ArrayList<>();
        ArrayList<String> fingerprints = new ArrayList<>();
        ArrayList<String> channels = new ArrayList<>();
        boolean[] important = new boolean[priorityDecisions.size()];
        boolean[] promotions = new boolean[priorityDecisions.size()];
        for (Map.Entry<String, PriorityDecision> entry : priorityDecisions.entrySet()) {
            PriorityDecision decision = entry.getValue();
            int index = keys.size();
            keys.add(entry.getKey());
            fingerprints.add(decision.fingerprint());
            channels.add(decision.channelId());
            important[index] = decision.important();
            promotions[index] = decision.promotion();
        }
        state.putStringArrayList("pd_keys", keys);
        state.putStringArrayList("pd_fps", fingerprints);
        state.putStringArrayList("pd_channels", channels);
        state.putBooleanArray("pd_important", important);
        state.putBooleanArray("pd_promotion", promotions);

        ArrayList<String> ids = new ArrayList<>();
        ArrayList<String> groupFingerprints = new ArrayList<>();
        ArrayList<String> summaries = new ArrayList<>();
        boolean[] pending = new boolean[cachedGroups.size()];
        for (Map.Entry<String, CachedGroup> entry : cachedGroups.entrySet()) {
            CachedGroup group = entry.getValue();
            pending[ids.size()] = group.pendingPresentation;
            ids.add(entry.getKey());
            groupFingerprints.add(group.fingerprint);
            summaries.add(group.summary);
        }
        state.putStringArrayList("cg_ids", ids);
        state.putStringArrayList("cg_fps", groupFingerprints);
        state.putStringArrayList("cg_sums", summaries);
        state.putBooleanArray("cg_pending", pending);

        if (summaryConfig != null) {
            state.putBoolean("summary_cfg", true);
            state.putString("summary_engine", summaryConfig.engine());
            state.putString("summary_model", summaryConfig.modelPath());
            state.putLong("summary_revision", summaryConfig.revision());
            state.putBoolean("summary_ready", summaryConfig.ready());
        }
        state.putBoolean("classification_ready", classificationReady);
        if (recapConfig != null) {
            state.putBoolean("recap_cfg", true);
            state.putString("recap_engine", recapConfig.engine());
            state.putString("recap_model", recapConfig.modelPath());
            state.putLong("recap_revision", recapConfig.revision());
            state.putBoolean("recap_ready", recapConfig.ready());
        }
        Map<String, Long> recaps = new HashMap<>();
        synchronized (lock) {
            for (Map.Entry<String, Object> entry : recapAttempts.entrySet()) {
                String key = entry.getKey();
                Object record = entry.getValue();
                if (record != recordsByKey.get(key) || record == recapInFlightRecord
                        || record == retriedTransientRecaps.get(key)) continue;
                Entry current = entriesByKey.get(key);
                if (current != null && current.record == record) recaps.put(key, current.sbn.getPostTime());
            }
        }
        putTimes(state, "recap", recaps);
        return state;
    }

    private void restoreHotReloadState(Bundle state) {
        readTimes(state, "presented", presented);
        priorityEnabled = state.getBoolean("priority_enabled", Config.DEFAULT_PRIORITY_ENABLED);
        modelReady = state.getBoolean("model_ready", false);
        promotionEnabled = state.getBoolean("promotion_enabled", false);
        ReduceInterruptionsController.readStringMap(state, "attempted", attempted);
        ArrayList<String> pdKeys = state.getStringArrayList("pd_keys");
        ArrayList<String> pdFps = state.getStringArrayList("pd_fps");
        ArrayList<String> pdChannels = state.getStringArrayList("pd_channels");
        boolean[] pdImp = state.getBooleanArray("pd_important");
        boolean[] pdPromo = state.getBooleanArray("pd_promotion");
        if (pdKeys != null && pdFps != null && pdChannels != null && pdImp != null && pdPromo != null
                && pdKeys.size() == pdFps.size() && pdKeys.size() == pdChannels.size()
                && pdKeys.size() == pdImp.length && pdKeys.size() == pdPromo.length) {
            for (int i = 0; i < pdKeys.size(); i++) {
                String ch = "\0".equals(pdChannels.get(i)) ? null : pdChannels.get(i);
                String key = pdKeys.get(i);
                priorityDecisions.put(key, new PriorityDecision(pdFps.get(i), ch, pdImp[i], pdPromo[i]));
                submittedItems.put(key, pdFps.get(i));
            }
        }
        ArrayList<String> cgIds = state.getStringArrayList("cg_ids");
        ArrayList<String> cgFps = state.getStringArrayList("cg_fps");
        ArrayList<String> cgSums = state.getStringArrayList("cg_sums");
        boolean[] cgPending = state.getBooleanArray("cg_pending");
        if (cgIds != null && cgFps != null && cgSums != null && cgPending != null
                && cgIds.size() == cgFps.size() && cgIds.size() == cgSums.size()
                && cgIds.size() == cgPending.length) {
            for (int i = 0; i < cgIds.size(); i++) {
                CachedGroup g = new CachedGroup(cgFps.get(i), cgSums.get(i));
                g.pendingPresentation = cgPending[i];
                cachedGroups.put(cgIds.get(i), g);
            }
        }
        // Restore the active summary configuration and classification readiness too. Without
        // them the first config refresh after a reload sees a null/changed SummaryConfig and
        // clears the cached group summaries and classification attempts we just restored.
        if (state.getBoolean("summary_cfg", false)) {
            summaryConfig = new SummaryConfig(
                    state.getString("summary_engine", Config.DEFAULT_INFERENCE_ENGINE),
                    state.getString("summary_model", Config.DEFAULT_MODEL_PATH),
                    state.getLong("summary_revision", Config.DEFAULT_SUMMARY_REVISION),
                    state.getBoolean("summary_ready", false));
        }
        classificationReady = state.getBoolean("classification_ready", false);
        if (state.getBoolean("recap_cfg", false)) {
            recapConfig = new SummaryConfig(
                    state.getString("recap_engine", Config.DEFAULT_INFERENCE_ENGINE),
                    state.getString("recap_model", Config.DEFAULT_MODEL_PATH),
                    state.getLong("recap_revision", Config.DEFAULT_SUMMARY_REVISION),
                    state.getBoolean("recap_ready", false));
        }
        // Old versions saved a non-empty locale when recaps could be translated.
        String legacyRecapLanguage = state.getString("recap_language");
        clearTranslatedRecaps = legacyRecapLanguage != null && !legacyRecapLanguage.isEmpty();
        Map<String, Long> recaps = new HashMap<>();
        readTimes(state, "recap", recaps);
        synchronized (lock) {
            for (Map.Entry<String, Long> entry : recaps.entrySet()) {
                Object record = recordsByKey.get(entry.getKey());
                if (record == null) continue;
                try {
                    StatusBarNotification sbn = (StatusBarNotification) getSbn.invoke(record);
                    if (sbn != null && sbn.getPostTime() == entry.getValue()) {
                        recapAttempts.put(entry.getKey(), record);
                    }
                } catch (ReflectiveOperationException e) {
                    DiagnosticLog.w(TAG, "Failed to match notification recap after hot reload", e);
                }
            }
        }
        if (priorityGroups != null) {
            priorityGroups.restoreHotReloadState(state.getBundle("priority_groups"));
        }
        if (reduceController != null) {
            reduceController.restoreHotReloadState(state.getBundle("reduce_controller"));
        }
    }

    private static void putTimes(Bundle state, String prefix, Map<String, Long> times) {
        ArrayList<String> keys = new ArrayList<>(times.keySet());
        long[] values = new long[keys.size()];
        for (int i = 0; i < keys.size(); i++) values[i] = times.get(keys.get(i));
        state.putStringArrayList(prefix + "_keys", keys);
        state.putLongArray(prefix + "_times", values);
    }

    private static void readTimes(Bundle state, String prefix, Map<String, Long> times) {
        ArrayList<String> keys = state.getStringArrayList(prefix + "_keys");
        long[] values = state.getLongArray(prefix + "_times");
        if (keys == null || values == null || keys.size() != values.length) return;
        for (int i = 0; i < keys.size(); i++) times.put(keys.get(i), values[i]);
    }

    void shutdown() {
        disposed = true;
        try {
            scheduler.shutdown();
        } catch (Throwable ignored) {
        }
        try {
            digestScheduler.shutdown();
        } catch (Throwable ignored) {
        }
        if (reduceController != null) {
            try {
                reduceController.shutdown();
            } catch (Throwable ignored) {
            }
        }
        for (BroadcastReceiver receiver : receivers) {
            try {
                context.unregisterReceiver(receiver);
            } catch (Throwable ignored) {
            }
        }
        receivers.clear();
        releaseProviderWarmUp();
        releaseModelKeepAlive();
        handler.removeCallbacksAndMessages(null);
        config.shutdown();
        executor.shutdownNow();
        workerThread.quitSafely();
    }

    private void submitWork(Runnable work) {
        if (disposed) return;
        try {
            executor.execute(() -> {
                if (!disposed) work.run();
            });
        } catch (RejectedExecutionException error) {
            // Shutdown may race a scan already running on the notification handler.
            if (!disposed) throw error;
        }
    }

    private void postResult(Runnable result) {
        if (disposed) return;
        handler.post(() -> {
            if (!disposed) result.run();
        });
    }

    private void reportHookActiveAsync() {
        submitWork(() -> {
            try {
                Bundle info = new Bundle();
                info.putInt(Config.KEY_SYSTEM_HOOK_VERSION_CODE, Config.MODULE_VERSION_CODE);
                info.putString(Config.KEY_SYSTEM_HOOK_FRAMEWORK, frameworkSummary);
                context.getContentResolver().call(
                        Uri.parse("content://" + Config.AUTHORITY),
                        Config.METHOD_REPORT_HOOK_ACTIVE,
                        "system",
                        info);
            } catch (Throwable ignored) {
            }
        });
    }

    private static String formatFrameworkSummary(ModuleMain module) {
        try {
            String name = module.getFrameworkName();
            String ver = module.getFrameworkVersion();
            int api = module.getApiVersion();
            StringBuilder sb = new StringBuilder();
            sb.append(name != null && !name.isEmpty() ? name.trim() : "LSPosed");
            if (ver != null && !ver.isEmpty()) {
                sb.append(' ').append(ver.trim());
            }
            if (api > 0) {
                sb.append(" (API ").append(api).append(')');
            }
            return sb.toString();
        } catch (Throwable ignored) {
            return "LSPosed";
        }
    }

    void refresh() {
        if (disposed) return;
        listRevision.incrementAndGet();
        if (reduceController != null) reduceController.onNotificationListChanged();
        if (refreshPending.compareAndSet(false, true)) {
            handler.postDelayed(() -> {
                refreshPending.set(false);
                if (!disposed) schedulerRefresh();
            }, 150);
        }
    }

    private Bundle settings() {
        return config.get();
    }

    private Runnable onReduceStateMirrored(boolean active) {
        return config != null ? config.putBooleanLocal(Config.KEY_REDUCE_ENABLED, active) : null;
    }

    private void onAsyncConfigUpdated() {
        if (disposed) return;
        configReady = true;
        releaseProviderWarmUp();
        if (reduceController != null) {
            reduceController.onConfigUpdated(settings());
        }
        schedulerRefresh();
    }

    private void schedulerRefresh() {
        collectSummaryProbes();
        if (disposed || !configReady) return;
        Bundle currentSettings = settings();
        updateModelKeepAlive(shouldKeepModelAlive(currentSettings));
        boolean enabled = currentSettings.getBoolean(Config.KEY_PRIORITY_ENABLED, Config.DEFAULT_PRIORITY_ENABLED);
        SummaryConfig current = SummaryConfig.from(currentSettings);
        boolean ready = current.ready();
        boolean canClassify = ready;
        if (!current.equals(summaryConfig)) {
            summaryConfig = current;
            summaryGeneration++;
            cachedGroups.clear();
            attempted.clear();
            retriedTransientBatches.clear();
        }
        if ((enabled && !priorityEnabled) || (canClassify && !classificationReady)) {
            attempted.clear();
            submittedItems.clear();
            retriedTransientBatches.clear();
        }
        if (canClassify && !classificationReady) {
            promotionAttempts.clear();
            retriedTransientPromotions.clear();
        }
        classificationReady = canClassify;
        modelReady = ready;
        priorityEnabled = enabled;
        boolean filter = currentSettings.getBoolean(Config.KEY_PROMOTION_FILTER);
        if (promotionEnabled != filter) {
            promotionAttempts.clear();
            retriedTransientPromotions.clear();
            promotionEnabled = filter;
            if (!filter) clearPromotions();
        }
        refreshBetaIdleState(currentSettings);
        refreshDigestState(currentSettings);
        scheduler.refresh();
    }

    /** Scan committed records before the scheduler's screen, threshold, and wait gates. */
    private void collectSummaryProbes() {
        ArrayList<ProbeRecord> fresh = new ArrayList<>();
        Set<String> active = new HashSet<>();
        synchronized (lock) {
            try {
                for (Object record : (List<?>) records.get(service)) {
                    StatusBarNotification sbn = (StatusBarNotification) getSbn.invoke(record);
                    if (!isSummaryProbe(sbn) || recordsByKey.get(sbn.getKey()) != record) continue;
                    String token = sbn.getTag();
                    if (active.add(token) && !observedSummaryProbes.contains(token)) {
                        fresh.add(new ProbeRecord(record, sbn.getKey(), sbn.getPostTime(), sbn.getUid(), token));
                    }
                }
            } catch (ReflectiveOperationException | RuntimeException e) {
                return; // An unobservable record is reported by the provider's deadline.
            }
        }
        observedSummaryProbes.retainAll(active);
        observedSummaryProbes.addAll(active);
        for (ProbeRecord probe : fresh) {
            submitWork(() -> requestSummaryProbe(probe));
        }
    }

    private static boolean isSummaryProbe(StatusBarNotification sbn) {
        if (sbn == null || !SummaryProbeState.PACKAGE.equals(sbn.getPackageName())) return false;
        Notification notification = sbn.getNotification();
        Bundle extras = notification.extras;
        return extras != null && (notification.flags & Notification.FLAG_GROUP_SUMMARY) == 0
                && SummaryProbeState.matchesNotification(sbn.getPackageName(), sbn.getOpPkg(),
                        notification.getChannelId(), sbn.getId(), sbn.getTag(),
                        extras.getString(SummaryProbeState.EXTRA_TOKEN));
    }

    private void requestSummaryProbe(ProbeRecord probe) {
        Bundle control = new Bundle();
        control.putString(SummaryProbeState.TOKEN, probe.token());
        control.putInt(SummaryProbeState.POSTING_UID, probe.uid());
        Bundle claim = ModuleMain.callProvider(context, SummaryProbeState.METHOD_CLAIM, control);
        if (claim == null || !"0".equals(claim.getString("status"))
                || !probe.token().equals(claim.getString(SummaryProbeState.TOKEN))) return;
        long deadline = claim.getLong(SummaryProbeState.DEADLINE);
        if (SystemClock.elapsedRealtime() >= deadline) return;

        ProbeText original = readSummaryProbe(probe);
        if (original == null) {
            reportSummaryProbe(probe, SummaryProbeState.Outcome.RECORD_CHANGED);
            return;
        }
        Bundle input = new Bundle();
        input.putString(SummaryProbeState.EXTRA_TOKEN, probe.token());
        input.putString("package", SummaryProbeState.PACKAGE);
        input.putString("appLabel", "LocalAiNotif");
        input.putStringArrayList("messageList", new ArrayList<>(List.of(original.body())));
        input.putStringArrayList("titles", new ArrayList<>(List.of(original.title())));
        if (SystemClock.elapsedRealtime() >= deadline) return;
        Bundle reply = ModuleMain.callProvider(context, "summarize", input);
        String summary = summaryProbeOutput(reply);
        postResult(() -> finishSummaryProbe(probe, original, deadline, summary));
    }

    private ProbeText readSummaryProbe(ProbeRecord probe) {
        synchronized (lock) {
            try {
                return readSummaryProbeLocked(probe);
            } catch (ReflectiveOperationException | RuntimeException e) {
                return null;
            }
        }
    }

    /** Must be called under the notification lock, with no provider or PackageManager IPC. */
    private ProbeText readSummaryProbeLocked(ProbeRecord probe) throws ReflectiveOperationException {
        if (recordsByKey.get(probe.key()) != probe.record()) return null;
        StatusBarNotification sbn = (StatusBarNotification) getSbn.invoke(probe.record());
        if (!isSummaryProbe(sbn) || !probe.key().equals(sbn.getKey()) || !probe.token().equals(sbn.getTag())
                || probe.postTime() != sbn.getPostTime() || probe.uid() != sbn.getUid()) return null;
        Bundle extras = sbn.getNotification().extras;
        CharSequence titleSeq = extras.getCharSequence(Notification.EXTRA_TITLE, "");
        CharSequence textSeq = extras.getCharSequence(Notification.EXTRA_TEXT, "");
        CharSequence bigSeq = extras.getCharSequence(Notification.EXTRA_BIG_TEXT, "");
        String title = titleSeq == null ? "" : titleSeq.toString();
        String body = textSeq == null ? "" : textSeq.toString();
        // The probe title/body follow the module language, so compare through the nonce only
        // and require the standard BigText shape rather than language-specific constants.
        if (title.isEmpty() || body.isEmpty()
                || !body.contentEquals(bigSeq == null ? "" : bigSeq)
                || !body.contains(probe.token().substring(0, 8))) return null;
        return new ProbeText(sbn, title, body);
    }

    private static String summaryProbeOutput(Bundle reply) {
        if (reply == null || !"0".equals(reply.getString("status"))) return "";
        List<String> errors = reply.getStringArrayList(InferenceProvider.OUT_ERRORS);
        List<String> texts = reply.getStringArrayList("outputtext_list");
        if (!List.of("0").equals(errors) || texts == null || texts.size() != 1 || texts.get(0) == null) return "";
        return texts.get(0).strip();
    }

    private void finishSummaryProbe(ProbeRecord probe, ProbeText original, long deadline, String summary) {
        if (SystemClock.elapsedRealtime() >= deadline) return;
        SummaryProbeState.Outcome outcome = summary.isBlank() ? SummaryProbeState.Outcome.INFERENCE_FAILED
                : applySummaryProbe(probe, original, deadline, summary);
        // Report inline: this runs on the notification handler thread, while the shared pool can be
        // occupied by inference for tens of seconds and push the result past the probe deadline.
        reportSummaryProbe(probe, outcome);
    }

    private SummaryProbeState.Outcome applySummaryProbe(ProbeRecord probe, ProbeText original, long deadline,
            String summary) {
        synchronized (lock) {
            try {
                ProbeText current = readSummaryProbeLocked(probe);
                if (current == null || current.sbn() != original.sbn() || SystemClock.elapsedRealtime() >= deadline) {
                    return SummaryProbeState.Outcome.RECORD_CHANGED;
                }
                StatusBarNotification sbn = current.sbn();
                Bundle extras = sbn.getNotification().extras;
                // A standard BigText notification reads these fields in collapsed and expanded views.
                extras.putCharSequence(Notification.EXTRA_TEXT, summary);
                extras.putCharSequence(Notification.EXTRA_BIG_TEXT, summary);
                try {
                    PriorityNotification.notifyUpdated(listeners, notifyPosted, probe.record(), sbn);
                } catch (ReflectiveOperationException | RuntimeException e) {
                    extras.putCharSequence(Notification.EXTRA_TEXT, original.body());
                    extras.putCharSequence(Notification.EXTRA_BIG_TEXT, original.body());
                    return SummaryProbeState.Outcome.WRITEBACK_FAILED;
                }
                return SummaryProbeState.Outcome.SUCCESS;
            } catch (ReflectiveOperationException | RuntimeException e) {
                return SummaryProbeState.Outcome.WRITEBACK_FAILED;
            }
        }
    }

    private void reportSummaryProbe(ProbeRecord probe, SummaryProbeState.Outcome outcome) {
        Bundle result = new Bundle();
        result.putString(SummaryProbeState.TOKEN, probe.token());
        result.putString(SummaryProbeState.OUTCOME, outcome.name());
        ModuleMain.callProvider(context, Config.METHOD_REPORT_SUMMARY_TEST, result);
    }

    private record ProbeRecord(Object record, String key, long postTime, int uid, String token) {}
    private record ProbeText(StatusBarNotification sbn, String title, String body) {}

    private static boolean shouldKeepModelAlive(Bundle settings) {
        return settings != null
                && Config.INFERENCE_BACKEND_MNN.equals(settings.getString(
                        Config.KEY_INFERENCE_ENGINE, Config.DEFAULT_INFERENCE_ENGINE))
                && settings.getBoolean(Config.KEY_MODEL_READY, false)
                && (settings.getBoolean(Config.KEY_ALWAYS_LOAD_MODEL, Config.DEFAULT_ALWAYS_LOAD_MODEL)
                    || settings.getBoolean(Config.KEY_ENGINE_LOADED, false));
    }

    /**
     * Binds the module's :inference service once at start-up so the provider process exists before
     * the first configuration query. Without this the query fails with "Unknown authority" after a
     * reboot and the module stays inert until the user opens the app manually.
     */
    private void wakeInferenceProcess() {
        if (keepAliveBound.get()) return;
        Intent intent = new Intent();
        intent.setClassName("io.github.an8andex.hyperdigest",
                "io.github.an8andex.hyperdigest.ModelKeepAliveService");
        try {
            boolean ok = context.bindService(intent, keepAliveConnection,
                    Context.BIND_AUTO_CREATE | Context.BIND_NOT_FOREGROUND);
            DiagnosticLog.i(TAG, "Inference process wake bind " + (ok ? "active" : "failed"));
            if (!ok) {
                try {
                    context.unbindService(keepAliveConnection);
                } catch (Throwable ignored) {
                }
                return;
            }
            keepAliveBound.set(true);
            // Release the wake bind once the process is up; the keep-alive policy re-binds later
            // only when the user actually enabled "always load".
            handler.postDelayed(() -> {
                if (keepAliveBound.get() && !shouldKeepModelAlive(settings())) {
                    updateModelKeepAlive(false);
                }
            }, 8000L);
        } catch (Throwable t) {
            DiagnosticLog.w(TAG, "Failed to wake inference process", t);
        }
    }

    /**
     * The inference provider runs in :inference, which does not exist right after boot, so the
     * very first configuration query fails with "Unknown authority". Bind once to start that
     * process, then release the binding as soon as a snapshot arrives so the normal
     * always-load / idle-unload policy still decides whether the model stays resident.
     */
    private void warmProviderProcess() {
        if (warmBound || keepAliveBound.get()) return;
        Intent intent = new Intent();
        intent.setClassName("io.github.an8andex.hyperdigest",
                "io.github.an8andex.hyperdigest.ModelKeepAliveService");
        try {
            warmBound = context.bindService(intent, warmConnection,
                    Context.BIND_AUTO_CREATE | Context.BIND_NOT_FOREGROUND);
            DiagnosticLog.i(TAG, "Provider warm-up bind " + (warmBound ? "active" : "failed"));
            if (!warmBound) context.unbindService(warmConnection);
        } catch (Throwable t) {
            warmBound = false;
            DiagnosticLog.w(TAG, "Failed to warm provider process", t);
        }
    }

    private void releaseProviderWarmUp() {
        if (!warmBound) return;
        warmBound = false;
        try {
            context.unbindService(warmConnection);
            DiagnosticLog.i(TAG, "Provider warm-up released");
        } catch (Throwable ignored) {
        }
    }

    private void updateModelKeepAlive(boolean enabled) {
        handler.removeCallbacks(retryKeepAlive);
        if (!enabled) {
            releaseModelKeepAlive();
            return;
        }
        if (disposed || keepAliveBound.get()) return;
        Intent intent = new Intent();
        intent.setClassName("io.github.an8andex.hyperdigest", "io.github.an8andex.hyperdigest.ModelKeepAliveService");
        try {
            boolean ok = context.bindService(intent, keepAliveConnection,
                    Context.BIND_AUTO_CREATE | Context.BIND_NOT_FOREGROUND);
            DiagnosticLog.i(TAG, "Model keep-alive bind " + (ok ? "active" : "failed"));
            if (!ok) {
                context.unbindService(keepAliveConnection);
                return;
            }
            // Teardown may have run while bindService was waiting for system_server.
            keepAliveBound.set(true);
            if (disposed) releaseModelKeepAlive();
        } catch (Throwable t) {
            DiagnosticLog.w(TAG, "Failed to bind model keep-alive service", t);
        }
    }

    private void releaseModelKeepAlive() {
        if (!keepAliveBound.getAndSet(false)) return;
        try {
            context.unbindService(keepAliveConnection);
            DiagnosticLog.i(TAG, "Model keep-alive unbound");
        } catch (Throwable t) {
            DiagnosticLog.w(TAG, "Failed to unbind model keep-alive service", t);
        }
    }

    private boolean isPriorityEligible(StatusBarNotification sbn, Bundle currentSettings) {
        return PriorityNotification.isEligible(sbn.getNotification());
    }

    private boolean hasPriorityDecision(Entry entry) {
        PriorityDecision decision = priorityDecisions.get(entry.sbn.getKey());
        return decision != null
                && decision.matches(entry.fingerprint, entry.channelId);
    }

    private List<Entry> unclassifiedItems(List<Entry> items, boolean classifyEnabled, boolean priorityGroup) {
        if (!classifyEnabled || priorityGroup) return List.of();
        ArrayList<Entry> pending = new ArrayList<>();
        for (Entry entry : items) {
            if (entry.eligible
                    && (!entry.title.isBlank() || !entry.text.isBlank())
                    && !hasPriorityDecision(entry)) {
                pending.add(entry);
            }
        }
        return pending;
    }

    private void updatePriority(Entry entry) throws ReflectiveOperationException {
        Notification notification = entry.sbn.getNotification();
        PriorityDecision decision = priorityDecisions.get(entry.sbn.getKey());
        boolean important = priorityEnabled && entry.eligible && decision != null
                && decision.important()
                && decision.matches(entry.fingerprint, notification.getChannelId());
        if (PriorityNotification.setMarked(entry.sbn, important)) {
            PriorityNotification.notifyUpdated(listeners, notifyPosted, entry.record, entry.sbn);
            refresh();
        }
    }

    private List<Batch> collect(Bundle settings) throws Exception {
        boolean interactive = power.isInteractive();
        List<Entry> snapshot = new ArrayList<>();
        List<Object> priorityRecords = new ArrayList<>();
        Set<String> activeKeys = new HashSet<>();
        long revision;
        synchronized (lock) {
            revision = listRevision.get();
            for (Object record : (List<?>) records.get(service)) {
                StatusBarNotification sbn = (StatusBarNotification) getSbn.invoke(record);
                if (isSummaryProbe(sbn) || isOwnNotification(sbn)) continue;
                activeKeys.add(sbn.getKey());
                boolean eligible = isPriorityEligible(sbn, settings);
                if (eligible) GroupSummaryData.rememberOriginal(sbn.getNotification());
                snapshot.add(entryFor(record, sbn, eligible));
                if (PriorityNotification.isMarked(sbn) || PriorityNotification.isGroupSummary(sbn)) {
                    priorityRecords.add(record);
                }
            }
            if (priorityGroups != null) priorityGroups.reconcile(priorityRecords, priorityEnabled);
        }
        for (Entry entry : snapshot) entry.prepareFingerprint();
        recordBetaIdleActivity(snapshot);
        captureDigestItems(snapshot);
        Map<String, List<Entry>> groups = new LinkedHashMap<>();
        Map<String, Entry> summaries = new HashMap<>();
        Map<String, List<Entry>> priorityMembers = new HashMap<>();
        Set<String> liveItems = new HashSet<>();
        Set<String> awaitingGroups = new HashSet<>();
        int minimum = settings.getInt(Config.KEY_MIN_LENGTH, Config.DEFAULT_MIN_LENGTH);
        boolean enabled = settings.getBoolean(Config.KEY_GROUP_SUMMARY, true);
        boolean classifyEnabled = isClassifyEnabled(settings);
        List<Entry> pending = new ArrayList<>();
        try {
            synchronized (lock) {
                if (listRevision.get() != revision) return List.of();
                boolean reducePending = reduceController != null && reduceController.hasPendingNotifications();
                for (Entry entry : snapshot) {
                    StatusBarNotification sbn = entry.sbn;
                    String key = sbn.getKey();
                    if (recordsByKey.get(key) != entry.record) return List.of();
                    if (reducePending || (promotionEnabled && classificationReady)) collectPending(entry, reducePending, pending);
                    if (!interactive) presented.put(key, sbn.getPostTime());
                    boolean visible = java.util.Objects.equals(presented.get(key), sbn.getPostTime());
                    if (visible && (sbn.getNotification().flags & Notification.FLAG_GROUP_SUMMARY) == 0) {
                        updatePriority(entry);
                    }
                    entry.captureGrouping(visible);
                }
                if (listRevision.get() != revision) return List.of();
            }
        } finally {
            submitPending(pending);
        }
        reconcileRecaps(snapshot, settings, revision, interactive);
        for (Entry entry : snapshot) {
            String key = entry.sbn.getKey();
            if (!entry.visible) awaitingGroups.add(entry.groupKey);
            if ((entry.flags & Notification.FLAG_GROUP_SUMMARY) != 0) {
                if (entry.visible) summaries.put(entry.groupKey, entry);
                continue;
            }
            liveItems.add(key);
            if (!entry.visible || (promotionEnabled && entry.promotion)) continue;
            if (!(priorityEnabled && entry.priority && !entry.priorityGrouped)) {
                groups.computeIfAbsent(entry.groupKey, unused -> new ArrayList<>()).add(entry);
            }
            if (enabled && priorityEnabled && entry.priority && PriorityNotification.canGroup(entry.sbn)) {
                priorityMembers.computeIfAbsent(priorityBatchId(entry.sbn), unused -> new ArrayList<>()).add(entry);
            }
        }
        if (listRevision.get() != revision) return List.of();
            promotionAttempts.keySet().retainAll(activeKeys);
            retriedTransientPromotions.keySet().retainAll(activeKeys);
            submittedItems.keySet().retainAll(liveItems);
            priorityDecisions.keySet().retainAll(liveItems);
            presented.keySet().retainAll(activeKeys);
            entriesByKey.keySet().retainAll(activeKeys);
            synchronized (lock) {
                if (reduceController != null && listRevision.get() == revision) reduceController.retainActiveKeys(activeKeys);
            }
            logCollectState(snapshot.size(), groups.size(), summaries.size(), awaitingGroups.size(),
                    modelReady, enabled, classifyEnabled);
            ArrayList<Batch> batches = new ArrayList<>();
            Set<String> liveGroups = new HashSet<>();
            for (Map.Entry<String, List<Entry>> group : groups.entrySet()) {
                List<Entry> children = group.getValue();
                Entry summary = summaries.get(group.getKey());
                boolean priorityGroup = summary != null && summary.prioritySummary;
                boolean eligible = enabled && modelReady && summary != null && children.size() >= 2
                        && !awaitingGroups.contains(group.getKey());
                GroupSummaryData.SummarySource source = eligible
                        ? new GroupSummaryData.SummarySource(summary.sbn) : null;
                int total = 0;
                for (Entry child : children) {
                    eligible = eligible && source.accepts(child.sbn)
                            && (priorityGroup ? child.priority : child.eligible && !child.text.isEmpty());
                    total += child.text.trim().length();
                }
                eligible &= priorityGroup || total > minimum;
                if (eligible) {
                    String id = priorityGroup ? priorityBatchId(summary.sbn) : "g:" + group.getKey();
                    Batch batch = new Batch(id, summary, children, classifyEnabled);
                    batches.add(batch);
                    liveGroups.add(batch.id);
                    if (priorityGroup) {
                        priorityMembers.remove(id);
                        if (!batch.fingerprint.equals(attempted.get(id))) attempted.remove(id);
                    }
                    if (classifyEnabled && !priorityGroup) {
                        Set<Entry> requested = new HashSet<>(batch.requested);
                        for (Entry child : children) {
                            if (!requested.contains(child) && child.eligible
                                    && (!child.title.isBlank() || !child.text.isBlank())
                                    && !hasPriorityDecision(child)) {
                                batches.add(new Batch("s:" + child.sbn.getKey(), null,
                                        List.of(child), true));
                            }
                        }
                    }
                    CachedGroup cached = cachedGroups.get(batch.id);
                    if (cached != null && !cached.fingerprint.equals(batch.fingerprint)) {
                        cachedGroups.remove(batch.id);
                        cached = null;
                    }
                    if (cached != null) {
                        if (!cached.pendingPresentation || !interactive || settings.getBoolean(
                                Config.KEY_SUMMARIZE_SCREEN_ON, Config.DEFAULT_SUMMARIZE_SCREEN_ON)) {
                            synchronized (lock) {
                                if (!isCurrentSummary(summary, revision)) continue;
                                setGroup(summary, batch.versionFingerprint, cached.summary);
                                if (cached.pendingPresentation) DiagnosticLog.i(TAG, "Applied group summary");
                                cached.pendingPresentation = false;
                            }
                        } else {
                            clearSummaryState(summary, revision, false, true);
                        }
                    } else {
                        clearSummaryState(summary, revision, true, !inFlight.contains(batch.id));
                    }
                } else {
                    if (summary != null) {
                        clearSummaryState(summary, revision, true, true);
                    }
                    for (Entry child : children) {
                        if (classifyEnabled && child.eligible
                                && (!child.title.isBlank() || !child.text.isBlank())
                                && (child.flags & GroupSummaryData.AI_FLAG) == 0
                                && !hasPriorityDecision(child)) {
                            batches.add(new Batch("s:" + child.sbn.getKey(), null,
                                    List.of(child), true));
                        }
                    }
                }
            }
            for (Map.Entry<String, Entry> summary : summaries.entrySet()) {
                if (!groups.containsKey(summary.getKey())) {
                    clearSummaryState(summary.getValue(), revision, true, true);
                }
            }
            Set<String> liveBatches = new HashSet<>();
            for (Batch batch : batches) liveBatches.add(batch.id);
            for (Map.Entry<String, List<Entry>> priority : priorityMembers.entrySet()) {
                String id = priority.getKey();
                String previousAttempt = attempted.get(id);
                CachedGroup cached = cachedGroups.get(id);
                if (priority.getValue().size() < 2 || (previousAttempt == null && cached == null)) continue;
                String fingerprint = groupFingerprint(priority.getValue());
                if (fingerprint.equals(previousAttempt)) liveBatches.add(id);
                if (cached != null && fingerprint.equals(cached.fingerprint)) liveGroups.add(id);
            }
            if (listRevision.get() != revision) return List.of();
            for (Entry entry : snapshot) {
                if (awaitingGroups.contains(entry.groupKey) && (entry.flags & Notification.FLAG_GROUP_SUMMARY) != 0) {
                    String id = entry.prioritySummary ? priorityBatchId(entry.sbn) : "g:" + entry.groupKey;
                    liveGroups.add(id);
                    liveBatches.add(id);
                }
            }
            cachedGroups.keySet().retainAll(liveGroups);
            attempted.keySet().retainAll(liveBatches);
            retriedTransientBatches.keySet().retainAll(liveBatches);
            return listRevision.get() == revision ? batches : List.of();
    }

    private void reconcileRecaps(List<Entry> snapshot, Bundle settings, long revision, boolean interactive)
            throws ReflectiveOperationException {
        boolean recapEnabled = settings.getBoolean(Config.KEY_NOTIFICATION_RECAP, Config.DEFAULT_NOTIFICATION_RECAP);
        boolean recapScreenOn = settings.getBoolean(Config.KEY_RECAP_SCREEN_ON, Config.DEFAULT_RECAP_SCREEN_ON);
        int recapMinLength = Config.sanitizeRecapMinLength(
                settings.getInt(Config.KEY_RECAP_MIN_LENGTH, Config.DEFAULT_RECAP_MIN_LENGTH));
        SummaryConfig currentConfig = recapEnabled && modelReady ? SummaryConfig.from(settings) : null;
        boolean allowNewRecap = !interactive || recapScreenOn;
        Entry requested = null;
        String body = "";
        long generation;
        int heldRecapCount = 0;
        synchronized (lock) {
            if (listRevision.get() != revision) return;
            boolean resetRecaps = clearTranslatedRecaps
                    || !java.util.Objects.equals(currentConfig, recapConfig);
            clearTranslatedRecaps = false;
            if (resetRecaps) {
                recapConfig = currentConfig;
                recapGeneration++;
                recapAttempts.clear();
                retriedTransientRecaps.clear();
            }
            recapAttempts.keySet().retainAll(recordsByKey.keySet());
            retriedTransientRecaps.keySet().retainAll(recordsByKey.keySet());
            Entry next = null;
            String nextBody = "";
            for (Entry entry : snapshot) {
                String key = entry.sbn.getKey();
                if (recordsByKey.get(key) != entry.record) continue;
                Notification notification = entry.sbn.getNotification();
                boolean baseEligible = currentConfig != null && entry.eligible && !(promotionEnabled && entry.promotion);
                String entryBody = NotificationRecap.body(notification);
                boolean qualifies = baseEligible && NotificationRecap.isLong(entryBody, recapMinLength);
                if (!qualifies) recapAttempts.remove(key);

                boolean isActiveInFlight = recapInFlight && key.equals(recapInFlightKey)
                        && entry.record == recapInFlightRecord;
                if (notification.extras != null) {
                    boolean changed = false;
                    if ((!qualifies || resetRecaps) && notification.extras.containsKey(NotificationRecap.EXTRA)) {
                        notification.extras.remove(NotificationRecap.EXTRA);
                        changed = true;
                    }
                    if ((!qualifies || resetRecaps || !isActiveInFlight)
                            && notification.extras.containsKey(NotificationRecap.EXTRA_IN_FLIGHT)) {
                        notification.extras.remove(NotificationRecap.EXTRA_IN_FLIGHT);
                        changed = true;
                    }
                    if (changed) {
                        PriorityNotification.notifyUpdated(listeners, notifyPosted, entry.record, entry.sbn);
                    }
                }
                if (qualifies && !betaIdleKeywordHit(entry.title, entry.text)
                        && betaIdleHolds(false)
                        // Held recaps count as single notification entries: reaching the
                        // backlog threshold releases them instead of waiting any longer.
                        && heldRecapCount + betaIdlePendingItems < effectiveBetaIdleMaxBacklog()) {
                    heldRecapCount++;
                    continue;
                }
                if (!qualifies || !allowNewRecap || recapInFlight || !entry.visible
                        || recapAttempts.get(key) == entry.record
                        || (next != null && next.sbn.getPostTime() > entry.sbn.getPostTime())) continue;
                next = entry;
                nextBody = entryBody;
            }
            if (next == null) {
                noteBetaIdlePendingRecap(heldRecapCount);
                return;
            }
            noteBetaIdlePendingRecap(heldRecapCount);
            requested = next;
            body = nextBody;
            generation = recapGeneration;
            String reqKey = requested.sbn.getKey();
            recapInFlight = true;
            recapInFlightKey = reqKey;
            recapInFlightRecord = requested.record;
            recapAttempts.put(reqKey, requested.record);
            Notification reqNotif = requested.sbn.getNotification();
            if (reqNotif.extras != null) {
                reqNotif.extras.putString(NotificationRecap.EXTRA_IN_FLIGHT, NotificationRecap.bodyFingerprint(body));
                PriorityNotification.notifyUpdated(listeners, notifyPosted, requested.record, requested.sbn);
            }
        }
        Entry target = requested;
        String targetBody = body;
        int targetMinLength = recapMinLength;
        long targetGeneration = generation;
        submitWork(() -> {
            String recap = "";
            boolean transientFailure = false;
            try {
                Bundle input = new Bundle();
                input.putString(NotificationRecap.TITLE, LlmEngine.clip(target.title, 120));
                input.putString(NotificationRecap.BODY, LlmEngine.clip(targetBody, NotificationRecap.MAX_INPUT_LENGTH));
                input.putInt(NotificationRecap.MIN_LENGTH, targetMinLength);
                Bundle reply = ModuleMain.callProvider(context, NotificationRecap.METHOD, input);
                transientFailure = (reply == null);
                recap = reply != null && "0".equals(reply.getString("status"))
                        ? reply.getString(NotificationRecap.EXTRA, "") : "";
            } catch (Throwable t) {
                transientFailure = true;
                DiagnosticLog.e(TAG, "Recap request failed", t);
            } finally {
                String finalRecap = recap;
                boolean finalTransient = transientFailure;
                postResult(() -> finishRecap(target, targetBody, targetGeneration, finalRecap, finalTransient));
            }
        });
    }

    private void finishRecap(Entry requested, String body, long generation, String recap,
            boolean transientFailure) {
        recapInFlight = false;
        recapInFlightKey = null;
        recapInFlightRecord = null;
        try {
            Bundle currentSettings = settings();
            boolean canApply = !recap.isBlank()
                    && generation == recapGeneration
                    && currentSettings.getBoolean(Config.KEY_NOTIFICATION_RECAP, Config.DEFAULT_NOTIFICATION_RECAP)
                    && currentSettings.getBoolean(Config.KEY_MODEL_READY)
                    && java.util.Objects.equals(recapConfig, SummaryConfig.from(currentSettings));
            int currentMinLength = Config.sanitizeRecapMinLength(
                    currentSettings.getInt(Config.KEY_RECAP_MIN_LENGTH, Config.DEFAULT_RECAP_MIN_LENGTH));
            synchronized (lock) {
                String key = requested.sbn.getKey();
                if (recordsByKey.get(key) != requested.record) return;
                StatusBarNotification sbn = (StatusBarNotification) getSbn.invoke(requested.record);
                Notification notification = sbn.getNotification();
                boolean changed = false;
                if (notification.extras != null && notification.extras.containsKey(NotificationRecap.EXTRA_IN_FLIGHT)) {
                    notification.extras.remove(NotificationRecap.EXTRA_IN_FLIGHT);
                    changed = true;
                }
                String latestBody = NotificationRecap.body(notification);
                if (!body.equals(latestBody)
                        || !requested.title.equals(GroupSummaryData.title(notification))) {
                    recapAttempts.remove(key, requested.record);
                    retriedTransientRecaps.remove(key, requested.record);
                } else if (!NotificationRecap.isLong(latestBody, currentMinLength)) {
                    recapAttempts.remove(key, requested.record);
                    retriedTransientRecaps.remove(key, requested.record);
                } else if (canApply && PriorityNotification.isEligible(notification)
                        && !(promotionEnabled && PromotionNotification.isMarked(sbn))
                        && notification.extras != null) {
                    retriedTransientRecaps.remove(key);
                    notification.extras.putString(NotificationRecap.EXTRA, recap);
                    changed = true;
                } else if (transientFailure && retriedTransientRecaps.get(key) != requested.record) {
                    retriedTransientRecaps.put(key, requested.record);
                    Object expectedRecord = requested.record;
                    scheduleTransientRetry(() -> {
                        synchronized (lock) {
                            recapAttempts.remove(key, expectedRecord);
                        }
                    });
                }
                if (changed) {
                    PriorityNotification.notifyUpdated(listeners, notifyPosted, requested.record, sbn);
                }
            }
        } catch (Exception exception) {
            DiagnosticLog.w(TAG, "Failed to apply notification recap", exception);
        } finally {
            scheduler.refresh();
        }
    }

    private boolean isCurrentSummary(Entry summary, long revision) {
        return listRevision.get() == revision && recordsByKey.get(summary.sbn.getKey()) == summary.record;
    }

    private void clearSummaryState(Entry summary, long revision, boolean clearText, boolean clearIndicator)
            throws Exception {
        synchronized (lock) {
            if (!isCurrentSummary(summary, revision)) return;
            if (clearText) clearGroup(summary);
            if (clearIndicator) clearSummarizing(summary);
        }
    }

    private static final java.util.Map<String, Integer> COLLECT_LOG_COUNT = new java.util.concurrent.ConcurrentHashMap<>();

    /** One compact line per distinct grouping shape so field logs explain why no batch was built. */
    private void logCollectState(int records, int groups, int summaries, int awaiting, boolean ready,
            boolean enabled, boolean classify) {
        String shape = records + "/" + groups + "/" + summaries + "/" + awaiting + "/" + ready + enabled + classify;
        int seen = COLLECT_LOG_COUNT.merge(shape, 1, Integer::sum);
        if (seen > 3) return;
        DiagnosticLog.i(TAG, "Group collect[" + seen + "]: records=" + records + " groups=" + groups
                + " summaryRows=" + summaries + " awaiting=" + awaiting + " ready=" + ready
                + " enabled=" + enabled + " classify=" + classify);
    }

    private static String priorityBatchId(StatusBarNotification sbn) {
        return "vip:" + PriorityNotification.groupKey(sbn);
    }

    private static String groupFingerprint(List<Entry> children) {
        ArrayList<String> items = new ArrayList<>(children.size());
        for (Entry child : children) items.add(child.classificationToken);
        return GroupSummaryData.groupFingerprint(items, children.get(0).sbn);
    }

    private static String groupVersionFingerprint(List<Entry> children) {
        ArrayList<String> items = new ArrayList<>(children.size());
        for (Entry child : children) items.add(GroupSummaryData.versionPart(child.sbn));
        return GroupSummaryData.groupFingerprint(items, children.get(0).sbn);
    }

    private int unsent(Batch batch) {
        if (inFlight.contains(batch.id) || batch.fingerprint.equals(attempted.get(batch.id))) return 0;
        if (batch.summary != null && batch.toClassify.isEmpty() && cachedGroups.containsKey(batch.id)) return 0;
        if (!classificationInFlight.isEmpty()) {
            for (Entry entry : batch.toClassify) {
                if (classificationInFlight.contains(entry.classificationToken)) return 0;
            }
        }
        if (batch.summary != null) {
            return batch.children.size();
        }
        int count = 0;
        for (Entry child : batch.children) {
            if (!child.fingerprint.equals(submittedItems.get(child.sbn.getKey()))) count++;
        }
        return count;
    }

    private boolean betaIdleActive() {
        return betaIdleEnabled && betaIdleLearned
                && betaIdleWindowStart >= 0 && betaIdleWindowHours > 0;
    }

    private boolean betaIdleWindowOpen() {
        return betaIdleActive() && IdleSchedule.inWindow(betaIdleWindowStart,
                betaIdleWindowHours, ZonedDateTime.now().getHour());
    }

    private int effectiveBetaIdleMaxWaitHours() {
        int hours = betaIdleMaxWaitHours > 0 ? betaIdleMaxWaitHours : betaIdleAutoWaitHours;
        return Math.max(1, hours);
    }

    private int effectiveBetaIdleMaxBacklog() {
        return betaIdleMaxBacklog > 0 ? betaIdleMaxBacklog : betaIdleAutoMaxBacklog;
    }

    private boolean betaIdleHolds(boolean classifyPhase) {
        if (!betaIdleActive()) return false;
        if (classifyPhase && !betaIdleClassify) return false;
        if (betaIdleWindowOpen()) return false;
        if (betaIdlePendingSince >= 0) {
            long elapsed = SystemClock.elapsedRealtime() - betaIdlePendingSince;
            if (elapsed >= effectiveBetaIdleMaxWaitHours() * 3_600_000L) return false;
            if (betaIdlePendingTotal() >= effectiveBetaIdleMaxBacklog()) return false;
        }
        return true;
    }

    private boolean betaIdleKeywordHit(String title, String text) {
        return betaIdleKeywordsEnabled && !betaIdleKeywords.isEmpty()
                && IdleSchedule.matchesKeyword(title, text, betaIdleKeywords);
    }

    private boolean betaIdleKeywordHit(Batch batch) {
        if (!betaIdleKeywordsEnabled || betaIdleKeywords.isEmpty()) return false;
        for (Entry child : batch.children) {
            if (IdleSchedule.matchesKeyword(child.title, child.text, betaIdleKeywords)) return true;
        }
        return false;
    }

    private boolean betaIdleShouldDeferSummary(Batch batch) {
        if (batch == null || batch.summary == null || batch.priorityGroup) return false;
        if (betaIdleKeywordHit(batch)) return false;
        if (!betaIdleHolds(false)) return false;
        int eligible = betaIdleEligibleItemCount(batch);
        // Items arriving in one batch count too: reaching threshold releases it immediately.
        return eligible <= 0 || betaIdlePendingTotal() + eligible < effectiveBetaIdleMaxBacklog();
    }

    /**
     * The entries of a batch that take part in the idle pipeline. Promotions are excluded item by
     * item, so a mixed batch keeps its regular notifications in the idle flow while the
     * promotions are processed right away.
     */
    private List<Entry> betaIdleEntries(List<Entry> entries) {
        if (entries == null || entries.isEmpty()) return List.of();
        if (!promotionEnabled) return entries;
        ArrayList<Entry> out = new ArrayList<>(entries.size());
        for (Entry entry : entries) {
            // The live mark decides: the cached entry flag can be one cycle behind.
            if (PromotionNotification.isMarked(entry.sbn)) continue;
            out.add(entry);
        }
        // A batch made only of promotions keeps its own entries: they are summarized separately.
        return out.isEmpty() ? entries : out;
    }

    private int betaIdleEligibleItemCount(Batch batch) {
        if (batch == null || batch.children == null) return 0;
        int count = 0;
        for (Entry child : batch.children) {
            if (promotionEnabled && PromotionNotification.isMarked(child.sbn)) continue;
            count++;
        }
        return count;
    }

    /** Notification entries waiting for the idle pipeline, summaries plus recaps. */
    private int betaIdlePendingTotal() {
        return betaIdlePendingItems + betaIdlePendingRecapItems;
    }

    /**
     * Records how many notification entries are held this cycle. The value replaces the previous
     * one so the same entries are not counted twice, while entries held over several cycles stay
     * counted until they are dispatched.
     */
    private void noteBetaIdlePending(int items) {
        if (!betaIdleActive()) return;
        betaIdlePendingItems = Math.max(0, items);
        updateBetaIdlePendingClock();
        scheduleBetaIdleWake();
    }

    /** Same as {@link #noteBetaIdlePending(int)} for the notification recap queue. */
    private void noteBetaIdlePendingRecap(int items) {
        if (!betaIdleActive()) return;
        betaIdlePendingRecapItems = Math.max(0, items);
        updateBetaIdlePendingClock();
        scheduleBetaIdleWake();
    }

    /** The max-wait clock runs while any notification is held, whichever queue holds it. */
    private void updateBetaIdlePendingClock() {
        if (betaIdlePendingTotal() > 0) {
            if (betaIdlePendingSince < 0) betaIdlePendingSince = SystemClock.elapsedRealtime();
        } else {
            betaIdlePendingSince = -1L;
        }
    }

    private void scheduleBetaIdleWake() {
        if (!betaIdleActive()) return;
        handler.removeCallbacks(betaIdleWake);
        if (betaIdlePendingTotal() <= 0) return;
        if (betaIdlePendingTotal() >= effectiveBetaIdleMaxBacklog()) {
            // Threshold reached: wake immediately instead of waiting for max wait / quiet window.
            handler.post(betaIdleWake);
            return;
        }
        long elapsed = betaIdlePendingSince >= 0
                ? Math.max(0L, SystemClock.elapsedRealtime() - betaIdlePendingSince) : 0L;
        long deadlineDelay = Math.max(1_000L,
                effectiveBetaIdleMaxWaitHours() * 3_600_000L - elapsed);
        long windowDelay = IdleSchedule.millisUntilWindowStart(betaIdleWindowStart,
                betaIdleWindowHours, ZonedDateTime.now());
        handler.postDelayed(betaIdleWake, Math.max(1_000L, Math.min(deadlineDelay, windowDelay)));
    }

    private void clearBetaIdlePending() {
        if (betaIdlePendingSince < 0 && betaIdlePendingItems == 0
                && betaIdlePendingRecapItems == 0) return;
        betaIdlePendingSince = -1L;
        betaIdlePendingItems = 0;
        betaIdlePendingRecapItems = 0;
        handler.removeCallbacks(betaIdleWake);
    }

    private void refreshBetaIdleState(Bundle settings) {
        if (settings == null) settings = new Bundle();
        boolean enabled = settings.getBoolean(Config.KEY_BETA_IDLE_ENABLED,
                Config.DEFAULT_BETA_IDLE_ENABLED);
        boolean learned = settings.getBoolean(Config.KEY_BETA_IDLE_LEARNED, false);
        int start = settings.getInt(Config.KEY_BETA_IDLE_WINDOW_START, -1);
        int hours = settings.getInt(Config.KEY_BETA_IDLE_WINDOW_HOURS, 0);
        betaIdleEnabled = enabled;
        betaIdleLearned = learned;
        betaIdleClassify = settings.getBoolean(Config.KEY_BETA_IDLE_CLASSIFY,
                Config.DEFAULT_BETA_IDLE_CLASSIFY);
        betaIdleKeywordsEnabled = settings.getBoolean(Config.KEY_BETA_IDLE_KEYWORDS_ENABLED,
                Config.DEFAULT_BETA_IDLE_KEYWORDS_ENABLED);
        betaIdleKeywords = IdleSchedule.parseKeywords(
                settings.getString(Config.KEY_BETA_IDLE_KEYWORDS, ""));
        betaIdleWindowStart = start;
        betaIdleWindowHours = hours;
        betaIdleMaxWaitHours = IdleSchedule.sanitizeMaxWaitHours(settings.getInt(
                Config.KEY_BETA_IDLE_MAX_WAIT_HOURS, Config.DEFAULT_BETA_IDLE_MAX_WAIT_HOURS));
        betaIdleMaxBacklog = IdleSchedule.sanitizeMaxBacklog(settings.getInt(
                Config.KEY_BETA_IDLE_MAX_BACKLOG, Config.DEFAULT_BETA_IDLE_MAX_BACKLOG));
        betaIdleAutoWaitHours = settings.getInt(Config.KEY_BETA_IDLE_EFFECTIVE_WAIT,
                IdleSchedule.autoMaxWaitHours(hours));
        betaIdleAutoMaxBacklog = Math.max(1, settings.getInt(Config.KEY_BETA_IDLE_EFFECTIVE_BACKLOG,
                IdleSchedule.DEFAULT_ADAPTIVE_BACKLOG));
        if (!betaIdleActive()) {
            betaIdleFailureStreak = 0;
            clearBetaIdlePending();
        }
    }

    private void recordBetaIdleActivity(List<Entry> snapshot) {
        if (!betaIdleEnabled || snapshot == null) return;
        int hour = LocalDateTime.now().getHour();
        HashSet<String> current = new HashSet<>();
        for (Entry entry : snapshot) {
            String key = entry.sbn.getKey();
            current.add(key);
            if (!betaIdleSeenKeys.add(key)) continue;
            // The live mark decides: the cached entry flag can be one cycle behind.
            boolean promotion = promotionEnabled && PromotionNotification.isMarked(entry.sbn);
            if (betaIdlePendingActivity[hour] < 1000) betaIdlePendingActivity[hour]++;
            if (promotion) {
                if (betaIdlePendingPromotionActivity[hour] < 1000) {
                    betaIdlePendingPromotionActivity[hour]++;
                }
            } else if (betaIdlePendingMessageActivity[hour] < 1000) {
                betaIdlePendingMessageActivity[hour]++;
            }
        }
        betaIdleSeenKeys.retainAll(current);
        long now = SystemClock.elapsedRealtime();
        if (betaIdleLastFlushMs == 0L) betaIdleLastFlushMs = now;
        if (now - betaIdleLastFlushMs >= 600_000L) flushBetaIdleActivity();
        DiagnosticLog.d(TAG, "beta idle activity hour=" + hour + " pending="
                + betaIdlePendingActivity[hour] + " messages="
                + betaIdlePendingMessageActivity[hour] + " promotions="
                + betaIdlePendingPromotionActivity[hour] + " enabled=" + betaIdleEnabled);
    }

    private void flushBetaIdleActivity() {
        if (!betaIdleEnabled) return;
        int[] counts = betaIdlePendingActivity.clone();
        // Message volume excludes promotions, so the adaptive threshold measures real traffic.
        int[] messageCounts = betaIdlePendingMessageActivity.clone();
        int[] promotionCounts = betaIdlePendingPromotionActivity.clone();
        int promotionTotal = IdleSchedule.sumCounts(promotionCounts);
        betaIdleLastFlushMs = SystemClock.elapsedRealtime();
        if (IdleSchedule.sumCounts(counts) <= 0) return;
        Arrays.fill(betaIdlePendingActivity, 0);
        Arrays.fill(betaIdlePendingMessageActivity, 0);
        Arrays.fill(betaIdlePendingPromotionActivity, 0);
        final int finalPromotionTotal = promotionTotal;
        submitWork(() -> {
            try {
                Bundle input = new Bundle();
                input.putIntArray("counts", counts);
                input.putIntArray("message_counts", messageCounts);
                input.putIntArray("promotion_counts", promotionCounts);
                input.putInt("promotion_count", finalPromotionTotal);
                ModuleMain.callProvider(context, Config.METHOD_REPORT_IDLE_ACTIVITY, input);
            } catch (Throwable t) {
                DiagnosticLog.w(TAG, "Could not report idle activity", t);
            }
        });
    }

    private void tripBetaIdle(String reason) {
        if (!betaIdleEnabled) return;
        betaIdleEnabled = false;
        betaIdleClassify = false;
        betaIdleFailureStreak = 0;
        clearBetaIdlePending();
        // Drop the unreported activity so a later restart does not flush stale counts.
        Arrays.fill(betaIdlePendingActivity, 0);
        Arrays.fill(betaIdlePendingMessageActivity, 0);
        Arrays.fill(betaIdlePendingPromotionActivity, 0);
        DiagnosticLog.w(TAG, "Idle batching circuit breaker tripped (" + reason
                + "); falling back to real-time scheduling");
        submitWork(() -> {
            Bundle input = new Bundle();
            input.putString("reason", reason);
            ModuleMain.callProvider(context, Config.METHOD_BETA_IDLE_TRIP, input);
        });
    }

    private boolean isOwnNotification(StatusBarNotification sbn) {
        if (sbn == null) return false;
        if (Config.MODULE_PACKAGE.equals(sbn.getPackageName())) return true;
        Notification notification = sbn.getNotification();
        return notification != null && notification.extras != null
                && notification.extras.getBoolean(NotificationEffect.EXTRA_DIGEST, false);
    }

    private static String listAt(ArrayList<String> list, int index) {
        return list != null && index >= 0 && index < list.size() ? list.get(index) : null;
    }

    /**
     * Writes the model-chosen effect onto the notification so SystemUI's card renderer can play
     * it once. Only active while the AI adaptive glow switch is on.
     */
    private boolean applyEffectExtras(StatusBarNotification sbn, String modelFx, String modelGlow,
            boolean important, boolean promotion) {
        Bundle current = settings();
        boolean adaptive = current == null || current.getBoolean(
                Config.KEY_AI_GLOW_ENABLED, Config.DEFAULT_AI_GLOW_ENABLED);
        if (!adaptive || sbn == null) return false;
        Notification notification = sbn.getNotification();
        if (notification.extras == null) notification.extras = new Bundle();
        Bundle extras = notification.extras;
        NotificationEffect.Spec spec = NotificationEffect.resolve(sbn.getKey(), sbn.getPostTime(),
                modelFx, modelGlow, important, promotion, false);
        String nextFx = spec.fx();
        String nextGlow = NotificationEffect.encodeGlow(spec.palette(), spec.lights());
        DiagnosticLog.d(TAG, "effect extras fx=" + nextFx + " palette=" + spec.palette()
                + " lights=" + spec.lights() + " important=" + important
                + " promotion=" + promotion + " modelFx=" + modelFx + " modelGlow=" + modelGlow);
        String previousFx = extras.getString(NotificationEffect.EXTRA_FX);
        String previousGlow = extras.getString(NotificationEffect.EXTRA_GLOW);
        if (!NotificationEffect.effectChanged(previousFx, previousGlow, nextFx, nextGlow)) {
            return false;
        }
        long now = SystemClock.elapsedRealtime();
        extras.putString(NotificationEffect.EXTRA_FX, nextFx);
        extras.putString(NotificationEffect.EXTRA_GLOW, nextGlow);
        extras.putLong(NotificationEffect.EXTRA_FX_ID, now);
        extras.putLong(NotificationEffect.EXTRA_FX_AT, now);
        return true;
    }

    private void refreshDigestState(Bundle settings) {
        if (settings == null) settings = new Bundle();
        boolean enabled = settings.getBoolean(Config.KEY_DIGEST_ENABLED, Config.DEFAULT_DIGEST_ENABLED);
        boolean includePromotions = settings.getBoolean(Config.KEY_DIGEST_INCLUDE_PROMOTIONS,
                Config.DEFAULT_DIGEST_INCLUDE_PROMOTIONS);
        List<Integer> times = DigestSchedule.parseTimes(settings.getString(
                Config.KEY_DIGEST_TIMES, Config.DEFAULT_DIGEST_TIMES));
        boolean timesChanged = !times.equals(digestTimes);
        boolean wasEnabled = digestEnabled;
        digestEnabled = enabled;
        digestIncludePromotions = includePromotions;
        digestTimes = times;
        if (!enabled) {
            digestScheduler.cancel();
            digestItems.clear();
        } else if (times.isEmpty()) {
            // Manual-only mode: stop the timer but keep the in-memory cache accumulating.
            digestScheduler.cancel();
        } else if (!wasEnabled || timesChanged) {
            scheduleNextDigest();
        }
        DiagnosticLog.d(TAG, "digest config enabled=" + enabled + " times=" + times
                + " includePromotions=" + includePromotions + " cached=" + digestItems.size());
    }

    private void scheduleNextDigest() {
        if (!digestEnabled || digestTimes.isEmpty()) return;
        long next = DigestSchedule.nextTriggerAt(digestTimes, System.currentTimeMillis());
        digestScheduler.schedule(next);
    }

    private void onDigestAlarm() {
        if (disposed || !digestEnabled) return;
        triggerDigestNow("alarm");
        scheduleNextDigest();
        scheduler.refresh();
    }

    private void captureDigestItems(List<Entry> snapshot) {
        if (!digestEnabled || snapshot == null) return;
        Set<String> liveKeys = new HashSet<>();
        for (Entry entry : snapshot) {
            StatusBarNotification sbn = entry.sbn;
            if (isOwnNotification(sbn)) continue;
            Notification notification = sbn.getNotification();
            if ((notification.flags & Notification.FLAG_GROUP_SUMMARY) != 0) continue;
            if ((notification.flags & (Notification.FLAG_ONGOING_EVENT
                    | Notification.FLAG_FOREGROUND_SERVICE)) != 0) continue;
            String title = entry.title == null ? "" : entry.title;
            String text = entry.text == null ? "" : entry.text;
            if (title.isBlank() && text.isBlank()) continue;
            boolean important = PriorityNotification.isMarked(sbn);
            boolean promotion = promotionEnabled && PromotionNotification.isMarked(sbn);
            if (promotion && !digestIncludePromotions) continue;
            liveKeys.add(sbn.getKey());
            String key = sbn.getKey();
            String packageName = sbn.getPackageName();
            long postTime = sbn.getPostTime();
            DigestItem existing = digestItems.get(key);
            if (existing != null && existing.postTime == postTime
                    && existing.title.equals(title) && existing.text.equals(text)
                    && existing.important == important && existing.promotion == promotion) continue;
            String label;
            if (appLabelCache.containsKey(packageName)) {
                label = appLabelCache.get(packageName);
            } else {
                label = appLabel(packageName);
                appLabelCache.put(packageName, label);
            }
            digestItems.remove(key);
            digestItems.put(key, new DigestItem(key, packageName, label, title, text,
                    postTime, important, promotion));
            DiagnosticLog.d(TAG, "digest cache add package=" + packageName
                    + " important=" + important + " promotion=" + promotion
                    + " cached=" + digestItems.size());
            while (digestItems.size() > DIGEST_MAX_CACHE) {
                var iterator = digestItems.entrySet().iterator();
                if (!iterator.hasNext()) break;
                iterator.next();
                iterator.remove();
            }
        }
        int before = digestItems.size();
        digestItems.keySet().retainAll(liveKeys);
        if (before != digestItems.size()) {
            DiagnosticLog.d(TAG, "digest cache pruned cleared=" + (before - digestItems.size())
                    + " cached=" + digestItems.size());
        }
    }

    private void triggerDigestNow(String source) {
        if (disposed || !digestEnabled || digestInFlight) {
            DiagnosticLog.d(TAG, "Digest ignored source=" + source + " disposed=" + disposed
                    + " enabled=" + digestEnabled + " inFlight=" + digestInFlight);
            return;
        }
        try {
            collect(settings());
        } catch (Exception e) {
            DiagnosticLog.w(TAG, "Digest collection failed", e);
        }
        DiagnosticLog.d(TAG, "Digest trigger source=" + source + " cached=" + digestItems.size());
        if (digestItems.isEmpty()) {
            DiagnosticLog.i(TAG, "Digest skipped: no cached notifications");
            return;
        }
        List<DigestItem> all = new ArrayList<>(digestItems.values());
        all.sort(java.util.Comparator.comparingLong(item -> item.postTime));
        if (all.size() > DIGEST_MAX_ITEMS) {
            all = new ArrayList<>(all.subList(all.size() - DIGEST_MAX_ITEMS, all.size()));
        }
        final List<DigestItem> included = new ArrayList<>(all);
        ArrayList<String> lines = new ArrayList<>(included.size());
        for (DigestItem item : included) {
            String label = item.appLabel.isEmpty() ? item.packageName : item.appLabel;
            lines.add(label + " | " + item.title + " | " + LlmEngine.clip(item.text, DIGEST_TEXT_CLIP));
        }
        digestInFlight = true;
        submitWork(() -> {
            Bundle reply = null;
            boolean posted = false;
            String failure = "";
            try {
                Bundle input = new Bundle();
                input.putStringArrayList("items", lines);
                input.putInt("totalCount", included.size());
                reply = ModuleMain.callProvider(context, Config.METHOD_SUMMARIZE_DIGEST, input);
                if (reply != null && "0".equals(reply.getString("status"))) {
                    String body = reply.getString("digest_body", "");
                    DiagnosticLog.d(TAG, "digest generated items=" + included.size()
                            + " titleLen=" + reply.getString("digest_title", "").length()
                            + " bodyLen=" + body.length()
                            + " fx=" + reply.getString("digest_fx", "")
                            + " glow=" + reply.getString("digest_glow", ""));
                    if (!body.isBlank()) {
                        Bundle post = new Bundle();
                        post.putString("title", reply.getString("digest_title", ""));
                        post.putString("body", body);
                        post.putString("fx", reply.getString("digest_fx", NotificationEffect.FX_DIGEST));
                        post.putString("glow", reply.getString("digest_glow", ""));
                        post.putInt("count", included.size());
                        Bundle postReply = ModuleMain.callProvider(context,
                                Config.METHOD_POST_DIGEST, post);
                        posted = postReply != null && "0".equals(postReply.getString("status"));
                        if (!posted) {
                            failure = postReply == null ? "post reply null"
                                    : "post status=" + postReply.getString("status")
                                    + " reason=" + postReply.getString("reason", "");
                        }
                    } else {
                        failure = "empty digest body";
                    }
                } else {
                    failure = reply == null ? "summarize reply null"
                            : "summarize status=" + reply.getString("status")
                            + " reason=" + reply.getString("reason", "");
                }
            } catch (Throwable t) {
                failure = "exception " + t;
                DiagnosticLog.e(TAG, "Digest generation failed", t);
            }
            final boolean finalPosted = posted;
            final String finalFailure = failure;
            postResult(() -> {
                digestInFlight = false;
                if (finalPosted) {
                    for (DigestItem item : included) digestItems.remove(item.key, item);
                    DiagnosticLog.i(TAG, "Digest posted: " + included.size() + " notification(s)");
                } else {
                    DiagnosticLog.w(TAG, "Digest was not posted (" + finalFailure
                            + "); cached items kept for the next run");
                }
            });
        });
    }

    private Runnable prepareDispatch(int threshold) {
        try {
            Bundle settings = settings();
            List<Batch> batches = collect(settings);
            boolean windowOpen = betaIdleWindowOpen();
            boolean summaryHold = betaIdleActive() && !windowOpen;
            boolean classifyHold = summaryHold && betaIdleClassify
                    && !(reduceController != null && reduceController.hasPendingNotifications());
            List<Batch> dispatchable = new ArrayList<>();
            List<Batch> heldBatches = new ArrayList<>();
            int count = 0;
            int held = 0;
            for (Batch batch : batches) {
                int pending = unsent(batch);
                if (pending == 0) continue;
                boolean promotionBatch = promotionEnabled && !batch.children.isEmpty()
                        && batch.children.stream().allMatch(
                                child -> PromotionNotification.isMarked(child.sbn));
                if (promotionBatch) {
                    // Promotion notifications are not delayed, counted or batched.
                    dispatchable.add(batch);
                    count += pending;
                    continue;
                }
                boolean hit = summaryHold && betaIdleKeywordHit(batch);
                boolean summaryNeeded = batch.summary != null && !cachedGroups.containsKey(batch.id);
                // Only the promotion items are excluded; regular notifications in a mixed batch
                // still take part in the idle pipeline.
                boolean eligibleForIdle = !batch.priorityGroup && !hit;
                int eligibleItems = eligibleForIdle ? betaIdleEligibleItemCount(batch) : 0;
                boolean holdingClassify = classifyHold && eligibleForIdle
                        && !batch.toClassify.isEmpty();
                boolean holdingSummaryOnly = !holdingClassify && summaryHold && eligibleForIdle
                        && summaryNeeded && batch.toClassify.isEmpty();
                if (holdingClassify || holdingSummaryOnly) {
                    // Held for the quiet window; counted as single notification entries.
                    heldBatches.add(batch);
                    held += eligibleItems;
                    continue;
                }
                if (summaryHold && eligibleForIdle && summaryNeeded) {
                    // Classification runs now; request() defers only the summary call until the
                    // backlog threshold, max wait or quiet window releases the batch.
                    heldBatches.add(batch);
                    held += eligibleItems;
                    dispatchable.add(batch);
                    count += pending;
                    continue;
                }
                dispatchable.add(batch);
                count += pending;
            }
            // Threshold reached: release every held batch now instead of waiting for the
            // maximum wait or the quiet window.
            boolean forceFlush = held + betaIdlePendingRecapItems >= effectiveBetaIdleMaxBacklog();
            if (forceFlush) {
                for (Batch batch : heldBatches) {
                    if (!dispatchable.contains(batch)) {
                        dispatchable.add(batch);
                        count += unsent(batch);
                    }
                }
            }
            // A forced flush releases the held entries now, so the pending count starts over.
            noteBetaIdlePending(forceFlush ? 0 : held);
            if (count >= threshold) {
                List<Batch> snapshot = new ArrayList<>(dispatchable);
                return () -> dispatch(snapshot, forceFlush);
            }
        } catch (Exception e) {
            DiagnosticLog.e(TAG, "Failed to collect active notifications", e);
        }
        return null;
    }

    /**
     * Dispatches the planned batches. A forced flush (backlog threshold reached) never defers the
     * summary call again, so the held notifications are summarized right away.
     */
    private void dispatch(List<Batch> batches, boolean forceFlush) {
        try {
            for (Batch batch : batches) {
                if (disposed) return;
                if (unsent(batch) == 0) continue;
                attempted.put(batch.id, batch.fingerprint);
                inFlight.add(batch.id);
                // Only items actually queued for classification count as submitted; older group children keep their fallback batches.
                for (Entry entry : batch.toClassify) {
                    submittedItems.put(entry.sbn.getKey(), entry.fingerprint);
                    classificationInFlight.add(entry.classificationToken);
                }
                boolean needsSummary = batch.summary != null && !cachedGroups.containsKey(batch.id);
                boolean deferSummary = needsSummary && !forceFlush && betaIdleShouldDeferSummary(batch);
                long generation = summaryGeneration;
                submitWork(() -> request(batch, needsSummary, deferSummary, generation));
            }
        } catch (Exception e) {
            DiagnosticLog.e(TAG, "Failed to dispatch summaries", e);
        }
    }

    private boolean isClassifyEnabled(Bundle settings) {
        boolean reduceActive = reduceController != null && reduceController.isActive();
        return (priorityEnabled || reduceActive) && settings != null && classificationReady
                && settings.getBoolean(Config.KEY_CLASSIFY_ENABLED, DEFAULT_CLASSIFY_ENABLED);
    }

    private void clearPromotions() {
        synchronized (lock) {
            try {
                for (Object record : (List<?>) records.get(service)) {
                    try {
                        StatusBarNotification item = (StatusBarNotification) getSbn.invoke(record);
                        updatePromotion(record, item, false);
                    } catch (ReflectiveOperationException | RuntimeException error) {
                        DiagnosticLog.w(TAG, "Could not restore promotion notification", error);
                    }
                }
            } catch (ReflectiveOperationException error) {
                DiagnosticLog.w(TAG, "Could not restore promotion notifications", error);
            }
        }
    }

    private void updatePromotion(Object record, StatusBarNotification item, boolean promotion)
            throws ReflectiveOperationException {
        if (PromotionNotification.setMarked(item, promotion)) {
            PriorityNotification.notifyUpdated(listeners, notifyPosted, record, item);
        }
    }

    private void dispatchPendingClassifications() {
        if (disposed || !configReady || reduceController == null || !reduceController.hasPendingNotifications()) return;
        ArrayList<Entry> pendingEntries = new ArrayList<>();
        ArrayList<Entry> snapshot = new ArrayList<>();
        synchronized (lock) {
            try {
                for (String key : reduceController.pendingKeys()) {
                    Object record = recordsByKey.get(key);
                    if (record == null) continue;
                    StatusBarNotification sbn = (StatusBarNotification) getSbn.invoke(record);
                    if (isSummaryProbe(sbn)) {
                        reduceController.onClassifiedLocked(key, GroupSummaryData.itemFingerprint(sbn),
                                false, false, record, sbn);
                        continue;
                    }
                    snapshot.add(entryFor(record, sbn, isPriorityEligible(sbn, settings())));
                }
            } catch (Exception e) {
                DiagnosticLog.e(TAG, "Failed to scan pending Reduce Interruptions notifications", e);
            }
        }
        try {
            for (Entry entry : snapshot) {
                entry.prepareFingerprint();
                synchronized (lock) {
                    if (recordsByKey.get(entry.sbn.getKey()) == entry.record) collectPending(entry, true, pendingEntries);
                }
            }
        } finally {
            submitPending(pendingEntries);
        }
    }

    private void collectPending(Entry entry, boolean reducePending, List<Entry> pendingEntries) {
        StatusBarNotification sbn = entry.sbn;
        Notification notification = sbn.getNotification();
        if ((notification.flags & Notification.FLAG_GROUP_SUMMARY) != 0) return;
        String key = sbn.getKey();
        boolean reduce = reducePending && reduceController.isPending(key, entry.fingerprint);
        boolean checkPromotion = promotionEnabled && classificationReady
                && PromotionNotification.isCandidate(notification)
                && !java.util.Objects.equals(promotionAttempts.get(key), sbn.getPostTime());
        if (!reduce && !checkPromotion) return;
        if (!classificationReady || (entry.title.isBlank() && entry.text.isBlank())) {
            if (reduce) reduceController.onClassifiedLocked(key, entry.fingerprint, false, false, entry.record, sbn);
            return;
        }
        PriorityDecision cached = priorityDecisions.get(key);
        // Read the live mark: the cached entry flag can be one collection cycle behind.
        boolean promotionCandidate = promotionEnabled && PromotionNotification.isMarked(sbn);
        if (!promotionCandidate && !betaIdleKeywordHit(entry.title, entry.text) && !reduce
                && betaIdleHolds(true)) {
            // Classification is deferred; the entry is counted with the held batch in
            // prepareDispatch so the same notification is never counted twice.
            scheduleBetaIdleWake();
            return;
        }
        if (cached != null && cached.matches(entry.fingerprint, notification.getChannelId())) {
            if (checkPromotion) {
                try {
                    updatePromotion(entry.record, sbn, cached.promotion());
                    promotionAttempts.put(key, sbn.getPostTime());
                } catch (ReflectiveOperationException error) {
                    DiagnosticLog.w(TAG, "Failed to update promotion", error);
                }
            }
            if (reduce) reduceController.onClassifiedLocked(key, entry.fingerprint, true, cached.important(), entry.record, sbn);
            return;
        }
        if (!classificationInFlight.add(entry.classificationToken)) return;
        if (checkPromotion) promotionAttempts.put(key, sbn.getPostTime());
        pendingEntries.add(entry);
    }

    private void submitPending(List<Entry> pendingEntries) {
        if (pendingEntries.isEmpty()) return;

        submitWork(() -> {
            for (int start = 0; start < pendingEntries.size(); start += GroupSummaryData.MAX_ITEMS) {
                if (disposed) return;
                int end = Math.min(start + GroupSummaryData.MAX_ITEMS, pendingEntries.size());
                List<Entry> requested = pendingEntries.subList(start, end);
                Bundle classification = null;
                try {
                    classification = classify(requested);
                } catch (Throwable t) {
                    DiagnosticLog.e(TAG, "Pending classification failed", t);
                } finally {
                    Bundle finalClassification = classification;
                    postResult(() -> finishPendingClassification(requested, finalClassification));
                }
            }
        });
    }

    private void finishPendingClassification(List<Entry> items, Bundle classification) {
        boolean transientFailure = (classification == null);
        boolean ok = classification != null && "0".equals(classification.getString("status"));
        ArrayList<String> classes = ok ? classification.getStringArrayList(PriorityNotification.CLASS_LIST) : null;
        ArrayList<String> vips = ok ? classification.getStringArrayList(PriorityNotification.VIP_LIST) : null;
        ArrayList<String> errors = ok ? classification.getStringArrayList(InferenceProvider.OUT_ERRORS) : null;
        ArrayList<String> fxs = ok ? classification.getStringArrayList(NotificationEffect.FX_LIST) : null;
        ArrayList<String> glows = ok ? classification.getStringArrayList(NotificationEffect.GLOW_LIST) : null;
        int count = items.size();
        boolean validShape = ok && classes != null && vips != null && errors != null
                && classes.size() == count && vips.size() == count && errors.size() == count;

        synchronized (lock) {
            for (int index = 0; index < count; index++) {
                Entry requested = items.get(index);
                String key = requested.sbn.getKey();
                classificationInFlight.remove(requested.classificationToken);
                try {
                    boolean itemClassified = validShape && "0".equals(errors.get(index));
                    boolean vip = itemClassified && PriorityNotification.isImportant(
                            classes.get(index), vips.get(index));

                    Object record = recordsByKey.get(key);
                    StatusBarNotification sbn = record != null
                            ? (StatusBarNotification) getSbn.invoke(record)
                            : null;
                    boolean sameContent = record == requested.record && sbn != null
                            && requested.fingerprint.equals(GroupSummaryData.itemFingerprint(sbn))
                            && java.util.Objects.equals(
                                    requested.channelId,
                                    sbn.getNotification().getChannelId());

                    if (itemClassified && sameContent) {
                        PriorityDecision existingDecision = priorityDecisions.get(key);
                        boolean duplicateDecision = existingDecision != null
                                && existingDecision.matches(requested.fingerprint, requested.channelId);
                        boolean promotion = Classifier.CLASS_NOISE.equals(classes.get(index));
                        submittedItems.put(key, requested.fingerprint);
                        attempted.put("s:" + key, GroupSummaryData.fingerprintParts(
                                new ArrayList<>(List.of(key + ":" + requested.fingerprint))));
                        if (!duplicateDecision) {
                            retriedTransientPromotions.remove(key);
                            priorityDecisions.put(key, new PriorityDecision(
                                    requested.fingerprint,
                                    requested.channelId,
                                    vip, promotion));
                            boolean important = priorityEnabled && vip && isPriorityEligible(sbn, settings());
                            boolean changed = PriorityNotification.setMarked(sbn, important);
                            changed |= PromotionNotification.setMarked(sbn, promotionEnabled && promotion
                                    && PromotionNotification.isCandidate(sbn.getNotification()));
                            changed |= applyEffectExtras(sbn,
                                    listAt(fxs, index), listAt(glows, index),
                                    Classifier.CLASS_IMPORTANT.equals(classes.get(index)), promotion);
                            boolean breakthroughPending = vip && reduceController != null
                                    && reduceController.isPending(key, requested.fingerprint);
                            if (changed && !breakthroughPending) {
                                PriorityNotification.notifyUpdated(listeners, notifyPosted, record, sbn);
                            }
                        }
                    } else if (transientFailure && sameContent) {
                        long postTime = requested.sbn.getPostTime();
                        if (java.util.Objects.equals(promotionAttempts.get(key), postTime)
                                && !java.util.Objects.equals(retriedTransientPromotions.get(key), postTime)) {
                            retriedTransientPromotions.put(key, postTime);
                            scheduleTransientRetry(() -> {
                                synchronized (lock) {
                                    promotionAttempts.remove(key, postTime);
                                }
                            });
                        }
                    }

                    if (reduceController != null) {
                        reduceController.onClassifiedLocked(
                                key,
                                requested.fingerprint,
                                itemClassified && sameContent,
                                vip && sameContent,
                                sameContent ? record : null,
                                sameContent ? sbn : null);
                    }
                } catch (Exception e) {
                    DiagnosticLog.e(TAG, "Failed to apply Reduce Interruptions classification", e);
                }
            }
        }
        refresh();
    }

    private void request(Batch batch, boolean needsSummary, boolean deferSummary, long generation) {
        if (needsSummary && !deferSummary) {
            markSummarizing(batch);
        }
        Bundle reply = null;
        boolean skipGroupSummaryForNewVip = false;
        boolean classifyTransientFailure = false;
        boolean summaryTransientFailure = false;
        try {
            // Pass1:仅对尚未分类的条目做一次分类;已分类条目与重要通知组不再重复分类,避免耗时与模型抖动导致退出重要通知。
            Bundle classes = null;
            try {
                classes = classify(batch.toClassify);
            } finally {
                if (!batch.toClassify.isEmpty()) {
                    classifyTransientFailure = (classes == null);
                    Bundle finalClasses = classes;
                    postResult(() -> {
                        try {
                            if (finalClasses != null) applyPriorityClassification(batch.toClassify, finalClasses);
                        } finally {
                            for (Entry entry : batch.toClassify) {
                                classificationInFlight.remove(entry.classificationToken);
                            }
                            if (reduceController != null && reduceController.hasPendingNotifications()) {
                                dispatchPendingClassifications();
                            }
                        }
                    });
                }
            }
            skipGroupSummaryForNewVip = batch.summary != null && !batch.priorityGroup
                    && priorityEnabled && containsImportantVip(classes);
            // 对齐 iOS 语义:单条通知不摘要、原文完整显示;只有成组批次才请求组摘要。
            // 分类照常执行(单条噪音治理仍然生效),单条时 reply 为 null,finish() 只走静默路径。
            if (!disposed && needsSummary && !skipGroupSummaryForNewVip && !deferSummary) {
                try {
                    Bundle input = new Bundle();
                    ArrayList<String> messages = new ArrayList<>();
                    ArrayList<String> titles = new ArrayList<>();
                    // Promotions are summarized on their own; they never join the batch summary.
                    List<Entry> summarized = betaIdleEntries(batch.requested);
                    for (Entry entry : summarized) {
                        messages.add(entry.text);
                        titles.add(GroupSummaryData.summaryTitle(entry.sbn, entry.title));
                    }
                    input.putStringArrayList("messageList", messages);
                    input.putStringArrayList("titles", titles);
                    List<Entry> summaryChildren = betaIdleEntries(batch.children);
                    String packageName = GroupSummaryData.summaryPackage(summaryChildren.get(0).sbn);
                    input.putString("package", packageName);
                    input.putString("appLabel", appLabel(packageName));
                    input.putInt("totalCount", summaryChildren.size());
                    input.putInt("distinctTitles", countDistinctTitles(summaryChildren));
                    input.putBoolean(Config.KEY_INCLUDE_ITEM_SUMMARIES, false);
                    DiagnosticLog.i(TAG, "Requesting group summary: " + summarized.size() + " notification(s)");
                    reply = ModuleMain.callProvider(context, "summarize_group", input);
                    summaryTransientFailure = (reply == null);
                } catch (Exception e) {
                    summaryTransientFailure = true;
                    DiagnosticLog.e(TAG, "Summary request failed", e);
                }
            }
        } finally {
            Bundle result = reply;
            boolean skippedSummary = skipGroupSummaryForNewVip || deferSummary;
            boolean finalClassifyTransient = classifyTransientFailure;
            boolean finalSummaryTransient = summaryTransientFailure;
            postResult(() -> finish(batch, result, skippedSummary,
                    finalClassifyTransient, finalSummaryTransient, generation));
        }
    }

    private static int countDistinctTitles(List<Entry> children) {
        if (children == null || children.isEmpty()) return 0;
        Set<String> seen = new HashSet<>();
        for (Entry child : children) {
            String title = GroupSummaryData.summaryTitle(child.sbn, child.title)
                    .trim().toLowerCase(java.util.Locale.ROOT);
            if (!title.isEmpty()) seen.add(title);
        }
        return seen.size();
    }

    /** User-visible app name for summary prompts; empty on failure so the provider falls back. */
    private String appLabel(String packageName) {
        try {
            android.content.pm.PackageManager pm = context.getPackageManager();
            CharSequence label = pm.getApplicationLabel(pm.getApplicationInfo(packageName, 0));
            return label == null ? "" : label.toString().trim();
        } catch (Exception e) {
            return "";
        }
    }

    private static boolean containsImportantVip(Bundle classification) {
        if (classification == null || !"0".equals(classification.getString("status"))) return false;
        ArrayList<String> classes = classification.getStringArrayList(PriorityNotification.CLASS_LIST);
        ArrayList<String> vips = classification.getStringArrayList(PriorityNotification.VIP_LIST);
        ArrayList<String> errors = classification.getStringArrayList(InferenceProvider.OUT_ERRORS);
        if (classes == null || vips == null || errors == null
                || classes.size() != vips.size() || classes.size() != errors.size()) return false;
        for (int i = 0; i < classes.size(); i++) {
            if ("0".equals(errors.get(i)) && PriorityNotification.isImportant(classes.get(i), vips.get(i))) {
                return true;
            }
        }
        return false;
    }

    private void applyPriorityClassification(List<Entry> items, Bundle classification) {
        if (!"0".equals(classification.getString("status"))) return;
        ArrayList<String> classes = classification.getStringArrayList(PriorityNotification.CLASS_LIST);
        ArrayList<String> vips = classification.getStringArrayList(PriorityNotification.VIP_LIST);
        ArrayList<String> errors = classification.getStringArrayList(InferenceProvider.OUT_ERRORS);
        ArrayList<String> fxs = classification.getStringArrayList(NotificationEffect.FX_LIST);
        ArrayList<String> glows = classification.getStringArrayList(NotificationEffect.GLOW_LIST);
        int count = items.size();
        if (classes == null || vips == null || errors == null
                || classes.size() != count || vips.size() != count || errors.size() != count) return;
        Bundle currentSettings = settings();
        synchronized (lock) {
            try {
                for (int index = 0; index < count; index++) {
                    if (!"0".equals(errors.get(index))) continue;
                    Entry requested = items.get(index);
                    Object record = recordsByKey.get(requested.sbn.getKey());
                    if (record == null) continue;
                    StatusBarNotification sbn = (StatusBarNotification) getSbn.invoke(record);
                    PriorityDecision decision = new PriorityDecision(requested.fingerprint,
                            requested.channelId,
                            PriorityNotification.isImportant(classes.get(index), vips.get(index)),
                            Classifier.CLASS_NOISE.equals(classes.get(index)));
                    if (!decision.matches(GroupSummaryData.itemFingerprint(sbn), sbn.getNotification().getChannelId())) continue;
                    PriorityDecision existing = priorityDecisions.get(sbn.getKey());
                    if (existing != null && existing.matches(requested.fingerprint,
                            requested.channelId)) {
                        continue;
                    }
                    priorityDecisions.put(sbn.getKey(), decision);
                    if (record != requested.record) continue;
                    boolean changed = PriorityNotification.setMarked(sbn, priorityEnabled
                            && isPriorityEligible(sbn, currentSettings) && decision.important());
                    changed |= PromotionNotification.setMarked(sbn, promotionEnabled && decision.promotion()
                            && PromotionNotification.isCandidate(sbn.getNotification()));
                    changed |= applyEffectExtras(sbn,
                            listAt(fxs, index), listAt(glows, index),
                            Classifier.CLASS_IMPORTANT.equals(classes.get(index)), decision.promotion());
                    if (changed) {
                        PriorityNotification.notifyUpdated(listeners, notifyPosted, record, sbn);
                    }
                    if (reduceController != null) {
                        reduceController.onClassifiedLocked(
                                sbn.getKey(), requested.fingerprint, true, decision.important(), record, sbn);
                    }
                }
            } catch (Exception e) {
                DiagnosticLog.e(TAG, "Failed to apply priority classification", e);
            }
        }
    }

    /** Pass1 分类调用:对未分类条目一次;任何异常都返回 null,让调用方全批按 normal 继续,不抛错。 */
    private Bundle classify(List<Entry> items) {
        if (items == null || items.isEmpty()) return null;
        try {
            Bundle input = new Bundle();
            ArrayList<String> messages = new ArrayList<>(items.size());
            ArrayList<String> titles = new ArrayList<>(items.size());
            ArrayList<String> packages = new ArrayList<>(items.size());
            ArrayList<String> channels = new ArrayList<>(items.size());
            for (Entry entry : items) {
                messages.add(entry.text);
                titles.add(entry.title);
                packages.add(entry.sbn.getPackageName());
                channels.add(entry.channelId);
            }
            input.putStringArrayList("messageList", messages);
            input.putStringArrayList("titles", titles);
            input.putStringArrayList("packages", packages);
            input.putStringArrayList("channels", channels);
            DiagnosticLog.i(TAG, "Requesting classification for " + items.size() + " notification(s)");
            return ModuleMain.callProvider(context, "classify", input);
        } catch (Exception e) {
            DiagnosticLog.e(TAG, "Classification request failed; batch treated as normal", e);
            return null;
        }
    }

    private void finish(Batch requested, Bundle reply, boolean skippedSummary,
            boolean classifyTransientFailure, boolean summaryTransientFailure, long generation) {
        inFlight.remove(requested.id);
        if (generation != summaryGeneration) {
            clearSummarizing(requested);
            refresh();
            return;
        }
        if (betaIdleActive() && !skippedSummary) {
            if (classifyTransientFailure || summaryTransientFailure) {
                if (++betaIdleFailureStreak >= 3) tripBetaIdle("repeated inference failures");
            } else {
                betaIdleFailureStreak = 0;
            }
        }
        String summary = reply != null && "0".equals(reply.getString("status"))
                ? reply.getString("group_summary", "") : "";
        if (requested.summary != null && !summary.isBlank()) {
            cachedGroups.put(requested.id, new CachedGroup(requested.fingerprint, summary));
        } else {
            boolean screenDeferred = requested.summary != null && !settings().getBoolean(
                    Config.KEY_SUMMARIZE_SCREEN_ON, Config.DEFAULT_SUMMARIZE_SCREEN_ON) && power.isInteractive();
            if (skippedSummary || screenDeferred) attempted.remove(requested.id, requested.fingerprint);
            clearSummarizing(requested);
        }
        if ((classifyTransientFailure || summaryTransientFailure) && !skippedSummary) {
            if (!requested.fingerprint.equals(retriedTransientBatches.get(requested.id))) {
                retriedTransientBatches.put(requested.id, requested.fingerprint);
                boolean retryClassify = classifyTransientFailure;
                scheduleTransientRetry(() -> {
                    if (generation != summaryGeneration) return;
                    attempted.remove(requested.id, requested.fingerprint);
                    if (retryClassify) {
                        for (Entry entry : requested.toClassify) {
                            submittedItems.remove(entry.sbn.getKey(), entry.fingerprint);
                        }
                    }
                });
            }
        } else if (!classifyTransientFailure && !summaryTransientFailure) {
            retriedTransientBatches.remove(requested.id);
        }
        refresh();
    }

    private void scheduleTransientRetry(Runnable unlock) {
        boolean wasEmpty = pendingTransientRetries.isEmpty();
        long due = SystemClock.uptimeMillis() + TRANSIENT_RETRY_DELAY_MS;
        pendingTransientRetries.addLast(new PendingTransientRetry(due, unlock));
        if (wasEmpty) {
            handler.postDelayed(delayedTransientRetryRunner, TRANSIENT_RETRY_DELAY_MS);
        }
    }

    private void drainTransientRetries() {
        long now = SystemClock.uptimeMillis();
        boolean unlocked = false;
        while (!pendingTransientRetries.isEmpty()
                && pendingTransientRetries.peekFirst().dueUptimeMillis <= now) {
            PendingTransientRetry item = pendingTransientRetries.removeFirst();
            item.unlock.run();
            unlocked = true;
        }
        if (!pendingTransientRetries.isEmpty()) {
            long delay = Math.max(1L, pendingTransientRetries.peekFirst().dueUptimeMillis - now);
            handler.postDelayed(delayedTransientRetryRunner, delay);
        }
        if (unlocked) {
            refresh();
        }
    }

    private Entry entryFor(Object record, StatusBarNotification sbn, boolean eligible) {
        String key = sbn.getKey();
        String title = GroupSummaryData.title(sbn.getNotification());
        String text = GroupSummaryData.text(sbn.getNotification());
        Entry cached = entriesByKey.get(key);
        boolean sameContent = cached != null && cached.title.equals(title) && cached.text.equals(text);
        if (sameContent && cached.record == record && cached.sbn == sbn && cached.eligible == eligible
                && cached.when == sbn.getNotification().when
                && java.util.Objects.equals(cached.channelId, sbn.getNotification().getChannelId())) return cached;
        String fingerprint = sameContent ? cached.fingerprint : null;
        Entry entry = new Entry(record, sbn, eligible, title, text, fingerprint);
        entriesByKey.put(key, entry);
        return entry;
    }

    private void setGroup(Entry entry, String versionFingerprint, String summary) throws Exception {
        Bundle extras = entry.sbn.getNotification().extras;
        boolean hadSummarizing = extras.containsKey(GroupSummaryData.SUMMARIZING_FP);
        if (!hadSummarizing && versionFingerprint.equals(extras.getString(GroupSummaryData.FINGERPRINT))
                && summary.equals(extras.getString(GroupSummaryData.SUMMARY))) return;
        extras.remove(GroupSummaryData.SUMMARIZING_FP);
        extras.putString(GroupSummaryData.FINGERPRINT, versionFingerprint);
        extras.putString(GroupSummaryData.SUMMARY, summary);
        PriorityNotification.notifyUpdated(listeners, notifyPosted, entry.record, entry.sbn);
    }

    private void clearGroup(Entry entry) throws Exception {
        Bundle extras = entry.sbn.getNotification().extras;
        if (!extras.containsKey(GroupSummaryData.SUMMARY)
                && !extras.containsKey(GroupSummaryData.FINGERPRINT)) return;
        extras.remove(GroupSummaryData.FINGERPRINT);
        extras.remove(GroupSummaryData.SUMMARY);
        PriorityNotification.notifyUpdated(listeners, notifyPosted, entry.record, entry.sbn);
    }

    private void markSummarizing(Batch batch) {
        if (batch == null || batch.summary == null) return;
        String summaryKey = batch.summary.sbn.getKey();
        synchronized (lock) {
            try {
                Object record = recordsByKey.get(summaryKey);
                if (record != batch.summary.record) return;
                StatusBarNotification sbn = (StatusBarNotification) getSbn.invoke(record);
                if (sbn == null) return;
                Bundle extras = sbn.getNotification().extras;
                // Do not show thinking indicator if this exact version already has a finished summary.
                String existingSummary = extras.getString(GroupSummaryData.SUMMARY);
                if (existingSummary != null && !existingSummary.isBlank()
                        && batch.versionFingerprint.equals(extras.getString(GroupSummaryData.FINGERPRINT))) {
                    return;
                }
                if (batch.versionFingerprint.equals(extras.getString(GroupSummaryData.SUMMARIZING_FP))) return;
                extras.putString(GroupSummaryData.SUMMARIZING_FP, batch.versionFingerprint);
                PriorityNotification.notifyUpdated(listeners, notifyPosted, record, sbn);
            } catch (Exception e) {
                DiagnosticLog.w(TAG, "Failed to mark summarizing state", e);
            }
        }
    }

    private void clearSummarizing(Entry entry) throws Exception {
        if (entry == null) return;
        Bundle extras = entry.sbn.getNotification().extras;
        if (!extras.containsKey(GroupSummaryData.SUMMARIZING_FP)) return;
        extras.remove(GroupSummaryData.SUMMARIZING_FP);
        PriorityNotification.notifyUpdated(listeners, notifyPosted, entry.record, entry.sbn);
    }

    private void clearSummarizing(Batch batch) {
        if (batch == null || batch.summary == null) return;
        String summaryKey = batch.summary.sbn.getKey();
        synchronized (lock) {
            try {
                Object record = recordsByKey.get(summaryKey);
                if (record == null) return;
                StatusBarNotification sbn = (StatusBarNotification) getSbn.invoke(record);
                if (sbn == null) return;
                Bundle extras = sbn.getNotification().extras;
                String currentFp = extras.getString(GroupSummaryData.SUMMARIZING_FP);
                if (currentFp == null) return;
                if (!batch.versionFingerprint.equals(currentFp) && inFlight.contains(batch.id)) return;
                extras.remove(GroupSummaryData.SUMMARIZING_FP);
                PriorityNotification.notifyUpdated(listeners, notifyPosted, record, sbn);
            } catch (Exception e) {
                DiagnosticLog.w(TAG, "Failed to clear summarizing state", e);
            }
        }
    }

    private static final class Entry {
        final Object record;
        final StatusBarNotification sbn;
        final boolean eligible;
        final String title;
        final String text;
        final String channelId;
        final long when;
        String groupKey;
        int flags;
        boolean visible, priority, prioritySummary, priorityGrouped, promotion;
        String fingerprint;
        String classificationToken;

        Entry(Object record, StatusBarNotification sbn, boolean eligible, String title, String text, String fingerprint) {
            this.record = record;
            this.sbn = sbn;
            this.eligible = eligible;
            this.title = title;
            this.text = text;
            this.fingerprint = fingerprint;
            this.channelId = sbn.getNotification().getChannelId();
            this.when = sbn.getNotification().when;
        }

        void captureGrouping(boolean visible) {
            this.visible = visible;
            groupKey = sbn.getGroupKey();
            flags = sbn.getNotification().flags;
            priority = PriorityNotification.isMarked(sbn);
            prioritySummary = PriorityNotification.isGroupSummary(sbn);
            priorityGrouped = PriorityNotification.isGrouped(sbn);
            promotion = PromotionNotification.isMarked(sbn);
        }

        void prepareFingerprint() {
            if (classificationToken != null) return;
            if (fingerprint == null) fingerprint = GroupSummaryData.itemFingerprint(sbn.getKey(), title, text);
            classificationToken = sbn.getKey() + ":" + fingerprint;
        }
    }

    private final class Batch {
        final String id;
        final Entry summary;
        final List<Entry> children;
        final List<Entry> requested;
        final List<Entry> toClassify;
        final String fingerprint;
        final String versionFingerprint;
        final boolean priorityGroup;

        Batch(String id, Entry summary, List<Entry> children, boolean classifyEnabled) {
            this.id = id;
            this.summary = summary;
            this.children = new ArrayList<>(children);
            priorityGroup = summary != null && summary.prioritySummary;
            fingerprint = groupFingerprint(children);
            versionFingerprint = groupVersionFingerprint(children);
            if (children.size() == 1) {
                requested = this.children;
            } else {
                ArrayList<Entry> sorted = new ArrayList<>(children);
                sorted.sort(REQUEST_ORDER);
                requested = new ArrayList<>(sorted.subList(
                        Math.max(0, sorted.size() - GroupSummaryData.MAX_ITEMS), sorted.size()));
            }
            toClassify = unclassifiedItems(requested, classifyEnabled, priorityGroup);
        }
    }

    private static final class CachedGroup {
        final String fingerprint;
        final String summary;
        boolean pendingPresentation = true;

        CachedGroup(String fingerprint, String summary) {
            this.fingerprint = fingerprint;
            this.summary = summary;
        }
    }

    private record PriorityDecision(String fingerprint, String channelId, boolean important, boolean promotion) {
        boolean matches(String currentFingerprint, String currentChannel) {
            return java.util.Objects.equals(channelId, currentChannel) && fingerprint.equals(currentFingerprint);
        }
    }
}
