package qupath.ext.controller.input;

import javafx.application.Platform;
import javafx.collections.ListChangeListener;
import javafx.scene.input.KeyCode;
import javafx.stage.Popup;
import javafx.stage.Stage;
import javafx.stage.Window;
import javafx.stage.WindowEvent;
import jfxtras.scene.layout.CircularPane;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import qupath.ext.controller.mapping.ControllerMapping;
import qupath.ext.controller.mapping.MappingStore;
import qupath.lib.gui.QuPathGUI;
import qupath.lib.gui.viewer.OverlayOptions;

import java.awt.AWTException;
import java.awt.MouseInfo;
import java.awt.Robot;
import java.awt.event.InputEvent;
import java.awt.event.KeyEvent;
import java.awt.geom.Point2D;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.HashSet;

public class InputActionExecutor {

    private static final Logger logger = LoggerFactory.getLogger(InputActionExecutor.class);
    private final QuPathGUI qupath;
    private final MappingStore mappingStore;
    private volatile boolean preciseNavigation;
    private final Robot robot;
    private final Set<Integer> heldKeys = new HashSet<>();
    private final Set<Integer> heldMouseButtons = new HashSet<>();
    private double fractionalMouseX;
    private double fractionalMouseY;
    private double fractionalPanX;
    private double fractionalPanY;
    private int lastToolIndex = -1;
    private volatile List<double[]> classificationWheelSnapTargets = List.of();
    private volatile Popup activeClassificationWheelPopup;
    private volatile CircularPane activeClassificationWheelPane;
    private double[] lastClassificationWheelTarget;
    private ListChangeListener<Window> classificationWheelWatcher;

    public InputActionExecutor(QuPathGUI qupath, MappingStore mappingStore) {
        this.qupath = qupath;
        this.mappingStore = mappingStore;
        this.robot = createRobot();
    }

    private Robot createRobot() {
        try {
            var created = new Robot();
            created.setAutoDelay(0);
            return created;
        } catch (AWTException e) {
            logger.error("Unable to create java.awt.Robot; gamepad mappings cannot emit input", e);
            return null;
        }
    }

    public void execute(ControllerMapping mapping, float value) {
        switch (mapping.actionType()) {
            case QUPATH_PAN_X -> panViewer(value, 0);
            case QUPATH_PAN_Y -> panViewer(0, value);

            case QUPATH_ZOOM_IN -> zoomViewer(true);
            case QUPATH_ZOOM_OUT -> zoomViewer(false);
            case QUPATH_ROTATE_90_CLOCKWISE -> rotateClockwiseQuarterTurn();

            case QUPATH_TOOL_NEXT -> cycleTool(true);
            case QUPATH_TOOL_PREVIOUS -> cycleTool(false);
            case QUPATH_SHOW_ANNOTATIONS -> Platform.runLater(() -> {
                var o = qupath.getOverlayOptions(); if (o != null) o.showAnnotationsProperty().set(!o.showAnnotationsProperty().get()); });
            case QUPATH_FILL_ANNOTATIONS -> Platform.runLater(() -> {
                var o = qupath.getOverlayOptions(); if (o != null) o.fillAnnotationsProperty().set(!o.fillAnnotationsProperty().get()); });
            case QUPATH_SHOW_ANNOTATION_NAMES -> Platform.runLater(() -> {
                var o = qupath.getOverlayOptions(); if (o != null) o.showNamesProperty().set(!o.showNamesProperty().get()); });
            case QUPATH_SHOW_DETECTIONS -> Platform.runLater(() -> {
                var o = qupath.getOverlayOptions(); if (o != null) o.showDetectionsProperty().set(!o.showDetectionsProperty().get()); });
            case QUPATH_FILL_DETECTIONS -> Platform.runLater(() -> {
                var o = qupath.getOverlayOptions(); if (o != null) o.fillDetectionsProperty().set(!o.fillDetectionsProperty().get()); });
            case QUPATH_TOGGLE_PIXEL_CLASSIFICATION -> Platform.runLater(() ->
                    togglePixelClassification(qupath.getOverlayOptions()));
            case QUPATH_COMMAND -> Platform.runLater(() -> fireCommand(mapping.actionValue()));
            case QUPATH_CLOSE_DIALOG -> closeTopDialog();
            case QUPATH_UNDO -> Platform.runLater(() -> fireCommand("Edit > Undo"));
            case QUPATH_SLIDE_OVERVIEW -> Platform.runLater(() -> {
                var vm = qupath.getViewerManager();
                if (vm != null) vm.showOverviewProperty().set(!vm.showOverviewProperty().get());
            });
            case QUPATH_TOGGLE_SIDEBAR -> Platform.runLater(() ->
                    qupath.showAnalysisPaneProperty().set(!qupath.showAnalysisPaneProperty().get()));
            case SPACEMOUSE_ZOOM -> zoomContinuous(mapping.analogValue(value));
            case SPACEMOUSE_ROTATE -> rotateContinuous(mapping.analogValue(value));
            case NONE -> {
            }
            default -> executeRobotAction(mapping, value);
        }
    }

