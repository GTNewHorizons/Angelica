package com.gtnewhorizons.angelica.sdlgpu.glsm;

import com.gtnewhorizons.angelica.glsm.GLSMBlend;
import com.gtnewhorizons.angelica.glsm.GLSMBuffers;
import com.gtnewhorizons.angelica.glsm.GLSMCurrentAttribs;
import com.gtnewhorizons.angelica.glsm.GLSMDraws;
import com.gtnewhorizons.angelica.glsm.GLSMEnable;
import com.gtnewhorizons.angelica.glsm.GLSMFramebuffer;
import com.gtnewhorizons.angelica.glsm.GLSMPrograms;
import com.gtnewhorizons.angelica.glsm.GLSMRasterizer;
import com.gtnewhorizons.angelica.glsm.GLTypes;
import com.gtnewhorizons.angelica.glsm.GLSMQueries;
import com.gtnewhorizons.angelica.glsm.GLSMTextureLifetime;
import com.gtnewhorizons.angelica.glsm.GLSMTextures;
import com.gtnewhorizons.angelica.glsm.GLSMVertexInput;
import com.gtnewhorizons.angelica.glsm.GlTestSupport;
import com.gtnewhorizons.angelica.glsm.backend.BackendManager;
import com.gtnewhorizons.angelica.glsm.backend.RenderBackend;
import com.gtnewhorizons.angelica.glsm.backend.VertexWriteReplaySetup;
import com.gtnewhorizons.angelica.glsm.backend.ScreenCapture;
import com.gtnewhorizons.angelica.glsm.texture.TextureStaging;
import com.gtnewhorizons.angelica.glsm.testutil.Reflect;
import com.gtnewhorizons.angelica.sdlgpu.SdlTestRig;
import com.gtnewhorizons.angelica.sdlgpu.frame.FenceTracker;
import com.gtnewhorizons.angelica.sdlgpu.resource.FormatMap;
import com.gtnewhorizons.angelica.sdlgpu.resource.ReadbackShadows;
import com.gtnewhorizons.angelica.sdlgpu.resource.SdlReflect;
import com.gtnewhorizons.angelica.sdlgpu.resource.TransferThread;
import com.gtnewhorizons.angelica.sdlgpu.shader.ShaderManager;
import it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.longs.Long2LongOpenHashMap;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL13;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL21;
import org.lwjgl.opengl.GL30;
import org.lwjgl.opengl.GL31;
import org.lwjgl.opengl.GL32;
import org.lwjgl.opengl.GL42;
import org.lwjgl.opengl.GL40;
import org.lwjgl.opengl.GL43;
import org.lwjgl.opengl.GL44;
import org.lwjgl.opengl.GL46;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.IntBuffer;
import java.nio.ShortBuffer;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.Consumer;
import java.util.function.IntConsumer;
import java.util.function.IntSupplier;
import java.util.concurrent.locks.LockSupport;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

@Tag("glsm-sdl")
@ExtendWith(GlsmSdlFrameExtension.class)
class GlsmSdlReadbackTest {

    private static final int TEX_SIZE = 8;
    private static final int R = 0x12;
    private static final int G = 0x34;
    private static final int B = 0x56;
    private static final int A = 0xFF;

    private static final int SRC_W = 64;
    private static final int SRC_H = 32;
    private static final int CAPTURE_W = 16;
    private static final int CAPTURE_H = 8;
    private static final int COPY_BYTES = 64;
    private static final int RELEASE_DELAY_FRAMES = Reflect.getStatic(GLSMTextureLifetime.class, "RELEASE_DELAY_FRAMES");

    private record StreamReadCopy(int src, int dst, ByteBuffer data) {}

    private static final String PULLED_VERT = """
        #version 330 core
        uniform usamplerBuffer u_Records;
        flat out uint v_Word;
        void main() {
            int corner = gl_VertexID % 4;
            v_Word = texelFetch(u_Records, gl_VertexID / 4).r;
            gl_Position = vec4(corner == 1 || corner == 2 ? 1.0 : -1.0, corner >= 2 ? 1.0 : -1.0, 0.0, 1.0);
        }
        """;

    private static final String PULLED_FRAG = """
        #version 330 core
        flat in uint v_Word;
        out vec4 fragColor;
        void main() {
            fragColor = unpackUnorm4x8(v_Word);
        }
        """;

    private static final int RECORD_1 = 0xFF00FF00;

    private static final String COMPUTE_FETCH = """
        #version 430 core
        layout(local_size_x = 1) in;
        uniform usamplerBuffer u_Records;
        layout(std430, binding = 2) buffer Out { uint words[]; };
        void main() {
            words[0] = texelFetch(u_Records, 1).r;
        }
        """;

    private static final String REPLAY_TWIN = """
        #version 430 core
        layout(local_size_x = 1) in;
        uniform ivec4 _vg_draw;
        uniform int _vg_invocationBase;
        uniform usamplerBuffer u_Records;
        layout(rgba8, binding = 0) uniform writeonly image2D u_Out;
        void main() {
            if (_vg_draw.y + _vg_invocationBase >= 0) imageStore(u_Out, ivec2(0), unpackUnorm4x8(texelFetch(u_Records, 1).r));
        }
        """;

    private record Records(int unit, int program, int buffer, int texture, int vao, int ebo) {
        void delete() {
            GLSMPrograms.glUseProgram(0);
            GLSMVertexInput.glBindVertexArray(0);
            GLSMVertexInput.glDeleteVertexArrays(vao);
            GLSMBuffers.glDeleteBuffers(ebo);
            GLSMTextures.glActiveTexture(GL13.GL_TEXTURE0 + unit);
            GLSMTextures.glBindTexture(GL31.GL_TEXTURE_BUFFER, 0);
            GLSMTextures.glActiveTexture(GL13.GL_TEXTURE0);
            GLSMTextures.glDeleteTextures(texture);
            GLSMBuffers.glBindBuffer(GL31.GL_TEXTURE_BUFFER, 0);
            GLSMBuffers.glDeleteBuffers(buffer);
            GLSMPrograms.glDeleteProgram(program);
        }
    }

    private static Records bindRecords(int unit, int program) {
        final int buffer = GLSMBuffers.glGenBuffers();
        final int texture = GLSMTextures.glGenTextures();
        GLSMBuffers.glBindBuffer(GL31.GL_TEXTURE_BUFFER, buffer);
        GLSMBuffers.glBufferData(GL31.GL_TEXTURE_BUFFER, words(RECORD_1), GL15.GL_STATIC_DRAW);
        GLSMTextures.glActiveTexture(GL13.GL_TEXTURE0 + unit);
        GLSMTextures.glBindTexture(GL31.GL_TEXTURE_BUFFER, texture);
        GLSMTextures.glTexBuffer(GL31.GL_TEXTURE_BUFFER, GL30.GL_R32UI, buffer);
        GLSMTextures.glActiveTexture(GL13.GL_TEXTURE0);

        final int vao = GLSMVertexInput.glGenVertexArrays();
        final int ebo = GLSMBuffers.glGenBuffers();
        final ShortBuffer quad = BufferUtils.createShortBuffer(6).put(new short[] { 0, 1, 2, 2, 3, 0 }).flip();
        GLSMVertexInput.glBindVertexArray(vao);
        GLSMBuffers.glBindBuffer(GL15.GL_ELEMENT_ARRAY_BUFFER, ebo);
        GLSMBuffers.glBufferData(GL15.GL_ELEMENT_ARRAY_BUFFER, quad, GL15.GL_STATIC_DRAW);
        return new Records(unit, program, buffer, texture, vao, ebo);
    }

    private static void attach(Records records, int buffer) {
        GLSMTextures.glActiveTexture(GL13.GL_TEXTURE0 + records.unit());
        GLSMTextures.glTexBuffer(GL31.GL_TEXTURE_BUFFER, GL30.GL_R32UI, buffer);
        GLSMTextures.glActiveTexture(GL13.GL_TEXTURE0);
    }

    private static IntBuffer words(int record1) {
        return BufferUtils.createIntBuffer(2).put(0xFF0000FF).put(record1).flip();
    }

    private static void useRecords(int program, int unit) {
        GLSMPrograms.glUseProgram(program);
        GLSMPrograms.glUniform1i(GLSMPrograms.glGetUniformLocation(program, "u_Records"), unit);
    }

    private static void drawPulled(int program, int unit) {
        useRecords(program, unit);
        GLSMDraws.glDrawElementsBaseVertex(GL11.GL_TRIANGLES, 6, GL11.GL_UNSIGNED_SHORT, 0L, 4);
    }

    private static void drawFrom(Records records) {
        GLSMTextures.glActiveTexture(GL13.GL_TEXTURE0 + records.unit());
        GLSMTextures.glBindTexture(GL31.GL_TEXTURE_BUFFER, records.texture());
        GLSMTextures.glActiveTexture(GL13.GL_TEXTURE0);
        drawPulled(records.program(), records.unit());
    }

    private static int computeProgram(String source) {
        return GlTestSupport.link(GlTestSupport.compile(GL43.GL_COMPUTE_SHADER, source));
    }

    @Test
    void pulledDrawReadsTheBufferTextureBoundLastOnItsUnit() {
        GlsmSdlHeadlessRig.bindTarget();
        GlsmSdlHeadlessRig.clearTo(0.0f, 0.0f, 0.0f, 1.0f);
        final int program = GlTestSupport.program(PULLED_VERT, PULLED_FRAG);
        final Records a = bindRecords(5, program);
        final Records b = bindRecords(5, program);
        try {
            GLSMBuffers.glBufferSubData(GL31.GL_TEXTURE_BUFFER, 0, words(0xFFFF0000));
            drawFrom(a);
            drawFrom(b);

            GlsmSdlHeadlessRig.assertUniform(GlsmSdlHeadlessRig.readTarget(), GlsmSdlHeadlessRig.BLUE, "the second draw must read the texture bound after the first");
        } finally {
            a.delete();
            b.delete();
        }
    }

    @ParameterizedTest(name = "target={0}")
    @ValueSource(ints = { GL31.GL_TEXTURE_BUFFER, GL15.GL_ARRAY_BUFFER })
    void pulledDrawReadsTheStoreRespecifiedInsideItsPass(int target) {
        GlsmSdlHeadlessRig.bindTarget();
        GlsmSdlHeadlessRig.clearTo(0.0f, 0.0f, 0.0f, 1.0f);
        final Records records = bindRecords(5, GlTestSupport.program(PULLED_VERT, PULLED_FRAG));
        try {
            drawPulled(records.program(), records.unit());
            final long pass = GlsmSdlHeadlessRig.frameManager().getRenderPassGeneration();
            assertNotEquals(0L, GlsmSdlHeadlessRig.frameManager().getRenderPass(), "the first draw opens a pass");

            GLSMBuffers.glBindBuffer(target, records.buffer());
            GLSMBuffers.glBufferData(target, words(0xFFFF0000), GL15.GL_STATIC_DRAW);
            drawPulled(records.program(), records.unit());
            assertEquals(pass, GlsmSdlHeadlessRig.frameManager().getRenderPassGeneration(), "both draws must share one pass");

            GlsmSdlHeadlessRig.assertUniform(GlsmSdlHeadlessRig.readTarget(), GlsmSdlHeadlessRig.BLUE, "the second draw must read the respecified store");
        } finally {
            GLSMBuffers.glBindBuffer(target, 0);
            records.delete();
        }
    }

    @ParameterizedTest(name = "mapped={0} attachedAfter={1}")
    @CsvSource({ "false, false", "true, false", "false, true", "true, true" })
    void pulledDrawReadsAWriteThroughTheUniformTarget(boolean mapped, boolean attachedAfter) {
        GlsmSdlHeadlessRig.bindTarget();
        GlsmSdlHeadlessRig.clearTo(0.0f, 0.0f, 0.0f, 1.0f);
        final Records records = bindRecords(5, GlTestSupport.program(PULLED_VERT, PULLED_FRAG));
        try {
            GLSMBuffers.glBindBuffer(GL31.GL_UNIFORM_BUFFER, records.buffer());
            if (attachedAfter) attach(records, 0);
            if (mapped) {
                final ByteBuffer map = GLSMBuffers.glMapBufferRange(GL31.GL_UNIFORM_BUFFER, 0, 2 * Integer.BYTES, GL30.GL_MAP_WRITE_BIT);
                map.order(ByteOrder.nativeOrder()).putInt(Integer.BYTES, 0xFFFF0000);
                GLSMBuffers.glUnmapBuffer(GL31.GL_UNIFORM_BUFFER);
            } else {
                GLSMBuffers.glBufferSubData(GL31.GL_UNIFORM_BUFFER, Integer.BYTES, BufferUtils.createIntBuffer(1).put(0, 0xFFFF0000));
            }
            final IntBuffer stored = BufferUtils.createIntBuffer(2);
            GLSMBuffers.glGetBufferSubData(GL31.GL_TEXTURE_BUFFER, 0, stored);
            assertEquals(words(0xFFFF0000), stored, "the write must replace only record 1");
            final ByteBuffer seeded = GLSMBuffers.glMapBufferRange(GL31.GL_UNIFORM_BUFFER, 0, 2 * Integer.BYTES, GL30.GL_MAP_READ_BIT);
            assertEquals(stored, seeded.order(ByteOrder.nativeOrder()).asIntBuffer(), "a map through the uniform target must read the store");
            GLSMBuffers.glUnmapBuffer(GL31.GL_UNIFORM_BUFFER);
            if (attachedAfter) attach(records, records.buffer());

            drawPulled(records.program(), records.unit());
            GlsmSdlHeadlessRig.assertUniform(GlsmSdlHeadlessRig.readTarget(), GlsmSdlHeadlessRig.BLUE, "the draw must read the written record");
        } finally {
            GLSMBuffers.glBindBuffer(GL31.GL_UNIFORM_BUFFER, 0);
            records.delete();
        }
    }

    @Test
    void pulledDrawReadsAnAttachedBufferAfterItsDelete() {
        final Records records = bindRecords(5, GlTestSupport.program(PULLED_VERT, PULLED_FRAG));
        final long store = GlsmSdlHeadlessRig.resourceManager().getBufferHandle(records.buffer());
        int reused = 0;
        try {
            GLSMBuffers.glBindBuffer(GL31.GL_TEXTURE_BUFFER, 0);
            GLSMBuffers.glDeleteBuffers(records.buffer());
            for (int i = 0; i <= RenderBackend.MAX_FRAMES_IN_FLIGHT; i++) {
                GlsmSdlHeadlessRig.endFrame();
                GlsmSdlHeadlessRig.beginFrame();
            }
            reused = GLSMBuffers.glGenBuffers();
            GLSMBuffers.glBindBuffer(GL31.GL_TEXTURE_BUFFER, reused);
            GLSMBuffers.glBufferData(GL31.GL_TEXTURE_BUFFER, BufferUtils.createIntBuffer(2), GL15.GL_STATIC_DRAW);
            assertNotEquals(store, GlsmSdlHeadlessRig.resourceManager().getBufferHandle(reused), "a store a texture still reads must not be recycled");

            BackendManager.RENDER_BACKEND.namedBufferSubData(records.buffer(), Integer.BYTES, BufferUtils.createByteBuffer(Integer.BYTES));

            GlsmSdlHeadlessRig.bindTarget();
            GlsmSdlHeadlessRig.clearTo(0.0f, 0.0f, 0.0f, 1.0f);
            GLSMVertexInput.glBindVertexArray(records.vao());
            drawPulled(records.program(), records.unit());
            GlsmSdlHeadlessRig.assertUniform(GlsmSdlHeadlessRig.readTarget(), GlsmSdlHeadlessRig.GREEN, "a write to the deleted name must leave the attached buffer's records unchanged");
        } finally {
            GLSMBuffers.glDeleteBuffers(reused);
            records.delete();
        }
        assertEquals(store, GlsmSdlHeadlessRig.resourceManager().getTextureStoreHandle(records.buffer()), "the deferred texture delete still holds the store");
        for (int i = 0; i < RELEASE_DELAY_FRAMES; i++) {
            GLSMTextureLifetime.onFrameEnd();
            GlsmSdlHeadlessRig.endFrame();
            GlsmSdlHeadlessRig.beginFrame();
        }
        assertEquals(0L, GlsmSdlHeadlessRig.resourceManager().getTextureStoreHandle(records.buffer()), "the deleted texture's store is released after the delay");
    }

    @Test
    void computeReadsTheBufferTextureOnItsUnit() {
        final Records records = bindRecords(6, computeProgram(COMPUTE_FETCH));
        final int out = GLSMBuffers.glGenBuffers();
        try {
            GLSMBuffers.glBindBuffer(GL43.GL_SHADER_STORAGE_BUFFER, out);
            GLSMBuffers.glBufferData(GL43.GL_SHADER_STORAGE_BUFFER, BufferUtils.createByteBuffer(16), GL15.GL_DYNAMIC_DRAW);
            GLSMBuffers.glBindBufferBase(GL43.GL_SHADER_STORAGE_BUFFER, 2, out);
            useRecords(records.program(), records.unit());
            GLSMPrograms.glDispatchCompute(1, 1, 1);

            final ByteBuffer read = BufferUtils.createByteBuffer(16);
            GLSMBuffers.glGetBufferSubData(GL43.GL_SHADER_STORAGE_BUFFER, 0, read);
            assertEquals(Integer.toHexString(RECORD_1), Integer.toHexString(read.order(ByteOrder.LITTLE_ENDIAN).getInt(0)), "the compute shader must read record 1 of the buffer on unit " + records.unit());
        } finally {
            GLSMBuffers.glBindBufferBase(GL43.GL_SHADER_STORAGE_BUFFER, 2, 0);
            GLSMBuffers.glDeleteBuffers(out);
            records.delete();
        }
    }

    private static final int[] TEXEL_WORDS = { 0xFF102030, 0xFF405060, 0xFF708090, 0xFFA0B0C0, 0xFF112233, 0xFF445566, 0xFF778899, 0xFFAABBCC };

    private static final String TEXELS_FROM_VERTEX = """
        #version 330 core
        uniform usamplerBuffer u_Records;
        flat out uvec4 v_Texel0;
        flat out uvec4 v_Texel1;
        void main() {
            v_Texel0 = texelFetch(u_Records, 0);
            v_Texel1 = texelFetch(u_Records, 1);
            vec2 p = vec2((gl_VertexID << 1) & 2, gl_VertexID & 2);
            gl_Position = vec4(p * 2.0 - 1.0, 0.0, 1.0);
        }
        """;

