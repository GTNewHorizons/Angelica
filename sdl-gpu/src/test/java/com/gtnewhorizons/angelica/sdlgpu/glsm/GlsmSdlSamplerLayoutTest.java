package com.gtnewhorizons.angelica.sdlgpu.glsm;

import com.gtnewhorizons.angelica.glsm.GLSMBlend;
import com.gtnewhorizons.angelica.glsm.GLSMBuffers;
import com.gtnewhorizons.angelica.glsm.GLSMDraws;
import com.gtnewhorizons.angelica.glsm.GLSMFramebuffer;
import com.gtnewhorizons.angelica.glsm.GLSMPrograms;
import com.gtnewhorizons.angelica.glsm.GLSMTextures;
import com.gtnewhorizons.angelica.glsm.GLSMVertexInput;
import com.gtnewhorizons.angelica.glsm.GlTestSupport;
import com.gtnewhorizons.angelica.glsm.backend.BackendManager;
import com.gtnewhorizons.angelica.glsm.backend.VertexWriteReplaySetup;
import com.gtnewhorizons.angelica.glsm.testutil.Reflect;
import com.gtnewhorizons.angelica.sdlgpu.SDLGPUGate;
import com.gtnewhorizons.angelica.sdlgpu.SdlTestRig;
import com.gtnewhorizons.angelica.sdlgpu.shader.ShaderManager;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL12;
import org.lwjgl.opengl.GL13;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL30;
import org.lwjgl.opengl.GL42;
import org.lwjgl.opengl.GL43;
import org.lwjgl.system.MemoryUtil;

import java.nio.ByteBuffer;
import java.util.Arrays;
import java.util.List;
import java.util.function.IntSupplier;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.lwjgl.sdl.SDLGPU.SDL_GPU_TEXTUREUSAGE_SAMPLER;

@Tag("glsm-sdl")
@ExtendWith(GlsmSdlFrameExtension.class)
class GlsmSdlSamplerLayoutTest {

    private static final int[] PATTERN = {0xFF102030, 0xFF405060, 0xFF708090, 0xFFA0B0C0};
    private static final int[] BLACK = {0xFF000000, 0xFF000000, 0xFF000000, 0xFF000000};
    private static final int[] OTHER = {0xFF0A0B0C, 0xFF0D0E0F, 0xFF101112, 0xFF131415};

    private static final String PING_PONG = """
        #version 430 core
        layout(local_size_x = 1, local_size_y = 1) in;
        uniform sampler2D samplerA;
        uniform sampler2D samplerB;
        writeonly uniform image2D imageA;
        writeonly uniform image2D imageB;
        uniform int mode;
        vec4 fetch(sampler2D s, ivec2 p) { return texelFetch(s, p, 0); }
        void main() {
            ivec2 p = ivec2(gl_GlobalInvocationID.xy);
            if (any(greaterThanEqual(p, textureSize(samplerA, 0)))) return;
            if (mode == 0) {
                imageStore(imageB, p, fetch(samplerA, p));
                imageStore(imageA, p, vec4(1.0) - texelFetch(samplerA, p, 0));
            } else {
                imageStore(imageA, p, fetch(samplerB, p));
                imageStore(imageB, p, vec4(1.0) - texelFetch(samplerB, p, 0));
            }
        }
        """;

    private static final String COPY = """
        #version 430 core
        layout(local_size_x = 1, local_size_y = 1) in;
        uniform sampler2D source;
        writeonly uniform image2D target;
        void main() {
            ivec2 p = ivec2(gl_GlobalInvocationID.xy);
            imageStore(target, p, %s);
        }
        """;

    private static final String REPLAY = """
        #version 430 core
        layout(local_size_x = 64) in;
        uniform sampler2D src;
        layout(binding = 0, rgba8) uniform image2D img;
        uniform ivec4 _vg_draw;
        uniform int _vg_invocationBase;
        void main() {
            if (_vg_invocationBase + int(gl_GlobalInvocationID.x) != 0) return;
            imageStore(img, ivec2(_vg_draw.x / 3, 1), texelFetch(src, ivec2(0), 0));
        }
        """;

