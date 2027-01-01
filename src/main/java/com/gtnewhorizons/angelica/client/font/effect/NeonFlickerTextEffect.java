package com.gtnewhorizons.angelica.client.font.effect;

import com.gtnewhorizons.angelica.client.font.FontEffectFormat;
import com.gtnewhorizons.angelica.client.font.GlyphSpan;
import net.minecraft.util.ResourceLocation;

public class NeonFlickerTextEffect extends GlyphShader {

    public static final int DEFAULT_FAULT = 20;

    public NeonFlickerTextEffect(ResourceLocation fragment, int... colors) {
        super(fragment, colors);
    }

    @Override
    protected void configureUniforms(TextShader shader, GlyphSpan context) {
        shader.uniform1f(
            "faultShare",
            context.style().option(FontEffectFormat.FAULT, DEFAULT_FAULT) / 100f);
    }
}
