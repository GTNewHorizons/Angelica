package com.gtnewhorizons.angelica.vulkan.glrig;

import com.gtnewhorizons.angelica.glsm.GLSMPrograms;
import com.gtnewhorizons.angelica.glsm.GLSMQueries;
import com.gtnewhorizons.angelica.glsm.GLStateManager;
import com.gtnewhorizons.angelica.glsm.suite.Draw;
import com.gtnewhorizons.angelica.glsm.suite.GlSuite;
import com.gtnewhorizons.angelica.glsm.suite.Tex;
import com.gtnewhorizons.angelica.glsm.testutil.TestThreads;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.lwjgl.opengl.Display;
import org.lwjgl.opengl.Drawable;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL33;

import java.util.concurrent.atomic.AtomicInteger;

import static com.gtnewhorizons.angelica.glsm.suite.GlState.assertError;
import static com.gtnewhorizons.angelica.glsm.suite.Queries.again;
import static com.gtnewhorizons.angelica.glsm.suite.Queries.result;
import static com.gtnewhorizons.angelica.glsm.suite.Queries.samples;
import static com.gtnewhorizons.angelica.glsm.suite.Tex.WHITE;
import static com.gtnewhorizons.angelica.glsm.suite.Tex.rgba;
import static com.gtnewhorizons.angelica.vulkan.glrig.QueryRig.isAvailable;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

@VkGlRig
@Tag("vk-gl-rig-fallback")
class QueryContextTest extends GlSuite {

    private static final int OPERATION = GL11.GL_INVALID_OPERATION;
    private static final int SAMPLES = GL15.GL_SAMPLES_PASSED;

    private Draw.Target target;
    private int program;

    @BeforeEach
    void setUp() {
        target = draw.target();
        Tex.clear(rgba(0, 0, 0, 255));
        program = programs.color(WHITE);
    }

    private void use() {
        target.bind();
        GLSMPrograms.glUseProgram(program);
    }

    private int begun(int target) {
        final int query = queries.gen();
        GLSMQueries.glBeginQuery(target, query);
        return query;
    }

    private void square(int size) {
        draw.quad(0, 0, size, size);
    }

    @Test
    void anotherContextDoesNotKnowTheName() throws Exception {
        final int query = queries.around(SAMPLES, () -> square(8));
        Worker.withContext("other context", () -> {
            assertFalse(GLSMQueries.glIsQuery(query));
            assertError(OPERATION, () -> GLSMQueries.glBeginQuery(SAMPLES, query), "begin");
            assertError(OPERATION, () -> GLSMQueries.glQueryCounter(query, GL33.GL_TIMESTAMP), "counter");
            assertError(OPERATION, () -> result(query), "result");
            assertError(GL11.GL_NO_ERROR, () -> GLSMQueries.glDeleteQueries(query), "delete");
        }).join();
        assertEquals(samples(64), result(query));
    }

    @Test
    void eachContextCountsItsOwnDraws() throws Exception {
        final int query = begun(SAMPLES);
        square(8);
        Worker.withContext("other context", () -> {
            use();
            assertError(OPERATION, () -> GLSMQueries.glEndQuery(SAMPLES), "nothing is active here");
            final int own = GLSMQueries.glGenQueries();
            again(SAMPLES, own, () -> square(3));
            assertEquals(samples(9), result(own));
        }).join();
        square(4);
        GLSMQueries.glEndQuery(SAMPLES);
        assertEquals(samples(64 + 16), result(query));
    }

    @Test
    void whatAContextHasNotReadBeforeItMovesIsLost() throws Exception {
        final int read = queries.around(SAMPLES, () -> square(8));
        final int unread = queries.around(SAMPLES, () -> square(7));
        final int active = begun(SAMPLES);
        square(6);
        assertEquals(samples(64), result(read));
        Worker.runWithDisplayContext("next thread", () -> {
            assertEquals(samples(64), result(read));
            assertError(OPERATION, () -> GLSMQueries.glEndQuery(SAMPLES), "the end of the active one");
            for (int query : new int[] {unread, active}) {
                assertError(OPERATION, () -> assertTrue(isAvailable(query), "a loop of polls would never end"), "lost");
            }
            again(SAMPLES, read, () -> square(3));
            again(SAMPLES, unread, () -> square(4));
            assertEquals(samples(9), result(read));
            assertEquals(samples(16), result(unread));
        });
        assertEquals(samples(16), result(unread));
        again(SAMPLES, active, () -> square(5));
        assertEquals(samples(25), result(active));
    }

    @Test
    void aReleasedContextGivesItsFreePoolsBackBeforeTheNextThreadHasIt() {
        final int[] names = new int[1_000];
        for (int i = 0; i < names.length; i++) {
            again(SAMPLES, names[i] = GLSMQueries.glGenQueries(), () -> square(1));
        }
        for (int name : names) {
            result(name);
            GLSMQueries.glDeleteQueries(name);
        }
        final AtomicInteger destroyed = new AtomicInteger();
        QueryRig.withDriver((method, _, real) -> {
            if (method.equals("destroyPool")) destroyed.incrementAndGet();
            return real.call();
        }, () -> assertDoesNotThrow(() -> Worker.runWithDisplayContext("next thread", () -> assertTrue(destroyed.get() > 0))));
    }

    @Test
    void whatAThreadThatDiedDidNotReadIsLost() throws Exception {
        final Drawable display = Display.getDrawable();
        final int read = queries.gen();
        final int ended = queries.gen();
        final int active = queries.gen();
        GLStateManager.releaseContext(display);
        try {
            TestThreads.run("dies", () -> {
                GLStateManager.makeCurrent(display);
                again(SAMPLES, read, () -> square(8));
                assertEquals(samples(64), result(read));
                again(SAMPLES, ended, () -> square(8));
                GLSMQueries.glBeginQuery(SAMPLES, active);
                square(8);
            });
        } finally {
            GLStateManager.makeCurrent(display);
        }
        assertEquals(samples(64), result(read));
        assertError(OPERATION, () -> result(ended), "ended");
        assertError(OPERATION, () -> assertTrue(isAvailable(ended), "a loop of polls would never end"), "ended, available");
        assertError(GL11.GL_NO_ERROR, () -> GLSMQueries.glEndQuery(SAMPLES), "the end of the active one");
        assertError(OPERATION, () -> result(active), "active");
        for (int query : new int[] {ended, active}) {
            again(SAMPLES, query, () -> square(4));
            assertEquals(samples(16), result(query));
        }
    }
}
