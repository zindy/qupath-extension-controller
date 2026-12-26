package qupath.ext.controller.mapping;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import qupath.ext.controller.FxTestSupport;
import qupath.ext.controller.input.ControllerDriver;
import qupath.ext.controller.input.DualSenseDriver;
import qupath.ext.controller.input.SpaceMouseDriver;
import qupath.ext.controller.input.Xbox360Driver;

import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;

class MappingStoreTest {

    @BeforeAll
    static void startJavaFx() throws InterruptedException {
        FxTestSupport.start();
    }

    @Test
    void disabledMappingsSurviveRestartAndProfileRoundTrip() {
        var drivers = List.<ControllerDriver>of(new DualSenseDriver(), new Xbox360Driver(), new SpaceMouseDriver());
        var store = new MappingStore(drivers);
        store.resetDefaults();
        store.putMapping(new ControllerMapping("dualsense.cross", "Cross button",
                ControllerMapping.ActionType.NONE, ""));
        var profile = store.toProfile("Test");

        var restarted = new MappingStore(drivers);
        assertEquals(ControllerMapping.ActionType.NONE, restarted.getMapping("dualsense.cross").actionType());
        restarted.applyProfileMappings(profile);
        assertEquals(ControllerMapping.ActionType.NONE, restarted.getMapping("dualsense.cross").actionType());
        assertEquals("Cross button", restarted.getMapping("dualsense.cross").inputName());
        assertEquals(ControllerMapping.ActionType.SPACEMOUSE_ZOOM,
                restarted.getMapping("spacemouse.tz").actionType());
    }

    @Test
    void oldProfilesGainDefaultsForNewControllers() {
        var drivers = List.<ControllerDriver>of(new DualSenseDriver(), new Xbox360Driver(), new SpaceMouseDriver());
        var store = new MappingStore(drivers);
        var profile = new ControllerProfile("Old", 30, 8, 18, null, null, null,
                List.of(new ControllerProfile.ProfileMapping("dualsense.cross", "NONE", "")));
        store.applyProfileMappings(profile);
        assertEquals(ControllerMapping.ActionType.NONE, store.getMapping("dualsense.cross").actionType());
        assertEquals(ControllerMapping.ActionType.SPACEMOUSE_ZOOM, store.getMapping("spacemouse.tz").actionType());
    }

    @Test
    void resetUsesRequestedSpaceMouseLayoutWithoutReplacingExistingMappingsOnReopen() {
        record Expected(ControllerMapping.ActionType type, String value) {}
        var driver = new SpaceMouseDriver();
        var store = new MappingStore(List.of(driver));
        store.resetDefaults();
        var expected = Map.ofEntries(
                Map.entry("spacemouse.tx", new Expected(ControllerMapping.ActionType.QUPATH_PAN_X, "")),
                Map.entry("spacemouse.ty", new Expected(ControllerMapping.ActionType.QUPATH_PAN_Y, "")),
                Map.entry("spacemouse.tz", new Expected(ControllerMapping.ActionType.SPACEMOUSE_ZOOM, "Normal")),
                Map.entry("spacemouse.yaw", new Expected(ControllerMapping.ActionType.SPACEMOUSE_ROTATE, "Normal")),
                Map.entry("spacemouse.btn2", new Expected(ControllerMapping.ActionType.QUPATH_COMMAND,
                        "View > Zoom > Zoom to fit")),
                Map.entry("spacemouse.btn3", new Expected(ControllerMapping.ActionType.QUPATH_TOGGLE_PIXEL_CLASSIFICATION, "")),
                Map.entry("spacemouse.btn5", new Expected(ControllerMapping.ActionType.CONTROLLER_TOGGLE_PAN_SPEED, "")),
                Map.entry("spacemouse.btn6", new Expected(ControllerMapping.ActionType.SPACEMOUSE_TOGGLE_ZOOM, "Initially enabled")),
                Map.entry("spacemouse.btn9", new Expected(ControllerMapping.ActionType.QUPATH_ROTATE_90_CLOCKWISE, "")),
                Map.entry("spacemouse.btn13", new Expected(ControllerMapping.ActionType.QUPATH_TOOL_PREVIOUS, "")),
                Map.entry("spacemouse.btn14", new Expected(ControllerMapping.ActionType.QUPATH_TOOL_NEXT, "")),
                Map.entry("spacemouse.btn15", new Expected(ControllerMapping.ActionType.QUPATH_SHOW_ANNOTATIONS, "")),
                Map.entry("spacemouse.btn16", new Expected(ControllerMapping.ActionType.QUPATH_SHOW_DETECTIONS, "")),
                Map.entry("spacemouse.btn27", new Expected(ControllerMapping.ActionType.SPACEMOUSE_TOGGLE_ROTATE, "Initially disabled")));
        for (var input : driver.inputs()) {
            var actual = store.getMapping(input.id());
            var wanted = expected.getOrDefault(input.id(), new Expected(ControllerMapping.ActionType.NONE, ""));
            assertEquals(wanted.type(), actual.actionType(), input.id());
            assertEquals(wanted.value(), actual.actionValue(), input.id());
        }

        var custom = new ControllerMapping("spacemouse.btn2", "Button 2", ControllerMapping.ActionType.KEY, "A");
        store.putMapping(custom);
        var profile = store.toProfile("Custom");
        var reopened = new MappingStore(List.of(driver));
        assertEquals(custom, reopened.getMapping(custom.inputId()));
        reopened.applyProfileMappings(profile);
        assertEquals(custom, reopened.getMapping(custom.inputId()));
    }

