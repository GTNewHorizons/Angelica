package com.gtnewhorizons.angelica.sdlgpu;

import com.gtnewhorizons.angelica.sdlgpu.frame.ContextState;
import com.gtnewhorizons.angelica.spirv.transform.PerFrameBlockInjector;
import org.embeddedt.embeddium.impl.render.chunk.vertex.format.VertexFetchGenerator;
import org.junit.jupiter.api.Test;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL30;
import org.lwjgl.opengl.GL31;
import org.lwjgl.opengl.GL43;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SDLGPUBufferQueryTest {

    @Test
    void fbo0IsTheSwapchainAndReadsAsBack() {
        assertEquals(GL11.GL_BACK, SDLGPURenderBackend.bufferEnum(0, 0));
        assertEquals(GL11.GL_BACK, SDLGPURenderBackend.bufferEnum(0, 3), "FBO 0 has no configurable draw buffer");
        assertEquals(GL11.GL_BACK, SDLGPURenderBackend.bufferEnum(0, -1));
    }

    @Test
    void boundFboReadsAsItsColourAttachment() {
        assertEquals(GL30.GL_COLOR_ATTACHMENT0, SDLGPURenderBackend.bufferEnum(7, 0));
        assertEquals(GL30.GL_COLOR_ATTACHMENT0 + 3, SDLGPURenderBackend.bufferEnum(7, 3));
    }

    @Test
    void emptyDrawBufferListReadsAsNone() {
        assertEquals(GL11.GL_NONE, SDLGPURenderBackend.bufferEnum(7, -1));
    }

    @Test
    void boundTextureReadsTheUnitsSlot() {
        final ContextState st = new ContextState();
        st.boundTextures[0] = 11;
        st.boundTextures[3] = 44;
        assertEquals(11, st.boundTexture(0));
        assertEquals(44, st.boundTexture(3));
    }

    @Test
    void outOfRangeUnitReadsZero() {
        final ContextState st = new ContextState();
        st.boundTextures[0] = 11;
        assertEquals(0, st.boundTexture(-1));
        assertEquals(0, st.boundTexture(st.boundTextures.length));
        assertEquals(0, st.boundTexture(-33984));
    }

    @Test
    void deviceLimitsAreAnswered() {
        final SDLGPURenderBackend backend = new SDLGPURenderBackend();
        assertEquals(1024, backend.deviceLimit(GL20.GL_MAX_VERTEX_UNIFORM_COMPONENTS));
        assertEquals(1024, backend.deviceLimit(GL20.GL_MAX_FRAGMENT_UNIFORM_COMPONENTS));
        assertEquals(256, backend.deviceLimit(GL30.GL_MAX_ARRAY_TEXTURE_LAYERS));
    }

    @Test
    void storageLimitsFallBackToTheVulkanMinimumBeforeTheDeviceIsProbed() {
        final SDLGPURenderBackend backend = new SDLGPURenderBackend();
        assertEquals(1 << 25, backend.deviceLimit(GL31.GL_MAX_TEXTURE_BUFFER_SIZE));
        assertEquals(1 << 27, backend.deviceLimit(GL43.GL_MAX_SHADER_STORAGE_BLOCK_SIZE));
    }

    @Test
    void shaderStorageBindingsStayBelowTheVertexDataBinding() {
        final int bindings = new SDLGPURenderBackend().getInteger(GL43.GL_MAX_SHADER_STORAGE_BUFFER_BINDINGS);
        assertTrue(bindings <= VertexFetchGenerator.VERTEX_DATA_STORAGE_BINDING, "GL_MAX_SHADER_STORAGE_BUFFER_BINDINGS " + bindings + " lets celeritas pull vertices from storage binding " + VertexFetchGenerator.VERTEX_DATA_STORAGE_BINDING + ", which collides with PerFrameBlockInjector.PER_FRAME_BLOCK_BINDING " + PerFrameBlockInjector.PER_FRAME_BLOCK_BINDING);
    }

    @Test
    void shaderStorageBindingsCoverShaderpackSlots() {
        final SDLGPURenderBackend backend = new SDLGPURenderBackend();
        assertEquals(13, backend.getInteger(GL43.GL_MAX_SHADER_STORAGE_BUFFER_BINDINGS), "shaderpack bufferObject.0-12 must fit under GL_MAX_SHADER_STORAGE_BUFFER_BINDINGS");
    }

    @Test
    void nonLimitPnamesAreNotClaimed() {
        final SDLGPURenderBackend backend = new SDLGPURenderBackend();
        assertEquals(-1, backend.deviceLimit(GL11.GL_DRAW_BUFFER));
        assertEquals(-1, backend.deviceLimit(0x1234));
    }

    @Test
    void capabilityOverridesDescribeSdlGpu() {
        final SDLGPURenderBackend backend = new SDLGPURenderBackend();
        assertTrue(backend.requiresSpirvShaders());
        assertTrue(backend.requiresSamplerAliasDedup());
        assertTrue(backend.requiresLocalZeroInit());
        assertFalse(backend.supportsGraphicsStageStorageWrites());
        assertFalse(backend.supportsIntegerTextureSampling());
        assertTrue(backend.wantsPerFrameUniformBlocks());
        assertFalse(backend.isOpenGL());
        assertEquals(List.of("IS_ANGELICA_SDLGPU"), backend.shaderPackMacros());
        assertTrue(backend.hidesMacOsFromShaderPacks());
        assertTrue(backend.prefersUnorderedBufferWrites());
        assertTrue(backend.bufferTexturesAreStorageBuffers());
        assertFalse(backend.supportsOcclusionQueries());
    }
}
