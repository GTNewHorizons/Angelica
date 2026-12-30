package com.gtnewhorizons.angelica.vulkan.resource;

import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL12;
import org.lwjgl.opengl.GL13;
import org.lwjgl.opengl.GL14;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL30;
import org.lwjgl.opengl.GL31;
import org.lwjgl.opengl.GL33;
import org.lwjgl.opengl.GL40;
import org.lwjgl.vulkan.VK10;

public final class GlToVk {

    private GlToVk() {}

    public static int blendFactor(int gl) {
        return switch (gl) {
            case GL11.GL_ZERO -> VK10.VK_BLEND_FACTOR_ZERO;
            case GL11.GL_ONE -> VK10.VK_BLEND_FACTOR_ONE;
            case GL11.GL_SRC_COLOR -> VK10.VK_BLEND_FACTOR_SRC_COLOR;
            case GL11.GL_ONE_MINUS_SRC_COLOR -> VK10.VK_BLEND_FACTOR_ONE_MINUS_SRC_COLOR;
            case GL11.GL_DST_COLOR -> VK10.VK_BLEND_FACTOR_DST_COLOR;
            case GL11.GL_ONE_MINUS_DST_COLOR -> VK10.VK_BLEND_FACTOR_ONE_MINUS_DST_COLOR;
            case GL11.GL_SRC_ALPHA -> VK10.VK_BLEND_FACTOR_SRC_ALPHA;
            case GL11.GL_ONE_MINUS_SRC_ALPHA -> VK10.VK_BLEND_FACTOR_ONE_MINUS_SRC_ALPHA;
            case GL11.GL_DST_ALPHA -> VK10.VK_BLEND_FACTOR_DST_ALPHA;
            case GL11.GL_ONE_MINUS_DST_ALPHA -> VK10.VK_BLEND_FACTOR_ONE_MINUS_DST_ALPHA;
            case GL14.GL_CONSTANT_COLOR -> VK10.VK_BLEND_FACTOR_CONSTANT_COLOR;
            case GL14.GL_ONE_MINUS_CONSTANT_COLOR -> VK10.VK_BLEND_FACTOR_ONE_MINUS_CONSTANT_COLOR;
            case GL14.GL_CONSTANT_ALPHA -> VK10.VK_BLEND_FACTOR_CONSTANT_ALPHA;
            case GL14.GL_ONE_MINUS_CONSTANT_ALPHA -> VK10.VK_BLEND_FACTOR_ONE_MINUS_CONSTANT_ALPHA;
            case GL11.GL_SRC_ALPHA_SATURATE -> VK10.VK_BLEND_FACTOR_SRC_ALPHA_SATURATE;
            case GL33.GL_SRC1_COLOR -> VK10.VK_BLEND_FACTOR_SRC1_COLOR;
            case GL33.GL_ONE_MINUS_SRC1_COLOR -> VK10.VK_BLEND_FACTOR_ONE_MINUS_SRC1_COLOR;
            case GL15.GL_SRC1_ALPHA -> VK10.VK_BLEND_FACTOR_SRC1_ALPHA;
            case GL33.GL_ONE_MINUS_SRC1_ALPHA -> VK10.VK_BLEND_FACTOR_ONE_MINUS_SRC1_ALPHA;
            default -> throw unknown("blend factor", gl);
        };
    }

    public static int blendOp(int gl) {
        return switch (gl) {
            case GL14.GL_FUNC_ADD -> VK10.VK_BLEND_OP_ADD;
            case GL14.GL_FUNC_SUBTRACT -> VK10.VK_BLEND_OP_SUBTRACT;
            case GL14.GL_FUNC_REVERSE_SUBTRACT -> VK10.VK_BLEND_OP_REVERSE_SUBTRACT;
            case GL14.GL_MIN -> VK10.VK_BLEND_OP_MIN;
            case GL14.GL_MAX -> VK10.VK_BLEND_OP_MAX;
            default -> throw unknown("blend equation", gl);
        };
    }

    public static int compareOp(int gl) {
        if (gl < GL11.GL_NEVER || gl > GL11.GL_ALWAYS) throw unknown("compare function", gl);
        return gl - GL11.GL_NEVER;
    }

