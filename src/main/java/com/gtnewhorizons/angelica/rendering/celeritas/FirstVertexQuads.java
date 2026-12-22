package com.gtnewhorizons.angelica.rendering.celeritas;

import com.gtnewhorizons.angelica.glsm.GLSMDraws;
import org.embeddedt.embeddium.impl.render.chunk.compile.sorting.ChunkPrimitiveType;
import org.embeddedt.embeddium.impl.render.chunk.compile.sorting.QuadPrimitiveType;
import org.embeddedt.embeddium.impl.render.chunk.sorting.SortState;
import org.jetbrains.annotations.Nullable;
import org.lwjgl.opengl.GL32;

import java.nio.ByteBuffer;

import static com.gtnewhorizon.gtnhlib.bytebuf.MemoryUtilities.memAddress0;
import static com.gtnewhorizon.gtnhlib.bytebuf.MemoryUtilities.memGetInt;
import static com.gtnewhorizon.gtnhlib.bytebuf.MemoryUtilities.memPutInt;

final class FirstVertexQuads implements ChunkPrimitiveType {
    static final FirstVertexQuads INSTANCE = new FirstVertexQuads();

    private static final QuadPrimitiveType QUADS = QuadPrimitiveType.TRIANGULATED;
    private static final int TRIANGLE_BYTES = 3 * Integer.BYTES;

    private FirstVertexQuads() {}

    static ChunkPrimitiveType forBackend() {
        return GLSMDraws.fixedProvokingVertex() == GL32.GL_FIRST_VERTEX_CONVENTION ? INSTANCE : QUADS;
    }

    @Override
    public int getVerticesPerPrimitive() {
        return QUADS.getVerticesPerPrimitive();
    }

    @Override
    public int getIndexBufferElementsPerPrimitive() {
        return QUADS.getIndexBufferElementsPerPrimitive();
    }

    @Override
    public void generateSimpleIndexBuffer(ByteBuffer indexBuffer, int numPrimitives) {
        QUADS.generateSimpleIndexBuffer(indexBuffer, numPrimitives);
        rotate(indexBuffer, numPrimitives);
    }

    @Override
    public void generateSortedIndexBuffer(ByteBuffer indexBuffer, int numPrimitives, @Nullable SortState chunkData, float x, float y, float z) {
        QUADS.generateSortedIndexBuffer(indexBuffer, numPrimitives, chunkData, x, y, z);
        rotate(indexBuffer, numPrimitives);
    }

    private void rotate(ByteBuffer indexBuffer, int numPrimitives) {
        final long start = memAddress0(indexBuffer);
        final long end = start + getIndexBufferSize(numPrimitives);
        for (long triangle = start; triangle < end; triangle += TRIANGLE_BYTES) {
            final int last = memGetInt(triangle + 8);
            memPutInt(triangle + 8, memGetInt(triangle + 4));
            memPutInt(triangle + 4, memGetInt(triangle));
            memPutInt(triangle, last);
        }
    }
}
