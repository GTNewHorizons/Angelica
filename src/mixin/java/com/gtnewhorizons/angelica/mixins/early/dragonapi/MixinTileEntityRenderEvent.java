package com.gtnewhorizons.angelica.mixins.early.dragonapi;

import com.gtnewhorizons.angelica.rendering.tesr.RenderDispatch;
import net.minecraft.client.renderer.tileentity.TileEntitySpecialRenderer;
import net.minecraft.tileentity.TileEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

@Pseudo
@Mixin(targets = "Reika/DragonAPI/Instantiable/Event/Client/TileEntityRenderEvent", remap = false)
public class MixinTileEntityRenderEvent {

    @Redirect(method = "fire", at = @At(value = "INVOKE", target = "Lnet/minecraft/client/renderer/tileentity/TileEntitySpecialRenderer;renderTileEntityAt(Lnet/minecraft/tileentity/TileEntity;DDDF)V", remap = true), require = 1)
    private static void angelica$dispatchTesrProvider(TileEntitySpecialRenderer renderer, TileEntity te, double x, double y, double z, float partialTicks) {
        RenderDispatch.renderTileEntity(renderer, te, x, y, z, partialTicks);
    }
}
