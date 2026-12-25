package com.gtnewhorizons.angelica.spirv.prewarm;

import com.gtnewhorizons.angelica.glsm.backend.BackendOptions;
import com.gtnewhorizons.angelica.glsm.hooks.PerFrameUniformBlock;
import com.gtnewhorizons.angelica.glsm.hooks.PerFrameUniformBlock.Member;
import com.gtnewhorizons.angelica.glsm.shader.ShaderDiskCache;
import com.gtnewhorizons.angelica.glsm.shader.SpirvCompiler;
import com.gtnewhorizons.angelica.spirv.reflect.StageReflection;
import com.gtnewhorizons.angelica.spirv.reflect.StageReflectionCodec;
import com.gtnewhorizons.angelica.spirv.transform.ShaderTransform;
import com.gtnewhorizons.angelica.spirv.transform.TransformOptions;
import org.jetbrains.annotations.Nullable;
import org.lwjgl.opengl.GL20;

import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.util.Map;
import java.util.Set;

import static com.gtnewhorizons.angelica.glsm.shader.ShaderCacheIO.readBytes;
import static com.gtnewhorizons.angelica.glsm.shader.ShaderCacheIO.readIntsByName;
import static com.gtnewhorizons.angelica.glsm.shader.ShaderCacheIO.readStr;
import static com.gtnewhorizons.angelica.glsm.shader.ShaderCacheIO.readStrSet;
import static com.gtnewhorizons.angelica.glsm.shader.ShaderCacheIO.writeBytes;
import static com.gtnewhorizons.angelica.glsm.shader.ShaderCacheIO.writeIntsByName;
import static com.gtnewhorizons.angelica.glsm.shader.ShaderCacheIO.writeSortedStrs;
import static com.gtnewhorizons.angelica.glsm.shader.ShaderCacheIO.writeStr;

public abstract class StageStore<M> {

    private final String layerPrefix;
    private final int formatVersion;
    private final String options;

    protected StageStore(String layerPrefix, int formatVersion, TransformOptions options) {
        this.layerPrefix = layerPrefix;
        this.formatVersion = formatVersion;
        this.options = options.toString();
    }

    protected abstract void writeBindings(DataOutputStream out, M bindings) throws IOException;

    protected abstract M readBindings(ByteBuffer in);

    public boolean positionChain(int glShaderType) {
        return glShaderType == GL20.GL_VERTEX_SHADER && BackendOptions.precisePosition();
    }

    public final ShaderDiskCache.Key prewarmKey(String source, int glShaderType, PerFrameUniformBlock perFrame, PerFrameUniformBlock perPass, boolean positionChain) {
        return appendBlocks(compiled("prewarm", source, glShaderType).b(BackendOptions.precisePosition()).b(positionChain), perFrame, perPass);
    }

    public final ShaderDiskCache.Key stageKey(String source, int glShaderType, boolean positionChain) {
        return compiled("stage", source, glShaderType).b(positionChain);
    }

    public final ShaderDiskCache.Key transformKey(String source, int glShaderType, PerFrameUniformBlock perFrame, PerFrameUniformBlock perPass) {
        return appendBlocks(ShaderDiskCache.key(layerPrefix + "-transform").str(SpirvCompiler.toolchainId()).str(source).i(glShaderType).str(options)
            .b(BackendOptions.precisePosition()), perFrame, perPass);
    }

    private ShaderDiskCache.Key compiled(String layer, String source, int glShaderType) {
        return ShaderDiskCache.key(layerPrefix + "-" + layer).str(SpirvCompiler.toolchainId()).str(StorePayloads.spvcId()).str(source).i(glShaderType).str(options);
    }

    private static ShaderDiskCache.Key appendBlocks(ShaderDiskCache.Key key, PerFrameUniformBlock... blocks) {
        for (PerFrameUniformBlock block : blocks) {
            key.i(block == null ? -1 : block.members().size());
            if (block != null) for (Member m : block.members()) key.str(m.name()).str(m.type().name());
        }
        return key;
    }

    public PrewarmCache.@Nullable Stage<M> load(ShaderDiskCache.Key key, int glShaderType) {
        final byte[] payload = ShaderDiskCache.get(key);
        return payload == null ? null : decode(payload);
    }

    public final void save(ShaderDiskCache.Key key, byte[] spirv, StageReflection reflection, M bindings, Set<String> boolUniforms, Map<String, int[]> uniformDefaults, String source) {
        ShaderDiskCache.put(key, encode(spirv, reflection, bindings, boolUniforms, uniformDefaults, source));
    }

    public final ShaderTransform.@Nullable Transformed loadTransform(ShaderDiskCache.Key key) {
        final byte[] payload = ShaderDiskCache.get(key);
        return payload == null ? null : decodeTransform(payload);
    }

    public final void saveTransform(ShaderDiskCache.Key key, ShaderTransform.Transformed transformed) {
        ShaderDiskCache.put(key, encodeTransform(transformed));
    }

    final byte[] encode(byte[] spirv, StageReflection reflection, M bindings, Set<String> boolUniforms, Map<String, int[]> uniformDefaults, String source) {
        return StorePayloads.encode(spirv.length + (source == null ? 0 : source.length()) + 4096, out -> {
            out.writeInt(formatVersion);
            writeBytes(out, spirv);
            StageReflectionCodec.write(out, reflection);
            writeBindings(out, bindings);
            writeSortedStrs(out, boolUniforms);
            writeIntsByName(out, uniformDefaults);
            writeStr(out, source);
        });
    }

    final PrewarmCache.@Nullable Stage<M> decode(byte[] data) {
        return StorePayloads.decode(data, in -> in.getInt() == formatVersion
            ? new PrewarmCache.Stage<>(readBytes(in), StageReflectionCodec.read(in), readBindings(in), readStrSet(in), readIntsByName(in), readStr(in)) : null);
    }

    final byte[] encodeTransform(ShaderTransform.Transformed transformed) {
        return StorePayloads.encode(transformed.source().length() + 256, out -> {
            out.writeInt(formatVersion);
            writeStr(out, transformed.source());
            writeSortedStrs(out, transformed.boolUniforms());
            writeIntsByName(out, transformed.uniformDefaults());
        });
    }

    final ShaderTransform.@Nullable Transformed decodeTransform(byte[] data) {
        return StorePayloads.decode(data, in -> in.getInt() == formatVersion ? new ShaderTransform.Transformed(readStr(in), readStrSet(in), readIntsByName(in)) : null);
    }
}
