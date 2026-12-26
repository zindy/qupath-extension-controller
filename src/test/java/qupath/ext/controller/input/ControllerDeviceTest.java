package qupath.ext.controller.input;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import qupath.ext.controller.FxTestSupport;
import qupath.ext.controller.mapping.ControllerMapping;
import qupath.ext.controller.mapping.MappingStore;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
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
    void reopeningSameDeviceRetiresOldReaderBeforeItCanRetryOrClearNewInput() throws Exception {
        var firstReadStarted = new CountDownLatch(1);
        var releaseFirstRead = new CountDownLatch(1);
        var secondReadStarted = new CountDownLatch(1);
        var releaseSecondRead = new CountDownLatch(1);
        var oldReaderRetried = new CountDownLatch(1);
        var firstReader = new AtomicReference<Thread>();
        var releases = new AtomicInteger();
        var scans = new AtomicInteger();
        var driver = new SpaceMouseDriver();
        var executor = new RecordingExecutor() {
            @Override public void releaseAllHeldInputs() { releases.incrementAndGet(); }
        };
        var device = new FakeDevice("reopened") {
            @Override public int read(byte[] buffer, int timeout) {
                var thread = Thread.currentThread();
                if (firstReader.compareAndSet(null, thread)) {
                    firstReadStarted.countDown();
                    await(releaseFirstRead);
                    throw new IllegalStateException("Device closed during read");
                }
                if (thread == firstReader.get()) {
                    oldReaderRetried.countDown();
                    return 0;
                }
                secondReadStarted.countDown();
                await(releaseSecondRead);
                return 0;
            }
        };
        var poller = new ControllerPoller(new MappingStore(List.of(driver)), executor, List.of(driver), () -> {
            scans.incrementAndGet();
            return List.of();
        });
        try {
            FxTestSupport.run(() -> poller.activateDevice(device, driver, false));
            assertTrue(firstReadStarted.await(5, TimeUnit.SECONDS));
            FxTestSupport.run(() -> poller.activateDevice(device, driver, true));
            assertTrue(secondReadStarted.await(5, TimeUnit.SECONDS));
            assertEquals(2, releases.get());
            releaseFirstRead.countDown();
            assertFalse(oldReaderRetried.await(1, TimeUnit.SECONDS));
            FxTestSupport.run(() -> assertEquals(2, releases.get()));
            assertEquals(0, scans.get());
        } finally {
            releaseFirstRead.countDown();
            releaseSecondRead.countDown();
            FxTestSupport.run(() -> poller.activateDevice(null, null, false));
        }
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
    void manualSelectionKeepsInactiveDevicesClosedAndSurvivesRefresh() throws Exception {
        var xbox = new Xbox360Driver();
        var xinput = new XInputDriver();
        var spaceMouse = new SpaceMouseDriver();
        var drivers = List.of(xbox, xinput, spaceMouse);
        FakeDevice xboxHid = new FakeDevice("xbox-hid") {
            @Override public int getVendorId() { return 0x045e; }
            @Override public int getProductId() { return 0x028e; }
            @Override public int getUsagePage() { return 1; }
            @Override public int getUsage() { return 5; }
        };
        FakeDevice spaceHid = new FakeDevice("space-hid") {
            @Override public int getVendorId() { return 0x256f; }
            @Override public int getUsagePage() { return 1; }
            @Override public int getUsage() { return 8; }
        };
        var devices = new AtomicReference<List<HidDevice>>(List.of(xboxHid));
        var xinputApi = new XInputBackend.Api() {
            @Override public int getState(int slot, byte[] state) {
                return slot == 0 ? XInputBackend.SUCCESS : XInputBackend.DEVICE_NOT_CONNECTED;
            }
            @Override public int setVibration(int slot, int left, int right) { return XInputBackend.SUCCESS; }
        };
        var poller = new ControllerPoller(new MappingStore(drivers), new RecordingExecutor(), drivers,
                devices::get, new XInputBackend(xinputApi));
        try {
            FxTestSupport.run(poller::refreshControllers);
            FxTestSupport.run(() -> {
                assertEquals("XInput controller 1", poller.deviceNameProperty().get());
                assertEquals(0, xboxHid.openCount);
                devices.set(List.of(xboxHid, spaceHid));
                poller.refreshControllers();
                assertEquals(0, spaceHid.openCount);
            });
            FxTestSupport.run(() -> {
                assertEquals("XInput controller 1", poller.deviceNameProperty().get());
                assertEquals(2, poller.availableControllers().size());
                var spaceChoice = poller.availableControllers().stream()
                        .filter(choice -> choice.device().equals(spaceHid)).findFirst().orElseThrow();
                assertTrue(poller.selectController(spaceChoice));
                assertEquals(1, spaceHid.openCount);
            });
            FxTestSupport.run(() -> {
                assertEquals("Test controller", poller.deviceNameProperty().get());
                devices.set(List.of(spaceHid, xboxHid));
                poller.refreshControllers();
                assertEquals(2, spaceHid.openCount);
                assertEquals(0, xboxHid.openCount);
            });
            FxTestSupport.run(() -> {
                devices.set(List.of(xboxHid));
                poller.refreshControllers();
                assertEquals(2, spaceHid.closeCount);
            });
            FxTestSupport.run(() -> {
                assertNull(poller.selectedControllerProperty().get());
                assertEquals(1, poller.availableControllers().size());
                poller.refreshControllers();
            });
            FxTestSupport.run(() -> assertNull(poller.selectedControllerProperty().get()));
        } finally {
            FxTestSupport.run(() -> poller.activateDevice(null, null, false));
        }
    }

    @Test
    void selectingDisconnectedXinputDeviceFailsWithoutAnotherScan() throws Exception {
        var driver = new XInputDriver();
        var secondConnected = new AtomicBoolean(true);
        var scans = new AtomicInteger();
        var api = new XInputBackend.Api() {
            @Override public int getState(int slot, byte[] state) {
                return slot == 0 || (slot == 1 && secondConnected.get())
                        ? XInputBackend.SUCCESS : XInputBackend.DEVICE_NOT_CONNECTED;
            }
            @Override public int setVibration(int slot, int left, int right) { return XInputBackend.SUCCESS; }
        };
        var poller = new ControllerPoller(new MappingStore(List.of(driver)), new RecordingExecutor(),
                List.of(driver), () -> {
                    scans.incrementAndGet();
                    return List.of();
                }, new XInputBackend(api));
        try {
            FxTestSupport.run(poller::refreshControllers);
            FxTestSupport.run(() -> {
                assertEquals(2, poller.availableControllers().size());
                secondConnected.set(false);
                var disconnected = poller.availableControllers().get(1);
                assertFalse(poller.selectController(disconnected));
                assertTrue(disconnected.device().getLastErrorMessage().contains("1167"));
                assertEquals(1, scans.get());
            });
            FxTestSupport.run(() -> assertNull(poller.selectedControllerProperty().get()));
        } finally {
            FxTestSupport.run(() -> poller.activateDevice(null, null, false));
        }
    }

    @Test
    void hidNamesUseManufacturerProductAndIdFallbacksWithoutMergingDevices() throws Exception {
        var driver = new SpaceMouseDriver();
        FakeDevice first = new NamingDevice("first") {
            @Override public String getManufacturer() { return " Acme "; }
            @Override public String getProduct() { return " Mouse "; }
        };
        FakeDevice alreadyNamed = new NamingDevice("named") {
            @Override public String getManufacturer() { return "Acme"; }
            @Override public String getProduct() { return "ACME Mouse"; }
        };
        FakeDevice noProduct = new NamingDevice("no-product") {
            @Override public int getProductId() { return 0x1234; }
            @Override public String getProduct() { return "  "; }
        };
        FakeDevice duplicate = new NamingDevice("duplicate") {
            @Override public String getManufacturer() { return "Acme"; }
            @Override public String getProduct() { return "Mouse"; }
        };
        FakeDevice manufacturerOnly = new NamingDevice("manufacturer-only") {
            @Override public int getProductId() { return 0x5678; }
            @Override public String getManufacturer() { return "Acme"; }
            @Override public String getProduct() { return null; }
        };
        var poller = new ControllerPoller(new MappingStore(List.of(driver)), new RecordingExecutor(),
                List.of(driver), () -> List.of(first, alreadyNamed, noProduct, duplicate, manufacturerOnly));
        try {
            FxTestSupport.run(poller::refreshControllers);
            FxTestSupport.run(() -> assertEquals(List.of("Acme Mouse (1)", "ACME Mouse",
                            "Controller (256F:1234)", "Acme Mouse (2)", "Acme controller (256F:5678)"),
                    poller.availableControllers().stream().map(ControllerPoller.ControllerChoice::displayName).toList()));
        } finally {
            FxTestSupport.run(() -> poller.activateDevice(null, null, false));
        }
    }

    @Test
    void databaseNamesRecognizedHidDevicesWithoutDiscardingMoreSpecificReportedNames() throws Exception {
        var driver = new Sn30ProDriver();
        FakeDevice generic = new FakeDevice("generic") {
            @Override public int getVendorId() { return 0x2dc8; }
            @Override public int getProductId() { return 0x6101; }
            @Override public int getUsagePage() { return 1; }
            @Override public int getUsage() { return 5; }
            @Override public String getProduct() { return "Wireless Controller"; }
        };
        FakeDevice detailed = new FakeDevice("detailed") {
            @Override public int getVendorId() { return 0x2dc8; }
            @Override public int getProductId() { return 0x6101; }
            @Override public int getUsagePage() { return 1; }
            @Override public int getUsage() { return 5; }
            @Override public String getProduct() { return "8BitDo SN30 Pro Special"; }
        };
        var poller = new ControllerPoller(new MappingStore(List.of(driver)), new RecordingExecutor(),
                List.of(driver), () -> List.of(generic, detailed));
        try {
            FxTestSupport.run(poller::refreshControllers);
            FxTestSupport.run(() -> assertEquals(List.of("8BitDo SN30 Pro", "8BitDo SN30 Pro Special"),
                    poller.availableControllers().stream().map(ControllerPoller.ControllerChoice::displayName).toList()));
        } finally {
            FxTestSupport.run(() -> poller.activateDevice(null, null, false));
        }
    }

    @Test
    void readFailureDoesNotAutomaticallyActivateADifferentController() throws Exception {
        var driver = new SpaceMouseDriver();
        FakeDevice failed = new FakeDevice("failed-controller") {
            @Override public int getVendorId() { return 0x256f; }
            @Override public int getUsagePage() { return 1; }
            @Override public int getUsage() { return 8; }
            @Override public int read(byte[] buffer, int timeout) { return -1; }
        };
        FakeDevice other = new FakeDevice("other-controller") {
            @Override public int getVendorId() { return 0x256f; }
            @Override public int getUsagePage() { return 1; }
            @Override public int getUsage() { return 8; }
        };
        var scans = new AtomicInteger();
        var recoveryScan = new CountDownLatch(1);
        var poller = new ControllerPoller(new MappingStore(List.of(driver)), new RecordingExecutor(),
                List.of(driver), () -> {
                    if (scans.incrementAndGet() == 1) return List.of(failed);
                    recoveryScan.countDown();
                    return List.of(other);
                });
        try {
            FxTestSupport.run(poller::refreshControllers);
            assertTrue(recoveryScan.await(10, TimeUnit.SECONDS));
            FxTestSupport.run(() -> {});
            FxTestSupport.run(() -> {
                assertNull(poller.selectedControllerProperty().get());
                assertEquals(1, poller.availableControllers().size());
                assertEquals(0, other.openCount);
            });
        } finally {
            FxTestSupport.run(() -> poller.activateDevice(null, null, false));
        }
    }

    @Test
    void chooserHidesAuxiliaryInterfacesOnlyForTheSamePhysicalController() throws Exception {
        var driver = new SpaceMouseDriver();
        var firstId = UUID.fromString("12345678-0000-0000-0000-000000000001");
        var secondId = UUID.fromString("12345678-0000-0000-0000-000000000002");
        FakeDevice preferred = new FakeDevice("receiver-motion") {
            @Override public int getVendorId() { return 0x256f; }
            @Override public int getProductId() { return 0xc652; }
            @Override public int getUsagePage() { return 1; }
            @Override public int getUsage() { return 8; }
            @Override public UUID getPhysicalDeviceId() { return firstId; }
        };
        FakeDevice auxiliary = new FakeDevice("receiver-auxiliary") {
            @Override public int getVendorId() { return 0x256f; }
            @Override public int getProductId() { return 0xc652; }
            @Override public int getUsagePage() { return 0xff0a; }
            @Override public int getUsage() { return 1; }
            @Override public UUID getPhysicalDeviceId() { return firstId; }
        };
        FakeDevice separateFallback = new FakeDevice("separate-receiver") {
            @Override public int getVendorId() { return 0x256f; }
            @Override public int getProductId() { return 0xc652; }
            @Override public int getUsagePage() { return 0xff0a; }
            @Override public int getUsage() { return 1; }
            @Override public UUID getPhysicalDeviceId() { return secondId; }
        };
        FakeDevice unknownGroup = new FakeDevice("unknown-group") {
            @Override public int getVendorId() { return 0x256f; }
            @Override public int getProductId() { return 0xc652; }
        };
        var poller = new ControllerPoller(new MappingStore(List.of(driver)), new RecordingExecutor(),
                List.of(driver), () -> List.of(auxiliary, preferred, separateFallback, unknownGroup));
        try {
            FxTestSupport.run(poller::refreshControllers);
            FxTestSupport.run(() -> {
                var devices = poller.availableControllers().stream()
                        .map(ControllerPoller.ControllerChoice::device).toList();
                assertEquals(List.of(preferred, separateFallback, unknownGroup), devices);
                assertEquals(1, preferred.openCount);
                assertEquals(0, auxiliary.openCount);
                assertEquals(0, separateFallback.openCount);
                assertEquals(0, unknownGroup.openCount);
            });
        } finally {
            FxTestSupport.run(() -> poller.activateDevice(null, null, false));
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
    void defaultSpaceMouseLayoutStartsZoomEnabledAndRotationDisabled() throws Exception {
        FxTestSupport.run(() -> {
            var driver = new SpaceMouseDriver();
            var store = new MappingStore(List.of(driver));
            store.resetDefaults();
            var executor = new RecordingExecutor();
            var poller = new ControllerPoller(store, executor, List.of(driver));
            var device = new FakeDevice("space-mouse-defaults");
            device.open();
            try {
                poller.activateDevice(device, driver, false);
                poller.processValues(driver, Map.of("spacemouse.tz", 0.5f, "spacemouse.yaw", 0.5f,
                        "spacemouse.btn27", 0f), false, true);
                assertEquals(1, executor.zoomCalls);
                assertEquals(0, executor.rotationCalls);
                poller.processValues(driver, Map.of("spacemouse.tz", 0.5f, "spacemouse.yaw", 0.5f,
                        "spacemouse.btn27", 1f), false, true);
                assertEquals(2, executor.zoomCalls);
                assertEquals(1, executor.rotationCalls);
            } finally {
                poller.activateDevice(null, null, false);
            }
        });
    }

    @Test
    void analogDirectionsApplyPerInputBeforeZoomAndRotationAreCombined() throws Exception {
        FxTestSupport.run(() -> {
            var driver = new XInputDriver();
            var store = new MappingStore(List.of(driver));
            store.resetDefaults();
            store.putMapping(new ControllerMapping("xbox360.lt_axis", "LT",
                    ControllerMapping.ActionType.SPACEMOUSE_ZOOM, ControllerMapping.ANALOG_NORMAL));
            store.putMapping(new ControllerMapping("xbox360.rt_axis", "RT",
                    ControllerMapping.ActionType.SPACEMOUSE_ZOOM, ControllerMapping.ANALOG_INVERTED));
            store.putMapping(new ControllerMapping("xbox360.left_x", "Left X",
                    ControllerMapping.ActionType.SPACEMOUSE_ROTATE, ""));
            store.putMapping(new ControllerMapping("xbox360.right_x", "Right X",
                    ControllerMapping.ActionType.SPACEMOUSE_ROTATE, ControllerMapping.ANALOG_INVERTED));
            var executor = new RecordingExecutor();
            var poller = new ControllerPoller(store, executor, List.of(driver));
            poller.processValues(driver, Map.of("xbox360.lt_axis", 0.75f, "xbox360.rt_axis", 0.25f,
                    "xbox360.left_x", -0.5f, "xbox360.right_x", 0.25f), false, true);
            assertEquals(0.5, executor.lastZoom);
            assertEquals(-0.75, executor.lastRotation);
            assertEquals(1, executor.zoomCalls);
            assertEquals(1, executor.rotationCalls);

            poller.processValues(driver, Map.of("xbox360.lt_axis", 0.5f, "xbox360.rt_axis", 0.5f,
                    "xbox360.left_x", 0.5f, "xbox360.right_x", 0.5f), false, true);
            poller.processValues(driver, Map.of("xbox360.lt_axis", 1f, "xbox360.right_x", 1f), true, true);
            assertEquals(1, executor.zoomCalls);
            assertEquals(1, executor.rotationCalls);

            poller.processValues(driver, Map.of("xbox360.rt_axis", 1f, "xbox360.right_x", 1f), false, true);
            assertEquals(-1.0, executor.lastZoom);
            assertEquals(-1.0, executor.lastRotation);
        });
    }

    @Test
    void directAnalogExecutionAlsoRespectsInversion() {
        var executor = new RecordingExecutor();
        executor.execute(new ControllerMapping("axis", "Axis",
                ControllerMapping.ActionType.SPACEMOUSE_ZOOM, ControllerMapping.ANALOG_INVERTED), 0.5f);
        executor.execute(new ControllerMapping("axis", "Axis",
                ControllerMapping.ActionType.SPACEMOUSE_ROTATE, ControllerMapping.ANALOG_INVERTED), -0.25f);
        assertEquals(-0.5, executor.lastZoom);
        assertEquals(0.25, executor.lastRotation);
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
            store.putMapping(new ControllerMapping("spacemouse.btn5", "Button 5",
                    ControllerMapping.ActionType.NONE, ""));
            store.putMapping(new ControllerMapping("spacemouse.btn27", "Button 27",
                    ControllerMapping.ActionType.NONE, ""));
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
            f.store.putMapping(new ControllerMapping("spacemouse.btn5", "Button 5",
                    ControllerMapping.ActionType.NONE, ""));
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
        private double lastZoom;
        private int rotationCalls;
        private double lastRotation;
        private int quarterTurns;
        private boolean precise;
        private double lastPanX;

        RecordingExecutor() { super(null, null); }
        @Override public void zoomContinuous(double value) { zoomCalls++; lastZoom = value; }
        @Override public void rotateContinuous(double value) { rotationCalls++; lastRotation = value; }
        @Override public void rotateClockwiseQuarterTurn() { quarterTurns++; }
        @Override public void releaseAllHeldInputs() {}
        @Override public void panViewer(double x, double y) { lastPanX = x; }
        @Override public void setPreciseNavigation(boolean value) {
            super.setPreciseNavigation(value);
            precise = value;
        }
    }

    private static class NamingDevice extends FakeDevice {
        NamingDevice(String path) { super(path); }
        @Override public int getVendorId() { return 0x256f; }
        @Override public int getUsagePage() { return 1; }
        @Override public int getUsage() { return 8; }
    }

    private static void await(CountDownLatch latch) {
        try {
            if (!latch.await(5, TimeUnit.SECONDS))
                throw new IllegalStateException("Timed out waiting for test latch");
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Interrupted waiting for test latch", e);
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
