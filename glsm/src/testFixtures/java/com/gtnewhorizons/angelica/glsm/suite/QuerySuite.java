package com.gtnewhorizons.angelica.glsm.suite;

import com.gtnewhorizons.angelica.glsm.GLSMBlend;
import com.gtnewhorizons.angelica.glsm.GLSMBuffers;
import com.gtnewhorizons.angelica.glsm.GLSMDraws;
import com.gtnewhorizons.angelica.glsm.GLSMEnable;
import com.gtnewhorizons.angelica.glsm.GLSMFramebuffer;
import com.gtnewhorizons.angelica.glsm.GLSMQueries;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL30;
import org.lwjgl.opengl.GL32;
import org.lwjgl.opengl.GL33;
import org.lwjgl.opengl.GL43;

import java.nio.IntBuffer;
import java.util.function.IntConsumer;
import java.util.function.LongConsumer;
import java.util.stream.Stream;

import static com.gtnewhorizons.angelica.glsm.suite.Buf.intBuffer;
import static com.gtnewhorizons.angelica.glsm.suite.Draw.TARGET_SIZE;
import static com.gtnewhorizons.angelica.glsm.suite.Queries.result;
import static com.gtnewhorizons.angelica.glsm.suite.Queries.until;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

public abstract class QuerySuite extends GlSuite {

    private static final int SAMPLES = GL15.GL_SAMPLES_PASSED;
    private static final int ANY = GL33.GL_ANY_SAMPLES_PASSED;
    private static final int PRIMITIVES = GL30.GL_PRIMITIVES_GENERATED;
    private static final int ELAPSED = GL33.GL_TIME_ELAPSED;
    private static final int TIMESTAMP = GL33.GL_TIMESTAMP;
    private static final int RESULT = GL15.GL_QUERY_RESULT;
    private static final int AVAILABLE = GL15.GL_QUERY_RESULT_AVAILABLE;
    private static final int VALUE = GL11.GL_INVALID_VALUE;
    private static final int ENUM = GL11.GL_INVALID_ENUM;
    private static final int OPERATION = GL11.GL_INVALID_OPERATION;
    private static final int UNWRITTEN = 0x5A5A5A5A;
    private static final long SECOND = 1_000_000_000L;

    private static long samples(long exact) {
        return backend().has(Need.SAMPLE_COUNTS) ? exact : Math.min(1L, exact);
    }

    private Draw.Target whiteTarget() {
        final Draw.Target target = draw.target();
        Tex.clear(Tex.rgba(0, 0, 0, 255));
        GLSMFramebuffer.glClear(GL11.GL_DEPTH_BUFFER_BIT);
        programs.color(Tex.WHITE);
        return target;
    }

    private void again(int target, int query, Runnable work) {
        GLSMQueries.glBeginQuery(target, query);
        work.run();
        GLSMQueries.glEndQuery(target);
    }

    private static int written(int query, int pname) {
        final IntBuffer out = BufferUtils.createIntBuffer(3);
        for (int i = 0; i < 3; i++) out.put(i, UNWRITTEN);
        out.position(1);
        GLSMQueries.glGetQueryObjectui(query, pname, out);
        assertEquals(UNWRITTEN, out.get(0));
        assertEquals(UNWRITTEN, out.get(2));
        return out.get(1);
    }

    @Test
    void aNameIsAQueryOnceItWasUsed() {
        final IntBuffer names = BufferUtils.createIntBuffer(4);
        names.position(1).limit(3);
        GLSMQueries.glGenQueries(names);
        final int first = names.get(1);
        final int second = names.get(2);
        names.clear();
        assertTrue(first != 0 && second != 0 && first != second);
        assertEquals(0, names.get(0) | names.get(3), "outside of the buffer's range");
        assertFalse(GLSMQueries.glIsQuery(first) || GLSMQueries.glIsQuery(0));
        again(ANY, first, () -> {});
        again(SAMPLES, second, () -> {});
        assertTrue(GLSMQueries.glIsQuery(first) && GLSMQueries.glIsQuery(second));
        GLSMQueries.glDeleteQueries(first);
        GLSMQueries.glDeleteQueries(second);
        assertFalse(GLSMQueries.glIsQuery(first) || GLSMQueries.glIsQuery(second));
        for (int name : new int[] {first, 0, 1 << 30}) GLSMQueries.glDeleteQueries(name);
    }

    private static Arguments refused(String name, int expected, IntConsumer call) {
        return Arguments.of(name, expected, call);
    }

