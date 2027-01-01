package com.gtnewhorizons.angelica.client.font.effect;

import com.gtnewhorizons.angelica.api.font.FontEffectStyle;
import com.gtnewhorizons.angelica.client.font.FontEffectFormat;
import com.gtnewhorizons.angelica.client.font.GlyphSpan;
import net.minecraft.util.ResourceLocation;

public class ArcaneCipherTextEffect extends GlyphShader {

    public static final float DEFAULT_HOLD = 4;
    public static final float DEFAULT_HIDE = 3;
    public static final float DEFAULT_SWEEP = 1.5f;
    public static final float DEFAULT_FLIP = 5;
    public static final int DEFAULT_SHARDS = 4;
    public static final int DEFAULT_FLICK = 12;

    public ArcaneCipherTextEffect(ResourceLocation fragment, int... colors) {
        super(fragment, colors);
    }

    @Override
    protected void configureUniforms(TextShader shader, GlyphSpan context) {
        FontEffectStyle style = context.style();
        shader.uniform1f("holdSeconds", style.option(FontEffectFormat.HOLD, DEFAULT_HOLD));
        shader.uniform1f("hideSeconds", style.option(FontEffectFormat.HIDE, DEFAULT_HIDE));
        shader.uniform1f("sweepSeconds", style.option(FontEffectFormat.SWEEP, DEFAULT_SWEEP));
        shader.uniform1f("flipRate", style.option(FontEffectFormat.FLIP, DEFAULT_FLIP));
        shader.uniform1f("shardCount", style.option(FontEffectFormat.SHARDS, DEFAULT_SHARDS));
        shader.uniform1f("flickChance", style.option(FontEffectFormat.FLICK, DEFAULT_FLICK) / 100f);
    }
}
