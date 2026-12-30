package com.gtnewhorizons.angelica.mixins.early.angelica;

import com.gtnewhorizons.angelica.vulkan.VulkanGate;
import com.llamalad7.mixinextras.injector.v2.WrapWithCondition;
import net.minecraft.client.Minecraft;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(Minecraft.class)
public abstract class MixinMinecraft_BackendShutdown {

    @WrapWithCondition(method = "shutdownMinecraftApplet", at = @At(value = "INVOKE", target = "Lorg/lwjgl/opengl/Display;destroy()V", remap = false))
    private boolean angelica$mayDestroyWindow() {
        return VulkanGate.shutdown();
    }
}