    static void togglePixelClassification(OverlayOptions options) {
        if (options != null)
            options.showPixelClassificationProperty().set(!options.showPixelClassificationProperty().get());
    }

    private void executeRobotAction(ControllerMapping mapping, float value) {
        if (robot == null) return;
        switch (mapping.actionType()) {
            case KEY -> pressKey(mapping.actionValue());
            case MOUSE_BUTTON -> pressMouse(mapping.actionValue());
            case MOUSE_SHIFT_RIGHT_CLICK -> pressShiftRightClick();
            case MOUSE_WHEEL -> robot.mouseWheel(scaledWheel(mapping.actionValue()));
            case MOUSE_MOVE_X -> movePointer(value, 0);
            case MOUSE_MOVE_Y -> movePointer(0, value);
            default -> {
            }
        }
    }

    public void release(ControllerMapping mapping) {
        if (robot == null)
            return;

        switch (mapping.actionType()) {
            case KEY -> releaseKey(mapping.actionValue());
            case MOUSE_BUTTON -> releaseMouse(mapping.actionValue());
            default -> {
            }
        }
    }

    private void pressKey(String value) {
        var keyCode = parseKeyCode(value);
        if (keyCode != 0) {
            focusQuPathStage();
            robot.keyPress(keyCode);
            if (keyCode == KeyEvent.VK_SPACE)
                robot.keyRelease(keyCode);
            else
                heldKeys.add(keyCode);
        }
    }

    private void releaseKey(String value) {
        var keyCode = parseKeyCode(value);
        if (keyCode != 0) {
            robot.keyRelease(keyCode);
            heldKeys.remove(keyCode);
        }
    }

    public void releaseAllHeldInputs() {
        if (robot == null)
            return;
        var keys = new java.util.ArrayList<>(heldKeys);
        heldKeys.clear();
        for (var keyCode : keys) {
            try {
                robot.keyRelease(keyCode);
            } catch (RuntimeException e) {
                logger.warn("Unable to release held key {}", keyCode, e);
            }
        }
        var buttons = new ArrayList<>(heldMouseButtons);
        heldMouseButtons.clear();
        for (var button : buttons) {
            try {
                robot.mouseRelease(button);
            } catch (RuntimeException e) {
                logger.warn("Unable to release held mouse button {}", button, e);
            }
        }
    }

    private void holdKey(int keyCode) {
        if (keyCode == 0 || heldKeys.contains(keyCode))
            return;
        focusQuPathStage();
        robot.keyPress(keyCode);
        heldKeys.add(keyCode);
    }

    private void releaseHeldKey(int keyCode) {
        if (keyCode == 0 || !heldKeys.remove(keyCode))
            return;
        robot.keyRelease(keyCode);
    }

    private void pressShiftRightClick() {
        focusQuPathStage();
        // Install watcher before firing robot events so we catch the popup the instant it appears
        Platform.runLater(this::installClassificationWheelWatcher);
        robot.keyPress(KeyEvent.VK_SHIFT);
        robot.mousePress(InputEvent.BUTTON3_DOWN_MASK);
        robot.mouseRelease(InputEvent.BUTTON3_DOWN_MASK);
        robot.keyRelease(KeyEvent.VK_SHIFT);
    }

