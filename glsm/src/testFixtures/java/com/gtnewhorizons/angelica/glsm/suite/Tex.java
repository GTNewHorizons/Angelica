package com.gtnewhorizons.angelica.glsm.suite;

import com.gtnewhorizons.angelica.glsm.GLSMBlend;
import com.gtnewhorizons.angelica.glsm.GLSMDepthStencilAlpha;
import com.gtnewhorizons.angelica.glsm.GLSMEnable;
import com.gtnewhorizons.angelica.glsm.GLSMFramebuffer;
import com.gtnewhorizons.angelica.glsm.GLSMQueries;
import com.gtnewhorizons.angelica.glsm.GLSMRasterizer;
import com.gtnewhorizons.angelica.glsm.GLSMTextures;
import it.unimi.dsi.fastutil.ints.IntArrayList;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL12;
import org.lwjgl.opengl.GL13;
import org.lwjgl.opengl.GL30;
import org.lwjgl.opengl.GL40;

import java.nio.ByteBuffer;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.fail;

public final class Tex {

    public static final int TEXTURE_SIZE = 8;
    public static final int C0 = GL30.GL_COLOR_ATTACHMENT0;

    public static final int RED = rgba(255, 0, 0, 255);
    public static final int GREEN = rgba(0, 255, 0, 255);
    public static final int BLUE = rgba(0, 0, 255, 255);
    public static final int WHITE = rgba(255, 255, 255, 255);

    public static final int FIRST = rgba(255, 51, 102, 204);
    public static final int SECOND = rgba(51, 153, 255, 102);

    private final IntArrayList textures = new IntArrayList();
    private final IntArrayList framebuffers = new IntArrayList();
    private final IntArrayList renderbuffers = new IntArrayList();

    void delete() {
        if (!framebuffers.isEmpty()) GLSMFramebuffer.glBindFramebuffer(GL30.GL_FRAMEBUFFER, 0);
        for (int i = 0; i < framebuffers.size(); i++) GLSMFramebuffer.glDeleteFramebuffers(framebuffers.getInt(i));
        for (int i = 0; i < textures.size(); i++) GLSMTextures.glDeleteTextures(textures.getInt(i));
        for (int i = 0; i < renderbuffers.size(); i++) GLSMFramebuffer.glDeleteRenderbuffers(renderbuffers.getInt(i));
        framebuffers.clear();
        textures.clear();
        renderbuffers.clear();
    }

    public interface Texel {
        int at(int x, int y);
    }

    enum Kind {
        LINE(GL11.GL_TEXTURE_1D, 4, 1, 1), LINE_ARRAY(GL30.GL_TEXTURE_1D_ARRAY, 4, 6, 1), FLAT(GL11.GL_TEXTURE_2D, 4, 4, 1), FLAT_ARRAY(GL30.GL_TEXTURE_2D_ARRAY, 4, 4, 6), VOLUME(GL12.GL_TEXTURE_3D, 4, 4, 4),
        CUBE_MAP(GL13.GL_TEXTURE_CUBE_MAP, 4, 4, 6), CUBE_ARRAY(GL40.GL_TEXTURE_CUBE_MAP_ARRAY, 4, 4, 6), BUFFER(GL30.GL_RENDERBUFFER, 4, 4, 1);

        final int target;
        final int[] size;

        Kind(int target, int... size) {
            this.target = target;
            this.size = size;
        }

        int[] extent(int level) {
            return new int[] {size[0] >> level, this == LINE || this == LINE_ARRAY ? size[1] : size[1] >> level, this == VOLUME ? size[2] >> level : size[2]};
        }

        int texels(int level) {
            final int[] e = extent(level);
            return e[0] * e[1] * e[2];
        }
    }

    public static int rgba(int r, int g, int b, int a) {
        return r | g << 8 | b << 16 | a << 24;
    }

    public static int texel(int x, int y) {
        return rgba(x * 30 + 7, y * 29 + 11, (x * 37 + y * 17 + 90) & 0xFF, 250 - x * 3 - y * 24);
    }

    public static float depth(int x, int y) {
        return (x * 3 + y * 28 + 5) / 256f;
    }

    public static int stencil(int x, int y) {
        return (x * 41 + y * 23 + 1) & 0xFF;
    }

    public static Texel box(int x0, int y0, int width, int height, int inside, Texel outside) {
        return (x, y) -> x >= x0 && y >= y0 && x < x0 + width && y < y0 + height ? inside : outside.at(x, y);
    }

