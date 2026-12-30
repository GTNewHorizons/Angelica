package com.gtnewhorizons.angelica.vulkan.shader;

import com.gtnewhorizons.angelica.glsm.shader.ShaderType;
import com.gtnewhorizons.angelica.gpu.shader.LogicOpLowering;
import com.gtnewhorizons.angelica.spirv.patch.SpirvPatcher;
import com.gtnewhorizons.angelica.vulkan.descriptor.DescriptorLayoutCache.BindingSpec;
import com.gtnewhorizons.angelica.vulkan.descriptor.DescriptorLayoutCache.LayoutSpec;
import com.gtnewhorizons.angelica.vulkan.descriptor.DescriptorLayoutCache.SetSpec;
import com.gtnewhorizons.angelica.vulkan.device.DeviceCandidate.Limits;
import com.gtnewhorizons.angelica.vulkan.shader.StageLayout.ImageType;
import com.gtnewhorizons.angelica.vulkan.shader.StageLayout.Kind;
import com.gtnewhorizons.angelica.vulkan.shader.StageLayout.Resource;
import it.unimi.dsi.fastutil.ints.Int2IntOpenHashMap;
import it.unimi.dsi.fastutil.objects.Object2IntOpenHashMap;
import it.unimi.dsi.fastutil.objects.Object2ObjectOpenHashMap;
import org.jetbrains.annotations.Nullable;
import org.lwjgl.vulkan.VK10;

import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.Map;

public record ProgramLayout(List<Binding> resources, List<Binding> uniformBlocks, Object2IntOpenHashMap<Key> bindings) {

    public record Binding(Kind kind, String name, @Nullable ShaderType owner, int binding, boolean array, int count, int size, @Nullable ImageType image, int explicitBinding, int stages, boolean readable, boolean writable, boolean active, boolean dynamic) {

        public String glName() {
            return StageLayout.glName(kind, name);
        }

        public int descriptorType() {
            return dynamic ? VK10.VK_DESCRIPTOR_TYPE_UNIFORM_BUFFER_DYNAMIC : kind.descriptorType();
        }
    }

    private record Key(Kind kind, @Nullable ShaderType owner, String name) {
        static Key of(ShaderType stage, Resource r) {
            return new Key(r.kind(), r.kind() == Kind.DEFAULT_BLOCK ? stage : null, r.name());
        }
    }

    private enum Namespace {
        UNIFORM, UNIFORM_BLOCK, STORAGE_BLOCK;

        static Namespace of(Kind kind) {
            if (kind == Kind.UNIFORM_BLOCK) return UNIFORM_BLOCK;
            return kind.isStorageBuffer() ? STORAGE_BLOCK : UNIFORM;
        }
    }

    private record GlName(Namespace namespace, String name) {}

    private record Declaration(ShaderType stage, Resource resource) {}

    private static final class Declared {
        private @Nullable Declaration first;
        private @Nullable Declaration bound;
        private int size;

        void add(Declaration d) {
            final Resource r = d.resource();
            if (first == null) first = d;
            else rejectDifference(first, d, typeDifference(first.resource(), r));
            if (first.resource().count() != r.count()) rejectDifference(first, d, "array sizes " + first.resource().count() + " and " + r.count());
            if (r.explicitBinding() != StageLayout.NO_BINDING) {
                if (bound == null) bound = d;
                else if (bound.resource().explicitBinding() != r.explicitBinding()) {
                    rejectDifference(bound, d, "layout(binding = " + bound.resource().explicitBinding() + ") and layout(binding = " + r.explicitBinding() + ")");
                }
            }
            size = Math.max(size, r.size());
        }

        int count() {
            return first.resource().count();
        }
    }

    private static final Comparator<Key> LAYOUT_ORDER = Comparator.comparing(Key::kind)
        .thenComparing(Key::owner, Comparator.nullsFirst(Comparator.naturalOrder()))
        .thenComparing(Key::name);

