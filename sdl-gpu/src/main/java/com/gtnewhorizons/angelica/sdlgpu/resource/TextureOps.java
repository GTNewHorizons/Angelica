package com.gtnewhorizons.angelica.sdlgpu.resource;

import com.gtnewhorizons.angelica.glsm.backend.CopyRectClip;
import com.gtnewhorizons.angelica.glsm.texture.TextureInfo;
import com.gtnewhorizons.angelica.sdlgpu.device.Device;
import com.gtnewhorizons.angelica.sdlgpu.frame.ContextState;
import com.gtnewhorizons.angelica.sdlgpu.frame.FrameManager;
import com.gtnewhorizons.angelica.sdlgpu.pipeline.AttachmentClear;
import com.gtnewhorizons.angelica.sdlgpu.resource.ResourceManager;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL12;
import org.lwjgl.opengl.GL30;
import org.lwjgl.sdl.SDLError;
import org.lwjgl.sdl.SDL_GPUBlitInfo;
import org.lwjgl.sdl.SDL_GPUTextureLocation;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.system.MemoryUtil;

import java.nio.ByteBuffer;

import static org.lwjgl.sdl.SDLGPU.*;
import static org.lwjgl.sdl.SDLSurface.SDL_FLIP_NONE;
import static org.lwjgl.sdl.SDLSurface.SDL_FLIP_VERTICAL;

public final class TextureOps {
    private static final Logger LOG = LogManager.getLogger("Angelica-SDLGPU");

    private final Device device;
    private final FrameManager frameManager;
    private final ResourceManager resourceManager;
    private final FBOClearTracker fboClearTracker;
    private final AttachmentClear attachmentClear;
    private ByteBuffer readbackStaging;
    private long readbackStagingAddress;

    public TextureOps(Device device, FrameManager frameManager, ResourceManager resourceManager, FBOClearTracker fboClearTracker, AttachmentClear attachmentClear) {
        this.device = device;
        this.frameManager = frameManager;
        this.resourceManager = resourceManager;
        this.fboClearTracker = fboClearTracker;
        this.attachmentClear = attachmentClear;
    }

    public void releaseTextureForRealloc(ContextState st, int glId) {
        fboClearTracker.scrubPendingClearsForTexture(st, glId);
        resourceManager.releaseTextureHandleForRealloc(glId);
    }

    public boolean uploadTextureRegion(ContextState st, int glId, ResourceManager.TextureMeta meta, long texHandle, ByteBuffer src, int x, int y, int w, int h, int level, int srcFormat, int srcType) {
        if (meta == null || level >= meta.levels()) return false;
        if (src == null || texHandle == 0 || frameManager.getCommandBuffer() == 0) return false;
        final boolean clearResolved = fboClearTracker.resolvePendingClearBeforeUpload(st, texHandle, meta, level, x, y, w, h);
        final boolean defer = !clearResolved && resourceManager.shouldDeferTextureUpload(st, glId, texHandle);
        final long cp = defer ? 0L : frameManager.ensureCopyPass();
        if (!defer && cp == 0) return false;
        final ByteBuffer unpacked = PixelOps.applyUnpackPixelStore(src, w, h, srcFormat, srcType, st.pixelStore);
        final ByteBuffer prepped = PixelOps.prepareUploadBuffer(srcFormat, srcType, meta, unpacked, w, h);
        try {
            final boolean handled = defer && resourceManager.enqueueDeferredTextureUpload(st, prepped, texHandle, x, y, w, h, level);
            if (!handled) {
                final long inlineCp = (cp != 0) ? cp : frameManager.ensureCopyPass();
                if (inlineCp == 0) return false;
                resourceManager.uploadToTexture(inlineCp, prepped, texHandle, x, y, w, h, level);
            }
        } finally {
            if (prepped != unpacked) MemoryUtil.memFree(prepped);
            if (unpacked != src) MemoryUtil.memFree(unpacked);
        }
        trackMipUploadForTexture(glId, level, meta.levels());
        return true;
    }

    public void texParameteri(ContextState st, int pname, int param, int glId) {
        if (glId == 0) return;
        final TextureSamplerState ss = resourceManager.getOrCreateTexSamplerState(glId);
        if (ss.invalidate(ss.seti(pname, param))) st.samplerBindGen++;
    }

    public void texParameterf(ContextState st, int pname, float param, int glId) {
        if (glId == 0) return;
        final TextureSamplerState ss = resourceManager.getOrCreateTexSamplerState(glId);
        if (ss.invalidate(ss.setf(pname, param))) st.samplerBindGen++;
    }

