package com.gtnewhorizons.angelica.gpu.texture;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL12;
import org.lwjgl.opengl.GL21;
import org.lwjgl.opengl.GL30;
import org.lwjgl.system.MemoryUtil;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;

import static com.gtnewhorizons.angelica.gpu.texture.PixelTestBuffers.SENTINEL;
import static com.gtnewhorizons.angelica.gpu.texture.PixelTestBuffers.b;
import static com.gtnewhorizons.angelica.gpu.texture.PixelTestBuffers.le16;
import static com.gtnewhorizons.angelica.gpu.texture.PixelTestBuffers.le32;
import static com.gtnewhorizons.angelica.gpu.texture.PixelTestBuffers.f32;
import static com.gtnewhorizons.angelica.gpu.texture.PixelTestBuffers.direct;
import static com.gtnewhorizons.angelica.gpu.texture.PixelTestBuffers.read;
import static com.gtnewhorizons.angelica.gpu.texture.PixelTestBuffers.ps;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

class PixelCodecTest {

    @BeforeEach
    void littleEndianHost() {
        assumeTrue(ByteOrder.nativeOrder() == ByteOrder.LITTLE_ENDIAN);
    }

    @Test
    void glBaseFormatFollowsMesa() {
        assertEquals(GL11.GL_RGB, PixelCodec.glBaseFormat(GL11.GL_RGB8));
        assertEquals(GL11.GL_RGB, PixelCodec.glBaseFormat(GL30.GL_R11F_G11F_B10F));
        assertEquals(GL11.GL_RGB, PixelCodec.glBaseFormat(GL30.GL_RGB16UI));
        assertEquals(GL11.GL_RGBA, PixelCodec.glBaseFormat(GL11.GL_RGBA8));
        assertEquals(GL11.GL_RGBA, PixelCodec.glBaseFormat(GL11.GL_RGB10_A2));
        assertEquals(GL11.GL_RGBA, PixelCodec.glBaseFormat(GL21.GL_SRGB8_ALPHA8));
        assertEquals(GL11.GL_RGBA, PixelCodec.glBaseFormat(GL30.GL_RGBA16F));
        assertEquals(GL11.GL_RED, PixelCodec.glBaseFormat(GL30.GL_R16F));
        assertEquals(GL11.GL_RED, PixelCodec.glBaseFormat(GL30.GL_R8I));
        assertEquals(GL30.GL_RG, PixelCodec.glBaseFormat(GL30.GL_RG32UI));
        assertEquals(GL11.GL_ALPHA, PixelCodec.glBaseFormat(GL11.GL_ALPHA8));
        assertEquals(GL11.GL_LUMINANCE, PixelCodec.glBaseFormat(1));
        assertEquals(GL11.GL_LUMINANCE_ALPHA, PixelCodec.glBaseFormat(GL11.GL_LUMINANCE8_ALPHA8));
        assertEquals(GL11.GL_INTENSITY, PixelCodec.glBaseFormat(GL11.GL_INTENSITY16));
        assertEquals(GL11.GL_DEPTH_COMPONENT, PixelCodec.glBaseFormat(GL30.GL_DEPTH_COMPONENT32F));
        assertEquals(GL30.GL_DEPTH_STENCIL, PixelCodec.glBaseFormat(GL30.GL_DEPTH24_STENCIL8));
        assertEquals(GL11.GL_STENCIL_INDEX, PixelCodec.glBaseFormat(GL30.GL_STENCIL_INDEX8));
        assertEquals(-1, PixelCodec.glBaseFormat(0x1234));
    }