    static ProgramLayout merge(Collection<StageLayout> stages, int maxDynamicUniformBuffers) {
        final List<StageLayout> ordered = new ArrayList<>(stages);
        ordered.sort(Comparator.comparing(StageLayout::stage));

        final Map<Key, List<Declaration>> declarations = new Object2ObjectOpenHashMap<>();
        final Map<GlName, Declared> names = new Object2ObjectOpenHashMap<>();
        for (StageLayout layout : ordered) {
            for (Resource r : layout.resources()) {
                final Declaration declaration = new Declaration(layout.stage(), r);
                rejectUnbindable(declaration);
                declarations.computeIfAbsent(Key.of(layout.stage(), r), _ -> new ArrayList<>()).add(declaration);
                if (r.kind() != Kind.DEFAULT_BLOCK) names.computeIfAbsent(glName(r), _ -> new Declared()).add(declaration);
            }
        }

        final List<Key> keys = new ArrayList<>(declarations.keySet());
        keys.sort(LAYOUT_ORDER);
        int dynamicLeft = maxDynamicUniformBuffers;
        int nextStorageBuffer = 0;
        for (Key key : keys) {
            if (key.kind() == Kind.DEFAULT_BLOCK) dynamicLeft--;
            if (key.kind().isUniformBlock()) nextStorageBuffer++;
        }

        final List<Binding> resources = new ArrayList<>();
        final List<Binding> uniformBlocks = new ArrayList<>();
        final Object2IntOpenHashMap<Key> bindings = new Object2IntOpenHashMap<>();
        for (Key key : keys) {
            final List<Declaration> declared = declarations.get(key);
            final Declared name = names.get(glName(declared.get(0).resource()));
            boolean dynamic = key.kind() == Kind.DEFAULT_BLOCK;
            if (key.kind() == Kind.UNIFORM_BLOCK && name.count() <= dynamicLeft) {
                dynamic = true;
                dynamicLeft -= name.count();
            }
            final List<Binding> set = key.kind().isUniformBlock() ? uniformBlocks : resources;
            final int binding = key.kind().isStorageBuffer() ? nextStorageBuffer++ : set.size();
            bindings.put(key, binding);
            set.add(merged(key, declared, name, binding, dynamic));
        }
        return new ProgramLayout(List.copyOf(resources), List.copyOf(uniformBlocks), bindings);
    }

    private static GlName glName(Resource r) {
        return new GlName(Namespace.of(r.kind()), r.glName());
    }

    private static Binding merged(Key key, List<Declaration> declared, @Nullable Declared name, int binding, boolean dynamic) {
        final Resource first = declared.get(0).resource();
        int stages = 0;
        boolean readable = false;
        boolean writable = false;
        boolean active = false;
        for (Declaration d : declared) {
            stages |= StageLayout.vkStage(d.stage());
            readable |= d.resource().readable();
            writable |= d.resource().writable();
            active |= d.resource().active();
        }
        final int explicit = name == null || name.bound == null ? StageLayout.NO_BINDING : name.bound.resource().explicitBinding();
        return new Binding(key.kind(), key.name(), key.owner(), binding, first.array(), name == null ? 1 : name.count(), name == null ? first.size() : name.size, first.image(), explicit, stages, readable, writable, active, dynamic);
    }

    private static void rejectUnbindable(Declaration d) {
        final Resource r = d.resource();
        if (r.dimensions() > 1) {
            throw new LinkRejectedException("The " + StageLayout.stageName(d.stage()) + " shader declares '" + r.glName() + "' as an array of " + r.dimensions() + " dimensions; textures, images and blocks can have only one, so flatten it");
        }
        if (r.kind() == Kind.TEXTURE && r.glName().equals(r.name())) {
            throw new LinkRejectedException("The " + StageLayout.stageName(d.stage()) + " shader declares '" + r.name() + "' as a separate texture, which OpenGL GLSL does not have");
        }
    }

    private static void rejectDifference(Declaration a, Declaration b, @Nullable String difference) {
        if (difference == null) return;
        throw new LinkRejectedException("'" + b.resource().glName() + "' is declared differently in the " + StageLayout.stageName(a.stage()) + " and " + StageLayout.stageName(b.stage()) + " shaders: " + difference);
    }

    private static @Nullable String typeDifference(Resource a, Resource b) {
        if (a.image() != null && b.image() != null) {
            final boolean aImage = a.kind().isImage();
            final boolean bImage = b.kind().isImage();
            if (aImage != bImage || !a.image().sameTypeAs(b.image())) return a.image().glslName(aImage) + " and " + b.image().glslName(bImage);
            if (a.image().format() != b.image().format()) return "different image formats";
        }
        if (a.kind() == Kind.ATOMIC_COUNTER) return null;
        if (a.size() != b.size()) return "block sizes " + a.size() + " and " + b.size();
        return a.signature() != b.signature() ? "different block members" : null;
    }

    private static final class Totals {
        private int samplers;
        private int sampledImages;
        private int storageImages;
        private int storageBuffers;
        private int uniformBuffers;

        void add(Binding b) {
            if (b.kind() == Kind.SAMPLER) samplers += b.count();
            if (b.kind().isTexture()) sampledImages += b.count();
            else if (b.kind().isImage()) storageImages += b.count();
            else if (b.kind().isStorageBuffer()) storageBuffers += b.count();
            else uniformBuffers += b.count();
        }

        int all() {
            return sampledImages + storageImages + storageBuffers + uniformBuffers;
        }
    }

    private Totals totals(int stages) {
        final Totals totals = new Totals();
        for (Binding b : resources) {
            if ((b.stages() & stages) != 0) totals.add(b);
        }
        for (Binding b : uniformBlocks) {
            if ((b.stages() & stages) != 0) totals.add(b);
        }
        return totals;
    }

