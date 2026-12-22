package com.gtnewhorizons.angelica.sdlgpu.glsm;

import com.gtnewhorizons.angelica.glsm.GLSMAttribStack;
import com.gtnewhorizons.angelica.glsm.GLSMBuffers;
import com.gtnewhorizons.angelica.glsm.GLSMPrograms;
import com.gtnewhorizons.angelica.glsm.GLSMTextures;
import com.gtnewhorizons.angelica.glsm.GLSMVertexInput;
import com.gtnewhorizons.angelica.glsm.GlTestSupport;
import com.gtnewhorizons.angelica.glsm.StateSet;
import com.gtnewhorizons.angelica.glsm.stacks.RetainedState;
import com.gtnewhorizons.angelica.glsm.testutil.Reflect;
import com.gtnewhorizons.angelica.sdlgpu.resource.FormatMap;
import com.gtnewhorizons.angelica.sdlgpu.resource.ResourceManager;
import com.gtnewhorizons.angelica.sdlgpu.shader.ShaderManager;
import it.unimi.dsi.fastutil.longs.Long2ObjectMap;
import it.unimi.dsi.fastutil.longs.LongList;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL12;
import org.lwjgl.opengl.GL13;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL30;
import org.lwjgl.opengl.GL31;
import org.lwjgl.opengl.GL40;
import org.lwjgl.opengl.GL43;

import static com.gtnewhorizons.angelica.glsm.backend.BackendManager.RENDER_BACKEND;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

@Tag("glsm-sdl")
@ExtendWith(GlsmSdlFrameExtension.class)
class GlsmSdlTextureBindingQueryTest {

    @Test
    void everyBindingQueryReadsThePerUnitSlot() {
        GLSMTextures.glActiveTexture(GL13.GL_TEXTURE3);
        final int tex = GLSMTextures.glGenTextures();
        try {
            GLSMTextures.glBindTexture(GL12.GL_TEXTURE_3D, tex);
            assertEquals(tex, RENDER_BACKEND.getInteger(GL11.GL_TEXTURE_BINDING_2D), "GL_TEXTURE_BINDING_2D");
            assertEquals(tex, RENDER_BACKEND.getInteger(GL11.GL_TEXTURE_BINDING_1D), "GL_TEXTURE_BINDING_1D");
            assertEquals(tex, RENDER_BACKEND.getInteger(GL12.GL_TEXTURE_BINDING_3D), "GL_TEXTURE_BINDING_3D");
            assertEquals(tex, RENDER_BACKEND.getInteger(GL13.GL_TEXTURE_BINDING_CUBE_MAP), "GL_TEXTURE_BINDING_CUBE_MAP");
            assertEquals(tex, RENDER_BACKEND.getInteger(GL30.GL_TEXTURE_BINDING_1D_ARRAY), "GL_TEXTURE_BINDING_1D_ARRAY");
            assertEquals(tex, RENDER_BACKEND.getInteger(GL30.GL_TEXTURE_BINDING_2D_ARRAY), "GL_TEXTURE_BINDING_2D_ARRAY");
            assertEquals(tex, RENDER_BACKEND.getInteger(GL31.GL_TEXTURE_BINDING_RECTANGLE), "GL_TEXTURE_BINDING_RECTANGLE");
            assertEquals(tex, RENDER_BACKEND.getInteger(GL40.GL_TEXTURE_BINDING_CUBE_MAP_ARRAY), "GL_TEXTURE_BINDING_CUBE_MAP_ARRAY");
        } finally {
            GLSMTextures.glBindTexture(GL12.GL_TEXTURE_3D, 0);
            GLSMTextures.glActiveTexture(GL13.GL_TEXTURE0);
            GLSMTextures.glDeleteTextures(tex);
        }
    }

    @Test
    void deletingATextureBesideTheLastTargetKeepsTheLastTargetBound() {
        GLSMTextures.glActiveTexture(GL13.GL_TEXTURE3);
        final int t2d = GLSMTextures.glGenTextures();
        final int t3d = GLSMTextures.glGenTextures();
        try {
            GLSMTextures.glBindTexture(GL11.GL_TEXTURE_2D, t2d);
            GLSMTextures.glBindTexture(GL12.GL_TEXTURE_3D, t3d);
            GLSMTextures.glDeleteTextures(t2d);
            assertEquals(t3d, RENDER_BACKEND.getInteger(GL12.GL_TEXTURE_BINDING_3D), "the unit must still hold the last-bound 3D texture");
        } finally {
            GLSMTextures.glBindTexture(GL12.GL_TEXTURE_3D, 0);
            GLSMTextures.glActiveTexture(GL13.GL_TEXTURE0);
            GLSMTextures.glDeleteTextures(t3d);
        }
    }

