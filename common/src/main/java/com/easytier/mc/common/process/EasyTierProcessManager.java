package com.easytier.mc.common.process;

import com.easytier.mc.common.config.EasyTierConfig;
import com.easytier.mc.common.config.TomlSerializer;
import com.easytier.mc.common.platform.Platform;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;

/**
 * Manages the EasyTier core daemon as a child process of Minecraft.
 *
 * <p>EasyTier's core is a native (Rust) binary that requires a TUN/TAP device,
 * so it cannot run fully in-process inside the JVM. This class starts it with
 * the generated {@code --config-file} and provides lifecycle control
 * (start / stop / status), routing its stdout/stderr to a log file.
 */
public final class EasyTierProcessManager {

    /**
     * Volatile so that {@link #processHandle()} can be read without taking the
     * monitor (used by the reload code, which must watch the freshly started
     * process for an early exit while other threads keep querying the status).
     */
    private volatile Process process;
    private Path binary;
    private Path configFile;
    private Path logFile;
    /** Stop-signal file used only while an elevated Windows helper supervises the core. */
    private volatile Path stopFile;
    /** Whether the current launch goes through {@link WindowsElevation}. */
    private volatile boolean elevatedLaunch;

    public EasyTierProcessManager() {
    }

    /**
     * Starts the daemon. No-op if already running.
     *
     * @param rpcPortal loopback address the core must open its management RPC
     *                  portal on, e.g. {@code 127.0.0.1:53211}. Always passed
     *                  explicitly on the command line: the core ignores
     *                  {@code rpc_portal} in the config file and would otherwise
     *                  fall back to EasyTier's default port 15888, which may
     *                  belong to another EasyTier instance on this machine.
     */
    public synchronized void start(Path binary, Path configFile, Path logFile, String rpcPortal) throws IOException {
        if (isRunning()) return;

        this.binary = binary;
        this.configFile = configFile;
        this.logFile = logFile;

        if (logFile.getParent() != null) {
            Files.createDirectories(logFile.getParent());
        }

        boolean windows = Platform.detectOs() == Platform.Os.WINDOWS;
        EasyTierConfig cfg;
        try {
            cfg = TomlSerializer.read(configFile);
        } catch (IOException | RuntimeException e) {
            cfg = new EasyTierConfig();
        }
        boolean alreadyElevated = windows && WindowsElevation.isProcessElevated();
        // TUN mode needs an elevated process on Windows: Wintun refuses to create the
        // adapter otherwise, and EasyTier's own firewall allowlist needs the same rights.
        // Start only the core elevated (one UAC prompt), never the whole game.
        boolean requestElevation = windows && !cfg.noTun && !alreadyElevated;
        // The deliberate opt-out mode (no_tun=true) uses EasyTier's user-space TCP/IP
        // stack as the core recommends, so subnet proxy / KCP proxy do not depend on
        // the Windows Firewall allowlist at all. It does not route normal game traffic.
        boolean useSmoltcp = windows && cfg.noTun;

        Path stopSignal = logFile.toAbsolutePath().resolveSibling("easytier-core.stop");
        Files.deleteIfExists(stopSignal);
        this.stopFile = requestElevation ? stopSignal : null;
        this.elevatedLaunch = requestElevation;

        String marker = "\n" + CoreLogDoctor.LAUNCH_MARKER
                + " (elevated=" + requestElevation + ", smoltcp=" + useSmoltcp + ")\n";
        Files.write(logFile, marker.getBytes(StandardCharsets.UTF_8),
                StandardOpenOption.CREATE, StandardOpenOption.APPEND);

        if (requestElevation) {
            process = WindowsElevation.start(binary, configFile, logFile, rpcPortal, stopSignal);
            return;
        }

        List<String> command = new ArrayList<>();
        command.add(binary.toAbsolutePath().toString());
        command.add("--config-file");
        command.add(configFile.toAbsolutePath().toString());
        command.add("--rpc-portal");
        command.add(rpcPortal);
        if (useSmoltcp) {
            command.add("--use-smoltcp");
            command.add("true");
        }
        ProcessBuilder pb = new ProcessBuilder(command);
        // Merge the daemon's output into the log file.
        pb.redirectOutput(ProcessBuilder.Redirect.appendTo(logFile.toFile()));
        pb.redirectErrorStream(true);

        process = pb.start();
    }

    /**
     * Stops the daemon, waiting briefly for it to exit. The monitor is only
     * held to detach the handle, so status readers on other threads never wait
     * for the exit grace period.
     */
    public void stop() {
        final Process p;
        final Path signal;
        synchronized (this) {
            p = process;
            signal = stopFile;
            process = null;
            stopFile = null;
            elevatedLaunch = false;
        }
        if (p == null) return;
        if (signal != null) {
            // Ask the elevated helper to terminate its core tree gracefully. Plain
            // Process.destroy() cannot stop an elevated process from a normal user JVM.
            try {
                Files.write(signal, "stop\n".getBytes(StandardCharsets.US_ASCII),
                        StandardOpenOption.CREATE, StandardOpenOption.TRUNCATE_EXISTING);
            } catch (IOException e) {
                // Fall through to destroying the outer helper below.
            }
        } else {
            p.destroy();
        }
        try {
            long graceSeconds = signal != null ? 6L : 3L;
            if (!p.waitFor(graceSeconds, TimeUnit.SECONDS)) {
                p.destroyForcibly();
                p.waitFor(2, TimeUnit.SECONDS);
            }
        } catch (InterruptedException e) {
            p.destroyForcibly();
            Thread.currentThread().interrupt();
        }
    }

    /** Whether the daemon process is currently alive. */
    public synchronized boolean isRunning() {
        if (process == null) return false;
        if (!process.isAlive()) {
            process = null;
            return false;
        }
        return true;
    }

    /**
     * The current process handle, or null when none has been started yet.
     * Does not clear a dead handle (unlike {@link #isRunning()}), so callers can
     * inspect {@link Process#exitValue()} of the process that just died.
     */
    public Process processHandle() {
        return process;
    }

    /** Whether the current/last launch used the Windows UAC helper. */
    public boolean isElevatedLaunch() {
        return elevatedLaunch;
    }

    /** Current exit code, or null while still running. */
    public synchronized Integer exitCode() {
        if (process == null || process.isAlive()) return null;
        int code = process.exitValue();
        process = null;
        return code;
    }

    /** A short status description for logs / UI. */
    public synchronized String status() {
        if (process == null) {
            return "stopped";
        }
        if (process.isAlive()) {
            return "running (pid " + process.pid() + ")";
        }
        // Do not clear the handle here so the exit code stays visible to the UI.
        return "stopped (exit code " + process.exitValue() + ")";
    }
}
