package com.gtnewhorizons.angelica.vulkan.glrig;

import com.gtnewhorizons.angelica.glsm.GLSMBlend;
import com.gtnewhorizons.angelica.glsm.GLSMBuffers;
import com.gtnewhorizons.angelica.glsm.GLSMCurrentAttribs;
import com.gtnewhorizons.angelica.glsm.GLSMDraws;
import com.gtnewhorizons.angelica.glsm.GLSMFramebuffer;
import com.gtnewhorizons.angelica.glsm.GLSMPrograms;
import com.gtnewhorizons.angelica.glsm.GLSMQueries;
import com.gtnewhorizons.angelica.glsm.GLSMTextures;
import com.gtnewhorizons.angelica.glsm.GLSMVertexInput;
import com.gtnewhorizons.angelica.glsm.suite.Buf;
import com.gtnewhorizons.angelica.glsm.suite.Draw;
import com.gtnewhorizons.angelica.glsm.suite.GlState;
import com.gtnewhorizons.angelica.glsm.suite.GlSuite;
import com.gtnewhorizons.angelica.glsm.suite.Programs;
import com.gtnewhorizons.angelica.glsm.suite.Tex;
import com.gtnewhorizons.angelica.glsm.testutil.Reflect;
import com.gtnewhorizons.angelica.vulkan.device.VulkanException;
import com.gtnewhorizons.angelica.vulkan.frame.FakeDriver;
import com.gtnewhorizons.angelica.vulkan.gl.GlRigAccess;
import com.gtnewhorizons.angelica.vulkan.window.LogLines;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import it.unimi.dsi.fastutil.longs.LongSet;
import org.apache.logging.log4j.Level;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.lwjgl.opengl.Drawable;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL30;
import org.lwjgl.opengl.GL31;
import org.lwjgl.opengl.GL43;
import org.lwjgl.vulkan.VK10;
import org.lwjgl.vulkan.VK13;

import java.util.List;
import java.util.Map;
import java.util.function.IntConsumer;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

@VkGlRig
class WorkLeftOutTest extends GlSuite {

    private static final int SSBO = GL43.GL_SHADER_STORAGE_BUFFER;
    private static final int CELLS = 8;
    private static final String GROUP = "layout(local_size_x = 1) in;\n";

    enum Work { DRAW, DISPATCH, CLEAR }

    private Draw.Target target;
    private int stored;
    private int program;

    @BeforeEach
    void setUp() {
        stored = buf.boundAt(SSBO, 0, new int[CELLS]);
    }

    private void target(int internalFormat) {
        target = draw.target(internalFormat, CELLS, 1);
        Tex.clear(0);
    }

    private IntConsumer work(Work kind, String declarations, String one) {
        return switch (kind) {
            case DRAW -> {
                final int drawn = program = programs.link(Draw.COVER_VS, declarations + "out vec4 color;\nvoid main() { color = vec4(" + one + "); }\n");
                yield cell -> {
                    Tex.scissor(cell, 0, 1, 1);
                    draw.cover(drawn);
                };
            }
            case DISPATCH -> {
                final int run = program = programs.compute(GROUP + declarations + "layout(std430, binding = 0) buffer Out { uint cells[]; };\nuniform int cell;\nvoid main() { cells[cell] = uint(" + one + "); }\n");
                yield cell -> {
                    GLSMPrograms.glUseProgram(run);
                    GLSMPrograms.glUniform1i(Programs.location(run, "cell"), cell);
                    GLSMPrograms.glDispatchCompute(1, 1, 1);
                };
            }
            case CLEAR -> cell -> {
                Tex.scissor(cell, 0, 1, 1);
                GLSMBlend.glColorMask(true, false, false, false);
                Tex.clear(Tex.WHITE);
                GLSMBlend.glColorMask(true, true, true, true);
            };
        };
    }

    private IntConsumer work(Work kind) {
        return work(kind, "", "1");
    }

    private void assertDone(Work kind, int... cells) {
        final int[] out = kind == Work.DISPATCH ? Buf.ints(stored, CELLS) : target.read();
        assertArrayEquals(cells, IntStream.range(0, CELLS).filter(cell -> (out[cell] & 0xFF) != 0).toArray());
    }