    private void installClassificationWheelWatcher() {
        var windows = Window.getWindows();
        if (classificationWheelWatcher != null)
            windows.removeListener(classificationWheelWatcher);
        classificationWheelWatcher = change -> {
            while (change.next()) {
                for (var window : change.getAddedSubList()) {
                    if (!(window instanceof Popup popup)) continue;
                    if (popup.getContent().isEmpty()) continue;
                    if (!(popup.getContent().get(0) instanceof CircularPane pane)) continue;
                    windows.removeListener(classificationWheelWatcher);
                    classificationWheelWatcher = null;
                    activeClassificationWheelPopup = popup;
                    activeClassificationWheelPane = pane;
                    classificationWheelSnapTargets = List.of();
                    pane.setOnAnimateInFinished(e -> {
                        if (popup.isShowing())
                            collectClassificationWheelSnapTargets(pane);
                    });
                    return;
                }
            }
        };
        windows.addListener(classificationWheelWatcher);
    }

    private void collectClassificationWheelSnapTargets(CircularPane pane) {
        var center = pane.localToScreen(pane.getLayoutBounds());
        if (center == null)
            return;
        var targets = new ArrayList<double[]>();
        for (var child : pane.getChildren()) {
            var bounds = child.localToScreen(child.getBoundsInLocal());
            if (bounds != null) {
                // Screen angle of each item from the wheel centre (y down, so clockwise), matched against the stick angle
                var angle = Math.atan2(bounds.getCenterY() - center.getCenterY(), bounds.getCenterX() - center.getCenterX());
                targets.add(new double[]{bounds.getCenterX(), bounds.getCenterY(), angle});
            }
        }
        classificationWheelSnapTargets = List.copyOf(targets);
    }

    public boolean isClassificationWheelOpen() {
        var p = activeClassificationWheelPopup;
        // Dismissing the wheel animates it out before the popup hides, so stop snapping as soon as that starts
        if (p == null || !p.isShowing() || activeClassificationWheelPane.isAnimatingOut()) {
            classificationWheelSnapTargets = List.of();
            return false;
        }
        return !classificationWheelSnapTargets.isEmpty();
    }

    public void snapClassificationWheel(double stickX, double stickY) {
        if (robot == null) return;
        var targets = classificationWheelSnapTargets;
        if (targets.isEmpty()) return;
        if (Math.sqrt(stickX * stickX + stickY * stickY) < 0.15) return;

        var stickAngle = Math.atan2(stickY, stickX);
        double[] target = null;
        var bestDiff = Double.MAX_VALUE;
        for (var candidate : targets) {
            var diff = angleDiff(candidate[2], stickAngle);
            if (diff < bestDiff) {
                bestDiff = diff;
                target = candidate;
            }
        }
        // Items can sit anywhere on the wheel (depends on the class list), so a stick held between two
        // would flicker; stay on the current item until another is closer by a quarter of the item spacing
        var hysteresis = Math.PI / (2 * targets.size());
        var last = lastClassificationWheelTarget;
        if (last != null && target != last && targets.contains(last)
                && angleDiff(last[2], stickAngle) - bestDiff < hysteresis)
            target = last;
        lastClassificationWheelTarget = target;
        robot.mouseMove((int) target[0], (int) target[1]);
    }

    private static double angleDiff(double a, double b) {
        return Math.abs(Math.IEEEremainder(a - b, 2 * Math.PI));
    }


    private int parseKeyCode(String value) {
        if (value == null || value.isBlank())
            return 0;
        var normalized = value.trim().toUpperCase(Locale.ROOT);
        if (normalized.length() == 1)
            return KeyEvent.getExtendedKeyCodeForChar(normalized.charAt(0));
        try {
            var keyCode = KeyCode.valueOf(normalized);
            return KeyEvent.class.getField("VK_" + keyCode.getName().toUpperCase(Locale.ROOT).replace(" ", "_")).getInt(null);
        } catch (Exception ignored) {
            try {
                return KeyEvent.class.getField("VK_" + normalized).getInt(null);
            } catch (Exception e) {
                logger.warn("Unknown key mapping '{}'", value);
                return 0;
            }
        }
    }

    private void pressMouse(String value) {
        var mask = mouseMask(value);
        robot.mousePress(mask);
        heldMouseButtons.add(mask);
    }

