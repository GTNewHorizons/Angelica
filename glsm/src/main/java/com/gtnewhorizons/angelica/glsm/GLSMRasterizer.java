package com.gtnewhorizons.angelica.glsm;

import com.gtnewhorizons.angelica.glsm.DisplayListManager.RecordMode;
import com.gtnewhorizons.angelica.glsm.stacks.ArrayStateStack;
import com.gtnewhorizons.angelica.glsm.stacks.BooleanStateStack;
import com.gtnewhorizons.angelica.glsm.stacks.IntegerStateStack;
import com.gtnewhorizons.angelica.glsm.stacks.LineStateStack;
import com.gtnewhorizons.angelica.glsm.stacks.PointStateStack;
import com.gtnewhorizons.angelica.glsm.stacks.PolygonStateStack;
import com.gtnewhorizons.angelica.glsm.stacks.ScissorStateStack;
import com.gtnewhorizons.angelica.glsm.stacks.ViewPortStateStack;
import com.gtnewhorizons.angelica.glsm.states.ClipPlaneState;
import com.gtnewhorizons.angelica.glsm.states.ScissorState;
import com.gtnewhorizons.angelica.glsm.states.ViewportState;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL12;
import org.lwjgl.opengl.GL13;
import org.lwjgl.opengl.GL14;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL45;
import java.nio.ByteBuffer;
import java.nio.DoubleBuffer;
import java.nio.FloatBuffer;
import java.nio.IntBuffer;

import static com.gtnewhorizons.angelica.glsm.GLContextState.GEN_RASTER;
import static com.gtnewhorizons.angelica.glsm.GLContextState.GEN_VIEWPORT;
import static com.gtnewhorizons.angelica.glsm.GLStateManager.LOGGER;
import static com.gtnewhorizons.angelica.glsm.GLStateManager.MAX_CLIP_PLANES;
import static com.gtnewhorizons.angelica.glsm.GLStateManager.MAX_VIEWPORTS;
import static com.gtnewhorizons.angelica.glsm.GLStateManager.beforeUncapturedStateChange;
import static com.gtnewhorizons.angelica.glsm.GLStateManager.ctx;
import static com.gtnewhorizons.angelica.glsm.GLStateManager.guardUnsupportedFFP;
import static com.gtnewhorizons.angelica.glsm.GLStateManager.isCachingEnabled;
import static com.gtnewhorizons.angelica.glsm.GLStateManager.mod;
import static com.gtnewhorizons.angelica.glsm.GLStateManager.recordError;
import static com.gtnewhorizons.angelica.glsm.GLStateManager.rejectExitCapture;
import static com.gtnewhorizons.angelica.glsm.backend.BackendManager.RENDER_BACKEND;

public final class GLSMRasterizer {

    private GLSMRasterizer() {}

    static float maxPointSize;

    // Line width range queried at init from GL_ALIASED_LINE_WIDTH_RANGE
    static float lineWidthMin = 1.0f;
    static float lineWidthMax = 1.0f;
    // The driver cannot draw wide lines (Mesa forward-compat, SDL_GPU), so FFP widens them from LineQuads in the vertex shader
    public static boolean wideLineEmulationEnabled = false;

    public static void glGetClipPlane(int plane, DoubleBuffer equation) {
        rejectExitCapture();
        final int index = plane - GL11.GL_CLIP_PLANE0;
        if (index < 0 || index >= MAX_CLIP_PLANES) return;
        ctx().clipPlaneState.getEyePlane(index, equation);
    }

    static void probeLineWidthRange() {
        final FloatBuffer lwRange = BufferUtils.createFloatBuffer(16);
        RENDER_BACKEND.getFloat(GL12.GL_ALIASED_LINE_WIDTH_RANGE, lwRange);
        lineWidthMin = lwRange.get(0);
        lineWidthMax = lwRange.get(1);
        final float queriedMax = lineWidthMax;
        // Probe whether the driver actually accepts the queried max (Mesa forward-compat rejects > 1.0)
        if (lineWidthMax > 1.0f) {
            while (RENDER_BACKEND.getError() != GL11.GL_NO_ERROR) {}
            RENDER_BACKEND.lineWidth(lineWidthMax);
            if (RENDER_BACKEND.getError() != GL11.GL_NO_ERROR) {
                // Binary search for the actual accepted max between 1.0 and queriedMax
                float lo = 1.0f, hi = queriedMax;
                while (hi - lo > 0.01f) {
                    final float mid = (lo + hi) * 0.5f;
                    while (RENDER_BACKEND.getError() != GL11.GL_NO_ERROR) {}
                    RENDER_BACKEND.lineWidth(mid);
                    if (RENDER_BACKEND.getError() == GL11.GL_NO_ERROR) {
                        lo = mid;
                    } else {
                        hi = mid;
                    }
                }
                lineWidthMax = lo;
            }
            RENDER_BACKEND.lineWidth(1.0f);
            while (RENDER_BACKEND.getError() != GL11.GL_NO_ERROR) {}
        }
        wideLineEmulationEnabled = lineWidthMax <= 1.0f;
        if (wideLineEmulationEnabled) {
            LOGGER.info("GL line width: aliased range [{}, {}], probe at {} rejected, native [{}, {}], line quads widen ({}, {}]", lineWidthMin, queriedMax, queriedMax, lineWidthMin, lineWidthMax, lineWidthMax, queriedMax);
        } else {
            LOGGER.info("GL line width: aliased range [{}, {}], probe at {} accepted, native [{}, {}]", lineWidthMin, queriedMax, queriedMax, lineWidthMin, lineWidthMax);
        }
    }

    static void probePointSizeRange(GLContextState glCtx) {
        final FloatBuffer range = glCtx.queryScratch;
        range.clear();
        float smooth = 0.0f;
        if (!RenderSystem.isGLES()) {
            RENDER_BACKEND.getFloat(GL11.GL_POINT_SIZE_RANGE, range);
            smooth = range.get(1);
        }
        RENDER_BACKEND.getFloat(GL12.GL_ALIASED_POINT_SIZE_RANGE, range);
        maxPointSize = Math.max(smooth, range.get(1));
    }

