package com.gtnewhorizons.angelica.glsm.profiling;

import com.gtnewhorizons.angelica.glsm.DrawState;
import com.gtnewhorizons.angelica.glsm.FirstDraws;
import com.gtnewhorizons.angelica.glsm.GLContextState;
import com.gtnewhorizons.angelica.glsm.GLStateManager;
import it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.objects.Object2IntLinkedOpenHashMap;
import it.unimi.dsi.fastutil.objects.Object2IntMap;
import it.unimi.dsi.fastutil.objects.Object2ObjectLinkedOpenHashMap;
import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.lang.management.GarbageCollectorMXBean;
import java.lang.management.ManagementFactory;
import java.util.List;
import java.util.concurrent.locks.LockSupport;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.IntSupplier;
import java.util.function.LongSupplier;
import java.util.function.Supplier;

import static com.gtnewhorizons.angelica.glsm.backend.BackendManager.RENDER_BACKEND;

public final class SlowFrameLog {

    private static final Logger LOGGER = LogManager.getLogger("Angelica");

    private static final long FLOOR_NANOS = 100_000_000L;
    private static final int AVERAGE_MULTIPLE = 4;
    private static final int AVERAGE_SHIFT = 4;
    private static final long SAMPLE_PERIOD_NANOS = 50_000_000L;
    private static final int MAX_LINES = 60;
    private static final long LONG_FRAME_NANOS = 1_000_000_000L;
    private static final int MAX_SAMPLES = 400;
    private static final int PRINTED_GROUPS = 3;
    private static final int PRINTED_CALLERS = 4;
    private static final String[] LIBRARY_PACKAGES = {
        "java.", "javax.", "jdk.", "sun.", "com.sun.", "it.unimi.", "org.lwjgl", "me.eigenraven.lwjgl3ify.",
        "com.gtnewhorizons.angelica.glsm.", "com.gtnewhorizons.angelica.sdlgpu.", "com.gtnewhorizons.angelica.lwjgl3."
    };

    private static final String[] PROGRAM_CALLS = {
        "glDrawArrays", "glDrawElements", "glDrawRangeElements", "glMultiDraw", "glDispatchCompute", "glUniform1", "glUniform2", "glUniform3", "glUniform4", "glUniformMatrix",
        "SDL_CreateGPUGraphicsPipeline", "SDL_CreateGPUComputePipeline", "SDL_DrawGPU", "SDL_DispatchGPU"
    };

    private static final Int2ObjectOpenHashMap<String> programNames = new Int2ObjectOpenHashMap<>();

    private static SlowFrameLog active;
    private static boolean recording;

    private enum Stall { NONE, DRAW, WAIT }

    private record Sample(StackTraceElement[] trace, String program, Object texture) {}

    private static final class Group {
        final String before;
        final String subject;
        final String program;
        int count;
        final Object2IntLinkedOpenHashMap<String> leaves = new Object2IntLinkedOpenHashMap<>();

        Group(String before, String subject, String program) {
            this.before = before;
            this.subject = subject;
            this.program = program;
        }
    }

    private final Thread client = Thread.currentThread();
    private final LongSupplier clock;
    private final LongSupplier gcMillis;
    private final Supplier<CpuTimes> cpuTimes;
    private final LongSupplier freeVideoMemory;
    private final Supplier<StackTraceElement[]> stack;
    private final Supplier<String> program;
    private final BooleanSupplier foreground;
    private final IntSupplier renderAhead;
    private final boolean everyDraw;
    private final Consumer<List<DrawState>> saveDraws;
    private final Consumer<String> out;

    private volatile long frameStart;
    private volatile long excludedNanos;
    private volatile long sampleAfterNanos;
    private volatile boolean excluding;
    private volatile Object loadingTexture;
    private volatile boolean worldLoaded;
    private Thread sampler;

    private final FirstDraws firstDraws = new FirstDraws();
    private final GpuFrameTimes gpuTimes = new GpuFrameTimes();
    private final ObjectArrayList<Sample> samples = new ObjectArrayList<>();
    private long samplesFrame;
    private CpuTimes cpuBefore;
    private long cpuBeforeAt;
    private long gcFrame;
    private long gcBefore;
    private long gcLast;