    private void releaseMouse(String value) {
        var mask = mouseMask(value);
        robot.mouseRelease(mask);
        heldMouseButtons.remove(mask);
    }

    private int mouseMask(String value) {
        return switch (value == null ? "" : value.toLowerCase(Locale.ROOT)) {
            case "middle", "button2" -> InputEvent.BUTTON2_DOWN_MASK;
            case "right", "secondary", "button3" -> InputEvent.BUTTON3_DOWN_MASK;
            default -> InputEvent.BUTTON1_DOWN_MASK;
        };
    }

    private int scaledWheel(String configured) {
        return "up".equalsIgnoreCase(configured) ? -1 : 1;
    }

    private void moveMouse(int dx, int dy) {
        var pointer = MouseInfo.getPointerInfo();
        if (pointer == null)
            return;
        var location = pointer.getLocation();
        robot.mouseMove(location.x + dx, location.y + dy);
    }

    public void movePointer(double x, double y) {
        if (robot == null)
            return;

        var magnitude = Math.sqrt(x * x + y * y);
        if (magnitude < 0.001) {
            fractionalMouseX = 0;
            fractionalMouseY = 0;
            return;
        }

        var curvedMagnitude = Math.pow(Math.min(1.0, magnitude), 1.45);
        var distance = pointerSpeed() * curvedMagnitude;
        var dx = x / magnitude * distance + fractionalMouseX;
        var dy = y / magnitude * distance + fractionalMouseY;

        var moveX = roundTowardZero(dx);
        var moveY = roundTowardZero(dy);
        fractionalMouseX = dx - moveX;
        fractionalMouseY = dy - moveY;

        if (moveX != 0 || moveY != 0)
            moveMouse(moveX, moveY);
    }

    public void panViewer(double x, double y) {
        panViewerWithSensitivity(x, y, false);
    }

    public void panTouchpad(double x, double y) {
        panViewerWithSensitivity(x, y, true);
    }

    private void panViewerWithSensitivity(double x, double y, boolean touchpad) {
        var magnitude = Math.sqrt(x * x + y * y);
        if (magnitude < 0.001) {
            fractionalPanX = 0;
            fractionalPanY = 0;
            return;
        }

        var distance = panDistance(magnitude, touchpad);
        var dx = x / magnitude * distance + fractionalPanX;
        var dy = y / magnitude * distance + fractionalPanY;

        var moveX = roundTowardZero(dx);
        var moveY = roundTowardZero(dy);
        fractionalPanX = dx - moveX;
        fractionalPanY = dy - moveY;

        if (moveX == 0 && moveY == 0)
            return;

        Platform.runLater(() -> {
            var viewer = qupath.getViewer();
            if (viewer == null || !viewer.hasServer())
                return;
            var delta = imagePanDelta(moveX, moveY, viewer.getDownsampleFactor(), viewer.getRotation());
            viewer.setCenterPixelLocation(
                    viewer.getCenterPixelX() + delta.getX(),
                    viewer.getCenterPixelY() + delta.getY());
        });
    }

    static Point2D imagePanDelta(double x, double y, double downsample, double rotation) {
        var cos = Math.cos(rotation);
        var sin = Math.sin(rotation);
        return new Point2D.Double(
                (x * cos + y * sin) * downsample,
                (y * cos - x * sin) * downsample);
    }

    public void zoomViewer(boolean zoomIn) {
        Platform.runLater(() -> {
            var viewer = qupath.getViewer();
            if (viewer == null || !viewer.hasServer())
                return;

            var current = viewer.getDownsampleFactor();
            var step = zoomStep(1);
            var factor = zoomIn ? Math.exp(-step) : Math.exp(step);
            var requested = current * factor;
            var clamped = Math.max(viewer.getMinDownsample(), Math.min(viewer.getMaxDownsample(), requested));
            if (Double.isFinite(clamped) && Math.abs(clamped - current) > 0.0001)
                viewer.setDownsampleFactor(clamped);
        });
    }

