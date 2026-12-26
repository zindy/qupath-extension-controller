package qupath.ext.controller.ui;

import javafx.application.Platform;
import javafx.beans.property.SimpleObjectProperty;
import javafx.beans.property.SimpleStringProperty;
import javafx.collections.FXCollections;
import javafx.collections.ObservableSet;
import javafx.collections.SetChangeListener;
import javafx.collections.WeakSetChangeListener;
import javafx.collections.transformation.FilteredList;
import javafx.collections.transformation.SortedList;
import javafx.event.EventHandler;
import javafx.fxml.FXML;
import javafx.scene.control.Alert;
import javafx.scene.control.Button;
import javafx.scene.control.ButtonBar;
import javafx.scene.control.ButtonType;
import javafx.scene.control.CheckBox;
import javafx.scene.control.ChoiceDialog;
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
import javafx.scene.control.TextInputDialog;
import javafx.scene.control.Tooltip;
import javafx.scene.control.skin.ComboBoxListViewSkin;
import javafx.scene.input.KeyCode;
import javafx.scene.input.KeyEvent;
import javafx.stage.FileChooser;
import qupath.fx.dialogs.Dialogs;
import qupath.ext.controller.input.ControllerInput;
import qupath.ext.controller.input.ControllerPoller;
import qupath.ext.controller.input.InputActionExecutor;
import qupath.ext.controller.mapping.ControllerMapping;
import qupath.ext.controller.mapping.ControllerProfile;
import qupath.ext.controller.mapping.MappingStore;
import qupath.ext.controller.mapping.ProfileStore;
import qupath.ext.controller.mapping.ProfileBackupStore;
import qupath.lib.gui.QuPathGUI;

import java.io.IOException;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Objects;
import java.util.function.Consumer;

public class MappingController extends TabPane {

    // ── Dependencies ──────────────────────────────────────────────────────────

    private final ControllerPoller poller;
    private final QuPathGUI qupath;
    private final ProfileStore profileStore = new ProfileStore();
    private final ProfileBackupStore backupStore;
    private final Consumer<ControllerProfile> onProfileLoad;
    private boolean updatingControllers;
    private ControllerPoller.ControllerChoice lastActiveController;
    private String suggestedProfileName;

    // ── FXML fields ───────────────────────────────────────────────────────────