    @Test
    void popAttribRestoresALastTargetOnlyChange() {
        GLSMTextures.glActiveTexture(GL13.GL_TEXTURE3);
        final int t2d = GLSMTextures.glGenTextures();
        final int t3d = GLSMTextures.glGenTextures();
        try {
            GLSMTextures.glBindTexture(GL12.GL_TEXTURE_3D, t3d);
            GLSMTextures.glBindTexture(GL11.GL_TEXTURE_2D, t2d);
            GLSMAttribStack.glPushAttrib(GL11.GL_TEXTURE_BIT);
            GLSMTextures.glBindTexture(GL12.GL_TEXTURE_3D, t3d);
            assertEquals(t3d, RENDER_BACKEND.getInteger(GL11.GL_TEXTURE_BINDING_2D), "setup: the unit holds the 3D texture");
            GLSMAttribStack.glPopAttrib();
            assertEquals(t2d, RENDER_BACKEND.getInteger(GL11.GL_TEXTURE_BINDING_2D), "the pop must rebind the 2D last target");
        } finally {
            unbind2DAnd3D(t2d, t3d);
        }
    }

    @Test
    void retainedApplyRestoresALastTargetOnlyChange() {
        GLSMTextures.glActiveTexture(GL13.GL_TEXTURE3);
        final int t2d = GLSMTextures.glGenTextures();
        final int t3d = GLSMTextures.glGenTextures();
        final RetainedState retained = new RetainedState();
        try {
            GLSMTextures.glBindTexture(GL12.GL_TEXTURE_3D, t3d);
            GLSMTextures.glBindTexture(GL11.GL_TEXTURE_2D, t2d);
            final int depth = GLSMAttribStack.pushState(StateSet.forMask(GL11.GL_ALL_ATTRIB_BITS));
            GLSMTextures.glBindTexture(GL12.GL_TEXTURE_3D, t3d);
            GLSMAttribStack.retainModifiedState(depth, retained);
            GLSMAttribStack.popStateTo(depth);
            assertEquals(t2d, RENDER_BACKEND.getInteger(GL11.GL_TEXTURE_BINDING_2D), "setup: the pop rebinds the 2D last target");
            GLSMAttribStack.applyRetainedState(retained);
            assertEquals(t3d, RENDER_BACKEND.getInteger(GL11.GL_TEXTURE_BINDING_2D), "the retained apply must rebind the 3D last target");
        } finally {
            unbind2DAnd3D(t2d, t3d);
        }
    }

    private static void unbind2DAnd3D(int t2d, int t3d) {
        GLSMTextures.glBindTexture(GL12.GL_TEXTURE_3D, 0);
        GLSMTextures.glBindTexture(GL11.GL_TEXTURE_2D, 0);
        GLSMTextures.glActiveTexture(GL13.GL_TEXTURE0);
        GLSMTextures.glDeleteTextures(t2d);
        GLSMTextures.glDeleteTextures(t3d);
    }

