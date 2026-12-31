package com.gtnewhorizons.angelica.vulkan.gl;

import com.gtnewhorizons.angelica.glsm.GLContextState;
import com.gtnewhorizons.angelica.glsm.GLTypes;
import com.gtnewhorizons.angelica.glsm.IssuedState;
import com.gtnewhorizons.angelica.vulkan.Approximation;
import com.gtnewhorizons.angelica.vulkan.device.DeviceFeature;
import com.gtnewhorizons.angelica.vulkan.device.VulkanException;
import com.gtnewhorizons.angelica.vulkan.frame.CommandRecorder;
import com.gtnewhorizons.angelica.vulkan.frame.Recorder;
import com.gtnewhorizons.angelica.vulkan.frame.RecorderLayer;
import com.gtnewhorizons.angelica.vulkan.pipeline.DynamicValues;
import com.gtnewhorizons.angelica.vulkan.pipeline.PipelineCache.Pipeline;
import com.gtnewhorizons.angelica.vulkan.pipeline.PipelineKey;
import com.gtnewhorizons.angelica.vulkan.pipeline.PipelineState;
import com.gtnewhorizons.angelica.vulkan.pipeline.RenderTargets;
import com.gtnewhorizons.angelica.vulkan.pipeline.Topology;
import com.gtnewhorizons.angelica.vulkan.resource.BufferObject;
import com.gtnewhorizons.angelica.vulkan.resource.BufferVersion;
import com.gtnewhorizons.angelica.vulkan.shader.ProgramExecutable;
import com.gtnewhorizons.angelica.vulkan.shader.ProgramReflection;
import com.gtnewhorizons.angelica.vulkan.shader.ProgramStages;
import com.gtnewhorizons.angelica.vulkan.shader.VulkanProgram;
import org.jetbrains.annotations.Nullable;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL30;
import org.lwjgl.opengl.GL32;
import org.lwjgl.opengl.GL33;
import org.lwjgl.opengl.GL40;
import org.lwjgl.vulkan.EXTIndexTypeUint8;
import org.lwjgl.vulkan.VK10;
import org.lwjgl.vulkan.VK13;
import org.lwjgl.vulkan.VkCommandBuffer;

final class DrawCall implements RecorderLayer {

    private static final int EVERY_MODE = (1 << GL40.GL_PATCHES) - 1;
    private static final int BLEND = 1 << GLContextState.GEN_BLEND;
    private static final int RECENT = 256;
    private static final int MAX_STARTS = 64;

    private static final int READY = 0;
    private static final int LEFT_OUT = 1;
    private static final int AGAIN = 2;

    private final VulkanSession session;
    private final RecorderState r;
    private final Recorder recorder;
    private final PipelineState state = new PipelineState();
    private final PipelineInputs pipelineInputs;
    private final DynamicValues values = new DynamicValues();
    private final boolean drawsAdjacency;
    private final boolean emulatesLogicOp;

    private GLContextState c;
    private RenderTargets targets;
    private @Nullable ProgramExecutable executable;
    private int moved;
    private boolean pipelineMoved = true;
    private boolean lastDrawThrew;
    private String replaced = "";

    private @Nullable ProgramExecutable checkedExecutable;
    private int checkedUnits;
    private boolean samplersConflict;
    private int drawableModes = modes(null);
    private @Nullable RenderTargets checkedTargets;
    private boolean dualSourceConflict;

    private final PipelineKey key = new PipelineKey();
    private final Pipeline[] recent = new Pipeline[RECENT];
    private @Nullable Pipeline pipeline;

    private int indexType;
    private @Nullable BufferObject indices;
    private @Nullable BufferObject commands;
    private @Nullable BufferVersion indexVersion;
    private @Nullable BufferVersion commandVersion;

    private final ScratchBlock multiDraws = new ScratchBlock();

    private long boundIndices;
    private int boundIndexType;
    private long indicesBoundIn;

    DrawCall(VulkanSession session, RecorderState r) {
        this.session = session;
        this.r = r;
        recorder = r.recorder;
        pipelineInputs = new PipelineInputs(session.caps, state);
        drawsAdjacency = session.caps.has(DeviceFeature.GEOMETRY_SHADER);
        emulatesLogicOp = !session.caps.has(DeviceFeature.LOGIC_OP);
        recorder.addLayer(this);
    }

