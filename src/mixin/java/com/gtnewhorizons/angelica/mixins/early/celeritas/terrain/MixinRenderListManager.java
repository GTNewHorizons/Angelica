package com.gtnewhorizons.angelica.mixins.early.celeritas.terrain;

import com.gtnewhorizons.angelica.api.terrain.TerrainSearch;
import com.gtnewhorizons.angelica.mixins.interfaces.ViewportSearch;
import com.gtnewhorizons.angelica.mixins.interfaces.VisibleChunkCollectorPool;
import com.gtnewhorizons.angelica.rendering.celeritas.RenderListPool;
import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.sugar.Local;
import org.embeddedt.embeddium.impl.render.chunk.lists.RenderListManager;
import org.embeddedt.embeddium.impl.render.chunk.lists.VisibleChunkCollector;
import org.embeddedt.embeddium.impl.render.viewport.Viewport;
import org.joml.Vector3ic;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyArg;

@Mixin(value = RenderListManager.class, remap = false)
public abstract class MixinRenderListManager {
    @Unique private final RenderListPool angelica$pool = new RenderListPool();

    @ModifyExpressionValue(method = "startGraphUpdate", at = @At(value = "INVOKE",
        target = "Lorg/embeddedt/embeddium/impl/render/viewport/Viewport;getChunkCoord()Lorg/joml/Vector3ic;"))
    private Vector3ic angelica$windowOrigin(Vector3ic camera, @Local(argsOnly = true) Viewport viewport) {
        return ViewportSearch.origin(viewport, camera);
    }

    @ModifyArg(method = "startGraphUpdate", index = 1, at = @At(value = "INVOKE",
        target = "Lorg/embeddedt/embeddium/impl/render/chunk/occlusion/SectionLattice;ensureWindowCovers(Lorg/joml/Vector3ic;F)V"))
    private float angelica$coverSearch(float distance, @Local(argsOnly = true) Viewport viewport) {
        final TerrainSearch search = ((ViewportSearch) (Object) viewport).angelica$getSearch();
        return search == null ? distance : Math.max(distance, (search.radius() + 1.0f) * 16.0f);
    }

    @ModifyExpressionValue(method = "submitSearch", at = @At(value = "NEW", target = "org/embeddedt/embeddium/impl/render/chunk/lists/VisibleChunkCollector"))
    private VisibleChunkCollector angelica$attachPool(VisibleChunkCollector collector, @Local(argsOnly = true, ordinal = 1) int regionIdsLength) {
        ((VisibleChunkCollectorPool) collector).angelica$setRecycled(this.angelica$pool.beginSearch(regionIdsLength));
        return collector;
    }
}
