package com.gtnewhorizons.angelica.glsm;

import com.gtnewhorizons.angelica.glsm.DisplayListManager.RecordMode;
import com.gtnewhorizons.angelica.glsm.hooks.DeferredBlendHandler;
import com.gtnewhorizons.angelica.glsm.hooks.DeferredDepthColorHandler;
import com.gtnewhorizons.angelica.glsm.hooks.GLSMConfig;
import com.gtnewhorizons.angelica.glsm.hooks.GLSMHooks;
import com.gtnewhorizons.angelica.glsm.stacks.ArrayStateStack;
import com.gtnewhorizons.angelica.glsm.stacks.BlendStateStack;
import com.gtnewhorizons.angelica.glsm.stacks.BooleanStateStack;
import com.gtnewhorizons.angelica.glsm.stacks.Color4Stack;
import com.gtnewhorizons.angelica.glsm.stacks.ColorMaskStack;
import com.gtnewhorizons.angelica.glsm.stacks.IntegerStateStack;
import com.gtnewhorizons.angelica.glsm.states.BlendState;
import com.gtnewhorizons.angelica.glsm.states.ColorMask;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL14;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL30;
import org.lwjgl.opengl.GL33;

import static com.gtnewhorizons.angelica.glsm.GLContextState.GEN_BLEND;
import static com.gtnewhorizons.angelica.glsm.GLContextState.GEN_COLOR_MASK;
import static com.gtnewhorizons.angelica.glsm.GLContextState.GEN_LOGIC_OP;
import static com.gtnewhorizons.angelica.glsm.GLStateManager.MAX_DRAW_BUFFERS;
import static com.gtnewhorizons.angelica.glsm.GLStateManager.beforeUncapturedStateChange;
import static com.gtnewhorizons.angelica.glsm.GLStateManager.ctx;
import static com.gtnewhorizons.angelica.glsm.GLStateManager.isCachingEnabled;
import static com.gtnewhorizons.angelica.glsm.GLStateManager.mod;
import static com.gtnewhorizons.angelica.glsm.GLStateManager.recordError;
import static com.gtnewhorizons.angelica.glsm.GLStateManager.rejectExitCapture;
import static com.gtnewhorizons.angelica.glsm.backend.BackendManager.RENDER_BACKEND;

public final class GLSMBlend {

    private GLSMBlend() {}

    static final int SRC_RGB = 0;
    static final int DST_RGB = 1;
    static final int SRC_ALPHA = 2;
    static final int DST_ALPHA = 3;
    static final int FUNC_FIELDS = 4;
    static final int MASK_RED = 1;
    static final int MASK_GREEN = 2;
    static final int MASK_BLUE = 4;
    static final int MASK_ALPHA = 8;

    public static void glBlendColor(float red, float green, float blue, float alpha) {
        rejectExitCapture();
        final GLContextState glCtx = ctx();
        final RecordMode mode = DisplayListManager.getRecordMode();
        if (mode != RecordMode.NONE) {
            DisplayListManager.recordBlendColor(red, green, blue, alpha);
            if (mode == RecordMode.COMPILE) {
                return;
            }
        }
        final boolean caching = isCachingEnabled();
        final boolean bypass = !caching;
        if (bypass || red != glCtx.blendState.getBlendColorR() || green != glCtx.blendState.getBlendColorG() || blue != glCtx.blendState.getBlendColorB() || alpha != glCtx.blendState.getBlendColorA()) {
            mod(glCtx.blendState);
            beforeUncapturedStateChange();
            glCtx.blendState.setBlendColorR(red);
            glCtx.blendState.setBlendColorG(green);
            glCtx.blendState.setBlendColorB(blue);
            glCtx.blendState.setBlendColorA(alpha);
            glCtx.generations[GEN_BLEND]++;
            RENDER_BACKEND.blendColor(red, green, blue, alpha);
        }
    }