    /// requires a flush + submit to not read stale data
    public void readbackTexture(long texHandle, int x, int y, int w, int h, int level, ByteBuffer output) {
        if (texHandle == 0 || output == null) return;

        final long cb = SDL_AcquireGPUCommandBuffer(device.getDevice());
        if (cb == 0) return;
        resourceManager.downloadFromTexture(cb, texHandle, x, y, w, h, level, output);
    }

    public long ensureReadbackStaging(long bytes) {
        if (bytes > Integer.MAX_VALUE) throw new IllegalArgumentException("readback of " + bytes + " bytes exceeds the staging limit");
        if (readbackStaging == null || readbackStaging.capacity() < bytes) {
            if (readbackStaging != null) MemoryUtil.memFree(readbackStaging);
            readbackStaging = MemoryUtil.memAlloc((int) Math.max(bytes, 64 * 1024));
            readbackStagingAddress = MemoryUtil.memAddress(readbackStaging);
        }
        return readbackStagingAddress;
    }

    public ByteBuffer readbackStagingRegion(int offset, int size) {
        readbackStaging.limit(offset + size);
        readbackStaging.position(offset);
        return readbackStaging;
    }

    public void readbackTextureToStaging(long texHandle, int x, int y, int w, int h, int level, int offset, int size) {
        readbackTexture(texHandle, x, y, w, h, level, readbackStagingRegion(offset, size));
        readbackStaging.clear();
    }

    public void shutdown() {
        if (readbackStaging != null) {
            MemoryUtil.memFree(readbackStaging);
            readbackStaging = null;
            readbackStagingAddress = 0L;
        }
    }

    public void copyTexSubImageImpl(ContextState st, int destGlId, int level, int xoffset, int yoffset, int x, int y, int width, int height) {
        if (destGlId == 0) return;
        final long destTex = resourceManager.getTextureHandle(destGlId);
        if (destTex == 0) return;

        if (st.boundReadFboId == 0) {
            copyFromDefaultFramebuffer(st, destGlId, destTex, level, xoffset, yoffset, x, y, width, height);
            return;
        }

        final FboState fbo = resourceManager.getFbo(st.boundReadFboId);
        if (fbo == null) return;

        final ResourceManager.TextureMeta destMeta = resourceManager.getTextureMeta(destGlId);
        final boolean isDepthDest = destMeta != null && PixelOps.isDepthFormat(destMeta.sdlFormat());
        final long srcTex = isDepthDest ? fbo.depthTexture : fbo.colorTextures[fbo.readBufferIndex];
        if (srcTex == 0) return;

        final int srcGlId = isDepthDest ? fbo.depthGlId : fbo.colorGlIds[fbo.readBufferIndex];
        final int srcLevel = isDepthDest ? fbo.depthLevel : fbo.colorLevels[fbo.readBufferIndex];
        final ResourceManager.TextureMeta srcMeta = srcGlId != 0 ? resourceManager.getTextureMeta(srcGlId) : null;
        final CopyRectClip.Rect r = st.copyRect;
        if (!CopyRectClip.clip(x, y, xoffset, yoffset, width, height, srcMeta != null ? levelWidth(srcMeta, srcLevel) : fbo.width, srcMeta != null ? levelHeight(srcMeta, srcLevel) : fbo.height, levelWidth(destMeta, level), levelHeight(destMeta, level), r)) return;
        final int sx = r.srcX;
        final int sy = r.srcY;
        final int dx = r.dstX;
        final int dy = r.dstY;
        final int w = r.width;
        final int h = r.height;

        fboClearTracker.materializePendingClearForTexture(st, srcTex);
        fboClearTracker.resolveDestinationForWrite(st, destTex, destMeta, level, dx, dy, 0, w, h, true);

        if (isDepthDest || (srcMeta != null && destMeta != null && srcMeta.sdlFormat() == destMeta.sdlFormat())) {
            copyTexture(srcTex, srcLevel, sx, sy, destTex, level, dx, dy, w, h);
        } else {
            blitTexture(srcTex, srcLevel, sx, sy, w, h, destTex, level, dx, dy, w, h, GL11.GL_NEAREST);
        }
        fillPaddedAlpha(st, srcMeta, destTex, destMeta, level, dx, dy, w, h);
    }

    public static int levelWidth(ResourceManager.TextureMeta meta, int level) {
        return meta != null ? TextureInfo.mipLevelSize(meta.width(), level) : 0;
    }

    public static int levelHeight(ResourceManager.TextureMeta meta, int level) {
        return meta != null ? TextureInfo.mipLevelSize(meta.height(), level) : 0;
    }

