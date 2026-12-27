package com.easytier.mc.forge;

import com.easytier.mc.forge.client.EasyTierConfigWatcher;
import com.easytier.mc.forge.client.EasyTierTitleOverlay;
import net.minecraftforge.common.MinecraftForge;

/**
 * Client-side setup. Referenced only from {@code EasyTierMod} behind a
 * {@code FMLEnvironment.dist == Dist.CLIENT} check, so that no Minecraft client
 * classes are loaded on a dedicated server.
 */
public final class EasyTierClientSetup {

    private EasyTierClientSetup() {
    }

    /**
     * Registers the main-menu overlay: the button that opens
     * {@code config/easytier/network.toml} in the system text editor, and the
     * virtual LAN device panel.
     *
     * <p>Also starts the file watcher, which hot-reloads the EasyTier core when
     * {@code network.toml} or {@code easytier-common.toml} is edited.
     *
     * <p>There is no in-game settings screen and no Forge Mods-list config
     * entry; the configuration file is edited directly in a text editor.
     */
    public static void register() {
        EasyTierConfigWatcher.start();
        MinecraftForge.EVENT_BUS.register(EasyTierTitleOverlay.class);
    }
}
