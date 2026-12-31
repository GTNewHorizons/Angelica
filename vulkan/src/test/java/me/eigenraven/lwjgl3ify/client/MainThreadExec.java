package me.eigenraven.lwjgl3ify.client;

import com.gtnewhorizons.retrofuturabootstrap.MainStartOnFirstThread;

import java.util.concurrent.ExecutionException;
import java.util.concurrent.FutureTask;

public final class MainThreadExec {

    private MainThreadExec() {}

    public static boolean isMainThread() {
        return MainStartOnFirstThread.isOwner();
    }

    public static void runOnMainThread(Runnable task) {
        if (isMainThread()) {
            task.run();
            return;
        }
        final FutureTask<Void> running = new FutureTask<>(task, null);
        MainStartOnFirstThread.instance().execute(running);
        try {
            running.get();
        } catch (ExecutionException e) {
            if (e.getCause() instanceof RuntimeException cause) throw cause;
            throw (Error) e.getCause();
        } catch (InterruptedException e) {
            throw new AssertionError(e);
        }
    }
}
