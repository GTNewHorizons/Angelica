package com.gtnewhorizons.angelica.glsm;

import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL12;
import org.lwjgl.opengl.GL13;
import org.lwjgl.opengl.GL14;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL21;
import org.lwjgl.opengl.GL30;
import org.lwjgl.opengl.GL31;
import org.lwjgl.opengl.GL32;
import org.lwjgl.opengl.GL33;
import org.lwjgl.opengl.GL40;
import org.lwjgl.opengl.GL42;
import org.lwjgl.opengl.GL43;
import org.lwjgl.opengl.GL44;
import org.lwjgl.opengl.GL45;

import java.nio.ByteBuffer;
import java.nio.FloatBuffer;
import java.nio.IntBuffer;

final class LegacyQueries {

    static final int BOOL = 1;
    static final int INT = 2;
    static final int FLOAT = 3;
    static final int FLOATN = 4;
    static final int INT64 = 5;

    private static final int COUNT_SHIFT = 3;

    private LegacyQueries() {}

    static int desc(int pname) {
        return switch (pname) {
            case GL11.GL_ALPHA_TEST, GL11.GL_AUTO_NORMAL, GL11.GL_COLOR_MATERIAL, GL14.GL_COLOR_SUM, GL11.GL_FOG,
                 GL11.GL_INDEX_LOGIC_OP, GL11.GL_LIGHTING, GL11.GL_LIGHT0, GL11.GL_LIGHT1, GL11.GL_LIGHT2, GL11.GL_LIGHT3,
                 GL11.GL_LIGHT4, GL11.GL_LIGHT5, GL11.GL_LIGHT6, GL11.GL_LIGHT7, GL11.GL_LINE_STIPPLE, GL11.GL_MAP1_COLOR_4,
                 GL11.GL_MAP1_INDEX, GL11.GL_MAP1_NORMAL, GL11.GL_MAP1_TEXTURE_COORD_1, GL11.GL_MAP1_TEXTURE_COORD_2,
                 GL11.GL_MAP1_TEXTURE_COORD_3, GL11.GL_MAP1_TEXTURE_COORD_4, GL11.GL_MAP1_VERTEX_3, GL11.GL_MAP1_VERTEX_4,
                 GL11.GL_MAP2_COLOR_4, GL11.GL_MAP2_INDEX, GL11.GL_MAP2_NORMAL, GL11.GL_MAP2_TEXTURE_COORD_1,
                 GL11.GL_MAP2_TEXTURE_COORD_2, GL11.GL_MAP2_TEXTURE_COORD_3, GL11.GL_MAP2_TEXTURE_COORD_4,
                 GL11.GL_MAP2_VERTEX_3, GL11.GL_MAP2_VERTEX_4, GL11.GL_NORMALIZE, GL11.GL_POINT_SMOOTH,
                 GL11.GL_POLYGON_STIPPLE, GL12.GL_RESCALE_NORMAL, GL11.GL_TEXTURE_1D, GL12.GL_TEXTURE_3D,
                 GL13.GL_TEXTURE_CUBE_MAP, GL11.GL_TEXTURE_GEN_S, GL11.GL_TEXTURE_GEN_T, GL11.GL_TEXTURE_GEN_R,
                 GL11.GL_TEXTURE_GEN_Q, GL11.GL_LIGHT_MODEL_LOCAL_VIEWER, GL11.GL_LIGHT_MODEL_TWO_SIDE,
                 GL11.GL_VERTEX_ARRAY, GL11.GL_NORMAL_ARRAY, GL11.GL_COLOR_ARRAY, GL11.GL_TEXTURE_COORD_ARRAY,
                 GL11.GL_INDEX_ARRAY, GL11.GL_EDGE_FLAG_ARRAY, GL14.GL_SECONDARY_COLOR_ARRAY, GL14.GL_FOG_COORDINATE_ARRAY,
                 GL11.GL_EDGE_FLAG, GL20.GL_POINT_SPRITE, GL20.GL_VERTEX_PROGRAM_TWO_SIDE,
                 GL11.GL_BLEND, GL11.GL_CULL_FACE, GL11.GL_DEPTH_TEST, GL11.GL_DEPTH_WRITEMASK, GL11.GL_DITHER, GL11.GL_COLOR_LOGIC_OP,
                 GL11.GL_LINE_SMOOTH, GL13.GL_MULTISAMPLE, GL11.GL_POLYGON_OFFSET_POINT, GL11.GL_POLYGON_OFFSET_LINE, GL11.GL_POLYGON_OFFSET_FILL,
                 GL11.GL_POLYGON_SMOOTH, GL13.GL_SAMPLE_ALPHA_TO_COVERAGE, GL13.GL_SAMPLE_ALPHA_TO_ONE, GL13.GL_SAMPLE_COVERAGE,
                 GL30.GL_RASTERIZER_DISCARD, GL11.GL_SCISSOR_TEST, GL11.GL_STENCIL_TEST, GL32.GL_DEPTH_CLAMP, GL30.GL_FRAMEBUFFER_SRGB,
                 GL32.GL_PROGRAM_POINT_SIZE, GL32.GL_TEXTURE_CUBE_MAP_SEAMLESS, GL40.GL_SAMPLE_SHADING, GL32.GL_SAMPLE_MASK,
                 GL31.GL_PRIMITIVE_RESTART, GL43.GL_PRIMITIVE_RESTART_FIXED_INDEX, GL43.GL_DEBUG_OUTPUT, GL43.GL_DEBUG_OUTPUT_SYNCHRONOUS,
                 GL13.GL_SAMPLE_COVERAGE_INVERT -> BOOL;
            case GL11.GL_FOG_DENSITY, GL11.GL_FOG_START, GL11.GL_FOG_END, GL14.GL_POINT_SIZE_MIN, GL14.GL_POINT_SIZE_MAX,
                 GL14.GL_POINT_FADE_THRESHOLD_SIZE, GL11.GL_LINE_WIDTH, GL11.GL_POINT_SIZE, GL11.GL_POLYGON_OFFSET_FACTOR,
                 GL11.GL_POLYGON_OFFSET_UNITS, GLSMQueries.GL_POLYGON_OFFSET_CLAMP, GL13.GL_SAMPLE_COVERAGE_VALUE,
                 GL40.GL_MIN_SAMPLE_SHADING_VALUE -> FLOAT;
            case GL11.GL_ALPHA_TEST_REF, GL11.GL_DEPTH_CLEAR_VALUE -> FLOATN;
            case GL11.GL_VIEWPORT, GL11.GL_SCISSOR_BOX -> INT | 3 << COUNT_SHIFT;
            case GL11.GL_POLYGON_MODE -> INT | 1 << COUNT_SHIFT;
            case GL11.GL_COLOR_WRITEMASK -> BOOL | 3 << COUNT_SHIFT;
            case GL11.GL_COLOR_CLEAR_VALUE, GL14.GL_BLEND_COLOR -> FLOATN | 3 << COUNT_SHIFT;
            case GL11.GL_DEPTH_RANGE -> FLOATN | 1 << COUNT_SHIFT;
            case GL40.GL_PATCH_DEFAULT_OUTER_LEVEL -> FLOAT | 3 << COUNT_SHIFT;
            case GL40.GL_PATCH_DEFAULT_INNER_LEVEL -> FLOAT | 1 << COUNT_SHIFT;
            case GL14.GL_POINT_DISTANCE_ATTENUATION -> FLOAT | 2 << COUNT_SHIFT;
            case GL11.GL_CURRENT_TEXTURE_COORDS -> FLOAT | 3 << COUNT_SHIFT;
            case GL11.GL_MODELVIEW_MATRIX, GL11.GL_PROJECTION_MATRIX, GL11.GL_TEXTURE_MATRIX -> FLOATN | 15 << COUNT_SHIFT;
            case GL11.GL_CURRENT_NORMAL -> FLOATN | 2 << COUNT_SHIFT;
            case GL11.GL_CURRENT_COLOR, GL14.GL_CURRENT_SECONDARY_COLOR, GL11.GL_FOG_COLOR, GL11.GL_LIGHT_MODEL_AMBIENT -> FLOATN | 3 << COUNT_SHIFT;
            default -> 0;
        };
    }

