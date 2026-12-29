package com.gtnewhorizons.angelica.profiling;

import com.gtnewhorizons.angelica.client.StartupShaderProgress;
import com.gtnewhorizons.angelica.glsm.DrawShape;
import com.gtnewhorizons.angelica.glsm.DrawState;
import com.gtnewhorizons.angelica.glsm.GLSMAttribStack;
import com.gtnewhorizons.angelica.glsm.GLSMBuffers;
import com.gtnewhorizons.angelica.glsm.GLSMDepthStencilAlpha;
import com.gtnewhorizons.angelica.glsm.GLSMDraws;
import com.gtnewhorizons.angelica.glsm.GLSMEnable;
import com.gtnewhorizons.angelica.glsm.GLSMRasterizer;
import com.gtnewhorizons.angelica.glsm.RenderSystem;
import com.gtnewhorizons.angelica.glsm.StateSet;
import com.gtnewhorizons.angelica.glsm.profiling.SlowFrameLog;
import com.gtnewhorizons.angelica.glsm.shader.ProgramBinaryCache;
import com.gtnewhorizons.angelica.glsm.shader.ShaderDiskCache;
import com.gtnewhorizons.angelica.glsm.threading.AngelicaWorkers;
import net.coderbot.iris.Iris;
import net.coderbot.iris.celeritas.IrisCeleritasChunkProgramOverrides;
import net.coderbot.iris.celeritas.IrisTerrainPass;
import net.coderbot.iris.gl.framebuffer.GlFramebuffer;
import net.coderbot.iris.gl.program.Program;
import net.coderbot.iris.pipeline.DeferredWorldRenderingPipeline;
import net.coderbot.iris.pipeline.transform.PatchShaderType;
import org.apache.commons.lang3.StringUtils;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.embeddedt.embeddium.impl.render.chunk.vertex.format.VertexFetchGenerator;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL43;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Queue;
import java.util.Set;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.locks.LockSupport;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

public final class SlowDraws {

    private static final Logger LOGGER = LogManager.getLogger("Angelica");
    private static final int MAX_STATES = 64;
    private static final long LONG_DRAW_NANOS = 100_000_000L;
    private static final long MAX_LOADING_SCREEN_NANOS = 45_000_000_000L;
    private static final long MAX_FROZEN_NANOS = 10_000_000_000L;
    private static final long LOADING_SCREEN_PAUSE_NANOS = 17_000_000L;
    private static final int UNUSED_VERTEX_BYTES = 64;
    private static final int PULLED_VERTEX_BYTES = 256;
    private static final String BUILT_IN = "/assets/angelica/early-draws.txt";
    private static final String COMPARED_PROGRAM = "gbuffers_entities [";
    private static final Pattern STORAGE_BUFFER = Pattern.compile("\\bbuffer\\b");
    private static final Pattern ATOMIC_COUNTER = Pattern.compile("\\batomic_uint\\b");

    private static final Queue<Runnable> pendingWrites = new ConcurrentLinkedQueue<>();
    private static boolean saidDriverCache;
    private static boolean compared;

    /** A program of the loaded pack and the framebuffers its pass renders to. */
    public record PackProgram(Program program, GlFramebuffer beforeTranslucents, GlFramebuffer afterTranslucents) {}

    /** The sampler units of the GL program have to be assigned. */
    public record EarlyDraw(DrawState state, int program) {}

    private SlowDraws() {}

    /** Whether a draw with these stages could change data of the pack other than images, which {@link DrawState#draw} unbinds. */
    public static boolean storesOutsideImages(Map<PatchShaderType, String> stages) {
        for (Map.Entry<PatchShaderType, String> stage : stages.entrySet()) {
            final String source = stage.getValue();
            if (source == null || stage.getKey() == PatchShaderType.COMPUTE) continue;
            if (ATOMIC_COUNTER.matcher(source).find()) return true;
            final Matcher buffer = STORAGE_BUFFER.matcher(source);
            while (buffer.find()) {
                if (!isReadOnly(source, buffer.start())) return true;
            }
        }
        return false;
    }

