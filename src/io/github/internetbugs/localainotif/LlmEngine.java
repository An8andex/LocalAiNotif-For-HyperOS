package io.github.internetbugs.localainotif;

import android.content.Context;
import android.content.SharedPreferences;
import android.system.Os;
import android.util.Log;

import org.json.JSONObject;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/**
 * Thin Java face of jni/localai_llm_jni.cpp (MNN-LLM).
 *
 * All JNI calls execute on a dedicated single thread with bounded timeouts so a hung FastRPC
 * cDSP call or GPU driver ioctl never blocks Binder threads forever. When a hardware accelerator
 * wedges in kernel space, a persistent per-version circuit breaker trips in SharedPreferences so
 * the restarted :inference process immediately falls back to the next healthy backend.
 */
public final class LlmEngine implements AutoCloseable {
    private static final String TAG = "LocalAiNotif";

    /**
     * Minimum Hexagon architecture enabled automatically in "auto" mode.
     * Upstream MNN gates its tested vrmpy decode path at >= v79 (0x79, Snapdragon 8 Elite+);
     * older v73 / v75 hit an unverified HMX/DMA decode path that hangs FastRPC on SM8650.
     */
    static final int MIN_AUTO_HEXAGON_ARCH = Config.MIN_AUTO_HEXAGON_ARCH;

    static final long LOAD_TIMEOUT_MS = 45_000L;
    static final long SMOKE_PROBE_TIMEOUT_MS = 10_000L;
    static final long GENERATE_TIMEOUT_MS = 25_000L;
    private static final long DESTROY_TIMEOUT_MS = 5_000L;

    private static final String PREF_TRIPPED_PREFIX = "tripped_backend_ver_";
    private static final String PREF_TRIPPED_REASON_PREFIX = "tripped_backend_reason_";
    private static final String PREF_PROBE_CRASH_PREFIX = "probe_crash_";
    private static final String PREF_PROBE_OK_PREFIX = "probe_ok_";
    private static final String PREF_GEN_TIMEOUT_PREFIX = "gen_timeout_count_";
    private static final int MAX_PROBE_CRASHES = 2;
    private static final int MAX_CONSECUTIVE_GEN_TIMEOUTS = 2;

