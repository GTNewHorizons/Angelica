package com.gtnewhorizons.angelica.sdlgpu.sampler;

import com.gtnewhorizons.angelica.glsm.shader.ShaderType;
import com.gtnewhorizons.angelica.sdlgpu.device.Device;
import com.gtnewhorizons.angelica.sdlgpu.frame.ContextState;
import com.gtnewhorizons.angelica.sdlgpu.frame.FrameManager.FrameState;
import com.gtnewhorizons.angelica.sdlgpu.resource.FormatMap;
import com.gtnewhorizons.angelica.sdlgpu.resource.ResourceManager;
import com.gtnewhorizons.angelica.sdlgpu.resource.TextureSamplerState;
import com.gtnewhorizons.angelica.sdlgpu.shader.LogicOpVariant;
import com.gtnewhorizons.angelica.sdlgpu.shader.ShaderManager;
import com.gtnewhorizons.angelica.spirv.util.MemoryAccess;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.lwjgl.opengl.GL30;

import org.lwjgl.sdl.SDL_GPUSamplerCreateInfo;
import org.lwjgl.sdl.SDL_GPUTextureSamplerBinding;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.system.MemoryUtil;


import static org.lwjgl.sdl.SDLGPU.*;

public final class SamplerBinder {
    private static final Logger LOG = LogManager.getLogger("Angelica-SDLGPU");
    private static final LongOpenHashSet loggedFallbackSubs = new LongOpenHashSet();

    private final Device device;
    private final ResourceManager resourceManager;
    private final ShaderManager shaderManager;
    private final SamplerCache.Factory samplerFactory = this::createSamplerForKey;

    public SamplerBinder(Device device, ResourceManager resourceManager, ShaderManager shaderManager) {
        this.device = device;
        this.resourceManager = resourceManager;
        this.shaderManager = shaderManager;
    }

    public long getSamplerForTexture(int glTexId) {
        final TextureSamplerState ss = resourceManager.getTexSamplerState(glTexId);
        if (ss == null) return resourceManager.getOrCreateDefaultSampler();
        return getOrCreateSdlSampler(ss);
    }

    public long getSamplerForUnit(ContextState st, int glUnit, int glTexId) {
        final int samplerObject = glUnit >= 0 && glUnit < st.boundSamplerObjects.length ? st.boundSamplerObjects[glUnit] : 0;
        return getSampler(samplerObject, glTexId);
    }

    public long getSampler(int samplerObject, int glTexId) {
        if (samplerObject != 0) {
            final TextureSamplerState ss = resourceManager.getSamplerObject(samplerObject);
            if (ss != null) return getOrCreateSdlSampler(ss);
        }
        if (glTexId != 0) return getSamplerForTexture(glTexId);
        return resourceManager.getOrCreateDefaultSampler();
    }

    public long getOrCreateSdlSampler(TextureSamplerState ss) {
        if (ss.sdlSampler != 0) return ss.sdlSampler;

        final SamplerCache.Key key = new SamplerCache.Key(
            ss.minFilter, ss.magFilter, ss.wrapS, ss.wrapT, ss.wrapR,
            ss.minLod, ss.maxLod, ss.lodBias,
            ss.maxAnisotropy, ss.compareMode, ss.compareFunc);

        final long handle = resourceManager.samplerCache().getOrCreate(key, samplerFactory);
        ss.sdlSampler = handle;
        return handle != 0 ? handle : resourceManager.getOrCreateDefaultSampler();
    }

    private long createSamplerForKey(SamplerCache.Key key) {
        try (var stack = MemoryStack.stackPush()) {
            final boolean enableCompare = key.compareMode() == GL30.GL_COMPARE_REF_TO_TEXTURE;
            final boolean wantsMipmap = FormatMap.isMipmapMinFilter(key.minFilter());
            final float effectiveMaxLod = wantsMipmap ? key.maxLod() : 0.0f;
            final SDL_GPUSamplerCreateInfo ci = SDL_GPUSamplerCreateInfo.calloc(stack)
                .min_filter(FormatMap.mapFilter(key.minFilter()))
                .mag_filter(FormatMap.mapFilter(key.magFilter()))
                .mipmap_mode(FormatMap.mapMipmapMode(key.minFilter()))
                .address_mode_u(FormatMap.mapAddressMode(key.wrapS()))
                .address_mode_v(FormatMap.mapAddressMode(key.wrapT()))
                .address_mode_w(FormatMap.mapAddressMode(key.wrapR()))
                .min_lod(key.minLod())
                .max_lod(effectiveMaxLod)
                .mip_lod_bias(key.lodBias())
                .enable_anisotropy(key.maxAnisotropy() > 1.0f)
                .max_anisotropy(key.maxAnisotropy())
                .enable_compare(enableCompare)
                .compare_op(enableCompare ? FormatMap.mapCompareOp(key.compareFunc()) : SDL_GPU_COMPAREOP_INVALID);

            return SDL_CreateGPUSampler(device.getDevice(), ci);
        }
    }

