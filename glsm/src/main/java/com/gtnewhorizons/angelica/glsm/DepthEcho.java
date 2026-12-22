package com.gtnewhorizons.angelica.glsm;

import com.gtnewhorizons.angelica.glsm.hooks.BatchStateGuard;
import com.gtnewhorizons.angelica.glsm.stacks.ColorMaskStack;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL30;

/// A draw between [#beginTracking] and [#endTracking] is left to the caller's replay instead of repeated. A replay
/// ignores the depth mask, which a previous renderer may leak differently into the pass and the replay.
public final class DepthEcho {

    private static int framebuffer;
    private static int source;
    private static boolean echoed;
    private static boolean tracking;
    private static boolean hit;
    private static int immediate;
    private static boolean replaying;
    private static boolean replayDepthWrite;

    private DepthEcho() {}

    public static void arm(int framebuffer, int source) {
        DepthEcho.framebuffer = framebuffer;
        DepthEcho.source = source;
    }

    public static void disarm() {
        framebuffer = 0;
        tracking = false;
        hit = false;
        endReplay();
    }

    public static boolean armed() {
        return framebuffer != 0;
    }

    public static void beginTracking() {
        tracking = framebuffer != 0;
        hit = false;
    }

    public static boolean endTracking() {
        tracking = false;
        final boolean was = hit;
        hit = false;
        return was;
    }

    public static void beginImmediate() {
        immediate++;
    }

    public static void endImmediate() {
        immediate--;
    }

    public static void beginReplay() {
        replaying = true;
    }

    public static void endReplay() {
        replaying = false;
        restoreReplayDepthMask();
    }

    public static boolean replaying() {
        return replaying;
    }

    public static boolean takeEchoed() {
        final boolean was = echoed;
        echoed = false;
        return was;
    }

    public static boolean skipsCall() {
        return replaySkips() && !DisplayListManager.isRecording();
    }

    public static boolean skipsDraw() {
        if (!replaying) return false;
        if (replaySkips()) return true;
        final GLContextState glCtx = GLStateManager.ctx();
        if (!glCtx.depthState.isEnabled()) {
            GLSMDepthStencilAlpha.setDepthMaskInternal(glCtx, true);
            replayDepthWrite = true;
        }
        return false;
    }

    private static boolean replaySkips() {
        return replaying && !(blendsVisibly() && GLSMFramebuffer.getDrawFramebuffer() == framebuffer);
    }

    public static boolean discardsCoverage() {
        return replaying || echoes();
    }

    public static boolean begin() {
        if (replayDepthWrite) {
            restoreReplayDepthMask();
            return false;
        }
        if (!echoes()) return false;
        echoed = true;
        if (tracking && immediate == 0 && !BatchStateGuard.isSuspended()) {
            hit = true;
            return false;
        }
        final GLContextState glCtx = GLStateManager.ctx();
        GLSMFramebuffer.bindFramebufferInternal(glCtx, GL30.GL_DRAW_FRAMEBUFFER, framebuffer);
        GLSMDepthStencilAlpha.setDepthMaskInternal(glCtx, true);
        return true;
    }

    public static void end() {
        final GLContextState glCtx = GLStateManager.ctx();
        GLSMDepthStencilAlpha.setDepthMaskInternal(glCtx, false);
        GLSMFramebuffer.bindFramebufferInternal(glCtx, GL30.GL_DRAW_FRAMEBUFFER, source);
    }

    public static void restoreReplayDepthMask() {
        if (!replayDepthWrite) return;
        replayDepthWrite = false;
        GLSMDepthStencilAlpha.setDepthMaskInternal(GLStateManager.ctx(), false);
    }

    private static boolean echoes() {
        return framebuffer != 0 && !GLSMDepthStencilAlpha.getDepthState().isEnabled() && blendsVisibly() && GLSMFramebuffer.getDrawFramebuffer() == source;
    }

    private static boolean blendsVisibly() {
        if (!GLSMDepthStencilAlpha.getDepthTest().isEnabled() || !GLSMBlend.getBlendMode().isEnabled()) return false;
        if (GLSMDepthStencilAlpha.getDepthState().getFunc() == GL11.GL_EQUAL) return false;
        final ColorMaskStack mask = GLSMBlend.getColorMask();
        return mask.red || mask.green || mask.blue || mask.alpha;
    }
}