    private void copyFromDefaultFramebuffer(ContextState st, int destGlId, long destTex, int level, int xoffset, int yoffset, int x, int y, int width, int height) {
        final ResourceManager.TextureMeta destMeta = resourceManager.getTextureMeta(destGlId);
        if (destMeta != null && PixelOps.isDepthFormat(destMeta.sdlFormat())) return;

        final long srcTex = frameManager.getFbo0Texture();
        if (srcTex == 0) return;
        final int srcFullW = frameManager.getFbo0Width();
        final int srcFullH = frameManager.getFbo0Height();
        if (srcFullW <= 0 || srcFullH <= 0) return;

        final CopyRectClip.Rect r = st.copyRect;
        if (!CopyRectClip.clip(x, y, xoffset, yoffset, width, height, srcFullW, srcFullH, levelWidth(destMeta, level), levelHeight(destMeta, level), r)) return;
        final int sx = r.srcX;
        final int sy = r.srcY;
        final int dx = r.dstX;
        final int dy = r.dstY;
        final int w = r.width;
        final int h = r.height;

        if (st.pendingSwapchainClear || st.pendingSwapchainDepthClear || st.pendingSwapchainStencilClear) {
            frameManager.ensureFbo0RenderPass(frameManager.frame(), st);
        }
        fboClearTracker.resolveDestinationForWrite(st, destTex, destMeta, level, dx, dy, 0, w, h, true);

        blitTexture(srcTex, 0, sx, srcFullH - sy - h, w, h, destTex, level, dx, dy, w, h, GL11.GL_NEAREST, SDL_FLIP_VERTICAL);
        fillPaddedAlpha(st, null, destTex, destMeta, level, dx, dy, w, h);
    }

    /** A copy brings the alpha of its source along. */
    public void fillPaddedAlpha(ContextState st, ResourceManager.TextureMeta srcMeta, long dstTex, ResourceManager.TextureMeta dstMeta, int level, int x, int y, int w, int h) {
        if (dstMeta == null || !dstMeta.padsAlpha() || srcMeta != null && srcMeta.padsAlpha() || frameManager.getCommandBuffer() == 0) return;
        attachmentClear.fillAlpha(st, dstTex, dstMeta.sdlFormat(), level, levelWidth(dstMeta, level), levelHeight(dstMeta, level), x, y, w, h);
    }

    public static boolean canCopyInsteadOfBlit(ResourceManager.TextureMeta src, ResourceManager.TextureMeta dst, int srcW, int srcH, int dstW, int dstH) {
        return src != null && dst != null && src.sdlFormat() == dst.sdlFormat() && srcW > 0 && srcH > 0 && srcW == dstW && srcH == dstH;
    }

    public void copyTexture(long srcTex, int srcLevel, int srcX, int srcY, long dstTex, int dstLevel, int dstX, int dstY, int w, int h) {
        final long cp = frameManager.ensureCopyPass();
        if (cp == 0) return;
        resourceManager.flushBatchedUploads(cp);
        copyTexture(resourceManager, cp, srcTex, srcLevel, srcX, srcY, dstTex, dstLevel, dstX, dstY, w, h);
    }

    public static void copyTexture(ResourceManager resourceManager, long cp, long srcTex, int srcLevel, int srcX, int srcY, long dstTex, int dstLevel, int dstX, int dstY, int w, int h) {
        if (cp == 0) return;
        try (var stack = MemoryStack.stackPush()) {
            final var src = SDL_GPUTextureLocation.calloc(stack).texture(srcTex).mip_level(srcLevel).x(srcX).y(srcY);
            final var dst = SDL_GPUTextureLocation.calloc(stack).texture(dstTex).mip_level(dstLevel).x(dstX).y(dstY);
            SDL_CopyGPUTextureToTexture(cp, src, dst, w, h, 1, false);
            resourceManager.markTextureWritten(dstTex);
        }
    }

    public void blitTexture(long srcTex, int srcLevel, int srcX, int srcY, int srcW, int srcH, long dstTex, int dstLevel, int dstX, int dstY, int dstW, int dstH, int glFilter) {
        blitTexture(srcTex, srcLevel, srcX, srcY, srcW, srcH, dstTex, dstLevel, dstX, dstY, dstW, dstH, glFilter, SDL_FLIP_NONE);
    }

    public void blitTexture(long srcTex, int srcLevel, int srcX, int srcY, int srcW, int srcH, long dstTex, int dstLevel, int dstX, int dstY, int dstW, int dstH, int glFilter, int flipMode) {
        frameManager.endCopyPassIfActive();
        frameManager.endRenderPassIfActive(FrameManager.PASS_END_COPY);
        final long cb = frameManager.getCommandBuffer();
        if (cb == 0) return;
        recordBlit(cb, srcTex, srcLevel, 0, srcX, srcY, srcW, srcH, dstTex, dstLevel, 0, dstX, dstY, dstW, dstH, glFilter, flipMode);
        resourceManager.markTextureWritten(dstTex);
    }

