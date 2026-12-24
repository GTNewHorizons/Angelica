package com.gtnewhorizons.angelica.sdlgpu;

import com.gtnewhorizons.angelica.glsm.hooks.GLSMHooks;
import com.gtnewhorizons.angelica.sdlgpu.compute.VertexWriteReplayer;
import com.gtnewhorizons.angelica.sdlgpu.compute.VoxelizationDispatcher;
import com.gtnewhorizons.angelica.config.SystemProperties;
import com.gtnewhorizons.angelica.glsm.CaptureGate;
import com.gtnewhorizons.angelica.glsm.GLContextState;
import com.gtnewhorizons.angelica.glsm.GLSMAttribStack;
import com.gtnewhorizons.angelica.glsm.GLSMPrograms;
import com.gtnewhorizons.angelica.glsm.GLStateManager;
import com.gtnewhorizons.angelica.glsm.GLTypes;
import com.gtnewhorizons.angelica.glsm.profiling.Tracy;
import com.gtnewhorizons.angelica.glsm.backend.BackendOptions;
import com.gtnewhorizons.angelica.glsm.backend.GLDebugMessageListener;
import com.gtnewhorizons.angelica.glsm.backend.MainThreadPump;
import com.gtnewhorizons.angelica.glsm.backend.VertexWriteReplaySetup;
import me.eigenraven.lwjgl3ify.client.MainThreadExec;
import org.lwjglx.Lwjgl3ifyEventLoop;
import com.gtnewhorizons.angelica.glsm.backend.VSyncMode;
import com.gtnewhorizons.angelica.glsm.backend.RenderBackend;
import com.gtnewhorizons.angelica.glsm.backend.ScreenCapture;
import com.gtnewhorizons.angelica.glsm.backend.convert.PrimitiveSupport;
import com.gtnewhorizons.angelica.glsm.hooks.GLSMConfig;
import com.gtnewhorizons.angelica.glsm.shader.GlslVulkanPreprocess;
import com.gtnewhorizons.angelica.glsm.shader.ShaderType;
import com.gtnewhorizons.angelica.glsm.texture.TextureInfo;
import com.gtnewhorizons.angelica.glsm.texture.TextureInfoCache;
import com.gtnewhorizons.angelica.glsm.texture.TextureStaging;
import com.gtnewhorizons.angelica.sdlgpu.compute.ComputeBinder;
import com.gtnewhorizons.angelica.sdlgpu.device.Device;
import com.gtnewhorizons.angelica.sdlgpu.device.SDLDrawable;
import com.gtnewhorizons.angelica.sdlgpu.device.Submits;
import com.gtnewhorizons.angelica.sdlgpu.frame.ContextState;
import com.gtnewhorizons.angelica.sdlgpu.frame.FenceTracker;
import com.gtnewhorizons.angelica.sdlgpu.frame.FrameManager;
import com.gtnewhorizons.angelica.sdlgpu.frame.FrameManager.FrameState;
import com.gtnewhorizons.angelica.sdlgpu.frame.Presenter;
import com.gtnewhorizons.retrofuturabootstrap.MainStartOnFirstThread;
import com.gtnewhorizons.angelica.sdlgpu.pipeline.AttachmentClear;
import com.gtnewhorizons.angelica.sdlgpu.pipeline.DepthMipChain;
import com.gtnewhorizons.angelica.sdlgpu.pipeline.DepthStencilReadback;
import com.gtnewhorizons.angelica.sdlgpu.pipeline.DrawDispatch;
import com.gtnewhorizons.angelica.sdlgpu.pipeline.FFPTrace;
import com.gtnewhorizons.angelica.sdlgpu.pipeline.FullscreenPass;
import com.gtnewhorizons.angelica.sdlgpu.pipeline.MovedSamplerConversion;
import com.gtnewhorizons.angelica.sdlgpu.pipeline.PipelineApplier;
import com.gtnewhorizons.angelica.sdlgpu.pipeline.PipelineCache;
import com.gtnewhorizons.angelica.sdlgpu.pipeline.PipelineStore;
import com.gtnewhorizons.angelica.sdlgpu.pipeline.VertexAttribs;
import com.gtnewhorizons.angelica.glsm.backend.BufferParams;
import com.gtnewhorizons.angelica.sdlgpu.resource.ByteRegionCopy;
import com.gtnewhorizons.angelica.sdlgpu.resource.ColorSource;
import com.gtnewhorizons.angelica.glsm.backend.CopyRectClip;
import com.gtnewhorizons.angelica.sdlgpu.resource.FBOClearTracker;
import com.gtnewhorizons.angelica.sdlgpu.resource.FboState;
import com.gtnewhorizons.angelica.sdlgpu.resource.FormatMap;
import com.gtnewhorizons.angelica.sdlgpu.resource.Image3DClear;
import com.gtnewhorizons.angelica.sdlgpu.resource.MappedRange;
import com.gtnewhorizons.angelica.sdlgpu.resource.PersistentBufferSync;
import com.gtnewhorizons.angelica.gpu.texture.PackState;
import com.gtnewhorizons.angelica.gpu.texture.PixelCodec;
import com.gtnewhorizons.angelica.sdlgpu.resource.PersistentMapping;
import com.gtnewhorizons.angelica.sdlgpu.resource.PixelOps;
import com.gtnewhorizons.angelica.sdlgpu.resource.PixelPack;
import com.gtnewhorizons.angelica.sdlgpu.resource.ResourceManager;
import com.gtnewhorizons.angelica.sdlgpu.resource.ReadbackShadows;
import com.gtnewhorizons.angelica.sdlgpu.resource.TextureOps;
import com.gtnewhorizons.angelica.sdlgpu.resource.TextureSamplerState;
import com.gtnewhorizons.angelica.sdlgpu.resource.TransferThread;
import com.gtnewhorizons.angelica.sdlgpu.sampler.MovedSamplerCopies;
import com.gtnewhorizons.angelica.sdlgpu.sampler.SamplerBinder;
import com.gtnewhorizons.angelica.sdlgpu.sampler.StorageBufferBinder;
import com.gtnewhorizons.angelica.sdlgpu.sampler.StorageTextureBinder;
import com.gtnewhorizons.angelica.sdlgpu.shader.ShaderManager;
import com.gtnewhorizons.angelica.sdlgpu.shader.ShaderManager.UniformEntry;
import com.gtnewhorizons.angelica.sdlgpu.splash.SplashDispatcher;
import com.gtnewhorizons.angelica.sdlgpu.frame.OffscreenTarget;
import com.gtnewhorizons.angelica.sdlgpu.util.DebugLabels;
import com.gtnewhorizons.angelica.sdlgpu.util.SdlDebugMessages;
import com.gtnewhorizons.angelica.gpu.debug.DebugMessageRelay;
import com.gtnewhorizons.angelica.glsm.threading.ThreadRegistry;

import it.unimi.dsi.fastutil.ints.IntOpenHashSet;
import it.unimi.dsi.fastutil.longs.LongArrayFIFOQueue;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL12;
import org.lwjgl.opengl.GL13;
import org.lwjgl.opengl.GL14;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL30;
import org.lwjgl.opengl.GL31;
import org.lwjgl.opengl.GL32;
import org.lwjgl.opengl.GL42;
import org.lwjgl.opengl.GL40;
import org.lwjgl.opengl.GL43;
import org.lwjgl.opengl.GL44;
import org.lwjgl.opengl.GL45;
import org.lwjgl.opengl.GL46;
import org.lwjgl.opengl.EXTTextureFilterAnisotropic;

import java.nio.ByteBuffer;
import java.nio.DoubleBuffer;
import java.nio.FloatBuffer;
import java.nio.IntBuffer;
import java.nio.ShortBuffer;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BiConsumer;

import org.lwjgl.util.spvc.Spvc;
import org.taumc.glsl.grammar.GLSLParser;
import org.lwjgl.sdl.SDLGPU;
import org.lwjgl.sdl.SDL_GPUBlitInfo;
import org.lwjgl.sdl.SDLTimer;
import org.lwjgl.sdl.SDL_GPUBufferLocation;
import org.lwjgl.sdl.SDL_GPUTextureLocation;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.system.MemoryUtil;
import org.lwjgl.system.Pointer;
import org.lwjglx.opengl.Display;

import me.eigenraven.lwjgl3ify.api.DisplayEvents;
import com.gtnewhorizons.angelica.gpu.compat.Lwjgl3GLCapabilitiesShim;
import com.gtnewhorizons.angelica.spirv.link.UniformMemberInfo;
import com.gtnewhorizons.angelica.spirv.link.UniformNames;
import com.gtnewhorizons.angelica.spirv.object.ShaderObject;
import me.eigenraven.lwjgl3ify.api.GLCapabilitiesOverride;

import static org.lwjgl.sdl.SDLGPU.*;
import static org.lwjgl.sdl.SDLSurface.SDL_FLIP_HORIZONTAL;
import static org.lwjgl.sdl.SDLSurface.SDL_FLIP_HORIZONTAL_AND_VERTICAL;
import static org.lwjgl.sdl.SDLSurface.SDL_FLIP_NONE;
import static org.lwjgl.sdl.SDLSurface.SDL_FLIP_VERTICAL;

/** SDL GPU implementation of {@link RenderBackend}. */
public class SDLGPURenderBackend extends RenderBackend {
    private static final Logger LOG = LogManager.getLogger("Angelica-SDLGPU");

    private static final Tracy.ZoneId Z_SDL_INDIRECT_DRAW = Tracy.zoneId("sdlIndirectDraw", Tracy.COLOR_TERRAIN);

    private final Device device = SDLGPUGate.device();
    private final FrameManager frameManager = new FrameManager(device);
    private volatile Presenter presenter;
    private final ResourceManager resourceManager = new ResourceManager(device, frameManager);
    private final Image3DClear image3DClear = new Image3DClear();
    private final ShaderManager shaderManager = new ShaderManager(device);
    private final PipelineStore pipelineStore = new PipelineStore(device);
    private final FullscreenPass fullscreenPass = new FullscreenPass(shaderManager, device);

    private String cachedRenderer;
    private String cachedVendor;
    private String cachedVersion;
    private String cachedExtensions = "";
    private int[] cachedSwapchainFormatArray;

    private DebugLabels debugLabels;


    private final FenceTracker fenceTracker = new FenceTracker(device, frameManager);
    private final LongArrayFIFOQueue frameSyncs = new LongArrayFIFOQueue();
    private final FBOClearTracker fboClearTracker = new FBOClearTracker(frameManager, resourceManager, shaderManager);
    private final SamplerBinder samplerBinder = new SamplerBinder(device, resourceManager, shaderManager);
    private final MovedSamplerConversion movedSamplerConversion = new MovedSamplerConversion(frameManager, pipelineStore, fullscreenPass);
    private final MovedSamplerCopies movedSamplerCopies = new MovedSamplerCopies(device, frameManager, resourceManager, movedSamplerConversion);
    private final StorageTextureBinder storageTextureBinder = new StorageTextureBinder(resourceManager, shaderManager, movedSamplerCopies);
    private final StorageBufferBinder storageBufferBinder = new StorageBufferBinder(resourceManager, shaderManager);
    private final ComputeBinder computeBinder = new ComputeBinder(device, frameManager, resourceManager, shaderManager, samplerBinder, fboClearTracker);
    private final VoxelizationDispatcher voxelizationDispatcher = new VoxelizationDispatcher(computeBinder);
    private final VertexAttribs vertexAttribs = new VertexAttribs();
    private final TextureOps textureOps = new TextureOps(device, frameManager, resourceManager, fboClearTracker);
    private final ReadbackShadows readbackShadows = new ReadbackShadows(device, resourceManager, fenceTracker);
    private final PersistentBufferSync persistentSync = new PersistentBufferSync(frameManager, resourceManager,
        new PersistentBufferSync.UploadSink() {
            @Override public void enqueue(TransferThread.DeferredUpload upload) {
                noteTransferUse(s(), ((TransferThread.StagingReadUpload) upload).dstGpuBuffer);
                enqueueUpload(upload);
            }
            @Override public long nextSeq() { return TransferThread.nextSeq(); }
        });
    private final PipelineApplier pipelineApplier = new PipelineApplier(frameManager, resourceManager, shaderManager, pipelineStore, fboClearTracker, persistentSync, samplerBinder, storageTextureBinder, storageBufferBinder, movedSamplerCopies);
    private final VertexWriteReplayer vertexWriteReplayer = new VertexWriteReplayer(shaderManager, resourceManager, pipelineApplier, computeBinder, SDLGPURenderBackend::s);
    private final AttachmentClear attachmentClear = new AttachmentClear(frameManager, pipelineStore, fullscreenPass);
    private final DepthStencilReadback depthStencilReadback = new DepthStencilReadback(frameManager, resourceManager, pipelineStore, fullscreenPass, fboClearTracker);
    private final DepthMipChain depthMipChain = new DepthMipChain(frameManager, resourceManager, pipelineStore, fullscreenPass);
    private final DrawDispatch drawDispatch = new DrawDispatch(frameManager, resourceManager, pipelineApplier);
    private final FFPTrace ffpTrace = SystemProperties.FFP_TRACE ? new FFPTrace(resourceManager) : null;

    private final IntOpenHashSet missingProgramWarned = new IntOpenHashSet();
    private final LongOpenHashSet warnedBufferOps = new LongOpenHashSet();

    private boolean droppedCopyWarned;
    private ByteBuffer pboReadScratch;
    private boolean droppedSsboWriteWarned;
    private boolean depthClearSuppressedWarned;
    private boolean stencilClearSuppressedWarned;
    private boolean partialClearFallbackWarned;
    private final DeferredCopyOp deferredCopyOp = new DeferredCopyOp();

    private TransferThread transferThread;

    private volatile boolean shutdown;

    private volatile OffscreenTarget splashTarget;
    private volatile boolean splashTeardownPending;

    private static final ThreadRegistry<ContextState> registeredStates = new ThreadRegistry<>(new ContextState[0]);

    private static ContextState s() {
        final ContextState st = registeredStates.current();
        return st != null ? st : registerState();
    }

    private static ContextState registerState() {
        final ContextState st = new ContextState();
        for (int i = 0; i < ContextState.MAX_VERTEX_ATTRIBS; i++) st.attribDefaults[i * 4 + 3] = 1.0f;
        st.attribDefaults[4] = 1.0f; st.attribDefaults[5] = 1.0f;
        st.attribDefaults[6] = 1.0f;
        return registeredStates.register(st);
    }

    private void markAllPipelineInputDirty() {
        pipelineStore.bumpLivenessGen();
        for (ContextState st : registeredStates.snapshot()) st.pipeline.markInputDirty();
    }

    @Override public void invalidateStateMirror() {
        s().invalidateMirror();
    }

    public static final int CTR_SLOT_WRITES = 0;
    public static final int CTR_SLOT_WRITES_ELIDED = 1;
    public static final int CTR_SSBO_BINDS = 2;
    public static final int CTR_KEY_RECOMPUTES = 3;
    public static final int CTR_FAST_PATH_HITS = 4;
    public static final int CTR_INPUT_HASH_LOOPS = 5;
    public static final int CTR_INPUT_HASH_HITS = 6;
    public static final int CTR_COUNT = 7;

    public static void takeContextCounters(int[] out) {
        Arrays.fill(out, 0);
        for (ContextState st : registeredStates.snapshot()) {
            out[CTR_SLOT_WRITES] += st.slotWrites;
            out[CTR_SLOT_WRITES_ELIDED] += st.slotWritesElided;
            out[CTR_SSBO_BINDS] += st.ssboBinds;
            out[CTR_KEY_RECOMPUTES] += st.pipeline.keyRecomputes;
            out[CTR_FAST_PATH_HITS] += st.pipeline.fastPathHits;
            out[CTR_INPUT_HASH_LOOPS] += st.pipeline.inputHashLoopRuns;
            out[CTR_INPUT_HASH_HITS] += st.pipeline.inputHashHits;
            st.slotWrites = 0;
            st.slotWritesElided = 0;
            st.ssboBinds = 0;
            st.pipeline.keyRecomputes = 0;
            st.pipeline.fastPathHits = 0;
            st.pipeline.inputHashLoopRuns = 0;
            st.pipeline.inputHashHits = 0;
        }
    }

    private void releaseUniformStagingAllThreads(ShaderManager.ProgramObject prog) {
        for (ContextState st : registeredStates.snapshot()) st.releaseUniformStaging(prog);
    }



    @Override public void onPersistentBufferWrite(int glId, long offset, long size) {
        if (!persistentSync.onPersistentBufferWrite(glId, offset, size)) {
            warnInvalidBufferOp("persistent write out of range", glId);
        }
    }

    @Override public void onPostWindowCreate(long window) {
        buildCachedStrings();
        if (window != 0L) populateGLCapabilities();
    }

    @Override public void prewarmShader(String transformedSource, GLSLParser.Translation_unitContext bodyTree, int headerLen, int glShaderType) {
        ShaderManager.prewarmSpirv(transformedSource, bodyTree, headerLen, glShaderType);
    }

    @Override public void clearShaderPrewarmCache() { shaderManager.clearSourceCaches(); }

    private boolean hasWindow() {
        return device.getClaimedWindow() != 0L;
    }

    @Override public void init() {
        final boolean lwjglDebugFlag = GLStateManager.getInitConfig() != null && GLStateManager.getInitConfig().isLwjglDebug();
        final boolean enableMarkers = lwjglDebugFlag || CaptureGate.enabledAtStartup();
        debugLabels = new DebugLabels(frameManager, enableMarkers);
        if (enableMarkers) {
            LOG.info("SDL-GPU debug markers ENABLED (lwjglDebug={}, angelica.debug.markers={}, captureTool={})", lwjglDebugFlag, SystemProperties.DEBUG_MARKERS, CaptureGate.TOOL_ATTACHED);
        }
        frameManager.setResourceManager(resourceManager);
        device.setLossDiagnostics(resourceManager::describeGpuState);
        frameManager.setBeforeEndCopyPassCallback(() -> resourceManager.flushBatchedUploads(frameManager.getCopyPass()));
        frameManager.setBeforeSubmitCallback(() -> {
            endComputeDispatchBatch();
            textureOps.drainPendingMipGen();
            drainDeferredPersistentRegions(s());
            debugLabels.popAutoDebugGroup(s());
        });
        frameManager.setAfterPresentCallback(() -> {
            frameManager.requestFlushOnAllRegisteredFrames();
            resourceManager.drainPendingFreeShadows();
        });
        GLSMHooks.LOADING_CHECKPOINT
            .addListener(event -> {
                if (!GLStateManager.isSplashComplete()) {
                    if (Thread.currentThread() == GLStateManager.getMainThread()) {
                        SplashDispatcher.tryDispatch(this, splashTarget, false);
                    }
                } else if (splashTarget != null) {
                    splashTeardownPending = true;
                }
                if (event.requiresSync) {
                    frameManager.requestSyncFlushOnAllRegisteredFrames();
                } else {
                    frameManager.requestFlushOnAllRegisteredFrames();
                }
            });
        pipelineApplier.setDeferredUploadSink(this::enqueuePreCopied);
        frameManager.setRenderPassEndHook(vertexWriteReplayer::flush);
        resourceManager.setTextureReplaceHook(this::flushVertexWritesBeforeTextureChange);
        resourceManager.setPendingImageWrites(vertexWriteReplayer::pendingCapturesUse);
        resourceManager.setTextureReleaseListener(movedSamplerCopies::releaseCopyOf);
        resourceManager.setTextureHandleMovedListener((oldHandle, newHandle) -> FBOClearTracker.movePendingClears(s(), oldHandle, newHandle));
        frameManager.setPreRenderPassHook(() -> {
            final ContextState st = s();
            pipelineApplier.flushUniformBlocks(st);
            if (st.deferUploads) {
                drainDeferredPersistentRegions(st);
                return;
            }
            int mask = st.attribDefaultsDirtyMask;
            if (st.attribDefaultsRingBase != 0) mask = (1 << ContextState.MAX_VERTEX_ATTRIBS) - 1;
            if (mask == 0) return;
            final long dummyVBO = resourceManager.getOrCreateDummyVertexBuffer();
            if (dummyVBO == 0) return;
            st.attribDefaultsDirtyMask = 0;
            final long copyPass = frameManager.ensureCopyPass();
            resourceManager.uploadAttribDefaults(copyPass, st.attribDefaults, mask);
            frameManager.endCopyPassIfActive();
            if (st.attribDefaultsRingBase != 0) {
                st.attribDefaultsRingBase = 0;
                st.bumpAttribStateGen();
            }
        });
        if (hasWindow()) DisplayEvents.addPreSwapchainInvalidatingChangeListener(SDLGPUGate.sdlGpuPreSwapchainInvalidatingCallback());
        GLSMConfig.expandVertexFormats = true;
        resourceManager.cachePreferredDepthFormats();
        cachedSwapchainFormatArray = new int[]{
            hasWindow() ? device.getSwapchainTextureFormat() : resourceManager.mapTextureFormat(GL11.GL_RGBA8)
        };
        PipelineCache.setSwapchainFormats(cachedSwapchainFormatArray);
        if (hasWindow()) {
            LOG.warn("Swapchain texture format: 0x{} (12=B8G8R8A8_UNORM, 53=B8G8R8A8_SRGB, 4=R8G8B8A8_UNORM)", Integer.toHexString(cachedSwapchainFormatArray[0]));
        }
        pipelineStore.setBufferHandleResolver(resourceManager::getBufferHandle);
        pipelineStore.setVertexVariantResolver(shaderManager::getOrBuildVertexVariant);
        resourceManager.setBufferLivenessListener(this::markAllPipelineInputDirty);
        shaderManager.setUniformReleaseListener(this::releaseUniformStagingAllThreads);
        fenceTracker.setUnresolvedFenceFlush(this::midFrameFenceFlush);
        frameManager.setMainThread(GLStateManager.getMainThread());
        if (!SystemProperties.DISABLE_SDL_PRESENTER_THREAD) {
            presenter = new Presenter(frameManager, MainStartOnFirstThread.instance(), Pump.INSTANCE);
            frameManager.setPresenter(presenter);
            LOG.info("SDL presenter thread enabled: presents run on '{}'", device.getWindowThread() != null ? device.getWindowThread().getName() : "window thread");
        }

        if (hasWindow()) {
            final int splashW = Math.max(1, Display.getWidth());
            final int splashH = Math.max(1, Display.getHeight());
            final int[] maxDesktop = device.getMaxDesktopSizePixels();
            final int splashTexW = Math.max(splashW, maxDesktop[0]);
            final int splashTexH = Math.max(splashH, maxDesktop[1]);
            splashTarget = new OffscreenTarget();
            splashTarget.create(device, resourceManager, splashTexW, splashTexH, device.getSwapchainTextureFormat());
            SplashDispatcher.seedDrawnSize(splashW, splashH);
            LOG.info("Splash offscreen target {}x{} (window {}x{}, max desktop {}x{})", splashTexW, splashTexH, splashW, splashH, maxDesktop[0], maxDesktop[1]);
        }

        Lwjgl3GLCapabilitiesShim.installFunctionProvider();
        Lwjgl3GLCapabilitiesShim.installOnCurrentThread(advertisedCapabilities());

        LOG.info("SDLGPURenderBackend initialized: renderer={}, version={}", cachedRenderer, cachedVersion);
    }

    private void buildCachedStrings() {
        String gpuName = device.getDeviceName();
        String driver = device.getDriverName();
        String version = device.getDriverVersion();

        StringBuilder renderer = new StringBuilder(gpuName);
        renderer.append(" (SDL GPU/").append(driver);
        if (!version.isEmpty()) {
            renderer.append(", ").append(version);
        }
        renderer.append(')');
        cachedRenderer = renderer.toString();

        cachedVersion = "4.6 (Core Profile Equivalent) [SDL GPU/" + driver + "]";

        String nameLower = gpuName.toLowerCase(Locale.ROOT);
        if (nameLower.startsWith("amd") || nameLower.contains("radeon")) {
            cachedVendor = "AMD";
        } else if (nameLower.startsWith("nvidia") || nameLower.contains("geforce") || nameLower.contains("quadro")) {
            cachedVendor = "NVIDIA Corporation";
        } else if (nameLower.startsWith("intel") || nameLower.contains("intel")) {
            cachedVendor = "Intel";
        } else if (nameLower.contains("mesa") || nameLower.contains("llvmpipe")) {
            cachedVendor = "Mesa";
        } else {
            cachedVendor = "SDL GPU";
        }
    }

    private static final String[] ADVERTISED_EXTENSIONS = {
        "GL_ARB_framebuffer_object", "GL_ARB_vertex_array_object", "GL_ARB_vertex_buffer_object",
        "GL_ARB_vertex_shader", "GL_ARB_fragment_shader", "GL_ARB_shader_objects",
        "GL_ARB_shading_language_100", "GL_ARB_texture_non_power_of_two", "GL_ARB_multitexture",
        "GL_ARB_sampler_objects", "GL_ARB_uniform_buffer_object", "GL_ARB_map_buffer_range",
        "GL_ARB_copy_buffer", "GL_ARB_copy_image", "GL_ARB_blend_func_extended", "GL_ARB_explicit_attrib_location",
        "GL_ARB_texture_storage", "GL_ARB_texture_swizzle", "GL_ARB_depth_clamp",
        "GL_ARB_seamless_cube_map", "GL_ARB_sync",
        "GL_ARB_draw_elements_base_vertex", "GL_ARB_instanced_arrays", "GL_ARB_draw_instanced",
        "GL_ARB_provoking_vertex", "GL_ARB_compute_shader", "GL_ARB_shader_storage_buffer_object",
        "GL_ARB_shader_image_load_store", "GL_ARB_buffer_storage", "GL_ARB_clear_texture",
        "GL_ARB_clear_buffer_object",
        "GL_EXT_framebuffer_object", "GL_EXT_framebuffer_blit", "GL_EXT_framebuffer_multisample",
        "GL_EXT_framebuffer_sRGB", "GL_EXT_texture_filter_anisotropic",
        "GL_EXT_texture_compression_s3tc", "GL_EXT_blend_func_separate",
        "GL_EXT_blend_equation_separate", "GL_EXT_texture_sRGB", "GL_EXT_shader_image_load_store",
        "GL_EXT_gpu_shader4", "GL_KHR_debug",
    };

    private static final String[] ADVERTISED_VERSIONS = {
        "OpenGL11", "OpenGL12", "OpenGL13", "OpenGL14", "OpenGL15",
        "OpenGL20", "OpenGL21",
        "OpenGL30", "OpenGL31", "OpenGL32", "OpenGL33",
        "OpenGL40", "OpenGL41", "OpenGL42", "OpenGL43", "OpenGL44", "OpenGL45", "OpenGL46",
    };

    public static Set<String> advertisedCapabilities() {
        final Set<String> caps = new HashSet<>(ADVERTISED_VERSIONS.length + ADVERTISED_EXTENSIONS.length);
        Collections.addAll(caps, ADVERTISED_VERSIONS);
        Collections.addAll(caps, ADVERTISED_EXTENSIONS);
        return caps;
    }

    private void populateGLCapabilities() {
        final Set<String> caps = advertisedCapabilities();
        GLCapabilitiesOverride.set(caps);
        cachedExtensions = String.join(" ", ADVERTISED_EXTENSIONS);

        LOG.info("Populated GL capabilities for SDL GPU backend");
    }

    private final AtomicReference<VSyncMode> pendingVSync = new AtomicReference<>();

    @Override protected VSyncMode applyVSyncMode(VSyncMode preferred) {
        pendingVSync.set(preferred);
        return device.chooseVSyncMode(preferred);
    }

    @Override public boolean supportsVSyncMode(VSyncMode mode) {
        return device.supportsVSyncMode(mode);
    }

    private void applyPendingVSync() {
        final VSyncMode preferred = pendingVSync.getAndSet(null);
        if (preferred != null) {
            if (presenter != null) presenter.drain();
            publishVSyncMode(device.applyVSync(preferred));
        }
    }

    @Override protected long queryRefreshPeriodNanos() {
        return device.getDisplayRefreshPeriodNanos();
    }

    @Override public boolean wantsDisplayUpdateGateTiming() { return false; }

    @Override public boolean hasSwapchainBackpressure() { return true; }

    @Override public void awaitPresent() {
        if (presenter != null) presenter.drain();
    }

    @Override public void parkNanos(long nanos) {
        SDLTimer.SDL_DelayNS(nanos);
    }

    private static final class Pump {
        static final MainThreadPump INSTANCE = new MainThreadPump(MainStartOnFirstThread.instance(), MainThreadExec::isMainThread, Lwjgl3ifyEventLoop::pumpEvents, MainThreadPump::pollInput);
    }

    @Override public void pumpDisplayMessages() { Pump.INSTANCE.pumpMessages(); }

