package com.gtnewhorizons.angelica.vulkan.glrig;

import com.gtnewhorizons.angelica.glsm.GLSMQueries;
import com.gtnewhorizons.angelica.glsm.backend.RenderBackend;
import com.gtnewhorizons.angelica.glsm.profiling.Tracy;
import com.gtnewhorizons.angelica.glsm.profiling.TracyBackend;
import com.gtnewhorizons.angelica.glsm.profiling.TracyOptions;
import com.gtnewhorizons.angelica.glsm.suite.Queries;
import com.gtnewhorizons.angelica.vulkan.gl.VulkanRenderBackend;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

public final class RigTracy implements TracyBackend {

    static final boolean WANTED = Boolean.getBoolean("angelica.vulkan.rig.tracy");

    record Zone(String name, long start, long end) {}

    private record Open(String name, int start) {}

    private static final String MAIN = VulkanRenderBackend.class.getPackageName().replace(".gl", "");
    private static final String RIG = RigTracy.class.getPackageName();

    private static final Map<Long, String> NAMES = new ConcurrentHashMap<>();
    private static final AtomicLong LAST_NAME = new AtomicLong();
    private static final Deque<Open> OPEN = new ArrayDeque<>();
    private static final List<Open> ENDED = new ArrayList<>();
    private static final List<Integer> ENDS = new ArrayList<>();
    private static boolean takesTimes;

    static void latch() {
        if (WANTED) TracyOptions.latch(true, false, false, 4096);
    }

    static void start() {
        if (WANTED) Tracy.gpuCollect();
    }

    static List<Zone> timed(Runnable work) {
        ENDED.clear();
        ENDS.clear();
        takesTimes = true;
        try {
            work.run();
        } finally {
            takesTimes = false;
        }
        final List<Zone> zones = new ArrayList<>();
        for (int i = 0; i < ENDED.size(); i++) {
            zones.add(new Zone(ENDED.get(i).name, take(ENDED.get(i).start), take(ENDS.get(i))));
        }
        return zones;
    }

    private static long take(int query) {
        final long time = Queries.result(query);
        GLSMQueries.glDeleteQueries(query);
        return time;
    }

    private static int time() {
        final RenderBackend backend = GlRig.backend();
        final int query = backend.genQuery();
        backend.queryCounter(query);
        return query;
    }

    private static long name(String name) {
        final long id = LAST_NAME.incrementAndGet();
        NAMES.put(id, name);
        return id;
    }

    @Override
    public boolean gpuBeginZone(long srcLoc) {
        final String below = StackWalker.getInstance().walk(frames -> frames.map(StackWalker.StackFrame::getClassName).filter(c -> c.startsWith(MAIN) && !c.startsWith(RIG)).findFirst().orElse(null));
        if (below != null) Failures.add("zone " + NAMES.get(srcLoc) + " asks for a GPU time inside " + below);
        if (!takesTimes) return false;
        OPEN.push(new Open(NAMES.get(srcLoc), time()));
        return true;
    }

    @Override
    public void gpuEndZone() {
        ENDED.add(OPEN.pop());
        ENDS.add(time());
    }

    @Override
    public boolean init() {
        return true;
    }

    @Override
    public boolean gpuInit() {
        return true;
    }

    @Override
    public long internSrcLoc(String name, int color) {
        return name(name);
    }

    @Override
    public long dynamicSrcLoc() {
        return 0L;
    }

    @Override
    public long beginZone(long srcLoc) {
        return srcLoc;
    }

    @Override
    public long internFrameName(String name) {
        return name(name);
    }

    @Override
    public long internPlotName(String name, int format) {
        return name(name);
    }

    @Override
    public long sectionEnter(int category, String text) {
        return 0L;
    }

    @Override
    public boolean isConnected() {
        return true;
    }

    @Override
    public void endZone(long ctx) {}
    @Override
    public void zoneText(long ctx, String text) {}
    @Override
    public void zoneValue(long ctx, long value) {}
    @Override
    public void frameMark() {}
    @Override
    public void frameMark(long namePtr) {}
    @Override
    public void frameImage(long rgba, int width, int height, int offset, boolean flip) {}
    @Override
    public void plotInt(long namePtr, long value) {}
    @Override
    public void plot(long namePtr, double value) {}
    @Override
    public void message(String text, int severity) {}
    @Override
    public void sectionLeave(long id) {}
    @Override
    public void sectionSetup(int category, String name) {}
    @Override
    public void setCurrentThreadName(String name) {}
    @Override
    public void shutdown() {}
    @Override
    public void gpuCollect() {}
}
