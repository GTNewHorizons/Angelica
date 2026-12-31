package com.gtnewhorizons.angelica.vulkan.glrig;

import com.gtnewhorizons.angelica.glsm.GLSMBuffers;
import com.gtnewhorizons.angelica.glsm.GLSMDraws;
import com.gtnewhorizons.angelica.glsm.GLSMQueries;
import com.gtnewhorizons.angelica.glsm.GLSMTextures;
import com.gtnewhorizons.angelica.glsm.RenderSystem;
import com.gtnewhorizons.angelica.glsm.suite.Buf;
import com.gtnewhorizons.angelica.glsm.suite.GlSuite;
import com.gtnewhorizons.angelica.glsm.suite.Tex;
import com.gtnewhorizons.angelica.glsm.testutil.Reflect;
import com.gtnewhorizons.angelica.vulkan.gl.GlRigAccess;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.lwjgl.opengl.EXTTextureCompressionS3TC;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL12;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL21;
import org.lwjgl.opengl.GL30;
import org.lwjgl.opengl.GL31;
import org.lwjgl.opengl.GL43;

import java.util.Arrays;

import static com.gtnewhorizons.angelica.glsm.suite.Tex.TEXTURE_SIZE;
import static com.gtnewhorizons.angelica.glsm.suite.Tex.texel;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

@VkGlRig
class TextureCallsTest extends GlSuite {

    private static final int T2D = GL11.GL_TEXTURE_2D;
    private static final int T3D = GL12.GL_TEXTURE_3D;
    private static final int ARRAY = GL30.GL_TEXTURE_2D_ARRAY;
    private static final int TB = GL31.GL_TEXTURE_BUFFER;
    private static final int RGBA = GL11.GL_RGBA;
    private static final int RGBA8 = GL11.GL_RGBA8;
    private static final int UBYTE = GL11.GL_UNSIGNED_BYTE;
    private static final int LUMINANCE_ALPHA = GL11.GL_LUMINANCE_ALPHA;

    @Test
    void aShortBufferGivesTheRowsItHas() {
        final byte[] tight = Buf.pattern(75, 17);
        final int flat = tex.black(RGBA8, 5, 5);
        GLSMTextures.glTexSubImage2D(T2D, 0, 0, 0, 5, 5, GL11.GL_RGB, UBYTE, Buf.direct(tight));
        GLSMTextures.glTexSubImage2D(T2D, 0, 0, 0, 5, 5, RGBA, UBYTE, Buf.unwritten(16).limit(0));
        Tex.assertTexels(5, (x, y) -> y == 4 ? 0 : 0xFF000000 | Buf.view(tight).getInt(y * 16 + x * 3), Tex.rgbaOf(flat, 0, 5, 5), "2D");
        final int volume = tex.texture(T3D);
        Tex.image3D(T3D, RGBA8, 2, 2, 3, RGBA, UBYTE, new int[12]);
        GLSMTextures.glTexSubImage3D(T3D, 0, 0, 0, 0, 2, 2, 3, RGBA, UBYTE, Buf.words(1, 2, 3, 4, 5, 6, 7).limit(28));
        assertArrayEquals(new int[] {1, 2, 3, 4, 5, 6, 0, 0, 0, 0, 0, 0}, Buf.ints(Tex.level(T3D, volume, 0, RGBA, UBYTE, 48)), "3D");
        final int read = tex.filled(RGBA8, 2, 3, 1, 2, 3, 4, 5, 6);
        assertArrayEquals(new int[] {1, 2, 3, 4, 0x5A5A5A5A}, Buf.ints(Tex.level(T2D, read, 0, RGBA, UBYTE, 20)), "glGetTexImage");
    }