    static Stream<Arguments> refusedCalls() {
        return Stream.of(
            refused("begin with a target of glQueryCounter", ENUM, q -> GLSMQueries.glBeginQuery(TIMESTAMP, q)),
            refused("begin with an unknown target", ENUM, q -> GLSMQueries.glBeginQuery(GL11.GL_TEXTURE_2D, q)),
            refused("end with an unknown target", ENUM, q -> GLSMQueries.glEndQuery(GL11.GL_TEXTURE_2D)),
            refused("counter with a target of glBeginQuery", ENUM, q -> GLSMQueries.glQueryCounter(q, SAMPLES)),
            refused("begin of name 0", OPERATION, q -> GLSMQueries.glBeginQuery(SAMPLES, 0)),
            refused("counter of name 0", OPERATION, q -> GLSMQueries.glQueryCounter(0, TIMESTAMP)),
            refused("result of name 0", OPERATION, q -> GLSMQueries.glGetQueryObjecti(0, RESULT)),
            refused("result of a query never used", OPERATION, q -> assertEquals(UNWRITTEN, written(q, RESULT))),
            refused("end without begin", OPERATION, q -> GLSMQueries.glEndQuery(SAMPLES)));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("refusedCalls")
    void aBadCallIsRefused(String name, int expected, IntConsumer call) {
        final int query = queries.gen();
        GlState.assertError(expected, () -> call.accept(query), name);
        assertFalse(GLSMQueries.glIsQuery(query));
    }

    @Test
    void anActiveQueryIsLeftAlone() {
        whiteTarget();
        final int other = queries.gen();
        final int query = queries.gen();
        GLSMQueries.glBeginQuery(SAMPLES, query);
        draw.quad(0, 0, 4, 4);
        GlState.assertError(OPERATION, () -> GLSMQueries.glBeginQuery(PRIMITIVES, query), "begin with another target");
        GlState.assertError(OPERATION, () -> GLSMQueries.glQueryCounter(query, TIMESTAMP), "counter");
        for (int target : new int[] {SAMPLES, ANY}) GlState.assertError(OPERATION, () -> GLSMQueries.glBeginQuery(target, other), "a second occlusion query, 0x" + Integer.toHexString(target));
        GlState.assertError(OPERATION, () -> GLSMQueries.glEndQuery(ANY), "end of another target");
        for (int pname : new int[] {RESULT, AVAILABLE}) GlState.assertError(OPERATION, () -> assertEquals(UNWRITTEN, written(query, pname)), "read, 0x" + Integer.toHexString(pname));
        draw.quad(4, 4, 8, 8);
        GLSMQueries.glEndQuery(SAMPLES);
        assertFalse(GLSMQueries.glIsQuery(other));
        GlState.assertError(ENUM, () -> assertEquals(UNWRITTEN, written(query, GL15.GL_CURRENT_QUERY)), "an unknown value");
        GlState.assertError(OPERATION, () -> GLSMQueries.glBeginQuery(ANY, query), "begin again with another target");
        assertEquals(samples(32), written(query, RESULT));
        assertEquals(1, written(query, AVAILABLE));
    }

    @Test
    void deletingAnActiveQueryEndsIt() {
        whiteTarget();
        final int query = queries.gen();
        GLSMQueries.glBeginQuery(SAMPLES, query);
        draw.quad(0, 0, 8, 8);
        GLSMQueries.glDeleteQueries(query);
        assertFalse(GLSMQueries.glIsQuery(query));
        GlState.assertError(OPERATION, () -> GLSMQueries.glEndQuery(SAMPLES), "nothing is active");
        assertEquals(samples(4), result(queries.around(SAMPLES, () -> draw.quad(0, 0, 2, 2))));
    }

    @Test
    void theSamplesOfAQuadAreItsArea() {
        final Draw.Target target = whiteTarget();
        draw.quad(0, 0, TARGET_SIZE, TARGET_SIZE);
        Tex.clear(Tex.rgba(0, 0, 0, 255));
        final int first = queries.around(SAMPLES, () -> draw.quad(0, 0, 16, 8));
        draw.quad(20, 20, 24, 24);
        final int second = queries.around(SAMPLES, () -> draw.quad(0, 0, 3, 3));
        final int none = queries.around(SAMPLES, () -> {});
        assertEquals(samples(9), result(second));
        assertEquals(samples(16 * 8), result(first));
        assertEquals(0L, result(none));
        Tex.assertTexels(TARGET_SIZE, Tex.box(0, 0, 16, 8, Tex.WHITE, Tex.box(20, 20, 4, 4, Tex.WHITE, (x, y) -> Tex.rgba(0, 0, 0, 255))), target.read(), "drawn");
    }

    @Test
    void aQueryUsedAgainForgetsItsLastResult() {
        whiteTarget();
        final int query = queries.around(SAMPLES, draw::fill);
        assertEquals(samples(TARGET_SIZE * TARGET_SIZE), result(query));
        again(SAMPLES, query, () -> draw.quad(0, 0, 4, 4));
        again(SAMPLES, query, () -> draw.quad(0, 0, 5, 5));
        assertEquals(samples(25), result(query));
    }

    @Test
    void anySamplesIsOneOrZero() {
        whiteTarget();
        for (int target : backend().has(Need.GL_43) ? new int[] {ANY, GL43.GL_ANY_SAMPLES_PASSED_CONSERVATIVE} : new int[] {ANY}) {
            assertEquals(1L, result(queries.around(target, () -> {
                draw.quad(0, 0, 8, 8);
                GLSMDraws.glFlush();
                draw.quad(8, 8, 16, 16);
            })), "0x" + Integer.toHexString(target));
            assertEquals(0L, result(queries.around(target, () -> {})), "0x" + Integer.toHexString(target));
        }
    }

    @Test
    void whatTheDepthTestRejectsDoesNotCount() {
        whiteTarget();
        GLSMEnable.glEnable(GL11.GL_DEPTH_TEST);
        draw.quad(0, 0, 10, TARGET_SIZE);
        assertEquals(samples((TARGET_SIZE - 10) * TARGET_SIZE), result(queries.around(SAMPLES, draw::fill)));
        assertEquals(0L, result(queries.around(SAMPLES, draw::fill)));
    }

    @Test
    void everySampleOfAPixelCounts() {
        whiteTarget();
        tex.fbo(GL30.GL_FRAMEBUFFER);
        GLSMFramebuffer.glFramebufferRenderbuffer(GL30.GL_FRAMEBUFFER, Tex.C0, GL30.GL_RENDERBUFFER, tex.renderbuffer(GL11.GL_RGBA8, TARGET_SIZE, TARGET_SIZE, 4));
        Tex.assertComplete();
        assertEquals(samples(4 * 8 * 8), result(queries.around(SAMPLES, () -> draw.quad(0, 0, 8, 8))));
    }

    enum Between { FLUSH, FINISH, FRAME, CLEAR, MASKED_CLEAR, READ_PIXELS, OTHER_FRAMEBUFFER, BLIT, BUFFER_WRITE }

    private void run(Between between, Draw.Target target) {
        switch (between) {
            case FLUSH -> GLSMDraws.glFlush();
            case FINISH -> GLSMDraws.glFinish();
            case FRAME -> backend().nextFrame();
            case CLEAR -> Tex.clear(Tex.BLUE);
            case MASKED_CLEAR -> {
                GLSMBlend.glColorMask(true, false, false, false);
                Tex.clear(Tex.BLUE);
                GLSMBlend.glColorMask(true, true, true, true);
            }
            case READ_PIXELS -> target.read();
            case OTHER_FRAMEBUFFER -> {
                GLSMFramebuffer.glBindFramebuffer(GL30.GL_FRAMEBUFFER, 0);
                Tex.clear(Tex.BLUE);
                target.bind();
            }
            // From another format, which takes a draw where copies need the same one.
            case BLIT -> {
                tex.fbo(GL30.GL_FRAMEBUFFER, Tex.C0, tex.texture(GL11.GL_RGB8, TARGET_SIZE, TARGET_SIZE, GL11.GL_RGB, GL11.GL_UNSIGNED_BYTE));
                Tex.clear(Tex.GREEN);
                GLSMFramebuffer.glBindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER, target.fbo());
                GLSMFramebuffer.glBlitFramebuffer(0, 0, TARGET_SIZE, TARGET_SIZE, 0, 0, TARGET_SIZE, TARGET_SIZE, GL11.GL_COLOR_BUFFER_BIT, GL11.GL_NEAREST);
                target.bind();
                Tex.assertAll(Tex.GREEN, target.read(), "the blit");
            }
            case BUFFER_WRITE -> buf.empty(1 << 20);
        }
    }

