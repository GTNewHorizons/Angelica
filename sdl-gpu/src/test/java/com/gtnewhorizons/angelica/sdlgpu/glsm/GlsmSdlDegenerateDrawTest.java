package com.gtnewhorizons.angelica.sdlgpu.glsm;

import com.gtnewhorizons.angelica.glsm.GLSMDraws;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.lwjgl.opengl.GL11;

import static com.gtnewhorizons.angelica.sdlgpu.glsm.GlsmSdlHeadlessRig.RED;

@Tag("glsm-sdl")
@ExtendWith(GlsmSdlFrameExtension.class)
class GlsmSdlDegenerateDrawTest {

    @Test
    void aNegativeCountLeavesTheFollowingDrawIntact() {
        GLSMDraws.glDrawArrays(GL11.GL_TRIANGLES, 0, -3);
        GlsmSdlHeadlessRig.solidQuad(1.0f, 0.0f, 0.0f);
        GlsmSdlHeadlessRig.assertUniform(GlsmSdlHeadlessRig.readTarget(), RED, "after a drawArrays with count -3");
    }
}
