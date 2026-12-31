package com.gtnewhorizons.angelica.vulkan.shader;

import com.gtnewhorizons.angelica.glsm.shader.ShaderType;
import com.gtnewhorizons.angelica.glsm.shader.SpirvCompiler;
import com.gtnewhorizons.angelica.gpu.shader.LogicOpLowering;
import com.gtnewhorizons.angelica.spirv.prewarm.PrewarmCache;
import com.gtnewhorizons.angelica.spirv.reflect.StageReflection;
import com.gtnewhorizons.angelica.spirv.reflect.StageVariable;
import com.gtnewhorizons.angelica.spirv.transform.LastStageRewrite;
import com.gtnewhorizons.angelica.spirv.transform.ShaderTransform;
import com.gtnewhorizons.angelica.vulkan.Approximation;
import com.gtnewhorizons.angelica.vulkan.descriptor.DescriptorLayoutCache.LayoutSpec;
import com.gtnewhorizons.angelica.vulkan.descriptor.DescriptorLayoutCache.PipelineLayout;
import com.gtnewhorizons.angelica.vulkan.descriptor.DescriptorLayoutCache.SetSpec;
import com.gtnewhorizons.angelica.vulkan.device.Vk;
import com.gtnewhorizons.angelica.vulkan.device.VulkanException;
import it.unimi.dsi.fastutil.objects.Object2IntOpenHashMap;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.jetbrains.annotations.Nullable;

import java.nio.ByteBuffer;
import java.nio.IntBuffer;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.lwjgl.system.MemoryUtil.memFree;

final class StageVariants {

    private static final Logger LOG = LogManager.getLogger("Angelica/Vulkan");

    record Interface(Object2IntOpenHashMap<String> inputs, Object2IntOpenHashMap<String> outputs) {

        static Interface of(ByteBuffer linkedSpirv, StageReflection reflection) {
            final IntBuffer words = linkedSpirv.asIntBuffer();
            return new Interface(locations(words, reflection.inputs()), locations(words, reflection.outputs()));
        }

        private static Object2IntOpenHashMap<String> locations(IntBuffer words, List<StageVariable> variables) {
            final Object2IntOpenHashMap<String> locations = new Object2IntOpenHashMap<>();
            for (StageVariable v : variables) {
                if (v.binaryOffset() != StageVariable.NO_BINARY_OFFSET) locations.put(v.name(), words.get(v.binaryOffset()));
            }
            return locations;
        }

        void apply(ByteBuffer spirv, StageReflection variant, String name) {
            final IntBuffer words = spirv.asIntBuffer();
            move(words, variant.inputs(), inputs, name);
            move(words, variant.outputs(), outputs, name);
        }

        private static void move(IntBuffer words, List<StageVariable> variables, Object2IntOpenHashMap<String> locations, String name) {
            int moved = 0;
            for (StageVariable v : variables) {
                if (v.binaryOffset() == StageVariable.NO_BINARY_OFFSET) continue;
                if (!locations.containsKey(v.name())) throw new IllegalStateException(name + " has '" + v.name() + "', the stage it replaces does not");
                words.put(v.binaryOffset(), locations.getInt(v.name()));
                moved++;
            }
            if (moved != locations.size()) throw new IllegalStateException(name + " lacks inputs or outputs of the stage it replaces");
        }
    }

    record Origin(String source, Interface linked) {}

    private final VulkanLinker linker;
    private final ProgramLayout layout;
    private final int program;
    private final String label;
    private final ShaderType last;
    private final Origin lastOrigin;
    private final @Nullable Origin fragment;
    private final AtomicBoolean fragmentFailed = new AtomicBoolean();

    StageVariants(VulkanLinker linker, ProgramLayout layout, int program, String label, ShaderType last, Origin lastOrigin, @Nullable Origin fragment) {
        this.linker = linker;
        this.layout = layout;
        this.program = program;
        this.label = label;
        this.last = last;
        this.lastOrigin = lastOrigin;
        this.fragment = fragment;
    }

