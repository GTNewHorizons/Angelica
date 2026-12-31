package com.gtnewhorizons.angelica.vulkan.present;

import com.gtnewhorizons.angelica.glsm.backend.VSyncMode;
import com.gtnewhorizons.angelica.glsm.profiling.Tracy;
import com.gtnewhorizons.angelica.gpu.GpuDeviceLostError;
import com.gtnewhorizons.angelica.vulkan.device.DeviceFeature;
import com.gtnewhorizons.angelica.vulkan.device.Vk;
import com.gtnewhorizons.angelica.vulkan.device.VulkanDevice;
import com.gtnewhorizons.angelica.vulkan.device.VulkanSurface;
import com.gtnewhorizons.angelica.vulkan.frame.CommandPools;
import com.gtnewhorizons.angelica.vulkan.frame.Recorders;
import com.gtnewhorizons.angelica.vulkan.frame.Submitter;
import com.gtnewhorizons.angelica.vulkan.present.RebuildPolicy.Reason;
import com.gtnewhorizons.angelica.vulkan.present.Swapchain.Extent;
import com.gtnewhorizons.angelica.vulkan.sync.BarrierBatch;
import com.gtnewhorizons.angelica.vulkan.sync.ImageUse;
import com.gtnewhorizons.angelica.vulkan.sync.Timeline;
import com.gtnewhorizons.angelica.vulkan.sync.TrackedImage;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.lwjgl.sdl.SDLEvents;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.system.Platform;
import org.lwjgl.vulkan.KHRSurface;
import org.lwjgl.vulkan.VK10;
import org.lwjgl.vulkan.VkCommandBuffer;
import org.lwjgl.vulkan.VkImageBlit;

import java.util.ArrayDeque;
import java.util.Iterator;
import java.util.concurrent.Executor;
import java.util.function.BooleanSupplier;

public final class SwapchainPresenter {

    public interface Host {
        default void recordGate(long durationNanos, long endNanos) {}
        default void displayChanged() {}
    }

    private enum Task { IDLE, QUEUED, RUNNING }

    private enum Outcome { SHOWN, DROPPED, TIMED_OUT }

    private static final Logger LOG = LogManager.getLogger("Angelica/Vulkan");

    private static final Tracy.ZoneId Z_AWAIT_SOURCE = Tracy.zoneId("vkAwaitSourceFree", Tracy.COLOR_SWAP);
    private static final Tracy.ZoneId Z_AWAIT_PRESENT = Tracy.zoneId("vkAwaitPresent", Tracy.COLOR_SWAP);
    private static final Tracy.ZoneId Z_ACQUIRE = Tracy.zoneId("vkAcquire", Tracy.COLOR_SWAP);
    private static final Tracy.ZoneId Z_AWAIT_SURFACE = Tracy.zoneId("vkAwaitSurface", Tracy.COLOR_SWAP);
    private static final Tracy.ZoneId Z_BLIT = Tracy.zoneId("vkPresentBlit", Tracy.COLOR_SWAP);
    private static final Tracy.ZoneId Z_PRESENT = Tracy.zoneId("vkPresent", Tracy.COLOR_SWAP);
    private static final Tracy.ZoneId Z_REBUILD = Tracy.zoneId("vkSwapchainRebuild", Tracy.COLOR_SWAP);

    private static final long PLOT_PRESENTED = Tracy.plotHandle("vk.present.frames");
    private static final long PLOT_DROPPED = Tracy.plotHandle("vk.present.dropped");

    private static final int BLITS = 4;
    static final int MAX_RETIRED = 4;
    static final int MAX_UNPROVEN = 16;
    private static final long WAIT_SLICE_NANOS = 50_000_000L;
    // No longer than 100 ms: after that, Mesa on Wayland says a frame was shown even if the window is hidden
    private static final long DISPLAY_NANOS = 100_000_000L;
    private static final int SILENT_FRAMES = 8;
    private static final long ACQUIRE_TIMEOUT_NANOS = 1_000_000_000L;

