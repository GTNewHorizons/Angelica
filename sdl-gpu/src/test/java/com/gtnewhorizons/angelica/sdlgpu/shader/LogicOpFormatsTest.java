package com.gtnewhorizons.angelica.sdlgpu.shader;

import com.gtnewhorizons.angelica.glsm.shader.ShaderType;
import com.gtnewhorizons.angelica.glsm.shader.SpirvCompiler;
import com.gtnewhorizons.angelica.gpu.shader.LogicOpKey;
import com.gtnewhorizons.angelica.gpu.shader.LogicOpLowering;
import com.gtnewhorizons.angelica.sdlgpu.resource.PixelOps;
import org.junit.jupiter.api.Test;
import org.lwjgl.opengl.GL20;
import org.lwjgl.util.shaderc.Shaderc;

import java.nio.ByteBuffer;
import java.util.List;

import static com.gtnewhorizons.angelica.spirv.SpirvTestShaders.compileOrFail;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.lwjgl.sdl.SDLGPU.*;
import static org.lwjgl.system.MemoryUtil.memFree;

class LogicOpFormatsTest {

    private static final int[] SIGNED_AND_INTEGER = {
        SDL_GPU_TEXTUREFORMAT_R8_SNORM, SDL_GPU_TEXTUREFORMAT_R8G8_SNORM, SDL_GPU_TEXTUREFORMAT_R8G8B8A8_SNORM,
        SDL_GPU_TEXTUREFORMAT_R16_SNORM, SDL_GPU_TEXTUREFORMAT_R16G16_SNORM, SDL_GPU_TEXTUREFORMAT_R16G16B16A16_SNORM,
        SDL_GPU_TEXTUREFORMAT_R8_UINT, SDL_GPU_TEXTUREFORMAT_R8G8_UINT, SDL_GPU_TEXTUREFORMAT_R8G8B8A8_UINT,
        SDL_GPU_TEXTUREFORMAT_R16_UINT, SDL_GPU_TEXTUREFORMAT_R16G16_UINT, SDL_GPU_TEXTUREFORMAT_R16G16B16A16_UINT,
        SDL_GPU_TEXTUREFORMAT_R32_UINT, SDL_GPU_TEXTUREFORMAT_R32G32_UINT, SDL_GPU_TEXTUREFORMAT_R32G32B32A32_UINT,
        SDL_GPU_TEXTUREFORMAT_R8_INT, SDL_GPU_TEXTUREFORMAT_R8G8_INT, SDL_GPU_TEXTUREFORMAT_R8G8B8A8_INT,
        SDL_GPU_TEXTUREFORMAT_R16_INT, SDL_GPU_TEXTUREFORMAT_R16G16_INT, SDL_GPU_TEXTUREFORMAT_R16G16B16A16_INT,
        SDL_GPU_TEXTUREFORMAT_R32_INT, SDL_GPU_TEXTUREFORMAT_R32G32_INT, SDL_GPU_TEXTUREFORMAT_R32G32B32A32_INT,
    };

    @Test
    void formatClasses() {
        final int rgba = LogicOpFormats.classOf(SDL_GPU_TEXTUREFORMAT_R8G8B8A8_UNORM);
        final int bgra = LogicOpFormats.classOf(SDL_GPU_TEXTUREFORMAT_B8G8R8A8_UNORM);
        assertTrue(rgba > 0);
        assertEquals(rgba, bgra);
        for (int c = 0; c < 4; c++) assertEquals(255.0f, LogicOpKey.channelMax(rgba, c));
        final int b5g6r5 = LogicOpFormats.classOf(SDL_GPU_TEXTUREFORMAT_B5G6R5_UNORM);
        assertEquals(31.0f, LogicOpKey.channelMax(b5g6r5, 0));
        assertEquals(63.0f, LogicOpKey.channelMax(b5g6r5, 1));
        assertEquals(0.0f, LogicOpKey.channelMax(b5g6r5, 3));
        assertEquals(0, LogicOpFormats.classOf(SDL_GPU_TEXTUREFORMAT_R8G8B8A8_UNORM_SRGB));
        assertEquals(0, LogicOpFormats.classOf(SDL_GPU_TEXTUREFORMAT_R16G16B16A16_FLOAT));
        assertEquals(0, LogicOpFormats.classOf(SDL_GPU_TEXTUREFORMAT_INVALID));
        assertEquals(0.0f, LogicOpKey.channelMax(0, 0));
    }

    @Test
    void destinationSamplersFollowProgramSamplersAfterSdlRemap() {
        final long key = LogicOpKey.withClass(LogicOpKey.withClass(6, 0, LogicOpKey.CLASS_RGBA8), 2, LogicOpKey.CLASS_R16);
        final String pre = SpirvCompiler.preprocess("""
            #version 330 core
            uniform sampler2D tex;
            in vec2 uv;
            layout(location = 2) out vec4 c;
            layout(location = 0) out vec4 a;
            void main() { a = texture(tex, uv); c = vec4(0.25); }
            """, Shaderc.shaderc_fragment_shader, "logicop.frag", SpirvCompiler.Options.vulkanForced460Core());
        assertNotNull(pre);
        assertEquals(List.of("tex", "angelica_LogicOpDst0", "angelica_LogicOpDst2"), sdlSamplers(LogicOpLowering.lower(pre, key, 7)));
    }

    private static List<String> sdlSamplers(String lowered) {
        final ByteBuffer spirv = compileOrFail(lowered, Shaderc.shaderc_fragment_shader);
        try {
            ShaderManager.remapSpirvForSDLGPU(spirv, GL20.GL_FRAGMENT_SHADER);
            return ShaderManager.reflectStage(spirv, ShaderType.FRAGMENT).samplerNames();
        } finally {
            memFree(spirv);
        }
    }

    @Test
    void signedAndIntegerTargetsHaveNoClass() {
        for (int format : SIGNED_AND_INTEGER) assertEquals(0, LogicOpFormats.classOf(format), "SDL format " + format);
    }

    @Test
    void onlySignedAndIntegerTargetsAreReportedAsNotEmulated() {
        for (int format : SIGNED_AND_INTEGER) assertTrue(PixelOps.isSdlFormatSignedOrInteger(format), "SDL format " + format);
        assertFalse(PixelOps.isSdlFormatSignedOrInteger(SDL_GPU_TEXTUREFORMAT_R16G16B16A16_FLOAT));
        assertFalse(PixelOps.isSdlFormatSignedOrInteger(SDL_GPU_TEXTUREFORMAT_R8G8B8A8_UNORM_SRGB));
    }
}