    public static int stencilOp(int gl) {
        return switch (gl) {
            case GL11.GL_KEEP -> VK10.VK_STENCIL_OP_KEEP;
            case GL11.GL_ZERO -> VK10.VK_STENCIL_OP_ZERO;
            case GL11.GL_REPLACE -> VK10.VK_STENCIL_OP_REPLACE;
            case GL11.GL_INCR -> VK10.VK_STENCIL_OP_INCREMENT_AND_CLAMP;
            case GL11.GL_DECR -> VK10.VK_STENCIL_OP_DECREMENT_AND_CLAMP;
            case GL11.GL_INVERT -> VK10.VK_STENCIL_OP_INVERT;
            case GL14.GL_INCR_WRAP -> VK10.VK_STENCIL_OP_INCREMENT_AND_WRAP;
            case GL14.GL_DECR_WRAP -> VK10.VK_STENCIL_OP_DECREMENT_AND_WRAP;
            default -> throw unknown("stencil op", gl);
        };
    }

    public static int logicOp(int gl) {
        if (gl < GL11.GL_CLEAR || gl > GL11.GL_SET) throw unknown("logic op", gl);
        return gl - GL11.GL_CLEAR;
    }

    public static int polygonMode(int gl) {
        return switch (gl) {
            case GL11.GL_FILL -> VK10.VK_POLYGON_MODE_FILL;
            case GL11.GL_LINE -> VK10.VK_POLYGON_MODE_LINE;
            case GL11.GL_POINT -> VK10.VK_POLYGON_MODE_POINT;
            default -> throw unknown("polygon mode", gl);
        };
    }

    public static int cullMode(boolean enabled, int glFace) {
        if (!enabled) return VK10.VK_CULL_MODE_NONE;
        return switch (glFace) {
            case GL11.GL_FRONT -> VK10.VK_CULL_MODE_FRONT_BIT;
            case GL11.GL_BACK -> VK10.VK_CULL_MODE_BACK_BIT;
            case GL11.GL_FRONT_AND_BACK -> VK10.VK_CULL_MODE_FRONT_AND_BACK;
            default -> throw unknown("cull face", glFace);
        };
    }

    public static int imageViewType(int target, boolean layered) {
        return switch (target) {
            case GL11.GL_TEXTURE_1D -> VK10.VK_IMAGE_VIEW_TYPE_1D;
            case GL11.GL_TEXTURE_2D, GL31.GL_TEXTURE_RECTANGLE -> VK10.VK_IMAGE_VIEW_TYPE_2D;
            case GL30.GL_TEXTURE_1D_ARRAY -> layered ? VK10.VK_IMAGE_VIEW_TYPE_1D_ARRAY : VK10.VK_IMAGE_VIEW_TYPE_1D;
            case GL30.GL_TEXTURE_2D_ARRAY -> layered ? VK10.VK_IMAGE_VIEW_TYPE_2D_ARRAY : VK10.VK_IMAGE_VIEW_TYPE_2D;
            case GL12.GL_TEXTURE_3D -> layered ? VK10.VK_IMAGE_VIEW_TYPE_3D : VK10.VK_IMAGE_VIEW_TYPE_2D;
            case GL13.GL_TEXTURE_CUBE_MAP -> layered ? VK10.VK_IMAGE_VIEW_TYPE_CUBE : VK10.VK_IMAGE_VIEW_TYPE_2D;
            case GL40.GL_TEXTURE_CUBE_MAP_ARRAY -> layered ? VK10.VK_IMAGE_VIEW_TYPE_CUBE_ARRAY : VK10.VK_IMAGE_VIEW_TYPE_2D;
            default -> throw new IllegalArgumentException("Not a texture target: 0x" + Integer.toHexString(target));
        };
    }

    public static int frontFace(int gl) {
        return switch (gl) {
            case GL11.GL_CW -> VK10.VK_FRONT_FACE_COUNTER_CLOCKWISE;
            case GL11.GL_CCW -> VK10.VK_FRONT_FACE_CLOCKWISE;
            default -> throw unknown("front face", gl);
        };
    }

    public static int colorWriteMask(boolean red, boolean green, boolean blue, boolean alpha) {
        return (red ? VK10.VK_COLOR_COMPONENT_R_BIT : 0) | (green ? VK10.VK_COLOR_COMPONENT_G_BIT : 0) | (blue ? VK10.VK_COLOR_COMPONENT_B_BIT : 0) | (alpha ? VK10.VK_COLOR_COMPONENT_A_BIT : 0);
    }

    private static UnsupportedOperationException unknown(String what, int gl) {
        return new UnsupportedOperationException("Unknown GL " + what + ": 0x" + Integer.toHexString(gl));
    }
}