    private final VulkanDevice device;
    private final Submitter submitter;
    private final Timeline timeline;
    private final VulkanSurface surface;
    private final Executor windowThread;
    private final Host host;
    private final PresentLimits limits;
    private final boolean presentWait;
    private final boolean presentFences;
    private final boolean windowMustAnswer;
    private final Thread thread;
    private final Runnable windowTask = this::runWindowTask;
    private final Runnable replaceSwapchain = this::replaceSwapchain;

    private int width;
    private int height;
    private int builtWidth;
    private int builtHeight;
    private VSyncMode mode;
    private int presentMode;

    private final Object lock = new Object();
    private final BooleanSupplier isBusy = () -> this.busy;
    private final BooleanSupplier isSourceHeld = () -> this.sourceHeld;
    private final BooleanSupplier isQueued = () -> this.task == Task.QUEUED;
    private final BooleanSupplier isRunning = () -> this.task == Task.RUNNING;
    private final BooleanSupplier hasNothingToDo = () -> !this.busy && !this.stopping;
    private final RebuildPolicy rebuild;
    private boolean busy;
    private boolean sourceHeld;
    private boolean sourceRead;
    private boolean stalled;
    private boolean stopping;
    private Throwable failure;
    private Task task = Task.IDLE;
    private Runnable windowWork;
    private long presentedFrames;
    private long droppedFrames;

    private Swapchain swapchain;
    private final FramesAhead framesAhead = new FramesAhead();
    private long measured;
    private boolean silent;
    private final ArrayDeque<Swapchain> retired = new ArrayDeque<>();
    private long layerWindow;
    private SurfaceRing ring;
    private volatile boolean onLayer;
    private TrackedImage source;
    private long sourceView;
    private int sourceWidth;
    private int sourceHeight;
    private long presents;
    private long finishedPresents;
    private long lastPresentNanos;
    private long lastBlit;
    private final BarrierBatch barriers = new BarrierBatch();
    private final CommandPools blits;
    private final long[] blitValues = new long[BLITS];
    private int nextBlit;

    private SwapchainPresenter(VulkanDevice device, Recorders recorders, VulkanSurface surface, Executor windowThread, Host host, VSyncMode mode, PresentLimits limits, long layerWindow) {
        this.device = device;
        this.submitter = recorders.submitter();
        this.timeline = recorders.timeline();
        this.surface = surface;
        this.windowThread = windowThread;
        this.host = host;
        this.limits = limits;
        this.layerWindow = layerWindow;
        this.rebuild = new RebuildPolicy();
        this.presentWait = device.caps().has(DeviceFeature.PRESENT_WAIT);
        this.presentFences = device.caps().has(DeviceFeature.SWAPCHAIN_MAINTENANCE_1);
        this.windowMustAnswer = Platform.get() == Platform.WINDOWS;
        if (windowMustAnswer) submitter.whilePresenting(this::answerMessages);
        setMode(mode);
        thread = new Thread(this::run, "Angelica Vulkan present");
        thread.setDaemon(true);
        blits = new CommandPools(device.handle(), device.caps().graphicsFamily(), BLITS);
    }

    public static SwapchainPresenter create(VulkanDevice device, Recorders recorders, VulkanSurface surface, Executor windowThread, Host host, VSyncMode mode, PresentLimits limits, long layerWindow) {
        final SwapchainPresenter p = new SwapchainPresenter(device, recorders, surface, windowThread, host, mode, limits, layerWindow);
        p.thread.start();
        return p;
    }

    private void answerMessages() {
        windowThread.execute(SDLEvents::SDL_PumpEvents);
    }

    private void setMode(VSyncMode wanted) {
        mode = wanted;
        presentMode = PresentModes.choose(wanted, surface::supportsPresentMode);
    }

