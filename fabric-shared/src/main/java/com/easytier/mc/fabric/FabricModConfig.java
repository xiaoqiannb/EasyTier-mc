package com.easytier.mc.fabric;

import com.easytier.mc.common.download.BinaryDownloader;
import com.mojang.logging.LogUtils;
import net.fabricmc.loader.api.FabricLoader;
import org.slf4j.Logger;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * Loader-level settings for the Fabric port. Fabric has no built-in TOML config
 * system, so the same two top-level keys that Forge/NeoForge generate in
 * {@code config/easytier-common.toml} are read directly by the mod:
 *
 * <pre>
 * autoStart = true
 * easyTierVersion = "v2.6.4"
 * </pre>
 *
 * <p>The file is created with defaults if absent and watched by
 * {@code EasyTierConfigWatcher}, so editing it hot-reloads the core just like on
 * the Forge and NeoForge builds. The EasyTier network config stays in
 * {@code config/easytier/network.toml}.
 */
public final class FabricModConfig {

    private static final Logger LOGGER = LogUtils.getLogger();
    private static final Object LOCK = new Object();

    private static final String DEFAULT_CONTENT = ""
            + "# EasyTier MC - Fabric settings\n"
            + "# Start the EasyTier client automatically when the game has loaded. Default: true.\n"
            + "# 启动游戏后自动启动 EasyTier 客户端，默认开启。\n"
            + "autoStart = true\n"
            + "\n"
            + "# EasyTier release to download (leading 'v', e.g. v2.6.4).\n"
            + "# 自动下载的 EasyTier 版本号（带 v 前缀）。\n"
            + "easyTierVersion = \"" + BinaryDownloader.DEFAULT_VERSION + "\"\n";

    private FabricModConfig() {
    }

    public static Path configFile() {
        return FabricLoader.getInstance().getConfigDir().resolve("easytier-common.toml");
    }

    /** Creates the settings file with defaults when it does not exist yet. */
    public static void ensureFile() {
        synchronized (LOCK) {
            Path file = configFile();
            try {
                if (!Files.exists(file)) {
                    Files.createDirectories(file.getParent());
                    Files.write(file, DEFAULT_CONTENT.getBytes(StandardCharsets.UTF_8));
                    LOGGER.info("Created default EasyTier settings at {}", file.toAbsolutePath());
                }
            } catch (IOException | RuntimeException e) {
                LOGGER.warn("Could not create EasyTier settings {}: {}", file, e.toString());
            }
        }
    }

    public static boolean autoStart() {
        return read().autoStart;
    }

    public static String easyTierVersion() {
        return read().version;
    }

    private static Settings read() {
        ensureFile();
        boolean autoStart = true;
        String version = BinaryDownloader.DEFAULT_VERSION;
        try {
            String text = new String(Files.readAllBytes(configFile()), StandardCharsets.UTF_8);
            for (String raw : text.split("\\r?\\n")) {
                String line = stripComment(raw).trim();
                int equals = line.indexOf('=');
                if (equals <= 0) {
                    continue;
                }
                String key = line.substring(0, equals).trim();
                String value = line.substring(equals + 1).trim();
                if ("autoStart".equals(key)) {
                    if ("true".equalsIgnoreCase(value)) {
                        autoStart = true;
                    } else if ("false".equalsIgnoreCase(value)) {
                        autoStart = false;
                    }
                } else if ("easyTierVersion".equals(key)) {
                    String unquoted = unquote(value);
                    if (!unquoted.isEmpty()) {
                        version = unquoted;
                    }
                }
            }
        } catch (IOException | RuntimeException e) {
            LOGGER.warn("Could not read EasyTier settings {}, using defaults: {}", configFile(), e.toString());
        }
        return new Settings(autoStart, version);
    }

    private static String stripComment(String line) {
        boolean inString = false;
        for (int i = 0; i < line.length(); i++) {
            char ch = line.charAt(i);
            if (ch == '"') {
                inString = !inString;
            } else if (ch == '#' && !inString) {
                return line.substring(0, i);
            }
        }
        return line;
    }

    private static String unquote(String value) {
        String trimmed = value.trim();
        if (trimmed.length() >= 2 && trimmed.charAt(0) == '"' && trimmed.charAt(trimmed.length() - 1) == '"') {
            return trimmed.substring(1, trimmed.length() - 1);
        }
        return trimmed;
    }

    private static final class Settings {
        private final boolean autoStart;
        private final String version;

        private Settings(boolean autoStart, String version) {
            this.autoStart = autoStart;
            this.version = version;
        }
    }
}