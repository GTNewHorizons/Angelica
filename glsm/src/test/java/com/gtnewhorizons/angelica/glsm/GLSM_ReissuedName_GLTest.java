package com.gtnewhorizons.angelica.glsm;

import org.junit.jupiter.api.Test;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL13;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL30;
import org.lwjgl.opengl.GL33;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

@GLCoreTest
class GLSM_ReissuedName_GLTest {

    private static final String STALE = "the driver refused the stale bind, so this one must reach it";

    @Test
    void aFramebufferBindsAfterAStaleBindOfItsName() {
        final int stale = GLSMFramebuffer.glGenFramebuffers();
        GLSMFramebuffer.glDeleteFramebuffers(stale);
        GLSMFramebuffer.glBindFramebuffer(GL30.GL_FRAMEBUFFER, stale);
        GlTestSupport.drainGlsmErrors();
        final int framebuffer = GLSMFramebuffer.glGenFramebuffers();
        try {
            assumeTrue(framebuffer == stale, "the driver does not reissue framebuffer names");
            GLSMFramebuffer.glBindFramebuffer(GL30.GL_FRAMEBUFFER, framebuffer);
            assertEquals(framebuffer, GL11.glGetInteger(GL30.GL_DRAW_FRAMEBUFFER_BINDING), STALE);
            assertEquals(framebuffer, GL11.glGetInteger(GL30.GL_READ_FRAMEBUFFER_BINDING), STALE);
        } finally {
            GLSMFramebuffer.glBindFramebuffer(GL30.GL_FRAMEBUFFER, 0);
            GLSMFramebuffer.glDeleteFramebuffers(framebuffer);
        }
    }

    @Test
    void aFramebufferStartsWithoutTheAttachmentsOfAStaleBind() {
        final int stale = GLSMFramebuffer.glGenFramebuffers();
        final int texture = GLSMTextures.glGenTextures();
        GLSMFramebuffer.glDeleteFramebuffers(stale);
        GLSMFramebuffer.glBindFramebuffer(GL30.GL_FRAMEBUFFER, stale);
        GLSMFramebuffer.glFramebufferTexture2D(GL30.GL_FRAMEBUFFER, GL30.GL_COLOR_ATTACHMENT0, GL11.GL_TEXTURE_2D, texture, 0);
        GlTestSupport.drainGlsmErrors();
        final int framebuffer = GLSMFramebuffer.glGenFramebuffers();
        try {
            assumeTrue(framebuffer == stale, "the driver does not reissue framebuffer names");
            assertFalse(GLStateManager.ctx().framebufferTextures.containsKey(framebuffer), "attachments");
            assertFalse(GLStateManager.ctx().framebufferStates.containsKey(framebuffer), "draw and read buffers");
        } finally {
            GLSMFramebuffer.glBindFramebuffer(GL30.GL_FRAMEBUFFER, 0);
            GLSMFramebuffer.glDeleteFramebuffers(framebuffer);
            GLSMTextures.glDeleteTextures(texture);
        }
    }

    @Test
    void aVertexArrayBindsWithoutStateAfterAStaleBindOfItsName() {
        final int stale = GLSMVertexInput.glGenVertexArrays();
        GLSMVertexInput.glDeleteVertexArrays(stale);
        GLSMVertexInput.glBindVertexArray(stale);
        GlTestSupport.drainGlsmErrors();
        final int array = GLSMVertexInput.glGenVertexArrays();
        try {
            assumeTrue(array == stale, "the driver does not reissue vertex array names");
            final boolean hasStaleState = GLStateManager.ctx().vaos.vaoMap.containsKey(array);
            GLSMVertexInput.glBindVertexArray(array);
            assertEquals(array, GL11.glGetInteger(GL30.GL_VERTEX_ARRAY_BINDING), STALE);
            assertFalse(hasStaleState, "state of the stale bind");
        } finally {
            GLSMVertexInput.glBindVertexArray(0);
            GLSMVertexInput.glDeleteVertexArrays(array);
        }
    }

    @Test
    void aProgramBindsAfterAStaleUseOfItsName() {
        final int stale = GLSMPrograms.glCreateProgram();
        GLSMPrograms.glDeleteProgram(stale);
        GLSMPrograms.glUseProgram(stale);
        GlTestSupport.drainGlsmErrors();
        final int program = GLSMPrograms.glCreateProgram();
        try {
            assumeTrue(program == stale, "the driver does not reissue program names");
            final int vertex = GlTestSupport.compile(GL20.GL_VERTEX_SHADER, "#version 330 core\nvoid main() { gl_Position = vec4(0.0); }");
            final int fragment = GlTestSupport.compile(GL20.GL_FRAGMENT_SHADER, "#version 330 core\nout vec4 color;\nvoid main() { color = vec4(1.0); }");
            GLSMPrograms.glAttachShader(program, vertex);
            GLSMPrograms.glAttachShader(program, fragment);
            GLSMPrograms.glLinkProgram(program);
            GLSMPrograms.glDeleteShader(vertex);
            GLSMPrograms.glDeleteShader(fragment);
            GLSMPrograms.glUseProgram(program);
            assertEquals(program, GL11.glGetInteger(GL20.GL_CURRENT_PROGRAM), STALE);
        } finally {
            GLSMPrograms.glUseProgram(0);
            GLSMPrograms.glDeleteProgram(program);
        }
    }

    @Test
    void aSamplerBindsAfterAStaleBindOfItsName() {
        assumeTrue(RenderSystem.supportsSamplerObjects());
        GLSMTextures.glActiveTexture(GL13.GL_TEXTURE0);
        final int stale = GLSMTextures.glGenSamplers();
        GLSMTextures.glDeleteSamplers(stale);
        GLSMTextures.glBindSampler(0, stale);
        GlTestSupport.drainGlsmErrors();
        final int sampler = GLSMTextures.glGenSamplers();
        try {
            assumeTrue(sampler == stale, "the driver does not reissue sampler names");
            GLSMTextures.glBindSampler(0, sampler);
            assertEquals(sampler, GL11.glGetInteger(GL33.GL_SAMPLER_BINDING), STALE);
        } finally {
            GLSMTextures.glBindSampler(0, 0);
            GLSMTextures.glDeleteSamplers(sampler);
        }
    }
}
