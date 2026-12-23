package com.gtnewhorizons.angelica.spirv.object;

import com.gtnewhorizons.angelica.spirv.prewarm.PrewarmCache;

import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Supplier;

final class PendingCompile<M> implements Runnable {

    record CompiledStage<M>(PrewarmCache.Compiled<M> compiled, String source, Set<String> boolUniforms, Map<String, int[]> uniformDefaults) {}

    private final AtomicBoolean claimed = new AtomicBoolean();
    private final Supplier<CompiledStage<M>> work;
    final CompletableFuture<CompiledStage<M>> result = new CompletableFuture<>();

    PendingCompile(Supplier<CompiledStage<M>> work) {
        this.work = work;
    }

    static <M> PendingCompile<M> done(CompiledStage<M> stage) {
        final PendingCompile<M> pending = new PendingCompile<>(() -> stage);
        pending.run();
        return pending;
    }

    @Override
    public void run() {
        if (!claimed.compareAndSet(false, true)) return;
        try {
            result.complete(work.get());
        } catch (Throwable t) {
            result.completeExceptionally(t);
        }
    }

    boolean cancelBeforeStart() {
        return claimed.compareAndSet(false, true);
    }
}
