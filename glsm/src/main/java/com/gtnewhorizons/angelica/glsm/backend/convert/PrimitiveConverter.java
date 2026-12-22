package com.gtnewhorizons.angelica.glsm.backend.convert;

import com.gtnewhorizons.angelica.glsm.GLTypes;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL32;

import static com.gtnewhorizon.gtnhlib.bytebuf.MemoryUtilities.memGetByte;
import static com.gtnewhorizon.gtnhlib.bytebuf.MemoryUtilities.memGetInt;
import static com.gtnewhorizon.gtnhlib.bytebuf.MemoryUtilities.memGetShort;
import static com.gtnewhorizon.gtnhlib.bytebuf.MemoryUtilities.memPutInt;
import static com.gtnewhorizon.gtnhlib.bytebuf.MemoryUtilities.memPutShort;

public final class PrimitiveConverter {
    private static final int GENERATED = 0;
    private static final int MAX_GENERATED_USHORT = 0xFFFE;
    private static final int IN_FIRST = 1;
    private static final int FLIP = 2;

    private PrimitiveConverter() {}

    public static int outputMode(int mode) {
        return switch (mode) {
            case GL11.GL_LINES, GL11.GL_LINE_STRIP, GL11.GL_LINE_LOOP -> GL11.GL_LINES;
            case GL11.GL_TRIANGLES, GL11.GL_TRIANGLE_STRIP, GL11.GL_TRIANGLE_FAN, GL11.GL_QUADS, GL11.GL_QUAD_STRIP, GL11.GL_POLYGON -> GL11.GL_TRIANGLES;
            default -> throw unsupportedMode(mode);
        };
    }

    public static int outputCount(int mode, int count) {
        return switch (mode) {
            case GL11.GL_LINES -> count < 2 ? 0 : count & ~1;
            case GL11.GL_LINE_STRIP -> count < 2 ? 0 : (count - 1) * 2;
            case GL11.GL_LINE_LOOP -> count < 2 ? 0 : count * 2;
            case GL11.GL_TRIANGLES -> count < 3 ? 0 : count - count % 3;
            case GL11.GL_TRIANGLE_STRIP, GL11.GL_TRIANGLE_FAN, GL11.GL_POLYGON -> count < 3 ? 0 : (count - 2) * 3;
            case GL11.GL_QUADS -> count < 4 ? 0 : (count / 4) * 6;
            case GL11.GL_QUAD_STRIP -> count < 4 ? 0 : ((count - 2) / 2) * 6;
            default -> throw unsupportedMode(mode);
        };
    }

    public static int generatedIndexType(int first, int count) {
        return (long) first + count > MAX_GENERATED_USHORT ? GL11.GL_UNSIGNED_INT : GL11.GL_UNSIGNED_SHORT;
    }

    public static int translatedIndexType(int srcType) {
        return switch (srcType) {
            case GL11.GL_UNSIGNED_BYTE, GL11.GL_UNSIGNED_SHORT -> GL11.GL_UNSIGNED_SHORT;
            case GL11.GL_UNSIGNED_INT -> GL11.GL_UNSIGNED_INT;
            default -> throw unsupportedIndexType(srcType);
        };
    }

    public static void generate(int mode, int inPv, int outPv, int first, int count, long dst, int dstType) {
        convert(mode, convention(inPv, outPv), first, GENERATED, count, 0, dst, dstSize(dstType, 0));
    }

    public static int translate(int mode, int inPv, int outPv, long src, int srcType, int count, int minVtx, long dst, int dstType) {
        final int ss = srcSize(srcType);
        return convert(mode, convention(inPv, outPv), src, ss, count, minVtx, dst, dstSize(dstType, ss));
    }

