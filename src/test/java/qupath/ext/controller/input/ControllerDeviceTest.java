package qupath.ext.controller.input;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import qupath.ext.controller.FxTestSupport;
import qupath.ext.controller.mapping.ControllerMapping;
import qupath.ext.controller.mapping.MappingStore;

import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;

class ControllerDeviceTest {
    @BeforeAll
    static void startJavaFx() throws InterruptedException {
        FxTestSupport.start();
    }

    @Test
    void nonForcedRefreshKeepsSameHandleButManualRefreshReopensIt() throws Exception {
        FxTestSupport.run(() -> {
            var driver = new SpaceMouseDriver();
            var executor = new InputActionExecutor(null, null);
            var poller = new ControllerPoller(new MappingStore(List.of(driver)), executor, List.of(driver));
            var first = new FakeDevice("same-path");
            var nextEnumeration = new FakeDevice("same-path");
            try {
                poller.activateDevice(first, driver, false);
                assertEquals(1, first.openCount);
                poller.activateDevice(nextEnumeration, driver, false);
                assertEquals(0, first.closeCount);
                assertEquals(0, nextEnumeration.openCount);
                poller.activateDevice(nextEnumeration, driver, true);
                assertEquals(1, first.closeCount);
                assertEquals(1, nextEnumeration.openCount);
            } finally {
                poller.activateDevice(null, null, false);
            }
        });
    }

    @Test
    void startupScansOnceAndManualRefreshDetectsChanges() throws Exception {
        var f = new ScanFixture();
        try {
            FxTestSupport.run(f.poller::start);
            assertEquals(1, f.scanCount.get());
            assertFalse(f.extraScan.await(1500, TimeUnit.MILLISECONDS),
                    "Periodic HID scanning should remain disabled");

            f.devices.set(List.of(f.device));
            FxTestSupport.run(() -> {
                f.poller.refreshControllers();
                assertEquals(1, f.device.openCount);
            });
            f.devices.set(List.of());
            FxTestSupport.run(() -> {
                f.poller.refreshControllers();
                assertEquals(1, f.device.closeCount);
            });
            assertEquals(3, f.scanCount.get());
        } finally {
            FxTestSupport.run(() -> f.poller.activateDevice(null, null, false));
        }
    }

    @Test
    void spaceMouseTogglesAreIndependentAndResetToTheirDefaultsOnReconnect() throws Exception {
        FxTestSupport.run(() -> {
            var driver = new SpaceMouseDriver();
            var store = new MappingStore(List.of(driver));
            store.resetDefaults();
            store.putMapping(new ControllerMapping("spacemouse.yaw", "Yaw",
                    ControllerMapping.ActionType.SPACEMOUSE_ROTATE, ""));
            store.putMapping(new ControllerMapping("spacemouse.btn5", "Button 5",
                    ControllerMapping.ActionType.SPACEMOUSE_TOGGLE_ZOOM, ControllerMapping.TOGGLE_DEFAULT_OFF));
            store.putMapping(new ControllerMapping("spacemouse.btn6", "Button 6",
                    ControllerMapping.ActionType.SPACEMOUSE_TOGGLE_ROTATE, ControllerMapping.TOGGLE_DEFAULT_ON));
            var executor = new RecordingExecutor();
            var poller = new ControllerPoller(store, executor, List.of(driver));
            var device = new FakeDevice("space-mouse");
            device.open();
            try {
                poller.activateDevice(device, driver, false);
                var released = Map.of("spacemouse.tz", 0.5f, "spacemouse.yaw", -0.25f,
                        "spacemouse.btn5", 0f, "spacemouse.btn6", 0f);
                var pressed = Map.of("spacemouse.tz", 0.5f, "spacemouse.yaw", -0.25f,
                        "spacemouse.btn5", 1f, "spacemouse.btn6", 1f);
                poller.processValues(driver, released, false, true);
                assertEquals(0, executor.zoomCalls);
                assertEquals(1, executor.rotationCalls);
                assertEquals(-0.25, executor.lastRotation);

                poller.processValues(driver, pressed, false, true);
                poller.processValues(driver, pressed, false, true);
                assertEquals(2, executor.zoomCalls);
                assertEquals(1, executor.rotationCalls);

                poller.processValues(driver, released, true, true);
                assertEquals(2, executor.zoomCalls);
                assertEquals(1, executor.rotationCalls);
                poller.activateDevice(null, null, false);
                device.open();
                poller.activateDevice(device, driver, false);
                poller.processValues(driver, released, false, true);
                assertEquals(2, executor.zoomCalls);
                assertEquals(2, executor.rotationCalls);
            } finally {
                poller.activateDevice(null, null, false);
            }
        });
    }

