package com.gtnewhorizons.angelica.mixins.early.celeritas.terrain;

import com.gtnewhorizons.angelica.mixins.interfaces.ViewportSearch;
import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.sugar.Local;
import org.embeddedt.embeddium.impl.render.chunk.occlusion.OcclusionCuller;
import org.embeddedt.embeddium.impl.render.viewport.Viewport;
import org.joml.Vector3ic;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyArg;

@Mixin(value = OcclusionCuller.class, remap = false)
public abstract class MixinOcclusionCuller {
    // The lattice bounds the search. Region distance would clip its corners around the camera.
    @ModifyArg(method = "findVisible", index = 1, at = @At(value = "INVOKE",
        target = "Lorg/embeddedt/embeddium/impl/render/chunk/occlusion/RegionCullCache;begin(Lorg/embeddedt/embeddium/impl/render/viewport/Viewport;FI)V"))
    private float angelica$regionDistance(float distance, @Local(argsOnly = true) Viewport viewport) {
        return ((ViewportSearch) (Object) viewport).angelica$getSearch() == null ? distance : Float.MAX_VALUE;
    }

    @ModifyExpressionValue(method = { "init", "initWithinWorld", "initOutsideWorldHeight", "process" },
        at = @At(value = "INVOKE", target = "Lorg/embeddedt/embeddium/impl/render/viewport/Viewport;getChunkCoord()Lorg/joml/Vector3ic;"),
        require = 4)
    private Vector3ic angelica$searchRoot(Vector3ic camera, @Local(argsOnly = true) Viewport viewport) {
        return ViewportSearch.origin(viewport, camera);
    }
}
