package io.github.an8andex.hyperdigest;

import android.os.Build;

import java.util.Locale;

public final class Config {
    public static final String MODULE_PACKAGE = "io.github.an8andex.hyperdigest";
    public static final String AUTHORITY = "io.github.an8andex.hyperdigest.provider";
    public static final String LOG_PROVIDER_AUTHORITY = "io.github.an8andex.hyperdigest.logprovider";
    public static final String PREFS_NAME = "localai_notif_prefs";
    /** Signature permission held by this module; guards its broadcast receivers against other apps. */
    public static final String PERMISSION_INTERNAL_BROADCAST =
            "io.github.an8andex.hyperdigest.permission.INTERNAL_BROADCAST";

    public static final String KEY_SUMMARIZE_SCREEN_ON = "summarize_screen_on";
    public static final String KEY_NOTIFICATION_THRESHOLD = "notification_threshold";
    public static final String KEY_WAIT_SECONDS = "wait_seconds";
    public static final boolean DEFAULT_SUMMARIZE_SCREEN_ON = true;
    public static final int DEFAULT_NOTIFICATION_THRESHOLD = 1;
    public static final int DEFAULT_WAIT_SECONDS = 0;
    public static final String KEY_MODEL_PATH = "model_path";
    static final String RECOMMENDED_MODEL_DIR = "qwen3.5-2b-mnn";
    public static final String DEFAULT_MODEL_PATH =
            "/data/user/0/io.github.an8andex.hyperdigest/files/models/" + RECOMMENDED_MODEL_DIR;
    public static final String KEY_INFERENCE_ENGINE = "inference_engine";
    public static final String INFERENCE_BACKEND_MIMO = "mimo";
    public static final String INFERENCE_BACKEND_MNN = "mnn";
    /** Third-party OpenAI-compatible endpoint; runs no local weights. */
    public static final String INFERENCE_BACKEND_REMOTE = "remote";
    public static final String DEFAULT_INFERENCE_ENGINE = INFERENCE_BACKEND_MNN;
    public static final String KEY_CLASSIFY_ENABLED = "classify_enabled";
    public static final boolean DEFAULT_CLASSIFY_ENABLED = true;
    public static final String KEY_PRIORITY_ENABLED = "priority_enabled";
    public static final boolean DEFAULT_PRIORITY_ENABLED = true;
    public static final String KEY_PROMOTION_FILTER = "promotion_filter";
    public static final boolean DEFAULT_PROMOTION_FILTER = false;
    static final String ACTION_PROMOTION_SETTINGS = "io.github.an8andex.hyperdigest.PROMOTION_SETTINGS";
    public static final String KEY_REDUCE_ENABLED = "reduce_interruptions_enabled";
    public static final boolean DEFAULT_REDUCE_ENABLED = false;
    public static final String KEY_REDUCE_LOCK_SCREEN_ONLY = "reduce_lock_screen_only";
    public static final boolean DEFAULT_REDUCE_LOCK_SCREEN_ONLY = false;
    static final String KEY_DISABLE_REDUCE_LOCKSCREEN = "disable_reduce_lockscreen";
    static final boolean DEFAULT_DISABLE_REDUCE_LOCKSCREEN = false;
    static final String ACTION_RESTART_SYSTEM_UI = "io.github.an8andex.hyperdigest.RESTART_SYSTEM_UI";
    public static final String KEY_REDUCE_FILTER_ICONS = "reduce_filter_icons";
    public static final boolean DEFAULT_REDUCE_FILTER_ICONS = false;
    public static final String KEY_REDUCE_NORMAL_SOUNDS = "reduce_normal_sounds";
    public static final String KEY_REDUCE_VOLUME_SHORTCUT = "reduce_volume_shortcut";
    public static final boolean DEFAULT_REDUCE_VOLUME_SHORTCUT = true;
    static final String METHOD_SET_REDUCE_VOLUME_SHORTCUT = "set_reduce_volume_shortcut";
    static final String METHOD_SET_CONFIG = "set_config";
    static final String METHOD_SYNC_REDUCE_STATE = "sync_reduce_state";
    static final String METHOD_SET_MODEL_PATH = "set_model_path";
    static final String METHOD_RESET_ENGINE = "reset_engine";
    public static final String ACTION_CONFIG_CHANGED = "io.github.an8andex.hyperdigest.CONFIG_CHANGED";