    private static final String TEXEL_COLUMNS = """
        #version 330 core
        flat in uvec4 v_Texel0;
        flat in uvec4 v_Texel1;
        out vec4 fragColor;
        void main() {
            int column = int(gl_FragCoord.x) / 8;
            fragColor = unpackUnorm4x8((column < 4 ? v_Texel0 : v_Texel1)[column % 4]);
        }
        """;

    private static final String TEXELS_FROM_FRAGMENT = """
        #version 330 core
        uniform usamplerBuffer u_Records;
        out vec4 fragColor;
        void main() {
            int column = int(gl_FragCoord.x) / 8;
            fragColor = unpackUnorm4x8(texelFetch(u_Records, column / 4)[column % 4]);
        }
        """;

    private static final String COMPUTE_TEXELS = """
        #version 430 core
        layout(local_size_x = 1) in;
        uniform usamplerBuffer u_Records;
        layout(std430, binding = 2) buffer Out { uvec4 texels[2]; };
        void main() {
            texels[0] = texelFetch(u_Records, 0);
            texels[1] = texelFetch(u_Records, 1);
        }
        """;

    private static int texelFormat(String name) {
        return switch (name) {
            case "R32UI" -> GL30.GL_R32UI;
            case "RG32UI" -> GL30.GL_RG32UI;
            case "RGB32UI" -> GL30.GL_RGB32UI;
            case "RGBA32UI" -> GL30.GL_RGBA32UI;
            default -> throw new IllegalArgumentException(name);
        };
    }

    private static int expectedComponent(int components, int texel, int component) {
        if (component < components) return TEXEL_WORDS[texel * components + component];
        return component == 3 ? 1 : 0;
    }

    private static int unpackedArgb(int word) {
        return (word & 0xFF000000) | (word & 0xFF) << 16 | (word & 0xFF00) | (word >>> 16 & 0xFF);
    }

    private static Records bindTexels(int unit, int program, int internalFormat) {
        final int buffer = GLSMBuffers.glGenBuffers();
        final int texture = GLSMTextures.glGenTextures();
        final int vao = GLSMVertexInput.glGenVertexArrays();
        final Records records = new Records(unit, program, buffer, texture, vao, 0);
        GLSMBuffers.glBindBuffer(GL31.GL_TEXTURE_BUFFER, buffer);
        GLSMBuffers.glBufferData(GL31.GL_TEXTURE_BUFFER, BufferUtils.createIntBuffer(TEXEL_WORDS.length).put(TEXEL_WORDS).flip(), GL15.GL_STATIC_DRAW);
        GLSMTextures.glActiveTexture(GL13.GL_TEXTURE0 + unit);
        GLSMTextures.glBindTexture(GL31.GL_TEXTURE_BUFFER, texture);
        try {
            GLSMTextures.glTexBuffer(GL31.GL_TEXTURE_BUFFER, internalFormat, buffer);
        } catch (RuntimeException e) {
            records.delete();
            throw e;
        }
        GLSMTextures.glActiveTexture(GL13.GL_TEXTURE0);
        GLSMVertexInput.glBindVertexArray(vao);
        return records;
    }

    @ParameterizedTest(name = "{0} {1}")
    @CsvSource({ "vertex, RGBA32UI, 4", "fragment, RGBA32UI, 4", "vertex, RG32UI, 2", "fragment, RG32UI, 2", "vertex, R32UI, 1", "fragment, R32UI, 1" })
    void texelFetchReadsEveryComponentOfTheBufferTextureFormat(String stage, String format, int components) {
        GlsmSdlHeadlessRig.bindTarget();
        GlsmSdlHeadlessRig.clearTo(0.0f, 0.0f, 0.0f, 1.0f);
        final int program = stage.equals("vertex") ? GlTestSupport.program(TEXELS_FROM_VERTEX, TEXEL_COLUMNS) : GlTestSupport.program(GlsmSdlHeadlessRig.FULLSCREEN_VERTEX, TEXELS_FROM_FRAGMENT);
        final Records records = bindTexels(5, program, texelFormat(format));
        try {
            useRecords(program, records.unit());
            GLSMDraws.glDrawArrays(GL11.GL_TRIANGLES, 0, 3);

            final int[] pixels = GlsmSdlHeadlessRig.readTarget();
            for (int column = 0; column < 8; column++) {
                final int expected = unpackedArgb(expectedComponent(components, column / 4, column % 4));
                final int got = GlsmSdlHeadlessRig.pixelAt(pixels, GlsmSdlHeadlessRig.SIZE, column * 8 + 4, GlsmSdlHeadlessRig.SIZE / 2);
                assertEquals(Integer.toHexString(expected), Integer.toHexString(got), format + " texel " + column / 4 + " component " + column % 4 + " read in the " + stage + " stage");
            }
        } finally {
            records.delete();
        }
    }

    @ParameterizedTest(name = "{0}")
    @CsvSource({ "RGBA32UI, 4", "RGB32UI, 3", "RG32UI, 2", "R32UI, 1" })
    void computeTexelFetchReadsEveryComponentOfTheBufferTextureFormat(String format, int components) {
        final Records records = bindTexels(6, computeProgram(COMPUTE_TEXELS), texelFormat(format));
        final int out = GLSMBuffers.glGenBuffers();
        try {
            GLSMBuffers.glBindBuffer(GL43.GL_SHADER_STORAGE_BUFFER, out);
            GLSMBuffers.glBufferData(GL43.GL_SHADER_STORAGE_BUFFER, BufferUtils.createByteBuffer(32), GL15.GL_DYNAMIC_DRAW);
            GLSMBuffers.glBindBufferBase(GL43.GL_SHADER_STORAGE_BUFFER, 2, out);
            useRecords(records.program(), records.unit());
            GLSMPrograms.glDispatchCompute(1, 1, 1);

            final ByteBuffer read = BufferUtils.createByteBuffer(32);
            GLSMBuffers.glGetBufferSubData(GL43.GL_SHADER_STORAGE_BUFFER, 0, read);
            read.order(ByteOrder.LITTLE_ENDIAN);
            for (int i = 0; i < 8; i++) {
                assertEquals(Integer.toHexString(expectedComponent(components, i / 4, i % 4)), Integer.toHexString(read.getInt(i * Integer.BYTES)), format + " texel " + i / 4 + " component " + i % 4);
            }
        } finally {
            GLSMBuffers.glBindBufferBase(GL43.GL_SHADER_STORAGE_BUFFER, 2, 0);
            GLSMBuffers.glDeleteBuffers(out);
            records.delete();
        }
    }

    private enum PendingClearReader { STORE, STORE_AFTER_PROMOTION, COMPUTE_SAMPLE, FRAGMENT_IMAGE_LOAD }

    private static final String STORE_BLUE = """
        #version 430 core
        layout(local_size_x = 1) in;
        layout(rgba8, binding = 0) writeonly uniform image2D u_Target;
        void main() {
            imageStore(u_Target, ivec2(0), vec4(0.0, 0.0, 1.0, 1.0));
        }
        """;

    private static final String SAMPLE_TEXEL_1 = """
        #version 430 core
        layout(local_size_x = 1) in;
        uniform sampler2D u_Source;
        layout(rgba8, binding = 1) writeonly uniform image2D u_Out;
        void main() {
            imageStore(u_Out, ivec2(0), texelFetch(u_Source, ivec2(1, 0), 0));
        }
        """;

    private static final String IMAGE_LOAD_TEXEL_1 = """
        #version 430 core
        layout(rgba8, binding = 0) readonly uniform image2D u_Source;
        out vec4 fragColor;
        void main() {
            fragColor = imageLoad(u_Source, ivec2(1, 0));
        }
        """;

    private static String hexTexels(int[] texels) {
        final StringBuilder sb = new StringBuilder();
        for (int texel : texels) sb.append(Integer.toHexString(texel)).append(' ');
        return sb.toString().trim();
    }

    @ParameterizedTest(name = "{0}")
    @EnumSource(PendingClearReader.class)
    void aPendingClearIsResolvedBeforeTheNextReaderOfItsTexture(PendingClearReader reader) {
        final int out = reader == PendingClearReader.COMPUTE_SAMPLE ? GlsmSdlHeadlessRig.newNearestTexture() : 0;
        if (out != 0) GLSMTextures.glTexImage2D(GL11.GL_TEXTURE_2D, 0, GL11.GL_RGBA8, 1, 1, 0, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, BufferUtils.createByteBuffer(4));
        final int target = greenTexture(4);
        switch (reader) {
            case STORE -> GLSMTextures.glBindImageTexture(0, target, 0, false, 0, GL15.GL_WRITE_ONLY, GL11.GL_RGBA8);
            case COMPUTE_SAMPLE -> GLSMTextures.glBindImageTexture(1, out, 0, false, 0, GL15.GL_WRITE_ONLY, GL11.GL_RGBA8);
            case FRAGMENT_IMAGE_LOAD -> GLSMTextures.glBindImageTexture(0, target, 0, false, 0, GL15.GL_READ_ONLY, GL11.GL_RGBA8);
            case STORE_AFTER_PROMOTION -> {}
        }
        final int fbo = GlsmSdlHeadlessRig.fboWithColor(target, 0);
        GLSMBlend.glClearColor(1.0f, 0.0f, 0.0f, 1.0f);
        GLSMFramebuffer.glClear(GL11.GL_COLOR_BUFFER_BIT);
        assertTrue(SdlTestRig.contextState().pendingColorTextures.contains(GlsmSdlHeadlessRig.resourceManager().getTextureHandle(target)), "the clear must be deferred for this to test its resolution");
        if (reader == PendingClearReader.STORE_AFTER_PROMOTION) GLSMTextures.glBindImageTexture(0, target, 0, false, 0, GL15.GL_WRITE_ONLY, GL11.GL_RGBA8);

        int program = 0;
        int vao = 0;
        try {
            switch (reader) {
                case STORE, STORE_AFTER_PROMOTION -> {
                    program = computeProgram(STORE_BLUE);
                    GLSMPrograms.glUseProgram(program);
                    GLSMPrograms.glDispatchCompute(1, 1, 1);
                    GLSMBuffers.glMemoryBarrier(GL42.GL_TEXTURE_UPDATE_BARRIER_BIT);
                    final int b = GlsmSdlHeadlessRig.BLUE;
                    final int r = GlsmSdlHeadlessRig.RED;
                    assertEquals(hexTexels(new int[] { b, r, r, r }), hexTexels(GlsmSdlHeadlessRig.readTextureLevel(target, 0)), "the clear must land before the store, not after it");
                }
                case COMPUTE_SAMPLE -> {
                    program = computeProgram(SAMPLE_TEXEL_1);
                    GLSMPrograms.glUseProgram(program);
                    GLSMPrograms.glUniform1i(GLSMPrograms.glGetUniformLocation(program, "u_Source"), 0);
                    GLSMPrograms.glDispatchCompute(1, 1, 1);
                    GLSMBuffers.glMemoryBarrier(GL42.GL_TEXTURE_UPDATE_BARRIER_BIT);
                    assertEquals(hexTexels(new int[] { GlsmSdlHeadlessRig.RED }), hexTexels(GlsmSdlHeadlessRig.readTextureLevel(out, 0)), "the compute sampler must read the cleared texel");
                }
                case FRAGMENT_IMAGE_LOAD -> {
                    GlsmSdlHeadlessRig.bindTarget();
                    program = GlTestSupport.program(GlsmSdlHeadlessRig.FULLSCREEN_VERTEX, IMAGE_LOAD_TEXEL_1);
                    vao = GLSMVertexInput.glGenVertexArrays();
                    GLSMVertexInput.glBindVertexArray(vao);
                    GLSMPrograms.glUseProgram(program);
                    GLSMPrograms.glUniform1i(GLSMPrograms.glGetUniformLocation(program, "u_Source"), 0);
                    GLSMDraws.glDrawArrays(GL11.GL_TRIANGLES, 0, 3);
                    GlsmSdlHeadlessRig.assertUniform(GlsmSdlHeadlessRig.readTarget(), GlsmSdlHeadlessRig.RED, "the fragment image load must read the cleared texel");
                }
            }
        } finally {
            GLSMPrograms.glUseProgram(0);
            GLSMTextures.glBindImageTexture(0, 0, 0, false, 0, GL15.GL_READ_WRITE, GL11.GL_RGBA8);
            GLSMTextures.glBindImageTexture(1, 0, 0, false, 0, GL15.GL_READ_WRITE, GL11.GL_RGBA8);
            if (vao != 0) {
                GLSMVertexInput.glBindVertexArray(0);
                GLSMVertexInput.glDeleteVertexArrays(vao);
            }
            if (program != 0) GLSMPrograms.glDeleteProgram(program);
            GLSMFramebuffer.glBindFramebuffer(GL30.GL_FRAMEBUFFER, 0);
            GLSMFramebuffer.glDeleteFramebuffers(fbo);
            GLSMTextures.glDeleteTextures(target);
            if (out != 0) GLSMTextures.glDeleteTextures(out);
        }
    }

    @Test
    void aPromotedTextureKeepsItsContents() {
        final int g = GlsmSdlHeadlessRig.GREEN;
        final int r = GlsmSdlHeadlessRig.RED;
        final int texture = greenTexture(4);
        GLSMTextures.glBindImageTexture(0, texture, 0, false, 0, GL15.GL_WRITE_ONLY, GL11.GL_RGBA8);
        final int fbo = GlsmSdlHeadlessRig.fboWithColor(texture, 0);
        try {
            GLSMRasterizer.glViewport(0, 0, 4, 1);
            GLSMBlend.glClearColor(0.0f, 0.0f, 1.0f, 1.0f);
            GLSMEnable.glEnable(GL11.GL_SCISSOR_TEST);
            GLSMRasterizer.glScissor(0, 0, 2, 1);
            GlsmSdlHeadlessRig.solidQuad(1.0f, 0.0f, 0.0f);
            assertEquals(hexTexels(new int[] { r, r, g, g }), hexTexels(GlsmSdlHeadlessRig.readTextureLevel(texture, 0)), "the first draw after the promotion must load the uploaded texels");
        } finally {
            GLSMEnable.glDisable(GL11.GL_SCISSOR_TEST);
            GLSMTextures.glBindImageTexture(0, 0, 0, false, 0, GL15.GL_READ_WRITE, GL11.GL_RGBA8);
            GLSMFramebuffer.glBindFramebuffer(GL30.GL_FRAMEBUFFER, 0);
            GLSMFramebuffer.glDeleteFramebuffers(fbo);
            GLSMTextures.glDeleteTextures(texture);
        }
    }

    @Test
    void bufferTextureComponentCountIsHiddenFromIntrospection() {
        final int program = GlTestSupport.program(GlsmSdlHeadlessRig.FULLSCREEN_VERTEX, TEXELS_FROM_FRAGMENT);
        try {
            final ShaderManager shaders = Reflect.get(BackendManager.RENDER_BACKEND, "shaderManager");
            assertTrue(shaders.getUniformLocation(program, "_angelica_tbocomp_u_Records") >= 0, "the program carries the component-count uniform");
            assertEquals(-1, GLSMPrograms.glGetUniformLocation(program, "_angelica_tbocomp_u_Records"), "the component-count uniform must not resolve");
            final int count = GLSMPrograms.glGetProgrami(program, GL20.GL_ACTIVE_UNIFORMS);
            final IntBuffer length = BufferUtils.createIntBuffer(1);
            final IntBuffer size = BufferUtils.createIntBuffer(1);
            final IntBuffer type = BufferUtils.createIntBuffer(1);
            final ByteBuffer name = BufferUtils.createByteBuffer(64);
            final StringBuilder names = new StringBuilder();
            for (int i = 0; i < count; i++) {
                GLSMPrograms.glGetActiveUniform(program, i, length, size, type, name);
                final byte[] bytes = new byte[length.get(0)];
                name.get(0, bytes);
                names.append(new String(bytes, StandardCharsets.US_ASCII)).append(' ');
            }
            assertEquals("u_Records ", names.toString(), "active uniforms");
        } finally {
            GLSMPrograms.glDeleteProgram(program);
        }
    }

    @Test
    void vertexWriteReplayReadsTheBufferTextureOfItsGraphicsProgram() {
        GlsmSdlHeadlessRig.bindTarget();
        final int image = GlsmSdlHeadlessRig.newNearestTexture();
        GLSMTextures.glTexImage2D(GL11.GL_TEXTURE_2D, 0, GL11.GL_RGBA8, 1, 1, 0, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, BufferUtils.createByteBuffer(4));
        GLSMTextures.glBindTexture(GL11.GL_TEXTURE_2D, 0);
        final int graphics = GlTestSupport.program(PULLED_VERT, PULLED_FRAG);
        final Records records = bindRecords(7, graphics);
        final int twin = computeProgram(REPLAY_TWIN);
        try {
            replayInto(graphics, twin, image);
            drawPulled(graphics, records.unit());
            GLSMPrograms.glUseProgram(0);
            GlsmSdlHeadlessRig.endFrame();
            GlsmSdlHeadlessRig.beginFrame();

            GLSMTextures.glBindTexture(GL11.GL_TEXTURE_2D, image);
            final ByteBuffer texel = BufferUtils.createByteBuffer(4);
            GLSMTextures.glGetTexImage(GL11.GL_TEXTURE_2D, 0, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, texel);
            GLSMTextures.glBindTexture(GL11.GL_TEXTURE_2D, 0);
            assertEquals(Integer.toHexString(RECORD_1), Integer.toHexString(texel.order(ByteOrder.LITTLE_ENDIAN).getInt(0)), "the replay must read record 1 through the graphics program's buffer-texture unit");
        } finally {
            BackendManager.RENDER_BACKEND.setVertexWriteReplay(graphics, null);
            GLSMTextures.glDeleteTextures(image);
            GLSMPrograms.glDeleteProgram(twin);
            records.delete();
        }
    }

    private static final int[] RESPECIFIED_WORDS = { 0xFF0A0B0C, 0xFF0D0E0F, 0xFF1A1B1C, 0xFF1D1E1F, 0xFF2A2B2C, 0xFF2D2E2F, 0xFF3A3B3C, 0xFF3D3E3F };

    private static final String WORDS_AS_VERTICES = """
        #version 330 core
        layout(location = 0) in uvec4 a_Words;
        void main() {
            gl_Position = vec4(2.0 + float(a_Words.x & 1u), 2.0, 0.0, 1.0);
        }
        """;

