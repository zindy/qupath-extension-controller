package qupath.ext.controller.input;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledOnOs;
import org.junit.jupiter.api.condition.OS;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

class FfmHidBackendTest {
    @Test
    void noDevicesIsAnEmptyEnumerationButOtherErrorsAreReported() {
        assertEquals(List.of(), FfmHidBackend.emptyEnumeration("No HID devices found in the system."));
        assertEquals(List.of(), FfmHidBackend.emptyEnumeration("Success"));
        var error = assertThrows(IllegalStateException.class,
                () -> FfmHidBackend.emptyEnumeration("Couldn't create udev context"));
        assertEquals("Unable to enumerate HID devices: Couldn't create udev context", error.getMessage());
    }

    @Test
    @EnabledOnOs({OS.WINDOWS, OS.MAC, OS.LINUX})
    void loadsHidapiAndEnumeratesDevices() {
        var arch = System.getProperty("os.arch");
        assumeTrue(arch.equalsIgnoreCase("amd64") || arch.equalsIgnoreCase("x86_64")
                || arch.equalsIgnoreCase("aarch64") || arch.equalsIgnoreCase("arm64"));
        var backend = new FfmHidBackend();
        assertEquals("0.16.0", backend.version());
        for (var device : backend.enumerate())
            assertFalse(device.getPath().isBlank());
    }
}
