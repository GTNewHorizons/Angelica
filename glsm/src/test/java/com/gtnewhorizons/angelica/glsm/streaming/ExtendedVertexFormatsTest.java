package com.gtnewhorizons.angelica.glsm.streaming;

import com.gtnewhorizon.gtnhlib.client.renderer.vertex.DefaultVertexFormat;
import com.gtnewhorizon.gtnhlib.client.renderer.vertex.VertexFlags;
import com.gtnewhorizon.gtnhlib.client.renderer.vertex.VertexFormat;
import com.gtnewhorizon.gtnhlib.client.renderer.vertex.VertexFormatElement;
import com.gtnewhorizon.gtnhlib.client.renderer.vertex.VertexFormatElement.Usage;
import com.gtnewhorizons.angelica.glsm.UvTangentHandler;
import com.gtnewhorizons.angelica.glsm.hooks.GLSMHooks;
import com.gtnewhorizons.angelica.glsm.hooks.ImmediateExtendedAttribHandler;
import net.minecraft.client.renderer.Tessellator;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.lwjgl.opengl.GL11;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.stream.Stream;

import static com.gtnewhorizon.gtnhlib.bytebuf.MemoryUtilities.memAddress0;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;

class ExtendedVertexFormatsTest {

    private static final int ABSENT = -1;
    private static final int VERTICES = 3;
    private static final byte UNTOUCHED = 0x5A;
    private static final int[] VERTEX = {
        Float.floatToRawIntBits(1.0f), Float.floatToRawIntBits(2.0f), Float.floatToRawIntBits(3.0f),
        Float.floatToRawIntBits(0.25f), Float.floatToRawIntBits(0.75f), 0xFF8040C0, 0x00007F00, 0x00A000F0
    };

    private record Layout(int flags, int stride, int color, int uv, int light, int normal, int midTex, int tangent) {
        VertexFormat base() {
            return DefaultVertexFormat.ALL_FORMATS[flags];
        }

        VertexFormat extended() {
            return ExtendedVertexFormats.of(base());
        }
    }

    private static Stream<Layout> layouts() {
        final int t = VertexFlags.TEXTURE_BIT, c = VertexFlags.COLOR_BIT, n = VertexFlags.NORMAL_BIT, l = VertexFlags.BRIGHTNESS_BIT;
        return Stream.of(
            new Layout(t, 32, ABSENT, 12, ABSENT, ABSENT, 20, 28),
            new Layout(t | c, 36, 20, 12, ABSENT, ABSENT, 24, 32),
            new Layout(t | n, 36, ABSENT, 12, ABSENT, 20, 24, 32),
            new Layout(t | l, 40, ABSENT, 12, 20, ABSENT, 28, 36),
            new Layout(t | c | n, 40, 20, 12, ABSENT, 24, 28, 36),
            new Layout(t | c | l, 44, 20, 12, 24, ABSENT, 32, 40),
            new Layout(t | n | l, 44, ABSENT, 12, 20, 28, 32, 40),
            new Layout(t | c | n | l, 48, 12, 16, 24, 32, 36, 44));
    }

    private static int offsetOf(VertexFormat format, Usage usage, int index) {
        int offset = 0;
        for (final VertexFormatElement element : format.elementsArray) {
            if (element.getUsage() == usage && element.getIndex() == index) return offset;
            offset += element.getByteSize();
        }
        return ABSENT;
    }

    private static int[] rawVertices() {
        final int[] raw = new int[VERTICES * VERTEX.length];
        for (int v = 0; v < VERTICES; v++) System.arraycopy(VERTEX, 0, raw, v * VERTEX.length, VERTEX.length);
        return raw;
    }

    private static ByteBuffer vertices(VertexFormat format) {
        final ByteBuffer buffer = ByteBuffer.allocateDirect(VERTICES * format.getVertexSize()).order(ByteOrder.nativeOrder());
        for (int i = 0; i < buffer.capacity(); i++) buffer.put(i, UNTOUCHED);
        return buffer;
    }

    private static void assertVertices(Layout layout, ByteBuffer vertices, String what) {
        for (int v = 0; v < VERTICES; v++) {
            final int at = v * layout.stride;
            final String vertex = what + ", vertex " + v;
            for (int axis = 0; axis < 3; axis++) assertEquals(axis + 1.0f, vertices.getFloat(at + axis * 4), vertex + ": position");
            assertEquals(0.25f, vertices.getFloat(at + layout.uv), vertex + ": u");
            assertEquals(0.75f, vertices.getFloat(at + layout.uv + 4), vertex + ": v");
            if (layout.color != ABSENT) assertEquals(0xFF8040C0, vertices.getInt(at + layout.color), vertex + ": color");
            if (layout.normal != ABSENT) assertEquals(0x00007F00, vertices.getInt(at + layout.normal), vertex + ": normal");
            if (layout.light != ABSENT) {
                assertEquals(240.0f, vertices.getFloat(at + layout.light), vertex + ": block light");
                assertEquals(160.0f, vertices.getFloat(at + layout.light + 4), vertex + ": sky light");
            }
            for (int i = layout.midTex; i < layout.stride; i++) assertEquals(UNTOUCHED, vertices.get(at + i), vertex + ": byte " + i);
        }
    }

