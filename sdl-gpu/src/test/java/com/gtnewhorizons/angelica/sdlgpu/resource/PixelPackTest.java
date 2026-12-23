package com.gtnewhorizons.angelica.sdlgpu.resource;

import com.gtnewhorizons.angelica.glsm.GLTypes;
import com.gtnewhorizons.angelica.gpu.texture.PackState;
import com.gtnewhorizons.angelica.sdlgpu.frame.ContextState;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL12;
import org.lwjgl.opengl.GL30;
import org.lwjgl.system.MemoryUtil;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.stream.Stream;

import static com.gtnewhorizons.angelica.gpu.texture.PixelTestBuffers.SENTINEL;
import static com.gtnewhorizons.angelica.gpu.texture.PixelTestBuffers.b;
import static com.gtnewhorizons.angelica.gpu.texture.PixelTestBuffers.le16;
import static com.gtnewhorizons.angelica.gpu.texture.PixelTestBuffers.le32;
import static com.gtnewhorizons.angelica.gpu.texture.PixelTestBuffers.f32;
import static com.gtnewhorizons.angelica.gpu.texture.PixelTestBuffers.direct;
import static com.gtnewhorizons.angelica.gpu.texture.PixelTestBuffers.read;
import static com.gtnewhorizons.angelica.gpu.texture.PixelTestBuffers.ps;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assumptions.assumeTrue;
import static org.lwjgl.sdl.SDLGPU.*;

class PixelPackTest {

    @BeforeEach
    void littleEndianHost() {
        assumeTrue(ByteOrder.nativeOrder() == ByteOrder.LITTLE_ENDIAN);
    }

    private static byte[] pack1(int sdlFormat, byte[] texel, boolean readPixels, int format, int type) {
        final ByteBuffer src = direct(texel, texel.length);
        final int outSize = GLTypes.pixelBytes(format, type);
        final ByteBuffer dst = direct(new byte[0], outSize + 8);
        PixelPack.packColor(MemoryUtil.memAddress(src), sdlFormat, storageBase(sdlFormat), texel.length, 1, 1, false, readPixels, format, type, ps(1), MemoryUtil.memAddress(dst));
        for (int i = outSize; i < outSize + 8; i++) assertEquals((byte) SENTINEL, dst.get(i), "wrote past pixel");
        return read(dst, outSize);
    }

    private static int storageBase(int sdlFormat) {
        return switch (sdlFormat) {
            case SDL_GPU_TEXTUREFORMAT_R8_UNORM, SDL_GPU_TEXTUREFORMAT_R16_UNORM, SDL_GPU_TEXTUREFORMAT_R16_FLOAT,
                 SDL_GPU_TEXTUREFORMAT_R32_FLOAT, SDL_GPU_TEXTUREFORMAT_R8_SNORM, SDL_GPU_TEXTUREFORMAT_R16_SNORM,
                 SDL_GPU_TEXTUREFORMAT_R8_UINT, SDL_GPU_TEXTUREFORMAT_R8_INT, SDL_GPU_TEXTUREFORMAT_R16_UINT,
                 SDL_GPU_TEXTUREFORMAT_R16_INT, SDL_GPU_TEXTUREFORMAT_R32_UINT, SDL_GPU_TEXTUREFORMAT_R32_INT -> GL11.GL_RED;
            case SDL_GPU_TEXTUREFORMAT_R8G8_UNORM, SDL_GPU_TEXTUREFORMAT_R16G16_UNORM, SDL_GPU_TEXTUREFORMAT_R16G16_FLOAT,
                 SDL_GPU_TEXTUREFORMAT_R32G32_FLOAT, SDL_GPU_TEXTUREFORMAT_R8G8_SNORM, SDL_GPU_TEXTUREFORMAT_R16G16_SNORM,
                 SDL_GPU_TEXTUREFORMAT_R8G8_UINT, SDL_GPU_TEXTUREFORMAT_R8G8_INT, SDL_GPU_TEXTUREFORMAT_R16G16_UINT,
                 SDL_GPU_TEXTUREFORMAT_R16G16_INT, SDL_GPU_TEXTUREFORMAT_R32G32_UINT, SDL_GPU_TEXTUREFORMAT_R32G32_INT -> GL30.GL_RG;
            case SDL_GPU_TEXTUREFORMAT_A8_UNORM -> GL11.GL_ALPHA;
            case SDL_GPU_TEXTUREFORMAT_R11G11B10_UFLOAT, SDL_GPU_TEXTUREFORMAT_B5G6R5_UNORM -> GL11.GL_RGB;
            default -> GL11.GL_RGBA;
        };
    }

    private static byte[] packBase(int sdlFormat, int base, byte[] texel, boolean readPixels, int format, int type) {
        final ByteBuffer src = direct(texel, texel.length);
        final int outSize = GLTypes.pixelBytes(format, type);
        final ByteBuffer dst = direct(new byte[0], outSize);
        PixelPack.packColor(MemoryUtil.memAddress(src), sdlFormat, base, texel.length, 1, 1, false, readPixels, format, type, ps(1), MemoryUtil.memAddress(dst));
        return read(dst, outSize);
    }

    @Test
    void rgbBaseOverRgbaStorageReadsAlphaOne() {
        final int rgba8 = SDL_GPU_TEXTUREFORMAT_R8G8B8A8_UNORM;
        final byte[] px = b(0x11, 0x22, 0x33, 0x80);
        assertArrayEquals(b(0x11, 0x22, 0x33, 0xFF), packBase(rgba8, GL11.GL_RGB, px, true, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE));
        assertArrayEquals(b(0x11, 0x22, 0x33, 0xFF), packBase(rgba8, GL11.GL_RGB, px, false, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE));
        assertArrayEquals(b(0x33, 0x22, 0x11, 0xFF), packBase(rgba8, GL11.GL_RGB, px, true, GL12.GL_BGRA, GL12.GL_UNSIGNED_INT_8_8_8_8_REV));
        assertArrayEquals(b(0x11, 0x22, 0x33), packBase(rgba8, GL11.GL_RGB, px, true, GL11.GL_RGB, GL11.GL_UNSIGNED_BYTE));
        assertArrayEquals(b(0xFF), packBase(rgba8, GL11.GL_RGB, px, true, GL11.GL_ALPHA, GL11.GL_UNSIGNED_BYTE));
        assertArrayEquals(f32(1.0f), packBase(SDL_GPU_TEXTUREFORMAT_R16G16B16A16_FLOAT, GL11.GL_RGB, le16(0, 0, 0, 0x3800), true, GL11.GL_ALPHA, GL11.GL_FLOAT));
        assertArrayEquals(b(1, 2, 3, 1), packBase(SDL_GPU_TEXTUREFORMAT_R8G8B8A8_UINT, GL11.GL_RGB, b(1, 2, 3, 9), true, GL30.GL_RGBA_INTEGER, GL11.GL_UNSIGNED_BYTE));
    }

