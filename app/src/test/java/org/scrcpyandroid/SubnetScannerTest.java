package org.scrcpyandroid;

import org.junit.Test;
import org.scrcpyandroid.wifi.SubnetScanner;

import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

public class SubnetScannerTest {

    @Test
    public void enumerateIpv4TargetsSubnet24() {
        List<String> targets = SubnetScanner.enumerateIpv4Targets("192.168.1.42", 24);
        assertEquals(253, targets.size());
        assertTrue(!targets.contains("192.168.1.0"));
        assertTrue(!targets.contains("192.168.1.255"));
        assertTrue(!targets.contains("192.168.1.42"));
        assertEquals("192.168.1.1", targets.get(0));
        assertEquals("192.168.1.254", targets.get(targets.size() - 1));
    }

    @Test
    public void enumerateIpv4TargetsCapsLargePrefixTo24() {
        List<String> targets = SubnetScanner.enumerateIpv4Targets("10.0.5.10", 16);
        assertEquals(253, targets.size());
        assertEquals("10.0.5.1", targets.get(0));
        assertEquals("10.0.5.254", targets.get(targets.size() - 1));
    }

    @Test
    public void enumerateIpv4TargetsSubnet26() {
        List<String> targets = SubnetScanner.enumerateIpv4Targets("192.168.1.5", 26);
        assertEquals(61, targets.size());
        assertEquals("192.168.1.1", targets.get(0));
        assertEquals("192.168.1.62", targets.get(targets.size() - 1));
        assertTrue(!targets.contains("192.168.1.5"));
    }

    @Test
    public void enumerateIpv4TargetsRejectsInvalidAndLoopback() {
        assertTrue(SubnetScanner.enumerateIpv4Targets("127.0.0.1", 24).isEmpty());
        assertTrue(SubnetScanner.enumerateIpv4Targets(null, 24).isEmpty());
        assertTrue(SubnetScanner.enumerateIpv4Targets("invalid-ip", 24).isEmpty());
    }
}