    @Test
    void bufferTextureBindingKeepsTheUnitSamplerBindingAndAnswersAttachmentQueries() {
        GLSMTextures.glActiveTexture(GL13.GL_TEXTURE3);
        final int tex2d = GLSMTextures.glGenTextures();
        final int tbo = GLSMTextures.glGenTextures();
        final int buffer = GLSMBuffers.glGenBuffers();
        try {
            GLSMBuffers.glBindBuffer(GL31.GL_TEXTURE_BUFFER, buffer);
            GLSMBuffers.glBufferData(GL31.GL_TEXTURE_BUFFER, 64L, GL15.GL_STATIC_DRAW);
            GLSMTextures.glBindTexture(GL11.GL_TEXTURE_2D, tex2d);
            GLSMTextures.glBindTexture(GL31.GL_TEXTURE_BUFFER, tbo);
            assertEquals(tbo, RENDER_BACKEND.getInteger(GL31.GL_TEXTURE_BINDING_BUFFER), "GL_TEXTURE_BINDING_BUFFER");
            assertEquals(tex2d, RENDER_BACKEND.getInteger(GL11.GL_TEXTURE_BINDING_2D), "a buffer-texture bind must not displace the unit's sampled texture");

            GLSMTextures.glTexBuffer(GL31.GL_TEXTURE_BUFFER, GL30.GL_R32UI, buffer);
            assertEquals(buffer, GLSMTextures.glGetTexLevelParameteri(GL31.GL_TEXTURE_BUFFER, 0, GL31.GL_TEXTURE_BUFFER_DATA_STORE_BINDING), "GLSM data store binding");
            assertEquals(GL30.GL_R32UI, GLSMTextures.glGetTexLevelParameteri(GL31.GL_TEXTURE_BUFFER, 0, GL11.GL_TEXTURE_INTERNAL_FORMAT), "GLSM internal format");
            assertEquals(buffer, RENDER_BACKEND.getTexLevelParameteri(GL31.GL_TEXTURE_BUFFER, 0, GL31.GL_TEXTURE_BUFFER_DATA_STORE_BINDING), "backend data store binding");
            assertEquals(16, RENDER_BACKEND.getTexLevelParameteri(GL31.GL_TEXTURE_BUFFER, 0, GL11.GL_TEXTURE_WIDTH), "backend texel count");
            assertEquals(64, RENDER_BACKEND.getTexLevelParameteri(GL31.GL_TEXTURE_BUFFER, 0, GL43.GL_TEXTURE_BUFFER_SIZE), "GL_TEXTURE_BUFFER_SIZE");
            assertEquals(0, RENDER_BACKEND.getTexLevelParameteri(GL31.GL_TEXTURE_BUFFER, 0, GL43.GL_TEXTURE_BUFFER_OFFSET), "GL_TEXTURE_BUFFER_OFFSET");
            assertThrows(UnsupportedOperationException.class, () -> RENDER_BACKEND.getTexLevelParameteri(GL31.GL_TEXTURE_BUFFER, 0, GL11.GL_TEXTURE_RED_SIZE));

            GLSMBuffers.glDeleteBuffers(buffer);
            assertEquals(buffer, GLSMTextures.glGetTexLevelParameteri(GL31.GL_TEXTURE_BUFFER, 0, GL31.GL_TEXTURE_BUFFER_DATA_STORE_BINDING), "GLSM data store binding after the buffer's delete");
            assertEquals(buffer, RENDER_BACKEND.getTexLevelParameteri(GL31.GL_TEXTURE_BUFFER, 0, GL31.GL_TEXTURE_BUFFER_DATA_STORE_BINDING), "backend data store binding after the buffer's delete");
            assertEquals(64, RENDER_BACKEND.getTexLevelParameteri(GL31.GL_TEXTURE_BUFFER, 0, GL43.GL_TEXTURE_BUFFER_SIZE), "the attached store keeps its size after the buffer's delete");
            assertFalse(RENDER_BACKEND.isBuffer(buffer), "the deleted name is no longer a buffer");
        } finally {
            GLSMTextures.glBindTexture(GL31.GL_TEXTURE_BUFFER, 0);
            GLSMTextures.glBindTexture(GL11.GL_TEXTURE_2D, 0);
            GLSMTextures.glActiveTexture(GL13.GL_TEXTURE0);
            GLSMTextures.glDeleteTextures(tbo);
            GLSMTextures.glDeleteTextures(tex2d);
            GLSMBuffers.glBindBuffer(GL31.GL_TEXTURE_BUFFER, 0);
            GLSMBuffers.glDeleteBuffers(buffer);
        }
    }

