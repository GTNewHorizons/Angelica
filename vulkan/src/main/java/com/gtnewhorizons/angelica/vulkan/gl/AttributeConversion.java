package com.gtnewhorizons.angelica.vulkan.gl;

import com.gtnewhorizons.angelica.glsm.GLTypes;
import com.gtnewhorizons.angelica.gpu.texture.PixelCodec;
import com.gtnewhorizons.angelica.vulkan.frame.RecorderLayer;
import com.gtnewhorizons.angelica.vulkan.memory.Memory;
import com.gtnewhorizons.angelica.vulkan.resource.BufferObject;
import com.gtnewhorizons.angelica.vulkan.resource.BufferRecorder;
import com.gtnewhorizons.angelica.vulkan.resource.BufferVersion;
import it.unimi.dsi.fastutil.HashCommon;
import org.jetbrains.annotations.Nullable;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL12;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL30;
import org.lwjgl.opengl.GL33;
import org.lwjgl.opengl.GL41;
import org.lwjgl.system.MemoryUtil;

final class AttributeConversion implements RecorderLayer {

    static final int COMPONENT_BYTES = Integer.BYTES;
    static final long REST = Long.MAX_VALUE;
    private static final int KEPT = 32;
    private static final long KEPT_BYTES = 64L << 20;
    private static final long KEPT_SCRATCH_BYTES = 4L << 20;

    static final class Source {
        BufferObject buffer;
        long offset;
        int stride;
        int size;
        int type;
        boolean normalized;
        boolean integer;
        int repeat;

        void set(Source other) {
            buffer = other.buffer;
            offset = other.offset;
            stride = other.stride;
            size = other.size;
            type = other.type;
            normalized = other.normalized;
            integer = other.integer;
            repeat = other.repeat;
        }

        boolean sameAs(Source o) {
            return buffer == o.buffer && offset == o.offset && stride == o.stride && size == o.size && type == o.type && normalized == o.normalized && integer == o.integer && repeat == o.repeat;
        }

        int components() {
            return AttributeConversion.components(size);
        }

        int convertedStride() {
            return stride == 0 ? 0 : components() * COMPONENT_BYTES;
        }

        long elements(long bytes) {
            final long rest = bytes - offset - GLTypes.vertexElementBytes(size, type);
            if (rest < 0L) return 0L;
            return stride == 0 ? 1L : rest / stride + 1L;
        }
    }

    static final class Copy {
        final Source source = new Source();
        final BufferObject converted;
        @Nullable BufferVersion version;
        int writes;
        long first;
        long end;
        long readFrom;
        long readTo;
        long lastUse;

        Copy(BufferObject converted) {
            this.converted = converted;
        }
    }

    private final Memory memory;
    private final BufferRecorder recorder;
    private final Copy[] copies = new Copy[KEPT];
    private long uses;
    private long drawStart;
    private final ScratchBlock scratch = new ScratchBlock();

    AttributeConversion(Memory memory, BufferRecorder recorder) {
        this.memory = memory;
        this.recorder = recorder;
    }

    static int components(int size) {
        return size == GL12.GL_BGRA ? 4 : size;
    }

    void trim() {
        final long lastDraw = drawStart;
        drawStart = uses;
        while (true) {
            long bytes = 0L;
            int oldest = -1;
            for (int i = 0; i < KEPT; i++) {
                final Copy copy = copies[i];
                if (copy == null) continue;
                final BufferVersion converted = copy.converted.current();
                if (copy.source.buffer.current() == null) {
                    drop(i);
                    continue;
                }
                if (converted == null) continue;
                bytes += converted.size();
                if (oldest < 0 || copy.lastUse < copies[oldest].lastUse) oldest = i;
            }
            if (bytes <= KEPT_BYTES || copies[oldest].lastUse > lastDraw) return;
            drop(oldest);
        }
    }

    private void drop(int slot) {
        copies[slot].converted.delete(recorder);
        copies[slot] = null;
    }

    @Nullable BufferObject convert(Source s, long first, long count) {
        final BufferVersion version = s.buffer.current();
        if (version == null) return null;
        final int writes = version.writes();
        final boolean mapped = s.buffer.isMapped();
        final long whole = s.elements(version.size());
        long from = s.stride == 0 ? 0L : first;
        if (from >= whole || count <= 0L) return null;
        final long all;
        if (s.stride == 0) all = 1L;
        else if (s.repeat == 1) all = whole;
        else all = from + (whole - from) * s.repeat;
        long end = count > all - from ? all : from + count;

        final Copy copy = copyOf(s);
        copy.lastUse = ++uses;
        if (copy.version == version && copy.writes == writes) {
            if (copy.end >= end && (s.repeat == 1 ? copy.first <= from : copy.first == from)) return copy.converted;
            if (s.repeat == 1) from = 0L;
            end = all;
        }
        copy.version = null;
        if (!fill(copy, s, from, end, all)) return null;
        copy.version = mapped ? null : version;
        copy.writes = writes;
        copy.first = from;
        copy.end = end;
        return copy.converted;
    }