    public boolean resize(int newWidth, int newHeight) {
        width = newWidth;
        height = newHeight;
        return prepare();
    }

    public boolean isBusy() {
        synchronized (lock) {
            return busy;
        }
    }

    public boolean keepsSwapchain(int newWidth, int newHeight, VSyncMode wanted) {
        width = newWidth;
        height = newHeight;
        if (wanted != mode) setMode(wanted);
        return needsNothing(rebuildReason());
    }

    public boolean usesLayer() {
        return layerWindow != 0L;
    }

    public boolean isOnLayer() {
        return onLayer;
    }

    public void present(TrackedImage image, long view, int imageWidth, int imageHeight, VSyncMode wanted) {
        if (wanted != mode) setMode(wanted);
        if (!awaitIdle() || !prepare()) {
            synchronized (lock) {
                countFrame(false);
            }
            return;
        }
        synchronized (lock) {
            source = image;
            sourceView = view;
            sourceWidth = imageWidth;
            sourceHeight = imageHeight;
            busy = true;
            sourceHeld = true;
            lock.notifyAll();
        }
    }

    public boolean skips(VSyncMode wanted, long minGapNanos, long refreshNanos) {
        if (wanted != mode || presentMode != KHRSurface.VK_PRESENT_MODE_IMMEDIATE_KHR) return false;
        synchronized (lock) {
            final boolean skip = lastPresentNanos != 0L && System.nanoTime() - lastPresentNanos < (busy ? refreshNanos : minGapNanos);
            if (skip) countFrame(false);
            return skip;
        }
    }

    private boolean awaitIdle() {
        final long start = System.nanoTime();
        final boolean idle;
        Tracy.beginCpuZone(Z_AWAIT_PRESENT);
        try {
            synchronized (lock) {
                idle = awaitPresentThread(isBusy);
            }
        } finally {
            Tracy.endZone();
        }
        final long end = System.nanoTime();
        host.recordGate(end - start, end);
        return idle;
    }

    private boolean awaitPresentThread(BooleanSupplier condition) {
        final boolean met = awaitWhile(condition, stalled ? 1L : limits.stallNanos());
        if (!met) stall();
        return met;
    }

    private void stall() {
        if (!stalled) LOG.warn("The display has taken no frame for {} ms; frames are skipped until it does", limits.stallNanos() / 1_000_000L);
        stalled = true;
    }

    public void awaitSourceFree() {
        final long start;
        synchronized (lock) {
            if (!sourceHeld) return;
            start = System.nanoTime();
            Tracy.beginCpuZone(Z_AWAIT_SOURCE);
            try {
                if (!awaitPresentThread(isSourceHeld)) takeSourceBack();
            } finally {
                Tracy.endZone();
            }
        }
        final long end = System.nanoTime();
        host.recordGate(end - start, end);
    }

    private void takeSourceBack() {
        if (sourceRead) awaitWhile(isSourceHeld, Long.MAX_VALUE);
        else releaseSource();
    }

    private boolean readSource() {
        synchronized (lock) {
            stalled = false;
            sourceRead = sourceHeld;
            return sourceHeld;
        }
    }

    private boolean awaitWhile(BooleanSupplier condition, long timeoutNanos) {
        final long deadline = System.nanoTime() + timeoutNanos;
        boolean interrupted = false;
        boolean met = true;
        while (condition.getAsBoolean()) {
            final long left = deadline - System.nanoTime();
            if (left <= 0L) {
                met = false;
                break;
            }
            try {
                lock.wait(left / 1_000_000L + 1L);
            } catch (InterruptedException _) {
                interrupted = true;
            }
        }
        if (interrupted) Thread.currentThread().interrupt();
        return met;
    }

