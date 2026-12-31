package com.gtnewhorizons.angelica.glsm.suite;

import com.gtnewhorizon.gtnhlib.bytebuf.MemoryUtilities;
import com.gtnewhorizons.angelica.glsm.GLSMBlend;
import com.gtnewhorizons.angelica.glsm.GLSMCurrentAttribs;
import com.gtnewhorizons.angelica.glsm.GLSMDepthStencilAlpha;
import com.gtnewhorizons.angelica.glsm.GLSMDraws;
import com.gtnewhorizons.angelica.glsm.GLSMEnable;
import com.gtnewhorizons.angelica.glsm.GLSMFramebuffer;
import com.gtnewhorizons.angelica.glsm.GLSMPrograms;
import com.gtnewhorizons.angelica.glsm.GLSMRasterizer;
import com.gtnewhorizons.angelica.glsm.GLSMTextures;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL12;
import org.lwjgl.opengl.GL13;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL21;
import org.lwjgl.opengl.GL30;
import org.lwjgl.opengl.GL40;
import org.lwjgl.opengl.GL41;

import java.nio.ByteBuffer;
import java.util.stream.Stream;

import static com.gtnewhorizons.angelica.glsm.suite.Buf.intBuffer;
import static com.gtnewhorizons.angelica.glsm.suite.Draw.POSITION_VS;
import static com.gtnewhorizons.angelica.glsm.suite.Draw.TARGET_SIZE;
import static com.gtnewhorizons.angelica.glsm.suite.Tex.C0;
import static com.gtnewhorizons.angelica.glsm.suite.Tex.rgba;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;

public abstract class LogicOpSuite extends GlSuite {

    private static final int FBO = GL30.GL_FRAMEBUFFER;
    private static final int XOR = GL11.GL_XOR;
    private static final int DST = rgba(0x3C, 0xA5, 0xF0, 0x5A);
    private static final int A = rgba(0x33, 0x99, 0xE6, 0x80);
    private static final int B = rgba(0x55, 0xAA, 0x0F, 0xF1);

    private Draw.Target target;

    @BeforeEach
    void setUp() {
        target = draw.target();
        Tex.clear(DST);
    }

    private static void logicOp(int op) {
        GLSMEnable.glEnable(GL11.GL_COLOR_LOGIC_OP);
        GLSMBlend.glLogicOp(op);
    }

    private static void addingBlend() {
        GLSMEnable.glEnable(GL11.GL_BLEND);
        GLSMBlend.glBlendFunc(GL11.GL_ONE, GL11.GL_ONE);
    }

    private int use(String fragment) {
        final int program = programs.link(POSITION_VS, fragment);
        GLSMPrograms.glUseProgram(program);
        return program;
    }

    private void assertPixels(Tex.Texel expected) {
        Tex.assertTexels(TARGET_SIZE, expected, target.read(), "pixels");
    }

    private static Arguments op(String name, int op, IntBinary bits) {
        return Arguments.of(name, op, bits);
    }

    private interface IntBinary {
        int of(int source, int destination);
    }

