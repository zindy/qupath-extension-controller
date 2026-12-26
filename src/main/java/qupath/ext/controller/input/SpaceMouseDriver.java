package qupath.ext.controller.input;

import qupath.ext.controller.mapping.ControllerMapping;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.function.LongSupplier;
import java.util.stream.IntStream;
import java.util.stream.Stream;

/**
 * Driver for 3Dconnexion SpaceMouse family (USB and wireless receiver).
 * <p>
 * The SpaceMouse uses separate HID report IDs:
 * <ul>
 *   <li><b>0x01</b> — translation, sometimes followed by rotation.</li>
 *   <li><b>0x02</b> — rotation when sent separately.</li>
 *   <li><b>0x03</b> — button bitmask across up to 32 buttons.</li>
 * </ul>
 * <p>
 * All six motion axes are exposed as analog inputs in the range {@code [-1, 1]}
 * after dead-zone compensation and clamping.  By default, only the axes most
 * useful for whole-slide navigation are mapped:
 * <ul>
 *   <li>X → {@code QUPATH_PAN_X}</li>
 *   <li>Y → {@code QUPATH_PAN_Y}</li>
 *   <li>Z (push/pull) → zoom (continuous)</li>
 *   <li>Yaw → rotation (continuous, initially disabled)</li>
 * </ul>
 * Pitch and roll are exposed as inputs but default to {@code NONE}; users
 * can map them freely via the mapping UI.
 * <p>
 * The SpaceMouse has no lightbar, mic LED, rumble, or player-LED features, so
 * the {@link ControllerDriver} default no-ops are used for all feedback methods.
 */
public class SpaceMouseDriver implements ControllerDriver {

    // 3Dconnexion vendor ID (all SpaceMouse variants share this).
    private static final int THREEDCONNEXION_VID_LEGACY = 0x046d; // older USB devices
    private static final int THREEDCONNEXION_VID_RECEIVER = 0x256F; // Universal Receiver and newer devices

    // Known product IDs — extend as needed.
    private static final int SPACEMOUSE_COMPACT_ID     = 0xc635;
    private static final int SPACEMOUSE_PRO_ID         = 0xc631;
    private static final int SPACEMOUSE_ENTERPRISE_ID  = 0xc633;
    private static final int SPACEMOUSE_WIRELESS_ID    = 0xc62b; // wireless receiver
    private static final int SPACEMOUSE_PRO_WIRELESS   = 0xc632;

    private static final int HID_USAGE_PAGE_GENERIC    = 0x01;
    private static final int HID_USAGE_MULTI_AXIS      = 0x08;

    // Raw axis range from the device: signed 16-bit.
    private static final float AXIS_MAX   = 350f;  // practical maximum; clamp to ±1
    private static final float AXIS_DEAD  = 15f;   // dead-zone in raw units

    // Report IDs
    private static final int REPORT_MOTION  = 0x01;
    private static final int REPORT_ROTATION = 0x02;
    private static final int REPORT_BUTTONS = 0x03;
    private static final int BUTTON_COUNT = 32;
    private static final long MOTION_TIMEOUT_NANOS = TimeUnit.MILLISECONDS.toNanos(500);
    private final LongSupplier clock;
    private final Map<String, Float> currentValues = new LinkedHashMap<>();
    private long lastTranslationNanos;
    private long lastRotationNanos;
    private boolean hasTranslation;
    private boolean hasRotation;

    public SpaceMouseDriver() {
        this(System::nanoTime);
    }

    SpaceMouseDriver(LongSupplier clock) {
        this.clock = clock;
    }

    // ── Device matching ───────────────────────────────────────────────────────

