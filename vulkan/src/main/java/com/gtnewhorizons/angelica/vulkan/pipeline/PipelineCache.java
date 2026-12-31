package com.gtnewhorizons.angelica.vulkan.pipeline;

import com.gtnewhorizons.angelica.glsm.profiling.Tracy;
import com.gtnewhorizons.angelica.glsm.shader.ShaderCacheIO;
import com.gtnewhorizons.angelica.glsm.shader.ShaderDiskCache;
import com.gtnewhorizons.angelica.glsm.shader.ShaderType;
import com.gtnewhorizons.angelica.gpu.BuildThreads;
import com.gtnewhorizons.angelica.gpu.GpuDeviceLostError;
import com.gtnewhorizons.angelica.vulkan.device.DeviceFeature;
import com.gtnewhorizons.angelica.vulkan.device.Vk;
import com.gtnewhorizons.angelica.vulkan.device.VkCaps;
import com.gtnewhorizons.angelica.vulkan.device.VulkanException;
import com.gtnewhorizons.angelica.vulkan.memory.Destroyable;
import com.gtnewhorizons.angelica.vulkan.pipeline.PipelineKey.Library;
import com.gtnewhorizons.angelica.vulkan.shader.ProgramStages;
import lombok.Getter;
import lombok.experimental.Accessors;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.jetbrains.annotations.Nullable;
import org.lwjgl.PointerBuffer;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.system.MemoryUtil;
import org.lwjgl.vulkan.VK10;
import org.lwjgl.vulkan.VkDevice;
import org.lwjgl.vulkan.VkPhysicalDeviceProperties;
import org.lwjgl.vulkan.VkPipelineCacheCreateInfo;

import java.nio.ByteBuffer;
import java.nio.LongBuffer;
import java.util.Arrays;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.PriorityBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Consumer;
import java.util.function.LongSupplier;

public final class PipelineCache {

    private static final Logger LOG = LogManager.getLogger("Angelica/Vulkan");
    private static final Tracy.ZoneId Z_BUILD = Tracy.zoneId("vkPipelineBuild");
    private static final Tracy.ZoneId Z_LIBRARY = Tracy.zoneId("vkPipelineLibrary");
    private static final Tracy.ZoneId Z_OPTIMIZE = Tracy.zoneId("vkPipelineOptimize", Tracy.COLOR_WORKER);

    private static final String DISK_LAYER = "vk-pipeline";
    private static final int DRIVERS_KEPT = 2;
    private static final int MAX_BYTES = 64 << 20;
    private static final long OPTIMIZE_AFTER_EVICTION_NANOS = TimeUnit.MILLISECONDS.toNanos(100L);
    private static final long LOG_SAVE_INTERVAL_NANOS = TimeUnit.SECONDS.toNanos(30L);
    private static final long CACHE_SAVE_INTERVAL_NANOS = TimeUnit.MINUTES.toNanos(5L);
    private static final long QUIET_BEFORE_SAVE_NANOS = TimeUnit.SECONDS.toNanos(10L);

    enum Rank { DRAW, FIRST, LINK, ROWS, SAVE }

    private record Task(Rank rank, long number, Runnable body) implements Runnable, Comparable<Task> {
        @Override
        public void run() {
            guarded(body);
        }

        @Override
        public int compareTo(Task other) {
            final int order = rank.compareTo(other.rank);
            return order != 0 ? order : Long.compare(number, other.number);
        }
    }

    private static final class Workers extends BuildThreads {
        private final AtomicLong tasks = new AtomicLong();

        Workers(int threads, String name, int priority) {
            super(threads, name, priority, new PriorityBlockingQueue<>());
        }

        void execute(Rank rank, Runnable body) {
            super.execute(new Task(rank, tasks.getAndIncrement(), body));
        }
    }

    private static final class DrawTimes {
        private int built;
        private int waited;
        private int leftOut;
        private long nanos;
        private long longest;

        synchronized void add(boolean build, long took) {
            if (build) built++;
            else waited++;
            nanos += took;
            longest = Math.max(longest, took);
        }

        synchronized void leaveOut() {
            leftOut++;
        }

        synchronized String counts() {
            return "built in draws: " + built + ", waited for in draws: " + waited;
        }

        synchronized String take() {
            final String text = built + " built and " + waited + " waited for in draws, " + millis(nanos) + " ms, the longest " + millis(longest) + " ms, " + leftOut + " draws left out";
            built = waited = leftOut = 0;
            nanos = longest = 0L;
            return text;
        }
    }

