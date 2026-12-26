package qupath.ext.controller.ui;

import javafx.collections.FXCollections;
import javafx.beans.property.ReadOnlyObjectProperty;
import javafx.beans.property.ReadOnlyObjectWrapper;
import javafx.collections.ObservableList;
import javafx.event.ActionEvent;
import javafx.scene.Scene;
import javafx.scene.input.KeyCode;
import javafx.scene.input.KeyEvent;
import javafx.scene.control.TableView;
import javafx.scene.control.TableColumn;
import javafx.scene.control.ComboBox;
import javafx.scene.control.CheckBox;
import javafx.scene.control.Button;
import javafx.scene.control.Slider;
import javafx.scene.control.ListView;
import javafx.scene.control.TextField;
import javafx.scene.control.ScrollPane;
import javafx.scene.control.TitledPane;
import javafx.scene.layout.BorderPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.VBox;
import javafx.stage.Stage;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import qupath.ext.controller.FxTestSupport;
import qupath.ext.controller.mapping.ControllerMapping;
import qupath.ext.controller.mapping.MappingStore;
import qupath.ext.controller.mapping.ProfileBackupStore;
import qupath.ext.controller.mapping.ProfileStore;
import qupath.ext.controller.input.ControllerDriver;
import qupath.ext.controller.input.ControllerPoller;
import qupath.ext.controller.input.HidDevice;
import qupath.ext.controller.input.SpaceMouseDriver;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.nio.file.Path;
import java.nio.file.Files;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;

class MappingActivityTest {
    @BeforeAll
    static void startJavaFx() throws InterruptedException {
        FxTestSupport.start();
    }

    @Test
    void selectingAnotherControllerOffersAProfileChoiceWithoutPromptingOnRefresh() throws Exception {
        var prompts = new AtomicInteger();
        var afterFirstSelection = new AtomicReference<Runnable>();
        FxTestSupport.run(() -> {
            var driver = new SpaceMouseDriver();
            var choices = FXCollections.observableArrayList(
                    new ControllerPoller.ControllerChoice(new TestDevice("First"), driver, "First"),
                    new ControllerPoller.ControllerChoice(new TestDevice("Second"), driver, "Second"));
            var active = new ReadOnlyObjectWrapper<>(choices.getFirst());
            var store = new MappingStore(List.of(driver));
            store.panSensitivityProperty().set(12.5);
            store.putMapping(new ControllerMapping("spacemouse.btn1", "Button 1",
                    ControllerMapping.ActionType.KEY, "A"));
            var before = store.toProfile("current");
            var poller = new ControllerPoller(store, null, List.of(driver)) {
                @Override public ObservableList<ControllerChoice> availableControllers() { return choices; }
                @Override public ReadOnlyObjectProperty<ControllerChoice> selectedControllerProperty() {
                    return active.getReadOnlyProperty();
                }
                @Override public boolean selectController(ControllerChoice choice) {
                    active.set(choice);
                    return true;
                }
            };
            try {
                var controller = new MappingController(poller, null, profile -> {}) {
                    @Override void promptForProfileChoice(ControllerPoller.ControllerChoice choice) {
                        prompts.incrementAndGet();
                    }
                };
                var pane = (BorderPane) controller.getTabs().getFirst().getContent();
                var toolbar = (HBox) pane.getTop();
                var selector = (ComboBox<?>) toolbar.getChildren().stream()
                        .filter(ComboBox.class::isInstance).findFirst().orElseThrow();
                var nameDialog = controller.createProfileNameDialog(choices.get(1));
                assertEquals("Second", nameDialog.getEditor().getText());
                nameDialog.getEditor().setText("Custom name");
                assertEquals("Custom name", nameDialog.getEditor().getText());
                var profilesPane = (VBox) controller.getTabs().get(1).getContent();
                var nameRow = (HBox) ((VBox) profilesPane.getChildren().get(1)).getChildren().get(1);
                var nameField = (TextField) nameRow.getChildren().getFirst();
                assertEquals("First", nameField.getText());
                assertEquals(choices.getFirst(), selector.getValue());
                setSelectedItem(selector, 1);
                assertEquals(choices.get(1), active.get());
                assertEquals("Second", nameField.getText());
                assertEquals(0, prompts.get());
                assertEquals(before, store.toProfile("current"));
                afterFirstSelection.set(() -> {
                    assertEquals(1, prompts.get());
                    choices.setAll(List.copyOf(choices));
                    assertEquals(1, prompts.get());
                    nameField.setText("Custom name");
                    active.set(null);
                    setSelectedItem(selector, 0);
                    assertEquals(choices.getFirst(), active.get());
                    assertEquals("Custom name", nameField.getText());
                    assertEquals(1, prompts.get());
                });
            } catch (java.io.IOException e) {
                throw new AssertionError(e);
            }
        });
        FxTestSupport.run(afterFirstSelection.get());
        FxTestSupport.run(() -> assertEquals(2, prompts.get()));
    }

