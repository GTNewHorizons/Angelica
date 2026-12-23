package com.gtnewhorizons.angelica.glsm;

import com.gtnewhorizons.angelica.glsm.DisplayListManager.RecordMode;
import com.gtnewhorizons.angelica.glsm.hooks.DeferredAlphaHandler;
import com.gtnewhorizons.angelica.glsm.hooks.DeferredDepthColorHandler;
import com.gtnewhorizons.angelica.glsm.hooks.GLSMHooks;
import com.gtnewhorizons.angelica.glsm.stacks.AlphaStateStack;
import com.gtnewhorizons.angelica.glsm.stacks.ArrayStateStack;
import com.gtnewhorizons.angelica.glsm.stacks.BooleanStateStack;
import com.gtnewhorizons.angelica.glsm.stacks.DepthStateStack;
import com.gtnewhorizons.angelica.glsm.stacks.StencilStateStack;
import com.gtnewhorizons.angelica.glsm.states.AlphaState;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL14;

import java.nio.DoubleBuffer;

import static com.gtnewhorizons.angelica.glsm.GLContextState.GEN_DEPTH;
import static com.gtnewhorizons.angelica.glsm.GLContextState.GEN_STENCIL;
import static com.gtnewhorizons.angelica.glsm.GLStateManager.beforeUncapturedStateChange;
import static com.gtnewhorizons.angelica.glsm.GLStateManager.ctx;
import static com.gtnewhorizons.angelica.glsm.GLStateManager.isCachingEnabled;
import static com.gtnewhorizons.angelica.glsm.GLStateManager.mod;
import static com.gtnewhorizons.angelica.glsm.GLStateManager.recordError;
import static com.gtnewhorizons.angelica.glsm.GLStateManager.rejectExitCapture;
import static com.gtnewhorizons.angelica.glsm.backend.BackendManager.RENDER_BACKEND;

public final class GLSMDepthStencilAlpha {

    private GLSMDepthStencilAlpha() {}

    public static boolean isEffectiveDepthMaskEnabled() {
        return ctx().depthState.isEffectiveMaskEnabled();
    }

    public static boolean isEffectiveAlphaTestEnabled() {
        return ctx().alphaTest.isEffectivelyEnabled();
    }

    public static AlphaState getEffectiveAlphaState(AlphaState out) {
        return ctx().alphaState.readEffective(out);
    }

    static boolean isCompareFunc(int func) {
        return func >= GL11.GL_NEVER && func <= GL11.GL_ALWAYS;
    }

    private static boolean stencilFuncDiffers(StencilStateStack state, int face, int func, int ref, int mask) {
        return face != GL11.GL_BACK && (state.getFuncFront() != func || state.getRefFront() != ref || state.getValueMaskFront() != mask)
            || face != GL11.GL_FRONT && (state.getFuncBack() != func || state.getRefBack() != ref || state.getValueMaskBack() != mask);
    }

    private static boolean stencilOpDiffers(StencilStateStack state, int face, int sfail, int dpfail, int dppass) {
        return face != GL11.GL_BACK && (state.getFailOpFront() != sfail || state.getZFailOpFront() != dpfail || state.getZPassOpFront() != dppass)
            || face != GL11.GL_FRONT && (state.getFailOpBack() != sfail || state.getZFailOpBack() != dpfail || state.getZPassOpBack() != dppass);
    }

    private static boolean stencilMaskDiffers(StencilStateStack state, int face, int mask) {
        return face != GL11.GL_BACK && state.getWriteMaskFront() != mask || face != GL11.GL_FRONT && state.getWriteMaskBack() != mask;
    }

    private static boolean areStencilOps(int sfail, int dpfail, int dppass) {
        return isStencilOp(sfail) && isStencilOp(dpfail) && isStencilOp(dppass);
    }

    private static boolean isStencilOp(int op) {
        return switch (op) {
            case GL11.GL_KEEP, GL11.GL_ZERO, GL11.GL_REPLACE, GL11.GL_INCR, GL11.GL_DECR, GL11.GL_INVERT, GL14.GL_INCR_WRAP, GL14.GL_DECR_WRAP -> true;
            default -> false;
        };
    }

