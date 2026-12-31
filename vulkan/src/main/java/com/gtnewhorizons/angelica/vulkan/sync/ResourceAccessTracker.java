package com.gtnewhorizons.angelica.vulkan.sync;

import it.unimi.dsi.fastutil.objects.Reference2IntOpenHashMap;
import it.unimi.dsi.fastutil.objects.Reference2ObjectOpenHashMap;
import org.lwjgl.vulkan.VK13;

import java.util.ArrayList;

public final class ResourceAccessTracker {

    public static final long NO_SCOPE = -1L;

    public static final long GRAPHICS_STAGES = VK13.VK_PIPELINE_STAGE_2_VERTEX_ATTRIBUTE_INPUT_BIT | VK13.VK_PIPELINE_STAGE_2_INDEX_INPUT_BIT | VK13.VK_PIPELINE_STAGE_2_DRAW_INDIRECT_BIT | ImageUse.GRAPHICS_SHADER_STAGES;
    public static final long GRAPHICS_ACCESS = VK13.VK_ACCESS_2_VERTEX_ATTRIBUTE_READ_BIT | VK13.VK_ACCESS_2_INDEX_READ_BIT
        | VK13.VK_ACCESS_2_INDIRECT_COMMAND_READ_BIT | VK13.VK_ACCESS_2_UNIFORM_READ_BIT | VK13.VK_ACCESS_2_SHADER_SAMPLED_READ_BIT
        | VK13.VK_ACCESS_2_SHADER_STORAGE_READ_BIT | VK13.VK_ACCESS_2_SHADER_STORAGE_WRITE_BIT;
    private static final long COMMAND_STAGES = GRAPHICS_STAGES | VK13.VK_PIPELINE_STAGE_2_COMPUTE_SHADER_BIT;
    private static final long END_STAGES = VK13.VK_PIPELINE_STAGE_2_ALL_COMMANDS_BIT | VK13.VK_PIPELINE_STAGE_2_HOST_BIT;
    private static final long END_ACCESS = VK13.VK_ACCESS_2_MEMORY_READ_BIT | VK13.VK_ACCESS_2_MEMORY_WRITE_BIT | VK13.VK_ACCESS_2_HOST_READ_BIT;
    private static final long EVERYTHING = ~0L;

    private static final int IMAGE_USED = 1;
    private static final int IMAGE_WRITTEN = 2;

    private static final class Reads {
        long stages;
        long stagesAfter;

        void clear() {
            stages = 0L;
            stagesAfter = 0L;
        }

        boolean precede(long later) {
            return stages == 0L || (ImageUse.reachStages(later) & ~ImageUse.reachStages(stagesAfter)) == 0L;
        }

        void add(Reads other) {
            stagesAfter = stages == 0L ? other.stagesAfter : ImageUse.reachStages(stagesAfter) & ImageUse.reachStages(other.stagesAfter);
            stages |= other.stages;
        }
    }

    private static final class Entry {
        final Reads reads = new Reads();
        final Reads olderReads = new Reads();
        long readScope;
        long writeStages;
        long writeScope;
        long visibleStages;
        long visibleAccess;
        long olderVisibleStages;
        long olderVisibleAccess;

        void reset() {
            writeStages = 0L;
            writeScope = NO_SCOPE;
            visibleStages = 0L;
            visibleAccess = 0L;
            olderVisibleStages = EVERYTHING;
            olderVisibleAccess = EVERYTHING;
            forgetReads();
        }

        void forgetReads() {
            reads.clear();
            olderReads.clear();
            readScope = NO_SCOPE;
        }

        void read(long stages, long scope) {
            if (reads.stages != 0L && !same(readScope, scope)) {
                olderReads.add(reads);
                reads.clear();
            }
            reads.stages |= stages;
            reads.stagesAfter = 0L;
            readScope = scope;
        }

        void makeVisible(long stages, long access) {
            visibleStages |= stages;
            visibleAccess |= access;
        }

        boolean isVisible(long stages, long access) {
            return reaches(visibleStages, visibleAccess, stages, access);
        }
    }

