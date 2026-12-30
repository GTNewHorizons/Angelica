package com.gtnewhorizons.angelica.vulkan.memory;

public interface Memory {

    Allocations.Buffer allocate(long size, MemoryClass memClass);

    void free(Allocations.Buffer buffer);

    long createTexelView(long buffer, int format, int usage, long offset, long range);

    void destroyTexelView(long view);
}
