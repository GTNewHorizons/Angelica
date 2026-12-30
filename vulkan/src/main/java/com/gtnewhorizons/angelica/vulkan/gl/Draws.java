package com.gtnewhorizons.angelica.vulkan.gl;

import com.gtnewhorizons.angelica.glsm.GLContextState;
import com.gtnewhorizons.angelica.glsm.GLStateManager;
import com.gtnewhorizons.angelica.glsm.GLTypes;
import com.gtnewhorizons.angelica.glsm.IssuedState;
import com.gtnewhorizons.angelica.vulkan.device.Vk;
import com.gtnewhorizons.angelica.vulkan.device.VulkanException;
import com.gtnewhorizons.angelica.vulkan.pipeline.PipelineKey;
import com.gtnewhorizons.angelica.vulkan.pipeline.PipelineState;
import com.gtnewhorizons.angelica.vulkan.resource.BufferObject;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL40;
import org.lwjgl.system.MemoryUtil;
import org.lwjgl.vulkan.EXTMultiDraw;
import org.lwjgl.vulkan.VK10;
import org.lwjgl.vulkan.VkCommandBuffer;
import org.lwjgl.vulkan.VkMultiDrawIndexedInfoEXT;
import org.lwjgl.vulkan.VkMultiDrawInfoEXT;

import java.nio.IntBuffer;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

final class Draws {

    private static final Logger LOG = LogManager.getLogger("Angelica/Vulkan");

    private final VulkanSession session;
    private final int maxIndirectDraws;
    private final int maxMultiDraws;
    private final Set<PipelineKey> failures = ConcurrentHashMap.newKeySet();
    private final Set<Long> reported = ConcurrentHashMap.newKeySet();

    Draws(VulkanSession session) {
        this.session = session;
        maxIndirectDraws = session.caps.maxDrawIndirectCount();
        maxMultiDraws = session.caps.maxMultiDraws();
    }

    boolean hasFailed(PipelineKey key) {
        return !failures.isEmpty() && failures.contains(key);
    }

    boolean retriesAfterFailure(PipelineKey key, int program, PipelineState state, VulkanException failure) {
        final boolean outOfMemory = Vk.isOutOfMemory(failure.result());
        if (outOfMemory) GLStateManager.recordError(GL11.GL_OUT_OF_MEMORY);
        else failures.add(key.copy());
        if (reported.add(outOfMemory ? -state.stages.serial : state.stages.serial)) LOG.error("Draws of program {} into {} are left out: its pipeline cannot be built", program, state.formats, failure);
        return outOfMemory;
    }

    void arrays(int mode, int first, int count, int instances) {
        final DrawCall d = session.contextOperation().drawCall;
        final GLContextState c = GLStateManager.ctx();
        if (!d.accepts(c, mode, first < 0 || count < 0 || instances < 0) || count == 0 || instances == 0) return;
        if (!d.begin(mode, first, count, 0, instances)) return;
        VK10.vkCmdDraw(d.cmd(), count, instances, first, 0);
        d.end(1);
    }

    void multiArrays(int mode, IntBuffer firsts, IntBuffer counts) {
        final DrawCall d = session.contextOperation().drawCall;
        final GLContextState c = GLStateManager.ctx();
        final int draws = firsts.remaining();
        final int firstAt = firsts.position();
        final int countAt = counts.position();
        int start = Integer.MAX_VALUE;
        int end = 0;
        boolean negative = false;
        for (int i = 0; i < draws; i++) {
            final int first = firsts.get(firstAt + i);
            final int count = counts.get(countAt + i);
            negative |= first < 0 || count < 0;
            if (count <= 0) continue;
            start = Math.min(start, first);
            end = Math.max(end, first + count);
        }
        if (!d.accepts(c, mode, false)) return;
        if (negative) {
            GLStateManager.recordError(GL11.GL_INVALID_VALUE);
            return;
        }
        if (end == 0 || !d.begin(mode, start, end - start, 0, 1)) return;
        final long infos = d.multiDraws((long) draws * VkMultiDrawInfoEXT.SIZEOF);
        for (int i = 0; i < draws; i++) {
            final long info = infos + (long) i * VkMultiDrawInfoEXT.SIZEOF;
            VkMultiDrawInfoEXT.nfirstVertex(info, firsts.get(firstAt + i));
            VkMultiDrawInfoEXT.nvertexCount(info, counts.get(countAt + i));
        }
        drawArrays(d, infos, draws);
        d.end(draws);
    }

    void elements(int mode, int count, int type, long offset, int instances, int baseVertex, int baseInstance) {
        final DrawCall d = session.contextOperation().drawCall;
        final GLContextState c = GLStateManager.ctx();
        if (!d.accepts(c, mode, count < 0 || instances < 0) || !d.acceptsIndices(type, false) || count == 0 || instances == 0) return;
        if (offset < 0L || !d.begin(mode, 0, VertexInputs.UNKNOWN_COUNT, baseInstance, instances)) return;
        final long firstIndex = offset / GLTypes.sizeBytes(type);
        final int available = d.available(firstIndex, count);
        VK10.vkCmdDrawIndexed(d.cmd(), available, instances, available == 0 ? 0 : (int) firstIndex, baseVertex, baseInstance);
        d.end(1);
    }

