package com.easytier.mc.neoforge.client;

import com.easytier.mc.common.download.DownloadProgress;
import com.easytier.mc.common.process.CoreLogDoctor;
import com.easytier.mc.common.status.DeviceSnapshot;
import com.easytier.mc.common.status.VirtualDevice;
import com.easytier.mc.common.util.TextEditorLauncher;
import com.easytier.mc.neoforge.EasyTierDownloadStatus;
import com.easytier.mc.neoforge.EasyTierService;
import com.mojang.logging.LogUtils;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.network.chat.Component;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.neoforge.client.event.ScreenEvent;
import org.slf4j.Logger;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

/**
 * NeoForge 1.21.1 port of the Forge 1.18.2 main-menu overlay.
 *
 * <p>Adds the EasyTier entry points to the Minecraft main menu (title screen):
 * <ul>
 *   <li>a button in the top-right corner that opens {@code config/easytier/network.toml}
 *       in the operating system's text editor;</li>
 *   <li>while the EasyTier core is running, a panel on the right listing the
 *       devices visible in the virtual LAN (hostname, IPv4 and latency);</li>
 *   <li>while the bundled EasyTier core is being downloaded or unpacked, a
 *       progress line and bar centred at the top of the screen.</li>
 * </ul>
 *
 * <p>1.21.1 rendering differences handled here:
 * <ul>
 *   <li>events are {@code ScreenEvent.Init.Post} / {@code ScreenEvent.Render.Post}
 *       (no {@code InitScreenEvent} / {@code DrawScreenEvent});</li>
 *   <li>drawing goes through {@link GuiGraphics} instead of {@code PoseStack}
 *       plus the removed {@code GuiComponent} statics;</li>
 *   <li>buttons and tooltips are built with {@code Button.builder(...)} and
 *       {@link Tooltip};</li>
 *   <li>{@code Component.translatable/literal} replace the old
 *       {@code TranslatableComponent/TextComponent} classes.</li>
 * </ul>
 *
 * <p>Registered on the NeoForge game event bus from {@code EasyTierClientSetup},
 * which is only reached on the physical client.
 */
public final class EasyTierTitleOverlay {

    private static final Logger LOGGER = LogUtils.getLogger();

    /** Wide enough for both "Edit EasyTier Config" and "编辑 EasyTier 配置". */
    private static final int BUTTON_WIDTH = 116;
    private static final int BUTTON_HEIGHT = 20;
    private static final int BUTTON_MARGIN = 3;
    private static final int BUTTON_Y = 6;

    private static final int PANEL_BACKGROUND = 0xB012171C;
    private static final int PANEL_ACCENT = 0xFF3DDC97;
    private static final int PANEL_DIVIDER = 0x33FFFFFF;
    private static final int PANEL_WIDTH_MAX = 190;
    private static final int PANEL_WIDTH_MIN = 84;
    private static final int PANEL_TOP = 32;
    private static final int PANEL_MARGIN = 3;
    private static final int PANEL_HEADER_HEIGHT = 20;
    private static final int PANEL_BOTTOM_PADDING = 4;
    private static final int PANEL_PADDING_X = 8;
    private static final int ROW_HEIGHT = 22;
    private static final int TEXT_INDENT = 15;

    private static final int COLOR_BRAND = 0xFF5FE3A1;
    private static final int COLOR_COUNT = 0xFF8A97A3;
    private static final int COLOR_LOCAL = 0xFFF2D06B;
    private static final int COLOR_REMOTE = 0xFFF2F5F7;
    private static final int COLOR_DOT_REMOTE = 0xFF6FA8FF;
    private static final int COLOR_SECONDARY = 0xFFAAB4BE;
    private static final int COLOR_MUTED = 0xFF8A97A3;
    private static final int COLOR_LATENCY_GOOD = 0xFF7FE0A0;
    private static final int COLOR_LATENCY_MEDIUM = 0xFFF2D06B;
    private static final int COLOR_LATENCY_BAD = 0xFFF08A7A;