    static int type(int desc) {
        return desc & 7;
    }

    static int count(int desc) {
        return (desc >> COUNT_SHIFT) + 1;
    }

    static int counted(int count) {
        return (count - 1) << COUNT_SHIFT;
    }

    static int doubleToInt(double value) {
        return (int) (2147483647.0 * value);
    }

    static int floatToInt(float value) {
        return (int) (2147483647.0 * value);
    }

    static int lround(float value) {
        return value < 0 ? -Math.round(-value) : Math.round(value);
    }

    static int toInt(int type, float value) {
        return type == FLOATN ? floatToInt(value) : lround(value);
    }

    private static FloatBuffer fillScratch(GLContextState glCtx, int pname) {
        final FloatBuffer scratch = glCtx.queryScratch;
        scratch.clear();
        GLSMQueries.glGetFloat(pname, scratch);
        return scratch;
    }

    private static IllegalStateException uncached(int pname) {
        return new IllegalStateException("Legacy pname 0x" + Integer.toHexString(pname) + " has no cached answer for its declared type");
    }

    static int getInteger(GLContextState glCtx, int pname, int desc) {
        final int type = type(desc);
        if (count(desc) > 1) {
            return toInt(type, fillScratch(glCtx, pname).get(0));
        }
        return switch (type) {
            case BOOL -> GLSMQueries.glGetBoolean(glCtx, pname) ? GL11.GL_TRUE : GL11.GL_FALSE;
            case FLOAT -> lround(GLSMQueries.glGetFloat(glCtx, pname));
            case FLOATN -> floatToInt(GLSMQueries.glGetFloat(glCtx, pname));
            default -> throw uncached(pname);
        };
    }

