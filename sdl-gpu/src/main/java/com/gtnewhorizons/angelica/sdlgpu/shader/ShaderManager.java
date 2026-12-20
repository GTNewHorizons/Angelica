package com.gtnewhorizons.angelica.sdlgpu.shader;

import com.gtnewhorizons.angelica.config.SystemProperties;
import com.gtnewhorizons.angelica.glsm.GlslTransformUtils;
import com.gtnewhorizons.angelica.glsm.backend.BackendOptions;
import com.gtnewhorizons.angelica.glsm.hooks.GLSMHooks;
import com.gtnewhorizons.angelica.glsm.hooks.PerFrameUniformBlock;
import com.gtnewhorizons.angelica.glsm.hooks.PerFrameUniformBlock.Member;
import com.gtnewhorizons.angelica.glsm.shader.GlslVulkanPreprocess;
import com.gtnewhorizons.angelica.glsm.shader.GlslVulkanPreprocess.Edit;
import com.gtnewhorizons.angelica.glsm.shader.ShaderCacheIO;
import com.gtnewhorizons.angelica.glsm.shader.ShaderDiskCache;
import com.gtnewhorizons.angelica.glsm.shader.ShaderIndex;
import com.gtnewhorizons.angelica.glsm.shader.SpirvCompiler;
import com.gtnewhorizons.angelica.glsm.texture.StorageImageReads;
import com.gtnewhorizons.angelica.glsm.threading.AngelicaWorkers;
import com.gtnewhorizons.angelica.sdlgpu.SDLGPUGate;
import com.gtnewhorizons.angelica.sdlgpu.compute.VertexWriteReplayer;
import com.gtnewhorizons.angelica.sdlgpu.device.Device;
import com.gtnewhorizons.angelica.sdlgpu.frame.ContextState;
import com.gtnewhorizons.angelica.sdlgpu.shader.cross.CrossCompileCache;
import org.taumc.glsl.grammar.GLSLParser;
import com.gtnewhorizons.angelica.sdlgpu.shader.cross.CrossCompileUtil;
import com.gtnewhorizons.angelica.sdlgpu.shader.dxbc.DxbcCrossCompile;
import com.gtnewhorizons.angelica.sdlgpu.shader.msl.MslCrossCompile;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.jetbrains.annotations.Nullable;
import org.lwjgl.sdl.SDL_GPUComputePipelineCreateInfo;
import org.lwjgl.sdl.SDL_GPUShaderCreateInfo;
import org.lwjgl.sdl.SDLError;
import org.lwjgl.PointerBuffer;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.util.shaderc.Shaderc;
import org.lwjgl.util.spvc.Spv;
import org.lwjgl.util.spvc.Spvc;
import org.lwjgl.util.spvc.SpvcReflectedResource;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL30;
import org.lwjgl.opengl.GL32;
import org.lwjgl.opengl.GL43;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.FloatBuffer;
import java.nio.IntBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;
import java.util.function.IntConsumer;
import java.util.function.Supplier;

import static org.lwjgl.sdl.SDLGPU.*;
import static org.lwjgl.system.MemoryStack.*;
import static org.lwjgl.system.MemoryUtil.*;

import it.unimi.dsi.fastutil.booleans.BooleanArrayList;
import it.unimi.dsi.fastutil.ints.Int2IntOpenHashMap;
import it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.ints.IntArrayList;
import it.unimi.dsi.fastutil.ints.IntArrays;
import it.unimi.dsi.fastutil.ints.IntIterator;
import it.unimi.dsi.fastutil.ints.IntOpenHashSet;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import it.unimi.dsi.fastutil.objects.Object2IntOpenHashMap;
import it.unimi.dsi.fastutil.objects.Object2ObjectLinkedOpenHashMap;

/**
 * Manages shader compilation: GLSL -> SPIR-V (via shaderc) -> per-backend (via SPIRV-Cross).
 * Tracks shader/program objects with synthetic GL IDs.
 */
public final class ShaderManager {

    private static final Logger LOG = LogManager.getLogger("Angelica-SDLGPU");

    private final Device device;
    private Consumer<ProgramObject> uniformReleaseListener;

    public void setUniformReleaseListener(Consumer<ProgramObject> listener) { this.uniformReleaseListener = listener; }

    private int nextShaderId = 1;
    private int nextProgramId = 1;
    private final Int2ObjectOpenHashMap<ShaderObject> shaderObjects = new Int2ObjectOpenHashMap<>();
    private final Int2ObjectOpenHashMap<ProgramObject> programObjects = new Int2ObjectOpenHashMap<>();

    private record VertexInputSetKey(int mask, int[] vecSize, int[] baseType) {
        @Override public boolean equals(Object o) {
            if (!(o instanceof VertexInputSetKey k)) return false;
            return mask == k.mask && Arrays.equals(vecSize, k.vecSize) && Arrays.equals(baseType, k.baseType);
        }
        @Override public int hashCode() {
            return (mask * 31 + Arrays.hashCode(vecSize)) * 31 + Arrays.hashCode(baseType);
        }
    }

    private final HashMap<VertexInputSetKey, Integer> vertexInputSetIds = new HashMap<>();
    private int nextVertexInputSetId = 1;

    private int internVertexInputSet(int mask, int[] vecSize, int[] baseType) {
        final VertexInputSetKey key = new VertexInputSetKey(mask, vecSize.clone(), baseType.clone());
        final Integer existing = vertexInputSetIds.get(key);
        if (existing != null) return existing;
        final int id = nextVertexInputSetId++;
        vertexInputSetIds.put(key, id);
        return id;
    }

    private record SourceKey(String source, int glShaderType, PerFrameUniformBlock perFrame, PerFrameUniformBlock perPass) {}
    private record PrewarmHit(ByteBuffer spirv, StageReflection reflection, GraphicsBindingMap graphicsBindingMap, Set<String> boolUniforms, String transformedSource) {}
    private static final int PREWARM_CACHE_MAX = 256;
    private static final Object2ObjectLinkedOpenHashMap<SourceKey, ShaderStageSerializer.Stage> PREWARM_CACHE = new Object2ObjectLinkedOpenHashMap<>();

    private static final int TRANSFORM_CACHE_MAX = 256;
    private static final Object2ObjectLinkedOpenHashMap<SourceKey, PrewarmTransformResult> TRANSFORM_CACHE = new Object2ObjectLinkedOpenHashMap<>();

    public static void clearPrewarmCache() {
        synchronized (PREWARM_CACHE) { PREWARM_CACHE.clear(); }
        synchronized (TRANSFORM_CACHE) { TRANSFORM_CACHE.clear(); }
    }

    static ShaderDiskCache.Key stageKey(String source, int glShaderType, boolean positionChain) {
        return ShaderDiskCache.key("sdl-stage").str(SpirvCompiler.toolchainId()).str(CrossCompileUtil.spvcId()).str(source).i(glShaderType).b(positionChain);
    }

    static ShaderDiskCache.Key prewarmKey(String source, int glShaderType, PerFrameUniformBlock perFrame, PerFrameUniformBlock perPass, boolean positionChain) {
        return appendBlocks(ShaderDiskCache.key("sdl-prewarm").str(SpirvCompiler.toolchainId()).str(CrossCompileUtil.spvcId()).str(source).i(glShaderType).b(BackendOptions.precisePosition()).b(positionChain), perFrame, perPass);
    }

    static ShaderDiskCache.Key transformDiskKey(String source, int glShaderType, PerFrameUniformBlock perFrame, PerFrameUniformBlock perPass) {
        return appendBlocks(ShaderDiskCache.key("sdl-transform").str(source).i(glShaderType).b(BackendOptions.precisePosition()), perFrame, perPass);
    }

    private static ShaderDiskCache.Key appendBlocks(ShaderDiskCache.Key key, PerFrameUniformBlock perFrame, PerFrameUniformBlock perPass) {
        appendBlock(key, perFrame);
        appendBlock(key, perPass);
        return key;
    }

    private static void appendBlock(ShaderDiskCache.Key key, PerFrameUniformBlock block) {
        if (block == null) {
            key.i(-1);
            return;
        }
        key.i(block.members().size());
        for (Member m : block.members()) key.str(m.name()).str(m.type().name());
    }

    private static boolean positionChain(Device device, int glShaderType) {
        return glShaderType == GL20.GL_VERTEX_SHADER && BackendOptions.precisePosition() && device.isVulkan();
    }

    // Must run before remapSpirvForSDLGPU and reflectStage: reflection records word offsets that later patches write through.
    private static SpirvCompiler.Result chainPosition(SpirvCompiler.Result r, boolean positionChain) {
        return positionChain && r.spirv() != null ? new SpirvCompiler.Result(PrecisePositionChain.apply(r.spirv()), r.error(), r.dumpPath()) : r;
    }

    private static boolean isGraphics(int glShaderType) {
        return glShaderType == GL20.GL_VERTEX_SHADER || glShaderType == GL20.GL_FRAGMENT_SHADER;
    }

    private static ShaderStageSerializer.Stage loadStage(ShaderDiskCache.Key key) {
        final byte[] payload = ShaderDiskCache.get(key);
        return payload == null ? null : ShaderStageSerializer.decode(payload);
    }

    private static PrewarmTransformResult loadTransform(ShaderDiskCache.Key key) {
        final byte[] payload = ShaderDiskCache.get(key);
        return payload == null ? null : ShaderStageSerializer.decodeTransform(payload);
    }

    private static void warnSeparateSamplerOnHit(StageReflection reflection, int glShaderType) {
        if (!reflection.extraUniformNames().isEmpty()) {
            warnSeparateSampler(glShaderType == GL20.GL_VERTEX_SHADER ? "vertex" : "fragment");
        }
    }

    private static PrewarmHit lookupPrewarm(String src, int glShaderType) {
        final ShaderStageSerializer.Stage e;
        synchronized (PREWARM_CACHE) {
            e = PREWARM_CACHE.getAndMoveToFirst(new SourceKey(src, glShaderType, GLSMHooks.perFrameUniformBlock, GLSMHooks.perPassUniformBlock));
        }
        if (e == null) return null;
        // per-hit copy: linkProgram patches the returned SPIR-V in place (applyVaryingMatch / applyAttribLocationsAndInputMask)
        return new PrewarmHit(ShaderCacheIO.toNative(e.spirv()), e.reflection(), e.bindingMap(), e.boolUniforms(), e.source());
    }

    public ShaderManager(Device device) {
        this.device = device;
    }

    public int createShader(int type) {
        final int id = nextShaderId++;
        shaderObjects.put(id, new ShaderObject(type));
        return id;
    }

    public void shaderSource(int shader, CharSequence source) {
        final ShaderObject obj = shaderObjects.get(shader);
        if (obj == null) return;
        final Runnable barrier = GLSMHooks.uniformBlockBarrier;
        if (barrier != null && !AngelicaWorkers.isWorkerThread()) barrier.run();
        discardSpirvFuture(obj);

        String raw = source.toString();
        if (!raw.isEmpty() && raw.charAt(raw.length() - 1) == '\0') {
            raw = raw.substring(0, raw.length() - 1);
        }

        final PrewarmHit hit = lookupPrewarm(raw, obj.type);
        if (hit != null) {
            obj.source = hit.transformedSource();
            obj.reflection = hit.reflection();
            obj.graphicsBindingMap = hit.graphicsBindingMap();
            obj.boolUniforms = hit.boolUniforms();
            obj.spirvFuture = CompletableFuture.completedFuture(new AsyncCompile(new SpirvCompiler.Result(hit.spirv(), null, null), hit.graphicsBindingMap(), hit.reflection()));
            return;
        }

        final PerFrameUniformBlock perFrame = GLSMHooks.perFrameUniformBlock;
        final PerFrameUniformBlock perPass = GLSMHooks.perPassUniformBlock;
        final SourceKey transformKey = new SourceKey(raw, obj.type, perFrame, perPass);
        PrewarmTransformResult transformed;
        synchronized (TRANSFORM_CACHE) {
            transformed = TRANSFORM_CACHE.getAndMoveToFirst(transformKey);
        }
        if (transformed == null) {
            final ShaderDiskCache.Key diskKey = ShaderDiskCache.isEnabled() ? transformDiskKey(raw, obj.type, perFrame, perPass) : null;
            if (diskKey != null) transformed = loadTransform(diskKey);
            if (transformed == null) {
                transformed = transformOrNull(raw, obj.type, "shader" + shader, perFrame, perPass);
                if (transformed == null) transformed = new PrewarmTransformResult(raw, Set.of());
                else if (diskKey != null) ShaderDiskCache.put(diskKey, ShaderStageSerializer.encodeTransform(transformed.source(), transformed.boolUniforms()));
            }
            ShaderCacheIO.lruPut(TRANSFORM_CACHE, transformKey, transformed, TRANSFORM_CACHE_MAX);
        }
        obj.boolUniforms = transformed.boolUniforms();
        obj.source = transformed.source();

        final int shaderKind = shaderKindFor(obj);
        final int glType = obj.type;
        final String finalSrc = obj.source;
        final QueuedCompile compile = new QueuedCompile(() -> compileStageAsync(finalSrc, shaderKind, glType, shader, positionChain(device, glType)));
        AngelicaWorkers.run(compile);
        obj.queuedCompile = compile;
        obj.spirvFuture = compile.result;
    }

    private static final class QueuedCompile implements Runnable {
        private final AtomicBoolean claimed = new AtomicBoolean();
        private final Supplier<AsyncCompile> work;
        final CompletableFuture<AsyncCompile> result = new CompletableFuture<>();

        QueuedCompile(Supplier<AsyncCompile> work) {
            this.work = work;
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

        /** Stops the compile if no thread has started it; false when it is running or done. */
        boolean cancel() {
            return claimed.compareAndSet(false, true);
        }
    }

    private static AsyncCompile compileStageAsync(String src, int shaderKind, int glType, int shader, boolean positionChain) {
        final boolean graphics = isGraphics(glType);
        final ShaderDiskCache.Key diskKey = graphics && ShaderDiskCache.isEnabled() ? stageKey(src, glType, positionChain) : null;
        if (diskKey != null) {
            final ShaderStageSerializer.Stage d = loadStage(diskKey);
            if (d != null) {
                warnSeparateSamplerOnHit(d.reflection(), glType);
                return new AsyncCompile(new SpirvCompiler.Result(ShaderCacheIO.toNative(d.spirv()), null, null), d.bindingMap(), d.reflection());
            }
        }
        final SpirvCompiler.Result r = chainPosition(SpirvCompiler.compile(src, shaderKind, "shader" + shader, SpirvCompiler.Options.vulkanForced460Core(), diskKey == null), positionChain);
        if (r.spirv() != null && graphics) {
            final GraphicsBindingMap map = remapSpirvForSDLGPU(r.spirv(), glType);
            final StageReflection reflection = reflectStage(r.spirv(), glType == GL20.GL_VERTEX_SHADER);
            if (diskKey != null && reflection != StageReflection.EMPTY) {
                ShaderDiskCache.put(diskKey, ShaderStageSerializer.encode(ShaderCacheIO.toHeap(r.spirv()), reflection, map, null, null));
            }
            return new AsyncCompile(r, map, reflection);
        }
        return new AsyncCompile(r, null, null);
    }

    private static int shaderKindFor(ShaderObject obj) {
        return shaderKindFor(obj.type);
    }

    static int shaderKindFor(int glShaderType) {
        if (glShaderType == GL20.GL_VERTEX_SHADER) return Shaderc.shaderc_vertex_shader;
        if (glShaderType == GL32.GL_GEOMETRY_SHADER) return Shaderc.shaderc_geometry_shader;
        if (glShaderType == GL43.GL_COMPUTE_SHADER) return Shaderc.shaderc_compute_shader;
        return Shaderc.shaderc_fragment_shader;
    }

    public record PrewarmTransformResult(String source, Set<String> boolUniforms) {}

    public static PrewarmTransformResult applyPrewarmTransformsFull(String transformedSource, int glShaderType, PerFrameUniformBlock perFrame, PerFrameUniformBlock perPass) {
        final PrewarmTransformResult r = transformOrNull(transformedSource, glShaderType, "prewarm", perFrame, perPass);
        return r != null ? r : new PrewarmTransformResult(transformedSource, Set.of());
    }

    private static PrewarmTransformResult transformOrNull(String transformedSource, int glShaderType, String debugName, PerFrameUniformBlock perFrame, PerFrameUniformBlock perPass) {
        final String source = preprocessed(transformedSource, glShaderType);
        final GLSLParser.Translation_unitContext root;
        try {
            root = GlslTransformUtils.parseFullQuiet(source);
        } catch (Exception e) {
            LOG.warn("glsl-transformation-lib parse failed for '{}': {}", debugName, e.getMessage());
            return null;
        }
        return transform(source, 0, root, glShaderType, debugName, perFrame, perPass);
    }