    public static int filtered(Texel source, int width, int height, double x, double y) {
        final int x0 = (int) Math.floor(x - 0.5);
        final int y0 = (int) Math.floor(y - 0.5);
        final double u = x - 0.5 - x0;
        final double v = y - 0.5 - y0;
        int out = 0;
        for (int shift = 0; shift < 32; shift += 8) {
            double sum = 0;
            for (int corner = 0; corner < 4; corner++) {
                final int texel = source.at(Math.max(0, Math.min(width - 1, x0 + (corner & 1))), Math.max(0, Math.min(height - 1, y0 + (corner >> 1))));
                sum += (texel >>> shift & 0xFF) * ((corner & 1) == 0 ? 1 - u : u) * ((corner >> 1) == 0 ? 1 - v : v);
            }
            out |= (int) Math.round(sum) << shift;
        }
        return out;
    }

    public static int[] texels(int width, int height, Texel texel) {
        final int[] out = new int[width * height];
        for (int y = 0; y < height; y++) for (int x = 0; x < width; x++) out[y * width + x] = texel.at(x, y);
        return out;
    }

    public int gen() {
        final int name = GLSMTextures.glGenTextures();
        textures.add(name);
        return name;
    }

    public int texture(int target) {
        final int name = gen();
        GLSMTextures.glActiveTexture(GL13.GL_TEXTURE0);
        GLSMTextures.glBindTexture(target, name);
        GLSMTextures.glTexParameteri(target, GL11.GL_TEXTURE_MIN_FILTER, GL11.GL_NEAREST);
        GLSMTextures.glTexParameteri(target, GL11.GL_TEXTURE_MAG_FILTER, GL11.GL_NEAREST);
        return name;
    }

    public static void image(int target, int level, int internalFormat, int width, int height, int format, int type, int... words) {
        GLSMTextures.glTexImage2D(target, level, internalFormat, width, height, 0, format, type, words.length == 0 ? null : Buf.words(words));
    }

    public static void image3D(int target, int internalFormat, int width, int height, int depth, int format, int type, int... words) {
        GLSMTextures.glTexImage3D(target, 0, internalFormat, width, height, depth, 0, format, type, words.length == 0 ? null : Buf.words(words));
    }

    public static void define(int target, int level, int internalFormat, int width, int height, int depth, int format, int type, ByteBuffer data) {
        switch (target) {
            case GL11.GL_TEXTURE_1D -> GLSMTextures.glTexImage1D(target, level, internalFormat, width, 0, format, type, data);
            case GL12.GL_TEXTURE_3D, GL30.GL_TEXTURE_2D_ARRAY, GL40.GL_TEXTURE_CUBE_MAP_ARRAY -> GLSMTextures.glTexImage3D(target, level, internalFormat, width, height, depth, 0, format, type, data);
            default -> GLSMTextures.glTexImage2D(target, level, internalFormat, width, height, 0, format, type, data);
        }
    }

    public static void maxLevel(int target, int level) {
        GLSMTextures.glTexParameteri(target, GL12.GL_TEXTURE_MAX_LEVEL, level);
    }

    public int texture(int internalFormat, int width, int height, int format, int type, int... words) {
        final int name = texture(GL11.GL_TEXTURE_2D);
        image(GL11.GL_TEXTURE_2D, 0, internalFormat, width, height, format, type, words);
        return name;
    }

    public int target(int internalFormat, int width, int height) {
        GLSMTextures.glActiveTexture(GL13.GL_TEXTURE0);
        final int bound = GLSMQueries.glGetInteger(GL11.GL_TEXTURE_BINDING_2D);
        final int name = texture(internalFormat, width, height, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE);
        GLSMTextures.glBindTexture(GL11.GL_TEXTURE_2D, bound);
        return name;
    }

    public int filled(int internalFormat, int width, int height, int... texels) {
        return texture(internalFormat, width, height, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, texels);
    }

    public int colors(int internalFormat) {
        return filled(internalFormat, TEXTURE_SIZE, TEXTURE_SIZE, texels(TEXTURE_SIZE, TEXTURE_SIZE, Tex::texel));
    }

    public int black(int internalFormat, int width, int height) {
        return filled(internalFormat, width, height, new int[width * height]);
    }

    public int depths(int internalFormat) {
        return texture(internalFormat, TEXTURE_SIZE, TEXTURE_SIZE, GL11.GL_DEPTH_COMPONENT, GL11.GL_FLOAT, texels(TEXTURE_SIZE, TEXTURE_SIZE, (x, y) -> Float.floatToRawIntBits(depth(x, y))));
    }