    @Test
    void luminanceIntensityAlphaBasesRebase() {
        final int rgba8 = SDL_GPU_TEXTUREFORMAT_R8G8B8A8_UNORM;
        final byte[] px = b(0x40, 0x50, 0x60, 0x70);
        assertArrayEquals(b(0x40, 0x00, 0x00, 0xFF), packBase(rgba8, GL11.GL_LUMINANCE, px, true, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE));
        assertArrayEquals(b(0x40, 0x00, 0x00, 0xFF), packBase(rgba8, GL11.GL_INTENSITY, px, false, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE));
        assertArrayEquals(b(0x40, 0x00, 0x00, 0x70), packBase(rgba8, GL11.GL_LUMINANCE_ALPHA, px, true, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE));
        assertArrayEquals(b(0x00, 0x00, 0x00, 0x70), packBase(rgba8, GL11.GL_ALPHA, px, true, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE));
        assertArrayEquals(b(0x40), packBase(rgba8, GL11.GL_LUMINANCE, px, true, GL11.GL_LUMINANCE, GL11.GL_UNSIGNED_BYTE));
        assertArrayEquals(b(0x40, 0x70), packBase(rgba8, GL11.GL_LUMINANCE_ALPHA, px, true, GL11.GL_LUMINANCE_ALPHA, GL11.GL_UNSIGNED_BYTE));
        assertArrayEquals(b(0x00), packBase(rgba8, GL11.GL_ALPHA, px, true, GL11.GL_LUMINANCE, GL11.GL_UNSIGNED_BYTE));
    }

    @Test
    void luminanceSumUsesRebasedChannels() {
        assertArrayEquals(b(0x80), packBase(SDL_GPU_TEXTUREFORMAT_R8G8B8A8_UNORM, GL30.GL_RG, b(0x40, 0x40, 0x40, 0x70), true, GL11.GL_LUMINANCE, GL11.GL_UNSIGNED_BYTE));
        assertArrayEquals(b(0xC0), packBase(SDL_GPU_TEXTUREFORMAT_R8G8B8A8_UNORM, GL11.GL_RGB, b(0x40, 0x40, 0x40, 0x70), true, GL11.GL_LUMINANCE, GL11.GL_UNSIGNED_BYTE));
    }

    @Test
    void packColorRejectsUnknownAndNonColorBaseFormats() {
        assertThrows(IllegalArgumentException.class, () -> packBase(SDL_GPU_TEXTUREFORMAT_R8G8B8A8_UNORM, -1, b(0, 0, 0, 0), true, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE));
        assertThrows(IllegalArgumentException.class, () -> packBase(SDL_GPU_TEXTUREFORMAT_R8G8B8A8_UNORM, GL11.GL_DEPTH_COMPONENT, b(0, 0, 0, 0), true, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE));
    }

    private static byte[] readPix(int sdlFormat, byte[] texel, int format, int type) {
        return pack1(sdlFormat, texel, true, format, type);
    }

    private static byte[] readRow(int sdlFormat, byte[] row, int width, int format, int type) {
        final ByteBuffer src = direct(row, row.length);
        final int outSize = width * GLTypes.pixelBytes(format, type);
        final ByteBuffer dst = direct(new byte[0], outSize);
        PixelPack.packColor(MemoryUtil.memAddress(src), sdlFormat, storageBase(sdlFormat), row.length, width, 1, false, true, format, type, ps(1), MemoryUtil.memAddress(dst));
        return read(dst, outSize);
    }

    private static byte[] getTex(int sdlFormat, byte[] texel, int format, int type) {
        return pack1(sdlFormat, texel, false, format, type);
    }

    @Test
    void decodeRgba8() {
        assertArrayEquals(b(0x11, 0x22, 0x33, 0x44), readPix(SDL_GPU_TEXTUREFORMAT_R8G8B8A8_UNORM, b(0x11, 0x22, 0x33, 0x44), GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE));
        assertArrayEquals(le16(0x1111, 0x2222, 0x3333, 0x4444), readPix(SDL_GPU_TEXTUREFORMAT_R8G8B8A8_UNORM, b(0x11, 0x22, 0x33, 0x44), GL11.GL_RGBA, GL11.GL_UNSIGNED_SHORT));
    }

    @Test
    void decodeBgra8() {
        assertArrayEquals(b(0x11, 0x22, 0x33, 0x44), readPix(SDL_GPU_TEXTUREFORMAT_B8G8R8A8_UNORM, b(0x33, 0x22, 0x11, 0x44), GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE));
        assertArrayEquals(b(0x33, 0x22, 0x11, 0x44), readPix(SDL_GPU_TEXTUREFORMAT_B8G8R8A8_UNORM, b(0x33, 0x22, 0x11, 0x44), GL12.GL_BGRA, GL11.GL_UNSIGNED_BYTE));
        assertArrayEquals(b(0x33, 0x22, 0x11, 0x44), readPix(SDL_GPU_TEXTUREFORMAT_B8G8R8A8_UNORM, b(0x33, 0x22, 0x11, 0x44), GL12.GL_BGRA, GL12.GL_UNSIGNED_INT_8_8_8_8_REV));
        assertArrayEquals(le16(0x1111, 0x2222, 0x3333), readPix(SDL_GPU_TEXTUREFORMAT_B8G8R8A8_UNORM, b(0x33, 0x22, 0x11, 0x44), GL11.GL_RGB, GL11.GL_UNSIGNED_SHORT));
    }

    @Test
    void decodeSrgbReturnsStoredValues() {
        assertArrayEquals(b(0x80, 0x40, 0x20, 0x10), readPix(SDL_GPU_TEXTUREFORMAT_R8G8B8A8_UNORM_SRGB, b(0x80, 0x40, 0x20, 0x10), GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE));
        assertArrayEquals(b(0x80, 0x40, 0x20, 0x10), readPix(SDL_GPU_TEXTUREFORMAT_B8G8R8A8_UNORM_SRGB, b(0x20, 0x40, 0x80, 0x10), GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE));
    }

    @Test
    void decodeR8AndRg8RebaseAlphaToOne() {
        assertArrayEquals(b(0xFF, 0x00, 0x00, 0xFF), readPix(SDL_GPU_TEXTUREFORMAT_R8_UNORM, b(0xFF), GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE));
        assertArrayEquals(b(0x40, 0x80, 0x00, 0xFF), readPix(SDL_GPU_TEXTUREFORMAT_R8G8_UNORM, b(0x40, 0x80), GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE));
        assertArrayEquals(b(0x40, 0x80), readPix(SDL_GPU_TEXTUREFORMAT_R8G8_UNORM, b(0x40, 0x80), GL30.GL_RG, GL11.GL_UNSIGNED_BYTE));
    }

    @Test
    void decodeUnorm16() {
        assertArrayEquals(b(0x12), readPix(SDL_GPU_TEXTUREFORMAT_R16_UNORM, le16(0x1234), GL11.GL_RED, GL11.GL_UNSIGNED_BYTE));
        assertArrayEquals(f32(0.0f, 1.0f), readPix(SDL_GPU_TEXTUREFORMAT_R16G16_UNORM, le16(0x0000, 0xFFFF), GL30.GL_RG, GL11.GL_FLOAT));
        assertArrayEquals(b(18, 128, 255, 0), readPix(SDL_GPU_TEXTUREFORMAT_R16G16B16A16_UNORM, le16(0x1234, 0x8000, 0xFFFF, 0x0000), GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE));
    }

