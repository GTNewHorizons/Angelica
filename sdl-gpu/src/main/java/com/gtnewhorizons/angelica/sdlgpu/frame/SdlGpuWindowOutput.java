package com.gtnewhorizons.angelica.sdlgpu.frame;

import com.gtnewhorizons.angelica.glsm.backend.WindowOutput;
import com.gtnewhorizons.angelica.gpu.GpuDeviceLostError;
import com.gtnewhorizons.angelica.sdlgpu.device.Device;
import com.gtnewhorizons.angelica.sdlgpu.device.Submits;
import com.gtnewhorizons.angelica.sdlgpu.resource.ResourceManager;
import com.gtnewhorizons.angelica.sdlgpu.resource.ResourceManager.TextureMeta;
import com.gtnewhorizons.retrofuturabootstrap.MainStartOnFirstThread;
import it.unimi.dsi.fastutil.longs.LongArrayFIFOQueue;
import me.eigenraven.lwjgl3ify.client.MainThreadExec;
import org.lwjgl.opengl.GL11;
import org.lwjgl.sdl.SDLError;

import java.util.List;

import static org.lwjgl.sdl.SDLGPU.*;
import static org.lwjgl.sdl.SDLSurface.SDL_FLIP_VERTICAL;

public final class SdlGpuWindowOutput implements WindowOutput {

    static final int FLIP_MODE = SDL_FLIP_VERTICAL;

    private final Device device;
    private final FrameManager frameManager;
    private final ResourceManager resourceManager;
    private final List<SdlGpuWindowOutput> open;
    private final long window;
    private final Runnable blitTask = this::blit;
    private final LongArrayFIFOQueue presentFences = new LongArrayFIFOQueue();

    private boolean waitsForDisplay;
    private boolean waitsForSubmit;
    private volatile long source;
    private int width;
    private int height;

    public SdlGpuWindowOutput(Device device, FrameManager frameManager, ResourceManager resourceManager, List<SdlGpuWindowOutput> open, long window) {
        this.device = device;
        this.frameManager = frameManager;
        this.resourceManager = resourceManager;
        this.open = open;
        this.window = window;
        MainThreadExec.runOnMainThread(this::claim);
        open.add(this);
    }

    private void claim() {
        // SDL reports success on Vulkan even without a swapchain
        if (!SDL_ClaimWindowForGPUDevice(device.getDevice(), window) || SDL_GetGPUSwapchainTextureFormat(device.getDevice(), window) == SDL_GPU_TEXTUREFORMAT_INVALID) {
            throw new IllegalStateException("SDL GPU cannot draw to the window: " + SDLError.SDL_GetError());
        }
    }

    @Override
    public boolean setVsync(boolean vsync) {
        MainThreadExec.runOnMainThread(() -> { waitsForDisplay = vsync ? use(SDL_GPU_PRESENTMODE_VSYNC) : !use(SDL_GPU_PRESENTMODE_MAILBOX) && !use(SDL_GPU_PRESENTMODE_IMMEDIATE); });
        return waitsForDisplay;
    }

    private boolean use(int presentMode) {
        return Submits.setSwapchainParameters(device.getDevice(), window, SDL_GPU_SWAPCHAINCOMPOSITION_SDR, presentMode);
    }

    @Override
    public boolean busy() {
        if (device.isLost()) throw new GpuDeviceLostError("present to an extra window", "see the log above");
        return source != 0L;
    }

    @Override
    public void present(int texture, int width, int height, int windowWidth, int windowHeight) {
        final TextureMeta meta = resourceManager.getTextureMeta(texture);
        if (meta == null || meta.glFormat() != GL11.GL_RGBA8 || meta.width() < width || meta.height() < height) return;
        source = resourceManager.holdTexture(texture);
        waitsForSubmit = source != 0L;
        this.width = width;
        this.height = height;
    }

    public void frameSubmitted() {
        if (!waitsForSubmit) return;
        waitsForSubmit = false;
        MainStartOnFirstThread.instance().execute(blitTask);
    }

    private void blit() {
        try {
            frameManager.blitToWindow(window, presentFences, null, source, width, height, FLIP_MODE);
        } finally {
            resourceManager.unholdTexture(source);
            source = 0L;
        }
    }

    @Override
    public void close() {
        open.remove(this);
        if (waitsForSubmit) resourceManager.unholdTexture(source);
        MainThreadExec.runOnMainThread(this::release);
    }

    private void release() {
        Submits.releaseWindow(device.getDevice(), window);
        while (!presentFences.isEmpty()) Submits.releaseFence(device.getDevice(), presentFences.dequeueLong());
    }
}
