package qupath.ext.controller.input;

/**
 * An enumerated HID interface and its optional open connection.
 */
public interface HidDevice {
    String getPath();
    int getVendorId();
    int getProductId();
    int getUsagePage();
    int getUsage();
    int getInterfaceNumber();
    String getProduct();
    boolean isOpen();
    boolean open();
    void close();
    int read(byte[] buffer, int timeoutMillis);
    int write(byte[] payload, int length, byte reportId);
    String getLastErrorMessage();
}
