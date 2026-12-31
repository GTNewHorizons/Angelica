package com.gtnewhorizons.angelica.vulkan.memory;

import com.gtnewhorizons.angelica.vulkan.device.DeviceFeature;
import com.gtnewhorizons.angelica.vulkan.device.Vk;
import com.gtnewhorizons.angelica.vulkan.device.VulkanDevice;
import com.gtnewhorizons.angelica.vulkan.device.VulkanException;
import org.lwjgl.PointerBuffer;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.util.vma.Vma;
import org.lwjgl.util.vma.VmaAllocationInfo;
import org.lwjgl.util.vma.VmaBudget;
import org.lwjgl.vulkan.VK10;
import org.lwjgl.vulkan.VkBufferCreateInfo;
import org.lwjgl.vulkan.VkBufferUsageFlags2CreateInfoKHR;
import org.lwjgl.vulkan.VkBufferViewCreateInfo;
import org.lwjgl.vulkan.VkDevice;

import java.nio.IntBuffer;
import java.nio.LongBuffer;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicLongArray;

public final class Allocations implements Memory {

    private static final int GL_BUFFER_USAGE = VK10.VK_BUFFER_USAGE_VERTEX_BUFFER_BIT | VK10.VK_BUFFER_USAGE_INDEX_BUFFER_BIT | VK10.VK_BUFFER_USAGE_UNIFORM_BUFFER_BIT
        | VK10.VK_BUFFER_USAGE_STORAGE_BUFFER_BIT | VK10.VK_BUFFER_USAGE_UNIFORM_TEXEL_BUFFER_BIT | VK10.VK_BUFFER_USAGE_STORAGE_TEXEL_BUFFER_BIT
        | VK10.VK_BUFFER_USAGE_INDIRECT_BUFFER_BIT | VK10.VK_BUFFER_USAGE_TRANSFER_SRC_BIT | VK10.VK_BUFFER_USAGE_TRANSFER_DST_BIT;

    public record Buffer(long handle, long allocation, long mapped, long size, MemoryClass memClass, int propertyFlags) {

        public boolean deviceLocal() {
            return (propertyFlags & VK10.VK_MEMORY_PROPERTY_DEVICE_LOCAL_BIT) != 0;
        }

        public boolean isCpuReadable() {
            return mapped != 0L && (propertyFlags & VK10.VK_MEMORY_PROPERTY_HOST_CACHED_BIT) != 0;
        }
    }

    public record Budget(long used, long allowed) {}

    private final long allocator;
    private final VkDevice device;
    private final boolean oneUsageViews;
    private final MemoryClassPolicy policy;
    private final int heaps;
    private final int reportedHeap;
    private final long maxBufferBytes;
    private final AtomicLongArray bytes = new AtomicLongArray(MemoryClass.values().length);
    private final AtomicLong hostDeviceLocalBytes = new AtomicLong();

    public Allocations(VulkanDevice device) {
        this.policy = new MemoryClassPolicy(device.caps().rebar());
        this.allocator = device.allocator();
        this.device = device.handle();
        this.oneUsageViews = device.caps().has(DeviceFeature.MAINTENANCE_5);
        this.maxBufferBytes = maxBufferBytes(device.caps().limits().maxBufferSize());
        this.heaps = device.caps().device().heaps().size();
        this.reportedHeap = device.caps().device().largestDeviceLocalHeapIndex();
    }

    static long maxBufferBytes(long deviceLimit) {
        return Math.min(deviceLimit, 0xFFFFFFFFL);
    }

    static MemoryClass countedAs(MemoryClass memClass, boolean deviceLocal) {
        return memClass == MemoryClass.DEVICE && !deviceLocal ? MemoryClass.HOST : memClass;
    }

