package com.gtnewhorizons.angelica.vulkan.shader;

import com.gtnewhorizons.angelica.glsm.shader.ShaderType;
import com.gtnewhorizons.angelica.spirv.link.StageProgram;
import com.gtnewhorizons.angelica.spirv.object.ShaderObjects;
import com.gtnewhorizons.angelica.spirv.prewarm.PrewarmCache;
import com.gtnewhorizons.angelica.spirv.prewarm.StageStore;
import com.gtnewhorizons.angelica.spirv.transform.TransformOptions;
import com.gtnewhorizons.angelica.vulkan.descriptor.DescriptorLayoutCache;
import com.gtnewhorizons.angelica.vulkan.descriptor.DescriptorLayoutCache.PipelineLayout;
import com.gtnewhorizons.angelica.vulkan.device.VkCaps;
import com.gtnewhorizons.angelica.vulkan.shader.ProgramLink.Input;
import com.gtnewhorizons.angelica.vulkan.shader.ProgramLink.Linked;
import com.gtnewhorizons.angelica.vulkan.shader.StageLayout.ImageType;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.experimental.Accessors;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.jetbrains.annotations.Nullable;

import java.util.List;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.Predicate;

import static org.lwjgl.system.MemoryUtil.memFree;

@Accessors(fluent = true)
public final class VulkanLinker {

    private static final Logger LOG = LogManager.getLogger("Angelica/Vulkan");

    private final ShaderObjects<StageLayout, VulkanProgram> objects;
    private final PrewarmCache<StageLayout> compiler;
    private final StageStore<StageLayout> store;
    @Getter(AccessLevel.PACKAGE) private final VkCaps caps;
    private final Predicate<ImageType> sampled;
    @Getter(AccessLevel.PACKAGE) private final DescriptorLayoutCache layouts;
    @Getter(AccessLevel.PACKAGE) private final ShaderModules modules;
    private final DescriptorLayoutCache.Retirer retirer;
    private final Consumer<ProgramStages> beforeRelease;
    private final TransformOptions withoutClipZ;

    public VulkanLinker(ShaderObjects<StageLayout, VulkanProgram> objects, PrewarmCache<StageLayout> compiler, StageStore<StageLayout> store, VkCaps caps, Predicate<ImageType> sampled, DescriptorLayoutCache layouts, ShaderModules modules, DescriptorLayoutCache.Retirer retirer, Consumer<ProgramStages> beforeRelease) {
        this.objects = objects;
        this.compiler = compiler;
        this.store = store;
        this.caps = caps;
        this.sampled = sampled;
        this.layouts = layouts;
        this.modules = modules;
        this.retirer = retirer;
        this.beforeRelease = beforeRelease;
        this.withoutClipZ = VulkanBindingPolicy.transformOptions(caps, false);
    }

    public VulkanLinker withObjects(ShaderObjects<StageLayout, VulkanProgram> objects) {
        return new VulkanLinker(objects, compiler, store, caps, sampled, layouts, modules, retirer, beforeRelease);
    }

    public void link(int id, BooleanSupplier current) {
        final VulkanProgram program = objects.program(id);
        if (program == null) return;
        synchronized (program.linkLock) {
            if (program.released) return;
            program.linked = false;
            final ProgramExecutable next = new ProgramExecutable();
            try {
                final String label = program.label.isEmpty() ? "program " + id : program.label;
                createObjects(next, linkStages(id, program, next, label), label);
                final ProgramExecutable old = program.executable;
                program.executable = next;
                program.linked = true;
                program.infoLog = "";
                release(old);
            } catch (LinkRejectedException e) {
                program.failLink(e.getMessage());
                LOG.error("Program {} failed to link: {}", id, e.getMessage());
            } catch (RuntimeException e) {
                if (!program.linked) program.failLink("Internal error: " + e);
                throw e;
            } finally {
                freeSpirv(next);
                if (!program.linked && !current.getAsBoolean()) releaseExecutable(program);
            }
        }
    }

    Linked linkStages(int id, VulkanProgram program, ProgramExecutable into, String label) {
        return new ProgramLink(this, caps, withoutClipZ, program, into, attachedInputs(program), id, label).run();
    }

    public void release(VulkanProgram program) {
        synchronized (program.linkLock) {
            program.released = true;
            program.linked = false;
            releaseExecutable(program);
        }
    }

    public void noLongerCurrent(VulkanProgram program) {
        synchronized (program.linkLock) {
            if (!program.linked) releaseExecutable(program);
        }
    }

    private void releaseExecutable(VulkanProgram program) {
        final ProgramExecutable old = program.executable;
        program.executable = null;
        release(old);
    }

    private void release(@Nullable ProgramExecutable old) {
        if (old == null) return;
        final ProgramStages stages = old.pipelineStages;
        final List<ProgramStages> variants = stages.endVariants();
        try {
            beforeRelease.accept(stages);
            for (ProgramStages variant : variants) {
                beforeRelease.accept(variant);
            }
        } finally {
            old.uniforms.free();
            for (ProgramStages variant : variants) {
                variant.close(modules::destroy);
                releaseLayout(variant.layout);
            }
            stages.close(modules::destroy);
            releaseLayout(stages.layout);
        }
    }

    private Input[] attachedInputs(VulkanProgram program) {
        final Input[] inputs = objects.copyStagesOrFailLink(program, Input[]::new, Input::of);
        if (inputs == null) throw new LinkRejectedException(program.infoLog);
        return inputs;
    }

    PrewarmCache.Compiled<StageLayout> compile(String source, ShaderType stage, String name) {
        return compiler.compileAndReflect(source, stage.id, name, store.positionChain(stage.id), true);
    }

    TransformOptions options() {
        return compiler.options();
    }

    boolean samples(ImageType type) {
        return sampled.test(type);
    }

    void releaseLayout(PipelineLayout layout) {
        layouts.release(layout, retirer);
    }

    private void createObjects(ProgramExecutable executable, Linked linked, String label) {
        final long[] handles = new long[executable.stages.length];
        PipelineLayout layout = null;
        ProgramUniforms uniforms = null;
        boolean done = false;
        try {
            layout = layouts.acquire(linked.layout().spec());
            for (StageProgram stage : executable.stages) {
                if (stage.spirv != null) handles[stage.type.ordinal()] = modules.create(stage.spirv, label + " " + StageLayout.stageName(stage.type));
            }
            uniforms = ProgramUniforms.allocate(executable);
            executable.pipelineStages = new ProgramStages(layout, linked.traits(), linked.variants(), handles, ProgramStages.contentHash(executable.stages, layout.spec(), linked.traits()));
            executable.uniforms = uniforms;
            done = true;
        } finally {
            if (!done) {
                if (uniforms != null) uniforms.free();
                for (long handle : handles) {
                    modules.destroy(handle);
                }
                if (layout != null) releaseLayout(layout);
            }
        }
    }

    static void freeSpirv(ProgramExecutable executable) {
        for (StageProgram stage : executable.stages) {
            memFree(stage.spirv);
            stage.spirv = null;
        }
    }
}
