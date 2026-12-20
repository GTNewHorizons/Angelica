package com.gtnewhorizons.angelica.mixins.early.shaders;

import com.gtnewhorizons.angelica.mixins.interfaces.ParticleExtension;
import com.gtnewhorizons.angelica.rendering.particles.ParticleIds;
import net.minecraft.client.particle.EntityFX;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(EntityFX.class)
public class MixinEntityFX_ParticleIds implements ParticleExtension {

    @Unique private int angelica$particleIds;

    @Inject(method = "<init>(Lnet/minecraft/world/World;DDD)V", at = @At("TAIL"))
    private void angelica$tagByClass(CallbackInfo ci) {
        angelica$particleIds = ParticleIds.forClass(((Object) this).getClass());
    }

    @Override
    public int angelica$getParticleIds() {
        return angelica$particleIds;
    }

    @Override
    public void angelica$setParticleIds(int packedIds) {
        angelica$particleIds = packedIds;
    }
}