    static boolean isBlendFactor(int factor) {
        return switch (factor) {
            case GL11.GL_ZERO, GL11.GL_ONE, GL11.GL_SRC_COLOR, GL11.GL_ONE_MINUS_SRC_COLOR, GL11.GL_DST_COLOR, GL11.GL_ONE_MINUS_DST_COLOR,
                 GL11.GL_SRC_ALPHA, GL11.GL_ONE_MINUS_SRC_ALPHA, GL11.GL_DST_ALPHA, GL11.GL_ONE_MINUS_DST_ALPHA, GL11.GL_CONSTANT_COLOR,
                 GL11.GL_ONE_MINUS_CONSTANT_COLOR, GL11.GL_CONSTANT_ALPHA, GL11.GL_ONE_MINUS_CONSTANT_ALPHA, GL11.GL_SRC_ALPHA_SATURATE,
                 GL33.GL_SRC1_COLOR, GL33.GL_ONE_MINUS_SRC1_COLOR, GL15.GL_SRC1_ALPHA, GL33.GL_ONE_MINUS_SRC1_ALPHA -> true;
            default -> false;
        };
    }

    private static boolean areBlendFactors(int srcRgb, int dstRgb, int srcAlpha, int dstAlpha) {
        return isBlendFactor(srcRgb) && isBlendFactor(dstRgb) && isBlendFactor(srcAlpha) && isBlendFactor(dstAlpha);
    }

    static boolean isBlendEquation(int mode) {
        return switch (mode) {
            case GL14.GL_FUNC_ADD, GL14.GL_FUNC_SUBTRACT, GL14.GL_FUNC_REVERSE_SUBTRACT, GL14.GL_MIN, GL14.GL_MAX -> true;
            default -> false;
        };
    }

    static int bufferBlendFunc(GLContextState glCtx, int buf, int field) {
        if (buf != 0 && glCtx.bufferBlendFuncs.isSplit()) return glCtx.bufferBlendFuncs.getInt(buf * FUNC_FIELDS + field);
        final BlendStateStack blend = glCtx.blendState;
        return switch (field) {
            case SRC_RGB -> blend.getSrcRgb();
            case DST_RGB -> blend.getDstRgb();
            case SRC_ALPHA -> blend.getSrcAlpha();
            default -> blend.getDstAlpha();
        };
    }

    static int bufferBlendEquation(GLContextState glCtx, int buf, boolean alpha) {
        if (buf != 0 && glCtx.bufferBlendEquations.isSplit()) return glCtx.bufferBlendEquations.getInt(buf * 2 + (alpha ? 1 : 0));
        return alpha ? glCtx.blendState.getEquationAlpha() : glCtx.blendState.getEquationRgb();
    }

    static int bufferColorMask(GLContextState glCtx, int buf) {
        if (buf != 0 && glCtx.bufferColorMasks.isSplit()) return glCtx.bufferColorMasks.getInt(buf);
        final ColorMaskStack mask = glCtx.colorMask;
        return maskBits(mask.red, mask.green, mask.blue, mask.alpha);
    }

    static int maskBits(boolean red, boolean green, boolean blue, boolean alpha) {
        return (red ? MASK_RED : 0) | (green ? MASK_GREEN : 0) | (blue ? MASK_BLUE : 0) | (alpha ? MASK_ALPHA : 0);
    }

    public static void glBlendFunci(int buf, int sfactor, int dfactor) {
        glBlendFuncSeparatei(buf, sfactor, dfactor, sfactor, dfactor);
    }

