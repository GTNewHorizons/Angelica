package com.gtnewhorizons.angelica.glsm;

import com.gtnewhorizons.angelica.glsm.backend.convert.PrimitiveConverter;
import it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL30;
import org.lwjgl.opengl.GL31;
import org.lwjgl.opengl.GL32;
import org.lwjgl.opengl.GL40;
import org.lwjgl.opengl.GL42;
import org.lwjgl.opengl.GL43;

import java.nio.ByteBuffer;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicIntegerArray;
import java.util.concurrent.atomic.AtomicReferenceArray;

import static com.gtnewhorizon.gtnhlib.bytebuf.MemoryUtilities.memAddress0;
import static com.gtnewhorizon.gtnhlib.bytebuf.MemoryUtilities.memAlloc;
import static com.gtnewhorizon.gtnhlib.bytebuf.MemoryUtilities.memCopy;
import static com.gtnewhorizon.gtnhlib.bytebuf.MemoryUtilities.memFree;
import static com.gtnewhorizon.gtnhlib.bytebuf.MemoryUtilities.memGetInt;
import static com.gtnewhorizon.gtnhlib.bytebuf.MemoryUtilities.memPutInt;
import static com.gtnewhorizon.gtnhlib.bytebuf.MemoryUtilities.memSet;
import static com.gtnewhorizons.angelica.glsm.backend.BackendManager.RENDER_BACKEND;

// Guarded by the class monitor, except buffer states, which hooks read without it.
final class ProvokingVertexEmulation {
    static final int FIXED_PROVOKING_VERTEX = RENDER_BACKEND.fixedProvokingVertex();
    static final boolean ENABLED = FIXED_PROVOKING_VERTEX != 0;

    static final int PHASES = 3;
    private static final int KINDS = 2;
    private static final int COMMAND_BYTES = ConvertedDraws.ELEMENTS_COMMAND_BYTES;
    private static final int INSTANCE_COUNT = 4;
    private static final int FIRST_INDEX = 8;
    private static final int MAP_ADDRESS = 0;
    private static final int MAP_OFFSET = 1;
    private static final int MAP_LENGTH = 2;
    private static final int MAP_ACCESS = 3;
    private static final int MAP_LONGS = 4;
    private static final int CONVERT_CHUNK_INDICES = PHASES << 15;
    private static final int SCRATCH_CAP_BYTES = CONVERT_CHUNK_INDICES * Integer.BYTES;
    private static final int EMULATED_CONVENTION = FIXED_PROVOKING_VERTEX == GL32.GL_FIRST_VERTEX_CONVENTION ? GL32.GL_LAST_VERTEX_CONVENTION : GL32.GL_FIRST_VERTEX_CONVENTION;
    private static final int UNTRACKED = 0;
    private static final int EMPTY_STORE = 1;
    // Set before the size query or readback: a hook that still sees UNTRACKED skips its write.
    private static final int TRACKED = 2;
    private static final int WRITTEN_UNSEEN = 3;
    private static final int KIND_MASK = 3;
    private static final int MAPPED = 4;
    private static final int PAGE_BITS = 12;
    private static final int PAGE_MASK = (1 << PAGE_BITS) - 1;
    private static final int INITIAL_PAGES = 16;

    // Section p starts at p * sectionIndices and rotates the triangles that start at index p modulo 3.
    private static final class Twin {
        final int type;
        int buffer;
        int sectionIndices;
        int sections;

        Twin(int type) {
            this.type = type;
        }
    }

    private static final class TrackedBuffer {
        int size;
        ByteBuffer shadow;
        boolean shadowCurrent;
        boolean holdsCommands;
        boolean keepShadow;
        int generation;
        final Twin[] twins = new Twin[KINDS];
        int commandTwin;
        boolean commandTwinBuilt;
        int cachedEbo;
        int cachedSectionIndices;
        int cachedGeneration;
        int cachedStep;
        int cachedFirst;
        int cachedSections;

        TrackedBuffer(int size) {
            this.size = size;
        }