    public static void enableScissorTest() {
        final RecordMode mode = DisplayListManager.getRecordMode();
        if (mode != RecordMode.NONE) {
            DisplayListManager.recordEnable(GL11.GL_SCISSOR_TEST);
            if (mode == RecordMode.COMPILE) {
                return;
            }
        }
        enableScissorTest(ctx());
    }

    static void enableScissorTest(GLContextState glCtx) {
        unsplitScissorEnables(glCtx);
        glCtx.scissorTest.enable();
    }

    private static void unsplitScissorEnables(GLContextState glCtx) {
        if (!glCtx.scissorEnables.isSplit()) return;
        glCtx.scissorEnables.unsplit();
        glCtx.scissorTest.setUnknownState();
    }

    public static void disableScissorTest() {
        final RecordMode mode = DisplayListManager.getRecordMode();
        if (mode != RecordMode.NONE) {
            DisplayListManager.recordDisable(GL11.GL_SCISSOR_TEST);
            if (mode == RecordMode.COMPILE) {
                return;
            }
        }
        disableScissorTest(ctx());
    }

    static void disableScissorTest(GLContextState glCtx) {
        unsplitScissorEnables(glCtx);
        glCtx.scissorTest.disable();
    }

    public static void glPointParameterf(int pname, float param) {
        pointParameter(pname, param, 0.0f, 0.0f);
    }

    public static void glPointParameteri(int pname, int param) {
        pointParameter(pname, param, 0.0f, 0.0f);
    }

    public static void glPointParameter(int pname, FloatBuffer params) {
        final int pos = params.position();
        final boolean attenuation = pname == GL14.GL_POINT_DISTANCE_ATTENUATION;
        pointParameter(pname, params.get(pos), attenuation ? params.get(pos + 1) : 0.0f, attenuation ? params.get(pos + 2) : 0.0f);
    }

    public static void glPointParameter(int pname, IntBuffer params) {
        final int pos = params.position();
        final boolean attenuation = pname == GL14.GL_POINT_DISTANCE_ATTENUATION;
        pointParameter(pname, params.get(pos), attenuation ? params.get(pos + 1) : 0.0f, attenuation ? params.get(pos + 2) : 0.0f);
    }

    private static void pointParameter(int pname, float v0, float v1, float v2) {
        rejectExitCapture();
        final GLContextState glCtx = ctx();
        final PointStateStack point = glCtx.pointState;
        switch (pname) {
            case GL14.GL_POINT_SIZE_MIN -> {
                if (v0 < 0.0f) {
                    recordError(GL11.GL_INVALID_VALUE);
                } else if (point.getMinSize() != v0) {
                    mod(point).setMinSize(v0);
                    glCtx.generations[GEN_RASTER]++;
                }
            }
            case GL14.GL_POINT_SIZE_MAX -> {
                if (v0 < 0.0f) {
                    recordError(GL11.GL_INVALID_VALUE);
                } else if (point.getMaxSize() != v0) {
                    mod(point).setMaxSize(v0);
                    glCtx.generations[GEN_RASTER]++;
                }
            }
            case GL14.GL_POINT_FADE_THRESHOLD_SIZE -> {
                if (v0 < 0.0f) {
                    recordError(GL11.GL_INVALID_VALUE);
                } else if (point.getFadeThreshold() != v0) {
                    mod(point).setFadeThreshold(v0);
                    glCtx.generations[GEN_RASTER]++;
                    RENDER_BACKEND.pointParameterf(pname, v0);
                }
            }
            case GL14.GL_POINT_DISTANCE_ATTENUATION -> {
                if (point.getAttenuationConstant() == v0 && point.getAttenuationLinear() == v1 && point.getAttenuationQuadratic() == v2) return;
                mod(point);
                point.setAttenuationConstant(v0);
                point.setAttenuationLinear(v1);
                point.setAttenuationQuadratic(v2);
                glCtx.generations[GEN_RASTER]++;
            }
            case GL20.GL_POINT_SPRITE_COORD_ORIGIN -> {
                final int origin = (int) v0;
                if (origin != GL20.GL_LOWER_LEFT && origin != GL20.GL_UPPER_LEFT) {
                    recordError(GL11.GL_INVALID_VALUE);
                } else if (point.getSpriteCoordOrigin() != origin) {
                    mod(point).setSpriteCoordOrigin(origin);
                    glCtx.generations[GEN_RASTER]++;
                    RENDER_BACKEND.pointParameteri(pname, origin);
                }
            }
            default -> recordError(GL11.GL_INVALID_ENUM);
        }
    }

    static void applyPointState(GLContextState glCtx) {
        final PointStateStack point = glCtx.pointState;
        RENDER_BACKEND.pointSize(point.getSize());
        RENDER_BACKEND.pointParameterf(GL14.GL_POINT_FADE_THRESHOLD_SIZE, point.getFadeThreshold());
        RENDER_BACKEND.pointParameteri(GL20.GL_POINT_SPRITE_COORD_ORIGIN, point.getSpriteCoordOrigin());
    }

    static boolean isFace(int face) {
        return face == GL11.GL_FRONT || face == GL11.GL_BACK || face == GL11.GL_FRONT_AND_BACK;
    }

    private static boolean isLegacyHint(int target) {
        return switch (target) {
            case GL11.GL_PERSPECTIVE_CORRECTION_HINT, GL11.GL_POINT_SMOOTH_HINT, GL11.GL_FOG_HINT, GL14.GL_GENERATE_MIPMAP_HINT -> true;
            default -> false;
        };
    }

    static int hintShift(int target) {
        return switch (target) {
            case GL11.GL_PERSPECTIVE_CORRECTION_HINT -> 0;
            case GL11.GL_POINT_SMOOTH_HINT -> 2;
            case GL11.GL_LINE_SMOOTH_HINT -> 4;
            case GL11.GL_POLYGON_SMOOTH_HINT -> 6;
            case GL11.GL_FOG_HINT -> 8;
            case GL13.GL_TEXTURE_COMPRESSION_HINT -> 10;
            case GL14.GL_GENERATE_MIPMAP_HINT -> 12;
            case GL20.GL_FRAGMENT_SHADER_DERIVATIVE_HINT -> 14;
            default -> -1;
        };
    }