    private final BarrierBatch batch;
    private final Reference2ObjectOpenHashMap<Object, Entry> buffers = new Reference2ObjectOpenHashMap<>();
    private final ArrayList<Entry> entries = new ArrayList<>();
    private int size;
    private int pendingWrites;
    private final Reference2IntOpenHashMap<TrackedImage> scopeImages = new Reference2IntOpenHashMap<>();
    private int scopeImageWrites;
    private long imageScope = NO_SCOPE;
    private long explicitScope = NO_SCOPE;
    private long explicitAccess;

    public ResourceAccessTracker(BarrierBatch batch) {
        this.batch = batch;
    }

    public boolean hasPendingWrites() {
        return pendingWrites > 0 || scopeImageWrites > 0;
    }

    public boolean isTracked(Object buffer) {
        return buffers.containsKey(buffer);
    }

    private boolean waitsForWrite(Entry e, long stages, long access, long scope) {
        if (e.writeStages == 0L) return false;
        if (same(e.writeScope, scope)) return explicitlyOrdered(access, scope) || !reaches(e.olderVisibleStages, e.olderVisibleAccess, stages, access);
        return !e.isVisible(stages, access);
    }

    private boolean waitsForReads(Entry e, long stages, long access, long scope) {
        if (e.reads.stages == 0L) return false;
        return same(e.readScope, scope) ? explicitlyOrdered(access, scope) : !e.reads.precede(stages);
    }

    public boolean wouldBarrier(Object buffer, long stages, long access, boolean write, long scope) {
        final Entry e = buffers.get(buffer);
        if (e == null) return false;
        return waitsForWrite(e, stages, access, scope) || write && (!e.olderReads.precede(stages) || waitsForReads(e, stages, access, scope));
    }

    public void access(Object buffer, long stages, long access, boolean write, long scope) {
        final Entry e = buffers.get(buffer);
        if (e == null) return;
        if (waitsForWrite(e, stages, access, scope)) {
            e.makeVisible(stages, access);
            batch.addMemory(e.writeStages, VK13.VK_ACCESS_2_SHADER_STORAGE_WRITE_BIT, e.visibleStages, e.visibleAccess);
            coverOtherWrites(e);
        }
        if (write && !e.olderReads.precede(stages)) order(e.olderReads, stages);
        if (write && waitsForReads(e, stages, access, scope)) order(e.reads, stages);
    }

    private void coverOtherWrites(Entry e) {
        for (int i = 0; i < size; i++) {
            final Entry other = entries.get(i);
            if (other.writeStages == 0L || (other.writeStages & ~batch.memorySrcStages()) != 0L || !e.isVisible(other.visibleStages, other.visibleAccess)) continue;
            other.makeVisible(e.visibleStages, e.visibleAccess);
        }
    }

    private void order(Reads reads, long stages) {
        batch.addMemory(reads.stages, 0L, stages, 0L);
        reads.stagesAfter |= stages;
    }

    public void recorded(Object buffer, long stages, boolean write, boolean trackRead, long scope) {
        if (!write && !trackRead) return;
        final Entry e = entry(buffer);
        if (write) {
            if (e.writeStages != 0L && same(e.writeScope, scope)) {
                e.writeStages |= stages;
            } else {
                if (e.writeStages == 0L) {
                    pendingWrites++;
                } else {
                    e.olderVisibleStages = e.visibleStages;
                    e.olderVisibleAccess = e.visibleAccess;
                }
                e.writeStages = stages;
                e.writeScope = scope;
            }
            e.visibleStages = 0L;
            e.visibleAccess = 0L;
            if (scope == NO_SCOPE && e.reads.precede(stages) && e.olderReads.precede(stages)) e.forgetReads();
        } else {
            e.read(stages, scope);
        }
    }

    public void adopt(Object buffer) {
        final Reads older = entry(buffer).olderReads;
        older.stages |= COMMAND_STAGES;
        older.stagesAfter = 0L;
    }