    private static IntBuffer wordBuffer(int[] words) {
        return BufferUtils.createIntBuffer(words.length).put(words).flip();
    }

    private static void assertRgba32uiColumns(int[] words, String what) {
        final int[] pixels = GlsmSdlHeadlessRig.readTarget();
        for (int column = 0; column < 8; column++) {
            final int got = GlsmSdlHeadlessRig.pixelAt(pixels, GlsmSdlHeadlessRig.SIZE, column * 8 + 4, GlsmSdlHeadlessRig.SIZE / 2);
            assertEquals(Integer.toHexString(unpackedArgb(words[column])), Integer.toHexString(got), what + ": texel " + column / 4 + " component " + column % 4);
        }
    }

    @ParameterizedTest(name = "drawn as vertices first={0}")
    @ValueSource(booleans = { false, true })
    void bufferTextureReadsAVertexBufferAttachedAsRgba32ui(boolean drawnFirst) {
        GlsmSdlHeadlessRig.bindTarget();
        GlsmSdlHeadlessRig.clearTo(0.0f, 0.0f, 0.0f, 1.0f);
        final int vertices = GlTestSupport.program(WORDS_AS_VERTICES, SOLID_FRAG);
        final int reader = GlTestSupport.program(GlsmSdlHeadlessRig.FULLSCREEN_VERTEX, TEXELS_FROM_FRAGMENT);
        final int buffer = GLSMBuffers.glGenBuffers();
        final int texture = GLSMTextures.glGenTextures();
        final int vao = GLSMVertexInput.glGenVertexArrays();
        final Records records = new Records(5, reader, buffer, texture, vao, 0);
        try {
            GLSMVertexInput.glBindVertexArray(vao);
            GLSMBuffers.glBindBuffer(GL15.GL_ARRAY_BUFFER, buffer);
            GLSMBuffers.glBufferData(GL15.GL_ARRAY_BUFFER, wordBuffer(TEXEL_WORDS), GL15.GL_STATIC_DRAW);
            GLSMVertexInput.glVertexAttribIPointer(0, 4, GL11.GL_UNSIGNED_INT, 16, 0L);
            GLSMVertexInput.glEnableVertexAttribArray(0);
            if (drawnFirst) {
                GLSMPrograms.glUseProgram(vertices);
                GLSMDraws.glDrawArrays(GL11.GL_POINTS, 0, 2);
            }

            GLSMTextures.glActiveTexture(GL13.GL_TEXTURE0 + records.unit());
            GLSMTextures.glBindTexture(GL31.GL_TEXTURE_BUFFER, texture);
            GLSMTextures.glTexBuffer(GL31.GL_TEXTURE_BUFFER, GL30.GL_RGBA32UI, buffer);
            GLSMTextures.glActiveTexture(GL13.GL_TEXTURE0);
            useRecords(reader, records.unit());
            GLSMDraws.glDrawArrays(GL11.GL_TRIANGLES, 0, 3);
            assertRgba32uiColumns(TEXEL_WORDS, "the contents written through GL_ARRAY_BUFFER");

            GlsmSdlHeadlessRig.beginFrame();
            GlsmSdlHeadlessRig.bindTarget();
            GLSMBuffers.glBufferData(GL15.GL_ARRAY_BUFFER, wordBuffer(RESPECIFIED_WORDS), GL15.GL_STATIC_DRAW);
            assertTrue((GlsmSdlHeadlessRig.resourceManager().getBufferUsage(buffer) & FormatMap.mapBufferUsage(GL31.GL_TEXTURE_BUFFER)) != 0, "a respecified store keeps the storage usage");
            useRecords(reader, records.unit());
            GLSMDraws.glDrawArrays(GL11.GL_TRIANGLES, 0, 3);
            assertRgba32uiColumns(RESPECIFIED_WORDS, "the contents respecified after the attach");
        } finally {
            GLSMBuffers.glBindBuffer(GL15.GL_ARRAY_BUFFER, 0);
            GLSMPrograms.glDeleteProgram(vertices);
            records.delete();
        }
    }

    private static final String REPLAY_TEXEL_TWIN = """
        #version 430 core
        layout(local_size_x = 1) in;
        uniform ivec4 _vg_draw;
        uniform int _vg_invocationBase;
        uniform usamplerBuffer u_Records;
        layout(rgba8, binding = 0) uniform writeonly image2D u_Out;
        void main() {
            if (_vg_draw.y + _vg_invocationBase < 0) return;
            uvec4 texel = texelFetch(u_Records, 1);
            for (int c = 0; c < 4; c++) imageStore(u_Out, ivec2(c, 0), unpackUnorm4x8(texel[c]));
        }
        """;

    private static final String SOLID_FRAG = """
        #version 330 core
        out vec4 fragColor;
        void main() { fragColor = vec4(1.0); }
        """;

    @ParameterizedTest(name = "graphics reads the buffer texture={0}")
    @ValueSource(booleans = { true, false })
    void vertexWriteReplayReadsEveryComponentOfTheBufferTextureFormat(boolean graphicsReads) {
        GlsmSdlHeadlessRig.bindTarget();
        final int image = GlsmSdlHeadlessRig.newNearestTexture();
        GLSMTextures.glTexImage2D(GL11.GL_TEXTURE_2D, 0, GL11.GL_RGBA8, 4, 1, 0, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, BufferUtils.createByteBuffer(16));
        GLSMTextures.glBindTexture(GL11.GL_TEXTURE_2D, 0);
        final int graphics = graphicsReads ? GlTestSupport.program(TEXELS_FROM_VERTEX, TEXEL_COLUMNS) : GlTestSupport.program(GlsmSdlHeadlessRig.FULLSCREEN_VERTEX, SOLID_FRAG);
        final int twin = computeProgram(REPLAY_TEXEL_TWIN);
        final Records records = bindTexels(7, graphics, GL30.GL_RGBA32UI);
        try {
            useRecords(twin, records.unit());
            replayInto(graphics, twin, image);
            useRecords(graphics, records.unit());
            GLSMDraws.glDrawArrays(GL11.GL_TRIANGLES, 0, 3);
            GLSMPrograms.glUseProgram(0);
            GlsmSdlHeadlessRig.endFrame();
            GlsmSdlHeadlessRig.beginFrame();

            GLSMTextures.glBindTexture(GL11.GL_TEXTURE_2D, image);
            final ByteBuffer texels = BufferUtils.createByteBuffer(16);
            GLSMTextures.glGetTexImage(GL11.GL_TEXTURE_2D, 0, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, texels);
            GLSMTextures.glBindTexture(GL11.GL_TEXTURE_2D, 0);
            texels.order(ByteOrder.LITTLE_ENDIAN);
            for (int c = 0; c < 4; c++) {
                assertEquals(Integer.toHexString(expectedComponent(4, 1, c)), Integer.toHexString(texels.getInt(c * Integer.BYTES)), "the replay must read component " + c + " of RGBA32UI texel 1");
            }
        } finally {
            BackendManager.RENDER_BACKEND.setVertexWriteReplay(graphics, null);
            GLSMTextures.glDeleteTextures(image);
            GLSMPrograms.glDeleteProgram(twin);
            records.delete();
        }
    }

    @ParameterizedTest(name = "{0}")
    @CsvSource({ "RGBA32UI, 4", "RG32UI, 2" })
    void voxelizationBatchReadsEveryComponentOfTheBufferTextureFormat(String format, int components) {
        final Records records = bindTexels(6, computeProgram(COMPUTE_TEXELS), texelFormat(format));
        final int out = GLSMBuffers.glGenBuffers();
        try {
            GLSMBuffers.glBindBuffer(GL43.GL_SHADER_STORAGE_BUFFER, out);
            GLSMBuffers.glBufferData(GL43.GL_SHADER_STORAGE_BUFFER, BufferUtils.createByteBuffer(32), GL15.GL_DYNAMIC_DRAW);
            GLSMBuffers.glBindBufferBase(GL43.GL_SHADER_STORAGE_BUFFER, 2, out);
            useRecords(records.program(), records.unit());
            final long pass = BackendManager.RENDER_BACKEND.beginVoxelizationBatch(2);
            assertNotEquals(0L, pass, "the voxelization batch opens a compute pass");
            BackendManager.RENDER_BACKEND.voxelizeRegion(pass, false, 0.0f, 0.0f, 0.0f, 0, 0, 1);
            BackendManager.RENDER_BACKEND.endVoxelizationBatch(pass);

            final ByteBuffer read = BufferUtils.createByteBuffer(32);
            GLSMBuffers.glGetBufferSubData(GL43.GL_SHADER_STORAGE_BUFFER, 0, read);
            read.order(ByteOrder.LITTLE_ENDIAN);
            for (int i = 0; i < 8; i++) {
                assertEquals(Integer.toHexString(expectedComponent(components, i / 4, i % 4)), Integer.toHexString(read.getInt(i * Integer.BYTES)), format + " texel " + i / 4 + " component " + i % 4);
            }
        } finally {
            GLSMBuffers.glBindBufferBase(GL43.GL_SHADER_STORAGE_BUFFER, 2, 0);
            GLSMBuffers.glDeleteBuffers(out);
            records.delete();
        }
    }

    private static int ssbo(int binding, int... words) {
        final int id = GLSMBuffers.glGenBuffers();
        GLSMBuffers.glBindBuffer(GL43.GL_SHADER_STORAGE_BUFFER, id);
        GLSMBuffers.glBufferData(GL43.GL_SHADER_STORAGE_BUFFER, BufferUtils.createIntBuffer(words.length).put(words).flip(), GL15.GL_DYNAMIC_DRAW);
        GLSMBuffers.glBindBufferBase(GL43.GL_SHADER_STORAGE_BUFFER, binding, id);
        return id;
    }

    private static void write(int buffer, int word) {
        GLSMBuffers.glBindBuffer(GL31.GL_COPY_WRITE_BUFFER, buffer);
        GLSMBuffers.glBufferSubData(GL31.GL_COPY_WRITE_BUFFER, 0, BufferUtils.createIntBuffer(1).put(0, word));
    }

    private static int read(int buffer) {
        final IntBuffer out = BufferUtils.createIntBuffer(1);
        GLSMBuffers.glBindBuffer(GL31.GL_COPY_READ_BUFFER, buffer);
        GLSMBuffers.glGetBufferSubData(GL31.GL_COPY_READ_BUFFER, 0, out);
        return out.get(0);
    }

    private static void deleteSsbos(int... buffers) {
        for (int i = 0; i < buffers.length; i++) {
            GLSMBuffers.glBindBufferBase(GL43.GL_SHADER_STORAGE_BUFFER, 2 + i, 0);
            GLSMBuffers.glDeleteBuffers(buffers[i]);
        }
    }

    private static final String COMPUTE_ADD = """
        #version 430 core
        layout(local_size_x = 1) in;
        layout(std430, binding = 2) buffer Out { uint sum; };
        layout(std430, binding = 3) readonly buffer In { uint add; };
        void main() { atomicAdd(sum, add); }
        """;

    @Test
    void aWriteAfterADispatchDoesNotReachItsInputOrItsOutput() {
        final int program = computeProgram(COMPUTE_ADD);
        final int sum = ssbo(2, 1);
        final int add = ssbo(3, 10);
        GLSMPrograms.glUseProgram(program);
        GLSMPrograms.glDispatchCompute(1, 1, 1);
        write(add, 100);
        assertEquals(11, read(sum), "the dispatch must read the value written before it");
        GLSMPrograms.glDispatchCompute(1, 1, 1);
        write(sum, 5);
        assertEquals(5, read(sum), "the write must land after the dispatch");
        GLSMPrograms.glUseProgram(0);
        deleteSsbos(sum, add);
        GLSMPrograms.glDeleteProgram(program);
    }

    @Test
    void eachIndirectDispatchReadsTheGroupsWrittenBeforeIt() {
        final int program = computeProgram(COMPUTE_ADD);
        final int sum = ssbo(2, 0);
        final int add = ssbo(3, 1);
        final int groups = GLSMBuffers.glGenBuffers();
        GLSMBuffers.glBindBuffer(GL43.GL_DISPATCH_INDIRECT_BUFFER, groups);
        GLSMBuffers.glBufferData(GL43.GL_DISPATCH_INDIRECT_BUFFER, BufferUtils.createIntBuffer(3).put(new int[] { 1, 1, 1 }).flip(), GL15.GL_DYNAMIC_DRAW);
        GLSMPrograms.glUseProgram(program);
        BackendManager.RENDER_BACKEND.dispatchComputeIndirect(0L);
        GLSMBuffers.glBufferSubData(GL43.GL_DISPATCH_INDIRECT_BUFFER, 0, BufferUtils.createIntBuffer(1).put(0, 3));
        BackendManager.RENDER_BACKEND.dispatchComputeIndirect(0L);
        assertEquals(4, read(sum));
        GLSMPrograms.glUseProgram(0);
        GLSMBuffers.glBindBuffer(GL43.GL_DISPATCH_INDIRECT_BUFFER, 0);
        GLSMBuffers.glDeleteBuffers(groups);
        deleteSsbos(sum, add);
        GLSMPrograms.glDeleteProgram(program);
    }

    private static final String WRITE_GROUPS = """
        #version 430 core
        layout(local_size_x = 1) in;
        layout(std430, binding = 2) buffer State { uvec3 groups; uint sum; };
        void main() { groups = uvec3(3, 2, 1); }
        """;

    private static final String COUNT_GROUPS = """
        #version 430 core
        layout(local_size_x = 1) in;
        layout(std430, binding = 2) buffer State { uvec3 groups; uint sum; };
        void main() { atomicAdd(sum, 1u); }
        """;

    @Test
    void aDispatchReadsItsGroupCountFromABufferItAlsoWrites() {
        final int writer = computeProgram(WRITE_GROUPS);
        final int counter = computeProgram(COUNT_GROUPS);
        final int state = ssbo(2, 0, 0, 0, 0);
        GLSMPrograms.glUseProgram(writer);
        GLSMPrograms.glDispatchCompute(1, 1, 1);
        BackendManager.RENDER_BACKEND.memoryBarrier(GL42.GL_COMMAND_BARRIER_BIT | GL43.GL_SHADER_STORAGE_BARRIER_BIT);
        GLSMPrograms.glUseProgram(counter);
        GLSMBuffers.glBindBuffer(GL43.GL_DISPATCH_INDIRECT_BUFFER, state);
        BackendManager.RENDER_BACKEND.dispatchComputeIndirect(0L);
        final IntBuffer words = BufferUtils.createIntBuffer(4);
        GLSMBuffers.glBindBuffer(GL31.GL_COPY_READ_BUFFER, state);
        GLSMBuffers.glGetBufferSubData(GL31.GL_COPY_READ_BUFFER, 0, words);
        assertEquals(6, words.get(3));
        GLSMPrograms.glUseProgram(0);
        GLSMBuffers.glBindBuffer(GL43.GL_DISPATCH_INDIRECT_BUFFER, 0);
        deleteSsbos(state);
        GLSMPrograms.glDeleteProgram(writer);
        GLSMPrograms.glDeleteProgram(counter);
    }

    private static final String WHITE_FRAG = """
        #version 330 core
        out vec4 fragColor;
        void main() { fragColor = vec4(1.0); }
        """;

    private static final String REPLAY_ADD = """
        #version 430 core
        layout(local_size_x = 1) in;
        uniform ivec4 _vg_draw;
        uniform int _vg_invocationBase;
        layout(std430, binding = 2) buffer Out { uint sum; };
        layout(std430, binding = 3) readonly buffer In { uint add; };
        layout(rgba8, binding = 0) uniform writeonly image2D u_Out;
        void main() {
            if (_vg_draw.y + _vg_invocationBase >= 0 && gl_GlobalInvocationID == uvec3(0)) {
                atomicAdd(sum, add);
                imageStore(u_Out, ivec2(0), vec4(1.0));
            }
        }
        """;

    @ParameterizedTest(name = "write the output={0}")
    @ValueSource(booleans = { false, true })
    void aWriteAfterADrawDoesNotReachItsReplayBeforeItRuns(boolean output) {
        GlsmSdlHeadlessRig.bindTarget();
        final int image = GlsmSdlHeadlessRig.newNearestTexture();
        GLSMTextures.glTexImage2D(GL11.GL_TEXTURE_2D, 0, GL11.GL_RGBA8, 1, 1, 0, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, BufferUtils.createByteBuffer(4));
        GLSMTextures.glBindTexture(GL11.GL_TEXTURE_2D, 0);
        final int graphics = GlTestSupport.program(GlsmSdlHeadlessRig.FULLSCREEN_VERTEX, WHITE_FRAG);
        final int twin = computeProgram(REPLAY_ADD);
        final int sum = ssbo(2, 1);
        final int add = ssbo(3, 10);
        try {
            replayInto(graphics, twin, image);
            GLSMPrograms.glUseProgram(graphics);
            GLSMDraws.glDrawArrays(GL11.GL_TRIANGLES, 0, 3);
            write(output ? sum : add, 100);
            assertEquals(output ? 100 : 11, read(sum));
        } finally {
            BackendManager.RENDER_BACKEND.setVertexWriteReplay(graphics, null);
            deleteSsbos(sum, add);
            GLSMTextures.glDeleteTextures(image);
            GLSMPrograms.glDeleteProgram(twin);
            GLSMPrograms.glUseProgram(0);
            GLSMPrograms.glDeleteProgram(graphics);
        }
    }

