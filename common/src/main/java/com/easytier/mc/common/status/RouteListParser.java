package com.easytier.mc.common.status;

import com.easytier.mc.common.json.Json;
import com.easytier.mc.common.json.JsonException;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Converts the JSON emitted by {@code easytier-cli -o json route list} into
 * {@link VirtualDevice}s.
 *
 * <p>Example entry (EasyTier 2.x):
 * <pre>
 * {
 *   "ipv4": "10.144.144.2/24",
 *   "hostname": "alice-pc",
 *   "next_hop_ipv4": "10.144.144.2",
 *   "next_hop_hostname": "DIRECT",
 *   "next_hop_lat": 12.5,
 *   "path_len": 1,
 *   "path_latency": 12
 * }
 * </pre>
 *
 * <p>Only the routing-relevant fields are read; the output of {@code node info}
 * (which contains the network secret) is never parsed here.
 */
public final class RouteListParser {

    private RouteListParser() {
    }

    /** Local device first, then ascending by IPv4 address. */
    private static final Comparator<VirtualDevice> DEVICE_ORDER = (a, b) -> {
        if (a.isLocal() != b.isLocal()) {
            return a.isLocal() ? -1 : 1;
        }
        return Long.compare(ipv4ToLong(a.getIpv4()), ipv4ToLong(b.getIpv4()));
    };

    /**
     * Parses a {@code route list} JSON array.
     *
     * @throws JsonException if the text is not JSON or the root is not an array
     */
    public static List<VirtualDevice> parse(String json) {
        Object root = Json.parse(json);
        if (!(root instanceof List)) {
            throw new JsonException("expected a JSON array of routes");
        }
        Map<String, VirtualDevice> byIp = new LinkedHashMap<>();
        for (Object item : (List<?>) root) {
            if (!(item instanceof Map)) {
                continue;
            }
            VirtualDevice device = toDevice((Map<?, ?>) item);
            if (device != null) {
                byIp.putIfAbsent(device.getIpv4(), device);
            }
        }
        List<VirtualDevice> devices = new ArrayList<>(byIp.values());
        devices.sort(DEVICE_ORDER);
        return Collections.unmodifiableList(devices);
    }

    private static VirtualDevice toDevice(Map<?, ?> route) {
        String ipv4 = normalizeIpv4(asString(route.get("ipv4")));
        if (ipv4 == null) {
            // Relay / foreign-network entries have no IPv4 of their own.
            return null;
        }
        String hostname = sanitizeHostname(asString(route.get("hostname")));
        String nextHopHost = asString(route.get("next_hop_hostname")).trim();
        String nextHopIp = asString(route.get("next_hop_ipv4")).trim();
        double pathLen = asDouble(route.get("path_len"), 0);
        boolean local = "Local".equalsIgnoreCase(nextHopHost)
                || (pathLen <= 0 && (nextHopIp.isEmpty() || "-".equals(nextHopIp)));

        double latency = asDouble(route.get("path_latency"), 0);
        if (latency <= 0) {
            latency = asDouble(route.get("next_hop_lat"), 0);
        }
        return new VirtualDevice(ipv4, hostname, latency > 0 ? latency : -1, local);
    }

    /**
     * Strips the CIDR suffix and validates the dotted-quad form.
     *
     * @return the bare IPv4 address, or null if the value is not a usable address
     */
    static String normalizeIpv4(String raw) {
        if (raw == null) {
            return null;
        }
        String value = raw.trim();
        int slash = value.indexOf('/');
        if (slash >= 0) {
            value = value.substring(0, slash);
        }
        String[] parts = value.split("\\.", -1);
        if (parts.length != 4) {
            return null;
        }
        for (String part : parts) {
            if (part.isEmpty() || part.length() > 3) {
                return null;
            }
            int octet = 0;
            for (int i = 0; i < part.length(); i++) {
                char c = part.charAt(i);
                if (c < '0' || c > '9') {
                    return null;
                }
                octet = octet * 10 + (c - '0');
            }
            if (octet > 255) {
                return null;
            }
        }
        return value;
    }

    private static long ipv4ToLong(String ipv4) {
        String[] parts = ipv4.split("\\.");
        long value = 0;
        for (String part : parts) {
            value = (value << 8) | Integer.parseInt(part);
        }
        return value;
    }

    /**
     * Hostnames come from remote peers, so they are untrusted text: strip
     * Minecraft formatting characters and control characters and bound length.
     */
    private static String sanitizeHostname(String raw) {
        if (raw == null) {
            return "";
        }
        StringBuilder sb = new StringBuilder(raw.length());
        for (int i = 0; i < raw.length() && sb.length() < 64; i++) {
            char c = raw.charAt(i);
            if (c == '\u00a7' || c < 0x20 || c == 0x7f) {
                continue;
            }
            sb.append(c);
        }
        return sb.toString().trim();
    }

    private static String asString(Object value) {
        return value instanceof String ? (String) value : "";
    }

    private static double asDouble(Object value, double fallback) {
        if (value instanceof Number) {
            double d = ((Number) value).doubleValue();
            return Double.isFinite(d) ? d : fallback;
        }
        if (value instanceof String) {
            try {
                double d = Double.parseDouble(((String) value).trim());
                return Double.isFinite(d) ? d : fallback;
            } catch (NumberFormatException ignored) {
                return fallback;
            }
        }
        return fallback;
    }
}
