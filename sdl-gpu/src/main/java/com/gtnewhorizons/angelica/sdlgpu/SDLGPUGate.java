package com.gtnewhorizons.angelica.sdlgpu;

import static org.lwjgl.sdl.SDLVideo.SDL_PROP_WINDOW_CREATE_METAL_BOOLEAN;

import com.gtnewhorizons.angelica.glsm.backend.BackendOptions;
import com.gtnewhorizons.angelica.glsm.backend.BackendManager;
import com.gtnewhorizons.angelica.glsm.backend.BackendStartGuard;
import com.gtnewhorizons.angelica.glsm.backend.RenderBackend;
import com.gtnewhorizons.angelica.glsm.loading.DependencyVerifier;
import com.gtnewhorizons.angelica.glsm.loading.DependencyVerifier.Check;
import com.gtnewhorizons.angelica.gpu.compat.Lwjgl3ifyChecks;
import com.gtnewhorizons.angelica.gpu.display.WindowTakeover;
import com.gtnewhorizons.angelica.sdlgpu.device.Device;
import com.gtnewhorizons.angelica.sdlgpu.rt.VkRt;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.lwjgl.sdl.SDLLog;
import org.lwjgl.sdl.SDLProperties;
import org.lwjgl.system.Platform;
import org.lwjglx.Sys;
import org.lwjglx.opengl.ContextAttribs;
import org.lwjglx.opengl.PixelFormat;

import me.eigenraven.lwjgl3ify.api.SwapchainInvalidatingChange;
import me.eigenraven.lwjgl3ify.client.MainThreadExec;

import java.nio.ByteBuffer;
import java.util.List;
import java.util.function.Consumer;

public final class SDLGPUGate {

    private static final String LOGGER = "Angelica/SDLGPU";
    private static final Logger LOG = LogManager.getLogger(LOGGER);

    private SDLGPUGate() {}

    private static Device device;

    private static volatile Boolean deviceReady;
    private static volatile boolean engaged;

    // Window: kept apart to let the gate initialize without LWJGL3
    private static final class Window {
        static final WindowTakeover TAKEOVER = new WindowTakeover(LOGGER, "SDL GPU", Platform.get() == Platform.MACOSX ? SDLGPUGate::requestMetal : null, SDLGPUGate::take);
    }

    public static void rememberIcons(ByteBuffer[] icons) {
        WindowTakeover.rememberIcons(icons);
    }

    public static synchronized Device device() {
        if (device == null) device = new Device();
        return device;
    }

    public static final int REQUIREMENTS_REVISION = 2;

    private static final List<Check> REQUIREMENTS = List.of(
        new Check("/org/lwjgl/sdl/SDLGPU.class", "no lwjgl-sdl on the classpath"),
        Lwjgl3ifyChecks.EVENTS,
        Lwjgl3ifyChecks.SHADERC,
        Lwjgl3ifyChecks.SPVC);

    private static final Check MISSING_REQUIREMENT = DependencyVerifier.firstMissing(SDLGPUGate.class, REQUIREMENTS);

    public static String missingRequirement() {
        return MISSING_REQUIREMENT == null ? null : MISSING_REQUIREMENT.errorMessage();
    }

    public static boolean isSDLGPUAvailable() {
        return MISSING_REQUIREMENT == null;
    }

    public static boolean isDeviceReady() {
        final Boolean ready = deviceReady;
        return ready != null ? ready : probe();
    }

    private static synchronized boolean probe() {
        if (deviceReady != null) return deviceReady;
        if (!BackendOptions.sdlGpuRequested() || !isSDLGPUAvailable()) {
            deviceReady = false;
            return false;
        }
        boolean ok;
        try {
            Sys.initialize();
            BackendStartGuard.SDL_GPU.arm();
            ok = MainThreadExec.runOnMainThread(device()::createDevice);
            if (ok) VkRt.deviceCreated(device().getDevice(), device().getDriverName(), device().getDeviceName());
        } catch (Throwable t) {
            LOG.error("SDL GPU device probe failed", t);
            ok = false;
        }
        if (!ok) {
            resetSdlLogging();
            BackendStartGuard.SDL_GPU.disarm();
        }
        deviceReady = ok;
        return ok;
    }

    public static boolean isEngaged() {
        return engaged;
    }

    public static boolean isActive() {
        if (!isSDLGPUAvailable()) return false;
        final RenderBackend rb = BackendManager.RENDER_BACKEND;
        return rb instanceof SDLGPURenderBackend;
    }

    public static void ensureDrawableInstalled() {
        if (!isActive()) return;
        SDLGPUDisplayBridge.ensureDrawableInstalled();
    }

    public static Consumer<SwapchainInvalidatingChange> sdlGpuPreSwapchainInvalidatingCallback() {
        return change -> BackendManager.RENDER_BACKEND.onPreSwapchainInvalidatingChange(change);
    }

    public static boolean createSDLGPUDisplay(Object format, Object attribs) {
        if (!isDeviceReady()) return false;
        return Window.TAKEOVER.createWindow((PixelFormat) format, (ContextAttribs) attribs) && engaged;
    }

    private static void requestMetal(int windowProperties) {
        Sys.checkSdl(SDLProperties.SDL_SetBooleanProperty(windowProperties, SDL_PROP_WINDOW_CREATE_METAL_BOOLEAN, true));
    }

    private static void take(long window) {
        device().claimWindow(window);
        engaged = true;
        SDLGPULWJGLService.bind();
        BackendManager.RENDER_BACKEND.onPostWindowCreate(window);
    }

    public static void fallBackToGL() {
        if (SDLGPULWJGLService.isConstructed()) {
            throw new IllegalStateException("Celeritas already selected the SDL GPU LWJGL service; falling back to OpenGL would leave it bound to a dead backend");
        }
        SDLGPULWJGLService.unbind();
        if (device().storageLimitProbeFinished()) BackendStartGuard.SDL_GPU.disarm();
        else BackendStartGuard.SDL_GPU.strike();
        engaged = false;
        deviceReady = false;

        Window.TAKEOVER.fallBack(() -> {
            device().destroyDevice();
            resetSdlLogging();
        });
    }

    private static void resetSdlLogging() {
        SDLLog.SDL_ResetLogPriorities();
    }
}