    @Test
    void decodeA8RebasesColorToZero() {
        assertArrayEquals(b(0, 0, 0, 0x7F), readPix(SDL_GPU_TEXTUREFORMAT_A8_UNORM, b(0x7F), GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE));
        assertArrayEquals(b(0x7F), readPix(SDL_GPU_TEXTUREFORMAT_A8_UNORM, b(0x7F), GL11.GL_ALPHA, GL11.GL_UNSIGNED_BYTE));
    }

    @Test
    void decodeHalfFloat() {
        assertArrayEquals(f32(1.0f, 0.0f, 0.0f, 1.0f), readPix(SDL_GPU_TEXTUREFORMAT_R16_FLOAT, le16(0x3C00), GL11.GL_RGBA, GL11.GL_FLOAT));
        assertArrayEquals(f32(0.5f, -2.0f), readPix(SDL_GPU_TEXTUREFORMAT_R16G16_FLOAT, le16(0x3800, 0xC000), GL30.GL_RG, GL11.GL_FLOAT));
        assertArrayEquals(f32(0.25f, 0.5f, 1.0f, 2.0f), readPix(SDL_GPU_TEXTUREFORMAT_R16G16B16A16_FLOAT, le16(0x3400, 0x3800, 0x3C00, 0x4000), GL11.GL_RGBA, GL11.GL_FLOAT));
        assertArrayEquals(le16(0x3400, 0x3800, 0x3C00, 0x4000), readPix(SDL_GPU_TEXTUREFORMAT_R16G16B16A16_FLOAT, le16(0x3400, 0x3800, 0x3C00, 0x4000), GL11.GL_RGBA, GL30.GL_HALF_FLOAT));
    }

    @Test
    void decodeFloat32() {
        assertArrayEquals(b(191), readPix(SDL_GPU_TEXTUREFORMAT_R32_FLOAT, f32(0.75f), GL11.GL_RED, GL11.GL_UNSIGNED_BYTE));
        assertArrayEquals(f32(0.75f), readPix(SDL_GPU_TEXTUREFORMAT_R32_FLOAT, f32(0.75f), GL11.GL_RED, GL11.GL_FLOAT));
        assertArrayEquals(f32(1.5f, -0.5f), readPix(SDL_GPU_TEXTUREFORMAT_R32G32_FLOAT, f32(1.5f, -0.5f), GL30.GL_RG, GL11.GL_FLOAT));
        assertArrayEquals(le16(0x3E00, 0xB800), readPix(SDL_GPU_TEXTUREFORMAT_R32G32_FLOAT, f32(1.5f, -0.5f), GL30.GL_RG, GL30.GL_HALF_FLOAT));
        assertArrayEquals(f32(-1.0f, 0.0f, 0.5f, 3.0f), readPix(SDL_GPU_TEXTUREFORMAT_R32G32B32A32_FLOAT, f32(-1.0f, 0.0f, 0.5f, 3.0f), GL11.GL_RGBA, GL11.GL_FLOAT));
    }

    @Test
    void decodeR11G11B10() {
        assertArrayEquals(f32(1.0f, 0.5f, 2.0f, 1.0f), readPix(SDL_GPU_TEXTUREFORMAT_R11G11B10_UFLOAT, le32(0x801C03C0), GL11.GL_RGBA, GL11.GL_FLOAT));
        assertArrayEquals(le32(0x801C03C0), readPix(SDL_GPU_TEXTUREFORMAT_R11G11B10_UFLOAT, le32(0x801C03C0), GL11.GL_RGB, GL30.GL_UNSIGNED_INT_10F_11F_11F_REV));
    }

    @Test
    void decodeR10G10B10A2() {
        assertArrayEquals(b(255, 128, 0, 255), readPix(SDL_GPU_TEXTUREFORMAT_R10G10B10A2_UNORM, le32(0xC00803FF), GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE));
        assertArrayEquals(le32(0xC00803FF), readPix(SDL_GPU_TEXTUREFORMAT_R10G10B10A2_UNORM, le32(0xC00803FF), GL11.GL_RGBA, GL12.GL_UNSIGNED_INT_2_10_10_10_REV));
    }

    @Test
    void decodePacked16() {
        assertArrayEquals(b(255, 130, 8, 255), readPix(SDL_GPU_TEXTUREFORMAT_B5G6R5_UNORM, le16(0xFC01), GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE));
        assertArrayEquals(le16(0xFC01), readPix(SDL_GPU_TEXTUREFORMAT_B5G6R5_UNORM, le16(0xFC01), GL11.GL_RGB, GL12.GL_UNSIGNED_SHORT_5_6_5));
        assertArrayEquals(b(132, 0, 255, 255), readPix(SDL_GPU_TEXTUREFORMAT_B5G5R5A1_UNORM, le16(0xC01F), GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE));
        assertArrayEquals(b(255, 136, 0, 68), readPix(SDL_GPU_TEXTUREFORMAT_B4G4R4A4_UNORM, le16(0x4F80), GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE));
        assertArrayEquals(b(255, 0, 0, 255, 0, 255, 0, 255), readRow(SDL_GPU_TEXTUREFORMAT_B5G6R5_UNORM, le16(0xF800, 0x07E0), 2, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE));
        assertArrayEquals(b(255, 0, 0, 255, 0, 255, 0, 0), readRow(SDL_GPU_TEXTUREFORMAT_B5G5R5A1_UNORM, le16(0xFC00, 0x03E0), 2, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE));
        assertArrayEquals(b(255, 0, 0, 255, 0, 255, 0, 0), readRow(SDL_GPU_TEXTUREFORMAT_B4G4R4A4_UNORM, le16(0xFF00, 0x00F0), 2, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE));
    }

    @Test
    void decodeSnorm() {
        assertArrayEquals(f32(-1.0f), getTex(SDL_GPU_TEXTUREFORMAT_R8_SNORM, b(0x81), GL11.GL_RED, GL11.GL_FLOAT));
        assertArrayEquals(f32(0.0f), readPix(SDL_GPU_TEXTUREFORMAT_R8_SNORM, b(0x81), GL11.GL_RED, GL11.GL_FLOAT));
        assertArrayEquals(b(255), getTex(SDL_GPU_TEXTUREFORMAT_R8_SNORM, b(0x7F), GL11.GL_RED, GL11.GL_UNSIGNED_BYTE));
        assertArrayEquals(f32(1.0f, -1.0f), getTex(SDL_GPU_TEXTUREFORMAT_R8G8_SNORM, b(0x7F, 0x80), GL30.GL_RG, GL11.GL_FLOAT));
        assertArrayEquals(b(0x7F, 0x00, 0x81, 0x7F), getTex(SDL_GPU_TEXTUREFORMAT_R8G8B8A8_SNORM, b(0x7F, 0x00, 0x81, 0x7F), GL11.GL_RGBA, GL11.GL_BYTE));
        assertArrayEquals(f32(1.0f), getTex(SDL_GPU_TEXTUREFORMAT_R16_SNORM, le16(0x7FFF), GL11.GL_RED, GL11.GL_FLOAT));
        assertArrayEquals(f32(-1.0f, 0.0f), getTex(SDL_GPU_TEXTUREFORMAT_R16G16_SNORM, le16(0x8000, 0x0000), GL30.GL_RG, GL11.GL_FLOAT));
        assertArrayEquals(b(127, 0x81, 64, 0), getTex(SDL_GPU_TEXTUREFORMAT_R16G16B16A16_SNORM, le16(0x7FFF, 0x8001, 0x4000, 0x0000), GL11.GL_RGBA, GL11.GL_BYTE));
    }

