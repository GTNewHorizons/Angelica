package com.gtnewhorizons.angelica.vulkan.gl;

import com.gtnewhorizons.angelica.glsm.GLStateManager;
import com.gtnewhorizons.angelica.glsm.shader.ShaderType;
import com.gtnewhorizons.angelica.glsm.threading.AngelicaWorkers;
import com.gtnewhorizons.angelica.spirv.object.ShaderObjects;
import com.gtnewhorizons.angelica.spirv.object.StageCompiler;
import com.gtnewhorizons.angelica.vulkan.device.DeviceFeature;
import com.gtnewhorizons.angelica.vulkan.device.Vk;
import com.gtnewhorizons.angelica.vulkan.device.VkCaps;
import com.gtnewhorizons.angelica.vulkan.device.VulkanException;
import com.gtnewhorizons.angelica.vulkan.pipeline.Formats;
import com.gtnewhorizons.angelica.vulkan.pipeline.PipelineState;
import com.gtnewhorizons.angelica.vulkan.resource.GlToVk;
import com.gtnewhorizons.angelica.vulkan.shader.ProgramExecutable;
import com.gtnewhorizons.angelica.vulkan.shader.StageLayout;
import com.gtnewhorizons.angelica.vulkan.shader.VulkanLinker;
import com.gtnewhorizons.angelica.vulkan.shader.VulkanProgram;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.embeddedt.embeddium.impl.gl.shader.ShaderConstants;
import org.embeddedt.embeddium.impl.gl.shader.ShaderParser;
import org.embeddedt.embeddium.impl.render.shader.ShaderLoader;
import org.lwjgl.opengl.GL11;
import org.lwjgl.vulkan.VK10;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReferenceArray;

final class InternalPasses {

    private static final Logger LOG = LogManager.getLogger("Angelica/Vulkan");

    private static final String VERTEX = "angelica:vulkan/pass.vsh";
    private static final int VARIANTS = 1 << PipelineState.MAX_SLOTS;
    private static final int[] SLOTS_BUILT_AHEAD = {1, 0};
    private static final int COLOR_WITHOUT_ALPHA = GlToVk.colorWriteMask(true, true, true, false);

    final class PassProgram {
        private final String fragment;
        private final String output;
        private final AtomicReferenceArray<ProgramExecutable> programs = new AtomicReferenceArray<>(VARIANTS);

        PassProgram(String fragment, String output) {
            this.fragment = fragment;
            this.output = output;
        }

        ProgramExecutable program(int slots) {
            final ProgramExecutable known = programs.get(slots);
            return known != null ? known : link(this, slots);
        }
    }

    enum Output { FLOATS, INTS, UINTS, DEPTH, STENCIL }

    enum Source {
        PLANE("blit_2d"), LINE("blit_1d"), VOLUME("blit_3d");

        private final String fragment;

        Source(String name) {
            fragment = "angelica:vulkan/" + name + ".fsh";
        }
    }

    private static final int OUTPUTS = Output.values().length;

    private record PipelineUse(ProgramExecutable program, Formats formats) {}

    private final VulkanSession session;
    private final StageCompiler<StageLayout> compiler;
    private final ShaderObjects<StageLayout, VulkanProgram> objects;
    private final VulkanLinker linker;
    private final AtomicBoolean prepared = new AtomicBoolean();
    private final Object building = new Object();
    private boolean destroyed;
    private final Map<PipelineUse, Boolean> failures = new ConcurrentHashMap<>();

    final PassProgram clearFloat = new PassProgram("angelica:vulkan/clear.fsh", "vec4");
    final PassProgram clearInt = new PassProgram("angelica:vulkan/clear.fsh", "ivec4");
    final PassProgram clearUint = new PassProgram("angelica:vulkan/clear.fsh", "uvec4");
    private final AtomicReferenceArray<PassProgram> blits = new AtomicReferenceArray<>(Source.values().length * OUTPUTS);

    InternalPasses(VulkanSession session) {
        this.session = session;
        compiler = session.programs.compiler;
        objects = new ShaderObjects<>(compiler, VulkanProgram::new);
        linker = session.programs.linker.withObjects(objects);
    }

    void prepare() {
        if (prepared.get() || !prepared.compareAndSet(false, true)) return;
        AngelicaWorkers.run(this::buildAhead);
    }

    private void buildAhead() {
        synchronized (building) {
            if (destroyed) return;
            try {
                buildClears();
                buildBlits();
            } catch (RuntimeException e) {
                LOG.error("The passes for clears and blits were not built ahead; each is built at its first use", e);
            }
        }
    }

