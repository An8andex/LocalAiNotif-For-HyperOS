package io.github.an8andex.hyperdigest;

import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.ServiceConnection;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.IBinder;
import android.os.Parcelable;
import android.os.SystemClock;

import java.io.File;
import java.lang.reflect.Method;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/** Uses the installed Taiyi service to load the device's own F1 plug-in. */
final class F1CreationClient {
    static final String TAG = "LocalAiNotif-F1";
    static final String PROCESS = MiMoProtocol.AI_SERVICE_PACKAGE + ":creation";
    static final String REQUEST_TYPE = "com.xiaomi.taiyi.sdk.transfer.data.AIRequest";
    static final String RESPONSE_TYPE = "com.xiaomi.taiyi.sdk.transfer.data.AIResponse";
    static final String GENERATE_METHOD = "io.github.an8andex.hyperdigest.generateF1";
    private static final String KEY_PROMPT = "localainotif_prompt";
    private static final String KEY_INSTRUCTION = "localainotif_instruction";
    private static final String KEY_DEADLINE = "localainotif_elapsed_deadline";
    private static final String KEY_MAX_STEPS = "localainotif_max_steps";
    static final String KEY_RESULT = "localainotif_f1_result";
    static final String KEY_FAILURE = "localainotif_f1_failure";
    static final int MAX_PROMPT_CHARS = 4096;
    static final int MAX_INSTRUCTION_CHARS = 2048;
    private static final long MAX_REQUEST_MS = 90_000L;
    private static final String SERVICE = "com.xiaomi.aiservice.multiprocess.CreationService";
    private static final String ACTION = "com.xiaomi.aiservice.multiprocess.CREATION";
    private static final String CORE = "com.xiaomi.taiyi.sdk.transfer.core.";
    private static final String F1_API = "creation";
    private static final String F1_ABILITY = "creation_f1";
    private static final long SERVICE_VERSION = 402017;
    private static final long BIND_TIMEOUT_MS = 5_000L;

    private F1CreationClient() {}

    record RequestBody(String prompt, String instruction, int maxSteps, long deadline) {
        void writeTo(Object body) throws ReflectiveOperationException {
            // Taiyi parcels the Bundle. AIBody.jsonSource is process-local.
            put(body, "putString", String.class, KEY_PROMPT, prompt);
            put(body, "putString", String.class, KEY_INSTRUCTION, instruction);
            put(body, "putInt", int.class, KEY_MAX_STEPS, maxSteps);
            put(body, "putLong", long.class, KEY_DEADLINE, deadline);
        }

        static RequestBody readFrom(Object body) throws ReflectiveOperationException {
            return new RequestBody(getString(body, KEY_PROMPT), getString(body, KEY_INSTRUCTION),
                    (int) get(body, "getInt", int.class, KEY_MAX_STEPS, 0),
                    (long) get(body, "getLong", long.class, KEY_DEADLINE, 0L));
        }
    }

    static boolean supportsDevice(String device, long version) {
        return "dijun".equals(device) && version == SERVICE_VERSION;
    }

    static boolean isAvailable(Context context) {
        if (!"dijun".equals(Build.DEVICE)) return false;
        try {
            long version = context.getPackageManager().getPackageInfo(
                    MiMoProtocol.AI_SERVICE_PACKAGE, 0).getLongVersionCode();
            File taiyi = new File(context.createDeviceProtectedStorageContext().getDataDir(), "taiyi");
            return supportsDevice(Build.DEVICE, version)
                    && new File(taiyi, "model/llm_f1/4/LLMModelConfig").isFile()
                    && new File(taiyi, "model/llm_f1/4/MILM/utils/cot.json").isFile()
                    && new File(taiyi, "plugin/creation_f1/1/plugin-creation-creation_f1-1.apk").isFile();
        } catch (PackageManager.NameNotFoundException | SecurityException ignored) {
            return false;
        }
    }

