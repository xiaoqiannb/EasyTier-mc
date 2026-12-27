package com.easytier.mc.common.config;

import java.util.ArrayList;
import java.util.List;

/**
 * In-memory model of the EasyTier daemon configuration ({@code network.toml}).
 *
 * <p>Mirrors the TOML structure accepted by {@code easytier-core --config-file}:
 * <pre>
 * instance_name = "default"
 * ipv4 = "10.144.144.1"
 * dhcp = true
 * listeners = ["tcp://0.0.0.0:11010", "udp://0.0.0.0:11010"]
 *
 * [network_identity]
 * network_name = "default"
 * network_secret = "..."
 *
 * [[peer]]
 * uri = "tcp://host:11010"
 *
 * [flags]
 * enable_encryption = true
 * enable_ipv6 = false
 * mtu = 1400
 * multi_thread_count = 4
 * no_tun = false
 * </pre>
 */
public class EasyTierConfig {

    public String instanceName = "default";
    public String ipv4 = "10.144.144.1";
    public boolean dhcp = true;
    public String hostname = "";
    public List<String> listeners = new ArrayList<>();

    public String networkName = "default";
    public String networkSecret = "";

    /** Peer URIs (each entry becomes a {@code [[peer]]} table with a {@code uri} field). */
    public List<String> peers = new ArrayList<>();

    public boolean enableEncryption = true;
    public boolean enableIpv6 = false;
    public int mtu = 1400;
    public int multiThreadCount = 4;

    /**
     * Whether the core must run without a TUN/TAP adapter ({@code no_tun}).
     *
     * <p>Minecraft connects to peers' virtual LAN addresses ({@code 10.144.144.x})
     * through the operating system's ordinary TCP/IP stack, so the game only
     * becomes reachable over EasyTier when the core creates the virtual adapter:
     * this therefore defaults to {@code false}. On Windows the mod requests
     * administrator rights (UAC) for the core when TUN is enabled, because both
     * adapter creation and the firewall allowlist require elevation.
     *
     * <p>Set it to {@code true} only for advanced, no-routing setups (subnet
     * proxy, port forwarding, device-list-only use); the core then runs as a
     * normal user with EasyTier's user-space TCP/IP stack and creates no adapter.
     */
    public boolean noTun = false;

    public EasyTierConfig() {
        listeners.add("tcp://0.0.0.0:11010");
        listeners.add("udp://0.0.0.0:11010");
    }

    public static EasyTierConfig defaults() {
        return new EasyTierConfig();
    }
}
