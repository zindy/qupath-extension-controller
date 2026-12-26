package qupath.ext.controller.input;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import java.io.IOException;
import java.lang.foreign.Arena;
import java.lang.foreign.FunctionDescriptor;
import java.lang.foreign.Linker;
import java.lang.foreign.MemoryLayout;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.SymbolLookup;
import java.lang.foreign.ValueLayout;
import java.lang.invoke.MethodHandle;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.concurrent.locks.ReentrantLock;

final class FfmHidBackend implements HidBackend {
    private static final Logger logger = LoggerFactory.getLogger(FfmHidBackend.class);
    private static final long MAX_STRING_BYTES = 16384;
    private static final MemoryLayout DEVICE_INFO = MemoryLayout.structLayout(
            ValueLayout.ADDRESS.withName("path"),
            ValueLayout.JAVA_SHORT.withName("vendor"),
            ValueLayout.JAVA_SHORT.withName("product"),
            MemoryLayout.paddingLayout(4),
            ValueLayout.ADDRESS.withName("serial"),
            ValueLayout.JAVA_SHORT.withName("release"),
            MemoryLayout.paddingLayout(6),
            ValueLayout.ADDRESS.withName("manufacturer"),
            ValueLayout.ADDRESS.withName("productName"),
            ValueLayout.JAVA_SHORT.withName("usagePage"),
            ValueLayout.JAVA_SHORT.withName("usage"),
            ValueLayout.JAVA_INT.withName("interface"),
            ValueLayout.ADDRESS.withName("next"),
            ValueLayout.JAVA_INT.withName("busType"),
            MemoryLayout.paddingLayout(4));
    private static final long PATH = offset("path");
    private static final long VENDOR = offset("vendor");
    private static final long PRODUCT = offset("product");
    private static final long MANUFACTURER = offset("manufacturer");
    private static final long PRODUCT_NAME = offset("productName");
    private static final long USAGE_PAGE = offset("usagePage");
    private static final long USAGE = offset("usage");
    private static final long INTERFACE = offset("interface");
    private static final long NEXT = offset("next");

    private final boolean windows;
    private final WindowsDeviceGroups deviceGroups;
    private final MethodHandle enumerate;
    private final MethodHandle freeEnumeration;
    private final MethodHandle openPath;
    private final MethodHandle close;
    private final MethodHandle readTimeout;
    private final MethodHandle write;
    private final MethodHandle error;
    private final MethodHandle readError;
    private final MethodHandle version;

