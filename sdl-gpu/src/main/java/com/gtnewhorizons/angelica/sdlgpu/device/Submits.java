package com.gtnewhorizons.angelica.sdlgpu.device;

import static org.lwjgl.sdl.SDLGPU.SDL_AcquireGPUCommandBuffer;
import static org.lwjgl.sdl.SDLGPU.SDL_ReleaseGPUFence;
import static org.lwjgl.sdl.SDLGPU.SDL_ReleaseWindowFromGPUDevice;
import static org.lwjgl.sdl.SDLGPU.SDL_SetGPUSwapchainParameters;
import static org.lwjgl.sdl.SDLGPU.SDL_SubmitGPUCommandBuffer;
import static org.lwjgl.sdl.SDLGPU.SDL_SubmitGPUCommandBufferAndAcquireFence;
import static org.lwjgl.sdl.SDLGPU.SDL_WaitForGPUIdle;

public final class Submits {
    private static final Object LOCK = new Object();
    private static volatile boolean fenceWorkaround;

    private Submits() {}

    static void setFenceWorkaround(boolean value) {
        fenceWorkaround = value;
    }

    public static boolean fenceWorkaround() {
        return fenceWorkaround;
    }

    public static boolean submit(long commandBuffer) {
        synchronized (LOCK) {
            return SDL_SubmitGPUCommandBuffer(commandBuffer);
        }
    }

    public static long submitAndAcquireFence(long commandBuffer) {
        synchronized (LOCK) {
            return SDL_SubmitGPUCommandBufferAndAcquireFence(commandBuffer);
        }
    }

    public static void releaseFence(long device, long fence) {
        if (!fenceWorkaround) {
            SDL_ReleaseGPUFence(device, fence);
            return;
        }
        synchronized (LOCK) {
            SDL_ReleaseGPUFence(device, fence);
        }
    }

    public static boolean waitIdle(long device) {
        if (!fenceWorkaround) return SDL_WaitForGPUIdle(device);
        synchronized (LOCK) {
            return SDL_WaitForGPUIdle(device);
        }
    }

    // Changing the mode or releasing a window waits for the GPU, which SDL on Metal can't do safely while another thread submits
    public static boolean setSwapchainParameters(long device, long window, int composition, int presentMode) {
        synchronized (LOCK) {
            return SDL_SetGPUSwapchainParameters(device, window, composition, presentMode);
        }
    }

    public static void releaseWindow(long device, long window) {
        synchronized (LOCK) {
            SDL_ReleaseWindowFromGPUDevice(device, window);
        }
    }

    public static boolean flushCompleted(long device) {
        final long cb = SDL_AcquireGPUCommandBuffer(device);
        return cb != 0 && submit(cb);
    }
}
