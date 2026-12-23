package com.gtnewhorizons.angelica.spirv.prewarm;

import com.gtnewhorizons.angelica.glsm.hooks.GLSMHooks;
import com.gtnewhorizons.angelica.glsm.hooks.PerFrameUniformBlock;
import com.gtnewhorizons.angelica.glsm.shader.ShaderCacheIO;
import com.gtnewhorizons.angelica.glsm.shader.ShaderDiskCache;
import com.gtnewhorizons.angelica.glsm.shader.ShaderType;
import com.gtnewhorizons.angelica.glsm.shader.SpirvCompiler;
import com.gtnewhorizons.angelica.spirv.transform.TransformOptions;
import com.gtnewhorizons.angelica.spirv.transform.ShaderTransform;
import com.gtnewhorizons.angelica.spirv.link.BindingPolicy;
import com.gtnewhorizons.angelica.spirv.patch.PrecisePositionChain;
import com.gtnewhorizons.angelica.spirv.patch.SpirvPatcher;
import com.gtnewhorizons.angelica.spirv.reflect.SpirvReflector;
import com.gtnewhorizons.angelica.spirv.reflect.StageReflection;
import it.unimi.dsi.fastutil.objects.Object2ObjectLinkedOpenHashMap;
import org.jetbrains.annotations.Nullable;
import org.taumc.glsl.grammar.GLSLParser;

import java.nio.ByteBuffer;
import java.util.Map;
import java.util.Set;

import static org.lwjgl.system.MemoryUtil.memFree;

public final class PrewarmCache<M> {

    public record Stage<M>(byte @Nullable [] spirv, StageReflection reflection, M bindingMap, Set<String> boolUniforms, Map<String, int[]> uniformDefaults, String source) {}

    public record Hit<M>(ByteBuffer spirv, StageReflection reflection, M bindingMap, Set<String> boolUniforms, Map<String, int[]> uniformDefaults, String transformedSource) {}

    public record Compiled<M>(SpirvCompiler.Result result, M bindingMap, StageReflection reflection) {}

    public interface Store<M> {
        boolean positionChain(int glShaderType);

        ShaderDiskCache.Key prewarmKey(String source, int glShaderType, PerFrameUniformBlock perFrame, PerFrameUniformBlock perPass, boolean positionChain);

        ShaderDiskCache.Key stageKey(String source, int glShaderType, boolean positionChain);

        ShaderDiskCache.Key transformKey(String source, int glShaderType, PerFrameUniformBlock perFrame, PerFrameUniformBlock perPass);

        Stage<M> load(ShaderDiskCache.Key key, int glShaderType);

        void save(ShaderDiskCache.Key key, int glShaderType, byte[] spirv, StageReflection reflection, M bindingMap, Set<String> boolUniforms, Map<String, int[]> uniformDefaults, String source);

        ShaderTransform.Transformed loadTransform(ShaderDiskCache.Key key);

        void saveTransform(ShaderDiskCache.Key key, ShaderTransform.Transformed transformed);
    }

    public record SourceKey(String source, int glShaderType, PerFrameUniformBlock perFrame, PerFrameUniformBlock perPass) {}

    private static final int PREWARM_CACHE_MAX = 256;

    private final Object2ObjectLinkedOpenHashMap<SourceKey, Stage<M>> cache = new Object2ObjectLinkedOpenHashMap<>();
    private final BindingPolicy<M> policy;
    private final TransformOptions options;
    private final int defaultUboBinding;
    private final Store<M> store;

    public PrewarmCache(BindingPolicy<M> policy, TransformOptions options, int defaultUboBinding, Store<M> store) {
        this.policy = policy;
        this.options = options;
        this.defaultUboBinding = defaultUboBinding;
        this.store = store;
    }

    public void clear() {
        synchronized (cache) { cache.clear(); }
    }

    public TransformOptions options() {
        return options;
    }

