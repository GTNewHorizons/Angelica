package com.gtnewhorizons.angelica.vulkan.glrig;

import com.gtnewhorizons.angelica.glsm.GLSMBuffers;
import com.gtnewhorizons.angelica.glsm.GLSMDraws;
import com.gtnewhorizons.angelica.glsm.GLSMQueries;
import com.gtnewhorizons.angelica.glsm.GLSMTextures;
import com.gtnewhorizons.angelica.glsm.suite.Buf;
import com.gtnewhorizons.angelica.glsm.suite.GlState;
import com.gtnewhorizons.angelica.glsm.suite.GlSuite;
import com.gtnewhorizons.angelica.glsm.suite.Tex;
import com.gtnewhorizons.angelica.glsm.testutil.TestThreads;
import com.gtnewhorizons.angelica.vulkan.window.LogLines;
import org.apache.logging.log4j.Level;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Named;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL12;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL30;
import org.lwjgl.opengl.GL31;

import java.nio.ByteBuffer;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.function.Consumer;
import java.util.stream.Stream;

import static com.gtnewhorizons.angelica.glsm.suite.Tex.GREEN;
import static com.gtnewhorizons.angelica.glsm.suite.Tex.RED;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

@VkGlRig
class RecorderThreadsTest extends GlSuite {

    private static final int TEXTURE_2D = GL11.GL_TEXTURE_2D;
    private static final int RGBA = GL11.GL_RGBA;
    private static final int UBYTE = GL11.GL_UNSIGNED_BYTE;
    private static final int BUFFER = GL15.GL_ARRAY_BUFFER;
    private static final int NO_NAME = 1_000_000;

    private static final class Objects {
        final int buffer;
        final int texture;
        final int other;
        final int renderbuffer;
        final ByteBuffer pixels = BufferUtils.createByteBuffer(4 * 4 * 4);

        Objects(Tex tex, Buf buf) {
            buffer = buf.empty(64);
            texture = tex.target(GL11.GL_RGBA8, 4, 4);
            other = tex.target(GL11.GL_RGBA8, 4, 4);
            renderbuffer = tex.renderbuffer(GL11.GL_RGBA8, 4, 4, 0);
        }
    }

    private Objects objects;

    @BeforeEach
    void setUp() {
        objects = new Objects(tex, buf);
        GlRig.nextFrame();
        assertTrue(isAlone(), "another thread has a recorder before the test");
    }

    private static boolean isAlone() {
        return GlRig.session().recorder().recorder.isAlone();
    }

    private static Named<Consumer<Objects>> call(String name, Consumer<Objects> call) {
        return Named.of(name, call);
    }

