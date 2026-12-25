package qupath.ext.controller.input;

import java.util.List;
import java.util.Map;

/**
 * Convenience base class for HID drivers that share the typical gamepad
 * report structure (axes, buttons, triggers).
 * <p>
 * Provides:
 * <ul>
 *   <li>A circular-deadzone {@link #addStick} helper.</li>
 *   <li>Common bit-extraction helpers ({@link #button}, {@link #axis8},
 *       {@link #trigger8}, {@link #stick16}).</li>
 *   <li>An empty default implementation of {@link #reset()}.</li>
 * </ul>
 * <p>
 * Non-gamepad devices (e.g. a SpaceMouse) should implement
 * {@link ControllerDriver} directly rather than extending this class.
 */
public abstract class AbstractHidDriver implements ControllerDriver {

    // ── Subclass contract ─────────────────────────────────────────────────────

    @Override public abstract boolean matches(org.hid4java.HidDevice device);
    @Override public abstract boolean isPreferred(org.hid4java.HidDevice device);
    @Override public abstract List<ControllerInput> inputs();
    @Override public abstract Map<String, Float> parseReport(byte[] report, int length);
    @Override public abstract List<String> defaultMappingLines();

    // ── Shared no-op defaults ─────────────────────────────────────────────────

    /** Override if the driver has per-connection state to reset. */
    @Override
    public void reset() {}

    // ── Stick helpers ─────────────────────────────────────────────────────────

    /**
     * Apply a circular deadzone to a raw stick vector and write the
     * compensated {@code (prefix_x, prefix_y)} values into {@code out}.
     */
    protected static void addStick(Map<String, Float> out,
                                    String prefix, float x, float y,
                                    float deadzone) {
        var magnitude = Math.sqrt(x * x + y * y);
        if (magnitude < deadzone) {
            out.put(prefix + "_x", 0f);
            out.put(prefix + "_y", 0f);
            return;
        }
        var scaled = Math.min(1.0, (magnitude - deadzone) / (1.0 - deadzone));
        var scale = scaled / magnitude;
        out.put(prefix + "_x", (float) (x * scale));
        out.put(prefix + "_y", (float) (y * scale));
    }

    // ── Bit extraction helpers ────────────────────────────────────────────────

    /** Convert an 8-bit signed axis byte to a {@code [-1, 1]} float. */
    protected static float axis8(byte value) {
        return ((value & 0xff) - 128) / 127f;
    }

    /** Convert an 8-bit trigger byte to a {@code [0, 1]} float. */
    protected static float trigger8(byte value) {
        return (value & 0xff) / 255f;
    }

    /**
     * Read a little-endian signed 16-bit integer from {@code report[offset]}
     * and convert it to a {@code [-1, 1]} float.
     */
    protected static float stick16(byte[] report, int offset) {
        var raw = (short) ((report[offset] & 0xff) | ((report[offset + 1] & 0xff) << 8));
        return raw / 32768f;
    }

    /** Return {@code 1f} if bit {@code bit} of {@code value} is set, else {@code 0f}. */
    protected static float button(int value, int bit) {
        return (value & (1 << bit)) != 0 ? 1f : 0f;
    }

    /** D-pad helper: returns {@code 1f} when the hat-switch value is within 45° of {@code centerDir}. */
    protected static float dpadButton(int dpad, int centerDir) {
        if (dpad == 8) return 0f;
        var diff = Math.floorMod(dpad - centerDir, 8);
        return diff <= 1 || diff == 7 ? 1f : 0f;
    }

    // ── String utils ──────────────────────────────────────────────────────────

    protected static boolean containsIgnoreCase(String value, String needle) {
        return value != null && value.toLowerCase().contains(needle);
    }
}
