package com.gtnewhorizons.angelica.sdlgpu.pipeline;

import com.gtnewhorizons.angelica.config.SystemProperties;
import com.gtnewhorizons.angelica.gpu.BuildThreads;
import com.gtnewhorizons.angelica.sdlgpu.device.Device;
import com.gtnewhorizons.angelica.sdlgpu.shader.ShaderManager;
import com.gtnewhorizons.angelica.sdlgpu.shader.ShaderManager.ProgramObject;
import com.gtnewhorizons.angelica.spirv.transform.UscaledRetype;
import it.unimi.dsi.fastutil.longs.Long2LongOpenHashMap;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.longs.LongIterator;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.jetbrains.annotations.Nullable;

import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.function.IntToLongFunction;
import java.util.function.LongSupplier;
import java.util.function.Supplier;

import static org.lwjgl.sdl.SDLGPU.SDL_ReleaseGPUGraphicsPipeline;

public final class PipelineStore {
    private static final Logger LOG = LogManager.getLogger("Angelica-SDLGPU");

    static final long BAD_PIPELINE_SENTINEL = -1L;
    static final long LEFT_OUT = -2L;
    private static final long BUILD_AFTER_RELEASE_NANOS = TimeUnit.MILLISECONDS.toNanos(100L);
    private static final long LONGEST_PAUSE_NANOS = TimeUnit.SECONDS.toNanos(1L);
    private static final long UNTIL_NOTIFIED = Long.MAX_VALUE;

    private static final class Job {
        final @Nullable ProgramObject program;
        boolean running;

        Job(@Nullable ProgramObject program, boolean running) {
            this.program = program;
            this.running = running;
        }
    }

    private final Device device;
    private final Long2LongOpenHashMap map = new Long2LongOpenHashMap();
    private final Long2ObjectOpenHashMap<Job> jobs = new Long2ObjectOpenHashMap<>();
    private final LongOpenHashSet failedAhead = new LongOpenHashSet();
    private final BuildThreads workers = new BuildThreads(BuildThreads.shaderThreads(), "Angelica SDL GPU pipelines", Thread.NORM_PRIORITY - 1, new LinkedBlockingQueue<>());
    private boolean stopped = SystemProperties.SDL_DISABLE_ASYNC_PIPELINES;
    private int releasing;
    private long lastRelease = System.nanoTime() - BUILD_AFTER_RELEASE_NANOS;
    private long longestPauseEnd;
    private int heldUp;
    private volatile IntToLongFunction bufferHandleResolver;
    private int livenessGen = 1;

    final Set<Long> loggedMismatch = ConcurrentHashMap.newKeySet();
    final Set<Long> loggedTypeZeroAttrib = ConcurrentHashMap.newKeySet();
    final Set<Long> loggedDeadBufferAttrib = ConcurrentHashMap.newKeySet();
    final Set<Long> loggedFormatSubstitution = ConcurrentHashMap.newKeySet();

    public PipelineStore(Device device) {
        this.device = device;
        map.defaultReturnValue(0L);
    }

    Device device() { return device; }

    public void setBufferHandleResolver(IntToLongFunction resolver) { this.bufferHandleResolver = resolver; }
    IntToLongFunction bufferHandleResolver() { return bufferHandleResolver; }

    public void bumpLivenessGen() { livenessGen++; }
    int livenessGen() { return livenessGen; }

    public interface VertexVariantResolver {
        ShaderManager.VertexVariant resolve(int program, long key, List<UscaledRetype.Attrib> attribs);
    }

    private volatile VertexVariantResolver vertexVariantResolver;

    public void setVertexVariantResolver(VertexVariantResolver resolver) { this.vertexVariantResolver = resolver; }
    VertexVariantResolver vertexVariantResolver() { return vertexVariantResolver; }

    synchronized long find(long key) {
        return usable(map.get(key));
    }

    private static long usable(long pipeline) {
        return pipeline == BAD_PIPELINE_SENTINEL ? 0L : pipeline;
    }