    /** How long a successful reload notice stays in the panel. */
    private static final long NOTICE_OK_MS = 4000L;
    /** How long a failure / rollback notice stays in the panel. */
    private static final long NOTICE_BAD_MS = 10000L;

    /** Width of the download progress bar, in GUI pixels (clamped to the screen). */
    private static final int DOWNLOAD_BAR_WIDTH = 240;
    /** Height of the download progress bar. */
    private static final int DOWNLOAD_BAR_HEIGHT = 5;
    /** Vertical position of the download headline; above the logo, next to the settings button. */
    private static final int DOWNLOAD_TOP = 3;
    /** Gap between the download line and the bar below it. */
    private static final int DOWNLOAD_GAP = 1;
    private static final int DOWNLOAD_BACKDROP = 0x90000000;
    private static final int DOWNLOAD_TRACK = 0x40FFFFFF;
    private static final int DOWNLOAD_TEXT = 0xFFF2F5F7;
    private static final int DOWNLOAD_DETAIL = 0xFF5FE3A1;
    /** Last time the layout was logged, so the draw loop does not flood the log. */
    private static long lastLayoutLog;

    private EasyTierTitleOverlay() {
    }

    /**
     * Adds the config button whenever the title screen is (re)initialised.
     * Clicking it opens the EasyTier configuration file in the system text editor.
     */
    @SubscribeEvent
    public static void onScreenInit(ScreenEvent.Init.Post event) {
        Screen screen = event.getScreen();
        if (!(screen instanceof TitleScreen)) {
            return;
        }
        int x = screen.width - BUTTON_WIDTH - BUTTON_MARGIN;
        String configPath = EasyTierService.get().configFile().toAbsolutePath().toString();
        // Two tooltip lines: the action, then the full path. The tooltip renderer
        // splits the component on '\n'.
        Component tooltip = Component.translatable("easytier.button.edit_config.tooltip")
                .append(Component.literal("\n" + configPath));
        Button button = Button.builder(
                        Component.translatable("easytier.button.edit_config"),
                        b -> openConfigInEditor())
                .bounds(x, BUTTON_Y, BUTTON_WIDTH, BUTTON_HEIGHT)
                .tooltip(Tooltip.create(tooltip))
                .build();
        // In 1.21.1 ScreenEvent.Init.Post#addListener attaches the widget to the
        // screen's renderables, narratables and children lists.
        event.addListener(button);
    }

    /**
     * Creates the configuration file if it does not exist yet and hands it to
     * the operating system's text editor. Runs on a daemon thread so that disk
     * I/O and process creation never stall a frame.
     */
    private static void openConfigInEditor() {
        Thread worker = new Thread(() -> {
            EasyTierService service = EasyTierService.get();
            try {
                service.ensureConfig();
                TextEditorLauncher.open(service.configFile());
                LOGGER.info("Opened EasyTier config in the system text editor: {}",
                        service.configFile().toAbsolutePath());
            } catch (Throwable t) {
                LOGGER.error("Failed to open EasyTier config in a text editor: {}",
                        service.configFile().toAbsolutePath(), t);
            }
        }, "EasyTierMC-editor");
        worker.setDaemon(true);
        worker.start();
    }

    /** Draws the device panel on top of the title screen while the core is running. */
    @SubscribeEvent
    public static void onScreenRender(ScreenEvent.Render.Post event) {
        Screen screen = event.getScreen();
        if (!(screen instanceof TitleScreen)) {
            return;
        }
        // Keep the device list fresh while the main menu is visible.
        EasyTierStatusMonitor.tick();
        GuiGraphics graphics = event.getGuiGraphics();
        // The first launch installs the core before anything can run, so the
        // progress display must be drawn independently of the device panel.
        renderDownloadProgress(screen.width, graphics);
        EasyTierService service = EasyTierService.get();
        boolean running = service.isRunning();
        CoreLogDoctor.Issue issue = running ? CoreLogDoctor.Issue.NONE : EasyTierStatusMonitor.issue();
        Notice notice = Notice.current(service);
        if (!running && issue != CoreLogDoctor.Issue.NONE) {
            // Failed start with a known, actionable cause (e.g. administrator rights
            // declined): show the explanation in the game instead of only in the log.
            renderAdvisory(screen.width, screen.height, graphics, issue);
            return;
        }
        if (!running && notice == null) {
            // Nothing to say: no core running and no reload outcome to report.
            return;
        }
        renderPanel(screen.width, screen.height, graphics,
                EasyTierStatusMonitor.snapshot(), running, notice);
    }