    private Entry entry(Object buffer) {
        Entry e = buffers.get(buffer);
        if (e == null) {
            if (size == entries.size()) entries.add(new Entry());
            e = entries.get(size++);
            e.reset();
            buffers.put(buffer, e);
        }
        return e;
    }

    public void imageUsed(TrackedImage image, boolean write, long scope) {
        if (imageScope != scope) {
            clearImages();
            imageScope = scope;
        }
        final int before = scopeImages.getInt(image);
        final int after = before | (write ? IMAGE_USED | IMAGE_WRITTEN : IMAGE_USED);
        if ((after & ~before & IMAGE_WRITTEN) != 0) scopeImageWrites++;
        if (after != before) scopeImages.put(image, after);
    }

    public boolean explicitlyOrdered(TrackedImage image, ImageUse use, long scope) {
        if (imageScope != scope || !explicitlyOrdered(use.access(), scope)) return false;
        return (scopeImages.getInt(image) & (use.writes() ? IMAGE_USED : IMAGE_WRITTEN)) != 0;
    }

    private boolean explicitlyOrdered(long access, long scope) {
        return scope != NO_SCOPE && explicitScope == scope && (ImageUse.reachAccess(explicitAccess) & access) != 0L;
    }

    public void explicitBarrier(int barriers, long openScope) {
        final long access = MemoryBarrierMap.access(barriers);
        explicitAccess = explicitScope == openScope ? explicitAccess | access : access;
        explicitScope = openScope;
    }

    public void beforeScopeBegin() {
        if (pendingWrites == 0) return;
        long src = 0L;
        long dstStages = 0L;
        long dstAccess = 0L;
        for (int i = 0; i < size; i++) {
            final Entry e = entries.get(i);
            if (e.writeStages == 0L || e.isVisible(GRAPHICS_STAGES, GRAPHICS_ACCESS)) continue;
            src |= e.writeStages;
            e.makeVisible(GRAPHICS_STAGES, GRAPHICS_ACCESS);
            dstStages |= e.visibleStages;
            dstAccess |= e.visibleAccess;
        }
        if (src == 0L) return;
        for (int i = 0; i < size; i++) {
            final Entry e = entries.get(i);
            src |= e.reads.stages | e.olderReads.stages;
            e.reads.stagesAfter |= GRAPHICS_STAGES;
            e.olderReads.stagesAfter |= GRAPHICS_STAGES;
        }
        batch.addMemory(src, VK13.VK_ACCESS_2_SHADER_STORAGE_WRITE_BIT, dstStages, dstAccess);
    }

    public void scopeEnded(long scope) {
        if (imageScope == scope) {
            clearImages();
            imageScope = NO_SCOPE;
        }
        if (explicitScope == scope) explicitScope = NO_SCOPE;
    }

    public void endCommandBuffer() {
        long src = 0L;
        long srcAccess = 0L;
        for (int i = 0; i < size; i++) {
            final Entry e = entries.get(i);
            if (e.writeStages != 0L) {
                src |= e.writeStages;
                srcAccess = VK13.VK_ACCESS_2_SHADER_STORAGE_WRITE_BIT;
            }
            src |= e.reads.stages | e.olderReads.stages;
        }
        reset();
        if (src != 0L) batch.addMemory(src, srcAccess, END_STAGES, END_ACCESS);
    }

    public void reset() {
        buffers.clear();
        size = 0;
        pendingWrites = 0;
        clearImages();
        imageScope = NO_SCOPE;
        explicitScope = NO_SCOPE;
    }

    private void clearImages() {
        scopeImages.clear();
        scopeImageWrites = 0;
    }

    private static boolean same(long a, long b) {
        return a == b && a >= 0L;
    }

    private static boolean reaches(long fromStages, long fromAccess, long stages, long access) {
        return (ImageUse.reachStages(stages) & ~ImageUse.reachStages(fromStages)) == 0L && (ImageUse.reachAccess(access) & ~ImageUse.reachAccess(fromAccess)) == 0L;
    }
}