    FfmHidBackend() {
        var os = System.getProperty("os.name").toLowerCase(Locale.ROOT);
        var arch = System.getProperty("os.arch").toLowerCase(Locale.ROOT);
        windows = os.startsWith("windows");
        WindowsDeviceGroups groups = null;
        if (windows) {
            try {
                groups = new WindowsDeviceGroups();
            } catch (RuntimeException | LinkageError e) {
                logger.warn("Windows device grouping is unavailable; showing individual HID interfaces", e);
            }
        }
        deviceGroups = groups;
        String resource;
        String suffix;
        if (windows && (arch.equals("amd64") || arch.equals("x86_64"))) {
            resource = "/qupath/ext/controller/native/windows-x86_64/hidapi.dll";
            suffix = ".dll";
        } else if (os.startsWith("mac") && (arch.equals("aarch64") || arch.equals("arm64")
                || arch.equals("amd64") || arch.equals("x86_64"))) {
            resource = "/qupath/ext/controller/native/macos/libhidapi.dylib";
            suffix = ".dylib";
        } else if (os.startsWith("linux") && (arch.equals("amd64") || arch.equals("x86_64"))) {
            resource = "/qupath/ext/controller/native/linux-x86_64/libhidapi.so";
            suffix = ".so";
        } else if (os.startsWith("linux") && (arch.equals("aarch64") || arch.equals("arm64"))) {
            resource = "/qupath/ext/controller/native/linux-aarch64/libhidapi.so";
            suffix = ".so";
        } else {
            throw new IllegalStateException("Unsupported hidapi platform: " + os + " / " + arch);
        }
        if (ValueLayout.ADDRESS.byteSize() != 8)
            throw new IllegalStateException("hidapi requires a 64-bit Java runtime");

        var library = loadLibrary(resource, suffix);
        var linker = Linker.nativeLinker();
        var init = bind(linker, library, "hid_init", FunctionDescriptor.of(ValueLayout.JAVA_INT));
        enumerate = bind(linker, library, "hid_enumerate",
                FunctionDescriptor.of(ValueLayout.ADDRESS, ValueLayout.JAVA_SHORT, ValueLayout.JAVA_SHORT));
        freeEnumeration = bind(linker, library, "hid_free_enumeration",
                FunctionDescriptor.ofVoid(ValueLayout.ADDRESS));
        openPath = bind(linker, library, "hid_open_path",
                FunctionDescriptor.of(ValueLayout.ADDRESS, ValueLayout.ADDRESS));
        close = bind(linker, library, "hid_close", FunctionDescriptor.ofVoid(ValueLayout.ADDRESS));
        readTimeout = bind(linker, library, "hid_read_timeout",
                FunctionDescriptor.of(ValueLayout.JAVA_INT, ValueLayout.ADDRESS, ValueLayout.ADDRESS,
                        ValueLayout.JAVA_LONG, ValueLayout.JAVA_INT));
        write = bind(linker, library, "hid_write",
                FunctionDescriptor.of(ValueLayout.JAVA_INT, ValueLayout.ADDRESS, ValueLayout.ADDRESS,
                        ValueLayout.JAVA_LONG));
        error = bind(linker, library, "hid_error", FunctionDescriptor.of(ValueLayout.ADDRESS, ValueLayout.ADDRESS));
        readError = bind(linker, library, "hid_read_error", FunctionDescriptor.of(ValueLayout.ADDRESS, ValueLayout.ADDRESS));
        version = bind(linker, library, "hid_version_str", FunctionDescriptor.of(ValueLayout.ADDRESS));
        try {
            int result = (int) init.invokeExact();
            if (result != 0)
                throw new IllegalStateException("hidapi initialization failed: " + errorMessage(MemorySegment.NULL));
        } catch (Throwable t) {
            throw nativeFailure("initialize hidapi", t);
        }
    }

    private static long offset(String name) {
        return DEVICE_INFO.byteOffset(MemoryLayout.PathElement.groupElement(name));
    }

    private static SymbolLookup loadLibrary(String resource, String suffix) {
        try (var source = FfmHidBackend.class.getResourceAsStream(resource)) {
            if (source == null)
                throw new IllegalStateException("Bundled hidapi library not found: " + resource);
            var file = Files.createTempFile("qupath-hidapi-", suffix);
            Files.copy(source, file, StandardCopyOption.REPLACE_EXISTING);
            file.toFile().deleteOnExit();
            return SymbolLookup.libraryLookup(file, Arena.global());
        } catch (IOException e) {
            throw new IllegalStateException("Unable to extract bundled hidapi library", e);
        }
    }

    private static MethodHandle bind(Linker linker, SymbolLookup lookup, String name, FunctionDescriptor descriptor) {
        return linker.downcallHandle(lookup.find(name)
                .orElseThrow(() -> new IllegalStateException("Missing hidapi symbol: " + name)), descriptor);
    }

    private static IllegalStateException nativeFailure(String operation, Throwable t) {
        if (t instanceof Error e) throw e;
        if (t instanceof IllegalStateException e) return e;
        return new IllegalStateException("Unable to " + operation, t);
    }