    private long excludeStart;
    private int previousWorld;
    private boolean previousForeground;
    private boolean focused;
    private long focusReadAt;
    private int averageWorld;
    private long averageNanos;
    private int lines;
    private boolean saidWatching;
    private boolean saidUnfocused;
    private volatile boolean finished;

    SlowFrameLog(LongSupplier clock, LongSupplier gcMillis, Supplier<CpuTimes> cpuTimes, LongSupplier freeVideoMemory, Supplier<StackTraceElement[]> stack, Supplier<String> program,
                 BooleanSupplier foreground, IntSupplier renderAhead, boolean everyDraw, Consumer<List<DrawState>> saveDraws, Consumer<String> out) {
        this.clock = clock;
        this.gcMillis = gcMillis;
        this.cpuTimes = cpuTimes;
        this.freeVideoMemory = freeVideoMemory;
        this.stack = stack;
        this.program = program;
        this.foreground = foreground;
        this.renderAhead = renderAhead;
        this.everyDraw = everyDraw;
        this.saveDraws = saveDraws;
        this.out = out;
        gcLast = gcMillis.getAsLong();
        focusReadAt = clock.getAsLong() - FLOOR_NANOS;
    }

    /** With {@code everyDraw} each new draw state is saved, not only those blamed for a slow frame. */
    public static void install(BooleanSupplier foreground, IntSupplier renderAhead, boolean everyDraw, Consumer<List<DrawState>> saveDraws) {
        if (debuggerAttached(ManagementFactory.getRuntimeMXBean().getInputArguments())) {
            LOGGER.info("[Slow frame log] off: a debugger agent is loaded");
            return;
        }
        final Thread client = Thread.currentThread();
        final ObjectArrayList<GarbageCollectorMXBean> collectors = new ObjectArrayList<>(ManagementFactory.getGarbageCollectorMXBeans());
        // "Cycles" beans (ZGC, Shenandoah) time concurrent work, not pauses.
        collectors.removeIf(bean -> bean.getName().endsWith("Cycles"));
        final SlowFrameLog log = new SlowFrameLog(System::nanoTime, () -> collectionMillis(collectors), CpuTimes.reader(), () -> RENDER_BACKEND.freeDedicatedVideoMemoryBytes(), client::getStackTrace,
            SlowFrameLog::currentProgram, foreground, renderAhead, everyDraw, saveDraws, LOGGER::info);
        log.sampler = new Thread(log::runSampler, "Angelica slow frame sampler");
        log.sampler.setDaemon(true);
        log.sampler.start();
        active = log;
    }

    static boolean debuggerAttached(List<String> jvmArguments) {
        for (String argument : jvmArguments) {
            if (argument.contains("jdwp")) return true;
        }
        return false;
    }

    private static long collectionMillis(ObjectArrayList<GarbageCollectorMXBean> collectors) {
        long total = 0;
        for (int i = 0, n = collectors.size(); i < n; i++) total += Math.max(0, collectors.get(i).getCollectionTime());
        return total;
    }

    public static boolean isActive() {
        return active != null;
    }

    public static void onLoopStart(int world, boolean blocked) {
        final SlowFrameLog log = active;
        if (log == null) return;
        log.loopStart(world, blocked);
        if (recording && log.isOnPrimaryContext()) log.gpuTimes.start();
    }

    public static void onPresent() {
        final SlowFrameLog log = active;
        if (log != null && recording && log.isOnPrimaryContext()) log.gpuTimes.end();
    }

    private boolean isOnPrimaryContext() {
        return Thread.currentThread() == client && GLStateManager.ctx() == GLStateManager.primaryContext();
    }

    public static void recordDraws(boolean on) {
        final SlowFrameLog log = active;
        if (!on && log != null && Thread.currentThread() == log.client) log.saveNewDraws(true);
        recording = on;
    }

    public static void drawnAtLoad(List<DrawState> states, List<DrawState> learned) {
        final SlowFrameLog log = active;
        if (log != null) log.firstDraws.drawnAtLoad(states, learned);
    }

    public static void onSkipFrame() {
        final SlowFrameLog log = active;
        if (log != null) log.skipFrame();
    }

