package qupath.ext.controller.input;

import org.hid4java.HidDevice;
import qupath.ext.controller.mapping.ControllerMapping;
import qupath.ext.controller.mapping.ControllerMapping.ActionType;
import qupath.ext.controller.mapping.MappingMigration;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Driver for 3Dconnexion SpaceMouse family (USB and wireless receiver).
 * <p>
 * The SpaceMouse reports two separate HID report IDs:
 * <ul>
 *   <li><b>0x01</b> — 6-axis motion: translation (X/Y/Z) and rotation
 *       (pitch/roll/yaw), each as a signed 16-bit little-endian integer.</li>
 *   <li><b>0x03</b> — button bitmask across up to 32 buttons.</li>
 * </ul>
 * <p>
 * All six motion axes are exposed as analog inputs in the range {@code [-1, 1]}
 * after dead-zone compensation and clamping.  By default, only the axes most
 * useful for whole-slide navigation are mapped:
 * <ul>
 *   <li>X → {@code QUPATH_PAN_X}</li>
 *   <li>Y → {@code QUPATH_PAN_Y}</li>
 *   <li>Z (push/pull) → zoom (continuous)</li>
 * </ul>
 * Pitch, roll, and yaw are exposed as inputs but default to {@code NONE}; users
 * can map them freely via the mapping UI.
 * <p>
 * The SpaceMouse has no lightbar, mic LED, rumble, or player-LED features, so
 * the {@link ControllerDriver} default no-ops are used for all feedback methods.
 */
public class SpaceMouseDriver implements ControllerDriver {

    // 3Dconnexion vendor ID (all SpaceMouse variants share this).
    private static final int THREEDCONNEXION_VID_LEGACY = 0x046d; // older USB devices
    private static final int THREEDCONNEXION_VID_RECEIVER = 0x256F; // Universal Receiver and newer devices

    // Known product IDs — extend as needed.
    private static final int SPACEMOUSE_COMPACT_ID     = 0xc635;
    private static final int SPACEMOUSE_PRO_ID         = 0xc631;
    private static final int SPACEMOUSE_ENTERPRISE_ID  = 0xc633;
    private static final int SPACEMOUSE_WIRELESS_ID    = 0xc62b; // wireless receiver
    private static final int SPACEMOUSE_PRO_WIRELESS   = 0xc632;

    private static final int HID_USAGE_PAGE_GENERIC    = 0x01;
    private static final int HID_USAGE_MULTI_AXIS      = 0x08;

    // Raw axis range from the device: signed 16-bit.
    private static final float AXIS_MAX   = 350f;  // practical maximum; clamp to ±1
    private static final float AXIS_DEAD  = 15f;   // dead-zone in raw units

    // Report IDs
    private static final int REPORT_MOTION  = 0x01;
    private static final int REPORT_BUTTONS = 0x03;

    // ── Device matching ───────────────────────────────────────────────────────

    @Override
    public boolean matches(HidDevice device) {
        var vid = device.getVendorId();
        var is3dx = vid == THREEDCONNEXION_VID_LEGACY || vid == THREEDCONNEXION_VID_RECEIVER;
        if (!is3dx) return false;

        // Primary match: usage page + usage (works when the raw HID interface is visible).
        if (device.getUsagePage() == HID_USAGE_PAGE_GENERIC
                && device.getUsage() == HID_USAGE_MULTI_AXIS)
            return true;

        // Fallback: known PIDs for devices where the driver obscures the usage values.
        var pid = device.getProductId();
        return pid == SPACEMOUSE_COMPACT_ID
                || pid == SPACEMOUSE_PRO_ID
                || pid == SPACEMOUSE_ENTERPRISE_ID
                || pid == SPACEMOUSE_WIRELESS_ID
                || pid == SPACEMOUSE_PRO_WIRELESS
                || pid == 0xC652; // Universal Receiver
    }

    @Override
    public boolean isPreferred(HidDevice device) {
        // Prefer the multi-axis usage page over any secondary HID interface.
        // Both VIDs are valid; usage page is the tiebreaker.
        return device.getUsagePage() == HID_USAGE_PAGE_GENERIC
                && device.getUsage() == HID_USAGE_MULTI_AXIS;
    }

    @Override
    public void reset() {}

    // ── Input declaration ─────────────────────────────────────────────────────

    private static final List<ControllerInput> INPUTS = List.of(
            // 6-DOF motion axes
            new ControllerInput("spacemouse.tx",    "Translate X (left/right)",    true),
            new ControllerInput("spacemouse.ty",    "Translate Y (up/down)",       true),
            new ControllerInput("spacemouse.tz",    "Translate Z (push/pull)",     true),
            new ControllerInput("spacemouse.pitch", "Rotate pitch (tilt fwd/bck)", true),
            new ControllerInput("spacemouse.roll",  "Rotate roll (tilt left/rgt)", true),
            new ControllerInput("spacemouse.yaw",   "Rotate yaw (twist)",          true),
            // Buttons — SpaceMouse Compact has 2; Pro/Enterprise have more.
            // Declare the maximum set; unused buttons will simply read 0.
            new ControllerInput("spacemouse.btn1",  "Button 1",  false),
            new ControllerInput("spacemouse.btn2",  "Button 2",  false),
            new ControllerInput("spacemouse.btn3",  "Button 3",  false),
            new ControllerInput("spacemouse.btn4",  "Button 4",  false),
            new ControllerInput("spacemouse.btn5",  "Button 5",  false),
            new ControllerInput("spacemouse.btn6",  "Button 6",  false),
            new ControllerInput("spacemouse.btn7",  "Button 7",  false),
            new ControllerInput("spacemouse.btn8",  "Button 8",  false),
            new ControllerInput("spacemouse.btn9",  "Button 9",  false),
            new ControllerInput("spacemouse.btn10", "Button 10", false),
            new ControllerInput("spacemouse.btn11", "Button 11", false),
            new ControllerInput("spacemouse.btn12", "Button 12", false));

