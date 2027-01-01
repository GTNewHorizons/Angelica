package com.gtnewhorizons.angelica.rendering.tesr;

import com.gtnewhorizons.angelica.config.AngelicaConfig;
import com.gtnewhorizons.angelica.glsm.GLSMDraws;
import com.gtnewhorizons.angelica.mixins.interfaces.IBatchEligibility;
import net.minecraft.client.renderer.entity.Render;
import net.minecraft.client.renderer.tileentity.TileEntitySpecialRenderer;
import net.minecraft.entity.Entity;
import net.minecraft.tileentity.TileEntity;

/** Shared by the vanilla dispatchers and DragonAPI, whose ASM replaces their renderer calls. */
public final class RenderDispatch {
    private RenderDispatch() {}

    public static void renderEntity(Render render, Entity entity, double x, double y, double z, float yaw, float partialTicks) {
        if (!AngelicaConfig.enableEntityBatching) {
            render.doRender(entity, x, y, z, yaw, partialTicks);
            return;
        }
        final IBatchEligibility holder = (IBatchEligibility) render;
        final byte state = holder.angelica$batchState();
        final boolean recording = AngelicaConfig.entityShadowReplayEnabled() && EntityShadowReplay.beginRenderer(render, entity, partialTicks, state);
        final int outerTint = ModelPartBatcher.INSTANCE.beginEntityTint(entity);
        BatchEligibility.begin(state, GLSMDraws.drawCalls);
        boolean completed = false;
        try {
            render.doRender(entity, x, y, z, yaw, partialTicks);
            completed = true;
        } finally {
            ModelPartBatcher.INSTANCE.endEntityTint(outerTint);
            final byte next = BatchEligibility.end(state, GLSMDraws.drawCalls);
            if (recording) EntityShadowReplay.endRenderer(completed, next);
            if (next != state) {
                holder.angelica$setBatchState(next);
                BatchEligibility.onStateChange(render, next);
            }
        }
    }

    public static void renderTileEntity(TileEntitySpecialRenderer renderer, TileEntity te, double x, double y, double z, float partialTicks) {
        TesrBatchRenderer.INSTANCE.beginScope();
        try {
            if (AngelicaConfig.enableTESRProviderDispatch && TesrProviderDispatch.tryRender(renderer, te, x, y, z)) return;
            if (!AngelicaConfig.enableEntityBatching) {
                renderer.renderTileEntityAt(te, x, y, z, partialTicks);
                return;
            }

            final IBatchEligibility holder = (IBatchEligibility) renderer;
            final byte state = holder.angelica$batchState();
            BatchEligibility.begin(state, GLSMDraws.drawCalls);
            try {
                renderer.renderTileEntityAt(te, x, y, z, partialTicks);
            } finally {
                final byte next = BatchEligibility.end(state, GLSMDraws.drawCalls);
                if (next != state) {
                    holder.angelica$setBatchState(next);
                    BatchEligibility.onStateChange(renderer, next);
                }
            }
        } finally {
            TesrBatchRenderer.INSTANCE.endScope();
        }
    }
}
