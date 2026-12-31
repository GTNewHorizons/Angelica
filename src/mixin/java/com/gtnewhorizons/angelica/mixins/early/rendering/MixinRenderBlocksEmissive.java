package com.gtnewhorizons.angelica.mixins.early.rendering;

import com.gtnewhorizons.angelica.render.EmissiveTextureHelper;
import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import net.minecraft.block.Block;
import net.minecraft.client.renderer.RenderBlocks;
import net.minecraft.client.renderer.Tessellator;
import net.minecraft.world.IBlockAccess;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(RenderBlocks.class)
public class MixinRenderBlocksEmissive {

    @ModifyReturnValue(method = "renderStandardBlock", at = @At("TAIL"))
    private boolean angelica$renderEmissiveOverlay(boolean rendered, Block block, int x, int y, int z) {
        if (!EmissiveTextureHelper.hasAnyEmissive()) return rendered;

        RenderBlocks self = (RenderBlocks)(Object)this;
        IBlockAccess world = self.blockAccess;
        if (world == null) return rendered;

        int meta = world.getBlockMetadata(x, y, z);

        boolean hasEmissive = false;
        for (int side = 0; side < 6; side++) {
            if (EmissiveTextureHelper.getEmissiveIcon(block, side, meta) != null) {
                hasEmissive = true;
                break;
            }
        }
        if (!hasEmissive) return rendered;

        Tessellator tess = Tessellator.instance;
        tess.setBrightness(0xF000F0);

        EmissiveTextureHelper.renderEmissiveBlockOverlay(self, block, x, y, z, meta);
        return rendered;
    }
}
