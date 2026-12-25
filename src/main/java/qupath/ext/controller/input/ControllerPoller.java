package qupath.ext.controller.input;

import javafx.animation.AnimationTimer;
import javafx.application.Platform;
import javafx.beans.property.BooleanProperty;
import javafx.beans.property.SimpleBooleanProperty;
import javafx.beans.property.SimpleStringProperty;
import javafx.beans.property.StringProperty;
import javafx.collections.FXCollections;
import javafx.collections.ListChangeListener;
import javafx.collections.ObservableList;
import javafx.collections.ObservableSet;
import org.hid4java.HidDevice;
import org.hid4java.HidManager;
import org.hid4java.HidServices;
import org.hid4java.HidServicesListener;
import org.hid4java.HidServicesSpecification;
import org.hid4java.ScanMode;
import org.hid4java.event.HidServicesEvent;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import qupath.ext.controller.mapping.ControllerMapping;
import qupath.ext.controller.mapping.MappingStore;

import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

public class ControllerPoller {

    private static final Logger logger = LoggerFactory.getLogger(ControllerPoller.class);
    private static final float BUTTON_THRESHOLD            = 0.5f;
    private static final long CONTINUOUS_INTERVAL_NANOS    = TimeUnit.MILLISECONDS.toNanos(16);
    private static final long TRIGGER_REPEAT_INTERVAL_NANOS = TimeUnit.MILLISECONDS.toNanos(300);
    private static final long UNDO_HOLD_NANOS              = TimeUnit.SECONDS.toNanos(1);
    private static final long UNDO_RUMBLE_DELAY_NANOS      = TimeUnit.MILLISECONDS.toNanos(400);

    private final List<ControllerDriver> drivers;
    private final MappingStore mappingStore;
    private final InputActionExecutor executor;
    private final ObservableList<ControllerInput> inputs = FXCollections.observableArrayList();
    private final InputActivity inputActivity = new InputActivity();
    private final HidDiagnostics diagnostics = new HidDiagnostics(message -> logger.info("[Controller HID] {}", message));
    private final ObservableSet<String> recentInputs = FXCollections.observableSet();
    private final ObservableSet<String> readOnlyRecentInputs = FXCollections.unmodifiableObservableSet(recentInputs);
    private volatile boolean runningVolatile = true;
    private final BooleanProperty running    = new SimpleBooleanProperty(true);
    private final StringProperty deviceName  = new SimpleStringProperty("No controller detected");
    private final Map<String, Float> lastValues           = new HashMap<>();
    private final Map<String, Long>  lastContinuousNanos  = new HashMap<>();
    private final Map<String, Long>  holdStartNanos       = new HashMap<>();
    private final Set<String> holdFired   = new HashSet<>();
    private final Set<String> rumbleFired = new HashSet<>();
    private final Object deviceLock = new Object();
    private volatile boolean inputFrozen;
    private volatile boolean finePanMode;
    private boolean spaceZoomEnabled = true;
    private boolean spaceRotationEnabled = true;
    private ToggleDefault speedToggleDefault;
    private ToggleDefault zoomToggleDefault;
    private ToggleDefault rotationToggleDefault;
    private volatile boolean undoAvailable = true;
    private volatile Map<String, Float> cachedValues = Map.of();
    private final AtomicBoolean newDataPending = new AtomicBoolean();


    private volatile HidServices    hidServices;
    private volatile HidDevice      activeDevice;
    private volatile ControllerDriver activeDriver;

    /**
     * @param mappingStore  shared mapping/preference store
     * @param executor      action dispatcher
     * @param drivers       ordered list of all known drivers; the first
     *                      matching (or preferred) driver wins during scan
     */
    public ControllerPoller(MappingStore mappingStore, InputActionExecutor executor,
                             List<ControllerDriver> drivers) {
        this.mappingStore = mappingStore;
        this.executor     = executor;
        this.drivers      = List.copyOf(drivers);
        running.addListener((obs, oldVal, newVal) -> runningVolatile = newVal);
        mappingStore.mappings().addListener((ListChangeListener<ControllerMapping>) change ->
                updateNavigationToggleDefaults(false));
    }