    @Override
    public boolean matches(HidDevice device) {
        var vid = device.getVendorId();
        var is3dx = vid == THREEDCONNEXION_VID_LEGACY || vid == THREEDCONNEXION_VID_RECEIVER;
        if (!is3dx) return false;

        // Primary match: usage page + usage (works when the raw HID interface is visible).
        if (device.getUsagePage() == HID_USAGE_PAGE_GENERIC
                && device.getUsage() == HID_USAGE_MULTI_AXIS)
            return true;

        // Fallback: known PIDs for devices where the driver obscures the usage values.
        var pid = device.getProductId();
        return pid == SPACEMOUSE_COMPACT_ID
                || pid == SPACEMOUSE_PRO_ID
                || pid == SPACEMOUSE_ENTERPRISE_ID
                || pid == SPACEMOUSE_WIRELESS_ID
                || pid == SPACEMOUSE_PRO_WIRELESS
                || pid == 0xC652; // Universal Receiver
    }

    @Override
    public boolean isPreferred(HidDevice device) {
        // Prefer the multi-axis usage page over any secondary HID interface.
        // Both VIDs are valid; usage page is the tiebreaker.
        return device.getUsagePage() == HID_USAGE_PAGE_GENERIC
                && device.getUsage() == HID_USAGE_MULTI_AXIS;
    }

    @Override
    public synchronized void reset() {
        currentValues.clear();
        hasTranslation = false;
        hasRotation = false;
    }

    // ── Input declaration ─────────────────────────────────────────────────────

    private static final List<ControllerInput> INPUTS = Stream.concat(Stream.of(
            // 6-DOF motion axes
            new ControllerInput("spacemouse.tx",    "Translate X (left/right)",    true),
            new ControllerInput("spacemouse.ty",    "Translate Y (up/down)",       true),
            new ControllerInput("spacemouse.tz",    "Translate Z (push/pull)",     true),
            new ControllerInput("spacemouse.pitch", "Rotate pitch (tilt fwd/bck)", true),
            new ControllerInput("spacemouse.roll",  "Rotate roll (tilt left/rgt)", true),
            new ControllerInput("spacemouse.yaw",   "Rotate yaw (twist)",          true)),
            IntStream.rangeClosed(1, BUTTON_COUNT)
                    .mapToObj(i -> new ControllerInput("spacemouse.btn" + i, "Button " + i, false)))
            .toList();

    @Override
    public List<ControllerInput> inputs() { return INPUTS; }

    // ── Report parsing ────────────────────────────────────────────────────────

    @Override
    public synchronized Map<String, Float> parseReport(byte[] report, int length) {
        if (length < 1) return Map.of();

        var reportId = report[0] & 0xff;
        var values   = new LinkedHashMap<String, Float>();

        switch (reportId) {
            case 0x17 -> { return Map.of(); } // Wireless heartbeat - discard immediately
            case REPORT_MOTION -> {
                if (length < 7) return Map.of();
                var buf = ByteBuffer.wrap(report, 1, length - 1).order(ByteOrder.LITTLE_ENDIAN);
                values.put("spacemouse.tx",    axis(buf.getShort()));
                values.put("spacemouse.ty",    axis(buf.getShort()));
                values.put("spacemouse.tz",    axis(buf.getShort()));
                lastTranslationNanos = clock.getAsLong();
                hasTranslation = true;
                if (length >= 13) {
                    values.put("spacemouse.pitch", axis(buf.getShort()));
                    values.put("spacemouse.roll",  axis(buf.getShort()));
                    values.put("spacemouse.yaw",   axis(buf.getShort()));
                    lastRotationNanos = lastTranslationNanos;
                    hasRotation = true;
                }
            }
            case REPORT_ROTATION -> {
                if (length < 7) return Map.of();
                var buf = ByteBuffer.wrap(report, 1, 6).order(ByteOrder.LITTLE_ENDIAN);
                values.put("spacemouse.pitch", axis(buf.getShort()));
                values.put("spacemouse.roll", axis(buf.getShort()));
                values.put("spacemouse.yaw", axis(buf.getShort()));
                lastRotationNanos = clock.getAsLong();
                hasRotation = true;
            }
            case REPORT_BUTTONS -> {
                if (length < 2) return Map.of();
                // Up to 4 button bytes in bytes 1–4 (32 buttons).
                var available = Math.min(4, length - 1);
                int bitmask = 0;
                for (int i = 0; i < available; i++)
                    bitmask |= (report[1 + i] & 0xff) << (i * 8);

                for (int i = 0; i < BUTTON_COUNT; i++)
                    values.put("spacemouse.btn" + (i + 1),
                            (bitmask & (1 << i)) != 0 ? 1f : 0f);
            }
            default -> { return Map.of(); }
        }

        currentValues.putAll(values);
        return Map.copyOf(currentValues);
    }