        boolean hasTwin() {
            for (Twin twin : twins) {
                if (twin != null) return true;
            }
            return false;
        }

        boolean keepsShadow() {
            return holdsCommands || keepShadow || hasTwin();
        }
    }

    private static final Int2ObjectOpenHashMap<TrackedBuffer> trackedBuffers = new Int2ObjectOpenHashMap<>();
    private static final Int2ObjectOpenHashMap<long[]> writeMappings = new Int2ObjectOpenHashMap<>();
    private static final ObjectArrayList<long[]> freeMappings = new ObjectArrayList<>();
    private static ByteBuffer scratch;
    private static volatile AtomicReferenceArray<AtomicIntegerArray> statePages = new AtomicReferenceArray<>(INITIAL_PAGES);
    // Index uploads are copied only once this is set: most sessions never need the copies.
    private static volatile boolean everConverted;
    // A relink changes the flat inputs for every context that has the program bound.
    private static final AtomicInteger LINK_EPOCH = new AtomicInteger();

    private ProvokingVertexEmulation() {}

    static boolean hasFlatFragmentInputs(int program) {
        return ENABLED && program != 0 && RENDER_BACKEND.programHasFlatFragmentInputs(program);
    }

    static boolean converts(GLContextState glCtx) {
        refreshIfRelinked(glCtx);
        return glCtx.provokingConversion;
    }

    static void refreshIfRelinked(GLContextState glCtx) {
        if (ENABLED && glCtx.seenLinkEpoch != LINK_EPOCH.get()) refreshAfterRelink(glCtx);
    }

    private static void refreshAfterRelink(GLContextState glCtx) {
        glCtx.seenLinkEpoch = LINK_EPOCH.get();
        if (glCtx.effectiveProgramFfp) return;
        glCtx.effectiveProgramFlat = hasFlatFragmentInputs(glCtx.effectiveProgram);
        update(glCtx);
    }

    static void update(GLContextState glCtx) {
        final int issued = GLSMDraws.issuedProvokingVertex(glCtx);
        final boolean convert = ENABLED && glCtx.effectiveProgramFlat && issued != FIXED_PROVOKING_VERTEX;
        glCtx.provokingConversion = convert;
        glCtx.provokingIn = issued;
        glCtx.provokingOut = convert ? FIXED_PROVOKING_VERTEX : issued;
    }

    static void onProgramLinked() {
        if (ENABLED) LINK_EPOCH.incrementAndGet();
    }

    static int phase(long firstIndex) {
        return (int) (firstIndex % PHASES);
    }

    static long sectionIndex(long firstIndex, int sectionIndices) {
        return firstIndex + (long) phase(firstIndex) * sectionIndices;
    }

    private static AtomicIntegerArray page(int name) {
        final AtomicReferenceArray<AtomicIntegerArray> pages = statePages;
        final int index = name >>> PAGE_BITS;
        return index < pages.length() ? pages.get(index) : null;
    }

    private static int state(int name) {
        final AtomicIntegerArray page = page(name);
        return page == null ? UNTRACKED : page.get(name & PAGE_MASK);
    }

    private static int stateKind(int name) {
        return state(name) & KIND_MASK;
    }

    private static void setState(int name, int kind) {
        AtomicIntegerArray page = page(name);
        if (page == null) {
            if (kind == UNTRACKED) return;
            page = createPage(name);
        }
        final int slot = name & PAGE_MASK;
        int state;
        do {
            state = page.get(slot);
        } while (!page.compareAndSet(slot, state, (state & ~KIND_MASK) | kind));
    }

    private static boolean swapKind(int name, int expect, int kind) {
        final AtomicIntegerArray page = page(name);
        if (page == null) return false;
        final int slot = name & PAGE_MASK;
        int state;
        do {
            state = page.get(slot);
            if ((state & KIND_MASK) != expect) return false;
        } while (!page.compareAndSet(slot, state, (state & ~KIND_MASK) | kind));
        return true;
    }