    @Test
    void decodeInteger8() {
        assertArrayEquals(b(200, 0, 0, 1), readPix(SDL_GPU_TEXTUREFORMAT_R8_UINT, b(200), GL30.GL_RGBA_INTEGER, GL11.GL_UNSIGNED_BYTE));
        assertArrayEquals(b(0), readPix(SDL_GPU_TEXTUREFORMAT_R8_INT, b(0xFB), GL30.GL_RED_INTEGER, GL11.GL_UNSIGNED_BYTE));
        assertArrayEquals(le32(-5), readPix(SDL_GPU_TEXTUREFORMAT_R8_INT, b(0xFB), GL30.GL_RED_INTEGER, GL11.GL_INT));
        assertArrayEquals(le16(9, 250), readPix(SDL_GPU_TEXTUREFORMAT_R8G8_UINT, b(9, 250), GL30.GL_RG_INTEGER, GL11.GL_UNSIGNED_SHORT));
        assertArrayEquals(b(0x80, 0x7F), readPix(SDL_GPU_TEXTUREFORMAT_R8G8_INT, b(0x80, 0x7F), GL30.GL_RG_INTEGER, GL11.GL_BYTE));
        assertArrayEquals(b(3, 2, 1, 4), readPix(SDL_GPU_TEXTUREFORMAT_R8G8B8A8_UINT, b(1, 2, 3, 4), GL30.GL_BGRA_INTEGER, GL11.GL_UNSIGNED_BYTE));
        assertArrayEquals(le16(0xFFFF, 2, 3, 4), readPix(SDL_GPU_TEXTUREFORMAT_R8G8B8A8_INT, b(0xFF, 2, 3, 4), GL30.GL_RGBA_INTEGER, GL11.GL_SHORT));
    }

    @Test
    void decodeInteger16() {
        assertArrayEquals(le32(65535), readPix(SDL_GPU_TEXTUREFORMAT_R16_UINT, le16(0xFFFF), GL30.GL_RED_INTEGER, GL11.GL_UNSIGNED_INT));
        assertArrayEquals(le16(0x8000), readPix(SDL_GPU_TEXTUREFORMAT_R16_INT, le16(0x8000), GL30.GL_RED_INTEGER, GL11.GL_SHORT));
        assertArrayEquals(b(255, 1), readPix(SDL_GPU_TEXTUREFORMAT_R16G16_UINT, le16(0xFFFF, 1), GL30.GL_RG_INTEGER, GL11.GL_UNSIGNED_BYTE));
        assertArrayEquals(le16(0x7FFF, 1), readPix(SDL_GPU_TEXTUREFORMAT_R16G16_UINT, le16(0xFFFF, 1), GL30.GL_RG_INTEGER, GL11.GL_SHORT));
        assertArrayEquals(b(0x80, 0x7F), readPix(SDL_GPU_TEXTUREFORMAT_R16G16_INT, le16(0x8000, 0x7FFF), GL30.GL_RG_INTEGER, GL11.GL_BYTE));
        assertArrayEquals(le32(0xC03FFFFF), readPix(SDL_GPU_TEXTUREFORMAT_R16G16B16A16_UINT, le16(1023, 2000, 3, 5), GL30.GL_RGBA_INTEGER, GL12.GL_UNSIGNED_INT_2_10_10_10_REV));
        assertArrayEquals(le32(0, 2, 3, 4), readPix(SDL_GPU_TEXTUREFORMAT_R16G16B16A16_INT, le16(0xFFFF, 2, 3, 4), GL30.GL_RGBA_INTEGER, GL11.GL_UNSIGNED_INT));
    }

    @Test
    void decodeInteger32() {
        assertArrayEquals(le16(0xFFFF), readPix(SDL_GPU_TEXTUREFORMAT_R32_UINT, le32(70000), GL30.GL_RED_INTEGER, GL11.GL_UNSIGNED_SHORT));
        assertArrayEquals(le32(-70000), readPix(SDL_GPU_TEXTUREFORMAT_R32_INT, le32(-70000), GL30.GL_RED_INTEGER, GL11.GL_INT));
        assertArrayEquals(le32(0x7FFFFFFF, 1), readPix(SDL_GPU_TEXTUREFORMAT_R32G32_UINT, le32(0xFFFFFFFF, 1), GL30.GL_RG_INTEGER, GL11.GL_INT));
        assertArrayEquals(le32(0, 7), readPix(SDL_GPU_TEXTUREFORMAT_R32G32_INT, le32(-7, 7), GL30.GL_RG_INTEGER, GL11.GL_UNSIGNED_INT));
        assertArrayEquals(le32(0x7FFFFFFF, 5, 0, 7), readPix(SDL_GPU_TEXTUREFORMAT_R32G32B32A32_UINT, le32(0xFFFFFFFF, 5, 0, 7), GL30.GL_RGBA_INTEGER, GL11.GL_INT));
        assertArrayEquals(le32(0, 2, 3, 4), readPix(SDL_GPU_TEXTUREFORMAT_R32G32B32A32_INT, le32(-1, 2, 3, 4), GL30.GL_RGBA_INTEGER, GL11.GL_UNSIGNED_INT));
        assertArrayEquals(le32(-1, 2, 3), readPix(SDL_GPU_TEXTUREFORMAT_R32G32B32A32_INT, le32(-1, 2, 3, 4), GL30.GL_RGB_INTEGER, GL11.GL_INT));
    }

    @Test
    void encodeUnormToIntegerTypes() {
        final byte[] px = b(0xFF, 0x80, 0x00, 0x40);
        final int rgba8 = SDL_GPU_TEXTUREFORMAT_R8G8B8A8_UNORM;
        assertArrayEquals(b(127, 64, 0, 32), readPix(rgba8, px, GL11.GL_RGBA, GL11.GL_BYTE));
        assertArrayEquals(le16(0xFFFF, 0x8080, 0x0000, 0x4040), readPix(rgba8, px, GL11.GL_RGBA, GL11.GL_UNSIGNED_SHORT));
        assertArrayEquals(le16(0x7FFF, 0x4040, 0x0000, 0x2020), readPix(rgba8, px, GL11.GL_RGBA, GL11.GL_SHORT));
        assertArrayEquals(le32(0xFFFFFFFF, 0x80808080, 0x00000000, 0x40404040), readPix(rgba8, px, GL11.GL_RGBA, GL11.GL_UNSIGNED_INT));
        assertArrayEquals(le32(0x7FFFFFFF, 0x40404040, 0x00000000, 0x20202020), readPix(rgba8, px, GL11.GL_RGBA, GL11.GL_INT));
        assertArrayEquals(f32(1.0f, 0.0f, 1.0f, 0.0f), readPix(rgba8, b(0xFF, 0x00, 0xFF, 0x00), GL11.GL_RGBA, GL11.GL_FLOAT));
        assertArrayEquals(le16(0x3C00, 0x0000, 0x3C00, 0x0000), readPix(rgba8, b(0xFF, 0x00, 0xFF, 0x00), GL11.GL_RGBA, GL30.GL_HALF_FLOAT));
        assertArrayEquals(b(0x00, 0x80, 0xFF), readPix(rgba8, px, GL12.GL_BGR, GL11.GL_UNSIGNED_BYTE));
        assertArrayEquals(b(0x80), readPix(rgba8, px, GL11.GL_GREEN, GL11.GL_UNSIGNED_BYTE));
        assertArrayEquals(le16(0x0000), readPix(rgba8, px, GL11.GL_BLUE, GL11.GL_UNSIGNED_SHORT));
    }

