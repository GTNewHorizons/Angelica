package com.gtnewhorizons.angelica.glsm.recording.commands;

import com.gtnewhorizon.gtnhlib.bytebuf.MemoryUtilities;
import com.gtnewhorizons.angelica.glsm.GLSMBuffers;
import com.gtnewhorizons.angelica.glsm.GLSMVertexInput;
import com.gtnewhorizons.angelica.glsm.GLStateManager;
import com.gtnewhorizons.angelica.glsm.GLTypes;
import com.gtnewhorizons.angelica.glsm.backend.convert.PrimitiveConverter;
import com.gtnewhorizons.angelica.glsm.ffp.VAOManager;
import com.gtnewhorizons.angelica.glsm.recording.AttribSnapshot;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL15;

import java.nio.ByteBuffer;

import static com.gtnewhorizon.gtnhlib.bytebuf.MemoryUtilities.memGetInt;
import static com.gtnewhorizon.gtnhlib.bytebuf.MemoryUtilities.memGetLong;
import static com.gtnewhorizon.gtnhlib.bytebuf.MemoryUtilities.memPutInt;
import static com.gtnewhorizon.gtnhlib.bytebuf.MemoryUtilities.memPutLong;


/** {@link #create} returns null on any recoverable validation failure; callers must not record the placeholder. */
public final class IndexedDrawCapture {
    public final AttribLayoutKey layoutKey;
    public final int drawMode;
    public final int vertexCount;
    public final int indexCount;
    public final ByteBuffer vertexData;
    public final ByteBuffer indexData;
    public final BatchedIndexedDrawCmd placeholder;
    private boolean freed;

    public IndexedDrawCapture(AttribLayoutKey layoutKey, int drawMode, int vertexCount, int indexCount,
                              ByteBuffer vertexData, ByteBuffer indexData,
                              BatchedIndexedDrawCmd placeholder) {
        this.layoutKey = layoutKey;
        this.drawMode = drawMode;
        this.vertexCount = vertexCount;
        this.indexCount = indexCount;
        this.vertexData = vertexData;
        this.indexData = indexData;
        this.placeholder = placeholder;
    }

    public void freeBuffers() {
        if (freed) return;
        freed = true;
        if (vertexData != null) MemoryUtilities.memFree(vertexData);
        if (indexData != null) MemoryUtilities.memFree(indexData);
    }

    public boolean isFreed() {
        return freed;
    }

    public static IndexedDrawCapture create(int mode, int indicesCount, int srcIndexType, long indicesOffset, int eboId) {
        if (indicesCount == 0) return null;
        if (eboId == 0) {
            GLStateManager.warnOnce("no-ebo", "[IndexedDrawCapture] glDrawElements in display list with no EBO bound — skipping (mode={} count={} offset={})", mode, indicesCount, indicesOffset);
            return null;
        }
        if (mode == GL11.GL_QUADS && (indicesCount % 4) != 0) {
            GLStateManager.warnOnce("quads-misaligned", "[IndexedDrawCapture] GL_QUADS with indicesCount={} not a multiple of 4 — skipping", indicesCount);
            return null;
        }
        final int srcIndexSize = GLTypes.sizeBytes(srcIndexType);
        if (srcIndexSize <= 0) return null;

        final int prevEBO = GLSMVertexInput.getBoundEBO();
        final int prevVBO = GLSMBuffers.getBoundVBO();
        ByteBuffer eboSrc = null;
        try {
            GLSMBuffers.glBindBuffer(GL15.GL_ELEMENT_ARRAY_BUFFER, eboId);
            final int eboBufferSize = GLSMBuffers.glGetBufferParameteri(GL15.GL_ELEMENT_ARRAY_BUFFER, GL15.GL_BUFFER_SIZE);
            if (eboBufferSize <= 0) {
                GLStateManager.warnOnce("ebo-size", "[IndexedDrawCapture] GL_BUFFER_SIZE={} for EBO {}", eboBufferSize, eboId);
                return null;
            }
            final long eboReadSize = (long) indicesCount * srcIndexSize;
            if (indicesOffset < 0 || indicesOffset + eboReadSize > eboBufferSize) {
                GLStateManager.warnOnce("ebo-range", "[IndexedDrawCapture] EBO range {}+{} exceeds buffer size {} — skipping", indicesOffset, eboReadSize, eboBufferSize);
                return null;
            }
            eboSrc = MemoryUtilities.memAlloc((int) eboReadSize);
            GLSMBuffers.glGetBufferSubData(GL15.GL_ELEMENT_ARRAY_BUFFER, indicesOffset, eboSrc);
            return bake(mode, indicesCount, srcIndexType, MemoryUtilities.memAddress0(eboSrc));
        } finally {
            if (eboSrc != null) MemoryUtilities.memFree(eboSrc);
            GLSMBuffers.glBindBuffer(GL15.GL_ELEMENT_ARRAY_BUFFER, prevEBO);
            GLSMBuffers.glBindBuffer(GL15.GL_ARRAY_BUFFER, prevVBO);
        }
    }