    @ParameterizedTest(name = "{0}, for lack of memory: {1}")
    @CsvSource({"DRAW, false", "DRAW, true", "DISPATCH, false", "DISPATCH, true", "CLEAR, false", "CLEAR, true"})
    void whatHasNoPipelineIsLeftOut(Work kind, boolean memory) throws InterruptedException {
        target(memory ? GL11.GL_RGB10_A2 : GL11.GL_RGBA16);
        IntConsumer work = kind == Work.DISPATCH ? null : work(kind);
        try (Faults failing = Faults.failedBuilds(new FakeDriver(), memory ? VK10.VK_ERROR_OUT_OF_DEVICE_MEMORY : VK13.VK_ERROR_UNKNOWN)) {
            if (kind == Work.DISPATCH) work = work(kind);
            Faults.awaitBuilds();
            for (int i = 0; i < 2; i++) {
                work.accept(i);
                assertEquals(memory ? GL11.GL_OUT_OF_MEMORY : GL11.GL_NO_ERROR, GlState.takeError(), "error " + i);
            }
        }
        final List<String> logged = Failures.drain();
        assertEquals(1, logged.size(), logged::toString);
        work.accept(2);
        if (kind == Work.CLEAR) {
            assertDone(kind, memory ? new int[] {2} : new int[0]);
            return;
        }
        assertTrue(logged.getFirst().contains(" of program " + program + " "), logged::toString);
        GLSMPrograms.glLinkProgram(program);
        work.accept(3);
        work(kind).accept(4);
        assertDone(kind, memory ? new int[] {2, 3, 4} : new int[] {3, 4});
    }

    @ParameterizedTest(name = "{0}, texel views: {1}")
    @CsvSource({"DRAW, false", "DRAW, true", "DISPATCH, false", "DISPATCH, true", "CLEAR, false"})
    void whatHasNoMemoryForItsDescriptorsIsLeftOut(Work kind, boolean texelViews) {
        target(GL11.GL_RGBA8);
        final int ones = buf.filled(Buf.words(1));
        GLSMTextures.glBindTexture(GL31.GL_TEXTURE_BUFFER, tex.gen());
        GLSMTextures.glTexBuffer(GL31.GL_TEXTURE_BUFFER, GL30.GL_R32UI, ones);
        final IntConsumer work = texelViews ? work(kind, "uniform usamplerBuffer texels;\n", "texelFetch(texels, 0).r") : work(kind, "uniform float zero;\n", "1.0 + zero");
        GLSMDraws.glFinish();
        try (Faults none = texelViews ? Faults.noTexelViews(ones) : Faults.noDescriptorMemory()) {
            for (int i = 0; i < 2; i++) {
                work.accept(i);
                assertEquals(GL11.GL_OUT_OF_MEMORY, GlState.takeError(), "error " + i);
                assertTrue(none.asked() > i);
            }
        }
        work.accept(2);
        assertDone(kind, 2);
    }

    @Test
    void lackOfMemoryIsLoggedOnce() {
        target(GL11.GL_RGBA8);
        final IntConsumer work = work(Work.DRAW, "uniform float zero;\n", "1.0 + zero");
        GLSMDraws.glFinish();
        GlRigAccess.forgetOutOfMemory();
        final List<String> logged = LogLines.of(Level.WARN, () -> {
            try (Faults none = Faults.noDescriptorMemory()) {
                for (int i = 0; i < 2; i++) {
                    work.accept(i);
                }
            }
        });
        assertEquals(GL11.GL_OUT_OF_MEMORY, GlState.takeError());
        assertEquals(1, logged.size(), logged::toString);
        assertTrue(logged.getFirst().contains("Descriptor"), logged::toString);
    }

