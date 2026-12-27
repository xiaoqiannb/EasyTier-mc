package com.easytier.mc.fabric;

import com.easytier.mc.common.config.EasyTierConfig;
import com.easytier.mc.common.config.LegacyConfigMigration;
import com.easytier.mc.common.config.TomlSerializer;
import com.easytier.mc.common.cli.EasyTierCli;
import com.easytier.mc.common.download.BinaryDownloader;
import com.easytier.mc.common.process.EasyTierProcessManager;
import com.mojang.logging.LogUtils;
import net.fabricmc.loader.api.FabricLoader;
import org.slf4j.Logger;

import java.io.IOException;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.atomic.AtomicLong;
import java.util.regex.Pattern;

/**
 * Singleton that ties the platform-independent EasyTier pieces together and
 * roots them at the Forge config directory
 * ({@code config/easytier/}).
 *
 * <p>Layout:
 * <pre>
 * config/easytier/
 *   network.toml        - the EasyTier config (edited with a text editor)
 *   easytier-core.log   - stdout/stderr of the core process
 *   core/               - extracted EasyTier release (easytier-core(.exe),
 *                         wintun.dll, easytier-cli, ...)
 * </pre>
 *
 * <p>Config changes are hot-reloaded: {@code EasyTierConfigWatcher} notices that
 * {@code network.toml} was saved and calls {@link #reload(String)}, which
 * restarts the core with the new file. If the core immediately dies and reports
 * a configuration error, the previous config text is written back and the core
 * is started again, so a broken edit never leaves the player without a VPN.
 */
public final class EasyTierService {

    /** What came out of the last hot-reload attempt (shown in the title screen panel). */
    public enum ReloadOutcome {
        /** No reload has been attempted yet. */
        NONE,
        /** There was nothing to reload (e.g. the core is not running). */
        SKIPPED,
        /** New config applied and the core restarted. */
        SUCCESS,
        /** The new config was rejected; the previous one was restored. */
        ROLLED_BACK,
        /** The reload failed and the core could not be restarted. */
        FAILED,
        /** {@code autoStart} was turned on and the core was started. */
        STARTED,
        /** {@code autoStart} was turned off and the core was stopped. */
        STOPPED
    }

    private static final Logger LOGGER = LogUtils.getLogger();
    private static final EasyTierService INSTANCE = new EasyTierService();

    /** How long a freshly restarted core is watched for an immediate config-driven exit. */
    private static final long EARLY_EXIT_WATCH_MS = 1500L;

    /** How many bytes of the core log are inspected when looking for a config error. */
    private static final int LOG_TAIL_BYTES = 4096;

    /**
     * Phrases EasyTier prints when it cannot use the given config file. Anything
     * else that makes the core exit (a busy port, a missing TUN device, ...)
     * does not indicate a bad config and must not trigger a rollback.
     */
    private static final Pattern CONFIG_ERROR = Pattern.compile(
            "(?i)(toml|parse|parsing|invalid|unexpected|unknown field|missing field|duplicate key|deserialize)");

    private final EasyTierProcessManager process = new EasyTierProcessManager();
    private final Path baseDir = FabricLoader.getInstance().getConfigDir().resolve("easytier");

    /** Guards {@link #session}; only ever held for a couple of assignments. */
    private final Object sessionLock = new Object();

    /**
     * Serialises the slow preparation of a start (creating the config, downloading
     * the core). Never held while launching the process, and never taken by
     * {@link #stop()} or by the status readers, so a download in progress can be
     * cancelled instantly and never blocks the render thread.
     */
    private final Object prepareLock = new Object();

    /**
     * Serialises the actual process transitions (launch / stop). Only held for
     * short operations, never during a download.
     */
    private final Object lifecycleLock = new Object();

    /**
     * Incremented by every {@link #stop()}. A {@link #start()} that was still
     * preparing (downloading) when a stop arrived notices the change and aborts
     * instead of launching the core afterwards.
     */
    private final AtomicLong cancelEpoch = new AtomicLong();

    /**
     * Incremented whenever the core is started or stopped, so background
     * queries can tell that their result belongs to an older core instance.
     */
    private long session;

    /**
     * Loopback RPC portal of the currently running core (e.g. {@code 127.0.0.1:53211}),
     * or null while the core is stopped. Chosen freshly for every start.
     */
    private volatile String rpcPortal;

