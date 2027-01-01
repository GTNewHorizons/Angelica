package com.gtnewhorizons.angelica.sdlgpu.device;

import com.gtnewhorizons.angelica.config.SystemProperties;
import com.gtnewhorizons.angelica.glsm.backend.BackendOptions;
import com.gtnewhorizons.angelica.glsm.backend.MacVulkanDriver;
import com.gtnewhorizons.angelica.glsm.backend.VSyncMode;
import com.gtnewhorizons.angelica.glsm.backend.RenderBackend;
import com.gtnewhorizons.angelica.gpu.GpuDeviceLostError;
import com.gtnewhorizons.angelica.sdlgpu.compute.ImageAtomicsProbe;
import com.gtnewhorizons.angelica.sdlgpu.rt.VkRt;
import com.gtnewhorizons.angelica.sdlgpu.util.SdlDebugMessages;
import it.unimi.dsi.fastutil.longs.Long2BooleanOpenHashMap;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.lwjgl.sdl.SDLError;
import org.lwjgl.sdl.SDLLog;
import org.lwjgl.sdl.SDLProperties;
import org.lwjgl.sdl.SDLStdinc;
import org.lwjgl.sdl.SDL_DisplayMode;
import org.lwjgl.sdl.SDL_GPUVulkanOptions;
import org.lwjgl.sdl.SDL_LogOutputFunction;
import org.lwjgl.sdl.SDLVersion;
import org.lwjgl.sdl.SDLVulkan;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.system.MemoryUtil;
import org.lwjgl.system.Platform;
import org.lwjglx.opengl.Display;

import java.nio.ByteBuffer;
import java.nio.IntBuffer;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.Supplier;

import static org.lwjgl.sdl.SDLGPU.*;
import static org.lwjgl.sdl.SDLHints.SDL_HINT_VULKAN_LIBRARY;
import static org.lwjgl.sdl.SDLHints.SDL_SetHint;
import static org.lwjgl.sdl.SDLVideo.*;
import static org.lwjgl.system.MemoryUtil.memUTF8;

public final class Device {
    private static final Logger LOG = LogManager.getLogger("Angelica-SDLGPU");

    private static final int FRAMES_IN_FLIGHT = Math.min(Math.max(SystemProperties.SDL_FRAMES_IN_FLIGHT, 1), RenderBackend.MAX_FRAMES_IN_FLIGHT);

    public static int framesInFlight() { return FRAMES_IN_FLIGHT; }

    private static final int REQUESTED_SHADER_FORMATS = SDL_GPU_SHADERFORMAT_SPIRV | SDL_GPU_SHADERFORMAT_MSL | SDL_GPU_SHADERFORMAT_DXBC | SDL_GPU_SHADERFORMAT_DXIL;

    private static final long STORAGE_LIMIT_TIMEOUT_NANOS = TimeUnit.SECONDS.toNanos(5);

    private static final int VK_FEATURES_SIZEOF = 55 * 4;
    private static final int VK_FEATURE_VERTEX_PIPELINE_STORES_AND_ATOMICS = 25 * 4;
    private static final int VK_FEATURE_FRAGMENT_STORES_AND_ATOMICS = 26 * 4;
    private static final int VK_FEATURE_SHADER_STORAGE_IMAGE_WRITE_WITHOUT_FORMAT = 32 * 4;
    private static final int VK_API_VERSION_1_0 = 1 << 22;

    private long device;
    private boolean claimed;
    private boolean clipDistance = true;
    private int supportedShaderFormats;
    private String driverName;
    private boolean fencePollEnabled;
    private boolean fenceQueryInverted;
    private boolean mipBlitChain;
    private int defaultMslVersion;
    private CompletableFuture<Long> storageLimitProbe;
    private long storageLimitDeadline;
    private ImageAtomicsProbe imageAtomicsProbe;
    private final Long2BooleanOpenHashMap imageAtomicsBySize = new Long2BooleanOpenHashMap();
    private final FenceReleaser fenceReleaser = new FenceReleaser(fence -> device == 0 || FenceWait.isSignaled(this, fence), fence -> { if (device != 0) Submits.releaseFence(device, fence); });
    private String deviceName;
    private String driverVersion;
    private String driverInfo;
    private VSyncMode vsyncMode = VSyncMode.ON;
    private volatile Thread windowThread;
    private SDL_LogOutputFunction logCallback; // prevent GC