    // ── Lifecycle ─────────────────────────────────────────────────────────────

    public void start() {
        refreshControllers(false);
        new AnimationTimer() {
            @Override public void handle(long now) { pollSafely(); }
        }.start();
    }

    public void refreshControllers() {
        refreshControllers(true);
    }

    private void refreshControllers(boolean forceReconnect) {
        try {
            var services = getHidServices();
            services.scan();

            HidDevice selected       = null;
            ControllerDriver selectedDriver = null;
            int total = 0;

            for (var device : services.getAttachedHidDevices()) {
                total++;
                for (var driver : drivers) {
                    if (driver.matches(device)) {
                        if (selected == null || driver.isPreferred(device)) {
                            selected       = device;
                            selectedDriver = driver;
                        }
                        break;
                    }
                }
            }

            activateDevice(selected, selectedDriver, forceReconnect);
            selected = activeDevice;
            selectedDriver = activeDriver;
            updateInputs(selected, selectedDriver);

            var name = selected == null ? "No controller detected"
                    : java.util.Objects.toString(selected.getProduct(), "Controller");
            Platform.runLater(() -> deviceName.set(name));
            logger.info("HID refresh found {} device(s); active device is {}",
                    total, selected == null ? "none" : selected.getProduct());
        } catch (Throwable t) {
            activateDevice(null, null, false);
            updateInputs(null, null);
            logger.warn("Unable to refresh HID controllers", t);
        }
    }

    // ── Device management ─────────────────────────────────────────────────────

    private synchronized HidServices getHidServices() {
        if (hidServices != null) return hidServices;
        var manualScanTest = ControllerPoller.class.getResource("manual-scan-test") != null;
        var spec = createHidServicesSpecification(manualScanTest);
        if (manualScanTest) {
            logger.info("Experimental build: automatic HID scanning disabled; use Refresh to detect controllers");
            diagnostics.event("experimental build: automatic HID scanning disabled");
        }
        var services = manualScanTest ? new HidServices(spec) : HidManager.getHidServices(spec);
        services.addHidServicesListener(new HidServicesListener() {
            @Override
            public void hidDeviceAttached(HidServicesEvent event) {
                var device = event.getHidDevice();
                if (device != null && drivers.stream().anyMatch(driver -> driver.matches(device))) {
                    diagnostics.event("matching device attached");
                    Platform.runLater(() -> {
                        if (activeDevice == null) refreshControllers(false);
                    });
                }
            }

            @Override
            public void hidDeviceDetached(HidServicesEvent event) {
                var current = activeDevice;
                if (current != null && current.equals(event.getHidDevice())) {
                    diagnostics.event("active device detached");
                    Platform.runLater(() -> {
                        if (activeDevice != current) return;
                        activateDevice(null, null, false);
                        refreshControllers(false);
                    });
                }
            }

            @Override
            public void hidFailure(HidServicesEvent event) {
                diagnostics.event("HID service reported a failure");
                logger.warn("HID service reported a failure");
            }

            @Override
            public void hidDataReceived(HidServicesEvent event) {}
        });
        services.start();
        hidServices = services;
        return services;
    }

    static HidServicesSpecification createHidServicesSpecification(boolean manualScanTest) {
        var spec = new HidServicesSpecification();
        spec.setAutoStart(false);
        spec.setAutoShutdown(true);
        spec.setAutoDataRead(false);
        if (manualScanTest) spec.setScanMode(ScanMode.NO_SCAN);
        return spec;
    }

