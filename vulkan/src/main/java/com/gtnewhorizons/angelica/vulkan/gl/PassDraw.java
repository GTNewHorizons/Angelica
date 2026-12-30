package com.gtnewhorizons.angelica.vulkan.gl;

import com.gtnewhorizons.angelica.vulkan.device.VulkanException;
import com.gtnewhorizons.angelica.vulkan.frame.CommandRecorder;
import com.gtnewhorizons.angelica.vulkan.gl.InternalPasses.PassProgram;
import com.gtnewhorizons.angelica.vulkan.memory.StreamingRing;
import com.gtnewhorizons.angelica.vulkan.pipeline.ClearPlan;
import com.gtnewhorizons.angelica.vulkan.pipeline.DynamicValues;
import com.gtnewhorizons.angelica.vulkan.pipeline.PipelineBinder;
import com.gtnewhorizons.angelica.vulkan.pipeline.PipelineCache.Pipeline;
import com.gtnewhorizons.angelica.vulkan.pipeline.PipelineState;
import com.gtnewhorizons.angelica.vulkan.pipeline.RenderTargets;
import com.gtnewhorizons.angelica.vulkan.pipeline.RenderTargets.Attachment;
import com.gtnewhorizons.angelica.vulkan.shader.ProgramExecutable;
import com.gtnewhorizons.angelica.vulkan.shader.ProgramLayout.Binding;
import com.gtnewhorizons.angelica.vulkan.sync.ImageUse;
import org.jetbrains.annotations.Nullable;
import org.lwjgl.vulkan.VK10;

final class PassDraw {

    private static final int VERTICES = 3;
    static final int EVERY_COMPONENT = 0xF;

    private final VulkanSession session;
    private final RecorderState r;
    private final PipelineBinder binder;
    private final PipelineState state = new PipelineState();
    private final DynamicValues values = new DynamicValues();
    private final StreamingRing.Slice constants = new StreamingRing.Slice();

    private ProgramExecutable program;
    private RenderTargets targets;
    private @Nullable Attachment source;
    private long sampler;

    PassDraw(VulkanSession session, RecorderState r) {
        this.session = session;
        this.r = r;
        binder = new PipelineBinder(session.device.handle(), session.pipelines, r.recorder.commands(), r.recorder.uses(), r.descriptors, VK10.VK_PIPELINE_BIND_POINT_GRAPHICS);
        values.cull(VK10.VK_CULL_MODE_NONE, VK10.VK_FRONT_FACE_COUNTER_CLOCKWISE);
        values.topology(VK10.VK_PRIMITIVE_TOPOLOGY_TRIANGLE_LIST);
    }

    void begin(PassProgram pass, int slots, RenderTargets targets) {
        this.targets = targets;
        source = null;
        for (int i = 0; i < PipelineState.MAX_SLOTS; i++) {
            state.writeMask[i] = (slots & 1 << i) != 0 ? EVERY_COMPONENT : 0;
        }
        values.stencilTest(false);
        values.depth(false, false, VK10.VK_COMPARE_OP_ALWAYS);
        values.viewport(0, 0, targets.width, targets.height, 0f, 1f);
        scissor(0, 0, targets.width, targets.height);
        program = pass.program(slots);
        if (program.blockBindings.isEmpty()) return;
        final StreamingRing ring = r.recorder.uniforms();
        ring.alloc(program.blockBindings.get(0).layout().size(), ring.uniformAlignment(), constants);
    }

    long constants() {
        return constants.address();
    }

    void scissor(int x, int y, int width, int height) {
        values.scissor(x, y, width, height);
    }

    void colorMask(int slot, int vkWriteMask) {
        state.writeMask[slot] = vkWriteMask;
    }

    void stencil(int value, int writeMask) {
        values.stencilTest(true);
        final int replace = VK10.VK_STENCIL_OP_REPLACE;
        for (int face = 0; face < 2; face++) {
            values.stencil(face, replace, replace, replace, VK10.VK_COMPARE_OP_ALWAYS, ClearPlan.STENCIL_BITS, writeMask, value);
        }
    }

    void writesDepth() {
        values.depth(true, true, VK10.VK_COMPARE_OP_ALWAYS);
    }

    void source(Attachment source, long sampler) {
        this.source = source;
        this.sampler = sampler;
    }

    boolean isDrawable() {
        return pipeline() != null;
    }

    private @Nullable Pipeline pipeline() {
        final RenderTargets t = targets;
        final boolean built = state.stages == program.pipelineStages && state.formats == t.formats;
        if (!built && session.passes.hasFailed(program, t.formats)) return null;
        InternalPasses.fill(state, session.caps, program, t.formats);
        try {
            return binder.graphics(state);
        } catch (VulkanException e) {
            session.passes.failed(program, t.formats, e);
            state.stages = null;
            return null;
        }
    }

    boolean draw() {
        final RenderTargets t = targets;
        final Pipeline pipeline = pipeline();
        if (pipeline == null) return true;

        final CommandRecorder commands = r.recorder.commands();
        if (source != null && !r.recorder.uses().read(source.version())) return false;
        final boolean continued = !r.queries.needsNewPass() && r.scope.accepts(t, 0) && (source == null || !commands.layout(source.image()).wouldBarrier(source.range(), ImageUse.SAMPLED));
        if (!continued) r.scope.end();
        if (source != null) {
            if (continued) commands.track(commands.layout(source.image()), source.range(), ImageUse.SAMPLED);
            else commands.require(source.image(), source.range(), ImageUse.SAMPLED);
        }
        describe();
        r.forgetGraphics();
        binder.reset();
        if (!binder.bind(pipeline, state.stages.layout)) throw new IllegalStateException("The internal passes are destroyed");
        r.recorder.worked(1);
        r.queries.suspend();
        try {
            if (!r.scope.ensureOpen(t, 0)) return false;
            r.dynamicState.apply(values);
            VK10.vkCmdDraw(commands.cmd(), VERTICES, 1, 0, 0);
        } finally {
            r.queries.resume();
        }
        if (source != null) commands.imageUsed(commands.layout(source.image()), source.range(), false, r.scope.generation());
        return true;
    }

    private void describe() {
        if (source != null) {
            final Binding b = program.resources.get(0).layout();
            binder.set0().begin();
            binder.set0().image(b.binding(), 0, b.descriptorType(), source.version().serial, source.view(), sampler, ImageUse.SAMPLED.layout());
        }
        if (!program.blockBindings.isEmpty()) {
            final Binding b = program.blockBindings.get(0).layout();
            binder.set1().begin();
            binder.set1().buffer(b.binding(), 0, b.descriptorType(), constants.serial(), constants.buffer().handle(), constants.offset(), b.size());
        }
    }
}