    @Test
    void encodePackedTypes() {
        final byte[] px = b(0xFF, 0x80, 0x00, 0x40);
        final int rgba8 = SDL_GPU_TEXTUREFORMAT_R8G8B8A8_UNORM;
        assertArrayEquals(b(0xF0), readPix(rgba8, px, GL11.GL_RGB, GL12.GL_UNSIGNED_BYTE_3_3_2));
        assertArrayEquals(b(0x27), readPix(rgba8, px, GL11.GL_RGB, GL12.GL_UNSIGNED_BYTE_2_3_3_REV));
        assertArrayEquals(le16(0xFC00), readPix(rgba8, px, GL11.GL_RGB, GL12.GL_UNSIGNED_SHORT_5_6_5));
        assertArrayEquals(le16(0x041F), readPix(rgba8, px, GL11.GL_RGB, GL12.GL_UNSIGNED_SHORT_5_6_5_REV));
        assertArrayEquals(le16(0xF804), readPix(rgba8, px, GL11.GL_RGBA, GL12.GL_UNSIGNED_SHORT_4_4_4_4));
        assertArrayEquals(le16(0x408F), readPix(rgba8, px, GL11.GL_RGBA, GL12.GL_UNSIGNED_SHORT_4_4_4_4_REV));
        assertArrayEquals(le16(0xFC00), readPix(rgba8, px, GL11.GL_RGBA, GL12.GL_UNSIGNED_SHORT_5_5_5_1));
        assertArrayEquals(le16(0x021F), readPix(rgba8, px, GL11.GL_RGBA, GL12.GL_UNSIGNED_SHORT_1_5_5_5_REV));
        assertArrayEquals(le32(0xFF800040), readPix(rgba8, px, GL11.GL_RGBA, GL12.GL_UNSIGNED_INT_8_8_8_8));
        assertArrayEquals(le32(0x40FF8000), readPix(rgba8, px, GL12.GL_BGRA, GL12.GL_UNSIGNED_INT_8_8_8_8_REV));
        assertArrayEquals(le32(0xFFE02001), readPix(rgba8, px, GL11.GL_RGBA, GL12.GL_UNSIGNED_INT_10_10_10_2));
        assertArrayEquals(le32(0x40080BFF), readPix(rgba8, px, GL11.GL_RGBA, GL12.GL_UNSIGNED_INT_2_10_10_10_REV));
    }

    @Test
    void encodeUnormUpConversionRoundsLikeSpec() {
        final int rgba8 = SDL_GPU_TEXTUREFORMAT_R8G8B8A8_UNORM;
        assertArrayEquals(le32(0x666664CD), readPix(rgba8, b(51, 102, 153, 85), GL11.GL_RGBA, GL12.GL_UNSIGNED_INT_2_10_10_10_REV));
        assertArrayEquals(le32(0x59964736), readPix(rgba8, b(205, 100, 102, 102), GL11.GL_RGBA, GL12.GL_UNSIGNED_INT_2_10_10_10_REV));
        assertArrayEquals(le16(0x0102, 0xFEFE), getTex(SDL_GPU_TEXTUREFORMAT_R8G8_SNORM, b(1, 0xFF), GL30.GL_RG, GL11.GL_SHORT));
    }

    @Test
    void encodePackedFloatTypes() {
        final byte[] half = le16(0x3C00, 0x3800, 0x4000, 0x3C00);
        assertArrayEquals(le32(0x801C03C0), readPix(SDL_GPU_TEXTUREFORMAT_R16G16B16A16_FLOAT, half, GL11.GL_RGB, GL30.GL_UNSIGNED_INT_10F_11F_11F_REV));
        assertArrayEquals(le32(0x81010100), getTex(SDL_GPU_TEXTUREFORMAT_R16G16B16A16_FLOAT, le16(0x3C00, 0x3800, 0x3400, 0x3C00), GL11.GL_RGB, GL30.GL_UNSIGNED_INT_5_9_9_9_REV));
    }

    @Test
    void encodeHalfRoundsToNearestEven() {
        final byte[] src = f32(1.00048828125f, 1.00146484375f, Math.scalb(1.0f, -24), -2.0f);
        assertArrayEquals(le16(0x3C00, 0x3C02, 0x0001, 0xC000), readPix(SDL_GPU_TEXTUREFORMAT_R32G32B32A32_FLOAT, src, GL11.GL_RGBA, GL30.GL_HALF_FLOAT));
        assertArrayEquals(le16(0x7BFF, 0x7C00), readPix(SDL_GPU_TEXTUREFORMAT_R32G32_FLOAT, f32(65504.0f, 65520.0f), GL30.GL_RG, GL30.GL_HALF_FLOAT));
    }

    @Test
    void rebaseAlphaForRgbSources() {
        assertArrayEquals(f32(1.0f, 0.5f, 2.0f, 1.0f), readPix(SDL_GPU_TEXTUREFORMAT_R11G11B10_UFLOAT, le32(0x801C03C0), GL11.GL_RGBA, GL11.GL_FLOAT));
        assertArrayEquals(le16(0xFFFF), readPix(SDL_GPU_TEXTUREFORMAT_B5G6R5_UNORM, le16(0xFC01), GL11.GL_ALPHA, GL11.GL_UNSIGNED_SHORT));
    }

    @Test
    void luminanceSumsForReadPixelsButNotGetTexImage() {
        final int rgba8 = SDL_GPU_TEXTUREFORMAT_R8G8B8A8_UNORM;
        assertArrayEquals(b(192), readPix(rgba8, b(0x40, 0x40, 0x40, 0x80), GL11.GL_LUMINANCE, GL11.GL_UNSIGNED_BYTE));
        assertArrayEquals(b(192, 128), readPix(rgba8, b(0x40, 0x40, 0x40, 0x80), GL11.GL_LUMINANCE_ALPHA, GL11.GL_UNSIGNED_BYTE));
        assertArrayEquals(b(0x40), getTex(rgba8, b(0x40, 0x40, 0x40, 0x80), GL11.GL_LUMINANCE, GL11.GL_UNSIGNED_BYTE));
        assertArrayEquals(b(0x40, 0x80), getTex(rgba8, b(0x40, 0x40, 0x40, 0x80), GL11.GL_LUMINANCE_ALPHA, GL11.GL_UNSIGNED_BYTE));
        assertArrayEquals(b(0x40), readPix(SDL_GPU_TEXTUREFORMAT_R8_UNORM, b(0x40), GL11.GL_LUMINANCE, GL11.GL_UNSIGNED_BYTE));
    }

