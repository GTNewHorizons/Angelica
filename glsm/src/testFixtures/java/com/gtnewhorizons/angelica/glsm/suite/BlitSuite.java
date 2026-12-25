package com.gtnewhorizons.angelica.glsm.suite;

import com.gtnewhorizons.angelica.glsm.GLSMBlend;
import com.gtnewhorizons.angelica.glsm.GLSMDepthStencilAlpha;
import com.gtnewhorizons.angelica.glsm.GLSMEnable;
import com.gtnewhorizons.angelica.glsm.GLSMFramebuffer;
import com.gtnewhorizons.angelica.glsm.GLSMQueries;
import com.gtnewhorizons.angelica.glsm.GLSMRasterizer;
import com.gtnewhorizons.angelica.glsm.RenderSystem;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL12;
import org.lwjgl.opengl.GL14;
import org.lwjgl.opengl.GL21;
import org.lwjgl.opengl.GL30;
import org.lwjgl.opengl.GL31;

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
import static org.junit.jupiter.api.Assertions.assertTrue;

public abstract class BlitSuite extends GlSuite {

    private static final int READ = GL30.GL_READ_FRAMEBUFFER;
    private static final int DRAW = GL30.GL_DRAW_FRAMEBUFFER;
    private static final int FBO = GL30.GL_FRAMEBUFFER;
    private static final int RENDERBUFFER = GL30.GL_RENDERBUFFER;
    private static final int ARRAY = GL30.GL_TEXTURE_2D_ARRAY;
    private static final int VOLUME = GL12.GL_TEXTURE_3D;
    private static final int COLOR = GL11.GL_COLOR_BUFFER_BIT;
    private static final int DEPTH = GL11.GL_DEPTH_BUFFER_BIT;
    private static final int STENCIL = GL11.GL_STENCIL_BUFFER_BIT;
    private static final int BOTH = GL30.GL_DEPTH_STENCIL_ATTACHMENT;
    private static final int RGBA = GL11.GL_RGBA;
    private static final int RGBA8 = GL11.GL_RGBA8;
    private static final int INTEGER = GL30.GL_RGBA_INTEGER;
    private static final int UBYTE = GL11.GL_UNSIGNED_BYTE;
    private static final int NEAREST = GL11.GL_NEAREST;
    private static final int LINEAR = GL11.GL_LINEAR;
    private static final int ALPHA = 0xFF000000;
    private static final int[] ALL = {0, 0, TEXTURE_SIZE, TEXTURE_SIZE};

    enum Shape {
        SAME(r(0, 0, 8, 8), r(0, 0, 8, 8), null),
        MOVED(r(1, 2, 6, 7), r(3, 0, 8, 5), null),
        CLIPPED(r(-3, 4, 5, 12), r(0, 0, 8, 8), null),
        SCISSORED(r(0, 0, 8, 8), r(0, 0, 8, 8), r(2, 1, 5, 7)),
        LARGER(r(0, 0, 5, 3), r(0, 0, 8, 8), null),
        LARGER_BETWEEN_TEXELS(r(0, 0, 5, 3), r(0, 0, 8, 8), r(3, 1, 7, 6)),
        SMALLER(r(0, 1, 7, 8), r(2, 3, 7, 6), null),
        SMALLER_BETWEEN_TEXELS(r(-3, 1, 7, 8), r(1, 0, 5, 3), r(0, 1, 8, 8)),
        FLIPPED_X(r(0, 0, 8, 8), r(8, 0, 0, 8), null),
        FLIPPED_Y(r(1, 7, 6, 2), r(2, 1, 7, 6), null),
        TURNED(r(8, 8, 0, 0), r(8, 8, 0, 0), null),
        TURNED_AND_CUT(r(0, 0, 8, 8), r(8, 8, 0, 0), r(1, 2, 7, 5)),
        LARGER_AND_FLIPPED(r(5, 0, 0, 3), r(0, 0, 8, 8), r(1, 1, 7, 7)),
        FLIPPED_PAST_THE_EDGE(r(10, 0, 6, 4), r(0, 0, 8, 8), null),
        LEFT_TO_RIGHT(r(0, 0, 3, 8), r(4, 0, 7, 8), null),
        CORNER_TO_CORNER(r(0, 0, 4, 4), r(8, 4, 4, 8), null);

        final int[] src;
        final int[] dst;
        final int[] scissor;

        Shape(int[] src, int[] dst, int[] scissor) {
            this.src = src;
            this.dst = dst;
            this.scissor = scissor;
        }

        private static int[] r(int... v) {
            return v;
        }

        void blit(int mask, int filter) {
            if (scissor != null) Tex.scissor(scissor[0], scissor[1], scissor[2] - scissor[0], scissor[3] - scissor[1]);
            BlitSuite.blit(src, dst, mask, filter);
            Tex.noScissor();
        }

