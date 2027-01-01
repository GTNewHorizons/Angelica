package com.gtnewhorizons.angelica.glsm.suite;

import com.gtnewhorizons.angelica.glsm.DepthEcho;
import com.gtnewhorizons.angelica.glsm.GLSMAttribStack;
import com.gtnewhorizons.angelica.glsm.GLSMBlend;
import com.gtnewhorizons.angelica.glsm.GLSMBuffers;
import com.gtnewhorizons.angelica.glsm.GLSMDepthStencilAlpha;
import com.gtnewhorizons.angelica.glsm.GLSMDraws;
import com.gtnewhorizons.angelica.glsm.GLSMEnable;
import com.gtnewhorizons.angelica.glsm.GLSMFramebuffer;
import com.gtnewhorizons.angelica.glsm.GLSMMatrices;
import com.gtnewhorizons.angelica.glsm.GLSMPrograms;
import com.gtnewhorizons.angelica.glsm.GLSMQueries;
import com.gtnewhorizons.angelica.glsm.GLSMRasterizer;
import com.gtnewhorizons.angelica.glsm.GLSMTextures;
import com.gtnewhorizons.angelica.glsm.GLSMVertexInput;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL13;
import org.lwjgl.opengl.GL14;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL21;
import org.lwjgl.opengl.GL30;
import org.lwjgl.opengl.GL31;
import org.lwjgl.opengl.GL32;
import org.lwjgl.opengl.GL40;
import org.lwjgl.opengl.GL43;
import org.lwjgl.opengl.GL45;

import java.nio.ByteBuffer;
import java.util.Arrays;
import java.util.function.Consumer;
import java.util.function.IntPredicate;
import java.util.stream.IntStream;
import java.util.stream.Stream;

import static com.gtnewhorizons.angelica.glsm.suite.Draw.TARGET_SIZE;
import static com.gtnewhorizons.angelica.glsm.suite.Draw.WHITE_FS;
import static com.gtnewhorizons.angelica.glsm.suite.Draw.fixedQuad;
import static com.gtnewhorizons.angelica.glsm.suite.Tex.BLUE;
import static com.gtnewhorizons.angelica.glsm.suite.Tex.C0;
import static com.gtnewhorizons.angelica.glsm.suite.Tex.GREEN;
import static com.gtnewhorizons.angelica.glsm.suite.Tex.RED;
import static com.gtnewhorizons.angelica.glsm.suite.Tex.WHITE;
import static com.gtnewhorizons.angelica.glsm.suite.Tex.hex;
import static com.gtnewhorizons.angelica.glsm.suite.Tex.rgba;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

public abstract class StateSuite extends GlSuite {

    private static final int BLACK = rgba(0, 0, 0, 255);
    private static final int MID = TARGET_SIZE / 2;
    private static final int FBO = GL30.GL_FRAMEBUFFER;
    private static final int COLOR = GL11.GL_COLOR_BUFFER_BIT;
    private static final int DEPTH = GL11.GL_DEPTH_BUFFER_BIT;

    private Draw.Target target;

    @BeforeEach
    void setUp() {
        target = draw.target();
        Tex.clear(BLACK);
        GLSMFramebuffer.glClear(DEPTH);
    }

    private static void depthTest(int func) {
        GLSMEnable.glEnable(GL11.GL_DEPTH_TEST);
        GLSMDepthStencilAlpha.glDepthFunc(func);
    }

    private static void blend(int source, int destination) {
        GLSMEnable.glEnable(GL11.GL_BLEND);
        GLSMBlend.glBlendFunc(source, destination);
    }

    private static void full(float z, int color) {
        fixedQuad(-1f, -1f, 1f, 1f, z, color);
    }

    private static int at(int[] texels, int x, int y) {
        return texels[y * TARGET_SIZE + x];
    }

    private void assertAt(int x, int y, int expected, String what) {
        assertEquals(hex(expected), hex(at(target.read(), x, y)), what);
    }

    private void assertCenter(int expected, String what) {
        assertAt(MID, MID, expected, what);
    }

    private static float depthAt(int x, int y) {
        return Tex.readDepth(x, y, 1, 1)[0];
    }

    private static float center(int pixel) {
        return (pixel + 0.5f) * 2f / TARGET_SIZE - 1f;
    }

    private static final int GRAY = rgba(204, 204, 204, 255);

    private static Arguments blending(String name, float alpha, int first, int second, Runnable gl) {
        return Arguments.of(name, alpha, first, second, gl);
    }

