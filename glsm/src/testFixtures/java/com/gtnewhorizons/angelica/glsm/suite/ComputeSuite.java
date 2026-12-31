package com.gtnewhorizons.angelica.glsm.suite;

import com.gtnewhorizons.angelica.glsm.GLSMBlend;
import com.gtnewhorizons.angelica.glsm.GLSMBuffers;
import com.gtnewhorizons.angelica.glsm.GLSMDraws;
import com.gtnewhorizons.angelica.glsm.GLSMEnable;
import com.gtnewhorizons.angelica.glsm.GLSMFramebuffer;
import com.gtnewhorizons.angelica.glsm.GLSMPrograms;
import com.gtnewhorizons.angelica.glsm.GLSMQueries;
import com.gtnewhorizons.angelica.glsm.GLSMRasterizer;
import com.gtnewhorizons.angelica.glsm.GLSMTextures;
import com.gtnewhorizons.angelica.glsm.GLSMVertexInput;
import com.gtnewhorizons.angelica.glsm.GlTestSupport;
import com.gtnewhorizons.angelica.glsm.RenderSystem;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL12;
import org.lwjgl.opengl.GL13;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL21;
import org.lwjgl.opengl.GL30;
import org.lwjgl.opengl.GL31;
import org.lwjgl.opengl.GL32;
import org.lwjgl.opengl.GL40;
import org.lwjgl.opengl.GL42;
import org.lwjgl.opengl.GL43;
import org.lwjgl.opengl.GL44;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.Arrays;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import java.util.stream.Stream;

import static com.gtnewhorizons.angelica.glsm.suite.Draw.COVER_VS;
import static com.gtnewhorizons.angelica.glsm.suite.Programs.dispatch;
import static com.gtnewhorizons.angelica.glsm.suite.Programs.location;
import static com.gtnewhorizons.angelica.glsm.suite.Tex.WHITE;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

public abstract class ComputeSuite extends GlSuite {

    private static final int SSBO = GL43.GL_SHADER_STORAGE_BUFFER;
    private static final int INDIRECT = GL43.GL_DISPATCH_INDIRECT_BUFFER;
    private static final int VOLUME = GL12.GL_TEXTURE_3D;
    private static final int LAYERS = GL30.GL_TEXTURE_2D_ARRAY;
    private static final int TB = GL31.GL_TEXTURE_BUFFER;
    private static final int R32UI = GL30.GL_R32UI;
    private static final int RED = GL30.GL_RED_INTEGER;
    private static final int UINT = GL11.GL_UNSIGNED_INT;
    private static final int WIDTH = 8;
    private static final int HEIGHT = 4;
    private static final int TEXELS = WIDTH * HEIGHT;

    private static final String V430 = "#version 430 core\n";
    private static final String GROUP = "layout(local_size_x = 1) in;\n";
    private static final String IMAGE_GROUP = "layout(local_size_x = 8, local_size_y = 4) in;\n";
    private static final String ADD = GROUP + "layout(std430, binding = 0) buffer Out { uint sum; };\nvoid main() { atomicAdd(sum, 1u); }\n";

    @BeforeEach
    final void needsCompute() {
        require(Need.COMPUTE);
    }

    private int storage(int point, int... words) {
        return buf.boundAt(SSBO, point, words);
    }

    private static void image(int unit, int texture, boolean layered, int format) {
        GLSMTextures.glBindImageTexture(unit, texture, 0, layered, 0, GL15.GL_READ_WRITE, format);
    }

    private static String shows(String declarations, String expression) {
        return V430 + declarations + "\nout vec4 color;\nvoid main() { ivec2 p = ivec2(gl_FragCoord.xy); color = " + expression + "; }\n";
    }

    private int covering(String declarations, String expression) {
        return programs.link(COVER_VS, shows(declarations, expression));
    }

    private int target(int width, int height) {
        final int color = tex.black(GL11.GL_RGBA8, width, height);
        tex.fbo(GL30.GL_FRAMEBUFFER, Tex.C0, color);
        GLSMRasterizer.glViewport(0, 0, width, height);
        draw.array();
        return color;
    }

    private int zeroVolume(int internalFormat, int width, int height, int depth, int format, int type, int words) {
        final int texture = tex.texture(VOLUME);
        Tex.image3D(VOLUME, internalFormat, width, height, depth, format, type, new int[words]);
        return texture;
    }

    /** Of a volume or 2D array with a dispatch, because SDL GPU's glGetTexImage has the first image only. */
    private int[] layers(int target, int texture, int level, int width, int height, int depth) {
        final int out = storage(7, new int[width * height * depth]);
        GLSMTextures.glBindTexture(target, texture);
        dispatch(programs.compute(GROUP + "layout(binding = 0) uniform usampler" + (target == VOLUME ? "3D" : "2DArray") + " tex;\nlayout(std430, binding = 7) writeonly buffer Out { uint values[]; };\n"
            + "void main() { ivec3 p = ivec3(gl_GlobalInvocationID); values[p.x + " + width + " * (p.y + " + height + " * p.z)] = texelFetch(tex, p, " + level + ").r; }\n"), width, height, depth);
        return Buf.ints(out, width * height * depth);
    }

    private static int[] uints(int texture) {
        return Buf.ints(Tex.level(GL11.GL_TEXTURE_2D, texture, 0, RED, UINT, TEXELS * 4));
    }

    private static int[] sequence(int count, int first) {
        return Tex.texels(count, 1, (x, y) -> first + x);
    }

    @Test
    void eachGroupRunsOnceInEachDirection() {
        final int out = storage(0, new int[8 * 9 * 10]);
        dispatch(programs.compute("""
            layout(local_size_x = 4, local_size_y = 3, local_size_z = 2) in;
            layout(std430, binding = 0) writeonly buffer Out { uint values[]; };
            void main() {
                uvec3 p = gl_GlobalInvocationID;
                uvec3 size = gl_NumWorkGroups * gl_WorkGroupSize;
                values[p.x + size.x * (p.y + size.y * p.z)] = 1u + p.x + 100u * p.y + 10000u * p.z;
            }
            """), 2, 3, 5);
        assertArrayEquals(Tex.texels(8, 9 * 10, (x, y) -> 1 + x + 100 * (y % 9) + 10000 * (y / 9)), Buf.ints(out, 8 * 9 * 10));
    }

    private static final String COUNT = "layout(local_size_x = 64) in;\nlayout(std430, binding = 0) writeonly buffer Out { uint values[]; };\nvoid main() { values[gl_GlobalInvocationID.x] = 1u + gl_GlobalInvocationID.x; }\n";

    @Test
    void anArrayIsAsLongAsItsBuffer() {
        storage(0, new int[7]);
        final int out = storage(1, 0);
        dispatch(programs.compute(GROUP + "layout(std430, binding = 0) readonly buffer In { uint values[]; };\nlayout(std430, binding = 1) writeonly buffer Out { int count; };\nvoid main() { count = values.length(); }\n"), 1, 1, 1);
        assertArrayEquals(new int[] {7}, Buf.ints(out, 1));
    }

    @Test
    void whatIsDeclaredAndNotUsedNeedsNothing() {
        final int out = storage(0, 0);
        dispatch(programs.compute(GROUP + """
            uniform samplerBuffer texels;
            layout(rgba8) uniform imageBuffer texelImage;
            layout(rgba8) uniform image2D image;
            layout(std430, binding = 1) buffer Unused { uint data[]; } storage;
            layout(std430, binding = 0) buffer Out { uint value; };
            vec4 unused() { storage.data[0] = 1u; return texelFetch(texels, 0) + imageLoad(texelImage, 0) + imageLoad(image, ivec2(0)); }
            void main() { value = 3u; }
            """), 1, 1, 1);
        assertEquals(3, Buf.ints(out, 1)[0]);
    }

    private static final String COUNTER = GROUP + "layout(binding = 0, offset = 0) uniform atomic_uint counter;\nlayout(std430, binding = 0) buffer Out { uint value; };\n";

    private static int counted(int program, int out) {
        dispatch(program, 1, 1, 1);
        GLSMBuffers.glMemoryBarrier(GL42.GL_ALL_BARRIER_BITS);
        return Buf.ints(out, 1)[0];
    }