        Tex.Texel expected(Tex.Texel source, int width, int height, Tex.Texel before, boolean linear) {
            return (x, y) -> {
                final boolean cut = scissor != null && (x < scissor[0] || y < scissor[1] || x >= scissor[2] || y >= scissor[3]);
                if (cut || x < Math.min(dst[0], dst[2]) || x >= Math.max(dst[0], dst[2]) || y < Math.min(dst[1], dst[3]) || y >= Math.max(dst[1], dst[3])) return before.at(x, y);
                final double u = src[0] + (x + 0.5 - dst[0]) * (src[2] - src[0]) / (dst[2] - dst[0]);
                final double v = src[1] + (y + 0.5 - dst[1]) * (src[3] - src[1]) / (dst[3] - dst[1]);
                if (u < 0 || v < 0 || u >= width || v >= height) return before.at(x, y);
                return linear ? Tex.filtered(source, width, height, u, v) : source.at((int) u, (int) v);
            };
        }

        Tex.Texel expected(Tex.Texel source, Tex.Texel before) {
            return expected(source, TEXTURE_SIZE, TEXTURE_SIZE, before, false);
        }
    }

    private static void blit(int[] src, int[] dst, int mask, int filter) {
        GLSMFramebuffer.glBlitFramebuffer(src[0], src[1], src[2], src[3], dst[0], dst[1], dst[2], dst[3], mask, filter);
    }

    private static void blitAll(int mask) {
        blit(ALL, ALL, mask, NEAREST);
    }

    private static int before(int x, int y) {
        return rgba(y * 9, 200, x * 5, 77);
    }

    private int target(int internalFormat) {
        return tex.filled(internalFormat, TEXTURE_SIZE, TEXTURE_SIZE, Tex.texels(TEXTURE_SIZE, TEXTURE_SIZE, BlitSuite::before));
    }

    private static void assertImage(Tex.Texel expected, int texture, int tolerance, String what) {
        Tex.assertNear(TEXTURE_SIZE, expected, Tex.rgbaOf(texture, 0, TEXTURE_SIZE, TEXTURE_SIZE), tolerance, what);
    }

    private void assertColor(Shape shape, int filter, int width, int height, Consumer<BlitSuite> setUp) {
        final int to = target(RGBA8);
        tex.draws(to);
        tex.reads(tex.colors(RGBA8));
        setUp.accept(this);
        shape.blit(COLOR, filter);
        assertImage(shape.expected(Tex::texel, width, height, BlitSuite::before, filter == LINEAR), to, filter == LINEAR ? 2 : 0, "blitted");
    }

    @ParameterizedTest(name = "{0}, {1}")
    @CsvSource({"SAME, NEAREST", "SAME, LINEAR", "MOVED, NEAREST", "MOVED, LINEAR", "CLIPPED, NEAREST", "CLIPPED, LINEAR", "LARGER, NEAREST", "LARGER, LINEAR", "SMALLER, NEAREST", "SMALLER, LINEAR", "FLIPPED_X, NEAREST",
        "FLIPPED_Y, NEAREST", "TURNED, NEAREST", "FLIPPED_PAST_THE_EDGE, NEAREST"})
    void colorIsBlitted(Shape shape, String filter) {
        assertColor(shape, filter.equals("LINEAR") ? LINEAR : NEAREST, TEXTURE_SIZE, TEXTURE_SIZE, s -> {});
    }

    @ParameterizedTest(name = "{0}, {1}")
    @CsvSource({"SCISSORED, NEAREST", "SCISSORED, LINEAR", "LARGER_BETWEEN_TEXELS, NEAREST", "LARGER_BETWEEN_TEXELS, LINEAR", "SMALLER_BETWEEN_TEXELS, NEAREST", "SMALLER_BETWEEN_TEXELS, LINEAR", "TURNED_AND_CUT, NEAREST",
        "TURNED_AND_CUT, LINEAR", "LARGER_AND_FLIPPED, NEAREST", "LARGER_AND_FLIPPED, LINEAR"})
    void theScissorCutsTheBlit(Shape shape, String filter) {
        colorIsBlitted(shape, filter);
    }

    @ParameterizedTest(name = "{0}")
    @EnumSource(value = Shape.class, names = {"LARGER", "LARGER_BETWEEN_TEXELS", "SMALLER", "LARGER_AND_FLIPPED"})
    void aSmallerAttachmentLimitsTheSource(Shape shape) {
        assertColor(shape, LINEAR, 5, 3, s -> Tex.attach(READ, C0 + 1, s.tex.black(RGBA8, 5, 3)));
    }

    @ParameterizedTest(name = "{0}")
    @EnumSource(value = Shape.class, names = {"SAME", "LARGER", "LARGER_BETWEEN_TEXELS", "TURNED_AND_CUT"})
    void integers(Shape shape) {
        final int[][] formats = {{GL30.GL_RGBA8UI, UBYTE, 1}, {GL30.GL_RGBA8I, GL11.GL_BYTE, 1}, {GL30.GL_RGBA32UI, GL11.GL_UNSIGNED_INT, 4}};
        for (int[] format : formats) {
            final int channels = format[2];
            final int[] texels = Tex.texels(TEXTURE_SIZE * channels, TEXTURE_SIZE, (x, y) -> texel(x / channels, y) ^ x % channels);
            tex.reads(tex.texture(format[0], TEXTURE_SIZE, TEXTURE_SIZE, INTEGER, format[1], texels));
            final int to = tex.texture(format[0], TEXTURE_SIZE, TEXTURE_SIZE, INTEGER, format[1], new int[texels.length]);
            tex.draws(to);
            shape.blit(COLOR, NEAREST);
            final int[] out = Buf.ints(Tex.level(GL11.GL_TEXTURE_2D, to, 0, INTEGER, format[1], texels.length * 4));
            for (int i = 0; i < channels; i++) {
                final int channel = i;
                assertArrayEquals(Tex.texels(TEXTURE_SIZE, TEXTURE_SIZE, shape.expected((x, y) -> texel(x, y) ^ channel, (x, y) -> 0)), Tex.texels(TEXTURE_SIZE, TEXTURE_SIZE, (x, y) -> out[(y * TEXTURE_SIZE + x) * channels + channel]), "0x" + Integer.toHexString(format[0]) + " channel " + i);
            }
        }
    }