    public static IndexedDrawCapture createFromClientIndices(int mode, int indicesCount, int srcIndexType, long indexSrcAddr, long srcByteLength) {
        if (indicesCount == 0) return null;
        if (indexSrcAddr == 0L) return null;
        if (mode == GL11.GL_QUADS && (indicesCount % 4) != 0) {
            GLStateManager.warnOnce("quads-misaligned", "[IndexedDrawCapture] GL_QUADS with indicesCount={} not a multiple of 4 - skipping", indicesCount);
            return null;
        }
        final int idxSize = GLTypes.sizeBytes(srcIndexType);
        if (idxSize <= 0) return null;
        if ((long) indicesCount * idxSize > srcByteLength) {
            GLStateManager.warnOnce("client-idx-range", "[IndexedDrawCapture] index count {} ({} bytes) exceeds client buffer {} bytes - skipping", indicesCount, (long) indicesCount * idxSize, srcByteLength);
            return null;
        }
        return bake(mode, indicesCount, srcIndexType, indexSrcAddr);
    }

    private static IndexedDrawCapture bake(int mode, int indicesCount, int srcIndexType, long indexSrcAddr) {
        AttribSnapshot snap = null;
        ByteBuffer vertexData = null;
        ByteBuffer indexData = null;
        boolean success = false;
        try {
            final PrimitiveConverter.IndexRange range = new PrimitiveConverter.IndexRange();
            if (!PrimitiveConverter.scanMinMax(indexSrcAddr, srcIndexType, indicesCount, range)) {
                GLStateManager.warnOnce("min-max", "[IndexedDrawCapture] failed to determine min/max vertex for indexType={}", srcIndexType);
                return null;
            }
            final int minVtx = range.min;
            final int maxVtx = range.max;
            final int vertexCount = maxVtx - minVtx + 1;

            snap = AttribSnapshot.snapshot(minVtx, vertexCount);
            if (snap == null) return null;

            int enabledCount = 0;
            for (int i = 0; i < VAOManager.MAX_ATTRIBS; i++) {
                if (snap.get(i) != null) enabledCount++;
            }
            if (enabledCount == 0) {
                GLStateManager.warnOnce("no-attribs", "[IndexedDrawCapture] no enabled attributes — skipping");
                return null;
            }
            final int[] locations = new int[enabledCount];
            final int[] sizes = new int[enabledCount];
            final int[] types = new int[enabledCount];
            final boolean[] normalized = new boolean[enabledCount];
            final boolean[] integer = new boolean[enabledCount];
            int k = 0;
            for (int i = 0; i < VAOManager.MAX_ATTRIBS; i++) {
                final AttribSnapshot.AttribDesc d = snap.get(i);
                if (d == null) continue;
                locations[k] = i;
                sizes[k] = d.size();
                types[k] = d.type();
                normalized[k] = d.normalized();
                integer[k] = d.integer();
                k++;
            }
            final AttribLayoutKey layoutKey = new AttribLayoutKey(locations, sizes, types, normalized, integer);
            final int tightStride = layoutKey.stride();

            ByteBuffer sharedSrcBuffer = null;
            long sharedSrcBase = 0;
            int sharedSrcStride = -1;
            boolean tightSrc = true;
            for (int a = 0; a < enabledCount; a++) {
                final AttribSnapshot.AttribDesc d = snap.get(locations[a]);
                final int relOffset = (int) (d.offset() - d.readBufferBaseOffset());

                final long readStart = relOffset + (long) minVtx * d.stride();
                final long readEnd = relOffset + (long) maxVtx * d.stride() + GLTypes.vertexElementBytes(d.size(), d.type());
                if (readStart < 0 || readEnd > d.readBuffer().capacity()) {
                    GLStateManager.warnOnce("vtx-oob", "[IndexedDrawCapture] attrib {} read extent {} exceeds snapshot {} bytes - skipping", d.location(), readEnd, d.readBuffer().capacity());
                    return null;
                }
                if (a == 0) {
                    sharedSrcBuffer = d.readBuffer();
                    sharedSrcStride = d.stride();
                    sharedSrcBase = MemoryUtilities.memAddress0(sharedSrcBuffer) + relOffset + (long) minVtx * sharedSrcStride;
                    if (relOffset != layoutKey.offset(0)) tightSrc = false;
                } else if (d.readBuffer() != sharedSrcBuffer || d.stride() != sharedSrcStride || relOffset != layoutKey.offset(a)) {
                    tightSrc = false;
                }
            }
            if (tightSrc && sharedSrcStride != tightStride) tightSrc = false;

            vertexData = MemoryUtilities.memAlloc(vertexCount * tightStride);
            final long dstAddr = MemoryUtilities.memAddress0(vertexData);
            if (tightSrc) {
                MemoryUtilities.memCopy(sharedSrcBase, dstAddr, (long) vertexCount * tightStride);
            } else {
                for (int a = 0; a < enabledCount; a++) {
                    final AttribSnapshot.AttribDesc d = snap.get(locations[a]);
                    final int attribBytes = GLTypes.vertexElementBytes(d.size(), d.type());
                    final int srcStride = d.stride();
                    final long srcStart = MemoryUtilities.memAddress0(d.readBuffer()) + (d.offset() - d.readBufferBaseOffset()) + (long) minVtx * srcStride;
                    final long dstStart = dstAddr + layoutKey.offset(a);
                    copyStrided(srcStart, srcStride, dstStart, tightStride, attribBytes, vertexCount);
                }
            }

            final int bakedDrawMode;
            final int bakedIndexCount;
            if (mode == GL11.GL_QUADS) {
                bakedIndexCount = PrimitiveConverter.outputCount(GL11.GL_QUADS, indicesCount);
                indexData = MemoryUtilities.memAlloc(bakedIndexCount * GLTypes.sizeBytes(GL11.GL_UNSIGNED_INT));
                final int provokingVertex = GLStateManager.ctx().provokingVertex;
                PrimitiveConverter.translate(GL11.GL_QUADS, provokingVertex, provokingVertex, indexSrcAddr, srcIndexType, indicesCount, minVtx, MemoryUtilities.memAddress0(indexData), GL11.GL_UNSIGNED_INT);
                bakedDrawMode = GL11.GL_TRIANGLES;
            } else {
                bakedIndexCount = indicesCount;
                indexData = MemoryUtilities.memAlloc(bakedIndexCount * GLTypes.sizeBytes(GL11.GL_UNSIGNED_INT));
                PrimitiveConverter.widen(indexSrcAddr, srcIndexType, indicesCount, minVtx, MemoryUtilities.memAddress0(indexData), GL11.GL_UNSIGNED_INT);
                bakedDrawMode = mode;
            }

            final BatchedIndexedDrawCmd placeholder = new BatchedIndexedDrawCmd();

            final IndexedDrawCapture out = new IndexedDrawCapture(layoutKey, bakedDrawMode, vertexCount, bakedIndexCount, vertexData, indexData, placeholder);
            success = true;
            return out;
        } finally {
            if (snap != null) snap.free();
            if (!success) {
                if (vertexData != null) MemoryUtilities.memFree(vertexData);
                if (indexData != null) MemoryUtilities.memFree(indexData);
            }
        }
    }