    public Hit<M> lookup(SourceKey key) {
        final Stage<M> e;
        synchronized (cache) {
            e = cache.getAndMoveToFirst(key);
        }
        if (e == null) return null;
        // per-hit copy: linkProgram patches the returned SPIR-V in place (applyVaryingMatch / applyAttribLocationsAndInputMask)
        return new Hit<>(ShaderCacheIO.toNative(e.spirv()), e.reflection(), e.bindingMap(), e.boolUniforms(), e.uniformDefaults(), e.source());
    }

    public void prewarm(String transformedSource, GLSLParser.Translation_unitContext bodyTree, int headerLen, int glShaderType) {
        final ShaderType stage = ShaderTransform.shaderTypeFor(glShaderType);
        if (!options.prewarmedStages().contains(stage)) return;

        final PerFrameUniformBlock perFrame = GLSMHooks.perFrameUniformBlock;
        final PerFrameUniformBlock perPass = GLSMHooks.perPassUniformBlock;
        final SourceKey key = new SourceKey(transformedSource, glShaderType, perFrame, perPass);
        synchronized (cache) {
            if (cache.containsKey(key)) return;
        }

        final boolean graphics = options.reflectedStages().contains(stage);
        final boolean positionChain = store.positionChain(glShaderType);
        final ShaderDiskCache.Key diskKey = ShaderDiskCache.isEnabled() ? store.prewarmKey(transformedSource, glShaderType, perFrame, perPass, positionChain) : null;
        if (diskKey != null) {
            final Stage<M> d = store.load(diskKey, glShaderType);
            if (d != null) {
                ShaderCacheIO.lruPut(cache, key, graphics ? d : new Stage<>(d.spirv(), StageReflection.EMPTY, policy.emptyMap(), d.boolUniforms(), d.uniformDefaults(), d.source()), PREWARM_CACHE_MAX);
                return;
            }
        }

        final ShaderTransform.Transformed pre = bodyTree != null
            ? ShaderTransform.applyPrewarmTransformsFull(options, transformedSource, bodyTree, headerLen, glShaderType, perFrame, perPass)
            : ShaderTransform.applyPrewarmTransformsFull(options, transformedSource, glShaderType, perFrame, perPass);

        final Compiled<M> compiled = compileAndReflect(pre.source(), glShaderType, "prewarm", positionChain, diskKey == null);
        final ByteBuffer spirv = compiled.result().spirv();
        if (spirv == null) return;

        try {
            final byte[] heap = ShaderCacheIO.toHeap(spirv);
            ShaderCacheIO.lruPut(cache, key, new Stage<>(heap, compiled.reflection(), compiled.bindingMap(), pre.boolUniforms(), pre.uniformDefaults(), pre.source()), PREWARM_CACHE_MAX);
            if (diskKey != null && (!graphics || compiled.reflection() != StageReflection.EMPTY)) {
                store.save(diskKey, glShaderType, heap, compiled.reflection(), compiled.bindingMap(), pre.boolUniforms(), pre.uniformDefaults(), pre.source());
            }
        } finally {
            memFree(spirv);
        }
    }

    public Compiled<M> compileAndReflect(String source, int glShaderType, String name, boolean positionChain, boolean spirvDiskCache) {
        final ShaderType stage = ShaderTransform.shaderTypeFor(glShaderType);
        SpirvCompiler.Result result = SpirvCompiler.compile(source, ShaderTransform.shaderKindFor(glShaderType), name, options.compileOptions(), spirvDiskCache);
        if (result.spirv() == null) return new Compiled<>(result, policy.emptyMap(), StageReflection.EMPTY);
        try {
            result = PrecisePositionChain.chainPosition(result, positionChain);
            if (!options.reflectedStages().contains(stage)) return new Compiled<>(result, policy.emptyMap(), StageReflection.EMPTY);
            final M bindingMap = SpirvPatcher.remap(result.spirv(), policy, glShaderType);
            return new Compiled<>(result, bindingMap, SpirvReflector.reflectStage(result.spirv(), stage, defaultUboBinding));
        } catch (Throwable t) {
            memFree(result.spirv());
            throw t;
        }
    }
}