    private static void setMapped(int name, boolean mapped) {
        AtomicIntegerArray page = page(name);
        if (page == null) {
            if (!mapped) return;
            page = createPage(name);
        }
        final int slot = name & PAGE_MASK;
        int state;
        do {
            state = page.get(slot);
        } while (!page.compareAndSet(slot, state, mapped ? state | MAPPED : state & ~MAPPED));
    }

    private static AtomicIntegerArray createPage(int name) {
        AtomicReferenceArray<AtomicIntegerArray> pages = statePages;
        final int index = name >>> PAGE_BITS;
        if (index >= pages.length()) {
            final AtomicReferenceArray<AtomicIntegerArray> grown = new AtomicReferenceArray<>(Math.max(index + 1, pages.length() * 2));
            for (int i = 0; i < pages.length(); i++) grown.set(i, pages.get(i));
            statePages = grown;
            pages = grown;
        }
        final AtomicIntegerArray page = new AtomicIntegerArray(1 << PAGE_BITS);
        pages.set(index, page);
        return page;
    }

    static boolean twinsIndices(GLContextState glCtx, int mode, int type) {
        return glCtx.provokingConversion && twinnableDraw(glCtx, mode, type);
    }

    private static boolean twinnableDraw(GLContextState glCtx, int mode, int type) {
        return mode == GL11.GL_TRIANGLES && twinnableType(type) && glCtx.vaos.boundEBO != 0
            && !glCtx.primitiveRestartState.isEnabled() && !glCtx.primitiveRestartFixedIndexState.isEnabled();
    }

    private static boolean twinnableType(int type) {
        return type == GL11.GL_UNSIGNED_SHORT || type == GL11.GL_UNSIGNED_INT;
    }

    private static int kind(int type) {
        return type == GL11.GL_UNSIGNED_INT ? 1 : 0;
    }

    private static int sectionIndices(TrackedBuffer source, int type) {
        final int indexSize = GLTypes.sizeBytes(type);
        final int sectionIndices = source.size / indexSize;
        return (long) sectionIndices * indexSize * PHASES > Integer.MAX_VALUE ? 0 : sectionIndices;
    }

    private static int bufferSize(GLContextState glCtx, int buffer) {
        final int prevRead = glCtx.boundCopyReadBuffer;
        GLSMBuffers.bindBufferInternal(glCtx, GL31.GL_COPY_READ_BUFFER, buffer);
        try {
            return RENDER_BACKEND.getBufferParameteri(GL31.GL_COPY_READ_BUFFER, GL15.GL_BUFFER_SIZE);
        } finally {
            GLSMBuffers.bindBufferInternal(glCtx, GL31.GL_COPY_READ_BUFFER, prevRead);
        }
    }

    static synchronized boolean twin(GLContextState glCtx, int boundEbo, int type, int sections) {
        final TrackedBuffer source = trackElements(boundEbo);
        return source != null && twin(glCtx.convertedDraws.twin, source, type, sections);
    }

    static boolean copyElements(int boundEbo, long offset, ByteBuffer dst) {
        if (!ENABLED || boundEbo == 0) return false;
        return lockedCopyElements(boundEbo, offset, dst);
    }

    private static synchronized boolean lockedCopyElements(int boundEbo, long offset, ByteBuffer dst) {
        final TrackedBuffer source = trackElements(boundEbo);
        final int bytes = dst.remaining();
        if (source == null || offset < 0 || offset + bytes > source.size) return false;
        source.keepShadow = true;
        ensureShadow(source, GL15.GL_ELEMENT_ARRAY_BUFFER);
        memCopy(memAddress0(source.shadow) + offset, memAddress0(dst), bytes);
        return true;
    }

    private static TrackedBuffer trackElements(int boundEbo) {
        if (stateKind(boundEbo) == WRITTEN_UNSEEN) return null;
        final TrackedBuffer source = trackedBuffers.get(boundEbo);
        if (source != null) return source;
        everConverted = true;
        setState(boundEbo, TRACKED);
        final int size = RENDER_BACKEND.getBufferParameteri(GL15.GL_ELEMENT_ARRAY_BUFFER, GL15.GL_BUFFER_SIZE);
        if (size <= 0) {
            setState(boundEbo, UNTRACKED);
            return null;
        }
        return track(boundEbo, size);
    }

