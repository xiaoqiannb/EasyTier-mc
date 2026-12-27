package com.easytier.mc.fabric;

import com.easytier.mc.fabric.client.EasyTierConfigWatcher;
import com.easytier.mc.fabric.client.EasyTierTitleOverlay;
import com.mojang.logging.LogUtils;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientLifecycleEvents;
import net.fabricmc.fabric.api.client.screen.v1.ScreenEvents;
import net.minecraft.client.gui.screens.TitleScreen;
import org.slf4j.Logger;

/**
 * Fabric client entry point: wires the loader-independent EasyTier service to
 * Fabric's screen, lifecycle and config facilities. EasyTier is a client-side
 * VPN, so the mod only ships a client entrypoint.
 */
public final class EasyTierFabricClient implements ClientModInitializer {

    private static final Logger LOGGER = LogUtils.getLogger();

    @Override
    public void onInitializeClient() {
        FabricModConfig.ensureFile();
        EasyTierConfigWatcher.start();

        ScreenEvents.AFTER_INIT.register((client, screen, scaledWidth, scaledHeight) -> {
            if (!(screen instanceof TitleScreen)) {
                return;
            }
            EasyTierTitleOverlay.onScreenInit(client, screen, scaledWidth, scaledHeight);
            ScreenEvents.afterRender(screen).register((s, graphics, mouseX, mouseY, tickDelta) ->
                    EasyTierTitleOverlay.onScreenRender(s, graphics, mouseX, mouseY, tickDelta));
        });

        ClientLifecycleEvents.CLIENT_STARTED.register(client -> autoStart());
        ClientLifecycleEvents.CLIENT_STOPPING.register(client -> EasyTierService.get().stop());

        Runtime.getRuntime().addShutdownHook(new Thread(() -> {
            try {
                EasyTierService.get().stop();
            } catch (Throwable ignored) {
            }
        }, "EasyTierMC-shutdown"));
    }

    private static void autoStart() {
        if (!FabricModConfig.autoStart()) {
            return;
        }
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