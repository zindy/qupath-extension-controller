package qupath.ext.controller.ui;

import javafx.beans.property.SimpleObjectProperty;
import javafx.beans.property.SimpleStringProperty;
import javafx.collections.FXCollections;
import javafx.collections.ObservableSet;
import javafx.collections.SetChangeListener;
import javafx.collections.WeakSetChangeListener;
import javafx.collections.transformation.FilteredList;
import javafx.collections.transformation.SortedList;
import javafx.fxml.FXML;
import javafx.scene.control.Button;
import javafx.scene.control.CheckBox;
import javafx.scene.control.ComboBox;
import javafx.scene.control.Label;
import javafx.scene.control.ListView;
import javafx.scene.control.Slider;
import javafx.scene.control.TabPane;
import javafx.scene.control.TableCell;
import javafx.scene.control.TableColumn;
import javafx.scene.control.TableRow;
import javafx.scene.control.TableView;
import javafx.scene.control.TextField;
import javafx.scene.control.Tooltip;
import qupath.fx.dialogs.Dialogs;
import qupath.ext.controller.input.ControllerInput;
import qupath.ext.controller.input.ControllerPoller;
import qupath.ext.controller.input.InputActionExecutor;
import qupath.ext.controller.mapping.ControllerMapping;
import qupath.ext.controller.mapping.ControllerProfile;
import qupath.ext.controller.mapping.MappingStore;
import qupath.ext.controller.mapping.ProfileStore;
import qupath.lib.gui.QuPathGUI;

import java.io.IOException;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.function.Consumer;

public class MappingController extends TabPane {

    // ── Dependencies ──────────────────────────────────────────────────────────

    private final ControllerPoller poller;
    private final QuPathGUI qupath;
    private final ProfileStore profileStore = new ProfileStore();
    private final Consumer<ControllerProfile> onProfileLoad;

    // ── FXML fields ───────────────────────────────────────────────────────────

    @FXML private Label deviceLabel;
    @FXML private CheckBox diagnosticsCheckBox;
    @FXML private TableView<ControllerMapping> table;
    @FXML private TableColumn<ControllerMapping, String> inputColumn;
    @FXML private TableColumn<ControllerMapping, ControllerMapping> actionColumn;
    @FXML private TableColumn<ControllerMapping, ControllerMapping> valueColumn;
    @FXML private ListView<String> profileList;
    @FXML private Button loadButton;
    @FXML private Button deleteButton;
    @FXML private TextField profileNameField;
    @FXML private Button saveProfileButton;
    @FXML private Slider pointerSlider;
    @FXML private Slider panSlider;
    @FXML private Slider touchpadSlider;
    @FXML private Slider zoomSlider;
    @FXML private Slider rotationSlider;
    @FXML private Label pointerValueLabel;
    @FXML private Label panValueLabel;
    @FXML private Label touchpadValueLabel;
    @FXML private Label zoomValueLabel;
    @FXML private Label rotationValueLabel;
    @FXML private Slider pointerSlowdownSlider;
    @FXML private Slider panSlowdownSlider;
    @FXML private Slider touchpadSlowdownSlider;
    @FXML private Slider zoomSlowdownSlider;
    @FXML private Slider rotationSlowdownSlider;
    @FXML private Label pointerSlowdownLabel;
    @FXML private Label panSlowdownLabel;
    @FXML private Label touchpadSlowdownLabel;
    @FXML private Label zoomSlowdownLabel;
    @FXML private Label rotationSlowdownLabel;

    // ── Constructor ───────────────────────────────────────────────────────────

    public MappingController(ControllerPoller poller, QuPathGUI qupath,
                             Consumer<ControllerProfile> onProfileLoad) throws IOException {
        this.poller = poller;
        this.qupath = qupath;
        this.onProfileLoad = onProfileLoad;
        UiUtils.loadFXML(this, MappingController.class.getResource("mapping_controller.fxml"));
        configureTable();
        configureProfiles();
        configureSensitivity();
    }

    // ── Layout tab wiring ─────────────────────────────────────────────────────