    @Test
    void disconnectedControllerShowsErrorAfterSelectionAndClearsStaleValue() throws Exception {
        var error = new AtomicReference<String>();
        var selectorRef = new AtomicReference<ComboBox<?>>();
        var attempts = new AtomicInteger();
        FxTestSupport.run(() -> {
            var driver = new SpaceMouseDriver();
            var choices = FXCollections.observableArrayList(
                    new ControllerPoller.ControllerChoice(new TestDevice("Disconnected"), driver, "Disconnected"));
            var active = new ReadOnlyObjectWrapper<ControllerPoller.ControllerChoice>();
            var poller = new ControllerPoller(new MappingStore(List.of(driver)), null, List.of(driver)) {
                @Override public ObservableList<ControllerChoice> availableControllers() { return choices; }
                @Override public ReadOnlyObjectProperty<ControllerChoice> selectedControllerProperty() {
                    return active.getReadOnlyProperty();
                }
                @Override public boolean selectController(ControllerChoice choice) {
                    attempts.incrementAndGet();
                    return false;
                }
            };
            try {
                var controller = new MappingController(poller, null, profile -> {}) {
                    @Override void showControllerError(String message) { error.set(message); }
                    @Override void promptForProfileChoice(ControllerPoller.ControllerChoice choice) {
                        fail("A failed selection must not prompt for a profile");
                    }
                };
                var toolbar = (HBox) ((BorderPane) controller.getTabs().getFirst().getContent()).getTop();
                var selector = (ComboBox<?>) toolbar.getChildren().stream()
                        .filter(ComboBox.class::isInstance).findFirst().orElseThrow();
                selectorRef.set(selector);
                setSelectedItem(selector, 0);
                assertEquals(1, attempts.get());
                assertNull(error.get());
            } catch (java.io.IOException e) {
                throw new AssertionError(e);
            }
        });
        FxTestSupport.run(() -> {
            assertNull(selectorRef.get().getValue());
            assertEquals(1, attempts.get());
            assertNotNull(error.get());
            assertTrue(error.get().contains("Disconnected"));
            assertTrue(error.get().contains("Refresh"));
        });
    }

    @Test
    void loadingRequiresConfirmationAndSuccessfulBackup(@TempDir Path directory) throws Exception {
        var blocked = Files.createFile(directory.resolve("blocked"));
        FxTestSupport.run(() -> {
            var driver = new SpaceMouseDriver();
            var store = new MappingStore(List.of(driver));
            var poller = new ControllerPoller(store, null, List.of(driver));
            var target = store.toProfile("target");
            store.panSensitivityProperty().set(13.0);
            var before = store.toProfile("current");
            var allow = new AtomicBoolean(false);
            var error = new AtomicReference<String>();
            try {
                var controller = new MappingController(poller, null, store::applyProfile,
                        new ProfileBackupStore(blocked)) {
                    @Override boolean confirmChange(String title, String message) { return allow.get(); }
                    @Override void showControllerError(String message) { error.set(message); }
                };
                assertFalse(controller.loadProfileSafely(target));
                assertEquals(before, store.toProfile("current"));
                assertNull(error.get());
                allow.set(true);
                assertFalse(controller.loadProfileSafely(target));
                assertEquals(before, store.toProfile("current"));
                assertTrue(error.get().contains("Backup failed"));
            } catch (java.io.IOException e) {
                throw new AssertionError(e);
            }
        });
    }

