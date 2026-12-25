package com.gtnewhorizons.angelica.glsm.ffp;

import com.gtnewhorizons.angelica.glsm.GLCoreTest;
import com.gtnewhorizons.angelica.glsm.GLSMDraws;
import com.gtnewhorizons.angelica.glsm.GLSMPrograms;
import com.gtnewhorizons.angelica.glsm.GLSMRasterizer;
import com.gtnewhorizons.angelica.glsm.GLStateManager;
import com.gtnewhorizons.angelica.glsm.hooks.DeferredBlendHandler;
import com.gtnewhorizons.angelica.glsm.hooks.GLSMHooks;
import com.gtnewhorizons.angelica.glsm.hooks.PendingProgramSelection;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.lwjgl.opengl.GL11;

import java.util.ArrayList;
import java.util.List;

import static com.gtnewhorizons.angelica.glsm.GlTestSupport.drainErrors;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

@GLCoreTest
class InstancedFFPDrawGLTest {

    private static final int PARITY_SIZE = 256;

    private static final List<String> log = new ArrayList<>();

    private static final PendingProgramSelection LOGGING_SELECTION = () -> log.add("resolve");

    private static final class LoggingBlendHandler implements DeferredBlendHandler {
        @Override
        public boolean isBlendLocked() {
            return false;
        }

        @Override
        public boolean isOverrideHeld() {
            return false;
        }

        @Override
        public void deferBlendModeToggle(boolean enabled) {}

        @Override
        public void deferBlendFunc(int srcRgb, int dstRgb, int srcAlpha, int dstAlpha) {}

        @Override
        public void flushDeferredBlend() {
            log.add("flush");
        }
    }

    private static boolean capturing;

    @BeforeAll
    static void registerForeignDrawEndListener() {
        capturing = true;
        GLSMHooks.FOREIGN_DRAW_END.addListener(event -> {
            if (capturing) log.add("listener");
        });
    }

    @AfterAll
    static void stopCapturing() {
        capturing = false;
    }

    @AfterEach
    void cleanup() {
        GLSMHooks.pendingProgramSelection = null;
        GLSMHooks.blendHandler = null;
        log.clear();
        FfpFixture.resetFfpState();
        WeatherParityFixture.deleteResources();
    }

    @Test
    void drawArraysResolvesBeforeFlushDeferredBlend() {
        GLSMHooks.pendingProgramSelection = LOGGING_SELECTION;
        GLSMHooks.blendHandler = new LoggingBlendHandler();

        GLSMDraws.glDrawArrays(GL11.GL_TRIANGLES, 0, 0);
        drainErrors();

        assertEquals(List.of("resolve", "flush"), log);
    }

    @Test
    void resolveIsSuppressedWhileDisplayListIsRecording() {
        GLSMHooks.pendingProgramSelection = LOGGING_SELECTION;
        final int list = GLSMDraws.glGenLists(1);

        GLSMDraws.glNewList(list, GL11.GL_COMPILE);
        GLSMHooks.resolvePendingProgram();
        assertTrue(log.isEmpty());
        GLSMDraws.glEndList();

        GLSMHooks.resolvePendingProgram();
        assertEquals(List.of("resolve"), log);
    }

    @Test
    void nestedForeignDrawsResolveOnceAtOutermostEndBeforeListeners() {
        GLSMHooks.pendingProgramSelection = LOGGING_SELECTION;

        GLStateManager.beginForeignDraw();
        GLStateManager.beginForeignDraw();
        GLStateManager.endForeignDraw();
        assertTrue(log.isEmpty());

        GLStateManager.endForeignDraw();
        assertEquals(List.of("resolve", "listener"), log);
    }

    @Test
    void weatherColumnsMatchTessellatedReference() {
        GLSMRasterizer.glViewport(0, 0, PARITY_SIZE, PARITY_SIZE);
        WeatherParityFixture.setupScene();

        FfpFixture.activateFfp();

        final WeatherParityFixture.Spec[] specs = WeatherParityFixture.specs();

        FfpFixture.clear();
        WeatherParityFixture.drawReference(specs);
        final int[] reference = FfpFixture.readRegion(PARITY_SIZE);

        FfpFixture.clear();
        WeatherParityFixture.drawInstanced(specs);
        final int[] instanced = FfpFixture.readRegion(PARITY_SIZE);

        assertEquals(GL11.GL_NO_ERROR, GL11.glGetError(), "parity draws must not raise a GL error");
        WeatherParityFixture.assertPixelParity(reference, instanced, PARITY_SIZE, 0xFF000000, pixel -> "0x" + Integer.toHexString(pixel));
    }

    @Test
    void instancedSourceUsesInstanceAttribs() {
        GLSMPrograms.setFfpInstancing(Instancing.TEMPLATE);
        final VertexKey key = VertexKey.fromState(true, true, false, false, 0b10);
        GLSMPrograms.setFfpInstancing(Instancing.NONE);

        final String source = VertexShaderGenerator.generate(key);
        assertTrue(source.contains("a_InstRow0"), "instance matrix attribs declared");
        assertTrue(source.contains("mat4 instMV"), "instance matrix used as modelview");
        assertTrue(source.contains("a_InstColor"), "instance color multiplier used");
        assertTrue(source.contains("a_InstLightmap"), "instance lightmap coord used");
        assertFalse(source.contains("u_MVPMatrix * pos4"), "uniform MVP transform unused in instanced variant");
    }
}
