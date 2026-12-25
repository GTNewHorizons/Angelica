package com.gtnewhorizons.angelica.sdlgpu.glsm;

import com.gtnewhorizons.angelica.glsm.GLSMDraws;
import com.gtnewhorizons.angelica.glsm.GLSMFramebuffer;
import com.gtnewhorizons.angelica.glsm.GLSMPrograms;
import com.gtnewhorizons.angelica.glsm.GLSMTextures;
import com.gtnewhorizons.angelica.glsm.GLSMVertexInput;
import com.gtnewhorizons.angelica.glsm.GlTestSupport;
import com.gtnewhorizons.angelica.glsm.testutil.Reflect;
import com.gtnewhorizons.angelica.glsm.texture.TextureInfo;
import com.gtnewhorizons.angelica.sdlgpu.SDLGPUGate;
import com.gtnewhorizons.angelica.sdlgpu.device.Device;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL12;
import org.lwjgl.opengl.GL13;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL30;
import org.lwjgl.system.MemoryUtil;
import org.opentest4j.AssertionFailedError;

import java.nio.ByteBuffer;
import java.util.function.IntUnaryOperator;

import static com.gtnewhorizons.angelica.sdlgpu.glsm.GlsmSdlHeadlessRig.assertUniform;
import static com.gtnewhorizons.angelica.sdlgpu.glsm.GlsmSdlHeadlessRig.createSolidMipTexture;
import static com.gtnewhorizons.angelica.sdlgpu.glsm.GlsmSdlHeadlessRig.readTextureLevel;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assumptions.assumeFalse;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

@Tag("glsm-sdl")
@ExtendWith({GlsmSdlFrameExtension.class, GlsmSdlTransferThread.class})
class GlsmSdlMipAttachmentTest {

    private static final int CLEAR = 0xFF204080;
    private static final int BASE = 0xFF10C030;
    private static final int SLICE_SIZE = 4;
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

    private int program;
    private int vao;

    @Test
    void sdlVulkanMipgenStillBreaksNonSquareOrVolumeChains() {
        final Device device = SDLGPUGate.device();
        assumeTrue(device.needsMipBlitChain());
        final String vulkanDriver = GlsmSdlHeadlessRig.vulkanDriver() + " " + device.getDriverInfo();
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
