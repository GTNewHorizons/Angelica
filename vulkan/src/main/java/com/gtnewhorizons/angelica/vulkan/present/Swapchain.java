package com.gtnewhorizons.angelica.vulkan.present;

import com.gtnewhorizons.angelica.vulkan.device.DeviceFeature;
import com.gtnewhorizons.angelica.vulkan.device.Vk;
import com.gtnewhorizons.angelica.vulkan.device.VulkanDevice;
import com.gtnewhorizons.angelica.vulkan.device.VulkanSurface;
import com.gtnewhorizons.angelica.vulkan.frame.Submitter;
import com.gtnewhorizons.angelica.vulkan.sync.TrackedImage;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.experimental.Accessors;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.jetbrains.annotations.Nullable;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.vulkan.KHRPresentWait;
import org.lwjgl.vulkan.KHRSurface;
import org.lwjgl.vulkan.KHRSwapchain;
import org.lwjgl.vulkan.VK10;
import org.lwjgl.vulkan.VK11;
import org.lwjgl.vulkan.VkDevice;
import org.lwjgl.vulkan.VkExtent2D;
import org.lwjgl.vulkan.VkFenceCreateInfo;
import org.lwjgl.vulkan.VkPresentIdKHR;
import org.lwjgl.vulkan.VkPresentInfoKHR;
import org.lwjgl.vulkan.VkSemaphoreCreateInfo;
import org.lwjgl.vulkan.VkSurfaceCapabilitiesKHR;
import org.lwjgl.vulkan.VkSwapchainCreateInfoKHR;
import org.lwjgl.vulkan.VkSwapchainPresentFenceInfoEXT;

import java.nio.IntBuffer;
import java.nio.LongBuffer;

@Accessors(fluent = true)
final class Swapchain {

    private static final Logger LOG = LogManager.getLogger("Angelica/Vulkan");

    static final int NOT_READY = -1;
    static final int OUT_OF_DATE = -2;
    static final int DONE = 0;
    static final int UNDEFINED_EXTENT = 0xFFFFFFFF;

    record Extent(int width, int height) {
        boolean isZero() {
            return width == 0 || height == 0;
        }
    }

    private final VkDevice device;
    private long handle;
    @Getter(AccessLevel.PACKAGE) private final Extent extent;
    @Getter(AccessLevel.PACKAGE) private final int presentMode;
    private final boolean presentIds;
    private final TrackedImage[] images;
    private final long[] blitSemaphores;
    private final long @Nullable [] presentFences;
    private final boolean[] fencePending;
    private final long[] presented;
    private final long acquireFence;
    private int acquired = NOT_READY;
    private boolean acquirePending;
    private boolean suboptimal;
    @Getter(AccessLevel.PACKAGE) private long lastBlit;
    @Getter(AccessLevel.PACKAGE) private long lastPresent;

    private Swapchain(VkDevice device, long handle, Extent extent, int presentMode, boolean presentIds, boolean fenced, long[] imageHandles) {
        final int count = imageHandles.length;
        this.device = device;
        this.handle = handle;
        this.extent = extent;
        this.presentMode = presentMode;
        this.presentIds = presentIds;
        images = new TrackedImage[count];
        blitSemaphores = new long[count];
        presentFences = fenced ? new long[count] : null;
        fencePending = new boolean[count];
        presented = new long[count];
        try {
            for (int i = 0; i < count; i++) {
                images[i] = new TrackedImage(imageHandles[i], VK10.VK_IMAGE_ASPECT_COLOR_BIT, "swapchain image");
                blitSemaphores[i] = createSemaphore(device);
                if (fenced) presentFences[i] = createFence(device);
            }
            acquireFence = createFence(device);
        } catch (Throwable t) {
            destroySync();
            throw t;
        }
    }

