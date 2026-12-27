package com.easytier.mc.neoforge.client;

import com.easytier.mc.common.download.BinaryDownloader;
import com.easytier.mc.neoforge.EasyTierService;
import com.mojang.logging.LogUtils;
import org.slf4j.Logger;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.Objects;

/**
 * Watches the EasyTier files for edits and applies them without restarting the
 * game.
 *
 * <p>Two things are watched:
 * <ul>
 *   <li>{@code config/easytier/network.toml} - on change the running core is
 *       restarted with the new content ({@link EasyTierService#reload(String)}),
 *       and a rejected config is rolled back to the last working one.</li>
 *   <li>{@code config/easytier-common.toml} - changing {@code autoStart} starts
 *       or stops the core accordingly, and changing {@code easyTierVersion}
 *       re-downloads that release and restarts the core.</li>
 * </ul>
 *
 * <p>Detection is a 400 ms stat poll (mtime, size, file key) plus an 800 ms
 * debounce, which is enough for "save in the editor" without pulling in a
 * WatchService: several editors save atomically via a temp file and a rename,
 * and a poll sees that as one change of the path either way. The whole loop
 * runs on its own daemon thread; nothing here touches the render thread.
 *
 * <p>The common config values are parsed straight from the file instead of
 * being read back from Forge's {@code ConfigValue}: Forge reloads its spec
 * asynchronously and drops the update when it cannot back up the file (which
 * happens if another program holds the file open while it is saved), so the
 * file on disk - not Forge's in-memory copy - is treated as the truth here.
 */
public final class EasyTierConfigWatcher {

    private static final Logger LOGGER = LogUtils.getLogger();

    /** How often the two config files are stat-ed. */
    private static final long POLL_INTERVAL_MS = 400L;

    /** Stability window: how long the file must stay unchanged before acting. */
    private static final long DEBOUNCE_MS = 800L;

    /**
     * How many debounce rounds a change may stay unread before it is dropped.
     *
     * <p>Reading a file can fail transiently: Forge reloads its spec at the same
     * moment and Windows refuses to share the file while it does so. A change
     * must therefore never be thrown away on the first failed read - it is
     * retried until the file can be read again, and only dropped (with a log
     * line) once it has been unreadable for {@code MAX_READ_FAILURES} rounds.
     */
    private static final int MAX_READ_FAILURES = 15;

    /** Attempts made inside one round to open a file that may be locked. */
    private static final int READ_ATTEMPTS = 6;

    /** Pause between those attempts. */
    private static final long READ_RETRY_MS = 120L;

    /** How often the thread says (at debug level) that it is still polling. */
    private static final long HEARTBEAT_MS = 30000L;

    private static boolean started;

    private EasyTierConfigWatcher() {
    }

    /** Starts the watcher thread once; further calls are no-ops. */
    public static synchronized void start() {
        if (started) {
            return;
        }
        started = true;
        Thread thread = new Thread(EasyTierConfigWatcher::loop, "EasyTierMC-watch");
        thread.setDaemon(true);
        thread.start();
        LOGGER.info("Watching {} and {} for changes", EasyTierService.get().configFile(),
            EasyTierService.get().commonConfigFile());
    }