    @Accessors(fluent = true)
    public static final class Pipeline {
        @Getter final PipelineKey key;
        final boolean ahead;
        boolean busy;
        @Nullable Throwable failure;
        private volatile long handle;
        private volatile boolean evicted;

        Pipeline(PipelineKey key, boolean ahead) {
            this.key = key;
            this.ahead = ahead;
        }

        public long handle() {
            return handle;
        }

        boolean isEvicted() {
            return evicted;
        }

        void evict() {
            evicted = true;
        }

        long replace(long next) {
            final long replaced = handle;
            handle = next;
            return replaced;
        }
    }

    private static final Library[] LIBRARIES = Library.values();

    private final VkDevice device;
    private final VkCaps caps;
    private final Consumer<Destroyable> retireAfterOpenRecordings;
    private final long cacheOfEarlyBuilds;
    private long vkCache;
    private final Object saving = new Object();
    private volatile boolean loaded;
    private volatile boolean loadAsked;
    private volatile boolean unsaved;
    private long savedBytes;
    private volatile long lastBuild = System.nanoTime();
    private long lastCacheSave = System.nanoTime() - CACHE_SAVE_INTERVAL_NANOS;
    private final PipelineFactory factory;
    private final BuildTable table = new BuildTable();
    private final Map<PipelineKey, Boolean> started = new ConcurrentHashMap<>();
    private final PipelineLog pipelineLog;
    private final Set<CompletableFuture<Void>> replays = ConcurrentHashMap.newKeySet();
    private String replayedPack = "";
    private boolean packKnown;
    private @Nullable String reportedPack;
    private final AtomicInteger builtAhead = new AtomicInteger();
    private final AtomicLong aheadNanos = new AtomicLong();
    private final DrawTimes inDraws = new DrawTimes();
    private long lastLogSave = System.nanoTime();
    private final Workers shaderBuilds;
    private final BuildThreads optimizedLinks;

    public PipelineCache(VkDevice device, VkCaps caps, Consumer<Destroyable> retireAfterOpenRecordings) {
        this.device = device;
        this.caps = caps;
        this.retireAfterOpenRecordings = retireAfterOpenRecordings;
        this.pipelineLog = new PipelineLog(caps);
        this.cacheOfEarlyBuilds = createVkCache(null);
        this.vkCache = cacheOfEarlyBuilds;
        this.factory = new PipelineFactory(device, cacheOfEarlyBuilds, caps);
        this.shaderBuilds = new Workers(BuildThreads.shaderThreads(), "Angelica Vulkan shader builds", Thread.NORM_PRIORITY - 1);
        this.optimizedLinks = new BuildThreads(1, "Angelica Vulkan pipeline links", Thread.MIN_PRIORITY, new LinkedBlockingQueue<>());
    }

    public @Nullable Pipeline find(PipelineKey key) {
        return table.find(key);
    }

    public Pipeline get(PipelineKey key, PipelineState state) {
        final Pipeline known = table.find(key);
        return known != null ? known : build(key, state, true);
    }

    public @Nullable Pipeline getOrStart(PipelineKey key, PipelineState state) {
        final Pipeline known = table.find(key);
        if (known != null) return known;
        if (caps.has(DeviceFeature.GRAPHICS_PIPELINE_LIBRARY) || isEvicted(state.stages) || started.remove(key, true)) return build(key, state, true);
        startBuild(key, state, false);
        inDraws.leaveOut();
        return null;
    }

    public void prepare(PipelineKey key, PipelineState state) {
        if (table.find(key) == null) startBuild(key, state, true);
    }

    private void startBuild(PipelineKey key, PipelineState state, boolean maySettle) {
        if (started.containsKey(key)) return;
        final PipelineState copy = PipelineLog.copy(state);
        final PipelineKey own = key.copy();
        if (started.putIfAbsent(own, false) != null) return;
        submit(Rank.DRAW, () -> buildStarted(own, copy, maySettle));
    }

    private void buildStarted(PipelineKey key, PipelineState state, boolean maySettle) {
        boolean done = false;
        try {
            loadSaved();
            if (maySettle && !awaitNoEviction()) return;
            if (table.find(key) == null) build(key, state, false);
            pipelineLog.record(state);
            done = true;
        } catch (RuntimeException | GpuDeviceLostError e) {
            if (!isEvicted(state.stages)) LOG.debug("Building a pipeline of stages serial {} ahead of its draw failed; the draw builds it again", state.stages.serial, e);
        } finally {
            if (done) started.remove(key);
            else started.replace(key, true);
        }
    }

    public Pipeline compute(ProgramStages stages, PipelineKey scratch) {
        computeKey(stages, scratch);
        final Pipeline known = table.find(scratch);
        return known != null ? known : buildCompute(stages, scratch, true);
    }