    @Test
    void anAtomicCounterStartsAtItsOffsetAndFollowsItsBuffer() {
        final int first = GLSMQueries.glGetInteger(GL43.GL_SHADER_STORAGE_BUFFER_OFFSET_ALIGNMENT) / 4;
        final int out = storage(0, 0);
        final int counters = buf.filled(Buf.words(sequence(first + 2, 10)));
        final int program = programs.compute(COUNTER + "void main() { value = atomicCounterIncrement(counter); }\n");
        GLSMBuffers.glBindBufferRange(GL42.GL_ATOMIC_COUNTER_BUFFER, 0, counters, first * 4L, 4);
        for (int i = 0; i < 2; i++) assertEquals(10 + first + i, counted(program, out));
        Buf.write(counters, first * 4L, Buf.words(77));
        assertEquals(77, counted(program, out));
        final int[] expected = sequence(first + 2, 10);
        expected[first] = 78;
        assertArrayEquals(expected, Buf.ints(counters, first + 2));
    }

    @Test
    void aCounterThatIsOnlyReadLeavesTheBufferToTheOtherBlock() {
        final int out = storage(0, 0);
        final int counters = storage(1, 5, 6);
        GLSMBuffers.glBindBufferRange(GL42.GL_ATOMIC_COUNTER_BUFFER, 0, counters, 0L, 4);
        assertEquals(5, counted(programs.compute(COUNTER + "layout(std430, binding = 1) buffer Same { uint data[]; } same;\nvoid main() { value = atomicCounter(counter); same.data[1] = 9u; }\n"), out));
        assertArrayEquals(new int[] {5, 9}, Buf.ints(counters, 2));
    }

    @ParameterizedTest(name = "{0} bytes")
    @ValueSource(ints = {256, 4096})
    void aRangeBindingWritesOnlyTheRange(int bytes) {
        final int first = GLSMQueries.glGetInteger(GL43.GL_SHADER_STORAGE_BUFFER_OFFSET_ALIGNMENT) / 4;
        final int out = buf.filled(Buf.words(new int[first + 128]));
        GLSMBuffers.glBindBufferRange(SSBO, 0, out, first * 4L, bytes);
        dispatch(programs.compute(GROUP + "layout(std430, binding = 0) writeonly buffer Out { uint values[]; };\nvoid main() { for (int i = 0; i < values.length(); i++) values[i] = 1u + uint(i); }\n"), 1, 1, 1);
        assertArrayEquals(Tex.texels(first + 128, 1, (x, y) -> x >= first && x < first + Math.min(bytes / 4, 128) ? 1 + x - first : 0), Buf.ints(out, first + 128));
    }

    @ParameterizedTest(name = "{0}, {1}, {2}")
    @CsvSource({"0, 1, 1", "1, 0, 1", "1, 1, 0"})
    void aCountOfZeroDoesNothing(int x, int y, int z) {
        final int out = storage(0, new int[64]);
        dispatch(programs.compute(COUNT), x, y, z);
        assertArrayEquals(new int[64], Buf.ints(out, 64));
    }

    private static int limit(int dimension) {
        return GLSMQueries.glGetInteger(GL43.GL_MAX_COMPUTE_WORK_GROUP_COUNT, dimension);
    }

    @ParameterizedTest(name = "dimension {0}")
    @ValueSource(ints = {0, 1, 2})
    void asManyGroupsAsTheLimitAreAllowed(int dimension) {
        final int limit = limit(dimension);
        assumeTrue(limit <= 1 << 16, () -> limit + " groups are too many to run them all");
        final int out = storage(0, 0);
        dispatch(programs.compute(ADD), dimension == 0 ? limit : 1, dimension == 1 ? limit : 1, dimension == 2 ? limit : 1);
        assertEquals(limit, Buf.ints(out, 1)[0]);
    }

    private static Arguments direct(String name, int error, int x, int y, int z) {
        return Arguments.of(name, error, (Consumer<ComputeSuite>) s -> GLSMPrograms.glDispatchCompute(x < 0 ? x : x == 0 ? limit(0) + 1 : x, y == 0 ? limit(1) + 1 : y, z == 0 ? limit(2) + 1 : z));
    }

    private static Arguments indirect(String name, int error, long offset, Runnable change) {
        return Arguments.of(name, error, (Consumer<ComputeSuite>) s -> {
            s.buf.bound(INDIRECT, 1, 1, 1, 1);
            change.run();
            RenderSystem.dispatchComputeIndirect(offset);
        });
    }

