package com.gtnewhorizons.angelica.glsm.backend;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class BackendStartGuardTest {

    private static final BackendStartGuard SDL = BackendStartGuard.SDL_GPU;
    private static final BackendStartGuard VULKAN = BackendStartGuard.VULKAN;

    @TempDir
    Path dir;

    private boolean boot() {
        return boot(1);
    }

    private boolean boot(int revision) {
        return SDL.beginUntilVerified(dir.toFile(), true, false, revision, "");
    }

    private boolean bootVulkan() {
        return VULKAN.beginUntilFirstScreen(dir.toFile(), true, false);
    }

    private String content(String file) throws IOException {
        final Path path = dir.resolve(file);
        return Files.isRegularFile(path) ? new String(Files.readAllBytes(path), StandardCharsets.UTF_8) : null;
    }

    private File marker() {
        return dir.resolve("sdlgpu-starting").toFile();
    }

    @Test
    void bootsThatReachTheBackendNeverCountAsStrikes() {
        for (int i = 0; i < BackendStartGuard.STRIKE_LIMIT; i++) {
            assertFalse(boot());
            SDL.arm();
            SDL.disarm();
        }
        assertFalse(boot());
    }

    @Test
    void thirdDeathInTheDeviceWindowResets() {
        for (int i = 0; i < BackendStartGuard.STRIKE_LIMIT; i++) {
            assertFalse(boot());
            SDL.arm();
        }
        assertTrue(boot());
        assertTrue(SDL.tripped());
        assertFalse(marker().exists());
    }

    @Test
    void latchStopsArmingUntilTheRequirementsRevisionChanges() {
        assertFalse(boot());
        SDL.arm();
        SDL.disarm();
        SDL.latch();
        assertFalse(boot());
        SDL.arm();
        assertFalse(marker().exists());

        assertFalse(boot(2));
        SDL.arm();
        assertTrue(marker().isFile());
    }

    @Test
    void verifiedUserStallingThreeTimesTripsOnTheNextBoot() {
        assertFalse(boot());
        SDL.arm();
        SDL.latch();
        for (int i = 0; i < BackendStartGuard.STRIKE_LIMIT; i++) {
            assertFalse(boot());
            SDL.arm();
            SDL.strike();
            SDL.latch();
            SDL.disarm();
        }
        assertTrue(boot());
        assertTrue(SDL.tripped());
    }

    @Test
    void forcedBootNeverWritesTheMarker() {
        assertFalse(SDL.beginUntilVerified(dir.toFile(), true, true, 1, ""));
        SDL.arm();
        SDL.strike();
        assertFalse(marker().exists());
    }

    @Test
    void sdlGpuKeepsTheFilesPlayersHave() throws IOException {
        assertFalse(SDL.beginUntilVerified(dir.toFile(), true, false, 2, "vulkan"));
        SDL.arm();
        assertEquals("1", content("sdlgpu-starting"));
        SDL.disarm();
        SDL.latch();
        assertNull(content("sdlgpu-starting"));
        assertEquals("2/vulkan", content("sdlgpu-verified"));
    }

    @Test
    void aVerifiedSdlGpuDoesNotCoverVulkan() throws IOException {
        assertFalse(boot());
        SDL.arm();
        SDL.disarm();
        SDL.latch();
        assertFalse(bootVulkan());
        VULKAN.arm();
        assertEquals("1", content("vulkan-starting"));
        assertNull(content("vulkan-verified"));
    }

    @Test
    void failedVulkanStartsDoNotCountForSdlGpu() throws IOException {
        for (int i = 0; i < BackendStartGuard.STRIKE_LIMIT; i++) {
            assertFalse(boot());
            assertFalse(bootVulkan());
            VULKAN.arm();
        }
        assertFalse(boot());
        assertFalse(SDL.tripped());
        assertTrue(bootVulkan());
        assertNull(content("sdlgpu-starting"));
    }

    @Test
    void aGoodVulkanStartResetsTheCountAndTheNextOneCountsAgain() throws IOException {
        for (int i = 1; i < BackendStartGuard.STRIKE_LIMIT; i++) {
            assertFalse(bootVulkan());
            VULKAN.arm();
        }
        assertFalse(bootVulkan());
        VULKAN.arm();
        VULKAN.latch();
        assertNull(content("vulkan-starting"));
        for (int i = 1; i <= BackendStartGuard.STRIKE_LIMIT; i++) {
            assertFalse(bootVulkan());
            VULKAN.arm();
            assertEquals(Integer.toString(i), content("vulkan-starting"));
        }
        assertTrue(bootVulkan());
    }
}
