package com.gtnewhorizons.angelica.vulkan.shader;

import com.gtnewhorizons.angelica.glsm.ffp.FFPUniformBlock;
import com.gtnewhorizons.angelica.glsm.shader.ShaderCacheIO;
import com.gtnewhorizons.angelica.glsm.shader.ShaderType;
import com.gtnewhorizons.angelica.glsm.shader.UniformDefaults;
import com.gtnewhorizons.angelica.spirv.link.StageProgram;
import com.gtnewhorizons.angelica.spirv.link.UnwrittenInputs;
import com.gtnewhorizons.angelica.spirv.object.ShaderObject;
import com.gtnewhorizons.angelica.spirv.patch.SpirvPatcher;
import com.gtnewhorizons.angelica.spirv.prewarm.PrewarmCache;
import com.gtnewhorizons.angelica.spirv.reflect.StageReflection;
import com.gtnewhorizons.angelica.spirv.reflect.StageVariable;
import com.gtnewhorizons.angelica.spirv.reflect.UboMember;
import com.gtnewhorizons.angelica.spirv.transform.ShaderTransform;
import com.gtnewhorizons.angelica.spirv.transform.TransformOptions;
import com.gtnewhorizons.angelica.spirv.util.SpirvWords;
import com.gtnewhorizons.angelica.vulkan.Approximation;
import com.gtnewhorizons.angelica.vulkan.device.DeviceCandidate.Limits;
import com.gtnewhorizons.angelica.vulkan.device.DeviceFeature;
import com.gtnewhorizons.angelica.vulkan.device.VkCaps;
import com.gtnewhorizons.angelica.vulkan.shader.InterfaceVariable.Placed;
import com.gtnewhorizons.angelica.vulkan.shader.ProgramStages.RasterPrimitive;
import com.gtnewhorizons.angelica.vulkan.shader.ProgramStages.Traits;
import com.gtnewhorizons.angelica.vulkan.shader.StageLayout.Kind;
import com.gtnewhorizons.angelica.vulkan.shader.StageLayout.Resource;
import com.gtnewhorizons.angelica.vulkan.shader.StageLayout.Varying;
import com.gtnewhorizons.angelica.vulkan.shader.StageVariants.Interface;
import com.gtnewhorizons.angelica.vulkan.shader.StageVariants.Origin;
import it.unimi.dsi.fastutil.ints.IntOpenHashSet;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.jetbrains.annotations.Nullable;
import org.lwjgl.util.spvc.Spv;
import org.lwjgl.util.spvc.Spvc;

import java.nio.ByteBuffer;
import java.nio.IntBuffer;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

final class ProgramLink {

    private static final Logger LOG = LogManager.getLogger("Angelica/Vulkan");

    private static final int COMPONENTS_PER_LOCATION = 4;
    private static final String CLIP_PLANE_UNIFORM = "angelica_ClipPlane[0]";

    record Input(ShaderType stage, int id, byte @Nullable [] spirv, StageReflection reflection, StageLayout layout, Set<String> boolUniforms, Map<String, int[]> uniformDefaults, String source, @Nullable String raw) {

        static Input of(ShaderObject<StageLayout> shader) {
            return new Input(shader.stage, shader.id, shader.compiled ? ShaderCacheIO.toHeap(shader.spirv) : null, shader.reflection, shader.bindingMap,
                shader.compiledBoolUniforms, shader.compiledUniformDefaults, shader.compiledSource, shader.source.equals(shader.compiledSource) ? shader.rawSource : null);
        }
    }

    record Linked(ProgramLayout layout, Traits traits, @Nullable StageVariants variants) {}

    private final VulkanLinker linker;
    private final VkCaps caps;
    private final Limits limits;
    private final TransformOptions withoutClipZ;
    private final VulkanProgram program;
    private final ProgramExecutable executable;
    private final Input[] inputs;
    private final int id;
    private final String label;
    private final StageLayout[] layouts;
    private final String[] sources;
    private final Map<ShaderType, List<InterfaceVariable>> placedOutputs = new EnumMap<>(ShaderType.class);