    @Test
    void changingTheToggleDefaultAppliesItWithoutResettingOnUnrelatedEdits() throws Exception {
        var fixture = new AtomicReference<ToggleFixture>();
        FxTestSupport.run(() -> {
            var f = new ToggleFixture();
            fixture.set(f);
            f.store.putMapping(new ControllerMapping("spacemouse.btn5", "Button 5",
                    ControllerMapping.ActionType.SPACEMOUSE_TOGGLE_ZOOM, ControllerMapping.TOGGLE_DEFAULT_ON));
            f.device.open();
            f.poller.activateDevice(f.device, f.driver, false);
            f.poller.processValues(f.driver, Map.of("spacemouse.btn5", 1f), false, true);
            f.store.putMapping(new ControllerMapping("spacemouse.btn7", "Button 7",
                    ControllerMapping.ActionType.NONE, ""));
        });
        FxTestSupport.run(() -> {
            var f = fixture.get();
            f.poller.processValues(f.driver, Map.of("spacemouse.tz", 0.5f), false, true);
            assertEquals(0, f.executor.zoomCalls);
            f.store.putMapping(new ControllerMapping("spacemouse.btn5", "Button 5",
                    ControllerMapping.ActionType.SPACEMOUSE_TOGGLE_ZOOM, ControllerMapping.TOGGLE_DEFAULT_OFF));
        });
        FxTestSupport.run(() -> {
            var f = fixture.get();
            f.store.putMapping(new ControllerMapping("spacemouse.btn5", "Button 5",
                    ControllerMapping.ActionType.SPACEMOUSE_TOGGLE_ZOOM, ControllerMapping.TOGGLE_DEFAULT_ON));
        });
        FxTestSupport.run(() -> {
            var f = fixture.get();
            try {
                f.poller.processValues(f.driver, Map.of("spacemouse.tz", 0.5f), false, true);
                assertEquals(1, f.executor.zoomCalls);
            } finally {
                f.poller.activateDevice(null, null, false);
            }
        });
    }

    @Test
    void quarterTurnFiresOncePerPressEvenWhenAnalogRotationIsDisabled() throws Exception {
        FxTestSupport.run(() -> {
            var driver = new SpaceMouseDriver();
            var store = new MappingStore(List.of(driver));
            store.resetDefaults();
            store.putMapping(new ControllerMapping("spacemouse.btn5", "Button 5",
                    ControllerMapping.ActionType.SPACEMOUSE_TOGGLE_ROTATE, ControllerMapping.TOGGLE_DEFAULT_OFF));
            store.putMapping(new ControllerMapping("spacemouse.btn6", "Button 6",
                    ControllerMapping.ActionType.QUPATH_ROTATE_90_CLOCKWISE, ""));
            var executor = new RecordingExecutor();
            var poller = new ControllerPoller(store, executor, List.of(driver));
            var device = new FakeDevice("space-mouse-rotate");
            device.open();
            try {
                poller.activateDevice(device, driver, false);
                poller.processValues(driver, Map.of("spacemouse.btn6", 1f), false, true);
                poller.processValues(driver, Map.of("spacemouse.btn6", 1f), false, true);
                assertEquals(1, executor.quarterTurns);
                poller.processValues(driver, Map.of("spacemouse.btn6", 0f), false, true);
                poller.processValues(driver, Map.of("spacemouse.btn6", 1f), false, true);
                assertEquals(2, executor.quarterTurns);
            } finally {
                poller.activateDevice(null, null, false);
            }
        });
    }

