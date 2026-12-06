package org.scrcpyandroid.adb;

import android.content.Context;
import android.hardware.usb.UsbConstants;
import android.hardware.usb.UsbDevice;
import android.hardware.usb.UsbDeviceConnection;
import android.hardware.usb.UsbEndpoint;
import android.hardware.usb.UsbInterface;
import android.hardware.usb.UsbManager;

import android.util.Log;

import org.scrcpyandroid.R;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** Helpers to find and open the ADB interface of a USB device. */
public final class UsbAdb {

    private static final String TAG = "ScrcpyUSB";

    private UsbAdb() {
    }

    public static final class DeviceInfo {
        public final UsbDevice device;
        public final UsbInterface adbInterface;

        DeviceInfo(UsbDevice device, UsbInterface adbInterface) {
            this.device = device;
            this.adbInterface = adbInterface;
        }
    }

    public static List<DeviceInfo> findAdbDevices(UsbManager manager) {
        List<DeviceInfo> result = new ArrayList<>();
        for (Map.Entry<String, UsbDevice> entry : manager.getDeviceList().entrySet()) {
            UsbDevice device = entry.getValue();
            UsbInterface intf = findAdbInterface(device);
            if (intf != null) {
                result.add(new DeviceInfo(device, intf));
            }
        }
        return result;
    }

    /** Finds the vendor-specific ADB interface (class ff / subclass 42 / protocol 01). */
    public static UsbInterface findAdbInterface(UsbDevice device) {
        for (int i = 0; i < device.getInterfaceCount(); i++) {
            UsbInterface intf = device.getInterface(i);
            if (intf.getInterfaceClass() == UsbConstants.USB_CLASS_VENDOR_SPEC
                    && intf.getInterfaceSubclass() == 0x42
                    && intf.getInterfaceProtocol() == 0x01) {
                return intf;
            }
        }
        return null;
    }

    public static String displayName(UsbDevice device) {
        String manufacturer = null;
        String product = null;
        try {
            manufacturer = device.getManufacturerName();
            product = device.getProductName();
        } catch (RuntimeException ignored) {
        }
        if (product != null && !product.trim().isEmpty()) {
            return product;
        }
        if (manufacturer != null && !manufacturer.trim().isEmpty()) {
            return manufacturer;
        }
        return "USB " + String.format("%04x:%04x", device.getVendorId(), device.getProductId());
    }

    public static String describe(UsbDevice device) {
        return describe(null, device);
    }

    public static String describe(Context context, UsbDevice device) {
        StringBuilder sb = new StringBuilder();
        sb.append(displayName(device));
        sb.append("\nVID:PID ")
                .append(String.format("%04x:%04x", device.getVendorId(), device.getProductId()));
        sb.append("  /dev/bus/usb/").append(device.getDeviceName());
        for (int i = 0; i < device.getInterfaceCount(); i++) {
            UsbInterface intf = device.getInterface(i);
            if (context != null) {
                sb.append("\n").append(context.getString(R.string.usb_diag_interface, i,
                        String.format("%02x", intf.getInterfaceClass()),
                        String.format("%02x", intf.getInterfaceSubclass()),
                        String.format("%02x", intf.getInterfaceProtocol())));
            } else {
                sb.append("\n  interface ").append(i)
                        .append(": class=").append(String.format("%02x", intf.getInterfaceClass()))
                        .append(" sub=").append(String.format("%02x", intf.getInterfaceSubclass()))
                        .append(" proto=").append(String.format("%02x", intf.getInterfaceProtocol()));
            }
            if (isAdbInterface(intf)) {
                sb.append("  <- ADB");
            }
            for (int e = 0; e < intf.getEndpointCount(); e++) {
                UsbEndpoint ep = intf.getEndpoint(e);
                if (context != null) {
                    sb.append("\n").append(context.getString(R.string.usb_diag_endpoint,
                            Integer.toHexString(ep.getAddress()),
                            ep.getDirection() == UsbConstants.USB_DIR_IN ? "IN" : "OUT",
                            ep.getType(), ep.getMaxPacketSize()));
                } else {
                    sb.append("\n    endpoint 0x").append(Integer.toHexString(ep.getAddress()))
                            .append(ep.getDirection() == UsbConstants.USB_DIR_IN ? " IN" : " OUT")
                            .append(" type=").append(ep.getType())
                            .append(" max=").append(ep.getMaxPacketSize());
                }
            }
        }
        return sb.toString();
    }

