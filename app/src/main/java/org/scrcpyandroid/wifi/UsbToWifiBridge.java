package org.scrcpyandroid.wifi;

import android.content.Context;
import android.hardware.usb.UsbDevice;
import android.hardware.usb.UsbManager;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import org.scrcpyandroid.adb.AdbConnection;
import org.scrcpyandroid.adb.AdbCrypto;
import org.scrcpyandroid.adb.AdbKeys;
import org.scrcpyandroid.adb.AdbStream;
import org.scrcpyandroid.adb.UsbAdb;
import org.scrcpyandroid.adb.UsbAdbChannel;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.util.Locale;

/**
 * Switches a USB-connected Sender into ADB-over-Wi-Fi TCP mode ({@code tcpip:5555}) and detects
 * its Wi-Fi IPv4 address over the USB ADB link.
 */
public final class UsbToWifiBridge {

    private static final String TAG = "ScrcpyUsbToWifi";
    private static final String CMD_IP_ADDR = "shell:ip -4 -o addr show scope global";
    private static final String CMD_TCPIP_5555 = "tcpip:5555";

    private UsbToWifiBridge() {
    }

    public interface Callback {
        void onSuccess(@NonNull String senderIp, int port, @NonNull String deviceName);

        void onError(@NonNull String reason);
    }

    /** Runs the USB-to-Wi-Fi transition on a daemon thread and posts results to {@link Looper#getMainLooper()}. */
    public static void enableWifiTcpip(
            @NonNull Context context,
            @NonNull UsbManager usbManager,
            @NonNull UsbDevice usbDevice,
            @NonNull Callback callback) {
        final Context appContext = context.getApplicationContext();
        final Handler mainHandler = new Handler(Looper.getMainLooper());
        final String deviceName = UsbAdb.displayName(usbDevice);

        Thread worker = new Thread(() -> {
            UsbAdbChannel channel = null;
            AdbConnection adb = null;
            try {
                channel = UsbAdb.openChannel(usbManager, usbDevice);
                AdbCrypto crypto = AdbKeys.loadOrCreate(appContext);
                adb = AdbConnection.create(channel, crypto);
                adb.connect();

                String banner = adb.getDeviceBanner();
                String resolvedDeviceName = parseProductModel(banner);
                if (resolvedDeviceName == null || resolvedDeviceName.isEmpty()) {
                    resolvedDeviceName = deviceName;
                }

                String addrOutput = readStreamFully(adb, CMD_IP_ADDR);
                String senderIp = parseWifiIpv4(addrOutput);
                if (senderIp == null) {
                    postError(mainHandler, callback, "Sender has no active Wi-Fi IPv4 address");
                    return;
                }

                String tcpipReply = runTcpipCommand(adb);
                if (isExplicitTcpipError(tcpipReply)) {
                    postError(mainHandler, callback, tcpipReply.trim());
                    return;
                }

                String finalResolvedDeviceName = resolvedDeviceName;
                mainHandler.post(() -> callback.onSuccess(
                        senderIp,
                        SubnetScanner.DEFAULT_TCP_PORT,
                        finalResolvedDeviceName));
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                postError(mainHandler, callback, "Interrupted");
            } catch (IOException | GeneralSecurityException | RuntimeException e) {
                Log.w(TAG, "USB-to-Wi-Fi switch failed", e);
                String message = e.getMessage();
                postError(mainHandler, callback,
                        (message != null && !message.isEmpty()) ? message : e.getClass().getSimpleName());
            } finally {
                if (adb != null) {
                    try {
                        adb.close();
                    } catch (IOException ignored) {
                    }
                }
                if (channel != null) {
                    try {
                        channel.close();
                    } catch (IOException ignored) {
                    }
                }
            }
        }, "scrcpy-usb-to-wifi");
        worker.setDaemon(true);
        worker.start();
    }

    /**
     * Parses {@code ip -4 -o addr show scope global} output, prioritizing interfaces in order:
     * {@code wlan*} > {@code swlan*} > {@code ap*} / {@code softap*} > {@code eth*} > non-excluded RFC1918 fallback.
     */
    @Nullable
    public static String parseWifiIpv4(@Nullable String shellOutput) {
        if (shellOutput == null || shellOutput.trim().isEmpty()) {
            return null;
        }
        String firstWlan = null;
        String firstSwlan = null;
        String firstAp = null;
        String firstEth = null;
        String fallbackRfc1918 = null;

        String[] lines = shellOutput.split("\\r?\\n");
        for (String rawLine : lines) {
            String line = rawLine.trim();
            if (line.isEmpty()) {
                continue;
            }
            String ifName = extractInterfaceName(line);
            String ipv4 = extractInetIpv4(line);
            if (ipv4 == null) {
                continue;
            }
            int[] octets = SubnetScanner.parseIpv4Octets(ipv4);
            if (octets == null || octets[0] == 127 || (octets[0] == 169 && octets[1] == 254)) {
                continue;
            }
            if (ifName != null) {
                String lowerIf = ifName.toLowerCase(Locale.ROOT);
                if (lowerIf.startsWith("wlan") && firstWlan == null) {
                    firstWlan = ipv4;
                    continue;
                }
                if (lowerIf.startsWith("swlan") && firstSwlan == null) {
                    firstSwlan = ipv4;
                    continue;
                }
                if ((lowerIf.startsWith("ap") || lowerIf.startsWith("softap")) && firstAp == null) {
                    firstAp = ipv4;
                    continue;
                }
                if (lowerIf.startsWith("eth") && firstEth == null) {
                    firstEth = ipv4;
                    continue;
                }
            }
            if (fallbackRfc1918 == null && !isExcludedFallbackInterface(ifName) && isRfc1918(octets)) {
                fallbackRfc1918 = ipv4;
            }
        }

        if (firstWlan != null) {
            return firstWlan;
        }
        if (firstSwlan != null) {
            return firstSwlan;
        }
        if (firstAp != null) {
            return firstAp;
        }
        if (firstEth != null) {
            return firstEth;
        }
        return fallbackRfc1918;
    }

