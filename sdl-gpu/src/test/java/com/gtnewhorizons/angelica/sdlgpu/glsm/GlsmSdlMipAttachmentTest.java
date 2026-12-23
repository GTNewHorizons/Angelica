package com.gtnewhorizons.angelica.sdlgpu.glsm;

import com.gtnewhorizons.angelica.glsm.GLSMBlend;
import com.gtnewhorizons.angelica.glsm.GLSMBuffers;
import com.gtnewhorizons.angelica.glsm.GLSMDepthStencilAlpha;
import com.gtnewhorizons.angelica.glsm.GLSMDraws;
import com.gtnewhorizons.angelica.glsm.GLSMEnable;
import com.gtnewhorizons.angelica.glsm.GLSMFramebuffer;
import com.gtnewhorizons.angelica.glsm.GLSMPrograms;
import com.gtnewhorizons.angelica.glsm.GLSMQueries;
import com.gtnewhorizons.angelica.glsm.GLSMRasterizer;
import com.gtnewhorizons.angelica.glsm.GLSMTextures;
import com.gtnewhorizons.angelica.glsm.GLSMVertexInput;
import com.gtnewhorizons.angelica.glsm.GlTestSupport;
import com.gtnewhorizons.angelica.glsm.testutil.Reflect;
import com.gtnewhorizons.angelica.glsm.texture.TextureInfo;
import com.gtnewhorizons.angelica.sdlgpu.SDLGPUGate;
import com.gtnewhorizons.angelica.sdlgpu.device.Device;
import com.gtnewhorizons.angelica.sdlgpu.resource.TransferThread;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL12;
import org.lwjgl.opengl.GL13;
import org.lwjgl.opengl.GL14;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL21;
import org.lwjgl.opengl.GL30;
import org.lwjgl.opengl.GL43;
import org.lwjgl.sdl.SDLGPU;
import org.lwjgl.sdl.SDLProperties;
import org.lwjgl.system.MemoryUtil;
import org.opentest4j.AssertionFailedError;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.IntBuffer;
import java.util.Arrays;
import java.util.function.IntUnaryOperator;
import java.util.stream.Stream;

import static com.gtnewhorizons.angelica.sdlgpu.glsm.GlsmSdlHeadlessRig.RED;
import static com.gtnewhorizons.angelica.sdlgpu.glsm.GlsmSdlHeadlessRig.assertUniform;
import static com.gtnewhorizons.angelica.sdlgpu.glsm.GlsmSdlHeadlessRig.createSolidMipTexture;
import static com.gtnewhorizons.angelica.sdlgpu.glsm.GlsmSdlHeadlessRig.readTextureLevel;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assumptions.assumeFalse;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

@Tag("glsm-sdl")
@ExtendWith(GlsmSdlFrameExtension.class)
class GlsmSdlMipAttachmentTest {

    private static final int TEX_SIZE = 64;
    private static final int MAX_LEVEL = 6;
    private static final int CLEAR = 0xFF204080;
    private static final int BASE = 0xFF10C030;
    private static final int SLICE_SIZE = 4;
    private static final int DEPTH_SIZE = 4;
    private static final int[] SLICE_COLORS = {0xFFC02010, 0xFF10C030, 0xFF3060E0};
    private static final String FETCH_SLICE = """
        #version 330 core
        uniform %s tex;
        uniform ivec2 extent;
        uniform int lod;
        uniform int slice;
        out vec4 fragColor;
        void main() {
            fragColor = texelFetch(tex, ivec3(min(ivec2(gl_FragCoord.xy), extent - 1), slice), lod);
        }
        """;

    private static TransferThread installed;

    private int program;
    private int vao;

    @BeforeAll
    static void installTransferThread() {
        installed = GlsmSdlHeadlessRig.installTransferThread();
    }

    @AfterAll
    static void removeTransferThread() throws InterruptedException {
        GlsmSdlHeadlessRig.removeTransferThread(installed);
        installed = null;
    }

    private static void setClearColor(int argb) {
        GLSMBlend.glClearColor(((argb >> 16) & 0xFF) / 255.0f, ((argb >> 8) & 0xFF) / 255.0f, (argb & 0xFF) / 255.0f, ((argb >>> 24) & 0xFF) / 255.0f);
    }

    private static int levelColor(int level) {
        return (CLEAR + level) | 0xFF000000;
    }

    @Test
    void clearingEachLevelWritesOnlyThatLevel() {
        final int texture = createSolidMipTexture(TEX_SIZE, MAX_LEVEL, BASE);
        final int fbo = GlsmSdlHeadlessRig.fboWithColor(texture, 0);

        for (int level = 1; level <= MAX_LEVEL; level++) {
            final int extent = Math.max(1, TEX_SIZE >> level);
            GLSMFramebuffer.glFramebufferTexture2D(GL30.GL_FRAMEBUFFER, GL30.GL_COLOR_ATTACHMENT0, GL11.GL_TEXTURE_2D, texture, level);
            GLSMRasterizer.glViewport(0, 0, extent, extent);
            setClearColor(levelColor(level));
            GLSMFramebuffer.glClear(GL11.GL_COLOR_BUFFER_BIT);
        }

        for (int level = 1; level <= MAX_LEVEL; level++) {
            assertUniform(readTextureLevel(texture, level), levelColor(level), "level " + level + " after clearing its own attachment");
        }
        assertUniform(readTextureLevel(texture, 0), BASE, "level 0 untouched by clearing the mip levels");

        GLSMFramebuffer.glFramebufferTexture2D(GL30.GL_FRAMEBUFFER, GL30.GL_COLOR_ATTACHMENT0, GL11.GL_TEXTURE_2D, texture, 1);
        final int w = Math.max(1, TEX_SIZE >> 1);
        final ByteBuffer pixels = MemoryUtil.memAlloc(w * w * 4);
        try {
            GLSMFramebuffer.glReadPixels(0, 0, w, w, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, pixels);
            assertUniform(GlsmSdlHeadlessRig.toArgb(pixels, w * w), levelColor(1), "readPixels of the level 1 attachment");
        } finally {
            MemoryUtil.memFree(pixels);
        }

        GLSMFramebuffer.glDeleteFramebuffers(fbo);
        GLSMTextures.glDeleteTextures(texture);
    }