    public static void glDepthFunc(int func) {
        final GLContextState glCtx = ctx();
        glCtx.exitCapture.write(ExitStateCapture.DEPTH_FUNC);
        final RecordMode mode = DisplayListManager.getRecordMode();
        if (mode != RecordMode.NONE) {
            DisplayListManager.recordDepthFunc(func);
            if (mode == RecordMode.COMPILE) {
                return;
            }
        }
        final boolean caching = isCachingEnabled();
        if (!caching || func != glCtx.depthState.getFunc()) {
            if (!isCompareFunc(func)) {
                recordError(GL11.GL_INVALID_ENUM);
                return;
            }
            mod(glCtx.depthState);
            glCtx.depthState.setFunc(func);
            glCtx.generations[GEN_DEPTH]++;
            RENDER_BACKEND.depthFunc(func);
        }
    }

    static void setDepthFuncInternal(GLContextState glCtx, int func) {
        if (isCachingEnabled() && glCtx.depthState.getFunc() != func) {
            glCtx.depthState.setFunc(func);
            glCtx.generations[GEN_DEPTH]++;
        }
        RENDER_BACKEND.depthFunc(func);
    }

    public static void glDepthMask(boolean mask) {
        final GLContextState glCtx = ctx();
        glCtx.exitCapture.writeDepthColor(ExitStateCapture.DEPTH_MASK);
        final RecordMode mode = DisplayListManager.getRecordMode();
        if (mode != RecordMode.NONE) {
            DisplayListManager.recordDepthMask(mask);
            if (mode == RecordMode.COMPILE) {
                return;
            }
        }
        final DeferredDepthColorHandler dch = GLSMHooks.depthColorHandler;
        if (dch != null && dch.isDepthColorLocked()) {
            mod(glCtx.depthState);
            dch.deferDepthEnable(mask);
            return;
        }
        final boolean caching = isCachingEnabled();
        if (!caching || mask != glCtx.depthState.isEnabled()) {
            mod(glCtx.depthState);
            glCtx.depthState.setEnabled(mask);
            glCtx.generations[GEN_DEPTH]++;
            RENDER_BACKEND.depthMask(mask);
        }
    }

    static void setDepthMaskInternal(GLContextState glCtx, boolean mask) {
        if (isCachingEnabled() && glCtx.depthState.isEnabled() != mask) {
            glCtx.depthState.setEnabled(mask);
            glCtx.generations[GEN_DEPTH]++;
        }
        RENDER_BACKEND.depthMask(mask);
    }

    public static void glClearDepth(double depth) {
        rejectExitCapture();
        final GLContextState glCtx = ctx();
        final RecordMode mode = DisplayListManager.getRecordMode();
        if (mode != RecordMode.NONE) {
            DisplayListManager.recordClearDepth(depth);
            if (mode == RecordMode.COMPILE) {
                return;
            }
        }
        depth = Math.min(1.0, Math.max(0.0, depth));
        mod(glCtx.depthState);
        if (isCachingEnabled()) glCtx.depthState.setClearValue(depth);
        RENDER_BACKEND.clearDepth(depth);
    }

    public static void enableAlphaTest() {
        final RecordMode mode = DisplayListManager.getRecordMode();
        if (mode != RecordMode.NONE) {
            DisplayListManager.recordEnable(GL11.GL_ALPHA_TEST);
            if (mode == RecordMode.COMPILE) {
                return;
            }
        }
        enableAlphaTest(ctx());
    }

    static void enableAlphaTest(GLContextState glCtx) {
        final DeferredAlphaHandler ah = GLSMHooks.alphaHandler;
        if (ah != null && ah.isAlphaTestLocked()) {
            glCtx.exitCapture.capability(GL11.GL_ALPHA_TEST, -1);
            glCtx.alphaTest.beforeModify();
            if (ah.deferAlphaTestToggle(true) && GLSMHooks.ALPHA_STATE_CHANGE.hasListeners()) {
                GLSMHooks.ALPHA_STATE_CHANGE.post(GLSMHooks.alphaStateChangeEvent);
            }
            return;
        }
        final boolean wasEnabled = glCtx.alphaTest.isEnabled();
        glCtx.alphaTest.enable();
        if (glCtx.alphaTest.isEnabled() != wasEnabled) {
            glCtx.fragmentGeneration++;
            if (GLSMHooks.ALPHA_STATE_CHANGE.hasListeners()) {
                GLSMHooks.ALPHA_STATE_CHANGE.post(GLSMHooks.alphaStateChangeEvent);
            }
        }
    }

