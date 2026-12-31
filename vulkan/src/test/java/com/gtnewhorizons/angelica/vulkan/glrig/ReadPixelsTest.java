package com.gtnewhorizons.angelica.vulkan.glrig;

import com.gtnewhorizons.angelica.glsm.GLSMBuffers;
import com.gtnewhorizons.angelica.glsm.GLSMDraws;
import com.gtnewhorizons.angelica.glsm.GLSMFramebuffer;
import com.gtnewhorizons.angelica.glsm.GLSMTextures;
import com.gtnewhorizons.angelica.glsm.suite.Buf;
import com.gtnewhorizons.angelica.glsm.suite.GlSuite;
import com.gtnewhorizons.angelica.glsm.suite.Tex;
import org.junit.jupiter.api.Test;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL21;
import org.lwjgl.opengl.GL30;

import static com.gtnewhorizons.angelica.glsm.suite.Tex.TEXTURE_SIZE;
import static com.gtnewhorizons.angelica.glsm.suite.Tex.rgba;
import static com.gtnewhorizons.angelica.glsm.suite.Tex.texel;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;

@VkGlRig
class ReadPixelsTest extends GlSuite {

    private static final int READ = GL30.GL_READ_FRAMEBUFFER;
    private static final int PACK = GL21.GL_PIXEL_PACK_BUFFER;
    private static final int RGBA = GL11.GL_RGBA;
    private static final int UBYTE = GL11.GL_UNSIGNED_BYTE;
    private static final int OLD = 0x5A5A5A5A;

    private int packBuffer(int bytes) {
        final int buffer = buf.filled(Buf.unwritten(bytes));
        GLSMBuffers.glBindBuffer(PACK, buffer);
        return buffer;
    }

    private static int[] ints(int width, int height, int format, int type, int bytes) {
        return Buf.ints(Tex.read(0, 0, width, height, format, type, bytes));
    }

    @Test
    void rowsThatDoNotFitAreLeftOut() {
        tex.reads(tex.colors(GL11.GL_RGBA8));
        Tex.assertTexels(4, (x, y) -> y < 2 ? texel(x, y) : OLD, ints(4, 3, RGBA, UBYTE, 40), "the buffer holds two and a half of three rows");
    }

    @Test
    void luminanceIsTheSum() {
        tex.reads(tex.filled(GL11.GL_RGBA8, 2, 1, rgba(10, 20, 33, 44), rgba(100, 101, 102, 7)));
        assertArrayEquals(new byte[] {63, (byte) 255}, Tex.read(0, 0, 2, 1, GL11.GL_LUMINANCE, UBYTE, 2));
        assertArrayEquals(new byte[] {63, 44, (byte) 255, 7}, Tex.read(0, 0, 2, 1, GL11.GL_LUMINANCE_ALPHA, UBYTE, 4));
        tex.reads(tex.texture(GL30.GL_RGBA32F, 1, 1, RGBA, GL11.GL_FLOAT, Float.floatToRawIntBits(1.5f), Float.floatToRawIntBits(-0.25f), Float.floatToRawIntBits(2f), 0));
        assertArrayEquals(new float[] {3.25f}, Buf.floats(Tex.read(0, 0, 1, 1, GL11.GL_LUMINANCE, GL11.GL_FLOAT, 4)));
    }

    private static void assertSubmits(int expected, String what, Runnable read) {
        GLSMDraws.glFlush();
        final long before = GlRig.submits();
        read.run();
        assertEquals(expected, GlRig.submits() - before, what);
    }

    private int depthsAndStencils() {
        final int[] words = Tex.texels(TEXTURE_SIZE * 2, TEXTURE_SIZE, (x, y) -> (x & 1) == 0 ? Float.floatToRawIntBits(Tex.depth(x / 2, y)) : Tex.stencil(x / 2, y));
        return tex.texture(GL30.GL_DEPTH32F_STENCIL8, TEXTURE_SIZE, TEXTURE_SIZE, GL30.GL_DEPTH_STENCIL, GL30.GL_FLOAT_32_UNSIGNED_INT_24_8_REV, words);
    }

    @Test
    void onlyAReadIntoClientMemorySubmits() {
        tex.reads(tex.colors(GL11.GL_RGBA8));
        Tex.attach(READ, GL30.GL_DEPTH_STENCIL_ATTACHMENT, depthsAndStencils());
        assertSubmits(1, "client memory", () -> Tex.readRgba(0, 0, TEXTURE_SIZE, TEXTURE_SIZE));
        packBuffer(1024);
        assertSubmits(0, "depth", () -> GLSMFramebuffer.glReadPixels(2, 3, 4, 2, GL11.GL_DEPTH_COMPONENT, GL11.GL_FLOAT, 0L));
        assertSubmits(0, "stencil", () -> GLSMFramebuffer.glReadPixels(2, 3, 4, 2, GL11.GL_STENCIL_INDEX, UBYTE, 32L));
        GLSMTextures.glPixelStorei(GL11.GL_PACK_ALIGNMENT, 8);
        GLSMTextures.glPixelStorei(GL11.GL_PACK_ROW_LENGTH, 13);
        assertSubmits(0, "padded rows", () -> GLSMFramebuffer.glReadPixels(0, 0, 8, 8, RGBA, UBYTE, 8L));
        assertSubmits(0, "cut rows", () -> GLSMFramebuffer.glReadPixels(-2, -1, 7, 5, RGBA, UBYTE, 8L));
    }
}
