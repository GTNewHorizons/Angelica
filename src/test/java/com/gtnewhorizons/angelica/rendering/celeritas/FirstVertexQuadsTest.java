package com.gtnewhorizons.angelica.rendering.celeritas;

import org.embeddedt.embeddium.impl.render.chunk.compile.sorting.ChunkPrimitiveType;
import org.embeddedt.embeddium.impl.render.chunk.compile.sorting.QuadPrimitiveType;
import org.embeddedt.embeddium.impl.render.chunk.sorting.SortState;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;

class FirstVertexQuadsTest {
    private static final int QUADS = 3;

    private static int[] indices(ChunkPrimitiveType type, boolean sorted) {
        final ByteBuffer buffer = ByteBuffer.allocateDirect(type.getIndexBufferSize(QUADS)).order(ByteOrder.nativeOrder());
        if (sorted) {
            type.generateSortedIndexBuffer(buffer, QUADS, new SortState.Static(new int[] { 2, 0, 1 }), 0, 0, 0);
        } else {
            type.generateSimpleIndexBuffer(buffer, QUADS);
        }
        final int[] out = new int[QUADS * type.getIndexBufferElementsPerPrimitive()];
        buffer.clear().asIntBuffer().get(out);
        return out;
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void eachTriangleStartsAtItsLastVertex(boolean sorted) {
        final int[] expected = indices(QuadPrimitiveType.TRIANGULATED, sorted);
        for (int i = 0; i < expected.length; i += 3) {
            final int last = expected[i + 2];
            expected[i + 2] = expected[i + 1];
            expected[i + 1] = expected[i];
            expected[i] = last;
        }

        assertArrayEquals(expected, indices(FirstVertexQuads.INSTANCE, sorted));
    }
}