    private static boolean twin(ConvertedDraws.TwinBinding binding, TrackedBuffer source, int type, int sections) {
        final int sectionIndices = sectionIndices(source, type);
        if (sectionIndices == 0) return false;
        final int kind = kind(type);
        Twin twin = source.twins[kind];
        if (twin == null) {
            twin = new Twin(type);
            twin.buffer = RENDER_BACKEND.genBuffers();
            source.twins[kind] = twin;
        }
        ensureShadow(source, GL15.GL_ELEMENT_ARRAY_BUFFER);
        if (twin.sections < sections || twin.sectionIndices != sectionIndices) build(source, twin, Math.max(sections, twin.sections), sectionIndices);
        binding.buffer = twin.buffer;
        binding.stride = sectionIndices;
        return true;
    }

    private static TrackedBuffer track(int buffer, int size) {
        final TrackedBuffer source = new TrackedBuffer(size);
        trackedBuffers.put(buffer, source);
        return source;
    }

    private static void ensureShadow(TrackedBuffer source, int boundTarget) {
        if (source.shadowCurrent) return;
        final ByteBuffer shadow = shadow(source);
        RENDER_BACKEND.getBufferSubData(boundTarget, 0L, shadow);
        GLSMDraws.convertReadbackBytes += source.size;
        source.shadowCurrent = true;
        source.generation++;
    }

    private static ByteBuffer shadow(TrackedBuffer source) {
        ByteBuffer shadow = source.shadow;
        if (shadow == null || shadow.capacity() < source.size) {
            if (shadow != null) memFree(shadow);
            shadow = memAlloc(Math.max(source.size, 1));
            source.shadow = shadow;
        }
        shadow.clear().limit(source.size);
        return shadow;
    }

    private static void invalidateShadow(TrackedBuffer source) {
        source.shadowCurrent = false;
        source.generation++;
        for (Twin twin : source.twins) {
            if (twin != null) twin.sections = 0;
        }
    }

    private static void build(TrackedBuffer source, Twin twin, int sections, int sectionIndices) {
        RENDER_BACKEND.namedBufferData(twin.buffer, (long) sections * sectionIndices * GLTypes.sizeBytes(twin.type), GL15.GL_STATIC_DRAW);
        twin.sections = sections;
        twin.sectionIndices = sectionIndices;
        for (int phase = 0; phase < sections; phase++) convertSection(source, twin, phase, 0L, sectionIndices);
    }

    static synchronized boolean indirectTwins(GLContextState glCtx, int boundEbo, int type, long indirect, int drawcount, int step) {
        final int buffer = glCtx.boundOtherBuffers.get(GL40.GL_DRAW_INDIRECT_BUFFER);
        if (buffer == 0 || stateKind(buffer) == WRITTEN_UNSEEN) return false;
        final TrackedBuffer elements = trackElements(boundEbo);
        if (elements == null) return false;
        final int sectionIndices = sectionIndices(elements, type);
        if (sectionIndices == 0) return false;
        TrackedBuffer commands = trackedBuffers.get(buffer);
        if (commands == null) {
            setState(buffer, TRACKED);
            final int size = RENDER_BACKEND.getBufferParameteri(GL40.GL_DRAW_INDIRECT_BUFFER, GL15.GL_BUFFER_SIZE);
            if (size <= 0) {
                setState(buffer, UNTRACKED);
                return false;
            }
            commands = track(buffer, size);
        }
        commands.holdsCommands = true;
        if (indirect < 0 || indirect + (long) (drawcount - 1) * step + COMMAND_BYTES > commands.size) return false;
        ensureShadow(commands, GL40.GL_DRAW_INDIRECT_BUFFER);
        final int first = (int) (indirect % step);
        if (!commands.commandTwinBuilt || commands.cachedEbo != boundEbo || commands.cachedSectionIndices != sectionIndices || commands.cachedGeneration != commands.generation
            || commands.cachedStep != step || commands.cachedFirst != first) {
            buildCommandTwin(glCtx, buffer, commands, sectionIndices, step, first);
            commands.cachedEbo = boundEbo;
            commands.cachedSectionIndices = sectionIndices;
            commands.cachedGeneration = commands.generation;
            commands.cachedStep = step;
            commands.cachedFirst = first;
            commands.commandTwinBuilt = true;
        }
        final ConvertedDraws.TwinBinding binding = glCtx.convertedDraws.twin;
        if (!twin(binding, elements, type, commands.cachedSections)) return false;
        binding.commandBuffer = commands.commandTwin;
        return true;
    }