    @ParameterizedTest(name = "scissored={0}")
    @ValueSource(booleans = { false, true })
    void aClearAfterADrawLandsAfterItsReplay(boolean scissored) {
        final int r = GlsmSdlHeadlessRig.RED;
        final int white = 0xFFFFFFFF;
        final int image = GlsmSdlHeadlessRig.newNearestTexture();
        GLSMTextures.glTexImage2D(GL11.GL_TEXTURE_2D, 0, GL11.GL_RGBA8, 2, 1, 0, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, BufferUtils.createByteBuffer(8));
        GLSMTextures.glBindTexture(GL11.GL_TEXTURE_2D, 0);
        final int graphics = GlTestSupport.program(GlsmSdlHeadlessRig.FULLSCREEN_VERTEX, WHITE_FRAG);
        final int twin = computeProgram(REPLAY_ADD);
        final int sum = ssbo(2, 1);
        final int add = ssbo(3, 10);
        int fbo = 0;
        try {
            replayInto(graphics, twin, image);
            if (scissored) {
                fbo = GlsmSdlHeadlessRig.fboWithColor(image, 0);
                GLSMRasterizer.glViewport(0, 0, 2, 1);
            } else {
                GlsmSdlHeadlessRig.bindTarget();
            }
            GLSMPrograms.glUseProgram(graphics);
            GLSMDraws.glDrawArrays(GL11.GL_TRIANGLES, 0, 3);
            if (scissored) {
                GLSMEnable.glEnable(GL11.GL_SCISSOR_TEST);
                GLSMRasterizer.glScissor(0, 0, 1, 1);
            } else {
                fbo = GlsmSdlHeadlessRig.fboWithColor(image, 0);
            }
            GLSMBlend.glClearColor(1.0f, 0.0f, 0.0f, 1.0f);
            GLSMFramebuffer.glClear(GL11.GL_COLOR_BUFFER_BIT);
            // Without the barrier the readback itself replays before it applies the pending clear, which hides a wrong order.
            GLSMBuffers.glMemoryBarrier(GL42.GL_SHADER_IMAGE_ACCESS_BARRIER_BIT);
            assertEquals(hexTexels(new int[] { r, scissored ? white : r }), hexTexels(GlsmSdlHeadlessRig.readTextureLevel(image, 0)), "the clear must land after the draw's image write");
        } finally {
            GLSMEnable.glDisable(GL11.GL_SCISSOR_TEST);
            BackendManager.RENDER_BACKEND.setVertexWriteReplay(graphics, null);
            GLSMFramebuffer.glBindFramebuffer(GL30.GL_FRAMEBUFFER, 0);
            GLSMFramebuffer.glDeleteFramebuffers(fbo);
            deleteSsbos(sum, add);
            GLSMTextures.glDeleteTextures(image);
            GLSMPrograms.glDeleteProgram(twin);
            GLSMPrograms.glUseProgram(0);
            GLSMPrograms.glDeleteProgram(graphics);
        }
    }

    private static int clearedRed(int texture) {
        final int fbo = GlsmSdlHeadlessRig.fboWithColor(texture, 0);
        GLSMBlend.glClearColor(1.0f, 0.0f, 0.0f, 1.0f);
        GLSMFramebuffer.glClear(GL11.GL_COLOR_BUFFER_BIT);
        return fbo;
    }

    private static void replayInto(int graphics, int twin, int image) {
        BackendManager.RENDER_BACKEND.setVertexWriteReplay(graphics, new VertexWriteReplaySetup(twin, new String[0], new int[0],
            new IntSupplier[] { () -> image }, 1, new String[0], new int[0], new IntSupplier[0], new IntSupplier[0], 9, 4, 13));
    }

    private static int greenTexture(int width) {
        final int texture = GlsmSdlHeadlessRig.newNearestTexture();
        final ByteBuffer green = BufferUtils.createByteBuffer(width * 4);
        for (int i = 0; i < width; i++) GlsmSdlHeadlessRig.putArgb(green, i, GlsmSdlHeadlessRig.GREEN);
        GLSMTextures.glTexImage2D(GL11.GL_TEXTURE_2D, 0, GL11.GL_RGBA8, width, 1, 0, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, green);
        return texture;
    }

    @ParameterizedTest(name = "another cleared texture is sampled next={0}")
    @ValueSource(booleans = { false, true })
    void aReplayedWriteLandsAfterTheClearBeforeItsDraw(boolean sampleOther) {
        final int r = GlsmSdlHeadlessRig.RED;
        final int image = greenTexture(2);
        final int other = greenTexture(2);
        final int graphics = GlTestSupport.program(GlsmSdlHeadlessRig.FULLSCREEN_VERTEX, WHITE_FRAG);
        final int twin = computeProgram(REPLAY_ADD);
        final int sum = ssbo(2, 1);
        final int add = ssbo(3, 10);
        final int imageFbo = clearedRed(image);
        final int otherFbo = sampleOther ? clearedRed(other) : 0;
        GLSMTextures.glBindTexture(GL11.GL_TEXTURE_2D, 0);
        try {
            replayInto(graphics, twin, image);
            GlsmSdlHeadlessRig.bindTarget();
            GLSMPrograms.glUseProgram(graphics);
            GLSMDraws.glDrawArrays(GL11.GL_TRIANGLES, 0, 3);
            GLSMPrograms.glUseProgram(0);
            if (sampleOther) {
                GlsmSdlHeadlessRig.texturedQuad(other, 1.0f);
                assertEquals(hexTexels(new int[] { r, r }), hexTexels(GlsmSdlHeadlessRig.readTextureLevel(other, 0)), "the sampled texture keeps its own clear");
            }
            assertEquals(hexTexels(new int[] { 0xFFFFFFFF, r }), hexTexels(GlsmSdlHeadlessRig.readTextureLevel(image, 0)), "the draw's image write must land on top of the clear before it");
        } finally {
            BackendManager.RENDER_BACKEND.setVertexWriteReplay(graphics, null);
            GLSMFramebuffer.glBindFramebuffer(GL30.GL_FRAMEBUFFER, 0);
            GLSMFramebuffer.glDeleteFramebuffers(imageFbo);
            GLSMFramebuffer.glDeleteFramebuffers(otherFbo);
            deleteSsbos(sum, add);
            GLSMTextures.glDeleteTextures(image);
            GLSMTextures.glDeleteTextures(other);
            GLSMPrograms.glUseProgram(0);
            GLSMPrograms.glDeleteProgram(twin);
            GLSMPrograms.glDeleteProgram(graphics);
        }
    }

    private enum TextureWrite { SUB_IMAGE, STAGING, CLEAR_TEX_IMAGE }

    @ParameterizedTest(name = "{0}")
    @EnumSource(TextureWrite.class)
    void aTextureWriteLandsAfterTheClearBeforeIt(TextureWrite write) {
        final int texture = greenTexture(2);
        final int fbo = clearedRed(texture);
        final int white = 0xFFFFFFFF;
        final ByteBuffer texel = BufferUtils.createByteBuffer(4).putInt(0, white);
        try {
            switch (write) {
                case SUB_IMAGE -> GLSMTextures.glTexSubImage2D(GL11.GL_TEXTURE_2D, 0, 0, 0, 1, 1, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, texel);
                case STAGING -> {
                    final TextureStaging staging = GLSMTextures.beginTextureStaging(0, 0, 0, 1, 1);
                    staging.buffer().putInt(0, white);
                    assertTrue(GLSMTextures.commitTextureStaging(staging));
                }
                case CLEAR_TEX_IMAGE -> GLSMTextures.glClearTexImage(texture, 0, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, null);
            }
            final int[] expected = write == TextureWrite.CLEAR_TEX_IMAGE ? new int[2] : new int[] { white, GlsmSdlHeadlessRig.RED };
            assertEquals(hexTexels(expected), hexTexels(GlsmSdlHeadlessRig.readTextureLevel(texture, 0)));
        } finally {
            GLSMFramebuffer.glBindFramebuffer(GL30.GL_FRAMEBUFFER, 0);
            GLSMFramebuffer.glDeleteFramebuffers(fbo);
            GLSMTextures.glDeleteTextures(texture);
        }
    }

    @Test
    void getTexImageSeesDeferredTextureUpload() {
        final int texture = GLSMTextures.glGenTextures();
        GLSMTextures.glActiveTexture(GL13.GL_TEXTURE0);
        GLSMTextures.glBindTexture(GL11.GL_TEXTURE_2D, texture);

        final ByteBuffer src = solidTexture(TEX_SIZE, TEX_SIZE);
        GLSMTextures.glTexImage2D(GL11.GL_TEXTURE_2D, 0, GL11.GL_RGBA8, TEX_SIZE, TEX_SIZE, 0,
            GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, src);

        final ByteBuffer dst = BufferUtils.createByteBuffer(TEX_SIZE * TEX_SIZE * 4);
        GLSMTextures.glGetTexImage(GL11.GL_TEXTURE_2D, 0, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, dst);

        assertPixels(dst, TEX_SIZE * TEX_SIZE);
        GLSMTextures.glDeleteTextures(texture);
    }

    @Test
    void getBufferSubDataSeesSameFrameStorageBufferWrite() {
        final int size = 64;
        final int ssbo = GLSMBuffers.glGenBuffers();
        GLSMBuffers.glBindBuffer(GL43.GL_SHADER_STORAGE_BUFFER, ssbo);

        final ByteBuffer initial = BufferUtils.createByteBuffer(size);
        final ByteBuffer update = BufferUtils.createByteBuffer(size);
        for (int i = 0; i < size; i++) {
            initial.put(i, (byte) 0x11);
            update.put(i, (byte) (i + 1));
        }
        GLSMBuffers.glBufferData(GL43.GL_SHADER_STORAGE_BUFFER, initial, GL15.GL_DYNAMIC_DRAW);
        GLSMBuffers.glBufferSubData(GL43.GL_SHADER_STORAGE_BUFFER, 0, update);

        final ByteBuffer dst = BufferUtils.createByteBuffer(size);
        GLSMBuffers.glGetBufferSubData(GL43.GL_SHADER_STORAGE_BUFFER, 0, dst);

        for (int i = 0; i < size; i++) {
            assertEquals((byte) (i + 1), dst.get(i), "byte " + i + " should hold the same-frame sub-data write");
        }
        GLSMBuffers.glDeleteBuffers(ssbo);
    }

    private static final String SEPARATE_FORMAT_VERT = """
        #version 330 core
        layout(location = 0) in uvec4 a_Position;
        layout(location = 1) in vec4 a_Color;
        layout(location = 2) in uvec4 a_Meta;
        out vec4 v_Color;
        void main() {
            v_Color = vec4(a_Color.rg, float(a_Meta.x) / 255.0, 1.0);
            gl_Position = vec4(float(a_Position.x) / 32767.5 - 1.0, float(a_Position.y) / 32767.5 - 1.0, 0.0, 1.0);
        }
        """;

    private static final String SEPARATE_FORMAT_FRAG = """
        #version 330 core
        in vec4 v_Color;
        out vec4 fragColor;
        void main() { fragColor = v_Color; }
        """;

    private static final int SEPARATE_FORMAT_STRIDE = 16;

    private static int separateFormatQuad(int x0, int x1, int red, int green, int meta) {
        final ByteBuffer data = BufferUtils.createByteBuffer(4 * SEPARATE_FORMAT_STRIDE);
        final int[][] corners = {{x0, 0}, {x1, 0}, {x1, 65535}, {x0, 65535}};
        for (int[] c : corners) {
            data.putShort((short) c[0]).putShort((short) c[1]).putShort((short) 0).putShort((short) 0);
            data.put((byte) red).put((byte) green).put((byte) 0).put((byte) 255);
            data.put((byte) meta).put((byte) 0).put((byte) 0).put((byte) 0);
        }
        data.flip();
        final int vbo = GLSMBuffers.glGenBuffers();
        GLSMBuffers.glBindBuffer(GL15.GL_ARRAY_BUFFER, vbo);
        GLSMBuffers.glBufferData(GL15.GL_ARRAY_BUFFER, data, GL15.GL_STATIC_DRAW);
        GLSMBuffers.glBindBuffer(GL15.GL_ARRAY_BUFFER, 0);
        return vbo;
    }

    private static int quadIndices(int type) {
        final ByteBuffer data = BufferUtils.createByteBuffer(6 * 4);
        for (int index : new int[] {0, 1, 2, 2, 3, 0}) {
            if (type == GL11.GL_UNSIGNED_INT) data.putInt(index); else data.putShort((short) index);
        }
        data.flip();
        final int ibo = GLSMBuffers.glGenBuffers();
        GLSMBuffers.glBindBuffer(GL15.GL_ELEMENT_ARRAY_BUFFER, ibo);
        GLSMBuffers.glBufferData(GL15.GL_ELEMENT_ARRAY_BUFFER, data, GL15.GL_STATIC_DRAW);
        GLSMBuffers.glBindBuffer(GL15.GL_ELEMENT_ARRAY_BUFFER, 0);
        return ibo;
    }

    private static void drawSeparateFormat(int vbo, int ibo, int indexType) {
        GLSMBuffers.glBindBuffer(GL15.GL_ARRAY_BUFFER, vbo);
        GLSMVertexInput.glBindVertexBuffer(0, vbo, 0L, SEPARATE_FORMAT_STRIDE);
        GLSMBuffers.glBindBuffer(GL15.GL_ELEMENT_ARRAY_BUFFER, ibo);
        GLSMDraws.glDrawElements(GL11.GL_TRIANGLES, 6, indexType, 0L);
        GLSMBuffers.glBindBuffer(GL15.GL_ARRAY_BUFFER, 0);
        GLSMBuffers.glBindBuffer(GL15.GL_ELEMENT_ARRAY_BUFFER, 0);
        GLSMVertexInput.glBindVertexBuffer(0, 0, 0L, 0);
    }

    @Test
    void separateFormatDrawsReadEachBindingInTurn() {
        GlsmSdlHeadlessRig.bindTarget();
        GlsmSdlHeadlessRig.clearTo(0.0f, 0.0f, 0.0f, 1.0f);
        final int program = GlTestSupport.program(SEPARATE_FORMAT_VERT, SEPARATE_FORMAT_FRAG);
        final int vao = GLSMVertexInput.glGenVertexArrays();
        GLSMVertexInput.glBindVertexArray(vao);
        GLSMVertexInput.glVertexAttribIFormat(0, 4, GL11.GL_UNSIGNED_SHORT, 0);
        GLSMVertexInput.glVertexAttribBinding(0, 0);
        GLSMVertexInput.glEnableVertexAttribArray(0);
        GLSMVertexInput.glVertexAttribFormat(1, 4, GL11.GL_UNSIGNED_BYTE, true, 8);
        GLSMVertexInput.glVertexAttribBinding(1, 0);
        GLSMVertexInput.glEnableVertexAttribArray(1);
        GLSMVertexInput.glVertexAttribIFormat(2, 4, GL11.GL_UNSIGNED_BYTE, 12);
        GLSMVertexInput.glVertexAttribBinding(2, 0);
        GLSMVertexInput.glEnableVertexAttribArray(2);
        GLSMVertexInput.glBindVertexArray(0);
        final int left = separateFormatQuad(0, 32767, 255, 0, 0);
        final int right = separateFormatQuad(32768, 65535, 0, 255, 255);
        final int leftIndices = quadIndices(GL11.GL_UNSIGNED_INT);
        final int rightIndices = quadIndices(GL11.GL_UNSIGNED_SHORT);
        try {
            GLSMPrograms.glUseProgram(program);
            GLSMVertexInput.glBindVertexArray(vao);
            drawSeparateFormat(left, leftIndices, GL11.GL_UNSIGNED_INT);
            drawSeparateFormat(right, rightIndices, GL11.GL_UNSIGNED_SHORT);
            GLSMVertexInput.glBindVertexArray(0);

            final int[] target = GlsmSdlHeadlessRig.readTarget();
            final int row = GlsmSdlHeadlessRig.SIZE / 2 * GlsmSdlHeadlessRig.SIZE;
            assertEquals(GlsmSdlHeadlessRig.RED, target[row + GlsmSdlHeadlessRig.SIZE / 4], "the first buffer draws the left half");
            assertEquals(0xFF00FFFF, target[row + GlsmSdlHeadlessRig.SIZE * 3 / 4], "the second buffer draws the right half with its integer attrib");
        } finally {
            GLSMPrograms.glUseProgram(0);
            GLSMVertexInput.glDeleteVertexArrays(vao);
            GLSMBuffers.glDeleteBuffers(left);
            GLSMBuffers.glDeleteBuffers(right);
            GLSMBuffers.glDeleteBuffers(leftIndices);
            GLSMBuffers.glDeleteBuffers(rightIndices);
            GLSMPrograms.glDeleteProgram(program);
        }
    }

    private static final String CURRENT_UINT_VERT = """
        #version 330 core
        layout(location = 3) in uvec4 a_Meta;
        flat out uvec4 v_Meta;
        void main() {
            const vec2 corners[6] = vec2[](vec2(-1.0, -1.0), vec2(1.0, -1.0), vec2(1.0, 1.0), vec2(-1.0, -1.0), vec2(1.0, 1.0), vec2(-1.0, 1.0));
            v_Meta = a_Meta;
            gl_Position = vec4(corners[gl_VertexID], 0.0, 1.0);
        }
        """;

    private static final String CURRENT_UINT_FRAG = """
        #version 330 core
        flat in uvec4 v_Meta;
        out vec4 fragColor;
        void main() { fragColor = vec4(v_Meta) / 255.0; }
        """;

    @Test
    void disabledIntegerAttribReadsItsCurrentValue() {
        GlsmSdlHeadlessRig.bindTarget();
        GlsmSdlHeadlessRig.clearTo(0.0f, 0.0f, 0.0f, 1.0f);
        final int program = GlTestSupport.program(CURRENT_UINT_VERT, CURRENT_UINT_FRAG);
        final int vao = GLSMVertexInput.glGenVertexArrays();
        try {
            GLSMPrograms.glUseProgram(program);
            GLSMVertexInput.glBindVertexArray(vao);
            GLSMVertexInput.glDisableVertexAttribArray(3);
            GLSMCurrentAttribs.glVertexAttribI4ui(3, 255, 0, 255, 255);
            GLSMDraws.glDrawArrays(GL11.GL_TRIANGLES, 0, 6);
            GLSMVertexInput.glBindVertexArray(0);

            GlsmSdlHeadlessRig.assertUniform(GlsmSdlHeadlessRig.readTarget(), 0xFFFF00FF, "the shader must see the raw uvec4 current value");
        } finally {
            GLSMCurrentAttribs.glVertexAttrib4f(3, 0.0f, 0.0f, 0.0f, 1.0f);
            GLSMPrograms.glUseProgram(0);
            GLSMVertexInput.glDeleteVertexArrays(vao);
            GLSMPrograms.glDeleteProgram(program);
        }
    }

    private static final String POSITION_VERT = """
        #version 330 core
        layout(location = 0) in vec2 a_Pos;
        void main() { gl_Position = vec4(a_Pos, 0.0, 1.0); }
        """;

    private static final int WHITE = 0xFFFFFFFF;
    private static final float HALF = 0.5f;
    private static final float PIXEL_CENTER_EDGE = 0.484375f;
    private static final float[] SQUARE = {-HALF, -HALF, HALF, -HALF, HALF, HALF, -HALF, HALF};
    private static final float[] LADDER = {-0.75f, -HALF, -0.75f, HALF, 0.0f, -HALF, 0.0f, HALF, 0.75f, -HALF, 0.75f, HALF};

