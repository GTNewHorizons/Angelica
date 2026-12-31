package com.gtnewhorizons.angelica.vulkan.gl;

import com.gtnewhorizons.angelica.glsm.GLContextState;
import com.gtnewhorizons.angelica.glsm.shader.ShaderType;
import com.gtnewhorizons.angelica.spirv.link.LinkedProgram;
import com.gtnewhorizons.angelica.spirv.object.ShaderObject;
import com.gtnewhorizons.angelica.spirv.object.ShaderObjects;
import com.gtnewhorizons.angelica.spirv.object.StageCompiler;
import com.gtnewhorizons.angelica.spirv.prewarm.PrewarmCache;
import com.gtnewhorizons.angelica.spirv.transform.TransformOptions;
import com.gtnewhorizons.angelica.spirv.util.GlReturns;
import com.gtnewhorizons.angelica.vulkan.descriptor.DescriptorLayoutCache;
import com.gtnewhorizons.angelica.vulkan.device.VkCaps;
import com.gtnewhorizons.angelica.vulkan.pipeline.Formats;
import com.gtnewhorizons.angelica.vulkan.pipeline.PipelineCache;
import com.gtnewhorizons.angelica.vulkan.pipeline.PipelineState;
import com.gtnewhorizons.angelica.vulkan.shader.ProgramExecutable;
import com.gtnewhorizons.angelica.vulkan.shader.ProgramReflection;
import com.gtnewhorizons.angelica.vulkan.shader.ProgramStages;
import com.gtnewhorizons.angelica.vulkan.shader.ProgramStages.RasterPrimitive;
import com.gtnewhorizons.angelica.vulkan.shader.ShaderModules;
import com.gtnewhorizons.angelica.vulkan.shader.StageLayout;
import com.gtnewhorizons.angelica.vulkan.shader.StageLayout.ImageType;
import com.gtnewhorizons.angelica.vulkan.shader.VulkanBindingPolicy;
import com.gtnewhorizons.angelica.vulkan.shader.VulkanLinker;
import com.gtnewhorizons.angelica.vulkan.shader.VulkanProgram;
import com.gtnewhorizons.angelica.vulkan.shader.VulkanStageStore;
import it.unimi.dsi.fastutil.ints.IntArrayList;
import it.unimi.dsi.fastutil.ints.IntIterator;
import it.unimi.dsi.fastutil.ints.IntOpenHashSet;
import it.unimi.dsi.fastutil.objects.Reference2IntOpenHashMap;
import org.jetbrains.annotations.Nullable;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL30;
import org.lwjgl.opengl.GL31;
import org.lwjgl.opengl.GL40;
import org.lwjgl.opengl.GL41;
import org.lwjgl.opengl.GL42;
import org.lwjgl.opengl.GL43;
import org.lwjgl.opengl.GL46;
import org.lwjgl.vulkan.VK10;
import org.taumc.glsl.grammar.GLSLParser;

import java.nio.ByteBuffer;
import java.nio.IntBuffer;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Predicate;

final class Programs {

    private static final long NO_ANSWER = Long.MIN_VALUE;
    private static final int COMPLETION_STATUS_ARB = 0x91B1;
    private static final int GEOMETRY_INPUT_TYPE = 0x8917;
    private static final String SAMPLER_CONFLICT = "active samplers with a different type refer to the same texture image unit";

    private final VkCaps caps;
    private final PipelineCache pipelines;
    private final int samplerUnits;
    private final int imageUnits;
    private final int uniformBufferBindings;
    private final int drawBuffers;
    private final PrewarmCache<StageLayout> prewarm;
    final StageCompiler<StageLayout> compiler;
    private final ShaderObjects<StageLayout, VulkanProgram> objects;
    final VulkanLinker linker;

    private final Reference2IntOpenHashMap<GLContextState> currents = new Reference2IntOpenHashMap<>();
    private final Reference2IntOpenHashMap<GLContextState> parked = new Reference2IntOpenHashMap<>();
    private final IntArrayList retired = new IntArrayList();
    private volatile boolean hasRetired;
    private final IntOpenHashSet linked = new IntOpenHashSet();

    Programs(VulkanSession session) {
        this(session.caps, session.fallbacks::has, session.layouts, new ShaderModules(session.device.handle()), session.recorders::retire, session.pipelines, session.limits);
    }

