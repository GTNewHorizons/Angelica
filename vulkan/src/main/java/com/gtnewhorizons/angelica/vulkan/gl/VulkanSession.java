package com.gtnewhorizons.angelica.vulkan.gl;

import com.gtnewhorizons.angelica.glsm.GLStateManager;
import com.gtnewhorizons.angelica.glsm.backend.RenderBackend;
import com.gtnewhorizons.angelica.glsm.threading.ThreadRegistry;
import com.gtnewhorizons.angelica.vulkan.descriptor.DescriptorLayoutCache;
import com.gtnewhorizons.angelica.vulkan.device.DeviceFeature;
import com.gtnewhorizons.angelica.vulkan.device.VkCaps;
import com.gtnewhorizons.angelica.vulkan.device.VulkanDevice;
import com.gtnewhorizons.angelica.vulkan.device.VulkanInstance;
import com.gtnewhorizons.angelica.vulkan.frame.Recorders;
import com.gtnewhorizons.angelica.vulkan.memory.Allocations;
import com.gtnewhorizons.angelica.vulkan.memory.Destroyable;
import com.gtnewhorizons.angelica.vulkan.pipeline.PipelineCache;
import com.gtnewhorizons.angelica.vulkan.present.PresentLimits;
import com.gtnewhorizons.angelica.vulkan.query.QueryManager;
import com.gtnewhorizons.angelica.vulkan.resource.FormatTable;
import com.gtnewhorizons.angelica.vulkan.resource.ImageAllocator;
import com.gtnewhorizons.angelica.vulkan.resource.SamplerCache;
import com.gtnewhorizons.angelica.vulkan.resource.SamplerMapping;
import com.gtnewhorizons.angelica.vulkan.resource.TexelFormats;
import com.gtnewhorizons.angelica.vulkan.resource.VertexFormats;
import org.jetbrains.annotations.Nullable;
import org.lwjgl.vulkan.VkPhysicalDevice;

import java.util.ArrayDeque;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Consumer;

public final class VulkanSession {

    private static volatile @Nullable VulkanSession engaged;

    public final VulkanInstance instance;
    public final VulkanDevice device;
    public final VkCaps caps;
    public final Recorders recorders;
    final Allocations allocations;
    final FormatTable formats;
    final VertexFormats vertexFormats;
    final TexelFormats texelFormats;
    final Consumer<Destroyable> retireAfterOpenRecordings;
    final ImageAllocator images;
    final DescriptorLayoutCache layouts;
    final SamplerMapping samplerMapping;
    final SamplerCache samplerCache;
    final PipelineCache pipelines;
    final FallbackTextures fallbacks;
    private final ThreadRegistry<RecorderState> states = new ThreadRegistry<>(new RecorderState[0]);

    final GlLimits limits;
    final Getters getters;
    final Syncs syncs;
    final Buffers buffers;
    final VertexArrays vertexArrays;
    final Textures textures;
    final TextureParams textureParams;
    final TexelBuffers texelBuffers;
    final Samplers samplers;
    final Framebuffers framebuffers;
    final Programs programs;
    final InternalPasses passes;
    final Draws draws;
    final Dispatches dispatches;
    final QueryManager queries;
    final Contexts contexts;
    final FrameCalls frames;
    final VulkanNativeAccess access;
    final List<VulkanWindowOutput> extraWindows = new CopyOnWriteArrayList<>();
    final DebugCalls debug;
    final DebugLines debugLines;