    static String preprocessed(String source, int glShaderType) {
        final String preprocessed = SpirvCompiler.preprocess(source, shaderKindFor(glShaderType), "transform", SpirvCompiler.Options.vulkanForced460Core());
        return preprocessed != null ? preprocessed : source;
    }

    public static PrewarmTransformResult applyPrewarmTransformsFull(String finalSource, GLSLParser.Translation_unitContext bodyTree, int headerLen, int glShaderType, PerFrameUniformBlock perFrame, PerFrameUniformBlock perPass) {
        return transform(finalSource, headerLen, bodyTree, glShaderType, "prewarm", perFrame, perPass);
    }

    private static PrewarmTransformResult transform(String source, int headerLen, GLSLParser.Translation_unitContext tree, int glShaderType, String debugName, PerFrameUniformBlock perFrame, PerFrameUniformBlock perPass) {
        final String body = source.substring(headerLen);
        final ShaderIndex index = new ShaderIndex(tree, body);
        final List<Edit> edits = new ArrayList<>();
        if (isGraphics(glShaderType)) {
            PerFrameBlockInjector.collectEdits(index, perFrame, perPass, edits);
        }
        final GlslVulkanPreprocess.Metadata meta = GlslVulkanPreprocess.collectEdits(index, glShaderType, debugName, true, edits);
        if (glShaderType == GL20.GL_VERTEX_SHADER) {
            // Before ClipZRemap: `precise gl_Position;` must follow the gl_PerVertex redeclaration at the same offset.
            ClipDistanceDeclaration.collectEdits(index, edits);
        }
        if (glShaderType == GL20.GL_VERTEX_SHADER && !ClipZRemap.collectEdits(tree, edits)) {
            LOG.warn("No main() found in vertex shader '{}'; its clip-space depth stays in OpenGL's -1..1 range", debugName);
        }
        final List<TextureDeclarations.Declaration> textureDeclarations = TextureDeclarations.collect(index);
        final Set<String> strippedSamplers = SamplerStripper.collectEdits(index, textureDeclarations, edits);
        final boolean movedSamplers = isGraphics(glShaderType) && SamplerOverflow.collectEdits(index, textureDeclarations, strippedSamplers, debugName, edits);
        if (glShaderType == GL20.GL_FRAGMENT_SHADER) {
            DerivativeHoisting.collectEdits(index, edits);
        }
        final boolean needsSamplerless = meta.needsSamplerless() || movedSamplers;
        if (headerLen == 0) {
            if (movedSamplers && !meta.needsSamplerless()) GlslVulkanPreprocess.addSamplerlessExtension(index, edits);
            return new PrewarmTransformResult(GlslVulkanPreprocess.applyEdits(source, edits), meta.boolUniforms());
        }
        if (edits.isEmpty() && !needsSamplerless) {
            return new PrewarmTransformResult(source, meta.boolUniforms());
        }
        String header = source.substring(0, headerLen);
        if (needsSamplerless) {
            final int nl = header.indexOf('\n');
            header = header.substring(0, nl) + "\n" + GlslVulkanPreprocess.SAMPLERLESS_EXTENSION + header.substring(nl);
        }
        return new PrewarmTransformResult(header + GlslVulkanPreprocess.applyEdits(body, edits), meta.boolUniforms());
    }

    public static void prewarmSpirv(String transformedSource, int glShaderType) {
        prewarmSpirv(transformedSource, null, 0, glShaderType);
    }

    public static void prewarmSpirv(String transformedSource, GLSLParser.Translation_unitContext bodyTree, int headerLen, int glShaderType) {
        if (glShaderType != GL20.GL_VERTEX_SHADER && glShaderType != GL20.GL_FRAGMENT_SHADER
            && glShaderType != GL43.GL_COMPUTE_SHADER && glShaderType != GL32.GL_GEOMETRY_SHADER) {
            return;
        }

        final PerFrameUniformBlock perFrame = GLSMHooks.perFrameUniformBlock;
        final PerFrameUniformBlock perPass = GLSMHooks.perPassUniformBlock;
        final SourceKey key = new SourceKey(transformedSource, glShaderType, perFrame, perPass);
        synchronized (PREWARM_CACHE) {
            if (PREWARM_CACHE.containsKey(key)) return;
        }

        final boolean graphics = isGraphics(glShaderType);
        final boolean positionChain = positionChain(SDLGPUGate.device(), glShaderType);
        final ShaderDiskCache.Key diskKey = ShaderDiskCache.isEnabled() ? prewarmKey(transformedSource, glShaderType, perFrame, perPass, positionChain) : null;
        if (diskKey != null) {
            final ShaderStageSerializer.Stage d = loadStage(diskKey);
            if (d != null) {
                if (graphics) warnSeparateSamplerOnHit(d.reflection(), glShaderType);
                ShaderCacheIO.lruPut(PREWARM_CACHE, key, graphics ? d : new ShaderStageSerializer.Stage(d.spirv(), StageReflection.EMPTY, GraphicsBindingMap.EMPTY, d.boolUniforms(), d.source()), PREWARM_CACHE_MAX);
                return;
            }
        }

        final PrewarmTransformResult pre = bodyTree != null
            ? applyPrewarmTransformsFull(transformedSource, bodyTree, headerLen, glShaderType, perFrame, perPass)
            : applyPrewarmTransformsFull(transformedSource, glShaderType, perFrame, perPass);

        final SpirvCompiler.Result r = chainPosition(SpirvCompiler.compile(pre.source(), shaderKindFor(glShaderType), "prewarm", SpirvCompiler.Options.vulkanForced460Core(), diskKey == null), positionChain);
        if (r.spirv() == null) return;

        try {
            final GraphicsBindingMap graphicsBindingMap = graphics ? remapSpirvForSDLGPU(r.spirv(), glShaderType) : GraphicsBindingMap.EMPTY;
            final StageReflection reflection = graphics ? reflectStage(r.spirv(), glShaderType == GL20.GL_VERTEX_SHADER) : StageReflection.EMPTY;

            final byte[] heap = ShaderCacheIO.toHeap(r.spirv());
            ShaderCacheIO.lruPut(PREWARM_CACHE, key, new ShaderStageSerializer.Stage(heap, reflection, graphicsBindingMap, pre.boolUniforms(), pre.source()), PREWARM_CACHE_MAX);
            if (diskKey != null && (!graphics || reflection != StageReflection.EMPTY)) {
                ShaderDiskCache.put(diskKey, ShaderStageSerializer.encode(heap, reflection, graphicsBindingMap, pre.boolUniforms(), pre.source()));
            }
        } finally {
            memFree(r.spirv());
        }
    }

    public void compileShader(int shader) {
        final ShaderObject obj = shaderObjects.get(shader);
        if (obj == null) return;

        final SpirvCompiler.Result r;
        final boolean alreadyRemapped;
        if (obj.spirvFuture != null) {
            if (obj.queuedCompile != null) {
                obj.queuedCompile.run();
                obj.queuedCompile = null;
            }
            final AsyncCompile compiled = obj.spirvFuture.join();
            obj.spirvFuture = null;
            r = compiled.result();
            if (compiled.graphicsBindingMap() != null) obj.graphicsBindingMap = compiled.graphicsBindingMap();
            if (compiled.reflection() != null) obj.reflection = compiled.reflection();
            alreadyRemapped = true;
        } else {
            r = chainPosition(SpirvCompiler.compile(obj.source, shaderKindFor(obj), "shader" + shader, SpirvCompiler.Options.vulkanForced460Core()), positionChain(device, obj.type));
            alreadyRemapped = false;
        }
        if (r.spirv() == null) {
            obj.infoLog = r.error() == null ? "(no error)" : r.error();
            obj.compiled = false;
            LOG.error("Shader {} compilation failed: {} (dump={})", shader, obj.infoLog, r.dumpPath());
            return;
        }
        if (obj.spirv != null && obj.spirv != r.spirv()) memFree(obj.spirv);
        obj.spirv = r.spirv();
        if (!alreadyRemapped && isGraphics(obj.type)) {
            obj.graphicsBindingMap = remapSpirvForSDLGPU(obj.spirv, obj.type);
            obj.reflection = reflectStage(obj.spirv, obj.isVertex());
        }
        obj.compiled = true;
        obj.infoLog = "";
    }

    public void deleteShader(int shader) {
        final ShaderObject obj = shaderObjects.get(shader);
        if (obj == null) return;
        if (obj.attachCount > 0) {
            obj.deletePending = true;
            return;
        }
        shaderObjects.remove(shader);
        discardSpirvFuture(obj);
        if (obj.spirv != null) memFree(obj.spirv);
    }

    private void releaseShaderAttachment(int shader) {
        if (shader == 0) return;
        final ShaderObject obj = shaderObjects.get(shader);
        if (obj == null) return;
        if (obj.attachCount > 0) obj.attachCount--;
        if (obj.deletePending && obj.attachCount == 0) {
            shaderObjects.remove(shader);
            discardSpirvFuture(obj);
            if (obj.spirv != null) memFree(obj.spirv);
        }
    }

    private static void discardSpirvFuture(ShaderObject obj) {
        final CompletableFuture<AsyncCompile> future = obj.spirvFuture;
        if (future == null) return;
        obj.spirvFuture = null;
        final QueuedCompile queued = obj.queuedCompile;
        obj.queuedCompile = null;
        if (queued != null && queued.cancel()) return;
        future.thenAccept(ShaderManager::freeSpirvResult);
    }

    private static void freeSpirvResult(AsyncCompile compiled) {
        if (compiled != null && compiled.result().spirv() != null) memFree(compiled.result().spirv());
    }

    private record AsyncCompile(SpirvCompiler.Result result, GraphicsBindingMap graphicsBindingMap, StageReflection reflection) {}

    public boolean isCompiled(int shader) {
        final ShaderObject obj = shaderObjects.get(shader);
        return obj != null && obj.compiled;
    }

    public String getShaderInfoLog(int shader) {
        final ShaderObject obj = shaderObjects.get(shader);
        return obj != null ? obj.infoLog : "";
    }

    public int getShaderType(int shader) {
        final ShaderObject obj = shaderObjects.get(shader);
        return obj != null ? obj.type : 0;
    }

    public String getShaderSource(int shader) {
        final ShaderObject obj = shaderObjects.get(shader);
        return obj != null ? obj.source : "";
    }

    public int createProgram() {
        final int id = nextProgramId++;
        programObjects.put(id, new ProgramObject());
        return id;
    }

    public void attachShader(int program, int shader) {
        final ProgramObject prog = programObjects.get(program);
        final ShaderObject shObj = shaderObjects.get(shader);
        if (prog == null || shObj == null) return;

        final int oldSlot;
        if (shObj.isVertex())        { oldSlot = prog.vertexShader;   prog.vertexShader   = shader; }
        else if (shObj.isGeometry()) { oldSlot = prog.geometryShader; prog.geometryShader = shader; }
        else if (shObj.isCompute())  { oldSlot = prog.computeShader;  prog.computeShader  = shader; }
        else                         { oldSlot = prog.fragmentShader; prog.fragmentShader = shader; }

        if (oldSlot == shader) return;
        if (oldSlot != 0) {
            final ShaderObject oldObj = shaderObjects.get(oldSlot);
            if (oldObj != null && oldObj.attachCount > 0) oldObj.attachCount--;
        }
        shObj.attachCount++;
    }

    private static String stageLinkError(String stage, ShaderObject obj) {
        return stage + (obj == null ? " shader missing" : " shader not compiled");
    }

    public void linkProgram(int program) {
        final ProgramObject prog = programObjects.get(program);
        if (prog == null) return;

        if (prog.computeShader != 0 && prog.vertexShader == 0 && prog.fragmentShader == 0) {
            linkComputeProgram(program, prog);
            return;
        }

        final ShaderObject vs = shaderObjects.get(prog.vertexShader);
        final ShaderObject fs = shaderObjects.get(prog.fragmentShader);
        final ShaderObject gs = prog.geometryShader != 0 ? shaderObjects.get(prog.geometryShader) : null;

        final boolean vertexBad = vs == null || !vs.compiled;
        final boolean fragmentBad = fs == null || !fs.compiled;
        if (vertexBad || fragmentBad) {
            prog.linked = false;
            prog.infoLog = !fragmentBad ? stageLinkError("Vertex", vs) : !vertexBad ? stageLinkError("Fragment", fs) : stageLinkError("Vertex", vs) + "; " + stageLinkError("Fragment", fs);
            return;
        }

        if (gs != null && !gs.compiled) {
            prog.linked = false;
            prog.infoLog = "Geometry shader not compiled";
            return;
        }

        releaseProgramGpuResources(prog);

        prog.vertexSpirv = copyBuffer(vs.spirv);
        prog.fragmentSpirv = copyBuffer(fs.spirv);
        prog.vertexSource = vs.source;
        prog.fragmentSource = fs.source;
        prog.vertexReflection = vs.reflection;
        prog.maxFragOutputLocation = fs.reflection.maxOutputLocation();
        dumpLinkedSource(program, vs.source, fs.source);

        applyVaryingMatch(prog.fragmentSpirv, vs.reflection, fs.reflection);
        applyAttribLocationsAndInputMask(prog, vs.reflection);
        prog.vertexInputSetId = internVertexInputSet(prog.vertexInputMask, prog.vertexInputVecSize, prog.vertexInputBaseType);

        prog.vertexResources = vs.reflection.counts();
        prog.fragmentResources = fs.reflection.counts();
        prog.vertexGraphicsBindingMap = vs.graphicsBindingMap;
        prog.fragmentGraphicsBindingMap = fs.graphicsBindingMap;
        prog.vertexSamplerNames = vs.reflection.samplerNames();
        prog.fragmentSamplerNames = fs.reflection.samplerNames();
        prog.samplerUnitsDirty = true;
        prog.allSamplerNames.clear();
        prog.allSamplerNames.addAll(prog.vertexSamplerNames);
        prog.allSamplerNames.addAll(prog.fragmentSamplerNames);
        prog.allImageNames.clear();
        prog.hasReadMovedSamplers = false;
        applyStageImages(prog, vs.reflection, true);
        applyStageImages(prog, fs.reflection, false);
        prog.imageTextureUnits.clear();
        prog.applyBufferTextures(vs.reflection.bufferTextureNames(), fs.reflection.bufferTextureNames());
        prog.boolUniforms.clear();
        prog.boolUniforms.addAll(vs.boolUniforms);
        prog.boolUniforms.addAll(fs.boolUniforms);
        if (gs != null) prog.boolUniforms.addAll(gs.boolUniforms);
        LOG.debug("Program {} resources: VS={} FS={} vsSamplers={} fsSamplers={}", program,
            prog.vertexResources, prog.fragmentResources, prog.vertexSamplerNames, prog.fragmentSamplerNames);
        if (gs != null) {
            LOG.warn("Program {} has geometry shader attached -- GS emulation not yet implemented, GS will be ignored", program);
        }
        if (prog.vertexGraphicsBindingMap.rwStorageTextureGlSlots().length > 0
                || prog.fragmentGraphicsBindingMap.rwStorageTextureGlSlots().length > 0) {
            LOG.error("Program {} has a graphics-stage RW storage image (SDL_GPU unsupported); ensure RwImageStoreExtractor stripped it. Rejecting link.", program);
            prog.linked = false;
            prog.infoLog = "graphics-stage RW storage image present";
            return;
        }
        String overBudget = slotBudgetError("vertex", prog.vertexResources, prog.vertexImageIsMovedSampler);
        if (overBudget == null) overBudget = slotBudgetError("fragment", prog.fragmentResources, prog.fragmentImageIsMovedSampler);
        if (overBudget != null) {
            rejectLink(program, prog, overBudget);
            return;
        }

        prog.linked = true;
        prog.infoLog = "";

        applyUboMembers(prog, vs.reflection, true);
        applyUboMembers(prog, fs.reflection, false);
        applyBlockMembers(prog, vs.reflection);
        applyBlockMembers(prog, fs.reflection);
        registerExtraNames(prog, vs.reflection);
        registerExtraNames(prog, fs.reflection);

        registerSamplerLocations(prog, vs.reflection, fs.reflection);
        for (final String name : prog.allImageNames) ensureLocation(prog, name);
        for (final String name : prog.allBufferTextureNames) ensureLocation(prog, name);
        registerMovedSamplerLocations(prog, prog.vertexImageNames, prog.vertexMovedSamplerRead);
        registerMovedSamplerLocations(prog, prog.fragmentImageNames, prog.fragmentMovedSamplerRead);

        prog.buildUniformSlotArrays();

    }