    Programs(VkCaps caps, Predicate<ImageType> sampled, DescriptorLayoutCache layouts, ShaderModules modules, DescriptorLayoutCache.Retirer retirer, PipelineCache pipelines, GlLimits limits) {
        this.caps = caps;
        this.pipelines = pipelines;
        this.samplerUnits = (int) limits.get(GL20.GL_MAX_COMBINED_TEXTURE_IMAGE_UNITS, 0);
        this.imageUnits = (int) limits.get(GL42.GL_MAX_IMAGE_UNITS, 0);
        this.uniformBufferBindings = (int) limits.get(GL31.GL_MAX_UNIFORM_BUFFER_BINDINGS, 0);
        this.drawBuffers = (int) limits.get(GL20.GL_MAX_DRAW_BUFFERS, 0);
        final TransformOptions options = VulkanBindingPolicy.transformOptions(caps);
        final VulkanStageStore store = new VulkanStageStore(options);
        this.prewarm = new PrewarmCache<>(new VulkanBindingPolicy(), options, VulkanBindingPolicy.DEFAULT_BLOCK_BINDING, store);
        this.compiler = new StageCompiler<>(prewarm, store);
        this.objects = new ShaderObjects<>(compiler, VulkanProgram::new);
        this.linker = new VulkanLinker(objects, prewarm, store, caps, sampled, layouts, modules, retirer, pipelines::evict);
    }

    @Nullable VulkanProgram get(int name) {
        return objects.program(name);
    }

    @Nullable VulkanProgram current(GLContextState c) {
        return objects.program(c.effectiveProgram);
    }

    void contextRetired(GLContextState c) {
        synchronized (currents) {
            final int program = currents.removeInt(c);
            if (program == 0) return;
            parked.put(c, program);
            retired.add(program);
            hasRetired = true;
        }
    }

    @Nullable VulkanProgram contextEntered(GLContextState c) {
        synchronized (currents) {
            if (parked.containsKey(c)) {
                final int program = parked.removeInt(c);
                if (objects.program(program) != null) currents.put(c, program);
            }
            return objects.program(currents.getInt(c));
        }
    }

    void destroy() {
        synchronized (currents) {
            currents.clear();
            parked.clear();
            retired.clear();
        }
        objects.releaseAll(linker::release);
    }

    int createShader(int type) {
        for (ShaderType stage : ShaderType.values()) {
            if (stage.id == type) return objects.createShader(type);
        }
        GlErrors.record(GL11.GL_INVALID_ENUM);
        return 0;
    }

    void deleteShader(int id) {
        if (id != 0 && shader(id) != null) objects.deleteShader(id);
    }

    boolean isShader(int id) {
        return objects.shader(id) != null;
    }

    void shaderSource(int id, CharSequence source) {
        final ShaderObject<StageLayout> shader = shader(id);
        if (shader != null) compiler.source(shader, source);
    }

    void compileShader(int id) {
        final ShaderObject<StageLayout> shader = shader(id);
        if (shader != null) compiler.compile(shader);
    }

    int getShaderi(int id, int pname) {
        final ShaderObject<StageLayout> shader = shader(id);
        if (shader == null) return 0;
        return switch (pname) {
            case GL20.GL_SHADER_TYPE -> shader.type;
            case GL20.GL_DELETE_STATUS -> bool(shader.isDeletePending());
            case GL20.GL_COMPILE_STATUS -> bool(shader.compiled);
            case GL20.GL_INFO_LOG_LENGTH -> GlReturns.stringLength(shader.infoLog);
            case GL20.GL_SHADER_SOURCE_LENGTH -> GlReturns.stringLength(shader.rawSource);
            case COMPLETION_STATUS_ARB -> GL11.GL_TRUE;
            case GL46.GL_SPIR_V_BINARY -> GL11.GL_FALSE;
            default -> {
                GlErrors.record(GL11.GL_INVALID_ENUM);
                yield 0;
            }
        };
    }

    String getShaderInfoLog(int id, int maxLength) {
        final ShaderObject<StageLayout> shader = shader(id);
        return shader == null ? "" : truncated(shader.infoLog, maxLength);
    }

    void getShaderInfoLog(int id, @Nullable IntBuffer length, ByteBuffer out) {
        final ShaderObject<StageLayout> shader = shader(id);
        if (shader != null) write(shader.infoLog, length, out);
    }

    String getShaderSource(int id, int maxLength) {
        final ShaderObject<StageLayout> shader = shader(id);
        return shader == null ? "" : truncated(shader.rawSource, maxLength);
    }

    void getShaderSource(int id, @Nullable IntBuffer length, ByteBuffer out) {
        final ShaderObject<StageLayout> shader = shader(id);
        if (shader != null) write(shader.rawSource, length, out);
    }