    void multiElements(int mode, long pCounts, int type, long pOffsets, int draws, long pBaseVertices) {
        final DrawCall d = session.contextOperation().drawCall;
        final GLContextState c = GLStateManager.ctx();
        boolean negative = false;
        boolean any = false;
        for (int i = 0; i < draws; i++) {
            final int count = MemoryUtil.memGetInt(pCounts + (long) i * Integer.BYTES);
            negative |= count < 0;
            any |= count > 0;
        }
        if (!d.accepts(c, mode, draws < 0) || !d.acceptsIndices(type, negative) || !any) return;
        if (!d.begin(mode, 0, VertexInputs.UNKNOWN_COUNT, 0, 1)) return;
        final int size = GLTypes.sizeBytes(type);
        final long infos = d.multiDraws((long) draws * VkMultiDrawIndexedInfoEXT.SIZEOF);
        for (int i = 0; i < draws; i++) {
            final int count = MemoryUtil.memGetInt(pCounts + (long) i * Integer.BYTES);
            final long firstIndex = MemoryUtil.memGetAddress(pOffsets + (long) i * Long.BYTES) / size;
            final int available = firstIndex < 0L ? 0 : d.available(firstIndex, count);
            final long info = infos + (long) i * VkMultiDrawIndexedInfoEXT.SIZEOF;
            VkMultiDrawIndexedInfoEXT.nfirstIndex(info, available == 0 ? 0 : (int) firstIndex);
            VkMultiDrawIndexedInfoEXT.nindexCount(info, available);
            VkMultiDrawIndexedInfoEXT.nvertexOffset(info, MemoryUtil.memGetInt(pBaseVertices + (long) i * Integer.BYTES));
        }
        drawIndexed(d, infos, draws);
        d.end(draws);
    }

    private void drawArrays(DrawCall d, long infos, int draws) {
        final VkCommandBuffer cmd = d.cmd();
        if (maxMultiDraws == 0) {
            for (int i = 0; i < draws; i++) {
                final long info = infos + (long) i * VkMultiDrawInfoEXT.SIZEOF;
                if (VkMultiDrawInfoEXT.nvertexCount(info) != 0) VK10.vkCmdDraw(cmd, VkMultiDrawInfoEXT.nvertexCount(info), 1, VkMultiDrawInfoEXT.nfirstVertex(info), 0);
            }
            return;
        }
        for (int done = 0; done < draws; done += Math.min(maxMultiDraws, draws - done)) {
            EXTMultiDraw.nvkCmdDrawMultiEXT(cmd, Math.min(maxMultiDraws, draws - done), infos + (long) done * VkMultiDrawInfoEXT.SIZEOF, 1, 0, VkMultiDrawInfoEXT.SIZEOF);
        }
    }

    private void drawIndexed(DrawCall d, long infos, int draws) {
        final VkCommandBuffer cmd = d.cmd();
        if (maxMultiDraws == 0) {
            for (int i = 0; i < draws; i++) {
                final long info = infos + (long) i * VkMultiDrawIndexedInfoEXT.SIZEOF;
                final int count = VkMultiDrawIndexedInfoEXT.nindexCount(info);
                if (count != 0) VK10.vkCmdDrawIndexed(cmd, count, 1, VkMultiDrawIndexedInfoEXT.nfirstIndex(info), VkMultiDrawIndexedInfoEXT.nvertexOffset(info), 0);
            }
            return;
        }
        for (int done = 0; done < draws; done += Math.min(maxMultiDraws, draws - done)) {
            EXTMultiDraw.nvkCmdDrawMultiIndexedEXT(cmd, Math.min(maxMultiDraws, draws - done), infos + (long) done * VkMultiDrawIndexedInfoEXT.SIZEOF, 1, 0, VkMultiDrawIndexedInfoEXT.SIZEOF, 0L);
        }
    }

    void indirect(int mode, int type, long offset, int draws, int stride) {
        final DrawCall d = session.contextOperation().drawCall;
        final GLContextState c = GLStateManager.ctx();
        if (!d.accepts(c, mode, false)) return;
        final BufferObject commands = session.buffers.get(IssuedState.boundBuffer(c, GL40.GL_DRAW_INDIRECT_BUFFER));
        final int error = IndirectCommands.check(offset, draws, stride, BufferObject.commandSourceSize(commands));
        if (GlErrors.record(error) || draws == 0 || !d.acceptsIndices(type, false)) return;

        d.indirect(commands);
        if (!d.begin(mode, 0, VertexInputs.UNKNOWN_COUNT, 0, VertexInputs.UNKNOWN_COUNT)) return;
        final int step = IndirectCommands.stride(stride);
        final int batch = IndirectCommands.batch(step, maxIndirectDraws);
        final VkCommandBuffer cmd = d.cmd();
        for (int done = 0; done < draws; done += batch) {
            final int n = Math.min(batch, draws - done);
            VK10.vkCmdDrawIndexedIndirect(cmd, d.commandBuffer(), offset + (long) done * step, n, step);
        }
        d.end((draws - 1) / batch + 1);
    }
}
