package com.gtnewhorizons.angelica.vulkan.gl;

import com.gtnewhorizons.angelica.glsm.GLContextState;
import com.gtnewhorizons.angelica.glsm.GLStateManager;
import com.gtnewhorizons.angelica.glsm.IssuedState;
import com.gtnewhorizons.angelica.vulkan.device.Vk;
import com.gtnewhorizons.angelica.vulkan.device.VulkanException;
import com.gtnewhorizons.angelica.vulkan.frame.Recorder;
import com.gtnewhorizons.angelica.vulkan.pipeline.PipelineCache.Pipeline;
import com.gtnewhorizons.angelica.vulkan.resource.BufferObject;
import com.gtnewhorizons.angelica.vulkan.resource.BufferVersion;
import com.gtnewhorizons.angelica.vulkan.shader.ProgramExecutable;
import com.gtnewhorizons.angelica.vulkan.shader.VulkanProgram;
import it.unimi.dsi.fastutil.ints.IntList;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import it.unimi.dsi.fastutil.longs.LongSet;
import it.unimi.dsi.fastutil.longs.LongSets;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.jetbrains.annotations.Nullable;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL43;
import org.lwjgl.vulkan.VK10;
import org.lwjgl.vulkan.VK13;
import org.lwjgl.vulkan.VkCommandBuffer;

final class Dispatches {

    private static final Logger LOG = LogManager.getLogger("Angelica/Vulkan");
    private static final int MAX_STARTS = 64;

    private final VulkanSession session;
    private final int maxGroupsX;
    private final int maxGroupsY;
    private final int maxGroupsZ;
    private final LongSet failures = LongSets.synchronize(new LongOpenHashSet());
    private final LongSet reported = LongSets.synchronize(new LongOpenHashSet());

    Dispatches(VulkanSession session) {
        this.session = session;
        final IntList maxGroups = session.caps.limits().maxComputeWorkGroupCount();
        maxGroupsX = maxGroups.getInt(0);
        maxGroupsY = maxGroups.getInt(1);
        maxGroupsZ = maxGroups.getInt(2);
    }

    void dispatchCompute(int groupsX, int groupsY, int groupsZ) {
        final RecorderState r = session.operation();
        final GLContextState c = GLStateManager.ctx();
        if (compute(c) == null) {
            GLStateManager.recordError(GL11.GL_INVALID_OPERATION);
        } else if (Integer.compareUnsigned(groupsX, maxGroupsX) > 0 || Integer.compareUnsigned(groupsY, maxGroupsY) > 0 || Integer.compareUnsigned(groupsZ, maxGroupsZ) > 0) {
            GLStateManager.recordError(GL11.GL_INVALID_VALUE);
        } else if (groupsX != 0 && groupsY != 0 && groupsZ != 0) {
            dispatch(r, c, groupsX, groupsY, groupsZ, null, 0L);
        }
    }

    void dispatchComputeIndirect(long offset) {
        final RecorderState r = session.operation();
        final GLContextState c = GLStateManager.ctx();
        final BufferObject counts = session.buffers.get(IssuedState.boundBuffer(c, GL43.GL_DISPATCH_INDIRECT_BUFFER));
        final int error = compute(c) == null ? GL11.GL_INVALID_OPERATION : IndirectCommands.checkDispatch(offset, BufferObject.commandSourceSize(counts));
        if (!GlErrors.record(error)) dispatch(r, c, 0, 0, 0, counts, offset);
    }

    private @Nullable ProgramExecutable compute(GLContextState c) {
        final VulkanProgram p = session.programs.get(c.activeProgram);
        final ProgramExecutable e = p == null ? null : p.executable;
        return e != null && e.pipelineStages.isCompute() ? e : null;
    }

    void dispatch(RecorderState r, GLContextState c, int groupsX, int groupsY, int groupsZ, @Nullable BufferObject counts, long offset) {
        final Recorder recorder = r.recorder;
        for (int starts = 0; starts < MAX_STARTS; starts++) {
            final ProgramExecutable e = compute(c);
            if (e == null || failures.contains(e.pipelineStages.serial)) return;
            final Pipeline pipeline;
            try {
                pipeline = r.compute.compute(e.pipelineStages);
            } catch (VulkanException failure) {
                failed(c.activeProgram, e, failure);
                return;
            } catch (IllegalStateException gone) {
                if (compute(c) == e) throw gone;
                continue;
            }

            BufferVersion version = null;
            if (counts != null) {
                version = counts.read(recorder);
                if (version == null) return;
                r.computeResources.fetches(version, VK13.VK_PIPELINE_STAGE_2_DRAW_INDIRECT_BIT, VK13.VK_ACCESS_2_INDIRECT_COMMAND_READ_BIT);
            }
            try {
                if (r.computeResources.prepare(recorder, c, e, null, 0) == ResourceBinder.RECORDING_ENDED) continue;
                if (!r.compute.bind(pipeline, e.pipelineStages.layout)) continue;
            } catch (VulkanException failure) {
                r.compute.reset();
                GlErrors.reportOutOfMemory(failure);
                return;
            }

            final VkCommandBuffer cmd = recorder.commands().cmd();
            if (version == null) VK10.vkCmdDispatch(cmd, groupsX, groupsY, groupsZ);
            else VK10.vkCmdDispatchIndirect(cmd, version.handle(), offset);
            recorder.worked(1);
            r.computeResources.recorded(recorder);
            return;
        }
        throw new IllegalStateException("A dispatch started over " + MAX_STARTS + " times: something it uses is replaced each time");
    }

    private void failed(int program, ProgramExecutable e, VulkanException failure) {
        final long serial = e.pipelineStages.serial;
        final boolean outOfMemory = Vk.isOutOfMemory(failure.result());
        if (outOfMemory) GLStateManager.recordError(GL11.GL_OUT_OF_MEMORY);
        else failures.add(serial);
        if (reported.add(serial) || !outOfMemory) LOG.error("Dispatches of program {} are left out: its pipeline cannot be built", program, failure);
    }

    void memoryBarrier(int barriers) {
        final RecorderState r = session.recorder();
        if (r.scope.isOpen()) r.recorder.commands().storage().explicitBarrier(barriers, r.scope.generation());
    }
}