    @ParameterizedTest
    @MethodSource("layouts")
    void everyWayToFillAVertexSkipsTheExtras(Layout layout) {
        final VertexFormat base = layout.base();
        final VertexFormat extended = layout.extended();
        assertEquals(layout.flags, extended.getVertexFlags(), "flags");
        final int[] raw = rawVertices();

        final ByteBuffer packed = vertices(base);
        base.writeToBuffer0(memAddress0(packed), raw, raw.length);
        final ByteBuffer widened = vertices(extended);
        ExtendedVertexFormats.widen(base, memAddress0(packed), memAddress0(widened), VERTICES);
        assertVertices(layout, widened, "widened");

        final ByteBuffer written = vertices(extended);
        assertEquals(memAddress0(written) + written.capacity(), extended.writeToBuffer0(memAddress0(written), raw, raw.length), "end of the written vertices");
        assertVertices(layout, written, "written");

        final ByteBuffer transformed = vertices(extended);
        assertEquals(memAddress0(transformed) + transformed.capacity(), extended.writeToBuffer0(memAddress0(transformed), raw, raw.length, new Matrix4f(), new Vector3f()), "end of the transformed vertices");
        assertVertices(layout, transformed, "transformed");

        final Tessellator tessellator = new Tessellator();
        tessellator.textureU = 0.25;
        tessellator.textureV = 0.75;
        tessellator.color = 0xFF8040C0;
        tessellator.normal = 0x00007F00;
        tessellator.brightness = 0x00A000F0;
        final ByteBuffer emitted = vertices(extended);
        long pointer = memAddress0(emitted);
        for (int v = 0; v < VERTICES; v++) pointer = extended.writeToBuffer0(pointer, tessellator, 1.0f, 2.0f, 3.0f);
        assertEquals(memAddress0(emitted) + emitted.capacity(), pointer, "end of the emitted vertices");
        assertVertices(layout, emitted, "emitted");
    }

    @Test
    void lightKeepsTheSignOfAShort() {
        final VertexFormat base = DefaultVertexFormat.POSITION_TEXTURE_LIGHT;
        final VertexFormat extended = ExtendedVertexFormats.of(base);
        final int light = offsetOf(extended, Usage.SECONDARY_UV, 1);
        final int[] raw = rawVertices();
        for (int v = 0; v < VERTICES; v++) raw[v * VERTEX.length + 7] = 0xFFFFFFFF;

        final ByteBuffer packed = vertices(base);
        base.writeToBuffer0(memAddress0(packed), raw, raw.length);
        final ByteBuffer widened = vertices(extended);
        ExtendedVertexFormats.widen(base, memAddress0(packed), memAddress0(widened), VERTICES);
        final ByteBuffer written = vertices(extended);
        extended.writeToBuffer0(memAddress0(written), raw, raw.length);
        for (int half = 0; half < 2; half++) {
            assertEquals(-1.0f, widened.getFloat(light + half * 4), "widened, half " + half);
            assertEquals(-1.0f, written.getFloat(light + half * 4), "written, half " + half);
        }

        final Tessellator tessellator = new Tessellator();
        ExtendedVertexFormats.LIGHT_FLOAT_ELEMENT.getWriter().readAttribute(memAddress0(written) + light, tessellator);
        assertEquals(0xFFFFFFFF, tessellator.brightness, "read back");
    }

    @ParameterizedTest
    @MethodSource("layouts")
    void stripsGetNeutralExtras(Layout layout) {
        final VertexFormat extended = layout.extended();
        final ByteBuffer vertices = vertices(extended);
        final ImmediateExtendedAttribHandler previous = UvTangentHandler.install();
        try {
            ExtendedVertexFormats.writeExtras(extended, memAddress0(vertices), VERTICES, GL11.GL_TRIANGLE_STRIP, true);
        } finally {
            GLSMHooks.immediateExtendedHandler = previous;
        }
        for (int v = 0; v < VERTICES; v++) {
            final int at = v * layout.stride;
            for (int i = 0; i < layout.midTex; i++) assertEquals(UNTOUCHED, vertices.get(at + i), "vertex " + v + ": byte " + i);
            assertEquals(0.5f, vertices.getFloat(at + layout.midTex), "mid u of vertex " + v);
            assertEquals(0.5f, vertices.getFloat(at + layout.midTex + 4), "mid v of vertex " + v);
            final byte[] tangent = {127, 0, 0, 127};
            for (int i = 0; i < 4; i++) assertEquals(tangent[i], vertices.get(at + layout.tangent + i), "tangent byte " + i + " of vertex " + v);
        }
    }

    @Test
    void batchesAreExtendedWhileAPackWantsIt() {
        final ImmediateExtendedAttribHandler previous = UvTangentHandler.install();
        try {
            assertSame(ExtendedVertexFormats.of(ExtendedVertexFormats.BATCH), ExtendedVertexFormats.batch(), "with a pack");
            GLSMHooks.immediateExtendedHandler = null;
            assertSame(ExtendedVertexFormats.BATCH, ExtendedVertexFormats.batch(), "without a handler");
        } finally {
            GLSMHooks.immediateExtendedHandler = previous;
        }
        assertSame(ExtendedVertexFormats.of(DefaultVertexFormat.POSITION_COLOR_TEXTURE_LIGHT_NORMAL), ExtendedVertexFormats.of(ExtendedVertexFormats.BATCH), "batches and the Tessellator share one format");
        assertEquals(36, ExtendedVertexFormats.BATCH.getVertexSize(), "size without the extras");
    }

    @Test
    void otherFormatsAreRefused() {
        assertThrows(IllegalArgumentException.class, () -> ExtendedVertexFormats.of(DefaultVertexFormat.POSITION_COLOR_LIGHT_NORMAL), "no texture");
        assertThrows(IllegalArgumentException.class, () -> ExtendedVertexFormats.of(LineQuads.quadFormat(DefaultVertexFormat.POSITION_TEXTURE)), "a wider normal");
    }
}