    @ParameterizedTest(name = "{0}")
    @EnumSource(Between.class)
    void aQueryAddsUpItsDrawsAroundOtherWork(Between between) {
        final Draw.Target target = whiteTarget();
        assertEquals(samples(8 * 8 + 5 * 7), result(queries.around(SAMPLES, () -> {
            draw.quad(0, 0, 8, 8);
            run(between, target);
            draw.quad(16, 16, 21, 23);
        })));
    }

    @ParameterizedTest(name = "{0}")
    @EnumSource(value = Between.class, names = {"BLIT", "MASKED_CLEAR"})
    void whatIsNoDrawDoesNotCount(Between between) {
        final Draw.Target target = whiteTarget();
        assertEquals(0L, result(queries.around(SAMPLES, () -> run(between, target))));
    }

    @Test
    void pollingAQueryEndsWithoutAFlush() {
        whiteTarget();
        final int query = queries.around(SAMPLES, () -> draw.quad(0, 0, 8, 8));
        assertEquals(1, until(1, () -> GLSMQueries.glGetQueryObjecti(query, AVAILABLE)));
        assertEquals(samples(64), result(query));
    }

    @Test
    void primitivesAreCountedAsTheyAreMade() {
        whiteTarget();
        draw.array(2, new float[24]);
        assertEquals(4 + 2 + 5 * 3, result(queries.around(PRIMITIVES, () -> {
            GLSMDraws.glDrawArrays(GL11.GL_TRIANGLES, 0, 12);
            GLSMDraws.glDrawArrays(GL11.GL_TRIANGLE_STRIP, 0, 4);
            GLSMDraws.glFlush();
            GLSMDraws.glDrawArraysInstanced(GL11.GL_LINE_STRIP, 0, 6, 3);
        })));
        assertEquals(1 + 3, result(queries.around(PRIMITIVES, () -> GLSMDraws.glMultiDrawArrays(GL11.GL_TRIANGLES, intBuffer(0, 0, 3), intBuffer(3, 0, 9)))), "three draws in one call");
        buf.bound(GL15.GL_ELEMENT_ARRAY_BUFFER, new int[5]);
        assertEquals(2, result(queries.around(PRIMITIVES, () -> GLSMDraws.glDrawElements(GL11.GL_LINES, 5, GL11.GL_UNSIGNED_INT, 0L))), "a line and a half are left over");
        assertEquals(0, result(queries.around(PRIMITIVES, () -> {})));
    }

