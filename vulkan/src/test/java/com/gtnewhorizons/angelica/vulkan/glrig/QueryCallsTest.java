package com.gtnewhorizons.angelica.vulkan.glrig;

import com.gtnewhorizons.angelica.glsm.GLSMBuffers;
import com.gtnewhorizons.angelica.glsm.GLSMDraws;
import com.gtnewhorizons.angelica.glsm.GLSMPrograms;
import com.gtnewhorizons.angelica.glsm.GLSMQueries;
import com.gtnewhorizons.angelica.glsm.suite.Buf;
import com.gtnewhorizons.angelica.glsm.suite.Draw;
import com.gtnewhorizons.angelica.glsm.suite.GlState;
import com.gtnewhorizons.angelica.glsm.suite.GlSuite;
import com.gtnewhorizons.angelica.glsm.suite.Need;
import com.gtnewhorizons.angelica.glsm.suite.Tex;
import com.gtnewhorizons.angelica.vulkan.Approximation;
import com.gtnewhorizons.angelica.vulkan.device.VulkanException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL32;
import org.lwjgl.opengl.GL33;
import org.lwjgl.vulkan.VK10;

import java.nio.IntBuffer;
import java.util.function.IntSupplier;

import static com.gtnewhorizons.angelica.glsm.suite.Queries.again;
import static com.gtnewhorizons.angelica.glsm.suite.Queries.result;
import static com.gtnewhorizons.angelica.glsm.suite.Queries.samples;
import static com.gtnewhorizons.angelica.glsm.suite.Queries.until;
import static com.gtnewhorizons.angelica.vulkan.glrig.QueryRig.isAvailable;
import static com.gtnewhorizons.angelica.vulkan.glrig.QueryRig.withDriver;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

@VkGlRig
class QueryCallsTest extends GlSuite {

    private static final int OPERATION = GL11.GL_INVALID_OPERATION;
    private static final int SAMPLES = GL15.GL_SAMPLES_PASSED;
    private static final int RESULT = GL15.GL_QUERY_RESULT;
    private static final int MORE_THAN_ALL_POOLS = 40_000;
    private static final long LEAST_SHARE = 32L;

    private Draw.Target target;

    @BeforeEach
    void setUp() {
        target = draw.target();
        Tex.clear(0f, 0f, 0f, 1f);
        programs.color(Tex.WHITE);
    }

    private int counter() {
        final int query = queries.gen();
        GLSMQueries.glQueryCounter(query, GL33.GL_TIMESTAMP);
        return query;
    }

    private static void strip() {
        GLSMDraws.glDrawArrays(GL11.GL_TRIANGLE_STRIP, 0, 4);
    }

    private void whole() {
        draw.array(2, -1f, -1f, 1f, -1f, -1f, 1f, 1f, 1f);
    }

    @Test
    void aValueTooLargeForItsTypeIsTheLargestOfThatType() {
        final int query = queries.around(SAMPLES, QueryCallsTest::strip);
        withDriver((method, args, real) -> {
            final Object result = real.call();
            if (method.equals("read")) ((long[]) args[3])[0] = 3L << 30;
            return result;
        }, () -> assertEquals(samples(3L << 30), result(query)));
        assertEquals((int) samples(Integer.MAX_VALUE), GLSMQueries.glGetQueryObjecti(query, RESULT));
    }

    @Test
    void whatNothingCountsIsZeroAtOnce() {
        Approximations.forget(Approximation.TIMESTAMPS);
        QueryRig.without("TIME", () -> {
            for (int query : new int[] {counter(), queries.around(GL33.GL_TIME_ELAPSED, () -> {})}) {
                assertTrue(isAvailable(query));
                assertEquals(0L, result(query));
            }
            assertEquals(0L, GLSMQueries.glGetInteger64(GL33.GL_TIMESTAMP));
        });
        assertTrue(Approximations.reported(Approximation.TIMESTAMPS));
    }

    private static void withoutNewPools(Runnable body) {
        withDriver((method, _, real) -> {
            if (method.equals("createPool")) throw new VulkanException("vkCreateQueryPool", VK10.VK_ERROR_OUT_OF_DEVICE_MEMORY);
            return real.call();
        }, body);
    }

