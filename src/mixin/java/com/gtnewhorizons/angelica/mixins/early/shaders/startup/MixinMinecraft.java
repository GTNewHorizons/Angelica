package com.gtnewhorizons.angelica.mixins.early.shaders.startup;

import com.gtnewhorizons.angelica.glsm.GLStateManager;
import net.coderbot.iris.Iris;
import net.minecraft.client.Minecraft;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(Minecraft.class)
public class MixinMinecraft {

    @Unique
    private static boolean angelica$hasFirstInit;

    @Inject(method = "startGame", at = @At(value = "INVOKE", remap = false, shift = At.Shift.AFTER, target = "Lcpw/mods/fml/client/FMLClientHandler;finishMinecraftLoading()V"))
    private void angelica$compileShadersDuringSplash(CallbackInfo ci) {
        if (GLStateManager.isMainThread()) {
            Iris.compileDuringSplash();
        }
    }

    @Inject(method = "startGame", at = @At(value = "INVOKE", remap = false, shift = At.Shift.AFTER, target = "Lcpw/mods/fml/client/FMLClientHandler;onInitializationComplete()V"))
    public void angelica$shadersOnLoadingComplete(CallbackInfo ci) {
        if (!angelica$hasFirstInit && GLStateManager.isMainThread()) {
            angelica$hasFirstInit = true;
            Iris.onLoadingComplete();
        }
    }

}