    ProgramLink(VulkanLinker linker, VkCaps caps, TransformOptions withoutClipZ, VulkanProgram program, ProgramExecutable executable, Input[] inputs, int id, String label) {
        this.linker = linker;
        this.caps = caps;
        this.limits = caps.limits();
        this.withoutClipZ = withoutClipZ;
        this.program = program;
        this.executable = executable;
        this.inputs = inputs;
        this.id = id;
        this.label = label;
        this.layouts = new StageLayout[inputs.length];
        this.sources = new String[inputs.length];
    }

    Linked run() {
        rejectStageSet();
        executable.uniformDefaults = mergeUniformDefaults();
        return input(ShaderType.COMPUTE) != null ? linkCompute() : linkGraphics();
    }

    private @Nullable Input input(ShaderType stage) {
        return inputs[stage.ordinal()];
    }

    private StageProgram stage(ShaderType stage) {
        return executable.stages[stage.ordinal()];
    }

    private static String shader(ShaderType stage) {
        return "The " + StageLayout.stageName(stage) + " shader";
    }

    private void rejectStageSet() {
        int count = 0;
        for (Input input : inputs) {
            if (input == null) continue;
            count++;
            if (input.stage() == ShaderType.TESSELATION_CONTROL || input.stage() == ShaderType.TESSELATION_EVAL) {
                throw new LinkRejectedException("The Vulkan backend has no tessellation, and a " + StageLayout.stageName(input.stage()) + " shader is attached");
            }
            if (input.spirv() == null) throw new LinkRejectedException(shader(input.stage()) + " " + input.id() + " is not compiled");
            rejectUnreflected(input.stage(), input.layout(), input.reflection());
        }
        if (input(ShaderType.COMPUTE) != null) {
            if (count > 1) throw new LinkRejectedException("A compute shader cannot be linked together with shaders of other stages");
        } else if (input(ShaderType.VERTEX) == null) {
            throw new LinkRejectedException("No vertex shader is attached");
        }
        for (Input input : inputs) {
            if (input != null) rejectMissingFeatures(input.layout());
        }
    }

    private Map<String, int[]> mergeUniformDefaults() {
        final Map<String, int[]> merged = new HashMap<>();
        for (Input input : inputs) {
            final String conflict = input == null ? null : UniformDefaults.mergeOrConflict(merged, input.uniformDefaults());
            if (conflict != null) throw new LinkRejectedException(conflict);
        }
        return merged;
    }

    private static void rejectUnreflected(ShaderType stage, StageLayout layout, StageReflection reflection) {
        if (layout.stage() == null || reflection == StageReflection.EMPTY) throw new LinkRejectedException(shader(stage) + " could not be reflected, see the log");
    }

    private static boolean takesPrimitiveIdFromTessellation(VkCaps caps, StageLayout layout) {
        return layout.has(StageLayout.GEOMETRY_FOR_PRIMITIVE_ID) && !caps.has(DeviceFeature.GEOMETRY_SHADER) && caps.has(DeviceFeature.TESSELLATION_SHADER);
    }

    private void rejectMissingFeatures(StageLayout layout) {
        if (layout.has(StageLayout.WRITES_VIEWPORT_INDEX)) throw new LinkRejectedException(shader(layout.stage()) + " writes gl_ViewportIndex, and the Vulkan backend has only one viewport");
        for (DeviceFeature feature : layout.features()) {
            if (caps.has(feature) || feature == DeviceFeature.GEOMETRY_SHADER && takesPrimitiveIdFromTessellation(caps, layout)) continue;
            throw missing(layout.stage(), feature);
        }
        for (int i = 0; i < layout.unknownCapabilities().size(); i++) {
            final int capability = layout.unknownCapabilities().getInt(i);
            if (caps.grantsShaderCapability(capability)) continue;
            throw new LinkRejectedException(shader(layout.stage()) + switch (capability) {
                case Spv.SpvCapabilitySampledRect, Spv.SpvCapabilityImageRect -> " uses a rectangle texture or image, which the Vulkan backend does not support; use a sampler2D or an image2D";
                case Spv.SpvCapabilityStorageImageMultisample, Spv.SpvCapabilityImageMSArray -> " uses a multisample image, which the Vulkan backend does not support";
                default -> " needs SPIR-V capability " + capability + ", which this backend does not support";
            });
        }
        for (Resource r : layout.resources()) {
            if (r.kind() != Kind.SAMPLER && r.kind() != Kind.TEXTURE || !r.active() || !r.image().multisampled() && linker.samples(r.image())) continue;
            final String type = r.image().glslName(false);
            throw new LinkRejectedException(shader(layout.stage()) + " reads '" + r.glName() + "', a " + type + (r.image().multisampled() ? ", and the Vulkan backend has no multisample textures" : ", and this device has no such textures")
                + (r.image().dimension() == Spv.SpvDim1D ? "; use a " + type.replace("1D", "2D") : ""));
        }
    }

