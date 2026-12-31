package com.gtnewhorizons.angelica.glsm.suite;

import com.gtnewhorizons.angelica.glsm.GLSMBuffers;
import com.gtnewhorizons.angelica.glsm.GLSMDepthStencilAlpha;
import com.gtnewhorizons.angelica.glsm.GLSMEnable;
import com.gtnewhorizons.angelica.glsm.GLSMFramebuffer;
import com.gtnewhorizons.angelica.glsm.GLSMQueries;
import com.gtnewhorizons.angelica.glsm.GLSMRasterizer;
import com.gtnewhorizons.angelica.glsm.GLSMTextures;
import com.gtnewhorizons.angelica.glsm.RenderSystem;
import com.gtnewhorizons.angelica.glsm.suite.Tex.Kind;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.ARBTextureFloat;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL12;
import org.lwjgl.opengl.GL13;
import org.lwjgl.opengl.GL14;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL21;
import org.lwjgl.opengl.GL30;
import org.lwjgl.opengl.GL31;

import java.nio.ByteBuffer;
import java.nio.IntBuffer;
import java.util.Arrays;
import java.util.function.Consumer;
import java.util.stream.Stream;

import static com.gtnewhorizons.angelica.glsm.suite.Tex.BLUE;
import static com.gtnewhorizons.angelica.glsm.suite.Tex.C0;
import static com.gtnewhorizons.angelica.glsm.suite.Tex.GREEN;
import static com.gtnewhorizons.angelica.glsm.suite.Tex.RED;
import static com.gtnewhorizons.angelica.glsm.suite.Tex.TEXTURE_SIZE;
import static com.gtnewhorizons.angelica.glsm.suite.Tex.WHITE;
import static com.gtnewhorizons.angelica.glsm.suite.Tex.rgba;
import static com.gtnewhorizons.angelica.glsm.suite.Tex.texel;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;

public abstract class TextureCopySuite extends GlSuite {

    private static final int T1D = GL11.GL_TEXTURE_1D;
    private static final int T2D = GL11.GL_TEXTURE_2D;
    private static final int T3D = GL12.GL_TEXTURE_3D;
    private static final int LINES = GL30.GL_TEXTURE_1D_ARRAY;
    private static final int ARRAY = GL30.GL_TEXTURE_2D_ARRAY;
    private static final int CUBE = GL13.GL_TEXTURE_CUBE_MAP;
    private static final int FACE = GL13.GL_TEXTURE_CUBE_MAP_POSITIVE_X;
    private static final int RENDERBUFFER = GL30.GL_RENDERBUFFER;
    private static final int READ = GL30.GL_READ_FRAMEBUFFER;
    private static final int FBO = GL30.GL_FRAMEBUFFER;
    private static final int RGBA = GL11.GL_RGBA;
    private static final int RGBA8 = GL11.GL_RGBA8;
    private static final int UBYTE = GL11.GL_UNSIGNED_BYTE;
    private static final int FLOAT = GL11.GL_FLOAT;
    private static final int DEPTH = GL11.GL_DEPTH_COMPONENT;
    private static final int DEPTH_STENCIL = GL30.GL_DEPTH_STENCIL;
    private static final int UINT_24_8 = GL30.GL_UNSIGNED_INT_24_8;
    private static final int ALPHA = 0xFF000000;

    private static int seeded(int seed, int i) {
        return rgba(i % 16 * 15 + seed, i / 16 * 30 + seed, i * 7 + seed & 0xFF, 255 - i);
    }

    private static int[] seeded(int seed, Kind kind, int level) {
        return Tex.texels(kind.texels(level), 1, (x, y) -> seeded(seed + level * 5, x));
    }

    private static void level(Kind kind, int level, int internalFormat, int... texels) {
        final int[] e = kind.extent(level);
        final int image = e[0] * e[1];
        for (int face = 0; kind == Kind.CUBE_MAP && face < 6; face++) Tex.image(FACE + face, level, internalFormat, e[0], e[1], RGBA, UBYTE, Arrays.copyOfRange(texels, face * image, face * image + image));
        if (kind != Kind.CUBE_MAP) Tex.define(kind.target, level, internalFormat, e[0], e[1], e[2], RGBA, UBYTE, Buf.words(texels));
    }

    private int filled(Kind kind, int seed) {
        if (kind == Kind.BUFFER) {
            final int name = tex.renderbuffer(RGBA8, 4, 4, 0);
            tex.fbo(FBO);
            GLSMFramebuffer.glFramebufferRenderbuffer(FBO, C0, RENDERBUFFER, name);
            for (int i = 0; i < 16; i++) {
                Tex.scissor(i % 4, i / 4, 1, 1);
                Tex.clear(seeded(seed, i));
            }
            Tex.noScissor();
            return name;
        }
        final int name = tex.texture(kind.target);
        Tex.maxLevel(kind.target, 1);
        for (int level = 0; level < 2; level++) level(kind, level, RGBA8, seeded(seed, kind, level));
        return name;
    }

    private int[] texels(Kind kind, int name, int level) {
        final int[] e = kind.extent(level);
        if (kind == Kind.BUFFER) {
            tex.fbo(READ);
            GLSMFramebuffer.glFramebufferRenderbuffer(READ, C0, RENDERBUFFER, name);
            return Tex.readRgba(0, 0, 4, 4);
        }
        if (kind != Kind.CUBE_MAP) return draw.texels(kind.target, name, level, e[0], e[1], e[2]);
        final int[] out = new int[kind.texels(level)];
        for (int face = 0; face < 6; face++) System.arraycopy(Buf.ints(Tex.level(FACE + face, name, level, RGBA, UBYTE, e[0] * e[1] * 4)), 0, out, face * e[0] * e[1], e[0] * e[1]);
        return out;
    }

    static Stream<Arguments> packRows() {
        return Stream.of(Kind.LINE, Kind.LINE_ARRAY, Kind.FLAT, Kind.FLAT_ARRAY, Kind.VOLUME, Kind.CUBE_ARRAY).flatMap(kind -> Stream.of(Arguments.of(kind, false), Arguments.of(kind, true)));
    }

    @ParameterizedTest(name = "{0}, into a pack buffer: {1}")
    @MethodSource("packRows")
    void thePackStateGivesEachTexelItsPlace(Kind kind, boolean packBuffer) {
        for (int components = 3; components < 5; components++) assertPacked(kind, components, packBuffer);
    }

    private void assertPacked(Kind kind, int components, boolean packBuffer) {
        final int stride = components == 3 ? 24 : 32;
        final int skipRows = kind == Kind.LINE ? 0 : 1;
        final int skipImages = kind.size[2] > 1 ? 1 : 0;
        final int start = packBuffer ? 16 : 0;
        final int texture = filled(kind, 3);
        GLSMTextures.glPixelStorei(GL11.GL_PACK_ALIGNMENT, 8);
        GLSMTextures.glPixelStorei(GL11.GL_PACK_ROW_LENGTH, 7);
        // Drivers differ in whether it spaces the lines of a 1D array.
        GLSMTextures.glPixelStorei(GL12.GL_PACK_IMAGE_HEIGHT, kind == Kind.LINE_ARRAY ? 0 : 7);
        GLSMTextures.glPixelStorei(GL11.GL_PACK_SKIP_PIXELS, 2);
        GLSMTextures.glPixelStorei(GL11.GL_PACK_SKIP_ROWS, skipRows);
        GLSMTextures.glPixelStorei(GL12.GL_PACK_SKIP_IMAGES, skipImages);
        final int gl = components == 3 ? GL11.GL_RGB : RGBA;
        final byte[] expected = new byte[start + stride * 8 * 8];
        Arrays.fill(expected, Buf.OLD);
        for (int i = 0; i < kind.texels(0); i++) {
            final int at = start + ((i / (kind.size[0] * kind.size[1]) + skipImages) * 7 + i / kind.size[0] % kind.size[1] + skipRows) * stride + (i % kind.size[0] + 2) * components;
            for (int c = 0; c < components; c++) expected[at + c] = (byte) (seeded(3, i) >>> c * 8);
        }
        final byte[] out;
        if (packBuffer) {
            GLSMTextures.glBindTexture(kind.target, texture);
            out = buf.packed(expected.length, () -> GLSMTextures.glGetTexImage(kind.target, 0, gl, UBYTE, start));
        } else {
            out = Tex.level(kind.target, texture, 0, gl, UBYTE, expected.length);
        }
        assertArrayEquals(expected, out, components + " components");
    }

