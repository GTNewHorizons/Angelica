package com.gtnewhorizons.angelica.glsm;

import com.gtnewhorizon.gtnhlib.client.renderer.vertex.VertexFormatElement.Usage;
import com.gtnewhorizons.angelica.glsm.DisplayListManager.RecordMode;
import com.gtnewhorizons.angelica.glsm.ffp.InstancedAttribs;
import com.gtnewhorizons.angelica.glsm.ffp.ShaderManager;
import com.gtnewhorizons.angelica.glsm.ffp.VAOManager;
import com.gtnewhorizons.angelica.glsm.hooks.GLSMHooks;
import com.gtnewhorizons.angelica.glsm.hooks.GlintColorHandler;
import com.gtnewhorizons.angelica.glsm.hooks.ImmediateExtendedAttribHandler;
import com.gtnewhorizons.angelica.glsm.recording.ImmediateModeRecorder;
import com.gtnewhorizons.angelica.glsm.stacks.ArrayStateStack;
import com.gtnewhorizons.angelica.glsm.stacks.BooleanStateStack;
import com.gtnewhorizons.angelica.glsm.stacks.Color4Stack;
import com.gtnewhorizons.angelica.glsm.streaming.TessellatorEntityIds;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL13;

import java.nio.ByteBuffer;
import java.nio.DoubleBuffer;
import java.nio.FloatBuffer;
import java.nio.IntBuffer;
import java.nio.ShortBuffer;

import static com.gtnewhorizons.angelica.glsm.GLStateManager.beforeUncapturedStateChange;
import static com.gtnewhorizons.angelica.glsm.GLStateManager.ctx;
import static com.gtnewhorizons.angelica.glsm.GLStateManager.isCachingEnabled;
import static com.gtnewhorizons.angelica.glsm.GLStateManager.isMainThread;
import static com.gtnewhorizons.angelica.glsm.GLStateManager.mod;
import static com.gtnewhorizons.angelica.glsm.GLStateManager.recordError;
import static com.gtnewhorizons.angelica.glsm.GLStateManager.rejectExitCapture;
import static com.gtnewhorizons.angelica.glsm.backend.BackendManager.RENDER_BACKEND;

public final class GLSMCurrentAttribs {

    private GLSMCurrentAttribs() {}

    public static void setOverlayColor(float r, float g, float b, float a) {
        final GLContextState glCtx = ctx();
        glCtx.exitCapture.write(ExitStateCapture.OVERLAY_COLOR);
        if (r == glCtx.overlayR && g == glCtx.overlayG && b == glCtx.overlayB && a == glCtx.overlayA) return;
        glCtx.overlayR = r; glCtx.overlayG = g; glCtx.overlayB = b; glCtx.overlayA = a;
        glCtx.fragmentGeneration++;
    }

    public static void setShaderColor(float r, float g, float b, float a) {
        final GLContextState glCtx = ctx();
        glCtx.exitCapture.write(ExitStateCapture.SHADER_COLOR);
        if (r == glCtx.shaderColorR && g == glCtx.shaderColorG && b == glCtx.shaderColorB && a == glCtx.shaderColorA) return;
        glCtx.shaderColorR = r; glCtx.shaderColorG = g; glCtx.shaderColorB = b; glCtx.shaderColorA = a;
        if (GLSMHooks.SHADER_COLOR_CHANGE.hasListeners()) {
            GLSMHooks.shaderColorChangeEvent.red = r;
            GLSMHooks.shaderColorChangeEvent.green = g;
            GLSMHooks.shaderColorChangeEvent.blue = b;
            GLSMHooks.shaderColorChangeEvent.alpha = a;
            GLSMHooks.SHADER_COLOR_CHANGE.post(GLSMHooks.shaderColorChangeEvent);
        }
    }


    public static boolean consumeUnit23TexCoordSetDuringDraw(GLContextState glCtx) {
        boolean v = glCtx.unit23TexCoordSetDuringDraw;
        glCtx.unit23TexCoordSetDuringDraw = false;
        return v;
    }

    public static void forceAttribDefaultsDirty() {
        final GLContextState glCtx = ctx();
        glCtx.dirtyNormalAttrib = true;
        glCtx.dirtyTexCoordAttrib = true;
    }

    // has* bits mark attribs the VBO already supplies; FFP supplies the rest via u_Current* uniforms.
    // Skip the backend vertexAttrib call in either case
    public static void flushDeferredVertexAttribs(GLContextState glCtx, boolean hasColor, boolean hasNormal, boolean hasTexCoord, boolean hasLightmap) {
        final ShaderManager sm = glCtx.ffp;
        final boolean ffpWillHandle = sm.isActive() || (sm.isEnabled() && glCtx.activeProgram == 0);
        if (!hasColor && glCtx.dirtyColorAttrib && !ffpWillHandle) {
            issueAttrib4f(glCtx, Usage.COLOR.getAttributeLocation(), glCtx.color.getRed(), glCtx.color.getGreen(), glCtx.color.getBlue(), glCtx.color.getAlpha());
            glCtx.dirtyColorAttrib = false;
        }
        if (!hasNormal && glCtx.dirtyNormalAttrib && !ffpWillHandle) {
            final var n = sm.currentNormal;
            issueAttrib3f(glCtx, Usage.NORMAL.getAttributeLocation(), n.x, n.y, n.z);
            glCtx.dirtyNormalAttrib = false;
        }
        if (!hasTexCoord && glCtx.dirtyTexCoordAttrib && !ffpWillHandle) {
            final var tc = sm.currentTexCoords[0];
            issueAttrib4f(glCtx, Usage.PRIMARY_UV.getAttributeLocation(), tc.x, tc.y, tc.z, tc.w);
            glCtx.dirtyTexCoordAttrib = false;
        }
        if (!hasLightmap && glCtx.dirtyLightmapAttrib && !ffpWillHandle) {
            issueAttrib4f(glCtx, Usage.SECONDARY_UV.getAttributeLocation(), glCtx.lastBrightnessX, glCtx.lastBrightnessY, 0.0f, 1.0f);
            glCtx.dirtyLightmapAttrib = false;
        }
    }

    public static void setEntityIds(int entity, int blockEntity, int item) {
        rejectExitCapture();
        if (!isMainThread()) return;
        final GLContextState glCtx = ctx();
        final long ids = InstancedAttribs.packEntityInfo(entity, blockEntity, item);
        if (ids == glCtx.entityIds) return;
        TessellatorEntityIds.onIdsChanged(glCtx.entityIds, ids);
        glCtx.entityIds = ids;
        glCtx.dirtyEntityIdsAttrib = true;
    }