    private void configureTable() {
        var filtered = new FilteredList<>(poller.mappingStore().mappings());
        var driverOrder = new SortedList<>(filtered);
        var sorted = new SortedList<>(driverOrder);
        sorted.comparatorProperty().bind(table.comparatorProperty());
        table.setItems(sorted);
        table.setColumnResizePolicy(TableView.CONSTRAINED_RESIZE_POLICY_ALL_COLUMNS);
        table.setRowFactory(ignored -> createActivityRow(poller.recentInputs()));
        Runnable updateFilter = () -> {
            var inputOrder = new HashMap<String, Integer>();
            for (int i = 0; i < poller.inputs().size(); i++)
                inputOrder.putIfAbsent(poller.inputs().get(i).id(), i);
            filtered.setPredicate(m -> inputOrder.containsKey(m.inputId()));
            driverOrder.setComparator(Comparator.comparingInt(
                    m -> inputOrder.getOrDefault(m.inputId(), Integer.MAX_VALUE)));
            table.refresh();
        };
        poller.inputs().addListener((javafx.collections.ListChangeListener<ControllerInput>) c -> updateFilter.run());
        updateFilter.run();

        inputColumn.setCellValueFactory(data -> {
            var id = data.getValue().inputId();
            var name = poller.inputs().stream()
                    .filter(i -> i.id().equals(id))
                    .map(ControllerInput::displayName)
                    .findFirst()
                    .orElse(data.getValue().inputName());
            return new SimpleStringProperty(name);
        });

        actionColumn.setCellValueFactory(data -> new SimpleObjectProperty<>(data.getValue()));
        actionColumn.setCellFactory(col -> createActionCell());

        valueColumn.setCellValueFactory(data -> new SimpleObjectProperty<>(data.getValue()));
        valueColumn.setCellFactory(col -> createValueCell());

        deviceLabel.textProperty().bind(poller.deviceNameProperty());
        deviceLabel.setStyle("-fx-opacity: 0.72;");
        diagnosticsCheckBox.selectedProperty().addListener((obs, old, selected) ->
                poller.setHidDiagnosticsEnabled(selected));
    }

    static TableRow<ControllerMapping> createActivityRow(ObservableSet<String> recentInputs) {
        return new TableRow<>() {
            private final SetChangeListener<String> activityListener = change -> updateActivity();
            private final WeakSetChangeListener<String> weakActivityListener =
                    new WeakSetChangeListener<>(activityListener);

            {
                recentInputs.addListener(weakActivityListener);
            }

            @Override
            protected void updateItem(ControllerMapping mapping, boolean empty) {
                super.updateItem(mapping, empty);
                updateActivity();
            }

            private void updateActivity() {
                var mapping = getItem();
                var active = !isEmpty() && mapping != null
                        && recentInputs.contains(mapping.inputId());
                setStyle(active ? "-fx-border-color: #e69b00; -fx-border-width: 2;" : "");
            }
        };
    }

    @FXML
    private void onRefresh() {
        poller.refreshControllers();
    }

    @FXML
    private void onReset() {
        poller.mappingStore().resetDefaults();
        var def = poller.mappingStore().toProfile("Default");
        profileStore.save(def);
        onProfileLoad.accept(def);
        profileList.refresh();
    }

    // ── Profiles tab wiring ───────────────────────────────────────────────────

    private void configureProfiles() {
        profileList.getItems().setAll(profileStore.listProfiles());
        profileList.setCellFactory(lv -> new javafx.scene.control.ListCell<>() {
            private final Label playerLabel = new Label();
            private final Label nameLabel = new Label();
            private final javafx.scene.layout.HBox cell =
                    new javafx.scene.layout.HBox(6, playerLabel, nameLabel);
            {
                cell.setAlignment(javafx.geometry.Pos.CENTER_LEFT);
                playerLabel.setStyle("-fx-opacity: 0.5; -fx-font-size: 10px;");
            }
            @Override
            protected void updateItem(String name, boolean empty) {
                super.updateItem(name, empty);
                if (empty || name == null) { setGraphic(null); return; }
                nameLabel.setText(name);
                playerLabel.setText((lv.getItems().indexOf(name) + 1) + ".");
                var active = name.equals(profileStore.getActiveProfileName());
                nameLabel.setStyle(active ? "-fx-font-weight: bold;" : "");
                setGraphic(cell);
            }
        });

        profileList.getSelectionModel().selectedItemProperty().addListener((obs, old, name) -> {
            boolean selected = name != null;
            loadButton.setDisable(!selected);
            deleteButton.setDisable(!selected || "Default".equals(name));
        });

        Runnable updateSaveDisable = () -> {
            var name = profileNameField.getText().trim();
            var profiles = profileStore.listProfiles();
            saveProfileButton.setDisable(name.isBlank() ||
                    (profiles.size() >= ProfileStore.MAX_PROFILES && !profiles.contains(name)));
        };
        profileNameField.textProperty().addListener((obs, o, n) -> updateSaveDisable.run());
        profileList.getItems().addListener(
                (javafx.collections.ListChangeListener<String>) c -> updateSaveDisable.run());
        updateSaveDisable.run();
    }