    static float getFloat(GLContextState glCtx, int pname, int desc) {
        if (count(desc) > 1) {
            return fillScratch(glCtx, pname).get(0);
        }
        return switch (type(desc)) {
            case BOOL -> GLSMQueries.glGetBoolean(glCtx, pname) ? 1.0f : 0.0f;
            default -> throw uncached(pname);
        };
    }

    static boolean getBoolean(GLContextState glCtx, int pname, int desc) {
        if (count(desc) > 1) {
            return fillScratch(glCtx, pname).get(0) != 0.0f;
        }
        return switch (type(desc)) {
            case FLOAT, FLOATN -> GLSMQueries.glGetFloat(glCtx, pname) != 0.0f;
            default -> throw uncached(pname);
        };
    }

    static boolean getIntegerv(GLContextState glCtx, int pname, IntBuffer params) {
        final int desc = desc(pname);
        if (desc == 0) return false;
        final int pos = params.position();
        final int type = type(desc);
        final FloatBuffer scratch = fillScratch(glCtx, pname);
        for (int i = 0, count = count(desc); i < count; i++) {
            params.put(pos + i, toInt(type, scratch.get(i)));
        }
        return true;
    }

    static boolean getIntegerv(GLContextState glCtx, int pname, int[] params) {
        final int desc = desc(pname);
        if (desc == 0) return false;
        final int type = type(desc);
        final FloatBuffer scratch = fillScratch(glCtx, pname);
        for (int i = 0, count = Math.min(count(desc), params.length); i < count; i++) {
            params[i] = toInt(type, scratch.get(i));
        }
        return true;
    }

    static boolean getBooleanv(GLContextState glCtx, int pname, ByteBuffer params) {
        final int desc = desc(pname);
        if (desc == 0) return false;
        final int pos = params.position();
        final FloatBuffer scratch = fillScratch(glCtx, pname);
        for (int i = 0, count = count(desc); i < count; i++) {
            params.put(pos + i, (byte) (scratch.get(i) != 0.0f ? GL11.GL_TRUE : GL11.GL_FALSE));
        }
        return true;
    }
}
