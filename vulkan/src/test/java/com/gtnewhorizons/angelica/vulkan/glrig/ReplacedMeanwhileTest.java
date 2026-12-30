package com.gtnewhorizons.angelica.vulkan.glrig;

import com.gtnewhorizons.angelica.glsm.GLSMBlend;
import com.gtnewhorizons.angelica.glsm.GLSMDraws;
import com.gtnewhorizons.angelica.glsm.GLSMEnable;
import com.gtnewhorizons.angelica.glsm.GLSMFramebuffer;
import com.gtnewhorizons.angelica.glsm.GLSMPrograms;
import com.gtnewhorizons.angelica.glsm.GLSMRasterizer;
import com.gtnewhorizons.angelica.glsm.GLSMTextures;
import com.gtnewhorizons.angelica.glsm.GlTestSupport;
import com.gtnewhorizons.angelica.glsm.suite.Buf;
import com.gtnewhorizons.angelica.glsm.suite.GlSuite;
import com.gtnewhorizons.angelica.glsm.suite.Tex;
import com.gtnewhorizons.angelica.glsm.testutil.Reflect;
import com.gtnewhorizons.angelica.glsm.testutil.TestThreads;
import com.gtnewhorizons.angelica.vulkan.device.DeviceFeature;
import com.gtnewhorizons.angelica.vulkan.gl.GlRigAccess;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL30;
import org.lwjgl.opengl.GL43;

import java.lang.management.ManagementFactory;
import java.lang.management.ThreadMXBean;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;
import java.util.stream.Stream;

import static com.gtnewhorizons.angelica.glsm.suite.Draw.COVER_VS;
import static com.gtnewhorizons.angelica.glsm.suite.Tex.BLUE;
import static com.gtnewhorizons.angelica.glsm.suite.Tex.C0;
import static com.gtnewhorizons.angelica.glsm.suite.Tex.GREEN;
import static com.gtnewhorizons.angelica.glsm.suite.Tex.RED;
import static com.gtnewhorizons.angelica.glsm.suite.Tex.WHITE;
import static com.gtnewhorizons.angelica.glsm.suite.Tex.box;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.params.provider.Arguments.arguments;

@VkGlRig
class ReplacedMeanwhileTest extends GlSuite {

    private static final int FBO = GL30.GL_FRAMEBUFFER;
    private static final int TEX_2D = GL11.GL_TEXTURE_2D;
    private static final int COLOR = GL11.GL_COLOR_BUFFER_BIT;
    private static final int OLD = 8;
    private static final int NEW = 2 * OLD;
    private static final String RED_FS = "out vec4 color;\nvoid main() { color = vec4(1.0, 0.0, 0.0, 1.0); }\n";
    private static final String SAMPLE_FS = "uniform sampler2D t;\nout vec4 color;\nvoid main() { color = texelFetch(t, ivec2(0), 0); }\n";

    private int replaced;
    private int other;
    private int intoReplaced;
    private int intoOther;
    private int program;

    @BeforeEach
    void setUp() {
        other = solid(NEW, RED);
        replaced = solid(OLD, WHITE);
        program = programs.link(COVER_VS, RED_FS);
        intoOther = tex.fbo(FBO, C0, other);
        intoReplaced = tex.fbo(FBO, C0, replaced);
        Tex.assertComplete();
        GLSMRasterizer.glViewport(0, 0, OLD, OLD);
        GLSMBlend.glClearColor(1f, 0f, 0f, 1f);
    }

    private int solid(int size, int color) {
        return tex.filled(GL11.GL_RGBA8, size, size, texels(size, color));
    }

    private static int[] texels(int size, int color) {
        return Tex.texels(size, size, (_, _) -> color);
    }

    private void draw() {
        draw.cover(program);
    }

