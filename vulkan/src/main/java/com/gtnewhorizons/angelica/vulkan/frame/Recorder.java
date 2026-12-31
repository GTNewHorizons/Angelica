package com.gtnewhorizons.angelica.vulkan.frame;

import com.gtnewhorizons.angelica.glsm.threading.ThreadRegistry;
import com.gtnewhorizons.angelica.vulkan.device.VulkanDevice;
import com.gtnewhorizons.angelica.vulkan.memory.Allocations;
import com.gtnewhorizons.angelica.vulkan.memory.Destroyable;
import com.gtnewhorizons.angelica.vulkan.memory.MemoryClass;
import com.gtnewhorizons.angelica.vulkan.memory.StreamingRing;
import com.gtnewhorizons.angelica.vulkan.sync.TimelineView;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.experimental.Accessors;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;

@Accessors(fluent = true)
public final class Recorder extends ThreadRegistry.Owned implements Destroyable {

    private static final Logger LOG = LogManager.getLogger("Angelica/Vulkan");

    private static final AtomicLong IDS = new AtomicLong();
    private static final int MAX_COMMANDS_PER_SUBMIT = 30_000;
    private static final long RETIRED_LIMIT_BYTES = 64L << 20;
    static final long SUBMIT_LIMIT_NANOS = TimeUnit.SECONDS.toNanos(1L);

    @Getter(AccessLevel.PACKAGE) private final long id = IDS.incrementAndGet();
    private final WeakReference<Thread> thread = new WeakReference<>(Thread.currentThread());
    @Getter(AccessLevel.PACKAGE) private final String threadName = Thread.currentThread().getName();
    private final Recorders recorders;
    @Getter private final RecorderCounters counters = new RecorderCounters();
    @Getter private final RecordingEpochs epochs = new RecordingEpochs();
    @Getter private final RecordingUses uses = new RecordingUses(epochs);
    private final SubmitBatch batch = new SubmitBatch();
    private final long[] slotPoints;
    @Getter private final CommandRecorder commands;
    @Getter private final UploadEncoder uploads;
    @Getter private final StreamingRing staging;
    @Getter private final StreamingRing uniforms;
    private final ArrayList<GlSyncTable.Sync> pendingSyncs = new ArrayList<>();
    private final ArrayList<RecorderLayer> layers = new ArrayList<>();
    @Getter private long frameNumber;
    private int work;
    private long retiredBytes;
    private boolean overworked;
    private boolean slotUsed;
    private boolean framePaced;
    private boolean serving;
    private final AtomicBoolean requested = new AtomicBoolean();
    private boolean releasing;
    private final AtomicLong givenUpEpoch = new AtomicLong();

    Recorder(Recorders recorders, VulkanDevice device, Allocations allocations, int framesInFlight) {
        this.recorders = recorders;
        slotPoints = new long[framesInFlight];
        final CommandPools pools = new CommandPools(device.handle(), device.caps().graphicsFamily(), framesInFlight);
        commands = new CommandRecorder(pools, epochs, counters, batch);
        uploads = new UploadEncoder(pools, uses);
        final RingHost ringHost = new RingHost();
        final int uniformAlignment = device.caps().limits().minUniformBufferOffsetAlignment();
        staging = new StreamingRing(allocations, MemoryClass.STAGING, ringHost, uniformAlignment);
        uniforms = new StreamingRing(allocations, MemoryClass.UNIFORMS, ringHost, uniformAlignment);
    }

    private final class RingHost implements StreamingRing.Host {
        @Override
        public void requestFlush() {
            requested.set(true);
        }

        @Override
        public void waitFor(long point) {
            recorders.waitFor(point);
        }

        @Override
        public TimelineView timeline() {
            return recorders.timeline();
        }
    }

    public void worked(int commands) {
        work += commands;
        if (work < MAX_COMMANDS_PER_SUBMIT) return;
        overworked = true;
        requested.set(true);
    }

    public void retired(long bytes) {
        retiredBytes += bytes;
        if (retiredBytes <= RETIRED_LIMIT_BYTES) return;
        retiredBytes = 0L;
        requested.set(true);
    }

    public int workRecorded() {
        return work;
    }

    public void serveRequests() {
        if (requested.getOpaque()) recorders.serve(this, true);
    }

    void serveRequestsWithoutWaiting() {
        if (requested.getOpaque()) recorders.serve(this, false);
    }

    boolean awaitSubmit(Recorder other, long epoch) {
        final GlSyncTable.Sync fence = new GlSyncTable.Sync(other);
        return !other.epochs.park(epoch, fence::resolve) || awaitSubmit(fence);
    }