    /**
     * Draws the core installation progress above the logo: one status line plus a
     * bar. Nothing is drawn when no archive is being fetched, so the normal menu
     * is untouched once the installation is complete.
     */
    private static void renderDownloadProgress(int width, GuiGraphics graphics) {
        DownloadProgress progress = EasyTierDownloadStatus.current();
        if (progress == null) {
            return;
        }
        Font font = Minecraft.getInstance().font;
        // Leave room for the settings button on the right, and hug the screen on
        // small resolutions or generous GUI scales.
        int horizontalRoom = width - 2 * (BUTTON_WIDTH + BUTTON_MARGIN + 6);
        int maxTextWidth = horizontalRoom < 120 ? width - 12 : Math.min(DOWNLOAD_BAR_WIDTH + 40, horizontalRoom);
        int barW = Math.min(DOWNLOAD_BAR_WIDTH, maxTextWidth);
        int left = width / 2 - barW / 2;
        int lineH = font.lineHeight;
        int headlineY = DOWNLOAD_TOP;
        int detailY = headlineY + lineH;
        int barY = detailY + lineH + DOWNLOAD_GAP;

        // Two lines: the stage/version, then the numbers that actually tell the
        // player how far along the download is. Splitting them keeps the
        // percentage readable even when the title has to be truncated.
        String headline = fit(font, downloadHeadline(progress), maxTextWidth);
        String detail = fit(font, downloadDetail(progress), maxTextWidth);
        graphics.fill(left - 6, headlineY - 2, left + barW + 6, barY + DOWNLOAD_BAR_HEIGHT + 3,
                DOWNLOAD_BACKDROP);
        graphics.drawCenteredString(font, headline, width / 2, headlineY, DOWNLOAD_TEXT);
        graphics.drawCenteredString(font, detail, width / 2, detailY, DOWNLOAD_DETAIL);
        graphics.fill(left, barY, left + barW, barY + DOWNLOAD_BAR_HEIGHT, DOWNLOAD_TRACK);

        int percent = progress.percent();
        if (progress.phase() == DownloadProgress.Phase.EXTRACTING) {
            // Unpacking takes a second or two and has no byte count of its own;
            // show a full, steady bar instead of a misleading percentage.
            graphics.fill(left, barY, left + barW, barY + DOWNLOAD_BAR_HEIGHT, COLOR_BRAND);
        } else if (percent >= 0) {
            int filled = barW * percent / 100;
            if (filled > 0) {
                graphics.fill(left, barY, left + filled, barY + DOWNLOAD_BAR_HEIGHT, COLOR_BRAND);
            }
        } else {
            // Total size unknown: sweep a short segment so the bar still moves.
            int segment = Math.max(12, barW / 4);
            int span = barW + segment;
            int offset = (int) ((System.currentTimeMillis() % 1200L) * (long) span / 1200L);
            int from = Math.max(left, left + offset - segment);
            int to = Math.min(left + barW, left + offset);
            if (to > from) {
                graphics.fill(from, barY, to, barY + DOWNLOAD_BAR_HEIGHT, COLOR_BRAND);
            }
        }

        long now = System.currentTimeMillis();
        if (now - lastLayoutLog >= 1000L) {
            lastLayoutLog = now;
            LOGGER.debug("Download overlay: width={}, bar={}..{}, headlineY={}, barY={}, headline='{}', detail='{}'",
                    width, left, left + barW, headlineY, barY, headline, detail);
        }
    }