    static int hintMode(int packed, int shift) {
        return switch (packed >>> shift & 3) {
            case 1 -> GL11.GL_FASTEST;
            case 2 -> GL11.GL_NICEST;
            default -> GL11.GL_DONT_CARE;
        };
    }

    private static final int[] DRIVER_HINTS = {
        GL11.GL_LINE_SMOOTH_HINT, GL11.GL_POLYGON_SMOOTH_HINT, GL13.GL_TEXTURE_COMPRESSION_HINT, GL20.GL_FRAGMENT_SHADER_DERIVATIVE_HINT
    };

    static void applyHintState(GLContextState glCtx) {
        final int packed = glCtx.hintState.getValue();
        for (final int target : DRIVER_HINTS) {
            RENDER_BACKEND.hint(target, hintMode(packed, hintShift(target)));
        }
    }

    public static void enableCull() {
        final RecordMode mode = DisplayListManager.getRecordMode();
        if (mode != RecordMode.NONE) {
            DisplayListManager.recordEnable(GL11.GL_CULL_FACE);
            if (mode == RecordMode.COMPILE) {
                return;
            }
        }
        enableCull(ctx());
    }

    static void enableCull(GLContextState glCtx) {
        glCtx.cullState.enable();
    }

    public static void disableCull() {
        final RecordMode mode = DisplayListManager.getRecordMode();
        if (mode != RecordMode.NONE) {
            DisplayListManager.recordDisable(GL11.GL_CULL_FACE);
            if (mode == RecordMode.COMPILE) {
                return;
            }
        }
        disableCull(ctx());
    }

    static void disableCull(GLContextState glCtx) {
        glCtx.cullState.disable();
    }

    public static void glShadeModel(int mode) {
        final GLContextState glCtx = ctx();
        glCtx.exitCapture.write(ExitStateCapture.SHADE_MODEL);
        final RecordMode recordMode = DisplayListManager.getRecordMode();
        if (recordMode != RecordMode.NONE) {
            DisplayListManager.recordShadeModel(mode);
            if (recordMode == RecordMode.COMPILE) {
                return;
            }
        }
        final boolean caching = isCachingEnabled();
        final int oldValue = glCtx.shadeModelState.getValue();
        final boolean needsUpdate = !caching || oldValue != mode;

        if (needsUpdate) {
            mod(glCtx.shadeModelState).setValue(mode);
        }
    }

    public static void glViewport(int x, int y, int width, int height) {
        final RecordMode mode = DisplayListManager.getRecordMode();
        if (mode != RecordMode.NONE) {
            DisplayListManager.recordViewport(x, y, width, height);
            if (mode == RecordMode.COMPILE) {
                return;
            }
        }
        if (width < 0 || height < 0) {
            recordError(GL11.GL_INVALID_VALUE);
            return;
        }
        beforeUncapturedStateChange();
        RENDER_BACKEND.viewport(x, y, width, height);
        // Only update cached state when caching is enabled
        if (isCachingEnabled()) storeViewport(ctx(), x, y, width, height);
    }

    static void storeViewport(GLContextState glCtx, int x, int y, int width, int height) {
        final ViewportState viewport = glCtx.viewportState;
        if (viewport.x != x || viewport.y != y || viewport.width != width || viewport.height != height
            || !viewportFloatsIntegral(glCtx) || glCtx.viewportRects.isSplit()) glCtx.generations[GEN_VIEWPORT]++;
        mod(glCtx.viewportState).setViewPort(x, y, width, height);
        storeViewportFloats(glCtx, x, y, width, height);
        glCtx.viewportRects.unsplit();
    }

    private static void storeViewportFloats(GLContextState glCtx, float x, float y, float width, float height) {
        final ArrayStateStack floats = glCtx.viewportFloats;
        if (floats.getFloat(0) == x && floats.getFloat(1) == y && floats.getFloat(2) == width && floats.getFloat(3) == height) return;
        mod(floats).setFloat(0, x);
        floats.setFloat(1, y);
        floats.setFloat(2, width);
        floats.setFloat(3, height);
    }

    static float viewportValue(GLContextState glCtx, int index, int field) {
        if (index != 0 && glCtx.viewportRects.isSplit()) return glCtx.viewportRects.getFloat(index * 4 + field);
        return glCtx.viewportFloats.getFloat(field);
    }

    static boolean viewportFloatsIntegral(GLContextState glCtx) {
        final ViewportState viewport = glCtx.viewportState;
        final ArrayStateStack floats = glCtx.viewportFloats;
        return floats.getFloat(0) == viewport.x && floats.getFloat(1) == viewport.y && floats.getFloat(2) == viewport.width && floats.getFloat(3) == viewport.height;
    }

    static int scissorValue(GLContextState glCtx, int index, int field) {
        if (index != 0 && glCtx.scissorRects.isSplit()) return glCtx.scissorRects.getInt(index * 4 + field);
        final ScissorState scissor = glCtx.scissorState;
        return switch (field) {
            case 0 -> scissor.x;
            case 1 -> scissor.y;
            case 2 -> scissor.width;
            default -> scissor.height;
        };
    }

    private static boolean inViewportRange(int first, int count) {
        return first >= 0 && count >= 0 && count <= MAX_VIEWPORTS - first;
    }

    static boolean validViewportRange(int first, int count) {
        if (inViewportRange(first, count)) return true;
        recordError(GL11.GL_INVALID_VALUE);
        return false;
    }

    static boolean recordsViewportRange(int first, int count) {
        if (inViewportRange(first, count)) return true;
        DisplayListManager.recordCompileError(GL11.GL_INVALID_VALUE);
        return false;
    }

