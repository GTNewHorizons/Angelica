package com.gtnewhorizons.angelica.sdlgpu.device;

import com.gtnewhorizons.angelica.glsm.testutil.Reflect;
import com.gtnewhorizons.angelica.sdlgpu.SdlTestRig;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ForkJoinPool;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.lwjgl.sdl.SDLGPU.SDL_DestroyGPUDevice;
import static org.lwjgl.sdl.SDLGPU.SDL_GetGPUDeviceProperties;
import static org.lwjgl.sdl.SDLGPU.SDL_PROP_GPU_DEVICE_NAME_STRING;
import static org.lwjgl.sdl.SDLProperties.SDL_GetStringProperty;

@Tag("sdl-gpu-device")
class DeviceLifecycleGpuTest {

    private Device device;

    @BeforeAll
    static void initSdl() {
        SdlTestRig.initSdlVideo();
    }

    @AfterEach
    void tearDown() {
        if (device != null) device.destroyDevice();
    }

    @Test
    void createsWithoutAWindowAndIsMemoized() {
        device = new Device();
        assertTrue(device.createDevice(), "no SDL GPU device on this machine");

        final long handle = device.getDevice();
        assertNotEquals(0L, handle);
        assertTrue(device.createDevice(), "second createDevice should be a no-op");
        assertEquals(handle, device.getDevice(), "createDevice must not replace a live device");
    }

    @Test
    void destroyIsIdempotentOnAnUnclaimedDevice() {
        device = new Device();
        assertTrue(device.createDevice(), "no SDL GPU device on this machine");

        device.destroyDevice();
        assertEquals(0L, device.getDevice());
        device.destroyDevice();
        assertEquals(0L, device.getDevice());
    }

    @Test
    void storageLimitProbeRunsWhileTheCommonPoolIsBlocked() throws Exception {
        final CountDownLatch release = new CountDownLatch(1);
        try {
            for (int i = 0; i < Math.max(1, ForkJoinPool.getCommonPoolParallelism()); i++) {
                ForkJoinPool.commonPool().execute(() -> {
                    try {
                        release.await();
                    } catch (InterruptedException e) {
                        throw new AssertionError(e);
                    }
                });
            }
            device = new Device();
            assertTrue(device.createDevice(), "no SDL GPU device on this machine");
            final CompletableFuture<Long> probe = Reflect.get(device, "storageLimitProbe");
            final long reported = Reflect.<Long>invokeStatic(StorageLimitProbe.class, "query", new Class<?>[] { String.class, String.class }, device.getDriverName(), device.getDeviceName());
            assertEquals(Math.min(reported, Integer.MAX_VALUE), probe.get(10, TimeUnit.SECONDS));
            assertEquals(Math.min(reported, Integer.MAX_VALUE), device.storageBufferLimit());
        } finally {
            release.countDown();
        }
    }

    @Test
    void stuckStorageLimitProbeRefusesTheClaimAndLeaksTheDevice() {
        device = new Device();
        assertTrue(device.createDevice(), "no SDL GPU device on this machine");
        device.storageBufferLimit();
        final long handle = device.getDevice();
        final int props = SDL_GetGPUDeviceProperties(handle);
        Reflect.set(device, "storageLimitProbe", new CompletableFuture<Long>());
        Reflect.set(device, "storageLimitDeadline", System.nanoTime());

        assertThrows(RuntimeException.class, () -> device.claimWindow(1L));
        device.destroyDevice();

        assertEquals(0L, device.getDevice());
        assertNotNull(SDL_GetStringProperty(props, SDL_PROP_GPU_DEVICE_NAME_STRING, null), "the stuck probe's device was destroyed");
        SDL_DestroyGPUDevice(handle);
    }

    @Test
    void createsVulkanDeviceWithoutClipDistance() {
        device = new Device();
        assertTrue(device.createDevice(false), "no SDL GPU device on this machine");
        Assumptions.assumeTrue(device.isVulkan(), "test needs the vulkan driver, got " + device.getDriverName());
        assertFalse(device.hasClipDistance());
    }
}