    public static void onExcludeBegin() {
        final SlowFrameLog log = active;
        if (log != null) log.excludeBegin();
    }

    public static void onExcludeEnd() {
        final SlowFrameLog log = active;
        if (log != null) log.excludeEnd();
    }

    public static Object onTextureBegin(Object name) {
        final SlowFrameLog log = active;
        return log != null ? log.textureBegin(name) : null;
    }

    public static void onTextureEnd(Object previous) {
        final SlowFrameLog log = active;
        if (log != null) log.textureEnd(previous);
    }

    public static void onDraw(GLContextState glCtx, int mode) {
        if (!recording) return;
        final SlowFrameLog log = active;
        if (log != null && glCtx == GLStateManager.primaryContext()) log.firstDraws.note(glCtx, mode);
    }

    public static void onDispatch() {
        if (!recording) return;
        final SlowFrameLog log = active;
        if (log == null) return;
        final GLContextState glCtx = GLStateManager.ctx();
        if (glCtx == GLStateManager.primaryContext()) log.firstDraws.noteDispatch(glCtx.effectiveProgram);
    }

    public static void nameProgram(int program, String name) {
        synchronized (programNames) {
            programNames.put(program, name);
        }
    }

    public static void forgetProgram(int program) {
        synchronized (programNames) {
            programNames.remove(program);
        }
        final SlowFrameLog log = active;
        if (log != null && Thread.currentThread() == log.client) log.firstDraws.forget(program);
    }

    // Not ctx() at install time: during the splash the client thread is on another context.
    private static String currentProgram() {
        final GLContextState context = GLStateManager.primaryContext();
        return describeProgram(context.effectiveProgram, context.effectiveProgramFfp);
    }

    public static String describeProgram(int program, boolean fixedFunction) {
        if (program == 0) return "none";
        if (fixedFunction) return "fixed function";
        synchronized (programNames) {
            final String name = programNames.get(program);
            return name != null ? name : Integer.toString(program);
        }
    }

    public static boolean isNamed(int program) {
        synchronized (programNames) {
            return programNames.containsKey(program);
        }
    }

    void loopStart(int world, boolean blocked) {
        final long now = clock.getAsLong();
        final long start = frameStart;
        final long excluded = excludedNanos;
        frameStart = 0;
        final boolean eligible = world != 0 && !blocked;
        final boolean settled = eligible && world == previousWorld;
        // Asking is a native call on LWJGL2 macOS; the end of a frame that can be logged is always past this age.
        if (now - focusReadAt >= FLOOR_NANOS) {
            focusReadAt = now;
            focused = foreground.getAsBoolean();
        }
        final boolean inForeground = focused;
        if (start != 0 && settled) judge(start, now - start - excluded, inForeground || previousForeground);
        saveNewDraws(false);
        firstDraws.nextFrame();
        gpuTimes.nextFrame();
        if (eligible && world != averageWorld) {
            averageWorld = world;
            averageNanos = FLOOR_NANOS;
            sampleAfterNanos = AVERAGE_MULTIPLE * FLOOR_NANOS / 2;
        }
        previousForeground = inForeground;
        previousWorld = eligible ? world : 0;
        excludedNanos = 0;
        if (settled) frameStart = now;
        final boolean loaded = world != 0;
        if (loaded != worldLoaded) {
            worldLoaded = loaded;
            if (loaded) LockSupport.unpark(sampler);
        }
    }

    private void saveNewDraws(boolean end) {
        if (!everyDraw) return;
        final List<DrawState> states = firstDraws.takeUnsaved(end);
        if (!states.isEmpty()) saveDraws.accept(states);
    }

