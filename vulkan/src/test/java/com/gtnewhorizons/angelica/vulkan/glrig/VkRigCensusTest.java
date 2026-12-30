package com.gtnewhorizons.angelica.vulkan.glrig;

import com.gtnewhorizons.angelica.glsm.GLSMBlend;
import com.gtnewhorizons.angelica.glsm.GLSMBuffers;
import com.gtnewhorizons.angelica.glsm.GLSMDraws;
import com.gtnewhorizons.angelica.glsm.GLSMEnable;
import com.gtnewhorizons.angelica.glsm.GLSMFramebuffer;
import com.gtnewhorizons.angelica.glsm.GLSMPrograms;
import com.gtnewhorizons.angelica.glsm.GLSMQueries;
import com.gtnewhorizons.angelica.glsm.GLSMTextures;
import com.gtnewhorizons.angelica.glsm.GLSMVertexInput;
import com.gtnewhorizons.angelica.glsm.suite.GlSuite;
import com.gtnewhorizons.angelica.glsm.suite.Programs;
import com.gtnewhorizons.angelica.glsm.suite.Queries;
import com.gtnewhorizons.angelica.glsm.suite.Tex;
import com.gtnewhorizons.angelica.glsm.testutil.Reflect;
import com.gtnewhorizons.angelica.vulkan.gl.GlRigAccess;
import com.gtnewhorizons.angelica.vulkan.gl.NameTable;
import com.gtnewhorizons.angelica.vulkan.memory.Allocations;
import com.gtnewhorizons.angelica.vulkan.memory.MemoryClass;
import com.gtnewhorizons.angelica.vulkan.memory.StreamingRing;
import com.gtnewhorizons.angelica.vulkan.rig.LiveAllocations;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL30;
import org.lwjgl.opengl.GL31;

import java.util.Arrays;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.function.Function;
import java.util.stream.Stream;

import static com.gtnewhorizons.angelica.glsm.suite.Draw.COVER_VS;
import static com.gtnewhorizons.angelica.glsm.suite.Draw.POSITION_VS;
import static com.gtnewhorizons.angelica.glsm.suite.Tex.C0;
import static com.gtnewhorizons.angelica.glsm.suite.Tex.FIRST;
import static com.gtnewhorizons.angelica.glsm.suite.Tex.TEXTURE_SIZE;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.params.provider.Arguments.arguments;

@VkGlRig
class VkRigCensusTest extends GlSuite {

    private static final int FBO = GL30.GL_FRAMEBUFFER;
    private static final int T2D = GL11.GL_TEXTURE_2D;
    private static final int ARRAY = GL15.GL_ARRAY_BUFFER;

    private static final int RING_CHUNKS = 4;

    private static final int UNIFORM_STEP = 256;
    private static final int DRAWS = 64;
    private static final float[] TRIANGLE = {-1, -1, 3, -1, -1, 3};
    private static final String SAMPLE_FS = "uniform sampler2D u_tex;\nuniform vec4 u_tint;\nout vec4 color;\nvoid main() { color = texture(u_tex, vec2(0.5)) * u_tint; }\n";
    private static final String TINT_FS = "layout(std140) uniform Tint { vec4 tint; };\nout vec4 color;\nvoid main() { color = tint; }\n";
    private static final String WHITE_FS = "out vec4 color;\nvoid main() { color = vec4(1.0); }\n";

    private static long ringBytes() {
        final Allocations allocations = Reflect.get(GlRig.session(), "allocations");
        return allocations.bytes(MemoryClass.STAGING) + allocations.bytes(MemoryClass.UNIFORMS);
    }

    private static long live() {
        return LiveAllocations.count(GlRig.device()) - ringBytes() / StreamingRing.CHUNK_BYTES;
    }

