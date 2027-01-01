package com.gtnewhorizons.angelica.client.font.effect;

import com.gtnewhorizons.angelica.api.font.FontEffectStyle;
import com.gtnewhorizons.angelica.api.font.FontEffects;
import com.gtnewhorizons.angelica.client.font.FontEffectRegistry;
import net.minecraft.util.ResourceLocation;

public class BuiltinFontEffects {

    private BuiltinFontEffects() {}

    public static void register() {
        register(FontEffects.INFERNUM_RED_RARITY, 0xFF4500, 0xC80000);
        register(FontEffects.GENESIS_COMPONENT_RARITY_SHADER, 0x7F51FF, 0xFFEC47, 0xF06DE4);
        register(FontEffects.PULSE_CIRCLE, 0xFF309A, 0xFFA9F0);
        register(FontEffects.NAMELESS_BOSS_BAR_SHADER, 0xFFFFFF);
        register(FontEffects.PULSE_UPWARDS, 0x1CDE98, 0xA8F5E4);
        register(FontEffects.CALAMITY_RED, 0xF21B1B, 0xB4144B);
        register(FontEffects.EXOTIC_RAINBOW, 0xFF6B6B, 0x7DC4E1, 0xD3EB6C);
        registerRarity(FontEffects.SUPERBOSS_RARITY, 1.5f, 0x5F6F96, 0x00213C);
        registerRarity(FontEffects.INFERNUM_SPARK_RARITY, 1, 0x00FFFF, 0x87CEEB, 0x00FFFF, 0xFFFF00);
        FontEffectRegistry.register(
            FontEffects.INFERNUM_CYAN_SPARK.rendererId(),
            new InfernumCyanSparkTextEffect(
                fragment(FontEffects.INFERNUM_CYAN_SPARK),
                0x87CEEB,
                0x00FFFF,
                0x00FFFF,
                0xFFFF00));
        FontEffectRegistry.register(
            FontEffects.BURNISHED_AURIC.rendererId(),
            new BurnishedAuricTextEffect(
                fragment(FontEffects.BURNISHED_AURIC),
                0x9D6E0B,
                0x4D0021,
                0xFEE775,
                0x00B7F1,
                0x5ACFFF));
        registerRarity(FontEffects.EVERCOLD_CYAN, 1.5f, 0x44678B, 0x26435F);
        registerRarity(FontEffects.STARSILVER_RARITY, 1, 0xDEE6F4, 0x282C5A, 0xFFFFFF);
        register(FontEffects.NEBULA_RIFT, 0x7455A9, 0x18D2F0, 0xD95FFF, 0xFFFFFF);
        register(FontEffects.PRISMATIC_SCAN, 0xFF3B6B, 0x35E5FF, 0xF8F55A, 0xFFFFFF);
        register(FontEffects.QUANTUM_GLITCH, 0x00F0FF, 0xFF2C8A, 0xF6FF65);
        register(FontEffects.MOLTEN_CORE, 0xBA3A16, 0xFF3B12, 0xFFB11A, 0xFFF4A3);
        register(FontEffects.PIXEL_REASSEMBLY, 0x192C39, 0x35E6D0, 0xE8FF96);
        register(FontEffects.REFRACTED_PRISM, 0x23384C, 0x67D6E6, 0xF6C6ED, 0xFFFFFF);
        register(FontEffects.RUNE_ETCHING, 0x315A54, 0x68CFA7, 0xE8F7D4);
        register(FontEffects.CIRCUIT_AWAKENING, 0x4B777B, 0x31B7AD, 0xF4DD83);
        register(FontEffects.GHOST_ECHO, 0xA8DAEF, 0x51B4D2, 0xDABDF7);
        register(FontEffects.PAPER_FOLD, 0x30323B, 0xBBC1C9, 0xF5E1C0);
        register(FontEffects.FROST_CRYSTAL, 0x24455B, 0x73CDE0, 0xF3FBFF);
        FontEffectRegistry.register(FontEffects.NEON_FLICKER.rendererId(), new NeonFlickerTextEffect(fragment(FontEffects.NEON_FLICKER), 0xFF4FD8, 0xFF1F8F));
        FontEffectRegistry.register(
            FontEffects.ARCANE_CIPHER.rendererId(),
            new ArcaneCipherTextEffect(
                fragment(FontEffects.ARCANE_CIPHER),
                0xB57CFF,
                0x5B2BC9,
                0xF4EAFF));
        register(FontEffects.GRAVITY_LENS, 0xEDE6FF, 0xFFB347, 0x6A3CFF);
        register(FontEffects.MELTING, 1.6f, false, 0xFFF4C8, 0xFF8A1E, 0x7A1E00);
        register(FontEffects.CONSTELLATION, 0xB4C0EA, 0x9FDCFF, 0x22336A);
        register(FontEffects.CORRUPTION, 0x2A1238, 0xC060FF, 0x5A1A88, 0xFF5FD0);
    }

    private static void register(FontEffectStyle style, int... colors) {
        register(style, 1, false, colors);
    }

    private static void registerRarity(FontEffectStyle style, float paddingScale, int... colors) {
        register(style, paddingScale, true, colors);
    }

    private static void register(FontEffectStyle style, float paddingScale, boolean premultipliedAlpha, int... colors) {
        FontEffectRegistry.register(style.rendererId(), new GlyphShader(fragment(style), paddingScale, premultipliedAlpha, colors));
    }

    private static ResourceLocation fragment(FontEffectStyle style) {
        ResourceLocation id = new ResourceLocation(style.rendererId());
        return new ResourceLocation(id.getResourceDomain(), "text/" + id.getResourcePath() + ".frag.glsl");
    }
}
