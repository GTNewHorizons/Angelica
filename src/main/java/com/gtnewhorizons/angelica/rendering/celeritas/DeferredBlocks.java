package com.gtnewhorizons.angelica.rendering.celeritas;

import it.unimi.dsi.fastutil.ints.IntArrayList;
import it.unimi.dsi.fastutil.objects.ReferenceArrayList;
import net.minecraft.block.Block;
import org.embeddedt.embeddium.impl.render.chunk.terrain.material.Material;

public final class DeferredBlocks {
    // x | z << 4 | y << 8 | passMask << 12 | meta << 14
    private final IntArrayList packed = new IntArrayList();
    private final ReferenceArrayList<Block> blocks = new ReferenceArrayList<>();
    private final ReferenceArrayList<Material> overrides = new ReferenceArrayList<>();

    public void add(int x, int y, int z, Block block, int meta, int passMask, Material override) {
        packed.add((x & 15) | (z & 15) << 4 | (y & 15) << 8 | passMask << 12 | meta << 14);
        blocks.add(block);
        overrides.add(override);
    }

    public int size() {
        return blocks.size();
    }

    public int x(int i) {
        return packed.getInt(i) & 15;
    }

    public int y(int i) {
        return packed.getInt(i) >> 8 & 15;
    }

    public int z(int i) {
        return packed.getInt(i) >> 4 & 15;
    }

    public boolean hasPass(int i, int pass) {
        return (packed.getInt(i) >> 12 & 1 << pass) != 0;
    }

    public int meta(int i) {
        return packed.getInt(i) >>> 14;
    }

    public Block block(int i) {
        return blocks.get(i);
    }

    /** The shader pack's material, or null when the block picks its own. */
    public Material override(int i) {
        return overrides.get(i);
    }

    public void clear() {
        packed.clear();
        blocks.clear();
        overrides.clear();
    }
}
