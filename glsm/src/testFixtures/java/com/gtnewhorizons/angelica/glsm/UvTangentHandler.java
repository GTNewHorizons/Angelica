package com.gtnewhorizons.angelica.glsm;

import com.gtnewhorizons.angelica.glsm.hooks.GLSMHooks;
import com.gtnewhorizons.angelica.glsm.hooks.ImmediateExtendedAttribHandler;
import com.gtnewhorizons.angelica.glsm.streaming.ExtendedVertexFormats;

import static com.gtnewhorizon.gtnhlib.bytebuf.MemoryUtilities.memGetFloat;
import static com.gtnewhorizon.gtnhlib.bytebuf.MemoryUtilities.memPutFloat;
import static com.gtnewhorizon.gtnhlib.bytebuf.MemoryUtilities.memPutInt;

public final class UvTangentHandler implements ImmediateExtendedAttribHandler {

    private static final int U_ASCENDING = 0x7F007F00;
    private static final int U_DESCENDING = 0x7F7F0000;

    public static ImmediateExtendedAttribHandler install() {
        final ImmediateExtendedAttribHandler previous = GLSMHooks.immediateExtendedHandler;
        GLSMHooks.immediateExtendedHandler = new UvTangentHandler();
        return previous;
    }

    @Override public boolean wantsExtended() { return GLSMPrograms.getActiveProgram() != 0; }

    @Override
    public boolean wantsTangent() {
        final int program = GLSMPrograms.getActiveProgram();
        return program != 0 && GLSMPrograms.glGetAttribLocation(program, "at_tangent") >= 0;
    }

    @Override public boolean wantsEntityIds() { return false; }
    @Override public boolean wantsExtendedCapture() { return true; }
    @Override public boolean wantsFaceNormals() { return false; }
    @Override public void writeFaceNormals(int[] rawBuffer, int vertexCount) {}

    @Override
    public void build(int[] rawBuffer, int vertexCount, int vertsPerPrim, int normalIntIndex, long dstAddr, int dstStride, boolean reusable) {
        throw new UnsupportedOperationException();
    }

    @Override
    public void buildPacked(long srcBase, int stride, int posOffset, int texOffset, int normalOffset,
                            int vertexCount, int vertsPerPrim, long dstAddr, int dstStride, boolean reusable) {
        final boolean tangent = reusable || wantsTangent();
        for (int v = 0; v < vertexCount; v += vertsPerPrim) {
            final long uv = srcBase + (long) v * stride + texOffset;
            float midU = 0.0f;
            float midV = 0.0f;
            for (int i = 0; i < vertsPerPrim; i++) {
                midU += memGetFloat(uv + (long) i * stride) / vertsPerPrim;
                midV += memGetFloat(uv + (long) i * stride + 4) / vertsPerPrim;
            }
            write(dstAddr + (long) v * dstStride, dstStride, vertsPerPrim, midU, midV, tangent ? direction(memGetFloat(uv), memGetFloat(uv + stride)) : ExtendedVertexFormats.NEUTRAL_TANGENT);
        }
    }

    private static int direction(float u0, float u1) {
        return u1 >= u0 ? U_ASCENDING : U_DESCENDING;
    }

    private static void write(long dst, int stride, int count, float midU, float midV, int tangent) {
        for (int i = 0; i < count; i++) {
            final long at = dst + (long) i * stride;
            memPutFloat(at, midU);
            memPutFloat(at + 4, midV);
            memPutInt(at + 8, tangent);
        }
    }
}