    private static final String WHITE_FRAG = """
        #version 330 core
        out vec4 fragColor;
        void main() { fragColor = vec4(1.0); }
        """;

    private final int[] textures = new int[3];
    private int program;
    private int replayProgram;
    private int vao;

    @AfterEach
    void cleanUp() {
        GLSMPrograms.glUseProgram(0);
        GLSMVertexInput.glBindVertexArray(0);
        if (vao != 0) GLSMVertexInput.glDeleteVertexArrays(vao);
        for (int unit = 0; unit < 2; unit++) GLSMTextures.glBindImageTexture(unit, 0, 0, false, 0, GL15.GL_READ_WRITE, GL11.GL_RGBA8);
        for (int unit = 0; unit < textures.length; unit++) {
            GLSMTextures.glActiveTexture(GL13.GL_TEXTURE0 + unit);
            GLSMTextures.glBindTexture(GL11.GL_TEXTURE_2D, 0);
            GLSMTextures.glBindTexture(GL12.GL_TEXTURE_3D, 0);
        }
        GLSMTextures.glActiveTexture(GL13.GL_TEXTURE0);
        for (int i = 0; i < textures.length; i++) {
            if (textures[i] != 0) GLSMTextures.glDeleteTextures(textures[i]);
            textures[i] = 0;
        }
        if (program != 0) GLSMPrograms.glDeleteProgram(program);
        if (replayProgram != 0) GLSMPrograms.glDeleteProgram(replayProgram);
        program = 0;
        replayProgram = 0;
        vao = 0;
    }

    @Test
    void sampledStorageOnlyIntegerTextureIsPromotedToSamplerWithoutACopy() {
        final int texture = textures[0] = GLSMTextures.glGenTextures();
        GLSMTextures.glActiveTexture(GL13.GL_TEXTURE0);
        GLSMTextures.glBindTexture(GL12.GL_TEXTURE_3D, texture);
        GLSMTextures.glTexParameteri(GL12.GL_TEXTURE_3D, GL11.GL_TEXTURE_MIN_FILTER, GL11.GL_NEAREST);
        GLSMTextures.glTexParameteri(GL12.GL_TEXTURE_3D, GL11.GL_TEXTURE_MAG_FILTER, GL11.GL_NEAREST);
        final ByteBuffer texels = MemoryUtil.memAlloc(2 * 2 * 2 * 2);
        try {
            for (int i = 0; i < 8; i++) texels.putShort(i * 2, (short) 0x40C0);
            GLSMTextures.glTexImage3D(GL12.GL_TEXTURE_3D, 0, GL30.GL_R16UI, 2, 2, 2, 0, GL30.GL_RED_INTEGER, GL11.GL_UNSIGNED_SHORT, texels);
        } finally {
            MemoryUtil.memFree(texels);
        }
        final var rm = GlsmSdlHeadlessRig.resourceManager();
        assertEquals(0, rm.getTextureMeta(texture).usage() & SDL_GPU_TEXTUREUSAGE_SAMPLER, "integer textures start with storage usage only");

        program = GlTestSupport.program(GlsmSdlHeadlessRig.FULLSCREEN_VERTEX, """
            #version 330 core
            uniform usampler3D voxels;
            out vec4 fragColor;
            void main() {
                uint v = texelFetch(voxels, ivec3(1, 0, 1), 0).x;
                fragColor = vec4(float(v & 0xFFu) / 255.0, float(v >> 8u) / 255.0, 0.0, 1.0);
            }
            """);
        vao = GLSMVertexInput.glGenVertexArrays();
        GlsmSdlHeadlessRig.bindTarget();
        GLSMPrograms.glUseProgram(program);
        GLSMPrograms.glUniform1i(GLSMPrograms.glGetUniformLocation(program, "voxels"), 0);
        GLSMVertexInput.glBindVertexArray(vao);
        GLSMDraws.glDrawArrays(GL11.GL_TRIANGLES, 0, 3);
        GLSMPrograms.glUseProgram(0);
        assertEquals(Integer.toHexString(0xFFC04000), Integer.toHexString(GlsmSdlHeadlessRig.readTarget(GlsmSdlHeadlessRig.SIZE / 2, GlsmSdlHeadlessRig.SIZE / 2, 1, 1)[0]), "the sampled voxel value");

        final boolean sampler = (rm.getTextureMeta(texture).usage() & SDL_GPU_TEXTUREUSAGE_SAMPLER) != 0;
        if (SDLGPUGate.device().isVulkan()) {
            assertTrue(sampler, "Vulkan sampler descriptors need SAMPLER usage");
            final Long2ObjectOpenHashMap<?> copies = Reflect.get(Reflect.get(BackendManager.RENDER_BACKEND, "movedSamplerCopies"), "bySource");
            assertFalse(copies.containsKey(rm.getTextureHandle(texture)), "a plain sampler binding needs no storage-read copy");
        } else {
            assertFalse(sampler, "only Vulkan promotes sampled storage textures");
        }
    }