    @Override public void shutdown() {
        if (shutdown) return;
        shutdown = true;
        if (presenter != null) presenter.drain();
        frameManager.destroyFinalTarget();
        if (splashTarget != null) {
            splashTarget.destroy(resourceManager);
            splashTarget = null;
        }
        SplashDispatcher.reset();
        final long dev = device.getDevice();
        if (transferThread != null) {
            transferThread.shutdown();
            try {
                transferThread.getThread().join();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            transferThread = null;
            resourceManager.setTransferThread(null);
        }
        Submits.waitIdle(dev);
        frameManager.releasePresentFences();
        frameManager.endFrame();
        readbackShadows.dispose();
        if (pboReadScratch != null) {
            MemoryUtil.memFree(pboReadScratch);
            pboReadScratch = null;
        }
        frameSyncs.clear();
        fenceTracker.dispose();
        frameManager.releaseAllRegisteredFrames();
        resourceManager.shutdownTexSamplerStates();
        for (ContextState st : registeredStates.snapshot()) {
            if (st.vboBindingsAddr != 0) { MemoryUtil.nmemFree(st.vboBindingsAddr); st.vboBindingsAddr = 0; }
            if (st.eboBinding != null) { st.eboBinding.free(); st.eboBinding = null; }
            if (st.cachedViewport != null) { st.cachedViewport.free(); st.cachedViewport = null; }
            if (st.cachedScissor != null) { st.cachedScissor.free(); st.cachedScissor = null; }
            if (st.cachedBlendColor != null) { st.cachedBlendColor.free(); st.cachedBlendColor = null; }
            for (int i = 0; i < st.logicOpScratch.length; i++) {
                if (st.logicOpScratch[i] != 0L) resourceManager.releaseTextureHandle(st.logicOpScratch[i]);
                st.logicOpScratch[i] = 0L;
            }
            depthStencilReadback.release(st);
            st.activeLogicOpVariant = null;
            st.lastFragSamplerVariant = null;
            st.appliedLogicOpKey = 0;
            st.fragSamplerBindings.free();
            st.vertSamplerBindings.free();
        }
        registeredStates.clear();

        drawDispatch.clearWarnedState();
        synchronized (warnedBufferOps) {
            warnedBufferOps.clear();
        }
        attachmentClear.shutdown();
        depthStencilReadback.shutdown();
        depthMipChain.shutdown();
        fullscreenPass.shutdown();
        textureOps.shutdown();
        pipelineStore.shutdown();
        movedSamplerCopies.releaseAll();
        shaderManager.shutdown();
        resourceManager.shutdown();
        // Last: releasing a texture registers a new FrameState.
        frameManager.clearRegisteredFrames();
        device.shutdown();
    }

    @Override public boolean isAvailable() {
        return BackendOptions.sdlGpuRequested() && SDLGPUGate.isSDLGPUAvailable() && SDLGPUGate.isEngaged();
    }

    @Override public String getName() {
        return "SDL GPU (" + (device.getDriverName() != null ? device.getDriverName() : "not initialized") + ")";
    }

    @Override public boolean hasContext() {
        return device.getDevice() != 0;
    }

    @Override public boolean hasContextOnThread() {
        return hasContext() && (Thread.currentThread() == GLStateManager.getMainThread() || registeredStates.current() != null);
    }

    @Override public boolean isCurrent() {
        return Thread.currentThread() == GLStateManager.getMainThread();
    }

    @Override public int getPriority() {
        return 150;
    }

    @Override public boolean isIndirectRequired() { return true; }
    @Override public boolean supportsGeometryShaders() { return false; }
    @Override public boolean supportsDebugGroups() { return true; }
    @Override public boolean framebufferCompletenessIsMeaningful() { return false; }
    @Override public boolean requiresSpirvShaders() { return true; }
    @Override public boolean requiresSamplerAliasDedup() { return true; }
    @Override public boolean requiresLocalZeroInit() { return true; }
    @Override public boolean supportsGraphicsStageStorageWrites() { return false; }
    @Override public boolean supportsIntegerTextureSampling() { return false; }
    @Override public boolean wantsPerFrameUniformBlocks() { return true; }
    @Override public boolean isOpenGL() { return false; }
    @Override public List<String> shaderPackMacros() { return List.of("IS_ANGELICA_SDLGPU"); }
    @Override public boolean hidesMacOsFromShaderPacks() { return true; }
    @Override public boolean prefersUnorderedBufferWrites() { return true; }
    @Override public boolean bufferTexturesAreStorageBuffers() { return true; }
    @Override public boolean supportsOcclusionQueries() { return false; }
    @Override public boolean vertexIdIncludesBaseVertex() { return !device.isD3D12(); }

    @Override public int getMinGLSLVersion() {
        return 460;
    }

    @Override public void onRenderThreadReleased(Thread t) {
        if (shutdown || t == GLStateManager.getMainThread()) return;
        final ContextState st = registeredStates.current();
        if (frameManager.isFrameActive()) {
            if (st != null) fboClearTracker.materializeAllPendingClears(st);
            endFrameUploadFlush();
            frameManager.endFrame();
        }
        frameManager.releaseThreadState();
        if (st != null) registeredStates.release();
    }

    @Override public boolean handleMakeCurrent(Object drawable) {
        if (!isSDLManagedDrawable(drawable)) return false;
        Lwjgl3GLCapabilitiesShim.installOnCurrentThread(advertisedCapabilities());
        enterContext(drawable instanceof SDLDrawable);
        return true;
    }

    private void enterContext(boolean displayDrawable) {
        final ContextState st = s();
        final GLContextState ctx = GLStateManager.ctx();
        if (st.mirroredContext != ctx) {
            st.invalidateMirror();
            st.mirroredContext = ctx;
        }
        final OffscreenTarget splash = splashTarget;
        final boolean splashContext = displayDrawable && splash != null && Thread.currentThread() != GLStateManager.getMainThread();
        st.defaultFboId = splashContext ? splash.fboId() : 0;
        if (splashContext && !frameManager.isFrameActive()) {
            beginSplashFrame();
        } else if (st.needsSeed) {
            st.needsSeed = false;
            GLSMAttribStack.replayStateToBackend();
        }
    }

    private void beginSplashFrame() {
        frameManager.beginFrame();
        beginFrameInit();
        frameManager.frame().swapchainUnavailable = true;
    }

    @Override public boolean handleReleaseContext(Object drawable) {
        if (!isSDLManagedDrawable(drawable)) return false;
        if (Thread.currentThread() == GLStateManager.getMainThread()) return true;
        Lwjgl3GLCapabilitiesShim.clearOnCurrentThread();
        onRenderThreadReleased(Thread.currentThread());
        return true;
    }

    private static boolean isSDLManagedDrawable(Object drawable) {
        if (drawable == null) return false;
        if (drawable instanceof SDLDrawable) return true;
        return SDLGPUDisplayBridge.isSdlSharedDrawable(drawable);
    }

    @Override public boolean handleSwapBuffers() {
        final OffscreenTarget splash = splashTarget;
        if (splash != null && splash.isFor(s()) && Thread.currentThread() != GLStateManager.getMainThread()) {
            if (frameManager.isFrameActive()) fboClearTracker.materializeAllPendingClears(s());
            endFrameUploadFlush();
            frameManager.endFrame();
            SplashDispatcher.signalFrameReady((int) s().viewportW, (int) s().viewportH);
            beginSplashFrame();
            return true;
        }
        endFrameUploadFlush();
        frameManager.presentFrame();
        return true;
    }

    public void dispatchSplashBlit(OffscreenTarget target) {
        if (shutdown || target == null) return;
        final long drawnSize = SplashDispatcher.getDrawnSize();
        final int srcW = Math.max(1, Math.min((int) (drawnSize >> 32), target.width()));
        final int srcH = Math.max(1, Math.min((int) drawnSize, target.height()));
        frameManager.presentSplash(target.colorTexture(), srcW, srcH);
    }

    private void finishSplash() {
        splashTeardownPending = false;
        final OffscreenTarget target = splashTarget;
        if (target == null) return;
        SplashDispatcher.signalFrameReady();
        SplashDispatcher.tryDispatch(this, target, true);
        if (presenter != null) presenter.drain();
        splashTarget = null;
        target.destroy(resourceManager);
        SplashDispatcher.reset();
    }

    @Override public void onFrameBegin() {
        if (shutdown) return;
        if (splashTeardownPending) finishSplash();
        if (GLStateManager.isSplashComplete()) applyPendingVSync();
        final boolean wasActive = frameManager.isFrameActive();
        if (wasActive) flushAndSubmitMidFrame();
        frameManager.beginFrame();
        beginFrameInit();
        if (!wasActive) movedSamplerCopies.releaseUnused();
    }

    private void beginFrameInit() {
        if (!frameManager.isFrameActive()) return;
        final ContextState st = s();
        if (st.needsSeed) {
            st.needsSeed = false;
            GLSMAttribStack.replayStateToBackend();
        }
        ResourceManager.setSingleThreadedReads(GLStateManager.isSplashComplete());
        st.pendingColorTextures.clear();
        st.pendingDepthTextures.clear();
        st.pendingStencilTextures.clear();
        st.pendingSwapchainClear = false;
        st.pendingSwapchainDepthClear = false;
        st.pendingSwapchainStencilClear = false;
        st.uniformBlocks[0].flushedThisFrame = false;
        st.uniformBlocks[1].flushedThisFrame = false;
        st.deferUploads = true;
        st.clearBufferUses();
        st.frameHighestEnqueuedSeq = TransferThread.currentSeq();
        st.ringAdvancesThisFrame = 0;
        if (transferThread != null) {
            transferThread.resetFrameStats();
        }
    }

    private void flushAndSubmitMidFrame() {
        final ContextState st = s();
        drainDeferredPersistentRegions(st);
        pipelineApplier.flushAttribRingChunk(st);
        resourceManager.flushUploadArena();
        if (transferThread != null && st.frameHighestEnqueuedSeq > transferThread.getSubmittedSeq()) {
            transferThread.awaitSubmittedUpTo(st.frameHighestEnqueuedSeq);
        }
        frameManager.submitMidFrame();
        st.clearBufferUses();
    }

    private void midFrameFenceFlush() {
        flushAndSubmitMidFrame();
        fenceTracker.resolvePendingFences();
    }

    private void requestUploadFlush() {
        if (transferThread != null) transferThread.requestFlushUpTo(s().frameHighestEnqueuedSeq);
    }

    private void endFrameUploadFlushNoWait() {
        final ContextState st = s();
        drainDeferredPersistentRegions(st);
        pipelineApplier.flushAttribRingChunk(st);
        st.deferUploads = false;
        resourceManager.flushUploadArena();
    }

    private void drainDeferredPersistentRegions(ContextState st) {
        if (!st.deferUploads) return;
        st.drawsSincePersistentDrain = 0;
        if (persistentSync.enqueueDirtyPersistentRegions() > 0) wakeTransferThread();
    }

    private void awaitUploadFlush() {
        final ContextState st = s();
        if (transferThread != null && st.frameHighestEnqueuedSeq > transferThread.getSubmittedSeq()) {
            transferThread.awaitSubmittedUpTo(st.frameHighestEnqueuedSeq);
        }
    }

    private void endFrameUploadFlush() {
        endFrameUploadFlushNoWait();
        awaitUploadFlush();
    }

    private static boolean emptyFrameWarned;

    @Override public void onFrameEnd() {
        if (shutdown) return;
        endFrameUploadFlushNoWait();
        requestUploadFlush();

        final FrameState f = frameManager.frame();
        if (f.frameActive && !f.fbo0UsedThisFrame) {
            if (!emptyFrameWarned) {
                emptyFrameWarned = true;
                LOG.info("Frame {} ended without drawing to FBO 0; presenting the previous contents (further occurrences counted in sdl.emptyFrames)", f.frameNumber);
            }
            frameManager.markFrameEmpty(f);
        }

        if (f.frameActive) fboClearTracker.materializeAllPendingClears(s());
        awaitUploadFlush();
        if (SystemProperties.FFP_TRACE) ffpTrace.frameEnd(f);
        final long frameSync = f.frameActive ? fenceTracker.fenceSync() : 0L;
        frameManager.endFrame();
        frameManager.presentFinalTarget();
        fenceTracker.resolvePendingFences();
        device.fenceReleaser().drain();
        if (frameSync != 0L) {
            frameSyncs.enqueue(frameSync);
            while (frameSyncs.size() > RenderBackend.MAX_FRAMES_IN_FLIGHT - 1) {
                final long sync = frameSyncs.dequeueLong();
                fenceTracker.clientWaitSync(sync, 0, Long.MAX_VALUE);
                fenceTracker.deleteSync(sync);
            }
        }
        resourceManager.flushDeferredReleases();
        resourceManager.recycleGpuBufferPool(frameManager.getFrameNumber());
    }

    @Override public void onPreSwapchainInvalidatingChange(Object change) {
        super.onPreSwapchainInvalidatingChange(change);
        if (presenter != null) presenter.drain();
        if (frameManager.isFrameActive()) fboClearTracker.materializeAllPendingClears(s());
        endFrameUploadFlush();
        if (frameManager.isFrameActive()) {
            frameManager.endFrame();
        }
        Submits.waitIdle(device.getDevice());
    }


    private void enqueueUpload(TransferThread.DeferredUpload upload) {
        if (shutdown) return;
        if (transferThread == null) {
            transferThread = new TransferThread(device, resourceManager);
            resourceManager.setTransferThread(transferThread);
        }
        transferThread.enqueue(upload);
        s().frameHighestEnqueuedSeq = upload.seq();
    }

    /** Wake the transfer thread once after a batch of enqueueUpload calls. */
    private void wakeTransferThread() {
        if (transferThread != null) transferThread.wake();
    }

    private static final int INLINE_UPLOAD_MAX_BYTES = 64 * 1024;

    private void enqueuePreCopied(ByteBuffer data, long dstHandle, long dstOffset) {
        final ContextState st = s();
        if (data.remaining() <= INLINE_UPLOAD_MAX_BYTES && !st.transferUses.contains(dstHandle) && resourceManager.arenaUpload(data, dstHandle, dstOffset)) {
            st.arenaWrites.add(dstHandle);
            return;
        }
        noteTransferUse(st, dstHandle);
        final long dataSize = data.remaining();
        final long xfer = resourceManager.acquireTransferBufferThreadSafe(dataSize);
        if (xfer == 0) return;
        final long mapSize = resourceManager.getTransferBufferMapSize(dataSize);
        final ByteBuffer mapped = SDL_MapGPUTransferBuffer(device.getDevice(), xfer, true, mapSize);
        if (mapped != null) {
            final int prevPos = data.position();
            mapped.put(data);
            data.position(prevPos);
        }
        SDL_UnmapGPUTransferBuffer(device.getDevice(), xfer);
        final long seq = TransferThread.nextSeq();
        enqueueUpload(TransferThread.PreCopiedUpload.acquire(xfer, dataSize, dstHandle, dstOffset, seq));
        wakeTransferThread();
    }

    private void noteTransferUse(ContextState st, long handle) {
        if (st.arenaWrites.remove(handle)) resourceManager.flushUploadArena();
        st.transferUses.add(handle);
    }

    private void drainMappedWrites(ContextState cs, int glId) {
        if (!resourceManager.hasDirtyPersistentRegions() || resourceManager.getPersistentMapping(glId) == null) return;
        if (cs.deferUploads) drainDeferredPersistentRegions(cs);
        else persistentSync.uploadDirtyPersistentRegion();
    }

    private void writeStore(ContextState cs, ByteBuffer data, long handle, long offset, boolean unordered) {
        if (cs.deferUploads && (unordered || !cs.frameUses.contains(handle))) {
            enqueuePreCopied(data, handle, offset);
        } else if (frameManager.getCommandBuffer() != 0) {
            resourceManager.uploadToBuffer(frameManager.ensureCopyPass(), data, handle, offset, false);
        }
    }


    @Override public String getTransferDebugInfo() {
        return transferThread != null ? transferThread.getDebugInfo() : null;
    }

    @Override public void enable(int cap) { setBoolCap(cap, true); }
    @Override public void enablei(int cap, int index) { setBoolCapIndexed(cap, index, true); }
    @Override public void disable(int cap) { setBoolCap(cap, false); }
    @Override public void disablei(int cap, int index) { setBoolCapIndexed(cap, index, false); }

    private void setBoolCapIndexed(int cap, int index, boolean on) {
        final ContextState cs = s();
        if (cap == GL11.GL_BLEND) {
            if (index < 0 || index >= ContextState.MAX_COLOR_ATTACHMENTS) return;
            if (cs.pipeline.blendEnabledPerDrawBuffer[index] != on) {
                cs.pipeline.blendEnabledPerDrawBuffer[index] = on;
                cs.pipeline.markOutputDirty();
            }
            return;
        }
        setBoolCap(cap, on);
    }

    private void setBoolCap(int cap, boolean on) {
        final ContextState cs = s();
        switch (cap) {
            case GL11.GL_BLEND -> {
                boolean changed = false;
                for (int i = 0; i < ContextState.MAX_COLOR_ATTACHMENTS; i++) {
                    if (cs.pipeline.blendEnabledPerDrawBuffer[i] != on) {
                        cs.pipeline.blendEnabledPerDrawBuffer[i] = on;
                        changed = true;
                    }
                }
                if (changed) cs.pipeline.markOutputDirty();
            }
            case GL11.GL_DEPTH_TEST -> {
                if (cs.pipeline.depthTestEnabled != on) { cs.pipeline.depthTestEnabled = on; cs.pipeline.markOutputDirty(); }
            }
            case GL11.GL_CULL_FACE -> {
                if (cs.pipeline.cullEnabled != on) { cs.pipeline.cullEnabled = on; cs.pipeline.markOutputDirty(); }
            }
            case GL11.GL_POLYGON_OFFSET_FILL -> {
                if (cs.pipeline.polygonOffsetFillEnabled != on) { cs.pipeline.polygonOffsetFillEnabled = on; cs.pipeline.markOutputDirty(); }
            }
            case GL32.GL_DEPTH_CLAMP -> {
                if (cs.pipeline.depthClampEnabled != on) { cs.pipeline.depthClampEnabled = on; cs.pipeline.markOutputDirty(); }
            }
            case GL11.GL_STENCIL_TEST -> {
                if (cs.pipeline.stencilTestEnabled != on) { cs.pipeline.stencilTestEnabled = on; cs.pipeline.markOutputDirty(); }
            }
            case GL11.GL_SCISSOR_TEST -> {
                final ContextState st = cs;
                st.scissorEnabled = on;
                st.scissorDirty = true;
            }
            case GL11.GL_COLOR_LOGIC_OP -> {
                if (cs.logicOpEnabled != on) {
                    cs.logicOpEnabled = on;
                    cs.pipeline.logicOpEnabled = on;
                    cs.pipeline.markOutputDirty();
                }
            }
            case GL30.GL_RASTERIZER_DISCARD -> cs.rasterizerDiscard = on;
        }
    }

    @Override public void blendFunc(int sfactor, int dfactor) {
        blendFuncSeparate(sfactor, dfactor, sfactor, dfactor);
    }

    @Override public void blendFuncSeparate(int srcRGB, int dstRGB, int srcAlpha, int dstAlpha) {
        s().pipeline.setBlendFactors(FormatMap.mapBlendFactor(srcRGB), FormatMap.mapBlendFactor(dstRGB), FormatMap.mapBlendFactor(srcAlpha), FormatMap.mapBlendFactor(dstAlpha));
    }

    @Override public void blendFuncSeparatei(int buf, int srcRGB, int dstRGB, int srcAlpha, int dstAlpha) {
        if (buf < 0 || buf >= ContextState.MAX_COLOR_ATTACHMENTS) return;
        s().pipeline.setBlendFactors(buf, FormatMap.mapBlendFactor(srcRGB), FormatMap.mapBlendFactor(dstRGB), FormatMap.mapBlendFactor(srcAlpha), FormatMap.mapBlendFactor(dstAlpha));
    }

    @Override public void blendEquation(int mode) {
        blendEquationSeparate(mode, mode);
    }

    @Override public void blendEquationSeparate(int modeRGB, int modeAlpha) {
        s().pipeline.setBlendOps(FormatMap.mapBlendOp(modeRGB), FormatMap.mapBlendOp(modeAlpha));
    }

    @Override public void blendEquationSeparatei(int buf, int modeRGB, int modeAlpha) {
        if (buf < 0 || buf >= ContextState.MAX_COLOR_ATTACHMENTS) return;
        s().pipeline.setBlendOps(buf, FormatMap.mapBlendOp(modeRGB), FormatMap.mapBlendOp(modeAlpha));
    }

    @Override public void blendColor(float red, float green, float blue, float alpha) {
        final ContextState cs = s();
        cs.blendColorR = red;
        cs.blendColorG = green;
        cs.blendColorB = blue;
        cs.blendColorA = alpha;
        cs.blendColorDirty = true;
    }

    @Override public void depthFunc(int func) {
        final ContextState cs = s();
        final int op = FormatMap.mapCompareOp(func);
        if (op == cs.pipeline.depthCompareOp) return;
        cs.pipeline.depthCompareOp = op;
        cs.pipeline.markOutputDirty();
    }

    @Override public void depthMask(boolean flag) {
        final ContextState cs = s();
        if (flag == cs.pipeline.depthWriteEnabled) return;
        cs.pipeline.depthWriteEnabled = flag;
        cs.pipeline.markOutputDirty();
    }

    @Override public void colorMask(boolean red, boolean green, boolean blue, boolean alpha) {
        s().pipeline.setColorWriteMask(colorWriteMask(red, green, blue, alpha));
    }

    @Override public void colorMaski(int buf, boolean red, boolean green, boolean blue, boolean alpha) {
        if (buf < 0 || buf >= ContextState.MAX_COLOR_ATTACHMENTS) return;
        s().pipeline.setColorWriteMask(buf, colorWriteMask(red, green, blue, alpha));
    }

    private static int colorWriteMask(boolean red, boolean green, boolean blue, boolean alpha) {
        int mask = 0;
        if (red) mask |= SDL_GPU_COLORCOMPONENT_R;
        if (green) mask |= SDL_GPU_COLORCOMPONENT_G;
        if (blue) mask |= SDL_GPU_COLORCOMPONENT_B;
        if (alpha) mask |= SDL_GPU_COLORCOMPONENT_A;
        return mask;
    }

    @Override public void cullFace(int mode) {
        final ContextState cs = s();
        final boolean newCullAll = (mode == GL11.GL_FRONT_AND_BACK);
        final int newMode = switch (mode) {
            case GL11.GL_BACK -> SDL_GPU_CULLMODE_BACK;
            case GL11.GL_FRONT -> SDL_GPU_CULLMODE_FRONT;
            case GL11.GL_FRONT_AND_BACK -> SDL_GPU_CULLMODE_BACK;
            default -> SDL_GPU_CULLMODE_BACK;
        };
        if (newCullAll == cs.pipeline.cullAll && newMode == cs.pipeline.cullFaceMode) return;
        cs.pipeline.cullAll = newCullAll;
        cs.pipeline.cullFaceMode = newMode;
        cs.pipeline.markOutputDirty();
    }

    @Override public void frontFace(int mode) {
        final ContextState cs = s();
        final int ff = mode == GL11.GL_CW
            ? SDL_GPU_FRONTFACE_CLOCKWISE
            : SDL_GPU_FRONTFACE_COUNTER_CLOCKWISE;
        if (ff == cs.pipeline.frontFace) return;
        cs.pipeline.frontFace = ff;
        cs.pipeline.markOutputDirty();
    }

    @Override public void polygonMode(int face, int mode) {
        final ContextState cs = s();
        final int fm = mode == GL11.GL_LINE ? SDL_GPU_FILLMODE_LINE : SDL_GPU_FILLMODE_FILL;
        if (fm == cs.pipeline.fillMode) return;
        cs.pipeline.fillMode = fm;
        cs.pipeline.markOutputDirty();
    }

    @Override public void polygonOffset(float factor, float units) {
        polygonOffsetClamp(factor, units, 0.0f);
    }

    private static final float DEPTH_BIAS_PER_OFFSET_UNIT = 2.0f;

    @Override public void polygonOffsetClamp(float factor, float units, float clamp) {
        final ContextState cs = s();
        final float constant = units * DEPTH_BIAS_PER_OFFSET_UNIT;
        if (factor == cs.pipeline.depthBiasSlopeFactor && constant == cs.pipeline.depthBiasConstant && clamp == cs.pipeline.depthBiasClamp) return;
        cs.pipeline.depthBiasSlopeFactor = factor;
        cs.pipeline.depthBiasConstant = constant;
        cs.pipeline.depthBiasClamp = clamp;
        cs.pipeline.markOutputDirty();
    }

    @Override public void viewport(int x, int y, int width, int height) {
        setViewport(x, y, width, height);
    }

    @Override public void viewportIndexed(int index, float x, float y, float w, float h) {
        requireViewportZero(index);
        setViewport(x, y, w, h);
    }

    private void setViewport(float x, float y, float width, float height) {
        final ContextState cs = s();
        cs.viewportX = x; cs.viewportY = y; cs.viewportW = width; cs.viewportH = height;
        cs.viewportDirty = true;
    }

    private static void requireViewportZero(int index) {
        if (index != 0) throw new UnsupportedOperationException("SDL GPU has one viewport");
    }

    @Override public void depthRange(double nearVal, double farVal) {
        final ContextState cs = s();
        cs.viewportDepthNear = (float) nearVal;
        cs.viewportDepthFar = (float) farVal;
        cs.viewportDirty = true;
    }

    @Override public void depthRangeIndexed(int index, double near, double far) {
        requireViewportZero(index);
        depthRange(near, far);
    }

    @Override public void scissor(int x, int y, int width, int height) {
        final ContextState cs = s();
        cs.scissorX = x; cs.scissorY = y; cs.scissorW = width; cs.scissorH = height;
        cs.scissorDirty = true;
    }

    @Override public void scissorIndexed(int index, int x, int y, int w, int h) {
        requireViewportZero(index);
        scissor(x, y, w, h);
    }

    @Override public void clipControl(int origin, int depth) {
        if (origin != GL20.GL_LOWER_LEFT || depth != GL45.GL_NEGATIVE_ONE_TO_ONE) {
            throw new UnsupportedOperationException("SDL GPU has no clip control: only GL_LOWER_LEFT with GL_NEGATIVE_ONE_TO_ONE is supported, got origin=0x" + Integer.toHexString(origin) + " depth=0x" + Integer.toHexString(depth));
        }
        // Legitimate no-op: the GL default clip control is the only one SDL GPU renders with.
    }

    private static final int ALL_SAMPLES_MASK = ~0;

    @Override public void sampleMaski(int maskNumber, int mask) {
        if (maskNumber != 0 || mask != ALL_SAMPLES_MASK) {
            throw new UnsupportedOperationException("SDL GPU has no sample mask: only an all-ones mask word 0 is supported, got word " + maskNumber + " mask=0x" + Integer.toHexString(mask));
        }
        // Legitimate no-op: SDL GPU pipelines always use the all-ones sample mask.
    }

    @Override public void minSampleShading(float value) {
        if (value > 0.0f) throw new UnsupportedOperationException("SDL GPU has no per-sample shading: glMinSampleShading(" + value + ") needs it");
        // Legitimate no-op: SDL GPU shades once per pixel, which is what zero requests.
    }

    @Override public void patchParameteri(int pname, int value) {
        throw new UnsupportedOperationException("SDL GPU has no tessellation: glPatchParameteri(0x" + Integer.toHexString(pname) + ") is unsupported");
    }

    @Override public void patchParameterfv(int pname, FloatBuffer values) {
        throw new UnsupportedOperationException("SDL GPU has no tessellation: glPatchParameterfv(0x" + Integer.toHexString(pname) + ") is unsupported");
    }

    @Override public void clampColor(int target, int clamp) {
        if (target != GL30.GL_CLAMP_READ_COLOR || clamp != GL30.GL_FIXED_ONLY) {
            throw new UnsupportedOperationException("SDL GPU has no read color clamp control: only GL_CLAMP_READ_COLOR with GL_FIXED_ONLY is supported, got target=0x" + Integer.toHexString(target) + " clamp=0x" + Integer.toHexString(clamp));
        }
        // Legitimate no-op: GL_FIXED_ONLY is the GL default read clamp and SDL GPU has no other.
    }

    @Override public int fixedProvokingVertex() {
        return GL32.GL_FIRST_VERTEX_CONVENTION;
    }

    @Override public boolean programHasFlatFragmentInputs(int program) {
        final ShaderManager.ProgramObject prog = shaderManager.getProgram(program);
        return prog != null && prog.fragment != null && prog.fragment.reflection.hasFlatInputs();
    }

    @Override public void provokingVertex(int provokeMode) {
        // Legitimate no-op: GLSM reorders indices instead.
    }

    @Override public void sampleCoverage(float value, boolean invert) {
        // Legitimate no-op: every SDL GPU pipeline is single-sampled, where GL applies no sample coverage.
    }

    @Override public void clearColor(float red, float green, float blue, float alpha) {
        final ContextState cs = s();
        cs.clearR = red; cs.clearG = green; cs.clearB = blue; cs.clearA = alpha;
    }

    @Override public void clearDepth(double depth) { s().depthClearValue = (float) depth; }
    @Override public void clearStencil(int s) { s().stencilClearValue = s & 0xFF; }

    @Override public void clear(int mask) {
        final ContextState st = s();
        if (!frameManager.isFrameActive()) return;
        boolean wantColor = (mask & GL11.GL_COLOR_BUFFER_BIT) != 0;
        boolean wantDepth = (mask & GL11.GL_DEPTH_BUFFER_BIT) != 0;
        boolean wantStencil = (mask & GL11.GL_STENCIL_BUFFER_BIT) != 0;
        if (wantDepth && !st.pipeline.depthWriteEnabled) {
            wantDepth = false;
            if (!depthClearSuppressedWarned) {
                depthClearSuppressedWarned = true;
                LOG.warn("clear: GL_DEPTH_BUFFER_BIT requested with glDepthMask(false); clear suppressed per GL semantics");
            }
        }
        if (wantStencil && st.pipeline.stencilWriteMask == 0) {
            wantStencil = false;
            if (!stencilClearSuppressedWarned) {
                stencilClearSuppressedWarned = true;
                LOG.warn("clear: GL_STENCIL_BUFFER_BIT requested with a zero glStencilMask; clear suppressed per GL semantics");
            }
        }
        if (wantColor && st.pipeline.packedColorWriteMasks(ContextState.MAX_COLOR_ATTACHMENTS) == 0) {
            wantColor = false;
        }
        if (!wantColor && !wantDepth && !wantStencil) return;

        final FboState fbo;
        if (st.boundFboId == 0) {
            fbo = null;
        } else {
            fbo = resourceManager.getFbo(st.boundFboId);
            if (fbo == null) return;
            if (fbo.targetsDirty) fbo.recomputeTargets();
            if (fbo.cachedFormatsDirty && fbo.hasAnyColor) fboClearTracker.updatePipelineCacheColorFormats(st, fbo);
        }

        final AttachmentClear.Target target = fbo != null ? attachmentClear.forFbo(fbo) : attachmentClear.forFbo0(cachedSwapchainFormatArray, frameManager.getFbo0Width(), frameManager.getFbo0Height());

        int skipSlots = 0;
        boolean colorPartial = false;
        if (wantColor) {
            final int[] formats = target.colorFormats;
            final int slotCount = formats != null ? formats.length : 0;
            boolean anyLive = false;
            for (int i = 0; i < slotCount; i++) {
                final boolean present;
                if (fbo != null) {
                    final int db = target.drawBuffers[i];
                    present = db >= 0 && db < ContextState.MAX_COLOR_ATTACHMENTS && fbo.colorTextures[db] != 0;
                } else {
                    present = i == 0;
                }
                if (!present) continue;
                final int fm = PixelOps.colorComponentMask(formats[i]);
                final int m = st.pipeline.colorWriteMasks[i] & fm;
                if (m == 0) {
                    skipSlots |= 1 << i;
                } else {
                    anyLive = true;
                    if (m != fm) colorPartial = true;
                }
            }
            wantColor = anyLive;
        }

        if (fbo != null && vertexWriteReplayer.hasPending() && pendingCapturesUseCleared(fbo, wantColor, wantDepth || wantStencil)) {
            flushVertexWritesBeforeTextureChange();
        }

        if (target.width > 0 && target.height > 0) {
            final int coverage = attachmentClear.coverage(st, target);
            if (coverage == AttachmentClear.EMPTY) return;
            final boolean partial = coverage == AttachmentClear.PARTIAL || colorPartial || (wantStencil && (st.pipeline.stencilWriteMask & 0xFF) != 0xFF);
            if (partial && !(wantColor && attachmentClear.hasIntegerColorTarget(target)) && clearPartial(st, fbo, target, wantColor, wantDepth, wantStencil)) {
                return;
            }
        }

        // FBO0 path: just record pending state; ensureFbo0RenderPass consumes it lazily.
        if (st.boundFboId == 0) {
            if (wantColor) {
                st.pendingSwapchainClear = true;
                st.pendingSwapchainR = st.clearR;
                st.pendingSwapchainG = st.clearG;
                st.pendingSwapchainB = st.clearB;
                st.pendingSwapchainA = st.clearA;
            }
            final int swapDepthFormat = resourceManager.getSwapchainDepthStencilFormat();
            if (wantDepth && swapDepthFormat != 0) {
                st.pendingSwapchainDepthClear = true;
                st.pendingSwapchainDepth = st.depthClearValue;
            }
            if (wantStencil && PixelOps.isDepthStencilFormat(swapDepthFormat)) {
                st.pendingSwapchainStencilClear = true;
                st.pendingSwapchainStencil = st.stencilClearValue;
            }
            return;
        }

        final FrameState f = frameManager.frame();
        if (!wantColor && !SystemProperties.SDL_DISABLE_IN_PASS_CLEAR && f.renderPass != 0 && f.activeLayoutHash == fbo.structuralLayoutHash && !FBOClearTracker.fboHasPendingClear(st, fbo) && clearPartial(st, fbo, target, false, wantDepth, wantStencil)) {
            return;
        }

        boolean affectsActivePass = false;
        final boolean passActive = frameManager.isRenderPassActive();
        final long activeColor = passActive ? frameManager.getCurrentColorTarget() : 0;
        final long activeDepth = passActive ? frameManager.getCurrentDepthTarget() : 0;

        if (wantColor) {
            final int[] drawBuffers = fbo.drawBuffers;
            for (int i = 0; i < drawBuffers.length; i++) {
                if ((skipSlots & (1 << i)) != 0) continue;
                final int db = drawBuffers[i];
                if (db < 0 || db >= ContextState.MAX_COLOR_ATTACHMENTS) continue;
                final long tex = fbo.colorTextures[db];
                if (tex == 0) continue;
                if (fbo.colorLevels[db] != 0) {
                    fboClearTracker.clearColorLevel(tex, fbo.colorLevels[db], st.clearR, st.clearG, st.clearB, st.clearA);
                    continue;
                }
                FBOClearTracker.recordPendingColorClear(st, tex, st.clearR, st.clearG, st.clearB, st.clearA);
                if (passActive && tex == activeColor) affectsActivePass = true;
            }
        }
        final boolean clearStencilAspect = wantStencil && fbo.depthTexture != 0 && PixelOps.isDepthStencilFormat(fbo.depthFormat);
        if (fbo.depthTexture != 0 && fbo.depthLevel != 0) {
            fboClearTracker.clearDepthStencilLevel(fbo.depthTexture, fbo.depthLevel, wantDepth, st.depthClearValue, clearStencilAspect, st.stencilClearValue);
        } else {
            if (wantDepth && fbo.depthTexture != 0) {
                FBOClearTracker.recordPendingDepthClear(st, fbo.depthTexture, st.depthClearValue);
                if (passActive && fbo.depthTexture == activeDepth) affectsActivePass = true;
            }
            if (clearStencilAspect) {
                FBOClearTracker.recordPendingStencilClear(st, fbo.depthTexture, st.stencilClearValue);
                if (passActive && fbo.depthTexture == activeDepth) affectsActivePass = true;
            }
        }

        if (affectsActivePass) {
            frameManager.endRenderPassIfActive(FrameManager.PASS_END_CLEAR);
        }
    }

    private boolean pendingCapturesUseCleared(FboState fbo, boolean color, boolean depthStencil) {
        if (depthStencil && vertexWriteReplayer.pendingCapturesUse(fbo.depthGlId)) return true;
        if (!color) return false;
        for (int db : fbo.drawBuffers) {
            if (db >= 0 && db < ContextState.MAX_COLOR_ATTACHMENTS && vertexWriteReplayer.pendingCapturesUse(fbo.colorGlIds[db])) return true;
        }
        return false;
    }

    private boolean clearPartial(ContextState st, FboState fbo, AttachmentClear.Target t, boolean color, boolean depth, boolean stencil) {
        final FrameState f = frameManager.frame();
        pipelineApplier.ensureRenderPass(st, f);
        final long expectedLayout = fbo == null ? FrameManager.FBO0_LAYOUT_HASH : fbo.structuralLayoutHash;
        if (f.renderPass == 0 || f.activeLayoutHash != expectedLayout) {
            return warnPartialClearFallback();
        }
        if (fbo == null) {
            t.depthTexture = f.currentDepthTarget;
            t.depthFormat = t.depthTexture != 0 ? resourceManager.getSwapchainDepthStencilFormat() : 0;
        }
        color &= t.colorFormats != null && (fbo == null || fbo.hasAnyColor);
        depth &= t.depthTexture != 0;
        stencil &= PixelOps.isDepthStencilFormat(t.depthFormat);
        if (!color && !depth && !stencil) return true;
        if (attachmentClear.clearInPass(st, f, t, color, depth, stencil)) return true;
        return warnPartialClearFallback();
    }

    private boolean warnPartialClearFallback() {
        if (!partialClearFallbackWarned) {
            partialClearFallbackWarned = true;
            LOG.error("clear: in-pass partial clear unavailable; falling back to the legacy clear path");
        }
        return false;
    }

    @Override public int primitiveSupport() { return PrimitiveSupport.ANY_RESTART_INDEX; }

    @Override public void lineWidth(float width) { /* no-op */ }
    @Override public void pointSize(float size) { /* no-op */ }
    @Override public void logicOp(int opcode) { s().logicOpMode = opcode; }
    @Override public void hint(int target, int mode) { /* no-op */ }

    @Override public void flush() { /* no-op */ }
    @Override public void finish() {
        if (device.getDevice() != 0) {
            Submits.waitIdle(device.getDevice());
        }
    }

    @Override protected void issueDrawArrays(int mode, int first, int count) {
        if (count <= 0) return;
        final ContextState st = s();
        if (st.rasterizerDiscard) return;
        final FrameState f = frameManager.frame();
        if (!f.frameActive) { f.droppedDrawsThisFrame++; return; }
        prepareVertexWrites(st);
        drawDispatch.setPrimitiveTypeForDraw(st, FormatMap.mapPrimitiveType(mode));
        pipelineApplier.ensureDrawRenderPass(st, f);
        if (f.renderPass == 0) { f.droppedDrawsThisFrame++; drawDispatch.warnDrawArraysNoRenderPass(mode, st.boundFboId); return; }
        if (!pipelineApplier.applyPipelineAndState(st, f)) { f.droppedDrawsThisFrame++; return; }
        if (SystemProperties.FFP_TRACE) ffpTrace.trace(st, "arrays", mode, count, 0, first, 0);
        SDL_DrawGPUPrimitives(f.renderPass, count, 1, first, 0);
        captureVertexWrites(st, first, count, 1, 0, 0, 0);
    }

    @Override protected void issueDrawElements(int mode, int count, int type, long indices) {
        final ContextState st = s();
        final long rp = prepareIndexedDrawBind(st, mode, type, "drawElements");
        if (rp == 0) return;
        final int firstIndex = (int) (indices / FormatMap.indexElementSize(type));
        if (SystemProperties.FFP_TRACE) ffpTrace.trace(st, "elements", mode, count, type, firstIndex, 0);
        drawDispatch.issueIndexedDraw(st, rp, st.currentVao.elementBuffer, type, count, 1, firstIndex, 0, 0);
        captureVertexWrites(st, 0, count, 1, type, indices, 0);
    }

    @Override protected void issueDrawElementsInstanced(int mode, int count, int type, long indices, int primcount) {
        final ContextState st = s();
        final long rp = prepareIndexedDrawBind(st, mode, type, "drawElementsInstanced");
        if (rp == 0) return;
        final int firstIndex = (int) (indices / FormatMap.indexElementSize(type));
        if (SystemProperties.FFP_TRACE) ffpTrace.trace(st, "elementsInstanced", mode, count, type, firstIndex, 0);
        pipelineApplier.bindInstancedConstants(st, rp, primcount);
        drawDispatch.issueIndexedDraw(st, rp, st.currentVao.elementBuffer, type, count, primcount, firstIndex, 0, 0);
        captureVertexWrites(st, 0, count, primcount, type, indices, 0);
    }


    @Override protected void issueDrawElementsBaseVertex(int mode, int count, int type, long indices, int baseVertex) {
        final ContextState st = s();
        final long rp = prepareIndexedDrawBind(st, mode, type, "drawElementsBaseVertex");
        if (rp == 0) return;
        final int firstIndex = (int) (indices / FormatMap.indexElementSize(type));
        if (SystemProperties.FFP_TRACE) ffpTrace.trace(st, "elementsBaseVertex", mode, count, type, firstIndex, baseVertex);
        drawDispatch.issueIndexedDraw(st, rp, st.currentVao.elementBuffer, type, count, 1, firstIndex, baseVertex, 0);
        captureVertexWrites(st, 0, count, 1, type, indices, baseVertex);
    }

    @Override protected void issueDrawElementsInstancedBaseVertexBaseInstance(int mode, int count, int type, long indices, int primcount, int basevertex, int baseinstance) {
        final ContextState st = s();
        final long rp = prepareIndexedDrawBind(st, mode, type, "drawElementsInstancedBaseVertexBaseInstance");
        if (rp == 0) return;
        final int firstIndex = (int) (indices / FormatMap.indexElementSize(type));
        if (SystemProperties.FFP_TRACE) ffpTrace.trace(st, "elementsInstancedBaseVertexBaseInstance", mode, count, type, firstIndex, basevertex);
        pipelineApplier.bindInstancedConstants(st, rp, primcount);
        drawDispatch.issueIndexedDraw(st, rp, st.currentVao.elementBuffer, type, count, primcount, firstIndex, basevertex, baseinstance);
        captureVertexWrites(st, 0, count, primcount, type, indices, basevertex);
    }

    private long prepareIndexedDrawBind(ContextState st, int mode, int type, String opName) {
        if (st.rasterizerDiscard) return 0;
        prepareVertexWrites(st);
        if (!drawDispatch.prepareIndexedDraw(st, mode, type)) return 0;
        final int ebo = st.currentVao.elementBuffer;
        final long eboHandle = resourceManager.getBufferHandle(ebo);
        if (eboHandle == 0) {
            LOG.warn("{}: EBO {} has no GPU handle, skipping draw", opName, ebo);
            return 0;
        }
        final long rp = frameManager.getRenderPass();
        drawDispatch.bindIndexBufferIfChanged(st, rp, eboHandle, FormatMap.mapIndexElementSize(type), 0);
        return rp;
    }

    @Override protected void issueMultiDrawElementsBaseVertex(int mode, long pCount, int type, long pIndices, int drawcount, long pBaseVertex) {
        if (drawcount <= 0) return;
        final ContextState st = s();
        final long rp = prepareIndexedDrawBind(st, mode, type, "multiDrawElementsBaseVertex");
        if (rp == 0) return;
        final int elementSize = FormatMap.indexElementSize(type);
        final int ebo = st.currentVao.elementBuffer;
        for (int i = 0; i < drawcount; i++) {
            final long offset = (long) i * Integer.BYTES;
            final int count = MemoryUtil.memGetInt(pCount + offset);
            if (count <= 0) continue;
            final long indices = MemoryUtil.memGetAddress(pIndices + (long) i * Pointer.POINTER_SIZE);
            final int firstIndex = (int) (indices / elementSize);
            final int baseVertex = MemoryUtil.memGetInt(pBaseVertex + offset);
            if (SystemProperties.FFP_TRACE) ffpTrace.trace(st, "multiElementsBaseVertex", mode, count, type, firstIndex, baseVertex);
            drawDispatch.issueIndexedDraw(st, rp, ebo, type, count, 1, firstIndex, baseVertex, 0);
            captureVertexWrites(st, 0, count, 1, type, indices, baseVertex);
        }
    }

    @Override protected void issueMultiDrawElementsIndirect(int mode, int type, long indirect, int drawcount, int stride) {
        final ContextState cs = s();
        if (drawcount <= 0) return;
        Tracy.beginZone(Z_SDL_INDIRECT_DRAW);
        try {
            final ContextState st = cs;
            final long rp = prepareIndexedDrawBind(st, mode, type, "multiDrawElementsIndirect");
            if (rp == 0) return;
            final long indirectHandle = resourceManager.getBufferHandle(st.boundIndirectBuffer);
            if (indirectHandle == 0) {
                LOG.warn("multiDrawElementsIndirect: indirect buffer {} has no GPU handle", st.boundIndirectBuffer);
                return;
            }
            if (stride != 0 && stride != 20) {
                LOG.warn("multiDrawElementsIndirect: non-standard stride {} (expected 0 or 20)", stride);
            }
            if (GLStateManager.ctx().restartActive(type) && !drawDispatch.restartMultiDrawWarned) {
                LOG.warn("multiDrawElementsIndirect with primitive restart is not supported on the SDL backend; "
                    + "sentinel indices in the EBO will be drawn as regular indices.");
                drawDispatch.restartMultiDrawWarned = true;
            }
            if (SystemProperties.FFP_TRACE) ffpTrace.trace(st, "elementsIndirect", mode, drawcount, type, (int) indirect, 0);
            SDL_DrawGPUIndexedPrimitivesIndirect(rp, indirectHandle, (int) indirect, drawcount);
            st.frameUses.add(indirectHandle);
            if (st.boundProgramObj != null && st.boundProgramObj.vertexWriteReplay != null) vertexWriteReplayer.noteIndirectDraw();
        } finally {
            Tracy.endZone();
        }
    }

    @Override public void drawBuffer(int mode) { /* render target config */ }

    @Override public void dispatchCompute(int numGroupsX, int numGroupsY, int numGroupsZ) {
        final ContextState st = s();
        pipelineApplier.syncBufferTextureComponents(st);
        computeBinder.executeComputeDispatch(st, numGroupsX, numGroupsY, numGroupsZ, 0L, false);
    }

    @Override public void dispatchComputeIndirect(long offset) {
        final int indirectGlId = getBoundBuffer(GL43.GL_DISPATCH_INDIRECT_BUFFER);
        if (indirectGlId == 0) return;
        final long indirectHandle = resourceManager.getBufferHandle(indirectGlId);
        if (indirectHandle == 0) return;
        final ContextState st = s();
        pipelineApplier.syncBufferTextureComponents(st);
        computeBinder.executeComputeDispatch(st, 0, 0, 0, indirectHandle, true, (int) offset);
        st.frameUses.add(indirectHandle);
    }

    public void beginComputeDispatchBatch() {
        s().computeBatchRequested = true;
    }

    public void endComputeDispatchBatch() {
        final ContextState st = s();
        st.computeBatchRequested = false;
        computeBinder.endBatchPassIfOpen(st);
    }

    @Override public void copyBufferSubData(int readTarget, int writeTarget, long readOffset, long writeOffset, long size) {
        final int srcGlId = getBoundBuffer(readTarget);
        final int dstGlId = getBoundBuffer(writeTarget);
        if (srcGlId == 0 || dstGlId == 0 || size <= 0) return;
        final long srcSize = resourceManager.getBufferSize(srcGlId);
        final long dstSize = resourceManager.getBufferSize(dstGlId);
        if (readOffset < 0 || writeOffset < 0 || (srcSize > 0 && (readOffset > srcSize || size > srcSize - readOffset)) || (dstSize > 0 && (writeOffset > dstSize || size > dstSize - writeOffset))) {
            warnInvalidBufferOp("glCopyBufferSubData out of range", dstGlId);
            return;
        }
        resourceManager.dropShadows(dstGlId);
        onBufferContentsWritten(dstGlId);

        final ByteBuffer dstUboShadow = resourceManager.getUboShadow(dstGlId);
        if (dstUboShadow != null) {
            final ByteBuffer dstSlice = dstUboShadow.duplicate();
            dstSlice.position((int) writeOffset).limit((int) (writeOffset + size));
            if (!readUboStore(srcGlId, readOffset, dstSlice, (int) size)) {
                final long srcHandle = resourceManager.getBufferHandle(srcGlId);
                if (srcHandle != 0) downloadBufferBlocking(srcHandle, (int) readOffset, (int) size, dstSlice);
            }
            s().uboRangeGen++;
            return;
        }
        if (resourceManager.getUboShadow(srcGlId) != null) {
            final long dstHandle = resourceManager.getBufferHandle(dstGlId);
            if (dstHandle != 0) {
                final ByteBuffer buf = MemoryUtil.memAlloc((int) size);
                try {
                    if (readUboStore(srcGlId, readOffset, buf, (int) size)) {
                        buf.position(0).limit((int) size);
                        writeStore(s(), buf, dstHandle, writeOffset, false);
                    }
                } finally {
                    MemoryUtil.memFree(buf);
                }
                return;
            }
        }

        final ContextState cs = s();
        drainMappedWrites(cs, srcGlId);
        drainMappedWrites(cs, dstGlId);
        final long srcHandle = resourceManager.getBufferHandle(srcGlId);
        final long dstHandle = resourceManager.getBufferHandle(dstGlId);
        if (cs.deferUploads && !cs.frameUses.contains(srcHandle) && !cs.frameUses.contains(dstHandle)) {
            if (dstHandle != 0) {
                final long seq = TransferThread.nextSeq();
                deferredCopyOp.readOffset = readOffset;
                deferredCopyOp.size = size;
                deferredCopyOp.dstHandle = dstHandle;
                deferredCopyOp.writeOffset = writeOffset;
                deferredCopyOp.seq = seq;
                final boolean handled = resourceManager.enqueuePersistentCopyDeferred(srcGlId, dstGlId, seq, readOffset, size, deferredCopyOp);
                if (handled) {
                    wakeTransferThread();
                    return;
                }
                if (srcHandle != 0) {
                    noteTransferUse(cs, srcHandle);
                    noteTransferUse(cs, dstHandle);
                    enqueueUpload(TransferThread.GpuCopyUpload.acquire(srcHandle, dstHandle, readOffset, writeOffset, size, seq));
                    wakeTransferThread();
                    return;
                }
            }
        } else {
            if (dstHandle != 0 && frameManager.getCommandBuffer() != 0) {
                if (resourceManager.uploadFromPersistentMapping(srcGlId, readOffset, size,
                        dstHandle, writeOffset, dstGlId, frameManager.ensureCopyPass())) {
                    cs.frameUses.add(dstHandle);
                    return;
                }
            } else if (dstHandle == 0) {
                LOG.warn("copyBufferSubData: dest buffer {} has no GPU handle", dstGlId);
                return;
            }
        }

        if (srcHandle == 0 || dstHandle == 0) {
            LOG.warn("copyBufferSubData: src={} (handle={}) dst={} (handle={})", srcGlId, srcHandle, dstGlId, dstHandle);
            return;
        }
        if (frameManager.getCommandBuffer() == 0) {
            FrameManager.warnDroppedOutsideFrame(droppedCopyWarned, "copyBufferSubData");
            droppedCopyWarned = true;
            return;
        }
        final long cp = frameManager.ensureCopyPass();
        if (cp == 0) return;
        if (resourceManager.getBufferGlUsage(dstGlId) == GL15.GL_STREAM_READ && !isBoundAsSsbo(cs, dstGlId)) {
            readbackShadows.scheduleDownload(cp, srcHandle, readOffset, dstGlId, writeOffset, size);
        }
        try (var stack = MemoryStack.stackPush()) {
            final SDL_GPUBufferLocation src = SDL_GPUBufferLocation.calloc(stack).buffer(srcHandle).offset((int) readOffset);
            final SDL_GPUBufferLocation dst = SDL_GPUBufferLocation.calloc(stack).buffer(dstHandle).offset((int) writeOffset);
            SDL_CopyGPUBufferToBuffer(cp, src, dst, (int) size, false);
            cs.frameUses.add(srcHandle);
            cs.frameUses.add(dstHandle);
        }
    }

    @Override public int genTextures() { return resourceManager.genTexture(); }
    @Override public void genTextures(IntBuffer textures) {
        for (int i = 0; i < textures.remaining(); i++) {
            textures.put(textures.position() + i, resourceManager.genTexture());
        }
    }
    @Override public void deleteTextures(int texture) {
        fboClearTracker.scrubPendingClearsForTexture(s(), texture);
        s().ssboBindGen++;
        resourceManager.deleteTexture(texture);
    }

    /** Captured vertex-write replays name textures by GL id, which a delete or reallocation would make mean something else. */
    private void flushVertexWritesBeforeTextureChange() {
        if (vertexWriteReplayer.hasPending()) frameManager.endRenderPassIfActive(FrameManager.PASS_END_COMPUTE);
    }


    @Override public void bindTexture(int target, int texture) {
        if (isProxyTarget(target)) return;
        final ContextState st = s();
        if (target == GL31.GL_TEXTURE_BUFFER) {
            if (st.activeTextureUnit >= 0 && st.activeTextureUnit < st.boundBufferTextures.length && st.boundBufferTextures[st.activeTextureUnit] != texture) {
                st.boundBufferTextures[st.activeTextureUnit] = texture;
                st.ssboBindGen++;
            }
            return;
        }
        if (st.activeTextureUnit >= 0 && st.activeTextureUnit < st.boundTextures.length) {
            if (st.boundTextures[st.activeTextureUnit] != texture) {
                st.boundTextures[st.activeTextureUnit] = texture;
                st.samplerBindGen++;
            }
        }
    }
    @Override public void activeTexture(int texture) {
        final ContextState st = s();
        st.activeTextureUnit = texture - GL13.GL_TEXTURE0;
    }

    static boolean isProxyTarget(int target) {
        return TextureInfoCache.isProxyTarget(target);
    }

    private void recordProxyTexImage(ContextState st, int target, int level, int internalFormat, int width, int height, int depth) {
        st.proxyTexture.record(target, level, internalFormat, width, height, depth, resourceManager.isMappableTextureFormat(internalFormat));
    }

    private static int boundTextureFor(ContextState st, int target) {
        return isProxyTarget(target) ? 0 : st.boundTextures[st.activeTextureUnit];
    }

    private int requestedMipLevels(int glId, int width, int height) {
        return Math.max(1, Math.min(resourceManager.getOrCreateTexSamplerState(glId).maxLevel + 1, TextureInfo.defaultMipLevels(width, height)));
    }

    private int fullMipLevels(int glId, int width, int height) {
        final int full = TextureInfo.defaultMipLevels(width, height);
        final int maxLevel = resourceManager.getOrCreateTexSamplerState(glId).maxLevel;
        return maxLevel >= 0 ? Math.min(full, maxLevel + 1) : full;
    }

    private boolean growForLevel(int glId, int level) {
        final ResourceManager.TextureMeta meta = resourceManager.getTextureMeta(glId);
        final int wanted = meta != null
            ? Math.max(level + 1, fullMipLevels(glId, meta.width(), meta.height()))
            : level + 1;
        return resourceManager.ensureTextureLevels(glId, wanted);
    }

    private void ensureLevel0Storage(ContextState st, int glId, int target, int internalFormat, int width, int height, int depth, int format, boolean mipmapped) {
        final int numLevels = mipmapped ? requestedMipLevels(glId, width, height) : 1;
        final boolean bgraSwizzle = format == GL12.GL_BGRA && (internalFormat == GL11.GL_RGBA || internalFormat == GL11.GL_RGBA8);
        final int targetSdlFormat = bgraSwizzle
            ? SDLGPU.SDL_GPU_TEXTUREFORMAT_B8G8R8A8_UNORM
            : resourceManager.mapTextureFormat(internalFormat);
        if (canReuseTexture(resourceManager.getTextureMeta(glId), resourceManager.getTextureHandle(glId),
                target, internalFormat, targetSdlFormat, width, height, depth, numLevels)) {
            return;
        }
        textureOps.releaseTextureForRealloc(st, glId);
        if (bgraSwizzle) {
            resourceManager.createTextureWithSdlFormat(glId, target, SDLGPU.SDL_GPU_TEXTUREFORMAT_B8G8R8A8_UNORM, internalFormat, width, height, depth, numLevels);
        } else {
            resourceManager.createTexture(glId, target, internalFormat, width, height, depth, numLevels);
        }
        resourceManager.refreshTextureReferences(glId);
    }

    private boolean dropStorageIfEmpty(ContextState st, int glId, int level, int width, int height, int depth) {
        if (width > 0 && height > 0 && depth > 0) return false;
        if (level == 0) {
            textureOps.releaseTextureForRealloc(st, glId);
            resourceManager.refreshTextureReferences(glId);
        }
        return true;
    }

    private static boolean canReuseTexture(ResourceManager.TextureMeta m, long handle, int target, int glFormat, int sdlFormat, int w, int h, int d, int levels) {
        return m != null
            && handle != 0
            && m.width() == w
            && m.height() == h
            && m.depth() == d
            && m.levels() >= levels
            && m.glTarget() == target
            && m.glFormat() == glFormat
            && m.sdlFormat() == sdlFormat;
    }

    @Override public void texImage2D(int target, int level, int internalFormat, int width, int height, int border, int format, int type, ByteBuffer pixels) {
        final ContextState st = s();
        if (isProxyTarget(target)) {
            recordProxyTexImage(st, target, level, internalFormat, width, height, 1);
            return;
        }
        final int glId = st.boundTextures[st.activeTextureUnit];
        if (glId == 0 || dropStorageIfEmpty(st, glId, level, width, height, 1)) return;

        if (level == 0) {
            ensureLevel0Storage(st, glId, target, internalFormat, width, height, 1, format, true);
        } else if (!growForLevel(glId, level)) {
            return;
        }

        textureOps.uploadTextureRegion(st, glId, resourceManager.getTextureMeta(glId), resourceManager.getTextureHandle(glId), pixels, 0, 0, width, height, level, format, type);
    }
    @Override public void texImage2D(int target, int level, int internalFormat, int width, int height, int border, int format, int type, DoubleBuffer pixels) {
        texImage2D(target, level, internalFormat, width, height, border, format, type, pixels != null ? MemoryUtil.memByteBuffer(pixels) : (ByteBuffer) null);
    }
    @Override public void texImage2D(int target, int level, int internalFormat, int width, int height, int border, int format, int type, FloatBuffer pixels) {
        texImage2D(target, level, internalFormat, width, height, border, format, type, pixels != null ? MemoryUtil.memByteBuffer(pixels) : (ByteBuffer) null);
    }
    @Override public void texImage2D(int target, int level, int internalFormat, int width, int height, int border, int format, int type, IntBuffer pixels) {
        texImage2D(target, level, internalFormat, width, height, border, format, type, pixels != null ? MemoryUtil.memByteBuffer(pixels) : (ByteBuffer) null);
    }
    @Override public void texImage3D(int target, int level, int internalFormat, int width, int height, int depth, int border, int format, int type, ByteBuffer pixels) {
        final ContextState st = s();
        if (isProxyTarget(target)) {
            recordProxyTexImage(st, target, level, internalFormat, width, height, depth);
            return;
        }
        final int glId = st.boundTextures[st.activeTextureUnit];
        if (glId == 0 || dropStorageIfEmpty(st, glId, level, width, height, depth)) return;

        if (level == 0) {
            ensureLevel0Storage(st, glId, target, internalFormat, width, height, depth, GL11.GL_NONE, false);
        } else if (!growForLevel(glId, level)) {
            return;
        }
        if (pixels == null) return;
        uploadSlices(st, glId, pixels, 0, 0, 0, width, height, depth, level, format, type);
    }
    @Override public void texImage3D(int target, int level, int internalFormat, int width, int height, int depth, int border, int format, int type, IntBuffer pixels) {
        texImage3D(target, level, internalFormat, width, height, depth, border, format, type, pixels != null ? MemoryUtil.memByteBuffer(pixels) : (ByteBuffer) null);
    }
    @Override public void texSubImage3D(int target, int level, int xoffset, int yoffset, int zoffset, int width, int height, int depth, int format, int type, ByteBuffer pixels) {
        final ContextState st = s();
        final int glId = boundTextureFor(st, target);
        if (glId == 0 || pixels == null) return;
        uploadSlices(st, glId, pixels, xoffset, yoffset, zoffset, width, height, depth, level, format, type);
    }

    private void uploadSlices(ContextState st, int glId, ByteBuffer pixels, int x, int y, int z, int width, int height, int depth, int level, int format, int type) {
        final long texHandle = resourceManager.getTextureHandle(glId);
        final ResourceManager.TextureMeta meta = resourceManager.getTextureMeta(glId);
        if (texHandle == 0 || meta == null || frameManager.getCommandBuffer() == 0) return;
        fboClearTracker.resolvePendingClearBeforeUpload(st, texHandle, meta, level, x, y, width, height);
        final long cp = frameManager.ensureCopyPass();
        if (cp == 0) return;
        final ByteBuffer unpacked = PixelOps.applyUnpackPixelStore(pixels, width, height * depth, format, type, st.pixelStore);
        final ByteBuffer prepped = PixelOps.prepareUploadBuffer(format, type, meta.sdlFormat(), unpacked, width, height * depth);
        try {
            if (meta.glTarget() == GL12.GL_TEXTURE_3D) {
                resourceManager.uploadToTexture3D(cp, prepped, texHandle, x, y, z, width, height, depth, level);
            } else {
                resourceManager.uploadToTextureLayers(cp, prepped, texHandle, x, y, z, width, height, depth, level);
            }
        } finally {
            if (prepped != unpacked) MemoryUtil.memFree(prepped);
            if (unpacked != pixels) MemoryUtil.memFree(unpacked);
        }
    }
    @Override public void texImage1D(int target, int level, int internalFormat, int width, int border, int format, int type, ByteBuffer pixels) {
        final ContextState st = s();
        if (isProxyTarget(target)) {
            recordProxyTexImage(st, target, level, internalFormat, width, 1, 1);
            return;
        }
        final int glId = st.boundTextures[st.activeTextureUnit];
        if (glId == 0 || dropStorageIfEmpty(st, glId, level, width, 1, 1)) return;

        if (level == 0) {
            ensureLevel0Storage(st, glId, target, internalFormat, width, 1, 1, GL11.GL_NONE, false);
        } else if (!growForLevel(glId, level)) {
            return;
        }
        if (pixels == null) return;
        textureOps.uploadTextureRegion(st, glId, resourceManager.getTextureMeta(glId), resourceManager.getTextureHandle(glId),
            pixels, 0, 0, width, 1, level, format, type);
    }
    @Override public void texImage2D(int target, int level, int internalFormat, int width, int height, int border, int format, int type, long pixelBufferOffset) {
        final ContextState st = s();
        if (isProxyTarget(target)) {
            recordProxyTexImage(st, target, level, internalFormat, width, height, 1);
            return;
        }
        final int glId = st.boundTextures[st.activeTextureUnit];
        if (glId == 0 || dropStorageIfEmpty(st, glId, level, width, height, 1)) return;

        if (level == 0) {
            ensureLevel0Storage(st, glId, target, internalFormat, width, height, 1, format, true);
        } else if (!growForLevel(glId, level)) {
            return;
        }

        if (st.boundPixelUnpackBuffer == 0) return;
        final ByteBuffer source = pixelUnpackSource(st, pixelBufferOffset, PixelOps.unpackedBytes(width, height, format, type, st.pixelStore));
        if (source == null) return;
        textureOps.uploadTextureRegion(st, glId, resourceManager.getTextureMeta(glId), resourceManager.getTextureHandle(glId), source, 0, 0, width, height, level, format, type);
    }

    @Override public void texImage1D(int target, int level, int internalFormat, int width, int border, int format, int type, long pixelBufferOffset) {
        texImage1D(target, level, internalFormat, width, border, format, type, boundUnpackSource(s(), target, pixelBufferOffset, width, 1, format, type));
    }
    @Override public void texImage3D(int target, int level, int internalFormat, int width, int height, int depth, int border, int format, int type, long pixelBufferOffset) {
        texImage3D(target, level, internalFormat, width, height, depth, border, format, type, boundUnpackSource(s(), target, pixelBufferOffset, width, height * depth, format, type));
    }
    @Override public void texSubImage1D(int target, int level, int xoffset, int width, int format, int type, long pboOffset) {
        texSubImage1D(target, level, xoffset, width, format, type, boundUnpackSource(s(), target, pboOffset, width, 1, format, type));
    }
    @Override public void texSubImage1D(int target, int level, int xoffset, int width, int format, int type, ByteBuffer pixels) {
        final ContextState st = s();
        final int glId = boundTextureFor(st, target);
        if (glId == 0 || pixels == null) return;
        textureOps.uploadTextureRegion(st, glId, resourceManager.getTextureMeta(glId), resourceManager.getTextureHandle(glId), pixels, xoffset, 0, width, 1, level, format, type);
    }
    @Override public void texSubImage3D(int target, int level, int xoffset, int yoffset, int zoffset, int width, int height, int depth, int format, int type, long pboOffset) {
        texSubImage3D(target, level, xoffset, yoffset, zoffset, width, height, depth, format, type, boundUnpackSource(s(), target, pboOffset, width, height * depth, format, type));
    }

    private ByteBuffer boundUnpackSource(ContextState st, int target, long offset, int width, int rows, int format, int type) {
        if (isProxyTarget(target) || st.boundPixelUnpackBuffer == 0) return null;
        return pixelUnpackSource(st, offset, PixelOps.unpackedBytes(width, rows, format, type, st.pixelStore));
    }

    @Override public void texSubImage2D(int target, int level, int xoffset, int yoffset, int width, int height, int format, int type, ByteBuffer pixels) {
        final ContextState st = s();
        final int glId = boundTextureFor(st, target);
        if (glId == 0 || pixels == null) return;
        textureOps.uploadTextureRegion(st, glId, resourceManager.getTextureMeta(glId), resourceManager.getTextureHandle(glId), pixels, xoffset, yoffset, width, height, level, format, type);
    }
    @Override public void texSubImage2D(int target, int level, int xoffset, int yoffset, int width, int height, int format, int type, IntBuffer pixels) {
        if (pixels != null) texSubImage2D(target, level, xoffset, yoffset, width, height, format, type, MemoryUtil.memByteBuffer(pixels));
    }
    @Override public void texSubImage2D(int target, int level, int xoffset, int yoffset, int width, int height, int format, int type, long pboOffset) {
        final ContextState st = s();
        if (st.boundPixelUnpackBuffer == 0) return;
        final int glId = boundTextureFor(st, target);
        if (glId == 0) return;
        final ByteBuffer source = pixelUnpackSource(st, pboOffset, PixelOps.unpackedBytes(width, height, format, type, st.pixelStore));
        if (source == null) return;
        textureOps.uploadTextureRegion(st, glId, resourceManager.getTextureMeta(glId), resourceManager.getTextureHandle(glId), source, xoffset, yoffset, width, height, level, format, type);
    }

    private ByteBuffer pixelUnpackSource(ContextState st, long offset, int len) {
        final int pbo = st.boundPixelUnpackBuffer;
        final ByteBuffer staged = resourceManager.pboBytes(pbo, offset, len);
        if (staged != null) return staged;
        if (offset < 0 || offset + len > resourceManager.getBufferSize(pbo)) {
            warnInvalidBufferOp("pixel unpack read out of range", pbo);
            return null;
        }
        if (pboReadScratch == null || pboReadScratch.capacity() < len) {
            if (pboReadScratch != null) MemoryUtil.memFree(pboReadScratch);
            pboReadScratch = MemoryUtil.memAlloc(len);
        }
        pboReadScratch.position(0).limit(len);
        seedMappedStaging(GL30.GL_PIXEL_UNPACK_BUFFER, pbo, offset, len, pboReadScratch);
        return pboReadScratch.position(0).limit(len);
    }

    private void recordPboStaging(int glId, long offset, int length, ByteBuffer bytes) {
        if (isBoundAsSsbo(s(), glId)) {
            MemoryUtil.memFree(bytes);
            return;
        }
        final ResourceManager.PboStaging old = resourceManager.putPboStaging(glId, offset, length, bytes);
        if (old != null && old.bytes() != bytes) MemoryUtil.memFree(old.bytes());
    }

    private void stagePixelUnpackWrite(int glId, long offset, ByteBuffer data, int dataPos, int len, ResourceManager.PboStaging previous) {
        if (previous != null && previous.covers(offset, len)) {
            ByteRegionCopy.copyByteRegion(data, dataPos, previous.bytes(), (int) (offset - previous.offset()), len);
            recordPboStaging(glId, previous.offset(), previous.length(), previous.bytes());
        } else {
            stagePixelUnpackCopy(glId, offset, data, dataPos, len, previous != null ? previous.bytes() : null);
        }
    }

    private void stagePixelUnpackCopy(int glId, long offset, ByteBuffer data, int dataPos, int len, ByteBuffer reuse) {
        ByteBuffer bytes = reuse;
        if (bytes == null || bytes.capacity() < len) {
            if (bytes != null) MemoryUtil.memFree(bytes);
            bytes = MemoryUtil.memAlloc(Math.max(1, len));
        }
        ByteRegionCopy.copyByteRegion(data, dataPos, bytes, 0, len);
        recordPboStaging(glId, offset, len, bytes);
    }
    @Override public TextureStaging beginTextureStaging(int level, int x, int y, int width, int height) {
        final int glId = boundTextureFor(s(), GL11.GL_TEXTURE_2D);
        if (glId == 0) return null;
        final ResourceManager.TextureMeta meta = resourceManager.getTextureMeta(glId);
        if (meta == null || level >= meta.levels()) return null;
        final long texHandle = resourceManager.getTextureHandle(glId);
        if (texHandle == 0 || frameManager.getCommandBuffer() == 0) return null;
        return resourceManager.beginTextureStaging(glId, texHandle, PixelOps.isBgraSdlFormat(meta.sdlFormat()), level, x, y, width, height);
    }

    @Override public boolean commitTextureStaging(TextureStaging staging) {
        final ResourceManager.TextureStagingRegion region = (ResourceManager.TextureStagingRegion) staging;
        final ContextState st = s();
        final ResourceManager.TextureMeta meta = resourceManager.getTextureMeta(region.glId());
        final boolean clearResolved = fboClearTracker.resolvePendingClearBeforeUpload(st, region.texHandle(), meta, region.level(), region.x(), region.y(), region.width(), region.height());
        final boolean defer = !clearResolved && resourceManager.shouldDeferTextureUpload(st, region.glId(), region.texHandle());
        if (!defer || !resourceManager.commitTextureStagingDeferred(st, region)) {
            final long cp = frameManager.ensureCopyPass();
            if (cp == 0) {
                resourceManager.abandonTextureStaging(region);
                return false;
            }
            resourceManager.commitTextureStagingInline(cp, region);
        }
        if (meta != null) textureOps.trackMipUploadForTexture(region.glId(), region.level(), meta.levels());
        return true;
    }

    @Override public void abandonTextureStaging(TextureStaging staging) {
        resourceManager.abandonTextureStaging((ResourceManager.TextureStagingRegion) staging);
    }

    @Override public void copyTexSubImage2D(int target, int level, int xoffset, int yoffset, int x, int y, int width, int height) {
        final ContextState cs = s();
        textureOps.copyTexSubImageImpl(cs, boundTextureFor(cs, target), level, xoffset, yoffset, x, y, width, height);
    }

    @Override public void copyTexImage2D(int target, int level, int internalFormat, int x, int y, int width, int height, int border) {
        final ContextState cs = s();
        final int destGlId = boundTextureFor(cs, target);
        if (destGlId == 0 || dropStorageIfEmpty(cs, destGlId, level, width, height, 1)) return;

        if (level == 0) {
            ensureLevel0Storage(cs, destGlId, target, internalFormat, width, height, 1, GL11.GL_NONE, true);
        } else if (!growForLevel(destGlId, level)) {
            return;
        }

        textureOps.copyTexSubImageImpl(cs, destGlId, level, 0, 0, x, y, width, height);
    }

    @Override public void texParameteri(int target, int pname, int param) {
        final ContextState cs = s();
        textureOps.texParameteri(cs, pname, param, boundTextureFor(cs, target));
    }

    @Override public void texParameterf(int target, int pname, float param) {
        final ContextState cs = s();
        textureOps.texParameterf(cs, pname, param, boundTextureFor(cs, target));
    }

    @Override public void texParameteriv(int target, int pname, IntBuffer params) {
        if (params != null && params.remaining() > 0) texParameteri(target, pname, params.get(0));
    }
    @Override public void texParameterfv(int target, int pname, FloatBuffer params) {
        if (params != null && params.remaining() > 0) texParameterf(target, pname, params.get(params.position()));
    }
    @Override public int getTexParameteri(int target, int pname) {
        final ContextState cs = s();
        return getTextureParameteri(boundTextureFor(cs, target), target, pname);
    }
    @Override public float getTexParameterf(int target, int pname) {
        final ContextState cs = s();
        return getTextureParameterf(boundTextureFor(cs, target), target, pname);
    }
    @Override public int getTexLevelParameteri(int target, int level, int pname) {
        final ContextState cs = s();
        if (isProxyTarget(target)) return cs.proxyTexture.levelParameter(target, level, pname);
        if (target == GL31.GL_TEXTURE_BUFFER) {
            final int texture = cs.boundBufferTextures[cs.activeTextureUnit];
            final int store = resourceManager.getTextureBufferStore(texture);
            return switch (pname) {
                case GL31.GL_TEXTURE_BUFFER_DATA_STORE_BINDING -> store;
                case GL11.GL_TEXTURE_INTERNAL_FORMAT -> store != 0 ? resourceManager.getTextureBufferFormat(texture) : GL30.GL_R8;
                case GL11.GL_TEXTURE_WIDTH -> store != 0 ? (int) (Math.min(resourceManager.getTextureStoreSize(store), device.storageBufferLimit()) / ((long) Integer.BYTES * resourceManager.getTextureBufferComponents(texture))) : 0;
                case GL11.GL_TEXTURE_HEIGHT -> store != 0 ? 1 : 0;
                case GL43.GL_TEXTURE_BUFFER_SIZE -> store != 0 ? (int) resourceManager.getTextureStoreSize(store) : 0;
                case GL43.GL_TEXTURE_BUFFER_OFFSET -> 0;
                default -> throw new UnsupportedOperationException("glGetTexLevelParameteri(GL_TEXTURE_BUFFER, 0x" + Integer.toHexString(pname) + ") is not emulated on SDL GPU");
            };
        }
        final int glId = cs.boundTextures[cs.activeTextureUnit];
        final ResourceManager.TextureMeta meta = resourceManager.getTextureMeta(glId);
        if (meta == null) return 0;
        return switch (pname) {
            case GL11.GL_TEXTURE_WIDTH -> TextureInfo.mipLevelSize(meta.width(), level);
            case GL11.GL_TEXTURE_HEIGHT -> TextureInfo.mipLevelSize(meta.height(), level);
            case GL11.GL_TEXTURE_INTERNAL_FORMAT -> {
                final int stored = meta.glFormat();
                yield TextureInfoCache.isGenericCompressedInternalFormat(stored) ? GL11.GL_RGBA8 : stored;
            }
            default -> 0;
        };
    }
    @Override public void generateMipmap(int target) {
        generateTextureMipmap(boundTextureFor(s(), target));
    }
    @Override public void pixelStorei(int pname, int param) {
        final ContextState.PixelStoreState ps = s().pixelStore;
        switch (pname) {
            case GL11.GL_UNPACK_ALIGNMENT -> ps.unpackAlignment = param;
            case GL11.GL_PACK_ALIGNMENT -> { if (param == 1 || param == 2 || param == 4 || param == 8) ps.packAlignment = param; }
            case GL11.GL_PACK_ROW_LENGTH -> { if (param >= 0) ps.packRowLength = param; }
            case GL11.GL_PACK_SKIP_PIXELS -> { if (param >= 0) ps.packSkipPixels = param; }
            case GL11.GL_PACK_SKIP_ROWS -> { if (param >= 0) ps.packSkipRows = param; }
            case GL11.GL_PACK_SWAP_BYTES -> ps.packSwapBytes = param != 0;
            case GL11.GL_UNPACK_ROW_LENGTH -> ps.unpackRowLength = param;
            case GL11.GL_UNPACK_SKIP_PIXELS -> ps.unpackSkipPixels = param;
            case GL11.GL_UNPACK_SKIP_ROWS -> ps.unpackSkipRows = param;
            default -> { /* GL_UNPACK_SWAP_BYTES etc are ignored */ }
        }
    }

    @Override public int genSamplers() { return resourceManager.genSampler(); }
    @Override public void deleteSamplers(int sampler) {
        resourceManager.deleteSamplerObject(sampler);
        final ContextState st = s();
        for (int i = 0; i < st.boundSamplerObjects.length; i++) {
            if (st.boundSamplerObjects[i] == sampler) {
                st.boundSamplerObjects[i] = 0;
                st.samplerBindGen++;
            }
        }
        resourceManager.deleteSampler(sampler);
    }
    @Override public void bindSampler(int unit, int sampler) {
        final ContextState st = s();
        if (unit >= 0 && unit < st.boundSamplerObjects.length) {
            if (st.boundSamplerObjects[unit] != sampler) {
                st.boundSamplerObjects[unit] = sampler;
                st.samplerBindGen++;
            }
        }
    }
    @Override public void samplerParameteri(int sampler, int pname, int param) {
        if (sampler == 0) return;
        final TextureSamplerState ss = resourceManager.getOrCreateSamplerObject(sampler);
        if (ss.invalidate(ss.seti(pname, param))) s().samplerBindGen++;
    }
    @Override public void samplerParameterf(int sampler, int pname, float param) {
        if (sampler == 0) return;
        final TextureSamplerState ss = resourceManager.getOrCreateSamplerObject(sampler);
        if (ss.invalidate(ss.setf(pname, param))) s().samplerBindGen++;
    }

    @Override public int genFramebuffers() {
        final int id = resourceManager.genFboId();
        resourceManager.createFbo(id);
        return id;
    }

    @Override public void deleteFramebuffers(int framebuffer) {
        final ContextState cs = s();
        final boolean drawBound = cs.boundFboId == framebuffer;
        final boolean readBound = cs.boundReadFboId == framebuffer;
        resourceManager.deleteFbo(framebuffer);
        if (drawBound) bindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER, 0);
        if (readBound) bindFramebuffer(GL30.GL_READ_FRAMEBUFFER, 0);
    }

