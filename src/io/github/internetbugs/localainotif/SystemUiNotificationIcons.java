package io.github.internetbugs.localainotif;

import android.content.Context;
import android.service.notification.StatusBarNotification;

import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;
import java.util.function.Consumer;
import io.github.libxposed.api.XposedInterface.CtorInvoker;

final class SystemUiNotificationIcons {
    private static final String NOTIFICATION = "com.android.systemui.statusbar.notification.";
    private static final int STATUS_BAR_DEFAULT_ARGS = 48;
    private final Class<?> notificationEntry;
    private final Class<?> groupEntry;
    private final Class<?> bundleEntry;
    private final Field sbnField;
    private final Field groupChildren;
    private final Field groupSummary;
    private final Field bundleChildren;
    private final Field individuals;
    private final Field individualKey;
    private final Class<?> keyType;
    private final CtorInvoker<Object> newKey;
    private final Constructor<?> newStore;
    private final Method newFlow;
    private final Method getValue;
    private final Method setValue;
    private final Class<?> flowType;
    private Object iconFlow;
    private Object nativeStore;
    private List<?> rendered = List.of();
    private Set<String> allowedVersions;
    private final Map<Object[], Object> originalFlows = new WeakHashMap<>();
    // Reinstalled hooks can create a flow before the old state is restored. Collectors may
    // therefore hold both that new flow and the pre-reload flow, so neither can be discarded.
    private final Set<Object> iconFlows = Collections.newSetFromMap(new WeakHashMap<>());

    SystemUiNotificationIcons(ModuleMain module, ClassLoader loader, Consumer<Context> initialize)
            throws ReflectiveOperationException {
        String collection = NOTIFICATION + "collection.";
        notificationEntry = loader.loadClass(collection + "NotificationEntry");
        groupEntry = loader.loadClass(collection + "GroupEntry");
        bundleEntry = loader.loadClass(collection + "BundleEntry");
        sbnField = notificationEntry.getField("mSbn");
        groupChildren = groupEntry.getField("mUnmodifiableChildren");
        groupSummary = groupEntry.getField("mSummary");
        bundleChildren = bundleEntry.getField("children");

        String repository = NOTIFICATION + "data.repository.";
        Class<?> store = loader.loadClass(repository + "ActiveNotificationsStore");
        keyType = loader.loadClass(store.getName() + "$Key$Individual");
        newKey = module.getInvoker(Object.class.getConstructor());
        individualKey = keyType.getField("key");
        individuals = store.getField("individuals");
        newStore = store.getConstructor(Map.class, Map.class, Map.class, List.class, Map.class);
        flowType = loader.loadClass("kotlinx.coroutines.flow.StateFlowImpl");
        getValue = flowType.getMethod("getValue");
        setValue = flowType.getMethod("setValue", Object.class);
        newFlow = loader.loadClass("kotlinx.coroutines.flow.StateFlowKt").getMethod("MutableStateFlow", Object.class);

        Class<?> renderer = loader.loadClass(NOTIFICATION + "domain.interactor.RenderNotificationListInteractor");
        Field context = renderer.getField("context");
        Field repo = renderer.getField("repository");
        Field active = repo.getType().getField("activeNotifications");
        Class<?> icons = loader.loadClass(NOTIFICATION + "icon.domain.interactor.NotificationIconsInteractor");
        Method iconSet = icons.getDeclaredMethod("filteredNotifSet$default", icons,
                boolean.class, boolean.class, int.class);
        Field sources = iconSet.getReturnType().getField("$flows$inlined");
        Method render = renderer.getDeclaredMethod("setRenderedList", List.class);

        module.hook(render).intercept(chain -> {
            Object result = chain.proceed();
            try {
                Object owner = chain.getThisObject();
                initialize.accept((Context) context.get(owner));
                Object original = getValue.invoke(active.get(repo.get(owner)));
                synchronized (this) {
                    nativeStore = original;
                    rendered = new ArrayList<>((List<?>) chain.getArg(0));
                    publish();
                }
            } catch (ReflectiveOperationException error) {
                DiagnosticLog.w("LocalAiNotif", "Could not update status bar notification icons", error);
            }
            return result;
        });
        module.hook(iconSet).intercept(chain -> {
            Object result = chain.proceed();
            if ((int) chain.getArg(3) == STATUS_BAR_DEFAULT_ARGS) {
                try {
                    synchronized (this) {
                        Object[] inputs = (Object[]) sources.get(result);
                        attachIconFlow(inputs);
                    }
                } catch (ReflectiveOperationException error) {
                    DiagnosticLog.w("LocalAiNotif", "Could not attach status bar icon filter", error);
                }
            }
            return result;
        });
    }

