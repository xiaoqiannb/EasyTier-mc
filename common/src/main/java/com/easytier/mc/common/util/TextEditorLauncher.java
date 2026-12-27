package com.easytier.mc.common.util;

import com.easytier.mc.common.platform.Platform;

import java.awt.Desktop;
import java.awt.GraphicsEnvironment;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/**
 * Opens a text file with the operating system's text editor.
 *
 * <p>Kept free of Minecraft and loader dependencies so that every platform
 * shell can reuse it. On Windows {@code notepad.exe} is used first because
 * {@code .toml} files usually have no registered file association (opening
 * them through the shell would pop up the "How do you want to open this
 * file?" dialog). On other systems the desktop's default handler is tried
 * first, followed by common GUI text editors.
 */
public final class TextEditorLauncher {

    private TextEditorLauncher() {
    }

    /**
     * Launches the editor for {@code file} and returns immediately without
     * waiting for the editor to exit.
     *
     * @throws IOException if the file does not exist or no editor could be launched
     */
    public static void open(Path file) throws IOException {
        Path absolute = file.toAbsolutePath().normalize();
        if (!Files.isRegularFile(absolute)) {
            throw new IOException("Cannot open text editor: not a regular file: " + absolute);
        }
        List<String> failures = new ArrayList<>();
        Platform.Os os = Platform.detectOs();
        String path = absolute.toString();
        if (os == Platform.Os.WINDOWS) {
            if (tryStart(failures, "notepad.exe", path)) {
                return;
            }
            if (tryDesktopOpen(failures, absolute)) {
                return;
            }
        } else if (os == Platform.Os.MACOS) {
            if (tryStart(failures, "open", "-t", path)) {
                return;
            }
            if (tryDesktopOpen(failures, absolute)) {
                return;
            }
        } else {
            if (tryDesktopOpen(failures, absolute)) {
                return;
            }
            if (tryStart(failures, "xdg-open", path)) {
                return;
            }
            for (String editor : new String[]{"gedit", "kate", "mousepad", "xed", "pluma", "leafpad"}) {
                if (tryStart(failures, editor, path)) {
                    return;
                }
            }
        }
        throw new IOException("No text editor could be launched for " + absolute
                + " (" + String.join("; ", failures) + ")");
    }

    /** Tries {@link Desktop#open(java.io.File)}; the default handler may be any GUI editor. */
    private static boolean tryDesktopOpen(List<String> failures, Path file) {
        try {
            if (GraphicsEnvironment.isHeadless() || !Desktop.isDesktopSupported()) {
                failures.add("desktop API: not supported");
                return false;
            }
            Desktop desktop = Desktop.getDesktop();
            if (!desktop.isSupported(Desktop.Action.OPEN)) {
                failures.add("desktop API: OPEN action not supported");
                return false;
            }
            desktop.open(file.toFile());
            return true;
        } catch (IOException | RuntimeException e) {
            failures.add("desktop API: " + e);
            return false;
        }
    }

    /** Starts a detached editor process, discarding its standard streams. */
    private static boolean tryStart(List<String> failures, String... command) {
        try {
            // Note: only the output streams are discarded. Redirecting stdin to
            // Redirect.DISCARD throws "Redirect invalid for reading: WRITE" on
            // Windows; GUI editors do not read stdin anyway.
            new ProcessBuilder(command)
                    .redirectOutput(ProcessBuilder.Redirect.DISCARD)
                    .redirectError(ProcessBuilder.Redirect.DISCARD)
                    .start();
            return true;
        } catch (IOException | RuntimeException e) {
            failures.add(command[0] + ": " + e.getMessage());
            return false;
        }
    }
}
