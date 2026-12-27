package com.easytier.mc.common.download;

import com.easytier.mc.common.platform.Platform;
import com.easytier.mc.common.util.ZipExtractor;

import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermission;
import java.util.Set;

/**
 * Downloads the EasyTier core binary for the host platform into the mod's
 * config directory, with automatic fallback through a list of GitHub mirrors
 * (in case GitHub itself is unreachable).
 *
 * <p>Uses only {@code java.net.HttpURLConnection} so it works anywhere the JVM
 * runs, without native TLS drivers (Schannel) issues.
 */
public final class BinaryDownloader {

    /** EasyTier release to download (asset name uses the leading 'v'). */
    public static final String DEFAULT_VERSION = "v2.6.4";

    private static final String GITHUB_RELEASE =
            "https://github.com/EasyTier/Easytier/releases/download/";

    /** Name of the sub-folder (inside the mod's config folder) holding the extracted release. */
    public static final String CORE_DIR = "core";

    /**
     * Prefix mirrors tried in order. Empty string means the direct GitHub URL.
     * The mirrors are prefix-style proxies: {@code <mirror><full github url>}.
     */
    private static final String[] MIRRORS = {
            "",                                   // direct GitHub
            "https://gh-proxy.com/",              // gh-proxy.com (verified working)
            "https://ghfast.top/",                // ghfast.top proxy
            "https://ghproxy.net/",               // ghproxy.net
            "https://mirror.ghproxy.com/",        // mirror.ghproxy.com
    };

    private BinaryDownloader() {
    }

    /** Computes the release asset name for the current platform, or null if unsupported. */
    public static String assetName() {
        return assetName(DEFAULT_VERSION, Platform.detectOs(), Platform.detectArch());
    }

    /** Computes the release asset name for an explicit version/OS/arch. */
    public static String assetName(String version, Platform.Os os, Platform.Arch arch) {
        String o = Platform.easytierOs(os);
        String a = Platform.easytierArch(os, arch);
        if (o == null || a == null) return null;
        // Only ship combinations that EasyTier actually publishes release archives for.
        switch (os) {
            case WINDOWS:
                if (arch != Platform.Arch.X86_64 && arch != Platform.Arch.AARCH64 && arch != Platform.Arch.I686) {
                    return null;
                }
                break;
            case MACOS:
                if (arch != Platform.Arch.X86_64 && arch != Platform.Arch.AARCH64) {
                    return null;
                }
                break;
            case FREEBSD:
                if (arch != Platform.Arch.X86_64) {
                    return null;
                }
                // FreeBSD assets embed the ABI version: easytier-freebsd-13.2-x86_64-<ver>.zip
                return "easytier-freebsd-13.2-" + a + "-" + version + ".zip";
            case LINUX:
                if (arch == Platform.Arch.I686) {
                    return null;
                }
                break;
            default:
                return null;
        }
        return "easytier-" + o + "-" + a + "-" + version + ".zip";
    }

    /** Directory into which the release archive is extracted for {@code targetDir}. */
    public static Path coreDir(Path targetDir) {
        return targetDir.resolve(CORE_DIR);
    }

    /**
     * Locates the extracted EasyTier core executable below {@link #coreDir(Path)}.
     * Release archives wrap their files in a platform folder
     * (e.g. {@code easytier-windows-x86_64/easytier-core.exe}), so the binary is
     * searched for recursively. Returns the default expected path when absent.
     */
    public static Path findBinary(Path targetDir) {
        Path core = coreDir(targetDir);
        String binary = Platform.binaryName(Platform.detectOs());
        Path direct = core.resolve(binary);
        if (Files.isRegularFile(direct)) {
            return direct;
        }
        if (Files.isDirectory(core)) {
            try (java.util.stream.Stream<Path> walk = Files.walk(core, 3)) {
                java.util.Optional<Path> found = walk
                        .filter(Files::isRegularFile)
                        .filter(p -> p.getFileName().toString().equals(binary))
                        .findFirst();
                if (found.isPresent()) {
                    return found.get();
                }
            } catch (IOException ignored) {
            }
        }
        return direct;
    }