    @Test
    void textureSampledAndImageLoadedInOneDrawRefreshesItsCopyOncePerWrite() {
        final int texture = textures[0] = GlsmSdlHeadlessRig.newNearestTexture();
        uploadUint(0x8040);
        GLSMTextures.glBindImageTexture(0, texture, 0, false, 0, GL15.GL_READ_ONLY, GL30.GL_R32UI);
        program = GlTestSupport.program(GlsmSdlHeadlessRig.FULLSCREEN_VERTEX, """
            #version 430 core
            uniform usampler2D tex;
            layout(r32ui) readonly uniform uimage2D img;
            out vec4 fragColor;
            void main() {
                fragColor = vec4(float(texelFetch(tex, ivec2(0), 0).r & 0xFFu) / 255.0, float((imageLoad(img, ivec2(1)).r >> 8u) & 0xFFu) / 255.0, 0.0, 1.0);
            }
            """);
        vao = GLSMVertexInput.glGenVertexArrays();
        final int slot = shaderManager().getProgram(program).fragment.imageNames.indexOf("img");
        try (MovedSamplerProbe probe = new MovedSamplerProbe()) {
            assertEquals(Integer.toHexString(0xFF408000), Integer.toHexString(draw(1)), "the sampler and the image read the same texels");
            final long bound = SdlTestRig.contextState().lastFragStorageTex[slot];
            if (!SDLGPUGate.device().isVulkan()) {
                assertEquals(GlsmSdlHeadlessRig.resourceManager().getTextureHandle(texture), bound, "Metal and D3D12 bind the texture itself");
                return;
            }
            assertNotEquals(GlsmSdlHeadlessRig.resourceManager().getTextureHandle(texture), bound, "the texture slot reads a GRAPHICS_STORAGE_READ copy");
            probe.watchWrites(bound);

            GlsmSdlHeadlessRig.beginFrame();
            GLSMTextures.glActiveTexture(GL13.GL_TEXTURE0);
            GLSMTextures.glBindTexture(GL11.GL_TEXTURE_2D, texture);
            uploadUint(0x2010);
            assertEquals(Integer.toHexString(0xFF102000), Integer.toHexString(draw(2)), "both reads see the write");
            assertEquals(1, probe.writesTo(bound), "one write refreshes the copy once");
            assertEquals(bound, SdlTestRig.contextState().lastFragStorageTex[slot], "the copy is reused");

            GlsmSdlHeadlessRig.beginFrame();
            assertEquals(Integer.toHexString(0xFF102000), Integer.toHexString(draw(2)));
            assertEquals(1, probe.writesTo(bound), "unchanged content is not copied again");
        }
    }

    private static void uploadUint(int value) {
        final ByteBuffer texels = MemoryUtil.memAlloc(2 * 2 * 4);
        try {
            for (int i = 0; i < 4; i++) texels.putInt(i * 4, value);
            GLSMTextures.glTexImage2D(GL11.GL_TEXTURE_2D, 0, GL30.GL_R32UI, 2, 2, 0, GL30.GL_RED_INTEGER, GL11.GL_UNSIGNED_INT, texels);
        } finally {
            MemoryUtil.memFree(texels);
        }
    }