    static Stream<Arguments> errors() {
        final int value = GL11.GL_INVALID_VALUE;
        final int operation = GL11.GL_INVALID_OPERATION;
        return Stream.of(
            Arguments.of("no program", operation, (Consumer<ComputeSuite>) s -> dispatch(0, 1, 1, 1)),
            Arguments.of("a program without a compute shader", operation, (Consumer<ComputeSuite>) s -> dispatch(s.covering("", "vec4(1.0)"), 1, 1, 1)),
            direct("too many groups in x", value, 0, 1, 1),
            direct("too many groups in y", value, 1, 0, 1),
            direct("too many groups in z", value, 1, 1, 0),
            direct("a negative count is a large one", value, -1, 1, 1),
            indirect("indirect, offset 2", value, 2L, () -> {}),
            indirect("indirect, negative offset", value, -4L, () -> {}),
            indirect("indirect, no buffer", operation, 0L, () -> GLSMBuffers.glBindBuffer(INDIRECT, 0)),
            indirect("indirect, mapped", operation, 0L, () -> GLSMBuffers.glMapBufferRange(INDIRECT, 0L, 4L, GL30.GL_MAP_WRITE_BIT)),
            indirect("indirect, past the end", operation, 8L, () -> {}));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("errors")
    void anErrorDispatchesNothing(String name, int expected, Consumer<ComputeSuite> call) {
        final int out = storage(0, 0);
        GLSMPrograms.glUseProgram(programs.compute(ADD));
        GlState.assertError(expected, () -> call.accept(this), name);
        assertEquals(0, Buf.ints(out, 1)[0]);
    }

    private static final String SEEN = GROUP + """
        layout(std430, binding = 1) buffer Seen { uint invocations; uint x; uint y; uint z; };
        void main() { atomicAdd(invocations, 1u); x = gl_NumWorkGroups.x; y = gl_NumWorkGroups.y; z = gl_NumWorkGroups.z; }
        """;

    @Test
    void anIndirectDispatchRunsWhatTheBufferHas() {
        final int seen = storage(1, new int[4]);
        final int counts = storage(0, 9, 1, 1, 1);
        final int run = programs.compute(SEEN);
        GLSMBuffers.glBindBuffer(INDIRECT, counts);
        GLSMPrograms.glUseProgram(run);
        RenderSystem.dispatchComputeIndirect(4L);
        GLSMBuffers.glBufferSubData(INDIRECT, 4L, Buf.words(2, 2));
        RenderSystem.dispatchComputeIndirect(4L);
        assertArrayEquals(new int[] {1 + 4, 2, 2, 1}, Buf.ints(seen, 4), "written by the CPU");
        dispatch(programs.compute(GROUP + "layout(std430, binding = 0) buffer Counts { uint pad; uint x; uint y; uint z; };\nvoid main() { x = 3u; y = 2u; z = 5u; }\n"), 1, 1, 1);
        GLSMBuffers.glMemoryBarrier(GL42.GL_COMMAND_BARRIER_BIT);
        GLSMPrograms.glUseProgram(run);
        RenderSystem.dispatchComputeIndirect(4L);
        assertArrayEquals(new int[] {5 + 30, 3, 2, 5}, Buf.ints(seen, 4), "written by a dispatch");
    }

    @Test
    void aDispatchReadsItsGroupCountFromABufferItAlsoWrites() {
        final int counts = storage(0, 0, 1, 2, 1);
        GLSMPrograms.glUseProgram(programs.compute(GROUP + """
            layout(std430, binding = 0) buffer Counts { uint invocations; uint x; uint y; uint z; };
            void main() {
                atomicAdd(invocations, 1u);
                if (gl_WorkGroupID == uvec3(0u)) { x = gl_NumWorkGroups.x + 1u; y = gl_NumWorkGroups.y + 2u; }
            }
            """));
        GLSMBuffers.glBindBuffer(INDIRECT, counts);
        for (int i = 0; i < 3; i++) {
            RenderSystem.dispatchComputeIndirect(4L);
            GLSMBuffers.glMemoryBarrier(GL42.GL_COMMAND_BARRIER_BIT | GL43.GL_SHADER_STORAGE_BARRIER_BIT);
        }
        assertArrayEquals(new int[] {2 + 2 * 4 + 3 * 6, 4, 8, 1}, Buf.ints(counts, 4));
    }

    @Test
    void aPersistentlyMappedBufferHasTheGroupCounts() {
        final int flags = GL30.GL_MAP_WRITE_BIT | GL44.GL_MAP_PERSISTENT_BIT | GL44.GL_MAP_COHERENT_BIT;
        final int out = storage(0, 0);
        require(Need.BUFFER_STORAGE);
        GLSMBuffers.glBindBuffer(INDIRECT, buf.gen());
        GLSMBuffers.glBufferStorage(INDIRECT, 12L, flags);
        GLSMBuffers.glMapBufferRange(INDIRECT, 0L, 12L, flags).put(Buf.words(3, 1, 2));
        GLSMPrograms.glUseProgram(programs.compute(ADD));
        RenderSystem.dispatchComputeIndirect(0L);
        assertEquals(6, Buf.ints(out, 1)[0]);
    }

    enum Change { UNIFORM_BUFFER, UNIFORM, STORAGE_BUFFER }

    @ParameterizedTest(name = "{0}")
    @EnumSource(Change.class)
    void eachDispatchSeesTheChangeBeforeIt(Change change) {
        final int program = programs.compute(GROUP + """
            layout(std140, binding = 1) uniform Params { uint value; };
            layout(std430, binding = 1) readonly buffer Added { uint added; };
            layout(std430, binding = 0) buffer Out { uint next; uint values[3]; };
            uniform int loose;
            void main() { values[next++] = value + added + uint(loose); }
            """);
        final int out = storage(0, new int[4]);
        final int added = storage(1, 0, 0, 0, 0);
        final int ubo = GL31.GL_UNIFORM_BUFFER;
        GLSMBuffers.glBindBufferBase(ubo, 1, buf.gen());
        GLSMBuffers.glBufferData(ubo, Buf.words(0, 0, 0, 0), GL15.GL_DYNAMIC_DRAW);
        GLSMPrograms.glUseProgram(program);
        for (int i = 1; i < 4; i++) {
            if (change == Change.UNIFORM) GLSMPrograms.glUniform1i(location(program, "loose"), i * 10);
            else if (change == Change.UNIFORM_BUFFER) GLSMBuffers.glBufferSubData(ubo, 0L, Buf.words(i * 10, 0, 0, 0));
            else Buf.write(added, 0L, Buf.words(i * 10, 0, 0, 0));
            GLSMPrograms.glDispatchCompute(1, 1, 1);
            GLSMBuffers.glMemoryBarrier(GL43.GL_SHADER_STORAGE_BARRIER_BIT);
        }
        assertArrayEquals(new int[] {3, 10, 20, 30}, Buf.ints(out, 4));
        Buf.write(out, 0L, Buf.words(1, 2, 3, 4));
        assertArrayEquals(new int[] {1, 2, 3, 4}, Buf.ints(out, 4), "a write after the dispatches");
    }

    @Test
    void aDispatchHasTheDefaultsOfItsUniforms() {
        final int out = storage(0, 0);
        dispatch(programs.compute(GROUP + "uniform ivec2 terms = ivec2(-3, 10);\nuniform uint factor = 6u;\nlayout(std430, binding = 0) buffer Out { int result; };\nvoid main() { result = (terms.x + terms.y) * int(factor); }\n"), 1, 1, 1);
        assertEquals(42, Buf.ints(out, 1)[0]);
    }

    @Test
    void aProgramLinkedAgainWhileItIsUsedRunsItsNewShader() {
        final int first = GlTestSupport.compile(GL43.GL_COMPUTE_SHADER, V430 + ADD.replace("1u", "7u"));
        final int second = GlTestSupport.compile(GL43.GL_COMPUTE_SHADER, V430 + ADD.replace("1u", "1000u"));
        final int program = programs.own(GlTestSupport.linkKeeping(first));
        final int out = storage(0, 0);
        dispatch(program, 1, 1, 1);
        GLSMPrograms.glDetachShader(program, first);
        GLSMPrograms.glLinkProgram(program);
        assertEquals(GL11.GL_FALSE, GLSMPrograms.glGetProgrami(program, GL20.GL_LINK_STATUS), "without a shader");
        GLSMPrograms.glDispatchCompute(2, 1, 1);
        GLSMPrograms.glAttachShader(program, second);
        GLSMPrograms.glLinkProgram(program);
        GLSMPrograms.glDispatchCompute(1, 1, 1);
        GLSMPrograms.glDeleteShader(first);
        GLSMPrograms.glDeleteShader(second);
        assertEquals(7 + 2 * 7 + 1000, Buf.ints(out, 1)[0]);
    }

    @Test
    void aDispatchSeesTheClearBeforeIt() {
        final int color = target(8, 4);
        final int out = storage(0, 0);
        Tex.clear(Tex.FIRST);
        GLSMTextures.glBindTexture(GL11.GL_TEXTURE_2D, color);
        dispatch(programs.compute(GROUP + "layout(binding = 0) uniform sampler2D tex;\nlayout(std430, binding = 0) buffer Out { uint texel; };\nvoid main() { texel = packUnorm4x8(texelFetch(tex, ivec2(7, 3), 0)); }\n"), 1, 1, 1);
        assertEquals(Tex.hex(Tex.FIRST), Tex.hex(Buf.ints(out, 1)[0]));
    }

    @Test
    void aDrawAfterADispatchHasTheStateSetBeforeIt() {
        target(8, 4);
        final int out = storage(0, 0);
        final int white = covering("", "vec4(1.0)");
        Tex.scissor(0, 0, 1, 1);
        draw.cover(white);
        Tex.scissor(5, 1, 2, 3);
        dispatch(programs.compute(ADD), 1, 1, 1);
        draw.cover(white);
        Tex.assertTexels(8, (x, y) -> x == 0 && y == 0 || x >= 5 && x < 7 && y >= 1 ? WHITE : 0, Tex.readRgba(0, 0, 8, 4), "drawn");
        assertEquals(1, Buf.ints(out, 1)[0]);
    }

    @ParameterizedTest(name = "with a geometry shader: {0}")
    @ValueSource(booleans = {false, true})
    void everyGraphicsStageCountsIntoOneBuffer(boolean geometry) {
        if (geometry) require(Need.GEOMETRY);
        final String block = "layout(std430, binding = 2) buffer Counters { uint vertices; uint primitives; uint fragments; } counters;\n";
        target(4, 4);
        final int counters = storage(2, 0, 0, 0);
        GLSMPrograms.glUseProgram(programs.link(
            V430 + block + "void main() { atomicAdd(counters.vertices, 1u); gl_Position = vec4((vec2(gl_VertexID % 4, gl_VertexID / 4) + 0.5) / 2.0 - 1.0, 0.0, 1.0); }\n", !geometry ? null
            : V430 + "layout(points) in;\nlayout(points, max_vertices = 1) out;\n" + block + "void main() { atomicAdd(counters.primitives, 1u); gl_Position = gl_in[0].gl_Position; EmitVertex(); }\n",
            V430 + block + "out vec4 color;\nvoid main() { atomicAdd(counters.fragments, 1u); color = vec4(1.0); }\n"));
        GLSMDraws.glDrawArrays(GL11.GL_POINTS, 0, 16);
        GLSMBuffers.glMemoryBarrier(GL42.GL_BUFFER_UPDATE_BARRIER_BIT);
        final int[] counted = Buf.ints(counters, 3);
        // GL may run a vertex shader more than once for a vertex.
        assertTrue(counted[0] >= 16, () -> "vertices: " + counted[0]);
        assertArrayEquals(new int[] {geometry ? 16 : 0, 16}, new int[] {counted[1], counted[2]});
    }

    @Test
    void aGeometryShaderStoresIntoAVolume() {
        require(Need.GEOMETRY);
        target(4, 2);
        final int voxels = zeroVolume(R32UI, 4, 2, 3, RED, UINT, 24);
        image(0, voxels, true, R32UI);
        GLSMPrograms.glUseProgram(programs.link(
            V430 + "flat out ivec2 v_cell;\nvoid main() { v_cell = ivec2(gl_VertexID % 4, gl_VertexID / 4); gl_Position = vec4((vec2(v_cell) + 0.5) / vec2(2.0, 1.0) - 1.0, 0.0, 1.0); }\n",
            V430 + """
                layout(points) in;
                layout(points, max_vertices = 1) out;
                flat in ivec2 v_cell[];
                layout(binding = 0, r32ui) uniform writeonly uimage3D voxels;
                flat out int g_slice;
                void main() {
                    g_slice = (v_cell[0].x + v_cell[0].y) % 3;
                    imageStore(voxels, ivec3(v_cell[0], g_slice), uvec4(uint(100 + gl_PrimitiveIDIn)));
                    gl_Position = gl_in[0].gl_Position;
                    EmitVertex();
                }
                """,
            shows("flat in int g_slice;", "vec4(float(g_slice) / 255.0, 1.0, 0.0, 1.0)")));
        GLSMDraws.glDrawArrays(GL11.GL_POINTS, 0, 8);
        GLSMBuffers.glMemoryBarrier(GL42.GL_TEXTURE_FETCH_BARRIER_BIT);
        assertArrayEquals(Tex.texels(8, 3, (i, slice) -> (i % 4 + i / 4) % 3 == slice ? 100 + i : 0), layers(VOLUME, voxels, 0, 4, 2, 3));
        Tex.assertTexels(4, (x, y) -> Tex.rgba((x + y) % 3, 255, 0, 255), Tex.readRgba(0, 0, 4, 2), "drawn");
    }

    @Test
    void oneTextureIsSampledAndStoredToInOneDraw() {
        target(WIDTH, HEIGHT);
        final Tex.Texel value = (x, y) -> 3 + x + 10 * y;
        final int texture = tex.texture(R32UI, WIDTH, HEIGHT, RED, UINT, Tex.texels(WIDTH, HEIGHT, value));
        final int program = programs.link(COVER_VS, V430 + """
            uniform usampler2D values;
            layout(r32ui) uniform uimage2D image;
            out vec4 color;
            void main() {
                ivec2 p = ivec2(gl_FragCoord.xy);
                uint sampled = texelFetch(values, p, 0).r;
                uint loaded = imageLoad(image, p).r;
                imageStore(image, p, uvec4(sampled + 2u * loaded + 1u));
                color = vec4(float(sampled) / 255.0, float(loaded + 100u) / 255.0, 0.0, 1.0);
            }
            """);
        GLSMPrograms.glUseProgram(program);
        GLSMPrograms.glUniform1i(location(program, "image"), 3);
        image(3, texture, false, R32UI);
        draw.cover(program);
        GLSMBuffers.glMemoryBarrier(GL42.GL_TEXTURE_UPDATE_BARRIER_BIT);
        Tex.assertTexels(WIDTH, (x, y) -> Tex.rgba(value.at(x, y), value.at(x, y) + 100, 0, 255), Tex.readRgba(0, 0, WIDTH, HEIGHT), "drawn");
        assertArrayEquals(Tex.texels(WIDTH, HEIGHT, (x, y) -> 3 * value.at(x, y) + 1), uints(texture), "stored");
    }

    @Test
    void eachTexelIsStoredAtItsPlace() {
        final int texture = tex.texture(GL30.GL_RGBA32F, WIDTH, HEIGHT, GL11.GL_RGBA, GL11.GL_FLOAT);
        image(0, texture, false, GL30.GL_RGBA32F);
        dispatch(programs.compute(IMAGE_GROUP + "layout(binding = 0, rgba32f) uniform writeonly image2D img;\nvoid main() { ivec2 p = ivec2(gl_GlobalInvocationID.xy); imageStore(img, p, vec4(p.x, p.y, 0.5, -2.0)); }\n"), 1, 1, 1);
        GLSMBuffers.glMemoryBarrier(GL42.GL_TEXTURE_UPDATE_BARRIER_BIT);
        final float[] out = Tex.floatsOf(texture, 0, WIDTH, HEIGHT);
        for (int i = 0; i < TEXELS; i++) assertArrayEquals(new float[] {i % WIDTH, i / WIDTH, 0.5f, -2f}, Arrays.copyOfRange(out, i * 4, i * 4 + 4), "texel " + i);
    }

    @Test
    void eachLevelIsMadeByADispatchThatSamplesThemAll() {
        final int texture = tex.filled(GL11.GL_RGBA8, 4, 4, Tex.texels(4, 4, (x, y) -> Tex.RED));
        for (int level = 1; level < 3; level++) Tex.image(GL11.GL_TEXTURE_2D, level, GL11.GL_RGBA8, 4 >> level, 4 >> level, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, new int[16 >> 2 * level]);
        GLSMTextures.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MIN_FILTER, GL11.GL_NEAREST_MIPMAP_NEAREST);
        final int program = programs.compute(GROUP + """
            layout(binding = 0) uniform sampler2D tex;
            layout(rgba8, binding = 1) writeonly uniform image2D image;
            uniform int above;
            void main() { for (int i = 0; i < 4; i++) imageStore(image, ivec2(i & 1, i >> 1), texelFetch(tex, ivec2(0), above) + vec4(0.0, 0.2, 0.0, 0.0)); }
            """);
        GLSMPrograms.glUseProgram(program);
        for (int level = 1; level < 3; level++) {
            GLSMPrograms.glUniform1i(location(program, "above"), level - 1);
            GLSMTextures.glBindImageTexture(1, texture, level, false, 0, GL15.GL_WRITE_ONLY, GL11.GL_RGBA8);
            GLSMPrograms.glDispatchCompute(1, 1, 1);
            GLSMBuffers.glMemoryBarrier(GL42.GL_ALL_BARRIER_BITS);
        }
        Tex.assertAll(Tex.rgba(255, 51, 0, 255), Tex.rgbaOf(texture, 1, 2, 2), "level 1");
        Tex.assertAll(Tex.rgba(255, 102, 0, 255), Tex.rgbaOf(texture, 2, 1, 1), "level 2");
    }

