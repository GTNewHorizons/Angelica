package com.gtnewhorizons.angelica.glsm.backend.convert;

import com.gtnewhorizon.gtnhlib.bytebuf.MemoryUtilities;
import com.gtnewhorizons.angelica.glsm.GLTypes;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL32;

import java.nio.ByteBuffer;
import java.util.stream.Stream;

import static com.gtnewhorizon.gtnhlib.bytebuf.MemoryUtilities.memAddress0;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class PrimitiveConverterTest {
    private static final int F = GL32.GL_FIRST_VERTEX_CONVENTION;
    private static final int L = GL32.GL_LAST_VERTEX_CONVENTION;
    private static final int UB = GL11.GL_UNSIGNED_BYTE;
    private static final int US = GL11.GL_UNSIGNED_SHORT;
    private static final int UI = GL11.GL_UNSIGNED_INT;
    private static final int LOOP = GL11.GL_LINE_LOOP;
    private static final int FAN = GL11.GL_TRIANGLE_FAN;
    private static final int QUADS = GL11.GL_QUADS;
    private static final int STRIP = GL11.GL_QUAD_STRIP;
    private static final int POLY = GL11.GL_POLYGON;
    private static final int LINES = GL11.GL_LINES;
    private static final int LSTRIP = GL11.GL_LINE_STRIP;
    private static final int TRIS = GL11.GL_TRIANGLES;
    private static final int TSTRIP = GL11.GL_TRIANGLE_STRIP;
    private static final int GENERATED = 0;
    private static final int NO_RESTART = 0;
    private static final int P = -1;
    private static final int R16 = 0xFFFF;
    private static final int GUARD = 8;
    private static final byte GUARD_BYTE = 0x5A;

    record Row(int mode, int inPv, int outPv, int srcType, int first, int minVtx, int count, int[] in, boolean restart, int restartIndex, int dstType, int bound, int[] expected) {}

    static Stream<Arguments> conversions() {
        return Stream.of(
            gen("loop L", LOOP, L, 10, 4, 10, 11, 11, 12, 12, 13, 13, 10),
            gen("loop count 2", LOOP, L, 0, 2, 0, 1, 1, 0),
            gen("loop count 1", LOOP, L, 0, 1),
            gen("loop count 0", LOOP, L, 0, 0),
            gen("fan F", FAN, F, 10, 5, 11, 12, 10, 12, 13, 10, 13, 14, 10),
            gen("fan L", FAN, L, 10, 5, 10, 11, 12, 10, 12, 13, 10, 13, 14),
            gen("fan F count 3", FAN, F, 0, 3, 1, 2, 0),
            gen("fan count 2", FAN, L, 0, 2),
            gen("polygon F", POLY, F, 0, 5, 0, 1, 2, 0, 2, 3, 0, 3, 4),
            gen("polygon L", POLY, L, 0, 5, 1, 2, 0, 2, 3, 0, 3, 4, 0),
            gen("polygon count 1", POLY, F, 0, 1),
            gen("quads F", QUADS, F, 0, 8, 0, 1, 2, 0, 2, 3, 4, 5, 6, 4, 6, 7),
            gen("quads L", QUADS, L, 0, 8, 0, 1, 3, 1, 2, 3, 4, 5, 7, 5, 6, 7),
            gen("quads L count 6", QUADS, L, 4, 6, 4, 5, 7, 5, 6, 7),
            gen("quads count 3", QUADS, L, 0, 3),
            gen("strip F", STRIP, F, 0, 6, 0, 1, 3, 0, 3, 2, 2, 3, 5, 2, 5, 4),
            gen("strip L", STRIP, L, 0, 6, 2, 0, 3, 0, 1, 3, 4, 2, 5, 2, 3, 5),
            gen("strip L odd count 7", STRIP, L, 0, 7, 2, 0, 3, 0, 1, 3, 4, 2, 5, 2, 3, 5),
            gen("strip L count 4", STRIP, L, 0, 4, 2, 0, 3, 0, 1, 3),
            gen("strip count 3", STRIP, L, 0, 3),
            gen("fan L past ushort range", FAN, L, 0xFFFC, 3, 0xFFFC, 0xFFFD, 0xFFFE),

            xl("loop ubyte widen", LOOP, L, UB, ints(7, 3, 9), 7, 3, 3, 9, 9, 7),
            xl("fan F ushort", FAN, F, US, ints(7, 3, 9, 5), 3, 9, 7, 9, 5, 7),
            xl("fan L ushort", FAN, L, US, ints(7, 3, 9, 5), 7, 3, 9, 7, 9, 5),
            xl("polygon F uint", POLY, F, UI, ints(7, 3, 9, 5), 7, 3, 9, 7, 9, 5),
            xl("polygon L uint", POLY, L, UI, ints(7, 3, 9, 5), 3, 9, 7, 9, 5, 7),
            xl("quads F ubyte", QUADS, F, UB, ints(7, 3, 9, 5), 7, 3, 9, 7, 9, 5),
            xl("quads L ubyte", QUADS, L, UB, ints(7, 3, 9, 5), 7, 3, 5, 3, 9, 5),
            xl("quads L uint large", QUADS, L, UI, ints(70000, 70001, 70002, 70003), 70000, 70001, 70003, 70001, 70002, 70003),
            xl("strip F ushort", STRIP, F, US, ints(7, 3, 9, 5, 8, 6), 7, 3, 5, 7, 5, 9, 9, 5, 6, 9, 6, 8),
            xl("strip L ushort", STRIP, L, US, ints(7, 3, 9, 5, 8, 6), 9, 7, 5, 7, 3, 5, 8, 9, 6, 9, 5, 6),
            xl("strip L odd ubyte", STRIP, L, UB, ints(7, 3, 9, 5, 8), 9, 7, 5, 7, 3, 5),
            xl("loop ushort count 1", LOOP, L, US, ints(7)),
            xl("fan ubyte count 2", FAN, F, UB, ints(7, 3)),
            xl("quads uint count 0", QUADS, L, UI, ints()),
            rebased("quads F ushort rebased", QUADS, F, US, 3, ints(7, 3, 9, 5), 4, 0, 6, 4, 6, 2),
            rebased("fan L uint rebased", FAN, L, UI, 3, ints(7, 3, 9, 5), 4, 0, 6, 4, 6, 2),

            rs("loop restart middle", LOOP, L, US, R16, 10, ints(10, 11, R16, 12, 13), 10, 11, 11, 10, 12, 13, 13, 12),
            rs("loop restart start", LOOP, F, US, R16, 8, ints(R16, 10, 11, 12), 10, 11, 11, 12, 12, 10),
            rs("loop restart end", LOOP, L, US, R16, 8, ints(10, 11, 12, R16), 10, 11, 11, 12, 12, 10),
            rs("loop single-vertex segment dropped", LOOP, L, US, R16, 8, ints(10, R16, 11, 12), 11, 12, 12, 11),
            rs("loop restart absent", LOOP, L, UI, 0xFFFFFFFF, 6, ints(10, 11, 12), 10, 11, 11, 12, 12, 10),
            rs("loop restart only", LOOP, L, US, R16, 4, ints(R16, R16)),
            rs("loop ubyte restart 5", LOOP, L, UB, 5, 10, ints(10, 11, 5, 12, 13), 10, 11, 11, 10, 12, 13, 13, 12),
            rs("fan L restart middle", FAN, L, US, R16, 15, ints(10, 11, 12, R16, 13, 14, 15), 10, 11, 12, 13, 14, 15),
            rs("fan F restart middle", FAN, F, US, R16, 15, ints(10, 11, 12, R16, 13, 14, 15), 11, 12, 10, 14, 15, 13),
            rs("fan L restart start", FAN, L, US, R16, 6, ints(R16, 10, 11, 12), 10, 11, 12),
            rs("fan L restart end", FAN, L, US, R16, 9, ints(10, 11, 12, 13, R16), 10, 11, 12, 10, 12, 13),
            rs("fan uint restart 9", FAN, L, UI, 9, 15, ints(10, 11, 12, 9, 13, 14, 15), 10, 11, 12, 13, 14, 15),
            rs("polygon F restart middle", POLY, F, US, R16, 15, ints(10, 11, 12, R16, 13, 14, 15), 10, 11, 12, 13, 14, 15),
            rs("polygon L restart middle", POLY, L, US, R16, 15, ints(10, 11, 12, R16, 13, 14, 15), 11, 12, 10, 14, 15, 13),
            rs("quads L restart middle", QUADS, L, US, R16, 12, ints(10, 11, 12, 13, R16, 14, 15, 16, 17), 10, 11, 13, 11, 12, 13, 14, 15, 17, 15, 16, 17),
            rs("quads F restart middle", QUADS, F, US, R16, 12, ints(10, 11, 12, 13, R16, 14, 15, 16, 17), 10, 11, 12, 10, 12, 13, 14, 15, 16, 14, 16, 17),
            rs("quads L restart start", QUADS, L, US, R16, 6, ints(R16, 10, 11, 12, 13), 10, 11, 13, 11, 12, 13),
            rs("quads L restart breaks quad", QUADS, L, US, R16, 6, ints(10, 11, R16, 12, 13, 14, 15), 12, 13, 15, 13, 14, 15),
            rs("quads L restart end", QUADS, L, US, R16, 6, ints(10, 11, 12, 13, R16), 10, 11, 13, 11, 12, 13),
            rs("strip L restart middle", STRIP, L, US, R16, 18, ints(10, 11, 12, 13, R16, 14, 15, 16, 17), 12, 10, 13, 10, 11, 13, 16, 14, 17, 14, 15, 17),
            rs("strip F restart middle", STRIP, F, US, R16, 18, ints(10, 11, 12, 13, R16, 14, 15, 16, 17), 10, 11, 13, 10, 13, 12, 14, 15, 17, 14, 17, 16),
            rs("strip L odd restart enabled", STRIP, L, US, R16, 6, ints(10, 11, 12, 13, 14), 12, 10, 13, 10, 11, 13),
            rs("strip ubyte restart count 3", STRIP, L, UB, 0xFF, 0, ints(10, 11, 12)),

            gen("lines L", LINES, L, 0, 5, 0, 1, 2, 3),
            gen("line strip F", LSTRIP, F, 0, 3, 0, 1, 1, 2),
            gen("triangles L count 7", TRIS, L, 0, 7, 0, 1, 2, 3, 4, 5),
            gen("tristrip L", TSTRIP, L, 0, 5, 0, 1, 2, 2, 1, 3, 2, 3, 4),
            gen("tristrip F", TSTRIP, F, 0, 5, 0, 1, 2, 1, 3, 2, 2, 3, 4),
            gen("tristrip odd first keeps winding", TSTRIP, L, 3, 4, 3, 4, 5, 5, 4, 6),
            gen("triangles count 2", TRIS, L, 0, 2),

            genTo("lines F->L", LINES, F, L, 0, 4, 1, 0, 3, 2),
            genTo("lines L->F odd count", LINES, L, F, 0, 5, 1, 0, 3, 2),
            genTo("line strip F->L", LSTRIP, F, L, 0, 4, 1, 0, 2, 1, 3, 2),
            genTo("loop L->F", LOOP, L, F, 10, 4, 11, 10, 12, 11, 13, 12, 10, 13),
            genTo("triangles F->L", TRIS, F, L, 0, 6, 1, 2, 0, 4, 5, 3),
            genTo("triangles L->F count 7", TRIS, L, F, 0, 7, 2, 0, 1, 5, 3, 4),
            genTo("tristrip L->F", TSTRIP, L, F, 0, 5, 2, 0, 1, 3, 2, 1, 4, 2, 3),
            genTo("tristrip F->L", TSTRIP, F, L, 0, 5, 1, 2, 0, 3, 2, 1, 3, 4, 2),
            genTo("fan L->F", FAN, L, F, 10, 5, 12, 10, 11, 13, 10, 12, 14, 10, 13),
            genTo("fan F->L", FAN, F, L, 10, 5, 12, 10, 11, 13, 10, 12, 14, 10, 13),
            genTo("polygon L->F", POLY, L, F, 0, 5, 0, 1, 2, 0, 2, 3, 0, 3, 4),
            genTo("polygon F->L", POLY, F, L, 0, 5, 1, 2, 0, 2, 3, 0, 3, 4, 0),
            genTo("quads L->F", QUADS, L, F, 0, 8, 3, 0, 1, 3, 1, 2, 7, 4, 5, 7, 5, 6),
            genTo("quads F->L", QUADS, F, L, 0, 8, 1, 2, 0, 2, 3, 0, 5, 6, 4, 6, 7, 4),
            genTo("quad strip L->F", STRIP, L, F, 0, 6, 3, 2, 0, 3, 0, 1, 5, 4, 2, 5, 2, 3),
            genTo("quad strip F->L", STRIP, F, L, 0, 6, 1, 3, 0, 3, 2, 0, 3, 5, 2, 5, 4, 2),

            xlTo("triangles L->F ushort", TRIS, L, F, US, ints(7, 3, 9, 5, 8, 6), 9, 7, 3, 6, 5, 8),
            xlTo("triangles F->L uint", TRIS, F, L, UI, ints(7, 3, 9, 5, 8, 6), 3, 9, 7, 8, 6, 5),
            xlTo("lines F->L ubyte widen", LINES, F, L, UB, ints(7, 3, 9, 5), 3, 7, 5, 9),
            xlTo("line strip L->F uint", LSTRIP, L, F, UI, ints(7, 3, 9), 3, 7, 9, 3),
            xlTo("tristrip L->F ushort", TSTRIP, L, F, US, ints(7, 3, 9, 5), 9, 7, 3, 5, 9, 3),
            xlTo("tristrip F->L uint", TSTRIP, F, L, UI, ints(7, 3, 9, 5), 3, 9, 7, 5, 9, 3),
            xlTo("quads L->F ubyte", QUADS, L, F, UB, ints(7, 3, 9, 5), 5, 7, 3, 5, 3, 9),

            rsTo("triangles L->F restart middle", TRIS, L, F, US, R16, 6, ints(10, 11, 12, R16, 13, 14, 15), 12, 10, 11, 15, 13, 14),
            rsTo("triangles restart breaks triangle", TRIS, L, F, US, R16, 6, ints(10, 11, R16, 12, 13, 14), 14, 12, 13),
            rs("triangles L restart same pv", TRIS, L, UI, 9, 6, ints(10, 11, 9, 12, 13, 14), 12, 13, 14),
            rsTo("lines F->L restart", LINES, F, L, US, R16, 4, ints(10, R16, 11, 12), 12, 11),
            rsTo("line strip L->F restart", LSTRIP, L, F, US, R16, 10, ints(10, 11, R16, 12, 13, 14), 11, 10, 13, 12, 14, 13),
            rsTo("tristrip L->F restart resets parity", TSTRIP, L, F, US, R16, 18, ints(10, 11, 12, 13, R16, 14, 15, 16), 12, 10, 11, 13, 12, 11, 16, 14, 15),
            rsTo("loop F->L restart middle", LOOP, F, L, US, R16, 10, ints(10, 11, R16, 12, 13), 11, 10, 10, 11, 13, 12, 12, 13),
            rsTo("fan L->F restart middle", FAN, L, F, US, R16, 15, ints(10, 11, 12, R16, 13, 14, 15), 12, 10, 11, 15, 13, 14),
            rsTo("quads F->L restart middle", QUADS, F, L, US, R16, 12, ints(10, 11, 12, 13, R16, 14, 15, 16, 17), 11, 12, 10, 12, 13, 10, 15, 16, 14, 16, 17, 14)
        );
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("conversions")
    void convertsToMesaOrder(String name, Row row) {
        assertEquals(row.bound, PrimitiveConverter.outputCount(row.mode, row.count), "outputCount");
        final ByteBuffer src = row.srcType == GENERATED ? null : indices(row.srcType, row.in);
        final int ds = GLTypes.sizeBytes(row.dstType);
        final ByteBuffer dst = MemoryUtilities.memAlloc((row.bound + GUARD) * ds);
        for (int b = 0; b < dst.capacity(); b++) dst.put(b, GUARD_BYTE);
        try {
            final int written;
            if (src == null) {
                PrimitiveConverter.generate(row.mode, row.inPv, row.outPv, row.first, row.count, memAddress0(dst), row.dstType);
                written = row.bound;
            } else if (row.restart) {
                written = PrimitiveConverter.translateRestart(row.mode, row.inPv, row.outPv, memAddress0(src), row.srcType, row.count, row.restartIndex, memAddress0(dst), row.dstType);
            } else {
                written = PrimitiveConverter.translate(row.mode, row.inPv, row.outPv, memAddress0(src), row.srcType, row.count, row.minVtx, memAddress0(dst), row.dstType);
            }
            assertEquals(row.expected.length, written, "indices written");
            assertIndices(dst, row.dstType, row.expected);
            for (int b = row.expected.length * ds; b < dst.capacity(); b++) {
                assertEquals(GUARD_BYTE, dst.get(b), "write past returned count at byte " + b);
            }
        } finally {
            if (src != null) MemoryUtilities.memFree(src);
            MemoryUtilities.memFree(dst);
        }
    }

    record Rotation(int inPv, int outPv, int type, int phase, int[] in, int[] expected) {}

    static Stream<Arguments> phaseRotations() {
        return Stream.of(
            Arguments.of("phase 0 ushort", new Rotation(L, F, US, 0, ints(10, 11, 12, 13, 14, 15), ints(12, 10, 11, 15, 13, 14))),
            Arguments.of("phase 1 ushort", new Rotation(L, F, US, 1, ints(9, 10, 11, 12, 13, 14, 15), ints(9, 12, 10, 11, 15, 13, 14))),
            Arguments.of("phase 2 ushort", new Rotation(L, F, US, 2, ints(8, 9, 10, 11, 12, 13, 14, 15), ints(8, 9, 12, 10, 11, 15, 13, 14))),
            Arguments.of("phase 0 uint", new Rotation(L, F, UI, 0, ints(10, 11, 12, 70000, 70001, 70002), ints(12, 10, 11, 70002, 70000, 70001))),
            Arguments.of("phase 1 uint", new Rotation(L, F, UI, 1, ints(9, 10, 11, 12, 13, 14, 15), ints(9, 12, 10, 11, 15, 13, 14))),
            Arguments.of("phase 2 uint", new Rotation(L, F, UI, 2, ints(8, 9, 10, 11, 12), ints(8, 9, 12, 10, 11))),
            Arguments.of("phase 1 trailing partial ushort", new Rotation(L, F, US, 1, ints(9, 10, 11, 12, 13, 14, 15, 16, 17), ints(9, 12, 10, 11, 15, 13, 14, 16, 17))),
            Arguments.of("phase 0 trailing partial uint", new Rotation(L, F, UI, 0, ints(10, 11, 12, 13), ints(12, 10, 11, 13))),
            Arguments.of("phase 2 shorter than phase", new Rotation(L, F, US, 2, ints(8, 9), ints(8, 9))),
            Arguments.of("phase 1 F->L", new Rotation(F, L, US, 1, ints(9, 10, 11, 12, 13, 14, 15), ints(9, 11, 12, 10, 14, 15, 13)))
        );
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("phaseRotations")
    void rotatesTrianglesFromPhase(String name, Rotation row) {
        final ByteBuffer src = indices(row.type, row.in);
        final ByteBuffer dst = MemoryUtilities.memAlloc(row.in.length * GLTypes.sizeBytes(row.type));
        try {
            PrimitiveConverter.rotateTrianglesFromPhase(row.inPv, row.outPv, memAddress0(src), memAddress0(dst), row.type, row.in.length, row.phase);
            assertIndices(dst, row.type, row.expected);
        } finally {
            MemoryUtilities.memFree(src);
            MemoryUtilities.memFree(dst);
        }
    }

    static Stream<Arguments> restartRewrites() {
        return Stream.of(
            Arguments.of("ubyte 5 -> ushort", UB, US, 5, ints(1, 5, 2, 0xFF), ints(1, P, 2, 0xFF)),
            Arguments.of("ubyte all-ones -> ushort", UB, US, 0xFF, ints(1, 0xFF, 2), ints(1, P, 2)),
            Arguments.of("uint 0xFFFF -> uint", UI, UI, 0xFFFF, ints(0xFFFF, 3), ints(P, 3)),
            Arguments.of("ushort 7 -> ushort", US, US, 7, ints(7, 1, 2, 7), ints(P, 1, 2, P)),
            Arguments.of("ushort 7 -> uint", US, UI, 7, ints(7, 0xFFFF), ints(P, 0xFFFF)),
            Arguments.of("uint 0 -> uint", UI, UI, 0, ints(3, 0, 4), ints(3, P, 4)),
            Arguments.of("uint all-ones kept", UI, UI, 0xFFFFFFFF, ints(1, P, 2), ints(1, P, 2))
        );
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("restartRewrites")
    void rewritesRestartToAllOnes(String name, int srcType, int dstType, int restartIndex, int[] in, int[] expected) {
        final ByteBuffer src = indices(srcType, in);
        final ByteBuffer dst = MemoryUtilities.memAlloc(expected.length * GLTypes.sizeBytes(dstType));
        try {
            PrimitiveConverter.rewriteRestart(memAddress0(src), srcType, in.length, restartIndex, memAddress0(dst), dstType);
            assertIndices(dst, dstType, expected);
        } finally {
            MemoryUtilities.memFree(src);
            MemoryUtilities.memFree(dst);
        }
    }

    static Stream<Arguments> derivedRestart() {
        return Stream.of(
            Arguments.of("ubyte 0xFF", UB, false, 0xFF, 0xFF, true),
            Arguments.of("ubyte 0xFFFF unreachable", UB, false, 0xFFFF, 0xFFFF, false),
            Arguments.of("ubyte 0xFFFFFFFF unreachable", UB, false, P, P, false),
            Arguments.of("ushort 0xFF", US, false, 0xFF, 0xFF, true),
            Arguments.of("ushort 0xFFFF", US, false, 0xFFFF, 0xFFFF, true),
            Arguments.of("ushort 0xFFFFFFFF unreachable", US, false, P, P, false),
            Arguments.of("uint 0xFF", UI, false, 0xFF, 0xFF, true),
            Arguments.of("uint 0xFFFF", UI, false, 0xFFFF, 0xFFFF, true),
            Arguments.of("uint 0xFFFFFFFF", UI, false, P, P, true),
            Arguments.of("ubyte fixed", UB, true, P, 0xFF, true),
            Arguments.of("ushort fixed", US, true, 0xFF, 0xFFFF, true),
            Arguments.of("uint fixed", UI, true, 0xFFFF, P, true)
        );
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("derivedRestart")
    void derivesRestartPerIndexSize(String name, int type, boolean fixedIndex, int restartIndex, int derivedIndex, boolean reachable) {
        final int derived = PrimitiveConverter.restartIndex(fixedIndex, restartIndex, type);
        assertEquals(derivedIndex, derived, "derived index");
        assertEquals(reachable, PrimitiveConverter.restartReachable(derived, type), "restart reachable");
    }

    static Stream<Arguments> widenings() {
        return Stream.of(
            Arguments.of("ubyte -> ushort", UB, US, 0, ints(0, 200, 255), ints(0, 200, 255)),
            Arguments.of("ubyte -> uint", UB, UI, 0, ints(0, 200, 255), ints(0, 200, 255)),
            Arguments.of("ushort -> uint", US, UI, 0, ints(1, 0xFFFF, 7), ints(1, 0xFFFF, 7)),
            Arguments.of("uint -> uint", UI, UI, 0, ints(70000, 0, 3), ints(70000, 0, 3)),
            Arguments.of("uint rebased", UI, UI, 10, ints(10, 12, 15), ints(0, 2, 5))
        );
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("widenings")
    void widens(String name, int srcType, int dstType, int minVtx, int[] values, int[] expected) {
        final ByteBuffer src = indices(srcType, values);
        final ByteBuffer dst = MemoryUtilities.memAlloc(values.length * GLTypes.sizeBytes(dstType));
        try {
            PrimitiveConverter.widen(memAddress0(src), srcType, values.length, minVtx, memAddress0(dst), dstType);
            assertIndices(dst, dstType, expected);
        } finally {
            MemoryUtilities.memFree(src);
            MemoryUtilities.memFree(dst);
        }
    }

    static Stream<Arguments> minMaxScans() {
        return Stream.of(
            Arguments.of("ushort", US, ints(42, 7, 1000, 99, 500, 3), true, 3, 1000),
            Arguments.of("ubyte", UB, ints(9, 255, 4), true, 4, 255),
            Arguments.of("uint up to int max", UI, ints(5, Integer.MAX_VALUE), true, 5, Integer.MAX_VALUE),
            Arguments.of("uint past int max rejected", UI, ints(10, 0x80000000), false, 0, 0),
            Arguments.of("empty", US, ints(), false, 0, 0),
            Arguments.of("float rejected", GL11.GL_FLOAT, ints(1), false, 0, 0)
        );
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("minMaxScans")
    void scansMinMax(String name, int type, int[] values, boolean found, int min, int max) {
        final ByteBuffer src = indices(type == GL11.GL_FLOAT ? UI : type, values);
        final PrimitiveConverter.IndexRange range = new PrimitiveConverter.IndexRange();
        try {
            assertEquals(found, PrimitiveConverter.scanMinMax(memAddress0(src), type, values.length, range), "range found");
            if (found) assertEquals(min + ".." + max, range.min + ".." + range.max, "index range");
        } finally {
            MemoryUtilities.memFree(src);
        }
    }

    @Test
    void generatedIndicesWidenPastUshortRange() {
        assertEquals(US, PrimitiveConverter.generatedIndexType(0, 0xFFFE));
        assertEquals(UI, PrimitiveConverter.generatedIndexType(1, 0xFFFE));
    }

    @Test
    void rejectsUnsupportedInputs() {
        assertThrows(IllegalArgumentException.class, () -> PrimitiveConverter.outputMode(GL11.GL_POINTS));
        assertThrows(IllegalArgumentException.class, () -> PrimitiveConverter.outputCount(GL32.GL_TRIANGLES_ADJACENCY, 6));
        assertThrows(IllegalArgumentException.class, () -> PrimitiveConverter.translate(QUADS, L, L, 0L, UI, 4, 0, 0L, US));
        assertThrows(IllegalArgumentException.class, () -> PrimitiveConverter.translate(QUADS, L, L, 0L, UB, 4, 0, 0L, UB));
        assertThrows(IllegalArgumentException.class, () -> PrimitiveConverter.translate(QUADS, L, L, 0L, GL11.GL_FLOAT, 4, 0, 0L, UI));
        assertThrows(IllegalArgumentException.class, () -> PrimitiveConverter.generate(QUADS, GL11.GL_ZERO, L, 0, 4, 0L, US));
        assertThrows(IllegalArgumentException.class, () -> PrimitiveConverter.generate(QUADS, L, GL11.GL_ZERO, 0, 4, 0L, US));
        assertThrows(IllegalArgumentException.class, () -> PrimitiveConverter.widen(0L, UI, 1, 0, 0L, US));
    }

    private static Arguments gen(String name, int mode, int pv, int first, int count, int... expected) {
        return genTo(name, mode, pv, pv, first, count, expected);
    }

    private static Arguments genTo(String name, int mode, int inPv, int outPv, int first, int count, int... expected) {
        return Arguments.of(name, new Row(mode, inPv, outPv, GENERATED, first, 0, count, null, false, NO_RESTART, PrimitiveConverter.generatedIndexType(first, count), expected.length, expected));
    }

    private static Arguments xl(String name, int mode, int pv, int srcType, int[] in, int... expected) {
        return rebased(name, mode, pv, srcType, 0, in, expected);
    }

    private static Arguments xlTo(String name, int mode, int inPv, int outPv, int srcType, int[] in, int... expected) {
        return Arguments.of(name, new Row(mode, inPv, outPv, srcType, 0, 0, in.length, in, false, NO_RESTART, PrimitiveConverter.translatedIndexType(srcType), expected.length, expected));
    }

    private static Arguments rebased(String name, int mode, int pv, int srcType, int minVtx, int[] in, int... expected) {
        return Arguments.of(name, new Row(mode, pv, pv, srcType, 0, minVtx, in.length, in, false, NO_RESTART, PrimitiveConverter.translatedIndexType(srcType), expected.length, expected));
    }

    private static Arguments rs(String name, int mode, int pv, int srcType, int restartIndex, int bound, int[] in, int... expected) {
        return rsTo(name, mode, pv, pv, srcType, restartIndex, bound, in, expected);
    }

    private static Arguments rsTo(String name, int mode, int inPv, int outPv, int srcType, int restartIndex, int bound, int[] in, int... expected) {
        return Arguments.of(name, new Row(mode, inPv, outPv, srcType, 0, 0, in.length, in, true, restartIndex, PrimitiveConverter.translatedIndexType(srcType), bound, expected));
    }

    private static int[] ints(int... v) {
        return v;
    }

    private static ByteBuffer indices(int type, int[] values) {
        final int size = GLTypes.sizeBytes(type);
        final ByteBuffer buf = MemoryUtilities.memAlloc(Math.max(1, values.length) * size);
        for (int i = 0; i < values.length; i++) {
            switch (size) {
                case 1 -> buf.put(i, (byte) values[i]);
                case 2 -> buf.putShort(i * 2, (short) values[i]);
                default -> buf.putInt(i * 4, values[i]);
            }
        }
        return buf;
    }

    private static void assertIndices(ByteBuffer buf, int type, int[] expected) {
        final boolean ushort = GLTypes.sizeBytes(type) == 2;
        final int mask = ushort ? 0xFFFF : -1;
        for (int i = 0; i < expected.length; i++) {
            final int actual = ushort ? buf.getShort(i * 2) & 0xFFFF : buf.getInt(i * 4);
            assertEquals(expected[i] & mask, actual, "index[" + i + "]");
        }
    }
}