    @Test
    void luminanceSumClampsForFixedPointOnly() {
        assertArrayEquals(b(255), readPix(SDL_GPU_TEXTUREFORMAT_R8G8B8A8_UNORM, b(0xFF, 0xFF, 0, 0), GL11.GL_LUMINANCE, GL11.GL_UNSIGNED_BYTE));
        assertArrayEquals(f32(1.0f), readPix(SDL_GPU_TEXTUREFORMAT_R8G8B8A8_UNORM, b(0xFF, 0xFF, 0, 0), GL11.GL_LUMINANCE, GL11.GL_FLOAT));
        assertArrayEquals(f32(1.5f), readPix(SDL_GPU_TEXTUREFORMAT_R32G32B32A32_FLOAT, f32(0.5f, 0.75f, 0.25f, 1.0f), GL11.GL_LUMINANCE, GL11.GL_FLOAT));
    }

    @Test
    void clampVersusNoClamp() {
        final byte[] half = le16(0x3400, 0x3800, 0x3C00, 0x4000);
        assertArrayEquals(b(64, 128, 255, 255), readPix(SDL_GPU_TEXTUREFORMAT_R16G16B16A16_FLOAT, half, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE));
        assertArrayEquals(b(0), readPix(SDL_GPU_TEXTUREFORMAT_R16G16_FLOAT, le16(0xC000, 0x3C00), GL11.GL_RED, GL11.GL_UNSIGNED_BYTE));
        final byte[] f = f32(-1.0f, 0.0f, 0.5f, 3.0f);
        assertArrayEquals(le16(0, 0, 16384, 32767), readPix(SDL_GPU_TEXTUREFORMAT_R32G32B32A32_FLOAT, f, GL11.GL_RGBA, GL11.GL_SHORT));
        assertArrayEquals(le16(0x8001, 0, 16384, 32767), getTex(SDL_GPU_TEXTUREFORMAT_R32G32B32A32_FLOAT, f, GL11.GL_RGBA, GL11.GL_SHORT));
        assertArrayEquals(f, getTex(SDL_GPU_TEXTUREFORMAT_R32G32B32A32_FLOAT, f, GL11.GL_RGBA, GL11.GL_FLOAT));
    }

    private static byte[] packR8(byte[] src, int w, int h, int format, int type, PackState ps, boolean flip, int dstSize) {
        final ByteBuffer s = direct(src, src.length);
        final ByteBuffer d = direct(new byte[0], dstSize);
        PixelPack.packColor(MemoryUtil.memAddress(s), SDL_GPU_TEXTUREFORMAT_R8_UNORM, GL11.GL_RED, w, w, h, flip, true, format, type, ps, MemoryUtil.memAddress(d));
        return read(d, dstSize);
    }

    @Test
    void packAlignment() {
        final byte[] src = b(1, 2, 3, 4, 5, 6);
        assertArrayEquals(b(1, 2, 3, 4, 5, 6, SENTINEL), packR8(src, 3, 2, GL11.GL_RED, GL11.GL_UNSIGNED_BYTE, ps(1), false, 7));
        assertArrayEquals(b(1, 2, 3, SENTINEL, 4, 5, 6, SENTINEL), packR8(src, 3, 2, GL11.GL_RED, GL11.GL_UNSIGNED_BYTE, ps(4), false, 8));
        assertArrayEquals(b(1, 2, 3, SENTINEL, SENTINEL, SENTINEL, SENTINEL, SENTINEL, 4, 5, 6, SENTINEL), packR8(src, 3, 2, GL11.GL_RED, GL11.GL_UNSIGNED_BYTE, ps(8), false, 12));
    }

    @Test
    void packRowLengthAndSkips() {
        final PackState rl = ps(1);
        rl.rowLength = 5;
        assertArrayEquals(b(1, 2, SENTINEL, SENTINEL, SENTINEL, 3, 4, SENTINEL), packR8(b(1, 2, 3, 4), 2, 2, GL11.GL_RED, GL11.GL_UNSIGNED_BYTE, rl, false, 8));

        final PackState skip = ps(1);
        skip.rowLength = 4;
        skip.skipRows = 2;
        skip.skipPixels = 1;
        final byte[] out = packR8(b(7, 8), 2, 1, GL11.GL_RED, GL11.GL_UNSIGNED_BYTE, skip, false, 12);
        final byte[] expected = b(SENTINEL, SENTINEL, SENTINEL, SENTINEL, SENTINEL, SENTINEL, SENTINEL, SENTINEL, SENTINEL, 7, 8, SENTINEL);
        assertArrayEquals(expected, out);

        final PackState rgbSkip = ps(4);
        rgbSkip.skipPixels = 1;
        assertArrayEquals(b(SENTINEL, SENTINEL, SENTINEL, 9, 0, 0, SENTINEL), packR8(b(9), 1, 1, GL11.GL_RGB, GL11.GL_UNSIGNED_BYTE, rgbSkip, false, 7));
    }

    @Test
    void packFlipRows() {
        assertArrayEquals(b(3, 4, 1, 2), packR8(b(1, 2, 3, 4), 2, 2, GL11.GL_RED, GL11.GL_UNSIGNED_BYTE, ps(1), true, 4));
        assertArrayEquals(b(3, 0, 4, 0, 1, 0, 2, 0), packR8(b(1, 2, 3, 4), 2, 2, GL30.GL_RG, GL11.GL_UNSIGNED_BYTE, ps(1), true, 8));
    }

    @Test
    void packFlipRowsWithChannelSwap() {
        final ByteBuffer s = direct(b(0xAA, 0x01, 0x02, 0x03, 0xBB, 0x10, 0x20, 0x30), 8);
        final ByteBuffer d = direct(new byte[0], 8);
        PixelPack.packColor(MemoryUtil.memAddress(s), SDL_GPU_TEXTUREFORMAT_R8G8B8A8_UNORM, GL11.GL_RGBA, 4, 1, 2, true, true, GL12.GL_BGRA, GL11.GL_UNSIGNED_BYTE, ps(4), MemoryUtil.memAddress(d));
        assertArrayEquals(b(0x20, 0x10, 0xBB, 0x30, 0x02, 0x01, 0xAA, 0x03), read(d, 8));
        assertArrayEquals(b(223, 164, 64, 255), readPix(SDL_GPU_TEXTUREFORMAT_B8G8R8A8_UNORM, b(223, 164, 64, 255), GL12.GL_BGRA, GL11.GL_UNSIGNED_BYTE));
    }

