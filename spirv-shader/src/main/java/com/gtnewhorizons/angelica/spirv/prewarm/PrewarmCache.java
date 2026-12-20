package com.gtnewhorizons.angelica.spirv.prewarm;

import com.gtnewhorizons.angelica.glsm.hooks.GLSMHooks;
import com.gtnewhorizons.angelica.glsm.hooks.PerFrameUniformBlock;
import com.gtnewhorizons.angelica.glsm.shader.ShaderCacheIO;
import com.gtnewhorizons.angelica.glsm.shader.ShaderDiskCache;
import com.gtnewhorizons.angelica.glsm.shader.SpirvCompiler;
import com.gtnewhorizons.angelica.spirv.transform.TransformOptions;
import com.gtnewhorizons.angelica.spirv.transform.ShaderTransform;
import com.gtnewhorizons.angelica.spirv.link.BindingPolicy;
import com.gtnewhorizons.angelica.spirv.patch.PrecisePositionChain;
import com.gtnewhorizons.angelica.spirv.patch.SpirvPatcher;
import com.gtnewhorizons.angelica.spirv.reflect.SpirvReflector;
import com.gtnewhorizons.angelica.spirv.reflect.StageReflection;
import it.unimi.dsi.fastutil.objects.Object2ObjectLinkedOpenHashMap;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL32;
import org.lwjgl.opengl.GL43;
import org.taumc.glsl.grammar.GLSLParser;

import java.nio.ByteBuffer;
import java.util.Set;

import static org.lwjgl.system.MemoryUtil.memFree;

public final class PrewarmCache<M> {

    public record Stage<M>(byte[] spirv, StageReflection reflection, M bindingMap, Set<String> boolUniforms, String source) {}

    public record Hit<M>(ByteBuffer spirv, StageReflection reflection, M bindingMap, Set<String> boolUniforms, String transformedSource) {}

    public interface Store<M> {
        boolean positionChain(int glShaderType);

        ShaderDiskCache.Key prewarmKey(String source, int glShaderType, PerFrameUniformBlock perFrame, PerFrameUniformBlock perPass, boolean positionChain);

        Stage<M> load(ShaderDiskCache.Key key, int glShaderType);

        void save(ShaderDiskCache.Key key, byte[] spirv, StageReflection reflection, M bindingMap, Set<String> boolUniforms, String source);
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

    public Hit<M> lookup(String src, int glShaderType) {
        final Stage<M> e;
        synchronized (cache) {
            e = cache.getAndMoveToFirst(new SourceKey(src, glShaderType, GLSMHooks.perFrameUniformBlock, GLSMHooks.perPassUniformBlock));
        }
        if (e == null) return null;
        // per-hit copy: linkProgram patches the returned SPIR-V in place (applyVaryingMatch / applyAttribLocationsAndInputMask)
        return new Hit<>(ShaderCacheIO.toNative(e.spirv()), e.reflection(), e.bindingMap(), e.boolUniforms(), e.source());
    }

    public void prewarm(String transformedSource, GLSLParser.Translation_unitContext bodyTree, int headerLen, int glShaderType) {
        if (glShaderType != GL20.GL_VERTEX_SHADER && glShaderType != GL20.GL_FRAGMENT_SHADER
            && glShaderType != GL43.GL_COMPUTE_SHADER && glShaderType != GL32.GL_GEOMETRY_SHADER) {
            return;
        }

        final PerFrameUniformBlock perFrame = GLSMHooks.perFrameUniformBlock;
        final PerFrameUniformBlock perPass = GLSMHooks.perPassUniformBlock;
        final SourceKey key = new SourceKey(transformedSource, glShaderType, perFrame, perPass);
        synchronized (cache) {
            if (cache.containsKey(key)) return;
        }

        final boolean graphics = ShaderTransform.isGraphics(glShaderType);
        final boolean positionChain = store.positionChain(glShaderType);
        final ShaderDiskCache.Key diskKey = ShaderDiskCache.isEnabled() ? store.prewarmKey(transformedSource, glShaderType, perFrame, perPass, positionChain) : null;
        if (diskKey != null) {
            final Stage<M> d = store.load(diskKey, glShaderType);
            if (d != null) {
                ShaderCacheIO.lruPut(cache, key, graphics ? d : new Stage<>(d.spirv(), StageReflection.EMPTY, policy.emptyMap(), d.boolUniforms(), d.source()), PREWARM_CACHE_MAX);
                return;
            }
        }

        final ShaderTransform.Transformed pre = bodyTree != null
            ? ShaderTransform.applyPrewarmTransformsFull(options, transformedSource, bodyTree, headerLen, glShaderType, perFrame, perPass)
            : ShaderTransform.applyPrewarmTransformsFull(options, transformedSource, glShaderType, perFrame, perPass);

        final SpirvCompiler.Result r = PrecisePositionChain.chainPosition(SpirvCompiler.compile(pre.source(), ShaderTransform.shaderKindFor(glShaderType), "prewarm", options.compileOptions(), diskKey == null), positionChain);
        if (r.spirv() == null) return;

        try {
            final M bindingMap = graphics ? SpirvPatcher.remap(r.spirv(), policy, glShaderType) : policy.emptyMap();
            final StageReflection reflection = graphics ? SpirvReflector.reflect(r.spirv(), glShaderType == GL20.GL_VERTEX_SHADER, defaultUboBinding) : StageReflection.EMPTY;

            final byte[] heap = ShaderCacheIO.toHeap(r.spirv());
            ShaderCacheIO.lruPut(cache, key, new Stage<>(heap, reflection, bindingMap, pre.boolUniforms(), pre.source()), PREWARM_CACHE_MAX);
            if (diskKey != null && (!graphics || reflection != StageReflection.EMPTY)) {
                store.save(diskKey, heap, reflection, bindingMap, pre.boolUniforms(), pre.source());
            }
        } finally {
            memFree(r.spirv());
        }
    }
}