    private int draw(int draws) {
        GlsmSdlHeadlessRig.bindTarget();
        GLSMPrograms.glUseProgram(program);
        GLSMPrograms.glUniform1i(GLSMPrograms.glGetUniformLocation(program, "tex"), 0);
        GLSMPrograms.glUniform1i(GLSMPrograms.glGetUniformLocation(program, "img"), 0);
        GLSMTextures.glActiveTexture(GL13.GL_TEXTURE0);
        GLSMTextures.glBindTexture(GL11.GL_TEXTURE_2D, textures[0]);
        GLSMVertexInput.glBindVertexArray(vao);
        for (int i = 0; i < draws; i++) GLSMDraws.glDrawArrays(GL11.GL_TRIANGLES, 0, 3);
        GLSMPrograms.glUseProgram(0);
        return GlsmSdlHeadlessRig.readTarget(GlsmSdlHeadlessRig.SIZE / 2, GlsmSdlHeadlessRig.SIZE / 2, 1, 1)[0];
    }

    @Test
    void pingPongDispatchReadsTheTexturesItWritesThroughAVariantOnVulkan() {
        final int a = textures[0] = texture(PATTERN);
        final int b = textures[1] = texture(BLACK);
        program = computeProgram(PING_PONG);
        bindSampler(0, a);
        bindSampler(1, b);
        GLSMTextures.glBindImageTexture(0, a, 0, false, 0, GL15.GL_READ_WRITE, GL11.GL_RGBA8);
        GLSMTextures.glBindImageTexture(1, b, 0, false, 0, GL15.GL_READ_WRITE, GL11.GL_RGBA8);
        GLSMPrograms.glUseProgram(program);
        uniform("samplerA", 0);
        uniform("samplerB", 1);
        uniform("imageA", 0);
        uniform("imageB", 1);
        uniform("mode", 0);
        dispatch();

        final int[] inverted = new int[PATTERN.length];
        for (int i = 0; i < PATTERN.length; i++) inverted[i] = ~PATTERN[i];
        assertArrayEquals(PATTERN, GlsmSdlHeadlessRig.readTextureLevel(b, 0), () -> "B holds A's pre-dispatch texels: " + Arrays.toString(GlsmSdlHeadlessRig.readTextureLevel(b, 0)));
        assertArrayEquals(inverted, GlsmSdlHeadlessRig.readTextureLevel(a, 0), "A was read before each invocation overwrote its texel");

        final List<ShaderManager.ComputeAliasVariant> variants = shaderManager().getProgram(program).computeAliasVariants;
        if (SDLGPUGate.device().isVulkan()) {
            assertEquals(1, variants.size(), "both samplers alias their images under one key");
            assertNotEquals(0L, variants.get(0).pipeline, "the variant compiled");
            assertEquals(0, variants.get(0).bindingMap.samplerNames().length, "the variant binds neither aliased sampler");
        } else {
            assertTrue(variants.isEmpty(), "only Vulkan builds alias variants");
        }
    }

    @Test
    void samplerReadingAnotherTextureBuildsNoVariant() {
        final int c = textures[0] = texture(PATTERN);
        final int b = textures[1] = texture(BLACK);
        program = computeProgram(COPY.formatted("texelFetch(source, p, 0)"));
        bindSampler(2, c);
        GLSMTextures.glBindImageTexture(1, b, 0, false, 0, GL15.GL_READ_WRITE, GL11.GL_RGBA8);
        GLSMPrograms.glUseProgram(program);
        uniform("source", 2);
        uniform("target", 1);
        dispatch();
        assertArrayEquals(PATTERN, GlsmSdlHeadlessRig.readTextureLevel(b, 0));
        assertTrue(shaderManager().getProgram(program).computeAliasVariants.isEmpty(), "nothing aliases");
    }