    @Test
    void pendingLevelZeroClearIsNotAppliedToALevelOnePass() {
        final int texture = createSolidMipTexture(TEX_SIZE, MAX_LEVEL, BASE);
        final int fbo = GlsmSdlHeadlessRig.fboWithColor(texture, 0);
        GLSMRasterizer.glViewport(0, 0, TEX_SIZE, TEX_SIZE);
        setClearColor(CLEAR);
        GLSMFramebuffer.glClear(GL11.GL_COLOR_BUFFER_BIT);

        GLSMFramebuffer.glFramebufferTexture2D(GL30.GL_FRAMEBUFFER, GL30.GL_COLOR_ATTACHMENT0, GL11.GL_TEXTURE_2D, texture, 1);
        GLSMRasterizer.glViewport(0, 0, TEX_SIZE / 2, TEX_SIZE / 2);
        GlsmSdlHeadlessRig.solidQuad(1.0f, 0.0f, 0.0f);

        assertUniform(readTextureLevel(texture, 1), RED, "level 1 after drawing into it");
        assertUniform(readTextureLevel(texture, 0), CLEAR, "level 0 keeps its own pending clear");

        GLSMFramebuffer.glDeleteFramebuffers(fbo);
        GLSMTextures.glDeleteTextures(texture);
    }

    @ParameterizedTest
    @MethodSource("chains")
    void generatedMipChainIsComplete(int target, int width, int height, int depth) {
        assertGeneratedChain(target, width, height, depth);
    }

    @Test
    void sdlVulkanMipgenStillBreaksNonSquareOrVolumeChains() {
        final Device device = SDLGPUGate.device();
        assumeTrue(device.needsMipBlitChain());
        final String vulkanDriver = SDLProperties.SDL_GetStringProperty(SDLGPU.SDL_GetGPUDeviceProperties(device.getDevice()), SDLGPU.SDL_PROP_GPU_DEVICE_DRIVER_NAME_STRING, "") + " " + device.getDriverInfo();
        final boolean blitMasksSdlDepthBug = vulkanDriver.startsWith("MoltenVK");
        final boolean extentsFixed;
        final boolean depthFixed;
        Reflect.set(device, "mipBlitChain", false);
        try {
            extentsFixed = holds(() -> assertGeneratedChain(GL11.GL_TEXTURE_2D, 64, 16, 1));
            depthFixed = !blitMasksSdlDepthBug && holds(this::assertVolumeLevelOneHalvesDepth);
        } finally {
            Reflect.set(device, "mipBlitChain", true);
        }
        if (blitMasksSdlDepthBug) {
            assertFalse(extentsFixed, "SDL's Vulkan mipgen fixed non-square extents (3D half skipped: " + vulkanDriver + "'s 3D blit masks SDL's depth bug): add this SDL version as the upper bound in Device.vulkanNeedsMipBlitChain");
            return;
        }
        final String fixed = extentsFixed ? depthFixed ? "non-square extents and 3D depth halving" : "non-square extents only" : "3D depth halving only";
        assumeFalse(extentsFixed != depthFixed, "SDL's Vulkan mipgen fixed " + fixed + ": split Device.vulkanNeedsMipBlitChain to bound that half");
        assertFalse(extentsFixed && depthFixed, "SDL's Vulkan mipgen fixed " + fixed + ": add this SDL version as the upper bound in Device.vulkanNeedsMipBlitChain");
    }

    private static boolean holds(Runnable check) {
        try {
            check.run();
            return true;
        } catch (AssertionFailedError e) {
            return false;
        }
    }

    private static int mipLevels(int width, int height) {
        return 32 - Integer.numberOfLeadingZeros(Math.max(width, height));
    }

    private void assertGeneratedChain(int target, int width, int height, int depth) {
        final int texture = generatedChain(target, width, height, depth, slice -> BASE);
        try {
            final int levels = mipLevels(width, height);
            for (int level = 0; level < levels; level++) {
                final int slices = target == GL12.GL_TEXTURE_3D ? TextureInfo.mipLevelSize(depth, level) : depth;
                for (int slice = 0; slice < slices; slice++) {
                    assertUniform(levelTexels(target, texture, width, height, level, slice), BASE, width + "x" + height + "x" + depth + " level " + level + " slice " + slice);
                }
            }
        } finally {
            GLSMTextures.glDeleteTextures(texture);
        }
    }

    static Stream<Arguments> chains() {
        return Stream.of(
            Arguments.of(GL11.GL_TEXTURE_2D, 64, 16, 1),
            Arguments.of(GL11.GL_TEXTURE_2D, 16, 64, 1),
            Arguments.of(GL11.GL_TEXTURE_1D, 64, 1, 1),
            Arguments.of(GL30.GL_TEXTURE_2D_ARRAY, 64, 16, 3),
            Arguments.of(GL12.GL_TEXTURE_3D, 64, 16, 4));
    }

    @Test
    void generatedMipChainOf3DTextureHalvesDepth() {
        assertVolumeLevelOneHalvesDepth();
    }

    private void assertVolumeLevelOneHalvesDepth() {
        final int texture = generatedChain(GL12.GL_TEXTURE_3D, 4, 4, 4, slice -> slice < 2 ? BASE : CLEAR);
        try {
            assertUniform(levelTexels(GL12.GL_TEXTURE_3D, texture, 4, 4, 1, 0), BASE, "level 1 slice 0 from the level 0 slice pair 0-1");
            assertUniform(levelTexels(GL12.GL_TEXTURE_3D, texture, 4, 4, 1, 1), CLEAR, "level 1 slice 1 from the level 0 slice pair 2-3");
        } finally {
            GLSMTextures.glDeleteTextures(texture);
        }
    }

    @Test
    void aRecreatedMipAttachmentKeepsTheSizeOfItsLevel() {
        final int texture = createSolidMipTexture(4, 2, BASE);
        final int fbo = GlsmSdlHeadlessRig.fboWithColor(texture, 1);
        try {
            GLSMTextures.glBindImageTexture(0, texture, 0, false, 0, GL15.GL_WRITE_ONLY, GL11.GL_RGBA8);
            assertEquals(2, GlsmSdlHeadlessRig.resourceManager().getFbo(fbo).width);
            assertEquals(2, GlsmSdlHeadlessRig.resourceManager().getFbo(fbo).height);
        } finally {
            GLSMTextures.glBindImageTexture(0, 0, 0, false, 0, GL15.GL_READ_WRITE, GL11.GL_RGBA8);
            GLSMFramebuffer.glBindFramebuffer(GL30.GL_FRAMEBUFFER, 0);
            GLSMFramebuffer.glDeleteFramebuffers(fbo);
            GLSMTextures.glDeleteTextures(texture);
        }
    }

