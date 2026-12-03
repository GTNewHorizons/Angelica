package com.gtnewhorizons.angelica.rendering.tesr;

import com.gtnewhorizons.angelica.api.tesr.TesrMeshProvider;
import com.gtnewhorizons.angelica.api.tesr.culling.TesrCullPredicate;
import com.gtnewhorizons.angelica.glsm.GLSMMatrices;
import net.coderbot.iris.uniforms.CapturedRenderingState;
import net.minecraft.tileentity.TileEntity;

public final class TesrProviderDispatch {

    private TesrProviderDispatch() {}

    public static boolean canSkip(Object renderer, TileEntity tileEntity) {
        return renderer instanceof TesrCullPredicate predicate && predicate.angelica$canSkipRender(tileEntity);
    }

    /**
     * Item renderers often hand a world-less dummy TE to the dispatcher, and some mods override getBlockMetadata()
     * to read the world unconditionally (e.g. EFR shulker boxes), so don't call it without a world.
     */
    public static int blockMetadata(TileEntity te) {
        if (te == null) return 0;
        if (te.getWorldObj() == null) return Math.max(0, te.blockMetadata);
        return te.getBlockMetadata();
    }

    public static boolean tryRender(Object renderer, TileEntity te, double x, double y, double z) {
        if (!(renderer instanceof TesrMeshProvider provider)) return false;
        final Object key = provider.angelica$meshKey(te);
        if (key == null) return false;

        CapturedRenderingState.INSTANCE.pushCurrentBlockEntity();
        CapturedRenderingState.INSTANCE.setCurrentBlockEntity(te == null ? null : te.getBlockType(), blockMetadata(te));
        GLSMMatrices.glPushMatrix();
        try {
            provider.angelica$transform(te, x, y, z);
            AngelicaTesrMeshCache.INSTANCE.renderCached(key, provider.angelica$meshDirty(te), provider, te);
        } finally {
            GLSMMatrices.glPopMatrix();
            CapturedRenderingState.INSTANCE.popCurrentBlockEntity();
        }
        return true;
    }
}
