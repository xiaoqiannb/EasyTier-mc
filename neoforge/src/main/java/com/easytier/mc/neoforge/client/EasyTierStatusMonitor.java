package com.easytier.mc.neoforge.client;

import com.easytier.mc.common.cli.EasyTierCli;
import com.easytier.mc.common.process.CoreLogDoctor;
import com.easytier.mc.common.status.DeviceSnapshot;
import com.easytier.mc.neoforge.EasyTierService;
import com.mojang.logging.LogUtils;
import org.slf4j.Logger;

import java.nio.file.Path;

/**
 * Polls the device list of the running EasyTier core in the background.
 *
 * <p>The title screen overlay calls {@link #tick()} on every frame, which is
 * cheap: at most one {@code easytier-cli} query is in flight and a new one is
 * started at most every {@value #REFRESH_INTERVAL_MS} ms. All process I/O
 * happens on a daemon worker thread, never on the render thread.
 *
 * <p>Results are tagged with the {@link EasyTierService#session()} they were
 * requested for, so a slow answer from a previous core instance (after a
 * restart or stop) is discarded instead of being shown.
 */
public final class EasyTierStatusMonitor {

    private static final Logger LOGGER = LogUtils.getLogger();

    /** How often the device list is refreshed while the title screen is open. */
    private static final long REFRESH_INTERVAL_MS = 3000L;

    /** Upper bound for a single {@code easytier-cli} invocation. */
    private static final long QUERY_TIMEOUT_MS = 3000L;

    /**
     * Never taken on the render thread for a full section: the panel only reads
     * the volatile {@link #snapshot} below, so a slow background query can never
     * stall a frame.
     */
    private static final Object LOCK = new Object();

    /** Latest successful snapshot of the current session, or null. */
    private static volatile DeviceSnapshot snapshot;

    /** Service session the monitor state belongs to. Guarded by LOCK. */
    private static long session = Long.MIN_VALUE;

    /** Earliest time (epoch ms) at which another refresh may start. Guarded by LOCK. */
    private static long nextRefreshAt;

    /** Whether a background query is running. Guarded by LOCK. */
    private static boolean inFlight;

    /** Whether the most recent query failed; used to log only on state changes. Guarded by LOCK. */
    private static boolean failing;

    /** Player-facing diagnosis of the latest failed core start, or NONE. */
    private static volatile CoreLogDoctor.Issue issue = CoreLogDoctor.Issue.NONE;

    /** Next time (epoch ms) the log may be re-read while no core is running. Render thread only. */
    private static long nextIssueCheckAt;

    private EasyTierStatusMonitor() {
    }

    /**
     * Called on the render thread whenever a screen is drawn. Does nothing
     * unless the core is running; otherwise schedules background refreshes.
     */
    public static void tick() {
        EasyTierService service = EasyTierService.get();
        long currentSession = service.session();
        String portal = service.rpcPortal();
        boolean running = portal != null && service.isRunning();
        long now = System.currentTimeMillis();

        if (!running) {
            // The core is not alive: check (at most once a second) whether its last
            // launch failed for a reason we can explain in plain language on screen.
            if (now >= nextIssueCheckAt) {
                nextIssueCheckAt = now + 1000L;
                issue = CoreLogDoctor.diagnose(service.logFile());
            }
        } else if (issue != CoreLogDoctor.Issue.NONE) {
            issue = CoreLogDoctor.Issue.NONE;
        }

        final long targetSession;
        final String targetPortal;
        synchronized (LOCK) {
            if (!running) {
                // Core stopped: forget everything that belonged to the old session.
                snapshot = null;
                session = currentSession;
                nextRefreshAt = 0L;
                failing = false;
                return;
            }
            if (session != currentSession) {
                // A new core instance: drop the old device list and query right away.
                session = currentSession;
                snapshot = null;
                nextRefreshAt = 0L;
                failing = false;
            }
            if (inFlight || now < nextRefreshAt) {
                return;
            }
            inFlight = true;
            nextRefreshAt = now + REFRESH_INTERVAL_MS;
            targetSession = currentSession;
            targetPortal = portal;
        }

        Thread worker = new Thread(() -> refresh(targetSession, targetPortal), "EasyTierMC-status");
        worker.setDaemon(true);
        worker.start();
    }

    /** Latest snapshot of the current core session, or null if none is available yet. */
    public static DeviceSnapshot snapshot() {
        return snapshot;
    }

    /** Diagnosis of the last failed core start (e.g. missing administrator rights). */
    public static CoreLogDoctor.Issue issue() {
        return issue;
    }

    private static void refresh(long targetSession, String portal) {
        DeviceSnapshot result = null;
        Throwable error = null;
        try {
            // Looked up here, not on the render thread: this walks the core directory.
            result = EasyTierCli.queryDevices(EasyTierService.get().cliFile(), portal, QUERY_TIMEOUT_MS);
        } catch (Throwable t) {
            error = t;
        }
        boolean becameAvailable = false;
        boolean becameFailing = false;
        synchronized (LOCK) {
            inFlight = false;
            if (session != targetSession || EasyTierService.get().session() != targetSession) {
                // Stale answer from a previous core instance.
                return;
            }
            if (result != null) {
                snapshot = result;
                if (failing) {
                    failing = false;
                    becameAvailable = true;
                }
            } else if (!failing) {
                failing = true;
                becameFailing = true;
            }
        }
        // Logging happens outside LOCK on purpose: the render thread takes the
        // same lock on every frame, and a blocked log write must never hold it.
        if (becameAvailable) {
            LOGGER.info("EasyTier device list is available again ({} device(s))", result.size());
        } else if (becameFailing) {
            LOGGER.warn("Cannot read the EasyTier device list yet: {}",
                    error == null ? "unknown error" : error.getMessage());
        }
    }
}
