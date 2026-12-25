package com.gtnewhorizons.angelica.glsm.suite;

import com.gtnewhorizons.angelica.glsm.GLSMBuffers;
import com.gtnewhorizons.angelica.glsm.GLTypes;
import it.unimi.dsi.fastutil.ints.IntArrayList;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL12;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL21;
import org.lwjgl.opengl.GL30;
import org.lwjgl.opengl.GL31;
import org.lwjgl.opengl.GL43;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.IntBuffer;
import java.util.Arrays;

public final class Buf {

    private static final int READ = GL31.GL_COPY_READ_BUFFER;
    private static final int WRITE = GL31.GL_COPY_WRITE_BUFFER;

    private final IntArrayList buffers = new IntArrayList();

    void delete() {
        for (int i = 0; i < buffers.size(); i++) GLSMBuffers.glDeleteBuffers(buffers.getInt(i));
        buffers.clear();
    }

    public int gen() {
        final int name = GLSMBuffers.glGenBuffers();
        buffers.add(name);
        return name;
    }

    public int empty(long size) {
        final int name = gen();
        GLSMBuffers.glBindBuffer(WRITE, name);
        GLSMBuffers.glBufferData(WRITE, size, GL15.GL_DYNAMIC_DRAW);
        GLSMBuffers.glBindBuffer(WRITE, 0);
        return name;
    }

    public int filled(ByteBuffer data) {
        final int name = gen();
        GLSMBuffers.glBindBuffer(WRITE, name);
        GLSMBuffers.glBufferData(WRITE, data, GL15.GL_DYNAMIC_DRAW);
        GLSMBuffers.glBindBuffer(WRITE, 0);
        return name;
    }

    public int bound(int target, int... words) {
        final int name = filled(words(words));
        GLSMBuffers.glBindBuffer(target, name);
        return name;
    }

    public int boundAt(int target, int point, int... words) {
        final boolean storage = target == GL43.GL_SHADER_STORAGE_BUFFER;
        final int name = storage ? gen() : filled(words(words));
        GLSMBuffers.glBindBufferBase(target, point, name);
        // SDL GPU gives a buffer the usages of the target that it is made through.
        if (storage) GLSMBuffers.glBufferData(target, words(words), GL15.GL_DYNAMIC_DRAW);
        return name;
    }

    public static void write(int buffer, long offset, ByteBuffer data) {
        GLSMBuffers.glBindBuffer(WRITE, buffer);
        GLSMBuffers.glBufferSubData(WRITE, offset, data);
        GLSMBuffers.glBindBuffer(WRITE, 0);
    }

    public static byte[] read(int buffer, long offset, int size) {
        final ByteBuffer out = unwritten(size);
        GLSMBuffers.glBindBuffer(READ, buffer);
        GLSMBuffers.glGetBufferSubData(READ, offset, out);
        GLSMBuffers.glBindBuffer(READ, 0);
        return bytes(out);
    }

    public static int[] ints(int buffer, int count) {
        return ints(read(buffer, 0L, count * Integer.BYTES));
    }

    public static void copy(int from, long fromOffset, int to, long toOffset, long size) {
        GLSMBuffers.glBindBuffer(READ, from);
        GLSMBuffers.glBindBuffer(WRITE, to);
        GLSMBuffers.glCopyBufferSubData(READ, WRITE, fromOffset, toOffset, size);
        GLSMBuffers.glBindBuffer(READ, 0);
        GLSMBuffers.glBindBuffer(WRITE, 0);
    }

    public byte[] packed(int size, Runnable reads) {
        final int buffer = filled(unwritten(size));
        GLSMBuffers.glBindBuffer(GL21.GL_PIXEL_PACK_BUFFER, buffer);
        reads.run();
        GLSMBuffers.glBindBuffer(GL21.GL_PIXEL_PACK_BUFFER, 0);
        return read(buffer, 0L, size);
    }

    public static final byte OLD = 0x5A;

    public static ByteBuffer unwritten(int size) {
        final ByteBuffer out = BufferUtils.createByteBuffer(size);
        for (int i = 0; i < size; i++) out.put(i, OLD);
        return out;
    }

