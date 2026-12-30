package com.gtnewhorizons.angelica.vulkan.present;

import com.gtnewhorizons.angelica.glsm.backend.VSyncMode;
import com.gtnewhorizons.angelica.glsm.testutil.Reflect;
import com.gtnewhorizons.angelica.glsm.testutil.TestThreads;
import com.gtnewhorizons.angelica.vulkan.device.DeviceFeature;
import com.gtnewhorizons.angelica.vulkan.device.VulkanSurface;
import com.gtnewhorizons.angelica.vulkan.frame.Recorder;
import com.gtnewhorizons.angelica.vulkan.resource.FormatTable;
import com.gtnewhorizons.angelica.vulkan.resource.ImageAllocator;
import com.gtnewhorizons.angelica.vulkan.resource.ImageVersion;
import com.gtnewhorizons.angelica.vulkan.rig.LiveAllocations;
import com.gtnewhorizons.angelica.vulkan.rig.VkRig;
import com.gtnewhorizons.angelica.vulkan.sync.ImageUse;
import com.gtnewhorizons.angelica.vulkan.sync.TrackedImage;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.lwjgl.opengl.GL11;
import org.lwjgl.sdl.SDLError;
import org.lwjgl.sdl.SDLEvents;
import org.lwjgl.sdl.SDLInit;
import org.lwjgl.sdl.SDLVideo;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.vulkan.KHRSurface;
import org.lwjgl.vulkan.VK10;
import org.lwjgl.vulkan.VkClearColorValue;
import org.lwjgl.vulkan.VkImageSubresourceRange;
import org.lwjgl.vulkan.VkSurfaceCapabilitiesKHR;

import java.util.ArrayDeque;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

@Tag("vk-rig")
class PresentGpuTest {

    private static final int W = 320;
    private static final int H = 240;
    private static final long SHORT = TimeUnit.MILLISECONDS.toNanos(100L);
    private static final PresentLimits SHORT_LIMITS = new PresentLimits(SHORT, PresentLimits.GAME.exitNanos());

    @RegisterExtension final VkRig rig = VkRig.sdl();

    private final AtomicInteger rebuilds = new AtomicInteger();
    private VSyncMode vsync = VSyncMode.ON;
    private long window;
    private VulkanSurface surface;
    private SwapchainPresenter presenter;
    private VkRig.Image source;

    @BeforeAll
    static void video() {
        VkRig.initVideo();
    }

    @AfterAll
    static void quit() {
        VkRig.closeShared();
        SDLInit.SDL_Quit();
    }

    @BeforeEach
    void openWindow() {
        window = SDLVideo.SDL_CreateWindow("vk-rig present", W, H, SDLVideo.SDL_WINDOW_VULKAN | SDLVideo.SDL_WINDOW_RESIZABLE);
        assertNotEquals(0L, window, () -> "SDL_CreateWindow failed: " + SDLError.SDL_GetError());
        SDLEvents.SDL_PumpEvents();
        surface = VulkanSurface.create(rig.instance(), rig.physicalDevice(), rig.caps().graphicsFamily(), window);
        source = rig.image(W, H, VK10.VK_FORMAT_R8G8B8A8_UNORM, 0);
    }

    @AfterEach
    void closeWindow() {
        if (presenter != null) presenter.destroy();
        if (surface != null) surface.destroy();
        SDLVideo.SDL_DestroyWindow(window);
        SDLEvents.SDL_PumpEvents();
    }

    private void open(Executor windowThread, PresentLimits limits) {
        presenter = SwapchainPresenter.create(rig.device(), rig.recorders(), surface, windowThread, new SwapchainPresenter.Host() {
            @Override
            public void recordGate(long durationNanos, long endNanos) {}

            @Override
            public void displayChanged() {
                rebuilds.incrementAndGet();
            }
        }, vsync, limits);
    }

    private void openSized() {
        openSized(PresentLimits.GAME);
    }

    private void openSized(PresentLimits limits) {
        open(Runnable::run, limits);
        assertTrue(presenter.resize(W, H));
    }

    private long render(TrackedImage image) {
        final Recorder r = rig.recorder();
        r.commands().require(image, ImageUse.TRANSFER_DST);
        r.commands().flushBarriers();
        try (MemoryStack stack = MemoryStack.stackPush()) {
            final VkClearColorValue color = VkClearColorValue.calloc(stack).float32(0, 0.2f).float32(1, 0.4f).float32(2, 0.6f).float32(3, 1.0f);
            final VkImageSubresourceRange range = VkImageSubresourceRange.calloc(stack).aspectMask(VK10.VK_IMAGE_ASPECT_COLOR_BIT).levelCount(1).layerCount(1);
            VK10.vkCmdClearColorImage(r.commands().cmd(), image.handle(), VK10.VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL, color, range);
        }
        r.commands().require(image, ImageUse.TRANSFER_SRC);
        r.commands().flushBarriers();
        return rig.recorders().flush(r, "frame");
    }

