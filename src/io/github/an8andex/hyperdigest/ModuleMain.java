package io.github.an8andex.hyperdigest;

import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.os.Message;
import android.util.Log;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Future;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.SynchronousQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import io.github.libxposed.api.XposedModule;

public final class ModuleMain extends XposedModule {
    private static final String TAG = "LocalAiNotif";

    // system_server uses its own service handoff in onHotReloading.
    private static final Set<String> HOT_RELOAD_PACKAGES = Set.of(
            "com.miui.notification",
            "com.android.settings",
            "com.android.systemui",
            MiMoProtocol.AI_SERVICE_PACKAGE,
            "io.github.an8andex.hyperdigest");

    private volatile boolean mIsSystemServer;
    private volatile String mHotReloadPkg;
    private volatile ClassLoader mHotReloadCl;
    private static volatile Object sHyperNotifService;
    private static volatile Object sNotificationService;
    private static volatile NotificationSummaries sSummaries;

    @Override
    public void onModuleLoaded(ModuleLoadedParam param) {
        DiagnosticLog.initProcess(param.getProcessName());
        DiagnosticLog.xposed(this, Log.INFO, TAG, "Loaded in process: " + param.getProcessName()
                + " (isSystemServer=" + param.isSystemServer() + ")");
    }

    @Override
    public void onSystemServerStarting(SystemServerStartingParam param) {
        mIsSystemServer = true;
        mHotReloadCl = param.getClassLoader();
        hookSystemServer(param.getClassLoader());
    }

    @Override
    public void onPackageLoaded(PackageLoadedParam param) {
        if (!param.isFirstPackage()) return;
        String pkg = param.getPackageName();
        ClassLoader cl = param.getDefaultClassLoader();
        if (HOT_RELOAD_PACKAGES.contains(pkg)) {
            mHotReloadPkg = pkg;
            mHotReloadCl = cl;
        }
        installPackageHooks(pkg, cl);
    }

    @Override
    public boolean onHotReloading(HotReloadingParam param) {
        ClassLoader cl = mHotReloadCl;
        if (mIsSystemServer && cl != null) {
            DiagnosticLog.xposed(this, Log.INFO, TAG, "Accepting hot reload in system_server");
            Object hyper = sHyperNotifService;
            Object nms = sNotificationService;
            Bundle summaryState = null;
            NotificationSummaries old = sSummaries;
            sSummaries = null;
            if (old != null) {
                try {
                    summaryState = old.exportHotReloadState();
                    old.shutdown();
                } catch (Throwable t) {
                    DiagnosticLog.xposed(this, Log.ERROR, TAG,
                            "Hot reload aborted: failed to shut down notification summaries", t);
                    return false;
                }
            }
            DiagnosticLog.onHotReloading();
            PROVIDER_IPC_EXECUTOR.shutdownNow();
            param.setSavedInstanceState(new Object[]{cl, "system_server", hyper, nms, summaryState});
            return true;
        }
        String pkg = mHotReloadPkg;
        if (pkg == null || cl == null) {
            DiagnosticLog.xposed(this, Log.INFO, TAG,
                    "Hot reload rejected: hooks in this process need a restart");
            return false;
        }
        DiagnosticLog.xposed(this, Log.INFO, TAG, "Accepting hot reload in " + pkg);
        Object pkgState = null;
        if ("com.android.settings".equals(pkg)) {
            pkgState = SettingsEntryHook.captureHotReloadState();
            SettingsEntryHook.onHotReloading();
        } else if (MiMoProtocol.AI_SERVICE_PACKAGE.equals(pkg)) {
            MiMoWorker.onHotReloading();
        } else if ("com.android.systemui".equals(pkg)) {
            // The view maps and reveal caches are mutated by SystemUI on the main thread.
            AtomicReference<Object[]> snapshot = new AtomicReference<>();
            runOnMainSync(() -> snapshot.set(new Object[]{
                    GlowStyle.captureHotReloadState(),
                    SystemUiGroupText.captureHotReloadState(),
                    SystemUiNotificationRecap.captureHotReloadState(),
                    SystemUiPrioritySection.captureHotReloadState(),
                    SystemUiPromotions.captureHotReloadState(),
                    SystemUiReduceInterruptions.captureHotReloadState(),
                    SystemUiReduceIsland.captureHotReloadState()
            }));
            pkgState = snapshot.get();
            if (pkgState == null) {
                DiagnosticLog.w(TAG, "SystemUI snapshot unavailable, keeping current hooks");
                return false;
            }
            SystemUiGroupText.onHotReloading();
            SystemUiNotificationRecap.onHotReloading();
            SystemUiReduceIsland.onHotReloading();
            SystemUiReduceInterruptions.onHotReloading();
            SystemUiPromotions.onHotReloading();
            SystemUiPrioritySection.onHotReloading();
            GlowStyle.onHotReloading();
        }
        DiagnosticLog.onHotReloading();
        PROVIDER_IPC_EXECUTOR.shutdownNow();
        // Host app classloader plus optional host-side/JDK state; none are
        // module-created class instances, so they survive code replacement.
        param.setSavedInstanceState(new Object[]{cl, pkg, pkgState});
        return true;
    }

