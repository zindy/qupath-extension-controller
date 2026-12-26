package qupath.ext.controller.input;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.lang.foreign.Arena;
import java.lang.foreign.FunctionDescriptor;
import java.lang.foreign.Linker;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.SymbolLookup;
import java.lang.foreign.ValueLayout;
import java.lang.invoke.MethodHandle;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/** Adapts Windows XInput slots to the existing controller polling interface. */
final class XInputBackend implements HidBackend {
    private static final Logger logger = LoggerFactory.getLogger(XInputBackend.class);
    static final int SUCCESS = 0;
    static final int DEVICE_NOT_CONNECTED = 1167;
    static final int STATE_SIZE = 16;
    private final Api api;

    interface Api {
        int getState(int slot, byte[] state);
        int setVibration(int slot, int left, int right);
    }

    XInputBackend() {
        this(new NativeApi());
    }

    XInputBackend(Api api) {
        this.api = Objects.requireNonNull(api);
    }

    @Override
    public List<HidDevice> enumerate() {
        var devices = new ArrayList<HidDevice>();
        var state = new byte[STATE_SIZE];
        for (int slot = 0; slot < 4; slot++) {
            int result = api.getState(slot, state);
            if (result == SUCCESS)
                devices.add(new Device(api, slot));
            else if (result != DEVICE_NOT_CONNECTED)
                throw new IllegalStateException("XInputGetState failed for slot " + slot + ": " + result);
        }
        return devices;
    }

    static final class Device implements HidDevice {
        private final Api api;
        private final int slot;
        private volatile boolean open;
        private volatile String lastError = "";
        private boolean vibrating;

        Device(Api api, int slot) {
            this.api = api;
            this.slot = slot;
        }

        @Override public String getPath() { return "xinput:" + slot; }
        @Override public int getVendorId() { return 0; }
        @Override public int getProductId() { return 0; }
        @Override public int getUsagePage() { return 1; }
        @Override public int getUsage() { return 5; }
        @Override public int getInterfaceNumber() { return slot; }
        @Override public String getProduct() { return "XInput controller " + (slot + 1); }
        @Override public boolean isOpen() { return open; }
        @Override public String getLastErrorMessage() { return lastError; }

        @Override
        public boolean open() {
            int result = api.getState(slot, new byte[STATE_SIZE]);
            open = result == SUCCESS;
            lastError = open ? "" : "XInputGetState returned " + result;
            return open;
        }

        @Override
        public void close() {
            if (open && vibrating) setVibration(0, 0);
            open = false;
        }

        @Override
        public int read(byte[] buffer, int timeoutMillis) {
            if (buffer.length < STATE_SIZE)
                throw new IllegalArgumentException("XInput state buffer must be at least 16 bytes");
            try {
                Thread.sleep(Math.min(16, Math.max(1, timeoutMillis)));
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                lastError = "XInput read interrupted";
                return -1;
            }
            if (!open) {
                lastError = "XInput controller is closed";
                return -1;
            }
            int result = api.getState(slot, buffer);
            if (result != SUCCESS) {
                lastError = "XInputGetState returned " + result;
                return -1;
            }
            lastError = "";
            return STATE_SIZE;
        }

        boolean setVibration(int left, int right) {
            if (!open) return false;
            int leftMotor = Math.clamp(left, 0, 255) * 257;
            int rightMotor = Math.clamp(right, 0, 255) * 257;
            int result = api.setVibration(slot, leftMotor, rightMotor);
            if (result != SUCCESS) {
                lastError = "XInputSetState returned " + result;
                logger.warn("{} for {}", lastError, getProduct());
                return false;
            }
            vibrating = leftMotor != 0 || rightMotor != 0;
            return true;
        }

        @Override
        public int write(byte[] payload, int length, byte reportId) {
            lastError = "Raw HID writes are not supported by XInput";
            return -1;
        }

        @Override
        public boolean equals(Object other) {
            return other instanceof Device device && api == device.api && slot == device.slot;
        }

        @Override
        public int hashCode() {
            return 31 * System.identityHashCode(api) + slot;
        }
    }

    private static final class NativeApi implements Api {
        private final MethodHandle getState;
        private final MethodHandle setState;

        NativeApi() {
            var systemRoot = System.getenv("SystemRoot");
            if (systemRoot == null || systemRoot.isBlank())
                throw new IllegalStateException("SystemRoot is not set; cannot load XInput");
            var library = SymbolLookup.libraryLookup(Path.of(systemRoot, "System32", "xinput1_4.dll"),
                    Arena.global());
            var linker = Linker.nativeLinker();
            var signature = FunctionDescriptor.of(ValueLayout.JAVA_INT, ValueLayout.JAVA_INT, ValueLayout.ADDRESS);
            getState = linker.downcallHandle(library.find("XInputGetState").orElseThrow(), signature);
            setState = linker.downcallHandle(library.find("XInputSetState").orElseThrow(), signature);
        }

        @Override
        public int getState(int slot, byte[] state) {
            try (var arena = Arena.ofConfined()) {
                var nativeState = arena.allocate(STATE_SIZE, 4);
                int result = (int) getState.invokeExact(slot, nativeState);
                if (result == SUCCESS)
                    MemorySegment.copy(nativeState, 0, MemorySegment.ofArray(state), 0, STATE_SIZE);
                return result;
            } catch (Throwable t) {
                throw new IllegalStateException("Unable to read XInput state", t);
            }
        }

        @Override
        public int setVibration(int slot, int left, int right) {
            try (var arena = Arena.ofConfined()) {
                var vibration = arena.allocate(4, 2);
                vibration.set(ValueLayout.JAVA_SHORT, 0, (short) left);
                vibration.set(ValueLayout.JAVA_SHORT, 2, (short) right);
                return (int) setState.invokeExact(slot, vibration);
            } catch (Throwable t) {
                throw new IllegalStateException("Unable to set XInput vibration", t);
            }
        }
    }
}
