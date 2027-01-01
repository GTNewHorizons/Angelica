package com.gtnewhorizons.angelica.api.tesr;

import com.gtnewhorizons.angelica.rendering.tesr.ModelPartBatcher;
import net.minecraft.util.ResourceLocation;

/** Applied when queuing item glint, including shadow replay. */
public interface ItemGlintStyle {
    static ItemGlintStyle set(ItemGlintStyle style) {
        return ModelPartBatcher.setGlintStyle(style);
    }

    ResourceLocation texture(ResourceLocation original);
    int colorABGR(int original);
}
