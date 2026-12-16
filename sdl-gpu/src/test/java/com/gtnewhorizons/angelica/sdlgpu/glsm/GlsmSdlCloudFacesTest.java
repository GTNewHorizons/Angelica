package com.gtnewhorizons.angelica.sdlgpu.glsm;

import com.gtnewhorizons.angelica.glsm.GLSMBuffers;
import com.gtnewhorizons.angelica.glsm.GLSMDraws;
import com.gtnewhorizons.angelica.glsm.GLSMPrograms;
import com.gtnewhorizons.angelica.glsm.GLSMTextures;
import com.gtnewhorizons.angelica.glsm.GLSMVertexInput;
import com.gtnewhorizons.angelica.glsm.GlTestSupport;
import com.gtnewhorizons.angelica.glsm.backend.BackendOptions;
import com.gtnewhorizons.angelica.glsm.testutil.TestPaths;
import com.gtnewhorizons.angelica.sdlgpu.GpuTestPrograms;
import org.joml.Matrix4f;
import org.joml.Vector4f;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL13;
import org.lwjgl.opengl.GL15;
import org.lwjgl.system.MemoryUtil;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.FloatBuffer;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertTrue;

@Tag("glsm-sdl")
@ExtendWith(GlsmSdlFrameExtension.class)
class GlsmSdlCloudFacesTest {

    private static final String SHADERS = "src/main/resources/assets/angelica/shaders/";
    private static final String FOG_IMPORT = "#import <angelica:include/cloud_fog.glsl>";
    private static final float CELL_HEIGHT = 4.0f;
    private static final int SIZE = GlsmSdlHeadlessRig.SIZE;

    private int program;
    private int vao;
    private int instances;
    private int indices;
    private int texture;

    @AfterEach
    void cleanup() {
        GLSMPrograms.glUseProgram(0);
        GLSMVertexInput.glBindVertexArray(0);
        GLSMBuffers.glBindBuffer(GL15.GL_ARRAY_BUFFER, 0);
        if (instances != 0) GLSMBuffers.glDeleteBuffers(instances);
        if (indices != 0) GLSMBuffers.glDeleteBuffers(indices);
        if (vao != 0) GLSMVertexInput.glDeleteVertexArrays(vao);
        if (texture != 0) GLSMTextures.glDeleteTextures(texture);
        if (program != 0) GLSMPrograms.glDeleteProgram(program);
        program = vao = instances = indices = texture = 0;
    }

