package qupath.ext.controller.input;

import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.TimeUnit;

final class InputActivity {
    private static final long DISPLAY_NANOS = TimeUnit.MILLISECONDS.toNanos(600);
    private final Map<String, Long> lastActive = new HashMap<>();

    synchronized void record(List<ControllerInput> inputs, Map<String, Float> values, long now) {
        for (var input : inputs) {
            var value = values.get(input.id());
            if (value != null && (input.analog() ? Math.abs(value) > 0.001f : value >= 0.5f))
                lastActive.put(input.id(), now);
        }
    }

    synchronized Set<String> recent(long now) {
        lastActive.entrySet().removeIf(entry -> now - entry.getValue() >= DISPLAY_NANOS);
        return new HashSet<>(lastActive.keySet());
    }

    synchronized void clear() {
        lastActive.clear();
    }
}