    private boolean awaitSubmit(GlSyncTable.Sync fence) {
        final Recorder owner = fence.unsubmittedOwner();
        if (owner != null) owner.requestFlush();
        recorders.flush(this, "wait for another thread");
        final long point = fence.awaitSubmitted(SUBMIT_LIMIT_NANOS);
        if (point == GlSyncTable.Sync.NOT_SUBMITTED) return false;
        epochs.follow(point);
        return true;
    }

    public void followEnded(Recorder ended) {
        ended.requestFlush();
        final GlSyncTable.Sync fence = new GlSyncTable.Sync(ended);
        if (ended.epochs.parkIfOpen(fence::resolve)) follow(fence);
        epochs.follow(ended.lastSubmitted());
    }

    public boolean isAlone() {
        return recorders.alone;
    }

    public void addLayer(RecorderLayer layer) {
        layers.add(layer);
    }

    boolean isThreadAlive() {
        final Thread t = thread.get();
        return t != null && t.isAlive();
    }

    synchronized boolean claim() {
        if (releasing) return false;
        releasing = true;
        return true;
    }

    synchronized void returnClaim() {
        releasing = false;
    }

    void clearRequests() {
        requested.set(false);
    }

    void serving(boolean now) {
        serving = now;
    }

    void paceByFrames() {
        framePaced = true;
    }

    public boolean hasUsedSlot() {
        return slotUsed;
    }

    boolean giveUpOn(long epoch) {
        return givenUpEpoch.getAndSet(epoch) != epoch;
    }

    boolean isGivenUp(long epoch) {
        return givenUpEpoch.get() == epoch;
    }

    boolean isRollDue() {
        return slotUsed && (overworked || !framePaced) && !epochs.isOpen();
    }

    SubmitBatch endRecording() {
        commands.end();
        uploads.end(batch);
        return batch;
    }

    void submitted(long point) {
        if (point != 0L) markSlotUsed(point);
        close(point);
        if (!serving && isRollDue()) requested.set(true);
        settleRing();
    }

    void abandonRecording(long point) {
        commands.abandon();
        uploads.abandon();
        for (int i = 0; i < layers.size(); i++) {
            layers.get(i).abandoned(epochs);
        }
        close(point);
    }

    private void close(long point) {
        work = 0;
        retiredBytes = 0L;
        batch.clear();
        epochs.submitted(point);
        final long reached = epochs.lastSubmitted();
        for (int i = 0; i < pendingSyncs.size(); i++) {
            pendingSyncs.get(i).resolve(reached);
        }
        pendingSyncs.clear();
        counters.publish();
    }

    void settleRing() {
        if (epochs.isOpen()) return;
        staging.onSubmit(epochs.lastSubmitted());
        uniforms.onSubmit(epochs.lastSubmitted());
    }

    private int slot() {
        return (int) (frameNumber % slotPoints.length);
    }

    private void markSlotUsed(long point) {
        slotPoints[slot()] = point;
        slotUsed = true;
    }

    long nextSlot() {
        frameNumber++;
        return slotPoints[slot()];
    }

    void rolled() {
        slotUsed = false;
        overworked = false;
        commands.roll(slot());
        for (int i = 0; i < layers.size(); i++) {
            layers.get(i).rolled(epochs);
        }
    }

    @Override
    public void destroy() {
        for (int i = layers.size() - 1; i >= 0; i--) {
            layers.get(i).destroy();
        }
        layers.clear();
        staging.destroy();
        uniforms.destroy();
        commands.destroy();
    }

    boolean isRecording() {
        return epochs.isOpen() || !pendingSyncs.isEmpty();
    }

    public void follow(long point) {
        epochs.follow(point);
    }

    public long lastSubmitted() {
        return epochs.lastSubmitted();
    }

    void addPendingSync(GlSyncTable.Sync sync) {
        pendingSyncs.add(sync);
    }

    void flush() {
        recorders.flush(this, "fence");
    }

    void follow(GlSyncTable.Sync fence) {
        final Recorder owner = fence.unsubmittedOwner();
        if (!awaitSubmit(fence)) {
            LOG.warn("Thread '{}' has not submitted its GL calls for {} ms; thread '{}' continues without them", owner.threadName, TimeUnit.NANOSECONDS.toMillis(SUBMIT_LIMIT_NANOS), threadName);
        }
    }

    public void requestFlush() {
        if (isThreadAlive()) requested.set(true);
        else recorders.release(this);
    }
}