    @Test
    void aThreadWithoutAContextUsesNamesOnly() throws InterruptedException {
        final int from = tex.colors(RGBA8);
        final int to = tex.black(RGBA8, TEXTURE_SIZE, TEXTURE_SIZE);
        final int cleared = tex.black(RGBA8, TEXTURE_SIZE, TEXTURE_SIZE);
        final int defined = tex.texture(T2D);
        GLSMDraws.glFlush();
        Worker.run("worker", () -> {
            assertThrows(IllegalStateException.class, () -> GlRig.backend().texSubImage2D(T2D, 0, 0, 0, 1, 1, RGBA, UBYTE, Buf.words(1)));
            assertThrows(IllegalStateException.class, () -> GLSMTextures.glGetTexImage(T2D, 0, RGBA, UBYTE, Buf.unwritten(256)));
            GlRig.backend().textureImage2DEXT(defined, T2D, 0, RGBA8, 2, 1, 0, RGBA, UBYTE, Buf.words(1, 2));
            RenderSystem.textureSubImage2D(defined, T2D, 0, 1, 0, 1, 1, RGBA, UBYTE, Buf.words(3));
            GLSMTextures.glCopyImageSubData(from, T2D, 0, 0, 0, 0, to, T2D, 0, 0, 0, 0, TEXTURE_SIZE, TEXTURE_SIZE, 1);
            GLSMTextures.glClearTexImage(cleared, 0, RGBA, UBYTE, Buf.words(61));
        });
        assertArrayEquals(new int[] {1, 3}, Tex.rgbaOf(defined, 0, 2, 1), "defined");
        Tex.assertTexels(TEXTURE_SIZE, Tex::texel, Tex.rgbaOf(to, 0, TEXTURE_SIZE, TEXTURE_SIZE), "copied");
        Tex.assertAll(61, Tex.rgbaOf(cleared, 0, TEXTURE_SIZE, TEXTURE_SIZE), "cleared");
    }

    @Test
    void whatAnotherContextDefinesIsSampledByTheNextDraw() throws InterruptedException {
        final int texture = tex.texture(T2D);
        for (int size : new int[] {256, 128}) {
            final int right = size == 256 ? Tex.GREEN : Tex.BLUE;
            Worker.withContext("defines " + size, () -> {
                GLSMTextures.glBindTexture(T2D, texture);
                Tex.image(T2D, 0, RGBA8, size, size, RGBA, UBYTE, Tex.texels(size, size, (x, _) -> x < size / 2 ? Tex.RED : right));
                GLSMTextures.glBindTexture(T2D, 0);
            }).join();
            GLSMTextures.glBindTexture(T2D, texture);
            assertArrayEquals(size == 256 ? new float[] {1, 0, 0, 1, 0, 1, 0, 1} : new float[] {1, 0, 0, 1, 0, 0, 1, 1}, draw.fetch(2, "uniform sampler2D tex;", "texture(tex, vec2(0.25 + 0.5 * float(i), 0.5))"), "image of " + size);
        }
    }

    private static final int WIDE = 4096;
    private static final int TALL = 1100;

    private int luminance(int target, int seed) {
        final int name = tex.texture(target);
        final int layers = target == T2D ? 1 : 2;
        GLSMTextures.glPixelStorei(GL11.GL_UNPACK_ALIGNMENT, 1);
        Tex.define(target, 0, GL11.GL_LUMINANCE8_ALPHA8, WIDE, TALL, layers, LUMINANCE_ALPHA, UBYTE, Buf.direct(Buf.pattern(WIDE * TALL * layers * 2, seed)));
        return name;
    }

    private static void assertLuminance(int target, int texture, int seed, String what) {
        final byte[] expected = Buf.pattern(WIDE * TALL * (target == T2D ? 1 : 2) * 2, seed);
        final int at = Arrays.mismatch(expected, Tex.level(target, texture, 0, LUMINANCE_ALPHA, UBYTE, expected.length));
        assertEquals(-1, at, () -> what + ", byte " + at % (WIDE * 2) + " of row " + at / (WIDE * 2));
    }

    @ParameterizedTest
    @ValueSource(ints = {T2D, ARRAY})
    void texelsAreConvertedBetweenTwoStorages(int target) {
        final int narrow = luminance(target, 40);
        final int wide = luminance(target, 90);
        TextureFormatChangeTest.makeAttachable(wide, target == T2D ? -1 : 0);
        assertNotEquals(GlRigAccess.image(GlRig.session(), narrow).format().vkFormat(), GlRigAccess.image(GlRig.session(), wide).format().vkFormat());
        assertLuminance(target, wide, 90, "moved to the other storage");
        GLSMTextures.glCopyImageSubData(narrow, target, 0, 0, 0, 0, wide, target, 0, 0, 0, 0, WIDE, TALL, target == T2D ? 1 : 2);
        assertLuminance(target, wide, 40, "copied into it");
        final int back = luminance(target, 3);
        GLSMTextures.glCopyImageSubData(wide, target, 0, 0, 0, 0, back, target, 0, 0, 0, 0, WIDE, TALL, target == T2D ? 1 : 2);
        assertLuminance(target, back, 40, "and out of it");
    }