    private static void applyStageImages(ProgramObject prog, StageReflection stage, boolean vertex) {
        final List<String> reflected = stage.storageImageNames();
        final List<String> names = new ArrayList<>(reflected.size());
        final boolean[] moved = new boolean[reflected.size()];
        final boolean[] read = new boolean[reflected.size()];
        for (int i = 0; i < reflected.size(); i++) {
            final String name = reflected.get(i);
            if (SamplerOverflow.isMoved(name)) {
                final String original = SamplerOverflow.originalName(name);
                names.add(original);
                moved[i] = true;
                read[i] = !stage.unusedSamplerNames().contains(name);
                prog.hasReadMovedSamplers |= read[i];
                prog.allSamplerNames.add(original);
            } else {
                names.add(name);
                prog.allImageNames.add(name);
            }
        }
        if (vertex) {
            prog.vertexImageNames = names;
            prog.vertexImageIsMovedSampler = moved;
            prog.vertexMovedSamplerRead = read;
        } else {
            prog.fragmentImageNames = names;
            prog.fragmentImageIsMovedSampler = moved;
            prog.fragmentMovedSamplerRead = read;
        }
    }

    private static void registerMovedSamplerLocations(ProgramObject prog, List<String> imageNames, boolean[] read) {
        for (int i = 0; i < read.length; i++) {
            if (read[i]) ensureLocation(prog, imageNames.get(i));
        }
    }

    private static @Nullable String slotBudgetError(String stage, ResourceCounts counts, boolean[] movedSamplers) {
        if (counts.numSamplers() > SamplerOverflow.SAMPLER_SLOTS) {
            int moved = 0;
            for (boolean m : movedSamplers) if (m) moved++;
            final String limit = "Too many " + stage + " shader texture samplers (" + counts.numSamplers() + ", maximum " + SamplerOverflow.SAMPLER_SLOTS + ")";
            return moved == 0 ? limit : limit + ", even after moving " + moved + " that are only read through texelFetch/textureSize to texture slots";
        }
        if (counts.numStorageTextures() > SamplerOverflow.TEXTURE_SLOTS) {
            return stage + " shader reads " + counts.numStorageTextures() + " images and textures without a sampler but SDL_GPU binds at most "
                + SamplerOverflow.TEXTURE_SLOTS + " per stage";
        }
        if (counts.numStorageBuffers() > ContextState.MAX_STORAGE_BUFFERS_PER_STAGE) {
            return stage + " shader reads " + counts.numStorageBuffers() + " storage buffers but SDL_GPU binds at most "
                + ContextState.MAX_STORAGE_BUFFERS_PER_STAGE + " per stage";
        }
        return null;
    }

    private static @Nullable String computeSlotBudgetError(StageReflection refl) {
        if (refl.numReadonlyStorageBuffers() > ContextState.MAX_STORAGE_BUFFERS_PER_STAGE) {
            return "compute shader reads " + refl.numReadonlyStorageBuffers() + " readonly storage buffers but SDL_GPU binds at most "
                + ContextState.MAX_STORAGE_BUFFERS_PER_STAGE;
        }
        if (refl.numReadwriteStorageBuffers() > ContextState.MAX_COMPUTE_WRITE_BUFFERS) {
            return "compute shader writes " + refl.numReadwriteStorageBuffers() + " storage buffers but SDL_GPU binds at most "
                + ContextState.MAX_COMPUTE_WRITE_BUFFERS;
        }
        return null;
    }

    private static void rejectLink(int program, ProgramObject prog, String reason) {
        LOG.error("Program {}: {}. Rejecting link.", program, reason);
        prog.linked = false;
        prog.infoLog = reason;
    }

    private void linkComputeProgram(int program, ProgramObject prog) {
        final ShaderObject cs = shaderObjects.get(prog.computeShader);
        if (cs == null || !cs.compiled || cs.spirv == null) {
            prog.linked = false;
            prog.infoLog = "Compute shader not compiled";
            return;
        }

        releaseProgramGpuResources(prog);

        prog.computeSpirv = copyBuffer(cs.spirv);
        prog.computeBindingMap = remapSpirvForComputeSDLGPU(prog.computeSpirv);
        final StageReflection refl = cs.reflection != StageReflection.EMPTY ? cs.reflection : reflectStage(prog.computeSpirv, false);
        if (!validateComputeBindingMap(prog.computeBindingMap, program, refl.bufferTextureNames())) {
            prog.linked = false;
            prog.infoLog = "Compute shader has out-of-range layout(binding=N); see prior log for details";
            return;
        }

        final String computeOverBudget = computeSlotBudgetError(refl);
        if (computeOverBudget != null) {
            rejectLink(program, prog, computeOverBudget);
            return;
        }

        final ResourceCounts counts = refl.counts();
        prog.computeResources = counts;

        prog.vertexSamplerNames = List.of();
        prog.fragmentSamplerNames = refl.samplerNames();
        prog.samplerUnitsDirty = true;
        prog.allSamplerNames.clear();
        prog.allSamplerNames.addAll(refl.samplerNames());
        prog.vertexImageNames = List.of();
        prog.vertexImageIsMovedSampler = ProgramObject.NO_FLAGS;
        prog.vertexMovedSamplerRead = ProgramObject.NO_FLAGS;
        prog.allImageNames.clear();
        prog.hasReadMovedSamplers = false;
        applyStageImages(prog, refl, false);
        prog.imageTextureUnits.clear();
        prog.applyBufferTextures(List.of(), refl.bufferTextureNames());
        prog.boolUniforms.clear();
        prog.boolUniforms.addAll(cs.boolUniforms);

        applyUboMembers(prog, refl, false);
        registerExtraNames(prog, refl);
        registerSamplerLocations(prog, refl);
        for (final String name : prog.allImageNames) ensureLocation(prog, name);
        for (final String name : prog.allBufferTextureNames) ensureLocation(prog, name);
        prog.buildUniformSlotArrays();

        final long handle = createComputePipeline(program, prog.computeSpirv, refl);
        if (handle == 0) {
            LOG.error("Failed to create SDL GPU compute pipeline for program {}: {}", program, SDLError.SDL_GetError());
            prog.linked = false;
            prog.infoLog = "Compute pipeline creation failed: " + SDLError.SDL_GetError();
            return;
        }
        prog.sdlComputePipeline = handle;
        prog.computeSource = cs.source;

        prog.linked = true;
        prog.infoLog = "";
    }

    private long createComputePipeline(int program, ByteBuffer spirv, StageReflection refl) {
        final ResourceCounts counts = refl.counts();
        final int[] localSize = CrossCompileUtil.parseLocalSize(spirv);
        final CrossCompiled cc = crossCompile(spirv, GL43.GL_COMPUTE_SHADER);

        try (var stack = stackPush()) {
            final SDL_GPUComputePipelineCreateInfo ci = SDL_GPUComputePipelineCreateInfo.calloc(stack)
                .code(cc.code())
                .entrypoint(stack.ASCII(cc.entrypoint()))
                .format(cc.targetFormat())
                .num_samplers(counts.numSamplers())
                .num_readonly_storage_textures(refl.numReadonlyStorageTextures())
                .num_readonly_storage_buffers(refl.numReadonlyStorageBuffers())
                .num_readwrite_storage_textures(refl.numReadwriteStorageTextures())
                .num_readwrite_storage_buffers(refl.numReadwriteStorageBuffers())
                .num_uniform_buffers(counts.numUBOs())
                .threadcount_x(localSize[0]).threadcount_y(localSize[1]).threadcount_z(localSize[2]);

            LOG.debug("Creating SDL compute pipeline: program={} fmt=0x{} entry={} samplers={} ubos={} ssbo(ro/rw)={}/{} storTex(ro/rw)={}/{} localSize={}x{}x{}",
                program, Integer.toHexString(cc.targetFormat()), cc.entrypoint(),
                counts.numSamplers(), counts.numUBOs(),
                refl.numReadonlyStorageBuffers(), refl.numReadwriteStorageBuffers(),
                refl.numReadonlyStorageTextures(), refl.numReadwriteStorageTextures(),
                localSize[0], localSize[1], localSize[2]);

            return SDL_CreateGPUComputePipeline(device.getDevice(), ci);
        } finally {
            if (cc.ownsCode()) memFree(cc.code());
        }
    }

    public ComputeAliasVariant getOrBuildComputeAliasVariant(int program, ProgramObject prog, int[] imageBySampler, int samplers, int[] formatByImage, int images) {
        final ArrayList<ComputeAliasVariant> variants = prog.computeAliasVariants;
        for (int i = 0; i < variants.size(); i++) {
            final ComputeAliasVariant v = variants.get(i);
            if (v.matches(imageBySampler, samplers, formatByImage, images)) return v;
        }
        final ComputeAliasVariant built = new ComputeAliasVariant(imageBySampler, samplers, formatByImage, images);
        buildComputeAliasVariant(program, prog, built);
        variants.add(built);
        return built;
    }

    private void buildComputeAliasVariant(int program, ProgramObject prog, ComputeAliasVariant v) {
        final ComputeBindingMap base = prog.computeBindingMap;
        final List<ComputeSamplerAliasRewrite.Alias> aliases = new ArrayList<>();
        for (int i = 0; i < v.imageBySampler.length; i++) {
            final int j = v.imageBySampler[i];
            if (j < 0) continue;
            final String sampler = base.samplerNames()[i];
            final String format = StorageImageReads.formatQualifier(v.formatByImage[j]);
            if (format == null) {
                warnComputeAlias(program, base, i, "its texture's format 0x" + Integer.toHexString(v.formatByImage[j]) + " has no GLSL image format");
                return;
            }
            aliases.add(new ComputeSamplerAliasRewrite.Alias(sampler, base.rwStorageTextureNames()[j], format));
        }
        int first = 0;
        while (v.imageBySampler[first] < 0) first++;
        final String preprocessed = SpirvCompiler.preprocess(prog.computeSource, Shaderc.shaderc_compute_shader, "alias" + program, SpirvCompiler.Options.vulkanForced460Core());
        if (preprocessed == null) {
            warnComputeAlias(program, base, first, "the compute source failed to preprocess");
            return;
        }
        final ComputeSamplerAliasRewrite.Result rewritten = ComputeSamplerAliasRewrite.rewrite(preprocessed, aliases);
        if (rewritten.source() == null) {
            final int failed = Arrays.asList(base.samplerNames()).indexOf(rewritten.sampler());
            warnComputeAlias(program, base, failed >= 0 ? failed : first, rewritten.reason());
            return;
        }
        if (SystemProperties.dumpShaders()) dumpPatched("computealias_" + program + "_" + prog.computeAliasVariants.size() + ".csh", rewritten.source(), "compute sampler alias variant", program);
        final SpirvCompiler.Result r = SpirvCompiler.compile(rewritten.source(), Shaderc.shaderc_compute_shader, "alias" + program, SpirvCompiler.Options.vulkanForced460Core());
        if (r.spirv() == null) {
            warnComputeAlias(program, base, first, "the rewritten shader failed to compile: " + r.error());
            return;
        }
        try {
            final ComputeBindingMap map = aliasBindingMap(base, remapSpirvForComputeSDLGPU(r.spirv()), v.imageBySampler);
            if (map == null) {
                warnComputeAlias(program, base, first, "the rewritten shader binds resources other than the original minus its aliased samplers");
                return;
            }
            final long pipeline = createComputePipeline(program, r.spirv(), reflectStage(r.spirv(), false));
            if (pipeline == 0) {
                warnComputeAlias(program, base, first, "its pipeline creation failed: " + SDLError.SDL_GetError());
                return;
            }
            v.pipeline = pipeline;
            v.bindingMap = map;
            LOG.debug("Compute program {} reads {} through the read-write images bound to the same textures", program, aliases);
        } finally {
            memFree(r.spirv());
        }
    }

    private static @Nullable ComputeBindingMap aliasBindingMap(ComputeBindingMap base, ComputeBindingMap compiled, int[] imageBySampler) {
        int aliased = 0;
        for (int j : imageBySampler) if (j >= 0) aliased++;
        final int[] samplerSlots = baseSlotsByName(base.samplerNames(), base.samplerGlSlots(), compiled.samplerNames(), imageBySampler);
        final int[] roSlots = baseSlotsByName(base.roStorageTextureNames(), base.roStorageTextureGlSlots(), compiled.roStorageTextureNames(), null);
        final int[] rwSlots = baseSlotsByName(base.rwStorageTextureNames(), base.rwStorageTextureGlSlots(), compiled.rwStorageTextureNames(), null);
        if (samplerSlots == null || roSlots == null || rwSlots == null
                || compiled.samplerNames().length != base.samplerNames().length - aliased
                || compiled.roStorageTextureNames().length != base.roStorageTextureNames().length
                || compiled.rwStorageTextureNames().length != base.rwStorageTextureNames().length
                || !Arrays.equals(compiled.roSsboGlSlots(), base.roSsboGlSlots())
                || !Arrays.equals(compiled.rwSsboGlSlots(), base.rwSsboGlSlots())
                || !Arrays.equals(compiled.uboIsDefaultBlock(), base.uboIsDefaultBlock())
                || !Arrays.equals(compiled.uboSizes(), base.uboSizes())) {
            return null;
        }
        for (int i = 0; i < base.uboGlSlots().length; i++) {
            if (!base.uboIsDefaultBlock()[i] && base.uboGlSlots()[i] != compiled.uboGlSlots()[i]) return null;
        }
        return new ComputeBindingMap(samplerSlots, roSlots, rwSlots, compiled.roSsboGlSlots(), compiled.rwSsboGlSlots(), compiled.uboGlSlots(),
            compiled.samplerNames(), compiled.roStorageTextureNames(), compiled.rwStorageTextureNames(), compiled.uboIsDefaultBlock(), compiled.uboSizes(),
            compiled.roStorageTextureFormats(), compiled.rwStorageTextureFormats(), compiled.roStorageTextureTargets(), compiled.rwStorageTextureTargets());
    }

    private static int @Nullable [] baseSlotsByName(String[] baseNames, int[] baseSlots, String[] names, int @Nullable [] excluded) {
        final int[] slots = new int[names.length];
        for (int i = 0; i < names.length; i++) {
            int k = 0;
            while (k < baseNames.length && !baseNames[k].equals(names[i])) k++;
            if (k == baseNames.length || excluded != null && excluded[k] >= 0) return null;
            slots[i] = baseSlots[k];
        }
        return slots;
    }

    private final LongOpenHashSet computeAliasWarned = new LongOpenHashSet();

    public void warnComputeAlias(int program, ComputeBindingMap map, int sampler, String reason) {
        if (!computeAliasWarned.add((long) program << 32 | sampler)) return;
        LOG.warn("Compute program {} samples '{}' from a texture it also binds as a read-write image; keeping the original shader, so Vulkan reads it in the wrong layout, because {}",
            program, map.samplerNames()[sampler], reason);
    }


    static void applyUboMembers(ProgramObject prog, StageReflection refl, boolean isVertex) {
        if (refl.uboSize() > 0) {
            if (isVertex) prog.vertexUboSize = refl.uboSize();
            else prog.fragmentUboSize = refl.uboSize();
        }
        for (UboMember m : refl.uboMembers()) {
            final int loc = ensureLocation(prog, m.name(), m.arrayLen());
            final UniformMemberInfo info = new UniformMemberInfo(
                m.offset(), m.size(), m.arrayStride(), isVertex,
                m.vectorSize(), m.columns(), m.baseType(), m.arrayLen()
            );
            prog.locationToMemberInfo.put(loc, info);
            if (isVertex) prog.vertexMemberInfo.put(loc, info);
            else prog.fragmentMemberInfo.put(loc, info);
        }
    }

    static void applyBlockMembers(ProgramObject prog, StageReflection refl) {
        for (int b = 0; b < BLOCK_COUNT; b++) {
            final BlockReflection block = refl.blocks()[b];
            if (block.members().isEmpty()) continue;
            prog.blockSize[b] = Math.max(prog.blockSize[b], block.size());
            prog.blockBinding[b] = block.binding();
            for (UboMember m : block.members()) {
                final int loc = ensureLocation(prog, m.name(), m.arrayLen());
                if (prog.blockMemberInfo[b].containsKey(loc)) continue;
                prog.blockMemberInfo[b].put(loc, new UniformMemberInfo(
                    m.offset(), m.size(), m.arrayStride(), false,
                    m.vectorSize(), m.columns(), m.baseType(), m.arrayLen()));
            }
        }
    }

    private static void registerExtraNames(ProgramObject prog, StageReflection refl) {
        for (String name : refl.extraUniformNames()) ensureLocation(prog, name);
    }

    private static int ensureLocation(ProgramObject prog, String name) {
        return ensureLocation(prog, name, 1);
    }

    private static int ensureLocation(ProgramObject prog, String name, int arrayLen) {
        final int existing = prog.nameToLocation.getInt(name);
        if (existing != -1) {
            final int registered = Math.max(1, prog.arrayLenByLocation.get(existing));
            if (registered == arrayLen) return existing;
            retireLocations(prog, existing, registered);
        }
        final int loc = prog.nextUniformLocation;
        prog.nextUniformLocation += arrayLen;
        prog.nameToLocation.put(name, loc);
        prog.locationToName.put(loc, name);
        for (int i = 1; i < arrayLen; i++) prog.locationToName.put(loc + i, name + "[" + i + "]");
        if (arrayLen > 1) prog.arrayLenByLocation.put(loc, arrayLen);
        return loc;
    }

