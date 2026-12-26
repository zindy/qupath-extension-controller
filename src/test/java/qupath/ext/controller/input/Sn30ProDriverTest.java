package qupath.ext.controller.input;

import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class Sn30ProDriverTest {

    @Test
    void bluetoothMatchingIsLimitedToTheObservedGamepadInterface() {
        var driver = new Sn30ProDriver();
        assertTrue(driver.matches(new TestDevice(0x2dc8, 0x6101, 1, 5)));
        assertFalse(driver.matches(new TestDevice(0x2dc8, 0x6101, 1, 6)));
        assertFalse(driver.matches(new TestDevice(0x2dc8, 0x6102, 1, 5)));
        assertFalse(driver.matches(new TestDevice(0x045e, 0x028e, 1, 5)));
    }

    @Test
    void bluetoothReportUsesPositionalButtonsAndIndependentTriggers() {
        var driver = new Sn30ProDriver();
        var report = new byte[] {3, 1, 0, (byte) 128, (byte) 255, 127,
                (byte) 255, (byte) 128, 0x52, 0x75, 100};
        var values = driver.parseReport(report, report.length);
        assertEquals(1f, values.get("xbox360.a"));
        assertEquals(0f, values.get("xbox360.b"));
        assertEquals(1f, values.get("xbox360.x"));
        assertEquals(0f, values.get("xbox360.y"));
        assertEquals(1f, values.get("xbox360.lb"));
        assertEquals(1f, values.get("xbox360.guide"));
        assertEquals(1f, values.get("xbox360.back"));
        assertEquals(1f, values.get("xbox360.ls"));
        assertEquals(1f, values.get("xbox360.rs"));
        assertEquals(1f, values.get("xbox360.dpad_up"));
        assertEquals(1f, values.get("xbox360.dpad_right"));
        assertEquals(0f, values.get("xbox360.dpad_down"));
        assertEquals(128f / 255, values.get("xbox360.lt_axis"), 0.0001f);
        assertEquals(1f, values.get("xbox360.rt_axis"));
        assertEquals(1f, values.get("xbox360.lt"));
        assertEquals(1f, values.get("xbox360.rt"));
        assertTrue(values.get("xbox360.left_x") < -0.99f);
        assertTrue(values.get("xbox360.right_x") > 0.99f);

        var neutral = new byte[] {3, 15, 127, (byte) 128, (byte) 128, 127, 0, 0, 0, 0, 100};
        var released = driver.parseReport(neutral, neutral.length);
        assertEquals(0f, released.get("xbox360.a"));
        assertEquals(0f, released.get("xbox360.dpad_up"));
        assertEquals(0f, released.get("xbox360.dpad_left"));
        assertEquals(0f, released.get("xbox360.lt"));
        assertEquals(0f, released.get("xbox360.rt"));
        assertEquals(0f, released.get("xbox360.left_x"));
        assertEquals(0f, released.get("xbox360.right_y"));
        assertTrue(driver.parseReport(neutral, 10).isEmpty());
        neutral[0] = 4;
        assertTrue(driver.parseReport(neutral, neutral.length).isEmpty());
    }

    @Test
    void legacyAdapterReportsStillUseTheirExistingFormat() {
        var report = new byte[20];
        report[1] = 0x14;
        report[2] = 1;
        report[3] = 0x10;
        report[4] = (byte) 255;
        var driver = new Xbox360Driver();
        var values = driver.parseReport(report, report.length);
        assertEquals(1f, values.get("xbox360.a"));
        assertEquals(1f, values.get("xbox360.dpad_up"));
        assertEquals(1f, values.get("xbox360.lt"));
        assertEquals(0f, values.get("xbox360.rt"));
        Map<String, Float> shortLegacy = driver.parseReport(report, 14);
        assertEquals(1f, shortLegacy.get("xbox360.a"));
    }

    private record TestDevice(int vendor, int product, int page, int usage) implements HidDevice {
        public String getPath() { return ""; }
        public int getVendorId() { return vendor; }
        public int getProductId() { return product; }
        public int getUsagePage() { return page; }
        public int getUsage() { return usage; }
        public int getInterfaceNumber() { return 0; }
        public String getProduct() { return ""; }
        public boolean isOpen() { return false; }
        public boolean open() { return false; }
        public void close() {}
        public int read(byte[] buffer, int timeoutMillis) { return 0; }
        public int write(byte[] payload, int length, byte reportId) { return 0; }
        public String getLastErrorMessage() { return ""; }
    }
}