    public static final String KEY_MIN_LENGTH = "min_length";
    public static final String KEY_GROUP_SUMMARY = "group_summary";
    public static final boolean DEFAULT_GROUP_SUMMARY = true;
    static final String KEY_INCLUDE_ITEM_SUMMARIES = "include_item_summaries";
    static final String KEY_NOTIFICATION_RECAP = "notification_recap";
    static final boolean DEFAULT_NOTIFICATION_RECAP = false;
    public static final String KEY_RECAP_SCREEN_ON = "recap_screen_on";
    public static final boolean DEFAULT_RECAP_SCREEN_ON = true;
    public static final String KEY_RECAP_MIN_LENGTH = "recap_min_length";
    public static final int DEFAULT_RECAP_MIN_LENGTH = 80;
    /** Lower steps let short chat messages (WeChat and similar) qualify for a recap. */
    static final int[] RECAP_MIN_LENGTH_OPTIONS = {20, 30, 50, 80, 120, 200};

    public static final String KEY_DOWNLOAD_SOURCE = "download_source";
    public static final String DOWNLOAD_SOURCE_MODELSCOPE = "modelscope";
    public static final String DOWNLOAD_SOURCE_HF_MIRROR = "hf_mirror";
    public static final String DOWNLOAD_SOURCE_HUGGINGFACE = "huggingface";
    public static final String DEFAULT_DOWNLOAD_SOURCE = DOWNLOAD_SOURCE_MODELSCOPE;
    public static final String KEY_WIFI_ONLY_DOWNLOAD = "wifi_only_download";
    public static final boolean DEFAULT_WIFI_ONLY_DOWNLOAD = true;
    public static final String KEY_ALWAYS_LOAD_MODEL = "always_load_model";
    public static final boolean DEFAULT_ALWAYS_LOAD_MODEL = true;
    public static final String KEY_INFERENCE_BACKEND = "inference_backend";
    public static final String BACKEND_AUTO = "auto";
    public static final String BACKEND_HEXAGON = "hexagon";
    public static final String BACKEND_VULKAN = "vulkan";
    public static final String BACKEND_CPU = "cpu";
    public static final String DEFAULT_INFERENCE_BACKEND = BACKEND_AUTO;
    static final String[] INFERENCE_BACKEND_OPTIONS = {
            BACKEND_AUTO, BACKEND_HEXAGON, BACKEND_VULKAN, BACKEND_CPU
    };
    public static final String KEY_SHOW_IN_SYSTEM_SETTINGS = "show_in_system_settings";
    public static final boolean DEFAULT_SHOW_IN_SYSTEM_SETTINGS = false;
    static final String KEY_MODULE_LANGUAGE = "module_language";
    static final String ACTION_MODULE_LANGUAGE_CHANGED = "io.github.an8andex.hyperdigest.MODULE_LANGUAGE_CHANGED";
    public static final String KEY_GLOW_STYLE = "glow_style";
    public static final String GLOW_STYLE_XIAOAI = "xiaoai";
    public static final String GLOW_STYLE_NEBULA = "nebula";
    /** Unified XiaoAi Glow + Nebula Aurora family; legacy keys remain readable. */
    public static final String GLOW_STYLE_FUSION = "fusion";
    public static final String DEFAULT_GLOW_STYLE = GLOW_STYLE_FUSION;
    public static final String ACTION_GLOW_STYLE_CHANGED = "io.github.an8andex.hyperdigest.GLOW_STYLE_CHANGED";
    public static final String EXTRA_FROM_SYSTEM_SETTINGS = "localai_from_system_settings";
    public static final String LAUNCHER_ALIAS_CLASS = "io.github.an8andex.hyperdigest.MainActivityLauncher";
    // A running system_server hook must report its own build, even after an APK upgrade.
    static final int MODULE_VERSION_CODE = ModuleVersion.CODE;
    static final String MODULE_VERSION_NAME = ModuleVersion.NAME;
    // Remote API contract (stable across the :inference IPC boundary).
    public static final String KEY_API_URL = "api_url";
    public static final String KEY_API_KEY = "api_key";
    public static final String KEY_API_KEY_SET = "api_key_set";
    public static final String KEY_API_URL_SET = "api_url_set";
    public static final String KEY_API_MODEL_SET = "api_model_set";
    public static final String KEY_API_PROMPT_SET = "api_prompt_set";
    public static final String KEY_LOCAL_MODEL_RUNNING = "local_model_running";
    public static final String KEY_API_MODEL = "api_model";
    public static final String KEY_API_PROMPT = "api_prompt";
    public static final String KEY_API_MAX_TOKENS = "api_max_tokens";
    public static final String KEY_API_TEMPERATURE = "api_temperature";
    public static final String KEY_API_NO_THINK = "api_no_think";
    /** Opt-in test switch: mask codes, phones, emails, ID and bank cards before third-party API calls. */
    public static final String KEY_API_PRIVACY_MASK = "api_privacy_mask";
    public static final String KEY_SUMMARY_READY = "summary_ready";
    public static final String KEY_SUMMARY_REVISION = "summary_revision";
    public static final String METHOD_GET_API_CONFIG = "get_api_config";
    public static final String METHOD_SET_API_CONFIG = "set_api_config";
    public static final String METHOD_START_SUMMARY_TEST = "start_summary_test";
    public static final String METHOD_GET_SUMMARY_TEST = "get_summary_test";
    public static final String METHOD_REPORT_SUMMARY_TEST = "report_summary_test";
    public static final int DEFAULT_API_MAX_TOKENS = 256;
    public static final float DEFAULT_API_TEMPERATURE = 0.3f;
    public static final boolean DEFAULT_API_NO_THINK = true;
    public static final boolean DEFAULT_API_PRIVACY_MASK = false;
    public static final long DEFAULT_SUMMARY_REVISION = 0L;
    public static final int API_MAX_TOKENS_LIMIT = 2048;

