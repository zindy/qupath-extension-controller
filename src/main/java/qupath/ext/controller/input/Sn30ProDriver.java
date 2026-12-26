package qupath.ext.controller.input;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 8BitDo SN30 Pro Bluetooth D-input, using the Xbox positional input mappings.
 */
public class Sn30ProDriver extends Xbox360Driver {

    @Override
    public boolean matches(HidDevice device) {
        return device.getVendorId() == 0x2dc8 && device.getProductId() == 0x6101
                && device.getUsagePage() == 0x01 && device.getUsage() == 0x05;
    }

    @Override
    public Map<String, Float> parseReport(byte[] report, int length) {
        if (length < 11 || (report[0] & 0xff) != 0x03) return Map.of();

        var values = new LinkedHashMap<String, Float>();
        var buttons = (report[8] & 0xff) | ((report[9] & 0xff) << 8);
        values.put("xbox360.a", button(buttons, 1));
        values.put("xbox360.b", button(buttons, 0));
        values.put("xbox360.x", button(buttons, 4));
        values.put("xbox360.y", button(buttons, 3));
        values.put("xbox360.guide", button(buttons, 12));
        values.put("xbox360.lb", button(buttons, 6));
        values.put("xbox360.rb", button(buttons, 7));
        values.put("xbox360.back", button(buttons, 10));
        values.put("xbox360.start", button(buttons, 11));
        values.put("xbox360.ls", button(buttons, 13));
        values.put("xbox360.rs", button(buttons, 14));
        var hat = report[1] & 0x0f;
        addDpad(values, hat <= 7 ? hat : 8);
        addTriggers(values, trigger8(report[7]), trigger8(report[6]));
        addStick(values, "xbox360.left", axis8(report[2]), axis8(report[3]), STICK_DEADZONE);
        addStick(values, "xbox360.right", axis8(report[4]), axis8(report[5]), STICK_DEADZONE);
        return values;
    }

    @Override
    public boolean setRumble(HidDevice device, int left, int right) {
        return false;
    }
}