    @Test
    void restoresBackupAsCurrentLayoutWithoutOverwritingSavedProfile(@TempDir Path directory) throws Exception {
        FxTestSupport.run(() -> {
            var driver = new SpaceMouseDriver();
            var store = new MappingStore(List.of(driver));
            var poller = new ControllerPoller(store, null, List.of(driver));
            var backups = new ProfileBackupStore(directory);
            var saved = new ProfileStore();
            store.panSensitivityProperty().set(11.0);
            var target = store.toProfile("Restore test");
            try {
                saved.save(target);
                var file = backups.save(target);
                store.panSensitivityProperty().set(15.0);
                var previous = store.toProfile(saved.getActiveProfileName() == null
                        ? "Current layout" : saved.getActiveProfileName());
                var controller = new MappingController(poller, null, store::applyProfile, backups) {
                    @Override boolean confirmChange(String title, String message) { return true; }
                    @Override void showControllerError(String message) { fail(message); }
                };
                controller.restoreBackup(file);
                assertEquals(target, store.toProfile(target.name()));
                assertEquals(target, saved.load(target.name()));
                try (var files = Files.list(directory)) {
                    assertTrue(files.filter(path -> !path.equals(file))
                            .anyMatch(path -> {
                                try { return backups.read(path).equals(previous); }
                                catch (java.io.IOException e) { throw new AssertionError(e); }
                            }));
                }
                saved.delete(target.name());
            } catch (java.io.IOException e) {
                throw new AssertionError(e);
            }
        });
    }

