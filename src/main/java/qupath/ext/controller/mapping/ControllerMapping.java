package qupath.ext.controller.mapping;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.Objects;

public record ControllerMapping(String inputId, String inputName, ActionType actionType, String actionValue) {

    private static final Logger logger = LoggerFactory.getLogger(ControllerMapping.class);
    public static final String TOGGLE_DEFAULT_ON = "Initially enabled";
    public static final String TOGGLE_DEFAULT_OFF = "Initially disabled";
    public static final String SPEED_DEFAULT_FAST = "Initially fast";
    public static final String SPEED_DEFAULT_PRECISE = "Initially precise";
    public static final String ANALOG_NORMAL = "Normal";
    public static final String ANALOG_INVERTED = "Inverted";

    public ControllerMapping {
        inputId     = Objects.requireNonNullElse(inputId,     "");
        inputName   = Objects.requireNonNullElse(inputName,   inputId);
        actionType  = Objects.requireNonNullElse(actionType,  ActionType.NONE);
        actionValue = Objects.requireNonNullElse(actionValue, "");
        if ((actionType == ActionType.SPACEMOUSE_ZOOM || actionType == ActionType.SPACEMOUSE_ROTATE)
                && !actionValue.isBlank() && !ANALOG_NORMAL.equals(actionValue)
                && !ANALOG_INVERTED.equals(actionValue))
            logger.warn("Unknown analog direction '{}' for {}; using Normal", actionValue, inputId);
    }

    public double analogValue(double value) {
        return ANALOG_INVERTED.equals(actionValue) ? -value : value;
    }

    public enum ActionType {
        // Shown in the mapping dropdown
        NONE("Disabled"),
        KEY("Keyboard key"),
        MOUSE_BUTTON("Mouse button"),
        MOUSE_WHEEL("Mouse wheel"),
        MOUSE_SHIFT_RIGHT_CLICK("Shift + right click"),
        MOUSE_MOVE_X("Mouse move X"),
        MOUSE_MOVE_Y("Mouse move Y"),
        CONTROLLER_TOGGLE_INPUT("Toggle controller input *"),
        CONTROLLER_TOGGLE_PAN_SPEED("Toggle fast/precise navigation *"),
        QUPATH_PAN_X("QuPath pan X *"),
        QUPATH_PAN_Y("QuPath pan Y *"),
        QUPATH_ZOOM_IN("QuPath zoom in *"),
        QUPATH_ZOOM_OUT("QuPath zoom out *"),
        QUPATH_ROTATE_90_CLOCKWISE("Rotate 90 degrees clockwise *"),
        QUPATH_TOOL_NEXT("QuPath next tool *"),
        QUPATH_TOOL_PREVIOUS("QuPath previous tool *"),
        QUPATH_UNDO("QuPath undo *"),
        QUPATH_SHOW_ANNOTATIONS("QuPath show annotations *"),
        QUPATH_FILL_ANNOTATIONS("QuPath fill annotations *"),
        QUPATH_SHOW_ANNOTATION_NAMES("QuPath show annotation names *"),
        QUPATH_SHOW_DETECTIONS("QuPath show detections *"),
        QUPATH_FILL_DETECTIONS("QuPath fill detections *"),
        QUPATH_TOGGLE_PIXEL_CLASSIFICATION("QuPath show overlay *"),
        QUPATH_COMMAND("QuPath command..."),
        /**
         * Continuous bidirectional zoom driven by a signed analog axis.
         * Positive values zoom in; negative values zoom out.  Used by the
         * SpaceMouse Z (push/pull) axis and mappable to any analog input.
         */
        // Keep these identifiers for compatibility with saved mappings and profiles.
        SPACEMOUSE_ZOOM("Analog zoom *"),
        SPACEMOUSE_ROTATE("Analog rotation *"),
        SPACEMOUSE_TOGGLE_ZOOM("Toggle analog zoom *"),
        SPACEMOUSE_TOGGLE_ROTATE("Toggle analog rotation *"),
        // Hidden from dropdown — achievable via QuPath command...
        QUPATH_CLOSE_DIALOG("QuPath close dialog *"),
        QUPATH_SLIDE_OVERVIEW("QuPath slide overview *"),
        QUPATH_TOGGLE_SIDEBAR("QuPath show analysis pane *"),
        QUPATH_COMMAND_LIST("QuPath command list");

        private final String label;

        ActionType(String label) { this.label = label; }

        @Override
        public String toString() { return label; }
    }
}