    static Stream<Arguments> blending() {
        final Runnable function = () -> GLSMBlend.tryBlendFuncSeparate(GL11.GL_SRC_ALPHA, GL11.GL_ONE_MINUS_SRC_ALPHA, GL11.GL_ONE, GL11.GL_ONE_MINUS_SRC_ALPHA);
        return Stream.of(
            blending("equation and mask of one buffer", 0f, GRAY, rgba(153, 102, 102, 255), () -> {
                blend(GL11.GL_ONE, GL11.GL_ONE);
                GLSMBlend.glBlendEquationi(1, GL14.GL_FUNC_REVERSE_SUBTRACT);
                GLSMBlend.glColorMaski(1, false, true, true, true);
            }),
            blending("one buffer on, with its own factors", 0.4f, rgba(51, 51, 51, 102), rgba(61, 61, 61, 153), () -> {
                GLSMBlend.glBlendFunc(GL11.GL_ONE, GL11.GL_ONE);
                GLSMBlend.glBlendFuncSeparatei(1, GL11.GL_ZERO, GL11.GL_SRC_ALPHA, GL11.GL_ZERO, GL11.GL_ONE_MINUS_SRC_ALPHA);
                GLSMEnable.glEnablei(GL11.GL_BLEND, 1);
            }),
            blending("both on, each with its factors", 0.4f, GRAY, rgba(61, 61, 61, 102), () -> {
                GLSMEnable.glEnable(GL11.GL_BLEND);
                GLSMBlend.glBlendFunci(0, GL11.GL_ONE, GL11.GL_ONE);
                GLSMBlend.glBlendFunci(1, GL11.GL_ZERO, GL11.GL_SRC_ALPHA);
            }),
            blending("an equation for the color and one for alpha", 0.4f, rgba(102, 102, 102, 102), rgba(102, 102, 102, 102), () -> {
                blend(GL11.GL_ONE, GL11.GL_ONE);
                GLSMBlend.glBlendEquationSeparate(GL14.GL_FUNC_REVERSE_SUBTRACT, GL14.GL_MIN);
            }),
            blending("blend color", 0.4f, rgba(51, 0, 34, 34), rgba(17, 17, 17, 34), () -> {
                GLSMEnable.glEnable(GL11.GL_BLEND);
                GLSMBlend.glBlendColor(1f, 0f, 2f / 3f, 1f / 3f);
                GLSMBlend.glBlendFunci(0, GL11.GL_CONSTANT_COLOR, GL11.GL_ZERO);
                GLSMBlend.glBlendFunci(1, GL11.GL_CONSTANT_ALPHA, GL11.GL_ZERO);
            }),
            blending("the same function again after one buffer had its own", 0.4f, rgba(112, 112, 112, 255), rgba(112, 112, 112, 255), () -> {
                GLSMEnable.glEnable(GL11.GL_BLEND);
                function.run();
                GLSMBlend.glBlendFuncSeparatei(1, GL11.GL_ONE, GL11.GL_ONE, GL11.GL_ONE, GL11.GL_ONE);
                function.run();
            }),
            blending("equation and mask of one buffer after a push and a pop", 0.4f, GRAY, rgba(0, 153, 0, 255), () -> {
                blend(GL11.GL_ONE, GL11.GL_ONE);
                GLSMBlend.glBlendEquationSeparatei(1, GL14.GL_FUNC_SUBTRACT, GL14.GL_MAX);
                GLSMBlend.glColorMaski(1, true, false, true, false);
                GLSMAttribStack.glPushAttrib(COLOR);
                GLSMBlend.glBlendEquationSeparatei(1, GL14.GL_FUNC_ADD, GL14.GL_FUNC_ADD);
                GLSMBlend.glColorMaski(1, true, true, true, true);
                GLSMAttribStack.glPopAttrib();
            }));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("blending")
    void eachDrawBufferIsBlendedByItsState(String name, float alpha, int first, int second, Runnable gl) {
        final int other = tex.target(GL11.GL_RGBA8, TARGET_SIZE, TARGET_SIZE);
        Tex.attachAll(target.color(), other);
        Tex.clear(0.6f, 0.6f, 0.6f, 1f);
        GLSMPrograms.glUseProgram(programs.link(Draw.POSITION_VS, "uniform float u_alpha;\nlayout(location = 0) out vec4 a;\nlayout(location = 1) out vec4 b;\nvoid main() { a = b = vec4(vec3(0.2), u_alpha); }\n"));
        GLSMPrograms.glUniform1f(Programs.location(GLSMQueries.glGetInteger(GL20.GL_CURRENT_PROGRAM), "u_alpha"), alpha);
        gl.run();
        draw.fill();
        Tex.assertAll(first, target.read(), "first");
        Tex.assertAll(second, Tex.rgbaOf(other, 0, TARGET_SIZE, TARGET_SIZE), "second");
    }

    @Test
    void sourceAlphaBlends() {
        Tex.clear(BLUE);
        blend(GL11.GL_SRC_ALPHA, GL11.GL_ONE_MINUS_SRC_ALPHA);
        full(0f, rgba(255, 0, 0, 128));
        Tex.assertNear(TARGET_SIZE, (x, y) -> rgba(128, 0, 127, 191), target.read(), 1, "half red over blue");
    }

    @ParameterizedTest(name = "blending enabled before: {0}")
    @ValueSource(booleans = {false, true})
    void aBlendColorSetWhileBlendingIsDisabledIsUsedLater(boolean before) {
        GLSMBlend.glBlendFunc(GL11.GL_CONSTANT_COLOR, GL11.GL_ZERO);
        if (before) {
            GLSMEnable.glEnable(GL11.GL_BLEND);
            GLSMBlend.glBlendColor(1f, 0f, 0f, 1f);
            full(0f, WHITE);
        }
        GLSMEnable.glDisable(GL11.GL_BLEND);
        GLSMBlend.glBlendColor(0f, 1f, 0f, 1f);
        full(0f, WHITE);
        GLSMEnable.glEnable(GL11.GL_BLEND);
        full(0f, WHITE);
        assertCenter(GREEN, "blend color");
    }

    /** The first draw after a flush can be the first of a command buffer, and has no color to blend. */
    @Test
    void blendingGoesOnAfterADepthOnlyDraw() {
        final int program = programs.link(Draw.COVER_VS, "out vec4 color;\nvoid main() { color = vec4(1.0, 0.0, 0.0, 0.5); }\n");
        blend(GL11.GL_SRC_ALPHA, GL11.GL_ONE_MINUS_SRC_ALPHA);
        draw.cover(program);
        GLSMDraws.glFlush();
        tex.fbo(FBO);
        Tex.attach(FBO, GL30.GL_DEPTH_ATTACHMENT, tex.depths(GL14.GL_DEPTH_COMPONENT24));
        GLSMFramebuffer.glDrawBuffer(GL11.GL_NONE);
        draw.cover(program);
        target.bind();
        Tex.clear(BLACK);
        draw.cover(program);
        Tex.assertNear(TARGET_SIZE, (x, y) -> rgba(128, 0, 0, 191), target.read(), 1, "half red over black");
    }

    static Stream<Arguments> alphaFactors() {
        return Stream.of(Arguments.of("GL_DST_ALPHA", GL11.GL_DST_ALPHA, rgba(51, 102, 153, 255)), Arguments.of("GL_ONE_MINUS_DST_ALPHA", GL11.GL_ONE_MINUS_DST_ALPHA, BLACK));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("alphaFactors")
    void aTargetWithoutAlphaBlendsAsAlphaOne(String name, int factor, int blended) {
        final int color = tex.target(GL11.GL_RGB8, TARGET_SIZE, TARGET_SIZE);
        tex.fbo(FBO, C0, color);
        Tex.clear(0.5f, 0.5f, 0.5f, 0f);
        blend(factor, GL11.GL_ZERO);
        full(0f, rgba(51, 102, 153, 0));
        assertEquals(hex(blended), hex(at(Tex.readRgba(0, 0, TARGET_SIZE, TARGET_SIZE), 3, 3)));
        GLSMEnable.glDisable(GL11.GL_BLEND);
        GLSMTextures.glBindTexture(GL11.GL_TEXTURE_2D, color);
        assertEquals(1f, draw.fetch(1, "uniform sampler2D tex;", "texelFetch(tex, ivec2(3), 0)")[3], "alpha");
    }

    @ParameterizedTest(name = "{0}, {1}")
    @MethodSource("opaqueWrites")
    void alphaWrittenToAFormatWithoutItIsDropped(String how, String name, int internalFormat) {
        final int level = how.startsWith("drawn into a level") ? 1 : 0;
        final int color = tex.target(internalFormat, 2 * TARGET_SIZE, 2 * TARGET_SIZE);
        GLSMTextures.glBindTexture(GL11.GL_TEXTURE_2D, color);
        Tex.maxLevel(GL11.GL_TEXTURE_2D, level);
        switch (how) {
            case "drawn", "drawn into a level", "drawn into a level after glClearTexImage" -> {
                if (level == 1) GLSMTextures.glTexImage2D(GL11.GL_TEXTURE_2D, 1, internalFormat, TARGET_SIZE, TARGET_SIZE, 0, GL11.GL_RGB, GL11.GL_UNSIGNED_BYTE, (ByteBuffer) null);
                if (how.endsWith("glClearTexImage")) {
                    require(Need.CLEAR_TEXTURE);
                    GLSMTextures.glClearTexImage(color, level, GL11.GL_RGB, GL11.GL_UNSIGNED_BYTE, null);
                }
                tex.fbo(FBO);
                GLSMFramebuffer.glFramebufferTexture2D(FBO, C0, GL11.GL_TEXTURE_2D, color, level);
                full(0f, rgba(51, 102, 153, 64));
            }
            case "drawn after its format changed" -> {
                GLSMTextures.glTexImage2D(GL11.GL_TEXTURE_2D, 0, GL11.GL_RGBA8, TARGET_SIZE, TARGET_SIZE, 0, GL11.GL_RGB, GL11.GL_UNSIGNED_BYTE, (ByteBuffer) null);
                tex.fbo(FBO, C0, color);
                GLSMTextures.glTexImage2D(GL11.GL_TEXTURE_2D, 0, internalFormat, TARGET_SIZE, TARGET_SIZE, 0, GL11.GL_RGB, GL11.GL_UNSIGNED_BYTE, (ByteBuffer) null);
                full(0f, rgba(51, 102, 153, 64));
            }
            case "uploaded" -> Tex.image(GL11.GL_TEXTURE_2D, 0, internalFormat, 1, 1, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, rgba(51, 102, 153, 64));
            default -> {
                tex.reads(tex.filled(GL11.GL_RGBA8, TARGET_SIZE, TARGET_SIZE, Tex.texels(TARGET_SIZE, TARGET_SIZE, (x, y) -> rgba(51, 102, 153, 64))));
                GLSMTextures.glBindTexture(GL11.GL_TEXTURE_2D, color);
                if (how.equals("copied")) {
                    GLSMTextures.glCopyTexImage2D(GL11.GL_TEXTURE_2D, 0, internalFormat, 0, 0, TARGET_SIZE, TARGET_SIZE, 0);
                } else {
                    tex.draws(color);
                    GLSMFramebuffer.glBlitFramebuffer(0, 0, TARGET_SIZE, TARGET_SIZE, 0, 0, TARGET_SIZE, TARGET_SIZE, GL11.GL_COLOR_BUFFER_BIT, GL11.GL_NEAREST);
                }
            }
        }
        GLSMTextures.glBindTexture(GL11.GL_TEXTURE_2D, color);
        assertArrayEquals(new float[] {0.2f, 0.4f, 0.6f, 1f}, draw.fetch(1, "uniform sampler2D tex;", "texelFetch(tex, ivec2(0), " + level + ")"), 0.005f);
    }

    static Stream<Arguments> opaqueWrites() {
        return Stream.of("drawn", "drawn into a level", "drawn into a level after glClearTexImage", "drawn after its format changed", "uploaded", "copied", "blitted")
            .flatMap(how -> Stream.of(Arguments.of(how, "RGB8", GL11.GL_RGB8), Arguments.of(how, "RGB16F", GL30.GL_RGB16F)));
    }

    @Test
    void a32BitFloatTargetIsBlended() {
        tex.fbo(FBO, C0, tex.target(GL30.GL_RGBA32F, TARGET_SIZE, TARGET_SIZE));
        Tex.clear(0.25f, 0f, 0f, 0f);
        blend(GL11.GL_ONE, GL11.GL_ONE);
        full(0f, rgba(51, 0, 0, 0));
        assertEquals(0.45f, Tex.readFloats(3, 3, 1, 1)[0], 1.0e-4f);
    }

    @Test
    void aGapInTheDrawBuffersLeavesTheIntegerSlotUnblended() {
        final int integers = tex.texture(GL30.GL_RGBA8UI, TARGET_SIZE, TARGET_SIZE, GL30.GL_RGBA_INTEGER, GL11.GL_UNSIGNED_BYTE, new int[TARGET_SIZE * TARGET_SIZE]);
        Tex.attach(FBO, C0 + 2, integers);
        GLSMFramebuffer.glDrawBuffers(new int[] {C0, GL11.GL_NONE, C0 + 2});
        GLSMPrograms.glUseProgram(programs.link(Draw.POSITION_VS, "layout(location = 0) out vec4 a;\nlayout(location = 2) out uvec4 b;\nvoid main() { a = vec4(0.2, 0.4, 0.0, 0.0); b = uvec4(51u, 102u, 0u, 0u); }\n"));
        Tex.scissor(0, 0, TARGET_SIZE, TARGET_SIZE);
        blend(GL11.GL_ONE, GL11.GL_ONE);
        draw.fill();
        draw.fill();
        assertCenter(rgba(102, 204, 0, 255), "blended");
        final byte[] read = Tex.level(GL11.GL_TEXTURE_2D, integers, 0, GL30.GL_RGBA_INTEGER, GL11.GL_UNSIGNED_BYTE, TARGET_SIZE * TARGET_SIZE * 4);
        Tex.assertAll(rgba(51, 102, 0, 0), Buf.ints(read), "integers");
    }

    @Test
    void theDepthTestAndMaskDecide() {
        depthTest(GL11.GL_LESS);
        full(0f, GREEN);
        full(0.5f, RED);
        assertCenter(GREEN, "a farther quad fails GL_LESS");
        GLSMDepthStencilAlpha.glDepthMask(false);
        full(-0.5f, BLUE);
        assertCenter(BLUE, "a nearer quad passes with writes off");
        full(-0.2f, RED);
        assertCenter(RED, "the depth is still the first quad's");
    }

    @ParameterizedTest(name = "z {2} in {0} to {1}, clamped: {3}")
    @CsvSource({"0.5, 1, 0, false, 0.75", "0.5, 1, -1, false, 0.5", "0.5, 1, 1, false, 1", "0, 0.5, 0, false, 0.25", "1, 0, -0.5, false, 0.75", "1, 0, 0.5, false, 0.25",
        "0, 1, 1.5, true, 1", "0, 1, -1.5, true, 0", "0, 1, 1.5, false, -1", "0, 1, -1.5, false, -1"})
    void theWindowDepthFollowsRangeAndClamp(double near, double far, float z, boolean clamp, float depth) {
        GLSMDepthStencilAlpha.glClearDepth(0.125);
        GLSMFramebuffer.glClear(DEPTH);
        depthTest(GL11.GL_ALWAYS);
        GLSMDepthStencilAlpha.glDepthRange(near, far);
        if (clamp) GLSMEnable.glEnable(GL32.GL_DEPTH_CLAMP);
        full(z, WHITE);
        assertCenter(depth < 0 ? BLACK : WHITE, "color");
        assertEquals(depth < 0 ? 0.125f : depth, depthAt(MID, MID), 1.0e-3f);
    }

    private static void bothFaces(int color) {
        fixedQuad(-1f, -1f, 0f, 1f, 0f, color);
        GLSMDraws.glBegin(GL11.GL_QUADS);
        Draw.vertex(0, -1, 0, color);
        Draw.vertex(0, 1, 0, color);
        Draw.vertex(1, 1, 0, color);
        Draw.vertex(1, -1, 0, color);
        GLSMDraws.glEnd();
    }

    private static void assertStencil(int left, int right, String what) {
        final int[] stencils = Tex.readStencil(0, 0, TARGET_SIZE, TARGET_SIZE);
        for (int i = 0; i < stencils.length; i++) assertEquals(i % TARGET_SIZE < MID ? left : right, stencils[i], what + " at " + i % TARGET_SIZE);
    }

    private static void stencil(int clear) {
        GLSMDepthStencilAlpha.glClearStencil(clear);
        GLSMFramebuffer.glClear(GL11.GL_STENCIL_BUFFER_BIT);
        GLSMEnable.glEnable(GL11.GL_STENCIL_TEST);
    }

    private static void stencilOp(int op) {
        GLSMDepthStencilAlpha.glStencilOp(op, op, op);
    }

    private static Arguments backFace(String call, Runnable gl) {
        return Arguments.of(call, gl);
    }

    static Stream<Arguments> backFaces() {
        return Stream.of(
            backFace("glStencilMask", () -> GLSMDepthStencilAlpha.glStencilMaskSeparate(GL11.GL_BACK, 0)),
            backFace("glStencilFunc", () -> GLSMDepthStencilAlpha.glStencilFuncSeparate(GL11.GL_BACK, GL11.GL_NEVER, 1, 0xFF)),
            backFace("glStencilOp", () -> GLSMDepthStencilAlpha.glStencilOpSeparate(GL11.GL_BACK, GL11.GL_KEEP, GL11.GL_KEEP, GL11.GL_KEEP)));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("backFaces")
    void theStencilCallsWithoutAFaceSetBothFaces(String call, Runnable changeTheBackFace) {
        stencil(5);
        for (int i = 0; i < 2; i++) {
            if (i == 1) changeTheBackFace.run();
            GLSMDepthStencilAlpha.glStencilMask(0xFF);
            GLSMDepthStencilAlpha.glStencilFunc(GL11.GL_ALWAYS, 9, 0xFF);
            stencilOp(GL11.GL_REPLACE);
        }
        bothFaces(WHITE);
        assertStencil(9, 9, call);
    }

    @Test
    void eachOutcomeOfTheTestsHasItsStencilOperation() {
        stencil(5);
        Tex.scissor(0, 0, TARGET_SIZE, 8);
        stencil(1);
        Tex.scissor(0, 8, TARGET_SIZE, 8);
        GLSMDepthStencilAlpha.glClearDepth(0.25);
        GLSMFramebuffer.glClear(DEPTH);
        Tex.noScissor();
        depthTest(GL11.GL_LESS);
        GLSMDepthStencilAlpha.glStencilFunc(GL11.GL_EQUAL, 5, 0xFF);
        GLSMDepthStencilAlpha.glStencilOpSeparate(GL11.GL_FRONT, GL11.GL_INCR, GL11.GL_DECR, GL11.GL_ZERO);
        GLSMDepthStencilAlpha.glStencilOpSeparate(GL11.GL_BACK, GL11.GL_ZERO, GL11.GL_INCR, GL11.GL_DECR);
        bothFaces(WHITE);
        final int[][] stencils = {{2, 4, 0}, {0, 6, 4}};
        Tex.assertTexels(TARGET_SIZE, (x, y) -> stencils[x < MID ? 0 : 1][Math.min(y / 8, 2)], Tex.readStencil(0, 0, TARGET_SIZE, TARGET_SIZE), "rows that fail the stencil test, fail the depth test and pass");
        Tex.assertTexels(TARGET_SIZE, (x, y) -> y < 16 ? BLACK : WHITE, target.read(), "color");
    }

    @Test
    void eachFaceKeepsItsOwnStencilState() {
        stencil(5);
        GLSMDepthStencilAlpha.glStencilOpSeparate(GL11.GL_FRONT, GL11.GL_KEEP, GL11.GL_KEEP, GL14.GL_INCR_WRAP);
        GLSMDepthStencilAlpha.glStencilOpSeparate(GL11.GL_BACK, GL11.GL_KEEP, GL11.GL_KEEP, GL14.GL_DECR_WRAP);
        bothFaces(WHITE);
        assertStencil(6, 4, "operations");
        GLSMDepthStencilAlpha.glStencilFuncSeparate(GL11.GL_FRONT, GL11.GL_ALWAYS, 9, 0xFF);
        GLSMDepthStencilAlpha.glStencilFuncSeparate(GL11.GL_BACK, GL11.GL_ALWAYS, 1, 0xFF);
        stencilOp(GL11.GL_REPLACE);
        GLSMDepthStencilAlpha.glStencilMaskSeparate(GL11.GL_BACK, 0);
        bothFaces(WHITE);
        assertStencil(9, 4, "references and write masks");
        GLSMDepthStencilAlpha.glStencilMaskSeparate(GL11.GL_BACK, 0xFF);
        bothFaces(WHITE);
        assertStencil(9, 1, "the back face writes its own reference");
        stencilOp(GL11.GL_KEEP);
        GLSMDepthStencilAlpha.glStencilFuncSeparate(GL11.GL_FRONT, GL11.GL_EQUAL, 9, 0xFF);
        GLSMDepthStencilAlpha.glStencilFuncSeparate(GL11.GL_BACK, GL11.GL_EQUAL, 0x11, 0x0F);
        bothFaces(GREEN);
        GLSMDepthStencilAlpha.glStencilFuncSeparate(GL11.GL_FRONT, GL11.GL_EQUAL, 4, 0xFF);
        GLSMDepthStencilAlpha.glStencilFuncSeparate(GL11.GL_BACK, GL11.GL_EQUAL, 9, 0xFF);
        bothFaces(RED);
        Tex.assertAll(GREEN, target.read(), "each face passed its own test");
    }

    @ParameterizedTest(name = "{0}")
    @ValueSource(ints = {0x7F, 0x80, 0xC3})
    void aStencilReferenceKeepsItsBits(int reference) {
        stencil(0);
        GLSMDepthStencilAlpha.glStencilFunc(GL11.GL_ALWAYS, reference, 0xFF);
        stencilOp(GL11.GL_REPLACE);
        bothFaces(WHITE);
        assertStencil(reference, reference, "reference");
    }

    private static Arguments window(String name, Consumer<int[]> gl, WindowPredicate red) {
        return Arguments.of(name, gl, red);
    }

    private interface WindowPredicate {
        boolean test(int x, int y, int width, int height);
    }

    static Stream<Arguments> windows() {
        return Stream.of(
            window("a viewport", w -> {
                GLSMRasterizer.glViewport(0, 0, w[0] / 2, w[1] / 4);
                full(0f, RED);
            }, (x, y, w, h) -> x < w / 2 && y < h / 4),
            window("a scissored draw", w -> {
                Tex.scissor(0, 0, w[0], w[1] / 4);
                full(0f, RED);
            }, (x, y, w, h) -> y < h / 4),
            window("a scissored clear", w -> {
                Tex.scissor(0, 0, w[0], w[1] / 4);
                Tex.clear(RED);
            }, (x, y, w, h) -> y < h / 4),
            window("a scissor larger than the window", w -> {
                Tex.scissor(0, 0, w[0] + 16, w[1] + 16);
                full(0f, RED);
            }, (x, y, w, h) -> true),
            window("a scissor beyond the right edge", w -> {
                Tex.scissor(w[0] - 8, 0, 32, w[1]);
                full(0f, RED);
            }, (x, y, w, h) -> x >= w - 8));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("windows")
    void theWindowStartsInItsLowerLeftCorner(String name, Consumer<int[]> gl, WindowPredicate red) {
        final int[] window = backend().window();
        GLSMFramebuffer.glBindFramebuffer(FBO, 0);
        GLSMRasterizer.glViewport(0, 0, window[0], window[1]);
        Tex.clear(BLUE);
        gl.accept(window);
        final int[] texels = Tex.readRgba(0, 0, window[0], window[1]);
        for (int i = 0; i < texels.length; i++) texels[i] &= 0xFFFFFF;
        Tex.assertTexels(window[0], (x, y) -> (red.test(x, y, window[0], window[1]) ? RED : BLUE) & 0xFFFFFF, texels, name);
    }

    @Test
    void theScissorLimitsTheDraw() {
        Tex.scissor(4, 8, 10, 6);
        full(0f, RED);
        Tex.assertTexels(TARGET_SIZE, (x, y) -> x >= 4 && x < 14 && y >= 8 && y < 14 ? RED : BLACK, target.read(), "box");
    }

    @Test
    void theFragmentCoordinateStartsInTheLowerLeft() {
        draw.cover(programs.link(Draw.COVER_VS, "out vec4 color;\nvoid main() { color = vec4(gl_FragCoord.xy / 32.0, dFdx(gl_FragCoord.x) > 0.0 ? 1.0 : 0.0, dFdy(gl_FragCoord.y) > 0.0 ? 1.0 : 0.0); }\n"));
        Tex.assertNear(TARGET_SIZE, (x, y) -> rgba(Math.round((x + 0.5f) * 255 / 32), Math.round((y + 0.5f) * 255 / 32), 255, 255), target.read(), 1, "gl_FragCoord");
    }

    static Stream<Arguments> culling() {
        return Stream.of(
            Arguments.of("GL_CCW, GL_BACK", GL11.GL_CCW, GL11.GL_BACK, true, false),
            Arguments.of("GL_CCW, GL_FRONT", GL11.GL_CCW, GL11.GL_FRONT, false, true),
            Arguments.of("GL_CW, GL_BACK", GL11.GL_CW, GL11.GL_BACK, false, true),
            Arguments.of("GL_CW, GL_FRONT", GL11.GL_CW, GL11.GL_FRONT, true, false),
            Arguments.of("GL_CCW, GL_FRONT_AND_BACK", GL11.GL_CCW, GL11.GL_FRONT_AND_BACK, false, false));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("culling")
    void cullingFollowsTheFrontFaceAndLeavesLines(String name, int frontFace, int cull, boolean left, boolean right) {
        GLSMEnable.glEnable(GL11.GL_CULL_FACE);
        GLSMRasterizer.glCullFace(cull);
        GLSMRasterizer.glFrontFace(frontFace);
        bothFaces(RED);
        line(-1f, center(MID), 1f, center(MID), 0f, BLUE);
        Tex.assertTexels(TARGET_SIZE, (x, y) -> y == MID ? BLUE : (x < MID ? left : right) ? RED : BLACK, target.read(), "faces");
    }

    private static void line(float x0, float y0, float x1, float y1, float z, int color) {
        GLSMDraws.glBegin(GL11.GL_LINES);
        Draw.vertex(x0, y0, z, color);
        Draw.vertex(x1, y1, z, color);
        GLSMDraws.glEnd();
    }

    private static final int LO = 8;
    private static final int HI = 23;

    private void strip(boolean clockwise) {
        final float lo = center(LO);
        final float hi = center(HI);
        draw.array(2, lo, lo, clockwise ? lo : hi, clockwise ? hi : lo, clockwise ? hi : lo, clockwise ? lo : hi, hi, hi);
        programs.color(WHITE);
        GLSMDraws.glDrawArrays(GL11.GL_TRIANGLE_STRIP, 0, 4);
    }

    private String picture() {
        final int[] texels = target.read();
        final int lit = (int) Arrays.stream(texels).filter(texel -> texel == WHITE).count();
        if (lit == 0) return "NONE";
        if (lit == 4 && at(texels, LO, LO) == WHITE && at(texels, HI, HI) == WHITE) return "POINT";
        // GL 4.6 14.5.1: a line may miss its last texel.
        boolean edges = true;
        for (int i = LO + 1; i < HI; i++) edges &= at(texels, i, LO) == WHITE && at(texels, LO, i) == WHITE;
        if (!edges) return "OTHER with " + lit;
        return at(texels, LO + 3, LO + 3) == WHITE && at(texels, HI - 3, HI - 3) == WHITE ? "FILL" : at(texels, HI - 2, HI) == WHITE && at(texels, HI, HI - 2) == WHITE ? "LINE" : "OTHER with " + lit;
    }

    private static int mode(String name) {
        return name.equals("POINT") ? GL11.GL_POINT : name.equals("LINE") ? GL11.GL_LINE : GL11.GL_FILL;
    }

    static Stream<Arguments> polygonModes() {
        return Stream.of(
            Arguments.of("FILL", "nothing", 0, "FILL"), Arguments.of("LINE", "nothing", 0, "LINE"),
            Arguments.of("POINT", "nothing", 0, "POINT"), Arguments.of("LINE", "both faces", GL11.GL_FRONT_AND_BACK, "NONE"),
            Arguments.of("LINE", "the front", GL11.GL_FRONT, "NONE"), Arguments.of("POINT", "the back", GL11.GL_BACK, "POINT"));
    }

    @ParameterizedTest(name = "{0}, {1} culled")
    @MethodSource("polygonModes")
    void polygonsAreDrawnInTheirMode(String mode, String faces, int culled, String expected) {
        GLSMRasterizer.glPolygonMode(GL11.GL_FRONT_AND_BACK, mode(mode));
        if (culled != 0) {
            GLSMEnable.glEnable(GL11.GL_CULL_FACE);
            GLSMRasterizer.glCullFace(culled);
        }
        strip(false);
        assertEquals(expected, picture());
    }

    @ParameterizedTest(name = "{0}, the culled face {1}, clockwise: {2}")
    @CsvSource({"LINE, POINT, false", "FILL, LINE, false", "POINT, LINE, false", "LINE, POINT, true", "FILL, LINE, true", "POINT, LINE, true"})
    void theModeOfTheCulledFaceDoesNotCount(String mode, String other, boolean clockwise) {
        final int drawn = clockwise ? GL11.GL_BACK : GL11.GL_FRONT;
        final int culled = clockwise ? GL11.GL_FRONT : GL11.GL_BACK;
        GLSMRasterizer.glPolygonMode(drawn, mode(mode));
        GLSMRasterizer.glPolygonMode(culled, mode(other));
        GLSMEnable.glEnable(GL11.GL_CULL_FACE);
        GLSMRasterizer.glCullFace(culled);
        strip(clockwise);
        assertEquals(mode, picture());
    }

    private record Offset(String name, int mode, int cap, float factor, float units, float clamp, float z, boolean passes) {
        @Override public String toString() { return name; }
    }

    static Stream<Offset> offsets() {
        final int fills = GL11.GL_POLYGON_OFFSET_FILL;
        final int lines = GL11.GL_POLYGON_OFFSET_LINE;
        final int points = GL11.GL_POLYGON_OFFSET_POINT;
        return Stream.of(
            new Offset("factor and units", GL11.GL_FILL, fills, -1, -1, 0, 0, true),
            new Offset("switched off", GL11.GL_FILL, 0, -1, -1, 0, 0, false),
            new Offset("nothing", GL11.GL_FILL, fills, 0, 0, 0, 0, false),
            new Offset("away from the viewer", GL11.GL_FILL, fills, 0, 4, 0, 0, false),
            new Offset("lines", GL11.GL_LINE, lines, -1, -1, 0, 0, true),
            new Offset("lines with the switch of fills", GL11.GL_LINE, fills, -1, -1, 0, 0, false),
            new Offset("points", GL11.GL_POINT, points, -1, -1, 0, 0, true),
            new Offset("points with the switch of lines", GL11.GL_POINT, lines, -1, -1, 0, 0, false),
            new Offset("fills with the switch of points", GL11.GL_FILL, points, -1, -1, 0, 0, false),
            new Offset("a bias of 0.1", GL11.GL_FILL, fills, 0, -2.0e6f, 0, 0.1f, true),
            new Offset("a bias of 0.1 clamped to 0.001", GL11.GL_FILL, fills, 0, -2.0e6f, -0.001f, 0.1f, false));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("offsets")
    void aPolygonOffsetDecidesBetweenQuads(Offset o) {
        depthTest(GL11.GL_LESS);
        GLSMRasterizer.glPolygonMode(GL11.GL_FRONT_AND_BACK, o.mode);
        fixedQuad(-0.5f, -0.5f, 0.5f, 0.5f, 0f, RED);
        if (o.cap != 0) GLSMEnable.glEnable(o.cap);
        GLSMRasterizer.glPolygonOffsetClamp(o.factor, o.units, o.clamp);
        fixedQuad(-0.5f, -0.5f, 0.5f, 0.5f, o.z, GREEN);
        assertArrayEquals(new int[] {o.passes ? GREEN : RED}, Arrays.stream(target.read()).filter(texel -> texel != BLACK).distinct().toArray());
    }

    @ParameterizedTest(name = "{0}")
    @CsvSource({"-1, true", "0, false"})
    void theOffsetFactorScalesTheSlope(float factor, boolean passes) {
        depthTest(GL11.GL_LESS);
        for (int color : new int[] {RED, GREEN}) {
            GLSMDraws.glBegin(GL11.GL_QUADS);
            for (int i = 0; i < 4; i++) Draw.vertex(i == 1 || i == 2 ? 1 : -1, i < 2 ? -1 : 1, i == 1 || i == 2 ? 0.5f : -0.5f, color);
            GLSMDraws.glEnd();
            GLSMEnable.glEnable(GL11.GL_POLYGON_OFFSET_FILL);
            GLSMRasterizer.glPolygonOffset(factor, 0f);
        }
        assertCenter(passes ? GREEN : RED, "slope");
    }

    private void point(int mode, int count) {
        final float at = center(MID);
        draw.array(2, at, at, at, at, at, at);
        GLSMDraws.glDrawArrays(mode, 0, count);
    }

    private void assertPoint(int size) {
        Tex.assertTexels(TARGET_SIZE, (x, y) -> Math.abs(x - MID) <= size / 2 && Math.abs(y - MID) <= size / 2 ? WHITE : BLACK, target.read(), "a point of size " + size);
    }

    private static final String SIZED = "gl_PointSize = 7.0; ";
    private static final String SIZED_VS = Draw.POSITION_VS.replace("{", "{ " + SIZED);

    @ParameterizedTest(name = "{0}")
    @CsvSource({"the state's, false, 0, 100, 5", "the program's, true, 0, 100, 7", "the minimum, false, 9, 100, 9", "the maximum, false, 0, 3, 3"})
    void aPointHasTheSizeOfTheStateOrTheProgram(String name, boolean program, float min, float max, int size) {
        GLSMPrograms.glUseProgram(programs.link(SIZED_VS, WHITE_FS));
        GLSMAttribStack.glPushAttrib(GL11.GL_POINT_BIT);
        GLSMRasterizer.glPointParameterf(GL14.GL_POINT_SIZE_MIN, min);
        GLSMRasterizer.glPointParameterf(GL14.GL_POINT_SIZE_MAX, max);
        GLSMRasterizer.glPointSize(5f);
        if (program) GLSMEnable.glEnable(GL32.GL_PROGRAM_POINT_SIZE);
        point(GL11.GL_POINTS, 1);
        GLSMAttribStack.glPopAttrib();
        assertPoint(size);
    }

    @Test
    void aFixedFunctionPointHasTheSizeOfTheState() {
        GLSMRasterizer.glPointSize(5f);
        GLSMDraws.glBegin(GL11.GL_POINTS);
        Draw.vertex(center(MID), center(MID), 0f, WHITE);
        GLSMDraws.glEnd();
        assertPoint(5);
    }

    @Test
    void aClipDistanceThatIsOffLeavesThePoint() {
        require(Need.CLIP_DISTANCES);
        GLSMPrograms.glUseProgram(programs.link("out float gl_ClipDistance[1];\n" + Draw.POSITION_VS.replace("{", "{ gl_ClipDistance[0] = -1.0; "), WHITE_FS));
        GLSMRasterizer.glPointSize(5f);
        point(GL11.GL_POINTS, 1);
        assertPoint(5);
    }

    @ParameterizedTest(name = "{0}, with a size of its own: {1}")
    @CsvSource({"evaluation, false", "evaluation, true", "geometry, false", "geometry, true"})
    void aPointOfTheLastStageHasItsSize(String stage, boolean own) {
        final boolean geometry = stage.equals("geometry");
        require(geometry ? Need.GEOMETRY : Need.TESSELLATED_POINTS);
        final String size = own ? SIZED : "";
        final String source = geometry
            ? "layout(points) in;\nlayout(points, max_vertices = 1) out;\nvoid main() { gl_Position = gl_in[0].gl_Position; " + size + "EmitVertex(); }\n"
            : "layout(triangles, point_mode) in;\nvoid main() { gl_Position = gl_in[0].gl_Position; " + size + "}\n";
        final String vertex = SIZED_VS.replace("7.0", "3.0");
        GLSMPrograms.glUseProgram(geometry ? programs.link(vertex, source, WHITE_FS) : programs.link(vertex, null, source, null, WHITE_FS));
        GLSMRasterizer.glPointSize(5f);
        if (own) GLSMEnable.glEnable(GL32.GL_PROGRAM_POINT_SIZE);
        point(geometry ? GL11.GL_POINTS : GL40.GL_PATCHES, geometry ? 1 : 3);
        assertPoint(own ? 7 : 5);
    }

    @ParameterizedTest(name = "lower left: {0}")
    @ValueSource(booleans = {false, true})
    void thePointCoordinateStartsAtItsOrigin(boolean lower) {
        GLSMPrograms.glUseProgram(programs.link(Draw.POSITION_VS, "out vec4 color;\nvoid main() { color = vec4(gl_PointCoord, 0.0, 1.0); }\n"));
        GLSMRasterizer.glPointParameteri(GL20.GL_POINT_SPRITE_COORD_ORIGIN, lower ? GL20.GL_LOWER_LEFT : GL20.GL_UPPER_LEFT);
        GLSMRasterizer.glPointSize(5f);
        point(GL11.GL_POINTS, 1);
        final int[] texels = target.read();
        GLSMRasterizer.glPointParameteri(GL20.GL_POINT_SPRITE_COORD_ORIGIN, GL20.GL_UPPER_LEFT);
        Tex.assertNear(5, (x, y) -> rgba(51 * x + 25, 51 * (lower ? y : 4 - y) + 25, 0, 255), Tex.texels(5, 5, (x, y) -> at(texels, MID - 2 + x, MID - 2 + y)), 2, "gl_PointCoord");
    }

    @ParameterizedTest(name = "from a buffer: {0}")
    @ValueSource(booleans = {false, true})
    void wideLinesKeepTheirWidthInBothDirectionsWhileCulling(boolean buffer) {
        depthTest(GL11.GL_ALWAYS);
        GLSMEnable.glEnable(GL11.GL_CULL_FACE);
        GLSMRasterizer.glLineWidth(5f);
        if (buffer) {
            draw.array(3, -0.75f, center(8), 0.5f, 0.75f, center(8), 0.5f, 0.75f, center(20), 0.5f, -0.75f, center(20), 0.5f);
            GLSMDraws.glDrawArrays(GL11.GL_LINES, 0, 2);
            GLSMDraws.glDrawArrays(GL11.GL_LINES, 2, 2);
        } else {
            line(-0.75f, center(8), 0.75f, center(8), 0.5f, WHITE);
            line(0.75f, center(20), -0.75f, center(20), 0.5f, WHITE);
        }
        assertTrue(GLSMEnable.glIsEnabled(GL11.GL_CULL_FACE), "the cull state survives");
        final int[] texels = target.read();
        // GL 4.6 14.5.1 allows the ends one pixel either way.
        for (int i = 0; i < texels.length; i++) {
            final int x = i % TARGET_SIZE;
            final int y = i / TARGET_SIZE;
            if (Math.abs(x - 4) <= 1 || Math.abs(x - 28) <= 1) continue;
            assertEquals(hex(x > 4 && x < 28 && (Math.abs(y - 8) <= 2 || Math.abs(y - 20) <= 2) ? WHITE : BLACK), hex(texels[i]), "(" + x + ", " + y + ")");
        }
        assertEquals(0.75f, depthAt(MID, 8), 1.0e-3f);
    }

    private int lit(int x) {
        final int[] texels = target.read();
        return (int) IntStream.range(0, TARGET_SIZE).filter(y -> at(texels, x, y) == WHITE).count();
    }

    @Test
    void aWideLineCoversItsFirstPixelButNotItsLast() {
        GLSMRasterizer.glLineWidth(2f);
        line(center(24), center(8), center(6), center(8), 0f, WHITE);
        assertArrayEquals(new int[] {2, 2, 0, 0}, new int[] {lit(24), lit(7), lit(6), lit(25)});
    }

    @ParameterizedTest(name = "{0}")
    @CsvSource({"ending behind the camera, -0.9875, -2, 0.8, 2, 8", "starting behind the camera, 0.8, 2, -0.9875, -2, 8", "behind the camera, -1, 2, 0.8, 2, 0"})
    void aWideLineIsClippedAtTheNearPlane(String name, float y0, float z0, float y1, float z1, int rows) {
        GLSMMatrices.glMatrixMode(GL11.GL_PROJECTION);
        GLSMMatrices.glFrustum(-0.05, 0.05, -0.05, 0.05, 0.05, 100.0);
        GLSMMatrices.glMatrixMode(GL11.GL_MODELVIEW);
        GLSMRasterizer.glLineWidth(3f);
        GLSMDraws.glBegin(GL11.GL_LINES);
        Draw.vertex(0f, y0, z0, WHITE);
        Draw.vertex(0f, y1, z1, WHITE);
        GLSMDraws.glEnd();
        final int[] texels = target.read();
        int drawn = 0;
        for (int y = 0; y < TARGET_SIZE; y++) {
            final int row = y;
            final long lit = IntStream.range(0, TARGET_SIZE).filter(x -> at(texels, x, row) == WHITE).count();
            if (lit > 0) drawn++;
            assertTrue(lit <= 4, "row " + y + " is " + lit + " pixels wide");
        }
        assertTrue(rows == 0 ? drawn == 0 : drawn >= rows, drawn + " rows");
    }

    private static Arguments stipple(String name, int width, int factor, int pattern, IntPredicate lit, int... xs) {
        return Arguments.of(name, width, factor, pattern, lit, xs);
    }

    static Stream<Arguments> stipples() {
        return Stream.of(
            stipple("a solid pattern", 1, 1, 0xFFFF, x -> true, 0, 32),
            stipple("an empty pattern", 1, 1, 0, x -> false, 0, 32),
            stipple("every other pixel", 1, 1, 0xAAAA, x -> (x & 1) == 1, 0, 32),
            stipple("a factor of two", 1, 2, 0xAAAA, x -> (x / 2 & 1) == 1, 0, 32),
            stipple("the pattern starts with the line", 1, 1, 0xAAAA, x -> x >= 7 && (x & 1) == 0, 7, 32),
            stipple("each segment of a strip starts it again", 1, 1, 0xAAAA, x -> x < 9 ? (x & 1) == 1 : (x & 1) == 0 && x > 9, 0, 9, 32),
            stipple("one phase across a wide line", 3, 2, 0x0F0F, x -> (x / 8 & 1) == 0, 0, 32),
            stipple("switched off", 1, 0, 0xAAAA, x -> true, 0, 32));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("stipples")
    void aStippledLineCoversThePixelsOfItsPattern(String name, int width, int factor, int pattern, IntPredicate lit, int[] xs) {
        GLSMRasterizer.glLineWidth(width);
        GLSMRasterizer.glLineStipple(Math.max(factor, 1), (short) pattern);
        GLSMEnable.glEnable(GL11.GL_LINE_STIPPLE);
        if (factor == 0) {
            line(-1f, center(MID), 1f, center(MID), 0f, WHITE);
            GLSMEnable.glDisable(GL11.GL_LINE_STIPPLE);
        }
        GLSMDraws.glBegin(GL11.GL_LINE_STRIP);
        for (int x : xs) Draw.vertex(x * 2f / TARGET_SIZE - 1f, center(MID), 0f, WHITE);
        GLSMDraws.glEnd();
        GLSMRasterizer.glLineStipple(1, (short) 0xFFFF);
        Tex.assertTexels(TARGET_SIZE, (x, y) -> Math.abs(y - MID) <= width / 2 && lit.test(x) ? WHITE : BLACK, target.read(), name);
    }

    @Test
    void onlyEnabledClipDistancesClip() {
        require(Need.CLIP_DISTANCES);
        GLSMPrograms.glUseProgram(programs.link("out float gl_ClipDistance[2];\n" + Draw.POSITION_VS.replace("1.0); }", "1.0); gl_ClipDistance[0] = a_pos.x; gl_ClipDistance[1] = a_pos.y; }"), WHITE_FS));
        for (int enabled : new int[] {0, 1, 3, 2, 0}) {
            for (int i = 0; i < 2; i++) {
                if ((enabled >> i & 1) != 0) GLSMEnable.glEnable(GL30.GL_CLIP_DISTANCE0 + i);
                else GLSMEnable.glDisable(GL30.GL_CLIP_DISTANCE0 + i);
            }
            Tex.clear(BLACK);
            draw.fill();
            Tex.assertTexels(TARGET_SIZE, (x, y) -> (enabled & 1) != 0 && x < MID || (enabled & 2) != 0 && y < MID ? BLACK : WHITE, target.read(), "planes " + enabled);
        }
    }

    @ParameterizedTest(name = "upper left: {0}, zero to one: {1}")
    @CsvSource({"false, false", "true, false", "false, true", "true, true"})
    void clipControlMovesTheOriginAndTheDepthRange(boolean upper, boolean zeroToOne) {
        require(Need.GL_45);
        depthTest(GL11.GL_ALWAYS);
        GLSMEnable.glEnable(GL11.GL_CULL_FACE);
        GLSMRasterizer.glClipControl(upper ? GL20.GL_UPPER_LEFT : GL20.GL_LOWER_LEFT, zeroToOne ? GL45.GL_ZERO_TO_ONE : GL45.GL_NEGATIVE_ONE_TO_ONE);
        draw.array(3, -1, 0, 0.5f, 1, 0, 0.5f, -1, 1, 0.5f, 1, 1, 0.5f);
        GLSMPrograms.glUseProgram(programs.link(Draw.POSITION_VS.replace("vec2", "vec3").replace("a_pos, 0.0", "a_pos"), WHITE_FS));
        GLSMDraws.glDrawArrays(GL11.GL_TRIANGLE_STRIP, 0, 4);
        Tex.assertTexels(TARGET_SIZE, (x, y) -> y >= MID != upper ? WHITE : BLACK, target.read(), "a counter-clockwise quad stays a front face");
        assertEquals(zeroToOne ? 0.5f : 0.75f, depthAt(3, upper ? 3 : TARGET_SIZE - 4), 1.0e-3f, "depth");
    }

    @Test
    void theOriginChangesBetweenTwoDraws() {
        require(Need.GL_45);
        programs.color(WHITE);
        draw.quad(0, 0, MID, 8);
        GLSMRasterizer.glClipControl(GL20.GL_UPPER_LEFT, GL45.GL_NEGATIVE_ONE_TO_ONE);
        draw.quad(MID, 0, TARGET_SIZE, 8);
        Tex.assertTexels(TARGET_SIZE, (x, y) -> (x < MID ? y : TARGET_SIZE - 1 - y) < 8 ? WHITE : BLACK, target.read(), "the lowest rows, then the highest");
    }

    private record Samples(String name, boolean multisample, float coverage, boolean inverted, int mask, int alpha, int resolved) {
        @Override public String toString() { return name; }
    }

    static Stream<Samples> samples() {
        return Stream.of(
            new Samples("a mask of two samples", true, 1f, false, 3, 1, 128),
            new Samples("a mask of one sample", true, 1f, false, 1, 1, 64),
            new Samples("an empty mask", true, 1f, false, 0, 1, 0),
            new Samples("nothing dropped", true, 1f, false, 15, 1, 255),
            new Samples("half coverage", true, 0.5f, false, 15, 1, 128),
            new Samples("a quarter of coverage inverted", true, 0.25f, true, 15, 1, 191),
            new Samples("inverted coverage and a mask", true, 0.5f, true, 7, 1, 64),
            new Samples("alpha to coverage", true, 1f, false, 15, 0, 0),
            new Samples("multisampling off", false, 0f, false, 0, 1, 255),
            new Samples("alpha with multisampling off", false, 1f, false, 15, 0, 255));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("samples")
    void samplesAreDropped(Samples s) {
        final int multisampled = tex.fbo(FBO);
        GLSMFramebuffer.glFramebufferRenderbuffer(FBO, C0, GL30.GL_RENDERBUFFER, tex.renderbuffer(GL11.GL_RGBA8, TARGET_SIZE, TARGET_SIZE, 4));
        Tex.clear(0);
        GLSMEnable.glEnable(GL32.GL_SAMPLE_MASK);
        GLSMRasterizer.glSampleMaski(0, s.mask);
        GLSMEnable.glEnable(GL13.GL_SAMPLE_COVERAGE);
        GLSMRasterizer.glSampleCoverage(s.coverage, s.inverted);
        GLSMEnable.glEnable(GL13.GL_SAMPLE_ALPHA_TO_COVERAGE);
        if (!s.multisample) GLSMEnable.glDisable(GL13.GL_MULTISAMPLE);
        full(0f, rgba(255, 255, 255, s.alpha * 255));
        target.bind();
        GLSMFramebuffer.glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER, multisampled);
        GLSMFramebuffer.glBlitFramebuffer(0, 0, TARGET_SIZE, TARGET_SIZE, 0, 0, TARGET_SIZE, TARGET_SIZE, COLOR, GL11.GL_NEAREST);
        assertEquals(s.resolved, at(target.read(), 3, 3) & 0xFF, 1.0);
    }

    @Test
    void aProgramThatChoosesItsViewportTakesTurnsWithOneThatDoesNot() {
        require(Need.VERTEX_LAYER);
        for (int i = 0; i < 2; i++) GLSMRasterizer.glViewportIndexedf(i, i * 8, 0, 8, TARGET_SIZE);
        final int second = programs.link("#version 430 core\n#extension GL_ARB_shader_viewport_layer_array : require\n" + Draw.POSITION_VS.replace("{", "{ gl_ViewportIndex = 1;"),
            "out vec4 color;\nvoid main() { color = vec4(0.0, 1.0, 0.0, 1.0); }\n");
        final int first = programs.color(WHITE);
        draw.quad(0, 0, TARGET_SIZE, MID);
        GLSMPrograms.glUseProgram(second);
        draw.fill();
        GLSMPrograms.glUseProgram(first);
        draw.quad(0, MID, TARGET_SIZE, TARGET_SIZE);
        Tex.assertTexels(TARGET_SIZE, (x, y) -> x < 8 ? WHITE : x < 16 ? GREEN : BLACK, target.read(), "columns");
    }

    @Test
    void sixteenViewportsAreChosenByTheVertexShader() {
        require(Need.VERTEX_LAYER);
        depthTest(GL11.GL_ALWAYS);
        for (int i = 0; i < 16; i++) {
            GLSMRasterizer.glViewportIndexedf(i, i, 0, 1, 1);
            GLSMDepthStencilAlpha.glDepthRangeIndexed(i, i / 32.0, 1.0);
        }
        for (int i : new int[] {5, 9}) {
            GLSMEnable.glEnablei(GL11.GL_SCISSOR_TEST, i);
            GLSMRasterizer.glScissorIndexed(i, 5, 0, 1, 1);
        }
        GLSMPrograms.glUseProgram(programs.link("#version 430 core\n#extension GL_ARB_shader_viewport_layer_array : require\nflat out float v;\n"
            + Draw.COVER_VS.replace("{", "{ gl_ViewportIndex = gl_InstanceID; v = float(gl_InstanceID) / 255.0;"), "flat in float v;\nout vec4 color;\nvoid main() { color = vec4(v, 1.0, 0.0, 1.0); }\n"));
        draw.array();
        GLSMDraws.glDrawArraysInstanced(GL11.GL_TRIANGLES, 0, 3, 16);
        final float[] depths = Tex.readDepth(0, 0, 16, 1);
        Tex.assertTexels(TARGET_SIZE, (x, y) -> y == 0 && x < 16 && x != 9 ? rgba(x, 255, 0, 255) : BLACK, target.read(), "viewports");
        for (int i = 0; i < 16; i++) assertEquals(i == 9 ? 1f : 0.5f + i / 64f, depths[i], 1.0e-3f, "depth of viewport " + i);
    }

    private int depthTexture() {
        final int name = tex.texture(GL30.GL_DEPTH_COMPONENT32F, TARGET_SIZE, TARGET_SIZE, GL11.GL_DEPTH_COMPONENT, GL11.GL_FLOAT);
        GLSMTextures.glBindTexture(GL11.GL_TEXTURE_2D, 0);
        return name;
    }

    private void depthAttachment(int texture) {
        GLSMFramebuffer.glFramebufferRenderbuffer(FBO, GL30.GL_DEPTH_STENCIL_ATTACHMENT, GL30.GL_RENDERBUFFER, 0);
        Tex.attach(FBO, GL30.GL_DEPTH_ATTACHMENT, texture);
        Tex.clear(BLACK);
        GLSMFramebuffer.glClear(DEPTH);
    }

    private static void redBeforeBlue() {
        full(0f, BLUE);
        fixedQuad(-1f, -1f, 0f, 1f, -0.5f, RED);
    }

    @Test
    void anAttachedTextureIsSampledWhereItIsNotWritten() {
        Tex.scissor(0, 0, MID, TARGET_SIZE);
        Tex.clear(RED);
        Tex.scissor(MID, 0, MID, TARGET_SIZE);
        GLSMTextures.glBindTexture(GL11.GL_TEXTURE_2D, target.color());
        draw.cover(programs.link(Draw.COVER_VS, "uniform sampler2D tex;\nout vec4 color;\nvoid main() { color = texelFetch(tex, ivec2(gl_FragCoord.xy) - ivec2(" + MID + ", 0), 0) + vec4(0.0, 1.0, 0.0, 0.0); }\n"));
        Tex.assertTexels(TARGET_SIZE, (x, y) -> x < MID ? RED : RED | GREEN, target.read(), "read from the left half");
    }

    @Test
    void aPeelPassSeesTheDepthOfTheOneBefore() {
        final int front = depthTexture();
        depthAttachment(front);
        depthTest(GL11.GL_LESS);
        redBeforeBlue();
        depthAttachment(depthTexture());
        final int program = programs.link(Draw.POSITION_VS.replace("vec2", "vec3").replace("a_pos, 0.0", "a_pos"), """
            uniform sampler2D u_front;
            uniform vec4 u_color;
            out vec4 color;
            void main() {
                if (gl_FragCoord.z <= texelFetch(u_front, ivec2(gl_FragCoord.xy), 0).r + 1.0e-6) discard;
                color = u_color;
            }
            """);
        GLSMPrograms.glUseProgram(program);
        GLSMTextures.glBindTexture(GL11.GL_TEXTURE_2D, front);
        for (int layer = 0; layer < 2; layer++) {
            Programs.uniform(program, "u_color", layer == 0 ? BLUE : RED);
            final float right = 1 - layer;
            final float z = layer * -0.5f;
            draw.array(3, -1, -1, z, right, -1, z, -1, 1, z, right, 1, z);
            GLSMDraws.glDrawArrays(GL11.GL_TRIANGLE_STRIP, 0, 4);
        }
        Tex.assertTexels(TARGET_SIZE, (x, y) -> x < MID ? BLUE : BLACK, target.read(), "the layer behind the first one");
    }

    @Test
    void aBlendedDrawLeavesItsDepthInTheEchoFramebuffer() {
        final int own = depthTexture();
        final int echoed = depthTexture();
        final int echo = tex.fbo(FBO, GL30.GL_DEPTH_ATTACHMENT, echoed);
        GLSMFramebuffer.glDrawBuffer(GL11.GL_NONE);
        GLSMFramebuffer.glClear(DEPTH);
        target.bind();
        depthAttachment(own);
        depthTest(GL11.GL_LESS);
        GLSMDepthStencilAlpha.glDepthMask(false);
        blend(GL11.GL_SRC_ALPHA, GL11.GL_ONE_MINUS_SRC_ALPHA);
        programs.color(RED);
        DepthEcho.arm(echo, target.fbo());
        draw.fill();
        DepthEcho.disarm();
        assertEquals(target.fbo(), GLSMQueries.glGetInteger(GL30.GL_DRAW_FRAMEBUFFER_BINDING), "binding put back");
        assertCenter(RED, "color");
        assertEquals(1f, depthAt(MID, MID), 1.0e-3f, "own depth");
        assertEquals(0.5f, Buf.floats(Tex.level(GL11.GL_TEXTURE_2D, echoed, 0, GL11.GL_DEPTH_COMPONENT, GL11.GL_FLOAT, TARGET_SIZE * TARGET_SIZE * 4))[MID * TARGET_SIZE + MID], 1.0e-3f, "echoed depth");
    }

    private static final int STEP = 256;

    private static final String HALVES_VS = "void main() { gl_Position = vec4(float(gl_VertexID >> 2) + float(gl_VertexID & 1) - 1.0, float(gl_VertexID >> 1 & 1) * 2.0 - 1.0, 0.0, 1.0); }\n";
    private static final String TEXTURED_FS = "uniform sampler2D tex;\nuniform vec4 u_tint;\nout vec4 color;\nvoid main() { color = vec4(texture(tex, vec2(0.3, 0.5)).r, 0.2, 0.2, 1.0) * u_tint; }\n";
    private static final String BLOCK_FS = "layout(std140) uniform Block { vec4 uniforms; };\nout vec4 color;\nvoid main() { color = vec4(1.0, uniforms.g, 0.2, 1.0); }\n";
    private static final String STORED_FS = "#version 430 core\nlayout(std430, binding = 2) readonly buffer Data { vec4 stored; };\nout vec4 color;\nvoid main() { color = vec4(1.0, 0.2, stored.b, 1.0); }\n";
    private static final String LOADED_FS = "#version 430 core\nlayout(rgba8, binding = 1) readonly uniform image2D image;\nout vec4 color;\nvoid main() { color = vec4(imageLoad(image, ivec2(0)).r, 0.2, 0.2, 1.0); }\n";

    private static final int UNCHANGED = rgba(255, 51, 51, 255);
    private static final int BLACK_TEXEL = rgba(0, 51, 51, 255);
    private static final int FILTERED = rgba(229, 51, 51, 255);
    private static final int TEXEL_OF_UNIT_1 = rgba(153, 51, 51, 255);

    private int program;
    private int texture;
    private int sampler;
    private int otherProgram;
    private int otherFbo;
    private int uniforms;
    private int storage;

    private void use(String fragment) {
        program = programs.link(HALVES_VS, fragment);
        GLSMPrograms.glUseProgram(program);
    }

    private void textured() {
        otherFbo = tex.fbo(FBO, C0, tex.target(GL30.GL_R8, TARGET_SIZE, TARGET_SIZE));
        Tex.clear(BLACK);
        GLSMFramebuffer.glBindFramebuffer(FBO, target.fbo());
        final int one = tex.filled(GL11.GL_RGBA8, 1, 1, rgba(153, 0, 0, 255));
        GLSMTextures.glActiveTexture(GL13.GL_TEXTURE1);
        GLSMTextures.glBindTexture(GL11.GL_TEXTURE_2D, one);
        texture = tex.filled(GL11.GL_RGBA8, 2, 1, RED, BLACK);
        use(TEXTURED_FS.replace("* u_tint;", "* u_tint; color = color.bgra;"));
        otherProgram = program;
        Programs.uniform(program, "u_tint", rgba(255, 0, 255, 255));
        use(TEXTURED_FS);
        Programs.uniform(program, "u_tint", WHITE);
    }

    private void block() {
        use(BLOCK_FS);
        uniforms = uniformBuffer(4, 0.2f, 0.6f);
        uniformBuffer(3, 0.8f);
        GLSMPrograms.glUniformBlockBinding(program, 0, 4);
    }

    private void stored() {
        require(Need.SSBO);
        use(STORED_FS);
        storage = buf.boundAt(GL43.GL_SHADER_STORAGE_BUFFER, 2, values(0.2f, 0.6f));
    }

    private void loaded() {
        require(Need.SSBO);
        use(LOADED_FS);
        GLSMTextures.glBindImageTexture(1, tex.filled(GL11.GL_RGBA8, 1, 1, WHITE), 0, false, 0, GL15.GL_READ_ONLY, GL11.GL_RGBA8);
    }

    private static int[] values(float... values) {
        final int[] out = new int[values.length * STEP / 4];
        for (int i = 0; i < values.length * 4; i++) out[i / 4 * STEP / 4 + i % 4] = Float.floatToRawIntBits(values[i / 4]);
        return out;
    }

    private int uniformBuffer(int point, float... values) {
        final int name = buf.gen();
        GLSMBuffers.glBindBufferBase(GL31.GL_UNIFORM_BUFFER, point, name);
        GLSMBuffers.glBufferData(GL31.GL_UNIFORM_BUFFER, Buf.words(values(values)), GL15.GL_STATIC_DRAW);
        return name;
    }

    private static void respecify(int buffer) {
        GLSMBuffers.glBindBuffer(GL31.GL_COPY_WRITE_BUFFER, buffer);
        GLSMBuffers.glBufferData(GL31.GL_COPY_WRITE_BUFFER, Buf.words(values(0.8f, 0.8f, 0.8f)), GL15.GL_STATIC_DRAW);
    }

    private static void minFilter(int filter) {
        GLSMTextures.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MIN_FILTER, filter);
    }

    private void filterOfTheSampler(int filter) {
        GLSMTextures.glSamplerParameteri(sampler, GL11.GL_TEXTURE_MIN_FILTER, filter);
        GLSMTextures.glSamplerParameteri(sampler, GL11.GL_TEXTURE_MAG_FILTER, filter);
    }

    private void bindSampler(int filter) {
        sampler = GLSMTextures.glGenSamplers();
        filterOfTheSampler(filter);
        GLSMTextures.glBindSampler(0, sampler);
    }

    private record Change(String name, Consumer<StateSuite> scene, int before, int after, int tolerance, Consumer<StateSuite> gl) {
        @Override public String toString() { return name; }
    }

    private static Change change(String name, Consumer<StateSuite> scene, int after, Consumer<StateSuite> gl) {
        return new Change(name, scene, UNCHANGED, after, 0, gl);
    }

    private static Change filtered(String name, Consumer<StateSuite> scene, Consumer<StateSuite> gl) {
        return new Change(name, scene, UNCHANGED, FILTERED, 6, gl);
    }

    static Stream<Change> changes() {
        return Stream.of(
            change("nothing", StateSuite::textured, UNCHANGED, t -> {}),
            change("the program", StateSuite::textured, rgba(51, 0, 255, 255), t -> GLSMPrograms.glUseProgram(t.otherProgram)),
            change("the framebuffer", StateSuite::textured, RED, t -> GLSMFramebuffer.glBindFramebuffer(FBO, t.otherFbo)),
            change("the texture", StateSuite::textured, BLACK_TEXEL, t -> GLSMTextures.glBindTexture(GL11.GL_TEXTURE_2D, 0)),
            change("the texture and back", StateSuite::textured, UNCHANGED, t -> {
                GLSMTextures.glBindTexture(GL11.GL_TEXTURE_2D, 0);
                GLSMDraws.glDrawArrays(GL11.GL_TRIANGLE_STRIP, 4, 4);
                GLSMTextures.glBindTexture(GL11.GL_TEXTURE_2D, t.texture);
            }),
            change("the sampler's unit", StateSuite::textured, TEXEL_OF_UNIT_1, t -> GLSMPrograms.glUniform1i(Programs.location(t.program, "tex"), 1)),
            change("the texture's image", StateSuite::textured, BLACK_TEXEL, t -> Tex.image(GL11.GL_TEXTURE_2D, 0, GL11.GL_RGBA8, 4, 1, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, 0, 0, 0, 0)),
            change("the texture's texels", StateSuite::textured, BLACK_TEXEL, t -> GLSMTextures.glTexSubImage2D(GL11.GL_TEXTURE_2D, 0, 0, 0, 2, 1, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, Buf.words(BLACK, WHITE))),
            change("the texture's completeness", StateSuite::textured, BLACK_TEXEL, t -> minFilter(GL11.GL_LINEAR_MIPMAP_LINEAR)),
            new Change("a texture that becomes complete", t -> {
                t.textured();
                minFilter(GL11.GL_LINEAR_MIPMAP_LINEAR);
            }, BLACK_TEXEL, UNCHANGED, 0, t -> minFilter(GL11.GL_NEAREST)),
            filtered("the texture's filter", StateSuite::textured, t -> {
                minFilter(GL11.GL_LINEAR);
                GLSMTextures.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MAG_FILTER, GL11.GL_LINEAR);
            }),
            filtered("the sampler object", StateSuite::textured, t -> t.bindSampler(GL11.GL_LINEAR)),
            filtered("the sampler object's filter", t -> {
                t.textured();
                t.bindSampler(GL11.GL_NEAREST);
            }, t -> t.filterOfTheSampler(GL11.GL_LINEAR)),
            change("a uniform", StateSuite::textured, rgba(0, 51, 0, 255), t -> GLSMPrograms.glUniform4f(Programs.location(t.program, "u_tint"), 0f, 1f, 0f, 1f)),
            change("the color mask", StateSuite::textured, rgba(255, 0, 0, 255), t -> GLSMBlend.glColorMask(true, false, false, true)),
            change("the end of the recording", StateSuite::textured, UNCHANGED, t -> GLSMDraws.glFlush()),
            change("the range of the uniform buffer", StateSuite::block, rgba(255, 153, 51, 255), t -> GLSMBuffers.glBindBufferRange(GL31.GL_UNIFORM_BUFFER, 4, t.uniforms, STEP, STEP)),
            change("the uniform buffer's data", StateSuite::block, rgba(255, 204, 51, 255), t -> respecify(t.uniforms)),
            change("the block's binding", StateSuite::block, rgba(255, 204, 51, 255), t -> GLSMPrograms.glUniformBlockBinding(t.program, 0, 3)),
            change("the range of the storage buffer", StateSuite::stored, rgba(255, 51, 153, 255), t -> GLSMBuffers.glBindBufferRange(GL43.GL_SHADER_STORAGE_BUFFER, 2, t.storage, STEP, STEP)),
            change("the storage buffer", StateSuite::stored, rgba(255, 51, 204, 255), t -> t.buf.boundAt(GL43.GL_SHADER_STORAGE_BUFFER, 2, values(0.8f))),
            change("the storage buffer's data", StateSuite::stored, rgba(255, 51, 204, 255), t -> respecify(t.storage)),
            change("a buffer the shader does not read", StateSuite::stored, UNCHANGED, t -> t.buf.bound(GL40.GL_DRAW_INDIRECT_BUFFER, values(0.8f))),
            change("the image unit's image", StateSuite::loaded, BLACK_TEXEL, t -> Tex.image(GL11.GL_TEXTURE_2D, 0, GL11.GL_RGBA8, 2, 2, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, new int[4])));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("changes")
    void theNextDrawShowsAChange(Change change) {
        change.scene.accept(this);
        draw.array();
        GLSMDraws.glDrawArrays(GL11.GL_TRIANGLE_STRIP, 0, 4);
        change.gl.accept(this);
        GLSMDraws.glDrawArrays(GL11.GL_TRIANGLE_STRIP, 4, 4);
        final int[] last = Tex.readRgba(0, 0, TARGET_SIZE, TARGET_SIZE);
        final int[] texels = target.read();
        if (sampler != 0) GLSMTextures.glDeleteSamplers(sampler);
        Tex.assertAll(change.before, Tex.texels(MID, TARGET_SIZE, (x, y) -> at(texels, x, y)), "before");
        Tex.assertNear(MID, (x, y) -> change.after, Tex.texels(MID, TARGET_SIZE, (x, y) -> at(last, MID + x, y)), change.tolerance, "after");
    }

    @Test
    void drawsInTurnKeepTheirUniformsAndVertexArrays() {
        final int whole = draw.array(2, -1, -1, 1, -1, -1, 1, 1, 1);
        final int lower = draw.array(2, -1, -1, 1, -1, -1, 0, 1, 0);
        programs.color(WHITE);
        final int[] colors = {RED, GREEN, BLUE, WHITE};
        for (int i = 0; i < 4; i++) {
            GLSMVertexInput.glBindVertexArray(i % 2 == 0 ? whole : lower);
            Programs.uniform(GLSMQueries.glGetInteger(GL20.GL_CURRENT_PROGRAM), "u_color", colors[i]);
            Tex.scissor(i * 8, 0, 8, TARGET_SIZE);
            GLSMDraws.glDrawArrays(GL11.GL_TRIANGLE_STRIP, 0, 4);
        }
        Tex.assertTexels(TARGET_SIZE, (x, y) -> x / 8 % 2 == 0 || y < MID ? colors[x / 8] : BLACK, target.read(), "columns");
    }

    @Test
    void aBlockIsReadByTwoProgramsWithOtherSamplers() {
        final String source = "uniform sampler2D tex;\nlayout(std140) uniform Block { vec4 uniforms; };\nout vec4 color;\nvoid main() { color = vec4(%s, uniforms.g, 0.0, 1.0); }\n";
        final int[] both = {programs.link(Draw.COVER_VS, source.formatted("texture(tex, vec2(0.5)).r")), programs.link(Draw.COVER_VS, source.formatted("0.6"))};
        uniformBuffer(0, 0.2f);
        GLSMTextures.glBindTexture(GL11.GL_TEXTURE_2D, tex.filled(GL11.GL_RGBA8, 1, 1, WHITE));
        for (int i = 0; i < 4; i++) {
            Tex.scissor(i * 8, 0, 8, TARGET_SIZE);
            GLSMPrograms.glUniformBlockBinding(both[i % 2], 0, 0);
            draw.cover(both[i % 2]);
        }
        Tex.assertTexels(TARGET_SIZE, (x, y) -> rgba(x / 8 % 2 == 0 ? 255 : 153, 51, 0, 255), target.read(), "columns");
    }

    @Test
    void theEncodingOfTheTargetChangedBetweenDrawsHolds() {
        target = draw.target(GL21.GL_SRGB8_ALPHA8, TARGET_SIZE, TARGET_SIZE);
        for (int i = 0; i < 4; i++) {
            if (i % 2 == 0) GLSMEnable.glDisable(GL30.GL_FRAMEBUFFER_SRGB);
            else GLSMEnable.glEnable(GL30.GL_FRAMEBUFFER_SRGB);
            Tex.scissor(i * 8, 0, 8, TARGET_SIZE);
            full(0f, rgba(128, 0, 0, 255));
        }
        Tex.assertNear(TARGET_SIZE, (x, y) -> rgba(x / 8 % 2 == 0 ? 128 : 188, 0, 0, 255), target.read(), 1, "columns");
    }

    @Test
    void aMaskedClearLeavesTheNextDrawItsState() {
        Tex.scissor(0, 0, 8, TARGET_SIZE);
        full(0f, WHITE);
        GLSMBlend.glColorMask(true, false, false, false);
        Tex.clear(0);
        GLSMBlend.glColorMask(true, true, true, true);
        Tex.scissor(0, 0, MID, TARGET_SIZE);
        fixedQuad(-0.5f, -1f, 1f, 1f, 0f, WHITE);
        Tex.assertTexels(TARGET_SIZE, (x, y) -> x < 8 ? rgba(0, 255, 255, 255) : x < MID ? WHITE : BLACK, target.read(), "columns");
    }

    @Test
    void aViewportChangedBetweenDrawsHolds() {
        for (int i = 0; i < 2; i++) {
            GLSMRasterizer.glViewport(i * 20, 0, 8, TARGET_SIZE);
            full(0f, i == 0 ? RED : GREEN);
        }
        Tex.assertTexels(TARGET_SIZE, (x, y) -> x < 8 ? RED : x >= 20 && x < 28 ? GREEN : BLACK, target.read(), "columns");
    }

    @Test
    void aDepthMaskChangedBetweenDrawsHolds() {
        depthTest(GL11.GL_LESS);
        GLSMDepthStencilAlpha.glDepthMask(false);
        fixedQuad(-1f, -1f, 0f, 1f, 0f, WHITE);
        GLSMDepthStencilAlpha.glDepthMask(true);
        fixedQuad(0f, -1f, 1f, 1f, 0f, WHITE);
        assertEquals(1f, depthAt(3, 3), 1.0e-3f, "masked");
        assertEquals(0.5f, depthAt(TARGET_SIZE - 4, 3), 1.0e-3f, "written");
    }

    @Test
    void aFixedFunctionMatrixChangedBetweenDrawsHolds() {
        final Consumer<Integer> column = color -> fixedQuad(-1f, -1f, -0.75f, 1f, 0f, color);
        column.accept(RED);
        GLSMMatrices.glTranslatef(0.5f, 0f, 0f);
        column.accept(GREEN);
        GLSMMatrices.glMatrixMode(GL11.GL_PROJECTION);
        GLSMMatrices.glTranslatef(0.5f, 0f, 0f);
        column.accept(BLUE);
        Tex.assertTexels(TARGET_SIZE, (x, y) -> x / 4 == 0 ? RED : x / 4 == 2 ? GREEN : x / 4 == 4 ? BLUE : BLACK, target.read(), "columns");
    }
}
