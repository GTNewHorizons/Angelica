package com.gtnewhorizons.angelica.glsm;

import com.gtnewhorizons.angelica.glsm.hooks.DeferredBlendHandler;
import com.gtnewhorizons.angelica.glsm.hooks.GLSMHooks;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL32;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

@GLCoreTest
public class IssuedState_GLTest {

    @AfterEach
    void reset() {
        GLSMHooks.blendHandler = null;
        GLSMBlend.setHudCacheOverride(false);
        GLSMBlend.setLayerBlending(false);
        GLStateManager.ctx().lineStippleActive = false;
        GLSMBlend.tryBlendFuncSeparate(GL11.GL_ONE, GL11.GL_ZERO, GL11.GL_ONE, GL11.GL_ZERO);
        GLSMBlend.disableBlend();
    }

    private static int[] factors(int buf) {
        final GLContextState c = GLStateManager.ctx();
        return new int[] {
            IssuedState.blendFactor(c, buf, IssuedState.SRC_RGB), IssuedState.blendFactor(c, buf, IssuedState.DST_RGB),
            IssuedState.blendFactor(c, buf, IssuedState.SRC_ALPHA), IssuedState.blendFactor(c, buf, IssuedState.DST_ALPHA)
        };
    }

    @Test
    void theHudAndTheLayersOverrideTheFactorsOfABuffer() {
        GLSMBlend.tryBlendFuncSeparate(GL11.GL_SRC_ALPHA, GL11.GL_ONE_MINUS_SRC_ALPHA, GL11.GL_ZERO, GL11.GL_ONE);
        GLSMBlend.glBlendFuncSeparatei(1, GL11.GL_ONE, GL11.GL_ONE, GL11.GL_ZERO, GL11.GL_ZERO);
        GLSMBlend.setHudCacheOverride(true);
        assertArrayEquals(new int[] {GL11.GL_SRC_ALPHA, GL11.GL_ONE_MINUS_SRC_ALPHA, GL11.GL_ONE, GL11.GL_ONE_MINUS_SRC_ALPHA}, factors(0));

        GLSMBlend.setLayerBlending(true);
        assertArrayEquals(new int[] {GL11.GL_ONE, GL11.GL_ONE, GL11.GL_ZERO, GL11.GL_ONE}, factors(1));
    }

    @Test
    void blendReadsStayOnTheOverrideWhileGameCallsAreDeferred() {
        GLSMBlend.tryBlendFuncSeparate(GL11.GL_SRC_ALPHA, GL11.GL_ONE, GL11.GL_ONE, GL11.GL_ZERO);
        GLSMHooks.blendHandler = new LockedOverride();
        GLSMBlend.glBlendFunc(GL11.GL_DST_COLOR, GL11.GL_ZERO);
        GLSMBlend.enableBlend();
        assertArrayEquals(new int[] {GL11.GL_SRC_ALPHA, GL11.GL_ONE, GL11.GL_ONE, GL11.GL_ZERO}, factors(0));
        assertFalse(IssuedState.blendEnabled(GLStateManager.ctx(), 0));
    }

    @Test
    void lineStippleForcesTheFirstProvokingVertex() {
        final GLContextState c = GLStateManager.ctx();
        assertEquals(GL32.GL_LAST_VERTEX_CONVENTION, IssuedState.provokingVertex(c));
        c.lineStippleActive = true;
        assertEquals(GL32.GL_FIRST_VERTEX_CONVENTION, IssuedState.provokingVertex(c));
    }

    @Test
    void genericIssuedGenerationMovesOnlyWithAChange() {
        final GLContextState c = GLStateManager.ctx();
        GLSMCurrentAttribs.glVertexAttrib4f(5, 1.0f, 2.0f, 3.0f, 4.0f);
        int generation = c.genericIssuedGeneration;
        GLSMCurrentAttribs.glVertexAttrib4f(5, 1.0f, 2.0f, 3.0f, 4.0f);
        GLSMCurrentAttribs.replayGenericCurrent(c);
        assertEquals(generation, c.genericIssuedGeneration);
        GLSMCurrentAttribs.glVertexAttribI4i(5, Float.floatToRawIntBits(1.0f), Float.floatToRawIntBits(2.0f), Float.floatToRawIntBits(3.0f), Float.floatToRawIntBits(4.0f));
        assertEquals(++generation, c.genericIssuedGeneration, "kind alone changed");
        GLSMCurrentAttribs.glVertexAttrib4f(5, 1.0f, 2.0f, 3.0f, 5.0f);
        assertEquals(++generation, c.genericIssuedGeneration);
    }

    private static final class LockedOverride implements DeferredBlendHandler {
        @Override public boolean isBlendLocked() { return true; }
        @Override public boolean isOverrideHeld() { return true; }
        @Override public void deferBlendModeToggle(boolean enabled) {}
        @Override public void deferBlendFunc(int srcRgb, int dstRgb, int srcAlpha, int dstAlpha) {}
        @Override public void flushDeferredBlend() {}
    }
}