    @Test
    void generatingMipmapsAfterAClearMipsTheClear() {
        final int texture = slicedTexture(GL11.GL_TEXTURE_2D, 4, 4, 1, 2, slice -> GlsmSdlHeadlessRig.GREEN);
        final int fbo = GlsmSdlHeadlessRig.fboWithColor(texture, 0);
        try {
            setClearColor(RED);
            GLSMFramebuffer.glClear(GL11.GL_COLOR_BUFFER_BIT);
            GLSMTextures.glGenerateMipmap(GL11.GL_TEXTURE_2D);
            assertUniform(readTextureLevel(texture, 1), RED, "level 1 generated after the clear");
        } finally {
            GLSMFramebuffer.glBindFramebuffer(GL30.GL_FRAMEBUFFER, 0);
            GLSMFramebuffer.glDeleteFramebuffers(fbo);
            GLSMTextures.glDeleteTextures(texture);
        }
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void anEmptyTextureFilledLaterGetsMipmaps(boolean nextFrame) {
        final int size = 512;
        final int texture = GLSMTextures.glGenTextures();
        try {
            GLSMTextures.glActiveTexture(GL13.GL_TEXTURE0);
            GLSMTextures.glBindTexture(GL11.GL_TEXTURE_2D, texture);
            GLSMTextures.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MIN_FILTER, GL11.GL_LINEAR_MIPMAP_LINEAR);
            GLSMTextures.glTexParameteri(GL11.GL_TEXTURE_2D, GL14.GL_GENERATE_MIPMAP, GL11.GL_TRUE);
            GLSMTextures.glTexImage2D(GL11.GL_TEXTURE_2D, 0, GL11.GL_RGBA8, size, size, 0, GL12.GL_BGRA, GL12.GL_UNSIGNED_INT_8_8_8_8_REV, (IntBuffer) null);
            if (nextFrame) {
                GlsmSdlHeadlessRig.endFrame();
                GlsmSdlHeadlessRig.beginFrame();
            }
            final IntBuffer texels = BufferUtils.createIntBuffer(size * size);
            texels.put(quadrants(size)).flip();
            GLSMTextures.glTexSubImage2D(GL11.GL_TEXTURE_2D, 0, 0, 0, size, size, GL12.GL_BGRA, GL12.GL_UNSIGNED_INT_8_8_8_8_REV, texels);
            for (int level = 0; level <= 2; level++) assertArrayEquals(quadrants(size >> level), readTextureLevel(texture, level), "level " + level);
        } finally {
            GLSMTextures.glDeleteTextures(texture);
        }
    }

    enum FrameWrite { ADD_LEVEL, GENERATE_MIPMAP, COPY_TEX_SUB_IMAGE, COPY_IMAGE_SUB_DATA, CLEAR_TEX_IMAGE, COMPUTE_IMAGE_STORE }

    @ParameterizedTest
    @EnumSource(FrameWrite.class)
    void anUploadAfterAFrameWriteIsNotOverwritten(FrameWrite write) {
        final int size = 64;
        final int source = createSolidMipTexture(size, 0, CLEAR);
        final int texture = createSolidMipTexture(size, 0, RED);
        int fbo = 0;
        try {
            if (write == FrameWrite.COPY_TEX_SUB_IMAGE) fbo = GlsmSdlHeadlessRig.fboWithColor(source, 0);
            if (write == FrameWrite.COMPUTE_IMAGE_STORE) {
                program = GlTestSupport.link(GlTestSupport.compile(GL43.GL_COMPUTE_SHADER, """
                    #version 430 core
                    layout(local_size_x = 1, local_size_y = 1) in;
                    layout(rgba8, binding = 0) writeonly uniform image2D target;
                    void main() {
                        imageStore(target, ivec2(gl_GlobalInvocationID.xy), vec4(0x20, 0x40, 0x80, 0xFF) / 255.0);
                    }
                    """));
                GLSMTextures.glBindImageTexture(0, texture, 0, false, 0, GL15.GL_WRITE_ONLY, GL11.GL_RGBA8);
            }
            GlsmSdlHeadlessRig.endFrame();
            GlsmSdlHeadlessRig.beginFrame();

            final int written = switch (write) {
                case ADD_LEVEL -> {
                    GLSMTextures.glTexParameteri(GL11.GL_TEXTURE_2D, GL12.GL_TEXTURE_MAX_LEVEL, 1);
                    GlsmSdlHeadlessRig.uploadSolidLevel(1, size / 2, RED);
                    yield RED;
                }
                case GENERATE_MIPMAP -> {
                    GLSMTextures.glTexParameteri(GL11.GL_TEXTURE_2D, GL12.GL_TEXTURE_MAX_LEVEL, 1);
                    GLSMTextures.glGenerateMipmap(GL11.GL_TEXTURE_2D);
                    yield RED;
                }
                case COPY_TEX_SUB_IMAGE -> {
                    GLSMTextures.glCopyTexSubImage2D(GL11.GL_TEXTURE_2D, 0, 0, 0, 0, 0, size, size);
                    yield CLEAR;
                }
                case COPY_IMAGE_SUB_DATA -> {
                    GLSMTextures.glCopyImageSubData(source, GL11.GL_TEXTURE_2D, 0, 0, 0, 0, texture, GL11.GL_TEXTURE_2D, 0, 0, 0, 0, size, size, 1);
                    yield CLEAR;
                }
                case CLEAR_TEX_IMAGE -> {
                    GLSMTextures.glClearTexImage(texture, 0, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, null);
                    yield 0;
                }
                case COMPUTE_IMAGE_STORE -> {
                    GLSMPrograms.glUseProgram(program);
                    GLSMPrograms.glDispatchCompute(size, size, 1);
                    GLSMPrograms.glUseProgram(0);
                    yield CLEAR;
                }
            };
            final IntBuffer texels = BufferUtils.createIntBuffer(size * size / 2);
            while (texels.hasRemaining()) texels.put(BASE);
            texels.flip();
            GLSMTextures.glTexSubImage2D(GL11.GL_TEXTURE_2D, 0, 0, 0, size, size / 2, GL12.GL_BGRA, GL12.GL_UNSIGNED_INT_8_8_8_8_REV, texels);

            final int[] level0 = readTextureLevel(texture, 0);
            assertUniform(Arrays.copyOfRange(level0, 0, size * size / 2), BASE, "the half uploaded last");
            assertUniform(Arrays.copyOfRange(level0, size * size / 2, size * size), written, "the half only " + write + " wrote");
            if (write == FrameWrite.ADD_LEVEL || write == FrameWrite.GENERATE_MIPMAP) assertUniform(readTextureLevel(texture, 1), RED, "level 1 was filled before the upload");
        } finally {
            GLSMTextures.glBindImageTexture(0, 0, 0, false, 0, GL15.GL_READ_ONLY, GL11.GL_RGBA8);
            if (fbo != 0) GLSMFramebuffer.glDeleteFramebuffers(fbo);
            GLSMTextures.glDeleteTextures(source);
            GLSMTextures.glDeleteTextures(texture);
        }
    }