    private static boolean isAdbInterface(UsbInterface intf) {
        return intf.getInterfaceClass() == UsbConstants.USB_CLASS_VENDOR_SPEC
                && intf.getInterfaceSubclass() == 0x42
                && intf.getInterfaceProtocol() == 0x01;
    }

    private static String msg(Context ctx, int resId, String fallbackEn) {
        if (ctx != null) {
            try {
                return ctx.getString(resId);
            } catch (Exception ignored) {}
        }
        return fallbackEn;
    }

    public static UsbAdbChannel openChannel(UsbManager manager, UsbDevice device) throws IOException {
        return openChannel(null, manager, device);
    }

    /**
     * Claims the ADB interface and returns a byte-stream channel over its bulk
     * endpoints. The caller must have USB permission for {@code device}.
     */
    public static UsbAdbChannel openChannel(Context context, UsbManager manager, UsbDevice device) throws IOException {
        UsbInterface intf = findAdbInterface(device);
        if (intf == null) {
            throw new IOException(msg(context, R.string.usb_err_no_adb_interface,
                    "Device does not expose an ADB interface. Enable USB debugging on the Sender."));
        }
        if (!manager.hasPermission(device)) {
            throw new IOException(msg(context, R.string.usb_err_missing_permission,
                    "Missing Android USB permission. Reconnect and accept the prompt."));
        }
        Log.i(TAG, "USB open: " + displayName(device) + " vid="
                + Integer.toHexString(device.getVendorId()) + " pid="
                + Integer.toHexString(device.getProductId()) + " interfaces="
                + device.getInterfaceCount());
        UsbDeviceConnection connection = manager.openDevice(device);
        if (connection == null) {
            throw new IOException(msg(context, R.string.usb_err_open_failed,
                    "Could not open USB device (permission denied)."));
        }

        boolean claimed = false;
        try {
            claimed = connection.claimInterface(intf, false);
            Log.i(TAG, "claimInterface(false)=" + claimed);
        } catch (RuntimeException e) {
            Log.w(TAG, "claimInterface exception: " + e.getMessage());
        }
        if (!claimed) {
            connection.close();
            throw new IOException(msg(context, R.string.usb_err_claim_failed,
                    "Could not claim ADB interface. Another service may be using the device."));
        }

        UsbEndpoint endpointIn = null;
        UsbEndpoint endpointOut = null;
        for (int i = 0; i < intf.getEndpointCount(); i++) {
            UsbEndpoint ep = intf.getEndpoint(i);
            if (ep.getType() != UsbConstants.USB_ENDPOINT_XFER_BULK) {
                continue;
            }
            if (ep.getDirection() == UsbConstants.USB_DIR_IN) {
                if (endpointIn == null) {
                    endpointIn = ep;
                }
            } else if (endpointOut == null) {
                endpointOut = ep;
            }
        }
        if (endpointIn == null || endpointOut == null) {
            connection.releaseInterface(intf);
            connection.close();
            throw new IOException(msg(context, R.string.usb_err_no_bulk_endpoints,
                    "ADB interface does not expose bulk IN/OUT endpoints."));
        }
        Log.i(TAG, "ADB endpoints: IN=0x" + Integer.toHexString(endpointIn.getAddress())
                + " OUT=0x" + Integer.toHexString(endpointOut.getAddress())
                + " maxIn=" + endpointIn.getMaxPacketSize());
        return new UsbAdbChannel(connection, intf, endpointIn, endpointOut);
    }
}