    private void buildClears() {
        final int color = vkFormat(Fbo0Target.COLOR_FORMAT, VK10.VK_FORMAT_FEATURE_COLOR_ATTACHMENT_BIT);
        final int depthStencil = vkFormat(Fbo0Target.DEPTH_STENCIL_FORMAT, VK10.VK_FORMAT_FEATURE_DEPTH_STENCIL_ATTACHMENT_BIT);
        final Formats formats = Formats.of(new int[] {color}, depthStencil, depthStencil);
        for (int slots : SLOTS_BUILT_AHEAD) {
            build(clearFloat, slots, formats, slots == 0 ? 0 : COLOR_WITHOUT_ALPHA);
        }
    }

    private void buildBlits() {
        final int color = vkFormat(Fbo0Target.COLOR_FORMAT, VK10.VK_FORMAT_FEATURE_COLOR_ATTACHMENT_BIT);
        final int depth = vkFormat(GL11.GL_DEPTH_COMPONENT, VK10.VK_FORMAT_FEATURE_DEPTH_STENCIL_ATTACHMENT_BIT);
        build(blit(Source.PLANE, Output.FLOATS), 1, Formats.of(new int[] {color}, 0, 0), PassDraw.EVERY_COMPONENT);
        build(blit(Source.PLANE, Output.DEPTH), 0, Formats.of(new int[0], depth, 0), 0);
    }

    private void build(PassProgram pass, int slots, Formats formats, int writeMask) {
        final PipelineState state = new PipelineState();
        fill(state, session.caps, pass.program(slots), formats);
        state.writeMask[0] = writeMask;
        session.pipelines.buildAhead(state);
    }

    PassProgram blit(Source source, Output output) {
        final int i = source.ordinal() * OUTPUTS + output.ordinal();
        final PassProgram known = blits.get(i);
        if (known != null) return known;
        blits.compareAndSet(i, null, new PassProgram(source.fragment, output.name()));
        return blits.get(i);
    }

    private int vkFormat(int internalFormat, int feature) {
        return session.formats.resolve(internalFormat, feature).vkFormat();
    }

    static void fill(PipelineState state, VkCaps caps, ProgramExecutable program, Formats formats) {
        state.stages = program.pipelineStages;
        state.formats = formats;
        state.provokingLast = caps.has(DeviceFeature.PROVOKING_VERTEX_LAST);
        state.negativeOneToOne = caps.has(DeviceFeature.DEPTH_CLIP_CONTROL);
    }

    boolean hasFailed(ProgramExecutable program, Formats formats) {
        return !failures.isEmpty() && failures.getOrDefault(new PipelineUse(program, formats), false);
    }

    void failed(ProgramExecutable program, Formats formats, VulkanException e) {
        final boolean outOfMemory = Vk.isOutOfMemory(e.result());
        if (outOfMemory) GLStateManager.recordError(GL11.GL_OUT_OF_MEMORY);
        final Boolean before = failures.put(new PipelineUse(program, formats), !outOfMemory);
        if (before == null || !before && !outOfMemory) LOG.error("A full-screen pass has no pipeline and is skipped", e);
    }

    private synchronized ProgramExecutable link(PassProgram pass, int slots) {
        final ProgramExecutable known = pass.programs.get(slots);
        if (known != null) return known;
        if (destroyed) throw new IllegalStateException("The internal passes are destroyed");
        final ShaderConstants fragment = ShaderConstants.builder().add("SLOTS", Integer.toString(slots)).add("OUTPUT", pass.output).build();

        final int program = objects.createProgram();
        final VulkanProgram p = objects.program(program);
        p.label = pass.fragment + " " + pass.output + " slots " + Integer.toBinaryString(slots);
        attach(program, ShaderType.VERTEX, VERTEX, ShaderConstants.EMPTY);
        attach(program, ShaderType.FRAGMENT, pass.fragment, fragment);
        linker.link(program, () -> false);
        if (!p.linked) throw new IllegalStateException(p.label + ": " + p.infoLog);
        pass.programs.set(slots, p.executable);
        return p.executable;
    }

    private void attach(int program, ShaderType stage, String asset, ShaderConstants constants) {
        final int shader = objects.createShader(stage.id);
        compiler.source(objects.shader(shader), ShaderParser.parseShader(ShaderLoader.getShaderSource(asset), ShaderLoader::getShaderSource, constants));
        compiler.compile(objects.shader(shader));
        objects.attach(program, shader);
        objects.deleteShader(shader);
    }

    void destroy() {
        synchronized (building) {
            synchronized (this) {
                destroyed = true;
                if (!session.recorders.othersRecord()) objects.releaseAll(linker::release);
            }
        }
    }
}