    private static void retireLocations(ProgramObject prog, int base, int len) {
        prog.arrayLenByLocation.remove(base);
        for (int i = 0; i < len; i++) prog.locationToName.remove(base + i);
        prog.locationToMemberInfo.remove(base);
        prog.vertexMemberInfo.remove(base);
        prog.fragmentMemberInfo.remove(base);
        for (int b = 0; b < BLOCK_COUNT; b++) prog.blockMemberInfo[b].remove(base);
    }

    private static void applyVaryingMatch(ByteBuffer fragmentSpirv, StageReflection vs, StageReflection fs) {
        if (vs.vsOutputs().isEmpty() || fs.fsInputs().isEmpty() || fragmentSpirv == null) return;
        final HashMap<String, Integer> vsOutLocs = new HashMap<>(vs.vsOutputs().size() * 2);
        for (VsOutput o : vs.vsOutputs()) vsOutLocs.put(o.name(), o.originalLocation());
        final IntBuffer fsBuf = fragmentSpirv.asIntBuffer();
        for (FsInput fi : fs.fsInputs()) {
            final Integer vsLoc = vsOutLocs.get(fi.name());
            if (vsLoc == null || vsLoc == fi.originalLocation()) continue;
            if (fsBuf.get(fi.binaryOffset()) != fi.originalLocation()) {
                LOG.error("applyVaryingMatch: SPIR-V binary offset sanity check failed for '{}' (expected {}, got {})", fi.name(), fi.originalLocation(), fsBuf.get(fi.binaryOffset()));
                continue;
            }
            fsBuf.put(fi.binaryOffset(), vsLoc);
        }
    }

    static void applyAttribLocationsAndInputMask(ProgramObject prog, StageReflection vs) {
        prog.resolvedAttribLocations.clear();
        prog.activeAttribNames = null;
        if (vs.vsInputs().isEmpty() || prog.vertexSpirv == null) return;
        prog.vertexInputMask = patchAttribLocations(prog.vertexSpirv, vs, prog.attribLocationBindings,
            prog.vertexInputVecSize, prog.vertexInputBaseType, prog.vertexInputName, prog.resolvedAttribLocations);
    }

    private static int patchAttribLocations(ByteBuffer spirv, StageReflection vs, Object2IntOpenHashMap<String> bindings, int[] outVecSize, int[] outBaseType, String[] outName, Object2IntOpenHashMap<String> resolvedOut) {
        final IntBuffer vsBuf = spirv.asIntBuffer();
        final List<VsInput> inputs = vs.vsInputs();
        final int count = inputs.size();
        final int[] finalLoc = new int[count];
        int taken = 0;

        for (final IntIterator it = bindings.values().iterator(); it.hasNext(); ) {
            final int bound = it.nextInt();
            if (bound >= 0 && bound < ContextState.MAX_VERTEX_ATTRIBS) taken |= 1 << bound;
        }
        for (int i = 0; i < count; i++) {
            finalLoc[i] = bindings.getInt(inputs.get(i).name());
        }

        int movers = 0;
        for (int i = 0; i < count; i++) {
            if (finalLoc[i] != -1) continue;
            final int original = inputs.get(i).originalLocation();
            if (original >= 0 && original < ContextState.MAX_VERTEX_ATTRIBS && (taken & (1 << original)) == 0) {
                finalLoc[i] = original;
                taken |= 1 << original;
            } else {
                movers++;
            }
        }

        for (int n = 0; n < movers; n++) {
            int pick = -1;
            for (int i = 0; i < count; i++) {
                if (finalLoc[i] == -1 && (pick == -1 || inputs.get(i).originalLocation() < inputs.get(pick).originalLocation())) {
                    pick = i;
                }
            }
            final int free = Integer.numberOfTrailingZeros(~taken);
            if (free >= ContextState.MAX_VERTEX_ATTRIBS) {
                LOG.error("applyAttribLocations: no free vertex attribute slot for '{}'; leaving it at {}", inputs.get(pick).name(), inputs.get(pick).originalLocation());
                finalLoc[pick] = inputs.get(pick).originalLocation();
            } else {
                finalLoc[pick] = free;
                taken |= 1 << free;
            }
        }

        int mask = 0;
        int seen = 0;
        if (outName != null) Arrays.fill(outName, null);
        for (int i = 0; i < count; i++) {
            final VsInput vi = inputs.get(i);
            int loc = finalLoc[i];
            if (loc != vi.originalLocation()) {
                if (vsBuf.get(vi.binaryOffset()) != vi.originalLocation()) {
                    LOG.error("applyAttribLocations: sanity check failed for '{}' (expected {}, got {})", vi.name(), vi.originalLocation(), vsBuf.get(vi.binaryOffset()));
                    loc = vi.originalLocation();
                } else {
                    vsBuf.put(vi.binaryOffset(), loc);
                }
            }
            finalLoc[i] = loc;
            if (resolvedOut != null) resolvedOut.put(vi.name(), loc);
            if (loc < 0 || loc >= ContextState.MAX_VERTEX_ATTRIBS) continue;
            if ((seen & (1 << loc)) != 0) {
                LOG.error("applyAttribLocations: '{}' and '{}' both resolved to location {}", inputNameAtLocation(inputs, finalLoc, i, loc), vi.name(), loc);
            }
            seen |= 1 << loc;
            mask |= 1 << loc;
            outVecSize[loc] = vi.vecSize();
            outBaseType[loc] = vi.baseType();
            if (outName != null) outName[loc] = vi.name();
        }
        return mask;
    }

    private static String inputNameAtLocation(List<VsInput> inputs, int[] finalLoc, int limit, int loc) {
        for (int i = 0; i < limit; i++) {
            if (finalLoc[i] == loc) return inputs.get(i).name();
        }
        return "<unknown>";
    }

    public VertexVariant getOrBuildVertexVariant(int program, long key, List<UscaledRetype.Attrib> attribs) {
        final ProgramObject prog = programObjects.get(program);
        if (prog == null || !prog.linked || prog.vertexSource.isEmpty()) return null;
        final VertexVariant hit = prog.vertexVariants.get(key);
        if (hit != null) return hit;
        if (prog.vertexVariantFailed.contains(key)) return null;

        final VertexVariant built = buildVertexVariant(program, prog, attribs);
        if (built == null) {
            prog.vertexVariantFailed.add(key);
            return null;
        }
        prog.vertexVariants.put(key, built);
        return built;
    }

    private static ShaderDiskCache.Key variantKey(String vertexSource, List<UscaledRetype.Attrib> attribs, boolean positionChain) {
        final ShaderDiskCache.Key key = ShaderDiskCache.key("sdl-vertex-variant").str(SpirvCompiler.toolchainId()).str(CrossCompileUtil.spvcId())
            .str(vertexSource).b(positionChain).i(attribs.size());
        for (UscaledRetype.Attrib a : attribs) {
            key.str(a.name()).i(a.location()).i(a.declVecSize()).i(a.boundVecSize()).i(a.signed() ? 1 : 0);
        }
        return key;
    }

    private VertexVariant buildVertexVariant(int program, ProgramObject prog, List<UscaledRetype.Attrib> attribs) {
        final boolean positionChain = positionChain(device, GL20.GL_VERTEX_SHADER);
        final ShaderDiskCache.Key diskKey = ShaderDiskCache.isEnabled() ? variantKey(prog.vertexSource, attribs, positionChain) : null;
        final ShaderStageSerializer.Stage cached = diskKey != null ? loadStage(diskKey) : null;
        final ShaderStageSerializer.Stage stage = cached != null ? cached : compileVertexVariant(program, prog.vertexSource, attribs, diskKey, positionChain);
        if (stage == null) return null;

        final StageReflection refl = stage.reflection();
        if (!sameVaryingLayout(prog.vertexReflection.vsOutputs(), refl.vsOutputs())) {
            LOG.error("Vertex attribute conversion: program {} variant changed VS output locations; the fragment stage is patched against the base layout. Falling back to normalized coercion.", program);
            return null;
        }
        final VertexVariant v = new VertexVariant();
        v.spirv = ShaderCacheIO.toNative(stage.spirv());

        final Object2IntOpenHashMap<String> bindings = new Object2IntOpenHashMap<>(prog.attribLocationBindings);
        bindings.defaultReturnValue(-1);
        for (UscaledRetype.Attrib a : attribs) bindings.put(a.name() + UscaledRetype.SUFFIX, a.location());
        v.inputMask = patchAttribLocations(v.spirv, refl, bindings, v.inputVecSize, v.inputBaseType, null, null);
        if (v.inputMask != prog.vertexInputMask) {
            memFree(v.spirv);
            LOG.error("Vertex attribute conversion: program {} variant resolved inputs to 0x{} but the program binds 0x{}; a renamed input landed on the wrong location. Falling back to normalized coercion.",
                program, Integer.toHexString(v.inputMask), Integer.toHexString(prog.vertexInputMask));
            return null;
        }
        v.sdlShader = createSDLShader(v.spirv, SDL_GPU_SHADERSTAGE_VERTEX, prog.vertexResources.numSamplers(), prog.vertexResources.numUBOs(), prog.vertexResources.numStorageBuffers(), prog.vertexResources.numStorageTextures());
        if (v.sdlShader == 0) {
            memFree(v.spirv);
            LOG.error("Vertex attribute conversion: program {} variant shader creation failed: {}", program, SDLError.SDL_GetError());
            return null;
        }
        LOG.info("Vertex attribute conversion: program {} converted {}", program, attribs);
        if (SystemProperties.dumpShaders()) dumpPatched("variant_" + program + ".vsh", stage.source(), "vertex attribute conversion variant", program);
        return v;
    }

    private static ShaderStageSerializer.Stage compileVertexVariant(int program, String vertexSource, List<UscaledRetype.Attrib> attribs, ShaderDiskCache.Key diskKey, boolean positionChain) {
        final String preprocessed = SpirvCompiler.preprocess(vertexSource, Shaderc.shaderc_vertex_shader, "variant" + program, SpirvCompiler.Options.vulkanForced460Core());
        if (preprocessed == null) {
            LOG.warn("Vertex attribute conversion: program {} preprocessing failed; falling back to normalized coercion, values will be scaled", program);
            return null;
        }
        final String src = UscaledRetype.retype(preprocessed, attribs);
        if (src == null) {
            LOG.warn("Vertex attribute conversion: program {} source rewrite failed for {}; falling back to normalized coercion, values will be scaled", program, attribs);
            return null;
        }
        final SpirvCompiler.Result r = chainPosition(SpirvCompiler.compile(src, Shaderc.shaderc_vertex_shader, "variant" + program, SpirvCompiler.Options.vulkanForced460Core()), positionChain);
        if (r.spirv() == null) {
            LOG.warn("Vertex attribute conversion: program {} variant failed to compile ({}); falling back to normalized coercion, values will be scaled", program, r.error());
            return null;
        }
        try {
            remapSpirvForSDLGPU(r.spirv(), GL20.GL_VERTEX_SHADER);
            final StageReflection refl = reflectStage(r.spirv(), true);
            final byte[] heap = ShaderCacheIO.toHeap(r.spirv());
            if (diskKey != null && refl != StageReflection.EMPTY) {
                ShaderDiskCache.put(diskKey, ShaderStageSerializer.encode(heap, refl, GraphicsBindingMap.EMPTY, null, src));
            }
            return new ShaderStageSerializer.Stage(heap, refl, GraphicsBindingMap.EMPTY, Set.of(), src);
        } finally {
            memFree(r.spirv());
        }
    }

    public LogicOpVariant getOrBuildLogicOpVariant(int program, long key) {
        final ProgramObject prog = programObjects.get(program);
        if (prog == null || !prog.linked || prog.fragmentSource.isEmpty()) {
            throw new IllegalStateException("glLogicOp variant: program " + program + " is not a linked graphics program");
        }
        final LogicOpVariant hit = prog.logicOpVariants.get(key);
        if (hit != null) return hit;
        final LogicOpVariant built = buildLogicOpVariant(program, prog, key);
        prog.logicOpVariants.put(key, built);
        return built;
    }

    private LogicOpVariant buildLogicOpVariant(int program, ProgramObject prog, long key) {
        final String preprocessed = SpirvCompiler.preprocess(prog.fragmentSource, Shaderc.shaderc_fragment_shader, "logicop" + program, SpirvCompiler.Options.vulkanForced460Core());
        if (preprocessed == null) throw new IllegalStateException("glLogicOp variant: program " + program + " fragment preprocessing failed");
        final String src = LogicOpLowering.lower(preprocessed, key, program);
        if (SystemProperties.dumpShaders()) dumpPatched("logicop_" + program + "_" + Long.toHexString(key) + ".fsh", src, "glLogicOp variant", program);
        final SpirvCompiler.Result r = SpirvCompiler.compile(src, Shaderc.shaderc_fragment_shader, "logicop" + program, SpirvCompiler.Options.vulkanForced460Core());
        if (r.spirv() == null) throw new IllegalStateException("glLogicOp variant: program " + program + " failed to compile: " + r.error());
        try {
            final GraphicsBindingMap bindingMap = remapSpirvForSDLGPU(r.spirv(), GL20.GL_FRAGMENT_SHADER);
            final StageReflection refl = reflectStage(r.spirv(), false);
            final ResourceCounts base = prog.fragmentResources;
            final ResourceCounts counts = refl.counts();
            if (counts.numUBOs() != base.numUBOs() || counts.numStorageBuffers() != base.numStorageBuffers() || counts.numStorageTextures() != base.numStorageTextures()
                    || !Arrays.equals(bindingMap.roStorageTextureGlSlots(), prog.fragmentGraphicsBindingMap.roStorageTextureGlSlots())
                    || !Arrays.equals(bindingMap.roSsboGlSlots(), prog.fragmentGraphicsBindingMap.roSsboGlSlots())) {
                throw new IllegalStateException("glLogicOp variant: program " + program + " variant resources " + counts + " differ from base " + base);
            }
            final List<String> names = refl.samplerNames();
            final List<String> baseNames = prog.fragmentSamplerNames;
            final int extra = names.size() - baseNames.size();
            if (extra < 0 || !names.subList(0, baseNames.size()).equals(baseNames)) {
                throw new IllegalStateException("glLogicOp variant: program " + program + " sampler order " + names + " does not extend base " + baseNames);
            }
            final byte[] dstLocation = new byte[extra];
            int prev = -1;
            for (int i = 0; i < extra; i++) {
                final String name = names.get(baseNames.size() + i);
                if (!name.startsWith(LogicOpLowering.DST_SAMPLER_PREFIX)) {
                    throw new IllegalStateException("glLogicOp variant: program " + program + " unexpected appended sampler " + name);
                }
                final int loc = Integer.parseInt(name.substring(LogicOpLowering.DST_SAMPLER_PREFIX.length()));
                if (loc <= prev || LogicOpFormats.classAt(key, loc) == 0) {
                    throw new IllegalStateException("glLogicOp variant: program " + program + " appended samplers " + names.subList(baseNames.size(), names.size()) + " are not in location order");
                }
                prev = loc;
                dstLocation[i] = (byte) loc;
            }
            applyVaryingMatch(r.spirv(), prog.vertexReflection, refl);
            final long shader = createSDLShader(r.spirv(), SDL_GPU_SHADERSTAGE_FRAGMENT, counts.numSamplers(), counts.numUBOs(), counts.numStorageBuffers(), counts.numStorageTextures());
            if (shader == 0) throw new IllegalStateException("glLogicOp variant: program " + program + " shader creation failed: " + SDLError.SDL_GetError());
            final LogicOpVariant v = new LogicOpVariant();
            v.sdlShader = shader;
            v.numSamplers = names.size();
            v.baseSamplers = baseNames.size();
            v.dstLocation = dstLocation;
            return v;
        } finally {
            memFree(r.spirv());
        }
    }

    private static void dumpPatched(String fileName, String src, String what, int program) {
        try {
            final Path dir = Path.of("patched_shaders");
            Files.createDirectories(dir);
            Files.writeString(dir.resolve(fileName), src);
        } catch (IOException e) {
            LOG.warn("Failed to dump {} for program {}: {}", what, program, e.toString());
        }
    }

    private static boolean linkDumpDirCleared;

    private static void dumpLinkedSource(int program, String vertexSrc, String fragmentSrc) {
        final Path dir = SystemProperties.shaderDumpDir("link");
        if (dir == null) return;
        try {
            Files.createDirectories(dir);
            if (!linkDumpDirCleared) {
                linkDumpDirCleared = true;
                try (var entries = Files.list(dir)) {
                    for (Path p : entries.toList()) Files.deleteIfExists(p);
                }
            }
            Files.writeString(dir.resolve("prog" + program + "_vs.glsl"), vertexSrc);
            Files.writeString(dir.resolve("prog" + program + "_fs.glsl"), fragmentSrc);
        } catch (IOException e) {
            LOG.warn("Failed to dump linked source for program {}: {}", program, e.toString());
        }
    }

