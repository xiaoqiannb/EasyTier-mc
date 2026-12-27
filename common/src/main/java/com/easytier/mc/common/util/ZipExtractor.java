package com.easytier.mc.common.util;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/**
 * Extracts EasyTier release archives (whole archive or a single entry), with
 * safeguards against zip-slip (entries that escape the destination directory).
 */
public final class ZipExtractor {

    private ZipExtractor() {
    }

    /**
     * Extracts the entry named {@code entryName} from {@code zipPath} into
     * {@code destFile}. The destination file's parent directory is created if
     * needed. Other entries are skipped.
     *
     * @throws IOException if the entry is missing or the extraction fails
     */
    public static void extract(Path zipPath, String entryName, Path destFile) throws IOException {
        boolean found = false;
        try (ZipInputStream zin = new ZipInputStream(Files.newInputStream(zipPath))) {
            ZipEntry entry;
            while ((entry = zin.getNextEntry()) != null) {
                if (entryName.equals(normalize(entry.getName()))) {
                    found = true;
                    if (destFile.getParent() != null) {
                        Files.createDirectories(destFile.getParent());
                    }
                    try (OutputStream out = Files.newOutputStream(destFile)) {
                        copy(zin, out);
                    }
                    break;
                }
                zin.closeEntry();
            }
        }
        if (!found) {
            throw new IOException("Entry not found in archive: " + entryName);
        }
    }

    /**
     * Extracts every entry of {@code zipPath} into {@code destDir}, preserving
     * the relative directory layout of the archive. Existing files are
     * overwritten. Entries that would escape {@code destDir} (zip-slip) are
     * skipped.
     */
    public static void extractAll(Path zipPath, Path destDir) throws IOException {
        Path root = destDir.toAbsolutePath().normalize();
        Files.createDirectories(root);
        try (ZipInputStream zin = new ZipInputStream(Files.newInputStream(zipPath))) {
            ZipEntry entry;
            while ((entry = zin.getNextEntry()) != null) {
                String name = normalize(entry.getName());
                if (name.isEmpty() || name.startsWith("/") || name.indexOf(':') >= 0) {
                    continue;
                }
                Path target = root.resolve(name).normalize();
                if (!target.startsWith(root)) {
                    continue;
                }
                if (entry.isDirectory() || name.endsWith("/")) {
                    Files.createDirectories(target);
                } else {
                    if (target.getParent() != null) {
                        Files.createDirectories(target.getParent());
                    }
                    try (OutputStream out = Files.newOutputStream(target)) {
                        copy(zin, out);
                    }
                }
                zin.closeEntry();
            }
        }
    }

    private static String normalize(String name) {
        String n = name.replace('\\', '/');
        while (n.startsWith("./")) n = n.substring(2);
        return n;
    }

    private static void copy(InputStream in, OutputStream out) throws IOException {
        byte[] buf = new byte[64 * 1024];
        int n;
        while ((n = in.read(buf)) != -1) {
            out.write(buf, 0, n);
        }
    }

    /**
     * Copies an input stream, reporting to {@code monitor} at most about every
     * 250 ms or 256 KiB so a progress display stays smooth without flooding the
     * listener.
     */
    private static void copy(InputStream in, OutputStream out, TransferMonitor monitor, long total)
            throws IOException {
        byte[] buf = new byte[64 * 1024];
        long copied = 0L;
        long lastReported = 0L;
        long lastReportAt = System.currentTimeMillis();
        if (monitor != null) {
            monitor.bytes(0L, total);
        }
        int n;
        while ((n = in.read(buf)) != -1) {
            out.write(buf, 0, n);
            copied += n;
            if (monitor != null) {
                long now = System.currentTimeMillis();
                if (copied - lastReported >= 256L * 1024L || now - lastReportAt >= 250L) {
                    lastReported = copied;
                    lastReportAt = now;
                    monitor.bytes(copied, total);
                }
            }
        }
        if (monitor != null) {
            monitor.bytes(copied, total);
        }
    }

    /** Download convenience: copy an input stream to a temp file and return it. */
    public static Path streamToTemp(InputStream in, String suffix) throws IOException {
        return streamToTemp(in, suffix, null, -1L);
    }

    /** Receives the number of bytes copied so far (see {@link #streamToTemp}). */
    @FunctionalInterface
    public interface TransferMonitor {
        /**
         * @param copied bytes copied so far
         * @param total  expected total, or a negative value when unknown
         */
        void bytes(long copied, long total);
    }

    /**
     * Download convenience with progress: copy an input stream to a temp file,
     * reporting the transferred byte count to {@code monitor}.
     */
    public static Path streamToTemp(InputStream in, String suffix, TransferMonitor monitor, long total)
            throws IOException {
        Path tmp = Files.createTempFile("easytier-dl-", suffix);
        boolean complete = false;
        try (OutputStream out = Files.newOutputStream(tmp)) {
            copy(in, out, monitor, total);
            complete = true;
            return tmp;
        } finally {
            // A mirror that drops the connection mid-transfer must not leave a
            // truncated archive behind in the temp directory.
            if (!complete) {
                deleteQuietly(tmp);
            }
        }
    }

    public static void deleteQuietly(Path p) {
        try {
            if (p != null) Files.deleteIfExists(p);
        } catch (IOException ignored) {
        }
    }

    public static void copyTo(Path src, Path dest) throws IOException {
        if (dest.getParent() != null) Files.createDirectories(dest.getParent());
        Files.copy(src, dest, StandardCopyOption.REPLACE_EXISTING);
    }
}