    private void presentSource() {
        render(source.tracked());
        presenter.present(source.tracked(), W, H, vsync);
    }

    private void frames(int count) {
        for (int i = 0; i < count; i++) {
            SDLEvents.SDL_PumpEvents();
            presenter.awaitSourceFree();
            presentSource();
            rig.recorders().rollFrame();
            presenter.awaitDisplayed(0L);
        }
    }

    private long handled() {
        return PresentAccess.shown(presenter) + PresentAccess.dropped(presenter);
    }

    private Swapchain swapchain() {
        return Reflect.get(presenter, "swapchain");
    }

    private boolean surfaceHasItsOwnSize() {
        try (MemoryStack stack = MemoryStack.stackPush()) {
            final VkSurfaceCapabilitiesKHR caps = VkSurfaceCapabilitiesKHR.calloc(stack);
            assertEquals(VK10.VK_SUCCESS, KHRSurface.vkGetPhysicalDeviceSurfaceCapabilitiesKHR(rig.physicalDevice(), surface.handle(), caps));
            return caps.currentExtent().width() != Swapchain.UNDEFINED_EXTENT;
        }
    }

    private void resizeWindow(int width, int height) {
        assertTrue(SDLVideo.SDL_SetWindowSize(window, width, height));
        SDLVideo.SDL_SyncWindow(window);
        SDLEvents.SDL_PumpEvents();
    }

    @Test
    void anUnrelatedOpenRecordingDoesNotKeepAnOldTargetAlive() throws InterruptedException {
        openSized();
        final VkRig.Buf buffer = rig.buffer(4096L);
        final CountDownLatch recording = new CountDownLatch(1);
        final CountDownLatch done = new CountDownLatch(1);
        final TestThreads.Worker worker = TestThreads.start("recording", () -> {
            rig.fill(rig.recorder(), buffer, 1);
            recording.countDown();
            done.await();
            rig.recorders().releaseCurrent();
        });
        assertTrue(recording.await(10L, TimeUnit.SECONDS));
        final ImageAllocator images = new ImageAllocator(rig.device(), rig.recorders()::forget);
        final long before = LiveAllocations.count(rig.device());
        final ImageVersion image = (ImageVersion) images.create("target", GL11.GL_TEXTURE_2D, FormatTable.of(rig.physicalDevice()).resolve(GL11.GL_RGBA8), W, H, 1, 1);
        rig.recorders().retire(image, image);
        rig.recorders().waitFor(rig.recorders().submittedPoint());
        for (int i = 0; i < 2; i++) {
            rig.recorders().finish();
        }
        final long after = LiveAllocations.count(rig.device());
        done.countDown();
        worker.join();
        assertEquals(before, after);
    }

    @Test
    void awaitSourceFreeReturnsAfterTheBlitThatReadsTheSourceIsSubmitted() {
        openSized();
        final long rendered = render(source.tracked());
        presenter.present(source.tracked(), W, H, vsync);
        presenter.awaitSourceFree();
        assertTrue(rig.recorders().submittedPoint() > rendered);
    }

    @Test
    void anImageThatWasUsedAgainAfterItsFrameIsPresented() {
        openSized();
        final TrackedImage image = source.tracked();
        render(image);
        final Recorder r = rig.recorder();
        r.commands().require(image, ImageUse.TRANSFER_DST);
        r.commands().flushBarriers();
        rig.recorders().flush(r, "another use");
        presenter.present(image, W, H, vsync);
        assertEquals(1L, PresentAccess.presented(presenter));
    }

    @Test
    void aResizeNobodyReportedIsNoticedWithoutARebuildEachFrame() {
        openSized();
        frames(5);
        resizeWindow(W + 100, H + 50);
        frames(20);
        assertTrue(rebuilds.get() <= 3, () -> "rebuilds " + rebuilds.get());
        if (surfaceHasItsOwnSize()) assertEquals(W + 100, swapchain().extent().width());
    }