    public static void flushEntityIds(GLContextState glCtx) {
        if (!glCtx.dirtyEntityIdsAttrib || glCtx.activeProgram == 0) return;
        final ImmediateExtendedAttribHandler handler = GLSMHooks.immediateExtendedHandler;
        if (handler == null || !handler.wantsEntityIds()) return;
        final long ids = glCtx.entityIds;
        issueAttrib4f(glCtx, ImmediateExtendedAttribHandler.LOC_ENTITY_IDS,
            InstancedAttribs.normalizedId(ids, 0), InstancedAttribs.normalizedId(ids, 16), InstancedAttribs.normalizedId(ids, 32), 0.0f);
        glCtx.dirtyEntityIdsAttrib = false;
    }

    public static void glNormal3b(byte nx, byte ny, byte nz) {
        final float fnx = b2f(nx), fny = b2f(ny), fnz = b2f(nz);
        final GLContextState glCtx = ctx();
        glCtx.ffp.setNormal(fnx, fny, fnz);
        if (DisplayListManager.isRecording() || ImmediateModeRecorder.isDrawing()) {
            ImmediateModeRecorder.setNormal(fnx, fny, fnz);
            return;
        }
        glCtx.dirtyNormalAttrib = true;
    }

    public static void glNormal3d(double nx, double ny, double nz) {
        final float fnx = (float) nx, fny = (float) ny, fnz = (float) nz;
        final GLContextState glCtx = ctx();
        glCtx.ffp.setNormal(fnx, fny, fnz);
        if (DisplayListManager.isRecording() || ImmediateModeRecorder.isDrawing()) {
            ImmediateModeRecorder.setNormal(fnx, fny, fnz);
            return;
        }
        glCtx.dirtyNormalAttrib = true;
    }

    public static void glNormal3f(float nx, float ny, float nz) {
        final GLContextState glCtx = ctx();
        glCtx.ffp.setNormal(nx, ny, nz);
        if (DisplayListManager.isRecording() || ImmediateModeRecorder.isDrawing()) {
            ImmediateModeRecorder.setNormal(nx, ny, nz);
            return;
        }
        glCtx.dirtyNormalAttrib = true;
    }

    public static void glNormal3i(int nx, int ny, int nz) {
        final float fnx = nx / 2147483647.0f, fny = ny / 2147483647.0f, fnz = nz / 2147483647.0f;
        final GLContextState glCtx = ctx();
        glCtx.ffp.setNormal(fnx, fny, fnz);
        if (DisplayListManager.isRecording() || ImmediateModeRecorder.isDrawing()) {
            ImmediateModeRecorder.setNormal(fnx, fny, fnz);
            return;
        }
        glCtx.dirtyNormalAttrib = true;
    }

    public static void glEdgeFlag(boolean flag) {
        final RecordMode mode = DisplayListManager.getRecordMode();
        if (mode != RecordMode.NONE) {
            DisplayListManager.recordStateCommand(() -> glEdgeFlag(flag));
            if (mode == RecordMode.COMPILE) return;
        }
        ctx().edgeFlagState.setEnabled(flag);
    }

    public static void glColor4f(float red, float green, float blue, float alpha) {
        final RecordMode mode = DisplayListManager.getRecordMode();
        if (mode != RecordMode.NONE) {
            DisplayListManager.recordColor(red, green, blue, alpha);
            if (mode == RecordMode.COMPILE) {
                return;
            }
        }
        changeColor(red, green, blue, alpha);
    }

    public static void glColor4d(double red, double green, double blue, double alpha) {
        final RecordMode mode = DisplayListManager.getRecordMode();
        if (mode != RecordMode.NONE) {
            DisplayListManager.recordColor((float) red, (float) green, (float) blue, (float) alpha);
            if (mode == RecordMode.COMPILE) {
                return;
            }
        }
        changeColor((float) red, (float) green, (float) blue, (float) alpha);
    }

    public static void glColor4b(byte red, byte green, byte blue, byte alpha) {
        final RecordMode mode = DisplayListManager.getRecordMode();
        if (mode != RecordMode.NONE) {
            DisplayListManager.recordColor(b2f(red), b2f(green), b2f(blue), b2f(alpha));
            if (mode == RecordMode.COMPILE) {
                return;
            }
        }
        changeColor(b2f(red), b2f(green), b2f(blue), b2f(alpha));
    }

    public static void glColor4ub(byte red, byte green, byte blue, byte alpha) {
        final RecordMode mode = DisplayListManager.getRecordMode();
        if (mode != RecordMode.NONE) {
            DisplayListManager.recordColor(ub2f(red), ub2f(green), ub2f(blue), ub2f(alpha));
            if (mode == RecordMode.COMPILE) {
                return;
            }
        }
        changeColor(ub2f(red), ub2f(green), ub2f(blue), ub2f(alpha));
    }

    public static void glColor3f(float red, float green, float blue) {
        final RecordMode mode = DisplayListManager.getRecordMode();
        if (mode != RecordMode.NONE) {
            DisplayListManager.recordColor(red, green, blue, 1.0F);
            if (mode == RecordMode.COMPILE) {
                return;
            }
        }
        changeColor(red, green, blue, 1.0F);
    }

    public static void glColor3d(double red, double green, double blue) {
        final RecordMode mode = DisplayListManager.getRecordMode();
        if (mode != RecordMode.NONE) {
            DisplayListManager.recordColor((float) red, (float) green, (float) blue, 1.0F);
            if (mode == RecordMode.COMPILE) {
                return;
            }
        }
        changeColor((float) red, (float) green, (float) blue, 1.0F);
    }

    public static void glColor3b(byte red, byte green, byte blue) {
        final RecordMode mode = DisplayListManager.getRecordMode();
        if (mode != RecordMode.NONE) {
            DisplayListManager.recordColor(b2f(red), b2f(green), b2f(blue), 1.0F);
            if (mode == RecordMode.COMPILE) {
                return;
            }
        }
        changeColor(b2f(red), b2f(green), b2f(blue), 1.0F);
    }

    public static void glColor3ub(byte red, byte green, byte blue) {
        final RecordMode mode = DisplayListManager.getRecordMode();
        if (mode != RecordMode.NONE) {
            DisplayListManager.recordColor(ub2f(red), ub2f(green), ub2f(blue), 1.0F);
            if (mode == RecordMode.COMPILE) {
                return;
            }
        }
        changeColor(ub2f(red), ub2f(green), ub2f(blue), 1.0F);
    }