    public static void disableAlphaTest() {
        final RecordMode mode = DisplayListManager.getRecordMode();
        if (mode != RecordMode.NONE) {
            DisplayListManager.recordDisable(GL11.GL_ALPHA_TEST);
            if (mode == RecordMode.COMPILE) {
                return;
            }
        }
        disableAlphaTest(ctx());
    }

    static void disableAlphaTest(GLContextState glCtx) {
        final DeferredAlphaHandler ah = GLSMHooks.alphaHandler;
        if (ah != null && ah.isAlphaTestLocked()) {
            glCtx.exitCapture.capability(GL11.GL_ALPHA_TEST, -1);
            glCtx.alphaTest.beforeModify();
            if (ah.deferAlphaTestToggle(false) && GLSMHooks.ALPHA_STATE_CHANGE.hasListeners()) {
                GLSMHooks.ALPHA_STATE_CHANGE.post(GLSMHooks.alphaStateChangeEvent);
            }
            return;
        }
        final boolean wasEnabled = glCtx.alphaTest.isEnabled();
        glCtx.alphaTest.disable();
        if (glCtx.alphaTest.isEnabled() != wasEnabled) {
            glCtx.fragmentGeneration++;
            if (GLSMHooks.ALPHA_STATE_CHANGE.hasListeners()) {
                GLSMHooks.ALPHA_STATE_CHANGE.post(GLSMHooks.alphaStateChangeEvent);
            }
        }
    }

    public static void glAlphaFunc(int function, float reference) {
        final GLContextState glCtx = ctx();
        glCtx.exitCapture.writeAlpha();
        final RecordMode mode = DisplayListManager.getRecordMode();
        if (mode != RecordMode.NONE) {
            DisplayListManager.recordAlphaFunc(function, reference);
            if (mode == RecordMode.COMPILE) {
                return;
            }
        }
        if (!isCompareFunc(function)) {
            recordError(GL11.GL_INVALID_ENUM);
            return;
        }
        final DeferredAlphaHandler ah = GLSMHooks.alphaHandler;
        if (ah != null && ah.isAlphaTestLocked()) {
            mod(glCtx.alphaState);
            if (ah.deferAlphaFunc(function, reference) && GLSMHooks.ALPHA_STATE_CHANGE.hasListeners()) {
                GLSMHooks.ALPHA_STATE_CHANGE.post(GLSMHooks.alphaStateChangeEvent);
            }
            return;
        }
        if (isCachingEnabled()
            && (function != glCtx.alphaState.getFunction() || Float.compare(reference, glCtx.alphaState.getReference()) != 0)) {
            mod(glCtx.alphaState);
            glCtx.alphaState.setFunction(function);
            glCtx.alphaState.setReference(reference);
            glCtx.fragmentGeneration++;
            if (GLSMHooks.ALPHA_STATE_CHANGE.hasListeners()) {
                GLSMHooks.ALPHA_STATE_CHANGE.post(GLSMHooks.alphaStateChangeEvent);
            }
        }
    }

    public static void enableDepthTest() {
        final RecordMode mode = DisplayListManager.getRecordMode();
        if (mode != RecordMode.NONE) {
            DisplayListManager.recordEnable(GL11.GL_DEPTH_TEST);
            if (mode == RecordMode.COMPILE) {
                return;
            }
        }
        enableDepthTest(ctx());
    }

    static void enableDepthTest(GLContextState glCtx) {
        glCtx.depthTest.enable();
    }

    public static void disableDepthTest() {
        final RecordMode mode = DisplayListManager.getRecordMode();
        if (mode != RecordMode.NONE) {
            DisplayListManager.recordDisable(GL11.GL_DEPTH_TEST);
            if (mode == RecordMode.COMPILE) {
                return;
            }
        }
        disableDepthTest(ctx());
    }

    static void disableDepthTest(GLContextState glCtx) {
        glCtx.depthTest.disable();
    }

    public static void glDepthRange(double nearVal, double farVal) {
        rejectExitCapture();
        final double near = Math.clamp(nearVal, 0.0, 1.0);
        final double far = Math.clamp(farVal, 0.0, 1.0);
        final GLContextState glCtx = ctx();
        final boolean caching = isCachingEnabled();
        final boolean changed = !caching || glCtx.viewportState.depthRangeNear != near || glCtx.viewportState.depthRangeFar != far;
        if (changed) beforeUncapturedStateChange();
        if (caching) {
            if (changed || glCtx.depthRanges.isSplit()) glCtx.generations[GEN_DEPTH]++;
            mod(glCtx.viewportState).setDepthRange(near, far);
            glCtx.depthRanges.unsplit();
        }
        RENDER_BACKEND.depthRange(near, far);
    }

