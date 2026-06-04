package qupath.ext.controller.input;

import org.hid4java.HidDevice;
import qupath.ext.controller.mapping.ControllerMapping;
import qupath.ext.controller.mapping.ControllerMapping.ActionType;
import qupath.ext.controller.mapping.MappingMigration;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

public class Xbox360Driver extends AbstractHidDriver {

    private static final int MICROSOFT_VENDOR_ID = 0x045e;
    private static final int XBOX_360_PRODUCT_ID = 0x028e;
    private static final float STICK_DEADZONE    = 0.20f;

    // ── Device matching ───────────────────────────────────────────────────────

    @Override
    public boolean matches(HidDevice device) {
        if (device.getVendorId() != MICROSOFT_VENDOR_ID)
            return false;
        var product = device.getProduct();
        return device.getProductId() == XBOX_360_PRODUCT_ID
                || (product != null && product.toLowerCase().contains("xbox 360"));
    }

    @Override
    public boolean isPreferred(HidDevice device) {
        return device.getUsagePage() == 0x01 && device.getUsage() == 0x05;
    }

    // ── Input declaration ─────────────────────────────────────────────────────

    private static final List<ControllerInput> INPUTS = List.of(
            new ControllerInput("xbox360.a", "A button", false),
            new ControllerInput("xbox360.b", "B button", false),
            new ControllerInput("xbox360.x", "X button", false),
            new ControllerInput("xbox360.y", "Y button", false),
            new ControllerInput("xbox360.lb", "Left bumper (LB)",  false),
            new ControllerInput("xbox360.rb", "Right bumper (RB)", false),
            new ControllerInput("xbox360.lt", "Left trigger (LT)", false),
            new ControllerInput("xbox360.rt", "Right trigger (RT)",false),
            new ControllerInput("xbox360.lt_axis", "LT trigger analog", true),
            new ControllerInput("xbox360.rt_axis", "RT trigger analog", true),
            new ControllerInput("xbox360.start", "Start button", false),
            new ControllerInput("xbox360.back",  "Back button",  false),
            new ControllerInput("xbox360.guide", "Guide button", false),
            new ControllerInput("xbox360.ls", "Left stick click (LS)",  false),
            new ControllerInput("xbox360.rs", "Right stick click (RS)", false),
            new ControllerInput("xbox360.dpad_up",    "D-pad up",    false),
            new ControllerInput("xbox360.dpad_down",  "D-pad down",  false),
            new ControllerInput("xbox360.dpad_left",  "D-pad left",  false),
            new ControllerInput("xbox360.dpad_right", "D-pad right", false),
            new ControllerInput("xbox360.left_x",  "Left joystick horizontal",  true),
            new ControllerInput("xbox360.left_y",  "Left joystick vertical",    true),
            new ControllerInput("xbox360.right_x", "Right joystick horizontal", true),
            new ControllerInput("xbox360.right_y", "Right joystick vertical",   true));

    @Override
    public List<ControllerInput> inputs() { return INPUTS; }

    // ── Report parsing ────────────────────────────────────────────────────────

