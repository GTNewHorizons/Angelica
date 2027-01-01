package com.gtnewhorizons.angelica.sdlgpu.resource;

import com.gtnewhorizons.angelica.glsm.GLTypes;
import com.gtnewhorizons.angelica.gpu.shader.LogicOpKey;
import com.gtnewhorizons.angelica.gpu.texture.PackState;
import com.gtnewhorizons.angelica.gpu.texture.PixelCodec;
import com.gtnewhorizons.angelica.gpu.texture.TexelLayout;
import com.gtnewhorizons.angelica.sdlgpu.frame.ContextState;
import org.lwjgl.opengl.GL11;
import org.lwjgl.system.MemoryUtil;

import java.nio.ByteBuffer;
import java.util.Objects;

import static org.lwjgl.sdl.SDLGPU.*;

public final class PixelOps {
    private PixelOps() {}

    public static boolean isBgraSdlFormat(int sdlFormat) {
        return sdlFormat == SDL_GPU_TEXTUREFORMAT_B8G8R8A8_UNORM || sdlFormat == SDL_GPU_TEXTUREFORMAT_B8G8R8A8_UNORM_SRGB;
    }

    public static boolean isDepthFormat(int sdlFormat) {
        return sdlFormat == SDL_GPU_TEXTUREFORMAT_D16_UNORM
            || sdlFormat == SDL_GPU_TEXTUREFORMAT_D24_UNORM
            || sdlFormat == SDL_GPU_TEXTUREFORMAT_D32_FLOAT
            || sdlFormat == SDL_GPU_TEXTUREFORMAT_D24_UNORM_S8_UINT
            || sdlFormat == SDL_GPU_TEXTUREFORMAT_D32_FLOAT_S8_UINT;
    }

    public static boolean isDepthStencilFormat(int sdlFormat) {
        return sdlFormat == SDL_GPU_TEXTUREFORMAT_D24_UNORM_S8_UINT || sdlFormat == SDL_GPU_TEXTUREFORMAT_D32_FLOAT_S8_UINT;
    }

    public static int depthBits(int sdlFormat) {
        return switch (sdlFormat) {
            case SDL_GPU_TEXTUREFORMAT_D16_UNORM -> 16;
            case SDL_GPU_TEXTUREFORMAT_D24_UNORM, SDL_GPU_TEXTUREFORMAT_D24_UNORM_S8_UINT -> 24;
            case SDL_GPU_TEXTUREFORMAT_D32_FLOAT, SDL_GPU_TEXTUREFORMAT_D32_FLOAT_S8_UINT -> 32;
            default -> 0;
        };
    }

    public static int stencilBits(int sdlFormat) {
        return isDepthStencilFormat(sdlFormat) ? 8 : 0;
    }

    public static int colorChannelBits(int sdlFormat, int channel) {
        final TexelLayout layout = PixelPack.layout(sdlFormat);
        return layout == null ? 0 : layout.bits(channel);
    }

    public static int colorComponentMask(int sdlFormat) {
        int mask = 0;
        for (int c = 0; c < 4; c++) {
            if (colorChannelBits(sdlFormat, c) > 0) mask |= 1 << c;
        }
        return mask;
    }

    public static int sdlFormatTexelBytes(int sdlFormat) {
        final TexelLayout layout = PixelPack.layout(sdlFormat);
        if (layout != null) return layout.texelBytes();
        return switch (sdlFormat) {
            case SDL_GPU_TEXTUREFORMAT_D16_UNORM -> 2;
            case SDL_GPU_TEXTUREFORMAT_D32_FLOAT_S8_UINT -> 8;
            default -> 4;
        };
    }

    public static boolean isSdlFormatUnsignedInteger(int sdlFormat) {
        final TexelLayout layout = PixelPack.layout(sdlFormat);
        return layout != null && layout.kind() == PixelCodec.K_UINT;
    }

    public static boolean isSdlFormatInteger(int sdlFormat) {
        final TexelLayout layout = PixelPack.layout(sdlFormat);
        return layout != null && layout.isInteger();
    }

    public static int logicOpClass(int sdlFormat) {
        return sdlFormat == SDL_GPU_TEXTUREFORMAT_R8G8B8A8_UNORM_SRGB || sdlFormat == SDL_GPU_TEXTUREFORMAT_B8G8R8A8_UNORM_SRGB ? 0 : LogicOpKey.classOf(PixelPack.layout(sdlFormat));
    }

    public static boolean isSdlFormatSignedOrInteger(int sdlFormat) {
        final TexelLayout layout = PixelPack.layout(sdlFormat);
        return layout != null && (layout.isInteger() || layout.kind() == PixelCodec.K_SNORM);
    }

