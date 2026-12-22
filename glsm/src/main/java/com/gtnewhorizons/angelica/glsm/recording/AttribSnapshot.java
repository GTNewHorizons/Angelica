package com.gtnewhorizons.angelica.glsm.recording;

import com.gtnewhorizon.gtnhlib.bytebuf.MemoryUtilities;
import com.gtnewhorizons.angelica.glsm.GLSMBuffers;
import com.gtnewhorizons.angelica.glsm.GLStateManager;
import com.gtnewhorizons.angelica.glsm.GLTypes;
import com.gtnewhorizons.angelica.glsm.ffp.VAOManager;
import it.unimi.dsi.fastutil.ints.Int2LongOpenHashMap;
import it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap;
import org.lwjgl.opengl.GL15;

import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

public final class AttribSnapshot {

    private static final Set<String> WARN_ONCE = ConcurrentHashMap.newKeySet();

    private static void warnOnce(String key, String fmt, Object... args) {
        if (WARN_ONCE.add(key)) GLStateManager.LOGGER.warn(fmt, args);
    }

    public record AttribDesc(int location, int size, int type, boolean normalized, boolean integer, int stride, long offset, int sourceVboId, ByteBuffer readBuffer, long readBufferBaseOffset) {}

    private final AttribDesc[] perLocation;
    private final List<ByteBuffer> allocatedBuffers;
    private boolean freed;

    private AttribSnapshot(AttribDesc[] perLocation, List<ByteBuffer> allocatedBuffers) {
        this.perLocation = perLocation;
        this.allocatedBuffers = allocatedBuffers;
    }

    public AttribDesc get(int location) {
        return (location >= 0 && location < perLocation.length) ? perLocation[location] : null;
    }

    public int maxLocations() {
        return perLocation.length;
    }

    public void free() {
        if (freed) return;
        freed = true;
        for (ByteBuffer buf : allocatedBuffers) {
            MemoryUtilities.memFree(buf);
        }
        allocatedBuffers.clear();
    }

