package com.easytier.mc.neoforge;

import com.easytier.mc.neoforge.client.EasyTierConfigWatcher;
import com.easytier.mc.neoforge.client.EasyTierTitleOverlay;
import net.neoforged.neoforge.common.NeoForge;

/**
 * Client-side setup. Referenced only from {@code EasyTierMod} behind a
 * {@code FMLEnvironment.dist == Dist.CLIENT} check, so that no Minecraft client
 * classes are loaded on a dedicated server.
 */
public final class EasyTierClientSetup {

    private EasyTierClientSetup() {
    }

    /**
     * Registers the main-menu overlay on the NeoForge game event bus: the button
     * that opens {@code config/easytier/network.toml} in the system text editor,
     * the virtual LAN device panel and the core download progress.
     *
     * <p>Also starts the file watcher, which hot-reloads the EasyTier core when
     * {@code network.toml} or {@code easytier-common.toml} is edited.
     *
     * <p>As on Forge, there is no in-game settings screen: the configuration
     * file is edited directly in a text editor and picked up automatically.
     */
    public static void register() {
        EasyTierConfigWatcher.start();
        NeoForge.EVENT_BUS.register(EasyTierTitleOverlay.class);
    }
}