    @Test
    void readonlyImageBoundReadWriteIsDispatched() {
        final int a = textures[0] = texture(PATTERN);
        final int b = textures[1] = texture(BLACK);
        program = computeProgram("""
            #version 430 core
            layout(local_size_x = 1, local_size_y = 1) in;
            layout(rgba8) readonly uniform image2D source;
            writeonly uniform image2D target;
            void main() {
                ivec2 p = ivec2(gl_GlobalInvocationID.xy);
                imageStore(target, p, imageLoad(source, p));
            }
            """);
        GLSMTextures.glBindImageTexture(0, a, 0, false, 0, GL15.GL_READ_WRITE, GL11.GL_RGBA8);
        GLSMTextures.glBindImageTexture(1, b, 0, false, 0, GL15.GL_READ_WRITE, GL11.GL_RGBA8);
        GLSMPrograms.glUseProgram(program);
        uniform("source", 0);
        uniform("target", 1);
        dispatch();
        assertArrayEquals(PATTERN, GlsmSdlHeadlessRig.readTextureLevel(b, 0), () -> Arrays.toString(GlsmSdlHeadlessRig.readTextureLevel(b, 0)));
    }

    @Test
    void rebindingTheImageUnitAwayFromTheSamplerDropsTheAlias() {
        copyAliasedThenUnaliased(() -> GLSMTextures.glBindImageTexture(0, textures[1], 0, false, 0, GL15.GL_READ_WRITE, GL11.GL_RGBA8));
    }

    @Test
    void repointingTheImageUniformAwayFromTheSamplerDropsTheAlias() {
        copyAliasedThenUnaliased(() -> uniform("target", 1));
    }

    private void copyAliasedThenUnaliased(Runnable unalias) {
        final int a = textures[0] = texture(PATTERN);
        final int b = textures[1] = texture(BLACK);
        program = computeProgram(COPY.formatted("texelFetch(source, p, 0)"));
        bindSampler(0, a);
        GLSMTextures.glBindImageTexture(0, a, 0, false, 0, GL15.GL_READ_WRITE, GL11.GL_RGBA8);
        GLSMTextures.glBindImageTexture(1, b, 0, false, 0, GL15.GL_READ_WRITE, GL11.GL_RGBA8);
        GLSMPrograms.glUseProgram(program);
        uniform("source", 0);
        uniform("target", 0);
        dispatch();
        if (SDLGPUGate.device().isVulkan()) {
            final List<ShaderManager.ComputeAliasVariant> variants = shaderManager().getProgram(program).computeAliasVariants;
            assertEquals(1, variants.size(), "the first dispatch aliases the sampler onto its image");
            assertNotEquals(0L, variants.get(0).pipeline, "the variant compiled");
        }

        GLSMPrograms.glUseProgram(program);
        unalias.run();
        dispatch();
        assertArrayEquals(PATTERN, GlsmSdlHeadlessRig.readTextureLevel(b, 0), () -> "the second dispatch reads the sampler's texture: " + Arrays.toString(GlsmSdlHeadlessRig.readTextureLevel(b, 0)));
    }

    @Test
    void filteredReadOfAnAliasedSamplerKeepsTheOriginalAndWarnsOnce() {
        final int a = textures[0] = texture(PATTERN);
        program = computeProgram(COPY.formatted("texture(source, (vec2(p) + 0.5) / 2.0)"));
        bindSampler(0, a);
        GLSMTextures.glBindImageTexture(0, a, 0, false, 0, GL15.GL_READ_WRITE, GL11.GL_RGBA8);
        GLSMPrograms.glUseProgram(program);
        uniform("source", 0);
        uniform("target", 0);
        dispatch();
        GLSMPrograms.glUseProgram(program);
        dispatch();

        final List<ShaderManager.ComputeAliasVariant> variants = shaderManager().getProgram(program).computeAliasVariants;
        if (!SDLGPUGate.device().isVulkan()) {
            assertTrue(variants.isEmpty(), "only Vulkan builds alias variants");
            return;
        }
        assertEquals(1, variants.size(), "the unprovable key is cached, not rebuilt per dispatch");
        assertEquals(0L, variants.get(0).pipeline, "texture() needs the sampler, so no variant");
        final LongOpenHashSet warned = Reflect.get(shaderManager(), "computeAliasWarned");
        assertTrue(warned.contains((long) program << 32), () -> "warned " + warned);
    }

