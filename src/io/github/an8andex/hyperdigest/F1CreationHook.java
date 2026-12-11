package io.github.an8andex.hyperdigest;

import android.app.Application;
import android.os.Binder;
import android.os.Build;
import android.os.Handler;
import android.os.Process;
import android.os.SystemClock;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import io.github.libxposed.api.XposedModule;

/** Executes F1 requests on the installed CreationPlugin's model executor. */
final class F1CreationHook {
    private static final String PLUGIN = "com.xiaomi.taiyi.plugin.creation.CreationPlugin";
    private static final String HOST_PLUGIN = "com.xiaomi.taiyi.plugin.api.AIPlugin";
    private static final int MAX_OUTPUT_CHARS = 8192;
    private static final long MODEL_IDLE_MS = 180_000L;

    private F1CreationHook() {}

    static void install(XposedModule module, ClassLoader loader) {
        if (!"dijun".equals(Build.DEVICE)
                || !F1CreationClient.PROCESS.equals(Application.getProcessName())) return;
        try {
            Class<?> base = loader.loadClass(HOST_PLUGIN);
            Class<?> requestType = loader.loadClass(F1CreationClient.REQUEST_TYPE);
            Class<?> responseType = loader.loadClass(F1CreationClient.RESPONSE_TYPE);
            Method process = base.getDeclaredMethod("process", requestType, responseType);
            module.hook(process).intercept(chain -> {
                Object plugin = chain.getThisObject();
                if (plugin == null || !PLUGIN.equals(plugin.getClass().getName())
                        || !sameUidBinderCall()) return chain.proceed();
                Object request = chain.getArg(0);
                Object headers = F1CreationClient.invoke(request, "getHeaders");
                if (!F1CreationClient.GENERATE_METHOD.equals(
                        F1CreationClient.invoke(headers, "getMethod"))) return chain.proceed();
                Object result = chain.proceed(); // Keep the system plug-in's activity accounting.
                handle(plugin, request, chain.getArg(1));
                return result;
            });
            DiagnosticLog.i(F1CreationClient.TAG, "Installed CreationPlugin inference hook");
        } catch (Throwable failure) {
            DiagnosticLog.w(F1CreationClient.TAG, "Could not hook CreationPlugin: "
                    + failure.getClass().getSimpleName());
        }
    }

    private static boolean sameUidBinderCall() {
        try {
            return Binder.getCallingUidOrThrow() == Process.myUid()
                    && Binder.getCallingPid() != Process.myPid();
        } catch (IllegalStateException ignored) {
            return false;
        }
    }

    private static void handle(Object plugin, Object request, Object response) {
        try {
            F1CreationClient.RequestBody body = F1CreationClient.RequestBody.readFrom(
                    F1CreationClient.invoke(request, "getBody"));
            Object responseBody = F1CreationClient.invoke(response, "getBody");
            long deadline = body.deadline();
            String answer = "";
            String failure = "";
            if (!F1CreationClient.validRequest(body.prompt(), body.instruction(),
                    body.maxSteps(), deadline - SystemClock.elapsedRealtime())) {
                failure = "invalid_request";
            } else {
                ExecutorService executor = (ExecutorService) call(plugin, "getExecutor");
                Future<String> task = executor.submit(
                        () -> generate(plugin, body));
                try {
                    answer = task.get(F1CreationClient.requireTime(deadline), TimeUnit.MILLISECONDS);
                    if (answer.isBlank()) failure = "empty_or_incomplete_result";
                } catch (TimeoutException timeout) {
                    task.cancel(false);
                    failure = "generation_timeout";
                } catch (InterruptedException interrupted) {
                    task.cancel(false);
                    Thread.currentThread().interrupt();
                    failure = "generation_interrupted";
                } catch (ExecutionException failed) {
                    Throwable cause = failed.getCause();
                    if (cause instanceof F1CreationClient.Failure) {
                        failure = cause.getMessage();
                    } else {
                        DiagnosticLog.w(F1CreationClient.TAG, "F1 native call failed: "
                                + cause.getClass().getSimpleName());
                        failure = "generation_failed";
                    }
                }
            }
            if (failure.isEmpty()) {
                F1CreationClient.put(responseBody, "putString", String.class,
                        F1CreationClient.KEY_RESULT, answer);
            } else {
                F1CreationClient.put(responseBody, "putString", String.class,
                        F1CreationClient.KEY_FAILURE, failure);
                DiagnosticLog.w(F1CreationClient.TAG, "CreationPlugin inference failed: " + failure);
            }
            response.getClass().getMethod("setCode", int.class).invoke(response, 0);
        } catch (Exception failure) {
            DiagnosticLog.w(F1CreationClient.TAG, "Could not process F1 request: "
                    + failure.getClass().getSimpleName());
        }
    }