    @ParameterizedTest
    @EnumSource(names = {"ON", "OFF"})
    void resizesWithAPresentPending(VSyncMode mode) {
        vsync = mode;
        openSized();
        for (int i = 0; i < 3 * SwapchainPresenter.MAX_RETIRED; i++) {
            final int width = W + 8 * (i + 1);
            presentSource();
            resizeWindow(width, H);
            presenter.resize(width, H);
            presenter.awaitSourceFree();
            rig.recorders().rollFrame();
        }
        final int last = W + 8 * 3 * SwapchainPresenter.MAX_RETIRED;
        for (int i = 0; i < 2 * RebuildPolicy.FIRST_PATIENCE && swapchain().extent().width() != last; i++) {
            frames(1);
        }
        assertEquals(last, swapchain().extent().width());
    }

    @ParameterizedTest
    @EnumSource(names = {"ON", "OFF"})
    void destroysOldSwapchainsWhileRebuildingEveryFrame(VSyncMode mode) {
        vsync = mode;
        openSized();
        int most = 0;
        for (int i = 0; i < 30; i++) {
            Reflect.set(presenter, "builtWidth", 0);
            frames(1);
            most = Math.max(most, (int) Reflect.<ArrayDeque<Swapchain>>get(presenter, "retired").stream().filter(Swapchain::hasHandle).count());
        }
        assertTrue(most <= SwapchainPresenter.MAX_RETIRED, "old swapchains " + most);
    }

    @ParameterizedTest
    @EnumSource(names = {"ON", "OFF"})
    void replacesAndDestroysSwapchainsWhereTheWindowMustAnswer(VSyncMode mode) {
        vsync = mode;
        open(Runnable::run, PresentLimits.GAME);
        Reflect.set(presenter, "windowMustAnswer", true);
        rig.recorders().submitter().whilePresenting(SDLEvents::SDL_PumpEvents);
        assertTrue(presenter.resize(W, H));
        for (int i = 0; i < 30; i++) {
            Reflect.set(presenter, "builtWidth", 0);
            frames(1);
        }
        presenter.destroy();
        assertEquals(30L, handled());
        assertTrue(Reflect.<ArrayDeque<Swapchain>>get(presenter, "retired").isEmpty());
        presenter = null;
    }

    private static void assertFaster(long millis, Runnable call) {
        final long start = System.nanoTime();
        call.run();
        final long took = (System.nanoTime() - start) / 1_000_000L;
        assertTrue(took < millis, () -> took + " ms");
    }

    @Test
    void aStuckPresentGivesTheSourceBack() {
        openSized(SHORT_LIMITS);
        PresentAccess.withholdImages(presenter);
        presentSource();
        assertFaster(900L, presenter::awaitSourceFree);
        assertFaster(5_000L, () -> frames(100));
        assertEquals(0L, PresentAccess.shown(presenter));
        assertFaster(1_000L, () -> presenter.resize(W + 8, H));
    }

    private void assertShownAgain() {
        PresentAccess.deliverImages(presenter, () -> frames(1));
        final long shown = PresentAccess.presented(presenter);
        frames(10);
        assertEquals(shown + 10L, PresentAccess.presented(presenter));
    }

    @Test
    void framesAreShownAgainAfterAStuckPresent() {
        openSized(SHORT_LIMITS);
        PresentAccess.withholdImages(presenter);
        presentSource();
        presenter.awaitSourceFree();
        assertEquals(0L, handled(), "the present thread gave up first");
        assertShownAgain();
    }

    @Test
    void onlyAFrameTooSoonAfterTheLastIsSkipped() {
        assumeTrue(surface.supportsPresentMode(KHRSurface.VK_PRESENT_MODE_IMMEDIATE_KHR));
        vsync = VSyncMode.OFF;
        openSized();
        assertFalse(presenter.skips(vsync, Long.MAX_VALUE, Long.MAX_VALUE), "the first frame");
        frames(1);
        PresentAccess.awaitIdle(presenter);
        assertFalse(presenter.skips(vsync, 0L, Long.MAX_VALUE));
        assertTrue(presenter.skips(vsync, Long.MAX_VALUE, 0L));
        assertFalse(presenter.skips(VSyncMode.ON, Long.MAX_VALUE, Long.MAX_VALUE), "with vsync");
        PresentAccess.withholdImages(presenter);
        presentSource();
        assertTrue(presenter.skips(vsync, 0L, Long.MAX_VALUE), "the present thread is busy");
        assertFalse(presenter.skips(vsync, Long.MAX_VALUE, 0L), "the present thread is busy for a refresh already");
        PresentAccess.deliverImages(presenter, () -> frames(1));
    }

