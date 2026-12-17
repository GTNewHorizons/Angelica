package com.gtnewhorizons.angelica.sdlgpu.glsm;

import com.gtnewhorizons.angelica.sdlgpu.SDLGPUGate;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.lwjgl.opengl.GL31;
import org.lwjgl.opengl.GL43;

import static com.gtnewhorizons.angelica.glsm.backend.BackendManager.RENDER_BACKEND;
import static org.junit.jupiter.api.Assertions.assertEquals;

@Tag("glsm-sdl")
@ExtendWith(GlsmSdlFrameExtension.class)
class GlsmSdlStorageLimitTest {

    @Test
    void limitQueriesAnswerTheProbedStorageLimit() {
        final long limit = SDLGPUGate.device().storageBufferLimit();
        assertEquals(limit / Integer.BYTES, RENDER_BACKEND.getInteger(GL31.GL_MAX_TEXTURE_BUFFER_SIZE), "GL_MAX_TEXTURE_BUFFER_SIZE");
        assertEquals(limit, RENDER_BACKEND.getInteger(GL43.GL_MAX_SHADER_STORAGE_BLOCK_SIZE), "GL_MAX_SHADER_STORAGE_BLOCK_SIZE");
    }
}
