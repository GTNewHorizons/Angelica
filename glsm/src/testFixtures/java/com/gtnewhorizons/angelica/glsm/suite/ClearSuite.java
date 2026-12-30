package com.gtnewhorizons.angelica.glsm.suite;

import com.gtnewhorizons.angelica.glsm.GLSMBlend;
import com.gtnewhorizons.angelica.glsm.GLSMBuffers;
import com.gtnewhorizons.angelica.glsm.GLSMDepthStencilAlpha;
import com.gtnewhorizons.angelica.glsm.GLSMDraws;
import com.gtnewhorizons.angelica.glsm.GLSMEnable;
import com.gtnewhorizons.angelica.glsm.GLSMFramebuffer;
import com.gtnewhorizons.angelica.glsm.GLSMQueries;
import com.gtnewhorizons.angelica.glsm.GLSMRasterizer;
import com.gtnewhorizons.angelica.glsm.GLSMTextures;
import com.gtnewhorizons.angelica.glsm.RenderSystem;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL12;
import org.lwjgl.opengl.GL13;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL21;
import org.lwjgl.opengl.GL30;
import org.lwjgl.opengl.GL31;
import org.lwjgl.opengl.GL42;
import org.lwjgl.opengl.GL43;

import java.nio.ByteBuffer;
import java.util.function.Consumer;
import java.util.stream.Stream;

import static com.gtnewhorizons.angelica.glsm.suite.Buf.elements;
import static com.gtnewhorizons.angelica.glsm.suite.Tex.BLUE;
import static com.gtnewhorizons.angelica.glsm.suite.Tex.C0;
import static com.gtnewhorizons.angelica.glsm.suite.Tex.FIRST;
import static com.gtnewhorizons.angelica.glsm.suite.Tex.GREEN;
import static com.gtnewhorizons.angelica.glsm.suite.Tex.RED;
import static com.gtnewhorizons.angelica.glsm.suite.Tex.SECOND;
import static com.gtnewhorizons.angelica.glsm.suite.Tex.TEXTURE_SIZE;
import static com.gtnewhorizons.angelica.glsm.suite.Tex.WHITE;
import static com.gtnewhorizons.angelica.glsm.suite.Tex.attachLayer;
import static com.gtnewhorizons.angelica.glsm.suite.Tex.attachWhole;
import static com.gtnewhorizons.angelica.glsm.suite.Tex.bind;
import static com.gtnewhorizons.angelica.glsm.suite.Tex.box;
import static com.gtnewhorizons.angelica.glsm.suite.Tex.rgba;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;

public abstract class ClearSuite extends GlSuite {

    private static final int FBO = GL30.GL_FRAMEBUFFER;
    private static final int RB = GL30.GL_RENDERBUFFER;
    private static final int T2D = GL11.GL_TEXTURE_2D;
    private static final int ARRAY = GL30.GL_TEXTURE_2D_ARRAY;
    private static final int VOLUME = GL12.GL_TEXTURE_3D;
    private static final int LINES = GL30.GL_TEXTURE_1D_ARRAY;
    private static final int CUBE = GL13.GL_TEXTURE_CUBE_MAP;
    private static final int FACE = GL13.GL_TEXTURE_CUBE_MAP_POSITIVE_X;
    private static final int DS = GL30.GL_DEPTH_STENCIL_ATTACHMENT;
    private static final int RGBA8 = GL11.GL_RGBA8;
    private static final int RGBA = GL11.GL_RGBA;
    private static final int UBYTE = GL11.GL_UNSIGNED_BYTE;
    private static final int COLOR = GL11.GL_COLOR_BUFFER_BIT;
    private static final int DEPTH = GL11.GL_DEPTH_BUFFER_BIT;
    private static final int STENCIL = GL11.GL_STENCIL_BUFFER_BIT;
    private static final int RED_BITS = 0xFF;
    private static final int GREEN_BITS = 0xFF00;

    private static final int X = 2;
    private static final int Y = 1;
    private static final int W = 3;
    private static final int H = 4;

    private static final String SAMPLE = "uniform sampler2D tex;\nout vec4 color;\nvoid main() { color = texelFetch(tex, ivec2(gl_FragCoord.xy), 0); }\n";

    private int elsewhere;
    private int elsewhereFbo;

    @BeforeEach
    void create() {
        elsewhere = black();
        elsewhereFbo = fbo(elsewhere);
        Tex.clear(0);
        bind(0);
    }

    private int black() { return tex.black(RGBA8, TEXTURE_SIZE, TEXTURE_SIZE); }

    private int fbo(int... colors) {
        final int fbo = tex.fbo(FBO);
        Tex.attachAll(colors);
        return fbo;
    }

    private static void clear(int fbo, int rgba) {
        bind(fbo);
        Tex.clear(rgba);
    }

    private static void clear(int mask, double depth, int stencil) {
        GLSMDepthStencilAlpha.glClearDepth(depth);
        GLSMDepthStencilAlpha.glClearStencil(stencil);
        GLSMFramebuffer.glClear(mask);
    }

    private int fill(int outputs, int rgba) {
        final StringBuilder fs = new StringBuilder();
        for (int i = 0; i < outputs; i++) fs.append("layout(location = ").append(i).append(") out vec4 o").append(i).append(";\n");
        fs.append("void main() { ");
        for (int i = 0; i < outputs; i++) fs.append("o").append(i).append(" = ");
        return programs.link(Draw.COVER_VS, fs + "vec4(" + (rgba & 0xFF) + ".0, " + (rgba >>> 8 & 0xFF) + ".0, " + (rgba >>> 16 & 0xFF) + ".0, " + (rgba >>> 24) + ".0) / 255.0; }\n");
    }

    private void drawBox(int fbo, int program) {
        bind(fbo);
        GLSMRasterizer.glViewport(0, 0, TEXTURE_SIZE, TEXTURE_SIZE);
        Tex.scissor(X, Y, W, H);
        draw.cover(program);
        Tex.noScissor();
    }

    private static void clearBox(int rgba) {
        Tex.scissor(X, Y, W, H);
        Tex.clear(rgba);
        Tex.noScissor();
    }

    private static Tex.Texel boxed(int inside, int outside) { return box(X, Y, W, H, inside, (x, y) -> outside); }
    private static int[] texels(int texture) { return Tex.rgbaOf(texture, 0, TEXTURE_SIZE, TEXTURE_SIZE); }
    private static void assertTexture(Tex.Texel expected, int texture, String what) { Tex.assertTexels(TEXTURE_SIZE, expected, texels(texture), what); }

