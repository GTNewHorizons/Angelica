package com.gtnewhorizons.angelica.spirv.object;

import com.gtnewhorizons.angelica.glsm.GlslTransformUtils;
import com.gtnewhorizons.angelica.glsm.hooks.GLSMHooks;
import com.gtnewhorizons.angelica.glsm.shader.GlslVulkanPreprocess;
import com.gtnewhorizons.angelica.glsm.shader.ShaderCacheIO;
import com.gtnewhorizons.angelica.glsm.shader.ShaderDiskCache;
import com.gtnewhorizons.angelica.glsm.shader.SpirvCompiler;
import com.gtnewhorizons.angelica.glsm.threading.AngelicaWorkers;
import com.gtnewhorizons.angelica.spirv.object.PendingCompile.CompiledStage;
import com.gtnewhorizons.angelica.spirv.prewarm.PrewarmCache;
import com.gtnewhorizons.angelica.spirv.reflect.StageReflection;
import com.gtnewhorizons.angelica.spirv.transform.ShaderTransform;
import it.unimi.dsi.fastutil.objects.Object2ObjectLinkedOpenHashMap;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.nio.ByteBuffer;
import java.util.Map;
import java.util.Set;

import static org.lwjgl.system.MemoryUtil.memFree;

public final class StageCompiler<M> {

    private static final Logger LOG = LogManager.getLogger("Angelica-SPIRV");

    private static final int TRANSFORM_CACHE_MAX = 256;

    private final Object2ObjectLinkedOpenHashMap<PrewarmCache.SourceKey, ShaderTransform.Transformed> transforms = new Object2ObjectLinkedOpenHashMap<>();
    private final PrewarmCache<M> prewarmed;
    private final PrewarmCache.Store<M> store;

    public StageCompiler(PrewarmCache<M> prewarmed, PrewarmCache.Store<M> store) {
        this.prewarmed = prewarmed;
        this.store = store;
    }

    public void clearTransforms() {
        synchronized (transforms) { transforms.clear(); }
    }

    public void source(ShaderObject<M> shader, CharSequence text) {
        final Runnable barrier = GLSMHooks.uniformBlockBarrier;
        if (barrier != null && !AngelicaWorkers.isWorkerThread()) barrier.run();
        cancelPending(shader);

        String raw = text.toString();
        if (!raw.isEmpty() && raw.charAt(raw.length() - 1) == '\0') {
            raw = raw.substring(0, raw.length() - 1);
        }
        shader.rawSource = raw;

        final PrewarmCache.SourceKey key = new PrewarmCache.SourceKey(raw, shader.type, GLSMHooks.perFrameUniformBlock, GLSMHooks.perPassUniformBlock);
        final PrewarmCache.Hit<M> hit = prewarmed.lookup(key);
        if (hit != null) {
            shader.source = hit.transformedSource();
            shader.boolUniforms = hit.boolUniforms();
            shader.uniformDefaults = hit.uniformDefaults();
            warnNotEvaluated(shader);
            final SpirvCompiler.Result result = new SpirvCompiler.Result(hit.spirv(), null, null);
            shader.pending = PendingCompile.done(new CompiledStage<>(new PrewarmCache.Compiled<>(result, hit.bindingMap(), hit.reflection()), hit.transformedSource(), hit.boolUniforms(), hit.uniformDefaults()));
            return;
        }

        final ShaderTransform.Transformed transformed = transform(key, shader.id);
        shader.source = transformed.source();
        shader.boolUniforms = transformed.boolUniforms();
        shader.uniformDefaults = transformed.uniformDefaults();
        warnNotEvaluated(shader);

        final int type = shader.type;
        final int id = shader.id;
        final PendingCompile<M> pending = new PendingCompile<>(() -> compileStage(transformed.source(), transformed.boolUniforms(), transformed.uniformDefaults(), type, id));
        AngelicaWorkers.run(pending);
        shader.pending = pending;
    }

    private static void warnNotEvaluated(ShaderObject<?> shader) {
        for (Map.Entry<String, int[]> e : shader.uniformDefaults.entrySet()) {
            if (e.getValue().length == 0) LOG.warn("Shader {}: uniform '{}' starts at 0, its initializer cannot be evaluated", shader.id, GlslVulkanPreprocess.sourceName(e.getKey()));
        }
    }