    boolean accepts(GLContextState c, int mode, boolean invalidValue) {
        this.c = c;
        indexType = 0;
        indices = null;
        commands = null;
        if (invalidValue) return GlErrors.reject(GL11.GL_INVALID_VALUE);
        if (mode < 0 || mode > GL40.GL_PATCHES) return GlErrors.reject(GL11.GL_INVALID_ENUM);
        if (!resolve()) return false;
        moved |= r.tracker.moved(c);
        return isRenderable() && (drawableModes >>> mode & 1) != 0 || GlErrors.reject(GL11.GL_INVALID_OPERATION);
    }

    boolean acceptsIndices(int type, boolean invalidCount) {
        if (GLTypes.indexTypeSlot(type) < 0) return GlErrors.reject(GL11.GL_INVALID_ENUM);
        if (invalidCount) return GlErrors.reject(GL11.GL_INVALID_VALUE);
        final int buffer = IssuedState.boundBuffer(c, GL15.GL_ELEMENT_ARRAY_BUFFER);
        if (buffer == 0) return GlErrors.reject(GL11.GL_INVALID_OPERATION);
        indexType = type;
        indices = session.buffers.get(buffer);
        return true;
    }

    void indirect(BufferObject commands) {
        this.commands = commands;
    }

    private boolean resolve() {
        targets = session.framebuffers.draw(c, c.drawFramebuffer);
        executable = currentExecutable();
        return targets != null;
    }

    private @Nullable ProgramExecutable currentExecutable() {
        final VulkanProgram p = session.programs.current(c);
        final ProgramExecutable e = p == null ? null : p.executable;
        return e == null || e.pipelineStages.isCompute() ? null : e;
    }

    private boolean isRenderable() {
        updateChecks();
        return !samplersConflict && !dualSourceConflict;
    }

    private void updateChecks() {
        final ProgramExecutable e = executable;
        if (e != checkedExecutable || e != null && e.unitsGeneration != checkedUnits) {
            checkedExecutable = e;
            checkedUnits = e == null ? 0 : e.unitsGeneration;
            samplersConflict = e != null && Programs.samplersConflict(e);
            drawableModes = modes(e == null ? null : e.reflection);
        }
        if (targets != checkedTargets || (moved & BLEND) != 0) {
            checkedTargets = targets;
            dualSourceConflict = readsSecondSource(c, targets.formats.colorCount());
        }
    }

    private static boolean readsSecondSource(GLContextState c, int slots) {
        for (int slot = 1; slot < slots; slot++) {
            for (int field = IssuedState.SRC_RGB; field <= IssuedState.DST_ALPHA; field++) {
                switch (IssuedState.blendFactor(c, slot, field)) {
                    case GL33.GL_SRC1_COLOR, GL33.GL_ONE_MINUS_SRC1_COLOR, GL15.GL_SRC1_ALPHA, GL33.GL_ONE_MINUS_SRC1_ALPHA -> {
                        return true;
                    }
                    default -> {}
                }
            }
        }
        return false;
    }

    static int modes(@Nullable ProgramReflection p) {
        if (p == null || !p.geometry) return EVERY_MODE;
        return switch (p.geometryInput) {
            case GL11.GL_POINTS -> 1 << GL11.GL_POINTS;
            case GL11.GL_LINES -> 1 << GL11.GL_LINES | 1 << GL11.GL_LINE_LOOP | 1 << GL11.GL_LINE_STRIP;
            case GL32.GL_LINES_ADJACENCY -> 1 << GL32.GL_LINES_ADJACENCY | 1 << GL32.GL_LINE_STRIP_ADJACENCY;
            case GL32.GL_TRIANGLES_ADJACENCY -> 1 << GL32.GL_TRIANGLES_ADJACENCY | 1 << GL32.GL_TRIANGLE_STRIP_ADJACENCY;
            default -> 1 << GL11.GL_TRIANGLES | 1 << GL11.GL_TRIANGLE_STRIP | 1 << GL11.GL_TRIANGLE_FAN;
        };
    }

