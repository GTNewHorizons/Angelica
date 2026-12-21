package com.gtnewhorizons.angelica.glsm;

import com.gtnewhorizons.angelica.glsm.backend.convert.PrimitiveConverter;
import com.gtnewhorizons.angelica.glsm.backend.convert.PrimitiveSupport;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL31;
import org.lwjgl.opengl.GL32;
import org.lwjgl.opengl.GL40;

import java.nio.ByteBuffer;
import java.util.Arrays;

import static com.gtnewhorizon.gtnhlib.bytebuf.MemoryUtilities.memAddress0;
import static com.gtnewhorizon.gtnhlib.bytebuf.MemoryUtilities.memAlloc;
import static com.gtnewhorizon.gtnhlib.bytebuf.MemoryUtilities.memFree;
import static com.gtnewhorizon.gtnhlib.bytebuf.MemoryUtilities.memGetAddress;
import static com.gtnewhorizon.gtnhlib.bytebuf.MemoryUtilities.memGetInt;
import static com.gtnewhorizon.gtnhlib.bytebuf.Pointer.POINTER_SIZE;
import static com.gtnewhorizons.angelica.glsm.GLStateManager.ctx;
import static com.gtnewhorizons.angelica.glsm.backend.BackendManager.RENDER_BACKEND;

final class ConvertedDraws {
    enum DrawKind { PLAIN, BASE_VERTEX, INSTANCED, INSTANCED_BASE }

    enum ElementPlan { FORWARD, CONVERT, CLIENT, SKIP }

    private static final int MODE_SLOTS = 16;
    private static final int ALIGN_MASK = 3;
    private static final int VALID_INDEX = 1 << 2;
    private static final int WIDEN = 1 << 3;
    private static final int REWRITE_RESTART = 1 << 4;
    private static final int NO_PATTERN = -1;
    private static final int PATTERN_TYPE = GL11.GL_UNSIGNED_INT;
    private static final int PATTERN_INDEX_BYTES = GLTypes.sizeBytes(PATTERN_TYPE);
    private static final int PATTERN_SLOTS = MODE_SLOTS * 2;
    private static final int TRIANGLES_PER_PATTERN_STEP = 6;
    private static final int MIN_PATTERN_VERTICES = 1024;
    private static final int MIN_SCRATCH_BYTES = 4096;
    private static final int ELEMENTS_COMMAND_BYTES = 20;
    private static final int ARRAYS_COMMAND_BYTES = 16;

    private static final boolean[] CONVERTED_MODES = new boolean[MODE_SLOTS];
    private static final int[] INDEX_ACTIONS = new int[INDEX_SLOTS];
    private static final int[] PATTERN_PERIOD = new int[MODE_SLOTS];
    // gl_VertexID excludes baseVertex on some backends (SDL on D3D12), so there a base-vertex pattern draw would drop first.
    private static final boolean[] BASE_VERTEX_PATTERN = new boolean[MODE_SLOTS];

    static final class TwinBinding {
        int buffer;
        int stride;
        int commandBuffer;
    }

    static final class Scratch {
        final TwinBinding twin = new TwinBinding();
        private int ebo;
        private ByteBuffer src;
        private ByteBuffer dst;
        private ByteBuffer commands;
        private final int[] patternEbos = new int[PATTERN_SLOTS];
        private final int[] patternVertices = new int[PATTERN_SLOTS];
    }

    static {
        final int support = RENDER_BACKEND.primitiveSupport();
        CONVERTED_MODES[GL11.GL_QUADS] = true;
        CONVERTED_MODES[GL11.GL_QUAD_STRIP] = true;
        CONVERTED_MODES[GL11.GL_POLYGON] = true;
        CONVERTED_MODES[GL11.GL_LINE_LOOP] = (support & PrimitiveSupport.LINE_LOOP) == 0;
        CONVERTED_MODES[GL11.GL_TRIANGLE_FAN] = (support & PrimitiveSupport.TRIANGLE_FAN) == 0;

        INDEX_ACTIONS = indexActions(support);

        Arrays.fill(PATTERN_PERIOD, NO_PATTERN);
        PATTERN_PERIOD[GL11.GL_QUADS] = 4;
        PATTERN_PERIOD[GL11.GL_QUAD_STRIP] = 2;
        PATTERN_PERIOD[GL11.GL_POLYGON] = 0;
        PATTERN_PERIOD[GL11.GL_TRIANGLE_FAN] = 0;
        final boolean baseVertexPatterns = RENDER_BACKEND.vertexIdIncludesBaseVertex();
        for (int mode = 0; mode < MODE_SLOTS; mode++) {
            BASE_VERTEX_PATTERN[mode] = baseVertexPatterns && PATTERN_PERIOD[mode] != NO_PATTERN;
        }
    }