    public static void glBlendFuncSeparatei(int buf, int srcRGB, int dstRGB, int srcAlpha, int dstAlpha) {
        rejectExitCapture();
        final RecordMode recordMode = DisplayListManager.getRecordMode();
        if (recordMode != RecordMode.NONE) {
            DisplayListManager.recordBlendFuncSeparatei(buf, srcRGB, dstRGB, srcAlpha, dstAlpha);
            if (recordMode == RecordMode.COMPILE) return;
        }
        if (!GLSMFramebuffer.validDrawBufferIndex(buf)) return;
        if (!areBlendFactors(srcRGB, dstRGB, srcAlpha, dstAlpha)) {
            recordError(GL11.GL_INVALID_ENUM);
            return;
        }
        if (isCachingEnabled()) {
            final GLContextState glCtx = ctx();
            final BlendStateStack blend = glCtx.blendState;
            final ArrayStateStack funcs = glCtx.bufferBlendFuncs;
            if (bufferBlendFunc(glCtx, buf, SRC_RGB) == srcRGB && bufferBlendFunc(glCtx, buf, DST_RGB) == dstRGB
                && bufferBlendFunc(glCtx, buf, SRC_ALPHA) == srcAlpha && bufferBlendFunc(glCtx, buf, DST_ALPHA) == dstAlpha
                && (buf != 0 || !blend.isFuncUnknown())) return;
            if (funcs.prepareWrite(buf)) {
                funcs.setInt(SRC_RGB, blend.getSrcRgb());
                funcs.setInt(DST_RGB, blend.getDstRgb());
                funcs.setInt(SRC_ALPHA, blend.getSrcAlpha());
                funcs.setInt(DST_ALPHA, blend.getDstAlpha());
                funcs.splitFromFirst(FUNC_FIELDS);
            }
            if (buf == 0) {
                mod(blend).setAll(srcRGB, dstRGB, srcAlpha, dstAlpha);
            } else {
                funcs.setInt(buf * FUNC_FIELDS + SRC_RGB, srcRGB);
                funcs.setInt(buf * FUNC_FIELDS + DST_RGB, dstRGB);
                funcs.setInt(buf * FUNC_FIELDS + SRC_ALPHA, srcAlpha);
                funcs.setInt(buf * FUNC_FIELDS + DST_ALPHA, dstAlpha);
            }
        }
        RENDER_BACKEND.blendFuncSeparatei(buf, srcRGB, dstRGB, emittedSrcAlpha(dstRGB, srcAlpha), emittedDstAlpha(dstRGB, dstAlpha));
    }

    public static void glBlendEquationi(int buf, int mode) {
        glBlendEquationSeparatei(buf, mode, mode);
    }

    public static void glBlendEquationSeparatei(int buf, int modeRGB, int modeAlpha) {
        rejectExitCapture();
        final RecordMode recordMode = DisplayListManager.getRecordMode();
        if (recordMode != RecordMode.NONE) {
            DisplayListManager.recordBlendEquationSeparatei(buf, modeRGB, modeAlpha);
            if (recordMode == RecordMode.COMPILE) return;
        }
        if (!GLSMFramebuffer.validDrawBufferIndex(buf)) return;
        if (!isBlendEquation(modeRGB) || !isBlendEquation(modeAlpha)) {
            recordError(GL11.GL_INVALID_ENUM);
            return;
        }
        if (isCachingEnabled()) {
            final GLContextState glCtx = ctx();
            final BlendStateStack blend = glCtx.blendState;
            final ArrayStateStack equations = glCtx.bufferBlendEquations;
            if (bufferBlendEquation(glCtx, buf, false) == modeRGB && bufferBlendEquation(glCtx, buf, true) == modeAlpha) return;
            if (equations.prepareWrite(buf)) {
                equations.setInt(0, blend.getEquationRgb());
                equations.setInt(1, blend.getEquationAlpha());
                equations.splitFromFirst(2);
            }
            beforeUncapturedStateChange();
            if (buf == 0) {
                mod(blend);
                blend.setEquationRgb(modeRGB);
                blend.setEquationAlpha(modeAlpha);
            } else {
                equations.setInt(buf * 2, modeRGB);
                equations.setInt(buf * 2 + 1, modeAlpha);
            }
        }
        RENDER_BACKEND.blendEquationSeparatei(buf, modeRGB, modeAlpha);
    }