    @Override
    public void onHotReloaded(HotReloadedParam param) {
        DiagnosticLog.initProcess(param.getProcessName());
        for (var handle : param.getOldHookHandles()) {
            handle.unhook();
        }
        Object state = param.getSavedInstanceState();
        if (state instanceof Object[] arr && arr.length == 5
                && arr[0] instanceof ClassLoader cl && "system_server".equals(arr[1])) {
            DiagnosticLog.xposed(this, Log.INFO, TAG,
                    "Hot reload applied in system_server; reinstalling hooks");
            mIsSystemServer = true;
            mHotReloadCl = cl;
            sHyperNotifService = arr[2];
            sNotificationService = arr[3];
            Bundle summaryState = arr[4] instanceof Bundle b ? b : null;
            hookSystemServer(cl);
            startSummaries(cl, summaryState);
            return;
        }
        ClassLoader cl;
        Object pkgState = null;
        if (state instanceof ClassLoader) {
            cl = (ClassLoader) state;
        } else if (state instanceof Object[] arr && arr.length == 2 && arr[0] instanceof ClassLoader) {
            cl = (ClassLoader) arr[0];
            pkgState = arr[1];
        } else if (state instanceof Object[] arr && arr.length == 3 && arr[0] instanceof ClassLoader) {
            cl = (ClassLoader) arr[0];
            pkgState = arr[2];
        } else {
            DiagnosticLog.xposed(this, Log.ERROR, TAG,
                    "Hot reload finished without saved class loader; hooks not reinstalled");
            return;
        }
        String processName = param.getProcessName();
        int colon = processName.indexOf(':');
        String pkg = colon >= 0 ? processName.substring(0, colon) : processName;
        if (!HOT_RELOAD_PACKAGES.contains(pkg)) {
            DiagnosticLog.xposed(this, Log.ERROR, TAG,
                    "Hot reload replay skipped: process " + processName + " is not hot-reloadable");
            return;
        }
        DiagnosticLog.xposed(this, Log.INFO, TAG,
                "Hot reload applied in " + processName + "; reinstalling hooks");
        mHotReloadPkg = pkg;
        mHotReloadCl = cl;
        installPackageHooks(pkg, cl);
        if ("com.android.settings".equals(pkg)
                && pkgState instanceof Object[] entry && entry.length == 2
                && entry[0] != null && entry[1] instanceof Boolean) {
            SettingsEntryHook.restoreAfterHotReload(cl, entry[0], (Boolean) entry[1]);
        } else if ("com.android.systemui".equals(pkg)
                && pkgState instanceof Object[] ui && ui.length == 7) {
            GlowStyle.restoreAfterHotReload(ui[0]);
            SystemUiPromotions.restoreAfterHotReload(ui[4]);
            SystemUiReduceInterruptions.restoreAfterHotReload(this, ui[5]);
            SystemUiReduceIsland.restoreAfterHotReload(this, cl, ui[6]);
            runOnMainSync(() -> {
                SystemUiGroupText.restoreAfterHotReload(ui[1]);
                SystemUiNotificationRecap.restoreAfterHotReload(ui[2]);
                SystemUiPrioritySection.restoreAfterHotReload(ui[3]);
            });
        }
    }

