package com.easytier.mc.common.config;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Minimal TOML reader/writer for the {@link EasyTierConfig} schema.
 *
 * <p>Only the keys used by EasyTier's {@code easytier-core --config-file} are
 * supported: top-level scalars/arrays, one {@code [network_identity]} table,
 * repeated {@code [[peer]]} tables, and one {@code [flags]} table. Unknown keys
 * and sections are preserved as comments-free best effort (they are ignored).
 *
 * <p>Strings support double quotes with the standard escapes
 * ({@code \\ \" \n \t}) and EasyTier-style {@code ${ENV_VAR}} expansion is left
 * untouched (EasyTier expands it at runtime).
 */
public final class TomlSerializer {

    private static final Pattern SECTION = Pattern.compile("^\\s*\\[([A-Za-z0-9_.-]+)\\]\\s*$");
    private static final Pattern ARRAY_OF_TABLES = Pattern.compile("^\\s*\\[\\[([A-Za-z0-9_.-]+)\\]\\]\\s*$");
    private static final Pattern KV = Pattern.compile("^\\s*([A-Za-z0-9_.-]+)\\s*=\\s*(.+?)\\s*$");

    private TomlSerializer() {
    }

    // ---------------------------------------------------------------------
    // Serialization
    // ---------------------------------------------------------------------

    public static String serialize(EasyTierConfig c) {
        StringBuilder sb = new StringBuilder(256);
        sb.append("# EasyTier configuration used by the EasyTier MC mod.\n");
        sb.append("# Edit this file directly with a text editor; saving it restarts the EasyTier core\n");
        sb.append("# automatically (hot reload) - no game restart needed.\n");
        sb.append("# 直接编辑本文件即可，保存后模组会自动重启 EasyTier 核心，无需重启游戏。\n");

        kv(sb, "instance_name", c.instanceName);
        kv(sb, "ipv4", c.ipv4);
        kv(sb, "dhcp", c.dhcp);
        if (c.hostname != null && !c.hostname.isEmpty()) {
            kv(sb, "hostname", c.hostname);
        }
        if (c.listeners != null && !c.listeners.isEmpty()) {
            sb.append("listeners = [");
            for (int i = 0; i < c.listeners.size(); i++) {
                if (i > 0) sb.append(", ");
                sb.append(quote(c.listeners.get(i)));
            }
            sb.append("]\n");
        }
        sb.append('\n');

        sb.append("[network_identity]\n");
        kv(sb, "network_name", c.networkName);
        kv(sb, "network_secret", c.networkSecret == null ? "" : c.networkSecret);
        sb.append('\n');

        if (c.peers != null) {
            for (String peer : c.peers) {
                if (peer == null || peer.trim().isEmpty()) continue;
                sb.append("[[peer]]\n");
                kv(sb, "uri", peer.trim());
                sb.append('\n');
            }
        }

        sb.append("[flags]\n");
        kv(sb, "enable_encryption", c.enableEncryption);
        kv(sb, "enable_ipv6", c.enableIpv6);
        kv(sb, "mtu", c.mtu);
        kv(sb, "multi_thread_count", c.multiThreadCount);
        kv(sb, "no_tun", c.noTun);

        return sb.toString();
    }

    private static void kv(StringBuilder sb, String key, String value) {
        sb.append(key).append(" = ").append(quote(value)).append('\n');
    }

    private static void kv(StringBuilder sb, String key, boolean value) {
        sb.append(key).append(" = ").append(value).append('\n');
    }

    private static void kv(StringBuilder sb, String key, int value) {
        sb.append(key).append(" = ").append(value).append('\n');
    }

    // ---------------------------------------------------------------------
    // Parsing
    // ---------------------------------------------------------------------

    public static EasyTierConfig parse(String text) {
        EasyTierConfig c = EasyTierConfig.defaults();
        if (text == null) return c;

        String currentSection = "";
        boolean inArrayOfTables = false;
        String[] lines = text.split("\\r?\\n");

        for (String raw : lines) {
            String line = stripComment(raw).trim();
            if (line.isEmpty()) continue;

            Matcher mSection = SECTION.matcher(line);
            Matcher mArray = ARRAY_OF_TABLES.matcher(line);
            Matcher mKv = KV.matcher(line);

            if (mArray.matches()) {
                currentSection = mArray.group(1);
                inArrayOfTables = true;
                if ("peer".equals(currentSection)) {
                    // A new peer table: its `uri` is read from the following `uri =` line.
                }
                continue;
            }
            if (mSection.matches()) {
                currentSection = mSection.group(1);
                inArrayOfTables = false;
                continue;
            }
            if (mKv.matches()) {
                String key = mKv.group(1);
                String value = mKv.group(2).trim();

                if (inArrayOfTables && "peer".equals(currentSection) && "uri".equals(key)) {
                    c.peers.add(unquote(value));
                    continue;
                }

                switch (currentSection) {
                    case "":
                        readTopLevel(c, key, value);
                        break;
                    case "network_identity":
                        readIdentity(c, key, value);
                        break;
                    case "flags":
                        readFlags(c, key, value);
                        break;
                    default:
                        // ignore unknown sections (e.g. file_logger / console_logger)
                        break;
                }
            }
        }
        return c;
    }

    private static void readTopLevel(EasyTierConfig c, String key, String value) {
        switch (key) {
            case "instance_name": c.instanceName = unquote(value); break;
            case "ipv4": c.ipv4 = unquote(value); break;
            case "dhcp": c.dhcp = parseBool(value, c.dhcp); break;
            case "hostname": c.hostname = unquote(value); break;
            case "listeners": c.listeners = parseStringArray(value); break;
            default: break;
        }
    }

    private static void readIdentity(EasyTierConfig c, String key, String value) {
        switch (key) {
            case "network_name": c.networkName = unquote(value); break;
            case "network_secret": c.networkSecret = unquote(value); break;
            default: break;
        }
    }

    private static void readFlags(EasyTierConfig c, String key, String value) {
        switch (key) {
            case "enable_encryption": c.enableEncryption = parseBool(value, c.enableEncryption); break;
            case "enable_ipv6": c.enableIpv6 = parseBool(value, c.enableIpv6); break;
            case "mtu": c.mtu = parseInt(value, c.mtu); break;
            case "multi_thread_count": c.multiThreadCount = parseInt(value, c.multiThreadCount); break;
            case "no_tun": c.noTun = parseBool(value, c.noTun); break;
            default: break;
        }
    }

    // ---------------------------------------------------------------------
    // Helpers
    // ---------------------------------------------------------------------

    private static String stripComment(String line) {
        boolean inString = false;
        boolean escaped = false;
        for (int i = 0; i < line.length(); i++) {
            char ch = line.charAt(i);
            if (escaped) { escaped = false; continue; }
            if (ch == '\\' && inString) { escaped = true; continue; }
            if (ch == '"') inString = !inString;
            if (ch == '#' && !inString) return line.substring(0, i);
        }
        return line;
    }

    private static String quote(String value) {
        if (value == null) return "\"\"";
        StringBuilder sb = new StringBuilder(value.length() + 2);
        sb.append('"');
        for (int i = 0; i < value.length(); i++) {
            char ch = value.charAt(i);
            switch (ch) {
                case '\\': sb.append("\\\\"); break;
                case '"': sb.append("\\\""); break;
                case '\n': sb.append("\\n"); break;
                case '\t': sb.append("\\t"); break;
                default: sb.append(ch);
            }
        }
        sb.append('"');
        return sb.toString();
    }

    private static String unquote(String value) {
        if (value == null) return "";
        String v = value.trim();
        if (v.length() >= 2 && v.charAt(0) == '"' && v.charAt(v.length() - 1) == '"') {
            v = v.substring(1, v.length() - 1);
        }
        StringBuilder sb = new StringBuilder(v.length());
        boolean escaped = false;
        for (int i = 0; i < v.length(); i++) {
            char ch = v.charAt(i);
            if (escaped) {
                switch (ch) {
                    case 'n': sb.append('\n'); break;
                    case 't': sb.append('\t'); break;
                    case 'r': sb.append('\r'); break;
                    default: sb.append(ch);
                }
                escaped = false;
            } else if (ch == '\\') {
                escaped = true;
            } else {
                sb.append(ch);
            }
        }
        if (escaped) sb.append('\\');
        return sb.toString();
    }

    private static boolean parseBool(String value, boolean fallback) {
        String v = value.trim();
        if ("true".equalsIgnoreCase(v)) return true;
        if ("false".equalsIgnoreCase(v)) return false;
        return fallback;
    }

    private static int parseInt(String value, int fallback) {
        try {
            return Integer.parseInt(value.trim());
        } catch (NumberFormatException e) {
            return fallback;
        }
    }

    private static List<String> parseStringArray(String value) {
        List<String> result = new ArrayList<>();
        String v = value.trim();
        if (!v.startsWith("[")) return result;
        // Strip outer brackets and split on commas that are not inside quotes.
        v = v.substring(1, v.length() - 1);
        StringBuilder cur = new StringBuilder();
        boolean inString = false;
        boolean escaped = false;
        for (int i = 0; i < v.length(); i++) {
            char ch = v.charAt(i);
            if (escaped) { cur.append(ch); escaped = false; continue; }
            if (ch == '\\' && inString) { cur.append(ch); escaped = true; continue; }
            if (ch == '"') { inString = !inString; cur.append(ch); continue; }
            if (ch == ',' && !inString) {
                addArrayItem(result, cur);
                cur.setLength(0);
                continue;
            }
            cur.append(ch);
        }
        addArrayItem(result, cur);
        return result;
    }

    private static void addArrayItem(List<String> result, StringBuilder cur) {
        String s = cur.toString().trim();
        if (!s.isEmpty()) result.add(unquote(s));
    }

    // ---------------------------------------------------------------------
    // File I/O
    // ---------------------------------------------------------------------

    public static EasyTierConfig read(Path path) throws IOException {
        if (!Files.exists(path)) return EasyTierConfig.defaults();
        return parse(new String(Files.readAllBytes(path), StandardCharsets.UTF_8));
    }

    public static void write(Path path, EasyTierConfig config) throws IOException {
        if (path.getParent() != null) Files.createDirectories(path.getParent());
        Files.write(path, serialize(config).getBytes(StandardCharsets.UTF_8));
    }
}