    private static void blit(int from, int to) {
        GLSMFramebuffer.glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER, from);
        GLSMFramebuffer.glBindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER, to);
        GLSMFramebuffer.glBlitFramebuffer(0, 0, OLD, OLD, 0, 0, OLD, OLD, COLOR, GL11.GL_NEAREST);
    }

    private static void upload(int texture) {
        GLSMTextures.glBindTexture(TEX_2D, texture);
        GLSMTextures.glTexSubImage2D(TEX_2D, 0, 0, 0, OLD, OLD, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, Buf.words(texels(OLD, RED)));
    }

    private static Arguments writes(String name, int size, int color, Consumer<ReplacedMeanwhileTest> operation) {
        return arguments(name, true, box(0, 0, size, size, color, (_, _) -> BLUE), operation);
    }

    private static Arguments reads(String name, Consumer<ReplacedMeanwhileTest> operation) {
        return arguments(name, false, box(0, 0, OLD, OLD, BLUE, (_, _) -> RED), operation);
    }

    static Stream<Arguments> operations() {
        return Stream.of(
            writes("draw", OLD, RED, ReplacedMeanwhileTest::draw),
            writes("logic op", OLD, RED | BLUE, t -> {
                GLSMEnable.glEnable(GL11.GL_COLOR_LOGIC_OP);
                GLSMBlend.glLogicOp(GL11.GL_OR);
                t.draw();
            }),
            writes("draw into a new framebuffer, which makes a view", OLD, RED, t -> {
                t.tex.fbo(FBO, C0, t.replaced);
                t.draw();
            }),
            writes("clear", NEW, RED, _ -> GLSMFramebuffer.glClear(COLOR)),
            writes("clear of a part", OLD, RED, _ -> {
                Tex.scissor(0, 0, OLD, OLD);
                GLSMFramebuffer.glClear(COLOR);
            }),
            writes("masked clear", NEW, RED | BLUE, _ -> {
                GLSMBlend.glColorMask(true, false, false, false);
                GLSMFramebuffer.glClear(COLOR);
            }),
            writes("blit target", OLD, RED, t -> blit(t.intoOther, t.intoReplaced)),
            writes("upload", OLD, RED, t -> upload(t.replaced)),
            reads("blit source", t -> blit(t.intoReplaced, t.intoOther)),
            reads("source of a blit that is drawn", t -> {
                t.other = t.tex.filled(GL11.GL_RGB8, NEW, NEW, texels(NEW, RED));
                blit(t.intoReplaced, t.tex.fbo(FBO, C0, t.other));
            }),
            reads("sampled by a draw", t -> {
                t.program = t.programs.link(COVER_VS, SAMPLE_FS);
                GLSMTextures.glBindTexture(TEX_2D, t.replaced);
                GLSMFramebuffer.glBindFramebuffer(FBO, t.intoOther);
                t.draw();
            }));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("operations")
    void anOperationTakesTheNewImage(String name, boolean writes, Tex.Texel expected, Consumer<ReplacedMeanwhileTest> operation) throws InterruptedException {
        draw();
        whileItWaitsFor(GlRigAccess.image(GlRig.session(), replaced), () -> {
            GLSMTextures.glBindTexture(TEX_2D, replaced);
            Tex.image(TEX_2D, 0, GL11.GL_RGBA8, NEW, NEW, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, texels(NEW, BLUE));
        }, () -> operation.accept(this));
        Tex.assertTexels(NEW, expected, Tex.rgbaOf(writes ? replaced : other, 0, NEW, NEW), name);
    }

    @ParameterizedTest(name = "into 0x{0}")
    @ValueSource(ints = {GL30.GL_RGBA8I, GL30.GL_RGBA8UI})
    void aMaskedClearOfIntegersTakesTheNewImage(int internalFormat) throws InterruptedException {
        final int integers = tex.texture(internalFormat, OLD, OLD, GL30.GL_RGBA_INTEGER, GL11.GL_UNSIGNED_BYTE, texels(OLD, 0));
        tex.fbo(FBO, C0, integers);
        GLSMBlend.glColorMask(true, false, false, false);
        GLSMBlend.glClearColor(Float.intBitsToFloat(9), 0f, 0f, 0f);
        GLSMFramebuffer.glClear(COLOR);
        whileItWaitsFor(GlRigAccess.image(GlRig.session(), integers), () -> {
            GLSMTextures.glBindTexture(TEX_2D, integers);
            Tex.image(TEX_2D, 0, internalFormat, NEW, NEW, GL30.GL_RGBA_INTEGER, GL11.GL_UNSIGNED_BYTE, texels(NEW, 0x04030201));
        }, () -> GLSMFramebuffer.glClear(COLOR));
        Tex.assertAll(0x04030209, Buf.ints(Tex.level(TEX_2D, integers, 0, GL30.GL_RGBA_INTEGER, GL11.GL_UNSIGNED_BYTE, NEW * NEW * Integer.BYTES)), "cleared");
    }

    @ParameterizedTest(name = "logic op: {0}")
    @ValueSource(booleans = {false, true})
    void aDrawTakesTheNewShadersOfItsProgram(boolean logicOp) throws InterruptedException {
        if (logicOp) {
            GLSMEnable.glEnable(GL11.GL_COLOR_LOGIC_OP);
            GLSMBlend.glLogicOp(GL11.GL_AND);
        }
        final int[] shaders = {GlTestSupport.compile(GL20.GL_VERTEX_SHADER, "#version 460 core\n" + COVER_VS), GlTestSupport.compile(GL20.GL_FRAGMENT_SHADER, "#version 460 core\n" + RED_FS),
            GlTestSupport.compile(GL20.GL_FRAGMENT_SHADER, "#version 460 core\n" + RED_FS.replace("1.0, 0.0, 0.0", "0.0, 1.0, 0.0"))};
        program = programs.own(GlTestSupport.linkKeeping(shaders[0], shaders[1]));
        GLSMPrograms.glUseProgram(program);
        Faults.awaitBuilds();
        final Object linked = Reflect.invoke(Reflect.get(GlRig.session(), "programs"), "get", new Class<?>[] {int.class}, program);
        final boolean lowered = logicOp && !GlRig.device().caps().has(DeviceFeature.LOGIC_OP);
        final Object monitor = lowered ? Reflect.get(Reflect.get(linked, "executable"), "pipelineStages") : Reflect.get(Reflect.get(GlRig.session(), "pipelines"), "table");
        whileItWaitsFor(monitor, () -> {
            GLSMPrograms.glDetachShader(program, shaders[1]);
            GLSMPrograms.glAttachShader(program, shaders[2]);
            GLSMPrograms.glLinkProgram(program);
        }, this::draw);
        for (int shader : shaders) {
            GLSMPrograms.glDeleteShader(shader);
        }
        Tex.assertAll(GREEN, Tex.rgbaOf(replaced, 0, OLD, OLD), "drawn");
    }

    @Test
    void aDispatchTakesTheNewShaderOfItsProgram() throws InterruptedException {
        final String source = "#version 460 core\nlayout(local_size_x = 1) in;\nlayout(std430, binding = 0) buffer Out { uint sum; };\nvoid main() { sum = %du; }\n";
        final int[] shaders = {GlTestSupport.compile(GL43.GL_COMPUTE_SHADER, source.formatted(1)), GlTestSupport.compile(GL43.GL_COMPUTE_SHADER, source.formatted(2))};
        final int out = buf.boundAt(GL43.GL_SHADER_STORAGE_BUFFER, 0, 0);
        program = programs.own(GlTestSupport.linkKeeping(shaders[0]));
        GLSMPrograms.glUseProgram(program);
        Faults.awaitBuilds();
        whileItWaitsFor(Reflect.get(Reflect.get(GlRig.session(), "pipelines"), "table"), () -> {
            GLSMPrograms.glDetachShader(program, shaders[0]);
            GLSMPrograms.glAttachShader(program, shaders[1]);
            GLSMPrograms.glLinkProgram(program);
        }, () -> GLSMPrograms.glDispatchCompute(1, 1, 1));
        for (int shader : shaders) {
            GLSMPrograms.glDeleteShader(shader);
        }
        assertEquals(2, Buf.ints(out, 1)[0]);
    }

    private static void whileItWaitsFor(Object monitor, TestThreads.Body replace, Runnable operation) throws InterruptedException {
        GLSMDraws.glFinish();
        final ThreadMXBean threads = ManagementFactory.getThreadMXBean();
        final long operating = Thread.currentThread().threadId();
        final CountDownLatch held = new CountDownLatch(1);
        final AtomicBoolean ended = new AtomicBoolean();
        final Worker worker = Worker.withContext("replaces", () -> {
            synchronized (monitor) {
                held.countDown();
                while (threads.getThreadInfo(operating).getLockOwnerId() != Thread.currentThread().threadId()) {
                    assertFalse(ended.get(), "the operation never waited for the monitor");
                }
                replace.run();
                GLSMDraws.glFlush();
            }
        });
        try {
            ContextRig.await(held, "the other thread");
            operation.run();
        } finally {
            ended.set(true);
            worker.join();
        }
    }
}
