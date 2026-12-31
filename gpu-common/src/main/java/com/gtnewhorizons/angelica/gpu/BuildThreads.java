package com.gtnewhorizons.angelica.gpu;

import java.util.concurrent.BlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

public class BuildThreads extends ThreadPoolExecutor {

    private static final long IDLE_SECONDS = 30L;
    private static final int CORES_PER_THREAD = 4;
    private static final int MAX_THREADS = 2;

    public BuildThreads(int threads, String name, int priority, BlockingQueue<Runnable> queue) {
        super(threads, threads, IDLE_SECONDS, TimeUnit.SECONDS, queue, new DiscardPolicy());
        final AtomicInteger number = new AtomicInteger();
        setThreadFactory(body -> {
            final Thread thread = new Thread(body, name + " #" + number.incrementAndGet());
            thread.setDaemon(true);
            thread.setPriority(priority);
            return thread;
        });
        allowCoreThreadTimeOut(true);
    }

    public static int shaderThreads() {
        return Math.clamp(Runtime.getRuntime().availableProcessors() / CORES_PER_THREAD, 1, MAX_THREADS);
    }

    public void stop() {
        shutdown();
        getQueue().clear();
        purge();
        boolean interrupted = false;
        boolean ended = false;
        while (!ended) {
            try {
                ended = awaitTermination(Long.MAX_VALUE, TimeUnit.NANOSECONDS);
            } catch (InterruptedException _) {
                interrupted = true;
            }
        }
        if (interrupted) Thread.currentThread().interrupt();
    }
}
