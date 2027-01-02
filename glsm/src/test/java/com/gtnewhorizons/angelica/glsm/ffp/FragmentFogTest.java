package com.gtnewhorizons.angelica.glsm.ffp;

import com.gtnewhorizons.angelica.glsm.GLCoreTest;
import com.gtnewhorizons.angelica.glsm.GLSMBlend;
import com.gtnewhorizons.angelica.glsm.GLSMFog;
import com.gtnewhorizons.angelica.glsm.GLSMTextures;
import com.gtnewhorizons.angelica.glsm.GLStateManager;
import com.gtnewhorizons.angelica.glsm.hooks.GLSMConfig;
import com.gtnewhorizons.angelica.glsm.states.FogState;
import org.joml.Matrix4f;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL30;

import java.util.function.IntSupplier;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

@GLCoreTest
class FragmentFogTest {

    @ParameterizedTest
    @CsvSource({ "0,true", "1,false", "1,true", "3,false", "3,true" })
    void variantsLink(int mode, boolean mirror) {
        final IntSupplier previous = FogState.setFragmentFog(() -> mode);
        GLSMConfig.colorMirror = mirror;
        GLSMFog.enableFog();
        final int texture = GL11.glGenTextures();
        try {
            link(mode, mirror);
            GLStateManager.ctx().lineQuadsActive = true;
            link(mode, mirror);
            GLStateManager.ctx().lineQuadsActive = false;

            GLSMTextures.glBindTexture(GL11.GL_TEXTURE_2D, texture);
            GLSMTextures.enableTexture();
            GLSMBlend.enableBlend();
            GLSMBlend.glBlendFunc(GL11.GL_SRC_COLOR, GL11.GL_ONE);
            assertTrue(CombinedGlint.begin(new Matrix4f()));
            link(mode, mirror);
        } finally {
            CombinedGlint.end();
            GLStateManager.ctx().lineQuadsActive = false;
            GLSMBlend.glBlendFunc(GL11.GL_ONE, GL11.GL_ZERO);
            GLSMBlend.disableBlend();
            GLSMTextures.disableTexture();
            GLSMTextures.glBindTexture(GL11.GL_TEXTURE_2D, 0);
            GL11.glDeleteTextures(texture);
            GLSMFog.disableFog();
            GLSMConfig.colorMirror = false;
            FogState.setFragmentFog(previous);
        }
    }

    private static void link(int mode, boolean mirror) {
        final FragmentKey fk = FragmentKey.fromState();
        final VertexKey vk = VertexKey.fromState(false, false, false, false, fk.enabledUnitMask());
        assertEquals(mode == FogState.FRAGMENT_OFF ? FogState.DISTANCE_EYE_PLANE_ABS : FogState.DISTANCE_EYE_RADIAL, vk.fogDistanceMode());
        assertEquals(mode == FogState.FRAGMENT_RADIAL_FADE, vk.fogFade());
        final Program program = Program.create(vk, fk, VertexShaderGenerator.generate(vk), FragmentShaderGenerator.generate(fk, vk));
        try {
            assertEquals(mirror ? 1 : -1, GL30.glGetFragDataLocation(program.getProgramId(), "mirrorColor"));
        } finally {
            program.destroy();
        }
    }
}
