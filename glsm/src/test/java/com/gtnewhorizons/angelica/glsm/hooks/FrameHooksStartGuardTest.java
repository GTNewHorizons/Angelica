package com.gtnewhorizons.angelica.glsm.hooks;

import com.gtnewhorizons.angelica.glsm.GLCoreTest;
import com.gtnewhorizons.angelica.glsm.testutil.Reflect;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;

import static com.gtnewhorizons.angelica.glsm.backend.BackendStartGuard.VULKAN;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

@GLCoreTest
class FrameHooksStartGuardTest {

    @TempDir Path dir;

    private boolean gameLoopStarted;

    @BeforeEach
    void startWithVulkan() {
        gameLoopStarted = Reflect.getStatic(FrameHooks.class, "gameLoopStarted");
        Reflect.setStatic(FrameHooks.class, "gameLoopStarted", false);
        VULKAN.beginUntilFirstScreen(dir.toFile(), true, false);
        VULKAN.arm();
    }

    @AfterEach
    void restore() {
        FrameHooks.frameEnd();
        VULKAN.beginUntilFirstScreen(dir.toFile(), false, false);
        Reflect.setStatic(FrameHooks.class, "gameLoopStarted", gameLoopStarted);
    }

    private boolean startCounts() {
        return Files.exists(dir.resolve("vulkan-starting"));
    }

    @Test
    void aStartCountsUntilTheFirstFrameOfTheGameLoopIsPresented() {
        FrameHooks.frameEnd();
        FrameHooks.frameBegin();
        assertTrue(startCounts(), "after the loading screen");

        FrameHooks.bootstrapFirstFrame();
        FrameHooks.frameEnd();
        assertTrue(startCounts(), "before the first present");

        FrameHooks.frameBegin();
        assertFalse(startCounts(), "after the first present");
    }
}
