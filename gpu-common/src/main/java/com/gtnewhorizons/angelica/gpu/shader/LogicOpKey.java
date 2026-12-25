package com.gtnewhorizons.angelica.gpu.shader;

public final class LogicOpKey {

    public static final int OP_COPY = 12;

    public static final int CLASS_RGBA8 = 1;
    public static final int CLASS_R8 = 2;
    public static final int CLASS_RG8 = 3;
    public static final int CLASS_RGBA16 = 4;
    public static final int CLASS_R16 = 5;
    public static final int CLASS_RG16 = 6;
    public static final int CLASS_RGB10A2 = 7;
    public static final int CLASS_R5G6B5 = 8;
    public static final int CLASS_RGB5A1 = 9;
    public static final int CLASS_RGBA4 = 10;
    public static final int CLASS_A8 = 11;

    private static final int[] MESA_OP = { 0, 8, 4, 12, 2, 10, 6, 14, 1, 9, 5, 13, 3, 11, 7, 15 };

    private static final byte[][] BITS = {
        { 0, 0, 0, 0 },
        { 8, 8, 8, 8 },
        { 8, 0, 0, 0 },
        { 8, 8, 0, 0 },
        { 16, 16, 16, 16 },
        { 16, 0, 0, 0 },
        { 16, 16, 0, 0 },
        { 10, 10, 10, 2 },
        { 5, 6, 5, 0 },
        { 5, 5, 5, 1 },
        { 4, 4, 4, 4 },
        { 0, 0, 0, 8 },
    };

    private LogicOpKey() {}

    public static int mesaOp(int glOpcode) {
        return MESA_OP[glOpcode & 0xF];
    }

    public static float channelMax(int cls, int channel) {
        final int bits = BITS[cls][channel];
        return bits == 0 ? 0.0f : (float) ((1 << bits) - 1);
    }

    public static long withClass(long key, int location, int cls) {
        return key | ((long) cls << (4 + 4 * location));
    }

    public static int classAt(long key, int location) {
        return (int) (key >>> (4 + 4 * location)) & 0xF;
    }

    public static int opOf(long key) {
        return (int) (key & 0xF);
    }
}
