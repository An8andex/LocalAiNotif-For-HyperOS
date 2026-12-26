package io.github.an8andex.hyperdigest;

/** Offline ordering checks for AsyncConfig's local mirror bookkeeping. */
final class ConfigOverrideTest {
    public static void main(String[] args) throws Exception {
        newerMirrorSurvivesStaleRelease();
        snapshotsExcludeReleasedValues();
        concurrentMirrorsKeepHighestToken();
        System.out.println("ConfigOverrideTest passed");
    }

    private static void newerMirrorSurvivesStaleRelease() {
        ConfigOverrides overrides = new ConfigOverrides();
        require(overrides.apply("reduce", true, 1L), "first mirror applies");
        require(overrides.apply("reduce", false, 2L), "newer mirror applies");
        require(!overrides.release("reduce", 1L), "stale release is ignored");
        require(Boolean.FALSE.equals(overrides.get("reduce")), "newer value stays active");
        require(overrides.release("reduce", 2L), "current release clears override");
        require(!overrides.has("reduce"), "override removed after release");
    }

    private static void snapshotsExcludeReleasedValues() {
        ConfigOverrides overrides = new ConfigOverrides();
        overrides.apply("a", true, 1L);
        overrides.apply("b", false, 2L);
        require(Boolean.TRUE.equals(overrides.snapshot().get("a")) && overrides.snapshot().size() == 2,
                "snapshot exposes active overrides");
        overrides.release("a", 1L);
        require(!overrides.snapshot().containsKey("a") && Boolean.FALSE.equals(overrides.snapshot().get("b")),
                "released key no longer overrides provider snapshots");
    }

    private static void concurrentMirrorsKeepHighestToken() throws Exception {
        ConfigOverrides overrides = new ConfigOverrides();
        configurableThreadRace(overrides);
        require(Boolean.TRUE.equals(overrides.get("k")), "highest token wins under concurrent mirrors");
        require(overrides.release("k", 64L), "only the latest token may release");
        require(!overrides.release("k", 1L), "older release cannot clear newer state");
    }

    private static void configurableThreadRace(ConfigOverrides overrides) throws Exception {
        Thread[] threads = new Thread[64];
        for (int i = 0; i < threads.length; i++) {
            final long token = i + 1L;
            final boolean value = token == 64L;
            threads[i] = new Thread(() -> {
                for (int j = 0; j < 100; j++) overrides.apply("k", value, token);
            });
        }
        for (Thread t : threads) t.start();
        for (Thread t : threads) t.join();
    }

    private static void require(boolean ok, String message) {
        if (!ok) throw new AssertionError(message);
    }
}
