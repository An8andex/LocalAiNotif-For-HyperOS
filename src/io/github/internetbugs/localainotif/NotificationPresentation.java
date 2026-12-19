package io.github.internetbugs.localainotif;

import android.content.Context;
import android.content.Intent;
import android.service.notification.StatusBarNotification;
import android.view.View;
import android.view.ViewTreeObserver;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

final class NotificationPresentation {
    static final String ACTION = "io.github.internetbugs.localainotif.NOTIFICATIONS_PRESENTED";
    static final String KEYS = "keys";
    static final String TIMES = "post_times";
    private final Map<String, Long> sent = new HashMap<>();
    private Map<String, Long> latest = Map.of();
    private final ExecutorService sender = Executors.newSingleThreadExecutor();
    // A detached stack can disappear without ever drawing its last frame.
    private final Set<FrameReport> pending = Collections.newSetFromMap(new WeakHashMap<>());

    void afterRender(View root, Map<String, Long> versions) {
        if (sender.isShutdown()) return;
        latest = versions;
        sent.keySet().retainAll(versions.keySet());
        if (sent.equals(versions)) return;
        if (!root.isShown() || root.getWindowVisibility() != View.VISIBLE) {
            send(root.getContext(), versions);
            return;
        }
        FrameReport report = new FrameReport(root, versions);
        pending.add(report);
        if (report.hardware) report.observer.registerFrameCommitCallback(report);
        else report.observer.addOnDrawListener(report);
        root.invalidate();
    }

    void shutdown() {
        sender.shutdownNow();
        for (FrameReport report : new ArrayList<>(pending)) report.cancel();
        pending.clear();
    }

    private final class FrameReport implements Runnable, ViewTreeObserver.OnDrawListener {
        final View root;
        final ViewTreeObserver observer;
        final boolean hardware;
        final Map<String, Long> versions;
        boolean drawn;

        FrameReport(View root, Map<String, Long> versions) {
            this.root = root;
            this.observer = root.getViewTreeObserver();
            this.hardware = root.isHardwareAccelerated();
            this.versions = versions;
        }

        @Override public void onDraw() {
            if (drawn || sender.isShutdown()) return;
            drawn = true;
            root.post(this);
        }

        @Override public void run() {
            // A frame commit may already have left the observer when the hooks unload.
            if (!pending.remove(this) || sender.isShutdown()) return;
            if (!hardware && observer.isAlive()) observer.removeOnDrawListener(this);
            send(root.getContext(), versions);
        }

        void cancel() {
            if (drawn) root.removeCallbacks(this);
            if (!observer.isAlive()) return;
            if (hardware) observer.unregisterFrameCommitCallback(this);
            else observer.removeOnDrawListener(this);
        }
    }

    private void send(Context context, Map<String, Long> versions) {
        List<String> changed = new ArrayList<>();
        for (Map.Entry<String, Long> entry : versions.entrySet()) {
            if (entry.getValue().equals(latest.get(entry.getKey()))
                    && !entry.getValue().equals(sent.put(entry.getKey(), entry.getValue()))) {
                changed.add(entry.getKey());
            }
        }
        for (int start = 0; start < changed.size(); start += 64) {
            ArrayList<String> keys = new ArrayList<>(changed.subList(start, Math.min(start + 64, changed.size())));
            long[] times = new long[keys.size()];
            for (int index = 0; index < keys.size(); index++) times[index] = versions.get(keys.get(index));
            Intent receipt = new Intent(ACTION).setPackage("android").addFlags(Intent.FLAG_RECEIVER_REGISTERED_ONLY)
                    .putStringArrayListExtra(KEYS, keys).putExtra(TIMES, times);
            sender.execute(() -> context.sendBroadcast(receipt));
        }
    }

    static void add(Map<String, Long> versions, StatusBarNotification notification) {
        if (notification != null) versions.put(notification.getKey(), notification.getPostTime());
    }
}
