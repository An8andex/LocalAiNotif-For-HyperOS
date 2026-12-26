package io.github.an8andex.hyperdigest;

import java.util.HashMap;
import java.util.Map;

/** Pure override bookkeeping shared by AsyncConfig so mirror/release ordering is testable. */
final class ConfigOverrides {
    private final Map<String, Boolean> values = new HashMap<>();
    private final Map<String, Long> tokens = new HashMap<>();

    /** Returns true when this mirror became the active value for the key. */
    synchronized boolean apply(String key, boolean value, long token) {
        Long current = tokens.get(key);
        if (current != null && current > token) return false;
        values.put(key, value);
        tokens.put(key, token);
        return true;
    }

    /** Returns true when the mirrored value was released; a newer mirror wins. */
    synchronized boolean release(String key, long token) {
        Long current = tokens.get(key);
        if (current == null || current != token) return false;
        tokens.remove(key);
        values.remove(key);
        return true;
    }

    synchronized boolean has(String key) {
        return values.containsKey(key);
    }

    synchronized Boolean get(String key) {
        return values.get(key);
    }

    synchronized Map<String, Boolean> snapshot() {
        return new HashMap<>(values);
    }
}
