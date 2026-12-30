package com.gtnewhorizons.angelica.vulkan.resource;

import com.gtnewhorizons.angelica.glsm.GLTypes;
import com.gtnewhorizons.angelica.gpu.texture.PackState;
import com.gtnewhorizons.angelica.gpu.texture.PixelCodec;
import com.gtnewhorizons.angelica.gpu.texture.TexelLayout;
import org.jetbrains.annotations.Nullable;
import org.lwjgl.opengl.GL11;
import org.lwjgl.system.MemoryUtil;

import java.nio.ByteBuffer;

public final class ClearPattern {

    private static final int RGBA_BYTES = 16;
    static final int TILE_BYTES = 48 * 85;

    private final long rgba = MemoryUtil.nmemAllocChecked(RGBA_BYTES + TILE_BYTES);
    private final long tile = rgba + RGBA_BYTES;
    private int size;

    public static int elementSize(int internalFormat) {
        final TexelLayout target = TexelLayout.ofTexelBuffer(internalFormat);
        return target == null ? 0 : target.texelBytes();
    }

    public static int check(int internalFormat, int format, int type) {
        final TexelLayout target = TexelLayout.ofTexelBuffer(internalFormat);
        if (target == null) return GL11.GL_INVALID_ENUM;
        if (PixelCodec.isIntegerFormat(format) != target.isInteger()) return GL11.GL_INVALID_OPERATION;
        if (!PixelCodec.isColorFormat(format)) return GL11.GL_INVALID_VALUE;
        try {
            PixelCodec.validate(format, type);
        } catch (IllegalArgumentException _) {
            return GL11.GL_INVALID_VALUE;
        }
        return GL11.GL_NO_ERROR;
    }

    public void set(int internalFormat, int format, int type, @Nullable ByteBuffer data) {
        final TexelLayout target = TexelLayout.ofTexelBuffer(internalFormat);
        size = target.texelBytes();
        if (data == null) {
            MemoryUtil.memSet(tile, 0, TILE_BYTES);
            return;
        }
        if (data.remaining() < GLTypes.pixelBytes(format, type)) throw new IllegalArgumentException("clear value of " + data.remaining() + " bytes");
        final TexelLayout layout = PixelCodec.decodeToRgba32(format, type, MemoryUtil.memAddress(data), 1, rgba);
        PixelCodec.packColor(rgba, layout, GL11.GL_RGBA, RGBA_BYTES, 1, 1, false, false, target.glFormat(), target.glType(), PackState.TIGHT, tile);
        for (int filled = size; filled < TILE_BYTES; filled *= 2) {
            MemoryUtil.memCopy(tile, tile + filled, Math.min(filled, TILE_BYTES - filled));
        }
    }

    public void write(long destination, long bytes) {
        for (long done = 0L; done < bytes; done += TILE_BYTES) {
            MemoryUtil.memCopy(tile, destination + done, Math.min(TILE_BYTES, bytes - done));
        }
    }

    public long fillWord() {
        final int word = MemoryUtil.memGetInt(tile);
        for (int i = 4; i < size; i += 4) {
            if (MemoryUtil.memGetInt(tile + i) != word) return -1L;
        }
        return word & 0xFFFFFFFFL;
    }

    public void free() {
        MemoryUtil.nmemFree(rgba);
    }
}