    static Stream<Named<Consumer<Objects>>> callsThatNeedAContext() {
        return Stream.of(
            call("glBindBuffer", o -> GLSMBuffers.glBindBuffer(BUFFER, o.buffer)),
            call("glBindBufferBase", o -> GLSMBuffers.glBindBufferBase(GL31.GL_UNIFORM_BUFFER, 0, o.buffer)),
            call("glBindBufferRange", o -> GLSMBuffers.glBindBufferRange(GL31.GL_UNIFORM_BUFFER, 0, o.buffer, 0L, 16L)),
            call("glBufferData", o -> GLSMBuffers.glBufferData(BUFFER, o.pixels, GL15.GL_STATIC_DRAW)),
            call("glBufferData without data", _ -> GLSMBuffers.glBufferData(BUFFER, 64L, GL15.GL_STATIC_DRAW)),
            call("glBufferStorage", _ -> GLSMBuffers.glBufferStorage(BUFFER, 128L, 0)),
            call("glBufferSubData", o -> GLSMBuffers.glBufferSubData(BUFFER, 0L, o.pixels)),
            call("glGetBufferSubData", o -> GLSMBuffers.glGetBufferSubData(BUFFER, 0L, o.pixels)),
            call("glCopyBufferSubData", _ -> GLSMBuffers.glCopyBufferSubData(GL31.GL_COPY_READ_BUFFER, GL31.GL_COPY_WRITE_BUFFER, 0L, 0L, 4L)),
            call("glClearBufferData", o -> GLSMBuffers.glClearBufferData(BUFFER, GL30.GL_R8, GL11.GL_RED, UBYTE, o.pixels)),
            call("glClearBufferSubData", o -> GLSMBuffers.glClearBufferSubData(BUFFER, GL30.GL_R8, 0L, 8L, GL11.GL_RED, UBYTE, o.pixels)),
            call("glGetBufferParameteri", _ -> GLSMBuffers.glGetBufferParameteri(BUFFER, GL15.GL_BUFFER_SIZE)),
            call("glMapBuffer", _ -> GLSMBuffers.glMapBuffer(BUFFER, GL15.GL_WRITE_ONLY)),
            call("glMapBufferRange", _ -> GLSMBuffers.glMapBufferRange(BUFFER, 0L, 4L, GL30.GL_MAP_WRITE_BIT)),
            call("glFlushMappedBufferRange", _ -> GLSMBuffers.glFlushMappedBufferRange(BUFFER, 0L, 16L)),
            call("glUnmapBuffer", _ -> GLSMBuffers.glUnmapBuffer(BUFFER)),
            call("glGenQueries", _ -> GLSMQueries.glGenQueries()),
            call("glBeginQuery", _ -> GLSMQueries.glBeginQuery(GL15.GL_SAMPLES_PASSED, 1)),
            call("glDeleteQueries", _ -> GLSMQueries.glDeleteQueries(1)),
            call("texImage2D", o -> GlRig.backend().texImage2D(TEXTURE_2D, 0, GL11.GL_RGBA8, 4, 4, 0, RGBA, UBYTE, o.pixels)),
            call("texSubImage2D", o -> GlRig.backend().texSubImage2D(TEXTURE_2D, 0, 0, 0, 4, 4, RGBA, UBYTE, o.pixels)),
            call("texStorage2D", _ -> GlRig.backend().texStorage2D(TEXTURE_2D, 1, GL11.GL_RGBA8, 4, 4)),
            call("texBuffer", o -> GlRig.backend().texBuffer(GL31.GL_TEXTURE_BUFFER, GL11.GL_RGBA8, o.buffer)),
            call("getTexImage", o -> GlRig.backend().getTexImage(TEXTURE_2D, 0, RGBA, UBYTE, o.pixels)),
            call("generateMipmap", _ -> GlRig.backend().generateMipmap(TEXTURE_2D)),
            call("copyTexSubImage2D", _ -> GlRig.backend().copyTexSubImage2D(TEXTURE_2D, 0, 0, 0, 0, 0, 4, 4)),
            call("renderbufferStorage", _ -> GlRig.backend().renderbufferStorage(GL30.GL_RENDERBUFFER, GL11.GL_RGBA8, 4, 4)),
            call("readPixels", o -> GlRig.backend().readPixels(0, 0, 4, 4, RGBA, UBYTE, o.pixels)),
            call("blitFramebuffer", _ -> GlRig.backend().blitFramebuffer(0, 0, 4, 4, 0, 0, 4, 4, GL11.GL_COLOR_BUFFER_BIT, GL11.GL_NEAREST)),
            call("clear", _ -> GlRig.backend().clear(GL11.GL_COLOR_BUFFER_BIT)),
            call("drawArrays", _ -> GlRig.backend().drawArrays(GL11.GL_TRIANGLES, 0, 3)));
    }

    static Stream<Named<Consumer<Objects>>> callsByName() {
        return Stream.of(
            call("namedBufferData", o -> GlRig.backend().namedBufferData(o.buffer, 32L, GL15.GL_STATIC_DRAW)),
            call("namedBufferSubData", o -> GlRig.backend().namedBufferSubData(o.buffer, 0L, o.pixels)),
            call("textureImage2D", o -> GlRig.backend().textureImage2DEXT(o.texture, TEXTURE_2D, 0, GL11.GL_RGBA8, 4, 4, 0, RGBA, UBYTE, o.pixels)),
            call("textureSubImage2D", o -> GlRig.backend().textureSubImage2D(o.texture, 0, 0, 0, 4, 4, RGBA, UBYTE, o.pixels)),
            call("copyImageSubData", o -> GlRig.backend().copyImageSubData(o.texture, TEXTURE_2D, 0, 0, 0, 0, o.other, TEXTURE_2D, 0, 0, 0, 0, 4, 4, 1)),
            call("clearTexImage", o -> GlRig.backend().clearTexImage(o.texture, 0, RGBA, UBYTE, o.pixels)),
            call("generateTextureMipmap", o -> GlRig.backend().generateTextureMipmap(o.texture)),
            call("textureImage2D with a wrong target", o -> GlRig.backend().textureImage2DEXT(o.texture, GL12.GL_TEXTURE_3D, 0, GL11.GL_RGBA8, 4, 4, 0, RGBA, UBYTE, o.pixels)),
            call("textureSubImage2D of no texture", o -> GlRig.backend().textureSubImage2D(NO_NAME, 0, 0, 0, 4, 4, RGBA, UBYTE, o.pixels)),
            call("copyImageSubData of no texture", o -> GlRig.backend().copyImageSubData(NO_NAME, TEXTURE_2D, 0, 0, 0, 0, o.other, TEXTURE_2D, 0, 0, 0, 0, 4, 4, 1)),
            call("clearTexImage of no texture", o -> GlRig.backend().clearTexImage(NO_NAME, 0, RGBA, UBYTE, o.pixels)),
            call("generateTextureMipmap of no texture", _ -> GlRig.backend().generateTextureMipmap(NO_NAME)),
            call("the base level", o -> GlRig.backend().textureParameteri(o.texture, TEXTURE_2D, GL12.GL_TEXTURE_BASE_LEVEL, 1)),
            call("deleteBuffers", o -> GlRig.backend().deleteBuffers(o.buffer)),
            call("deleteTextures", _ -> GlRig.backend().deleteTextures(GlRig.backend().createTextures(TEXTURE_2D))),
            call("deleteRenderbuffers", o -> GlRig.backend().deleteRenderbuffers(o.renderbuffer)));
    }