    public static int translateRestart(int mode, int inPv, int outPv, long src, int srcType, int count, int restartIndex, long dst, int dstType) {
        final int conv = convention(inPv, outPv);
        final int ss = srcSize(srcType);
        final int ds = dstSize(dstType, ss);
        if (outputCount(mode, count) == 0) return 0;
        int j = 0;
        switch (mode) {
            case GL11.GL_LINES, GL11.GL_TRIANGLES -> {
                final int verts = mode == GL11.GL_LINES ? 2 : 3;
                for (int i = 0; ; i += verts) {
                    int skip;
                    while (i + verts <= count && (skip = restartSkip(src, ss, i, verts, restartIndex)) != 0) {
                        i += skip;
                    }
                    if (i + verts > count) break;
                    if (verts == 2) {
                        line(dst, ds, j, conv, read(src, ss, i), read(src, ss, i + 1));
                    } else {
                        tri(dst, ds, j, conv, read(src, ss, i), read(src, ss, i + 1), read(src, ss, i + 2));
                    }
                    j += verts;
                }
            }
            case GL11.GL_LINE_STRIP -> {
                for (int i = 0; ; i++) {
                    int skip;
                    while (i + 2 <= count && (skip = restartSkip(src, ss, i, 2, restartIndex)) != 0) {
                        i += skip;
                    }
                    if (i + 2 > count) break;
                    line(dst, ds, j, conv, read(src, ss, i), read(src, ss, i + 1));
                    j += 2;
                }
            }
            case GL11.GL_LINE_LOOP -> j = lineLoopRestart(conv, src, ss, count, restartIndex, dst, ds);
            case GL11.GL_TRIANGLE_STRIP -> {
                int start = 0;
                for (int i = 0; ; i++) {
                    int skip;
                    while (i + 3 <= count && (skip = restartSkip(src, ss, i, 3, restartIndex)) != 0) {
                        i += skip;
                        start = i;
                    }
                    if (i + 3 > count) break;
                    stripTri(src, ss, i, i - start, 0, dst, ds, j, conv);
                    j += 3;
                }
            }
            case GL11.GL_TRIANGLE_FAN, GL11.GL_POLYGON -> {
                final boolean fan = mode == GL11.GL_TRIANGLE_FAN;
                int start = 0;
                for (int i = 0; ; i++) {
                    int skip;
                    while (i + 3 <= count && (skip = restartSkip(src, ss, i, 3, restartIndex)) != 0) {
                        i += skip;
                        start = i;
                    }
                    if (i + 3 > count) break;
                    final int s = read(src, ss, start);
                    final int b = read(src, ss, i + 1);
                    final int c = read(src, ss, i + 2);
                    if (fan) {
                        fanTri(dst, ds, j, conv, s, b, c);
                    } else {
                        polygonTri(dst, ds, j, conv, s, b, c);
                    }
                    j += 3;
                }
            }
            case GL11.GL_QUADS, GL11.GL_QUAD_STRIP -> {
                final boolean strip = mode == GL11.GL_QUAD_STRIP;
                final int step = strip ? 2 : 4;
                for (int i = 0; ; i += step) {
                    int skip;
                    while (i + 4 <= count && (skip = restartSkip(src, ss, i, 4, restartIndex)) != 0) {
                        i += skip;
                    }
                    if (i + 4 > count) break;
                    if (strip) {
                        quadStrip(src, ss, i, 0, dst, ds, j, conv);
                    } else {
                        quad(src, ss, i, 0, dst, ds, j, conv);
                    }
                    j += 6;
                }
            }
            default -> throw unsupportedMode(mode);
        }
        return j;
    }

    public static void rotateTrianglesFromPhase(int inConvention, int outConvention, long src, long dst, int type, int count, int phase) {
        if (phase < 0 || phase >= 3) throw new IllegalArgumentException("Triangle phase must be 0, 1 or 2, got " + phase);
        final int conv = convention(inConvention, outConvention);
        final int ss = srcSize(type);
        final int ds = dstSize(type, ss);
        int i = 0;
        for (final int head = Math.min(phase, count); i < head; i++) {
            write(dst, ds, i, read(src, ss, i));
        }
        for (; i + 3 <= count; i += 3) {
            tri(dst, ds, i, conv, read(src, ss, i), read(src, ss, i + 1), read(src, ss, i + 2));
        }
        for (; i < count; i++) {
            write(dst, ds, i, read(src, ss, i));
        }
    }

