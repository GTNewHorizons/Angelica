package com.gtnewhorizons.angelica.client.gui;

import com.gtnewhorizons.angelica.config.RenderBackendChoice;
import com.gtnewhorizons.angelica.glsm.backend.BackendOptions.Choice;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;

import java.io.IOException;
import java.io.InputStream;
import java.util.Arrays;
import java.util.Properties;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RendererOptionPagesTest {

    @ParameterizedTest
    @CsvSource(nullValues = "-", value = {
        "-,     -,     OPENGL,  OPENGL,  -",
        "-,     -,     SDL_GPU, SDL_GPU, -",
        "-,     -,     VULKAN,  VULKAN,  -",
        "true,  -,     OPENGL,  SDL_GPU, angelica.sdlgpu.enable",
        "false, -,     SDL_GPU, OPENGL,  angelica.sdlgpu.enable",
        "true,  -,     VULKAN,  VULKAN,  -",
        "false, -,     VULKAN,  VULKAN,  -",
        "-,     true,  OPENGL,  VULKAN,  angelica.vulkan.enable",
        "false, true,  SDL_GPU, VULKAN,  angelica.vulkan.enable",
        "-,     false, OPENGL,  OPENGL,  -",
        "-,     false, VULKAN,  SDL_GPU, -",
        "true,  false, OPENGL,  SDL_GPU, angelica.sdlgpu.enable",
        "false, false, VULKAN,  OPENGL,  angelica.sdlgpu.enable",
    })
    void theRowShowsWhatTheStartTriesFirstAndTheFlagThatDecidedIt(Boolean sdlGpuFlag, Boolean vulkanFlag, Choice config, Choice shown, String flag) {
        assertEquals(shown, RendererOptionPages.shownBackend(sdlGpuFlag, vulkanFlag, config));
        assertEquals(flag, RendererOptionPages.lockingFlag(sdlGpuFlag, vulkanFlag, config));
    }

    @ParameterizedTest
    @CsvSource(nullValues = "-", value = {
        "false, false, -,     OPENGL,  OPENGL",
        "true,  false, -,     OPENGL,  OPENGL SDL_GPU",
        "true,  true,  -,     OPENGL,  OPENGL SDL_GPU VULKAN",
        "false, true,  -,     OPENGL,  OPENGL VULKAN",
        "true,  true,  true,  VULKAN,  OPENGL SDL_GPU VULKAN",
        "true,  true,  false, OPENGL,  OPENGL SDL_GPU",
        "true,  true,  false, SDL_GPU, OPENGL SDL_GPU",
        "true,  false, -,     VULKAN,  OPENGL SDL_GPU VULKAN",
        "false, false, -,     VULKAN,  OPENGL VULKAN",
        "false, false, -,     SDL_GPU, OPENGL",
    })
    void vulkanIsOfferedWhenItCanBeOrIsChosen(boolean sdlAvailable, boolean vulkanAvailable, Boolean vulkanFlag, Choice shown, String offered) {
        final RenderBackendChoice[] expected = Arrays.stream(offered.split(" ")).map(RenderBackendChoice::valueOf).toArray(RenderBackendChoice[]::new);
        assertArrayEquals(expected, RendererOptionPages.offeredBackends(sdlAvailable, vulkanAvailable, vulkanFlag, shown));
    }

    @ParameterizedTest
    @CsvSource(nullValues = "-", value = {
        "OPENGL,  -,            false, false, false, false, active",
        "OPENGL,  -,            false, false, false, true,  forced",
        "SDL_GPU, -,            false, true,  false, true,  forced",
        "VULKAN,  -,            true,  false, false, true,  active",
        "VULKAN,  -,            true,  false, true,  false, forced",
        "VULKAN,  -,            false, true,  false, false, failed.vulkan",
        "SDL_GPU, -,            false, false, true,  false, failed",
        "OPENGL,  reset.vulkan, false, false, false, false, reset.vulkan",
        "SDL_GPU, reset.vulkan, false, true,  true,  false, forced",
        "VULKAN,  reset,        true,  false, true,  false, forced",
    })
    void theStatusDescribesTheShownBackend(Choice shown, String reset, boolean vulkanRuns, boolean sdlGpuRuns, boolean backendForced, boolean driverForced, String status) {
        final String prefix = "options.angelica.renderer.status.";
        assertEquals(prefix + status, RendererOptionPages.statusKey(shown, reset == null ? null : prefix + reset, vulkanRuns, sdlGpuRuns, backendForced, driverForced));
    }

    @ParameterizedTest
    @EnumSource(RenderBackendChoice.class)
    void everyBackendHasAName(RenderBackendChoice choice) throws IOException {
        final Properties lang = new Properties();
        try (InputStream in = getClass().getResourceAsStream("/assets/angelica/lang/en_US.lang")) {
            lang.load(in);
        }
        assertTrue(lang.containsKey(choice.getKey()), choice.getKey());
    }
}
