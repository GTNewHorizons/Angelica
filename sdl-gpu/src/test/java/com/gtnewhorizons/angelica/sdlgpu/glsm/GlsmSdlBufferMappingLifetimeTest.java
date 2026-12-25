package com.gtnewhorizons.angelica.sdlgpu.glsm;

import com.gtnewhorizons.angelica.glsm.GLSMBuffers;
import com.gtnewhorizons.angelica.glsm.GLSMDraws;
import com.gtnewhorizons.angelica.glsm.GLSMPrograms;
import com.gtnewhorizons.angelica.glsm.GLSMRasterizer;
import com.gtnewhorizons.angelica.glsm.GLSMVertexInput;
import com.gtnewhorizons.angelica.glsm.backend.BackendManager;
import com.gtnewhorizons.angelica.glsm.backend.RenderBackend;
import com.gtnewhorizons.angelica.glsm.suite.Buf;
import com.gtnewhorizons.angelica.glsm.suite.Draw;
import com.gtnewhorizons.angelica.glsm.suite.GlSuite;
import com.gtnewhorizons.angelica.glsm.suite.Tex;
import com.gtnewhorizons.angelica.glsm.testutil.TestThreads;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL30;
import org.lwjgl.opengl.GL31;
import org.lwjgl.opengl.GL44;

import static com.gtnewhorizons.angelica.glsm.suite.Tex.BLUE;
import static com.gtnewhorizons.angelica.glsm.suite.Tex.GREEN;
import static com.gtnewhorizons.angelica.glsm.suite.Tex.RED;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;

/** Buffer writes between draws that share a render pass, frames that end between them, and the bounds of the copy that uniform buffers have on the CPU. */
@Tag("glsm-sdl")
@ExtendWith(GlsmSdlFrameExtension.class)
class GlsmSdlBufferMappingLifetimeTest extends GlSuite {

    private static final int ARRAY = GL15.GL_ARRAY_BUFFER;
    private static final int WRITE = GL30.GL_MAP_WRITE_BIT | GL30.GL_MAP_INVALIDATE_RANGE_BIT;

    private Draw.Target target;
    private int buffer;

    @BeforeEach
    void setUp() {
        target = draw.target(GL11.GL_RGBA8, 2, 1);
        colored();
    }

    /** Draws take their color from the first word of the buffer. */
    private void colored() {
        GLSMRasterizer.glViewport(0, 0, 2, 1);
        draw.array();
        buffer = buf.bound(ARRAY, GREEN, GREEN, GREEN, RED, RED, RED);
        pointer(0L);
        GLSMVertexInput.glEnableVertexAttribArray(0);
        GLSMPrograms.glUseProgram(programs.link("layout(location = 0) in vec4 a_color;\nout vec4 v_color;\n" + Draw.COVER_VS.replace("gl_VertexID", "gl_VertexID % 4").replace("{ ", "{ v_color = a_color; "),
            "in vec4 v_color;\nout vec4 color;\nvoid main() { color = v_color; }\n"));
    }

    private static void pointer(long offset) {
        GLSMVertexInput.glVertexAttribPointer(0, 4, GL11.GL_UNSIGNED_BYTE, true, 4, offset);
    }

    private static void drawPixel(int x) {
        Tex.scissor(x, 0, 1, 1);
        GLSMDraws.glDrawArrays(GL11.GL_TRIANGLES, 0, 3);
    }

    private static void write(int color) {
        GLSMBuffers.glBufferSubData(ARRAY, 0L, Buf.words(color, color, color));
    }

    private static long pass() {
        return GlsmSdlHeadlessRig.frameManager().getRenderPassGeneration();
    }

    private void assertPixels(int left, int right) {
        assertArrayEquals(new int[] {left, right}, target.read());
    }

    enum Write { SUB_DATA_AFTER_A_SUBMIT, UNSYNCHRONIZED_MAP, DATA, SIZE_THEN_SUB_DATA, MAP_WHOLE, NAMED_DATA }

    @ParameterizedTest
    @EnumSource(Write.class)
    void aWriteKeepsThePass(Write write) {
        if (write == Write.SUB_DATA_AFTER_A_SUBMIT) {
            drawPixel(0);
            Buf.read(buffer, 0L, 12);
            final int written = buffer;
            // A pass that has not drawn from the buffer that is written.
            draw.array();
            buf.bound(ARRAY, GREEN, GREEN, GREEN);
            pointer(0L);
            GLSMVertexInput.glEnableVertexAttribArray(0);
            drawPixel(0);
            final long pass = pass();
            GLSMBuffers.glBindBuffer(ARRAY, written);
            pointer(0L);
            write(BLUE);
            drawPixel(1);
            assertEquals(pass, pass());
            assertPixels(GREEN, BLUE);
            return;
        }
        drawPixel(0);
        final long pass = pass();
        final int whole = GL31.GL_COPY_WRITE_BUFFER;
        GLSMBuffers.glBindBuffer(whole, buffer);
        switch (write) {
            case UNSYNCHRONIZED_MAP -> {
                GLSMBuffers.glMapBufferRange(ARRAY, 12L, 12L, WRITE | GL30.GL_MAP_UNSYNCHRONIZED_BIT).put(Buf.words(BLUE, BLUE, BLUE));
                GLSMBuffers.glUnmapBuffer(ARRAY);
                pointer(12L);
            }
            case DATA -> GLSMBuffers.glBufferData(whole, Buf.words(BLUE, BLUE, BLUE), GL15.GL_DYNAMIC_DRAW);
            case NAMED_DATA -> GLSMBuffers.glNamedBufferData(buffer, Buf.words(BLUE, BLUE, BLUE), GL15.GL_DYNAMIC_DRAW);
            case MAP_WHOLE -> {
                GLSMBuffers.glMapBufferRange(whole, 0L, 12L, GL30.GL_MAP_WRITE_BIT | GL30.GL_MAP_INVALIDATE_BUFFER_BIT).put(Buf.words(BLUE, BLUE, BLUE));
                GLSMBuffers.glUnmapBuffer(whole);
            }
            default -> {
                GLSMBuffers.glBufferData(whole, 12L, GL15.GL_DYNAMIC_DRAW);
                write(BLUE);
            }
        }
        drawPixel(1);
        assertEquals(pass, pass());
        assertPixels(GREEN, BLUE);
    }