    enum Bound { AFTER_THE_TEXELS, BEFORE_THE_TEXELS, AFTER_ITS_OWN_FORMAT }

    @ParameterizedTest(name = "{0}")
    @EnumSource(Bound.class)
    void anImageUnitOfAnotherFormatHasTheSameBits(Bound bound) {
        final int texture = tex.texture(GL11.GL_TEXTURE_2D);
        if (bound == Bound.BEFORE_THE_TEXELS) image(0, texture, false, R32UI);
        Tex.maxLevel(GL11.GL_TEXTURE_2D, 0);
        Tex.image(GL11.GL_TEXTURE_2D, 0, GL11.GL_RGBA8, WIDTH, HEIGHT, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, Tex.texels(WIDTH, HEIGHT, (x, y) -> 0x40302010 + x + (y << 8)));
        if (bound == Bound.AFTER_ITS_OWN_FORMAT) image(1, texture, false, GL11.GL_RGBA8);
        if (bound != Bound.BEFORE_THE_TEXELS) image(0, texture, false, R32UI);
        dispatch(programs.compute(IMAGE_GROUP + "layout(binding = 0, r32ui) uniform uimage2D img;\nvoid main() { ivec2 p = ivec2(gl_GlobalInvocationID.xy); imageStore(img, p, uvec4(imageLoad(img, p).r + 0x01000000u)); }\n"), 1, 1, 1);
        GLSMBuffers.glMemoryBarrier(GL42.GL_TEXTURE_UPDATE_BARRIER_BIT);
        Tex.assertTexels(WIDTH, (x, y) -> 0x41302010 + x + (y << 8), Tex.rgbaOf(texture, 0, WIDTH, HEIGHT), "stored");
    }