    /**
     * Ensures the EasyTier core binary exists in {@code targetDir} (usually the
     * mod's config folder). Downloads + extracts it if missing or if
     * {@code force} is true. Returns the path to the binary.
     */
    public static Path ensureBinary(Path targetDir, boolean force) throws IOException {
        return ensureBinary(targetDir, force, DEFAULT_VERSION);
    }

    /** Same as {@link #ensureBinary(Path, boolean)} with an explicit release version. */
    public static Path ensureBinary(Path targetDir, boolean force, String version) throws IOException {
        return ensureBinary(targetDir, force, version, null);
    }

    /**
     * Same as {@link #ensureBinary(Path, boolean, String)} but reports download
     * and extraction progress to {@code listener} (may be null). The listener is
     * only called when bytes actually have to be fetched.
     */
    public static Path ensureBinary(Path targetDir, boolean force, String version,
                                    DownloadProgressListener listener) throws IOException {
        Platform.Os os = Platform.detectOs();
        Path binaryPath = findBinary(targetDir);

        if (!force && isReady(binaryPath, os)) {
            String installed = installedVersion(targetDir);
            if (version == null || version.isEmpty() || installed == null || version.equals(installed)) {
                return binaryPath;
            }
            // A different release was asked for: fetch it instead of reusing the old one.
        }

        String asset = assetName(version, os, Platform.detectArch());
        if (asset == null) {
            throw new IOException("Unsupported platform for EasyTier binary: " + Platform.describe());
        }

        Files.createDirectories(targetDir);

        Path zip = download(version, asset, listener);
        try {
            if (listener != null) {
                listener.onProgress(DownloadProgress.extracting(version));
            }
            // The release archive contains easytier-core plus its helper
            // libraries/tools (e.g. wintun.dll, Packet.dll, WinDivert64.sys on
            // Windows). Extract all of them so the core can create its TUN
            // adapter at runtime.
            ZipExtractor.extractAll(zip, coreDir(targetDir));
            binaryPath = findBinary(targetDir);
            if (!Files.isRegularFile(binaryPath)) {
                throw new IOException("Release archive " + asset + " did not contain "
                        + Platform.binaryName(os));
            }
            makeExecutable(binaryPath);
            if (os != Platform.Os.WINDOWS) {
                // Also mark the helper executables (easytier-cli, easytier-web, ...) runnable.
                try (java.util.stream.Stream<Path> files = Files.walk(coreDir(targetDir))) {
                    files.filter(Files::isRegularFile).forEach(p -> {
                        try {
                            makeExecutable(p);
                        } catch (IOException ignored) {
                        }
                    });
                }
            }
            recordInstalledVersion(targetDir, version);
        } finally {
            ZipExtractor.deleteQuietly(zip);
        }
        return binaryPath;
    }

    /**
     * Name of the marker file inside {@code core/} that records which release is
     * extracted there, so a {@code easyTierVersion} change can tell whether it
     * needs to download at all.
     */
    public static final String VERSION_MARKER = ".easytier-version";

    /**
     * Release currently extracted in {@code targetDir}.
     *
     * @return the version string, or null when no core is installed. An
     *         installation without a marker file (made by an older build) is
     *         reported as {@link #DEFAULT_VERSION}.
     */
    public static String installedVersion(Path targetDir) {
        Path marker = coreDir(targetDir).resolve(VERSION_MARKER);
        if (Files.isRegularFile(marker)) {
            try {
                String text = new String(Files.readAllBytes(marker), java.nio.charset.StandardCharsets.UTF_8).trim();
                if (!text.isEmpty()) {
                    return text;
                }
            } catch (IOException ignored) {
                // Fall through: treat it as "unknown, assume the default release".
            }
        }
        Path binaryPath = findBinary(targetDir);
        if (Files.isRegularFile(binaryPath)) {
            // A release is installed but its marker is missing (or unreadable):
            // assume the mod's default release rather than downloading again.
            return DEFAULT_VERSION;
        }
        return null;
    }

