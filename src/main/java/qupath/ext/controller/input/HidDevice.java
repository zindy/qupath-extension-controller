package qupath.ext.controller.input;

import java.util.UUID;

/**
 * An enumerated controller interface and its optional open connection.
 * Non-HID transports may adapt their state to this interface.
 */
public interface HidDevice {
    String getPath();
    int getVendorId();
    int getProductId();
    int getUsagePage();
    int getUsage();
    int getInterfaceNumber();
    String getProduct();
    /** Manufacturer reported by the device, when available. */
    default String getManufacturer() { return null; }
    /** Physical-device identity when the operating system can provide one, otherwise {@code null}. */
    default UUID getPhysicalDeviceId() { return null; }
    boolean isOpen();
    boolean open();
    void close();
    int read(byte[] buffer, int timeoutMillis);
    int write(byte[] payload, int length, byte reportId);
    String getLastErrorMessage();
}
