package com.gtnewhorizons.angelica.vulkan.gl;

import com.gtnewhorizons.angelica.glsm.GLStateManager;
import com.gtnewhorizons.angelica.glsm.backend.BackendOptions;
import com.gtnewhorizons.angelica.glsm.backend.RenderBackend;
import com.gtnewhorizons.angelica.glsm.backend.VSyncMode;
import com.gtnewhorizons.angelica.glsm.hooks.GLSMHooks;
import com.gtnewhorizons.angelica.gpu.GpuDeviceLostError;
import com.gtnewhorizons.angelica.vulkan.device.VulkanSurface;
import com.gtnewhorizons.angelica.vulkan.frame.Recorder;
import com.gtnewhorizons.angelica.vulkan.frame.VersionUses;
import com.gtnewhorizons.angelica.vulkan.present.PresentLimits;
import com.gtnewhorizons.angelica.vulkan.present.PresentModes;
import com.gtnewhorizons.angelica.vulkan.present.SurfaceLostException;
import com.gtnewhorizons.angelica.vulkan.present.SwapchainPresenter;
import com.gtnewhorizons.angelica.vulkan.resource.FormatInfo;
import com.gtnewhorizons.angelica.vulkan.resource.ImageVersion;
import com.gtnewhorizons.angelica.vulkan.resource.Swizzle;
import com.gtnewhorizons.angelica.vulkan.sync.ImageUse;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.experimental.Accessors;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.jetbrains.annotations.Nullable;
import org.lwjgl.sdl.SDLVideo;
import org.lwjgl.sdl.SDL_DisplayMode;
import org.lwjgl.system.Platform;
import org.lwjgl.vulkan.VK10;

import java.util.concurrent.Future;
import java.util.concurrent.FutureTask;

@Accessors(fluent = true)
final class FrameCalls implements SwapchainPresenter.Host {

    private static final Logger LOG = LogManager.getLogger("Angelica/Vulkan");

    private static final long UNKNOWN_REFRESH_NANOS = 1_000_000_000L / 60L;
    private static final long MIN_REFRESH_PERCENT = 90L;
    private static final boolean SHOWS_WHOLE_FRAMES = Platform.get() == Platform.MACOSX;

    private final VulkanSession session;
    private final PresentLimits limits;
    @Nullable RenderBackend backend;
    @Nullable GameWindow gameWindow;
    private long window;
    private @Nullable VulkanSurface surface;
    @Getter(AccessLevel.PACKAGE) private volatile @Nullable SwapchainPresenter presenter;
    private volatile VSyncMode vsync = VSyncMode.ON;
    private @Nullable VSyncMode presentedWith;
    private volatile boolean surfaceLost;
    private @Nullable FutureTask<Void> opening;
    private long reopenNanos;
    private boolean closed;
    private boolean firstFrameLogged;
    private @Nullable ImageVersion source;

    FrameCalls(VulkanSession session, PresentLimits limits) {
        this.session = session;
        this.limits = limits;
        session.recorders.awaitPresentWith(this::awaitPresentCopied);
    }

    void start() {
        GLSMHooks.LOADING_CHECKPOINT.addListener(_ -> loadingCheckpoint());
    }

    void openWindow(GameWindow gameWindow, long window) {
        if (this.gameWindow != null) throw new IllegalStateException("this Vulkan session has a window already");
        this.gameWindow = gameWindow;
        this.window = window;
        open();
    }

    @Override
    public void recordGate(long durationNanos, long endNanos) {
        if (backend != null) backend.recordGate(durationNanos, endNanos);
    }

    @Override
    public void displayChanged() {
        if (backend != null) backend.onPreSwapchainInvalidatingChange(null);
    }

    private synchronized void open() {
        if (closed) return;
        final VulkanSurface created = VulkanSurface.create(session.instance, session.device.handle().getPhysicalDevice(), session.caps.graphicsFamily(), window);
        SwapchainPresenter opened = null;
        boolean sized = false;
        try {
            opened = SwapchainPresenter.create(session.device, session.recorders, created, gameWindow.thread(), this, vsync, limits, showsOnLayer() ? window : 0L);
            opened.resize(gameWindow.width(), gameWindow.height());
            sized = true;
        } finally {
            if (opened == null) {
                created.destroy();
            } else {
                surface = created;
                presenter = opened;
                if (!sized) close();
            }
        }
    }

    private boolean showsOnLayer() {
        return BackendOptions.metalPresenter() && Platform.get() == Platform.MACOSX;
    }

    synchronized boolean shutdown() {
        closed = true;
        final boolean ended = close();
        if (ended && source != null) VersionUses.unpin(source);
        return ended;
    }

    private boolean close() {
        final SwapchainPresenter closing = presenter;
        if (closing == null) return true;
        try {
            closing.destroy();
        } catch (IllegalStateException e) {
            LOG.error("The swapchain cannot be destroyed", e);
            return false;
        }
        presenter = null;
        surface.destroy();
        surface = null;
        return true;
    }

    private void reopen() {
        if (opening == null) {
            if (System.nanoTime() - reopenNanos < 0L) return;
            if (!close()) {
                reopenNanos = System.nanoTime() + Long.MAX_VALUE / 2;
                return;
            }
            opening = new FutureTask<>(this::open, null);
            gameWindow.thread().execute(opening);
        }
        if (!opening.isDone()) return;
        final FutureTask<Void> done = opening;
        opening = null;
        if (done.state() == Future.State.SUCCESS) {
            surfaceLost = false;
            return;
        }
        if (done.exceptionNow() instanceof GpuDeviceLostError lost) throw lost;
        LOG.warn("The window has no drawing surface yet, trying again", done.exceptionNow());
        reopenNanos = System.nanoTime() + limits.stallNanos();
    }