    private static ByteBuffer indexBytes(int type, int... values) {
        final int size = GLTypes.sizeBytes(type);
        final ByteBuffer data = BufferUtils.createByteBuffer(values.length * size).order(ByteOrder.nativeOrder());
        for (int value : values) {
            if (size == 1) data.put((byte) value); else if (size == 2) data.putShort((short) value); else data.putInt(value);
        }
        return data.flip();
    }

    private static int[] drawPositions(float[] positions, int mode, int count, ByteBuffer indices, int indexType, long offset) {
        return drawPositions(positions, mode, count, indices, indexType, offset, () -> GLSMBuffers.glBufferData(GL15.GL_ELEMENT_ARRAY_BUFFER, indices, GL15.GL_STATIC_DRAW));
    }

    private static int[] drawPositions(float[] positions, int mode, int count, ByteBuffer indices, int indexType, long offset, Runnable indexUpload) {
        GlsmSdlHeadlessRig.bindTarget();
        GlsmSdlHeadlessRig.clearTo(0.0f, 0.0f, 0.0f, 1.0f);
        final int program = GlTestSupport.program(POSITION_VERT, WHITE_FRAG);
        final int vao = GLSMVertexInput.glGenVertexArrays();
        final int vbo = GLSMBuffers.glGenBuffers();
        final int ebo = indices == null ? 0 : GLSMBuffers.glGenBuffers();
        try {
            GLSMPrograms.glUseProgram(program);
            GLSMVertexInput.glBindVertexArray(vao);
            GLSMBuffers.glBindBuffer(GL15.GL_ARRAY_BUFFER, vbo);
            GLSMBuffers.glBufferData(GL15.GL_ARRAY_BUFFER, BufferUtils.createFloatBuffer(positions.length).put(positions).flip(), GL15.GL_STATIC_DRAW);
            GLSMVertexInput.glVertexAttribPointer(0, 2, GL11.GL_FLOAT, false, 0, 0L);
            GLSMVertexInput.glEnableVertexAttribArray(0);
            if (indices == null) {
                GLSMDraws.glDrawArrays(mode, 0, count);
            } else {
                GLSMBuffers.glBindBuffer(GL15.GL_ELEMENT_ARRAY_BUFFER, ebo);
                indexUpload.run();
                GLSMDraws.glDrawElements(mode, count, indexType, offset);
            }
            assertEquals(GL11.GL_NO_ERROR, GLSMQueries.glGetError(), "the draw must raise no GL error");
            return GlsmSdlHeadlessRig.readTarget();
        } finally {
            GLSMVertexInput.glBindVertexArray(0);
            GLSMBuffers.glBindBuffer(GL15.GL_ARRAY_BUFFER, 0);
            GLSMPrograms.glUseProgram(0);
            GLSMVertexInput.glDeleteVertexArrays(vao);
            GLSMBuffers.glDeleteBuffers(vbo);
            if (ebo != 0) GLSMBuffers.glDeleteBuffers(ebo);
            GLSMPrograms.glDeleteProgram(program);
        }
    }

    private static void assertLit(int[] pixels, String what, int... xy) {
        for (int i = 0; i < xy.length; i += 2) GlsmSdlHeadlessRig.assertPixel(pixels, GlsmSdlHeadlessRig.SIZE, xy[i], xy[i + 1], WHITE, what);
    }

    private static void assertDark(int[] pixels, String what, int... xy) {
        for (int i = 0; i < xy.length; i += 2) GlsmSdlHeadlessRig.assertPixel(pixels, GlsmSdlHeadlessRig.SIZE, xy[i], xy[i + 1], GlsmSdlHeadlessRig.BLACK, what);
    }

    private static void assertFilledSquare(int[] pixels, String what) {
        assertLit(pixels, what + " corners and center", 20, 20, 44, 20, 20, 44, 44, 44, 32, 32);
        assertDark(pixels, what + " outside", 4, 4, 60, 60, 4, 60, 60, 4);
    }

    @Test
    void lineLoopClosesBackToItsFirstVertex() {
        final float e = PIXEL_CENTER_EDGE;
        final int[] pixels = drawPositions(new float[] {-e, -e, e, -e, e, e, -e, e}, GL11.GL_LINE_LOOP, 4, null, 0, 0L);

        assertLit(pixels, "line loop closing edge", 16, 24, 16, 32, 16, 40);
        assertLit(pixels, "line loop explicit edges", 24, 16, 32, 16, 47, 32, 32, 47);
        assertDark(pixels, "line loop interior", 32, 32, 24, 24);
    }

    @Test
    void indexedTriangleFanFillsItsQuad() {
        assertFilledSquare(drawPositions(SQUARE, GL11.GL_TRIANGLE_FAN, 4, indexBytes(GL11.GL_UNSIGNED_SHORT, 0, 1, 2, 3), GL11.GL_UNSIGNED_SHORT, 0L), "indexed fan");
    }

    @Test
    void indexedQuadStripFillsBothQuads() {
        final int[] pixels = drawPositions(LADDER, GL11.GL_QUAD_STRIP, 6, indexBytes(GL11.GL_UNSIGNED_SHORT, 0, 1, 2, 3, 4, 5), GL11.GL_UNSIGNED_SHORT, 0L);

        assertLit(pixels, "quad strip first quad", 12, 20, 12, 44, 28, 20, 28, 44);
        assertLit(pixels, "quad strip second quad", 36, 20, 36, 44, 52, 20, 52, 44);
        assertDark(pixels, "quad strip outside", 4, 32, 60, 32, 32, 4, 32, 60);
    }

    private static final float[] TWO_QUADS = {-0.75f, -0.5f, -0.25f, -0.5f, -0.25f, 0.5f, -0.75f, 0.5f, 0.25f, -0.5f, 0.75f, -0.5f, 0.75f, 0.5f, 0.25f, 0.5f};
    private static final int BRIDGE_VERTEX = 8;
    // Vertex 8 is high on the right: drawn without the restart cut, fan triangle (0, 8, 4) covers the gap probes.
    private static final float[] TWO_QUADS_AND_BRIDGE = plusVertex(TWO_QUADS, 0.75f, 0.9f);

    private static void assertTwoQuads(int[] pixels, String label) {
        assertLit(pixels, label + " A", 10, 18, 22, 18, 10, 46, 22, 46, 16, 32);
        assertLit(pixels, label + " B", 42, 18, 54, 18, 42, 46, 54, 46, 48, 32);
        assertDark(pixels, label + " gap", 28, 32, 32, 32, 35, 32, 37, 32, 32, 20, 32, 44);
    }

    @Test
    void primitiveRestartSplitsIndexedTriangleFans() {
        GLSMEnable.glEnable(GL31.GL_PRIMITIVE_RESTART);
        GLSMDraws.glPrimitiveRestartIndex(BRIDGE_VERTEX);
        final int[] pixels;
        try {
            pixels = drawPositions(TWO_QUADS_AND_BRIDGE, GL11.GL_TRIANGLE_FAN, 9, indexBytes(GL11.GL_UNSIGNED_SHORT, 0, 1, 2, 3, BRIDGE_VERTEX, 4, 5, 6, 7), GL11.GL_UNSIGNED_SHORT, 0L);
        } finally {
            GLSMEnable.glDisable(GL31.GL_PRIMITIVE_RESTART);
            GLSMDraws.glPrimitiveRestartIndex(0);
        }

        assertTwoQuads(pixels, "restart fan");
    }

    private static final Map<String, Consumer<ByteBuffer>> SPLIT_INDEX_UPLOADS = Map.of(
        "two halves of an empty store", indices -> {
            final int half = Integer.BYTES * 6;
            GLSMBuffers.glBufferData(GL15.GL_ELEMENT_ARRAY_BUFFER, indices.capacity(), GL15.GL_STATIC_DRAW);
            GLSMBuffers.glBufferSubData(GL15.GL_ELEMENT_ARRAY_BUFFER, 0, slice(indices, 0, half));
            GLSMBuffers.glBufferSubData(GL15.GL_ELEMENT_ARRAY_BUFFER, half, slice(indices, half, indices.capacity()));
        },
        "re-upload while restart is off", indices -> {
            GLSMBuffers.glBufferData(GL15.GL_ELEMENT_ARRAY_BUFFER, indices, GL15.GL_STATIC_DRAW);
            GLSMEnable.glDisable(GL31.GL_PRIMITIVE_RESTART);
            GLSMBuffers.glBufferData(GL15.GL_ELEMENT_ARRAY_BUFFER, indices, GL15.GL_STATIC_DRAW);
            GLSMEnable.glEnable(GL31.GL_PRIMITIVE_RESTART);
        },
        "write through the array target", indices -> {
            GLSMBuffers.glBufferData(GL15.GL_ELEMENT_ARRAY_BUFFER, indexBytes(GL11.GL_UNSIGNED_INT, new int[indices.capacity() / Integer.BYTES]), GL15.GL_STATIC_DRAW);
            GLSMBuffers.glBindBuffer(GL15.GL_ARRAY_BUFFER, GLSMQueries.glGetInteger(GL15.GL_ELEMENT_ARRAY_BUFFER_BINDING));
            GLSMBuffers.glBufferSubData(GL15.GL_ARRAY_BUFFER, 0, indices);
        },
        "invalidating map of the first half", indices -> {
            final int half = Integer.BYTES * 6;
            GLSMBuffers.glBufferData(GL15.GL_ELEMENT_ARRAY_BUFFER, indices.capacity(), GL15.GL_STATIC_DRAW);
            writeMapped(GL15.GL_ELEMENT_ARRAY_BUFFER, 0, slice(indices, 0, half), GL30.GL_MAP_INVALIDATE_BUFFER_BIT);
            writeMapped(GL15.GL_ELEMENT_ARRAY_BUFFER, half, slice(indices, half, indices.capacity()), 0);
        },
        "map through the unpack target", indices -> {
            GLSMBuffers.glBufferData(GL15.GL_ELEMENT_ARRAY_BUFFER, indices.capacity(), GL15.GL_STATIC_DRAW);
            GLSMBuffers.glBindBuffer(GL21.GL_PIXEL_UNPACK_BUFFER, GLSMQueries.glGetInteger(GL15.GL_ELEMENT_ARRAY_BUFFER_BINDING));
            writeMapped(GL21.GL_PIXEL_UNPACK_BUFFER, 0, indices, 0);
            GLSMBuffers.glBindBuffer(GL21.GL_PIXEL_UNPACK_BUFFER, 0);
        },
        "re-upload by name", indices -> {
            GLSMBuffers.glBufferData(GL15.GL_ELEMENT_ARRAY_BUFFER, indices, GL15.GL_STATIC_DRAW);
            GLSMBuffers.glNamedBufferData(GLSMQueries.glGetInteger(GL15.GL_ELEMENT_ARRAY_BUFFER_BINDING), indices, GL15.GL_STATIC_DRAW);
        },
        "empty store by name, then a write", indices -> {
            GLSMBuffers.glBufferData(GL15.GL_ELEMENT_ARRAY_BUFFER, indices, GL15.GL_STATIC_DRAW);
            GLSMBuffers.glNamedBufferData(GLSMQueries.glGetInteger(GL15.GL_ELEMENT_ARRAY_BUFFER_BINDING), (long) indices.capacity(), GL15.GL_STATIC_DRAW);
            GLSMBuffers.glBufferSubData(GL15.GL_ELEMENT_ARRAY_BUFFER, 0, slice(indices, 0, Integer.BYTES * 6));
            GLSMBuffers.glBufferSubData(GL15.GL_ELEMENT_ARRAY_BUFFER, Integer.BYTES * 6, slice(indices, Integer.BYTES * 6, indices.capacity()));
        });

    private static void writeMapped(int target, long offset, ByteBuffer data, int extraAccess) {
        GLSMBuffers.glMapBufferRange(target, offset, data.remaining(), GL30.GL_MAP_WRITE_BIT | extraAccess).put(data.duplicate());
        GLSMBuffers.glUnmapBuffer(target);
    }

    @Test
    void readPixelsIntoAnIndexBufferReplacesItsShadow() {
        final int buffer = GLSMBuffers.glGenBuffers();
        GLSMEnable.glEnable(GL31.GL_PRIMITIVE_RESTART);
        try {
            GLSMBuffers.glBindBuffer(GL15.GL_ELEMENT_ARRAY_BUFFER, buffer);
            GLSMBuffers.glBufferData(GL15.GL_ELEMENT_ARRAY_BUFFER, indexBytes(GL11.GL_UNSIGNED_INT, 7), GL15.GL_STATIC_DRAW);
            GLSMBlend.glClearColor(1f, 1f, 1f, 1f);
            GLSMFramebuffer.glClear(GL11.GL_COLOR_BUFFER_BIT);
            GLSMBuffers.glBindBuffer(GL21.GL_PIXEL_PACK_BUFFER, buffer);
            GLSMFramebuffer.glReadPixels(0, 0, 1, 1, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, 0L);
            GLSMBuffers.glBindBuffer(GL21.GL_PIXEL_PACK_BUFFER, 0);
            final ByteBuffer read = BufferUtils.createByteBuffer(Integer.BYTES);
            GLSMBuffers.glGetBufferSubData(GL15.GL_ELEMENT_ARRAY_BUFFER, 0, read);
            assertEquals(-1, read.getInt(0));
        } finally {
            GLSMBuffers.glBindBuffer(GL21.GL_PIXEL_PACK_BUFFER, 0);
            GLSMBuffers.glBindBuffer(GL15.GL_ELEMENT_ARRAY_BUFFER, 0);
            GLSMBuffers.glDeleteBuffers(buffer);
            GLSMEnable.glDisable(GL31.GL_PRIMITIVE_RESTART);
        }
    }

    private static ByteBuffer slice(ByteBuffer data, int from, int to) {
        return data.duplicate().position(from).limit(to).slice();
    }

    private static Set<String> splitIndexUploads() {
        return new TreeSet<>(SPLIT_INDEX_UPLOADS.keySet());
    }

    @ParameterizedTest
    @MethodSource("splitIndexUploads")
    void primitiveRestartSplitsIndicesUploadedAs(String upload) {
        final ByteBuffer indices = indexBytes(GL11.GL_UNSIGNED_INT, 0, 1, 2, BRIDGE_VERTEX, 0, 2, 3, 4, 5, 6, 4, 6, 7);
        GLSMEnable.glEnable(GL31.GL_PRIMITIVE_RESTART);
        GLSMDraws.glPrimitiveRestartIndex(BRIDGE_VERTEX);
        final int[] pixels;
        try {
            pixels = drawPositions(TWO_QUADS_AND_BRIDGE, GL11.GL_TRIANGLES, 13, indices, GL11.GL_UNSIGNED_INT, 0L, () -> SPLIT_INDEX_UPLOADS.get(upload).accept(indices));
        } finally {
            GLSMEnable.glDisable(GL31.GL_PRIMITIVE_RESTART);
            GLSMDraws.glPrimitiveRestartIndex(0);
        }

        assertTwoQuads(pixels, upload);
    }

    // Without the cut, (4, R, 4) is degenerate and shifts quad B's triangles so (4, 6, 7) is dropped.
    @ParameterizedTest
    @ValueSource(ints = {GL11.GL_UNSIGNED_BYTE, GL11.GL_UNSIGNED_SHORT})
    void fixedRestartIndexSplitsTriangleLists(int type) {
        final int r = type == GL11.GL_UNSIGNED_BYTE ? 0xFF : 0xFFFF;
        GLSMEnable.glEnable(GL43.GL_PRIMITIVE_RESTART_FIXED_INDEX);
        final int[] pixels;
        try {
            pixels = drawPositions(TWO_QUADS, GL11.GL_TRIANGLES, 14, indexBytes(type, 0, 1, 2, 0, 2, 3, 4, r, 4, 5, 6, 4, 6, 7), type, 0L);
        } finally {
            GLSMEnable.glDisable(GL43.GL_PRIMITIVE_RESTART_FIXED_INDEX);
        }

        assertTwoQuads(pixels, "fixed restart triangles");
    }

    @Test
    void convertedQuadArraysIgnoreAVariableRestartIndex() {
        GLSMEnable.glEnable(GL31.GL_PRIMITIVE_RESTART);
        GLSMDraws.glPrimitiveRestartIndex(2);
        final int[] pixels;
        try {
            pixels = drawPositions(TWO_QUADS, GL11.GL_QUADS, 8, null, 0, 0L);
        } finally {
            GLSMEnable.glDisable(GL31.GL_PRIMITIVE_RESTART);
            GLSMDraws.glPrimitiveRestartIndex(0);
        }

        assertTwoQuads(pixels, "restart-free quads");
    }

    @Test
    void unsignedByteIndexedTrianglesDraw() {
        assertFilledSquare(drawPositions(SQUARE, GL11.GL_TRIANGLES, 6, indexBytes(GL11.GL_UNSIGNED_BYTE, 0, 1, 2, 0, 2, 3), GL11.GL_UNSIGNED_BYTE, 0L), "ubyte indexed triangles");
    }

    @Test
    void misalignedIndexOffsetDrawsNothingAndRaisesNoError() {
        final int[] pixels = drawPositions(SQUARE, GL11.GL_TRIANGLES, 3, indexBytes(GL11.GL_UNSIGNED_SHORT, 0, 1, 2, 0, 2, 3), GL11.GL_UNSIGNED_SHORT, 1L);

        GlsmSdlHeadlessRig.assertUniform(pixels, GlsmSdlHeadlessRig.BLACK, "an offset that is not a multiple of the index size skips the draw");
    }

    private static final String FLAT_VERT = """
        #version 330 core
        layout(location = 0) in vec2 a_Pos;
        layout(location = 1) in vec4 a_Color;
        flat out vec4 v_Color;
        void main() {
            v_Color = a_Color;
            gl_Position = vec4(a_Pos, 0.0, 1.0);
        }
        """;

    private static final String FLAT_FRAG = """
        #version 330 core
        flat in vec4 v_Color;
        out vec4 fragColor;
        void main() { fragColor = v_Color; }
        """;

    private static final int YELLOW = 0xFFFFFF00;
    private static final int MAGENTA = 0xFFFF00FF;
    private static final int CYAN = 0xFF00FFFF;
    private static final int FLAT_STRIDE = 6 * Float.BYTES;

