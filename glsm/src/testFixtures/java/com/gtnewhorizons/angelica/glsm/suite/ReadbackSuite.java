package com.gtnewhorizons.angelica.glsm.suite;

import com.gtnewhorizons.angelica.glsm.GLSMBuffers;
import com.gtnewhorizons.angelica.glsm.GLSMDepthStencilAlpha;
import com.gtnewhorizons.angelica.glsm.GLSMDraws;
import com.gtnewhorizons.angelica.glsm.GLSMFramebuffer;
import com.gtnewhorizons.angelica.glsm.GLSMTextures;
import com.gtnewhorizons.angelica.glsm.GLTypes;
import com.gtnewhorizons.angelica.glsm.GlTestSupport;
import com.gtnewhorizons.angelica.glsm.backend.ScreenCapture;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL12;
import org.lwjgl.opengl.GL13;
import org.lwjgl.opengl.GL14;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL21;
import org.lwjgl.opengl.GL30;
import org.lwjgl.opengl.GL31;
import org.lwjgl.opengl.GL43;
import org.lwjgl.opengl.GL44;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.FloatBuffer;
import java.nio.IntBuffer;
import java.util.Arrays;
import java.util.function.Consumer;
import java.util.stream.Stream;

import static com.gtnewhorizons.angelica.glsm.suite.Buf.OLD;
import static com.gtnewhorizons.angelica.glsm.suite.Tex.C0;
import static com.gtnewhorizons.angelica.glsm.suite.Tex.TEXTURE_SIZE;
import static com.gtnewhorizons.angelica.glsm.suite.Tex.texel;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

public abstract class ReadbackSuite extends GlSuite {

    private static final int READ = GL30.GL_READ_FRAMEBUFFER;
    private static final int PACK = GL21.GL_PIXEL_PACK_BUFFER;
    private static final int RGBA = GL11.GL_RGBA;
    private static final int UBYTE = GL11.GL_UNSIGNED_BYTE;
    private static final int FLOAT = GL11.GL_FLOAT;

    private byte[] read(boolean packBuffer, int x, int y, int width, int height, int format, int type, int bytes) {
        if (!packBuffer) return Tex.read(x, y, width, height, format, type, bytes);
        return buf.packed(bytes, () -> GLSMFramebuffer.glReadPixels(x, y, width, height, format, type, 0L));
    }

    private static Arguments cleared(String name, int internalFormat, float[] color, int format, int type, double... expected) {
        return Arguments.of(name, internalFormat, color, format, type, expected);
    }