    /** Localised stage line: what is happening right now and for which release. */
    private static String downloadHeadline(DownloadProgress progress) {
        String version = progress.version() == null ? "" : progress.version();
        if (progress.phase() == DownloadProgress.Phase.EXTRACTING) {
            return tr("easytier.download.extracting", version);
        }
        return tr("easytier.download.downloading", version);
    }

    /** Numbers under the headline: percentage and megabytes, or a status note. */
    private static String downloadDetail(DownloadProgress progress) {
        if (progress.phase() == DownloadProgress.Phase.EXTRACTING) {
            return tr("easytier.download.unpacking");
        }
        int percent = progress.percent();
        if (percent < 0) {
            return tr("easytier.download.unknown");
        }
        return percent + "%  (" + megabytes(progress.received()) + " / " + megabytes(progress.total()) + " MB)";
    }

    private static String megabytes(long bytes) {
        return String.format(Locale.ROOT, "%.1f", Math.max(0L, bytes) / 1048576.0);
    }

    private static void renderPanel(int width, int height, GuiGraphics graphics, DeviceSnapshot snapshot,
                                    boolean running, Notice notice) {
        Font font = Minecraft.getInstance().font;
        int panelW = Math.min(PANEL_WIDTH_MAX, Math.max(PANEL_WIDTH_MIN, width / 2 - 129));
        int panelX = width - panelW - PANEL_MARGIN;
        int panelY = PANEL_TOP;
        int noticeRows = notice == null ? 0 : 1;
        int maxRows = (height - PANEL_MARGIN - (panelY + PANEL_HEADER_HEIGHT)
                - PANEL_BOTTOM_PADDING) / ROW_HEIGHT - noticeRows;
        if (maxRows < 0 || (maxRows == 0 && !running)) {
            return;
        }

        List<VirtualDevice> devices = !running || snapshot == null
                ? Collections.<VirtualDevice>emptyList() : snapshot.getDevices();
        boolean waiting = running && devices.isEmpty();
        int shown = 0;
        int hidden = 0;
        int listRows = 0;
        if (running) {
            if (waiting) {
                listRows = Math.min(1, maxRows);
            } else if (devices.size() <= maxRows) {
                shown = devices.size();
                listRows = shown;
            } else if (maxRows >= 2) {
                // Keep one row for "+N more" so the header count stays honest.
                shown = maxRows - 1;
                hidden = devices.size() - shown;
                listRows = maxRows;
            } else {
                shown = maxRows;
                hidden = devices.size();
                listRows = maxRows;
            }
        }
        int contentRows = noticeRows + listRows;
        if (contentRows <= 0) {
            return;
        }
        int panelH = PANEL_HEADER_HEIGHT + contentRows * ROW_HEIGHT + PANEL_BOTTOM_PADDING;

        graphics.fill(panelX, panelY, panelX + panelW, panelY + panelH, PANEL_BACKGROUND);
        graphics.fill(panelX, panelY, panelX + 2, panelY + panelH, PANEL_ACCENT);

        // Header: title on the left, device count on the right.
        graphics.drawString(font, tr("easytier.panel.title"), panelX + PANEL_PADDING_X, panelY + 6, COLOR_BRAND);
        if (running && !waiting) {
            String count = String.valueOf(devices.size());
            graphics.drawString(font, count, panelX + panelW - PANEL_PADDING_X - font.width(count),
                    panelY + 6, COLOR_COUNT);
        }
        graphics.fill(panelX + PANEL_PADDING_X, panelY + PANEL_HEADER_HEIGHT - 2,
                panelX + panelW - PANEL_PADDING_X, panelY + PANEL_HEADER_HEIGHT - 1, PANEL_DIVIDER);

        int contentY = panelY + PANEL_HEADER_HEIGHT;
        int textWidth = panelW - TEXT_INDENT - 6;
        if (notice != null) {
            // Hot-reload status: "applying configuration", "config applied",
            // "previous config restored", "reload failed", ...
            graphics.drawString(font, fit(font, tr(notice.key), panelW - 2 * PANEL_PADDING_X),
                    panelX + PANEL_PADDING_X, contentY + 4, notice.color);
        }
        if (!running) {
            return;
        }
        contentY += noticeRows * ROW_HEIGHT;
        if (waiting) {
            String key = snapshot == null ? "easytier.panel.waiting" : "easytier.panel.empty";
            graphics.drawString(font, fit(font, tr(key), textWidth),
                    panelX + PANEL_PADDING_X, contentY + 4, COLOR_SECONDARY);
            return;
        }

        for (int i = 0; i < shown; i++) {
            VirtualDevice device = devices.get(i);
            int rowY = contentY + i * ROW_HEIGHT;
            // Status dot: gold for this machine, blue for remote devices.
            graphics.fill(panelX + PANEL_PADDING_X, rowY + 3,
                    panelX + PANEL_PADDING_X + 4, rowY + 7,
                    device.isLocal() ? COLOR_LOCAL : COLOR_DOT_REMOTE);
            String name = device.getHostname().isEmpty() ? tr("easytier.device.unnamed") : device.getHostname();
            graphics.drawString(font, fit(font, name, textWidth), panelX + TEXT_INDENT, rowY,
                    device.isLocal() ? COLOR_LOCAL : COLOR_REMOTE);
            graphics.drawString(font, device.getIpv4(), panelX + TEXT_INDENT, rowY + 10, COLOR_SECONDARY);
            if (device.hasLatency()) {
                String latency = Math.round(device.getLatencyMs()) + " ms";
                int latencyX = panelX + panelW - PANEL_PADDING_X - font.width(latency);
                int ipEnd = panelX + TEXT_INDENT + font.width(device.getIpv4());
                if (latencyX >= ipEnd + 6) {
                    graphics.drawString(font, latency, latencyX, rowY + 10, latencyColor(device.getLatencyMs()));
                }
            }
        }
        if (hidden > 0) {
            int rowY = contentY + shown * ROW_HEIGHT;
            graphics.drawString(font, fit(font, tr("easytier.panel.more", String.valueOf(hidden)), textWidth),
                    panelX + PANEL_PADDING_X, rowY + 4, COLOR_MUTED);
        }
    }

