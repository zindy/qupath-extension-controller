package qupath.ext.controller.mapping;

import javafx.application.Platform;
import javafx.beans.property.DoubleProperty;
import javafx.collections.FXCollections;
import javafx.collections.ObservableList;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import qupath.ext.controller.input.ControllerDriver;
import qupath.lib.gui.prefs.PathPrefs;

import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.locks.ReentrantReadWriteLock;
import java.util.stream.Collectors;

/**
 * Persists and exposes controller input→action mappings.
 * <p>
 * Each {@link ControllerDriver} provides its own default mappings.
 * {@code MappingStore} is constructed with the full list of known drivers and
 * delegates all device-specific knowledge to them.
 */
public class MappingStore {

    private static final Logger logger = LoggerFactory.getLogger(MappingStore.class);
    private static final String SEPARATOR = "\\|";
    private static final String PREF_KEY  = "gamepad.mapping.v1";

    public static final double DEFAULT_POINTER_SENSITIVITY  = 30.0;
    public static final double DEFAULT_PAN_SENSITIVITY      = 8.0;
    public static final double DEFAULT_TOUCHPAD_SENSITIVITY = 8.0;
    public static final double DEFAULT_ZOOM_SENSITIVITY     = 18.0;
    public static final double DEFAULT_ROTATION_SENSITIVITY = 10.0;
    public static final double DEFAULT_SLOWDOWN_FACTOR = 5.0;

    private static final javafx.beans.property.StringProperty serializedMappings =
            PathPrefs.createPersistentPreference(PREF_KEY, "");
    private static final DoubleProperty pointerSensitivity =
            PathPrefs.createPersistentPreference("gamepad.pointerSensitivity",  DEFAULT_POINTER_SENSITIVITY);
    private static final DoubleProperty panSensitivity =
            PathPrefs.createPersistentPreference("gamepad.panSensitivity",      DEFAULT_PAN_SENSITIVITY);
    private static final DoubleProperty touchpadSensitivity =
            PathPrefs.createPersistentPreference("gamepad.touchpadSensitivity", DEFAULT_TOUCHPAD_SENSITIVITY);
    private static final DoubleProperty zoomSensitivity =
            PathPrefs.createPersistentPreference("gamepad.zoomSensitivity",     DEFAULT_ZOOM_SENSITIVITY);
    private static final DoubleProperty rotationSensitivity =
            PathPrefs.createPersistentPreference("gamepad.rotationSensitivity", DEFAULT_ROTATION_SENSITIVITY);
    private static final DoubleProperty pointerSlowdown =
            PathPrefs.createPersistentPreference("gamepad.pointerSlowdown", DEFAULT_SLOWDOWN_FACTOR);
    private static final DoubleProperty panSlowdown =
            PathPrefs.createPersistentPreference("gamepad.panSlowdown", DEFAULT_SLOWDOWN_FACTOR);
    private static final DoubleProperty touchpadSlowdown =
            PathPrefs.createPersistentPreference("gamepad.touchpadSlowdown", DEFAULT_SLOWDOWN_FACTOR);
    private static final DoubleProperty zoomSlowdown =
            PathPrefs.createPersistentPreference("gamepad.zoomSlowdown", DEFAULT_SLOWDOWN_FACTOR);
    private static final DoubleProperty rotationSlowdown =
            PathPrefs.createPersistentPreference("gamepad.rotationSlowdown", DEFAULT_SLOWDOWN_FACTOR);

    private final List<ControllerDriver> drivers;
    private final Map<String, ControllerMapping> mappings = new LinkedHashMap<>();
    private final ObservableList<ControllerMapping> observableMappings = FXCollections.observableArrayList();
    private final ReentrantReadWriteLock rwLock = new ReentrantReadWriteLock();

    /**
     * @param drivers All drivers known to the application.  Their default
     *                mappings are consulted at load time.
     */
    public MappingStore(List<ControllerDriver> drivers) {
        this.drivers = List.copyOf(drivers);
        pointerSlowdown.set(slowdownOrDefault(pointerSlowdown.get()));
        panSlowdown.set(slowdownOrDefault(panSlowdown.get()));
        touchpadSlowdown.set(slowdownOrDefault(touchpadSlowdown.get()));
        zoomSlowdown.set(slowdownOrDefault(zoomSlowdown.get()));
        rotationSlowdown.set(slowdownOrDefault(rotationSlowdown.get()));
        // Seed the preference with combined driver defaults if it is blank
        // (first run, or preference was cleared).
        if (serializedMappings.get().isBlank())
            serializedMappings.set(buildDefaultMappings(this.drivers));
        load();
    }