    public static void glColorMaski(int buf, boolean red, boolean green, boolean blue, boolean alpha) {
        rejectExitCapture();
        final RecordMode recordMode = DisplayListManager.getRecordMode();
        if (recordMode != RecordMode.NONE) {
            DisplayListManager.recordColorMaski(buf, red, green, blue, alpha);
            if (recordMode == RecordMode.COMPILE) return;
        }
        if (!GLSMFramebuffer.validDrawBufferIndex(buf)) return;
        if (isCachingEnabled()) {
            final GLContextState glCtx = ctx();
            final ArrayStateStack masks = glCtx.bufferColorMasks;
            final int bits = maskBits(red, green, blue, alpha);
            if (bufferColorMask(glCtx, buf) == bits) return;
            if (masks.prepareWrite(buf)) {
                masks.setInt(0, bufferColorMask(glCtx, 0));
                masks.splitFromFirst(1);
            }
            if (buf == 0) {
                mod(glCtx.colorMask).setAll(red, green, blue, alpha);
            } else {
                masks.setInt(buf, bits);
            }
        }
        RENDER_BACKEND.colorMaski(buf, red, green, blue, alpha);
    }

    public static void glClampColor(int target, int clamp) {
        rejectExitCapture();
        final RecordMode recordMode = DisplayListManager.getRecordMode();
        if (recordMode != RecordMode.NONE) {
            DisplayListManager.recordClampColor(target, clamp);
            if (recordMode == RecordMode.COMPILE) return;
        }
        if (target != GL30.GL_CLAMP_READ_COLOR || (clamp != GL11.GL_TRUE && clamp != GL11.GL_FALSE && clamp != GL30.GL_FIXED_ONLY)) {
            recordError(GL11.GL_INVALID_ENUM);
            return;
        }
        final boolean caching = isCachingEnabled();
        final IntegerStateStack state = ctx().clampReadColor;
        if (caching && state.getValue() == clamp) return;
        RENDER_BACKEND.clampColor(target, clamp);
        if (caching) mod(state).setValue(clamp);
    }

    public static void enableBlend() {
        final RecordMode mode = DisplayListManager.getRecordMode();
        if (mode != RecordMode.NONE) {
            DisplayListManager.recordEnable(GL11.GL_BLEND);
            if (mode == RecordMode.COMPILE) {
                return;
            }
        }
        enableBlend(ctx());
    }

    static void enableBlend(GLContextState glCtx) {
        final BooleanStateStack blend = glCtx.blendMode;
        final boolean wasEnabled = blend.isEffectivelyEnabled();
        final DeferredBlendHandler bh = GLSMHooks.blendHandler;
        if (bh != null && bh.isBlendLocked()) {
            glCtx.exitCapture.capability(GL11.GL_BLEND, -1);
            blend.beforeModify();
            bh.deferBlendModeToggle(true);
        } else {
            unsplitBlendEnables(glCtx);
            blend.enable();
        }
        if (!wasEnabled && blend.isEffectivelyEnabled()) postVanillaBlendChange();
    }

    public static void disableBlend() {
        final RecordMode mode = DisplayListManager.getRecordMode();
        if (mode != RecordMode.NONE) {
            DisplayListManager.recordDisable(GL11.GL_BLEND);
            if (mode == RecordMode.COMPILE) {
                return;
            }
        }
        disableBlend(ctx());
    }

    static void disableBlend(GLContextState glCtx) {
        final BooleanStateStack blend = glCtx.blendMode;
        final boolean wasEnabled = blend.isEffectivelyEnabled();
        final DeferredBlendHandler bh = GLSMHooks.blendHandler;
        if (bh != null && bh.isBlendLocked()) {
            glCtx.exitCapture.capability(GL11.GL_BLEND, -1);
            blend.beforeModify();
            bh.deferBlendModeToggle(false);
        } else {
            unsplitBlendEnables(glCtx);
            blend.disable();
        }
        if (wasEnabled && !blend.isEffectivelyEnabled()) postVanillaBlendChange();
    }

    private static void unsplitBlendEnables(GLContextState glCtx) {
        if (!glCtx.bufferBlendEnables.isSplit()) return;
        glCtx.bufferBlendEnables.unsplit();
        glCtx.blendMode.setUnknownState();
    }

    private static void postVanillaBlendChange() {
        if (GLSMHooks.VANILLA_BLEND_CHANGE.hasListeners()) {
            GLSMHooks.VANILLA_BLEND_CHANGE.post(GLSMHooks.vanillaBlendChangeEvent);
        }
    }

