package com.gtnewhorizons.angelica.sdlgpu.pipeline;

import com.gtnewhorizons.angelica.glsm.profiling.Tracy;
import com.gtnewhorizons.angelica.glsm.shader.ShaderType;
import com.gtnewhorizons.angelica.glsm.texture.TextureInfo;
import com.gtnewhorizons.angelica.sdlgpu.frame.ContextState;
import com.gtnewhorizons.angelica.sdlgpu.frame.FrameManager;
import com.gtnewhorizons.angelica.sdlgpu.frame.FrameManager.FrameState;
import com.gtnewhorizons.angelica.sdlgpu.resource.ResourceManager;
import com.gtnewhorizons.angelica.spirv.util.MemoryAccess;
import it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap;
import org.lwjgl.sdl.SDL_GPUDepthStencilState;
import org.lwjgl.sdl.SDL_GPUDepthStencilTargetInfo;
import org.lwjgl.sdl.SDL_GPUTextureLocation;
import org.lwjgl.sdl.SDL_GPUTextureSamplerBinding;
import org.lwjgl.system.MemoryStack;

import java.nio.ByteBuffer;
import java.util.function.LongSupplier;

import static org.lwjgl.sdl.SDLGPU.*;
import static org.lwjgl.system.MemoryStack.stackPush;

public final class DepthMipChain {

    private static final String FRAGMENT_SOURCE = "angelica:sdlgpu/depth_mip_downsample.fsh";
    private static final long KEY_SEED = 0x510E527FADE682D1L;
    private static final int SOURCE_SIZE_BYTES = 16;
    private static final Tracy.ZoneId Z_SDL_DEPTH_MIP_CHAIN = Tracy.zoneId("sdlDepthMipChain", Tracy.COLOR_CLIENT);

    private final FrameManager frameManager;
    private final ResourceManager resourceManager;
    private final PipelineStore pipelineStore;
    private final FullscreenPass fullscreen;
    private final FullscreenPass.Fragment fragment;
    private final Int2ObjectOpenHashMap<Scratch> scratchByFormat = new Int2ObjectOpenHashMap<>();
    private final Builder builder = new Builder();
    private int buildFormat;

    private static final class Scratch {
        long handle;
        int width;
        int height;
        int levels;
    }

    private final class Builder implements LongSupplier {
        @Override public long getAsLong() { return createPipeline(buildFormat); }
    }

    public DepthMipChain(FrameManager frameManager, ResourceManager resourceManager, PipelineStore pipelineStore, FullscreenPass fullscreen) {
        this.frameManager = frameManager;
        this.resourceManager = resourceManager;
        this.pipelineStore = pipelineStore;
        this.fullscreen = fullscreen;
        fragment = fullscreen.fragment(FRAGMENT_SOURCE, SOURCE_SIZE_BYTES);
    }

