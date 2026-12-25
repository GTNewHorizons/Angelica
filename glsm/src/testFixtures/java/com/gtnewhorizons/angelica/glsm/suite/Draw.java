package com.gtnewhorizons.angelica.glsm.suite;

import com.gtnewhorizons.angelica.glsm.GLSMBuffers;
import com.gtnewhorizons.angelica.glsm.GLSMCurrentAttribs;
import com.gtnewhorizons.angelica.glsm.GLSMDraws;
import com.gtnewhorizons.angelica.glsm.GLSMFramebuffer;
import com.gtnewhorizons.angelica.glsm.GLSMPrograms;
import com.gtnewhorizons.angelica.glsm.GLSMRasterizer;
import com.gtnewhorizons.angelica.glsm.GLSMTextures;
import com.gtnewhorizons.angelica.glsm.GLSMVertexInput;
import it.unimi.dsi.fastutil.ints.IntArrayList;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL12;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL30;

public final class Draw {

    public static final int TARGET_SIZE = 32;

    public static final String POSITION_VS = "layout(location = 0) in vec2 a_pos;\nvoid main() { gl_Position = vec4(a_pos, 0.0, 1.0); }\n";

    public static final String COVER_VS = "void main() { gl_Position = vec4(gl_VertexID == 1 ? 3.0 : -1.0, gl_VertexID == 2 ? 3.0 : -1.0, 0.0, 1.0); }\n";

    public static final String WHITE_FS = "out vec4 color;\nvoid main() { color = vec4(1.0); }\n";

    private final IntArrayList arrays = new IntArrayList();
    private final Tex tex;
    private final Buf buf;
    private final Programs programs;

    Draw(Tex tex, Buf buf, Programs programs) {
        this.tex = tex;
        this.buf = buf;
        this.programs = programs;
    }

    void delete() {
        if (arrays.isEmpty()) return;
        GLSMVertexInput.glBindVertexArray(0);
        for (int i = 0; i < arrays.size(); i++) GLSMVertexInput.glDeleteVertexArrays(arrays.getInt(i));
        arrays.clear();
    }

    public record Target(int fbo, int color, int width, int height) {

        public void bind() {
            GLSMFramebuffer.glBindFramebuffer(GL30.GL_FRAMEBUFFER, fbo);
            GLSMRasterizer.glViewport(0, 0, width, height);
        }

        public int[] read() {
            GLSMFramebuffer.glBindFramebuffer(GL30.GL_FRAMEBUFFER, fbo);
            return Tex.readRgba(0, 0, width, height);
        }
    }

    public Target target() {
        return target(GL11.GL_RGBA8, TARGET_SIZE, TARGET_SIZE);
    }

    public Target target(int internalFormat, int width, int height) {
        final int color = tex.target(internalFormat, width, height);
        final Target target = new Target(tex.fbo(GL30.GL_FRAMEBUFFER, Tex.C0, color), color, width, height);
        GLSMFramebuffer.glFramebufferRenderbuffer(GL30.GL_FRAMEBUFFER, GL30.GL_DEPTH_STENCIL_ATTACHMENT, GL30.GL_RENDERBUFFER,
            tex.renderbuffer(GL30.GL_DEPTH24_STENCIL8, width, height, 0));
        Tex.assertComplete();
        target.bind();
        return target;
    }

    public int array() {
        final int array = GLSMVertexInput.glGenVertexArrays();
        arrays.add(array);
        GLSMVertexInput.glBindVertexArray(array);
        return array;
    }

    public int array(int components, float... vertices) {
        final int array = array();
        buf.bound(GL15.GL_ARRAY_BUFFER, Buf.bits(vertices));
        GLSMVertexInput.glVertexAttribPointer(0, components, GL11.GL_FLOAT, false, components * Float.BYTES, 0L);
        GLSMVertexInput.glEnableVertexAttribArray(0);
        GLSMBuffers.glBindBuffer(GL15.GL_ARRAY_BUFFER, 0);
        return array;
    }

