package com.gtnewhorizons.angelica.sdlgpu.glsm;

import com.gtnewhorizons.angelica.glsm.GLSMBuffers;
import com.gtnewhorizons.angelica.glsm.GLSMDraws;
import com.gtnewhorizons.angelica.glsm.GLSMPrograms;
import com.gtnewhorizons.angelica.glsm.GLSMQueries;
import com.gtnewhorizons.angelica.glsm.GLSMVertexInput;
import com.gtnewhorizons.angelica.glsm.GlTestSupport;
import com.gtnewhorizons.angelica.glsm.backend.BackendManager;
import com.gtnewhorizons.angelica.glsm.backend.RenderBackend;
import com.gtnewhorizons.angelica.glsm.testutil.Reflect;
import com.gtnewhorizons.angelica.glsm.testutil.TestThreads;
import com.gtnewhorizons.angelica.sdlgpu.resource.TransferThread;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL30;
import org.lwjgl.opengl.GL31;
import org.lwjgl.opengl.GL40;
import org.lwjgl.opengl.GL43;
import org.lwjgl.opengl.GL44;
import org.lwjgl.system.MemoryUtil;

import java.nio.ByteBuffer;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static com.gtnewhorizons.angelica.sdlgpu.glsm.GlsmSdlHeadlessRig.BLUE;
import static com.gtnewhorizons.angelica.sdlgpu.glsm.GlsmSdlHeadlessRig.GREEN;
import static com.gtnewhorizons.angelica.sdlgpu.glsm.GlsmSdlHeadlessRig.RED;
import static com.gtnewhorizons.angelica.sdlgpu.glsm.GlsmSdlHeadlessRig.assertHalves;
import static com.gtnewhorizons.angelica.sdlgpu.glsm.GlsmSdlHeadlessRig.half;

@Tag("glsm-sdl")
@ExtendWith(GlsmSdlFrameExtension.class)
class GlsmSdlBufferMappingLifetimeTest {

    private static final int SIZE = 4096;
    private static final int PERSISTENT_STORAGE = GL44.GL_MAP_PERSISTENT_BIT | GL30.GL_MAP_WRITE_BIT | GL44.GL_MAP_COHERENT_BIT | GL44.GL_CLIENT_STORAGE_BIT;
    private static final int PERSISTENT_MAP = GL44.GL_MAP_PERSISTENT_BIT | GL30.GL_MAP_WRITE_BIT | GL44.GL_MAP_COHERENT_BIT;
    private static final int PLAIN_MAP = GL30.GL_MAP_WRITE_BIT | GL30.GL_MAP_INVALIDATE_BUFFER_BIT;

    private static void fill(ByteBuffer buf, int seed) {
        for (int i = 0; i < buf.capacity(); i++) buf.put(i, (byte) (seed * 37 + i * 7 + 1));
    }

    private static void assertPattern(ByteBuffer actual, int seed) {
        for (int i = 0; i < actual.capacity(); i++) {
            assertEquals((byte) (seed * 37 + i * 7 + 1), actual.get(i), "byte " + i + " of pattern " + seed);
        }
    }

    private static ByteBuffer readBack(int target, int size) {
        final ByteBuffer out = MemoryUtil.memAlloc(size);
        GLSMBuffers.glGetBufferSubData(target, 0, out);
        return out;
    }

    private static ByteBuffer mapPersistent(int target, int id) {
        GLSMBuffers.glBindBuffer(target, id);
        GLSMBuffers.glBufferStorage(target, SIZE, PERSISTENT_STORAGE);
        return GLSMBuffers.glMapBufferRange(target, 0, SIZE, PERSISTENT_MAP);
    }

    @Test
    void bufferDataOnPersistentlyMappedBufferIsRefusedAndMappingSurvives() {
        final int target = GL15.GL_ARRAY_BUFFER;
        final int id = GLSMBuffers.glGenBuffers();
        ByteBuffer out = null;
        try {
            final ByteBuffer mapped = mapPersistent(target, id);
            assertNotNull(mapped);
            GLSMBuffers.glBufferData(target, SIZE * 2L, GL15.GL_STATIC_DRAW);
            fill(mapped, 1);
            GLSMBuffers.glFlushMappedBufferRange(target, 0, SIZE);
            out = readBack(target, SIZE);
            assertPattern(out, 1);
        } finally {
            if (out != null) MemoryUtil.memFree(out);
            GLSMBuffers.glDeleteBuffers(id);
        }
    }

    @Test
    void persistentMapWithoutPersistentStorageReturnsNull() {
        final int target = GL15.GL_ARRAY_BUFFER;
        final int id = GLSMBuffers.glGenBuffers();
        try {
            GLSMBuffers.glBindBuffer(target, id);
            GLSMBuffers.glBufferData(target, (long) SIZE, GL15.GL_STATIC_DRAW);
            assertNull(GLSMBuffers.glMapBufferRange(target, 0, SIZE, PERSISTENT_MAP));
        } finally {
            GLSMBuffers.glDeleteBuffers(id);
        }
    }

    @Test
    void secondPersistentMapReturnsNullAndFirstStillRoundTrips() {
        final int target = GL15.GL_ARRAY_BUFFER;
        final int id = GLSMBuffers.glGenBuffers();
        ByteBuffer out = null;
        try {
            final ByteBuffer first = mapPersistent(target, id);
            assertNotNull(first);
            assertNull(GLSMBuffers.glMapBufferRange(target, 0, SIZE, PERSISTENT_MAP));
            fill(first, 2);
            GLSMBuffers.glFlushMappedBufferRange(target, 0, SIZE);
            out = readBack(target, SIZE);
            assertPattern(out, 2);
        } finally {
            if (out != null) MemoryUtil.memFree(out);
            GLSMBuffers.glDeleteBuffers(id);
        }
    }

    @Test
    void twoBuffersMappedNonPersistentlyKeepTheirOwnData() {
        final int target = GL15.GL_ARRAY_BUFFER;
        final int a = GLSMBuffers.glGenBuffers();
        final int b = GLSMBuffers.glGenBuffers();
        ByteBuffer outA = null;
        ByteBuffer outB = null;
        try {
            GLSMBuffers.glBindBuffer(target, a);
            GLSMBuffers.glBufferData(target, SIZE, GL15.GL_DYNAMIC_DRAW);
            GLSMBuffers.glBindBuffer(target, b);
            GLSMBuffers.glBufferData(target, SIZE, GL15.GL_DYNAMIC_DRAW);

            GLSMBuffers.glBindBuffer(target, a);
            final ByteBuffer mapA = GLSMBuffers.glMapBufferRange(target, 0, SIZE, PLAIN_MAP);
            assertNotNull(mapA);
            GLSMBuffers.glBindBuffer(target, b);
            final ByteBuffer mapB = GLSMBuffers.glMapBufferRange(target, 0, SIZE, PLAIN_MAP);
            assertNotNull(mapB);
            fill(mapA, 3);
            fill(mapB, 4);

            GLSMBuffers.glBindBuffer(target, a);
            assertTrue(GLSMBuffers.glUnmapBuffer(target));
            GLSMBuffers.glBindBuffer(target, b);
            assertTrue(GLSMBuffers.glUnmapBuffer(target));

            GLSMBuffers.glBindBuffer(target, a);
            outA = readBack(target, SIZE);
            assertPattern(outA, 3);
            GLSMBuffers.glBindBuffer(target, b);
            outB = readBack(target, SIZE);
            assertPattern(outB, 4);
        } finally {
            if (outA != null) MemoryUtil.memFree(outA);
            if (outB != null) MemoryUtil.memFree(outB);
            GLSMBuffers.glDeleteBuffers(a);
            GLSMBuffers.glDeleteBuffers(b);
        }
    }