    public static void widen(long src, int srcType, int count, int minVtx, long dst, int dstType) {
        final int ss = srcSize(srcType);
        final int ds = dstSize(dstType, ss);
        for (int i = 0; i < count; i++) {
            write(dst, ds, i, read(src, ss, i) - minVtx);
        }
    }

    public static final class IndexRange {
        public int min;
        public int max;
    }

    public static boolean scanMinMax(long src, int srcType, int count, IndexRange out) {
        if (count <= 0 || !isIndexType(srcType)) return false;
        final int ss = GLTypes.sizeBytes(srcType);
        long min = Long.MAX_VALUE;
        long max = Long.MIN_VALUE;
        for (int i = 0; i < count; i++) {
            final long v = read(src, ss, i) & 0xFFFFFFFFL;
            if (v < min) min = v;
            if (v > max) max = v;
        }
        if (max > Integer.MAX_VALUE) return false;
        out.min = (int) min;
        out.max = (int) max;
        return true;
    }

    private static boolean isIndexType(int type) {
        return type == GL11.GL_UNSIGNED_BYTE || type == GL11.GL_UNSIGNED_SHORT || type == GL11.GL_UNSIGNED_INT;
    }

    public static int allOnes(int type) {
        return allOnesOfSize(GLTypes.sizeBytes(type));
    }

    public static int restartIndex(boolean fixedIndex, int restartIndex, int type) {
        return fixedIndex ? allOnes(type) : restartIndex;
    }

    public static boolean restartReachable(int restartIndex, int type) {
        return Integer.compareUnsigned(restartIndex, allOnes(type)) <= 0;
    }

    public static void rewriteRestart(long src, int srcType, int count, int restartIndex, long dst, int dstType) {
        final int ss = srcSize(srcType);
        final int ds = dstSize(dstType, ss);
        final int pad = allOnesOfSize(ds);
        for (int i = 0; i < count; i++) {
            final int v = read(src, ss, i);
            write(dst, ds, i, v == restartIndex ? pad : v);
        }
    }

    private static int convert(int mode, int conv, long src, int ss, int count, int minVtx, long dst, int ds) {
        final int out = outputCount(mode, count);
        if (out == 0) return 0;
        switch (mode) {
            case GL11.GL_LINES -> {
                for (int i = 0, j = 0; j < out; i += 2, j += 2) {
                    line(dst, ds, j, conv, at(src, ss, i, minVtx), at(src, ss, i + 1, minVtx));
                }
            }
            case GL11.GL_LINE_STRIP -> {
                for (int i = 0, j = 0; j < out; i++, j += 2) {
                    line(dst, ds, j, conv, at(src, ss, i, minVtx), at(src, ss, i + 1, minVtx));
                }
            }
            case GL11.GL_LINE_LOOP -> {
                int j = 0;
                for (int i = 0; i < count - 1; i++, j += 2) {
                    line(dst, ds, j, conv, at(src, ss, i, minVtx), at(src, ss, i + 1, minVtx));
                }
                line(dst, ds, j, conv, at(src, ss, count - 1, minVtx), at(src, ss, 0, minVtx));
            }
            case GL11.GL_TRIANGLES -> {
                for (int i = 0, j = 0; j < out; i += 3, j += 3) {
                    tri(dst, ds, j, conv, at(src, ss, i, minVtx), at(src, ss, i + 1, minVtx), at(src, ss, i + 2, minVtx));
                }
            }
            case GL11.GL_TRIANGLE_STRIP -> {
                for (int i = 0, j = 0; j < out; i++, j += 3) {
                    stripTri(src, ss, i, i, minVtx, dst, ds, j, conv);
                }
            }
            case GL11.GL_TRIANGLE_FAN -> {
                final int s = at(src, ss, 0, minVtx);
                for (int i = 0, j = 0; j < out; i++, j += 3) {
                    fanTri(dst, ds, j, conv, s, at(src, ss, i + 1, minVtx), at(src, ss, i + 2, minVtx));
                }
            }
            case GL11.GL_POLYGON -> {
                final int s = at(src, ss, 0, minVtx);
                for (int i = 0, j = 0; j < out; i++, j += 3) {
                    polygonTri(dst, ds, j, conv, s, at(src, ss, i + 1, minVtx), at(src, ss, i + 2, minVtx));
                }
            }
            case GL11.GL_QUADS -> {
                for (int i = 0, j = 0; j < out; i += 4, j += 6) {
                    quad(src, ss, i, minVtx, dst, ds, j, conv);
                }
            }
            case GL11.GL_QUAD_STRIP -> {
                for (int i = 0, j = 0; j < out; i += 2, j += 6) {
                    quadStrip(src, ss, i, minVtx, dst, ds, j, conv);
                }
            }
            default -> throw unsupportedMode(mode);
        }
        return out;
    }