    @Override public void bindFramebuffer(int target, int framebuffer) {
        final ContextState cs = s();
        if (framebuffer == 0) framebuffer = cs.defaultFboId;
        final boolean isRead = target == GL30.GL_READ_FRAMEBUFFER;
        final boolean isDraw = target == GL30.GL_DRAW_FRAMEBUFFER;
        final boolean isBoth = !isRead && !isDraw;

        if (isRead) {
            cs.boundReadFboId = framebuffer;
            return;
        }

        if (isBoth) {
            cs.boundReadFboId = framebuffer;
        }

        if (cs.boundFboId == framebuffer) return;
        final FboState drawing = framebuffer != 0 ? resourceManager.getFbo(framebuffer) : null;
        if (drawing != null && drawing.readOnlyColor) makeColorTargets(drawing);
        final int oldFboId = cs.boundFboId;
        final boolean structurallyIdentical = oldFboId != 0 && framebuffer != 0 && fboClearTracker.fbosHaveSameAttachments(cs, oldFboId, framebuffer);
        cs.boundFboId = framebuffer;

        if (structurallyIdentical) {
            return;
        }

        if (framebuffer == 0) {
            cs.pipeline.setColorTargetFormats(cachedSwapchainFormatArray);
            cs.pipeline.setDrawBuffers(null);
            cs.pipeline.setDepthTargetFormat(resourceManager.getSwapchainDepthStencilFormat());
        } else if (drawing != null) {
            fboClearTracker.updatePipelineCacheColorFormats(cs, drawing);
            cs.pipeline.setDepthTargetFormat(drawing.depthTexture != 0 ? drawing.depthFormat : 0);
        }
        cs.pipeline.markOutputDirty();
    }