    private static void loop() {
        EasyTierService service = EasyTierService.get();
        Path config = service.configFile();
        Path commonConfig = service.commonConfigFile();

        Stamp configStamp = Stamp.of(config);
        Stamp commonStamp = Stamp.of(commonConfig);
        long configChangedAt = 0L;
        long commonChangedAt = 0L;
        int configReadFailures = 0;
        int commonReadFailures = 0;
        String applied = service.lastGoodConfigText();
        CommonSettings lastCommon = CommonSettings.read(commonConfig);
        long lastHeartbeat = System.currentTimeMillis();
        LOGGER.debug("Watcher started; common={}, network={}", commonStamp, configStamp);

        while (!Thread.currentThread().isInterrupted()) {
            if (!sleep(POLL_INTERVAL_MS)) {
                return;
            }
            long now = System.currentTimeMillis();
            try {
                if (now - lastHeartbeat >= HEARTBEAT_MS) {
                    lastHeartbeat = now;
                    LOGGER.debug("Watcher alive; common={}, network={}", commonStamp, configStamp);
                }

                // ---- network.toml --------------------------------------------
                Stamp current = Stamp.of(config);
                if (!Objects.equals(current, configStamp)) {
                    boolean firstAppearance = configStamp == null && applied == null;
                    configStamp = current;
                    if (!firstAppearance) {
                        configChangedAt = now;
                        configReadFailures = 0;
                    }
                }
                if (configChangedAt > 0 && now - configChangedAt >= DEBOUNCE_MS) {
                    String text = readText(config);
                    if (text == null) {
                        configChangedAt = keepWaiting(config, ++configReadFailures);
                    } else {
                        configChangedAt = 0L;
                        configReadFailures = 0;
                        applied = applyConfigChange(service, applied, text);
                    }
                }

                // ---- easytier-common.toml -----------------------------------
                Stamp currentCommon = Stamp.of(commonConfig);
                if (!Objects.equals(currentCommon, commonStamp)) {
                    commonStamp = currentCommon;
                    commonChangedAt = now;
                    commonReadFailures = 0;
                    LOGGER.debug("{} changed on disk", commonConfig.getFileName());
                }
                if (commonChangedAt > 0 && now - commonChangedAt >= DEBOUNCE_MS) {
                    CommonSettings settings = CommonSettings.read(commonConfig);
                    if (settings == null) {
                        commonChangedAt = keepWaiting(commonConfig, ++commonReadFailures);
                    } else {
                        commonChangedAt = 0L;
                        commonReadFailures = 0;
                        if (isIncomplete(lastCommon)) {
                            // The first successful read is the baseline: at startup Forge
                            // rewrites its config files, and reading one of those moments
                            // must not be mistaken for a change by the user. A read that
                            // caught a half-written file (no version line yet) is not a
                            // baseline, otherwise the completed file would look like a
                            // "change to v2.6.4" and start a pointless re-download.
                            LOGGER.debug("Baseline for {}: {}", commonConfig.getFileName(), settings);
                            lastCommon = settings;
                        } else {
                            LOGGER.debug("{}: {} -> {}", commonConfig.getFileName(), lastCommon, settings);
                            applyCommonChange(service, settings, lastCommon);
                            lastCommon = settings;
                        }
                    }
                }
            } catch (RuntimeException e) {
                // A single bad file must not take the watcher down for the rest of the session.
                LOGGER.warn("EasyTier config watcher round failed", e);
            }
        }
    }

    /**
     * Schedules another attempt in {@code DEBOUNCE_MS}, or gives up once the file
     * has been unreadable for too long.
     *
     * @return the new value for the "changed at" timestamp (0 = stop trying)
     */
    private static long keepWaiting(Path path, int failures) {
        if (failures >= MAX_READ_FAILURES) {
            LOGGER.warn("{} stayed unreadable for {} attempts; waiting for the next change", path, failures);
            return 0L;
        }
        return System.currentTimeMillis();
    }

    /**
     * Reads a text file, retrying for a moment when another program (Forge's
     * own config watcher, or the editor that just saved) still holds it open.
     *
     * @return the file content, or null when it could not be read at all
     */
    private static String readText(Path path) {
        IOException last = null;
        for (int attempt = 0; attempt < READ_ATTEMPTS; attempt++) {
            try {
                return new String(Files.readAllBytes(path), StandardCharsets.UTF_8);
            } catch (IOException | SecurityException e) {
                last = e instanceof IOException ? (IOException) e : new IOException(e);
                if (!sleep(READ_RETRY_MS)) {
                    return null;
                }
            }
        }
        LOGGER.debug("Could not read {} yet: {}", path, last == null ? "unknown error" : last.getMessage());
        return null;
    }

    /** Applies a change of {@code easytier-common.toml}, in priority order. */
    private static void applyCommonChange(EasyTierService service, CommonSettings settings, CommonSettings previous) {
        boolean autoStartChanged = settings.autoStart != null
            && (previous == null || !settings.autoStart.equals(previous.autoStart));
        boolean versionChanged = settings.version != null && !settings.version.isEmpty()
            && (previous == null || !settings.version.equals(previous.version));

        if (versionChanged) {
            applyVersionChange(service, settings.version);
            return;
        }
        if (autoStartChanged) {
            applyAutoStartChange(service, settings.autoStart);
        }
    }

    /**
     * Applies the current content of {@code network.toml} to the core.
     *
     * @return the config text the core is now running with
     */
    private static String applyConfigChange(EasyTierService service, String applied, String text) {
        if (text == null || text.trim().isEmpty()) {
            LOGGER.warn("{} is empty or missing; keeping the running core as it is", service.configFile());
            service.reportReloadOutcome(EasyTierService.ReloadOutcome.SKIPPED, "empty config file");
            return applied;
        }
        if (applied != null && text.equals(applied)) {
            LOGGER.debug("{} was touched but its content did not change", service.configFile());
            return applied;
        }
        EasyTierService.ReloadOutcome outcome = service.reload(text);
        if (outcome == EasyTierService.ReloadOutcome.FAILED) {
            LOGGER.warn("The new config could not be applied; {} is still the file on disk", service.configFile());
        }
        return service.lastGoodConfigText();
    }

