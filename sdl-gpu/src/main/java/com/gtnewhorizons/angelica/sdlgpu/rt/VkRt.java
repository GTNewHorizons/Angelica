package com.gtnewhorizons.angelica.sdlgpu.rt;

import com.gtnewhorizons.angelica.glsm.rt.RayTracing;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.lwjgl.sdl.SDLError;
import org.lwjgl.sdl.SDLProperties;

import java.util.function.LongSupplier;

import static com.gtnewhorizons.angelica.glsm.rt.RayTracing.KEY;
import static org.lwjgl.sdl.SDLGPU.SDL_PROP_GPU_DEVICE_CREATE_VULKAN_OPTIONS_POINTER;
import static org.lwjgl.sdl.SDLHints.SDL_HINT_VULKAN_LIBRARY;
import static org.lwjgl.sdl.SDLHints.SDL_ResetHint;
import static org.lwjgl.sdl.SDLHints.SDL_SetHint;

/** angelica-lwjgl-vulkan is optional: no org.lwjgl.vulkan in here. */
public final class VkRt {
    static final Logger LOG = LogManager.getLogger("Angelica-VKRT");

    private static boolean armChecked;
    private static boolean armed;
    private static String shimPath;
    private static String problem;
    private static boolean deviceHasOptions;
    private static long devicesSeenBefore;
    private static volatile VkRtContext context;

    private VkRt() {}

    public static VkRtContext context() {
        return context;
    }

    public static long createDevice(int props, String driver, boolean storageWrites, LongSupplier plain) {
        if (!RayTracing.requested() || !"vulkan".equalsIgnoreCase(driver) || !arm()) return plain.getAsLong();

        long device;
        try {
            devicesSeenBefore = VkRtShim.devicesSeen();
            device = VkRtDeviceOptions.create(props, storageWrites);
        } catch (Throwable t) {
            armed = false;
            unavailable(t.toString());
            try {
                VkRtShim.setEnabled(false);
            } catch (Throwable ignored) {
                // the hint reset is enough
            }
            SDL_ResetHint(SDL_HINT_VULKAN_LIBRARY);
            SDLProperties.SDL_ClearProperty(props, SDL_PROP_GPU_DEVICE_CREATE_VULKAN_OPTIONS_POINTER);
            return plain.getAsLong();
        }
        if (device != 0) {
            deviceHasOptions = true;
            return device;
        }

        final String error = SDLError.SDL_GetError();
        VkRtShim.setEnabled(false);
        SDL_ResetHint(SDL_HINT_VULKAN_LIBRARY);
        device = plain.getAsLong();
        if (device != 0) {
            armed = false;
            unavailable("SDL found no Vulkan device for the ray query options (" + error + ")");
        } else {
            VkRtShim.setEnabled(true);
            SDL_SetHint(SDL_HINT_VULKAN_LIBRARY, shimPath);
        }
        return device;
    }

    private static synchronized boolean arm() {
        if (armChecked) return armed;
        armChecked = true;
        try {
            if (!VkRtShim.supported()) {
                unavailable("the Vulkan shim is only built for Linux and Windows x86_64");
            } else if (VkRt.class.getResource("/org/lwjgl/vulkan/VK10.class") == null) {
                unavailable("no Vulkan bindings, add angelica-lwjgl-vulkan to the mods folder");
            } else {
                final String path = VkRtShim.load(VkRtContext.realLoader());
                if (SDL_SetHint(SDL_HINT_VULKAN_LIBRARY, path)) {
                    shimPath = path;
                    armed = true;
                    LOG.debug("Vulkan shim armed: {}", path);
                } else {
                    unavailable("SDL refused the Vulkan library hint (is SDL_VULKAN_LIBRARY set?)");
                }
            }
        } catch (Throwable t) {
            unavailable(t.toString());
        }
        return armed;
    }

    private static void unavailable(String why) {
        problem = why;
        LOG.info("Ray tracing unavailable: {}", why);
    }

    public static void deviceCreated(long device, String driver, String gpu) {
        if (!RayTracing.requested()) return;
        if (!deviceHasOptions) {
            if (problem == null) problem = "the " + driver + " driver is in use, it needs vulkan";
            LOG.warn("Ray tracing requested (-D{}=true) but unavailable: {}. Continuing on plain SDL GPU.", KEY, problem);
            return;
        }
        try {
            final VkRtShim.Info info = VkRtShim.info();
            if (info.devicesSeen() == devicesSeenBefore) {
                problem = "SDL did not create its device through the shim, a Vulkan loader was already loaded";
                LOG.warn("No ray tracing: {}. Continuing on plain SDL GPU.", problem);
                return;
            }
            if (info.status() != VkRtShim.STATUS_ON) {
                problem = VkRtShim.describe(info.status());
                LOG.warn("No ray tracing on {}: {}. Continuing on plain SDL GPU.", gpu, problem);
                return;
            }
            final VkRtContext adopted = VkRtContext.adopt(info);
            LOG.info("Ray query device: gpu={}, queue family {}, {}, shim={}", gpu, adopted.queueFamily, adopted.ownQueue ? "own queue (index 1)" : "queue shared with SDL", shimPath);
            if (VkRtSelfTest.run(device, adopted).startsWith("PASS")) context = adopted;
        } catch (Throwable t) {
            LOG.error("self-test FAIL", t);
        }
    }

    public static void deviceDestroying() {
        context = null;
        deviceHasOptions = false;
    }
}