    void rejectOverLimits(Limits limits, int samplerSlots) {
        for (Binding b : uniformBlocks) {
            if (b.size() > limits.maxUniformBufferRange()) {
                throw new LinkRejectedException("Uniform block '" + b.name() + "' takes " + b.size() + " bytes, the device allows " + limits.maxUniformBufferRange());
            }
        }
        for (ShaderType stage : ShaderType.values()) {
            final Totals t = totals(StageLayout.vkStage(stage));
            final String subject = "The " + StageLayout.stageName(stage) + " shader";
            rejectOver(subject, "texture samplers", t.samplers, samplerSlots);
            rejectOver(subject, "textures", t.sampledImages, limits.maxPerStageDescriptorSampledImages());
            rejectOver(subject, "images", t.storageImages, limits.maxPerStageDescriptorStorageImages());
            rejectOver(subject, "storage blocks", t.storageBuffers, limits.maxPerStageDescriptorStorageBuffers());
            rejectOver(subject, "uniform blocks, its loose uniforms counted as one", t.uniformBuffers, limits.maxPerStageDescriptorUniformBuffers());
            rejectOver(subject, "resources of all kinds", t.all(), limits.maxPerStageResources());
        }
    }

    void rejectFragmentOutputsOver(int colorOutputs, Limits limits) {
        final Totals t = totals(VK10.VK_SHADER_STAGE_FRAGMENT_BIT);
        rejectOver("The fragment shader", "color outputs, images and storage blocks together", colorOutputs + t.storageImages + t.storageBuffers, limits.maxFragmentCombinedOutputResources());
    }

    static void rejectOver(String subject, String what, int count, int limit) {
        if (count > limit) throw new LinkRejectedException(subject + " uses too many " + what + ": " + count + ", the limit is " + limit);
    }

    void patch(ByteBuffer spirv, StageLayout stage) {
        final Int2IntOpenHashMap sets = new Int2IntOpenHashMap();
        final Int2IntOpenHashMap numbers = new Int2IntOpenHashMap();
        for (Resource r : stage.resources()) {
            final Key key = Key.of(stage.stage(), r);
            if (!bindings.containsKey(key)) {
                if (!isLogicOpDestination(r)) throw new IllegalStateException(StageLayout.stageName(stage.stage()) + " resource '" + r.name() + "' is not in the program's layout");
                sets.put(r.spirvId(), VulkanBindingPolicy.SET_LOGIC_OP_TARGETS);
                numbers.put(r.spirvId(), drawSlot(r));
                continue;
            }
            sets.put(r.spirvId(), r.kind().isBuffer() ? VulkanBindingPolicy.SET_BUFFERS : VulkanBindingPolicy.SET_TEXTURES);
            numbers.put(r.spirvId(), bindings.getInt(key));
        }
        if (!sets.isEmpty()) SpirvPatcher.patchBindings(spirv, sets, numbers);
    }

    LayoutSpec spec() {
        final List<BindingSpec> textures = new ArrayList<>();
        final List<BindingSpec> buffers = new ArrayList<>();
        for (Binding b : uniformBlocks) {
            buffers.add(bindingSpec(b));
        }
        for (Binding b : resources) {
            (b.kind().isBuffer() ? buffers : textures).add(bindingSpec(b));
        }
        return new LayoutSpec(new SetSpec(textures), new SetSpec(buffers));
    }

    private static boolean isLogicOpDestination(Resource r) {
        return r.name().startsWith(LogicOpLowering.DST_SAMPLER_PREFIX);
    }

    private static int drawSlot(Resource destination) {
        return Integer.parseInt(destination.name().substring(LogicOpLowering.DST_SAMPLER_PREFIX.length()));
    }

    SetSpec variantSet(StageLayout fragment, Limits limits) {
        final List<BindingSpec> destinations = new ArrayList<>();
        for (Resource r : fragment.resources()) {
            if (isLogicOpDestination(r)) destinations.add(new BindingSpec(drawSlot(r), r.kind().descriptorType(), 1, VK10.VK_SHADER_STAGE_FRAGMENT_BIT));
        }
        final int more = destinations.size();
        final Totals stage = totals(VK10.VK_SHADER_STAGE_FRAGMENT_BIT);
        rejectOver("The fragment shader", "textures", stage.sampledImages + more, limits.maxPerStageDescriptorSampledImages());
        rejectOver("The fragment shader", "resources of all kinds", stage.all() + more, limits.maxPerStageResources());
        return new SetSpec(destinations);
    }

    private static BindingSpec bindingSpec(Binding b) {
        return new BindingSpec(b.binding(), b.descriptorType(), b.count(), b.stages());
    }
}
