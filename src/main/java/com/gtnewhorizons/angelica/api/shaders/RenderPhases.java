package com.gtnewhorizons.angelica.api.shaders;

import com.gtnewhorizons.angelica.glsm.hooks.GLSMHooks;
import net.coderbot.iris.Iris;
import net.coderbot.iris.layer.GbufferPrograms;
import net.coderbot.iris.pipeline.WorldRenderingPhase;
import net.coderbot.iris.pipeline.WorldRenderingPipeline;
import net.coderbot.iris.uniforms.CapturedRenderingState;
import net.coderbot.iris.uniforms.EntityIdHelper;
import net.minecraft.entity.Entity;

public final class RenderPhases {
    private RenderPhases() {}

    public static final class Sky {
        private WorldRenderingPipeline pipeline;
        private WorldRenderingPhase previous;

        public void begin() {
            if (!ShaderPacks.isInUse()) return;
            if (pipeline != null) throw new IllegalStateException("Sky phase already active");
            pipeline = Iris.getPipelineManager().getPipelineNullable();
            if (pipeline == null) return;
            previous = pipeline.getPhase();
            pipeline.setPhase(WorldRenderingPhase.CUSTOM_SKY);
        }

        public void end() {
            if (pipeline == null) return;
            pipeline.setPhase(previous);
            pipeline = null;
            previous = null;
        }
    }

    public static Boolean beginTranslucentEntities() {
        GbufferPrograms.beginEntities();
        return GbufferPrograms.beginTranslucencyDeclaration(Boolean.TRUE);
    }

    public static void setEntity(Entity entity) {
        CapturedRenderingState.INSTANCE.setCurrentEntityAndItem(EntityIdHelper.getEntityId(entity), 0);
    }

    public static void endTranslucentEntities(Boolean previous) {
        CapturedRenderingState.INSTANCE.setCurrentEntityAndItem(-1, 0);
        GbufferPrograms.endTranslucencyDeclaration(previous);
        GbufferPrograms.endEntities();
    }

    public static void beginBlockEntities() {
        GbufferPrograms.beginBlockEntities();
    }

    public static void endBlockEntities() {
        GbufferPrograms.endBlockEntities();
    }

    public static void resolvePendingProgram() {
        GLSMHooks.resolvePendingProgram();
    }
}