    @Test
    void packSwapBytes() {
        final PackState swap = ps(1);
        swap.swapBytes = true;
        final ByteBuffer s16 = direct(le16(0x1234, 0xABCD), 4);
        final ByteBuffer d16 = direct(new byte[0], 4);
        PixelPack.packColor(MemoryUtil.memAddress(s16), SDL_GPU_TEXTUREFORMAT_R16G16_UNORM, GL30.GL_RG, 4, 1, 1, false, true, GL30.GL_RG, GL11.GL_UNSIGNED_SHORT, swap, MemoryUtil.memAddress(d16));
        assertArrayEquals(b(0x12, 0x34, 0xAB, 0xCD), read(d16, 4));

        final ByteBuffer s32 = direct(f32(1.0f), 4);
        final ByteBuffer d32 = direct(new byte[0], 4);
        PixelPack.packColor(MemoryUtil.memAddress(s32), SDL_GPU_TEXTUREFORMAT_R32_FLOAT, GL11.GL_RED, 4, 1, 1, false, true, GL11.GL_RED, GL11.GL_FLOAT, swap, MemoryUtil.memAddress(d32));
        assertArrayEquals(b(0x3F, 0x80, 0x00, 0x00), read(d32, 4));

        final ByteBuffer s8888 = direct(b(0xFF, 0x80, 0x00, 0x40), 4);
        final ByteBuffer d8888 = direct(new byte[0], 4);
        PixelPack.packColor(MemoryUtil.memAddress(s8888), SDL_GPU_TEXTUREFORMAT_R8G8B8A8_UNORM, GL11.GL_RGBA, 4, 1, 1, false, true, GL11.GL_RGBA, GL12.GL_UNSIGNED_INT_8_8_8_8, swap, MemoryUtil.memAddress(d8888));
        assertArrayEquals(b(0xFF, 0x80, 0x00, 0x40), read(d8888, 4));

        final ByteBuffer s565 = direct(b(0xFF, 0x80, 0x00, 0x40), 4);
        final ByteBuffer d565 = direct(new byte[0], 2);
        PixelPack.packColor(MemoryUtil.memAddress(s565), SDL_GPU_TEXTUREFORMAT_R8G8B8A8_UNORM, GL11.GL_RGBA, 4, 1, 1, false, true, GL11.GL_RGB, GL12.GL_UNSIGNED_SHORT_5_6_5, swap, MemoryUtil.memAddress(d565));
        assertArrayEquals(b(0xFC, 0x00), read(d565, 2));

        final ByteBuffer sub = direct(b(0x11, 0x22, 0x33, 0x44), 4);
        final ByteBuffer dub = direct(new byte[0], 4);
        PixelPack.packColor(MemoryUtil.memAddress(sub), SDL_GPU_TEXTUREFORMAT_R8G8B8A8_UNORM, GL11.GL_RGBA, 4, 1, 1, false, true, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, swap, MemoryUtil.memAddress(dub));
        assertArrayEquals(b(0x11, 0x22, 0x33, 0x44), read(dub, 4));
    }

    @Test
    void packColorRejectsIntegerMismatchAndUnknownSources() {
        assertThrows(IllegalArgumentException.class, () -> readPix(SDL_GPU_TEXTUREFORMAT_R32G32B32A32_FLOAT, f32(0, 0, 0, 0), GL30.GL_RGBA_INTEGER, GL11.GL_UNSIGNED_BYTE));
        assertThrows(IllegalArgumentException.class, () -> readPix(SDL_GPU_TEXTUREFORMAT_R8_UINT, b(1), GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE));
        assertThrows(IllegalArgumentException.class, () -> readPix(SDL_GPU_TEXTUREFORMAT_BC1_RGBA_UNORM, b(0, 0, 0, 0), GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE));
        assertThrows(IllegalArgumentException.class, () -> readPix(SDL_GPU_TEXTUREFORMAT_R8G8B8A8_UNORM, b(0, 0, 0, 0), GL11.GL_DEPTH_COMPONENT, GL11.GL_FLOAT));
    }

