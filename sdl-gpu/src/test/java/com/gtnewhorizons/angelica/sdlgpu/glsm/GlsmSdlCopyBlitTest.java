package com.gtnewhorizons.angelica.sdlgpu.glsm;

import com.gtnewhorizons.angelica.glsm.GLSMFramebuffer;
import com.gtnewhorizons.angelica.glsm.GLSMTextures;
import com.gtnewhorizons.angelica.glsm.testutil.Reflect;
import com.gtnewhorizons.angelica.sdlgpu.SdlTestRig;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL30;

import java.nio.ByteBuffer;
import org.lwjgl.sdl.SDLGPU;

import static com.gtnewhorizons.angelica.sdlgpu.glsm.GlsmSdlHeadlessRig.BLUE;
import static com.gtnewhorizons.angelica.sdlgpu.glsm.GlsmSdlHeadlessRig.SIZE;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

@Tag("glsm-sdl")
@ExtendWith(GlsmSdlFrameExtension.class)
class GlsmSdlCopyBlitTest {

    @BeforeAll
    static void installFinalTarget() {
        GlsmSdlHeadlessRig.installFinalTarget(SIZE, SIZE);
    }

    @AfterAll
    static void dropFinalTarget() {
        GlsmSdlHeadlessRig.dropFinalTarget();
    }

    @Test
    void aFramebufferWithoutDepthDoesNotKeepThePreviousDepthFormat() {
        final int color = GlsmSdlHeadlessRig.createSolidTexture(BLUE);
        GLSMFramebuffer.glBindFramebuffer(GL30.GL_FRAMEBUFFER, 0);
        assertTrue(SdlTestRig.contextState().pipeline.hasDepthTarget, "the default framebuffer has depth");
        final int fbo = GlsmSdlHeadlessRig.fboWithColor(color, 0);
        try {
            assertFalse(SdlTestRig.contextState().pipeline.hasDepthTarget, "a pipeline built for depth cannot be used in this framebuffer's render pass");
        } finally {
            GLSMFramebuffer.glBindFramebuffer(GL30.GL_FRAMEBUFFER, 0);
            GLSMFramebuffer.glDeleteFramebuffers(fbo);
            GLSMTextures.glDeleteTextures(color);
        }
    }

    @Test
    void aDepthOnlyFramebufferDoesNotKeepThePreviousColorFormats() {
        final int hdr = GlsmSdlHeadlessRig.newNearestTexture();
        GLSMTextures.glTexImage2D(GL11.GL_TEXTURE_2D, 0, GL30.GL_RGBA16F, 2, 2, 0, GL11.GL_RGBA, GL11.GL_FLOAT, (ByteBuffer) null);
        final int depth = GlsmSdlHeadlessRig.newNearestTexture();
        GLSMTextures.glTexImage2D(GL11.GL_TEXTURE_2D, 0, GL30.GL_DEPTH_COMPONENT32F, 2, 2, 0, GL11.GL_DEPTH_COMPONENT, GL11.GL_FLOAT, (ByteBuffer) null);
        final int depthFbo = GLSMFramebuffer.glGenFramebuffers();
        GLSMFramebuffer.glBindFramebuffer(GL30.GL_FRAMEBUFFER, depthFbo);
        GLSMFramebuffer.glFramebufferTexture2D(GL30.GL_FRAMEBUFFER, GL30.GL_DEPTH_ATTACHMENT, GL11.GL_TEXTURE_2D, depth, 0);
        final int hdrFbo = GlsmSdlHeadlessRig.fboWithColor(hdr, 0);
        try {
            GLSMFramebuffer.glBindFramebuffer(GL30.GL_FRAMEBUFFER, depthFbo);
            final int[] formats = Reflect.get(SdlTestRig.contextState().pipeline, "colorTargetFormats");
            assertArrayEquals(new int[] { SDLGPU.SDL_GPU_TEXTUREFORMAT_R8G8B8A8_UNORM }, formats, "a missing color attachment draws into the RGBA8 dummy target");
        } finally {
            GLSMFramebuffer.glBindFramebuffer(GL30.GL_FRAMEBUFFER, 0);
            GLSMFramebuffer.glDeleteFramebuffers(depthFbo);
            GLSMFramebuffer.glDeleteFramebuffers(hdrFbo);
            GLSMTextures.glDeleteTextures(hdr);
            GLSMTextures.glDeleteTextures(depth);
        }
    }
}