    static Stream<Arguments> clearedColors() {
        final float[] bytes = {51 / 255f, 102 / 255f, 153 / 255f, 204 / 255f};
        final float[] floats = {0.25f, 0.625f, 0.75f, 2.0f};
        final float[] signed = {0.2f, -0.5f, 3.0f, 1.0f};
        final float[] tens = {205 / 1023f, 409 / 1023f, 614 / 1023f, 1 / 3f};
        return Stream.of(
            cleared("RGBA8 as RGBA bytes", GL11.GL_RGBA8, bytes, RGBA, UBYTE, 51, 102, 153, 204),
            cleared("RGBA8 as BGRA bytes", GL11.GL_RGBA8, bytes, GL12.GL_BGRA, UBYTE, 153, 102, 51, 204),
            cleared("RGBA8 as RGB bytes", GL11.GL_RGBA8, bytes, GL11.GL_RGB, UBYTE, 51, 102, 153),
            cleared("RGBA8 as RED bytes", GL11.GL_RGBA8, bytes, GL11.GL_RED, UBYTE, 51),
            cleared("RGBA8 as RGBA 8_8_8_8_REV", GL11.GL_RGBA8, bytes, RGBA, GL12.GL_UNSIGNED_INT_8_8_8_8_REV, 0xCC996633),
            cleared("RGBA8 as RGBA floats", GL11.GL_RGBA8, bytes, RGBA, FLOAT, bytes[0], bytes[1], bytes[2], bytes[3]),
            cleared("RGB8 as RGBA bytes", GL11.GL_RGB8, bytes, RGBA, UBYTE, 51, 102, 153, 255),
            cleared("R8 as RGBA bytes", GL30.GL_R8, bytes, RGBA, UBYTE, 51, 0, 0, 255),
            cleared("RGBA16F as RGBA floats", GL30.GL_RGBA16F, floats, RGBA, FLOAT, 0.25, 0.625, 0.75, 2),
            cleared("RGBA16F as RGBA half floats", GL30.GL_RGBA16F, floats, RGBA, GL30.GL_HALF_FLOAT, 0x3400, 0x3900, 0x3A00, 0x4000),
            cleared("RGBA16F as RGBA bytes", GL30.GL_RGBA16F, floats, RGBA, UBYTE, 64, 159, 191, 255),
            cleared("RG16F as RGBA floats", GL30.GL_RG16F, floats, RGBA, FLOAT, 0.25, 0.625, 0, 1),
            cleared("R11F_G11F_B10F as RGBA floats", GL30.GL_R11F_G11F_B10F, new float[] {0.25f, 0.625f, 1.5f, 0f}, RGBA, FLOAT, 0.25, 0.625, 1.5, 1),
            cleared("RGBA32F as RGBA floats", GL30.GL_RGBA32F, signed, RGBA, FLOAT, 0.2f, -0.5, 3, 1),
            cleared("RGBA32F as RGBA bytes", GL30.GL_RGBA32F, signed, RGBA, UBYTE, 51, 0, 255, 255),
            cleared("RGB10_A2 as RGBA 2_10_10_10_REV", GL11.GL_RGB10_A2, tens, RGBA, GL12.GL_UNSIGNED_INT_2_10_10_10_REV, 1 << 30 | 614 << 20 | 409 << 10 | 205),
            cleared("RGB10_A2 as RGBA bytes", GL11.GL_RGB10_A2, tens, RGBA, UBYTE, 51, 102, 153, 85));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("clearedColors")
    void aClearedColorIsReadAs(String name, int internalFormat, float[] color, int format, int type, double[] expected) {
        tex.fbo(GL30.GL_FRAMEBUFFER, C0, tex.target(internalFormat, TEXTURE_SIZE, TEXTURE_SIZE));
        Tex.clear(color[0], color[1], color[2], color[3]);
        GLSMTextures.glPixelStorei(GL11.GL_PACK_ALIGNMENT, 1);
        final byte[] read = Tex.read(0, 0, TEXTURE_SIZE, TEXTURE_SIZE, format, type, TEXTURE_SIZE * TEXTURE_SIZE * GLTypes.pixelBytes(format, type));
        for (int i = 0; i < TEXTURE_SIZE * TEXTURE_SIZE * expected.length; i++) assertEquals(expected[i % expected.length], Buf.element(read, type, i), 1e-6, "element " + i);
    }

    @Test
    void packedTexelsAreReadAsTheyWereUploaded() {
        final int[] texels = Tex.texels(TEXTURE_SIZE, TEXTURE_SIZE, (x, y) -> (x & 3) << 30 | (y * 97 + 11) << 20 | (x * 113 + 5) << 10 | x * 8 + y);
        tex.reads(tex.texture(GL11.GL_RGB10_A2, TEXTURE_SIZE, TEXTURE_SIZE, RGBA, GL12.GL_UNSIGNED_INT_2_10_10_10_REV, texels));
        assertArrayEquals(texels, Buf.ints(Tex.read(0, 0, TEXTURE_SIZE, TEXTURE_SIZE, RGBA, GL12.GL_UNSIGNED_INT_2_10_10_10_REV, TEXTURE_SIZE * TEXTURE_SIZE * 4)));
    }

    @ParameterizedTest(name = "{2}x{3} at {0},{1} into a pack buffer: {4}")
    @CsvSource({"0, 0, 8, 8, false", "2, 1, 4, 5, false", "-2, -1, 7, 5, false", "5, 6, 9, 9, false", "-3, -2, 10, 12, false", "0, 0, 8, 8, true", "-2, -1, 7, 5, true", "8, 0, 2, 2, true", "0, 0, 0, 4, true"})
    void thePackStateGivesEachPixelItsPlace(int x, int y, int width, int height, boolean packBuffer) {
        tex.reads(tex.colors(GL11.GL_RGBA8));
        GLSMTextures.glPixelStorei(GL11.GL_PACK_ALIGNMENT, 8);
        GLSMTextures.glPixelStorei(GL11.GL_PACK_ROW_LENGTH, 13);
        GLSMTextures.glPixelStorei(GL11.GL_PACK_SKIP_ROWS, 2);
        GLSMTextures.glPixelStorei(GL11.GL_PACK_SKIP_PIXELS, 3);
        final int[] out = Buf.ints(read(packBuffer, x, y, width, height, RGBA, UBYTE, 56 * 16));
        for (int i = 0; i < out.length; i++) {
            final int column = i % 14 - 3;
            final int row = i / 14 - 2;
            final boolean asked = column >= 0 && column < width && row >= 0 && row < height;
            final boolean exists = x + column >= 0 && x + column < TEXTURE_SIZE && y + row >= 0 && y + row < TEXTURE_SIZE;
            // GL leaves open what a pixel outside of the framebuffer gives.
            if (asked && !exists) continue;
            assertEquals(Tex.hex(asked ? texel(x + column, y + row) : 0x5A5A5A5A), Tex.hex(out[i]), "row " + row + ", column " + column);
        }
    }

    @ParameterizedTest(name = "alignment {0}")
    @ValueSource(ints = {1, 2, 4, 8})
    void rowsStartAtTheAlignment(int alignment) {
        tex.reads(tex.colors(GL11.GL_RGBA8));
        GLSMTextures.glPixelStorei(GL11.GL_PACK_ALIGNMENT, alignment);
        final byte[] out = Tex.read(0, 0, 3, 2, GL11.GL_RGB, UBYTE, 32);
        final int second = (9 + alignment - 1) / alignment * alignment;
        for (int i = 0; i < 9; i++) {
            assertEquals((byte) (texel(i / 3, 0) >>> i % 3 * 8), out[i], "byte " + i);
            assertEquals((byte) (texel(i / 3, 1) >>> i % 3 * 8), out[second + i], "byte " + i + " of the second row");
        }
        for (int i = 9; i < second; i++) assertEquals(OLD, out[i], "byte " + i + " between the rows");
    }

    @ParameterizedTest(name = "into a pack buffer: {0}")
    @ValueSource(booleans = {false, true})
    void swappedBytes(boolean packBuffer) {
        tex.reads(tex.colors(GL11.GL_RGBA8));
        GLSMTextures.glPixelStorei(GL11.GL_PACK_SWAP_BYTES, GL11.GL_TRUE);
        assertArrayEquals(Tex.texels(3, 1, (x, y) -> Integer.reverseBytes(texel(x, y))), Buf.ints(read(packBuffer, 0, 0, 3, 1, RGBA, GL12.GL_UNSIGNED_INT_8_8_8_8_REV, 12)), "words");
        assertArrayEquals(Tex.texels(3, 1, Tex::texel), Buf.ints(read(packBuffer, 0, 0, 3, 1, RGBA, UBYTE, 12)), "bytes have nothing to swap");
        tex.reads(tex.texture(GL30.GL_RGBA32F, 1, 1, RGBA, FLOAT, Float.floatToRawIntBits(1f / 65535f), Float.floatToRawIntBits(2f / 65535f), Float.floatToRawIntBits(768f / 65535f), 0));
        assertArrayEquals(new byte[] {0, 1, 0, 2, 3, 0, 0, 0}, read(packBuffer, 0, 0, 1, 1, RGBA, GL11.GL_UNSIGNED_SHORT, 8), "shorts");
        tex.reads(tex.texture(GL30.GL_RGBA32F, 1, 1, RGBA, FLOAT, Float.floatToRawIntBits(0.25f), Float.floatToRawIntBits(0.625f), Float.floatToRawIntBits(1f), 0));
        assertArrayEquals(new byte[] {0x34, 0, 0x39, 0, 0x3C, 0, 0, 0}, read(packBuffer, 0, 0, 1, 1, RGBA, GL30.GL_HALF_FLOAT, 8), "half floats");
    }

    @Test
    void aPackBufferTakesThreeBytesAPixelAtAnyOffset() {
        tex.reads(tex.colors(GL11.GL_RGBA8));
        GLSMTextures.glPixelStorei(GL11.GL_PACK_ALIGNMENT, 1);
        GLSMTextures.glPixelStorei(GL11.GL_PACK_ROW_LENGTH, 6);
        final byte[] out = buf.packed(1 + 18 * 5, () -> GLSMFramebuffer.glReadPixels(2, 1, 4, 5, GL12.GL_BGR, UBYTE, 1L));
        assertEquals(OLD, out[0], "before the offset");
        for (int i = 0; i < 18 * 5; i++) {
            final int x = i % 18 / 3;
            assertEquals(x < 4 ? (byte) (texel(2 + x, 1 + i / 18) >>> (2 - i % 3) * 8) : OLD, out[1 + i], "byte " + i);
        }
    }

    @Test
    void aPackBufferTakesPixelsBetweenTwoWords() {
        tex.reads(tex.colors(GL11.GL_RGBA8));
        final byte[] out = buf.packed(12, () -> GLSMFramebuffer.glReadPixels(3, 2, 2, 1, RGBA, UBYTE, 1L));
        for (int i = 0; i < 12; i++) assertEquals(i > 0 && i < 9 ? (byte) (texel(3 + (i - 1) / 4, 2) >>> (i - 1) % 4 * 8) : OLD, out[i], "byte " + i);
    }

    @Test
    void aPackBufferHoldsWhatWasThereAtTheCall() {
        tex.fbo(GL30.GL_FRAMEBUFFER, C0, tex.colors(GL11.GL_RGBA8));
        final byte[] out = buf.packed(TEXTURE_SIZE * TEXTURE_SIZE * 4, () -> {
            GLSMFramebuffer.glReadPixels(0, 0, TEXTURE_SIZE, TEXTURE_SIZE, RGBA, UBYTE, 0L);
            GLSMBuffers.glBindBuffer(PACK, 0);
            Tex.clear(Tex.RED);
        });
        Tex.assertTexels(TEXTURE_SIZE, Tex::texel, Buf.ints(out), "read before the clear");
        Tex.assertAll(Tex.RED, Tex.readRgba(0, 0, TEXTURE_SIZE, TEXTURE_SIZE), "cleared");
    }

    @Test
    void aPackBufferIsMappedAfterTheRead() {
        tex.reads(tex.colors(GL11.GL_RGBA8));
        GLSMBuffers.glBindBuffer(PACK, buf.filled(Buf.unwritten(32)));
        GLSMFramebuffer.glReadPixels(2, 1, 4, 1, RGBA, UBYTE, 16L);
        final ByteBuffer mapped = GLSMBuffers.glMapBuffer(PACK, GL15.GL_READ_ONLY).order(ByteOrder.nativeOrder());
        for (int i = 0; i < 8; i++) assertEquals(Tex.hex(i < 4 ? 0x5A5A5A5A : texel(i - 2, 1)), Tex.hex(mapped.getInt(i * 4)), "word " + i);
        GLSMBuffers.glUnmapBuffer(PACK);
    }

    static Stream<Arguments> integers() {
        return Stream.of(
            Arguments.of("RGBA ints", GL30.GL_RGBA_INTEGER, GL11.GL_INT, new double[] {-5, 70000, 3, -200, 1, 2, 300, 4}),
            Arguments.of("BGR ints", GL30.GL_BGR_INTEGER, GL11.GL_INT, new double[] {3, 70000, -5, 300, 2, 1}),
            Arguments.of("RG bytes", GL30.GL_RG_INTEGER, GL11.GL_BYTE, new double[] {-5, 127, 1, 2}),
            Arguments.of("GREEN unsigned bytes", GL30.GL_GREEN_INTEGER, UBYTE, new double[] {255, 2}));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("integers")
    void integersAreClampedToTheType(String name, int format, int type, double[] expected) {
        tex.reads(tex.texture(GL30.GL_RGBA32I, 2, 1, GL30.GL_RGBA_INTEGER, GL11.GL_INT, -5, 70000, 3, -200, 1, 2, 300, 4));
        final byte[] read = Tex.read(0, 0, 2, 1, format, type, 32);
        for (int i = 0; i < expected.length; i++) assertEquals(expected[i], Buf.element(read, type, i), "element " + i);
    }

    @ParameterizedTest(name = "RGBA{0}_SNORM into a pack buffer: {1}")
    @CsvSource({"8, false", "16, false", "8, true", "16, true"})
    void signedNormalizedValuesAreClamped(int bits, boolean packBuffer) {
        tex.reads(tex.texture(bits == 8 ? GL31.GL_RGBA8_SNORM : GL31.GL_RGBA16_SNORM, 1, 1, RGBA, GL11.GL_BYTE, Tex.rgba(0x81, 0x7F, 0x40, 0xC0)));
        assertArrayEquals(new float[] {0f, 1f, 64f / 127f, 0f}, Buf.floats(read(packBuffer, 0, 0, 1, 1, RGBA, FLOAT, 16)), 1e-3f);
        assertArrayEquals(new byte[] {0, 127, 64, 0}, read(packBuffer, 0, 0, 1, 1, RGBA, GL11.GL_BYTE, 4));
        final byte[] halves = read(packBuffer, 0, 0, 1, 1, RGBA, GL30.GL_HALF_FLOAT, 8);
        final int[] expected = {0, 0x3C00, 0x3808, 0};
        for (int i = 0; i < 4; i++) assertEquals(expected[i], Buf.element(halves, GL30.GL_HALF_FLOAT, i), 2, "half float " + i);
    }

    private static void clearDepthAndStencil(double depth, int stencil) {
        GLSMDepthStencilAlpha.glClearDepth(depth);
        GLSMDepthStencilAlpha.glClearStencil(stencil);
        GLSMFramebuffer.glClear(GL11.GL_DEPTH_BUFFER_BIT | GL11.GL_STENCIL_BUFFER_BIT);
    }

    @ParameterizedTest(name = "DEPTH{0}_STENCIL8 into a pack buffer: {1}")
    @CsvSource({"24, false", "32, false", "24, true", "32, true"})
    void depthAndStencil(int bits, boolean packBuffer) {
        tex.fbo(GL30.GL_FRAMEBUFFER, C0, tex.colors(GL11.GL_RGBA8));
        Tex.attach(GL30.GL_FRAMEBUFFER, GL30.GL_DEPTH_STENCIL_ATTACHMENT, bits == 24
            ? tex.texture(GL30.GL_DEPTH24_STENCIL8, TEXTURE_SIZE, TEXTURE_SIZE, GL30.GL_DEPTH_STENCIL, GL30.GL_UNSIGNED_INT_24_8)
            : tex.texture(GL30.GL_DEPTH32F_STENCIL8, TEXTURE_SIZE, TEXTURE_SIZE, GL30.GL_DEPTH_STENCIL, GL30.GL_FLOAT_32_UNSIGNED_INT_24_8_REV));
        clearDepthAndStencil(1, 0);
        for (int i = 0; i < 8; i++) {
            Tex.scissor(1 + i % 4, 2 + i / 4, 1, 1);
            clearDepthAndStencil(Tex.depth(i % 4, i / 4), 40 + i * 9);
        }
        Tex.noScissor();
        final int depth = GL11.GL_DEPTH_COMPONENT;
        final int both = GL30.GL_DEPTH_STENCIL;
        final int[][] reads = {{depth, FLOAT, 32}, {depth, GL11.GL_UNSIGNED_SHORT, 16}, {depth, GL11.GL_UNSIGNED_INT, 32}, {GL11.GL_STENCIL_INDEX, UBYTE, 8},
            {GL11.GL_STENCIL_INDEX, GL11.GL_UNSIGNED_INT, 32}, {both, GL30.GL_UNSIGNED_INT_24_8, 32}, {both, GL30.GL_FLOAT_32_UNSIGNED_INT_24_8_REV, 64}};
        final byte[][] out = new byte[reads.length][];
        for (int i = 0; i < reads.length; i++) out[i] = read(packBuffer, 1, 2, 4, 2, reads[i][0], reads[i][1], reads[i][2]);
        for (int i = 0; i < 8; i++) {
            final double z = Tex.depth(i % 4, i / 4);
            final int s = 40 + i * 9;
            assertEquals(z, Buf.element(out[0], FLOAT, i), 1e-6, "float depth " + i);
            assertEquals(z * 65535, Buf.element(out[1], GL11.GL_UNSIGNED_SHORT, i), 1, "short depth " + i);
            assertEquals(z * 0xFFFFFF, Buf.ints(out[2])[i] >>> 8, 2, "int depth " + i);
            assertEquals(s, Buf.element(out[3], UBYTE, i), "stencil " + i);
            assertEquals(s, Buf.ints(out[4])[i], "int stencil " + i);
            assertEquals(s, Buf.ints(out[5])[i] & 0xFF, "packed stencil " + i);
            assertEquals(z * 0xFFFFFF, Buf.ints(out[5])[i] >>> 8, 2, "packed depth " + i);
            assertEquals(z, Buf.floats(out[6])[i * 2], 1e-6, "wide depth " + i);
            assertEquals(s, Buf.ints(out[6])[i * 2 + 1] & 0xFF, "wide stencil " + i);
        }
    }

    @Test
    void depthIsReadWithoutAColorAttachment() {
        tex.fbo(READ, GL30.GL_DEPTH_ATTACHMENT, tex.depths(GL14.GL_DEPTH_COMPONENT24));
        assertArrayEquals(new float[] {Tex.depth(1, 2), Tex.depth(2, 2), Tex.depth(1, 3), Tex.depth(2, 3)}, Tex.readDepth(1, 2, 2, 2), 1e-6f);
    }

    @ParameterizedTest(name = "framebuffer 0: {0}")
    @ValueSource(booleans = {false, true})
    void theBottomRowComesFirst(boolean window) {
        final int height = window ? backend().window()[1] : Draw.TARGET_SIZE;
        if (!window) draw.target();
        Tex.clear(Tex.GREEN);
        clearDepthAndStencil(0.75, 0xC3);
        Tex.scissor(0, 0, 4, height / 2);
        Tex.clear(Tex.RED);
        clearDepthAndStencil(0.25, 0x5A);
        Tex.noScissor();
        final int y = height / 2 - 1;
        assertArrayEquals(new int[] {Tex.RED, Tex.RED, Tex.GREEN, Tex.GREEN}, Tex.readRgba(0, y, 2, 2));
        assertArrayEquals(new float[] {0.25f, 0.25f, 0.75f, 0.75f}, Tex.readDepth(0, y, 2, 2), 1e-6f);
        assertArrayEquals(new int[] {0x5A, 0x5A, 0xC3, 0xC3}, Tex.readStencil(0, y, 2, 2));
    }

    @ParameterizedTest(name = "{0}")
    @ValueSource(strings = {"slice", "layer"})
    void oneLayerIsRead(String kind) {
        final int target = kind.equals("slice") ? GL12.GL_TEXTURE_3D : GL30.GL_TEXTURE_2D_ARRAY;
        final int[] texels = Tex.texels(4, 12, Tex::texel);
        final int texture = tex.texture(target);
        Tex.image3D(target, GL11.GL_RGBA8, 4, 4, 3, RGBA, UBYTE, texels);
        tex.fbo(READ);
        GLSMFramebuffer.glFramebufferTextureLayer(READ, C0, texture, 0, 2);
        assertArrayEquals(Arrays.copyOfRange(texels, 32, 48), Tex.readRgba(0, 0, 4, 4));
    }

    @Test
    void oneLevelOfACubeFaceIsRead() {
        final int cube = tex.texture(GL13.GL_TEXTURE_CUBE_MAP);
        Tex.maxLevel(GL13.GL_TEXTURE_CUBE_MAP, 1);
        for (int i = 0; i < 12; i++) {
            final int first = i;
            final int size = 4 >> i % 2;
            Tex.image(GL13.GL_TEXTURE_CUBE_MAP_POSITIVE_X + i / 2, i % 2, GL11.GL_RGBA8, size, size, RGBA, UBYTE, Tex.texels(size, size, (x, y) -> texel(x, y + first)));
        }
        tex.fbo(READ);
        GLSMFramebuffer.glFramebufferTexture2D(READ, C0, GL13.GL_TEXTURE_CUBE_MAP_NEGATIVE_Y, cube, 1);
        assertArrayEquals(Tex.texels(2, 2, (x, y) -> texel(x, y + 7)), Tex.readRgba(0, 0, 2, 2));
    }

    @Test
    void typedBuffersAreFilledFromTheirPosition() {
        tex.reads(tex.colors(GL11.GL_RGBA8));
        final IntBuffer ints = BufferUtils.createIntBuffer(5);
        ints.position(1);
        GLSMFramebuffer.glReadPixels(3, 2, 4, 1, RGBA, UBYTE, ints);
        for (int i = 0; i < 4; i++) assertEquals(texel(3 + i, 2), ints.get(1 + i));
        final FloatBuffer floats = BufferUtils.createFloatBuffer(4);
        GLSMFramebuffer.glReadPixels(3, 2, 1, 1, RGBA, FLOAT, floats);
        for (int i = 0; i < 4; i++) assertEquals((texel(3, 2) >>> i * 8 & 0xFF) / 255f, floats.get(i), 1e-6f);
    }

    @Test
    void aLargeConvertedRead() {
        final int width = 2048;
        final int height = 1100;
        final int[] texels = Tex.texels(width, height, (x, y) -> x * 7 ^ y * 0x010203);
        tex.reads(tex.filled(GL11.GL_RGBA8, width, height, texels));
        final byte[] out = buf.packed(width * height * 8, () -> GLSMFramebuffer.glReadPixels(0, 0, width, height, RGBA, GL11.GL_UNSIGNED_SHORT, 0L));
        for (int y : new int[] {0, 511, 1023, 1024, 1099}) {
            for (int x = 0; x < width; x++) assertEquals((texels[y * width + x] >>> 8 & 0xFF) * 257, Buf.element(out, GL11.GL_UNSIGNED_SHORT, (y * width + x) * 4 + 1), x + " " + y);
        }
    }

    @Test
    void aReadSeesTheDrawBeforeIt() {
        final Draw.Target target = draw.target();
        Tex.clear(Tex.BLUE);
        programs.color(Tex.RED);
        draw.quad(0, 0, 16, Draw.TARGET_SIZE);
        Tex.assertTexels(Draw.TARGET_SIZE, (x, y) -> x < 16 ? Tex.RED : Tex.BLUE, target.read(), "drawn");
    }

    @Test
    void getTexImageSeesTheUploadBeforeIt() {
        final int texture = tex.colors(GL11.GL_RGBA8);
        GLSMTextures.glTexSubImage2D(GL11.GL_TEXTURE_2D, 0, 2, 3, 1, 1, RGBA, UBYTE, Buf.words(Tex.RED));
        Tex.assertTexels(TEXTURE_SIZE, (x, y) -> x == 2 && y == 3 ? Tex.RED : texel(x, y), Tex.rgbaOf(texture, 0, TEXTURE_SIZE, TEXTURE_SIZE), "uploaded");
    }

    @ParameterizedTest(name = "{0}, all of it: {1}")
    @CsvSource({"vertex, false", "uniform, false", "storage, false", "storage, true"})
    void getBufferSubDataSeesTheWriteBeforeIt(String kind, boolean whole) {
        if (kind.equals("storage")) require(Need.SSBO);
        final int target = kind.equals("vertex") ? GL15.GL_ARRAY_BUFFER : kind.equals("uniform") ? GL31.GL_UNIFORM_BUFFER : GL43.GL_SHADER_STORAGE_BUFFER;
        buf.bound(target, 1, 2, 3, 4);
        GLSMBuffers.glBufferSubData(target, whole ? 0L : 4L, whole ? Buf.words(1, 20, 30, 4) : Buf.words(20, 30));
        final ByteBuffer out = Buf.unwritten(16);
        GLSMBuffers.glGetBufferSubData(target, 0L, out);
        assertArrayEquals(new int[] {1, 20, 30, 4}, Buf.ints(Buf.bytes(out)));
    }

    @ParameterizedTest(name = "framebuffer 0: {0}")
    @ValueSource(booleans = {false, true})
    void aScreenCaptureIsScaledDown(boolean window) {
        final int[] size = window ? backend().window() : new int[] {64, 32};
        final int framebuffer = window ? 0 : tex.fbo(GL30.GL_FRAMEBUFFER, C0, tex.target(GL11.GL_RGBA8, size[0], size[1]));
        GlTestSupport.fillQuadrants(size[0], size[1]);
        final ScreenCapture capture = GLSMFramebuffer.createScreenCapture(16, 8);
        try {
            assertTrue(capture.begin(framebuffer, size[0], size[1], 7L), "the capture was not recorded");
            backend().nextFrame();
            GLSMDraws.glFinish();
            assertTrue(capture.poll(), "the capture is not ready after glFinish");
            assertEquals(7L, capture.tag());
            GlTestSupport.assertQuadrantsBottomUp(capture.address(), 16, 8);
            capture.release();
        } finally {
            capture.delete();
        }
    }

    @Test
    void aPersistentlyMappedBufferTakesPixels() {
        require(Need.BUFFER_STORAGE);
        tex.reads(tex.colors(GL11.GL_RGBA8));
        GLSMBuffers.glBindBuffer(PACK, buf.gen());
        final int access = GL30.GL_MAP_READ_BIT | GL44.GL_MAP_PERSISTENT_BIT | GL44.GL_MAP_COHERENT_BIT;
        GLSMBuffers.glBufferStorage(PACK, 16L, access);
        final ByteBuffer mapped = GLSMBuffers.glMapBufferRange(PACK, 0L, 16L, access);
        GLSMFramebuffer.glReadPixels(4, 5, 4, 1, RGBA, UBYTE, 0L);
        GLSMDraws.glFinish();
        for (int i = 0; i < 4; i++) assertEquals(texel(4 + i, 5), mapped.order(ByteOrder.nativeOrder()).getInt(i * 4));
        GLSMBuffers.glUnmapBuffer(PACK);
    }

    private static Arguments error(String name, int expected, int width, int format, int type, Consumer<ReadbackSuite> setUp) {
        return Arguments.of(name, expected, width, format, type, setUp);
    }

    static Stream<Arguments> errors() {
        final int value = GL11.GL_INVALID_VALUE;
        final int enumeration = GL11.GL_INVALID_ENUM;
        final int operation = GL11.GL_INVALID_OPERATION;
        final Consumer<ReadbackSuite> color = s -> s.tex.reads(s.tex.colors(GL11.GL_RGBA8));
        final Consumer<ReadbackSuite> depth = color.andThen(s -> Tex.attach(READ, GL30.GL_DEPTH_ATTACHMENT, s.tex.depths(GL14.GL_DEPTH_COMPONENT24)));
        return Stream.of(
            error("a negative width", value, -1, RGBA, UBYTE, color),
            error("an unknown format", enumeration, 2, 0x7777, UBYTE, color),
            error("an unknown type", enumeration, 2, RGBA, 1, color),
            error("a packed type of four channels for three", operation, 2, GL11.GL_RGB, GL12.GL_UNSIGNED_INT_8_8_8_8, color),
            error("integers of a normalized format", operation, 2, GL30.GL_RGBA_INTEGER, UBYTE, color),
            error("no depth", operation, 2, GL11.GL_DEPTH_COMPONENT, FLOAT, color),
            error("no stencil", operation, 2, GL11.GL_STENCIL_INDEX, UBYTE, color),
            error("depth without stencil", operation, 2, GL30.GL_DEPTH_STENCIL, GL30.GL_UNSIGNED_INT_24_8, depth),
            error("both as bytes", enumeration, 2, GL30.GL_DEPTH_STENCIL, UBYTE, depth),
            error("no read buffer", operation, 2, RGBA, UBYTE, color.andThen(s -> GLSMFramebuffer.glReadBuffer(GL11.GL_NONE))),
            error("nothing attached", GL30.GL_INVALID_FRAMEBUFFER_OPERATION, 2, RGBA, UBYTE, s -> s.tex.fbo(READ)),
            error("a multisampled framebuffer", operation, 2, RGBA, UBYTE, s -> {
                s.tex.fbo(READ);
                GLSMFramebuffer.glFramebufferRenderbuffer(READ, C0, GL30.GL_RENDERBUFFER, s.tex.renderbuffer(GL11.GL_RGBA8, TEXTURE_SIZE, TEXTURE_SIZE, 4));
            }));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("errors")
    void anErrorReadsNothing(String name, int expected, int width, int format, int type, Consumer<ReadbackSuite> setUp) {
        setUp.accept(this);
        GlState.assertError(expected, () -> Tex.readNothing(0, 0, width, 2, format, type), name);
    }

    @ParameterizedTest(name = "{0}")
    @ValueSource(strings = {"past the end", "before the start", "between two elements", "mapped", "no buffer"})
    void anErrorOfThePackBufferReadsNothing(String kind) {
        tex.reads(tex.colors(GL11.GL_RGBA8));
        final byte[] out = buf.packed(32, () -> {
            if (kind.equals("mapped")) assertNotNull(GLSMBuffers.glMapBufferRange(PACK, 0L, 32L, GL30.GL_MAP_READ_BIT));
            GlState.assertError(GL11.GL_INVALID_OPERATION, () -> {
                switch (kind) {
                    case "past the end" -> GLSMFramebuffer.glReadPixels(0, 0, 2, 2, RGBA, UBYTE, 17L);
                    case "before the start" -> GLSMFramebuffer.glReadPixels(0, 0, 2, 2, RGBA, UBYTE, -4L);
                    case "no buffer" -> {
                        GLSMBuffers.glBindBuffer(PACK, 0);
                        GLSMFramebuffer.glReadPixels(0, 0, 2, 2, RGBA, UBYTE, 0L);
                    }
                    case "between two elements" -> GLSMFramebuffer.glReadPixels(0, 0, 1, 1, RGBA, GL11.GL_UNSIGNED_SHORT, 1L);
                    default -> GLSMFramebuffer.glReadPixels(0, 0, 2, 2, RGBA, UBYTE, 0L);
                }
            }, kind);
            if (kind.equals("mapped")) GLSMBuffers.glUnmapBuffer(PACK);
        });
        for (byte b : out) assertEquals(OLD, b);
    }
}