    static Stream<Arguments> copiedFormats() {
        final int red = 0xFF;
        final int rgb = 0xFFFFFF;
        final int all = -1;
        return Stream.of(
            Arguments.of("RGBA8", RGBA8, all, 0), Arguments.of("RGB8", GL11.GL_RGB8, rgb, 0), Arguments.of("RGB", GL11.GL_RGB, rgb, 0),
            Arguments.of("R8", GL30.GL_R8, red, 0), Arguments.of("RG8", GL30.GL_RG8, 0xFFFF, 0), Arguments.of("RGB10_A2", GL11.GL_RGB10_A2, all, 1),
            Arguments.of("RGBA16", GL11.GL_RGBA16, all, 0), Arguments.of("RGBA16F", GL30.GL_RGBA16F, all, 1),
            Arguments.of("R11F_G11F_B10F", GL30.GL_R11F_G11F_B10F, rgb, 4), Arguments.of("RGB9_E5", GL30.GL_RGB9_E5, rgb, 1), Arguments.of("SRGB8_ALPHA8", GL21.GL_SRGB8_ALPHA8, all, 0),
            Arguments.of("LUMINANCE8", GL11.GL_LUMINANCE8, red, 0), Arguments.of("LUMINANCE8_ALPHA8", GL11.GL_LUMINANCE8_ALPHA8, red | ALPHA, 0), Arguments.of("INTENSITY8", GL11.GL_INTENSITY8, red, 0));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("copiedFormats")
    void aFramebufferIsCopiedIntoAnyFormat(String name, int internalFormat, int mask, int tolerance) {
        tex.reads(tex.colors(RGBA8));
        final int texture = tex.texture(T2D);
        GLSMTextures.glCopyTexImage2D(T2D, 0, internalFormat, 0, 0, TEXTURE_SIZE, TEXTURE_SIZE, 0);
        final int alphaStep = internalFormat == GL11.GL_RGB10_A2 ? 85 : 1;
        Tex.assertNear(TEXTURE_SIZE, (x, y) -> (texel(x, y) & 0xFFFFFF | Math.round((texel(x, y) >>> 24) / (float) alphaStep) * alphaStep << 24) & mask | ALPHA & ~mask, Tex.rgbaOf(texture, 0, TEXTURE_SIZE, TEXTURE_SIZE), tolerance, name);
    }

    static Stream<Arguments> clampedFormats() {
        return Stream.of(Arguments.of("RGBA8_SNORM", GL31.GL_RGBA8_SNORM, -1f), Arguments.of("RGBA8", RGBA8, 0f), Arguments.of("RGBA16", GL11.GL_RGBA16, 0f));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("clampedFormats")
    void copiedFloatsAreClamped(String name, int internalFormat, float low) {
        final float[] texels = {-1.5f, -1f, -0.5f, 0f, 0.5f, 1f, 1.5f, 0.25f};
        tex.reads(tex.texture(GL30.GL_RGBA16F, 2, 1, RGBA, FLOAT, Buf.bits(texels)));
        final int texture = tex.texture(T2D);
        GLSMTextures.glCopyTexImage2D(T2D, 0, internalFormat, 0, 0, 2, 1, 0);
        for (int i = 0; i < 8; i++) texels[i] = Math.max(low, Math.min(1f, texels[i]));
        assertArrayEquals(texels, Tex.floatsOf(texture, 0, 2, 1), 0.005f);
    }

    @ParameterizedTest(name = "GL_FRAMEBUFFER_SRGB: {0}")
    @ValueSource(booleans = {false, true})
    void srgbTexelsAreCopiedAsTheyAre(boolean enabled) {
        tex.reads(tex.colors(GL21.GL_SRGB8_ALPHA8));
        if (enabled) GLSMEnable.glEnable(GL30.GL_FRAMEBUFFER_SRGB);
        for (int internalFormat : new int[] {RGBA8, GL11.GL_RGB8}) {
            final int texture = tex.texture(T2D);
            GLSMTextures.glCopyTexImage2D(T2D, 0, internalFormat, 0, 0, TEXTURE_SIZE, TEXTURE_SIZE, 0);
            Tex.assertTexels(TEXTURE_SIZE, (x, y) -> internalFormat == RGBA8 ? texel(x, y) : texel(x, y) | ALPHA, Tex.rgbaOf(texture, 0, TEXTURE_SIZE, TEXTURE_SIZE), "0x" + Integer.toHexString(internalFormat));
        }
    }

    @ParameterizedTest(name = "{2}x{3} at {0},{1}")
    @CsvSource({"1, 2, 5, 4", "-2, -3, 6, 7", "5, 4, 8, 8", "-1, 2, 8, 3", "8, 0, 2, 2", "0, -2, 2, 2", "0, 0, 0, 2"})
    void onlyTheAreaInsideTheFramebufferIsCopied(int x, int y, int width, int height) {
        tex.reads(tex.colors(RGBA8));
        final Tex.Texel old = (u, v) -> rgba(u, v, 9, 9);
        for (int level = 0; level < 2; level++) {
            final int texture = tex.filled(RGBA8, 10 << level, 9 << level, Tex.texels(10 << level, 9 << level, old));
            Tex.maxLevel(T2D, 1);
            Tex.image(T2D, 1, RGBA8, level == 0 ? 5 : 10, level == 0 ? 4 : 9, RGBA, UBYTE, Tex.texels(level == 0 ? 5 : 10, level == 0 ? 4 : 9, old));
            GLSMTextures.glCopyTexSubImage2D(T2D, level, 2, 1, x, y, width, height);
            Tex.assertTexels(10, (u, v) -> {
                final int s = u - 2 + x;
                final int t = v - 1 + y;
                return u >= 2 && v >= 1 && u < 2 + width && v < 1 + height && s >= 0 && t >= 0 && s < TEXTURE_SIZE && t < TEXTURE_SIZE ? texel(s, t) : old.at(u, v);
            }, Tex.rgbaOf(texture, level, 10, 9), "level " + level);
            Tex.assertTexels(level == 0 ? 5 : 20, old, Tex.rgbaOf(texture, 1 - level, level == 0 ? 5 : 20, level == 0 ? 4 : 18), "the other level");
        }
    }

    static Stream<Arguments> copiedParts() {
        final Stream<Kind> kinds = Stream.of(Kind.LINE, Kind.LINE_ARRAY, Kind.VOLUME, Kind.FLAT_ARRAY, Kind.CUBE_MAP, Kind.CUBE_ARRAY);
        return Stream.concat(kinds.map(kind -> Arguments.of(kind, "RGBA8", RGBA8)), Stream.of(Arguments.of(Kind.VOLUME, "RGB8", GL11.GL_RGB8), Arguments.of(Kind.FLAT_ARRAY, "RGB9_E5", GL30.GL_RGB9_E5)));
    }

    @ParameterizedTest(name = "{0}, {1}")
    @MethodSource("copiedParts")
    void aPartOfAnImageIsCopiedInto(Kind kind, String name, int internalFormat) {
        final int source = tex.colors(RGBA8);
        final int opaque = internalFormat == RGBA8 ? 0 : ALPHA;
        for (int level = 0; level < 2; level++) {
            final int copied = level;
            final int texture = filled(kind, 3);
            tex.reads(source);
            GLSMTextures.glBindTexture(kind.target, texture);
            for (int i = 0; opaque != 0 && i < 2; i++) level(kind, i, internalFormat, seeded(3, kind, i));
            final int[] e = kind.extent(level);
            final int last = e[2] - 1;
            final int width = e[0] - 1;
            final int height = Math.min(2, e[1] - 1);
            switch (kind) {
                case LINE -> GLSMTextures.glCopyTexSubImage1D(T1D, level, 1, 3, 4, width);
                case LINE_ARRAY -> GLSMTextures.glCopyTexSubImage2D(LINES, level, 1, 1, 3, 4, width, height);
                case CUBE_MAP -> GLSMTextures.glCopyTexSubImage2D(FACE + last, level, 1, 1, 3, 4, width, height);
                default -> GLSMTextures.glCopyTexSubImage3D(kind.target, level, 1, 1, last, 3, 4, width, height);
            }
            for (int i = 0; i < 2; i++) {
                final int read = i;
                final int[] size = kind.extent(i);
                Tex.assertNear(size[0], (x, row) -> {
                    final int y = row % size[1] - (kind == Kind.LINE ? 0 : 1);
                    final boolean inside = read == copied && row / size[1] == last && x >= 1 && y >= 0 && y < Math.max(1, height);
                    return (inside ? texel(x + 2, y + 4) : seeded(3 + read * 5, row * size[0] + x)) | opaque;
                }, texels(kind, texture, i), opaque == 0 ? 0 : 1, "level " + i + " after a copy into " + level);
            }
        }
    }

    @Test
    void imagesOfLinesAndFacesAreMadeFromTheFramebuffer() {
        tex.reads(tex.colors(RGBA8));
        final int line = tex.texture(T1D);
        GLSMTextures.glCopyTexImage1D(T1D, 0, RGBA8, 1, 5, 7, 0);
        assertArrayEquals(Tex.texels(7, 1, (x, y) -> texel(x + 1, 5)), draw.texels(T1D, line, 0, 7, 1, 1));
        final int cube = filled(Kind.CUBE_MAP, 3);
        GLSMTextures.glCopyTexImage2D(GL13.GL_TEXTURE_CUBE_MAP_NEGATIVE_X, 0, RGBA8, 2, 3, 4, 4, 0);
        GLSMTextures.glTexSubImage2D(GL13.GL_TEXTURE_CUBE_MAP_NEGATIVE_Y, 0, 0, 2, 4, 1, RGBA, UBYTE, Buf.words(RED, RED, RED, RED));
        Tex.assertTexels(4, (x, y) -> y == 14 ? RED : y / 4 == 1 ? texel(x + 2, y - 4 + 3) : seeded(3, y * 4 + x), texels(Kind.CUBE_MAP, cube, 0), "faces");
    }

    static Stream<Arguments> depthFormats() {
        return Stream.of(Arguments.of("DEPTH_COMPONENT32F", GL30.GL_DEPTH_COMPONENT32F), Arguments.of("DEPTH_COMPONENT24", GL14.GL_DEPTH_COMPONENT24), Arguments.of("DEPTH_COMPONENT16", GL14.GL_DEPTH_COMPONENT16));
    }

    static Stream<Arguments> copiedDepthFormats() {
        return Stream.concat(depthFormats(), Stream.of(Arguments.of("DEPTH32F_STENCIL8", GL30.GL_DEPTH32F_STENCIL8)));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("copiedDepthFormats")
    void depthIsCopiedIntoAnyFormat(String name, int internalFormat) {
        final boolean stencil = internalFormat == GL30.GL_DEPTH32F_STENCIL8;
        final int attachment = stencil ? GL30.GL_DEPTH_STENCIL_ATTACHMENT : GL30.GL_DEPTH_ATTACHMENT;
        final int source = stencil ? tex.clearedDepthsAndStencils(internalFormat, true) : tex.depths(GL30.GL_DEPTH_COMPONENT32F);
        tex.fbo(FBO, C0, tex.target(RGBA8, TEXTURE_SIZE, TEXTURE_SIZE));
        Tex.attach(FBO, attachment, source);
        final int texture = tex.texture(T2D);
        GLSMTextures.glCopyTexImage2D(T2D, 0, internalFormat, 1, 2, 6, 5, 0);
        tex.fbo(FBO, C0, tex.target(RGBA8, 6, 5));
        Tex.attach(FBO, attachment, texture);
        final float[] depths = Tex.readDepth(0, 0, 6, 5);
        for (int i = 0; i < 30; i++) assertEquals(Tex.depth(1 + i % 6, 2 + i / 6), depths[i], 1e-5f, "depth " + i);
        if (stencil) assertArrayEquals(Tex.texels(6, 5, (x, y) -> Tex.smallStencil(x + 1, y + 2)), Tex.readStencil(0, 0, 6, 5));
    }

    @ParameterizedTest(name = "depth: {0}")
    @ValueSource(booleans = {false, true})
    void framebufferZeroIsCopied(boolean depth) {
        for (int i = 0; i < 2; i++) {
            if (i == 1) Tex.scissor(4, 3, 2, 1);
            GLSMDepthStencilAlpha.glClearDepth(i == 0 ? 0.25 : 0.75);
            GLSMFramebuffer.glClear(GL11.GL_DEPTH_BUFFER_BIT);
            Tex.clear(i == 0 ? BLUE : RED);
        }
        Tex.noScissor();
        final int texture = depth ? tex.texture(GL14.GL_DEPTH_COMPONENT24, 5, 7, DEPTH, FLOAT) : tex.black(GL11.GL_RGB8, 5, 7);
        GLSMTextures.glCopyTexSubImage2D(T2D, 0, 1, 2, 3, 2, 4, 5);
        if (depth) {
            final float[] depths = Buf.floats(Tex.level(T2D, texture, 0, DEPTH, FLOAT, 140));
            for (int i = 0; i < 20; i++) assertEquals(i == 5 || i == 6 ? 0.75f : 0.25f, depths[(2 + i / 4) * 5 + 1 + i % 4], 1e-6f, "texel " + i);
        } else {
            Tex.assertTexels(5, (x, y) -> x < 1 || y < 2 ? rgba(0, 0, 0, 255) : y == 3 && (x == 2 || x == 3) ? RED : BLUE, Tex.rgbaOf(texture, 0, 5, 7), "color");
        }
    }

    static Stream<Arguments> integerFormats() {
        return Stream.of(Arguments.of("RGBA32I", GL30.GL_RGBA32I, GL11.GL_INT), Arguments.of("RGBA32UI", GL30.GL_RGBA32UI, GL11.GL_UNSIGNED_INT));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("integerFormats")
    void integersAreCopied(String name, int internalFormat, int type) {
        final int[] texels = {-5, 70000, 3, Integer.MIN_VALUE};
        tex.reads(tex.texture(internalFormat, 1, 1, GL30.GL_RGBA_INTEGER, type, texels));
        final int texture = tex.texture(T2D);
        GLSMTextures.glCopyTexImage2D(T2D, 0, internalFormat, 0, 0, 1, 1, 0);
        assertArrayEquals(texels, Buf.ints(Tex.level(T2D, texture, 0, GL30.GL_RGBA_INTEGER, type, 16)));
    }

    @Test
    void namedTexturesNeedNoBinding() {
        final int[] first = Tex.texels(4, 4, Tex::texel);
        final int texture = tex.texture(T2D);
        final int bound = tex.filled(RGBA8, 1, 1, WHITE);
        tex.reads(tex.colors(RGBA8));
        GLSMTextures.glBindTexture(T2D, bound);
        RenderSystem.textureImage2D(texture, T2D, 0, RGBA8, 4, 4, 0, RGBA, UBYTE, Buf.words(first));
        RenderSystem.textureSubImage2D(texture, T2D, 0, 0, 0, 2, 1, RGBA, UBYTE, Buf.words(RED, RED));
        RenderSystem.copyTexSubImage2D(texture, T2D, 0, 1, 1, 5, 6, 3, 2);
        final Tex.Texel expected = (x, y) -> y == 0 && x < 2 ? RED : x >= 1 && y >= 1 && y < 3 ? texel(x + 4, y + 5) : texel(x, y);
        Tex.assertTexels(4, expected, Tex.rgbaOf(texture, 0, 4, 4), "level 0");
        assertArrayEquals(new int[] {WHITE}, Tex.rgbaOf(bound, 0, 1, 1), "the bound texture");
        final int white = tex.filled(RGBA8, 2, 1, WHITE, WHITE);
        GLSMTextures.glBindTexture(T2D, bound);
        RenderSystem.generateMipmaps(white, T2D);
        assertArrayEquals(new int[] {WHITE}, Tex.rgbaOf(white, 1, 1, 1), "mipmaps");
    }

    @Test
    void theTextureMayBeAttachedToTheReadFramebuffer() {
        final int other = tex.black(RGBA8, TEXTURE_SIZE, TEXTURE_SIZE);
        tex.reads(tex.colors(RGBA8));
        Tex.attach(READ, C0 + 1, other);
        GLSMTextures.glBindTexture(T2D, other);
        GLSMTextures.glCopyTexImage2D(T2D, 0, RGBA8, 2, 1, 5, 5, 0);
        Tex.assertTexels(5, (x, y) -> texel(x + 2, y + 1), Tex.rgbaOf(other, 0, 5, 5), "another size");
        GLSMTextures.glBindTexture(T2D, other);
        GLSMTextures.glCopyTexImage2D(T2D, 0, GL30.GL_RGB9_E5, 2, 1, 3, 4, 0);
        Tex.assertNear(3, (x, y) -> texel(x + 2, y + 1) | ALPHA, Tex.rgbaOf(other, 0, 3, 4), 1, "another format");
    }

    @ParameterizedTest(name = "{0}")
    @EnumSource(value = Kind.class, names = {"LINE", "LINE_ARRAY", "FLAT", "FLAT_ARRAY", "VOLUME", "CUBE_MAP", "CUBE_ARRAY"})
    void mipmapsAverageEachImage(Kind kind) {
        final int texture = filled(kind, 3);
        GLSMTextures.glBindTexture(kind.target, texture);
        GLSMTextures.glGenerateMipmap(kind.target);
        final int[] from = kind.extent(0);
        final int[] to = kind.extent(1);
        Tex.assertNear(to[0], (x, row) -> {
            int out = 0;
            for (int shift = 0; shift < 32; shift += 8) {
                int sum = 0;
                for (int i = 0; i < 8; i++) {
                    final int y = row % to[1] * (from[1] / to[1]) + (from[1] == to[1] ? 0 : i >> 1 & 1);
                    final int z = row / to[1] * (from[2] / to[2]) + (from[2] == to[2] ? 0 : i >> 2);
                    sum += seeded(3, (z * from[1] + y) * from[0] + x * 2 + (i & 1)) >>> shift & 0xFF;
                }
                out |= Math.round(sum / 8f) << shift;
            }
            return out;
        }, texels(kind, texture, 1), 1, "level 1");
        Tex.assertTexels(from[0], (x, y) -> seeded(3, y * from[0] + x), texels(kind, texture, 0), "level 0");
    }

    @ParameterizedTest(name = "{0}x{1}")
    @CsvSource({"8, 8", "64, 16", "16, 64", "5, 3", "7, 1", "1, 6"})
    void theChainOfMipmapsIsComplete(int width, int height) {
        final int texture = tex.filled(RGBA8, width, height, Tex.texels(width, height, (x, y) -> texel(x % 8, y % 8)));
        GLSMTextures.glGenerateMipmap(T2D);
        for (int level = 1, w = width, h = height; w > 1 || h > 1; level++) {
            final int fromWidth = w;
            final int fromHeight = h;
            final int[] from = Tex.rgbaOf(texture, level - 1, w, h);
            final int toWidth = w = Math.max(1, w / 2);
            final int toHeight = h = Math.max(1, h / 2);
            Tex.assertNear(w, (x, y) -> Tex.filtered((i, j) -> from[j * fromWidth + i], fromWidth, fromHeight, (x + 0.5) * fromWidth / toWidth, (y + 0.5) * fromHeight / toHeight),
                Tex.rgbaOf(texture, level, w, h), 1, "level " + level);
        }
    }

    @ParameterizedTest(name = "{0} of {1}x{2}x{3}")
    @CsvSource({"FLAT_ARRAY, 64, 16, 3", "VOLUME, 64, 16, 4"})
    void mipmapsOfWideImagesAreComplete(Kind kind, int width, int height, int depth) {
        final int[] colors = kind == Kind.VOLUME ? new int[] {RED, RED, BLUE, BLUE} : new int[] {RED, GREEN, BLUE};
        final int texture = tex.texture(kind.target);
        Tex.image3D(kind.target, RGBA8, width, height, depth, RGBA, UBYTE, Tex.texels(width * height, depth, (x, z) -> colors[z]));
        GLSMTextures.glGenerateMipmap(kind.target);
        for (int level = 0; width >> level > 0; level++) {
            final int w = width >> level;
            final int h = Math.max(1, height >> level);
            final int slices = kind == Kind.VOLUME ? 1 << level : 1;
            Tex.assertNear(w * h, (x, z) -> slices > 2 ? rgba(128, 0, 128, 255) : colors[z * slices], draw.texels(kind.target, texture, level, w, h, Math.max(1, depth / slices)), 1, "level " + level);
        }
    }

    @Test
    void srgbIsFilteredAsLight() {
        final int texture = tex.filled(GL21.GL_SRGB8_ALPHA8, 2, 2, WHITE, 0, 0, WHITE);
        GLSMTextures.glGenerateMipmap(T2D);
        Tex.assertNear(1, (x, y) -> rgba(188, 188, 188, 128), Tex.rgbaOf(texture, 1, 1, 1), 1, "level 1");
    }

    @Test
    void onlyTheLevelsBetweenBaseAndMaximumChange() {
        final int texture = solidLevels(8, RED, GREEN, BLUE, WHITE);
        GLSMTextures.glTexParameteri(T2D, GL12.GL_TEXTURE_BASE_LEVEL, 1);
        Tex.maxLevel(T2D, 2);
        GLSMTextures.glGenerateMipmap(T2D);
        final int[] expected = {RED, GREEN, GREEN, WHITE};
        for (int level = 0; level < 4; level++) Tex.assertAll(expected[level], Tex.rgbaOf(texture, level, 8 >> level, 8 >> level), "level " + level);
    }

    static Stream<Arguments> floatFormats() {
        return Stream.of(
            Arguments.of("RGBA16F", GL30.GL_RGBA16F, 3), Arguments.of("RGBA32F", GL30.GL_RGBA32F, 3), Arguments.of("R11F_G11F_B10F", GL30.GL_R11F_G11F_B10F, 3),
            Arguments.of("RGB9_E5", GL30.GL_RGB9_E5, 3), Arguments.of("R32F", GL30.GL_R32F, 1), Arguments.of("LUMINANCE32F", ARBTextureFloat.GL_LUMINANCE32F_ARB, 1));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("floatFormats")
    void floatsAreAveraged(String name, int internalFormat, int channels) {
        final float[] texels = new float[64];
        for (int i = 0; i < 64; i++) texels[i] = i * 7 % 13 * 0.5f;
        final int texture = tex.texture(internalFormat, 4, 4, RGBA, FLOAT, Buf.bits(texels));
        GLSMTextures.glGenerateMipmap(T2D);
        final float[] level = Tex.floatsOf(texture, 1, 2, 2);
        for (int i = 0; i < 4 * channels; i++) {
            final int at = i / channels;
            final int first = (at / 2 * 8 + at % 2 * 2) * 4 + i % channels;
            assertEquals((texels[first] + texels[first + 4] + texels[first + 16] + texels[first + 20]) / 4f, level[at * 4 + i % channels], 0.02f, "texel " + at + " channel " + i % channels);
        }
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("depthFormats")
    void depthIsAveraged(String name, int internalFormat) {
        final int texture = tex.depths(internalFormat);
        GLSMTextures.glGenerateMipmap(T2D);
        final String fetch = "texelFetch(tex, ivec2(i % 2, i / 2), 2)";
        GLSMTextures.glTexParameteri(T2D, GL11.GL_TEXTURE_MIN_FILTER, GL11.GL_NEAREST_MIPMAP_NEAREST);
        final float[] level = draw.fetch(4, "uniform sampler2D tex;", fetch);
        for (int i = 0; i < 4; i++) assertEquals(((i % 2 * 4 + 1.5f) * 3 + (i / 2 * 4 + 1.5f) * 28 + 5) / 256f, level[i * 4], 1e-4f, "texel " + i);
        backend().nextFrame();
        GLSMTextures.glBindTexture(T2D, texture);
        GLSMTextures.glGenerateMipmap(T2D);
        GLSMTextures.glTexSubImage2D(T2D, 2, 0, 0, 2, 1, DEPTH, FLOAT, Buf.elements(FLOAT, 0.75, 0.75));
        final float[] after = draw.fetch(4, "uniform sampler2D tex;", fetch);
        assertArrayEquals(new float[] {0.75f, 0.75f, level[8], level[12]}, new float[] {after[0], after[4], after[8], after[12]}, 1e-4f, "an upload after the mipmaps");
    }

    @Test
    void layersOfDepthAreAveragedApart() {
        tex.texture(ARRAY);
        Tex.maxLevel(ARRAY, 1);
        Tex.define(ARRAY, 0, GL30.GL_DEPTH_COMPONENT32F, 2, 2, 2, DEPTH, FLOAT, Buf.elements(FLOAT, 0, 0.25, 0.25, 0.5, 1, 0.5, 0.75, 0.75));
        GLSMTextures.glGenerateMipmap(ARRAY);
        GLSMTextures.glTexParameteri(ARRAY, GL11.GL_TEXTURE_MIN_FILTER, GL11.GL_NEAREST_MIPMAP_NEAREST);
        final float[] out = draw.fetch(2, "uniform sampler2DArray tex;", "texelFetch(tex, ivec3(0, 0, i), 1)");
        assertArrayEquals(new float[] {0.25f, 0.75f}, new float[] {out[0], out[4]}, 1e-6f);
    }

    @ParameterizedTest(name = "in the next frame: {0}")
    @ValueSource(booleans = {false, true})
    void anEmptyTextureFilledLaterGetsItsMipmaps(boolean nextFrame) {
        final int size = 512;
        final int texture = tex.texture(T2D);
        final int[] colors = {RED, BLUE, GREEN, WHITE};
        GLSMTextures.glTexParameteri(T2D, GL11.GL_TEXTURE_MIN_FILTER, GL11.GL_LINEAR_MIPMAP_LINEAR);
        GLSMTextures.glTexParameteri(T2D, GL14.GL_GENERATE_MIPMAP, GL11.GL_TRUE);
        GLSMTextures.glTexImage2D(T2D, 0, RGBA8, size, size, 0, RGBA, UBYTE, (IntBuffer) null);
        if (nextFrame) backend().nextFrame();
        GLSMTextures.glTexSubImage2D(T2D, 0, 0, 0, size, size, RGBA, UBYTE, Buf.words(Tex.texels(size, size, (x, y) -> colors[y / 256 * 2 + x / 256])).asIntBuffer());
        for (int level = 0; level < 3; level++) {
            final int half = size >> level + 1;
            Tex.assertTexels(half * 2, (x, y) -> colors[y / half * 2 + x / half], Tex.rgbaOf(texture, level, half * 2, half * 2), "level " + level);
        }
    }

    @Test
    void levelsFollowWhatTheFramebufferWrote() {
        final int left = rgba(40, 80, 120, 200);
        final int right = rgba(200, 160, 60, 100);
        final int texture = tex.black(RGBA8, 16, 16);
        tex.fbo(FBO, C0, texture);
        Tex.clear(left);
        for (int x = 1; x < 16; x += 2) {
            Tex.scissor(x, 0, 1, 16);
            Tex.clear(right);
        }
        GLSMTextures.glGenerateMipmap(T2D);
        for (int level = 1; level <= 4; level++) Tex.assertNear(16 >> level, (x, y) -> rgba(120, 120, 90, 150), Tex.rgbaOf(texture, level, 16 >> level, 16 >> level), 1, "level " + level);
        Tex.scissor(9, 1, 3, 2);
        Tex.clear(RED);
        final Tex.Texel expected = (x, y) -> x >= 9 && x < 12 && y >= 1 && y < 3 ? RED : (x & 1) == 0 ? left : right;
        Tex.assertTexels(16, expected, Tex.rgbaOf(texture, 0, 16, 16), "level 0");
        Tex.assertTexels(16, expected, Tex.readRgba(0, 0, 16, 16), "read through the framebuffer");
        Tex.assertNear(8, (x, y) -> rgba(120, 120, 90, 150), Tex.rgbaOf(texture, 1, 8, 8), 1, "level 1 after the last clear");
    }

    private int solidLevels(int size, int... colors) {
        final int texture = tex.texture(T2D);
        Tex.maxLevel(T2D, colors.length - 1);
        for (int level = 0; level < colors.length; level++) {
            final int color = colors[level];
            Tex.image(T2D, level, RGBA8, size >> level, size >> level, RGBA, UBYTE, Tex.texels(size >> level, size >> level, (x, y) -> color));
        }
        return texture;
    }

    @ParameterizedTest(name = "maximum level {0}")
    @ValueSource(ints = {0, 1})
    void aDrawSamplesOneLevelWhileAnotherIsAttached(int maximum) {
        final int texture = solidLevels(16, GREEN, RED);
        Tex.maxLevel(T2D, maximum);
        tex.fbo(FBO);
        GLSMFramebuffer.glFramebufferTexture2D(FBO, C0, T2D, texture, 1);
        GLSMRasterizer.glViewport(0, 0, 8, 8);
        draw.cover(programs.link(Draw.COVER_VS, "uniform sampler2D tex;\nout vec4 color;\nvoid main() { color = " + (maximum == 0 ? "textureLod(tex, vec2(0.5), 3.0)" : "texelFetch(tex, ivec2(0), 0)") + "; }\n"));
        Tex.assertAll(GREEN, Tex.readRgba(0, 0, 8, 8), "level 1 has the color of level 0");
    }

    enum Write { ADD_LEVEL, GENERATE_MIPMAP, CLEAR, COPY_TEX_SUB_IMAGE, COPY_IMAGE_SUB_DATA, CLEAR_TEX_IMAGE, IMAGE_STORE }

    @ParameterizedTest(name = "{0}")
    @EnumSource(Write.class)
    void anUploadLandsAfterTheWriteBeforeIt(Write write) {
        if (write == Write.COPY_IMAGE_SUB_DATA) require(Need.GL_43);
        if (write == Write.CLEAR_TEX_IMAGE) require(Need.CLEAR_TEXTURE);
        if (write == Write.IMAGE_STORE) require(Need.COMPUTE);
        final int size = 64;
        final int source = solidLevels(size, BLUE);
        final int texture = solidLevels(size, RED);
        Tex.maxLevel(T2D, 1);
        if (write == Write.COPY_TEX_SUB_IMAGE) tex.reads(source);
        if (write == Write.CLEAR) tex.draws(texture);
        final int program = write == Write.IMAGE_STORE ? programs.compute("layout(local_size_x = 1) in;\nlayout(rgba8, binding = 0) writeonly uniform image2D image;\nvoid main() { imageStore(image, ivec2(gl_GlobalInvocationID.xy), vec4(0, 0, 1, 1)); }\n") : 0;
        if (write == Write.IMAGE_STORE) GLSMTextures.glBindImageTexture(0, texture, 0, false, 0, GL15.GL_WRITE_ONLY, RGBA8);
        backend().nextFrame();
        switch (write) {
            case ADD_LEVEL -> Tex.image(T2D, 1, RGBA8, size / 2, size / 2, RGBA, UBYTE, Tex.texels(size / 2, size / 2, (x, y) -> RED));
            case GENERATE_MIPMAP -> GLSMTextures.glGenerateMipmap(T2D);
            case CLEAR -> Tex.clear(BLUE);
            case COPY_TEX_SUB_IMAGE -> GLSMTextures.glCopyTexSubImage2D(T2D, 0, 0, 0, 0, 0, size, size);
            case COPY_IMAGE_SUB_DATA -> GLSMTextures.glCopyImageSubData(source, T2D, 0, 0, 0, 0, texture, T2D, 0, 0, 0, 0, size, size, 1);
            case CLEAR_TEX_IMAGE -> GLSMTextures.glClearTexImage(texture, 0, RGBA, UBYTE, Buf.words(BLUE));
            case IMAGE_STORE -> {
                Programs.dispatch(program, size, size, 1);
                GLSMBuffers.glMemoryBarrier(-1);
            }
        }
        GLSMTextures.glTexSubImage2D(T2D, 0, 0, 0, size, size / 2, RGBA, UBYTE, Buf.words(Tex.texels(size, size / 2, (x, y) -> GREEN)));
        final boolean levels = write == Write.ADD_LEVEL || write == Write.GENERATE_MIPMAP;
        Tex.assertTexels(size, (x, y) -> y < size / 2 ? GREEN : levels ? RED : BLUE, Tex.rgbaOf(texture, 0, size, size), "level 0");
        if (levels) Tex.assertAll(RED, Tex.rgbaOf(texture, 1, size / 2, size / 2), "level 1");
    }

    @ParameterizedTest(name = "{0} to {1}, level {2} to {3}")
    @CsvSource({"FLAT, FLAT, 0, 0", "FLAT, FLAT, 1, 0", "FLAT, FLAT, 0, 1", "VOLUME, VOLUME, 0, 0", "FLAT_ARRAY, FLAT_ARRAY, 0, 0", "FLAT_ARRAY, VOLUME, 0, 0", "LINE, FLAT, 0, 0", "FLAT, LINE, 0, 0", "LINE_ARRAY, FLAT_ARRAY, 0, 0",
        "FLAT_ARRAY, LINE_ARRAY, 0, 0", "VOLUME, CUBE_MAP, 0, 0", "CUBE_MAP, FLAT, 0, 0", "CUBE_ARRAY, FLAT_ARRAY, 0, 0", "BUFFER, FLAT, 0, 0", "FLAT, BUFFER, 0, 0"})
    void aBoxOfTexelsIsCopied(Kind from, Kind to, int fromLevel, int toLevel) {
        require(Need.GL_43);
        final int source = filled(from, 3);
        final int target = filled(to, 90);
        final int[] s = layered(from, fromLevel);
        final int[] t = layered(to, toLevel);
        final int[] box = new int[3];
        for (int i = 0; i < 3; i++) box[i] = Math.min(2, Math.min(s[i], t[i]));
        final int[] a = {s[0] - box[0], s[1] - box[1], s[2] - box[2]};
        final int[] b = {t[0] > box[0] ? 1 : 0, t[1] > box[1] ? 1 : 0, t[2] > box[2] ? 1 : 0};
        GLSMTextures.glCopyImageSubData(source, from.target, fromLevel, a[0], a[1], a[2], target, to.target, toLevel, b[0], b[1], b[2], box[0], box[1], box[2]);
        final int[] size = to.extent(toLevel);
        final int[] expected = seeded(90, to, toLevel);
        for (int i = 0; i < box[0] * box[1] * box[2]; i++) {
            final int x = i % box[0];
            final int y = i / box[0] % box[1];
            final int z = i / (box[0] * box[1]);
            expected[((b[2] + z) * t[1] + b[1] + y) * t[0] + b[0] + x] = seeded(3 + fromLevel * 5, ((a[2] + z) * s[1] + a[1] + y) * s[0] + a[0] + x);
        }
        Tex.assertTexels(size[0], (x, y) -> expected[y * size[0] + x], texels(to, target, toLevel), "the target");
        Tex.assertTexels(from.extent(fromLevel)[0], (x, y) -> seeded(3 + fromLevel * 5, y * from.extent(fromLevel)[0] + x), texels(from, source, fromLevel), "the source");
    }

    private static int[] layered(Kind kind, int level) {
        final int[] e = kind.extent(level);
        return kind == Kind.LINE_ARRAY ? new int[] {e[0], 1, e[1]} : e;
    }

    @ParameterizedTest(name = "{0} into {1}")
    @CsvSource({"LEVEL_0, LEVEL_1", "LEFT, RIGHT"})
    void aTextureIsCopiedIntoItself(String from, String to) {
        require(Need.GL_43);
        final int texture = filled(Kind.FLAT, 3);
        final boolean level = to.equals("LEVEL_1");
        GLSMTextures.glCopyImageSubData(texture, T2D, 0, 0, 0, 0, texture, T2D, level ? 1 : 0, level ? 0 : 2, 0, 0, 2, 2, 1);
        Tex.assertTexels(4, (x, y) -> seeded(3, !level && x >= 2 && y < 2 ? y * 4 + x - 2 : y * 4 + x), texels(Kind.FLAT, texture, 0), "level 0");
        Tex.assertTexels(2, (x, y) -> level ? seeded(3, y * 4 + x) : seeded(8, y * 2 + x), texels(Kind.FLAT, texture, 1), "level 1");
    }

    static Stream<Arguments> targetsOfCopies() {
        return Stream.of(
            Arguments.of("DEPTH24_STENCIL8", GL30.GL_DEPTH24_STENCIL8, DEPTH_STENCIL, UINT_24_8), Arguments.of("RGBA8 to R32UI", GL30.GL_R32UI, GL30.GL_RED_INTEGER, GL11.GL_UNSIGNED_INT),
            Arguments.of("RG16F to RGBA8", RGBA8, RGBA, UBYTE));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("targetsOfCopies")
    void aCopyKeepsTheBits(String name, int internalFormat, int format, int type) {
        require(Need.GL_43);
        final byte[] data = Buf.exact(format, type, 4);
        final int source = switch (internalFormat) {
            case GL30.GL_DEPTH24_STENCIL8 -> tex.texture(internalFormat, 2, 2, format, type, Buf.ints(data));
            case RGBA8 -> tex.texture(GL30.GL_RG16F, 2, 2, GL30.GL_RG, GL30.GL_HALF_FLOAT, Buf.ints(data));
            default -> tex.filled(RGBA8, 2, 2, Buf.ints(data));
        };
        final int target = tex.texture(internalFormat, 2, 2, format, type, new int[4]);
        GLSMTextures.glCopyImageSubData(source, T2D, 0, 0, 0, 0, target, T2D, 0, 0, 0, 0, 2, 2, 1);
        assertArrayEquals(data, Tex.level(T2D, target, 0, format, type, 16));
    }

    static Stream<Arguments> drawnDepths() {
        return Stream.of(
            Arguments.of("DEPTH24_STENCIL8", GL30.GL_DEPTH24_STENCIL8, DEPTH_STENCIL, UINT_24_8),
            Arguments.of("DEPTH32F_STENCIL8", GL30.GL_DEPTH32F_STENCIL8, DEPTH_STENCIL, GL30.GL_FLOAT_32_UNSIGNED_INT_24_8_REV),
            Arguments.of("DEPTH_COMPONENT32F", GL30.GL_DEPTH_COMPONENT32F, DEPTH, FLOAT), Arguments.of("DEPTH_COMPONENT24", GL14.GL_DEPTH_COMPONENT24, DEPTH, FLOAT));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("drawnDepths")
    void drawnDepthIsCopied(String name, int internalFormat, int format, int type) {
        require(Need.GL_43);
        final int source = tex.texture(internalFormat, TEXTURE_SIZE, TEXTURE_SIZE, format, type);
        final int copy = tex.texture(internalFormat, TEXTURE_SIZE, TEXTURE_SIZE, format, type);
        tex.fbo(FBO, C0, tex.target(RGBA8, TEXTURE_SIZE, TEXTURE_SIZE));
        Tex.attach(FBO, format == DEPTH ? GL30.GL_DEPTH_ATTACHMENT : GL30.GL_DEPTH_STENCIL_ATTACHMENT, source);
        GLSMFramebuffer.glClear(GL11.GL_DEPTH_BUFFER_BIT);
        GLSMEnable.glEnable(GL11.GL_DEPTH_TEST);
        GLSMRasterizer.glViewport(0, 0, TEXTURE_SIZE, TEXTURE_SIZE);
        // Window depths that 16 bits do not hold.
        Draw.fixedQuad(-1, -1, 0, 1, 0.4f, RED);
        Draw.fixedQuad(0, -1, 1, 1, -0.3f, RED);
        GLSMEnable.glDisable(GL11.GL_DEPTH_TEST);
        GLSMTextures.glCopyImageSubData(source, T2D, 0, 0, 0, 0, copy, T2D, 0, 0, 0, 0, TEXTURE_SIZE, TEXTURE_SIZE, 1);
        final float[][] out = new float[2][];
        for (int i = 0; i < 2; i++) {
            GLSMTextures.glBindTexture(T2D, i == 0 ? source : copy);
            out[i] = draw.fetch(TEXTURE_SIZE * TEXTURE_SIZE, "uniform sampler2D tex;", "vec4(texelFetch(tex, ivec2(i % 8, i / 8), 0).r)");
        }
        assertEquals(0.35f, Math.abs(out[0][0] - out[0][16]), 1e-6f, "the two depths");
        assertArrayEquals(out[0], out[1], "the copy");
    }

    static Stream<Arguments> clearValues() {
        return Stream.of(
            Arguments.of("RGBA8", RGBA8, RGBA, UBYTE, "1 2 3 4"), Arguments.of("RGB8", GL11.GL_RGB8, GL11.GL_RGB, UBYTE, "9 8 7"),
            Arguments.of("SRGB8_ALPHA8", GL21.GL_SRGB8_ALPHA8, RGBA, UBYTE, "11 100 200 33"), Arguments.of("RGB9_E5", GL30.GL_RGB9_E5, GL11.GL_RGB, GL30.GL_UNSIGNED_INT_5_9_9_9_REV, "2147483904"),
            Arguments.of("R32UI", GL30.GL_R32UI, GL30.GL_RED_INTEGER, GL11.GL_UNSIGNED_INT, "2309737967"), Arguments.of("RGBA8UI", GL30.GL_RGBA8UI, GL30.GL_RGBA_INTEGER, UBYTE, "1 2 3 4"),
            Arguments.of("RGBA16F", GL30.GL_RGBA16F, RGBA, GL30.GL_HALF_FLOAT, "14336 14337 14338 14339"),
            Arguments.of("DEPTH_COMPONENT16", GL14.GL_DEPTH_COMPONENT16, DEPTH, GL11.GL_UNSIGNED_SHORT, "12345"), Arguments.of("DEPTH_COMPONENT32F", GL30.GL_DEPTH_COMPONENT32F, DEPTH, FLOAT, "0.5"),
            Arguments.of("DEPTH24_STENCIL8", GL30.GL_DEPTH24_STENCIL8, DEPTH_STENCIL, UINT_24_8, "2147483458"),
            Arguments.of("LUMINANCE8_ALPHA8", GL11.GL_LUMINANCE8_ALPHA8, GL11.GL_LUMINANCE_ALPHA, UBYTE, "5 66"), Arguments.of("ALPHA16F", ARBTextureFloat.GL_ALPHA16F_ARB, GL11.GL_ALPHA, GL30.GL_HALF_FLOAT, "14336"));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("clearValues")
    void aClearGivesEveryTexelTheValue(String name, int internalFormat, int format, int type, String value) {
        require(Need.CLEAR_TEXTURE);
        final byte[] texel = Buf.bytes(Buf.elements(type, Buf.numbers(value)));
        final byte[] data = Buf.exact(format, type, 15);
        final int texture = tex.texture(T2D);
        GLSMTextures.glPixelStorei(GL11.GL_UNPACK_ALIGNMENT, 1);
        GLSMTextures.glPixelStorei(GL11.GL_PACK_ALIGNMENT, 1);
        Tex.define(T2D, 0, internalFormat, 5, 3, 1, format, type, Buf.direct(data));
        GLSMTextures.glClearTexImage(texture, 0, format, type, Buf.direct(texel));
        final byte[] out = Tex.level(T2D, texture, 0, format, type, data.length);
        for (int i = 0; i < out.length; i++) assertEquals(texel[i % texel.length], out[i], "byte " + i);
        GLSMTextures.glClearTexImage(texture, 0, format, type, null);
        assertArrayEquals(new byte[data.length], Tex.level(T2D, texture, 0, format, type, data.length), "without a value");
    }

    static Stream<Arguments> clearedColors() {
        return Stream.of(
            Arguments.of("no RGB", GL11.GL_RGB, false, 0), Arguments.of("no RED", GL11.GL_RED, false, 0), Arguments.of("RGB", GL11.GL_RGB, true, rgba(1, 2, 3, 255)),
            Arguments.of("RED", GL11.GL_RED, true, rgba(1, 0, 0, 255)), Arguments.of("BGRA", GL12.GL_BGRA, true, rgba(3, 2, 1, 4)));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("clearedColors")
    void aClearInAnotherFormatIsConverted(String name, int format, boolean value, int expected) {
        require(Need.CLEAR_TEXTURE);
        final int texture = tex.texture(T2D);
        GLSMTextures.glTexImage2D(T2D, 0, RGBA8, 4, 4, 0, GL12.GL_BGRA, GL12.GL_UNSIGNED_INT_8_8_8_8_REV, Buf.words(Tex.texels(4, 4, Tex::texel)));
        GLSMTextures.glClearTexImage(texture, 0, format, UBYTE, value ? Buf.words(rgba(1, 2, 3, 4)) : null);
        Tex.assertAll(expected, Tex.rgbaOf(texture, 0, 4, 4), name);
    }

    @ParameterizedTest(name = "with {0}")
    @ValueSource(ints = {0, 0x4000})
    void aDepthClearedWithShorts(int value) {
        require(Need.CLEAR_TEXTURE);
        final int texture = tex.depths(GL30.GL_DEPTH_COMPONENT32F);
        GLSMTextures.glClearTexImage(texture, 0, DEPTH, GL11.GL_UNSIGNED_SHORT, Buf.elements(GL11.GL_UNSIGNED_SHORT, value));
        for (float depth : Buf.floats(Tex.level(T2D, texture, 0, DEPTH, FLOAT, TEXTURE_SIZE * TEXTURE_SIZE * 4))) assertEquals(value / 65535f, depth, 1e-6f);
    }

    @ParameterizedTest(name = "{0}")
    @EnumSource(value = Kind.class, names = {"LINE", "FLAT", "FLAT_ARRAY", "VOLUME", "CUBE_MAP", "CUBE_ARRAY"})
    void aClearTakesAllImagesOfOneLevel(Kind kind) {
        require(Need.CLEAR_TEXTURE);
        for (int level = 0; level < 2; level++) {
            final int texture = filled(kind, 3);
            for (int value : new int[] {rgba(13, 57, 101, 201), 0}) {
                GLSMTextures.glClearTexImage(texture, level, RGBA, UBYTE, value == 0 ? null : Buf.words(value));
                Tex.assertAll(value, texels(kind, texture, level), "level " + level);
                final int[] other = seeded(3, kind, 1 - level);
                Tex.assertTexels(other.length, (x, y) -> other[x], texels(kind, texture, 1 - level), "the level that is not " + level);
            }
        }
    }

    @Test
    void aLargeClearReachesEveryRowOfEveryLayer() {
        require(Need.CLEAR_TEXTURE);
        final int width = 4096;
        final int height = 1025;
        final int value = rgba(11, 100, 200, 33);
        final int texture = tex.texture(ARRAY);
        GLSMTextures.glTexImage3D(ARRAY, 0, GL21.GL_SRGB8_ALPHA8, width, height, 2, 0, RGBA, UBYTE, (ByteBuffer) null);
        GLSMTextures.glClearTexImage(texture, 0, RGBA, UBYTE, Buf.words(value));
        GLSMTextures.glBindTexture(ARRAY, texture);
        final ByteBuffer out = BufferUtils.createByteBuffer(width * height * 8);
        GLSMTextures.glGetTexImage(ARRAY, 0, RGBA, UBYTE, out);
        for (int i = 0; i < width * height * 2; i++) {
            if (out.getInt(i * 4) != value) assertEquals(Tex.hex(value), Tex.hex(out.getInt(i * 4)), "texel " + i);
        }
    }

    private static Arguments error(String name, int expected, Need need, Consumer<TextureCopySuite> call) {
        return Arguments.of(name, expected, need, call);
    }

    private static Consumer<TextureCopySuite> get(int target, int level, int format, int type) {
        return s -> GLSMTextures.glGetTexImage(target, level, format, type, Buf.unwritten(256));
    }

    private static Consumer<TextureCopySuite> copyTex(int target, int level, int internalFormat, int width) {
        return s -> GLSMTextures.glCopyTexImage2D(target, level, internalFormat, 0, 0, width, 2, 0);
    }

    private static Consumer<TextureCopySuite> copyPart(int level, int x, int width) {
        return s -> GLSMTextures.glCopyTexSubImage2D(T2D, level, x, 0, 0, 0, width, 1);
    }

    private static Consumer<TextureCopySuite> copyImage(int fromTarget, int level, int z, int width) {
        return s -> GLSMTextures.glCopyImageSubData(s.bound(), fromTarget, level, 0, 0, z, s.bound(), T2D, 0, 0, 0, 0, width, 1, 1);
    }

    private static Consumer<TextureCopySuite> clear(int level, int format, int type) {
        return s -> GLSMTextures.glClearTexImage(s.bound(), level, format, type, Buf.unwritten(16));
    }

    private int bound() {
        return GLSMQueries.glGetInteger(GL11.GL_TEXTURE_BINDING_2D);
    }

    private void bindDepth() {
        tex.depths(GL14.GL_DEPTH_COMPONENT24);
    }

    private void bindIntegers() {
        tex.texture(GL30.GL_RGBA8UI, 4, 4, GL30.GL_RGBA_INTEGER, UBYTE);
    }

    static Stream<Arguments> errors() {
        final int enumeration = GL11.GL_INVALID_ENUM;
        final int value = GL11.GL_INVALID_VALUE;
        final int operation = GL11.GL_INVALID_OPERATION;
        final int incomplete = GL30.GL_INVALID_FRAMEBUFFER_OPERATION;
        final Consumer<TextureCopySuite> mipmaps = s -> GLSMTextures.glGenerateMipmap(T2D);
        final Consumer<TextureCopySuite> depth = TextureCopySuite::bindDepth;
        final Consumer<TextureCopySuite> integers = TextureCopySuite::bindIntegers;
        final Consumer<TextureCopySuite> empty = s -> s.tex.fbo(READ);
        final Consumer<TextureCopySuite> unread = s -> GLSMFramebuffer.glReadBuffer(GL11.GL_NONE);
        final Consumer<TextureCopySuite> undefined = s -> s.tex.texture(T2D);
        final Consumer<TextureCopySuite> both = s -> s.tex.texture(GL30.GL_DEPTH24_STENCIL8, 4, 4, DEPTH_STENCIL, UINT_24_8);
        final Consumer<TextureCopySuite> samples = s -> {
            s.tex.fbo(READ);
            GLSMFramebuffer.glFramebufferRenderbuffer(READ, C0, RENDERBUFFER, s.tex.renderbuffer(RGBA8, TEXTURE_SIZE, TEXTURE_SIZE, 4));
        };
        return Stream.of(
            error("get: a whole cube", enumeration, null, get(CUBE, 0, RGBA, UBYTE)),
            error("get: a negative level", value, null, get(T2D, -1, RGBA, UBYTE)),
            error("get: depth of a color", operation, null, get(T2D, 0, DEPTH, FLOAT)),
            error("get: integers of a color", operation, null, get(T2D, 0, GL30.GL_RGBA_INTEGER, UBYTE)),
            error("get: a stencil that is not there", operation, null, depth.andThen(get(T2D, 0, DEPTH_STENCIL, UINT_24_8))),
            error("copy: a volume", enumeration, null, copyTex(T3D, 0, RGBA8, 2)),
            error("copy: a negative level", value, null, copyTex(T2D, -1, RGBA8, 2)),
            error("copy: a negative width", value, null, copyTex(T2D, 0, RGBA8, -2)),
            error("copy: an unknown format", enumeration, null, copyTex(T2D, 0, 0x7777, 2)),
            error("copy: depth of a framebuffer without it", operation, null, copyTex(T2D, 0, DEPTH, 2)),
            error("copy: integers of a color", operation, null, copyTex(T2D, 0, GL30.GL_RGBA8UI, 2)),
            error("copy: a border", value, null, s -> GLSMTextures.glCopyTexImage2D(T2D, 0, RGBA8, 0, 0, 2, 2, 1)),
            error("copy: an incomplete framebuffer", incomplete, null, empty.andThen(copyTex(T2D, 0, RGBA8, 2))),
            error("copy: no read buffer", operation, null, unread.andThen(copyTex(T2D, 0, RGBA8, 2))),
            error("copy: samples", operation, null, samples.andThen(copyTex(T2D, 0, RGBA8, 2))),
            error("copy: a part of samples", operation, null, samples.andThen(copyPart(0, 0, 2))),
            error("copy: a part with a target of another dimension", enumeration, null, s -> GLSMTextures.glCopyTexSubImage3D(T2D, 0, 0, 0, 0, 0, 0, 1, 1)),
            error("copy: a part of a level that cannot be", value, null, copyPart(40, 0, 1)),
            error("copy: a part of an undefined level", operation, null, copyPart(1, 0, 1)),
            error("copy: a part of negative width", value, null, copyPart(0, 0, -1)),
            error("copy: a part past the edge", value, null, copyPart(0, 1, 2)),
            error("copy: a part into integers", operation, null, integers.andThen(copyPart(0, 0, 1))),
            error("copy: a part into depth", operation, null, depth.andThen(copyPart(0, 0, 1))),
            error("mipmaps: a rectangle", enumeration, null, s -> GLSMTextures.glGenerateMipmap(GL31.GL_TEXTURE_RECTANGLE)),
            error("mipmaps: no level 0", operation, null, undefined.andThen(mipmaps)),
            error("mipmaps: integers", operation, null, integers.andThen(mipmaps)),
            error("mipmaps: depth with stencil", operation, null, both.andThen(mipmaps)),
            error("mipmaps: a cube of five faces", operation, null, s -> {
                s.tex.texture(CUBE);
                for (int face = 0; face < 5; face++) Tex.image(FACE + face, 0, RGBA8, 4, 4, RGBA, UBYTE);
                GLSMTextures.glGenerateMipmap(CUBE);
            }),
            error("copy image: texture 0", value, Need.GL_43, s -> GLSMTextures.glCopyImageSubData(0, T2D, 0, 0, 0, 0, s.bound(), T2D, 0, 0, 0, 0, 1, 1, 1)),
            error("copy image: a face as target", enumeration, Need.GL_43, copyImage(FACE, 0, 0, 1)),
            error("copy image: past the edge", value, Need.GL_43, copyImage(T2D, 0, 0, 3)),
            error("copy image: another slice", value, Need.GL_43, copyImage(T2D, 0, 1, 1)),
            error("copy image: an undefined level", value, Need.GL_43, copyImage(T2D, 1, 0, 1)),
            error("copy image: an incomplete texture", operation, Need.GL_43, s -> {
                final int target = s.bound();
                final int source = s.tex.black(RGBA8, 2, 2);
                GLSMTextures.glTexParameteri(T2D, GL11.GL_TEXTURE_MIN_FILTER, GL11.GL_LINEAR_MIPMAP_LINEAR);
                GLSMTextures.glCopyImageSubData(source, T2D, 0, 0, 0, 0, target, T2D, 0, 0, 0, 0, 1, 1, 1);
            }),
            error("copy image: texels of another size", operation, Need.GL_43, s -> {
                final int target = s.bound();
                GLSMTextures.glCopyImageSubData(s.tex.texture(GL30.GL_RG8, 2, 2, GL30.GL_RG, UBYTE), T2D, 0, 0, 0, 0, target, T2D, 0, 0, 0, 0, 1, 1, 1);
            }),
            error("copy image: level 1 of a renderbuffer", value, Need.GL_43, s -> GLSMTextures.glCopyImageSubData(s.tex.renderbuffer(RGBA8, 4, 4, 0), RENDERBUFFER, 1, 0, 0, 0, s.bound(), T2D, 0, 0, 0, 0, 1, 1, 1)),
            error("clear: texture 0", operation, Need.CLEAR_TEXTURE, s -> GLSMTextures.glClearTexImage(0, 0, RGBA, UBYTE, null)),
            error("clear: an undefined level", operation, Need.CLEAR_TEXTURE, clear(1, RGBA, UBYTE)));
    }

    static Stream<Arguments> valueErrors() {
        final int operation = GL11.GL_INVALID_OPERATION;
        final Consumer<TextureCopySuite> depth = TextureCopySuite::bindDepth;
        return Stream.of(
            error("depth into a color", operation, Need.CLEAR_TEXTURE, clear(0, DEPTH, FLOAT)),
            error("depth and stencil into a color", operation, Need.CLEAR_TEXTURE, clear(0, DEPTH_STENCIL, UINT_24_8)),
            error("integers into a color", operation, Need.CLEAR_TEXTURE, clear(0, GL30.GL_RGBA_INTEGER, UBYTE)),
            error("a type for three channels", operation, Need.CLEAR_TEXTURE, clear(0, RGBA, GL12.GL_UNSIGNED_SHORT_5_6_5)),
            error("a bitmap", GL11.GL_INVALID_ENUM, Need.CLEAR_TEXTURE, clear(0, RGBA, GL11.GL_BITMAP)),
            error("a color into depth", operation, Need.CLEAR_TEXTURE, depth.andThen(clear(0, RGBA, UBYTE))));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("valueErrors")
    void aValueThatTheTextureCannotHoldChangesNothing(String name, int expected, Need need, Consumer<TextureCopySuite> call) {
        anErrorChangesNothing(name, expected, need, call);
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("errors")
    void anErrorChangesNothing(String name, int expected, Need need, Consumer<TextureCopySuite> call) {
        if (need != null) require(need);
        tex.reads(tex.colors(RGBA8));
        final int texture = tex.filled(RGBA8, 2, 2, RED, BLUE, GREEN, WHITE);
        GlState.assertError(expected, () -> call.accept(this), name);
        assertArrayEquals(new int[] {RED, BLUE, GREEN, WHITE}, Tex.rgbaOf(texture, 0, 2, 2));
    }
}