    void activateDevice(HidDevice selected, ControllerDriver driver, boolean forceReconnect) {
        HidDevice deviceToStart = null;
        synchronized (deviceLock) {
            var current = activeDevice;
            if (!forceReconnect && current != null && current.equals(selected) && activeDriver == driver)
                return;
            diagnostics.event("activating device; forced=" + forceReconnect + ", selected=" + (selected != null));
            if (current != null)
                current.close();

            if (activeDriver != null)
                activeDriver.reset();

            activeDevice  = selected;
            activeDriver  = driver;
            lastValues.clear();
            lastContinuousNanos.clear();
            holdStartNanos.clear();
            holdFired.clear();
            rumbleFired.clear();
            cachedValues = Map.of();
            inputActivity.clear();
            recentInputs.clear();

            newDataPending.set(false);
            inputFrozen  = false;

            executor.releaseAllHeldInputs();

            if (selected != null && !selected.isOpen()) {
                var opened = selected.open();
                diagnostics.event("device open result=" + opened);
                logger.info("Opening HID device {} returned {} ({})",
                        selected.getProduct(), opened, selected.getLastErrorMessage());
                if (opened) deviceToStart = selected;
                else {
                    activeDevice = null;
                    activeDriver = null;
                }
            }
            updateNavigationToggleDefaults(true);
        }
        if (deviceToStart != null) {
            describeDiagnosticDevice(deviceToStart, driver);
            startHidPoller(deviceToStart, driver);
        }
    }

    private void startHidPoller(HidDevice device, ControllerDriver driver) {
        var thread = new Thread(() -> {
            var buffer = new byte[128];
            int consecutiveErrors = 0;
            long totalReports = 0;
            long totalTimeouts = 0;
            logger.debug("HID poller thread started for {}", device.getProduct());
            diagnostics.event("reader started");
            while (device == activeDevice) {
                try {
                    int bytesRead;
                    diagnostics.beginRead(System.nanoTime());
                    try {
                        bytesRead = device.read(buffer, 500);
                    } finally {
                        diagnostics.endRead();
                    }
                    if (device != activeDevice) {
                        logger.debug("HID poller exiting: activeDevice changed (reports={}, timeouts={})",
                                totalReports, totalTimeouts);
                        break;
                    }

                    if (bytesRead > 0) {
                        if (consecutiveErrors > 0) diagnostics.event("reader recovered after " + consecutiveErrors + " error(s)");
                        consecutiveErrors = 0;
                        totalReports++;
                        if (totalReports % 200 == 0)
                            logger.debug("HID poller alive: {} reports, {} timeouts, reportId=0x{} len={}",
                                    totalReports, totalTimeouts,
                                    String.format("%02X", buffer[0] & 0xff), bytesRead);
                        synchronized (deviceLock) {
                            if (device != activeDevice) break;
                            var parsed = driver.parseReport(buffer, bytesRead);
                            var now = System.nanoTime();
                            diagnostics.report(buffer, bytesRead, !parsed.isEmpty(),
                                    driver instanceof SpaceMouseDriver, now);
                            if (parsed.isEmpty()) continue;
                            inputActivity.record(driver.inputs(), driver.currentValues(parsed, now), now);
                            cachedValues = parsed;
                            newDataPending.set(true);
                        }
                    } else if (bytesRead == 0) {
                        if (consecutiveErrors > 0) diagnostics.event("reader returned to timeouts after " + consecutiveErrors + " error(s)");
                        consecutiveErrors = 0;
                        totalTimeouts++;
                        diagnostics.timeout(System.nanoTime());
                        if (totalTimeouts % 20 == 0)
                            logger.debug("HID poller idle: {} timeouts so far (reports={})",
                                    totalTimeouts, totalReports);
                    } else {
                        consecutiveErrors++;
                        diagnostics.error(System.nanoTime());
                        diagnostics.event("read result=" + bytesRead + ", consecutiveErrors=" + consecutiveErrors);
                        if (consecutiveErrors == 1) clearFailedInput(device, driver);
                        logger.warn("HID read returned {} for {} (consecutive errors: {}, reports={}, timeouts={})",
                                bytesRead, device.getProduct(), consecutiveErrors, totalReports, totalTimeouts);
                        if (consecutiveErrors >= 3) break;
                        var backoffMs = 100L * consecutiveErrors;
                        try { Thread.sleep(backoffMs); } catch (InterruptedException ie) {
                            Thread.currentThread().interrupt();
                            break;
                        }
                    }
                } catch (Exception e) {
                    consecutiveErrors++;
                    diagnostics.error(System.nanoTime());
                    diagnostics.event("reader exception=" + e.getClass().getName() + ", consecutiveErrors=" + consecutiveErrors);
                    logger.warn("Exception reading from HID device {} (consecutive errors: {}, reports={}, timeouts={})",
                            device.getProduct(), consecutiveErrors, totalReports, totalTimeouts, e);
                    if (consecutiveErrors == 1) clearFailedInput(device, driver);
                    if (consecutiveErrors >= 3) break;
                    try { Thread.sleep(100); } catch (InterruptedException ie) {
                        Thread.currentThread().interrupt();
                        break;
                    }
                }
            }
            logger.debug("HID poller thread exiting for {} (reports={}, timeouts={}, consecutiveErrors={})",
                    device.getProduct(), totalReports, totalTimeouts, consecutiveErrors);
            diagnostics.event("reader exited; reports=" + totalReports + ", timeouts=" + totalTimeouts
                    + ", consecutiveErrors=" + consecutiveErrors);

            if (device == activeDevice) {
                diagnostics.event("scheduling device recovery");
                logger.info("HID poller exited for {}, scheduling rescan", device.getProduct());
                cachedValues = Map.of();
                inputActivity.clear();
                newDataPending.set(true);
                var rescanner = new Thread(() -> {
                    try { Thread.sleep(1500); } catch (InterruptedException ie) {
                        Thread.currentThread().interrupt();
                        return;
                    }
                    if (device == activeDevice) {
                        diagnostics.event("attempting device recovery");
                        logger.info("Attempting to recover {}", device.getProduct());
                        Platform.runLater(() -> {
                            if (device != activeDevice) return;
                            activateDevice(null, null, false);
                            refreshControllers(false);
                        });
                    }
                }, "controller-hid-rescan");
                rescanner.setDaemon(true);
                rescanner.start();
            }
        }, "controller-hid-poller");
        thread.setDaemon(true);
        thread.start();
    }

