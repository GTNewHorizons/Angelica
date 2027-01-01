package net.coderbot.iris.pipeline;

import com.gtnewhorizons.angelica.glsm.GLCoreTest;
import com.gtnewhorizons.angelica.glsm.GLSMDepthStencilAlpha;
import com.gtnewhorizons.angelica.glsm.GLSMFramebuffer;
import com.gtnewhorizons.angelica.glsm.GLSMMatrices;
import org.joml.Matrix4f;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;
import static org.lwjgl.opengl.GL30.GL_FRAMEBUFFER;

@GLCoreTest
class EffectsOverPackGLTest {
    @Test
    void eachEffectFindsItsMatricesAndAThrowRestoresAllAndDropsTheRest() {
        final var effects = new EffectsOverPack();
        final int main = GLSMFramebuffer.glGenFramebuffers(), target = GLSMFramebuffer.glGenFramebuffers();
        final StringBuilder drawn = new StringBuilder();
        for (final int number : new int[] {1, 2, 3}) {
            setState(number, number + 10, main);
            effects.add(() -> {
                drawn.append(state());
                setState(0, 1, 0);
                GLSMMatrices.glPushMatrix();
                if (number == 2) throw new IllegalStateException();
            });
        }
        setState(7, 8, main);
        assertThrows(IllegalStateException.class, () -> effects.draw(target, main));
        effects.draw(target, main);
        assertEquals("[1.0 11.0 2 true " + target + "][2.0 12.0 2 true " + target + "][7.0 8.0 1 false " + main + "]", drawn + state());
    }

    private static void setState(int x, int scale, int framebuffer) {
        GLSMMatrices.setModelViewMatrix(new Matrix4f().translation(x, 0, 0));
        GLSMMatrices.setProjectionMatrix(new Matrix4f().scaling(scale));
        GLSMDepthStencilAlpha.glDepthMask(false);
        GLSMFramebuffer.glBindFramebuffer(GL_FRAMEBUFFER, framebuffer);
    }

    private static String state() {
        return "[" + GLSMMatrices.getModelViewMatrix().m30() + " " + GLSMMatrices.getProjectionMatrix().m00() + " " + GLSMMatrices.getMatrixStackDepth(GLSMMatrices.getModelViewMatrix()) + " " + GLSMDepthStencilAlpha.isEffectiveDepthMaskEnabled() + " " + GLSMFramebuffer.getDrawFramebuffer() + "]";
    }
}