    synchronized PipelineReplay replay(String pack, Collection<ProgramStages> linked, boolean traced) {
        if (!pack.equals(replayedPack)) {
            for (CompletableFuture<Void> earlier : replays) {
                earlier.cancel(false);
            }
            replayedPack = pack;
        }
        packKnown = true;
        pipelineLog.open(pack);
        return start(new PipelineReplay(this, pipelineLog, pack, linked, traced));
    }

    public synchronized void linked(ProgramStages stages) {
        if (packKnown) start(new PipelineReplay(this, pipelineLog, replayedPack, List.of(stages), false));
    }

    private PipelineReplay start(PipelineReplay replay) {
        replays.add(replay.done);
        replay.done.whenComplete((_, _) -> replays.remove(replay.done));
        submit(Rank.FIRST, replay::run);
        return replay;
    }

    void submit(Rank rank, Runnable body) {
        shaderBuilds.execute(rank, body);
    }

    public void packReloaded(String pack, Collection<ProgramStages> linked) {
        final boolean announced;
        synchronized (this) {
            announced = pack.equals(replayedPack);
        }
        final String name = pack.isEmpty() ? "no shader pack" : "'" + pack + "'";
        final boolean logged = announced && !(pack.isEmpty() && name.equals(reportedPack));
        final PipelineReplay replay = replay(pack, linked, logged);
        if (!logged) return;
        final String before = reportedPack == null ? "Before" : "Since the load of " + reportedPack;
        final String drawn = inDraws.take();
        reportedPack = name;
        final long start = System.nanoTime();
        replay.done.whenComplete((_, failure) -> LOG.info("Pipelines for {}: {} built ahead, {} ms of worker time, ready after {} ms, {} saved pipelines not usable{}. {}: {}",
            name, builtAhead.getAndSet(0), millis(aheadNanos.getAndSet(0L)), millis(System.nanoTime() - start), replay.refused(), failure == null ? "" : ", stopped early", before, drawn));
    }

    public String drawCounts() {
        return inDraws.counts();
    }

    private static long millis(long nanos) {
        return TimeUnit.NANOSECONDS.toMillis(nanos);
    }

    boolean awaitNoEviction() {
        return table.awaitNoEvictionFor(OPTIMIZE_AFTER_EVICTION_NANOS);
    }

    public void saveLogWhenDue() {
        final long now = System.nanoTime();
        if (now - lastLogSave >= LOG_SAVE_INTERVAL_NANOS) {
            lastLogSave = now;
            if (pipelineLog.isDirty()) submit(Rank.LINK, pipelineLog::save);
        }
        if (unsaved && now - lastBuild >= QUIET_BEFORE_SAVE_NANOS && now - lastCacheSave >= CACHE_SAVE_INTERVAL_NANOS && replays.isEmpty()) {
            lastCacheSave = now;
            submit(Rank.SAVE, this::save);
        }
    }

    public void buildAhead(PipelineState state) {
        final PipelineKey key = new PipelineKey().encode(state);
        if (table.find(key) != null) return;
        loadSaved();
        build(key, state, false);
    }

    void computeAhead(ProgramStages stages) {
        final PipelineKey key = new PipelineKey();
        computeKey(stages, key);
        if (table.find(key) == null) buildCompute(stages, key, false);
    }

    boolean isEvicted(ProgramStages stages) {
        return table.isEvicted(stages.serial);
    }

    private static void computeKey(ProgramStages stages, PipelineKey into) {
        Arrays.fill(into.words, 0L);
        into.words[PipelineKey.STAGES] = stages.serial;
    }

    private Pipeline buildCompute(ProgramStages stages, PipelineKey key, boolean inDraw) {
        final boolean[] built = new boolean[1];
        final long start = System.nanoTime();
        final Pipeline pipeline;
        try {
            pipeline = table.get(key, !inDraw, timed(Z_BUILD, () -> {
                built[0] = true;
                return factory.createCompute(stages);
            }));
        } finally {
            if (inDraw) countInDraw(built[0], start);
        }
        if (!built[0]) return pipeline;
        if (inDraw) pipelineLog.recordCompute(stages);
        else countAhead(start);
        return pipeline;
    }

    private void countAhead(long start) {
        builtAhead.incrementAndGet();
        aheadNanos.addAndGet(System.nanoTime() - start);
    }

    private void countInDraw(boolean built, long start) {
        inDraws.add(built, System.nanoTime() - start);
        if (loaded || loadAsked || !ShaderDiskCache.isEnabled()) return;
        loadAsked = true;
        submit(Rank.FIRST, this::loadSaved);
    }