    private static boolean sameVaryingLayout(List<VsOutput> base, List<VsOutput> variant) {
        if (base.size() != variant.size()) return false;
        for (VsOutput b : base) {
            boolean matched = false;
            for (VsOutput v : variant) {
                if (b.name().equals(v.name())) {
                    if (b.originalLocation() != v.originalLocation()) return false;
                    matched = true;
                    break;
                }
            }
            if (!matched) return false;
        }
        return true;
    }

    private void releaseProgramGpuResources(ProgramObject prog) {
        final long dev = device.getDevice();
        for (VertexVariant v : prog.vertexVariants.values()) {
            if (v.sdlShader != 0) SDL_ReleaseGPUShader(dev, v.sdlShader);
            if (v.spirv != null) memFree(v.spirv);
        }
        prog.vertexVariants.clear();
        prog.vertexVariantFailed.clear();
        for (LogicOpVariant v : prog.logicOpVariants.values()) {
            if (v.sdlShader != 0) SDL_ReleaseGPUShader(dev, v.sdlShader);
        }
        prog.logicOpVariants.clear();
        for (ComputeAliasVariant v : prog.computeAliasVariants) {
            if (v.pipeline != 0) SDL_ReleaseGPUComputePipeline(dev, v.pipeline);
        }
        prog.computeAliasVariants.clear();
        if (prog.sdlVertexShader   != 0) { SDL_ReleaseGPUShader(dev, prog.sdlVertexShader);   prog.sdlVertexShader   = 0; }
        if (prog.sdlFragmentShader != 0) { SDL_ReleaseGPUShader(dev, prog.sdlFragmentShader); prog.sdlFragmentShader = 0; }
        if (prog.sdlComputePipeline != 0) { SDL_ReleaseGPUComputePipeline(dev, prog.sdlComputePipeline); prog.sdlComputePipeline = 0; }
        if (prog.vertexSpirv   != null) { memFree(prog.vertexSpirv);   prog.vertexSpirv   = null; }
        if (prog.fragmentSpirv != null) { memFree(prog.fragmentSpirv); prog.fragmentSpirv = null; }
        if (prog.geometrySpirv != null) { memFree(prog.geometrySpirv); prog.geometrySpirv = null; }
        if (prog.computeSpirv  != null) { memFree(prog.computeSpirv);  prog.computeSpirv  = null; }
        if (uniformReleaseListener != null) uniformReleaseListener.accept(prog);
    }

    public void releaseProgramFinal(int program) {
        final ProgramObject prog = programObjects.remove(program);
        if (prog == null) return;
        releaseProgramGpuResources(prog);
        forEachAttachedShader(prog, this::releaseShaderAttachment);
    }

    private static void forEachAttachedShader(ProgramObject prog, IntConsumer body) {
        if (prog.vertexShader   != 0) body.accept(prog.vertexShader);
        if (prog.fragmentShader != 0) body.accept(prog.fragmentShader);
        if (prog.geometryShader != 0) body.accept(prog.geometryShader);
        if (prog.computeShader  != 0) body.accept(prog.computeShader);
    }

    public void markProgramForDeletion(int program) {
        final ProgramObject prog = programObjects.get(program);
        if (prog != null) prog.deletePending = true;
    }

    public boolean isLinked(int program) {
        final ProgramObject prog = programObjects.get(program);
        return prog != null && prog.linked;
    }

    public String getProgramInfoLog(int program) {
        final ProgramObject prog = programObjects.get(program);
        return prog != null ? prog.infoLog : "";
    }

    public boolean isShader(int id)  { return shaderObjects.containsKey(id); }
    public boolean isProgram(int id) { return programObjects.containsKey(id); }

    public int getAttachedShaderCount(int program) {
        final ProgramObject prog = programObjects.get(program);
        if (prog == null) return 0;
        final int[] n = { 0 };
        forEachAttachedShader(prog, s -> n[0]++);
        return n[0];
    }

    public void getAttachedShaders(int program, IntBuffer count, IntBuffer shaders) {
        final ProgramObject prog = programObjects.get(program);
        final int[] n = { 0 };
        if (prog != null && shaders != null) {
            forEachAttachedShader(prog, s -> {
                if (shaders.remaining() > n[0]) shaders.put(shaders.position() + n[0]++, s);
            });
        }
        if (count != null && count.remaining() > 0) count.put(count.position(), n[0]);
    }

    public ProgramObject getProgram(int program) {
        return programObjects.get(program);
    }

    public long createSDLShader(ByteBuffer spirv, int stage, int numSamplers, int numUniformBuffers, int numStorageBuffers, int numStorageTextures) {
        final CrossCompiled cc = crossCompile(spirv, glShaderTypeForSdlStage(stage));
        try (var stack = stackPush()) {
            final SDL_GPUShaderCreateInfo ci = SDL_GPUShaderCreateInfo.calloc(stack)
                .code(cc.code())
                .entrypoint(stack.ASCII(cc.entrypoint()))
                .format(cc.targetFormat())
                .stage(stage)
                .num_samplers(numSamplers)
                .num_uniform_buffers(numUniformBuffers)
                .num_storage_buffers(numStorageBuffers)
                .num_storage_textures(numStorageTextures);

            LOG.debug("Creating SDL shader: stage={} samplers={} ubos={} ssbos={} storTex={} fmt=0x{} entry={} code=[pos={} lim={} rem={}]",
                stage, numSamplers, numUniformBuffers, numStorageBuffers, numStorageTextures,
                Integer.toHexString(cc.targetFormat()), cc.entrypoint(),
                cc.code().position(), cc.code().limit(), cc.code().remaining());

            final long handle = SDL_CreateGPUShader(device.getDevice(), ci);
            if (handle == 0) {
                LOG.error("Failed to create SDL GPU shader: {}", SDLError.SDL_GetError());
            }
            return handle;
        } finally {
            if (cc.ownsCode()) memFree(cc.code());
        }
    }

    private record CrossCompiled(int targetFormat, ByteBuffer code, String entrypoint, boolean ownsCode) {}

    private CrossCompiled crossCompile(ByteBuffer spirv, int glShaderType) {
        if (device.supportsSpirv()) {
            return new CrossCompiled(SDL_GPU_SHADERFORMAT_SPIRV, spirv, "main", false);
        }
        if (device.supportsMsl()) {
            final CrossCompileCache.Output out = MslCrossCompile.compile(spirv, glShaderType, device.metalTextureAtomics());
            return new CrossCompiled(SDL_GPU_SHADERFORMAT_MSL, out.code(), out.entrypoint(), true);
        }
        if (device.supportsDxbc()) {
            final CrossCompileCache.Output out = DxbcCrossCompile.compile(spirv, glShaderType);
            return new CrossCompiled(SDL_GPU_SHADERFORMAT_DXBC, out.code(), out.entrypoint(), true);
        }
        if (device.supportsDxil()) {
            throw new UnsupportedOperationException("SPIR-V -> DXIL cross-compilation not yet implemented");
        }
        throw new RuntimeException("No supported shader format available");
    }

    private static int glShaderTypeForSdlStage(int sdlStage) {
        if (sdlStage == SDL_GPU_SHADERSTAGE_VERTEX) return GL20.GL_VERTEX_SHADER;
        if (sdlStage == SDL_GPU_SHADERSTAGE_FRAGMENT) return GL20.GL_FRAGMENT_SHADER;
        throw new IllegalArgumentException("Unsupported SDL_GPU shader stage: " + sdlStage);
    }

    public record ResourceCounts(int numSamplers, int numUBOs, int numStorageBuffers, int numStorageTextures) {
        public static final ResourceCounts EMPTY = new ResourceCounts(0, 0, 0, 0);
    }


    public int getUniformLocation(int program, String name) {
        final ProgramObject prog = programObjects.get(program);
        if (prog == null || !prog.linked) return -1;
        final int exact = prog.nameToLocation.getInt(name);
        if (exact != -1) return exact;
        final int index = UniformNames.arrayIndex(name);
        if (index < 0) return -1;
        final int base = prog.nameToLocation.getInt(name.substring(0, name.lastIndexOf('[')));
        if (base < 0 || base >= prog.uniformSlotCount || index >= prog.arrayLenBySlot[base]) return -1;
        return base + index;
    }

    /**
     * Remap SPIR-V descriptor set/binding numbers to match SDL GPU's expected layout.
     */
    public static GraphicsBindingMap remapSpirvForSDLGPU(ByteBuffer spirv, int shaderType) {
        final boolean isVertex = (shaderType == GL20.GL_VERTEX_SHADER);
        final boolean isFragment = (shaderType == GL20.GL_FRAGMENT_SHADER);
        if (!isVertex && !isFragment) return GraphicsBindingMap.EMPTY;

        final int resourceSet = isVertex ? 0 : 2;
        final int uboSet = isVertex ? 1 : 3;

        final Int2IntOpenHashMap idToNewSet = new Int2IntOpenHashMap();
        final Int2IntOpenHashMap idToNewBinding = new Int2IntOpenHashMap();
        final IntArrayList roStorageTextureGlSlots = new IntArrayList();
        final IntArrayList rwStorageTextureGlSlots = new IntArrayList();
        final IntArrayList roSsboGlSlots = new IntArrayList();

        withSpvc(spirv, null, (compiler, resources, stack) -> {
            int n = 0;
            n = collectResourceIds(resources, compiler, Spvc.SPVC_RESOURCE_TYPE_SAMPLED_IMAGE,    idToNewSet, idToNewBinding, resourceSet, n, stack);
            n = collectGraphicsStorageImages(resources, compiler, idToNewSet, idToNewBinding, resourceSet, n, roStorageTextureGlSlots, rwStorageTextureGlSlots, stack);
            n = collectComputeBindings(resources, compiler, Spvc.SPVC_RESOURCE_TYPE_STORAGE_BUFFER, idToNewSet, idToNewBinding, roSsboGlSlots, resourceSet, n, stack);
            collectResourceIds(resources, compiler, Spvc.SPVC_RESOURCE_TYPE_UNIFORM_BUFFER, idToNewSet, idToNewBinding, uboSet, 0, stack);
            warnOnSeparateSamplers(resources, stack, isVertex ? "vertex" : "fragment");
            return null;
        });

        if (idToNewSet.isEmpty()) return GraphicsBindingMap.EMPTY;
        patchSpirvDecorations(spirv.asIntBuffer(), idToNewSet, idToNewBinding);
        LOG.debug("Remapped {} SPIR-V resources for {} shader (resourceSet={}, uboSet={})", idToNewSet.size(), isVertex ? "vertex" : "fragment", resourceSet, uboSet);
        return new GraphicsBindingMap(roStorageTextureGlSlots.toIntArray(), rwStorageTextureGlSlots.toIntArray(), roSsboGlSlots.toIntArray());
    }

    private static void warnOnSeparateSamplers(long resources, MemoryStack stack, String stage) {
        if (CrossCompileUtil.countResources(resources, Spvc.SPVC_RESOURCE_TYPE_SEPARATE_SAMPLERS, stack) > 0) warnSeparateSampler(stage);
    }

    private static void warnSeparateSampler(String stage) {
        if (separateSamplerWarned.compareAndSet(false, true)) {
            LOG.error("{} shader declares a separate sampler; SDL_GPU cannot bind one and its descriptor will be left unremapped", stage);
        }
    }

    private static final AtomicBoolean separateSamplerWarned = new AtomicBoolean();

    private static int collectGraphicsStorageImages(long resources, long compiler, Int2IntOpenHashMap idToNewSet, Int2IntOpenHashMap idToNewBinding, int targetSet, int nextBinding, IntArrayList roOut, IntArrayList rwOut, MemoryStack stack) {
        final int[] next = { nextBinding };
        forEachResource(resources, Spvc.SPVC_RESOURCE_TYPE_SEPARATE_IMAGE, stack, (j, res) -> {
            final int spvId = res.id();
            roOut.add(Spvc.spvc_compiler_get_decoration(compiler, spvId, Spv.SpvDecorationBinding));
            idToNewSet.put(spvId, targetSet);
            idToNewBinding.put(spvId, next[0]++);
        });
        forEachResource(resources, Spvc.SPVC_RESOURCE_TYPE_STORAGE_IMAGE, stack, (j, res) -> {
            final int spvId = res.id();
            final int oldBinding = Spvc.spvc_compiler_get_decoration(compiler, spvId, Spv.SpvDecorationBinding);
            idToNewSet.put(spvId, targetSet);
            idToNewBinding.put(spvId, next[0]++);
            if (Spvc.spvc_compiler_has_decoration(compiler, spvId, Spv.SpvDecorationNonWritable)) {
                roOut.add(oldBinding);
            } else {
                rwOut.add(oldBinding);
            }
        });
        return next[0];
    }

    public static ComputeBindingMap remapSpirvForComputeSDLGPU(ByteBuffer spirv) {
        final Int2IntOpenHashMap idToNewSet = new Int2IntOpenHashMap();
        final Int2IntOpenHashMap idToNewBinding = new Int2IntOpenHashMap();
        final IntArrayList samplerSlots = new IntArrayList();
        final IntArrayList roTexSlots = new IntArrayList();
        final IntArrayList rwTexSlots = new IntArrayList();
        final IntArrayList roBufSlots = new IntArrayList();
        final IntArrayList rwBufSlots = new IntArrayList();
        final IntArrayList uboSlots = new IntArrayList();

        final List<String> samplerNames = new ArrayList<>();
        final List<String> roTexNames = new ArrayList<>();
        final List<String> rwTexNames = new ArrayList<>();
        final BooleanArrayList uboDefault = new BooleanArrayList();
        final IntArrayList uboSizes = new IntArrayList();
        final IntArrayList roTexFormats = new IntArrayList();
        final IntArrayList rwTexFormats = new IntArrayList();
        final IntArrayList roTexTargets = new IntArrayList();
        final IntArrayList rwTexTargets = new IntArrayList();

        final StorageSplitOut roTex = new StorageSplitOut(roTexSlots, roTexNames, roTexFormats, roTexTargets);
        final StorageSplitOut rwTex = new StorageSplitOut(rwTexSlots, rwTexNames, rwTexFormats, rwTexTargets);

        final ComputeBindingMap err = withSpvc(spirv, ComputeBindingMap.EMPTY, (compiler, resources, stack) -> {
            int s0 = 0, s1 = 0;
            s0 = collectComputeBindings(resources, compiler, Spvc.SPVC_RESOURCE_TYPE_SAMPLED_IMAGE,  idToNewSet, idToNewBinding, samplerSlots, 0, s0, stack, samplerNames);
            final int[] sepSplit = collectComputeStorageSplit(resources, compiler, Spvc.SPVC_RESOURCE_TYPE_SEPARATE_IMAGE, idToNewSet, idToNewBinding, roTex, rwTex, s0, s1, stack, (c, id, st) -> true);
            s0 = sepSplit[0]; s1 = sepSplit[1];
            final int[] imgSplit = collectComputeStorageSplit(resources, compiler, Spvc.SPVC_RESOURCE_TYPE_STORAGE_IMAGE, idToNewSet, idToNewBinding, roTex, rwTex, s0, s1, stack, (c, id, st) -> Spvc.spvc_compiler_has_decoration(c, id, Spv.SpvDecorationNonWritable));
            s0 = imgSplit[0]; s1 = imgSplit[1];
            final int[] bufSplit = collectComputeStorageSplit(resources, compiler, Spvc.SPVC_RESOURCE_TYPE_STORAGE_BUFFER, idToNewSet, idToNewBinding, StorageSplitOut.slotsOnly(roBufSlots), StorageSplitOut.slotsOnly(rwBufSlots), s0, s1, stack, CrossCompileUtil::isStorageBufferReadOnly);
            s0 = bufSplit[0]; s1 = bufSplit[1];
            collectComputeUbos(resources, compiler, idToNewSet, idToNewBinding, uboSlots, uboDefault, uboSizes, stack);
            warnOnSeparateSamplers(resources, stack, "compute");
            return null;
        });
        if (err != null) return err;

        if (!idToNewSet.isEmpty()) {
            patchSpirvDecorations(spirv.asIntBuffer(), idToNewSet, idToNewBinding);
        }

        return new ComputeBindingMap(
            samplerSlots.toIntArray(),
            roTexSlots.toIntArray(),
            rwTexSlots.toIntArray(),
            roBufSlots.toIntArray(),
            rwBufSlots.toIntArray(),
            uboSlots.toIntArray(),
            samplerNames.toArray(new String[0]),
            roTexNames.toArray(new String[0]),
            rwTexNames.toArray(new String[0]),
            uboDefault.toBooleanArray(),
            uboSizes.toIntArray(),
            roTexFormats.toIntArray(),
            rwTexFormats.toIntArray(),
            roTexTargets.toIntArray(),
            rwTexTargets.toIntArray());
    }

