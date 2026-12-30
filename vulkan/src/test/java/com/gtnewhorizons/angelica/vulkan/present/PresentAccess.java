package com.gtnewhorizons.angelica.vulkan.present;

import com.gtnewhorizons.angelica.glsm.backend.VSyncMode;
import com.gtnewhorizons.angelica.glsm.testutil.Reflect;
import com.gtnewhorizons.angelica.vulkan.device.VulkanSurface;
import com.gtnewhorizons.angelica.vulkan.sync.Timeline;

import java.util.Arrays;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.LockSupport;

import static org.junit.jupiter.api.Assertions.assertTrue;

public final class PresentAccess {

    private PresentAccess() {}

    private static final long LIMIT_NANOS = 10_000_000_000L;
    private static final PresentLimits STUCK = new PresentLimits(0L, TimeUnit.MILLISECONDS.toNanos(50L));

    public static long presented(SwapchainPresenter presenter) {
        awaitIdle(presenter);
        return shown(presenter);
    }

    static long shown(SwapchainPresenter presenter) {
        return counter(presenter, "presentedFrames");
    }

    static long dropped(SwapchainPresenter presenter) {
        return counter(presenter, "droppedFrames");
    }

    private static long counter(SwapchainPresenter presenter, String field) {
        synchronized (Reflect.get(presenter, "lock")) {
            return Reflect.<Long>get(presenter, field);
        }
    }

    public static boolean showsIn(SwapchainPresenter presenter, VSyncMode mode) {
        awaitIdle(presenter);
        return Reflect.<Swapchain>get(presenter, "swapchain").presentMode() == PresentModes.choose(mode, Reflect.<VulkanSurface>get(presenter, "surface")::supportsPresentMode);
    }

    public static void awaitIdle(SwapchainPresenter presenter) {
        final Object lock = Reflect.get(presenter, "lock");
        final long deadline = System.nanoTime() + LIMIT_NANOS;
        while (true) {
            synchronized (lock) {
                if (!Reflect.<Boolean>get(presenter, "busy")) return;
            }
            assertTrue(System.nanoTime() < deadline, "the present thread is still busy");
            LockSupport.parkNanos(1_000_000L);
        }
    }

    public static void withholdImages(SwapchainPresenter presenter) {
        Arrays.fill(Reflect.<long[]>get(presenter, "blitValues"), Reflect.<Timeline>get(presenter, "timeline").submitted() + 1_000_000L);
    }

    public static void presentedJustNow(SwapchainPresenter presenter) {
        Reflect.set(presenter, "lastPresentNanos", System.nanoTime() + LIMIT_NANOS);
    }

    public static void deliverImages(SwapchainPresenter presenter, Runnable frame) {
        Arrays.fill(Reflect.<long[]>get(presenter, "blitValues"), 0L);
        final Object lock = Reflect.get(presenter, "lock");
        final long deadline = System.nanoTime() + LIMIT_NANOS;
        while (true) {
            frame.run();
            LockSupport.parkNanos(5_000_000L);
            synchronized (lock) {
                if (!Reflect.<Boolean>get(presenter, "stalled")) return;
            }
            assertTrue(System.nanoTime() < deadline, "the display is still not waited for");
        }
    }

    public static boolean hasNextImage(SwapchainPresenter presenter) {
        awaitIdle(presenter);
        return Reflect.<Integer>get(Reflect.get(presenter, "swapchain"), "acquired") != Swapchain.NOT_READY;
    }

    public static boolean holdsSource(SwapchainPresenter presenter) {
        synchronized (Reflect.get(presenter, "lock")) {
            return Reflect.<Boolean>get(presenter, "sourceHeld");
        }
    }

    public static boolean holds(SwapchainPresenter presenter, Object image) {
        synchronized (Reflect.get(presenter, "lock")) {
            return Reflect.<Boolean>get(presenter, "sourceHeld") && Reflect.get(presenter, "source") == image;
        }
    }

    public static SwapchainPresenter stuck(Thread thread) {
        final SwapchainPresenter presenter = Reflect.allocate(SwapchainPresenter.class);
        Reflect.set(presenter, "lock", new Object());
        Reflect.set(presenter, "thread", thread);
        Reflect.set(presenter, "limits", STUCK);
        return presenter;
    }

    public static void loseSurface(SwapchainPresenter presenter) {
        Reflect.set(presenter, "failure", Reflect.allocate(SurfaceLostException.class));
    }
}
