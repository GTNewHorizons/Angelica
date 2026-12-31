package com.gtnewhorizons.angelica.vulkan.glrig;

import com.gtnewhorizons.angelica.glsm.GLSMBuffers;
import com.gtnewhorizons.angelica.glsm.GLSMDraws;
import com.gtnewhorizons.angelica.glsm.GLSMPrograms;
import com.gtnewhorizons.angelica.glsm.GLSMTextures;
import com.gtnewhorizons.angelica.glsm.GLSMVertexInput;
import com.gtnewhorizons.angelica.glsm.GLStateManager;
import com.gtnewhorizons.angelica.glsm.GlTestSupport;
import com.gtnewhorizons.angelica.glsm.suite.Buf;
import com.gtnewhorizons.angelica.glsm.suite.Draw;
import com.gtnewhorizons.angelica.glsm.suite.GlState;
import com.gtnewhorizons.angelica.glsm.suite.GlSuite;
import com.gtnewhorizons.angelica.glsm.suite.Tex;
import com.gtnewhorizons.angelica.glsm.testutil.Reflect;
import com.gtnewhorizons.angelica.vulkan.frame.Recorder;
import com.gtnewhorizons.angelica.vulkan.gl.FallbackTextures.Sampled;
import com.gtnewhorizons.angelica.vulkan.memory.StreamingRing;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL30;
import org.lwjgl.opengl.GL31;
import org.lwjgl.opengl.GL40;
import org.lwjgl.opengl.GL43;

import java.nio.ByteBuffer;
import java.util.Arrays;
import java.util.Map;
import java.util.Objects;
import java.util.function.Consumer;
import java.util.stream.IntStream;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

@VkGlRig
@Tag("vk-gl-rig-fallback")
class DrawCallsTest extends GlSuite {

    private static final int CELLS = 8;
    private static final int CELL = 6;
    private static final int T = GL11.GL_TRIANGLES;
    private static final int UI = GL11.GL_UNSIGNED_INT;
    private static final int ARRAY = GL15.GL_ARRAY_BUFFER;
    private static final int ELEMENTS = GL15.GL_ELEMENT_ARRAY_BUFFER;
    private static final int INDIRECT = GL40.GL_DRAW_INDIRECT_BUFFER;
    private static final int OPERATION = GL11.GL_INVALID_OPERATION;
    private static final String VERTEX = "layout(location = 0) in vec2 cell;\nvoid main() { gl_Position = vec4(cell.x / 4.0 - 1.0, cell.y, 0.0, 1.0); }\n";
    private static final String WHITE = "out vec4 color;\nvoid main() { color = vec4(1.0); }\n";

    private Draw.Target target;
    private int cells;
    private int white;

    @BeforeEach
    void setUp() {
        target = draw.target(GL11.GL_RGBA8, CELLS, 4);
        Tex.clear(0);
        draw.array();
        cells = buf.bound(ARRAY, vertices());
        pointCells(GL11.GL_FLOAT);
        buf.bound(ELEMENTS, IntStream.range(0, CELLS * CELL).toArray());
        white = use(WHITE);
    }

    private static int[] vertices() {
        final float[] corners = {0, -1, 1, -1, 1, 1, 0, -1, 1, 1, 0, 1};
        final float[] out = new float[CELLS * corners.length];
        for (int i = 0; i < out.length; i++) {
            out[i] = corners[i % corners.length] + (i % 2 == 0 ? i / corners.length : 0);
        }
        return Buf.bits(out);
    }

    private static ByteBuffer doubles() {
        final int[] floats = vertices();
        final ByteBuffer out = BufferUtils.createByteBuffer(floats.length * Double.BYTES);
        for (int i = 0; i < floats.length; i++) {
            out.putDouble(i * Double.BYTES, Float.intBitsToFloat(floats[i]));
        }
        return out;
    }

    private static void pointCells(int type) {
        GLSMVertexInput.glVertexAttribPointer(0, 2, type, false, 0, 0L);
        GLSMVertexInput.glEnableVertexAttribArray(0);
    }

    private int use(String fragment) {
        final int program = programs.link(VERTEX, fragment);
        GLSMPrograms.glUseProgram(program);
        return program;
    }

    private static void cell(int cell) {
        GLSMDraws.glDrawArrays(T, cell * CELL, CELL);
    }