    private static boolean hasNegativeSize(FloatBuffer v, int count) {
        final int pos = v.position();
        for (int i = 0; i < count; i++) {
            if (v.get(pos + i * 4 + 2) < 0.0f || v.get(pos + i * 4 + 3) < 0.0f) return true;
        }
        return false;
    }

    private static boolean hasNegativeSize(float[] v, int count) {
        for (int i = 0; i < count; i++) {
            if (v[i * 4 + 2] < 0.0f || v[i * 4 + 3] < 0.0f) return true;
        }
        return false;
    }

    private static boolean hasNegativeSize(IntBuffer v, int count) {
        final int pos = v.position();
        for (int i = 0; i < count; i++) {
            if (v.get(pos + i * 4 + 2) < 0 || v.get(pos + i * 4 + 3) < 0) return true;
        }
        return false;
    }

    private static boolean hasNegativeSize(int[] v, int count) {
        for (int i = 0; i < count; i++) {
            if (v[i * 4 + 2] < 0 || v[i * 4 + 3] < 0) return true;
        }
        return false;
    }

    private static boolean recordsNonNegativeSizes(boolean negative) {
        if (!negative) return true;
        DisplayListManager.recordCompileError(GL11.GL_INVALID_VALUE);
        return false;
    }

    private static boolean viewportMatches(GLContextState glCtx, int index, float x, float y, float width, float height) {
        return viewportValue(glCtx, index, 0) == x && viewportValue(glCtx, index, 1) == y && viewportValue(glCtx, index, 2) == width && viewportValue(glCtx, index, 3) == height;
    }

    private static void storeViewport(GLContextState glCtx, int index, float x, float y, float width, float height) {
        final ArrayStateStack rects = glCtx.viewportRects;
        if (rects.prepareWrite(index)) {
            final ArrayStateStack floats = glCtx.viewportFloats;
            for (int field = 0; field < 4; field++) rects.setFloat(field, floats.getFloat(field));
            rects.splitFromFirst(4);
        }
        if (index == 0) {
            mod(glCtx.viewportState).setViewPort(LegacyQueries.lround(x), LegacyQueries.lround(y), LegacyQueries.lround(width), LegacyQueries.lround(height));
            storeViewportFloats(glCtx, x, y, width, height);
        } else {
            rects.setFloat(index * 4, x);
            rects.setFloat(index * 4 + 1, y);
            rects.setFloat(index * 4 + 2, width);
            rects.setFloat(index * 4 + 3, height);
        }
    }

    private static void viewportIndexed(GLContextState glCtx, int index, float x, float y, float width, float height) {
        if (isCachingEnabled()) {
            if (viewportMatches(glCtx, index, x, y, width, height)) return;
            storeViewport(glCtx, index, x, y, width, height);
        }
        RENDER_BACKEND.viewportIndexed(index, x, y, width, height);
    }

    public static void glViewportIndexedf(int index, float x, float y, float width, float height) {
        final RecordMode recordMode = DisplayListManager.getRecordMode();
        if (recordMode != RecordMode.NONE) {
            DisplayListManager.recordViewportIndexed(index, x, y, width, height);
            if (recordMode == RecordMode.COMPILE) return;
        }
        if (!validViewportRange(index, 1)) return;
        if (width < 0.0f || height < 0.0f) {
            recordError(GL11.GL_INVALID_VALUE);
            return;
        }
        final GLContextState glCtx = ctx();
        if (isCachingEnabled() && viewportMatches(glCtx, index, x, y, width, height)) return;
        beforeUncapturedStateChange();
        viewportIndexed(glCtx, index, x, y, width, height);
    }

    public static void glViewportIndexedfv(int index, FloatBuffer v) {
        final int pos = v.position();
        glViewportIndexedf(index, v.get(pos), v.get(pos + 1), v.get(pos + 2), v.get(pos + 3));
    }

    public static void glViewportIndexedfv(int index, float[] v) {
        glViewportIndexedf(index, v[0], v[1], v[2], v[3]);
    }

    public static void glViewportIndexed(int index, FloatBuffer v) {
        glViewportIndexedfv(index, v);
    }

    public static void glViewportArrayv(int first, FloatBuffer v) {
        if (DisplayListManager.isRecording()) {
            final int pos = v.position();
            if (!recordsViewportRange(first, v.remaining() / 4) || !recordsNonNegativeSizes(hasNegativeSize(v, v.remaining() / 4))) return;
            for (int i = 0, count = v.remaining() / 4; i < count; i++) glViewportIndexedf(first + i, v.get(pos + i * 4), v.get(pos + i * 4 + 1), v.get(pos + i * 4 + 2), v.get(pos + i * 4 + 3));
            return;
        }
        final int count = v.remaining() / 4;
        if (!validViewportRange(first, count)) return;
        if (hasNegativeSize(v, count)) {
            recordError(GL11.GL_INVALID_VALUE);
            return;
        }
        final int pos = v.position();
        final GLContextState glCtx = ctx();
        boolean changed = !isCachingEnabled();
        for (int i = 0; i < count; i++) {
            final int at = pos + i * 4;
            changed |= !viewportMatches(glCtx, first + i, v.get(at), v.get(at + 1), v.get(at + 2), v.get(at + 3));
        }
        if (!changed) return;
        beforeUncapturedStateChange();
        for (int i = 0; i < count; i++) {
            final int at = pos + i * 4;
            viewportIndexed(glCtx, first + i, v.get(at), v.get(at + 1), v.get(at + 2), v.get(at + 3));
        }
    }

    public static void glViewportArrayv(int first, float[] v) {
        if (DisplayListManager.isRecording()) {
            if (!recordsViewportRange(first, v.length / 4) || !recordsNonNegativeSizes(hasNegativeSize(v, v.length / 4))) return;
            for (int i = 0, count = v.length / 4; i < count; i++) glViewportIndexedf(first + i, v[i * 4], v[i * 4 + 1], v[i * 4 + 2], v[i * 4 + 3]);
            return;
        }
        if (!validViewportRange(first, v.length / 4)) return;
        final FloatBuffer scratch = ctx().viewportScratch;
        scratch.clear();
        scratch.put(v, 0, v.length / 4 * 4).flip();
        glViewportArrayv(first, scratch);
    }

