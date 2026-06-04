package qupath.ext.controller.mapping;

import javafx.application.Platform;
import javafx.beans.property.DoubleProperty;
import javafx.collections.FXCollections;
import javafx.collections.ObservableList;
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
 * Default mappings and migrations are no longer hard-coded here.  Instead,
 * each {@link ControllerDriver} provides:
 * <ul>
 *   <li>{@link ControllerDriver#defaultMappingLines()} — the initial mapping
 *       lines for that driver's inputs, in the same pipe-separated format used
 *       by the preference store.</li>
 *   <li>{@link ControllerDriver#migrations()} — a list of
 *       {@link MappingMigration} rules applied when loading a saved mapping
 *       whose input ID belongs to that driver.</li>
 * </ul>
 * {@code MappingStore} is constructed with the full list of known drivers and
 * delegates all device-specific knowledge to them.
 */
public class MappingStore {

    private static final String SEPARATOR = "\\|";
    private static final String PREF_KEY  = "gamepad.mapping.v1";

    public static final double DEFAULT_POINTER_SENSITIVITY  = 30.0;
    public static final double DEFAULT_PAN_SENSITIVITY      = 8.0;
    public static final double DEFAULT_TOUCHPAD_SENSITIVITY = 8.0;
    public static final double DEFAULT_ZOOM_SENSITIVITY     = 18.0;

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

    private final List<ControllerDriver> drivers;
    private final Map<String, ControllerMapping> mappings = new LinkedHashMap<>();
    private final ObservableList<ControllerMapping> observableMappings = FXCollections.observableArrayList();
    private final ReentrantReadWriteLock rwLock = new ReentrantReadWriteLock();

    /**
     * @param drivers All drivers known to the application.  Their default
     *                mappings and migrations are consulted at load time.
     */
    public MappingStore(List<ControllerDriver> drivers) {
        this.drivers = List.copyOf(drivers);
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

    // ── Reset / profiles ─────────────────────────────────────────────────────

    public void resetDefaults() {
        rwLock.writeLock().lock();
        try {
            serializedMappings.set(buildDefaultMappings(drivers));
            load();
            Platform.runLater(() -> {
                pointerSensitivity.set(DEFAULT_POINTER_SENSITIVITY);
                panSensitivity.set(DEFAULT_PAN_SENSITIVITY);
                touchpadSensitivity.set(DEFAULT_TOUCHPAD_SENSITIVITY);
                zoomSensitivity.set(DEFAULT_ZOOM_SENSITIVITY);
            });
        } finally {
            rwLock.writeLock().unlock();
        }
    }

    public ControllerProfile toProfile(String name) {
        rwLock.readLock().lock();
        try {
            var profileMappings = mappings.values().stream()
                    // Omit pure-default NONE entries - they are reconstructed from
                    // driver defaults on load, so no point bloating the stored JSON.
                    .filter(m -> m.actionType() != ControllerMapping.ActionType.NONE
                            || !m.actionValue().isBlank())
                    .map(ControllerProfile.ProfileMapping::from)
                    .toList();
            return new ControllerProfile(name,
                    pointerSensitivity.get(), panSensitivity.get(),
                    zoomSensitivity.get(), touchpadSensitivity.get(),
                    profileMappings);
        } finally {
            rwLock.readLock().unlock();
        }
    }

    public void applyProfile(ControllerProfile profile) {
        applyProfileMappings(profile);
        Platform.runLater(() -> {
            pointerSensitivity.set(profile.pointerSensitivity());
            panSensitivity.set(profile.panSensitivity());
            zoomSensitivity.set(profile.zoomSensitivity());
            touchpadSensitivity.set(profile.touchpadSensitivity() != null
                    ? profile.touchpadSensitivity() : DEFAULT_TOUCHPAD_SENSITIVITY);
        });
    }

    public void applyProfileMappings(ControllerProfile profile) {
        rwLock.writeLock().lock();
        try {
            mappings.clear();
            for (var pm : profile.mappings())
                mappings.put(pm.inputId(), pm.toControllerMapping());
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
                mapping = migrate(mapping);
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

    /**
     * Ask each driver in turn whether it has a migration rule for this
     * mapping.  The first matching rule wins.
     */
    private ControllerMapping migrate(ControllerMapping mapping) {
        for (var driver : drivers) {
            for (var migration : driver.migrations()) {
                var migrated = migration.apply(mapping);
                if (migrated != mapping)   // identity check — apply() returns same ref if no match
                    return migrated;
            }
        }
        return mapping;
    }

    /**
     * Ensure every input declared in every driver's default lines is present
     * in the map.  Only adds entries that are genuinely absent so user
     * customisations are never overwritten.
     */
    private void addDefaultMappingsIfMissing() {
        for (var driver : drivers) {
            for (var line : driver.defaultMappingLines()) {
                var parts = line.split(SEPARATOR, -1);
                if (parts.length < 4) continue;
                var inputId = unescape(parts[0]);
                if (mappings.containsKey(inputId)) continue;
                try {
                    mappings.put(inputId, new ControllerMapping(
                            inputId,
                            unescape(parts[1]),
                            ControllerMapping.ActionType.valueOf(parts[2]),
                            unescape(parts[3])));
                } catch (IllegalArgumentException ignored) {}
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