    /**
     * Draws a small warning card on the right when the core could not start for
     * a reason the player can fix, with a localized explanation wrapped to the
     * panel width. This is what replaces "go read the log".
     */
    private static void renderAdvisory(int width, int height, GuiGraphics graphics, CoreLogDoctor.Issue issue) {
        Font font = Minecraft.getInstance().font;
        String prefix;
        int accent;
        if (issue == CoreLogDoctor.Issue.ELEVATION_DECLINED) {
            prefix = "easytier.issue.elevation_declined.";
            accent = COLOR_LATENCY_BAD;
        } else {
            prefix = "easytier.issue.admin_required.";
            accent = COLOR_LATENCY_MEDIUM;
        }
        int panelW = Math.min(PANEL_WIDTH_MAX, Math.max(PANEL_WIDTH_MIN, width / 2 - 129));
        int panelX = width - panelW - PANEL_MARGIN;
        int panelY = PANEL_TOP;
        int textWidth = panelW - 2 * PANEL_PADDING_X;
        List<String> lines = wrap(font, tr(prefix + "body"), textWidth);
        int lineHeight = font.lineHeight + 2;
        int panelH = PANEL_HEADER_HEIGHT + lines.size() * lineHeight + 6;

        graphics.fill(panelX, panelY, panelX + panelW, panelY + panelH, PANEL_BACKGROUND);
        graphics.fill(panelX, panelY, panelX + 2, panelY + panelH, accent);
        graphics.drawString(font, fit(font, tr(prefix + "title"), textWidth),
                panelX + PANEL_PADDING_X, panelY + 6, accent);
        graphics.fill(panelX + PANEL_PADDING_X, panelY + PANEL_HEADER_HEIGHT - 2,
                panelX + panelW - PANEL_PADDING_X, panelY + PANEL_HEADER_HEIGHT - 1, PANEL_DIVIDER);
        int y = panelY + PANEL_HEADER_HEIGHT;
        for (String line : lines) {
            graphics.drawString(font, line, panelX + PANEL_PADDING_X, y, COLOR_REMOTE);
            y += lineHeight;
        }
    }

