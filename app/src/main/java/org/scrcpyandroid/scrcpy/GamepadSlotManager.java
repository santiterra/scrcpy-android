package org.scrcpyandroid.scrcpy;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Manages up to MAX_SLOTS = 4 UHID gamepad slots (IDs 3..6), mapping physical
 * deviceIds to slot indices and UHID IDs.
 */
public final class GamepadSlotManager {
    public static final int MAX_SLOTS = 4;
    public static final int BASE_HID_ID = 3;

    private final int[] deviceToSlot = new int[MAX_SLOTS];
    private final Map<Integer, Integer> deviceToHidMap = new HashMap<>();
    private final Map<Integer, Integer> hidToDeviceMap = new HashMap<>();

    public GamepadSlotManager() {
        for (int i = 0; i < MAX_SLOTS; i++) {
            deviceToSlot[i] = -1;
        }
    }

    public synchronized int assignSlot(int deviceId) {
        if (deviceId == -1) {
            return -1;
        }
        if (deviceToHidMap.containsKey(deviceId)) {
            return deviceToHidMap.get(deviceId);
        }
        for (int i = 0; i < MAX_SLOTS; i++) {
            if (deviceToSlot[i] == -1) {
                deviceToSlot[i] = deviceId;
                int hidId = BASE_HID_ID + i;
                deviceToHidMap.put(deviceId, hidId);
                hidToDeviceMap.put(hidId, deviceId);
                return hidId;
            }
        }
        return -1;
    }

    public synchronized int releaseDevice(int deviceId) {
        Integer hidId = deviceToHidMap.remove(deviceId);
        if (hidId == null) {
            return -1;
        }
        hidToDeviceMap.remove(hidId);
        int slotIndex = hidId - BASE_HID_ID;
        if (slotIndex >= 0 && slotIndex < MAX_SLOTS) {
            if (deviceToSlot[slotIndex] == deviceId) {
                deviceToSlot[slotIndex] = -1;
            }
        }
        return hidId;
    }

    public synchronized int getHidId(int deviceId) {
        Integer hidId = deviceToHidMap.get(deviceId);
        return hidId != null ? hidId : -1;
    }

    public synchronized int getDeviceIdForHid(int hidId) {
        Integer deviceId = hidToDeviceMap.get(hidId);
        return deviceId != null ? deviceId : -1;
    }

    public synchronized int getActiveCount() {
        return deviceToHidMap.size();
    }

    public synchronized List<Integer> releaseAll() {
        List<Integer> releasedHidIds = new ArrayList<>(hidToDeviceMap.keySet());
        deviceToHidMap.clear();
        hidToDeviceMap.clear();
        for (int i = 0; i < MAX_SLOTS; i++) {
            deviceToSlot[i] = -1;
        }
        return releasedHidIds;
    }
}