    static boolean snapshotVanillaBlendFunc() {
        if (!GLSMHooks.VANILLA_BLEND_CHANGE.hasListeners()) return false;
        final GLContextState glCtx = ctx();
        glCtx.blendState.readEffective(glCtx.vanillaBlendBefore);
        glCtx.vanillaBlendEnabledBefore = glCtx.blendMode.isEffectivelyEnabled();
        return true;
    }

    static void postVanillaBlendChangeIfMoved(boolean snapshotted) {
        if (!snapshotted) return;
        final GLContextState glCtx = ctx();
        final BlendState before = glCtx.vanillaBlendBefore;
        final BlendState after = glCtx.blendState.readEffective(glCtx.vanillaBlendAfter);
        if (glCtx.blendMode.isEffectivelyEnabled() != glCtx.vanillaBlendEnabledBefore
            || after.getSrcRgb() != before.getSrcRgb()
            || after.getDstRgb() != before.getDstRgb()
            || after.getSrcAlpha() != before.getSrcAlpha()
            || after.getDstAlpha() != before.getDstAlpha()) {
            postVanillaBlendChange();
        }
    }

    public static boolean isEffectiveBlendEnabled() {
        return ctx().blendMode.isEffectivelyEnabled();
    }

    public static BlendState getEffectiveBlendState(BlendState out) {
        return ctx().blendState.readEffective(out);
    }

    public static ColorMask getEffectiveColorMask(ColorMask out) {
        return ctx().colorMask.readEffective(out);
    }

    public static void glBlendFunc(int srcFactor, int dstFactor) {
        tryBlendFuncSeparate(srcFactor, dstFactor, srcFactor, dstFactor);
    }

    static void issueBlendFunc(BlendStateStack blend) {
        RENDER_BACKEND.blendFuncSeparate(blend.getSrcRgb(), blend.getDstRgb(), emittedSrcAlpha(blend), emittedDstAlpha(blend));
    }

    private static int emittedSrcAlpha(BlendStateStack blend) {
        return emittedSrcAlpha(blend.getDstRgb(), blend.getSrcAlpha());
    }

    private static int emittedDstAlpha(BlendStateStack blend) {
        return emittedDstAlpha(blend.getDstRgb(), blend.getDstAlpha());
    }

    static int emittedSrcAlpha(int dstRgb, int srcAlpha) {
        if (GLSMConfig.layerBlending) return dstRgb == GL11.GL_ONE ? GL11.GL_ZERO : GL11.GL_ONE;
        return GLSMConfig.hudCacheOverride ? GL11.GL_ONE : srcAlpha;
    }

    static int emittedDstAlpha(int dstRgb, int dstAlpha) {
        if (GLSMConfig.layerBlending) return dstRgb == GL11.GL_ONE ? GL11.GL_ONE : GL11.GL_ONE_MINUS_SRC_ALPHA;
        return GLSMConfig.hudCacheOverride ? GL11.GL_ONE_MINUS_SRC_ALPHA : dstAlpha;
    }

    static void issueBufferBlendFunc(GLContextState glCtx, int buf) {
        final int dstRgb = bufferBlendFunc(glCtx, buf, DST_RGB);
        RENDER_BACKEND.blendFuncSeparatei(buf, bufferBlendFunc(glCtx, buf, SRC_RGB), dstRgb,
            emittedSrcAlpha(dstRgb, bufferBlendFunc(glCtx, buf, SRC_ALPHA)), emittedDstAlpha(dstRgb, bufferBlendFunc(glCtx, buf, DST_ALPHA)));
    }

    public static void setHudCacheOverride(boolean enabled) {
        if (GLSMConfig.hudCacheOverride == enabled) return;
        GLSMConfig.hudCacheOverride = enabled;
        reissueBlendFunc();
    }

    public static void setLayerBlending(boolean enabled) {
        if (GLSMConfig.layerBlending == enabled) return;
        GLSMConfig.layerBlending = enabled;
        reissueBlendFunc();
    }