    public static ByteBuffer words(int... values) {
        final ByteBuffer out = BufferUtils.createByteBuffer(values.length * Integer.BYTES);
        for (int i = 0; i < values.length; i++) out.putInt(i * Integer.BYTES, values[i]);
        return out;
    }

    public static IntBuffer intBuffer(int... values) {
        return words(values).asIntBuffer();
    }

    public static int[] bits(float... values) {
        final int[] out = new int[values.length];
        for (int i = 0; i < out.length; i++) out[i] = Float.floatToRawIntBits(values[i]);
        return out;
    }

    public static ByteBuffer direct(byte... values) {
        final ByteBuffer out = BufferUtils.createByteBuffer(values.length);
        for (int i = 0; i < values.length; i++) out.put(i, values[i]);
        return out;
    }

    public static byte[] pattern(int size, int seed) {
        final byte[] out = new byte[size];
        for (int i = 0; i < size; i++) {
            int x = i + seed * 0x9E3779B9;
            x = (x ^ x >>> 16) * 0x85EBCA6B;
            x = (x ^ x >>> 13) * 0xC2B2AE35;
            out[i] = (byte) (x ^ x >>> 16);
        }
        return out;
    }

    public static byte[] bytes(ByteBuffer from) {
        final byte[] out = new byte[from.capacity()];
        for (int i = 0; i < out.length; i++) out[i] = from.get(i);
        return out;
    }

    public static ByteBuffer view(byte[] bytes) {
        return ByteBuffer.wrap(bytes).order(ByteOrder.nativeOrder());
    }

    public static int[] ints(byte[] bytes) {
        final int[] out = new int[bytes.length / Integer.BYTES];
        for (int i = 0; i < out.length; i++) out[i] = view(bytes).getInt(i * Integer.BYTES);
        return out;
    }

    public static double element(byte[] bytes, int type, int i) {
        final ByteBuffer view = view(bytes);
        return switch (type) {
            case GL11.GL_UNSIGNED_BYTE -> view.get(i) & 0xFF;
            case GL11.GL_BYTE -> view.get(i);
            case GL11.GL_UNSIGNED_SHORT, GL30.GL_HALF_FLOAT -> view.getShort(i * 2) & 0xFFFF;
            case GL11.GL_FLOAT -> view.getFloat(i * 4);
            default -> view.getInt(i * 4);
        };
    }

    public static ByteBuffer elements(int type, double... values) {
        final int size = GLTypes.pixelBytes(GL11.GL_RED, type);
        final ByteBuffer out = BufferUtils.createByteBuffer(values.length * size);
        for (int i = 0; i < values.length; i++) {
            if (type == GL11.GL_FLOAT) out.putFloat(i * size, (float) values[i]);
            else if (size == 1) out.put(i, (byte) values[i]);
            else if (size == 2) out.putShort(i * size, (short) values[i]);
            else out.putInt(i * size, (int) (long) values[i]);
        }
        return out;
    }

    public static ByteBuffer elements(int type, int[] values) {
        return elements(type, Arrays.stream(values).asDoubleStream().toArray());
    }

    public static double[] numbers(String text) {
        return Arrays.stream(text.split(" ")).mapToDouble(Double::parseDouble).toArray();
    }

    public static byte[] exact(int format, int type, int texels) {
        final int size = GLTypes.pixelBytes(GL11.GL_RED, type);
        final double[] values = new double[GLTypes.pixelBytes(format, type) * texels / size];
        for (int i = 0; i < values.length; i++) {
            values[i] = switch (type) {
                case GL11.GL_BYTE -> i + 1;
                case GL11.GL_FLOAT -> i / 64.0;
                case GL30.GL_HALF_FLOAT -> 0x3000 + i;
                case GL11.GL_UNSIGNED_BYTE -> i * 13 + 5;
                case GL11.GL_UNSIGNED_SHORT, GL12.GL_UNSIGNED_SHORT_5_6_5 -> 1000 + i * 321;
                default -> 0x01030507 * i;
            };
        }
        return bytes(elements(type, values));
    }

    public static float[] floats(byte[] bytes) {
        final float[] out = new float[bytes.length / Float.BYTES];
        for (int i = 0; i < out.length; i++) out[i] = view(bytes).getFloat(i * Float.BYTES);
        return out;
    }
}