    /**
     * Text of the config file the currently running core was started with. Used
     * as the rollback target when a freshly edited config is rejected.
     */
    private volatile String lastGoodConfigText;

    /** Whether a hot reload is in progress (drives the "applying configuration" panel row). */
    private volatile boolean reloading;

    private volatile ReloadOutcome reloadOutcome = ReloadOutcome.NONE;
    private volatile long reloadOutcomeAt;
    private volatile String reloadOutcomeDetail;

    private EasyTierService() {
    }

    public static EasyTierService get() {
        return INSTANCE;
    }

    public Path configDir() {
        return baseDir;
    }

    public Path configFile() {
        return baseDir.resolve("network.toml");
    }

    /** The Forge-side mod options file ({@code autoStart} / {@code easyTierVersion}). */
    public Path commonConfigFile() {
        return FabricLoader.getInstance().getConfigDir().resolve("easytier-common.toml");
    }

    public Path logFile() {
        return baseDir.resolve("easytier-core.log");
    }

    public Path binaryFile() {
        return BinaryDownloader.findBinary(baseDir);
    }

    /** Path of the {@code easytier-cli} helper shipped with the core release. */
    public Path cliFile() {
        return EasyTierCli.findCli(baseDir);
    }

    /** Monotonic id of the current core instance (changes on every start and stop). */
    public long session() {
        synchronized (sessionLock) {
            return session;
        }
    }

    /** RPC portal of the running core, or null when it is not running. */
    public String rpcPortal() {
        return rpcPortal;
    }

    public EasyTierConfig loadConfig() throws IOException {
        return TomlSerializer.read(configFile());
    }

    public void saveConfig(EasyTierConfig config) throws IOException {
        TomlSerializer.write(configFile(), config);
    }

    /** Writes a default {@code network.toml} if none exists yet. */
    public void ensureConfig() throws IOException {
        if (!Files.exists(configFile())) {
            saveConfig(EasyTierConfig.defaults());
            LOGGER.info("Created default EasyTier config at {}", configFile());
        }
        if (LegacyConfigMigration.migrate(configFile())) {
            LOGGER.info("Migrated legacy EasyTier config: no_tun reset from true to false so the virtual adapter is used");
        }
    }

    /**
     * Downloads (if needed) and returns the EasyTier core binary. Serialised with
     * the preparation step of {@link #start()}, so a hot reload triggered by
     * {@code easyTierVersion} cannot race an automatic first start into two
     * concurrent downloads into the same directory.
     */
    public Path ensureBinary(boolean force) throws IOException {
        String version;
        try {
            version = FabricModConfig.easyTierVersion();
        } catch (IllegalStateException e) {
            version = BinaryDownloader.DEFAULT_VERSION;
        }
        return ensureBinary(version, force);
    }

    /**
     * Downloads (if that release is not installed yet) and returns the EasyTier
     * core binary. Used by the config watcher, which knows the version the player
     * just typed into {@code easytier-common.toml} (Forge's own in-memory value
     * may still hold the previous one).
     */
    public Path ensureBinary(String version, boolean force) throws IOException {
        synchronized (prepareLock) {
            if (version == null || version.isEmpty()) {
                version = BinaryDownloader.DEFAULT_VERSION;
            }
            Path binary;
            try {
                // Publish progress for the main-menu overlay while bytes are moving;
                // the status is cleared again as soon as the call returns.
                binary = BinaryDownloader.ensureBinary(baseDir, force, version, EasyTierDownloadStatus::update);
            } finally {
                EasyTierDownloadStatus.clear();
            }
            LOGGER.info("EasyTier core binary ready: {} (release {})", binary, version);
            return binary;
        }
    }