    private static void buildCommandTwin(GLContextState glCtx, int buffer, TrackedBuffer commands, int sectionIndices, int step, int first) {
        final boolean temporary = commands.size > SCRATCH_CAP_BYTES;
        final ByteBuffer dst = temporary ? memAlloc(commands.size) : scratch(commands.size);
        try {
            final long base = memAddress0(dst);
            memCopy(memAddress0(commands.shadow), base, commands.size);
            int sections = 1;
            for (long command = base + first, last = base + commands.size - COMMAND_BYTES; command <= last; command += step) {
                final long firstIndex = memGetInt(command + FIRST_INDEX) & 0xFFFFFFFFL;
                memPutInt(command + FIRST_INDEX, (int) sectionIndex(firstIndex, sectionIndices));
                if (memGetInt(command) != 0 && memGetInt(command + INSTANCE_COUNT) != 0) sections = Math.max(sections, phase(firstIndex) + 1);
            }
            if (commands.commandTwin == 0) commands.commandTwin = RENDER_BACKEND.genBuffers();
            GLSMBuffers.bindBufferInternal(glCtx, GL40.GL_DRAW_INDIRECT_BUFFER, commands.commandTwin);
            try {
                RENDER_BACKEND.bufferData(GL40.GL_DRAW_INDIRECT_BUFFER, dst, GL15.GL_STATIC_DRAW);
            } finally {
                GLSMBuffers.bindBufferInternal(glCtx, GL40.GL_DRAW_INDIRECT_BUFFER, buffer);
            }
            commands.cachedSections = sections;
        } finally {
            if (temporary) memFree(dst);
        }
    }

    private static ByteBuffer scratch(int size) {
        ByteBuffer buffer = scratch;
        if (buffer == null || buffer.capacity() < size) {
            final int capacity = Math.min(SCRATCH_CAP_BYTES, Math.max(size, buffer == null ? 0 : buffer.capacity() * 2));
            if (buffer != null) memFree(buffer);
            buffer = memAlloc(Math.max(capacity, 1));
            scratch = buffer;
        }
        buffer.clear().limit(size);
        return buffer;
    }

    private static boolean writesUntracked(int buffer) {
        final AtomicIntegerArray page = page(buffer);
        if (page == null) return true;
        final int slot = buffer & PAGE_MASK;
        final int state = page.get(slot);
        final int kind = state & KIND_MASK;
        return kind == UNTRACKED || kind == WRITTEN_UNSEEN || kind == EMPTY_STORE && page.compareAndSet(slot, state, state & ~KIND_MASK);
    }

    // Call after the backend write: a twin rebuilt in between keeps the old contents.
    static void onWrite(int buffer) {
        if (!ENABLED || buffer == 0 || writesUntracked(buffer)) return;
        invalidate(buffer);
    }

    static void onWrite(int buffer, long offset, long src, long size) {
        if (!ENABLED || buffer == 0 || writesUntracked(buffer)) return;
        write(buffer, offset, src, size);
    }

    static void onRespecify(int buffer, int target, long src, long size) {
        if (!ENABLED || buffer == 0) return;
        final boolean indices = target == GL15.GL_ELEMENT_ARRAY_BUFFER && everConverted && src != 0L && size > 0;
        if (target != GL40.GL_DRAW_INDIRECT_BUFFER && !indices && respecifiesUntracked(buffer, src == 0L && size > 0)) return;
        respecify(buffer, target, src, size);
    }

