package com.gtnewhorizons.angelica.sdlgpu.pipeline;

import com.gtnewhorizons.angelica.sdlgpu.SDLGPURenderBackend;
import com.gtnewhorizons.angelica.sdlgpu.SdlAsserts;
import com.gtnewhorizons.angelica.sdlgpu.SdlTestRig;
import com.gtnewhorizons.angelica.sdlgpu.frame.ContextState;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL14;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.lwjgl.sdl.SDLGPU.SDL_GPU_BLENDFACTOR_ONE;
import static org.lwjgl.sdl.SDLGPU.SDL_GPU_BLENDFACTOR_ONE_MINUS_SRC_ALPHA;
import static org.lwjgl.sdl.SDLGPU.SDL_GPU_BLENDFACTOR_SRC_ALPHA;
import static org.lwjgl.sdl.SDLGPU.SDL_GPU_BLENDFACTOR_ZERO;
import static org.lwjgl.sdl.SDLGPU.SDL_GPU_BLENDOP_ADD;
import static org.lwjgl.sdl.SDLGPU.SDL_GPU_BLENDOP_MAX;
import static org.lwjgl.sdl.SDLGPU.SDL_GPU_BLENDOP_REVERSE_SUBTRACT;
import static org.lwjgl.sdl.SDLGPU.SDL_GPU_BLENDOP_SUBTRACT;
import static org.lwjgl.sdl.SDLGPU.SDL_GPU_COLORCOMPONENT_A;
import static org.lwjgl.sdl.SDLGPU.SDL_GPU_COLORCOMPONENT_G;

class IndexedBlendStateTest {

    private SDLGPURenderBackend backend;
    private ContextState st;

    @BeforeEach
    void resetBlend() {
        backend = new SDLGPURenderBackend();
        st = SdlTestRig.contextState();
        defaultBlend();
    }

    @AfterEach
    void restoreBlend() {
        defaultBlend();
    }

    private void defaultBlend() {
        backend.blendFuncSeparate(GL11.GL_ONE, GL11.GL_ZERO, GL11.GL_ONE, GL11.GL_ZERO);
        backend.blendEquationSeparate(GL14.GL_FUNC_ADD, GL14.GL_FUNC_ADD);
        backend.colorMask(true, true, true, true);
        backend.disable(GL11.GL_BLEND);
    }

    private void assertEquationAndMask(int drawBuffer, int colorOp, int alphaOp, int mask, String when) {
        assertEquals(colorOp, st.pipeline.colorBlendOps[drawBuffer], when + ": color blend op of draw buffer " + drawBuffer);
        assertEquals(alphaOp, st.pipeline.alphaBlendOps[drawBuffer], when + ": alpha blend op of draw buffer " + drawBuffer);
        assertEquals(mask, st.pipeline.colorWriteMasks[drawBuffer], when + ": color write mask of draw buffer " + drawBuffer);
    }

    @Test
    void indexedBlendFuncChangesOnlyThatDrawBuffer() {
        backend.blendFuncSeparatei(1, GL11.GL_SRC_ALPHA, GL11.GL_ONE_MINUS_SRC_ALPHA, GL11.GL_ONE, GL11.GL_ONE);

        for (int i = 0; i < ContextState.MAX_COLOR_ATTACHMENTS; i++) {
            if (i == 1) {
                SdlAsserts.assertBlendFactors(st.pipeline, i, SDL_GPU_BLENDFACTOR_SRC_ALPHA, SDL_GPU_BLENDFACTOR_ONE_MINUS_SRC_ALPHA, SDL_GPU_BLENDFACTOR_ONE, SDL_GPU_BLENDFACTOR_ONE, "indexed override");
            } else {
                SdlAsserts.assertBlendFactors(st.pipeline, i, SDL_GPU_BLENDFACTOR_ONE, SDL_GPU_BLENDFACTOR_ZERO, SDL_GPU_BLENDFACTOR_ONE, SDL_GPU_BLENDFACTOR_ZERO, "indexed override");
            }
        }
    }