    @Override
    public synchronized List<HidDevice> enumerate() {
        MemorySegment head;
        try {
            head = (MemorySegment) enumerate.invokeExact((short) 0, (short) 0);
        } catch (Throwable t) {
            throw nativeFailure("enumerate HID devices", t);
        }
        if (head.equals(MemorySegment.NULL))
            return emptyEnumeration(errorMessage(MemorySegment.NULL));
        try {
            var devices = new ArrayList<HidDevice>();
            for (var pointer = head; !pointer.equals(MemorySegment.NULL); ) {
                var info = pointer.reinterpret(DEVICE_INFO.byteSize());
                var path = string(info.get(ValueLayout.ADDRESS, PATH));
                if (path == null)
                    throw new IllegalStateException("hidapi returned a device without a path");
                devices.add(new NativeDevice(this, path,
                        Short.toUnsignedInt(info.get(ValueLayout.JAVA_SHORT, VENDOR)),
                        Short.toUnsignedInt(info.get(ValueLayout.JAVA_SHORT, PRODUCT)),
                        Short.toUnsignedInt(info.get(ValueLayout.JAVA_SHORT, USAGE_PAGE)),
                        Short.toUnsignedInt(info.get(ValueLayout.JAVA_SHORT, USAGE)),
                        info.get(ValueLayout.JAVA_INT, INTERFACE),
                        wideString(info.get(ValueLayout.ADDRESS, PRODUCT_NAME)),
                        wideString(info.get(ValueLayout.ADDRESS, MANUFACTURER))));
                pointer = info.get(ValueLayout.ADDRESS, NEXT);
            }
            return List.copyOf(devices);
        } finally {
            try {
                freeEnumeration.invokeExact(head);
            } catch (Throwable t) {
                throw nativeFailure("free HID enumeration", t);
            }
        }
    }

    static List<HidDevice> emptyEnumeration(String message) {
        if (message == null || message.isBlank() || message.equalsIgnoreCase("Success")
                || message.equals("No HID devices found in the system."))
            return List.of();
        throw new IllegalStateException("Unable to enumerate HID devices: " + message);
    }

    String version() {
        try {
            return string((MemorySegment) version.invokeExact());
        } catch (Throwable t) {
            throw nativeFailure("read hidapi version", t);
        }
    }

    private static String string(MemorySegment pointer) {
        return pointer.equals(MemorySegment.NULL) ? null : pointer.reinterpret(MAX_STRING_BYTES).getString(0);
    }

    private String wideString(MemorySegment pointer) {
        if (pointer.equals(MemorySegment.NULL)) return null;
        var value = pointer.reinterpret(MAX_STRING_BYTES);
        var result = new StringBuilder();
        int width = windows ? 2 : 4;
        for (long offset = 0; offset < MAX_STRING_BYTES; offset += width) {
            int code = windows ? Short.toUnsignedInt(value.get(ValueLayout.JAVA_SHORT, offset))
                    : value.get(ValueLayout.JAVA_INT, offset);
            if (code == 0) return result.toString();
            if (windows) result.append((char) code);
            else if (Character.isValidCodePoint(code)) result.appendCodePoint(code);
            else throw new IllegalStateException("hidapi returned an invalid wide character");
        }
        throw new IllegalStateException("hidapi returned an unterminated wide string");
    }

    private String errorMessage(MemorySegment device) {
        return errorMessage(error, device);
    }

    private String errorMessage(MethodHandle function, MemorySegment device) {
        try {
            return wideString((MemorySegment) function.invokeExact(device));
        } catch (Throwable t) {
            throw nativeFailure("read HID error", t);
        }
    }

    private static final class NativeDevice implements HidDevice {
        private final FfmHidBackend backend;
        private final String path;
        private final int vendor;
        private final int productId;
        private final int usagePage;
        private final int usage;
        private final int interfaceNumber;
        private final String product;
        private final String manufacturer;
        private final ReentrantLock lock = new ReentrantLock(true);
        private volatile MemorySegment handle = MemorySegment.NULL;
        private volatile String lastError = "Success";
        private boolean physicalIdResolved;
        private UUID physicalId;