    private static final int READ_WIDTH = 1024;
    private static final int UPLOAD_WIDTH = 2048;
    private static final int RGBA32F_BYTES = 4 * Float.BYTES;

    private static long pieceBytes(String owner) {
        return Reflect.<Long>getStatic(Reflect.get(GlRig.session().recorder(), owner).getClass(), "PIECE_BYTES");
    }

    private static int oneRowMoreThanAPiece(String owner, int rowBytes) {
        return Math.toIntExact(pieceBytes(owner) / rowBytes) + 1;
    }

    private static void assertGivenBack(String owner, String block) {
        final long kept = Reflect.<Long>get(Reflect.get(Reflect.get(GlRig.session().recorder(), owner), block), "capacity");
        assertTrue(kept <= pieceBytes(owner), () -> owner + " keeps " + kept + " bytes");
    }

    @Test
    void memoryForALargeTransferIsGivenBack() {
        final int readHeight = oneRowMoreThanAPiece("textureReadback", READ_WIDTH * RGBA32F_BYTES);
        final int readBytes = READ_WIDTH * readHeight * 3 * Float.BYTES;
        final int shared = tex.texture(GL30.GL_RGB9_E5, READ_WIDTH, readHeight, GL11.GL_RGB, GL11.GL_FLOAT);
        Tex.level(T2D, shared, 0, GL11.GL_RGB, GL11.GL_FLOAT, readBytes);
        assertGivenBack("textureReadback", "scratch");
        final int pack = buf.empty(readBytes);
        GLSMTextures.glBindTexture(T2D, shared);
        GLSMBuffers.glBindBuffer(GL21.GL_PIXEL_PACK_BUFFER, pack);
        GLSMTextures.glGetTexImage(T2D, 0, GL11.GL_RGB, GL11.GL_FLOAT, 0L);
        GLSMBuffers.glBindBuffer(GL21.GL_PIXEL_PACK_BUFFER, 0);
        assertGivenBack("textureReadback", "scratch");

        final int uploadHeight = oneRowMoreThanAPiece("textureUploads", UPLOAD_WIDTH * Integer.BYTES);
        final int lastRow = uploadHeight - 1;
        final int swapped = tex.texture(RGBA8, UPLOAD_WIDTH, uploadHeight, RGBA, UBYTE);
        final int unpack = buf.filled(Buf.words(Tex.texels(UPLOAD_WIDTH, uploadHeight, (_, y) -> y == lastRow ? Tex.RED : Tex.GREEN)));
        GLSMTextures.glBindTexture(T2D, swapped);
        GLSMBuffers.glBindBuffer(GL21.GL_PIXEL_UNPACK_BUFFER, unpack);
        GLSMTextures.glTexSubImage2D(T2D, 0, 0, 0, UPLOAD_WIDTH, uploadHeight, GL12.GL_BGRA, UBYTE, 0L);
        GLSMBuffers.glBindBuffer(GL21.GL_PIXEL_UNPACK_BUFFER, 0);
        assertGivenBack("textureUploads", "bufferPixels");
        Tex.assertTexels(UPLOAD_WIDTH, (_, y) -> y == lastRow ? Tex.BLUE : Tex.GREEN, Tex.rgbaOf(swapped, 0, UPLOAD_WIDTH, uploadHeight), "uploaded");
    }