    /** {@code easyTierVersion} changed: fetch that release and restart the core. */
    private static void applyVersionChange(EasyTierService service, String version) {
        String installed = BinaryDownloader.installedVersion(service.configDir());
        if (installed != null && installed.equals(version)) {
            LOGGER.info("EasyTier {} is already installed", version);
            return;
        }
        boolean wasRunning = service.isRunning();
        service.beginReload();
        try {
            LOGGER.info("Installing EasyTier {} (this can take a few minutes)", version);
            // Not forced: ensureBinary skips the download when that release is
            // already on disk, and only fetches it when the version really differs.
            Path binary = service.ensureBinary(version, false);
            LOGGER.info("EasyTier switched to {} ({})", version, binary);
            if (wasRunning) {
                service.restart();
            }
            service.reportReloadOutcome(EasyTierService.ReloadOutcome.SUCCESS, "version " + version);
        } catch (IOException | RuntimeException e) {
            LOGGER.warn("Failed to switch EasyTier to {}: {}", version, e.toString());
            service.reportReloadOutcome(EasyTierService.ReloadOutcome.FAILED, "version " + version);
        } finally {
            service.endReload();
        }
    }

    /** Whether a parsed snapshot is too incomplete to serve as the baseline. */
    private static boolean isIncomplete(CommonSettings settings) {
        return settings == null || settings.version == null || settings.version.isEmpty();
    }

    /** {@code autoStart} changed: start or stop the core right away. */
    private static void applyAutoStartChange(EasyTierService service, boolean autoStart) {
        service.beginReload();
        try {
            if (autoStart) {
                if (!service.isRunning()) {
                    service.start();
                    service.reportReloadOutcome(EasyTierService.ReloadOutcome.STARTED, "autoStart enabled");
                }
            } else if (service.isRunning()) {
                service.stop();
                service.reportReloadOutcome(EasyTierService.ReloadOutcome.STOPPED, "autoStart disabled");
            }
        } catch (IOException | RuntimeException e) {
            LOGGER.warn("Could not apply autoStart={}: {}", autoStart, e.toString());
            service.reportReloadOutcome(EasyTierService.ReloadOutcome.FAILED, "autoStart " + autoStart);
        } finally {
            service.endReload();
        }
    }

    /** @return false if the thread was interrupted */
    private static boolean sleep(long millis) {
        try {
            Thread.sleep(millis);
            return true;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return false;
        }
    }

    /**
     * The two settings of {@code easytier-common.toml} this mod reacts to, read
     * from the file itself. Unknown or malformed values are left null so they
     * never trigger an action.
     */
    private static final class CommonSettings {
        private final Boolean autoStart;
        private final String version;

        private CommonSettings(Boolean autoStart, String version) {
            this.autoStart = autoStart;
            this.version = version;
        }

        static CommonSettings read(Path path) {
            String text = readText(path);
            if (text == null) {
                return null;
            }
            Boolean autoStart = null;
            String version = null;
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
                        autoStart = Boolean.TRUE;
                    } else if ("false".equalsIgnoreCase(value)) {
                        autoStart = Boolean.FALSE;
                    }
                } else if ("easyTierVersion".equals(key)) {
                    version = unquote(value);
                }
            }
            return new CommonSettings(autoStart, version);
        }

        @Override
        public String toString() {
            return "autoStart=" + autoStart + ", easyTierVersion=" + version;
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
    }

    /**
     * Identity of a file as seen by {@code stat}: modification time, size and
     * file key. A null stamp means the file does not exist.
     */
    private static final class Stamp {
        private final long modified;
        private final long size;
        private final Object key;

        private Stamp(long modified, long size, Object key) {
            this.modified = modified;
            this.size = size;
            this.key = key;
        }

        static Stamp of(Path path) {
            try {
                BasicFileAttributes attributes = Files.readAttributes(path, BasicFileAttributes.class);
                return new Stamp(attributes.lastModifiedTime().toMillis(), attributes.size(), attributes.fileKey());
            } catch (IOException | SecurityException e) {
                return null;
            }
        }

        @Override
        public boolean equals(Object other) {
            if (this == other) {
                return true;
            }
            if (!(other instanceof Stamp)) {
                return false;
            }
            Stamp that = (Stamp) other;
            return modified == that.modified && size == that.size && Objects.equals(key, that.key);
        }

        @Override
        public int hashCode() {
            return Objects.hash(modified, size, key);
        }

        @Override
        public String toString() {
            return modified + "/" + size;
        }
    }
}