    @Test
    void vertexWriteReplayReadsTheSamplerOfACaptureThatNoLongerAliasesItsImage() {
        final int image = textures[0] = texture(PATTERN);
        final int other = textures[1] = texture(OTHER);
        replayProgram = computeProgram(REPLAY);
        program = GlTestSupport.program(GlsmSdlHeadlessRig.FULLSCREEN_VERTEX, WHITE_FRAG);
        final int[] sampled = {image};
        BackendManager.RENDER_BACKEND.setVertexWriteReplay(program, new VertexWriteReplaySetup(replayProgram, new String[0], new int[0], new IntSupplier[] {() -> image}, 1,
            new String[] {"src"}, new int[] {-1}, new IntSupplier[] {() -> sampled[0]}, new IntSupplier[] {null}, 0, 0, 0));
        vao = GLSMVertexInput.glGenVertexArrays();
        GlsmSdlHeadlessRig.bindTarget();
        GLSMPrograms.glUseProgram(program);
        GLSMVertexInput.glBindVertexArray(vao);
        GLSMDraws.glDrawArrays(GL11.GL_TRIANGLES, 0, 3);
        sampled[0] = other;
        GLSMDraws.glDrawArrays(GL11.GL_TRIANGLES, 3, 3);
        GLSMPrograms.glUseProgram(0);
        GLSMBuffers.glMemoryBarrier(GL42.GL_SHADER_IMAGE_ACCESS_BARRIER_BIT);

        final int[] expected = {PATTERN[0], PATTERN[1], PATTERN[0], OTHER[0]};
        assertArrayEquals(expected, GlsmSdlHeadlessRig.readTextureLevel(image, 0), () -> "the second capture samples its own texture: " + Arrays.toString(GlsmSdlHeadlessRig.readTextureLevel(image, 0)));
    }

    @Test
    void aClearAfterADrawDoesNotReachItsReplaySampler() {
        final int[] green = new int[4];
        Arrays.fill(green, GlsmSdlHeadlessRig.GREEN);
        final int sampled = textures[0] = texture(green);
        final int image = textures[1] = texture(BLACK);
        replayProgram = computeProgram(REPLAY);
        program = GlTestSupport.program(GlsmSdlHeadlessRig.FULLSCREEN_VERTEX, WHITE_FRAG);
        BackendManager.RENDER_BACKEND.setVertexWriteReplay(program, new VertexWriteReplaySetup(replayProgram, new String[0], new int[0], new IntSupplier[] {() -> image}, 1,
            new String[] {"src"}, new int[] {-1}, new IntSupplier[] {() -> sampled}, new IntSupplier[] {null}, 0, 0, 0));
        vao = GLSMVertexInput.glGenVertexArrays();
        GlsmSdlHeadlessRig.bindTarget();
        GLSMPrograms.glUseProgram(program);
        GLSMVertexInput.glBindVertexArray(vao);
        GLSMDraws.glDrawArrays(GL11.GL_TRIANGLES, 0, 3);
        GLSMPrograms.glUseProgram(0);
        final int fbo = GlsmSdlHeadlessRig.fboWithColor(sampled, 0);
        try {
            GLSMBlend.glClearColor(1.0f, 0.0f, 0.0f, 1.0f);
            GLSMFramebuffer.glClear(GL11.GL_COLOR_BUFFER_BIT);
            GLSMBuffers.glMemoryBarrier(GL42.GL_SHADER_IMAGE_ACCESS_BARRIER_BIT);
            assertEquals(Integer.toHexString(GlsmSdlHeadlessRig.GREEN), Integer.toHexString(GlsmSdlHeadlessRig.readTextureLevel(image, 0)[2]), "the replay must sample the texture as it was at the draw");
        } finally {
            GLSMFramebuffer.glBindFramebuffer(GL30.GL_FRAMEBUFFER, 0);
            GLSMFramebuffer.glDeleteFramebuffers(fbo);
        }
    }