    @Test
    void bufferTextureAttachesBuffersOfEveryTargetButUniformShadows() {
        GLSMTextures.glActiveTexture(GL13.GL_TEXTURE4);
        final int tbo = GLSMTextures.glGenTextures();
        final int attached = GLSMBuffers.glGenBuffers();
        final int[] otherTargets = { GL15.GL_ARRAY_BUFFER, GL31.GL_COPY_WRITE_BUFFER, GL40.GL_DRAW_INDIRECT_BUFFER };
        final int[] others = new int[otherTargets.length];
        final int uniform = GLSMBuffers.glGenBuffers();
        try {
            GLSMBuffers.glBindBuffer(GL31.GL_TEXTURE_BUFFER, attached);
            GLSMBuffers.glBufferData(GL31.GL_TEXTURE_BUFFER, 64L, GL15.GL_STATIC_DRAW);
            for (int i = 0; i < others.length; i++) {
                others[i] = GLSMBuffers.glGenBuffers();
                GLSMBuffers.glBindBuffer(otherTargets[i], others[i]);
                GLSMBuffers.glBufferData(otherTargets[i], 64L, GL15.GL_STATIC_DRAW);
            }
            GLSMBuffers.glBindBuffer(GL31.GL_UNIFORM_BUFFER, uniform);
            GLSMBuffers.glBufferData(GL31.GL_UNIFORM_BUFFER, 64L, GL15.GL_STATIC_DRAW);
            GLSMTextures.glBindTexture(GL31.GL_TEXTURE_BUFFER, tbo);

            for (int i = 0; i < others.length; i++) {
                GLSMTextures.glTexBuffer(GL31.GL_TEXTURE_BUFFER, GL30.GL_R32UI, others[i]);
                assertAttached(others[i], 64, otherTargets[i]);
            }
            GLSMTextures.glTexBuffer(GL31.GL_TEXTURE_BUFFER, GL30.GL_R32UI, attached);
            final UnsupportedOperationException e = assertThrows(UnsupportedOperationException.class, () -> GLSMTextures.glTexBuffer(GL31.GL_TEXTURE_BUFFER, GL30.GL_R32UI, uniform));
            assertTrue(e.getMessage().contains("allocate it through GL_TEXTURE_BUFFER"), e.getMessage());
            assertThrows(UnsupportedOperationException.class, () -> GLSMTextures.glTexBuffer(GL31.GL_TEXTURE_BUFFER, GL11.GL_RGBA8, attached));
            assertEquals(attached, RENDER_BACKEND.getTexLevelParameteri(GL31.GL_TEXTURE_BUFFER, 0, GL31.GL_TEXTURE_BUFFER_DATA_STORE_BINDING), "a rejected buffer must not displace the attached one");

            GLSMBuffers.glBindBuffer(GL15.GL_ARRAY_BUFFER, attached);
            RENDER_BACKEND.namedBufferData(attached, 128L, GL15.GL_STATIC_DRAW);
            assertAttached(attached, 128, GL31.GL_TEXTURE_BUFFER);
            RENDER_BACKEND.namedBufferData(attached, BufferUtils.createByteBuffer(256), GL15.GL_STATIC_DRAW);
            assertAttached(attached, 256, GL31.GL_TEXTURE_BUFFER);
            RENDER_BACKEND.bufferData(GL15.GL_ARRAY_BUFFER, 512L, GL15.GL_STATIC_DRAW);
            assertAttached(attached, 512, GL15.GL_ARRAY_BUFFER);
            RENDER_BACKEND.bufferData(GL31.GL_TEXTURE_BUFFER, 64L, GL15.GL_STATIC_DRAW);
            assertAttached(attached, 64, GL31.GL_TEXTURE_BUFFER);
            RENDER_BACKEND.bufferData(GL15.GL_ARRAY_BUFFER, BufferUtils.createByteBuffer(128), GL15.GL_STATIC_DRAW);
            assertAttached(attached, 128, GL15.GL_ARRAY_BUFFER);

            GLSMBuffers.glBindBuffer(GL31.GL_UNIFORM_BUFFER, attached);
            assertThrows(UnsupportedOperationException.class, () -> RENDER_BACKEND.bufferData(GL31.GL_UNIFORM_BUFFER, 256L, GL15.GL_STATIC_DRAW));
            assertThrows(UnsupportedOperationException.class, () -> RENDER_BACKEND.bufferData(GL31.GL_UNIFORM_BUFFER, BufferUtils.createByteBuffer(256), GL15.GL_STATIC_DRAW));
            assertAttached(attached, 128, GL15.GL_ARRAY_BUFFER);

            GLSMTextures.glBindTexture(GL31.GL_TEXTURE_BUFFER, 0);
            GLSMTextures.glTexBuffer(GL31.GL_TEXTURE_BUFFER, GL30.GL_R32UI, attached);
            assertEquals(0, RENDER_BACKEND.getTexLevelParameteri(GL31.GL_TEXTURE_BUFFER, 0, GL31.GL_TEXTURE_BUFFER_DATA_STORE_BINDING), "texture 0 must not receive the store");
        } finally {
            GLSMTextures.glBindTexture(GL31.GL_TEXTURE_BUFFER, 0);
            GLSMTextures.glActiveTexture(GL13.GL_TEXTURE0);
            GLSMTextures.glDeleteTextures(tbo);
            GLSMBuffers.glBindBuffer(GL31.GL_TEXTURE_BUFFER, 0);
            GLSMBuffers.glDeleteBuffers(attached);
            for (int i = 0; i < others.length; i++) {
                GLSMBuffers.glBindBuffer(otherTargets[i], 0);
                GLSMBuffers.glDeleteBuffers(others[i]);
            }
            GLSMBuffers.glBindBuffer(GL31.GL_UNIFORM_BUFFER, 0);
            GLSMBuffers.glDeleteBuffers(uniform);
        }
    }