    static Stream<Arguments> operations() {
        return Stream.of(
            op("CLEAR", GL11.GL_CLEAR, (s, d) -> 0), op("AND", GL11.GL_AND, (s, d) -> s & d), op("AND_REVERSE", GL11.GL_AND_REVERSE, (s, d) -> s & ~d), op("COPY", GL11.GL_COPY, (s, d) -> s),
            op("AND_INVERTED", GL11.GL_AND_INVERTED, (s, d) -> ~s & d), op("NOOP", GL11.GL_NOOP, (s, d) -> d), op("XOR", XOR, (s, d) -> s ^ d), op("OR", GL11.GL_OR, (s, d) -> s | d),
            op("NOR", GL11.GL_NOR, (s, d) -> ~(s | d)), op("EQUIV", GL11.GL_EQUIV, (s, d) -> ~(s ^ d)), op("INVERT", GL11.GL_INVERT, (s, d) -> ~d), op("OR_REVERSE", GL11.GL_OR_REVERSE, (s, d) -> s | ~d),
            op("COPY_INVERTED", GL11.GL_COPY_INVERTED, (s, d) -> ~s), op("OR_INVERTED", GL11.GL_OR_INVERTED, (s, d) -> ~s | d), op("NAND", GL11.GL_NAND, (s, d) -> ~(s & d)), op("SET", GL11.GL_SET, (s, d) -> -1));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("operations")
    void eachOperationCombinesTheBits(String name, int op, IntBinary bits) {
        for (int source : new int[] {rgba(0, 0, 0xFF, 0xFF), A, Tex.WHITE}) {
            Tex.clear(DST);
            logicOp(op);
            Draw.fixedQuad(-1f, -1f, 1f, 1f, 0f, source);
            assertPixels((x, y) -> bits.of(source, DST));
            Tex.clear(DST);
            programs.color(source);
            draw.fill();
            GLSMPrograms.glUseProgram(0);
            assertPixels((x, y) -> bits.of(source, DST));
        }
    }

    @Test
    void blendingRestsWhileTheLogicOpIsEnabled() {
        addingBlend();
        programs.color(A);
        logicOp(GL11.GL_COPY);
        draw.fill();
        assertPixels((x, y) -> A);
        logicOp(GL11.GL_CLEAR);
        draw.fill();
        GLSMEnable.glDisable(GL11.GL_COLOR_LOGIC_OP);
        draw.fill();
        draw.quad(0, 0, 5, TARGET_SIZE);
        assertPixels((x, y) -> x < 5 ? rgba(0x66, 0xFF, 0xFF, 0xFF) : A);
    }

    @ParameterizedTest(name = "frames: {0}")
    @ValueSource(booleans = {false, true})
    void eachDrawReadsWhatTheOnesBeforeItWrote(boolean frames) {
        logicOp(XOR);
        programs.color(A);
        draw.quad(0, 0, 20, TARGET_SIZE);
        if (frames) GLSMDraws.glFlush();
        programs.color(B);
        draw.quad(12, 0, TARGET_SIZE, TARGET_SIZE);
        if (frames) backend().nextFrame();
        programs.color(rgba(1, 2, 4, 8));
        draw.quad(0, 0, 5, TARGET_SIZE);
        assertPixels((x, y) -> DST ^ (x < 20 ? A : 0) ^ (x >= 12 ? B : 0) ^ (x < 5 ? rgba(1, 2, 4, 8) : 0));
    }

    private enum MultiDraw { ARRAYS, ELEMENTS, INDIRECT }

    @ParameterizedTest(name = "{0}")
    @EnumSource(MultiDraw.class)
    void theDrawsOfAMultiDrawReadEachOther(MultiDraw kind) {
        if (kind == MultiDraw.INDIRECT) require(Need.MULTI_DRAW_INDIRECT);
        final float left = 20 * 2f / TARGET_SIZE - 1f;
        final float right = 12 * 2f / TARGET_SIZE - 1f;
        draw.array(2, -1, -1, left, -1, -1, 1, left, 1, right, -1, 1, -1, right, 1, 1, 1);
        buf.bound(GL15.GL_ELEMENT_ARRAY_BUFFER, 0, 1, 2, 2, 1, 3);
        final int program = programs.link("layout(location = 0) in vec2 a_pos;\nflat out int v_quad;\nvoid main() { v_quad = gl_VertexID / 4; gl_Position = vec4(a_pos, 0.0, 1.0); }\n",
            "uniform vec4 u_colors[2];\nflat in int v_quad;\nout vec4 color;\nvoid main() { color = u_colors[v_quad]; }\n");
        GLSMPrograms.glUseProgram(program);
        Programs.uniform(program, "u_colors[0]", A);
        Programs.uniform(program, "u_colors[1]", B);
        logicOp(XOR);
        switch (kind) {
            case ARRAYS -> GLSMDraws.glMultiDrawArrays(GL11.GL_TRIANGLE_STRIP, intBuffer(0, 4), intBuffer(4, 4));
            case ELEMENTS -> {
                final ByteBuffer arrays = Buf.words(6, 6, 0, 4, 0, 0, 0, 0);
                final long memory = MemoryUtilities.memAddress(arrays);
                GLSMDraws.glMultiDrawElementsBaseVertex(GL11.GL_TRIANGLES, memory, GL11.GL_UNSIGNED_INT, memory + 16L, 2, memory + 8L);
            }
            case INDIRECT -> {
                buf.bound(GL40.GL_DRAW_INDIRECT_BUFFER, Draw.commands(0, Draw.command(6, 1, 0, 0, 0), Draw.command(6, 1, 0, 4, 0), Draw.command(6, 1, 0, 0, 0)));
                GLSMDraws.glMultiDrawElementsIndirect(GL11.GL_TRIANGLES, GL11.GL_UNSIGNED_INT, 0L, 2, 0);
            }
        }
        assertPixels((x, y) -> DST ^ (x < 20 ? A : 0) ^ (x >= 12 ? B : 0));
    }

    @Test
    void aLogicOpDrawBetweenTwoOrdinaryOnes() {
        programs.color(A);
        draw.quad(0, 0, TARGET_SIZE, 16);
        programs.color(B);
        logicOp(XOR);
        draw.quad(8, 0, 24, TARGET_SIZE);
        GLSMEnable.glDisable(GL11.GL_COLOR_LOGIC_OP);
        programs.color(Tex.RED);
        draw.quad(16, 8, TARGET_SIZE, TARGET_SIZE);
        assertPixels((x, y) -> x >= 16 && y >= 8 ? Tex.RED : (y < 16 ? A : DST) ^ (x >= 8 && x < 24 ? B : 0));
    }

    @Test
    void colorMaskAndScissorStillLimitTheDraw() {
        programs.color(A);
        logicOp(XOR);
        Tex.scissor(8, 4, 16, 20);
        GLSMBlend.glColorMask(true, false, true, false);
        draw.fill();
        Tex.noScissor();
        assertPixels((x, y) -> x >= 8 && x < 24 && y >= 4 && y < 24 ? DST ^ A & rgba(255, 0, 255, 0) : DST);
    }

    @Test
    void depthAndStencilWorkAsForAnyDraw() {
        GLSMFramebuffer.glClear(GL11.GL_DEPTH_BUFFER_BIT | GL11.GL_STENCIL_BUFFER_BIT);
        Tex.scissor(0, 0, 16, TARGET_SIZE);
        GLSMDepthStencilAlpha.glClearDepth(0.25);
        GLSMFramebuffer.glClear(GL11.GL_DEPTH_BUFFER_BIT);
        Tex.noScissor();
        GLSMEnable.glEnable(GL11.GL_DEPTH_TEST);
        GLSMEnable.glEnable(GL11.GL_STENCIL_TEST);
        GLSMDepthStencilAlpha.glStencilOp(GL11.GL_KEEP, GL11.GL_KEEP, GL11.GL_INCR);
        programs.color(A);
        logicOp(XOR);
        draw.fill();
        draw.fill();
        assertPixels((x, y) -> x < 16 ? DST : DST ^ A);
        assertArrayEquals(new int[] {0, 0, 1, 1}, Tex.readStencil(14, 5, 4, 1));
        assertArrayEquals(new float[] {0.25f, 0.5f}, Tex.readDepth(15, 5, 2, 1), 1e-4f);
    }

    @Test
    void theProgramsOwnTexturesStayBound() {
        tex.filled(GL11.GL_RGBA8, 1, 1, A);
        use("uniform sampler2D tex;\nout vec4 color;\nvoid main() { color = texelFetch(tex, ivec2(0), 0); }\n");
        logicOp(XOR);
        draw.quad(0, 0, 20, TARGET_SIZE);
        GLSMEnable.glDisable(GL11.GL_COLOR_LOGIC_OP);
        draw.quad(20, 0, 26, TARGET_SIZE);
        logicOp(XOR);
        draw.quad(10, 0, TARGET_SIZE, TARGET_SIZE);
        assertPixels((x, y) -> x < 10 ? DST ^ A : x < 20 ? DST : x < 26 ? 0 : DST ^ A);
    }

    @Test
    void aProgramWithAllItsSamplersStillTakesALogicOp() {
        final StringBuilder declared = new StringBuilder();
        final StringBuilder sum = new StringBuilder("vec4(0.0)");
        for (int i = 0; i < 16; i++) {
            declared.append("uniform sampler2D t").append(i).append(";\n");
            sum.append(" + texture(t").append(i).append(", vec2(0.5))");
        }
        final int program = use(declared + "out vec4 color;\nvoid main() { color = " + sum + "; }\n");
        // Unit 0 last: creating a texture binds it there.
        for (int i = 15; i >= 0; i--) {
            final int bit = tex.filled(GL11.GL_RGBA8, 1, 1, 1 << i * 2);
            GLSMTextures.glActiveTexture(GL13.GL_TEXTURE0 + i);
            GLSMTextures.glBindTexture(GL11.GL_TEXTURE_2D, bit);
            GLSMTextures.glActiveTexture(GL13.GL_TEXTURE0);
            GLSMPrograms.glUniform1i(Programs.location(program, "t" + i), i);
        }
        logicOp(XOR);
        draw.fill();
        assertPixels((x, y) -> DST ^ 0x55555555);
    }

    @Test
    void discardedFragmentsLeaveTheTarget() {
        use("out vec4 color;\nvoid main() { color = vec4(51.0, 153.0, 230.0, 128.0) / 255.0; if (gl_FragCoord.x < 8.0) discard; }\n");
        logicOp(XOR);
        draw.fill();
        assertPixels((x, y) -> x < 8 ? DST : DST ^ A);
    }

    @Test
    void theAlphaTestSeesTheSourceBeforeTheLogicOp() {
        tex.filled(GL11.GL_RGBA8, 2, 1, A, B);
        GLSMEnable.glEnable(GL11.GL_TEXTURE_2D);
        GLSMEnable.glEnable(GL11.GL_ALPHA_TEST);
        GLSMDepthStencilAlpha.glAlphaFunc(GL11.GL_GREATER, 0.75f);
        logicOp(XOR);
        GLSMDraws.glBegin(GL11.GL_QUADS);
        for (int i = 0; i < 4; i++) {
            final int x = i == 1 || i == 2 ? 1 : 0;
            GLSMCurrentAttribs.glTexCoord2f(x, i >> 1);
            Draw.vertex(x * 2 - 1, (i >> 1) * 2 - 1, 0f, Tex.WHITE);
        }
        GLSMDraws.glEnd();
        assertPixels((x, y) -> x < TARGET_SIZE / 2 ? DST : DST ^ B);
    }

    @Test
    void anRgbTargetIsCombined() {
        final int color = tex.target(GL11.GL_RGB8, TARGET_SIZE, TARGET_SIZE);
        tex.fbo(FBO, C0, color);
        Tex.clear(DST);
        programs.color(A);
        logicOp(XOR);
        draw.fill();
        Tex.assertAll(DST ^ A | 0xFF000000, Tex.readRgba(0, 0, TARGET_SIZE, TARGET_SIZE), "RGB8");
    }

    @Test
    void anIntegerTargetIsCombined() {
        final int color = tex.texture(GL30.GL_RGBA8UI, TARGET_SIZE, TARGET_SIZE, GL30.GL_RGBA_INTEGER, GL11.GL_UNSIGNED_BYTE, Tex.texels(TARGET_SIZE, TARGET_SIZE, (x, y) -> DST));
        tex.fbo(FBO, C0, color);
        use("out uvec4 color;\nvoid main() { color = uvec4(0x33, 0x99, 0xE6, 0x80); }\n");
        logicOp(XOR);
        draw.fill();
        Tex.assertAll(DST ^ A, Buf.ints(Tex.level(GL11.GL_TEXTURE_2D, color, 0, GL30.GL_RGBA_INTEGER, GL11.GL_UNSIGNED_BYTE, TARGET_SIZE * TARGET_SIZE * 4)), "RGBA8UI");
    }

    @Test
    void aFloatTargetTakesTheColorAsItIs() {
        final int bytes = tex.target(GL11.GL_RGBA8, TARGET_SIZE, TARGET_SIZE);
        final int floats = tex.target(GL30.GL_RGBA16F, TARGET_SIZE, TARGET_SIZE);
        tex.fbo(FBO);
        Tex.attachAll(bytes, floats);
        Tex.clear(DST);
        tex.filled(GL11.GL_RGBA8, 1, 1, A);
        use("uniform sampler2D tex;\nlayout(location = 0) out vec4 a;\nlayout(location = 1) out vec4 b;\nvoid main() { a = b = texture(tex, vec2(0.5)); }\n");
        addingBlend();
        logicOp(XOR);
        draw.fill();
        Tex.assertAll(DST ^ A, Tex.rgbaOf(bytes, 0, TARGET_SIZE, TARGET_SIZE), "RGBA8");
        final float[] read = Tex.floatsOf(floats, 0, TARGET_SIZE, TARGET_SIZE);
        for (int i = 0; i < read.length; i++) assertEquals((A >>> i % 4 * 8 & 0xFF) / 255f, read[i], 1e-3f, "RGBA16F, float " + i);
    }

    @Test
    void aQueryCountsTheSamplesOfTheDrawsOnly() {
        programs.color(A);
        final int query = queries.around(GL15.GL_SAMPLES_PASSED, () -> {
            draw.quad(0, 0, 8, 8);
            logicOp(XOR);
            draw.quad(4, 4, 14, 14);
            draw.quad(0, 20, 5, 24);
        });
        assertEquals(64 + 100 + 20, Queries.result(query));
    }

    private enum Kind { LEVEL, FACE, LAYER, SLICE, LINE, RENDERBUFFER, SMALLER, WINDOW }

    private int[] attach(Kind kind) {
        if (kind == Kind.WINDOW) {
            GLSMFramebuffer.glBindFramebuffer(FBO, 0);
            return backend().window();
        }
        final int[] full = {TARGET_SIZE, TARGET_SIZE};
        final int bytes = GL11.GL_UNSIGNED_BYTE;
        tex.fbo(FBO);
        switch (kind) {
            case LEVEL -> {
                final int texture = tex.black(GL11.GL_RGBA8, TARGET_SIZE * 2, TARGET_SIZE * 2);
                Tex.image(GL11.GL_TEXTURE_2D, 1, GL11.GL_RGBA8, TARGET_SIZE, TARGET_SIZE, GL11.GL_RGBA, bytes);
                Tex.maxLevel(GL11.GL_TEXTURE_2D, 1);
                GLSMFramebuffer.glFramebufferTexture2D(FBO, C0, GL11.GL_TEXTURE_2D, texture, 1);
            }
            case FACE -> {
                final int texture = tex.texture(GL13.GL_TEXTURE_CUBE_MAP);
                for (int face = 0; face < 6; face++) Tex.image(GL13.GL_TEXTURE_CUBE_MAP_POSITIVE_X + face, 0, GL11.GL_RGBA8, TARGET_SIZE, TARGET_SIZE, GL11.GL_RGBA, bytes, new int[TARGET_SIZE * TARGET_SIZE]);
                Tex.maxLevel(GL13.GL_TEXTURE_CUBE_MAP, 0);
                GLSMFramebuffer.glFramebufferTexture2D(FBO, C0, GL13.GL_TEXTURE_CUBE_MAP_NEGATIVE_Y, texture, 0);
            }
            case LAYER, SLICE -> {
                final int target = kind == Kind.LAYER ? GL30.GL_TEXTURE_2D_ARRAY : GL12.GL_TEXTURE_3D;
                final int texture = tex.texture(target);
                Tex.image3D(target, GL11.GL_RGBA8, TARGET_SIZE, TARGET_SIZE, 3, GL11.GL_RGBA, bytes, new int[TARGET_SIZE * TARGET_SIZE * 3]);
                Tex.attachLayer(C0, texture, 2);
            }
            case LINE -> {
                final int texture = tex.texture(GL11.GL_TEXTURE_1D);
                GLSMTextures.glTexImage1D(GL11.GL_TEXTURE_1D, 0, GL11.GL_RGBA8, TARGET_SIZE, 0, GL11.GL_RGBA, bytes, (ByteBuffer) null);
                GLSMFramebuffer.glFramebufferTexture1D(FBO, C0, GL11.GL_TEXTURE_1D, texture, 0);
                return new int[] {TARGET_SIZE, 1};
            }
            case RENDERBUFFER -> GLSMFramebuffer.glFramebufferRenderbuffer(FBO, C0, GL30.GL_RENDERBUFFER, tex.renderbuffer(GL11.GL_RGBA8, TARGET_SIZE, TARGET_SIZE, 0));
            default -> {
                Tex.attach(FBO, C0, tex.target(GL11.GL_RGBA8, 8, 8));
                return new int[] {8, 8};
            }
        }
        return full;
    }

    @ParameterizedTest(name = "{0}")
    @EnumSource(Kind.class)
    void aTargetOfAnyKindIsRead(Kind kind) {
        // Whether framebuffer 0 has alpha is up to the backend.
        final int hidden = kind == Kind.WINDOW ? 0xFF000000 : 0;
        final int[] size = attach(kind);
        final int width = size[0];
        final int height = size[1];
        if (kind != Kind.WINDOW) Tex.assertComplete();
        GLSMRasterizer.glViewport(0, 0, width, height);
        final int left = rgba(0x11, 0x22, 0x44, 0x88);
        final int bottom = rgba(0xC3, 0x0F, 0x55, 0xE1);
        Tex.clear(DST);
        Tex.scissor(0, 0, width / 4, height);
        Tex.clear(left);
        Tex.scissor(0, 0, width, height / 4);
        Tex.clear(bottom);
        Tex.noScissor();
        logicOp(XOR);
        int combined = 0;
        for (int color : new int[] {A, B}) {
            programs.color(color);
            draw.fill();
            combined ^= color;
            final int now = combined;
            final int[] read = Tex.readRgba(0, 0, width, height);
            for (int i = 0; i < read.length; i++) read[i] |= hidden;
            Tex.assertTexels(width, (x, y) -> (y < height / 4 ? bottom : x < width / 4 ? left : DST) ^ now | hidden, read, kind + " after " + Tex.hex(now));
        }
    }

    @Test
    void targetsOfOtherSizesAndFormatsTakeTurns() {
        final int[] sizes = {8, TARGET_SIZE, 8, TARGET_SIZE, 16};
        programs.color(A);
        logicOp(XOR);
        for (int i = 0; i < sizes.length; i++) {
            final int size = sizes[i];
            tex.fbo(FBO, C0, tex.target(i == 3 ? GL30.GL_RG8 : GL11.GL_RGBA8, size, size));
            GLSMRasterizer.glViewport(0, 0, size, size);
            Tex.clear(DST);
            draw.fill();
            Tex.assertAll(i == 3 ? (DST ^ A) & 0xFFFF | 0xFF000000 : DST ^ A, Tex.readRgba(0, 0, size, size), "target " + i);
        }
    }

    private record Slot(int internalFormat, int... combinedBits) {

        int bits(int channel) {
            return channel < combinedBits.length ? combinedBits[channel] : Short.SIZE;
        }

        int max(int channel) {
            return (1 << bits(channel)) - 1;
        }

        int texel(int pattern, int channel) {
            return pattern >> Short.SIZE - bits(channel);
        }

        /** Never a little below the texel, which a driver may cut to the one before. */
        float value(int pattern, int channel) {
            final float value = texel(pattern, channel) / (float) max(channel);
            return (double) value * max(channel) < texel(pattern, channel) ? Math.nextUp(value) : value;
        }
    }

    @Test
    void eachDrawBufferIsCombinedByItsOwnFormat() {
        final Slot[] slots = {
            new Slot(GL11.GL_RGBA8, 8, 8, 8, 8), new Slot(GL30.GL_R8, 8), new Slot(GL30.GL_RGBA16F), new Slot(GL11.GL_RGB10_A2, 10, 10, 10, 2), new Slot(GL30.GL_RG16, 16, 16),
            new Slot(GL11.GL_RGBA16, 16, 16, 16, 16), new Slot(GL41.GL_RGB565, 5, 6, 5), new Slot(GL30.GL_RG8, 8, 8)};
        final int[] source = {0x3333, 0x9999, 0xCCCC, 0x6666};
        final int[] cleared = {0x5555, 0x2222, 0xEEEE, 0xAAAA};
        final int[] targets = new int[slots.length];
        final StringBuilder outputs = new StringBuilder("uniform vec4 u_colors[" + slots.length + "];\n");
        final StringBuilder writes = new StringBuilder();
        for (int i = 0; i < slots.length; i++) {
            final Slot slot = slots[i];
            targets[i] = tex.target(slot.internalFormat, TARGET_SIZE, TARGET_SIZE);
            tex.fbo(FBO, C0, targets[i]);
            Tex.clear(slot.value(cleared[0], 0), slot.value(cleared[1], 1), slot.value(cleared[2], 2), slot.value(cleared[3], 3));
            outputs.append("layout(location = ").append(i).append(") out vec4 out").append(i).append(";\n");
            writes.append("out").append(i).append(" = u_colors[").append(i).append("]; ");
        }
        tex.fbo(FBO);
        Tex.attachAll(targets);
        Tex.assertComplete();
        final int program = use(outputs + "void main() { " + writes + "}\n");
        for (int i = 0; i < slots.length; i++) {
            final Slot slot = slots[i];
            GLSMPrograms.glUniform4f(Programs.location(program, "u_colors[" + i + "]"), slot.value(source[0], 0), slot.value(source[1], 1), slot.value(source[2], 2), slot.value(source[3], 3));
        }
        logicOp(GL11.GL_EQUIV);
        draw.fill();
        for (int i = 0; i < slots.length; i++) {
            final Slot slot = slots[i];
            final float[] read = Tex.floatsOf(targets[i], 0, TARGET_SIZE, TARGET_SIZE);
            final boolean combined = slot.combinedBits.length > 0;
            for (int channel = 0; channel < (combined ? slot.combinedBits.length : 4); channel++) {
                final int max = slot.max(channel);
                final int wanted = slot.texel(source[channel], channel);
                if (combined) assertEquals(~(wanted ^ slot.texel(cleared[channel], channel)) & max, Math.round(read[channel] * max), "draw buffer " + i + ", channel " + channel);
                else assertEquals(wanted / (float) max, read[channel], 1e-3f, "draw buffer " + i + ", channel " + channel);
            }
        }
    }

    @Test
    void anSrgbTargetIsCombinedUnlessItIsWrittenAsSrgb() {
        final int texture = tex.target(GL21.GL_SRGB8_ALPHA8, TARGET_SIZE, TARGET_SIZE);
        tex.fbo(FBO, C0, texture);
        Tex.clear(DST);
        programs.color(A);
        logicOp(XOR);
        draw.fill();
        Tex.assertAll(DST ^ A, Tex.rgbaOf(texture, 0, TARGET_SIZE, TARGET_SIZE), "written linear");
        GLSMEnable.glEnable(GL30.GL_FRAMEBUFFER_SRGB);
        draw.fill();
        GLSMEnable.glDisable(GL30.GL_FRAMEBUFFER_SRGB);
        Tex.assertNear(TARGET_SIZE, (x, y) -> rgba(encoded(0x33), encoded(0x99), encoded(0xE6), 0x80), Tex.rgbaOf(texture, 0, TARGET_SIZE, TARGET_SIZE), 1, "written as sRGB");
    }

    private static int encoded(int linear) {
        return (int) Math.round(255.0 * (1.055 * Math.pow(linear / 255.0, 0.41666) - 0.055));
    }
}