    private boolean prepare() {
        if (needsNothing(rebuildReason())) return true;
        if (width == 0 || height == 0) return false;
        if (!awaitIdle()) return false;
        if (needsNothing(rebuildReason())) return true;
        Tracy.beginCpuZone(Z_REBUILD);
        try {
            return rebuildSwapchain();
        } finally {
            Tracy.endZone();
        }
    }

    private boolean needsNothing(Reason reason) {
        return reason == Reason.NONE && width != 0 && height != 0 && width == builtWidth && height == builtHeight && swapchain.presentMode() == presentMode;
    }

    private Reason rebuildReason() {
        synchronized (lock) {
            throwFailure();
            if (stopping) throw new IllegalStateException("the presenter is destroyed");
            return rebuild.reason();
        }
    }

    private void throwFailure() {
        if (failure == null) return;
        if (failure instanceof RuntimeException e) throw e;
        if (failure instanceof Error e) throw e;
        throw new IllegalStateException(failure);
    }

    private void recordFailure(Throwable thrown) {
        if (failure == null) failure = thrown;
    }

    private boolean rebuildSwapchain() {
        if (!windowMustAnswer) freeRetired();
        awaitLastFrame();
        final Swapchain before = swapchain;
        final long limit = stalled ? WAIT_SLICE_NANOS : limits.stallNanos();
        if (!onWindowThread(replaceSwapchain, limit)) {
            if (!stalled) LOG.warn("The window did not answer for {} ms, so this frame is not shown", limit / 1_000_000L);
            return false;
        }
        synchronized (lock) {
            throwFailure();
        }
        if (swapchain == null || swapchain == before) return false;
        host.displayChanged();
        return true;
    }

    // A MoltenVK blit that is not encoded yet takes a drawable of the new swapchain
    private void awaitLastFrame() {
        if (swapchain == null || !timeline.waitFor(swapchain.lastBlit(), WAIT_SLICE_NANOS)) return;
        if (presentFences) swapchain.isDone(finishedPresents, WAIT_SLICE_NANOS);
    }

    private boolean onWindowThread(Runnable work, long limit) {
        synchronized (lock) {
            windowWork = work;
            task = Task.QUEUED;
        }
        try {
            windowThread.execute(windowTask);
        } catch (RuntimeException e) {
            synchronized (lock) {
                task = Task.IDLE;
            }
            throw e;
        }
        synchronized (lock) {
            if (awaitWhile(isQueued, limit)) {
                awaitWhile(isRunning, Long.MAX_VALUE);
                return true;
            }
            task = Task.IDLE;
            return false;
        }
    }

    private void runWindowTask() {
        final Runnable work;
        synchronized (lock) {
            if (task != Task.QUEUED) return;
            task = Task.RUNNING;
            work = windowWork;
        }
        Throwable thrown = null;
        try {
            work.run();
        } catch (Throwable t) {
            thrown = t;
        }
        synchronized (lock) {
            if (thrown != null) recordFailure(thrown);
            task = Task.IDLE;
            lock.notifyAll();
        }
    }

    private void replaceSwapchain() {
        if (windowMustAnswer) freeRetired();
        final Swapchain old = swapchain;
        final Swapchain created;
        boolean attempted = true;
        try {
            created = Swapchain.create(device, surface, presentMode, width, height, old);
            attempted = created != null;
        } finally {
            if (attempted && old != null) {
                retired.addLast(old);
                swapchain = null;
            }
        }
        if (created == null) return;
        swapchain = created;
        builtWidth = width;
        builtHeight = height;
        if (usesLayer() && presentMode == KHRSurface.VK_PRESENT_MODE_IMMEDIATE_KHR) resizeRing(created.extent());
        synchronized (lock) {
            rebuild.rebuilt(old != null && old.extent().equals(created.extent()));
        }
    }

