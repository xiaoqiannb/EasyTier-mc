package com.easytier.mc.common.download;

/**
 * One sample of the core installation progress, handed to a
 * {@link DownloadProgressListener} while {@link BinaryDownloader} works.
 *
 * <p>Instances are immutable snapshots: the download thread creates one and
 * forgets about it, so a UI thread can keep the last one without locking.
 */
public final class DownloadProgress {

    /** Which stage of the installation is running. */
    public enum Phase {
        /** Bytes are being fetched from a mirror. */
        DOWNLOADING,
        /** The archive is being unpacked into the core folder. */
        EXTRACTING
    }

    private final Phase phase;
    private final String version;
    private final String mirror;
    private final long received;
    private final long total;

    public DownloadProgress(Phase phase, String version, String mirror, long received, long total) {
        this.phase = phase;
        this.version = version;
        this.mirror = mirror;
        this.received = received;
        this.total = total;
    }

    /** A {@link Phase#DOWNLOADING} sample. {@code total <= 0} means "length unknown". */
    public static DownloadProgress downloading(String version, String mirror, long received, long total) {
        return new DownloadProgress(Phase.DOWNLOADING, version, mirror, Math.max(0L, received), total);
    }

    /** An {@link Phase#EXTRACTING} sample (no byte counts available). */
    public static DownloadProgress extracting(String version) {
        return new DownloadProgress(Phase.EXTRACTING, version, null, 0L, -1L);
    }

    public Phase phase() {
        return phase;
    }

    /** Release being installed, e.g. {@code v2.6.4}. */
    public String version() {
        return version;
    }

    /** Host of the mirror currently serving the archive, or null when unknown. */
    public String mirror() {
        return mirror;
    }

    /** Bytes fetched so far. */
    public long received() {
        return received;
    }

    /** Expected total bytes, or a negative value when the server did not say. */
    public long total() {
        return total;
    }

    /**
     * Download percentage in {@code 0..100}.
     *
     * @return -1 when the total size is unknown, so callers can draw an
     *         indeterminate bar instead of a misleading one.
     */
    public int percent() {
        if (total <= 0) {
            return -1;
        }
        long percent = received * 100L / total;
        return (int) Math.max(0L, Math.min(100L, percent));
    }

    @Override
    public String toString() {
        return phase + " " + version + (mirror == null ? "" : " via " + mirror)
                + " " + received + "/" + (total <= 0 ? "?" : Long.toString(total));
    }
}