    private static int[] drawFlat(float[] positions, int[] colors, int mode, int count, ByteBuffer indices) {
        return drawFlat(positions, colors, indices, ebo -> {
            if (indices == null) GLSMDraws.glDrawArrays(mode, 0, count);
            else GLSMDraws.glDrawElements(mode, count, GL11.GL_UNSIGNED_SHORT, 0L);
        });
    }

    private static int[] drawFlat(float[] positions, int[] colors, ByteBuffer indices, IntConsumer draw) {
        final float[] interleaved = new float[colors.length * 6];
        for (int i = 0; i < colors.length; i++) {
            interleaved[i * 6] = positions[i * 2];
            interleaved[i * 6 + 1] = positions[i * 2 + 1];
            interleaved[i * 6 + 2] = ((colors[i] >> 16) & 0xFF) / 255.0f;
            interleaved[i * 6 + 3] = ((colors[i] >> 8) & 0xFF) / 255.0f;
            interleaved[i * 6 + 4] = (colors[i] & 0xFF) / 255.0f;
            interleaved[i * 6 + 5] = 1.0f;
        }
        GlsmSdlHeadlessRig.bindTarget();
        GlsmSdlHeadlessRig.clearTo(0.0f, 0.0f, 0.0f, 1.0f);
        final int program = GlTestSupport.program(FLAT_VERT, FLAT_FRAG);
        final int vao = GLSMVertexInput.glGenVertexArrays();
        final int vbo = GLSMBuffers.glGenBuffers();
        final int ebo = indices == null ? 0 : GLSMBuffers.glGenBuffers();
        try {
            GLSMPrograms.glUseProgram(program);
            GLSMVertexInput.glBindVertexArray(vao);
            GLSMBuffers.glBindBuffer(GL15.GL_ARRAY_BUFFER, vbo);
            GLSMBuffers.glBufferData(GL15.GL_ARRAY_BUFFER, BufferUtils.createFloatBuffer(interleaved.length).put(interleaved).flip(), GL15.GL_STATIC_DRAW);
            GLSMVertexInput.glVertexAttribPointer(0, 2, GL11.GL_FLOAT, false, FLAT_STRIDE, 0L);
            GLSMVertexInput.glEnableVertexAttribArray(0);
            GLSMVertexInput.glVertexAttribPointer(1, 4, GL11.GL_FLOAT, false, FLAT_STRIDE, 2L * Float.BYTES);
            GLSMVertexInput.glEnableVertexAttribArray(1);
            if (indices != null) {
                GLSMBuffers.glBindBuffer(GL15.GL_ELEMENT_ARRAY_BUFFER, ebo);
                GLSMBuffers.glBufferData(GL15.GL_ELEMENT_ARRAY_BUFFER, indices, GL15.GL_STATIC_DRAW);
            }
            draw.accept(ebo);
            assertEquals(GL11.GL_NO_ERROR, GLSMQueries.glGetError(), "the draw must raise no GL error");
            return GlsmSdlHeadlessRig.readTarget();
        } finally {
            GLSMVertexInput.glBindVertexArray(0);
            GLSMBuffers.glBindBuffer(GL15.GL_ARRAY_BUFFER, 0);
            GLSMPrograms.glUseProgram(0);
            GLSMVertexInput.glDeleteVertexArrays(vao);
            GLSMBuffers.glDeleteBuffers(vbo);
            if (ebo != 0) GLSMBuffers.glDeleteBuffers(ebo);
            GLSMPrograms.glDeleteProgram(program);
        }
    }

    private static void assertColorAt(int[] pixels, int expected, String what, int x) {
        GlsmSdlHeadlessRig.assertPixel(pixels, GlsmSdlHeadlessRig.SIZE, x, 31, expected, what);
        GlsmSdlHeadlessRig.assertPixel(pixels, GlsmSdlHeadlessRig.SIZE, x, 32, expected, what);
    }

    private static final float[] FLAT_TRIANGLE_POSITIONS = {
        -0.9f, -0.5f, -0.1f, -0.5f, -0.5f, 0.5f,
        0.1f, -0.5f, 0.9f, -0.5f, 0.5f, 0.5f
    };
    private static final int[] FLAT_TRIANGLE_COLORS = { GlsmSdlHeadlessRig.RED, GlsmSdlHeadlessRig.GREEN, GlsmSdlHeadlessRig.BLUE, YELLOW, CYAN, MAGENTA };
    private static final int FLAT_RESTART_VERTEX = 6;
    // Vertex 6 sits on vertex 5: drawn without the restart cut, (6, 3, 4) covers the second triangle with CYAN, not MAGENTA.
    private static final float[] FLAT_TRIANGLE_POSITIONS_AND_RESTART = plusVertex(FLAT_TRIANGLE_POSITIONS, 0.5f, 0.5f);
    private static final int[] FLAT_TRIANGLE_COLORS_AND_RESTART = plusColor(FLAT_TRIANGLE_COLORS, YELLOW);

    private static float[] plusVertex(float[] positions, float x, float y) {
        final float[] out = Arrays.copyOf(positions, positions.length + 2);
        out[positions.length] = x;
        out[positions.length + 1] = y;
        return out;
    }

    private static int[] plusColor(int[] colors, int color) {
        final int[] out = Arrays.copyOf(colors, colors.length + 1);
        out[colors.length] = color;
        return out;
    }

    @Test
    void flatVaryingTakesTheLastVertexOfArraysTrianglesByDefault() {
        final int[] pixels = drawFlat(FLAT_TRIANGLE_POSITIONS, FLAT_TRIANGLE_COLORS, GL11.GL_TRIANGLES, 6, null);

        assertColorAt(pixels, GlsmSdlHeadlessRig.BLUE, "first triangle provoking vertex", 16);
        assertColorAt(pixels, MAGENTA, "second triangle provoking vertex", 48);
    }

    @Test
    void flatVaryingTakesTheFirstVertexOfArraysTrianglesWhenSwitched() {
        GLSMDraws.glProvokingVertex(GL32.GL_FIRST_VERTEX_CONVENTION);
        final int[] pixels;
        try {
            pixels = drawFlat(FLAT_TRIANGLE_POSITIONS, FLAT_TRIANGLE_COLORS, GL11.GL_TRIANGLES, 6, null);
        } finally {
            GLSMDraws.glProvokingVertex(GL32.GL_LAST_VERTEX_CONVENTION);
        }

        assertColorAt(pixels, GlsmSdlHeadlessRig.RED, "first triangle provoking vertex", 16);
        assertColorAt(pixels, YELLOW, "second triangle provoking vertex", 48);
    }

    @Test
    void flatVaryingTakesTheLastVertexOfIndexedTrianglesSharingVertices() {
        final float[] positions = { -0.9f, -0.5f, -0.1f, -0.5f, -0.5f, 0.5f, 0.7f, 0.0f };
        final int[] colors = { GlsmSdlHeadlessRig.RED, GlsmSdlHeadlessRig.GREEN, GlsmSdlHeadlessRig.BLUE, YELLOW };
        final int[] pixels = drawFlat(positions, colors, GL11.GL_TRIANGLES, 6, indexBytes(GL11.GL_UNSIGNED_SHORT, 0, 1, 2, 2, 1, 3));

        assertColorAt(pixels, GlsmSdlHeadlessRig.BLUE, "first indexed triangle provoking vertex", 16);
        assertColorAt(pixels, YELLOW, "second indexed triangle provoking vertex", 36);
    }

    private static void assertTwoFlatTriangles(int[] pixels, int left, int right) {
        assertColorAt(pixels, left, "first triangle provoking vertex", 16);
        assertColorAt(pixels, right, "second triangle provoking vertex", 48);
    }

    @ParameterizedTest
    @ValueSource(strings = {"unchanged", "subdata", "respecified"})
    void warmConvertedStripsDrawFromTheIndexBufferCopy(String rewrite) {
        final int[] order = rewrite.equals("unchanged") ? REWRITE_ORDERS[0] : REWRITE_ORDERS[1];
        final long[] readback = new long[1];
        final int[] pixels = drawFlat(FLAT_TRIANGLE_POSITIONS, FLAT_TRIANGLE_COLORS, indexBytes(GL11.GL_UNSIGNED_SHORT, REWRITE_ORDERS[0]), ebo -> {
            GLSMDraws.glDrawElements(GL11.GL_TRIANGLE_STRIP, 3, GL11.GL_UNSIGNED_SHORT, 0L);
            if (rewrite.equals("subdata")) GLSMBuffers.glBufferSubData(GL15.GL_ELEMENT_ARRAY_BUFFER, 0L, indexBytes(GL11.GL_UNSIGNED_SHORT, order));
            if (rewrite.equals("respecified")) GLSMBuffers.glBufferData(GL15.GL_ELEMENT_ARRAY_BUFFER, indexBytes(GL11.GL_UNSIGNED_SHORT, order), GL15.GL_STATIC_DRAW);
            GlsmSdlHeadlessRig.clearTo(0.0f, 0.0f, 0.0f, 1.0f);
            final long before = GLSMDraws.convertReadbackBytes;
            GLSMDraws.glDrawElements(GL11.GL_TRIANGLE_STRIP, 3, GL11.GL_UNSIGNED_SHORT, 0L);
            GLSMDraws.glDrawElements(GL11.GL_TRIANGLE_STRIP, 3, GL11.GL_UNSIGNED_SHORT, 3L * Short.BYTES);
            readback[0] = GLSMDraws.convertReadbackBytes - before;
        });

        assertEquals(0L, readback[0], "warm converted strip draws must not read the index buffer back");
        assertTwoFlatTriangles(pixels, FLAT_TRIANGLE_COLORS[order[2]], FLAT_TRIANGLE_COLORS[order[5]]);
    }

    private static final int[][] REWRITE_ORDERS = {
        { 0, 1, 2, 3, 4, 5 }, { 2, 0, 1, 5, 3, 4 }, { 1, 2, 0, 4, 5, 3 }, { 0, 1, 2, 5, 3, 4 }, { 1, 2, 0, 3, 4, 5 }
    };

    private interface IndexWriter {
        void write(ByteBuffer indices);
    }

    private static void assertTwinFollowsRewrites(IndexWriter writer) {
        drawFlat(FLAT_TRIANGLE_POSITIONS, FLAT_TRIANGLE_COLORS, indexBytes(GL11.GL_UNSIGNED_SHORT, REWRITE_ORDERS[0]), ebo -> {
            for (int i = 0; i < REWRITE_ORDERS.length; i++) {
                final int[] order = REWRITE_ORDERS[i];
                GlsmSdlHeadlessRig.beginFrame();
                GlsmSdlHeadlessRig.bindTarget();
                writer.write(indexBytes(GL11.GL_UNSIGNED_SHORT, order));
                GlsmSdlHeadlessRig.clearTo(0.0f, 0.0f, 0.0f, 1.0f);
                final long before = GLSMDraws.convertReadbackBytes;
                GLSMDraws.glDrawElements(GL11.GL_TRIANGLES, 6, GL11.GL_UNSIGNED_SHORT, 0L);
                final long delta = GLSMDraws.convertReadbackBytes - before;
                if (i > 0) assertEquals(0L, delta, "rewrite " + i + " must not read the index buffer back");
                assertEquals(GL11.GL_NO_ERROR, GLSMQueries.glGetError(), "rewrite " + i + " must raise no GL error");
                assertTwoFlatTriangles(GlsmSdlHeadlessRig.readTarget(), FLAT_TRIANGLE_COLORS[order[2]], FLAT_TRIANGLE_COLORS[order[5]]);
            }
        });
    }

    @Test
    void twinFollowsStagingCopies() {
        final int staging = GLSMBuffers.glGenBuffers();
        try {
            GLSMBuffers.glBindBuffer(GL31.GL_COPY_READ_BUFFER, staging);
            final int size = 6 * Short.BYTES;
            GLSMBuffers.glBufferStorage(GL31.GL_COPY_READ_BUFFER, size, GL44.GL_MAP_WRITE_BIT | GL44.GL_MAP_PERSISTENT_BIT | GL44.GL_MAP_COHERENT_BIT);
            final ByteBuffer mapping = GLSMBuffers.glMapBufferRange(GL31.GL_COPY_READ_BUFFER, 0L, size,
                GL44.GL_MAP_WRITE_BIT | GL44.GL_MAP_PERSISTENT_BIT | GL44.GL_MAP_COHERENT_BIT);
            assertNotNull(mapping, "persistent staging map");
            assertTwinFollowsRewrites(indices -> {
                mapping.put(0, indices, 0, size);
                GLSMBuffers.glCopyBufferSubData(GL31.GL_COPY_READ_BUFFER, GL15.GL_ELEMENT_ARRAY_BUFFER, 0L, 0L, size);
            });
        } finally {
            GLSMBuffers.glUnmapBuffer(GL31.GL_COPY_READ_BUFFER);
            GLSMBuffers.glBindBuffer(GL31.GL_COPY_READ_BUFFER, 0);
            GLSMBuffers.glDeleteBuffers(staging);
        }
    }

    @Test
    void twinFollowsArenaResizeWithoutReadback() {
        final int[] order = REWRITE_ORDERS[1];
        final int half = order.length / 2 * Short.BYTES;
        final int resized = GLSMBuffers.glGenBuffers();
        try {
            final long[] readback = new long[1];
            final int[] pixels = drawFlat(FLAT_TRIANGLE_POSITIONS, FLAT_TRIANGLE_COLORS, indexBytes(GL11.GL_UNSIGNED_SHORT, order), ebo -> {
                GLSMDraws.glDrawElements(GL11.GL_TRIANGLES, 6, GL11.GL_UNSIGNED_SHORT, 0L);
                GLSMBuffers.glBindBuffer(GL31.GL_COPY_WRITE_BUFFER, resized);
                GLSMBuffers.glBufferData(GL31.GL_COPY_WRITE_BUFFER, 4L * half, GL15.GL_STATIC_DRAW);
                GLSMBuffers.glCopyBufferSubData(GL15.GL_ELEMENT_ARRAY_BUFFER, GL31.GL_COPY_WRITE_BUFFER, 0L, 0L, half);
                GLSMBuffers.glCopyBufferSubData(GL15.GL_ELEMENT_ARRAY_BUFFER, GL31.GL_COPY_WRITE_BUFFER, half, half, half);
                GLSMBuffers.glBindBuffer(GL31.GL_COPY_WRITE_BUFFER, 0);
                GLSMBuffers.glBindBuffer(GL15.GL_ELEMENT_ARRAY_BUFFER, resized);
                GlsmSdlHeadlessRig.clearTo(0.0f, 0.0f, 0.0f, 1.0f);
                final long before = GLSMDraws.convertReadbackBytes;
                GLSMDraws.glDrawElements(GL11.GL_TRIANGLES, 6, GL11.GL_UNSIGNED_SHORT, 0L);
                readback[0] = GLSMDraws.convertReadbackBytes - before;
            });

            assertTwoFlatTriangles(pixels, FLAT_TRIANGLE_COLORS[order[2]], FLAT_TRIANGLE_COLORS[order[5]]);
            assertEquals(0L, readback[0], "segments copied out of a twinned index buffer must not read the new buffer back");
        } finally {
            GLSMBuffers.glDeleteBuffers(resized);
        }
    }

    @Test
    void indexBufferUploadedAfterAConversionDrawsWithoutReadback() {
        final int[] order = REWRITE_ORDERS[1];
        final int second = GLSMBuffers.glGenBuffers();
        final long[] readback = new long[1];
        try {
            final int[] pixels = drawFlat(FLAT_TRIANGLE_POSITIONS, FLAT_TRIANGLE_COLORS, indexBytes(GL11.GL_UNSIGNED_SHORT, REWRITE_ORDERS[0]), ebo -> {
                GLSMDraws.glDrawElements(GL11.GL_TRIANGLES, 6, GL11.GL_UNSIGNED_SHORT, 0L);
                GLSMBuffers.glBindBuffer(GL15.GL_ELEMENT_ARRAY_BUFFER, second);
                GLSMBuffers.glBufferData(GL15.GL_ELEMENT_ARRAY_BUFFER, indexBytes(GL11.GL_UNSIGNED_SHORT, order), GL15.GL_STATIC_DRAW);
                GlsmSdlHeadlessRig.clearTo(0.0f, 0.0f, 0.0f, 1.0f);
                final long before = GLSMDraws.convertReadbackBytes;
                GLSMDraws.glDrawElements(GL11.GL_TRIANGLES, 6, GL11.GL_UNSIGNED_SHORT, 0L);
                readback[0] = GLSMDraws.convertReadbackBytes - before;
            });

            assertTwoFlatTriangles(pixels, FLAT_TRIANGLE_COLORS[order[2]], FLAT_TRIANGLE_COLORS[order[5]]);
            assertEquals(0L, readback[0], "the first draw must not read the index buffer back");
        } finally {
            GLSMBuffers.glDeleteBuffers(second);
        }
    }

    private static int[] drawCopyTarget(ByteBuffer initial, ByteBuffer respecified) {
        final int[] order = REWRITE_ORDERS[1];
        final int half = order.length / 2 * Short.BYTES;
        final int target = GLSMBuffers.glGenBuffers();
        try {
            return drawFlat(FLAT_TRIANGLE_POSITIONS, FLAT_TRIANGLE_COLORS, indexBytes(GL11.GL_UNSIGNED_SHORT, order), ebo -> {
                GLSMDraws.glDrawElements(GL11.GL_TRIANGLES, 6, GL11.GL_UNSIGNED_SHORT, 0L);
                GLSMBuffers.glBindBuffer(GL31.GL_COPY_WRITE_BUFFER, target);
                if (initial == null) GLSMBuffers.glBufferData(GL31.GL_COPY_WRITE_BUFFER, 2L * half, GL15.GL_STATIC_DRAW);
                else GLSMBuffers.glBufferData(GL31.GL_COPY_WRITE_BUFFER, initial, GL15.GL_STATIC_DRAW);
                GLSMBuffers.glCopyBufferSubData(GL15.GL_ELEMENT_ARRAY_BUFFER, GL31.GL_COPY_WRITE_BUFFER, 0L, 0L, half);
                if (respecified != null) GLSMBuffers.glBufferData(GL31.GL_COPY_WRITE_BUFFER, respecified, GL15.GL_STATIC_DRAW);
                GLSMBuffers.glBindBuffer(GL31.GL_COPY_WRITE_BUFFER, 0);
                GLSMBuffers.glBindBuffer(GL15.GL_ELEMENT_ARRAY_BUFFER, target);
                GlsmSdlHeadlessRig.clearTo(0.0f, 0.0f, 0.0f, 1.0f);
                GLSMDraws.glDrawElements(GL11.GL_TRIANGLES, 6, GL11.GL_UNSIGNED_SHORT, 0L);
            });
        } finally {
            GLSMBuffers.glDeleteBuffers(target);
        }
    }