    private static LinkRejectedException missing(ShaderType stage, DeviceFeature feature) {
        return new LinkRejectedException(shader(stage) + " needs the device feature " + feature.vkName() + ", which this device does not have");
    }

    private void rejectFloatImageAtomics(ShaderType stage, StageLayout layout, ByteBuffer spirv) {
        if (caps.has(DeviceFeature.SHADER_IMAGE_FLOAT32_ATOMICS) || !hasFloatImage(layout)) return;
        final IntBuffer words = spirv.asIntBuffer();
        final IntOpenHashSet floats = new IntOpenHashSet();
        for (int i = SpirvWords.HEADER_WORDS; i < words.limit(); i = SpirvWords.next(words, i)) {
            final int opcode = SpirvWords.opcode(words, i);
            if (opcode == Spv.SpvOpTypeFloat) floats.add(words.get(i + 1));
            else if (opcode == Spv.SpvOpAtomicExchange && floats.contains(words.get(i + 1))) {
                throw new LinkRejectedException(missing(stage, DeviceFeature.SHADER_IMAGE_FLOAT32_ATOMICS).getMessage() + ", for imageAtomicExchange on an r32f image; use an r32ui image with floatBitsToUint");
            }
        }
    }

    private static boolean hasFloatImage(StageLayout layout) {
        for (StageLayout.Resource r : layout.resources()) {
            if (r.kind().isImage() && r.image().format() == Spv.SpvImageFormatR32f) return true;
        }
        return false;
    }

    private Linked linkCompute() {
        build(input(ShaderType.COMPUTE), null, Set.of(), Map.of());
        final ProgramLayout layout = linkResources();
        final int[] size = SpirvPatcher.parseLocalSize(stage(ShaderType.COMPUTE).spirv);
        long invocations = 1L;
        for (int axis = 0; axis < size.length; axis++) {
            invocations *= size[axis];
            if (size[axis] > limits.maxComputeWorkGroupSize().getInt(axis)) {
                throw new LinkRejectedException("The compute shader's local size " + size[axis] + " on axis " + axis + " is over the limit of " + limits.maxComputeWorkGroupSize().getInt(axis));
            }
        }
        if (invocations > limits.maxComputeWorkGroupInvocations()) {
            throw new LinkRejectedException("The compute shader's work group has " + invocations + " invocations, the limit is " + limits.maxComputeWorkGroupInvocations());
        }
        System.arraycopy(size, 0, executable.localSize, 0, size.length);
        return new Linked(layout, new Traits(0L, null, null, false, false, 0, 0, false), null);
    }

