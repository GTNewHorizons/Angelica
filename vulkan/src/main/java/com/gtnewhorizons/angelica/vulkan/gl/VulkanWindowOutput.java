package com.gtnewhorizons.angelica.vulkan.gl;

import com.gtnewhorizons.angelica.glsm.backend.VSyncMode;
import com.gtnewhorizons.angelica.glsm.backend.WindowOutput;
import com.gtnewhorizons.angelica.vulkan.device.VulkanSurface;
import com.gtnewhorizons.angelica.vulkan.frame.VersionUses;
import com.gtnewhorizons.angelica.vulkan.present.PresentLimits;
import com.gtnewhorizons.angelica.vulkan.present.PresentModes;
import com.gtnewhorizons.angelica.vulkan.present.SwapchainPresenter;
import com.gtnewhorizons.angelica.vulkan.resource.ImageVersion;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.jetbrains.annotations.Nullable;
import org.lwjgl.opengl.GL11;

import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.Executor;

final class VulkanWindowOutput implements WindowOutput {

    private static final Logger LOG = LogManager.getLogger("Angelica/Vulkan");

    private final VulkanSession session;
    private final Executor windowThread;
    private final VulkanSurface surface;
    private final SwapchainPresenter presenter;
    private final Runnable show = this::show;
    private volatile VSyncMode vsync = VSyncMode.ON;
    private @Nullable ImageVersion picture;
    private int width;
    private int height;
    private int windowWidth;
    private int windowHeight;
    private boolean waiting;
    private volatile boolean showing;
    private boolean closed;

    VulkanWindowOutput(VulkanSession session, long window) {
        this.session = session;
        windowThread = session.frames.gameWindow.thread();
        try {
            surface = CompletableFuture.supplyAsync(() -> VulkanSurface.create(session.instance, session.device.handle().getPhysicalDevice(), session.caps.graphicsFamily(), window), windowThread).join();
        } catch (CompletionException e) {
            throw new IllegalStateException("Vulkan cannot draw to the window: " + e.getCause().getMessage(), e.getCause());
        }
        presenter = SwapchainPresenter.create(session.device, session.recorders, surface, windowThread, new SwapchainPresenter.Host() {}, vsync, PresentLimits.GAME, 0L);
        session.extraWindows.add(this);
    }

    @Override
    public boolean busy() {
        return waiting || showing || presenter.isBusy();
    }

    @Override
    public void present(int texture, int width, int height, int windowWidth, int windowHeight) {
        final TextureObject t = session.textures.get(texture);
        final TextureObject.Level level = t == null || t.target != GL11.GL_TEXTURE_2D ? null : t.level(0, 0);
        if (level == null || level.image() == null || level.format().glFormat() != GL11.GL_RGBA8 || level.width() < width || level.height() < height) return;
        final ImageVersion before = picture;
        if (level.image() != before) {
            if (!VersionUses.pin(level.image())) return;
            picture = level.image();
            if (before != null) session.recorders.retireAfterSubmitted(() -> VersionUses.unpin(before));
        }
        this.width = width;
        this.height = height;
        this.windowWidth = windowWidth;
        this.windowHeight = windowHeight;
        waiting = true;
    }

    void frameSubmitted() {
        if (!waiting) return;
        waiting = false;
        showing = true;
        try {
            if (presenter.keepsSwapchain(windowWidth, windowHeight, vsync)) show();
            else windowThread.execute(show);
        } catch (RuntimeException e) {
            LOG.error("An extra window stays dark until it is opened again", e);
        }
    }

    private synchronized void show() {
        if (closed) return;
        presenter.present(picture.image(), 0L, width, height, vsync);
        showing = false;
    }

    @Override
    public boolean setVsync(boolean vsync) {
        this.vsync = vsync ? VSyncMode.ON : VSyncMode.OFF;
        return PresentModes.effective(this.vsync, surface::supportsPresentMode) == VSyncMode.ON;
    }

    @Override
    public void close() {
        synchronized (this) {
            closed = true;
        }
        if (!session.extraWindows.remove(this)) return;
        try {
            presenter.destroy();
        } catch (IllegalStateException e) {
            LOG.error("The swapchain of an extra window cannot be destroyed", e);
            session.extraWindows.add(this);
            return;
        }
        surface.destroy();
        if (picture != null) VersionUses.unpin(picture);
    }
}
