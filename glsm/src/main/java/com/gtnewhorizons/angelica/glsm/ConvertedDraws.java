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
import static com.gtnewhorizon.gtnhlib.bytebuf.MemoryUtilities.memCopy;
import static com.gtnewhorizon.gtnhlib.bytebuf.MemoryUtilities.memFree;
import static com.gtnewhorizon.gtnhlib.bytebuf.MemoryUtilities.memGetAddress;
import static com.gtnewhorizon.gtnhlib.bytebuf.MemoryUtilities.memGetInt;
import static com.gtnewhorizon.gtnhlib.bytebuf.MemoryUtilities.memPutAddress;
import static com.gtnewhorizon.gtnhlib.bytebuf.Pointer.POINTER_SIZE;
import static com.gtnewhorizons.angelica.glsm.GLStateManager.recordError;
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
    private static final int PATTERN_SLOTS = MODE_SLOTS * 4;
    private static final int MIN_PATTERN_VERTICES = 1024;
    private static final int MIN_SCRATCH_BYTES = 4096;
    static final int ELEMENTS_COMMAND_BYTES = 20;
    private static final int ARRAYS_COMMAND_BYTES = 16;

    private static final boolean[] CONVERTED_MODES = new boolean[MODE_SLOTS];
    private static final boolean[] PROVOKING_MODES = new boolean[MODE_SLOTS];
    private static final int[] INDEX_ACTIONS;
    private static final int[] PATTERN_PERIOD = new int[MODE_SLOTS];
    private static final int[] PATTERN_STEP_INDICES = new int[MODE_SLOTS];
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
        private ByteBuffer offsets;
        private final int[] patternEbos = new int[PATTERN_SLOTS];
        private final int[] patternVertices = new int[PATTERN_SLOTS];
        int arrayFirst;
        int arrayCount = -1;
    }

    static {
        final int support = RENDER_BACKEND.primitiveSupport();
        CONVERTED_MODES[GL11.GL_QUADS] = true;
        CONVERTED_MODES[GL11.GL_QUAD_STRIP] = true;
        CONVERTED_MODES[GL11.GL_POLYGON] = true;
        CONVERTED_MODES[GL11.GL_LINE_LOOP] = (support & PrimitiveSupport.LINE_LOOP) == 0;
        CONVERTED_MODES[GL11.GL_TRIANGLE_FAN] = (support & PrimitiveSupport.TRIANGLE_FAN) == 0;
        for (int mode : new int[] {GL11.GL_LINES, GL11.GL_LINE_LOOP, GL11.GL_LINE_STRIP, GL11.GL_TRIANGLES, GL11.GL_TRIANGLE_STRIP,
            GL11.GL_TRIANGLE_FAN, GL11.GL_QUADS, GL11.GL_QUAD_STRIP, GL11.GL_POLYGON}) {
            PROVOKING_MODES[mode] = true;
        }

        INDEX_ACTIONS = indexActions(support);

        Arrays.fill(PATTERN_PERIOD, NO_PATTERN);
        pattern(GL11.GL_QUADS, 4, 6);
        pattern(GL11.GL_QUAD_STRIP, 2, 6);
        pattern(GL11.GL_POLYGON, 0, 0);
        pattern(GL11.GL_TRIANGLE_FAN, 0, 0);
        pattern(GL11.GL_LINES, 2, 2);
        pattern(GL11.GL_LINE_STRIP, 1, 2);
        pattern(GL11.GL_TRIANGLES, 3, 3);
        pattern(GL11.GL_TRIANGLE_STRIP, 2, 6);
        final boolean baseVertexPatterns = RENDER_BACKEND.vertexIdIncludesBaseVertex();
        for (int mode = 0; mode < MODE_SLOTS; mode++) {
            BASE_VERTEX_PATTERN[mode] = baseVertexPatterns && PATTERN_PERIOD[mode] != NO_PATTERN;
        }
    }

    private ConvertedDraws() {}

    static int[] indexActions(int support) {
        final int[] actions = new int[GLTypes.INDEX_TYPE_SLOTS];
        for (int slot = 0; slot < GLTypes.INDEX_TYPE_SLOTS; slot++) {
            final int type = GLTypes.indexTypeOfSlot(slot);
            int action = VALID_INDEX;
            if ((support & PrimitiveSupport.UNALIGNED_INDEX_OFFSETS) == 0) action |= GLTypes.sizeBytes(type) - 1;
            if (type == GL11.GL_UNSIGNED_BYTE && (support & PrimitiveSupport.UNSIGNED_BYTE_INDICES) == 0) action |= WIDEN;
            if ((support & PrimitiveSupport.ANY_RESTART_INDEX) == 0) action |= REWRITE_RESTART;
            actions[slot] = action;
        }
        return actions;
    }

    private static void pattern(int mode, int period, int stepIndices) {
        PATTERN_PERIOD[mode] = period;
        PATTERN_STEP_INDICES[mode] = stepIndices;
    }

    static boolean convertsMode(GLContextState glCtx, int mode) {
        return (mode & ~(MODE_SLOTS - 1)) == 0 && PROVOKING_MODES[mode] && (ProvokingVertexEmulation.converts(glCtx) || CONVERTED_MODES[mode]);
    }

    static int issuedMode(GLContextState glCtx, int mode) {
        return convertsMode(glCtx, mode) ? PrimitiveConverter.outputMode(mode) : mode;
    }

    private static int indexAction(int type) {
        final int slot = GLTypes.indexTypeSlot(type);
        return slot < 0 ? 0 : INDEX_ACTIONS[slot];
    }

    private static boolean rewrites(GLContextState glCtx, int mode, int type, int action) {
        return (action & VALID_INDEX) != 0 && ((action & WIDEN) != 0 || convertsMode(glCtx, mode)
            || (action & REWRITE_RESTART) != 0 && rewritesRestartIndex(action, type, glCtx.restartActive(type), glCtx.restartIndex(type)));
    }

    static boolean rewritesRestartIndex(int action, int type, boolean restartActive, int restartIndex) {
        return (action & REWRITE_RESTART) != 0 && restartActive && restartIndex != PrimitiveConverter.allOnes(type);
    }

    static ElementPlan planElements(GLContextState glCtx, int mode, int type, long indices) {
        final int action = indexAction(type);
        if (rewrites(glCtx, mode, type, action)) return glCtx.vaos.boundEBO != 0 ? ElementPlan.CONVERT : ElementPlan.CLIENT;
        return (indices & action & ALIGN_MASK) != 0 ? ElementPlan.SKIP : ElementPlan.FORWARD;
    }

    static boolean isIndexType(int type) {
        return (indexAction(type) & VALID_INDEX) != 0;
    }

    static boolean splitsMultiElements(GLContextState glCtx, int mode, int type, long pIndices, int drawcount) {
        final int action = indexAction(type);
        if (rewrites(glCtx, mode, type, action)) return true;
        final int align = action & ALIGN_MASK;
        if (align == 0) return false;
        for (int i = 0; i < drawcount; i++) {
            if ((memGetAddress(pIndices + (long) i * POINTER_SIZE) & align) != 0) return true;
        }
        return false;
    }

    static boolean convertsElementsIndirect(GLContextState glCtx, int mode, int type, boolean countBuffer) {
        return glCtx.vaos.boundEBO != 0 && readsIndirect(glCtx, countBuffer) && rewrites(glCtx, mode, type, indexAction(type));
    }

    static boolean convertsArraysIndirectCount(GLContextState glCtx, int mode) {
        return convertsMode(glCtx, mode) && readsIndirect(glCtx, true);
    }

    private static boolean readsIndirect(GLContextState glCtx, boolean countBuffer) {
        return glCtx.boundOtherBuffers.get(GL40.GL_DRAW_INDIRECT_BUFFER) != 0
            && (!countBuffer || glCtx.boundOtherBuffers.get(GLSMQueries.GL_PARAMETER_BUFFER) != 0);
    }

    static void drawArrays(GLContextState glCtx, int mode, int first, int count, int primcount, int baseInstance, boolean instanced) {
        final int out = PrimitiveConverter.outputCount(mode, count);
        if (out == 0) return;
        final boolean suspended = suspendVariableRestart(glCtx);
        glCtx.convertedDraws.arrayFirst = first;
        glCtx.convertedDraws.arrayCount = count;
        try {
            final int outMode = PrimitiveConverter.outputMode(mode);
            final int period = PATTERN_PERIOD[mode];
            if (period > 0 && first % period == 0) {
                final long offset = (long) (first / period) * PATTERN_STEP_INDICES[mode] * PATTERN_INDEX_BYTES;
                drawPattern(glCtx, instanced ? instancedKind(0, baseInstance) : DrawKind.PLAIN, mode, outMode, first + count, out, offset, 0, primcount, baseInstance);
            } else if (BASE_VERTEX_PATTERN[mode]) {
                drawPattern(glCtx, instanced ? DrawKind.INSTANCED_BASE : DrawKind.BASE_VERTEX, mode, outMode, count, out, 0L, first, primcount, baseInstance);
            } else {
                final Scratch s = glCtx.convertedDraws;
                final int type = PrimitiveConverter.generatedIndexType(first, count);
                s.dst = scratch(s.dst, out * GLTypes.sizeBytes(type));
                PrimitiveConverter.generate(mode, glCtx.provokingIn, glCtx.provokingOut, first, count, memAddress0(s.dst), type);
                drawScratch(glCtx, instanced ? instancedKind(0, baseInstance) : DrawKind.PLAIN, outMode, out, type, 0, primcount, baseInstance);
            }
        } finally {
            glCtx.convertedDraws.arrayCount = -1;
            if (suspended) setPrimitiveRestart(glCtx, true);
        }
    }

    static void drawElements(GLContextState glCtx, DrawKind kind, int mode, int count, int type, long offset, int baseVertex, int primcount, int baseInstance) {
        if (count <= 0) return;
        if (ProvokingVertexEmulation.twinsIndices(glCtx, mode, type) && drawsFromTwin(glCtx, kind, mode, count, type, offset, baseVertex, primcount, baseInstance)) return;
        final Scratch s = glCtx.convertedDraws;
        final int bytes = count * GLTypes.sizeBytes(type);
        s.src = scratch(s.src, bytes);
        if (!BufferContents.read(glCtx.vaos.boundEBO, offset, s.src) && !ProvokingVertexEmulation.copyElements(glCtx.vaos.boundEBO, offset, s.src)) {
            RENDER_BACKEND.getBufferSubData(GL15.GL_ELEMENT_ARRAY_BUFFER, offset, s.src);
            GLSMDraws.convertReadbackBytes += bytes;
        }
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
        final boolean keepsRestart;
        if (convertsMode(glCtx, mode)) {
            outMode = PrimitiveConverter.outputMode(mode);
            s.dst = scratch(s.dst, PrimitiveConverter.outputCount(mode, count) * outSize);
            final long dst = memAddress0(s.dst);
            written = restart
                ? PrimitiveConverter.translateRestart(mode, glCtx.provokingIn, glCtx.provokingOut, src, type, count, restartIndex, dst, outType)
                : PrimitiveConverter.translate(mode, glCtx.provokingIn, glCtx.provokingOut, src, type, count, 0, dst, outType);
            keepsRestart = false;
        } else {
            outMode = mode;
            s.dst = scratch(s.dst, count * outSize);
            final long dst = memAddress0(s.dst);
            final boolean rewrite = glCtx.primitiveRestartFixedIndexState.isEnabled()
                ? outType != type
                : rewritesRestartIndex(indexAction(type), outType, restart, restartIndex);
            if (rewrite) {
                PrimitiveConverter.rewriteRestart(src, type, count, restartIndex, dst, outType);
            } else if (outType == type) {
                memCopy(src, dst, (long) count * outSize);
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
        if (rejectsNegative(drawcount)) return;
        for (int i = 0; i < drawcount; i++) {
            if (rejectsNegative(memGetInt(pCount + 4L * i))) return;
        }
        if (drawsMultiFromTwin(glCtx, mode, pCount, type, pIndices, drawcount, pBaseVertex)) return;
        for (int i = 0; i < drawcount; i++) {
            final int count = memGetInt(pCount + 4L * i);
            final long indices = memGetAddress(pIndices + (long) i * POINTER_SIZE);
            final int baseVertex = memGetInt(pBaseVertex + 4L * i);
            switch (planElements(glCtx, mode, type, indices)) {
                case CONVERT -> drawElements(glCtx, DrawKind.BASE_VERTEX, mode, count, type, indices, baseVertex, 1, 0);
                case CLIENT -> drawClientElements(glCtx, DrawKind.BASE_VERTEX, mode, count, type, indices, baseVertex, 1, 0);
                case FORWARD -> RENDER_BACKEND.drawElementsBaseVertex(mode, count, type, indices, baseVertex);
                case SKIP -> {}
            }
        }
    }

    private static int swapElementBuffer(GLContextState glCtx, int buffer) {
        final int prev = glCtx.vaos.boundEBO;
        GLSMBuffers.bindBufferInternal(glCtx, GL15.GL_ELEMENT_ARRAY_BUFFER, buffer);
        return prev;
    }

    private static void restoreElementBuffer(GLContextState glCtx, int prev) {
        GLSMBuffers.bindBufferInternal(glCtx, GL15.GL_ELEMENT_ARRAY_BUFFER, prev);
    }

    private static long twinOffset(long offset, int indexSize, int stride) {
        return ProvokingVertexEmulation.sectionIndex(offset / indexSize, stride) * indexSize;
    }

    private static boolean drawsFromTwin(GLContextState glCtx, DrawKind kind, int mode, int count, int type, long offset, int baseVertex, int primcount, int baseInstance) {
        final int indexSize = GLTypes.sizeBytes(type);
        if (offset % indexSize != 0) return false;
        final TwinBinding twin = glCtx.convertedDraws.twin;
        if (!ProvokingVertexEmulation.twin(glCtx, glCtx.vaos.boundEBO, type, ProvokingVertexEmulation.phase(offset / indexSize) + 1)) return false;
        final int prev = swapElementBuffer(glCtx, twin.buffer);
        try {
            issue(kind, mode, count, type, twinOffset(offset, indexSize, twin.stride), baseVertex, primcount, baseInstance);
        } finally {
            restoreElementBuffer(glCtx, prev);
        }
        return true;
    }

    private static boolean drawsMultiFromTwin(GLContextState glCtx, int mode, long pCount, int type, long pIndices, int drawcount, long pBaseVertex) {
        if (drawcount <= 0 || !ProvokingVertexEmulation.twinsIndices(glCtx, mode, type)) return false;
        final int indexSize = GLTypes.sizeBytes(type);
        int sections = 1;
        for (int i = 0; i < drawcount; i++) {
            final long offset = memGetAddress(pIndices + (long) i * POINTER_SIZE);
            if (offset % indexSize != 0) return false;
            sections = Math.max(sections, ProvokingVertexEmulation.phase(offset / indexSize) + 1);
        }
        final TwinBinding twin = glCtx.convertedDraws.twin;
        if (!ProvokingVertexEmulation.twin(glCtx, glCtx.vaos.boundEBO, type, sections)) return false;
        final Scratch s = glCtx.convertedDraws;
        s.offsets = scratch(s.offsets, drawcount * POINTER_SIZE);
        final long offsets = memAddress0(s.offsets);
        for (int i = 0; i < drawcount; i++) {
            final long offset = memGetAddress(pIndices + (long) i * POINTER_SIZE);
            memPutAddress(offsets + (long) i * POINTER_SIZE, twinOffset(offset, indexSize, twin.stride));
        }
        final int prev = swapElementBuffer(glCtx, twin.buffer);
        try {
            RENDER_BACKEND.multiDrawElementsBaseVertex(mode, pCount, type, offsets, drawcount, pBaseVertex);
        } finally {
            restoreElementBuffer(glCtx, prev);
        }
        return true;
    }

    static void drawElementsIndirect(GLContextState glCtx, int mode, int type, long indirect, int drawcount, int stride) {
        if (rejectsNegative(drawcount) || drawcount == 0) return;
        final int step = stride == 0 ? ELEMENTS_COMMAND_BYTES : stride;
        if (ProvokingVertexEmulation.twinsIndices(glCtx, mode, type) && drawsIndirectFromTwins(glCtx, mode, type, indirect, drawcount, stride, step)) return;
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

    private static boolean drawsIndirectFromTwins(GLContextState glCtx, int mode, int type, long indirect, int drawcount, int stride, int step) {
        if (step < ELEMENTS_COMMAND_BYTES || (step & 3) != 0 || (indirect & 3) != 0) return false;
        final int commands = glCtx.boundOtherBuffers.get(GL40.GL_DRAW_INDIRECT_BUFFER);
        final TwinBinding twin = glCtx.convertedDraws.twin;
        if (!ProvokingVertexEmulation.indirectTwins(glCtx, glCtx.vaos.boundEBO, type, indirect, drawcount, step)) return false;
        final int prev = swapElementBuffer(glCtx, twin.buffer);
        GLSMBuffers.bindBufferInternal(glCtx, GL40.GL_DRAW_INDIRECT_BUFFER, twin.commandBuffer);
        try {
            RENDER_BACKEND.multiDrawElementsIndirect(mode, type, indirect, drawcount, stride);
        } finally {
            GLSMBuffers.bindBufferInternal(glCtx, GL40.GL_DRAW_INDIRECT_BUFFER, commands);
            restoreElementBuffer(glCtx, prev);
        }
        return true;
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
        GLSMDraws.convertReadbackBytes += 4;
        final int count = memGetInt(memAddress0(s.commands));
        return Integer.compareUnsigned(count, maxdrawcount) < 0 ? count : maxdrawcount;
    }

    private static long readCommands(GLContextState glCtx, long indirect, int drawcount, int step, int commandBytes) {
        final Scratch s = glCtx.convertedDraws;
        final int bytes = (drawcount - 1) * step + commandBytes;
        s.commands = scratch(s.commands, bytes);
        RENDER_BACKEND.getBufferSubData(GL40.GL_DRAW_INDIRECT_BUFFER, indirect, s.commands);
        GLSMDraws.convertReadbackBytes += bytes;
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
        final int slot = mode * 4 + (glCtx.provokingIn == GL32.GL_FIRST_VERTEX_CONVENTION ? 0 : 2) + (glCtx.provokingOut == GL32.GL_FIRST_VERTEX_CONVENTION ? 0 : 1);
        if (s.patternEbos[slot] == 0) s.patternEbos[slot] = RENDER_BACKEND.genBuffers();
        final int prev = swapElementBuffer(glCtx, s.patternEbos[slot]);
        try {
            if (vertices > s.patternVertices[slot]) growPattern(s, slot, mode, glCtx.provokingIn, glCtx.provokingOut, vertices);
            issue(kind, outMode, count, PATTERN_TYPE, offset, baseVertex, primcount, baseInstance);
        } finally {
            restoreElementBuffer(glCtx, prev);
        }
    }

    private static void growPattern(Scratch s, int slot, int mode, int inPv, int outPv, int vertices) {
        int capacity = Math.max(MIN_PATTERN_VERTICES, s.patternVertices[slot]);
        while (capacity < vertices) capacity *= 2;
        final ByteBuffer data = memAlloc(PrimitiveConverter.outputCount(mode, capacity) * PATTERN_INDEX_BYTES);
        try {
            PrimitiveConverter.generate(mode, inPv, outPv, 0, capacity, memAddress0(data), PATTERN_TYPE);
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