    private static int[] quadrants(int size) {
        final int[] colors = {BASE, CLEAR, SLICE_COLORS[0], SLICE_COLORS[2]};
        final int[] texels = new int[size * size];
        for (int i = 0; i < texels.length; i++) texels[i] = colors[i / size / (size / 2) * 2 + i % size / (size / 2)];
        return texels;
    }

    @Test
    void generatedDepthMipChainAveragesEachTexelQuad() {
        final int depth = depthTexture(DEPTH_SIZE, 2);
        final int fbo = depthFbo(depth, DEPTH_SIZE);
        GLSMRasterizer.glViewport(0, 0, DEPTH_SIZE, DEPTH_SIZE);
        GLSMDepthStencilAlpha.glDepthMask(true);
        GLSMDepthStencilAlpha.glClearDepth(1.0);
        GLSMFramebuffer.glClear(GL11.GL_DEPTH_BUFFER_BIT);
        GLSMEnable.glEnable(GL11.GL_SCISSOR_TEST);
        GLSMRasterizer.glScissor(0, 0, DEPTH_SIZE / 2, DEPTH_SIZE);
        GLSMDepthStencilAlpha.glClearDepth(0.0);
        GLSMFramebuffer.glClear(GL11.GL_DEPTH_BUFFER_BIT);
        GLSMEnable.glDisable(GL11.GL_SCISSOR_TEST);
        GLSMDepthStencilAlpha.glClearDepth(1.0);

        GLSMTextures.glBindTexture(GL11.GL_TEXTURE_2D, depth);
        GLSMTextures.glGenerateMipmap(GL11.GL_TEXTURE_2D);

        final float[] level1 = readDepthLevel(depth, 1, DEPTH_SIZE / 2);
        assertArrayEquals(new float[] {0f, 1f, 0f, 1f}, level1, 1e-6f, "level 1 averages the 2x2 quads: left column 0.0, right column 1.0");
        assertArrayEquals(new float[] {0.5f}, readDepthLevel(depth, 2, 1), 1e-6f, "level 2 averages level 1");

        GLSMFramebuffer.glBindFramebuffer(GL30.GL_FRAMEBUFFER, 0);
        GLSMFramebuffer.glDeleteFramebuffers(fbo);
        GLSMTextures.glDeleteTextures(depth);
    }

    @Test
    void aDepthUploadAfterItsMipmapsAreGeneratedIsNotOverwritten() {
        final int depth = depthTexture(DEPTH_SIZE, 1);
        GlsmSdlHeadlessRig.endFrame();
        GlsmSdlHeadlessRig.beginFrame();
        GLSMTextures.glBindTexture(GL11.GL_TEXTURE_2D, depth);
        GLSMTextures.glGenerateMipmap(GL11.GL_TEXTURE_2D);
        final int half = DEPTH_SIZE / 2;
        final ByteBuffer texels = BufferUtils.createByteBuffer(half * half * 4).order(ByteOrder.nativeOrder());
        while (texels.hasRemaining()) texels.putFloat(0.75f);
        texels.flip();
        GLSMTextures.glTexSubImage2D(GL11.GL_TEXTURE_2D, 1, 0, 0, half, half, GL11.GL_DEPTH_COMPONENT, GL11.GL_FLOAT, texels);
        for (float value : readDepthLevel(depth, 1, half)) assertEquals(0.75f, value);
        GLSMTextures.glDeleteTextures(depth);
    }

    private static int depthTexture(int size, int maxLevel) {
        final int texture = GlsmSdlHeadlessRig.newNearestTexture();
        GLSMTextures.glTexParameteri(GL11.GL_TEXTURE_2D, GL12.GL_TEXTURE_MAX_LEVEL, maxLevel);
        for (int level = 0; level <= maxLevel; level++) {
            final int extent = TextureInfo.mipLevelSize(size, level);
            GLSMTextures.glTexImage2D(GL11.GL_TEXTURE_2D, level, GL30.GL_DEPTH_COMPONENT32F, extent, extent, 0, GL11.GL_DEPTH_COMPONENT, GL11.GL_FLOAT, (ByteBuffer) null);
        }
        return texture;
    }

    private static int depthFbo(int depth, int size) {
        final int color = GlsmSdlHeadlessRig.newNearestTexture();
        GLSMTextures.glTexImage2D(GL11.GL_TEXTURE_2D, 0, GL11.GL_RGBA8, size, size, 0, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, (ByteBuffer) null);
        final int fbo = GlsmSdlHeadlessRig.fboWithColor(color, 0);
        GLSMFramebuffer.glFramebufferTexture2D(GL30.GL_FRAMEBUFFER, GL30.GL_DEPTH_ATTACHMENT, GL11.GL_TEXTURE_2D, depth, 0);
        return fbo;
    }

