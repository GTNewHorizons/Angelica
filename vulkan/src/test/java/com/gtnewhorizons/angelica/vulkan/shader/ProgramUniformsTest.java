package com.gtnewhorizons.angelica.vulkan.shader;

import com.gtnewhorizons.angelica.glsm.shader.ShaderType;
import com.gtnewhorizons.angelica.glsm.testutil.Reflect;
import com.gtnewhorizons.angelica.spirv.link.StageProgram;
import com.gtnewhorizons.angelica.spirv.link.UniformMemberInfo;
import com.gtnewhorizons.angelica.vulkan.device.TestCaps;
import com.gtnewhorizons.angelica.vulkan.frame.RecordingEpochs;
import com.gtnewhorizons.angelica.vulkan.memory.Allocations;
import com.gtnewhorizons.angelica.vulkan.memory.FakeTimeline;
import com.gtnewhorizons.angelica.vulkan.memory.Memory;
import com.gtnewhorizons.angelica.vulkan.memory.MemoryClass;
import com.gtnewhorizons.angelica.vulkan.memory.StreamingRing;
import com.gtnewhorizons.angelica.vulkan.sync.TimelineView;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.lwjgl.opengl.GL11;
import org.lwjgl.system.MemoryUtil;

import java.nio.ByteBuffer;
import java.nio.FloatBuffer;
import java.nio.IntBuffer;
import java.util.ArrayList;
import java.util.List;
import java.util.function.ToIntBiFunction;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ProgramUniformsTest {

    private static final String VERTEX = """
        #version 460 core
        uniform float f;
        uniform vec3 v;
        uniform int i;
        uniform uint u;
        uniform bool flag;
        uniform bvec2 flags;
        struct Switch { float level; bool on[2]; };
        uniform Switch switches[2];
        uniform float a[3];
        uniform float after_a;
        uniform ivec2 ints[2];
        uniform mat3 m;
        uniform mat2 mats[2];
        uniform sampler2D tex[2];
        uniform sampler2D one[1];
        uniform sampler2D single;
        uniform float shared_value;
        void main() {
            gl_Position = vec4(f + v.x + float(i) + float(u) + a[2] + after_a + float(ints[1].x) + m[1][1] + mats[1][0].x + shared_value + (flag && flags.x && switches[1].on[1] ? 1.0 : 0.0))
                + texture(tex[0], vec2(0)) + texture(tex[1], vec2(0)) + texture(one[0], vec2(0)) + texture(single, vec2(0));
        }
        """;
    private static final String FRAGMENT = """
        #version 460 core
        uniform float shared_value;
        layout(location = 0) out vec4 color;
        void main() { color = vec4(shared_value); }
        """;

    private static final class Ring implements Memory, StreamingRing.Host {
        final List<ByteBuffer> memory = new ArrayList<>();
        final StreamingRing ring = new StreamingRing(this, MemoryClass.UNIFORMS, this, 256);
        final RecordingEpochs epochs = new RecordingEpochs();

        @Override
        public Allocations.Buffer allocate(long size, MemoryClass memClass) {
            final ByteBuffer buffer = MemoryUtil.memAlloc((int) size);
            memory.add(buffer);
            return new Allocations.Buffer(memory.size(), memory.size(), MemoryUtil.memAddress(buffer), size, memClass, 0);
        }

        @Override
        public void free(Allocations.Buffer buffer) {}

        @Override
        public long createTexelView(long buffer, int format, int usage, long offset, long range) {
            throw new AssertionError();
        }

        @Override
        public void destroyTexelView(long view) {
            throw new AssertionError();
        }

        @Override
        public void requestFlush() {}
        @Override
        public void waitFor(long point) {}

        @Override
        public TimelineView timeline() {
            return new FakeTimeline();
        }
    }

    private final Ring ring = new Ring();
    private final LinkHarness harness = new LinkHarness(TestCaps.without());
    private ProgramExecutable program;
    private ProgramUniforms uniforms;

    @BeforeEach
    void link() {
        harness.link(harness.program(ShaderType.VERTEX, VERTEX, ShaderType.FRAGMENT, FRAGMENT));
        program = harness.executable;
        uniforms = ProgramUniforms.allocate(program);
    }

    @AfterEach
    void release() {
        uniforms.free();
        ring.memory.forEach(MemoryUtil::memFree);
        harness.close();
    }

    private int location(String name) {
        return program.nameToLocation.getInt(name);
    }

    private StreamingRing.Slice upload(ShaderType stage) {
        return uniforms.upload(stage, ring.ring, ring.epochs);
    }

    private int[] words(ShaderType stage, String name, int count) {
        final UniformMemberInfo info = program.stages[stage.ordinal()].infoBySlot[location(name)];
        final long address = upload(stage).address() + info.offset();
        final int[] out = new int[count];
        for (int i = 0; i < count; i++) {
            out[i] = MemoryUtil.memGetInt(address + i * 4L);
        }
        return out;
    }

    private static int[] bits(float... values) {
        final int[] out = new int[values.length];
        for (int i = 0; i < values.length; i++) {
            out[i] = Float.floatToRawIntBits(values[i]);
        }
        return out;
    }

    static Stream<Arguments> initializers() {
        return Stream.of(
            Arguments.of("bvec3 x = bvec3(true, false, true)", "x.z", new int[] {1, 0, 1}),
            Arguments.of("float x[] = float[](1.0, 2.0)", "x[1]", bits(1, 0, 0, 0, 2)),
            Arguments.of("mat2 x[2] = mat2[](mat2(1.0), mat2(2.0))", "x[1][1].y", bits(1, 0, 0, 0, 0, 1, 0, 0, 2, 0, 0, 0, 0, 2)),
            Arguments.of("double x = 2.0lf", "x", new int[] {0, 0}));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("initializers")
    void anInitializerIsTheFirstValueInEveryStage(String declaration, String read, int[] words) {
        final String uniform = "#version 460 core\nuniform " + declaration + ";\n";
        try (LinkHarness h = new LinkHarness(TestCaps.without())) {
            h.link(h.program(ShaderType.VERTEX, uniform + "void main() { gl_Position = vec4(" + read + "); }\n", ShaderType.FRAGMENT, uniform + "out vec4 color;\nvoid main() { color = vec4(" + read + "); }\n"));
            final ProgramUniforms initial = ProgramUniforms.allocate(h.executable);
            try {
                for (StageProgram stage : List.of(h.executable.vertex, h.executable.fragment)) {
                    final long address = initial.upload(stage.type, ring.ring, ring.epochs).address() + stage.infoBySlot[h.executable.nameToLocation.getInt("x")].offset();
                    final int[] got = new int[words.length];
                    for (int i = 0; i < got.length; i++) {
                        got[i] = MemoryUtil.memGetInt(address + i * 4L);
                    }
                    assertArrayEquals(words, got, stage.type.name());
                }
            } finally {
                initial.free();
            }
        }
    }

    @Test
    void aValueReachesEveryStageThatDeclaresIt() {
        assertEquals(GL11.GL_NO_ERROR, uniforms.uniform1f(location("shared_value"), 2.5f));
        assertArrayEquals(bits(2.5f), words(ShaderType.VERTEX, "shared_value", 1));
        assertArrayEquals(bits(2.5f), words(ShaderType.FRAGMENT, "shared_value", 1));
    }

    private static Arguments bools(String name, String uniform, ToIntBiFunction<ProgramUniforms, Integer> set, int... stored) {
        return Arguments.of(name, uniform, set, stored);
    }

    static Stream<Arguments> bools() {
        return Stream.of(
            bools("negative zero", "flag", (p, l) -> p.uniform1f(l, -0f), 0),
            bools("a vector", "flags", (p, l) -> p.uniform2f(l, 0f, Float.NaN), 0, 1),
            bools("an array in an array of structures", "switches[1].on", (p, l) -> p.uniform1f(l + 1, -3f), 0, 1));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("bools")
    void aBoolIsStoredAsZeroOrOne(String name, String uniform, ToIntBiFunction<ProgramUniforms, Integer> set, int[] stored) {
        assertEquals(GL11.GL_NO_ERROR, set.applyAsInt(uniforms, location(uniform)));
        assertArrayEquals(stored, uniform.startsWith("switches") ? elements(uniform, 2, 1) : words(ShaderType.VERTEX, uniform, stored.length));
    }

    @Test
    void aWriteStopsAtTheEndOfItsArray() {
        uniforms.uniform1f(location("after_a"), 7f);
        assertEquals(GL11.GL_NO_ERROR, uniforms.uniformfv(location("a") + 1, 1, FloatBuffer.wrap(new float[] {9f, 1f, 2f, 3f, 4f}).position(1)));
        assertArrayEquals(bits(0f, 1f, 2f), elements("a", 3, 1));
        assertArrayEquals(bits(7f), words(ShaderType.VERTEX, "after_a", 1));
        assertEquals(GL11.GL_NO_ERROR, uniforms.uniformiv(location("ints"), 2, IntBuffer.wrap(new int[] {1, 2, 3, 4, 5, 6}), 16));
        assertArrayEquals(new int[] {1, 2, 3, 4}, elements("ints", 2, 2));
        assertEquals(GL11.GL_NO_ERROR, uniforms.uniformMatrixfv(location("mats") + 1, 2, false, FloatBuffer.wrap(new float[] {1, 2, 3, 4, 5, 6, 7, 8})));
        assertArrayEquals(bits(0, 0, 0, 0, 0, 0, 1, 2, 0, 0, 3, 4), elements("mats", 2, 6));
    }

    private int[] elements(String name, int count, int words) {
        final int stride = program.vertex.infoBySlot[location(name)].arrayStride() / 4;
        final int[] all = words(ShaderType.VERTEX, name, (count - 1) * stride + words);
        final int[] out = new int[count * words];
        for (int e = 0; e < count; e++) {
            System.arraycopy(all, e * stride, out, e * words, words);
        }
        return out;
    }

    @Test
    void aSamplerArrayOfOneTakesACountAboveOne() {
        assertEquals(GL11.GL_NO_ERROR, uniforms.uniformiv(location("one"), 1, IntBuffer.wrap(new int[] {4, 5}), 16));
        assertArrayEquals(new int[] {4}, program.unitsAt(location("one")));
    }

    @Test
    void twoRecordersTakingTurnsEachGetTheirOwnRing() {
        final Ring other = new Ring();
        try {
            for (int turn = 0; turn < 2; turn++) {
                for (Ring r : List.of(ring, other)) {
                    final long at = uniforms.upload(ShaderType.VERTEX, r.ring, r.epochs).address();
                    assertTrue(r.memory.stream().anyMatch(b -> at >= MemoryUtil.memAddress(b) && at < MemoryUtil.memAddress(b) + b.capacity()));
                }
            }
        } finally {
            other.memory.forEach(MemoryUtil::memFree);
        }
    }

    @Test
    void valuesAreReadBackAsGlConvertsThem() {
        Reflect.<ByteBuffer[]>get(uniforms, "blocks")[ShaderType.VERTEX.ordinal()].putInt(program.vertex.infoBySlot[location("u")].offset(), -1);
        uniforms.uniform1i(location("tex") + 1, 6, 16);
        uniforms.uniformfv(location("a"), 1, new float[] {0f, -2.5f, 2.5f});
        final FloatBuffer wide = FloatBuffer.allocate(1);
        uniforms.getfv(location("u"), wide);
        assertEquals(4294967295f, wide.get(0));
        final int[] locations = {location("u"), location("tex") + 1, location("a") + 1, location("a") + 2};
        final IntBuffer ints = IntBuffer.allocate(locations.length);
        for (int i = 0; i < locations.length; i++) {
            assertEquals(GL11.GL_NO_ERROR, uniforms.getiv(locations[i], ints.slice(i, 1)));
        }
        assertArrayEquals(new int[] {-1, 6, -3, 3}, ints.array());
    }

    @Test
    void aReadThatCannotBeAnsweredWritesNothing() {
        final FloatBuffer floats = FloatBuffer.wrap(new float[] {7f, 7f});
        final IntBuffer ints = IntBuffer.wrap(new int[] {7});
        assertEquals(GL11.GL_INVALID_OPERATION, uniforms.getfv(-1, floats));
        assertEquals(GL11.GL_INVALID_OPERATION, uniforms.getiv(program.uniformSlotCount, ints));
        assertEquals(GL11.GL_INVALID_OPERATION, uniforms.getfv(location("v"), floats));
        assertArrayEquals(new float[] {7f, 7f}, floats.array());
        assertArrayEquals(new int[] {7}, ints.array());
    }
}
