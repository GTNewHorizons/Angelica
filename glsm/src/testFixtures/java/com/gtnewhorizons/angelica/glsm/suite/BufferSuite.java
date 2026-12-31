package com.gtnewhorizons.angelica.glsm.suite;

import com.gtnewhorizons.angelica.glsm.BufferContents;
import com.gtnewhorizons.angelica.glsm.GLSMBuffers;
import com.gtnewhorizons.angelica.glsm.GLSMDraws;
import com.gtnewhorizons.angelica.glsm.GLSMPrograms;
import com.gtnewhorizons.angelica.glsm.GLSMRasterizer;
import com.gtnewhorizons.angelica.glsm.GLSMVertexInput;
import com.gtnewhorizons.angelica.glsm.RenderSystem;
import com.gtnewhorizons.angelica.glsm.backend.BackendManager;
import com.gtnewhorizons.angelica.glsm.streaming.PersistentStreamingBuffer;
import com.gtnewhorizons.angelica.glsm.streaming.StreamingUploader;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL12;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL30;
import org.lwjgl.opengl.GL31;
import org.lwjgl.opengl.GL32;
import org.lwjgl.opengl.GL40;
import org.lwjgl.opengl.GL43;
import org.lwjgl.opengl.GL44;

import java.nio.ByteBuffer;
import java.nio.IntBuffer;
import java.util.Arrays;
import java.util.function.Consumer;
import java.util.function.IntConsumer;
import java.util.stream.Stream;

import static com.gtnewhorizons.angelica.glsm.suite.Buf.pattern;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

public abstract class BufferSuite extends GlSuite {

    private static final int SIZE = 4096;
    private static final int W = GL31.GL_COPY_WRITE_BUFFER;
    private static final int UBO = GL31.GL_UNIFORM_BUFFER;
    private static final int ARRAY = GL15.GL_ARRAY_BUFFER;
    private static final int SSBO = GL43.GL_SHADER_STORAGE_BUFFER;
    private static final int STATIC = GL15.GL_STATIC_DRAW;
    private static final int DYNAMIC = GL15.GL_DYNAMIC_DRAW;
    private static final int READ = GL30.GL_MAP_READ_BIT;
    private static final int WRITE = GL30.GL_MAP_WRITE_BIT;
    private static final int RANGE = GL30.GL_MAP_INVALIDATE_RANGE_BIT;
    private static final int WHOLE = GL30.GL_MAP_INVALIDATE_BUFFER_BIT;
    private static final int FLUSH = GL30.GL_MAP_FLUSH_EXPLICIT_BIT;
    private static final int UNSYNCHRONIZED = GL30.GL_MAP_UNSYNCHRONIZED_BIT;
    private static final int PERSISTENT = GL44.GL_MAP_PERSISTENT_BIT;
    private static final int COHERENT = PERSISTENT | GL44.GL_MAP_COHERENT_BIT;

    private int withUsage(int usage, int size, int seed) {
        final int buffer = buf.gen();
        GLSMBuffers.glBindBuffer(W, buffer);
        GLSMBuffers.glBufferData(W, Buf.direct(pattern(size, seed)), usage);
        GLSMBuffers.glBindBuffer(W, 0);
        return buffer;
    }

    private int immutable(int flags, int size, int seed) {
        require(Need.BUFFER_STORAGE);
        final int buffer = buf.gen();
        GLSMBuffers.glBindBuffer(W, buffer);
        GLSMBuffers.glBufferStorage(W, Buf.direct(pattern(size, seed)), flags);
        GLSMBuffers.glBindBuffer(W, 0);
        return buffer;
    }

    private static byte[] patched(byte[] bytes, int at, byte[] patch) {
        final byte[] out = bytes.clone();
        System.arraycopy(patch, 0, out, at, patch.length);
        return out;
    }

    private static void put(ByteBuffer mapped, int at, byte[] bytes) {
        for (int i = 0; i < bytes.length; i++) mapped.put(at + i, bytes[i]);
    }

    private static void assertBytes(byte[] expected, int buffer, String what) {
        assertArrayEquals(expected, Buf.read(buffer, 0L, expected.length), what);
    }

    static Stream<Arguments> stores() {
        return Stream.of(1, SIZE, 1 << 20, 9 << 20).flatMap(size -> Stream.of(
            Arguments.of(size, "STATIC_DRAW", false, STATIC), Arguments.of(size, "STREAM_DRAW", false, GL15.GL_STREAM_DRAW), Arguments.of(size, "STATIC_READ", false, GL15.GL_STATIC_READ),
            Arguments.of(size, "storage without flags", true, 0), Arguments.of(size, "storage to write to", true, WRITE | COHERENT), Arguments.of(size, "storage to read from", true, READ)));
    }

    @ParameterizedTest(name = "{0} bytes, {1}")
    @MethodSource("stores")
    void dataIsReadBack(int size, String kind, boolean storage, int usageOrFlags) {
        final int buffer = storage ? immutable(usageOrFlags, size, size) : withUsage(usageOrFlags, size, size);
        assertBytes(pattern(size, size), buffer, "all of it");
        if (size > 8) assertArrayEquals(Arrays.copyOfRange(pattern(size, size), size / 2, size / 2 + 8), Buf.read(buffer, size / 2, 8), "a part");
    }

    private static Arguments known(String after, Need need, IntConsumer action) {
        return Arguments.of(after, need, true, action);
    }

    private static Arguments unknown(String after, Need need, IntConsumer action) {
        return Arguments.of(after, need, false, action);
    }