    @Test
    void speedToggleDefaultsToPreciseAndAppliesToPanZoomAndRotation() throws Exception {
        FxTestSupport.run(() -> {
            var driver = new SpaceMouseDriver();
            var store = new MappingStore(List.of(driver));
            store.resetDefaults();
            store.putMapping(new ControllerMapping("spacemouse.yaw", "Yaw",
                    ControllerMapping.ActionType.SPACEMOUSE_ROTATE, ""));
            store.putMapping(new ControllerMapping("spacemouse.btn7", "Button 7",
                    ControllerMapping.ActionType.CONTROLLER_TOGGLE_PAN_SPEED, ControllerMapping.SPEED_DEFAULT_PRECISE));
            var executor = new RecordingExecutor();
            var poller = new ControllerPoller(store, executor, List.of(driver));
            var device = new FakeDevice("space-mouse-speed");
            device.open();
            try {
                poller.activateDevice(device, driver, false);
                var released = Map.of("spacemouse.tx", 1f, "spacemouse.tz", 1f,
                        "spacemouse.yaw", 1f, "spacemouse.btn7", 0f);
                var pressed = Map.of("spacemouse.tx", 1f, "spacemouse.tz", 1f,
                        "spacemouse.yaw", 1f, "spacemouse.btn7", 1f);
                poller.processValues(driver, released, false, true);
                assertTrue(executor.precise);
                assertEquals(1.0, executor.lastPanX, 1e-12);
                assertEquals(1, executor.zoomCalls);
                assertEquals(1, executor.rotationCalls);

                poller.processValues(driver, pressed, false, true);
                assertFalse(executor.precise);
                assertEquals(1.0, executor.lastPanX, 1e-12);
                poller.processValues(driver, pressed, false, true);
                assertFalse(executor.precise);
                poller.activateDevice(null, null, false);
                device.open();
                poller.activateDevice(device, driver, false);
                assertTrue(executor.precise);
                poller.processValues(driver, released, false, true);
                poller.processValues(driver, pressed, false, true);
                assertFalse(executor.precise);
            } finally {
                poller.activateDevice(null, null, false);
            }
        });
    }

    @Test
    void speedTogglePreservesSelectionOnUnrelatedEditsAndResetsWhenDefaultChanges() throws Exception {
        var fixture = new AtomicReference<ToggleFixture>();
        FxTestSupport.run(() -> {
            var f = new ToggleFixture();
            fixture.set(f);
            f.store.putMapping(new ControllerMapping("spacemouse.btn7", "Button 7",
                    ControllerMapping.ActionType.CONTROLLER_TOGGLE_PAN_SPEED, ControllerMapping.SPEED_DEFAULT_FAST));
            f.device.open();
            f.poller.activateDevice(f.device, f.driver, false);
            assertFalse(f.executor.precise);
            f.poller.processValues(f.driver, Map.of("spacemouse.btn7", 1f), false, true);
            assertTrue(f.executor.precise);
            f.store.putMapping(new ControllerMapping("spacemouse.btn8", "Button 8",
                    ControllerMapping.ActionType.NONE, ""));
        });
        FxTestSupport.run(() -> {
            var f = fixture.get();
            assertTrue(f.executor.precise);
            f.store.putMapping(new ControllerMapping("spacemouse.btn7", "Button 7",
                    ControllerMapping.ActionType.CONTROLLER_TOGGLE_PAN_SPEED, ControllerMapping.SPEED_DEFAULT_PRECISE));
        });
        FxTestSupport.run(() -> {
            var f = fixture.get();
            f.store.putMapping(new ControllerMapping("spacemouse.btn7", "Button 7",
                    ControllerMapping.ActionType.CONTROLLER_TOGGLE_PAN_SPEED, ControllerMapping.SPEED_DEFAULT_FAST));
        });
        FxTestSupport.run(() -> {
            var f = fixture.get();
            try {
                assertFalse(f.executor.precise);
            } finally {
                f.poller.activateDevice(null, null, false);
            }
        });
    }