    public static void glViewportArray(int first, FloatBuffer v) {
        glViewportArrayv(first, v);
    }

    private static boolean scissorMatches(GLContextState glCtx, int index, int x, int y, int width, int height) {
        return scissorValue(glCtx, index, 0) == x && scissorValue(glCtx, index, 1) == y && scissorValue(glCtx, index, 2) == width && scissorValue(glCtx, index, 3) == height;
    }

    private static void storeScissor(GLContextState glCtx, int index, int x, int y, int width, int height) {
        final ArrayStateStack rects = glCtx.scissorRects;
        if (rects.prepareWrite(index)) {
            final ScissorState scissor = glCtx.scissorState;
            rects.setInt(0, scissor.x);
            rects.setInt(1, scissor.y);
            rects.setInt(2, scissor.width);
            rects.setInt(3, scissor.height);
            rects.splitFromFirst(4);
        }
        if (index == 0) {
            mod(glCtx.scissorState).setScissor(x, y, width, height);
        } else {
            rects.setInt(index * 4, x);
            rects.setInt(index * 4 + 1, y);
            rects.setInt(index * 4 + 2, width);
            rects.setInt(index * 4 + 3, height);
        }
    }

    private static void scissorIndexed(GLContextState glCtx, int index, int x, int y, int width, int height) {
        if (isCachingEnabled()) {
            if (scissorMatches(glCtx, index, x, y, width, height)) return;
            storeScissor(glCtx, index, x, y, width, height);
        }
        RENDER_BACKEND.scissorIndexed(index, x, y, width, height);
    }

    public static void glScissorIndexed(int index, int left, int bottom, int width, int height) {
        final RecordMode recordMode = DisplayListManager.getRecordMode();
        if (recordMode != RecordMode.NONE) {
            DisplayListManager.recordScissorIndexed(index, left, bottom, width, height);
            if (recordMode == RecordMode.COMPILE) return;
        }
        if (!validViewportRange(index, 1)) return;
        if (width < 0 || height < 0) {
            recordError(GL11.GL_INVALID_VALUE);
            return;
        }
        final GLContextState glCtx = ctx();
        if (isCachingEnabled() && scissorMatches(glCtx, index, left, bottom, width, height)) return;
        beforeUncapturedStateChange();
        scissorIndexed(glCtx, index, left, bottom, width, height);
    }

    public static void glScissorIndexed(int index, IntBuffer v) {
        final int pos = v.position();
        glScissorIndexed(index, v.get(pos), v.get(pos + 1), v.get(pos + 2), v.get(pos + 3));
    }

    public static void glScissorIndexedv(int index, IntBuffer v) {
        glScissorIndexed(index, v);
    }

    public static void glScissorIndexedv(int index, int[] v) {
        glScissorIndexed(index, v[0], v[1], v[2], v[3]);
    }

    public static void glScissorArrayv(int first, IntBuffer v) {
        if (DisplayListManager.isRecording()) {
            final int pos = v.position();
            if (!recordsViewportRange(first, v.remaining() / 4) || !recordsNonNegativeSizes(hasNegativeSize(v, v.remaining() / 4))) return;
            for (int i = 0, count = v.remaining() / 4; i < count; i++) glScissorIndexed(first + i, v.get(pos + i * 4), v.get(pos + i * 4 + 1), v.get(pos + i * 4 + 2), v.get(pos + i * 4 + 3));
            return;
        }
        final int count = v.remaining() / 4;
        if (!validViewportRange(first, count)) return;
        if (hasNegativeSize(v, count)) {
            recordError(GL11.GL_INVALID_VALUE);
            return;
        }
        final int pos = v.position();
        final GLContextState glCtx = ctx();
        boolean changed = !isCachingEnabled();
        for (int i = 0; i < count; i++) {
            final int at = pos + i * 4;
            changed |= !scissorMatches(glCtx, first + i, v.get(at), v.get(at + 1), v.get(at + 2), v.get(at + 3));
        }
        if (!changed) return;
        beforeUncapturedStateChange();
        for (int i = 0; i < count; i++) {
            final int at = pos + i * 4;
            scissorIndexed(glCtx, first + i, v.get(at), v.get(at + 1), v.get(at + 2), v.get(at + 3));
        }
    }

    public static void glScissorArrayv(int first, int[] v) {
        if (DisplayListManager.isRecording()) {
            if (!recordsViewportRange(first, v.length / 4) || !recordsNonNegativeSizes(hasNegativeSize(v, v.length / 4))) return;
            for (int i = 0, count = v.length / 4; i < count; i++) glScissorIndexed(first + i, v[i * 4], v[i * 4 + 1], v[i * 4 + 2], v[i * 4 + 3]);
            return;
        }
        if (!validViewportRange(first, v.length / 4)) return;
        final IntBuffer scratch = ctx().scissorScratch;
        scratch.clear();
        scratch.put(v, 0, v.length / 4 * 4).flip();
        glScissorArrayv(first, scratch);
    }

    public static void glScissorArray(int first, IntBuffer v) {
        glScissorArrayv(first, v);
    }

    public static void glClipControl(int origin, int depth) {
        rejectExitCapture();
        final RecordMode recordMode = DisplayListManager.getRecordMode();
        if (recordMode != RecordMode.NONE) {
            DisplayListManager.recordClipControl(origin, depth);
            if (recordMode == RecordMode.COMPILE) return;
        }
        if ((origin != GL20.GL_LOWER_LEFT && origin != GL20.GL_UPPER_LEFT) || (depth != GL45.GL_NEGATIVE_ONE_TO_ONE && depth != GL45.GL_ZERO_TO_ONE)) {
            recordError(GL11.GL_INVALID_ENUM);
            return;
        }
        final boolean caching = isCachingEnabled();
        final GLContextState glCtx = ctx();
        final ArrayStateStack clip = glCtx.clipControl;
        if (caching && clip.getInt(0) == origin && clip.getInt(1) == depth) return;
        beforeUncapturedStateChange();
        RENDER_BACKEND.clipControl(origin, depth);
        if (caching) {
            mod(clip).setInt(0, origin);
            clip.setInt(1, depth);
            glCtx.generations[GEN_RASTER]++;
        }
    }

