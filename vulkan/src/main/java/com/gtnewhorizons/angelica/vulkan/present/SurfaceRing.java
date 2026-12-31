package com.gtnewhorizons.angelica.vulkan.present;

import com.gtnewhorizons.angelica.glsm.profiling.Tracy;
import com.gtnewhorizons.angelica.vulkan.device.DeviceExt;
import com.gtnewhorizons.angelica.vulkan.device.Vk;
import com.gtnewhorizons.angelica.vulkan.device.VulkanDevice;
import com.gtnewhorizons.angelica.vulkan.sync.Timeline;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.vulkan.EXTExternalMemoryHost;
import org.lwjgl.vulkan.VK10;
import org.lwjgl.vulkan.VkBufferCreateInfo;
import org.lwjgl.vulkan.VkCommandBuffer;
import org.lwjgl.vulkan.VkDevice;
import org.lwjgl.vulkan.VkExternalMemoryBufferCreateInfo;
import org.lwjgl.vulkan.VkImportMemoryHostPointerInfoEXT;
import org.lwjgl.vulkan.VkMemoryAllocateInfo;
import org.lwjgl.vulkan.VkMemoryHostPointerPropertiesEXT;
import org.lwjgl.vulkan.VkMemoryRequirements;

import java.nio.LongBuffer;
import java.util.concurrent.Executor;

final class SurfaceRing {

    private static final Logger LOG = LogManager.getLogger("Angelica/Vulkan");

    private static final Tracy.ZoneId Z_SHOW = Tracy.zoneId("vkShowSurface", Tracy.COLOR_SWAP);
    private static final int SIZE = 4;
    private static final long EXIT_MILLIS = 2000L;
    private static final int HOST = EXTExternalMemoryHost.VK_EXTERNAL_MEMORY_HANDLE_TYPE_HOST_ALLOCATION_BIT_EXT;

    private final VkDevice device;
    private final Timeline timeline;
    private final Executor windowThread;
    private final long layer;
    private final Thread showing;
    private final SurfaceCopy copies;
    private final Object showLock = new Object();

    private final long[] surfaces = new long[SIZE];
    private final long[] buffers = new long[SIZE];
    private final long[] memories = new long[SIZE];
    private final long[] pending = new long[SIZE];
    private int width;
    private int height;
    private int rowPixels;
    private int current = -1;
    private boolean closed;
    private boolean hidden;
    private volatile boolean failed;

    SurfaceRing(VulkanDevice device, Timeline timeline, Executor windowThread, long window) {
        if (!device.caps().enabled(DeviceExt.EXTERNAL_MEMORY_HOST)) throw new IllegalStateException("the driver has no VK_EXT_external_memory_host");
        this.device = device.handle();
        this.timeline = timeline;
        this.windowThread = windowThread;
        copies = new SurfaceCopy(this.device, SIZE);
        boolean attached = false;
        try {
            layer = MacLayer.attach(window);
            attached = true;
        } finally {
            if (!attached) copies.destroy();
        }
        showing = new Thread(this::run, "Angelica Vulkan layer");
        showing.setDaemon(true);
        showing.start();
    }

    void resize(int newWidth, int newHeight) {
        if (newWidth == width && newHeight == height) return;
        synchronized (showLock) {
            release();
            width = newWidth;
            height = newHeight;
            for (int i = 0; i < SIZE; i++) {
                surfaces[i] = MacLayer.surface(newWidth, newHeight);
                importMemory(i, MacLayer.baseAddress(surfaces[i]), MacLayer.allocSize(surfaces[i]));
            }
            rowPixels = MacLayer.bytesPerRow(surfaces[0]) / MacLayer.PIXEL_BYTES;
            MacLayer.fit(layer);
        }
        LOG.debug("Vulkan: frames go to the compositor through {} surfaces of {}x{}, {} pixels per row", SIZE, newWidth, newHeight, rowPixels);
    }