    /** The patterns, or zeros, by clears: uploads of both together are a row of their own. Leaves its framebuffer bound. */
    public int clearedDepthsAndStencils(int internalFormat, boolean filled) {
        final int type = internalFormat == GL30.GL_DEPTH24_STENCIL8 ? GL30.GL_UNSIGNED_INT_24_8 : GL30.GL_FLOAT_32_UNSIGNED_INT_24_8_REV;
        final int name = texture(internalFormat, TEXTURE_SIZE, TEXTURE_SIZE, GL30.GL_DEPTH_STENCIL, type);
        fbo(GL30.GL_FRAMEBUFFER, C0, target(GL11.GL_RGBA8, TEXTURE_SIZE, TEXTURE_SIZE));
        attach(GL30.GL_FRAMEBUFFER, GL30.GL_DEPTH_STENCIL_ATTACHMENT, name);
        for (int i = 0; i < (filled ? TEXTURE_SIZE * TEXTURE_SIZE : 1); i++) {
            if (filled) scissor(i % TEXTURE_SIZE, i / TEXTURE_SIZE, 1, 1);
            GLSMDepthStencilAlpha.glClearDepth(filled ? depth(i % TEXTURE_SIZE, i / TEXTURE_SIZE) : 0);
            GLSMDepthStencilAlpha.glClearStencil(filled ? smallStencil(i % TEXTURE_SIZE, i / TEXTURE_SIZE) : 0);
            GLSMFramebuffer.glClear(GL11.GL_DEPTH_BUFFER_BIT | GL11.GL_STENCIL_BUFFER_BIT);
        }
        noScissor();
        return name;
    }

    /** Below 128, which SDL GPU's clears need on Metal. */
    public static int smallStencil(int x, int y) {
        return stencil(x, y) & 0x7F;
    }

    public int renderbuffer() {
        final int name = GLSMFramebuffer.glGenRenderbuffers();
        renderbuffers.add(name);
        GLSMFramebuffer.glBindRenderbuffer(GL30.GL_RENDERBUFFER, name);
        return name;
    }

    public int renderbuffer(int internalFormat, int width, int height, int samples) {
        final int name = renderbuffer();
        if (samples > 0) GLSMFramebuffer.glRenderbufferStorageMultisample(GL30.GL_RENDERBUFFER, samples, internalFormat, width, height);
        else GLSMFramebuffer.glRenderbufferStorage(GL30.GL_RENDERBUFFER, internalFormat, width, height);
        GLSMFramebuffer.glBindRenderbuffer(GL30.GL_RENDERBUFFER, 0);
        return name;
    }

    public int fbo(int target) {
        final int name = GLSMFramebuffer.glGenFramebuffers();
        framebuffers.add(name);
        GLSMFramebuffer.glBindFramebuffer(target, name);
        return name;
    }

    public int fbo(int target, int attachment, int texture) {
        final int name = fbo(target);
        attach(target, attachment, texture);
        return name;
    }

    public int reads(int texture) {
        return fbo(GL30.GL_READ_FRAMEBUFFER, C0, texture);
    }

    public int draws(int texture) {
        return fbo(GL30.GL_DRAW_FRAMEBUFFER, C0, texture);
    }

    public static void attach(int target, int attachment, int texture) {
        GLSMFramebuffer.glFramebufferTexture2D(target, attachment, GL11.GL_TEXTURE_2D, texture, 0);
    }

    public static void bind(int fbo) {
        GLSMFramebuffer.glBindFramebuffer(GL30.GL_FRAMEBUFFER, fbo);
    }

    public static void attachWhole(int point, int texture) {
        GLSMFramebuffer.glFramebufferTexture(GL30.GL_FRAMEBUFFER, point, texture, 0);
    }

    public static void attachLayer(int point, int texture, int layer) {
        GLSMFramebuffer.glFramebufferTextureLayer(GL30.GL_FRAMEBUFFER, point, texture, 0, layer);
    }

    public static void attachAll(int... colors) {
        final int[] buffers = new int[colors.length];
        for (int i = 0; i < colors.length; i++) attach(GL30.GL_FRAMEBUFFER, buffers[i] = C0 + i, colors[i]);
        GLSMFramebuffer.glDrawBuffers(buffers);
    }

    public static void assertComplete() {
        assertEquals(GL30.GL_FRAMEBUFFER_COMPLETE, GLSMFramebuffer.glCheckFramebufferStatus(GL30.GL_FRAMEBUFFER), "framebuffer status");
    }