    private static float[] readDepthLevel(int depth, int level, int size) {
        final int copy = depthTexture(size, 0);
        GLSMTextures.glCopyImageSubData(depth, GL11.GL_TEXTURE_2D, level, 0, 0, 0, copy, GL11.GL_TEXTURE_2D, 0, 0, 0, 0, size, size, 1);
        final int fbo = depthFbo(copy, size);
        final ByteBuffer out = BufferUtils.createByteBuffer(size * size * 4).order(ByteOrder.nativeOrder());
        GLSMFramebuffer.glReadPixels(0, 0, size, size, GL11.GL_DEPTH_COMPONENT, GL11.GL_FLOAT, out);
        GLSMFramebuffer.glBindFramebuffer(GL30.GL_FRAMEBUFFER, 0);
        GLSMFramebuffer.glDeleteFramebuffers(fbo);
        GLSMTextures.glDeleteTextures(copy);
        final float[] texels = new float[size * size];
        for (int i = 0; i < texels.length; i++) texels[i] = out.getFloat(i * 4);
        return texels;
    }

    @ParameterizedTest
    @ValueSource(ints = {GL30.GL_TEXTURE_2D_ARRAY, GL12.GL_TEXTURE_3D})
    void texImage3DUploadsEverySlice(int target) {
        final int texture = slicedTexture(target, SLICE_SIZE, SLICE_SIZE, SLICE_COLORS.length, 0, slice -> SLICE_COLORS[slice]);
        try {
            assertSlices(target, texture, SLICE_COLORS, "glTexImage3D");
        } finally {
            GLSMTextures.glDeleteTextures(texture);
        }
    }

    @ParameterizedTest
    @ValueSource(ints = {GL30.GL_TEXTURE_2D_ARRAY, GL12.GL_TEXTURE_3D})
    void texSubImage3DWritesOnlyItsSlices(int target) {
        final int texture = slicedTexture(target, SLICE_SIZE, SLICE_SIZE, SLICE_COLORS.length, 0, slice -> CLEAR);
        final int sliceTexels = SLICE_SIZE * SLICE_SIZE;
        final ByteBuffer texels = MemoryUtil.memAlloc(sliceTexels * 2 * 4);
        try {
            for (int i = 0; i < sliceTexels * 2; i++) GlsmSdlHeadlessRig.putArgb(texels, i, SLICE_COLORS[1 + i / sliceTexels]);
            GLSMTextures.glTexSubImage3D(target, 0, 0, 0, 1, SLICE_SIZE, SLICE_SIZE, 2, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, texels);
            assertSlices(target, texture, new int[] {CLEAR, SLICE_COLORS[1], SLICE_COLORS[2]}, "glTexSubImage3D into slices 1-2");
        } finally {
            MemoryUtil.memFree(texels);
            GLSMTextures.glDeleteTextures(texture);
        }
    }

    @ParameterizedTest
    @ValueSource(ints = {GL30.GL_TEXTURE_2D_ARRAY, GL12.GL_TEXTURE_3D})
    void copyImageSubDataCopiesEverySlice(int target) {
        final int src = slicedTexture(target, SLICE_SIZE, SLICE_SIZE, SLICE_COLORS.length, 0, slice -> SLICE_COLORS[slice]);
        final int dst = slicedTexture(target, SLICE_SIZE, SLICE_SIZE, SLICE_COLORS.length, 0, slice -> CLEAR);
        try {
            GLSMTextures.glCopyImageSubData(src, target, 0, 0, 0, 1, dst, target, 0, 0, 0, 0, SLICE_SIZE, SLICE_SIZE, 2);
            assertSlices(target, dst, new int[] {SLICE_COLORS[1], SLICE_COLORS[2], CLEAR}, "glCopyImageSubData of slices 1-2 to 0-1");
        } finally {
            GLSMTextures.glDeleteTextures(src);
            GLSMTextures.glDeleteTextures(dst);
        }
    }

    @ParameterizedTest
    @ValueSource(ints = {GL30.GL_TEXTURE_2D_ARRAY, GL12.GL_TEXTURE_3D})
    void clearTexImageClearsEverySlice(int target) {
        final int texture = slicedTexture(target, SLICE_SIZE, SLICE_SIZE, SLICE_COLORS.length, 0, slice -> SLICE_COLORS[slice]);
        final ByteBuffer color = MemoryUtil.memAlloc(4);
        try {
            GlsmSdlHeadlessRig.putArgb(color, 0, CLEAR);
            GLSMTextures.glClearTexImage(texture, 0, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, color);
            assertSlices(target, texture, new int[] {CLEAR, CLEAR, CLEAR}, "glClearTexImage with a color");
            GLSMTextures.glClearTexImage(texture, 0, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, null);
            assertSlices(target, texture, new int[SLICE_COLORS.length], "glClearTexImage");
        } finally {
            MemoryUtil.memFree(color);
            GLSMTextures.glDeleteTextures(texture);
        }
    }

    @Test
    void clearTexImageWithZeroRgbLeavesAlphaOpaque() {
        final int texture = slicedTexture(GL11.GL_TEXTURE_2D, SLICE_SIZE, SLICE_SIZE, 1, 0, slice -> CLEAR);
        try {
            GLSMTextures.glClearTexImage(texture, 0, GL11.GL_RGB, GL11.GL_UNSIGNED_BYTE, BufferUtils.createByteBuffer(3));
            assertUniform(readTextureLevel(texture, 0), 0xFF000000, "glClearTexImage with zero GL_RGB");
        } finally {
            GLSMTextures.glDeleteTextures(texture);
        }
    }

    @Test
    void clearTexImageWithZeroOfAnotherDepthTypeClearsToZero() {
        final int texture = GLSMTextures.glGenTextures();
        final ByteBuffer value = BufferUtils.createByteBuffer(4).putFloat(0, 0.25f);
        final ByteBuffer out = BufferUtils.createByteBuffer(SLICE_SIZE * SLICE_SIZE * 4);
        try {
            GLSMTextures.glActiveTexture(GL13.GL_TEXTURE0);
            GLSMTextures.glBindTexture(GL11.GL_TEXTURE_2D, texture);
            GLSMTextures.glTexImage2D(GL11.GL_TEXTURE_2D, 0, GL30.GL_DEPTH_COMPONENT32F, SLICE_SIZE, SLICE_SIZE, 0, GL11.GL_DEPTH_COMPONENT, GL11.GL_FLOAT, (ByteBuffer) null);
            GLSMTextures.glClearTexImage(texture, 0, GL11.GL_DEPTH_COMPONENT, GL11.GL_FLOAT, value);
            GLSMTextures.glClearTexImage(texture, 0, GL11.GL_DEPTH_COMPONENT, GL11.GL_UNSIGNED_SHORT, BufferUtils.createByteBuffer(2));
            GLSMTextures.glGetTexImage(GL11.GL_TEXTURE_2D, 0, GL11.GL_DEPTH_COMPONENT, GL11.GL_FLOAT, out);
            for (int i = 0; i < SLICE_SIZE * SLICE_SIZE; i++) assertEquals(0.0f, out.getFloat(i * 4), "texel " + i);
        } finally {
            GLSMTextures.glDeleteTextures(texture);
        }
    }

