package io.github.an8andex.hyperdigest;

/** Offline regression checks for the silent update marker and effect deduplication. */
final class DoubleRingtoneTest {
    public static void main(String[] args) {
        markerConstantIsStable();
        nullSbnIsNeverSilent();
        effectChangedOnlyWhenFxOrGlowChanges();
        System.out.println("DoubleRingtoneTest passed");
    }

    private static void markerConstantIsStable() {
        require("localai.silent_update".equals(PriorityNotification.EXTRA_SILENT_UPDATE),
                "silent marker key stays stable for SystemUI hook");
    }

    private static void nullSbnIsNeverSilent() {
        require(!PriorityNotification.isSilentUpdate(null),
                "missing notification is not treated as a module refresh");
    }

    private static void effectChangedOnlyWhenFxOrGlowChanges() {
        require(!NotificationEffect.effectChanged("alert", "crimson-1", "alert", "crimson-1"),
                "identical effect extras do not trigger a refresh");
        require(NotificationEffect.effectChanged("calm", "crimson-1", "alert", "crimson-1"),
                "fx change triggers a refresh");
        require(NotificationEffect.effectChanged("alert", "crimson-1", "alert", "rose-2"),
                "glow change triggers a refresh");
        require(NotificationEffect.effectChanged(null, null, "alert", "crimson-1"),
                "first classified effect triggers a refresh");
    }

    private static void require(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
