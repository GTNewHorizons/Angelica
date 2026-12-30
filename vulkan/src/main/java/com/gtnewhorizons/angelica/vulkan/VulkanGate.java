package com.gtnewhorizons.angelica.vulkan;

import com.gtnewhorizons.angelica.glsm.backend.BackendManager;
import com.gtnewhorizons.angelica.glsm.loading.DependencyVerifier;
import com.gtnewhorizons.angelica.glsm.loading.DependencyVerifier.Check;
import com.gtnewhorizons.angelica.gpu.compat.Lwjgl3ifyChecks;
import com.gtnewhorizons.angelica.vulkan.gl.VulkanRenderBackend;
import com.gtnewhorizons.angelica.vulkan.window.VulkanBindings;
import com.gtnewhorizons.angelica.vulkan.window.VulkanStart;
import org.apache.logging.log4j.LogManager;

import java.util.List;

public final class VulkanGate {

    private static final List<Check> REQUIREMENTS = List.of(
        Lwjgl3ifyChecks.EVENTS,
        new Check("/org/lwjgl/sdl/SDLVulkan.class", "no lwjgl-sdl on the classpath"),
        new Check("/org/lwjgl/vulkan/VK10.class", "no Vulkan bindings, add angelica-lwjgl-vulkan to the mods folder"),
        new Check("/org/lwjgl/util/vma/Vma.class", "no VMA bindings, add angelica-lwjgl-vulkan to the mods folder"),
        Lwjgl3ifyChecks.SHADERC,
        Lwjgl3ifyChecks.SPVC);

    private static final String MISSING_REQUIREMENT = findMissing();

    private static String deviceProblem;

    private static final class Start {
        static final VulkanStart VULKAN = new VulkanStart();
    }

    private VulkanGate() {}

    private static String findMissing() {
        final Check missing = DependencyVerifier.firstMissing(VulkanGate.class, REQUIREMENTS);
        return missing != null ? missing.errorMessage() : VulkanBindings.problem();
    }

    public static String missingRequirement() {
        return MISSING_REQUIREMENT;
    }

    public static String problem() {
        return MISSING_REQUIREMENT != null ? MISSING_REQUIREMENT : deviceProblem;
    }

    public static boolean isAvailable() {
        return MISSING_REQUIREMENT == null;
    }

    public static boolean probe() {
        try {
            VulkanBindings.log();
            if (Start.VULKAN.probe()) return true;
            deviceProblem = Start.VULKAN.problem();
        } catch (Throwable t) {
            LogManager.getLogger("Angelica/Vulkan").error("Vulkan could not be probed", t);
        }
        return false;
    }

    public static boolean createDisplay(Object pixelFormat) {
        return Start.VULKAN.createWindow(pixelFormat);
    }

    public static void fallBack() {
        Start.VULKAN.fallBack();
    }

    public static boolean isActive() {
        return isAvailable() && BackendManager.RENDER_BACKEND instanceof VulkanRenderBackend;
    }

    public static void ensureDrawableInstalled() {
        if (isActive()) Start.VULKAN.installDrawable();
    }

    public static boolean shutdown() {
        return Start.VULKAN.shutdown();
    }
}
