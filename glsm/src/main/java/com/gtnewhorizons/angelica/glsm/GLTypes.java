package com.gtnewhorizons.angelica.glsm;

import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL12;
import org.lwjgl.opengl.GL30;
import org.lwjgl.opengl.GL33;
import org.lwjgl.opengl.GL41;

public final class GLTypes {

    public static final int INDEX_TYPE_SLOTS = 3;

    private GLTypes() {}

    public static int indexTypeSlot(int glType) {
        final int offset = glType - GL11.GL_UNSIGNED_BYTE;
        return offset >= 0 && offset < 2 * INDEX_TYPE_SLOTS && (offset & 1) == 0 ? offset >> 1 : -1;
    }

    public static int indexTypeOfSlot(int slot) {
        return GL11.GL_UNSIGNED_BYTE + 2 * slot;
    }

    public static int sizeBytes(int glType) {
        return switch (glType) {
            case GL11.GL_BYTE, GL11.GL_UNSIGNED_BYTE -> 1;
            case GL11.GL_SHORT, GL11.GL_UNSIGNED_SHORT, GL30.GL_HALF_FLOAT -> 2;
            case GL11.GL_INT, GL11.GL_UNSIGNED_INT, GL11.GL_FLOAT, GL41.GL_FIXED -> 4;
            case GL11.GL_DOUBLE -> 8;
            default -> throw new IllegalArgumentException("Unknown GL type: 0x" + Integer.toHexString(glType));
        };
    }

    public static int vertexElementBytes(int size, int glType) {
        return isPackedVertexType(glType) ? 4 : (size == GL12.GL_BGRA ? 4 : size) * sizeBytes(glType);
    }

    public static int vertexAlignBytes(int glType) {
        return isPackedVertexType(glType) ? 4 : sizeBytes(glType);
    }

    private static boolean isPackedVertexType(int glType) {
        return glType == GL12.GL_UNSIGNED_INT_2_10_10_10_REV || glType == GL33.GL_INT_2_10_10_10_REV || glType == GL30.GL_UNSIGNED_INT_10F_11F_11F_REV;
    }

    public static int packedTexelBytes(int glType) {
        return switch (glType) {
            case GL12.GL_UNSIGNED_BYTE_3_3_2, GL12.GL_UNSIGNED_BYTE_2_3_3_REV -> 1;
            case GL12.GL_UNSIGNED_SHORT_5_6_5, GL12.GL_UNSIGNED_SHORT_5_6_5_REV,
                 GL12.GL_UNSIGNED_SHORT_4_4_4_4, GL12.GL_UNSIGNED_SHORT_4_4_4_4_REV,
                 GL12.GL_UNSIGNED_SHORT_5_5_5_1, GL12.GL_UNSIGNED_SHORT_1_5_5_5_REV -> 2;
            case GL12.GL_UNSIGNED_INT_8_8_8_8, GL12.GL_UNSIGNED_INT_8_8_8_8_REV,
                 GL12.GL_UNSIGNED_INT_10_10_10_2, GL12.GL_UNSIGNED_INT_2_10_10_10_REV,
                 GL30.GL_UNSIGNED_INT_24_8, GL30.GL_UNSIGNED_INT_10F_11F_11F_REV,
                 GL30.GL_UNSIGNED_INT_5_9_9_9_REV -> 4;
            case GL30.GL_FLOAT_32_UNSIGNED_INT_24_8_REV -> 8;
            default -> 0;
        };
    }

    public static int pixelBytes(int format, int type) {
        final int packed = packedTexelBytes(type);
        return packed != 0 ? packed : formatComponents(format) * sizeBytes(type);
    }

    public static int formatComponents(int format) {
        return switch (format) {
            case GL11.GL_RED, GL11.GL_GREEN, GL11.GL_BLUE, GL11.GL_ALPHA, GL11.GL_LUMINANCE,
                 GL30.GL_RED_INTEGER, GL30.GL_GREEN_INTEGER, GL30.GL_BLUE_INTEGER, GL30.GL_ALPHA_INTEGER,
                 GL11.GL_DEPTH_COMPONENT, GL11.GL_STENCIL_INDEX -> 1;
            case GL11.GL_LUMINANCE_ALPHA, GL30.GL_RG, GL30.GL_RG_INTEGER -> 2;
            case GL11.GL_RGB, GL12.GL_BGR, GL30.GL_RGB_INTEGER, GL30.GL_BGR_INTEGER -> 3;
            default -> 4;
        };
    }

    public static String name(int glType) {
        return switch (glType) {
            case GL11.GL_BYTE -> "BYTE";
            case GL11.GL_UNSIGNED_BYTE -> "UNSIGNED_BYTE";
            case GL11.GL_SHORT -> "SHORT";
            case GL11.GL_UNSIGNED_SHORT -> "UNSIGNED_SHORT";
            case GL11.GL_INT -> "INT";
            case GL11.GL_UNSIGNED_INT -> "UNSIGNED_INT";
            case GL11.GL_FLOAT -> "FLOAT";
            case GL11.GL_DOUBLE -> "DOUBLE";
            case GL30.GL_HALF_FLOAT -> "HALF_FLOAT";
            case GL12.GL_UNSIGNED_BYTE_3_3_2 -> "UNSIGNED_BYTE_3_3_2";
            case GL12.GL_UNSIGNED_SHORT_4_4_4_4 -> "UNSIGNED_SHORT_4_4_4_4";
            case GL12.GL_UNSIGNED_SHORT_5_5_5_1 -> "UNSIGNED_SHORT_5_5_5_1";
            case GL12.GL_UNSIGNED_INT_8_8_8_8 -> "UNSIGNED_INT_8_8_8_8";
            case GL12.GL_UNSIGNED_INT_8_8_8_8_REV -> "UNSIGNED_INT_8_8_8_8_REV";
            case GL12.GL_UNSIGNED_INT_10_10_10_2 -> "UNSIGNED_INT_10_10_10_2";
            case GL12.GL_UNSIGNED_INT_2_10_10_10_REV -> "UNSIGNED_INT_2_10_10_10_REV";
            default -> String.format("0x%X", glType);
        };
    }
}
