package com.gtnewhorizons.angelica.mixins.early.angelica;

import com.gtnewhorizons.angelica.loading.DisplayBackends;
import net.minecraftforge.client.ForgeHooksClient;
import org.lwjgl.opengl.PixelFormat;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import javax.imageio.ImageIO;

@Mixin(value = ForgeHooksClient.class, remap = false)
public abstract class MixinForgeHooksClient_BackendDisplay {

    @Shadow static int stencilBits;

    @Inject(method = "createDisplay", at = @At("HEAD"), cancellable = true)
    private static void angelica$createDisplay(CallbackInfo ci) {
        if (DisplayBackends.takeWindow(MixinForgeHooksClient_BackendDisplay::angelica$pixelFormat)) ci.cancel();
    }

    @Unique
    private static Object angelica$pixelFormat() {
        ImageIO.setUseCache(false);
        stencilBits = 8;
        return new PixelFormat().withDepthBits(24).withStencilBits(stencilBits);
    }
}