    public static boolean isLayerBlending() {
        return GLSMConfig.layerBlending;
    }

    private static void reissueBlendFunc() {
        final GLContextState glCtx = ctx();
        final BlendStateStack blend = glCtx.blendState;
        final DeferredBlendHandler bh = GLSMHooks.blendHandler;
        if (bh != null && bh.isOverrideHeld()) {
            blend.setFuncUnknownState();
            return;
        }
        issueBlendFunc(blend);
        blend.clearFuncUnknownState();
        glCtx.generations[GEN_BLEND]++;
        if (glCtx.bufferBlendFuncs.isSplit()) {
            for (int i = 1; i < MAX_DRAW_BUFFERS; i++) issueBufferBlendFunc(glCtx, i);
        }
    }

    public static void glBlendEquation(int mode) {
        rejectExitCapture();
        final GLContextState glCtx = ctx();
        if (DisplayListManager.isRecording()) {
            throw DisplayListManager.unsupportedInList("glBlendEquation");
        }
        final boolean caching = isCachingEnabled();
        final boolean bypass = !caching;
        if (bypass || glCtx.blendState.getEquationRgb() != mode || glCtx.blendState.getEquationAlpha() != mode || glCtx.bufferBlendEquations.isSplit()) {
            if (!isBlendEquation(mode)) {
                recordError(GL11.GL_INVALID_ENUM);
                return;
            }
            mod(glCtx.blendState);
            glCtx.bufferBlendEquations.unsplit();
            beforeUncapturedStateChange();
            glCtx.blendState.setEquationRgb(mode);
            glCtx.blendState.setEquationAlpha(mode);
            glCtx.generations[GEN_BLEND]++;
            RENDER_BACKEND.blendEquation(mode);
        }
    }

    public static void glBlendEquationSeparate(int modeRGB, int modeAlpha) {
        rejectExitCapture();
        final GLContextState glCtx = ctx();
        if (DisplayListManager.isRecording()) {
            throw DisplayListManager.unsupportedInList("glBlendEquationSeparate");
        }
        final boolean caching = isCachingEnabled();
        final boolean bypass = !caching;
        if (bypass || glCtx.blendState.getEquationRgb() != modeRGB || glCtx.blendState.getEquationAlpha() != modeAlpha || glCtx.bufferBlendEquations.isSplit()) {
            if (!isBlendEquation(modeRGB) || !isBlendEquation(modeAlpha)) {
                recordError(GL11.GL_INVALID_ENUM);
                return;
            }
            mod(glCtx.blendState);
            glCtx.bufferBlendEquations.unsplit();
            beforeUncapturedStateChange();
            glCtx.blendState.setEquationRgb(modeRGB);
            glCtx.blendState.setEquationAlpha(modeAlpha);
            glCtx.generations[GEN_BLEND]++;
            RENDER_BACKEND.blendEquationSeparate(modeRGB, modeAlpha);
        }
    }

    public static void tryBlendFuncSeparate(int srcRgb, int dstRgb, int srcAlpha, int dstAlpha) {
        final GLContextState glCtx = ctx();
        glCtx.exitCapture.writeBlend();
        final RecordMode mode = DisplayListManager.getRecordMode();
        if (mode != RecordMode.NONE) {
            DisplayListManager.recordBlendFunc(srcRgb, dstRgb, srcAlpha, dstAlpha);
            if (mode == RecordMode.COMPILE) {
                return;
            }
        }
        final boolean snapshotted = snapshotVanillaBlendFunc();
        final DeferredBlendHandler bh = GLSMHooks.blendHandler;
        if (bh != null && bh.isBlendLocked()) {
            if (!areBlendFactors(srcRgb, dstRgb, srcAlpha, dstAlpha)) {
                recordError(GL11.GL_INVALID_ENUM);
                return;
            }
            mod(glCtx.blendState);
            bh.deferBlendFunc(srcRgb, dstRgb, srcAlpha, dstAlpha);
            postVanillaBlendChangeIfMoved(snapshotted);
            return;
        }
        final boolean caching = isCachingEnabled();
        final boolean bypass = !caching;
        if (bypass || glCtx.blendState.getSrcRgb() != srcRgb || glCtx.blendState.getDstRgb() != dstRgb || glCtx.blendState.getSrcAlpha() != srcAlpha || glCtx.blendState.getDstAlpha() != dstAlpha || glCtx.blendState.isFuncUnknown() || glCtx.bufferBlendFuncs.isSplit()) {
            applyBlendFunc(glCtx, srcRgb, dstRgb, srcAlpha, dstAlpha);
        }
        postVanillaBlendChangeIfMoved(snapshotted);
    }