    private VulkanSession(VulkanInstance instance, VulkanDevice device, PresentLimits presentLimits) {
        final ArrayDeque<Destroyable> undo = new ArrayDeque<>();
        try {
            this.instance = instance;
            this.device = device;
            caps = device.caps();
            allocations = new Allocations(device);
            recorders = new Recorders(device, allocations, RenderBackend.MAX_FRAMES_IN_FLIGHT, this::waitedForGpu);
            undo.push(recorders::shutdown);
            final VkPhysicalDevice physicalDevice = device.handle().getPhysicalDevice();
            formats = FormatTable.of(physicalDevice);
            vertexFormats = VertexFormats.of(physicalDevice);
            texelFormats = TexelFormats.of(physicalDevice, formats, caps.has(DeviceFeature.MAINTENANCE_5));
            retireAfterOpenRecordings = recorders::retireAfterOpenRecordings;
            images = new ImageAllocator(device, recorders::forget);
            layouts = new DescriptorLayoutCache(device.handle());
            undo.push(layouts::destroyAll);
            samplerMapping = new SamplerMapping(SamplerMapping.Limits.of(caps));
            samplerCache = new SamplerCache(device.handle(), caps.limits().maxSamplerAllocationCount());
            undo.push(samplerCache::destroy);
            pipelines = new PipelineCache(device.handle(), caps, recorders::retireAfterOpenRecordings);
            undo.push(pipelines::destroy);
            undo.push(recorders::shutdown);
            fallbacks = new FallbackTextures(images, formats, recorders, samplerMapping, samplerCache);
            undo.push(fallbacks::destroy);
            undo.push(recorders::shutdown);

            limits = new GlLimits(caps);
            getters = new Getters(this);
            syncs = new Syncs(this);
            buffers = new Buffers(this);
            vertexArrays = new VertexArrays(buffers);
            textures = new Textures(this);
            textureParams = new TextureParams(this);
            texelBuffers = new TexelBuffers(this);
            samplers = new Samplers(this);
            framebuffers = new Framebuffers(this);
            programs = new Programs(this);
            passes = new InternalPasses(this);
            draws = new Draws(this);
            dispatches = new Dispatches(this);
            queries = new QueryManager(this);
            contexts = new Contexts(this);
            frames = new FrameCalls(this, presentLimits);
            access = new VulkanNativeAccess(this);
            debug = new DebugCalls(this);
            debugLines = new DebugLines(this);
            recorders.releaseCurrent();
        } catch (Throwable t) {
            while (!undo.isEmpty()) {
                undo.pop().destroy();
            }
            throw t;
        }
    }

    public static synchronized VulkanSession engage(VulkanInstance instance, VulkanDevice device, PresentLimits presentLimits) {
        if (engaged != null) throw new IllegalStateException("a Vulkan session is engaged already");
        final VulkanSession session = new VulkanSession(instance, device, presentLimits);
        engaged = session;
        return session;
    }

    public void openWindow(GameWindow window, long handle) {
        if (!isEngaged()) throw new IllegalStateException("this Vulkan session is not engaged");
        frames.openWindow(window, handle);
    }

    static @Nullable VulkanSession engaged() {
        return engaged;
    }

    boolean isEngaged() {
        return engaged == this;
    }

    public RecorderState recorder() {
        final RecorderState state = states.current();
        return state != null ? state : register();
    }

    @Nullable RecorderState knownRecorder() {
        return states.current();
    }

    private RecorderState register() {
        return states.register(new RecorderState(this, recorders.current()));
    }

    boolean hasContext() {
        return GLStateManager.isMainThread() || contexts.isCurrent();
    }

    void requireContext() {
        if (!hasContext()) throw new IllegalStateException("a GL call that needs a context was made on thread '" + Thread.currentThread().getName() + "', which has no GL context");
    }

    public RecorderState operation() {
        final RecorderState state = recorder();
        state.recorder.serveRequests();
        return state;
    }

    RecorderState contextOperation() {
        RecorderState state = states.current();
        if (state == null) {
            requireContext();
            state = register();
        }
        state.recorder.serveRequests();
        return state;
    }

    void submitRecorded() {
        final RecorderState state = states.current();
        if (state != null) recorders.flush(state.recorder, "before a wait");
    }

    void releaseWithoutContext() {
        if (!hasContext()) releaseRecorder();
    }

    void releaseRecorder() {
        recorders.releaseCurrent();
        states.release();
    }

    void forget(RecorderState state) {
        states.remove(state);
    }

    public void sharedContextCreated() {
        contexts.sharedCreated();
    }

    private void waitedForGpu(long nanos) {
        if (isEngaged()) frames.waitedForGpu(nanos);
    }

    public boolean shutdown() {
        synchronized (VulkanSession.class) {
            if (!isEngaged()) throw new IllegalStateException("this Vulkan session is not engaged");
            engaged = null;
        }
        try {
            return destroyAll();
        } finally {
            debug.shutdown();
        }
    }

    private boolean destroyAll() {
        extraWindows.forEach(VulkanWindowOutput::close);
        final boolean closed = extraWindows.isEmpty() & frames.shutdown();
        pipelines.stopBackground();
        if (!closed) {
            pipelines.save();
            return false;
        }
        if (!recorders.othersRecord()) programs.destroy();
        passes.destroy();
        contexts.destroy();
        final boolean ended = recorders.shutdown();
        states.clear();
        if (!ended) {
            pipelines.save();
            return false;
        }
        access.shutdown();
        pipelines.destroy();
        framebuffers.destroy();
        textures.destroy();
        buffers.destroy();
        fallbacks.destroy();
        samplerCache.destroy();
        layouts.destroyAll();
        device.destroy();
        return true;
    }
}
