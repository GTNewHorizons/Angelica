package com.gtnewhorizons.angelica.mixins.late.client.galaxyspace;

import net.minecraft.entity.EntityLivingBase;
import net.minecraft.util.Vec3;
import net.minecraft.world.World;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Pseudo
@Mixin(targets = "galaxyspace.core.handler.GSPlanetFogHandler", remap = false)
public abstract class MixinGSPlanetFogHandler {

    @Shadow(remap = false)
    private static boolean isFoggyDimension(World world) {
        throw new AssertionError();
    }

    @Inject(
        method = "getFogBlendColour(Lnet/minecraft/world/World;Lnet/minecraft/entity/EntityLivingBase;IIIFFFD)Lnet/minecraft/util/Vec3;",
        at = @At("HEAD"),
        cancellable = true,
        remap = false,
        require = 0,
        expect = 0)
    private static void angelica$skipNonFoggyDimension(
            World world, EntityLivingBase playerEntity, int playerX, int playerY, int playerZ,
            float defR, float defG, float defB, double renderPartialTicks,
            CallbackInfoReturnable<Vec3> cir) {
        if (!isFoggyDimension(world)) {
            cir.setReturnValue(Vec3.createVectorHelper(defR, defG, defB));
        }
    }
}