    @Test
    void awaitDisplayedHoldsNoFrameForLong() {
        openSized();
        PresentAccess.withholdImages(presenter);
        presentSource();
        assertFaster(900L, () -> presenter.awaitDisplayed(0L));
    }

    @Test
    void oldSwapchainsWithoutProofOfTheirLastPresentDoNotPileUp() {
        openSized();
        final ArrayDeque<Swapchain> retired = Reflect.get(presenter, "retired");
        int most = 0;
        for (int i = 0; i < 20; i++) {
            Reflect.set(presenter, "builtWidth", 0);
            assertTrue(presenter.resize(W, H));
            for (Swapchain old : retired) {
                Reflect.set(old, "acquirePending", true);
            }
            most = Math.max(most, retired.size());
        }
        for (Swapchain old : retired) {
            Reflect.set(old, "acquirePending", false);
        }
        assertTrue(most > SwapchainPresenter.MAX_RETIRED && most <= SwapchainPresenter.MAX_UNPROVEN, "old swapchains " + most);
        frames(3);
        assertEquals(3L, PresentAccess.presented(presenter));
    }

    @Test
    void aPresentThatIsNotReportedDoesNotHoldTheNextFrame() {
        assumeTrue(rig.caps().has(DeviceFeature.PRESENT_WAIT), "the driver reports no present");
        openSized();
        frames(10);
        Reflect.set(Reflect.<Object>get(presenter, "framesAhead"), "count", -1_000);
        frames(1);
        presenter.awaitSourceFree();
        presentSource();
        assertFaster(80L, () -> presenter.awaitDisplayed(0L));
    }

    @ParameterizedTest
    @EnumSource(names = {"ON", "OFF"})
    void isDestroyedWithAPresentPending(VSyncMode mode) {
        vsync = mode;
        for (int i = 0; i < 15; i++) {
            openSized();
            for (int n = 0; n <= i % 5; n++) {
                presenter.awaitSourceFree();
                presentSource();
            }
            presenter.destroy();
            assertEquals(i % 5 + 1, handled());
            presenter = null;
        }
    }

    @Test
    void isDestroyedWithASwapchainWhoseLastPresentNothingProves() {
        openSized(SHORT_LIMITS);
        frames(1);
        Reflect.set(presenter, "builtWidth", 0);
        assertTrue(presenter.resize(W, H));
        for (Swapchain old : Reflect.<ArrayDeque<Swapchain>>get(presenter, "retired")) {
            Reflect.set(old, "acquirePending", true);
        }
        assertFaster(900L, presenter::destroy);
        presenter = null;
    }

    @Test
    void destroyReturnsAfterThePresentThreadHasEnded() throws InterruptedException {
        openSized();
        final Thread presenting = Reflect.get(presenter, "thread");
        final AtomicBoolean outlived = new AtomicBoolean(true);
        final Thread destroying = new Thread(() -> {
            presenter.destroy();
            outlived.set(presenting.isAlive());
        }, "destroying");
        synchronized (Reflect.<Object>get(rig.recorders().submitter(), "lock")) {
            presentSource();
            while (presenting.getState() != Thread.State.BLOCKED) {
                Thread.onSpinWait();
            }
            destroying.start();
            while (destroying.getState() != Thread.State.TIMED_WAITING && destroying.isAlive()) {
                Thread.onSpinWait();
            }
        }
        destroying.join();
        presenter = null;
        assertFalse(outlived.get());
    }

    @Test
    void aFailureOnThePresentThreadReachesThePresentingThread() {
        openSized();
        render(source.tracked());
        presenter.present(null, W, H, vsync);
        presenter.awaitSourceFree();
        presenter.awaitDisplayed(0L);
        assertThrows(NullPointerException.class, () -> frames(1));
        assertThrows(NullPointerException.class, () -> presenter.resize(W, H));
    }

    @Test
    void aStuckWindowThreadOnlyCostsFrames() {
        final AtomicBoolean stuck = new AtomicBoolean(true);
        open(task -> {
            if (!stuck.get()) task.run();
        }, SHORT_LIMITS);
        assertFalse(presenter.resize(W, H));
        presentSource();
        stuck.set(false);
        frames(5);
        assertEquals(5L, PresentAccess.shown(presenter));
    }

    @Test
    void aWindowTaskRunTooLateDoesNothing() {
        final ArrayDeque<Runnable> late = new ArrayDeque<>();
        open(late::add, SHORT_LIMITS);
        assertFalse(presenter.resize(W, H));
        late.remove().run();
        assertNull(swapchain());
    }
}
