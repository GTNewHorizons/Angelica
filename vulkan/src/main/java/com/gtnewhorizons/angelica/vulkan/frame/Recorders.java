package com.gtnewhorizons.angelica.vulkan.frame;

import com.gtnewhorizons.angelica.glsm.profiling.Tracy;
import com.gtnewhorizons.angelica.glsm.threading.ThreadRegistry;
import com.gtnewhorizons.angelica.gpu.GpuDeviceLostError;
import com.gtnewhorizons.angelica.vulkan.device.DeviceLossReporter;
import com.gtnewhorizons.angelica.vulkan.device.VulkanDevice;
import com.gtnewhorizons.angelica.vulkan.memory.Allocations;
import com.gtnewhorizons.angelica.vulkan.memory.DeferredDestroyQueue;
import com.gtnewhorizons.angelica.vulkan.memory.Destroyable;
import com.gtnewhorizons.angelica.vulkan.memory.MemoryClass;
import com.gtnewhorizons.angelica.vulkan.sync.SubmitHistory;
import com.gtnewhorizons.angelica.vulkan.sync.Timeline;
import com.gtnewhorizons.angelica.vulkan.sync.TrackedImage;
import lombok.Getter;
import lombok.experimental.Accessors;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.concurrent.TimeUnit;
import java.util.function.LongConsumer;

@Accessors(fluent = true)
public final class Recorders {

    private static final Logger LOG = LogManager.getLogger("Angelica/Vulkan");

    private static final Tracy.ZoneId Z_GPU_WAIT = Tracy.zoneId("vkGpuWait");
    private static final Tracy.ZoneId Z_FRAME_SLOT_WAIT = Tracy.zoneId("vkFrameSlotWait", Tracy.COLOR_SWAP);

    private final VulkanDevice device;
    private final Allocations allocations;
    private final int framesInFlight;
    final LongConsumer gpuWait;
    @Getter private final Timeline timeline;
    @Getter private final Submitter submitter;
    private final DeferredDestroyQueue deferred = new DeferredDestroyQueue();
    private final ThreadRegistry<Recorder> registry = new ThreadRegistry<>(new Recorder[0]);
    private final long[] releasedCounts = new long[RecorderCounters.COUNT];
    volatile boolean alone = true;
    private int sharedContexts;
    private boolean closed;
    private boolean allEnded;
    private volatile Runnable awaitPresentCopied;
    private volatile @Nullable TrackedImage presenting;

    public Recorders(VulkanDevice device, Allocations allocations, int framesInFlight, LongConsumer gpuWait) {
        this.device = device;
        this.allocations = allocations;
        this.framesInFlight = framesInFlight;
        this.gpuWait = gpuWait;
        timeline = Timeline.create(device.handle());
        final SubmitHistory history = new SubmitHistory();
        submitter = new Submitter(device, timeline, history);
        DeviceLossReporter.attachSubmitHistory(history);
    }

    public void awaitPresentWith(Runnable awaitCopied) {
        awaitPresentCopied = awaitCopied;
    }

    public void presenting(TrackedImage image) {
        presenting = image;
    }

    private void awaitPresentOf(SubmitBatch batch) {
        final TrackedImage image = presenting;
        if (image != null && batch.uses(image)) awaitPresentCopied.run();
    }

    public Allocations.Buffer acquireReadback(long bytes) {
        return allocations.allocate(bytes, MemoryClass.READBACK);
    }

    public void releaseReadback(Allocations.Buffer buffer) {
        allocations.free(buffer);
    }

    public Recorder current() {
        final Recorder r = registry.current();
        return r != null ? r : register();
    }

    void serve(Recorder r, boolean mayWait) {
        r.clearRequests();
        r.serving(true);
        try {
            flush(r, "requested");
        } finally {
            r.serving(false);
        }
        if (!mayWait) {
            if (r.isRollDue()) r.requestFlush();
        } else if (r.isRollDue()) {
            roll(r);
        } else {
            deferred.drain(timeline);
        }
    }

    private Recorder register() {
        final Recorder r;
        synchronized (this) {
            if (closed) throw new IllegalStateException("Vulkan is shut down, but thread '" + Thread.currentThread().getName() + "' still makes GL calls");
            r = registry.register(new Recorder(this, device, allocations, framesInFlight));
            updateAlone();
        }
        requestOthers(r);
        return r;
    }

    private synchronized void updateAlone() {
        alone = registry.size() <= 1 && sharedContexts == 0;
    }

    private void requestOthers(Recorder own) {
        for (Recorder other : registry.snapshot()) {
            if (other != own && other.isThreadAlive()) other.requestFlush();
        }
    }

    public void sharedContextCreated() {
        synchronized (this) {
            sharedContexts++;
            updateAlone();
        }
        final Recorder own = registry.current();
        if (own != null) flush(own, "shared context");
        requestOthers(own);
    }

    public synchronized void sharedContextDestroyed() {
        if (sharedContexts == 0) throw new IllegalStateException("more shared contexts destroyed than created");
        sharedContexts--;
        updateAlone();
    }

    public long flush(Recorder r, String label) {
        r.commands().rejectInsideForeign();
        if (!r.isRecording()) {
            r.settleRing();
            return r.lastSubmitted();
        }
        long point = 0L;
        boolean ended = false;
        try {
            final SubmitBatch batch = r.endRecording();
            awaitPresentOf(batch);
            if (!batch.isEmpty()) point = submitter.submit(r, batch, label);
            ended = true;
        } finally {
            if (!ended) r.abandonRecording(submittedPoint());
        }
        r.submitted(point);
        return r.lastSubmitted();
    }

