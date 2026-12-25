package qupath.ext.controller.ui;

import javafx.collections.FXCollections;
import javafx.scene.control.TableView;
import javafx.scene.control.TableColumn;
import javafx.scene.control.ComboBox;
import javafx.scene.control.CheckBox;
import javafx.scene.control.Button;
import javafx.scene.control.Slider;
import javafx.scene.control.ScrollPane;
import javafx.scene.control.TitledPane;
import javafx.scene.layout.BorderPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.VBox;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import qupath.ext.controller.FxTestSupport;
import qupath.ext.controller.mapping.ControllerMapping;
import qupath.ext.controller.mapping.MappingStore;
import qupath.ext.controller.input.ControllerDriver;
import qupath.ext.controller.input.ControllerPoller;
import qupath.ext.controller.input.SpaceMouseDriver;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.junit.jupiter.api.Assertions.*;

class MappingActivityTest {
    @BeforeAll
    static void startJavaFx() throws InterruptedException {
        FxTestSupport.start();
    }

    @Test
    void outlinesActiveRowsWithoutChangingSelectionAndClearsRecycledRows() throws Exception {
        FxTestSupport.run(() -> {
            var recent = FXCollections.<String>observableSet();
            var table = new TableView<ControllerMapping>();
            table.getItems().addAll(
                    new ControllerMapping("axis", "Axis", ControllerMapping.ActionType.NONE, ""),
                    new ControllerMapping("button", "Button", ControllerMapping.ActionType.NONE, ""));
            table.getSelectionModel().select(1);
            var row = MappingController.createActivityRow(recent);
            row.updateTableView(table);
            row.updateIndex(0);

            assertTrue(row.getStyle().isEmpty());
            recent.add("axis");
            assertTrue(row.getStyle().contains("-fx-border-color"));
            assertEquals(1, table.getSelectionModel().getSelectedIndex());
            row.updateIndex(1);
            assertTrue(row.getStyle().isEmpty());
            recent.add("button");
            assertTrue(row.getStyle().contains("-fx-border-color"));
            recent.remove("button");
            assertTrue(row.getStyle().isEmpty());
        });
    }

    @Test
    void diagnosticsCheckboxEnablesAndDisablesLogging() throws Exception {
        FxTestSupport.run(() -> {
            var drivers = List.<ControllerDriver>of(new SpaceMouseDriver());
            var enabled = new AtomicBoolean();
            var poller = new ControllerPoller(new MappingStore(drivers), null, drivers) {
                @Override public void setHidDiagnosticsEnabled(boolean value) {
                    enabled.set(value);
                }
            };
            try {
                var controller = new MappingController(poller, null, profile -> {});
                var pane = (BorderPane) controller.getTabs().getFirst().getContent();
                var toolbar = (HBox) pane.getTop();
                var checkbox = (CheckBox) toolbar.getChildren().stream()
                        .filter(CheckBox.class::isInstance).findFirst().orElseThrow();
                assertFalse(enabled.get());
                checkbox.setSelected(true);
                assertTrue(enabled.get());
                checkbox.setSelected(false);
                assertFalse(enabled.get());
            } catch (java.io.IOException e) {
                throw new AssertionError(e);
            }
        });
    }