    // Older versions handed off only the reveal cache. New versions also supply
    // the live SystemUI views so their content can be rebound immediately.
    static List<?> restoreRevealCache(Object state, Map<String, String> target) {
        Object cache = state;
        List<?> views = List.of();
        if (state instanceof Object[] saved && saved.length == 2) {
            cache = saved[0];
            if (saved[1] instanceof List<?> list) views = list;
        }
        if (cache instanceof Map<?, ?> map) {
            for (Map.Entry<?, ?> entry : map.entrySet()) {
                if (entry.getKey() instanceof String key && entry.getValue() instanceof String token) {
                    target.put(key, token);
                }
            }
        }
        return views;
    }

    static void runOnMainSync(Runnable action) {
        if (action == null) return;
        android.os.Looper main = android.os.Looper.getMainLooper();
        if (main == null || android.os.Looper.myLooper() == main) {
            action.run();
            return;
        }
        CountDownLatch latch = new CountDownLatch(1);
        new android.os.Handler(main).post(() -> {
            try {
                action.run();
            } catch (Throwable ignored) {
            } finally {
                latch.countDown();
            }
        });
        try {
            latch.await(1500L, TimeUnit.MILLISECONDS);
        } catch (InterruptedException ignored) {
            Thread.currentThread().interrupt();
        }
    }

    private void installPackageHooks(String pkg, ClassLoader cl) {
        if ("com.miui.notification".equals(pkg)) {
            hookMiuiNotification(cl);
        } else if ("com.android.systemui".equals(pkg)) {
            CardGlowRim.install(this, cl);
            SystemUiGroupText.install(this, cl);
            SystemUiNotificationRecap.install(this, cl);
            SystemUiPrioritySection.install(this, cl);
            SystemUiPromotions.install(this, cl);
            SystemUiReduceInterruptions.install(this, cl);
            SystemUiReduceIsland.install(this, cl);
        } else if ("com.android.settings".equals(pkg)) {
            hookSettings(cl);
            SettingsEntryHook.install(this, cl);
        } else if ("io.github.an8andex.hyperdigest".equals(pkg)) {
            hookSelfStatus(cl);
        } else if (MiMoProtocol.AI_SERVICE_PACKAGE.equals(pkg)) {
            F1CreationHook.install(this, cl);
            MiMoWorker.install(cl);
        }
    }

    private void hookSelfStatus(ClassLoader cl) {
        try {
            Class<?> statusClass = cl.loadClass("io.github.an8andex.hyperdigest.ModuleStatus");
            Method mark = statusClass.getDeclaredMethod(
                    "markActivated", String.class, String.class, int.class);
            mark.setAccessible(true);
            mark.invoke(null, getFrameworkName(), getFrameworkVersion(), getApiVersion());
            DiagnosticLog.xposed(this, Log.INFO, TAG, "Marked module self-status active ("
                    + getFrameworkName() + " " + getFrameworkVersion()
                    + ", API " + getApiVersion() + ")");
        } catch (Throwable t) {
            DiagnosticLog.xposed(this, Log.ERROR, TAG, "Failed to mark module self-status", t);
        }
    }