    @FXML private ComboBox<ControllerPoller.ControllerChoice> deviceSelector;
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
        this(poller, qupath, onProfileLoad, new ProfileBackupStore());
    }

    MappingController(ControllerPoller poller, QuPathGUI qupath,
                      Consumer<ControllerProfile> onProfileLoad, ProfileBackupStore backupStore) throws IOException {
        this.poller = poller;
        this.qupath = qupath;
        this.onProfileLoad = onProfileLoad;
        this.backupStore = backupStore;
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

        configureControllerSelector();
        diagnosticsCheckBox.selectedProperty().addListener((obs, old, selected) ->
                poller.setHidDiagnosticsEnabled(selected));
    }

    private void configureControllerSelector() {
        lastActiveController = poller.selectedControllerProperty().get();
        Runnable sync = () -> {
            updatingControllers = true;
            try {
                if (!deviceSelector.getItems().equals(poller.availableControllers()))
                    deviceSelector.getItems().setAll(poller.availableControllers());
                var selected = poller.selectedControllerProperty().get();
                if (!Objects.equals(deviceSelector.getValue(), selected))
                    deviceSelector.setValue(selected);
            } finally {
                updatingControllers = false;
            }
        };
        poller.availableControllers().addListener((javafx.collections.ListChangeListener<ControllerPoller.ControllerChoice>)
                change -> sync.run());
        poller.selectedControllerProperty().addListener((obs, old, selected) -> {
            if (selected != null) lastActiveController = selected;
            sync.run();
        });
        deviceSelector.valueProperty().addListener((obs, old, choice) -> {
            if (updatingControllers) return;
            if (choice == null) return;
            var previous = poller.selectedControllerProperty().get();
            if (previous == null) previous = lastActiveController;
            if (previous != null && previous.device().equals(choice.device())
                    && previous.driver() == choice.driver()
                    && poller.selectedControllerProperty().get() != null) return;
            if (!poller.selectController(choice)) {
                var error = choice.device().getLastErrorMessage();
                Platform.runLater(() -> {
                    sync.run();
                    showControllerError("Could not open " + choice.displayName()
                            + (error == null || error.isBlank() ? "." : ": " + error)
                            + "\nThe controller may have been disconnected. Click Refresh to update the list.");
                });
                return;
            }
            if (previous != null && (!previous.device().equals(choice.device())
                    || previous.driver() != choice.driver()))
                Platform.runLater(() -> {
                    if (Objects.equals(poller.selectedControllerProperty().get(), choice))
                        promptForProfileChoice(choice);
                });
        });
        sync.run();
    }

    void promptForProfileChoice(ControllerPoller.ControllerChoice choice) {
        var keep = new ButtonType("Keep current", ButtonBar.ButtonData.CANCEL_CLOSE);
        var load = new ButtonType("Load existing");
        var create = new ButtonType("Create new");
        var dialog = new Alert(Alert.AlertType.CONFIRMATION,
                "Keep the current profile, load another, or create one from the current layout.",
                keep, load, create);
        initDialog(dialog, "Controller profile");
        dialog.setHeaderText("Switched to " + choice.displayName());
        var result = dialog.showAndWait().orElse(keep);
        if (result == load) chooseExistingProfile();
        else if (result == create) createControllerProfile(choice);
    }

    private void chooseExistingProfile() {
        var profiles = profileStore.listProfiles();
        if (profiles.isEmpty()) {
            showControllerError("No saved profiles are available.");
            return;
        }
        var current = profileStore.getActiveProfileName();
        var dialog = new ChoiceDialog<>(profiles.contains(current) ? current : profiles.getFirst(), profiles);
        initDialog(dialog, "Load profile");
        dialog.setHeaderText("Loading a profile replaces the current layout.");
        dialog.showAndWait().ifPresent(name -> {
            var profile = profileStore.load(name);
            if (profile == null) {
                showControllerError("Could not load profile \"" + name + "\".");
                return;
            }
            if (loadProfileSafely(profile)) {
                profileList.getSelectionModel().select(name);
                profileList.refresh();
            }
        });
    }

    private void createControllerProfile(ControllerPoller.ControllerChoice choice) {
        var profiles = profileStore.listProfiles();
        if (profiles.size() >= ProfileStore.MAX_PROFILES) {
            showControllerError("The maximum of " + ProfileStore.MAX_PROFILES + " profiles has been reached.");
            return;
        }
        var dialog = createProfileNameDialog(choice);
        dialog.showAndWait().ifPresent(input -> {
            var name = input.strip();
            if (name.isEmpty() || profiles.contains(name)) {
                showControllerError(name.isEmpty() ? "Enter a profile name."
                        : "A profile with that name already exists.");
                return;
            }
            var profile = poller.mappingStore().toProfile(name);
            if (!backupBeforeChange(true)) return;
            try {
                profileStore.save(profile);
            } catch (RuntimeException e) {
                showControllerError("Could not save profile: " + e.getMessage());
                return;
            }
            onProfileLoad.accept(profile);
            profileList.getItems().setAll(profileStore.listProfiles());
            profileList.getSelectionModel().select(name);
            profileList.refresh();
        });
    }

    TextInputDialog createProfileNameDialog(ControllerPoller.ControllerChoice choice) {
        var dialog = new TextInputDialog(choice.displayName());
        initDialog(dialog, "Create profile");
        dialog.setHeaderText("Save the current layout as a new profile.");
        dialog.setContentText("Profile name:");
        return dialog;
    }

    void showControllerError(String message) {
        var dialog = new Alert(Alert.AlertType.ERROR, message, ButtonType.OK);
        initDialog(dialog, "Controller");
        dialog.setHeaderText(null);
        dialog.showAndWait();
    }

    private void initDialog(javafx.scene.control.Dialog<?> dialog, String title) {
        dialog.setTitle(title);
        if (getScene() != null && getScene().getWindow() != null)
            dialog.initOwner(getScene().getWindow());
    }

    private boolean backupBeforeChange(boolean includeSavedProfiles) {
        try {
            backupStore.saveCurrentAndProfiles(poller.mappingStore(), profileStore, includeSavedProfiles);
            return true;
        } catch (IOException | RuntimeException e) {
            showControllerError("Backup failed; no settings were changed. " + e.getMessage());
            return false;
        }
    }

    boolean confirmChange(String title, String message) {
        return Dialogs.showConfirmDialog(title, message + "\n\nA recoverable backup will be saved first.");
    }

    boolean loadProfileSafely(ControllerProfile profile) {
        if (!confirmChange("Load profile", "Loading \"" + profile.name()
                + "\" replaces the current layout and sensitivities, including unsaved edits."))
            return false;
        if (!backupBeforeChange(false)) return false;
        try {
            onProfileLoad.accept(profile);
            return true;
        } catch (RuntimeException e) {
            showControllerError("Loading failed. Restore the saved backup if needed. " + e.getMessage());
            return false;
        }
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
    void onReset() {
        var profiles = profileStore.listProfiles();
        if (!profiles.contains("Default") && profiles.size() >= ProfileStore.MAX_PROFILES) {
            showControllerError("Cannot reset: all profile slots are occupied and Default is missing.");
            return;
        }
        if (!confirmChange("Reset controller layout",
                "Resetting replaces the current layout and sensitivities and overwrites the saved Default profile."))
            return;
        if (!backupBeforeChange(true)) return;
        try {
            poller.mappingStore().resetDefaults();
            var def = poller.mappingStore().toProfile("Default");
            profileStore.save(def);
            onProfileLoad.accept(def);
            profileList.refresh();
        } catch (RuntimeException e) {
            showControllerError("Reset failed. Restore the saved backup if needed. " + e.getMessage());
        }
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
        poller.selectedControllerProperty().addListener((obs, old, selected) -> suggestProfileName(selected));
        suggestProfileName(poller.selectedControllerProperty().get());
        updateSaveDisable.run();
    }

    private void suggestProfileName(ControllerPoller.ControllerChoice selected) {
        if (selected == null) return;
        var current = profileNameField.getText();
        if (current.isBlank() || Objects.equals(current, suggestedProfileName))
            profileNameField.setText(selected.displayName());
        suggestedProfileName = selected.displayName();
    }

    @FXML
    private void onLoad() {
        var name = profileList.getSelectionModel().getSelectedItem();
        if (name == null) return;
        var profile = profileStore.load(name);
        if (profile == null) {
            showControllerError("Could not load profile \"" + name + "\".");
        } else if (loadProfileSafely(profile)) {
            profileList.refresh();
        }
    }

    @FXML
    void onDelete() {
        var name = profileList.getSelectionModel().getSelectedItem();
        if (name == null) return;
        var wasActive = name.equals(profileStore.getActiveProfileName());
        var fallback = wasActive ? profileStore.load("Default") : null;
        if (wasActive && fallback == null) {
            showControllerError("The Default profile is unavailable; the active profile was not deleted.");
            return;
        }
        var message = "Delete profile \"" + name + "\"?"
                + (wasActive ? " The current layout will also be replaced by the Default profile." : "");
        if (confirmChange("Delete profile", message)) {
            if (!backupBeforeChange(true)) return;
            try {
                profileStore.delete(name);
            } catch (RuntimeException e) {
                showControllerError("Could not delete profile. Backups have been saved. " + e.getMessage());
                return;
            }
            profileList.getItems().setAll(profileStore.listProfiles());
            if (wasActive) {
                try {
                    onProfileLoad.accept(fallback);
                } catch (RuntimeException e) {
                    showControllerError("The profile was deleted, but loading Default failed. "
                            + "Restore the saved backup if needed. " + e.getMessage());
                }
            }
            profileList.refresh();
        }
    }

    @FXML
    void onSaveProfile() {
        var name = profileNameField.getText().trim();
        if (name.isBlank()) return;
        if (profileStore.listProfiles().contains(name)
                && !confirmChange("Overwrite profile", "Saving will overwrite the saved profile \"" + name + "\"."))
            return;
        if (!backupBeforeChange(true)) return;
        var profile = poller.mappingStore().toProfile(name);
        try {
            profileStore.save(profile);
        } catch (RuntimeException e) {
            showControllerError("Could not save profile: " + e.getMessage());
            return;
        }
        profileList.getItems().setAll(profileStore.listProfiles());
        profileList.getSelectionModel().select(name);
        profileNameField.clear();
    }

    @FXML
    private void onRestoreBackup() {
        var chooser = new FileChooser();
        chooser.setTitle("Restore controller backup");
        chooser.getExtensionFilters().add(new FileChooser.ExtensionFilter("Controller backups", "*.json"));
        try {
            var directory = backupStore.directory();
            if (java.nio.file.Files.isDirectory(directory))
                chooser.setInitialDirectory(directory.toFile());
        } catch (RuntimeException e) {
            showControllerError("Backup directory is unavailable: " + e.getMessage());
            return;
        }
        var file = chooser.showOpenDialog(getScene() == null ? null : getScene().getWindow());
        if (file == null) return;
        restoreBackup(file.toPath());
    }

    void restoreBackup(java.nio.file.Path file) {
        ControllerProfile backup;
        try {
            backup = backupStore.read(file);
        } catch (IOException | RuntimeException e) {
            showControllerError("Could not read backup: " + e.getMessage());
            return;
        }
        if (!confirmChange("Restore backup", "Restoring \"" + backup.name()
                + "\" replaces the current layout and sensitivities. Saved profiles are not overwritten."))
            return;
        if (!backupBeforeChange(false)) return;
        try {
            poller.mappingStore().applyProfile(backup);
            profileList.refresh();
        } catch (RuntimeException e) {
            showControllerError("Restore failed. Another backup was saved before attempting it. " + e.getMessage());
        }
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
        if (!confirmChange("Reset sensitivities", "Resetting replaces the current sensitivities and slowdown factors."))
            return;
        if (!backupBeforeChange(false)) return;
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
            private final ComboBox<String> analogDirectionBox = new ComboBox<>();
            private final ComboBox<String> commandBox = new ComboBox<>();
            private boolean updating = false;
            private boolean commandBoxInitialized;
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

                analogDirectionBox.getItems().setAll(ControllerMapping.ANALOG_NORMAL, ControllerMapping.ANALOG_INVERTED);
                analogDirectionBox.setMaxWidth(Double.MAX_VALUE);
                analogDirectionBox.valueProperty().addListener(
                        (obs, o, n) -> { if (!updating && n != null) commitValue(n); });

                commandBox.setEditable(true);
                commandBox.setMaxWidth(Double.MAX_VALUE);
                commandBox.setPromptText("Type to search commands...");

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
                        } else if (type == ControllerMapping.ActionType.SPACEMOUSE_ZOOM
                                || type == ControllerMapping.ActionType.SPACEMOUSE_ROTATE) {
                            analogDirectionBox.setValue(ControllerMapping.ANALOG_INVERTED.equals(mapping.actionValue())
                                    ? ControllerMapping.ANALOG_INVERTED : ControllerMapping.ANALOG_NORMAL);
                            setGraphic(analogDirectionBox);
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
                            if (!commandBoxInitialized)
                                commandBoxInitialized = populateCommandBox(commandBox, value -> {
                                    if (!updating) commitValue(value);
                                });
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
                    var type = mapping.actionType();
                    var analog = type == ControllerMapping.ActionType.SPACEMOUSE_ZOOM
                            || type == ControllerMapping.ActionType.SPACEMOUSE_ROTATE;
                    setText(analog && mapping.actionValue().isBlank()
                            ? ControllerMapping.ANALOG_NORMAL : mapping.actionValue());
                }
            }
        };
    }

    // ── Helpers ───────────────────────────────────────────────────────────────

    boolean populateCommandBox(ComboBox<String> commandBox, Consumer<String> commit) {
        var scene = qupath.getStage().getScene();
        if (scene == null || scene.getRoot() == null) return false;
        configureCommandSearch(commandBox, InputActionExecutor.enumerateMenuCommands(scene.getRoot()), commit);
        return true;
    }

    static void configureCommandSearch(ComboBox<String> commandBox, List<String> commands, Consumer<String> commit) {
        var source = FXCollections.observableArrayList(commands);
        var filtered = new javafx.collections.transformation.FilteredList<>(source, p -> true);
        var editor = commandBox.getEditor();
        var filtering = new boolean[1];
        commandBox.setItems(filtered);
        // The popup ListView otherwise treats Space as selecting its focused suggestion.
        EventHandler<KeyEvent> preventSpaceSelection = event -> {
            if (event.getCode() == KeyCode.SPACE && !event.isControlDown()
                    && !event.isAltDown() && !event.isMetaDown())
                event.consume();
        };
        if (commandBox.getSkin() instanceof ComboBoxListViewSkin<?> skin)
            skin.getPopupContent().addEventFilter(KeyEvent.KEY_PRESSED, preventSpaceSelection);
        commandBox.skinProperty().addListener((obs, oldSkin, newSkin) -> {
            if (oldSkin instanceof ComboBoxListViewSkin<?> skin)
                skin.getPopupContent().removeEventFilter(KeyEvent.KEY_PRESSED, preventSpaceSelection);
            if (newSkin instanceof ComboBoxListViewSkin<?> skin)
                skin.getPopupContent().addEventFilter(KeyEvent.KEY_PRESSED, preventSpaceSelection);
        });
        editor.setOnAction(e -> commit.accept(editor.getText()));
        commandBox.valueProperty().addListener((obs, old, value) -> {
            if (!filtering[0] && value != null && !value.isBlank()) commit.accept(value);
        });
        editor.textProperty().addListener((obs, old, text) -> {
            if (filtering[0]) return;
            // Changing the combo's items during a text edit can make its skin replace the text reentrantly.
            Platform.runLater(() -> {
                if (!Objects.equals(editor.getText(), text)) return;
                var anchor = editor.getAnchor();
                var caret = editor.getCaretPosition();
                var lower = text == null ? "" : text.toLowerCase(java.util.Locale.ROOT);
                filtering[0] = true;
                try {
                    filtered.setPredicate(c -> lower.isBlank()
                            || c.toLowerCase(java.util.Locale.ROOT).contains(lower));
                    restoreCommandText(editor, text, anchor, caret);
                    if (text != null && !text.isBlank() && !text.equals(commandBox.getValue())
                            && commandBox.getScene() != null && commandBox.getScene().getWindow() != null
                            && commandBox.getScene().getWindow().isShowing())
                        commandBox.show();
                    restoreCommandText(editor, text, anchor, caret);
                } finally {
                    filtering[0] = false;
                }
            });
        });
    }

    private static void restoreCommandText(TextField editor, String text, int anchor, int caret) {
        if (Objects.equals(editor.getText(), text)) return;
        editor.setText(text);
        var length = editor.getLength();
        editor.selectRange(Math.min(anchor, length), Math.min(caret, length));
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
            case SPACEMOUSE_ZOOM, SPACEMOUSE_ROTATE -> "analogDirection";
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