    private void judge(long start, long nanos, boolean seen) {
        if (!saidWatching) {
            saidWatching = true;
            out.accept("[Slow frame log] watching, window focused: " + seen + ", render-ahead limit " + renderAhead.getAsInt() + ", draw states " + (recording ? "recorded, GPU timing " + (gpuTimes.isSupported() ? "on" : "not supported") : "not recorded"));
        }
        final long threshold = Math.max(FLOOR_NANOS, AVERAGE_MULTIPLE * averageNanos);
        if (nanos >= threshold && (lines < MAX_LINES || nanos > LONG_FRAME_NANOS && lines < 2 * MAX_LINES)) {
            if (seen) {
                report(start, nanos);
            } else if (!saidUnfocused) {
                saidUnfocused = true;
                out.accept("[Slow frame log] a " + nanos / 1_000_000L + " ms frame was not logged: the window is not focused");
            }
        }
        averageNanos += (Math.min(nanos, threshold) - averageNanos) >> AVERAGE_SHIFT;
        sampleAfterNanos = Math.max(FLOOR_NANOS, AVERAGE_MULTIPLE * averageNanos) / 2;
    }

    void skipFrame() {
        if (Thread.currentThread() != client) return;
        frameStart = 0;
        previousWorld = 0;
    }

    void excludeBegin() {
        if (Thread.currentThread() != client) return;
        excludeStart = clock.getAsLong();
        excluding = true;
    }

    void excludeEnd() {
        if (Thread.currentThread() != client || !excluding) return;
        excludedNanos += clock.getAsLong() - excludeStart;
        excluding = false;
    }

    Object textureBegin(Object name) {
        if (Thread.currentThread() != client) return null;
        final Object previous = loadingTexture;
        loadingTexture = name;
        return previous;
    }

    void textureEnd(Object previous) {
        if (Thread.currentThread() == client) loadingTexture = previous;
    }

    private void runSampler() {
        try {
            while (!finished) {
                if (worldLoaded) {
                    sample();
                    LockSupport.parkNanos(this, SAMPLE_PERIOD_NANOS);
                } else {
                    LockSupport.park(this);
                }
                Thread.interrupted();
            }
        } catch (Throwable t) {
            if (!everyDraw) active = null;
            LOGGER.warn("Slow frame log stopped", t);
        }
    }

    void sample() {
        final long start = frameStart;
        final long collected = gcMillis.getAsLong();
        final boolean first;
        synchronized (samples) {
            first = samplesFrame != start;
            if (start != gcFrame) {
                gcFrame = start;
                gcBefore = gcLast;
            }
            gcLast = collected;
            if (!first && samples.size() >= MAX_SAMPLES) return;
        }
        if (start == 0 || excluding || clock.getAsLong() - start - excludedNanos < sampleAfterNanos) return;
        final Object texture = loadingTexture;
        final Sample sample = new Sample(stack.get(), program.get(), texture);
        final long cpuAt = clock.getAsLong();
        final CpuTimes cpu = first ? cpuTimes.get() : null;
        synchronized (samples) {
            if (frameStart != start || excluding) return;
            if (first) {
                samples.clear();
                samplesFrame = start;
                cpuBefore = cpu;
                cpuBeforeAt = cpuAt;
            }
            samples.add(sample);
        }
    }

    private void report(long start, long nanos) {
        if (++lines == 2 * MAX_LINES) {
            finished = true;
            if (!everyDraw) active = null;
        }
        final long millis = nanos / 1_000_000L;
        final long collected = gcMillis.getAsLong();
        final StringBuilder line = new StringBuilder("[Slow frame] ").append(millis).append(" ms (GC ");
        List<DrawState> slow = List.of();
        synchronized (samples) {
            line.append(Math.min(millis, collected - (gcFrame == start ? gcBefore : gcLast))).append(" ms): ");
            if (samplesFrame == start && !samples.isEmpty()) {
                appendSamples(line);
                final Stall stall = stall();
                if (stall != Stall.NONE) {
                    appendCause(line);
                    if (recording) {
                        final int blamed = stall == Stall.DRAW ? FirstDraws.THIS_FRAME : renderAhead.getAsInt();
                        firstDraws.append(line, blamed);
                        if (samples.stream().allMatch(sample -> sample.texture == null)) slow = firstDraws.replayable(blamed);
                    }
                }
            } else {
                line.append("no samples");
            }
            samples.clear();
            cpuBefore = null;
        }
        out.accept(line.toString());
        if (!slow.isEmpty() && !everyDraw) saveDraws.accept(slow);
    }

