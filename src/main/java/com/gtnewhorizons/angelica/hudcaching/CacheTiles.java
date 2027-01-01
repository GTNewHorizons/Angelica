package com.gtnewhorizons.angelica.hudcaching;

import com.gtnewhorizon.gtnhlib.client.renderer.postprocessing.CustomFramebuffer;
import com.gtnewhorizons.angelica.glsm.GLSMBlend;
import com.gtnewhorizons.angelica.glsm.GLSMDepthStencilAlpha;
import com.gtnewhorizons.angelica.glsm.GLSMDraws;
import com.gtnewhorizons.angelica.glsm.GLSMFramebuffer;
import com.gtnewhorizons.angelica.glsm.GLSMPrograms;
import com.gtnewhorizons.angelica.glsm.GLSMQueries;
import com.gtnewhorizons.angelica.glsm.GLSMRasterizer;
import com.gtnewhorizons.angelica.glsm.GLSMTextures;
import com.gtnewhorizons.angelica.glsm.GLSMVertexInput;
import com.gtnewhorizons.angelica.render.PanoramaRenderer;
import net.minecraft.client.Minecraft;
import org.embeddedt.embeddium.impl.gl.shader.GlProgram;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL12;
import org.lwjgl.opengl.GL13;
import org.lwjgl.opengl.GL14;
import org.lwjgl.opengl.GL30;
import org.lwjgl.opengl.GL33;

import java.nio.ByteBuffer;

/**
 * Composites the HUD cache only where it holds something. After each refresh the GPU marks the 32x32 pixel tiles that
 * have any colour or depth in them; every frame then draws one quad per marked tile instead of the whole screen.
 */
final class CacheTiles {

    private static final int TILE = 32; // also in the shaders

    private static GlProgram<Object> markProgram, tileProgram;
    private static int vao, fbo, occupancy, colorSampler, depthSampler, columns, rows;
    private static boolean marked;

    /** Clears occupancy state at the start of a HUD refresh so a failed refresh falls back to full-screen composite. */
    static void invalidate() {
        marked = false;
    }

    /** After a refresh. Needs the caller to restore GL state, except the program and the vertex array. */
    static void mark(CustomFramebuffer cache) {
        if (tileProgram == null) init();
        final int program = GLSMPrograms.getActiveProgram();
        final int previousVao = GLSMQueries.glGetInteger(GL30.GL_VERTEX_ARRAY_BINDING);
        resize((cache.framebufferWidth + TILE - 1) / TILE, (cache.framebufferHeight + TILE - 1) / TILE);
        GLSMFramebuffer.glBindFramebuffer(GL30.GL_FRAMEBUFFER, fbo);
        GLSMRasterizer.glViewport(0, 0, columns, rows);
        GLSMBlend.disableBlend();
        GLSMBlend.glColorMask(true, true, true, true);
        GLSMDepthStencilAlpha.disableDepthTest();
        GLSMRasterizer.disableCull();
        GLSMRasterizer.disableScissorTest();
        GLSMTextures.glActiveTexture(GL13.GL_TEXTURE1);
        GLSMTextures.glBindTexture(GL11.GL_TEXTURE_2D, cache.depthAttachment);
        final int previousDepthSampler = GLSMQueries.glGetInteger(GL33.GL_SAMPLER_BINDING);
        GLSMTextures.glBindSampler(1, depthSampler);
        GLSMTextures.glActiveTexture(GL13.GL_TEXTURE0);
        GLSMTextures.glBindTexture(GL11.GL_TEXTURE_2D, cache.framebufferTexture);
        final int previousColorSampler = GLSMQueries.glGetInteger(GL33.GL_SAMPLER_BINDING);
        GLSMTextures.glBindSampler(0, colorSampler);
        markProgram.bind();
        GLSMVertexInput.glBindVertexArray(vao);
        GLSMDraws.glDrawArrays(GL11.GL_TRIANGLES, 0, 3);
        GLSMTextures.glBindSampler(0, previousColorSampler);
        GLSMTextures.glBindSampler(1, previousDepthSampler);
        GLSMVertexInput.glBindVertexArray(previousVao);
        GLSMPrograms.glUseProgram(program);
        marked = true;
    }

