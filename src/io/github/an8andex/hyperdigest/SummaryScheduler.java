package io.github.an8andex.hyperdigest;

import android.app.AlarmManager;
import android.content.Context;
import android.os.Bundle;
import android.os.Handler;
import android.os.PowerManager;
import android.os.SystemClock;

import java.util.function.IntFunction;
import java.util.function.Supplier;

final class SummaryScheduler implements AlarmManager.OnAlarmListener {
    private final Handler handler;
    private final AlarmManager alarms;
    private final PowerManager power;
    private final Supplier<Bundle> config;
    private final IntFunction<Runnable> prepareDispatch;
    private long readySince = -1;
    private volatile boolean disposed;
    private boolean alarmArmed;

    SummaryScheduler(Context context, Handler handler, Supplier<Bundle> config,
            IntFunction<Runnable> prepareDispatch) {
        this.handler = handler;
        this.alarms = context.getSystemService(AlarmManager.class);
        this.power = context.getSystemService(PowerManager.class);
        this.config = config;
        this.prepareDispatch = prepareDispatch;
    }

    void refresh() {
        if (!disposed) handler.post(this::schedule);
    }

    void shutdown() {
        disposed = true;
        cancelAlarmIfArmed();
    }

    @Override
    public void onAlarm() {
        synchronized (this) {
            alarmArmed = false;
        }
        schedule();
    }

    private synchronized void cancelAlarmIfArmed() {
        if (!alarmArmed) return;
        alarmArmed = false;
        try {
            alarms.cancel(this);
        } catch (Throwable ignored) {
        }
    }

    private void schedule() {
        if (disposed) return;
        Bundle settings = config.get();
        if (settings == null) settings = new Bundle();
        boolean screenOn = settings.getBoolean(Config.KEY_SUMMARIZE_SCREEN_ON,
                Config.DEFAULT_SUMMARIZE_SCREEN_ON);
        int threshold = Math.max(1, settings.getInt(Config.KEY_NOTIFICATION_THRESHOLD,
                Config.DEFAULT_NOTIFICATION_THRESHOLD));
        long waitMillis = Math.max(0, settings.getInt(Config.KEY_WAIT_SECONDS,
                Config.DEFAULT_WAIT_SECONDS)) * 1000L;

        cancelAlarmIfArmed();
        Runnable dispatch = prepareDispatch.apply(threshold);
        if (disposed || dispatch == null || (!screenOn && power.isInteractive())) {
            readySince = -1;
            return;
        }

        long now = SystemClock.elapsedRealtime();
        if (readySince < 0) readySince = now;
        long due = readySince + waitMillis;
        if (due <= now) {
            readySince = -1;
            dispatch.run();
        } else {
            armAlarm(due);
        }
    }

    // Serialize registration with teardown, keeping notification collection outside the lock.
    private synchronized void armAlarm(long due) {
        if (disposed) return;
        try {
            alarms.setExact(AlarmManager.ELAPSED_REALTIME_WAKEUP, due, "LocalAiNotif", this, handler);
        } catch (Throwable exactFailure) {
            try {
                alarms.set(AlarmManager.ELAPSED_REALTIME_WAKEUP, due, "LocalAiNotif", this, handler);
            } catch (Throwable ignored) {
                DiagnosticLog.w("LocalAiNotif", "Could not schedule summary alarm", exactFailure);
                return;
            }
        }
        alarmArmed = true;
    }
}