    /**
     * Ensures the config and core binary exist (downloading the core on first
     * use, which can take minutes) and then launches the core.
     *
     * <p>Thread-safety: the slow preparation runs under {@link #prepareLock}
     * only; readers ({@link #isRunning()}, {@link #status()}, {@link #session()})
     * never wait for it, so a first-launch download in the background does not
     * stall the render thread. If {@link #stop()} is called while preparing,
     * the launch is skipped.
     */
    public void start() throws IOException {
        final long epoch;
        final Path binary;
        synchronized (prepareLock) {
            if (process.isRunning()) return;
            epoch = cancelEpoch.get();
            ensureConfig();
            binary = ensureBinary(false);
        }
        synchronized (lifecycleLock) {
            if (process.isRunning()) return;
            if (cancelEpoch.get() != epoch) {
                LOGGER.info("EasyTier start cancelled by a stop request during preparation");
                return;
            }
            // A dedicated, currently free loopback port per start: the core ignores
            // `rpc_portal` in the config file, and its default port 15888 may be in
            // use by another EasyTier instance on this machine.
            String portal = allocateRpcPortal();
            try {
                process.start(binary, configFile(), logFile(), portal);
            } catch (IOException | RuntimeException e) {
                rpcPortal = null;
                throw e;
            }
            rpcPortal = portal;
            synchronized (sessionLock) {
                session++;
            }
            // Remember what the core was started with; this is the rollback target
            // if a later edit turns out to be invalid.
            lastGoodConfigText = readConfigTextQuietly();
            LOGGER.info("EasyTier core started ({}, rpc portal {})", process.status(), portal);
        }
    }

    public void restart() throws IOException {
        stop();
        start();
    }

    /**
     * Stops the core. Never waits for a download that is still in progress: the
     * pending start is cancelled instead. Safe to call from a shutdown hook.
     */
    public void stop() {
        cancelEpoch.incrementAndGet();
        synchronized (lifecycleLock) {
            process.stop();
            rpcPortal = null;
            synchronized (sessionLock) {
                session++;
            }
        }
        LOGGER.info("EasyTier core stopped");
    }

    /**
     * Whether the core process is alive. Cheap and never blocks on a download
     * or on a stop in progress, so it is safe to call on the render thread.
     */
    public boolean isRunning() {
        return process.isRunning();
    }

    /** Short human-readable core status. Safe to call on the render thread. */
    public String status() {
        return process.status();
    }

    // ---------------------------------------------------------------------
    // Hot reload
    // ---------------------------------------------------------------------

    /** Text of the current config file, or null when it does not exist yet. */
    public String readConfigText() throws IOException {
        Path file = configFile();
        if (!Files.exists(file)) {
            return null;
        }
        return new String(Files.readAllBytes(file), StandardCharsets.UTF_8);
    }

    /** The config text the running core was started with (null until the first start). */
    public String lastGoodConfigText() {
        return lastGoodConfigText;
    }

    /** Whether a hot reload is currently running. */
    public boolean isReloading() {
        return reloading;
    }

    public ReloadOutcome reloadOutcome() {
        return reloadOutcome;
    }

    /** Epoch millis at which {@link #reloadOutcome()} was last updated. */
    public long reloadOutcomeAt() {
        return reloadOutcomeAt;
    }

    /** Extra detail about the last reload (may be null); only used in logs. */
    public String reloadOutcomeDetail() {
        return reloadOutcomeDetail;
    }

    /** Marks the start of a reload driven by something other than the config file. */
    public void beginReload() {
        reloading = true;
    }

    /** Marks the end of a reload started with {@link #beginReload()}. */
    public void endReload() {
        reloading = false;
    }

    /** Records the outcome of a reload and logs it at an appropriate level. */
    public void reportReloadOutcome(ReloadOutcome outcome, String detail) {
        reloadOutcome = outcome;
        reloadOutcomeAt = System.currentTimeMillis();
        reloadOutcomeDetail = detail;
        String message = detail == null ? "" : " (" + detail + ")";
        switch (outcome) {
            case SUCCESS:
                LOGGER.info("EasyTier config reloaded{}", message);
                break;
            case STARTED:
                LOGGER.info("EasyTier started{}", message);
                break;
            case STOPPED:
                LOGGER.info("EasyTier stopped{}", message);
                break;
            case ROLLED_BACK:
                LOGGER.warn("EasyTier rejected the new config, previous config restored{}", message);
                break;
            case FAILED:
                LOGGER.warn("EasyTier config reload failed{}", message);
                break;
            default:
                LOGGER.debug("EasyTier reload skipped{}", message);
                break;
        }
    }