    private static float ub2f(byte b) {
        return (b & 0xFF) / 255.0F;
    }

    private static float b2f(byte b) {
        return ((b - Byte.MIN_VALUE) & 0xFF) / 255.0F;
    }

    private static boolean changeColor(float red, float green, float blue, float alpha) {
        final GLContextState glCtx = ctx();
        glCtx.exitCapture.write(ExitStateCapture.COLOR);
        // Helper function for glColor*
        final boolean caching = isCachingEnabled();
        if (!caching || red != glCtx.color.getRed() || green != glCtx.color.getGreen() || blue != glCtx.color.getBlue() || alpha != glCtx.color.getAlpha()) {
            mod(glCtx.color);
            glCtx.color.setRed(red);
            glCtx.color.setGreen(green);
            glCtx.color.setBlue(blue);
            glCtx.color.setAlpha(alpha);
            glCtx.colorGeneration++;
            if (ImmediateModeRecorder.isDrawing()) {
                ImmediateModeRecorder.setColor(red, green, blue, alpha);
            }
            glCtx.dirtyColorAttrib = true;
            // Only set while an enchantment-glint span is active
            final GlintColorHandler glintHandler = GLSMHooks.glintColorHandler;
            if (glintHandler != null) {
                glintHandler.onColorChanged(red, green, blue, alpha);
            }
            return true;
        }
        return false;
    }

    public static void glSecondaryColor3f(float red, float green, float blue) {
        rejectExitCapture();
        final RecordMode mode = DisplayListManager.getRecordMode();
        if (mode != RecordMode.NONE) {
            DisplayListManager.recordSecondaryColor(red, green, blue);
            if (mode == RecordMode.COMPILE) {
                return;
            }
        }
        changeSecondaryColor(red, green, blue);
    }

    public static void glSecondaryColor3d(double red, double green, double blue) {
        glSecondaryColor3f((float) red, (float) green, (float) blue);
    }

    public static void glSecondaryColor3b(byte red, byte green, byte blue) {
        glSecondaryColor3f(b2f(red), b2f(green), b2f(blue));
    }

    public static void glSecondaryColor3ub(byte red, byte green, byte blue) {
        glSecondaryColor3f(ub2f(red), ub2f(green), ub2f(blue));
    }

    /** Helper for glSecondaryColor* - the color sum is emulated by the FFP shaders, nothing is sent to the driver. */
    private static void changeSecondaryColor(float red, float green, float blue) {
        final GLContextState glCtx = ctx();
        if (!isCachingEnabled() || red != glCtx.secondaryColor.getRed() || green != glCtx.secondaryColor.getGreen() || blue != glCtx.secondaryColor.getBlue()) {
            if (glCtx.colorSumState.isEnabled()) beforeUncapturedStateChange();
            mod(glCtx.secondaryColor);
            glCtx.secondaryColor.setRed(red);
            glCtx.secondaryColor.setGreen(green);
            glCtx.secondaryColor.setBlue(blue);
            glCtx.fragmentGeneration++;
        }
    }

    public static void glTexCoord1f(float s) {
        if (DisplayListManager.isRecording() || ImmediateModeRecorder.isDrawing()) {
            ImmediateModeRecorder.setTexCoord(s, 0.0f);
            return;
        }
        final GLContextState glCtx = ctx();
        glCtx.ffp.setTexCoord(s, 0.0f, 0.0f, 1.0f);
        glCtx.dirtyTexCoordAttrib = true;
    }

    public static void glTexCoord1d(double s) {
        if (DisplayListManager.isRecording() || ImmediateModeRecorder.isDrawing()) {
            ImmediateModeRecorder.setTexCoord((float) s, 0.0f);
            return;
        }
        final GLContextState glCtx = ctx();
        glCtx.ffp.setTexCoord((float) s, 0.0f, 0.0f, 1.0f);
        glCtx.dirtyTexCoordAttrib = true;
    }

    public static void glTexCoord2f(float s, float t) {
        if (DisplayListManager.isRecording() || ImmediateModeRecorder.isDrawing()) {
            ImmediateModeRecorder.setTexCoord(s, t);
            return;
        }
        final GLContextState glCtx = ctx();
        glCtx.ffp.setTexCoord(s, t, 0.0f, 1.0f);
        glCtx.dirtyTexCoordAttrib = true;
    }

    public static void glTexCoord2d(double s, double t) {
        if (DisplayListManager.isRecording() || ImmediateModeRecorder.isDrawing()) {
            ImmediateModeRecorder.setTexCoord((float) s, (float) t);
            return;
        }
        final GLContextState glCtx = ctx();
        glCtx.ffp.setTexCoord((float) s, (float) t, 0.0f, 1.0f);
        glCtx.dirtyTexCoordAttrib = true;
    }

    public static void glTexCoord3f(float s, float t, float r) {
        if (DisplayListManager.isRecording() || ImmediateModeRecorder.isDrawing()) {
            ImmediateModeRecorder.setTexCoord(s, t);  // Only track s,t for 2D textures
            return;
        }
        final GLContextState glCtx = ctx();
        glCtx.ffp.setTexCoord(s, t, r, 1.0f);
        glCtx.dirtyTexCoordAttrib = true;
    }

    public static void glTexCoord3d(double s, double t, double r) {
        if (DisplayListManager.isRecording() || ImmediateModeRecorder.isDrawing()) {
            ImmediateModeRecorder.setTexCoord((float) s, (float) t);
            return;
        }
        final GLContextState glCtx = ctx();
        glCtx.ffp.setTexCoord((float) s, (float) t, (float) r, 1.0f);
        glCtx.dirtyTexCoordAttrib = true;
    }

    public static void glTexCoord4f(float s, float t, float r, float q) {
        if (DisplayListManager.isRecording() || ImmediateModeRecorder.isDrawing()) {
            ImmediateModeRecorder.setTexCoord(s, t);
            return;
        }
        final GLContextState glCtx = ctx();
        glCtx.ffp.setTexCoord(s, t, r, q);
        glCtx.dirtyTexCoordAttrib = true;
    }

    public static void glTexCoord4d(double s, double t, double r, double q) {
        if (DisplayListManager.isRecording() || ImmediateModeRecorder.isDrawing()) {
            ImmediateModeRecorder.setTexCoord((float) s, (float) t);
            return;
        }
        final GLContextState glCtx = ctx();
        glCtx.ffp.setTexCoord((float) s, (float) t, (float) r, (float) q);
        glCtx.dirtyTexCoordAttrib = true;
    }

