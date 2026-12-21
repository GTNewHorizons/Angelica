package com.gtnewhorizons.angelica.sdlgpu.pipeline;

import com.gtnewhorizons.angelica.glsm.GLContextState;
import com.gtnewhorizons.angelica.glsm.GLStateManager;
import com.gtnewhorizons.angelica.sdlgpu.frame.ContextState;
import com.gtnewhorizons.angelica.sdlgpu.frame.FrameManager;
import com.gtnewhorizons.angelica.sdlgpu.frame.FrameManager.FrameState;
import com.gtnewhorizons.angelica.sdlgpu.resource.FormatMap;
import com.gtnewhorizons.angelica.sdlgpu.resource.ResourceManager;
import com.gtnewhorizons.angelica.spirv.util.MemoryAccess;
import it.unimi.dsi.fastutil.ints.IntOpenHashSet;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.lwjgl.sdl.SDL_GPUBufferBinding;

import java.nio.ByteBuffer;

import static org.lwjgl.sdl.SDLGPU.*;

public final class DrawDispatch {
    private static final Logger LOG = LogManager.getLogger("Angelica-SDLGPU");

    public interface UploadSink {
        public void enqueuePreCopied(ByteBuffer data, long dstHandle, long dstOffset);
    }

    private final FrameManager frameManager;
    private final ResourceManager resourceManager;
    private final PipelineApplier pipelineApplier;

    private final IntOpenHashSet restartShadowMissingWarned = new IntOpenHashSet();
    public boolean restartMultiDrawWarned;
    private boolean prepareFrameInactiveWarned;
    private boolean prepareRpInactiveWarned;
    private boolean drawArraysRpInactiveWarned;

    public DrawDispatch(FrameManager frameManager, ResourceManager resourceManager, PipelineApplier pipelineApplier) {
        this.frameManager = frameManager;
        this.resourceManager = resourceManager;
        this.pipelineApplier = pipelineApplier;
    }

    public void setPrimitiveTypeForDraw(ContextState st, int newType) {
        if (st.pipeline.primitiveType != newType) {
            st.pipeline.primitiveType = newType;
            st.pipeline.markOutputDirty();
        }
    }

    public void bindIndexBufferIfChanged(ContextState st, long renderPass, long eboHandle, int indexSize, int offset) {
        if (st.lastBoundEboHandle == eboHandle && st.lastBoundEboIndexSize == indexSize && st.lastBoundEboOffset == offset) return;
        final long addr = st.eboBinding.address();
        MemoryAccess.putAddress(addr + SDL_GPUBufferBinding.BUFFER, eboHandle);
        MemoryAccess.putInt(addr + SDL_GPUBufferBinding.OFFSET, offset);
        SDL_BindGPUIndexBuffer(renderPass, st.eboBinding, indexSize);
        st.frameUses.add(eboHandle);
        st.lastBoundEboHandle = eboHandle;
        st.lastBoundEboIndexSize = indexSize;
        st.lastBoundEboOffset = offset;
    }

    public void warnDrawArraysNoRenderPass(int mode, int boundFbo) {
        if (drawArraysRpInactiveWarned) return;
        drawArraysRpInactiveWarned = true;
        LOG.warn("drawArrays: render pass not active after ensureRenderPass; draw skipped (mode=0x{} boundFbo={}). Further drops counted in sdl.droppedDraws.", Integer.toHexString(mode), boundFbo);
    }

    public boolean prepareIndexedDraw(ContextState st, int mode, int type) {
        final FrameState f = frameManager.frame();
        if (!frameManager.isFrameActive(f)) {
            f.droppedDrawsThisFrame++;
            if (!prepareFrameInactiveWarned) {
                prepareFrameInactiveWarned = true;
                LOG.warn("prepareIndexedDraw: frame not active; draw skipped (mode=0x{} type=0x{})", Integer.toHexString(mode), Integer.toHexString(type));
            }
            return false;
        }
        setPrimitiveTypeForDraw(st, FormatMap.mapPrimitiveType(mode));
        pipelineApplier.ensureDrawRenderPass(st, f);
        if (!frameManager.isRenderPassActive(f)) {
            f.droppedDrawsThisFrame++;
            if (!prepareRpInactiveWarned) {
                prepareRpInactiveWarned = true;
                LOG.warn("prepareIndexedDraw: render pass not active after ensureRenderPass; draw skipped (mode=0x{} type=0x{} boundFbo={})", Integer.toHexString(mode), Integer.toHexString(type), st.boundFboId);
            }
            return false;
        }
        if (!pipelineApplier.applyPipelineAndState(st, f)) {
            f.droppedDrawsThisFrame++;
            return false;
        }
        return true;
    }

    public void issueIndexedDraw(ContextState st, long rp, int ebo, int indexType, int count, int instances, int firstIndex, int baseVertex, int firstInstance) {
        if (count <= 0 || instances <= 0) return;
        final EBOSplitScanner.EboSplit[] full;
        final GLContextState glCtx = GLStateManager.ctx();
        if (glCtx.restartActive(indexType)) {
            full = resourceManager.getOrScanSplits(ebo, indexType, glCtx.restartIndex(indexType));
            if (full == null && restartShadowMissingWarned.add(ebo)) {
                LOG.warn("primitive restart enabled but EBO {} was uploaded earlier; cannot CPU-scan. Enable GL_PRIMITIVE_RESTART before uploading the EBO to fix.", ebo);
            }
        } else {
            full = null;
        }
        if (full == null) {
            SDL_DrawGPUIndexedPrimitives(rp, count, instances, firstIndex, baseVertex, firstInstance);
            return;
        }
        st.ensureEboSplitScratch(full.length);
        final int n = EBOSplitScanner.sliceSplits(full, firstIndex, count, st.eboSplitFirsts, st.eboSplitCounts);
        for (int i = 0; i < n; i++) {
            final int sCount = st.eboSplitCounts[i];
            if (sCount <= 0) continue;
            SDL_DrawGPUIndexedPrimitives(rp, sCount, instances, firstIndex + st.eboSplitFirsts[i], baseVertex, firstInstance);
        }
    }

    public void clearWarnedState() {
        restartShadowMissingWarned.clear();
        restartMultiDrawWarned = false;
    }
}