    @Test
    void layoutUsesDriverOrderWithoutChangingMappingsAndSupportsColumnSorting() throws Exception {
        FxTestSupport.run(() -> {
            var driver = new SpaceMouseDriver();
            var store = new MappingStore(List.of(driver));
            var poller = new ControllerPoller(store, null, List.of(driver));
            try {
                var controller = new MappingController(poller, null, profile -> {});
                var pane = (BorderPane) controller.getTabs().getFirst().getContent();
                var table = (TableView<?>) pane.getCenter();
                var mappings = new ArrayList<>(driver.inputs().stream()
                        .map(input -> new ControllerMapping(input.id(), input.displayName(),
                                ControllerMapping.ActionType.NONE, ""))
                        .toList());
                mappings.set(0, new ControllerMapping("spacemouse.tx", "saved name",
                        ControllerMapping.ActionType.KEY, "T"));
                Collections.rotate(mappings, 5);
                mappings.add(new ControllerMapping("other.input", "Other", ControllerMapping.ActionType.NONE, ""));
                store.mappings().setAll(mappings);
                poller.inputs().setAll(driver.inputs());

                var expectedIds = driver.inputs().stream().map(input -> input.id()).toList();
                assertEquals(expectedIds, tableInputIds(table));
                var first = (ControllerMapping) table.getItems().getFirst();
                assertEquals(ControllerMapping.ActionType.KEY, first.actionType());
                assertEquals("T", first.actionValue());
                assertTrue(selectedActionEditor(table).getItems()
                        .contains(ControllerMapping.ActionType.QUPATH_ROTATE_90_CLOCKWISE));
                assertTrue(selectedActionEditor(table).getItems()
                        .contains(ControllerMapping.ActionType.QUPATH_TOGGLE_PIXEL_CLASSIFICATION));

                sortByFirstColumn(table);
                assertEquals("spacemouse.btn1", tableInputIds(table).getFirst());
                table.getSortOrder().clear();
                assertEquals(expectedIds, tableInputIds(table));

                var reordered = List.of(driver.inputs().get(4), driver.inputs().get(3), driver.inputs().get(0));
                poller.inputs().setAll(reordered);
                assertEquals(reordered.stream().map(input -> input.id()).toList(), tableInputIds(table));
            } catch (java.io.IOException e) {
                throw new AssertionError(e);
            }
        });
    }

    @Test
    void toggleValueEditorSavesTheSelectedDefault() throws Exception {
        FxTestSupport.run(() -> {
            var driver = new SpaceMouseDriver();
            var store = new MappingStore(List.of(driver));
            var binding = new ControllerMapping("spacemouse.btn5", "Button 5",
                    ControllerMapping.ActionType.SPACEMOUSE_TOGGLE_ZOOM, "");
            store.putMapping(binding);
            var poller = new ControllerPoller(store, null, List.of(driver));
            try {
                var controller = new MappingController(poller, null, profile -> {});
                var pane = (BorderPane) controller.getTabs().getFirst().getContent();
                var table = (TableView<?>) pane.getCenter();
                store.mappings().setAll(binding);
                poller.inputs().setAll(driver.inputs());
                var editor = selectedValueEditor(table);
                assertEquals(ControllerMapping.TOGGLE_DEFAULT_ON, editor.getValue());
                editor.getSelectionModel().select(1);
                assertEquals(ControllerMapping.TOGGLE_DEFAULT_OFF,
                        store.getMapping(binding.inputId()).actionValue());
            } catch (java.io.IOException e) {
                throw new AssertionError(e);
            }
        });
    }

    @Test
    void speedToggleEditorSavesDefaultPrecise() throws Exception {
        FxTestSupport.run(() -> {
            var driver = new SpaceMouseDriver();
            var store = new MappingStore(List.of(driver));
            var binding = new ControllerMapping("spacemouse.btn7", "Button 7",
                    ControllerMapping.ActionType.CONTROLLER_TOGGLE_PAN_SPEED, "");
            store.putMapping(binding);
            var poller = new ControllerPoller(store, null, List.of(driver));
            try {
                var controller = new MappingController(poller, null, profile -> {});
                var pane = (BorderPane) controller.getTabs().getFirst().getContent();
                var table = (TableView<?>) pane.getCenter();
                store.mappings().setAll(binding);
                poller.inputs().setAll(driver.inputs());
                var editor = selectedValueEditor(table);
                assertEquals(ControllerMapping.SPEED_DEFAULT_FAST, editor.getValue());
                editor.getSelectionModel().select(1);
                assertEquals(ControllerMapping.SPEED_DEFAULT_PRECISE,
                        store.getMapping(binding.inputId()).actionValue());
            } catch (java.io.IOException e) {
                throw new AssertionError(e);
            }
        });
    }

