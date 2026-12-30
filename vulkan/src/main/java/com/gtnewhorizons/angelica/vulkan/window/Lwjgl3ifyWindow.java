package com.gtnewhorizons.angelica.vulkan.window;

import com.gtnewhorizons.angelica.glsm.backend.MainThreadPump;
import com.gtnewhorizons.angelica.vulkan.gl.GameWindow;
import com.gtnewhorizons.retrofuturabootstrap.MainStartOnFirstThread;
import org.lwjgl.sdl.SDLVideo;
import org.lwjgl.system.MemoryStack;
import org.lwjglx.Lwjgl3ifyEventLoop;
import org.lwjglx.Sys;
import org.lwjglx.opengl.Display;

import me.eigenraven.lwjgl3ify.client.MainThreadExec;

import java.nio.IntBuffer;
import java.util.concurrent.Executor;

final class Lwjgl3ifyWindow implements GameWindow {

    private static final class Pump {
        static final MainThreadPump INSTANCE = new MainThreadPump(MainStartOnFirstThread.instance(), MainThreadExec::isMainThread, Lwjgl3ifyEventLoop::pumpEvents, MainThreadPump::pollInput);
    }

    private final long handle;

    Lwjgl3ifyWindow(long handle) {
        this.handle = handle;
    }

    @Override
    public int width() {
        return MainThreadExec.isMainThread() ? sizeInPixels(0) : Display.getWidth();
    }

    @Override
    public int height() {
        return MainThreadExec.isMainThread() ? sizeInPixels(1) : Display.getHeight();
    }

    private int sizeInPixels(int axis) {
        try (MemoryStack stack = MemoryStack.stackPush()) {
            final IntBuffer size = stack.mallocInt(2);
            Sys.checkSdl(SDLVideo.SDL_GetWindowSizeInPixels(handle, size.slice(0, 1), size.slice(1, 1)));
            return size.get(axis);
        }
    }

    @Override
    public Executor thread() {
        return Lwjgl3ifyWindow::run;
    }

    private static void run(Runnable task) {
        if (MainThreadExec.isMainThread()) task.run();
        else MainStartOnFirstThread.instance().execute(task);
    }

    @Override
    public void pumpMessages() {
        Pump.INSTANCE.pumpMessages();
    }

    @Override
    public Object drawable() {
        return Display.getDrawable();
    }
}