    private ConvertedDraws() {}

    static boolean convertsMode(int mode) {
        return (mode & ~(MODE_SLOTS - 1)) == 0 && CONVERTED_MODES[mode];
    }

    static int drawMode(int mode) {
        return convertsMode(mode) ? PrimitiveConverter.outputMode(mode) : mode;
    }

    private static int indexAction(int type) {
        final int slot = GLTypes.indexTypeSlot(type);
        return slot < 0 ? 0 : INDEX_ACTIONS[slot];
    }

    private static boolean mayRewrite(int mode, int action) {
        return convertsMode(mode) || (action & (WIDEN | REWRITE_RESTART)) != 0;
    }

    private static boolean rewritesIndices(GLContextState glCtx, int mode, int type, int action) {
        if ((action & VALID_INDEX) == 0) return false;
        if (convertsMode(mode) || (action & WIDEN) != 0) return true;
        return (action & REWRITE_RESTART) != 0 && glCtx.primitiveRestartState.isEnabled() && !glCtx.primitiveRestartFixedIndexState.isEnabled()
            && glCtx.primitiveRestartIndex != PrimitiveConverter.allOnes(type);
    }

    static int planElements(int mode, int type, long indices) {
        final int action = indexAction(type);
        if (mayRewrite(mode, action)) {
            final GLContextState glCtx = ctx();
            if (rewritesIndices(glCtx, mode, type, action)) return glCtx.vaos.boundEBO != 0 ? CONVERT : CLIENT;
        }
        return (indices & action & ALIGN_MASK) != 0 ? SKIP : FORWARD;
    }

    static boolean convertsClientElements(int mode, int type) {
        final int action = indexAction(type);
        return mayRewrite(mode, action) && rewritesIndices(ctx(), mode, type, action);
    }

    static boolean splitsMultiElements(int mode, int type, long pIndices, int drawcount) {
        final int action = indexAction(type);
        if (mayRewrite(mode, action) && rewritesIndices(ctx(), mode, type, action)) return true;
        final int align = action & ALIGN_MASK;
        if (align == 0) return false;
        for (int i = 0; i < drawcount; i++) {
            if ((memGetAddress(pIndices + (long) i * POINTER_SIZE) & align) != 0) return true;
        }
        return false;
    }

    static boolean convertsElementsIndirect(int mode, int type, boolean countBuffer) {
        final int action = indexAction(type);
        if (!mayRewrite(mode, action)) return false;
        final GLContextState glCtx = ctx();
        return glCtx.vaos.boundEBO != 0 && readsIndirect(glCtx, countBuffer) && rewritesIndices(glCtx, mode, type, action);
    }

    static boolean convertsArraysIndirectCount(int mode) {
        return convertsMode(mode) && readsIndirect(ctx(), true);
    }

    private static boolean readsIndirect(GLContextState glCtx, boolean countBuffer) {
        return glCtx.boundOtherBuffers.get(GL40.GL_DRAW_INDIRECT_BUFFER) != 0
            && (!countBuffer || glCtx.boundOtherBuffers.get(GLSMQueries.GL_PARAMETER_BUFFER) != 0);
    }

