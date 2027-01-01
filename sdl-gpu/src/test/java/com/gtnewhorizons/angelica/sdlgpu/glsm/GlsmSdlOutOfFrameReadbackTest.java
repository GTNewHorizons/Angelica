package com.gtnewhorizons.angelica.sdlgpu.glsm;

import com.gtnewhorizons.angelica.glsm.GLSMFramebuffer;
import com.gtnewhorizons.angelica.glsm.GLSMTextures;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL13;

import java.nio.ByteBuffer;

import static org.junit.jupiter.api.Assertions.fail;

@Tag("glsm-sdl")
@ExtendWith(GlsmSdlOutOfFrameExtension.class)
class GlsmSdlOutOfFrameReadbackTest {

    private static final int TEX_SIZE = 64;

    @Test
    void outOfFrameTexImageReadback() {
        final ByteBuffer pattern = pattern(TEX_SIZE, TEX_SIZE, 1);
        final int tex = GlsmSdlHeadlessRig.newNearestTexture();
        GLSMTextures.glTexImage2D(GL11.GL_TEXTURE_2D, 0, GL11.GL_RGBA8, TEX_SIZE, TEX_SIZE, 0, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, pattern);
        assertReadback(tex, TEX_SIZE, TEX_SIZE, pattern);
        GLSMTextures.glDeleteTextures(tex);
    }

    @ParameterizedTest(name = "in frame: {0}")
    @ValueSource(booleans = {true, false})
    void copyImageSubDataReadback(boolean inFrame) {
        if (inFrame) GlsmSdlHeadlessRig.beginFrame();
        copyAndReadBack(inFrame ? 3 : 4);
    }

    private static void copyAndReadBack(int seed) {
        final ByteBuffer pattern = pattern(TEX_SIZE, TEX_SIZE, seed);
        final int src = GlsmSdlHeadlessRig.newNearestTexture();
        GLSMTextures.glTexImage2D(GL11.GL_TEXTURE_2D, 0, GL11.GL_RGBA8, TEX_SIZE, TEX_SIZE, 0, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, pattern);
        final int dst = GlsmSdlHeadlessRig.newNearestTexture();
        GLSMTextures.glTexImage2D(GL11.GL_TEXTURE_2D, 0, GL11.GL_RGBA8, TEX_SIZE, TEX_SIZE, 0, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, (ByteBuffer) null);
        GLSMTextures.glCopyImageSubData(src, GL11.GL_TEXTURE_2D, 0, 0, 0, 0, dst, GL11.GL_TEXTURE_2D, 0, 0, 0, 0, TEX_SIZE, TEX_SIZE, 1);
        assertReadback(dst, TEX_SIZE, TEX_SIZE, pattern);
        GLSMTextures.glDeleteTextures(src);
        GLSMTextures.glDeleteTextures(dst);
    }

    @Test
    void anRgbTextureHoldsAlphaOne() {
        final ByteBuffer expected = pattern(TEX_SIZE, TEX_SIZE, 5);
        int source = 0;
        for (int i = 0; i < 3; i++) {
            final int texture = GlsmSdlHeadlessRig.newNearestTexture();
            GLSMTextures.glTexImage2D(GL11.GL_TEXTURE_2D, 0, i == 1 ? GL11.GL_RGB8 : GL11.GL_RGBA8, TEX_SIZE, TEX_SIZE, 0, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, i == 0 ? expected : null);
            if (i > 0) {
                final int fbo = GlsmSdlHeadlessRig.fboWithColor(source, 0);
                GLSMTextures.glCopyTexSubImage2D(GL11.GL_TEXTURE_2D, 0, 0, 0, 0, 0, TEX_SIZE, i == 1 ? TEX_SIZE / 2 : TEX_SIZE);
                GLSMFramebuffer.glDeleteFramebuffers(fbo);
                GLSMTextures.glDeleteTextures(source);
            }
            source = texture;
        }
        for (int i = 0; i < TEX_SIZE * TEX_SIZE; i++) expected.putInt(i * 4, (i < TEX_SIZE * TEX_SIZE / 2 ? expected.getInt(i * 4) : 0) | 0xFF000000);
        assertReadback(source, TEX_SIZE, TEX_SIZE, expected);
        GLSMTextures.glDeleteTextures(source);
    }

    private static ByteBuffer pattern(int w, int h, int seed) {
        final ByteBuffer buf = BufferUtils.createByteBuffer(w * h * 4);
        for (int i = 0; i < w * h; i++) {
            buf.put((byte) (i * 7 + seed));
            buf.put((byte) (i * 13 + 0x40));
            buf.put((byte) (i * 29 + seed * 3));
            buf.put((byte) (0x80 | i));
        }
        return buf.flip();
    }

    private static void assertReadback(int tex, int w, int h, ByteBuffer expected) {
        GLSMTextures.glActiveTexture(GL13.GL_TEXTURE0);
        GLSMTextures.glBindTexture(GL11.GL_TEXTURE_2D, tex);
        final ByteBuffer got = BufferUtils.createByteBuffer(w * h * 4);
        for (int i = 0; i < got.capacity(); i++) got.put(i, (byte) 0xCD);
        GLSMTextures.glGetTexImage(GL11.GL_TEXTURE_2D, 0, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, got);

        final int n = w * h * 4;
        int mismatches = 0;
        int zeros = 0;
        int untouched = 0;
        int first = -1;
        for (int i = 0; i < n; i++) {
            final int g = got.get(i) & 0xFF;
            if (g == 0) zeros++;
            if (g == 0xCD) untouched++;
            if (g != (expected.get(i) & 0xFF)) {
                mismatches++;
                if (first < 0) first = i;
            }
        }
        if (mismatches == 0) return;
        fail("readback mismatch: " + mismatches + "/" + n + " bytes differ, zeroBytes=" + zeros + " untouched0xCD=" + untouched + ", firstMismatch=" + first + "\n expected[0..16]=" + hex(expected, 16) + "\n actual[0..16]  =" + hex(got, 16));
    }

    private static String hex(ByteBuffer buf, int count) {
        final StringBuilder sb = new StringBuilder();
        for (int i = 0; i < count; i++) sb.append(String.format(" %02x", buf.get(i) & 0xFF));
        return sb.toString();
    }
}
