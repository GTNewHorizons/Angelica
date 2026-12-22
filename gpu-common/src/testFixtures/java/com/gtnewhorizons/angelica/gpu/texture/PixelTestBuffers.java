package com.gtnewhorizons.angelica.gpu.texture;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;

public final class PixelTestBuffers {
    private PixelTestBuffers() {}

    public static final int SENTINEL = 0xEE;

    public static byte[] b(int... v) {
        final byte[] out = new byte[v.length];
        for (int i = 0; i < v.length; i++) out[i] = (byte) v[i];
        return out;
    }

    public static byte[] le16(int... v) {
        final byte[] out = new byte[v.length * 2];
        for (int i = 0; i < v.length; i++) {
            out[i * 2] = (byte) v[i];
            out[i * 2 + 1] = (byte) (v[i] >>> 8);
        }
        return out;
    }

    public static byte[] le32(int... v) {
        final byte[] out = new byte[v.length * 4];
        for (int i = 0; i < v.length; i++) {
            out[i * 4] = (byte) v[i];
            out[i * 4 + 1] = (byte) (v[i] >>> 8);
            out[i * 4 + 2] = (byte) (v[i] >>> 16);
            out[i * 4 + 3] = (byte) (v[i] >>> 24);
        }
        return out;
    }

    public static byte[] f32(float... v) {
        final int[] bits = new int[v.length];
        for (int i = 0; i < v.length; i++) bits[i] = Float.floatToRawIntBits(v[i]);
        return le32(bits);
    }

    public static ByteBuffer direct(byte[] content, int size) {
        final ByteBuffer buf = ByteBuffer.allocateDirect(size).order(ByteOrder.nativeOrder());
        for (int i = 0; i < size; i++) buf.put(i, (byte) SENTINEL);
        for (int i = 0; i < content.length; i++) buf.put(i, content[i]);
        return buf;
    }

    public static byte[] read(ByteBuffer buf, int len) {
        final byte[] out = new byte[len];
        for (int i = 0; i < len; i++) out[i] = buf.get(i);
        return out;
    }

    public static PackState ps(int alignment) {
        final PackState ps = new PackState();
        ps.alignment = alignment;
        return ps;
    }
}