    void begin() {
        if (GLStateManager.isSplashComplete()) session.contexts.retireShared();
    }

    void end() {
        if (!firstFrameLogged) logFirstFrame();
        if (!present(backend.takePresentSkip())) session.contexts.keepShown();
        session.recorders.rollFrame();
        for (int i = 0; i < session.extraWindows.size(); i++) {
            session.extraWindows.get(i).frameSubmitted();
        }
        session.pipelines.saveLogWhenDue();
        session.access.runFinished();
    }

    private void logFirstFrame() {
        firstFrameLogged = true;
        LOG.info("Vulkan: first frame, main thread '{}', only thread with GL calls: {}", GLStateManager.getMainThread().getName(), session.recorder().recorder.isAlone());
    }

    void swap() {
        if (present(false)) {
            session.recorders.rollFrame();
            session.access.runFinished();
            return;
        }
        session.contexts.keepShown();
        final Recorder r = session.operation().recorder;
        session.recorders.flush(r, "swap");
        if (r.hasUsedSlot() && session.contexts.isDisplayCurrent()) session.recorders.rollCheckpoint();
        session.access.runFinished();
    }

    private boolean present(boolean maySkip) {
        if (surfaceLost) reopen();
        final SwapchainPresenter to = presenter;
        if (surfaceLost || to == null || backend.isPresentSuppressed()) return false;
        final ImageVersion color = session.contexts.drawnToWindow();
        if (color == null) return false;
        try {
            if (!to.resize(gameWindow.width(), gameWindow.height())) return false;
            final RecorderState state = session.operation();
            final long refresh = backend.refreshPeriodNanos();
            if (maySkip && to.skips(vsync, SHOWS_WHOLE_FRAMES ? refresh * MIN_REFRESH_PERCENT / 100L : 0L, refresh == 0L ? UNKNOWN_REFRESH_NANOS : refresh)) {
                session.contexts.presented(state.scope);
                return true;
            }
            final Recorder r = state.recorder;
            if (color != source && !VersionUses.pin(color)) return false;
            r.uses().read(color);
            r.commands().require(color.image(), ImageUse.TRANSFER_SRC);
            session.contexts.presented(state.scope);
            r.commands().flushBarriers();
            session.recorders.flush(r, "frame");
            hold(color);
            final VSyncMode mode = vsync;
            to.present(color.image(), to.usesLayer() ? linearView(color) : 0L, color.width(), color.height(), mode);
            if (mode != presentedWith) logVsync(mode);
            return true;
        } catch (SurfaceLostException e) {
            LOG.warn("The window's drawing surface was lost and is made again", e);
            session.contexts.notPresented(color);
            surfaceLost = true;
            reopenNanos = System.nanoTime();
            reopen();
            return false;
        }
    }

    private static long linearView(ImageVersion color) {
        return color.view(VK10.VK_IMAGE_VIEW_TYPE_2D, FormatInfo.linearVkFormat(color.format().vkFormat()), VK10.VK_IMAGE_ASPECT_COLOR_BIT, 0, 1, 0, 1, Swizzle.IDENTITY);
    }

    private void hold(ImageVersion presented) {
        final ImageVersion before = source;
        if (presented == before) return;
        awaitPresentCopied();
        source = presented;
        session.recorders.presenting(presented.image());
        if (before != null) session.recorders.retireAfterSubmitted(() -> VersionUses.unpin(before));
    }

    private void logVsync(VSyncMode mode) {
        presentedWith = mode;
        LOG.info("Vulkan: frames are presented with vsync {}, VkPresentModeKHR {}", PresentModes.effective(mode, surface::supportsPresentMode), PresentModes.choose(mode, surface::supportsPresentMode));
    }

    private void awaitPresentCopied() {
        final SwapchainPresenter copying = presenter;
        if (copying != null) copying.awaitSourceFree();
    }

    void awaitDisplayed() {
        final SwapchainPresenter showing = presenter;
        if (showing == null) return;
        final long start = System.nanoTime();
        try {
            showing.awaitDisplayed(backend.refreshPeriodNanos());
        } catch (SurfaceLostException e) {
            LOG.debug("The next present replaces the surface", e);
        }
        final long end = System.nanoTime();
        recordGate(end - start, end);
    }

    private void loadingCheckpoint() {
        if (!session.isEngaged() || !GLStateManager.isMainThread()) return;
        session.recorders.rollCheckpoint();
        session.access.runFinished();
    }

    VSyncMode vsync(VSyncMode preferred) {
        vsync = preferred;
        return surface == null ? preferred : PresentModes.effective(preferred, surface::supportsPresentMode);
    }

    boolean supports(VSyncMode mode) {
        return surface == null ? mode != VSyncMode.MAILBOX : PresentModes.supports(mode, surface::supportsPresentMode);
    }

    long refreshPeriodNanos() {
        final int display = window == 0L ? 0 : SDLVideo.SDL_GetDisplayForWindow(window);
        final SDL_DisplayMode mode = display == 0 ? null : SDLVideo.SDL_GetCurrentDisplayMode(display);
        return mode == null ? 0L : RenderBackend.periodFromRational(mode.refresh_rate_numerator(), mode.refresh_rate_denominator(), mode.refresh_rate());
    }

    void pumpMessages() {
        if (gameWindow != null) gameWindow.pumpMessages();
    }

    void waitedForGpu(long nanos) {
        final RenderBackend waiting = backend;
        if (waiting != null) waiting.recordGpuWait(nanos);
    }
}