    static void drawArrays(GLContextState glCtx, int mode, int first, int count, int primcount, int baseInstance, boolean instanced) {
        final int out = PrimitiveConverter.outputCount(mode, count);
        if (out == 0) return;
        final boolean suspended = suspendVariableRestart(glCtx);
        try {
            final int outMode = PrimitiveConverter.outputMode(mode);
            final int period = PATTERN_PERIOD[mode];
            if (period > 0 && first % period == 0) {
                final long offset = (long) (first / period) * TRIANGLES_PER_PATTERN_STEP * PATTERN_INDEX_BYTES;
                drawPattern(glCtx, instanced ? instancedKind(0, baseInstance) : PLAIN, mode, outMode, first + count, out, offset, 0, primcount, baseInstance);
            } else if (BASE_VERTEX_PATTERN[mode]) {
                drawPattern(glCtx, instanced ? DrawKind.INSTANCED_BASE : DrawKind.BASE_VERTEX, mode, outMode, count, out, 0L, first, primcount, baseInstance);
            } else {
                final Scratch s = glCtx.convertedDraws;
                final int type = PrimitiveConverter.generatedIndexType(first, count);
                s.dst = scratch(s.dst, out * GLTypes.sizeBytes(type));
                PrimitiveConverter.generate(mode, glCtx.provokingVertex, first, count, memAddress0(s.dst), type);
                drawScratch(glCtx, instanced ? instancedKind(0, baseInstance) : PLAIN, outMode, out, type, 0, primcount, baseInstance);
            }
        } finally {
            if (suspended) setPrimitiveRestart(glCtx, true);
        }
    }

    static void drawElements(GLContextState glCtx, DrawKind kind, int mode, int count, int type, long offset, int baseVertex, int primcount, int baseInstance) {
        if (count <= 0) return;
        final Scratch s = glCtx.convertedDraws;
        s.src = scratch(s.src, count * GLTypes.sizeBytes(type));
        RENDER_BACKEND.getBufferSubData(GL15.GL_ELEMENT_ARRAY_BUFFER, offset, s.src);
        drawClientElements(glCtx, kind, mode, count, type, memAddress0(s.src), baseVertex, primcount, baseInstance);
    }

    static void drawClientElements(GLContextState glCtx, DrawKind kind, int mode, int count, int type, long src, int baseVertex, int primcount, int baseInstance) {
        if (count <= 0) return;
        final Scratch s = glCtx.convertedDraws;
        final boolean restart = glCtx.restartActive(type);
        final int restartIndex = glCtx.restartIndex(type);
        final int outType = PrimitiveConverter.translatedIndexType(type);
        final int outSize = GLTypes.sizeBytes(outType);
        final int outMode;
        final int written;
        if (convertsMode(mode)) {
            outMode = PrimitiveConverter.outputMode(mode);
            s.dst = scratch(s.dst, PrimitiveConverter.outputCount(mode, count) * outSize);
            final long dst = memAddress0(s.dst);
            written = restart
                ? PrimitiveConverter.translateRestart(mode, glCtx.provokingVertex, src, type, count, restartIndex, dst, outType)
                : PrimitiveConverter.translate(mode, glCtx.provokingVertex, src, type, count, 0, dst, outType);
        } else {
            outMode = mode;
            s.dst = scratch(s.dst, count * outSize);
            final long dst = memAddress0(s.dst);
            final boolean rewrite = glCtx.primitiveRestartFixedIndexState.isEnabled()
                ? outType != type
                : rewritesRestartIndex(indexAction(type), outType, restart, restartIndex);
            if (rewrite) {
                PrimitiveConverter.rewriteRestart(src, type, count, restartIndex, dst, outType);
            } else {
                PrimitiveConverter.widen(src, type, count, 0, dst, outType);
            }
            written = count;
            keepsRestart = restart;
        }
        if (written == 0) return;
        final boolean suspended = !keepsRestart && suspendVariableRestart(glCtx);
        try {
            drawScratch(glCtx, kind, outMode, written, outType, baseVertex, primcount, baseInstance);
        } finally {
            if (suspended) setPrimitiveRestart(glCtx, true);
        }
    }