    private static boolean respecifiesUntracked(int buffer, boolean undefined) {
        final AtomicIntegerArray page = page(buffer);
        if (page == null) return !undefined;
        final int slot = buffer & PAGE_MASK;
        final int state = page.get(slot);
        if ((state & MAPPED) != 0 || state == TRACKED) return false;
        if (state == WRITTEN_UNSEEN) return true;
        final int next = undefined ? EMPTY_STORE : UNTRACKED;
        return state == next || page.compareAndSet(slot, state, next);
    }

    private static synchronized void invalidate(int buffer) {
        defined(buffer);
        final TrackedBuffer source = trackedBuffers.get(buffer);
        if (source != null && source.shadowCurrent) invalidateShadow(source);
    }

    private static synchronized void respecify(int buffer, int target, long src, long size) {
        releaseMapping(buffer);
        TrackedBuffer source = trackedBuffers.get(buffer);
        if (source == null) {
            if (stateKind(buffer) == WRITTEN_UNSEEN) return;
            if (src == 0L && size > 0) {
                setState(buffer, EMPTY_STORE);
            } else {
                defined(buffer);
            }
            final boolean indices = target == GL15.GL_ELEMENT_ARRAY_BUFFER;
            if (!indices && target != GL40.GL_DRAW_INDIRECT_BUFFER || src == 0L || size <= 0 || size > Integer.MAX_VALUE) return;
            setState(buffer, TRACKED);
            source = track(buffer, (int) size);
            source.holdsCommands = !indices;
            source.keepShadow = indices;
        }
        if (size < 0 || size > Integer.MAX_VALUE) {
            freeTracked(trackedBuffers.remove(buffer));
            setState(buffer, UNTRACKED);
            return;
        }
        source.size = (int) size;
        source.generation++;
        if (!source.keepsShadow()) {
            source.shadowCurrent = false;
            return;
        }
        final ByteBuffer shadow = shadow(source);
        if (src != 0L) memCopy(src, memAddress0(shadow), size);
        source.shadowCurrent = true;
        for (Twin twin : source.twins) {
            if (twin == null || twin.sections == 0) continue;
            final int sectionIndices = sectionIndices(source, twin.type);
            if (sectionIndices == 0) {
                twin.sections = 0;
            } else if (src != 0L) {
                build(source, twin, twin.sections, sectionIndices);
            } else {
                reallocate(twin, sectionIndices);
            }
        }
    }

    private static void reallocate(Twin twin, int sectionIndices) {
        RENDER_BACKEND.namedBufferData(twin.buffer, (long) twin.sections * sectionIndices * GLTypes.sizeBytes(twin.type), GL15.GL_STATIC_DRAW);
        twin.sectionIndices = sectionIndices;
    }

    private static synchronized void write(int buffer, long offset, long src, long size) {
        defined(buffer);
        final TrackedBuffer source = trackedBuffers.get(buffer);
        if (source == null || !source.shadowCurrent) return;
        if (src == 0L || offset < 0 || size < 0 || offset + size > source.size) {
            invalidateShadow(source);
            return;
        }
        if (size == 0) return;
        memCopy(src, memAddress0(source.shadow) + offset, size);
        source.generation++;
        refresh(source, offset, size);
    }

    private static void refresh(TrackedBuffer source, long offset, long size) {
        for (int kind = 0; kind < KINDS; kind++) {
            final Twin twin = source.twins[kind];
            if (twin == null || twin.sections == 0) continue;
            final int indexSize = GLTypes.sizeBytes(twin.type);
            final long first = offset / indexSize;
            final long end = Math.min((offset + size + indexSize - 1) / indexSize, twin.sectionIndices);
            if (first >= end) continue;
            for (int phase = 0; phase < twin.sections; phase++) convertSection(source, twin, phase, first, end);
        }
    }

    private static long tailStart(int phase, int sectionIndices) {
        return sectionIndices <= phase ? sectionIndices : phase + (long) (sectionIndices - phase) / PHASES * PHASES;
    }

