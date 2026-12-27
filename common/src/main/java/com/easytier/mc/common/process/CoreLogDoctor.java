package com.easytier.mc.common.process;

import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;

/**
 * Turns the core's raw startup log into a short, player-facing diagnosis.
 *
 * <p>Only the part written since the most recent launch marker is inspected, so
 * a failure from an older run never sticks to a core that was started later.
 * The original EasyTier log is never edited or truncated: it stays available
 * for bug reports, while the game can show a localized hint instead of asking
 * players to read (or even find) the log file.
 */
public final class CoreLogDoctor {

    /** Written by the launcher immediately before every start. ASCII on purpose. */
    public static final String LAUNCH_MARKER = "[EasyTierMC] Launching EasyTier core";

    /** Written by the elevation helper when the player declines the UAC prompt. */
    public static final String ELEVATION_DECLINED_MARKER = "[EasyTierMC] Administrator permission was declined";

    private static final int TAIL_BYTES = 16384;

    public enum Issue {
        /** Nothing to report. */
        NONE,
        /** TUN mode was started without administrator rights: adapter creation was refused. */
        ADMIN_REQUIRED,
        /** The UAC prompt was cancelled or could not be shown. */
        ELEVATION_DECLINED
    }

    private CoreLogDoctor() {
    }

    /** Diagnoses a failed core start from the log file; returns {@link Issue#NONE} when unsure. */
    public static Issue diagnose(Path logFile) {
        try {
            if (logFile == null || !Files.exists(logFile)) {
                return Issue.NONE;
            }
            return classify(readTail(logFile));
        } catch (IOException | RuntimeException e) {
            return Issue.NONE;
        }
    }

    /** Classifies the tail of the log. Public for tests and for callers that already hold the text. */
    public static Issue classify(String logTail) {
        if (logTail == null || logTail.isEmpty()) {
            return Issue.NONE;
        }
        int marker = logTail.lastIndexOf(LAUNCH_MARKER);
        String latestRun = marker >= 0 ? logTail.substring(marker) : logTail;
        if (latestRun.contains(ELEVATION_DECLINED_MARKER)) {
            return Issue.ELEVATION_DECLINED;
        }
        // Wintun: "Failed to create adapter" (EasyTier wraps it as "rust tun error").
        // Earlier releases also logged "Failed to add Easytier to firewall allowlist ... 拒绝访问 / Access is denied".
        // Compared case-insensitively: the wording varies between core releases.
        String lower = latestRun.toLowerCase(Locale.ROOT);
        if (lower.contains("failed to create adapter")
                || lower.contains("failed to create wintun")
                || lower.contains("failed to add easytier to firewall allowlist")
                || lower.contains("failed to configure windows firewall for interface")) {
            return Issue.ADMIN_REQUIRED;
        }
        return Issue.NONE;
    }

    private static String readTail(Path logFile) throws IOException {
        try (RandomAccessFile raf = new RandomAccessFile(logFile.toFile(), "r")) {
            long length = raf.length();
            long from = Math.max(0L, length - TAIL_BYTES);
            byte[] buffer = new byte[(int) (length - from)];
            raf.seek(from);
            raf.readFully(buffer);
            return new String(buffer, StandardCharsets.UTF_8);
        }
    }
}