    @Test
    void whatHasNoMemoryForItsViewsIsLeftOut() {
        final int texture = tex.target(GL11.GL_RGBA8, CELLS, 1);
        final int white = programs.color(Tex.WHITE);
        try (Faults none = Faults.noViews(new LongOpenHashSet())) {
            tex.fbo(GL30.GL_FRAMEBUFFER, Tex.C0, texture);
            assertEquals(GL30.GL_FRAMEBUFFER_UNSUPPORTED, GLSMFramebuffer.glCheckFramebufferStatus(GL30.GL_FRAMEBUFFER));
            assertEquals(GL11.GL_OUT_OF_MEMORY, GlState.takeError());
            GLSMPrograms.glUseProgram(white);
            GlState.assertError(GL11.GL_OUT_OF_MEMORY, draw::fill, "draw");
            GlState.assertError(GL11.GL_OUT_OF_MEMORY, () -> Tex.clear(Tex.WHITE), "clear");
            GlState.assertError(GL11.GL_OUT_OF_MEMORY, () -> GLSMFramebuffer.glBlitFramebuffer(0, 0, 1, 1, 1, 0, 2, 1, GL11.GL_COLOR_BUFFER_BIT, GL11.GL_NEAREST), "blit");
        }
        Tex.assertComplete();
        draw.fill();
        Tex.assertAll(Tex.WHITE, Tex.readRgba(0, 0, CELLS, 1), "drawn");
    }

    @ParameterizedTest(name = "array without storage: {0}")
    @ValueSource(booleans = {false, true})
    void aDrawWithoutMemoryForItsAttributesIsLeftOut(boolean array) {
        target(GL11.GL_RGBA8);
        final int drawn = programs.link("in vec4 value;\nout vec4 passed;\n" + Draw.COVER_VS.replace("{ ", "{ passed = value; "), "in vec4 passed;\nout vec4 color;\nvoid main() { color = vec4(passed.rgb, 1.0); }\n");
        final int location = GLSMPrograms.glGetAttribLocation(drawn, "value");
        draw.array();
        if (array) {
            GLSMBuffers.glBindBuffer(GL15.GL_ARRAY_BUFFER, buf.gen());
            GLSMVertexInput.glVertexAttribPointer(location, 4, GL11.GL_FLOAT, false, 0, 0L);
            GLSMVertexInput.glEnableVertexAttribArray(location);
        } else {
            GLSMCurrentAttribs.glVertexAttrib4f(location, 1f, 0f, 0f, 1f);
        }
        GLSMPrograms.glUseProgram(drawn);
        final IntConsumer work = cell -> {
            Tex.scissor(cell, 0, 1, 1);
            GLSMDraws.glDrawArrays(GL11.GL_TRIANGLES, 0, 3);
        };
        GLSMDraws.glFinish();
        try (Faults broken = Faults.noUniformMemory(VK13.VK_ERROR_UNKNOWN)) {
            assertThrows(VulkanException.class, () -> work.accept(0));
        }
        try (Faults none = Faults.noUniformMemory(VK10.VK_ERROR_OUT_OF_DEVICE_MEMORY)) {
            for (int i = 0; i < 2; i++) {
                final int cell = i;
                GlState.assertError(GL11.GL_OUT_OF_MEMORY, () -> work.accept(cell), "draw " + i);
            }
        }
        work.accept(2);
        assertArrayEquals(new int[] {0, 0, array ? Tex.rgba(0, 0, 0, 255) : Tex.RED, 0, 0, 0, 0, 0}, target.read());
    }

    @Test
    void framebuffer0IsFreedWhenItHasNoViews() throws InterruptedException {
        final Drawable drawable = ContextRig.shared("no views");
        Worker.run("no views", () -> Worker.current(drawable, () -> {
            final LongSet images = new LongOpenHashSet();
            try (Faults none = Faults.noViews(images)) {
                for (int i = 0; i < 2; i++) {
                    GlState.assertError(GL11.GL_OUT_OF_MEMORY, () -> Tex.clear(Tex.RED), "clear " + i);
                    assertEquals(0, images.size(), "images left by clear " + i);
                }
            }
            Tex.clear(Tex.RED);
            ContextRig.assertFramebuffer0(Tex.RED, "cleared");
        }));
    }

    @Test
    void anEvictedPipelineIsBuiltAgain() throws InterruptedException {
        final IntConsumer work = work(Work.DISPATCH);
        work.accept(0);
        Faults.awaitBuilds();
        final Object compute = Reflect.get(GlRig.session().recorder(), "compute");
        final Object pipeline = Reflect.get(compute, "last");
        final Object table = Reflect.get(Reflect.get(GlRig.session(), "pipelines"), "table");
        synchronized (table) {
            assertSame(pipeline, Reflect.<Map<Object, Object>>get(table, "entries").remove(Reflect.get(pipeline, "key")));
        }
        Reflect.set(pipeline, "evicted", true);
        work.accept(1);
        assertFalse(Reflect.<Boolean>get(Reflect.get(compute, "last"), "evicted"));
        assertDone(Work.DISPATCH, 0, 1);
    }