    private void clearFailedInput(HidDevice device, ControllerDriver driver) {
        synchronized (deviceLock) {
            if (device != activeDevice) return;
            cachedValues = Map.of();
            driver.reset();
            inputActivity.clear();
        }
        Platform.runLater(() -> {
            if (device != activeDevice) return;
            executor.releaseAllHeldInputs();
            lastValues.clear();
            lastContinuousNanos.clear();
            holdStartNanos.clear();
            holdFired.clear();
            rumbleFired.clear();
        });
    }

    private void updateInputs(HidDevice device, ControllerDriver driver) {
        var discovered = FXCollections.<ControllerInput>observableArrayList();
        if (device != null && driver != null)
            discovered.addAll(driver.inputs());
        Platform.runLater(() -> {
            inputs.setAll(discovered);
            for (var input : discovered)
                mappingStore.ensureInput(input.id(), input.displayName());
        });
    }

    // ── Poll loop ─────────────────────────────────────────────────────────────

    private long lastPollNanos = 0;

    private void pollSafely() {
        try {
            if (diagnostics.isEnabled()) diagnostics.tick(System.nanoTime());
            var active = inputActivity.recent(System.nanoTime());
            recentInputs.removeIf(id -> !active.contains(id));
            recentInputs.addAll(active);
            if (!runningVolatile) return;
            poll();
        } catch (Exception e) {
            logger.warn("Error while polling HID controller", e);
        }
    }