    private void makeColorTargets(FboState fbo) {
        for (int i = 0; i < fbo.colorAttachmentCount; i++) {
            final int glId = fbo.colorGlIds[i];
            if (glId == 0) continue;
            fbo.colorTextures[i] = resourceManager.ensureTextureUsage(glId, SDL_GPU_TEXTUREUSAGE_SAMPLER | SDL_GPU_TEXTUREUSAGE_COLOR_TARGET);
            resourceManager.markFboAttachment(glId);
        }
        fbo.readOnlyColor = false;
        fbo.targetsDirty = true;
    }

    @Override public void framebufferTexture2D(int target, int attachment, int textarget, int texture, int level) {
        final ContextState cs = s();
        final int fboId = target == GL30.GL_READ_FRAMEBUFFER ? cs.boundReadFboId : cs.boundFboId;
        if (fboId == cs.defaultFboId) return;
        final FboState fbo = resourceManager.getFbo(fboId);
        if (fbo == null) return;
        final boolean drawTarget = fboId == cs.boundFboId;

        final int colorIdx = attachment - GL30.GL_COLOR_ATTACHMENT0;
        if (colorIdx >= 0 && colorIdx < ContextState.MAX_COLOR_ATTACHMENTS) {
            if (texture == 0) {
                fbo.detachColor(colorIdx);
                if (drawTarget) {
                    fboClearTracker.updatePipelineCacheColorFormats(cs, fbo);
                    cs.pipeline.markOutputDirty();
                }
                return;
            }
            final long handle = resourceManager.ensureTextureUsage(texture, drawTarget ? SDL_GPU_TEXTUREUSAGE_SAMPLER | SDL_GPU_TEXTUREUSAGE_COLOR_TARGET : SDL_GPU_TEXTUREUSAGE_SAMPLER);
            final ResourceManager.TextureMeta meta = resourceManager.getTextureMeta(texture);
            fbo.colorTextures[colorIdx] = handle;
            fbo.colorGlIds[colorIdx] = texture;
            fbo.colorLevels[colorIdx] = level;
            if (drawTarget) {
                resourceManager.markFboAttachment(texture);
            } else {
                fbo.readOnlyColor = true;
            }
            fbo.targetsDirty = true;
            if (meta != null) {
                fbo.colorFormats[colorIdx] = meta.sdlFormat();
                if (colorIdx == 0) {
                    fbo.width = TextureInfo.mipLevelSize(meta.width(), level);
                    fbo.height = TextureInfo.mipLevelSize(meta.height(), level);
                }
            }
            fbo.colorAttachmentCount = Math.max(fbo.colorAttachmentCount, colorIdx + 1);
            fbo.cachedFormatsDirty = true;
            if (drawTarget) {
                fboClearTracker.updatePipelineCacheColorFormats(cs, fbo);
                cs.pipeline.markOutputDirty();
            }
        } else if (attachment == GL30.GL_DEPTH_ATTACHMENT || attachment == GL30.GL_DEPTH_STENCIL_ATTACHMENT || attachment == GL30.GL_STENCIL_ATTACHMENT) {
            final boolean stencilOnly = attachment == GL30.GL_STENCIL_ATTACHMENT;
            if (texture == 0) {
                if (stencilOnly && fbo.depthGlId != 0) return;
                fbo.detachDepth();
                if (drawTarget) {
                    cs.pipeline.hasDepthTarget = false;
                    cs.pipeline.depthTargetFormat = 0;
                    cs.pipeline.markOutputDirty();
                }
                return;
            }
            if (stencilOnly && fbo.depthGlId != 0 && fbo.depthGlId != texture) {
                if (!warnedSplitStencilAttachment) {
                    warnedSplitStencilAttachment = true;
                    LOG.warn("Separate stencil attachment (tex {}) on an FBO whose depth attachment is tex {}; SDL has no separate stencil aspect, keeping depth", texture, fbo.depthGlId);
                }
                return;
            }
            final long handle = resourceManager.ensureTextureUsage(texture, SDL_GPU_TEXTUREUSAGE_DEPTH_STENCIL_TARGET);
            final ResourceManager.TextureMeta meta = resourceManager.getTextureMeta(texture);
            fbo.depthTexture = handle;
            fbo.depthGlId = texture;
            fbo.depthLevel = level;
            resourceManager.markFboAttachment(texture);
            fbo.targetsDirty = true;
            if (meta != null) {
                fbo.depthFormat = meta.sdlFormat();
            }
            if (drawTarget) {
                cs.pipeline.hasDepthTarget = true;
                cs.pipeline.depthTargetFormat = fbo.depthFormat;
                cs.pipeline.markOutputDirty();
            }
        }
    }

    @Override public void framebufferTexture1D(int target, int attachment, int textarget, int texture, int level) {
        framebufferTexture2D(target, attachment, GL11.GL_TEXTURE_2D, texture, level);
    }

    @Override public void framebufferTexture3D(int target, int attachment, int textarget, int texture, int level, int zoffset) {
        throw new UnsupportedOperationException("SDL-GPU FboState attachments store only texture and mip level; no depth-plane (layer_or_depth_plane) slot for glFramebufferTexture3D");
    }

    @Override public void framebufferTextureLayer(int target, int attachment, int texture, int level, int layer) {
        throw new UnsupportedOperationException("SDL-GPU FboState attachments store only texture and mip level; no array-layer slot for glFramebufferTextureLayer");
    }

    @Override public void framebufferTexture(int target, int attachment, int texture, int level) {
        framebufferTexture2D(target, attachment, GL11.GL_TEXTURE_2D, texture, level);
    }

    @Override public int checkFramebufferStatus(int target) { return GL30.GL_FRAMEBUFFER_COMPLETE; }
    @Override public void blitFramebuffer(int srcX0, int srcY0, int srcX1, int srcY1, int dstX0, int dstY0, int dstX1, int dstY1, int mask, int filter) {
        final ContextState cs = s();
        blitNamedFramebuffer(cs.boundReadFboId, cs.boundFboId, srcX0, srcY0, srcX1, srcY1, dstX0, dstY0, dstX1, dstY1, mask, filter);
    }
    private static final int[] EMPTY_DRAW_BUFFERS = new int[0];

    private static int classifyDrawBuffer(int buf) {
        if (buf >= GL30.GL_COLOR_ATTACHMENT0 && buf < GL30.GL_COLOR_ATTACHMENT0 + ContextState.MAX_COLOR_ATTACHMENTS) {
            return buf - GL30.GL_COLOR_ATTACHMENT0;
        }
        return -1;
    }

    @Override public void drawBuffers(int buffer) {
        final ContextState cs = s();
        if (cs.boundFboId == cs.defaultFboId) return;
        final FboState fbo = resourceManager.getFbo(cs.boundFboId);
        if (fbo == null) return;

        if (buffer == GL11.GL_NONE) {
            if (fbo.drawBuffers.length == 0) return;
            frameManager.endRenderPassIfActive(FrameManager.PASS_END_TARGET);
            fbo.drawBuffers = EMPTY_DRAW_BUFFERS;
            markDrawBuffersChanged(fbo, true);
            return;
        }
        final int idx = classifyDrawBuffer(buffer);
        if (fbo.drawBuffers.length == 1 && fbo.drawBuffers[0] == idx) return;
        frameManager.endRenderPassIfActive(FrameManager.PASS_END_TARGET);
        if (fbo.drawBuffers.length == 1) {
            fbo.drawBuffers[0] = idx;
        } else {
            fbo.drawBuffers = new int[]{idx};
        }
        markDrawBuffersChanged(fbo, true);
    }
    @Override public void drawBuffers(IntBuffer bufs) {
        final ContextState cs = s();
        if (cs.boundFboId == cs.defaultFboId) return;
        final FboState fbo = resourceManager.getFbo(cs.boundFboId);
        if (fbo == null) return;
        applyDrawBuffersFromIntBuffer(fbo, bufs, true);
    }

    private void applyDrawBuffersFromIntBuffer(FboState fbo, IntBuffer bufs, boolean isBound) {
        final int count = bufs.remaining();
        if (count > ContextState.MAX_COLOR_ATTACHMENTS) return;
        final int basePos = bufs.position();
        if (fbo.drawBuffers.length == count) {
            boolean same = true;
            for (int i = 0; i < count; i++) {
                if (fbo.drawBuffers[i] != classifyDrawBuffer(bufs.get(basePos + i))) { same = false; break; }
            }
            if (same) return;
        }
        if (isBound) frameManager.endRenderPassIfActive(FrameManager.PASS_END_TARGET);
        final int[] indices = (fbo.drawBuffers.length == count) ? fbo.drawBuffers : new int[count];
        for (int i = 0; i < count; i++) {
            indices[i] = classifyDrawBuffer(bufs.get(basePos + i));
        }
        if (indices != fbo.drawBuffers) fbo.drawBuffers = indices;
        markDrawBuffersChanged(fbo, isBound);
    }

    private void markDrawBuffersChanged(FboState fbo, boolean isBound) {
        final ContextState cs = s();
        fbo.targetsDirty = true;
        fbo.cachedFormatsDirty = true;
        if (isBound) {
            fboClearTracker.updatePipelineCacheColorFormats(cs, fbo);
            cs.pipeline.markOutputDirty();
        }
    }
    @Override public void readBuffer(int mode) {
        final ContextState cs = s();
        final int fboId = cs.boundReadFboId;
        if (fboId == cs.defaultFboId) return;
        final FboState fbo = resourceManager.getFbo(fboId);
        if (fbo == null) return;
        if (mode >= GL30.GL_COLOR_ATTACHMENT0 && mode < GL30.GL_COLOR_ATTACHMENT0 + ContextState.MAX_COLOR_ATTACHMENTS) {
            fbo.readBufferIndex = mode - GL30.GL_COLOR_ATTACHMENT0;
        }
    }


    private static final int READBACK_COLOR = 0;
    private static final int READBACK_DEPTH = 1;
    private static final int READBACK_STENCIL = 2;
    private static final int READBACK_DEPTH_STENCIL = 3;

    @Override public void readPixels(int x, int y, int width, int height, int format, int type, ByteBuffer pixels) {
        if (pixels == null) return;
        readPixelsInto(x, y, width, height, format, type, MemoryUtil.memAddress(pixels), pixels.remaining(), 0, 0L);
    }
    @Override public void readPixels(int x, int y, int width, int height, int format, int type, FloatBuffer pixels) {
        if (pixels == null) return;
        readPixelsInto(x, y, width, height, format, type, MemoryUtil.memAddress(pixels), (long) pixels.remaining() << 2, 0, 0L);
    }
    @Override public void readPixels(int x, int y, int width, int height, int format, int type, IntBuffer pixels) {
        if (pixels == null) return;
        readPixelsInto(x, y, width, height, format, type, MemoryUtil.memAddress(pixels), (long) pixels.remaining() << 2, 0, 0L);
    }
    @Override public void readPixels(int x, int y, int width, int height, int format, int type, long pixelBufferOffset) {
        final int pbo = s().boundPixelPackBuffer;
        if (pbo == 0) return;
        readPixelsInto(x, y, width, height, format, type, 0L, resourceManager.getBufferSize(pbo) - pixelBufferOffset, pbo, pixelBufferOffset);
    }
    @Override public void getTexImage(int target, int level, int format, int type, ByteBuffer pixels) {
        if (pixels == null) return;
        getTexImageInto(target, level, format, type, MemoryUtil.memAddress(pixels), pixels.remaining(), 0, 0L);
    }
    @Override public void getTexImage(int target, int level, int format, int type, IntBuffer pixels) {
        if (pixels == null) return;
        getTexImageInto(target, level, format, type, MemoryUtil.memAddress(pixels), (long) pixels.remaining() << 2, 0, 0L);
    }
    @Override public void getTexImage(int target, int level, int format, int type, long pixelBufferOffset) {
        final int pbo = s().boundPixelPackBuffer;
        if (pbo == 0) return;
        getTexImageInto(target, level, format, type, 0L, resourceManager.getBufferSize(pbo) - pixelBufferOffset, pbo, pixelBufferOffset);
    }

    private static int readbackKind(int format) {
        if (PixelCodec.isDepthStencilFormat(format)) return READBACK_DEPTH_STENCIL;
        if (PixelCodec.isDepthFormat(format)) return READBACK_DEPTH;
        if (PixelCodec.isStencilFormat(format)) return READBACK_STENCIL;
        return READBACK_COLOR;
    }

    private static PackState loadPackState(ContextState cs) {
        final ContextState.PixelStoreState store = cs.pixelStore;
        final PackState ps = cs.packState;
        ps.alignment = store.packAlignment;
        ps.rowLength = store.packRowLength;
        ps.skipPixels = store.packSkipPixels;
        ps.skipRows = store.packSkipRows;
        ps.swapBytes = store.packSwapBytes;
        return ps;
    }

    private static void checkReadbackCapacity(int format, int type, int width, int height, PackState ps, long capacity) {
        final long needed = PixelCodec.imageSize(format, type, width, height, ps);
        if (capacity < needed) throw new IllegalArgumentException("readback of " + width + "x" + height + " format 0x" + Integer.toHexString(format) + " type 0x" + Integer.toHexString(type) + " needs " + needed + " bytes, destination has " + capacity);
    }

    @Override public ScreenCapture createScreenCapture(int width, int height) {
        return new SDLScreenCapture(this, device, frameManager, resourceManager, textureOps, width, height);
    }

    ColorSource colorSourceForRead(int fboId) {
        final FboState fbo = fboId != 0 ? resourceManager.getFbo(fboId) : null;
        if (fbo == null) return null;
        final ContextState cs = s();
        final ColorSource source = resolveColorAttachment(fbo, cs.readColor);
        if (source.texture == 0L || source.width <= 0 || source.height <= 0) return null;
        fboClearTracker.materializePendingClearForRead(cs, frameManager.frame(), source.texture);
        return source;
    }

    private ColorSource resolveColorAttachment(FboState fbo, ColorSource out) {
        final int colorGlId = fbo.colorGlIds[fbo.readBufferIndex];
        final ResourceManager.TextureMeta meta = resourceManager.getTextureMeta(colorGlId);
        out.texture = resourceManager.getTextureHandle(colorGlId);
        out.level = fbo.colorLevels[fbo.readBufferIndex];
        out.sdlFormat = meta != null ? meta.sdlFormat() : SDL_GPU_TEXTUREFORMAT_R8G8B8A8_UNORM;
        out.glBaseFormat = meta != null ? PixelCodec.glBaseFormat(meta.glFormat()) : GL11.GL_RGBA;
        out.width = meta != null ? TextureInfo.mipLevelSize(meta.width(), out.level) : fbo.width;
        out.height = meta != null ? TextureInfo.mipLevelSize(meta.height(), out.level) : fbo.height;
        return out;
    }

    private void readPixelsInto(int x, int y, int width, int height, int format, int type, long dst, long capacity, int pbo, long pboOffset) {
        PixelCodec.validate(format, type);
        if (width <= 0 || height <= 0) return;
        final ContextState cs = s();
        checkReadbackCapacity(format, type, width, height, loadPackState(cs), capacity);
        final int kind = readbackKind(format);
        final boolean fromFbo0 = cs.boundReadFboId == 0;
        long colorTex = 0L;
        int colorFormat = 0;
        int colorBase = GL11.GL_RGBA;
        long depthTex = 0L;
        int depthFormat = 0;
        final int srcWidth;
        final int srcHeight;
        int srcLevel = 0;
        if (fromFbo0) {
            srcWidth = frameManager.getFbo0Width();
            srcHeight = frameManager.getFbo0Height();
            if (kind == READBACK_COLOR) {
                colorTex = frameManager.getFbo0Texture();
                colorFormat = frameManager.getSwapchainFormat();
            } else {
                depthFormat = resourceManager.getSwapchainDepthStencilFormat();
                if (depthFormat != 0) depthTex = resourceManager.getSwapchainDepthStencil();
            }
        } else {
            final FboState fbo = resourceManager.getFbo(cs.boundReadFboId);
            if (fbo == null) return;
            if (kind == READBACK_COLOR) {
                final ColorSource source = resolveColorAttachment(fbo, cs.readColor);
                colorTex = source.texture;
                colorFormat = source.sdlFormat;
                colorBase = source.glBaseFormat;
                srcLevel = source.level;
                srcWidth = source.width;
                srcHeight = source.height;
            } else {
                if (fbo.depthLevel != 0) throw new UnsupportedOperationException("glReadPixels of a depth/stencil attachment at level " + fbo.depthLevel + " is not supported on SDL-GPU");
                depthTex = fbo.depthTexture;
                depthFormat = fbo.depthFormat;
                srcWidth = fbo.width;
                srcHeight = fbo.height;
            }
        }
        if (srcWidth <= 0 || srcHeight <= 0) return;
        final int srcY = fromFbo0 ? srcHeight - y - height : y;
        final CopyRectClip.Rect r = cs.copyRect;
        if (!CopyRectClip.clip(x, srcY, 0, 0, width, height, srcWidth, srcHeight, width, height, r)) return;
        readback(cs, true, kind, colorTex, colorFormat, colorBase, depthTex, depthFormat, srcLevel, srcWidth, srcHeight,
            r.srcX, r.srcY, r.width, r.height, fromFbo0,
            width, r.dstX, fromFbo0 ? height - r.height - r.dstY : r.dstY, format, type, dst, pbo, pboOffset);
    }

    private void getTexImageInto(int target, int level, int format, int type, long dst, long capacity, int pbo, long pboOffset) {
        PixelCodec.validate(format, type);
        final ContextState cs = s();
        final int glId = boundTextureFor(cs, target);
        final ResourceManager.TextureMeta meta = resourceManager.getTextureMeta(glId);
        if (meta == null || level < 0 || level >= meta.levels()) return;
        final int width = TextureInfo.mipLevelSize(meta.width(), level);
        final int height = TextureInfo.mipLevelSize(meta.height(), level);
        if (width <= 0 || height <= 0) return;
        checkReadbackCapacity(format, type, width, height, loadPackState(cs), capacity);
        final int kind = readbackKind(format);
        final long texHandle = resourceManager.getTextureHandle(glId);
        final int sdlFormat = meta.sdlFormat();
        if ((kind == READBACK_COLOR) == PixelOps.isDepthFormat(sdlFormat)) return;
        if (kind != READBACK_COLOR && level != 0) throw new UnsupportedOperationException("glGetTexImage of depth/stencil level " + level + " is not supported on SDL-GPU");
        readback(cs, false, kind, kind == READBACK_COLOR ? texHandle : 0L, sdlFormat, PixelCodec.glBaseFormat(meta.glFormat()), kind == READBACK_COLOR ? 0L : texHandle, sdlFormat, level, width, height,
            0, 0, width, height, false, width, 0, 0, format, type, dst, pbo, pboOffset);
    }

    private void readback(ContextState cs, boolean readPixels, int kind, long colorTex, int colorFormat, int colorBase, long depthTex, int depthFormat, int level, int srcWidth, int srcHeight,
                          int sx, int sy, int w, int h, boolean flipRows, int width, int colOffset, int rowOffset, int format, int type, long dst, int pbo, long pboOffset) {
        final boolean wantsStencil = kind == READBACK_STENCIL || kind == READBACK_DEPTH_STENCIL;
        if (kind == READBACK_COLOR ? colorTex == 0L : depthTex == 0L) return;
        if (wantsStencil && !PixelOps.isDepthStencilFormat(depthFormat)) return;

        final int texelBytes = switch (kind) {
            case READBACK_COLOR -> PixelOps.sdlFormatTexelBytes(colorFormat);
            case READBACK_STENCIL -> 1;
            default -> 4;
        };
        final int primaryBytes = w * h * texelBytes;
        final int stencilOffset = alignReadback(primaryBytes);
        final int downloadEnd = kind == READBACK_DEPTH_STENCIL ? stencilOffset + alignReadback(w * h) : stencilOffset;

        final PackState ps = cs.packState;
        final ContextState.PixelStoreState store = cs.pixelStore;
        final int pixelBytes = GLTypes.pixelBytes(format, type);
        ps.alignment = store.packAlignment;
        ps.rowLength = store.packRowLength > 0 ? store.packRowLength : width;
        ps.skipPixels = store.packSkipPixels + colOffset;
        ps.skipRows = store.packSkipRows + rowOffset;
        final long stride = PixelCodec.rowStride(format, type, width, ps);
        final long firstByte = ps.skipRows * stride + (long) ps.skipPixels * pixelBytes;
        final long endByte = (long) (ps.skipRows + h - 1) * stride + (long) (ps.skipPixels + w) * pixelBytes;

        final long base = textureOps.ensureReadbackStaging(pbo != 0 ? downloadEnd + endByte : downloadEnd);
        final long packDst = pbo != 0 ? base + downloadEnd : dst;
        switch (kind) {
            case READBACK_COLOR -> {
                fboClearTracker.materializePendingClearForRead(cs, frameManager.frame(), colorTex);
                flushAndSubmitMidFrame();
                textureOps.readbackTextureToStaging(colorTex, sx, sy, w, h, level, 0, primaryBytes);
                PixelPack.packColor(base, colorFormat, colorBase, w * texelBytes, w, h, flipRows, readPixels, format, type, ps, packDst);
            }
            case READBACK_DEPTH -> {
                final long depth = requireReadbackScratch(depthStencilReadback.renderDepth(cs, depthTex, depthFormat, srcWidth, srcHeight), "depth");
                flushAndSubmitMidFrame();
                textureOps.readbackTextureToStaging(depth, sx, sy, w, h, 0, 0, primaryBytes);
                PixelCodec.packDepth(base, w * 4, w, h, flipRows, type, ps, packDst);
            }
            case READBACK_STENCIL -> {
                final long stencil = requireReadbackScratch(depthStencilReadback.renderStencil(cs, depthTex, depthFormat, srcWidth, srcHeight), "stencil");
                flushAndSubmitMidFrame();
                textureOps.readbackTextureToStaging(stencil, sx, sy, w, h, 0, 0, primaryBytes);
                PixelCodec.packStencil(base, w, w, h, flipRows, type, ps, packDst);
            }
            default -> {
                final long depth = requireReadbackScratch(depthStencilReadback.renderDepth(cs, depthTex, depthFormat, srcWidth, srcHeight), "depth");
                final long stencil = requireReadbackScratch(depthStencilReadback.renderStencil(cs, depthTex, depthFormat, srcWidth, srcHeight), "stencil");
                flushAndSubmitMidFrame();
                textureOps.readbackTextureToStaging(depth, sx, sy, w, h, 0, 0, primaryBytes);
                textureOps.readbackTextureToStaging(stencil, sx, sy, w, h, 0, stencilOffset, w * h);
                PixelCodec.packDepthStencil(base, base + stencilOffset, w * 4, w, w, h, flipRows, type, ps, packDst);
            }
        }
        if (pbo != 0) uploadReadbackToPixelPackBuffer(pbo, pboOffset, (int) (downloadEnd + firstByte), (int) (endByte - firstByte), firstByte);
    }

    private static long requireReadbackScratch(long scratch, String what) {
        if (scratch == 0L) throw new IllegalStateException("SDL-GPU " + what + " readback pass unavailable (no active frame, or the attachment cannot be sampled)");
        return scratch;
    }

    private static int alignReadback(int bytes) {
        return (bytes + 15) & ~15;
    }

    private void uploadReadbackToPixelPackBuffer(int pbo, long pboOffset, int stagingOffset, int size, long firstByte) {
        final long handle = resourceManager.getBufferHandle(pbo);
        if (handle == 0 || frameManager.getCommandBuffer() == 0) return;
        final ByteBuffer region = textureOps.readbackStagingRegion(stagingOffset, size);
        try {
            resourceManager.mirrorShadowRegions(pbo, region, pboOffset + firstByte);
            resourceManager.uploadToBuffer(frameManager.ensureCopyPass(), region, handle, pboOffset + firstByte, false);
        } finally {
            region.clear();
        }
        onBufferContentsWritten(pbo);
        flushAndSubmitMidFrame();
    }

    @Override public int getFramebufferAttachmentParameteri(int target, int attachment, int pname) {
        final ContextState cs = s();
        final int fboId = target == GL30.GL_READ_FRAMEBUFFER ? cs.boundReadFboId : cs.boundFboId;
        if (fboId == 0) {
            final int colorFormat = cachedSwapchainFormatArray != null ? cachedSwapchainFormatArray[0] : 0;
            return defaultFramebufferAttachmentParameteri(attachment, pname, colorFormat, resourceManager.getSwapchainDepthStencilFormat());
        }
        if (fboId == cs.defaultFboId) {
            final FboState fbo = resourceManager.getFbo(fboId);
            return defaultFramebufferAttachmentParameteri(attachment, pname, fbo.colorFormats[0], fbo.depthFormat);
        }
        return fboAttachmentParameteri(resourceManager.getFbo(fboId), attachment, pname);
    }

    static int fboAttachmentParameteri(FboState fbo, int attachment, int pname) {
        if (fbo == null) return 0;
        final int colorIdx = attachment - GL30.GL_COLOR_ATTACHMENT0;
        final boolean isColor = (colorIdx >= 0 && colorIdx < ContextState.MAX_COLOR_ATTACHMENTS);
        final boolean isDepth = (attachment == GL30.GL_DEPTH_ATTACHMENT || attachment == GL30.GL_DEPTH_STENCIL_ATTACHMENT || attachment == GL30.GL_STENCIL_ATTACHMENT || attachment == GL11.GL_DEPTH || attachment == GL11.GL_STENCIL);
        final boolean colorPresent = isColor && fbo.colorGlIds[colorIdx] != 0;
        final boolean depthPresent = isDepth && fbo.depthGlId != 0;

        if (pname == GL30.GL_FRAMEBUFFER_ATTACHMENT_OBJECT_NAME) {
            return colorPresent ? fbo.colorGlIds[colorIdx] : depthPresent ? fbo.depthGlId : 0;
        }
        if (pname == GL30.GL_FRAMEBUFFER_ATTACHMENT_OBJECT_TYPE) {
            return (colorPresent || depthPresent) ? GL11.GL_TEXTURE : GL11.GL_NONE;
        }
        if (pname == GL30.GL_FRAMEBUFFER_ATTACHMENT_TEXTURE_LEVEL) {
            return colorPresent ? fbo.colorLevels[colorIdx] : depthPresent ? fbo.depthLevel : 0;
        }
        if (colorPresent) return colorAttachmentSize(fbo.colorFormats[colorIdx], pname);
        if (depthPresent) return depthAttachmentSize(fbo.depthFormat, pname);
        return 0;
    }

    static int defaultFramebufferAttachmentParameteri(int attachment, int pname, int colorFormat, int depthFormat) {
        final boolean isDepth = attachment == GL11.GL_DEPTH || attachment == GL11.GL_STENCIL || attachment == GL30.GL_DEPTH_ATTACHMENT || attachment == GL30.GL_STENCIL_ATTACHMENT || attachment == GL30.GL_DEPTH_STENCIL_ATTACHMENT;
        if (isDepth) {
            if (depthFormat == 0) {
                return pname == GL30.GL_FRAMEBUFFER_ATTACHMENT_OBJECT_TYPE ? GL11.GL_NONE : 0;
            }
            if (pname == GL30.GL_FRAMEBUFFER_ATTACHMENT_OBJECT_TYPE) return GL30.GL_FRAMEBUFFER_DEFAULT;
            if (pname == GL30.GL_FRAMEBUFFER_ATTACHMENT_OBJECT_NAME) return 0;
            return depthAttachmentSize(depthFormat, pname);
        }
        if (pname == GL30.GL_FRAMEBUFFER_ATTACHMENT_OBJECT_TYPE) return GL30.GL_FRAMEBUFFER_DEFAULT;
        if (pname == GL30.GL_FRAMEBUFFER_ATTACHMENT_OBJECT_NAME) return 0;
        return colorAttachmentSize(colorFormat, pname);
    }

    private static int colorAttachmentSize(int sdlFormat, int pname) {
        return switch (pname) {
            case GL30.GL_FRAMEBUFFER_ATTACHMENT_RED_SIZE -> PixelOps.colorChannelBits(sdlFormat, 0);
            case GL30.GL_FRAMEBUFFER_ATTACHMENT_GREEN_SIZE -> PixelOps.colorChannelBits(sdlFormat, 1);
            case GL30.GL_FRAMEBUFFER_ATTACHMENT_BLUE_SIZE -> PixelOps.colorChannelBits(sdlFormat, 2);
            case GL30.GL_FRAMEBUFFER_ATTACHMENT_ALPHA_SIZE -> PixelOps.colorChannelBits(sdlFormat, 3);
            default -> 0;
        };
    }

    private static int depthAttachmentSize(int sdlFormat, int pname) {
        return switch (pname) {
            case GL30.GL_FRAMEBUFFER_ATTACHMENT_DEPTH_SIZE -> PixelOps.depthBits(sdlFormat);
            case GL30.GL_FRAMEBUFFER_ATTACHMENT_STENCIL_SIZE -> PixelOps.stencilBits(sdlFormat);
            default -> 0;
        };
    }

    @Override public int createShader(int type) { return shaderManager.createShader(type); }
    @Override public void deleteShader(int shader) { shaderManager.deleteShader(shader); }
    @Override public void shaderSource(int shader, CharSequence source) { shaderManager.shaderSource(shader, source); }
    @Override public void compileShader(int shader) { shaderManager.compileShader(shader); }
    @Override public boolean isShader(int obj)  { return shaderManager.getShader(obj) != null; }
    @Override public boolean isProgram(int obj) { return shaderManager.getProgram(obj) != null; }
    @Override public int createProgram() { return shaderManager.createProgram(); }
    @Override public void deleteProgram(int program) {
        debugLabels.onProgramDeleted(program);
        shaderManager.deleteProgram(program, s().boundProgram == program);
    }
    @Override public void attachShader(int program, int shader) { shaderManager.attachShader(program, shader); }
    @Override public void detachShader(int program, int shader) { shaderManager.detachShader(program, shader); }
    @Override public void linkProgram(int program) {
        shaderManager.linkProgram(program);
        final ContextState st = s();
        if (st.boundProgram == program) {
            refreshBoundProgramShaderHandles(program);
        }
    }

