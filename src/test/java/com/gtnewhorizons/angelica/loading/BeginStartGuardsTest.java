package com.gtnewhorizons.angelica.loading;

import com.gtnewhorizons.angelica.config.AngelicaConfig;
import com.gtnewhorizons.angelica.config.RenderBackendChoice;
import com.gtnewhorizons.angelica.glsm.backend.BackendStartGuard;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class BeginStartGuardsTest {

    private final RenderBackendChoice before = AngelicaConfig.renderBackend;

    @TempDir
    Path dir;

    @AfterEach
    void restore() {
        AngelicaConfig.renderBackend = RenderBackendChoice.OPENGL;
        AngelicaClientTweaker.beginStartGuards(dir.toFile());
        AngelicaConfig.renderBackend = before;
    }

    private boolean begin(RenderBackendChoice configured) {
        AngelicaConfig.renderBackend = configured;
        return AngelicaClientTweaker.beginStartGuards(dir.toFile());
    }

    private boolean counted(String backend) {
        return Files.exists(dir.resolve(backend + "-starting"));
    }

    @Test
    void bothGuardsBeginWhenOneOfThemTrips() {
        for (int start = 0; start < 3; start++) {
            begin(RenderBackendChoice.VULKAN);
            BackendStartGuard.VULKAN.arm();
        }
        BackendStartGuard.SDL_GPU.beginUntilVerified(dir.toFile(), false, false, 0, "");
        assertTrue(begin(RenderBackendChoice.VULKAN));
        BackendStartGuard.SDL_GPU.arm();
        assertTrue(counted("sdlgpu"));
    }

    @Test
    void sdlGpuCountsAsTheBackendAfterVulkanToo() {
        for (RenderBackendChoice choice : RenderBackendChoice.values()) {
            begin(choice);
            BackendStartGuard.VULKAN.arm();
            BackendStartGuard.SDL_GPU.arm();
            assertEquals(choice == RenderBackendChoice.VULKAN, counted("vulkan"), choice.name());
            assertEquals(choice != RenderBackendChoice.OPENGL, counted("sdlgpu"), choice.name());
        }
    }
}