    int createProgram() {
        releaseRetired();
        return objects.createProgram();
    }

    void deleteProgram(int id) {
        releaseRetired();
        if (id == 0 || program(id) == null) return;
        final VulkanProgram removed;
        synchronized (currents) {
            removed = objects.deleteProgram(id, currents.containsValue(id));
        }
        if (removed != null) linker.release(removed);
    }

    boolean isProgram(int id) {
        return objects.program(id) != null;
    }

    void attachShader(int program, int shader) {
        final VulkanProgram p = program(program);
        if (p == null || shader(shader) == null) return;
        synchronized (objects) {
            if (p.attachedShaders.contains(shader)) GlErrors.record(GL11.GL_INVALID_OPERATION);
            else objects.attach(program, shader);
        }
    }

    void detachShader(int program, int shader) {
        final VulkanProgram p = program(program);
        if (p == null) return;
        synchronized (objects) {
            if (p.attachedShaders.contains(shader)) objects.detach(program, shader);
            else GlErrors.record(isShader(shader) || isProgram(shader) ? GL11.GL_INVALID_OPERATION : GL11.GL_INVALID_VALUE);
        }
    }

    void getAttachedShaders(int program, @Nullable IntBuffer count, IntBuffer out) {
        if (program(program) == null) return;
        final int written = objects.copyAttached(program, out);
        if (count != null) count.put(count.position(), written);
    }

    void linkProgram(int id) {
        releaseRetired();
        final VulkanProgram program = program(id);
        if (program == null) return;
        linker.link(id, () -> isCurrent(id));
        if (!program.linked) return;
        synchronized (linked) {
            linked.add(id);
        }
        final ProgramExecutable own = program.executable;
        prebuild(own);
        pipelines.linked(own.pipelineStages);
    }

    void packReloaded(String pack) {
        final List<ProgramStages> stages = new ArrayList<>();
        synchronized (linked) {
            for (final IntIterator ids = linked.iterator(); ids.hasNext(); ) {
                final VulkanProgram program = objects.program(ids.nextInt());
                if (program == null || !program.linked) ids.remove();
                else stages.add(program.executable.pipelineStages);
            }
        }
        pipelines.packReloaded(pack, stages);
    }

    private void prebuild(ProgramExecutable executable) {
        final ProgramStages stages = executable.pipelineStages;
        if (stages.module(ShaderType.COMPUTE) != 0L) {
            pipelines.prebuildCompute(stages);
        } else if (stages.module(ShaderType.VERTEX) != 0L) {
            pipelines.prebuild(initialState(executable));
        }
    }

    private PipelineState initialState(ProgramExecutable executable) {
        final ProgramStages stages = executable.pipelineStages;
        final PipelineState state = new PipelineState();
        InternalPasses.fill(state, caps, executable, Formats.of(new int[0], VK10.VK_FORMAT_UNDEFINED, VK10.VK_FORMAT_UNDEFINED));
        state.disabledClipPlanes = stages.traits.lastPreRaster() == ShaderType.VERTEX && executable.feedsClipPlanes ? 0 : stages.clipDistanceMask();
        if (stages.traits.rasterPrimitive() == RasterPrimitive.POINTS) state.pointSize = stages.pointSize(false, 1f);
        return state;
    }

    void useProgram(@Nullable RecorderState r, GLContextState c, int id) {
        releaseRetired();
        final VulkanProgram next = id == 0 ? null : program(id);
        if (id != 0 && next == null) return;
        VulkanProgram removed = null;
        VulkanProgram left = null;
        synchronized (currents) {
            final int previous = currents.getInt(c);
            if (previous != id && next != null && !next.linked) {
                GlErrors.record(GL11.GL_INVALID_OPERATION);
                return;
            }
            if (r != null) r.currentProgram = next;
            if (previous == id) return;
            currents.put(c, id);
            if (previous != 0 && !currents.containsValue(previous)) {
                removed = objects.programNoLongerCurrent(previous);
                if (removed == null) left = objects.program(previous);
            }
        }
        releaseUnused(removed, left);
    }

    private void releaseRetired() {
        while (hasRetired) {
            VulkanProgram removed = null;
            VulkanProgram left = null;
            synchronized (currents) {
                if (retired.isEmpty()) {
                    hasRetired = false;
                    return;
                }
                final int id = retired.popInt();
                if (currents.containsValue(id)) continue;
                removed = objects.programNoLongerCurrent(id);
                if (removed == null) left = objects.program(id);
            }
            releaseUnused(removed, left);
        }
    }

