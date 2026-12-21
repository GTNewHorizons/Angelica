package com.gtnewhorizons.angelica.mixins.late.client.dsurround;

import com.gtnewhorizons.angelica.experimental.surround.Surround;
import com.gtnewhorizons.angelica.rendering.particles.ParticleIds;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Pseudo
@Mixin(targets = "org.blockartistry.mod.DynSurround.client.weather.StormRenderer", remap = false)
public class MixinStormRenderer {

    @Surround(id = "rainIds", method = "render(Lnet/minecraft/client/renderer/EntityRenderer;F)V", require = 1,
        at = @At(value = "INVOKE", target = "Lnet/minecraft/client/renderer/texture/TextureManager;bindTexture(Lnet/minecraft/util/ResourceLocation;)V", ordinal = 0, remap = true))
    private void angelica$rainIds() {
        ParticleIds.bindWeather(true);
    }

    @Surround(id = "snowIds", method = "render(Lnet/minecraft/client/renderer/EntityRenderer;F)V", require = 1,
        at = @At(value = "INVOKE", target = "Lnet/minecraft/client/renderer/texture/TextureManager;bindTexture(Lnet/minecraft/util/ResourceLocation;)V", ordinal = 1, remap = true))
    private void angelica$snowIds() {
        ParticleIds.bindWeather(false);
    }

    // AuroraRenderer draws next in the same pass: clear the weather ID to keep it untagged
    @Inject(method = "render(Lnet/minecraft/client/renderer/EntityRenderer;F)V", at = @At("RETURN"))
    private void angelica$clearIds(CallbackInfo ci) {
        ParticleIds.bind(0);
    }
}