    /**
     * The composite draw, with the caller's blend and depth state and the cache bound to units 0 and 1. False if the
     * whole screen has to be drawn instead.
     */
    static boolean draw(CustomFramebuffer cache) {
        final Minecraft mc = Minecraft.getMinecraft();
        // After a window resize the old cache is stretched over the screen until the next refresh.
        if (!marked || cache.framebufferWidth != mc.displayWidth || cache.framebufferHeight != mc.displayHeight) {
            return false;
        }
        // The full composite also sets every empty pixel's depth to the cleared value.
        GLSMFramebuffer.glClear(GL11.GL_DEPTH_BUFFER_BIT);
        GLSMTextures.glActiveTexture(GL13.GL_TEXTURE2);
        GLSMTextures.glBindTexture(GL11.GL_TEXTURE_2D, occupancy);
        GLSMTextures.glActiveTexture(GL13.GL_TEXTURE0);
        tileProgram.bind();
        GLSMVertexInput.glBindVertexArray(vao);
        GLSMDraws.glDrawArrays(GL11.GL_TRIANGLES, 0, 6 * columns * rows);
        return true;
    }

    private static void init() {
        markProgram = program("angelica:hud_tiles_mark", "angelica:panorama_blur", "angelica:hud_tiles_mark");
        tileProgram = program("angelica:hud_tiles", "angelica:hud_tiles", "angelica:hud_composite");
        vao = GLSMVertexInput.glGenVertexArrays();
        fbo = GLSMFramebuffer.glGenFramebuffers();
        occupancy = GLSMTextures.glGenTextures();
        // The mark reads the cache filtered, through sampler objects so the textures keep their own filtering.
        colorSampler = linearSampler();
        depthSampler = linearSampler();
        GLSMTextures.glSamplerParameteri(depthSampler, GL14.GL_TEXTURE_COMPARE_MODE, GL30.GL_COMPARE_REF_TO_TEXTURE);
        GLSMTextures.glSamplerParameteri(depthSampler, GL14.GL_TEXTURE_COMPARE_FUNC, GL11.GL_GREATER);
    }

    private static int linearSampler() {
        final int sampler = GLSMTextures.glGenSamplers();
        GLSMTextures.glSamplerParameteri(sampler, GL11.GL_TEXTURE_MIN_FILTER, GL11.GL_LINEAR);
        GLSMTextures.glSamplerParameteri(sampler, GL11.GL_TEXTURE_MAG_FILTER, GL11.GL_LINEAR);
        GLSMTextures.glSamplerParameteri(sampler, GL11.GL_TEXTURE_WRAP_S, GL12.GL_CLAMP_TO_EDGE);
        GLSMTextures.glSamplerParameteri(sampler, GL11.GL_TEXTURE_WRAP_T, GL12.GL_CLAMP_TO_EDGE);
        return sampler;
    }

    private static GlProgram<Object> program(String name, String vertex, String fragment) {
        final GlProgram<Object> program = PanoramaRenderer.loadProgram(name, vertex, fragment, ctx -> ctx);
        program.bind();
        GLSMPrograms.glUniform1i(GLSMPrograms.glGetUniformLocation(program.handle(), "u_Depth"), 1);
        GLSMPrograms.glUniform1i(GLSMPrograms.glGetUniformLocation(program.handle(), "u_Occupancy"), 2);
        program.unbind();
        return program;
    }

    private static void resize(int newColumns, int newRows) {
        if (newColumns == columns && newRows == rows) return;
        columns = newColumns;
        rows = newRows;
        GLSMTextures.glBindTexture(GL11.GL_TEXTURE_2D, occupancy);
        GLSMTextures.glTexImage2D(GL11.GL_TEXTURE_2D, 0, GL30.GL_R8, columns, rows, 0, GL11.GL_RED,
            GL11.GL_UNSIGNED_BYTE, (ByteBuffer) null);
        GLSMTextures.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MIN_FILTER, GL11.GL_NEAREST);
        GLSMTextures.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MAG_FILTER, GL11.GL_NEAREST);
        GLSMFramebuffer.glBindFramebuffer(GL30.GL_FRAMEBUFFER, fbo);
        GLSMFramebuffer.glFramebufferTexture2D(GL30.GL_FRAMEBUFFER, GL30.GL_COLOR_ATTACHMENT0, GL11.GL_TEXTURE_2D,
            occupancy, 0);
    }
}