    private static boolean isReadOnly(String source, int buffer) {
        int start = buffer;
        while (start > 0 && ";{}".indexOf(source.charAt(start - 1)) < 0) start--;
        return source.substring(start, buffer).contains("readonly");
    }

    public static void save(String pack, List<DrawState> states) {
        if (!ShaderDiskCache.isEnabled()) return;
        final ShaderDiskCache.Key key = key(pack);
        pendingWrites.add(() -> write(key, states));
        AngelicaWorkers.run(SlowDraws::finishWrites);
    }

    public static List<DrawState> load(String pack) {
        if (!ShaderDiskCache.isEnabled()) return List.of();
        finishWrites();
        return List.copyOf(read(key(pack)));
    }

    /** About how many draws {@link #drawAtLoad} will make, for the progress bar. */
    public static int expectedDraws(int fullScreenPasses) {
        if (!SlowFrameLog.isActive()) return 0;
        final int learned = load(Iris.getCurrentPackName()).size();
        if (!RenderSystem.requiresEarlyDraws()) return learned;
        return IrisTerrainPass.VALUES.length + fullScreenPasses + learned + builtInLines().size();
    }

    /** Draws the terrain, the full-screen passes and the known states of the loaded pack once in the current context and keeps no GL object. */
    public static void drawAtLoad(DeferredWorldRenderingPipeline pipeline, List<EarlyDraw> terrain) {
        final Map<String, PackProgram> programs = pipeline.getReplayablePrograms();
        final List<DrawState> learned = load(Iris.getCurrentPackName());
        final boolean requiresEarlyDraws = RenderSystem.requiresEarlyDraws();
        final long maxNanos = StartupShaderProgress.isOpen() ? MAX_LOADING_SCREEN_NANOS : MAX_FROZEN_NANOS;
        final List<EarlyDraw> draws = new ArrayList<>(terrain);
        draws.addAll(pipeline.getFullScreenDraws());
        for (DrawState state : statesToDraw(learned, programs)) {
            final PackProgram pack = programs.get(state.program());
            if (pack != null) draws.add(earlyDraw(state, pack.program()));
        }
        final int vertexData = terrain.isEmpty() || !RenderSystem.supportsSSBO() ? 0 : bindPulledVertices();
        final List<DrawState> drawn = draw(draws, Set.copyOf(learned), requiresEarlyDraws ? maxNanos : Long.MAX_VALUE);
        GLSMBuffers.glDeleteBuffers(vertexData);
        SlowFrameLog.drawnAtLoad(drawn, learned);
        if (requiresEarlyDraws) {
            compareDraws(drawn, programs);
            logDriverCache();
        }
    }

    public static EarlyDraw earlyDraw(DrawState state, Program program) {
        program.getSamplers().assignUnits(program.getProgramId());
        return new EarlyDraw(state, program.getProgramId());
    }

    // Reading a storage block without a buffer may end the process.
    private static int bindPulledVertices() {
        final int buffer = GLSMBuffers.glGenBuffers();
        GLSMBuffers.glBindBufferBase(GL43.GL_SHADER_STORAGE_BUFFER, VertexFetchGenerator.VERTEX_DATA_STORAGE_BINDING, buffer);
        GLSMBuffers.glBufferData(GL43.GL_SHADER_STORAGE_BUFFER, BufferUtils.createByteBuffer(PULLED_VERTEX_BYTES), GL15.GL_STATIC_DRAW);
        return buffer;
    }

    private static List<DrawState> statesToDraw(List<DrawState> learned, Map<String, PackProgram> programs) {
        if (!RenderSystem.requiresEarlyDraws()) return learned;
        final List<DrawState> newestFirst = new ArrayList<>(learned);
        newestFirst.removeIf(state -> !programs.containsKey(state.program()));
        Collections.reverse(newestFirst);
        final Set<DrawState> states = new LinkedHashSet<>(newestFirst);
        states.addAll(builtIn(programs));
        return List.copyOf(states);
    }

