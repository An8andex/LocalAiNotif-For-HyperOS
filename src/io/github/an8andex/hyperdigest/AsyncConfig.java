package io.github.an8andex.hyperdigest;

import android.os.Bundle;
import android.os.Handler;

import java.util.Map;
import java.util.concurrent.Executor;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Supplier;

/** State is owned by the handler; only the provider query runs on the executor. */
final class AsyncConfig implements Supplier<Bundle> {
    private static final String TAG = "LocalAiNotif";
    private final Handler handler;
    private final Executor executor;
    private final Supplier<Bundle> query;
    private final Runnable updated;
    private Bundle cached = new Bundle();
    private boolean loading;
    private boolean dirty;
    private static final long[] RETRY_DELAYS_MS = {2_000L, 5_000L, 15_000L};
    /** After the scripted steps keep backing off, but never stop: the provider process may not
     *  exist yet (it starts with the module app) and a reboot must not disable the module. */
    private static final long MAX_RETRY_DELAY_MS = 60_000L;
    private int retryIndex;
    private final Runnable retry = this::refresh;
    /** Invoked when a refresh produced no snapshot so the host can start the provider process. */
    private Runnable onFailure = () -> {};
    /** Locally mirrored values that win over provider snapshots until their sync is acknowledged. */
    private final ConfigOverrides localOverrides = new ConfigOverrides();
    private final AtomicLong nextOverrideToken = new AtomicLong();

    AsyncConfig(Handler handler, Executor executor, Supplier<Bundle> query, Runnable updated) {
        this.handler = handler;
        this.executor = executor;
        this.query = query;
        this.updated = updated;
    }

    @Override
    public Bundle get() {
        return cached;
    }

    void setOnFailure(Runnable action) {
        onFailure = action == null ? () -> {} : action;
    }

    /**
     * Updates an entry in the handler-owned snapshot when system_server mirrors state locally.
     * The value also overrides provider snapshots (including queries already in flight) until the
     * returned callback runs; call it from any thread once the provider write has been attempted.
     * All snapshot and override bookkeeping is marshalled to the handler thread.
     */
    Runnable putBooleanLocal(String key, boolean value) {
        long token = nextOverrideToken.incrementAndGet();
        // Apply the mirror synchronously when already on the handler thread (the provider's normal
        // path) so callers observe the local value immediately; otherwise queue one ordered task.
        if (ownsThread()) {
            applyMirror(key, value, token);
            return () -> releaseMirror(key, token);
        }
        handler.post(() -> applyMirror(key, value, token));
        return () -> handler.post(() -> releaseMirror(key, token));
    }

    private boolean ownsThread() {
        return handler.getLooper() == android.os.Looper.myLooper();
    }

    private void applyMirror(String key, boolean value, long token) {
        if (!localOverrides.apply(key, value, token)) return;
        Bundle next = new Bundle(cached);
        next.putBoolean(key, value);
        cached = next;
    }

    private void releaseMirror(String key, long token) {
        if (!ownsThread()) {
            handler.post(() -> releaseMirror(key, token));
            return;
        }
        if (!localOverrides.release(key, token)) return;
        // Any query already in flight may have read the provider before our sync committed.
        if (loading) dirty = true;
    }

    private volatile boolean disposed;

    void refresh() {
        if (disposed) return;
        handler.removeCallbacks(retry);
        if (loading) {
            dirty = true;
            return;
        }
        loading = true;
        try {
            executor.execute(() -> {
                Bundle result = null;
                try {
                    result = query.get();
                } catch (Exception e) {
                    DiagnosticLog.w(TAG, "Failed to refresh configuration", e);
                }
                Bundle value = result;
                handler.post(() -> {
                    loading = false;
                    if (disposed) return;
                    if (dirty) {
                        dirty = false;
                        refresh();
                        return;
                    }
                    if (value == null) {
                        try {
                            onFailure.run();
                        } catch (Throwable ignored) {
                        }
                        long delay = retryIndex < RETRY_DELAYS_MS.length
                                ? RETRY_DELAYS_MS[retryIndex]
                                : Math.min(MAX_RETRY_DELAY_MS,
                                        RETRY_DELAYS_MS[RETRY_DELAYS_MS.length - 1] << (retryIndex - RETRY_DELAYS_MS.length + 1));
                        retryIndex = Math.min(retryIndex + 1, 12);
                        handler.postDelayed(retry, delay);
                        return;
                    }
                    retryIndex = 0;
                    Bundle next = new Bundle(value);
                    for (Map.Entry<String, Boolean> local : localOverrides.snapshot().entrySet()) {
                        next.putBoolean(local.getKey(), local.getValue());
                    }
                    cached = next;
                    updated.run();
                });
            });
        } catch (RuntimeException rejected) {
            loading = false;
        }
    }

    void shutdown() {
        disposed = true;
        handler.removeCallbacks(retry);
        if (executor instanceof ExecutorService service) {
            service.shutdownNow();
        }
    }
}