    public static void glSampleMaski(int maskNumber, int mask) {
        rejectExitCapture();
        if (maskNumber != 0) {
            recordError(GL11.GL_INVALID_VALUE);
            return;
        }
        final boolean caching = isCachingEnabled();
        final GLContextState glCtx = ctx();
        if (caching && glCtx.sampleMaskValue == mask) return;
        beforeUncapturedStateChange();
        RENDER_BACKEND.sampleMaski(maskNumber, mask);
        if (caching) {
            glCtx.sampleMaskValue = mask;
            glCtx.generations[GEN_RASTER]++;
        }
    }

    public static void glMinSampleShading(float value) {
        rejectExitCapture();
        final float clamped = Math.clamp(value, 0.0f, 1.0f);
        final boolean caching = isCachingEnabled();
        final GLContextState glCtx = ctx();
        if (caching && Float.compare(glCtx.minSampleShadingValue, clamped) == 0) return;
        beforeUncapturedStateChange();
        RENDER_BACKEND.minSampleShading(clamped);
        if (caching) {
            glCtx.minSampleShadingValue = clamped;
            glCtx.generations[GEN_RASTER]++;
        }
    }

    public static void glLineWidth(float width) {
        rejectExitCapture();
        final GLContextState glCtx = ctx();
        final RecordMode mode = DisplayListManager.getRecordMode();
        if (mode != RecordMode.NONE) {
            DisplayListManager.recordLineWidth(width);
            if (mode == RecordMode.COMPILE) {
                return;
            }
        }
        final boolean caching = isCachingEnabled();
        if (!caching || glCtx.lineState.getWidth() != width) {
            if (width <= 0.0f) {
                recordError(GL11.GL_INVALID_VALUE);
                return;
            }
            mod(glCtx.lineState).setWidth(width);
            glCtx.generations[GEN_RASTER]++;
            RENDER_BACKEND.lineWidth(Math.clamp(width, lineWidthMin, lineWidthMax));
        }
    }

    public static void glCullFace(int mode) {
        final GLContextState glCtx = ctx();
        glCtx.exitCapture.write(ExitStateCapture.CULL_FACE);
        final RecordMode recordMode = DisplayListManager.getRecordMode();
        if (recordMode != RecordMode.NONE) {
            DisplayListManager.recordCullFace(mode);
            if (recordMode == RecordMode.COMPILE) {
                return;
            }
        }
        final boolean caching = isCachingEnabled();
        if (!caching || glCtx.polygonState.getCullFaceMode() != mode) {
            if (!isFace(mode)) {
                recordError(GL11.GL_INVALID_ENUM);
                return;
            }
            mod(glCtx.polygonState).setCullFaceMode(mode);
            glCtx.generations[GEN_RASTER]++;
            RENDER_BACKEND.cullFace(mode);
        }
    }

    public static void glFrontFace(int mode) {
        final GLContextState glCtx = ctx();
        glCtx.exitCapture.write(ExitStateCapture.FRONT_FACE);
        final RecordMode recordMode = DisplayListManager.getRecordMode();
        if (recordMode != RecordMode.NONE) {
            DisplayListManager.recordFrontFace(mode);
            if (recordMode == RecordMode.COMPILE) {
                return;
            }
        }
        final boolean caching = isCachingEnabled();
        if (!caching || glCtx.polygonState.getFrontFace() != mode) {
            if (mode != GL11.GL_CW && mode != GL11.GL_CCW) {
                recordError(GL11.GL_INVALID_ENUM);
                return;
            }
            mod(glCtx.polygonState).setFrontFace(mode);
            glCtx.generations[GEN_RASTER]++;
            RENDER_BACKEND.frontFace(mode);
        }
    }

    public static void glHint(int target, int hint) {
        rejectExitCapture();
        final RecordMode mode = DisplayListManager.getRecordMode();
        if (mode != RecordMode.NONE) {
            DisplayListManager.recordHint(target, hint);
            if (mode == RecordMode.COMPILE) {
                return;
            }
        }
        final int shift = hintShift(target);
        if (shift < 0 || (hint != GL11.GL_NICEST && hint != GL11.GL_FASTEST && hint != GL11.GL_DONT_CARE)) {
            recordError(GL11.GL_INVALID_ENUM);
            return;
        }
        final IntegerStateStack hints = ctx().hintState;
        final int code = hint == GL11.GL_FASTEST ? 1 : hint == GL11.GL_NICEST ? 2 : 0;
        final int packed = hints.getValue() & ~(3 << shift) | code << shift;
        if (packed != hints.getValue()) mod(hints).setValue(packed);
        if (!isLegacyHint(target)) {
            RENDER_BACKEND.hint(target, hint);
        }
    }

    public static void glLineStipple(int factor, short pattern) {
        rejectExitCapture();
        final GLContextState glCtx = ctx();
        final RecordMode mode = DisplayListManager.getRecordMode();
        if (mode != RecordMode.NONE) {
            DisplayListManager.recordLineStipple(factor, pattern);
            if (mode == RecordMode.COMPILE) {
                return;
            }
        }
        mod(glCtx.lineState);
        glCtx.lineState.setStippleFactor(factor);
        glCtx.lineState.setStipplePattern(pattern);
    }

    public static void glPointSize(float size) {
        rejectExitCapture();
        final GLContextState glCtx = ctx();
        final RecordMode mode = DisplayListManager.getRecordMode();
        if (mode != RecordMode.NONE) {
            DisplayListManager.recordPointSize(size);
            if (mode == RecordMode.COMPILE) {
                return;
            }
        }
        final boolean caching = isCachingEnabled();
        if (!caching || glCtx.pointState.getSize() != size) {
            if (size <= 0.0f) {
                recordError(GL11.GL_INVALID_VALUE);
                return;
            }
            mod(glCtx.pointState).setSize(size);
            glCtx.generations[GEN_RASTER]++;
            RENDER_BACKEND.pointSize(size);
        }
    }