    // Beta idle-window batching. All switches default to off so existing behavior is unchanged.
    public static final String KEY_BETA_IDLE_ENABLED = "beta_idle_enabled";
    public static final boolean DEFAULT_BETA_IDLE_ENABLED = false;
    public static final String KEY_BETA_IDLE_CLASSIFY = "beta_idle_classify";
    public static final boolean DEFAULT_BETA_IDLE_CLASSIFY = false;
    public static final String KEY_BETA_IDLE_KEYWORDS_ENABLED = "beta_idle_keywords_enabled";
    public static final boolean DEFAULT_BETA_IDLE_KEYWORDS_ENABLED = true;
    public static final String KEY_BETA_IDLE_KEYWORDS = "beta_idle_keywords";
    public static final String KEY_BETA_IDLE_MAX_WAIT_HOURS = "beta_idle_max_wait_hours";
    public static final int DEFAULT_BETA_IDLE_MAX_WAIT_HOURS = 0;
    public static final String KEY_BETA_IDLE_MAX_BACKLOG = "beta_idle_max_backlog";
    public static final int DEFAULT_BETA_IDLE_MAX_BACKLOG = 0;
    // Derived state shared with system_server through get_config.
    public static final String KEY_BETA_IDLE_LEARNED = "beta_idle_learned";
    public static final String KEY_BETA_IDLE_WINDOW_START = "beta_idle_window_start";
    public static final String KEY_BETA_IDLE_WINDOW_HOURS = "beta_idle_window_hours";
    public static final String KEY_BETA_IDLE_PROGRESS_HOURS = "beta_idle_progress_hours";
    public static final String KEY_BETA_IDLE_SAMPLE_COUNT = "beta_idle_sample_count";
    public static final String KEY_BETA_IDLE_EFFECTIVE_WAIT = "beta_idle_effective_wait_hours";
    public static final String KEY_BETA_IDLE_EFFECTIVE_BACKLOG = "beta_idle_effective_backlog";
    // Provider-only persisted learning state and IPC names.
    static final String KEY_BETA_IDLE_BUCKETS = "beta_idle_buckets";
    static final String KEY_BETA_IDLE_FIRST_AT = "beta_idle_first_at";
    static final String KEY_BETA_IDLE_MESSAGE_BUCKETS = "beta_idle_message_buckets";
    static final String KEY_BETA_IDLE_MESSAGE_TOTAL = "beta_idle_message_total";
    static final String KEY_BETA_IDLE_PROMOTION_TOTAL = "beta_idle_promotion_total";
    public static final String METHOD_GET_IDLE_LEARNING = "get_idle_learning";
    public static final String METHOD_RESET_IDLE_LEARNING = "reset_idle_learning";
    public static final String METHOD_REPORT_IDLE_ACTIVITY = "report_idle_activity";
    public static final String METHOD_BETA_IDLE_TRIP = "beta_idle_trip";

