package com.gtnewhorizons.angelica.mixins.early.dragonapi;

import com.gtnewhorizons.angelica.rendering.tesr.RenderDispatch;
import net.minecraft.client.renderer.entity.Render;
import net.minecraft.entity.Entity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

@Pseudo
@Mixin(targets = "Reika/DragonAPI/Instantiable/Event/Client/EntityRenderEvent", remap = false)
public class MixinEntityRenderEvent {

    @Redirect(method = "fire", at = @At(value = "INVOKE", target = "Lnet/minecraft/client/renderer/entity/Render;doRender(Lnet/minecraft/entity/Entity;DDDFF)V", remap = true), require = 1)
    private static void angelica$observeDoRender(Render render, Entity entity, double x, double y, double z, float yaw, float partialTicks) {
        RenderDispatch.renderEntity(render, entity, x, y, z, yaw, partialTicks);
    }
}