    public static void glVertexAttrib2f(int index, float v0, float v1) {
        glVertexAttrib4f(index, v0, v1, 0.0f, 1.0f);
    }

    public static void glVertexAttrib2s(int index, short v0, short v1) {
        glVertexAttrib4f(index, v0, v1, 0.0f, 1.0f);
    }

    public static void glVertexAttrib3f(int index, float v0, float v1, float v2) {
        glVertexAttrib4f(index, v0, v1, v2, 1.0f);
    }

    public static void glVertexAttrib4f(int index, float v0, float v1, float v2, float v3) {
        final RecordMode mode = DisplayListManager.getRecordMode();
        if (mode != RecordMode.NONE) {
            DisplayListManager.recordVertexAttrib(index, v0, v1, v2, v3);
            if (mode == RecordMode.COMPILE) return;
        }
        setGenericCurrent(index, Float.floatToRawIntBits(v0), Float.floatToRawIntBits(v1), Float.floatToRawIntBits(v2), Float.floatToRawIntBits(v3), KIND_FLOAT);
    }

    private static final int KIND_FLOAT = 0;
    private static final int KIND_INT = 1;
    private static final int KIND_UINT = 2;

    private static void vertexAttribI(int index, int x, int y, int z, int w, int kind) {
        final RecordMode mode = DisplayListManager.getRecordMode();
        if (mode != RecordMode.NONE) {
            DisplayListManager.recordVertexAttribI(index, kind == KIND_UINT, x, y, z, w);
            if (mode == RecordMode.COMPILE) return;
        }
        setGenericCurrent(index, x, y, z, w, kind);
    }

    private static void setGenericCurrent(int index, int x, int y, int z, int w, int kind) {
        rejectExitCapture();
        if (!GLSMVertexInput.isValidAttrib(index)) {
            recordError(GL11.GL_INVALID_VALUE);
            return;
        }
        if (!isCachingEnabled()) {
            beforeUncapturedStateChange();
            sendGenericCurrent(index, x, y, z, w, kind);
            return;
        }
        final GLContextState glCtx = ctx();
        final ArrayStateStack current = glCtx.genericCurrent;
        final int[] issued = glCtx.genericCurrentIssued;
        final int base = index * 4;
        final int kindSlot = GLContextState.GENERIC_CURRENT_VALUE_SLOTS + index;
        final boolean stored = current.getInt(base) == x && current.getInt(base + 1) == y && current.getInt(base + 2) == z && current.getInt(base + 3) == w
            && current.getInt(kindSlot) == kind;
        if (stored && issuedEquals(issued, index, x, y, z, w, kind)) return;
        beforeUncapturedStateChange();
        if (!stored) {
            mod(current).setInt(base, x);
            current.setInt(base + 1, y);
            current.setInt(base + 2, z);
            current.setInt(base + 3, w);
            current.setInt(kindSlot, kind);
        }
        issueGenericCurrent(glCtx, index, x, y, z, w, kind);
    }

    private static void sendGenericCurrent(int index, int x, int y, int z, int w, int kind) {
        switch (kind) {
            case KIND_INT -> RENDER_BACKEND.vertexAttribI4i(index, x, y, z, w);
            case KIND_UINT -> RENDER_BACKEND.vertexAttribI4ui(index, x, y, z, w);
            default -> RENDER_BACKEND.vertexAttrib4f(index, Float.intBitsToFloat(x), Float.intBitsToFloat(y), Float.intBitsToFloat(z), Float.intBitsToFloat(w));
        }
    }

    private static void issueGenericCurrent(GLContextState glCtx, int index, int x, int y, int z, int w, int kind) {
        sendGenericCurrent(index, x, y, z, w, kind);
        markGenericIssued(glCtx, index, x, y, z, w, kind);
    }

    static void issueAttrib4f(GLContextState glCtx, int index, float x, float y, float z, float w) {
        RENDER_BACKEND.vertexAttrib4f(index, x, y, z, w);
        markGenericIssued(glCtx, index, Float.floatToRawIntBits(x), Float.floatToRawIntBits(y), Float.floatToRawIntBits(z), Float.floatToRawIntBits(w), KIND_FLOAT);
    }

    static void issueAttrib3f(GLContextState glCtx, int index, float x, float y, float z) {
        RENDER_BACKEND.vertexAttrib3f(index, x, y, z);
        markGenericIssued(glCtx, index, Float.floatToRawIntBits(x), Float.floatToRawIntBits(y), Float.floatToRawIntBits(z), GLContextState.GENERIC_CURRENT_ONE, KIND_FLOAT);
    }

    private static void markGenericIssued(GLContextState glCtx, int index, int x, int y, int z, int w, int kind) {
        if (index < 0 || index >= VAOManager.MAX_ATTRIBS) return;
        final int[] issued = glCtx.genericCurrentIssued;
        if (issuedEquals(issued, index, x, y, z, w, kind)) return;
        final int base = index * 4;
        issued[base] = x;
        issued[base + 1] = y;
        issued[base + 2] = z;
        issued[base + 3] = w;
        issued[GLContextState.GENERIC_CURRENT_VALUE_SLOTS + index] = kind;
        glCtx.genericIssuedGeneration++;
    }

    private static boolean issuedEquals(int[] issued, int index, int x, int y, int z, int w, int kind) {
        final int base = index * 4;
        return issued[base] == x && issued[base + 1] == y && issued[base + 2] == z && issued[base + 3] == w
            && issued[GLContextState.GENERIC_CURRENT_VALUE_SLOTS + index] == kind;
    }

    static int issueRestoredGenericCurrent(GLContextState glCtx) {
        final ArrayStateStack current = glCtx.genericCurrent;
        final int[] issued = glCtx.genericCurrentIssued;
        int calls = 0;
        for (int i = 0; i < VAOManager.MAX_ATTRIBS; i++) {
            final int base = i * 4;
            final int kindSlot = GLContextState.GENERIC_CURRENT_VALUE_SLOTS + i;
            final int x = current.getInt(base), y = current.getInt(base + 1), z = current.getInt(base + 2), w = current.getInt(base + 3);
            final int kind = current.getInt(kindSlot);
            if (issuedEquals(issued, i, x, y, z, w, kind)) continue;
            issueGenericCurrent(glCtx, i, x, y, z, w, kind);
            markFfpCurrentDirty(glCtx, i);
            calls++;
        }
        return calls;
    }

