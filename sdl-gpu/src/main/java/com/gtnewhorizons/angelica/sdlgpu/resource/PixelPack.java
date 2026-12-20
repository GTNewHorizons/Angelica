package com.gtnewhorizons.angelica.sdlgpu.resource;

import com.gtnewhorizons.angelica.gpu.texture.PackState;
import com.gtnewhorizons.angelica.gpu.texture.PixelCodec;
import com.gtnewhorizons.angelica.gpu.texture.TexelLayout;

import java.nio.ByteBuffer;

import static org.lwjgl.sdl.SDLGPU.*;

public final class PixelPack {
    private PixelPack() {}

    public static void packColor(long src, int srcSdlFormat, int srcBaseFormat, int srcRowBytes, int width, int height, boolean flipRows, boolean readPixels, int format, int type, PackState ps, long dst) {
        validate(format, type);
        if (!isColorFormat(format)) {
            throw new IllegalArgumentException("GL_INVALID_OPERATION: packColor with non-color format 0x" + Integer.toHexString(format));
        }
        final int kind = sourceKind(srcSdlFormat);
        final boolean srcInteger = kind == K_UINT || kind == K_SINT;
        final boolean dstInteger = isIntegerFormat(format);
        if (srcInteger != dstInteger) {
            throw new IllegalArgumentException("GL_INVALID_OPERATION: integer / non-integer mismatch, source 0x" + Integer.toHexString(srcSdlFormat) + " format 0x" + Integer.toHexString(format));
        }
        final int rebase = rebaseSwizzle(srcBaseFormat);
        if (width <= 0 || height <= 0) return;

        final int texelBytes = PixelOps.sdlFormatTexelBytes(srcSdlFormat);
        final int pixelBytes = GLTypes.pixelBytes(format, type);
        final int stride = rowStride(format, type, width, ps);
        final long base = dst + (long) ps.skipRows * stride + (long) ps.skipPixels * pixelBytes;
        final int rowBytes = width * pixelBytes;
        final int swapSize = ps.swapBytes ? swapUnit(type) : 0;
        final boolean lumConversion = isLuminanceFormat(format)
            && (srcBaseFormat == GL30.GL_RG || srcBaseFormat == GL11.GL_RGB || srcBaseFormat == GL11.GL_RGBA);
        final int n = GLTypes.formatComponents(format);
        final int requested = formatSwizzle(format, false);
        final boolean rebaseChanges = rebaseChangesRequested(requested, n, rebase);
        final boolean clamp = !dstInteger && clampNeeded(kind, readPixels, format, type, lumConversion);

        if (!clamp && !lumConversion && !rebaseChanges && layoutMatches(srcSdlFormat, format, type)) {
            for (int j = 0; j < height; j++) {
                final long d = base + (long) j * stride;
                MemoryUtil.memCopy(src + (long) srcRow(j, height, flipRows) * srcRowBytes, d, rowBytes);
                if (swapSize != 0) swapRow(d, rowBytes, swapSize);
            }
            return;
        }

        final int swizzle = applyRebase(formatSwizzle(format, lumConversion && readPixels), n, rebase, srcBaseFormat == GL30.GL_RG);

        if (LITTLE_ENDIAN && !clamp && !lumConversion && !rebaseChanges && isUnorm8x4(srcSdlFormat) && byteShuffleType(format, type)) {
            final boolean reversed = type == GL12.GL_UNSIGNED_INT_8_8_8_8;
            final int o0 = shuffleOffset(srcSdlFormat, swizzle, n, reversed, 0);
            final int o1 = shuffleOffset(srcSdlFormat, swizzle, n, reversed, 1);
            final int o2 = shuffleOffset(srcSdlFormat, swizzle, n, reversed, 2);
            final int o3 = shuffleOffset(srcSdlFormat, swizzle, n, reversed, 3);
            for (int j = 0; j < height; j++) {
                final long s = src + (long) srcRow(j, height, flipRows) * srcRowBytes;
                final long d = base + (long) j * stride;
                for (int x = 0; x < width; x++) {
                    final long t = s + ((long) x << 2);
                    final long o = d + (long) x * n;
                    MemoryUtil.memPutByte(o, MemoryUtil.memGetByte(t + o0));
                    if (n > 1) MemoryUtil.memPutByte(o + 1, MemoryUtil.memGetByte(t + o1));
                    if (n > 2) MemoryUtil.memPutByte(o + 2, MemoryUtil.memGetByte(t + o2));
                    if (n > 3) MemoryUtil.memPutByte(o + 3, MemoryUtil.memGetByte(t + o3));
                }
                if (swapSize != 0) swapRow(d, rowBytes, swapSize);
            }
            return;
        }

        final boolean packed = GLTypes.packedTexelBytes(type) != 0;
        final int compBytes = packed ? 0 : GLTypes.sizeBytes(type);
        final boolean direct = (kind == K_UNORM || kind == K_SNORM) && !clamp && !lumConversion;
        for (int j = 0; j < height; j++) {
            final long s = src + (long) srcRow(j, height, flipRows) * srcRowBytes;
            final long d = base + (long) j * stride;
            for (int x = 0; x < width; x++) {
                final long t = s + (long) x * texelBytes;
                final long o = d + (long) x * pixelBytes;
                if (packed) {
                    putSized(o, pixelBytes, packedTexel(t, srcSdlFormat, kind, swizzle, n, type, direct, clamp, dstInteger));
                } else if (dstInteger) {
                    for (int i = 0; i < n; i++) {
                        putSized(o + (long) i * compBytes, compBytes, clampInteger(integerChannel(t, srcSdlFormat, (swizzle >> (i << 2)) & 15), type));
                    }
                } else {
                    for (int i = 0; i < n; i++) {
                        putSized(o + (long) i * compBytes, compBytes, normComponent(t, srcSdlFormat, kind, (swizzle >> (i << 2)) & 15, type, direct, clamp));
                    }
                }
            }
            if (swapSize != 0) swapRow(d, rowBytes, swapSize);
        }
    }