    private void appendCause(StringBuilder line) {
        final CpuTimes now = cpuBefore != null ? cpuTimes.get() : null;
        if (now != null) now.appendSince(line, cpuBefore, client.threadId(), clock.getAsLong() - cpuBeforeAt);
        gpuTimes.append(line);
        final long free = freeVideoMemory.getAsLong();
        if (free >= 0) line.append(" | video memory free ").append(free >> 20).append(" MB");
    }

    private void appendSamples(StringBuilder line) {
        final ObjectArrayList<StackTraceElement[]> plain = new ObjectArrayList<>();
        for (Sample sample : samples) {
            if (sample.texture == null && outermostLoader(sample.trace) < 0 && !isGraphicsCall(sample.trace)) plain.add(sample.trace);
        }
        final int sharedDepth = sharedDepth(plain);

        final Object2ObjectLinkedOpenHashMap<String, Group> groups = new Object2ObjectLinkedOpenHashMap<>();
        for (Sample sample : samples) {
            final StackTraceElement[] trace = sample.trace;
            final int loader = outermostLoader(trace);
            String leaf = "";
            final String before;
            String subject = "";
            String program = "";
            if (sample.texture != null) {
                before = "loading texture ";
                subject = sample.texture instanceof Class<?> type ? simpleName(type.getName()) : sample.texture.toString();
            } else if (loader >= 0) {
                before = "loading classes";
                for (int i = loader + 1; i < trace.length; i++) {
                    if (!isLibrary(trace[i].getClassName())) {
                        leaf = "for " + frame(trace[i]);
                        break;
                    }
                }
            } else {
                final boolean graphics = isGraphicsCall(trace);
                int caller = -1;
                if (!graphics && sharedDepth > 0 && sharesDepth(trace, plain.get(0), sharedDepth)) caller = firstCaller(trace, trace.length - sharedDepth);
                if (caller < 0) caller = Math.max(0, firstCaller(trace, 0));
                if (caller > 0) {
                    final int call = firstCall(trace);
                    leaf = "in " + frame(trace[call < caller ? call : 0]);
                }
                before = "in ";
                subject = callers(trace, caller);
                if (graphics && usesProgram(trace[firstCall(trace)].getMethodName())) program = " (program " + sample.program + ")";
            }
            final String head = before;
            final String middle = subject;
            final String tail = program;
            final Group group = groups.computeIfAbsent(head + middle + tail, key -> new Group(head, middle, tail));
            group.count++;
            group.leaves.addTo(leaf, 1);
        }
        final ObjectArrayList<Group> ordered = new ObjectArrayList<>(groups.values());
        ordered.sort((a, b) -> b.count - a.count);
        for (int i = 0; i < Math.min(ordered.size(), PRINTED_GROUPS); i++) {
            final Group group = ordered.get(i);
            if (i == 0) {
                line.append(group.count).append(" of ").append(samples.size()).append(" samples ");
            } else {
                line.append(", ").append(group.count).append(' ');
            }
            appendGroup(line, group);
        }
    }

    private Stall stall() {
        int draws = 0;
        int waits = 0;
        for (Sample sample : samples) {
            if (outermostLoader(sample.trace) >= 0 || !isGraphicsCall(sample.trace)) continue;
            if (usesProgram(sample.trace[firstCall(sample.trace)].getMethodName())) {
                draws++;
            } else {
                waits++;
            }
        }
        if ((draws + waits) * 2 <= samples.size()) return Stall.NONE;
        return draws * 2 > samples.size() ? Stall.DRAW : Stall.WAIT;
    }

    // The count belongs to the subject; a leaf is named only when more than half of the group is in it.
    private static void appendGroup(StringBuilder line, Group group) {
        Object2IntMap.Entry<String> most = null;
        for (Object2IntMap.Entry<String> leaf : group.leaves.object2IntEntrySet()) {
            if (most == null || leaf.getIntValue() > most.getIntValue()) most = leaf;
        }
        final boolean stack = group.before.equals("in ");
        final boolean below = stack && (group.leaves.size() > 1 || !most.getKey().isEmpty());
        line.append(below ? "under " : group.before).append(group.subject);
        if (!most.getKey().isEmpty() && most.getIntValue() * 2 > group.count) {
            if (stack) line.append(',');
            line.append(most.getIntValue() < group.count ? " mostly " : " ").append(most.getKey());
        }
        line.append(group.program);
    }

