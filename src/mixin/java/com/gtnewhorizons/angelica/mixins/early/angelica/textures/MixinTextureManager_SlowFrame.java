package com.gtnewhorizons.angelica.mixins.early.angelica.textures;

import com.gtnewhorizons.angelica.glsm.profiling.SlowFrameLog;
import com.gtnewhorizons.angelica.profiling.SlowFrames;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import net.minecraft.client.renderer.texture.ITextureObject;
import net.minecraft.client.renderer.texture.TextureManager;
import net.minecraft.client.resources.IResourceManager;
import net.minecraft.util.ResourceLocation;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(TextureManager.class)
public class MixinTextureManager_SlowFrame {

    @WrapOperation(method = "loadTexture", at = @At(value = "INVOKE", target = "Lnet/minecraft/client/renderer/texture/ITextureObject;loadTexture(Lnet/minecraft/client/resources/IResourceManager;)V"))
    private void angelica$noteTextureLoad(ITextureObject texture, IResourceManager resources, Operation<Void> original, ResourceLocation location, ITextureObject registered) {
        final Object previous = SlowFrameLog.onTextureBegin(SlowFrames.textureName(location, texture));
        try {
            original.call(texture, resources);
        } finally {
            SlowFrameLog.onTextureEnd(previous);
        }
    }
}
