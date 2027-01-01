package com.gtnewhorizons.angelica.api.terrain;

import net.minecraft.world.IBlockAccess;
import net.minecraft.world.World;

/** Read-only world snapshot supplied to terrain mesh builders. */
public interface MeshBlockAccess extends IBlockAccess {
    /** World identity only. Read blocks through the snapshot on mesh workers. */
    World getWorld();
    boolean containsBlock(int x, int y, int z);
}