    private int depthStencil(boolean filled) {
        return tex.clearedDepthsAndStencils(GL30.GL_DEPTH24_STENCIL8, filled);
    }

    private void assertDepthAndStencil(int texture, Tex.Texel depthBits, Tex.Texel stencil) {
        tex.fbo(FBO, C0, tex.target(RGBA8, TEXTURE_SIZE, TEXTURE_SIZE));
        Tex.attach(FBO, stencil == null ? GL30.GL_DEPTH_ATTACHMENT : BOTH, texture);
        final float[] depths = Tex.readDepth(0, 0, TEXTURE_SIZE, TEXTURE_SIZE);
        for (int i = 0; i < depths.length; i++) assertEquals(Float.intBitsToFloat(depthBits.at(i % TEXTURE_SIZE, i / TEXTURE_SIZE)), depths[i], 1e-6f, "depth at " + i % TEXTURE_SIZE + ", " + i / TEXTURE_SIZE);
        if (stencil != null) assertArrayEquals(Tex.texels(TEXTURE_SIZE, TEXTURE_SIZE, stencil), Tex.readStencil(0, 0, TEXTURE_SIZE, TEXTURE_SIZE), "stencil");
    }

    private static int depthBits(int x, int y) {
        return Float.floatToRawIntBits(Tex.depth(x, y));
    }

    private int blitted(Shape shape, int mask, int attachment, int from, int to) {
        tex.fbo(READ, C0, tex.target(RGBA8, TEXTURE_SIZE, TEXTURE_SIZE));
        Tex.attach(READ, attachment, from);
        final int draws = tex.fbo(DRAW, C0, tex.target(RGBA8, TEXTURE_SIZE, TEXTURE_SIZE));
        Tex.attach(DRAW, attachment, to);
        shape.blit(mask, NEAREST);
        GLSMFramebuffer.glBindFramebuffer(FBO, draws);
        Draw.fixedQuad(-1, -1, 0, 0, 0, RED);
        return to;
    }

    @ParameterizedTest(name = "{0}")
    @EnumSource(value = Shape.class, names = {"SAME", "MOVED", "CLIPPED", "LEFT_TO_RIGHT"})
    void depthAndStencilMoveTogether(Shape shape) {
        assertDepthAndStencil(blitted(shape, DEPTH | STENCIL, BOTH, depthStencil(true), depthStencil(false)), shape.expected(BlitSuite::depthBits, (x, y) -> 0), shape.expected(Tex::smallStencil, (x, y) -> 0));
    }

    static Stream<Arguments> depthAndStencil() {
        final Stream<Arguments> alone = Arrays.stream(Shape.values()).filter(shape -> shape != Shape.FLIPPED_PAST_THE_EDGE).flatMap(shape -> Stream.of(Arguments.of(shape, "depth", DEPTH), Arguments.of(shape, "stencil", STENCIL)));
        return Stream.concat(alone, Stream.of(Shape.SCISSORED, Shape.LARGER, Shape.LARGER_BETWEEN_TEXELS, Shape.SMALLER, Shape.SMALLER_BETWEEN_TEXELS, Shape.FLIPPED_X, Shape.FLIPPED_Y, Shape.TURNED_AND_CUT, Shape.LARGER_AND_FLIPPED)
            .map(shape -> Arguments.of(shape, "both", DEPTH | STENCIL)));
    }

    @ParameterizedTest(name = "{0}, {1}")
    @MethodSource("depthAndStencil")
    void depthAndStencilAloneOrStretched(Shape shape, String name, int mask) {
        final int to = blitted(shape, mask, BOTH, depthStencil(true), depthStencil(false));
        assertDepthAndStencil(to, (mask & DEPTH) == 0 ? (x, y) -> 0 : shape.expected(BlitSuite::depthBits, (x, y) -> 0), (mask & STENCIL) == 0 ? (x, y) -> 0 : shape.expected(Tex::smallStencil, (x, y) -> 0));
    }

    // 0xC3 and 0x85 are negative as bytes.
    @Test
    void aStretchedStencilKeepsItsHighBit() {
        final int from = depthStencil(false);
        GLSMDepthStencilAlpha.glClearStencil(0xC3);
        GLSMFramebuffer.glClear(STENCIL);
        Tex.scissor(0, 0, 3, TEXTURE_SIZE);
        GLSMDepthStencilAlpha.glClearStencil(0x85);
        GLSMFramebuffer.glClear(STENCIL);
        Tex.noScissor();
        final int to = blitted(Shape.LARGER_BETWEEN_TEXELS, STENCIL, BOTH, from, depthStencil(false));
        assertDepthAndStencil(to, (x, y) -> 0, Shape.LARGER_BETWEEN_TEXELS.expected((x, y) -> x < 3 ? 0x85 : 0xC3, (x, y) -> 0));
    }