    private void refreshBoundProgramShaderHandles(int program) {
        final ContextState cs = s();
        final ShaderManager.ProgramObject prog = shaderManager.getProgram(program);
        if (prog == null) {
            cs.pipeline.invalidateShaderHandles();
            cs.appliedLogicOpKey = 0;
            cs.activeLogicOpVariant = null;
            return;
        }
        shaderManager.ensureSdlShaders(prog);
        cs.pipeline.vertexShader = prog.sdl(ShaderType.VERTEX).sdlShader;
        cs.pipeline.fragmentShader = prog.sdl(ShaderType.FRAGMENT).sdlShader;
        cs.pipeline.programId = program;
        cs.pipeline.maxFragOutputLocation = prog.maxFragOutputLocation;
        cs.pipeline.setVertexInputs(prog.vertexInputMask, prog.vertexInputVecSize, prog.vertexInputBaseType, prog.vertexInputName, prog.vertexInputSetId);
        cs.pipeline.markInputDirty();
        cs.pipeline.markShaderDirty();
        cs.appliedLogicOpKey = 0;
        cs.activeLogicOpVariant = null;
    }
    @Override public void useProgram(int program) {
        final ContextState cs = s();
        final ContextState st = cs;
        final int prevBoundProgram = st.boundProgram;
        if (prevBoundProgram == program) return;
        debugLabels.updateAutoDebugGroup(st, program);

        if (prevBoundProgram != 0) shaderManager.programNoLongerCurrent(prevBoundProgram);
        st.boundProgram = program;
        st.appliedLogicOpKey = 0;
        st.activeLogicOpVariant = null;
        if (program == 0) {
            st.boundProgramObj = null;
            cs.pipeline.vertexShader = 0;
            cs.pipeline.fragmentShader = 0;
            cs.pipeline.programId = 0;
            cs.pipeline.markShaderDirty();
            return;
        }
        final ShaderManager.ProgramObject prog = shaderManager.getProgram(program);
        if (prog == null) {
            st.boundProgramObj = null;
            if (missingProgramWarned.add(program)) {
                LOG.warn("useProgram({}): program object missing from shaderManager (was it deleted?); zeroing pipeline shaders, draws will silently skip", program);
            }
            cs.pipeline.vertexShader = 0;
            cs.pipeline.fragmentShader = 0;
            cs.pipeline.programId = 0;
            cs.pipeline.markShaderDirty();
            return;
        }
        st.boundProgramObj = prog;
        shaderManager.ensureSdlShaders(prog);
        cs.pipeline.vertexShader = prog.sdl(ShaderType.VERTEX).sdlShader;
        cs.pipeline.fragmentShader = prog.sdl(ShaderType.FRAGMENT).sdlShader;
        cs.pipeline.programId = program;
        cs.pipeline.maxFragOutputLocation = prog.maxFragOutputLocation;
        cs.pipeline.setVertexInputs(prog.vertexInputMask, prog.vertexInputVecSize, prog.vertexInputBaseType, prog.vertexInputName, prog.vertexInputSetId);
        cs.pipeline.markShaderDirty();
    }

    @Override public boolean supportsDebugOutput() { return debugLabels.isEnabled(); }

    @Override
    public void debugMessageCallback(GLDebugMessageListener listener, long userParam) {
        SdlDebugMessages.setListener(listener, userParam, debugLabels.isEnabled());
    }

    @Override
    public int getDebugMessageLog(int count, IntBuffer sources, IntBuffer types, IntBuffer ids, IntBuffer severities, IntBuffer lengths, ByteBuffer messageLog) {
        return DebugMessageRelay.drain(count, sources, types, ids, severities, lengths, messageLog);
    }

    @Override
    public void objectLabel(int identifier, int name, CharSequence label) {
        debugLabels.objectLabel(identifier, name, label);
    }

    @Override
    public void pushDebugGroup(int source, int id, CharSequence message) {
        debugLabels.pushDebugGroup(message);
    }

    @Override
    public void popDebugGroup() {
        debugLabels.popDebugGroup();
    }

    @Override
    public void debugMessageInsert(int source, int type, int id, int severity, CharSequence message) {
        debugLabels.debugMessageInsert(message);
    }


    @Override public String getShaderInfoLog(int shader, int maxLength) {
        final ShaderObject<?> obj = shaderManager.getShader(shader);
        return obj != null ? obj.infoLog : "";
    }
    @Override public void getShaderInfoLog(int shader, IntBuffer length, ByteBuffer infoLog) {
        writeUtf8(getShaderInfoLog(shader, 0), length, infoLog);
    }
    @Override public String getProgramInfoLog(int program, int maxLength) { return shaderManager.getProgramInfoLog(program); }
    @Override public void getProgramInfoLog(int program, IntBuffer length, ByteBuffer infoLog) {
        writeUtf8(shaderManager.getProgramInfoLog(program), length, infoLog);
    }

    private static void writeUtf8(String s, IntBuffer length, ByteBuffer out) {
        if (out == null) {
            if (length != null && length.remaining() > 0) length.put(0, 0);
            return;
        }
        final byte[] bytes = (s == null ? "" : s).getBytes(StandardCharsets.UTF_8);
        final int pos = out.position();
        final int max = out.remaining();
        final int n = Math.max(0, Math.min(bytes.length, max - 1));
        for (int i = 0; i < n; i++) out.put(pos + i, bytes[i]);
        if (max > 0) out.put(pos + n, (byte) 0);
        if (length != null && length.remaining() > 0) length.put(0, n);
    }
    private static int glStringLength(String s) {
        return s == null || s.isEmpty() ? 0 : s.getBytes(StandardCharsets.UTF_8).length + 1;
    }
    @Override public int getShaderi(int shader, int pname) {
        final ShaderObject<?> obj = shaderManager.getShader(shader);
        if (obj == null) return 0;
        return switch (pname) {
            case GL20.GL_COMPILE_STATUS  ->  obj.compiled ? 1 : 0;
            case GL20.GL_SHADER_TYPE     ->  obj.type;
            case GL20.GL_INFO_LOG_LENGTH ->  glStringLength(obj.infoLog);
            case GL20.GL_SHADER_SOURCE_LENGTH -> glStringLength(obj.rawSource);
            case GL20.GL_DELETE_STATUS   ->  obj.isDeletePending() ? 1 : 0;
            default -> 0;
        };
    }
    @Override public int getProgrami(int program, int pname) {
        return switch (pname) {
            case GL20.GL_LINK_STATUS, GL20.GL_VALIDATE_STATUS -> {
                final ShaderManager.ProgramObject prog = shaderManager.getProgram(program);
                yield prog != null && prog.linked ? 1 : 0;
            }
            case GL20.GL_INFO_LOG_LENGTH -> glStringLength(shaderManager.getProgramInfoLog(program));
            case GL20.GL_DELETE_STATUS -> {
                final ShaderManager.ProgramObject prog = shaderManager.getProgram(program);
                yield prog != null && prog.deletePending ? 1 : 0;
            }
            case GL20.GL_ATTACHED_SHADERS -> shaderManager.attachedCount(program);
            case GL20.GL_ACTIVE_UNIFORMS -> {
                final var entries = getOrBuildUniformEntries(program);
                yield entries != null ? entries.size() : 0;
            }
            case GL20.GL_ACTIVE_UNIFORM_MAX_LENGTH -> {
                final var entries = getOrBuildUniformEntries(program);
                int max = 0;
                if (entries != null) for (UniformEntry e : entries) max = Math.max(max, e.name().length() + 1);
                yield max;
            }
            case GL20.GL_ACTIVE_ATTRIBUTES -> {
                final ShaderManager.ProgramObject prog = shaderManager.getProgram(program);
                yield prog != null ? prog.getActiveAttribNames().size() : 0;
            }
            case GL20.GL_ACTIVE_ATTRIBUTE_MAX_LENGTH -> {
                final ShaderManager.ProgramObject prog = shaderManager.getProgram(program);
                int max = 0;
                if (prog != null) for (String n : prog.getActiveAttribNames()) max = Math.max(max, n.length() + 1);
                yield max;
            }
            default -> 0;
        };
    }

    private List<UniformEntry> getOrBuildUniformEntries(int program) {
        final ShaderManager.ProgramObject prog = shaderManager.getProgram(program);
        if (prog == null || !prog.linked) return null;
        final List<UniformEntry> cached = prog.uniformEntries;
        if (cached != null) return cached;
        final ArrayList<UniformEntry> result = new ArrayList<>(prog.nameToLocation.size());
        for (Map.Entry<String, Integer> e : prog.nameToLocation.entrySet()) {
            final String name = e.getKey();
            if (name.startsWith(GlslVulkanPreprocess.BUFFER_TEXTURE_COMPONENTS_PREFIX)) continue;
            final int loc = e.getValue();
            int glType;
            int arrayLen = 1;
            boolean array = false;
            if (prog.allBufferTextureNames.contains(name)) {
                glType = GL31.GL_UNSIGNED_INT_SAMPLER_BUFFER;
            } else if (prog.allSamplerNames.contains(name)) {
                glType = GL20.GL_SAMPLER_2D;
            } else {
                UniformMemberInfo umi = prog.anyBlockMemberInfo(loc);
                if (umi == null) umi = prog.locationToMemberInfo.get(loc);
                if (umi != null) {
                    glType = FormatMap.mapMemberInfoToGlType(umi);
                    arrayLen = Math.max(1, umi.arrayLen());
                    array = umi.arrayStride() > 0;
                } else {
                    glType = GL20.GL_FLOAT_VEC4;
                }
                if (prog.boolUniforms.contains(UniformNames.withoutIndices(name))) {
                    glType = FormatMap.remapUnsignedIntToBool(glType);
                }
            }
            result.add(new UniformEntry(array ? name + "[0]" : name, glType, arrayLen));
        }
        result.sort(Comparator.comparing(UniformEntry::name));
        final List<UniformEntry> immutable = Collections.unmodifiableList(result);
        prog.uniformEntries = immutable;
        return immutable;
    }

    @Override public void getAttachedShaders(int program, IntBuffer count, IntBuffer shaders) {
        final int written = shaders != null ? shaderManager.copyAttached(program, shaders) : 0;
        if (count != null && count.remaining() > 0) count.put(count.position(), written);
    }
    private String originalSource(int shader) {
        final ShaderObject<?> obj = shaderManager.getShader(shader);
        return obj != null ? obj.rawSource : "";
    }
    @Override public String getShaderSource(int shader, int maxLength) {
        final String src = originalSource(shader);
        return maxLength > 0 && src.length() > maxLength ? src.substring(0, maxLength) : src;
    }
    @Override public void getProgramiv(int program, int pname, IntBuffer params) {
        if (params.remaining() > 0) params.put(0, getProgrami(program, pname));
    }
    @Override public String getActiveUniform(int program, int index, int maxLength, IntBuffer sizeType) {
        final List<UniformEntry> entries = getOrBuildUniformEntries(program);
        if (entries == null || index < 0 || index >= entries.size()) {
            if (sizeType != null && sizeType.remaining() >= 2) { sizeType.put(0, 1); sizeType.put(1, GL20.GL_FLOAT_VEC4); }
            return "";
        }
        final UniformEntry e = entries.get(index);
        if (sizeType != null && sizeType.remaining() >= 2) {
            sizeType.put(0, e.arrayLen());
            sizeType.put(1, e.glType());
        }
        return maxLength > 0 && e.name().length() > maxLength ? e.name().substring(0, maxLength) : e.name();
    }
    @Override public void getActiveUniform(int program, int index, IntBuffer length, IntBuffer size, IntBuffer type, ByteBuffer name) {
        final List<UniformEntry> entries = getOrBuildUniformEntries(program);
        final UniformEntry e = (entries != null && index >= 0 && index < entries.size()) ? entries.get(index) : null;
        if (size != null && size.remaining() > 0) size.put(0, e != null ? e.arrayLen() : 1);
        if (type != null && type.remaining() > 0) type.put(0, e != null ? e.glType() : GL20.GL_FLOAT_VEC4);
        writeUtf8(e != null ? e.name() : "", length, name);
    }
    @Override public void bindAttribLocation(int program, int index, CharSequence name) {
        final ShaderManager.ProgramObject prog = shaderManager.getProgram(program);
        if (prog != null) {
            prog.attribLocationBindings.put(name.toString(), index);
        }
    }
    @Override public int getAttribLocation(int program, CharSequence name) {
        final ShaderManager.ProgramObject prog = shaderManager.getProgram(program);
        if (prog == null) return -1;
        if (prog.linked) return prog.resolvedAttribLocations.getInt(name.toString());
        return prog.attribLocationBindings.getInt(name.toString());
    }
    @Override public int getAttribLocation(int program, ByteBuffer name) {
        return getAttribLocation(program, MemoryUtil.memASCII(name));
    }
    @Override public int getUniformLocation(int program, CharSequence name) {
        return applicationUniformLocation(program, name.toString());
    }
    @Override public int getUniformLocation(int program, ByteBuffer name) {
        return applicationUniformLocation(program, MemoryUtil.memASCII(name));
    }
    private int applicationUniformLocation(int program, String name) {
        return name.startsWith(GlslVulkanPreprocess.BUFFER_TEXTURE_COMPONENTS_PREFIX) ? -1 : shaderManager.getUniformLocation(program, name);
    }
    @Override public void getUniformfv(int program, int location, FloatBuffer params) {
        final Readback rb = readback(program, location);
        if (rb == null) return;
        final int pos = params.position();
        final int count = Math.min(rb.count(), params.remaining());
        for (int i = 0; i < count; i++) {
            final float raw = rb.raw(i);
            final int bits = Float.floatToRawIntBits(raw);
            params.put(pos + i, switch (rb.type()) {
                case FLOAT -> raw;
                case INT -> (float) bits;
                case UINT -> (float) (bits & 0xFFFFFFFFL);
                case BOOL -> bits != 0 ? 1f : 0f;
                case OPAQUE -> rb.opaqueValue();
            });
        }
    }
    @Override public void getUniformiv(int program, int location, IntBuffer params) {
        final Readback rb = readback(program, location);
        if (rb == null) return;
        final int pos = params.position();
        final int count = Math.min(rb.count(), params.remaining());
        for (int i = 0; i < count; i++) {
            final float raw = rb.raw(i);
            final int bits = Float.floatToRawIntBits(raw);
            params.put(pos + i, switch (rb.type()) {
                case FLOAT -> roundHalfAwayFromZero(raw);
                case BOOL -> bits != 0 ? 1 : 0;
                case INT, UINT -> bits;
                case OPAQUE -> rb.opaqueValue();
            });
        }
    }
    private enum ReadType { FLOAT, INT, UINT, BOOL, OPAQUE }
    private record Readback(float[] storage, int start, int count, ReadType type, int opaqueValue) {
        float raw(int i) {
            return storage != null && start + i < storage.length ? storage[start + i] : 0f;
        }
    }
    private Readback readback(int program, int location) {
        final ShaderManager.ProgramObject prog = shaderManager.getProgram(program);
        if (prog == null || !prog.linked || location < 0 || location >= prog.uniformSlotCount) return null;
        final int kind = prog.locationKind[location];
        if (kind != ShaderManager.ProgramObject.LOCATION_KIND_PLAIN) {
            return new Readback(null, 0, 1, ReadType.OPAQUE, opaqueUnit(prog, location, kind));
        }
        final UniformMemberInfo info = prog.memberInfo(location);
        if (info == null) return null;
        final int perElement = info.vectorSize() * info.columns();
        final int index = prog.arrayIndexBySlot[location];
        final int base = location - index;
        final float[] storage = s().uniformStaging(prog).uniformDataBySlot[base];
        return new Readback(storage, index * perElement, perElement, readType(prog, base, info), 0);
    }
    private static ReadType readType(ShaderManager.ProgramObject prog, int base, UniformMemberInfo info) {
        if (info.baseType() == Spvc.SPVC_BASETYPE_FP32) return ReadType.FLOAT;
        if (info.baseType() != Spvc.SPVC_BASETYPE_UINT32) return ReadType.INT;
        final String name = prog.locationName[base];
        return name != null && prog.boolUniforms.contains(UniformNames.withoutIndices(name)) ? ReadType.BOOL : ReadType.UINT;
    }
    private static int roundHalfAwayFromZero(float f) {
        final double r = Math.floor(Math.abs((double) f) + 0.5);
        return (int) (f < 0 ? -r : r);
    }
    private static int opaqueUnit(ShaderManager.ProgramObject prog, int location, int kind) {
        final String name = prog.locationName[location];
        if (name == null) return 0;
        final int unit = switch (kind) {
            case ShaderManager.ProgramObject.LOCATION_KIND_SAMPLER -> prog.samplerTextureUnits.getInt(name);
            case ShaderManager.ProgramObject.LOCATION_KIND_BUFFER_TEXTURE -> prog.locationSamplerUnit[location];
            default -> prog.imageTextureUnits.getInt(name);
        };
        return Math.max(unit, 0);
    }
    @Override public void getShaderSource(int shader, IntBuffer length, ByteBuffer source) {
        writeUtf8(originalSource(shader), length, source);
    }

    @Override public void uniform1i(int location, int v0) {
        if (location < 0) return;
        final ContextState st = s();
        final ShaderManager.ProgramObject prog = st.boundProgramObj;
        if (prog != null) {
            final boolean inBounds = location < prog.locationKind.length;
            final byte kind = inBounds ? prog.locationKind[location] : ShaderManager.ProgramObject.LOCATION_KIND_PLAIN;
            if (kind == ShaderManager.ProgramObject.LOCATION_KIND_SAMPLER) {
                if (prog.locationSamplerUnit[location] != v0) {
                    prog.locationSamplerUnit[location] = v0;
                    prog.samplerTextureUnits.put(prog.locationName[location], v0);
                    prog.samplerUnitsDirty = true;
                    st.samplerBindGen++;
                }
                return;
            }
            if (kind == ShaderManager.ProgramObject.LOCATION_KIND_IMAGE) {
                if (prog.imageTextureUnits.put(prog.locationName[location], v0) != v0) {
                    prog.samplerUnitsDirty = true;
                    st.samplerBindGen++;
                }
                return;
            }
            if (kind == ShaderManager.ProgramObject.LOCATION_KIND_BUFFER_TEXTURE) {
                if (prog.locationSamplerUnit[location] != v0) {
                    prog.locationSamplerUnit[location] = v0;
                    prog.setBufferTextureUnit(prog.locationName[location], v0);
                    st.ssboBindGen++;
                }
                return;
            }
            if (debugLabels.isEnabled() && !inBounds && !prog.allSamplerNames.isEmpty() && v0 >= 0 && v0 <= 31) {
                LOG.warn("uniform1i: loc={} val={} prog={} -- location NOT in locationToName (samplers={})", location, v0, st.boundProgram, prog.allSamplerNames);
            }
        } else if (debugLabels.isEnabled() && v0 >= 0 && v0 <= 16) {
            LOG.warn("uniform1i: loc={} val={} -- NO program bound", location, v0);
        }
        final float[] a = pipelineApplier.reuseOrAlloc(st, location, 1);
        if (a == null) return;
        a[0] = Float.intBitsToFloat(v0);
        pipelineApplier.putUniform(st, location, a);
    }
    @Override public void uniform1f(int location, float v0) {
        if (location < 0) return;
        final ContextState st = s();
        final float[] a = pipelineApplier.reuseOrAlloc(st, location, 1);
        if (a == null) return;
        a[0] = v0;
        pipelineApplier.putUniform(st, location, a);
    }
    @Override public void uniform2f(int location, float v0, float v1) {
        if (location < 0) return;
        final ContextState st = s();
        final float[] a = pipelineApplier.reuseOrAlloc(st, location, 2);
        if (a == null) return;
        a[0] = v0; a[1] = v1;
        pipelineApplier.putUniform(st, location, a);
    }
    @Override public void uniform2i(int location, int v0, int v1) {
        if (location < 0) return;
        final ContextState st = s();
        final float[] a = pipelineApplier.reuseOrAlloc(st, location, 2);
        if (a == null) return;
        a[0] = Float.intBitsToFloat(v0); a[1] = Float.intBitsToFloat(v1);
        pipelineApplier.putUniform(st, location, a);
    }
    @Override public void uniform3f(int location, float v0, float v1, float v2) {
        if (location < 0) return;
        final ContextState st = s();
        final float[] a = pipelineApplier.reuseOrAlloc(st, location, 3);
        if (a == null) return;
        a[0] = v0; a[1] = v1; a[2] = v2;
        pipelineApplier.putUniform(st, location, a);
    }
    @Override public void uniform3i(int location, int v0, int v1, int v2) {
        if (location < 0) return;
        final ContextState st = s();
        final float[] a = pipelineApplier.reuseOrAlloc(st, location, 3);
        if (a == null) return;
        a[0] = Float.intBitsToFloat(v0); a[1] = Float.intBitsToFloat(v1); a[2] = Float.intBitsToFloat(v2);
        pipelineApplier.putUniform(st, location, a);
    }
    @Override public void uniform4f(int location, float v0, float v1, float v2, float v3) {
        if (location < 0) return;
        final ContextState st = s();
        final float[] a = pipelineApplier.reuseOrAlloc(st, location, 4);
        if (a == null) return;
        a[0] = v0; a[1] = v1; a[2] = v2; a[3] = v3;
        pipelineApplier.putUniform(st, location, a);
    }
    @Override public void uniform4i(int location, int v0, int v1, int v2, int v3) {
        if (location < 0) return;
        final ContextState st = s();
        final float[] a = pipelineApplier.reuseOrAlloc(st, location, 4);
        if (a == null) return;
        a[0] = Float.intBitsToFloat(v0); a[1] = Float.intBitsToFloat(v1);
        a[2] = Float.intBitsToFloat(v2); a[3] = Float.intBitsToFloat(v3);
        pipelineApplier.putUniform(st, location, a);
    }

    @Override public void uniform1fv(int location, FloatBuffer value) {
        pipelineApplier.putUniformFv(s(), location, value);
    }
    @Override public void uniform2(int location, FloatBuffer value) {
        pipelineApplier.putUniformFv(s(), location, value);
    }
    @Override public void uniform1iv(int location, IntBuffer value) { storeIntUniform(location, value); }
    @Override public void uniform2iv(int location, IntBuffer value) { storeIntUniform(location, value); }
    @Override public void uniform3iv(int location, IntBuffer value) { storeIntUniform(location, value); }
    @Override public void uniform4iv(int location, IntBuffer value) { storeIntUniform(location, value); }
    private void storeIntUniform(int location, IntBuffer value) {
        if (location < 0) return;
        final ContextState st = s();
        final int n = value.remaining();
        final int pos = value.position();
        final float[] v = pipelineApplier.reuseOrAlloc(st, location, n);
        if (v == null) return;
        for (int i = 0; i < n; i++) v[i] = Float.intBitsToFloat(value.get(pos + i));
        pipelineApplier.putUniform(st, location, v);
    }
    @Override public void uniform3(int location, FloatBuffer value) {
        pipelineApplier.putUniformFv(s(), location, value);
    }
    @Override public void uniform4(int location, FloatBuffer value) {
        pipelineApplier.putUniformFv(s(), location, value);
    }
    @Override public void uniform3fv(int location, float[] values) { storeFloatUniform(location, values); }
    @Override public void uniform4fv(int location, float[] values) { storeFloatUniform(location, values); }
    private void storeFloatUniform(int location, float[] values) {
        if (location < 0) return;
        final ContextState st = s();
        final float[] a = pipelineApplier.reuseOrAlloc(st, location, values.length);
        if (a == null) return;
        System.arraycopy(values, 0, a, 0, values.length);
        pipelineApplier.putUniform(st, location, a);
    }
    @Override public void uniformMatrix2(int location, boolean transpose, FloatBuffer value) {
        pipelineApplier.storeMatrix(s(), location, transpose, value, 2);
    }
    @Override public void uniformMatrix3(int location, boolean transpose, FloatBuffer value) {
        pipelineApplier.storeMatrix(s(), location, transpose, value, 3);
    }
    @Override public void uniformMatrix4(int location, boolean transpose, FloatBuffer value) {
        pipelineApplier.storeMatrix(s(), location, transpose, value, 4);
    }

    @Override public void vertexAttrib2f(int index, float v0, float v1) {
        if (index >= ContextState.MAX_VERTEX_ATTRIBS) return;
        final ContextState st = s();
        final float[] a = st.attribDefaults;
        final int base = index * 4;
        if (a[base] != v0 || a[base+1] != v1 || a[base+2] != 0f || a[base+3] != 1f) {
            a[base] = v0; a[base+1] = v1; a[base+2] = 0f; a[base+3] = 1f;
            st.attribDefaultsDirtyMask |= (1 << index);
        }
    }
    @Override public void vertexAttrib3f(int index, float v0, float v1, float v2) {
        if (index >= ContextState.MAX_VERTEX_ATTRIBS) return;
        final ContextState st = s();
        final float[] a = st.attribDefaults;
        final int base = index * 4;
        if (a[base] != v0 || a[base+1] != v1 || a[base+2] != v2 || a[base+3] != 1f) {
            a[base] = v0; a[base+1] = v1; a[base+2] = v2; a[base+3] = 1f;
            st.attribDefaultsDirtyMask |= (1 << index);
        }
    }
    @Override public void vertexAttribI4i(int index, int v0, int v1, int v2, int v3) {
        setAttribDefaultBits(index, v0, v1, v2, v3);
    }
    @Override public void vertexAttribI4ui(int index, int v0, int v1, int v2, int v3) {
        setAttribDefaultBits(index, v0, v1, v2, v3);
    }

    private void setAttribDefaultBits(int index, int v0, int v1, int v2, int v3) {
        if (index < 0 || index >= ContextState.MAX_VERTEX_ATTRIBS) return;
        final ContextState st = s();
        final float[] a = st.attribDefaults;
        final int base = index * 4;
        if (Float.floatToRawIntBits(a[base]) != v0 || Float.floatToRawIntBits(a[base + 1]) != v1
            || Float.floatToRawIntBits(a[base + 2]) != v2 || Float.floatToRawIntBits(a[base + 3]) != v3) {
            a[base] = Float.intBitsToFloat(v0);
            a[base + 1] = Float.intBitsToFloat(v1);
            a[base + 2] = Float.intBitsToFloat(v2);
            a[base + 3] = Float.intBitsToFloat(v3);
            st.attribDefaultsDirtyMask |= (1 << index);
        }
    }
    @Override public void vertexAttrib4f(int index, float v0, float v1, float v2, float v3) {
        setAttribDefaultBits(index, Float.floatToRawIntBits(v0), Float.floatToRawIntBits(v1), Float.floatToRawIntBits(v2), Float.floatToRawIntBits(v3));
    }

    @Override public int genBuffers() { return resourceManager.genBuffer(); }
    @Override public void deleteBuffers(int buffer) { deleteBuffer(buffer); }
    @Override public void deleteBuffers(IntBuffer buffers) {
        for (int i = 0; i < buffers.remaining(); i++) {
            deleteBuffer(buffers.get(buffers.position() + i));
        }
    }

    private void deleteBuffer(int buffer) {
        if (buffer != 0) {
            freePlainMappingFor(buffer, false);
            unbindDeletedBuffer(s(), buffer);
        }
        readbackShadows.release(buffer);
        resourceManager.deleteBufferName(buffer);
    }

    private static void unbindDeletedBuffer(ContextState st, int buffer) {
        final ContextState.VAOState vao = st.currentVao;
        boolean vaoChanged = false;
        for (int i = 0; i < ContextState.MAX_VERTEX_ATTRIBS; i++) {
            if (vao.bindingBuffer[i] == buffer) {
                vao.bindingBuffer[i] = 0;
                vaoChanged = true;
            }
            if (vao.attribVBO[i] == buffer) vao.attribVBO[i] = 0;
        }
        if (vao.elementBuffer == buffer) {
            vao.elementBuffer = 0;
            vaoChanged = true;
        }
        if (vaoChanged) st.bumpAttribStateGen();
        if (st.boundArrayBuffer == buffer) st.boundArrayBuffer = 0;
        if (st.boundIndirectBuffer == buffer) st.boundIndirectBuffer = 0;
        if (st.boundDispatchIndirectBuffer == buffer) st.boundDispatchIndirectBuffer = 0;
        if (st.boundParameterBuffer == buffer) st.boundParameterBuffer = 0;
        if (st.boundCopyReadBuffer == buffer) st.boundCopyReadBuffer = 0;
        if (st.boundCopyWriteBuffer == buffer) st.boundCopyWriteBuffer = 0;
        if (st.boundUniformBuffer == buffer) st.boundUniformBuffer = 0;
        if (st.boundSSBO == buffer) st.boundSSBO = 0;
        if (st.boundTextureBuffer == buffer) st.boundTextureBuffer = 0;
        if (st.boundPixelPackBuffer == buffer) st.boundPixelPackBuffer = 0;
        if (st.boundPixelUnpackBuffer == buffer) st.boundPixelUnpackBuffer = 0;
        boolean uboChanged = false;
        boolean ssboChanged = false;
        for (int i = 0; i < ContextState.MAX_INDEXED_BUFFERS; i++) {
            if (st.boundUboByIndex[i] == buffer) {
                st.boundUboByIndex[i] = 0;
                st.uboRangeOffset[i] = 0;
                st.uboRangeSize[i] = 0;
                uboChanged = true;
            }
            if (st.boundSsboByIndex[i] == buffer) {
                st.boundSsboByIndex[i] = 0;
                ssboChanged = true;
            }
        }
        if (uboChanged) st.uboRangeGen++;
        if (ssboChanged) st.ssboBindGen++;
    }

    @Override public void bindBuffer(int target, int buffer) {
        final ContextState st = s();
        switch (target) {
            case GL15.GL_ARRAY_BUFFER -> st.boundArrayBuffer = buffer;
            case GL15.GL_ELEMENT_ARRAY_BUFFER -> {
                if (st.currentVao.elementBuffer != buffer) {
                    st.currentVao.elementBuffer = buffer;
                    st.bumpAttribStateGen();
                }
            }
            case GL31.GL_UNIFORM_BUFFER -> st.boundUniformBuffer = buffer;
            case GL30.GL_PIXEL_UNPACK_BUFFER -> st.boundPixelUnpackBuffer = buffer;
            case GL30.GL_PIXEL_PACK_BUFFER -> st.boundPixelPackBuffer = buffer;
            case GL40.GL_DRAW_INDIRECT_BUFFER -> st.boundIndirectBuffer = buffer;
            case GL43.GL_DISPATCH_INDIRECT_BUFFER -> st.boundDispatchIndirectBuffer = buffer;
            case GL46.GL_PARAMETER_BUFFER -> st.boundParameterBuffer = buffer;
            case GL31.GL_COPY_READ_BUFFER -> st.boundCopyReadBuffer = buffer;
            case GL31.GL_COPY_WRITE_BUFFER -> st.boundCopyWriteBuffer = buffer;
            case GL43.GL_SHADER_STORAGE_BUFFER -> {
                st.boundSSBO = buffer;
                onBufferContentsWritten(buffer);
            }
            case GL31.GL_TEXTURE_BUFFER -> st.boundTextureBuffer = buffer;
        }
    }
    @Override public void bindBufferBase(int target, int index, int buffer) {
        final ContextState cs = s();
        if (index >= 0 && index < ContextState.MAX_INDEXED_BUFFERS) {
            switch (target) {
                case GL31.GL_UNIFORM_BUFFER -> {
                    final ContextState st = cs;
                    st.boundUboByIndex[index] = buffer;
                    st.uboRangeOffset[index] = 0;
                    st.uboRangeSize[index] = 0;
                    st.uboRangeGen++;
                }
                case GL43.GL_SHADER_STORAGE_BUFFER -> {
                    cs.boundSsboByIndex[index] = buffer;
                    cs.ssboBindGen++;
                }
            }
        }
        bindBuffer(target, buffer);
    }

    @Override public void bindBufferRange(int target, int index, int buffer, long offset, long size) {
        final ContextState cs = s();
        if (index >= 0 && index < ContextState.MAX_INDEXED_BUFFERS) {
            switch (target) {
                case GL31.GL_UNIFORM_BUFFER -> {
                    final ContextState st = cs;
                    st.boundUboByIndex[index] = buffer;
                    st.uboRangeOffset[index] = (int) offset;
                    st.uboRangeSize[index] = (int) size;
                    st.uboRangeGen++;
                }
                case GL43.GL_SHADER_STORAGE_BUFFER -> {
                    cs.boundSsboByIndex[index] = buffer;
                    cs.ssboBindGen++;
                }
            }
        }
        bindBuffer(target, buffer);
    }

    @Override public int getUniformBlockIndex(int program, CharSequence name) {
        final ShaderManager.ProgramObject prog = shaderManager.getProgram(program);
        if (prog == null) return -1;
        return (prog.vertex.uboSize > 0 || prog.fragment.uboSize > 0 || prog.compute.uboSize > 0) ? 0 : -1;
    }

    @Override public void uniformBlockBinding(int program, int blockIndex, int binding) {
        final ShaderManager.ProgramObject prog = shaderManager.getProgram(program);
        if (prog != null) prog.externalUboBinding = binding;
    }

    @Override public int getIndexedBufferBinding(int target, int index) {
        final ContextState cs = s();
        if (index < 0 || index >= ContextState.MAX_INDEXED_BUFFERS) return 0;
        return switch (target) {
            case GL31.GL_UNIFORM_BUFFER -> cs.boundUboByIndex[index];
            case GL43.GL_SHADER_STORAGE_BUFFER -> cs.boundSsboByIndex[index];
            default -> 0;
        };
    }

    @Override public int getShaderStorageBindingLimit() {
        return ContextState.MAX_INDEXED_BUFFERS;
    }

    @Override public int getIntegerIndexed(int pname, int index) {
        return (int) integerIndexedValue(pname, index, false);
    }

    @Override public float getFloatIndexed(int pname, int index) {
        return integerIndexedValue(pname, index, true);
    }

    @Override public double getDoubleIndexed(int pname, int index) {
        return integerIndexedValue(pname, index, true);
    }

    @Override public long getInteger64Indexed(int pname, int index) {
        return integerIndexedValue(pname, index, true);
    }

    private long integerIndexedValue(int pname, int index, boolean strict) {
        final ContextState cs = s();
        if (index < 0 || index >= ContextState.MAX_IMAGE_UNITS) return strict ? noIndexedValue(pname) : unknownGetInteger(pname);
        return switch (pname) {
            case GL42.GL_IMAGE_BINDING_NAME -> cs.boundStorageTextureByUnit[index];
            case GL42.GL_IMAGE_BINDING_LEVEL -> cs.boundStorageTextureLevel[index];
            case GL42.GL_IMAGE_BINDING_LAYERED -> cs.boundStorageTextureLayered[index] ? GL11.GL_TRUE : GL11.GL_FALSE;
            case GL42.GL_IMAGE_BINDING_LAYER -> cs.boundStorageTextureLayer[index];
            case GL42.GL_IMAGE_BINDING_ACCESS -> cs.boundStorageTextureAccess[index];
            case GL42.GL_IMAGE_BINDING_FORMAT -> cs.boundStorageTextureFormat[index];
            default -> strict ? noIndexedValue(pname) : unknownGetInteger(pname);
        };
    }

    private static long noIndexedValue(int pname) {
        throw new UnsupportedOperationException("SDL GPU has no indexed value for pname 0x" + Integer.toHexString(pname));
    }