    private static void markFfpCurrentDirty(GLContextState glCtx, int index) {
        if (index == Usage.COLOR.getAttributeLocation()) {
            glCtx.dirtyColorAttrib = true;
        } else if (index == Usage.NORMAL.getAttributeLocation()) {
            glCtx.dirtyNormalAttrib = true;
        } else if (index == Usage.PRIMARY_UV.getAttributeLocation()) {
            glCtx.dirtyTexCoordAttrib = true;
        } else if (index == Usage.SECONDARY_UV.getAttributeLocation()) {
            glCtx.dirtyLightmapAttrib = true;
        } else if (index == ImmediateExtendedAttribHandler.LOC_ENTITY_IDS) {
            glCtx.dirtyEntityIdsAttrib = true;
        }
    }

    static void replayGenericCurrent(GLContextState glCtx) {
        final ArrayStateStack current = glCtx.genericCurrent;
        for (int i = 0; i < VAOManager.MAX_ATTRIBS; i++) {
            final int base = i * 4;
            issueGenericCurrent(glCtx, i, current.getInt(base), current.getInt(base + 1), current.getInt(base + 2), current.getInt(base + 3),
                current.getInt(GLContextState.GENERIC_CURRENT_VALUE_SLOTS + i));
        }
    }

    private static float ubyteToFloat(byte v) {
        return (v & 0xFF) / 255.0f;
    }

    private static float byteToFloat(byte v) {
        return (2.0f * v + 1.0f) * (1.0f / 255.0f);
    }

    private static float ushortToFloat(short v) {
        return (v & 0xFFFF) * (1.0f / 65535.0f);
    }

    private static float shortToFloat(short v) {
        return (2.0f * v + 1.0f) * (1.0f / 65535.0f);
    }

    private static float uintToFloat(int v) {
        return (float) ((v & 0xFFFFFFFFL) * (1.0f / 4294967295.0));
    }

    private static float intToFloat(int v) {
        return (float) ((2.0f * v + 1.0f) * (1.0f / 4294967294.0));
    }

    public static void glVertexAttrib1f(int index, float x) {
        glVertexAttrib4f(index, x, 0.0f, 0.0f, 1.0f);
    }

    public static void glVertexAttrib1s(int index, short x) {
        glVertexAttrib4f(index, (float) x, 0.0f, 0.0f, 1.0f);
    }

    public static void glVertexAttrib1d(int index, double x) {
        glVertexAttrib4f(index, (float) x, 0.0f, 0.0f, 1.0f);
    }

    public static void glVertexAttrib2d(int index, double x, double y) {
        glVertexAttrib4f(index, (float) x, (float) y, 0.0f, 1.0f);
    }

    public static void glVertexAttrib3s(int index, short x, short y, short z) {
        glVertexAttrib4f(index, (float) x, (float) y, (float) z, 1.0f);
    }

    public static void glVertexAttrib3d(int index, double x, double y, double z) {
        glVertexAttrib4f(index, (float) x, (float) y, (float) z, 1.0f);
    }

    public static void glVertexAttrib4s(int index, short x, short y, short z, short w) {
        glVertexAttrib4f(index, (float) x, (float) y, (float) z, (float) w);
    }

    public static void glVertexAttrib4d(int index, double x, double y, double z, double w) {
        glVertexAttrib4f(index, (float) x, (float) y, (float) z, (float) w);
    }

    public static void glVertexAttrib4Nub(int index, byte x, byte y, byte z, byte w) {
        glVertexAttrib4f(index, ubyteToFloat(x), ubyteToFloat(y), ubyteToFloat(z), ubyteToFloat(w));
    }

    public static void glVertexAttribI1i(int index, int x) {
        vertexAttribI(index, x, 0, 0, 1, KIND_INT);
    }

    public static void glVertexAttribI1ui(int index, int x) {
        vertexAttribI(index, x, 0, 0, 1, KIND_UINT);
    }

    public static void glVertexAttribI2i(int index, int x, int y) {
        vertexAttribI(index, x, y, 0, 1, KIND_INT);
    }

    public static void glVertexAttribI2ui(int index, int x, int y) {
        vertexAttribI(index, x, y, 0, 1, KIND_UINT);
    }

    public static void glVertexAttribI3i(int index, int x, int y, int z) {
        vertexAttribI(index, x, y, z, 1, KIND_INT);
    }

    public static void glVertexAttribI3ui(int index, int x, int y, int z) {
        vertexAttribI(index, x, y, z, 1, KIND_UINT);
    }

    public static void glVertexAttribI4i(int index, int x, int y, int z, int w) {
        vertexAttribI(index, x, y, z, w, KIND_INT);
    }

    public static void glVertexAttribI4ui(int index, int x, int y, int z, int w) {
        vertexAttribI(index, x, y, z, w, KIND_UINT);
    }

    public static void glVertexAttrib1fv(int index, FloatBuffer v) {
        glVertexAttrib4f(index, v.get(v.position() + 0), 0.0f, 0.0f, 1.0f);
    }

    public static void glVertexAttrib1fv(int index, float[] v) {
        glVertexAttrib4f(index, v[0], 0.0f, 0.0f, 1.0f);
    }

    public static void glVertexAttrib1sv(int index, ShortBuffer v) {
        glVertexAttrib4f(index, (float) v.get(v.position() + 0), 0.0f, 0.0f, 1.0f);
    }

    public static void glVertexAttrib1sv(int index, short[] v) {
        glVertexAttrib4f(index, (float) v[0], 0.0f, 0.0f, 1.0f);
    }

    public static void glVertexAttrib1dv(int index, DoubleBuffer v) {
        glVertexAttrib4f(index, (float) v.get(v.position() + 0), 0.0f, 0.0f, 1.0f);
    }

    public static void glVertexAttrib1dv(int index, double[] v) {
        glVertexAttrib4f(index, (float) v[0], 0.0f, 0.0f, 1.0f);
    }

    public static void glVertexAttrib2fv(int index, FloatBuffer v) {
        glVertexAttrib4f(index, v.get(v.position() + 0), v.get(v.position() + 1), 0.0f, 1.0f);
    }

    public static void glVertexAttrib2fv(int index, float[] v) {
        glVertexAttrib4f(index, v[0], v[1], 0.0f, 1.0f);
    }