    private static void applyBlendFunc(GLContextState glCtx, int srcRgb, int dstRgb, int srcAlpha, int dstAlpha) {
        if (!areBlendFactors(srcRgb, dstRgb, srcAlpha, dstAlpha)) {
            recordError(GL11.GL_INVALID_ENUM);
            return;
        }
        mod(glCtx.blendState);
        glCtx.bufferBlendFuncs.unsplit();
        glCtx.blendState.setAll(srcRgb, dstRgb, srcAlpha, dstAlpha);
        glCtx.blendState.clearFuncUnknownState();
        glCtx.generations[GEN_BLEND]++;
        issueBlendFunc(glCtx.blendState);
        if (GLSMHooks.BLEND_FUNC_CHANGE.hasListeners()) {
            GLSMHooks.blendFuncChangeEvent.srcRgb = srcRgb;
            GLSMHooks.blendFuncChangeEvent.dstRgb = dstRgb;
            GLSMHooks.blendFuncChangeEvent.srcAlpha = emittedSrcAlpha(glCtx.blendState);
            GLSMHooks.blendFuncChangeEvent.dstAlpha = emittedDstAlpha(glCtx.blendState);
            GLSMHooks.BLEND_FUNC_CHANGE.post(GLSMHooks.blendFuncChangeEvent);
        }
    }

    public static void glBlendFuncSeparate(int srcRGB, int dstRGB, int srcAlpha, int dstAlpha) {
        tryBlendFuncSeparate(srcRGB, dstRGB, srcAlpha, dstAlpha);
    }

    public static void glColorMask(boolean red, boolean green, boolean blue, boolean alpha) {
        final GLContextState glCtx = ctx();
        glCtx.exitCapture.writeDepthColor(ExitStateCapture.COLOR_MASK);
        final RecordMode mode = DisplayListManager.getRecordMode();
        if (mode != RecordMode.NONE) {
            DisplayListManager.recordColorMask(red, green, blue, alpha);
            if (mode == RecordMode.COMPILE) {
                return;
            }
        }
        final DeferredDepthColorHandler dch = GLSMHooks.depthColorHandler;
        if (dch != null && dch.isDepthColorLocked()) {
            mod(glCtx.colorMask);
            dch.deferColorMask(red, green, blue, alpha);
            return;
        }
        final boolean caching = isCachingEnabled();
        final boolean bypass = !caching;
        if (bypass || red != glCtx.colorMask.red || green != glCtx.colorMask.green || blue != glCtx.colorMask.blue || alpha != glCtx.colorMask.alpha || glCtx.bufferColorMasks.isSplit()) {
            mod(glCtx.colorMask);
            glCtx.bufferColorMasks.unsplit();
            glCtx.colorMask.setAll(red, green, blue, alpha);
            glCtx.generations[GEN_COLOR_MASK]++;
            RENDER_BACKEND.colorMask(red, green, blue, alpha);
        }
    }

    static void setColorMaskInternal(GLContextState glCtx, boolean red, boolean green, boolean blue, boolean alpha) {
        final ColorMaskStack mask = glCtx.colorMask;
        if (isCachingEnabled() && (glCtx.bufferColorMasks.isSplit() || red != mask.red || green != mask.green || blue != mask.blue || alpha != mask.alpha)) {
            glCtx.bufferColorMasks.unsplit();
            mask.setAll(red, green, blue, alpha);
            glCtx.generations[GEN_COLOR_MASK]++;
        }
        RENDER_BACKEND.colorMask(red, green, blue, alpha);
    }