    private static void assertDepths(Tex.Texel cleared, float inside, float outside) {
        final float[] depths = Tex.readDepth(0, 0, TEXTURE_SIZE, TEXTURE_SIZE);
        for (int i = 0; i < depths.length; i++) assertEquals(cleared.at(i % TEXTURE_SIZE, i / TEXTURE_SIZE) == 1 ? inside : outside, depths[i], 1e-3f, "depth " + i);
    }

    private void clearThenDrawElsewhere(int fbo, int rgba) {
        clear(fbo, rgba);
        drawElsewhere();
    }

    private void drawElsewhere() { drawBox(elsewhereFbo, fill(1, WHITE)); }

    @ParameterizedTest(name = "after a draw: {0}, scissor: {1}, color mask: {2}")
    @CsvSource({"false, false, true", "false, true, false", "false, true, true", "true, false, false", "true, false, true", "true, true, false", "true, true, true"})
    void aMaskAndAScissorKeepTheRest(boolean drawn, boolean scissor, boolean masked) {
        final int[] colors = {black(), black(), black()};
        final int fbo = fbo(colors);
        Tex.clear(BLUE);
        GLSMFramebuffer.glDrawBuffers(new int[] {C0, GL11.GL_NONE, C0 + 2});
        if (drawn) {
            GLSMRasterizer.glViewport(0, 0, TEXTURE_SIZE, TEXTURE_SIZE);
            draw.cover(fill(3, BLUE));
        }
        if (scissor) Tex.scissor(-1, 2, 4, 3);
        if (masked) GLSMBlend.glColorMask(true, true, false, false);
        Tex.clear(rgba(51, 102, 0, 0));
        Tex.noScissor();
        final int inside = masked ? rgba(51, 102, 255, 255) : rgba(51, 102, 0, 0);
        bind(fbo);
        for (int i = 0; i < 3; i++) assertTexture(i == 1 ? (x, y) -> BLUE : box(0, 2, 3, 3, inside, (x, y) -> scissor ? BLUE : inside), colors[i], "attachment " + i);
    }

    @Test
    void everyDrawBufferHasItsOwnMask() {
        final int[] colors = {black(), tex.black(GL30.GL_RGBA16F, TEXTURE_SIZE, TEXTURE_SIZE), tex.black(GL30.GL_RG16F, TEXTURE_SIZE, TEXTURE_SIZE)};
        fbo(colors);
        Tex.clear(0);
        GLSMBlend.glColorMaski(0, true, false, false, false);
        GLSMBlend.glColorMaski(1, false, true, false, true);
        GLSMBlend.glColorMaski(2, false, true, true, true);
        Tex.clear(1f, 0.5f, 1f, 2f);
        final float[][] expected = {{1, 0, 0, 0}, {0, 0.5f, 0, 2}, {0, 0.5f, 0, 1}};
        for (int i = 0; i < 3; i++) {
            final float[] texels = Tex.floatsOf(colors[i], 0, TEXTURE_SIZE, TEXTURE_SIZE);
            for (int c = 0; c < texels.length; c++) assertEquals(expected[i][c & 3], texels[c], "attachment " + i + ", value " + c);
        }
    }

    private void clearedInAllBuffers(boolean window) {
        if (!window) {
            fbo(tex.colors(RGBA8));
            final int renderbuffer = tex.renderbuffer(GL30.GL_DEPTH24_STENCIL8, TEXTURE_SIZE, TEXTURE_SIZE, 0);
            GLSMFramebuffer.glFramebufferRenderbuffer(FBO, GL30.GL_DEPTH_ATTACHMENT, RB, renderbuffer);
            GLSMFramebuffer.glFramebufferRenderbuffer(FBO, GL30.GL_STENCIL_ATTACHMENT, RB, renderbuffer);
            Tex.assertComplete();
        }
        GLSMBlend.glClearColor(1f, 0.2f, 0.4f, 1f);
        clear(COLOR | DEPTH | STENCIL, 0.25, 7);
        assertPixels(0.25f, 7, "all masks on");
    }

    @ParameterizedTest(name = "framebuffer 0: {0}")
    @ValueSource(booleans = {false, true})
    void aDisabledMaskKeepsItsBuffer(boolean window) {
        clearedInAllBuffers(window);
        GLSMBlend.glColorMask(false, false, false, false);
        GLSMDepthStencilAlpha.glDepthMask(false);
        GLSMDepthStencilAlpha.glStencilMask(0);
        GLSMBlend.glClearColor(0.6f, 0.6f, 0.6f, 0.6f);
        clear(COLOR | DEPTH | STENCIL, 0.75, 3);
        assertPixels(0.25f, 7, "all masks off");
        GLSMDepthStencilAlpha.glDepthMask(true);
        clear(COLOR | DEPTH | STENCIL, 0.75, 9);
        assertPixels(0.75f, 7, "the depth mask");
    }

    @ParameterizedTest(name = "framebuffer 0: {0}")
    @ValueSource(booleans = {false, true})
    void aClearTakesTheStencilMaskOfTheFront(boolean window) {
        clearedInAllBuffers(window);
        GLSMDepthStencilAlpha.glStencilMaskSeparate(GL11.GL_BACK, 0);
        clear(STENCIL, 0.25, 3);
        assertPixels(0.25f, 3, "the back's mask is 0");
    }

    @Test
    void framebufferZeroWithoutADrawBufferKeepsItsColor() {
        GLSMBlend.glClearColor(1f, 0.2f, 0.4f, 1f);
        clear(COLOR | DEPTH | STENCIL, 0.75, 5);
        GLSMFramebuffer.glDrawBuffer(GL11.GL_NONE);
        GLSMBlend.glClearColor(0.6f, 0.6f, 0.6f, 0.6f);
        clear(COLOR | DEPTH | STENCIL, 0.25, 11);
        GLSMFramebuffer.glDrawBuffer(GL11.GL_BACK);
        assertPixels(0.25f, 11, "GL_NONE");
    }

    private static void assertPixels(float depth, int stencil, String what) {
        Tex.assertAll(rgba(255, 51, 102, 255), Tex.readRgba(0, 0, TEXTURE_SIZE, TEXTURE_SIZE), what + ": color");
        for (float d : Tex.readDepth(0, 0, TEXTURE_SIZE, TEXTURE_SIZE)) assertEquals(depth, d, 1e-5f, what + ": depth");
        Tex.assertAll(stencil, Tex.readStencil(0, 0, TEXTURE_SIZE, TEXTURE_SIZE), what + ": stencil");
    }