    private Linked linkGraphics() {
        final ShaderType last = input(ShaderType.GEOMETRY) != null ? ShaderType.GEOMETRY : ShaderType.VERTEX;
        final long vertexInputs = linkVertex(last);
        if (last == ShaderType.GEOMETRY) linkConsumer(input(ShaderType.GEOMETRY), ShaderType.VERTEX, last);
        int fragmentOutputMask = 0;
        if (input(ShaderType.FRAGMENT) != null) {
            linkConsumer(input(ShaderType.FRAGMENT), last, last);
            fragmentOutputMask = placeFragmentOutputs();
        }
        final ProgramLayout layout = linkResources();
        layout.rejectFragmentOutputsOver(Integer.bitCount(fragmentOutputMask), limits);

        if (layouts[ShaderType.VERTEX.ordinal()].has(StageLayout.READS_BASE_VERTEX)) Approximation.BASE_VERTEX.report();
        final StageLayout lastLayout = layouts[last.ordinal()];
        final StageLayout fragment = layouts[ShaderType.FRAGMENT.ordinal()];
        final Traits traits = new Traits(vertexInputs, last, rasterPrimitive(lastLayout), lastLayout.has(StageLayout.WRITES_POINT_SIZE),
            caps.has(DeviceFeature.MAINTENANCE_5), lastLayout.clipDistances(), fragmentOutputMask, fragment != null && fragment.has(StageLayout.READS_POINT_COORD));
        return new Linked(layout, traits, new StageVariants(linker, layout, id, label, last, origin(last), fragment == null ? null : origin(ShaderType.FRAGMENT)));
    }

    private Origin origin(ShaderType stage) {
        return new Origin(sources[stage.ordinal()], Interface.of(stage(stage).spirv, stage(stage).reflection));
    }

    private long linkVertex(ShaderType last) {
        final Input input = input(ShaderType.VERTEX);
        final List<InterfaceVariable> attributes = InterfaceVariable.of(input.reflection().inputs(), input.layout().inputs());
        final int[] wanted = new int[attributes.size()];
        for (int i = 0; i < wanted.length; i++) {
            final InterfaceVariable v = attributes.get(i);
            wanted[i] = v.located() ? v.location() : program.attribLocationBindings.getInt(v.name());
        }
        final int[] placed = InterfaceVariable.place(attributes, wanted, new InterfaceVariable[ProgramExecutable.MAX_VERTEX_ATTRIBS], "Vertex attribute", true);
        final Map<String, Placed> placedInputs = new HashMap<>();
        final Set<String> dropped = new HashSet<>();
        long read = 0L;
        for (int i = 0; i < placed.length; i++) {
            final InterfaceVariable v = attributes.get(i);
            if (placed[i] == InterfaceVariable.UNPLACED) {
                dropped.add(v.name());
                continue;
            }
            placedInputs.put(v.name(), new Placed(placed[i], 0));
            executable.resolvedAttribLocations.put(v.name(), placed[i]);
            final long type = switch (v.baseType()) {
                case Spvc.SPVC_BASETYPE_FP32 -> Traits.FLOAT;
                case Spvc.SPVC_BASETYPE_INT32 -> Traits.SINT;
                case Spvc.SPVC_BASETYPE_UINT32 -> Traits.UINT;
                default -> throw new LinkRejectedException("Vertex attribute '" + v.name() + "' is not a 32-bit float or integer type");
            };
            for (int l = placed[i]; l < placed[i] + v.count(); l++) {
                read |= 1L << l | type << Traits.INPUT_TYPE_SHIFT + 2 * l;
            }
        }
        build(input, last, dropped, Map.of());
        moveInputs(ShaderType.VERTEX, placedInputs);
        placeOutputs(ShaderType.VERTEX, limits.maxVertexOutputComponents());
        return read;
    }

    private void linkConsumer(Input input, ShaderType producer, ShaderType last) {
        final Set<String> unwritten = new HashSet<>();
        final Map<String, Placed> newComponents = new HashMap<>();
        final Map<String, Placed> placed = match(input.stage(), input.reflection(), input.layout(), producer, unwritten, newComponents);
        build(input, last, unwritten, newComponents);
        moveInputs(input.stage(), placed);
        rejectInputComponents(input.stage());
        if (input.stage() == ShaderType.GEOMETRY) placeOutputs(input.stage(), limits.maxGeometryOutputComponents());
    }