    private void releaseUnused(@Nullable VulkanProgram removed, @Nullable VulkanProgram left) {
        if (removed != null) linker.release(removed);
        else if (left != null && !left.linked) linker.noLongerCurrent(left);
    }

    private boolean isCurrent(int id) {
        synchronized (currents) {
            return currents.containsValue(id);
        }
    }

    private static @Nullable ProgramReflection reflection(VulkanProgram program) {
        return program.linked ? program.executable.reflection : null;
    }

    void validateProgram(int id) {
        final VulkanProgram program = program(id);
        if (program == null) return;
        final boolean valid = program.linked && !samplersConflict(program.executable);
        if (program.linked) program.executable.validated = valid;
        if (!valid) program.infoLog = program.linked ? SAMPLER_CONFLICT : "";
    }

    static boolean samplersConflict(ProgramExecutable executable) {
        final List<ProgramExecutable.OpaqueBinding> resources = executable.resources;
        for (int i = 0; i < resources.size(); i++) {
            final ProgramExecutable.OpaqueBinding a = resources.get(i);
            if (!a.layout().kind().isTexture() || !a.layout().active()) continue;
            for (int j = i + 1; j < resources.size(); j++) {
                final ProgramExecutable.OpaqueBinding b = resources.get(j);
                if (!b.layout().kind().isTexture() || !b.layout().active() || a.glTarget() == b.glTarget()) continue;
                for (int unit : a.units()) {
                    for (int other : b.units()) {
                        if (unit == other) return true;
                    }
                }
            }
        }
        return false;
    }

    int getProgrami(int id, int pname) {
        final VulkanProgram program = program(id);
        if (program == null) return 0;
        final long value = value(program, id, pname);
        return value == NO_ANSWER ? 0 : (int) value;
    }

    void getProgramiv(int id, int pname, IntBuffer params) {
        final VulkanProgram program = program(id);
        if (program == null) return;
        final long value = value(program, id, pname);
        if (value == NO_ANSWER) return;
        params.put(params.position(), (int) value);
        if (pname == GL43.GL_COMPUTE_WORK_GROUP_SIZE) {
            for (int i = 1; i < 3; i++) {
                params.put(params.position() + i, program.executable.localSize[i]);
            }
        }
    }

    private long value(VulkanProgram program, int id, int pname) {
        final ProgramReflection r = reflection(program);
        final ProgramExecutable executable = program.linked ? program.executable : null;
        return switch (pname) {
            case GL20.GL_DELETE_STATUS -> bool(program.deletePending);
            case COMPLETION_STATUS_ARB -> GL11.GL_TRUE;
            case GL20.GL_LINK_STATUS -> bool(program.linked);
            case GL20.GL_VALIDATE_STATUS -> bool(executable != null && executable.validated);
            case GL20.GL_INFO_LOG_LENGTH -> GlReturns.stringLength(program.infoLog);
            case GL20.GL_ATTACHED_SHADERS -> objects.attachedCount(id);
            case GL20.GL_ACTIVE_ATTRIBUTES -> r == null ? 0 : r.attributes.size();
            case GL20.GL_ACTIVE_ATTRIBUTE_MAX_LENGTH -> r == null ? 0 : longest(r.attributes);
            case GL20.GL_ACTIVE_UNIFORMS -> r == null ? 0 : r.uniforms.size();
            case GL20.GL_ACTIVE_UNIFORM_MAX_LENGTH -> r == null ? 0 : longest(r.uniforms);
            case GL31.GL_ACTIVE_UNIFORM_BLOCKS -> executable == null ? 0 : executable.uniformBlocks.size();
            case GL31.GL_ACTIVE_UNIFORM_BLOCK_MAX_NAME_LENGTH -> executable == null ? 0 : longestBlock(executable);
            case GL42.GL_ACTIVE_ATOMIC_COUNTER_BUFFERS -> executable == null ? 0 : atomicCounterBuffers(executable);
            case GL30.GL_TRANSFORM_FEEDBACK_VARYINGS, GL30.GL_TRANSFORM_FEEDBACK_VARYING_MAX_LENGTH -> 0;
            case GL30.GL_TRANSFORM_FEEDBACK_BUFFER_MODE -> GL30.GL_INTERLEAVED_ATTRIBS;
            case GL41.GL_PROGRAM_BINARY_RETRIEVABLE_HINT, GL41.GL_PROGRAM_BINARY_LENGTH, GL41.GL_PROGRAM_SEPARABLE -> 0;
            case GL43.GL_COMPUTE_WORK_GROUP_SIZE -> executable != null && executable.pipelineStages.isCompute() ? executable.localSize[0] : missingStageError();
            case GEOMETRY_INPUT_TYPE -> r != null && r.geometry ? r.geometryInput : missingStageError();
            case GL40.GL_TESS_CONTROL_OUTPUT_VERTICES, GL40.GL_TESS_GEN_MODE, GL40.GL_TESS_GEN_SPACING, GL40.GL_TESS_GEN_VERTEX_ORDER, GL40.GL_TESS_GEN_POINT_MODE -> missingStageError();
            default -> {
                GlErrors.record(GL11.GL_INVALID_ENUM);
                yield NO_ANSWER;
            }
        };
    }