    public static void glVertexAttrib2sv(int index, ShortBuffer v) {
        glVertexAttrib4f(index, (float) v.get(v.position() + 0), (float) v.get(v.position() + 1), 0.0f, 1.0f);
    }

    public static void glVertexAttrib2sv(int index, short[] v) {
        glVertexAttrib4f(index, (float) v[0], (float) v[1], 0.0f, 1.0f);
    }

    public static void glVertexAttrib2dv(int index, DoubleBuffer v) {
        glVertexAttrib4f(index, (float) v.get(v.position() + 0), (float) v.get(v.position() + 1), 0.0f, 1.0f);
    }

    public static void glVertexAttrib2dv(int index, double[] v) {
        glVertexAttrib4f(index, (float) v[0], (float) v[1], 0.0f, 1.0f);
    }

    public static void glVertexAttrib3fv(int index, FloatBuffer v) {
        glVertexAttrib4f(index, v.get(v.position() + 0), v.get(v.position() + 1), v.get(v.position() + 2), 1.0f);
    }

    public static void glVertexAttrib3fv(int index, float[] v) {
        glVertexAttrib4f(index, v[0], v[1], v[2], 1.0f);
    }

    public static void glVertexAttrib3sv(int index, ShortBuffer v) {
        glVertexAttrib4f(index, (float) v.get(v.position() + 0), (float) v.get(v.position() + 1), (float) v.get(v.position() + 2), 1.0f);
    }

    public static void glVertexAttrib3sv(int index, short[] v) {
        glVertexAttrib4f(index, (float) v[0], (float) v[1], (float) v[2], 1.0f);
    }

    public static void glVertexAttrib3dv(int index, DoubleBuffer v) {
        glVertexAttrib4f(index, (float) v.get(v.position() + 0), (float) v.get(v.position() + 1), (float) v.get(v.position() + 2), 1.0f);
    }

    public static void glVertexAttrib3dv(int index, double[] v) {
        glVertexAttrib4f(index, (float) v[0], (float) v[1], (float) v[2], 1.0f);
    }

    public static void glVertexAttrib4fv(int index, FloatBuffer v) {
        glVertexAttrib4f(index, v.get(v.position() + 0), v.get(v.position() + 1), v.get(v.position() + 2), v.get(v.position() + 3));
    }

    public static void glVertexAttrib4fv(int index, float[] v) {
        glVertexAttrib4f(index, v[0], v[1], v[2], v[3]);
    }

    public static void glVertexAttrib4sv(int index, ShortBuffer v) {
        glVertexAttrib4f(index, (float) v.get(v.position() + 0), (float) v.get(v.position() + 1), (float) v.get(v.position() + 2), (float) v.get(v.position() + 3));
    }

    public static void glVertexAttrib4sv(int index, short[] v) {
        glVertexAttrib4f(index, (float) v[0], (float) v[1], (float) v[2], (float) v[3]);
    }

    public static void glVertexAttrib4dv(int index, DoubleBuffer v) {
        glVertexAttrib4f(index, (float) v.get(v.position() + 0), (float) v.get(v.position() + 1), (float) v.get(v.position() + 2), (float) v.get(v.position() + 3));
    }

    public static void glVertexAttrib4dv(int index, double[] v) {
        glVertexAttrib4f(index, (float) v[0], (float) v[1], (float) v[2], (float) v[3]);
    }

    public static void glVertexAttrib4iv(int index, IntBuffer v) {
        glVertexAttrib4f(index, (float) v.get(v.position() + 0), (float) v.get(v.position() + 1), (float) v.get(v.position() + 2), (float) v.get(v.position() + 3));
    }

    public static void glVertexAttrib4iv(int index, int[] v) {
        glVertexAttrib4f(index, (float) v[0], (float) v[1], (float) v[2], (float) v[3]);
    }

    public static void glVertexAttrib4bv(int index, ByteBuffer v) {
        glVertexAttrib4f(index, (float) v.get(v.position() + 0), (float) v.get(v.position() + 1), (float) v.get(v.position() + 2), (float) v.get(v.position() + 3));
    }

    public static void glVertexAttrib4ubv(int index, ByteBuffer v) {
        glVertexAttrib4f(index, (float) (v.get(v.position() + 0) & 0xFF), (float) (v.get(v.position() + 1) & 0xFF), (float) (v.get(v.position() + 2) & 0xFF), (float) (v.get(v.position() + 3) & 0xFF));
    }

    public static void glVertexAttrib4usv(int index, ShortBuffer v) {
        glVertexAttrib4f(index, (float) (v.get(v.position() + 0) & 0xFFFF), (float) (v.get(v.position() + 1) & 0xFFFF), (float) (v.get(v.position() + 2) & 0xFFFF), (float) (v.get(v.position() + 3) & 0xFFFF));
    }

    public static void glVertexAttrib4usv(int index, short[] v) {
        glVertexAttrib4f(index, (float) (v[0] & 0xFFFF), (float) (v[1] & 0xFFFF), (float) (v[2] & 0xFFFF), (float) (v[3] & 0xFFFF));
    }

    public static void glVertexAttrib4uiv(int index, IntBuffer v) {
        glVertexAttrib4f(index, (float) (v.get(v.position() + 0) & 0xFFFFFFFFL), (float) (v.get(v.position() + 1) & 0xFFFFFFFFL), (float) (v.get(v.position() + 2) & 0xFFFFFFFFL), (float) (v.get(v.position() + 3) & 0xFFFFFFFFL));
    }

    public static void glVertexAttrib4uiv(int index, int[] v) {
        glVertexAttrib4f(index, (float) (v[0] & 0xFFFFFFFFL), (float) (v[1] & 0xFFFFFFFFL), (float) (v[2] & 0xFFFFFFFFL), (float) (v[3] & 0xFFFFFFFFL));
    }

    public static void glVertexAttrib4Nbv(int index, ByteBuffer v) {
        glVertexAttrib4f(index, byteToFloat(v.get(v.position() + 0)), byteToFloat(v.get(v.position() + 1)), byteToFloat(v.get(v.position() + 2)), byteToFloat(v.get(v.position() + 3)));
    }

    public static void glVertexAttrib4Nsv(int index, ShortBuffer v) {
        glVertexAttrib4f(index, shortToFloat(v.get(v.position() + 0)), shortToFloat(v.get(v.position() + 1)), shortToFloat(v.get(v.position() + 2)), shortToFloat(v.get(v.position() + 3)));
    }

    public static void glVertexAttrib4Nsv(int index, short[] v) {
        glVertexAttrib4f(index, shortToFloat(v[0]), shortToFloat(v[1]), shortToFloat(v[2]), shortToFloat(v[3]));
    }