    static @Nullable Swapchain create(VulkanDevice device, VulkanSurface surface, int presentMode, int wantedWidth, int wantedHeight, @Nullable Swapchain old) {
        final VkDevice vk = device.handle();
        try (MemoryStack stack = MemoryStack.stackPush()) {
            final VkSurfaceCapabilitiesKHR caps = VkSurfaceCapabilitiesKHR.calloc(stack);
            SurfaceLostException.check(KHRSurface.vkGetPhysicalDeviceSurfaceCapabilitiesKHR(vk.getPhysicalDevice(), surface.handle(), caps), "vkGetPhysicalDeviceSurfaceCapabilitiesKHR");
            final VkExtent2D current = caps.currentExtent();
            final VkExtent2D min = caps.minImageExtent();
            final VkExtent2D max = caps.maxImageExtent();
            final Extent extent = extent(current.width(), current.height(), wantedWidth, wantedHeight, min.width(), min.height(), max.width(), max.height());
            if (extent.isZero()) return null;

            final VkSwapchainCreateInfoKHR info = VkSwapchainCreateInfoKHR.calloc(stack)
                .sType$Default()
                .surface(surface.handle())
                .minImageCount(imageCount(caps.minImageCount(), caps.maxImageCount(), presentMode == KHRSurface.VK_PRESENT_MODE_MAILBOX_KHR))
                .imageFormat(surface.format())
                .imageColorSpace(KHRSurface.VK_COLOR_SPACE_SRGB_NONLINEAR_KHR)
                .imageArrayLayers(1)
                .imageUsage(VK10.VK_IMAGE_USAGE_TRANSFER_DST_BIT)
                .imageSharingMode(VK10.VK_SHARING_MODE_EXCLUSIVE)
                .preTransform(caps.currentTransform())
                .compositeAlpha(compositeAlpha(caps.supportedCompositeAlpha()))
                .presentMode(presentMode)
                .clipped(true)
                .oldSwapchain(old == null ? VK10.VK_NULL_HANDLE : old.handle);
            info.imageExtent().set(extent.width(), extent.height());
            final LongBuffer pSwapchain = stack.mallocLong(1);
            SurfaceLostException.checkCreated(KHRSwapchain.vkCreateSwapchainKHR(vk, info, null, pSwapchain));
            final long handle = pSwapchain.get(0);
            try {
                final long[] images = images(stack, vk, handle);
                LOG.debug("Swapchain {}x{}, VkPresentModeKHR {}, {} images", extent.width(), extent.height(), presentMode, images.length);
                return new Swapchain(vk, handle, extent, presentMode, device.caps().has(DeviceFeature.PRESENT_WAIT), device.caps().has(DeviceFeature.SWAPCHAIN_MAINTENANCE_1), images);
            } catch (Throwable t) {
                KHRSwapchain.vkDestroySwapchainKHR(vk, handle, null);
                throw t;
            }
        }
    }

    private static long[] images(MemoryStack stack, VkDevice device, long swapchain) {
        final IntBuffer count = stack.mallocInt(1);
        Vk.check(KHRSwapchain.vkGetSwapchainImagesKHR(device, swapchain, count, null), "vkGetSwapchainImagesKHR");
        final LongBuffer handles = stack.mallocLong(count.get(0));
        Vk.check(KHRSwapchain.vkGetSwapchainImagesKHR(device, swapchain, count, handles), "vkGetSwapchainImagesKHR");
        final long[] out = new long[count.get(0)];
        handles.get(out);
        return out;
    }

    static Extent extent(int currentWidth, int currentHeight, int wantedWidth, int wantedHeight, int minWidth, int minHeight, int maxWidth, int maxHeight) {
        if (currentWidth != UNDEFINED_EXTENT) return new Extent(currentWidth, currentHeight);
        return new Extent(Math.max(minWidth, Math.min(maxWidth, wantedWidth)), Math.max(minHeight, Math.min(maxHeight, wantedHeight)));
    }

    static int imageCount(int minImageCount, int maxImageCount, boolean mailbox) {
        final int wanted = Math.max(minImageCount + 1, mailbox ? 3 : 0);
        return maxImageCount == 0 ? wanted : Math.min(wanted, maxImageCount);
    }

    static int compositeAlpha(int supported) {
        if ((supported & KHRSurface.VK_COMPOSITE_ALPHA_OPAQUE_BIT_KHR) != 0) return KHRSurface.VK_COMPOSITE_ALPHA_OPAQUE_BIT_KHR;
        if ((supported & KHRSurface.VK_COMPOSITE_ALPHA_INHERIT_BIT_KHR) != 0) return KHRSurface.VK_COMPOSITE_ALPHA_INHERIT_BIT_KHR;
        return Integer.lowestOneBit(supported);
    }

    private static long createSemaphore(VkDevice device) {
        try (MemoryStack stack = MemoryStack.stackPush()) {
            final LongBuffer out = stack.mallocLong(1);
            Vk.check(VK10.vkCreateSemaphore(device, VkSemaphoreCreateInfo.calloc(stack).sType$Default(), null, out), "vkCreateSemaphore(present)");
            return out.get(0);
        }
    }

    private static long createFence(VkDevice device) {
        try (MemoryStack stack = MemoryStack.stackPush()) {
            final LongBuffer out = stack.mallocLong(1);
            Vk.check(VK10.vkCreateFence(device, VkFenceCreateInfo.calloc(stack).sType$Default(), null, out), "vkCreateFence(present)");
            return out.get(0);
        }
    }

    TrackedImage image(int index) {
        return images[index];
    }

    long blitSemaphore(int image) {
        return blitSemaphores[image];
    }

    boolean isSuboptimal() {
        return suboptimal;
    }

    boolean hasHandle() {
        return handle != VK10.VK_NULL_HANDLE;
    }

    void blitSubmitted(long graphicsValue) {
        lastBlit = graphicsValue;
    }

    private static long left(long deadline) {
        return Math.max(0L, deadline - System.nanoTime());
    }