    private void resizeRing(Extent size) {
        try {
            if (ring == null) ring = new SurfaceRing(device, timeline, windowThread, layerWindow);
            timeline.waitFor(lastBlit);
            ring.resize(size.width(), size.height());
        } catch (RuntimeException | LinkageError e) {
            LOG.warn("The Metal presenter cannot start, frames are shown without it", e);
            layerWindow = 0L;
            onLayer = false;
            if (ring != null) ring.destroy();
            ring = null;
        }
    }

    private void run() {
        while (awaitFrame()) {
            Throwable thrown = null;
            Outcome outcome = Outcome.DROPPED;
            try {
                outcome = showFrame();
            } catch (Throwable t) {
                thrown = t;
            }
            synchronized (lock) {
                if (thrown != null) recordFailure(thrown);
                countFrame(outcome == Outcome.SHOWN);
                if (outcome == Outcome.TIMED_OUT) stall();
                finishFrame();
            }
        }
    }

    private boolean awaitFrame() {
        synchronized (lock) {
            awaitWhile(hasNothingToDo, Long.MAX_VALUE);
            if (!stopping) return true;
            if (busy) {
                countFrame(false);
                finishFrame();
            }
            return false;
        }
    }

    private void countFrame(boolean shown) {
        if (shown) Tracy.plotInt(PLOT_PRESENTED, ++presentedFrames);
        else Tracy.plotInt(PLOT_DROPPED, ++droppedFrames);
    }

    public long shownFrames() {
        synchronized (lock) {
            return presentedFrames;
        }
    }

    private void finishFrame() {
        busy = false;
        releaseSource();
    }

    private void releaseSource() {
        synchronized (lock) {
            source = null;
            sourceHeld = false;
            sourceRead = false;
            lock.notifyAll();
        }
    }

    private boolean isStopping() {
        synchronized (lock) {
            return stopping;
        }
    }

    private void requestRebuild() {
        synchronized (lock) {
            rebuild.requested();
        }
    }

    private Outcome notShown(int result) {
        return result == Swapchain.NOT_READY && !isStopping() ? Outcome.TIMED_OUT : Outcome.DROPPED;
    }

    private Outcome showFrame() {
        final long deadline = System.nanoTime() + ACQUIRE_TIMEOUT_NANOS;
        final int blit = nextBlit;
        while (!timeline.waitFor(blitValues[blit], WAIT_SLICE_NANOS)) {
            if (System.nanoTime() >= deadline || isStopping()) return notShown(Swapchain.NOT_READY);
        }
        if (ring != null && !ring.hasFailed() && swapchain.presentMode() == KHRSurface.VK_PRESENT_MODE_IMMEDIATE_KHR) return showOnRing(blit, deadline);
        if (onLayer) ring.hide();
        onLayer = false;
        final int image = acquire(deadline);
        if (image < 0) return notShown(image);
        if (!readSource()) return Outcome.DROPPED;

        Tracy.beginCpuZone(Z_BLIT);
        try {
            submitCopy(recordBlit(blit, image), blit, ImageUse.TRANSFER_SRC, swapchain.blitSemaphore(image));
        } finally {
            Tracy.endZone();
        }
        swapchain.blitSubmitted(lastBlit);

        final boolean shown;
        Tracy.beginCpuZone(Z_PRESENT);
        try {
            shown = swapchain.present(submitter, ++presents);
        } finally {
            Tracy.endZone();
        }
        synchronized (lock) {
            lastPresentNanos = System.nanoTime();
            if (!shown) rebuild.requested();
            else if (swapchain.isSuboptimal()) rebuild.presentedSuboptimal();
        }
        collectRetired();
        if (shown && swapchain.presentMode() == KHRSurface.VK_PRESENT_MODE_IMMEDIATE_KHR) acquire(lastPresentNanos + WAIT_SLICE_NANOS);
        return shown ? Outcome.SHOWN : Outcome.DROPPED;
    }

    private void submitCopy(VkCommandBuffer cmd, int blit, ImageUse read, long blitSemaphore) {
        nextBlit = (blit + 1) % BLITS;
        lastBlit = submitter.submitPresentCopy(cmd, source, read, blits, blitSemaphore);
        blitValues[blit] = lastBlit;
        releaseSource();
    }

