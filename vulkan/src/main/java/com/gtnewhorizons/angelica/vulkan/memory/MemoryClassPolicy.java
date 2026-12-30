package com.gtnewhorizons.angelica.vulkan.memory;

import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL30;
import org.lwjgl.opengl.GL44;
import org.lwjgl.util.vma.Vma;
import org.lwjgl.util.vma.VmaAllocationCreateInfo;
import org.lwjgl.vulkan.VK10;

public final class MemoryClassPolicy {

    private static final int MAP_BITS = GL30.GL_MAP_READ_BIT | GL30.GL_MAP_WRITE_BIT | GL44.GL_MAP_PERSISTENT_BIT;

    private final boolean rebar;
    private final VmaAllocationCreateInfo[] createInfos = new VmaAllocationCreateInfo[MemoryClass.values().length];

    public MemoryClassPolicy(boolean rebar) {
        this.rebar = rebar;
        for (MemoryClass memClass : MemoryClass.values()) {
            createInfos[memClass.ordinal()] = createInfo(rebar, memClass);
        }
    }

    public static MemoryClass forBufferData(int usage) {
        return switch (usage) {
            case GL15.GL_STREAM_DRAW, GL15.GL_DYNAMIC_DRAW -> MemoryClass.HOST;
            case GL15.GL_STREAM_READ, GL15.GL_STATIC_READ, GL15.GL_DYNAMIC_READ -> MemoryClass.READBACK;
            default -> MemoryClass.DEVICE;
        };
    }

    public static MemoryClass forBufferStorage(int flags) {
        if ((flags & MAP_BITS) == 0) return MemoryClass.DEVICE;
        return (flags & GL30.GL_MAP_READ_BIT) != 0 ? MemoryClass.READBACK : MemoryClass.HOST;
    }

    boolean isMapped(MemoryClass memClass) {
        return rebar || memClass != MemoryClass.DEVICE;
    }

    VmaAllocationCreateInfo createInfo(MemoryClass memClass) {
        return createInfos[memClass.ordinal()];
    }

    private static VmaAllocationCreateInfo createInfo(boolean rebar, MemoryClass memClass) {
        final VmaAllocationCreateInfo info = VmaAllocationCreateInfo.create();
        if (!rebar && memClass == MemoryClass.DEVICE) return info.usage(Vma.VMA_MEMORY_USAGE_AUTO_PREFER_DEVICE);
        info.requiredFlags(VK10.VK_MEMORY_PROPERTY_HOST_VISIBLE_BIT | VK10.VK_MEMORY_PROPERTY_HOST_COHERENT_BIT);
        return switch (memClass) {
            case DEVICE, HOST, STAGING, UNIFORMS -> info
                .usage(rebar || memClass == MemoryClass.UNIFORMS ? Vma.VMA_MEMORY_USAGE_AUTO_PREFER_DEVICE : Vma.VMA_MEMORY_USAGE_AUTO_PREFER_HOST)
                .flags(Vma.VMA_ALLOCATION_CREATE_HOST_ACCESS_SEQUENTIAL_WRITE_BIT | Vma.VMA_ALLOCATION_CREATE_MAPPED_BIT);
            case READBACK -> info
                .usage(Vma.VMA_MEMORY_USAGE_AUTO)
                .flags(Vma.VMA_ALLOCATION_CREATE_HOST_ACCESS_RANDOM_BIT | Vma.VMA_ALLOCATION_CREATE_MAPPED_BIT);
        };
    }
}