    /**
     * Snapshot attribs over a tight vertex window {@code [firstVertex, firstVertex+vertexCount)}.
     *
     * <p>Hot path (single VBO backing every enabled attrib — the typical draw) runs without
     * allocating any hashmaps. A second distinct VBO promotes to the map-backed fallback.
     */
    public static AttribSnapshot snapshot(int firstVertex, int vertexCount) {
        final AttribDesc[] out = new AttribDesc[VAOManager.MAX_ATTRIBS];
        final List<ByteBuffer> allocated = new ArrayList<>();
        final int prevVBO = GLSMBuffers.getBoundVBO();
        final VAOManager vaos = GLStateManager.ctx().vaos;
        boolean success = false;

        // Pass 1 — unioned [start,end] per vboId. Hot path: one source VBO, zero allocations.
        int rangeSoleVboId = 0;
        long rangeSoleStart = Long.MAX_VALUE;
        long rangeSoleEnd = Long.MIN_VALUE;
        Int2ObjectOpenHashMap<long[]> vboRanges = null;

        final long lastVtx = (long) firstVertex + vertexCount - 1;
        for (int i = 0; i < VAOManager.MAX_ATTRIBS; i++) {
            final VAOManager.Attrib a = vaos.attrib(i);
            final int vboId = vaos.attribVBO(i);
            if (a == null || !a.enabled || vboId == 0) continue;
            final int stride = vaos.attribEffectiveStride(i);
            final long typeBytes = GLTypes.vertexElementBytes(a.size, a.type);
            final long offset = vaos.attribOffset(i);
            final long start = offset + (long) firstVertex * stride;
            final long end = offset + lastVtx * stride + typeBytes;

            if (vboRanges != null) {
                long[] r = vboRanges.get(vboId);
                if (r == null) {
                    vboRanges.put(vboId, new long[] { start, end });
                } else {
                    if (start < r[0]) r[0] = start;
                    if (end > r[1]) r[1] = end;
                }
            } else if (rangeSoleVboId == 0 || rangeSoleVboId == vboId) {
                rangeSoleVboId = vboId;
                if (start < rangeSoleStart) rangeSoleStart = start;
                if (end > rangeSoleEnd) rangeSoleEnd = end;
            } else {
                // Spill: second distinct vboId. Promote the accumulated range to the map.
                vboRanges = new Int2ObjectOpenHashMap<>();
                vboRanges.put(rangeSoleVboId, new long[] { rangeSoleStart, rangeSoleEnd });
                vboRanges.put(vboId, new long[] { start, end });
            }
        }

        // Pass 2 — readback cache. Same spill pattern.
        int readSoleVboId = 0;
        ByteBuffer readSoleBuf = null;
        long readSoleOffset = 0;
        Int2ObjectOpenHashMap<ByteBuffer> vboBuffers = null;
        Int2LongOpenHashMap vboReadOffsets = null;

        try {
            for (int i = 0; i < VAOManager.MAX_ATTRIBS; i++) {
                final VAOManager.Attrib a = vaos.attrib(i);
                if (a == null || !a.enabled) continue;
                final int vboId = vaos.attribVBO(i);
                final ByteBuffer clientPointer = vaos.attribClientPointer(i);

                if (vboId != 0) {
                    ByteBuffer buf;
                    long readOffset;
                    if (vboBuffers != null) {
                        buf = vboBuffers.get(vboId);
                        readOffset = buf != null ? vboReadOffsets.get(vboId) : 0;
                    } else if (readSoleVboId == vboId) {
                        buf = readSoleBuf;
                        readOffset = readSoleOffset;
                    } else {
                        buf = null;
                        readOffset = 0;
                    }

                    if (buf == null) {
                        GLSMBuffers.glBindBuffer(GL15.GL_ARRAY_BUFFER, vboId);
                        final int bufferSize = GLSMBuffers.glGetBufferParameteri(GL15.GL_ARRAY_BUFFER, GL15.GL_BUFFER_SIZE);
                        if (bufferSize <= 0) {
                            warnOnce("vbo-orphaned", "[AttribSnapshot] GL_BUFFER_SIZE={} for VBO {} -- skipping capture", bufferSize, vboId);
                            return null;
                        }

                        final long rStart;
                        final long rEnd;
                        if (vboRanges != null) {
                            final long[] range = vboRanges.get(vboId);
                            rStart = range[0];
                            rEnd = range[1];
                        } else {
                            rStart = rangeSoleStart;
                            rEnd = rangeSoleEnd;
                        }
                        if (rEnd > bufferSize) {
                            warnOnce("vbo-overrun", "[AttribSnapshot] attrib range {}..{} exceeds VBO {} size {} -- skipping capture", rStart, rEnd, vboId, bufferSize);
                            return null;
                        }
                        final long ro = Math.max(0, rStart);
                        final int rs = (int) (rEnd - ro);
                        if (rs <= 0) {
                            warnOnce("vbo-empty-range", "[AttribSnapshot] empty attrib range {}..{} for VBO {} -- skipping capture", rStart, rEnd, vboId);
                            return null;
                        }

                        buf = MemoryUtilities.memAlloc(rs);
                        GLSMBuffers.glGetBufferSubData(GL15.GL_ARRAY_BUFFER, ro, buf);
                        allocated.add(buf);
                        readOffset = ro;

                        if (vboBuffers != null) {
                            vboBuffers.put(vboId, buf);
                            vboReadOffsets.put(vboId, ro);
                        } else if (readSoleVboId == 0) {
                            readSoleVboId = vboId;
                            readSoleBuf = buf;
                            readSoleOffset = ro;
                        } else {
                            vboBuffers = new Int2ObjectOpenHashMap<>();
                            vboReadOffsets = new Int2LongOpenHashMap();
                            vboBuffers.put(readSoleVboId, readSoleBuf);
                            vboReadOffsets.put(readSoleVboId, readSoleOffset);
                            vboBuffers.put(vboId, buf);
                            vboReadOffsets.put(vboId, ro);
                        }
                    }
                    out[i] = new AttribDesc(i, a.size, a.type, a.normalized, a.integer, vaos.attribEffectiveStride(i), vaos.attribOffset(i), vboId, buf, readOffset);
                } else if (clientPointer != null) {
                    out[i] = new AttribDesc(i, a.size, a.type, a.normalized, a.integer, vaos.attribEffectiveStride(i), clientPointer.position(), 0, clientPointer, 0L);
                }
            }
            success = true;
            return new AttribSnapshot(out, allocated);
        } finally {
            GLSMBuffers.glBindBuffer(GL15.GL_ARRAY_BUFFER, prevVBO);
            if (!success) {
                for (ByteBuffer b : allocated) MemoryUtilities.memFree(b);
            }
        }
    }
}