    static double depthRangeValue(GLContextState glCtx, int index, boolean far) {
        if (index != 0 && glCtx.depthRanges.isSplit()) return glCtx.depthRanges.getDouble(index * 2 + (far ? 1 : 0));
        return far ? glCtx.viewportState.depthRangeFar : glCtx.viewportState.depthRangeNear;
    }

    private static boolean depthRangeMatches(GLContextState glCtx, int index, double near, double far) {
        return depthRangeValue(glCtx, index, false) == Math.clamp(near, 0.0, 1.0) && depthRangeValue(glCtx, index, true) == Math.clamp(far, 0.0, 1.0);
    }

    private static void depthRangeIndexed(GLContextState glCtx, int index, double near, double far) {
        final double n = Math.clamp(near, 0.0, 1.0);
        final double f = Math.clamp(far, 0.0, 1.0);
        if (isCachingEnabled()) {
            if (depthRangeMatches(glCtx, index, n, f)) return;
            final ArrayStateStack ranges = glCtx.depthRanges;
            if (ranges.prepareWrite(index)) {
                ranges.setDouble(0, glCtx.viewportState.depthRangeNear);
                ranges.setDouble(1, glCtx.viewportState.depthRangeFar);
                ranges.splitFromFirst(2);
            }
            if (index == 0) {
                mod(glCtx.viewportState).setDepthRange(n, f);
            } else {
                ranges.setDouble(index * 2, n);
                ranges.setDouble(index * 2 + 1, f);
            }
        }
        RENDER_BACKEND.depthRangeIndexed(index, n, f);
    }

    public static void glDepthRangeIndexed(int index, double near, double far) {
        final RecordMode recordMode = DisplayListManager.getRecordMode();
        if (recordMode != RecordMode.NONE) {
            DisplayListManager.recordDepthRangeIndexed(index, near, far);
            if (recordMode == RecordMode.COMPILE) return;
        }
        if (!GLSMRasterizer.validViewportRange(index, 1)) return;
        final GLContextState glCtx = ctx();
        if (isCachingEnabled() && depthRangeMatches(glCtx, index, near, far)) return;
        beforeUncapturedStateChange();
        depthRangeIndexed(glCtx, index, near, far);
    }

    public static void glDepthRangeArrayv(int first, DoubleBuffer v) {
        if (DisplayListManager.isRecording()) {
            final int pos = v.position();
            if (!GLSMRasterizer.recordsViewportRange(first, v.remaining() / 2)) return;
            for (int i = 0, count = v.remaining() / 2; i < count; i++) glDepthRangeIndexed(first + i, v.get(pos + i * 2), v.get(pos + i * 2 + 1));
            return;
        }
        final int count = v.remaining() / 2;
        if (!GLSMRasterizer.validViewportRange(first, count)) return;
        final GLContextState glCtx = ctx();
        final int pos = v.position();
        boolean changed = !isCachingEnabled();
        for (int i = 0; i < count && !changed; i++) changed = !depthRangeMatches(glCtx, first + i, v.get(pos + i * 2), v.get(pos + i * 2 + 1));
        if (!changed) return;
        beforeUncapturedStateChange();
        for (int i = 0; i < count; i++) depthRangeIndexed(glCtx, first + i, v.get(pos + i * 2), v.get(pos + i * 2 + 1));
    }

    public static void glDepthRangeArrayv(int first, double[] v) {
        if (DisplayListManager.isRecording()) {
            if (!GLSMRasterizer.recordsViewportRange(first, v.length / 2)) return;
            for (int i = 0, count = v.length / 2; i < count; i++) glDepthRangeIndexed(first + i, v[i * 2], v[i * 2 + 1]);
            return;
        }
        if (!GLSMRasterizer.validViewportRange(first, v.length / 2)) return;
        final DoubleBuffer scratch = ctx().depthRangeScratch;
        scratch.clear();
        scratch.put(v, 0, v.length / 2 * 2).flip();
        glDepthRangeArrayv(first, scratch);
    }