    @ParameterizedTest(name = "{0}")
    @EnumSource
    void aRealFailureIsReportedAfterOutOfMemory(Work kind) throws InterruptedException {
        target(GL30.GL_RG16F);
        final FakeDriver fake = new FakeDriver();
        IntConsumer work = kind == Work.DISPATCH ? null : work(kind);
        try (Faults failing = Faults.failedBuilds(fake, VK10.VK_ERROR_OUT_OF_DEVICE_MEMORY)) {
            if (kind == Work.DISPATCH) work = work(kind);
            Faults.awaitBuilds();
            for (int i = 0; i < 2; i++) {
                work.accept(i);
            }
            assertEquals(GL11.GL_OUT_OF_MEMORY, GLSMQueries.glGetError());
            fake.fail(kind == Work.DISPATCH ? "CreateComputePipelines" : "CreateGraphicsPipelines", VK13.VK_ERROR_UNKNOWN);
            for (int i = 0; i < 2; i++) {
                work.accept(i);
            }
        }
        final List<String> logged = Failures.drain();
        assertEquals(2, logged.size(), logged::toString);
        assertTrue(logged.get(0).contains("OUT_OF_DEVICE_MEMORY") && logged.get(1).contains("ERROR_UNKNOWN"), logged::toString);
        assertDone(kind);
    }

    @ParameterizedTest(name = "{0}")
    @EnumSource(names = {"DRAW", "DISPATCH"})
    void aStoreToAnImageUnitWithoutAnImageIsForgotten(Work kind) {
        target(GL11.GL_RGBA8);
        final IntConsumer work = work(kind, "layout(r32ui, binding = 1) uniform uimage2D img;\nuint once() { uint old = imageLoad(img, ivec2(0)).r; imageStore(img, ivec2(0), uvec4(1u)); return 1u - old; }\n", "once()");
        for (int i = 0; i < 3; i++) {
            work.accept(i);
            GLSMDraws.glFlush();
        }
        assertDone(kind, 0, 1, 2);
    }

    @Test
    void whatIsNotBoundReadsZero() {
        final int run = programs.compute("#version 460 core\n" + GROUP + """
            layout(std430, binding = 0) buffer Out { uint out_cells[]; };
            layout(std430, binding = 1) readonly buffer Source { uint data[4]; } source;
            layout(std430, binding = 2) buffer Written { uint data[4]; } written;
            layout(std140, binding = 3) uniform Block { uvec4 first; } block;
            layout(std430, binding = 99) readonly buffer Beyond { uint data[4]; } beyond;
            layout(rgba8, binding = 1) uniform image2D image;
            uniform sampler2D tex;
            void main() {
                out_cells[0] = source.data[1] + 1u;
                written.data[1] = 5u;
                out_cells[1] = block.first.x + beyond.data[1] + 1u;
                imageStore(image, ivec2(1), vec4(1.0));
                out_cells[2] = uint(imageLoad(image, ivec2(0)).x) + 1u;
                out_cells[3] = packUnorm4x8(texture(tex, vec2(0.5)));
            }
            """);
        for (int i = 0; i < 2; i++) {
            Programs.dispatch(run, 1, 1, 1);
        }
        assertArrayEquals(new int[] {1, 1, 1, 0xFF000000}, Buf.ints(stored, 4), "nothing bound");
        for (int point = 1; point < 4; point++) {
            GLSMBuffers.glBindBufferBase(point == 3 ? GL31.GL_UNIFORM_BUFFER : SSBO, point, buf.gen());
        }
        Buf.write(stored, 0L, Buf.words(0, 0, 0, 0));
        Programs.dispatch(run, 1, 1, 1);
        assertArrayEquals(new int[] {1, 1, 1, 0xFF000000}, Buf.ints(stored, 4), "buffers without storage");
    }
}