    /**
     * Continuous zoom driven by a signed analog axis value in {@code [-1, 1]}.
     * Positive values zoom in (decrease downsample); negative values zoom out.
     * Sensitivity and axis magnitude are applied so a gentle push gives a slow
     * zoom and a hard push gives a fast one.
     * <p>
     * Called directly from the poll loop rather than through
     * {@link #execute(ControllerMapping, float)} so the caller can accumulate
     * multiple axis contributions before dispatching.
     */
    public void zoomContinuous(double axisValue) {
        if (Math.abs(axisValue) < 0.001) return;
        Platform.runLater(() -> {
            var viewer = qupath.getViewer();
            if (viewer == null || !viewer.hasServer()) return;
            var current = viewer.getDownsampleFactor();
            // Scale axis magnitude through the same sensitivity knob as the
            // discrete zoom, but multiply by axis magnitude so the step is
            // proportional to how hard the user is pushing.
            var step = zoomStep(Math.abs(axisValue));
            var factor = axisValue > 0 ? Math.exp(-step) : Math.exp(step);
            var requested = current * factor;
            var clamped = Math.max(viewer.getMinDownsample(),
                    Math.min(viewer.getMaxDownsample(), requested));
            if (Double.isFinite(clamped) && Math.abs(clamped - current) > 0.0001)
                viewer.setDownsampleFactor(clamped);
        });
    }

    public void rotateContinuous(double axisValue) {
        if (Math.abs(axisValue) < 0.001) return;
        Platform.runLater(() -> {
            var viewer = qupath.getViewer();
            if (viewer == null || !viewer.hasServer()) return;
            var step = rotationStep(axisValue);
            viewer.setRotation(viewer.getRotation() + step);
        });
    }

    public void setPreciseNavigation(boolean precise) {
        preciseNavigation = precise;
    }

    static double precisionSpeed(double speed, boolean precise, double slowdown) {
        return precise ? speed / slowdown : speed;
    }

    double panDistance(double magnitude, boolean touchpad) {
        var sensitivity = touchpad ? mappingStore.touchpadSensitivityProperty().get()
                : mappingStore.panSensitivityProperty().get();
        var slowdown = touchpad ? mappingStore.touchpadSlowdownProperty().get()
                : mappingStore.panSlowdownProperty().get();
        return panDistance(sensitivity, magnitude, preciseNavigation, slowdown);
    }

    static double panDistance(double sensitivity, double magnitude, boolean precise, double slowdown) {
        var curvedMagnitude = Math.pow(Math.min(1.0, magnitude), 1.35);
        return precisionSpeed(Math.max(1, sensitivity * 3.5) * curvedMagnitude, precise, slowdown);
    }

    static double zoomStep(double sensitivity, double magnitude, boolean precise, double slowdown) {
        var step = Math.max(0.001, Math.min(0.14, sensitivity * 0.002 * magnitude));
        return precisionSpeed(step, precise, slowdown);
    }

    double zoomStep(double magnitude) {
        return zoomStep(mappingStore.zoomSensitivityProperty().get(), magnitude,
                preciseNavigation, mappingStore.zoomSlowdownProperty().get());
    }

    static double rotationStep(double sensitivity, double axisValue, boolean precise, double slowdown) {
        var magnitude = Math.max(-1, Math.min(1, axisValue));
        return precisionSpeed(Math.toRadians(magnitude * sensitivity / 10), precise, slowdown);
    }

    double rotationStep(double axisValue) {
        return rotationStep(mappingStore.rotationSensitivityProperty().get(), axisValue,
                preciseNavigation, mappingStore.rotationSlowdownProperty().get());
    }

    public void rotateClockwiseQuarterTurn() {
        Platform.runLater(() -> {
            var viewer = qupath.getViewer();
            if (viewer == null || !viewer.hasServer()) return;
            var rotation = viewer.getRotation();
            if (!Double.isFinite(rotation)) {
                logger.warn("Cannot rotate viewer with non-finite rotation {}", rotation);
                return;
            }
            viewer.setRotation(nextClockwiseQuarterTurn(rotation));
        });
    }

    static double nextClockwiseQuarterTurn(double radians) {
        var quarterTurn = Math.PI / 2;
        return (Math.floor(radians / quarterTurn) + 1) * quarterTurn;
    }

