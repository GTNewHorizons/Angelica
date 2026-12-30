package com.gtnewhorizons.angelica.vulkan.pipeline;

import com.gtnewhorizons.angelica.gpu.GpuDeviceLostError;
import com.gtnewhorizons.angelica.vulkan.pipeline.PipelineCache.Rank;
import com.gtnewhorizons.angelica.vulkan.shader.ProgramStages;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicInteger;

final class PipelineReplay {

    private static final Logger LOG = LogManager.getLogger("Angelica/Vulkan");

    final CompletableFuture<Void> done = new CompletableFuture<>();
    private final PipelineCache cache;
    private final PipelineLog log;
    private final String pack;
    private final Collection<ProgramStages> linked;
    private final boolean traced;
    private final AtomicInteger refused = new AtomicInteger();

    PipelineReplay(PipelineCache cache, PipelineLog log, String pack, Collection<ProgramStages> linked, boolean traced) {
        this.cache = cache;
        this.log = log;
        this.pack = pack;
        this.linked = linked;
        this.traced = traced;
    }

    int refused() {
        return refused.get();
    }

    void run() {
        if (done.isDone()) return;
        final List<Runnable> builds = new ArrayList<>();
        try {
            cache.loadSaved();
            final Long2ObjectOpenHashMap<List<ProgramStages>> programs = new Long2ObjectOpenHashMap<>();
            for (ProgramStages stages : linked) {
                programs.computeIfAbsent(stages.contentHash, _ -> new ArrayList<>()).add(stages);
            }
            for (byte[] row : log.rowsFor(pack, programs.keySet())) {
                for (ProgramStages stages : programs.get(ByteBuffer.wrap(row).getLong())) {
                    builds.add(() -> build(row, stages));
                }
            }
            final AtomicInteger left = new AtomicInteger(builds.size());
            for (Runnable build : builds) {
                cache.submit(Rank.ROWS, () -> {
                    try {
                        if (!done.isDone() && cache.awaitNoEviction()) build.run();
                    } finally {
                        if (left.decrementAndGet() == 0) done.complete(null);
                    }
                });
            }
        } catch (RuntimeException | Error e) {
            done.completeExceptionally(e);
            throw e;
        }
        if (builds.isEmpty()) done.complete(null);
    }

    private void build(byte[] row, ProgramStages stages) {
        try {
            final PipelineState state = PipelineLog.decode(row, stages);
            if (state == null) cache.computeAhead(stages);
            else cache.buildAhead(state);
        } catch (RuntimeException e) {
            if (cache.isEvicted(stages)) return;
            if (refused.getAndIncrement() == 0 && traced) LOG.debug("The first pipeline log row that this device or driver refused, for stages serial {}", stages.serial, e);
        } catch (GpuDeviceLostError e) {
            done.completeExceptionally(e);
        }
    }
}