    // App update channel, QQ invite prompt and digest history.
    public static final String KEY_UPDATE_CHANNEL = "update_channel";
    public static final String UPDATE_CHANNEL_STABLE = "stable";
    public static final String UPDATE_CHANNEL_BETA = "beta";
    public static final String KEY_UPDATE_AUTO_CHECK = "update_auto_check";
    public static final boolean DEFAULT_UPDATE_AUTO_CHECK = true;
    public static final String KEY_QQ_GROUP_LAST_SHOWN_MS = "qq_group_last_shown_ms";
    public static final String QQ_GROUP_NUMBER = "760194073";
    public static final long QQ_GROUP_INVITE_INTERVAL_MS = 4L * 60L * 60L * 1000L;
    public static final String METHOD_GET_DIGEST_HISTORY = "get_digest_history";
    public static final String METHOD_CLEAR_DIGEST_HISTORY = "clear_digest_history";
    public static final String KEY_DIGEST_HISTORY = "digest_history";

    // Adaptive AI glow and periodic message digest (2.8.5beta2).
    public static final String KEY_AI_GLOW_ENABLED = "ai_glow_enabled";
    public static final boolean DEFAULT_AI_GLOW_ENABLED = true;
    public static final String KEY_DIGEST_ENABLED = "digest_enabled";
    public static final boolean DEFAULT_DIGEST_ENABLED = false;
    public static final String KEY_DIGEST_TIMES = "digest_times";
    public static final String DEFAULT_DIGEST_TIMES = "21:00";
    public static final String KEY_DIGEST_INCLUDE_PROMOTIONS = "digest_include_promotions";
    public static final boolean DEFAULT_DIGEST_INCLUDE_PROMOTIONS = false;
    public static final String KEY_DIGEST_LAST_AT = "digest_last_at";
    public static final String KEY_DIGEST_LAST_COUNT = "digest_last_count";
    public static final String ACTION_DIGEST_NOW = "io.github.an8andex.hyperdigest.DIGEST_NOW";
    public static final String METHOD_SUMMARIZE_DIGEST = "summarize_digest";
    public static final String METHOD_POST_DIGEST = "post_digest";
    public static final String DEFAULT_BETA_IDLE_KEYWORDS =
            "验证码\n取件码\n快递\n医院\n航班\n延误\n紧急\n报警\n银行\n支付\n扣款\n退款\n转账"
                    + "\nverification code\npassword\notp";
    static final String KEY_MODEL_READY = "model_ready";
    static final String KEY_ENGINE_LOADED = "engine_loaded";
    static final String KEY_ENGINE_LOADING = "engine_loading";
    static final String KEY_ACTIVE_BACKEND = "active_backend";
    static final String KEY_HEXAGON_ARCH = "hexagon_arch";
    static final String KEY_HEXAGON_SUPPORTED = "hexagon_supported";
    static final String KEY_BACKEND_FALLBACK_REASON = "backend_fallback_reason";
    static final String KEY_SYSTEM_HOOK_ACTIVE = "system_hook_active";
    static final String KEY_SYSTEM_HOOK_VERSION_CODE = "system_hook_version_code";
    static final String KEY_SYSTEM_HOOK_FRAMEWORK = "system_hook_framework";
    static final String KEY_RESET_PRELOAD = "preload";
    static final String KEY_CLEAR_TRIPPED_BACKENDS = "clear_tripped_backends";
    static final String STATUS_RESTARTING = "2";
    static final int HEXAGON_ARCH_V75 = 0x75;
    static final int MIN_AUTO_HEXAGON_ARCH = 0x79;
    static final String METHOD_REPORT_HOOK_ACTIVE = "report_hook_active";
    static final String METHOD_BEGIN_LOG_EXPORT = "begin_log_export";
    static final String METHOD_REPORT_PROCESS_LOGS = "report_process_logs";
    static final String METHOD_FINISH_LOG_EXPORT = "finish_log_export";
    public static final String ACTION_PING_SYSTEM_HOOK = "io.github.an8andex.hyperdigest.PING_SYSTEM_HOOK";
    public static final String ACTION_DUMP_LOGS = "io.github.an8andex.hyperdigest.DUMP_LOGS";
    static final String EXTRA_LOG_REQUEST_ID = "localai_log_request_id";
    static final String KEY_LOG_REQUEST_ID = "log_request_id";
    static final String KEY_LOG_PROCESS = "log_process";
    static final String KEY_LOG_PID = "log_pid";
    static final String KEY_LOG_ENTRIES = "log_entries";
    static final String KEY_LOG_DROPPED = "log_dropped";
    static final String KEY_LOG_TEXT = "log_text";
    static final String KEY_INFERENCE_PID = "inference_pid";
    static final String KEY_INFERENCE_FILE_LOGS = "inference_file_logs";
    static final String KEY_INFERENCE_RING_LOGS = "inference_ring_logs";
    static final String KEY_INFERENCE_DIAGNOSTICS = "inference_diagnostics";
    static final String KEY_PROCESS_LOG_BUNDLE = "process_log_bundle";
    static final String ACTION_HOOK_STATE_CHANGED = "io.github.an8andex.hyperdigest.HOOK_STATE_CHANGED";
    static final String ACTION_ENGINE_STATE_CHANGED = "io.github.an8andex.hyperdigest.ENGINE_STATE_CHANGED";