    private static void collectComputeUbos(long resources, long compiler, Int2IntOpenHashMap idToNewSet, Int2IntOpenHashMap idToNewBinding, IntArrayList glSlotsOut, BooleanArrayList isDefaultOut, IntArrayList sizesOut, MemoryStack stack) {
        final int[] next = { 0 };
        final PointerBuffer pSize = stack.pointers(0);
        forEachResource(resources, Spvc.SPVC_RESOURCE_TYPE_UNIFORM_BUFFER, stack, (j, res) -> {
            final int spvId = res.id();
            final int oldBinding = Spvc.spvc_compiler_get_decoration(compiler, spvId, Spv.SpvDecorationBinding);
            idToNewSet.put(spvId, 2);
            idToNewBinding.put(spvId, next[0]++);
            glSlotsOut.add(oldBinding);
            final String resName = res.nameString();
            final String typeName = Spvc.spvc_compiler_get_name(compiler, res.base_type_id());
            isDefaultOut.add((resName != null && resName.endsWith("DefaultUniformBlock")) || (typeName != null && typeName.endsWith("DefaultUniformBlock")));
            int size = 0;
            final long typeHandle = Spvc.spvc_compiler_get_type_handle(compiler, res.base_type_id());
            if (Spvc.spvc_compiler_get_declared_struct_size(compiler, typeHandle, pSize) == Spvc.SPVC_SUCCESS) {
                size = (int) pSize.get(0);
            }
            sizesOut.add(size);
        });
    }

    @FunctionalInterface
    private interface SpvcBody<T> { T run(long compiler, long resources, MemoryStack stack); }

    private static <T> T withSpvc(ByteBuffer spirv, T onError, SpvcBody<T> body) {
        try (var stack = stackPush()) {
            final PointerBuffer pContext = stack.pointers(0);
            if (Spvc.spvc_context_create(pContext) != Spvc.SPVC_SUCCESS) {
                LOG.error("SPIRV-Cross: spvc_context_create failed");
                return onError;
            }
            final long ctx = pContext.get(0);
            try {
                final IntBuffer spirvWords = spirv.asIntBuffer();
                final PointerBuffer pParsedIR = stack.pointers(0);
                if (Spvc.spvc_context_parse_spirv(ctx, spirvWords, spirvWords.remaining(), pParsedIR) != Spvc.SPVC_SUCCESS) {
                    LOG.error("SPIRV-Cross: parse_spirv failed");
                    return onError;
                }
                final PointerBuffer pCompiler = stack.pointers(0);
                if (Spvc.spvc_context_create_compiler(ctx, Spvc.SPVC_BACKEND_GLSL, pParsedIR.get(0), Spvc.SPVC_CAPTURE_MODE_TAKE_OWNERSHIP, pCompiler) != Spvc.SPVC_SUCCESS) {
                    LOG.error("SPIRV-Cross: create_compiler failed");
                    return onError;
                }
                final long compiler = pCompiler.get(0);
                final PointerBuffer pResources = stack.pointers(0);
                if (Spvc.spvc_compiler_create_shader_resources(compiler, pResources) != Spvc.SPVC_SUCCESS) {
                    LOG.error("SPIRV-Cross: create_shader_resources failed");
                    return onError;
                }
                return body.run(compiler, pResources.get(0), stack);
            } finally {
                Spvc.spvc_context_destroy(ctx);
            }
        }
    }

    private static void patchSpirvDecorations(IntBuffer words, Int2IntOpenHashMap idToNewSet, Int2IntOpenHashMap idToNewBinding) {
        final int wordCount = words.limit();
        int i = 5; // skip header
        while (i < wordCount) {
            final int word0 = words.get(i);
            final int opcode = word0 & 0xFFFF;
            final int instrLen = (word0 >>> 16) & 0xFFFF;
            if (instrLen == 0) break; // malformed
            if (opcode == 71 && instrLen >= 4) { // OpDecorate
                final int targetId = words.get(i + 1);
                if (idToNewSet.containsKey(targetId)) {
                    final int decoration = words.get(i + 2);
                    if (decoration == Spv.SpvDecorationBinding) {
                        words.put(i + 3, idToNewBinding.get(targetId));
                    } else if (decoration == Spv.SpvDecorationDescriptorSet) {
                        words.put(i + 3, idToNewSet.get(targetId));
                    }
                }
            }
            i += instrLen;
        }
    }

    @FunctionalInterface
    private interface ResourceConsumer { void accept(int index, SpvcReflectedResource res); }

    @FunctionalInterface
    private interface ReadOnlyClassifier { boolean isReadOnly(long compiler, int spvId, MemoryStack stack); }

    private static void forEachResource(long resources, int type, MemoryStack stack, ResourceConsumer body) {
        final PointerBuffer pList = stack.pointers(0);
        final PointerBuffer pCount = stack.pointers(0);
        if (Spvc.spvc_resources_get_resource_list_for_type(resources, type, pList, pCount) != Spvc.SPVC_SUCCESS) return;
        final int count = (int) pCount.get(0);
        if (count == 0) return;
        final SpvcReflectedResource.Buffer list = SpvcReflectedResource.create(pList.get(0), count);
        for (int j = 0; j < count; j++) body.accept(j, list.get(j));
    }

    private static int collectComputeBindings(long resources, long compiler, int resourceType, Int2IntOpenHashMap idToNewSet, Int2IntOpenHashMap idToNewBinding, IntArrayList glSlotsOut, int targetSet, int nextBinding, MemoryStack stack) {
        return collectComputeBindings(resources, compiler, resourceType, idToNewSet, idToNewBinding, glSlotsOut, targetSet, nextBinding, stack, null);
    }

    private static int collectComputeBindings(long resources, long compiler, int resourceType, Int2IntOpenHashMap idToNewSet, Int2IntOpenHashMap idToNewBinding, IntArrayList glSlotsOut, int targetSet, int nextBinding, MemoryStack stack, List<String> namesOut) {
        final int[] next = { nextBinding };
        forEachResource(resources, resourceType, stack, (j, res) -> {
            final int spvId = res.id();
            final int oldBinding = Spvc.spvc_compiler_get_decoration(compiler, spvId, Spv.SpvDecorationBinding);
            idToNewSet.put(spvId, targetSet);
            idToNewBinding.put(spvId, next[0]++);
            glSlotsOut.add(oldBinding);
            if (namesOut != null) namesOut.add(res.nameString());
        });
        return next[0];
    }

    private static boolean validateComputeBindingMap(ComputeBindingMap map, int program, List<String> bufferTextures) {
        final int maxSampler = 32;
        final int maxImage = ContextState.MAX_IMAGE_UNITS;
        final int maxIndexed = ContextState.MAX_INDEXED_BUFFERS;
        return checkSlots(map.samplerGlSlots(), maxSampler, "sampler", program)
            && checkSlots(map.roStorageTextureGlSlots(), maxImage, "readonly storage image", program)
            && checkSlots(map.rwStorageTextureGlSlots(), maxImage, "readwrite storage image", program)
            && checkRoSsboSlots(map.roSsboGlSlots(), maxIndexed, bufferTextures, program)
            && checkSlots(map.rwSsboGlSlots(), maxIndexed, "readwrite SSBO", program)
            && checkSlots(map.uboGlSlots(), maxIndexed, "UBO", program);
    }

    private static boolean checkRoSsboSlots(int[] slots, int maxIndexed, List<String> bufferTextures, int program) {
        for (int s : slots) {
            final int k = s - GlslVulkanPreprocess.TBO_SLOT_BASE;
            if (s >= 0 && s < maxIndexed || k >= 0 && k < Math.min(bufferTextures.size(), ContextState.MAX_STORAGE_BUFFERS_PER_STAGE) && !bufferTextures.get(k).isEmpty()) continue;
            LOG.error("Compute program {}: readonly SSBO layout(binding={}) is neither an indexed binding [0,{}) nor a buffer texture; rejecting link", program, s, maxIndexed);
            return false;
        }
        return true;
    }

    private static boolean checkSlots(int[] slots, int max, String kind, int program) {
        for (int s : slots) {
            if (s < 0 || s >= max) {
                LOG.error("Compute program {}: {} layout(binding={}) is out of range [0,{}); rejecting link", program, kind, s, max);
                return false;
            }
        }
        return true;
    }

    private record StorageSplitOut(IntArrayList glSlots, List<String> names, IntArrayList glFormats, IntArrayList glTargets) {
        static StorageSplitOut slotsOnly(IntArrayList glSlots) {
            return new StorageSplitOut(glSlots, null, null, null);
        }

        void add(long compiler, SpvcReflectedResource res, int oldBinding) {
            glSlots.add(oldBinding);
            if (names == null) return;
            names.add(res.nameString());
            final long imageType = Spvc.spvc_compiler_get_type_handle(compiler, res.base_type_id());
            int glFormat = SpvImageFormatMap.glInternalFormat(Spvc.spvc_type_get_image_storage_format(imageType));
            if (glFormat == 0) {
                final long sampled = Spvc.spvc_compiler_get_type_handle(compiler, Spvc.spvc_type_get_image_sampled_type(imageType));
                glFormat = SpvImageFormatMap.glFormatForSampledType(Spvc.spvc_type_get_basetype(sampled));
            }
            glFormats.add(glFormat);
            glTargets.add(SpvImageFormatMap.glTextureTarget(
                Spvc.spvc_type_get_image_dimension(imageType), Spvc.spvc_type_get_image_arrayed(imageType)));
        }
    }

    private static int[] collectComputeStorageSplit(long resources, long compiler, int resourceType, Int2IntOpenHashMap idToNewSet, Int2IntOpenHashMap idToNewBinding, StorageSplitOut ro, StorageSplitOut rw, int set0Binding, int set1Binding, MemoryStack stack, ReadOnlyClassifier classifier) {
        final int[] split = { set0Binding, set1Binding };
        forEachResource(resources, resourceType, stack, (j, res) -> {
            final int spvId = res.id();
            final int oldBinding = Spvc.spvc_compiler_get_decoration(compiler, spvId, Spv.SpvDecorationBinding);
            if (classifier.isReadOnly(compiler, spvId, stack)) {
                idToNewSet.put(spvId, 0);
                idToNewBinding.put(spvId, split[0]++);
                ro.add(compiler, res, oldBinding);
            } else {
                idToNewSet.put(spvId, 1);
                idToNewBinding.put(spvId, split[1]++);
                rw.add(compiler, res, oldBinding);
            }
        });
        return split;
    }

    private static int collectResourceIds(long resources, long compiler, int resourceType, Int2IntOpenHashMap idToNewSet, Int2IntOpenHashMap idToNewBinding, int targetSet, int nextBinding, MemoryStack stack) {
        final PointerBuffer pList = stack.pointers(0);
        final PointerBuffer pCount = stack.pointers(0);
        if (Spvc.spvc_resources_get_resource_list_for_type(resources, resourceType, pList, pCount) != Spvc.SPVC_SUCCESS) return nextBinding;
        final int count = (int) pCount.get(0);
        if (count == 0) return nextBinding;
        final SpvcReflectedResource.Buffer list = SpvcReflectedResource.create(pList.get(0), count);
        int next = nextBinding;
        for (int j = 0; j < count; j++) {
            final int spvId = list.get(j).id();
            idToNewSet.put(spvId, targetSet);
            idToNewBinding.put(spvId, next++);
        }
        return next;
    }

    private static ByteBuffer copyBuffer(ByteBuffer src) {
        final ByteBuffer copy = memAlloc(src.remaining());
        copy.put(src.duplicate());
        copy.flip();
        return copy;
    }

    public void shutdown() {
        for (ProgramObject prog : programObjects.values()) {
            releaseProgramGpuResources(prog);
        }
        programObjects.clear();
        for (ShaderObject obj : shaderObjects.values()) {
            discardSpirvFuture(obj);
            if (obj.spirv != null) memFree(obj.spirv);
        }
        shaderObjects.clear();
    }

    public static final class ShaderObject {
        public final int type; // GL_VERTEX_SHADER or GL_FRAGMENT_SHADER
        public String source = "";
        public ByteBuffer spirv;
        public boolean compiled;
        public String infoLog = "";
        public boolean deletePending;
        public int attachCount;
        public CompletableFuture<AsyncCompile> spirvFuture;
        QueuedCompile queuedCompile;
        public StageReflection reflection = StageReflection.EMPTY;
        public GraphicsBindingMap graphicsBindingMap = GraphicsBindingMap.EMPTY;
        public Set<String> boolUniforms = Set.of();

        public ShaderObject(int type) {
            this.type = type;
        }

        public boolean isVertex() {
            return type == GL20.GL_VERTEX_SHADER;
        }

        public boolean isFragment() {
            return type == GL20.GL_FRAGMENT_SHADER;
        }

        public boolean isGeometry() {
            return type == GL32.GL_GEOMETRY_SHADER;
        }

        public boolean isCompute() {
            return type == GL43.GL_COMPUTE_SHADER;
        }
    }

    public record UniformMemberInfo(
        int offset, int size, int arrayStride, boolean isVertex,
        int vectorSize, int columns, int baseType, int arrayLen
    ) {
        public UniformMemberInfo element(int i) {
            return new UniformMemberInfo(offset + i * arrayStride, size - i * arrayStride, arrayStride, isVertex,
                vectorSize, columns, baseType, arrayLen - i);
        }
    }

    public record UboMember(
        String name, int offset, int size, int arrayStride,
        int vectorSize, int columns, int baseType, int arrayLen
    ) {}

    public record VsInput(String name, int binaryOffset, int originalLocation, int vecSize, int baseType) {}

    public record VsOutput(String name, int originalLocation) {}

    public record FsInput(String name, int binaryOffset, int originalLocation) {}

    public record StageReflection(
        ResourceCounts counts,
        List<String> samplerNames,      // SAMPLED_IMAGE, sorted by binding (post-remap)
        List<String> unusedSamplerNames, // declared samplers the entry point never reads
        List<String> extraUniformNames, // SEPARATE_SAMPLERS - registered in nameToLocation only
        List<String> storageImageNames, // SEPARATE_IMAGE + STORAGE_IMAGE (RO + RW), sorted by binding (post-remap)
        int uboSize,                    // binding-0 UBO total size in bytes; 0 if absent
        List<UboMember> uboMembers,     // members of the binding-0 UBO
        List<VsInput> vsInputs,         // VS only (FS leaves empty); binary offset for in-place patch
        List<VsOutput> vsOutputs,       // VS only (FS leaves empty); for varying matching
        List<FsInput> fsInputs,         // FS only (VS leaves empty); for varying matching
        int maxOutputLocation,          // FS only; highest fragment output location, -1 if none
        int numReadonlyStorageBuffers,
        int numReadwriteStorageBuffers,
        int numReadonlyStorageTextures,
        int numReadwriteStorageTextures,
        BlockReflection[] blocks,
        List<String> bufferTextureNames
    ) {
        public static final StageReflection EMPTY = new StageReflection(
            ResourceCounts.EMPTY, List.of(), List.of(), List.of(), List.of(), 0, List.of(), List.of(), List.of(), List.of(),
            -1, 0, 0, 0, 0, BlockReflection.emptyBlocks(), List.of());
    }

   public record BlockReflection(int size, int binding, List<UboMember> members, boolean readOnly) {
        public static final BlockReflection EMPTY = new BlockReflection(0, -1, List.of(), false);

        public static BlockReflection[] emptyBlocks() {
            return new BlockReflection[] { EMPTY, EMPTY };
        }
    }

    public record ComputeBindingMap(
        int[] samplerGlSlots,
        int[] roStorageTextureGlSlots,
        int[] rwStorageTextureGlSlots,
        int[] roSsboGlSlots,
        int[] rwSsboGlSlots,
        int[] uboGlSlots,
        String[] samplerNames,
        String[] roStorageTextureNames,
        String[] rwStorageTextureNames,
        boolean[] uboIsDefaultBlock,
        int[] uboSizes,
        int[] roStorageTextureFormats,
        int[] rwStorageTextureFormats,
        int[] roStorageTextureTargets,
        int[] rwStorageTextureTargets
    ) {
        public static final ComputeBindingMap EMPTY = new ComputeBindingMap(
            new int[0], new int[0], new int[0], new int[0], new int[0], new int[0],
            new String[0], new String[0], new String[0],
            new boolean[0], new int[0],
            new int[0], new int[0], new int[0], new int[0]);
    }

    public record GraphicsBindingMap(int[] roStorageTextureGlSlots, int[] rwStorageTextureGlSlots, int[] roSsboGlSlots) {
        public static final GraphicsBindingMap EMPTY = new GraphicsBindingMap(new int[0], new int[0], new int[0]);
    }

