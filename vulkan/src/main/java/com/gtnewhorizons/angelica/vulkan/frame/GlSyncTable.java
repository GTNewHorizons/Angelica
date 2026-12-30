package com.gtnewhorizons.angelica.vulkan.frame;

import com.gtnewhorizons.angelica.glsm.profiling.Tracy;
import com.gtnewhorizons.angelica.vulkan.sync.Timeline;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import org.lwjgl.opengl.GL32;

import java.util.concurrent.TimeUnit;

public final class GlSyncTable {

    private static final Tracy.ZoneId Z_SYNC_WAIT = Tracy.zoneId("vkSyncWait");

    private static final long ASK_AGAIN_NANOS = 50_000_000L;

    static final class Sync {
        static final long NOT_SUBMITTED = -1L;

        private Recorder unsubmitted;
        private long point;

        Sync(Recorder unsubmitted) {
            this(unsubmitted, NOT_SUBMITTED);
        }

        private Sync(Recorder unsubmitted, long point) {
            this.unsubmitted = unsubmitted;
            this.point = point;
        }

        synchronized void resolve(long submitted) {
            point = submitted;
            unsubmitted = null;
            notifyAll();
        }

        synchronized Recorder unsubmittedOwner() {
            return unsubmitted;
        }

        private synchronized long point() {
            return point;
        }

        long awaitSubmitted(long timeoutNanos) {
            final long start = System.nanoTime();
            boolean interrupted = false;
            try {
                while (true) {
                    final Recorder owner = unsubmittedOwner();
                    final long left = timeoutNanos - (System.nanoTime() - start);
                    if (owner != null) owner.requestFlush();
                    synchronized (this) {
                        if (point != NOT_SUBMITTED || left <= 0L) return point;
                        try {
                            TimeUnit.NANOSECONDS.timedWait(this, Math.min(left, ASK_AGAIN_NANOS));
                        } catch (InterruptedException _) {
                            interrupted = true;
                        }
                    }
                }
            } finally {
                if (interrupted) Thread.currentThread().interrupt();
            }
        }
    }

    private final Long2ObjectOpenHashMap<Sync> syncs = new Long2ObjectOpenHashMap<>();
    private long nextId = 1L;

    public long fence(Recorder caller) {
        final Sync sync;
        if (caller.isRecording()) {
            sync = new Sync(caller);
            caller.addPendingSync(sync);
            if (!caller.isAlone()) caller.flush();
        } else {
            sync = new Sync(null, caller.lastSubmitted());
        }
        synchronized (this) {
            final long id = nextId++;
            syncs.put(id, sync);
            return id;
        }
    }

    public int clientWait(long id, int flags, long timeoutNanos, Recorder caller, Recorders recorders) {
        final Sync sync = get(id);
        if (sync == null) return GL32.GL_WAIT_FAILED;
        final long timeout = timeoutNanos < 0L ? Long.MAX_VALUE : timeoutNanos;
        if (timeout == 0L) caller.serveRequestsWithoutWaiting();
        else caller.serveRequests();
        final Recorder owner = sync.unsubmittedOwner();
        if (owner == caller && (timeout != 0L || (flags & GL32.GL_SYNC_FLUSH_COMMANDS_BIT) != 0)) {
            caller.flush();
        } else if (owner != null) {
            owner.requestFlush();
            if (timeout != 0L) caller.flush();
        }
        final long submitted = sync.point();
        if (submitted != Sync.NOT_SUBMITTED && recorders.timeline().isComplete(submitted)) {
            return owner == null || timeout == 0L ? GL32.GL_ALREADY_SIGNALED : GL32.GL_CONDITION_SATISFIED;
        }
        if (timeout == 0L) return GL32.GL_TIMEOUT_EXPIRED;

        final long start = System.nanoTime();
        Tracy.beginCpuZone(Z_SYNC_WAIT);
        try {
            final long point = sync.awaitSubmitted(timeout);
            if (point == Sync.NOT_SUBMITTED) return GL32.GL_TIMEOUT_EXPIRED;
            final long left = Math.max(0L, timeout - (System.nanoTime() - start));
            return recorders.timeline().waitFor(point, left) ? GL32.GL_CONDITION_SATISFIED : GL32.GL_TIMEOUT_EXPIRED;
        } finally {
            Tracy.endZone();
            recorders.gpuWait.accept(System.nanoTime() - start);
        }
    }

    public boolean waitSync(long id, Recorder caller) {
        final Sync sync = get(id);
        if (sync == null) return false;
        final Recorder owner = sync.unsubmittedOwner();
        if (owner == null) caller.follow(sync.point());
        else if (owner != caller) caller.follow(sync);
        return true;
    }

    public int status(long id, Recorder caller, Timeline timeline) {
        final Sync sync = get(id);
        if (sync == null) return 0;
        caller.serveRequestsWithoutWaiting();
        final Recorder owner = sync.unsubmittedOwner();
        if (owner != null) owner.requestFlush();
        final long point = sync.point();
        return point != Sync.NOT_SUBMITTED && timeline.isComplete(point) ? GL32.GL_SIGNALED : GL32.GL_UNSIGNALED;
    }

    public synchronized boolean delete(long id) {
        return syncs.remove(id) != null;
    }

    private synchronized Sync get(long id) {
        return syncs.get(id);
    }
}