    private void hookMiuiNotification(ClassLoader cl) {
        try {
            Class<?> sysUtilsClass = cl.loadClass("miui.notification.common.util.SystemUtils");

            // getModelStatus("llmtask", context) -> TRUE: 设置页开关点亮,不被重置;
            // isMiAccountLogin(context) -> true: 免账号门槛;
            // checkAndDownloadModel(...) -> null: 禁走小米云端下载。
            Method getModelStatus = sysUtilsClass.getDeclaredMethod("getModelStatus", String.class, Context.class);
            hook(getModelStatus).intercept(chain -> {
                DiagnosticLog.installDumpReceiverOnce((Context) chain.getArg(1), "com.miui.notification");
                return Boolean.TRUE;
            });

            Method isMiAccountLogin = sysUtilsClass.getDeclaredMethod("isMiAccountLogin", Context.class);
            hook(isMiAccountLogin).intercept(chain -> Boolean.TRUE);

            Method checkAndDownloadModel = sysUtilsClass.getDeclaredMethod(
                    "checkAndDownloadModel",
                    String.class, String.class, String.class, int.class, boolean.class, Context.class);
            hook(checkAndDownloadModel).intercept(chain -> null);

            // isAiNotificationSettingOn(context) -> true: 模块不落盘 ai_notification_setting,
            // 运行时把小米的端侧总结开关虚构成开启;停用/卸载模块后系统设置保持原值。
            Method isAiNotificationSettingOn =
                    sysUtilsClass.getDeclaredMethod("isAiNotificationSettingOn", Context.class);
            hook(isAiNotificationSettingOn).intercept(chain -> {
                DiagnosticLog.installDumpReceiverOnce((Context) chain.getArg(0), "com.miui.notification");
                return Boolean.TRUE;
            });

            // updateAiNotificationSetting(context, value) -> 不落盘: 设置页开关、账号登录
            // 与模型下载回调都不再写系统设置,真实值保持用户原本状态。
            Method updateAiNotificationSetting =
                    sysUtilsClass.getDeclaredMethod("updateAiNotificationSetting", Context.class, int.class);
            hook(updateAiNotificationSetting).intercept(chain -> null);

            DiagnosticLog.xposed(this, Log.INFO, TAG, "Hooked com.miui.notification SystemUtils");
        } catch (Throwable t) {
            DiagnosticLog.xposed(this, Log.ERROR, TAG, "Failed to hook com.miui.notification", t);
        }
    }
    private void hookSettings(ClassLoader cl) {
        try {
            Class<?> notifSettingsClass = cl.loadClass("com.android.settings.NotificationStatusBarSettings");
            Method getAiPreSettings = notifSettingsClass.getDeclaredMethod("getAIPreSettings");
            hook(getAiPreSettings).intercept(chain -> Boolean.TRUE);
            DiagnosticLog.xposed(this, Log.INFO, TAG, "Hooked com.android.settings NotificationStatusBarSettings.getAIPreSettings");
        } catch (Throwable t) {
            DiagnosticLog.xposed(this, Log.ERROR, TAG, "Failed to hook com.android.settings", t);
        }
    }

    /**
     * Installs one hook, logging (and isolating) its failure so a missing symbol in one HyperOS
     * version never prevents the remaining system_server hooks from being installed.
     */
    private void hookSafe(String label, Class<?> cls, String methodName, Class<?>[] params,
            io.github.libxposed.api.XposedInterface.Hooker hooker) {
        try {
            Method method = findMethod(cls, methodName, params);
            if (method == null) {
                throw new IllegalStateException("Missing method " + cls.getName() + "#" + methodName);
            }
            hook(method).intercept(hooker);
        } catch (Throwable t) {
            DiagnosticLog.xposed(this, Log.ERROR, TAG, "Hook failed: " + label, t);
        }
    }