    public static void clear(float r, float g, float b, float a) {
        GLSMBlend.glClearColor(r, g, b, a);
        GLSMFramebuffer.glClear(GL11.GL_COLOR_BUFFER_BIT);
    }

    public static void clear(int rgba) {
        clear((rgba & 0xFF) / 255f, (rgba >>> 8 & 0xFF) / 255f, (rgba >>> 16 & 0xFF) / 255f, (rgba >>> 24) / 255f);
    }

    public static void scissor(int x, int y, int width, int height) {
        GLSMEnable.glEnable(GL11.GL_SCISSOR_TEST);
        GLSMRasterizer.glScissor(x, y, width, height);
    }

    public static void noScissor() {
        GLSMEnable.glDisable(GL11.GL_SCISSOR_TEST);
    }

    private static byte[] written(ByteBuffer out) {
        final byte[] bytes = Buf.bytes(out);
        for (byte b : bytes) if (b != Buf.OLD) return bytes;
        return fail("the readback wrote nothing");
    }

    public static byte[] read(int x, int y, int width, int height, int format, int type, int bytes) {
        final ByteBuffer out = Buf.unwritten(bytes);
        GLSMFramebuffer.glReadPixels(x, y, width, height, format, type, out);
        return written(out);
    }

    public static void readNothing(int x, int y, int width, int height, int format, int type) {
        final ByteBuffer out = Buf.unwritten(64);
        GLSMFramebuffer.glReadPixels(x, y, width, height, format, type, out);
        for (byte b : Buf.bytes(out)) assertEquals(Buf.OLD, b, "written");
    }

    public static int[] readRgba(int x, int y, int width, int height) {
        return Buf.ints(read(x, y, width, height, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, width * height * 4));
    }

    public static float[] readFloats(int x, int y, int width, int height) {
        return Buf.floats(read(x, y, width, height, GL11.GL_RGBA, GL11.GL_FLOAT, width * height * 16));
    }

    public static float[] readDepth(int x, int y, int width, int height) {
        return Buf.floats(read(x, y, width, height, GL11.GL_DEPTH_COMPONENT, GL11.GL_FLOAT, width * height * 4));
    }

    public static int[] readStencil(int x, int y, int width, int height) {
        GLSMTextures.glPixelStorei(GL11.GL_PACK_ALIGNMENT, 1);
        final byte[] bytes = read(x, y, width, height, GL11.GL_STENCIL_INDEX, GL11.GL_UNSIGNED_BYTE, width * height);
        GLSMTextures.glPixelStorei(GL11.GL_PACK_ALIGNMENT, 4);
        return texels(width, height, (i, j) -> bytes[j * width + i] & 0xFF);
    }

    public static byte[] level(int target, int texture, int level, int format, int type, int bytes) {
        final boolean face = target >= GL13.GL_TEXTURE_CUBE_MAP_POSITIVE_X && target <= GL13.GL_TEXTURE_CUBE_MAP_NEGATIVE_Z;
        final int binding = face ? GL13.GL_TEXTURE_CUBE_MAP : target;
        final ByteBuffer out = Buf.unwritten(bytes);
        GLSMTextures.glBindTexture(binding, texture);
        GLSMTextures.glGetTexImage(target, level, format, type, out);
        GLSMTextures.glBindTexture(binding, 0);
        return written(out);
    }

    public static int[] rgbaOf(int texture, int level, int width, int height) {
        return Buf.ints(level(GL11.GL_TEXTURE_2D, texture, level, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, width * height * 4));
    }

    public static float[] floatsOf(int texture, int level, int width, int height) {
        return Buf.floats(level(GL11.GL_TEXTURE_2D, texture, level, GL11.GL_RGBA, GL11.GL_FLOAT, width * height * 16));
    }

    public static void assertTexels(int width, Texel expected, int[] actual, String what) {
        assertNear(width, expected, actual, 0, what);
    }

    public static void assertAll(int expected, int[] actual, String what) {
        assertTexels(actual.length, (x, y) -> expected, actual, what);
    }

    public static void assertNear(int width, Texel expected, int[] actual, int tolerance, String what) {
        for (int i = 0; i < actual.length; i++) {
            final int wanted = expected.at(i % width, i / width);
            for (int shift = 0; shift < 32; shift += 8) {
                if (Math.abs((wanted >>> shift & 0xFF) - (actual[i] >>> shift & 0xFF)) <= tolerance) continue;
                assertEquals(hex(wanted), hex(actual[i]), what + ": texel (" + i % width + ", " + i / width + ")");
            }
        }
    }

    public static String hex(int texel) {
        return String.format("%08x", texel);
    }
}