    private void poll() {
        var driver = activeDriver;
        if (driver == null) return;

        var now = System.nanoTime();
        var cached = cachedValues;
        var values = driver.currentValues(cached, now);
        if (diagnostics.isEnabled() && driver instanceof SpaceMouseDriver) {
            diagnostics.stale(
                    neutralized(cached, values, "spacemouse.tx", "spacemouse.ty", "spacemouse.tz"),
                    neutralized(cached, values, "spacemouse.pitch", "spacemouse.roll", "spacemouse.yaw"));
        }
        if (values.isEmpty()) return;

        // If the FX thread is running behind (e.g. saturated by annotation
        // updates), the AnimationTimer fires late. Skip analog dispatch if
        // more than 100ms has elapsed since the last poll — the cached values
        // are too stale to act on and dispatching them would cause a lurch.
        // Button events are still processed regardless of elapsed time.
        var elapsedMs = (now - lastPollNanos) / 1_000_000L;
        var analogStale = lastPollNanos != 0 && elapsedMs > 100;
        lastPollNanos = now;

        var newData = newDataPending.getAndSet(false);
        processValues(driver, values, analogStale, newData);
    }

    void processValues(ControllerDriver driver, Map<String, Float> values, boolean analogStale, boolean newData) {
        double pointerX = 0, pointerY = 0;       var hasPointer   = false;
        double panX = 0, panY = 0;               var hasPan       = false;
        double touchPanX = 0, touchPanY = 0;     var hasTouchPan  = false;
        double spaceZoom = 0;                     var hasSpaceZoom = false;
        double spaceRotation = 0;                 var hasSpaceRotation = false;

        for (var entry : values.entrySet()) {
            var inputId = entry.getKey();
            var value   = entry.getValue();

            var mapping = mappingStore.getMapping(inputId);
            if (mapping == null || mapping.actionType() == ControllerMapping.ActionType.NONE)
                continue;

            var type = mapping.actionType();

            // TOGGLE_INPUT is handled before the frozen check so the user
            // can always unfreeze the controller.
            if (type == ControllerMapping.ActionType.CONTROLLER_TOGGLE_INPUT) {
                if (newData) {
                    var last = lastValues.getOrDefault(inputId, 0f);
                    lastValues.put(inputId, value);
                    handleFreezeToggle(inputId, value, last);
                }
                continue;
            }
            if (inputFrozen) continue;

            var touchpadSwipe = driver.isTouchpadSwipe(inputId);

            // Accumulate aggregate-axis actions before dispatching.
            if (type == ControllerMapping.ActionType.MOUSE_MOVE_X)                  { if (!analogStale) { pointerX  += value; hasPointer   = true; } continue; }
            if (type == ControllerMapping.ActionType.MOUSE_MOVE_Y)                  { if (!analogStale) { pointerY  += value; hasPointer   = true; } continue; }
            if (type == ControllerMapping.ActionType.QUPATH_PAN_X && touchpadSwipe) { if (!analogStale) { touchPanX += value; hasTouchPan  = true; } continue; }
            if (type == ControllerMapping.ActionType.QUPATH_PAN_Y && touchpadSwipe) { if (!analogStale) { touchPanY += value; hasTouchPan  = true; } continue; }
            if (type == ControllerMapping.ActionType.QUPATH_PAN_X)                  { if (!analogStale) { panX      += value; hasPan       = true; } continue; }
            if (type == ControllerMapping.ActionType.QUPATH_PAN_Y)                  { if (!analogStale) { panY      += value; hasPan       = true; } continue; }
            // Signed analog zoom: positive = zoom in, negative = zoom out.
            if (type == ControllerMapping.ActionType.SPACEMOUSE_ZOOM)               { if (!analogStale) { spaceZoom += value; hasSpaceZoom = true; } continue; }
            if (type == ControllerMapping.ActionType.SPACEMOUSE_ROTATE)             { if (!analogStale) { spaceRotation += value; hasSpaceRotation = true; } continue; }

            var lastValue = lastValues.getOrDefault(inputId, 0f);
            lastValues.put(inputId, value);

            if (type == ControllerMapping.ActionType.CONTROLLER_TOGGLE_PAN_SPEED) {
                if (newData) handleFinePanToggle(inputId, value, lastValue);
                continue;
            }
            if (type == ControllerMapping.ActionType.SPACEMOUSE_TOGGLE_ZOOM
                    || type == ControllerMapping.ActionType.SPACEMOUSE_TOGGLE_ROTATE) {
                if (newData && value >= BUTTON_THRESHOLD && lastValue < BUTTON_THRESHOLD) {
                    if (type == ControllerMapping.ActionType.SPACEMOUSE_TOGGLE_ZOOM) {
                        spaceZoomEnabled = !spaceZoomEnabled;
                        logger.info("SpaceMouse zoom {}", spaceZoomEnabled ? "enabled" : "disabled");
                    } else {
                        spaceRotationEnabled = !spaceRotationEnabled;
                        logger.info("SpaceMouse rotation {}", spaceRotationEnabled ? "enabled" : "disabled");
                    }
                }
                continue;
            }
            if (isAnalog(driver, inputId)) {
                if (newData) handleAnalog(mapping, value);
                continue;
            }
            handleButton(inputId, mapping, value, lastValue, driver);
        }

        if (hasPointer) {
            if (executor.isClassificationWheelOpen())
                executor.snapClassificationWheel(pointerX, pointerY);
            else
                executor.movePointer(pointerX, pointerY);
        }
        if (hasPan)       executor.panViewer(panX, panY);
        if (hasTouchPan)  executor.panTouchpad(touchPanX, touchPanY);
        if (spaceZoomEnabled && hasSpaceZoom && Math.abs(spaceZoom) > 0.001)
            executor.zoomContinuous(spaceZoom);
        if (spaceRotationEnabled && hasSpaceRotation && Math.abs(spaceRotation) > 0.001)
            executor.rotateContinuous(spaceRotation);
    }