    public void generate(ContextState st, long texture, ResourceManager.TextureMeta meta) {
        final FrameState f = frameManager.frame();
        if (!f.frameActive || f.commandBuffer == 0L) throw new IllegalStateException("SDL-GPU depth mipmap generation needs an active frame");
        final int format = meta.sdlFormat();
        final long pipeline = pipeline(format);
        final long sampler = fullscreen.getNearestSampler();
        if (pipeline == 0L || sampler == 0L) throw new IllegalStateException("SDL-GPU depth mipmap pipeline unavailable for texture format " + format);

        Tracy.beginZone(Z_SDL_DEPTH_MIP_CHAIN);
        try (MemoryStack stack = stackPush()) {
            final long scratch = ensureScratch(format, TextureInfo.mipLevelSize(meta.width(), 1), TextureInfo.mipLevelSize(meta.height(), 1), meta.levels() - 1);
            final SDL_GPUTextureLocation src = SDL_GPUTextureLocation.calloc(stack).texture(scratch);
            final SDL_GPUTextureLocation dst = SDL_GPUTextureLocation.calloc(stack).texture(texture);
            final SDL_GPUDepthStencilTargetInfo ds = SDL_GPUDepthStencilTargetInfo.calloc(stack);
            final long dsAddr = ds.address();
            MemoryAccess.putAddress(dsAddr + SDL_GPUDepthStencilTargetInfo.TEXTURE, scratch);
            MemoryAccess.putInt(dsAddr + SDL_GPUDepthStencilTargetInfo.LOAD_OP, SDL_GPU_LOADOP_DONT_CARE);
            MemoryAccess.putInt(dsAddr + SDL_GPUDepthStencilTargetInfo.STORE_OP, SDL_GPU_STOREOP_STORE);
            MemoryAccess.putInt(dsAddr + SDL_GPUDepthStencilTargetInfo.STENCIL_LOAD_OP, SDL_GPU_LOADOP_DONT_CARE);
            MemoryAccess.putInt(dsAddr + SDL_GPUDepthStencilTargetInfo.STENCIL_STORE_OP, SDL_GPU_STOREOP_DONT_CARE);
            final SDL_GPUTextureSamplerBinding.Buffer binding = SDL_GPUTextureSamplerBinding.calloc(1, stack);
            binding.get(0).texture(texture).sampler(sampler);
            final ByteBuffer sourceSize = stack.calloc(SOURCE_SIZE_BYTES);

            final long uploads = frameManager.ensureCopyPass();
            if (uploads == 0L) throw new IllegalStateException("SDL-GPU depth mipmap generation could not open a copy pass");
            resourceManager.flushBatchedUploads(uploads);

            for (int level = 1; level < meta.levels(); level++) {
                final int dstW = TextureInfo.mipLevelSize(meta.width(), level);
                final int dstH = TextureInfo.mipLevelSize(meta.height(), level);

                MemoryAccess.putByte(dsAddr + SDL_GPUDepthStencilTargetInfo.MIP_LEVEL, (byte) (level - 1));
                final long rp = frameManager.beginRenderPass(null, ds);
                SDL_BindGPUGraphicsPipeline(rp, pipeline);
                FullscreenPass.setViewport(rp, st, dstW, dstH, 0f, 1f);
                FullscreenPass.setScissor(rp, st, 0, 0, dstW, dstH);
                SDL_BindGPUFragmentSamplers(rp, 0, binding);
                sourceSize.putInt(0, TextureInfo.mipLevelSize(meta.width(), level - 1))
                    .putInt(4, TextureInfo.mipLevelSize(meta.height(), level - 1))
                    .putInt(8, level - 1);
                SDL_PushGPUFragmentUniformData(f.commandBuffer, 0, sourceSize);
                SDL_DrawGPUPrimitives(rp, 3, 1, 0, 0);
                frameManager.endRenderPassIfActive(f, FrameManager.PASS_END_COPY);

                final long cp = frameManager.ensureCopyPass();
                if (cp == 0L) throw new IllegalStateException("SDL-GPU depth mipmap generation could not open a copy pass");
                src.mip_level(level - 1);
                dst.mip_level(level);
                SDL_CopyGPUTextureToTexture(cp, src, dst, dstW, dstH, 1, false);
            }
            resourceManager.markTextureWritten(texture);
        } finally {
            Tracy.endZone();
        }
        FullscreenPass.markStateClobbered(st);
        st.lastPushedProgram[ShaderType.FRAGMENT.ordinal()] = -1;
    }

    private long ensureScratch(int format, int width, int height, int levels) {
        Scratch scratch = scratchByFormat.get(format);
        if (scratch == null) {
            scratch = new Scratch();
            scratchByFormat.put(format, scratch);
        }
        if (scratch.handle == 0L || scratch.width != width || scratch.height != height || scratch.levels != levels) {
            if (scratch.handle != 0L) resourceManager.releaseTextureDeferred(scratch.handle);
            scratch.width = width;
            scratch.height = height;
            scratch.levels = levels;
            scratch.handle = resourceManager.createScratchTexture(format, width, height, levels, SDL_GPU_TEXTUREUSAGE_DEPTH_STENCIL_TARGET);
        }
        return scratch.handle;
    }

    private long pipeline(int format) {
        if (fragment.shader() == 0L) return 0L;
        buildFormat = format;
        return pipelineStore.getOrBuild(Hashing.fmix64(KEY_SEED, format), builder);
    }

    private long createPipeline(int depthFormat) {
        try (MemoryStack stack = stackPush()) {
            // SDL's Metal and Vulkan drivers drop depth writes unless the depth test is enabled.
            final SDL_GPUDepthStencilState depthStencil = SDL_GPUDepthStencilState.calloc(stack)
                .enable_depth_test(true)
                .enable_depth_write(true)
                .compare_op(SDL_GPU_COMPAREOP_ALWAYS);
            return fullscreen.createPipeline(pipelineStore, stack, fragment.shader(), null, 0, depthStencil, depthFormat, "DepthMipChain");
        }
    }

    public void shutdown() {
        for (Scratch scratch : scratchByFormat.values()) {
            if (scratch.handle != 0L) resourceManager.releaseTextureHandle(scratch.handle);
        }
        scratchByFormat.clear();
    }
}