    private static List<DrawState> draw(List<EarlyDraw> draws, Set<DrawState> learned, long maxNanos) {
        final List<DrawState> drawn = new ArrayList<>();
        int longDraws = 0;
        final long callStart = System.nanoTime();
        long start = 0;
        int started = 0;
        for (EarlyDraw draw : draws) {
            if (System.nanoTime() - callStart >= maxNanos) break;
            started++;
            final DrawState state = draw.state();
            StartupShaderProgress.program(StringUtils.substringBefore(StringUtils.removeStart(state.program(), IrisCeleritasChunkProgramOverrides.PROGRAM_PREFIX), " ["));
            // Earlier commands must not count as time of this draw.
            if (drawn.isEmpty()) {
                GLSMDraws.glFinish();
                start = System.nanoTime();
            }
            final long nanos = drawOnce(draw);
            if (nanos < 0) continue;
            LOGGER.info("Drew {} draw state in {} ms: {} ({})", learned.contains(state) ? "a learned" : "a built-in", nanos / 1_000_000L, state.program(), state.text());
            drawn.add(state);
            if (nanos >= LONG_DRAW_NANOS) longDraws++;
            // The draw holds the draw lock, which the loading screen's thread needs.
            if (StartupShaderProgress.isOpen()) LockSupport.parkNanos(LOADING_SCREEN_PAUSE_NANOS);
        }
        if (!drawn.isEmpty()) {
            LOGGER.info("Drew {} draw states, {} of them learned, in {} ms, {} took 100 ms or more, {} skipped to limit the load time",
                drawn.size(), drawn.stream().filter(learned::contains).count(), (System.nanoTime() - start) / 1_000_000L, longDraws, draws.size() - started);
        }
        return drawn;
    }

    private static long drawOnce(EarlyDraw draw) {
        final DrawState state = draw.state();
        try {
            final long start = System.nanoTime();
            state.draw(draw.program());
            GLSMDraws.glFinish();
            return System.nanoTime() - start;
        } catch (RuntimeException e) {
            LOGGER.warn("Could not draw a draw state of {}: {}", state.program(), state.text(), e);
            return -1;
        }
    }