    @Test
    void imageSizeAndRowStrideHonorAlignment() {
        assertEquals(6L, PixelCodec.imageSize(GL11.GL_RED, GL11.GL_UNSIGNED_BYTE, 3, 2, ps(1)));
        assertEquals(7L, PixelCodec.imageSize(GL11.GL_RED, GL11.GL_UNSIGNED_BYTE, 3, 2, ps(4)));
        assertEquals(11L, PixelCodec.imageSize(GL11.GL_RED, GL11.GL_UNSIGNED_BYTE, 3, 2, ps(8)));
        assertEquals(12, PixelCodec.rowStride(GL11.GL_RGB, GL11.GL_UNSIGNED_BYTE, 3, ps(4)));
        assertEquals(24, PixelCodec.rowStride(GL30.GL_RG, GL11.GL_FLOAT, 3, ps(8)));
        assertEquals(24, PixelCodec.rowStride(GL30.GL_DEPTH_STENCIL, GL30.GL_FLOAT_32_UNSIGNED_INT_24_8_REV, 3, ps(4)));
    }

    @Test
    void imageSizePastTwoGigabytesIsNotNegative() {
        final PackState wide = ps(4);
        wide.rowLength = 1 << 29;
        assertEquals((1L << 31) + 4L, PixelCodec.imageSize(GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, 1, 2, wide));
    }

    @Test
    void imageSizeHonorsRowLengthAndSkips() {
        final PackState rl = ps(1);
        rl.rowLength = 5;
        assertEquals(7L, PixelCodec.imageSize(GL11.GL_RED, GL11.GL_UNSIGNED_BYTE, 2, 2, rl));

        final PackState skip = ps(1);
        skip.rowLength = 4;
        skip.skipRows = 2;
        skip.skipPixels = 1;
        assertEquals(11L, PixelCodec.imageSize(GL11.GL_RED, GL11.GL_UNSIGNED_BYTE, 2, 1, skip));
    }

    private static byte[] depth(int type, int outBytes, PackState ps, boolean flip, float... z) {
        final ByteBuffer s = direct(f32(z), z.length * 4);
        final ByteBuffer d = direct(new byte[0], outBytes);
        PixelCodec.packDepth(MemoryUtil.memAddress(s), z.length * 4, z.length, 1, flip, type, ps, MemoryUtil.memAddress(d));
        return read(d, outBytes);
    }

    @Test
    void packDepthTypes() {
        final float[] z = {0.0f, 0.5f, 1.0f, 0.25f};
        assertArrayEquals(f32(z), depth(GL11.GL_FLOAT, 16, ps(4), false, z));
        assertArrayEquals(le32(0, 0x7FFFFFFF, 0xFFFFFFFF, 0x3FFFFFFF), depth(GL11.GL_UNSIGNED_INT, 16, ps(4), false, z));
        assertArrayEquals(le16(0, 0x8000, 0xFFFF, 0x4000), depth(GL11.GL_UNSIGNED_SHORT, 8, ps(4), false, z));
        assertArrayEquals(b(0, 127, 255, 63), depth(GL11.GL_UNSIGNED_BYTE, 4, ps(4), false, z));
        assertArrayEquals(b(0, 63, 127, 31), depth(GL11.GL_BYTE, 4, ps(4), false, z));
        assertArrayEquals(le16(0, 16383, 32767, 8191), depth(GL11.GL_SHORT, 8, ps(4), false, z));
        assertArrayEquals(le32(0, 1073741823, 2147483647, 536870911), depth(GL11.GL_INT, 16, ps(4), false, z));
        assertArrayEquals(le16(0x0000, 0x3800, 0x3C00, 0x3400), depth(GL30.GL_HALF_FLOAT, 8, ps(4), false, z));
    }

    @Test
    void packDepthFlipAndSwap() {
        final ByteBuffer s = direct(f32(0.0f, 1.0f), 8);
        final ByteBuffer d = direct(new byte[0], 4);
        final PackState swap = ps(1);
        swap.swapBytes = true;
        PixelCodec.packDepth(MemoryUtil.memAddress(s), 4, 1, 2, true, GL11.GL_UNSIGNED_SHORT, swap, MemoryUtil.memAddress(d));
        assertArrayEquals(b(0xFF, 0xFF, 0x00, 0x00), read(d, 4));
    }

