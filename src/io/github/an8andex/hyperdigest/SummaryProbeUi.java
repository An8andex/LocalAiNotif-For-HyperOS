package io.github.an8andex.hyperdigest;

import android.Manifest;
import android.app.Activity;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.content.Context;
import android.content.pm.PackageManager;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.widget.Toast;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Posts a real synthetic notification and observes the provider's result. */
final class SummaryProbeUi {
    private static final int REQUEST_NOTIFICATIONS = 4317;
    private static final long POLL_MS = 700L;
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static final ExecutorService WORKER = Executors.newSingleThreadExecutor(r -> {
        Thread thread = new Thread(r, "LocalAiNotif-summary-probe");
        thread.setDaemon(true);
        return thread;
    });

    /** Implemented by every settings page that offers the self-test row. */
    interface Host {
        Activity activity();

        void setProbeBusy(boolean running);
    }

    // Main-thread state. The run and its cleanup survive settings-page recreation.
    private static Host page;
    private static boolean permissionPending;
    private static Probe active;

    private record Probe(Context context, String token, long deadline, String startError) {}

    private SummaryProbeUi() {}

    static void attach(Host host) {
        page = host;
        updateButton();
    }

    static void detach(Host host) {
        if (page != host) return;
        page = null;
        if (!host.activity().isChangingConfigurations()) permissionPending = false;
    }