    @ParameterizedTest(name = "{0}")
    @ValueSource(strings = {"every slice", "one slice", "one layer"})
    void aStoreReachesTheLayersOfItsBinding(String kind) {
        final boolean every = kind.equals("every slice");
        final int target = kind.equals("one layer") ? LAYERS : VOLUME;
        final int texture = tex.texture(target);
        Tex.image3D(target, R32UI, WIDTH, HEIGHT, 3, RED, UINT, new int[TEXELS * 3]);
        GLSMTextures.glBindImageTexture(0, texture, 0, every, every ? 0 : 2, GL15.GL_WRITE_ONLY, R32UI);
        dispatch(programs.compute(every
            ? "layout(local_size_x = 8, local_size_y = 4, local_size_z = 3) in;\nlayout(binding = 0, r32ui) uniform writeonly uimage3D img;\nvoid main() { ivec3 p = ivec3(gl_GlobalInvocationID); imageStore(img, p, uvec4(uint(1 + p.x + 8 * (p.y + 4 * p.z)))); }\n"
            : IMAGE_GROUP + "layout(binding = 0, r32ui) uniform writeonly uimage2D img;\nvoid main() { ivec2 p = ivec2(gl_GlobalInvocationID.xy); imageStore(img, p, uvec4(uint(65 + p.x + 8 * p.y))); }\n"), 1, 1, 1);
        GLSMBuffers.glMemoryBarrier(GL42.GL_TEXTURE_FETCH_BARRIER_BIT);
        assertArrayEquals(Tex.texels(TEXELS, 3, (i, layer) -> every || layer == 2 ? 1 + i + layer * TEXELS : 0), layers(target, texture, 0, WIDTH, HEIGHT, 3));
    }

    @Test
    void anImageUnitWithoutItsLevelLoadsZeroAndStoresNothing() {
        final int texture = tex.texture(R32UI, 1, 1, RED, UINT, 5);
        final int out = storage(0, 7);
        GLSMTextures.glBindImageTexture(0, texture, 1, false, 0, GL15.GL_READ_WRITE, R32UI);
        dispatch(programs.compute(GROUP + "layout(binding = 0, r32ui) uniform uimage2D img;\nlayout(std430, binding = 0) buffer Out { uint loaded; };\n"
            + "void main() { loaded = imageLoad(img, ivec2(0)).r; imageStore(img, ivec2(0), uvec4(9u)); }\n"), 1, 1, 1);
        GLSMBuffers.glMemoryBarrier(GL42.GL_TEXTURE_UPDATE_BARRIER_BIT | GL42.GL_BUFFER_UPDATE_BARRIER_BIT);
        assertEquals(0, Buf.ints(out, 1)[0], "loaded");
        assertEquals(5, Buf.ints(Tex.level(GL11.GL_TEXTURE_2D, texture, 0, RED, UINT, 4))[0], "level 0");
    }

    @Test
    void integersAreExchangedBesideAFloatImage() {
        final int counter = tex.texture(R32UI, 1, 1, RED, UINT, 7);
        image(0, counter, false, R32UI);
        image(1, tex.texture(GL30.GL_R32F, 1, 1, GL11.GL_RED, GL11.GL_FLOAT), false, GL30.GL_R32F);
        final int out = storage(0, 0);
        dispatch(programs.compute(GROUP + "layout(binding = 0, r32ui) uniform uimage2D counter;\nlayout(binding = 1, r32f) writeonly uniform image2D floats;\nlayout(std430, binding = 0) buffer Out { uint old; };\n"
            + "void main() { old = imageAtomicExchange(counter, ivec2(0), 9u); imageStore(floats, ivec2(0), vec4(0.5)); }\n"), 1, 1, 1);
        GLSMBuffers.glMemoryBarrier(GL42.GL_TEXTURE_UPDATE_BARRIER_BIT | GL42.GL_BUFFER_UPDATE_BARRIER_BIT);
        assertArrayEquals(new int[] {7, 9}, new int[] {Buf.ints(out, 1)[0], Buf.ints(Tex.level(GL11.GL_TEXTURE_2D, counter, 0, RED, UINT, 4))[0]}, "before and after");
    }

    @ParameterizedTest(name = "level {0}")
    @ValueSource(ints = {0, 1})
    void aClearReachesEverySliceOfAVolumeOfIntegers(int cleared) {
        require(Need.CLEAR_TEXTURE);
        final int texture = tex.texture(VOLUME);
        Tex.maxLevel(VOLUME, 1);
        for (int level = 0; level < 2; level++) Tex.define(VOLUME, level, R32UI, 10 >> level, 6 >> level, 6 >> level, RED, UINT, Buf.words(sequence(360 >> 3 * level, 1)));
        GLSMTextures.glClearTexImage(texture, cleared, RED, UINT, null);
        for (int level = 0; level < 2; level++) assertArrayEquals(level == cleared ? new int[360 >> 3 * level] : sequence(360 >> 3 * level, 1), layers(VOLUME, texture, level, 10 >> level, 6 >> level, 6 >> level), "level " + level);
    }

    private void imageBuffer(int unit, int buffer, int stored, int viewed) {
        final int texture = tex.gen();
        GLSMTextures.glBindTexture(TB, texture);
        GLSMTextures.glTexBuffer(TB, stored, buffer);
        image(unit, texture, false, viewed);
    }

    private static final String ADD_IMAGES = "layout(local_size_x = 8) in;\n" + """
        layout(binding = 0, r32ui) uniform readonly uimageBuffer src;
        layout(binding = 1, r32ui) uniform writeonly uimageBuffer dst;
        void main() { int i = int(gl_GlobalInvocationID.x); imageStore(dst, i, uvec4(imageLoad(src, i).r + 100u)); }
        """;

    @Test
    void aBufferIsLoadedAndStoredAsAnImage() {
        final int src = buf.filled(Buf.words(sequence(8, 1)));
        final int dst = buf.filled(Buf.words(new int[8]));
        imageBuffer(0, src, R32UI, R32UI);
        imageBuffer(1, dst, R32UI, R32UI);
        dispatch(programs.compute(ADD_IMAGES.replace("+ 100u", "+ uint(imageSize(src)) * 100u")), 1, 1, 1);
        GLSMBuffers.glMemoryBarrier(GL42.GL_BUFFER_UPDATE_BARRIER_BIT);
        assertArrayEquals(sequence(8, 801), Buf.ints(dst, 8));
    }

    @ParameterizedTest(name = "{0}")
    @ValueSource(strings = {"another format", "another size", "no buffer"})
    void anImageBufferIsViewedAs(String kind) {
        final int src = buf.filled(Buf.words(sequence(8, 1)));
        final int dst = buf.filled(Buf.words(sequence(8, 1)));
        final int add = programs.compute(ADD_IMAGES);
        final boolean same = kind.equals("another format");
        final int viewed = same ? R32UI : GL30.GL_RG32UI;
        final boolean none = kind.equals("no buffer");
        imageBuffer(0, none ? 0 : src, GL30.GL_R32F, none ? R32UI : viewed);
        imageBuffer(1, dst, R32UI, R32UI);
        dispatch(add, 1, 1, 1);
        GLSMBuffers.glMemoryBarrier(GL42.GL_BUFFER_UPDATE_BARRIER_BIT);
        assertArrayEquals(same ? sequence(8, 101) : Tex.texels(8, 1, (x, y) -> 100), Buf.ints(dst, 8), "loaded");
        imageBuffer(0, src, R32UI, R32UI);
        imageBuffer(1, none ? 0 : dst, GL30.GL_R32F, none ? R32UI : viewed);
        Buf.write(dst, 0L, Buf.words(sequence(8, 1)));
        dispatch(add, 1, 1, 1);
        GLSMBuffers.glMemoryBarrier(GL42.GL_BUFFER_UPDATE_BARRIER_BIT);
        assertArrayEquals(sequence(8, same ? 101 : 1), Buf.ints(dst, 8), "stored");
    }

    private static final int ONE = Float.floatToRawIntBits(1f);
    private static final int MINUS = Float.floatToRawIntBits(-1f);
    private static final int[] LEFT_HALF = {MINUS, MINUS, 0, MINUS, 0, ONE, MINUS, MINUS, 0, ONE, MINUS, ONE};
    private static final String IMAGE = "layout(rgba8, binding = 0) writeonly uniform image2D img;\nvoid store(ivec2 p) { imageStore(img, p, vec4(p.x, p.y, 3 * p.x + p.y, 255) / 255.0); }\n";