    @Test
    void unmapOfUnmappedBufferReturnsFalseAndLeavesOtherMappingIntact() {
        final int target = GL15.GL_ARRAY_BUFFER;
        final int mappedId = GLSMBuffers.glGenBuffers();
        final int idle = GLSMBuffers.glGenBuffers();
        ByteBuffer out = null;
        try {
            GLSMBuffers.glBindBuffer(target, mappedId);
            GLSMBuffers.glBufferData(target, SIZE, GL15.GL_DYNAMIC_DRAW);
            final ByteBuffer map = GLSMBuffers.glMapBufferRange(target, 0, SIZE, PLAIN_MAP);
            assertNotNull(map);
            fill(map, 5);

            GLSMBuffers.glBindBuffer(target, idle);
            GLSMBuffers.glBufferData(target, SIZE, GL15.GL_DYNAMIC_DRAW);
            assertFalse(GLSMBuffers.glUnmapBuffer(target));

            GLSMBuffers.glBindBuffer(target, mappedId);
            assertTrue(GLSMBuffers.glUnmapBuffer(target));
            out = readBack(target, SIZE);
            assertPattern(out, 5);
        } finally {
            if (out != null) MemoryUtil.memFree(out);
            GLSMBuffers.glDeleteBuffers(mappedId);
            GLSMBuffers.glDeleteBuffers(idle);
        }
    }

    @Test
    void outOfRangeUniformSubDataIsIgnored() {
        final int ubo = GLSMBuffers.glGenBuffers();
        final ByteBuffer data = MemoryUtil.memAlloc(256);
        final ByteBuffer big = MemoryUtil.memAlloc(64);
        ByteBuffer out = null;
        try {
            fill(data, 6);
            fill(big, 7);
            GLSMBuffers.glBindBuffer(GL31.GL_UNIFORM_BUFFER, ubo);
            GLSMBuffers.glBufferData(GL31.GL_UNIFORM_BUFFER, data, GL15.GL_DYNAMIC_DRAW);
            assertDoesNotThrow(() -> {
                big.clear();
                GLSMBuffers.glBufferSubData(GL31.GL_UNIFORM_BUFFER, 1024, big);
                big.clear();
                GLSMBuffers.glBufferSubData(GL31.GL_UNIFORM_BUFFER, 224, big);
                big.clear();
                GLSMBuffers.glBufferSubData(GL31.GL_UNIFORM_BUFFER, -8, big);
            });
            out = readBack(GL31.GL_UNIFORM_BUFFER, 256);
            assertPattern(out, 6);
        } finally {
            if (out != null) MemoryUtil.memFree(out);
            MemoryUtil.memFree(data);
            MemoryUtil.memFree(big);
            GLSMBuffers.glDeleteBuffers(ubo);
        }
    }

    @Test
    void uniformBufferMapForReadSeesItsContents() {
        final int ubo = GLSMBuffers.glGenBuffers();
        final ByteBuffer data = MemoryUtil.memAlloc(256);
        try {
            fill(data, 7);
            GLSMBuffers.glBindBuffer(GL31.GL_UNIFORM_BUFFER, ubo);
            GLSMBuffers.glBufferData(GL31.GL_UNIFORM_BUFFER, data, GL15.GL_DYNAMIC_DRAW);
            final ByteBuffer mapped = GLSMBuffers.glMapBufferRange(GL31.GL_UNIFORM_BUFFER, 0, 256, GL30.GL_MAP_READ_BIT);
            assertNotNull(mapped);
            assertPattern(mapped, 7);
            assertTrue(GLSMBuffers.glUnmapBuffer(GL31.GL_UNIFORM_BUFFER));
        } finally {
            MemoryUtil.memFree(data);
            GLSMBuffers.glDeleteBuffers(ubo);
        }
    }

    @Test
    void copyBufferSubDataMovesBytesIntoAndOutOfAUniformBuffer() {
        final int src = GLSMBuffers.glGenBuffers();
        final int ubo = GLSMBuffers.glGenBuffers();
        final int dst = GLSMBuffers.glGenBuffers();
        final ByteBuffer srcData = MemoryUtil.memAlloc(256);
        final ByteBuffer uboData = MemoryUtil.memAlloc(256);
        ByteBuffer outUbo = null;
        ByteBuffer outDst = null;
        try {
            fill(srcData, 5);
            fill(uboData, 6);
            GLSMBuffers.glBindBuffer(GL31.GL_COPY_READ_BUFFER, src);
            GLSMBuffers.glBufferData(GL31.GL_COPY_READ_BUFFER, srcData, GL15.GL_STATIC_DRAW);
            GLSMBuffers.glBindBuffer(GL31.GL_UNIFORM_BUFFER, ubo);
            GLSMBuffers.glBufferData(GL31.GL_UNIFORM_BUFFER, uboData, GL15.GL_DYNAMIC_DRAW);
            GLSMBuffers.glCopyBufferSubData(GL31.GL_COPY_READ_BUFFER, GL31.GL_UNIFORM_BUFFER, 64, 64, 64);
            outUbo = readBack(GL31.GL_UNIFORM_BUFFER, 256);
            for (int i = 0; i < 256; i++) {
                final boolean copied = i >= 64 && i < 128;
                assertEquals(copied ? srcData.get(i) : uboData.get(i), outUbo.get(i), (copied ? "copied" : "untouched") + " byte " + i);
            }

            GLSMBuffers.glBindBuffer(GL31.GL_COPY_WRITE_BUFFER, dst);
            GLSMBuffers.glBufferData(GL31.GL_COPY_WRITE_BUFFER, 64L, GL15.GL_STATIC_DRAW);
            GLSMBuffers.glCopyBufferSubData(GL31.GL_UNIFORM_BUFFER, GL31.GL_COPY_WRITE_BUFFER, 0, 0, 64);
            outDst = readBack(GL31.GL_COPY_WRITE_BUFFER, 64);
            assertPattern(outDst, 6);
        } finally {
            if (outUbo != null) MemoryUtil.memFree(outUbo);
            if (outDst != null) MemoryUtil.memFree(outDst);
            MemoryUtil.memFree(srcData);
            MemoryUtil.memFree(uboData);
            GLSMBuffers.glDeleteBuffers(src);
            GLSMBuffers.glDeleteBuffers(ubo);
            GLSMBuffers.glDeleteBuffers(dst);
        }
    }