    private void importMemory(int i, long address, long size) {
        if (((address | size) & MacLayer.PAGE - 1L) != 0L) throw new IllegalStateException("a surface at " + Long.toHexString(address) + " of " + size + " bytes is not made of whole pages");
        try (MemoryStack stack = MemoryStack.stackPush()) {
            final VkMemoryHostPointerPropertiesEXT types = VkMemoryHostPointerPropertiesEXT.calloc(stack).sType$Default();
            Vk.check(EXTExternalMemoryHost.vkGetMemoryHostPointerPropertiesEXT(device, HOST, address, types), "vkGetMemoryHostPointerPropertiesEXT");
            final LongBuffer out = stack.mallocLong(1);
            final VkBufferCreateInfo info = VkBufferCreateInfo.calloc(stack).sType$Default()
                .pNext(VkExternalMemoryBufferCreateInfo.calloc(stack).sType$Default().handleTypes(HOST))
                .size(size).usage(VK10.VK_BUFFER_USAGE_STORAGE_BUFFER_BIT).sharingMode(VK10.VK_SHARING_MODE_EXCLUSIVE);
            Vk.check(VK10.vkCreateBuffer(device, info, null, out), "vkCreateBuffer(surface)");
            buffers[i] = out.get(0);
            final VkMemoryRequirements needed = VkMemoryRequirements.calloc(stack);
            VK10.vkGetBufferMemoryRequirements(device, buffers[i], needed);
            final int usable = needed.memoryTypeBits() & types.memoryTypeBits();
            if (usable == 0) throw new IllegalStateException("no memory type takes a surface");
            final VkMemoryAllocateInfo allocate = VkMemoryAllocateInfo.calloc(stack).sType$Default()
                .pNext(VkImportMemoryHostPointerInfoEXT.calloc(stack).sType$Default().handleType(HOST).pHostPointer(address))
                .allocationSize(size).memoryTypeIndex(Integer.numberOfTrailingZeros(usable));
            Vk.check(VK10.vkAllocateMemory(device, allocate, null, out), "vkAllocateMemory(surface)");
            memories[i] = out.get(0);
            Vk.check(VK10.vkBindBufferMemory(device, buffers[i], memories[i], 0L), "vkBindBufferMemory(surface)");
        }
    }

    synchronized int awaitFree(long deadline) {
        int next = free();
        while (next < 0 && !closed && !failed && System.nanoTime() < deadline) {
            try {
                wait(1L);
            } catch (InterruptedException _) {
                Thread.currentThread().interrupt();
                return -1;
            }
            next = free();
        }
        return next;
    }

    private int free() {
        for (int i = 1; i <= SIZE; i++) {
            final int next = (Math.max(current, 0) + i) % SIZE;
            if (next != current && pending[next] == 0L && !MacLayer.isInUse(surfaces[next])) return next;
        }
        return -1;
    }

    void copy(VkCommandBuffer cmd, int i, long view) {
        copies.record(cmd, i, view, buffers[i], width, height, rowPixels);
    }

    synchronized void copied(int i, long value) {
        hidden = false;
        pending[i] = value;
        notifyAll();
    }

    boolean hasFailed() {
        return failed;
    }

    private void run() {
        try {
            show();
        } catch (Throwable t) {
            failed = true;
            LOG.error("The Metal presenter has stopped, frames are shown without it", t);
        }
    }

    private void show() {
        while (true) {
            final int next;
            final long value;
            synchronized (this) {
                while (!closed && oldestPending() < 0) {
                    try {
                        wait();
                    } catch (InterruptedException _) {
                        return;
                    }
                }
                if (closed) return;
                next = oldestPending();
                value = pending[next];
            }
            timeline.waitFor(value);
            synchronized (showLock) {
                final long surface;
                synchronized (this) {
                    if (closed) return;
                    if (pending[next] != value) continue;
                    if (hidden) {
                        pending[next] = 0L;
                        continue;
                    }
                    surface = surfaces[next];
                }
                Tracy.beginCpuZone(Z_SHOW);
                try {
                    MacLayer.setContents(layer, surface);
                } finally {
                    Tracy.endZone();
                }
            }
            synchronized (this) {
                if (pending[next] != value) continue;
                pending[next] = 0L;
                current = next;
                notifyAll();
            }
        }
    }

    private int oldestPending() {
        int oldest = -1;
        for (int i = 0; i < SIZE; i++) {
            if (pending[i] != 0L && (oldest < 0 || pending[i] < pending[oldest])) oldest = i;
        }
        return oldest;
    }

    void hide() {
        synchronized (showLock) {
            synchronized (this) {
                hidden = true;
                current = -1;
            }
            MacLayer.setContents(layer, 0L);
        }
    }

    private synchronized void release() {
        current = -1;
        for (int i = 0; i < SIZE; i++) {
            if (buffers[i] != 0L) VK10.vkDestroyBuffer(device, buffers[i], null);
            if (memories[i] != 0L) VK10.vkFreeMemory(device, memories[i], null);
            if (surfaces[i] != 0L) MacLayer.release(surfaces[i]);
            buffers[i] = memories[i] = surfaces[i] = pending[i] = 0L;
        }
    }

    void destroy() {
        synchronized (this) {
            closed = true;
            notifyAll();
        }
        try {
            showing.join(EXIT_MILLIS);
        } catch (InterruptedException _) {
            Thread.currentThread().interrupt();
        }
        release();
        copies.destroy();
        windowThread.execute(() -> MacLayer.detach(layer));
    }
}
