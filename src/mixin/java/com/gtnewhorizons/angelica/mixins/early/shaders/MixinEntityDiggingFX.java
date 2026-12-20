package com.gtnewhorizons.angelica.mixins.early.shaders;

import com.gtnewhorizons.angelica.mixins.interfaces.ParticleExtension;
import com.gtnewhorizons.angelica.rendering.particles.ParticleIds;
import net.minecraft.block.Block;
import net.minecraft.client.particle.EntityDiggingFX;
import net.minecraft.world.World;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(EntityDiggingFX.class)
public class MixinEntityDiggingFX {

    @Inject(method = "<init>(Lnet/minecraft/world/World;DDDDDDLnet/minecraft/block/Block;II)V", at = @At("TAIL"))
    private void angelica$tagWithBlock(World world, double x, double y, double z, double motionX, double motionY, double motionZ, Block block, int metadata, int side, CallbackInfo ci) {
        ((ParticleExtension) this).angelica$setParticleIds(ParticleIds.forBlock(block, metadata));
    }
}