    @ParameterizedTest(name = "{0}")
    @EnumSource(value = Shape.class, names = {"SAME", "MOVED", "LARGER", "LARGER_BETWEEN_TEXELS"})
    void depthWithoutStencil(Shape shape) {
        final int empty = tex.texture(GL14.GL_DEPTH_COMPONENT24, TEXTURE_SIZE, TEXTURE_SIZE, GL11.GL_DEPTH_COMPONENT, GL11.GL_FLOAT, new int[TEXTURE_SIZE * TEXTURE_SIZE]);
        assertDepthAndStencil(blitted(shape, DEPTH, GL30.GL_DEPTH_ATTACHMENT, tex.depths(GL14.GL_DEPTH_COMPONENT24), empty), shape.expected(BlitSuite::depthBits, (x, y) -> 0), null);
    }

    @ParameterizedTest(name = "{0}")
    @EnumSource(value = Shape.class, names = {"LEFT_TO_RIGHT", "CORNER_TO_CORNER"})
    void withinOneImage(Shape shape) {
        final int texture = tex.colors(RGBA8);
        tex.fbo(FBO, C0, texture);
        shape.blit(COLOR, NEAREST);
        assertImage(shape.expected(Tex::texel, Tex::texel), texture, 0, "blitted");
    }

    @Test
    void everyDrawBufferIsWrittenInItsFormat() {
        final int[] formats = {RGBA8, RGBA8, GL11.GL_RGB8, GL30.GL_RGBA16F};
        final int[] targets = Arrays.stream(formats).map(this::target).toArray();
        tex.reads(tex.colors(RGBA8));
        tex.fbo(DRAW);
        for (int i = 0; i < 4; i++) Tex.attach(DRAW, C0 + i, targets[i]);
        GLSMFramebuffer.glDrawBuffers(new int[] {C0 + 3, GL11.GL_NONE, C0, C0 + 2});
        blitAll(COLOR);
        assertImage(Tex::texel, targets[0], 0, "RGBA8");
        assertImage(BlitSuite::before, targets[1], 0, "not a draw buffer");
        assertImage((x, y) -> texel(x, y) | ALPHA, targets[2], 0, "RGB8");
        assertImage(Tex::texel, targets[3], 0, "RGBA16F");
    }