    // ── Button/analog handlers ────────────────────────────────────────────────

    private record ToggleDefault(String inputId, boolean enabled) {}

    private void updateNavigationToggleDefaults(boolean reset) {
        var speed = findToggleDefault(ControllerMapping.ActionType.CONTROLLER_TOGGLE_PAN_SPEED);
        var zoom = findToggleDefault(ControllerMapping.ActionType.SPACEMOUSE_TOGGLE_ZOOM);
        var rotation = findToggleDefault(ControllerMapping.ActionType.SPACEMOUSE_TOGGLE_ROTATE);
        if (reset || !Objects.equals(speedToggleDefault, speed)) {
            setFinePanMode(speed != null && speed.enabled());
            speedToggleDefault = speed;
        }
        if (reset || !Objects.equals(zoomToggleDefault, zoom)) {
            spaceZoomEnabled = zoom == null || zoom.enabled();
            zoomToggleDefault = zoom;
        }
        if (reset || !Objects.equals(rotationToggleDefault, rotation)) {
            spaceRotationEnabled = rotation == null || rotation.enabled();
            rotationToggleDefault = rotation;
        }
    }

    private ToggleDefault findToggleDefault(ControllerMapping.ActionType action) {
        var driver = activeDriver;
        if (driver == null) return null;
        for (var input : driver.inputs()) {
            var mapping = mappingStore.getMapping(input.id());
            if (mapping == null || mapping.actionType() != action) continue;
            var value = mapping.actionValue();
            if (action == ControllerMapping.ActionType.CONTROLLER_TOGGLE_PAN_SPEED) {
                if (value.isBlank() || ControllerMapping.SPEED_DEFAULT_FAST.equals(value))
                    return new ToggleDefault(input.id(), false);
                if (ControllerMapping.SPEED_DEFAULT_PRECISE.equals(value))
                    return new ToggleDefault(input.id(), true);
                logger.warn("Unknown speed default '{}' for {}; using Default fast", value, input.id());
                return new ToggleDefault(input.id(), false);
            }
            if (value.isBlank() || ControllerMapping.TOGGLE_DEFAULT_ON.equals(value))
                return new ToggleDefault(input.id(), true);
            if (ControllerMapping.TOGGLE_DEFAULT_OFF.equals(value))
                return new ToggleDefault(input.id(), false);
            logger.warn("Unknown default '{}' for {}; using Default on", value, input.id());
            return new ToggleDefault(input.id(), true);
        }
        return null;
    }