    private void hookSystemServer(ClassLoader cl) {
        Class<?> hyper;
        Class<?> nms;
        Class<?> record;
        Class<?> impl;
        Class<?> listeners;
        try {
            hyper = cl.loadClass("com.android.server.notification.HyperNotificationManagerService");
            nms = cl.loadClass("com.android.server.notification.NotificationManagerService");
            record = cl.loadClass("com.android.server.notification.NotificationRecord");
            impl = cl.loadClass("com.android.server.notification.NotificationManagerServiceImpl");
            listeners = cl.loadClass("com.android.server.notification.NotificationManagerService$NotificationListeners");
        } catch (Throwable t) {
            DiagnosticLog.xposed(this, Log.ERROR, TAG, "Failed to load system_server hook classes", t);
            return;
        }

        hookSafe("HyperNotificationManagerService.isHighPowerDevices", hyper, "isHighPowerDevices",
                new Class<?>[0], chain -> Boolean.TRUE);
        // 不改 Settings 的 ai_notification_setting: 运行时改写 mNotificationEnabled 即可,
        // 模块停用/卸载后系统设置不留残留。
        hookSafe("HyperNotificationManagerService.init", hyper, "init", new Class<?>[]{Context.class},
                chain -> {
                    Object result = chain.proceed();
                    sHyperNotifService = chain.getThisObject();
                    Field enabled = findField(hyper, "mNotificationEnabled");
                    if (enabled != null) enabled.setBoolean(sHyperNotifService, true);
                    DiagnosticLog.installDumpReceiverOnce((Context) chain.getArg(0), "system_server");
                    startSummaries(cl);
                    return result;
                });
        // Capture the NMS instance once it starts; the controller reads its committed list.
        hookSafe("NotificationManagerService.onStart", nms, "onStart", new Class<?>[0], chain -> {
            Object result = chain.proceed();
            sNotificationService = chain.getThisObject();
            startSummaries(cl);
            return result;
        });
        // The controller reads the committed NMS list, including already summarized children.
        // Keep the native AI queue idle; native writeback is reused by the controller.
        hookSafe("HyperNotificationManagerService.updateNotificationInternal", hyper,
                "updateNotificationInternal", new Class<?>[]{record, boolean.class}, chain -> null);
        hookSafe("NotificationManagerServiceImpl.replaceNotification", impl,
                "replaceNotification", new Class<?>[]{record, boolean.class}, chain -> null);
        for (Method method : listeners.getDeclaredMethods()) {
            if (!method.getName().equals("notifyPostedLocked")
                    && !method.getName().equals("prepareNotifyPostedLocked")
                    && !method.getName().equals("notifyRemovedLocked")
                    && !method.getName().equals("notifyRankingUpdateLocked")) continue;
            method.setAccessible(true);
            boolean posted = (method.getName().equals("notifyPostedLocked")
                    || method.getName().equals("prepareNotifyPostedLocked"))
                    && method.getParameterCount() > 0 && method.getParameterTypes()[0] == record;
            try {
                hook(method).intercept(chain -> {
                    Object result = chain.proceed();
                    if (!posted || !PriorityNotification.isPublishing(chain.getArg(0))) refreshSummaries();
                    return result;
                });
            } catch (Throwable t) {
                DiagnosticLog.xposed(this, Log.ERROR, TAG,
                        "Hook failed: NotificationListeners." + method.getName(), t);
            }
        }

        Class<?> receiver;
        try {
            receiver = cl.loadClass("com.android.server.notification.HyperNotificationManagerService$1");
        } catch (Throwable t) {
            DiagnosticLog.xposed(this, Log.ERROR, TAG, "Hook failed: HyperNotificationManagerService$1", t);
            receiver = null;
        }
        if (receiver != null) {
            hookSafe("HyperNotificationManagerService$1.onReceive", receiver, "onReceive",
                    new Class<?>[]{Context.class, Intent.class}, chain -> {
                        String action = ((Intent) chain.getArg(1)).getAction();
                        if (Intent.ACTION_SCREEN_OFF.equals(action) || Intent.ACTION_USER_PRESENT.equals(action)
                                || "ai.HyperNotification.alarm.TIMER".equals(action)) {
                            refreshSummaries();
                            return null;
                        }
                        return chain.proceed();
                    });
        }
        Class<?> worker;
        try {
            worker = cl.loadClass("com.android.server.notification.HyperNotificationManagerService$WorkerHandler");
        } catch (Throwable t) {
            DiagnosticLog.xposed(this, Log.ERROR, TAG, "Hook failed: HyperNotificationManagerService$WorkerHandler", t);
            worker = null;
        }
        if (worker != null) {
            hookSafe("HyperNotificationManagerService$WorkerHandler.handleMessage", worker, "handleMessage",
                    new Class<?>[]{Message.class}, chain -> {
                        if (((Message) chain.getArg(0)).what == 1) {
                            refreshSummaries();
                            return null;
                        }
                        return chain.proceed();
                    });
        }
        DiagnosticLog.xposed(this, Log.INFO, TAG, "Hooked live notification grouping and native summary writeback");
    }

