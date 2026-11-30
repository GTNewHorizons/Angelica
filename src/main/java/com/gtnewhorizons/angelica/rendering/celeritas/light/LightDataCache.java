package com.gtnewhorizons.angelica.rendering.celeritas.light;

import com.gtnewhorizons.angelica.compat.ModStatus;
import com.gtnewhorizons.angelica.compat.cubicchunks.CubicChunksAPI;
import com.gtnewhorizons.angelica.dynamiclights.DynamicLights;
import com.gtnewhorizons.angelica.rendering.celeritas.world.WorldSlice;
import lombok.Getter;
import lombok.Setter;
import net.minecraft.block.Block;
import net.minecraft.world.EnumSkyBlock;
import net.minecraft.world.IBlockAccess;
import net.minecraft.world.World;
import org.embeddedt.embeddium.impl.model.light.data.LightDataAccess;

@Setter
public class LightDataCache extends LightDataAccess {
    private IBlockAccess world;
    /** Skips BlockLightProvider RGB for users that drop it, takes effect on the next reset */
    @Getter
    private boolean rgbDisabled;

    /**
     * Doing this to force packs like Steadfast's water to work properly. A World gets the same raw read so bakes
     * outside the mesher match it, other block accesses have no raw sky light to read.
     */
    private static int skyLight(IBlockAccess world, Block block, int x, int y, int z, int neighborMaxed) {
        if (!block.getMaterial().isLiquid()) return neighborMaxed;
        if (world instanceof WorldSlice slice) return slice.getRawSkyLight(x, y, z);
        if (world instanceof World realWorld) return rawSkyLight(realWorld, x, y, z);
        return neighborMaxed;
    }

    // Same bounds as WorldSlice.getRawSkyLight
    private static int rawSkyLight(World world, int x, int y, int z) {
        if (outsideWorld(world, x, y, z)) return 15;
        return world.getSavedLightValue(EnumSkyBlock.Sky, x, y, z);
    }

    private static boolean outsideWorld(World world, int x, int y, int z) {
        final int minHeight = ModStatus.isCubicChunksLoaded ? CubicChunksAPI.getMinHeight(world) : 0;
        final int maxHeight = ModStatus.isCubicChunksLoaded ? CubicChunksAPI.getMaxHeight(world) : 256;
        return y < minHeight || y >= maxHeight || x < -30_000_000 || z < -30_000_000 || x >= 30_000_000 || z >= 30_000_000;
    }

    /**
     * Packed like getLightBrightnessForSkyBlocks. A World is read the way the mesher's WorldSlice reads it so bakes
     * outside the mesher match: full sky outside the world (World clamps y below 0 instead) and no dynamic light.
     */
    private static int lightBrightness(IBlockAccess world, int x, int y, int z) {
        if (!(world instanceof World realWorld)) return world.getLightBrightnessForSkyBlocks(x, y, z, 0);
        if (outsideWorld(realWorld, x, y, z)) return 15 << 20;
        return DynamicLights.getLightWithoutDynamicLight(realWorld, x, y, z, 0);
    }

    @Override
    protected int compute(int x, int y, int z) {
        final IBlockAccess world = this.world;
        final Block block = world.getBlock(x, y, z);

        final boolean fo = block.isOpaqueCube();
        final boolean fc = block.isNormalCube();
        final int lu = block.getLightValue(world, x, y, z);

        // Optimize: skip light calculation for opaque blocks with no luminance
        final int bl, sl;
        if (fo && lu == 0) {
            bl = 0;
            sl = 0;
        } else {
            final int packed = lightBrightness(world, x, y, z);
            bl = (packed >> 4) & 0xF;
            sl = skyLight(world, block, x, y, z, (packed >> 20) & 0xF);
        }

        // AO value - blocks that emit light don't contribute to AO
        final float ao = lu == 0 ? block.getAmbientOcclusionLightValue() : 1.0f;

        // Opacity check - true if block is view-blocking (solid blocks)
        final boolean op = block.getMaterial().isOpaque() && block.getLightOpacity() > 0;

        return packFC(fc) | packFO(fo) | packOP(op) | packAO(ao) | packLU(lu) | packSL(sl) | packBL(bl);
    }
}