    private boolean isAnalog(ControllerDriver driver, String inputId) {
        return driver.inputs().stream().anyMatch(input -> input.id().equals(inputId) && input.analog());
    }

    private void handleAnalog(ControllerMapping mapping, float value) {
        if (Math.abs(value) < 0.001f) return;
        executor.execute(mapping, value);
    }

    private void handleButton(String inputId, ControllerMapping mapping,
                               float value, float lastValue, ControllerDriver driver) {
        var pressed    = value     >= BUTTON_THRESHOLD;
        var wasPressed = lastValue >= BUTTON_THRESHOLD;

        if (mapping.actionType() == ControllerMapping.ActionType.QUPATH_UNDO) {
            handleDelayedUndo(inputId, mapping, pressed);
            return;
        }
        if (driver.isTriggerRepeat(inputId) && isTriggerRepeatAction(mapping)) {
            handleRepeatingButton(inputId, mapping, pressed, wasPressed, TRIGGER_REPEAT_INTERVAL_NANOS);
            return;
        }
        if (isContinuous(mapping)) {
            if (pressed && shouldFireContinuous(inputId))
                executor.execute(mapping, 1f);
            return;
        }
        if (pressed && !wasPressed) {
            executor.execute(mapping, 1f);
        } else if (!pressed && wasPressed) {
            executor.release(mapping);
        }
    }

    private void handleRepeatingButton(String inputId, ControllerMapping mapping,
                                        boolean pressed, boolean wasPressed, long interval) {
        if (!pressed) {
            lastContinuousNanos.remove(inputId);
            if (wasPressed) executor.release(mapping);
            return;
        }
        var now = System.nanoTime();
        if (!wasPressed) {
            lastContinuousNanos.put(inputId, now);
            executor.execute(mapping, 1f);
        } else if (shouldFireContinuous(inputId, interval)) {
            executor.execute(mapping, 1f);
        }
    }

    private void handleDelayedUndo(String inputId, ControllerMapping mapping, boolean pressed) {
        if (!pressed) {
            if (holdStartNanos.containsKey(inputId) && !holdFired.contains(inputId)) {
                executor.execute(new ControllerMapping(inputId, mapping.inputName(),
                        ControllerMapping.ActionType.QUPATH_CLOSE_DIALOG, ""), 1f);
            }
            holdStartNanos.remove(inputId);
            holdFired.remove(inputId);
            if (rumbleFired.remove(inputId)) setRumble(0, 0);
            return;
        }
        var now   = System.nanoTime();
        var start = holdStartNanos.computeIfAbsent(inputId, ignored -> now);
        var elapsed = now - start;

        if (elapsed >= UNDO_RUMBLE_DELAY_NANOS && !rumbleFired.contains(inputId) && undoAvailable) {
            rumbleFired.add(inputId);
            setRumble(0, 20);
        }
        if (!holdFired.contains(inputId) && elapsed >= UNDO_HOLD_NANOS) {
            holdFired.add(inputId);
            setRumble(0, 0);
            executor.execute(mapping, 1f);
        }
    }

    private void handleFreezeToggle(String inputId, float value, float lastValue) {
        if (value < BUTTON_THRESHOLD || lastValue >= BUTTON_THRESHOLD) return;
        inputFrozen = !inputFrozen;
        if (inputFrozen) {
            executor.releaseAllHeldInputs();
            setFinePanMode(false);
        }
        lastContinuousNanos.clear();
        logger.info("Controller input {}", inputFrozen ? "frozen" : "active");
    }

