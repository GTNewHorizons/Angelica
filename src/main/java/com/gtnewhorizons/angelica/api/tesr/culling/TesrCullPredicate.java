package com.gtnewhorizons.angelica.api.tesr.culling;

import net.minecraft.tileentity.TileEntity;

/** Implement on a TESR to opt into per-instance culling in Celeritas world passes. */
@FunctionalInterface
public interface TesrCullPredicate {

    /** Return true if the entire TESR dispatch can be skipped for this instance in the current pass. */
    boolean angelica$canSkipRender(TileEntity tileEntity);
}