    private synchronized void startSummaries(ClassLoader cl) {
        startSummaries(cl, null);
    }

    private synchronized void startSummaries(ClassLoader cl, Bundle restoredState) {
        if (sSummaries != null || sNotificationService == null || sHyperNotifService == null) return;
        try {
            // NMS.mContext field: "getContext" method is absent from the on-device NMS (dump verified).
            Context context = (Context) findField(sNotificationService.getClass(), "mContext")
                    .get(sNotificationService);
            DiagnosticLog.installDumpReceiverOnce(context, "system_server");
            NotificationSummaries summaries = new NotificationSummaries(this, context, sNotificationService,
                    cl, () -> queryModuleConfig(context), restoredState);
            sSummaries = summaries;
            DiagnosticLog.xposed(this, Log.INFO, TAG, "Notification summary controller ready");
            if (restoredState != null) {
                summaries.refresh();
            }
        } catch (Exception e) {
            DiagnosticLog.xposed(this, Log.ERROR, TAG, "Failed to initialize notification summaries", e);
        }
    }

    private static void refreshSummaries() {
        NotificationSummaries summaries = sSummaries;
        if (summaries != null) summaries.refresh();
    }

    private static final long[] PROVIDER_RETRY_DELAYS_MS = {150L, 450L, 1000L};
    private static final int MAX_PROVIDER_RESTARTS = 2;
    private static final long PROVIDER_RESTART_WAIT_MS = 700L;
    private static final long PROVIDER_INFERENCE_TIMEOUT_MS = 100_000L;
    private static final long PROVIDER_CONTROL_TIMEOUT_MS = 15_000L;
    private static final AtomicInteger sIpcThreadSeq = new AtomicInteger();
    private static final ThreadPoolExecutor PROVIDER_IPC_EXECUTOR = new ThreadPoolExecutor(
            0, 6, 60L, TimeUnit.SECONDS, new SynchronousQueue<>(), r -> {
        Thread t = new Thread(r, "LocalAiNotif-ipc-" + sIpcThreadSeq.incrementAndGet());
        t.setDaemon(true);
        return t;
    });

    private Bundle queryModuleConfig(Context ctx) {
        return callProvider(ctx, "get_config", null);
    }

    private static boolean isInferenceMethod(String method) {
        return "classify".equals(method)
                || "summarize".equals(method)
                || "summarize_group".equals(method)
                || NotificationRecap.METHOD.equals(method)
                || Config.METHOD_SUMMARIZE_DIGEST.equals(method);
    }

    private static Bundle callProviderOnceTimed(Context ctx, Uri uri, String method, Bundle input)
            throws Throwable {
        long timeoutMs = isInferenceMethod(method)
                ? PROVIDER_INFERENCE_TIMEOUT_MS
                : PROVIDER_CONTROL_TIMEOUT_MS;
        Future<Bundle> future;
        try {
            future = PROVIDER_IPC_EXECUTOR.submit(
                    () -> ctx.getContentResolver().call(uri, method, null, input));
        } catch (RejectedExecutionException saturated) {
            DiagnosticLog.w(TAG, "Provider IPC pool saturated on '" + method + "'; skipping call");
            return null;
        }
        try {
            return future.get(timeoutMs, TimeUnit.MILLISECONDS);
        } catch (TimeoutException timeout) {
            future.cancel(true);
            throw new TimeoutException("Provider call '" + method + "' timed out after " + timeoutMs + "ms");
        } catch (ExecutionException exec) {
            throw exec.getCause() != null ? exec.getCause() : exec;
        }
    }

