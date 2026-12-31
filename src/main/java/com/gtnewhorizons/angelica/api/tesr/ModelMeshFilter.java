package com.gtnewhorizons.angelica.api.tesr;

import com.gtnewhorizons.angelica.rendering.tesr.VanillaModelMeshes;
import net.minecraft.client.model.ModelBase;
import net.minecraft.util.ResourceLocation;

@FunctionalInterface
public interface ModelMeshFilter {
    /** Return true for models that must run their own draw method. */
    boolean renderDirectly(ModelBase model, ResourceLocation texture);

    static ModelMeshFilter set(ModelMeshFilter filter) {
        return VanillaModelMeshes.setFilter(filter);
    }
}
