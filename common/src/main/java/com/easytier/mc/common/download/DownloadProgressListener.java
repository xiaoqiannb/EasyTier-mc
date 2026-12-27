package com.easytier.mc.common.download;

/**
 * Receives progress samples while the EasyTier core archive is downloaded and
 * unpacked.
 *
 * <p>The download thread calls {@link #onProgress} at most every few hundred
 * milliseconds (and whenever the mirror or phase changes), so an implementation
 * may simply store the sample. Implementations must not block: they run on the
 * thread that owns the download.
 */
@FunctionalInterface
public interface DownloadProgressListener {

    /** Called with the newest sample; never null. */
    void onProgress(DownloadProgress progress);
}