    private volatile boolean lost;
    private volatile Supplier<String> lossDiagnostics = () -> "";

    public boolean isLost() { return lost; }

    public void setLossDiagnostics(Supplier<String> diagnostics) { this.lossDiagnostics = diagnostics; }

    public static boolean isDeviceLossError(String sdlError) {
        if (sdlError == null) return false;
        return sdlError.contains("DEVICE_LOST") || sdlError.contains("DEVICE_REMOVED") || sdlError.contains("DEVICE_RESET");
    }

    public void reportGpuFailure(String operation) {
        if (lost) return;
        final String err = SDLError.SDL_GetError();
        if (!isDeviceLossError(err)) {
            LOG.error("{}: {}", operation, err);
            return;
        }
        lost = true;
        LOG.error("GPU DEVICE LOST during {}: {}", operation, err);
        LOG.error("  gpu={} driver={} {} sdl={}", deviceName, driverName, driverVersion, SDLVersion.SDL_GetVersion());
        for (final String line : lossDiagnostics.get().split("\n")) {
            LOG.error("  {}", line);
        }
        throw new GpuDeviceLostError(operation, err);
    }

    static String[] driverCandidates(String requested, Platform platform) {
        final String[] platformOrder = switch (platform) {
            case MACOSX -> new String[] { "metal", "vulkan" };
            case WINDOWS -> new String[] { "vulkan", "direct3d12" };
            default -> new String[] { "vulkan" };
        };
        if (requested.isEmpty()) return platformOrder;
        final List<String> candidates = new ArrayList<>(platformOrder.length + 1);
        candidates.add(requested);
        for (final String driver : platformOrder) {
            if (!driver.equalsIgnoreCase(requested)) candidates.add(driver);
        }
        return candidates.toArray(new String[0]);
    }

    private record Attempt(boolean vulkanFeatures, boolean clipDistance) {}

    private static List<Attempt> attempts(boolean vulkan, boolean requestClipDistance) {
        if (!vulkan) return List.of(new Attempt(false, requestClipDistance));
        if (!requestClipDistance) return List.of(new Attempt(true, false), new Attempt(false, false));
        return List.of(new Attempt(true, true), new Attempt(true, false), new Attempt(false, true), new Attempt(false, false));
    }

    private static String describe(Attempt attempt) {
        return (attempt.vulkanFeatures() ? "vertexPipelineStoresAndAtomics, fragmentStoresAndAtomics, shaderStorageImageWriteWithoutFormat" : "no opt-in features") + (attempt.clipDistance() ? " + shaderClipDistance" : " without shaderClipDistance");
    }

    static boolean isVulkan(String driverName) {
        return "vulkan".equalsIgnoreCase(driverName);
    }

    static boolean isMetal(String driverName) {
        return "metal".equalsIgnoreCase(driverName);
    }

    static boolean isD3D12(String driverName) {
        return "direct3d12".equalsIgnoreCase(driverName);
    }

    static boolean metalNeedsNewerSdl(String driverName, int sdlVersion) {
        return isMetal(driverName) && sdlVersion < SDLVersion.SDL_VERSIONNUM(3, 4, 6);
    }

    // SDL < 3.4.18 Metal clears a fence's command buffer on any release without holding the submit lock.
    static boolean metalNeedsFenceWorkaround(String driverName, int sdlVersion) {
        return isMetal(driverName) && sdlVersion < SDLVersion.SDL_VERSIONNUM(3, 4, 18);
    }

    // SDL Vulkan mipgen blits 0-extent levels and never halves 3D depth.
    static boolean vulkanNeedsMipBlitChain(String driverName, int sdlVersion) {
        return isVulkan(driverName);
    }

    public boolean createDevice() {
        return createDevice(!SystemProperties.EMULATE_CLIP_DISTANCES);
    }