    public long getOrBuild(long key, LongSupplier builder) {
        final Job job;
        synchronized (this) {
            final long hit = map.get(key);
            if (hit != 0L) return usable(hit);
            heldUp++;
            await(() -> jobs.get(key) instanceof Job other && other.running ? UNTIL_NOTIFIED : 0L);
            final long ready = map.get(key);
            if (ready != 0L) return usable(ready);
            job = new Job(null, true);
            jobs.put(key, job);
        }
        long built = 0L;
        try {
            built = builder.getAsLong();
        } finally {
            finish(key, job, built);
        }
        return usable(built);
    }

    synchronized boolean start(long key, ProgramObject program, Supplier<@Nullable LongSupplier> description) {
        if (stopped || failedAhead.contains(key) || map.containsKey(key)) return false;
        if (jobs.containsKey(key)) return true;
        final LongSupplier build = description.get();
        if (build == null) return false;
        final Job job = new Job(program, false);
        jobs.put(key, job);
        workers.execute(() -> buildAhead(key, job, build));
        return true;
    }

    private void buildAhead(long key, Job job, LongSupplier build) {
        if (!claim(key, job)) return;
        long built = 0L;
        try {
            built = build.getAsLong();
        } catch (RuntimeException | Error e) {
            LOG.error("A background pipeline build failed, the draw builds it again", e);
        } finally {
            finish(key, job, built);
        }
    }

    private synchronized boolean claim(long key, Job job) {
        await(() -> jobs.get(key) == job ? pause() : 0L);
        job.running = jobs.get(key) == job;
        return job.running;
    }

    private long pause() {
        if (releasing > 0) return UNTIL_NOTIFIED;
        final long now = System.nanoTime();
        return Math.min(lastRelease + BUILD_AFTER_RELEASE_NANOS - now, longestPauseEnd - now);
    }

    private synchronized void finish(long key, Job job, long built) {
        jobs.remove(key);
        if (built != 0L) map.put(key, built);
        else if (job.program != null) failedAhead.add(key);
        notifyAll();
    }

    public synchronized void releaseProgram(ProgramObject program) {
        final long start = System.nanoTime();
        if (start - lastRelease >= BUILD_AFTER_RELEASE_NANOS) longestPauseEnd = start + LONGEST_PAUSE_NANOS;
        jobs.values().removeIf(job -> job.program == program && !job.running);
        releasing++;
        await(() -> jobs.values().stream().anyMatch(job -> job.program == program && job.running) ? UNTIL_NOTIFIED : 0L);
        releasing--;
        lastRelease = System.nanoTime();
        longestPauseEnd += lastRelease - start;
        notifyAll();
    }

    private void await(LongSupplier nanosToWait) {
        boolean interrupted = false;
        for (long nanos = nanosToWait.getAsLong(); nanos > 0L; nanos = nanosToWait.getAsLong()) {
            try {
                TimeUnit.NANOSECONDS.timedWait(this, nanos);
            } catch (InterruptedException _) {
                interrupted = true;
            }
        }
        if (interrupted) Thread.currentThread().interrupt();
    }

    public void stopBackground() {
        synchronized (this) {
            stopped = true;
            jobs.values().removeIf(job -> !job.running);
            notifyAll();
        }
        workers.stop();
    }

    public void shutdown() {
        synchronized (this) {
            LOG.info("Pipelines: {} draws were held up by a build", heldUp);
            final LongIterator it = map.values().iterator();
            while (it.hasNext()) {
                final long v = it.nextLong();
                if (v != BAD_PIPELINE_SENTINEL) SDL_ReleaseGPUGraphicsPipeline(device.getDevice(), v);
            }
            map.clear();
        }
        loggedMismatch.clear();
        loggedTypeZeroAttrib.clear();
        loggedDeadBufferAttrib.clear();
        loggedFormatSubstitution.clear();
    }
}