    @Override
    public synchronized Map<String, Float> currentValues(Map<String, Float> values, long now) {
        var translationStale = !hasTranslation || now - lastTranslationNanos >= MOTION_TIMEOUT_NANOS;
        var rotationStale = !hasRotation || now - lastRotationNanos >= MOTION_TIMEOUT_NANOS;
        if (!translationStale && !rotationStale) return values;
        var result = new LinkedHashMap<>(values);
        if (translationStale) {
            neutralize(result, "spacemouse.tx", "spacemouse.ty", "spacemouse.tz");
        }
        if (rotationStale) {
            neutralize(result, "spacemouse.pitch", "spacemouse.roll", "spacemouse.yaw");
        }
        return result;
    }

    private static void neutralize(Map<String, Float> values, String... ids) {
        for (var id : ids) {
            if (values.containsKey(id)) values.put(id, 0f);
        }
    }

    // ── Default mappings (owned by this driver) ───────────────────────────────

    @Override
    public List<String> defaultMappingLines() {
        return Stream.concat(Stream.of(
                "spacemouse.tx|Translate X (left/right)|QUPATH_PAN_X|",
                "spacemouse.ty|Translate Y (up/down)|QUPATH_PAN_Y|",
                "spacemouse.tz|Translate Z (push/pull)|SPACEMOUSE_ZOOM|" + ControllerMapping.ANALOG_NORMAL,
                "spacemouse.pitch|Rotate pitch (tilt fwd/bck)|NONE|",
                "spacemouse.roll|Rotate roll (tilt left/rgt)|NONE|",
                "spacemouse.yaw|Rotate yaw (twist)|SPACEMOUSE_ROTATE|" + ControllerMapping.ANALOG_NORMAL),
                IntStream.rangeClosed(1, BUTTON_COUNT).mapToObj(i -> {
                    var action = switch (i) {
                        case 2 -> "QUPATH_COMMAND|View > Zoom > Zoom to fit";
                        case 3 -> "QUPATH_TOGGLE_PIXEL_CLASSIFICATION|";
                        case 5 -> "CONTROLLER_TOGGLE_PAN_SPEED|";
                        case 6 -> "SPACEMOUSE_TOGGLE_ZOOM|" + ControllerMapping.TOGGLE_DEFAULT_ON;
                        case 9 -> "QUPATH_ROTATE_90_CLOCKWISE|";
                        case 13 -> "QUPATH_TOOL_PREVIOUS|";
                        case 14 -> "QUPATH_TOOL_NEXT|";
                        case 15 -> "QUPATH_SHOW_ANNOTATIONS|";
                        case 16 -> "QUPATH_SHOW_DETECTIONS|";
                        case 27 -> "SPACEMOUSE_TOGGLE_ROTATE|" + ControllerMapping.TOGGLE_DEFAULT_OFF;
                        default -> "NONE|";
                    };
                    return "spacemouse.btn" + i + "|Button " + i + "|" + action;
                }))
                .toList();
    }

    // ── Axis helper ───────────────────────────────────────────────────────────

    private static float axis(short raw) {
        if (Math.abs(raw) < AXIS_DEAD) return 0f;
        var sign = raw < 0 ? -1f : 1f;
        var magnitude = (Math.abs(raw) - AXIS_DEAD) / (AXIS_MAX - AXIS_DEAD);
        return sign * (float) Math.min(1.0, magnitude);
    }

}
