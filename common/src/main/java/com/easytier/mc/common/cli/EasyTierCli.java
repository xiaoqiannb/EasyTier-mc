package com.easytier.mc.common.cli;

import com.easytier.mc.common.download.BinaryDownloader;
import com.easytier.mc.common.status.DeviceSnapshot;
import com.easytier.mc.common.status.RouteListParser;
import com.easytier.mc.common.status.VirtualDevice;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;

/**
 * Queries a running EasyTier core through the official {@code easytier-cli}
 * helper shipped in the same release archive as the core.
 *
 * <p>The helper talks to the core's local management RPC portal. The portal
 * address is always passed explicitly ({@code -p}); the CLI is never pointed at
 * EasyTier's default port, so other EasyTier instances on the same machine are
 * never queried.
 */
public final class EasyTierCli {

    /** Cap on captured helper output; the route table is far smaller in practice. */
    private static final int MAX_OUTPUT_BYTES = 1_048_576;

    private EasyTierCli() {
    }

    /**
     * Locates {@code easytier-cli(.exe)} inside the extracted release below
     * {@code targetDir/core} (the same search strategy as
     * {@link BinaryDownloader#findBinary(Path)}).
     */
    public static Path findCli(Path targetDir) {
        Path core = BinaryDownloader.coreDir(targetDir);
        String name = cliFileName();
        Path direct = core.resolve(name);
        if (Files.isRegularFile(direct)) {
            return direct;
        }
        if (Files.isDirectory(core)) {
            try (Stream<Path> walk = Files.walk(core, 3)) {
                Optional<Path> found = walk
                        .filter(Files::isRegularFile)
                        .filter(p -> p.getFileName().toString().equals(name))
                        .findFirst();
                if (found.isPresent()) {
                    return found.get();
                }
            } catch (IOException ignored) {
            }
        }
        return direct;
    }

    static String cliFileName() {
        String os = System.getProperty("os.name", "").toLowerCase();
        return os.contains("win") ? "easytier-cli.exe" : "easytier-cli";
    }

    /**
     * Runs {@code easytier-cli -p <rpcPortal> -o json route list} and converts
     * the result into a snapshot of the virtual LAN's devices.
     *
     * @param cliBinary   path to the CLI helper
     * @param rpcPortal   loopback portal of the core started by this mod, e.g. {@code 127.0.0.1:53211}
     * @param timeoutMillis maximum time to wait for the helper
     * @throws IOException if the helper is missing, fails, times out or prints something unparseable
     */
    public static DeviceSnapshot queryDevices(Path cliBinary, String rpcPortal, long timeoutMillis) throws IOException {
        if (cliBinary == null || !Files.isRegularFile(cliBinary)) {
            throw new IOException("easytier-cli was not found next to easytier-core; download the core first");
        }
        if (rpcPortal == null || rpcPortal.trim().isEmpty()) {
            throw new IOException("no active RPC portal");
        }

        ProcessBuilder pb = new ProcessBuilder(
                cliBinary.toAbsolutePath().toString(),
                "-p", rpcPortal.trim(),
                "-o", "json",
                "route", "list"
        );
        pb.redirectErrorStream(true);

        Process process = pb.start();
        ByteArrayOutputStream captured = new ByteArrayOutputStream(256);
        Thread drainer = new Thread(() -> drain(process.getInputStream(), captured), "EasyTierMC-cli-drain");
        drainer.setDaemon(true);
        drainer.start();

        boolean finished;
        try {
            finished = process.waitFor(timeoutMillis, TimeUnit.MILLISECONDS);
        } catch (InterruptedException e) {
            process.destroyForcibly();
            Thread.currentThread().interrupt();
            throw new IOException("interrupted while querying EasyTier devices");
        }
        if (!finished) {
            process.destroyForcibly();
            throw new IOException("easytier-cli did not answer within " + timeoutMillis + " ms");
        }
        try {
            drainer.join(500L);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }

        String output;
        synchronized (captured) {
            output = new String(captured.toByteArray(), StandardCharsets.UTF_8);
        }
        int exit = process.exitValue();
        if (exit != 0) {
            throw new IOException("easytier-cli exited with code " + exit + ": " + abbreviate(output));
        }
        try {
            List<VirtualDevice> devices = RouteListParser.parse(output);
            return new DeviceSnapshot(System.currentTimeMillis(), devices);
        } catch (RuntimeException e) {
            throw new IOException("cannot parse easytier-cli output: " + e.getMessage());
        }
    }

    private static void drain(InputStream in, ByteArrayOutputStream sink) {
        try (InputStream stream = in) {
            byte[] buffer = new byte[4096];
            int n;
            while ((n = stream.read(buffer)) > 0) {
                synchronized (sink) {
                    int room = MAX_OUTPUT_BYTES - sink.size();
                    if (room > 0) {
                        sink.write(buffer, 0, Math.min(n, room));
                    }
                }
            }
        } catch (IOException ignored) {
            // Process ended / stream closed; whatever was read so far is used.
        }
    }

    private static String abbreviate(String text) {
        String flat = text.replace('\r', ' ').replace('\n', ' ').trim();
        return flat.length() <= 240 ? flat : flat.substring(0, 240) + "...";
    }
}
