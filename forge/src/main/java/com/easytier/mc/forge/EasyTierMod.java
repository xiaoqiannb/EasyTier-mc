package com.easytier.mc.forge;

import com.mojang.logging.LogUtils;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.fml.ModLoadingContext;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.config.ModConfig;
import net.minecraftforge.fml.event.lifecycle.FMLLoadCompleteEvent;
import net.minecraftforge.fml.javafmlmod.FMLJavaModLoadingContext;
import net.minecraftforge.fml.loading.FMLEnvironment;
import org.slf4j.Logger;

/**
 * EasyTier MC - embeds the EasyTier P2P VPN client into Minecraft so players in
 * a modpack can form a virtual LAN and connect to each other's worlds.
 */
@Mod(EasyTierMod.MODID)
public class EasyTierMod {

    public static final String MODID = "easytier";
    public static final String NAME = "EasyTier MC";
    private static final Logger LOGGER = LogUtils.getLogger();

    public EasyTierMod() {
        // Register mod-level settings with Forge.
        ModLoadingContext.get().registerConfig(ModConfig.Type.COMMON, ForgeModConfig.SPEC);

        // Register the main-menu overlay (client-only).
        // NOTE: the client-only class must only be touched behind this check; a
        // DistExecutor lambda capturing it eagerly would be resolved on a dedicated server too.
        if (FMLEnvironment.dist == Dist.CLIENT) {
            EasyTierClientSetup.register();

            // Start the VPN once mod loading is complete (autoStart defaults to true).
            // EasyTier is a client-side VPN: a dedicated server must never download
            // or launch easytier-core on behalf of its players.
            FMLJavaModLoadingContext.get().getModEventBus().addListener(this::onLoadComplete);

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
        if (!ForgeModConfig.AUTO_START.get()) {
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