    @Test
    void copyIntoAnIndexBufferWithDataKeepsItsOtherIndices() {
        final int[] pixels = drawCopyTarget(indexBytes(GL11.GL_UNSIGNED_SHORT, REWRITE_ORDERS[2]), null);

        assertTwoFlatTriangles(pixels, FLAT_TRIANGLE_COLORS[REWRITE_ORDERS[1][2]], FLAT_TRIANGLE_COLORS[REWRITE_ORDERS[2][5]]);
    }

    @Test
    void copyTargetRespecifiedBeforeItsFirstDrawDrawsItsNewIndices() {
        final int[] pixels = drawCopyTarget(null, indexBytes(GL11.GL_UNSIGNED_SHORT, REWRITE_ORDERS[3]));

        assertTwoFlatTriangles(pixels, FLAT_TRIANGLE_COLORS[REWRITE_ORDERS[3][2]], FLAT_TRIANGLE_COLORS[REWRITE_ORDERS[3][5]]);
    }

    @Test
    void twinFollowsSubDataWithoutReadback() {
        assertTwinFollowsRewrites(indices -> GLSMBuffers.glBufferSubData(GL15.GL_ELEMENT_ARRAY_BUFFER, 0L, indices));
    }

    @Test
    void twinFollowsOrphanedRewrites() {
        assertTwinFollowsRewrites(indices -> {
            GLSMBuffers.glBufferData(GL15.GL_ELEMENT_ARRAY_BUFFER, (long) indices.remaining(), GL15.GL_DYNAMIC_DRAW);
            GLSMBuffers.glBufferSubData(GL15.GL_ELEMENT_ARRAY_BUFFER, 0L, indices);
        });
    }

    @ParameterizedTest
    @ValueSource(ints = {0, 6})
    void twinFollowsExplicitFlushMaps(int mapOffset) {
        assertTwinFollowsRewrites(indices -> {
            final int size = indices.remaining();
            if (mapOffset > 0) GLSMBuffers.glBufferSubData(GL15.GL_ELEMENT_ARRAY_BUFFER, 0L, indices.slice(0, mapOffset));
            final ByteBuffer mapping = GLSMBuffers.glMapBufferRange(GL15.GL_ELEMENT_ARRAY_BUFFER, mapOffset, size - mapOffset,
                GL30.GL_MAP_WRITE_BIT | GL30.GL_MAP_FLUSH_EXPLICIT_BIT);
            assertNotNull(mapping, "explicit-flush map");
            mapping.put(0, indices, mapOffset, size - mapOffset);
            GLSMBuffers.glFlushMappedBufferRange(GL15.GL_ELEMENT_ARRAY_BUFFER, 0L, size - mapOffset);
            GLSMBuffers.glUnmapBuffer(GL15.GL_ELEMENT_ARRAY_BUFFER);
        });
    }

    private static void stageSegment(ByteBuffer ring, int ringOffset, long segmentOffset, int[] order) {
        final ByteBuffer indices = indexBytes(GL11.GL_UNSIGNED_INT, order);
        final int size = indices.remaining();
        ring.put(ringOffset, indices, 0, size);
        GLSMBuffers.glFlushMappedBufferRange(GL31.GL_COPY_READ_BUFFER, ringOffset, size);
        GLSMBuffers.glCopyBufferSubData(GL31.GL_COPY_READ_BUFFER, GL31.GL_COPY_WRITE_BUFFER, ringOffset, segmentOffset, size);
    }

    @Test
    void flatVaryingIndirectTrianglesFromAStagedSegmentOffTheTriangleGrid() {
        final int staging = GLSMBuffers.glGenBuffers();
        final int commands = GLSMBuffers.glGenBuffers();
        final int ringSize = 64;
        try {
            GLSMBuffers.glBindBuffer(GL15.GL_ARRAY_BUFFER, staging);
            GLSMBuffers.glBufferStorage(GL15.GL_ARRAY_BUFFER, ringSize, GL44.GL_MAP_PERSISTENT_BIT | GL44.GL_CLIENT_STORAGE_BIT | GL30.GL_MAP_WRITE_BIT);
            final ByteBuffer ring = GLSMBuffers.glMapBufferRange(GL15.GL_ARRAY_BUFFER, 0L, ringSize,
                GL44.GL_MAP_PERSISTENT_BIT | GL30.GL_MAP_INVALIDATE_BUFFER_BIT | GL30.GL_MAP_WRITE_BIT | GL30.GL_MAP_FLUSH_EXPLICIT_BIT);
            assertNotNull(ring, "persistent staging ring map");
            GLSMBuffers.glBindBuffer(GL15.GL_ARRAY_BUFFER, 0);
            final IntBuffer data = BufferUtils.createIntBuffer(5);
            data.put(new int[] { 6, 1, 1, 0, 0 }).flip();
            GLSMBuffers.glBindBuffer(GL40.GL_DRAW_INDIRECT_BUFFER, commands);
            GLSMBuffers.glBufferData(GL40.GL_DRAW_INDIRECT_BUFFER, data, GL15.GL_STATIC_DRAW);
            final int[] order = REWRITE_ORDERS[1];
            final long[] readback = new long[1];
            final int[] pixels = drawFlat(FLAT_TRIANGLE_POSITIONS, FLAT_TRIANGLE_COLORS, indexBytes(GL11.GL_UNSIGNED_INT, 0, 0, 0, 0, 0, 0, 0), ebo -> {
                GLSMBuffers.glBindBuffer(GL31.GL_COPY_READ_BUFFER, staging);
                GLSMBuffers.glBindBuffer(GL31.GL_COPY_WRITE_BUFFER, ebo);
                stageSegment(ring, 0, Integer.BYTES, REWRITE_ORDERS[0]);
                GLSMDraws.glMultiDrawElementsIndirect(GL11.GL_TRIANGLES, GL11.GL_UNSIGNED_INT, 0L, 1, 0);
                stageSegment(ring, 6 * Integer.BYTES, Integer.BYTES, order);
                GlsmSdlHeadlessRig.clearTo(0.0f, 0.0f, 0.0f, 1.0f);
                final long before = GLSMDraws.convertReadbackBytes;
                GLSMDraws.glMultiDrawElementsIndirect(GL11.GL_TRIANGLES, GL11.GL_UNSIGNED_INT, 0L, 1, 0);
                readback[0] = GLSMDraws.convertReadbackBytes - before;
                GLSMBuffers.glBindBuffer(GL31.GL_COPY_WRITE_BUFFER, 0);
            });

            assertTwoFlatTriangles(pixels, FLAT_TRIANGLE_COLORS[order[2]], FLAT_TRIANGLE_COLORS[order[5]]);
            assertEquals(0L, readback[0], "a staged rewrite of a segment off the triangle grid must not read back on the next indirect draw");
        } finally {
            GLSMBuffers.glBindBuffer(GL40.GL_DRAW_INDIRECT_BUFFER, 0);
            GLSMBuffers.glBindBuffer(GL31.GL_COPY_READ_BUFFER, staging);
            GLSMBuffers.glUnmapBuffer(GL31.GL_COPY_READ_BUFFER);
            GLSMBuffers.glBindBuffer(GL31.GL_COPY_READ_BUFFER, 0);
            GLSMBuffers.glDeleteBuffers(commands);
            GLSMBuffers.glDeleteBuffers(staging);
        }
    }

    @Test
    void flatVaryingIndirectCountTrianglesFromTwinReadBackOnlyTheCount() {
        final int commands = GLSMBuffers.glGenBuffers();
        final int parameters = GLSMBuffers.glGenBuffers();
        try {
            final IntBuffer data = BufferUtils.createIntBuffer(10);
            data.put(new int[] { 3, 1, 0, 0, 0, 3, 1, 3, 0, 0 }).flip();
            GLSMBuffers.glBindBuffer(GL40.GL_DRAW_INDIRECT_BUFFER, commands);
            GLSMBuffers.glBufferData(GL40.GL_DRAW_INDIRECT_BUFFER, data, GL15.GL_STATIC_DRAW);
            final IntBuffer count = BufferUtils.createIntBuffer(1);
            count.put(2).flip();
            GLSMBuffers.glBindBuffer(GL46.GL_PARAMETER_BUFFER, parameters);
            GLSMBuffers.glBufferData(GL46.GL_PARAMETER_BUFFER, count, GL15.GL_STATIC_DRAW);
            final long[] before = new long[1];
            final long[] after = new long[1];
            final int[] error = new int[1];
            final int[] pixels = drawFlat(FLAT_TRIANGLE_POSITIONS, FLAT_TRIANGLE_COLORS, indexBytes(GL11.GL_UNSIGNED_SHORT, 0, 1, 2, 3, 4, 5), ebo -> {
                GLSMDraws.glMultiDrawElementsIndirectCount(GL11.GL_TRIANGLES, GL11.GL_UNSIGNED_SHORT, 0L, 0L, 2, 0);
                GlsmSdlHeadlessRig.clearTo(0.0f, 0.0f, 0.0f, 1.0f);
                before[0] = GLSMDraws.convertReadbackBytes;
                GLSMDraws.glMultiDrawElementsIndirectCount(GL11.GL_TRIANGLES, GL11.GL_UNSIGNED_SHORT, 0L, 0L, 2, 0);
                after[0] = GLSMDraws.convertReadbackBytes;
                error[0] = GLSMQueries.glGetError();
            });

            assertTrue(after[0] - before[0] <= Integer.BYTES, "a warm indirect-count draw may read back only the count");
            assertEquals(GL11.GL_NO_ERROR, error[0], "indirect-count draw must raise no GL error");
            assertTwoFlatTriangles(pixels, GlsmSdlHeadlessRig.BLUE, MAGENTA);
        } finally {
            GLSMBuffers.glBindBuffer(GL46.GL_PARAMETER_BUFFER, 0);
            GLSMBuffers.glBindBuffer(GL40.GL_DRAW_INDIRECT_BUFFER, 0);
            GLSMBuffers.glDeleteBuffers(parameters);
            GLSMBuffers.glDeleteBuffers(commands);
        }
    }

    private static IntBuffer words(int... values) {
        return BufferUtils.createIntBuffer(values.length).put(values).flip();
    }

    private static long warmIndirectReadback(int[] commandWords, ByteBuffer indices, int type, Runnable beforeWarmDraw, int left, int right) {
        final int commands = GLSMBuffers.glGenBuffers();
        try {
            GLSMBuffers.glBindBuffer(GL40.GL_DRAW_INDIRECT_BUFFER, commands);
            GLSMBuffers.glBufferData(GL40.GL_DRAW_INDIRECT_BUFFER, words(commandWords), GL15.GL_STATIC_DRAW);
            final long[] readback = new long[1];
            final int[] pixels = drawFlat(FLAT_TRIANGLE_POSITIONS, FLAT_TRIANGLE_COLORS, indices, ebo -> {
                GLSMDraws.glMultiDrawElementsIndirect(GL11.GL_TRIANGLES, type, 0L, 2, 0);
                beforeWarmDraw.run();
                GlsmSdlHeadlessRig.clearTo(0.0f, 0.0f, 0.0f, 1.0f);
                final long before = GLSMDraws.convertReadbackBytes;
                GLSMDraws.glMultiDrawElementsIndirect(GL11.GL_TRIANGLES, type, 0L, 2, 0);
                readback[0] = GLSMDraws.convertReadbackBytes - before;
            });
            assertTwoFlatTriangles(pixels, left, right);
            return readback[0];
        } finally {
            GLSMBuffers.glBindBuffer(GL40.GL_DRAW_INDIRECT_BUFFER, 0);
            GLSMBuffers.glDeleteBuffers(commands);
        }
    }

    @Test
    void flatVaryingIndirectTrianglesFromTwinDoNotReadBack() {
        final long readback = warmIndirectReadback(new int[] { 3, 1, 0, 0, 0, 3, 1, 3, 0, 0 }, indexBytes(GL11.GL_UNSIGNED_SHORT, 0, 1, 2, 3, 4, 5), GL11.GL_UNSIGNED_SHORT, () -> {}, GlsmSdlHeadlessRig.BLUE, MAGENTA);

        assertEquals(0L, readback, "a warm indirect draw must not read the index or command buffer back");
    }

    @Test
    void mixedPhaseMultiDrawIndirect() {
        final long readback = warmIndirectReadback(new int[] { 3, 1, 1, 0, 0, 3, 1, 5, 0, 0 },
            indexBytes(GL11.GL_UNSIGNED_INT, 0, 0, 1, 2, 0, 3, 4, 5), GL11.GL_UNSIGNED_INT, () -> {}, GlsmSdlHeadlessRig.BLUE, MAGENTA);

        assertEquals(0L, readback, "commands starting on different phases must draw from one twin without reading back");
    }

    @Test
    void commandsRewrittenWithSubDataFollow() {
        final long readback = warmIndirectReadback(new int[] { 3, 1, 0, 0, 0, 3, 1, 3, 0, 0 },
            indexBytes(GL11.GL_UNSIGNED_SHORT, 0, 1, 2, 3, 4, 5, 2, 0, 1, 5, 3, 4), GL11.GL_UNSIGNED_SHORT,
            () -> GLSMBuffers.glBufferSubData(GL40.GL_DRAW_INDIRECT_BUFFER, 0L, words(3, 1, 6, 0, 0, 3, 1, 9, 0, 0)), GlsmSdlHeadlessRig.GREEN, CYAN);

        assertEquals(0L, readback, "commands rewritten with glBufferSubData must not read back on the next draw");
    }

    @ParameterizedTest
    @ValueSource(ints = {1, 2})
    void flatVaryingIsCorrectWhenTheIndexOffsetIsNotATriangleBoundary(int skipped) {
        final int[] padded = new int[skipped + 6];
        for (int i = 0; i < 6; i++) padded[skipped + i] = i;
        final int[] pixels = drawFlat(FLAT_TRIANGLE_POSITIONS, FLAT_TRIANGLE_COLORS, indexBytes(GL11.GL_UNSIGNED_SHORT, padded),
            ebo -> GLSMDraws.glDrawElements(GL11.GL_TRIANGLES, 6, GL11.GL_UNSIGNED_SHORT, (long) skipped * Short.BYTES));

        assertTwoFlatTriangles(pixels, GlsmSdlHeadlessRig.BLUE, MAGENTA);
    }

    @Test
    void flatVaryingIsCorrectWhenTheIndexBufferIsAlsoBoundAsShaderStorage() {
        final int[] pixels;
        try {
            pixels = drawFlat(FLAT_TRIANGLE_POSITIONS, FLAT_TRIANGLE_COLORS, indexBytes(GL11.GL_UNSIGNED_SHORT, 0, 1, 2, 3, 4, 5), ebo -> {
                GLSMBuffers.glBindBufferBase(GL43.GL_SHADER_STORAGE_BUFFER, 0, ebo);
                GLSMDraws.glDrawElements(GL11.GL_TRIANGLES, 6, GL11.GL_UNSIGNED_SHORT, 0L);
            });
        } finally {
            GLSMBuffers.glBindBufferBase(GL43.GL_SHADER_STORAGE_BUFFER, 0, 0);
        }

        assertTwoFlatTriangles(pixels, GlsmSdlHeadlessRig.BLUE, MAGENTA);
    }

    @Test
    void flatVaryingIsCorrectForIndexedTrianglesSplitByPrimitiveRestart() {
        GLSMEnable.glEnable(GL31.GL_PRIMITIVE_RESTART);
        GLSMDraws.glPrimitiveRestartIndex(FLAT_RESTART_VERTEX);
        final int[] pixels;
        try {
            pixels = drawFlat(FLAT_TRIANGLE_POSITIONS_AND_RESTART, FLAT_TRIANGLE_COLORS_AND_RESTART, indexBytes(GL11.GL_UNSIGNED_SHORT, 0, 1, 2, FLAT_RESTART_VERTEX, 3, 4, 5),
                ebo -> GLSMDraws.glDrawElements(GL11.GL_TRIANGLES, 7, GL11.GL_UNSIGNED_SHORT, 0L));
        } finally {
            GLSMEnable.glDisable(GL31.GL_PRIMITIVE_RESTART);
            GLSMDraws.glPrimitiveRestartIndex(0);
        }

        assertTwoFlatTriangles(pixels, GlsmSdlHeadlessRig.BLUE, MAGENTA);
    }

    @Test
    void flatVaryingIsCorrectForUnsignedByteIndexedTriangles() {
        final int[] pixels = drawFlat(FLAT_TRIANGLE_POSITIONS, FLAT_TRIANGLE_COLORS, indexBytes(GL11.GL_UNSIGNED_BYTE, 0, 1, 2, 3, 4, 5),
            ebo -> GLSMDraws.glDrawElements(GL11.GL_TRIANGLES, 6, GL11.GL_UNSIGNED_BYTE, 0L));

        assertTwoFlatTriangles(pixels, GlsmSdlHeadlessRig.BLUE, MAGENTA);
    }

    @Test
    void flatVaryingTakesTheLastVertexOfEachTriangleStripTriangle() {
        final float[] positions = { -0.8f, -0.5f, -0.4f, 0.5f, 0.0f, -0.5f, 0.4f, 0.5f };
        final int[] colors = { GlsmSdlHeadlessRig.RED, GlsmSdlHeadlessRig.GREEN, GlsmSdlHeadlessRig.BLUE, YELLOW };
        final int[] pixels = drawFlat(positions, colors, GL11.GL_TRIANGLE_STRIP, 4, null);

        assertColorAt(pixels, GlsmSdlHeadlessRig.BLUE, "strip triangle 0 provoking vertex", 19);
        assertColorAt(pixels, YELLOW, "strip triangle 1 provoking vertex", 32);
    }

    @Test
    void flatVaryingTakesTheLastVertexOfEachLine() {
        final float left = -0.484375f;
        final float right = 0.515625f;
        final float[] positions = { left, -0.5f, left, 0.5f, right, -0.5f, right, 0.5f };
        final int[] colors = { GlsmSdlHeadlessRig.RED, GlsmSdlHeadlessRig.GREEN, GlsmSdlHeadlessRig.BLUE, YELLOW };
        GLSMRasterizer.glLineWidth(1.0f);
        final int[] pixels = drawFlat(positions, colors, GL11.GL_LINES, 4, null);

        assertColorAt(pixels, GlsmSdlHeadlessRig.GREEN, "first line provoking vertex", 16);
        assertColorAt(pixels, YELLOW, "second line provoking vertex", 48);
    }

