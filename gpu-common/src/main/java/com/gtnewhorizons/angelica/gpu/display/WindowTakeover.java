package com.gtnewhorizons.angelica.gpu.display;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.jetbrains.annotations.Nullable;
import org.lwjglx.input.Mouse;
import org.lwjglx.opengl.ContextAttribs;
import org.lwjglx.opengl.Display;
import org.lwjglx.opengl.PixelFormat;

import me.eigenraven.lwjgl3ify.api.DisplayEvents;

import java.nio.ByteBuffer;
import java.util.function.IntConsumer;
import java.util.function.LongConsumer;

public final class WindowTakeover {

    private static ByteBuffer[] icons;

    private final Logger log;
    private final String backend;
    private final @Nullable IntConsumer request;
    private final LongConsumer take;

    private volatile boolean disarmed;
    private volatile Throwable failure;
    private boolean listenersRegistered;

    public WindowTakeover(String logger, String backend, @Nullable IntConsumer request, LongConsumer take) {
        log = LogManager.getLogger(logger);
        this.backend = backend;
        this.request = request;
        this.take = take;
    }

    public static void rememberIcons(ByteBuffer[] icons) {
        WindowTakeover.icons = icons;
    }

    public boolean createWindow(PixelFormat format, ContextAttribs attribs) {
        failure = null;
        disarmed = false;
        registerListeners();

        DisplayEvents.setCreateGLContext(false);
        Display.create(format, attribs, /*sharedWindow*/ 0L);

        final Throwable thrown = failure;
        if (thrown == null) return true;
        failure = null;
        log.error(backend + " could not take the window", thrown);
        return false;
    }

    private void registerListeners() {
        if (listenersRegistered) return;
        listenersRegistered = true;

        if (request != null) {
            DisplayEvents.addPreWindowCreateListener(ctx -> {
                if (!disarmed) request.accept(ctx.props());
            });
        }

        DisplayEvents.addPostWindowCreateListener(ctx -> {
            if (disarmed) return;
            try {
                take.accept(ctx.window());
            } catch (Throwable t) {
                failure = t;
            }
        });
    }

    public void fallBack(Runnable destroyBackend) {
        disarmed = true;
        destroyBackend.run();

        Mouse.setGrabbed(false);

        DisplayEvents.setCreateGLContext(true);
        if (Display.isCreated()) {
            Display.destroy();
        }
        Display.isCloseRequested();
        if (icons != null) {
            Display.setIcon(icons);
        }
    }
}