    @Test
    void queriesOfOtherKindsCountAtTheSameTime() {
        whiteTarget();
        final int[] inner = new int[2];
        final int elapsed = queries.around(ELAPSED, () -> {
            inner[0] = queries.around(PRIMITIVES, () -> {
                draw.quad(0, 0, 8, 8);
                inner[1] = queries.around(SAMPLES, () -> draw.quad(8, 8, 11, 11));
            });
            draw.quad(0, 0, 8, 8);
        });
        assertEquals(samples(9), result(inner[1]));
        assertEquals(4, result(inner[0]));
        if (backend().has(Need.TIMESTAMPS)) assertTrue(result(elapsed) > 0L);
    }

    private int counter() {
        final int query = queries.gen();
        GLSMQueries.glQueryCounter(query, TIMESTAMP);
        return query;
    }

    private void work() {
        for (int i = 0; i < 50; i++) draw.fill();
    }

    @Test
    void timesFollowTheOrderOfTheCalls() {
        require(Need.TIMESTAMPS);
        whiteTarget();
        final long before = GLSMQueries.glGetInteger64(TIMESTAMP);
        final int first = counter();
        work();
        final int second = counter();
        final long start = result(first);
        final long end = result(second);
        final long after = GLSMQueries.glGetInteger64(TIMESTAMP);
        assertTrue(before > 0L && before <= start && start < end && end <= after, before + ", " + start + ", " + end + ", " + after);
        long last = end;
        final int[] row = new int[600];
        for (int i = 0; i < row.length; i++) row[i] = counter();
        for (int query : row) {
            assertTrue(result(query) >= last, "a counter went back");
            last = result(query);
        }
    }

    @Test
    void elapsedTimeIsMoreThanZero() {
        require(Need.TIMESTAMPS);
        whiteTarget();
        assertTrue(result(queries.around(ELAPSED, this::work)) > 0L);
    }

    private int copied;

    private long fence() {
        copied = buf.empty(4096L);
        Buf.copy(buf.filled(Buf.direct(Buf.pattern(4096, 4))), 0L, copied, 0L, 4096L);
        return GLSMBuffers.glFenceSync(GL32.GL_SYNC_GPU_COMMANDS_COMPLETE, 0);
    }

    enum Wait { WITHOUT_THE_FLUSH_BIT, WITH_THE_FLUSH_BIT, POLL, POLL_THE_STATUS, SERVER }

