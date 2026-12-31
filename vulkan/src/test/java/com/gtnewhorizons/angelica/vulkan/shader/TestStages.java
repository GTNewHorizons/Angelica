package com.gtnewhorizons.angelica.vulkan.shader;

import com.gtnewhorizons.angelica.glsm.shader.ShaderType;
import com.gtnewhorizons.angelica.glsm.testutil.Reflect;
import com.gtnewhorizons.angelica.vulkan.descriptor.DescriptorLayoutCache.PipelineLayout;
import com.gtnewhorizons.angelica.vulkan.device.TestCaps;
import org.lwjgl.vulkan.VkDevice;

import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.List;

public final class TestStages {

    private TestStages() {}

    private static ProgramStages stages(PipelineLayout layout, ShaderType lastPreRaster, int clipDistances, int outputs, long[] modules) {
        final ProgramStages.Traits traits = new ProgramStages.Traits(0L, lastPreRaster, null, false, lastPreRaster != null, clipDistances, outputs, false);
        return new ProgramStages(layout, traits, null, modules, Arrays.hashCode(modules));
    }

    private static long[] modules(ShaderType stage, long module) {
        final long[] modules = new long[ShaderType.values().length];
        modules[stage.ordinal()] = module;
        return modules;
    }

    private static ProgramStages drawing(PipelineLayout layout, int clipDistances, long vertex, long fragment) {
        final long[] modules = modules(ShaderType.VERTEX, vertex);
        modules[ShaderType.FRAGMENT.ordinal()] = fragment;
        return stages(layout, ShaderType.VERTEX, clipDistances, 1, modules);
    }

    public static ProgramExecutable withOutputs(int mask) {
        final ProgramExecutable e = new ProgramExecutable();
        e.pipelineStages = stages(null, ShaderType.VERTEX, 0, mask, new long[ShaderType.values().length]);
        return e;
    }

    public static ProgramStages linked(PipelineLayout layout, long vertex, long fragment) {
        return drawing(layout, 0, vertex, fragment);
    }

    public static ProgramStages clipping(PipelineLayout layout, long vertex, long fragment, int clipDistances, long pointSize, long clipPlanes, long both) {
        final ProgramStages stages = drawing(layout, clipDistances, vertex, fragment);
        final List<OnDemand<Long>> edited = Reflect.get(stages, "lastStageModules");
        edited.get(0).build(() -> pointSize);
        edited.get(1).build(() -> clipPlanes);
        edited.get(2).build(() -> both);
        return stages;
    }

    public static ProgramStages compute(PipelineLayout layout, long module) {
        return stages(layout, null, 0, 0, modules(ShaderType.COMPUTE, module));
    }

    public static Map<String, ProgramStages> linkedPrograms(VkDevice device, List<String> order) {
        final String vertex = "#version 430 core\nlayout(location = 0) in vec2 position;\nvoid main() { gl_Position = vec4(position, 0.0, 1.0); }\n";
        final String plain = "#version 430 core\nout vec4 color;\nvoid main() { color = vec4(0.5); }\n";
        final Map<String, String> fragments = Map.of("plain", plain, "same", plain, "tint", plain.replace("0.5", "0.25"), "packed",
            "#version 440 core\nlayout(location = 0, component = 0) out vec2 a; layout(location = 0, component = 2) out vec2 b;\nvoid main() { a = b = vec2(1.0); }\n");
        final LinkHarness harness = new LinkHarness(TestCaps.without(), device);
        final Map<String, ProgramStages> linked = new LinkedHashMap<>();
        for (String name : order) {
            final int program = harness.program(ShaderType.VERTEX, vertex, ShaderType.FRAGMENT, fragments.get(name));
            harness.linker.link(program, () -> true);
            linked.put(name, harness.objects.program(program).executable.pipelineStages);
        }
        return linked;
    }
}