    private static void assertAttached(int buffer, int size, int target) {
        assertEquals(buffer, RENDER_BACKEND.getTexLevelParameteri(GL31.GL_TEXTURE_BUFFER, 0, GL31.GL_TEXTURE_BUFFER_DATA_STORE_BINDING), "the respecified buffer stays attached");
        assertEquals(size, RENDER_BACKEND.getTexLevelParameteri(GL31.GL_TEXTURE_BUFFER, 0, GL43.GL_TEXTURE_BUFFER_SIZE), "the attachment follows the new store");
        final int expected = FormatMap.mapBufferUsage(target) | FormatMap.mapBufferUsage(GL31.GL_TEXTURE_BUFFER);
        assertEquals(expected, GlsmSdlHeadlessRig.resourceManager().getBufferUsage(buffer) & expected, "the new store serves both its target and the buffer texture");
    }

    @ParameterizedTest(name = "store={0} attached before the map={1} map={2}")
    @CsvSource({ GL31.GL_TEXTURE_BUFFER + ", false, " + GL15.GL_ARRAY_BUFFER, GL43.GL_SHADER_STORAGE_BUFFER + ", true, " + GL15.GL_ARRAY_BUFFER, GL43.GL_SHADER_STORAGE_BUFFER + ", false, " + GL31.GL_UNIFORM_BUFFER })
    void invalidatingMapKeepsATextureBufferAttachable(int target, boolean attachedBefore, int mapTarget) {
        GLSMTextures.glActiveTexture(GL13.GL_TEXTURE4);
        final int tbo = GLSMTextures.glGenTextures();
        final int buffer = GLSMBuffers.glGenBuffers();
        try {
            GLSMBuffers.glBindBuffer(target, buffer);
            GLSMBuffers.glBufferData(target, 64L, GL15.GL_STATIC_DRAW);
            GLSMTextures.glBindTexture(GL31.GL_TEXTURE_BUFFER, tbo);
            if (attachedBefore) GLSMTextures.glTexBuffer(GL31.GL_TEXTURE_BUFFER, GL30.GL_R32UI, buffer);
            GLSMBuffers.glBindBuffer(mapTarget, buffer);
            assertNotNull(RENDER_BACKEND.mapBufferRange(mapTarget, 0L, 64L, GL30.GL_MAP_WRITE_BIT | GL30.GL_MAP_INVALIDATE_BUFFER_BIT));
            assertTrue(RENDER_BACKEND.unmapBuffer(mapTarget));
            GLSMTextures.glTexBuffer(GL31.GL_TEXTURE_BUFFER, GL30.GL_R32UI, buffer);
            assertEquals(buffer, RENDER_BACKEND.getTexLevelParameteri(GL31.GL_TEXTURE_BUFFER, 0, GL31.GL_TEXTURE_BUFFER_DATA_STORE_BINDING), "the replaced store keeps its usage");
        } finally {
            GLSMTextures.glBindTexture(GL31.GL_TEXTURE_BUFFER, 0);
            GLSMTextures.glActiveTexture(GL13.GL_TEXTURE0);
            GLSMTextures.glDeleteTextures(tbo);
            GLSMBuffers.glBindBuffer(mapTarget, 0);
            GLSMBuffers.glBindBuffer(target, 0);
            GLSMBuffers.glDeleteBuffers(buffer);
        }
    }