    @ParameterizedTest(name = "untextured={0}")
    @ValueSource(booleans = { false, true })
    void cloudCellStaysInsideItsProjectedBounds(boolean untextured) throws IOException {
        assertTrue(BackendOptions.precisePosition(),"the M1 regression only shows with precise positions on");
        program = GlTestSupport.program(source("cloud_faces.vert", untextured), source("cloud_faces.frag", untextured).replace(FOG_IMPORT, TestPaths.readString(SHADERS + "include/cloud_fog.glsl")));

        vao = GLSMVertexInput.glGenVertexArrays();
        GLSMVertexInput.glBindVertexArray(vao);

        final int[] faces = new int[6];
        for (int dir = 0; dir < 6; dir++) faces[dir] = 512 | (512 << 10) | (dir << 20);
        instances = GLSMBuffers.glGenBuffers();
        GLSMBuffers.glBindBuffer(GL15.GL_ARRAY_BUFFER, instances);
        GLSMBuffers.glBufferData(GL15.GL_ARRAY_BUFFER, faces, GL15.GL_STATIC_DRAW);
        GLSMVertexInput.glVertexAttribIPointer(0, 1, GL11.GL_INT, 4, 0L);
        GLSMVertexInput.glEnableVertexAttribArray(0);
        GLSMVertexInput.glVertexAttribDivisor(0, 1);

        indices = GLSMBuffers.glGenBuffers();
        GLSMBuffers.glBindBuffer(GL15.GL_ELEMENT_ARRAY_BUFFER, indices);
        GLSMBuffers.glBufferData(GL15.GL_ELEMENT_ARRAY_BUFFER, new int[] { 0, 1, 2, 0, 2, 3 }, GL15.GL_STATIC_DRAW);

        final Matrix4f view = new Matrix4f().lookAt(3.0f, 6.0f, 4.0f, 0.5f, 2.0f, 0.5f, 0.0f, 1.0f, 0.0f);
        final Matrix4f mvp = new Matrix4f().perspective((float) Math.toRadians(70.0), 1.0f, 0.05f, 100.0f).mul(view);

        GLSMPrograms.glUseProgram(program);
        uniformMatrix("u_MVPMatrix", mvp);
        uniformMatrix("u_MVMatrix", view);
        GLSMPrograms.glUniform1f(GLSMPrograms.glGetUniformLocation(program, "u_CellHeight"), CELL_HEIGHT);
        GLSMPrograms.glUniform4f(GLSMPrograms.glGetUniformLocation(program, "u_ColorMult"), 1.0f, 1.0f, 1.0f, 1.0f);
        if (!untextured) {
            GLSMPrograms.glUniform4f(GLSMPrograms.glGetUniformLocation(program, "u_Scroll"), 0.0f, 0.0f, 1.0f, 1.0f);
            texture = GlsmSdlHeadlessRig.createSolidTexture(0xFFFFFFFF);
            GLSMTextures.glActiveTexture(GL13.GL_TEXTURE0);
            GLSMTextures.glBindTexture(GL11.GL_TEXTURE_2D, texture);
            GLSMPrograms.glUniform1i(GLSMPrograms.glGetUniformLocation(program, "u_Tex"), 0);
        }

        GlsmSdlHeadlessRig.bindTarget();
        GLSMDraws.glDrawElementsInstanced(GL11.GL_TRIANGLES, 6, GL11.GL_UNSIGNED_INT, 0L, 6);
        final int[] px = GlsmSdlHeadlessRig.readTarget();

        float minX = Float.MAX_VALUE, minY = Float.MAX_VALUE, maxX = -Float.MAX_VALUE, maxY = -Float.MAX_VALUE;
        for (int corner = 0; corner < 8; corner++) {
            final Vector4f clip = mvp.transform(new Vector4f(corner & 1, (corner >> 1 & 1) * CELL_HEIGHT, corner >> 2 & 1, 1.0f));
            final float wx = (clip.x / clip.w * 0.5f + 0.5f) * SIZE;
            final float wy = (clip.y / clip.w * 0.5f + 0.5f) * SIZE;
            minX = Math.min(minX, wx);
            maxX = Math.max(maxX, wx);
            minY = Math.min(minY, wy);
            maxY = Math.max(maxY, wy);
        }
        final String bounds = String.format("[%.1f..%.1f]x[%.1f..%.1f]", minX, maxX, minY, maxY);
        assertTrue(minX >= 0 && minY >= 0 && maxX <= SIZE && maxY <= SIZE, "setup: projected cell leaves the target: " + bounds);

        int outside = 0;
        int litInside = 0;
        for (int y = 0; y < SIZE; y++) {
            for (int x = 0; x < SIZE; x++) {
                if ((px[y * SIZE + x] & 0xFFFFFF) == 0) continue;
                final float cx = x + 0.5f, cy = y + 0.5f;
                if (cx < minX - 1 || cx > maxX + 1 || cy < minY - 1 || cy > maxY + 1) outside++;
                else litInside++;
            }
        }
        final float area = (maxX - minX) * (maxY - minY);
        final Path png = outside == 0 && litInside >= 0.25f * area ? null : dump(px, "cloud_faces_untextured_" + untextured);
        assertTrue(outside == 0, outside + " lit pixels outside " + bounds + ", image " + png);
        assertTrue(litInside >= 0.25f * area, "only " + litInside + " lit pixels inside " + bounds + " (area " + area + "), image " + png);
    }

    private static String source(String file, boolean untextured) {
        final String src = TestPaths.readString(SHADERS + file);
        if (!untextured) return src;
        final int eol = src.indexOf('\n') + 1;
        return src.substring(0, eol) + "#define UNTEXTURED\n" + src.substring(eol);
    }

    private void uniformMatrix(String name, Matrix4f m) {
        final FloatBuffer buf = MemoryUtil.memAllocFloat(16);
        try {
            m.get(buf);
            GLSMPrograms.glUniformMatrix4(GLSMPrograms.glGetUniformLocation(program, name), false, buf);
        } finally {
            MemoryUtil.memFree(buf);
        }
    }

    private static Path dump(int[] argb, String name) throws IOException {
        final ByteBuffer rgba = MemoryUtil.memAlloc(SIZE * SIZE * 4);
        try {
            for (int y = 0; y < SIZE; y++) {
                for (int x = 0; x < SIZE; x++) {
                    final int p = argb[(SIZE - 1 - y) * SIZE + x];
                    final int i = (y * SIZE + x) * 4;
                    rgba.put(i, (byte) (p >> 16)).put(i + 1, (byte) (p >> 8)).put(i + 2, (byte) p).put(i + 3, (byte) (p >>> 24));
                }
            }
            return GpuTestPrograms.dumpPng(rgba, SIZE, SIZE, name);
        } finally {
            MemoryUtil.memFree(rgba);
        }
    }
}