    @Test
    void copiesAndReadsStayInTheRecording() {
        final int flat = tex.colors(RGBA8);
        final int volume = tex.texture(T3D);
        Tex.image3D(T3D, RGBA8, 1, 1, 4, RGBA, UBYTE, 1, 2, 3, 4);
        final int pack = buf.empty(TEXTURE_SIZE * TEXTURE_SIZE * 4);
        GlRig.settle();
        final long submits = GlRig.submits();
        GLSMTextures.glCopyImageSubData(flat, T2D, 0, 0, 0, 0, flat, T2D, 0, 1, 0, 0, TEXTURE_SIZE - 1, TEXTURE_SIZE, 1);
        GLSMTextures.glCopyImageSubData(volume, T3D, 0, 0, 0, 0, volume, T3D, 0, 0, 0, 1, 1, 1, 3);
        GLSMTextures.glBindTexture(T2D, flat);
        GLSMBuffers.glBindBuffer(GL21.GL_PIXEL_PACK_BUFFER, pack);
        GLSMTextures.glGetTexImage(T2D, 0, RGBA, UBYTE, 0L);
        GLSMBuffers.glBindBuffer(GL21.GL_PIXEL_PACK_BUFFER, 0);
        GLSMTextures.glTexSubImage2D(T2D, 0, 0, 0, TEXTURE_SIZE, TEXTURE_SIZE, RGBA, UBYTE, Buf.words(new int[TEXTURE_SIZE * TEXTURE_SIZE]));
        assertEquals(submits, GlRig.submits());
        Tex.assertTexels(TEXTURE_SIZE, (x, y) -> texel(Math.max(0, x - 1), y), Buf.ints(pack, TEXTURE_SIZE * TEXTURE_SIZE), "read before the upload");
        Tex.assertAll(0, Tex.rgbaOf(flat, 0, TEXTURE_SIZE, TEXTURE_SIZE), "uploaded");
        assertArrayEquals(new int[] {1, 1, 2, 3}, Buf.ints(Tex.level(T3D, volume, 0, RGBA, UBYTE, 16)), "volume");
    }

    @Test
    void blocksAreStoredUncompressed() {
        final int[] texels = Tex.texels(4, 4, Tex::texel);
        final int blocks = tex.filled(EXTTextureCompressionS3TC.GL_COMPRESSED_RGBA_S3TC_DXT5_EXT, 4, 4, texels);
        assertArrayEquals(texels, Tex.rgbaOf(blocks, 0, 4, 4));
        final int copy = tex.filled(EXTTextureCompressionS3TC.GL_COMPRESSED_RGBA_S3TC_DXT5_EXT, 4, 4, new int[16]);
        GLSMTextures.glCopyImageSubData(blocks, T2D, 0, 0, 0, 0, copy, T2D, 0, 0, 0, 0, 4, 4, 1);
        assertArrayEquals(texels, Tex.rgbaOf(copy, 0, 4, 4));
        GLSMTextures.glBindTexture(T2D, copy);
        assertEquals(texels[6] & 0xFF, draw.fetch(1, "uniform sampler2D tex;", "texelFetch(tex, ivec2(2, 1), 0)")[0] * 255f, 0.01f);
    }

    private void assertFetched(String what, float first) {
        assertArrayEquals(new float[] {first, 0, 0, first == 0 ? 0 : 1}, draw.fetch(1, "uniform samplerBuffer tex;", "texelFetch(tex, i)"), what);
    }

    @Test
    @Tag("vk-gl-rig-fallback")
    void aBufferTextureWithoutTexelsReadsZero() {
        assertFetched("the default texture", 0);
        GLSMTextures.glBindTexture(TB, tex.gen());
        assertFetched("no buffer", 0);
        GLSMTextures.glTexBuffer(TB, GL30.GL_RGBA32F, buf.empty(8));
        assertFetched("a buffer shorter than one texel", 0);
        final int offset = Math.max(GLSMQueries.glGetInteger(GL43.GL_TEXTURE_BUFFER_OFFSET_ALIGNMENT), 16);
        final int buffer = buf.empty(offset + 4L);
        GLSMTextures.glTexBufferRange(TB, GL30.GL_R32F, buffer, offset, 4);
        GLSMBuffers.glBindBuffer(TB, buffer);
        GLSMBuffers.glBufferData(TB, offset - 4L, GL15.GL_STATIC_DRAW);
        assertFetched("a buffer that ends before the range", 0);
        GLSMBuffers.glBufferData(TB, offset + 4L, GL15.GL_STATIC_DRAW);
        Buf.write(buffer, offset, Buf.elements(GL11.GL_FLOAT, 7));
        assertFetched("grown back", 7);
        GLSMBuffers.glMapBufferRange(TB, offset, 4, GL30.GL_MAP_WRITE_BIT | GL30.GL_MAP_INVALIDATE_RANGE_BIT).put(Buf.elements(GL11.GL_FLOAT, 8));
        GLSMBuffers.glDeleteBuffers(buffer);
        assertFetched("deleted while it was mapped", 8);
    }
}