    @Override
    public Map<String, Float> parseReport(byte[] report, int length) {
        if (length < 14) return Map.of();
        if ((report[0] & 0xff) != 0x00 || (report[1] & 0xff) != 0x14) return Map.of();

        var values = new LinkedHashMap<String, Float>();
        // Adapter stores button word big-endian (high byte first).
        var buttonsLo = report[3] & 0xff;
        var buttonsHi = report[2] & 0xff;

        values.put("xbox360.lb",         button(buttonsLo, 0));
        values.put("xbox360.rb",         button(buttonsLo, 1));
        values.put("xbox360.guide",      button(buttonsLo, 2));
        values.put("xbox360.a",          button(buttonsLo, 4));
        values.put("xbox360.b",          button(buttonsLo, 5));
        values.put("xbox360.x",          button(buttonsLo, 6));
        values.put("xbox360.y",          button(buttonsLo, 7));
        values.put("xbox360.dpad_up",    button(buttonsHi, 0));
        values.put("xbox360.dpad_down",  button(buttonsHi, 1));
        values.put("xbox360.dpad_left",  button(buttonsHi, 2));
        values.put("xbox360.dpad_right", button(buttonsHi, 3));
        values.put("xbox360.start",      button(buttonsHi, 4));
        values.put("xbox360.back",       button(buttonsHi, 5));
        values.put("xbox360.ls",         button(buttonsHi, 6));
        values.put("xbox360.rs",         button(buttonsHi, 7));

        var lt = (report[4] & 0xff) / 255f;
        var rt = (report[5] & 0xff) / 255f;
        values.put("xbox360.lt_axis", lt);
        values.put("xbox360.rt_axis", rt);
        values.put("xbox360.lt", lt >= 0.5f ? 1f : 0f);
        values.put("xbox360.rt", rt >= 0.5f ? 1f : 0f);

        addStick(values, "xbox360.left",  stick16(report, 6),   -stick16(report, 8),  STICK_DEADZONE);
        addStick(values, "xbox360.right", stick16(report, 10),  -stick16(report, 12), STICK_DEADZONE);

        return values;
    }

    // ── Routing hints ─────────────────────────────────────────────────────────

    @Override
    public boolean isTriggerRepeat(String inputId) {
        return "xbox360.lb".equals(inputId) || "xbox360.rb".equals(inputId);
    }

    // ── Built-in mapping fallback ─────────────────────────────────────────────

    @Override
    public ControllerMapping builtInMapping(String inputId) {
        return switch (inputId) {
            case "xbox360.left_x"  -> mapping(inputId, "Left joystick horizontal",  ActionType.MOUSE_MOVE_X, "");
            case "xbox360.left_y"  -> mapping(inputId, "Left joystick vertical",    ActionType.MOUSE_MOVE_Y, "");
            case "xbox360.right_x" -> mapping(inputId, "Right joystick horizontal", ActionType.QUPATH_PAN_X, "");
            case "xbox360.right_y" -> mapping(inputId, "Right joystick vertical",   ActionType.QUPATH_PAN_Y, "");
            case "xbox360.a"     -> mapping(inputId, "A button", ActionType.MOUSE_BUTTON, "Left");
            case "xbox360.b"     -> mapping(inputId, "B button", ActionType.QUPATH_UNDO, "");
            case "xbox360.x"     -> mapping(inputId, "X button", ActionType.MOUSE_BUTTON, "Right");
            case "xbox360.y"     -> mapping(inputId, "Y button", ActionType.MOUSE_SHIFT_RIGHT_CLICK, "");
            case "xbox360.ls"    -> mapping(inputId, "Left stick click (LS)",  ActionType.QUPATH_COMMAND, "View > Zoom > Zoom to fit");
            case "xbox360.rs"    -> mapping(inputId, "Right stick click (RS)", ActionType.CONTROLLER_TOGGLE_PAN_SPEED, "");
            case "xbox360.back"  -> mapping(inputId, "Back button",  ActionType.QUPATH_COMMAND, "File > Export snapshot... > Main window screenshot...");
            case "xbox360.start" -> mapping(inputId, "Start button", ActionType.QUPATH_COMMAND, "File > Save As...");
            case "xbox360.lb"    -> mapping(inputId, "Left bumper (LB)",   ActionType.QUPATH_TOOL_PREVIOUS, "");
            case "xbox360.rb"    -> mapping(inputId, "Right bumper (RB)",  ActionType.QUPATH_TOOL_NEXT, "");
            case "xbox360.lt"    -> mapping(inputId, "Left trigger (LT)",  ActionType.QUPATH_ZOOM_OUT, "");
            case "xbox360.rt"    -> mapping(inputId, "Right trigger (RT)", ActionType.QUPATH_ZOOM_IN, "");
            case "xbox360.lt_axis"    -> mapping(inputId, "LT trigger analog", ActionType.NONE, "");
            case "xbox360.rt_axis"    -> mapping(inputId, "RT trigger analog", ActionType.NONE, "");
            case "xbox360.dpad_up"    -> mapping(inputId, "D-pad up",    ActionType.QUPATH_SHOW_ANNOTATIONS, "");
            case "xbox360.dpad_down"  -> mapping(inputId, "D-pad down",  ActionType.QUPATH_FILL_ANNOTATIONS, "");
            case "xbox360.dpad_left"  -> mapping(inputId, "D-pad left",  ActionType.QUPATH_SHOW_DETECTIONS, "");
            case "xbox360.dpad_right" -> mapping(inputId, "D-pad right", ActionType.QUPATH_FILL_DETECTIONS, "");
            case "xbox360.guide"      -> mapping(inputId, "Guide button", ActionType.CONTROLLER_TOGGLE_INPUT, "");
            default -> null;
        };
    }

