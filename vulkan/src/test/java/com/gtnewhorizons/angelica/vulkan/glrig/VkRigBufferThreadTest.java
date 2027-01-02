package com.gtnewhorizons.angelica.vulkan.glrig;

import com.gtnewhorizons.angelica.glsm.GLSMBuffers;
import com.gtnewhorizons.angelica.glsm.GLSMDraws;
import com.gtnewhorizons.angelica.glsm.suite.Buf;
import com.gtnewhorizons.angelica.glsm.suite.GlState;
import com.gtnewhorizons.angelica.glsm.suite.GlSuite;
import com.gtnewhorizons.angelica.glsm.testutil.Reflect;
import com.gtnewhorizons.angelica.vulkan.gl.GlRigAccess;
import com.gtnewhorizons.angelica.vulkan.resource.BufferObject;
import com.gtnewhorizons.angelica.vulkan.rig.LiveAllocations;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL30;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

@VkGlRig
class VkRigBufferThreadTest extends GlSuite {

    private static final int A = GL15.GL_ARRAY_BUFFER;
    private static final int STATIC = GL15.GL_STATIC_DRAW;
    private static final int VALUE = GL11.GL_INVALID_VALUE;
    private static final int OUT_OF_MEMORY = GL11.GL_OUT_OF_MEMORY;

    private int buffer;

    @BeforeEach
    void bind() {
        buffer = bound64Bytes(1);
    }

    private int bound64Bytes(int seed) {
        final int name = buf.gen();
        GLSMBuffers.glBindBuffer(A, name);
        GLSMBuffers.glBufferData(A, Buf.direct(Buf.pattern(64, seed)), STATIC);
        return name;
    }

    private static void copy(int from, int to) {
        Buf.copy(from, 0L, to, 0L, 64L);
    }

    private static void assertPattern(int seed, int name, String what) {
        assertArrayEquals(Buf.pattern(64, seed), Buf.read(name, 0L, 64), what);
    }

    @Test
    void aBufferSpecifiedByNameOnItIsCopiedByTheRenderThread() throws InterruptedException {
        final int named = buf.gen();
        Worker.run("worker", () -> GLSMBuffers.glNamedBufferData(named, Buf.direct(Buf.pattern(64, 3)), STATIC));
        copy(named, buffer);
        assertPattern(3, buffer, "copied");
    }

    @Test
    void aWorkersUpdateAfterAFlushLandsBetweenTheRenderThreadsCopies() throws InterruptedException {
        final int before = buf.empty(64);
        final int after = buf.empty(64);
        copy(buffer, before);
        GLSMDraws.glFlush();
        Worker.run("worker", () -> GLSMBuffers.glNamedBufferSubData(buffer, 0L, Buf.direct(Buf.pattern(64, 3))));
        copy(buffer, after);
        assertPattern(1, before, "before");
        assertPattern(3, after, "after");
    }

    @Test
    void aThreadWithoutAContextDeletesABoundBuffer() throws InterruptedException {
        Worker.run("worker", () -> GLSMBuffers.glDeleteBuffers(buffer));
        assertFalse(GLSMBuffers.glIsBuffer(buffer));
    }

    @Test
    void storageMadeWhileAnotherThreadDeletesTheBufferIsFreed() throws InterruptedException {
        final int name = bound64Bytes(2);
        final BufferObject found = GlRigAccess.buffer(GlRig.session(), name);
        GLSMBuffers.glDeleteBuffers(name);
        GLSMDraws.glFinish();
        Worker.withContext("specifies", () -> {
            GLSMDraws.glFinish();
            final long before = LiveAllocations.count(GlRig.device());
            found.data(Reflect.get(GlRig.session().operation(), "buffers"), 1L << 16, 0L, STATIC);
            GLSMDraws.glFinish();
            assertEquals(before, LiveAllocations.count(GlRig.device()));
        }).join();
    }

    private static void assertSizeError(int expected, Runnable call, String name) {
        GlState.assertError(expected, call, name);
        assertEquals(64, GLSMBuffers.glGetBufferParameteri(A, GL15.GL_BUFFER_SIZE));
    }

    @Test
    void aSizeAboveTheLimitIsTheLastErrorChecked() {
        final long tooLarge = 1L << 33;
        GlState.assertError(OUT_OF_MEMORY, () -> GLSMBuffers.glBufferData(A, tooLarge, STATIC), "data");
        assertSizeError(GL11.GL_INVALID_ENUM, () -> GLSMBuffers.glBufferData(A, tooLarge, GL11.GL_FLOAT), "data with a usage that is none");
        assertSizeError(VALUE, () -> GLSMBuffers.glMapBufferRange(A, 0L, 3L << 30, GL30.GL_MAP_WRITE_BIT), "a map beyond the buffer");
        GlState.assertError(OUT_OF_MEMORY, () -> GLSMBuffers.glBufferStorage(A, tooLarge, 0), "storage");
        GLSMBuffers.glBindBuffer(A, buf.gen());
        GLSMBuffers.glBufferStorage(A, 64L, 0);
        assertSizeError(GL11.GL_INVALID_OPERATION, () -> GLSMBuffers.glBufferData(A, tooLarge, STATIC), "data for immutable storage");
        GLSMBuffers.glBindBuffer(A, 0);
        GlState.assertError(VALUE, () -> GLSMBuffers.glClearBufferData(A, GL30.GL_R8, GL11.GL_RED, GL11.GL_UNSIGNED_BYTE, null), "a clear without a buffer");
        GlState.assertError(VALUE, () -> GLSMBuffers.glClearBufferSubData(A, GL30.GL_R8, 0L, 4L, GL11.GL_RED, GL11.GL_UNSIGNED_BYTE, null), "a clear of a part without a buffer");
    }
}
