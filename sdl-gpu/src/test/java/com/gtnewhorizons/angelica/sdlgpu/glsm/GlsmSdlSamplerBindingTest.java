package com.gtnewhorizons.angelica.sdlgpu.glsm;

import com.gtnewhorizons.angelica.glsm.GLSMTextures;
import com.gtnewhorizons.angelica.glsm.RenderSystem;
import com.gtnewhorizons.angelica.sdlgpu.SdlTestRig;
import com.gtnewhorizons.angelica.sdlgpu.frame.ContextState;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

@Tag("glsm-sdl")
@ExtendWith(GlsmSdlFrameExtension.class)
class GlsmSdlSamplerBindingTest {

    private static final int UNIT = 3;

    @Test
    void glsmDeleteClearsBothCaches() {
        final ContextState st = SdlTestRig.contextState();
        final int sampler = GLSMTextures.glGenSamplers();
        GLSMTextures.glBindSampler(UNIT, sampler);
        assertEquals(sampler, st.boundSamplerObjects[UNIT], "SDL unit binding");
        assertEquals(sampler, GLSMTextures.getSamplerBinding(UNIT), "GLSM unit binding");

        GLSMTextures.glDeleteSamplers(sampler);

        assertEquals(0, st.boundSamplerObjects[UNIT], "SDL must drop the deleted sampler");
        assertEquals(0, GLSMTextures.getSamplerBinding(UNIT), "GLSM must drop the deleted sampler");
    }

    @Test
    void renderSystemRebindAfterGlsmUnbindReachesSdl() {
        assertTrue(RenderSystem.supportsSamplerObjects(), "RenderSystem sampler calls would no-op and prove nothing");
        final ContextState st = SdlTestRig.contextState();
        final int sampler = RenderSystem.genSampler();
        try {
            RenderSystem.bindSamplerToUnit(UNIT, sampler);
            GLSMTextures.glBindSampler(UNIT, 0);
            assertEquals(0, st.boundSamplerObjects[UNIT], "setup: GLSM unbind must reach SDL");

            RenderSystem.bindSamplerToUnit(UNIT, sampler);

            assertEquals(sampler, st.boundSamplerObjects[UNIT], "RenderSystem skipped a bind SDL no longer holds");
        } finally {
            RenderSystem.destroySampler(sampler);
        }
    }

    @Test
    void unitCountMatchesTheSdlSamplerArray() {
        GLSMTextures.glBindSampler(0, 0);
        assertEquals(SdlTestRig.contextState().boundSamplerObjects.length, GLSMTextures.getSamplerUnitCount());
    }
}