    boolean createDevice(boolean requestClipDistance) {
        if (device != 0) return true;

        installLogCallback();

        final int ver = SDLVersion.SDL_GetVersion();
        LOG.info("SDL runtime version {}.{}.{} (raw {})", SDLVersion.SDL_VERSIONNUM_MAJOR(ver), SDLVersion.SDL_VERSIONNUM_MINOR(ver), SDLVersion.SDL_VERSIONNUM_MICRO(ver), ver);

        final String requestedDriver = BackendOptions.sdlGpuDriver();
        final String[] candidates = driverCandidates(requestedDriver, Platform.get());
        if (!requestedDriver.isEmpty()) {
            LOG.info("SDL GPU driver requested: '{}'", requestedDriver);
        }

        final boolean gpuDebug = SystemProperties.LWJGL_DEBUG || SystemProperties.SDL_GPU_DEBUG;
        device = createGPUDevice(gpuDebug, candidates, requestClipDistance);
        if (device == 0 && VideoDriverRecovery.shouldRetryOnX11(SDL_GetCurrentVideoDriver(), vulkanLoaderAvailable(), System.getenv("DISPLAY"))) {
            device = VideoDriverRecovery.retryUnderX11(() -> createGPUDevice(gpuDebug, candidates, requestClipDistance));
        }
        if (device == 0) {
            logDeviceCreationFailure(REQUESTED_SHADER_FORMATS);
            return false;
        }

        driverName = SDL_GetGPUDeviceDriver(device);
        supportedShaderFormats = SDL_GetGPUShaderFormats(device);

        final int props = SDL_GetGPUDeviceProperties(device);
        deviceName = SDLProperties.SDL_GetStringProperty(props, SDL_PROP_GPU_DEVICE_NAME_STRING, "Unknown GPU");
        driverVersion = SDLProperties.SDL_GetStringProperty(props, SDL_PROP_GPU_DEVICE_DRIVER_VERSION_STRING, "");
        driverInfo = SDLProperties.SDL_GetStringProperty(props, SDL_PROP_GPU_DEVICE_DRIVER_INFO_STRING, "");

        LOG.info("SDL GPU device created: gpu={}, driver={} {}, video={}, formats=0x{}, debug={}, requestedDriver={}", deviceName, driverName, driverVersion, SDL_GetCurrentVideoDriver(), Integer.toHexString(supportedShaderFormats), gpuDebug, requestedDriver);

        if (metalNeedsNewerSdl(driverName, ver)) {
            LOG.error("SDL GPU on Metal requires SDL 3.4.6 or newer (have {}.{}.{}); falling back to OpenGL", SDLVersion.SDL_VERSIONNUM_MAJOR(ver), SDLVersion.SDL_VERSIONNUM_MINOR(ver), SDLVersion.SDL_VERSIONNUM_MICRO(ver));
            destroyDevice();
            return false;
        }

        probeFences(ver);
        startStorageLimitProbe();
        readMetalLanguageVersion();
        LOG.info("Precise vertex positions: {}", BackendOptions.precisePosition() ? "on" : "off");

        return true;
    }

    private void startStorageLimitProbe() {
        storageLimitDeadline = System.nanoTime() + STORAGE_LIMIT_TIMEOUT_NANOS;
        storageLimitProbe = CompletableFuture.supplyAsync(() -> StorageLimitProbe.probe(driverName, deviceName), Device::runOnProbeThread).exceptionally(e -> {
            LOG.warn("Storage buffer limit: probe failed; using {} bytes", StorageLimitProbe.FALLBACK_BYTES, e);
            return StorageLimitProbe.FALLBACK_BYTES;
        });
    }

    private static void runOnProbeThread(Runnable probe) {
        final Thread thread = new Thread(probe, "Angelica-SDLGPU-StorageLimit");
        thread.setDaemon(true);
        thread.start();
    }