    private Outcome showOnRing(int blit, long deadline) {
        final int surface;
        Tracy.beginCpuZone(Z_AWAIT_SURFACE);
        try {
            surface = ring.awaitFree(sliceEnd(deadline));
        } finally {
            Tracy.endZone();
        }
        if (surface < 0 || !readSource()) return Outcome.DROPPED;
        Tracy.beginCpuZone(Z_BLIT);
        try {
            blits.roll(blit);
            final VkCommandBuffer cmd = blits.begin();
            ring.copy(cmd, surface, sourceView);
            Vk.check(VK10.vkEndCommandBuffer(cmd), "vkEndCommandBuffer(surface)");
            submitCopy(cmd, blit, ImageUse.SAMPLED, 0L);
        } finally {
            Tracy.endZone();
        }
        ring.copied(surface, lastBlit);
        onLayer = true;
        synchronized (lock) {
            lastPresentNanos = System.nanoTime();
        }
        return Outcome.SHOWN;
    }

    private long sliceEnd(long deadline) {
        return Math.min(deadline, System.nanoTime() + WAIT_SLICE_NANOS);
    }

    private int acquire(long deadline) {
        Tracy.beginCpuZone(Z_ACQUIRE);
        try {
            int image;
            do {
                image = swapchain.acquire(sliceEnd(deadline));
            } while (image == Swapchain.NOT_READY && System.nanoTime() < deadline && !isStopping());
            if (image == Swapchain.OUT_OF_DATE) requestRebuild();
            else if (image >= 0) finishedPresents = Math.max(finishedPresents, swapchain.lastPresentOf(image));
            return image;
        } finally {
            Tracy.endZone();
        }
    }

    private VkCommandBuffer recordBlit(int blit, int image) {
        final TrackedImage target = swapchain.image(image);
        final Extent size = swapchain.extent();
        blits.roll(blit);
        final VkCommandBuffer cmd = blits.begin();
        try (MemoryStack stack = MemoryStack.stackPush()) {
            barriers.add(target, target.whole(), ImageUse.SWAPCHAIN_ACQUIRED, ImageUse.SWAPCHAIN_BLIT_DST);
            barriers.flush(cmd);
            final VkImageBlit.Buffer region = VkImageBlit.calloc(1, stack);
            fillFlipped(region.get(0), sourceWidth, sourceHeight, size.width(), size.height());
            final int filter = size.width() == sourceWidth && size.height() == sourceHeight ? VK10.VK_FILTER_NEAREST : VK10.VK_FILTER_LINEAR;
            VK10.vkCmdBlitImage(cmd, source.handle(), VK10.VK_IMAGE_LAYOUT_TRANSFER_SRC_OPTIMAL, target.handle(), VK10.VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL, region, filter);
            barriers.add(target, target.whole(), ImageUse.SWAPCHAIN_BLIT_DST, ImageUse.SWAPCHAIN_PRESENT);
            barriers.flush(cmd);
        }
        Vk.check(VK10.vkEndCommandBuffer(cmd), "vkEndCommandBuffer(present)");
        return cmd;
    }

    static void fillFlipped(VkImageBlit region, int sourceWidth, int sourceHeight, int width, int height) {
        region.srcSubresource().aspectMask(VK10.VK_IMAGE_ASPECT_COLOR_BIT).layerCount(1);
        region.srcOffsets(0).set(0, 0, 0);
        region.srcOffsets(1).set(sourceWidth, sourceHeight, 1);
        region.dstSubresource().aspectMask(VK10.VK_IMAGE_ASPECT_COLOR_BIT).layerCount(1);
        region.dstOffsets(0).set(0, height, 0);
        region.dstOffsets(1).set(width, 0, 1);
    }

