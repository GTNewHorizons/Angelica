package com.gtnewhorizons.angelica.mixins.early.celeritas.terrain;

import com.gtnewhorizons.angelica.api.terrain.TerrainSearch;
import com.gtnewhorizons.angelica.mixins.interfaces.ViewportSearch;
import org.embeddedt.embeddium.impl.render.viewport.Viewport;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;

@Mixin(value = Viewport.class, remap = false)
public abstract class MixinViewport implements ViewportSearch {
    // The search may run on a worker after the render thread has restored its previous view.
    @Unique private final TerrainSearch angelica$search = TerrainSearch.current();

    @Override
    public TerrainSearch angelica$getSearch() {
        return angelica$search;
    }
}