    static Stream<Arguments> keptBits() {
        return Stream.of(Arguments.of("R8", GL30.GL_R8, 0xFF), Arguments.of("RG8", GL30.GL_RG8, 0xFFFF), Arguments.of("RGBA8_SNORM", GL31.GL_RGBA8_SNORM, 0xFFFFFFFF),
            Arguments.of("RGB10_A2", GL11.GL_RGB10_A2, 0xFFFFFF));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("keptBits")
    void channelsThatTheTargetLacks(String name, int internalFormat, int mask) {
        final Tex.Texel source = (x, y) -> texel(x, y) & 0x7F7F7F7F | (internalFormat == GL11.GL_RGB10_A2 ? ALPHA : 0);
        final int to = target(internalFormat);
        tex.reads(tex.filled(RGBA8, TEXTURE_SIZE, TEXTURE_SIZE, Tex.texels(TEXTURE_SIZE, TEXTURE_SIZE, source)));
        tex.draws(to);
        blitAll(COLOR);
        assertImage((x, y) -> source.at(x, y) & mask | ALPHA & ~mask, to, 1, name);
    }

    @ParameterizedTest(name = "GL_FRAMEBUFFER_SRGB: {0}")
    @ValueSource(booleans = {false, true})
    void srgbIsConvertedOnlyWhenEnabled(boolean enabled) {
        final int half = enabled ? 188 : 128;
        final int[] targets = {tex.black(RGBA8, 1, 1), tex.black(GL21.GL_SRGB8_ALPHA8, 1, 1)};
        tex.reads(tex.filled(GL21.GL_SRGB8_ALPHA8, 1, 1, rgba(188, 0, 255, 77)));
        tex.fbo(DRAW);
        for (int i = 0; i < 2; i++) Tex.attach(DRAW, C0 + i, targets[i]);
        GLSMFramebuffer.glDrawBuffers(new int[] {C0, C0 + 1});
        if (enabled) GLSMEnable.glEnable(GL30.GL_FRAMEBUFFER_SRGB);
        blit(new int[] {0, 0, 1, 1}, new int[] {0, 0, 1, 1}, COLOR, NEAREST);
        Tex.assertNear(1, (x, y) -> rgba(enabled ? 128 : 188, 0, 255, 77), Tex.rgbaOf(targets[0], 0, 1, 1), 1, "into a linear target");
        Tex.assertNear(1, (x, y) -> rgba(188, 0, 255, 77), Tex.rgbaOf(targets[1], 0, 1, 1), 0, "into an encoded target");
        tex.reads(tex.filled(GL21.GL_SRGB8_ALPHA8, 2, 1, ALPHA, WHITE));
        blit(new int[] {0, 0, 2, 1}, new int[] {0, 0, 1, 1}, COLOR, LINEAR);
        Tex.assertNear(1, (x, y) -> rgba(half, half, half, 255), Tex.rgbaOf(targets[1], 0, 1, 1), 1, "filtered");
    }

    @Test
    void framebufferZeroHasItsBottomRowFirst() {
        final int height = backend().window()[1];
        Tex.clear(BLUE);
        Tex.scissor(2, 1, 3, 2);
        Tex.clear(RED);
        Tex.noScissor();
        final int to = tex.black(RGBA8, TEXTURE_SIZE, TEXTURE_SIZE);
        final int draws = tex.draws(to);
        GLSMFramebuffer.glBindFramebuffer(READ, 0);
        blitAll(COLOR);
        assertImage((x, y) -> x >= 2 && x < 5 && y >= 1 && y < 3 ? RED : BLUE, to, 0, "from framebuffer 0");
        tex.reads(tex.colors(RGBA8));
        GLSMFramebuffer.glBindFramebuffer(DRAW, 0);
        final int[] top = {0, height - TEXTURE_SIZE, TEXTURE_SIZE, height};
        blit(ALL, top, COLOR, NEAREST);
        GLSMFramebuffer.glBindFramebuffer(FBO, 0);
        Tex.scissor(0, height - 2, 2, 2);
        Draw.fixedQuad(-1, -1, 1, 1, 0, GREEN);
        Tex.noScissor();
        GLSMFramebuffer.glBindFramebuffer(DRAW, draws);
        blit(top, ALL, COLOR, NEAREST);
        // Framebuffer 0 may have no alpha.
        final int[] out = Tex.rgbaOf(to, 0, TEXTURE_SIZE, TEXTURE_SIZE);
        Tex.assertTexels(TEXTURE_SIZE, (x, y) -> (x < 2 && y >= 6 ? GREEN : texel(x, y)) & ~ALPHA, Arrays.stream(out).map(texel -> texel & ~ALPHA).toArray(), "into framebuffer 0, drawn over and back");
    }

    @Test
    void namedFramebuffersNeedNoBinding() {
        final int to = target(RGBA8);
        final int read = tex.reads(tex.colors(RGBA8));
        final int draws = tex.draws(to);
        GLSMFramebuffer.glBindFramebuffer(FBO, 0);
        RenderSystem.blitFramebuffer(read, draws, 0, 0, TEXTURE_SIZE, TEXTURE_SIZE, 0, 0, TEXTURE_SIZE, TEXTURE_SIZE, COLOR, NEAREST);
        assertImage(Tex::texel, to, 0, "blitted");
    }

    @ParameterizedTest(name = "level {0} to {1}")
    @CsvSource({"1, 0", "1, 1", "0, 1"})
    void attachedLevelsAreBlitted(int fromLevel, int toLevel) {
        final int[] colors = {RED, GREEN, BLUE, WHITE};
        final int[] textures = new int[2];
        for (int i = 0; i < 4; i++) {
            final int size = TEXTURE_SIZE >> i % 2;
            final int color = colors[i];
            if (i % 2 == 0) textures[i / 2] = tex.texture(GL11.GL_TEXTURE_2D);
            Tex.maxLevel(GL11.GL_TEXTURE_2D, 1);
            Tex.image(GL11.GL_TEXTURE_2D, i % 2, RGBA8, size, size, RGBA, UBYTE, Tex.texels(size, size, (x, y) -> color));
        }
        tex.fbo(READ);
        GLSMFramebuffer.glFramebufferTexture2D(READ, C0, GL11.GL_TEXTURE_2D, textures[0], fromLevel);
        tex.fbo(DRAW);
        GLSMFramebuffer.glFramebufferTexture2D(DRAW, C0, GL11.GL_TEXTURE_2D, textures[1], toLevel);
        blit(new int[] {0, 0, TEXTURE_SIZE >> fromLevel, TEXTURE_SIZE >> fromLevel}, new int[] {0, 0, TEXTURE_SIZE >> toLevel, TEXTURE_SIZE >> toLevel}, COLOR, NEAREST);
        for (int level = 0; level < 2; level++) Tex.assertAll(level == toLevel ? colors[fromLevel] : colors[2 + level], Tex.rgbaOf(textures[1], level, TEXTURE_SIZE >> level, TEXTURE_SIZE >> level), "level " + level);
    }

    private static int image(int x, int y, int image) {
        return texel(x, y) ^ image * 0x00251101;
    }

    private int images(int target, int width, int count) {
        final int name = tex.texture(target);
        Tex.image3D(target, RGBA8, width, TEXTURE_SIZE, count, RGBA, UBYTE, Tex.texels(width, TEXTURE_SIZE * count, (x, y) -> image(x & 7, y % TEXTURE_SIZE, y / TEXTURE_SIZE)));
        return name;
    }

    private static void layer(int target, int texture, int layer) {
        GLSMFramebuffer.glFramebufferTextureLayer(target, C0, texture, 0, layer);
    }

    @ParameterizedTest(name = "{0} wide")
    @ValueSource(ints = {8, 16})
    void slicesAndLayers(int width) {
        final int volume = images(VOLUME, TEXTURE_SIZE, 3);
        final int array = images(ARRAY, width, 2);
        final int[] wide = {0, 0, width, TEXTURE_SIZE};
        tex.fbo(READ);
        tex.fbo(DRAW);
        layer(READ, volume, 2);
        layer(DRAW, array, 1);
        blit(ALL, wide, COLOR, NEAREST);
        layer(READ, array, 1);
        layer(DRAW, volume, 0);
        blit(wide, ALL, COLOR, NEAREST);
        layer(READ, volume, 0);
        layer(DRAW, volume, 1);
        blit(ALL, new int[] {TEXTURE_SIZE, 0, 0, TEXTURE_SIZE}, COLOR, NEAREST);
        Tex.assertTexels(width, (x, y) -> y < TEXTURE_SIZE ? image(x & 7, y, 0) : image(x * TEXTURE_SIZE / width, y - TEXTURE_SIZE, 2), draw.texels(ARRAY, array, 0, width, TEXTURE_SIZE, 2), "the array");
        Tex.assertTexels(TEXTURE_SIZE, (x, y) -> image(y / TEXTURE_SIZE == 1 ? 7 - x : x, y % TEXTURE_SIZE, 2), draw.texels(VOLUME, volume, 0, TEXTURE_SIZE, TEXTURE_SIZE, 3), "the volume");
    }

    @Test
    void aLayeredAttachmentTakesAndGivesItsFirstLayer() {
        final int from = images(ARRAY, TEXTURE_SIZE, 3);
        final int to = images(ARRAY, TEXTURE_SIZE, 2);
        tex.fbo(DRAW);
        GLSMFramebuffer.glFramebufferTexture(DRAW, C0, to, 0);
        tex.reads(tex.filled(RGBA8, TEXTURE_SIZE, TEXTURE_SIZE, Tex.texels(TEXTURE_SIZE, TEXTURE_SIZE, BlitSuite::before)));
        blitAll(COLOR);
        tex.fbo(READ);
        GLSMFramebuffer.glFramebufferTexture(READ, C0, from, 0);
        final int flat = target(RGBA8);
        tex.draws(flat);
        blitAll(COLOR);
        assertImage(Tex::texel, flat, 0, "from the first layer");
        Tex.assertTexels(TEXTURE_SIZE, (x, y) -> y < TEXTURE_SIZE ? before(x, y) : image(x, y - TEXTURE_SIZE, 1), draw.texels(ARRAY, to, 0, TEXTURE_SIZE, TEXTURE_SIZE, 2), "into the first layer");
    }

    @Test
    void buffersOnOneSideOnlyAreIgnored() {
        final int to = target(RGBA8);
        final int depth = depthStencil(false);
        final int filled = depthStencil(true);
        final int read = tex.reads(tex.colors(RGBA8));
        final int draws = tex.draws(to);
        Tex.attach(DRAW, BOTH, depth);
        blitAll(COLOR | DEPTH | STENCIL);
        assertImage(Tex::texel, to, 0, "color alone");
        assertDepthAndStencil(depth, (x, y) -> 0, (x, y) -> 0);
        GLSMFramebuffer.glBindFramebuffer(READ, read);
        Tex.attach(READ, C0, 0);
        Tex.attach(READ, BOTH, filled);
        GLSMFramebuffer.glBindFramebuffer(DRAW, draws);
        blitAll(COLOR | DEPTH | STENCIL);
        assertImage(Tex::texel, to, 0, "color, after depth and stencil");
        assertDepthAndStencil(depth, BlitSuite::depthBits, Tex::smallStencil);
    }

    private int samples(int target, int internalFormat, int samples) {
        final int name = tex.renderbuffer(internalFormat, TEXTURE_SIZE, TEXTURE_SIZE, samples);
        tex.fbo(target);
        GLSMFramebuffer.glFramebufferRenderbuffer(target, C0, RENDERBUFFER, name);
        return name;
    }

    private static int sample(int x, int y, int index) {
        return rgba(10 * index + x * 20, 5 * index * index + y * 25, 200 - 40 * index, 255);
    }

    private static int average(int x, int y) {
        int out = 0;
        for (int shift = 0; shift < 32; shift += 8) {
            int sum = 0;
            for (int i = 0; i < 4; i++) sum += sample(x, y, i) >>> shift & 0xFF;
            out |= Math.round(sum / 4f) << shift;
        }
        return out;
    }

    private void pattern(int internalFormat, String output, String scale) {
        final int name = samples(FBO, internalFormat, 4);
        GLSMRasterizer.glViewport(0, 0, TEXTURE_SIZE, TEXTURE_SIZE);
        // gl_SampleID would need sample shading, which not every device has.
        for (int s = 0; s < 4; s++) draw.cover(programs.link("#version 400 core\n" + Draw.COVER_VS, "#version 400 core\nout " + output + " color;\nvoid main() {\n    int s = " + s + ";\n    gl_SampleMask[0] = 1 << s;\n    ivec2 p = ivec2(gl_FragCoord.xy);\n"
            + "    color = " + output + "(10 * s + p.x * 20, 5 * s * s + p.y * 25, 200 - 40 * s, 255)" + scale + ";\n}\n"));
        tex.fbo(READ);
        GLSMFramebuffer.glFramebufferRenderbuffer(READ, C0, RENDERBUFFER, name);
    }

    private enum Format {
        RGBA8(GL11.GL_RGBA8), RGB8(GL11.GL_RGB8), RGBA16F(GL30.GL_RGBA16F);

        final int gl;

        Format(int gl) {
            this.gl = gl;
        }
    }

    @ParameterizedTest(name = "{0} into {1}")
    @CsvSource({"SAME, RGBA8", "MOVED, RGBA8", "CLIPPED, RGBA8", "SCISSORED, RGBA8", "FLIPPED_X, RGBA8", "FLIPPED_Y, RGBA8", "TURNED_AND_CUT, RGBA8",
        "SAME, RGB8", "FLIPPED_X, RGB8", "SAME, RGBA16F", "FLIPPED_X, RGBA16F"})
    void samplesAreAveraged(Shape shape, Format format) {
        pattern(RGBA8, "vec4", " / 255.0");
        final int to = target(format.gl);
        tex.draws(to);
        shape.blit(COLOR, NEAREST);
        final int opaque = format == Format.RGB8 ? ALPHA : 0;
        final Tex.Texel expected = shape.expected(BlitSuite::average, BlitSuite::before);
        assertImage((x, y) -> expected.at(x, y) | opaque, to, 1, "resolved");
    }

    @ParameterizedTest(name = "{0}")
    @EnumSource(value = Shape.class, names = {"SAME", "FLIPPED_X"})
    void anIntegerTakesOneSample(Shape shape) {
        pattern(GL30.GL_RGBA8UI, "uvec4", "");
        final int to = tex.texture(GL30.GL_RGBA8UI, TEXTURE_SIZE, TEXTURE_SIZE, INTEGER, UBYTE, new int[TEXTURE_SIZE * TEXTURE_SIZE]);
        tex.draws(to);
        shape.blit(COLOR, NEAREST);
        final int[] out = Buf.ints(Tex.level(GL11.GL_TEXTURE_2D, to, 0, INTEGER, UBYTE, TEXTURE_SIZE * TEXTURE_SIZE * 4));
        for (int i = 0; i < out.length; i++) {
            final int x = shape == Shape.SAME ? i % TEXTURE_SIZE : 7 - i % TEXTURE_SIZE;
            final int y = i / TEXTURE_SIZE;
            final int texel = out[i];
            assertTrue(Stream.of(0, 1, 2, 3).anyMatch(index -> sample(x, y, index) == texel), () -> Tex.hex(texel) + " is no sample of " + x + ", " + y);
        }
    }

    private void assertThroughSamples(Shape shape, int internalFormat, Tex.Texel source, int tolerance) {
        final int samples = samples(DRAW, internalFormat, 4);
        Tex.clear(0);
        shape.blit(COLOR, NEAREST);
        tex.fbo(READ);
        GLSMFramebuffer.glFramebufferRenderbuffer(READ, C0, RENDERBUFFER, samples);
        final int to = target(RGBA8);
        tex.draws(to);
        blitAll(COLOR);
        assertImage(shape.expected(source, (x, y) -> 0), to, tolerance, "resolved");
    }

    @ParameterizedTest(name = "{0}, {1}")
    @CsvSource({"SAME, RGBA8", "MOVED, RGBA8", "FLIPPED_X, RGBA8", "SAME, RGBA16F"})
    void samplesStaySamples(Shape shape, Format format) {
        pattern(RGBA8, "vec4", " / 255.0");
        assertThroughSamples(shape, format.gl, BlitSuite::average, 1);
    }

    @ParameterizedTest(name = "{0}")
    @EnumSource(value = Shape.class, names = {"SAME", "FLIPPED_X"})
    void aTexelBecomesEverySample(Shape shape) {
        tex.reads(tex.colors(RGBA8));
        assertThroughSamples(shape, RGBA8, Tex::texel, 0);
    }

    @ParameterizedTest(name = "{0} samples")
    @ValueSource(ints = {2, 4})
    void maskedClearsOfSamplesKeepTheRest(int count) {
        samples(FBO, RGBA8, count);
        GLSMFramebuffer.glFramebufferRenderbuffer(FBO, BOTH, RENDERBUFFER, tex.renderbuffer(GL30.GL_DEPTH24_STENCIL8, TEXTURE_SIZE, TEXTURE_SIZE, count));
        final int samples = GLSMQueries.glGetInteger(GL30.GL_DRAW_FRAMEBUFFER_BINDING);
        GLSMDepthStencilAlpha.glClearDepth(0.75);
        GLSMDepthStencilAlpha.glClearStencil(0x5C);
        Tex.clear(rgba(51, 102, 153, 204));
        GLSMFramebuffer.glClear(DEPTH | STENCIL);
        Tex.scissor(2, 1, 3, 4);
        GLSMBlend.glColorMask(false, true, false, false);
        Tex.clear(GREEN);
        Tex.scissor(4, 3, 3, 2);
        GLSMDepthStencilAlpha.glStencilMask(0x0F);
        GLSMDepthStencilAlpha.glClearStencil(0x23);
        GLSMDepthStencilAlpha.glClearDepth(0.25);
        GLSMFramebuffer.glClear(DEPTH | STENCIL);
        Tex.noScissor();
        final int color = tex.colors(RGBA8);
        final int depth = depthStencil(true);
        tex.fbo(FBO, C0, color);
        Tex.attach(FBO, BOTH, depth);
        GLSMFramebuffer.glBindFramebuffer(READ, samples);
        blitAll(COLOR | DEPTH | STENCIL);
        assertImage((x, y) -> rgba(51, x >= 2 && x < 5 && y >= 1 && y < 5 ? 255 : 102, 153, 204), color, 0, "color");
        final Tex.Texel inside = (x, y) -> x >= 4 && x < 7 && y >= 3 && y < 5 ? 1 : 0;
        assertDepthAndStencil(depth, (x, y) -> Float.floatToRawIntBits(inside.at(x, y) == 1 ? 0.25f : 0.75f), (x, y) -> inside.at(x, y) == 1 ? 0x53 : 0x5C);
    }

    private static Arguments error(String name, int expected, int mask, int filter, Consumer<BlitSuite> setUp) {
        return Arguments.of(name, expected, ALL, mask, filter, setUp);
    }

    static Stream<Arguments> errors() {
        final int operation = GL11.GL_INVALID_OPERATION;
        final Consumer<BlitSuite> nothing = s -> {};
        final Consumer<BlitSuite> unsigned = s -> Tex.attach(READ, C0, s.tex.texture(GL30.GL_RGBA8UI, TEXTURE_SIZE, TEXTURE_SIZE, INTEGER, UBYTE));
        final Consumer<BlitSuite> signedTarget = s -> {
            Tex.attach(DRAW, C0 + 1, s.tex.texture(GL30.GL_RGBA8I, TEXTURE_SIZE, TEXTURE_SIZE, INTEGER, GL11.GL_BYTE));
            GLSMFramebuffer.glDrawBuffers(new int[] {C0, C0 + 1});
        };
        final Consumer<BlitSuite> depths = s -> {
            Tex.attach(READ, BOTH, s.tex.texture(GL30.GL_DEPTH32F_STENCIL8, TEXTURE_SIZE, TEXTURE_SIZE, GL30.GL_DEPTH_STENCIL, GL30.GL_FLOAT_32_UNSIGNED_INT_24_8_REV));
            Tex.attach(DRAW, BOTH, s.tex.texture(GL30.GL_DEPTH24_STENCIL8, TEXTURE_SIZE, TEXTURE_SIZE, GL30.GL_DEPTH_STENCIL, GL30.GL_UNSIGNED_INT_24_8));
        };
        return Stream.of(
            error("an incomplete framebuffer", GL30.GL_INVALID_FRAMEBUFFER_OPERATION, COLOR, NEAREST, s -> s.tex.fbo(DRAW)),
            error("an unknown filter", GL11.GL_INVALID_ENUM, COLOR, 1, nothing),
            error("an unknown bit of the mask", GL11.GL_INVALID_VALUE, 1 | COLOR, NEAREST, nothing),
            error("filtered depth", operation, DEPTH, LINEAR, nothing),
            error("filtered stencil", operation, STENCIL, LINEAR, nothing),
            error("integers into normalized texels", operation, COLOR, NEAREST, unsigned),
            error("signed integers beside a color", operation, COLOR, NEAREST, signedTarget),
            error("unsigned into signed integers", operation, COLOR, NEAREST, unsigned.andThen(s -> Tex.attach(DRAW, C0, s.tex.texture(GL30.GL_RGBA8I, TEXTURE_SIZE, TEXTURE_SIZE, INTEGER, GL11.GL_BYTE)))),
            error("filtered integers", operation, COLOR, LINEAR, unsigned.andThen(s -> Tex.attach(DRAW, C0, s.tex.texture(GL30.GL_RGBA8UI, TEXTURE_SIZE, TEXTURE_SIZE, INTEGER, UBYTE)))),
            error("depth of another format", operation, DEPTH, NEAREST, depths),
            error("stencil beside depth of another format", operation, STENCIL, NEAREST, depths),
            Arguments.of("samples of another size", operation, new int[] {0, 0, TEXTURE_SIZE * 2, TEXTURE_SIZE}, COLOR, NEAREST, (Consumer<BlitSuite>) s -> {
                final int name = s.tex.renderbuffer(RGBA8, TEXTURE_SIZE * 2, TEXTURE_SIZE, 4);
                GLSMFramebuffer.glFramebufferRenderbuffer(READ, C0, RENDERBUFFER, name);
            }));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("errors")
    void anErrorWritesNothing(String name, int expected, int[] source, int mask, int filter, Consumer<BlitSuite> setUp) {
        final int to = target(RGBA8);
        tex.reads(tex.colors(RGBA8));
        tex.draws(to);
        setUp.accept(this);

        GlState.assertError(expected, () -> blit(source, ALL, mask, filter), name);
        assertImage(BlitSuite::before, to, 0, "the target");
    }
}
