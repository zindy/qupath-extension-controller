package qupath.ext.controller.input;

import java.util.Arrays;
import java.util.HexFormat;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

final class HidDiagnostics {
    private static final long SAMPLE_NANOS = TimeUnit.MILLISECONDS.toNanos(250);
    private static final long SUMMARY_NANOS = TimeUnit.SECONDS.toNanos(5);
    private final Consumer<String> output;
    private final Map<Integer, Long> reportIds = new TreeMap<>();
    private final Set<String> unrecognizedReports = new HashSet<>();
    private final long[] lastSample = new long[2];
    private final boolean[] sampled = new boolean[2];
    private final boolean[] motionActive = new boolean[2];
    private volatile boolean enabled;
    private boolean translationStale;
    private boolean rotationStale;
    private boolean receivedReport;
    private long lastReportTime;
    private long lastSummaryTime;
    private long reports;
    private long parsed;
    private long timeouts;
    private long errors;
    private Thread readOwner;
    private long readStarted;
    private String lastButtons;

    HidDiagnostics(Consumer<String> output) {
        this.output = output;
    }

    boolean isEnabled() {
        return enabled;
    }

    synchronized void setEnabled(boolean enabled, long now) {
        this.enabled = enabled;
        if (enabled) {
            reportIds.clear();
            unrecognizedReports.clear();
            Arrays.fill(sampled, false);
            translationStale = false;
            rotationStale = false;
            receivedReport = false;
            lastButtons = null;
            reports = parsed = timeouts = errors = 0;
            lastSummaryTime = now;
            output.accept("diagnostics enabled; raw SpaceMouse motion and button data will be logged");
        } else {
            output.accept("diagnostics disabled");
        }
    }

    synchronized void event(String message) {
        if (enabled) output.accept(message);
    }

    synchronized void beginRead(long now) {
        readOwner = Thread.currentThread();
        readStarted = now;
    }

    synchronized void endRead() {
        if (readOwner == Thread.currentThread()) readOwner = null;
    }

    synchronized void tick(long now) {
        if (enabled) summary(now);
    }

    synchronized void report(byte[] buffer, int length, boolean recognized, boolean spaceMouse, long now) {
        if (!enabled) return;
        var id = buffer[0] & 0xff;
        reports++;
        if (recognized) parsed++;
        reportIds.merge(id, 1L, Long::sum);
        receivedReport = true;
        lastReportTime = now;
        if (!recognized) {
            var description = "id=" + hexId(id) + " length=" + length;
            if (unrecognizedReports.add(description)) output.accept("unrecognized report " + description);
        }

        if (spaceMouse && (id == 1 || id == 2)) {
            var group = id - 1;
            var end = Math.min(length, id == 1 ? 13 : 7);
            var active = false;
            for (int i = 1; i < end; i++) active |= buffer[i] != 0;
            if (!sampled[group] || active != motionActive[group]
                    || now - lastSample[group] >= SAMPLE_NANOS) {
                output.accept("report id=" + hexId(id) + " length=" + length
                        + " parsed=" + recognized + " bytes=" + bytes(buffer, end));
                sampled[group] = true;
                lastSample[group] = now;
                motionActive[group] = active;
            }
        } else if (spaceMouse && id == 3) {
            var data = bytes(buffer, Math.min(length, 5));
            if (!data.equals(lastButtons)) {
                output.accept("report id=" + hexId(id) + " length=" + length
                        + " parsed=" + recognized + " bytes=" + data);
                lastButtons = data;
            }
        }
        summary(now);
    }

    synchronized void timeout(long now) {
        if (!enabled) return;
        timeouts++;
        summary(now);
    }

    synchronized void error(long now) {
        if (!enabled) return;
        errors++;
        summary(now);
    }

    synchronized void stale(boolean translation, boolean rotation) {
        if (!enabled) return;
        if (translation != translationStale) {
            output.accept(translation ? "translation watchdog stopped stale motion" : "translation no longer stale");
            translationStale = translation;
        }
        if (rotation != rotationStale) {
            output.accept(rotation ? "rotation watchdog stopped stale motion" : "rotation no longer stale");
            rotationStale = rotation;
        }
    }

    private void summary(long now) {
        if (now - lastSummaryTime < SUMMARY_NANOS) return;
        var ids = new TreeMap<String, Long>();
        reportIds.forEach((id, count) -> ids.put(hexId(id), count));
        var lastAge = receivedReport
                ? TimeUnit.NANOSECONDS.toMillis(Math.max(0, now - lastReportTime)) + "ms" : "none";
        var readAge = readOwner == null ? "idle"
                : TimeUnit.NANOSECONDS.toMillis(Math.max(0, now - readStarted)) + "ms";
        output.accept("summary reports=" + reports + " parsed=" + parsed + " timeouts=" + timeouts
                + " errors=" + errors + " lastReportAge=" + lastAge + " readAge=" + readAge + " ids=" + ids);
        lastSummaryTime = now;
    }

    private static String bytes(byte[] buffer, int length) {
        return HexFormat.ofDelimiter(" ").withUpperCase().formatHex(buffer, 0, length);
    }

    private static String hexId(int id) {
        return String.format("0x%02X", id);
    }
}