    static void run(Host host) {
        if (!live(host) || active != null || permissionPending) return;
        Activity activity = host.activity();
        if (activity.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            permissionPending = true;
            updateButton();
            activity.requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, REQUEST_NOTIFICATIONS);
            return;
        }
        start(host);
    }

    static void onPermissionResult(Host host, int requestCode, int[] grantResults) {
        if (requestCode != REQUEST_NOTIFICATIONS) return;
        permissionPending = false;
        updateButton();
        if (!live(host)) return;
        if (grantResults.length > 0 && grantResults[0] == PackageManager.PERMISSION_GRANTED) {
            start(host);
        } else {
            toast(host, "通知权限未开启，测试未发送");
        }
    }

    private static void start(Host host) {
        if (active != null) return;
        Context app = host.activity().getApplicationContext();
        Probe starting = new Probe(app, null, 0, null);
        active = starting;
        updateButton();
        WORKER.execute(() -> {
            Probe posted = post(app);
            MAIN.post(() -> {
                if (active != starting) return;
                if (posted.startError() != null) {
                    finish(starting, posted.startError(), false);
                } else {
                    active = posted;
                    poll(posted);
                }
            });
        });
    }

    private static Probe post(Context app) {
        NotificationManager nm = app.getSystemService(NotificationManager.class);
        if (nm == null) return startError(app, "通知服务不可用");
        String token = null;
        try {
            if (!nm.areNotificationsEnabled()) return startError(app, "应用通知已关闭，测试未发送");
            NotificationChannel channel = nm.getNotificationChannel(SummaryProbeState.CHANNEL);
            if (channel == null) {
                channel = new NotificationChannel(SummaryProbeState.CHANNEL, "本地测试通知",
                        NotificationManager.IMPORTANCE_LOW);
                nm.createNotificationChannel(channel);
            } else if (channel.getImportance() == NotificationManager.IMPORTANCE_NONE) {
                return startError(app, "测试通知渠道已关闭，请在系统设置中开启");
            }
            Bundle started = call(app, Config.METHOD_START_SUMMARY_TEST, null);
            if (started == null || !"0".equals(started.getString("status"))) {
                return startError(app, started != null && "busy".equals(started.getString("reason"))
                        ? "已有一次摘要测试正在进行" : "测试启动失败");
            }
            token = started.getString(SummaryProbeState.TOKEN);
            long deadline = started.getLong(SummaryProbeState.DEADLINE);
            if (token == null || token.length() != 36) return startError(app, "测试启动失败");
            long remaining = deadline - SystemClock.elapsedRealtime();
            if (remaining <= 0) return startError(app, "测试已超时，通知未发送");
            String body = SummaryProbeState.body(token);
            Bundle extras = new Bundle();
            extras.putString(SummaryProbeState.EXTRA_TOKEN, token);
            Notification notification = new Notification.Builder(app, SummaryProbeState.CHANNEL)
                    .setExtras(extras)
                    .setSmallIcon(android.R.drawable.ic_dialog_info)
                    .setContentTitle(SummaryProbeState.TITLE)
                    .setContentText(body)
                    .setStyle(new Notification.BigTextStyle().bigText(body))
                    .setLocalOnly(true).setVisibility(Notification.VISIBILITY_PRIVATE)
                    .setOnlyAlertOnce(true).setTimeoutAfter(remaining + SummaryProbeState.DISPLAY_MS)
                    .build();
            nm.notify(token, SummaryProbeState.NOTIFICATION_ID, notification);
            return new Probe(app, token, deadline, null);
        } catch (RuntimeException failure) {
            if (token != null) {
                call(app, SummaryProbeState.METHOD_CANCEL, token);
                cancel(app, token);
            }
            return startError(app, "测试通知发送失败");
        }
    }

    private static void poll(Probe probe) {
        WORKER.execute(() -> {
            Bundle reply = call(probe.context(), Config.METHOD_GET_SUMMARY_TEST, probe.token());
            MAIN.post(() -> handleReply(probe, reply));
        });
    }

    private static void handleReply(Probe probe, Bundle reply) {
        if (active != probe) return;
        if (reply != null && !"0".equals(reply.getString("status"))) {
            finish(probe, "测试状态已失效，请重新测试", false);
            return;
        }
        String outcome = reply == null ? null : reply.getString(SummaryProbeState.OUTCOME);
        if (outcome != null) {
            finish(probe, switch (outcome) {
                case "SUCCESS" -> "测试成功，摘要已写回通知";
                case "NOT_OBSERVED" -> "测试超时，模块未收到测试通知，请检查 LSPosed 激活与作用域";
                case "DEADLINE" -> "测试超时，摘要未在期限内写回";
                case "RECORD_CHANGED" -> "测试失败，测试通知已关闭或更新";
                case "INFERENCE_FAILED" -> "测试失败，摘要引擎未返回有效摘要";
                case "WRITEBACK_FAILED" -> "测试失败，系统未能更新测试通知";
                case "POST_FAILED" -> "测试通知发送失败";
                default -> "测试状态已失效，请重新测试";
            }, "SUCCESS".equals(outcome));
        } else {
            long remaining = probe.deadline() - SystemClock.elapsedRealtime();
            if (remaining <= 0) {
                finish(probe, "测试超时，未收到摘要回写结果", false);
            } else {
                MAIN.postDelayed(() -> poll(probe), Math.min(POLL_MS, remaining));
            }
        }
    }

    private static void finish(Probe probe, String message, boolean success) {
        active = null;
        updateButton();
        if (live(page)) toast(page, message);
        if (probe.token() == null) return;
        Runnable cleanup = () -> WORKER.execute(() -> cancel(probe.context(), probe.token()));
        if (success) MAIN.postDelayed(cleanup, SummaryProbeState.DISPLAY_MS);
        else cleanup.run();
    }

    private static Bundle call(Context app, String method, String token) {
        try {
            Bundle input = token == null ? null : new Bundle();
            if (input != null) input.putString(SummaryProbeState.TOKEN, token);
            return app.getContentResolver().call(HyperSettingsUi.PROVIDER, method, null, input);
        } catch (RuntimeException unavailable) {
            return null;
        }
    }

    private static void cancel(Context app, String token) {
        try {
            NotificationManager nm = app.getSystemService(NotificationManager.class);
            if (nm != null) nm.cancel(token, SummaryProbeState.NOTIFICATION_ID);
        } catch (RuntimeException ignored) {
            // setTimeoutAfter is also set, so cleanup does not depend on this process.
        }
    }

    private static Probe startError(Context app, String message) {
        return new Probe(app, null, 0, message);
    }

    private static void updateButton() {
        if (live(page)) page.setProbeBusy(active != null || permissionPending);
    }

    private static boolean live(Host host) {
        Activity activity = host == null ? null : host.activity();
        return activity != null && !activity.isFinishing() && !activity.isDestroyed();
    }

    private static void toast(Host host, String message) {
        Toast.makeText(host.activity(), message, Toast.LENGTH_LONG).show();
    }
}