    @ParameterizedTest(name = "0x{0}")
    @ValueSource(strings = {"5C", "C3"})
    void aWholeStencilClearTakesTheLowEightBits(String hex) {
        final int value = Integer.parseInt(hex, 16);
        draw.target(RGBA8, TEXTURE_SIZE, TEXTURE_SIZE);
        clear(STENCIL, 1, 0x100 | value);
        Tex.assertAll(value, Tex.readStencil(0, 0, TEXTURE_SIZE, TEXTURE_SIZE), "whole");
    }

    // Values from 128 on are negative as a byte.
    @ParameterizedTest(name = "0x{0}, after a draw: {1}")
    @CsvSource({"5C, false", "5C, true", "C3, false", "C3, true"})
    void aStencilValueIsClearedBitByBit(String hex, boolean drawn) {
        final int value = Integer.parseInt(hex, 16);
        final Draw.Target target = draw.target(RGBA8, TEXTURE_SIZE, TEXTURE_SIZE);
        clear(COLOR | DEPTH | STENCIL, 0.5, 0x15);
        if (drawn) drawBox(target.fbo(), fill(1, WHITE));
        Tex.scissor(0, 2, 3, 3);
        clear(STENCIL, 1, value);
        Tex.assertTexels(TEXTURE_SIZE, box(0, 2, 3, 3, value, (x, y) -> 0x15), Tex.readStencil(0, 0, TEXTURE_SIZE, TEXTURE_SIZE), "scissored");
        GLSMDepthStencilAlpha.glStencilMask(0x0F);
        clear(STENCIL, 1, ~value & 0x7F);
        final int mixed = value & 0xF0 | ~value & 0x0F;
        Tex.assertTexels(TEXTURE_SIZE, box(0, 2, 3, 3, mixed, (x, y) -> 0x15), Tex.readStencil(0, 0, TEXTURE_SIZE, TEXTURE_SIZE), "masked");
        assertDepths((x, y) -> 1, 0.5f, 0.5f);
    }

    @ParameterizedTest(name = "after a draw: {0}")
    @ValueSource(booleans = {false, true})
    void aScissorLimitsColorAndDepth(boolean drawn) {
        final Draw.Target target = draw.target(RGBA8, TEXTURE_SIZE, TEXTURE_SIZE);
        Tex.clear(BLUE);
        clear(DEPTH, 0.9, 0);
        if (drawn) drawBox(target.fbo(), fill(1, BLUE));
        Tex.scissor(0, 0, TEXTURE_SIZE / 2, TEXTURE_SIZE);
        GLSMBlend.glClearColor(1, 0, 0, 1);
        clear(COLOR | DEPTH, 0, 0);
        Tex.scissor(0, 0, 0, TEXTURE_SIZE);
        clear(COLOR | DEPTH, 0.3, 0);
        Tex.assertTexels(TEXTURE_SIZE, (x, y) -> x < 4 ? RED : BLUE, target.read(), "color");
        assertDepths((x, y) -> x < 4 ? 1 : 0, 0, 0.9f);
    }

    private int layers(int target, boolean stencil, int layers) {
        final int texture = tex.texture(target);
        final int internalFormat = stencil ? GL30.GL_DEPTH24_STENCIL8 : RGBA8;
        final int format = stencil ? GL30.GL_DEPTH_STENCIL : RGBA;
        final int type = stencil ? GL30.GL_UNSIGNED_INT_24_8 : UBYTE;
        for (int face = 0; target == CUBE && face < 6; face++) Tex.image(FACE + face, 0, internalFormat, TEXTURE_SIZE, TEXTURE_SIZE, format, type);
        if (target != CUBE) Tex.define(target, 0, internalFormat, TEXTURE_SIZE, target == LINES ? layers : TEXTURE_SIZE, layers, format, type, null);
        return texture;
    }

    private void assertLayers(int expected, int target, int texture, int layers) {
        for (int face = 0; target == CUBE && face < 6; face++) Tex.assertAll(expected, Buf.ints(Tex.level(FACE + face, texture, 0, RGBA, UBYTE, TEXTURE_SIZE * TEXTURE_SIZE * 4)), "face " + face);
        if (target != CUBE) Tex.assertAll(expected, draw.texels(target, texture, 0, TEXTURE_SIZE, target == LINES ? layers : TEXTURE_SIZE, target == LINES ? 1 : layers), layers + " layers");
    }

    @ParameterizedTest(name = "{0}")
    @CsvSource({"2D array, " + ARRAY + ", 3", "volume, " + VOLUME + ", 3", "cube, " + CUBE + ", 6", "1D array, " + LINES + ", 3"})
    void aMaskHoldsForEveryLayer(String name, int target, int layers) {
        final int color = layers(target, false, layers);
        tex.fbo(FBO);
        attachWhole(C0, color);
        Tex.clear(WHITE);
        GLSMBlend.glColorMask(false, true, true, true);
        Tex.clear(0);
        GLSMBlend.glColorMask(true, true, true, true);
        assertLayers(RED_BITS, target, color, layers);
    }

    @ParameterizedTest(name = "volumes: {0}, masked: {1}")
    @CsvSource({"false, false", "false, true", "true, false", "true, true"})
    void layersOnlyOneAttachmentHasAreClearedToo(boolean volumes, boolean masked) {
        final int target = volumes ? VOLUME : ARRAY;
        final int two = layers(target, false, 2);
        final int six = layers(target, false, 6);
        final int stencil = layers(ARRAY, true, 4);
        tex.fbo(FBO);
        attachWhole(C0, two);
        attachWhole(C0 + 1, six);
        attachWhole(DS, stencil);
        GLSMFramebuffer.glDrawBuffers(new int[] {C0, C0 + 1});
        GLSMBlend.glClearColor(1, 1, 1, 1);
        clear(COLOR | STENCIL, 1, 0);
        if (masked) {
            GLSMBlend.glColorMask(false, true, true, true);
            GLSMDepthStencilAlpha.glStencilMask(0x3C);
        }
        GLSMBlend.glClearColor(0, 0, 0, 0);
        clear(COLOR | STENCIL, 1, 0xFF);
        GLSMBlend.glColorMask(true, true, true, true);
        assertLayers(masked ? RED_BITS : 0, target, six, 6);
        assertLayers(masked ? RED_BITS : 0, target, two, 2);
        tex.fbo(FBO);
        for (int layer = 0; layer < 4; layer++) {
            attachLayer(DS, stencil, layer);
            Tex.assertAll(masked ? 0x3C : 0xFF, Tex.readStencil(0, 0, TEXTURE_SIZE, TEXTURE_SIZE), "stencil of layer " + layer);
        }
    }

