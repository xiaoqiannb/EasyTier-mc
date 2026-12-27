package com.easytier.mc.neoforge;

import com.mojang.logging.LogUtils;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.ModContainer;
import net.neoforged.fml.common.Mod;
import net.neoforged.fml.config.ModConfig;
import net.neoforged.fml.event.lifecycle.FMLLoadCompleteEvent;
import net.neoforged.fml.loading.FMLEnvironment;
import org.slf4j.Logger;

/**
 * EasyTier MC - embeds the EasyTier P2P VPN client into Minecraft so players in
 * a modpack can form a virtual LAN and connect to each other's worlds.
 *
 * <p>NeoForge 1.21.1 port of the Forge 1.18.2 mod: the mod id ({@code easytier})
 * and both config file names ({@code easytier-common.toml} and
 * {@code easytier/network.toml}) are unchanged, so an existing configuration
 * can be copied over as-is.
 */
@Mod(EasyTierMod.MODID)
public class EasyTierMod {

    public static final String MODID = "easytier";
    public static final String NAME = "EasyTier MC";
    private static final Logger LOGGER = LogUtils.getLogger();

    public EasyTierMod(IEventBus modBus, ModContainer modContainer) {
        // Register mod-level settings with NeoForge. The common config is
        // written to config/easytier-common.toml, the same name the Forge port uses.
        modContainer.registerConfig(ModConfig.Type.COMMON, NeoForgeModConfig.SPEC);

        // Register the main-menu overlay (client-only).
        // NOTE: the client-only class must only be touched behind this check, so
        // that no Minecraft client classes are loaded on a dedicated server.
        if (FMLEnvironment.dist == Dist.CLIENT) {
            EasyTierClientSetup.register();

            // Start the VPN once mod loading is complete (autoStart defaults to true).
            // EasyTier is a client-side VPN: a dedicated server must never download
            // or launch easytier-core on behalf of its players.
            modBus.addListener(this::onLoadComplete);

            // Ensure the core process is stopped when the JVM exits.
            Runtime.getRuntime().addShutdownHook(new Thread(() -> {
                try {
                    EasyTierService.get().stop();
                } catch (Throwable ignored) {
                }
            }, "EasyTierMC-shutdown"));
        }
    }

    private void onLoadComplete(FMLLoadCompleteEvent event) {
        if (!NeoForgeModConfig.AUTO_START.get()) {
            return;
        }
        // Downloading can take time; do it off the main thread.
        Thread t = new Thread(() -> {
            try {
                EasyTierService.get().start();
            } catch (Exception e) {
                LOGGER.error("Failed to auto-start EasyTier core", e);
            }
        }, "EasyTierMC-autostart");
        t.setDaemon(true);
        t.start();
    }
}
