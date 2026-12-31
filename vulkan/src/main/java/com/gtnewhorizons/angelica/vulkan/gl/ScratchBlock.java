package com.gtnewhorizons.angelica.vulkan.gl;

import com.gtnewhorizons.angelica.vulkan.memory.Destroyable;
import org.lwjgl.system.MemoryUtil;

final class ScratchBlock implements Destroyable {

    private long address;
    private long capacity;

    long reserve(long bytes) {
        if (bytes > capacity) {
            destroy();
            address = MemoryUtil.nmemAllocChecked(bytes);
            capacity = bytes;
        }
        return address;
    }

    void trim(long kept) {
        if (capacity > kept) destroy();
    }

    @Override
    public void destroy() {
        MemoryUtil.nmemFree(address);
        address = 0L;
        capacity = 0L;
    }
}
