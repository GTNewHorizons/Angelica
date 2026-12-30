package com.gtnewhorizons.angelica.vulkan.gl;

import com.gtnewhorizons.angelica.vulkan.frame.Recorder;
import com.gtnewhorizons.angelica.vulkan.resource.BufferObject;
import com.gtnewhorizons.angelica.vulkan.resource.BufferVersion;
import com.gtnewhorizons.angelica.vulkan.sync.ResourceAccessTracker;
import org.jetbrains.annotations.Nullable;

import java.util.Arrays;

final class BoundBuffers {

    private static final int NO_SLOT = -1;

    private BufferObject[] buffers = new BufferObject[4];
    private BufferVersion[] versions = new BufferVersion[4];
    private long[] stages = new long[4];
    private long[] access = new long[4];
    private boolean[] written = new boolean[4];
    private int count;
    private boolean anyShaderWritten;

    private int[] slots = new int[8];
    private long[] offsets = new long[8];
    private long[] bounds = new long[8];
    private int[] sizes = new int[8];
    private boolean[] writable = new boolean[8];
    private int elements;

    private int lastCount;
    private int lastElements;
    private boolean moved;

    void begin() {
        lastCount = count;
        lastElements = elements;
        moved = false;
        count = 0;
        elements = 0;
        anyShaderWritten = false;
    }

    boolean end() {
        if (count < lastCount) {
            Arrays.fill(buffers, count, lastCount, null);
            Arrays.fill(versions, count, lastCount, null);
        }
        lastCount = 0;
        return moved || elements != lastElements;
    }

    void bind(@Nullable BufferObject buffer, long offset, long boundSize, int size, long shaderStages, long shaderAccess, boolean write) {
        final int e = elements;
        if (e == slots.length) {
            slots = Arrays.copyOf(slots, e * 2);
            offsets = Arrays.copyOf(offsets, e * 2);
            bounds = Arrays.copyOf(bounds, e * 2);
            sizes = Arrays.copyOf(sizes, e * 2);
            writable = Arrays.copyOf(writable, e * 2);
        }
        final int slot = buffer == null ? NO_SLOT : slot(buffer, null, shaderStages, shaderAccess, write);
        moved |= e >= lastElements || slots[e] != slot || offsets[e] != offset || bounds[e] != boundSize || sizes[e] != size || writable[e] != write;
        slots[e] = slot;
        offsets[e] = offset;
        bounds[e] = boundSize;
        sizes[e] = size;
        writable[e] = write;
        elements = e + 1;
    }

    void use(BufferVersion version, long commandStages, long commandAccess) {
        slot(null, version, commandStages, commandAccess, false);
    }

    void track(Recorder r) {
        anyShaderWritten = false;
        for (int i = 0; i < count; i++) {
            track(r, versions[i], false);
        }
    }

    private int slot(@Nullable BufferObject buffer, @Nullable BufferVersion version, long moreStages, long moreAccess, boolean write) {
        for (int i = 0; i < count; i++) {
            if (buffer != null ? buffers[i] != buffer : versions[i] != version) continue;
            stages[i] |= moreStages;
            access[i] |= moreAccess;
            written[i] |= write;
            return i;
        }
        if (count == buffers.length) {
            buffers = Arrays.copyOf(buffers, count * 2);
            versions = Arrays.copyOf(versions, count * 2);
            stages = Arrays.copyOf(stages, count * 2);
            access = Arrays.copyOf(access, count * 2);
            written = Arrays.copyOf(written, count * 2);
        }
        if (count >= lastCount || (buffer == null ? versions[count] != version : buffers[count] != buffer)) {
            buffers[count] = buffer;
            versions[count] = version;
            moved = true;
        }
        stages[count] = moreStages;
        access[count] = moreAccess;
        written[count] = write;
        return count++;
    }

    boolean mark(Recorder r) {
        boolean replaced = false;
        anyShaderWritten = false;
        for (int i = 0; i < count; i++) {
            final boolean write = written[i];
            final BufferVersion v = write ? buffers[i].shaderWrite(r) : buffers[i].read(r);
            if (v != null) track(r, v, write);
            if (v == versions[i]) continue;
            versions[i] = v;
            replaced = true;
        }
        return replaced;
    }

    private void track(Recorder r, BufferVersion v, boolean write) {
        if (!v.isShaderWritten()) return;
        anyShaderWritten = true;
        if (!write && !r.isAlone() && !r.commands().storage().isTracked(v)) r.commands().storage().adopt(v);
    }

    @Nullable BufferVersion version(int element) {
        final int slot = slots[element];
        final BufferVersion v = slot == NO_SLOT ? null : versions[slot];
        return v == null || offsets[element] >= v.size() ? null : v;
    }

    long offset(int element) {
        return offsets[element];
    }

    long range(int element, long limit) {
        final long available = Math.min(limit, version(element).size() - offsets[element]);
        return bounds[element] == 0L ? available : Math.min(bounds[element], available);
    }

    int size(int element) {
        return sizes[element];
    }

    boolean isWritable(int element) {
        return writable[element];
    }

    int missing(boolean write) {
        int largest = 0;
        for (int i = 0; i < elements; i++) {
            if (writable[i] == write && version(i) == null) largest = Math.max(largest, Math.max(1, sizes[i]));
        }
        return largest;
    }

    boolean wouldBarrier(ResourceAccessTracker storage, long scope) {
        if (!anyShaderWritten) return false;
        for (int i = 0; i < count; i++) {
            if (versions[i] != null && versions[i].isShaderWritten() && storage.wouldBarrier(versions[i], stages[i], access[i], written[i], scope)) return true;
        }
        return false;
    }

    void access(ResourceAccessTracker storage) {
        if (!anyShaderWritten) return;
        for (int i = 0; i < count; i++) {
            if (versions[i] != null) storage.access(versions[i], stages[i], access[i], written[i], ResourceAccessTracker.NO_SCOPE);
        }
    }

    void recorded(ResourceAccessTracker storage, long scope) {
        if (!anyShaderWritten) return;
        for (int i = 0; i < count; i++) {
            final BufferVersion v = versions[i];
            if (v != null) storage.recorded(v, stages[i], written[i], v.isShaderWritten(), scope);
        }
    }
}
