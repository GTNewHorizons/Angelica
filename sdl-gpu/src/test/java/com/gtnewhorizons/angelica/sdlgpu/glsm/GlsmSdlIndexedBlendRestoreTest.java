package com.gtnewhorizons.angelica.sdlgpu.glsm;

import com.gtnewhorizons.angelica.glsm.GLSMAttribStack;
import com.gtnewhorizons.angelica.glsm.GLSMBlend;
import com.gtnewhorizons.angelica.glsm.RenderSystem;
import com.gtnewhorizons.angelica.sdlgpu.SdlAsserts;
import com.gtnewhorizons.angelica.sdlgpu.SdlTestRig;
import com.gtnewhorizons.angelica.sdlgpu.frame.ContextState;
import com.gtnewhorizons.angelica.sdlgpu.pipeline.PipelineCache;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL14;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.lwjgl.sdl.SDLGPU.SDL_GPU_BLENDFACTOR_ONE;
import static org.lwjgl.sdl.SDLGPU.SDL_GPU_BLENDFACTOR_ONE_MINUS_SRC_ALPHA;
import static org.lwjgl.sdl.SDLGPU.SDL_GPU_BLENDFACTOR_SRC_ALPHA;
import static org.lwjgl.sdl.SDLGPU.SDL_GPU_BLENDOP_ADD;
import static org.lwjgl.sdl.SDLGPU.SDL_GPU_BLENDOP_MAX;
import static org.lwjgl.sdl.SDLGPU.SDL_GPU_BLENDOP_SUBTRACT;
import static org.lwjgl.sdl.SDLGPU.SDL_GPU_COLORCOMPONENT_B;
import static org.lwjgl.sdl.SDLGPU.SDL_GPU_COLORCOMPONENT_R;

@Tag("glsm-sdl")
@ExtendWith(GlsmSdlFrameExtension.class)
class GlsmSdlIndexedBlendRestoreTest {

    private static PipelineCache pipeline() {
        return SdlTestRig.contextState().pipeline;
    }

    private static void vanillaBlendFunc() {
        GLSMBlend.tryBlendFuncSeparate(GL11.GL_SRC_ALPHA, GL11.GL_ONE_MINUS_SRC_ALPHA, GL11.GL_ONE, GL11.GL_ONE_MINUS_SRC_ALPHA);
    }

    @Test
    void vanillaBlendFuncAfterIndexedOverrideReachesEveryDrawBuffer() {
        try {
            vanillaBlendFunc();
            RenderSystem.blendFuncSeparatei(1, GL11.GL_ONE, GL11.GL_ONE, GL11.GL_ONE, GL11.GL_ONE);

            final PipelineCache p = pipeline();
            SdlAsserts.assertBlendFactors(p, 1, SDL_GPU_BLENDFACTOR_ONE, SDL_GPU_BLENDFACTOR_ONE, SDL_GPU_BLENDFACTOR_ONE, SDL_GPU_BLENDFACTOR_ONE, "override");
            SdlAsserts.assertBlendFactors(p, 0, SDL_GPU_BLENDFACTOR_SRC_ALPHA, SDL_GPU_BLENDFACTOR_ONE_MINUS_SRC_ALPHA, SDL_GPU_BLENDFACTOR_ONE, SDL_GPU_BLENDFACTOR_ONE_MINUS_SRC_ALPHA, "override");

            vanillaBlendFunc();

            for (int i = 0; i < ContextState.MAX_COLOR_ATTACHMENTS; i++) {
                SdlAsserts.assertBlendFactors(p, i, SDL_GPU_BLENDFACTOR_SRC_ALPHA, SDL_GPU_BLENDFACTOR_ONE_MINUS_SRC_ALPHA, SDL_GPU_BLENDFACTOR_ONE, SDL_GPU_BLENDFACTOR_ONE_MINUS_SRC_ALPHA, "restore");
            }
            assertFalse(GLSMBlend.getBlendState().isFuncUnknown(), "restore forward must clear the unknown flag");
        } finally {
            GLSMBlend.tryBlendFuncSeparate(GL11.GL_ONE, GL11.GL_ZERO, GL11.GL_ONE, GL11.GL_ZERO);
        }
    }

    @Test
    void indexedEquationAndColorMaskReachOnlyTheirTargetAndSurvivePushPop() {
        final int base = GLSMAttribStack.getAttribDepth();
        final PipelineCache p = pipeline();
        try {
            GLSMBlend.glBlendEquationSeparatei(1, GL14.GL_FUNC_SUBTRACT, GL14.GL_MAX);
            GLSMBlend.glColorMaski(1, true, false, true, false);
            assertEquals(SDL_GPU_BLENDOP_SUBTRACT, p.colorBlendOps[1], "color op of draw buffer 1 before the push");

            GLSMAttribStack.glPushAttrib(GL11.GL_COLOR_BUFFER_BIT);
            GLSMBlend.glBlendEquationSeparatei(1, GL14.GL_FUNC_ADD, GL14.GL_FUNC_ADD);
            GLSMBlend.glColorMaski(1, true, true, true, true);
            assertEquals(SDL_GPU_BLENDOP_ADD, p.colorBlendOps[1], "color op inside the push");
            assertEquals(PipelineCache.COLOR_WRITE_ALL, p.colorWriteMasks[1], "mask inside the push");
            GLSMAttribStack.glPopAttrib();

            assertEquals(SDL_GPU_BLENDOP_SUBTRACT, p.colorBlendOps[1], "color op after the pop");
            assertEquals(SDL_GPU_BLENDOP_MAX, p.alphaBlendOps[1], "alpha op after the pop");
            assertEquals(SDL_GPU_COLORCOMPONENT_R | SDL_GPU_COLORCOMPONENT_B, p.colorWriteMasks[1], "mask after the pop");
            assertEquals(SDL_GPU_BLENDOP_ADD, p.colorBlendOps[0], "color op of draw buffer 0 after the pop");
        } finally {
            while (GLSMAttribStack.getAttribDepth() > base) GLSMAttribStack.glPopAttrib();
            GLSMBlend.glBlendEquationSeparatei(1, GL14.GL_FUNC_ADD, GL14.GL_FUNC_ADD);
            GLSMBlend.glColorMaski(1, true, true, true, true);
        }
    }
}
