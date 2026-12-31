package com.gtnewhorizons.angelica.vulkan.present;

import com.gtnewhorizons.angelica.glsm.backend.VSyncMode;
import com.gtnewhorizons.angelica.glsm.testutil.Reflect;
import com.gtnewhorizons.angelica.glsm.testutil.TestThreads;
import com.gtnewhorizons.angelica.vulkan.device.TestCaps;
import com.gtnewhorizons.angelica.vulkan.device.VkCaps;
import com.gtnewhorizons.angelica.vulkan.device.VulkanDevice;
import com.gtnewhorizons.angelica.vulkan.device.VulkanException;
import com.gtnewhorizons.angelica.vulkan.device.VulkanSurface;
import com.gtnewhorizons.angelica.vulkan.frame.CommandPools;
import com.gtnewhorizons.angelica.vulkan.frame.FakeDriver;
import com.gtnewhorizons.angelica.vulkan.frame.Recorders;
import com.gtnewhorizons.angelica.vulkan.frame.Submitter;
import com.gtnewhorizons.angelica.vulkan.present.Swapchain.Extent;
import com.gtnewhorizons.angelica.vulkan.sync.ImageUse;
import com.gtnewhorizons.angelica.vulkan.sync.TrackedImage;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.vulkan.KHRSurface;
import org.lwjgl.vulkan.VK10;
import org.lwjgl.vulkan.VK12;
import org.lwjgl.vulkan.VkImageBlit;
import org.lwjgl.vulkan.VkPresentInfoKHR;
import org.lwjgl.vulkan.VkQueue;

