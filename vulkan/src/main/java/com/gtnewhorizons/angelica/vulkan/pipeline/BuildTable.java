package com.gtnewhorizons.angelica.vulkan.pipeline;

import com.gtnewhorizons.angelica.gpu.GpuDeviceLostError;
import com.gtnewhorizons.angelica.vulkan.pipeline.PipelineCache.Pipeline;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.function.LongSupplier;

final class BuildTable {

    private static final long NO_PROGRAM = 0L;

    private final Map<PipelineKey, Pipeline> entries = new HashMap<>();
    private final Long2ObjectOpenHashMap<List<Pipeline>> byProgram = new Long2ObjectOpenHashMap<>();
    private final LongOpenHashSet evicted = new LongOpenHashSet();
    private long lastEviction = System.nanoTime();
    private int settling;
    private boolean closed;

    synchronized @Nullable Pipeline find(PipelineKey key) {
        final Pipeline entry = entries.get(key);
        return entry != null && entry.handle() != 0L ? entry : null;
    }

    Pipeline get(PipelineKey key, boolean ahead, LongSupplier build) {
        final Pipeline entry;
        synchronized (this) {
            for (Pipeline known; (known = entries.get(key)) != null; ) {
                awaitIdle(known, true);
                requireLive(known);
                if (!known.ahead || known.failure == null || known.failure instanceof GpuDeviceLostError) return built(known);
            }
            entry = enter(key.copy(), ahead);
        }
        final long handle;
        try {
            handle = build.getAsLong();
            if (handle == 0L) throw new IllegalStateException("The build of " + key + " returned no handle");
        } catch (RuntimeException | Error e) {
            fail(entry, e);
            throw e;
        }
        synchronized (this) {
            entry.replace(handle);
            idle(entry);
            requireLive(entry);
        }
        return entry;
    }

    long rebuild(Pipeline entry, LongSupplier build) {
        synchronized (this) {
            if (entry.isEvicted()) return 0L;
            entry.busy = true;
        }
        try {
            return entry.replace(build.getAsLong());
        } finally {
            synchronized (this) {
                idle(entry);
            }
        }
    }

    List<Pipeline> evict(long program) {
        synchronized (this) {
            evicted.add(program);
            final boolean closing = closed;
            final List<Pipeline> owned = byProgram.remove(program);
            if (owned == null) return List.of();
            for (Pipeline entry : owned) {
                entries.remove(entry.key);
            }
            settle(owned);
            return closing ? List.of() : owned;
        }
    }

    List<Pipeline> close() {
        synchronized (this) {
            closed = true;
            final List<Pipeline> all = new ArrayList<>(entries.values());
            entries.clear();
            settle(all);
            byProgram.clear();
            return all;
        }
    }

    synchronized boolean isEvicted(long program) {
        return evicted.contains(program);
    }

    synchronized boolean awaitNoEvictionFor(long nanos) {
        try {
            while (true) {
                final long left = lastEviction + nanos - System.nanoTime();
                if (settling > 0) wait();
                else if (left > 0L) TimeUnit.NANOSECONDS.timedWait(this, left);
                else return true;
            }
        } catch (InterruptedException _) {
            return false;
        }
    }

    private void settle(List<Pipeline> gone) {
        settling++;
        for (Pipeline entry : gone) {
            entry.evict();
        }
        for (Pipeline entry : gone) {
            awaitIdle(entry, false);
        }
        lastEviction = System.nanoTime();
        settling--;
        notifyAll();
    }

    private Pipeline enter(PipelineKey key, boolean ahead) {
        if (closed) throw new IllegalStateException("The pipeline cache is destroyed");
        final long program = key.stagesSerial();
        if (evicted.contains(program)) throw gone(key);
        final Pipeline entry = new Pipeline(key, ahead);
        entry.busy = true;
        entries.put(key, entry);
        if (program != NO_PROGRAM) byProgram.computeIfAbsent(program, _ -> new ArrayList<>()).add(entry);
        return entry;
    }

    private synchronized void fail(Pipeline entry, Throwable failure) {
        entry.failure = failure;
        if (!entry.isEvicted()) {
            entries.remove(entry.key);
            final List<Pipeline> owned = byProgram.get(entry.key.stagesSerial());
            if (owned != null) owned.remove(entry);
        }
        idle(entry);
    }

    private void idle(Pipeline entry) {
        entry.busy = false;
        notifyAll();
    }

    private static Pipeline built(Pipeline entry) {
        if (entry.failure instanceof Error e) throw e;
        if (entry.failure instanceof RuntimeException e) throw e;
        return entry;
    }

    private void awaitIdle(Pipeline entry, boolean orBuilt) {
        boolean interrupted = false;
        while (entry.busy && !(orBuilt && entry.handle() != 0L)) {
            try {
                wait();
            } catch (InterruptedException _) {
                interrupted = true;
            }
        }
        if (interrupted) Thread.currentThread().interrupt();
    }

    private static void requireLive(Pipeline entry) {
        if (entry.isEvicted()) throw gone(entry.key);
    }

    private static IllegalStateException gone(PipelineKey key) {
        return new IllegalStateException("The program of " + key + " was relinked or deleted");
    }
}
