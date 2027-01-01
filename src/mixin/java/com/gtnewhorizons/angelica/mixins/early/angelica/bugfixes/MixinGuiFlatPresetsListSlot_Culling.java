package com.gtnewhorizons.angelica.mixins.early.angelica.bugfixes;

import org.lwjgl.opengl.GL11;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(targets = "net.minecraft.client.gui.GuiFlatPresets$ListSlot")
public class MixinGuiFlatPresetsListSlot_Culling {
    @Inject(
        method = "func_148172_a",
        at = @At(
            value = "INVOKE",
            target = "Lnet/minecraft/client/renderer/entity/RenderItem;renderItemIntoGUI(Lnet/minecraft/client/gui/FontRenderer;Lnet/minecraft/client/renderer/texture/TextureManager;Lnet/minecraft/item/ItemStack;II)V"
        )
    )
    private void angelica$enableFaceCulling(CallbackInfo ci) {
        GL11.glEnable(GL11.GL_CULL_FACE);
    }
}
