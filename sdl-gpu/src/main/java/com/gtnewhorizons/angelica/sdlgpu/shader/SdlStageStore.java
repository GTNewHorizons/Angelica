package com.gtnewhorizons.angelica.sdlgpu.shader;

import com.gtnewhorizons.angelica.glsm.backend.BackendOptions;
import com.gtnewhorizons.angelica.glsm.hooks.PerFrameUniformBlock;
import com.gtnewhorizons.angelica.glsm.hooks.PerFrameUniformBlock.Member;
import com.gtnewhorizons.angelica.glsm.shader.ShaderDiskCache;
import com.gtnewhorizons.angelica.glsm.shader.SpirvCompiler;
import com.gtnewhorizons.angelica.sdlgpu.device.Device;
import com.gtnewhorizons.angelica.sdlgpu.shader.ShaderManager.GraphicsBindingMap;
import com.gtnewhorizons.angelica.sdlgpu.shader.cross.CrossCompileUtil;
import com.gtnewhorizons.angelica.spirv.prewarm.PrewarmCache;
import com.gtnewhorizons.angelica.spirv.reflect.StageReflection;
import com.gtnewhorizons.angelica.spirv.transform.ShaderTransform;
import org.lwjgl.opengl.GL20;

import java.util.Map;
import java.util.Set;
import java.util.function.Supplier;

final class SdlStageStore implements PrewarmCache.Store<GraphicsBindingMap> {

    private final Supplier<Device> device;

    SdlStageStore(Supplier<Device> device) {
        this.device = device;
    }

    @Override
    public boolean positionChain(int glShaderType) {
        return glShaderType == GL20.GL_VERTEX_SHADER && BackendOptions.precisePosition() && device.get().isVulkan();
    }

    @Override
    public ShaderDiskCache.Key prewarmKey(String source, int glShaderType, PerFrameUniformBlock perFrame, PerFrameUniformBlock perPass, boolean positionChain) {
        return appendBlocks(ShaderDiskCache.key("sdl-prewarm").str(SpirvCompiler.toolchainId()).str(CrossCompileUtil.spvcId()).str(source).i(glShaderType).b(BackendOptions.precisePosition()).b(positionChain), perFrame, perPass);
    }

    @Override
    public ShaderDiskCache.Key stageKey(String source, int glShaderType, boolean positionChain) {
        return ShaderDiskCache.key("sdl-stage").str(SpirvCompiler.toolchainId()).str(CrossCompileUtil.spvcId()).str(source).i(glShaderType).b(positionChain);
    }

    @Override
    public ShaderDiskCache.Key transformKey(String source, int glShaderType, PerFrameUniformBlock perFrame, PerFrameUniformBlock perPass) {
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

    static PrewarmCache.Stage<GraphicsBindingMap> loadStage(ShaderDiskCache.Key key) {
        final byte[] payload = ShaderDiskCache.get(key);
        return payload == null ? null : ShaderStageSerializer.decode(payload);
    }

    @Override
    public PrewarmCache.Stage<GraphicsBindingMap> load(ShaderDiskCache.Key key, int glShaderType) {
        final PrewarmCache.Stage<GraphicsBindingMap> stage = loadStage(key);
        if (stage != null && !stage.reflection().extraUniformNames().isEmpty()) {
            ShaderManager.warnSeparateSampler(glShaderType == GL20.GL_VERTEX_SHADER ? "vertex" : "fragment");
        }
        return stage;
    }

    @Override
    public void save(ShaderDiskCache.Key key, int glShaderType, byte[] spirv, StageReflection reflection, GraphicsBindingMap bindingMap, Set<String> boolUniforms, Map<String, int[]> uniformDefaults, String source) {
        ShaderDiskCache.put(key, ShaderStageSerializer.encode(spirv, reflection, bindingMap, boolUniforms, uniformDefaults, source));
    }

    @Override
    public ShaderTransform.Transformed loadTransform(ShaderDiskCache.Key key) {
        final byte[] payload = ShaderDiskCache.get(key);
        return payload == null ? null : ShaderStageSerializer.decodeTransform(payload);
    }

    @Override
    public void saveTransform(ShaderDiskCache.Key key, ShaderTransform.Transformed transformed) {
        ShaderDiskCache.put(key, ShaderStageSerializer.encodeTransform(transformed.source(), transformed.boolUniforms(), transformed.uniformDefaults()));
    }
}