    private long missingStageError() {
        GlErrors.record(GL11.GL_INVALID_OPERATION);
        return NO_ANSWER;
    }

    String getProgramInfoLog(int id, int maxLength) {
        final VulkanProgram program = program(id);
        return program == null ? "" : truncated(program.infoLog, maxLength);
    }

    void getProgramInfoLog(int id, @Nullable IntBuffer length, ByteBuffer out) {
        final VulkanProgram program = program(id);
        if (program != null) write(program.infoLog, length, out);
    }

    String getActiveUniform(int id, int index, int maxLength, IntBuffer sizeType) {
        return describe(activeUniform(id, index), maxLength, sizeType);
    }

    void getActiveUniform(int id, int index, @Nullable IntBuffer length, IntBuffer size, IntBuffer type, ByteBuffer name) {
        describe(activeUniform(id, index), length, size, type, name);
    }

    String getActiveAttrib(int id, int index, int maxLength, IntBuffer sizeType) {
        return describe(activeAttrib(id, index), maxLength, sizeType);
    }

    void getActiveAttrib(int id, int index, @Nullable IntBuffer length, IntBuffer size, IntBuffer type, ByteBuffer name) {
        describe(activeAttrib(id, index), length, size, type, name);
    }

    private ProgramReflection.@Nullable Variable activeUniform(int id, int index) {
        final VulkanProgram program = program(id);
        if (program == null) return null;
        final ProgramReflection r = reflection(program);
        if (r == null || index < 0 || index >= r.uniforms.size()) {
            GlErrors.record(GL11.GL_INVALID_VALUE);
            return null;
        }
        return r.uniforms.get(index);
    }

    private ProgramReflection.@Nullable Variable activeAttrib(int id, int index) {
        final VulkanProgram program = program(id);
        if (program == null) return null;
        final ProgramReflection r = reflection(program);
        if (r == null || index < 0 || index >= r.attributes.size()) {
            GlErrors.record(GL11.GL_INVALID_VALUE);
            return null;
        }
        return r.attributes.get(index);
    }

    private static String describe(ProgramReflection.@Nullable Variable v, int maxLength, IntBuffer sizeType) {
        if (v == null) return "";
        sizeType.put(sizeType.position(), v.size());
        sizeType.put(sizeType.position() + 1, v.type());
        return truncated(v.glName(), maxLength);
    }

    private static void describe(ProgramReflection.@Nullable Variable v, @Nullable IntBuffer length, IntBuffer size, IntBuffer type, ByteBuffer name) {
        if (v == null) return;
        size.put(size.position(), v.size());
        type.put(type.position(), v.type());
        write(v.glName(), length, name);
    }

    void bindAttribLocation(int id, int index, CharSequence name) {
        final VulkanProgram program = program(id);
        if (program == null) return;
        final String text = name.toString();
        if (text.startsWith("gl_")) GlErrors.record(GL11.GL_INVALID_OPERATION);
        else if (index < 0 || index >= ProgramExecutable.MAX_VERTEX_ATTRIBS) GlErrors.record(GL11.GL_INVALID_VALUE);
        else program.attribLocationBindings.put(text, index);
    }

    void bindFragDataLocation(int id, int colorNumber, CharSequence name) {
        final VulkanProgram program = program(id);
        if (program == null) return;
        final String text = name.toString();
        if (text.startsWith("gl_")) GlErrors.record(GL11.GL_INVALID_OPERATION);
        else if (colorNumber < 0 || colorNumber >= drawBuffers) GlErrors.record(GL11.GL_INVALID_VALUE);
        else program.fragDataBindings.put(text, colorNumber);
    }