    private static String generate(Object plugin, F1CreationClient.RequestBody body) throws Exception {
        long deadline = body.deadline();
        F1CreationClient.requireTime(deadline);
        Handler handler = (Handler) call(plugin, "getHandler");
        Runnable release = (Runnable) field(plugin, "releaseRunnable").get(plugin);
        Field running = field(plugin, "running");
        running.setBoolean(plugin, true);
        handler.removeCallbacks(release);
        try {
            call(plugin, "addWakeLock");
            Object init = method(plugin, "initModel", String.class).invoke(plugin, "cot");
            int code = (int) F1CreationClient.invoke(init, "getFirst");
            if (code != 0) {
                int detail = (int) F1CreationClient.invoke(init, "getSecond");
                throw new F1CreationClient.Failure("init_" + code + "_" + detail);
            }
            Object processor = field(plugin, "cotPreProcessor").get(plugin);
            String prompt = (String) processor.getClass()
                    .getMethod("process", String.class, String.class, boolean.class)
                    .invoke(processor, body.prompt(), body.instruction(), false);
            if (prompt == null || prompt.isBlank()) return "";
            F1CreationClient.requireTime(deadline);
            Object model = field(plugin, "model").get(plugin);
            Method prefill = model.getClass().getMethod("e", String.class);
            Method next = model.getClass().getMethod("b");
            Object part = prefill.invoke(model, prompt);
            StringBuilder output = new StringBuilder();
            for (int step = 0; step < body.maxSteps(); step++) {
                F1CreationClient.requireTime(deadline);
                String text = (String) F1CreationClient.invoke(part, "b");
                if (text == null || output.length() + text.length() > MAX_OUTPUT_CHARS) return "";
                output.append(text);
                if ((boolean) F1CreationClient.invoke(part, "a")) {
                    return finalAnswer(output.toString());
                }
                if (step + 1 < body.maxSteps()) part = next.invoke(model);
            }
            return "";
        } finally {
            running.setBoolean(plugin, false);
            try {
                call(plugin, "releaseWakeLock");
            } finally {
                handler.postDelayed(release, MODEL_IDLE_MS);
            }
        }
    }

    static String finalAnswer(String output) {
        int endOfThinking = output.lastIndexOf("</think>");
        if (output.lastIndexOf("<think>") > endOfThinking) return "";
        if (endOfThinking >= 0) {
            output = output.substring(endOfThinking + "</think>".length());
        }
        return MiMoWorker.cleanup(output);
    }

    private static Field field(Object target, String name) throws ReflectiveOperationException {
        Field field = target.getClass().getDeclaredField(name);
        field.setAccessible(true);
        return field;
    }

    private static Object call(Object target, String name) throws ReflectiveOperationException {
        return method(target, name).invoke(target);
    }

    private static Method method(Object target, String name, Class<?>... arguments)
            throws ReflectiveOperationException {
        Method method = target.getClass().getDeclaredMethod(name, arguments);
        method.setAccessible(true);
        return method;
    }
}
