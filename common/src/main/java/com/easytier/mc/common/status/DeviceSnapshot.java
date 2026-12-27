package com.easytier.mc.common.status;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** Immutable point-in-time view of the devices visible in the virtual LAN. */
public final class DeviceSnapshot {

    private final long timestampMillis;
    private final List<VirtualDevice> devices;

    public DeviceSnapshot(long timestampMillis, List<VirtualDevice> devices) {
        this.timestampMillis = timestampMillis;
        this.devices = Collections.unmodifiableList(new ArrayList<>(devices));
    }

    public static DeviceSnapshot empty() {
        return new DeviceSnapshot(0L, Collections.<VirtualDevice>emptyList());
    }

    /** Wall-clock time (epoch millis) at which the snapshot was produced. */
    public long getTimestampMillis() {
        return timestampMillis;
    }

    /** Devices, local device first, then ordered by IPv4 address. */
    public List<VirtualDevice> getDevices() {
        return devices;
    }

    public int size() {
        return devices.size();
    }
}