    private void store(boolean drawn, int bit, int count) {
        final String blocks = "layout(std430, binding = 0) readonly buffer From { uint from[]; };\nlayout(std430, binding = 1) buffer To { uint to[]; };\n";
        final String copy = "for (int i = 0; i < " + count + "; i++) to[i] = from[i];";
        if (drawn) draw.cover(programs.link(COVER_VS, V430 + blocks + "out vec4 color;\nvoid main() { if (gl_FragCoord.xy == vec2(0.5)) " + copy + " color = vec4(0.0); }\n"));
        else dispatch(programs.compute(GROUP + blocks + "void main() { " + copy + " }\n"), 1, 1, 1);
        GLSMBuffers.glMemoryBarrier(bit);
    }

    private int stored(boolean drawn, int bit, int... values) {
        storage(0, values);
        final int to = storage(1, new int[values.length]);
        store(drawn, bit, values.length);
        return to;
    }

    private static int texel(int x, int y) {
        return Tex.rgba(x, y, 3 * x + y, 255);
    }

    private int storedImage(boolean drawn, int bit) {
        final int texture = tex.black(GL11.GL_RGBA8, WIDTH, HEIGHT);
        image(0, texture, false, GL11.GL_RGBA8);
        if (drawn) draw.cover(programs.link(COVER_VS, V430 + IMAGE + "out vec4 color;\nvoid main() { store(ivec2(gl_FragCoord.xy)); color = vec4(0.0); }\n"));
        else dispatch(programs.compute(IMAGE_GROUP + IMAGE + "void main() { store(ivec2(gl_GlobalInvocationID.xy)); }\n"), 1, 1, 1);
        GLSMBuffers.glMemoryBarrier(bit);
        GLSMTextures.glBindTexture(GL11.GL_TEXTURE_2D, texture);
        return texture;
    }

    private static void assertDrawn(Tex.Texel expected) {
        Tex.assertTexels(WIDTH, expected, Tex.readRgba(0, 0, WIDTH, HEIGHT), "drawn");
    }

    private void positions(int buffer) {
        draw.array();
        GLSMBuffers.glBindBuffer(GL15.GL_ARRAY_BUFFER, buffer);
        GLSMVertexInput.glVertexAttribPointer(0, 2, GL11.GL_FLOAT, false, 8, 0L);
        GLSMVertexInput.glEnableVertexAttribArray(0);
        GLSMPrograms.glUseProgram(programs.link(Draw.POSITION_VS, shows("", "vec4(1.0)")));
    }

    private void drawsBlock(boolean drawn, int bit, int target, String layout) {
        GLSMBuffers.glBindBufferBase(target, 3, stored(drawn, bit, 11, 22, 33, 255));
        draw.cover(covering("layout(" + layout + " Block { uvec4 value; };", "vec4(value) / 255.0"));
        assertDrawn((x, y) -> Tex.rgba(11, 22, 33, 255));
    }

    enum Use {
        VERTEX_BUFFER(ComputeSuite::drawsStoredVertices),
        INDEX_BUFFER(ComputeSuite::drawsStoredIndices),
        INDIRECT_BUFFER(ComputeSuite::drawsAStoredCommand),
        UNIFORM_BUFFER((s, drawn) -> s.drawsBlock(drawn, GL42.GL_UNIFORM_BARRIER_BIT, GL31.GL_UNIFORM_BUFFER, "std140, binding = 3) uniform")),
        STORAGE_BUFFER((s, drawn) -> s.drawsBlock(drawn, GL43.GL_SHADER_STORAGE_BARRIER_BIT, SSBO, "std430, binding = 3) readonly buffer")),
        ATOMIC_COUNTERS(ComputeSuite::countsFromStoredCounters),
        UNPACK_BUFFER(ComputeSuite::uploadsStoredPixels),
        PACK_BUFFER(ComputeSuite::storesWhatWasReadIntoABuffer),
        BUFFER_UPDATES(ComputeSuite::copiesAStoredBuffer),
        CLIENT_MAPPING(ComputeSuite::mapsAStoredBuffer),
        BUFFER_FETCH(ComputeSuite::fetchesAStoredBuffer),
        TEXTURE_FETCH(ComputeSuite::fetchesAStoredImage),
        IMAGE_LOAD(ComputeSuite::loadsAStoredImage),
        TEXTURE_UPDATE(ComputeSuite::updatesAStoredImage),
        FRAMEBUFFER(ComputeSuite::drawsIntoAStoredImage);

        final BiConsumer<ComputeSuite, Boolean> storeAndUse;

        Use(BiConsumer<ComputeSuite, Boolean> storeAndUse) {
            this.storeAndUse = storeAndUse;
        }
    }

    @ParameterizedTest(name = "{0}")
    @EnumSource(Use.class)
    void theUseThatTheBarrierNamesSeesTheStoreOfADispatch(Use use) {
        useAfterAStore(use, false);
    }

    @ParameterizedTest(name = "{0}")
    @EnumSource(Use.class)
    void theUseThatTheBarrierNamesSeesTheStoreOfADraw(Use use) {
        useAfterAStore(use, true);
    }

    private void useAfterAStore(Use use, boolean drawn) {
        target(WIDTH, HEIGHT);
        use.storeAndUse.accept(this, drawn);
    }

    private static void assertLeftHalf() {
        assertDrawn((x, y) -> x < WIDTH / 2 ? WHITE : 0);
    }

    private void drawsStoredVertices(boolean drawn) {
        positions(stored(drawn, GL42.GL_VERTEX_ATTRIB_ARRAY_BARRIER_BIT, LEFT_HALF));
        GLSMDraws.glDrawArrays(GL11.GL_TRIANGLES, 0, 6);
        assertLeftHalf();
    }

    private void drawsStoredIndices(boolean drawn) {
        final int indices = stored(drawn, GL42.GL_ELEMENT_ARRAY_BARRIER_BIT, 5, 4, 3, 2, 1, 0);
        positions(buf.filled(Buf.words(LEFT_HALF)));
        GLSMBuffers.glBindBuffer(GL15.GL_ELEMENT_ARRAY_BUFFER, indices);
        GLSMDraws.glDrawElements(GL11.GL_TRIANGLES, 6, UINT, 0L);
        assertLeftHalf();
    }

    private void drawsAStoredCommand(boolean drawn) {
        require(Need.MULTI_DRAW_INDIRECT);
        final int command = stored(drawn, GL42.GL_COMMAND_BARRIER_BIT, 6, 1, 0, 0, 0);
        positions(buf.filled(Buf.words(LEFT_HALF)));
        buf.bound(GL15.GL_ELEMENT_ARRAY_BUFFER, sequence(6, 0));
        GLSMBuffers.glBindBuffer(GL40.GL_DRAW_INDIRECT_BUFFER, command);
        GLSMDraws.glMultiDrawElementsIndirect(GL11.GL_TRIANGLES, UINT, 0L, 1, 0);
        assertLeftHalf();
    }

    private void countsFromStoredCounters(boolean drawn) {
        final int counters = stored(drawn, GL42.GL_ATOMIC_COUNTER_BARRIER_BIT, 100, 200, 300);
        GLSMBuffers.glBindBufferBase(GL42.GL_ATOMIC_COUNTER_BUFFER, 0, counters);
        final int count = programs.compute("layout(local_size_x = 5) in;\nlayout(binding = 0, offset = 0) uniform atomic_uint up;\nlayout(binding = 0, offset = 8) uniform atomic_uint down;\n"
            + "void main() { atomicCounterIncrement(up); atomicCounterDecrement(down); }\n");
        for (int i = 0; i < 2; i++) {
            dispatch(count, 3, 1, 1);
            GLSMBuffers.glMemoryBarrier(GL42.GL_ATOMIC_COUNTER_BARRIER_BIT | GL42.GL_BUFFER_UPDATE_BARRIER_BIT);
        }
        assertArrayEquals(new int[] {130, 200, 270}, Buf.ints(counters, 3));
    }