    boolean begin(int mode, int first, int count, int firstInstance, int instances) {
        if (executable == null) return false;
        final int topology = Topology.vk(mode);
        if (!drawsAdjacency && Topology.topologyClass(topology) >= Topology.CLASS_LINE_ADJACENCY) {
            Approximation.ADJACENCY.report();
            return false;
        }
        beginInputs();
        boolean ready = false;
        try {
            ready = start(topology, first, count, firstInstance, instances);
            lastDrawThrew = false;
        } catch (VulkanException e) {
            r.forgetGraphics();
            GlErrors.reportOutOfMemory(e);
        }
        return ready;
    }

    private void beginInputs() {
        if (lastDrawThrew) {
            moved = GLContextState.GEN_ALL;
            pipelineMoved = true;
        }
        lastDrawThrew = true;
    }

    void prepare(GLContextState c, int mode) {
        this.c = c;
        indexType = 0;
        if (session.framebuffers.status(GL30.GL_DRAW_FRAMEBUFFER) != GL30.GL_FRAMEBUFFER_COMPLETE || !resolve() || executable == null) return;
        moved |= r.tracker.moved(c);
        updateChecks();
        if (dualSourceConflict || (drawableModes >>> mode & 1) == 0 || emulatesLogicOp && c.colorLogicOpState.isEnabled()) return;
        beginInputs();
        updateInputs(Topology.vk(mode));
        session.pipelines.prepare(key.encode(state), state);
        pipelineMoved = true;
        lastDrawThrew = false;
    }

    private boolean start(int topology, int first, int count, int firstInstance, int instances) {
        for (int starts = 0; starts < MAX_STARTS; starts++) {
            if (starts != 0 && (!resolve() || executable == null)) return false;
            updateInputs(topology);
            final boolean logicOp = emulatesLogicOp && c.colorLogicOpState.isEnabled();
            if (logicOp && !lowerLogicOp()) continue;
            if (pipelineMoved && !resolvePipeline()) continue;
            if (pipeline == null) return false;
            if (r.vertexInputs.converts()) convert(first, count, firstInstance, instances);
            if (logicOp && !r.logicOp.copyTargets(targets, state.stages)) {
                replaced = "a target or its copy was replaced";
                continue;
            }
            final int result = bind();
            if (result != AGAIN) return result == READY;
        }
        throw new IllegalStateException("A draw started over " + MAX_STARTS + " times, the last time because " + replaced);
    }

    private int again(String because) {
        replaced = because;
        return AGAIN;
    }

    private void updateInputs(int topology) {
        final ProgramExecutable e = executable;
        pipelineMoved |= pipelineInputs.update(moved, c, e, targets, topology) | r.vertexInputs.update(moved, c, e, state);
        r.dynamicInputs.update(moved, c, state, targets, topology, indexType, values);
        moved = 0;
    }

    private boolean lowerLogicOp() {
        final ProgramStages lowered;
        try {
            lowered = executable.pipelineStages.fragmentVariant(LogicOpPass.key(c, targets, state));
        } catch (IllegalStateException gone) {
            linkedAgain(gone);
            return false;
        }
        pipelineMoved |= lowered != state.stages;
        state.stages = lowered;
        return true;
    }

    private void linkedAgain(IllegalStateException gone) {
        if (currentExecutable() == executable) throw gone;
        replaced = "its program was linked again";
        pipelineMoved = true;
    }

    private boolean resolvePipeline() {
        final int slot = key.encode(state).hashCode() & RECENT - 1;
        pipelineMoved = false;
        pipeline = recent[slot];
        if (pipeline != null && key.equals(pipeline.key())) return true;
        pipeline = null;
        if (session.draws.hasFailed(key)) return true;
        try {
            pipeline = session.pipelines.find(key);
            if (pipeline == null) {
                final boolean mayBeLeftOut = c.mayLeaveOutDraw() && !executable.writesStorage();
                pipeline = mayBeLeftOut ? session.pipelines.getOrStart(key, state) : session.pipelines.get(key, state);
            }
        } catch (VulkanException failure) {
            pipelineMoved = session.draws.retriesAfterFailure(key, c.effectiveProgram, state, failure);
            return true;
        } catch (IllegalStateException gone) {
            linkedAgain(gone);
            return false;
        }
        if (pipeline == null) pipelineMoved = true;
        else recent[slot] = pipeline;
        return true;
    }