    public static final int DEFAULT_MIN_LENGTH = 15;

    static String sanitizeGlowStyle(String raw) {
        // Legacy xiaoai and nebula settings both converge to the unified palette.
        return GLOW_STYLE_FUSION;
    }

    static boolean isXiaoAiGlow(String raw) {
        // The historical boolean API now selects the unified palette path.
        return true;
    }

    static int sanitizeRecapMinLength(int value) {
        for (int option : RECAP_MIN_LENGTH_OPTIONS) {
            if (option == value) return option;
        }
        return DEFAULT_RECAP_MIN_LENGTH;
    }

    /** Default channel follows the installed build: beta/debug -> beta, stable -> stable. */
    static String defaultUpdateChannel() {
        String name = ModuleVersion.NAME == null ? "" : ModuleVersion.NAME.toLowerCase(Locale.ROOT);
        return name.contains("beta") || name.contains("alpha") || name.contains("pre")
                || name.contains("rc") || name.endsWith("-debug")
                ? UPDATE_CHANNEL_BETA : UPDATE_CHANNEL_STABLE;
    }

    static String sanitizeUpdateChannel(String raw) {
        if (UPDATE_CHANNEL_STABLE.equals(raw) || UPDATE_CHANNEL_BETA.equals(raw)) return raw;
        return defaultUpdateChannel();
    }

    static String sanitizeInferenceEngine(String raw) {
        if (isRemoteBackend(raw)) return INFERENCE_BACKEND_REMOTE;
        return isMimoBackend(raw) && supportsMimoBackend()
                ? INFERENCE_BACKEND_MIMO : DEFAULT_INFERENCE_ENGINE;
    }

    static boolean isRemoteBackend(String raw) {
        return INFERENCE_BACKEND_REMOTE.equals(raw);
    }

    /** Local MNN weights are only used by the bundled engine. */
    static boolean runsLocalModel(String raw) {
        return INFERENCE_BACKEND_MNN.equals(sanitizeInferenceEngine(raw));
    }

    static String inferenceEngineLabel(String raw) {
        String engine = sanitizeInferenceEngine(raw);
        if (isRemoteBackend(engine)) return Messages.ENGINE_REMOTE.get();
        return isMimoBackend(engine) ? Messages.XIAOMI_MODEL.get() : Messages.LOCAL_MNN.get();
    }

    static boolean supportsMimoBackend() {
        return isSystemModelDevice(Build.MANUFACTURER, Build.DEVICE,
                Build.SOC_MODEL, Build.HARDWARE, Build.BOARD);
    }