    @Test
    void readPixelsSeesPriorDraw() {
        GlsmSdlHeadlessRig.bindTarget();
        GlsmSdlHeadlessRig.clearTo(0.0f, 0.0f, 0.0f, 1.0f);
        GlsmSdlHeadlessRig.solidQuad(1.0f, 0.0f, 0.0f);

        final ByteBuffer pixel = BufferUtils.createByteBuffer(4);
        GLSMFramebuffer.glReadPixels(
            GlsmSdlHeadlessRig.SIZE / 2, GlsmSdlHeadlessRig.SIZE / 2, 1, 1,
            GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, pixel);

        assertEquals(0xFF, pixel.get(0) & 0xFF);
        assertEquals(0x00, pixel.get(1) & 0xFF);
        assertEquals(0x00, pixel.get(2) & 0xFF);
        assertEquals(0xFF, pixel.get(3) & 0xFF);
    }

    @Test
    void screenCaptureSeesUserFramebuffer() {
        final int texture = GlsmSdlHeadlessRig.newNearestTexture();
        GLSMTextures.glTexImage2D(GL11.GL_TEXTURE_2D, 0, GL11.GL_RGBA8, SRC_W, SRC_H, 0, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, (ByteBuffer) null);
        final int framebuffer = GlsmSdlHeadlessRig.fboWithColor(texture, 0);
        GlTestSupport.fillQuadrants(SRC_W, SRC_H);
        final ScreenCapture capture = GLSMFramebuffer.createScreenCapture(CAPTURE_W, CAPTURE_H);
        try {
            assertTrue(capture.begin(framebuffer, SRC_W, SRC_H, 7L), "capture was not recorded");
            GlsmSdlHeadlessRig.endFrame();
            GlsmSdlHeadlessRig.beginFrame();
            awaitPoll(capture);
            assertEquals(7L, capture.tag());
            GlTestSupport.assertQuadrantsBottomUp(capture.address(), CAPTURE_W, CAPTURE_H);
            capture.release();

            final long texture0 = Reflect.<long[]>get(capture, "textures")[0];
            final long transferBuffer0 = Reflect.<long[]>get(capture, "transferBuffers")[0];
            assertNotEquals(0L, texture0, "slot 0 was never created");
            assertNotEquals(0L, transferBuffer0, "slot 0 was never created");
            capture.delete();
            GlsmSdlHeadlessRig.endFrame();
            GlsmSdlHeadlessRig.beginFrame();
            assertNotLive(texture0, "liveTextureHandles");
            assertNotLive(transferBuffer0, "liveTransferBufferHandles");
        } finally {
            capture.delete();
            GLSMFramebuffer.glBindFramebuffer(GL30.GL_FRAMEBUFFER, 0);
            GLSMFramebuffer.glDeleteFramebuffers(framebuffer);
            GLSMTextures.glDeleteTextures(texture);
        }
    }

    private static void assertNotLive(long handle, String field) {
        final LongOpenHashSet live = Reflect.get(GlsmSdlHeadlessRig.resourceManager(), field);
        assertFalse(live.contains(handle), field + " still holds capture handle " + handle + " after delete");
    }

    @Test
    void deleteSyncBeforeSubmitIsNotResurrected() {
        final long sync = GLSMBuffers.glFenceSync(GL32.GL_SYNC_GPU_COMMANDS_COMPLETE, 0);
        GLSMBuffers.glDeleteSync(sync);
        GlsmSdlHeadlessRig.endFrame();
        GlsmSdlHeadlessRig.beginFrame();

        final FenceTracker fences = Reflect.get(BackendManager.RENDER_BACKEND, "fenceTracker");
        final Long2LongOpenHashMap fenceMap = Reflect.get(fences, "fenceMap");
        assertFalse(fenceMap.containsKey(sync), "a sync deleted before its submit must not be bound to the frame fence afterwards");
    }

    private static void awaitPoll(ScreenCapture capture) {
        final long deadline = System.nanoTime() + 5_000_000_000L;
        while (!capture.poll()) {
            assertTrue(System.nanoTime() < deadline, "capture did not complete within 5 s");
            LockSupport.parkNanos(1_000_000L);
        }
    }

    @Test
    void streamReadCopyServesWithoutAppFence() {
        GlsmSdlHeadlessRig.endFrame();
        final StreamReadCopy copy = streamReadCopy(false);
        assertTrue(hasShadow(copy.dst()), "copy into a GL_STREAM_READ buffer must take the shadow path");
        final ReadbackShadows shadows = Reflect.get(BackendManager.RENDER_BACKEND, "readbackShadows");
        assertNotEquals(0L, SdlReflect.readbackSlotSync(shadows, copy.dst(), 0), "the shadow download must carry a fence");

        final ByteBuffer read = BufferUtils.createByteBuffer(COPY_BYTES);
        GLSMBuffers.glGetBufferSubData(GL31.GL_COPY_WRITE_BUFFER, 0, read);

        assertBytes(copy.data(), read, "glGetBufferSubData right after the copy");
        assertEquals(0L, SdlReflect.readbackSlotSync(shadows, copy.dst(), 0), "the read must be served from the shadow, which consumes its fence");
        GLSMBuffers.glDeleteBuffers(copy.src());
        GLSMBuffers.glDeleteBuffers(copy.dst());
    }

    @Test
    void streamReadShadowSkippedWhileBoundAsSsbo() {
        GlsmSdlHeadlessRig.endFrame();
        final StreamReadCopy copy = streamReadCopy(true);
        assertFalse(hasShadow(copy.dst()), "a destination bound as an SSBO can be written by the GPU, so it must not be shadowed");

        final ByteBuffer read = BufferUtils.createByteBuffer(COPY_BYTES);
        GLSMBuffers.glGetBufferSubData(GL31.GL_COPY_WRITE_BUFFER, 0, read);
        assertBytes(copy.data(), read, "glGetBufferSubData of an SSBO-bound copy destination");
        GLSMBuffers.glBindBufferBase(GL43.GL_SHADER_STORAGE_BUFFER, 3, 0);
        GLSMBuffers.glDeleteBuffers(copy.src());
        GLSMBuffers.glDeleteBuffers(copy.dst());
    }

    @Test
    void streamReadCopyVisibleToMapAndGpu() {
        GlsmSdlHeadlessRig.endFrame();
        final StreamReadCopy copy = streamReadCopy(false);

        final ByteBuffer mapped = GLSMBuffers.glMapBufferRange(GL31.GL_COPY_WRITE_BUFFER, 0, COPY_BYTES, GL30.GL_MAP_READ_BIT);
        assertNotNull(mapped, "glMapBufferRange returned null");
        assertBytes(copy.data(), mapped, "glMapBufferRange READ of the copy destination");
        GLSMBuffers.glUnmapBuffer(GL31.GL_COPY_WRITE_BUFFER);

        final int third = GLSMBuffers.glGenBuffers();
        GLSMBuffers.glBindBuffer(GL31.GL_COPY_READ_BUFFER, copy.dst());
        GLSMBuffers.glBindBuffer(GL31.GL_COPY_WRITE_BUFFER, third);
        GLSMBuffers.glBufferData(GL31.GL_COPY_WRITE_BUFFER, COPY_BYTES, GL15.GL_DYNAMIC_DRAW);
        GLSMBuffers.glCopyBufferSubData(GL31.GL_COPY_READ_BUFFER, GL31.GL_COPY_WRITE_BUFFER, 0, 0, COPY_BYTES);

        final ByteBuffer read = BufferUtils.createByteBuffer(COPY_BYTES);
        GLSMBuffers.glGetBufferSubData(GL31.GL_COPY_WRITE_BUFFER, 0, read);
        assertBytes(copy.data(), read, "GPU copy out of the copy destination");

        GLSMBuffers.glDeleteBuffers(third);
        GLSMBuffers.glDeleteBuffers(copy.src());
        GLSMBuffers.glDeleteBuffers(copy.dst());
    }

    @Test
    void streamReadShadowDroppedOnSubData() {
        GlsmSdlHeadlessRig.endFrame();
        final StreamReadCopy copy = streamReadCopy(false);

        final ByteBuffer other = BufferUtils.createByteBuffer(COPY_BYTES);
        for (int i = 0; i < COPY_BYTES; i++) other.put(i, (byte) (0xA0 ^ i));
        GLSMBuffers.glBufferSubData(GL31.GL_COPY_WRITE_BUFFER, 0, other);

        final ByteBuffer read = BufferUtils.createByteBuffer(COPY_BYTES);
        GLSMBuffers.glGetBufferSubData(GL31.GL_COPY_WRITE_BUFFER, 0, read);

        assertBytes(other, read, "glGetBufferSubData after glBufferSubData over the copy");
        GLSMBuffers.glDeleteBuffers(copy.src());
        GLSMBuffers.glDeleteBuffers(copy.dst());
    }

    @Test
    void streamReadShadowServesOnlyDownloadedBytes() {
        GlsmSdlHeadlessRig.endFrame();
        final StreamReadCopy copy = streamReadCopy(false);
        final int half = COPY_BYTES / 2;
        final int quarter = COPY_BYTES / 4;

        final ByteBuffer tail = BufferUtils.createByteBuffer(half);
        for (int i = 0; i < half; i++) tail.put(i, (byte) (0x50 + i));
        GLSMBuffers.glBufferSubData(GL31.GL_COPY_WRITE_BUFFER, half, tail);

        final ByteBuffer head = BufferUtils.createByteBuffer(quarter);
        for (int i = 0; i < quarter; i++) head.put(i, (byte) (0xC0 + i));
        final int src2 = copyIntoWriteBuffer(head);
        assertEquals(quarter, shadowCapacity(copy.dst()), "the first download may still be running, so the second needs its own buffer");

        final ByteBuffer read = BufferUtils.createByteBuffer(COPY_BYTES);
        GLSMBuffers.glGetBufferSubData(GL31.GL_COPY_WRITE_BUFFER, 0, read);

        for (int i = 0; i < COPY_BYTES; i++) {
            final byte expected = i < quarter ? head.get(i) : i < half ? copy.data().get(i) : tail.get(i - half);
            assertEquals(expected, read.get(i), "byte " + i + " after a shorter copy reused a larger shadow");
        }
        GLSMBuffers.glDeleteBuffers(src2);
        GLSMBuffers.glDeleteBuffers(copy.src());
        GLSMBuffers.glDeleteBuffers(copy.dst());
    }

    @Test
    void streamReadShadowIsReusedOnceItsDownloadFinished() {
        GlsmSdlHeadlessRig.endFrame();
        final StreamReadCopy copy = streamReadCopy(false);
        GLSMBuffers.glBufferSubData(GL31.GL_COPY_WRITE_BUFFER, 0, copy.data());
        GlsmSdlHeadlessRig.beginFrame();
        GlsmSdlHeadlessRig.endFrame();
        BackendManager.RENDER_BACKEND.finish();
        final int src2 = copyIntoWriteBuffer(BufferUtils.createByteBuffer(COPY_BYTES / 4));
        assertEquals(COPY_BYTES, shadowCapacity(copy.dst()), "an idle transfer buffer that is large enough is kept");
        GLSMBuffers.glDeleteBuffers(src2);
        GLSMBuffers.glDeleteBuffers(copy.src());
        GLSMBuffers.glDeleteBuffers(copy.dst());
    }

    @Test
    void aFenceSurvivesAFrameThatEndsWithMipmapGeneration() {
        final int texture = GlsmSdlHeadlessRig.createSolidMipTexture(4, 1, GlsmSdlHeadlessRig.RED);
        GlsmSdlHeadlessRig.uploadSolidLevel(0, 4, GlsmSdlHeadlessRig.BLUE);
        final FenceTracker tracker = Reflect.get(BackendManager.RENDER_BACKEND, "fenceTracker");
        final long sync = tracker.fenceSync();
        try {
            GlsmSdlHeadlessRig.endFrame();
            GlsmSdlHeadlessRig.beginFrame();
            final Long2LongOpenHashMap fences = Reflect.get(tracker, "fenceMap");
            assertNotEquals(0L, fences.get(sync), "a sync with no fence reads as signaled while its commands still run");
        } finally {
            tracker.deleteSync(sync);
            GLSMTextures.glDeleteTextures(texture);
        }
    }

    @Test
    void anUploadAfterADrawThatWritesTheImageIsNotOverwritten() throws InterruptedException {
        final TransferThread installed = GlsmSdlHeadlessRig.installTransferThread();
        final int image = greenTexture(2);
        final int graphics = GlTestSupport.program(GlsmSdlHeadlessRig.FULLSCREEN_VERTEX, WHITE_FRAG);
        final int twin = computeProgram(REPLAY_ADD);
        final int sum = ssbo(2, 1);
        final int add = ssbo(3, 10);
        try {
            replayInto(graphics, twin, image);
            for (int frame = 0; frame < 2; frame++) {
                GlsmSdlHeadlessRig.endFrame();
                GlsmSdlHeadlessRig.beginFrame();
                GlsmSdlHeadlessRig.bindTarget();
                GLSMPrograms.glUseProgram(graphics);
                GLSMDraws.glDrawArrays(GL11.GL_TRIANGLES, 0, 3);
                GLSMPrograms.glUseProgram(0);
            }
            GLSMTextures.glBindTexture(GL11.GL_TEXTURE_2D, image);
            final ByteBuffer texels = BufferUtils.createByteBuffer(8);
            for (int i = 0; i < 2; i++) GlsmSdlHeadlessRig.putArgb(texels, i, GlsmSdlHeadlessRig.BLUE);
            GLSMTextures.glTexSubImage2D(GL11.GL_TEXTURE_2D, 0, 0, 0, 2, 1, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, texels);
            assertEquals(hexTexels(new int[] { GlsmSdlHeadlessRig.BLUE, GlsmSdlHeadlessRig.BLUE }), hexTexels(GlsmSdlHeadlessRig.readTextureLevel(image, 0)), "the upload comes after the draw's image write");
        } finally {
            BackendManager.RENDER_BACKEND.setVertexWriteReplay(graphics, null);
            GLSMFramebuffer.glBindFramebuffer(GL30.GL_FRAMEBUFFER, 0);
            deleteSsbos(sum, add);
            GLSMTextures.glDeleteTextures(image);
            GLSMPrograms.glDeleteProgram(twin);
            GLSMPrograms.glDeleteProgram(graphics);
            GlsmSdlHeadlessRig.removeTransferThread(installed);
        }
    }

    private static int copyIntoWriteBuffer(ByteBuffer data) {
        final int src = GLSMBuffers.glGenBuffers();
        GLSMBuffers.glBindBuffer(GL43.GL_SHADER_STORAGE_BUFFER, src);
        GLSMBuffers.glBufferData(GL43.GL_SHADER_STORAGE_BUFFER, data, GL15.GL_DYNAMIC_DRAW);
        GLSMBuffers.glBindBuffer(GL31.GL_COPY_READ_BUFFER, src);
        GLSMBuffers.glCopyBufferSubData(GL31.GL_COPY_READ_BUFFER, GL31.GL_COPY_WRITE_BUFFER, 0, 0, data.remaining());
        return src;
    }

    private static StreamReadCopy streamReadCopy(boolean dstBoundAsSsbo) {
        final ByteBuffer data = BufferUtils.createByteBuffer(COPY_BYTES);
        for (int i = 0; i < COPY_BYTES; i++) data.put(i, (byte) (i * 7 + 3));

        final int src = GLSMBuffers.glGenBuffers();
        GLSMBuffers.glBindBuffer(GL43.GL_SHADER_STORAGE_BUFFER, src);
        GLSMBuffers.glBufferData(GL43.GL_SHADER_STORAGE_BUFFER, data, GL15.GL_DYNAMIC_DRAW);

        final int dst = GLSMBuffers.glGenBuffers();
        GLSMBuffers.glBindBuffer(GL31.GL_COPY_READ_BUFFER, src);
        GLSMBuffers.glBindBuffer(GL31.GL_COPY_WRITE_BUFFER, dst);
        GLSMBuffers.glBufferData(GL31.GL_COPY_WRITE_BUFFER, COPY_BYTES, GL15.GL_STREAM_READ);
        if (dstBoundAsSsbo) GLSMBuffers.glBindBufferBase(GL43.GL_SHADER_STORAGE_BUFFER, 3, dst);
        GLSMBuffers.glCopyBufferSubData(GL31.GL_COPY_READ_BUFFER, GL31.GL_COPY_WRITE_BUFFER, 0, 0, COPY_BYTES);
        return new StreamReadCopy(src, dst, data);
    }

    private static int shadowCapacity(int glId) {
        final Int2ObjectOpenHashMap<Long2ObjectOpenHashMap<?>> shadows = Reflect.get(Reflect.get(BackendManager.RENDER_BACKEND, "readbackShadows"), "byBuffer");
        return Reflect.<Integer>get(shadows.get(glId).get(0L), "capacity");
    }

    private static boolean hasShadow(int glId) {
        final ReadbackShadows shadows = Reflect.get(BackendManager.RENDER_BACKEND, "readbackShadows");
        return shadows.hasSlotsFor(glId);
    }

    private static void assertBytes(ByteBuffer expected, ByteBuffer actual, String what) {
        for (int i = 0; i < COPY_BYTES; i++) {
            assertEquals(expected.get(i), actual.get(i), what + ": byte " + i);
        }
    }

    private static ByteBuffer solidTexture(int width, int height) {
        final ByteBuffer pixels = BufferUtils.createByteBuffer(width * height * 4);
        for (int i = 0; i < width * height; i++) {
            pixels.put((byte) R);
            pixels.put((byte) G);
            pixels.put((byte) B);
            pixels.put((byte) A);
        }
        return pixels.flip();
    }

    private static void assertPixels(ByteBuffer pixels, int count) {
        for (int i = 0; i < count; i++) {
            assertEquals(R, pixels.get(i * 4) & 0xFF, "red at pixel " + i);
            assertEquals(G, pixels.get(i * 4 + 1) & 0xFF, "green at pixel " + i);
            assertEquals(B, pixels.get(i * 4 + 2) & 0xFF, "blue at pixel " + i);
            assertEquals(A, pixels.get(i * 4 + 3) & 0xFF, "alpha at pixel " + i);
        }
    }
}
