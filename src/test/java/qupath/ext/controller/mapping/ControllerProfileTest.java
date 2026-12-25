package qupath.ext.controller.mapping;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import qupath.ext.controller.input.ControllerDriver;
import qupath.ext.controller.input.DualSenseDriver;
import qupath.ext.controller.input.SpaceMouseDriver;
import qupath.ext.controller.input.Xbox360Driver;

import java.util.ArrayList;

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
}