    @Test
    void analogDirectionSurvivesSavedMappingAndProfileRoundTrip() {
        var drivers = List.<ControllerDriver>of(new SpaceMouseDriver());
        var store = new MappingStore(drivers);
        store.putMapping(new ControllerMapping("spacemouse.tz", "Z",
                ControllerMapping.ActionType.SPACEMOUSE_ZOOM, ControllerMapping.ANALOG_INVERTED));
        var profile = store.toProfile("Inverted");
        var reopened = new MappingStore(drivers);
        assertEquals(ControllerMapping.ANALOG_INVERTED, reopened.getMapping("spacemouse.tz").actionValue());
        reopened.putMapping(new ControllerMapping("spacemouse.tz", "Z",
                ControllerMapping.ActionType.SPACEMOUSE_ZOOM, ""));
        reopened.applyProfileMappings(profile);
        assertEquals(ControllerMapping.ActionType.SPACEMOUSE_ZOOM, reopened.getMapping("spacemouse.tz").actionType());
        assertEquals(ControllerMapping.ANALOG_INVERTED, reopened.getMapping("spacemouse.tz").actionValue());
    }

    @Test
    void rotationSensitivityRoundTripsAndOldProfilesUseTheDefault() throws Exception {
        var store = new AtomicReference<MappingStore>();
        var profile = new AtomicReference<ControllerProfile>();
        FxTestSupport.run(() -> {
            var value = new MappingStore(List.of(new SpaceMouseDriver()));
            store.set(value);
            value.rotationSensitivityProperty().set(17.3);
            value.pointerSlowdownProperty().set(1.25);
            value.panSlowdownProperty().set(2);
            value.touchpadSlowdownProperty().set(2.5);
            value.zoomSlowdownProperty().set(3);
            value.rotationSlowdownProperty().set(4.25);
            profile.set(value.toProfile("Test"));
            value.rotationSensitivityProperty().set(5);
            value.applyProfile(profile.get());
        });
        FxTestSupport.run(() -> {
            assertEquals(17.3, store.get().rotationSensitivityProperty().get());
            assertEquals(1.25, store.get().pointerSlowdownProperty().get());
            assertEquals(2, store.get().panSlowdownProperty().get());
            assertEquals(2.5, store.get().touchpadSlowdownProperty().get());
            assertEquals(3, store.get().zoomSlowdownProperty().get());
            assertEquals(4.25, store.get().rotationSlowdownProperty().get());
            store.get().applyProfile(new ControllerProfile("Old", 30, 8, 18, null, null, null, List.of()));
        });
        FxTestSupport.run(() -> {
            assertEquals(MappingStore.DEFAULT_ROTATION_SENSITIVITY,
                    store.get().rotationSensitivityProperty().get());
            assertEquals(MappingStore.DEFAULT_SLOWDOWN_FACTOR, store.get().zoomSlowdownProperty().get());
        });
    }

    @Test
    void creatingStorePreservesSavedNormalSpeeds() throws Exception {
        FxTestSupport.run(() -> {
            var store = new MappingStore(List.of(new SpaceMouseDriver()));
            store.panSensitivityProperty().set(9.4);
            var reopened = new MappingStore(List.of(new SpaceMouseDriver()));
            assertEquals(9.4, reopened.panSensitivityProperty().get());
        });
    }
}