    @ParameterizedTest(name = "a counter: {0}")
    @ValueSource(booleans = {false, true})
    void aQueryThatFindsNoPoolIsOutOfMemoryAndTheDrawGoesOn(boolean time) {
        if (time) require(Need.TIMESTAMPS);
        whole();
        final int query = queries.gen();
        withoutNewPools(() -> {
            int error = GL11.GL_NO_ERROR;
            for (int i = 0; i < MORE_THAN_ALL_POOLS && error == GL11.GL_NO_ERROR; i++) {
                if (time) GLSMQueries.glQueryCounter(query, GL33.GL_TIMESTAMP);
                else GLSMQueries.glBeginQuery(SAMPLES, query);
                error = GLSMQueries.glGetError();
                Tex.scissor(0, 0, error == GL11.GL_NO_ERROR ? 1 : Draw.TARGET_SIZE, Draw.TARGET_SIZE);
                strip();
                if (!time) GLSMQueries.glEndQuery(SAMPLES);
            }
            assertEquals(GL11.GL_OUT_OF_MEMORY, error);
        });
        Tex.assertAll(Tex.WHITE, target.read(), "the draw");
        GlState.assertError(OPERATION, () -> result(query), "its result");
        if (time) GLSMQueries.glQueryCounter(query, GL33.GL_TIMESTAMP);
        else again(SAMPLES, query, QueryCallsTest::strip);
        assertTrue(result(query) > 0L);
    }

    @Test
    void moreQueriesThanOneRenderPassCanCountKeepTheirResults() {
        final IntBuffer names = IntBuffer.allocate(20_000);
        GLSMQueries.glGenQueries(names);
        whole();
        for (int i = 0; i < names.capacity(); i++) {
            Tex.scissor(0, 0, i % Draw.TARGET_SIZE + 1, 1);
            again(SAMPLES, names.get(i), QueryCallsTest::strip);
        }
        for (int i = 0; i < names.capacity(); i++) {
            if (result(names.get(i)) != samples(i % Draw.TARGET_SIZE + 1)) assertEquals(samples(i % Draw.TARGET_SIZE + 1), result(names.get(i)), "query " + i);
            GLSMQueries.glDeleteQueries(names.get(i));
        }
    }

    private long fenceAfterACopy() {
        Buf.copy(buf.empty(4096), 0L, buf.empty(4096), 0L, 4096L);
        return GLSMBuffers.glFenceSync(GL32.GL_SYNC_GPU_COMMANDS_COMPLETE, 0);
    }

    @ParameterizedTest(name = "of the status: {0}")
    @ValueSource(booleans = {false, true})
    void pollingAFenceEndsWithoutAFlush(boolean status) {
        final long sync = fenceAfterACopy();
        final IntSupplier poll = () -> status ? GLSMBuffers.glGetSynci(sync, GL32.GL_SYNC_STATUS, null) : GLSMBuffers.glClientWaitSync(sync, 0, 0L);
        final long submits = GlRig.submits();
        assertEquals(status ? GL32.GL_UNSIGNALED : GL32.GL_TIMEOUT_EXPIRED, poll.getAsInt());
        assertEquals(submits, GlRig.submits());
        final int reached = status ? GL32.GL_SIGNALED : GL32.GL_ALREADY_SIGNALED;
        assertEquals(reached, until(reached, poll));
        GLSMBuffers.glDeleteSync(sync);
    }

    @Test
    void aWaitWithATimeoutSubmitsTheFence() {
        final long sync = fenceAfterACopy();
        assertEquals(GL32.GL_CONDITION_SATISFIED, GLSMBuffers.glClientWaitSync(sync, 0, 5_000_000_000L));
        GLSMBuffers.glDeleteSync(sync);
    }

    @Test
    void aPollAfterEachQuerySubmitsNothing() {
        final int query = queries.gen();
        final long submits = GlRig.submits();
        for (int i = 0; i < 100; i++) {
            again(SAMPLES, query, () -> draw.quad(0, 0, 8, 8));
            assertFalse(isAvailable(query));
        }
        assertEquals(submits, GlRig.submits());
        assertEquals(samples(64), result(query));
    }

    @Test
    void theTimeOfDrawsInsideOnePassIsMeasured() {
        require(Need.TIMESTAMPS);
        draw.target(GL11.GL_RGBA8, 1024, 1024);
        whole();
        GLSMPrograms.glUseProgram(programs.link(Draw.POSITION_VS, "out vec4 color;\nvoid main() { float x = gl_FragCoord.x; for (int i = 0; i < 300; i++) x = sin(x + gl_FragCoord.y); color = vec4(x); }\n"));
        strip();
        GLSMDraws.glFinish();
        int draws = 4;
        long all;
        do {
            final int more = draws *= 2;
            all = result(queries.around(GL33.GL_TIME_ELAPSED, () -> {
                for (int i = 0; i < more; i++) {
                    strip();
                }
                GLSMDraws.glFinish();
            }));
        } while (all < 10_000_000L && draws < 4096);
        final int count = draws;
        strip();
        final int elapsed = queries.around(GL33.GL_TIME_ELAPSED, () -> {
            for (int i = 0; i < count; i++) {
                strip();
            }
        });
        final int first = counter();
        for (int i = 0; i < count; i++) {
            strip();
        }
        final int second = counter();
        strip();
        final long inside = result(elapsed);
        final long between = result(second) - result(first);
        assertTrue(Math.min(inside, between) > all / LEAST_SHARE, "inside " + inside + ", between " + between + " of " + all + " ns");
    }
}
