package com.gtnewhorizons.angelica.sdlgpu.resource;

import com.gtnewhorizons.angelica.gpu.texture.PackState;
import com.gtnewhorizons.angelica.gpu.texture.PixelCodec;
import com.gtnewhorizons.angelica.gpu.texture.TexelLayout;

import java.nio.ByteBuffer;

import static org.lwjgl.sdl.SDLGPU.*;

public final class PixelPack {
    private PixelPack() {}

    public static void packColor(long src, int srcSdlFormat, int srcBaseFormat, int srcRowBytes, int width, int height, boolean flipRows, boolean readPixels, int format, int type, PackState ps, long dst) {
        final TexelLayout layout = layout(srcSdlFormat);
        if (layout == null) throw new IllegalArgumentException("Unsupported color readback source format " + srcSdlFormat);
        PixelCodec.packColor(src, layout, srcBaseFormat, srcRowBytes, width, height, flipRows, readPixels, format, type, ps, dst);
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