    private static int lineLoopRestart(int conv, long src, int ss, int count, int restartIndex, long dst, int ds) {
        int start = 0;
        int end = 0;
        int j = 0;
        int i = 0;
        while (i + 2 <= count) {
            final int skip = restartSkip(src, ss, i, 2, restartIndex);
            if (skip != 0) {
                if (end > start) {
                    line(dst, ds, j, conv, read(src, ss, end), read(src, ss, start));
                    j += 2;
                }
                i += skip;
                start = i;
                end = i;
                continue;
            }
            line(dst, ds, j, conv, read(src, ss, i), read(src, ss, i + 1));
            j += 2;
            end = i + 1;
            i++;
        }
        if (end > start) {
            line(dst, ds, j, conv, read(src, ss, end), read(src, ss, start));
            j += 2;
        }
        return j;
    }

    // Parity counts from the strip start, not the buffer start, so a restart or an odd first keeps GL's winding.
    private static void stripTri(long src, int ss, int i, int k, int minVtx, long dst, int ds, int j, int conv) {
        final int odd = k & 1;
        if ((conv & IN_FIRST) != 0) {
            tri(dst, ds, j, conv, at(src, ss, i, minVtx), at(src, ss, i + 1 + odd, minVtx), at(src, ss, i + 2 - odd, minVtx));
        } else {
            tri(dst, ds, j, conv, at(src, ss, i + odd, minVtx), at(src, ss, i + 1 - odd, minVtx), at(src, ss, i + 2, minVtx));
        }
    }

    private static void fanTri(long dst, int ds, int j, int conv, int start, int b, int c) {
        if ((conv & IN_FIRST) != 0) {
            tri(dst, ds, j, conv, b, c, start);
        } else {
            tri(dst, ds, j, conv, start, b, c);
        }
    }

    private static void polygonTri(long dst, int ds, int j, int conv, int start, int b, int c) {
        if ((conv & IN_FIRST) != 0) {
            tri(dst, ds, j, conv, start, b, c);
        } else {
            tri(dst, ds, j, conv, b, c, start);
        }
    }

    private static void quad(long src, int ss, int i, int minVtx, long dst, int ds, int j, int conv) {
        splitQuad(dst, ds, j, conv, at(src, ss, i, minVtx), at(src, ss, i + 1, minVtx), at(src, ss, i + 2, minVtx), at(src, ss, i + 3, minVtx));
    }

    private static void quadStrip(long src, int ss, int i, int minVtx, long dst, int ds, int j, int conv) {
        final int a = at(src, ss, i, minVtx);
        final int b = at(src, ss, i + 1, minVtx);
        final int c = at(src, ss, i + 2, minVtx);
        final int d = at(src, ss, i + 3, minVtx);
        if ((conv & IN_FIRST) != 0) {
            splitQuad(dst, ds, j, conv, a, b, d, c);
        } else {
            splitQuad(dst, ds, j, conv, c, a, b, d);
        }
    }

