package com.gtnewhorizons.angelica.sdlgpu.shader;

import com.gtnewhorizons.angelica.gpu.shader.LogicOpKey;

import static org.lwjgl.sdl.SDLGPU.*;

public final class LogicOpFormats {

    private LogicOpFormats() {}

    public static int classOf(int sdlTextureFormat) {
        return switch (sdlTextureFormat) {
            case SDL_GPU_TEXTUREFORMAT_R8G8B8A8_UNORM, SDL_GPU_TEXTUREFORMAT_B8G8R8A8_UNORM -> LogicOpKey.CLASS_RGBA8;
            case SDL_GPU_TEXTUREFORMAT_R8_UNORM -> LogicOpKey.CLASS_R8;
            case SDL_GPU_TEXTUREFORMAT_R8G8_UNORM -> LogicOpKey.CLASS_RG8;
            case SDL_GPU_TEXTUREFORMAT_R16G16B16A16_UNORM -> LogicOpKey.CLASS_RGBA16;
            case SDL_GPU_TEXTUREFORMAT_R16_UNORM -> LogicOpKey.CLASS_R16;
            case SDL_GPU_TEXTUREFORMAT_R16G16_UNORM -> LogicOpKey.CLASS_RG16;
            case SDL_GPU_TEXTUREFORMAT_R10G10B10A2_UNORM -> LogicOpKey.CLASS_RGB10A2;
            case SDL_GPU_TEXTUREFORMAT_B5G6R5_UNORM -> LogicOpKey.CLASS_R5G6B5;
            case SDL_GPU_TEXTUREFORMAT_B5G5R5A1_UNORM -> LogicOpKey.CLASS_RGB5A1;
            case SDL_GPU_TEXTUREFORMAT_B4G4R4A4_UNORM -> LogicOpKey.CLASS_RGBA4;
            case SDL_GPU_TEXTUREFORMAT_A8_UNORM -> LogicOpKey.CLASS_A8;
            default -> 0;
        };
    }
}