    static Stream<Arguments> uploads() {
        final byte[] quarterHalfQuarter = le16(0x3400, 0x3800, 0x3400, 0x3C00);
        return Stream.of(
            Arguments.of("RGB bytes", GL11.GL_RGB, GL11.GL_UNSIGNED_BYTE, SDL_GPU_TEXTUREFORMAT_R8G8B8A8_UNORM, b(1, 2, 3, 4, 5, 6), b(1, 2, 3, 255, 4, 5, 6, 255)),
            Arguments.of("BGR bytes", GL12.GL_BGR, GL11.GL_UNSIGNED_BYTE, SDL_GPU_TEXTUREFORMAT_R8G8B8A8_UNORM, b(1, 2, 3, 4, 5, 6), b(3, 2, 1, 255, 6, 5, 4, 255)),
            Arguments.of("BGRA packed bytes", GL12.GL_BGRA, GL12.GL_UNSIGNED_INT_8_8_8_8_REV, SDL_GPU_TEXTUREFORMAT_R8G8B8A8_UNORM, b(1, 2, 3, 4, 5, 6, 7, 8), b(3, 2, 1, 4, 7, 6, 5, 8)),
            Arguments.of("BGRA half floats", GL12.GL_BGRA, GL30.GL_HALF_FLOAT, SDL_GPU_TEXTUREFORMAT_R16G16B16A16_FLOAT, le16(0x3400, 0x3800, 0x3C00, 0), le16(0x3C00, 0x3800, 0x3400, 0)),
            Arguments.of("RGB bytes into BGRA", GL11.GL_RGB, GL11.GL_UNSIGNED_BYTE, SDL_GPU_TEXTUREFORMAT_B8G8R8A8_UNORM, b(1, 2, 3, 4, 5, 6), b(3, 2, 1, 255, 6, 5, 4, 255)),
            Arguments.of("RGB integers", GL30.GL_RGB_INTEGER, GL11.GL_UNSIGNED_BYTE, SDL_GPU_TEXTUREFORMAT_R8G8B8A8_UINT, b(1, 2, 3, 4, 5, 6), b(1, 2, 3, 1, 4, 5, 6, 1)),
            Arguments.of("RGB half floats", GL11.GL_RGB, GL30.GL_HALF_FLOAT, SDL_GPU_TEXTUREFORMAT_R16G16B16A16_FLOAT, le16(0x3400, 0x3800, 0x3400, 0x3C00, 0x3800, 0), le16(0x3400, 0x3800, 0x3400, 0x3C00, 0x3C00, 0x3800, 0, 0x3C00)),
            Arguments.of("RGB floats into half floats", GL11.GL_RGB, GL11.GL_FLOAT, SDL_GPU_TEXTUREFORMAT_R16G16B16A16_FLOAT, f32(0.25f, 0.5f, 0.25f), quarterHalfQuarter),
            Arguments.of("10F_11F_11F into half floats", GL11.GL_RGB, GL30.GL_UNSIGNED_INT_10F_11F_11F_REV, SDL_GPU_TEXTUREFORMAT_R16G16B16A16_FLOAT, le32(832 | 896 << 11 | 416 << 22), quarterHalfQuarter),
            Arguments.of("5_9_9_9 into half floats", GL11.GL_RGB, GL30.GL_UNSIGNED_INT_5_9_9_9_REV, SDL_GPU_TEXTUREFORMAT_R16G16B16A16_FLOAT, le32(128 | 256 << 9 | 128 << 18 | 15 << 27), quarterHalfQuarter),
            Arguments.of("BGRA bytes into RGB10_A2", GL12.GL_BGRA, GL11.GL_UNSIGNED_BYTE, SDL_GPU_TEXTUREFORMAT_R10G10B10A2_UNORM, b(51, 0, 255, 85), le32(1023 | 205 << 20 | 1 << 30)),
            Arguments.of("RGB bytes into RGB10_A2", GL11.GL_RGB, GL11.GL_UNSIGNED_BYTE, SDL_GPU_TEXTUREFORMAT_R10G10B10A2_UNORM, b(255, 0, 51), le32(1023 | 205 << 20 | 3 << 30)),
            Arguments.of("RGBA floats into RGB10_A2", GL11.GL_RGBA, GL11.GL_FLOAT, SDL_GPU_TEXTUREFORMAT_R10G10B10A2_UNORM, f32(1.0f, 0.0f, 0.2f, 1.0f), le32(1023 | 205 << 20 | 3 << 30)),
            Arguments.of("luminance into RGB10_A2", GL11.GL_LUMINANCE, GL11.GL_UNSIGNED_BYTE, SDL_GPU_TEXTUREFORMAT_R10G10B10A2_UNORM, b(51), le32(205 | 205 << 10 | 205 << 20 | 3 << 30)),
            Arguments.of("alpha into RGBA8", GL11.GL_ALPHA, GL11.GL_UNSIGNED_BYTE, SDL_GPU_TEXTUREFORMAT_R8G8B8A8_UNORM, b(10, 20), b(255, 255, 255, 10, 255, 255, 255, 20)),
            Arguments.of("luminance alpha into RGBA8", GL11.GL_LUMINANCE_ALPHA, GL11.GL_UNSIGNED_BYTE, SDL_GPU_TEXTUREFORMAT_R8G8B8A8_UNORM, b(10, 20, 30, 40), b(10, 10, 10, 20, 30, 30, 30, 40)),
            Arguments.of("red floats into bytes", GL11.GL_RED, GL11.GL_FLOAT, SDL_GPU_TEXTUREFORMAT_R8_UNORM, f32(1.0f, 2.0f), b(255, 255)),
            Arguments.of("RGBA bytes into B5G6R5", GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, SDL_GPU_TEXTUREFORMAT_B5G6R5_UNORM, b(255, 0, 0, 255, 0, 255, 0, 255), le16(0xF800, 0x07E0)),
            Arguments.of("5_6_5 into RGBA8", GL11.GL_RGB, GL12.GL_UNSIGNED_SHORT_5_6_5, SDL_GPU_TEXTUREFORMAT_R8G8B8A8_UNORM, le16(0xF800, 0x07E0), b(255, 0, 0, 255, 0, 255, 0, 255)),
            Arguments.of("BGRA 8_8_8_8 into BGRA8", GL12.GL_BGRA, GL12.GL_UNSIGNED_INT_8_8_8_8, SDL_GPU_TEXTUREFORMAT_B8G8R8A8_UNORM, le32(0x0A141E28), b(0x0A, 0x14, 0x1E, 0x28)),
            Arguments.of("5_5_5_1 into RGBA8", GL11.GL_RGBA, GL12.GL_UNSIGNED_SHORT_5_5_5_1, SDL_GPU_TEXTUREFORMAT_R8G8B8A8_UNORM, le16(0xF801, 0x07C0), b(255, 0, 0, 255, 0, 255, 0, 0)),
            Arguments.of("4_4_4_4 into RGBA8", GL11.GL_RGBA, GL12.GL_UNSIGNED_SHORT_4_4_4_4, SDL_GPU_TEXTUREFORMAT_R8G8B8A8_UNORM, le16(0xF05A), b(255, 0, 0x55, 0xAA)),
            Arguments.of("green bytes into RGBA8", GL11.GL_GREEN, GL11.GL_UNSIGNED_BYTE, SDL_GPU_TEXTUREFORMAT_R8G8B8A8_UNORM, b(51), b(0, 51, 0, 255)),
            Arguments.of("alpha floats into RGBA8", GL11.GL_ALPHA, GL11.GL_FLOAT, SDL_GPU_TEXTUREFORMAT_R8G8B8A8_UNORM, f32(0.2f, 1.0f), b(255, 255, 255, 51, 255, 255, 255, 255)),
            Arguments.of("luminance floats into RGBA8", GL11.GL_LUMINANCE, GL11.GL_FLOAT, SDL_GPU_TEXTUREFORMAT_R8G8B8A8_UNORM, f32(0.2f, 1.0f), b(51, 51, 51, 255, 255, 255, 255, 255)),
            Arguments.of("luminance alpha floats into RGBA8", GL11.GL_LUMINANCE_ALPHA, GL11.GL_FLOAT, SDL_GPU_TEXTUREFORMAT_R8G8B8A8_UNORM, f32(0.2f, 1.0f, 1.0f, 0.2f), b(51, 51, 51, 255, 255, 255, 255, 51)));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("uploads")
    void uploadsConvertToTheStorageLayout(String name, int format, int type, int storage, byte[] source, byte[] expected) {
        final int width = expected.length / PixelOps.sdlFormatTexelBytes(storage);
        final ByteBuffer out = PixelOps.prepareUploadBuffer(format, type, storage, direct(source, source.length), width, 1);
        assertEquals(expected.length, out.remaining());
        assertArrayEquals(expected, read(out, expected.length));
        MemoryUtil.memFree(out);
    }

    @Test
    void uploadsRejectShortBuffers() {
        final ByteBuffer src = direct(b(1, 2, 3), 3);
        assertThrows(IndexOutOfBoundsException.class, () -> PixelOps.prepareUploadBuffer(GL12.GL_BGRA, GL11.GL_UNSIGNED_BYTE, SDL_GPU_TEXTUREFORMAT_R8G8B8A8_UNORM, src, 1, 1));
        assertThrows(IndexOutOfBoundsException.class, () -> PixelOps.prepareUploadBuffer(GL11.GL_LUMINANCE_ALPHA, GL11.GL_UNSIGNED_BYTE, SDL_GPU_TEXTUREFORMAT_R8G8B8A8_UNORM, src, 2, 1));
    }

    @Test
    void emptyUploadsNeedNoBytes() {
        assertEquals(0, PixelOps.unpackedBytes(5, 0, GL11.GL_RED, GL11.GL_UNSIGNED_BYTE, new ContextState.PixelStoreState()));
    }

    @Test
    void unpackAlignmentPadsRows() {
        final ByteBuffer src = direct(b(1, 2, 3, 4, 5, 0, 0, 0, 6, 7, 8, 9, 10), 13);
        final ContextState.PixelStoreState store = new ContextState.PixelStoreState();
        final ByteBuffer out = PixelOps.applyUnpackPixelStore(src, 5, 2, GL11.GL_RED, GL11.GL_UNSIGNED_BYTE, store);
        assertArrayEquals(b(1, 2, 3, 4, 5, 6, 7, 8, 9, 10), read(out, 10));
        MemoryUtil.memFree(out);

        store.unpackAlignment = 1;
        assertSame(src, PixelOps.applyUnpackPixelStore(src, 5, 2, GL11.GL_RED, GL11.GL_UNSIGNED_BYTE, store));
    }
}