    @Test
    void aFormatWithoutAlphaKeepsItAtOne() {
        final int color = tex.texture(GL11.GL_RGB8, TEXTURE_SIZE, TEXTURE_SIZE, GL11.GL_RGB, UBYTE);
        fbo(color);
        Tex.clear(0);
        GLSMBlend.glColorMask(true, false, false, true);
        Tex.clear(rgba(255, 255, 255, 0));
        assertTexture((x, y) -> RED, color, "color");
    }

    @ParameterizedTest(name = "encoded: {0}, masked: {1}, drawn after: {2}")
    @CsvSource({"false, false, false", "false, true, false", "true, false, false", "true, true, false", "false, false, true", "true, false, true"})
    void theSrgbSwitchOfTheClearCounts(boolean encoded, boolean masked, boolean drawn) {
        final int color = tex.black(GL21.GL_SRGB8_ALPHA8, TEXTURE_SIZE, TEXTURE_SIZE);
        final int fbo = fbo(color);
        srgb(encoded);
        if (masked) GLSMBlend.glColorMask(true, false, false, false);
        Tex.clear(0.5f, 0, 0, 0);
        srgb(encoded != drawn);
        if (drawn) drawBox(fbo, fill(1, WHITE));
        srgb(false);
        final int cleared = encoded ? 188 : 128;
        Tex.assertNear(TEXTURE_SIZE, drawn ? boxed(WHITE, cleared) : (x, y) -> cleared, texels(color), 1, "color");
    }

    private static void srgb(boolean on) {
        if (on) GLSMEnable.glEnable(GL30.GL_FRAMEBUFFER_SRGB);
        else GLSMEnable.glDisable(GL30.GL_FRAMEBUFFER_SRGB);
    }

    @Test
    void framebufferZeroIsClearedFromTheBottomLeft() {
        Tex.clear(rgba(0, 0, 0, 255));
        clear(STENCIL, 1, 0);
        Tex.scissor(0, 0, TEXTURE_SIZE, 2);
        Tex.clear(RED);
        Tex.scissor(0, 0, 2, TEXTURE_SIZE);
        GLSMBlend.glColorMask(false, true, false, false);
        Tex.clear(WHITE);
        GLSMDepthStencilAlpha.glStencilMask(1);
        clear(STENCIL, 1, 3);
        Tex.assertTexels(TEXTURE_SIZE, (x, y) -> rgba(y < 2 ? 255 : 0, x < 2 ? 255 : 0, 0, 255), Tex.readRgba(0, 0, TEXTURE_SIZE, TEXTURE_SIZE), "color");
        Tex.assertTexels(TEXTURE_SIZE, (x, y) -> x < 2 ? 1 : 0, Tex.readStencil(0, 0, TEXTURE_SIZE, TEXTURE_SIZE), "stencil");
    }

    static Stream<Arguments> errors() {
        return Stream.of(
            Arguments.of("an unknown bit", COLOR | 1, true, GL11.GL_INVALID_VALUE),
            Arguments.of("the accumulation buffer", COLOR | GL11.GL_ACCUM_BUFFER_BIT, true, GL11.GL_INVALID_VALUE),
            Arguments.of("an unknown bit without an attachment", 1, false, GL11.GL_INVALID_VALUE),
            Arguments.of("nothing without an attachment", 0, false, GL30.GL_INVALID_FRAMEBUFFER_OPERATION));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("errors")
    void anErrorClearsNothing(String name, int mask, boolean attached, int error) {
        final int color = black();
        fbo(color);
        Tex.clear(WHITE);
        GLSMBlend.glClearColor(0, 0, 0, 0);
        if (!attached) Tex.attach(FBO, C0, 0);
        GlState.assertError(error, () -> GLSMFramebuffer.glClear(mask), name);
        assertTexture((x, y) -> WHITE, color, "color");
    }

    private static Arguments ineffective(String name, int mask, Runnable before, Consumer<ClearSuite> after) { return Arguments.of(name, mask, before, after); }

    static Stream<Arguments> ineffectiveClears() {
        return Stream.of(
            ineffective("depth and stencil without an attachment", DEPTH | STENCIL, () -> {}, s -> {}),
            ineffective("an area without a height", COLOR, () -> Tex.scissor(0, 0, 4, 0), s -> {}),
            ineffective("an area outside", COLOR, () -> Tex.scissor(TEXTURE_SIZE, 0, 4, 4), s -> {}),
            ineffective("discard", COLOR, () -> GLSMEnable.glEnable(GL30.GL_RASTERIZER_DISCARD), s -> {
                s.drawBox(GLSMQueries.glGetInteger(GL30.GL_FRAMEBUFFER_BINDING), s.fill(1, RED));
                GLSMEnable.glDisable(GL30.GL_RASTERIZER_DISCARD);
            }),
            ineffective("feedback", COLOR, () -> {
                GLSMDraws.glFeedbackBuffer(GL11.GL_3D, BufferUtils.createFloatBuffer(16));
                GLSMDraws.glRenderMode(GL11.GL_FEEDBACK);
            }, s -> GLSMDraws.glRenderMode(GL11.GL_RENDER)));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("ineffectiveClears")
    void someClearsChangeNothing(String name, int mask, Runnable before, Consumer<ClearSuite> after) {
        final int color = black();
        fbo(color);
        Tex.clear(WHITE);
        GLSMBlend.glClearColor(0, 0, 0, 0);
        before.run();
        GLSMFramebuffer.glClear(mask);
        after.accept(this);
        assertTexture((x, y) -> WHITE, color, "color");
    }

    @ParameterizedTest(name = "in the next frame: {0}")
    @ValueSource(booleans = {false, true})
    void clearsOneAfterTheOtherAddUp(boolean nextFrame) {
        final Draw.Target target = draw.target(RGBA8, TEXTURE_SIZE, TEXTURE_SIZE);
        Tex.clear(FIRST);
        clear(DEPTH, 0.25, 0x5C);
        GLSMFramebuffer.glClear(STENCIL);
        Tex.clear(SECOND);
        if (nextFrame) backend().nextFrame();
        Tex.assertAll(SECOND, target.read(), "color");
        assertDepths((x, y) -> 1, 0.25f, 0.25f);
        Tex.assertAll(0x5C, Tex.readStencil(0, 0, TEXTURE_SIZE, TEXTURE_SIZE), "stencil");
    }

    private interface Reader {
        int[] read(ClearSuite s, int cleared, int fbo);
    }

    private static Arguments reader(String name, Reader reader) { return Arguments.of(name, reader, false); }

    private int[] sampled(int cleared, int into, int fbo) {
        GLSMTextures.glBindTexture(T2D, cleared);
        bind(fbo);
        draw.cover(programs.link(Draw.COVER_VS, SAMPLE));
        return texels(into);
    }

    private static void blit(int from, int to, int x0, int y0, int x1, int y1) {
        GLSMFramebuffer.glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER, from);
        GLSMFramebuffer.glBindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER, to);
        GLSMFramebuffer.glBlitFramebuffer(x0, y0, x1, y1, x0, y0, x1, y1, COLOR, GL11.GL_NEAREST);
    }

