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
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.UUID;

/** Looks up the Windows PnP container shared by interfaces of a physical device. */
final class WindowsDeviceGroups {
    private static final Logger logger = LoggerFactory.getLogger(WindowsDeviceGroups.class);
    private static final int GUID_PROPERTY_TYPE = 13;
    private final MethodHandle locate;
    private final MethodHandle getProperty;

    WindowsDeviceGroups() {
        var root = System.getenv("SystemRoot");
        if (root == null || root.isBlank())
            throw new IllegalStateException("SystemRoot is not set");
        var library = SymbolLookup.libraryLookup(Path.of(root, "System32", "cfgmgr32.dll"), Arena.global());
        var linker = Linker.nativeLinker();
        locate = linker.downcallHandle(library.find("CM_Locate_DevNodeW").orElseThrow(),
                FunctionDescriptor.of(ValueLayout.JAVA_INT, ValueLayout.ADDRESS, ValueLayout.ADDRESS,
                        ValueLayout.JAVA_INT));
        getProperty = linker.downcallHandle(library.find("CM_Get_DevNode_PropertyW").orElseThrow(),
                FunctionDescriptor.of(ValueLayout.JAVA_INT, ValueLayout.JAVA_INT, ValueLayout.ADDRESS,
                        ValueLayout.ADDRESS, ValueLayout.ADDRESS, ValueLayout.ADDRESS, ValueLayout.JAVA_INT));
    }

    UUID find(String path) {
        var parts = path.split("#", -1);
        if (parts.length != 4 || !parts[0].startsWith("\\\\?\\")) {
            logger.debug("Cannot derive a Windows device instance from the HID interface");
            return null;
        }
        var instance = parts[0].substring(4) + "\\" + parts[1] + "\\" + parts[2];
        try (var arena = Arena.ofConfined()) {
            var wideBytes = (instance + "\0").getBytes(StandardCharsets.UTF_16LE);
            var wideInstance = arena.allocate(wideBytes.length, 2);
            MemorySegment.copy(MemorySegment.ofArray(wideBytes), 0, wideInstance, 0, wideBytes.length);
            var node = arena.allocate(ValueLayout.JAVA_INT);
            int status = (int) locate.invokeExact(node, wideInstance, 0);
            if (status != 0) {
                logger.debug("Unable to locate the HID device node: {}", status);
                return null;
            }

            // DEVPKEY_Device_ContainerId, a DEVPROPKEY containing a GUID and property ID.
            var key = arena.allocate(20, 4);
            key.set(ValueLayout.JAVA_INT, 0, 0x8c7ed206);
            key.set(ValueLayout.JAVA_SHORT, 4, (short) 0x3f8a);
            key.set(ValueLayout.JAVA_SHORT, 6, (short) 0x4827);
            byte[] tail = {(byte) 0xb3, (byte) 0xab, (byte) 0xae, (byte) 0x9e, 0x1f, (byte) 0xae,
                    (byte) 0xfc, 0x6c};
            MemorySegment.copy(MemorySegment.ofArray(tail), 0, key, 8, tail.length);
            key.set(ValueLayout.JAVA_INT, 16, 2);
            var type = arena.allocate(ValueLayout.JAVA_INT);
            var size = arena.allocate(ValueLayout.JAVA_INT);
            size.set(ValueLayout.JAVA_INT, 0, 16);
            var guid = arena.allocate(16, 4);
            status = (int) getProperty.invokeExact(node.get(ValueLayout.JAVA_INT, 0), key, type, guid, size, 0);
            if (status != 0 || type.get(ValueLayout.JAVA_INT, 0) != GUID_PROPERTY_TYPE
                    || size.get(ValueLayout.JAVA_INT, 0) != 16) {
                logger.debug("Unable to read the HID device container: {}", status);
                return null;
            }
            var id = new UUID(guid.get(ValueLayout.JAVA_LONG_UNALIGNED, 0),
                    guid.get(ValueLayout.JAVA_LONG_UNALIGNED, 8));
            if (id.equals(new UUID(0, 0)) || id.equals(new UUID(0, -1))) {
                logger.debug("Ignoring a non-device-specific Windows container");
                return null;
            }
            return id;
        } catch (Error e) {
            throw e;
        } catch (Throwable t) {
            logger.warn("Unable to determine the HID device container", t);
            return null;
        }
    }
}
