package com.easytier.mc.neoforge;

import net.neoforged.neoforge.common.ModConfigSpec;

/**
 * Mod-level settings (stored in NeoForge's own config system, generated as
 * {@code config/easytier-common.toml}), distinct from the EasyTier network
 * config ({@code config/easytier/network.toml}) which the player edits directly
 * with a text editor.
 */
public final class NeoForgeModConfig {

    public static final ModConfigSpec SPEC;
    public static final ModConfigSpec.BooleanValue AUTO_START;
    public static final ModConfigSpec.ConfigValue<String> EASYTIER_VERSION;

    static {
        ModConfigSpec.Builder builder = new ModConfigSpec.Builder();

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

    private NeoForgeModConfig() {
    }
}