    @Test
    void attachingATextureItsReplaySamplesKeepsTheContents() {
        final int image = textures[0] = texture(BLACK);
        final int sampled = textures[1] = GlsmSdlHeadlessRig.newNearestTexture();
        GLSMTextures.glTexImage2D(GL11.GL_TEXTURE_2D, 0, GL30.GL_R32UI, 1, 1, 0, GL30.GL_RED_INTEGER, GL11.GL_UNSIGNED_INT, BufferUtils.createByteBuffer(4).putInt(0, 5));
        replayProgram = computeProgram(REPLAY.replace("sampler2D src", "usampler2D src").replace("texelFetch(src, ivec2(0), 0)", "vec4(texelFetch(src, ivec2(0), 0).r == 5u)"));
        program = GlTestSupport.program(GlsmSdlHeadlessRig.FULLSCREEN_VERTEX, WHITE_FRAG);
        BackendManager.RENDER_BACKEND.setVertexWriteReplay(program, new VertexWriteReplaySetup(replayProgram, new String[0], new int[0], new IntSupplier[] {() -> image}, 1,
            new String[] {"src"}, new int[] {-1}, new IntSupplier[] {() -> sampled}, new IntSupplier[] {null}, 0, 0, 0));
        vao = GLSMVertexInput.glGenVertexArrays();
        GlsmSdlHeadlessRig.bindTarget();
        GLSMPrograms.glUseProgram(program);
        GLSMVertexInput.glBindVertexArray(vao);
        GLSMDraws.glDrawArrays(GL11.GL_TRIANGLES, 0, 3);
        GLSMPrograms.glUseProgram(0);
        final int fbo = GlsmSdlHeadlessRig.fboWithColor(sampled, 0);
        try {
            final var resources = GlsmSdlHeadlessRig.resourceManager();
            assertTrue(resources.isTextureContentDefined(resources.getTextureHandle(sampled)), "the first pass on the attached texture must load it");
            assertEquals(0xFFFFFFFF, GlsmSdlHeadlessRig.readTextureLevel(image, 0)[2], "the replay must sample the uploaded value");
        } finally {
            GLSMFramebuffer.glBindFramebuffer(GL30.GL_FRAMEBUFFER, 0);
            GLSMFramebuffer.glDeleteFramebuffers(fbo);
        }
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void aComputeImageAfterManySamplersIsWritten(boolean assigned) {
        final int source = textures[0] = texture(PATTERN);
        final int target = textures[1] = texture(BLACK);
        program = computeProgram(manyResources(9, "uniform sampler2D r%d;", "v = max(v, texelFetch(r%d, p, 0));"));
        assertTrue(shaderManager().getProgram(program).computeBindingMap.rwStorageTextureGlSlots()[0] >= 8, "the image's compiler binding is past the image units");
        bindSampler(2, source);
        GLSMTextures.glBindImageTexture(assigned ? 1 : 0, target, 0, false, 0, GL15.GL_WRITE_ONLY, GL11.GL_RGBA8);
        GLSMPrograms.glUseProgram(program);
        for (int i = 0; i < 9; i++) uniform("r" + i, 2);
        if (assigned) uniform("target", 1);
        dispatch();
        assertArrayEquals(PATTERN, GlsmSdlHeadlessRig.readTextureLevel(target, 0), () -> Arrays.toString(GlsmSdlHeadlessRig.readTextureLevel(target, 0)));
    }

    @Test
    void anExplicitComputeImageBindingIsItsUnit() {
        final int source = textures[0] = texture(PATTERN);
        final int target = textures[1] = texture(BLACK);
        program = computeProgram(COPY.formatted("texelFetch(source, p, 0)").replace("writeonly uniform", "layout(binding = 1) writeonly uniform"));
        bindSampler(2, source);
        GLSMTextures.glBindImageTexture(1, target, 0, false, 0, GL15.GL_WRITE_ONLY, GL11.GL_RGBA8);
        GLSMPrograms.glUseProgram(program);
        uniform("source", 2);
        dispatch();
        assertArrayEquals(PATTERN, GlsmSdlHeadlessRig.readTextureLevel(target, 0));
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
        "8  | writeonly uniform image2D r%d;              | imageStore(r%d, p, v);                 | writes 9 storage images",
        "9  | layout(rgba8) readonly uniform image2D r%d; | v = max(v, imageLoad(r%d, p));         | reads 9 readonly storage images",
        "17 | uniform sampler2D r%d;                      | v = max(v, texelFetch(r%d, p, 0));     | samples 17 textures"})
    void tooManyComputeTexturesFailLink(int count, String declaration, String use, String reason) {
        program = linkCompute(manyResources(count, declaration, use));
        assertEquals(0, GLSMPrograms.glGetProgrami(program, GL20.GL_LINK_STATUS));
        final String log = GLSMPrograms.glGetProgramInfoLog(program, 4096);
        assertTrue(log.contains(reason), log);
    }