    @Test
    void storeOrphanedByASecondDeleteReturnsToThePool() {
        final ResourceManager resources = GlsmSdlHeadlessRig.resourceManager();
        final int tbo = GLSMTextures.glGenTextures();
        final int buffer = GLSMBuffers.glGenBuffers();
        final int vao = GLSMVertexInput.glGenVertexArrays();
        try {
            GLSMTextures.glBindTexture(GL31.GL_TEXTURE_BUFFER, tbo);
            GLSMBuffers.glBindBuffer(GL31.GL_TEXTURE_BUFFER, buffer);
            GLSMBuffers.glBufferData(GL31.GL_TEXTURE_BUFFER, 64L, GL15.GL_STATIC_DRAW);
            GLSMTextures.glTexBuffer(GL31.GL_TEXTURE_BUFFER, GL30.GL_R32UI, buffer);
            final long first = resources.getBufferHandle(buffer);

            GLSMVertexInput.glBindVertexArray(vao);
            GLSMBuffers.glBindBuffer(GL15.GL_ELEMENT_ARRAY_BUFFER, buffer);
            GLSMVertexInput.glBindVertexArray(0);
            GLSMBuffers.glDeleteBuffers(buffer);
            GLSMVertexInput.glBindVertexArray(vao);
            GLSMBuffers.glBufferData(GL15.GL_ELEMENT_ARRAY_BUFFER, 64L, GL15.GL_STATIC_DRAW);
            final long second = resources.getBufferHandle(buffer);
            assertNotEquals(0L, second, "a VAO that was not current at the delete still binds the name");
            GLSMBuffers.glDeleteBuffers(buffer);

            assertEquals(second, resources.getTextureStoreHandle(buffer), "the texture keeps the newer store");
            final Long2ObjectMap<Object> pool = Reflect.get(resources, "gpuBufferPool");
            assertTrue(pool.values().stream().anyMatch(bucket -> Reflect.<LongList>get(bucket, "handles").contains(first)), "the displaced store must return to the pool");
        } finally {
            GLSMVertexInput.glBindVertexArray(0);
            GLSMVertexInput.glDeleteVertexArrays(vao);
            GLSMTextures.glBindTexture(GL31.GL_TEXTURE_BUFFER, 0);
            GLSMTextures.glDeleteTextures(tbo);
        }
    }

    @Test
    void floatAndIntBufferTexturesAreRejectedBeforeSpirv() {
        final ShaderManager shaders = Reflect.get(RENDER_BACKEND, "shaderManager");
        for (String type : new String[] { "samplerBuffer", "isamplerBuffer" }) {
            final String source = "#version 330 core\nuniform " + type + " records;\nout vec4 color;\nvoid main() { color = vec4(texelFetch(records, 0)); }\n";
            final UnsupportedOperationException e = assertThrows(UnsupportedOperationException.class, () -> GlTestSupport.compile(GL20.GL_FRAGMENT_SHADER, source));
            assertTrue(e.getMessage().contains(type + " records"), e.getMessage());

            final String unused = "#version 330 core\nuniform " + type + " records;\n#define READ texelFetch(records, 0)\nout vec4 color;\nvoid main() { color = vec4(1.0); }\n";
            final int program = GlTestSupport.program(GlTestSupport.TRIVIAL_VS, unused);
            try {
                assertEquals(0, shaders.getProgram(program).fragment.resources.numSamplers(), "the unused " + type + " must be stripped");
            } finally {
                GLSMPrograms.glDeleteProgram(program);
            }
        }
    }