import java.time.Duration;
import java.util.List;
import java.util.concurrent.Executor;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SwapchainChoicesTest {

    private static final int PRE = KHRSurface.VK_COMPOSITE_ALPHA_PRE_MULTIPLIED_BIT_KHR;
    private static final int POST = KHRSurface.VK_COMPOSITE_ALPHA_POST_MULTIPLIED_BIT_KHR;
    private static final int UNDEFINED = Swapchain.UNDEFINED_EXTENT;

    @ParameterizedTest(name = "{0}")
    @CsvSource({
        "the own of the surface, 640, 480, 800, 600, 1, 4096, 640, 480",
        "minimized, 0, 0, 800, 600, 0, 0, 0, 0",
        "undefined, " + UNDEFINED + ", " + UNDEFINED + ", 800, 600, 64, 4096, 800, 600",
        "undefined and clamped, " + UNDEFINED + ", " + UNDEFINED + ", 10, 5000, 64, 1024, 64, 1024",
        "undefined without room, " + UNDEFINED + ", " + UNDEFINED + ", 800, 600, 0, 0, 0, 0"})
    void extent(String name, int width, int height, int wantedWidth, int wantedHeight, int min, int max, int expectedWidth, int expectedHeight) {
        final Extent extent = Swapchain.extent(width, height, wantedWidth, wantedHeight, min, min, max, max);
        assertEquals(new Extent(expectedWidth, expectedHeight), extent);
        assertEquals(expectedWidth == 0, extent.isZero());
    }

    @ParameterizedTest
    @CsvSource({"2, 0, false, 3", "1, 0, false, 2", "1, 0, true, 3", "4, 0, true, 5", "3, 3, false, 3", "1, 2, true, 2"})
    void imageCount(int min, int max, boolean mailbox, int expected) {
        assertEquals(expected, Swapchain.imageCount(min, max, mailbox));
    }

    @Test
    void compositeAlphaTakesWhatThereIs() {
        assertEquals(KHRSurface.VK_COMPOSITE_ALPHA_INHERIT_BIT_KHR, Swapchain.compositeAlpha(PRE | POST | KHRSurface.VK_COMPOSITE_ALPHA_INHERIT_BIT_KHR));
        assertEquals(PRE, Swapchain.compositeAlpha(PRE | POST));
    }

    @Test
    void theOldestPresentIsWaitedForWhenAllArePending() {
        assertEquals(1, Swapchain.oldestWhenAllPending(new boolean[] {true, true, true}, new long[] {6L, 4L, 5L}));
    }

    @Test
    void theBlitTurnsRowsUpsideDown() {
        try (MemoryStack stack = MemoryStack.stackPush()) {
            final VkImageBlit region = VkImageBlit.calloc(stack);
            SwapchainPresenter.fillFlipped(region, 320, 240, 640, 480);
            assertArrayEquals(new int[] {0, 0, 320, 240}, new int[] {region.srcOffsets(0).x(), region.srcOffsets(0).y(), region.srcOffsets(1).x(), region.srcOffsets(1).y()});
            assertArrayEquals(new int[] {0, 480, 640, 0}, new int[] {region.dstOffsets(0).x(), region.dstOffsets(0).y(), region.dstOffsets(1).x(), region.dstOffsets(1).y()});
        }
    }

    @ParameterizedTest
    @ValueSource(ints = {VK10.VK_ERROR_INITIALIZATION_FAILED, KHRSurface.VK_ERROR_NATIVE_WINDOW_IN_USE_KHR, KHRSurface.VK_ERROR_SURFACE_LOST_KHR})
    void aSwapchainThatTheWindowRefusesIsALostSurface(int result) {
        assertThrows(SurfaceLostException.class, () -> SurfaceLostException.checkCreated(result));
    }

    @Test
    void aSwapchainWithoutMemoryIsAnError() {
        assertThrows(VulkanException.class, () -> SurfaceLostException.checkCreated(VK10.VK_ERROR_OUT_OF_DEVICE_MEMORY));
    }

    private static VulkanDevice device(FakeDriver fake) {
        return device(fake, TestCaps.without());
    }

    private static VulkanDevice device(FakeDriver fake, VkCaps caps) {
        final VulkanDevice device = Reflect.allocate(VulkanDevice.class);
        Reflect.set(device, "handle", fake.device());
        Reflect.set(device, "caps", caps);
        Reflect.set(device, "graphicsQueue", new VkQueue(1L, fake.device()));
        return device;
    }

    private static void present(Submitter submitter) {
        try (MemoryStack stack = MemoryStack.stackPush()) {
            submitter.present(VkPresentInfoKHR.calloc(stack).sType$Default().swapchainCount(1).pSwapchains(stack.longs(1L)).pImageIndices(stack.ints(0)));
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"QueueWaitIdle", "DeviceWaitIdle", "QueueSubmit2"})
    void theQueueWaitsForAPresentWhileTheWindowAnswers(String next) throws InterruptedException {
        final FakeDriver fake = new FakeDriver();
        final Recorders recorders = new Recorders(device(fake), null, 1, _ -> {});
        final Submitter submitter = recorders.submitter();
        final CommandPools pools = new CommandPools(fake.device(), 0, 1);
        submitter.whilePresenting(fake::release);
        fake.hold("QueuePresentKHR");
        final TestThreads.Worker presenting = TestThreads.start("presenting", () -> present(submitter));
        try {
            assertTrue(fake.awaitHeld(1));
            assertTimeoutPreemptively(Duration.ofSeconds(10L), () -> {
                switch (next) {
                    case "QueueWaitIdle" -> submitter.waitQueueIdle();
                    case "DeviceWaitIdle" -> recorders.shutdown();
                    default -> submitter.submitPresentCopy(pools.begin(), new TrackedImage(2L, VK10.VK_IMAGE_ASPECT_COLOR_BIT, "source"), ImageUse.TRANSFER_SRC, pools, 0L);
                }
            });
        } finally {
            fake.release();
        }
        presenting.join();
        assertEquals(List.of("QueuePresentKHR called", next + " called"), fake.take().stream().filter(call -> call.endsWith(" called")).toList());
    }

    private static Swapchain swapchain(FakeDriver fake) {
        final Swapchain swapchain = Reflect.allocate(Swapchain.class);
        Reflect.set(swapchain, "device", fake.device());
        Reflect.set(swapchain, "handle", 5L);
        Reflect.set(swapchain, "images", new TrackedImage[0]);
        Reflect.set(swapchain, "blitSemaphores", new long[0]);
        return swapchain;
    }

    @Test
    void onlyMoltenVkNeedsAnIdleQueueToDestroyASwapchain() {
        final String destroyed = "DestroySwapchainKHR 5 on " + Thread.currentThread().getName();
        assertEquals(List.of("QueueWaitIdle called", destroyed), callsToDestroyASwapchain(VK12.VK_DRIVER_ID_MOLTENVK));
        assertEquals(List.of(destroyed), callsToDestroyASwapchain(VK12.VK_DRIVER_ID_MESA_RADV));
    }

    private static List<String> callsToDestroyASwapchain(int driver) {
        final FakeDriver fake = new FakeDriver();
        final Recorders recorders = new Recorders(device(fake, TestCaps.driver(driver)), null, 1, _ -> {});
        final Swapchain swapchain = swapchain(fake);
        fake.take();
        swapchain.destroy(recorders.submitter());
        return fake.take();
    }

    private static SwapchainPresenter presenter(FakeDriver fake, Executor windowThread) {
        final VulkanDevice device = device(fake);
        final VulkanSurface surface = Reflect.allocate(VulkanSurface.class);
        Reflect.set(surface, "presentModes", new int[0]);
        final SwapchainPresenter presenter = SwapchainPresenter.create(device, new Recorders(device, null, 1, _ -> {}), surface, windowThread, null, VSyncMode.ON, new PresentLimits(0L, TimeUnit.MILLISECONDS.toNanos(50L)), 0L);
        Reflect.set(presenter, "swapchain", swapchain(fake));
        Reflect.set(presenter, "windowMustAnswer", true);
        return presenter;
    }

    @Test
    void onlyTheWindowsThreadDestroysASwapchainWhereItMustAnswer() throws InterruptedException {
        final FakeDriver fake = new FakeDriver();
        final boolean[] answers = {false};
        final SwapchainPresenter presenter = presenter(fake, task -> {
            if (answers[0]) TestThreads.start("window", task::run);
        });
        fake.take();
        assertThrows(IllegalStateException.class, presenter::destroy);
        Reflect.<Runnable>get(presenter, "windowTask").run();
        assertEquals(List.of(), fake.take());

        Reflect.<Thread>get(presenter, "thread").join(10_000L);
        Reflect.set(presenter, "limits", PresentLimits.GAME);
        answers[0] = true;
        presenter.destroy();
        assertEquals(List.of("DestroySwapchainKHR 5 on window"), fake.take());
    }
}