    long createLast(boolean pointSize, int clipDistances) {
        final String variant;
        if (clipDistances == 0) variant = "point size";
        else variant = pointSize ? "point size, clip planes" : "clip planes";
        try {
            final ByteBuffer spirv = lastSpirv(pointSize, clipDistances);
            return spirv == null ? 0L : createModule(spirv, last, variant);
        } catch (RuntimeException e) {
            if (e instanceof VulkanException v && Vk.isOutOfMemory(v.result())) throw e;
            LOG.error("{} is drawn without its {}: {}", label, variant, e.getMessage(), e);
            return 0L;
        }
    }

    ProgramStages createFragment(ProgramStages plain, long logicOpKey) {
        try {
            return buildFragment(plain, logicOpKey);
        } catch (RuntimeException e) {
            if (e instanceof VulkanException v && Vk.isOutOfMemory(v.result())) throw e;
            Approximation.LOGIC_OP.report();
            if (fragmentFailed.compareAndSet(false, true)) LOG.error("{} is drawn without its logic ops: {}", label, e.getMessage(), e);
            return plain;
        }
    }

    private ProgramStages buildFragment(ProgramStages plain, long logicOpKey) {
        final Fragment variant = fragmentSpirv(logicOpKey);
        if (variant.slots() == 0) {
            memFree(variant.spirv());
            return plain;
        }
        final long module = createModule(variant.spirv(), ShaderType.FRAGMENT, "logic op " + Long.toHexString(logicOpKey));
        PipelineLayout variantLayout = null;
        try {
            final LayoutSpec spec = plain.layout.spec();
            variantLayout = linker.layouts().acquire(new LayoutSpec(spec.set0(), spec.set1(), variant.set()));
            return new ProgramStages(plain, variantLayout, module);
        } finally {
            if (variantLayout == null) linker.modules().destroy(module);
        }
    }

    @Nullable ByteBuffer lastSpirv(boolean pointSize, int clipDistances) {
        final String source = LastStageRewrite.apply(lastOrigin.source(), last.id, pointSize, clipDistances);
        return source == null ? null : relink(source, last, lastOrigin.linked()).result().spirv();
    }

    record Fragment(ByteBuffer spirv, SetSpec set, int slots) {}

    Fragment fragmentSpirv(long logicOpKey) {
        final String preprocessed = SpirvCompiler.preprocess(fragment.source(), ShaderTransform.shaderKindFor(ShaderType.FRAGMENT.id), "logicop", linker.options().compileOptions());
        if (preprocessed == null) throw new IllegalStateException(label + "'s fragment shader cannot be preprocessed for a logic op");
        final LogicOpLowering.Lowered lowered = LogicOpLowering.lowerLinked(preprocessed, logicOpKey, program, fragment.linked().outputs());
        final PrewarmCache.Compiled<StageLayout> compiled = relink(lowered.source(), ShaderType.FRAGMENT, fragment.linked());
        try {
            return new Fragment(compiled.result().spirv(), layout.variantSet(compiled.bindingMap(), linker.caps().limits()), lowered.slots());
        } catch (LinkRejectedException e) {
            memFree(compiled.result().spirv());
            throw new UnsupportedOperationException(label + " cannot be drawn with a logic op on this device. " + e.getMessage() + ". A logic op takes one more texture per color output; use fewer textures or outputs");
        }
    }

    private PrewarmCache.Compiled<StageLayout> relink(String source, ShaderType stage, Interface linked) {
        final PrewarmCache.Compiled<StageLayout> compiled = linker.compile(source, stage, label);
        final ByteBuffer spirv = compiled.result().spirv();
        final String name = "The variant of " + label + "'s " + StageLayout.stageName(stage) + " stage";
        if (spirv == null) throw new IllegalStateException(name + " does not compile: " + compiled.result().error());
        boolean done = false;
        try {
            linked.apply(spirv, compiled.reflection(), name);
            ProgramLink.replaceGeometryCapability(linker.caps(), compiled.bindingMap(), spirv);
            layout.patch(spirv, compiled.bindingMap());
            done = true;
            return compiled;
        } finally {
            if (!done) memFree(spirv);
        }
    }

    private long createModule(ByteBuffer spirv, ShaderType stage, String variant) {
        try {
            return linker.modules().create(spirv, label + " " + StageLayout.stageName(stage) + " (" + variant + ")");
        } finally {
            memFree(spirv);
        }
    }
}
