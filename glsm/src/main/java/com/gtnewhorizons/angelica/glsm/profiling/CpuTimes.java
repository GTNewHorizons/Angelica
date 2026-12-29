package com.gtnewhorizons.angelica.glsm.profiling;

import com.sun.management.OperatingSystemMXBean;
import com.sun.management.ThreadMXBean;
import it.unimi.dsi.fastutil.longs.Long2LongMap;
import it.unimi.dsi.fastutil.longs.Long2LongOpenHashMap;
import org.jetbrains.annotations.Nullable;

import java.lang.management.CompilationMXBean;
import java.lang.management.GarbageCollectorMXBean;
import java.lang.management.ManagementFactory;
import java.util.List;
import java.util.function.Supplier;

record CpuTimes(long processNanos, long jitMillis, long gcCycleMillis, Long2LongOpenHashMap threadNanos) {

    static Supplier<@Nullable CpuTimes> reader() {
        final CompilationMXBean jit = ManagementFactory.getCompilationMXBean();
        if (jit == null || !jit.isCompilationTimeMonitoringSupported()) return () -> null;
        if (!(ManagementFactory.getOperatingSystemMXBean() instanceof OperatingSystemMXBean process)) return () -> null;
        if (!(ManagementFactory.getThreadMXBean() instanceof ThreadMXBean threads) || !threads.isThreadCpuTimeSupported() || !threads.isThreadCpuTimeEnabled()) return () -> null;
        final List<GarbageCollectorMXBean> cycles = ManagementFactory.getGarbageCollectorMXBeans().stream().filter(bean -> bean.getName().endsWith("Cycles")).toList();
        return () -> read(process, jit, cycles, threads);
    }

    private static CpuTimes read(OperatingSystemMXBean process, CompilationMXBean jit, List<GarbageCollectorMXBean> cycles, ThreadMXBean threads) {
        final long[] ids = threads.getAllThreadIds();
        final long[] nanos = threads.getThreadCpuTime(ids);
        final Long2LongOpenHashMap threadNanos = new Long2LongOpenHashMap(ids.length);
        for (int i = 0; i < ids.length; i++) threadNanos.put(ids[i], nanos[i]);
        long cycleMillis = 0;
        for (GarbageCollectorMXBean bean : cycles) cycleMillis += Math.max(0, bean.getCollectionTime());
        return new CpuTimes(process.getProcessCpuTime(), jit.getTotalCompilationTime(), cycleMillis, threadNanos);
    }

    // The JVM's compiler and GC threads are not in the thread bean: JIT time is taken off, GC time stays in the outside part.
    void appendSince(StringBuilder line, CpuTimes before, long clientThread, long wallNanos) {
        if (processNanos < 0 || before.processNanos < 0) return;
        long client = 0;
        long others = 0;
        for (Long2LongMap.Entry entry : threadNanos.long2LongEntrySet()) {
            final long now = entry.getLongValue();
            final long then = before.threadNanos.get(entry.getLongKey());
            if (now < 0 || then < 0) continue;
            if (entry.getLongKey() == clientThread) {
                client += now - then;
            } else {
                others += now - then;
            }
        }
        final long jit = (jitMillis - before.jitMillis) * 1_000_000L;
        final long outside = Math.max(0, processNanos - before.processNanos - client - others - jit);
        line.append(" | CPU over ").append(millis(wallNanos)).append(" ms: outside Java (driver, GC) ").append(millis(outside)).append(" ms, client thread ").append(millis(client))
            .append(" ms, other Java threads ").append(millis(others)).append(" ms, JIT ").append(millis(jit)).append(" ms");
        if (gcCycleMillis > before.gcCycleMillis) line.append(", concurrent GC running for ").append(gcCycleMillis - before.gcCycleMillis).append(" ms");
    }

    private static long millis(long nanos) {
        return nanos / 1_000_000L;
    }
}