    private static void assertAloneBeside(TestThreads.Body body) throws InterruptedException {
        final CountDownLatch called = new CountDownLatch(1);
        final CountDownLatch done = new CountDownLatch(1);
        final Worker worker = Worker.start("lives on", () -> {
            try {
                body.run();
            } finally {
                called.countDown();
            }
            ContextRig.await(done, "the test");
        });
        ContextRig.await(called, "the call");
        final boolean alone = isAlone();
        done.countDown();
        worker.join();
        assertTrue(alone, "the thread keeps a recorder");
    }

    @ParameterizedTest
    @MethodSource("callsThatNeedAContext")
    void aRefusedCallLeavesNoRecorder(Consumer<Objects> call) throws InterruptedException {
        assertAloneBeside(() -> assertThrows(IllegalStateException.class, () -> call.accept(objects)));
    }

    @ParameterizedTest
    @MethodSource("callsByName")
    void aThreadWithoutAContextGivesItsRecorderBack(Consumer<Objects> call) throws InterruptedException {
        assertAloneBeside(() -> call.accept(objects));
        GlState.takeError();
    }

    private static void besideAWriterThatNeverSubmits(int texture, TestThreads.Body body) throws Throwable {
        GLSMTextures.glBindTexture(TEXTURE_2D, texture);
        GLSMDraws.glFlush();
        final CountDownLatch written = new CountDownLatch(1);
        final CountDownLatch done = new CountDownLatch(1);
        final Worker writer = Worker.withContext("never submits", () -> {
            GLSMTextures.glBindTexture(TEXTURE_2D, texture);
            write(0);
            written.countDown();
            ContextRig.await(done, "the test");
            GLSMTextures.glBindTexture(TEXTURE_2D, 0);
        });
        try {
            ContextRig.await(written, "the writes");
            body.run();
        } finally {
            done.countDown();
            writer.join();
            GLSMTextures.glBindTexture(TEXTURE_2D, 0);
        }
    }

    private static void write(int texel) {
        GLSMTextures.glTexSubImage2D(TEXTURE_2D, 0, 0, 0, 1, 1, RGBA, UBYTE, Buf.words(texel));
    }

    private static void copyTexel(int from, int to) {
        GLSMTextures.glCopyImageSubData(from, TEXTURE_2D, 0, 0, 0, 0, to, TEXTURE_2D, 0, 0, 0, 0, 1, 1, 1);
    }

    private static void assertWaitedOnce(List<String> warnings, long start) {
        final long millis = (System.nanoTime() - start) / 1_000_000L;
        assertTrue(millis >= 900L && millis < 1_900L, millis + " ms");
        assertEquals(1, warnings.size(), warnings::toString);
        assertTrue(warnings.getFirst().contains("never submits"), warnings::toString);
    }

    @Test
    void aWriterThatDoesNotSubmitIsNotAwaitedInEveryFrame() throws Throwable {
        besideAWriterThatNeverSubmits(objects.texture, () -> {
            final long start = System.nanoTime();
            assertWaitedOnce(LogLines.of(Level.WARN, () -> {
                for (int frame = 0; frame < 5; frame++) {
                    copyTexel(objects.texture, objects.other);
                    GlRig.nextFrame();
                }
            }), start);
        });
    }

    @Test
    void aWriterIsAwaitedAgainForItsNextRecording() throws Throwable {
        final int copy = tex.black(GL11.GL_RGBA8, 1, 1);
        GLSMDraws.glFlush();
        final CountDownLatch first = new CountDownLatch(1);
        final CountDownLatch gaveUp = new CountDownLatch(1);
        final CountDownLatch second = new CountDownLatch(1);
        final Worker writer = Worker.withContext("submits late", () -> {
            GLSMTextures.glBindTexture(TEXTURE_2D, objects.texture);
            write(RED);
            first.countDown();
            ContextRig.await(gaveUp, "the first copy");
            GLSMDraws.glFlush();
            write(GREEN);
            second.countDown();
            Thread.sleep(200L);
            GLSMDraws.glFlush();
            GLSMTextures.glBindTexture(TEXTURE_2D, 0);
        });
        ContextRig.await(first, "the first write");
        copyTexel(objects.texture, copy);
        gaveUp.countDown();
        ContextRig.await(second, "the second write");
        copyTexel(objects.texture, copy);
        GLSMDraws.glFlush();
        writer.join();
        Tex.assertAll(GREEN, Tex.rgbaOf(copy, 0, 1, 1), "copied after the writer's second submit");
    }
}