    static String generate(Context context, ClassLoader loader, String prompt, String instruction,
            int maxSteps, long deadline) throws Exception {
        if (!validRequest(prompt, instruction, maxSteps, requireTime(deadline))) {
            throw new Failure("invalid_request");
        }
        Class<?> requestType = loader.loadClass(REQUEST_TYPE);
        Parcelable serviceRequest = (Parcelable) requestType.getMethod(
                "createServiceRequest", Context.class).invoke(null, context);
        CompletableFuture<IBinder> connected = new CompletableFuture<>();
        ServiceConnection connection = new ServiceConnection() {
            @Override public void onServiceConnected(ComponentName name, IBinder binder) {
                connected.complete(binder);
            }
            @Override public void onServiceDisconnected(ComponentName name) {
                connected.completeExceptionally(new Failure("service_disconnected"));
            }
            @Override public void onNullBinding(ComponentName name) {
                connected.completeExceptionally(new Failure("service_null_binding"));
            }
            @Override public void onBindingDied(ComponentName name) {
                connected.completeExceptionally(new Failure("service_binding_died"));
            }
        };
        Intent intent = new Intent(ACTION).setClassName(MiMoProtocol.AI_SERVICE_PACKAGE, SERVICE)
                .setIdentifier(UUID.randomUUID().toString()).putExtra("request", serviceRequest);
        try {
            if (!context.bindService(intent, connection, Context.BIND_AUTO_CREATE)) {
                throw new Failure("service_bind_failed");
            }
            IBinder service = connected.get(Math.min(BIND_TIMEOUT_MS, requireTime(deadline)),
                    TimeUnit.MILLISECONDS);
            Class<?> managerType = loader.loadClass(CORE + "IAIManager");
            Object manager = loader.loadClass(CORE + "IAIManager$Stub")
                    .getMethod("asInterface", IBinder.class).invoke(null, service);
            Method createAbilityRequest = requestType.getMethod(
                    "createAbilityRequest", Context.class, String.class);
            Object loadRequest = createAbilityRequest.invoke(null, context, F1_API);
            Object loadHeaders = invoke(loadRequest, "getHeaders");
            invoke(loadHeaders, "setAbilityName", String.class, F1_ABILITY);
            invoke(loadHeaders, "setApiLevel", int.class, 1);
            Object loaded = managerType.getMethod("loadSync", requestType)
                    .invoke(manager, loadRequest);
            requireSuccess(loaded, "load");
            Object ability = invoke(loaded, "getAbility");
            Class<?> abilityType = loader.loadClass(CORE + "IAIAbility");
            if (ability == null || !F1_ABILITY.equals(abilityType.getMethod("name").invoke(ability))) {
                throw new Failure("unexpected_ability");
            }

            requireTime(deadline);
            Object request = createAbilityRequest.invoke(null, context, F1_API);
            Object headers = invoke(request, "getHeaders");
            invoke(headers, "setMethod", String.class, GENERATE_METHOD);
            new RequestBody(prompt, instruction, maxSteps, deadline).writeTo(invoke(request, "getBody"));
            Object response = abilityType.getMethod("execute", requestType).invoke(ability, request);
            requireTime(deadline);
            requireSuccess(response, "execute");
            Object responseBody = invoke(response, "getBody");
            String result = getString(responseBody, KEY_RESULT);
            if (result.isBlank()) {
                String reason = getString(responseBody, KEY_FAILURE);
                throw new Failure(reason.isEmpty() ? "no_module_response" : reason);
            }
            return result;
        } finally {
            try {
                context.unbindService(connection);
            } catch (IllegalArgumentException ignored) {
                // A failed bind may not have registered the connection.
            }
        }
    }

    static boolean validRequest(String source, String instruction, int steps, long remainingMs) {
        return source != null && !source.isBlank() && source.length() <= MAX_PROMPT_CHARS
                && instruction != null && !instruction.isBlank()
                && instruction.length() <= MAX_INSTRUCTION_CHARS
                && steps >= MiMoProtocol.MIN_MAX_TOKENS && steps <= MiMoProtocol.MAX_MAX_TOKENS
                && remainingMs > 0 && remainingMs <= MAX_REQUEST_MS;
    }

    private static void requireSuccess(Object response, String phase) throws Exception {
        int code = response == null ? -1 : (int) invoke(response, "getCode");
        if (code != 0) throw new Failure(phase + "_code_" + code);
    }

    static long requireTime(long deadline) throws TimeoutException {
        long remaining = deadline - SystemClock.elapsedRealtime();
        if (remaining <= 0) throw new TimeoutException();
        return remaining;
    }

    static Object invoke(Object target, String name) throws ReflectiveOperationException {
        return target.getClass().getMethod(name).invoke(target);
    }

    private static void invoke(Object target, String name, Class<?> type, Object value)
            throws ReflectiveOperationException {
        target.getClass().getMethod(name, type).invoke(target, value);
    }

    static void put(Object body, String method, Class<?> type, String key, Object value)
            throws ReflectiveOperationException {
        body.getClass().getMethod(method, String.class, type).invoke(body, key, value);
    }

    static Object get(Object body, String method, Class<?> type, String key, Object fallback)
            throws ReflectiveOperationException {
        return body.getClass().getMethod(method, String.class, type).invoke(body, key, fallback);
    }

    static String getString(Object body, String key) throws ReflectiveOperationException {
        Object value = get(body, "getString", String.class, key, "");
        return value instanceof String text ? text : "";
    }

    static final class Failure extends Exception {
        Failure(String reason) {
            super(reason.matches("[a-z0-9_-]{1,64}") ? reason : "vendor_failure");
        }
    }
}
