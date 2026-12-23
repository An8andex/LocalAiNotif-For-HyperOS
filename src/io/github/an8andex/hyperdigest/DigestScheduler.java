package io.github.an8andex.hyperdigest;

import android.app.AlarmManager;
import android.content.Context;
import android.os.Handler;
import android.os.SystemClock;

/** One-shot wakeup scheduling for the fixed-time message digest. */
final class DigestScheduler implements AlarmManager.OnAlarmListener {
    private final Handler handler;
    private final AlarmManager alarms;
    private final Runnable callback;
    private boolean armed;
    private volatile boolean disposed;

    DigestScheduler(Context context, Handler handler, Runnable callback) {
        this.handler = handler;
        this.alarms = context.getSystemService(AlarmManager.class);
        this.callback = callback;
    }

    void schedule(long triggerWallMs) {
        if (disposed) return;
        cancel();
        if (triggerWallMs <= 0) return;
        long delay = Math.max(1_000L, triggerWallMs - System.currentTimeMillis());
        long due = SystemClock.elapsedRealtime() + delay;
        try {
            alarms.setExact(AlarmManager.ELAPSED_REALTIME_WAKEUP, due,
                    "LocalAiNotifDigest", this, handler);
            armed = true;
        } catch (Throwable exactFailure) {
            try {
                alarms.set(AlarmManager.ELAPSED_REALTIME_WAKEUP, due,
                        "LocalAiNotifDigest", this, handler);
                armed = true;
            } catch (Throwable ignored) {
                DiagnosticLog.w("LocalAiNotif", "Could not schedule digest alarm", exactFailure);
            }
        }
    }

    void cancel() {
        if (!armed) return;
        armed = false;
        try {
            alarms.cancel(this);
        } catch (Throwable ignored) {
        }
    }

    void shutdown() {
        disposed = true;
        cancel();
    }

    @Override
    public void onAlarm() {
        armed = false;
        if (!disposed && callback != null) handler.post(callback);
    }
}