    private static final PackState TIGHT = new PackState();
    static {
        TIGHT.alignment = 1;
    }

    static ByteBuffer convertForUpload(int format, int type, int storage, ByteBuffer src, int width, int height) {
        return PixelCodec.convertForUpload(format, type, layout(storage), src, width, height);
    }

    static TexelLayout layout(int sdlFormat) {
        return sdlFormat >= 0 && sdlFormat < LAYOUTS.length ? LAYOUTS[sdlFormat] : null;
    }

    private static final TexelLayout[] LAYOUTS = new TexelLayout[SDL_GPU_TEXTUREFORMAT_ASTC_12x12_FLOAT + 1];
    static {
        LAYOUTS[SDL_GPU_TEXTUREFORMAT_R8_UNORM] = TexelLayout.R8_UNORM;
        LAYOUTS[SDL_GPU_TEXTUREFORMAT_R8G8_UNORM] = TexelLayout.RG8_UNORM;
        LAYOUTS[SDL_GPU_TEXTUREFORMAT_R8G8B8A8_UNORM] = TexelLayout.RGBA8_UNORM;
        LAYOUTS[SDL_GPU_TEXTUREFORMAT_R8G8B8A8_UNORM_SRGB] = TexelLayout.RGBA8_UNORM;
        LAYOUTS[SDL_GPU_TEXTUREFORMAT_B8G8R8A8_UNORM] = TexelLayout.BGRA8_UNORM;
        LAYOUTS[SDL_GPU_TEXTUREFORMAT_B8G8R8A8_UNORM_SRGB] = TexelLayout.BGRA8_UNORM;
        LAYOUTS[SDL_GPU_TEXTUREFORMAT_A8_UNORM] = TexelLayout.A8_UNORM;
        LAYOUTS[SDL_GPU_TEXTUREFORMAT_R16_UNORM] = TexelLayout.R16_UNORM;
        LAYOUTS[SDL_GPU_TEXTUREFORMAT_R16G16_UNORM] = TexelLayout.RG16_UNORM;
        LAYOUTS[SDL_GPU_TEXTUREFORMAT_R16G16B16A16_UNORM] = TexelLayout.RGBA16_UNORM;
        LAYOUTS[SDL_GPU_TEXTUREFORMAT_R8_SNORM] = TexelLayout.R8_SNORM;
        LAYOUTS[SDL_GPU_TEXTUREFORMAT_R8G8_SNORM] = TexelLayout.RG8_SNORM;
        LAYOUTS[SDL_GPU_TEXTUREFORMAT_R8G8B8A8_SNORM] = TexelLayout.RGBA8_SNORM;
        LAYOUTS[SDL_GPU_TEXTUREFORMAT_R16_SNORM] = TexelLayout.R16_SNORM;
        LAYOUTS[SDL_GPU_TEXTUREFORMAT_R16G16_SNORM] = TexelLayout.RG16_SNORM;
        LAYOUTS[SDL_GPU_TEXTUREFORMAT_R16G16B16A16_SNORM] = TexelLayout.RGBA16_SNORM;
        LAYOUTS[SDL_GPU_TEXTUREFORMAT_R16_FLOAT] = TexelLayout.R16_FLOAT;
        LAYOUTS[SDL_GPU_TEXTUREFORMAT_R16G16_FLOAT] = TexelLayout.RG16_FLOAT;
        LAYOUTS[SDL_GPU_TEXTUREFORMAT_R16G16B16A16_FLOAT] = TexelLayout.RGBA16_FLOAT;
        LAYOUTS[SDL_GPU_TEXTUREFORMAT_R32_FLOAT] = TexelLayout.R32_FLOAT;
        LAYOUTS[SDL_GPU_TEXTUREFORMAT_R32G32_FLOAT] = TexelLayout.RG32_FLOAT;
        LAYOUTS[SDL_GPU_TEXTUREFORMAT_R32G32B32A32_FLOAT] = TexelLayout.RGBA32_FLOAT;
        LAYOUTS[SDL_GPU_TEXTUREFORMAT_R11G11B10_UFLOAT] = TexelLayout.R11G11B10_UFLOAT;
        LAYOUTS[SDL_GPU_TEXTUREFORMAT_R10G10B10A2_UNORM] = TexelLayout.R10G10B10A2_UNORM;
        LAYOUTS[SDL_GPU_TEXTUREFORMAT_B5G6R5_UNORM] = TexelLayout.B5G6R5_UNORM;
        LAYOUTS[SDL_GPU_TEXTUREFORMAT_B5G5R5A1_UNORM] = TexelLayout.B5G5R5A1_UNORM;
        LAYOUTS[SDL_GPU_TEXTUREFORMAT_B4G4R4A4_UNORM] = TexelLayout.B4G4R4A4_UNORM;
        LAYOUTS[SDL_GPU_TEXTUREFORMAT_R8_UINT] = TexelLayout.R8_UINT;
        LAYOUTS[SDL_GPU_TEXTUREFORMAT_R8G8_UINT] = TexelLayout.RG8_UINT;
        LAYOUTS[SDL_GPU_TEXTUREFORMAT_R8G8B8A8_UINT] = TexelLayout.RGBA8_UINT;
        LAYOUTS[SDL_GPU_TEXTUREFORMAT_R16_UINT] = TexelLayout.R16_UINT;
        LAYOUTS[SDL_GPU_TEXTUREFORMAT_R16G16_UINT] = TexelLayout.RG16_UINT;
        LAYOUTS[SDL_GPU_TEXTUREFORMAT_R16G16B16A16_UINT] = TexelLayout.RGBA16_UINT;
        LAYOUTS[SDL_GPU_TEXTUREFORMAT_R32_UINT] = TexelLayout.R32_UINT;
        LAYOUTS[SDL_GPU_TEXTUREFORMAT_R32G32_UINT] = TexelLayout.RG32_UINT;
        LAYOUTS[SDL_GPU_TEXTUREFORMAT_R32G32B32A32_UINT] = TexelLayout.RGBA32_UINT;
        LAYOUTS[SDL_GPU_TEXTUREFORMAT_R8_INT] = TexelLayout.R8_SINT;
        LAYOUTS[SDL_GPU_TEXTUREFORMAT_R8G8_INT] = TexelLayout.RG8_SINT;
        LAYOUTS[SDL_GPU_TEXTUREFORMAT_R8G8B8A8_INT] = TexelLayout.RGBA8_SINT;
        LAYOUTS[SDL_GPU_TEXTUREFORMAT_R16_INT] = TexelLayout.R16_SINT;
        LAYOUTS[SDL_GPU_TEXTUREFORMAT_R16G16_INT] = TexelLayout.RG16_SINT;
        LAYOUTS[SDL_GPU_TEXTUREFORMAT_R16G16B16A16_INT] = TexelLayout.RGBA16_SINT;
        LAYOUTS[SDL_GPU_TEXTUREFORMAT_R32_INT] = TexelLayout.R32_SINT;
        LAYOUTS[SDL_GPU_TEXTUREFORMAT_R32G32_INT] = TexelLayout.RG32_SINT;
        LAYOUTS[SDL_GPU_TEXTUREFORMAT_R32G32B32A32_INT] = TexelLayout.RGBA32_SINT;
    }
}