        private NativeDevice(FfmHidBackend backend, String path, int vendor, int productId,
                             int usagePage, int usage, int interfaceNumber, String product, String manufacturer) {
            this.backend = backend;
            this.path = path;
            this.vendor = vendor;
            this.productId = productId;
            this.usagePage = usagePage;
            this.usage = usage;
            this.interfaceNumber = interfaceNumber;
            this.product = product;
            this.manufacturer = manufacturer;
        }

        @Override public String getPath() { return path; }
        @Override public int getVendorId() { return vendor; }
        @Override public int getProductId() { return productId; }
        @Override public int getUsagePage() { return usagePage; }
        @Override public int getUsage() { return usage; }
        @Override public int getInterfaceNumber() { return interfaceNumber; }
        @Override public String getProduct() { return product; }
        @Override public String getManufacturer() { return manufacturer; }
        @Override public synchronized UUID getPhysicalDeviceId() {
            if (!physicalIdResolved) {
                physicalId = backend.deviceGroups == null ? null : backend.deviceGroups.find(path);
                physicalIdResolved = true;
            }
            return physicalId;
        }
        @Override public boolean isOpen() { return !handle.equals(MemorySegment.NULL); }
        @Override public String getLastErrorMessage() { return lastError; }

        @Override
        public boolean open() {
            lock.lock();
            try (var arena = Arena.ofConfined()) {
                if (isOpen()) return true;
                synchronized (backend) {
                    handle = (MemorySegment) backend.openPath.invokeExact(arena.allocateFrom(path));
                    if (!isOpen()) {
                        lastError = backend.errorMessage(MemorySegment.NULL);
                        return false;
                    }
                }
                lastError = "Success";
                return true;
            } catch (Throwable t) {
                throw nativeFailure("open HID device", t);
            } finally {
                lock.unlock();
            }
        }

        @Override
        public void close() {
            lock.lock();
            try {
                if (!isOpen()) return;
                var previous = handle;
                handle = MemorySegment.NULL;
                synchronized (backend) {
                    backend.close.invokeExact(previous);
                }
            } catch (Throwable t) {
                throw nativeFailure("close HID device", t);
            } finally {
                lock.unlock();
            }
        }

        @Override
        public int read(byte[] buffer, int timeoutMillis) {
            lock.lock();
            try (var arena = Arena.ofConfined()) {
                if (!isOpen()) throw new IllegalStateException("HID device is not open");
                var data = arena.allocate(buffer.length);
                int count = (int) backend.readTimeout.invokeExact(handle, data, (long) buffer.length, timeoutMillis);
                if (count > 0) MemorySegment.copy(data, ValueLayout.JAVA_BYTE, 0, buffer, 0, count);
                if (count < 0) lastError = backend.errorMessage(backend.readError, handle);
                return count;
            } catch (Throwable t) {
                throw nativeFailure("read HID device", t);
            } finally {
                lock.unlock();
            }
        }

        @Override
        public int write(byte[] payload, int length, byte reportId) {
            if (length < 0 || length > payload.length) throw new IllegalArgumentException("Invalid report length");
            lock.lock();
            try (var arena = Arena.ofConfined()) {
                if (!isOpen()) throw new IllegalStateException("HID device is not open");
                var data = arena.allocate((long) length + 1);
                data.set(ValueLayout.JAVA_BYTE, 0, reportId);
                MemorySegment.copy(payload, 0, data, ValueLayout.JAVA_BYTE, 1, length);
                int result = (int) backend.write.invokeExact(handle, data, (long) length + 1);
                if (result < 0) lastError = backend.errorMessage(handle);
                return result;
            } catch (Throwable t) {
                throw nativeFailure("write HID device", t);
            } finally {
                lock.unlock();
            }
        }

        @Override public boolean equals(Object other) {
            return other instanceof NativeDevice device && path.equals(device.path);
        }
        @Override public int hashCode() { return path.hashCode(); }
    }
}
