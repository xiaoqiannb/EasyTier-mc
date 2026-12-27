package com.easytier.mc.neoforge;

import com.easytier.mc.common.download.DownloadProgress;
import com.mojang.logging.LogUtils;
import org.slf4j.Logger;

/**
 * Last known core installation progress.
 *
 * <p>The download happens on a background thread (first launch or hot reload),
 * while the main-menu overlay draws on the render thread. Both sides meet here:
 * the installer publishes immutable {@link DownloadProgress} snapshots through
 * {@link #update}, the overlay reads the newest one with {@link #current()} and
 * never blocks.
 *
 * <p>The status is cleared as soon as the installation finished, failed or was
 * restarted, so {@link #active()} only stays true while bytes are really
 * moving.
 */
public final class EasyTierDownloadStatus {

    private static final Logger LOGGER = LogUtils.getLogger();

    /** Last sample, published by the installing thread. */
    private static volatile DownloadProgress current;
    /** When {@link #current} was published, in {@link System#currentTimeMillis()} milliseconds. */
    private static volatile long updatedAt;
    /** Last progress decile logged, so the log gets one line per 10% instead of dozens. */
    private static int lastLoggedPercent = -10;
    /** Mirror of the last logged sample, used to log mirror switches as well. */
    private static String lastLoggedMirror;

    private EasyTierDownloadStatus() {
    }

    /**
     * Records a progress sample. Called from the installing thread at most a few
     * times per second; never blocks on the render thread.
     */
    public static void update(DownloadProgress progress) {
        if (progress == null) {
            clear();
            return;
        }
        current = progress;
        updatedAt = System.currentTimeMillis();
        if (progress.phase() == DownloadProgress.Phase.DOWNLOADING) {
            int percent = progress.percent();
            String mirror = progress.mirror();
            if (percent >= 0 && (percent >= lastLoggedPercent + 10 || !sameMirror(mirror))) {
                // One line per 10% (and when a fallback mirror takes over) makes
                // the download observable in the log without spamming it.
                lastLoggedPercent = percent - percent % 10;
                lastLoggedMirror = mirror;
                LOGGER.debug("EasyTier core {} download: {}% ({}/{} bytes via {})", progress.version(),
                        percent, progress.received(), progress.total(), mirror);
            }
        } else {
            LOGGER.debug("EasyTier core {} extraction started", progress.version());
            lastLoggedPercent = -10;
            lastLoggedMirror = null;
        }
    }

    private static boolean sameMirror(String mirror) {
        return mirror == null ? lastLoggedMirror == null : mirror.equals(lastLoggedMirror);
    }

    /** Clears the status; called when the installation ends, one way or another. */
    public static void clear() {
        current = null;
        updatedAt = 0L;
        lastLoggedPercent = -10;
        lastLoggedMirror = null;
    }

    /** Newest sample, or null when nothing is being installed right now. */
    public static DownloadProgress current() {
        return current;
    }

    /** True while a core archive is being downloaded or unpacked. */
    public static boolean active() {
        return current != null;
    }

    /** Age of the newest sample in milliseconds; 0 when inactive. */
    public static long ageMillis() {
        return current == null ? 0L : System.currentTimeMillis() - updatedAt;
    }
}