    public void prebuild(PipelineState state) {
        if (!usesLibraries(state.stages)) return;
        submit(Rank.LINK, () -> {
            try {
                loadSaved();
                final PipelineKey key = new PipelineKey().encode(state);
                library(Library.FRAGMENT_SHADER, key, state, true);
                library(Library.PRE_RASTERIZATION, key, state, true);
            } catch (IllegalStateException e) {
                if (!table.isEvicted(state.stages.serial)) throw e;
            }
        });
    }

    public void prebuildCompute(ProgramStages stages) {
        submit(Rank.LINK, () -> {
            try {
                loadSaved();
                computeAhead(stages);
            } catch (VulkanException e) {
                LOG.debug("Building the compute pipeline of stages serial {} at link failed; its dispatch builds it again", stages.serial, e);
            } catch (IllegalStateException e) {
                if (!table.isEvicted(stages.serial)) throw e;
            }
        });
    }

    public void evict(ProgramStages stages) {
        final List<Pipeline> gone = table.evict(stages.serial);
        started.keySet().removeIf(key -> key.stagesSerial() == stages.serial);
        if (!gone.isEmpty()) retireAfterOpenRecordings.accept(() -> destroy(gone));
    }

    private Pipeline build(PipelineKey key, PipelineState state, boolean inDraw) {
        final ProgramStages stages = state.stages;
        final boolean fromLibraries = usesLibraries(stages);
        final long[] libraries = new long[LIBRARIES.length];
        final boolean[] built = new boolean[1];
        final long start = System.nanoTime();
        final Pipeline pipeline;
        try {
            pipeline = table.get(key, !inDraw, timed(Z_BUILD, () -> {
                built[0] = true;
                if (!fromLibraries) return factory.create(state);
                for (Library library : LIBRARIES) {
                    libraries[library.ordinal()] = library(library, key, state, !inDraw);
                }
                return factory.link(libraries, stages, false);
            }));
        } finally {
            if (inDraw) countInDraw(built[0], start);
        }
        if (!built[0]) return pipeline;
        if (inDraw) pipelineLog.record(state);
        else countAhead(start);
        if (fromLibraries) optimizedLinks.execute(() -> guarded(() -> optimize(pipeline, libraries, stages)));
        return pipeline;
    }

    private boolean usesLibraries(ProgramStages stages) {
        return caps.has(DeviceFeature.GRAPHICS_PIPELINE_LIBRARY) && stages.module(ShaderType.FRAGMENT) != 0L;
    }

    private long library(Library library, PipelineKey whole, PipelineState state, boolean ahead) {
        return table.get(whole.library(library), ahead, timed(Z_LIBRARY, () -> factory.createLibrary(library, state))).handle();
    }

    private void optimize(Pipeline pipeline, long[] libraries, ProgramStages stages) {
        if (!table.awaitNoEvictionFor(OPTIMIZE_AFTER_EVICTION_NANOS)) return;
        final long fast = table.rebuild(pipeline, timed(Z_OPTIMIZE, () -> factory.link(libraries, stages, true)));
        if (fast != 0L) retireAfterOpenRecordings.accept(() -> factory.destroy(fast));
    }

    private static void guarded(Runnable body) {
        try {
            body.run();
        } catch (RuntimeException | Error e) {
            LOG.error("A background pipeline build failed; draws use or build what they need themselves", e);
        }
    }

    private LongSupplier timed(Tracy.ZoneId zone, LongSupplier build) {
        return () -> {
            Tracy.beginCpuZone(zone);
            try {
                final long built = build.getAsLong();
                lastBuild = System.nanoTime();
                unsaved = true;
                return built;
            } finally {
                Tracy.endZone();
            }
        };
    }

    public void stopBackground() {
        final boolean first = !shaderBuilds.isShutdown();
        optimizedLinks.shutdown();
        optimizedLinks.getQueue().clear();
        shaderBuilds.stop();
        optimizedLinks.stop();
        if (first && reportedPack != null) LOG.info("Pipelines at the end, since the load of {}: {}", reportedPack, inDraws.take());
    }

    public void destroy() {
        stopBackground();
        destroy(table.close());
        save();
        VK10.vkDestroyPipelineCache(device, cacheOfEarlyBuilds, null);
        if (vkCache != cacheOfEarlyBuilds) VK10.vkDestroyPipelineCache(device, vkCache, null);
    }

    private void destroy(List<Pipeline> pipelines) {
        for (Pipeline pipeline : pipelines) {
            if (pipeline.handle() != 0L) factory.destroy(pipeline.handle());
        }
    }

