package qupath.ext.controller.input;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledOnOs;
import org.junit.jupiter.api.condition.OS;

import java.util.Arrays;

import static org.junit.jupiter.api.Assertions.*;

class XInputBackendTest {

    @Test
    void enumeratesConnectedSlotsAndSurfacesUnexpectedErrors() {
        var api = new FakeApi();
        var backend = new XInputBackend(api);
        assertEquals(1, backend.enumerate().size());
        var first = backend.enumerate().getFirst();
        assertEquals(first, backend.enumerate().getFirst());
        assertTrue(new XInputDriver().matches(first));
        api.status = 5;
        assertThrows(IllegalStateException.class, backend::enumerate);
    }

    @Test
    void deviceReadsStateHandlesDisconnectAndControlsVibration() {
        var api = new FakeApi();
        var device = (XInputBackend.Device) new XInputBackend(api).enumerate().getFirst();
        assertTrue(device.open());
        var buffer = new byte[128];
        api.state[6] = 100;
        assertEquals(16, device.read(buffer, 1));
        assertEquals(100, buffer[6]);
        assertTrue(device.setVibration(255, 20));
        assertEquals(65535, api.left);
        assertEquals(5140, api.right);
        device.close();
        assertEquals(0, api.left);
        assertEquals(0, api.right);
        assertFalse(device.isOpen());
        api.status = XInputBackend.DEVICE_NOT_CONNECTED;
        assertFalse(device.open());
        assertTrue(device.getLastErrorMessage().contains("1167"));
    }

    @Test
    void xinputReportsUseIndependentTriggersAndPositionalControls() {
        var driver = new XInputDriver();
        var state = new byte[16];
        state[4] = 0x11;
        state[5] = 0x51;
        state[6] = (byte) 255;
        state[7] = (byte) 128;
        state[8] = 0;
        state[9] = (byte) 128;
        state[14] = (byte) 255;
        state[15] = 0x7f;
        var values = driver.parseReport(state, state.length);
        assertEquals(1f, values.get("xbox360.dpad_up"));
        assertEquals(1f, values.get("xbox360.start"));
        assertEquals(1f, values.get("xbox360.lb"));
        assertEquals(1f, values.get("xbox360.a"));
        assertEquals(1f, values.get("xbox360.x"));
        assertEquals(0f, values.get("xbox360.b"));
        assertEquals(1f, values.get("xbox360.lt_axis"));
        assertEquals(128f / 255, values.get("xbox360.rt_axis"), 0.0001f);
        assertEquals(1f, values.get("xbox360.lt"));
        assertEquals(1f, values.get("xbox360.rt"));
        assertTrue(values.get("xbox360.left_x") < -0.99f);
        assertTrue(values.get("xbox360.right_y") < -0.99f);
        Arrays.fill(state, (byte) 0);
        var released = driver.parseReport(state, state.length);
        assertEquals(0f, released.get("xbox360.a"));
        assertEquals(0f, released.get("xbox360.lt"));
        assertEquals(0f, released.get("xbox360.rt"));
        assertEquals(0f, released.get("xbox360.left_x"));
        assertTrue(driver.parseReport(state, 15).isEmpty());
    }

    @Test
    @EnabledOnOs(OS.WINDOWS)
    void windowsXInputLibraryLoadsAndEnumerates() {
        var devices = new XInputBackend().enumerate();
        if (devices.isEmpty()) return;
        var device = devices.getFirst();
        assertTrue(device.open());
        try {
            var state = new byte[16];
            assertEquals(16, device.read(state, 1));
            assertFalse(new XInputDriver().parseReport(state, state.length).isEmpty());
        } finally {
            device.close();
        }
    }

    private static class FakeApi implements XInputBackend.Api {
        private final byte[] state = new byte[16];
        private int status = XInputBackend.SUCCESS;
        private int left;
        private int right;

        @Override
        public int getState(int slot, byte[] target) {
            if (slot != 0) return XInputBackend.DEVICE_NOT_CONNECTED;
            if (status == XInputBackend.SUCCESS)
                System.arraycopy(state, 0, target, 0, state.length);
            return status;
        }

        @Override
        public int setVibration(int slot, int left, int right) {
            this.left = left;
            this.right = right;
            return status;
        }
    }
}