    @Override
    public List<ControllerInput> inputs() { return INPUTS; }

    // ── Report parsing ────────────────────────────────────────────────────────

    @Override
    public Map<String, Float> parseReport(byte[] report, int length) {
        if (length < 1) return Map.of();

        var reportId = report[0] & 0xff;
        var values   = new LinkedHashMap<String, Float>();

        switch (reportId) {
            case 0x17 -> { return Map.of(); } // Wireless heartbeat - discard immediately
            case REPORT_MOTION -> {
                // 6 × signed 16-bit LE values in bytes 1–12.
                if (length < 13) return Map.of();
                var buf = ByteBuffer.wrap(report, 1, 12).order(ByteOrder.LITTLE_ENDIAN);
                values.put("spacemouse.tx",    axis(buf.getShort()));
                values.put("spacemouse.ty",    axis(buf.getShort()));
                values.put("spacemouse.tz",    axis(buf.getShort()));
                values.put("spacemouse.pitch", axis(buf.getShort()));
                values.put("spacemouse.roll",  axis(buf.getShort()));
                values.put("spacemouse.yaw",   axis(buf.getShort()));
            }
            case REPORT_BUTTONS -> {
                // Up to 4 button bytes in bytes 1–4 (32 buttons).
                var available = Math.min(4, length - 1);
                int bitmask = 0;
                for (int i = 0; i < available; i++)
                    bitmask |= (report[1 + i] & 0xff) << (i * 8);

                for (int i = 0; i < 12; i++)
                    values.put("spacemouse.btn" + (i + 1),
                            (bitmask & (1 << i)) != 0 ? 1f : 0f);
            }
            default -> { return Map.of(); }
        }

        return values;
    }

    // ── Built-in mapping fallback ─────────────────────────────────────────────

    @Override
    public ControllerMapping builtInMapping(String inputId) {
        return switch (inputId) {
            case "spacemouse.tx"   -> m(inputId, "Translate X",   ActionType.QUPATH_PAN_X,    "");
            case "spacemouse.ty"   -> m(inputId, "Translate Y",   ActionType.QUPATH_PAN_Y,    "");
            // Tz: positive = pull toward you = zoom in; negate in poll loop via sign of value.
            case "spacemouse.tz"   -> m(inputId, "Translate Z",   ActionType.SPACEMOUSE_ZOOM, "");
            case "spacemouse.btn1" -> m(inputId, "Button 1", ActionType.MOUSE_BUTTON, "Left");
            case "spacemouse.btn2" -> m(inputId, "Button 2", ActionType.QUPATH_UNDO,  "");
            default -> null;
        };
    }

    // ── Default mappings (owned by this driver) ───────────────────────────────

    @Override
    public List<String> defaultMappingLines() {
        return List.of(
                "spacemouse.tx|Translate X (left/right)|QUPATH_PAN_X|",
                "spacemouse.ty|Translate Y (up/down)|QUPATH_PAN_Y|",
                "spacemouse.tz|Translate Z (push/pull)|SPACEMOUSE_ZOOM|",
                "spacemouse.pitch|Rotate pitch (tilt fwd/bck)|NONE|",
                "spacemouse.roll|Rotate roll (tilt left/rgt)|NONE|",
                "spacemouse.yaw|Rotate yaw (twist)|NONE|",
                "spacemouse.btn1|Button 1|MOUSE_BUTTON|Left",
                "spacemouse.btn2|Button 2|QUPATH_UNDO|",
                "spacemouse.btn3|Button 3|NONE|",
                "spacemouse.btn4|Button 4|NONE|",
                "spacemouse.btn5|Button 5|NONE|",
                "spacemouse.btn6|Button 6|NONE|",
                "spacemouse.btn7|Button 7|NONE|",
                "spacemouse.btn8|Button 8|NONE|",
                "spacemouse.btn9|Button 9|NONE|",
                "spacemouse.btn10|Button 10|NONE|",
                "spacemouse.btn11|Button 11|NONE|",
                "spacemouse.btn12|Button 12|NONE|");
    }

    @Override
    public List<MappingMigration> migrations() { return List.of(); }

    // ── Axis helper ───────────────────────────────────────────────────────────

    private static float axis(short raw) {
        if (Math.abs(raw) < AXIS_DEAD) return 0f;
        var sign = raw < 0 ? -1f : 1f;
        var magnitude = (Math.abs(raw) - AXIS_DEAD) / (AXIS_MAX - AXIS_DEAD);
        return sign * (float) Math.min(1.0, magnitude);
    }

    private static ControllerMapping m(String id, String name,
                                        ActionType type, String value) {
        return new ControllerMapping(id, name, type, value);
    }
}