    private void loadImages() {
        final int color = tex.colors(GL11.GL_RGBA8);
        final int alpha = tex.texture(GL11.GL_ALPHA, TEXTURE_SIZE, TEXTURE_SIZE, GL11.GL_ALPHA, GL11.GL_UNSIGNED_BYTE);
        final int buffers = tex.fbo(FBO);
        GLSMFramebuffer.glFramebufferRenderbuffer(FBO, C0, GL30.GL_RENDERBUFFER, tex.renderbuffer(GL11.GL_RGBA8, TEXTURE_SIZE, TEXTURE_SIZE, 0));
        GLSMFramebuffer.glFramebufferRenderbuffer(FBO, GL30.GL_DEPTH_STENCIL_ATTACHMENT, GL30.GL_RENDERBUFFER, tex.renderbuffer(GL30.GL_DEPTH24_STENCIL8, TEXTURE_SIZE, TEXTURE_SIZE, 0));
        GLSMBlend.glColorMask(true, false, true, true);
        Tex.clear(FIRST);
        GLSMBlend.glColorMask(true, true, true, true);
        final int single = tex.fbo(FBO, C0, color);
        GLSMFramebuffer.glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER, buffers);
        GLSMFramebuffer.glBlitFramebuffer(0, 0, TEXTURE_SIZE, TEXTURE_SIZE, 0, 0, TEXTURE_SIZE, TEXTURE_SIZE, GL11.GL_COLOR_BUFFER_BIT, GL11.GL_NEAREST);
        GLSMFramebuffer.glBindFramebuffer(FBO, single);
        Tex.attach(FBO, C0 + 1, alpha);
        GLSMFramebuffer.glCheckFramebufferStatus(FBO);
        Tex.attach(FBO, C0 + 1, 0);
        GLSMTextures.glBindTexture(T2D, color);
        GLSMTextures.glGenerateMipmap(T2D);
        Tex.readRgba(0, 0, TEXTURE_SIZE, TEXTURE_SIZE);
    }

    private void loadProgram() {
        draw.target();
        final int program = programs.link(COVER_VS, SAMPLE_FS);
        tex.colors(GL11.GL_RGBA8);
        GLSMPrograms.glUseProgram(program);
        Programs.uniform(program, "u_tint", FIRST);
        draw.cover(program);
    }

    private void loadContext() throws InterruptedException {
        final int program = programs.link(POSITION_VS, WHITE_FS);
        final int buffer = GLSMBuffers.glGenBuffers();
        Worker.withContext("ends", () -> {
            GLSMPrograms.glUseProgram(program);
            mesh(buffer);
        }).join();
        GLSMBuffers.glDeleteBuffers(buffer);
    }

    @ParameterizedTest(name = "{0}")
    @ValueSource(strings = {"images", "programs", "a context with a mesh"})
    void aReloadLeavesTheCensusAsItWas(String loaded) throws InterruptedException {
        Map<String, Long> before = null;
        for (int round = 0; round < 11; round++) {
            if (round == 3) before = caches();
            switch (loaded) {
                case "images" -> loadImages();
                case "programs" -> loadProgram();
                default -> loadContext();
            }
            GLSMDraws.glFinish();
            if (before != null) assertTrue(live() > before.get("images and buffers"), "what was loaded is not counted");
            deleteObjects();
            GlRigAccess.forgetSharedContexts(GlRig.session());
        }
        assertEquals(before, caches());
    }

    private static Arguments load(String name, Function<VkRigCensusTest, Runnable> frame) {
        return arguments(name, frame);
    }

    private Runnable covering(String fragment) {
        final int program = programs.link(COVER_VS, fragment);
        draw.array();
        GLSMPrograms.glUseProgram(program);
        return () -> GLSMDraws.glDrawArrays(GL11.GL_TRIANGLES, 0, 3);
    }

    private void vertices(int type) {
        GLSMPrograms.glUseProgram(programs.link(POSITION_VS, WHITE_FS));
        draw.array();
        GLSMBuffers.glBindBuffer(ARRAY, buf.gen());
        pointer(type);
    }

    private static void pointer(int type) {
        GLSMVertexInput.glVertexAttribPointer(0, 2, type, false, 0, 0L);
        GLSMVertexInput.glEnableVertexAttribArray(0);
    }

    private static int mesh(int buffer) {
        final int array = GLSMVertexInput.glGenVertexArrays();
        GLSMVertexInput.glBindVertexArray(array);
        GLSMBuffers.glBindBuffer(ARRAY, buffer);
        GLSMBuffers.glBufferData(ARRAY, TRIANGLE, GL15.GL_STATIC_DRAW);
        pointer(GL11.GL_FLOAT);
        GLSMDraws.glDrawArrays(GL11.GL_TRIANGLES, 0, 3);
        GLSMVertexInput.glBindVertexArray(0);
        return array;
    }

    private Runnable meshes(boolean arrayFirst) {
        GLSMPrograms.glUseProgram(programs.link(POSITION_VS, WHITE_FS));
        return () -> {
            final int buffer = GLSMBuffers.glGenBuffers();
            final int array = mesh(buffer);
            if (!arrayFirst) GLSMBuffers.glDeleteBuffers(buffer);
            GLSMVertexInput.glDeleteVertexArrays(array);
            if (arrayFirst) GLSMBuffers.glDeleteBuffers(buffer);
        };
    }

    static Stream<Arguments> loads() {
        return Stream.of(
            load("a texture defined anew", t -> {
                final Runnable cover = t.covering(SAMPLE_FS);
                t.tex.texture(T2D);
                return () -> {
                    for (int size : new int[] {TEXTURE_SIZE, 2 * TEXTURE_SIZE}) {
                        Tex.image(T2D, 0, GL11.GL_RGBA8, size, size, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, new int[size * size]);
                        cover.run();
                    }
                };
            }),
            load("a buffer orphaned", t -> {
                t.vertices(GL11.GL_FLOAT);
                return () -> {
                    for (int i = 0; i < 4; i++) {
                        GLSMBuffers.glBufferData(ARRAY, TRIANGLE, GL15.GL_STREAM_DRAW);
                        GLSMDraws.glDrawArrays(GL11.GL_TRIANGLES, 0, 3);
                    }
                };
            }),
            load("vertices that are converted", t -> {
                t.vertices(GL11.GL_DOUBLE);
                return () -> {
                    GLSMBuffers.glBufferData(ARRAY, new double[] {-1, -1, 3, -1, -1, 3}, GL15.GL_STREAM_DRAW);
                    GLSMDraws.glDrawArrays(GL11.GL_TRIANGLES, 0, 3);
                };
            }),
            load("a mesh made and deleted, the array first", t -> t.meshes(true)),
            load("a mesh made and deleted, the buffer first", t -> t.meshes(false)),
            load("a uniform offset for each draw", t -> {
                final Runnable cover = t.covering(TINT_FS);
                final int uniforms = t.buf.empty((long) DRAWS * UNIFORM_STEP);
                return () -> {
                    for (int i = 0; i < DRAWS; i++) {
                        GLSMBuffers.glBindBufferRange(GL31.GL_UNIFORM_BUFFER, 0, uniforms, (long) i * UNIFORM_STEP, 16L);
                        cover.run();
                    }
                };
            }),
            load("queries", t -> {
                final Runnable cover = t.covering(WHITE_FS);
                return () -> {
                    for (int i = 0; i < 4; i++) {
                        final int query = GLSMQueries.glGenQueries();
                        Queries.again(GL15.GL_SAMPLES_PASSED, query, cover);
                        Queries.result(query);
                        GLSMQueries.glDeleteQueries(query);
                    }
                };
            }),
            load("a program linked again", t -> {
                final Runnable cover = t.covering(WHITE_FS);
                final int program = GLSMQueries.glGetInteger(GL20.GL_CURRENT_PROGRAM);
                return () -> {
                    GLSMPrograms.glLinkProgram(program);
                    cover.run();
                };
            }),
            load("logic ops", t -> {
                final Runnable cover = t.covering(WHITE_FS);
                GLSMBlend.glLogicOp(GL11.GL_XOR);
                return () -> {
                    GLSMEnable.glEnable(GL11.GL_COLOR_LOGIC_OP);
                    for (int i = 0; i < 4; i++) {
                        cover.run();
                    }
                    GLSMEnable.glDisable(GL11.GL_COLOR_LOGIC_OP);
                };
            }),
            load("blits of an image onto itself", _ -> () -> GLSMFramebuffer.glBlitFramebuffer(0, 0, TEXTURE_SIZE, TEXTURE_SIZE, TEXTURE_SIZE, TEXTURE_SIZE, 0, 0, GL11.GL_COLOR_BUFFER_BIT, GL11.GL_NEAREST)),
            load("submits inside a frame", t -> {
                final Runnable cover = t.covering(WHITE_FS);
                return () -> {
                    for (int i = 0; i < 8; i++) {
                        cover.run();
                        GLSMDraws.glFlush();
                    }
                };
            }));
    }

    private static void run(Runnable frame, int frames) {
        for (int i = 0; i < frames; i++) {
            frame.run();
            GlRig.nextFrame();
        }
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("loads")
    void framesLeaveTheCensusAsItWas(String name, Function<VkRigCensusTest, Runnable> load) throws InterruptedException {
        draw.target(GL11.GL_RGBA8, TEXTURE_SIZE, TEXTURE_SIZE);
        final Runnable frame = load.apply(this);
        run(frame, 150);
        final Map<String, Long> before = cachesAndPools();
        run(frame, 200);
        assertEquals(before, cachesAndPools());
    }

    private static int size(Object owner, String field) {
        final Object held = Reflect.get(owner, field);
        if (held instanceof Map<?, ?> map) return map.size();
        if (held instanceof Collection<?> collection) return collection.size();
        final int[] objects = new int[1];
        ((NameTable<?>) held).forEach(_ -> objects[0]++);
        return objects[0];
    }

    private static Map<String, Long> caches() throws InterruptedException {
        Faults.awaitBuilds();
        GlRig.settle();
        for (int i = 0; i < 4; i++) {
            GLSMDraws.glFinish();
            GlRig.nextFrame();
        }
        GLSMDraws.glFinish();
        final Object session = GlRig.session();
        final Map<String, Long> counts = new LinkedHashMap<>();
        counts.put("pipelines", (long) size(Reflect.get(Reflect.get(session, "pipelines"), "table"), "entries"));
        final Object layouts = Reflect.get(session, "layouts");
        for (String kind : new String[] {"sets", "layouts", "undestroyed"}) {
            counts.put("layouts, " + kind, (long) size(layouts, kind));
        }
        counts.put("samplers", (long) size(Reflect.get(session, "samplerCache"), "samplers"));
        final Object objects = Reflect.get(Reflect.get(session, "programs"), "objects");
        counts.put("shaders", (long) size(objects, "shaders"));
        counts.put("programs", Arrays.stream(Reflect.<Object[]>get(objects, "programs")).filter(Objects::nonNull).count());
        counts.put("textures", (long) size(Reflect.get(session, "textures"), "names"));
        counts.put("buffers", (long) size(Reflect.get(session, "buffers"), "names"));
        final Allocations allocations = Reflect.get(session, "allocations");
        for (MemoryClass memory : new MemoryClass[] {MemoryClass.DEVICE, MemoryClass.HOST, MemoryClass.READBACK}) {
            counts.put("bytes of " + memory, allocations.bytes(memory));
        }
        counts.put("bytes of the rings beyond what frames in flight hold", Math.max(0L, ringBytes() - 2L * RING_CHUNKS * StreamingRing.CHUNK_BYTES));
        counts.put("images and buffers", live());
        return counts;
    }

    private static Map<String, Long> cachesAndPools() throws InterruptedException {
        final Map<String, Long> counts = caches();
        counts.put("query pools", Reflect.<Integer>get(Reflect.get(GlRig.session().recorder(), "queries"), "chunkCount").longValue());
        final Object[] commands = Reflect.get(Reflect.get(GlRig.session().recorder().recorder.commands(), "pools"), "pools");
        counts.put("command buffers", Arrays.stream(commands).mapToLong(pool -> size(pool, "buffers")).sum());
        counts.put("waiting for the GPU", Reflect.<Integer>get(Reflect.get(GlRig.session().recorders, "deferred"), "size").longValue());
        return counts;
    }
}
