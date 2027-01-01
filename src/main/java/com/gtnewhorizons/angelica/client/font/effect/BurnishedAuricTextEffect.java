package com.gtnewhorizons.angelica.client.font.effect;

import com.gtnewhorizons.angelica.client.font.GlyphSpan;
import com.gtnewhorizons.angelica.glsm.GLSMPrograms;
import net.minecraft.util.ResourceLocation;

public class BurnishedAuricTextEffect extends GlyphShader {

    private final TickFlashTimeline flashes = new TickFlashTimeline(0.005, 13, 216000, 0x4155524943L);

    public BurnishedAuricTextEffect(ResourceLocation fragment, int... colors) {
        super(fragment, 1, true, colors);
    }

    @Override
    protected void configureUniforms(TextShader shader, GlyphSpan context) {
        double seconds = context.seconds() * context.style().speed() % 3600;
        GLSMPrograms.glUniform1i(shader.uniform("flashActive"), flashes.active((int) (seconds * 60)) ? 1 : 0);
    }
}
