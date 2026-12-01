package org.scrcpyandroid;

import org.junit.Test;
import org.scrcpyandroid.wifi.UsbToWifiBridge;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

public class UsbToWifiBridgeTest {

    @Test
    public void parseWifiIpv4PrefersWlanOverOthers() {
        String output = ""
                + "1: lo    inet 127.0.0.1/8 scope host\r\n"
                + "2: rmnet_data0    inet 10.64.4.15/28 scope global\r\n"
                + "23: wlan0    inet 192.168.1.50/24 brd 192.168.1.255 scope global wlan0\r\n"
                + "24: tun0    inet 10.8.0.2/24 scope global tun0\r\n";

        assertEquals("192.168.1.50", UsbToWifiBridge.parseWifiIpv4(output));
    }

    @Test
    public void parseWifiIpv4FallsBackToSwlanThenRfc1918() {
        String swlanOutput = ""
                + "1: lo    inet 127.0.0.1/8 scope host\r\n"
                + "10: swlan0    inet 172.20.10.3/28 scope global swlan0\r\n";
        assertEquals("172.20.10.3", UsbToWifiBridge.parseWifiIpv4(swlanOutput));

        String rfc1918Output = ""
                + "1: lo    inet 127.0.0.1/8 scope host\r\n"
                + "5: eth0    inet 10.0.0.15/24 scope global eth0\r\n";
        assertEquals("10.0.0.15", UsbToWifiBridge.parseWifiIpv4(rfc1918Output));
    }

    @Test
    public void parseWifiIpv4ExcludesCellularTunAndDummy() {
        String output = ""
                + "1: lo    inet 127.0.0.1/8 scope host\r\n"
                + "2: rmnet_data0    inet 10.64.4.15/28 scope global\r\n"
                + "3: tun0    inet 10.8.0.2/24 scope global tun0\r\n"
                + "4: dummy0    inet 10.0.0.15/24 scope global dummy0\r\n";
        assertNull(UsbToWifiBridge.parseWifiIpv4(output));
    }

    @Test
    public void parseWifiIpv4ReturnsNullOnEmptyOrLoopbackOnly() {
        assertNull(UsbToWifiBridge.parseWifiIpv4(null));
        assertNull(UsbToWifiBridge.parseWifiIpv4("   "));
        assertNull(UsbToWifiBridge.parseWifiIpv4("1: lo    inet 127.0.0.1/8 scope host"));
        assertNull(UsbToWifiBridge.parseWifiIpv4("2: rmnet_data0    inet 169.254.1.2/16 scope global"));
    }
}