    public void waitFor(long p) {
        if (!timeline.isComplete(p)) waitFor(p, Z_GPU_WAIT);
    }

    private void waitFor(long p, Tracy.ZoneId zone) {
        final long start = System.nanoTime();
        Tracy.beginCpuZone(zone);
        try {
            timeline.waitFor(p);
        } finally {
            Tracy.endZone();
        }
        gpuWait.accept(System.nanoTime() - start);
    }

    public void finish() {
        waitFor(flush(current(), "glFinish"));
        deferred.drain(timeline);
    }

    public void awaitWriters(Recorder r, TrackedVersion v) {
        if (r.isAlone()) return;
        for (Recorder other : registry.snapshot()) {
            final long epoch = other == r ? 0L : other.uses().openWrite(v);
            if (epoch == 0L || !other.isGivenUp(epoch) && r.awaitSubmit(other, epoch)) continue;
            if (other.giveUpOn(epoch)) {
                LOG.warn("Thread '{}' has not submitted its GL calls for {} ms; what it wrote may be missing in a texture", other.threadName(), TimeUnit.NANOSECONDS.toMillis(Recorder.SUBMIT_LIMIT_NANOS));
            }
        }
    }

    public long submittedPoint() {
        return timeline.submitted();
    }

    public void retire(TrackedVersion v, Destroyable d) {
        VersionUses.retire(v, deferred, d);
    }

    public void retireAfterOpenRecordings(Destroyable d) {
        retireAfterOpenRecordings(deferred, d);
    }

    public void retireAfterOpenRecordings(DeferredDestroyQueue queue, Destroyable d) {
        final Retirement waiting = new Retirement(queue, d);
        for (Recorder r : registry.snapshot()) {
            waiting.hold();
            if (!r.epochs().parkIfOpen(waiting)) waiting.submitted(0L);
        }
        waiting.submitted(submittedPoint());
    }

    public void retireAfterSubmitted(Destroyable d) {
        deferred.retire(submittedPoint(), d);
    }

    public void forget(TrackedImage image) {
        submitter.forget(image);
    }

    public void rollFrame() {
        final Recorder r = current();
        r.paceByFrames();
        nextSlot(r, "frame end");
    }

    public void rollCheckpoint() {
        nextSlot(current(), "checkpoint");
    }

    private void nextSlot(Recorder r, String reason) {
        flush(r, reason);
        roll(r);
        for (Recorder other : registry.snapshot()) {
            if (!other.isThreadAlive()) release(other);
            else if (other != r) other.requestFlush();
        }
    }

    private void roll(Recorder r) {
        final long value = r.nextSlot();
        if (value > timeline.knownCompleted()) waitFor(value, Z_FRAME_SLOT_WAIT);
        r.rolled();
        deferred.drain(timeline);
    }

    public void releaseCurrent() {
        final Recorder r = registry.current();
        if (r != null) release(r);
    }

    void release(Recorder r) {
        if (!r.claim()) return;
        boolean flushed = false;
        try {
            flush(r, "release");
            flushed = true;
        } finally {
            if (!flushed) r.returnClaim();
        }
        r.epochs().release();
        if (r.ownedByCurrentThread()) registry.release();
        else registry.remove(r);
        updateAlone();
        synchronized (releasedCounts) {
            r.counters().takeInto(releasedCounts);
        }
        deferred.retire(r.lastSubmitted(), () -> {
            submitter.awaitCallbacks(r.lastSubmitted());
            r.destroy();
        });
    }

    public void takeCounters(long[] out) {
        synchronized (releasedCounts) {
            for (int i = 0; i < RecorderCounters.COUNT; i++) {
                out[i] = releasedCounts[i];
                releasedCounts[i] = 0L;
            }
        }
        for (Recorder r : registry.snapshot()) {
            r.counters().takeInto(out);
        }
    }

    public boolean othersRecord() {
        final Recorder own = registry.current();
        for (Recorder r : registry.snapshot()) {
            if (r != own && r.isThreadAlive()) return true;
        }
        return false;
    }

    public boolean shutdown() {
        synchronized (this) {
            if (closed) return allEnded;
            closed = true;
        }
        final Recorder own = registry.current();
        if (own != null) {
            try {
                flush(own, "shutdown");
            } catch (RuntimeException | GpuDeviceLostError e) {
                LOG.error("The last commands of thread '{}' were not submitted", own.threadName(), e);
            }
        }
        try {
            submitter.closeAndWaitDeviceIdle();
        } catch (RuntimeException | GpuDeviceLostError e) {
            LOG.error("Shutting down without an idle device", e);
        }

        final ArrayList<Recorder> ended = new ArrayList<>();
        boolean live = false;
        for (Recorder r : registry.snapshot()) {
            if ((r == own || !r.isThreadAlive()) && r.claim()) {
                ended.add(r);
            } else {
                live = true;
                LOG.error("Thread '{}' still uses Vulkan during shutdown; its objects are not destroyed", r.threadName());
            }
        }
        for (Recorder r : ended) {
            r.abandonRecording(0L);
        }
        deferred.drainAll();
        for (Recorder r : ended) {
            r.epochs().release();
            r.destroy();
        }
        deferred.drainAll();
        registry.clear();
        if (live) return false;
        timeline.destroy();
        synchronized (this) {
            allEnded = true;
        }
        return true;
    }
}
