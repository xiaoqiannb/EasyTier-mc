package com.easytier.mc.forge;

import net.minecraftforge.common.ForgeConfigSpec;

/**
 * Mod-level settings (stored in Forge's own config system), distinct from the
 * EasyTier network config ({@code easytier/network.toml}) which the player
 * edits directly with a text editor.
 */
public final class ForgeModConfig {

    public static final ForgeConfigSpec SPEC;
    public static final ForgeConfigSpec.BooleanValue AUTO_START;
    public static final ForgeConfigSpec.ConfigValue<String> EASYTIER_VERSION;

    static {
        ForgeConfigSpec.Builder builder = new ForgeConfigSpec.Builder();

        builder.comment("EasyTier MC - embeds the EasyTier P2P VPN client into Minecraft.",
                "EasyTier MC - 将 EasyTier P2P 虚拟局域网客户端内嵌到 Minecraft。");

        AUTO_START = builder
                .comment("Start the EasyTier client automatically when the game finishes loading. Default: true.",
                        "启动游戏加载完成后自动启动 EasyTier 客户端，默认开启。")
                .define("autoStart", true);

        EASYTIER_VERSION = builder
                .comment("EasyTier release to download (leading 'v', e.g. v2.6.4).",
                        "自动下载的 EasyTier 版本号（带 v 前缀，例如 v2.6.4）。")
                .define("easyTierVersion", "v2.6.4");

        SPEC = builder.build();
    }

    private ForgeModConfig() {
    }
}