    public static void glPolygonMode(int face, int polygonMode) {
        rejectExitCapture();
        final GLContextState glCtx = ctx();
        final RecordMode mode = DisplayListManager.getRecordMode();
        if (mode != RecordMode.NONE) {
            DisplayListManager.recordPolygonMode(face, polygonMode);
            if (mode == RecordMode.COMPILE) {
                return;
            }
        }
        if (!isFace(face)) {
            recordError(GL11.GL_INVALID_ENUM);
            return;
        }
        // Track front/back separately in cache (Mesa compat semantics), but always issue GL_FRONT_AND_BACK to the driver (core profile constraint).
        final boolean caching = isCachingEnabled();
        final boolean front = face != GL11.GL_BACK;
        final boolean back = face != GL11.GL_FRONT;
        final boolean needsUpdate = !caching
            || (front && glCtx.polygonState.getFrontMode() != polygonMode)
            || (back && glCtx.polygonState.getBackMode() != polygonMode);
        if (!needsUpdate) return;
        if (polygonMode != GL11.GL_POINT && polygonMode != GL11.GL_LINE && polygonMode != GL11.GL_FILL) {
            recordError(GL11.GL_INVALID_ENUM);
            return;
        }
        beforeUncapturedStateChange();
        if (caching) {
            mod(glCtx.polygonState);
            if (front) glCtx.polygonState.setFrontMode(polygonMode);
            if (back) glCtx.polygonState.setBackMode(polygonMode);
            glCtx.generations[GEN_RASTER]++;
        }
        RENDER_BACKEND.polygonMode(GL11.GL_FRONT_AND_BACK, polygonMode);
    }

    public static void glPolygonOffset(float factor, float units) {
        final GLContextState glCtx = ctx();
        glCtx.exitCapture.write(ExitStateCapture.OFFSET_VALUES);
        final RecordMode mode = DisplayListManager.getRecordMode();
        if (mode != RecordMode.NONE) {
            DisplayListManager.recordPolygonOffset(factor, units);
            if (mode == RecordMode.COMPILE) {
                return;
            }
        }
        final boolean caching = isCachingEnabled();

        if (!caching || glCtx.polygonState.getOffsetFactor() != factor || glCtx.polygonState.getOffsetUnits() != units || glCtx.polygonState.getOffsetClamp() != 0.0f) {
            mod(glCtx.polygonState);
            glCtx.polygonState.setOffsetFactor(factor);
            glCtx.polygonState.setOffsetUnits(units);
            glCtx.polygonState.setOffsetClamp(0.0f);
            glCtx.generations[GEN_RASTER]++;
            RENDER_BACKEND.polygonOffset(factor, units);
        }
    }

    public static void glPolygonOffsetClamp(float factor, float units, float clamp) {
        if (clamp == 0.0f) {
            glPolygonOffset(factor, units);
            return;
        }
        if (DisplayListManager.isRecording()) {
            throw DisplayListManager.unsupportedInList("glPolygonOffsetClamp");
        }
        final GLContextState glCtx = ctx();
        glCtx.exitCapture.write(ExitStateCapture.OFFSET_VALUES);
        final boolean caching = isCachingEnabled();
        if (!caching || glCtx.polygonState.getOffsetFactor() != factor || glCtx.polygonState.getOffsetUnits() != units || glCtx.polygonState.getOffsetClamp() != clamp) {
            mod(glCtx.polygonState);
            glCtx.polygonState.setOffsetFactor(factor);
            glCtx.polygonState.setOffsetUnits(units);
            glCtx.polygonState.setOffsetClamp(clamp);
            glCtx.generations[GEN_RASTER]++;
            RENDER_BACKEND.polygonOffsetClamp(factor, units, clamp);
        }
    }

    public static void glScissor(int x, int y, int width, int height) {
        final RecordMode mode = DisplayListManager.getRecordMode();
        if (mode != RecordMode.NONE) {
            DisplayListManager.recordScissor(x, y, width, height);
            if (mode == RecordMode.COMPILE) {
                return;
            }
        }
        if (width < 0 || height < 0) {
            recordError(GL11.GL_INVALID_VALUE);
            return;
        }
        beforeUncapturedStateChange();
        RENDER_BACKEND.scissor(x, y, width, height);
        if (isCachingEnabled()) {
            final GLContextState glCtx = ctx();
            final ScissorState scissor = glCtx.scissorState;
            if (scissor.x != x || scissor.y != y || scissor.width != width || scissor.height != height || glCtx.scissorRects.isSplit()) glCtx.generations[GEN_VIEWPORT]++;
            mod(glCtx.scissorState).setScissor(x, y, width, height);
            glCtx.scissorRects.unsplit();
        }
    }

    public static void glClipPlane(int plane, DoubleBuffer equation) {
        rejectExitCapture();
        final GLContextState glCtx = ctx();
        if (DisplayListManager.isRecording()) {
            final int pos = equation.position();
            DisplayListManager.recordClipPlane(plane, equation.get(pos), equation.get(pos + 1), equation.get(pos + 2), equation.get(pos + 3));
            return;
        }
        final int index = plane - GL11.GL_CLIP_PLANE0;
        if (index < 0 || index >= MAX_CLIP_PLANES) {
            recordError(GL11.GL_INVALID_ENUM);
            return;
        }
        final int pos = equation.position();
        beforeUncapturedStateChange();
        glCtx.clipPlaneState.setPlane(index, equation.get(pos), equation.get(pos + 1), equation.get(pos + 2), equation.get(pos + 3), glCtx.modelViewMatrix);
        glCtx.clipPlaneGeneration++;
    }

    /** Returns true if any GL_CLIP_PLANE0..7 is currently enabled. */
    public static boolean anyClipPlaneEnabled() {
        return anyClipPlaneEnabled(ctx());
    }

