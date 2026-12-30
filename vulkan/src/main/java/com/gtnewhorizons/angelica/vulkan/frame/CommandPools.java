package com.gtnewhorizons.angelica.vulkan.frame;

import com.gtnewhorizons.angelica.vulkan.device.Vk;
import org.lwjgl.PointerBuffer;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.vulkan.VK10;
import org.lwjgl.vulkan.VkCommandBuffer;
import org.lwjgl.vulkan.VkCommandBufferAllocateInfo;
import org.lwjgl.vulkan.VkCommandBufferBeginInfo;
import org.lwjgl.vulkan.VkCommandPoolCreateInfo;
import org.lwjgl.vulkan.VkDevice;

import java.nio.LongBuffer;
import java.util.ArrayList;

public final class CommandPools {

    private static final class Pool {
        final long handle;
        final ArrayList<VkCommandBuffer> buffers = new ArrayList<>();
        int used;

        Pool(long handle) {
            this.handle = handle;
        }
    }

    private final VkDevice device;
    private final Pool[] pools;
    private int slot;

    public CommandPools(VkDevice device, int queueFamily, int slots) {
        this.device = device;
        this.pools = new Pool[slots];
        try (MemoryStack stack = MemoryStack.stackPush()) {
            final VkCommandPoolCreateInfo info = VkCommandPoolCreateInfo.calloc(stack)
                .sType$Default()
                .flags(VK10.VK_COMMAND_POOL_CREATE_TRANSIENT_BIT)
                .queueFamilyIndex(queueFamily);
            final LongBuffer pPool = stack.mallocLong(1);
            for (int i = 0; i < slots; i++) {
                final int result = VK10.vkCreateCommandPool(device, info, null, pPool);
                if (result != VK10.VK_SUCCESS) destroy();
                Vk.check(result, "vkCreateCommandPool");
                pools[i] = new Pool(pPool.get(0));
            }
        }
    }

    public VkCommandBuffer begin() {
        final VkCommandBuffer cmd = obtain();
        try (MemoryStack stack = MemoryStack.stackPush()) {
            final VkCommandBufferBeginInfo info = VkCommandBufferBeginInfo.calloc(stack).sType$Default().flags(VK10.VK_COMMAND_BUFFER_USAGE_ONE_TIME_SUBMIT_BIT);
            Vk.check(VK10.vkBeginCommandBuffer(cmd, info), "vkBeginCommandBuffer");
        }
        return cmd;
    }

    private VkCommandBuffer obtain() {
        final Pool pool = pools[slot];
        if (pool.used < pool.buffers.size()) return pool.buffers.get(pool.used++);
        try (MemoryStack stack = MemoryStack.stackPush()) {
            final VkCommandBufferAllocateInfo info = VkCommandBufferAllocateInfo.calloc(stack)
                .sType$Default()
                .commandPool(pool.handle)
                .level(VK10.VK_COMMAND_BUFFER_LEVEL_PRIMARY)
                .commandBufferCount(1);
            final PointerBuffer pCmd = stack.mallocPointer(1);
            Vk.check(VK10.vkAllocateCommandBuffers(device, info, pCmd), "vkAllocateCommandBuffers");
            final VkCommandBuffer cmd = new VkCommandBuffer(pCmd.get(0), device);
            pool.buffers.add(cmd);
            pool.used++;
            return cmd;
        }
    }

    public void roll(int newSlot) {
        slot = newSlot;
        final Pool pool = pools[newSlot];
        if (pool.used == 0) return;
        Vk.check(VK10.vkResetCommandPool(device, pool.handle, 0), "vkResetCommandPool");
        pool.used = 0;
    }

    public void destroy() {
        for (Pool pool : pools) {
            if (pool != null) VK10.vkDestroyCommandPool(device, pool.handle, null);
        }
    }
}