    // ── Default mappings (owned by this driver) ───────────────────────────────

    @Override
    public List<String> defaultMappingLines() {
        return List.of(
                "xbox360.a|A button|MOUSE_BUTTON|Left",
                "xbox360.b|B button|QUPATH_UNDO|",
                "xbox360.x|X button|MOUSE_BUTTON|Right",
                "xbox360.y|Y button|MOUSE_SHIFT_RIGHT_CLICK|",
                "xbox360.lb|Left bumper (LB)|QUPATH_TOOL_PREVIOUS|",
                "xbox360.rb|Right bumper (RB)|QUPATH_TOOL_NEXT|",
                "xbox360.lt|Left trigger (LT)|QUPATH_ZOOM_OUT|",
                "xbox360.rt|Right trigger (RT)|QUPATH_ZOOM_IN|",
                "xbox360.lt_axis|LT trigger analog|NONE|",
                "xbox360.rt_axis|RT trigger analog|NONE|",
                "xbox360.back|Back button|QUPATH_COMMAND|File > Export snapshot... > Main window screenshot...",
                "xbox360.start|Start button|QUPATH_COMMAND|File > Save As...",
                "xbox360.guide|Guide button|CONTROLLER_TOGGLE_INPUT|",
                "xbox360.ls|Left stick click (LS)|QUPATH_COMMAND|View > Zoom > Zoom to fit",
                "xbox360.rs|Right stick click (RS)|CONTROLLER_TOGGLE_PAN_SPEED|",
                "xbox360.dpad_up|D-pad up|QUPATH_SHOW_ANNOTATIONS|",
                "xbox360.dpad_down|D-pad down|QUPATH_FILL_ANNOTATIONS|",
                "xbox360.dpad_left|D-pad left|QUPATH_SHOW_DETECTIONS|",
                "xbox360.dpad_right|D-pad right|QUPATH_FILL_DETECTIONS|",
                "xbox360.left_x|Left joystick horizontal|MOUSE_MOVE_X|",
                "xbox360.left_y|Left joystick vertical|MOUSE_MOVE_Y|",
                "xbox360.right_x|Right joystick horizontal|QUPATH_PAN_X|",
                "xbox360.right_y|Right joystick vertical|QUPATH_PAN_Y|");
    }

    // Xbox 360 has no migrations yet — AbstractHidDriver returns List.of() by default.

    // ── Hardware feedback ─────────────────────────────────────────────────────

    @Override
    public boolean setRumble(HidDevice device, int left, int right) {
        var r = (byte) (right > 0 ? Math.max(128, Math.min(255, right * 6)) : 0);
        var report = new byte[]{0x00, 0x08, 0x00, (byte) left, r, 0x00, 0x00, 0x00};
        return device.write(report, report.length, (byte) 0x00) >= 0;
    }
}
