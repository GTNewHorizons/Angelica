package com.gtnewhorizons.angelica.mixins.early.shaders;

import com.gtnewhorizons.angelica.experimental.surround.Surround;
import com.gtnewhorizons.angelica.rendering.particles.ParticleIds;
import net.minecraft.client.renderer.EntityRenderer;
import net.minecraft.client.renderer.texture.TextureManager;
import net.minecraft.util.ResourceLocation;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

// priority 1002: applies after Dynamic Surroundings' 1001 renderRainSnow overwrite, which has no bind to wrap (expect = 0)
@Mixin(value = EntityRenderer.class, priority = 1002)
public class MixinEntityRenderer_WeatherParticleIds {

    @Surround(method = "renderRainSnow", at = @At(value = "INVOKE", target = "Lnet/minecraft/client/renderer/texture/TextureManager;bindTexture(Lnet/minecraft/util/ResourceLocation;)V"), expect = 0)
    private void iris$weatherParticleIds(TextureManager textureManager, ResourceLocation texture) {
        ParticleIds.bindWeather(texture);
    }
}