    @Test
    void overwriteResetAndDeleteRespectConfirmation(@TempDir Path directory) throws Exception {
        FxTestSupport.run(() -> {
            var driver = new SpaceMouseDriver();
            var store = new MappingStore(List.of(driver));
            var profiles = new ProfileStore();
            var poller = new ControllerPoller(store, null, List.of(driver));
            var allow = new AtomicBoolean(false);
            try {
                if (profiles.load("Default") == null) profiles.save(store.toProfile("Default"));
                profiles.save(store.toProfile("Confirmation test"));
                var original = profiles.load("Confirmation test");
                store.panSensitivityProperty().set(21.0);
                var controller = new MappingController(poller, null, profile -> {
                    store.applyProfile(profile);
                    profiles.setActiveProfileName(profile.name());
                }, new ProfileBackupStore(directory)) {
                    @Override boolean confirmChange(String title, String message) { return allow.get(); }
                    @Override void showControllerError(String message) { fail(message); }
                };
                var pane = (VBox) controller.getTabs().get(1).getContent();
                var listBox = (VBox) ((HBox) pane.getChildren().getFirst()).getChildren().getFirst();
                var list = (ListView<?>) listBox.getChildren().getFirst();
                var inputRow = (HBox) ((VBox) pane.getChildren().get(1)).getChildren().get(1);
                var input = (TextField) inputRow.getChildren().getFirst();
                input.setText("Confirmation test");
                controller.onSaveProfile();
                assertEquals(original, profiles.load("Confirmation test"));
                allow.set(true);
                controller.onSaveProfile();
                assertEquals(21.0, profiles.load("Confirmation test").panSensitivity());
                try (var files = Files.list(directory)) {
                    assertTrue(files.filter(path -> path.getFileName().toString().startsWith("saved-"))
                            .anyMatch(path -> {
                                try { return new ProfileBackupStore(directory).read(path).equals(original); }
                                catch (java.io.IOException e) { throw new AssertionError(e); }
                            }));
                }

                profiles.setActiveProfileName("Confirmation test");
                list.getSelectionModel().select(list.getItems().indexOf("Confirmation test"));
                allow.set(false);
                controller.onDelete();
                controller.onReset();
                assertNotNull(profiles.load("Confirmation test"));
                assertEquals(21.0, store.panSensitivityProperty().get());
                allow.set(true);
                controller.onDelete();
                assertNull(profiles.load("Confirmation test"));
                assertEquals("Default", profiles.getActiveProfileName());
                store.panSensitivityProperty().set(23.0);
                controller.onReset();
                assertEquals(MappingStore.DEFAULT_PAN_SENSITIVITY, store.panSensitivityProperty().get());
                assertEquals(MappingStore.DEFAULT_PAN_SENSITIVITY, profiles.load("Default").panSensitivity());
            } catch (java.io.IOException e) {
                throw new AssertionError(e);
            }
        });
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
                var actionLabels = selectedActionEditor(table).getItems().stream().map(Object::toString).toList();
                assertTrue(actionLabels.containsAll(List.of("Analog zoom *", "Analog rotation *",
                        "Toggle analog zoom *", "Toggle analog rotation *", "QuPath show overlay *")));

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
    void analogDirectionEditorDefaultsToNormalAndSavesInversion() throws Exception {
        FxTestSupport.run(() -> {
            var driver = new SpaceMouseDriver();
            var store = new MappingStore(List.of(driver));
            var poller = new ControllerPoller(store, null, List.of(driver));
            try {
                var controller = new MappingController(poller, null, profile -> {});
                var pane = (BorderPane) controller.getTabs().getFirst().getContent();
                var table = (TableView<?>) pane.getCenter();
                poller.inputs().setAll(driver.inputs());
                for (var type : List.of(ControllerMapping.ActionType.SPACEMOUSE_ZOOM,
                        ControllerMapping.ActionType.SPACEMOUSE_ROTATE)) {
                    var binding = new ControllerMapping("spacemouse.tz", "Z", type, "");
                    store.putMapping(binding);
                    store.mappings().setAll(binding);
                    var editor = selectedValueEditor(table);
                    assertEquals(List.of("Normal", "Inverted"), editor.getItems());
                    assertEquals("Normal", editor.getValue());
                    assertEquals("", store.getMapping(binding.inputId()).actionValue());
                    editor.getSelectionModel().select(1);
                    assertEquals("Inverted", store.getMapping(binding.inputId()).actionValue());

                    store.mappings().setAll(store.getMapping(binding.inputId()));
                    var action = selectedActionEditor(table);
                    var other = type == ControllerMapping.ActionType.SPACEMOUSE_ZOOM
                            ? ControllerMapping.ActionType.SPACEMOUSE_ROTATE
                            : ControllerMapping.ActionType.SPACEMOUSE_ZOOM;
                    action.getSelectionModel().select(action.getItems().indexOf(other));
                    assertEquals(other, action.getValue());
                    assertNotNull(table.getSelectionModel().getSelectedItem());
                    action.fireEvent(new javafx.event.ActionEvent());
                    assertEquals(other, store.getMapping(binding.inputId()).actionType());
                    assertEquals("Inverted", store.getMapping(binding.inputId()).actionValue());
                }
            } catch (java.io.IOException e) {
                throw new AssertionError(e);
            }
        });
    }

    @Test
    void commandSearchPreservesTypingAndOnlyCommitsExplicitChoices() throws Exception {
        var box = new AtomicReference<ComboBox<String>>();
        var commits = new ArrayList<String>();
        var viewCommand = "View > Zoom > Zoom to fit";
        FxTestSupport.run(() -> {
            var combo = new ComboBox<String>();
            combo.setEditable(true);
            var root = new VBox(combo);
            new Scene(root);
            root.applyCss();
            MappingController.configureCommandSearch(combo,
                    List.of("File > Save", viewCommand, "View > Show grid"), commits::add);
            combo.setValue("File > Save");
            commits.clear();
            var editor = combo.getEditor();
            editor.selectAll();
            editor.replaceSelection("view");
            editor.fireEvent(new KeyEvent(KeyEvent.KEY_TYPED, " ", " ", KeyCode.UNDEFINED,
                    false, false, false, false));
            assertEquals("view ", editor.getText());
            assertEquals(List.of("File > Save", viewCommand, "View > Show grid"), combo.getItems());
            assertTrue(commits.isEmpty());
            box.set(combo);
        });
        FxTestSupport.run(() -> {
            var combo = box.get();
            assertEquals("view ", combo.getEditor().getText());
            assertEquals(5, combo.getEditor().getCaretPosition());
            assertEquals(List.of(viewCommand, "View > Show grid"), combo.getItems());
            assertTrue(commits.isEmpty());
            combo.getSelectionModel().select(viewCommand);
            assertEquals(List.of(viewCommand), commits);
        });
        FxTestSupport.run(() -> {
            var editor = box.get().getEditor();
            editor.setText("no match ");
            editor.positionCaret(4);
        });
        FxTestSupport.run(() -> {
            var combo = box.get();
            assertEquals("no match ", combo.getEditor().getText());
            assertEquals(4, combo.getEditor().getCaretPosition());
            assertTrue(combo.getItems().isEmpty());
            assertEquals(List.of(viewCommand), commits);
            combo.getEditor().clear();
        });
        FxTestSupport.run(() -> {
            var combo = box.get();
            assertEquals(List.of("File > Save", viewCommand, "View > Show grid"), combo.getItems());
            assertEquals(List.of(viewCommand), commits);
            combo.getEditor().setText("Custom command");
            combo.getEditor().fireEvent(new ActionEvent());
            assertEquals(List.of(viewCommand, "Custom command"), commits);
        });
    }

    @Test
    void commandSearchAcceptsSpaceWithSuggestionsOpenInTheTable() throws Exception {
        var stage = new AtomicReference<Stage>();
        var box = new AtomicReference<ComboBox<String>>();
        var mapping = new AtomicReference<MappingStore>();
        var tableRef = new AtomicReference<TableView<?>>();
        var command = "View > Zoom > Zoom to fit";
        try {
            FxTestSupport.run(() -> {
                var driver = new SpaceMouseDriver();
                var store = new MappingStore(List.of(driver));
                var binding = new ControllerMapping("spacemouse.tx", "X",
                        ControllerMapping.ActionType.QUPATH_COMMAND, "");
                store.putMapping(binding);
                var poller = new ControllerPoller(store, null, List.of(driver));
                try {
                    var controller = new MappingController(poller, null, profile -> {}) {
                        @Override boolean populateCommandBox(ComboBox<String> combo,
                                java.util.function.Consumer<String> commit) {
                            configureCommandSearch(combo, List.of(command, "View > Show grid", "File > Save"), commit);
                            return true;
                        }
                    };
                    store.mappings().setAll(binding);
                    poller.inputs().setAll(driver.inputs().getFirst());
                    var window = new Stage();
                    stage.set(window);
                    window.setOpacity(0);
                    window.setScene(new Scene(controller, 800, 600));
                    window.show();
                    controller.applyCss();
                    controller.layout();
                    var pane = (BorderPane) controller.getTabs().getFirst().getContent();
                    tableRef.set((TableView<?>) pane.getCenter());
                    mapping.set(store);
                } catch (java.io.IOException e) {
                    throw new AssertionError(e);
                }
            });
            FxTestSupport.run(() -> {
                var table = tableRef.get();
                table.getSelectionModel().select(0);
                table.applyCss();
                table.layout();
                @SuppressWarnings("unchecked")
                var combo = (ComboBox<String>) table.lookupAll(".combo-box").stream()
                        .filter(ComboBox.class::isInstance)
                        .map(ComboBox.class::cast)
                        .filter(c -> "Type to search commands...".equals(c.getPromptText()))
                        .findFirst().orElseThrow();
                box.set(combo);
                combo.requestFocus();
                combo.getEditor().selectAll();
                typeKey(combo, KeyCode.V, "v");
            });
            FxTestSupport.run(() -> {
                assertTrue(box.get().isShowing());
                typeKey(box.get(), KeyCode.I, "i");
                typeKey(box.get(), KeyCode.E, "e");
                typeKey(box.get(), KeyCode.W, "w");
            });
            FxTestSupport.run(() -> {
                assertEquals("view", box.get().getEditor().getText());
                box.get().fireEvent(new KeyEvent(KeyEvent.KEY_PRESSED, "", "", KeyCode.SPACE,
                        false, false, false, false));
                assertEquals("view", box.get().getEditor().getText(), "Space press changed the query");
                assertEquals("", mapping.get().getMapping("spacemouse.tx").actionValue(), "Space press saved a command");
                box.get().fireEvent(new KeyEvent(KeyEvent.KEY_TYPED, " ", " ", KeyCode.UNDEFINED,
                        false, false, false, false));
                box.get().fireEvent(new KeyEvent(KeyEvent.KEY_RELEASED, "", "", KeyCode.SPACE,
                        false, false, false, false));
            });
            FxTestSupport.run(() -> {
                assertEquals("view ", box.get().getEditor().getText());
                assertEquals(List.of(command, "View > Show grid"), box.get().getItems());
                assertEquals("", mapping.get().getMapping("spacemouse.tx").actionValue());
                typeKey(box.get(), KeyCode.PERIOD, ">", true);
                typeKey(box.get(), KeyCode.SPACE, " ");
                typeKey(box.get(), KeyCode.Z, "z");
                typeKey(box.get(), KeyCode.O, "o");
                typeKey(box.get(), KeyCode.O, "o");
                typeKey(box.get(), KeyCode.M, "m");
            });
            FxTestSupport.run(() -> {
                assertEquals("view > zoom", box.get().getEditor().getText());
                assertEquals(List.of(command), box.get().getItems());
                assertEquals("", mapping.get().getMapping("spacemouse.tx").actionValue());
                box.get().getSelectionModel().select(command);
                assertEquals(command, mapping.get().getMapping("spacemouse.tx").actionValue());
            });
        } finally {
            FxTestSupport.run(() -> {
                if (stage.get() != null) stage.get().close();
            });
        }
    }

    private static void typeKey(ComboBox<?> combo, KeyCode code, String character) {
        typeKey(combo, code, character, false);
    }

    private static void typeKey(ComboBox<?> combo, KeyCode code, String character, boolean shift) {
        combo.fireEvent(new KeyEvent(KeyEvent.KEY_PRESSED, "", "", code, shift, false, false, false));
        combo.fireEvent(new KeyEvent(KeyEvent.KEY_TYPED, character, character, KeyCode.UNDEFINED,
                shift, false, false, false));
        combo.fireEvent(new KeyEvent(KeyEvent.KEY_RELEASED, "", "", code, shift, false, false, false));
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
    void advancedSlidersUpdateSpeedsImmediatelyAndResetBothGroups(@TempDir Path backups) throws Exception {
        FxTestSupport.run(() -> {
            var driver = new SpaceMouseDriver();
            var store = new MappingStore(List.of(driver));
            var poller = new ControllerPoller(store, null, List.of(driver));
            try {
                var controller = new MappingController(poller, null, profile -> {}, new ProfileBackupStore(backups)) {
                    @Override boolean confirmChange(String title, String message) { return true; }
                };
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

    private static <T> void setSelectedItem(ComboBox<T> selector, int index) {
        selector.setValue(selector.getItems().get(index));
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

    private record TestDevice(String name) implements HidDevice {
        @Override public String getPath() { return name; }
        @Override public int getVendorId() { return 0; }
        @Override public int getProductId() { return 0; }
        @Override public int getUsagePage() { return 0; }
        @Override public int getUsage() { return 0; }
        @Override public int getInterfaceNumber() { return 0; }
        @Override public String getProduct() { return name; }
        @Override public boolean isOpen() { return false; }
        @Override public boolean open() { return false; }
        @Override public void close() {}
        @Override public int read(byte[] buffer, int timeoutMillis) { return 0; }
        @Override public int write(byte[] payload, int length, byte reportId) { return 0; }
        @Override public String getLastErrorMessage() { return ""; }
    }
}
