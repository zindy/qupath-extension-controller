package qupath.ext.controller.input;

import org.hid4java.HidDevice;
import qupath.ext.controller.mapping.ControllerMapping;
import qupath.ext.controller.mapping.MappingMigration;

import java.util.List;
import java.util.Map;

/**
 * Encapsulates everything specific to one controller model.
 * <p>
 * Implement this interface (or extend {@link AbstractHidDriver}) to add
 * support for a new device.  Each driver is responsible for:
 * <ul>
 *   <li>recognising its own HID device(s),</li>
 *   <li>parsing raw HID reports into a {@code Map<inputId, value>},</li>
 *   <li>declaring its own default mappings (so {@link qupath.ext.controller.mapping.MappingStore}
 *       stays controller-agnostic), and</li>
 *   <li>providing any necessary migrations for mappings persisted by older
 *       versions of the driver.</li>
 * </ul>
 * <p>
 * Hardware-feedback methods ({@link #setLightbarColor}, {@link #setMicMuteLed},
 * {@link #setRumble}, {@link #setPlayerLeds}) default to no-ops so drivers
 * that lack those capabilities don't need to override them.
 */
public interface ControllerDriver {

    // ── Device matching ───────────────────────────────────────────────────────

    /** Return {@code true} if this driver handles the given HID device. */
    boolean matches(HidDevice device);

    /**
     * When multiple matching devices are found, prefer the one for which
     * this returns {@code true} (e.g. USB over Bluetooth for the same
     * controller).
     */
    boolean isPreferred(HidDevice device);

    /** Reset any per-connection state (called on device connect/disconnect). */
    void reset();

    // ── Input declaration ─────────────────────────────────────────────────────

    /** The full list of logical inputs this controller exposes. */
    List<ControllerInput> inputs();

    // ── Report parsing ────────────────────────────────────────────────────────

    /**
     * Parse a raw HID report into a map of {@code inputId → value}.
     * <p>
     * Button values are {@code 0f} (released) or {@code 1f} (pressed).
     * Axis values are in the range {@code [-1, 1]} (sticks) or {@code [0, 1]}
     * (triggers), already dead-zone compensated.
     * <p>
     * Returns an empty map if the report is unrecognised or too short.
     */
    Map<String, Float> parseReport(byte[] report, int length);

    // ── Mapping ownership ─────────────────────────────────────────────────────

    /**
     * Runtime fallback mapping used when the user has not configured an input.
     * Returns {@code null} if there is no built-in default for this input.
     */
    ControllerMapping builtInMapping(String inputId);

    /**
     * The full set of default mappings for this driver, in the same pipe-
     * separated format used by {@link qupath.ext.controller.mapping.MappingStore}.
     * <p>
     * {@code MappingStore} calls this once on first run (or when no saved
     * mapping exists for an input) so it never needs to hard-code per-device
     * defaults itself.
     */
    List<String> defaultMappingLines();

    /**
     * Migrations applied when loading a persisted mapping whose
     * {@code inputId} belongs to this driver.  Return an empty list if no
     * migration is needed.
     * <p>
     * This replaces the monolithic {@code migrateDefaultMapping} switch in
     * {@code MappingStore}: each driver owns the history of its own inputs.
     */
    List<MappingMigration> migrations();

    // ── Routing hints ─────────────────────────────────────────────────────────

    /**
     * Return {@code true} if this input ID should use trigger-repeat
     * behaviour (fires once immediately, then repeats on hold after a delay).
     */
    default boolean isTriggerRepeat(String inputId) { return false; }

    /**
     * Return {@code true} if this input ID is a touch pad swipe axis, so the
     * poller can route it through the touch pad pan path instead of the stick
     * pan path.
     */
    default boolean isTouchpadSwipe(String inputId) { return false; }

    // ── Optional hardware feedback ────────────────────────────────────────────
    // Default implementations return false (unsupported).  Override only if
    // the device actually supports the feature.

    default boolean setLightbarColor(HidDevice device, int r, int g, int b) { return false; }
    default boolean setMicMuteLed(HidDevice device, boolean muted)          { return false; }
    default boolean setRumble(HidDevice device, int left, int right)        { return false; }
    default boolean setPlayerLeds(HidDevice device, int player)             { return false; }
}