    @FXML
    private void onLoad() {
        var name = profileList.getSelectionModel().getSelectedItem();
        if (name == null) return;
        var profile = profileStore.load(name);
        if (profile != null) {
            onProfileLoad.accept(profile);
            profileList.refresh();
        }
    }

    @FXML
    private void onDelete() {
        var name = profileList.getSelectionModel().getSelectedItem();
        if (name == null) return;
        if (Dialogs.showConfirmDialog("Delete profile", "Delete profile \"" + name + "\"?")) {
            var wasActive = name.equals(profileStore.getActiveProfileName());
            profileStore.delete(name);
            profileList.getItems().setAll(profileStore.listProfiles());
            if (wasActive) {
                var fallback = profileStore.load("Default");
                if (fallback != null) onProfileLoad.accept(fallback);
            }
            profileList.refresh();
        }
    }

    @FXML
    private void onSaveProfile() {
        var name = profileNameField.getText().trim();
        if (name.isBlank()) return;
        var profile = poller.mappingStore().toProfile(name);
        profileStore.save(profile);
        profileList.getItems().setAll(profileStore.listProfiles());
        profileList.getSelectionModel().select(name);
        profileNameField.clear();
    }

    // ── Advanced tab wiring ───────────────────────────────────────────────────

    private void configureSensitivity() {
        var store = poller.mappingStore();
        bindSlider(pointerSlider, pointerValueLabel, store.pointerSensitivityProperty(), false);
        bindSlider(panSlider, panValueLabel, store.panSensitivityProperty(), false);
        bindSlider(touchpadSlider, touchpadValueLabel, store.touchpadSensitivityProperty(), false);
        bindSlider(zoomSlider, zoomValueLabel, store.zoomSensitivityProperty(), false);
        bindSlider(rotationSlider, rotationValueLabel, store.rotationSensitivityProperty(), false);
        bindSlider(pointerSlowdownSlider, pointerSlowdownLabel, store.pointerSlowdownProperty(), true);
        bindSlider(panSlowdownSlider, panSlowdownLabel, store.panSlowdownProperty(), true);
        bindSlider(touchpadSlowdownSlider, touchpadSlowdownLabel, store.touchpadSlowdownProperty(), true);
        bindSlider(zoomSlowdownSlider, zoomSlowdownLabel, store.zoomSlowdownProperty(), true);
        bindSlider(rotationSlowdownSlider, rotationSlowdownLabel, store.rotationSlowdownProperty(), true);
    }

    private void bindSlider(Slider slider, Label valueLabel,
                            javafx.beans.property.DoubleProperty property, boolean quarterSteps) {
        slider.setValue(property.get());
        valueLabel.setText(String.format("%.2f", slider.getValue()));
        property.addListener((obs, oldValue, newValue) ->
                slider.setValue(newValue.doubleValue()));
        slider.valueProperty().addListener((obs, oldValue, newValue) -> {
            var value = quarterSteps ? Math.round(newValue.doubleValue() * 4) / 4.0 : newValue.doubleValue();
            if (value != newValue.doubleValue()) {
                slider.setValue(value);
                return;
            }
            valueLabel.setText(String.format("%.2f", value));
            property.set(value);
        });
    }