    @Override public void bufferData(int target, long size, int usage) {
        final ContextState cs = s();
        final int glId = cs.getBoundBuffer(target);
        if (glId == 0) return;
        if (refuseImmutable(glId, "glBufferData on immutable storage")) return;
        respecifyStore(cs, target, glId, size, usage);
    }

    private int attachedUsage(int glId) {
        if (!resourceManager.isTextureBufferStore(glId)) return 0;
        s().ssboBindGen++;
        final int usage = resourceManager.getBufferUsage(glId);
        return usage != 0 ? usage : FormatMap.mapBufferUsage(GL31.GL_TEXTURE_BUFFER);
    }

    private void refuseUniformStoreWhileAttached(int target, int glId) {
        if (target != GL31.GL_UNIFORM_BUFFER || !resourceManager.isTextureBufferStore(glId)) return;
        throw new UnsupportedOperationException("glBufferData(GL_UNIFORM_BUFFER): buffer " + glId + " is attached to a buffer texture, and SDL GPU keeps uniform buffer contents on the CPU where texelFetch cannot read them; allocate it through GL_TEXTURE_BUFFER");
    }

    private void respecifyStore(ContextState cs, int target, int glId, long size, int usage) {
        refuseUniformStoreWhileAttached(target, glId);
        freePlainMappingFor(glId, true);
        if (target == GL31.GL_UNIFORM_BUFFER) {
            resourceManager.recordBufferGlParams(glId, usage, BufferParams.MUTABLE_STORE);
            if (resourceManager.getBufferSize(glId) == size) return;
            if (size > 0) {
                resourceManager.recordBufferSizeOnly(glId, size);
                final ByteBuffer shadow = resourceManager.getOrAllocUboShadow(glId, (int) size);
                shadow.position(0).limit((int) size);
                MemoryUtil.memSet(shadow, 0);
                cs.uboRangeGen++;
            }
            return;
        }
        final int sdlUsage = attachedUsage(glId) | FormatMap.mapBufferUsage(target);
        readbackShadows.release(glId);
        final boolean shadowed = wantsEboShadow(target, glId, size);
        resourceManager.deleteBuffer(glId);
        resourceManager.createBuffer(glId, sdlUsage, size);
        resourceManager.recordBufferGlParams(glId, usage, BufferParams.MUTABLE_STORE);
        rebindReplacedStore(cs, glId);
        if (shadowed) allocZeroedEboShadow(glId, size);
    }

    private boolean wantsEboShadow(int target, int glId, long size) {
        if (size <= 0 || size > Integer.MAX_VALUE) return false;
        return resourceManager.hasEboShadow(glId) || target == GL15.GL_ELEMENT_ARRAY_BUFFER && GLStateManager.ctx().restartEnabled();
    }

    private void allocZeroedEboShadow(int glId, long size) {
        MemoryUtil.memSet(resourceManager.getOrAllocEboShadow(glId, (int) size), 0);
    }

    // An index shadow covers the whole store, so a partial write never creates one.
    private void shadowStoreWrite(int target, int glId, ByteBuffer data, long offset) {
        if (resourceManager.mirrorShadowRegions(glId, data, offset)) return;
        if (offset == 0 && data.remaining() == resourceManager.getBufferSize(glId) && resourceManager.getPersistentMapping(glId) == null && wantsEboShadow(target, glId, data.remaining())) {
            resourceManager.mirrorEboShadowFull(glId, data);
        }
    }

    private static void rebindReplacedStore(ContextState cs, int glId) {
        for (int i = 0; i < ContextState.MAX_VERTEX_ATTRIBS; i++) {
            if (cs.currentVao.bindingBuffer[i] == glId) {
                cs.bumpAttribStateGen();
                break;
            }
        }
        if (isBoundAsSsbo(cs, glId)) cs.ssboBindGen++;
    }

    private void freePlainMappingFor(int glId, boolean warn) {
        final ByteBuffer staging = resourceManager.takePlainStaging(glId);
        if (staging == null) return;
        MemoryUtil.memFree(staging);
        if (warn) warnInvalidBufferOp("glBufferData on mapped buffer", glId);
    }

    private boolean refuseImmutable(int glId, String op) {
        if (resourceManager.getBufferStorageFlags(glId) == BufferParams.MUTABLE_STORE) return false;
        warnInvalidBufferOp(op, glId);
        return true;
    }

    @Override public boolean isBufferImmutable(int glId) {
        return resourceManager.getBufferStorageFlags(glId) != BufferParams.MUTABLE_STORE;
    }

    private void warnInvalidBufferOp(String op, int glId) {
        synchronized (warnedBufferOps) {
            if (warnedBufferOps.add(((long) op.hashCode() << 32) | (glId & 0xFFFFFFFFL))) {
                LOG.warn("{} (buffer {})", op, glId, new Throwable());
            }
        }
    }

    @Override public void bufferData(int target, ByteBuffer data, int usage) {
        final ContextState cs = s();
        final int glId = cs.getBoundBuffer(target);
        if (glId == 0 || data == null) return;
        if (refuseImmutable(glId, "glBufferData on immutable storage")) return;
        respecifyStore(cs, target, glId, data, usage);
    }

    private void respecifyStore(ContextState cs, int target, int glId, ByteBuffer data, int usage) {
        refuseUniformStoreWhileAttached(target, glId);
        final long dataSize = data.remaining();
        freePlainMappingFor(glId, true);
        if (target == GL31.GL_UNIFORM_BUFFER) {
            resourceManager.recordBufferGlParams(glId, usage, BufferParams.MUTABLE_STORE);
            if (dataSize > 0) {
                resourceManager.recordBufferSizeOnly(glId, dataSize);
                final ByteBuffer shadow = resourceManager.getOrAllocUboShadow(glId, (int) dataSize);
                final ByteBuffer src = data.duplicate();
                shadow.position(0).limit((int) dataSize);
                shadow.put(src);
                shadow.position(0).limit((int) dataSize);
                cs.uboRangeGen++;
            }
            return;
        }
        final int sdlUsage = attachedUsage(glId) | FormatMap.mapBufferUsage(target);
        readbackShadows.release(glId);
        final ByteBuffer previous = target == GL30.GL_PIXEL_UNPACK_BUFFER ? resourceManager.takePboStagingBytes(glId) : null;
        final boolean shadowed = wantsEboShadow(target, glId, dataSize);
        resourceManager.deleteBuffer(glId);
        final long handle = resourceManager.createBuffer(glId, sdlUsage, dataSize);
        resourceManager.recordBufferGlParams(glId, usage, BufferParams.MUTABLE_STORE);
        rebindReplacedStore(cs, glId);
        if (shadowed) resourceManager.mirrorEboShadowFull(glId, data);
        if (target == GL15.GL_ARRAY_BUFFER && dataSize > 0 && resourceManager.hasArrayShadow(glId)) {
            resourceManager.mirrorArrayShadowFull(glId, data);
        }
        if (handle != 0) {
            final int dataPos = data.position();
            writeStore(cs, data, handle, 0, false);
            onBufferContentsWritten(glId);
            if (target == GL30.GL_PIXEL_UNPACK_BUFFER) stagePixelUnpackCopy(glId, 0, data, dataPos, (int) dataSize, previous);
        } else if (previous != null) {
            MemoryUtil.memFree(previous);
        }
    }


    @Override public void bufferData(int target, FloatBuffer data, int usage) {
        if (data != null) bufferData(target, MemoryUtil.memByteBuffer(data), usage);
    }

    @Override public void bufferData(int target, ShortBuffer data, int usage) {
        if (data != null) bufferData(target, MemoryUtil.memByteBuffer(data), usage);
    }

    @Override public void bufferData(int target, IntBuffer data, int usage) {
        if (data != null) bufferData(target, MemoryUtil.memByteBuffer(data), usage);
    }

    @Override public void bufferData(int target, DoubleBuffer data, int usage) {
        if (data != null) bufferData(target, MemoryUtil.memByteBuffer(data), usage);
    }

    private static final int STACK_PRIM_BYTES_MAX = 64 * 1024;

    @Override public void bufferData(int target, int[] data, int usage) {
        final int bytes = data.length * 4;
        if (bytes <= STACK_PRIM_BYTES_MAX) {
            try (var stack = MemoryStack.stackPush()) {
                final ByteBuffer buf = stack.malloc(bytes);
                buf.asIntBuffer().put(data);
                buf.position(0).limit(bytes);
                bufferData(target, buf, usage);
            }
            return;
        }
        final ByteBuffer buf = MemoryUtil.memAlloc(bytes);
        buf.asIntBuffer().put(data);
        bufferData(target, buf, usage);
        MemoryUtil.memFree(buf);
    }

    @Override public void bufferData(int target, float[] data, int usage) {
        final int bytes = data.length * 4;
        if (bytes <= STACK_PRIM_BYTES_MAX) {
            try (var stack = MemoryStack.stackPush()) {
                final ByteBuffer buf = stack.malloc(bytes);
                buf.asFloatBuffer().put(data);
                buf.position(0).limit(bytes);
                bufferData(target, buf, usage);
            }
            return;
        }
        final ByteBuffer buf = MemoryUtil.memAlloc(bytes);
        buf.asFloatBuffer().put(data);
        bufferData(target, buf, usage);
        MemoryUtil.memFree(buf);
    }

    @Override public void bufferSubData(int target, long offset, ByteBuffer data) {
        final ContextState cs = s();
        final int glId = cs.getBoundBuffer(target);
        if (glId == 0 || data == null) return;
        writeSubData(cs, target, glId, offset, data);
    }

    private void writeSubData(ContextState cs, int target, int glId, long offset, ByteBuffer data) {
        if (target == GL31.GL_UNIFORM_BUFFER) {
            final ByteBuffer shadow = resourceManager.getUboShadow(glId);
            if (shadow != null) {
                if (offset < 0 || offset + data.remaining() > resourceManager.getBufferSize(glId)) {
                    warnInvalidBufferOp("glBufferSubData out of range on uniform buffer", glId);
                    return;
                }
                shadow.position(0);
                ByteRegionCopy.copyByteRegion(data, data.position(), shadow, (int) offset, data.remaining());
                cs.uboRangeGen++;
                return;
            }
        }
        shadowStoreWrite(target, glId, data, offset);
        final long handle = resourceManager.getBufferHandle(glId);
        if (handle != 0) {
            drainMappedWrites(cs, glId);
            if (target == GL43.GL_SHADER_STORAGE_BUFFER) {
                if (frameManager.getCommandBuffer() != 0) {
                    resourceManager.uploadToBuffer(frameManager.ensureCopyPass(), data, handle, offset, true);
                    cs.frameUses.add(handle);
                } else {
                    FrameManager.warnDroppedOutsideFrame(droppedSsboWriteWarned, "bufferSubData(GL_SHADER_STORAGE_BUFFER)");
                    droppedSsboWriteWarned = true;
                }
                onBufferContentsWritten(glId);
                return;
            }
            final ResourceManager.PboStaging previous = target == GL30.GL_PIXEL_UNPACK_BUFFER ? resourceManager.takePboStaging(glId) : null;
            final int dataPos = data.position();
            final int dataLen = data.remaining();
            writeStore(cs, data, handle, offset, false);
            onBufferContentsWritten(glId);
            if (target == GL30.GL_PIXEL_UNPACK_BUFFER) stagePixelUnpackWrite(glId, offset, data, dataPos, dataLen, previous);
        }
    }

    @Override public void bufferSubData(int target, long offset, ShortBuffer data) {
        if (data != null) bufferSubData(target, offset, MemoryUtil.memByteBuffer(data));
    }

    @Override public void bufferSubData(int target, long offset, IntBuffer data) {
        if (data != null) bufferSubData(target, offset, MemoryUtil.memByteBuffer(data));
    }

    @Override public void bufferSubData(int target, long offset, FloatBuffer data) {
        if (data != null) bufferSubData(target, offset, MemoryUtil.memByteBuffer(data));
    }

    @Override public void bufferSubData(int target, long offset, DoubleBuffer data) {
        if (data != null) bufferSubData(target, offset, MemoryUtil.memByteBuffer(data));
    }

    private int getBoundBuffer(int target) { return s().getBoundBuffer(target); }

    @Override public ByteBuffer mapBuffer(int target, int access) {
        final int glId = getBoundBuffer(target);
        final long size = resourceManager.getBufferSize(glId);
        if (size <= 0) {
            LOG.error("mapBuffer: buffer {} has no known size, cannot map", glId);
            return null;
        }
        return mapBufferRange(target, 0, size, BufferParams.accessEnumToBits(access));
    }

    @Override public ByteBuffer mapBuffer(int target, int access, long length, ByteBuffer old_buffer) {
        return mapBufferRange(target, 0, length, BufferParams.accessEnumToBits(access));
    }

    @Override public boolean unmapBuffer(int target) {
        final ContextState cs = s();
        final int glId = cs.getBoundBuffer(target);

        if (resourceManager.getPersistentMapping(glId) != null) {
            final PersistentMapping pm = resourceManager.removePersistentMapping(glId);
            if (pm != null) resourceManager.releasePersistentStaging(pm, glId, "unmap");
            return true;
        }

        final MappedRange m = cs.mappingScratch;
        if (!resourceManager.takePlainMapping(glId, m)) {
            warnInvalidBufferOp("glUnmapBuffer on unmapped buffer", glId);
            return false;
        }

        final ByteBuffer staging = m.staging;
        m.staging = null;
        final boolean writeMap = (m.accessFlags & GL30.GL_MAP_WRITE_BIT) != 0;
        final boolean unordered = (m.accessFlags & GL30.GL_MAP_UNSYNCHRONIZED_BIT) != 0;

        if (target == GL30.GL_PIXEL_UNPACK_BUFFER) {
            staging.position(0).limit((int) m.length);
            final long gpuHandle = resourceManager.getBufferHandle(glId);
            if (writeMap && gpuHandle != 0) {
                resourceManager.mirrorShadowRegions(glId, staging, m.offset);
                writeStore(cs, staging, gpuHandle, m.offset, unordered);
                onBufferContentsWritten(glId);
            }
            recordPboStaging(glId, m.offset, (int) m.length, staging);
            return true;
        }

        final ByteBuffer shadow = target == GL31.GL_UNIFORM_BUFFER ? resourceManager.getUboShadow(glId) : null;
        if (target == GL31.GL_UNIFORM_BUFFER && (shadow != null || resourceManager.getBufferHandle(glId) == 0)) {
            if (writeMap && shadow != null && m.offset + m.length <= shadow.capacity()) {
                staging.position(0).limit((int) m.length);
                shadow.position((int) m.offset).limit((int) (m.offset + m.length));
                shadow.put(staging);
                shadow.position(0).limit(shadow.capacity());
                onBufferContentsWritten(glId);
                cs.uboRangeGen++;
            }
            MemoryUtil.memFree(staging);
            return true;
        }

        if (!writeMap) {
            MemoryUtil.memFree(staging);
            return true;
        }

        staging.position(0).limit((int) m.length);
        final long gpuHandle;
        if (m.invalidate) {
            final int previousUsage = resourceManager.getBufferUsage(glId);
            final int attachedUsage = attachedUsage(glId);
            final int sdlUsage = attachedUsage != 0 ? attachedUsage : target == GL31.GL_UNIFORM_BUFFER || previousUsage == FormatMap.mapBufferUsage(GL31.GL_TEXTURE_BUFFER) ? previousUsage : FormatMap.mapBufferUsage(0);
            final long glSize = Math.max(resourceManager.getBufferSize(glId), m.length);
            final int glUsage = resourceManager.getBufferGlUsage(glId);
            final int storageFlags = resourceManager.getBufferStorageFlags(glId);
            final boolean shadowed = wantsEboShadow(target, glId, glSize);
            resourceManager.deleteBuffer(glId);
            gpuHandle = resourceManager.createBuffer(glId, sdlUsage, glSize);
            resourceManager.recordBufferGlParams(glId, glUsage, storageFlags);
            rebindReplacedStore(cs, glId);
            if (shadowed) allocZeroedEboShadow(glId, glSize);
        } else {
            gpuHandle = resourceManager.getBufferHandle(glId);
        }
        shadowStoreWrite(target, glId, staging, m.offset);
        if (gpuHandle != 0) {
            writeStore(cs, staging, gpuHandle, m.offset, unordered);
            onBufferContentsWritten(glId);
        }

        MemoryUtil.memFree(staging);
        return true;
    }

    @Override public ByteBuffer mapBufferRange(int target, long offset, long length, int access) {
        final ContextState cs = s();
        final int glId = cs.getBoundBuffer(target);
        if (glId == 0 || length <= 0) return null;

        final boolean persistent = (access & GL44.GL_MAP_PERSISTENT_BIT) != 0;

        if (persistent) {
            final int storageFlags = resourceManager.getBufferStorageFlags(glId);
            if (storageFlags < 0 || (storageFlags & GL44.GL_MAP_PERSISTENT_BIT) == 0) {
                warnInvalidBufferOp("glMapBufferRange persistent without persistent storage", glId);
                return null;
            }
            final ByteBuffer staging = MemoryUtil.memCalloc((int) length);
            final PersistentMapping fresh = new PersistentMapping(staging, offset, length, access);
            if (!resourceManager.putPersistentMappingIfAbsent(glId, fresh)) {
                MemoryUtil.memFree(staging);
                warnInvalidBufferOp("glMapBufferRange on mapped buffer", glId);
                return null;
            }
            resourceManager.dropShadows(glId);
            return staging;
        }

        final ByteBuffer staging = MemoryUtil.memAlloc((int) length);
        if ((access & (GL30.GL_MAP_INVALIDATE_BUFFER_BIT | GL30.GL_MAP_INVALIDATE_RANGE_BIT)) == 0) {
            seedMappedStaging(target, glId, offset, length, staging);
        }
        if (!resourceManager.putPlainMappingIfAbsent(glId, staging, offset, length, (access & GL30.GL_MAP_INVALIDATE_BUFFER_BIT) != 0, access)) {
            MemoryUtil.memFree(staging);
            warnInvalidBufferOp("glMapBufferRange on mapped buffer", glId);
            return null;
        }
        return staging;
    }

    private void seedMappedStaging(int target, int glId, long offset, long length, ByteBuffer staging) {
        final int len = (int) length;
        if (readUboStore(glId, offset, staging, len)) {
            staging.position(0).limit(len);
            return;
        }
        final long handle = resourceManager.getBufferHandle(glId);

        if (handle == 0 || resourceManager.hasUndefinedContents(glId)) {
            MemoryUtil.memSet(staging, 0);
            return;
        }
        if (readbackShadows.serve(glId, offset, staging, len)) {
            staging.position(0).limit(len);
            return;
        }

        final ByteBuffer direct = target == GL30.GL_PIXEL_UNPACK_BUFFER ? resourceManager.pboBytes(glId, offset, len) : null;
        if (direct != null) {
            serveFromShadow(direct, 0, staging, len);
            staging.position(0).limit(len);
            return;
        }
        if (target == GL31.GL_UNIFORM_BUFFER && resourceManager.getUboShadow(glId) != null) {
            MemoryUtil.memSet(staging, 0);
            return;
        }

        if (readBufferRangeCpuFirst(target, glId, handle, offset, staging, len)) {
            staging.position(0).limit(len);
            return;
        }
        final long size = resourceManager.getBufferSize(glId);
        if (offset < 0 || offset + len > size) {
            MemoryUtil.memSet(staging, 0);
            return;
        }
        downloadBufferBlocking(handle, (int) offset, len, staging);
        staging.position(0).limit(len);
    }

    private boolean readBufferRangeCpuFirst(int target, int glId, long handle, long offset, ByteBuffer dst, int rem) {
        if (resourceManager.getPersistentMapping(glId) != null) return false;
        if (target == GL15.GL_ARRAY_BUFFER) {
            final ByteBuffer shadow = resourceManager.getArrayShadow(glId);
            if (shadow != null && offset >= 0 && offset + rem <= shadow.capacity()) {
                serveFromShadow(shadow, (int) offset, dst, rem);
                return true;
            }
            if (resourceManager.isArrayShadowWanted(glId)) {
                final int fullSize = (int) resourceManager.getBufferSize(glId);
                if (resourceManager.canShadowArrayBuffer(fullSize) && offset >= 0 && offset + rem <= fullSize) {
                    final ByteBuffer full = resourceManager.getOrAllocArrayShadow(glId, fullSize);
                    full.position(0).limit(fullSize);
                    downloadBufferBlocking(handle, 0, fullSize, full);
                    full.position(0).limit(fullSize);
                    serveFromShadow(full, (int) offset, dst, rem);
                    return true;
                }
            } else {
                resourceManager.markArrayShadowWanted(glId);
            }
        } else if (target == GL15.GL_ELEMENT_ARRAY_BUFFER) {
            final ByteBuffer shadow = resourceManager.getEboShadow(glId);
            if (shadow != null && offset >= 0 && offset + rem <= shadow.capacity()) {
                serveFromShadow(shadow, (int) offset, dst, rem);
                return true;
            }
            if (resourceManager.isEboShadowWanted(glId)) {
                final int fullSize = (int) resourceManager.getBufferSize(glId);
                if (fullSize > 0 && offset >= 0 && offset + rem <= fullSize) {
                    final ByteBuffer full = resourceManager.getOrAllocEboShadow(glId, fullSize);
                    full.position(0).limit(fullSize);
                    downloadBufferBlocking(handle, 0, fullSize, full);
                    full.position(0).limit(fullSize);
                    resourceManager.invalidateSplitCacheFor(glId);
                    serveFromShadow(full, (int) offset, dst, rem);
                    return true;
                }
            } else {
                resourceManager.markEboShadowWanted(glId);
            }
        }
        return false;
    }

    @Override public void flushMappedBufferRange(int target, long offset, long length) {
        final int glId = getBoundBuffer(target);
        if (glId == 0 || length <= 0) return;
        if (!persistentSync.onPersistentBufferWrite(glId, offset, length)) {
            warnInvalidBufferOp("glFlushMappedBufferRange out of range", glId);
        }
    }

    @Override public void bufferStorage(int target, ByteBuffer data, int flags) {
        final ContextState cs = s();
        final int glId = cs.getBoundBuffer(target);
        if (glId == 0) return;
        if (refuseImmutable(glId, "glBufferStorage on immutable storage")) return;
        if (data != null) respecifyStore(cs, target, glId, data, GL15.GL_DYNAMIC_DRAW);
        recordImmutableStorage(glId, flags);
    }

    @Override public void bufferStorage(int target, long size, int flags) {
        final ContextState cs = s();
        final int glId = cs.getBoundBuffer(target);
        if (glId == 0) return;
        if (refuseImmutable(glId, "glBufferStorage on immutable storage")) return;
        respecifyStore(cs, target, glId, size, GL15.GL_DYNAMIC_DRAW);
        recordImmutableStorage(glId, flags);
    }

    private void recordImmutableStorage(int glId, int flags) {
        resourceManager.recordBufferGlParams(glId, GL15.GL_DYNAMIC_DRAW, flags);
    }
    @Override public void getBufferSubData(int target, long offset, ByteBuffer data) {
        final int glId = getBoundBuffer(target);
        if (glId == 0 || data == null) return;
        final int rem = data.remaining();
        if (readUboStore(glId, offset, data, rem)) return;
        final long handle = resourceManager.getBufferHandle(glId);
        if (handle == 0) return;

        if (readbackShadows.serve(glId, offset, data, rem)) return;
        if (readBufferRangeCpuFirst(target, glId, handle, offset, data, rem)) return;

        downloadBufferBlocking(handle, (int) offset, rem, data);
    }

    private void onBufferContentsWritten(int glId) {
        resourceManager.markBufferContentsDefined(glId);
        readbackShadows.invalidateAll(glId);
        resourceManager.dropPboStaging(glId);
    }

    // An SSBO-bound buffer can be written by any later GPU pass, so it is never shadowed.
    private static boolean isBoundAsSsbo(ContextState st, int glId) {
        if (st.boundSSBO == glId) return true;
        for (int i = 0; i < ContextState.MAX_INDEXED_BUFFERS; i++) {
            if (st.boundSsboByIndex[i] == glId) return true;
        }
        return false;
    }

    private boolean readUboStore(int glId, long offset, ByteBuffer dst, int len) {
        final ByteBuffer shadow = resourceManager.getUboShadow(glId);
        if (shadow == null) return false;
        final PersistentMapping pm = resourceManager.getPersistentMapping(glId);
        if (pm != null && pm.covers(offset, len)) {
            serveFromShadow(pm.staging, (int) pm.stagingIndex(offset), dst, len);
            return true;
        }
        if (offset < 0 || offset + len > resourceManager.getBufferSize(glId)) return false;
        serveFromShadow(shadow, (int) offset, dst, len);
        return true;
    }

    private void downloadBufferBlocking(long handle, int offset, int size, ByteBuffer out) {
        if (size <= 0) return;
        flushAndSubmitMidFrame();
        final long cb = SDL_AcquireGPUCommandBuffer(device.getDevice());
        if (cb == 0) return;
        resourceManager.downloadFromBuffer(cb, handle, offset, size, out);
    }

    private static void serveFromShadow(ByteBuffer shadow, int srcOffset, ByteBuffer data, int rem) {
        final int dstPos = data.position();
        if (shadow.isDirect() && data.isDirect()) {
            MemoryUtil.memCopy(MemoryUtil.memAddress0(shadow) + srcOffset, MemoryUtil.memAddress(data), rem);
            data.position(dstPos + rem);
        } else {
            final ByteBuffer s = shadow.duplicate();
            s.position(srcOffset).limit(srcOffset + rem);
            data.put(s);
        }
    }
    @Override public void getBufferSubData(int target, long offset, ShortBuffer data) {
        getBufferSubData(target, offset, MemoryUtil.memByteBuffer(data));
    }
    @Override public void getBufferSubData(int target, long offset, IntBuffer data) {
        getBufferSubData(target, offset, MemoryUtil.memByteBuffer(data));
    }
    @Override public void getBufferSubData(int target, long offset, FloatBuffer data) {
        getBufferSubData(target, offset, MemoryUtil.memByteBuffer(data));
    }
    @Override public void getBufferSubData(int target, long offset, DoubleBuffer data) {
        getBufferSubData(target, offset, MemoryUtil.memByteBuffer(data));
    }
    @Override public int getBufferParameteri(int target, int pname) {
        if (BufferParams.isUnknownPname(pname)) {
            GLStateManager.warnOnce("buffer-param-pname", "getBufferParameteri: unsupported pname 0x{} on target 0x{}",
                Integer.toHexString(pname), Integer.toHexString(target));
            return 0;
        }
        final int glId = getBoundBuffer(target);
        if (glId == 0) {
            GLStateManager.warnOnce("buffer-param-unbound", "getBufferParameteri: no buffer bound to target 0x{}", Integer.toHexString(target));
            return 0;
        }

        final PersistentMapping pm = resourceManager.getPersistentMapping(glId);
        final MappedRange plain = s().mappingScratch;
        final boolean plainMapped = resourceManager.peekPlainMapping(glId, plain);
        plain.staging = null;

        final boolean mapped;
        final int accessFlags;
        final long mapOffset;
        final long mapLength;
        if (pm != null) {
            mapped = true;
            accessFlags = pm.accessFlags;
            mapOffset = pm.offset;
            mapLength = pm.length;
        } else if (plainMapped) {
            mapped = true;
            accessFlags = plain.accessFlags;
            mapOffset = plain.offset;
            mapLength = plain.length;
        } else {
            mapped = false;
            accessFlags = 0;
            mapOffset = 0;
            mapLength = 0;
        }

        return BufferParams.resolve(pname, resourceManager.getBufferSize(glId),
            resourceManager.getBufferGlUsage(glId), resourceManager.getBufferStorageFlags(glId),
            mapped, accessFlags, mapOffset, mapLength);
    }
    @Override public boolean isBuffer(int buffer) { return resourceManager.getBufferHandle(buffer) != 0 || resourceManager.getBufferSize(buffer) > 0; }
    @Override public boolean isTexture(int texture) { return resourceManager.getTextureHandle(texture) != 0 || resourceManager.getTextureMeta(texture) != null; }
    @Override public boolean isFramebuffer(int framebuffer) { return resourceManager.getFbo(framebuffer) != null; }
    @Override public boolean isRenderbuffer(int renderbuffer) { return resourceManager.getTextureHandle(renderbuffer) != 0 || resourceManager.getTextureMeta(renderbuffer) != null; }
    @Override public boolean isSampler(int sampler) { return resourceManager.getSamplerHandle(sampler) != 0 || resourceManager.getSamplerObject(sampler) != null; }
    @Override public boolean isQuery(int query) { return query > 0 && query < nextQueryId.get(); }

    private final AtomicInteger nextQueryId = new AtomicInteger(1);

    @Override public void genQueries(IntBuffer ids) {
        for (int i = ids.position(); i < ids.limit(); i++) ids.put(i, nextQueryId.getAndIncrement());
    }
    @Override public int genQueries() { return nextQueryId.getAndIncrement(); }
    @Override public void deleteQueries(int id) {}
    @Override public void beginQuery(int target, int id) { warnQueriesUnsupported(); }
    @Override public void endQuery(int target) {}
    @Override public void queryCounter(int id, int target) { warnQueriesUnsupported(); }
    @Override public void getQueryObjectui(int id, int pname, IntBuffer params) {
        params.put(params.position(), queryResult(pname));
    }
    @Override public int getQueryObjecti(int id, int pname) { return queryResult(pname); }
    @Override public long getQueryObjectui64(int id, int pname) { return queryResult(pname); }

    private static int queryResult(int pname) {
        return pname == GL15.GL_QUERY_RESULT_AVAILABLE ? 1 : 0;
    }

    private boolean queriesUnsupportedWarned;

    private void warnQueriesUnsupported() {
        if (queriesUnsupportedWarned) return;
        queriesUnsupportedWarned = true;
        LOG.warn("GL query objects are unsupported on the SDL GPU backend: SDL_gpu exposes no timestamp or occlusion query API.");
    }

    private final AtomicInteger nextVaoId = new AtomicInteger(1);

    @Override public int genVertexArrays() {
        final int id = nextVaoId.getAndIncrement();
        resourceManager.putVao(id, new ContextState.VAOState());
        return id;
    }
    @Override public void deleteVertexArrays(int array) {
        final ContextState cs = s();
        final ContextState st = cs;
        if (st.boundVAO == array) {
            st.boundVAO = 0;
            st.currentVao = st.defaultVaoState;
            st.bumpAttribStateGen();
            cs.pipeline.markInputDirty();
        }
        resourceManager.deleteVao(array);
    }
    @Override public void bindVertexArray(int array) {
        final ContextState cs = s();
        final ContextState st = cs;
        if (array == st.boundVAO) return;
        st.boundVAO = array;
        st.currentVao = (array == 0) ? st.defaultVaoState : resourceManager.getOrCreateVao(array);
        st.bumpAttribStateGen();
        cs.pipeline.markInputDirty();
    }
    @Override public boolean isVertexArray(int array) {
        return array != 0 && resourceManager.getVao(array) != null;
    }
    @Override public void vertexAttribPointer(int index, int size, int type, boolean normalized, int stride, long pointer) {
        applyVertexAttribPointer(index, size, type, normalized, false, stride, pointer);
    }
    @Override public void vertexAttribIPointer(int index, int size, int type, int stride, long pointer) {
        applyVertexAttribPointer(index, size, type, false, true, stride, pointer);
    }

    private void applyVertexAttribPointer(int index, int size, int type, boolean normalized, boolean isInteger, int stride, long pointer) {
        vertexAttribs.applyVertexAttribPointer(pipelineStore, s(), index, size, type, normalized, isInteger, stride, pointer);
    }
    @Override public void enableVertexAttribArray(int index) {
        final ContextState cs = s();
        if (index < ContextState.MAX_VERTEX_ATTRIBS) {
            final ContextState st = cs;
            final ContextState.VAOState vao = st.currentVao;
            if (vao.attribEnabled[index]) return;
            vao.attribEnabled[index] = true;
            vao.attribEnabledMask |= (1 << index);
            st.bumpAttribStateGen();
            cs.pipeline.markInputDirty();
        }
    }
    @Override public void disableVertexAttribArray(int index) {
        final ContextState cs = s();
        if (index < ContextState.MAX_VERTEX_ATTRIBS) {
            final ContextState st = cs;
            final ContextState.VAOState vao = st.currentVao;
            if (!vao.attribEnabled[index]) return;
            vao.attribEnabled[index] = false;
            vao.attribEnabledMask &= ~(1 << index);
            st.bumpAttribStateGen();
            cs.pipeline.markInputDirty();
        }
    }
    @Override public void vertexAttribDivisor(int index, int divisor) {
        if (index < 0 || index >= ContextState.MAX_VERTEX_ATTRIBS) return;
        final ContextState st = s();
        final int[] attribBinding = st.currentVao.attribBinding;
        final boolean rebound = attribBinding[index] != index;
        attribBinding[index] = index;
        setBindingDivisor(st, index, divisor, "glVertexAttribDivisor", rebound);
    }

    @Override public boolean supportsSeparateVertexFormat() { return true; }

    @Override public void vertexBindingDivisor(int bindingindex, int divisor) {
        if (bindingindex < 0 || bindingindex >= ContextState.MAX_VERTEX_ATTRIBS) return;
        setBindingDivisor(s(), bindingindex, divisor, "glVertexBindingDivisor", false);
    }

    private void setBindingDivisor(ContextState st, int binding, int divisor, String entryPoint, boolean changed) {
        final ContextState.VAOState vao = st.currentVao;
        int effective = divisor;
        if (divisor > 1) {
            vertexAttribs.warnDivisorClamp(entryPoint, st.boundProgram, binding, divisor);
            effective = 1;
        }
        if (!changed && vao.bindingDivisor[binding] == effective) return;
        vao.bindingDivisor[binding] = effective;
        st.bumpAttribStateGen();
        st.pipeline.markInputDirty();
        vao.invalidateInputHash();
    }