    static boolean usesProgram(String method) {
        final String call = method.startsWith("ngl") || method.startsWith("nSDL_") ? method.substring(1) : method;
        for (String prefix : PROGRAM_CALLS) {
            if (call.startsWith(prefix)) return true;
        }
        return false;
    }

    // Puts a stack that has the shared frames at index 0; callers compare against it.
    private static int sharedDepth(ObjectArrayList<StackTraceElement[]> traces) {
        final ObjectArrayList<StackTraceElement[]> matching = new ObjectArrayList<>(traces);
        int depth = 0;
        while (true) {
            final Object2IntLinkedOpenHashMap<String> next = new Object2IntLinkedOpenHashMap<>();
            for (StackTraceElement[] trace : matching) {
                if (trace.length > depth) next.addTo(key(trace[trace.length - 1 - depth]), 1);
            }
            Object2IntMap.Entry<String> most = null;
            for (Object2IntMap.Entry<String> entry : next.object2IntEntrySet()) {
                if (most == null || entry.getIntValue() > most.getIntValue()) most = entry;
            }
            if (most == null || most.getIntValue() * 2 <= traces.size()) break;
            final String shared = most.getKey();
            final int at = depth++;
            matching.removeIf(trace -> trace.length <= at || !key(trace[trace.length - 1 - at]).equals(shared));
        }
        if (depth > 0) {
            traces.remove(matching.get(0));
            traces.add(0, matching.get(0));
        }
        return depth;
    }

    private static boolean sharesDepth(StackTraceElement[] trace, StackTraceElement[] other, int depth) {
        if (trace.length < depth) return false;
        for (int i = 1; i <= depth; i++) {
            if (!key(trace[trace.length - i]).equals(key(other[other.length - i]))) return false;
        }
        return true;
    }

    private static String key(StackTraceElement frame) {
        return frame.getClassName() + "." + frame.getMethodName();
    }

    private static int outermostLoader(StackTraceElement[] trace) {
        for (int i = trace.length - 1; i >= 0; i--) {
            final String name = trace[i].getClassName();
            final String method = trace[i].getMethodName();
            // Class loaders also serve resources; those are not class loading.
            if (!method.equals("loadClass") && !method.equals("findClass")) continue;
            if (name.equals("net.minecraft.launchwrapper.LaunchClassLoader") || name.equals("java.lang.ClassLoader") || name.startsWith("jdk.internal.loader.")) return i;
        }
        return -1;
    }

    private static int firstCall(StackTraceElement[] trace) {
        for (int i = 0; i < trace.length; i++) {
            final String name = trace[i].getClassName();
            if (!(name.startsWith("java.") || name.startsWith("jdk.") || name.startsWith("sun.") || name.startsWith("org.lwjgl.system."))) return i;
        }
        return 0;
    }

    private static boolean isGraphicsCall(StackTraceElement[] trace) {
        if (trace.length == 0) return false;
        final String name = trace[firstCall(trace)].getClassName();
        return name.startsWith("org.lwjgl.opengl.") || name.startsWith("org.lwjgl.sdl.");
    }

    private static int firstCaller(StackTraceElement[] trace, int from) {
        for (int i = from; i < trace.length; i++) {
            if (!isLibrary(trace[i].getClassName())) return i;
        }
        return -1;
    }

    private static String callers(StackTraceElement[] trace, int caller) {
        if (trace.length == 0) return "unknown";
        final StringBuilder text = new StringBuilder(frame(trace[caller]));
        for (int i = caller + 1, end = Math.min(trace.length, caller + PRINTED_CALLERS); i < end; i++) text.append(" < ").append(frame(trace[i]));
        return text.toString();
    }

    private static boolean isLibrary(String className) {
        for (String prefix : LIBRARY_PACKAGES) {
            if (className.startsWith(prefix)) return true;
        }
        return false;
    }

    private static String frame(StackTraceElement frame) {
        return simpleName(frame.getClassName()) + "." + frame.getMethodName();
    }

    private static String simpleName(String className) {
        return className.substring(className.lastIndexOf('.') + 1);
    }
}