    public static void glVertexAttrib4Niv(int index, IntBuffer v) {
        glVertexAttrib4f(index, intToFloat(v.get(v.position() + 0)), intToFloat(v.get(v.position() + 1)), intToFloat(v.get(v.position() + 2)), intToFloat(v.get(v.position() + 3)));
    }

    public static void glVertexAttrib4Niv(int index, int[] v) {
        glVertexAttrib4f(index, intToFloat(v[0]), intToFloat(v[1]), intToFloat(v[2]), intToFloat(v[3]));
    }

    public static void glVertexAttrib4Nubv(int index, ByteBuffer v) {
        glVertexAttrib4f(index, ubyteToFloat(v.get(v.position() + 0)), ubyteToFloat(v.get(v.position() + 1)), ubyteToFloat(v.get(v.position() + 2)), ubyteToFloat(v.get(v.position() + 3)));
    }

    public static void glVertexAttrib4Nusv(int index, ShortBuffer v) {
        glVertexAttrib4f(index, ushortToFloat(v.get(v.position() + 0)), ushortToFloat(v.get(v.position() + 1)), ushortToFloat(v.get(v.position() + 2)), ushortToFloat(v.get(v.position() + 3)));
    }

    public static void glVertexAttrib4Nusv(int index, short[] v) {
        glVertexAttrib4f(index, ushortToFloat(v[0]), ushortToFloat(v[1]), ushortToFloat(v[2]), ushortToFloat(v[3]));
    }

    public static void glVertexAttrib4Nuiv(int index, IntBuffer v) {
        glVertexAttrib4f(index, uintToFloat(v.get(v.position() + 0)), uintToFloat(v.get(v.position() + 1)), uintToFloat(v.get(v.position() + 2)), uintToFloat(v.get(v.position() + 3)));
    }

    public static void glVertexAttrib4Nuiv(int index, int[] v) {
        glVertexAttrib4f(index, uintToFloat(v[0]), uintToFloat(v[1]), uintToFloat(v[2]), uintToFloat(v[3]));
    }

    public static void glVertexAttribI1iv(int index, IntBuffer v) {
        vertexAttribI(index, v.get(v.position() + 0), 0, 0, 1, KIND_INT);
    }

    public static void glVertexAttribI1iv(int index, int[] v) {
        vertexAttribI(index, v[0], 0, 0, 1, KIND_INT);
    }

    public static void glVertexAttribI1uiv(int index, IntBuffer v) {
        vertexAttribI(index, v.get(v.position() + 0), 0, 0, 1, KIND_UINT);
    }

    public static void glVertexAttribI1uiv(int index, int[] v) {
        vertexAttribI(index, v[0], 0, 0, 1, KIND_UINT);
    }

    public static void glVertexAttribI1(int index, IntBuffer v) {
        vertexAttribI(index, v.get(v.position() + 0), 0, 0, 1, KIND_INT);
    }

    public static void glVertexAttribI1u(int index, IntBuffer v) {
        vertexAttribI(index, v.get(v.position() + 0), 0, 0, 1, KIND_UINT);
    }

    public static void glVertexAttribI2iv(int index, IntBuffer v) {
        vertexAttribI(index, v.get(v.position() + 0), v.get(v.position() + 1), 0, 1, KIND_INT);
    }

    public static void glVertexAttribI2iv(int index, int[] v) {
        vertexAttribI(index, v[0], v[1], 0, 1, KIND_INT);
    }

    public static void glVertexAttribI2uiv(int index, IntBuffer v) {
        vertexAttribI(index, v.get(v.position() + 0), v.get(v.position() + 1), 0, 1, KIND_UINT);
    }

    public static void glVertexAttribI2uiv(int index, int[] v) {
        vertexAttribI(index, v[0], v[1], 0, 1, KIND_UINT);
    }

    public static void glVertexAttribI2(int index, IntBuffer v) {
        vertexAttribI(index, v.get(v.position() + 0), v.get(v.position() + 1), 0, 1, KIND_INT);
    }

    public static void glVertexAttribI2u(int index, IntBuffer v) {
        vertexAttribI(index, v.get(v.position() + 0), v.get(v.position() + 1), 0, 1, KIND_UINT);
    }

    public static void glVertexAttribI3iv(int index, IntBuffer v) {
        vertexAttribI(index, v.get(v.position() + 0), v.get(v.position() + 1), v.get(v.position() + 2), 1, KIND_INT);
    }

    public static void glVertexAttribI3iv(int index, int[] v) {
        vertexAttribI(index, v[0], v[1], v[2], 1, KIND_INT);
    }

    public static void glVertexAttribI3uiv(int index, IntBuffer v) {
        vertexAttribI(index, v.get(v.position() + 0), v.get(v.position() + 1), v.get(v.position() + 2), 1, KIND_UINT);
    }

    public static void glVertexAttribI3uiv(int index, int[] v) {
        vertexAttribI(index, v[0], v[1], v[2], 1, KIND_UINT);
    }

    public static void glVertexAttribI3(int index, IntBuffer v) {
        vertexAttribI(index, v.get(v.position() + 0), v.get(v.position() + 1), v.get(v.position() + 2), 1, KIND_INT);
    }

    public static void glVertexAttribI3u(int index, IntBuffer v) {
        vertexAttribI(index, v.get(v.position() + 0), v.get(v.position() + 1), v.get(v.position() + 2), 1, KIND_UINT);
    }

    public static void glVertexAttribI4iv(int index, IntBuffer v) {
        vertexAttribI(index, v.get(v.position() + 0), v.get(v.position() + 1), v.get(v.position() + 2), v.get(v.position() + 3), KIND_INT);
    }

    public static void glVertexAttribI4iv(int index, int[] v) {
        vertexAttribI(index, v[0], v[1], v[2], v[3], KIND_INT);
    }

    public static void glVertexAttribI4uiv(int index, IntBuffer v) {
        vertexAttribI(index, v.get(v.position() + 0), v.get(v.position() + 1), v.get(v.position() + 2), v.get(v.position() + 3), KIND_UINT);
    }

    public static void glVertexAttribI4uiv(int index, int[] v) {
        vertexAttribI(index, v[0], v[1], v[2], v[3], KIND_UINT);
    }

    public static void glVertexAttribI4(int index, IntBuffer v) {
        vertexAttribI(index, v.get(v.position() + 0), v.get(v.position() + 1), v.get(v.position() + 2), v.get(v.position() + 3), KIND_INT);
    }