    @Test
    void advancedSlidersUpdateSpeedsImmediatelyAndResetBothGroups() throws Exception {
        FxTestSupport.run(() -> {
            var driver = new SpaceMouseDriver();
            var store = new MappingStore(List.of(driver));
            var poller = new ControllerPoller(store, null, List.of(driver));
            try {
                var controller = new MappingController(poller, null, profile -> {});
                var scroll = (ScrollPane) controller.getTabs().get(2).getContent();
                var panel = (VBox) scroll.getContent();
                var boxes = (VBox) panel.getChildren().getFirst();
                var groups = boxes.getChildren().stream().map(TitledPane.class::cast).toList();
                assertEquals(List.of("Normal speed", "Slowdown factor (Precision mode)"),
                        groups.stream().map(TitledPane::getText).toList());
                var sliders = groups.stream().map(group -> (VBox) group.getContent())
                        .flatMap(group -> group.getChildren().stream()).map(HBox.class::cast)
                        .flatMap(row -> row.getChildren().stream())
                        .filter(Slider.class::isInstance).map(Slider.class::cast).toList();
                assertEquals(10, sliders.size());
                assertEquals(List.of(4.0, 1.0, 1.0, 1.0, 1.0),
                        sliders.subList(0, 5).stream().map(Slider::getMin).toList());
                assertEquals(List.of(112.0, 30.0, 30.0, 70.0, 20.0),
                        sliders.subList(0, 5).stream().map(Slider::getMax).toList());
                for (var slider : sliders.subList(5, 10)) {
                    assertEquals(1, slider.getMin());
                    assertEquals(5, slider.getMax());
                    assertEquals(0.25, slider.getBlockIncrement());
                    assertTrue(slider.isSnapToTicks());
                }
                var normalProperties = List.of(store.pointerSensitivityProperty(), store.panSensitivityProperty(),
                        store.touchpadSensitivityProperty(), store.zoomSensitivityProperty(),
                        store.rotationSensitivityProperty());
                var slowdownProperties = List.of(store.pointerSlowdownProperty(), store.panSlowdownProperty(),
                        store.touchpadSlowdownProperty(), store.zoomSlowdownProperty(),
                        store.rotationSlowdownProperty());
                for (int i = 0; i < 5; i++) {
                    sliders.get(i).setValue(7.37 + i);
                    assertEquals(7.37 + i, normalProperties.get(i).get(), 1e-12);
                    sliders.get(i + 5).setValue(1.25 + i * 0.25);
                    assertEquals(1.25 + i * 0.25, slowdownProperties.get(i).get());
                }
                sliders.get(4).setValue(17.27);
                assertEquals(17.27, store.rotationSensitivityProperty().get(), 1e-12);
                sliders.get(9).setValue(4.27);
                assertEquals(4.25, store.rotationSlowdownProperty().get());
                sliders.get(8).setValue(2.5);
                assertEquals(2.5, store.zoomSlowdownProperty().get());
                panel.getChildren().stream().filter(Button.class::isInstance)
                        .map(Button.class::cast).findFirst().orElseThrow().fire();
                assertEquals(MappingStore.DEFAULT_ROTATION_SENSITIVITY,
                        store.rotationSensitivityProperty().get());
                assertEquals(MappingStore.DEFAULT_SLOWDOWN_FACTOR, store.zoomSlowdownProperty().get());
                for (var property : slowdownProperties)
                    assertEquals(MappingStore.DEFAULT_SLOWDOWN_FACTOR, property.get());
            } catch (java.io.IOException e) {
                throw new AssertionError(e);
            }
        });
    }

    private static <S> ComboBox<?> selectedValueEditor(TableView<S> table) {
        return selectedValueEditor(table, table.getColumns().get(2));
    }

    private static <S> ComboBox<?> selectedActionEditor(TableView<S> table) {
        return selectedValueEditor(table, table.getColumns().get(1));
    }

    private static <S, T> ComboBox<?> selectedValueEditor(TableView<S> table, TableColumn<S, T> column) {
        table.getSelectionModel().select(0);
        var cell = column.getCellFactory().call(column);
        cell.updateTableView(table);
        cell.updateTableColumn(column);
        cell.updateIndex(0);
        return assertInstanceOf(ComboBox.class, cell.getGraphic());
    }

    private static List<String> tableInputIds(TableView<?> table) {
        return table.getItems().stream().map(ControllerMapping.class::cast)
                .map(ControllerMapping::inputId).toList();
    }

    private static <T> void sortByFirstColumn(TableView<T> table) {
        table.getSortOrder().setAll(List.of(table.getColumns().getFirst()));
    }
}