    @Test
    void outOfRangeCopyBufferSubDataIsIgnored() {
        final int src = GLSMBuffers.glGenBuffers();
        final int dst = GLSMBuffers.glGenBuffers();
        final ByteBuffer data = MemoryUtil.memAlloc(256);
        ByteBuffer outDst = null;
        try {
            fill(data, 6);
            GLSMBuffers.glBindBuffer(GL31.GL_COPY_READ_BUFFER, src);
            GLSMBuffers.glBufferData(GL31.GL_COPY_READ_BUFFER, data, GL15.GL_STATIC_DRAW);
            GLSMBuffers.glBindBuffer(GL31.GL_COPY_WRITE_BUFFER, dst);
            data.clear();
            GLSMBuffers.glBufferData(GL31.GL_COPY_WRITE_BUFFER, data, GL15.GL_STATIC_DRAW);
            GLSMBuffers.glCopyBufferSubData(GL31.GL_COPY_READ_BUFFER, GL31.GL_COPY_WRITE_BUFFER, 200, 0, 128);
            GLSMBuffers.glCopyBufferSubData(GL31.GL_COPY_READ_BUFFER, GL31.GL_COPY_WRITE_BUFFER, 0, 200, 128);
            GLSMBuffers.glCopyBufferSubData(GL31.GL_COPY_READ_BUFFER, GL31.GL_COPY_WRITE_BUFFER, -4, 0, 16);
            outDst = readBack(GL31.GL_COPY_WRITE_BUFFER, 256);
            assertPattern(outDst, 6);
        } finally {
            if (outDst != null) MemoryUtil.memFree(outDst);
            MemoryUtil.memFree(data);
            GLSMBuffers.glDeleteBuffers(src);
            GLSMBuffers.glDeleteBuffers(dst);
        }
    }

    @ParameterizedTest(name = "target {0}")
    @ValueSource(ints = {GL43.GL_SHADER_STORAGE_BUFFER, GL31.GL_UNIFORM_BUFFER})
    void outOfRangeClearBufferSubDataIsIgnored(int target) {
        final int clearStart = 64;
        final int clearEnd = 96;
        final int buffer = GLSMBuffers.glGenBuffers();
        final ByteBuffer data = MemoryUtil.memAlloc(256);
        ByteBuffer out = null;
        try {
            fill(data, 8);
            GLSMBuffers.glBindBuffer(target, buffer);
            GLSMBuffers.glBufferData(target, data, GL15.GL_DYNAMIC_DRAW);
            GLSMBuffers.glClearBufferSubData(target, GL30.GL_R8, clearStart, clearEnd - clearStart, GL11.GL_RED, GL11.GL_UNSIGNED_BYTE, null);
            GLSMBuffers.glClearBufferSubData(target, GL30.GL_R8, 200, 128, GL11.GL_RED, GL11.GL_UNSIGNED_BYTE, null);
            GLSMBuffers.glClearBufferSubData(target, GL30.GL_R8, -4, 16, GL11.GL_RED, GL11.GL_UNSIGNED_BYTE, null);
            GLSMBuffers.glClearBufferSubData(target, GL30.GL_R8, 1024, 16, GL11.GL_RED, GL11.GL_UNSIGNED_BYTE, null);
            GlsmSdlHeadlessRig.endFrame();
            GlsmSdlHeadlessRig.beginFrame();
            out = readBack(target, 256);
            for (int i = 0; i < 256; i++) {
                final boolean cleared = i >= clearStart && i < clearEnd;
                assertEquals(cleared ? 0 : data.get(i), out.get(i), cleared ? "in-range clear did not zero byte " + i : "out-of-range clear touched byte " + i);
            }
        } finally {
            if (out != null) MemoryUtil.memFree(out);
            MemoryUtil.memFree(data);
            GLSMBuffers.glDeleteBuffers(buffer);
        }
    }

    @Test
    void secondBufferStorageIsRefused() {
        final int target = GL15.GL_ARRAY_BUFFER;
        final int id = GLSMBuffers.glGenBuffers();
        try {
            GLSMBuffers.glBindBuffer(target, id);
            GLSMBuffers.glBufferStorage(target, SIZE, PERSISTENT_STORAGE);
            GLSMBuffers.glBufferStorage(target, SIZE * 2L, PERSISTENT_STORAGE);
            assertEquals(GL11.GL_TRUE, GLSMBuffers.glGetBufferParameteri(target, GL44.GL_BUFFER_IMMUTABLE_STORAGE));
            assertEquals(SIZE, GLSMBuffers.glGetBufferParameteri(target, GL15.GL_BUFFER_SIZE));
        } finally {
            GLSMBuffers.glDeleteBuffers(id);
        }
    }

    @Test
    void namedBufferDataOnImmutableStorageIsRefused() {
        final int target = GL15.GL_ARRAY_BUFFER;
        final int id = GLSMBuffers.glGenBuffers();
        try {
            GLSMBuffers.glBindBuffer(target, id);
            GLSMBuffers.glBufferStorage(target, SIZE, PERSISTENT_STORAGE);
            GLSMBuffers.glNamedBufferData(id, SIZE * 2L, GL15.GL_STATIC_DRAW);
            assertEquals(SIZE, GLSMBuffers.glGetBufferParameteri(target, GL15.GL_BUFFER_SIZE));
        } finally {
            GLSMBuffers.glDeleteBuffers(id);
        }
    }

    @Test
    void bufferStorageWithNullDataMarksBufferImmutable() {
        final int target = GL15.GL_ARRAY_BUFFER;
        final int id = GLSMBuffers.glGenBuffers();
        try {
            GLSMBuffers.glBindBuffer(target, id);
            GLSMBuffers.glBufferStorage(target, (ByteBuffer) null, PERSISTENT_STORAGE);
            assertEquals(GL11.GL_TRUE, GLSMBuffers.glGetBufferParameteri(target, GL44.GL_BUFFER_IMMUTABLE_STORAGE));
        } finally {
            GLSMBuffers.glDeleteBuffers(id);
        }
    }

