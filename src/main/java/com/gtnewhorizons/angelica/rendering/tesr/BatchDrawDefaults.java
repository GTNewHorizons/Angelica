package com.gtnewhorizons.angelica.rendering.tesr;

import com.gtnewhorizon.gtnhlib.client.renderer.MatrixHelper;
import com.gtnewhorizons.angelica.api.tesr.BatchDrawState;
import com.gtnewhorizons.angelica.glsm.GLSMFramebuffer;
import com.gtnewhorizons.angelica.glsm.GLSMMatrices;
import com.gtnewhorizons.angelica.glsm.GLSMPrograms;
import com.gtnewhorizons.angelica.glsm.GLSMTextures;
import com.gtnewhorizons.angelica.glsm.hooks.TextureUtilHooks;
import net.coderbot.iris.gl.blending.DepthColorStorage;
import net.coderbot.iris.gl.program.Program;
import net.coderbot.iris.layer.GbufferPrograms;
import net.coderbot.iris.layer.PassOverride;
import org.joml.Matrix4f;
import org.lwjgl.opengl.GL30;

public final class BatchDrawDefaults {
    private static final Matrix4f IDENTITY = new Matrix4f();
    private static int passFramebuffer = -1;
    private static BatchDrawState drawState;
    private static boolean drawStateOpen;

    private final Matrix4f callerTextureMatrix = new Matrix4f();
    private int callerFramebuffer = -1;
    private int callerProgram;
    private boolean textureMatrixReset;
    private boolean filterPaused;
    private boolean overridesCleared;
    private BatchDrawState openedState;

    public static BatchDrawState setDrawState(BatchDrawState state) {
        final BatchDrawState previous = drawState;
        drawState = state;
        return previous;
    }

    public static void capturePassFramebuffer() {
        passFramebuffer = GLSMFramebuffer.getDrawFramebuffer();
    }

    public static boolean drawsToPassFramebuffer() {
        return passFramebuffer < 0 || TesrBatchRenderer.deferredPipeline() != null
            || GLSMFramebuffer.getDrawFramebuffer() == passFramebuffer;
    }

    public void apply() {
        final boolean pack = TesrBatchRenderer.deferredPipeline() != null;
        if (passFramebuffer >= 0 && !pack) {
            final int framebuffer = GLSMFramebuffer.getDrawFramebuffer();
            if (framebuffer != passFramebuffer) {
                callerFramebuffer = framebuffer;
                GLSMFramebuffer.glBindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER, passFramebuffer);
            }
        }
        final int program = GLSMPrograms.getActiveProgram();
        if (program != 0 && !Program.isManagedBind(program) && !(pack && DepthColorStorage.isOwnedProgram(program))) {
            callerProgram = program;
            GLSMPrograms.glUseProgram(0);
        }
        final Matrix4f textureMatrix = GLSMTextures.getTextures().getTextureUnitMatrix(0);
        if (!MatrixHelper.isIdentity(textureMatrix)) {
            callerTextureMatrix.set(textureMatrix);
            GLSMMatrices.setTextureMatrix(0, IDENTITY);
            textureMatrixReset = true;
        }
        filterPaused = TextureUtilHooks.pauseTemporaryFilter();
        if (GbufferPrograms.getSpecialCondition() != null || GbufferPrograms.getDeclaredTranslucency() != null
            || GbufferPrograms.getOverridePhase() != null) {
            PassOverride.NONE.apply();
            overridesCleared = true;
        }
        // Peeling keeps the model and TESR sources open together
        if (drawState != null && !drawStateOpen && drawState.begin()) {
            openedState = drawState;
            drawStateOpen = true;
        }
    }

    public void restore() {
        if (openedState != null) {
            final BatchDrawState state = openedState;
            openedState = null;
            drawStateOpen = false;
            state.end();
        }
        if (overridesCleared) {
            overridesCleared = false;
            PassOverride.NONE.clear();
        }
        if (filterPaused) {
            filterPaused = false;
            TextureUtilHooks.resumeTemporaryFilter();
        }
        if (textureMatrixReset) {
            textureMatrixReset = false;
            GLSMMatrices.setTextureMatrix(0, callerTextureMatrix);
        }
        if (callerProgram != 0) {
            final int program = callerProgram;
            callerProgram = 0;
            GLSMPrograms.glUseProgram(program);
        }
        if (callerFramebuffer >= 0) {
            final int framebuffer = callerFramebuffer;
            callerFramebuffer = -1;
            GLSMFramebuffer.glBindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER, framebuffer);
        }
    }
}