    private static List<String> builtInLines() {
        try (InputStream in = SlowDraws.class.getResourceAsStream(BUILT_IN)) {
            if (in == null) throw new IOException("missing from the jar");
            return new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8)).lines().collect(Collectors.toList());
        } catch (IOException e) {
            LOGGER.warn("Could not read {}", BUILT_IN, e);
            return List.of();
        }
    }

    private static List<DrawState> builtIn(Map<String, PackProgram> programs) {
        final Set<DrawState> states = new LinkedHashSet<>();
        for (String line : builtInLines()) {
            final DrawShape shape = DrawShape.parse(line);
            final PackProgram pack = shape != null ? programs.get(shape.program()) : null;
            if (pack == null) continue;
            for (GlFramebuffer framebuffer : List.of(pack.beforeTranslucents(), pack.afterTranslucents())) {
                final DrawState state = shape.on(framebuffer.colorFormats(), framebuffer.depthFormat());
                if (state != null) states.add(state);
            }
        }
        return new ArrayList<>(states);
    }

    private static void compareDraws(List<DrawState> drawn, Map<String, PackProgram> programs) {
        if (compared) return;
        for (DrawState state : drawn) {
            if (!state.program().startsWith(COMPARED_PROGRAM)) continue;
            compared = true;
            final int program = programs.get(state.program()).program().getProgramId();
            final DrawState unused = state.withLongerVertices(UNUSED_VERTEX_BYTES);
            final long first = drawOnce(new EarlyDraw(unused, program));
            final long again = drawOnce(new EarlyDraw(unused, program));
            final long stride = drawOnce(new EarlyDraw(unused.withLongerVertices(UNUSED_VERTEX_BYTES), program));
            final long blend = drawOnce(new EarlyDraw(unused.withBlendFlipped(), program));
            final long fixed = drawWithFixedStateFlipped(new EarlyDraw(unused, program));
            if (first < 0 || again < 0 || stride < 0 || blend < 0 || fixed < 0) return;
            LOGGER.info("Draws of {} with a state never drawn before: first {} ms, again {} ms, only another stride {} ms, only blending flipped {} ms, only fixed state flipped {} ms",
                state.program(), first / 1_000_000L, again / 1_000_000L, stride / 1_000_000L, blend / 1_000_000L, fixed / 1_000_000L);
            return;
        }
    }

    private static long drawWithFixedStateFlipped(EarlyDraw draw) {
        final int depth = GLSMAttribStack.pushState(StateSet.forMask(GL11.GL_ENABLE_BIT | GL11.GL_DEPTH_BUFFER_BIT | GL11.GL_POLYGON_BIT));
        try {
            GLSMEnable.glEnable(GL11.GL_DEPTH_TEST);
            GLSMDepthStencilAlpha.glDepthFunc(GL11.GL_EQUAL);
            GLSMDepthStencilAlpha.glDepthMask(false);
            GLSMRasterizer.glPolygonOffset(1.0F, 1.0F);
            for (int cap : new int[] { GL11.GL_CULL_FACE, GL11.GL_POLYGON_OFFSET_FILL, GL11.GL_STENCIL_TEST }) {
                if (GLSMEnable.glIsEnabled(cap)) {
                    GLSMEnable.glDisable(cap);
                } else {
                    GLSMEnable.glEnable(cap);
                }
            }
            return drawOnce(draw);
        } finally {
            GLSMAttribStack.popStateTo(depth);
        }
    }

    private static void logDriverCache() {
        if (saidDriverCache) return;
        saidDriverCache = true;
        AngelicaWorkers.run(() -> {
            final String local = System.getenv("LOCALAPPDATA");
            if (local != null) {
                logFolder("OglCache in Local", Paths.get(local, "AMD", "OglCache"));
                logFolder("OglCache in LocalLow", Paths.get(local).resolveSibling("LocalLow").resolve("AMD").resolve("OglCache"));
            }
            final String linux = System.getenv("AMD_SHADER_DISK_CACHE_PATH");
            if (linux != null) logFolder(String.valueOf(Paths.get(linux).getFileName()), Paths.get(linux));
        });
    }

    private static void logFolder(String name, Path folder) {
        if (!Files.isDirectory(folder)) return;
        final long[] filesAndBytes = new long[2];
        try {
            Files.walkFileTree(folder, new SimpleFileVisitor<>() {
                @Override
                public FileVisitResult visitFile(Path file, BasicFileAttributes attributes) {
                    filesAndBytes[0]++;
                    filesAndBytes[1] += attributes.size();
                    return FileVisitResult.CONTINUE;
                }

                @Override
                public FileVisitResult visitFileFailed(Path file, IOException e) {
                    return FileVisitResult.CONTINUE;
                }
            });
            LOGGER.info("AMD's shader cache {}: {} files, {} KB", name, filesAndBytes[0], filesAndBytes[1] >> 10);
        } catch (IOException e) {
            // Without the exception: its message has the path, and that names the user.
            LOGGER.info("AMD's shader cache {} could not be read", name);
        }
    }

    // Taken and run under one lock: workers that only locked the write itself could finish in the wrong order.
    static synchronized void finishWrites() {
        for (Runnable write = pendingWrites.poll(); write != null; write = pendingWrites.poll()) write.run();
    }

    private static void write(ShaderDiskCache.Key key, List<DrawState> states) {
        final Set<DrawState> kept = read(key);
        final List<DrawState> before = List.copyOf(kept);
        kept.removeAll(states);
        kept.addAll(states);
        final List<DrawState> after = kept.stream().skip(Math.max(0, kept.size() - MAX_STATES)).toList();
        if (!after.equals(before)) ShaderDiskCache.putString(key, after.stream().map(DrawState::encode).collect(Collectors.joining("\n")));
    }

    private static Set<DrawState> read(ShaderDiskCache.Key key) {
        final Set<DrawState> states = new LinkedHashSet<>();
        final String text = ShaderDiskCache.getString(key);
        if (text == null) return states;
        for (String line : text.split("\n")) {
            final DrawState state = DrawState.decode(line);
            if (state != null) states.add(state);
        }
        return states;
    }

    private static ShaderDiskCache.Key key(String pack) {
        return ShaderDiskCache.key("slow-draws").str(pack).str(ProgramBinaryCache.driverId());
    }
}