    // ── Read / write ──────────────────────────────────────────────────────────

    public ControllerMapping getMapping(String inputId) {
        rwLock.readLock().lock();
        try {
            return mappings.get(inputId);
        } finally {
            rwLock.readLock().unlock();
        }
    }

    public ObservableList<ControllerMapping> mappings() { return observableMappings; }

    public void putMapping(ControllerMapping mapping) {
        rwLock.writeLock().lock();
        try {
            mappings.put(mapping.inputId(), mapping);
            notifyObservers();
            save();
        } finally {
            rwLock.writeLock().unlock();
        }
    }

    public void ensureInput(String inputId, String inputName) {
        rwLock.writeLock().lock();
        try {
            if (!mappings.containsKey(inputId)) {
                mappings.put(inputId, new ControllerMapping(inputId, inputName,
                        ControllerMapping.ActionType.NONE, ""));
                notifyObservers();
                save();
            }
        } finally {
            rwLock.writeLock().unlock();
        }
    }

    // ── Sensitivity properties ────────────────────────────────────────────────

    public DoubleProperty pointerSensitivityProperty()  { return pointerSensitivity; }
    public DoubleProperty panSensitivityProperty()      { return panSensitivity; }
    public DoubleProperty touchpadSensitivityProperty() { return touchpadSensitivity; }
    public DoubleProperty zoomSensitivityProperty()     { return zoomSensitivity; }
    public DoubleProperty rotationSensitivityProperty() { return rotationSensitivity; }
    public DoubleProperty pointerSlowdownProperty()    { return pointerSlowdown; }
    public DoubleProperty panSlowdownProperty()        { return panSlowdown; }
    public DoubleProperty touchpadSlowdownProperty()   { return touchpadSlowdown; }
    public DoubleProperty zoomSlowdownProperty()       { return zoomSlowdown; }
    public DoubleProperty rotationSlowdownProperty()   { return rotationSlowdown; }

    // ── Reset / profiles ─────────────────────────────────────────────────────

    public void resetDefaults() {
        rwLock.writeLock().lock();
        try {
            serializedMappings.set(buildDefaultMappings(drivers));
            load();
            runOnFxThread(() -> {
                pointerSensitivity.set(DEFAULT_POINTER_SENSITIVITY);
                panSensitivity.set(DEFAULT_PAN_SENSITIVITY);
                touchpadSensitivity.set(DEFAULT_TOUCHPAD_SENSITIVITY);
                zoomSensitivity.set(DEFAULT_ZOOM_SENSITIVITY);
                rotationSensitivity.set(DEFAULT_ROTATION_SENSITIVITY);
                resetSlowdowns();
            });
        } finally {
            rwLock.writeLock().unlock();
        }
    }

    public ControllerProfile toProfile(String name) {
        rwLock.readLock().lock();
        try {
            var profileMappings = mappings.values().stream()
                    .map(ControllerProfile.ProfileMapping::from)
                    .toList();
            return new ControllerProfile(name,
                    pointerSensitivity.get(), panSensitivity.get(),
                    zoomSensitivity.get(), touchpadSensitivity.get(), rotationSensitivity.get(),
                    new ControllerProfile.PrecisionSettings(pointerSlowdown.get(), panSlowdown.get(),
                            touchpadSlowdown.get(), zoomSlowdown.get(), rotationSlowdown.get()),
                    profileMappings);
        } finally {
            rwLock.readLock().unlock();
        }
    }

    public void applyProfile(ControllerProfile profile) {
        applyProfileMappings(profile);
        runOnFxThread(() -> {
            pointerSensitivity.set(profile.pointerSensitivity());
            panSensitivity.set(profile.panSensitivity());
            zoomSensitivity.set(profile.zoomSensitivity());
            touchpadSensitivity.set(profile.touchpadSensitivity() != null
                    ? profile.touchpadSensitivity() : DEFAULT_TOUCHPAD_SENSITIVITY);
            rotationSensitivity.set(profile.rotationSensitivity() != null
                    ? profile.rotationSensitivity() : DEFAULT_ROTATION_SENSITIVITY);
            var precision = profile.precisionSettings();
            pointerSlowdown.set(slowdownOrDefault(precision == null ? null : precision.pointer()));
            panSlowdown.set(slowdownOrDefault(precision == null ? null : precision.pan()));
            touchpadSlowdown.set(slowdownOrDefault(precision == null ? null : precision.touchpad()));
            zoomSlowdown.set(slowdownOrDefault(precision == null ? null : precision.zoom()));
            rotationSlowdown.set(slowdownOrDefault(precision == null ? null : precision.rotation()));
        });
    }

