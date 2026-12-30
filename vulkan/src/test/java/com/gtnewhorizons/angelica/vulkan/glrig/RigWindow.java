package com.gtnewhorizons.angelica.vulkan.glrig;

import com.gtnewhorizons.angelica.glsm.backend.MainThreadPump;
import com.gtnewhorizons.angelica.vulkan.gl.GameWindow;
import org.lwjgl.opengl.Display;
import org.lwjgl.sdl.SDLError;
import org.lwjgl.sdl.SDLEvents;
import org.lwjgl.sdl.SDLVideo;

import java.util.concurrent.Executor;
import java.util.concurrent.LinkedBlockingQueue;

import static org.junit.jupiter.api.Assertions.assertNotEquals;

final class RigWindow implements GameWindow {

    static final boolean WANTED = Boolean.getBoolean("angelica.vulkan.rig.window");

    final long handle;
    private final Thread owner = Thread.currentThread();
    private final LinkedBlockingQueue<Runnable> tasks = new LinkedBlockingQueue<>();
    private volatile int width = GlRig.SIZE;
    private volatile int height = GlRig.SIZE;
    volatile boolean broken;
    volatile int brokenTasks;
    private boolean inTask;
    private final MainThreadPump pump = new MainThreadPump(Runnable::run, () -> true, this::pump, () -> {});

    RigWindow() {
        handle = SDLVideo.SDL_CreateWindow("vk-gl-rig", 320, 240, SDLVideo.SDL_WINDOW_VULKAN | SDLVideo.SDL_WINDOW_RESIZABLE);
        assertNotEquals(0L, handle, () -> "SDL_CreateWindow failed: " + SDLError.SDL_GetError());
        SDLEvents.SDL_PumpEvents();
    }

    void size(int width, int height) {
        this.width = width;
        this.height = height;
    }

    private void run(Runnable task) {
        inTask = true;
        try {
            task.run();
        } finally {
            inTask = false;
        }
    }

    @Override
    public Object drawable() {
        return Display.getDrawable();
    }

    @Override
    public int width() {
        if (broken && Thread.currentThread() == owner && inTask) {
            brokenTasks++;
            throw new IllegalStateException("the window is broken");
        }
        return width;
    }

    @Override
    public int height() {
        return height;
    }

    @Override
    public Executor thread() {
        return task -> {
            if (Thread.currentThread() == owner) run(task);
            else tasks.add(task);
        };
    }

    @Override
    public void pumpMessages() {
        pump.pumpMessages();
    }

    private void pump() {
        SDLEvents.SDL_PumpEvents();
        for (Runnable task; (task = tasks.poll()) != null; ) {
            run(task);
        }
    }

    void destroy() {
        SDLVideo.SDL_DestroyWindow(handle);
        SDLEvents.SDL_PumpEvents();
    }
}
