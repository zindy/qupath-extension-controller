package qupath.ext.controller.input;

import org.junit.jupiter.api.Test;

import java.util.HashSet;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.*;

class SpaceMouseDriverTest {

    @Test
    void combinesSeparateMotionAndButtonReports() {
        var driver = new SpaceMouseDriver();
        var translation = driver.parseReport(new byte[]{1, 94, 1, 0, 0, -94, -2}, 7);
        assertEquals(1f, translation.get("spacemouse.tx"));
        assertEquals(-1f, translation.get("spacemouse.tz"));

        var pressed = driver.parseReport(new byte[]{3, 1}, 2);
        assertEquals(1f, pressed.get("spacemouse.btn1"));
        assertEquals(1f, pressed.get("spacemouse.tx"));

        var rotation = driver.parseReport(new byte[]{2, 94, 1, 0, 0, 0, 0}, 7);
        assertEquals(1f, rotation.get("spacemouse.pitch"));
        assertEquals(1f, rotation.get("spacemouse.btn1"));

        var released = driver.parseReport(new byte[]{3, 0}, 2);
        assertEquals(0f, released.get("spacemouse.btn1"));
        assertEquals(1f, released.get("spacemouse.pitch"));
    }

    @Test
    void handlesCombinedMotionAndResetsBetweenConnections() {
        var driver = new SpaceMouseDriver();
        var values = driver.parseReport(new byte[]{1, 0, 0, 0, 0, 0, 0, 94, 1, 0, 0, 0, 0}, 13);
        assertEquals(1f, values.get("spacemouse.pitch"));
        driver.reset();
        assertFalse(driver.parseReport(new byte[]{3, 0}, 2).containsKey("spacemouse.pitch"));
    }

    @Test
    void ignoresShortAndUnknownReportsWithoutChangingState() {
        var driver = new SpaceMouseDriver();
        driver.parseReport(new byte[]{3, 1}, 2);
        assertTrue(driver.parseReport(new byte[]{1, 0}, 2).isEmpty());
        assertTrue(driver.parseReport(new byte[]{2}, 1).isEmpty());
        assertTrue(driver.parseReport(new byte[]{3}, 1).isEmpty());
        assertTrue(driver.parseReport(new byte[]{0x17}, 1).isEmpty());
        assertEquals(1f, driver.parseReport(new byte[]{1, 0, 0, 0, 0, 0, 0}, 7).get("spacemouse.btn1"));
    }

    @Test
    void allDeclaredInputsHaveExactlyOneDefault() {
        for (var driver : new ControllerDriver[]{new SpaceMouseDriver(), new DualSenseDriver(), new Xbox360Driver()}) {
            var inputIds = new HashSet<String>();
            driver.inputs().forEach(input -> assertTrue(inputIds.add(input.id())));
            var defaultIds = new HashSet<String>();
            driver.defaultMappingLines().forEach(line -> assertTrue(defaultIds.add(line.split("\\|", -1)[0])));
            assertEquals(inputIds, defaultIds);
        }
    }

    @Test
    void staleMotionExpiresIndependentlyOfButtonsAndRotation() {
        var clock = new AtomicLong();
        var driver = new SpaceMouseDriver(clock::get);
        var translation = driver.parseReport(new byte[]{1, 94, 1, 0, 0, 0, 0}, 7);
        clock.set(TimeUnit.MILLISECONDS.toNanos(400));
        var rotation = driver.parseReport(new byte[]{2, 94, 1, 0, 0, 0, 0}, 7);
        assertEquals(1f, driver.currentValues(translation, TimeUnit.MILLISECONDS.toNanos(499)).get("spacemouse.tx"));
        var withButton = driver.parseReport(new byte[]{3, 1}, 2);
        var staleTranslation = driver.currentValues(withButton, TimeUnit.MILLISECONDS.toNanos(500));
        assertEquals(0f, staleTranslation.get("spacemouse.tx"));
        assertEquals(1f, staleTranslation.get("spacemouse.pitch"));
        assertEquals(1f, staleTranslation.get("spacemouse.btn1"));
        assertEquals(0f, driver.currentValues(rotation, TimeUnit.MILLISECONDS.toNanos(900)).get("spacemouse.pitch"));
        clock.set(TimeUnit.MILLISECONDS.toNanos(901));
        var refreshed = driver.parseReport(new byte[]{1, 94, 1, 0, 0, 0, 0}, 7);
        assertEquals(1f, driver.currentValues(refreshed, clock.get()).get("spacemouse.tx"));
        assertEquals(0f, driver.currentValues(refreshed, clock.get()).get("spacemouse.pitch"));
    }

    @Test
    void exposesAdditionalButtonBitsWithoutActivatingButtonTwo() {
        var driver = new SpaceMouseDriver();
        var values = driver.parseReport(new byte[]{3, (byte) 0xa4, 0x70, (byte) 0x80, (byte) 0x82}, 5);
        for (var index : new int[]{3, 6, 8, 13, 14, 15, 24, 26, 32})
            assertEquals(1f, values.get("spacemouse.btn" + index));
        assertEquals(0f, values.get("spacemouse.btn2"));
        assertEquals(0f, driver.parseReport(new byte[]{3, 0, 0, 0, 0}, 5).get("spacemouse.btn32"));
    }
}