    public static void glDepthRangeArray(int first, DoubleBuffer v) {
        glDepthRangeArrayv(first, v);
    }

    public static void glStencilFunc(int func, int ref, int mask) {
        rejectExitCapture();
        final GLContextState glCtx = ctx();
        final RecordMode mode = DisplayListManager.getRecordMode();
        if (mode != RecordMode.NONE) {
            DisplayListManager.recordStencilFunc(func, ref, mask);
            if (mode == RecordMode.COMPILE) {
                return;
            }
        }
        final int clampedMask = mask & glCtx.stencilBitMask;
        final boolean caching = isCachingEnabled();
        if (!caching || glCtx.stencilState.getFuncFront() != func || glCtx.stencilState.getRefFront() != ref || glCtx.stencilState.getValueMaskFront() != clampedMask) {
            if (!isCompareFunc(func)) {
                recordError(GL11.GL_INVALID_ENUM);
                return;
            }
            beforeUncapturedStateChange();
            mod(glCtx.stencilState).setFunc(func, ref, clampedMask);
            glCtx.generations[GEN_STENCIL]++;
            RENDER_BACKEND.stencilFunc(func, ref, clampedMask);
        }
    }

    public static void glStencilMask(int mask) {
        rejectExitCapture();
        final GLContextState glCtx = ctx();
        final RecordMode mode = DisplayListManager.getRecordMode();
        if (mode != RecordMode.NONE) {
            DisplayListManager.recordStencilMask(mask);
            if (mode == RecordMode.COMPILE) {
                return;
            }
        }
        final int clampedMask = mask & glCtx.stencilBitMask;
        final boolean caching = isCachingEnabled();
        if (!caching || glCtx.stencilState.getWriteMaskFront() != clampedMask) {
            beforeUncapturedStateChange();
            mod(glCtx.stencilState).setWriteMask(clampedMask);
            glCtx.generations[GEN_STENCIL]++;
            RENDER_BACKEND.stencilMask(clampedMask);
        }
    }

    public static void glStencilOp(int fail, int zfail, int zpass) {
        rejectExitCapture();
        final GLContextState glCtx = ctx();
        final RecordMode mode = DisplayListManager.getRecordMode();
        if (mode != RecordMode.NONE) {
            DisplayListManager.recordStencilOp(fail, zfail, zpass);
            if (mode == RecordMode.COMPILE) {
                return;
            }
        }
        final boolean caching = isCachingEnabled();
        if (!caching || glCtx.stencilState.getFailOpFront() != fail || glCtx.stencilState.getZFailOpFront() != zfail || glCtx.stencilState.getZPassOpFront() != zpass) {
            if (!areStencilOps(fail, zfail, zpass)) {
                recordError(GL11.GL_INVALID_ENUM);
                return;
            }
            beforeUncapturedStateChange();
            mod(glCtx.stencilState).setOp(fail, zfail, zpass);
            glCtx.generations[GEN_STENCIL]++;
            RENDER_BACKEND.stencilOp(fail, zfail, zpass);
        }
    }

    public static void glClearStencil(int s) {
        rejectExitCapture();
        final GLContextState glCtx = ctx();
        final RecordMode mode = DisplayListManager.getRecordMode();
        if (mode != RecordMode.NONE) {
            DisplayListManager.recordClearStencil(s);
            if (mode == RecordMode.COMPILE) {
                return;
            }
        }
        final boolean caching = isCachingEnabled();
        if (!caching || glCtx.stencilState.getClearValue() != s) {
            mod(glCtx.stencilState).setClearValue(s);
            RENDER_BACKEND.clearStencil(s);
        }
    }