    @Test
    void clearTexImageWithAValueOfAnotherDepthTypeIsUnsupported() {
        final int texture = GLSMTextures.glGenTextures();
        try {
            GLSMTextures.glActiveTexture(GL13.GL_TEXTURE0);
            GLSMTextures.glBindTexture(GL11.GL_TEXTURE_2D, texture);
            GLSMTextures.glTexImage2D(GL11.GL_TEXTURE_2D, 0, GL30.GL_DEPTH_COMPONENT32F, SLICE_SIZE, SLICE_SIZE, 0, GL11.GL_DEPTH_COMPONENT, GL11.GL_FLOAT, (ByteBuffer) null);
            final ByteBuffer nonZero = BufferUtils.createByteBuffer(2).putShort(0, (short) 1);
            assertThrows(UnsupportedOperationException.class, () -> GLSMTextures.glClearTexImage(texture, 0, GL11.GL_DEPTH_COMPONENT, GL11.GL_UNSIGNED_SHORT, nonZero));
        } finally {
            GLSMTextures.glDeleteTextures(texture);
        }
    }

    @Test
    void clearTexImageRejectsColorIntoADepthTexture() {
        final int texture = GLSMTextures.glGenTextures();
        final ByteBuffer depth = BufferUtils.createByteBuffer(4).putFloat(0, 0.25f);
        final ByteBuffer out = BufferUtils.createByteBuffer(SLICE_SIZE * SLICE_SIZE * 4);
        try {
            GLSMTextures.glActiveTexture(GL13.GL_TEXTURE0);
            GLSMTextures.glBindTexture(GL11.GL_TEXTURE_2D, texture);
            GLSMTextures.glTexImage2D(GL11.GL_TEXTURE_2D, 0, GL30.GL_DEPTH_COMPONENT32F, SLICE_SIZE, SLICE_SIZE, 0, GL11.GL_DEPTH_COMPONENT, GL11.GL_FLOAT, (ByteBuffer) null);
            GLSMTextures.glClearTexImage(texture, 0, GL11.GL_DEPTH_COMPONENT, GL11.GL_FLOAT, depth);
            GLSMQueries.glGetError();
            GLSMTextures.glClearTexImage(texture, 0, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, BufferUtils.createByteBuffer(4));
            assertEquals(GL11.GL_INVALID_OPERATION, GLSMQueries.glGetError());
            GLSMTextures.glGetTexImage(GL11.GL_TEXTURE_2D, 0, GL11.GL_DEPTH_COMPONENT, GL11.GL_FLOAT, out);
            for (int i = 0; i < SLICE_SIZE * SLICE_SIZE; i++) assertEquals(0.25f, out.getFloat(i * 4), "texel " + i);
        } finally {
            GLSMTextures.glDeleteTextures(texture);
        }
    }

    @Test
    void clearTexImageColorReachesBgraStorage() {
        final int texture = GLSMTextures.glGenTextures();
        final ByteBuffer color = MemoryUtil.memAlloc(4);
        try {
            GLSMTextures.glActiveTexture(GL13.GL_TEXTURE0);
            GLSMTextures.glBindTexture(GL11.GL_TEXTURE_2D, texture);
            GLSMTextures.glTexImage2D(GL11.GL_TEXTURE_2D, 0, GL11.GL_RGBA8, SLICE_SIZE, SLICE_SIZE, 0, GL12.GL_BGRA, GL12.GL_UNSIGNED_INT_8_8_8_8_REV, (IntBuffer) null);
            GlsmSdlHeadlessRig.putArgb(color, 0, CLEAR);
            GLSMTextures.glClearTexImage(texture, 0, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, color);
            assertUniform(readTextureLevel(texture, 0), CLEAR, "glClearTexImage with a color");
        } finally {
            MemoryUtil.memFree(color);
            GLSMTextures.glDeleteTextures(texture);
        }
    }

    @Test
    void clearTexImageOfALevelLeavesTheBaseOfAnUnsignedVolume() {
        final int texture = GLSMTextures.glGenTextures();
        final ByteBuffer texels = MemoryUtil.memAlloc(SLICE_SIZE * SLICE_SIZE * SLICE_SIZE * 4);
        try {
            MemoryUtil.memSet(MemoryUtil.memAddress(texels), 7, texels.capacity());
            GLSMTextures.glActiveTexture(GL13.GL_TEXTURE0);
            GLSMTextures.glBindTexture(GL12.GL_TEXTURE_3D, texture);
            GLSMTextures.glTexParameteri(GL12.GL_TEXTURE_3D, GL12.GL_TEXTURE_MAX_LEVEL, 1);
            for (int level = 0; level < 2; level++) {
                final int size = SLICE_SIZE >> level;
                GLSMTextures.glTexImage3D(GL12.GL_TEXTURE_3D, level, GL30.GL_RGBA8UI, size, size, size, 0, GL30.GL_RGBA_INTEGER, GL11.GL_UNSIGNED_BYTE, texels);
            }
            GLSMTextures.glClearTexImage(texture, 1, GL30.GL_RGBA_INTEGER, GL11.GL_UNSIGNED_BYTE, null);
            assertUniform(readIntegerVolumeSlice(texture, 0), 0x07070707, "level 0");
            assertUniform(readIntegerVolumeSlice(texture, 1), 0, "level 1");
        } finally {
            MemoryUtil.memFree(texels);
            GLSMTextures.glDeleteTextures(texture);
        }
    }

