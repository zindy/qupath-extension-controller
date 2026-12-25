package qupath.ext.controller.input;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;

class HidDiagnosticsTest {
    private final ArrayList<String> messages = new ArrayList<>();
    private final HidDiagnostics diagnostics = new HidDiagnostics(messages::add);

    @Test
    void loggingIsOptInAndSummarizesSilenceAndUnknownReports() {
        var unknown = new byte[]{0x17, 0x55, 0x66};
        diagnostics.report(unknown, unknown.length, false, true, 0);
        diagnostics.timeout(TimeUnit.SECONDS.toNanos(10));
        assertTrue(messages.isEmpty());

        diagnostics.setEnabled(true, 0);
        diagnostics.report(unknown, unknown.length, false, true, 1);
        diagnostics.timeout(TimeUnit.SECONDS.toNanos(5));
        var summary = messages.getLast();
        assertTrue(summary.contains("reports=1"));
        assertTrue(summary.contains("parsed=0"));
        assertTrue(summary.contains("timeouts=1"));
        assertTrue(summary.contains("0x17=1"));
        assertTrue(messages.stream().anyMatch(message -> message.contains("unrecognized report id=0x17 length=3")));
        assertTrue(messages.stream().noneMatch(message -> message.contains("55 66")));
        diagnostics.setEnabled(false, TimeUnit.SECONDS.toNanos(6));
        var count = messages.size();
        diagnostics.report(new byte[]{1, 1}, 2, false, true, TimeUnit.SECONDS.toNanos(7));
        assertEquals(count, messages.size());
    }

    @Test
    void summaryCanReportAReadThatStopsReturning() {
        diagnostics.beginRead(0);
        diagnostics.setEnabled(true, TimeUnit.SECONDS.toNanos(1));
        diagnostics.tick(TimeUnit.SECONDS.toNanos(6));
        assertTrue(messages.getLast().contains("readAge=6000ms"));
        diagnostics.endRead();
        diagnostics.tick(TimeUnit.SECONDS.toNanos(11));
        assertTrue(messages.getLast().contains("readAge=idle"));
    }

    @Test
    void samplesMotionButAlwaysLogsReturnToZero() {
        diagnostics.setEnabled(true, 0);
        var moving = new byte[]{1, 1, 0, 0, 0, 0, 0};
        var zero = new byte[]{1, 0, 0, 0, 0, 0, 0};
        diagnostics.report(moving, 7, true, true, 1);
        diagnostics.report(moving, 7, true, true, TimeUnit.MILLISECONDS.toNanos(100));
        diagnostics.report(moving, 7, true, true, TimeUnit.MILLISECONDS.toNanos(300));
        diagnostics.report(zero, 7, true, true, TimeUnit.MILLISECONDS.toNanos(350));
        assertEquals(3, messages.stream().filter(message -> message.startsWith("report id=")).count());
        assertTrue(messages.getLast().contains("01 00 00 00 00 00 00"));
    }

    @Test
    void logsButtonTransitionsAndWatchdogTransitionsOnce() {
        diagnostics.setEnabled(true, 0);
        var pressed = new byte[]{3, 2, 0, 0, 0, 0x55};
        diagnostics.report(pressed, 6, true, true, 1);
        diagnostics.report(pressed, 6, true, true, 2);
        diagnostics.report(new byte[]{3, 0}, 2, true, true, 3);
        diagnostics.stale(true, false);
        diagnostics.stale(true, false);
        diagnostics.stale(false, false);
        assertEquals(2, messages.stream().filter(message -> message.startsWith("report id=")).count());
        assertTrue(messages.stream().noneMatch(message -> message.contains("55")));
        assertEquals(1, messages.stream().filter(message -> message.contains("watchdog stopped")).count());
        assertEquals(1, messages.stream().filter(message -> message.contains("no longer stale")).count());
    }

    @Test
    void neverLogsRawReportsForOtherControllers() {
        diagnostics.setEnabled(true, 0);
        diagnostics.report(new byte[]{1, 0x55, 0x66}, 3, true, false, 1);
        diagnostics.tick(TimeUnit.SECONDS.toNanos(5));
        assertTrue(messages.getLast().contains("0x01=1"));
        assertTrue(messages.stream().noneMatch(message -> message.contains("55 66")));
    }
}