    public void awaitDisplayed(long refreshNanos) {
        synchronized (lock) {
            if (stalled || !awaitWhile(isBusy, DISPLAY_NANOS) || failure != null || lastBlit == 0L) return;
        }
        final boolean isReported = presentWait && !onLayer && swapchain.lastPresent() == presents;
        final long serial = presents - (silent ? SILENT_FRAMES : framesAhead.count());
        final int result = isReported && serial > 0L ? swapchain.awaitPresent(serial, silent ? 0L : DISPLAY_NANOS) : Swapchain.NOT_READY;
        if (result == Swapchain.DONE) {
            silent = false;
            if (presents != measured) framesAhead.shown(System.nanoTime(), refreshNanos);
            measured = presents;
        } else if (result == Swapchain.OUT_OF_DATE) {
            requestRebuild();
        } else {
            silent = isReported && serial > 0L;
            timeline.waitFor(lastBlit, DISPLAY_NANOS);
        }
    }

    private void freeRetired() {
        collectRetired();
        limitRetiredHandles();
        limitRetired();
    }

    private void collectRetired() {
        if (retired.isEmpty()) return;
        for (Iterator<Swapchain> it = retired.iterator(); it.hasNext(); ) {
            final Swapchain old = it.next();
            if (!old.isDone(finishedPresents, 0L)) continue;
            it.remove();
            old.destroy(submitter);
        }
    }

    private void limitRetiredHandles() {
        int handles = 0;
        Swapchain oldest = null;
        for (Swapchain old : retired) {
            if (!old.hasHandle()) continue;
            if (oldest == null) oldest = old;
            handles++;
        }
        if (handles >= MAX_RETIRED && timeline.waitFor(oldest.lastBlit() + 1L, WAIT_SLICE_NANOS)) oldest.destroyHandle(submitter);
    }

    private void limitRetired() {
        if (retired.size() < MAX_UNPROVEN) return;
        submitter.waitQueueIdle();
        while (!retired.isEmpty()) {
            retired.removeFirst().destroy(submitter);
        }
    }

    private void destroyRetired() {
        while (!retired.isEmpty()) {
            destroyLast(retired.removeFirst());
        }
    }

    private void destroyLast(Swapchain old) {
        try {
            if (!old.isDone(finishedPresents, limits.stallNanos())) {
                timeline.waitFor(old.lastBlit());
                submitter.waitQueueIdle();
            }
        } catch (RuntimeException | GpuDeviceLostError e) {
            LOG.error("Destroying a swapchain whose last present may not have finished", e);
        } finally {
            old.destroy(submitter);
        }
    }

    public void destroy() {
        synchronized (lock) {
            stopping = true;
            lock.notifyAll();
        }
        awaitExit();
        if (swapchain != null) retired.addLast(swapchain);
        swapchain = null;
        if (!windowMustAnswer) destroyRetired();
        else if (!retired.isEmpty() && !onWindowThread(this::destroyRetired, limits.exitNanos())) throw new IllegalStateException("The window does not answer, and only its thread may destroy the swapchain");
        try {
            timeline.waitFor(lastBlit);
        } catch (RuntimeException | GpuDeviceLostError e) {
            LOG.error("Destroying the presenter's command buffers without knowing that the last one has finished", e);
        }
        if (ring != null) ring.destroy();
        blits.destroy();
    }

    private void awaitExit() {
        final long deadline = System.nanoTime() + limits.exitNanos();
        boolean interrupted = false;
        while (thread.isAlive() && System.nanoTime() < deadline) {
            try {
                thread.join(100L);
            } catch (InterruptedException _) {
                interrupted = true;
            }
            if (windowMustAnswer && thread.isAlive()) answerMessages();
        }
        if (interrupted) Thread.currentThread().interrupt();
        if (thread.isAlive()) throw new IllegalStateException("The present thread is stuck in the driver and still uses what should be destroyed");
    }
}