    public static boolean anyClipPlaneEnabled(GLContextState glCtx) {
        return glCtx.clipPlaneEnabledMask != 0;
    }

    public static boolean clipEmulationActive() {
        return RenderSystem.isClipDistanceEmulated() && anyClipPlaneEnabled();
    }

    public static boolean clipEmulationActive(GLContextState glCtx) {
        return RenderSystem.isClipDistanceEmulated() && anyClipPlaneEnabled(glCtx);
    }

    public static void glSampleCoverage(float value, boolean invert) {
        if (DisplayListManager.isRecording()) {
            throw DisplayListManager.unsupportedInList("glSampleCoverage");
        }
        final float clamped = Math.clamp(value, 0.0f, 1.0f);
        if (isCachingEnabled()) {
            final GLContextState glCtx = ctx();
            final ArrayStateStack coverage = glCtx.sampleCoverage;
            if (Float.compare(coverage.getFloat(0), clamped) == 0 && (coverage.getInt(1) != 0) == invert) return;
            mod(coverage).setFloat(0, clamped);
            coverage.setInt(1, invert ? 1 : 0);
            glCtx.generations[GEN_RASTER]++;
        }
        beforeUncapturedStateChange();
        RENDER_BACKEND.sampleCoverage(clamped, invert);
    }

    public static void glPolygonStipple(ByteBuffer pattern) {
        guardUnsupportedFFP("glPolygonStipple", "glPolygonStipple is not available in GL 3.3 core profile.");
    }

    public static IntegerStateStack getShadeModelState() {
        return ctx().shadeModelState;
    }

    public static BooleanStateStack getScissorTest() {
        return ctx().scissorTest;
    }

    public static BooleanStateStack getCullState() {
        return ctx().cullState;
    }

    public static BooleanStateStack getDitherState() {
        return ctx().ditherState;
    }

    public static BooleanStateStack getLineSmoothState() {
        return ctx().lineSmoothState;
    }

    public static BooleanStateStack getLineStippleState() {
        return ctx().lineStippleState;
    }

    public static BooleanStateStack getPointSmoothState() {
        return ctx().pointSmoothState;
    }

    public static BooleanStateStack getPolygonSmoothState() {
        return ctx().polygonSmoothState;
    }

    public static BooleanStateStack getPolygonStippleState() {
        return ctx().polygonStippleState;
    }

    public static BooleanStateStack getMultisampleState() {
        return ctx().multisampleState;
    }

    public static BooleanStateStack getSampleAlphaToCoverageState() {
        return ctx().sampleAlphaToCoverageState;
    }

    public static BooleanStateStack getSampleAlphaToOneState() {
        return ctx().sampleAlphaToOneState;
    }

    public static BooleanStateStack getSampleCoverageState() {
        return ctx().sampleCoverageState;
    }

    public static BooleanStateStack getPolygonOffsetPointState() {
        return ctx().polygonOffsetPointState;
    }

    public static BooleanStateStack getPolygonOffsetLineState() {
        return ctx().polygonOffsetLineState;
    }

    public static BooleanStateStack getPolygonOffsetFillState() {
        return ctx().polygonOffsetFillState;
    }

    public static LineStateStack getLineState() {
        return ctx().lineState;
    }

    public static PointStateStack getPointState() {
        return ctx().pointState;
    }

    public static IntegerStateStack getHintState() {
        return ctx().hintState;
    }

    public static BooleanStateStack getPointSpriteState() {
        return ctx().pointSpriteState;
    }

    public static BooleanStateStack getEdgeFlagState() {
        return ctx().edgeFlagState;
    }

    public static PolygonStateStack getPolygonState() {
        return ctx().polygonState;
    }

    public static BooleanStateStack getAutoNormalState() {
        return ctx().autoNormalState;
    }

    public static BooleanStateStack getMap1Color4State() {
        return ctx().map1Color4State;
    }

    public static BooleanStateStack getMap1IndexState() {
        return ctx().map1IndexState;
    }

    public static BooleanStateStack getMap1NormalState() {
        return ctx().map1NormalState;
    }

    public static BooleanStateStack getMap1TextureCoord1State() {
        return ctx().map1TextureCoord1State;
    }

    public static BooleanStateStack getMap1TextureCoord2State() {
        return ctx().map1TextureCoord2State;
    }

    public static BooleanStateStack getMap1TextureCoord3State() {
        return ctx().map1TextureCoord3State;
    }

    public static BooleanStateStack getMap1TextureCoord4State() {
        return ctx().map1TextureCoord4State;
    }

    public static BooleanStateStack getMap1Vertex3State() {
        return ctx().map1Vertex3State;
    }

    public static BooleanStateStack getMap1Vertex4State() {
        return ctx().map1Vertex4State;
    }

    public static BooleanStateStack getMap2Color4State() {
        return ctx().map2Color4State;
    }

    public static BooleanStateStack getMap2IndexState() {
        return ctx().map2IndexState;
    }

    public static BooleanStateStack getMap2NormalState() {
        return ctx().map2NormalState;
    }

    public static BooleanStateStack getMap2TextureCoord1State() {
        return ctx().map2TextureCoord1State;
    }

    public static BooleanStateStack getMap2TextureCoord2State() {
        return ctx().map2TextureCoord2State;
    }

    public static BooleanStateStack getMap2TextureCoord3State() {
        return ctx().map2TextureCoord3State;
    }

    public static BooleanStateStack getMap2TextureCoord4State() {
        return ctx().map2TextureCoord4State;
    }

    public static BooleanStateStack getMap2Vertex3State() {
        return ctx().map2Vertex3State;
    }

    public static BooleanStateStack getMap2Vertex4State() {
        return ctx().map2Vertex4State;
    }

    public static BooleanStateStack[] getClipPlaneStates() {
        return ctx().clipPlaneStates;
    }

    public static ClipPlaneState getClipPlaneState() {
        return ctx().clipPlaneState;
    }

    public static ViewPortStateStack getViewportState() {
        return ctx().viewportState;
    }

    public static ScissorStateStack getScissorState() {
        return ctx().scissorState;
    }
}