    @ParameterizedTest(name = "{0}")
    @EnumSource(Wait.class)
    void aWaitEndsWhenTheWorkIsDone(Wait wait) {
        final long sync = fence();
        switch (wait) {
            case WITHOUT_THE_FLUSH_BIT, WITH_THE_FLUSH_BIT -> {
                if (wait == Wait.WITHOUT_THE_FLUSH_BIT) GLSMDraws.glFlush();
                final int status = GLSMBuffers.glClientWaitSync(sync, wait == Wait.WITH_THE_FLUSH_BIT ? GL32.GL_SYNC_FLUSH_COMMANDS_BIT : 0, 5 * SECOND);
                assertTrue(status == GL32.GL_CONDITION_SATISFIED || status == GL32.GL_ALREADY_SIGNALED, "0x" + Integer.toHexString(status));
                assertEquals(GL32.GL_ALREADY_SIGNALED, GLSMBuffers.glClientWaitSync(sync, 0, 0L), "a second wait");
                assertEquals(GL32.GL_SIGNALED, GLSMBuffers.glGetSynci(sync, GL32.GL_SYNC_STATUS, null));
            }
            case POLL -> assertEquals(GL32.GL_ALREADY_SIGNALED, until(GL32.GL_ALREADY_SIGNALED, () -> GLSMBuffers.glClientWaitSync(sync, GL32.GL_SYNC_FLUSH_COMMANDS_BIT, 0L)));
            case POLL_THE_STATUS -> {
                GLSMDraws.glFlush();
                assertEquals(GL32.GL_SIGNALED, until(GL32.GL_SIGNALED, () -> GLSMBuffers.glGetSynci(sync, GL32.GL_SYNC_STATUS, null)));
            }
            case SERVER -> {
                GLSMBuffers.glWaitSync(sync, 0, GL32.GL_TIMEOUT_IGNORED);
                final int after = buf.empty(4096L);
                Buf.copy(copied, 0L, after, 0L, 4096L);
                copied = after;
            }
        }
        GLSMBuffers.glDeleteSync(sync);
        assertArrayEquals(Buf.pattern(4096, 4), Buf.read(copied, 0L, 4096));
    }

    @Test
    void fencesInARowAreAllReached() {
        final long[] fences = new long[4];
        for (int i = 0; i < 4; i++) fences[i] = fence();
        assertFalse(GLSMBuffers.glClientWaitSync(fences[3], GL32.GL_SYNC_FLUSH_COMMANDS_BIT, 5 * SECOND) == GL32.GL_TIMEOUT_EXPIRED);
        for (long fence : fences) {
            assertEquals(GL32.GL_ALREADY_SIGNALED, GLSMBuffers.glClientWaitSync(fence, 0, 0L), "one wait is enough for those before it");
            GLSMBuffers.glDeleteSync(fence);
        }
    }

    @Test
    void aFenceDescribesItself() {
        final long sync = fence();
        final IntBuffer length = BufferUtils.createIntBuffer(1);
        assertEquals(GL32.GL_SYNC_FENCE, GLSMBuffers.glGetSynci(sync, GL32.GL_OBJECT_TYPE, length));
        assertEquals(1, length.get(0));
        assertEquals(GL32.GL_SYNC_GPU_COMMANDS_COMPLETE, GLSMBuffers.glGetSynci(sync, GL32.GL_SYNC_CONDITION, null));
        assertEquals(0, GLSMBuffers.glGetSynci(sync, GL32.GL_SYNC_FLAGS, null));
        GLSMBuffers.glDeleteSync(sync);
        GLSMBuffers.glDeleteSync(0L);
    }

    private static Arguments bad(String name, int expected, LongConsumer call) {
        return Arguments.of(name, expected, call);
    }

    static Stream<Arguments> badSyncCalls() {
        return Stream.of(
            bad("fence with another condition", ENUM, s -> assertEquals(0L, GLSMBuffers.glFenceSync(GL32.GL_SYNC_STATUS, 0))),
            bad("fence with flags", VALUE, s -> assertEquals(0L, GLSMBuffers.glFenceSync(GL32.GL_SYNC_GPU_COMMANDS_COMPLETE, 1))),
            bad("client wait with unknown flags", VALUE, s -> assertEquals(GL32.GL_WAIT_FAILED, GLSMBuffers.glClientWaitSync(s, 2, 0L))),
            bad("server wait with flags", VALUE, s -> GLSMBuffers.glWaitSync(s, 1, GL32.GL_TIMEOUT_IGNORED)),
            bad("server wait with a timeout", VALUE, s -> GLSMBuffers.glWaitSync(s, 0, 5L)),
            bad("an unknown value", ENUM, s -> GLSMBuffers.glGetSynci(s, GL11.GL_TEXTURE_2D, null)));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("badSyncCalls")
    void aBadSyncCallIsRefused(String name, int expected, LongConsumer call) {
        final long sync = fence();
        GlState.assertError(expected, () -> call.accept(sync), name);
        GLSMBuffers.glDeleteSync(sync);
    }
}