    private static byte[] stencil(int type, int outBytes) {
        final ByteBuffer s = direct(b(0, 1, 0x80, 0xFF), 4);
        final ByteBuffer d = direct(new byte[0], outBytes);
        PixelCodec.packStencil(MemoryUtil.memAddress(s), 4, 4, 1, false, type, ps(4), MemoryUtil.memAddress(d));
        return read(d, outBytes);
    }

    @Test
    void packStencilTypes() {
        assertArrayEquals(b(0, 1, 0x80, 0xFF), stencil(GL11.GL_UNSIGNED_BYTE, 4));
        assertArrayEquals(b(0, 1, 0x00, 0x7F), stencil(GL11.GL_BYTE, 4));
        assertArrayEquals(le16(0, 1, 128, 255), stencil(GL11.GL_UNSIGNED_SHORT, 8));
        assertArrayEquals(le16(0, 1, 128, 255), stencil(GL11.GL_SHORT, 8));
        assertArrayEquals(le32(0, 1, 128, 255), stencil(GL11.GL_UNSIGNED_INT, 16));
        assertArrayEquals(le32(0, 1, 128, 255), stencil(GL11.GL_INT, 16));
        assertArrayEquals(f32(0.0f, 1.0f, 128.0f, 255.0f), stencil(GL11.GL_FLOAT, 16));
        assertArrayEquals(le16(0x0000, 0x3C00, 0x5800, 0x5BF8), stencil(GL30.GL_HALF_FLOAT, 8));
    }

    @Test
    void packStencilFlipRows() {
        final ByteBuffer s = direct(b(1, 2, 3, 4), 4);
        final ByteBuffer d = direct(new byte[0], 8);
        PixelCodec.packStencil(MemoryUtil.memAddress(s), 2, 2, 2, true, GL11.GL_UNSIGNED_BYTE, ps(4), MemoryUtil.memAddress(d));
        assertArrayEquals(b(3, 4, SENTINEL, SENTINEL, 1, 2, SENTINEL, SENTINEL), read(d, 8));
    }

    private static byte[] depthStencil(int type, int outBytes, PackState ps) {
        final ByteBuffer z = direct(f32(1.0f, 0.5f), 8);
        final ByteBuffer st = direct(b(0xFF, 0x12), 2);
        final ByteBuffer d = direct(new byte[0], outBytes);
        PixelCodec.packDepthStencil(MemoryUtil.memAddress(z), MemoryUtil.memAddress(st), 8, 2, 2, 1, false, type, ps, MemoryUtil.memAddress(d));
        return read(d, outBytes);
    }

    @Test
    void packDepthStencilTypes() {
        assertArrayEquals(le32(0xFFFFFFFF, 0x7FFFFF12), depthStencil(GL30.GL_UNSIGNED_INT_24_8, 8, ps(4)));
        final byte[] f = new byte[16];
        System.arraycopy(f32(1.0f), 0, f, 0, 4);
        System.arraycopy(le32(0xFF), 0, f, 4, 4);
        System.arraycopy(f32(0.5f), 0, f, 8, 4);
        System.arraycopy(le32(0x12), 0, f, 12, 4);
        assertArrayEquals(f, depthStencil(GL30.GL_FLOAT_32_UNSIGNED_INT_24_8_REV, 16, ps(4)));
        final PackState swap = ps(4);
        swap.swapBytes = true;
        assertArrayEquals(b(0xFF, 0xFF, 0xFF, 0xFF, 0x7F, 0xFF, 0xFF, 0x12), depthStencil(GL30.GL_UNSIGNED_INT_24_8, 8, swap));
    }