    static void multiDrawElementsBaseVertex(GLContextState glCtx, int mode, long pCount, int type, long pIndices, int drawcount, long pBaseVertex) {
        for (int i = 0; i < drawcount; i++) {
            final int count = memGetInt(pCount + 4L * i);
            final long indices = memGetAddress(pIndices + (long) i * POINTER_SIZE);
            final int baseVertex = memGetInt(pBaseVertex + 4L * i);
            switch (planElements(mode, type, indices)) {
                case CONVERT -> drawElements(glCtx, BASE_VERTEX, mode, count, type, indices, baseVertex, 1, 0);
                case CLIENT -> drawClientElements(glCtx, BASE_VERTEX, mode, count, type, indices, baseVertex, 1, 0);
                case FORWARD -> RENDER_BACKEND.drawElementsBaseVertex(mode, count, type, indices, baseVertex);
                case SKIP -> {}
            }
        }
    }

    static void drawElementsIndirect(GLContextState glCtx, int mode, int type, long indirect, int drawcount, int stride) {
        if (rejectsNegative(drawcount) || drawcount == 0) return;
        final int step = stride == 0 ? ELEMENTS_COMMAND_BYTES : stride;
        final long commands = readCommands(glCtx, indirect, drawcount, step, ELEMENTS_COMMAND_BYTES);
        final int indexSize = GLTypes.sizeBytes(type);
        for (int i = 0; i < drawcount; i++) {
            final long command = commands + (long) i * step;
            final int count = memGetInt(command);
            final int instances = memGetInt(command + 4);
            if (count == 0 || instances == 0) continue;
            final long offset = (memGetInt(command + 8) & 0xFFFFFFFFL) * indexSize;
            final int baseVertex = memGetInt(command + 12);
            final int baseInstance = memGetInt(command + 16);
            if (instances == 1 && baseInstance == 0) {
                drawElements(glCtx, DrawKind.BASE_VERTEX, mode, count, type, offset, baseVertex, 1, 0);
            } else {
                drawElements(glCtx, DrawKind.INSTANCED_BASE, mode, count, type, offset, baseVertex, instances, baseInstance);
            }
        }
    }

    static void drawArraysIndirect(GLContextState glCtx, int mode, long indirect, int drawcount, int stride) {
        if (rejectsNegative(drawcount) || drawcount == 0) return;
        final int step = stride == 0 ? ARRAYS_COMMAND_BYTES : stride;
        final long commands = readCommands(glCtx, indirect, drawcount, step, ARRAYS_COMMAND_BYTES);
        for (int i = 0; i < drawcount; i++) {
            final long command = commands + (long) i * step;
            final int count = memGetInt(command);
            final int instances = memGetInt(command + 4);
            if (count == 0 || instances == 0) continue;
            final int baseInstance = memGetInt(command + 12);
            drawArrays(glCtx, mode, memGetInt(command + 8), count, instances, baseInstance, instances != 1 || baseInstance != 0);
        }
    }

    static int readDrawCount(GLContextState glCtx, long offset, int maxdrawcount) {
        final Scratch s = glCtx.convertedDraws;
        s.commands = scratch(s.commands, 4);
        RENDER_BACKEND.getBufferSubData(GLSMQueries.GL_PARAMETER_BUFFER, offset, s.commands);
        final int count = memGetInt(memAddress0(s.commands));
        return Integer.compareUnsigned(count, maxdrawcount) < 0 ? count : maxdrawcount;
    }

    private static long readCommands(GLContextState glCtx, long indirect, int drawcount, int step, int commandBytes) {
        final Scratch s = glCtx.convertedDraws;
        s.commands = scratch(s.commands, (drawcount - 1) * step + commandBytes);
        RENDER_BACKEND.getBufferSubData(GL40.GL_DRAW_INDIRECT_BUFFER, indirect, s.commands);
        return memAddress0(s.commands);
    }

    static boolean rejectsNegative(int value) {
        if (value >= 0) return false;
        recordError(GL11.GL_INVALID_VALUE);
        return true;
    }

    private static DrawKind instancedKind(int baseVertex, int baseInstance) {
        return (baseVertex | baseInstance) == 0 ? DrawKind.INSTANCED : DrawKind.INSTANCED_BASE;
    }

