package com.easytier.mc.common.platform;

import java.util.Locale;

/**
 * Detects the host operating system and CPU architecture, and maps them to the
 * identifiers used by EasyTier's release assets
 * (e.g. {@code easytier-windows-x86_64-v2.6.4.zip}).
 *
 * <p>This class has no Minecraft dependency and is safe to use on any loader.
 */
public final class Platform {

    /** Supported operating systems. */
    public enum Os { WINDOWS, LINUX, MACOS, FREEBSD, UNKNOWN }

    /** Supported CPU architectures. */
    public enum Arch {
        X86_64, AARCH64, I686, ARM, ARMV7, ARMV7HF, MIPS, MIPSEL, RISCV64, LOONGARCH64, UNKNOWN
    }

    private Platform() {
    }

    /** Detects the host OS from {@code os.name}. */
    public static Os detectOs() {
        String os = System.getProperty("os.name", "").toLowerCase(Locale.ROOT);
        if (os.contains("win")) return Os.WINDOWS;
        if (os.contains("linux")) return Os.LINUX;
        if (os.contains("mac") || os.contains("darwin")) return Os.MACOS;
        if (os.contains("freebsd")) return Os.FREEBSD;
        return Os.UNKNOWN;
    }

    /** Detects the host CPU architecture from {@code os.arch}. */
    public static Arch detectArch() {
        String arch = System.getProperty("os.arch", "").toLowerCase(Locale.ROOT);
        switch (arch) {
            case "amd64":
            case "x86_64":
            case "x86-64":
                return Arch.X86_64;
            case "aarch64":
            case "arm64":
                return Arch.AARCH64;
            case "x86":
            case "i386":
            case "i486":
            case "i586":
            case "i686":
                return Arch.I686;
            case "arm":
            case "armv7":
                return Arch.ARMV7;
            case "armv7hf":
                return Arch.ARMV7HF;
            case "riscv64":
            case "riscv":
                return Arch.RISCV64;
            case "loongarch64":
            case "loong64":
                return Arch.LOONGARCH64;
            case "mips":
                return Arch.MIPS;
            case "mipsel":
                return Arch.MIPSEL;
            default:
                return Arch.UNKNOWN;
        }
    }

    /** The OS segment used in EasyTier asset names (e.g. {@code "windows"}). */
    public static String easytierOs(Os os) {
        switch (os) {
            case WINDOWS: return "windows";
            case LINUX:   return "linux";
            case MACOS:   return "macos";
            case FREEBSD: return "freebsd";
            default:      return null;
        }
    }

    /**
     * The arch segment used in EasyTier asset names for the given OS
     * (e.g. {@code "x86_64"}, {@code "aarch64"}, {@code "arm64"}, {@code "i686"}).
     *
     * <p>Note: Windows ARM64 uses {@code arm64} while Linux/macOS use {@code aarch64}.
     */
    public static String easytierArch(Os os, Arch arch) {
        switch (arch) {
            case X86_64:      return "x86_64";
            case I686:        return "i686";
            case RISCV64:     return "riscv64";
            case LOONGARCH64: return "loongarch64";
            case MIPS:        return "mips";
            case MIPSEL:      return "mipsel";
            case ARM:         return "arm";
            case ARMV7:       return "armv7";
            case ARMV7HF:     return "armv7hf";
            case AARCH64:     return (os == Os.WINDOWS) ? "arm64" : "aarch64";
            default:          return null;
        }
    }

    /** The EasyTier core executable file name inside the release zip. */
    public static String binaryName(Os os) {
        return os == Os.WINDOWS ? "easytier-core.exe" : "easytier-core";
    }

    /** Human-readable description of the current platform (for logs/errors). */
    public static String describe() {
        return System.getProperty("os.name", "?")
                + " / " + System.getProperty("os.arch", "?");
    }

    /** Whether this OS requires administrator/root privileges for TUN/TAP. */
    public static boolean needsElevation() {
        // EasyTier's TUN/TAP device needs admin on Windows and root on Linux/macOS/FreeBSD.
        return true;
    }
}