    /**
     * Calls InferenceProvider with bounded IPC timeout, MIUI GreezeManager frozen-binder
     * retry, and automatic recovery when :inference restarts after a wedged accelerator.
     */
    static Bundle callProvider(Context ctx, String method, Bundle input) {
        if (ctx == null) return null;
        Uri uri = Uri.parse("content://" + Config.AUTHORITY);
        // Keep one logical inference request across Binder retries.
        if (isInferenceMethod(method) && (input == null
                || !MiMoProtocol.validClientId(input.getString(MiMoProtocol.KEY_CLIENT_REQUEST_ID)))) {
            input = input == null ? new Bundle() : new Bundle(input);
            input.putString(MiMoProtocol.KEY_CLIENT_REQUEST_ID, UUID.randomUUID().toString());
        }
        int restarts = 0;
        for (int attempt = 0; attempt <= PROVIDER_RETRY_DELAYS_MS.length; attempt++) {
            try {
                Bundle reply = callProviderOnceTimed(ctx, uri, method, input);
                if (reply != null) {
                    if (Config.STATUS_RESTARTING.equals(reply.getString("status"))) {
                        if (restarts < MAX_PROVIDER_RESTARTS) {
                            restarts++;
                            DiagnosticLog.w(TAG, "Provider restarting after wedged backend on '" + method
                                    + "' (restart " + restarts + "/" + MAX_PROVIDER_RESTARTS + "); retrying");
                            try {
                                Thread.sleep(PROVIDER_RESTART_WAIT_MS);
                            } catch (InterruptedException ie) {
                                Thread.currentThread().interrupt();
                                return null;
                            }
                            attempt = -1;
                            continue;
                        }
                        DiagnosticLog.e(TAG, "Provider still restarting after max retries on '" + method + "'");
                        return null;
                    }
                    return reply;
                }
                if (attempt < PROVIDER_RETRY_DELAYS_MS.length) {
                    DiagnosticLog.w(TAG, "Provider call '" + method + "' returned null (attempt "
                            + (attempt + 1) + ", process may be thawing); retrying");
                }
            } catch (InterruptedException ie) {
                Thread.currentThread().interrupt();
                return null;
            } catch (TimeoutException te) {
                DiagnosticLog.e(TAG, te.getMessage());
                return null;
            } catch (Throwable t) {
                if (attempt >= PROVIDER_RETRY_DELAYS_MS.length) {
                    DiagnosticLog.e(TAG, "Provider call '" + method + "' failed after retries", t);
                    return null;
                }
                DiagnosticLog.w(TAG, "Provider call '" + method + "' threw on attempt "
                        + (attempt + 1) + "; retrying: " + t.getMessage());
            }
            if (attempt < PROVIDER_RETRY_DELAYS_MS.length) {
                try {
                    Thread.sleep(PROVIDER_RETRY_DELAYS_MS[attempt]);
                } catch (InterruptedException ie) {
                    Thread.currentThread().interrupt();
                    return null;
                }
            }
        }
        DiagnosticLog.w(TAG, "Provider call '" + method + "' returned null after all retries");
        return null;
    }

    static Field findField(Class<?> cls, String name) {
        Class<?> curr = cls;
        while (curr != null) {
            try {
                Field f = curr.getDeclaredField(name);
                f.setAccessible(true);
                return f;
            } catch (NoSuchFieldException e) {
                curr = curr.getSuperclass();
            }
        }
        return null;
    }

    static Method findMethod(Class<?> cls, String name, Class<?>... params) {
        Class<?> curr = cls;
        while (curr != null) {
            try {
                Method m = curr.getDeclaredMethod(name, params);
                m.setAccessible(true);
                return m;
            } catch (NoSuchMethodException e) {
                curr = curr.getSuperclass();
            }
        }
        return null;
    }
}
