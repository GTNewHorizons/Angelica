package com.gtnewhorizons.angelica.vulkan.pipeline;

import com.gtnewhorizons.angelica.glsm.shader.ShaderCacheIO;
import it.unimi.dsi.fastutil.ints.IntArrayList;

import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.util.Arrays;

public final class Formats {

    private static final Interner<IntArrayList, Formats> INTERNED = new Interner<>();

    public final int id;
    public final int depth;
    public final int stencil;
    private final int[] colors;

    private Formats(int id, int[] colors, int depth, int stencil) {
        this.id = id;
        this.colors = colors;
        this.depth = depth;
        this.stencil = stencil;
    }

    public static Formats of(int[] colorsByDrawSlot, int depth, int stencil) {
        final int[] copy = colorsByDrawSlot.clone();
        final IntArrayList key = new IntArrayList(copy);
        key.add(depth);
        key.add(stencil);
        return INTERNED.intern(key, id -> new Formats(id, copy, depth, stencil));
    }

    @Override
    public String toString() {
        return "VkFormats " + Arrays.toString(colors) + ", depth " + depth + ", stencil " + stencil;
    }

    void write(DataOutputStream out) throws IOException {
        ShaderCacheIO.writeInts(out, colors);
        out.writeInt(depth);
        out.writeInt(stencil);
    }

    static Formats read(ByteBuffer in) {
        return of(ShaderCacheIO.readInts(in), in.getInt(), in.getInt());
    }

    public int colorCount() {
        return colors.length;
    }

    public int color(int slot) {
        return colors[slot];
    }
}