    private static final ExecutorService NATIVE_EXECUTOR = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "LocalAiNotif-mnn-native");
        t.setDaemon(true);
        return t;
    });

    private static volatile boolean sNativesLoaded;
    private static int sHexagonArch = -1;
    private static volatile boolean sNativeWedged;
    private static volatile String sWedgedBackend = "";

    private final Context mContext;
    private final String mModelKey;
    private final byte[] mConfigPath;
    private final String[] mBackends;
    private final String mConfiguredFromFile;
    private final File mCacheDir;
    private volatile long mPtr;
    private volatile String mActiveBackend = "";
    private boolean mHadPriorGenTimeout;
    private int mNextBackend;

    private LlmEngine(
            Context context,
            String modelKey,
            byte[] configPath,
            String[] backends,
            String configuredFromFile,
            File cacheDir) {
        mContext = context != null ? context.getApplicationContext() : null;
        mModelKey = modelKey;
        mConfigPath = configPath;
        mBackends = backends;
        mConfiguredFromFile = configuredFromFile;
        mCacheDir = cacheDir;
    }

    static LlmEngine create(Context context, String configPath) {
        return create(context, configPath, Config.BACKEND_AUTO);
    }

    /** Loads the model at configPath (MNN llm config.json). Returns null on failure. */
    static LlmEngine create(Context context, String configPath, String preferredBackend) {
        if (sNativeWedged) {
            Log.w(TAG, "Cannot create LlmEngine: native worker wedged on " + sWedgedBackend);
            return null;
        }
        File config = new File(configPath);
        synchronized (LlmEngine.class) {
            if (!sNativesLoaded) {
                System.loadLibrary("MNN");
                System.loadLibrary("localai_llm");
                sNativesLoaded = true;
            }
        }
        String configuredFromFile = "auto";
        try {
            configuredFromFile = new JSONObject(new String(Files.readAllBytes(config.toPath()),
                    StandardCharsets.UTF_8)).optString("backend_type", "auto");
        } catch (Exception e) {
            Log.w(TAG, "Cannot read model backend", e);
        }
        boolean preset = context != null && ModelCatalog.findByPath(context, config.getParent()) != null;
        String pref = Config.sanitizeInferenceBackend(preferredBackend);
        String effective;
        if (!Config.BACKEND_AUTO.equals(pref)) {
            effective = pref;
        } else if (preset && "cpu".equals(configuredFromFile)) {
            // Upstream MNN preset configs ship "cpu" by default; auto mode upgrades them.
            effective = Config.BACKEND_AUTO;
        } else {
            effective = configuredFromFile;
        }

        String[] backends = resolveBackendChain(context, effective);
        String absConfig = config.getAbsolutePath();
        String modelKey = Integer.toHexString(absConfig.hashCode());
        File cacheDir = context == null ? null : new File(context.getCacheDir(), "mnn/" + modelKey);
        LlmEngine engine = new LlmEngine(
                context, modelKey, utf8(configPath), backends, configuredFromFile, cacheDir);
        return engine.loadNextBackend() ? engine : null;
    }

    static String[] resolveBackendChain(Context context, String effective) {
        List<String> chain = new ArrayList<>(3);
        if ("auto".equals(effective) || Config.BACKEND_HEXAGON.equals(effective)) {
            boolean forceHexagon = Config.BACKEND_HEXAGON.equals(effective);
            if (context != null && shouldAttemptHexagon(context, forceHexagon)
                    && prepareHexagonEnv(context)) {
                chain.add(Config.BACKEND_HEXAGON);
            }
            if (context == null || !isBackendTripped(context, Config.BACKEND_VULKAN)) {
                chain.add(Config.BACKEND_VULKAN);
            }
            chain.add(Config.BACKEND_CPU);
        } else if (Config.BACKEND_VULKAN.equals(effective) || "opencl".equals(effective)) {
            if (context == null || !isBackendTripped(context, Config.BACKEND_VULKAN)) {
                chain.add(Config.BACKEND_VULKAN);
            }
            chain.add(Config.BACKEND_CPU);
        } else if (Config.BACKEND_CPU.equals(effective)) {
            chain.add(Config.BACKEND_CPU);
        } else {
            chain.add("configured");
            chain.add(Config.BACKEND_CPU);
        }
        return chain.toArray(new String[0]);
    }

    private static boolean shouldAttemptHexagon(Context context, boolean forceHexagon) {
        int arch = detectHexagonArch(context);
        if (!hasHexagonSkel(context, arch)) {
            return false;
        }
        if (isBackendTripped(context, Config.BACKEND_HEXAGON)) {
            Log.w(TAG, String.format(Locale.ROOT,
                    "Skipping Hexagon v%02x: circuit breaker tripped (%s)",
                    arch, getTrippedReason(context, Config.BACKEND_HEXAGON)));
            return false;
        }
        if (!forceHexagon && !isHexagonAutoVerified(arch)) {
            Log.i(TAG, String.format(Locale.ROOT,
                    "Skipping unverified Hexagon v%02x in auto mode; select Hexagon NPU explicitly to test",
                    arch));
            return false;
        }
        return true;
    }

    private boolean loadNextBackend() {
        while (mNextBackend < mBackends.length && !sNativeWedged) {
            String backend = mBackends[mNextBackend++];
            boolean hardwareAccel = Config.BACKEND_HEXAGON.equals(backend)
                    || Config.BACKEND_VULKAN.equals(backend);
            if (hardwareAccel && mContext != null && isBackendTripped(mContext, backend)) {
                continue;
            }
            boolean needsSmokeProbe = hardwareAccel
                    && (mContext == null || !hasPassedSmokeProbe(mContext, backend, mModelKey));
            if (needsSmokeProbe && mContext != null && !beginProbeGuard(mContext, backend, mModelKey)) {
                Log.w(TAG, "Skipping MNN backend=" + backend + " after repeated native probe crashes");
                continue;
            }
            try {
                JSONObject options = new JSONObject();
                if (!"configured".equals(backend)) options.put("backend_type", backend);
                if (hardwareAccel) {
                    options.put("precision", "low").put("thread_num", 1);
                    if (mCacheDir != null) {
                        File dir = new File(mCacheDir, backend);
                        if (dir.isDirectory() || dir.mkdirs()) {
                            options.put("tmp_path", dir.getAbsolutePath());
                        }
                    }
                }
                byte[] backendBytes = utf8(backend);
                byte[] optionsBytes = utf8(options.toString());
                long ptr = runNativeTimed(
                        () -> nativeCreate(mConfigPath, backendBytes, optionsBytes),
                        LOAD_TIMEOUT_MS,
                        backend,
                        "create");
                if (ptr == 0L) {
                    if (needsSmokeProbe && mContext != null) {
                        clearProbeCrashCount(mContext, backend, mModelKey);
                    }
                    Log.w(TAG, "Cannot load MNN backend=" + backend);
                    continue;
                }
                if (needsSmokeProbe) {
                    byte[] probeOut = runNativeTimed(
                            () -> nativeGenerate(ptr, utf8(""), utf8("1\n/no_think"), 1, 0),
                            SMOKE_PROBE_TIMEOUT_MS,
                            backend,
                            "smoke_probe");
                    if (probeOut == null || probeOut.length == 0) {
                        Log.w(TAG, "MNN smoke probe failed on backend=" + backend + ", falling back");
                        if (mContext != null) {
                            clearProbeCrashCount(mContext, backend, mModelKey);
                        }
                        destroyPtrQuietly(ptr, backend);
                        continue;
                    }
                    if (mContext != null) {
                        markSmokeProbePassed(mContext, backend, mModelKey);
                    }
                }
                mPtr = ptr;
                mActiveBackend = "configured".equals(backend) ? mConfiguredFromFile : backend;
                mHadPriorGenTimeout = mContext != null && getGenTimeoutCount(mContext, mActiveBackend) > 0;
                Log.i(TAG, "MNN backend=" + mActiveBackend + ", model loaded");
                return true;
            } catch (NativeWedgedException wedged) {
                return false;
            } catch (Exception | LinkageError | OutOfMemoryError e) {
                if (needsSmokeProbe && mContext != null) {
                    clearProbeCrashCount(mContext, backend, mModelKey);
                }
                Log.w(TAG, "Cannot load MNN backend=" + backend, e);
            }
        }
        return false;
    }

    static synchronized int detectHexagonArch(Context context) {
        if (sHexagonArch >= 0) return sHexagonArch;
        if (context == null) return 0;
        try {
            System.loadLibrary("MNN_htpops");
            int arch = nativeHexagonArch();
            sHexagonArch = Math.max(0, arch);
        } catch (UnsatisfiedLinkError | RuntimeException e) {
            Log.i(TAG, "Hexagon unavailable: " + e.getMessage());
            sHexagonArch = 0;
        }
        return sHexagonArch;
    }

    static boolean hasHexagonSkel(Context context, int arch) {
        if (context == null || arch <= 0) return false;
        File dir = new File(context.getApplicationInfo().nativeLibraryDir);
        String skel = String.format(Locale.ROOT, "libMNN_htpops_skelV%02X.so", arch);
        return new File(dir, skel).isFile();
    }

    static boolean isHexagonAutoVerified(int arch) {
        return Config.isHexagonAutoVerified(arch);
    }

    private static synchronized boolean prepareHexagonEnv(Context context) {
        File dir = new File(context.getApplicationInfo().nativeLibraryDir);
        try {
            String path = dir.getAbsolutePath();
            for (String variable : new String[]{"DSP_LIBRARY_PATH", "ADSP_LIBRARY_PATH"}) {
                String previous = Os.getenv(variable);
                if (previous == null || previous.isEmpty()) {
                    previous = "/vendor/lib/rfsa/adsp;/system/lib/rfsa/adsp;/dsp";
                }
                if (!previous.startsWith(path + ";") && !previous.equals(path)) {
                    Os.setenv(variable, path + ";" + previous, true);
                }
            }
            return true;
        } catch (android.system.ErrnoException e) {
            Log.i(TAG, "Hexagon env setup failed: " + e.getMessage());
            return false;
        }
    }

    static boolean isBackendTripped(Context context, String backend) {
        if (context == null || (!Config.BACKEND_HEXAGON.equals(backend)
                && !Config.BACKEND_VULKAN.equals(backend))) {
            return false;
        }
        SharedPreferences prefs = context.getSharedPreferences(Config.PREFS_NAME, Context.MODE_PRIVATE);
        return prefs.getInt(PREF_TRIPPED_PREFIX + backend, 0) == Config.MODULE_VERSION_CODE;
    }

    private static String getTrippedReason(Context context, String backend) {
        if (context == null) return "";
        SharedPreferences prefs = context.getSharedPreferences(Config.PREFS_NAME, Context.MODE_PRIVATE);
        return prefs.getString(PREF_TRIPPED_REASON_PREFIX + backend, "timeout");
    }

    static void tripBackend(Context context, String backend, String reason) {
        if (context == null || (!Config.BACKEND_HEXAGON.equals(backend)
                && !Config.BACKEND_VULKAN.equals(backend))) {
            return;
        }
        SharedPreferences prefs = context.getSharedPreferences(Config.PREFS_NAME, Context.MODE_PRIVATE);
        prefs.edit()
                .putInt(PREF_TRIPPED_PREFIX + backend, Config.MODULE_VERSION_CODE)
                .putString(PREF_TRIPPED_REASON_PREFIX + backend, reason != null ? reason : "timeout")
                .commit();
    }

    static void onBackendPreferenceChanged(Context context, String newBackend) {
        if (context == null) return;
        String sanitized = Config.sanitizeInferenceBackend(newBackend);
        if (!Config.BACKEND_HEXAGON.equals(sanitized) && !Config.BACKEND_VULKAN.equals(sanitized)) {
            return;
        }
        SharedPreferences prefs = context.getSharedPreferences(Config.PREFS_NAME, Context.MODE_PRIVATE);
        SharedPreferences.Editor editor = prefs.edit();
        editor.remove(PREF_TRIPPED_PREFIX + sanitized);
        editor.remove(PREF_TRIPPED_REASON_PREFIX + sanitized);
        String genTimeoutPrefix = PREF_GEN_TIMEOUT_PREFIX + sanitized + "_";
        String crashPrefix = PREF_PROBE_CRASH_PREFIX + sanitized + "_";
        String okPrefix = PREF_PROBE_OK_PREFIX + sanitized + "_";
        for (String key : prefs.getAll().keySet()) {
            if (key.startsWith(genTimeoutPrefix)
                    || key.startsWith(crashPrefix)
                    || key.startsWith(okPrefix)) {
                editor.remove(key);
            }
        }
        editor.commit();
    }

    static void clearAllTrippedBackends(Context context) {
        if (context == null) return;
        SharedPreferences prefs = context.getSharedPreferences(Config.PREFS_NAME, Context.MODE_PRIVATE);
        SharedPreferences.Editor editor = prefs.edit();
        for (Map.Entry<String, ?> entry : prefs.getAll().entrySet()) {
            String key = entry.getKey();
            if (key.startsWith(PREF_TRIPPED_PREFIX)
                    || key.startsWith(PREF_TRIPPED_REASON_PREFIX)
                    || key.startsWith(PREF_GEN_TIMEOUT_PREFIX)
                    || key.startsWith(PREF_PROBE_CRASH_PREFIX)
                    || key.startsWith(PREF_PROBE_OK_PREFIX)) {
                editor.remove(key);
            }
        }
        editor.commit();
    }

    static String resolveFallbackReason(Context context, String preferredBackend, String activeBackend) {
        if (context == null) return "";
        String pref = Config.sanitizeInferenceBackend(preferredBackend);
        if (Config.BACKEND_CPU.equals(pref)) return "";

        if ((Config.BACKEND_AUTO.equals(pref) || Config.BACKEND_HEXAGON.equals(pref))
                && !Config.BACKEND_HEXAGON.equals(activeBackend)) {
            int arch = detectHexagonArch(context);
            boolean hasSkel = hasHexagonSkel(context, arch);
            String archTag = arch > 0
                    ? String.format(Locale.ROOT, "Hexagon v%02x", arch)
                    : "Hexagon NPU";
            if (Config.BACKEND_HEXAGON.equals(pref) && !hasSkel) {
                return "当前设备不支持 Hexagon NPU";
            }
            if (isBackendTripped(context, Config.BACKEND_HEXAGON)) {
                String why = getTrippedReason(context, Config.BACKEND_HEXAGON);
                return "crash".equals(why) ? archTag + " 异常已熔断" : archTag + " 超时已熔断";
            }
            if (Config.BACKEND_AUTO.equals(pref) && hasSkel && !isHexagonAutoVerified(arch)) {
                return archTag + " 未验证已跳过";
            }
            if (Config.BACKEND_HEXAGON.equals(pref) && activeBackend != null && !activeBackend.isEmpty()) {
                return archTag + " 不可用";
            }
        }

        if (!Config.BACKEND_VULKAN.equals(activeBackend)
                && !Config.BACKEND_HEXAGON.equals(activeBackend)) {
            if (isBackendTripped(context, Config.BACKEND_VULKAN)) {
                String why = getTrippedReason(context, Config.BACKEND_VULKAN);
                return "crash".equals(why) ? "Vulkan GPU 异常已熔断" : "Vulkan GPU 超时已熔断";
            }
            if (Config.BACKEND_VULKAN.equals(pref) && Config.BACKEND_CPU.equals(activeBackend)) {
                return "Vulkan GPU 不可用";
            }
        }
        return "";
    }

    private static boolean hasPassedSmokeProbe(Context context, String backend, String modelKey) {
        SharedPreferences prefs = context.getSharedPreferences(Config.PREFS_NAME, Context.MODE_PRIVATE);
        return prefs.getInt(PREF_PROBE_OK_PREFIX + backend + "_" + modelKey, 0)
                == Config.MODULE_VERSION_CODE;
    }

    private static boolean beginProbeGuard(Context context, String backend, String modelKey) {
        SharedPreferences prefs = context.getSharedPreferences(Config.PREFS_NAME, Context.MODE_PRIVATE);
        String crashKey = PREF_PROBE_CRASH_PREFIX + backend + "_" + Config.MODULE_VERSION_CODE + "_" + modelKey;
        int prevCrashes = prefs.getInt(crashKey, 0);
        if (prevCrashes >= MAX_PROBE_CRASHES) {
            tripBackend(context, backend, "crash");
            return false;
        }
        prefs.edit().putInt(crashKey, prevCrashes + 1).commit();
        return true;
    }

    private static void clearProbeCrashCount(Context context, String backend, String modelKey) {
        SharedPreferences prefs = context.getSharedPreferences(Config.PREFS_NAME, Context.MODE_PRIVATE);
        String crashKey = PREF_PROBE_CRASH_PREFIX + backend + "_" + Config.MODULE_VERSION_CODE + "_" + modelKey;
        prefs.edit().remove(crashKey).commit();
    }

    private static void markSmokeProbePassed(Context context, String backend, String modelKey) {
        SharedPreferences prefs = context.getSharedPreferences(Config.PREFS_NAME, Context.MODE_PRIVATE);
        String crashKey = PREF_PROBE_CRASH_PREFIX + backend + "_" + Config.MODULE_VERSION_CODE + "_" + modelKey;
        prefs.edit()
                .remove(crashKey)
                .putInt(PREF_PROBE_OK_PREFIX + backend + "_" + modelKey, Config.MODULE_VERSION_CODE)
                .commit();
    }

    private static String genTimeoutKey(String backend) {
        return PREF_GEN_TIMEOUT_PREFIX + backend + "_" + Config.MODULE_VERSION_CODE;
    }

    static int getGenTimeoutCount(Context context, String backend) {
        if (context == null || backend == null || backend.isEmpty()) return 0;
        SharedPreferences prefs = context.getSharedPreferences(Config.PREFS_NAME, Context.MODE_PRIVATE);
        return prefs.getInt(genTimeoutKey(backend), 0);
    }

    private static int incrementGenTimeoutCount(Context context, String backend) {
        SharedPreferences prefs = context.getSharedPreferences(Config.PREFS_NAME, Context.MODE_PRIVATE);
        String key = genTimeoutKey(backend);
        int next = prefs.getInt(key, 0) + 1;
        prefs.edit().putInt(key, next).commit();
        return next;
    }

    static void clearGenTimeoutCount(Context context, String backend) {
        if (context == null || backend == null || backend.isEmpty()) return;
        SharedPreferences prefs = context.getSharedPreferences(Config.PREFS_NAME, Context.MODE_PRIVATE);
        prefs.edit().remove(genTimeoutKey(backend)).commit();
    }

    static void recordNativeTimeout(Context context, String backend, String stage) {
        if (context == null || (!Config.BACKEND_HEXAGON.equals(backend)
                && !Config.BACKEND_VULKAN.equals(backend))) {
            // CPU is never blacklisted: restarting :inference reclaims the stuck thread and
            // subsequent inferences keep running on CPU normally.
            return;
        }
        if ("generate".equals(stage)) {
            int strikes = incrementGenTimeoutCount(context, backend);
            if (strikes < MAX_CONSECUTIVE_GEN_TIMEOUTS) {
                Log.w(TAG, "Transient generate timeout (" + strikes + "/" + MAX_CONSECUTIVE_GEN_TIMEOUTS
                        + ") on " + backend + "; restarting to retry before tripping circuit breaker");
                return;
            }
            Log.e(TAG, "Repeated generate timeouts (" + strikes + ") on " + backend
                    + "; tripping circuit breaker to fall back");
        }
        tripBackend(context, backend, "timeout");
    }

    static boolean isNativeWedged() {
        return sNativeWedged;
    }

    static String wedgedBackend() {
        return sWedgedBackend;
    }

    String activeBackend() {
        return mPtr != 0 && !sNativeWedged ? mActiveBackend : "";
    }

    public boolean isOpen() {
        return mPtr != 0 && !sNativeWedged;
    }

    /** Blocking generation. Returns "" on any internal failure (caller decides fallback). */
    public synchronized String generate(String systemPrompt, String userPrompt, int maxNewTokens) {
        return generateJsonItems(systemPrompt, userPrompt, maxNewTokens, 0);
    }

    /**
     * Blocking generation for structured JSON item arrays ({@code {"items":[...]}}).
     * When {@code expectedJsonItems > 0}, native decoding halts immediately once the root JSON
     * object closes or {@code expectedJsonItems} item objects have finished and a trailing comma
     * starts an extra hallucinated item.
     */
    synchronized String generateJsonItems(String systemPrompt, String userPrompt, int maxNewTokens,
            int expectedJsonItems) {
        if (mPtr == 0 || sNativeWedged) return "";
        byte[] system = utf8(systemPrompt);
        byte[] user = utf8(userPrompt);
        do {
            long ptr = mPtr;
            String currentBackend = mActiveBackend;
            try {
                byte[] output = runNativeTimed(
                        () -> nativeGenerate(ptr, system, user, maxNewTokens, expectedJsonItems),
                        GENERATE_TIMEOUT_MS,
                        currentBackend,
                        "generate");
                if (output != null && output.length > 0) {
                    if (mHadPriorGenTimeout && mContext != null) {
                        clearGenTimeoutCount(mContext, currentBackend);
                        mHadPriorGenTimeout = false;
                    }
                    return new String(output, StandardCharsets.UTF_8);
                }
            } catch (NativeWedgedException wedged) {
                mPtr = 0;
                mActiveBackend = "";
                return "";
            } catch (Exception | LinkageError | OutOfMemoryError e) {
                Log.w(TAG, "MNN generation failed on " + currentBackend, e);
            }
            if (mNextBackend >= mBackends.length || sNativeWedged) break;
            Log.w(TAG, "Generation failed on " + currentBackend + ", retrying next backend");
            close();
        } while (loadNextBackend());
        return "";
    }

    @Override
    public synchronized void close() {
        long ptr = mPtr;
        String backend = mActiveBackend;
        mPtr = 0;
        mActiveBackend = "";
        if (ptr != 0 && !sNativeWedged) {
            destroyPtrQuietly(ptr, backend);
        }
    }

    private void destroyPtrQuietly(long ptr, String backend) {
        if (ptr == 0 || sNativeWedged) return;
        try {
            runNativeTimed(() -> {
                nativeDestroy(ptr);
                return Boolean.TRUE;
            }, DESTROY_TIMEOUT_MS, backend, "destroy");
        } catch (Throwable ignored) {
        }
    }

    private <T> T runNativeTimed(Callable<T> task, long timeoutMs, String backend, String stage)
            throws Exception {
        if (sNativeWedged) {
            throw new NativeWedgedException(sWedgedBackend);
        }
        Future<T> future = NATIVE_EXECUTOR.submit(task);
        try {
            return future.get(timeoutMs, TimeUnit.MILLISECONDS);
        } catch (TimeoutException timeout) {
            sWedgedBackend = backend != null ? backend : "";
            sNativeWedged = true;
            future.cancel(true);
            Log.e(TAG, "MNN native " + stage + " timed out after " + timeoutMs
                    + "ms on backend=" + backend + "; marking native thread wedged");
            recordNativeTimeout(mContext, backend, stage);
            throw new NativeWedgedException(backend);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            return null;
        } catch (ExecutionException exec) {
            Throwable cause = exec.getCause();
            if (cause instanceof Exception ex) throw ex;
            if (cause instanceof Error err) throw err;
            throw new RuntimeException(cause);
        }
    }

    private static final class NativeWedgedException extends Exception {
        NativeWedgedException(String backend) {
            super("Native MNN worker wedged on " + backend);
        }
    }

    private static byte[] utf8(String text) {
        return (text == null ? "" : text).getBytes(StandardCharsets.UTF_8);
    }

    static String clip(String text, int limit) {
        if (text.length() <= limit) return text;
        int end = Math.max(0, limit);
        if (end > 0 && Character.isHighSurrogate(text.charAt(end - 1))
                && Character.isLowSurrogate(text.charAt(end))) end--;
        return text.substring(0, end);
    }

    private static native int nativeHexagonArch();

    private static native long nativeCreate(byte[] configPath, byte[] backend, byte[] options);

    private static native byte[] nativeGenerate(long ptr, byte[] systemPrompt, byte[] userPrompt,
            int maxNewTokens, int expectedJsonItems);

    private static native void nativeDestroy(long ptr);
}
