package qupath.ext.controller.input;

import java.util.LinkedHashMap;
import java.util.Map;

/** Standard Windows XInput gamepads, using the existing Xbox positional mappings. */
public class XInputDriver extends Xbox360Driver {

    @Override
    public boolean matches(HidDevice device) {
        return device instanceof XInputBackend.Device;
    }

    @Override
    public Map<String, Float> parseReport(byte[] report, int length) {
        if (length != 16) return Map.of();
        var values = new LinkedHashMap<String, Float>();
        var buttons = (report[4] & 0xff) | ((report[5] & 0xff) << 8);
        values.put("xbox360.dpad_up", button(buttons, 0));
        values.put("xbox360.dpad_down", button(buttons, 1));
        values.put("xbox360.dpad_left", button(buttons, 2));
        values.put("xbox360.dpad_right", button(buttons, 3));
        values.put("xbox360.start", button(buttons, 4));
        values.put("xbox360.back", button(buttons, 5));
        values.put("xbox360.ls", button(buttons, 6));
        values.put("xbox360.rs", button(buttons, 7));
        values.put("xbox360.lb", button(buttons, 8));
        values.put("xbox360.rb", button(buttons, 9));
        values.put("xbox360.guide", 0f);
        values.put("xbox360.a", button(buttons, 12));
        values.put("xbox360.b", button(buttons, 13));
        values.put("xbox360.x", button(buttons, 14));
        values.put("xbox360.y", button(buttons, 15));
        addTriggers(values, trigger8(report[6]), trigger8(report[7]));
        addStick(values, "xbox360.left", stick16(report, 8), -stick16(report, 10), STICK_DEADZONE);
        addStick(values, "xbox360.right", stick16(report, 12), -stick16(report, 14), STICK_DEADZONE);
        return values;
    }

    @Override
    public boolean setRumble(HidDevice device, int left, int right) {
        return device instanceof XInputBackend.Device xinput && xinput.setVibration(left, right);
    }
}