    private Map<String, Placed> match(ShaderType consumer, StageReflection reflection, StageLayout layout, ShaderType producer, Set<String> unwritten, Map<String, Placed> newComponents) {
        final Map<String, Placed> placed = new HashMap<>();
        for (InterfaceVariable in : InterfaceVariable.of(reflection.inputs(), layout.inputs())) {
            final Placed at = in.fedBy(placedOutputs.get(producer), producer, consumer);
            if (at == null) {
                unwritten.add(in.name());
                continue;
            }
            placed.put(in.name(), at);
            if (at.component() != in.component()) newComponents.put(in.name(), at);
        }
        for (Varying in : layout.inputs()) {
            final Varying out = blockFor(producer, in);
            if ((in.memberLocations() | (out == null ? 0L : out.memberLocations())) == 0L || out != null && out.signature() == in.signature()) continue;
            if (out != null && in.active()) {
                throw new LinkRejectedException("The block '" + in.name() + "' has other members or locations in the " + StageLayout.stageName(consumer) + " shader than in the " + StageLayout.stageName(producer) + " shader");
            }
            if (in.memberLocations() != 0L) unwritten.add(in.name());
        }
        final List<String> read = new ArrayList<>();
        for (Varying in : layout.inputs()) {
            if (!in.active() || !unwritten.contains(in.name())) continue;
            final String rejection = UnwrittenInputs.rejection(StageLayout.stageName(consumer), in.name(), in.block(), program.glslVersion);
            if (rejection != null) throw new LinkRejectedException(rejection);
            read.add(in.name());
        }
        if (!read.isEmpty()) LOG.warn("{}: the {} shader's inputs {} are written by no earlier stage and read as 0", label, StageLayout.stageName(consumer), read);
        return placed;
    }

    private @Nullable Varying blockFor(ShaderType producer, Varying in) {
        final List<Varying> outputs = layouts[producer.ordinal()].outputs();
        for (Varying out : outputs) {
            if (out.name().equals(in.name())) return out;
        }
        if (in.memberLocations() == 0L) return null;
        for (Varying out : outputs) {
            if (out.memberLocations() == in.memberLocations() && out.signature() == in.signature()) return out;
        }
        return null;
    }

    private List<InterfaceVariable> outputsOf(ShaderType stage) {
        return InterfaceVariable.of(stage(stage).reflection.outputs(), layouts[stage.ordinal()].outputs());
    }

    private void moveInputs(ShaderType stage, Map<String, Placed> placed) {
        final IntBuffer words = stage(stage).spirv.asIntBuffer();
        for (StageVariable in : stage(stage).reflection.inputs()) {
            final Placed at = placed.get(in.name());
            if (at != null) words.put(in.binaryOffset(), at.location());
        }
    }

    private void placeOutputs(ShaderType stage, int components) {
        final List<InterfaceVariable> outputs = outputsOf(stage);
        final int[] wanted = new int[outputs.size()];
        for (int i = 0; i < wanted.length; i++) {
            wanted[i] = outputs.get(i).located() ? outputs.get(i).location() : InterfaceVariable.UNPLACED;
        }
        final String what = shader(stage) + "'s output";
        final int[] locations = InterfaceVariable.place(outputs, wanted, InterfaceVariable.owners(components / COMPONENTS_PER_LOCATION, layouts[stage.ordinal()].outputs(), what), what, false);
        moveOutputs(stage, outputs, locations);
        final List<InterfaceVariable> placed = new ArrayList<>(outputs.size());
        for (int i = 0; i < locations.length; i++) {
            placed.add(outputs.get(i).at(locations[i]));
        }
        placedOutputs.put(stage, placed);
    }

    private int placeFragmentOutputs() {
        final List<InterfaceVariable> outputs = outputsOf(ShaderType.FRAGMENT);
        final int[] wanted = new int[outputs.size()];
        boolean dualSource = false;
        for (int i = 0; i < wanted.length; i++) {
            final InterfaceVariable v = outputs.get(i);
            final int bound = program.fragDataBindings.getInt(v.name());
            if (v.located()) wanted[i] = v.location();
            else wanted[i] = bound >= 0 ? bound : program.fragDataBindings.getInt(v.name() + "[0]");
            dualSource |= v.index() > 0;
        }
        final int attachments = dualSource ? Math.min(limits.maxFragmentDualSrcAttachments(), limits.maxColorAttachments()) : limits.maxColorAttachments();
        final int[] placed = InterfaceVariable.place(outputs, wanted, new InterfaceVariable[attachments], "Fragment output", false);
        moveOutputs(ShaderType.FRAGMENT, outputs, placed);
        int mask = 0;
        for (int i = 0; i < placed.length; i++) {
            mask |= (1 << outputs.get(i).count()) - 1 << placed[i];
        }
        return mask;
    }