    public void quad(int x0, int y0, int x1, int y1) {
        final float l = x0 * 2f / TARGET_SIZE - 1f;
        final float r = x1 * 2f / TARGET_SIZE - 1f;
        final float b = y0 * 2f / TARGET_SIZE - 1f;
        final float t = y1 * 2f / TARGET_SIZE - 1f;
        array(2, l, b, r, b, l, t, r, t);
        GLSMDraws.glDrawArrays(GL11.GL_TRIANGLE_STRIP, 0, 4);
    }

    public void fill() {
        quad(0, 0, TARGET_SIZE, TARGET_SIZE);
    }

    public void cover(int program) {
        array();
        GLSMPrograms.glUseProgram(program);
        GLSMDraws.glDrawArrays(GL11.GL_TRIANGLES, 0, 3);
    }

    public float[] fetch(int width, String declarations, String expression) {
        tex.fbo(GL30.GL_FRAMEBUFFER, Tex.C0, tex.target(GL30.GL_RGBA32F, width, 1));
        GLSMRasterizer.glViewport(0, 0, width, 1);
        Tex.clear(0.5f, 0.5f, 0.5f, 0.5f);
        cover(programs.link(COVER_VS, declarations + "\nout vec4 color;\nvoid main() { int i = int(gl_FragCoord.x); color = " + expression + "; }\n"));
        return Tex.readFloats(0, 0, width, 1);
    }

    /** RGBA of a whole level, image after image. A volume or 2D array goes through a draw, because SDL GPU's glGetTexImage has its first image only. */
    public int[] texels(int target, int texture, int level, int width, int height, int depth) {
        final boolean volume = target == GL12.GL_TEXTURE_3D;
        if (!volume && target != GL30.GL_TEXTURE_2D_ARRAY) {
            return Buf.ints(Tex.level(target, texture, level, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, width * height * depth * 4));
        }
        tex.fbo(GL30.GL_FRAMEBUFFER, Tex.C0, tex.target(GL11.GL_RGBA8, width, height * depth));
        GLSMRasterizer.glViewport(0, 0, width, height * depth);
        GLSMTextures.glBindTexture(target, texture);
        if (level > 0) GLSMTextures.glTexParameteri(target, GL11.GL_TEXTURE_MIN_FILTER, GL11.GL_NEAREST_MIPMAP_NEAREST);
        cover(programs.link(COVER_VS, "uniform " + (volume ? "sampler3D" : "sampler2DArray") + " tex;\nout vec4 color;\nvoid main() { ivec2 p = ivec2(gl_FragCoord.xy); color = texelFetch(tex, ivec3(p.x, p.y % "
            + height + ", p.y / " + height + "), " + level + "); }\n"));
        GLSMTextures.glTexParameteri(target, GL11.GL_TEXTURE_MIN_FILTER, GL11.GL_NEAREST);
        GLSMTextures.glBindTexture(target, 0);
        final int[] out = Tex.readRgba(0, 0, width, height * depth);
        GLSMPrograms.glUseProgram(0);
        GLSMFramebuffer.glBindFramebuffer(GL30.GL_FRAMEBUFFER, 0);
        return out;
    }

    public static int[] command(int count, int instances, int first, int baseVertex, int baseInstance) {
        return new int[] {count, instances, first, baseVertex, baseInstance};
    }

    public static int[] commands(int stride, int[]... commands) {
        final int step = stride == 0 ? 5 : stride / Integer.BYTES;
        final int[] words = new int[(commands.length - 1) * step + 5];
        for (int i = 0; i < commands.length; i++) System.arraycopy(commands[i], 0, words, i * step, 5);
        return words;
    }

    public static void vertex(float x, float y, float z, int rgba) {
        GLSMCurrentAttribs.glColor4f((rgba & 0xFF) / 255f, (rgba >>> 8 & 0xFF) / 255f, (rgba >>> 16 & 0xFF) / 255f, (rgba >>> 24) / 255f);
        GLSMCurrentAttribs.glNormal3f(0.0f, 0.0f, 1.0f);
        GLSMDraws.glVertex3f(x, y, z);
    }

    public static void fixedQuad(float x0, float y0, float x1, float y1, float z, int rgba) {
        GLSMDraws.glBegin(GL11.GL_QUADS);
        vertex(x0, y0, z, rgba);
        vertex(x1, y0, z, rgba);
        vertex(x1, y1, z, rgba);
        vertex(x0, y1, z, rgba);
        GLSMDraws.glEnd();
    }
}