    private void assertPainted(int... painted) {
        Tex.assertTexels(CELLS, (x, _) -> IntStream.of(painted).anyMatch(cell -> cell == x) ? -1 : 0, target.read(), "cells");
    }

    private static Arguments row(String name, int error, Consumer<DrawCallsTest> gl, int... painted) {
        return Arguments.of(name, error, gl, painted);
    }

    private static void withProgram(int program, int mode) {
        GLStateManager.ctx().setEffectiveProgram(program);
        GlRig.backend().drawArrays(mode, 0, CELL);
    }

    private void useCompute() {
        GLSMPrograms.glUseProgram(programs.compute("layout(local_size_x = 1) in;\nvoid main() {}\n"));
    }

    static Stream<Arguments> bad() {
        return Stream.of(
            row("only the indices that exist", 0, _ -> GLSMDraws.glDrawElements(T, 2 * CELL, UI, 7L * CELL * 4), 7),
            row("indices past the end", 0, _ -> GLSMDraws.glDrawElements(T, CELL, UI, 1L << 20)),
            row("an offset inside an index", 0, _ -> GLSMDraws.glDrawElements(T, CELL, UI, 2L)),
            row("an index buffer without storage", 0, t -> {
                GLSMBuffers.glBindBuffer(ELEMENTS, t.buf.gen());
                GLSMDraws.glDrawElements(T, CELL, UI, 0L);
            }),
            row("vertices without storage", 0, t -> {
                GLSMBuffers.glBindBuffer(ARRAY, t.buf.gen());
                pointCells(GL11.GL_FLOAT);
                cell(0);
            }),
            row("doubles past the end", 0, _ -> {
                pointCells(GL11.GL_DOUBLE);
                cell(5);
            }),
            row("deleted doubles", 0, t -> {
                pointCells(GL11.GL_DOUBLE);
                GLSMBuffers.glDeleteBuffers(t.cells);
                cell(0);
            }),
            row("no program", 0, _ -> withProgram(0, T)),
            row("a program that is not linked", 0, t -> withProgram(t.programs.own(GLSMPrograms.glCreateProgram()), T)),
            row("a compute program", 0, t -> {
                t.useCompute();
                cell(0);
            }),
            row("a compute program that glUseProgram(0) left", 0, t -> {
                t.useCompute();
                GLSMPrograms.glUseProgram(0);
                GLSMDraws.glDrawElementsBaseVertex(T, CELL, UI, 0L, 0);
            }),
            row("patches without a program", OPERATION, _ -> withProgram(0, GL40.GL_PATCHES)),
            row("no index buffer", OPERATION, _ -> {
                GLSMBuffers.glBindBuffer(ELEMENTS, 0);
                GLSMDraws.glDrawElements(T, CELL, UI, 0L);
            }),
            row("no index buffer for a command", OPERATION, t -> {
                t.buf.bound(INDIRECT, CELL, 1, 0, 0, 0);
                GLSMBuffers.glBindBuffer(ELEMENTS, 0);
                GLSMDraws.glMultiDrawElementsIndirect(T, UI, 0L, 1, 0);
            }),
            row("no buffer of commands", OPERATION, _ -> GLSMDraws.glMultiDrawElementsIndirect(T, UI, 0L, 1, 0)));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("bad")
    void aBadDrawPaintsWhatIsThere(String name, int error, Consumer<DrawCallsTest> gl, int... painted) {
        GlState.assertError(error, () -> gl.accept(this), name);
        assertPainted(painted);
    }

    @ParameterizedTest
    @CsvSource({"sampler1DShadow, vec3(0.0), sampler2DShadow", "sampler1DArrayShadow, vec3(0.0), sampler2DArrayShadow"})
    void aSamplerWhoseTexturesTheDeviceLacksFailsTheLink(String sampler, String at, String instead) {
        final Object[] fallbacks = Reflect.get(Reflect.get(GlRig.session(), "fallbacks"), "fallbacks");
        final Object[] saved = fallbacks.clone();
        final int targets = fallbacks.length / Sampled.values().length;
        for (int kind = 0; kind < 2; kind++) {
            fallbacks[Sampled.SHADOW.ordinal() * targets + kind] = null;
        }
        final int program = programs.own(GLSMPrograms.glCreateProgram());
        GLSMPrograms.glAttachShader(program, GlTestSupport.compile(GL20.GL_VERTEX_SHADER, "#version 460 core\n" + VERTEX));
        GLSMPrograms.glAttachShader(program, GlTestSupport.compile(GL20.GL_FRAGMENT_SHADER, "#version 460 core\nuniform " + sampler + " shade;\nout vec4 color;\nvoid main() { color = vec4(texture(shade, " + at + ")); }\n"));
        try {
            GLSMPrograms.glLinkProgram(program);
        } finally {
            System.arraycopy(saved, 0, fallbacks, 0, saved.length);
        }
        assertEquals(GL11.GL_FALSE, GLSMPrograms.glGetProgrami(program, GL20.GL_LINK_STATUS));
        final String log = GLSMPrograms.glGetProgramInfoLog(program, 4096);
        assertTrue(log.contains("'shade'") && log.contains(sampler) && log.contains(instead), log);
        assertTrue(Failures.lastFailedLink().startsWith("Program " + program + " "), Failures::lastFailedLink);
        cell(0);
        assertPainted(0);
    }

    @Test
    void aDrawThatNeverSettlesThrowsAndLeavesTheNextOneItsState() {
        cell(0);
        final Object pipeline = Reflect.get(Reflect.get(GlRig.session().recorder(), "drawCall"), "pipeline");
        Reflect.set(pipeline, "evicted", true);
        try {
            Tex.scissor(0, 0, 3, 4);
            assertThrows(IllegalStateException.class, () -> cell(1));
        } finally {
            Reflect.set(pipeline, "evicted", false);
        }
        GLSMDraws.glDrawArrays(T, 2 * CELL, 3 * CELL);
        assertPainted(0, 2);
    }

    @Test
    void anotherContextGivesTheNameToAnotherBuffer() throws InterruptedException {
        cell(0);
        Worker.withContext("reuses", () -> {
            GLSMBuffers.glDeleteBuffers(cells);
            assertEquals(cells, buf.filled(Buf.words(new int[vertices().length])), "the freed name is given again");
            GLSMDraws.glFlush();
        }).join();
        cell(1);
        pointCells(GL11.GL_FLOAT);
        cell(2);
        assertPainted(0, 1);
    }

    @Test
    void anEvictedPipelineIsBuiltAgain() {
        cell(0);
        final Object pipeline = Reflect.get(Reflect.get(GlRig.session().recorder(), "drawCall"), "pipeline");
        final Object table = Reflect.get(Reflect.get(GlRig.session(), "pipelines"), "table");
        synchronized (table) {
            assertSame(pipeline, Reflect.<Map<Object, Object>>get(table, "entries").remove(Reflect.get(pipeline, "key")));
        }
        Reflect.set(pipeline, "evicted", true);
        cell(1);
        assertPainted(0, 1);
    }

    private static String shifted(int location) {
        return "layout(location = " + location + ") in vec2 shift;\n" + VERTEX.replace("cell.x", "(cell.x + shift.x)");
    }

    @Test
    void anArrayIsDrawnWithMoreProgramsThanItRemembers() {
        for (int i = 0; i < 6; i++) {
            GLSMPrograms.glUseProgram(programs.link(shifted(i + 1), WHITE));
            cell(i);
        }
        assertPainted(0, 1, 2, 3, 4, 5);
    }

    @Test
    void aDivisorCountsFromTheFirstInstance() {
        GLSMPrograms.glUseProgram(programs.link(shifted(1), WHITE));
        buf.bound(ARRAY, Buf.bits(1, 3, 5));
        GLSMVertexInput.glVertexAttribPointer(1, 1, GL11.GL_FLOAT, false, 0, 0L);
        GLSMVertexInput.glVertexAttribDivisor(1, 2);
        GLSMVertexInput.glEnableVertexAttribArray(1);
        GlRig.backend().drawElementsInstancedBaseVertexBaseInstance(T, CELL, UI, 0L, 4, 0, 0);
        GlRig.backend().drawElementsInstancedBaseVertexBaseInstance(T, CELL, UI, 0L, 1, 0, 2);
        assertPainted(1, 3, 5);
    }

    private static final int PART = 256;

    private int storing(String fragment) {
        return programs.link("#version 460 core\nlayout(std430, binding = 0) buffer Out { uint stored[]; };\n" + Draw.COVER_VS.replace("{ ", "{ stored[gl_VertexID] = 5u; "), fragment);
    }

    @Test
    void aPassThatStoresWaitsForTheTexelsOfThePassBefore() {
        final int storage = GL43.GL_SHADER_STORAGE_BUFFER;
        final int[] words = new int[2 * PART / Integer.BYTES];
        words[PART / Integer.BYTES] = 3;
        final int buffer = buf.filled(Buf.words(words));
        GLSMTextures.glBindTexture(GL31.GL_TEXTURE_BUFFER, tex.gen());
        GLSMTextures.glTexBufferRange(GL31.GL_TEXTURE_BUFFER, GL30.GL_R32UI, buffer, PART, PART);
        final int reads = storing("uniform usamplerBuffer texels;\nout vec4 color;\nvoid main() { color = vec4(texelFetch(texels, 0).r == 3u); }\n");
        final int stores = storing(WHITE);
        final Draw.Target next = draw.target(GL11.GL_RGBA8, CELLS, 4);
        target.bind();
        GLSMBuffers.glBindBufferRange(storage, 0, buffer, 0L, PART);
        draw.cover(reads);
        next.bind();
        GLSMBuffers.glBindBufferRange(storage, 0, buffer, PART, PART);
        draw.cover(stores);
        for (int vertex = 0; vertex < 3; vertex++) {
            words[vertex] = words[PART / Integer.BYTES + vertex] = 5;
        }
        assertArrayEquals(words, Buf.ints(buffer, words.length));
        assertPainted(IntStream.range(0, CELLS).toArray());
    }

    private static void drawWithBytesFrom(int mebibyte, int cell) {
        GLSMVertexInput.glVertexAttribPointer(1, 4, GL11.GL_BYTE, false, 1, (long) mebibyte << 20);
        GLSMDraws.glDrawElements(T, CELL, UI, (long) cell * CELL * Integer.BYTES);
    }

    @Test
    void theOldestConvertedCopiesAreDropped() {
        GLSMPrograms.glUseProgram(programs.link(shifted(1), WHITE));
        GLSMBuffers.glBindBuffer(ARRAY, buf.filled(BufferUtils.createByteBuffer(5 << 20)));
        GLSMVertexInput.glEnableVertexAttribArray(1);
        for (int mebibyte = 0; mebibyte < 5; mebibyte++) {
            drawWithBytesFrom(mebibyte, mebibyte);
        }
        final Object[] copies = Reflect.get(Reflect.get(Reflect.get(GlRig.session().recorder(), "vertexInputs"), "conversion"), "copies");
        assertTrue(Arrays.stream(copies).filter(Objects::nonNull).count() < 4);
        assertPainted(0, 1, 2, 3, 4);
    }

    @ParameterizedTest
    @ValueSource(strings = {"constants", "zeros", "zeros past the end"})
    void whatNoBufferHoldsIsWrittenAgainInEachRecording(String values) {
        GLSMPrograms.glUseProgram(programs.link(shifted(1), WHITE));
        if (!values.equals("constants")) {
            GLSMBuffers.glBindBuffer(ARRAY, values.equals("zeros") ? buf.gen() : cells);
            GLSMVertexInput.glVertexAttribPointer(1, 2, GL11.GL_FLOAT, false, 0, values.equals("zeros") ? 0L : 1L << 20);
            GLSMVertexInput.glEnableVertexAttribArray(1);
        }
        final StreamingRing.Slice slice = Reflect.get(Reflect.get(GlRig.session().recorder(), "vertexInputs"), values.split(" ")[0]);
        cell(0);
        final long before = slice.address();
        GLSMDraws.glFlush();
        cell(1);
        assertNotEquals(before, slice.address());
        assertPainted(0, 1);
    }

    @Test
    void aLongRecordingIsSubmittedAndGoesOn() {
        cell(0);
        final long before = GlRig.submits();
        Reflect.set(GlRig.session().recorder().recorder, "work", Reflect.<Integer>getStatic(Recorder.class, "MAX_COMMANDS_PER_SUBMIT") - 2);
        cell(1);
        cell(2);
        assertEquals(before, GlRig.submits());
        cell(3);
        assertEquals(before + 1L, GlRig.submits());
        cell(4);
        assertEquals(before + 1L, GlRig.submits());
        assertPainted(0, 1, 2, 3, 4);
    }
}