    @Override public void bindVertexBuffer(int bindingindex, int buffer, long offset, int stride) {
        final ContextState cs = s();
        if (bindingindex < 0 || bindingindex >= ContextState.MAX_VERTEX_ATTRIBS) return;
        final ContextState st = cs;
        final ContextState.VAOState vao = st.currentVao;
        if (vao.bindingBuffer[bindingindex] != buffer || vao.bindingOffset[bindingindex] != offset) {
            final int oldBuffer = vao.bindingBuffer[bindingindex];
            vao.bindingBuffer[bindingindex] = buffer;
            vao.bindingOffset[bindingindex] = offset;
            st.bumpAttribStateGen();
            if (oldBuffer != buffer) {
                cs.pipeline.markInputDirtyIfLivenessChanged(pipelineStore, oldBuffer, buffer);
            }
            vao.invalidateInputHash();
        }
        if (vao.bindingStride[bindingindex] != stride) {
            vao.bindingStride[bindingindex] = stride;
            cs.pipeline.markInputDirty();
            vao.invalidateInputHash();
        }
    }
    @Override public void vertexAttribFormat(int attribindex, int size, int type, boolean normalized, int relativeoffset) {
        final ContextState cs = s();
        if (attribindex >= ContextState.MAX_VERTEX_ATTRIBS) return;
        final ContextState st = cs;
        final ContextState.VAOState vao = st.currentVao;
        if (vao.attribSize[attribindex] == size && vao.attribType[attribindex] == type && vao.attribNormalized[attribindex] == normalized
                && !vao.attribIsInteger[attribindex] && vao.attribRelativeOffset[attribindex] == relativeoffset)
            return;
        vao.attribSize[attribindex] = size;
        vao.attribType[attribindex] = type;
        vao.attribNormalized[attribindex] = normalized;
        vao.attribIsInteger[attribindex] = false;
        vao.attribRelativeOffset[attribindex] = relativeoffset;
        st.bumpAttribStateGen();
        cs.pipeline.markInputDirty();
        vao.invalidateInputHash();
    }
    @Override public void vertexAttribIFormat(int attribindex, int size, int type, int relativeoffset) {
        final ContextState cs = s();
        if (attribindex >= ContextState.MAX_VERTEX_ATTRIBS) return;
        final ContextState st = cs;
        final ContextState.VAOState vao = st.currentVao;
        if (vao.attribSize[attribindex] == size && vao.attribType[attribindex] == type && vao.attribIsInteger[attribindex]
                && vao.attribRelativeOffset[attribindex] == relativeoffset)
            return;
        vao.attribSize[attribindex] = size;
        vao.attribType[attribindex] = type;
        vao.attribNormalized[attribindex] = false;
        vao.attribIsInteger[attribindex] = true;
        vao.attribRelativeOffset[attribindex] = relativeoffset;
        st.bumpAttribStateGen();
        cs.pipeline.markInputDirty();
        vao.invalidateInputHash();
    }
    @Override public void vertexAttribBinding(int attribindex, int bindingindex) {
        final ContextState cs = s();
        if (attribindex >= ContextState.MAX_VERTEX_ATTRIBS) return;
        final ContextState st = cs;
        final ContextState.VAOState vao = st.currentVao;
        if (vao.attribBinding[attribindex] != bindingindex) {
            vao.attribBinding[attribindex] = bindingindex;
            st.bumpAttribStateGen();
            cs.pipeline.markInputDirty();
            vao.invalidateInputHash();
        }
    }

    @Override public int createTextures(int target) { return resourceManager.genTexture(); }
    @Override public void bindTextureUnit(int unit, int texture) {
        final ContextState st = s();
        if (unit >= 0 && unit < st.boundTextures.length) {
            if (st.boundTextures[unit] != texture) {
                st.boundTextures[unit] = texture;
                st.samplerBindGen++;
            }
        }
    }
    @Override public void textureParameteri(int texture, int target, int pname, int param) {
        textureOps.texParameteri(s(), pname, param, texture);
    }
    @Override public void textureParameterf(int texture, int target, int pname, float param) {
        textureOps.texParameterf(s(), pname, param, texture);
    }
    @Override public void textureParameteriv(int texture, int target, int pname, IntBuffer params) {
        if (params.remaining() > 0) textureParameteri(texture, target, pname, params.get(params.position()));
    }
    @Override public void texBuffer(int target, int internalFormat, int buffer) {
        final ContextState st = s();
        if (target != GL31.GL_TEXTURE_BUFFER || st.boundBufferTextures[st.activeTextureUnit] == 0) return;
        if (ResourceManager.bufferTextureComponents(internalFormat) == 0) {
            throw new UnsupportedOperationException("glTexBuffer internal format 0x" + Integer.toHexString(internalFormat) + ": SDL GPU emulates buffer textures as uint storage buffers, so only GL_R32UI, GL_RG32UI, GL_RGB32UI and GL_RGBA32UI are supported");
        }
        if (resourceManager.getUboShadow(buffer) != null) {
            throw new UnsupportedOperationException("glTexBuffer: the storage of buffer " + buffer + " is allocated through GL_UNIFORM_BUFFER, and SDL GPU keeps uniform buffer contents on the CPU where texelFetch cannot read them; allocate it through GL_TEXTURE_BUFFER");
        }
        if (buffer != 0) addStorageReadUsage(st, buffer);
        final int texture = st.boundBufferTextures[st.activeTextureUnit];
        if (resourceManager.getTextureBufferStore(texture) != buffer || resourceManager.getTextureBufferFormat(texture) != internalFormat) {
            resourceManager.setTextureBufferStore(texture, buffer, internalFormat);
        }
        st.ssboBindGen++;
    }
    private void addStorageReadUsage(ContextState st, int glId) {
        final int storageRead = FormatMap.mapBufferUsage(GL31.GL_TEXTURE_BUFFER);
        if (resourceManager.hasStickyBufferUsage(glId, storageRead)) return;
        drainMappedWrites(st, glId);
        final ResourceManager.ReplacedStore replaced = resourceManager.addStickyBufferUsage(glId, storageRead);
        if (replaced == null) return;
        copyReplacedStore(st, replaced);
        rebindReplacedStore(st, glId);
    }

    private void copyReplacedStore(ContextState st, ResourceManager.ReplacedStore replaced) {
        final long from = replaced.oldHandle();
        final long to = replaced.newHandle();
        if (st.arenaWrites.remove(from)) resourceManager.flushUploadArena();
        if (replaced.size() <= 0) return;
        if (st.frameUses.contains(from) && frameManager.getCommandBuffer() != 0) {
            final long cp = frameManager.ensureCopyPass();
            if (cp != 0) {
                try (var stack = MemoryStack.stackPush()) {
                    final SDL_GPUBufferLocation src = SDL_GPUBufferLocation.calloc(stack).buffer(from).offset(0);
                    final SDL_GPUBufferLocation dst = SDL_GPUBufferLocation.calloc(stack).buffer(to).offset(0);
                    SDL_CopyGPUBufferToBuffer(cp, src, dst, (int) replaced.size(), false);
                }
                st.frameUses.add(from);
                st.frameUses.add(to);
                return;
            }
        }
        noteTransferUse(st, from);
        noteTransferUse(st, to);
        enqueueUpload(TransferThread.GpuCopyUpload.acquire(from, to, 0, 0, replaced.size(), TransferThread.nextSeq()));
        wakeTransferThread();
    }

    @Override public void texBufferRange(int target, int internalformat, int buffer, long offset, long size) {
        if (buffer != 0 && (offset != 0 || size != resourceManager.getBufferSize(buffer))) {
            throw new UnsupportedOperationException("glTexBufferRange offset " + offset + " size " + size + " of buffer " + buffer + " (" + resourceManager.getBufferSize(buffer) + " bytes): SDL GPU binds storage buffers whole, so only the full buffer can be attached");
        }
        texBuffer(target, internalformat, buffer);
    }
    @Override public void texStorage2D(int target, int levels, int internalFormat, int width, int height) {
        final ContextState st = s();
        if (isProxyTarget(target)) {
            recordProxyTexImage(st, target, 0, internalFormat, width, height, 1);
            return;
        }
        texStorageImpl(st, st.boundTextures[st.activeTextureUnit], target, internalFormat, width, height, 1, levels);
    }

    private void texStorageImpl(ContextState st, int glId, int target, int internalFormat, int w, int h, int d, int levels) {
        if (glId == 0) return;
        textureOps.releaseTextureForRealloc(st, glId);
        resourceManager.createTexture(glId, target, internalFormat, w, h, d, levels);
        resourceManager.refreshTextureReferences(glId);
    }
    @Override public void generateTextureMipmap(int texture) {
        if (resourceManager.getTextureHandle(texture) == 0 || frameManager.getCommandBuffer() == 0) return;
        ResourceManager.TextureMeta meta = resourceManager.getTextureMeta(texture);
        if (meta == null) return;
        if (PixelOps.isDepthStencilFormat(meta.sdlFormat())) {
            GLStateManager.warnOnce("sdl-genmipmap-depth-stencil", "glGenerateMipmap on a depth-stencil texture (GL_INVALID_OPERATION)");
            return;
        }
        final boolean depth = PixelOps.isDepthFormat(meta.sdlFormat());
        if (depth) {
            if (meta.glTarget() != GL11.GL_TEXTURE_2D) throw new UnsupportedOperationException("SDL-GPU glGenerateMipmap on a depth texture supports GL_TEXTURE_2D only, got target " + meta.glTarget());
            if (!frameManager.frame().frameActive) throw new IllegalStateException("SDL-GPU depth mipmap generation needs an active frame");
        }
        fboClearTracker.materializePendingClearForRead(s(), frameManager.frame(), resourceManager.getTextureHandle(texture));
        // The texture was created with only the levels GL had defined, so grow it to the chain glGenerateMipmap fills.
        final int wanted = fullMipLevels(texture, meta.width(), meta.height());
        if (wanted > meta.levels()) {
            if (!resourceManager.ensureTextureLevels(texture, wanted)) return;
            meta = resourceManager.getTextureMeta(texture);
            if (meta == null) return;
        }
        if (meta.levels() <= 1) return;
        frameManager.noteMipGen();
        textureOps.clearPendingMipGen(texture);
        final long texHandle = resourceManager.getTextureHandle(texture);
        if (depth) {
            depthMipChain.generate(s(), texHandle, meta);
            return;
        }
        // SDL asserts if any pass (render or copy) is active when generating mipmaps.
        frameManager.endCopyPassIfActive();
        frameManager.endRenderPassIfActive(FrameManager.PASS_END_COPY);
        textureOps.generateMipmaps(frameManager.getCommandBuffer(), texHandle, meta);
    }
    @Override public void textureImage2DEXT(int texture, int target, int level, int internalformat, int width, int height, int border, int format, int type, ByteBuffer pixels) {
        if (texture == 0) return;
        final ContextState st = s();
        if (dropStorageIfEmpty(st, texture, level, width, height, 1)) return;
        if (level == 0) {
            ensureLevel0Storage(st, texture, target, internalformat, width, height, 1, format, true);
        } else if (!growForLevel(texture, level)) {
            return;
        }
        textureOps.uploadTextureRegion(st, texture, resourceManager.getTextureMeta(texture), resourceManager.getTextureHandle(texture), pixels, 0, 0, width, height, level, format, type);
    }
    @Override public void textureImage2DEXT(int texture, int target, int level, int internalformat, int width, int height, int border, int format, int type, IntBuffer pixels) {
        if (pixels != null) textureImage2DEXT(texture, target, level, internalformat, width, height, border, format, type, MemoryUtil.memByteBuffer(pixels));
        else textureImage2DEXT(texture, target, level, internalformat, width, height, border, format, type, (ByteBuffer) null);
    }
    @Override public void textureSubImage2D(int texture, int level, int xoffset, int yoffset, int width, int height, int format, int type, ByteBuffer pixels) {
        if (texture == 0 || pixels == null) return;
        textureOps.uploadTextureRegion(s(), texture, resourceManager.getTextureMeta(texture),
            resourceManager.getTextureHandle(texture),
            pixels, xoffset, yoffset, width, height, level, format, type);
    }
    @Override public void textureSubImage2D(int texture, int level, int xoffset, int yoffset, int width, int height, int format, int type, IntBuffer pixels) {
        if (pixels != null) textureSubImage2D(texture, level, xoffset, yoffset, width, height, format, type, MemoryUtil.memByteBuffer(pixels));
    }
    @Override public int createFramebuffers() { return genFramebuffers(); }
    @Override public void namedFramebufferTexture(int framebuffer, int attachment, int texture, int level) {
        final ContextState cs = s();
        final int savedFbo = cs.boundFboId;
        cs.boundFboId = framebuffer;
        if (resourceManager.getFbo(framebuffer) == null) resourceManager.createFbo(framebuffer);
        framebufferTexture2D(GL30.GL_FRAMEBUFFER, attachment, GL11.GL_TEXTURE_2D, texture, level);
        cs.boundFboId = savedFbo;
        if (savedFbo != 0 && savedFbo != framebuffer) {
            final FboState currentFbo = resourceManager.getFbo(savedFbo);
            if (currentFbo != null) {
                fboClearTracker.updatePipelineCacheColorFormats(cs, currentFbo);
                cs.pipeline.markOutputDirty();
            }
        }
    }
    @Override public void namedFramebufferReadBuffer(int framebuffer, int mode) {
        final FboState fbo = resourceManager.getFbo(framebuffer);
        if (fbo == null) return;
        if (mode >= GL30.GL_COLOR_ATTACHMENT0 && mode < GL30.GL_COLOR_ATTACHMENT0 + ContextState.MAX_COLOR_ATTACHMENTS) {
            fbo.readBufferIndex = mode - GL30.GL_COLOR_ATTACHMENT0;
        }
    }
    @Override public void namedFramebufferDrawBuffers(int framebuffer, IntBuffer bufs) {
        final FboState fbo = resourceManager.getFbo(framebuffer);
        if (fbo == null) return;
        applyDrawBuffersFromIntBuffer(fbo, bufs, framebuffer == s().boundFboId);
    }
    @Override public void blitNamedFramebuffer(int readFramebuffer, int drawFramebuffer, int srcX0, int srcY0, int srcX1, int srcY1, int dstX0, int dstY0, int dstX1, int dstY1, int mask, int filter) {
        final boolean srcIsFbo0 = readFramebuffer == 0;
        final boolean dstIsFbo0 = drawFramebuffer == 0;
        final FboState srcFbo = srcIsFbo0 ? null : resourceManager.getFbo(readFramebuffer);
        final FboState dstFbo = dstIsFbo0 ? null : resourceManager.getFbo(drawFramebuffer);
        if ((srcFbo == null && !srcIsFbo0) || (dstFbo == null && !dstIsFbo0)) return;

        final boolean anyFbo0 = srcIsFbo0 || dstIsFbo0;
        final int fbo0Height = frameManager.getFbo0Height();
        if (anyFbo0 && fbo0Height <= 0) return;

        final boolean colorRequested = (mask & GL11.GL_COLOR_BUFFER_BIT) != 0;
        final long colorSrcTex = !colorRequested ? 0L : srcIsFbo0 ? frameManager.getFbo0Texture() : srcFbo.colorTextures[srcFbo.readBufferIndex];
        final int colorSrcGlId = (!colorRequested || srcIsFbo0) ? 0 : srcFbo.colorGlIds[srcFbo.readBufferIndex];
        final int colorSrcLevel = (!colorRequested || srcIsFbo0) ? 0 : srcFbo.colorLevels[srcFbo.readBufferIndex];
        final boolean blitColor = colorSrcTex != 0 && (dstIsFbo0 ? frameManager.getFbo0Texture() != 0 : dstFbo.drawBuffers.length > 0);

        final boolean depthRequested = (mask & (GL11.GL_DEPTH_BUFFER_BIT | GL11.GL_STENCIL_BUFFER_BIT)) != 0;
        final long depthSrcTex = (depthRequested && !anyFbo0) ? srcFbo.depthTexture : 0L;
        final long depthDstTex = (depthRequested && !anyFbo0) ? dstFbo.depthTexture : 0L;
        final int depthSrcLevel = depthSrcTex != 0 ? srcFbo.depthLevel : 0;
        final int depthDstLevel = depthDstTex != 0 ? dstFbo.depthLevel : 0;
        final boolean blitDepth = depthSrcTex != 0 && depthDstTex != 0 && (depthSrcTex != depthDstTex || depthSrcLevel != depthDstLevel);

        if (!blitColor && !blitDepth) return;

        final int srcX = Math.min(srcX0, srcX1);
        final int dstX = Math.min(dstX0, dstX1);
        final int srcW = Math.abs(srcX1 - srcX0);
        final int srcH = Math.abs(srcY1 - srcY0);
        final int dstW = Math.abs(dstX1 - dstX0);
        final int dstH = Math.abs(dstY1 - dstY0);
        if (srcW == 0 || srcH == 0 || dstW == 0 || dstH == 0) return;

        final boolean mirrorX = (srcX1 < srcX0) != (dstX1 < dstX0);
        final boolean mirrorY = (srcY1 < srcY0) != (dstY1 < dstY0);
        if (blitDepth && (mirrorX || mirrorY)) {
            throw new UnsupportedOperationException("glBlitFramebuffer: mirrored depth/stencil blit is not supported on SDL-GPU (src " + srcX0 + "," + srcY0 + "," + srcX1 + "," + srcY1 + " dst " + dstX0 + "," + dstY0 + "," + dstX1 + "," + dstY1 + ")");
        }

        final ContextState cs = s();
        if (dstIsFbo0 || (srcIsFbo0 && (cs.pendingSwapchainClear || cs.pendingSwapchainDepthClear || cs.pendingSwapchainStencilClear))) {
            frameManager.ensureFbo0RenderPass(frameManager.frame(), cs);
        }

        final int srcY = srcIsFbo0 ? (fbo0Height - Math.max(srcY0, srcY1)) : Math.min(srcY0, srcY1);
        final int dstY = dstIsFbo0 ? (fbo0Height - Math.max(dstY0, dstY1)) : Math.min(dstY0, dstY1);
        final boolean flipV = mirrorY != (srcIsFbo0 != dstIsFbo0);
        final int flipMode = mirrorX ? (flipV ? SDL_FLIP_HORIZONTAL_AND_VERTICAL : SDL_FLIP_HORIZONTAL) : (flipV ? SDL_FLIP_VERTICAL : SDL_FLIP_NONE);

        if (blitColor) {
            final ResourceManager.TextureMeta srcMeta = resourceManager.getTextureMeta(colorSrcGlId);
            if (dstIsFbo0) {
                blitColorTarget(cs, srcMeta, colorSrcTex, colorSrcLevel, srcX, srcY, srcW, srcH, frameManager.getFbo0Texture(), 0, 0, dstX, dstY, dstW, dstH, filter, flipMode, srcIsFbo0, true);
            } else {
                final int[] drawBuffers = dstFbo.drawBuffers;
                for (int i = 0; i < drawBuffers.length; i++) {
                    final int db = drawBuffers[i];
                    if (db < 0 || db >= ContextState.MAX_COLOR_ATTACHMENTS) continue;
                    final long dstTex = dstFbo.colorTextures[db];
                    if (dstTex == 0) continue;
                    blitColorTarget(cs, srcMeta, colorSrcTex, colorSrcLevel, srcX, srcY, srcW, srcH, dstTex, dstFbo.colorGlIds[db], dstFbo.colorLevels[db], dstX, dstY, dstW, dstH, filter, flipMode, srcIsFbo0, false);
                }
            }
        }
        if (blitDepth) {
            final boolean allAspects = !PixelOps.isDepthStencilFormat(dstFbo.depthFormat) || (mask & (GL11.GL_DEPTH_BUFFER_BIT | GL11.GL_STENCIL_BUFFER_BIT)) == (GL11.GL_DEPTH_BUFFER_BIT | GL11.GL_STENCIL_BUFFER_BIT);
            copyClipped(cs, depthSrcTex, resourceManager.getTextureMeta(srcFbo.depthGlId), depthSrcLevel, srcX, srcY, depthDstTex, resourceManager.getTextureMeta(dstFbo.depthGlId), depthDstLevel, dstX, dstY, srcW, srcH, allAspects);
        }
    }

    private void copyClipped(ContextState cs, long srcTex, ResourceManager.TextureMeta srcMeta, int srcLevel, int sx, int sy, long dstTex, ResourceManager.TextureMeta dstMeta, int dstLevel, int dx, int dy, int w, int h, boolean allAspects) {
        final CopyRectClip.Rect r = cs.copyRect;
        if (!CopyRectClip.clip(sx, sy, dx, dy, w, h, TextureOps.levelWidth(srcMeta, srcLevel), TextureOps.levelHeight(srcMeta, srcLevel), TextureOps.levelWidth(dstMeta, dstLevel), TextureOps.levelHeight(dstMeta, dstLevel), r)) return;
        resolveBlitClears(cs, srcTex, dstTex, dstMeta, dstLevel, r.dstX, r.dstY, r.width, r.height, allAspects);
        textureOps.copyTexture(srcTex, srcLevel, r.srcX, r.srcY, dstTex, dstLevel, r.dstX, r.dstY, r.width, r.height);
    }

    private void blitColorTarget(ContextState cs, ResourceManager.TextureMeta srcMeta, long srcTex, int srcLevel, int sx, int sy, int sw, int sh, long dstTex, int dstGlId, int dstLevel, int dx, int dy, int dw, int dh, int filter, int flipMode, boolean srcIsFbo0, boolean dstIsFbo0) {
        if (srcTex == dstTex && srcLevel == dstLevel) return;
        final ResourceManager.TextureMeta dstMeta = resourceManager.getTextureMeta(dstGlId);
        if (flipMode == SDL_FLIP_NONE && TextureOps.canCopyInsteadOfBlit(srcMeta, dstMeta, sw, sh, dw, dh)) {
            copyClipped(cs, srcTex, srcMeta, srcLevel, sx, sy, dstTex, dstMeta, dstLevel, dx, dy, sw, sh, true);
            return;
        }
        final boolean flipH = (flipMode & SDL_FLIP_HORIZONTAL) != 0;
        final boolean flipV = (flipMode & SDL_FLIP_VERTICAL) != 0;
        final int[] r = cs.blitRect;
        r[0] = sx; r[1] = sy; r[2] = sw; r[3] = sh;
        r[4] = dx; r[5] = dy; r[6] = dw; r[7] = dh;
        if (!clipScaled(r, 0, srcIsFbo0 ? frameManager.getFbo0Width() : TextureOps.levelWidth(srcMeta, srcLevel), srcIsFbo0 ? frameManager.getFbo0Height() : TextureOps.levelHeight(srcMeta, srcLevel), flipH, flipV)) return;
        if (!clipScaled(r, 4, dstIsFbo0 ? frameManager.getFbo0Width() : TextureOps.levelWidth(dstMeta, dstLevel), dstIsFbo0 ? frameManager.getFbo0Height() : TextureOps.levelHeight(dstMeta, dstLevel), flipH, flipV)) return;
        resolveBlitClears(cs, srcTex, dstTex, dstMeta, dstLevel, r[4], r[5], r[6], r[7], true);
        textureOps.blitTexture(srcTex, srcLevel, r[0], r[1], r[2], r[3], dstTex, dstLevel, r[4], r[5], r[6], r[7], filter, flipMode);
    }

    static boolean clipScaled(int[] r, int a, int limW, int limH, boolean flipH, boolean flipV) {
        final int b = 4 - a;
        final int aw = r[a + 2];
        final int ah = r[a + 3];
        final int bw = r[b + 2];
        final int bh = r[b + 3];
        if (aw <= 0 || ah <= 0 || bw <= 0 || bh <= 0 || limW <= 0 || limH <= 0) return true;
        final int left = Math.max(0, -r[a]);
        final int right = Math.max(0, r[a] + aw - limW);
        final int top = Math.max(0, -r[a + 1]);
        final int bottom = Math.max(0, r[a + 1] + ah - limH);
        if (left + right >= aw || top + bottom >= ah) return false;
        if ((left | right | top | bottom) == 0) return true;
        final int bLeft = (int) ((long) left * bw / aw);
        final int bRight = (int) ((long) right * bw / aw);
        final int bTop = (int) ((long) top * bh / ah);
        final int bBottom = (int) ((long) bottom * bh / ah);
        r[a] += left;
        r[a + 2] -= left + right;
        r[a + 1] += top;
        r[a + 3] -= top + bottom;
        r[b] += flipH ? bRight : bLeft;
        r[b + 2] -= bLeft + bRight;
        r[b + 1] += flipV ? bBottom : bTop;
        r[b + 3] -= bTop + bBottom;
        return r[b + 2] > 0 && r[b + 3] > 0;
    }

    private void resolveBlitClears(ContextState cs, long srcTex, long dstTex, ResourceManager.TextureMeta dstMeta, int dstLevel, int dstX, int dstY, int dstW, int dstH, boolean allAspects) {
        fboClearTracker.materializePendingClearForTexture(cs, srcTex);
        fboClearTracker.resolveDestinationForWrite(cs, dstTex, dstMeta, dstLevel, dstX, dstY, 0, dstW, dstH, allAspects);
    }
    @Override public int createBuffers() { return resourceManager.genBuffer(); }
    @Override public void namedBufferData(int buffer, long size, int usage) {
        if (buffer == 0 || size <= 0) return;
        if (refuseImmutable(buffer, "glNamedBufferData on immutable storage")) return;
        final int attachedUsage = attachedUsage(buffer);
        final int sdlUsage = attachedUsage != 0 ? attachedUsage : FormatMap.mapBufferUsage(GL15.GL_ARRAY_BUFFER);
        freePlainMappingFor(buffer, true);
        readbackShadows.release(buffer);
        final boolean shadowed = wantsEboShadow(GL15.GL_ARRAY_BUFFER, buffer, size);
        resourceManager.deleteBuffer(buffer);
        resourceManager.createBuffer(buffer, sdlUsage, size);
        resourceManager.recordBufferGlParams(buffer, usage, BufferParams.MUTABLE_STORE);
        rebindReplacedStore(s(), buffer);
        if (shadowed) allocZeroedEboShadow(buffer, size);
    }
    @Override public void namedBufferData(int buffer, ByteBuffer data, int usage) {
        if (buffer == 0 || data == null) return;
        if (refuseImmutable(buffer, "glNamedBufferData on immutable storage")) return;
        final int attachedUsage = attachedUsage(buffer);
        final int sdlUsage = attachedUsage != 0 ? attachedUsage : FormatMap.mapBufferUsage(GL15.GL_ARRAY_BUFFER);
        freePlainMappingFor(buffer, true);
        readbackShadows.release(buffer);
        final boolean shadowed = wantsEboShadow(GL15.GL_ARRAY_BUFFER, buffer, data.remaining());
        resourceManager.deleteBuffer(buffer);
        final long handle = resourceManager.createBuffer(buffer, sdlUsage, data.remaining());
        resourceManager.recordBufferGlParams(buffer, usage, BufferParams.MUTABLE_STORE);
        final ContextState cs = s();
        rebindReplacedStore(cs, buffer);
        if (shadowed) resourceManager.mirrorEboShadowFull(buffer, data);
        if (handle != 0) {
            writeStore(cs, data, handle, 0, false);
            onBufferContentsWritten(buffer);
        }
    }
    @Override public void namedBufferData(int buffer, FloatBuffer data, int usage) {
        if (data != null) namedBufferData(buffer, MemoryUtil.memByteBuffer(data), usage);
    }
    @Override public void namedBufferSubData(int buffer, long offset, ByteBuffer data) {
        if (buffer == 0 || data == null) return;
        final int target = resourceManager.getUboShadow(buffer) != null ? GL31.GL_UNIFORM_BUFFER : GL15.GL_ARRAY_BUFFER;
        writeSubData(s(), target, buffer, offset, data);
    }
    @Override public void copyTextureSubImage2D(int texture, int target, int level, int xoffset, int yoffset, int x, int y, int width, int height) {
        textureOps.copyTexSubImageImpl(s(),texture, level, xoffset, yoffset, x, y, width, height);
    }


    @Override public int getTextureParameteri(int texture, int target, int pname) {
        final TextureSamplerState ss = resourceManager.getTexSamplerState(texture);
        if (ss == null) {
            return switch (pname) {
                case GL11.GL_TEXTURE_MIN_FILTER -> GL11.GL_NEAREST_MIPMAP_LINEAR;
                case GL11.GL_TEXTURE_MAG_FILTER -> GL11.GL_LINEAR;
                case GL11.GL_TEXTURE_WRAP_S, GL11.GL_TEXTURE_WRAP_T, GL12.GL_TEXTURE_WRAP_R -> GL11.GL_REPEAT;
                case GL12.GL_TEXTURE_MAX_LEVEL -> 1000;
                default -> 0;
            };
        }
        return switch (pname) {
            case GL11.GL_TEXTURE_MIN_FILTER -> ss.minFilter;
            case GL11.GL_TEXTURE_MAG_FILTER -> ss.magFilter;
            case GL11.GL_TEXTURE_WRAP_S -> ss.wrapS;
            case GL11.GL_TEXTURE_WRAP_T -> ss.wrapT;
            case GL12.GL_TEXTURE_WRAP_R -> ss.wrapR;
            case GL12.GL_TEXTURE_MAX_LEVEL -> ss.maxLevel < 0 ? 1000 : ss.maxLevel;
            default -> 0;
        };
    }
    @Override public float getTextureParameterf(int texture, int target, int pname) {
        final TextureSamplerState ss = resourceManager.getTexSamplerState(texture);
        if (ss == null) {
            return switch (pname) {
                case GL12.GL_TEXTURE_MIN_LOD -> -1000.0f;
                case GL12.GL_TEXTURE_MAX_LOD -> 1000.0f;
                case GL14.GL_TEXTURE_LOD_BIAS -> 0.0f;
                case EXTTextureFilterAnisotropic.GL_TEXTURE_MAX_ANISOTROPY_EXT -> 1.0f;
                default -> getTextureParameteri(texture, target, pname);
            };
        }
        return switch (pname) {
            case GL12.GL_TEXTURE_MIN_LOD -> ss.minLod;
            case GL12.GL_TEXTURE_MAX_LOD -> ss.maxLod;
            case GL14.GL_TEXTURE_LOD_BIAS -> ss.lodBias;
            case EXTTextureFilterAnisotropic.GL_TEXTURE_MAX_ANISOTROPY_EXT -> ss.maxAnisotropy;
            default -> getTextureParameteri(texture, target, pname);
        };
    }
    @Override public int getTextureLevelParameteri(int texture, int level, int pname) {
        final ResourceManager.TextureMeta meta = resourceManager.getTextureMeta(texture);
        if (meta == null) return 0;
        return switch (pname) {
            case GL11.GL_TEXTURE_WIDTH -> TextureInfo.mipLevelSize(meta.width(), level);
            case GL11.GL_TEXTURE_HEIGHT -> TextureInfo.mipLevelSize(meta.height(), level);
            case GL11.GL_TEXTURE_INTERNAL_FORMAT -> {
                final int stored = meta.glFormat();
                yield TextureInfoCache.isGenericCompressedInternalFormat(stored) ? GL11.GL_RGBA8 : stored;
            }
            default -> 0;
        };
    }

    @Override public int getInteger(int pname) {
        return (int) integerValue(pname, false);
    }

    @Override public long getInteger64(int pname) {
        return integerValue(pname, true);
    }

    private long integerValue(int pname, boolean strict) {
        final ContextState cs = s();
        return switch (pname) {
            // Iris budgets unit assignments here; only 16 can be filtered, with up to 8 float 2D fetch-only samplers.
            case GL20.GL_MAX_TEXTURE_IMAGE_UNITS, GL20.GL_MAX_VERTEX_TEXTURE_IMAGE_UNITS -> ContextState.MAX_SAMPLERS + ContextState.MAX_IMAGE_UNITS;
            case GL20.GL_MAX_COMBINED_TEXTURE_IMAGE_UNITS -> 32;
            case GL20.GL_MAX_VERTEX_ATTRIBS -> 16;
            case GL20.GL_MAX_DRAW_BUFFERS -> 8;
            case GL30.GL_MAX_CLIP_DISTANCES -> device.hasClipDistance() ? GLStateManager.MAX_CLIP_PLANES : 0;
            case GL30.GL_MAX_COLOR_ATTACHMENTS -> 8;
            case GL15.GL_ARRAY_BUFFER_BINDING -> cs.boundArrayBuffer;
            case GL15.GL_ELEMENT_ARRAY_BUFFER_BINDING -> cs.currentVao.elementBuffer;
            case GL20.GL_CURRENT_PROGRAM -> cs.boundProgram;
            case GL32.GL_CONTEXT_PROFILE_MASK -> GL32.GL_CONTEXT_CORE_PROFILE_BIT;
            case GL30.GL_MAJOR_VERSION -> 4;
            case GL30.GL_MINOR_VERSION -> 6;
            case GL30.GL_NUM_EXTENSIONS -> ADVERTISED_EXTENSIONS.length;
            case GL42.GL_MAX_IMAGE_UNITS -> 8;
            case GL43.GL_MAX_SHADER_STORAGE_BUFFER_BINDINGS -> 13;
            case GL31.GL_MAX_UNIFORM_BUFFER_BINDINGS, GL42.GL_MAX_ATOMIC_COUNTER_BUFFER_BINDINGS -> ContextState.MAX_INDEXED_BUFFERS;
            case GL30.GL_MAX_TRANSFORM_FEEDBACK_SEPARATE_ATTRIBS -> 4;
            case GL31.GL_UNIFORM_BUFFER_OFFSET_ALIGNMENT, GL43.GL_SHADER_STORAGE_BUFFER_OFFSET_ALIGNMENT -> Integer.BYTES;
            case GL43.GL_MAX_VERTEX_SHADER_STORAGE_BLOCKS -> ContextState.MAX_STORAGE_BUFFERS_PER_STAGE;
            case GL43.GL_MAX_DEBUG_GROUP_STACK_DEPTH -> 64;
            case GL43.GL_MAX_LABEL_LENGTH -> 256;
            case GL43.GL_MAX_DEBUG_MESSAGE_LENGTH -> 1024;
            case GL11.GL_DRAW_BUFFER -> drawBufferEnum(cs.boundFboId, cs.defaultFboId);
            case GL11.GL_READ_BUFFER -> readBufferEnum(cs.boundReadFboId, cs.defaultFboId);
            case GL11.GL_TEXTURE_BINDING_2D, GL11.GL_TEXTURE_BINDING_1D, GL12.GL_TEXTURE_BINDING_3D, GL13.GL_TEXTURE_BINDING_CUBE_MAP, GL30.GL_TEXTURE_BINDING_1D_ARRAY, GL30.GL_TEXTURE_BINDING_2D_ARRAY, GL31.GL_TEXTURE_BINDING_RECTANGLE, GL40.GL_TEXTURE_BINDING_CUBE_MAP_ARRAY -> cs.boundTexture(cs.activeTextureUnit);
            case GL31.GL_TEXTURE_BINDING_BUFFER -> cs.boundBufferTextures[cs.activeTextureUnit];
            case GL11.GL_DEPTH_BITS -> getFramebufferAttachmentParameteri(GL30.GL_DRAW_FRAMEBUFFER, GL11.GL_DEPTH, GL30.GL_FRAMEBUFFER_ATTACHMENT_DEPTH_SIZE);
            case GL11.GL_STENCIL_BITS -> getFramebufferAttachmentParameteri(GL30.GL_DRAW_FRAMEBUFFER, GL11.GL_STENCIL, GL30.GL_FRAMEBUFFER_ATTACHMENT_STENCIL_SIZE);
            case GL11.GL_PACK_ALIGNMENT -> cs.pixelStore.packAlignment;
            case GL11.GL_PACK_ROW_LENGTH -> cs.pixelStore.packRowLength;
            case GL11.GL_PACK_SKIP_PIXELS -> cs.pixelStore.packSkipPixels;
            case GL11.GL_PACK_SKIP_ROWS -> cs.pixelStore.packSkipRows;
            case GL11.GL_PACK_SWAP_BYTES -> cs.pixelStore.packSwapBytes ? GL11.GL_TRUE : GL11.GL_FALSE;
            default -> {
                final int limit = deviceLimit(pname);
                if (limit >= 0) yield limit;
                if (strict) throw new UnsupportedOperationException("SDL GPU has no 64-bit value for pname 0x" + Integer.toHexString(pname));
                yield unknownGetInteger(pname);
            }
        };
    }