    public static void glStencilFuncSeparate(int face, int func, int ref, int mask) {
        final GLContextState glCtx = ctx();
        final RecordMode mode = DisplayListManager.getRecordMode();
        if (mode != RecordMode.NONE) {
            DisplayListManager.recordStencilFuncSeparate(face, func, ref, mask);
            if (mode == RecordMode.COMPILE) {
                return;
            }
        }
        if (!GLSMRasterizer.isFace(face)) {
            recordError(GL11.GL_INVALID_ENUM);
            return;
        }
        beforeUncapturedStateChange();
        final int clampedMask = mask & glCtx.stencilBitMask;
        if (!isCachingEnabled() || stencilFuncDiffers(glCtx.stencilState, face, func, ref, clampedMask)) {
            if (!isCompareFunc(func)) {
                recordError(GL11.GL_INVALID_ENUM);
                return;
            }
            mod(glCtx.stencilState);
            if (face == GL11.GL_FRONT || face == GL11.GL_FRONT_AND_BACK) {
                glCtx.stencilState.setFuncFront(func);
                glCtx.stencilState.setRefFront(ref);
                glCtx.stencilState.setValueMaskFront(clampedMask);
            }
            if (face == GL11.GL_BACK || face == GL11.GL_FRONT_AND_BACK) {
                glCtx.stencilState.setFuncBack(func);
                glCtx.stencilState.setRefBack(ref);
                glCtx.stencilState.setValueMaskBack(clampedMask);
            }
            glCtx.generations[GEN_STENCIL]++;
            RENDER_BACKEND.stencilFuncSeparate(face, func, ref, clampedMask);
        }
    }

    public static void glStencilMaskSeparate(int face, int mask) {
        final GLContextState glCtx = ctx();
        final RecordMode mode = DisplayListManager.getRecordMode();
        if (mode != RecordMode.NONE) {
            DisplayListManager.recordStencilMaskSeparate(face, mask);
            if (mode == RecordMode.COMPILE) {
                return;
            }
        }
        if (!GLSMRasterizer.isFace(face)) {
            recordError(GL11.GL_INVALID_ENUM);
            return;
        }
        beforeUncapturedStateChange();
        final int clampedMask = mask & glCtx.stencilBitMask;
        if (!isCachingEnabled() || stencilMaskDiffers(glCtx.stencilState, face, clampedMask)) {
            mod(glCtx.stencilState);
            if (face == GL11.GL_FRONT || face == GL11.GL_FRONT_AND_BACK) {
                glCtx.stencilState.setWriteMaskFront(clampedMask);
            }
            if (face == GL11.GL_BACK || face == GL11.GL_FRONT_AND_BACK) {
                glCtx.stencilState.setWriteMaskBack(clampedMask);
            }
            glCtx.generations[GEN_STENCIL]++;
            RENDER_BACKEND.stencilMaskSeparate(face, clampedMask);
        }
    }

    public static void glStencilOpSeparate(int face, int sfail, int dpfail, int dppass) {
        final GLContextState glCtx = ctx();
        final RecordMode mode = DisplayListManager.getRecordMode();
        if (mode != RecordMode.NONE) {
            DisplayListManager.recordStencilOpSeparate(face, sfail, dpfail, dppass);
            if (mode == RecordMode.COMPILE) {
                return;
            }
        }
        if (!GLSMRasterizer.isFace(face)) {
            recordError(GL11.GL_INVALID_ENUM);
            return;
        }
        beforeUncapturedStateChange();
        if (!isCachingEnabled() || stencilOpDiffers(glCtx.stencilState, face, sfail, dpfail, dppass)) {
            if (!areStencilOps(sfail, dpfail, dppass)) {
                recordError(GL11.GL_INVALID_ENUM);
                return;
            }
            mod(glCtx.stencilState);
            if (face == GL11.GL_FRONT || face == GL11.GL_FRONT_AND_BACK) {
                glCtx.stencilState.setFailOpFront(sfail);
                glCtx.stencilState.setZFailOpFront(dpfail);
                glCtx.stencilState.setZPassOpFront(dppass);
            }
            if (face == GL11.GL_BACK || face == GL11.GL_FRONT_AND_BACK) {
                glCtx.stencilState.setFailOpBack(sfail);
                glCtx.stencilState.setZFailOpBack(dpfail);
                glCtx.stencilState.setZPassOpBack(dppass);
            }
            glCtx.generations[GEN_STENCIL]++;
            RENDER_BACKEND.stencilOpSeparate(face, sfail, dpfail, dppass);
        }
    }

    public static DepthStateStack getDepthState() {
        return ctx().depthState;
    }

    public static BooleanStateStack getDepthTest() {
        return ctx().depthTest;
    }

    public static AlphaStateStack getAlphaState() {
        return ctx().alphaState;
    }

    public static BooleanStateStack getAlphaTest() {
        return ctx().alphaTest;
    }

    public static BooleanStateStack getStencilTest() {
        return ctx().stencilTest;
    }

    public static StencilStateStack getStencilState() {
        return ctx().stencilState;
    }
}