    private static int[] readIntegerVolumeSlice(int texture, int level) {
        final int size = SLICE_SIZE >> level;
        final IntBuffer out = BufferUtils.createIntBuffer(size * size);
        GLSMTextures.glBindTexture(GL12.GL_TEXTURE_3D, texture);
        GLSMTextures.glGetTexImage(GL12.GL_TEXTURE_3D, level, GL30.GL_RGBA_INTEGER, GL11.GL_UNSIGNED_BYTE, out);
        final int[] texels = new int[size * size];
        out.get(texels);
        return texels;
    }

    @ParameterizedTest
    @CsvSource({ "0x81A5, 0x1403, 2", "0x8CAC, 0x1406, 4" })
    void clearTexImageCopiesAMatchingDepthTexel(int internalFormat, int type, int texelBytes) {
        final int texture = GLSMTextures.glGenTextures();
        final ByteBuffer depth = BufferUtils.createByteBuffer(texelBytes);
        final ByteBuffer out = BufferUtils.createByteBuffer(SLICE_SIZE * SLICE_SIZE * texelBytes);
        if (type == GL11.GL_FLOAT) depth.putFloat(0, 0.25f);
        else depth.putShort(0, (short) 0x4000);
        try {
            GLSMTextures.glActiveTexture(GL13.GL_TEXTURE0);
            GLSMTextures.glBindTexture(GL11.GL_TEXTURE_2D, texture);
            GLSMTextures.glTexImage2D(GL11.GL_TEXTURE_2D, 0, internalFormat, SLICE_SIZE, SLICE_SIZE, 0, GL11.GL_DEPTH_COMPONENT, type, (ByteBuffer) null);
            GLSMTextures.glClearTexImage(texture, 0, GL11.GL_DEPTH_COMPONENT, type, depth);
            GLSMTextures.glGetTexImage(GL11.GL_TEXTURE_2D, 0, GL11.GL_DEPTH_COMPONENT, type, out);
            for (int i = 0; i < SLICE_SIZE * SLICE_SIZE; i++) {
                if (type == GL11.GL_FLOAT) assertEquals(0.25f, out.getFloat(i * texelBytes), "texel " + i);
                else assertEquals((short) 0x4000, out.getShort(i * texelBytes), "texel " + i);
            }
        } finally {
            GLSMTextures.glDeleteTextures(texture);
        }
    }

    @ParameterizedTest
    @CsvSource({ "0x1908, 0x8363, 1", "0x8D99, 0x1401, 1", "0x8D99, 0x1401, 0", "0x1902, 0x1406, 1", "0x84F9, 0x1401, 1" })
    void clearTexImageRejectsAValueTheTextureCannotHold(int format, int type, byte first) {
        final int texture = slicedTexture(GL11.GL_TEXTURE_2D, SLICE_SIZE, SLICE_SIZE, 1, 0, slice -> CLEAR);
        final ByteBuffer value = BufferUtils.createByteBuffer(16);
        value.put(0, first);
        try {
            GLSMQueries.glGetError();
            GLSMTextures.glClearTexImage(texture, 0, format, type, value);
            assertEquals(GL11.GL_INVALID_OPERATION, GLSMQueries.glGetError());
            assertUniform(readTextureLevel(texture, 0), CLEAR, "the rejected clear");
        } finally {
            GLSMTextures.glDeleteTextures(texture);
        }
    }

    private enum TextureUpload {
        TEX_IMAGE_1D(GL11.GL_TEXTURE_1D, 0, false, true),
        TEX_SUB_IMAGE_1D(GL11.GL_TEXTURE_1D, 0, true, true),
        TEX_IMAGE_3D(GL12.GL_TEXTURE_3D, 0, false, true),
        TEX_SUB_IMAGE_3D(GL12.GL_TEXTURE_3D, 0, true, true),
        SUB_IMAGE_1D_CLIENT(GL11.GL_TEXTURE_1D, 0, true, false),
        IMAGE_1D_LEVEL_1(GL11.GL_TEXTURE_1D, 1, false, false),
        IMAGE_3D_LEVEL_1(GL12.GL_TEXTURE_3D, 1, false, false);

        final int target;
        final int level;
        final boolean sub;
        final boolean pixelBuffer;

        TextureUpload(int target, int level, boolean sub, boolean pixelBuffer) {
            this.target = target;
            this.level = level;
            this.sub = sub;
            this.pixelBuffer = pixelBuffer;
        }
    }

    private static int uploadedTexel(int index) {
        return 0xFF102030 + index * 0x030201;
    }

    @ParameterizedTest(name = "{0}")
    @EnumSource(TextureUpload.class)
    void textureUploadsReachEveryDimension(TextureUpload upload) {
        final int target = upload.target;
        final int level = upload.level;
        final boolean volume = target == GL12.GL_TEXTURE_3D;
        final int extent = SLICE_SIZE >> level;
        final int rowTexels = volume ? extent * extent : 1;
        final int offset = upload.sub ? 1 : 0;
        final int count = upload.sub ? 2 : extent;
        final int height = volume ? SLICE_SIZE : 1;
        final int texture = slicedTexture(target, SLICE_SIZE, height, height, level, slice -> BASE);
        final int uploadedTexels = count * rowTexels;
        final int skip = upload.pixelBuffer ? 16 : 0;
        final ByteBuffer texels = BufferUtils.createByteBuffer(skip + uploadedTexels * 4);
        for (int i = 0; i < uploadedTexels; i++) GlsmSdlHeadlessRig.putArgb(texels, skip / 4 + i, uploadedTexel(i));
        int buffer = 0;
        try {
            if (upload.pixelBuffer) {
                buffer = GLSMBuffers.glGenBuffers();
                GLSMBuffers.glBindBuffer(GL21.GL_PIXEL_UNPACK_BUFFER, buffer);
                GLSMBuffers.glBufferData(GL21.GL_PIXEL_UNPACK_BUFFER, texels, GL15.GL_STREAM_DRAW);
            }
            switch (upload) {
                case TEX_IMAGE_1D -> GLSMTextures.glTexImage1D(target, level, GL11.GL_RGBA8, extent, 0, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, (long) skip);
                case TEX_SUB_IMAGE_1D -> GLSMTextures.glTexSubImage1D(target, level, offset, count, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, (long) skip);
                case TEX_IMAGE_3D -> GLSMTextures.glTexImage3D(target, level, GL11.GL_RGBA8, extent, extent, extent, 0, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, (long) skip);
                case TEX_SUB_IMAGE_3D -> GLSMTextures.glTexSubImage3D(target, level, 0, 0, offset, extent, extent, count, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, (long) skip);
                case SUB_IMAGE_1D_CLIENT -> GLSMTextures.glTexSubImage1D(target, level, offset, count, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, texels);
                case IMAGE_1D_LEVEL_1 -> GLSMTextures.glTexImage1D(target, level, GL11.GL_RGBA8, extent, 0, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, texels);
                case IMAGE_3D_LEVEL_1 -> GLSMTextures.glTexImage3D(target, level, GL11.GL_RGBA8, extent, extent, extent, 0, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, texels);
            }
            GLSMBuffers.glBindBuffer(GL21.GL_PIXEL_UNPACK_BUFFER, 0);

            final int[] expected = new int[extent * rowTexels];
            for (int i = 0; i < expected.length; i++) {
                final int uploaded = i - offset * rowTexels;
                expected[i] = uploaded >= 0 && uploaded < uploadedTexels ? uploadedTexel(uploaded) : BASE;
            }
            final int[] actual = new int[expected.length];
            final int slices = volume ? extent : 1;
            final int sliceTexels = expected.length / slices;
            for (int slice = 0; slice < slices; slice++) {
                final int[] texelsOfSlice = levelTexels(target, texture, SLICE_SIZE, height, level, slice);
                assertEquals(sliceTexels, texelsOfSlice.length, "texels in slice " + slice);
                System.arraycopy(texelsOfSlice, 0, actual, slice * sliceTexels, sliceTexels);
            }
            assertArrayEquals(expected, actual);
        } finally {
            GLSMBuffers.glBindBuffer(GL21.GL_PIXEL_UNPACK_BUFFER, 0);
            if (buffer != 0) GLSMBuffers.glDeleteBuffers(buffer);
            GLSMTextures.glDeleteTextures(texture);
        }
    }

