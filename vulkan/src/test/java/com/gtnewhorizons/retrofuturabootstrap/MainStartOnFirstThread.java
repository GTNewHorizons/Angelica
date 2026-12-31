package com.gtnewhorizons.retrofuturabootstrap;

import java.util.concurrent.Callable;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executor;
import java.util.concurrent.FutureTask;
import java.util.concurrent.LinkedBlockingQueue;

public final class MainStartOnFirstThread implements Executor {

    private static final MainStartOnFirstThread INSTANCE = new MainStartOnFirstThread();

    private final LinkedBlockingQueue<Runnable> tasks = new LinkedBlockingQueue<>();
    private volatile Thread owner;

    private MainStartOnFirstThread() {}

    public static MainStartOnFirstThread instance() {
        return INSTANCE;
    }

    public static boolean isOwner() {
        return Thread.currentThread() == INSTANCE.owner;
    }

    @Override
    public void execute(Runnable task) {
        tasks.add(task);
    }

    public static <T> T play(Callable<T> game) throws Exception {
        INSTANCE.owner = Thread.currentThread();
        final FutureTask<T> running = new FutureTask<>(game);
        final Thread client = new Thread(() -> {
            running.run();
            INSTANCE.execute(() -> INSTANCE.owner = null);
        }, "Client thread");
        client.start();
        while (INSTANCE.owner != null) {
            INSTANCE.tasks.take().run();
        }
        client.join();
        try {
            return running.get();
        } catch (ExecutionException e) {
            if (e.getCause() instanceof Exception cause) throw cause;
            throw (Error) e.getCause();
        }
    }
}