    @Test
    void clientIndicesOfQuadsShareAPass() {
        write(BLUE);
        GLSMDraws.glDrawElements(GL11.GL_QUADS, Buf.words(0, 1, 2, 2).asIntBuffer());
        final long pass = pass();
        Tex.scissor(1, 0, 1, 1);
        GLSMDraws.glDrawElements(GL11.GL_QUADS, Buf.words(4, 5, 2, 2).asIntBuffer());
        assertEquals(pass, pass());
        assertEquals(Tex.hex(BLUE), Tex.hex(target.read()[0]));
    }

    @Test
    void aSwapSubmitsTheWritesItsDrawsRead() {
        backend().nextFrame();
        target.bind();
        write(BLUE);
        drawPixel(0);
        drawPixel(1);
        BackendManager.RENDER_BACKEND.handleSwapBuffers();
        assertPixels(BLUE, BLUE);
    }

    @Test
    void aFrameBegunTwiceKeepsTheDrawsOfItsFirstHalf() {
        BackendManager.RENDER_BACKEND.handleSwapBuffers();
        drawPixel(0);
        BackendManager.RENDER_BACKEND.onFrameBegin();
        write(BLUE);
        drawPixel(1);
        assertPixels(GREEN, BLUE);
    }

    @Test
    void releasingARenderThreadSubmitsTheWritesItsDrawsRead() throws Exception {
        GlsmSdlHeadlessRig.endFrame();
        TestThreads.run("release-thread", () -> {
            final RenderBackend backend = BackendManager.RENDER_BACKEND;
            backend.onFrameBegin();
            colored();
            backend.onFrameEnd();
            backend.onFrameBegin();
            target.bind();
            write(BLUE);
            drawPixel(0);
            drawPixel(1);
            GLSMPrograms.glUseProgram(0);
            GLSMVertexInput.glBindVertexArray(0);
            backend.onRenderThreadReleased(Thread.currentThread());
        });
        assertPixels(BLUE, BLUE);
    }

    @Test
    void aWriteIsNotOverwrittenByAMappedOneAfterASwap() {
        final int access = GL30.GL_MAP_WRITE_BIT | GL44.GL_MAP_PERSISTENT_BIT | GL44.GL_MAP_COHERENT_BIT;
        GLSMBuffers.glBindBuffer(ARRAY, buf.gen());
        GLSMBuffers.glBufferStorage(ARRAY, 12L, access | GL44.GL_DYNAMIC_STORAGE_BIT);
        pointer(0L);
        final var mapped = GLSMBuffers.glMapBufferRange(ARRAY, 0L, 12L, access);
        BackendManager.RENDER_BACKEND.handleSwapBuffers();
        mapped.put(Buf.words(GREEN, GREEN, GREEN));
        GLSMBuffers.glFlushMappedBufferRange(ARRAY, 0L, 12L);
        write(BLUE);
        target.bind();
        drawPixel(0);
        drawPixel(1);
        assertPixels(BLUE, BLUE);
    }

    @Test
    void aWriteOutsideOfAUniformBufferIsIgnored() {
        final int uniform = GL31.GL_UNIFORM_BUFFER;
        final byte[] pattern = Buf.pattern(256, 8);
        GLSMBuffers.glBindBuffer(uniform, buf.gen());
        GLSMBuffers.glBufferData(uniform, Buf.direct(pattern), GL15.GL_DYNAMIC_DRAW);
        for (long offset : new long[] {1024L, 224L, -8L}) {
            GLSMBuffers.glBufferSubData(uniform, offset, Buf.direct(Buf.pattern(64, 1)));
            GLSMBuffers.glClearBufferSubData(uniform, GL30.GL_R8, offset, 64L, GL11.GL_RED, GL11.GL_UNSIGNED_BYTE, null);
        }
        final var out = Buf.unwritten(256);
        GLSMBuffers.glGetBufferSubData(uniform, 0L, out);
        assertArrayEquals(pattern, Buf.bytes(out));
    }
}