    public static StageReflection reflectStage(ByteBuffer spirv, boolean isVertex) {
        if (spirv == null) return StageReflection.EMPTY;
        return withSpvc(spirv, StageReflection.EMPTY,
            (compiler, resources, stack) -> reflectStageImpl(compiler, resources, stack, isVertex));
    }

    private static StageReflection reflectStageImpl(long compiler, long resources, MemoryStack stack, boolean isVertex) {
        final int numUBOs = countResourceTypeStatic(resources, Spvc.SPVC_RESOURCE_TYPE_UNIFORM_BUFFER, stack);
        final int[] roRwBuf = CrossCompileUtil.countStorageBuffersSplit(resources, compiler, stack);
        final int[] roRwImg = CrossCompileUtil.countStorageImagesSplit(resources, compiler, stack);
        final int numStorageBuffers = roRwBuf[0] + roRwBuf[1];
        final int numStorageTextures = roRwImg[0] + roRwImg[1];

        final IntArrayList samplerBindings = new IntArrayList();
        final List<String> samplerNamesRaw = new ArrayList<>();
        collectSamplerEntries(resources, compiler, Spvc.SPVC_RESOURCE_TYPE_SAMPLED_IMAGE,  samplerNamesRaw, samplerBindings, stack);
        final int sCount = samplerBindings.size();
        final int[] perm = new int[sCount];
        for (int i = 0; i < sCount; i++) perm[i] = i;
        IntArrays.quickSort(perm, (a, b) -> Integer.compare(samplerBindings.getInt(a), samplerBindings.getInt(b)));
        final List<String> samplerNames = new ArrayList<>(sCount);
        for (int p : perm) samplerNames.add(samplerNamesRaw.get(p));

        final List<String> extraNames = new ArrayList<>();
        collectResourceNames(resources, compiler, Spvc.SPVC_RESOURCE_TYPE_SEPARATE_SAMPLERS, extraNames, stack);

        final IntArrayList storageImageBindings = new IntArrayList();
        final List<String> storageImageNamesRaw = new ArrayList<>();
        collectSamplerEntries(resources, compiler, Spvc.SPVC_RESOURCE_TYPE_SEPARATE_IMAGE, storageImageNamesRaw, storageImageBindings, stack);
        collectSamplerEntries(resources, compiler, Spvc.SPVC_RESOURCE_TYPE_STORAGE_IMAGE, storageImageNamesRaw, storageImageBindings, stack);
        final int siCount = storageImageBindings.size();
        final int[] siPerm = new int[siCount];
        for (int i = 0; i < siCount; i++) siPerm[i] = i;
        IntArrays.quickSort(siPerm, (a, b) -> Integer.compare(storageImageBindings.getInt(a), storageImageBindings.getInt(b)));
        final List<String> storageImageNames = new ArrayList<>(siCount);
        for (int p : siPerm) storageImageNames.add(storageImageNamesRaw.get(p));

        int uboSize = 0;
        final List<UboMember> uboMembers = new ArrayList<>();
        final IntBuffer pOffset = stack.ints(0);
        final IntBuffer pStride = stack.ints(0);
        final PointerBuffer pSize = stack.pointers(0);
        final PointerBuffer pUboList = stack.pointers(0);
        final PointerBuffer pUboCount = stack.pointers(0);
        if (Spvc.spvc_resources_get_resource_list_for_type(resources, Spvc.SPVC_RESOURCE_TYPE_UNIFORM_BUFFER, pUboList, pUboCount) == Spvc.SPVC_SUCCESS) {
            final int uboCount = (int) pUboCount.get(0);
            if (uboCount > 0) {
                final SpvcReflectedResource.Buffer ubos = SpvcReflectedResource.create(pUboList.get(0), uboCount);
                for (int i = 0; i < uboCount; i++) {
                    final SpvcReflectedResource ubo = ubos.get(i);
                    final int uboBinding = Spvc.spvc_compiler_get_decoration(compiler, ubo.id(), Spv.SpvDecorationBinding);
                    if (uboBinding != 0) continue;
                    final long baseTypeHandle = Spvc.spvc_compiler_get_type_handle(compiler, ubo.base_type_id());
                    if (Spvc.spvc_compiler_get_declared_struct_size(compiler, baseTypeHandle, pSize) == Spvc.SPVC_SUCCESS) {
                        uboSize = (int) pSize.get(0);
                    }
                    final int memberCount = Spvc.spvc_type_get_num_member_types(Spvc.spvc_compiler_get_type_handle(compiler, ubo.type_id()));
                    for (int m = 0; m < memberCount; m++) {
                        final UboMember member = reflectMember(compiler, ubo.base_type_id(), baseTypeHandle, m, pOffset, pStride, pSize);
                        if (member != null) uboMembers.add(member);
                    }
                }
            }
        }

        final BlockReflection[] blocks = BlockReflection.emptyBlocks();
        String[] bufferTextureNames = ProgramObject.EMPTY_NAMES;
        final PointerBuffer pSsboList = stack.pointers(0);
        final PointerBuffer pSsboCount = stack.pointers(0);
        if (Spvc.spvc_resources_get_resource_list_for_type(resources, Spvc.SPVC_RESOURCE_TYPE_STORAGE_BUFFER, pSsboList, pSsboCount) == Spvc.SPVC_SUCCESS) {
            final int ssboCount = (int) pSsboCount.get(0);
            if (ssboCount > 0) {
                final SpvcReflectedResource.Buffer ssbos = SpvcReflectedResource.create(pSsboList.get(0), ssboCount);
                for (int i = 0; i < ssboCount; i++) {
                    final SpvcReflectedResource ssbo = ssbos.get(i);
                    final String blockName = Spvc.spvc_compiler_get_name(compiler, ssbo.base_type_id());
                    if (blockName.startsWith(GlslVulkanPreprocess.BUFFER_TEXTURE_BLOCK_PREFIX)) {
                        final String slotAndName = blockName.substring(GlslVulkanPreprocess.BUFFER_TEXTURE_BLOCK_PREFIX.length());
                        final int separator = slotAndName.indexOf('_');
                        bufferTextureNames = putAt(bufferTextureNames, Integer.parseInt(slotAndName.substring(0, separator)), slotAndName.substring(separator + 1));
                        continue;
                    }
                    final int b = blockIndexForName(blockName);
                    if (b < 0) continue;
                    int blockSize = 0;
                    final long baseTypeHandle = Spvc.spvc_compiler_get_type_handle(compiler, ssbo.base_type_id());
                    if (Spvc.spvc_compiler_get_declared_struct_size(compiler, baseTypeHandle, pSize) == Spvc.SPVC_SUCCESS) {
                        blockSize = (int) pSize.get(0);
                    }
                    final int blockBinding = Spvc.spvc_compiler_get_decoration(compiler, ssbo.id(), Spv.SpvDecorationBinding);
                    final boolean readOnly = CrossCompileUtil.isStorageBufferReadOnly(compiler, ssbo.id(), stack);
                    final List<UboMember> blockMembers = new ArrayList<>();
                    collectBlockMembers(compiler, ssbo, baseTypeHandle, pOffset, pStride, pSize, blockMembers);
                    blocks[b] = new BlockReflection(blockSize, blockBinding, blockMembers, readOnly);
                }
            }
        }

        final List<VsInput> vsInputs = new ArrayList<>();
        final List<VsOutput> vsOutputs = new ArrayList<>();
        final List<FsInput> fsInputs = new ArrayList<>();
        int maxOutputLocation = -1;
        final IntBuffer pBinaryOffset = stack.ints(0);

        final PointerBuffer pInList = stack.pointers(0);
        final PointerBuffer pInCount = stack.pointers(0);
        if (isVertex) {
            if (Spvc.spvc_resources_get_resource_list_for_type(resources, Spvc.SPVC_RESOURCE_TYPE_STAGE_INPUT, pInList, pInCount) == Spvc.SPVC_SUCCESS) {
                final int n = (int) pInCount.get(0);
                if (n > 0) {
                    final SpvcReflectedResource.Buffer items = SpvcReflectedResource.create(pInList.get(0), n);
                    for (int i = 0; i < n; i++) {
                        final SpvcReflectedResource it = items.get(i);
                        final String name = it.nameString();
                        if (name == null || name.isEmpty()) continue;
                        final int loc = Spvc.spvc_compiler_get_decoration(compiler, it.id(), Spv.SpvDecorationLocation);
                        final long typeHandle = Spvc.spvc_compiler_get_type_handle(compiler, it.type_id());
                        final int vecSize = Spvc.spvc_type_get_vector_size(typeHandle);
                        final int baseType = Spvc.spvc_type_get_basetype(typeHandle);
                        if (!Spvc.spvc_compiler_get_binary_offset_for_decoration(compiler, it.id(), Spv.SpvDecorationLocation, pBinaryOffset)) continue;
                        vsInputs.add(new VsInput(name, pBinaryOffset.get(0), loc, vecSize, baseType));
                    }
                }
            }
            final PointerBuffer pOutList = stack.pointers(0);
            final PointerBuffer pOutCount = stack.pointers(0);
            if (Spvc.spvc_resources_get_resource_list_for_type(resources, Spvc.SPVC_RESOURCE_TYPE_STAGE_OUTPUT, pOutList, pOutCount) == Spvc.SPVC_SUCCESS) {
                final int n = (int) pOutCount.get(0);
                if (n > 0) {
                    final SpvcReflectedResource.Buffer items = SpvcReflectedResource.create(pOutList.get(0), n);
                    for (int i = 0; i < n; i++) {
                        final SpvcReflectedResource it = items.get(i);
                        final String name = it.nameString();
                        if (name == null || name.isEmpty()) continue;
                        final int loc = Spvc.spvc_compiler_get_decoration(compiler, it.id(), Spv.SpvDecorationLocation);
                        vsOutputs.add(new VsOutput(name, loc));
                    }
                }
            }
        } else {
            if (Spvc.spvc_resources_get_resource_list_for_type(resources, Spvc.SPVC_RESOURCE_TYPE_STAGE_INPUT, pInList, pInCount) == Spvc.SPVC_SUCCESS) {
                final int n = (int) pInCount.get(0);
                if (n > 0) {
                    final SpvcReflectedResource.Buffer items = SpvcReflectedResource.create(pInList.get(0), n);
                    for (int i = 0; i < n; i++) {
                        final SpvcReflectedResource it = items.get(i);
                        final String name = it.nameString();
                        if (name == null || name.isEmpty()) continue;
                        final int loc = Spvc.spvc_compiler_get_decoration(compiler, it.id(), Spv.SpvDecorationLocation);
                        if (!Spvc.spvc_compiler_get_binary_offset_for_decoration(compiler, it.id(), Spv.SpvDecorationLocation, pBinaryOffset)) continue;
                        fsInputs.add(new FsInput(name, pBinaryOffset.get(0), loc));
                    }
                }
            }
            final PointerBuffer pFsOutList = stack.pointers(0);
            final PointerBuffer pFsOutCount = stack.pointers(0);
            if (Spvc.spvc_resources_get_resource_list_for_type(resources, Spvc.SPVC_RESOURCE_TYPE_STAGE_OUTPUT, pFsOutList, pFsOutCount) == Spvc.SPVC_SUCCESS) {
                final int n = (int) pFsOutCount.get(0);
                if (n > 0) {
                    final SpvcReflectedResource.Buffer items = SpvcReflectedResource.create(pFsOutList.get(0), n);
                    for (int i = 0; i < n; i++) {
                        maxOutputLocation = Math.max(maxOutputLocation,
                            Spvc.spvc_compiler_get_decoration(compiler, items.get(i).id(), Spv.SpvDecorationLocation));
                    }
                }
            }
        }

        return new StageReflection(
            new ResourceCounts(samplerNames.size(), numUBOs, numStorageBuffers, numStorageTextures),
            samplerNames,
            unusedSamplerNames(compiler, resources, stack),
            extraNames,
            storageImageNames,
            uboSize,
            uboMembers,
            vsInputs,
            vsOutputs,
            fsInputs,
            maxOutputLocation,
            roRwBuf[0], roRwBuf[1],
            roRwImg[0], roRwImg[1],
            blocks,
            List.of(bufferTextureNames));
    }

    private static String[] putAt(String[] names, int k, String name) {
        String[] out = names;
        if (k >= names.length) {
            out = new String[k + 1];
            Arrays.fill(out, "");
            System.arraycopy(names, 0, out, 0, names.length);
        }
        out[k] = name;
        return out;
    }

    public static final String PER_FRAME_BLOCK_NAME = "AngelicaPerFrame";

    public static final int PER_FRAME_BLOCK_BINDING = 15;

    public static final String PER_PASS_BLOCK_NAME = "AngelicaPerPass";

    public static final int PER_PASS_BLOCK_BINDING = 14;

    public static final int BLOCK_PER_FRAME = 0;
    public static final int BLOCK_PER_PASS = 1;
    public static final int BLOCK_COUNT = 2;
    public static final String[] BLOCK_NAMES = { PER_FRAME_BLOCK_NAME, PER_PASS_BLOCK_NAME };
    public static final int[] BLOCK_BINDINGS = { PER_FRAME_BLOCK_BINDING, PER_PASS_BLOCK_BINDING };

    public static int blockIndexForName(String name) {
        if (PER_FRAME_BLOCK_NAME.equals(name)) return BLOCK_PER_FRAME;
        if (PER_PASS_BLOCK_NAME.equals(name)) return BLOCK_PER_PASS;
        return -1;
    }

    private static void collectBlockMembers(long compiler, SpvcReflectedResource block, long baseTypeHandle, IntBuffer pOffset, IntBuffer pStride, PointerBuffer pSize, List<UboMember> out) {
        final int memberCount = Spvc.spvc_type_get_num_member_types(Spvc.spvc_compiler_get_type_handle(compiler, block.type_id()));
        for (int m = 0; m < memberCount; m++) {
            final UboMember member = reflectMember(compiler, block.base_type_id(), baseTypeHandle, m, pOffset, pStride, pSize);
            if (member != null) out.add(member);
        }
    }

    private static UboMember reflectMember(long compiler, int baseTypeId, long baseTypeHandle, int m, IntBuffer pOffset, IntBuffer pStride, PointerBuffer pSize) {
        final String memberName = Spvc.spvc_compiler_get_member_name(compiler, baseTypeId, m);
        if (memberName == null || memberName.isEmpty()) return null;
        int memberOffset = 0;
        if (Spvc.spvc_compiler_type_struct_member_offset(compiler, baseTypeHandle, m, pOffset) == Spvc.SPVC_SUCCESS) {
            memberOffset = pOffset.get(0);
        }
        int memberSize = 0;
        if (Spvc.spvc_compiler_get_declared_struct_member_size(compiler, baseTypeHandle, m, pSize) == Spvc.SPVC_SUCCESS) {
            memberSize = (int) pSize.get(0);
        }
        final long memberTypeHandle = Spvc.spvc_compiler_get_type_handle(compiler, Spvc.spvc_type_get_member_type(baseTypeHandle, m));
        int memberArrayStride = 0;
        if (Spvc.spvc_type_get_num_array_dimensions(memberTypeHandle) > 0
            && Spvc.spvc_compiler_type_struct_member_array_stride(compiler, baseTypeHandle, m, pStride) == Spvc.SPVC_SUCCESS) {
            memberArrayStride = pStride.get(0);
        }
        return new UboMember(memberName, memberOffset, memberSize, memberArrayStride,
            Spvc.spvc_type_get_vector_size(memberTypeHandle),
            Spvc.spvc_type_get_columns(memberTypeHandle),
            Spvc.spvc_type_get_basetype(memberTypeHandle),
            (memberArrayStride > 0) ? Math.max(1, memberSize / memberArrayStride) : 1);
    }

    private static int countResourceTypeStatic(long resources, int resourceType, MemoryStack stack) {
        final PointerBuffer pList = stack.pointers(0);
        final PointerBuffer pCount = stack.pointers(0);
        if (Spvc.spvc_resources_get_resource_list_for_type(resources, resourceType, pList, pCount) != Spvc.SPVC_SUCCESS) {
            return 0;
        }
        return (int) pCount.get(0);
    }

    private static void collectSamplerEntries(long resources, long compiler, int resourceType, List<String> namesOut, IntArrayList bindingsOut, MemoryStack stack) {
        forEachResource(resources, resourceType, stack, (i, r) -> {
            final String name = Spvc.spvc_compiler_get_name(compiler, r.id());
            final int binding = Spvc.spvc_compiler_get_decoration(compiler, r.id(), Spv.SpvDecorationBinding);
            namesOut.add(name != null ? name : ("sampler_" + i));
            bindingsOut.add(binding);
        });
    }