    /**
     * Copy {@code attribBytes} per vertex from {@code src} (stride {@code srcStride}) to
     * {@code dst} (stride {@code dstStride}) for {@code vertexCount} vertices.
     *
     * <p>Specializes on the common attribute sizes (4 / 8 / 12 / 16) so the hot path is
     * one or two {@code memPut} calls per vertex instead of a JNI-ish {@code memCopy}
     * dispatch. Falls through to {@code memCopy} for exotic sizes.
     */
    private static void copyStrided(long src, int srcStride, long dst, int dstStride, int attribBytes, int vertexCount) {
        switch (attribBytes) {
            case 4 -> {
                for (int v = 0; v < vertexCount; v++) {
                    memPutInt(dst, memGetInt(src));
                    src += srcStride; dst += dstStride;
                }
            }
            case 8 -> {
                for (int v = 0; v < vertexCount; v++) {
                    memPutLong(dst, memGetLong(src));
                    src += srcStride; dst += dstStride;
                }
            }
            case 12 -> {
                for (int v = 0; v < vertexCount; v++) {
                    memPutLong(dst, memGetLong(src));
                    memPutInt(dst + 8, memGetInt(src + 8));
                    src += srcStride; dst += dstStride;
                }
            }
            case 16 -> {
                for (int v = 0; v < vertexCount; v++) {
                    memPutLong(dst, memGetLong(src));
                    memPutLong(dst + 8, memGetLong(src + 8));
                    src += srcStride; dst += dstStride;
                }
            }
            default -> {
                for (int v = 0; v < vertexCount; v++) {
                    MemoryUtilities.memCopy(src, dst, attribBytes);
                    src += srcStride; dst += dstStride;
                }
            }
        }
    }
}