    @Test
    void reconnectSynchronizesDualSenseLedWithFastDefault() throws Exception {
        FxTestSupport.run(() -> {
            var driver = new RecordingDualSenseDriver();
            var store = new MappingStore(List.of(driver));
            store.resetDefaults();
            var poller = new ControllerPoller(store, new RecordingExecutor(), List.of(driver));
            var device = new FakeDevice("dualsense-led");
            device.open();
            try {
                poller.activateDevice(device, driver, false);
                assertEquals(Boolean.FALSE, driver.led);
                poller.processValues(driver, Map.of("dualsense.r3", 1f), false, true);
                assertEquals(Boolean.TRUE, driver.led);
                poller.activateDevice(null, null, false);
                device.open();
                poller.activateDevice(device, driver, false);
                assertEquals(Boolean.FALSE, driver.led);
            } finally {
                poller.activateDevice(null, null, false);
            }
        });
    }

    private static class RecordingDualSenseDriver extends DualSenseDriver {
        private Boolean led;
        @Override public boolean setMicMuteLed(HidDevice device, boolean muted) {
            led = muted;
            return true;
        }
    }

    private static class ToggleFixture {
        private final SpaceMouseDriver driver = new SpaceMouseDriver();
        private final MappingStore store = new MappingStore(List.of(driver));
        private final RecordingExecutor executor = new RecordingExecutor();
        private final ControllerPoller poller = new ControllerPoller(store, executor, List.of(driver));
        private final FakeDevice device = new FakeDevice("space-mouse-default");

        ToggleFixture() { store.resetDefaults(); }
    }

    private static class ScanFixture {
        private final SpaceMouseDriver driver = new SpaceMouseDriver();
        private final AtomicReference<List<HidDevice>> devices = new AtomicReference<>(List.of());
        private final AtomicInteger scanCount = new AtomicInteger();
        private final CountDownLatch extraScan = new CountDownLatch(1);
        private final FakeDevice device = new FakeDevice("space-mouse-scanner") {
            @Override public int getVendorId() { return 0x256f; }
            @Override public int getUsagePage() { return 1; }
            @Override public int getUsage() { return 8; }
        };
        private final ControllerPoller poller = new ControllerPoller(
                new MappingStore(List.of(driver)), new RecordingExecutor(), List.of(driver), () -> {
                    if (scanCount.incrementAndGet() > 1) extraScan.countDown();
                    return devices.get();
                });
    }

    private static class RecordingExecutor extends InputActionExecutor {
        private int zoomCalls;
        private int rotationCalls;
        private double lastRotation;
        private int quarterTurns;
        private boolean precise;
        private double lastPanX;

        RecordingExecutor() { super(null, null); }
        @Override public void zoomContinuous(double value) { zoomCalls++; }
        @Override public void rotateContinuous(double value) { rotationCalls++; lastRotation = value; }
        @Override public void rotateClockwiseQuarterTurn() { quarterTurns++; }
        @Override public void releaseAllHeldInputs() {}
        @Override public void panViewer(double x, double y) { lastPanX = x; }
        @Override public void setPreciseNavigation(boolean value) {
            super.setPreciseNavigation(value);
            precise = value;
        }
    }

    private static class FakeDevice implements HidDevice {
        private final String path;
        private volatile boolean open;
        private int openCount;
        private int closeCount;

        FakeDevice(String path) {
            this.path = path;
        }

        @Override public String getPath() { return path; }
        @Override public int getVendorId() { return 0; }
        @Override public int getProductId() { return 0; }
        @Override public int getUsagePage() { return 0; }
        @Override public int getUsage() { return 0; }
        @Override public int getInterfaceNumber() { return 0; }
        @Override public String getProduct() { return "Test controller"; }
        @Override public boolean isOpen() { return open; }
        @Override public boolean open() { openCount++; open = true; return true; }
        @Override public void close() { closeCount++; open = false; }
        @Override public String getLastErrorMessage() { return ""; }
        @Override public int write(byte[] payload, int length, byte reportId) { return length + 1; }
        @Override public boolean equals(Object other) {
            return other instanceof FakeDevice device && path.equals(device.path);
        }
        @Override public int hashCode() { return path.hashCode(); }

        @Override
        public int read(byte[] buffer, int timeout) {
            try {
                Thread.sleep(10);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            return 0;
        }
    }
}