    public boolean needsSamplerUsage(int glTexId) {
        if (glTexId == 0 || !device.isVulkan()) return false;
        final ResourceManager.TextureMeta meta = resourceManager.getTextureMeta(glTexId);
        return meta != null && (meta.usage() & SDL_GPU_TEXTUREUSAGE_SAMPLER) == 0;
    }

    // Vulkan sampler descriptors need SAMPLER usage: recreate the texture with it
    public boolean promoteToSampler(int glTexId) {
        if (!needsSamplerUsage(glTexId)) return false;
        final long before = resourceManager.getTextureHandle(glTexId);
        return resourceManager.ensureTextureUsage(glTexId, SDL_GPU_TEXTUREUSAGE_SAMPLER) != before;
    }

    public boolean promoteTextures(int[] glTexIds) {
        boolean promoted = false;
        for (int glTexId : glTexIds) promoted |= promoteToSampler(glTexId);
        return promoted;
    }

    public void promoteSampledTextures(ContextState st, FrameState f) {
        if (!device.isVulkan() || st.boundProgram == 0) return;
        if (f.renderPass != 0 && st.lastAppliedRenderPassGen == f.renderPassGeneration && st.boundProgram == st.lastAppliedSamplerProgram
            && st.samplerBindGen == st.lastAppliedSamplerBindGen) return;
        final ShaderManager.ProgramObject prog = st.boundProgramObj;
        if (prog == null || !prog.linked) return;
        if (promoteUnits(st, SamplerLookup.resolvedUnits(prog, ShaderType.VERTEX)) | promoteUnits(st, SamplerLookup.resolvedUnits(prog, ShaderType.FRAGMENT))) st.samplerBindGen++;
    }

    private boolean promoteUnits(ContextState st, int[] units) {
        boolean promoted = false;
        for (int unit : units) promoted |= promoteToSampler(st.boundTexture(unit));
        return promoted;
    }

    public void bindSamplers(long renderPass, ContextState st, long bindCb) {
        if (st.boundProgram == 0) return;
        if (st.boundProgram == st.lastAppliedSamplerProgram && st.samplerBindGen == st.lastAppliedSamplerBindGen && bindCb == st.lastAppliedSamplerCb) {
            return;
        }
        final long fallbackTexture = resourceManager.getOrCreateFallbackTexture();
        if (fallbackTexture == 0) return;

        final ShaderManager.ProgramObject prog = shaderManager.getProgram(st.boundProgram);
        if (prog == null || !prog.linked) {
            bindFallbackForStage(renderPass, st, fallbackTexture, true);
            bindFallbackForStage(renderPass, st, fallbackTexture, false);
            st.lastAppliedSamplerProgram = st.boundProgram;
            st.lastAppliedSamplerBindGen = st.samplerBindGen;
            st.lastAppliedSamplerCb = bindCb;
            return;
        }

        bindStageSamplers(renderPass, st, prog, fallbackTexture, ShaderType.FRAGMENT);
        bindStageSamplers(renderPass, st, prog, fallbackTexture, ShaderType.VERTEX);
        st.lastAppliedSamplerProgram = st.boundProgram;
        st.lastAppliedSamplerBindGen = st.samplerBindGen;
        st.lastAppliedSamplerCb = bindCb;
    }

