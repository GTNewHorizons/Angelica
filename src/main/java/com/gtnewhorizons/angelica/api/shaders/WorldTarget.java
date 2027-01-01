package com.gtnewhorizons.angelica.api.shaders;

import com.gtnewhorizon.gtnhlib.client.renderer.TessellatorManager;

/**
 * Keep a bound post-processing target at world entry without a shader pack.
 * A resize, replacement of the main framebuffer or a different draw binding cancels the override for that pass.
 */
public record WorldTarget(int mainFramebuffer, int drawFramebuffer, int width, int height) {
    private static WorldTarget current;

    public static WorldTarget current() { return current; }

    /** Restore the returned target in finally. Angelica never binds or owns the supplied framebuffer. */
    public static WorldTarget set(WorldTarget target) {
        if (!TessellatorManager.isOnMainThread()) throw new IllegalStateException("World target is render thread only");
        final WorldTarget previous = current;
        current = target;
        return previous;
    }

    public boolean matches(int main, int draw, int w, int h) {
        return mainFramebuffer == main && drawFramebuffer == draw && width == w && height == h;
    }
}