    /**
     * Applies a new {@code network.toml} to a running core: stops it, starts it
     * again with the file as it is on disk, and watches briefly for an immediate
     * "bad config" exit. In that case the previously working config text is
     * written back and the core is started once more.
     *
     * @param candidate the new file content (already read by the watcher)
     * @return what happened; the result is also published through
     *         {@link #reloadOutcome()} for the title screen panel
     */
    public ReloadOutcome reload(String candidate) {
        // Reentrant with start(), which also takes prepareLock: the same thread
        // may enter it again, and no download happens while we hold it here.
        synchronized (prepareLock) {
            reloading = true;
            try {
                if (!process.isRunning()) {
                    // Nothing running to apply it to; the next start reads the file.
                    reportReloadOutcome(ReloadOutcome.SKIPPED, "core is not running");
                    return ReloadOutcome.SKIPPED;
                }
                String previous = lastGoodConfigText;
                LOGGER.info("EasyTier config changed on disk, restarting the core");
                stop();
                try {
                    start();
                } catch (Exception e) {
                    LOGGER.error("Failed to restart the EasyTier core after a config change", e);
                    if (previous != null) {
                        restoreConfig(previous);
                        try {
                            start();
                            lastGoodConfigText = previous;
                            reportReloadOutcome(ReloadOutcome.ROLLED_BACK, "restart failed: " + e.getMessage());
                            return ReloadOutcome.ROLLED_BACK;
                        } catch (Exception retry) {
                            LOGGER.error("Failed to restart the EasyTier core with the previous config", retry);
                        }
                    }
                    reportReloadOutcome(ReloadOutcome.FAILED, String.valueOf(e.getMessage()));
                    return ReloadOutcome.FAILED;
                }
                if (coreExitedWithin(EARLY_EXIT_WATCH_MS)) {
                    if (previous != null && !previous.equals(candidate) && logMentionsConfigError()) {
                        LOGGER.warn("EasyTier rejected the new config; restoring the previous one");
                        restoreConfig(previous);
                        try {
                            start();
                            lastGoodConfigText = previous;
                            reportReloadOutcome(ReloadOutcome.ROLLED_BACK, "core rejected the new config");
                            return ReloadOutcome.ROLLED_BACK;
                        } catch (Exception e) {
                            LOGGER.error("Failed to restart the EasyTier core with the previous config", e);
                            reportReloadOutcome(ReloadOutcome.FAILED, String.valueOf(e.getMessage()));
                            return ReloadOutcome.FAILED;
                        }
                    }
                    reportReloadOutcome(ReloadOutcome.FAILED,
                            "core exited right after the restart (" + process.status() + ")");
                    return ReloadOutcome.FAILED;
                }
                lastGoodConfigText = candidate;
                reportReloadOutcome(ReloadOutcome.SUCCESS, null);
                return ReloadOutcome.SUCCESS;
            } finally {
                reloading = false;
            }
        }
    }

    /** Waits up to {@code millis} for the freshly started core to exit by itself. */
    private boolean coreExitedWithin(long millis) {
        Process handle = process.processHandle();
        if (handle == null) {
            return true;
        }
        long deadline = System.currentTimeMillis() + millis;
        while (System.currentTimeMillis() < deadline) {
            if (!handle.isAlive()) {
                return true;
            }
            try {
                Thread.sleep(100L);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return true;
            }
        }
        return false;
    }

    /** Whether the tail of the core log contains a configuration parsing error. */
    private boolean logMentionsConfigError() {
        try {
            Path log = logFile();
            if (!Files.exists(log)) {
                return false;
            }
            byte[] all = Files.readAllBytes(log);
            int from = Math.max(0, all.length - LOG_TAIL_BYTES);
            String tail = new String(all, from, all.length - from, StandardCharsets.UTF_8);
            return CONFIG_ERROR.matcher(tail).find();
        } catch (IOException e) {
            LOGGER.debug("Could not inspect the EasyTier core log: {}", e.getMessage());
            return false;
        }
    }

    private void restoreConfig(String text) {
        try {
            Path file = configFile();
            if (file.getParent() != null) {
                Files.createDirectories(file.getParent());
            }
            Files.write(file, text.getBytes(StandardCharsets.UTF_8));
            LOGGER.info("Restored the previous EasyTier config at {}", file);
        } catch (IOException e) {
            LOGGER.error("Failed to restore the previous EasyTier config", e);
        }
    }

    private String readConfigTextQuietly() {
        try {
            return readConfigText();
        } catch (IOException e) {
            LOGGER.debug("Could not read the EasyTier config: {}", e.getMessage());
            return null;
        }
    }

    /** Reserves a free port on the IPv4 loopback interface for a new core instance. */
    private static String allocateRpcPortal() throws IOException {
        try (ServerSocket socket = new ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"))) {
            return "127.0.0.1:" + socket.getLocalPort();
        }
    }
}