    private void bindStageSamplers(long renderPass, ContextState st, ShaderManager.ProgramObject prog, long fallbackTexture, ShaderType stage) {
        final boolean fragment = stage == ShaderType.FRAGMENT;
        final LogicOpVariant variant = fragment ? st.activeLogicOpVariant : null;
        final int raw = variant != null ? variant.numSamplers : prog.stages[stage.ordinal()].resources.numSamplers();
        final int baseCount = variant != null ? variant.baseSamplers : raw;
        if (raw > ContextState.MAX_SAMPLERS) {
            throw new IllegalStateException("program " + st.boundProgram + " has " + raw + " " + (fragment ? "fragment" : "vertex") + " samplers; MAX=" + ContextState.MAX_SAMPLERS);
        }
        if (raw <= 0) return;
        final SDL_GPUTextureSamplerBinding.Buffer bindings = (fragment ? st.fragSamplerBindings : st.vertSamplerBindings).position(0).limit(raw);
        final long bindingsBase = MemoryUtil.memAddress(bindings);
        final int[] samplerUnits = SamplerLookup.resolvedUnits(prog, stage);
        final long[] lastTex = fragment ? st.lastFragSamplerTex : st.lastVertSamplerTex;
        final long[] lastSmp = fragment ? st.lastFragSamplerSmp : st.lastVertSamplerSmp;
        final int lastProg = fragment ? st.lastFragSamplerProgram : st.lastVertSamplerProgram;
        final boolean programChanged = st.boundProgram != lastProg || fragment && variant != st.lastFragSamplerVariant;
        boolean anyChanged = programChanged;
        for (int i = 0; i < raw; i++) {
            if (i >= baseCount) {
                final long dst = st.logicOpScratch[variant.dstLocation[i - baseCount]];
                final long dstSampler = resourceManager.getOrCreateDefaultSampler();
                if (programChanged || dst != lastTex[i] || dstSampler != lastSmp[i]) {
                    anyChanged = true;
                    final long elemAddr = bindingsBase + (long) i * SDL_GPUTextureSamplerBinding.SIZEOF;
                    MemoryAccess.putAddress(elemAddr + SDL_GPUTextureSamplerBinding.TEXTURE, dst);
                    MemoryAccess.putAddress(elemAddr + SDL_GPUTextureSamplerBinding.SAMPLER, dstSampler);
                    lastTex[i] = dst;
                    lastSmp[i] = dstSampler;
                }
                continue;
            }
            final int glUnit = samplerUnits[i];
            final int glTexId = st.boundTexture(glUnit);
            long texHandle = (glTexId != 0) ? resourceManager.getTextureHandle(glTexId) : 0;
            if (texHandle == 0) {
                texHandle = fallbackTexture;
                if (loggedFallbackSubs.add(((long) st.boundProgram << 32) | (glUnit & 0xFFFFFFFFL))) {
                    LOG.warn("[SamplerBinder] program {} {} sampler slot {} (glUnit={} glTexId={}) has no SDL texture; substituting 2D fallback", st.boundProgram, fragment ? "fragment" : "vertex", i, glUnit, glTexId);
                }
            }
            final long sampler = getSamplerForUnit(st, glUnit, glTexId);
            if (programChanged || texHandle != lastTex[i] || sampler != lastSmp[i]) {
                anyChanged = true;
                final long elemAddr = bindingsBase + (long) i * SDL_GPUTextureSamplerBinding.SIZEOF;
                MemoryAccess.putAddress(elemAddr + SDL_GPUTextureSamplerBinding.TEXTURE, texHandle);
                MemoryAccess.putAddress(elemAddr + SDL_GPUTextureSamplerBinding.SAMPLER, sampler);
                lastTex[i] = texHandle;
                lastSmp[i] = sampler;
            }
        }
        if (anyChanged) {
            if (fragment) {
                SDL_BindGPUFragmentSamplers(renderPass, 0, bindings);
                st.lastFragSamplerProgram = st.boundProgram;
                st.lastFragSamplerVariant = variant;
            } else {
                SDL_BindGPUVertexSamplers(renderPass, 0, bindings);
                st.lastVertSamplerProgram = st.boundProgram;
            }
        }
    }

    private void bindFallbackForStage(long renderPass, ContextState st, long fallbackTexture, boolean fragment) {
        final int count = ContextState.MAX_SAMPLERS;
        final SDL_GPUTextureSamplerBinding.Buffer bindings = (fragment ? st.fragSamplerBindings : st.vertSamplerBindings).position(0).limit(count);
        final long bindingsBase = MemoryUtil.memAddress(bindings);
        final long sampler = resourceManager.getOrCreateDefaultSampler();
        final long[] lastTex = fragment ? st.lastFragSamplerTex : st.lastVertSamplerTex;
        final long[] lastSmp = fragment ? st.lastFragSamplerSmp : st.lastVertSamplerSmp;
        for (int i = 0; i < count; i++) {
            final long elemAddr = bindingsBase + (long) i * SDL_GPUTextureSamplerBinding.SIZEOF;
            MemoryAccess.putAddress(elemAddr + SDL_GPUTextureSamplerBinding.TEXTURE, fallbackTexture);
            MemoryAccess.putAddress(elemAddr + SDL_GPUTextureSamplerBinding.SAMPLER, sampler);
            lastTex[i] = 0L;
            lastSmp[i] = 0L;
        }
        if (fragment) {
            SDL_BindGPUFragmentSamplers(renderPass, 0, bindings);
            st.lastFragSamplerProgram = 0;
            st.lastFragSamplerVariant = null;
        } else {
            SDL_BindGPUVertexSamplers(renderPass, 0, bindings);
            st.lastVertSamplerProgram = 0;
        }
    }
}