    /** Writes the "which release is installed" marker; failures are not fatal. */
    private static void recordInstalledVersion(Path targetDir, String version) {
        if (version == null || version.isEmpty()) {
            return;
        }
        Path marker = coreDir(targetDir).resolve(VERSION_MARKER);
        try {
            Files.write(marker, version.getBytes(java.nio.charset.StandardCharsets.UTF_8));
        } catch (IOException e) {
            // The core still works; only the next version comparison gets coarser.
        }
    }

    /** Whether an existing extraction can be reused without downloading again. */
    private static boolean isReady(Path binaryPath, Platform.Os os) {
        if (!Files.isRegularFile(binaryPath) || !Files.isExecutable(binaryPath)) {
            return false;
        }
        if (os == Platform.Os.WINDOWS) {
            // easytier-core.exe needs wintun.dll next to it to create the TUN device.
            return Files.isRegularFile(binaryPath.resolveSibling("wintun.dll"));
        }
        return true;
    }

    /** Downloads the asset, trying every mirror in order. Returns a temp zip path. */
    private static Path download(String version, String asset) throws IOException {
        return download(version, asset, null);
    }

    /** Downloads the asset with progress reporting, trying every mirror in order. */
    private static Path download(String version, String asset, DownloadProgressListener listener)
            throws IOException {
        IOException last = null;
        for (String mirror : MIRRORS) {
            String url = mirror + GITHUB_RELEASE + version + "/" + asset;
            try {
                return downloadOnce(url, version, asset, mirrorHost(mirror), listener);
            } catch (IOException e) {
                last = e;
            }
        }
        throw new IOException("Failed to download " + asset + " from all mirrors", last);
    }

    /** Human readable name of a mirror prefix ("github.com", "gh-proxy.com", ...). */
    private static String mirrorHost(String mirrorPrefix) {
        if (mirrorPrefix == null || mirrorPrefix.isEmpty()) {
            return "github.com";
        }
        try {
            String host = new URL(mirrorPrefix).getHost();
            return host == null || host.isEmpty() ? mirrorPrefix : host;
        } catch (IOException e) {
            return mirrorPrefix;
        }
    }

    private static Path downloadOnce(String urlString, String version, String asset, String mirror,
                                     DownloadProgressListener listener) throws IOException {
        URL url = new URL(urlString);
        HttpURLConnection conn = (HttpURLConnection) url.openConnection();
        conn.setInstanceFollowRedirects(true);
        conn.setConnectTimeout(20_000);
        conn.setReadTimeout(60_000);
        conn.setRequestProperty("User-Agent", "EasyTierMC/1.0");
        int code = conn.getResponseCode();
        if (code != 200) {
            conn.disconnect();
            throw new IOException("HTTP " + code + " for " + urlString);
        }
        try (InputStream in = conn.getInputStream()) {
            long total = conn.getContentLengthLong();
            DownloadProgressListener sink = listener;
            ZipExtractor.TransferMonitor monitor = sink == null ? null
                    : (copied, expected) -> sink.onProgress(
                            DownloadProgress.downloading(version, mirror, copied, expected));
            Path tmp = ZipExtractor.streamToTemp(in, ".zip", monitor, total);
            conn.disconnect();
            return tmp;
        } catch (IOException e) {
            conn.disconnect();
            throw e;
        }
    }

    private static void makeExecutable(Path binary) throws IOException {
        try {
            Set<PosixFilePermission> perms = Files.getPosixFilePermissions(binary);
            perms.add(PosixFilePermission.OWNER_EXECUTE);
            perms.add(PosixFilePermission.GROUP_EXECUTE);
            perms.add(PosixFilePermission.OTHERS_EXECUTE);
            Files.setPosixFilePermissions(binary, perms);
        } catch (UnsupportedOperationException e) {
            // Windows: executability is implicit via .exe extension.
        }
    }
}