    private static List<String> unusedSamplerNames(long compiler, long resources, MemoryStack stack) {
        final PointerBuffer pActive = stack.mallocPointer(1);
        final PointerBuffer pActiveResources = stack.mallocPointer(1);
        if (Spvc.spvc_compiler_get_active_interface_variables(compiler, pActive) != Spvc.SPVC_SUCCESS
            || Spvc.spvc_compiler_create_shader_resources_for_active_variables(compiler, pActiveResources, pActive.get(0)) != Spvc.SPVC_SUCCESS) {
            return List.of();
        }
        final IntOpenHashSet active = new IntOpenHashSet();
        forEachResource(pActiveResources.get(0), Spvc.SPVC_RESOURCE_TYPE_SAMPLED_IMAGE, stack, (i, r) -> active.add(r.id()));
        forEachResource(pActiveResources.get(0), Spvc.SPVC_RESOURCE_TYPE_SEPARATE_IMAGE, stack, (i, r) -> active.add(r.id()));
        final List<String> unused = new ArrayList<>();
        forEachResource(resources, Spvc.SPVC_RESOURCE_TYPE_SAMPLED_IMAGE, stack, (i, r) -> {
            if (active.contains(r.id())) return;
            final String name = Spvc.spvc_compiler_get_name(compiler, r.id());
            if (name != null && !name.isEmpty()) unused.add(name);
        });
        forEachResource(resources, Spvc.SPVC_RESOURCE_TYPE_SEPARATE_IMAGE, stack, (i, r) -> {
            if (active.contains(r.id())) return;
            final String name = Spvc.spvc_compiler_get_name(compiler, r.id());
            if (name != null && SamplerOverflow.isMoved(name)) unused.add(name);
        });
        return unused;
    }

    private static void registerSamplerLocations(ProgramObject prog, StageReflection... stages) {
        final Set<String> read = new HashSet<>();
        for (StageReflection stage : stages) {
            for (String name : stage.samplerNames()) {
                if (!stage.unusedSamplerNames().contains(name)) read.add(name);
            }
        }
        for (String name : prog.allSamplerNames) {
            if (read.contains(name)) ensureLocation(prog, name);
        }
    }

    private static void collectResourceNames(long resources, long compiler, int resourceType, List<String> out, MemoryStack stack) {
        forEachResource(resources, resourceType, stack, (i, r) -> {
            final String name = r.nameString();
            if (name != null && !name.isEmpty()) out.add(name);
        });
    }

    public static UniformMemberInfo getMemberInfo(ProgramObject prog, int location, boolean vertex) {
        if (vertex) {
            final UniformMemberInfo vi = prog.vertexMemberInfo.get(location);
            if (vi != null) return vi;
        } else {
            final UniformMemberInfo fi = prog.fragmentMemberInfo.get(location);
            if (fi != null) return fi;
        }
        final UniformMemberInfo info = prog.locationToMemberInfo.get(location);
        return (info != null && info.isVertex() == vertex) ? info : null;
    }

    public static final class VertexVariant {
        public ByteBuffer spirv;
        public long sdlShader;
        public int inputMask;
        public final int[] inputVecSize = new int[16];
        public final int[] inputBaseType = new int[16];
    }

    public static final class ComputeAliasVariant {
        public final int[] imageBySampler;
        public final int[] formatByImage;
        public long pipeline;
        public ComputeBindingMap bindingMap = ComputeBindingMap.EMPTY;

        ComputeAliasVariant(int[] imageBySampler, int samplers, int[] formatByImage, int images) {
            this.imageBySampler = Arrays.copyOf(imageBySampler, samplers);
            this.formatByImage = Arrays.copyOf(formatByImage, images);
        }

        boolean matches(int[] imageBySampler, int samplers, int[] formatByImage, int images) {
            return Arrays.equals(this.imageBySampler, 0, this.imageBySampler.length, imageBySampler, 0, samplers)
                && Arrays.equals(this.formatByImage, 0, this.formatByImage.length, formatByImage, 0, images);
        }
    }

    public static final class ProgramObject {
        public ByteBuffer computeSpirv;
        public String computeSource = "";
        public final ArrayList<ComputeAliasVariant> computeAliasVariants = new ArrayList<>();
        public ByteBuffer fragmentSpirv;
        public ByteBuffer geometrySpirv;
        public ByteBuffer vertexSpirv;
        public ComputeBindingMap computeBindingMap = ComputeBindingMap.EMPTY;
        public GraphicsBindingMap vertexGraphicsBindingMap = GraphicsBindingMap.EMPTY;
        public GraphicsBindingMap fragmentGraphicsBindingMap = GraphicsBindingMap.EMPTY;
        public List<String> fragmentSamplerNames = List.of();
        public List<String> vertexSamplerNames = List.of();
        public List<String> fragmentImageNames = List.of();
        public List<String> vertexImageNames = List.of();
        public boolean[] fragmentImageIsMovedSampler = NO_FLAGS;
        public boolean[] vertexImageIsMovedSampler = NO_FLAGS;
        public boolean[] fragmentMovedSamplerRead = NO_FLAGS;
        public boolean[] vertexMovedSamplerRead = NO_FLAGS;
        public boolean hasReadMovedSamplers;
        public final HashSet<String> allImageNames = new HashSet<>();
        public ResourceCounts computeResources = ResourceCounts.EMPTY;
        public ResourceCounts fragmentResources = ResourceCounts.EMPTY;
        public ResourceCounts vertexResources = ResourceCounts.EMPTY;
        public String infoLog = "";
        public int externalUboBinding = -1;
        public boolean deletePending;
        public boolean linked;
        public final Int2ObjectOpenHashMap<String> locationToName = new Int2ObjectOpenHashMap<>();
        public final Int2ObjectOpenHashMap<UniformMemberInfo> fragmentMemberInfo = new Int2ObjectOpenHashMap<>();
        public final Int2ObjectOpenHashMap<UniformMemberInfo> locationToMemberInfo = new Int2ObjectOpenHashMap<>();
        public final Int2ObjectOpenHashMap<UniformMemberInfo> vertexMemberInfo = new Int2ObjectOpenHashMap<>();

        @SuppressWarnings("unchecked")
        public final Int2ObjectOpenHashMap<UniformMemberInfo>[] blockMemberInfo = new Int2ObjectOpenHashMap[] { new Int2ObjectOpenHashMap<>(), new Int2ObjectOpenHashMap<>() };
        public final UniformMemberInfo[][] blockInfoBySlot = { EMPTY_INFO, EMPTY_INFO };
        public final int[] blockSize = new int[BLOCK_COUNT];
        public final int[] blockBinding = { -1, -1 };

        public UniformMemberInfo anyBlockMemberInfo(int loc) {
            final UniformMemberInfo m = blockMemberInfo[BLOCK_PER_FRAME].get(loc);
            return m != null ? m : blockMemberInfo[BLOCK_PER_PASS].get(loc);
        }

        public UniformMemberInfo memberInfo(int slot) {
            for (int b = 0; b < BLOCK_COUNT; b++) {
                final UniformMemberInfo info = blockInfoBySlot[b][slot];
                if (info != null) return info;
            }
            final UniformMemberInfo vs = vsInfoBySlot[slot];
            return vs != null ? vs : fsInfoBySlot[slot];
        }

        private static final UniformMemberInfo[] EMPTY_INFO = new UniformMemberInfo[0];

        public UniformMemberInfo[] vsInfoBySlot;
        public UniformMemberInfo[] fsInfoBySlot;
        public int uniformSlotCount;
        public final Int2IntOpenHashMap arrayLenByLocation = new Int2IntOpenHashMap();
        public int[] arrayIndexBySlot = EMPTY_UNITS;
        public int[] arrayLenBySlot = EMPTY_UNITS;
        public int[] floatLimitBySlot = EMPTY_UNITS;
        public final int[] vertexInputBaseType = new int[16];
        public final int[] vertexInputVecSize = new int[16];
        public final String[] vertexInputName = new String[16];
        public String vertexSource = "";
        public int maxFragOutputLocation = -1;
        public StageReflection vertexReflection = StageReflection.EMPTY;
        public final Long2ObjectOpenHashMap<VertexVariant> vertexVariants = new Long2ObjectOpenHashMap<>();
        public final LongOpenHashSet vertexVariantFailed = new LongOpenHashSet();
        public String fragmentSource = "";
        public final Long2ObjectOpenHashMap<LogicOpVariant> logicOpVariants = new Long2ObjectOpenHashMap<>();
        public final Object2IntOpenHashMap<String> attribLocationBindings = newLocMap();
        public final Object2IntOpenHashMap<String> resolvedAttribLocations = newLocMap();
        public final Object2IntOpenHashMap<String> nameToLocation = newLocMap();
        public final Object2IntOpenHashMap<String> samplerTextureUnits = newLocMap();
        public final Object2IntOpenHashMap<String> imageTextureUnits = newLocMap();

        public int[] vertexSamplerUnits = EMPTY_UNITS;
        public int[] fragmentSamplerUnits = EMPTY_UNITS;
        public int[] vertexMovedSamplerUnits = EMPTY_UNITS;
        public int[] fragmentMovedSamplerUnits = EMPTY_UNITS;
        public int[] vertexImageUnits = EMPTY_UNITS;
        public int[] fragmentImageUnits = EMPTY_UNITS;
        public boolean samplerUnitsDirty = true;
        public int samplerUnitsGeneration;

        public static final byte LOCATION_KIND_PLAIN = 0;
        public static final byte LOCATION_KIND_SAMPLER = 1;
        public static final byte LOCATION_KIND_IMAGE = 2;
        public static final byte LOCATION_KIND_BUFFER_TEXTURE = 3;

        public List<String> vertexBufferTextureNames = List.of();
        public List<String> fragmentBufferTextureNames = List.of();
        public int[] vertexBufferTextureUnits = EMPTY_UNITS;
        public int[] fragmentBufferTextureUnits = EMPTY_UNITS;
        public final HashSet<String> allBufferTextureNames = new HashSet<>();

        public void applyBufferTextures(List<String> vertexNames, List<String> fragmentNames) {
            vertexBufferTextureNames = vertexNames;
            fragmentBufferTextureNames = fragmentNames;
            vertexBufferTextureUnits = new int[vertexNames.size()];
            fragmentBufferTextureUnits = new int[fragmentNames.size()];
            allBufferTextureNames.clear();
            for (String name : vertexNames) if (!name.isEmpty()) allBufferTextureNames.add(name);
            for (String name : fragmentNames) if (!name.isEmpty()) allBufferTextureNames.add(name);
        }

        public void setBufferTextureUnit(String name, int unit) {
            final int vertexK = vertexBufferTextureNames.indexOf(name);
            if (vertexK >= 0) vertexBufferTextureUnits[vertexK] = unit;
            final int fragmentK = fragmentBufferTextureNames.indexOf(name);
            if (fragmentK >= 0) fragmentBufferTextureUnits[fragmentK] = unit;
        }

        public byte[] locationKind = EMPTY_KIND;
        public String[] locationName = EMPTY_NAMES;
        public int[] locationSamplerUnit = EMPTY_UNITS;

        public static final int[] EMPTY_UNITS = new int[0];
        private static final boolean[] NO_FLAGS = new boolean[0];
        private static final byte[] EMPTY_KIND = new byte[0];
        private static final String[] EMPTY_NAMES = new String[0];

        private static Object2IntOpenHashMap<String> newLocMap() {
            final Object2IntOpenHashMap<String> m = new Object2IntOpenHashMap<>();
            m.defaultReturnValue(-1);
            return m;
        }
        public final HashSet<String> allSamplerNames = new HashSet<>();
        public final HashSet<String> boolUniforms = new HashSet<>();
        public List<String> activeUniformNames;
        public List<String> activeAttribNames;

        public List<String> getActiveUniformNames() {
            if (activeUniformNames == null) {
                activeUniformNames = new ArrayList<>(nameToLocation.keySet());
                Collections.sort(activeUniformNames);
            }
            return activeUniformNames;
        }
        public List<String> getActiveAttribNames() {
            if (activeAttribNames == null) {
                activeAttribNames = new ArrayList<>(linked ? resolvedAttribLocations.keySet() : attribLocationBindings.keySet());
                Collections.sort(activeAttribNames);
            }
            return activeAttribNames;
        }

        public int getAttribGlType(String name) {
            final int loc = resolvedAttribLocations.getInt(name);
            if (loc < 0 || loc >= 16) return GL20.GL_FLOAT_VEC4;
            final int vec = Math.max(1, vertexInputVecSize[loc]);
            final int base = vertexInputBaseType[loc];
            if (base == Spvc.SPVC_BASETYPE_INT32) {
                return switch (vec) {
                    case 1 -> GL11.GL_INT;
                    case 2 -> GL20.GL_INT_VEC2;
                    case 3 -> GL20.GL_INT_VEC3;
                    default -> GL20.GL_INT_VEC4;
                };
            }
            if (base == Spvc.SPVC_BASETYPE_UINT32) {
                return switch (vec) {
                    case 1 -> GL11.GL_UNSIGNED_INT;
                    case 2 -> GL30.GL_UNSIGNED_INT_VEC2;
                    case 3 -> GL30.GL_UNSIGNED_INT_VEC3;
                    default -> GL30.GL_UNSIGNED_INT_VEC4;
                };
            }
            return switch (vec) {
                case 1 -> GL11.GL_FLOAT;
                case 2 -> GL20.GL_FLOAT_VEC2;
                case 3 -> GL20.GL_FLOAT_VEC3;
                default -> GL20.GL_FLOAT_VEC4;
            };
        }
        public int computeShader;
        public int fragmentShader;
        public int fragmentUboSize;
        public int geometryShader;
        public int nextUniformLocation = 0;
        public int vertexInputMask;
        public int vertexInputSetId;
        public int vertexShader;
        public int vertexUboSize;
        public long sdlComputePipeline;
        public VertexWriteReplayer.Replay vertexWriteReplay;
        public long sdlFragmentShader;
        public long sdlVertexShader;
        public long lastComputeCb;
        public long lastComputeFrame;
        public long[] lastComputeUboHash;

        public void buildUniformSlotArrays() {
            final int n = nextUniformLocation;
            uniformSlotCount = n;
            vsInfoBySlot = new UniformMemberInfo[n];
            fsInfoBySlot = new UniformMemberInfo[n];
            locationKind = new byte[n];
            locationName = new String[n];
            locationSamplerUnit = new int[n];
            Arrays.fill(locationSamplerUnit, -1);
            for (int loc = 0; loc < n; loc++) {
                final String name = locationToName.get(loc);
                locationName[loc] = name;
                if (name != null && allBufferTextureNames.contains(name)) {
                    locationKind[loc] = LOCATION_KIND_BUFFER_TEXTURE;
                } else if (name != null && allSamplerNames.contains(name)) {
                    locationKind[loc] = LOCATION_KIND_SAMPLER;
                } else if (name != null && allImageNames.contains(name)) {
                    locationKind[loc] = LOCATION_KIND_IMAGE;
                } else {
                    locationKind[loc] = LOCATION_KIND_PLAIN;
                }
            }
            arrayIndexBySlot = new int[n];
            arrayLenBySlot = new int[n];
            Arrays.fill(arrayLenBySlot, 1);
            for (var it = arrayLenByLocation.int2IntEntrySet().fastIterator(); it.hasNext(); ) {
                final var e = it.next();
                final int base = e.getIntKey();
                final int len = e.getIntValue();
                for (int i = 0; i < len; i++) {
                    arrayLenBySlot[base + i] = len;
                    arrayIndexBySlot[base + i] = i;
                }
            }
            for (int b = 0; b < BLOCK_COUNT; b++) {
                blockInfoBySlot[b] = new UniformMemberInfo[n];
                for (var it = blockMemberInfo[b].int2ObjectEntrySet().fastIterator(); it.hasNext(); ) {
                    final var e = it.next();
                    fillSlots(blockInfoBySlot[b], e.getIntKey(), e.getValue());
                }
            }
            for (var it = vertexMemberInfo.int2ObjectEntrySet().fastIterator(); it.hasNext(); ) {
                final var e = it.next();
                fillSlots(vsInfoBySlot, e.getIntKey(), e.getValue());
            }
            for (var it = fragmentMemberInfo.int2ObjectEntrySet().fastIterator(); it.hasNext(); ) {
                final var e = it.next();
                fillSlots(fsInfoBySlot, e.getIntKey(), e.getValue());
            }
            floatLimitBySlot = new int[n];
            for (int slot = 0; slot < n; slot++) {
                if (arrayLenBySlot[slot] > 1) {
                    floatLimitBySlot[slot] = -1;
                    continue;
                }
                final UniformMemberInfo info = memberInfo(slot);
                final int floats = info == null || info.arrayStride() > 0 ? 0 : info.vectorSize() * info.columns();
                floatLimitBySlot[slot] = floats > 0 ? floats : Integer.MAX_VALUE;
            }
        }

        private void fillSlots(UniformMemberInfo[] bySlot, int base, UniformMemberInfo info) {
            final int n = bySlot.length;
            if (base < 0 || base >= n) return;
            bySlot[base] = info;
            final int len = arrayLenBySlot[base];
            for (int i = 1; i < len; i++) bySlot[base + i] = info.element(i);
        }
    }
}