    public void save() {
        try {
            pipelineLog.save();
            saveDriverCache();
        } catch (RuntimeException | Error e) {
            LOG.error("The pipeline cache was not saved", e);
        }
    }

    private void saveDriverCache() {
        if (!unsaved || !ShaderDiskCache.isEnabled()) return;
        synchronized (saving) {
            loadSaved();
            unsaved = false;
            boolean done = false;
            try (MemoryStack stack = MemoryStack.stackPush()) {
                done = writeIfNew(stack);
            } finally {
                if (!done) unsaved = true;
            }
        }
    }

    private boolean writeIfNew(MemoryStack stack) {
        final PointerBuffer size = stack.mallocPointer(1);
        Vk.check(VK10.vkGetPipelineCacheData(device, vkCache, size, null), "vkGetPipelineCacheData");
        final long bytes = size.get(0);
        if (bytes == savedBytes) return true;
        final ShaderDiskCache.Key key = ShaderDiskCache.key(layer(properties(device, stack)));
        if (bytes > MAX_BYTES) {
            LOG.info("The pipeline cache has grown to {} KB, the next start begins with an empty one", bytes >> 10);
            ShaderDiskCache.remove(key);
            savedBytes = bytes;
            return true;
        }
        final byte[] data = vkCacheData(size);
        if (data == null || !ShaderDiskCache.put(key, data)) return false;
        savedBytes = data.length;
        ShaderDiskCache.keepNewestSubLayers(DISK_LAYER, DRIVERS_KEPT);
        return true;
    }

    void loadSaved() {
        if (loaded || !ShaderDiskCache.isEnabled()) return;
        synchronized (saving) {
            if (loaded) return;
            try (MemoryStack stack = MemoryStack.stackPush()) {
                final VkPhysicalDeviceProperties properties = properties(device, stack);
                final String layer = layer(properties);
                final String owner = properties.deviceNameString() + ", driver version 0x" + Integer.toHexString(properties.driverVersion());
                final byte[] saved = ShaderDiskCache.get(ShaderDiskCache.key(layer));
                if (saved == null) {
                    LOG.info("No usable pipeline cache on disk for {}, starting with an empty one", owner);
                } else {
                    ShaderDiskCache.touchLayer(layer);
                    use(saved, owner);
                }
            }
            loaded = true;
        }
    }

    private void use(byte[] saved, String owner) {
        final long start = System.nanoTime();
        try {
            vkCache = createVkCache(saved);
            factory.use(vkCache);
        } catch (VulkanException e) {
            LOG.warn("The driver rejected the {} KB of saved pipelines for {}, starting with an empty cache", saved.length >> 10, owner, e);
            return;
        }
        savedBytes = saved.length;
        LOG.info("Loaded {} KB of saved pipelines for {} in {} ms", saved.length >> 10, owner, millis(System.nanoTime() - start));
    }

    private byte @Nullable [] vkCacheData(PointerBuffer size) {
        final ByteBuffer data = MemoryUtil.memAlloc(Math.toIntExact(size.get(0)));
        try {
            final int result = VK10.vkGetPipelineCacheData(device, vkCache, size, data);
            return result == VK10.VK_SUCCESS ? ShaderCacheIO.toHeap(data.limit((int) size.get(0))) : null;
        } finally {
            MemoryUtil.memFree(data);
        }
    }

    private long createVkCache(byte @Nullable [] saved) {
        final ByteBuffer initial = saved == null ? null : ShaderCacheIO.toNative(saved);
        try (MemoryStack stack = MemoryStack.stackPush()) {
            final LongBuffer cache = stack.mallocLong(1);
            Vk.check(VK10.vkCreatePipelineCache(device, VkPipelineCacheCreateInfo.calloc(stack).sType$Default().pInitialData(initial), null, cache), "vkCreatePipelineCache");
            return cache.get(0);
        } finally {
            MemoryUtil.memFree(initial);
        }
    }

    private static VkPhysicalDeviceProperties properties(VkDevice device, MemoryStack stack) {
        final VkPhysicalDeviceProperties properties = VkPhysicalDeviceProperties.malloc(stack);
        VK10.vkGetPhysicalDeviceProperties(device.getPhysicalDevice(), properties);
        return properties;
    }

    private static String layer(VkPhysicalDeviceProperties properties) {
        return DISK_LAYER + '/' + ShaderDiskCache.key(DISK_LAYER).i(properties.vendorID()).i(properties.deviceID()).i(properties.driverVersion()).bytes(ShaderCacheIO.toHeap(properties.pipelineCacheUUID())).hex();
    }
}