    private static void drawPattern(GLContextState glCtx, DrawKind kind, int mode, int outMode, int vertices, int count, long offset, int baseVertex, int primcount, int baseInstance) {
        final Scratch s = glCtx.convertedDraws;
        final int slot = mode * 2 + (glCtx.provokingVertex == GL32.GL_FIRST_VERTEX_CONVENTION ? 0 : 1);
        final int prevEbo = glCtx.vaos.boundEBO;
        if (s.patternEbos[slot] == 0) s.patternEbos[slot] = RENDER_BACKEND.genBuffers();
        final int prev = swapElementBuffer(glCtx, s.patternEbos[slot]);
        try {
            if (vertices > s.patternVertices[slot]) growPattern(s, slot, mode, glCtx.provokingVertex, vertices);
            issue(kind, outMode, count, PATTERN_TYPE, offset, baseVertex, primcount, baseInstance);
        } finally {
            restoreElementBuffer(glCtx, prev);
        }
    }

    private static void growPattern(Scratch s, int slot, int mode, int provokingVertex, int vertices) {
        int capacity = Math.max(MIN_PATTERN_VERTICES, s.patternVertices[slot]);
        while (capacity < vertices) capacity *= 2;
        final ByteBuffer data = memAlloc(PrimitiveConverter.outputCount(mode, capacity) * PATTERN_INDEX_BYTES);
        try {
            PrimitiveConverter.generate(mode, provokingVertex, 0, capacity, memAddress0(data), PATTERN_TYPE);
            RENDER_BACKEND.bufferData(GL15.GL_ELEMENT_ARRAY_BUFFER, data, GL15.GL_STATIC_DRAW);
        } finally {
            memFree(data);
        }
        s.patternVertices[slot] = capacity;
    }

    private static void drawScratch(GLContextState glCtx, DrawKind kind, int mode, int count, int type, int baseVertex, int primcount, int baseInstance) {
        final Scratch s = glCtx.convertedDraws;
        if (s.ebo == 0) s.ebo = RENDER_BACKEND.genBuffers();
        final int prev = swapElementBuffer(glCtx, s.ebo);
        try {
            s.dst.limit(count * GLTypes.sizeBytes(type));
            RENDER_BACKEND.bufferData(GL15.GL_ELEMENT_ARRAY_BUFFER, s.dst, GL15.GL_STREAM_DRAW);
            issue(kind, mode, count, type, 0L, baseVertex, primcount, baseInstance);
        } finally {
            restoreElementBuffer(glCtx, prev);
        }
    }

    private static void issue(DrawKind kind, int mode, int count, int type, long offset, int baseVertex, int primcount, int baseInstance) {
        switch (kind) {
            case PLAIN -> RENDER_BACKEND.drawElements(mode, count, type, offset);
            case BASE_VERTEX -> RENDER_BACKEND.drawElementsBaseVertex(mode, count, type, offset, baseVertex);
            case INSTANCED -> RENDER_BACKEND.drawElementsInstanced(mode, count, type, offset, primcount);
            case INSTANCED_BASE -> RENDER_BACKEND.drawElementsInstancedBaseVertexBaseInstance(mode, count, type, offset, primcount, baseVertex, baseInstance);
        }
    }

    private static boolean suspendVariableRestart(GLContextState glCtx) {
        if (!glCtx.primitiveRestartState.isEnabled() || glCtx.primitiveRestartFixedIndexState.isEnabled()) return false;
        setPrimitiveRestart(glCtx, false);
        return true;
    }

    private static void setPrimitiveRestart(GLContextState glCtx, boolean enabled) {
        glCtx.primitiveRestartState.storeEnabled(enabled);
        if (enabled) {
            RENDER_BACKEND.enable(GL31.GL_PRIMITIVE_RESTART);
        } else {
            RENDER_BACKEND.disable(GL31.GL_PRIMITIVE_RESTART);
        }
    }

    private static ByteBuffer scratch(ByteBuffer buffer, int bytes) {
        if (buffer != null && buffer.capacity() >= bytes) {
            buffer.clear();
            buffer.limit(bytes);
            return buffer;
        }
        int capacity = Math.max(MIN_SCRATCH_BYTES, buffer == null ? 0 : buffer.capacity());
        while (capacity < bytes) capacity *= 2;
        if (buffer != null) memFree(buffer);
        final ByteBuffer grown = memAlloc(capacity);
        grown.limit(bytes);
        return grown;
    }
}