    private void assertSlices(int target, int texture, int[] expected, String label) {
        for (int slice = 0; slice < expected.length; slice++) {
            assertUniform(levelTexels(target, texture, SLICE_SIZE, SLICE_SIZE, 0, slice), expected[slice], label + " slice " + slice);
        }
    }

    private static int generatedChain(int target, int width, int height, int depth, IntUnaryOperator sliceColor) {
        final int texture = slicedTexture(target, width, height, depth, mipLevels(width, height) - 1, sliceColor);
        GLSMTextures.glGenerateMipmap(target);
        return texture;
    }

    private static int slicedTexture(int target, int width, int height, int depth, int maxLevel, IntUnaryOperator sliceColor) {
        final int texture = GLSMTextures.glGenTextures();
        GLSMTextures.glActiveTexture(GL13.GL_TEXTURE0);
        GLSMTextures.glBindTexture(target, texture);
        GLSMTextures.glTexParameteri(target, GL11.GL_TEXTURE_MIN_FILTER, maxLevel > 0 ? GL11.GL_LINEAR_MIPMAP_LINEAR : GL11.GL_NEAREST);
        GLSMTextures.glTexParameteri(target, GL11.GL_TEXTURE_MAG_FILTER, GL11.GL_NEAREST);
        GLSMTextures.glTexParameteri(target, GL12.GL_TEXTURE_MAX_LEVEL, maxLevel);
        final int sliceTexels = width * height;
        final ByteBuffer texels = MemoryUtil.memAlloc(sliceTexels * depth * 4);
        try {
            for (int i = 0; i < sliceTexels * depth; i++) GlsmSdlHeadlessRig.putArgb(texels, i, sliceColor.applyAsInt(i / sliceTexels));
            switch (target) {
                case GL11.GL_TEXTURE_1D -> GLSMTextures.glTexImage1D(target, 0, GL11.GL_RGBA8, width, 0, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, texels);
                case GL11.GL_TEXTURE_2D -> GLSMTextures.glTexImage2D(target, 0, GL11.GL_RGBA8, width, height, 0, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, texels);
                default -> GLSMTextures.glTexImage3D(target, 0, GL11.GL_RGBA8, width, height, depth, 0, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, texels);
            }
        } finally {
            MemoryUtil.memFree(texels);
        }
        return texture;
    }

    private int[] levelTexels(int target, int texture, int width, int height, int level, int slice) {
        if (target == GL11.GL_TEXTURE_1D || target == GL11.GL_TEXTURE_2D) return readTextureLevel(target, texture, level);
        if (program == 0) {
            program = GlTestSupport.program(GlsmSdlHeadlessRig.FULLSCREEN_VERTEX, FETCH_SLICE.formatted(target == GL12.GL_TEXTURE_3D ? "sampler3D" : "sampler2DArray"));
            vao = GLSMVertexInput.glGenVertexArrays();
        }
        final int w = TextureInfo.mipLevelSize(width, level);
        final int h = TextureInfo.mipLevelSize(height, level);
        GlsmSdlHeadlessRig.beginFrame();
        GlsmSdlHeadlessRig.bindTarget();
        GLSMTextures.glActiveTexture(GL13.GL_TEXTURE0);
        GLSMTextures.glBindTexture(target, texture);
        GLSMPrograms.glUseProgram(program);
        GLSMPrograms.glUniform1i(GLSMPrograms.glGetUniformLocation(program, "tex"), 0);
        GLSMPrograms.glUniform2i(GLSMPrograms.glGetUniformLocation(program, "extent"), w, h);
        GLSMPrograms.glUniform1i(GLSMPrograms.glGetUniformLocation(program, "lod"), level);
        GLSMPrograms.glUniform1i(GLSMPrograms.glGetUniformLocation(program, "slice"), slice);
        GLSMVertexInput.glBindVertexArray(vao);
        GLSMDraws.glDrawArrays(GL11.GL_TRIANGLES, 0, 3);
        GLSMVertexInput.glBindVertexArray(0);
        GLSMPrograms.glUseProgram(0);
        return GlsmSdlHeadlessRig.readTarget(0, 0, w, h);
    }

    @AfterEach
    void deleteFetchProgram() {
        if (vao != 0) GLSMVertexInput.glDeleteVertexArrays(vao);
        if (program != 0) GLSMPrograms.glDeleteProgram(program);
        vao = 0;
        program = 0;
    }
}
