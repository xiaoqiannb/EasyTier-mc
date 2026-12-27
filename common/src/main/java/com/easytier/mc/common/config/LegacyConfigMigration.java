package com.easytier.mc.common.config;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * One-time, upgrade-only migration for {@code network.toml}.
 *
 * <p>EasyTier MC 1.4.0 and earlier wrote {@code no_tun = true} into every
 * generated config. That is the wrong mode for Minecraft: without the OS
 * virtual adapter the game's traffic is never routed into the virtual LAN, and
 * on Windows players were left with a firewall warning they could neither
 * understand nor fix. From 1.5.0 the default is {@code no_tun = false}, but an
 * existing config file would otherwise keep the old value forever.
 *
 * <p>On first start with 1.5.0 or newer the flag is switched to {@code false}
 * once, by editing only that single value in place (comments, formatting and
 * keys this mod does not know about are left untouched). A marker file records
 * that the migration ran, so a player who deliberately sets {@code no_tun = true}
 * afterwards keeps that choice on every later start.
 */
public final class LegacyConfigMigration {

    /** Marker created next to {@code network.toml} after the one-time migration. */
    public static final String MARKER_FILE = ".tun-default-migrated";

    private static final Pattern NO_TUN_IN_FLAGS =
            Pattern.compile("^(\\s*no_tun\\s*=\\s*)(true|\"true\"|'true')(\\s*(?:#.*)?)$",
                    Pattern.CASE_INSENSITIVE);

    private LegacyConfigMigration() {
    }

    /**
     * Applies the migration if it has not run yet for this config directory.
     *
     * @return {@code true} if the file was rewritten (legacy {@code no_tun = true}
     *         was reset to {@code false}); {@code false} when nothing needed changing
     */
    public static boolean migrate(Path configFile) throws IOException {
        if (configFile == null || !Files.exists(configFile) || configFile.getParent() == null) {
            return false;
        }
        Path marker = configFile.getParent().resolve(MARKER_FILE);
        if (Files.exists(marker)) {
            return false;
        }
        EasyTierConfig parsed;
        try {
            parsed = TomlSerializer.read(configFile);
        } catch (IOException | RuntimeException e) {
            // Let the normal config handling report the broken file; try again next start.
            return false;
        }
        boolean changed = false;
        if (parsed.noTun) {
            changed = rewriteNoTunFlag(configFile);
        }
        if (!Files.exists(marker)) {
            String note = changed
                    ? "1.5.0: legacy no_tun = true in [flags] reset to false once so the virtual adapter is used.\n"
                    + "Set no_tun = true again to opt out (the user-space stack is then used on Windows without admin rights).\n"
                    : "1.5.0: config already used the tun default; nothing to migrate.\n";
            Files.write(marker, note.getBytes(StandardCharsets.UTF_8), StandardOpenOption.CREATE_NEW);
        }
        return changed;
    }

    /** Replaces only the value on {@code no_tun = true} lines inside the {@code [flags]} table. */
    private static boolean rewriteNoTunFlag(Path configFile) throws IOException {
        String original = new String(Files.readAllBytes(configFile), StandardCharsets.UTF_8);
        String[] lines = original.split("\\r?\\n", -1);
        String section = "";
        boolean changed = false;
        for (int i = 0; i < lines.length; i++) {
            String trimmed = lines[i].trim();
            if (trimmed.startsWith("[")) {
                int end = trimmed.indexOf(']');
                section = end > 0 ? trimmed.substring(1, end).trim() : "";
                continue;
            }
            if (!"flags".equals(section)) {
                continue;
            }
            Matcher m = NO_TUN_IN_FLAGS.matcher(lines[i]);
            if (m.matches()) {
                lines[i] = m.group(1) + "false" + m.group(3);
                changed = true;
            }
        }
        if (changed) {
            String updated = String.join(System.lineSeparator(), lines);
            Files.write(configFile, updated.getBytes(StandardCharsets.UTF_8),
                    StandardOpenOption.TRUNCATE_EXISTING, StandardOpenOption.WRITE);
        }
        return changed;
    }
}