    static int bufferEnum(int fboId, int attachmentIndex) {
        if (fboId == 0) return GL11.GL_BACK;
        if (attachmentIndex < 0) return GL11.GL_NONE;
        return GL30.GL_COLOR_ATTACHMENT0 + attachmentIndex;
    }

    private int drawBufferEnum(int fboId, int defaultFboId) {
        if (fboId == defaultFboId) return bufferEnum(0, 0);
        final FboState fbo = resourceManager.getFbo(fboId);
        final int idx = (fbo == null || fbo.drawBuffers.length == 0) ? -1 : fbo.drawBuffers[0];
        return bufferEnum(fboId, idx);
    }

    private int readBufferEnum(int fboId, int defaultFboId) {
        if (fboId == defaultFboId) return bufferEnum(0, 0);
        final FboState fbo = resourceManager.getFbo(fboId);
        return bufferEnum(fboId, fbo == null ? -1 : fbo.readBufferIndex);
    }

    int deviceLimit(int pname) {
        return switch (pname) {
            case GL20.GL_MAX_VERTEX_UNIFORM_COMPONENTS, GL20.GL_MAX_FRAGMENT_UNIFORM_COMPONENTS -> MAX_UNIFORM_COMPONENTS_PER_STAGE;
            case GL30.GL_MAX_ARRAY_TEXTURE_LAYERS -> MAX_ARRAY_TEXTURE_LAYERS;
            case GL11.GL_MAX_TEXTURE_SIZE -> MAX_TEXTURE_SIZE;
            case GL12.GL_MAX_3D_TEXTURE_SIZE -> MAX_3D_TEXTURE_SIZE;
            case GL13.GL_MAX_CUBE_MAP_TEXTURE_SIZE -> MAX_CUBE_MAP_TEXTURE_SIZE;
            case GL31.GL_MAX_TEXTURE_BUFFER_SIZE -> (int) (device.storageBufferLimit() / Integer.BYTES);
            case GL43.GL_MAX_SHADER_STORAGE_BLOCK_SIZE -> (int) device.storageBufferLimit();
            case EXTTextureFilterAnisotropic.GL_MAX_TEXTURE_MAX_ANISOTROPY_EXT -> (int) MAX_ANISOTROPY;
            case GL43.GL_MAX_VERTEX_ATTRIB_BINDINGS -> ContextState.MAX_VERTEX_ATTRIBS;
            case GL43.GL_MAX_VERTEX_ATTRIB_RELATIVE_OFFSET -> MAX_VERTEX_ATTRIB_RELATIVE_OFFSET;
            case GL44.GL_MAX_VERTEX_ATTRIB_STRIDE -> MAX_VERTEX_ATTRIB_STRIDE;
            default -> -1;
        };
    }

    static final int MAX_UNIFORM_COMPONENTS_PER_STAGE = 4096 / Float.BYTES;
    public static final int MAX_ARRAY_TEXTURE_LAYERS = 256;
    public static final int MAX_TEXTURE_SIZE = 16384;
    public static final int MAX_CUBE_MAP_TEXTURE_SIZE = 16384;
    public static final int MAX_3D_TEXTURE_SIZE = 2048;
    static final int MAX_VERTEX_ATTRIB_RELATIVE_OFFSET = 2047;
    static final int MAX_VERTEX_ATTRIB_STRIDE = 2048;
    /** D3D12 and Metal both cap anisotropy at 16, and every desktop Vulkan driver reports 16. */
    static final float MAX_ANISOTROPY = 16.0f;

    private static int unknownGetInteger(int pname) {
        synchronized (UNKNOWN_GET_INTEGER_SEEN) {
            if (UNKNOWN_GET_INTEGER_SEEN.add(pname)) {
                LOG.warn("getInteger: unhandled pname 0x{}, returning 0; callers that save/restore this state will corrupt it", Integer.toHexString(pname));
            }
        }
        return 0;
    }

    private static final IntOpenHashSet UNKNOWN_GET_INTEGER_SEEN = new IntOpenHashSet();
    @Override public void getInteger(int pname, IntBuffer params) {
        if (params.remaining() > 0) params.put(params.position(), getInteger(pname));
    }
    private static float unknownGetFloat(int pname) {
        synchronized (UNKNOWN_GET_FLOAT_SEEN) {
            if (UNKNOWN_GET_FLOAT_SEEN.add(pname)) {
                LOG.warn("getFloat: unhandled pname 0x{}, returning 0; callers reading this as a device limit will treat the feature as unavailable", Integer.toHexString(pname));
            }
        }
        return 0.0f;
    }

    private static final IntOpenHashSet UNKNOWN_GET_FLOAT_SEEN = new IntOpenHashSet();
    @Override public float getFloat(int pname) {
        return switch (pname) {
            case GL11.GL_LINE_WIDTH -> 1.0f;
            case GL11.GL_POINT_SIZE -> 1.0f;
            case EXTTextureFilterAnisotropic.GL_MAX_TEXTURE_MAX_ANISOTROPY_EXT -> MAX_ANISOTROPY;
            default -> unknownGetFloat(pname);
        };
    }
    @Override public void getFloat(int pname, FloatBuffer params) {
        if (params == null || params.remaining() == 0) return;
        if (pname == GL12.GL_ALIASED_LINE_WIDTH_RANGE || pname == GL11.GL_LINE_WIDTH_RANGE || pname == GL12.GL_ALIASED_POINT_SIZE_RANGE || pname == GL11.GL_POINT_SIZE_RANGE) {
            if (params.remaining() >= 2) {
                params.put(params.position(), 1.0f);
                params.put(params.position() + 1, 1.0f);
            }
        } else {
            params.put(params.position(), getFloat(pname));
        }
    }
    @Override public boolean getBoolean(int pname) {
        final ContextState cs = s();
        return switch (pname) {
            case GL11.GL_DEPTH_TEST -> cs.pipeline.depthTestEnabled;
            case GL11.GL_BLEND -> cs.pipeline.blendEnabledPerDrawBuffer[0];
            case GL11.GL_CULL_FACE -> cs.pipeline.cullEnabled;
            case GL11.GL_POLYGON_OFFSET_FILL -> cs.pipeline.polygonOffsetFillEnabled;
            case GL32.GL_DEPTH_CLAMP -> cs.pipeline.depthClampEnabled;
            case GL11.GL_SCISSOR_TEST -> cs.scissorEnabled;
            case GL11.GL_STENCIL_TEST -> cs.pipeline.stencilTestEnabled;
            case GL11.GL_DEPTH_WRITEMASK -> cs.pipeline.depthWriteEnabled;
            case GL30.GL_RASTERIZER_DISCARD -> cs.rasterizerDiscard;
            case GL11.GL_COLOR_LOGIC_OP -> cs.logicOpEnabled;
            case GL11.GL_PACK_SWAP_BYTES -> cs.pixelStore.packSwapBytes;
            default -> false;
        };
    }
    @Override public void getBoolean(int pname, ByteBuffer params) {
        if (params != null && params.remaining() > 0) params.put(params.position(), (byte)(getBoolean(pname) ? 1 : 0));
    }
    @Override public String getString(int pname) {
        if (pname == GL11.GL_RENDERER) return cachedRenderer;
        if (pname == GL11.GL_VENDOR) return cachedVendor;
        if (pname == GL11.GL_VERSION) return cachedVersion;
        if (pname == GL20.GL_SHADING_LANGUAGE_VERSION) return "4.60";
        if (pname == GL11.GL_EXTENSIONS) return cachedExtensions;
        return "";
    }
    @Override public String getStringi(int name, int index) {
        if (name == GL11.GL_EXTENSIONS && index >= 0 && index < ADVERTISED_EXTENSIONS.length) {
            return ADVERTISED_EXTENSIONS[index];
        }
        return "";
    }
    @Override public int getError() { return 0; }

    @Override public long fenceSync(int condition, int flags) { return fenceTracker.fenceSync(); }
    @Override public int clientWaitSync(long sync, int flags, long timeout) { return fenceTracker.clientWaitSync(sync, flags, timeout); }
    @Override public void deleteSync(long sync) { fenceTracker.deleteSync(sync); }
    public boolean isFenceSignaled(long sync) { return fenceTracker.isFenceSignaled(sync); }
    public int getSyncStatus(long sync) { return fenceTracker.getSyncStatus(sync); }
    @Override public void waitSync(long sync, int flags, long timeout) { fenceTracker.waitSync(sync); }
    @Override public int getSynci(long sync, int pname, IntBuffer length) {
        final int val = fenceTracker.getSyncStatus(sync);
        if (length != null && length.remaining() > 0) length.put(length.position(), val);
        return val;
    }

    private static final int CLEAR_CHUNK_BYTES = 64 * 1024;
    private static final int FILL_CHUNK_BYTES = 4 * 1024 * 1024;

    private static boolean isAllZero(ByteBuffer data, int elemBytes) {
        final int n = Math.min(elemBytes, data.remaining());
        for (int i = 0; i < n; i++) {
            if (data.get(data.position() + i) != 0) return false;
        }
        return true;
    }
    @Override public void clearBufferSubData(int target, int internalFormat, long offset, long size, int format, int type, ByteBuffer data) {
        final int glId = getBoundBuffer(target);
        if (glId == 0 || size <= 0) return;
        final long bufSize = resourceManager.getBufferSize(glId);
        if (offset < 0 || (bufSize > 0 && (offset > bufSize || size > bufSize - offset))) {
            warnInvalidBufferOp("glClearBufferSubData out of range", glId);
            return;
        }
        final int elemBytes = Math.max(1, GLTypes.pixelBytes(format, type));
        final ByteBuffer uboShadow = resourceManager.getUboShadow(glId);
        if (uboShadow != null) {
            for (int i = 0; i < (int) size; i++) {
                final int e = i % elemBytes;
                uboShadow.put((int) offset + i, data != null && e < data.remaining() ? data.get(data.position() + e) : 0);
            }
            s().uboRangeGen++;
            return;
        }
        final long handle = resourceManager.getBufferHandle(glId);
        if (handle == 0 || frameManager.getCommandBuffer() == 0) return;

        resourceManager.dropShadows(glId);
        final ContextState cs = s();
        drainMappedWrites(cs, glId);
        final boolean defer = cs.deferUploads && target != GL43.GL_SHADER_STORAGE_BUFFER && !cs.frameUses.contains(handle);
        // Undeferred clears stage one large pattern and upload it repeatedly
        final int chunkBytes = (int) Math.min(size, defer ? CLEAR_CHUNK_BYTES : FILL_CHUNK_BYTES);
        final int alignedChunk = (chunkBytes / elemBytes) * elemBytes;
        if (alignedChunk == 0) return;
        onBufferContentsWritten(glId);
        final boolean zero = data == null || isAllZero(data, elemBytes);
        final ByteBuffer chunk = zero ? MemoryUtil.memCalloc(alignedChunk) : MemoryUtil.memAlloc(alignedChunk);
        try {
            if (!zero) {
                for (int i = 0; i < alignedChunk; i++) {
                    final byte v = (i % elemBytes) < data.remaining() ? data.get(data.position() + (i % elemBytes)) : 0;
                    chunk.put(i, v);
                }
            }
            chunk.position(0).limit(alignedChunk);
            if (!defer) {
                resourceManager.fillBuffer(frameManager.ensureCopyPass(), chunk, handle, offset, size);
                cs.frameUses.add(handle);
                return;
            }
            long remaining = size;
            long writeOffset = offset;
            while (remaining > 0) {
                final int n = (int) Math.min(remaining, alignedChunk);
                chunk.position(0).limit(n);
                enqueuePreCopied(chunk, handle, writeOffset);
                remaining -= n;
                writeOffset += n;
            }
        } finally {
            MemoryUtil.memFree(chunk);
        }
    }

    @Override public void clearTexImage(int texture, int level, int format, int type, ByteBuffer data) {
        final long texHandle = resourceManager.getTextureHandle(texture);
        if (texHandle == 0 || frameManager.getCommandBuffer() == 0) return;
        final ResourceManager.TextureMeta meta = resourceManager.getTextureMeta(texture);
        if (meta == null || level >= meta.levels()) return;
        final boolean depthStencilIntoColor = data != null && PixelCodec.isDepthStencilFormat(format) && !PixelOps.isDepthFormat(meta.sdlFormat());
        final int error = depthStencilIntoColor ? GL11.GL_INVALID_OPERATION : PixelCodec.checkFormatAndType(format, type);
        if (error != PixelCodec.OK) {
            GLStateManager.recordError(error);
            return;
        }
        final int mipW = TextureInfo.mipLevelSize(meta.width(), level);
        final int mipH = TextureInfo.mipLevelSize(meta.height(), level);
        final boolean volume = meta.glTarget() == GL12.GL_TEXTURE_3D;
        final int mipD = volume ? TextureInfo.mipLevelSize(meta.depth(), level) : Math.max(1, meta.depth());
        final int bpp = PixelOps.sdlFormatTexelBytes(meta.sdlFormat());
        if (mipW <= 0 || mipH <= 0 || bpp <= 0) return;
        ByteBuffer texel = null;
        if (data != null) {
            if (PixelOps.isDepthFormat(meta.sdlFormat())) {
                if (format != PixelCodec.glBaseFormat(meta.glFormat())) {
                    GLStateManager.recordError(GL11.GL_INVALID_OPERATION);
                    return;
                }
                if (PixelOps.copiesDepthTexel(meta.sdlFormat(), format, type)) {
                    texel = data;
                } else if (!PixelOps.isZeroTexel(data, GLTypes.pixelBytes(format, type))) {
                    throw new UnsupportedOperationException("glClearTexImage of format 0x" + Integer.toHexString(format) + " type 0x" + Integer.toHexString(type) + " into a depth texture is not supported on SDL-GPU");
                }
            } else {
                if (!PixelOps.takesColor(meta.sdlFormat(), format)) {
                    GLStateManager.recordError(GL11.GL_INVALID_OPERATION);
                    return;
                }
                texel = PixelOps.prepareUploadBuffer(format, type, meta.sdlFormat(), data, 1, 1);
            }
        }
        try {
            fillLevel(texture, level, texHandle, meta, mipW, mipH, mipD, bpp, texel == null || PixelOps.isZeroTexel(texel, bpp) ? null : texel);
        } finally {
            if (texel != null && texel != data) MemoryUtil.memFree(texel);
        }
    }

    private void fillLevel(int texture, int level, long texHandle, ResourceManager.TextureMeta meta, int mipW, int mipH, int mipD, int bpp, ByteBuffer texel) {
        final boolean volume = meta.glTarget() == GL12.GL_TEXTURE_3D;
        fboClearTracker.resolvePendingClearBeforeUpload(s(), texHandle, meta, level, 0, 0, mipW, mipH);

        if (texel == null && volume && mipD > 1 && PixelOps.isSdlFormatUnsignedInteger(meta.sdlFormat())
                && image3DClear.clear(texture, level, mipW, mipH, mipD)) {
            return;
        }

        final long cp = frameManager.ensureCopyPass();
        if (cp == 0) return;
        if (texel != null) {
            if (!resourceManager.fillTextureSlices(cp, texHandle, mipW, mipH, mipD, level, bpp, texel, !volume)) {
                throw new IllegalStateException("glClearTexImage: no transfer buffer for a " + mipW + "x" + mipH + " slice");
            }
            return;
        }
        // A volume-sized staging buffer would allocate and upload each byte (1 GB for Euphoria Patches' floodfill!!)
        if (mipD > 1 && resourceManager.fillTextureSlices(cp, texHandle, mipW, mipH, mipD, level, bpp, null, !volume)) {
            return;
        }
        final long totalBytes = (long) mipW * mipH * mipD * bpp;
        if (totalBytes <= 0 || totalBytes > Integer.MAX_VALUE) return;
        final ByteBuffer zeros = MemoryUtil.memCalloc((int) totalBytes);
        try {
            if (mipD > 1 && volume) {
                resourceManager.uploadToTexture3D(cp, zeros, texHandle, 0, 0, 0, mipW, mipH, mipD, level);
            } else if (mipD > 1) {
                resourceManager.uploadToTextureLayers(cp, zeros, texHandle, 0, 0, 0, mipW, mipH, mipD, level);
            } else {
                resourceManager.uploadToTexture(cp, zeros, texHandle, 0, 0, mipW, mipH, level);
            }
        } finally {
            MemoryUtil.memFree(zeros);
        }
    }

    @Override public void bindImageTexture(int unit, int texture, int level, boolean layered, int layer, int access, int format) {
        final ContextState cs = s();
        if (unit < 0 || unit >= ContextState.MAX_IMAGE_UNITS) return;
        if (texture != 0) {
            resourceManager.ensureTextureUsage(texture, imageUsageForAccess(access));
        }
        cs.boundStorageTextureByUnit[unit] = texture;
        cs.boundStorageTextureLevel[unit] = level;
        cs.boundStorageTextureLayered[unit] = layered;
        cs.boundStorageTextureLayer[unit] = layer;
        cs.boundStorageTextureAccess[unit] = access;
        cs.boundStorageTextureFormat[unit] = format;
        cs.imageBindGen++;
    }

    public static int imageUsageForAccess(int access) {
        return switch (access) {
            case GL15.GL_READ_ONLY -> SDL_GPU_TEXTUREUSAGE_COMPUTE_STORAGE_READ;
            case GL15.GL_WRITE_ONLY -> SDL_GPU_TEXTUREUSAGE_COMPUTE_STORAGE_WRITE;
            default -> SDL_GPU_TEXTUREUSAGE_COMPUTE_STORAGE_READ | SDL_GPU_TEXTUREUSAGE_COMPUTE_STORAGE_WRITE;
        };
    }

    @Override public void memoryBarrier(int barriers) {
        // Graphics storage bindings are read-only on SDL_GPU; RW is compute-pass only
        frameManager.endCopyPassIfActive();
        // Replayed vertex image writes land when the render pass ends, and a barrier promises them to the draws after it
        if ((barriers & (GL42.GL_SHADER_IMAGE_ACCESS_BARRIER_BIT | GL42.GL_TEXTURE_FETCH_BARRIER_BIT)) != 0 && vertexWriteReplayer.hasPending()) {
            frameManager.endRenderPassIfActive(FrameManager.PASS_END_COMPUTE);
        }
    }

    @Override public void copyImageSubData(int srcName, int srcTarget, int srcLevel, int srcX, int srcY, int srcZ,
                                            int dstName, int dstTarget, int dstLevel, int dstX, int dstY, int dstZ,
                                            int srcWidth, int srcHeight, int srcDepth) {
        final long srcTex = resourceManager.getTextureHandle(srcName);
        final long dstTex = resourceManager.getTextureHandle(dstName);
        if (srcTex == 0 || dstTex == 0) return;
        final ContextState copySt = s();
        fboClearTracker.materializePendingClearForTexture(copySt, srcTex);
        fboClearTracker.resolveDestinationForWrite(copySt, dstTex, resourceManager.getTextureMeta(dstName), dstLevel, dstX, dstY, dstZ, srcWidth, srcHeight, true);
        final long cp = frameManager.ensureCopyPass();
        if (cp == 0) return;
        resourceManager.flushBatchedUploads(cp);
        final boolean srcVolume = srcTarget == GL12.GL_TEXTURE_3D;
        final boolean dstVolume = dstTarget == GL12.GL_TEXTURE_3D;
        final int slices = Math.max(1, srcDepth);
        try (var stack = MemoryStack.stackPush()) {
            final var src = SDL_GPUTextureLocation.calloc(stack).texture(srcTex).mip_level(srcLevel).x(srcX).y(srcY);
            final var dst = SDL_GPUTextureLocation.calloc(stack).texture(dstTex).mip_level(dstLevel).x(dstX).y(dstY);
            if (srcVolume && dstVolume) {
                SDL_CopyGPUTextureToTexture(cp, src.z(srcZ), dst.z(dstZ), srcWidth, srcHeight, slices, false);
            } else {
                for (int i = 0; i < slices; i++) {
                    placeSlice(src, srcVolume, srcZ + i);
                    placeSlice(dst, dstVolume, dstZ + i);
                    SDL_CopyGPUTextureToTexture(cp, src, dst, srcWidth, srcHeight, 1, false);
                }
            }
            resourceManager.markTextureWritten(dstTex);
        }
    }

    private static void placeSlice(SDL_GPUTextureLocation location, boolean volume, int slice) {
        location.layer(volume ? 0 : slice).z(volume ? slice : 0);
    }

    @Override public void stencilFunc(int func, int ref, int mask) {
        final ContextState cs = s();
        final int op = FormatMap.mapCompareOp(func);
        final int cm = mask & 0xFF;
        cs.stencilRef = ref;
        if (op == cs.pipeline.stencilFrontCompareOp && op == cs.pipeline.stencilBackCompareOp && cm == cs.pipeline.stencilCompareMask)
            return;
        cs.pipeline.stencilFrontCompareOp = op;
        cs.pipeline.stencilBackCompareOp = op;
        cs.pipeline.stencilCompareMask = cm;
        cs.pipeline.markOutputDirty();
    }
    @Override public void stencilFuncSeparate(int face, int func, int ref, int mask) {
        final ContextState cs = s();
        final int op = FormatMap.mapCompareOp(func);
        final int cm = mask & 0xFF;
        cs.stencilRef = ref;
        final boolean front = (face == GL11.GL_FRONT || face == GL20.GL_FRONT_AND_BACK);
        final boolean back = (face == GL11.GL_BACK || face == GL20.GL_FRONT_AND_BACK);
        final int newFront = front ? op : cs.pipeline.stencilFrontCompareOp;
        final int newBack = back ? op : cs.pipeline.stencilBackCompareOp;
        if (newFront == cs.pipeline.stencilFrontCompareOp && newBack == cs.pipeline.stencilBackCompareOp && cm == cs.pipeline.stencilCompareMask)
            return;
        cs.pipeline.stencilFrontCompareOp = newFront;
        cs.pipeline.stencilBackCompareOp = newBack;
        cs.pipeline.stencilCompareMask = cm;
        cs.pipeline.markOutputDirty();
    }
    @Override public void stencilOp(int sfail, int dpfail, int dppass) {
        final ContextState cs = s();
        final int sf = FormatMap.mapStencilOp(sfail);
        final int df = FormatMap.mapStencilOp(dpfail);
        final int pa = FormatMap.mapStencilOp(dppass);
        if (sf == cs.pipeline.stencilFrontFailOp && df == cs.pipeline.stencilFrontDepthFailOp && pa == cs.pipeline.stencilFrontPassOp && sf == cs.pipeline.stencilBackFailOp && df == cs.pipeline.stencilBackDepthFailOp && pa == cs.pipeline.stencilBackPassOp)
            return;
        cs.pipeline.stencilFrontFailOp = sf;
        cs.pipeline.stencilFrontDepthFailOp = df;
        cs.pipeline.stencilFrontPassOp = pa;
        cs.pipeline.stencilBackFailOp = sf;
        cs.pipeline.stencilBackDepthFailOp = df;
        cs.pipeline.stencilBackPassOp = pa;
        cs.pipeline.markOutputDirty();
    }
    @Override public void stencilOpSeparate(int face, int sfail, int dpfail, int dppass) {
        final ContextState cs = s();
        final int sf = FormatMap.mapStencilOp(sfail);
        final int df = FormatMap.mapStencilOp(dpfail);
        final int pa = FormatMap.mapStencilOp(dppass);
        final boolean front = (face == GL11.GL_FRONT || face == GL20.GL_FRONT_AND_BACK);
        final boolean back = (face == GL11.GL_BACK || face == GL20.GL_FRONT_AND_BACK);
        final int nFFail = front ? sf : cs.pipeline.stencilFrontFailOp;
        final int nFDFail = front ? df : cs.pipeline.stencilFrontDepthFailOp;
        final int nFPass = front ? pa : cs.pipeline.stencilFrontPassOp;
        final int nBFail = back ? sf : cs.pipeline.stencilBackFailOp;
        final int nBDFail = back ? df : cs.pipeline.stencilBackDepthFailOp;
        final int nBPass = back ? pa : cs.pipeline.stencilBackPassOp;
        if (nFFail == cs.pipeline.stencilFrontFailOp && nFDFail == cs.pipeline.stencilFrontDepthFailOp && nFPass == cs.pipeline.stencilFrontPassOp && nBFail == cs.pipeline.stencilBackFailOp && nBDFail == cs.pipeline.stencilBackDepthFailOp && nBPass == cs.pipeline.stencilBackPassOp)
            return;
        cs.pipeline.stencilFrontFailOp = nFFail;
        cs.pipeline.stencilFrontDepthFailOp = nFDFail;
        cs.pipeline.stencilFrontPassOp = nFPass;
        cs.pipeline.stencilBackFailOp = nBFail;
        cs.pipeline.stencilBackDepthFailOp = nBDFail;
        cs.pipeline.stencilBackPassOp = nBPass;
        cs.pipeline.markOutputDirty();
    }
    @Override public void stencilMask(int mask) {
        final ContextState cs = s();
        final int wm = mask & 0xFF;
        if (wm == cs.pipeline.stencilWriteMask) return;
        cs.pipeline.stencilWriteMask = wm;
        cs.pipeline.markOutputDirty();
    }
    @Override public void stencilMaskSeparate(int face, int mask) {
        final ContextState cs = s();
        final int wm = mask & 0xFF;
        if (wm == cs.pipeline.stencilWriteMask) return;
        cs.pipeline.stencilWriteMask = wm;
        cs.pipeline.markOutputDirty();
    }

    public long getFrameNumber() {
        return frameManager.getFrameNumber();
    }

    public ResourceManager getResourceManager() {
        return resourceManager;
    }

    private int voxLocRangeBase = -1;
    private int voxLocRangeCount = -1;
    private int voxLocVertexTotal = -1;
    private int voxLocInvocationBase = -1;
    private int voxLocRegionOffset = -1;

    /** Reflected at link time, so it names exactly the images the compute writes rather than everything bound. */
    public String[] getComputeWrittenImageNames(int programId) {
        final ShaderManager.ProgramObject prog = shaderManager.getProgram(programId);
        if (prog == null || !prog.linked || prog.computeBindingMap == null) return new String[0];
        final String[] names = prog.computeBindingMap.rwStorageTextureNames();
        return names == null ? new String[0] : names.clone();
    }

    @Override public long beginVoxelizationBatch(int ssboBinding) {
        if (ssboBinding < 0 || ssboBinding >= ContextState.MAX_INDEXED_BUFFERS) return 0;
        final ContextState st = s();
        final int program = st.boundProgram;
        if (program == 0 || st.boundSsboByIndex[ssboBinding] == 0) return 0;
        voxLocRangeBase = shaderManager.getUniformLocation(program, "_vg_rangeBase");
        voxLocRangeCount = shaderManager.getUniformLocation(program, "_vg_rangeCount");
        voxLocVertexTotal = shaderManager.getUniformLocation(program, "_vg_vertexTotal");
        voxLocInvocationBase = shaderManager.getUniformLocation(program, "_vg_invocationBase");
        voxLocRegionOffset = shaderManager.getUniformLocation(program, "u_RegionOffset");
        pipelineApplier.syncBufferTextureComponents(st);
        return voxelizationDispatcher.beginBatch(st);
    }

    @Override public void voxelizeRegion(long pass, boolean rebindVertexBuffer, float x, float y, float z, int rangeBase, int rangeCount, int vertexTotal) {
        final ContextState st = s();
        if (voxLocRegionOffset >= 0) GLSMPrograms.glUniform3f(voxLocRegionOffset, x, y, z);
        if (rebindVertexBuffer) voxelizationDispatcher.rebindVertexBuffer(st, pass);
        pipelineApplier.syncBufferTextureComponents(st);
        voxelizationDispatcher.dispatchRegion(pass, voxLocRangeBase, voxLocRangeCount, voxLocVertexTotal, voxLocInvocationBase, rangeBase, rangeCount, vertexTotal, st);
    }

    @Override public void endVoxelizationBatch(long pass) {
        voxelizationDispatcher.endBatch(pass);
    }

    @Override public void setVertexWriteReplay(int graphicsProgram, VertexWriteReplaySetup setup) {
        vertexWriteReplayer.setReplay(graphicsProgram, setup);
    }

    @Override public boolean supportsComputeImageAtomics() {
        return device.supportsSpirv() || !device.supportsMsl();
    }

    @Override public boolean supportsComputeImageAtomics(int width, int height, int depth) {
        return supportsComputeImageAtomics() || device.supportsImageAtomics(width, height, depth);
    }

    private void prepareVertexWrites(ContextState st) {
        final ShaderManager.ProgramObject prog = st.boundProgramObj;
        if (prog != null && prog.vertexWriteReplay != null) vertexWriteReplayer.ensureImageUsage(prog.vertexWriteReplay);
    }

    private void captureVertexWrites(ContextState st, int first, int count, int instances, int indexType, long indexOffset, int baseVertex) {
        final ShaderManager.ProgramObject prog = st.boundProgramObj;
        if (prog != null && prog.vertexWriteReplay != null) {
            vertexWriteReplayer.capture(st, first, count, instances, indexType, indexOffset, baseVertex);
            if (!frameManager.isRenderPassActive()) vertexWriteReplayer.flush();
        }
    }

    @Override
    protected void issueDrawArraysInstanced(int mode, int first, int count, int primcount) {
        if (count <= 0 || primcount <= 0) return;
        final ContextState st = s();
        if (st.rasterizerDiscard) return;
        if (!frameManager.isFrameActive()) return;
        prepareVertexWrites(st);
        drawDispatch.setPrimitiveTypeForDraw(st, FormatMap.mapPrimitiveType(mode));
        pipelineApplier.ensureDrawRenderPass(st);
        if (!frameManager.isRenderPassActive()) return;
        if (!pipelineApplier.applyPipelineAndState(st)) return;
        if (SystemProperties.FFP_TRACE) ffpTrace.trace(st, "arraysInstanced", mode, count, 0, first, 0);
        final long rp = frameManager.getRenderPass();
        pipelineApplier.bindInstancedConstants(st, rp, primcount);
        SDL_DrawGPUPrimitives(rp, count, primcount, first, 0);
        captureVertexWrites(st, first, count, primcount, 0, 0, 0);
    }

    @Override
    protected void issueMultiDrawArrays(int mode, IntBuffer firsts, IntBuffer counts) {
        if (firsts == null || counts == null) return;
        final int n = Math.min(firsts.remaining(), counts.remaining());
        for (int i = 0; i < n; i++) {
            issueDrawArrays(mode, firsts.get(firsts.position() + i), counts.get(counts.position() + i));
        }
    }

    @Override
    public void primitiveRestartIndex(int index) {
        resourceManager.clearSplitCache();
    }

    @Override
    public void pointParameterf(int pname, float param) {}

    @Override
    public void pointParameteri(int pname, int param) {}

    @Override
    public void getActiveAttrib(int program, int index, IntBuffer length, IntBuffer size, IntBuffer type, ByteBuffer name) {
        final ShaderManager.ProgramObject prog = shaderManager.getProgram(program);
        final List<String> names = prog != null ? prog.getActiveAttribNames() : List.of();
        final String aname = (index >= 0 && index < names.size()) ? names.get(index) : "";
        if (size != null && size.remaining() > 0) size.put(0, 1);
        if (type != null && type.remaining() > 0) type.put(0, prog != null ? prog.getAttribGlType(aname) : GL20.GL_FLOAT_VEC4);
        writeUtf8(aname, length, name);
    }

    @Override
    public String getActiveAttrib(int program, int index, int maxLength, IntBuffer sizeType) {
        final ShaderManager.ProgramObject prog = shaderManager.getProgram(program);
        if (prog == null) {
            if (sizeType != null && sizeType.remaining() >= 2) {
                sizeType.put(0, 1);
                sizeType.put(1, GL20.GL_FLOAT_VEC4);
            }
            return "";
        }
        final var names = prog.getActiveAttribNames();
        final String aname = (index >= 0 && index < names.size()) ? names.get(index) : "";
        if (sizeType != null && sizeType.remaining() >= 2) {
            sizeType.put(0, 1);
            sizeType.put(1, prog.getAttribGlType(aname));
        }
        if (aname.isEmpty()) return "";
        return maxLength > 0 && aname.length() > maxLength ? aname.substring(0, maxLength) : aname;
    }

    private int boundRenderbufferId;

    @Override
    public int genRenderbuffers() {
        return resourceManager.genTexture();
    }

    @Override
    public void deleteRenderbuffers(int renderbuffer) {
        if (renderbuffer == boundRenderbufferId) boundRenderbufferId = 0;
        deleteTextures(renderbuffer);
    }

    @Override
    public void bindRenderbuffer(int target, int renderbuffer) {
        boundRenderbufferId = renderbuffer;
    }

    @Override
    public void renderbufferStorage(int target, int internalformat, int width, int height) {
        texStorageImpl(s(), boundRenderbufferId, GL11.GL_TEXTURE_2D, internalformat, width, height, 1, 1);
    }

    private boolean warnedMSAARenderbuffer = false;
    private boolean warnedSplitStencilAttachment = false;

    @Override
    public void renderbufferStorageMultisample(int target, int samples, int internalformat, int width, int height) {
        if (samples > 1 && !warnedMSAARenderbuffer) {
            warnedMSAARenderbuffer = true;
            LOG.warn("SDL backend: MSAA renderbuffer requested (samples={}) but unsupported; falling back to 1-sample.", samples);
        }
        renderbufferStorage(target, internalformat, width, height);
    }

    @Override
    public void framebufferRenderbuffer(int target, int attachment, int renderbuffertarget, int renderbuffer) {
        framebufferTexture2D(target, attachment, GL11.GL_TEXTURE_2D, renderbuffer, 0);
    }

    @Override
    public void clearBufferData(int target, int internalformat, int format, int type, ByteBuffer data) {
        final int glId = getBoundBuffer(target);
        if (glId == 0) return;
        final long size = resourceManager.getBufferSize(glId);
        if (size <= 0) return;
        clearBufferSubData(target, internalformat, 0L, size, format, type, data);
    }

    private final class DeferredCopyOp implements BiConsumer<PersistentMapping, PersistentMapping> {
        long readOffset, size, dstHandle, writeOffset, seq;
        @Override
        public void accept(PersistentMapping src, PersistentMapping dst) {
            noteTransferUse(s(), dstHandle);
            enqueueUpload(TransferThread.StagingReadUpload.acquire(src.staging, src.stagingIndex(readOffset), size, dstHandle, writeOffset, seq));
            if (dst != null) PersistentBufferSync.mirrorPersistentCopy(src, readOffset, dst, writeOffset, size);
        }
    }
}