    private void cycleTool(boolean forward) {
        Platform.runLater(() -> {
            var toolManager = qupath.getToolManager();
            var tools = toolManager.getTools();
            if (tools.isEmpty())
                return;

            var selected = toolManager.getSelectedTool();
            var index = tools.indexOf(selected);
            if (index < 0)
                index = lastToolIndex >= 0 ? lastToolIndex : 0;
            index = Math.floorMod(index + (forward ? 1 : -1), tools.size());
            lastToolIndex = index;
            toolManager.setSelectedTool(tools.get(index));
        });
    }

    private void closeTopDialog() {
        Platform.runLater(() -> {
            Stage candidate = null;
            for (var window : Window.getWindows()) {
                if (!(window instanceof Stage stage) || !stage.isShowing() || stage == qupath.getStage())
                    continue;
                if (candidate == null || stage.isFocused())
                    candidate = stage;
            }
            if (candidate != null)
                candidate.fireEvent(new WindowEvent(candidate, WindowEvent.WINDOW_CLOSE_REQUEST));
        });
    }

    private int roundTowardZero(double value) {
        return value < 0 ? (int)Math.ceil(value) : (int)Math.floor(value);
    }

    double pointerSpeed() {
        return precisionSpeed(Math.max(1, mappingStore.pointerSensitivityProperty().get()),
                preciseNavigation, mappingStore.pointerSlowdownProperty().get());
    }

    private void fireCommand(String value) {
        if (value == null || value.isBlank())
            return;
        var scene = qupath.getStage().getScene();
        if (scene == null || scene.getRoot() == null)
            return;
        var parts = value.split(" > ");
        if (!fireMenuPath(scene.getRoot(), parts))
            logger.warn("Could not find QuPath command: {}", value);
    }

    public static List<String> enumerateMenuCommands(javafx.scene.Parent root) {
        var commands = new java.util.ArrayList<String>();
        collectMenuCommands(root, new java.util.ArrayDeque<>(), commands);
        commands.sort(String::compareToIgnoreCase);
        return commands;
    }

    private static void collectMenuCommands(
            javafx.scene.Parent root,
            java.util.Deque<String> path,
            java.util.List<String> commands) {
        for (var child : root.getChildrenUnmodifiable()) {
            if (child instanceof javafx.scene.control.MenuBar menuBar) {
                for (var menu : menuBar.getMenus())
                    collectMenuCommands(menu, path, commands);
            } else if (child instanceof javafx.scene.Parent parent) {
                collectMenuCommands(parent, path, commands);
            }
        }
    }

    private static void collectMenuCommands(
            javafx.scene.control.MenuItem item,
            java.util.Deque<String> path,
            java.util.List<String> commands) {
        if (item.getText() == null || item.getText().isBlank())
            return;
        path.addLast(item.getText());
        if (item instanceof javafx.scene.control.Menu menu) {
            for (var child : menu.getItems())
                collectMenuCommands(child, path, commands);
        } else {
            commands.add(String.join(" > ", path));
        }
        path.removeLast();
    }

    private boolean fireMenuPath(javafx.scene.Parent root, String... path) {
        for (var child : root.getChildrenUnmodifiable()) {
            if (child instanceof javafx.scene.control.MenuBar menuBar) {
                for (var menu : menuBar.getMenus()) {
                    if (fireMenuPath(menu, path, 0))
                        return true;
                }
            }
            if (child instanceof javafx.scene.Parent parent && fireMenuPath(parent, path))
                return true;
        }
        return false;
    }

    private boolean fireMenuPath(javafx.scene.control.MenuItem item, String[] path, int index) {
        var text = item.getText() == null ? "" : item.getText().replace("_", "").replace("…", "...").trim();
        var matches = text.equalsIgnoreCase(path[index].trim());
        if (matches && index == path.length - 1) {
            if (!item.isDisable())
                item.fire();
            return true;
        }
        if (item instanceof javafx.scene.control.Menu menu) {
            for (var child : menu.getItems()) {
                if (matches && fireMenuPath(child, path, index + 1))
                    return true;
                if (!matches && fireMenuPath(child, path, index))
                    return true;
            }
        }
        return false;
    }

    private void focusQuPathStage() {
        qupath.getStage().requestFocus();
    }
}