    synchronized void setAllowedVersions(List<String> versions) {
        allowedVersions = versions == null ? null : new HashSet<>(versions);
        try {
            publish();
        } catch (ReflectiveOperationException error) {
            DiagnosticLog.w("LocalAiNotif", "Could not apply status bar icon filter", error);
        }
    }

    synchronized Object captureHotReloadState() {
        return new Object[]{
                nativeStore,
                new ArrayList<>(rendered),
                allowedVersions == null ? null : new ArrayList<>(allowedVersions),
                new ArrayList<>(originalFlows.keySet()),
                iconFlow,
                new ArrayList<>(iconFlows)
        };
    }

    synchronized void restoreHotReloadState(Object state) {
        if (!(state instanceof Object[] arr) || arr.length < 3 || arr.length > 6) return;
        nativeStore = arr[0];
        if (arr[1] instanceof List<?> list) rendered = new ArrayList<>(list);
        if (arr[2] instanceof List<?> list) {
            Set<String> restored = new HashSet<>();
            for (Object item : list) {
                if (item instanceof String s) restored.add(s);
            }
            allowedVersions = restored;
        }
        // Existing collectors hold the host's StateFlow directly, even after the source
        // array is restored. Keep every live flow: a new one may have been created by a
        // reinstalled hook while this restored state was waiting to be applied.
        if (arr.length >= 5 && flowType.isInstance(arr[4])) {
            iconFlow = arr[4];
            iconFlows.add(arr[4]);
        }
        if (arr.length == 6 && arr[5] instanceof List<?> savedFlows) {
            for (Object flow : savedFlows) {
                if (!flowType.isInstance(flow)) continue;
                iconFlows.add(flow);
                if (iconFlow == null) iconFlow = flow;
            }
        }
        if (arr.length >= 4 && arr[3] instanceof List<?> savedArrays) {
            for (Object item : savedArrays) {
                if (!(item instanceof Object[] inputs) || inputs.length == 0 || inputs[0] == null) continue;
                try {
                    attachIconFlow(inputs);
                } catch (ReflectiveOperationException error) {
                    DiagnosticLog.w("LocalAiNotif", "Could not restore status bar icon filter", error);
                }
            }
        }
        try {
            publish();
        } catch (ReflectiveOperationException error) {
            DiagnosticLog.w("LocalAiNotif", "Could not restore status bar notification icons", error);
        }
    }

    private void attachIconFlow(Object[] inputs) throws ReflectiveOperationException {
        originalFlows.putIfAbsent(inputs, inputs[0]);
        if (iconFlow == null) {
            iconFlow = newFlow.invoke(null, getValue.invoke(inputs[0]));
            iconFlows.add(iconFlow);
            publish();
        }
        inputs[0] = iconFlow;
    }

    synchronized void teardown() {
        for (Map.Entry<Object[], Object> entry : originalFlows.entrySet()) {
            Object[] inputs = entry.getKey();
            if (inputs != null && inputs.length > 0 && entry.getValue() != null) {
                inputs[0] = entry.getValue();
            }
        }
        originalFlows.clear();
        iconFlows.clear();
        iconFlow = null;
    }

    private void publish() throws ReflectiveOperationException {
        if (iconFlows.isEmpty() || nativeStore == null) return;
        Object next = nativeStore;
        if (allowedVersions != null) {
            Map<?, ?> models = (Map<?, ?>) individuals.get(nativeStore);
            Map<String, Object> visible = new LinkedHashMap<>();
            for (Object entry : rendered) collectAllowed(entry, models, visible);
            List<Object> keys = new ArrayList<>(visible.size());
            for (String key : visible.keySet()) {
                Object item = newKey.newInstanceSpecial(keyType);
                individualKey.set(item, key);
                keys.add(item);
            }
            next = newStore.newInstance(Map.of(), Map.of(), visible, keys, Map.of());
        }
        for (Object flow : new ArrayList<>(iconFlows)) {
            setValue.invoke(flow, next);
        }
    }

    private void collectAllowed(Object entry, Map<?, ?> models, Map<String, Object> visible)
            throws IllegalAccessException {
        if (notificationEntry.isInstance(entry)) {
            StatusBarNotification sbn = (StatusBarNotification) sbnField.get(entry);
            if (sbn != null && allowedVersions.contains(GroupSummaryData.versionPart(sbn))) {
                Object model = models.get(sbn.getKey());
                if (model != null) visible.put(sbn.getKey(), model);
            }
        } else if (groupEntry.isInstance(entry)) {
            List<?> children = (List<?>) groupChildren.get(entry);
            if (children.isEmpty()) collectAllowed(groupSummary.get(entry), models, visible);
            for (Object child : children) collectAllowed(child, models, visible);
        } else if (bundleEntry.isInstance(entry)) {
            for (Object child : (List<?>) bundleChildren.get(entry)) collectAllowed(child, models, visible);
        }
    }
}