    @Test
    void globalBlendFuncSetsEveryDrawBuffer() {
        backend.blendFuncSeparatei(2, GL11.GL_ONE, GL11.GL_ONE, GL11.GL_ONE, GL11.GL_ONE);
        backend.blendFuncSeparate(GL11.GL_SRC_ALPHA, GL11.GL_ONE_MINUS_SRC_ALPHA, GL11.GL_ONE, GL11.GL_ZERO);

        for (int i = 0; i < ContextState.MAX_COLOR_ATTACHMENTS; i++) {
            SdlAsserts.assertBlendFactors(st.pipeline, i, SDL_GPU_BLENDFACTOR_SRC_ALPHA, SDL_GPU_BLENDFACTOR_ONE_MINUS_SRC_ALPHA, SDL_GPU_BLENDFACTOR_ONE, SDL_GPU_BLENDFACTOR_ZERO, "global set");
        }
    }

    @Test
    void indexedEquationAndMaskChangeOnlyThatDrawBuffer() {
        backend.blendEquationSeparatei(1, GL14.GL_FUNC_REVERSE_SUBTRACT, GL14.GL_MAX);
        backend.colorMaski(3, false, true, false, true);

        for (int i = 0; i < ContextState.MAX_COLOR_ATTACHMENTS; i++) {
            final int colorOp = i == 1 ? SDL_GPU_BLENDOP_REVERSE_SUBTRACT : SDL_GPU_BLENDOP_ADD;
            final int alphaOp = i == 1 ? SDL_GPU_BLENDOP_MAX : SDL_GPU_BLENDOP_ADD;
            final int mask = i == 3 ? SDL_GPU_COLORCOMPONENT_G | SDL_GPU_COLORCOMPONENT_A : PipelineCache.COLOR_WRITE_ALL;
            assertEquationAndMask(i, colorOp, alphaOp, mask, "indexed override");
        }
    }

    @Test
    void globalEquationAndMaskSetEveryDrawBuffer() {
        backend.blendEquationSeparatei(2, GL14.GL_FUNC_REVERSE_SUBTRACT, GL14.GL_MAX);
        backend.colorMaski(2, false, false, false, false);
        backend.blendEquationSeparate(GL14.GL_FUNC_SUBTRACT, GL14.GL_FUNC_ADD);
        backend.colorMask(false, true, false, true);

        for (int i = 0; i < ContextState.MAX_COLOR_ATTACHMENTS; i++) {
            assertEquationAndMask(i, SDL_GPU_BLENDOP_SUBTRACT, SDL_GPU_BLENDOP_ADD, SDL_GPU_COLORCOMPONENT_G | SDL_GPU_COLORCOMPONENT_A, "global set");
        }
    }

    @Test
    void indexedEnableSetsOnlyThatDrawBuffer() {
        backend.enablei(GL11.GL_BLEND, 2);

        for (int i = 0; i < ContextState.MAX_COLOR_ATTACHMENTS; i++) {
            assertEquals(i == 2, st.pipeline.blendEnabledPerDrawBuffer[i], "blend enable of draw buffer " + i);
        }
    }

    @Test
    void outOfRangeIndexedBlendFuncIsIgnored() {
        final int pastEnd = ContextState.MAX_COLOR_ATTACHMENTS;
        backend.blendFuncSeparatei(pastEnd, GL11.GL_ONE, GL11.GL_ONE, GL11.GL_ONE, GL11.GL_ONE);
        backend.blendFuncSeparatei(-1, GL11.GL_ONE, GL11.GL_ONE, GL11.GL_ONE, GL11.GL_ONE);
        backend.blendEquationSeparatei(pastEnd, GL14.GL_FUNC_SUBTRACT, GL14.GL_FUNC_SUBTRACT);
        backend.blendEquationSeparatei(-1, GL14.GL_FUNC_SUBTRACT, GL14.GL_FUNC_SUBTRACT);
        backend.colorMaski(pastEnd, false, false, false, false);
        backend.colorMaski(-1, false, false, false, false);

        for (int i = 0; i < ContextState.MAX_COLOR_ATTACHMENTS; i++) {
            SdlAsserts.assertBlendFactors(st.pipeline, i, SDL_GPU_BLENDFACTOR_ONE, SDL_GPU_BLENDFACTOR_ZERO, SDL_GPU_BLENDFACTOR_ONE, SDL_GPU_BLENDFACTOR_ZERO, "out of range ignored");
            assertEquationAndMask(i, SDL_GPU_BLENDOP_ADD, SDL_GPU_BLENDOP_ADD, PipelineCache.COLOR_WRITE_ALL, "out of range ignored");
        }
    }
}