    private void uploadsStoredPixels(boolean drawn) {
        final int pixels = stored(drawn, GL42.GL_PIXEL_BUFFER_BARRIER_BIT, Tex.texels(WIDTH, HEIGHT, Tex::texel));
        final int texture = tex.black(GL11.GL_RGBA8, WIDTH, HEIGHT);
        GLSMBuffers.glBindBuffer(GL21.GL_PIXEL_UNPACK_BUFFER, pixels);
        GLSMTextures.glTexSubImage2D(GL11.GL_TEXTURE_2D, 0, 0, 0, WIDTH, HEIGHT, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, 0L);
        Tex.assertTexels(WIDTH, Tex::texel, Tex.rgbaOf(texture, 0, WIDTH, HEIGHT), "uploaded");
    }

    private void storesWhatWasReadIntoABuffer(boolean drawn) {
        Tex.clear(Tex.FIRST);
        final int pixels = stored(false, GL42.GL_PIXEL_BUFFER_BARRIER_BIT, new int[TEXELS]);
        GLSMBuffers.glBindBuffer(GL21.GL_PIXEL_PACK_BUFFER, pixels);
        GLSMFramebuffer.glReadPixels(0, 0, WIDTH, HEIGHT, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, 0L);
        GLSMBuffers.glBindBufferBase(SSBO, 0, pixels);
        final int to = storage(1, new int[TEXELS]);
        store(drawn, GL42.GL_BUFFER_UPDATE_BARRIER_BIT, TEXELS);
        Tex.assertAll(Tex.FIRST, Buf.ints(to, TEXELS), "read");
    }

    private void copiesAStoredBuffer(boolean drawn) {
        final int buffer = stored(drawn, GL42.GL_BUFFER_UPDATE_BARRIER_BIT, 1, 2, 3, 4);
        final int copy = buf.filled(Buf.words(0, 0, 0, 0));
        Buf.copy(buffer, 4L, copy, 0L, 8L);
        Buf.copy(copy, 0L, buffer, 8L, 4L);
        assertArrayEquals(new int[] {2, 3, 0, 0}, Buf.ints(copy, 4));
        assertArrayEquals(new int[] {1, 2, 2, 4}, Buf.ints(buffer, 4));
    }

    private void mapsAStoredBuffer(boolean drawn) {
        require(Need.BUFFER_STORAGE);
        final int flags = GL30.GL_MAP_READ_BIT | GL44.GL_MAP_PERSISTENT_BIT | GL44.GL_MAP_COHERENT_BIT;
        storage(0, 5, 6, 7);
        GLSMBuffers.glBindBufferBase(SSBO, 1, buf.gen());
        GLSMBuffers.glBufferStorage(SSBO, 12L, flags);
        final ByteBuffer mapped = GLSMBuffers.glMapBufferRange(SSBO, 0L, 12L, flags).order(ByteOrder.nativeOrder());
        store(drawn, GL44.GL_CLIENT_MAPPED_BUFFER_BARRIER_BIT, 3);
        final long fence = GLSMBuffers.glFenceSync(GL32.GL_SYNC_GPU_COMMANDS_COMPLETE, 0);
        assertFalse(GLSMBuffers.glClientWaitSync(fence, GL32.GL_SYNC_FLUSH_COMMANDS_BIT, 5_000_000_000L) == GL32.GL_TIMEOUT_EXPIRED);
        GLSMBuffers.glDeleteSync(fence);
        assertArrayEquals(new int[] {5, 6, 7}, new int[] {mapped.getInt(0), mapped.getInt(4), mapped.getInt(8)});
    }

    private void fetchesAStoredBuffer(boolean drawn) {
        final int buffer = stored(drawn, GL42.GL_TEXTURE_FETCH_BARRIER_BIT, sequence(WIDTH, 50));
        GLSMTextures.glBindTexture(TB, tex.gen());
        GLSMTextures.glTexBuffer(TB, R32UI, buffer);
        draw.cover(covering("layout(binding = 0) uniform usamplerBuffer texels;", "vec4(texelFetch(texels, p.x).r / 255.0, 0, 0, 1)"));
        assertDrawn((x, y) -> Tex.rgba(50 + x, 0, 0, 255));
    }

    private void fetchesAStoredImage(boolean drawn) {
        storedImage(drawn, GL42.GL_TEXTURE_FETCH_BARRIER_BIT);
        draw.cover(covering("layout(binding = 0) uniform sampler2D tex;", "texelFetch(tex, p, 0)"));
        assertDrawn(ComputeSuite::texel);
    }

    private void loadsAStoredImage(boolean drawn) {
        storedImage(drawn, GL42.GL_SHADER_IMAGE_ACCESS_BARRIER_BIT);
        final int out = storage(0, new int[TEXELS]);
        dispatch(programs.compute(IMAGE_GROUP + "layout(rgba8, binding = 0) readonly uniform image2D img;\nlayout(std430, binding = 0) buffer Out { uint texels[]; };\n"
            + "void main() { ivec2 p = ivec2(gl_GlobalInvocationID.xy); texels[p.y * 8 + p.x] = packUnorm4x8(imageLoad(img, p)); }\n"), 1, 1, 1);
        Tex.assertTexels(WIDTH, ComputeSuite::texel, Buf.ints(out, TEXELS), "loaded by a dispatch");
        draw.cover(covering("layout(rgba8, binding = 0) readonly uniform image2D img;", "imageLoad(img, p)"));
        assertDrawn(ComputeSuite::texel);
    }

    private void updatesAStoredImage(boolean drawn) {
        final int texture = storedImage(drawn, GL42.GL_TEXTURE_UPDATE_BARRIER_BIT);
        GLSMTextures.glTexSubImage2D(GL11.GL_TEXTURE_2D, 0, 5, 0, 1, HEIGHT, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, Buf.words(Tex.texels(1, HEIGHT, (x, y) -> Tex.SECOND)));
        Tex.assertTexels(WIDTH, (x, y) -> x == 5 ? Tex.SECOND : texel(x, y), Tex.rgbaOf(texture, 0, WIDTH, HEIGHT), "updated");
    }

    private void drawsIntoAStoredImage(boolean drawn) {
        tex.fbo(GL30.GL_FRAMEBUFFER, Tex.C0, storedImage(drawn, GL42.GL_FRAMEBUFFER_BARRIER_BIT));
        GLSMEnable.glEnable(GL11.GL_BLEND);
        GLSMBlend.glBlendFunc(GL11.GL_ONE, GL11.GL_ONE);
        draw.cover(covering("", "vec4(100.0, 0.0, 50.0, 0.0) / 255.0"));
        assertDrawn((x, y) -> texel(x, y) + Tex.rgba(100, 0, 50, 0));
    }

    @ParameterizedTest(name = "into a texture: {0}")
    @ValueSource(booleans = {false, true})
    void aStoreIsCopiedAfterItWasFlushed(boolean upload) {
        final int texture = upload ? tex.black(GL11.GL_RGBA8, WIDTH, HEIGHT) : 0;
        final int source = stored(false, upload ? GL42.GL_PIXEL_BUFFER_BARRIER_BIT : GL42.GL_BUFFER_UPDATE_BARRIER_BIT, Tex.texels(WIDTH, HEIGHT, Tex::texel));
        GLSMDraws.glFlush();
        if (upload) {
            GLSMBuffers.glBindBuffer(GL21.GL_PIXEL_UNPACK_BUFFER, source);
            GLSMTextures.glBindTexture(GL11.GL_TEXTURE_2D, texture);
            GLSMTextures.glTexSubImage2D(GL11.GL_TEXTURE_2D, 0, 0, 0, WIDTH, HEIGHT, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, 0L);
            GLSMBuffers.glBindBuffer(GL21.GL_PIXEL_UNPACK_BUFFER, 0);
            Tex.assertTexels(WIDTH, Tex::texel, Tex.rgbaOf(texture, 0, WIDTH, HEIGHT), "uploaded");
        } else {
            final int copy = buf.empty(TEXELS * 4L);
            Buf.copy(source, 0L, copy, 0L, TEXELS * 4L);
            assertArrayEquals(Tex.texels(WIDTH, HEIGHT, Tex::texel), Buf.ints(copy, TEXELS));
        }
    }