    static Stream<Arguments> changes() {
        final ByteBuffer data = Buf.direct(pattern(64, 2));
        return Stream.of(
            known("nothing else", null, b -> {}),
            known("data", null, b -> GLSMBuffers.glBufferData(ARRAY, data, DYNAMIC)),
            known("data from an int array", null, b -> GLSMBuffers.glBufferData(ARRAY, Buf.ints(pattern(64, 2)), STATIC)),
            known("data from a float array", null, b -> GLSMBuffers.glBufferData(ARRAY, new float[] {1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14, 15, 16}, STATIC)),
            known("named data", Need.GL_45, b -> GLSMBuffers.glNamedBufferData(b, data, STATIC)),
            known("sub data", null, b -> GLSMBuffers.glBufferSubData(ARRAY, 16L, Buf.direct(pattern(32, 3)))),
            known("named sub data", Need.GL_45, b -> GLSMBuffers.glNamedBufferSubData(b, 16L, Buf.direct(pattern(32, 3)))),
            known("sub data past the end", null, b -> GLSMBuffers.glBufferSubData(ARRAY, 48L, Buf.direct(pattern(32, 3)))),
            known("sub data into storage without flags", Need.BUFFER_STORAGE, b -> {
                GLSMBuffers.glBufferStorage(ARRAY, data, 0);
                GLSMBuffers.glBufferSubData(ARRAY, 0L, Buf.direct(pattern(32, 3)));
            }),
            known("sub data into dynamic storage", Need.BUFFER_STORAGE, b -> {
                GLSMBuffers.glBufferStorage(ARRAY, data, GL44.GL_DYNAMIC_STORAGE_BIT);
                GLSMBuffers.glBufferSubData(ARRAY, 0L, Buf.direct(pattern(32, 3)));
            }),
            known("data on storage", Need.BUFFER_STORAGE, b -> {
                GLSMBuffers.glBufferStorage(ARRAY, data, 0);
                GLSMBuffers.glBufferData(ARRAY, Buf.direct(pattern(64, 3)), STATIC);
            }),
            unknown("data to stream", null, b -> GLSMBuffers.glBufferData(ARRAY, data, GL15.GL_STREAM_DRAW)),
            unknown("persistent storage", Need.BUFFER_STORAGE, b -> GLSMBuffers.glBufferStorage(ARRAY, data, WRITE | COHERENT)),
            unknown("a mapping", null, b -> {
                put(GLSMBuffers.glMapBufferRange(ARRAY, 0L, 64L, WRITE), 0, pattern(64, 3));
                GLSMBuffers.glUnmapBuffer(ARRAY);
            }),
            unknown("a whole mapping", null, b -> {
                put(GLSMBuffers.glMapBuffer(ARRAY, GL15.GL_WRITE_ONLY), 0, pattern(64, 3));
                GLSMBuffers.glUnmapBuffer(ARRAY);
            }),
            unknown("a copy", null, b -> GLSMBuffers.glCopyBufferSubData(W, ARRAY, 0L, 0L, 32L)),
            unknown("a clear", Need.GL_43, b -> GLSMBuffers.glClearBufferData(ARRAY, GL30.GL_R32UI, GL30.GL_RED_INTEGER, GL11.GL_UNSIGNED_INT, Buf.words(7))),
            unknown("a bind as storage", Need.SSBO, b -> GLSMBuffers.glBindBufferBase(SSBO, 0, b)),
            unknown("data while bound as storage", Need.SSBO, b -> {
                GLSMBuffers.glBindBufferBase(SSBO, 0, b);
                GLSMBuffers.glBufferData(ARRAY, data, STATIC);
            }));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("changes")
    void theCopyIsWhatTheBufferHolds(String after, Need need, boolean known, IntConsumer action) {
        if (need != null) require(need);
        final int buffer = buf.gen();
        GLSMBuffers.glBindBuffer(W, withUsage(DYNAMIC, 64, 4));
        GLSMBuffers.glBindBuffer(ARRAY, buffer);
        GLSMBuffers.glBufferData(ARRAY, Buf.direct(pattern(64, 1)), STATIC);
        action.accept(buffer);
        GlState.takeError();
        GLSMBuffers.glBindBuffer(ARRAY, buffer);
        final ByteBuffer held = Buf.unwritten(64);
        BackendManager.RENDER_BACKEND.getBufferSubData(ARRAY, 0L, held);
        final ByteBuffer copy = Buf.unwritten(64);
        assertEquals(known, BufferContents.read(buffer, 0L, copy), "known without asking the driver");
        if (known) assertArrayEquals(Buf.bytes(held), Buf.bytes(copy));
    }

    enum Elements { SHORT, INT, FLOAT, DOUBLE }

    @ParameterizedTest(name = "{0}")
    @EnumSource(Elements.class)
    void typedBuffersCountFromTheirPosition(Elements type) {
        final int buffer = withUsage(STATIC, 96, 1);
        final ByteBuffer source = Buf.direct(pattern(80, 5));
        final ByteBuffer out = Buf.unwritten(80);
        final byte[] sent = Arrays.copyOfRange(pattern(80, 5), 16, 80);
        GLSMBuffers.glBindBuffer(W, buffer);
        switch (type) {
            case SHORT -> GLSMBuffers.glBufferSubData(W, 0L, source.asShortBuffer().position(8));
            case INT -> GLSMBuffers.glBufferSubData(W, 0L, source.asIntBuffer().position(4));
            case FLOAT -> GLSMBuffers.glBufferSubData(W, 0L, source.asFloatBuffer().position(4));
            case DOUBLE -> GLSMBuffers.glBufferSubData(W, 0L, source.asDoubleBuffer().position(2));
        }
        assertBytes(patched(pattern(96, 1), 0, sent), buffer, "sub data");
        GLSMBuffers.glBindBuffer(W, buffer);
        switch (type) {
            case SHORT -> GLSMBuffers.glBufferData(W, source.asShortBuffer().position(8), STATIC);
            case INT -> GLSMBuffers.glBufferData(W, source.asIntBuffer().position(4), STATIC);
            case FLOAT -> GLSMBuffers.glBufferData(W, source.asFloatBuffer().position(4), STATIC);
            case DOUBLE -> GLSMBuffers.glBufferData(W, source.asDoubleBuffer().position(2), STATIC);
        }
        assertEquals(64, GLSMBuffers.glGetBufferParameteri(W, GL15.GL_BUFFER_SIZE));
        switch (type) {
            case SHORT -> GLSMBuffers.glGetBufferSubData(W, 0L, out.asShortBuffer().position(8));
            case INT -> GLSMBuffers.glGetBufferSubData(W, 0L, out.asIntBuffer().position(4));
            case FLOAT -> GLSMBuffers.glGetBufferSubData(W, 0L, out.asFloatBuffer().position(4));
            case DOUBLE -> GLSMBuffers.glGetBufferSubData(W, 0L, out.asDoubleBuffer().position(2));
        }
        assertArrayEquals(patched(Buf.bytes(Buf.unwritten(80)), 16, sent), Buf.bytes(out), "data and readback");
    }

    @Test
    void arraysAreUploadedWhole() {
        final int buffer = withUsage(STATIC, 4, 1);
        GLSMBuffers.glBindBuffer(W, buffer);
        GLSMBuffers.glBufferData(W, new int[] {1, -2, 3}, STATIC);
        assertArrayEquals(new int[] {1, -2, 3}, Buf.ints(buffer, 3));
        GLSMBuffers.glBindBuffer(W, buffer);
        GLSMBuffers.glBufferData(W, new float[] {1.5f, -2.0f}, STATIC);
        assertArrayEquals(new float[] {1.5f, -2.0f}, Buf.floats(Buf.read(buffer, 0L, 8)));
    }

    @Test
    void namedDataTakesAFloatBuffer() {
        require(Need.GL_45);
        final int buffer = withUsage(STATIC, 4, 1);
        GLSMBuffers.glNamedBufferData(buffer, Buf.words(Buf.bits(7.0f, 1.5f, -2.0f)).asFloatBuffer().position(1), STATIC);
        assertArrayEquals(new float[] {1.5f, -2.0f}, Buf.floats(Buf.read(buffer, 0L, 8)));
    }

    @Test
    void aBufferIsMadeWithItsData() {
        final int buffer = RenderSystem.bufferStorage(ARRAY, Buf.words(Buf.bits(7.0f, 1.5f, -2.0f)).asFloatBuffer(), STATIC);
        assertArrayEquals(new float[] {7.0f, 1.5f, -2.0f}, Buf.floats(Buf.read(buffer, 0L, 12)));
        GLSMBuffers.glDeleteBuffers(buffer);
    }

    @Test
    void onlyTheRemainingNamesAreDeleted() {
        final int[] names = {withUsage(STATIC, 4, 1), withUsage(STATIC, 4, 1), withUsage(STATIC, 4, 1)};
        final IntBuffer view = BufferUtils.createIntBuffer(3);
        view.put(names).position(1).limit(2);
        GLSMBuffers.glDeleteBuffers(view);
        for (int i = 0; i < 3; i++) assertEquals(i != 1, GLSMBuffers.glIsBuffer(names[i]), "name " + i);
    }

    @ParameterizedTest(name = "{0}")
    @ValueSource(strings = {"plain", "base", "range", "none after glCreateBuffers"})
    void theFirstBindMakesTheBuffer(String bind) {
        final boolean created = bind.equals("none after glCreateBuffers");
        if (created) require(Need.GL_45);
        final int buffer = created ? GLSMBuffers.glCreateBuffers() : buf.gen();
        assertEquals(created, GLSMBuffers.glIsBuffer(buffer), "before a bind");
        if (!created) switch (bind) {
            case "plain" -> GLSMBuffers.glBindBuffer(W, buffer);
            case "base" -> GLSMBuffers.glBindBufferBase(UBO, 0, buffer);
            default -> GLSMBuffers.glBindBufferRange(UBO, 0, buffer, 0L, 16L);
        }
        assertTrue(GLSMBuffers.glIsBuffer(buffer));
        GLSMBuffers.glDeleteBuffers(buffer);
    }

    private static Arguments update(String store, String update, int access) {
        return Arguments.of(store, update, access);
    }

    static Stream<Arguments> updates() {
        return Stream.concat(
            Stream.of(update("immutable", "sub data", 0), update("immutable", "copy", 0)),
            Stream.of("static", "dynamic").flatMap(store -> Stream.of(
                update(store, "sub data", 0), update(store, "copy", 0), update(store, "map", WRITE), update(store, "map for both", WRITE | READ),
                update(store, "map, invalidate the range", WRITE | RANGE), update(store, "map, invalidate the buffer", WRITE | WHOLE),
                update(store, "map unsynchronized", WRITE | UNSYNCHRONIZED), update(store, "map and flush", WRITE | FLUSH),
                update(store, "map, invalidate the range and flush", WRITE | RANGE | FLUSH))));
    }

    private void apply(int buffer, String update, int access, int offset, int length) {
        if (update.equals("sub data")) Buf.write(buffer, offset, Buf.direct(pattern(length, 2)));
        if (update.equals("copy")) Buf.copy(withUsage(STATIC, length, 2), 0L, buffer, offset, length);
        if (access == 0) return;
        GLSMBuffers.glBindBuffer(W, buffer);
        final ByteBuffer mapped = GLSMBuffers.glMapBufferRange(W, offset, length, access);
        assertEquals(length, mapped.capacity());
        if ((access & READ) != 0) assertArrayEquals(Arrays.copyOfRange(pattern(SIZE, 1), offset, offset + length), Buf.bytes(mapped), "a map for both sees the contents");
        put(mapped, 0, pattern(length, 2));
        if ((access & FLUSH) != 0) {
            GLSMBuffers.glFlushMappedBufferRange(W, 0L, length / 2);
            GLSMBuffers.glFlushMappedBufferRange(W, length / 2, length - length / 2);
        }
        assertTrue(GLSMBuffers.glUnmapBuffer(W));
        GLSMBuffers.glBindBuffer(W, 0);
    }

    @ParameterizedTest(name = "{0}, {1}")
    @MethodSource("updates")
    void copiesSeeTheUpdatesBeforeThem(String store, String update, int access) {
        final int offset = store.equals("static") ? 64 : 67;
        final int length = store.equals("static") ? 256 : 1001;
        final byte[] after = patched(pattern(SIZE, 1), offset, pattern(length, 2));
        for (boolean referenced : (access & UNSYNCHRONIZED) != 0 ? new boolean[] {false} : new boolean[] {false, true}) {
            final int buffer = store.equals("immutable") ? immutable(GL44.GL_DYNAMIC_STORAGE_BIT, SIZE, 1) : withUsage(store.equals("static") ? STATIC : DYNAMIC, SIZE, 1);
            final int earlier = buf.empty(SIZE);
            final int later = buf.empty(SIZE);
            if (referenced) Buf.copy(buffer, 0L, earlier, 0L, SIZE);
            apply(buffer, update, access, offset, length);
            Buf.copy(buffer, 0L, later, 0L, SIZE);
            if (referenced) assertBytes(pattern(SIZE, 1), earlier, "the copy before");
            if ((access & WHOLE) != 0) {
                assertArrayEquals(pattern(length, 2), Buf.read(later, offset, length), "the copy after");
                continue;
            }
            assertBytes(after, later, "the copy after");
            assertBytes(after, buffer, "a readback");
        }
    }

    @Test
    void newDataLeavesTheOldToTheCopyBefore() {
        final int buffer = withUsage(GL15.GL_STREAM_DRAW, SIZE, 1);
        final int[] copies = {buf.empty(SIZE), buf.empty(SIZE)};
        Buf.copy(buffer, 0L, copies[0], 0L, SIZE);
        GLSMBuffers.glBindBuffer(ARRAY, buffer);
        GLSMBuffers.glBufferData(ARRAY, Buf.direct(pattern(SIZE, 2)), GL15.GL_STREAM_DRAW);
        Buf.copy(buffer, 0L, copies[1], 0L, SIZE);
        for (int i = 0; i < 2; i++) assertBytes(pattern(SIZE, 1 + i), copies[i], "copy " + i);
    }

    @Test
    void aLargeBufferIsUpdatedInOrder() {
        final int large = 10 << 20;
        final int buffer = withUsage(STATIC, large, 1);
        final int[] copies = {buf.empty(SIZE), buf.empty(SIZE)};
        Buf.copy(buffer, 0L, copies[0], 0L, SIZE);
        GLSMDraws.glFlush();
        Buf.write(buffer, 16L, Buf.direct(pattern(64, 2)));
        Buf.copy(buffer, 0L, copies[1], 0L, SIZE);
        Buf.write(buffer, 0L, Buf.direct(pattern(large, 3)));
        Buf.write(buffer, large / 2, Buf.direct(pattern(large / 2, 4)));
        assertBytes(pattern(SIZE, 1), copies[0], "before the updates");
        assertBytes(patched(pattern(SIZE, 1), 16, pattern(64, 2)), copies[1], "after a small one");
        assertBytes(patched(pattern(large, 3), large / 2, pattern(large / 2, 4)), buffer, "after two large ones");
    }

    @Test
    void copiesFollowEachOther() {
        final int a = withUsage(STATIC, SIZE, 1);
        final int b = withUsage(STATIC, SIZE, 2);
        final int c = withUsage(STATIC, SIZE, 3);
        Buf.copy(a, 0L, b, 0L, SIZE);
        Buf.write(a, 0L, Buf.direct(pattern(SIZE, 4)));
        Buf.copy(b, 0L, c, 0L, SIZE);
        Buf.copy(a, 0L, b, 0L, 16L);
        Buf.copy(a, 0L, a, 2048L, 64L);
        final int source = withUsage(STATIC, 32, 5);
        Buf.copy(source, 0L, a, 0L, 32L);
        GLSMBuffers.glDeleteBuffers(source);
        assertBytes(pattern(SIZE, 1), c, "c got b after the first copy");
        assertBytes(patched(pattern(SIZE, 1), 0, Arrays.copyOf(pattern(SIZE, 4), 16)), b, "b");
        assertBytes(patched(patched(pattern(SIZE, 4), 2048, Arrays.copyOf(pattern(SIZE, 4), 64)), 0, pattern(32, 5)), a, "a, from itself and from a deleted buffer");
    }

    static Stream<Arguments> usages() {
        return Stream.of(
            Arguments.of("STATIC_DRAW", STATIC), Arguments.of("DYNAMIC_DRAW", DYNAMIC), Arguments.of("STREAM_DRAW", GL15.GL_STREAM_DRAW), Arguments.of("DYNAMIC_READ", GL15.GL_DYNAMIC_READ), Arguments.of("STREAM_READ", GL15.GL_STREAM_READ));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("usages")
    void aMappingSeesWhatACopyWrote(String name, int usage) {
        final int buffer = withUsage(usage, SIZE, 1);
        Buf.copy(withUsage(STATIC, SIZE, 7), 0L, buffer, 0L, SIZE);
        GLSMBuffers.glBindBuffer(W, buffer);
        assertArrayEquals(Arrays.copyOf(pattern(SIZE, 7), 100), Buf.bytes(GLSMBuffers.glMapBuffer(W, GL15.GL_READ_ONLY, 100L, null)), "mapped for reading, with a view of 100 bytes");
        assertTrue(GLSMBuffers.glUnmapBuffer(W));
        Buf.copy(withUsage(STATIC, SIZE, 8), 0L, buffer, 0L, SIZE);
        GLSMBuffers.glBindBuffer(W, buffer);
        final ByteBuffer mapped = GLSMBuffers.glMapBufferRange(W, 0L, SIZE, READ | WRITE);
        assertArrayEquals(pattern(SIZE, 8), Buf.bytes(mapped), "mapped for both");
        put(mapped, 100, pattern(16, 2));
        assertTrue(GLSMBuffers.glUnmapBuffer(W));
        assertBytes(patched(pattern(SIZE, 8), 100, pattern(16, 2)), buffer, "after the unmap");
        Buf.write(buffer, 0L, Buf.direct(pattern(SIZE, 9)));
        assertBytes(pattern(SIZE, 9), buffer, "after a write");
    }

    @Test
    void whatAMappingLeavesOutStays() {
        final int buffer = withUsage(STATIC, SIZE, 1);
        Buf.copy(withUsage(STATIC, SIZE, 7), 0L, buffer, 0L, SIZE);
        GLSMBuffers.glBindBuffer(W, buffer);
        put(GLSMBuffers.glMapBufferRange(W, 1024L, 512L, WRITE), 8, pattern(16, 2));
        GLSMBuffers.glUnmapBuffer(W);
        final ByteBuffer flushed = GLSMBuffers.glMapBufferRange(W, 2048L, 2048L, WRITE | FLUSH);
        put(flushed, 100, pattern(50, 5));
        put(flushed, 1500, pattern(8, 6));
        GLSMBuffers.glFlushMappedBufferRange(W, 100L, 50L);
        GLSMBuffers.glFlushMappedBufferRange(W, 1500L, 8L);
        GLSMBuffers.glUnmapBuffer(W);
        assertBytes(patched(patched(patched(pattern(SIZE, 7), 1032, pattern(16, 2)), 2148, pattern(50, 5)), 3548, pattern(8, 6)), buffer, "patched");
    }

    @Test
    void twoBuffersAreMappedAtTheSameTime() {
        final int[] buffers = {withUsage(DYNAMIC, SIZE, 1), withUsage(DYNAMIC, SIZE, 1)};
        final int[] targets = {ARRAY, UBO};
        final ByteBuffer[] mapped = new ByteBuffer[2];
        for (int i = 0; i < 2; i++) {
            GLSMBuffers.glBindBuffer(targets[i], buffers[i]);
            mapped[i] = i == 0 ? GLSMBuffers.glMapBufferRange(ARRAY, 0L, SIZE, WRITE | WHOLE) : GLSMBuffers.glMapBuffer(UBO, GL15.GL_WRITE_ONLY);
        }
        for (int i = 0; i < 2; i++) put(mapped[i], 0, pattern(SIZE, 3 + i));
        for (int target : targets) assertTrue(GLSMBuffers.glUnmapBuffer(target));
        for (int i = 0; i < 2; i++) assertBytes(pattern(SIZE, 3 + i), buffers[i], "buffer " + i);
    }

    private static int parameter(int name) {
        return GLSMBuffers.glGetBufferParameteri(W, name);
    }

    private static Arguments specified(String how, Need need, int size, IntConsumer specify) {
        return Arguments.of(how, need, size, specify);
    }

    static Stream<Arguments> specifications() {
        final ByteBuffer data = Buf.direct(pattern(80, 3));
        return Stream.of(
            specified("data of a size", null, 48, b -> GLSMBuffers.glBufferData(W, 48L, STATIC)),
            specified("data of size 0", null, 0, b -> GLSMBuffers.glBufferData(W, 0L, STATIC)),
            specified("data from bytes", null, 80, b -> GLSMBuffers.glBufferData(W, data, STATIC)),
            specified("data from shorts", null, 78, b -> GLSMBuffers.glBufferData(W, data.asShortBuffer().position(1), STATIC)),
            specified("data from ints", null, 76, b -> GLSMBuffers.glBufferData(W, data.asIntBuffer().position(1), STATIC)),
            specified("data from floats", null, 76, b -> GLSMBuffers.glBufferData(W, data.asFloatBuffer().position(1), STATIC)),
            specified("data from doubles", null, 72, b -> GLSMBuffers.glBufferData(W, data.asDoubleBuffer().position(1), STATIC)),
            specified("data from longs", null, 72, b -> GLSMBuffers.glBufferData(W, data.asLongBuffer().position(1), STATIC)),
            specified("data from an int array", null, 12, b -> GLSMBuffers.glBufferData(W, new int[3], STATIC)),
            specified("data from a float array", null, 12, b -> GLSMBuffers.glBufferData(W, new float[3], STATIC)),
            specified("data from a short array", null, 6, b -> GLSMBuffers.glBufferData(W, new short[3], STATIC)),
            specified("data from a double array", null, 24, b -> GLSMBuffers.glBufferData(W, new double[3], STATIC)),
            specified("data smaller, then larger", null, 80, b -> {
                GLSMBuffers.glBufferData(W, 16L, STATIC);
                GLSMBuffers.glBufferData(W, data, STATIC);
            }),
            specified("named data of a size", Need.GL_45, 48, b -> GLSMBuffers.glNamedBufferData(b, 48L, STATIC)),
            specified("named data from bytes", Need.GL_45, 80, b -> GLSMBuffers.glNamedBufferData(b, data, STATIC)),
            specified("named data from floats", Need.GL_45, 76, b -> GLSMBuffers.glNamedBufferData(b, data.asFloatBuffer().position(1), STATIC)),
            specified("named data from an int array", Need.GL_45, 12, b -> GLSMBuffers.glNamedBufferData(b, new int[3], STATIC)),
            specified("storage of a size", Need.BUFFER_STORAGE, 48, b -> GLSMBuffers.glBufferStorage(W, 48L, 0)),
            specified("storage from bytes", Need.BUFFER_STORAGE, 80, b -> GLSMBuffers.glBufferStorage(W, data, 0)),
            specified("storage from an int array", Need.BUFFER_STORAGE, 12, b -> GLSMBuffers.glBufferStorage(W, new int[3], 0)));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("specifications")
    void aBufferHasTheSizeItWasGivenLast(String how, Need need, int size, IntConsumer specify) {
        if (need != null) require(need);
        final int buffer = withUsage(STATIC, SIZE, 1);
        GLSMBuffers.glBindBuffer(W, buffer);
        specify.accept(buffer);
        assertEquals(size, parameter(GL15.GL_BUFFER_SIZE));
        assertSizeOfTheBackend("the buffer");
    }

    private static void assertSizeOfTheBackend(String what) {
        assertEquals(BackendManager.RENDER_BACKEND.getBufferParameteri(W, GL15.GL_BUFFER_SIZE), parameter(GL15.GL_BUFFER_SIZE), "size of " + what);
    }

    @Test
    void theParametersDescribeTheMapping() {
        final int access = WRITE | FLUSH;
        GLSMBuffers.glBindBuffer(W, withUsage(DYNAMIC, SIZE, 1));
        GLSMBuffers.glMapBufferRange(W, 16L, 32L, access);
        final int[] names = {GL15.GL_BUFFER_SIZE, GL15.GL_BUFFER_USAGE, GL15.GL_BUFFER_MAPPED, GL15.GL_BUFFER_ACCESS, GL30.GL_BUFFER_ACCESS_FLAGS, GL30.GL_BUFFER_MAP_OFFSET, GL30.GL_BUFFER_MAP_LENGTH};
        assertArrayEquals(new int[] {SIZE, DYNAMIC, GL11.GL_TRUE, GL15.GL_WRITE_ONLY, access, 16, 32}, Arrays.stream(names).map(BufferSuite::parameter).toArray());
        assertTrue(GLSMBuffers.glUnmapBuffer(W));
        assertEquals(GL11.GL_FALSE, parameter(GL15.GL_BUFFER_MAPPED));
        assertEquals(0, parameter(GL30.GL_BUFFER_MAP_LENGTH));
    }

    @ParameterizedTest(name = "{0}")
    @ValueSource(strings = {"new data", "delete"})
    void aMappingEndsWith(String end) {
        final int buffer = withUsage(DYNAMIC, SIZE, 1);
        GLSMBuffers.glBindBuffer(W, buffer);
        assertNotNull(GLSMBuffers.glMapBufferRange(W, 0L, SIZE, WRITE | WHOLE));
        if (end.equals("delete")) {
            GLSMBuffers.glDeleteBuffers(buffer);
            GLSMBuffers.glBindBuffer(W, buf.gen());
        }
        GLSMBuffers.glBufferData(W, 16L, DYNAMIC);
        assertEquals(GL11.GL_FALSE, parameter(GL15.GL_BUFFER_MAPPED));
        assertNotNull(GLSMBuffers.glMapBufferRange(W, 0L, 16L, WRITE | WHOLE));
        assertTrue(GLSMBuffers.glUnmapBuffer(W));
    }

    @Test
    void aPersistentMappingIsWrittenOverSeveralFrames() {
        final int buffer = immutable(WRITE | COHERENT, 2 * SIZE, 1);
        final int copy = buf.empty(SIZE);
        GLSMBuffers.glBindBuffer(W, buffer);
        final ByteBuffer mapped = GLSMBuffers.glMapBufferRange(W, SIZE, SIZE, WRITE | COHERENT);
        for (int round = 10; round < 13; round++) {
            put(mapped, 0, pattern(SIZE, round));
            Buf.copy(buffer, SIZE, copy, 0L, SIZE);
            assertBytes(pattern(SIZE, round), copy, "copied in round " + round);
            assertArrayEquals(pattern(SIZE, round), Buf.read(buffer, SIZE, SIZE), "read in round " + round);
            backend().nextFrame();
        }
        Buf.copy(buffer, 0L, copy, 0L, SIZE);
        assertBytes(Arrays.copyOf(pattern(2 * SIZE, 1), SIZE), copy, "outside of the mapping");
        GLSMBuffers.glBindBuffer(W, buffer);
        assertTrue(GLSMBuffers.glUnmapBuffer(W));
    }

    @Test
    void aPersistentMappingSeesWhatACopyWrote() {
        final int buffer = immutable(READ | WRITE | COHERENT, SIZE, 1);
        GLSMBuffers.glBindBuffer(W, buffer);
        final ByteBuffer mapped = GLSMBuffers.glMapBufferRange(W, 0L, SIZE, READ | WRITE | COHERENT);
        Buf.copy(withUsage(STATIC, SIZE, 7), 0L, buffer, 0L, SIZE);
        GLSMDraws.glFinish();
        assertArrayEquals(pattern(SIZE, 7), Buf.bytes(mapped));
    }

    @Test
    void aStagingRegionIsWrittenAgainAfterItsFence() {
        require(Need.BUFFER_STORAGE);
        final int region = 64 << 10;
        final int staging = buf.gen();
        final int arena = buf.empty(4L * region);
        GLSMBuffers.glBindBuffer(W, staging);
        GLSMBuffers.glBufferStorage(W, 4L * region, PERSISTENT | GL44.GL_CLIENT_STORAGE_BIT | WRITE);
        final ByteBuffer mapped = GLSMBuffers.glMapBufferRange(W, 0L, 4L * region, PERSISTENT | WHOLE | WRITE | FLUSH);
        for (int i = 0; i < 5; i++) {
            final int at = i % 4 * region;
            put(mapped, at, pattern(region, i));
            GLSMBuffers.glBindBuffer(W, staging);
            GLSMBuffers.glFlushMappedBufferRange(W, at, region);
            Buf.copy(staging, at, arena, at, region);
            if (i < 3) continue;
            final long fence = GLSMBuffers.glFenceSync(GL32.GL_SYNC_GPU_COMMANDS_COMPLETE, 0);
            final int waited = GLSMBuffers.glClientWaitSync(fence, GL32.GL_SYNC_FLUSH_COMMANDS_BIT, 5_000_000_000L);
            assertTrue(waited == GL32.GL_CONDITION_SATISFIED || waited == GL32.GL_ALREADY_SIGNALED, "waited: 0x" + Integer.toHexString(waited));
            GLSMBuffers.glDeleteSync(fence);
        }
        for (int i = 1; i < 5; i++) assertArrayEquals(pattern(region, i), Buf.read(arena, i % 4 * region, region), "write " + i);
    }

    @Test
    void thePersistentRingGivesEveryReaderItsData() {
        require(Need.BUFFER_STORAGE);
        final PersistentStreamingBuffer ring = PersistentStreamingBuffer.createOrNull(64 << 10, false);
        assertNotNull(ring);
        try {
            final int sink = buf.empty(100 * 8192L);
            for (int i = 0; i < 100; i++) {
                final int vertex = ring.upload(Buf.direct(pattern(4000 + i % 7 * 16, i)), 16);
                Buf.copy(ring.getBufferId(), vertex * 16L, sink, i * 8192L, 4000 + i % 7 * 16);
                if (i % 10 == 9) ring.endFrame();
            }
            assertTrue(ring.getWraps() > 0, "the ring wrapped");
            for (int i = 0; i < 100; i++) assertArrayEquals(pattern(4000 + i % 7 * 16, i), Buf.read(sink, i * 8192L, 4000 + i % 7 * 16), "reader " + i);
        } finally {
            ring.destroy();
        }
        assertNull(PersistentStreamingBuffer.createOrNull(64 << 10, true), "forced to orphan");
    }

    @ParameterizedTest(name = "{0}")
    @EnumSource(StreamingUploader.UploadStrategy.class)
    void eachUploadIsReadByItsReader(StreamingUploader.UploadStrategy strategy) {
        final int buffer = buf.gen();
        final int sink = buf.empty(16L * SIZE);
        int capacity = 0;
        for (int i = 0; i < 16; i++) {
            GLSMBuffers.glBindBuffer(ARRAY, buffer);
            capacity = StreamingUploader.upload(strategy, Buf.direct(pattern(SIZE, i)), capacity);
            Buf.copy(buffer, 0L, sink, (long) i * SIZE, SIZE);
            if (i % 8 == 7) backend().nextFrame();
        }
        for (int i = 0; i < 16; i++) assertArrayEquals(pattern(SIZE, i), Buf.read(sink, (long) i * SIZE, SIZE), "reader " + i);
    }

    enum Source { VERTEX, UNIFORM, STORAGE }

    enum Write { DATA, SIZE_THEN_SUB_DATA, SUB_DATA, MAP, MAP_WHOLE, CLEAR, COPY, NAMED_DATA, NAMED_SUB_DATA }

    private static final String COLOR_OF = "vec4 color_of(uint c) { return vec4(uvec4(c, c >> 8, c >> 16, c >> 24) & 255u) / 255.0; }\n";

    private void drawsFrom(Source source, int buffer) {
        tex.fbo(GL30.GL_FRAMEBUFFER, Tex.C0, tex.target(GL11.GL_RGBA8, 2, 1));
        GLSMRasterizer.glViewport(0, 0, 2, 1);
        final String color = switch (source) {
            case VERTEX -> "flat in uint c;\n";
            case UNIFORM -> "layout(std140) uniform Color { uint c; };\n";
            case STORAGE -> "layout(std430, binding = 0) readonly buffer Color { uint c; };\n";
        };
        draw.array();
        if (source == Source.VERTEX) {
            GLSMBuffers.glBindBuffer(ARRAY, buffer);
            GLSMVertexInput.glVertexAttribIPointer(0, 1, GL11.GL_UNSIGNED_INT, 4, 0L);
            GLSMVertexInput.glEnableVertexAttribArray(0);
        } else {
            GLSMBuffers.glBindBufferBase(source == Source.UNIFORM ? UBO : SSBO, 0, buffer);
        }
        final int program = programs.link(
            source == Source.VERTEX ? Draw.COVER_VS.replace("void main() {", "layout(location = 0) in uint a_color;\nflat out uint c;\nvoid main() { c = a_color;") : Draw.COVER_VS,
            (source == Source.STORAGE ? "#version 430 core\n" : "") + color + COLOR_OF + "out vec4 color;\nvoid main() { color = color_of(c); }\n");
        if (source == Source.UNIFORM) GLSMPrograms.glUniformBlockBinding(program, 0, 0);
        GLSMPrograms.glUseProgram(program);
    }

    private static void drawPixel(int x) {
        Tex.scissor(x, 0, 1, 1);
        GLSMDraws.glDrawArrays(GL11.GL_TRIANGLES, 0, 3);
    }

    private void write(Write write, int target, int buffer, int color) {
        final ByteBuffer data = Buf.words(color, color, color, color);
        GLSMBuffers.glBindBuffer(target, buffer);
        switch (write) {
            case DATA -> GLSMBuffers.glBufferData(target, data, DYNAMIC);
            case SIZE_THEN_SUB_DATA -> {
                GLSMBuffers.glBufferData(target, 16L, DYNAMIC);
                GLSMBuffers.glBufferSubData(target, 0L, data);
            }
            case SUB_DATA -> GLSMBuffers.glBufferSubData(target, 0L, data);
            case MAP, MAP_WHOLE -> {
                GLSMBuffers.glMapBufferRange(target, 0L, 16L, WRITE | (write == Write.MAP ? RANGE : WHOLE)).put(data);
                GLSMBuffers.glUnmapBuffer(target);
            }
            case CLEAR -> GLSMBuffers.glClearBufferSubData(target, GL30.GL_RGBA32UI, 0L, 16L, GL30.GL_RGBA_INTEGER, GL11.GL_UNSIGNED_INT, data);
            case COPY -> Buf.copy(buf.filled(data), 0L, buffer, 0L, 16L);
            case NAMED_DATA -> GLSMBuffers.glNamedBufferData(buffer, data, DYNAMIC);
            case NAMED_SUB_DATA -> GLSMBuffers.glNamedBufferSubData(buffer, 0L, data);
        }
        GLSMBuffers.glBindBuffer(target, 0);
    }

    private static void requireFor(Write write) {
        if (write == Write.CLEAR) require(Need.GL_43);
        if (write == Write.NAMED_DATA || write == Write.NAMED_SUB_DATA) require(Need.GL_45);
    }

    private static void assertPixels(int left, int right, String what) {
        assertArrayEquals(new String[] {Tex.hex(left), Tex.hex(right)}, Arrays.stream(Tex.readRgba(0, 0, 2, 1)).mapToObj(Tex::hex).toArray(), what);
    }

    static Stream<Arguments> writesToSources() {
        return Arrays.stream(Source.values()).flatMap(source -> Arrays.stream(Write.values()).map(write -> Arguments.of(source, write)));
    }

    @ParameterizedTest(name = "{0}, {1}")
    @MethodSource("writesToSources")
    void eachDrawSeesTheWriteBeforeIt(Source source, Write write) {
        requireFor(write);
        if (source == Source.STORAGE) require(Need.SSBO);
        final int target = source == Source.UNIFORM ? UBO : W;
        final int buffer = buf.gen();
        write(Write.DATA, target, buffer, 0);
        drawsFrom(source, buffer);
        GLSMDraws.glDrawArrays(GL11.GL_TRIANGLES, 0, 3);
        write(write, target, buffer, Tex.GREEN);
        drawPixel(0);
        write(write, target, buffer, Tex.BLUE);
        drawPixel(1);
        assertPixels(Tex.GREEN, Tex.BLUE, "drawn");
    }

    @Test
    void aUniformBufferIsFilledThroughAnyTarget() {
        drawsFrom(Source.UNIFORM, buf.filled(Buf.words(Tex.GREEN, 0, 0, 0)));
        drawPixel(0);
        drawPixel(1);
        assertPixels(Tex.GREEN, Tex.GREEN, "drawn");
    }

    @ParameterizedTest(name = "{0}")
    @EnumSource(Write.class)
    void theLastOfTwoWritesStays(Write first) {
        requireFor(first);
        for (Write second : Write.values()) {
            if (second == Write.CLEAR && !backend().has(Need.GL_43) || second.name().startsWith("NAMED") && !backend().has(Need.GL_45)) continue;
            final int buffer = buf.filled(Buf.words(0, 0, 0, 0));
            final int copy = buf.empty(16L);
            drawsFrom(Source.VERTEX, buffer);
            write(first, W, buffer, Tex.GREEN);
            Buf.copy(buffer, 0L, copy, 0L, 16L);
            write(second, W, buffer, Tex.BLUE);
            drawPixel(0);
            write(first, W, copy, Tex.RED);
            write(second, W, copy, Tex.WHITE);
            drawPixel(1);
            assertPixels(Tex.BLUE, Tex.BLUE, "drawn after " + second);
            assertEquals(Tex.hex(Tex.WHITE), Tex.hex(Buf.ints(copy, 4)[3]), "the copy after " + second);
        }
    }

    @ParameterizedTest(name = "{0}, flushed: {1}")
    @CsvSource({"SUB_DATA, false", "SUB_DATA, true", "CLEAR, false", "CLEAR, true", "COPY, false", "COPY, true"})
    void aWriteStaysAfterAnEarlierOneThroughTheMapping(Write write, boolean flushed) {
        requireFor(write);
        final int buffer = immutable(WRITE | COHERENT | GL44.GL_DYNAMIC_STORAGE_BIT, 32, 1);
        drawsFrom(Source.VERTEX, buffer);
        GLSMBuffers.glBindBuffer(W, buffer);
        final ByteBuffer mapped = GLSMBuffers.glMapBufferRange(W, 0L, 16L, WRITE | (flushed ? PERSISTENT | FLUSH : COHERENT));
        for (boolean drawnBetween : new boolean[] {true, false}) {
            GLSMBuffers.glBindBuffer(W, buffer);
            put(mapped, 0, Buf.bytes(Buf.words(Tex.GREEN, Tex.GREEN, Tex.GREEN, Tex.GREEN)));
            if (flushed) GLSMBuffers.glFlushMappedBufferRange(W, 0L, 16L);
            if (drawnBetween) {
                drawPixel(0);
                GLSMDraws.glFinish();
            }
            write(write, W, buffer, Tex.BLUE);
            drawPixel(1);
            assertPixels(Tex.GREEN, Tex.BLUE, "a draw between the writes: " + drawnBetween);
        }
    }

    enum Indices { SUB_DATA, SHORTS, INTS, COUNT_AND_TYPE, INDIRECT }

    @ParameterizedTest(name = "{0}")
    @EnumSource(Indices.class)
    void eachDrawReadsItsOwnIndices(Indices kind) {
        if (kind == Indices.INDIRECT) require(Need.MULTI_DRAW_INDIRECT);
        final int g = Tex.GREEN;
        final int b = Tex.BLUE;
        final int commands = GL40.GL_DRAW_INDIRECT_BUFFER;
        tex.fbo(GL30.GL_FRAMEBUFFER, Tex.C0, tex.target(GL11.GL_RGBA8, 2, 1));
        GLSMRasterizer.glViewport(0, 0, 2, 1);
        draw.array();
        GLSMBuffers.glBindBuffer(ARRAY, buf.filled(Buf.words(g, g, g, b, b, b)));
        GLSMVertexInput.glVertexAttribPointer(0, 4, GL11.GL_UNSIGNED_BYTE, true, 4, 0L);
        GLSMVertexInput.glEnableVertexAttribArray(0);
        GLSMPrograms.glUseProgram(programs.link("layout(location = 0) in vec4 a_color;\nout vec4 v_color;\n" + Draw.COVER_VS.replace("gl_VertexID", "gl_VertexID % 3").replace("void main() {", "void main() { v_color = a_color;"),
            "in vec4 v_color;\nout vec4 color;\nvoid main() { color = v_color; }\n"));
        if (kind == Indices.SUB_DATA) buf.bound(GL15.GL_ELEMENT_ARRAY_BUFFER, 0, 0, 0);
        if (kind == Indices.INDIRECT) {
            buf.bound(GL15.GL_ELEMENT_ARRAY_BUFFER, 0, 1, 2, 3, 4, 5);
            buf.bound(commands, 9, 9, 9, 9, 9, 3, 1, 0, 0, 0);
        }
        for (int i = 0; i < 2; i++) {
            final int first = i * 3;
            Tex.scissor(i, 0, 1, 1);
            switch (kind) {
                case SUB_DATA -> {
                    GLSMBuffers.glBufferSubData(GL15.GL_ELEMENT_ARRAY_BUFFER, 0L, Buf.words(first, first + 1, first + 2));
                    GLSMDraws.glDrawElements(GL11.GL_TRIANGLES, 3, GL11.GL_UNSIGNED_INT, 0L);
                }
                case SHORTS -> GLSMDraws.glDrawElements(GL11.GL_TRIANGLES, Buf.elements(GL11.GL_UNSIGNED_SHORT, first, first + 1, first + 2).asShortBuffer());
                case INTS -> GLSMDraws.glDrawElements(GL11.GL_TRIANGLES, Buf.words(first, first + 1, first + 2).asIntBuffer());
                case COUNT_AND_TYPE -> GLSMDraws.glDrawElements(GL11.GL_TRIANGLES, 3, GL11.GL_UNSIGNED_INT, Buf.words(first, first + 1, first + 2));
                case INDIRECT -> {
                    GLSMBuffers.glBufferSubData(commands, 20L, Buf.words(3, 1, first, 0, 0));
                    GLSMDraws.glMultiDrawElementsIndirect(GL11.GL_TRIANGLES, GL11.GL_UNSIGNED_INT, 20L, 1, 0);
                }
            }
        }
        assertPixels(g, b, "drawn");
        if (kind != Indices.INDIRECT) return;
        final ByteBuffer out = Buf.unwritten(40);
        GLSMBuffers.glGetBufferSubData(commands, 0L, out);
        assertArrayEquals(new int[] {9, 9, 9, 9, 9, 3, 1, 3, 0, 0}, Buf.ints(Buf.bytes(out)), "the other command stays");
    }

    @Test
    void anUnknownClientIndexTypeIsRefused() {
        draw.array();
        programs.color(Tex.RED);
        GlState.assertError(GL11.GL_INVALID_ENUM, () -> GLSMDraws.glDrawElements(GL11.GL_TRIANGLES, 3, GL11.GL_FLOAT, Buf.words(0, 1, 2)), "floats");
    }

    static Stream<Arguments> readTargets() {
        return Stream.of(
            Arguments.of("ARRAY_BUFFER", ARRAY), Arguments.of("ELEMENT_ARRAY_BUFFER", GL15.GL_ELEMENT_ARRAY_BUFFER), Arguments.of("UNIFORM_BUFFER", UBO), Arguments.of("COPY_READ_BUFFER", GL31.GL_COPY_READ_BUFFER));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("readTargets")
    void aReadbackSeesAWriteThroughAnotherTarget(String name, int target) {
        final int buffer = buf.bound(target, 1, 2, 3, 4);
        for (int i = 0; i < 3; i++) {
            final ByteBuffer out = Buf.unwritten(16);
            GLSMBuffers.glGetBufferSubData(target, 0L, out);
            assertArrayEquals(i == 0 ? new int[] {1, 2, 3, 4} : new int[] {1, 8 + i, 3, 4}, Buf.ints(Buf.bytes(out)), "read " + i);
            Buf.write(buffer, 4L, Buf.words(9 + i));
        }
    }

    static Stream<Arguments> emptiedTargets() {
        return Stream.of(Arguments.of("DRAW_INDIRECT_BUFFER", GL40.GL_DRAW_INDIRECT_BUFFER), Arguments.of("UNIFORM_BUFFER", UBO), Arguments.of("SHADER_STORAGE_BUFFER", SSBO));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("emptiedTargets")
    void emptyDataIsNoError(String name, int target) {
        if (target == SSBO) require(Need.SSBO);
        final ByteBuffer empty = Buf.words();
        final int buffer = buf.bound(target, 1, 2, 3, 4);
        GLSMBuffers.glBufferSubData(target, 0L, empty);
        GLSMBuffers.glGetBufferSubData(target, 0L, empty);
        assertArrayEquals(new int[] {1, 2, 3, 4}, Buf.ints(buffer, 4));
        GLSMBuffers.glBufferData(target, empty, STATIC);
        assertEquals(0, GLSMBuffers.glGetBufferParameteri(target, GL15.GL_BUFFER_SIZE));
    }

    private static void assertStorage(int flags, int immutable) {
        assertEquals(flags, GLSMBuffers.glGetBufferParameteri(W, GL44.GL_BUFFER_STORAGE_FLAGS), "flags");
        assertEquals(immutable, GLSMBuffers.glGetBufferParameteri(W, GL44.GL_BUFFER_IMMUTABLE_STORAGE), "immutable");
    }

    @Test
    void theStorageFlagsOfAMutableBufferAllowEverything() {
        require(Need.BUFFER_STORAGE);
        GLSMBuffers.glBindBuffer(W, buf.gen());
        assertStorage(0, 0);
        GLSMBuffers.glBufferData(W, 16L, STATIC);
        assertStorage(GL30.GL_MAP_READ_BIT | GL30.GL_MAP_WRITE_BIT | GL44.GL_DYNAMIC_STORAGE_BIT, 0);
        GLSMBuffers.glBufferStorage(W, 16L, GL30.GL_MAP_READ_BIT);
        assertStorage(GL30.GL_MAP_READ_BIT, 1);
    }

    private static final int UNKNOWN = GL11.GL_TEXTURE_2D;
    private static final int NEVER_MADE = 123456;
    private static final Consumer<BufferSuite> MUTABLE = s -> {};
    private static final Consumer<BufferSuite> MAPPED = mapped(UBO, WRITE);
    private static final Consumer<BufferSuite> FLUSHABLE = mapped(UBO, WRITE | FLUSH);
    private static final Consumer<BufferSuite> UNBOUND = s -> GLSMBuffers.glBindBuffer(UBO, 0);

    private static Consumer<BufferSuite> storage(int flags) {
        return s -> {
            require(Need.BUFFER_STORAGE);
            GLSMBuffers.glBufferStorage(UBO, bytes(1), flags);
        };
    }

    private static Consumer<BufferSuite> mapped(int target, int access) {
        return s -> assertNotNull(GLSMBuffers.glMapBufferRange(target, 0L, 32L, access));
    }

    private static ByteBuffer bytes(int seed) {
        return Buf.direct(pattern(64, seed));
    }

    private static Arguments value(String name, Consumer<BufferSuite> setUp, Runnable call) {
        return Arguments.of(name, GL11.GL_INVALID_VALUE, setUp, call);
    }

    private static Arguments operation(String name, Consumer<BufferSuite> setUp, Runnable call) {
        return Arguments.of(name, GL11.GL_INVALID_OPERATION, setUp, call);
    }

    private static Arguments unknown(String name, Runnable call) {
        return Arguments.of(name, GL11.GL_INVALID_ENUM, MUTABLE, call);
    }

    private static Runnable copy(long from, long to, long size) {
        return () -> GLSMBuffers.glCopyBufferSubData(UBO, W, from, to, size);
    }

    private static Runnable map(long offset, long length, int access) {
        return () -> assertNull(GLSMBuffers.glMapBufferRange(UBO, offset, length, access));
    }

    private static Runnable flush(long offset) {
        return () -> GLSMBuffers.glFlushMappedBufferRange(UBO, offset, 4L);
    }

    private static Runnable clear(int internalFormat, int format, int type, long offset, long size) {
        return () -> GLSMBuffers.glClearBufferSubData(W, internalFormat, offset, size, format, type, null);
    }

    private static Runnable clearWords(long offset, long size) {
        return clear(GL30.GL_R32UI, GL30.GL_RED_INTEGER, GL11.GL_UNSIGNED_INT, offset, size);
    }

    static Stream<Arguments> refusedByGlsm() {
        return Stream.of(
            unknown("bind to an unknown target", () -> GLSMBuffers.glBindBuffer(UNKNOWN, 0)),
            unknown("indexed bind to a target without indices", () -> GLSMBuffers.glBindBufferBase(ARRAY, 0, 0)),
            value("indexed bind past the last index", MUTABLE, () -> GLSMBuffers.glBindBufferBase(UBO, 4096, 0)));
    }

    static Stream<Arguments> refused() {
        final Consumer<BufferSuite> storage = storage(0);
        final Consumer<BufferSuite> withStorage = s -> require(Need.BUFFER_STORAGE);
        final Consumer<BufferSuite> withNames = s -> require(Need.GL_45);
        final Consumer<BufferSuite> withClears = s -> require(Need.GL_43);
        final Consumer<BufferSuite> withClearsAndMapped = withClears.andThen(mapped(W, WRITE));
        return Stream.of(
            operation("bind of a name never made", MUTABLE, () -> GLSMBuffers.glBindBuffer(ARRAY, NEVER_MADE)),
            operation("indexed bind of a name never made", MUTABLE, () -> GLSMBuffers.glBindBufferBase(UBO, 0, NEVER_MADE)),
            operation("range bind of a name never made", MUTABLE, () -> GLSMBuffers.glBindBufferRange(UBO, 0, NEVER_MADE, 0L, 16L)),
            operation("named data of name 0", withNames, () -> GLSMBuffers.glNamedBufferData(0, 16L, STATIC)),
            operation("named data of a name never made", withNames, () -> GLSMBuffers.glNamedBufferData(NEVER_MADE, 16L, STATIC)),
            operation("named sub data of a name never made", withNames, () -> GLSMBuffers.glNamedBufferSubData(NEVER_MADE, 0L, bytes(3))),
            unknown("data to an unknown target", () -> GLSMBuffers.glBufferData(UNKNOWN, 16L, STATIC)),
            operation("data with nothing bound", UNBOUND, () -> GLSMBuffers.glBufferData(UBO, 16L, STATIC)),
            value("data of a negative size", MUTABLE, () -> GLSMBuffers.glBufferData(UBO, -1L, STATIC)),
            unknown("data with an unknown usage", () -> GLSMBuffers.glBufferData(UBO, 16L, GL11.GL_FLOAT)),
            operation("data on storage", storage, () -> GLSMBuffers.glBufferData(UBO, 16L, STATIC)),
            value("storage of size 0", withStorage, () -> GLSMBuffers.glBufferStorage(UBO, 0L, 0)),
            value("storage with an unknown flag", withStorage, () -> GLSMBuffers.glBufferStorage(UBO, 16L, 0x8000)),
            value("persistent storage for neither", withStorage, () -> GLSMBuffers.glBufferStorage(UBO, 16L, PERSISTENT)),
            value("coherent storage that is not persistent", withStorage, () -> GLSMBuffers.glBufferStorage(UBO, 16L, WRITE | GL44.GL_MAP_COHERENT_BIT)),
            operation("storage on storage", storage, () -> GLSMBuffers.glBufferStorage(UBO, 16L, 0)),
            value("sub data before the start", MUTABLE, () -> GLSMBuffers.glBufferSubData(UBO, -1L, bytes(3))),
            value("sub data past the end", MUTABLE, () -> GLSMBuffers.glBufferSubData(UBO, 1L, bytes(3))),
            operation("sub data into a mapped range", MAPPED, () -> GLSMBuffers.glBufferSubData(UBO, 0L, bytes(3))),
            operation("sub data into static storage", storage, () -> GLSMBuffers.glBufferSubData(UBO, 0L, bytes(3))),
            operation("sub data with nothing bound", UNBOUND, () -> GLSMBuffers.glBufferSubData(UBO, 0L, bytes(3))),
            value("readback past the end", MUTABLE, () -> GLSMBuffers.glGetBufferSubData(UBO, 1L, bytes(3))),
            operation("readback of a mapped buffer", MAPPED, () -> GLSMBuffers.glGetBufferSubData(UBO, 0L, bytes(3))),
            unknown("an unknown parameter", () -> GLSMBuffers.glGetBufferParameteri(UBO, UNKNOWN)),
            operation("a parameter with nothing bound", UNBOUND, () -> GLSMBuffers.glGetBufferParameteri(UBO, GL15.GL_BUFFER_SIZE)),
            unknown("copy from an unknown target", () -> GLSMBuffers.glCopyBufferSubData(UNKNOWN, W, 0L, 0L, 4L)),
            unknown("copy to an unknown target", () -> GLSMBuffers.glCopyBufferSubData(UBO, UNKNOWN, 0L, 0L, 4L)),
            operation("copy without a source", UNBOUND, copy(0, 0, 4)),
            operation("copy without a destination", s -> GLSMBuffers.glBindBuffer(W, 0), copy(0, 0, 4)),
            operation("copy from a mapped buffer", MAPPED, copy(40, 0, 4)),
            operation("copy into a mapped buffer", mapped(W, WRITE), copy(0, 40, 4)),
            value("copy from before the start", MUTABLE, copy(-1, 0, 4)),
            value("copy to before the start", MUTABLE, copy(0, -1, 4)),
            value("copy of a negative size", MUTABLE, copy(0, 0, -1)),
            value("copy past the end of the source", MUTABLE, copy(61, 0, 4)),
            value("copy past the end of the destination", MUTABLE, copy(0, 61, 4)),
            value("copy onto itself", s -> GLSMBuffers.glBindBuffer(W, s.first), copy(0, 8, 16)),
            value("clear past the end", withClears, clearWords(60, 8)),
            value("clear from inside an element", withClears, clearWords(2, 4)),
            value("clear of a part of an element", withClears, clearWords(0, 6)),
            operation("clear of a mapped range", withClearsAndMapped, clearWords(16, 32)),
            operation("clear of a whole mapped buffer", withClearsAndMapped, () -> GLSMBuffers.glClearBufferData(W, GL30.GL_R8, GL11.GL_RED, GL11.GL_UNSIGNED_BYTE, null)),
            Arguments.of("clear in a format that buffer textures lack", GL11.GL_INVALID_ENUM, withClears, clear(GL11.GL_RGB8, GL11.GL_RGB, GL11.GL_UNSIGNED_BYTE, 0, 48)),
            operation("clear of integers with a color", withClears, clear(GL30.GL_R32UI, GL11.GL_RED, GL11.GL_UNSIGNED_INT, 0, 64)),
            operation("clear of floats with an integer", withClears, clear(GL30.GL_R32F, GL30.GL_RED_INTEGER, GL11.GL_UNSIGNED_INT, 0, 64)),
            value("clear with a depth", withClears, clear(GL30.GL_R32F, GL11.GL_DEPTH_COMPONENT, GL11.GL_FLOAT, 0, 64)),
            value("clear with an integer of type float", withClears, clear(GL30.GL_R32I, GL30.GL_RED_INTEGER, GL11.GL_FLOAT, 0, 64)),
            value("clear with one channel of a packed type", withClears, clear(GL30.GL_R8, GL11.GL_RED, GL12.GL_UNSIGNED_SHORT_5_6_5, 0, 64)),
            value("map from before the start", MUTABLE, map(-1, 4, WRITE)),
            value("map of a negative length", MUTABLE, map(0, -1, WRITE)),
            operation("map of length 0", MUTABLE, map(0, 0, WRITE)),
            value("map with an unknown bit", MUTABLE, map(0, 4, WRITE | 0x8000)),
            operation("map for neither", MUTABLE, map(0, 4, 0)),
            operation("map for reading that invalidates the range", MUTABLE, map(0, 4, READ | RANGE)),
            operation("map for reading that invalidates the buffer", MUTABLE, map(0, 4, READ | WHOLE)),
            operation("map for reading, unsynchronized", MUTABLE, map(0, 4, READ | UNSYNCHRONIZED)),
            operation("map for reading with flushes", MUTABLE, map(0, 4, READ | FLUSH)),
            operation("persistent map of data", withStorage, map(0, 4, WRITE | PERSISTENT)),
            operation("coherent map of data", withStorage, map(0, 4, WRITE | GL44.GL_MAP_COHERENT_BIT)),
            operation("map for reading of storage for writing", storage(WRITE), map(0, 4, READ)),
            operation("map for writing of storage for reading", storage(READ), map(0, 4, WRITE)),
            value("map past the end", MUTABLE, map(61, 4, WRITE)),
            operation("a second map", MAPPED, map(40, 4, WRITE)),
            operation("map with nothing bound", UNBOUND, map(0, 4, WRITE)),
            unknown("map of an unknown target", () -> assertNull(GLSMBuffers.glMapBufferRange(UNKNOWN, 0L, 4L, WRITE))),
            unknown("map with an unknown access", () -> assertNull(GLSMBuffers.glMapBuffer(UBO, UNKNOWN))),
            operation("flush of a buffer that is not mapped", MUTABLE, flush(0)),
            operation("flush of a map without flushes", MAPPED, flush(0)),
            value("flush from before the start", FLUSHABLE, flush(-1)),
            value("flush past the end", FLUSHABLE, flush(30)),
            operation("unmap of a buffer that is not mapped", MUTABLE, () -> assertFalse(GLSMBuffers.glUnmapBuffer(UBO))),
            operation("unmap with nothing bound", UNBOUND, () -> assertFalse(GLSMBuffers.glUnmapBuffer(UBO))));
    }

    private int first;
    private int second;

    private void setUp(Consumer<BufferSuite> setUp) {
        first = buf.filled(bytes(1));
        second = buf.filled(bytes(2));
        GLSMBuffers.glBindBuffer(UBO, first);
        GLSMBuffers.glBindBuffer(W, second);
        setUp.accept(this);
    }

    private static void unmap(int buffer) {
        GLSMBuffers.glBindBuffer(W, buffer);
        if (parameter(GL15.GL_BUFFER_MAPPED) == GL11.GL_TRUE) GLSMBuffers.glUnmapBuffer(W);
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource({"refusedByGlsm", "refused"})
    void aRefusedCallChangesNothing(String name, int expected, Consumer<BufferSuite> setUp, Runnable call) {
        setUp(setUp);
        call.run();
        GlState.takeError();
        unmap(first);
        assertSizeOfTheBackend("first");
        unmap(second);
        assertSizeOfTheBackend("second");
        assertBytes(pattern(64, 1), first, "first");
        assertBytes(pattern(64, 2), second, "second");
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("refusedByGlsm")
    void glsmRaisesAnError(String name, int expected, Consumer<BufferSuite> setUp, Runnable call) {
        setUp(setUp);
        GlState.assertError(expected, call, name);
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("refused")
    void aRefusedCallRaisesAnError(String name, int expected, Consumer<BufferSuite> setUp, Runnable call) {
        setUp(setUp);
        GlState.assertError(expected, call, name);
    }
}