    public static ByteBuffer prepareUploadBuffer(int format, int type, int dstSdlFormat, ByteBuffer src, int width, int height) {
        if (src == null) return null;
        if (type != GL11.GL_UNSIGNED_BYTE || !PixelCodec.expandsToRgba(format)) return PixelPack.convertForUpload(format, type, dstSdlFormat, src, width, height);
        final int pixelCount = width * height;
        Objects.checkFromIndexSize(0, pixelCount * GLTypes.formatComponents(format), src.remaining());
        final ByteBuffer expanded = MemoryUtil.memAlloc(PixelCodec.rgbaBytes(GL11.GL_UNSIGNED_BYTE, pixelCount));
        PixelCodec.expandToRgba(format, MemoryUtil.memAddress(src), pixelCount, MemoryUtil.memAddress(expanded));
        final ByteBuffer converted = PixelPack.convertForUpload(GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, dstSdlFormat, expanded, width, height);
        if (converted != expanded) MemoryUtil.memFree(expanded);
        return converted;
    }

    public static ByteBuffer prepareUploadBuffer(int format, int type, ResourceManager.TextureMeta dst, ByteBuffer src, int width, int height) {
        final int storage = dst.sdlFormat();
        final ByteBuffer prepped = prepareUploadBuffer(format, type, storage, src, width, height);
        if (src == null || format == GL11.GL_RGB || !dst.padsAlpha() || !takesColor(storage, format)) return prepped;
        final TexelLayout layout = PixelPack.layout(storage);
        final ByteBuffer opaque = MemoryUtil.memAlloc(width * height * layout.texelBytes());
        PixelPack.packColor(MemoryUtil.memAddress(prepped), storage, GL11.GL_RGB, width * layout.texelBytes(), width, height, false, false, layout.glFormat(), layout.glType(), PackState.TIGHT, MemoryUtil.memAddress(opaque));
        if (prepped != src) MemoryUtil.memFree(prepped);
        return opaque;
    }

    public static boolean isZeroTexel(ByteBuffer data, int bytes) {
        for (int i = 0; i < bytes; i++) {
            if (data.get(data.position() + i) != 0) return false;
        }
        return true;
    }

    public static boolean takesColor(int sdlFormat, int format) {
        final TexelLayout layout = PixelPack.layout(sdlFormat);
        return layout != null && PixelCodec.isColorFormat(format) && PixelCodec.isIntegerFormat(format) == layout.isInteger();
    }

    public static boolean copiesDepthTexel(int sdlFormat, int format, int type) {
        return format == GL11.GL_DEPTH_COMPONENT && (sdlFormat == SDL_GPU_TEXTUREFORMAT_D32_FLOAT && type == GL11.GL_FLOAT
            || sdlFormat == SDL_GPU_TEXTUREFORMAT_D16_UNORM && type == GL11.GL_UNSIGNED_SHORT);
    }

    private static int unpackRowStride(int width, int pixelBytes, ContextState.PixelStoreState ps) {
        return (int) PixelCodec.alignedRowStride(ps.unpackRowLength > 0 ? ps.unpackRowLength : width, pixelBytes, ps.unpackAlignment);
    }

    public static int unpackedBytes(int width, int height, int format, int type, ContextState.PixelStoreState ps) {
        if (width <= 0 || height <= 0) return 0;
        final int pixelBytes = GLTypes.pixelBytes(format, type);
        final int stride = unpackRowStride(width, pixelBytes, ps);
        return (ps.unpackSkipRows + height - 1) * stride + (ps.unpackSkipPixels + width) * pixelBytes;
    }

    public static ByteBuffer applyUnpackPixelStore(ByteBuffer src, int width, int height, int format, int type, ContextState.PixelStoreState ps) {
        if (src == null || ps == null) return src;
        final int pixelBytes = GLTypes.pixelBytes(format, type);
        final int srcStride = unpackRowStride(width, pixelBytes, ps);
        final int dstStride = width * pixelBytes;
        if (srcStride == dstStride && ps.unpackSkipRows == 0 && ps.unpackSkipPixels == 0) return src;
        final int totalDst = dstStride * height;
        final ByteBuffer dst = MemoryUtil.memAlloc(totalDst);
        final int basePos = src.position()
            + ps.unpackSkipRows * srcStride
            + ps.unpackSkipPixels * pixelBytes;
        for (int row = 0; row < height; row++) {
            dst.put(row * dstStride, src, basePos + row * srcStride, dstStride);
        }
        dst.position(0).limit(totalDst);
        return dst;
    }
}
