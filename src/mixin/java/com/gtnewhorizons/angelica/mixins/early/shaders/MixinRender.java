package com.gtnewhorizons.angelica.mixins.early.shaders;

import com.gtnewhorizons.angelica.experimental.surround.Surround;
import net.coderbot.iris.Iris;
import net.coderbot.iris.pipeline.WorldRenderingPipeline;
import com.gtnewhorizons.angelica.rendering.tesr.EntityShadowBatcher;
import com.gtnewhorizons.angelica.rendering.tesr.TesrBatchRenderer;
import net.coderbot.iris.uniforms.CapturedRenderingState;
import net.minecraft.client.renderer.entity.Render;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(Render.class)
public class MixinRender {
    @Inject(method = "renderShadow(Lnet/minecraft/entity/Entity;DDDFF)V", at = @At("HEAD"), cancellable = true)
    private void angelica$checkShouldSkipDefaultShadow(CallbackInfo ci) {
        final WorldRenderingPipeline pipeline = Iris.getPipelineManager().getPipelineNullable();

        if (pipeline != null && pipeline.shouldDisableVanillaEntityShadows()) {
            ci.cancel();
        }
    }

    @Surround(method = "renderShadow(Lnet/minecraft/entity/Entity;DDDFF)V")
    private void angelica$setEntityShadow() {
        @Surround.Carry
        final boolean tagged = TesrBatchRenderer.deferredPipeline() != null;
        if (tagged) {
            CapturedRenderingState.INSTANCE.pushCurrentEntityAndItem();
            CapturedRenderingState.INSTANCE.setCurrentNamedEntity(EntityShadowBatcher.ENTITY_SHADOW);
        }
    }

    @Surround.Finally
    private void angelica$resetEntityShadow(@Surround.Carry boolean tagged) {
        if (tagged) {
            CapturedRenderingState.INSTANCE.popCurrentEntityAndItem();
        }
    }
}