    private void moveOutputs(ShaderType stage, List<InterfaceVariable> outputs, int[] locations) {
        final IntBuffer words = stage(stage).spirv.asIntBuffer();
        for (int i = 0; i < locations.length; i++) {
            words.put(outputs.get(i).binaryOffset(), locations[i]);
        }
    }

    private void rejectInputComponents(ShaderType stage) {
        final int limit = stage == ShaderType.GEOMETRY ? limits.maxGeometryInputComponents() : limits.maxFragmentInputComponents();
        final IntBuffer words = stage(stage).spirv.asIntBuffer();
        int end = 0;
        for (StageVariable in : stage(stage).reflection.inputs()) {
            end = Math.max(end, words.get(in.binaryOffset()) + in.locationCount());
        }
        for (Varying in : layouts[stage.ordinal()].inputs()) {
            end = Math.max(end, Long.SIZE - Long.numberOfLeadingZeros(in.memberLocations()));
        }
        ProgramLayout.rejectOver(shader(stage), "input locations", end, limit / COMPONENTS_PER_LOCATION);
    }

    private void build(Input input, @Nullable ShaderType last, Set<String> unwritten, Map<String, Placed> newComponents) {
        final ShaderType stage = input.stage();
        final boolean remapped = linker.options().clipZRemap() && stage == linker.options().clipZStage();
        final boolean wanted = linker.options().clipZRemap() && stage == last;
        final boolean edits = wanted && !remapped || !unwritten.isEmpty() || !newComponents.isEmpty();
        if (remapped == wanted && !edits) {
            adopt(stage, ShaderCacheIO.toNative(input.spirv()), input.reflection(), input.layout(), input.source());
            return;
        }
        String source = remapped && !wanted ? removeClipZ(input) : input.source();
        if (edits) {
            try {
                final EditedSource edited = EditedSource.preprocess(source, stage);
                edited.rewriteInputs(unwritten, newComponents);
                if (wanted && !remapped && !edited.remapClipZ()) LOG.warn("{}: the {} shader emits no vertex", label, StageLayout.stageName(stage));
                source = edited.apply();
            } catch (RuntimeException e) {
                throw new LinkRejectedException(shader(stage) + " cannot be rewritten for this program: " + e.getMessage());
            }
        }
        adoptCompiled(stage, source);
    }

    private String removeClipZ(Input input) {
        if (input.raw() == null) {
            throw new LinkRejectedException(shader(input.stage()) + " " + input.id() + " got a new source after it was compiled; this program needs it recompiled from the old one");
        }
        final ShaderTransform.Transformed transformed = ShaderTransform.transformOrNull(withoutClipZ, input.raw(), input.stage().id, "shader" + input.id(), null, null);
        return transformed == null ? input.raw() : transformed.source();
    }

    private void adoptCompiled(ShaderType stage, String source) {
        final PrewarmCache.Compiled<StageLayout> compiled = linker.compile(source, stage, label);
        if (compiled.result().spirv() == null) throw new LinkRejectedException(shader(stage) + " does not compile as this program needs it: " + compiled.result().error());
        adopt(stage, compiled.result().spirv(), compiled.reflection(), compiled.bindingMap(), source);
        rejectUnreflected(stage, compiled.bindingMap(), compiled.reflection());
    }