    int getAttribLocation(int id, CharSequence name) {
        final VulkanProgram program = linkedOrError(id);
        if (program == null) return -1;
        final ProgramReflection r = reflection(program);
        return r == null ? -1 : r.attributeLocation(name.toString());
    }

    int getUniformLocation(int id, CharSequence name) {
        final VulkanProgram program = linkedOrError(id);
        if (program == null) return -1;
        final ProgramReflection r = reflection(program);
        return r == null ? -1 : r.uniformLocation(name.toString());
    }

    int getUniformBlockIndex(int id, CharSequence name) {
        final VulkanProgram program = program(id);
        return program == null || !program.linked ? GL31.GL_INVALID_INDEX : blockIndex(program.executable, name.toString());
    }

    private static int blockIndex(ProgramExecutable executable, String text) {
        final List<ProgramExecutable.UniformBlock> blocks = executable.uniformBlocks;
        for (int i = 0; i < blocks.size(); i++) {
            if (blocks.get(i).name.equals(text)) return i;
        }
        final String first = text + "[0]";
        for (int i = 0; i < blocks.size(); i++) {
            if (blocks.get(i).name.equals(first)) return i;
        }
        return GL31.GL_INVALID_INDEX;
    }

    void uniformBlockBinding(int id, int block, int binding) {
        final VulkanProgram program = program(id);
        if (program == null) return;
        if (!program.linked || block < 0 || block >= program.executable.uniformBlocks.size() || binding < 0 || binding >= uniformBufferBindings) {
            GlErrors.record(GL11.GL_INVALID_VALUE);
            return;
        }
        program.executable.uniformBlockBinding(block, binding);
    }

    int unitLimit(ProgramExecutable executable, int location) {
        final boolean image = location >= 0 && location < executable.uniformSlotCount && executable.locationKind[location] == LinkedProgram.LOCATION_KIND_IMAGE;
        return image ? imageUnits : samplerUnits;
    }

    boolean programHasFlatFragmentInputs(int id) {
        final VulkanProgram program = objects.program(id);
        return program != null && program.executable != null && program.executable.fragment.reflection.hasFlatInputs();
    }

    void prewarmShader(String transformedSource, GLSLParser.Translation_unitContext bodyTree, int headerLen, int glShaderType) {
        prewarm.prewarm(transformedSource, bodyTree, headerLen, glShaderType);
    }

    void clearShaderPrewarmCache() {
        prewarm.clear();
        compiler.clearTransforms();
    }

    @Nullable VulkanProgram linkedOrError(int id) {
        final VulkanProgram program = program(id);
        if (program == null || program.linked) return program;
        GlErrors.record(GL11.GL_INVALID_OPERATION);
        return null;
    }

    private @Nullable VulkanProgram program(int id) {
        final VulkanProgram program = objects.program(id);
        if (program == null) GlErrors.record(objects.shader(id) != null ? GL11.GL_INVALID_OPERATION : GL11.GL_INVALID_VALUE);
        return program;
    }

    @Nullable ShaderObject<StageLayout> shader(int id) {
        final ShaderObject<StageLayout> shader = objects.shader(id);
        if (shader == null) GlErrors.record(objects.program(id) != null ? GL11.GL_INVALID_OPERATION : GL11.GL_INVALID_VALUE);
        return shader;
    }

    private static int bool(boolean value) {
        return value ? GL11.GL_TRUE : GL11.GL_FALSE;
    }

    private static int longest(List<ProgramReflection.Variable> variables) {
        int longest = 0;
        for (ProgramReflection.Variable v : variables) {
            longest = Math.max(longest, v.glName().length() + 1);
        }
        return longest;
    }

    private static int longestBlock(ProgramExecutable executable) {
        int longest = 0;
        for (ProgramExecutable.UniformBlock block : executable.uniformBlocks) {
            longest = Math.max(longest, block.name.length() + 1);
        }
        return longest;
    }

    private static int atomicCounterBuffers(ProgramExecutable executable) {
        int count = 0;
        for (ProgramExecutable.OpaqueBinding b : executable.resources) {
            if (b.layout().kind() == StageLayout.Kind.ATOMIC_COUNTER) count += b.layout().count();
        }
        return count;
    }

    private static String truncated(String text, int maxLength) {
        return maxLength <= 0 ? "" : text.substring(0, Math.min(text.length(), maxLength - 1));
    }

    private static void write(String text, @Nullable IntBuffer length, ByteBuffer out) {
        final int count = GlReturns.copyUtf8(text, out);
        if (length != null) length.put(length.position(), count);
    }
}