    @Override
    public Buffer allocate(long size, MemoryClass memClass) {
        if (size <= 0L) throw new IllegalArgumentException("buffer size " + size);
        if (size > maxBufferBytes) throw new VulkanException("buffer of " + size + " bytes, the limit is " + maxBufferBytes, VK10.VK_ERROR_OUT_OF_DEVICE_MEMORY);
        try (MemoryStack stack = MemoryStack.stackPush()) {
            // Metal on macOS 26 drops the last 16 bit index if the size is not a multiple of 4
            final long whole = Math.min(size + 3L & ~3L, maxBufferBytes);
            final VkBufferCreateInfo info = VkBufferCreateInfo.calloc(stack).sType$Default().size(whole).usage(GL_BUFFER_USAGE).sharingMode(VK10.VK_SHARING_MODE_EXCLUSIVE);
            final LongBuffer pBuffer = stack.mallocLong(1);
            final PointerBuffer pAllocation = stack.mallocPointer(1);
            final VmaAllocationInfo allocated = VmaAllocationInfo.calloc(stack);
            final int result = Vma.vmaCreateBuffer(allocator, info, policy.createInfo(memClass), pBuffer, pAllocation, allocated);
            if (result < VK10.VK_SUCCESS) Vk.check(result, "vmaCreateBuffer(" + memClass + ", " + size + " bytes)");
            final long handle = pBuffer.get(0);
            final long allocation = pAllocation.get(0);
            final IntBuffer flags = stack.mallocInt(1);
            Vma.vmaGetAllocationMemoryProperties(allocator, allocation, flags);
            final long mapped = allocated.pMappedData();
            if (policy.isMapped(memClass) && mapped == 0L) {
                Vma.vmaDestroyBuffer(allocator, handle, allocation);
                throw new IllegalStateException("VMA returned an unmapped " + memClass + " allocation");
            }
            final Buffer buffer = new Buffer(handle, allocation, mapped, size, memClass, flags.get(0));
            count(buffer, size);
            return buffer;
        }
    }

    @Override
    public void free(Buffer buffer) {
        Vma.vmaDestroyBuffer(allocator, buffer.handle(), buffer.allocation());
        count(buffer, -buffer.size());
    }

    @Override
    public long createTexelView(long buffer, int format, int usage, long offset, long range) {
        try (MemoryStack stack = MemoryStack.stackPush()) {
            final VkBufferViewCreateInfo info = VkBufferViewCreateInfo.calloc(stack).sType$Default().buffer(buffer).format(format).offset(offset).range(range);
            if (oneUsageViews) info.pNext(VkBufferUsageFlags2CreateInfoKHR.calloc(stack).sType$Default().usage(usage));
            final LongBuffer view = stack.mallocLong(1);
            Vk.check(VK10.vkCreateBufferView(device, info, null, view), "vkCreateBufferView");
            return view.get(0);
        }
    }

    @Override
    public void destroyTexelView(long view) {
        VK10.vkDestroyBufferView(device, view, null);
    }

    private void count(Buffer buffer, long size) {
        final MemoryClass counted = countedAs(buffer.memClass(), buffer.deviceLocal());
        bytes.addAndGet(counted.ordinal(), size);
        if (counted == MemoryClass.HOST && buffer.deviceLocal()) hostDeviceLocalBytes.addAndGet(size);
    }

    public long bytes(MemoryClass memClass) {
        return bytes.get(memClass.ordinal());
    }

    public long hostDeviceLocalBytes() {
        return hostDeviceLocalBytes.get();
    }

    public Budget deviceLocalBudget() {
        try (MemoryStack stack = MemoryStack.stackPush()) {
            final VmaBudget.Buffer budgets = VmaBudget.malloc(heaps, stack);
            // Makes VMA ask the driver again
            Vma.vmaSetCurrentFrameIndex(allocator, 0);
            Vma.vmaGetHeapBudgets(allocator, budgets);
            final VmaBudget heap = budgets.get(reportedHeap);
            return new Budget(heap.usage(), heap.budget());
        }
    }
}
