package com.gtnewhorizons.angelica.mixins.early.celeritas.terrain;

import net.minecraft.client.renderer.tileentity.TileEntityRendererPiston;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.Constant;
import org.spongepowered.asm.mixin.injection.ModifyConstant;

@Mixin(TileEntityRendererPiston.class)
public class MixinTileEntityRendererPiston {

    // Vanilla stops drawing when the move is over. The section's mesh has the block only after its next rebuild, which also drops the tile entity.
    @ModifyConstant(method = "renderTileEntityAt(Lnet/minecraft/tileentity/TileEntityPiston;DDDF)V", constant = @Constant(floatValue = 1.0F, ordinal = 0))
    private float angelica$drawUntilRebuilt(float maxProgress) {
        return Float.MAX_VALUE;
    }
}