    @FXML
    private void onResetSensitivity() {
        poller.mappingStore().pointerSensitivityProperty().set(MappingStore.DEFAULT_POINTER_SENSITIVITY);
        poller.mappingStore().panSensitivityProperty().set(MappingStore.DEFAULT_PAN_SENSITIVITY);
        poller.mappingStore().touchpadSensitivityProperty().set(MappingStore.DEFAULT_TOUCHPAD_SENSITIVITY);
        poller.mappingStore().zoomSensitivityProperty().set(MappingStore.DEFAULT_ZOOM_SENSITIVITY);
        poller.mappingStore().rotationSensitivityProperty().set(MappingStore.DEFAULT_ROTATION_SENSITIVITY);
        poller.mappingStore().resetSlowdowns();
    }

    // ── Inline action cell ────────────────────────────────────────────────────

    private TableCell<ControllerMapping, ControllerMapping> createActionCell() {
        return new TableCell<>() {
            private final ComboBox<ControllerMapping.ActionType> combo = new ComboBox<>();
            private boolean updating = false;

            {
                combo.getItems().setAll(visibleActionTypes());
                combo.setMaxWidth(Double.MAX_VALUE);
                combo.setOnAction(e -> {
                    if (updating) return;
                    var mapping = table.getSelectionModel().getSelectedItem();
                    if (mapping == null || combo.getValue() == null) return;
                    var newType = combo.getValue();
                    var keepValue = valueTypeGroup(newType).equals(valueTypeGroup(mapping.actionType()));
                    poller.mappingStore().putMapping(new ControllerMapping(
                            mapping.inputId(), mapping.inputName(), newType,
                            keepValue ? mapping.actionValue() : ""));
                });
                table.getSelectionModel().selectedIndexProperty().addListener((obs, o, n) -> {
                    if (!isEmpty() && getItem() != null) updateItem(getItem(), false);
                });
            }

            @Override
            protected void updateItem(ControllerMapping mapping, boolean empty) {
                super.updateItem(mapping, empty);
                if (empty || mapping == null) { setGraphic(null); setText(null); return; }
                boolean selected = getTableView() != null &&
                        getTableView().getSelectionModel().getSelectedIndex() == getIndex();
                if (selected) {
                    updating = true;
                    try {
                        combo.getItems().setAll(visibleActionTypes());
                        var type = mapping.actionType();
                        if (!combo.getItems().contains(type))
                            combo.getItems().add(0, type);
                        combo.setValue(type);
                    } finally {
                        updating = false;
                    }
                    setGraphic(combo);
                    setText(null);
                } else {
                    setGraphic(null);
                    var type = mapping.actionType();
                    setText(type == ControllerMapping.ActionType.NONE ? "" : type.toString());
                }
            }
        };
    }

    // ── Inline value cell ─────────────────────────────────────────────────────

