package com.gtnewhorizons.angelica.api.window;

import com.gtnewhorizons.angelica.glsm.GLStateManager;
import com.gtnewhorizons.angelica.glsm.backend.RenderBackend;
import com.gtnewhorizons.angelica.rendering.ExtraWindow;

/** Shows GL textures in windows that a mod creates with SDL_CreateWindow. Works with every renderer. Call from the render thread. */
public final class WindowSurfaces {

    private WindowSurfaces() {}

    /** @return Whether extra windows work. They need lwjgl3ify 3 or newer. */
    public static boolean isSupported() {
        return GLStateManager.extraWindowFlags() != RenderBackend.NO_EXTRA_WINDOWS;
    }

    /** @return The flags SDL_CreateWindow needs for the current renderer. Add your own to them. */
    public static long windowFlags() {
        return GLStateManager.extraWindowFlags();
    }

    /**
     * The caller creates and destroys the window on SDL's main thread.
     *
     * @throws IllegalStateException If the renderer cannot use the window.
     */
    public static WindowSurface open(long sdlWindow) {
        return ExtraWindow.open(sdlWindow);
    }
}