    private void handleFinePanToggle(String inputId, float value, float lastValue) {
        if (value < BUTTON_THRESHOLD || lastValue >= BUTTON_THRESHOLD) return;
        setFinePanMode(!finePanMode);
        logger.info("Precise navigation {}", finePanMode ? "enabled" : "disabled");
    }

    private void setFinePanMode(boolean precise) {
        finePanMode = precise;
        executor.setPreciseNavigation(precise);
        setMicMuteLed(precise);
    }

    private boolean isContinuous(ControllerMapping mapping) {
        return mapping.actionType() == ControllerMapping.ActionType.MOUSE_WHEEL
                || mapping.actionType() == ControllerMapping.ActionType.QUPATH_ZOOM_IN
                || mapping.actionType() == ControllerMapping.ActionType.QUPATH_ZOOM_OUT;
    }

    private boolean isTriggerRepeatAction(ControllerMapping mapping) {
        return mapping.actionType() == ControllerMapping.ActionType.KEY
                || mapping.actionType() == ControllerMapping.ActionType.QUPATH_TOOL_NEXT
                || mapping.actionType() == ControllerMapping.ActionType.QUPATH_TOOL_PREVIOUS;
    }

    private boolean shouldFireContinuous(String inputId) {
        return shouldFireContinuous(inputId, CONTINUOUS_INTERVAL_NANOS);
    }

    private boolean shouldFireContinuous(String inputId, long intervalNanos) {
        var now      = System.nanoTime();
        var previous = lastContinuousNanos.getOrDefault(inputId, 0L);
        if (now - previous < intervalNanos) return false;
        lastContinuousNanos.put(inputId, now);
        return true;
    }

    // ── Public API ────────────────────────────────────────────────────────────

    private static boolean neutralized(Map<String, Float> cached, Map<String, Float> values, String... ids) {
        for (var id : ids) {
            if (Math.abs(cached.getOrDefault(id, 0f)) > 0.001f
                    && Math.abs(values.getOrDefault(id, 0f)) <= 0.001f) return true;
        }
        return false;
    }

    public void setHidDiagnosticsEnabled(boolean enabled) {
        diagnostics.setEnabled(enabled, System.nanoTime());
        if (enabled) {
            if (ControllerPoller.class.getResource("manual-scan-test") != null)
                diagnostics.event("experimental build: automatic HID scanning disabled");
            describeDiagnosticDevice(activeDevice, activeDriver);
        }
    }

    private void describeDiagnosticDevice(HidDevice device, ControllerDriver driver) {
        if (device == null || driver == null) {
            diagnostics.event("no active device");
            return;
        }
        diagnostics.event(String.format("device driver=%s vid=0x%04X pid=0x%04X usagePage=0x%04X usage=0x%04X interface=%d",
                driver.getClass().getSimpleName(), device.getVendorId(), device.getProductId(),
                device.getUsagePage(), device.getUsage(), device.getInterfaceNumber()));
    }

    public ObservableList<ControllerInput> inputs() { return inputs; }
    public ObservableSet<String> recentInputs() { return readOnlyRecentInputs; }
    public StringProperty deviceNameProperty()      { return deviceName; }
    public MappingStore mappingStore()              { return mappingStore; }
    public BooleanProperty runningProperty()        { return running; }
    public void setUndoAvailable(boolean available) { undoAvailable = available; }

    public boolean setLightbarColor(int r, int g, int b) {
        synchronized (deviceLock) { return activeDriver != null && activeDriver.setLightbarColor(activeDevice, r, g, b); }
    }
    public boolean setMicMuteLed(boolean muted) {
        synchronized (deviceLock) { return activeDriver != null && activeDriver.setMicMuteLed(activeDevice, muted); }
    }
    public boolean setRumble(int left, int right) {
        synchronized (deviceLock) { return activeDriver != null && activeDriver.setRumble(activeDevice, left, right); }
    }
    public boolean setPlayerLeds(int player) {
        synchronized (deviceLock) { return activeDriver != null && activeDriver.setPlayerLeds(activeDevice, player); }
    }
}