    static Stream<Arguments> readers() {
        return Stream.of(
            Arguments.of("sampled by the same framebuffer's next draw", (Reader) (s, cleared, fbo) -> s.sampled(cleared, s.elsewhere, s.elsewhereFbo), true),
            reader("sampled by another framebuffer's draw", (s, cleared, fbo) -> {
                final int into = s.black();
                return s.sampled(cleared, into, s.fbo(into));
            }),
            reader("imageLoad", (s, cleared, fbo) -> {
                require(Need.COMPUTE);
                final int out = s.buf.boundAt(GL43.GL_SHADER_STORAGE_BUFFER, 1, new int[TEXTURE_SIZE * TEXTURE_SIZE]);
                GLSMTextures.glBindImageTexture(0, cleared, 0, false, 0, GL15.GL_READ_ONLY, RGBA8);
                Programs.dispatch(s.programs.compute("layout(local_size_x = 8, local_size_y = 8) in;\nlayout(binding = 0, rgba8) uniform readonly image2D img;\n"
                    + "layout(std430, binding = 1) buffer Out { uint texels[]; };\nvoid main() { ivec2 p = ivec2(gl_GlobalInvocationID.xy); texels[p.y * 8 + p.x] = packUnorm4x8(imageLoad(img, p)); }\n"), 1, 1, 1);
                GLSMBuffers.glMemoryBarrier(GL42.GL_BUFFER_UPDATE_BARRIER_BIT);
                return Buf.ints(out, TEXTURE_SIZE * TEXTURE_SIZE);
            }),
            reader("glCopyImageSubData", (s, cleared, fbo) -> {
                require(Need.GL_43);
                final int to = s.black();
                GLSMTextures.glCopyImageSubData(cleared, T2D, 0, 0, 0, 0, to, T2D, 0, 0, 0, 0, TEXTURE_SIZE, TEXTURE_SIZE, 1);
                return texels(to);
            }),
            reader("glBlitFramebuffer", (s, cleared, fbo) -> {
                final int to = s.black();
                blit(fbo, s.fbo(to), 0, 0, TEXTURE_SIZE, TEXTURE_SIZE);
                return texels(to);
            }),
            reader("glCopyTexSubImage2D", (s, cleared, fbo) -> {
                final int to = s.black();
                bind(fbo);
                GLSMTextures.glBindTexture(T2D, to);
                GLSMTextures.glCopyTexSubImage2D(T2D, 0, 0, 0, 0, 0, TEXTURE_SIZE, TEXTURE_SIZE);
                return texels(to);
            }),
            reader("glGenerateMipmap", (s, cleared, fbo) -> {
                GLSMTextures.glBindTexture(T2D, cleared);
                GLSMTextures.glGenerateMipmap(T2D);
                return Tex.rgbaOf(cleared, 1, TEXTURE_SIZE / 2, TEXTURE_SIZE / 2);
            }),
            reader("glReadPixels", (s, cleared, fbo) -> {
                bind(fbo);
                return Tex.readRgba(0, 0, TEXTURE_SIZE, TEXTURE_SIZE);
            }),
            reader("glGetTexImage", (s, cleared, fbo) -> texels(cleared)),
            reader("glGetTexImage after glFinish", (s, cleared, fbo) -> {
                GLSMDraws.glFinish();
                return texels(cleared);
            }),
            reader("glGetTexImage without the framebuffer", (s, cleared, fbo) -> {
                GLSMFramebuffer.glDeleteFramebuffers(fbo);
                return texels(cleared);
            }));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("readers")
    void aReadSeesTheClear(String name, Reader reader, boolean writesElsewhere) {
        final int cleared = tex.colors(RGBA8);
        final int fbo = fbo(cleared);
        clearThenDrawElsewhere(fbo, FIRST);
        Tex.assertAll(FIRST, reader.read(this, cleared, fbo), name);
        if (!writesElsewhere) assertTexture(boxed(WHITE, 0), elsewhere, "the draw between them");
    }

    private interface Writer {
        void write(ClearSuite s, int cleared, int fbo);
    }

    private static Arguments writer(String name, Writer writer) { return Arguments.of(name, writer); }
    private int second() { return tex.filled(RGBA8, TEXTURE_SIZE, TEXTURE_SIZE, Tex.texels(TEXTURE_SIZE, TEXTURE_SIZE, (x, y) -> SECOND)); }

    static Stream<Arguments> writers() {
        return Stream.of(
            writer("a draw through another framebuffer", (s, cleared, fbo) -> s.drawBox(s.fbo(cleared, s.black()), s.fill(2, SECOND))),
            writer("a scissored clear", (s, cleared, fbo) -> {
                bind(fbo);
                clearBox(SECOND);
            }),
            writer("a scissored clear through another framebuffer", (s, cleared, fbo) -> {
                s.fbo(s.black(), cleared);
                clearBox(SECOND);
            }),
            writer("glTexSubImage2D", (s, cleared, fbo) -> {
                GLSMTextures.glBindTexture(T2D, cleared);
                GLSMTextures.glTexSubImage2D(T2D, 0, X, Y, W, H, RGBA, UBYTE, Buf.words(Tex.texels(W, H, (x, y) -> SECOND)));
            }),
            writer("glCopyImageSubData", (s, cleared, fbo) -> {
                require(Need.GL_43);
                GLSMTextures.glCopyImageSubData(s.second(), T2D, 0, X, Y, 0, cleared, T2D, 0, X, Y, 0, W, H, 1);
            }),
            writer("glBlitFramebuffer", (s, cleared, fbo) -> blit(s.fbo(s.second()), fbo, X, Y, X + W, Y + H)),
            writer("glCopyTexSubImage2D", (s, cleared, fbo) -> {
                s.fbo(s.second());
                GLSMTextures.glBindTexture(T2D, cleared);
                GLSMTextures.glCopyTexSubImage2D(T2D, 0, X, Y, X, Y, W, H);
            }),
            writer("imageStore", (s, cleared, fbo) -> {
                require(Need.COMPUTE);
                GLSMTextures.glBindImageTexture(0, cleared, 0, false, 0, GL15.GL_WRITE_ONLY, RGBA8);
                Programs.dispatch(s.programs.compute("layout(local_size_x = 3, local_size_y = 4) in;\nlayout(binding = 0, rgba8) uniform writeonly image2D img;\n"
                    + "void main() { imageStore(img, ivec2(gl_GlobalInvocationID.xy) + ivec2(2, 1), vec4(51.0, 153.0, 255.0, 102.0) / 255.0); }\n"), 1, 1, 1);
                GLSMBuffers.glMemoryBarrier(GL42.GL_TEXTURE_UPDATE_BARRIER_BIT);
            }));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("writers")
    void aPartialWriteLandsOnTheClear(String name, Writer writer) {
        final int cleared = tex.colors(RGBA8);
        final int fbo = fbo(cleared);
        clearThenDrawElsewhere(fbo, FIRST);
        writer.write(this, cleared, fbo);
        assertTexture(boxed(SECOND, FIRST), cleared, name);
        assertTexture(boxed(WHITE, 0), elsewhere, "the draw between them");
    }

    @ParameterizedTest(name = "masked: {0}")
    @ValueSource(booleans = {false, true})
    void theLaterOfTwoClearsThroughTwoFramebuffersWins(boolean masked) {
        final int twice = black();
        final int once = black();
        final int first = fbo(twice, once);
        final int other = black();
        final int second = fbo(other, twice);
        Tex.clear(0);
        clear(first, FIRST);
        if (masked) GLSMBlend.glColorMask(true, false, true, true);
        clear(second, SECOND);
        GLSMBlend.glColorMask(true, true, true, true);
        drawElsewhere();
        drawBox(second, fill(2, WHITE));
        assertTexture(boxed(WHITE, masked ? SECOND & ~GREEN_BITS | FIRST & GREEN_BITS : SECOND), twice, "cleared twice");
        assertTexture(boxed(WHITE, masked ? SECOND & ~GREEN_BITS : SECOND), other, "cleared by the second");
        assertTexture((x, y) -> FIRST, once, "cleared by the first");
    }

    private int layeredArray(int target, int layers) {
        final int texture = tex.texture(target);
        Tex.image3D(target, RGBA8, TEXTURE_SIZE, TEXTURE_SIZE, layers, RGBA, UBYTE, new int[TEXTURE_SIZE * TEXTURE_SIZE * layers]);
        return texture;
    }

    private int layerFbo(int texture, int layer) {
        final int fbo = tex.fbo(FBO);
        attachLayer(C0, texture, layer);
        return fbo;
    }

    private static void assertRead(Tex.Texel expected, int fbo, String what) {
        bind(fbo);
        Tex.assertTexels(TEXTURE_SIZE, expected, Tex.readRgba(0, 0, TEXTURE_SIZE, TEXTURE_SIZE), what);
    }

    @Test
    void layersAreClearedApartAndTogether() {
        final int array = layeredArray(ARRAY, 2);
        final int[] layers = {layerFbo(array, 0), layerFbo(array, 1)};
        final int both = tex.fbo(FBO);
        attachWhole(C0, array);
        clear(layers[0], FIRST);
        clearThenDrawElsewhere(layers[1], SECOND);
        drawBox(layers[1], fill(1, WHITE));
        assertRead((x, y) -> FIRST, layers[0], "layer 0");
        assertRead(boxed(WHITE, SECOND), layers[1], "layer 1");
        clearThenDrawElsewhere(both, GREEN);
        drawBox(layers[0], fill(1, WHITE));
        assertRead(boxed(WHITE, GREEN), layers[0], "layer 0 of both");
        assertRead((x, y) -> GREEN, layers[1], "layer 1 of both");
        clearThenDrawElsewhere(layers[1], BLUE);
        drawBox(both, fill(1, WHITE));
        assertRead((x, y) -> BLUE, layers[1], "layer 1 before a draw into layer 0 of both");
    }

    @ParameterizedTest(name = "volume: {0}")
    @ValueSource(booleans = {false, true})
    void aLayerClearedAgainKeepsItsNeighborsClear(boolean volume) {
        final int target = volume ? VOLUME : ARRAY;
        final int texture = layeredArray(target, 2);
        final int both = tex.fbo(FBO);
        for (int layer = 0; layer < 2; layer++) attachLayer(C0 + layer, texture, layer);
        GLSMFramebuffer.glDrawBuffers(new int[] {C0, C0 + 1});
        final int second = layerFbo(texture, 1);
        clear(both, FIRST);
        clearThenDrawElsewhere(second, SECOND);
        Tex.assertTexels(TEXTURE_SIZE, (x, y) -> y < TEXTURE_SIZE ? FIRST : SECOND, draw.texels(target, texture, 0, TEXTURE_SIZE, TEXTURE_SIZE, 2), "both layers");
    }

    @Test
    void aPassWithFewerLayersKeepsTheClearOfTheRest() {
        final int two = layeredArray(ARRAY, 2);
        final int one = layeredArray(ARRAY, 1);
        final int all = tex.fbo(FBO);
        attachWhole(C0, two);
        final int fewer = tex.fbo(FBO);
        attachWhole(C0, two);
        attachWhole(C0 + 1, one);
        clearThenDrawElsewhere(all, FIRST);
        drawBox(fewer, fill(1, WHITE));
        assertRead(boxed(WHITE, FIRST), layerFbo(two, 0), "layer 0");
        assertRead((x, y) -> FIRST, layerFbo(two, 1), "layer 1");
    }

    @Test
    void levelsAreClearedApart() {
        final int texture = black();
        Tex.image(T2D, 1, RGBA8, TEXTURE_SIZE / 2, TEXTURE_SIZE / 2, RGBA, UBYTE, new int[TEXTURE_SIZE * TEXTURE_SIZE / 4]);
        Tex.maxLevel(T2D, 1);
        final int base = fbo(texture);
        final int level = tex.fbo(FBO);
        GLSMFramebuffer.glFramebufferTexture2D(FBO, C0, T2D, texture, 1);
        clear(level, SECOND);
        clearThenDrawElsewhere(base, FIRST);
        drawBox(base, fill(1, WHITE));
        assertTexture(boxed(WHITE, FIRST), texture, "level 0");
        Tex.assertAll(SECOND, Tex.rgbaOf(texture, 1, TEXTURE_SIZE / 2, TEXTURE_SIZE / 2), "level 1");
    }

    private int depthStencil() { return tex.texture(GL30.GL_DEPTH32F_STENCIL8, TEXTURE_SIZE, TEXTURE_SIZE, GL30.GL_DEPTH_STENCIL, GL30.GL_FLOAT_32_UNSIGNED_INT_24_8_REV); }

    @ParameterizedTest(name = "with depth: {0}")
    @ValueSource(booleans = {false, true})
    void aDrawIntoASmallerFramebufferDoesNotShrinkTheClear(boolean withDepth) {
        final int large = black();
        final int depth = withDepth ? depthStencil() : 0;
        final int whole = fbo(large);
        Tex.attach(FBO, DS, depth);
        final int smaller = fbo(large, tex.black(RGBA8, TEXTURE_SIZE / 2, TEXTURE_SIZE - 1));
        Tex.attach(FBO, DS, depth);
        bind(whole);
        clear(DEPTH, 0.75, 0);
        clearThenDrawElsewhere(whole, FIRST);
        bind(smaller);
        Tex.scissor(0, 0, TEXTURE_SIZE / 2, TEXTURE_SIZE - 1);
        draw.cover(fill(2, WHITE));
        assertTexture(box(0, 0, TEXTURE_SIZE / 2, TEXTURE_SIZE - 1, WHITE, (x, y) -> FIRST), large, "color");
        bind(whole);
        if (withDepth) assertDepths((x, y) -> 1, 0.75f, 0.75f);
    }

    private int depthFbo(int point, int depth) {
        final int fbo = fbo(black());
        Tex.attach(FBO, point, depth);
        return fbo;
    }

    @ParameterizedTest(name = "{0}")
    @CsvSource({"'both cleared, one attached', true, false", "'one cleared, both attached', false, false", "each cleared alone, false, true"})
    void depthAndStencilOfOneImageStayApart(String name, boolean together, boolean apart) {
        final int depth = depthStencil();
        final int both = depthFbo(DS, depth);
        final int onlyDepth = depthFbo(GL30.GL_DEPTH_ATTACHMENT, depth);
        final int onlyStencil = depthFbo(GL30.GL_STENCIL_ATTACHMENT, depth);
        bind(both);
        clear(DEPTH | STENCIL, 0.25, 0x15);
        GLSMDraws.glFinish();
        bind(together ? both : onlyDepth);
        clear(DEPTH | STENCIL, 0.75, 0x5C);
        if (apart) {
            bind(onlyStencil);
            GLSMFramebuffer.glClear(DEPTH | STENCIL);
        }
        drawElsewhere();
        GLSMEnable.glEnable(GL11.GL_DEPTH_TEST);
        drawBox(together ? onlyDepth : both, fill(1, WHITE));
        GLSMEnable.glDisable(GL11.GL_DEPTH_TEST);
        bind(both);
        assertDepths(boxed(1, 0), 0.5f, 0.75f);
        Tex.assertAll(together || apart ? 0x5C : 0x15, Tex.readStencil(0, 0, TEXTURE_SIZE, TEXTURE_SIZE), "stencil");
    }

    @Test
    void everySampleHasTheClear() {
        final int samples = tex.renderbuffer(RGBA8, TEXTURE_SIZE, TEXTURE_SIZE, 4);
        final int[] fbos = new int[2];
        for (int i = 0; i < 2; i++) {
            fbos[i] = tex.fbo(FBO);
            GLSMFramebuffer.glFramebufferRenderbuffer(FBO, C0, RB, samples);
        }
        final int resolved = black();
        clearThenDrawElsewhere(fbos[0], FIRST);
        drawBox(fbos[1], fill(1, WHITE));
        blit(fbos[1], fbo(resolved), 0, 0, TEXTURE_SIZE, TEXTURE_SIZE);
        assertTexture(boxed(WHITE, FIRST), resolved, "resolved");
    }

    @Test
    void anImageDefinedAnewAfterItsClear() {
        final int texture = black();
        final int fbo = fbo(texture);
        clearThenDrawElsewhere(fbo, FIRST);
        GLSMTextures.glBindTexture(T2D, texture);
        Tex.image(T2D, 0, RGBA8, TEXTURE_SIZE, TEXTURE_SIZE, RGBA, UBYTE, Tex.texels(TEXTURE_SIZE, TEXTURE_SIZE, Tex::texel));
        drawBox(fbo, fill(1, WHITE));
        assertTexture(box(X, Y, W, H, WHITE, Tex::texel), texture, "the new image");
    }

    @Test
    void manyClearsBeforeOneDrawAllArrive() {
        final int count = 70;
        final int[] textures = new int[count];
        final int[] fbos = new int[count];
        for (int i = 0; i < count; i++) fbos[i] = fbo(textures[i] = black());
        for (int i = 0; i < count; i++) clear(fbos[i], rgba(i, 255 - i, 2 * i, 7));
        drawBox(fbos[count - 1], fill(1, WHITE));
        for (int i = 0; i < count; i++) {
            final int color = rgba(i, 255 - i, 2 * i, 7);
            assertTexture(i == count - 1 ? boxed(WHITE, color) : (x, y) -> color, textures[i], "clear " + i);
        }
    }

    private static final int BUFFER = GL31.GL_COPY_WRITE_BUFFER;
    private static final int BYTES = 4096;

    private record Part(String name, int internalFormat, int format, int type, int offset, int size, double... value) {
        @Override public String toString() { return name; }
    }

    static Stream<Arguments> parts() {
        return Stream.of(
            new Part("a word", GL30.GL_R32UI, GL30.GL_RED_INTEGER, GL11.GL_UNSIGNED_INT, 256, 1024, 0x11223344),
            new Part("half a word", GL30.GL_R16UI, GL30.GL_RED_INTEGER, GL11.GL_UNSIGNED_SHORT, 8, 60, 0x0201),
            new Part("three words", GL30.GL_RGB32F, GL11.GL_RGB, GL11.GL_FLOAT, 12, 120, 1, 2, 3),
            new Part("three words, more than 1 MiB of them", GL30.GL_RGB32F, GL11.GL_RGB, GL11.GL_FLOAT, 12, 12 * 100_000, 1, 2, 3),
            new Part("an odd range of bytes", GL30.GL_R8, GL11.GL_RED, UBYTE, 5, 8, 0x7F),
            new Part("a part of one word", GL30.GL_R8, GL11.GL_RED, UBYTE, 4, 2, 0x7F),
            new Part("the whole buffer", GL30.GL_R8, GL11.GL_RED, UBYTE, 0, BYTES, 0))
            .flatMap(part -> Stream.of(false, true).flatMap(dynamic -> Stream.of(false, true).map(used -> Arguments.of(part, dynamic, used))));
    }

    @ParameterizedTest(name = "{0}, dynamic: {1}, used before: {2}")
    @MethodSource("parts")
    void aPartOfABufferIsFilledWithAValue(Part part, boolean dynamic, boolean used) {
        require(Need.GL_43);
        final int bytes = Math.max(BYTES, part.offset + part.size + 4);
        final byte[] expected = Buf.pattern(bytes, 1);
        final int buffer = buf.gen();
        GLSMBuffers.glBindBuffer(BUFFER, buffer);
        GLSMBuffers.glBufferData(BUFFER, Buf.direct(expected), dynamic ? GL15.GL_DYNAMIC_DRAW : GL15.GL_STATIC_DRAW);
        if (used) Buf.copy(buffer, 0, buf.empty(bytes), 0, bytes);
        GLSMBuffers.glBindBuffer(BUFFER, buffer);
        final ByteBuffer element = Buf.elements(part.type, part.value);
        GLSMBuffers.glClearBufferSubData(BUFFER, part.internalFormat, part.offset, part.size, part.format, part.type, element);
        for (int i = 0; i < part.size; i++) expected[part.offset + i] = element.get(i % element.capacity());
        assertArrayEquals(expected, Buf.read(buffer, 0, bytes));
    }

    private record Value(String name, int internalFormat, int format, int type, ByteBuffer value, ByteBuffer element) {
        @Override public String toString() { return name; }
    }

    static Stream<Value> values() {
        final int real = GL11.GL_FLOAT;
        return Stream.of(
            new Value("R8I", GL30.GL_R8I, GL30.GL_RED_INTEGER, GL11.GL_BYTE, elements(GL11.GL_BYTE, -3), elements(GL11.GL_BYTE, -3)),
            new Value("RGBA32F", GL30.GL_RGBA32F, RGBA, real, elements(real, 1, 2, 3, 4), elements(real, 1, 2, 3, 4)));
    }

    static Stream<Value> convertedValues() {
        final int ubyte = GL11.GL_UNSIGNED_BYTE;
        final int ushort = GL11.GL_UNSIGNED_SHORT;
        final int uint = GL11.GL_UNSIGNED_INT;
        final int real = GL11.GL_FLOAT;
        return Stream.of(
            new Value("R8 from float", GL30.GL_R8, GL11.GL_RED, real, elements(real, 1), elements(ubyte, 255)),
            new Value("R8UI from uint", GL30.GL_R8UI, GL30.GL_RED_INTEGER, uint, elements(uint, 200), elements(ubyte, 200)),
            new Value("R16F from float", GL30.GL_R16F, GL11.GL_RED, real, elements(real, 0.5), elements(ushort, 0x3800)),
            new Value("R16I from int", GL30.GL_R16I, GL30.GL_RED_INTEGER, GL11.GL_INT, elements(uint, -2), elements(ushort, -2)),
            new Value("R32F from ubyte", GL30.GL_R32F, GL11.GL_RED, ubyte, elements(ubyte, 255), elements(real, 1)),
            new Value("RG16F from float", GL30.GL_RG16F, GL30.GL_RG, real, elements(real, 1, -2), elements(ushort, 0x3C00, 0xC000)),
            new Value("RGBA8 from BGRA", RGBA8, GL12.GL_BGRA, ubyte, elements(ubyte, 1, 2, 3, 4), elements(ubyte, 3, 2, 1, 4)),
            new Value("RGBA8 from RED", RGBA8, GL11.GL_RED, ubyte, elements(ubyte, 9), elements(ubyte, 9, 0, 0, 255)),
            new Value("RG32UI from RED_INTEGER", GL30.GL_RG32UI, GL30.GL_RED_INTEGER, uint, elements(uint, 5), elements(uint, 5, 0)),
            new Value("RGBA16 from ubyte", GL11.GL_RGBA16, RGBA, ubyte, elements(ubyte, 0, 255, 128, 1), elements(ushort, 0, 0xFFFF, 0x8080, 0x0101)),
            new Value("RGBA32UI from ushort", GL30.GL_RGBA32UI, GL30.GL_RGBA_INTEGER, ushort, elements(ushort, 1, 2, 3, 4), elements(uint, 1, 2, 3, 4)));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("values")
    void aBufferIsFilledWithElements(Value v) {
        require(Need.GL_43);
        final int buffer = buf.bound(BUFFER, new int[24]);
        final ByteBuffer behind = BufferUtils.createByteBuffer(v.value.capacity() + 4);
        for (int i = 0; i < v.value.capacity(); i++) behind.put(4 + i, v.value.get(i));
        behind.position(4);
        GLSMBuffers.glClearBufferData(BUFFER, v.internalFormat, v.format, v.type, behind);
        final byte[] expected = new byte[96];
        for (int i = 0; i < 96; i++) expected[i] = v.element.get(i % v.element.capacity());
        assertArrayEquals(expected, Buf.read(buffer, 0, 96));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("convertedValues")
    void theValueIsConvertedToTheElement(Value value) {
        aBufferIsFilledWithElements(value);
    }

    @ParameterizedTest(name = "through RenderSystem: {0}")
    @ValueSource(booleans = {false, true})
    void aBufferIsFilledWithZeros(boolean renderSystem) {
        require(Need.GL_43);
        final int buffer = buf.filled(Buf.direct(Buf.pattern(BYTES, 1)));
        final int target = GL43.GL_SHADER_STORAGE_BUFFER;
        GLSMBuffers.glBindBuffer(target, buffer);
        if (renderSystem) RenderSystem.clearBufferSubData(target, GL30.GL_R8, 0, BYTES, GL11.GL_RED, GL11.GL_BYTE, new int[] {0});
        else GLSMBuffers.glClearBufferData(target, GL30.GL_R8, GL11.GL_RED, GL11.GL_BYTE, null);
        assertArrayEquals(new byte[BYTES], Buf.read(buffer, 0, BYTES));
    }
}
