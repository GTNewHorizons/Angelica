package com.gtnewhorizons.angelica.api.terrain;

import com.prupe.mcpatcher.ctm.CTMUtils;
import net.minecraft.block.Block;
import net.minecraft.util.IIcon;
import net.minecraft.world.IBlockAccess;

public final class ConnectedTextures {
    private ConnectedTextures() {}

    public static IIcon getBlockIcon(IIcon icon, Block block, IBlockAccess world, int x, int y, int z, int face) {
        return CTMUtils.getBlockIcon(icon, block, world, x, y, z, face);
    }

    public static IIcon getBlockIcon(IIcon icon, Block block, int face, int metadata) {
        return CTMUtils.getBlockIcon(icon, block, face, metadata);
    }
}
