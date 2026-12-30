package com.gtnewhorizons.angelica.vulkan.glrig;

import com.gtnewhorizons.angelica.glsm.GLSMQueries;
import com.gtnewhorizons.angelica.glsm.GLStateManager;
import com.gtnewhorizons.angelica.glsm.testutil.TestThreads;
import org.lwjgl.opengl.Display;
import org.lwjgl.opengl.Drawable;
import org.lwjgl.opengl.GL11;

import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

final class Worker {

    private static final List<Worker> OPEN = new ArrayList<>();

    private final String name;
    private final TestThreads.Worker thread;

    private Worker(String name, TestThreads.Body body) {
        this.name = name;
        this.thread = TestThreads.start(name, body);
    }

    static Worker start(String name, TestThreads.Body body) {
        final Worker worker = new Worker(name, body);
        synchronized (OPEN) {
            OPEN.add(worker);
        }
        return worker;
    }

    static void run(String name, TestThreads.Body body) throws InterruptedException {
        start(name, body).join();
    }

    static Worker withContext(String name, TestThreads.Body body) {
        final Drawable drawable = ContextRig.shared(name);
        return start(name, () -> current(drawable, body));
    }

    static void runWithDisplayContext(String name, TestThreads.Body body) throws Exception {
        final Drawable display = Display.getDrawable();
        GLStateManager.releaseContext(display);
        try {
            run(name, () -> current(display, body));
        } finally {
            GLStateManager.makeCurrent(display);
        }
    }

    static void current(Drawable drawable, TestThreads.Body body) throws Throwable {
        GLStateManager.makeCurrent(drawable);
        try {
            body.run();
            assertEquals(GL11.GL_NO_ERROR, GLSMQueries.glGetError(), "GL error left on this thread");
        } finally {
            GLStateManager.releaseContext(drawable);
        }
    }

    static Drawable drawable(String name) {
        return (Drawable) Proxy.newProxyInstance(Drawable.class.getClassLoader(), new Class<?>[] {Drawable.class}, (proxy, method, args) -> switch (method.getName()) {
            case "toString" -> "drawable of " + name;
            case "hashCode" -> System.identityHashCode(proxy);
            case "equals" -> proxy == args[0];
            case "isCurrent" -> throw new IllegalStateException("The Drawable has no context available.");
            default -> throw new UnsupportedOperationException(method.getName());
        });
    }

    void join() throws InterruptedException {
        synchronized (OPEN) {
            OPEN.remove(this);
        }
        thread.join();
    }

    static List<String> takeUnjoined() {
        final List<Worker> open;
        synchronized (OPEN) {
            open = new ArrayList<>(OPEN);
        }
        final List<String> out = new ArrayList<>();
        for (Worker worker : open) {
            String failure = "";
            try {
                worker.join();
            } catch (InterruptedException | AssertionError e) {
                failure = ": " + e.getMessage();
            }
            out.add("worker '" + worker.name + "' was not joined" + failure);
        }
        return out;
    }
}