    private TableCell<ControllerMapping, ControllerMapping> createValueCell() {
        return new TableCell<>() {
            private final TextField textField = new TextField();
            private final ComboBox<String> mouseButtonBox = new ComboBox<>();
            private final ComboBox<String> mouseWheelBox = new ComboBox<>();
            private final ComboBox<String> toggleDefaultBox = new ComboBox<>();
            private final ComboBox<String> commandBox = new ComboBox<>();
            private boolean updating = false;
            private ControllerMapping editingMapping = null;

            {
                textField.setTooltip(new Tooltip(
                        "Keys: SPACE, SHIFT, A, ENTER\nHold directions: LEFT_RIGHT, UP_DOWN"));
                textField.setOnAction(e -> commitValue(textField.getText()));
                textField.focusedProperty().addListener(
                        (obs, o, focused) -> { if (!focused) commitValue(textField.getText()); });

                mouseButtonBox.getItems().setAll("Left", "Middle", "Right");
                mouseButtonBox.setMaxWidth(Double.MAX_VALUE);
                mouseButtonBox.valueProperty().addListener(
                        (obs, o, n) -> { if (!updating && n != null) commitValue(n); });

                mouseWheelBox.getItems().setAll("Up", "Down");
                mouseWheelBox.setMaxWidth(Double.MAX_VALUE);
                mouseWheelBox.valueProperty().addListener(
                        (obs, o, n) -> { if (!updating && n != null) commitValue(n); });

                toggleDefaultBox.getItems().setAll(
                        ControllerMapping.TOGGLE_DEFAULT_ON, ControllerMapping.TOGGLE_DEFAULT_OFF);
                toggleDefaultBox.setMaxWidth(Double.MAX_VALUE);
                toggleDefaultBox.valueProperty().addListener(
                        (obs, o, n) -> { if (!updating && n != null) commitValue(n); });

                commandBox.setEditable(true);
                commandBox.setMaxWidth(Double.MAX_VALUE);
                commandBox.setPromptText("Type to search commands...");
                commandBox.getEditor().setOnAction(e -> commitValue(commandBox.getValue()));
                commandBox.valueProperty().addListener(
                        (obs, o, n) -> { if (!updating && n != null && !n.isBlank()) commitValue(n); });

                table.getSelectionModel().selectedIndexProperty().addListener((obs, o, n) -> {
                    if (!isEmpty() && getItem() != null) updateItem(getItem(), false);
                });
            }

            private void commitValue(String value) {
                var mapping = editingMapping;
                if (mapping == null || value == null) return;
                poller.mappingStore().putMapping(new ControllerMapping(
                        mapping.inputId(), mapping.inputName(), mapping.actionType(), value));
            }

            private String normalise(String raw, String fallback) {
                var s = raw == null || raw.isBlank() ? fallback : raw;
                return s.substring(0, 1).toUpperCase() + s.substring(1).toLowerCase();
            }

            @Override
            protected void updateItem(ControllerMapping mapping, boolean empty) {
                super.updateItem(mapping, empty);
                if (empty || mapping == null) { setGraphic(null); setText(null); return; }
                boolean selected = getTableView() != null &&
                        getTableView().getSelectionModel().getSelectedIndex() == getIndex();
                if (selected) {
                    editingMapping = mapping;
                    var type = mapping.actionType();
                    updating = true;
                    try {
                        if (type == ControllerMapping.ActionType.MOUSE_BUTTON) {
                            var val = normalise(mapping.actionValue(), "left");
                            mouseButtonBox.setValue(val);
                            setGraphic(mouseButtonBox);
                            if (mapping.actionValue().isBlank()) commitValue(val);
                        } else if (type == ControllerMapping.ActionType.MOUSE_WHEEL) {
                            var val = normalise(mapping.actionValue(), "up");
                            mouseWheelBox.setValue(val);
                            setGraphic(mouseWheelBox);
                            if (mapping.actionValue().isBlank()) commitValue(val);
                        } else if (type == ControllerMapping.ActionType.SPACEMOUSE_TOGGLE_ZOOM
                                || type == ControllerMapping.ActionType.SPACEMOUSE_TOGGLE_ROTATE
                                || type == ControllerMapping.ActionType.CONTROLLER_TOGGLE_PAN_SPEED) {
                            var speedToggle = type == ControllerMapping.ActionType.CONTROLLER_TOGGLE_PAN_SPEED;
                            toggleDefaultBox.getItems().setAll(speedToggle
                                    ? List.of(ControllerMapping.SPEED_DEFAULT_FAST, ControllerMapping.SPEED_DEFAULT_PRECISE)
                                    : List.of(ControllerMapping.TOGGLE_DEFAULT_ON, ControllerMapping.TOGGLE_DEFAULT_OFF));
                            var val = mapping.actionValue().isBlank()
                                    ? (speedToggle ? ControllerMapping.SPEED_DEFAULT_FAST : ControllerMapping.TOGGLE_DEFAULT_ON)
                                    : mapping.actionValue();
                            toggleDefaultBox.setValue(val);
                            setGraphic(toggleDefaultBox);
                            if (mapping.actionValue().isBlank()) commitValue(val);
                        } else if (type == ControllerMapping.ActionType.QUPATH_COMMAND) {
                            if (commandBox.getItems().isEmpty()) populateCommandBox(commandBox);
                            commandBox.setValue(mapping.actionValue());
                            setGraphic(commandBox);
                            var idx = getIndex();
                            javafx.application.Platform.runLater(() -> {
                                if (getTableView() != null &&
                                        getTableView().getSelectionModel().getSelectedIndex() == idx)
                                    commandBox.getEditor().requestFocus();
                            });
                        } else if (actionNeedsValue(type)) {
                            textField.setText(mapping.actionValue());
                            setGraphic(textField);
                        } else {
                            setGraphic(null);
                        }
                    } finally {
                        updating = false;
                    }
                    setText(null);
                } else {
                    setGraphic(null);
                    setText(mapping.actionValue().isBlank() ? "" : mapping.actionValue());
                }
            }
        };
    }

