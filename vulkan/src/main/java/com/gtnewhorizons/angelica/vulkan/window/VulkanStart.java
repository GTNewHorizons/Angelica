package com.gtnewhorizons.angelica.vulkan.window;

import com.gtnewhorizons.angelica.config.SystemProperties;
import com.gtnewhorizons.angelica.glsm.backend.BackendManager;
import com.gtnewhorizons.angelica.glsm.backend.BackendStartGuard;
import com.gtnewhorizons.angelica.glsm.backend.DeviceRequests;
import com.gtnewhorizons.angelica.glsm.backend.RenderBackend;
import com.gtnewhorizons.angelica.gpu.display.DisplayBridge;
import com.gtnewhorizons.angelica.gpu.display.WindowTakeover;
import com.gtnewhorizons.angelica.vulkan.device.VulkanDevice;
import com.gtnewhorizons.angelica.vulkan.device.VulkanInstance;
import com.gtnewhorizons.angelica.vulkan.device.VulkanProbe;
import com.gtnewhorizons.angelica.vulkan.device.VulkanUnavailableException;
import com.gtnewhorizons.angelica.vulkan.gl.VulkanCapabilityNames;
import com.gtnewhorizons.angelica.vulkan.gl.VulkanLWJGLService;
import com.gtnewhorizons.angelica.vulkan.gl.VulkanRenderBackend;
import com.gtnewhorizons.angelica.vulkan.gl.VulkanSession;
import com.gtnewhorizons.angelica.vulkan.present.PresentLimits;
import lombok.Getter;
import lombok.experimental.Accessors;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.jetbrains.annotations.Nullable;
import org.lwjgl.sdl.SDLProperties;
import org.lwjgl.sdl.SDLVideo;
import org.lwjglx.Sys;
import org.lwjglx.opengl.Display;
import org.lwjglx.opengl.PixelFormat;

import me.eigenraven.lwjgl3ify.api.GLCapabilitiesOverride;
import me.eigenraven.lwjgl3ify.client.MainThreadExec;

import java.util.Set;

@Accessors(fluent = true)
public final class VulkanStart {

    private static final String LOGGER = "Angelica/Vulkan";
    private static final Logger LOG = LogManager.getLogger(LOGGER);

    private static final String RESTART = " Please start the game again. If this repeats, set renderBackend to OPENGL in config/angelica-modules.cfg, or start with -D" + SystemProperties.KEY_USE_VULKAN + "=false.";
    private static final String NO_WAY_BACK = "Vulkan has the game's window, but the game could not start on it, and it is too late to change to another renderer." + RESTART;
    private static final String DRIVER_HANGS = "The Vulkan driver does not answer, so the game's window cannot be given to another renderer." + RESTART;

    private static final String WINDOW_STAYS = "Vulkan did not shut down, so the game's window and the Vulkan instance stay until the process ends";

    private final WindowTakeover takeover = new WindowTakeover(LOGGER, "Vulkan", VulkanStart::requestVulkan, this::take);
    private final Set<StartStage> failing;

    private @Nullable VulkanInstance instance;
    private @Nullable VulkanDevice device;
    private @Nullable VulkanSession session;
    @Getter private @Nullable String problem;
    private boolean backendChosen;

    public VulkanStart() {
        this(Set.of());
    }

    VulkanStart(Set<StartStage> failing) {
        this.failing = failing;
    }

    public boolean probe() {
        try {
            Sys.initialize();
            BackendStartGuard.VULKAN.arm();
            MainThreadExec.runOnMainThread(this::createDevice);
            return true;
        } catch (VulkanUnavailableException e) {
            problem = e.getMessage();
            LOG.warn("Vulkan cannot be used: {}", problem);
        } catch (Throwable t) {
            LOG.error("The Vulkan device could not be created", t);
        }
        BackendStartGuard.VULKAN.disarm();
        return false;
    }

    private void createDevice() {
        failWhenAsked(StartStage.PROBE);
        final VulkanProbe.Result found = VulkanProbe.run(VulkanInstance.Loader.SDL, DeviceRequests.close());
        try {
            failWhenAsked(StartStage.DEVICE);
            device = VulkanDevice.create(found.instance(), found.physicalDevice(), found.caps());
        } finally {
            if (device == null) found.instance().destroy();
        }
        instance = found.instance();
    }

    private void failWhenAsked(StartStage stage) {
        if (failing.contains(stage)) throw new IllegalStateException("simulated failure: " + stage);
    }

    private static void requestVulkan(int windowProperties) {
        Sys.checkSdl(SDLProperties.SDL_SetBooleanProperty(windowProperties, SDLVideo.SDL_PROP_WINDOW_CREATE_VULKAN_BOOLEAN, true));
    }

    private void take(long window) {
        if (backendChosen) {
            LOG.error("A second window was created while Vulkan is running; nothing will be drawn to it");
            return;
        }
        session = VulkanSession.engage(instance, device, PresentLimits.GAME);
        failWhenAsked(StartStage.SURFACE);
        session.openWindow(new Lwjgl3ifyWindow(window), window);
        GLCapabilitiesOverride.set(VulkanCapabilityNames.ALL);
        VulkanLWJGLService.bind();
        failWhenAsked(StartStage.SWAPCHAIN);

        backendChosen = true;
        final RenderBackend chosen = BackendManager.RENDER_BACKEND;
        if (!(chosen instanceof VulkanRenderBackend)) throw new IllegalStateException("the chosen backend is " + chosen.getName());
    }

    public boolean createWindow(Object format) {
        Throwable failure = null;
        try {
            if (takeover.createWindow((PixelFormat) format, null) && backendChosen) return true;
        } catch (Throwable t) {
            failure = t;
        }
        if (backendChosen) throw new IllegalStateException(NO_WAY_BACK, failure);
        if (failure != null) LOG.error("The window for Vulkan could not be created", failure);
        return false;
    }

    public void fallBack() {
        if (backendChosen) throw new IllegalStateException(NO_WAY_BACK);
        VulkanLWJGLService.unbind();
        takeover.fallBack(this::destroyVulkan);
        GLCapabilitiesOverride.set(Set.of());
        BackendStartGuard.VULKAN.disarm();
    }

    private void destroyVulkan() {
        if (!endSession()) throw new IllegalStateException(DRIVER_HANGS);
        MainThreadExec.runOnMainThread(this::destroyInstance);
        // lwjgl3ify leaves a half created window open when its creation fails
        if (!Display.isCreated() && Display.getWindow() != 0L) Display.destroy();
    }

    private boolean endSession() {
        if (session == null) return true;
        if (!session.shutdown()) return false;
        session = null;
        device = null;
        return true;
    }

    private void destroyInstance() {
        if (device != null) device.destroy();
        device = null;
        if (instance != null) instance.destroy();
        instance = null;
    }

    public void installDrawable() {
        DisplayBridge.installDisplayDrawable(new VulkanDrawable(session));
    }

    public boolean shutdown() {
        try {
            if (endSession()) {
                MainThreadExec.runOnMainThread(this::destroyInstance);
                return true;
            }
            LOG.error(WINDOW_STAYS);
        } catch (Throwable t) {
            LOG.error(WINDOW_STAYS, t);
        }
        return false;
    }
}
