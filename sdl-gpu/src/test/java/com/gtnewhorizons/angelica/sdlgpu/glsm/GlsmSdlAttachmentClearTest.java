package com.gtnewhorizons.angelica.sdlgpu.glsm;

import com.gtnewhorizons.angelica.config.SystemProperties;
import com.gtnewhorizons.angelica.glsm.GLSMBlend;
import com.gtnewhorizons.angelica.glsm.GLSMDepthStencilAlpha;
import com.gtnewhorizons.angelica.glsm.GLSMFramebuffer;
import com.gtnewhorizons.angelica.glsm.suite.Draw;
import com.gtnewhorizons.angelica.glsm.suite.GlSuite;
import com.gtnewhorizons.angelica.glsm.suite.Tex;
import com.gtnewhorizons.angelica.glsm.testutil.Reflect;
import com.gtnewhorizons.angelica.sdlgpu.frame.FrameManager;
import com.gtnewhorizons.angelica.sdlgpu.resource.ResourceManager;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL30;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;

/** Which clears are drawn into the open render pass; their pixels are rows of ClearSuite. */
@Tag("glsm-sdl")
@ExtendWith(GlsmSdlFrameExtension.class)
class GlsmSdlAttachmentClearTest extends GlSuite {

    private static final int COLOR = GL11.GL_COLOR_BUFFER_BIT;
    private static final int DEPTH = GL11.GL_DEPTH_BUFFER_BIT;
    private static final int STENCIL = GL11.GL_STENCIL_BUFFER_BIT;

    private static FrameManager.FrameState frame() {
        return GlsmSdlHeadlessRig.frameManager().frame();
    }

    private static void disableInPassClear(boolean value) {
        Reflect.setStaticFinal(SystemProperties.class, "SDL_DISABLE_IN_PASS_CLEAR", boolean.class, value);
    }

    private Draw.Target targetWithAnOpenPass(int internalFormat) {
        final Draw.Target target = draw.target(internalFormat, Draw.TARGET_SIZE, Draw.TARGET_SIZE);
        GLSMDepthStencilAlpha.glClearDepth(0.9);
        GLSMFramebuffer.glClear(COLOR | DEPTH | STENCIL);
        programs.color(Tex.BLUE);
        draw.fill();
        assertNotEquals(0L, frame().renderPass, "the draw opens a pass");
        return target;
    }

    @ParameterizedTest(name = "{0}")
    @CsvSource({"depth, 0x100, true, 0xFF, false, 1", "depth with its mask off, 0x100, false, 0xFF, false, 0", "stencil through a mask, 0x400, true, 0x0F, false, 1",
        "color and depth with a scissor, 0x4100, true, 0xFF, true, 1"})
    void aClearInTheOpenPassDoesNotEndIt(String name, String mask, boolean depthMask, String stencilMask, boolean scissor, int inPass) {
        targetWithAnOpenPass(GL11.GL_RGBA8);
        final long pass = frame().renderPass;
        final int before = frame().inPassClearsThisFrame;
        GLSMDepthStencilAlpha.glDepthMask(depthMask);
        GLSMDepthStencilAlpha.glStencilMask(Integer.decode(stencilMask));
        if (scissor) Tex.scissor(0, 0, Draw.TARGET_SIZE / 2, Draw.TARGET_SIZE);
        GLSMFramebuffer.glClear(Integer.decode(mask));
        assertEquals(pass, frame().renderPass, "the pass stays open");
        assertEquals(before + inPass, frame().inPassClearsThisFrame);
    }

    @Test
    void theSwitchTurnsInPassClearsOffWithTheSameResult() {
        targetWithAnOpenPass(GL11.GL_RGBA8);
        final int before = frame().inPassClearsThisFrame;
        disableInPassClear(true);
        try {
            GLSMDepthStencilAlpha.glClearDepth(0.25);
            GLSMFramebuffer.glClear(DEPTH);
        } finally {
            disableInPassClear(false);
        }
        assertEquals(before, frame().inPassClearsThisFrame);
        for (float depth : Tex.readDepth(0, 0, Draw.TARGET_SIZE, Draw.TARGET_SIZE)) assertEquals(0.25f, depth, 1e-6f);
    }

    @Test
    void aColorMaskOfEveryChannelTheTargetHasIsAWholeClear() {
        targetWithAnOpenPass(GL30.GL_R8);
        final int before = frame().inPassClearsThisFrame;
        GLSMBlend.glColorMask(true, false, false, false);
        Tex.clear(0.6f, 0.0f, 0.0f, 1.0f);
        assertEquals(before, frame().inPassClearsThisFrame);
    }

    @Test
    void aSingleAspectClearLeavesTheTextureUndefined() {
        final Draw.Target target = draw.target();
        GLSMFramebuffer.glClear(DEPTH);
        final ResourceManager resources = GlsmSdlHeadlessRig.resourceManager();
        final long depth = resources.getFbo(target.fbo()).depthTexture;
        backend().nextFrame();
        assertFalse(resources.isTextureContentDefined(depth), "the stencil was never written, so the first pass must still clear it");
    }
}
