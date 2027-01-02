package com.gtnewhorizons.angelica.glsm.ffp;

import com.gtnewhorizons.angelica.glsm.GLCoreTest;
import com.gtnewhorizons.angelica.glsm.GLSMFog;
import com.gtnewhorizons.angelica.glsm.GLSMMatrices;
import com.gtnewhorizons.angelica.glsm.GLStateManager;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL30;
import org.lwjgl.opengl.NVFogDistance;

import java.nio.ByteBuffer;
import java.nio.FloatBuffer;

import static org.junit.jupiter.api.Assertions.assertEquals;

@GLCoreTest
class FogDistanceGLTest {

    private static final int WIDTH = 65;

    /** Like a beacon beam, both ends are past the fog end and the middle is in front of the camera. */
    @ParameterizedTest
    @CsvSource({ NVFogDistance.GL_EYE_RADIAL_NV + ",0", NVFogDistance.GL_EYE_PLANE_ABSOLUTE_NV + ",255" })
    void longQuadIsFoggedPerFragment(int distanceMode, int ends) {
        GLSMMatrices.glMatrixMode(GL11.GL_PROJECTION);
        GLSMMatrices.glPushMatrix();
        GLSMMatrices.glLoadIdentity();
        GLSMMatrices.glOrtho(-100.0, 100.0, -1.0, 1.0, 0.0, 10.0);
        GLSMMatrices.glMatrixMode(GL11.GL_MODELVIEW);
        GLSMMatrices.glPushMatrix();
        GLSMMatrices.glLoadIdentity();
        GLSMFog.enableFog();
        GLSMFog.glFogi(GL11.GL_FOG_MODE, GL11.GL_LINEAR);
        GLSMFog.glFogf(GL11.GL_FOG_START, 10.0f);
        GLSMFog.glFogf(GL11.GL_FOG_END, 20.0f);
        GLSMFog.glFogi(NVFogDistance.GL_FOG_DISTANCE_MODE_NV, distanceMode);
        GLSMFog.fogColor(0.0f, 0.0f, 0.0f, 1.0f);

        final VertexKey vk = VertexKey.fromState(false, false, false, false, 0);
        final FragmentKey fk = FragmentKey.fromState();
        final Program program = Program.create(vk, fk, VertexShaderGenerator.generate(vk), FragmentShaderGenerator.generate(fk));
        final Uniforms uniforms = new Uniforms();
        final int framebuffer = GL30.glGenFramebuffers();
        final int renderbuffer = GL30.glGenRenderbuffers();
        final int vao = GL30.glGenVertexArrays();
        final int vbo = GL15.glGenBuffers();
        try {
            GL30.glBindFramebuffer(GL30.GL_FRAMEBUFFER, framebuffer);
            GL30.glBindRenderbuffer(GL30.GL_RENDERBUFFER, renderbuffer);
            GL30.glRenderbufferStorage(GL30.GL_RENDERBUFFER, GL11.GL_RGBA8, WIDTH, 1);
            GL30.glFramebufferRenderbuffer(GL30.GL_FRAMEBUFFER, GL30.GL_COLOR_ATTACHMENT0, GL30.GL_RENDERBUFFER, renderbuffer);
            GL11.glViewport(0, 0, WIDTH, 1);
            GL30.glBindVertexArray(vao);
            GL15.glBindBuffer(GL15.GL_ARRAY_BUFFER, vbo);
            final FloatBuffer quad = BufferUtils.createFloatBuffer(12);
            quad.put(new float[] { -100, -1, -1, 100, -1, -1, -100, 1, -1, 100, 1, -1 }).flip();
            GL15.glBufferData(GL15.GL_ARRAY_BUFFER, quad, GL15.GL_STATIC_DRAW);
            GL20.glVertexAttribPointer(0, 3, GL11.GL_FLOAT, false, 0, 0L);
            GL20.glEnableVertexAttribArray(0);

            GL20.glUseProgram(program.getProgramId());
            uniforms.upload(GLStateManager.ctx());
            GL11.glDrawArrays(GL11.GL_TRIANGLE_STRIP, 0, 4);

            final ByteBuffer pixels = BufferUtils.createByteBuffer(WIDTH * 4);
            GL11.glReadPixels(0, 0, WIDTH, 1, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, pixels);
            assertEquals(ends, pixels.get(0) & 0xFF, "left end");
            assertEquals(255, pixels.get(WIDTH / 2 * 4) & 0xFF, "middle");
            assertEquals(ends, pixels.get((WIDTH - 1) * 4) & 0xFF, "right end");
        } finally {
            GL20.glUseProgram(0);
            program.destroy();
            uniforms.destroy();
            GL15.glBindBuffer(GL15.GL_ARRAY_BUFFER, 0);
            GL30.glBindVertexArray(0);
            GL30.glBindFramebuffer(GL30.GL_FRAMEBUFFER, 0);
            GL15.glDeleteBuffers(vbo);
            GL30.glDeleteVertexArrays(vao);
            GL30.glDeleteRenderbuffers(renderbuffer);
            GL30.glDeleteFramebuffers(framebuffer);
            GLSMFog.glFogi(NVFogDistance.GL_FOG_DISTANCE_MODE_NV, NVFogDistance.GL_EYE_PLANE_ABSOLUTE_NV);
            GLSMFog.disableFog();
            GLSMMatrices.glPopMatrix();
            GLSMMatrices.glMatrixMode(GL11.GL_PROJECTION);
            GLSMMatrices.glPopMatrix();
            GLSMMatrices.glMatrixMode(GL11.GL_MODELVIEW);
        }
    }
}
