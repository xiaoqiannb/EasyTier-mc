package com.easytier.mc.common.status;

import java.util.Objects;

/**
 * One device (node) visible in the EasyTier virtual LAN, as reported by the
 * core's route table.
 */
public final class VirtualDevice {

    private final String ipv4;
    private final String hostname;
    private final double latencyMs;
    private final boolean local;

    /**
     * @param ipv4      bare IPv4 address without prefix length (e.g. {@code 10.144.144.2})
     * @param hostname  display name reported by the peer, may be empty
     * @param latencyMs latency in milliseconds, or a negative value when unknown
     * @param local     whether this device is the machine running Minecraft
     */
    public VirtualDevice(String ipv4, String hostname, double latencyMs, boolean local) {
        this.ipv4 = Objects.requireNonNull(ipv4, "ipv4");
        this.hostname = hostname == null ? "" : hostname;
        this.latencyMs = latencyMs;
        this.local = local;
    }

    /** Bare IPv4 address of the device, e.g. {@code 10.144.144.2}. */
    public String getIpv4() {
        return ipv4;
    }

    /** Hostname reported by the device; empty string if it did not report one. */
    public String getHostname() {
        return hostname;
    }

    /** Latency in milliseconds (may be fractional), or a negative value if unknown. */
    public double getLatencyMs() {
        return latencyMs;
    }

    public boolean hasLatency() {
        return latencyMs >= 0;
    }

    /** True if this is the machine running Minecraft. */
    public boolean isLocal() {
        return local;
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof VirtualDevice)) return false;
        VirtualDevice that = (VirtualDevice) o;
        return local == that.local
                && Double.compare(that.latencyMs, latencyMs) == 0
                && ipv4.equals(that.ipv4)
                && hostname.equals(that.hostname);
    }

    @Override
    public int hashCode() {
        return Objects.hash(ipv4, hostname, latencyMs, local);
    }

    @Override
    public String toString() {
        return "VirtualDevice{ipv4='" + ipv4 + "', hostname='" + hostname
                + "', latencyMs=" + latencyMs + ", local=" + local + '}';
    }
}
