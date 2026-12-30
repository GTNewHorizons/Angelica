package com.gtnewhorizons.angelica.spirv.uniform;

import com.gtnewhorizons.angelica.spirv.link.UniformMemberInfo;
import com.gtnewhorizons.angelica.spirv.util.MemoryAccess;
import org.lwjgl.system.MemoryUtil;

import java.nio.FloatBuffer;

public final class Std140Writer {

    public static final int MAT_COLUMN_STRIDE_BYTES = 16;
    private static final int MAT_COLUMN_STRIDE_FLOATS = MAT_COLUMN_STRIDE_BYTES / 4;

    private Std140Writer() {}

    public static void write(FloatBuffer ubo, UniformMemberInfo info, float[] src, int srcCount) {
        transfer(ubo, info, src, srcCount, false);
    }

    public static boolean matches(FloatBuffer ubo, UniformMemberInfo info, float[] src, int srcCount) {
        return transfer(ubo, info, src, srcCount, true);
    }

    private static boolean transfer(FloatBuffer ubo, UniformMemberInfo info, float[] src, int srcCount, boolean compare) {
        final int rows = info.vectorSize();
        final int cols = info.columns();
        if (rows <= 0 || cols <= 0) {
            throw new IllegalStateException("UniformMemberInfo missing type descriptor (vectorSize=" + rows + ", columns=" + cols + "). SPVC reflection failed to capture the member's type - cannot dispatch std140 layout.");
        }
        final int floatsPerElement = rows * cols;
        if (floatsPerElement == 0) return true;

        final int arrayLen = info.arrayLen();
        final int maxFromSrc = src.length / floatsPerElement;
        final int count = Math.min(Math.min(srcCount, arrayLen), maxFromSrc);
        if (count <= 0) return true;

        final int byteOffset = info.offset();
        final int elementStrideBytes = info.arrayStride() > 0 ? info.arrayStride() : floatsPerElement * 4;

        final boolean elementContig = (cols == 1) || rows == 4;

        if (elementContig) {
            if (elementStrideBytes == floatsPerElement * 4) {
                return bulk(ubo, byteOffset >> 2, src, 0, floatsPerElement * count, compare);
            }
            for (int e = 0; e < count; e++) {
                if (!bulk(ubo, (byteOffset + e * elementStrideBytes) >> 2,
                    src, e * floatsPerElement, floatsPerElement, compare)) return false;
            }
            return true;
        }

        for (int e = 0; e < count; e++) {
            final int elementByteOffset = byteOffset + e * elementStrideBytes;
            final int srcOffset = e * floatsPerElement;
            for (int c = 0; c < cols; c++) {
                if (!column(ubo, elementByteOffset + c * MAT_COLUMN_STRIDE_BYTES, src, srcOffset + c * rows, rows, compare)) return false;
            }
        }
        return true;
    }

    private static boolean bulk(FloatBuffer ubo, int dstFloatIdx, float[] src, int srcOff, int floats, boolean compare) {
        if (floats <= 0) return true;
        final int writableFloats = ubo.capacity() - dstFloatIdx;
        if (writableFloats <= 0) return true;
        final int writeN = Math.min(floats, writableFloats);
        final long dstAddr = MemoryUtil.memAddress(ubo) + ((long) dstFloatIdx) * 4L;
        if (compare) return same(dstAddr, src, srcOff, writeN);
        MemoryAccess.copyFloatsToAddr(src, srcOff, dstAddr, writeN);
        return true;
    }

    private static boolean column(FloatBuffer ubo, int byteOffset, float[] src, int srcOffset, int n, boolean compare) {
        final int floatOffset = byteOffset >> 2;
        final int writableFloats = Math.max(0, ubo.capacity() - floatOffset);
        final int writeN = Math.min(n, writableFloats);
        if (writeN > 0) {
            final long dstAddr = MemoryUtil.memAddress(ubo) + ((long) floatOffset) * 4L;
            if (!compare) MemoryAccess.copyFloatsToAddr(src, srcOffset, dstAddr, writeN);
            else if (!same(dstAddr, src, srcOffset, writeN)) return false;
        }
        final int padN = Math.min(MAT_COLUMN_STRIDE_FLOATS, writableFloats) - writeN;
        if (padN > 0) {
            final long padAddr = MemoryUtil.memAddress(ubo) + ((long) (floatOffset + writeN)) * 4L;
            for (int i = 0; i < padN; i++) {
                if (!compare) MemoryUtil.memPutFloat(padAddr + ((long) i) * 4L, 0f);
                else if (MemoryUtil.memGetInt(padAddr + ((long) i) * 4L) != 0) return false;
            }
        }
        return true;
    }

    private static boolean same(long addr, float[] src, int srcOff, int floats) {
        for (int i = 0; i < floats; i++) {
            if (MemoryUtil.memGetInt(addr + ((long) i) * 4L) != Float.floatToRawIntBits(src[srcOff + i])) return false;
        }
        return true;
    }
}