    private ShaderTransform.Transformed transform(PrewarmCache.SourceKey key, int id) {
        ShaderTransform.Transformed transformed;
        synchronized (transforms) {
            transformed = transforms.getAndMoveToFirst(key);
        }
        if (transformed != null) return transformed;

        final ShaderDiskCache.Key diskKey = ShaderDiskCache.isEnabled() ? store.transformKey(key.source(), key.glShaderType(), key.perFrame(), key.perPass()) : null;
        if (diskKey != null) transformed = store.loadTransform(diskKey);
        if (transformed == null) {
            transformed = ShaderTransform.transformOrNull(prewarmed.options(), key.source(), key.glShaderType(), "shader" + id, key.perFrame(), key.perPass());
            if (transformed == null) transformed = new ShaderTransform.Transformed(key.source(), Set.of(), Map.of());
            else if (diskKey != null) store.saveTransform(diskKey, transformed);
        }
        ShaderCacheIO.lruPut(transforms, key, transformed, TRANSFORM_CACHE_MAX);
        return transformed;
    }

    public void compile(ShaderObject<M> shader) {
        shader.compiled = false;
        final PendingCompile<M> pending = shader.pending;
        shader.pending = null;
        final CompiledStage<M> stage;
        if (pending != null) {
            pending.run();
            stage = pending.result.join();
        } else {
            stage = compileStage(shader.source, shader.boolUniforms, shader.uniformDefaults, shader.type, shader.id);
        }

        final SpirvCompiler.Result result = stage.compiled().result();
        if (result.spirv() == null) {
            shader.infoLog = result.error() == null ? "(no error)" : result.error();
            LOG.error("Shader {} compilation failed: {} (dump={})", shader.id, shader.infoLog, result.dumpPath());
            return;
        }
        freeSpirv(shader);
        shader.spirv = result.spirv();
        shader.bindingMap = stage.compiled().bindingMap();
        shader.reflection = stage.compiled().reflection();
        shader.compiledSource = stage.source();
        shader.compiledVersion = GlslTransformUtils.declaredVersion(shader.rawSource);
        shader.compiledBoolUniforms = stage.boolUniforms();
        shader.compiledUniformDefaults = stage.uniformDefaults();
        shader.compiled = true;
        shader.infoLog = "";
    }

    public PrewarmCache.Stage<M> compileEdited(String source, Set<String> boolUniforms, int glShaderType, int id) {
        final PrewarmCache.Compiled<M> compiled = compileStage(source, boolUniforms, Map.of(), glShaderType, id).compiled();
        final ByteBuffer spirv = compiled.result().spirv();
        if (spirv == null) throw new IllegalStateException(compiled.result().error());
        try {
            return new PrewarmCache.Stage<>(ShaderCacheIO.toHeap(spirv), compiled.reflection(), compiled.bindingMap(), boolUniforms, Map.of(), source);
        } finally {
            memFree(spirv);
        }
    }

    private CompiledStage<M> compileStage(String source, Set<String> boolUniforms, Map<String, int[]> uniformDefaults, int glShaderType, int id) {
        final boolean reflected = prewarmed.options().reflectedStages().contains(ShaderTransform.shaderTypeFor(glShaderType));
        final boolean positionChain = store.positionChain(glShaderType);
        final ShaderDiskCache.Key diskKey = reflected && ShaderDiskCache.isEnabled() ? store.stageKey(source, glShaderType, positionChain) : null;
        if (diskKey != null) {
            final PrewarmCache.Stage<M> stored = store.load(diskKey, glShaderType);
            if (stored != null) {
                final SpirvCompiler.Result result = new SpirvCompiler.Result(ShaderCacheIO.toNative(stored.spirv()), null, null);
                return new CompiledStage<>(new PrewarmCache.Compiled<>(result, stored.bindingMap(), stored.reflection()), source, boolUniforms, uniformDefaults);
            }
        }
        final PrewarmCache.Compiled<M> compiled = prewarmed.compileAndReflect(source, glShaderType, "shader" + id, positionChain, diskKey == null);
        if (diskKey != null && compiled.reflection() != StageReflection.EMPTY) {
            store.save(diskKey, glShaderType, ShaderCacheIO.toHeap(compiled.result().spirv()), compiled.reflection(), compiled.bindingMap(), null, null, null);
        }
        return new CompiledStage<>(compiled, source, boolUniforms, uniformDefaults);
    }

    void discard(ShaderObject<M> shader) {
        cancelPending(shader);
        freeSpirv(shader);
    }

    private static <M> void cancelPending(ShaderObject<M> shader) {
        final PendingCompile<M> pending = shader.pending;
        if (pending == null) return;
        shader.pending = null;
        if (!pending.cancelBeforeStart()) pending.result.thenAccept(StageCompiler::freeResult);
    }

    private static void freeResult(CompiledStage<?> stage) {
        memFree(stage.compiled().result().spirv());
    }

    private static void freeSpirv(ShaderObject<?> shader) {
        memFree(shader.spirv);
        shader.spirv = null;
    }
}