    private static double slowdownOrDefault(Double value) {
        if (value == null) return DEFAULT_SLOWDOWN_FACTOR;
        if (!Double.isFinite(value) || value < 1 || value > 5) {
            logger.warn("Invalid slowdown factor {}; using the default", value);
            return DEFAULT_SLOWDOWN_FACTOR;
        }

        return Math.round(value * 4) / 4.0;
    }

    private static void runOnFxThread(Runnable task) {
        if (Platform.isFxApplicationThread()) task.run();
        else Platform.runLater(task);
    }

    public void resetSlowdowns() {
        pointerSlowdown.set(DEFAULT_SLOWDOWN_FACTOR);
        panSlowdown.set(DEFAULT_SLOWDOWN_FACTOR);
        touchpadSlowdown.set(DEFAULT_SLOWDOWN_FACTOR);
        zoomSlowdown.set(DEFAULT_SLOWDOWN_FACTOR);
        rotationSlowdown.set(DEFAULT_SLOWDOWN_FACTOR);
    }

    public void applyProfileMappings(ControllerProfile profile) {
        rwLock.writeLock().lock();
        try {
            mappings.clear();
            for (var pm : profile.mappings()) {
                var mapping = pm.toControllerMapping();
                var name = drivers.stream()
                        .flatMap(driver -> driver.inputs().stream())
                        .filter(input -> input.id().equals(mapping.inputId()))
                        .map(input -> input.displayName())
                        .findFirst()
                        .orElse(mapping.inputName());
                mappings.put(mapping.inputId(), new ControllerMapping(
                        mapping.inputId(), name, mapping.actionType(), mapping.actionValue()));
            }
            // Profiles saved before an input existed (e.g. Xbox support) get its default
            addDefaultMappingsIfMissing();
            notifyObservers();
            save();
        } finally {
            rwLock.writeLock().unlock();
        }
    }

    // ── Internal ──────────────────────────────────────────────────────────────

    private void notifyObservers() {
        var snapshot = List.copyOf(mappings.values());
        Platform.runLater(() -> observableMappings.setAll(snapshot));
    }

    private void load() {
        // Must be called while holding the write lock (or during construction).
        mappings.clear();
        var lines = serializedMappings.get().split("\\R");
        for (var line : lines) {
            if (line.isBlank()) continue;
            var parts = line.split(SEPARATOR, -1);
            if (parts.length < 4) continue;
            try {
                var mapping = new ControllerMapping(
                        unescape(parts[0]),
                        unescape(parts[1]),
                        ControllerMapping.ActionType.valueOf(parts[2]),
                        unescape(parts[3]));
                mappings.put(mapping.inputId(), mapping);
            } catch (IllegalArgumentException ignored) {
                // Skip stale mappings from earlier versions.
            }
        }
        addDefaultMappingsIfMissing();
        var snapshot = List.copyOf(mappings.values());
        Platform.runLater(() -> observableMappings.setAll(snapshot));
        save();
    }

    private void save() {
        serializedMappings.set(mappings.values().stream()
                .map(m -> String.join("|",
                        escape(m.inputId()),
                        escape(m.inputName()),
                        m.actionType().name(),
                        escape(m.actionValue())))
                .collect(Collectors.joining("\n")));
    }

    private void addDefaultMappingsIfMissing() {
        for (var driver : drivers) {
            for (var line : driver.defaultMappingLines()) {
                var parts = line.split(SEPARATOR, -1);
                if (parts.length != 4)
                    throw new IllegalArgumentException("Invalid default mapping: " + line);
                var inputId = unescape(parts[0]);
                if (mappings.containsKey(inputId)) continue;
                mappings.put(inputId, new ControllerMapping(
                        inputId,
                        unescape(parts[1]),
                        ControllerMapping.ActionType.valueOf(parts[2]),
                        unescape(parts[3])));
            }
        }
    }

    /** Concatenate all drivers' default mapping lines into one block. */
    private static String buildDefaultMappings(Collection<ControllerDriver> drivers) {
        return drivers.stream()
                .flatMap(d -> d.defaultMappingLines().stream())
                .collect(Collectors.joining("\n"));
    }

    private static String escape(String value) {
        return value.replace("\\", "\\\\").replace("|", "\\p").replace("\n", "\\n");
    }

    private static String unescape(String value) {
        return value.replace("\\\\", "\\").replace("\\p", "|").replace("\\n", "\n");
    }
}