    private static final int VW = 4;
    private static final int VH = 3;
    private static final int LAYER = VW * VH;
    private static final int VOXELS = LAYER * 2;
    private static final String CELL = """
        ivec3 cell(int z) {
            ivec2 p = ivec2(gl_VertexID % 4, gl_VertexID / 4);
            gl_Position = vec4((vec2(p) + 0.5) / vec2(2.0, 1.5) - 1.0, 0.0, 1.0);
            return ivec3(p, z);
        }
        uvec4 voxel(ivec3 p) { return uvec4(uint(1 + p.x + 4 * (p.y + 3 * p.z))); }
        writeonly uniform uimage3D voxel_img;
        """;

    private static void sampler(int program, String uniform, int unit, int texture) {
        GLSMPrograms.glUniform1i(location(program, uniform), unit);
        GLSMTextures.glActiveTexture(GL13.GL_TEXTURE0 + unit);
        GLSMTextures.glBindTexture(VOLUME, texture);
        GLSMTextures.glActiveTexture(GL13.GL_TEXTURE0);
    }

    private static void barrier() {
        GLSMBuffers.glMemoryBarrier(GL42.GL_SHADER_IMAGE_ACCESS_BARRIER_BIT | GL42.GL_TEXTURE_FETCH_BARRIER_BIT | GL42.GL_TEXTURE_UPDATE_BARRIER_BIT | GL43.GL_SHADER_STORAGE_BARRIER_BIT);
    }

    private int voxelized() {
        require(Need.FORMATLESS_STORES);
        final int voxels = zeroVolume(GL30.GL_R16UI, VW, VH, 2, RED, GL11.GL_UNSIGNED_SHORT, VOXELS / 2);
        image(0, voxels, true, GL30.GL_R16UI);
        for (int z = 0; z < 2; z++) {
            final int program = programs.link(V430 + CELL + "uniform usampler3D voxel_sampler;\nvoid main() { ivec3 p = cell(" + z + "); imageStore(voxel_img, p, voxel(p)); }\n", shows("", "vec4(1.0)"));
            GLSMPrograms.glUseProgram(program);
            sampler(program, "voxel_sampler", 0, voxels);
            GLSMDraws.glDrawArrays(GL11.GL_POINTS, 0, LAYER);
            barrier();
        }
        return voxels;
    }

    private void assertVoxels(int voxels, int count) {
        assertArrayEquals(Tex.texels(VOXELS, 1, (i, y) -> i < count ? 1 + i : 0), layers(VOLUME, voxels, 0, VW, VH, 2));
    }

    private static int light(int x, int y, int z) {
        final int distance = Math.abs(x - 1) + Math.abs(y - 2) + Math.abs(z - 1);
        return distance > 2 ? 0 : 10 - distance;
    }

    @Test
    void lightSpreadsFromTheVoxelsToTheScreen() {
        target(VW, VH);
        final int voxels = voxelized();
        final int[] lights = {zeroVolume(GL30.GL_RGBA16F, VW, VH, 2, GL11.GL_RGBA, GL30.GL_HALF_FLOAT, VOXELS * 2), zeroVolume(GL30.GL_RGBA16F, VW, VH, 2, GL11.GL_RGBA, GL30.GL_HALF_FLOAT, VOXELS * 2)};
        for (int i = 0; i < 2; i++) image(1 + i, lights[i], true, GL30.GL_RGBA16F);
        final int flood = programs.compute("""
            layout(local_size_x = 4, local_size_y = 3, local_size_z = 2) in;
            writeonly uniform image3D flood_img;
            writeonly uniform image3D flood_img_copy;
            uniform usampler3D voxel_sampler;
            uniform sampler3D flood_sampler;
            uniform sampler3D flood_sampler_copy;
            uniform int parity;
            float at(sampler3D s, ivec3 p) { return texelFetch(s, clamp(p, ivec3(0), ivec3(3, 2, 1)), 0).r; }
            float spread(sampler3D s, ivec3 p) {
                float m = at(s, p);
                for (int axis = 0; axis < 3; axis++) {
                    ivec3 d = ivec3(axis == 0, axis == 1, axis == 2);
                    m = max(m, max(at(s, p + d), at(s, p - d)));
                }
                return max(m - 1.0, 0.0);
            }
            void main() {
                ivec3 p = ivec3(gl_GlobalInvocationID);
                float emitted = texelFetch(voxel_sampler, p, 0).r == 22u ? 10.0 : 0.0;
                if (parity == 0) imageStore(flood_img_copy, p, vec4(max(emitted, spread(flood_sampler, p)), 0.0, 0.0, 1.0));
                else imageStore(flood_img, p, vec4(max(emitted, spread(flood_sampler_copy, p)), 0.0, 0.0, 1.0));
            }
            """);
        GLSMPrograms.glUseProgram(flood);
        GLSMPrograms.glUniform1i(location(flood, "flood_img"), 1);
        GLSMPrograms.glUniform1i(location(flood, "flood_img_copy"), 2);
        sampler(flood, "voxel_sampler", 0, voxels);
        sampler(flood, "flood_sampler", 1, lights[0]);
        sampler(flood, "flood_sampler_copy", 2, lights[1]);
        for (int step = 0; step < 3; step++) {
            GLSMPrograms.glUniform1i(location(flood, "parity"), step & 1);
            GLSMPrograms.glDispatchCompute(1, 1, 1);
            barrier();
        }
        final int lit = covering("uniform usampler3D voxel_sampler;\nuniform sampler3D light;",
            "vec4(texelFetch(light, ivec3(p, 0), 0).r, texelFetch(light, ivec3(p, 1), 0).r, float(texelFetch(voxel_sampler, ivec3(p, 1), 0).r), 255.0) / 255.0");
        GLSMPrograms.glUseProgram(lit);
        sampler(lit, "light", 2, lights[1]);
        draw.cover(lit);
        Tex.assertTexels(VW, (x, y) -> Tex.rgba(light(x, y, 0), light(x, y, 1), 1 + x + VW * y + LAYER, 255), Tex.readRgba(0, 0, VW, VH), "lit");
        assertVoxels(voxels, VOXELS);
    }

    @Test
    void aDrawSamplesAndLoadsWhatTheDrawsBeforeStored() {
        target(VW, VH);
        GLSMTextures.glBindTexture(VOLUME, voxelized());
        draw.cover(covering("layout(binding = 0, r16ui) uniform readonly uimage3D voxels;\nlayout(binding = 0) uniform usampler3D voxel_sampler;",
            "vec4(float(imageLoad(voxels, ivec3(p, 0)).r), float(texelFetch(voxel_sampler, ivec3(p, 1), 0).r), 0.0, 255.0) / 255.0"));
        Tex.assertTexels(VW, (x, y) -> Tex.rgba(1 + x + VW * y, 1 + x + VW * y + LAYER, 0, 255), Tex.readRgba(0, 0, VW, VH), "drawn");
    }

    @Test
    void atomicsOnAnotherImageLeaveTheVoxelsAlone() {
        require(Need.FORMATLESS_STORES);
        target(VW, VH);
        final int voxels = zeroVolume(GL30.GL_R16UI, VW, VH, 2, RED, GL11.GL_UNSIGNED_SHORT, VOXELS / 2);
        final int counter = tex.texture(GL30.GL_R32I, 1, 1, RED, GL11.GL_INT, 7);
        image(0, voxels, true, GL30.GL_R16UI);
        image(1, counter, false, GL30.GL_R32I);
        final int program = programs.link(V430 + CELL + "layout(r32i) uniform iimage2D counter;\nvoid main() { ivec3 p = cell(0); imageStore(voxel_img, p, voxel(p)); imageAtomicAdd(counter, ivec2(0, 0), 2); }\n", shows("", "vec4(1.0)"));
        GLSMPrograms.glUseProgram(program);
        GLSMPrograms.glUniform1i(location(program, "counter"), 1);
        GLSMDraws.glDrawArrays(GL11.GL_POINTS, 0, LAYER);
        barrier();
        assertVoxels(voxels, LAYER);
        assertEquals(7 + 2 * LAYER, Buf.ints(Tex.level(GL11.GL_TEXTURE_2D, counter, 0, RED, GL11.GL_INT, 4))[0]);
    }
}