    // ── Helpers ───────────────────────────────────────────────────────────────

    private void populateCommandBox(ComboBox<String> commandBox) {
        var scene = qupath.getStage().getScene();
        if (scene == null || scene.getRoot() == null) return;
        var commands = FXCollections.observableArrayList(
                InputActionExecutor.enumerateMenuCommands(scene.getRoot()));
        var filtered = new javafx.collections.transformation.FilteredList<>(commands, p -> true);
        commandBox.setItems(filtered);
        commandBox.getEditor().textProperty().addListener((obs, oldVal, text) -> {
            var lower = text == null ? "" : text.toLowerCase();
            filtered.setPredicate(c -> lower.isBlank() || c.toLowerCase().contains(lower));
            // Show dropdown when user is typing (not when value is set programmatically)
            if (text != null && !text.isBlank() && !text.equals(commandBox.getValue()))
                commandBox.show();
        });
    }

    private static List<ControllerMapping.ActionType> visibleActionTypes() {
        return List.of(
                ControllerMapping.ActionType.NONE,
                ControllerMapping.ActionType.KEY,
                ControllerMapping.ActionType.MOUSE_BUTTON,
                ControllerMapping.ActionType.MOUSE_WHEEL,
                ControllerMapping.ActionType.MOUSE_SHIFT_RIGHT_CLICK,
                ControllerMapping.ActionType.MOUSE_MOVE_X,
                ControllerMapping.ActionType.MOUSE_MOVE_Y,
                ControllerMapping.ActionType.CONTROLLER_TOGGLE_INPUT,
                ControllerMapping.ActionType.CONTROLLER_TOGGLE_PAN_SPEED,
                ControllerMapping.ActionType.QUPATH_PAN_X,
                ControllerMapping.ActionType.QUPATH_PAN_Y,
                ControllerMapping.ActionType.QUPATH_ZOOM_IN,
                ControllerMapping.ActionType.QUPATH_ZOOM_OUT,
                ControllerMapping.ActionType.QUPATH_ROTATE_90_CLOCKWISE,
                ControllerMapping.ActionType.SPACEMOUSE_ZOOM,
                ControllerMapping.ActionType.SPACEMOUSE_ROTATE,
                ControllerMapping.ActionType.SPACEMOUSE_TOGGLE_ZOOM,
                ControllerMapping.ActionType.SPACEMOUSE_TOGGLE_ROTATE,
                ControllerMapping.ActionType.QUPATH_TOOL_NEXT,
                ControllerMapping.ActionType.QUPATH_TOOL_PREVIOUS,
                ControllerMapping.ActionType.QUPATH_UNDO,
                ControllerMapping.ActionType.QUPATH_SHOW_ANNOTATIONS,
                ControllerMapping.ActionType.QUPATH_FILL_ANNOTATIONS,
                ControllerMapping.ActionType.QUPATH_SHOW_ANNOTATION_NAMES,
                ControllerMapping.ActionType.QUPATH_SHOW_DETECTIONS,
                ControllerMapping.ActionType.QUPATH_FILL_DETECTIONS,
                ControllerMapping.ActionType.QUPATH_TOGGLE_PIXEL_CLASSIFICATION,
                ControllerMapping.ActionType.QUPATH_COMMAND);
    }

    private static String valueTypeGroup(ControllerMapping.ActionType type) {
        if (type == null) return "none";
        return switch (type) {
            case KEY -> "text";
            case MOUSE_BUTTON -> "mouseButton";
            case MOUSE_WHEEL -> "mouseWheel";
            case SPACEMOUSE_TOGGLE_ZOOM, SPACEMOUSE_TOGGLE_ROTATE -> "spaceMouseToggle";
            case CONTROLLER_TOGGLE_PAN_SPEED -> "navigationSpeedToggle";
            case QUPATH_COMMAND -> "command";
            default -> "none";
        };
    }

    private static boolean actionNeedsValue(ControllerMapping.ActionType type) {
        return type == ControllerMapping.ActionType.KEY;
    }
}