    private static void splitQuad(long dst, int ds, int j, int conv, int v0, int v1, int v2, int v3) {
        if ((conv & IN_FIRST) != 0) {
            tri(dst, ds, j, conv, v0, v1, v2);
            tri(dst, ds, j + 3, conv, v0, v2, v3);
        } else {
            tri(dst, ds, j, conv, v0, v1, v3);
            tri(dst, ds, j + 3, conv, v1, v2, v3);
        }
    }

    private static int restartSkip(long src, int ss, int i, int verts, int restartIndex) {
        for (int k = 0; k < verts; k++) {
            if (read(src, ss, i + k) == restartIndex) return k + 1;
        }
        return 0;
    }

    private static void line(long dst, int ds, int j, int conv, int a, int b) {
        if ((conv & FLIP) == 0) {
            write(dst, ds, j, a);
            write(dst, ds, j + 1, b);
        } else {
            write(dst, ds, j, b);
            write(dst, ds, j + 1, a);
        }
    }

    private static void tri(long dst, int ds, int j, int conv, int a, int b, int c) {
        if ((conv & FLIP) == 0) {
            put3(dst, ds, j, a, b, c);
        } else if ((conv & IN_FIRST) != 0) {
            put3(dst, ds, j, b, c, a);
        } else {
            put3(dst, ds, j, c, a, b);
        }
    }

    private static void put3(long dst, int ds, int j, int a, int b, int c) {
        write(dst, ds, j, a);
        write(dst, ds, j + 1, b);
        write(dst, ds, j + 2, c);
    }

    private static int at(long src, int ss, int i, int minVtx) {
        return read(src, ss, i) - minVtx;
    }

    private static int read(long src, int ss, int i) {
        return switch (ss) {
            case GENERATED -> (int) src + i;
            case 1 -> memGetByte(src + i) & 0xFF;
            case 2 -> memGetShort(src + i * 2L) & 0xFFFF;
            default -> memGetInt(src + i * 4L);
        };
    }

    private static void write(long dst, int ds, int j, int v) {
        if (ds == 2) {
            memPutShort(dst + j * 2L, (short) v);
        } else {
            memPutInt(dst + j * 4L, v);
        }
    }

    private static int allOnesOfSize(int size) {
        return (int) ((1L << (size * 8)) - 1);
    }

    private static int convention(int inPv, int outPv) {
        final boolean inFirst = isFirstVertex(inPv);
        return (inFirst ? IN_FIRST : 0) | (inFirst != isFirstVertex(outPv) ? FLIP : 0);
    }

    private static boolean isFirstVertex(int provokingVertex) {
        return switch (provokingVertex) {
            case GL32.GL_FIRST_VERTEX_CONVENTION -> true;
            case GL32.GL_LAST_VERTEX_CONVENTION -> false;
            default -> throw new IllegalArgumentException("Unknown provoking vertex convention: 0x" + Integer.toHexString(provokingVertex));
        };
    }

    private static int srcSize(int srcType) {
        if (!isIndexType(srcType)) throw unsupportedIndexType(srcType);
        return GLTypes.sizeBytes(srcType);
    }

    private static int dstSize(int dstType, int minSize) {
        if (dstType != GL11.GL_UNSIGNED_SHORT && dstType != GL11.GL_UNSIGNED_INT) {
            throw unsupportedIndexType(dstType);
        }
        final int size = GLTypes.sizeBytes(dstType);
        if (size < minSize) {
            throw new IllegalArgumentException("Index conversion cannot narrow to " + GLTypes.name(dstType));
        }
        return size;
    }

    private static IllegalArgumentException unsupportedMode(int mode) {
        return new IllegalArgumentException("No index conversion for primitive mode 0x" + Integer.toHexString(mode));
    }

    private static IllegalArgumentException unsupportedIndexType(int type) {
        return new IllegalArgumentException("Unsupported index type " + GLTypes.name(type));
    }
}
