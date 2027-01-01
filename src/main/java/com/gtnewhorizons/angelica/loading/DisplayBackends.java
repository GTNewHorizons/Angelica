package com.gtnewhorizons.angelica.loading;

import com.gtnewhorizons.angelica.glsm.backend.BackendOptions;
import com.gtnewhorizons.angelica.glsm.backend.DeviceRequests;
import com.gtnewhorizons.angelica.sdlgpu.SDLGPUGate;
import com.gtnewhorizons.angelica.vulkan.VulkanGate;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.util.Objects;
import java.util.function.BooleanSupplier;
import java.util.function.Predicate;
import java.util.function.Supplier;

public final class DisplayBackends {

    private DisplayBackends() {}

    public static boolean vulkan() {
        return BackendOptions.vulkanRequested() && VulkanGate.isAvailable();
    }

    public static boolean sdlGpu() {
        return BackendOptions.sdlGpuRequested() && SDLGPUGate.isSDLGPUAvailable();
    }

    public static boolean takeWindow(Supplier<Object> pixelFormat) {
        DeviceRequests.close();
        if (vulkan() && offer(LogManager.getLogger("Angelica/Vulkan"), "Vulkan", sdlGpu() ? "SDL GPU" : "OpenGL", VulkanGate::probe, VulkanGate::createDisplay, VulkanGate::fallBack, pixelFormat)) return true;
        if (BackendOptions.vulkanRequested()) DeviceRequests.refuseAll(Objects.requireNonNullElse(VulkanGate.problem(), "Vulkan could not start, see the log"));
        return sdlGpu() && offer(LogManager.getLogger("Angelica/SDLGPU"), "SDL GPU", "OpenGL", SDLGPUGate::isDeviceReady, format -> SDLGPUGate.createSDLGPUDisplay(format, null), SDLGPUGate::fallBackToGL, pixelFormat);
    }

    static boolean offer(Logger log, String name, String next, BooleanSupplier ready, Predicate<Object> create, Runnable fallBack, Supplier<Object> pixelFormat) {
        if (!ready.getAsBoolean()) {
            log.warn("No usable " + name + " device; creating an " + next + " window instead");
            return false;
        }
        if (create.test(pixelFormat.get())) {
            log.info("Created " + name + " window");
            return true;
        }
        log.warn(name + " could not take the window; falling back to " + next);
        fallBack.run();
        return false;
    }
}