    @Test
    void bufferTextureQueriesAnswerTheAttachedFormat() {
        GLSMTextures.glActiveTexture(GL13.GL_TEXTURE4);
        final int tbo = GLSMTextures.glGenTextures();
        final int buffer = GLSMBuffers.glGenBuffers();
        try {
            GLSMBuffers.glBindBuffer(GL31.GL_TEXTURE_BUFFER, buffer);
            GLSMBuffers.glBufferData(GL31.GL_TEXTURE_BUFFER, 64L, GL15.GL_STATIC_DRAW);
            GLSMTextures.glBindTexture(GL31.GL_TEXTURE_BUFFER, tbo);

            GLSMTextures.glTexBuffer(GL31.GL_TEXTURE_BUFFER, GL30.GL_RGBA32UI, buffer);
            assertEquals(GL30.GL_RGBA32UI, RENDER_BACKEND.getTexLevelParameteri(GL31.GL_TEXTURE_BUFFER, 0, GL11.GL_TEXTURE_INTERNAL_FORMAT), "backend internal format");
            assertEquals(4, RENDER_BACKEND.getTexLevelParameteri(GL31.GL_TEXTURE_BUFFER, 0, GL11.GL_TEXTURE_WIDTH), "16-byte texels");

            GLSMTextures.glTexBuffer(GL31.GL_TEXTURE_BUFFER, GL30.GL_RG32UI, buffer);
            assertEquals(GL30.GL_RG32UI, RENDER_BACKEND.getTexLevelParameteri(GL31.GL_TEXTURE_BUFFER, 0, GL11.GL_TEXTURE_INTERNAL_FORMAT), "a re-attach replaces the format");
            assertEquals(8, RENDER_BACKEND.getTexLevelParameteri(GL31.GL_TEXTURE_BUFFER, 0, GL11.GL_TEXTURE_WIDTH), "8-byte texels");

            final UnsupportedOperationException e = assertThrows(UnsupportedOperationException.class, () -> RENDER_BACKEND.texBuffer(GL31.GL_TEXTURE_BUFFER, GL30.GL_RGBA32F, buffer));
            assertTrue(e.getMessage().contains("GL_RGBA32UI"), e.getMessage());
            assertEquals(GL30.GL_RG32UI, RENDER_BACKEND.getTexLevelParameteri(GL31.GL_TEXTURE_BUFFER, 0, GL11.GL_TEXTURE_INTERNAL_FORMAT), "a rejected format keeps the attachment");
        } finally {
            GLSMTextures.glBindTexture(GL31.GL_TEXTURE_BUFFER, 0);
            GLSMTextures.glActiveTexture(GL13.GL_TEXTURE0);
            GLSMTextures.glDeleteTextures(tbo);
            GLSMBuffers.glBindBuffer(GL31.GL_TEXTURE_BUFFER, 0);
            GLSMBuffers.glDeleteBuffers(buffer);
        }
    }

    @Test
    void texBufferRangeAttachesOnlyTheWholeBuffer() {
        GLSMTextures.glActiveTexture(GL13.GL_TEXTURE4);
        final int tbo = GLSMTextures.glGenTextures();
        final int buffer = GLSMBuffers.glGenBuffers();
        try {
            GLSMBuffers.glBindBuffer(GL31.GL_TEXTURE_BUFFER, buffer);
            GLSMBuffers.glBufferData(GL31.GL_TEXTURE_BUFFER, 64L, GL15.GL_STATIC_DRAW);
            GLSMTextures.glBindTexture(GL31.GL_TEXTURE_BUFFER, tbo);

            assertThrows(UnsupportedOperationException.class, () -> RENDER_BACKEND.texBufferRange(GL31.GL_TEXTURE_BUFFER, GL30.GL_R32UI, buffer, 16L, 48L));
            assertThrows(UnsupportedOperationException.class, () -> RENDER_BACKEND.texBufferRange(GL31.GL_TEXTURE_BUFFER, GL30.GL_R32UI, buffer, 0L, 32L));
            assertEquals(0, RENDER_BACKEND.getTexLevelParameteri(GL31.GL_TEXTURE_BUFFER, 0, GL31.GL_TEXTURE_BUFFER_DATA_STORE_BINDING), "a rejected range must not attach");

            RENDER_BACKEND.texBufferRange(GL31.GL_TEXTURE_BUFFER, GL30.GL_R32UI, buffer, 0L, 64L);
            assertEquals(buffer, RENDER_BACKEND.getTexLevelParameteri(GL31.GL_TEXTURE_BUFFER, 0, GL31.GL_TEXTURE_BUFFER_DATA_STORE_BINDING), "the whole buffer attaches");
        } finally {
            GLSMTextures.glBindTexture(GL31.GL_TEXTURE_BUFFER, 0);
            GLSMTextures.glActiveTexture(GL13.GL_TEXTURE0);
            GLSMTextures.glDeleteTextures(tbo);
            GLSMBuffers.glBindBuffer(GL31.GL_TEXTURE_BUFFER, 0);
            GLSMBuffers.glDeleteBuffers(buffer);
        }
    }
}