    public static void glVertexAttribI4u(int index, IntBuffer v) {
        vertexAttribI(index, v.get(v.position() + 0), v.get(v.position() + 1), v.get(v.position() + 2), v.get(v.position() + 3), KIND_UINT);
    }

    public static void glVertexAttribI4bv(int index, ByteBuffer v) {
        vertexAttribI(index, v.get(v.position() + 0), v.get(v.position() + 1), v.get(v.position() + 2), v.get(v.position() + 3), KIND_INT);
    }

    public static void glVertexAttribI4sv(int index, ShortBuffer v) {
        vertexAttribI(index, v.get(v.position() + 0), v.get(v.position() + 1), v.get(v.position() + 2), v.get(v.position() + 3), KIND_INT);
    }

    public static void glVertexAttribI4sv(int index, short[] v) {
        vertexAttribI(index, v[0], v[1], v[2], v[3], KIND_INT);
    }

    public static void glVertexAttribI4ubv(int index, ByteBuffer v) {
        vertexAttribI(index, v.get(v.position() + 0) & 0xFF, v.get(v.position() + 1) & 0xFF, v.get(v.position() + 2) & 0xFF, v.get(v.position() + 3) & 0xFF, KIND_UINT);
    }

    public static void glVertexAttribI4usv(int index, ShortBuffer v) {
        vertexAttribI(index, v.get(v.position() + 0) & 0xFFFF, v.get(v.position() + 1) & 0xFFFF, v.get(v.position() + 2) & 0xFFFF, v.get(v.position() + 3) & 0xFFFF, KIND_UINT);
    }

    public static void glVertexAttribI4usv(int index, short[] v) {
        vertexAttribI(index, v[0] & 0xFFFF, v[1] & 0xFFFF, v[2] & 0xFFFF, v[3] & 0xFFFF, KIND_UINT);
    }

    public static void glVertexAttribI4(int index, ByteBuffer v) {
        vertexAttribI(index, v.get(v.position() + 0), v.get(v.position() + 1), v.get(v.position() + 2), v.get(v.position() + 3), KIND_INT);
    }

    public static void glVertexAttribI4(int index, ShortBuffer v) {
        vertexAttribI(index, v.get(v.position() + 0), v.get(v.position() + 1), v.get(v.position() + 2), v.get(v.position() + 3), KIND_INT);
    }

    public static void glVertexAttribI4u(int index, ByteBuffer v) {
        vertexAttribI(index, v.get(v.position() + 0) & 0xFF, v.get(v.position() + 1) & 0xFF, v.get(v.position() + 2) & 0xFF, v.get(v.position() + 3) & 0xFF, KIND_UINT);
    }

    public static void glVertexAttribI4u(int index, ShortBuffer v) {
        vertexAttribI(index, v.get(v.position() + 0) & 0xFFFF, v.get(v.position() + 1) & 0xFFFF, v.get(v.position() + 2) & 0xFFFF, v.get(v.position() + 3) & 0xFFFF, KIND_UINT);
    }

    public static void glMultiTexCoord2f(int target, float s, float t) {
        final GLContextState glCtx = ctx();
        if (target == GL13.GL_TEXTURE0) {
            if (DisplayListManager.isRecording() || ImmediateModeRecorder.isDrawing()) {
                ImmediateModeRecorder.setTexCoord(s, t);
                return;
            }
            glCtx.ffp.setTexCoord(s, t, 0.0f, 1.0f);
            glCtx.dirtyTexCoordAttrib = true;
        } else if (target == GL13.GL_TEXTURE1) {
            if (ImmediateModeRecorder.isDrawing()) {
                ImmediateModeRecorder.setLightmapCoord(s, t);
                return;
            }
            setLightmapTextureCoords(target, s, t);
        } else {
            final int unit = target - GL13.GL_TEXTURE0;
            if (unit >= 2 && unit < 4) {
                if (DisplayListManager.isRecording() || ImmediateModeRecorder.isDrawing()) {
                    glCtx.unit23TexCoordSetDuringDraw = true;
                }
                beforeUncapturedStateChange();
                glCtx.ffp.setTexCoord(unit, s, t, 0.0f, 1.0f);
            } else {
                glCtx.exitCapture.reject();
            }
        }
    }

    public static void glMultiTexCoord2d(int target, double s, double t) {
        glMultiTexCoord2f(target, (float) s, (float) t);
    }

    public static void glMultiTexCoord2s(int target, short s, short t) {
        glMultiTexCoord2f(target, s, t);
    }

    public static void setLightmapTextureCoords(int unit, float x, float y) {
        if (unit != GL13.GL_TEXTURE1) {
            rejectExitCapture();
            return;
        }
        final GLContextState glCtx = ctx();
        glCtx.exitCapture.write(ExitStateCapture.LIGHTMAP);
        final RecordMode mode = DisplayListManager.getRecordMode();
        if (mode != RecordMode.NONE) {
            DisplayListManager.recordStateCommand(() -> setLightmapTextureCoords(unit, x, y));
            if (mode == RecordMode.COMPILE) return;
        }
        glCtx.lastBrightnessX = x;
        glCtx.lastBrightnessY = y;
        glCtx.dirtyLightmapAttrib = true;
        if (GLSMHooks.LIGHTMAP_COORDS.hasListeners()) {
            GLSMHooks.lightmapCoordsEvent.x = x;
            GLSMHooks.lightmapCoordsEvent.y = y;
            GLSMHooks.LIGHTMAP_COORDS.post(GLSMHooks.lightmapCoordsEvent);
        }
    }

    public static float getOverlayR() {
        return ctx().overlayR;
    }

    public static float getOverlayG() {
        return ctx().overlayG;
    }

    public static float getOverlayB() {
        return ctx().overlayB;
    }

    public static float getOverlayA() {
        return ctx().overlayA;
    }

    public static float getShaderColorR() {
        return ctx().shaderColorR;
    }

    public static float getShaderColorG() {
        return ctx().shaderColorG;
    }

    public static float getShaderColorB() {
        return ctx().shaderColorB;
    }

    public static float getShaderColorA() {
        return ctx().shaderColorA;
    }

    public static Color4Stack getColor() {
        return ctx().color;
    }

    public static Color4Stack getSecondaryColor() {
        return ctx().secondaryColor;
    }

    public static BooleanStateStack getColorSumState() {
        return ctx().colorSumState;
    }
}