    static boolean isSystemModelDevice(String manufacturer, String device, String... platformIds) {
        return isXringDevice(manufacturer, device, platformIds)
                || isXiaomi18SeriesDevice(manufacturer, device, platformIds);
    }

    static boolean usesQualcommMimoClassifier(String backend) {
        return usesQualcommMimoClassifier(backend, Build.MANUFACTURER, Build.DEVICE,
                Build.SOC_MODEL, Build.HARDWARE, Build.BOARD);
    }

    static boolean usesQualcommMimoClassifier(String backend, String manufacturer, String device,
            String... platformIds) {
        return isMimoBackend(backend)
                && !isXringDevice(manufacturer, device, platformIds)
                && isXiaomi18SeriesDevice(manufacturer, device, platformIds);
    }

    static boolean isXiaomi18SeriesDevice(String manufacturer, String device, String... platformIds) {
        if (!"Xiaomi".equalsIgnoreCase(manufacturer)) return false;
        for (String platformId : platformIds) {
            if (platformId == null) continue;
            String id = platformId.trim().toLowerCase(Locale.ROOT);
            if (id.startsWith("sm8950") || id.startsWith("sm8975")
                    || id.startsWith("qcom8950") || id.startsWith("qcom8975")
                    || id.startsWith("qcom_qnn_8950") || id.startsWith("qcom_qnn_8975")
                    || id.equals("8ee6") || id.contains("snapdragon 8 elite extreme gen 6")) {
                return true;
            }
        }
        // Xiaomi 18 series devices can report a generic board such as "art" or a shared SM8850
        // identifier on some builds: hongkong is 18 Pro (SM8950), madrid is 18 Pro Max (8EE6/SM8975).
        if (device == null) return false;
        return switch (device) {
            case "hongkong", "madrid" -> true;
            default -> false;
        };
    }

    static boolean isXringDevice(String manufacturer, String device, String... platformIds) {
        if (!"Xiaomi".equalsIgnoreCase(manufacturer)) return false;
        for (String platformId : platformIds) {
            if (platformId == null) continue;
            String id = platformId.trim().toLowerCase(Locale.ROOT);
            if (id.equals("o1_asic") || id.equals("o3")
                    || id.equals("xring") || id.startsWith("xring ")
                    || id.startsWith("xring_") || id.startsWith("xring-")
                    || id.startsWith("xiaomi xring ") || id.startsWith("玄戒")) {
                return true;
            }
        }
        // Known XRING devices can report generic platform IDs on some builds.
        if (device == null) return false;
        return switch (device) {
            case "dijun", "jinghu", "violin", "lhasa", "yingtian" -> true;
            default -> false;
        };
    }

    static boolean isMimoBackend(String raw) {
        return INFERENCE_BACKEND_MIMO.equals(raw);
    }

    static String sanitizeInferenceBackend(String raw) {
        if (BACKEND_HEXAGON.equals(raw) || BACKEND_VULKAN.equals(raw) || BACKEND_CPU.equals(raw)) {
            return raw;
        }
        return BACKEND_AUTO;
    }

    static String backendShortLabel(String backend) {
        return switch (sanitizeInferenceBackend(backend)) {
            case BACKEND_HEXAGON -> "Hexagon NPU";
            case BACKEND_VULKAN -> "Vulkan GPU";
            case BACKEND_CPU -> "CPU";
            default -> Messages.AUTO.get();
        };
    }

    static boolean isHexagonAutoVerified(int arch) {
        return arch == HEXAGON_ARCH_V75 || arch >= MIN_AUTO_HEXAGON_ARCH;
    }

    static String formatActiveBackendLabel(String activeBackend, int hexagonArch) {
        if (activeBackend == null || activeBackend.isEmpty()) return "";
        return switch (activeBackend) {
            case BACKEND_HEXAGON -> hexagonArch > 0
                    ? String.format(java.util.Locale.ROOT, "Hexagon NPU (v%02x)", hexagonArch)
                    : "Hexagon NPU";
            case BACKEND_VULKAN -> "Vulkan GPU";
            case BACKEND_CPU -> "CPU";
            default -> activeBackend;
        };
    }

    private Config() {}
}