    static Stream<Arguments> plainMapTargets() {
        return Stream.of(
            Arguments.of("GL_ARRAY_BUFFER", GL15.GL_ARRAY_BUFFER),
            Arguments.of("GL_UNIFORM_BUFFER", GL31.GL_UNIFORM_BUFFER));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("plainMapTargets")
    void bufferDataOnMappedBufferUnmapsIt(String name, int target) {
        final int id = GLSMBuffers.glGenBuffers();
        try {
            GLSMBuffers.glBindBuffer(target, id);
            GLSMBuffers.glBufferData(target, SIZE, GL15.GL_DYNAMIC_DRAW);
            assertNotNull(GLSMBuffers.glMapBufferRange(target, 0, SIZE, PLAIN_MAP));
            GLSMBuffers.glBufferData(target, SIZE, GL15.GL_DYNAMIC_DRAW);
            assertNotNull(GLSMBuffers.glMapBufferRange(target, 0, SIZE, PLAIN_MAP));
            assertTrue(GLSMBuffers.glUnmapBuffer(target));
        } finally {
            GLSMBuffers.glDeleteBuffers(id);
        }
    }

    @Test
    void outOfRangeFlushOfPersistentMappingIsIgnored() {
        final int target = GL15.GL_ARRAY_BUFFER;
        final int id = GLSMBuffers.glGenBuffers();
        ByteBuffer out = null;
        try {
            final ByteBuffer mapped = mapPersistent(target, id);
            assertNotNull(mapped);
            GLSMBuffers.glFlushMappedBufferRange(target, SIZE, 64);
            GLSMBuffers.glFlushMappedBufferRange(target, SIZE - 16, 64);
            GLSMBuffers.glFlushMappedBufferRange(target, -8, 16);
            fill(mapped, 9);
            GLSMBuffers.glFlushMappedBufferRange(target, 0, SIZE);
            out = readBack(target, SIZE);
            assertPattern(out, 9);
        } finally {
            if (out != null) MemoryUtil.memFree(out);
            GLSMBuffers.glDeleteBuffers(id);
        }
    }

    @Test
    void persistentMappingAtNonZeroOffsetRoundTrips() {
        final int target = GL15.GL_ARRAY_BUFFER;
        final int id = GLSMBuffers.glGenBuffers();
        final ByteBuffer out = MemoryUtil.memAlloc(SIZE);
        try {
            GLSMBuffers.glBindBuffer(target, id);
            GLSMBuffers.glBufferStorage(target, SIZE * 2L, PERSISTENT_STORAGE);
            final ByteBuffer mapped = GLSMBuffers.glMapBufferRange(target, SIZE, SIZE, PERSISTENT_MAP);
            assertNotNull(mapped);
            fill(mapped, 10);
            GLSMBuffers.glFlushMappedBufferRange(target, 0, SIZE);
            GLSMBuffers.glGetBufferSubData(target, SIZE, out);
            assertPattern(out, 10);
        } finally {
            MemoryUtil.memFree(out);
            GLSMBuffers.glDeleteBuffers(id);
        }
    }

    @Test
    void copyFromPersistentMappingShorterThanBufferReadsGpuContents() {
        final int src = GLSMBuffers.glGenBuffers();
        final int dst = GLSMBuffers.glGenBuffers();
        final ByteBuffer data = MemoryUtil.memAlloc(SIZE * 2);
        ByteBuffer out = null;
        try {
            fill(data, 11);
            GLSMBuffers.glBindBuffer(GL31.GL_COPY_READ_BUFFER, src);
            GLSMBuffers.glBufferStorage(GL31.GL_COPY_READ_BUFFER, data, PERSISTENT_STORAGE);
            assertNotNull(GLSMBuffers.glMapBufferRange(GL31.GL_COPY_READ_BUFFER, 0, SIZE, PERSISTENT_MAP));
            GLSMBuffers.glBindBuffer(GL31.GL_COPY_WRITE_BUFFER, dst);
            GLSMBuffers.glBufferData(GL31.GL_COPY_WRITE_BUFFER, SIZE, GL15.GL_STATIC_DRAW);
            GLSMBuffers.glCopyBufferSubData(GL31.GL_COPY_READ_BUFFER, GL31.GL_COPY_WRITE_BUFFER, SIZE, 0, 256);
            out = readBack(GL31.GL_COPY_WRITE_BUFFER, 256);
            for (int i = 0; i < 256; i++) {
                assertEquals(data.get(SIZE + i), out.get(i), "byte " + i);
            }
        } finally {
            if (out != null) MemoryUtil.memFree(out);
            MemoryUtil.memFree(data);
            GLSMBuffers.glDeleteBuffers(src);
            GLSMBuffers.glDeleteBuffers(dst);
        }
    }

    private static final String COLOR_VERT = """
        #version 330 core
        layout(location = 0) in vec4 a_Color;
        out vec4 v_Color;
        void main() {
            vec2 p = vec2((gl_VertexID << 1) & 2, gl_VertexID & 2);
            gl_Position = vec4(p * 2.0 - 1.0, 0.0, 1.0);
            v_Color = a_Color;
        }
        """;

    private static final String COLOR_FRAG = """
        #version 330 core
        in vec4 v_Color;
        out vec4 fragColor;
        void main() { fragColor = v_Color; }
        """;

    private static final int HALF = GlsmSdlHeadlessRig.SIZE / 2;
    private static final int COLOR_BYTES = 48;
    private static final int LARGE = 128 * 1024;
    private static final int RANGE_MAP = GL30.GL_MAP_WRITE_BIT | GL30.GL_MAP_INVALIDATE_RANGE_BIT;

    private record ColorDraw(int program, int vao, int vbo) implements AutoCloseable {
        static ColorDraw create(ByteBuffer initial) {
            final int program = GlTestSupport.program(COLOR_VERT, COLOR_FRAG);
            final int vao = GLSMVertexInput.glGenVertexArrays();
            final int vbo = GLSMBuffers.glGenBuffers();
            GLSMVertexInput.glBindVertexArray(vao);
            GLSMBuffers.glBindBuffer(GL15.GL_ARRAY_BUFFER, vbo);
            GLSMBuffers.glBufferData(GL15.GL_ARRAY_BUFFER, initial, GL15.GL_DYNAMIC_DRAW);
            GLSMVertexInput.glEnableVertexAttribArray(0);
            GLSMVertexInput.glVertexAttribPointer(0, 4, GL11.GL_FLOAT, false, 16, 0L);
            GLSMPrograms.glUseProgram(program);
            return new ColorDraw(program, vao, vbo);
        }

        @Override
        public void close() {
            GLSMPrograms.glUseProgram(0);
            GLSMVertexInput.glBindVertexArray(0);
            GLSMBuffers.glDeleteBuffers(vbo);
            GLSMVertexInput.glDeleteVertexArrays(vao);
            GLSMPrograms.glDeleteProgram(program);
        }
    }

    private enum Write {
        SUB { @Override void to(int vbo, ByteBuffer data) { GLSMBuffers.glBufferSubData(GL15.GL_ARRAY_BUFFER, 0, data); } },
        MAP { @Override void to(int vbo, ByteBuffer data) { mapAndPut(0, data, RANGE_MAP); } },
        UNPACK_MAP {
            @Override void to(int vbo, ByteBuffer data) {
                GLSMBuffers.glBindBuffer(GL30.GL_PIXEL_UNPACK_BUFFER, vbo);
                GLSMBuffers.glMapBufferRange(GL30.GL_PIXEL_UNPACK_BUFFER, 0, data.remaining(), RANGE_MAP).put(data);
                GLSMBuffers.glUnmapBuffer(GL30.GL_PIXEL_UNPACK_BUFFER);
                GLSMBuffers.glBindBuffer(GL30.GL_PIXEL_UNPACK_BUFFER, 0);
            }
        },
        CLEAR { @Override void to(int vbo, ByteBuffer data) { GLSMBuffers.glClearBufferSubData(GL15.GL_ARRAY_BUFFER, GL30.GL_RGBA32F, 0, COLOR_BYTES, GL11.GL_RGBA, GL11.GL_FLOAT, data); } },
        NAMED { @Override void to(int vbo, ByteBuffer data) { GLSMBuffers.glNamedBufferSubData(vbo, 0, data); } },
        COPY { @Override void to(int vbo, ByteBuffer data) { copyFrom(GL31.GL_COPY_READ_BUFFER, data); } },
        UNIFORM_COPY { @Override void to(int vbo, ByteBuffer data) { copyFrom(GL31.GL_UNIFORM_BUFFER, data); } };

        abstract void to(int vbo, ByteBuffer data);
    }

    private static void mapAndPut(long offset, ByteBuffer data, int access) {
        GLSMBuffers.glMapBufferRange(GL15.GL_ARRAY_BUFFER, offset, data.remaining(), access).put(data);
        GLSMBuffers.glUnmapBuffer(GL15.GL_ARRAY_BUFFER);
    }

    private static int source(int target, ByteBuffer data, boolean persistent) {
        final int src = GLSMBuffers.glGenBuffers();
        GLSMBuffers.glBindBuffer(target, src);
        if (persistent) {
            GLSMBuffers.glBufferStorage(target, (long) data.remaining(), PERSISTENT_STORAGE);
            GLSMBuffers.glMapBufferRange(target, 0, data.remaining(), PERSISTENT_MAP).put(data.duplicate());
        } else {
            GLSMBuffers.glBufferData(target, data, GL15.GL_STREAM_DRAW);
        }
        return src;
    }

    private static void copyFrom(int target, ByteBuffer data) {
        final int src = source(target, data, false);
        GLSMBuffers.glCopyBufferSubData(target, GL15.GL_ARRAY_BUFFER, 0, 0, data.remaining());
        GLSMBuffers.glDeleteBuffers(src);
    }

    private static void awaitTransfers() {
        final TransferThread thread = Reflect.get(BackendManager.RENDER_BACKEND, "transferThread");
        thread.awaitSubmittedUpTo(TransferThread.currentSeq());
    }

    private static long pass() {
        return GlsmSdlHeadlessRig.frameManager().getRenderPassGeneration();
    }

    @ParameterizedTest
    @EnumSource(Write.class)
    void eachDrawSeesTheWriteBeforeIt(Write write) {
        try (ColorDraw draw = ColorDraw.create(colors(0, 0, 0))) {
            write.to(draw.vbo(), colors(0, 1, 0));
            drawHalf(0);
            write.to(draw.vbo(), colors(0, 0, 1));
            drawHalf(HALF);
            assertHalves(GREEN, BLUE);
        }
    }

    @ParameterizedTest(name = "next frame={0}")
    @ValueSource(booleans = { false, true })
    void aWriteToAStoreUsedBeforeTheLastSubmitKeepsThePass(boolean nextFrame) {
        try (ColorDraw other = ColorDraw.create(colors(0, 1, 0)); ColorDraw draw = ColorDraw.create(colors(0, 1, 0))) {
            drawHalf(0);
            if (nextFrame) {
                GlsmSdlHeadlessRig.endFrame();
                GlsmSdlHeadlessRig.beginFrameAndClear();
            } else {
                MemoryUtil.memFree(readBack(GL15.GL_ARRAY_BUFFER, COLOR_BYTES));
            }
            GLSMVertexInput.glBindVertexArray(other.vao());
            drawHalf(0);
            final long pass = pass();
            GLSMVertexInput.glBindVertexArray(draw.vao());
            GLSMBuffers.glBufferSubData(GL15.GL_ARRAY_BUFFER, 0, colors(0, 0, 1));
            drawHalf(HALF);
            assertEquals(pass, pass(), "the write must not end the pass");
            assertHalves(GREEN, BLUE);
        }
    }

    @Test
    void aCopyReadsTheInlineWriteToItsSource() {
        try (ColorDraw draw = ColorDraw.create(colors(1, 0, 0))) {
            final int src = source(GL31.GL_COPY_READ_BUFFER, colors(1, 0, 0), false);
            GLSMBuffers.glBindBuffer(GL43.GL_SHADER_STORAGE_BUFFER, src);
            GLSMBuffers.glBufferSubData(GL43.GL_SHADER_STORAGE_BUFFER, 0, colors(0, 1, 0));
            GLSMBuffers.glBindBuffer(GL43.GL_SHADER_STORAGE_BUFFER, 0);
            GLSMBuffers.glCopyBufferSubData(GL31.GL_COPY_READ_BUFFER, GL15.GL_ARRAY_BUFFER, 0, 0, COLOR_BYTES);
            assertDrawn(GREEN);
            GLSMBuffers.glDeleteBuffers(src);
        }
    }

    @Test
    void eachIndexedDrawSeesTheIndicesWrittenBeforeIt() {
        try (ColorDraw draw = ColorDraw.create(greenThenBlue())) {
            final int ebo = GLSMBuffers.glGenBuffers();
            GLSMBuffers.glBindBuffer(GL15.GL_ELEMENT_ARRAY_BUFFER, ebo);
            GLSMBuffers.glBufferData(GL15.GL_ELEMENT_ARRAY_BUFFER, ints(0, 1, 2), GL15.GL_DYNAMIC_DRAW);
            half(0, () -> GLSMDraws.glDrawElements(GL11.GL_TRIANGLES, 3, GL11.GL_UNSIGNED_INT, 0L));
            GLSMBuffers.glBufferSubData(GL15.GL_ELEMENT_ARRAY_BUFFER, 0, ints(4, 5, 6));
            half(HALF, () -> GLSMDraws.glDrawElements(GL11.GL_TRIANGLES, 3, GL11.GL_UNSIGNED_INT, 0L));
            assertHalves(GREEN, BLUE);
            GLSMBuffers.glDeleteBuffers(ebo);
        }
    }

    @Test
    void eachIndirectDrawSeesItsCommandAndAPartialRewriteKeepsTheOthers() {
        try (ColorDraw draw = ColorDraw.create(greenThenBlue())) {
            final int ebo = GLSMBuffers.glGenBuffers();
            final int indirect = GLSMBuffers.glGenBuffers();
            GLSMBuffers.glBindBuffer(GL15.GL_ELEMENT_ARRAY_BUFFER, ebo);
            GLSMBuffers.glBufferData(GL15.GL_ELEMENT_ARRAY_BUFFER, ints(0, 1, 2, 4, 5, 6), GL15.GL_STATIC_DRAW);
            GLSMBuffers.glBindBuffer(GL40.GL_DRAW_INDIRECT_BUFFER, indirect);
            GLSMBuffers.glBufferData(GL40.GL_DRAW_INDIRECT_BUFFER, 40L, GL15.GL_DYNAMIC_DRAW);
            GLSMBuffers.glBufferSubData(GL40.GL_DRAW_INDIRECT_BUFFER, 0, ints(3, 1, 0, 0, 0, 3, 1, 3, 0, 0));
            GLSMBuffers.glBufferSubData(GL40.GL_DRAW_INDIRECT_BUFFER, 20, ints(3, 1, 0, 0, 0));
            half(0, () -> GLSMDraws.glMultiDrawElementsIndirect(GL11.GL_TRIANGLES, GL11.GL_UNSIGNED_INT, 20L, 1, 0));
            GLSMBuffers.glBufferSubData(GL40.GL_DRAW_INDIRECT_BUFFER, 20, ints(3, 1, 3, 0, 0));
            half(HALF, () -> GLSMDraws.glMultiDrawElementsIndirect(GL11.GL_TRIANGLES, GL11.GL_UNSIGNED_INT, 20L, 1, 0));
            final ByteBuffer commands = readBack(GL40.GL_DRAW_INDIRECT_BUFFER, 40);
            assertHalves(GREEN, BLUE);
            assertEquals(ints(3, 1, 0, 0, 0, 3, 1, 3, 0, 0), commands.clear(), "rewriting command 1 must keep command 0");
            MemoryUtil.memFree(commands);
            GLSMBuffers.glDeleteBuffers(ebo);
            GLSMBuffers.glDeleteBuffers(indirect);
        }
    }

    @Test
    void aNamedWriteReachesTheShadowsAReadIsServedFrom() {
        for (int target : new int[] { GL15.GL_ARRAY_BUFFER, GL15.GL_ELEMENT_ARRAY_BUFFER, GL31.GL_UNIFORM_BUFFER }) {
            final int id = GLSMBuffers.glGenBuffers();
            GLSMBuffers.glBindBuffer(target, id);
            GLSMBuffers.glBufferData(target, ints(1, 2, 3, 4), GL15.GL_DYNAMIC_DRAW);
            for (int i = 0; i < 2; i++) MemoryUtil.memFree(readBack(target, 16));
            GLSMBuffers.glNamedBufferSubData(id, 4, ints(9));
            final ByteBuffer out = readBack(target, 16);
            assertEquals(ints(1, 9, 3, 4), out.clear(), "target 0x" + Integer.toHexString(target));
            MemoryUtil.memFree(out);
            GLSMBuffers.glBindBuffer(target, 0);
            GLSMBuffers.glDeleteBuffers(id);
        }
    }

    @Test
    void anUnsynchronizedMapOfADisjointRangeKeepsThePass() {
        try (ColorDraw draw = ColorDraw.create(greenThenBlue())) {
            drawHalf(0);
            final long pass = pass();
            mapAndPut(COLOR_BYTES, colors(1, 0, 0), RANGE_MAP | GL30.GL_MAP_UNSYNCHRONIZED_BIT);
            GLSMVertexInput.glVertexAttribPointer(0, 4, GL11.GL_FLOAT, false, 16, (long) COLOR_BYTES);
            drawHalf(HALF);
            assertEquals(pass, pass(), "an unsynchronized map must not end the pass");
            assertHalves(GREEN, RED);
        }
    }

    @Test
    void aSwapSubmitsTheWritesItsDrawsRead() {
        try (ColorDraw draw = ColorDraw.create(colors(0, 0, 0))) {
            GlsmSdlHeadlessRig.endFrame();
            GlsmSdlHeadlessRig.beginFrameAndClear();
            GLSMBuffers.glBufferSubData(GL15.GL_ARRAY_BUFFER, 0, colors(0, 1, 0));
            drawHalf(0);
            drawHalf(HALF);
            BackendManager.RENDER_BACKEND.handleSwapBuffers();
            assertHalves(GREEN, GREEN);
        }
    }

    @Test
    void aLargeWriteFollowsASmallOneAndKeepsTheRestOfTheStore() {
        final int id = GLSMBuffers.glGenBuffers();
        final ByteBuffer small = MemoryUtil.memAlloc(16);
        final ByteBuffer whole = MemoryUtil.memAlloc(2 * LARGE);
        final ByteBuffer part = MemoryUtil.memAlloc(LARGE);
        MemoryUtil.memSet(small, 1);
        MemoryUtil.memSet(whole, 2);
        MemoryUtil.memSet(part, 3);
        GLSMBuffers.glBindBuffer(GL15.GL_ARRAY_BUFFER, id);
        GLSMBuffers.glBufferData(GL15.GL_ARRAY_BUFFER, 2L * LARGE, GL15.GL_DYNAMIC_DRAW);
        GLSMBuffers.glBufferSubData(GL15.GL_ARRAY_BUFFER, 0, small);
        GLSMBuffers.glBufferSubData(GL15.GL_ARRAY_BUFFER, 0, whole);
        GLSMBuffers.glBufferSubData(GL15.GL_ARRAY_BUFFER, LARGE, part);
        awaitTransfers();
        final ByteBuffer out = readBack(GL15.GL_ARRAY_BUFFER, 2 * LARGE);
        assertEquals(2, out.get(0));
        assertEquals(3, out.get(LARGE));
        for (ByteBuffer b : new ByteBuffer[] { small, whole, part, out }) MemoryUtil.memFree(b);
        GLSMBuffers.glDeleteBuffers(id);
    }

    @ParameterizedTest
    @CsvSource({ "false, true", "false, false", "true, false" })
    void aCopyKeepsItsPlaceAmongSmallWrites(boolean persistent, boolean rewriteSource) {
        try (ColorDraw draw = ColorDraw.create(colors(0, 0, 0))) {
            final int src = source(GL31.GL_COPY_READ_BUFFER, colors(0, 1, 0), persistent);
            GLSMBuffers.glCopyBufferSubData(GL31.GL_COPY_READ_BUFFER, GL15.GL_ARRAY_BUFFER, 0, 0, COLOR_BYTES);
            GLSMBuffers.glBufferSubData(rewriteSource ? GL31.GL_COPY_READ_BUFFER : GL15.GL_ARRAY_BUFFER, 0, colors(0, 0, 1));
            assertDrawn(rewriteSource ? GREEN : BLUE);
            GLSMBuffers.glDeleteBuffers(src);
        }
    }

    private enum Inline { CLEAR, COPY_DST, PERSISTENT_COPY_DST, COPY_SRC }

    @ParameterizedTest
    @EnumSource(Inline.class)
    void aWriteAfterAnInlineOneIsNotMovedBeforeIt(Inline inline) {
        try (ColorDraw draw = ColorDraw.create(colors(1, 0, 0))) {
            final int src = source(GL31.GL_COPY_READ_BUFFER, colors(0, 1, 0), inline == Inline.PERSISTENT_COPY_DST);
            if (inline == Inline.CLEAR) {
                GLSMBuffers.glBindBuffer(GL43.GL_SHADER_STORAGE_BUFFER, draw.vbo());
                GLSMBuffers.glClearBufferSubData(GL43.GL_SHADER_STORAGE_BUFFER, GL30.GL_RGBA32F, 0, COLOR_BYTES, GL11.GL_RGBA, GL11.GL_FLOAT, colors(0, 1, 0));
                GLSMBuffers.glBindBuffer(GL43.GL_SHADER_STORAGE_BUFFER, 0);
            } else {
                GLSMBuffers.glBindBuffer(GL15.GL_ARRAY_BUFFER, inline == Inline.COPY_SRC ? draw.vbo() : src);
                GLSMVertexInput.glVertexAttribPointer(0, 4, GL11.GL_FLOAT, false, 16, 0L);
                drawHalf(0);
                GLSMBuffers.glBindBuffer(GL15.GL_ARRAY_BUFFER, draw.vbo());
                GLSMVertexInput.glVertexAttribPointer(0, 4, GL11.GL_FLOAT, false, 16, 0L);
                GLSMBuffers.glCopyBufferSubData(GL31.GL_COPY_READ_BUFFER, GL15.GL_ARRAY_BUFFER, 0, 0, COLOR_BYTES);
            }
            GLSMBuffers.glBufferSubData(inline == Inline.COPY_SRC ? GL31.GL_COPY_READ_BUFFER : GL15.GL_ARRAY_BUFFER, 0, colors(0, 0, 1));
            assertDrawn(inline == Inline.COPY_SRC ? GREEN : BLUE);
            GLSMBuffers.glDeleteBuffers(src);
        }
    }

    private static final String SSBO_FRAG = """
        #version 430 core
        layout(std430, binding = 3) readonly buffer Color { vec4 color; };
        out vec4 fragColor;
        void main() { fragColor = color; }
        """;

    private enum Respecify {
        DATA { @Override void to(int target, int id, ByteBuffer data) { GLSMBuffers.glBufferData(target, data, GL15.GL_DYNAMIC_DRAW); } },
        SIZE {
            @Override void to(int target, int id, ByteBuffer data) {
                GLSMBuffers.glBufferData(target, (long) COLOR_BYTES, GL15.GL_DYNAMIC_DRAW);
                GLSMBuffers.glNamedBufferSubData(id, 0, data);
            }
        },
        MAP {
            @Override void to(int target, int id, ByteBuffer data) {
                GLSMBuffers.glMapBufferRange(target, 0, COLOR_BYTES, PLAIN_MAP).put(data);
                GLSMBuffers.glUnmapBuffer(target);
            }
        },
        NAMED_DATA { @Override void to(int target, int id, ByteBuffer data) { GLSMBuffers.glNamedBufferData(id, data, GL15.GL_DYNAMIC_DRAW); } },
        NAMED_SIZE {
            @Override void to(int target, int id, ByteBuffer data) {
                GLSMBuffers.glNamedBufferData(id, (long) COLOR_BYTES, GL15.GL_DYNAMIC_DRAW);
                GLSMBuffers.glNamedBufferSubData(id, 0, data);
            }
        };

        abstract void to(int target, int id, ByteBuffer data);
    }

    @ParameterizedTest
    @EnumSource(Respecify.class)
    void aVertexBufferRespecifiedThroughAnotherTargetIsReboundInItsPass(Respecify respecify) {
        try (ColorDraw draw = ColorDraw.create(colors(0, 1, 0))) {
            drawHalf(0);
            final long pass = pass();
            GLSMBuffers.glBindBuffer(GL31.GL_COPY_WRITE_BUFFER, draw.vbo());
            respecify.to(GL31.GL_COPY_WRITE_BUFFER, draw.vbo(), colors(0, 0, 1));
            drawHalf(HALF);
            assertEquals(pass, pass(), "a respecified store must not end the pass");
            assertHalves(GREEN, BLUE);
        }
    }

    @ParameterizedTest(name = "respecify={0}")
    @ValueSource(booleans = { false, true })
    void eachDrawSeesTheStorageBufferWriteBeforeIt(boolean respecify) {
        final int program = GlTestSupport.program(GlsmSdlHeadlessRig.FULLSCREEN_VERTEX, SSBO_FRAG);
        final int ssbo = source(GL43.GL_SHADER_STORAGE_BUFFER, colors(0, 1, 0), false);
        GLSMBuffers.glBindBufferBase(GL43.GL_SHADER_STORAGE_BUFFER, 3, ssbo);
        GLSMBuffers.glBindBuffer(GL31.GL_COPY_WRITE_BUFFER, ssbo);
        GLSMPrograms.glUseProgram(program);
        drawHalf(0);
        if (respecify) GLSMBuffers.glBufferData(GL43.GL_SHADER_STORAGE_BUFFER, colors(0, 0, 1), GL15.GL_DYNAMIC_DRAW);
        else GLSMBuffers.glBufferSubData(GL31.GL_COPY_WRITE_BUFFER, 0, colors(0, 0, 1));
        drawHalf(HALF);
        assertHalves(GREEN, BLUE);
        GLSMPrograms.glUseProgram(0);
        GLSMBuffers.glBindBufferBase(GL43.GL_SHADER_STORAGE_BUFFER, 3, 0);
        GLSMBuffers.glDeleteBuffers(ssbo);
        GLSMPrograms.glDeleteProgram(program);
    }

    @Test
    void eachQuadDrawReadsItsOwnClientIndicesInOnePass() {
        try (ColorDraw draw = ColorDraw.create(greenThenBlue())) {
            half(0, () -> GLSMDraws.glDrawElements(GL11.GL_QUADS, ints(0, 1, 3, 2).asIntBuffer()));
            final long pass = pass();
            half(HALF, () -> GLSMDraws.glDrawElements(GL11.GL_QUADS, ints(4, 5, 7, 6).asIntBuffer()));
            assertEquals(pass, pass(), "both draws must share one pass");
            assertHalves(GREEN, BLUE);
        }
    }

    private enum ClientIndices {
        SHORTS {
            @Override void draw(int first) {
                GLSMDraws.glDrawElements(GL11.GL_TRIANGLES, BufferUtils.createShortBuffer(3).put((short) first).put((short) (first + 1)).put((short) (first + 2)).flip());
            }
        },
        INTS {
            @Override void draw(int first) { GLSMDraws.glDrawElements(GL11.GL_TRIANGLES, ints(first, first + 1, first + 2).asIntBuffer()); }
        },
        COUNT_AND_TYPE {
            @Override void draw(int first) { GLSMDraws.glDrawElements(GL11.GL_TRIANGLES, 3, GL11.GL_UNSIGNED_INT, ints(first, first + 1, first + 2)); }
        };

        abstract void draw(int first);
    }

    @ParameterizedTest
    @EnumSource(ClientIndices.class)
    void eachTriangleDrawReadsItsOwnClientIndices(ClientIndices indices) {
        try (ColorDraw draw = ColorDraw.create(greenThenBlue())) {
            half(0, () -> indices.draw(0));
            half(HALF, () -> indices.draw(4));
            assertHalves(GREEN, BLUE);
        }
    }

    @Test
    void anUnknownClientIndexTypeRaisesInvalidEnum() {
        try (ColorDraw draw = ColorDraw.create(greenThenBlue())) {
            GLSMQueries.glGetError();
            GLSMDraws.glDrawElements(GL11.GL_TRIANGLES, 3, GL11.GL_FLOAT, ints(0, 1, 2));
            assertEquals(GL11.GL_INVALID_ENUM, GLSMQueries.glGetError());
        }
    }

    @Test
    void releasingARenderThreadSubmitsTheWritesItsDrawsRead() throws Exception {
        GlsmSdlHeadlessRig.endFrame();
        TestThreads.run("release-thread", () -> {
            final RenderBackend backend = BackendManager.RENDER_BACKEND;
            backend.onFrameBegin();
            try (ColorDraw draw = ColorDraw.create(colors(1, 0, 0))) {
                backend.onFrameEnd();
                backend.onFrameBegin();
                GlsmSdlHeadlessRig.bindTarget();
                GLSMBuffers.glBufferSubData(GL15.GL_ARRAY_BUFFER, 0, colors(0, 1, 0));
                drawHalf(0);
                drawHalf(HALF);
            }
            backend.onRenderThreadReleased(Thread.currentThread());
        });
        assertHalves(GREEN, GREEN);
    }

    @Test
    void aFrameBegunTwiceKeepsTheDrawsOfItsFirstHalf() {
        try (ColorDraw draw = ColorDraw.create(colors(0, 1, 0))) {
            BackendManager.RENDER_BACKEND.handleSwapBuffers();
            drawHalf(0);
            BackendManager.RENDER_BACKEND.onFrameBegin();
            GLSMBuffers.glBufferSubData(GL15.GL_ARRAY_BUFFER, 0, colors(0, 0, 1));
            drawHalf(HALF);
            assertHalves(GREEN, BLUE);
        }
    }

    @ParameterizedTest(name = "{0} after a swap={1}")
    @CsvSource({ "SUB, false", "CLEAR, false", "COPY, false", "SUB, true" })
    void aWriteIsNotOverwrittenByAnEarlierMappedOne(Write write, boolean swap) {
        final int storage = PERSISTENT_STORAGE | GL44.GL_DYNAMIC_STORAGE_BIT;
        try (ColorDraw draw = ColorDraw.create(colors(1, 0, 0))) {
            final int id = GLSMBuffers.glGenBuffers();
            GLSMBuffers.glBindBuffer(GL15.GL_ARRAY_BUFFER, id);
            GLSMBuffers.glBufferStorage(GL15.GL_ARRAY_BUFFER, (long) COLOR_BYTES, storage);
            GLSMVertexInput.glVertexAttribPointer(0, 4, GL11.GL_FLOAT, false, 16, 0L);
            final ByteBuffer mapped = GLSMBuffers.glMapBufferRange(GL15.GL_ARRAY_BUFFER, 0, COLOR_BYTES, PERSISTENT_MAP);
            if (swap) BackendManager.RENDER_BACKEND.handleSwapBuffers();
            mapped.put(colors(0, 1, 0));
            GLSMBuffers.glFlushMappedBufferRange(GL15.GL_ARRAY_BUFFER, 0, COLOR_BYTES);
            write.to(id, colors(0, 0, 1));
            assertDrawn(BLUE);
            GLSMBuffers.glDeleteBuffers(id);
        }
    }

    @Test
    void aCopyReadsTheMappedWriteToItsSource() {
        try (ColorDraw draw = ColorDraw.create(colors(1, 0, 0))) {
            final int src = GLSMBuffers.glGenBuffers();
            GLSMBuffers.glBindBuffer(GL31.GL_COPY_READ_BUFFER, src);
            GLSMBuffers.glBufferStorage(GL31.GL_COPY_READ_BUFFER, 2L * COLOR_BYTES, PERSISTENT_STORAGE);
            GLSMBuffers.glMapBufferRange(GL31.GL_COPY_READ_BUFFER, 0, COLOR_BYTES, PERSISTENT_MAP).put(colors(0, 1, 0));
            GLSMBuffers.glFlushMappedBufferRange(GL31.GL_COPY_READ_BUFFER, 0, COLOR_BYTES);
            GLSMBuffers.glBufferData(GL15.GL_ARRAY_BUFFER, 2L * COLOR_BYTES, GL15.GL_DYNAMIC_DRAW);
            GLSMBuffers.glCopyBufferSubData(GL31.GL_COPY_READ_BUFFER, GL15.GL_ARRAY_BUFFER, 0, 0, 2L * COLOR_BYTES);
            assertDrawn(GREEN);
            GLSMBuffers.glDeleteBuffers(src);
        }
    }

    private static ByteBuffer ints(int... values) {
        final ByteBuffer data = BufferUtils.createByteBuffer(values.length * Integer.BYTES);
        data.asIntBuffer().put(values);
        return data;
    }

    private static ByteBuffer greenThenBlue() {
        final ByteBuffer data = BufferUtils.createByteBuffer(8 * 16);
        for (int i = 0; i < 8; i++) data.putFloat(0).putFloat(i < 4 ? 1 : 0).putFloat(i < 4 ? 0 : 1).putFloat(1.0f);
        return data.flip();
    }

    private static ByteBuffer colors(int r, int g, int b) {
        final ByteBuffer data = BufferUtils.createByteBuffer(48);
        for (int i = 0; i < 3; i++) data.putFloat(r).putFloat(g).putFloat(b).putFloat(1.0f);
        return data.flip();
    }

    private static void drawHalf(int x) {
        half(x, () -> GLSMDraws.glDrawArrays(GL11.GL_TRIANGLES, 0, 3));
    }

    private static void assertDrawn(int color) {
        drawHalf(0);
        drawHalf(HALF);
        assertHalves(color, color);
    }
}