    private static boolean bufferColorMasksMatch(GLContextState glCtx, int[] bits) {
        for (int i = 1; i < MAX_DRAW_BUFFERS; i++) {
            if (bufferColorMask(glCtx, i) != bits[i]) return false;
        }
        return true;
    }

    static void setBufferColorMasksInternal(GLContextState glCtx, int[] bits) {
        final ArrayStateStack masks = glCtx.bufferColorMasks;
        if (isCachingEnabled() && !bufferColorMasksMatch(glCtx, bits)) {
            if (masks.prepareWrite(1)) {
                masks.setInt(0, bufferColorMask(glCtx, 0));
                masks.splitFromFirst(1);
            }
            for (int i = 1; i < MAX_DRAW_BUFFERS; i++) masks.setInt(i, bits[i]);
        }
        for (int i = 1; i < MAX_DRAW_BUFFERS; i++) {
            RENDER_BACKEND.colorMaski(i, (bits[i] & MASK_RED) != 0, (bits[i] & MASK_GREEN) != 0, (bits[i] & MASK_BLUE) != 0, (bits[i] & MASK_ALPHA) != 0);
        }
    }

    public static void glClearColor(float red, float green, float blue, float alpha) {
        rejectExitCapture();
        final GLContextState glCtx = ctx();
        final RecordMode mode = DisplayListManager.getRecordMode();
        if (mode != RecordMode.NONE) {
            DisplayListManager.recordClearColor(red, green, blue, alpha);
            if (mode == RecordMode.COMPILE) {
                return;
            }
        }
        final boolean caching = isCachingEnabled();
        if (!caching || red != glCtx.clearColor.getRed() || green != glCtx.clearColor.getGreen() || blue != glCtx.clearColor.getBlue() || alpha != glCtx.clearColor.getAlpha()) {
            mod(glCtx.clearColor);
            glCtx.clearColor.setRed(red);
            glCtx.clearColor.setGreen(green);
            glCtx.clearColor.setBlue(blue);
            glCtx.clearColor.setAlpha(alpha);
            RENDER_BACKEND.clearColor(red, green, blue, alpha);
        }
    }

    public static void glLogicOp(int opcode) {
        rejectExitCapture();
        final RecordMode mode = DisplayListManager.getRecordMode();
        if (mode != RecordMode.NONE) {
            DisplayListManager.recordLogicOp(opcode);
            if (mode == RecordMode.COMPILE) {
                return;
            }
        }
        final GLContextState glCtx = ctx();
        final boolean caching = isCachingEnabled();
        final boolean changed = !caching || glCtx.logicOpMode.getValue() != opcode;
        if (changed) {
            if (opcode < GL11.GL_CLEAR || opcode > GL11.GL_SET) {
                recordError(GL11.GL_INVALID_ENUM);
                return;
            }
            beforeUncapturedStateChange();
        }
        if (caching) {
            mod(glCtx.logicOpMode).setValue(opcode);
            if (changed) glCtx.generations[GEN_LOGIC_OP]++;
        }
        RENDER_BACKEND.logicOp(opcode);
    }

    public static void defaultBlendFunc() {
        tryBlendFuncSeparate(GL11.GL_SRC_ALPHA, GL11.GL_ONE_MINUS_SRC_ALPHA, GL11.GL_ONE, GL11.GL_ZERO);
    }

    public static BlendStateStack getBlendState() {
        return ctx().blendState;
    }

    public static BooleanStateStack getBlendMode() {
        return ctx().blendMode;
    }

    public static Color4Stack getClearColor() {
        return ctx().clearColor;
    }

    public static ColorMaskStack getColorMask() {
        return ctx().colorMask;
    }

    public static IntegerStateStack getLogicOpMode() {
        return ctx().logicOpMode;
    }

    public static BooleanStateStack getColorLogicOpState() {
        return ctx().colorLogicOpState;
    }

    public static BooleanStateStack getIndexLogicOpState() {
        return ctx().indexLogicOpState;
    }
}
