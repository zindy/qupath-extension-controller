package qupath.ext.controller.mapping;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

import java.util.List;

public record ControllerProfile(
        String name,
        double pointerSensitivity,
        double panSensitivity,
        double zoomSensitivity,
        Double touchpadSensitivity,
        Double rotationSensitivity,
        PrecisionSettings precisionSettings,
        List<ProfileMapping> mappings) {

    public record PrecisionSettings(
            Double pointer, Double pan, Double touchpad, Double zoom, Double rotation) {}

    /**
     * A single input→action binding stored inside a profile.
     * <p>
     * {@code inputName} is intentionally excluded from JSON serialisation.
     * Input names are fixed on the driver and displayed by the mapping UI. Storing
     * them would roughly double the JSON size and push profiles over the
     * Java Preferences 8 KB per-value limit once multiple drivers are registered.
     * <p>
     * {@code @JsonIgnoreProperties(ignoreUnknown = true)} ensures that profiles
     * saved by older versions of the extension (which did include {@code inputName})
     * are still loaded cleanly.
     */
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record ProfileMapping(String inputId, String actionType, String actionValue) {

        public static ProfileMapping from(ControllerMapping m) {
            return new ProfileMapping(m.inputId(), m.actionType().name(), m.actionValue());
        }

        public ControllerMapping toControllerMapping() {
            try {
                return new ControllerMapping(inputId, inputId,
                        ControllerMapping.ActionType.valueOf(actionType), actionValue);
            } catch (IllegalArgumentException e) {
                return new ControllerMapping(inputId, inputId, ControllerMapping.ActionType.NONE, "");
            }
        }
    }
}
