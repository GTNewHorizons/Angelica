package com.gtnewhorizons.angelica.api.window;

/** Shows textures in one window. Call from the render thread. */
public interface WindowSurface extends AutoCloseable {

    /** @return The width of the window in pixels. */
    int width();

    /** @return The height of the window in pixels. */
    int height();

    /** Keeps the frame rate below the display's refresh rate and avoids tearing where the renderer can. On by default. */
    void setVsync(boolean vsync);

    /** 0 means no limit and is the default. */
    void setMaxFps(int fps);

    /** @return Whether the window can show a new picture. Only draw into the texture while this is true. */
    boolean isReady();

    /** Shows a GL_RGBA8 texture, stretched to the window. Alpha is ignored. Does nothing if {@link #isReady()} is false. */
    void present(int texture, int width, int height);

    /** Call before SDL_DestroyWindow. */
    @Override
    void close();
}