    @Test
    void validateRejectsBadCombinations() {
        assertThrows(IllegalArgumentException.class, () -> PixelCodec.validate(GL11.GL_RGBA, GL12.GL_UNSIGNED_SHORT_5_6_5));
        assertThrows(IllegalArgumentException.class, () -> PixelCodec.validate(GL12.GL_BGR, GL12.GL_UNSIGNED_SHORT_5_6_5));
        assertThrows(IllegalArgumentException.class, () -> PixelCodec.validate(GL11.GL_RGBA, GL30.GL_UNSIGNED_INT_10F_11F_11F_REV));
        assertThrows(IllegalArgumentException.class, () -> PixelCodec.validate(GL30.GL_RGB_INTEGER, GL11.GL_FLOAT));
        assertThrows(IllegalArgumentException.class, () -> PixelCodec.validate(GL30.GL_DEPTH_STENCIL, GL11.GL_UNSIGNED_INT));
        assertThrows(IllegalArgumentException.class, () -> PixelCodec.validate(GL11.GL_DEPTH_COMPONENT, GL30.GL_UNSIGNED_INT_24_8));
        assertThrows(IllegalArgumentException.class, () -> PixelCodec.validate(GL11.GL_RGBA, GL11.GL_DOUBLE));
        assertThrows(IllegalArgumentException.class, () -> PixelCodec.validate(GL11.GL_RGBA, GL30.GL_UNSIGNED_INT_5_9_9_9_REV));
        assertDoesNotThrow(() -> PixelCodec.validate(GL30.GL_RGBA_INTEGER, GL12.GL_UNSIGNED_INT_2_10_10_10_REV));
        assertDoesNotThrow(() -> PixelCodec.validate(GL11.GL_STENCIL_INDEX, GL11.GL_FLOAT));
        assertDoesNotThrow(() -> PixelCodec.validate(GL30.GL_DEPTH_STENCIL, GL30.GL_UNSIGNED_INT_24_8));
        assertDoesNotThrow(() -> PixelCodec.validate(GL11.GL_RGB, GL30.GL_UNSIGNED_INT_10F_11F_11F_REV));
    }

    private static byte[] uploaded(int format, int type, TexelLayout storage, byte[] source, int width) {
        final ByteBuffer src = direct(source, source.length);
        final ByteBuffer out = PixelCodec.convertForUpload(format, type, storage, src, width, 1);
        assertNotSame(src, out);
        final byte[] bytes = read(out, width * storage.texelBytes());
        MemoryUtil.memFree(out);
        return bytes;
    }

    @Test
    void uploadsOfTypesWithoutALayoutConvert() {
        assertArrayEquals(b(1, 2, 3, 4), uploaded(GL11.GL_RGBA, GL12.GL_UNSIGNED_INT_8_8_8_8, TexelLayout.RGBA8_UNORM, le32(0x01020304), 1));
        assertArrayEquals(b(0xFF, 0, 0, 0xFF), uploaded(GL11.GL_RGB, GL12.GL_UNSIGNED_BYTE_3_3_2, TexelLayout.RGBA8_UNORM, b(0xE0), 1));
        assertArrayEquals(b(3, 2, 1, 1), uploaded(GL30.GL_BGRA_INTEGER, GL12.GL_UNSIGNED_INT_2_10_10_10_REV, TexelLayout.RGBA8_UINT, le32(1 | 2 << 10 | 3 << 20 | 1 << 30), 1));
        assertArrayEquals(f32(1.0f, 0.5f, 0.0f, 1.0f), uploaded(GL11.GL_RGB, GL30.GL_UNSIGNED_INT_5_9_9_9_REV, TexelLayout.RGBA32_FLOAT, le32(256 | 128 << 9 | 16 << 27), 1));
    }

    @Test
    void anUploadGlRejectsIsReturnedUnconverted() {
        final ByteBuffer src = direct(b(1, 2, 3, 4), 4);
        assertSame(src, PixelCodec.convertForUpload(GL11.GL_RGBA, GL12.GL_UNSIGNED_SHORT_5_6_5, TexelLayout.RGBA8_UNORM, src, 1, 1));
    }

    @Test
    void formatClassifiers() {
        assertEquals(true, PixelCodec.isDepthFormat(GL11.GL_DEPTH_COMPONENT));
        assertEquals(true, PixelCodec.isStencilFormat(GL11.GL_STENCIL_INDEX));
        assertEquals(true, PixelCodec.isDepthStencilFormat(GL30.GL_DEPTH_STENCIL));
        assertEquals(false, PixelCodec.isDepthFormat(GL11.GL_RGBA));
    }
}
