package qupath.ext.controller.mapping;

import com.fasterxml.jackson.databind.ObjectMapper;
import javafx.beans.property.StringProperty;
import org.junit.jupiter.api.Test;
import qupath.ext.controller.input.ControllerDriver;
import qupath.ext.controller.input.DualSenseDriver;
import qupath.ext.controller.input.SpaceMouseDriver;
import qupath.ext.controller.input.Xbox360Driver;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class ControllerProfileTest {

    private final ObjectMapper mapper = new ObjectMapper();

    @Test
    void readsOlderProfilesAndPreservesDisabledMappings() throws Exception {
        var json = """
                {"name":"Test","pointerSensitivity":30,"panSensitivity":8,"zoomSensitivity":18,
                 "mappings":[{"inputId":"dualsense.cross","inputName":"Cross button",
                              "actionType":"NONE","actionValue":""}]}
                """;
        var profile = mapper.readValue(json, ControllerProfile.class);
        var restored = mapper.readValue(mapper.writeValueAsString(profile), ControllerProfile.class);
        assertEquals(ControllerMapping.ActionType.NONE, restored.mappings().getFirst().toControllerMapping().actionType());
        assertNull(restored.rotationSensitivity());
    }

    @Test
    void defaultProfileFitsPreferencesValueLimit() throws Exception {
        var mappings = new ArrayList<ControllerProfile.ProfileMapping>();
        for (var driver : new ControllerDriver[]{new DualSenseDriver(), new Xbox360Driver(), new SpaceMouseDriver()}) {
            for (var line : driver.defaultMappingLines()) {
                var parts = line.split("\\|", -1);
                mappings.add(new ControllerProfile.ProfileMapping(parts[0], parts[2], parts[3]));
            }
        }
        var profile = new ControllerProfile("Default", 30, 8, 18, 8.0, 10.0,
                new ControllerProfile.PrecisionSettings(5.0, 5.0, 5.0, 5.0, 5.0), mappings);
        assertTrue(mapper.writeValueAsString(profile).length() <= java.util.prefs.Preferences.MAX_VALUE_LENGTH);
    }

    @Test
    void savesSpaceMouseToggleDefaultInProfile() throws Exception {
        var mapping = new ControllerMapping("spacemouse.btn5", "Button 5",
                ControllerMapping.ActionType.SPACEMOUSE_TOGGLE_ZOOM, ControllerMapping.TOGGLE_DEFAULT_OFF);
        var precision = new ControllerProfile.PrecisionSettings(1.0, 1.25, 2.5, 3.75, 5.0);
        var profile = new ControllerProfile("Test", 30, 8, 18, 8.0, 15.0, precision,
                java.util.List.of(ControllerProfile.ProfileMapping.from(mapping)));
        var restored = mapper.readValue(mapper.writeValueAsString(profile), ControllerProfile.class);
        var binding = restored.mappings().getFirst().toControllerMapping();
        assertEquals(ControllerMapping.ActionType.SPACEMOUSE_TOGGLE_ZOOM, binding.actionType());
        assertEquals(ControllerMapping.TOGGLE_DEFAULT_OFF, binding.actionValue());
        assertEquals(15.0, restored.rotationSensitivity());
        assertEquals(precision, restored.precisionSettings());
    }

    @Test
    void analogDirectionsRoundTripWithLegacyActionIdentifiers() throws Exception {
        var mappings = java.util.List.of(
                new ControllerProfile.ProfileMapping("zoom", "SPACEMOUSE_ZOOM", ""),
                new ControllerProfile.ProfileMapping("rotate", "SPACEMOUSE_ROTATE", "Inverted"));
        var profile = new ControllerProfile("Analog", 30, 8, 18, null, null, null, mappings);
        var restored = mapper.readValue(mapper.writeValueAsString(profile), ControllerProfile.class);
        assertEquals(0.5, restored.mappings().get(0).toControllerMapping().analogValue(0.5));
        assertEquals(-0.5, restored.mappings().get(1).toControllerMapping().analogValue(0.5));
    }

    @Test
    void corruptOrOversizedProfilesCannotOverwriteExistingSlots() throws Exception {
        var namesField = ProfileStore.class.getDeclaredField("profileNamesPref");
        var slotsField = ProfileStore.class.getDeclaredField("profileSlots");
        namesField.setAccessible(true);
        slotsField.setAccessible(true);
        var names = (StringProperty) namesField.get(null);
        var slots = ((List<?>) slotsField.get(null)).stream().map(StringProperty.class::cast).toList();
        var previousNames = names.get();
        var previousSlots = slots.stream().map(StringProperty::get).toList();
        try {
            names.set("[]");
            slots.forEach(slot -> slot.set(null));
            var store = new ProfileStore();
            var valid = new ControllerProfile("Valid", 30, 8, 18, null, null, null, List.of());
            store.save(valid);
            var firstSlot = slots.getFirst().get();
            slots.get(1).set("{invalid");
            names.set("[\"Valid\",\"Broken\"]");
            assertThrows(IllegalStateException.class, () -> store.save(valid));
            assertEquals(firstSlot, slots.getFirst().get());
            assertEquals("{invalid", slots.get(1).get());
            assertEquals("[\"Valid\",\"Broken\"]", names.get());

            names.set("[\"Valid\"]");
            slots.get(1).set(null);
            var huge = new ControllerProfile("Huge", 30, 8, 18, null, null, null,
                    List.of(new ControllerProfile.ProfileMapping("id", "KEY",
                            "x".repeat(java.util.prefs.Preferences.MAX_VALUE_LENGTH))));
            assertThrows(IllegalStateException.class, () -> store.save(huge));
            assertEquals(firstSlot, slots.getFirst().get());
            assertNull(slots.get(1).get());
            assertEquals("[\"Valid\"]", names.get());
        } finally {
            for (int i = 0; i < slots.size(); i++) slots.get(i).set(previousSlots.get(i));
            names.set(previousNames);
        }
    }
}