    private static boolean isExcludedFallbackInterface(@Nullable String ifName) {
        if (ifName == null) {
            return true;
        }
        String lower = ifName.toLowerCase(Locale.ROOT);
        return lower.equals("lo")
                || lower.startsWith("rmnet")
                || lower.startsWith("ccmni")
                || lower.startsWith("tun")
                || lower.startsWith("tap")
                || lower.startsWith("ppp")
                || lower.startsWith("clat")
                || lower.startsWith("v4-")
                || lower.startsWith("dummy");
    }

    @Nullable
    private static String extractInterfaceName(String line) {
        String[] tokens = line.split("\\s+");
        if (tokens.length < 2) {
            return null;
        }
        // Standard `ip -o` format: "23: wlan0    inet 192.168.1.10/24 ..."
        String candidate = tokens[0].endsWith(":") ? tokens[1] : tokens[0];
        int atIdx = candidate.indexOf('@');
        return atIdx >= 0 ? candidate.substring(0, atIdx) : candidate;
    }

    @Nullable
    private static String extractInetIpv4(String line) {
        String[] tokens = line.split("\\s+");
        for (int i = 0; i < tokens.length - 1; i++) {
            if ("inet".equals(tokens[i])) {
                String addrWithPrefix = tokens[i + 1];
                int slash = addrWithPrefix.indexOf('/');
                return slash >= 0 ? addrWithPrefix.substring(0, slash) : addrWithPrefix;
            }
        }
        return null;
    }

    private static boolean isRfc1918(int[] octets) {
        if (octets[0] == 10) {
            return true;
        }
        if (octets[0] == 172 && octets[1] >= 16 && octets[1] <= 31) {
            return true;
        }
        return octets[0] == 192 && octets[1] == 168;
    }

    @Nullable
    private static String parseProductModel(@Nullable String banner) {
        if (banner == null || banner.isEmpty()) {
            return null;
        }
        // Banner format often contains "ro.product.model=..." or similar properties
        String[] parts = banner.split(";");
        for (String part : parts) {
            String[] kv = part.split("=", 2);
            if (kv.length == 2 && "ro.product.model".equals(kv[0].trim())) {
                String val = kv[1].trim();
                if (!val.isEmpty()) {
                    return val;
                }
            }
        }
        // Also check line by line
        String[] lines = banner.split("\\r?\\n");
        for (String line : lines) {
            String[] kv = line.split("=", 2);
            if (kv.length == 2 && "ro.product.model".equals(kv[0].trim())) {
                String val = kv[1].trim();
                if (!val.isEmpty()) {
                    return val;
                }
            }
        }
        return null;
    }

    private static String readStreamFully(AdbConnection adb, String destination)
            throws IOException, InterruptedException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (AdbStream stream = adb.open(destination)) {
            while (true) {
                try {
                    byte[] chunk = stream.read();
                    out.write(chunk);
                } catch (IOException eof) {
                    if (!adb.isConnected() && out.size() == 0) {
                        throw eof;
                    }
                    break;
                }
            }
        }
        return new String(out.toByteArray(), StandardCharsets.UTF_8);
    }

    private static String runTcpipCommand(AdbConnection adb)
            throws IOException, InterruptedException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        AdbStream stream = adb.open(CMD_TCPIP_5555);
        // Once open("tcpip:5555") succeeds, adbd may restart immediately and drop USB ADB.
        try {
            while (true) {
                try {
                    byte[] chunk = stream.read();
                    out.write(chunk);
                } catch (IOException eofOrReset) {
                    break;
                }
            }
        } finally {
            try {
                stream.close();
            } catch (IOException ignored) {
                // Expected when adbd restarts in TCP mode before the close packet completes.
            }
        }
        return new String(out.toByteArray(), StandardCharsets.UTF_8);
    }

    private static boolean isExplicitTcpipError(String reply) {
        if (reply == null || reply.trim().isEmpty()) {
            return false;
        }
        String lower = reply.toLowerCase(Locale.ROOT);
        return (lower.contains("error") || lower.contains("fail"))
                && !lower.contains("restarting");
    }

    private static void postError(Handler mainHandler, Callback callback, String reason) {
        mainHandler.post(() -> callback.onError(reason));
    }
}