    public boolean storageLimitProbeFinished() {
        final CompletableFuture<Long> probe = storageLimitProbe;
        if (probe == null || probe.isDone()) return true;
        try {
            probe.get(storageLimitDeadline - System.nanoTime(), TimeUnit.NANOSECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (ExecutionException | TimeoutException e) {
            return probe.isDone();
        }
        return probe.isDone();
    }

    private void readMetalLanguageVersion() {
        if (!isMetal(driverName)) return;
        defaultMslVersion = ImageAtomicsProbe.defaultMslVersion();
        if (metalTextureAtomics()) {
            LOG.info("Metal image atomics: MSL 3.1 available, checked per image size");
        } else {
            LOG.info("Metal image atomics: unavailable, this Java runtime compiles Metal shaders as MSL {}.{} and they need 3.1. A runtime built with the macOS 14 SDK or newer enables them.", defaultMslVersion >>> 16, defaultMslVersion & 0xFFFF);
        }
    }

    public boolean metalTextureAtomics() {
        return defaultMslVersion >= ImageAtomicsProbe.MTL_LANGUAGE_VERSION_3_1;
    }

    public boolean supportsImageAtomics(int width, int height, int depth) {
        if (!metalTextureAtomics() || width <= 0 || height <= 0 || depth > 1) return false;
        final long key = (long) width << 32 | height;
        if (imageAtomicsBySize.containsKey(key)) return imageAtomicsBySize.get(key);
        if (imageAtomicsProbe == null) imageAtomicsProbe = new ImageAtomicsProbe(device);
        final boolean ok = imageAtomicsProbe.run(width, height);
        if (ok) LOG.info("Metal image atomics on {}x{}: ok", width, height);
        imageAtomicsBySize.put(key, ok);
        return ok;
    }

    private void probeFences(int ver) {
        fencePollEnabled = FenceWait.pollEnabled(driverName, ver);
        final boolean expectInverted = isMetal(driverName) && ver == SDLVersion.SDL_VERSIONNUM(3, 4, 14);
        fenceQueryInverted = FenceProbe.queryInverted(device, driverName, expectInverted);
        Submits.setFenceWorkaround(metalNeedsFenceWorkaround(driverName, ver));
        mipBlitChain = vulkanNeedsMipBlitChain(driverName, ver);
        LOG.info("SDL {}.{}.{} driver={} fenceQueryInverted={} fencePoll={} fenceWorkaround={} mipBlitChain={}", SDLVersion.SDL_VERSIONNUM_MAJOR(ver), SDLVersion.SDL_VERSIONNUM_MINOR(ver), SDLVersion.SDL_VERSIONNUM_MICRO(ver), driverName, fenceQueryInverted, fencePollEnabled, Submits.fenceWorkaround(), mipBlitChain);
        if (fenceQueryInverted != expectInverted) {
            LOG.warn("Fence query probe disagrees with the SDL version table: inverted={}, expected {}", fenceQueryInverted, expectInverted);
        }
    }

    private static void useMacVulkanDriver() {
        final MacVulkanDriver.Located vk = MacVulkanDriver.locate();
        if (vk.source() == MacVulkanDriver.Source.NONE) return;
        switch (vk.source()) {
            case ENV -> LOG.info("Vulkan library from {}: {}", MacVulkanDriver.ENV_VULKAN_LIBRARY, vk.library());
            case JAR, SYSTEM -> {
                final String icd = MacVulkanDriver.icdToExport(vk);
                if (icd != null) SDLStdinc.SDL_setenv_unsafe("VK_DRIVER_FILES", icd, 1);
                if (SDL_SetHint(SDL_HINT_VULKAN_LIBRARY, vk.library())) {
                    LOG.info("Vulkan driver: {} ({}): {}", vk.driver(), vk.source(), vk.library());
                } else {
                    LOG.warn("Could not point SDL at {} {}: {}", vk.driver(), vk.library(), SDLError.SDL_GetError());
                }
            }
        }
    }

    private long createGPUDevice(boolean gpuDebug, String[] candidates, boolean requestClipDistance) {
        final boolean macos = Platform.get() == Platform.MACOSX;
        for (final String driver : candidates) {
            final boolean macVulkan = macos && isVulkan(driver);
            if (macVulkan) useMacVulkanDriver();
            long dev = 0;
            boolean clip = false;
            final List<Attempt> attempts = attempts(isVulkan(driver), requestClipDistance);
            for (int i = 0; i < attempts.size() && dev == 0; i++) {
                final Attempt attempt = attempts.get(i);
                dev = createWithProperties(gpuDebug, driver, attempt);
                clip = attempt.clipDistance();
                if (dev == 0 && i + 1 < attempts.size()) {
                    final Attempt next = attempts.get(i + 1);
                    LOG.info("SDL GPU Vulkan device creation failed with {} ({}); retrying with {}{}", describe(attempt), SDLError.SDL_GetError(), describe(next), attempt.clipDistance() && !next.clipDistance() ? ", clip distances will be emulated" : "");
                }
            }
            if (dev != 0) {
                clipDistance = clip;
                return dev;
            }
            LOG.warn("Failed to create a '{}' SDL GPU device: {}", driver, SDLError.SDL_GetError());
            if (macVulkan && MacVulkanDriver.locate().source() == MacVulkanDriver.Source.NONE) {
                LOG.warn("Vulkan on macOS needs KosmicKrisp (macOS 26+, Apple Silicon) or MoltenVK. Add {} or {} to the mods folder, or install the Vulkan SDK.",
                    MacVulkanDriver.Driver.KOSMICKRISP.jarName, MacVulkanDriver.Driver.MOLTENVK.jarName);
            }
        }
        return 0;
    }

    private static long createWithProperties(boolean gpuDebug, String driver, Attempt attempt) {
        final int props = SDLProperties.SDL_CreateProperties();
        try {
            SDLProperties.SDL_SetBooleanProperty(props, SDL_PROP_GPU_DEVICE_CREATE_SHADERS_SPIRV_BOOLEAN, (REQUESTED_SHADER_FORMATS & SDL_GPU_SHADERFORMAT_SPIRV) != 0);
            SDLProperties.SDL_SetBooleanProperty(props, SDL_PROP_GPU_DEVICE_CREATE_SHADERS_DXBC_BOOLEAN, (REQUESTED_SHADER_FORMATS & SDL_GPU_SHADERFORMAT_DXBC) != 0);
            SDLProperties.SDL_SetBooleanProperty(props, SDL_PROP_GPU_DEVICE_CREATE_SHADERS_DXIL_BOOLEAN, (REQUESTED_SHADER_FORMATS & SDL_GPU_SHADERFORMAT_DXIL) != 0);
            SDLProperties.SDL_SetBooleanProperty(props, SDL_PROP_GPU_DEVICE_CREATE_SHADERS_MSL_BOOLEAN, (REQUESTED_SHADER_FORMATS & SDL_GPU_SHADERFORMAT_MSL) != 0);
            SDLProperties.SDL_SetBooleanProperty(props, SDL_PROP_GPU_DEVICE_CREATE_DEBUGMODE_BOOLEAN, gpuDebug);
            SDLProperties.SDL_SetStringProperty(props, SDL_PROP_GPU_DEVICE_CREATE_NAME_STRING, driver);
            SDLProperties.SDL_SetBooleanProperty(props, SDL_PROP_GPU_DEVICE_CREATE_FEATURE_CLIP_DISTANCE_BOOLEAN, attempt.clipDistance());
            return VkRt.createDevice(props, driver, attempt.vulkanFeatures(), () -> createPlain(props, attempt));
        } finally {
            SDLProperties.SDL_DestroyProperties(props);
        }
    }

    private static long createPlain(int props, Attempt attempt) {
        if (!attempt.vulkanFeatures()) return SDL_CreateGPUDeviceWithProperties(props);
        try (MemoryStack stack = MemoryStack.stackPush()) {
            final ByteBuffer features = stack.calloc(VK_FEATURES_SIZEOF);
            features.putInt(VK_FEATURE_VERTEX_PIPELINE_STORES_AND_ATOMICS, 1);
            features.putInt(VK_FEATURE_FRAGMENT_STORES_AND_ATOMICS, 1);
            features.putInt(VK_FEATURE_SHADER_STORAGE_IMAGE_WRITE_WITHOUT_FORMAT, 1);
            final SDL_GPUVulkanOptions options = SDL_GPUVulkanOptions.calloc(stack).vulkan_api_version(VK_API_VERSION_1_0).vulkan_10_physical_device_features(MemoryUtil.memAddress(features));
            SDLProperties.SDL_SetPointerProperty(props, SDL_PROP_GPU_DEVICE_CREATE_VULKAN_OPTIONS_POINTER, options.address());
            return SDL_CreateGPUDeviceWithProperties(props);
        }
    }

    public void claimWindow(long window) {
        if (device == 0) {
            throw new IllegalStateException("SDL GPU device not created");
        }

        if (window == 0) {
            throw new RuntimeException("SDL window not available for GPU device claim");
        }

        if (!storageLimitProbeFinished()) {
            throw new RuntimeException("Storage buffer limit probe is stuck in the driver");
        }

        if (!SDL_ClaimWindowForGPUDevice(device, window)) {
            throw new RuntimeException("Failed to claim window for SDL GPU device: " + SDLError.SDL_GetError());
        }
        claimed = true;
        windowThread = Thread.currentThread();

        if (!SDL_SetGPUAllowedFramesInFlight(device, FRAMES_IN_FLIGHT)) {
            LOG.warn("SDL_SetGPUAllowedFramesInFlight({}) failed: {}", FRAMES_IN_FLIGHT, SDLError.SDL_GetError());
        } else {
            LOG.info("SDL frames-in-flight set to {}", FRAMES_IN_FLIGHT);
        }

        logWindowDiagnostics(window);
        LOG.info("SDL GPU device claimed window successfully");
    }

    private static boolean vulkanLoaderAvailable() {
        if (Platform.get() == Platform.MACOSX) return false;
        if (!SDLVulkan.SDL_Vulkan_LoadLibrary((CharSequence) null)) return false;
        SDLVulkan.SDL_Vulkan_UnloadLibrary();
        return true;
    }

    private static void logDeviceCreationFailure(int requestedFormats) {
        final StringBuilder drivers = new StringBuilder();
        final int n = SDL_GetNumGPUDrivers();
        for (int i = 0; i < n; i++) {
            if (i > 0) drivers.append(", ");
            drivers.append(SDL_GetGPUDriver(i));
        }
        final String videoDriver = SDL_GetCurrentVideoDriver();
        LOG.error("SDL GPU device creation failed. platform={}, videoDriver={}, requestedShaderFormats=0x{}, compiledGpuDrivers=[{}]", Platform.get(), videoDriver, Integer.toHexString(requestedFormats), drivers);

        if (Platform.get() != Platform.MACOSX) {
            if (SDLVulkan.SDL_Vulkan_LoadLibrary((CharSequence) null)) {
                SDLVulkan.SDL_Vulkan_UnloadLibrary();
                LOG.error("A Vulkan loader is present, so no GPU met SDL's requirements");
            } else {
                LOG.error("No usable Vulkan loader: {}", SDLError.SDL_GetError());
                if (!"x11".equalsIgnoreCase(videoDriver)) {
                    LOG.error("Retrying under SDL_VIDEODRIVER=x11 did not help either.");
                }
            }
        }
        LOG.error("Continuing on OpenGL. Set Video Settings > Renderer > Backend to OpenGL, or -D{}=false, to skip this probe entirely.", SystemProperties.KEY_USE_SDL_GPU);
    }

    public void destroyDevice() {
        if (device == 0) return;
        VkRt.deviceDestroying();
        if (!storageLimitProbeFinished()) {
            LOG.error("Leaking the SDL GPU device: its storage buffer limit probe is stuck in the driver");
        } else {
            if (claimed) {
                final long window = Display.getWindow();
                if (window != 0) SDL_ReleaseWindowFromGPUDevice(device, window);
            }
            fenceReleaser.releaseAll();
            if (imageAtomicsProbe != null) imageAtomicsProbe.release();
            SDL_DestroyGPUDevice(device);
        }
        claimed = false;
        imageAtomicsProbe = null;
        device = 0;
        driverName = null;
        fencePollEnabled = false;
        fenceQueryInverted = false;
        defaultMslVersion = 0;
        storageLimitProbe = null;
        imageAtomicsBySize.clear();
        deviceName = null;
        driverVersion = null;
        driverInfo = null;
        supportedShaderFormats = 0;
        clipDistance = true;
    }

    private void logWindowDiagnostics(long window) {
        final long flags = SDL_GetWindowFlags(window);
        final boolean hasMetal = (flags & SDL_WINDOW_METAL) != 0;
        final boolean hasVulkan = (flags & SDL_WINDOW_VULKAN) != 0;
        final boolean hasOpenGL = (flags & SDL_WINDOW_OPENGL) != 0;
        try (MemoryStack stack = MemoryStack.stackPush()) {
            final IntBuffer pW = stack.ints(0);
            final IntBuffer pH = stack.ints(0);
            SDL_GetWindowSize(window, pW, pH);
            final int wPoints = pW.get(0);
            final int hPoints = pH.get(0);
            pW.put(0, 0);
            pH.put(0, 0);
            SDL_GetWindowSizeInPixels(window, pW, pH);
            final int wPix = pW.get(0);
            final int hPix = pH.get(0);
            final int swapFmt = SDL_GetGPUSwapchainTextureFormat(device, window);
            LOG.info("SDL window flags=0x{} (metal={}, vulkan={}, opengl={}) size points={}x{} pixels={}x{} swapchainFormat=0x{}",
                Long.toHexString(flags), hasMetal, hasVulkan, hasOpenGL, wPoints, hPoints, wPix, hPix, Integer.toHexString(swapFmt));
        }
    }

    public int[] getMaxDesktopSizePixels() {
        int maxW = 0;
        int maxH = 0;
        final IntBuffer displays = SDL_GetDisplays();
        if (displays == null) return new int[]{0, 0};
        try {
            for (int i = 0; i < displays.remaining(); i++) {
                final SDL_DisplayMode mode = SDL_GetDesktopDisplayMode(displays.get(displays.position() + i));
                if (mode == null) continue;
                maxW = Math.max(maxW, Math.round(mode.w() * mode.pixel_density()));
                maxH = Math.max(maxH, Math.round(mode.h() * mode.pixel_density()));
            }
        } finally {
            SDLStdinc.nSDL_free(MemoryUtil.memAddress(displays));
        }
        return new int[]{maxW, maxH};
    }

    public void shutdown() {
        if (device != 0) {
            destroyDevice();
            LOG.info("SDL GPU device destroyed");
        }
    }

    public long getDevice() {
        return device;
    }

    public boolean hasClipDistance() {
        return clipDistance;
    }

    public String getDriverName() {
        return driverName;
    }

    public boolean isMetal() {
        return isMetal(driverName);
    }

    public boolean isVulkan() {
        return isVulkan(driverName);
    }

    public boolean needsMipBlitChain() {
        return mipBlitChain;
    }

    public boolean isD3D12() {
        return isD3D12(driverName);
    }

    public long storageBufferLimit() {
        final CompletableFuture<Long> probe = storageLimitProbe;
        return probe == null ? StorageLimitProbe.FALLBACK_BYTES : probe.join();
    }

    public boolean isFencePollEnabled() {
        return fencePollEnabled;
    }

    public boolean isFenceQueryInverted() {
        return fenceQueryInverted;
    }

    public FenceReleaser fenceReleaser() {
        return fenceReleaser;
    }

    public Thread getWindowThread() {
        return windowThread;
    }

    public String getDeviceName() {
        return deviceName;
    }

    public String getDriverVersion() {
        return driverVersion;
    }

    public String getDriverInfo() {
        return driverInfo;
    }

    public boolean supportsSpirv() {
        return (supportedShaderFormats & SDL_GPU_SHADERFORMAT_SPIRV) != 0;
    }

    public boolean supportsMsl() {
        return (supportedShaderFormats & SDL_GPU_SHADERFORMAT_MSL) != 0;
    }

    public boolean supportsDxil() {
        return (supportedShaderFormats & SDL_GPU_SHADERFORMAT_DXIL) != 0;
    }

    public boolean supportsDxbc() {
        return (supportedShaderFormats & SDL_GPU_SHADERFORMAT_DXBC) != 0;
    }

    private static final List<VSyncMode> ON_ORDER = List.of(VSyncMode.ON);
    private static final List<VSyncMode> OFF_ORDER = List.of(VSyncMode.OFF, VSyncMode.ON);
    private static final List<VSyncMode> MAILBOX_ORDER = List.of(VSyncMode.MAILBOX, VSyncMode.ON);

    private static List<VSyncMode> presentModeOrder(VSyncMode preferred) {
        return switch (preferred) {
            case MAILBOX -> MAILBOX_ORDER;
            case OFF -> OFF_ORDER;
            default -> ON_ORDER;
        };
    }

    public VSyncMode chooseVSyncMode(VSyncMode preferred) {
        for (VSyncMode candidate : presentModeOrder(preferred)) {
            if (supportsVSyncMode(candidate)) return candidate;
        }
        return vsyncMode;
    }

    public VSyncMode applyVSync(VSyncMode preferred) {
        if (device == 0 || !claimed) return vsyncMode;
        final long window = Display.getWindow();
        final List<VSyncMode> order = presentModeOrder(preferred);
        for (VSyncMode candidate : order) {
            final int sdlMode = toSdl(candidate);
            if (!SDL_WindowSupportsGPUPresentMode(device, window, sdlMode)) continue;
            if (!Submits.setSwapchainParameters(device, window, SDL_GPU_SWAPCHAINCOMPOSITION_SDR, sdlMode)) {
                LOG.warn("Failed to set present mode {}: {}", candidate, SDLError.SDL_GetError());
                continue;
            }
            if (candidate != order.get(0)) {
                LOG.warn("Present mode {} is not supported by this window; using {} instead", order.get(0), candidate);
            }
            vsyncMode = candidate;
            LOG.info("SDL present mode {} (preferred={}), refresh {}Hz, {}, video={}, framesInFlight={}, supported: vsync={} immediate={} mailbox={}",
                candidate, preferred, RenderBackend.hzFromPeriod(getDisplayRefreshPeriodNanos()),
                (SDL_GetWindowFlags(window) & SDL_WINDOW_FULLSCREEN) != 0 ? "fullscreen" : "windowed",
                SDL_GetCurrentVideoDriver(), FRAMES_IN_FLIGHT,
                supportsVSyncMode(VSyncMode.ON), supportsVSyncMode(VSyncMode.OFF), supportsVSyncMode(VSyncMode.MAILBOX));
            return candidate;
        }
        LOG.warn("No usable present mode for preference {}; keeping {}", preferred, vsyncMode);
        return vsyncMode;
    }

    public boolean supportsVSyncMode(VSyncMode mode) {
        return device != 0 && claimed && SDL_WindowSupportsGPUPresentMode(device, Display.getWindow(), toSdl(mode));
    }

    public long getClaimedWindow() {
        return device != 0 && claimed ? Display.getWindow() : 0L;
    }

    public boolean wasWindowResized() {
        return getClaimedWindow() != 0L && Display.wasResized();
    }

    public long getWindowSizeInPixels() {
        final long window = getClaimedWindow();
        if (window == 0) return 0L;
        try (MemoryStack stack = MemoryStack.stackPush()) {
            final IntBuffer w = stack.mallocInt(1);
            final IntBuffer h = stack.mallocInt(1);
            SDL_GetWindowSizeInPixels(window, w, h);
            return ((long) w.get(0) << 32) | (h.get(0) & 0xFFFFFFFFL);
        }
    }

    private static int toSdl(VSyncMode mode) {
        return switch (mode) {
            case OFF -> SDL_GPU_PRESENTMODE_IMMEDIATE;
            case MAILBOX -> SDL_GPU_PRESENTMODE_MAILBOX;
            default -> SDL_GPU_PRESENTMODE_VSYNC;
        };
    }

    public long getDisplayRefreshPeriodNanos() {
        final long window = Display.getWindow();
        final int displayId = window == 0 ? SDL_GetPrimaryDisplay() : SDL_GetDisplayForWindow(window);
        if (displayId == 0) return 0L;
        final SDL_DisplayMode mode = SDL_GetCurrentDisplayMode(displayId);
        if (mode == null) return 0L;
        return RenderBackend.periodFromRational(mode.refresh_rate_numerator(), mode.refresh_rate_denominator(), mode.refresh_rate());
    }

    public int getSwapchainTextureFormat() {
        final long window = Display.getWindow();
        return SDL_GetGPUSwapchainTextureFormat(device, window);
    }

    private void installLogCallback() {
        if (logCallback != null) return;
        logCallback = SDL_LogOutputFunction.create((userdata, category, priority, message) -> {
            if (lost) return;
            final String msg = memUTF8(message);
            switch (priority) {
                case SDLLog.SDL_LOG_PRIORITY_ERROR, SDLLog.SDL_LOG_PRIORITY_CRITICAL -> LOG.error("[SDL] {}", msg);
                case SDLLog.SDL_LOG_PRIORITY_WARN -> LOG.warn("[SDL] {}", msg);
                case SDLLog.SDL_LOG_PRIORITY_INFO -> LOG.info("[SDL] {}", msg);
                default -> LOG.debug("[SDL] {}", msg);
            }
            SdlDebugMessages.onSdlMessage(priority, message);
        });
        SDLLog.SDL_SetLogOutputFunction(logCallback, 0);
        SDLLog.SDL_SetLogPriorities(SDLLog.SDL_LOG_PRIORITY_VERBOSE);
    }
}