    int acquire(long deadline) {
        if (acquired == NOT_READY) {
            // MoltenVK takes the oldest present's drawable away on acquire
            final int oldest = oldestWhenAllPending(fencePending, presented);
            if (oldest != NOT_READY && !isFree(oldest, left(deadline))) return NOT_READY;
            try (MemoryStack stack = MemoryStack.stackPush()) {
                final IntBuffer index = stack.mallocInt(1);
                final int result = KHRSwapchain.vkAcquireNextImageKHR(device, handle, left(deadline), VK10.VK_NULL_HANDLE, acquireFence, index);
                if (result == VK10.VK_NOT_READY || result == VK10.VK_TIMEOUT) return NOT_READY;
                if (isOutOfDate(result)) return OUT_OF_DATE;
                SurfaceLostException.check(result, "vkAcquireNextImageKHR");
                suboptimal = result == KHRSwapchain.VK_SUBOPTIMAL_KHR;
                acquired = index.get(0);
                acquirePending = true;
            }
        }
        if (acquirePending) {
            if (!awaitAndReset(acquireFence, left(deadline))) return NOT_READY;
            acquirePending = false;
        }
        return isFree(acquired, left(deadline)) ? acquired : NOT_READY;
    }

    static int oldestWhenAllPending(boolean[] pending, long[] presented) {
        int oldest = 0;
        for (int i = 0; i < pending.length; i++) {
            if (!pending[i]) return NOT_READY;
            if (presented[i] < presented[oldest]) oldest = i;
        }
        return oldest;
    }

    // MoltenVK reports a missing drawable as an exhausted pool
    private static boolean isOutOfDate(int result) {
        return result == KHRSwapchain.VK_ERROR_OUT_OF_DATE_KHR || result == VK11.VK_ERROR_OUT_OF_POOL_MEMORY;
    }

    private boolean isFree(int image, long timeoutNanos) {
        if (!fencePending[image]) return true;
        if (!awaitAndReset(presentFences[image], timeoutNanos)) return false;
        fencePending[image] = false;
        return true;
    }

    private boolean awaitAndReset(long fence, long timeoutNanos) {
        if (Vk.check(VK10.vkWaitForFences(device, fence, true, timeoutNanos), "vkWaitForFences(present)") != VK10.VK_SUCCESS) return false;
        Vk.check(VK10.vkResetFences(device, fence), "vkResetFences(present)");
        return true;
    }

    long lastPresentOf(int image) {
        return presented[image];
    }

    boolean present(Submitter submitter, long serial) {
        final int image = acquired;
        try (MemoryStack stack = MemoryStack.stackPush()) {
            final VkPresentInfoKHR info = VkPresentInfoKHR.calloc(stack).sType$Default().pWaitSemaphores(stack.longs(blitSemaphores[image])).swapchainCount(1).pSwapchains(stack.longs(handle)).pImageIndices(stack.ints(image));
            if (presentFences != null) {
                info.pNext(VkSwapchainPresentFenceInfoEXT.calloc(stack).sType$Default().pFences(stack.longs(presentFences[image])));
                fencePending[image] = true;
            }
            if (presentIds) info.pNext(VkPresentIdKHR.calloc(stack).sType$Default().swapchainCount(1).pPresentIds(stack.longs(serial)));
            acquired = NOT_READY;
            presented[image] = serial;
            final int result = submitter.present(info);
            if (isOutOfDate(result)) return false;
            SurfaceLostException.check(result, "vkQueuePresentKHR");
            suboptimal |= result == KHRSwapchain.VK_SUBOPTIMAL_KHR;
            lastPresent = serial;
            return true;
        }
    }

    int awaitPresent(long serial, long timeoutNanos) {
        final int result = KHRPresentWait.vkWaitForPresentKHR(device, handle, serial, timeoutNanos);
        if (result == VK10.VK_TIMEOUT) return NOT_READY;
        if (isOutOfDate(result)) return OUT_OF_DATE;
        SurfaceLostException.check(result, "vkWaitForPresentKHR");
        return DONE;
    }

    boolean isDone(long finishedPresents, long timeoutNanos) {
        if (acquirePending) {
            if (!awaitAndReset(acquireFence, timeoutNanos)) return false;
            acquirePending = false;
        }
        for (int i = 0; i < images.length; i++) {
            if (presentFences == null ? presented[i] > finishedPresents : !isFree(i, timeoutNanos)) return false;
        }
        return true;
    }

    void destroyHandle(Submitter submitter) {
        if (handle == VK10.VK_NULL_HANDLE) return;
        submitter.awaitCallbacks(Long.MAX_VALUE);
        KHRSwapchain.vkDestroySwapchainKHR(device, handle, null);
        handle = VK10.VK_NULL_HANDLE;
    }

    void destroy(Submitter submitter) {
        destroyHandle(submitter);
        destroySync();
    }

    private void destroySync() {
        for (long semaphore : blitSemaphores) {
            VK10.vkDestroySemaphore(device, semaphore, null);
        }
        if (presentFences != null) {
            for (long fence : presentFences) {
                VK10.vkDestroyFence(device, fence, null);
            }
        }
        VK10.vkDestroyFence(device, acquireFence, null);
    }
}