    private static String manyResources(int count, String declaration, String use) {
        final StringBuilder declarations = new StringBuilder();
        final StringBuilder uses = new StringBuilder();
        for (int i = 0; i < count; i++) {
            declarations.append(declaration.formatted(i)).append('\n');
            uses.append(use.formatted(i)).append('\n');
        }
        return """
            #version 430 core
            layout(local_size_x = 1, local_size_y = 1) in;
            %s
            writeonly uniform image2D target;
            void main() {
                ivec2 p = ivec2(gl_GlobalInvocationID.xy);
                vec4 v = vec4(0.0);
                %s
                imageStore(target, p, v);
            }
            """.formatted(declarations, uses);
    }

    private static int texture(int[] argb) {
        final int texture = GlsmSdlHeadlessRig.newNearestTexture();
        final ByteBuffer texels = MemoryUtil.memAlloc(argb.length * 4);
        try {
            for (int i = 0; i < argb.length; i++) GlsmSdlHeadlessRig.putArgb(texels, i, argb[i]);
            GLSMTextures.glTexImage2D(GL11.GL_TEXTURE_2D, 0, GL11.GL_RGBA8, 2, 2, 0, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, texels);
        } finally {
            MemoryUtil.memFree(texels);
        }
        return texture;
    }

    private static void bindSampler(int unit, int texture) {
        GLSMTextures.glActiveTexture(GL13.GL_TEXTURE0 + unit);
        GLSMTextures.glBindTexture(GL11.GL_TEXTURE_2D, texture);
        GLSMTextures.glActiveTexture(GL13.GL_TEXTURE0);
    }

    private void uniform(String name, int value) {
        final int location = GLSMPrograms.glGetUniformLocation(program, name);
        assertTrue(location >= 0, name + " has no location");
        GLSMPrograms.glUniform1i(location, value);
    }

    private static void dispatch() {
        GLSMPrograms.glDispatchCompute(2, 2, 1);
        GLSMBuffers.glMemoryBarrier(GL42.GL_TEXTURE_UPDATE_BARRIER_BIT | GL42.GL_SHADER_IMAGE_ACCESS_BARRIER_BIT);
        GLSMPrograms.glUseProgram(0);
    }

    private static int computeProgram(String source) {
        final int compute = linkCompute(source);
        assertEquals(1, GLSMPrograms.glGetProgrami(compute, GL20.GL_LINK_STATUS), GLSMPrograms.glGetProgramInfoLog(compute, 4096));
        return compute;
    }

    private static int linkCompute(String source) {
        final int shader = GlTestSupport.compile(GL43.GL_COMPUTE_SHADER, source);
        final int compute = GLSMPrograms.glCreateProgram();
        GLSMPrograms.glAttachShader(compute, shader);
        GLSMPrograms.glLinkProgram(compute);
        GLSMPrograms.glDeleteShader(shader);
        return compute;
    }

    private static ShaderManager shaderManager() {
        return Reflect.get(BackendManager.RENDER_BACKEND, "shaderManager");
    }
}