    private static long triangleStart(long index, int phase, int sectionIndices) {
        if (index <= phase || index >= tailStart(phase, sectionIndices)) return index;
        return phase + (index - phase) / PHASES * PHASES;
    }

    private static long triangleEnd(long index, int phase, int sectionIndices) {
        if (index <= phase || index >= tailStart(phase, sectionIndices)) return index;
        return phase + (index - phase + PHASES - 1) / PHASES * PHASES;
    }

    private static void convertSection(TrackedBuffer source, Twin twin, int phase, long first, long end) {
        final int indexSize = GLTypes.sizeBytes(twin.type);
        final int sectionIndices = twin.sectionIndices;
        final long hi = triangleEnd(end, phase, sectionIndices);
        long lo = triangleStart(first, phase, sectionIndices);
        while (lo < hi) {
            final long next = Math.min(hi, triangleStart(lo + CONVERT_CHUNK_INDICES, phase, sectionIndices));
            final int count = (int) (next - lo);
            final ByteBuffer dst = scratch(count * indexSize);
            PrimitiveConverter.rotateTrianglesFromPhase(EMULATED_CONVENTION, FIXED_PROVOKING_VERTEX, memAddress0(source.shadow) + lo * indexSize, memAddress0(dst),
                twin.type, count, lo < phase ? (int) (phase - lo) : 0);
            RENDER_BACKEND.namedBufferSubData(twin.buffer, ((long) phase * sectionIndices + lo) * indexSize, dst);
            GLSMDraws.convertRotatedBytes += (long) count * indexSize;
            lo = next;
        }
    }

    // Call after the backend copy.
    static void onCopy(GLContextState glCtx, int srcBuffer, long srcOffset, int dstBuffer, long dstOffset, long size) {
        if (!ENABLED || dstBuffer == 0) return;
        final int kind = stateKind(dstBuffer);
        if (kind == UNTRACKED || kind == WRITTEN_UNSEEN) return;
        copy(glCtx, srcBuffer, srcOffset, dstBuffer, dstOffset, size);
    }

    private static synchronized void copy(GLContextState glCtx, int srcBuffer, long srcOffset, int dstBuffer, long dstOffset, long size) {
        if (size == 0) return;
        final TrackedBuffer src = srcBuffer == 0 ? null : trackedBuffers.get(srcBuffer);
        TrackedBuffer dst = trackedBuffers.get(dstBuffer);
        if (dst == null) {
            final boolean adoptable = src != null && src.shadowCurrent && src.hasTwin();
            if (adoptable && swapKind(dstBuffer, EMPTY_STORE, TRACKED)) {
                dst = trackEmptyStore(glCtx, dstBuffer);
            } else {
                defined(dstBuffer);
            }
        }
        if (dst == null || !dst.shadowCurrent) return;
        long from = srcBuffer == 0 ? 0L : mappedAddress(writeMappings.get(srcBuffer), srcOffset, size);
        if (from == 0L && src != null && src.shadowCurrent && srcOffset >= 0 && srcOffset + size <= src.size) from = memAddress0(src.shadow) + srcOffset;
        if (from == 0L || dstOffset < 0 || size <= 0 || dstOffset + size > dst.size) {
            invalidateShadow(dst);
            return;
        }
        memCopy(from, memAddress0(dst.shadow) + dstOffset, size);
        dst.generation++;
        refresh(dst, dstOffset, size);
    }

    private static boolean defined(int buffer) {
        return swapKind(buffer, EMPTY_STORE, UNTRACKED);
    }

    private static TrackedBuffer trackEmptyStore(GLContextState glCtx, int buffer) {
        final int size = bufferSize(glCtx, buffer);
        if (size <= 0) {
            setState(buffer, UNTRACKED);
            return null;
        }
        final TrackedBuffer source = track(buffer, size);
        memSet(shadow(source), 0);
        source.shadowCurrent = true;
        return source;
    }

    private static long mappedAddress(long[] mapping, long offset, long size) {
        if (mapping == null) return 0L;
        final long start = mapping[MAP_OFFSET];
        if (offset < start || offset + size > start + mapping[MAP_LENGTH]) return 0L;
        return mapping[MAP_ADDRESS] + (offset - start);
    }