    private void convert(int first, int count, int firstInstance, int instances) {
        int vertices = count;
        int firstVertex = first;
        if (indexType != 0) {
            vertices = IssuedState.arrayCount(c);
            firstVertex = vertices < 0 ? 0 : IssuedState.arrayFirst(c);
        }
        r.vertexInputs.convert(firstVertex, vertices, firstInstance, instances);
    }

    private int bind() {
        final RenderTargets t = targets;
        r.vertexInputs.mark(recorder);
        if (indexType != 0 && (indexVersion = marked(indices)) == null) return LEFT_OUT;
        if (commands != null && (commandVersion = marked(commands)) == null) return LEFT_OUT;

        fetch();
        final int required = r.resources.prepare(recorder, c, executable, t, r.dynamicInputs.depthStencilWrites());
        if (required == ResourceBinder.RECORDING_ENDED) return again("its resources ended the recording");
        if (!r.graphics.bind(pipeline, state.stages.layout)) {
            recent[key.hashCode() & RECENT - 1] = null;
            pipelineMoved = true;
            return again("its pipeline was evicted");
        }
        if (!r.scope.ensureOpen(t, required)) return again("an attachment was replaced");
        r.dynamicState.apply(values);
        r.vertexInputs.bind(recorder);
        if (indexType != 0) {
            bindIndices(indexVersion.handle(), indexType);
        }
        return READY;
    }

    private @Nullable BufferVersion marked(@Nullable BufferObject buffer) {
        return buffer == null ? null : buffer.read(recorder);
    }

    private void fetch() {
        for (int i = 0, n = r.vertexInputs.bindingCount(); i < n; i++) {
            final BufferVersion v = r.vertexInputs.version(i);
            if (v != null) r.resources.fetches(v, VK13.VK_PIPELINE_STAGE_2_VERTEX_ATTRIBUTE_INPUT_BIT, VK13.VK_ACCESS_2_VERTEX_ATTRIBUTE_READ_BIT);
        }
        if (indexType != 0) r.resources.fetches(indexVersion, VK13.VK_PIPELINE_STAGE_2_INDEX_INPUT_BIT, VK13.VK_ACCESS_2_INDEX_READ_BIT);
        if (commands != null) r.resources.fetches(commandVersion, VK13.VK_PIPELINE_STAGE_2_DRAW_INDIRECT_BIT, VK13.VK_ACCESS_2_INDIRECT_COMMAND_READ_BIT);
    }

    private void bindIndices(long buffer, int type) {
        final CommandRecorder recorded = recorder.commands();
        if (buffer == boundIndices && type == boundIndexType && recorded.generation() == indicesBoundIn) return;
        VK10.vkCmdBindIndexBuffer(recorded.cmd(), buffer, 0L, vkIndexType(type));
        boundIndices = buffer;
        boundIndexType = type;
        indicesBoundIn = recorded.generation();
    }

    private static int vkIndexType(int glType) {
        return switch (glType) {
            case GL11.GL_UNSIGNED_BYTE -> EXTIndexTypeUint8.VK_INDEX_TYPE_UINT8_EXT;
            case GL11.GL_UNSIGNED_SHORT -> VK10.VK_INDEX_TYPE_UINT16;
            default -> VK10.VK_INDEX_TYPE_UINT32;
        };
    }

    VkCommandBuffer cmd() {
        return recorder.commands().cmd();
    }

    int available(long firstIndex, int count) {
        return (int) Math.max(0L, Math.min(count, indexVersion.size() / GLTypes.sizeBytes(indexType) - firstIndex));
    }

    long commandBuffer() {
        return commandVersion.handle();
    }

    long multiDraws(long bytes) {
        return multiDraws.reserve(bytes);
    }

    void end(int draws) {
        recorder.worked(draws);
        r.resources.recorded(recorder);
    }

    @Override
    public void destroy() {
        multiDraws.destroy();
    }
}