    /** Breaks a localized sentence into lines no wider than {@code maxWidth} GUI pixels. */
    private static List<String> wrap(Font font, String text, int maxWidth) {
        List<String> lines = new ArrayList<>();
        StringBuilder current = new StringBuilder();
        int i = 0;
        while (i < text.length()) {
            int cp = text.codePointAt(i);
            i += Character.charCount(cp);
            if (cp == '\n') {
                lines.add(current.toString());
                current.setLength(0);
                continue;
            }
            String piece = new String(Character.toChars(cp));
            if (current.length() > 0 && font.width(current.toString() + piece) > maxWidth) {
                lines.add(current.toString());
                current.setLength(0);
            }
            current.append(piece);
        }
        if (current.length() > 0) {
            lines.add(current.toString());
        }
        return lines;
    }

    /** The short-lived status line about the last hot reload. */
    private static final class Notice {
        private final String key;
        private final int color;

        private Notice(String key, int color) {
            this.key = key;
            this.color = color;
        }

        static Notice current(EasyTierService service) {
            if (service.isReloading()) {
                return new Notice("easytier.panel.reloading", COLOR_SECONDARY);
            }
            long age = System.currentTimeMillis() - service.reloadOutcomeAt();
            switch (service.reloadOutcome()) {
                case SUCCESS:
                    return age <= NOTICE_OK_MS ? new Notice("easytier.panel.reloaded", COLOR_LATENCY_GOOD) : null;
                case STARTED:
                    return age <= NOTICE_OK_MS ? new Notice("easytier.panel.started", COLOR_LATENCY_GOOD) : null;
                case STOPPED:
                    return age <= NOTICE_BAD_MS ? new Notice("easytier.panel.stopped", COLOR_MUTED) : null;
                case ROLLED_BACK:
                    return age <= NOTICE_BAD_MS
                            ? new Notice("easytier.panel.rolled_back", COLOR_LATENCY_MEDIUM) : null;
                case FAILED:
                    return age <= NOTICE_BAD_MS
                            ? new Notice("easytier.panel.reload_failed", COLOR_LATENCY_BAD) : null;
                default:
                    return null;
            }
        }
    }

    private static int latencyColor(double latencyMs) {
        if (latencyMs <= 60) {
            return COLOR_LATENCY_GOOD;
        }
        if (latencyMs <= 150) {
            return COLOR_LATENCY_MEDIUM;
        }
        return COLOR_LATENCY_BAD;
    }

    private static String tr(String key, Object... args) {
        return Component.translatable(key, args).getString();
    }

    /** Shortens {@code text} with a trailing "..." so it fits into {@code maxWidth} pixels. */
    private static String fit(Font font, String text, int maxWidth) {
        if (maxWidth <= 0) {
            return "";
        }
        if (font.width(text) <= maxWidth) {
            return text;
        }
        String suffix = "...";
        int suffixWidth = font.width(suffix);
        if (maxWidth <= suffixWidth) {
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < text.length(); i++) {
                if (font.width(sb.toString() + text.charAt(i)) > maxWidth) {
                    break;
                }
                sb.append(text.charAt(i));
            }
            return sb.toString();
        }
        int end = text.length();
        while (end > 0 && font.width(text.substring(0, end)) + suffixWidth > maxWidth) {
            end--;
        }
        // Never cut a surrogate pair in half.
        if (end > 0 && end < text.length() && Character.isLowSurrogate(text.charAt(end))) {
            end--;
        }
        return text.substring(0, end) + suffix;
    }
}