    static void onWriteMap(int buffer, long address, long offset, long length, int access) {
        if (!ENABLED || buffer == 0 || address == 0L) return;
        recordMapping(buffer, address, offset, length, access);
    }

    private static synchronized void recordMapping(int buffer, long address, long offset, long length, int access) {
        defined(buffer);
        long[] mapping = writeMappings.get(buffer);
        if (mapping == null) {
            mapping = freeMappings.isEmpty() ? new long[MAP_LONGS] : freeMappings.pop();
            writeMappings.put(buffer, mapping);
            setMapped(buffer, true);
        }
        mapping[MAP_ADDRESS] = address;
        mapping[MAP_OFFSET] = offset;
        mapping[MAP_LENGTH] = length;
        mapping[MAP_ACCESS] = access;
    }

    static void onFlush(int buffer, long offset, long length) {
        if (!ENABLED || buffer == 0 || writesUntracked(buffer)) return;
        flush(buffer, offset, length);
    }

    private static synchronized void flush(int buffer, long offset, long length) {
        final long[] mapping = writeMappings.get(buffer);
        if (mapping == null) return;
        final boolean inside = offset >= 0 && offset + length <= mapping[MAP_LENGTH];
        write(buffer, mapping[MAP_OFFSET] + offset, inside ? mapping[MAP_ADDRESS] + offset : 0L, length);
    }

    // Call before the backend unmap: the written bytes are unreadable afterwards.
    static void onUnmap(int buffer) {
        if (!ENABLED || buffer == 0 || (state(buffer) & MAPPED) == 0) return;
        unmap(buffer);
    }

    private static synchronized void unmap(int buffer) {
        final long[] mapping = writeMappings.get(buffer);
        if (mapping == null) return;
        if ((mapping[MAP_ACCESS] & GL30.GL_MAP_FLUSH_EXPLICIT_BIT) == 0) write(buffer, mapping[MAP_OFFSET], mapping[MAP_ADDRESS], mapping[MAP_LENGTH]);
        releaseMapping(buffer);
    }

    private static void releaseMapping(int buffer) {
        final long[] mapping = writeMappings.remove(buffer);
        if (mapping == null) return;
        freeMappings.push(mapping);
        setMapped(buffer, false);
    }

    static void onGpuWritable(int buffer) {
        if (!ENABLED || buffer == 0 || stateKind(buffer) == WRITTEN_UNSEEN) return;
        markWrittenUnseen(buffer);
    }

    static void onIndexedBind(int target, int buffer) {
        if (!ENABLED || buffer == 0) return;
        if (target != GL43.GL_SHADER_STORAGE_BUFFER && target != GL30.GL_TRANSFORM_FEEDBACK_BUFFER && target != GL42.GL_ATOMIC_COUNTER_BUFFER) return;
        if (stateKind(buffer) != WRITTEN_UNSEEN) markWrittenUnseen(buffer);
    }

    private static synchronized void markWrittenUnseen(int buffer) {
        if (stateKind(buffer) == WRITTEN_UNSEEN) return;
        setState(buffer, WRITTEN_UNSEEN);
        freeTracked(trackedBuffers.remove(buffer));
    }

    static void onDelete(int buffer) {
        if (!ENABLED || buffer == 0 || state(buffer) == UNTRACKED) return;
        forget(buffer);
    }

    private static synchronized void forget(int buffer) {
        releaseMapping(buffer);
        freeTracked(trackedBuffers.remove(buffer));
        setState(buffer, UNTRACKED);
    }

    private static void freeTracked(TrackedBuffer source) {
        if (source == null) return;
        for (Twin twin : source.twins) {
            if (twin != null) RENDER_BACKEND.deleteBuffers(twin.buffer);
        }
        if (source.commandTwin != 0) RENDER_BACKEND.deleteBuffers(source.commandTwin);
        if (source.shadow != null) memFree(source.shadow);
    }
}
