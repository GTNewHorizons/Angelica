package com.gtnewhorizons.angelica.spirv.link;

import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL21;
import org.lwjgl.opengl.GL30;
import org.lwjgl.opengl.GL40;
import org.lwjgl.util.spvc.Spvc;

public final class GlslTypes {

    public static final int UNKNOWN = 0;

    private GlslTypes() {}

    public static int of(int spvcBaseType, int rows, int columns, boolean bool) {
        if (bool) return pick(rows, GL20.GL_BOOL, GL20.GL_BOOL_VEC2, GL20.GL_BOOL_VEC3, GL20.GL_BOOL_VEC4);
        if (columns > 1) {
            final boolean wide = spvcBaseType == Spvc.SPVC_BASETYPE_FP64;
            return switch (columns * 10 + rows) {
                case 22 -> wide ? GL40.GL_DOUBLE_MAT2 : GL20.GL_FLOAT_MAT2;
                case 23 -> wide ? GL40.GL_DOUBLE_MAT2x3 : GL21.GL_FLOAT_MAT2x3;
                case 24 -> wide ? GL40.GL_DOUBLE_MAT2x4 : GL21.GL_FLOAT_MAT2x4;
                case 32 -> wide ? GL40.GL_DOUBLE_MAT3x2 : GL21.GL_FLOAT_MAT3x2;
                case 33 -> wide ? GL40.GL_DOUBLE_MAT3 : GL20.GL_FLOAT_MAT3;
                case 34 -> wide ? GL40.GL_DOUBLE_MAT3x4 : GL21.GL_FLOAT_MAT3x4;
                case 42 -> wide ? GL40.GL_DOUBLE_MAT4x2 : GL21.GL_FLOAT_MAT4x2;
                case 43 -> wide ? GL40.GL_DOUBLE_MAT4x3 : GL21.GL_FLOAT_MAT4x3;
                case 44 -> wide ? GL40.GL_DOUBLE_MAT4 : GL20.GL_FLOAT_MAT4;
                default -> UNKNOWN;
            };
        }
        return switch (spvcBaseType) {
            case Spvc.SPVC_BASETYPE_FP32 -> pick(rows, GL11.GL_FLOAT, GL20.GL_FLOAT_VEC2, GL20.GL_FLOAT_VEC3, GL20.GL_FLOAT_VEC4);
            case Spvc.SPVC_BASETYPE_INT32 -> pick(rows, GL11.GL_INT, GL20.GL_INT_VEC2, GL20.GL_INT_VEC3, GL20.GL_INT_VEC4);
            case Spvc.SPVC_BASETYPE_UINT32 -> pick(rows, GL11.GL_UNSIGNED_INT, GL30.GL_UNSIGNED_INT_VEC2, GL30.GL_UNSIGNED_INT_VEC3, GL30.GL_UNSIGNED_INT_VEC4);
            case Spvc.SPVC_BASETYPE_FP64 -> pick(rows, GL11.GL_DOUBLE, GL40.GL_DOUBLE_VEC2, GL40.GL_DOUBLE_VEC3, GL40.GL_DOUBLE_VEC4);
            default -> UNKNOWN;
        };
    }

    private static int pick(int rows, int one, int two, int three, int four) {
        return rows == 1 ? one : rows == 2 ? two : rows == 3 ? three : four;
    }
}
