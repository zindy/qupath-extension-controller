package qupath.ext.controller.input;

import javafx.animation.AnimationTimer;
import javafx.application.Platform;
import javafx.beans.property.BooleanProperty;
import javafx.beans.property.SimpleBooleanProperty;
import javafx.beans.property.SimpleStringProperty;
import javafx.beans.property.StringProperty;
import javafx.collections.FXCollections;
import javafx.collections.ObservableList;
import org.hid4java.HidDevice;
import org.hid4java.HidManager;
import org.hid4java.HidServices;
import org.hid4java.HidServicesSpecification;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import qupath.ext.controller.mapping.ControllerMapping;
import qupath.ext.controller.mapping.MappingStore;

import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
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
    }

    // ── Lifecycle ─────────────────────────────────────────────────────────────

    public void start() {
        refreshControllers();
        new AnimationTimer() {
            @Override public void handle(long now) { pollSafely(); }
        }.start();
    }

    public void refreshControllers() {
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

            activateDevice(selected, selectedDriver);
            updateInputs(selected, selectedDriver);

            var name = selected == null ? "No controller detected" : selected.getProduct();
            Platform.runLater(() -> deviceName.set(name));
            logger.info("HID refresh found {} device(s); active device is {}",
                    total, selected == null ? "none" : selected.getProduct());
        } catch (Throwable t) {
            activateDevice(null, null);
            updateInputs(null, null);
            logger.warn("Unable to refresh HID controllers", t);
        }
    }

    // ── Device management ─────────────────────────────────────────────────────

    private synchronized HidServices getHidServices() {
        if (hidServices != null) return hidServices;
        var spec = new HidServicesSpecification();
        spec.setAutoStart(false);
        spec.setAutoShutdown(true);
        spec.setAutoDataRead(false);
        var services = HidManager.getHidServices(spec);
        services.start();
        hidServices = services;
        return services;
    }

    private void activateDevice(HidDevice selected, ControllerDriver driver) {
        HidDevice deviceToStart = null;
        synchronized (deviceLock) {
            var current = activeDevice;
            if (current != null && current != selected)
                current.close();

            if (activeDriver != null)
                activeDriver.reset();

            activeDevice  = selected;
            activeDriver  = driver;
            lastValues.clear();
            lastContinuousNanos.clear();
            cachedValues = Map.of();

            newDataPending.set(false);
            inputFrozen  = false;
            finePanMode  = false;

            if (selected == null)
                executor.releaseAllHeldKeys();

            if (selected != null && !selected.isOpen()) {
                var opened = selected.open();
                logger.info("Opening HID device {} returned {} ({})",
                        selected.getProduct(), opened, selected.getLastErrorMessage());
                if (opened) deviceToStart = selected;
                else        activeDevice  = null;
            }
        }
        if (deviceToStart != null)
            startHidPoller(deviceToStart, driver);
    }

    private void startHidPoller(HidDevice device, ControllerDriver driver) {
        var thread = new Thread(() -> {
            var buffer = new byte[128];
            int consecutiveErrors = 0;
            long totalReports = 0;
            long totalTimeouts = 0;
            logger.debug("HID poller thread started for {}", device.getProduct());
            while (device == activeDevice) {
                try {
                    var bytesRead = device.read(buffer, 500);
                    if (device != activeDevice) {
                        logger.debug("HID poller exiting: activeDevice changed (reports={}, timeouts={})",
                                totalReports, totalTimeouts);
                        break;
                    }

                    if (bytesRead > 0) {
                        consecutiveErrors = 0;
                        totalReports++;
                        if (totalReports % 200 == 0)
                            logger.debug("HID poller alive: {} reports, {} timeouts, reportId=0x{} len={}",
                                    totalReports, totalTimeouts,
                                    String.format("%02X", buffer[0] & 0xff), bytesRead);
                        var parsed = driver.parseReport(buffer, bytesRead);
                        if (parsed.isEmpty()) continue;
                        cachedValues = parsed;
                        newDataPending.set(true);
                    } else if (bytesRead == 0) {
                        consecutiveErrors = 0;
                        totalTimeouts++;
                        if (totalTimeouts % 20 == 0)
                            logger.debug("HID poller idle: {} timeouts so far (reports={})",
                                    totalTimeouts, totalReports);
                        if (!cachedValues.isEmpty()) {
                            cachedValues = Map.of();
                            newDataPending.set(true);
                        }
                    } else {
                        // bytesRead < 0: transient USB error (bandwidth contention,
                        // interrupt storm, brief wireless dropout, etc.).
                        // Do NOT close and reopen the device — the Universal Receiver
                        // needs the same file handle to resume after a transient error.
                        // Reopening leaves it in a state where it sends one report
                        // then goes silent forever.
                        // Just wait and retry on the same handle indefinitely.
                        // The loop exit condition (device != activeDevice) handles
                        // legitimate device removal.
                        consecutiveErrors++;
                        logger.debug("HID read returned {} for {} (consecutive errors: {}, reports={}, timeouts={})",
                                bytesRead, device.getProduct(), consecutiveErrors, totalReports, totalTimeouts);
                        var backoffMs = Math.min(2000, 100 * consecutiveErrors);
                        try { Thread.sleep(backoffMs); } catch (InterruptedException ie) {
                            Thread.currentThread().interrupt();
                            break;
                        }
                    }
                } catch (Exception e) {
                    consecutiveErrors++;
                    logger.warn("Exception reading from HID device {} (consecutive errors: {}, reports={}, timeouts={})",
                            device.getProduct(), consecutiveErrors, totalReports, totalTimeouts, e);
                    if (consecutiveErrors >= 3) break;
                    try { Thread.sleep(100); } catch (InterruptedException ie) {
                        Thread.currentThread().interrupt();
                        break;
                    }
                }
            }
            logger.debug("HID poller thread exiting for {} (reports={}, timeouts={}, consecutiveErrors={})",
                    device.getProduct(), totalReports, totalTimeouts, consecutiveErrors);

            if (device == activeDevice) {
                logger.info("HID poller exited for {}, scheduling rescan", device.getProduct());
                cachedValues = Map.of();
                newDataPending.set(true);
                var rescanner = new Thread(() -> {
                    try { Thread.sleep(1500); } catch (InterruptedException ie) {
                        Thread.currentThread().interrupt();
                        return;
                    }
                    if (device == activeDevice) {
                        logger.info("Attempting to recover {}", device.getProduct());
                        refreshControllers();
                    }
                }, "controller-hid-rescan");
                rescanner.setDaemon(true);
                rescanner.start();
            }
        }, "controller-hid-poller");
        thread.setDaemon(true);
        thread.start();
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
            if (!runningVolatile) return;
            poll();
        } catch (Exception e) {
            logger.warn("Error while polling HID controller", e);
        }
    }

    private void poll() {
        var driver = activeDriver;
        if (driver == null) return;

        var values = cachedValues;
        if (values.isEmpty()) return;

        // If the FX thread is running behind (e.g. saturated by annotation
        // updates), the AnimationTimer fires late. Skip analog dispatch if
        // more than 100ms has elapsed since the last poll — the cached values
        // are too stale to act on and dispatching them would cause a lurch.
        // Button events are still processed regardless of elapsed time.
        var now = System.nanoTime();
        var elapsedMs = (now - lastPollNanos) / 1_000_000L;
        var analogStale = lastPollNanos != 0 && elapsedMs > 100;
        lastPollNanos = now;

        var newData = newDataPending.getAndSet(false);

        double pointerX = 0, pointerY = 0;       var hasPointer   = false;
        double panX = 0, panY = 0;               var hasPan       = false;
        double touchPanX = 0, touchPanY = 0;     var hasTouchPan  = false;
        double spaceZoom = 0;                     var hasSpaceZoom = false;

        for (var entry : values.entrySet()) {
            var inputId = entry.getKey();
            var value   = entry.getValue();

            var mapping = mappingStore.getMapping(inputId);
            if (mapping == null || mapping.actionType() == ControllerMapping.ActionType.NONE)
                mapping = driver.builtInMapping(inputId);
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

            var lastValue = lastValues.getOrDefault(inputId, 0f);
            lastValues.put(inputId, value);

            if (type == ControllerMapping.ActionType.CONTROLLER_TOGGLE_PAN_SPEED) {
                if (newData) handleFinePanToggle(inputId, value, lastValue);
                continue;
            }
            if (isAnalog(inputId)) {
                if (newData) handleAnalog(mapping, value);
                continue;
            }
            handleButton(inputId, mapping, value, lastValue, driver);
        }

        var panScale = finePanMode ? 0.2 : 1.0;
        if (hasPointer)   executor.movePointer(pointerX, pointerY);
        if (hasPan)       executor.panViewer(panX * panScale, panY * panScale);
        if (hasTouchPan)  executor.panTouchpad(touchPanX * panScale, touchPanY * panScale);
        if (hasSpaceZoom && Math.abs(spaceZoom) > 0.001)
            executor.zoomContinuous(spaceZoom);
    }

    // ── Button/analog handlers ────────────────────────────────────────────────

    private boolean isAnalog(String inputId) {
        return inputId.endsWith("_x") || inputId.endsWith("_y") || inputId.endsWith("_axis");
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
            executor.releaseAllHeldKeys();
            finePanMode = false;
            setMicMuteLed(false);
        }
        lastContinuousNanos.clear();
        logger.info("Controller input {}", inputFrozen ? "frozen" : "active");
    }

    private void handleFinePanToggle(String inputId, float value, float lastValue) {
        if (value < BUTTON_THRESHOLD || lastValue >= BUTTON_THRESHOLD) return;
        finePanMode = !finePanMode;
        setMicMuteLed(finePanMode);
        logger.info("Fine pan mode {}", finePanMode ? "enabled" : "disabled");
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

    public ObservableList<ControllerInput> inputs() { return inputs; }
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