    private void recordBlit(long cb, long srcTex, int srcLevel, int srcLayer, int srcX, int srcY, int srcW, int srcH, long dstTex, int dstLevel, int dstLayer, int dstX, int dstY, int dstW, int dstH, int glFilter, int flipMode) {
        try (var stack = MemoryStack.stackPush()) {
            final var info = SDL_GPUBlitInfo.calloc(stack);
            info.source().texture(srcTex).mip_level(srcLevel).layer_or_depth_plane(srcLayer).x(srcX).y(srcY).w(srcW).h(srcH);
            info.destination().texture(dstTex).mip_level(dstLevel).layer_or_depth_plane(dstLayer).x(dstX).y(dstY).w(dstW).h(dstH);
            info.filter(glFilter == GL11.GL_LINEAR ? SDL_GPU_FILTER_LINEAR : SDL_GPU_FILTER_NEAREST);
            info.flip_mode(flipMode);
            frameManager.noteBlit();
            SDL_BlitGPUTexture(cb, info);
        }
    }

    public void generateMipmaps(long cb, long texture, ResourceManager.TextureMeta meta) {
        final int target = meta.glTarget();
        final boolean volume = target == GL12.GL_TEXTURE_3D;
        final boolean flat = target == GL11.GL_TEXTURE_2D || target == GL11.GL_TEXTURE_1D || target == GL30.GL_TEXTURE_2D_ARRAY;
        if (!device.needsMipBlitChain() || !(volume || flat && meta.width() != meta.height())) {
            SDL_GenerateMipmapsForGPUTexture(cb, texture);
            resourceManager.markTextureWritten(texture);
            return;
        }
        for (int level = 1; level < meta.levels(); level++) {
            final int srcW = TextureInfo.mipLevelSize(meta.width(), level - 1);
            final int srcH = TextureInfo.mipLevelSize(meta.height(), level - 1);
            final int dstW = TextureInfo.mipLevelSize(meta.width(), level);
            final int dstH = TextureInfo.mipLevelSize(meta.height(), level);
            final int slices = volume ? TextureInfo.mipLevelSize(meta.depth(), level) : Math.max(1, meta.depth());
            for (int slice = 0; slice < slices; slice++) {
                recordBlit(cb, texture, level - 1, volume ? 2 * slice : slice, 0, 0, srcW, srcH, texture, level, slice, 0, 0, dstW, dstH, GL11.GL_LINEAR, SDL_FLIP_NONE);
            }
        }
        resourceManager.markTextureWritten(texture);
    }

    public void trackMipUploadForTexture(int glId, int level, int levels) {
        final FrameManager.FrameState f = frameManager.frame();
        if (level > 0) {
            f.pendingMipGen.remove(glId);
        } else if (levels > 1) {
            f.pendingMipGen.add(glId);
        }
    }

    public void clearPendingMipGen(int glId) {
        frameManager.frame().pendingMipGen.remove(glId);
    }

    public void drainPendingMipGen() {
        final FrameManager.FrameState f = frameManager.frame();
        if (f.pendingMipGen.isEmpty()) return;
        final long uploadCb = f.commandBuffer != 0 ? f.commandBuffer : f.pendingUploadCommandBuffer;
        if (uploadCb == 0) { f.pendingMipGen.clear(); return; }

        final int[] glIds = f.pendingMipGen.toIntArray();
        f.pendingMipGen.clear();

        frameManager.endCopyPassIfActive();
        frameManager.endRenderPassIfActive(FrameManager.PASS_END_COPY);

        for (int glId : glIds) {
            final long handle = resourceManager.getTextureHandle(glId);
            if (handle == 0) continue;
            final ResourceManager.TextureMeta meta = resourceManager.getTextureMeta(glId);
            if (meta == null || meta.levels() <= 1 || PixelOps.isDepthFormat(meta.sdlFormat())) continue;
            generateMipmaps(uploadCb, handle, meta);
        }

        if (!frameManager.submitTracked(f, uploadCb)) {
            device.reportGpuFailure("submit mipmap generation CB");
        }
        frameManager.noteMipGenSubmit();

        if (f.commandBuffer == uploadCb) {
            f.commandBuffer = 0;
        } else {
            f.pendingUploadCommandBuffer = 0;
            f.pendingUploadBytes = 0;
            f.pendingUploadCommands = 0;
        }
    }
}
