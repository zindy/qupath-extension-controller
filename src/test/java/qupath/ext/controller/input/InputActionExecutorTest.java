package qupath.ext.controller.input;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import qupath.ext.controller.FxTestSupport;
import qupath.ext.controller.mapping.MappingStore;
import qupath.lib.gui.viewer.OverlayOptions;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class InputActionExecutorTest {
    @BeforeAll
    static void startJavaFx() throws InterruptedException {
        FxTestSupport.start();
    }

    @Test
    void advancesToTheNextClockwiseRightAngle() {
        assertNextRotation(0, 90);
        assertNextRotation(10, 90);
        assertNextRotation(89.999, 90);
        assertNextRotation(90, 180);
        assertNextRotation(100, 180);
        assertNextRotation(270, 360);
        assertNextRotation(350, 360);
        assertNextRotation(-10, 0);
    }

    @Test
    void togglesPixelClassificationWithoutChangingOtherOverlays() throws Exception {
        FxTestSupport.run(() -> {
            var options = new OverlayOptions();
            options.showPixelClassificationProperty().set(true);
            options.showAnnotationsProperty().set(true);
            options.showDetectionsProperty().set(false);
            InputActionExecutor.togglePixelClassification(options);
            assertFalse(options.getShowPixelClassification());
            assertTrue(options.showAnnotationsProperty().get());
            assertFalse(options.showDetectionsProperty().get());
            InputActionExecutor.togglePixelClassification(options);
            assertTrue(options.getShowPixelClassification());
        });
    }

    @Test
    void zoomAndRotationUseTheExpandedRangeAndPreciseScale() {
        assertEquals(0.07, InputActionExecutor.zoomStep(35, 1, false, 5), 1e-12);
        assertEquals(0.14, InputActionExecutor.zoomStep(70, 1, false, 5), 1e-12);
        assertEquals(0.028, InputActionExecutor.zoomStep(70, 1, true, 5), 1e-12);
        assertEquals(0.07, InputActionExecutor.zoomStep(70, 0.5, false, 5), 1e-12);
        assertEquals(0.056, InputActionExecutor.zoomStep(70, 1, true, 2.5), 1e-12);
        assertEquals(Math.toRadians(1), InputActionExecutor.rotationStep(10, 1, false, 5), 1e-12);
        assertEquals(Math.toRadians(2), InputActionExecutor.rotationStep(20, 1, false, 5), 1e-12);
        assertEquals(Math.toRadians(-0.4), InputActionExecutor.rotationStep(20, -1, true, 5), 1e-12);
        assertEquals(Math.toRadians(0.8), InputActionExecutor.rotationStep(20, 1, true, 2.5), 1e-12);
        assertEquals(20, InputActionExecutor.precisionSpeed(20, true, 1), 1e-12);
        assertEquals(8, InputActionExecutor.precisionSpeed(20, true, 2.5), 1e-12);
        assertEquals(20, InputActionExecutor.precisionSpeed(20, false, 5), 1e-12);
        var normalPan = InputActionExecutor.panDistance(8, 0.5, false, 5);
        assertEquals(normalPan / 2.5, InputActionExecutor.panDistance(8, 0.5, true, 2.5), 1e-12);
        assertEquals(normalPan, InputActionExecutor.panDistance(8, 0.5, true, 1), 1e-12);
    }

    @Test
    void panningFollowsScreenAxesAtAnyViewerRotation() {
        assertPan(0, 3, 5, 6, 10);
        assertPan(90, 3, 5, 10, -6);
        assertPan(180, 3, 5, -6, -10);
        assertPan(270, 3, 5, -10, 6);
        assertPan(-90, 3, 5, -10, 6);
        assertPan(45, 1, 0, Math.sqrt(2), -Math.sqrt(2));
    }

    @Test
    void speedAndSlowdownChangesTakeEffectWithoutRetoggling() throws Exception {
        FxTestSupport.run(() -> {
            var store = new MappingStore(List.of(new SpaceMouseDriver()));
            var executor = new InputActionExecutor(null, store);
            store.pointerSensitivityProperty().set(32.4);
            store.panSensitivityProperty().set(10);
            store.touchpadSensitivityProperty().set(12);
            store.zoomSensitivityProperty().set(20);
            store.rotationSensitivityProperty().set(10);
            assertEquals(32.4, executor.pointerSpeed(), 1e-12);
            assertEquals(35, executor.panDistance(1, false), 1e-12);
            assertEquals(42, executor.panDistance(1, true), 1e-12);
            assertEquals(0.04, executor.zoomStep(1), 1e-12);
            assertEquals(Math.toRadians(1), executor.rotationStep(1), 1e-12);

            executor.setPreciseNavigation(true);
            store.pointerSlowdownProperty().set(2);
            store.panSlowdownProperty().set(2.5);
            store.touchpadSlowdownProperty().set(3);
            store.zoomSlowdownProperty().set(4);
            store.rotationSlowdownProperty().set(5);
            assertEquals(16.2, executor.pointerSpeed(), 1e-12);
            assertEquals(14, executor.panDistance(1, false), 1e-12);
            assertEquals(14, executor.panDistance(1, true), 1e-12);
            assertEquals(0.01, executor.zoomStep(1), 1e-12);
            assertEquals(Math.toRadians(0.2), executor.rotationStep(1), 1e-12);

            store.pointerSensitivityProperty().set(20);
            store.panSensitivityProperty().set(20);
            store.touchpadSensitivityProperty().set(6);
            store.zoomSensitivityProperty().set(40);
            store.rotationSensitivityProperty().set(20);
            assertEquals(10, executor.pointerSpeed(), 1e-12);
            assertEquals(28, executor.panDistance(1, false), 1e-12);
            assertEquals(7, executor.panDistance(1, true), 1e-12);
            assertEquals(0.02, executor.zoomStep(1), 1e-12);
            assertEquals(Math.toRadians(0.4), executor.rotationStep(1), 1e-12);
        });
    }

    private static void assertPan(double degrees, double x, double y, double expectedX, double expectedY) {
        var delta = InputActionExecutor.imagePanDelta(x, y, 2, Math.toRadians(degrees));
        assertEquals(expectedX, delta.getX(), 1e-12);
        assertEquals(expectedY, delta.getY(), 1e-12);
    }

    private static void assertNextRotation(double fromDegrees, double toDegrees) {
        assertEquals(Math.toRadians(toDegrees),
                InputActionExecutor.nextClockwiseQuarterTurn(Math.toRadians(fromDegrees)), 1e-12);
    }
}
