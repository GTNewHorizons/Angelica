package me.eigenraven.lwjgl3ify.api;

import org.lwjglx.opengl.Display;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

public final class DisplayEvents {

    private static final List<Consumer<DisplayWindowContext>> preCreate = new ArrayList<>();
    private static final List<Consumer<DisplayWindowContext>> postCreate = new ArrayList<>();

    private DisplayEvents() {}

    public static void setCreateGLContext(boolean enabled) {
        Display.calls.add("glContext " + enabled);
    }

    public static void addPreWindowCreateListener(Consumer<DisplayWindowContext> listener) {
        preCreate.add(listener);
    }

    public static void addPostWindowCreateListener(Consumer<DisplayWindowContext> listener) {
        postCreate.add(listener);
    }

    public static void reset() {
        preCreate.clear();
        postCreate.clear();
    }

    public static void firePre(int props) {
        fire(preCreate, new DisplayWindowContext(props, 0L));
    }

    public static void firePost(long window) {
        fire(postCreate, new DisplayWindowContext(0, window));
    }

    private static void fire(List<Consumer<DisplayWindowContext>> listeners, DisplayWindowContext context) {
        for (Consumer<DisplayWindowContext> listener : listeners) {
            try {
                listener.accept(context);
            } catch (Throwable t) {
                Display.calls.add("swallowed " + t.getMessage());
            }
        }
    }
}