    private void adopt(ShaderType stage, ByteBuffer spirv, StageReflection reflection, StageLayout layout, String source) {
        final StageProgram target = stage(stage);
        target.spirv = spirv;
        target.reflection = reflection;
        layouts[stage.ordinal()] = layout;
        sources[stage.ordinal()] = source;
        replaceGeometryCapability(caps, layout, spirv);
        rejectFloatImageAtomics(stage, layout, spirv);
    }

    static void replaceGeometryCapability(VkCaps caps, StageLayout layout, ByteBuffer spirv) {
        if (!takesPrimitiveIdFromTessellation(caps, layout)) return;
        final IntBuffer words = spirv.asIntBuffer();
        for (int i = SpirvWords.HEADER_WORDS; i < words.limit() && SpirvWords.opcode(words, i) == Spv.SpvOpCapability; i = SpirvWords.next(words, i)) {
            if (words.get(i + 1) == Spv.SpvCapabilityGeometry) words.put(i + 1, Spv.SpvCapabilityTessellation);
        }
    }

    private ProgramLayout linkResources() {
        final List<StageLayout> present = new ArrayList<>();
        for (StageLayout stage : layouts) {
            if (stage != null) present.add(stage);
        }
        final ProgramLayout layout = ProgramLayout.merge(present, limits.maxDescriptorSetUniformBuffersDynamic());
        layout.rejectOverLimits(limits, withoutClipZ.samplerSlots());
        rejectUniformConflicts(layout);
        for (StageLayout stage : present) {
            layout.patch(stage(stage.stage()).spirv, stage);
        }
        executable.applyLayout(layout);
        final Set<String> bools = new HashSet<>();
        for (Input input : inputs) {
            if (input != null) bools.addAll(input.boolUniforms());
        }
        executable.buildLocations(present, bools);
        final List<StageLayout> compiled = new ArrayList<>();
        for (Input input : inputs) {
            if (input != null) compiled.add(input.layout());
        }
        executable.reflection = ProgramReflection.of(executable, compiled);
        executable.feedsClipPlanes = executable.reflection.uniformLocation(CLIP_PLANE_UNIFORM) >= 0 || executable.uniformBlocks.stream().anyMatch(b -> b.name.equals(FFPUniformBlock.BLOCK_NAME));
        return layout;
    }

    private record DeclaredUniform(ShaderType stage, UboMember member) {}

    private void rejectUniformConflicts(ProgramLayout layout) {
        final Map<String, DeclaredUniform> uniforms = new HashMap<>();
        for (StageProgram stage : executable.stages) {
            for (UboMember member : stage.reflection.uboMembers()) {
                final DeclaredUniform declared = new DeclaredUniform(stage.type, member);
                final DeclaredUniform other = uniforms.putIfAbsent(member.name(), declared);
                if (other != null && !sameType(other.member(), member)) {
                    throw new LinkRejectedException("Uniform '" + member.name() + "' has different types in the " + StageLayout.stageName(other.stage()) + " and " + StageLayout.stageName(stage.type) + " shaders");
                }
            }
        }
        for (ProgramLayout.Binding b : layout.resources()) {
            final DeclaredUniform other = b.kind().isStorageBuffer() ? null : uniforms.get(b.glName());
            if (other != null) {
                throw new LinkRejectedException("'" + b.glName() + "' is a plain uniform in the " + StageLayout.stageName(other.stage()) + " shader and " + (b.kind().isImage() ? "an image" : "a sampler") + " in another");
            }
        }
    }

    private static boolean sameType(UboMember a, UboMember b) {
        return a.baseType() == b.baseType() && a.vectorSize() == b.vectorSize() && a.columns() == b.columns() && a.arrayStride() > 0 == b.arrayStride() > 0 && a.arrayLen() == b.arrayLen();
    }

    private static @Nullable RasterPrimitive rasterPrimitive(StageLayout last) {
        if (last.stage() != ShaderType.GEOMETRY) return null;
        if (last.hasMode(Spv.SpvExecutionModeOutputPoints)) return RasterPrimitive.POINTS;
        return last.hasMode(Spv.SpvExecutionModeOutputLineStrip) ? RasterPrimitive.LINES : RasterPrimitive.TRIANGLES;
    }
}