    private Copy copyOf(Source s) {
        int slot = 0;
        for (int i = 0; i < KEPT; i++) {
            final Copy copy = copies[i];
            if (copy == null) slot = i;
            else if (copy.source.sameAs(s)) return copy;
            else if (copies[slot] != null && copy.lastUse < copies[slot].lastUse) slot = i;
        }
        if (copies[slot] == null) copies[slot] = new Copy(new BufferObject(memory));
        final Copy copy = copies[slot];
        copy.source.set(s);
        copy.version = null;
        return copy;
    }

    private boolean fill(Copy copy, Source s, long from, long end, long all) {
        final int bytes = GLTypes.vertexElementBytes(s.size, s.type);
        final long elements = (end - from + s.repeat - 1L) / s.repeat;
        final long read = (elements - 1L) * s.stride + bytes;
        final int convertedBytes = s.components() * COMPONENT_BYTES;
        final long written = (end - from) * convertedBytes;
        final long in = scratch.reserve(read + written);
        int error = s.buffer.getSubData(recorder, s.offset + from * s.stride, in, read);
        if (error == GL11.GL_NO_ERROR) {
            final long out = in + read;
            for (long i = 0L; i < end - from; i++) {
                element(s, in + i / s.repeat * s.stride, out + i * convertedBytes);
            }
            final long start = from * convertedBytes;
            final long to = end * convertedBytes;
            final BufferVersion storage = copy.converted.current();
            if (storage == null || storage.size() < to || start < copy.readTo && copy.readFrom < to) {
                error = copy.converted.data(recorder, Math.min(all, HashCommon.nextPowerOfTwo(end)) * convertedBytes, 0L, GL15.GL_DYNAMIC_DRAW);
                copy.readFrom = Long.MAX_VALUE;
                copy.readTo = 0L;
            }
            if (error == GL11.GL_NO_ERROR) error = copy.converted.subData(recorder, start, out, written);
            copy.readFrom = Math.min(copy.readFrom, start);
            copy.readTo = Math.max(copy.readTo, to);
        }
        scratch.trim(KEPT_SCRATCH_BYTES);
        return !GlErrors.record(error);
    }

    static void element(Source s, long from, long to) {
        final boolean bgra = s.size == GL12.GL_BGRA;
        for (int i = 0, n = s.components(); i < n; i++) {
            MemoryUtil.memPutInt(to + (long) i * COMPONENT_BYTES, component(s, from, bgra && i < 3 ? 2 - i : i));
        }
    }

    private static int component(Source s, long at, int i) {
        return switch (s.type) {
            case GL11.GL_BYTE -> number(s, MemoryUtil.memGetByte(at + i), Byte.MAX_VALUE);
            case GL11.GL_UNSIGNED_BYTE -> number(s, MemoryUtil.memGetByte(at + i) & 0xFF, 0xFF);
            case GL11.GL_SHORT -> number(s, MemoryUtil.memGetShort(at + i * 2L), Short.MAX_VALUE);
            case GL11.GL_UNSIGNED_SHORT -> number(s, MemoryUtil.memGetShort(at + i * 2L) & 0xFFFF, 0xFFFF);
            case GL11.GL_INT -> number(s, MemoryUtil.memGetInt(at + i * 4L), Integer.MAX_VALUE);
            case GL11.GL_UNSIGNED_INT -> number(s, MemoryUtil.memGetInt(at + i * 4L) & 0xFFFFFFFFL, 0xFFFFFFFFL);
            case GL30.GL_HALF_FLOAT -> bits(PixelCodec.halfToFloat(MemoryUtil.memGetShort(at + i * 2L) & 0xFFFF));
            case GL11.GL_FLOAT -> MemoryUtil.memGetInt(at + i * 4L);
            case GL11.GL_DOUBLE -> bits((float) MemoryUtil.memGetDouble(at + i * 8L));
            case GL41.GL_FIXED -> bits(MemoryUtil.memGetInt(at + i * 4L) / 65536f);
            case GL12.GL_UNSIGNED_INT_2_10_10_10_REV -> i == 3 ? number(s, MemoryUtil.memGetInt(at) >>> 30, 3) : number(s, MemoryUtil.memGetInt(at) >>> i * 10 & 0x3FF, 0x3FF);
            case GL33.GL_INT_2_10_10_10_REV -> i == 3 ? number(s, MemoryUtil.memGetInt(at) >> 30, 1) : number(s, MemoryUtil.memGetInt(at) << 22 - i * 10 >> 22, 0x1FF);
            case GL30.GL_UNSIGNED_INT_10F_11F_11F_REV -> {
                final int word = MemoryUtil.memGetInt(at);
                yield bits(i == 2 ? PixelCodec.uf10ToFloat(word >>> 22) : PixelCodec.uf11ToFloat(word >>> i * 11 & 0x7FF));
            }
            default -> throw new IllegalArgumentException("Vertex type 0x" + Integer.toHexString(s.type));
        };
    }

    private static int number(Source s, long value, long one) {
        if (s.integer) return (int) value;
        return bits(s.normalized ? (float) Math.max((double) value / one, -1.0) : (float) value);
    }

    private static int bits(float value) {
        return Float.floatToRawIntBits(value);
    }

    @Override
    public void destroy() {
        for (Copy copy : copies) {
            if (copy != null) copy.converted.destroy();
        }
        scratch.destroy();
    }
}
