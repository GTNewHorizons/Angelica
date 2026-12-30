package com.gtnewhorizons.angelica.vulkan.shader;

import com.gtnewhorizons.angelica.glsm.shader.ShaderType;
import com.gtnewhorizons.angelica.spirv.object.ShaderObjects;
import com.gtnewhorizons.angelica.spirv.object.StageCompiler;
import com.gtnewhorizons.angelica.spirv.prewarm.PrewarmCache;
import com.gtnewhorizons.angelica.spirv.reflect.SpirvReflector;
import com.gtnewhorizons.angelica.spirv.reflect.StageReflection;
import com.gtnewhorizons.angelica.spirv.reflect.StageVariable;
import com.gtnewhorizons.angelica.spirv.transform.TransformOptions;
import com.gtnewhorizons.angelica.vulkan.descriptor.DescriptorLayoutCache;
import com.gtnewhorizons.angelica.vulkan.device.VkCaps;
import com.gtnewhorizons.angelica.vulkan.shader.ProgramLink.Linked;
import com.gtnewhorizons.angelica.vulkan.shader.StageLayout.ImageType;
import org.lwjgl.vulkan.VkDevice;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Predicate;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

final class LinkHarness implements AutoCloseable {

    final StageCompiler<StageLayout> compiler;
    final ShaderObjects<StageLayout, VulkanProgram> objects;
    final VulkanLinker linker;
    final List<ProgramStages> released = new ArrayList<>();
    ProgramExecutable executable;
    Predicate<ImageType> sampled = _ -> true;

    LinkHarness(VkCaps caps) {
        this(caps, null);
    }

    LinkHarness(VkCaps caps, VkDevice device) {
        final TransformOptions options = VulkanBindingPolicy.transformOptions(caps);
        final VulkanStageStore store = new VulkanStageStore(options);
        final PrewarmCache<StageLayout> prewarm = new PrewarmCache<>(new VulkanBindingPolicy(), options, VulkanBindingPolicy.DEFAULT_BLOCK_BINDING, store);
        compiler = new StageCompiler<>(prewarm, store);
        objects = new ShaderObjects<>(compiler, VulkanProgram::new);
        final DescriptorLayoutCache layouts = new DescriptorLayoutCache(device);
        linker = new VulkanLinker(objects, prewarm, store, caps, type -> sampled.test(type), layouts, new ShaderModules(device), (_, destroyable) -> destroyable.destroy(), released::add);
    }

    int shader(ShaderType type, String source) {
        final int id = objects.createShader(type.id);
        compiler.source(objects.shader(id), source);
        compiler.compile(objects.shader(id));
        return id;
    }

    int program(Object... typesAndSources) {
        final int program = objects.createProgram();
        for (int i = 0; i < typesAndSources.length; i += 2) {
            final int shader = shader((ShaderType) typesAndSources[i], (String) typesAndSources[i + 1]);
            assertTrue(objects.shader(shader).compiled, objects.shader(shader).infoLog);
            objects.attach(program, shader);
        }
        return program;
    }

    String rejection(int program) {
        linker.link(program, () -> false);
        final VulkanProgram p = objects.program(program);
        assertFalse(p.linked);
        assertNull(p.executable);
        return p.infoLog;
    }

    Linked link(int program) {
        freeExecutable();
        executable = new ProgramExecutable();
        return linker.linkStages(program, objects.program(program), executable, "test");
    }

    StageReflection reflect(ShaderType stage) {
        return SpirvReflector.reflectStage(executable.stages[stage.ordinal()].spirv, stage, VulkanBindingPolicy.DEFAULT_BLOCK_BINDING);
    }

    static Map<String, Integer> locations(List<StageVariable> variables) {
        return variables.stream().collect(Collectors.toMap(StageVariable::name, StageVariable::location));
    }

    private void freeExecutable() {
        if (executable != null) VulkanLinker.freeSpirv(executable);
    }

    @Override
    public void close() {
        freeExecutable();
        objects.releaseAll(_ -> {});
    }
}
