package com.gtnewhorizons.angelica.rendering;

import com.gtnewhorizons.angelica.api.window.WindowSurface;
import com.gtnewhorizons.angelica.glsm.GLStateManager;
import com.gtnewhorizons.angelica.glsm.backend.WindowOutput;
import com.gtnewhorizons.angelica.lwjgl3.SdlWindowState;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;

public final class ExtraWindow implements WindowSurface {

    private static final int FALLBACK_REFRESH_HZ = 60;
    private static final long NANOS_PER_SECOND = TimeUnit.SECONDS.toNanos(1);

    private static final List<ExtraWindow> OPEN = new ArrayList<>();

    private final SdlWindowState state;
    private WindowOutput output;
    private boolean vsync = true;
    private boolean waitsForDisplay = true;
    private int maxFps;
    private long lastFrameNanos = System.nanoTime() - NANOS_PER_SECOND;

    ExtraWindow(SdlWindowState state, WindowOutput output) {
        this.state = state;
        this.output = output;
        OPEN.add(this);
    }

    public static WindowSurface open(long sdlWindow) {
        return new ExtraWindow(new SdlWindowState(sdlWindow), GLStateManager.openExtraWindow(sdlWindow));
    }

    public static void closeAll() {
        while (!OPEN.isEmpty()) OPEN.getLast().close();
    }

    @Override
    public int width() {
        return state.width;
    }

    @Override
    public int height() {
        return state.height;
    }

    @Override
    public void setVsync(boolean vsync) {
        if (output == null || vsync == this.vsync) return;
        this.vsync = vsync;
        waitsForDisplay = output.setVsync(vsync);
    }

    @Override
    public void setMaxFps(int fps) {
        maxFps = fps;
    }

    @Override
    public boolean isReady() {
        if (output == null) return false;
        state.poll();
        return state.visible && System.nanoTime() - lastFrameNanos >= frameNanos(maxFps, waitsForDisplay, state.refreshHz) && !output.busy();
    }

    @Override
    public void present(int texture, int width, int height) {
        final int windowWidth = state.width;
        final int windowHeight = state.height;
        if (windowWidth == 0 || windowHeight == 0 || !isReady()) return;
        lastFrameNanos = frameStart(lastFrameNanos, System.nanoTime(), frameNanos(maxFps, waitsForDisplay, state.refreshHz));
        output.present(texture, width, height, windowWidth, windowHeight);
    }

    @Override
    public void close() {
        if (output == null) return;
        final WindowOutput closing = output;
        output = null;
        OPEN.remove(this);
        closing.close();
    }

    static long frameNanos(int maxFps, boolean waitsForDisplay, int refreshHz) {
        int fps = maxFps;
        if (waitsForDisplay) {
            final int displayFps = (refreshHz > 0 ? refreshHz : FALLBACK_REFRESH_HZ) - 1;
            fps = fps > 0 ? Math.min(fps, displayFps) : displayFps;
        }
        return fps > 0 ? NANOS_PER_SECOND / fps : 0L;
    }

    static long frameStart(long lastFrameNanos, long now, long frameNanos) {
        return now - lastFrameNanos < 2 * frameNanos ? lastFrameNanos + frameNanos : now;
    }
}
