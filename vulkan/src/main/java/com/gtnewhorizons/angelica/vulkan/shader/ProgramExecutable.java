package com.gtnewhorizons.angelica.vulkan.shader;

import com.gtnewhorizons.angelica.spirv.link.LinkedProgram;
import com.gtnewhorizons.angelica.spirv.link.ProgramLinker;
import com.gtnewhorizons.angelica.spirv.link.StageProgram;
import com.gtnewhorizons.angelica.spirv.link.UniformNames;
import com.gtnewhorizons.angelica.spirv.reflect.UboMember;
import com.gtnewhorizons.angelica.vulkan.shader.ProgramLayout.Binding;
import com.gtnewhorizons.angelica.vulkan.shader.StageLayout.Kind;
import it.unimi.dsi.fastutil.ints.IntArrayList;
import it.unimi.dsi.fastutil.objects.Object2IntOpenHashMap;
import it.unimi.dsi.fastutil.objects.Object2ObjectOpenHashMap;
import lombok.Getter;
import lombok.experimental.Accessors;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

public final class ProgramExecutable extends LinkedProgram {

    public static final int MAX_VERTEX_ATTRIBS = 16;
    public static final int MAX_UNIFORM_LOCATIONS = 4096;

    public record OpaqueBinding(Binding layout, int[] units, int glTarget) {

        private OpaqueBinding(Binding layout, int[] units) {
            this(layout, units, layout.image() == null ? 0 : layout.image().glTarget());
        }
    }

    public record BlockBinding(Binding layout, int firstBlock) {}

    @Accessors(fluent = true)
    public static final class UniformBlock {
        public final String name;
        public final int size;
        @Getter private int bindingPoint;

        private UniformBlock(String name, int size, int bindingPoint) {
            this.name = name;
            this.size = size;
            this.bindingPoint = bindingPoint;
        }
    }

    private static final int[][] NO_UNITS = new int[0][];

    public List<OpaqueBinding> resources = List.of();
    public List<BlockBinding> blockBindings = List.of();
    public List<UniformBlock> uniformBlocks = List.of();
    public final int[] localSize = new int[3];
    public int unitsGeneration;
    public int blockBindingGeneration;
    public ProgramStages pipelineStages;
    public ProgramUniforms uniforms;
    public ProgramReflection reflection;
    public boolean validated;
    public boolean feedsClipPlanes;

    private int[][] unitsByLocation = NO_UNITS;
    private boolean[] arrayByLocation = NO_FLAGS;
    private boolean[] inactiveByLocation = NO_FLAGS;

    ProgramExecutable() {
        super(MAX_VERTEX_ATTRIBS);
    }

    public int @Nullable [] unitsAt(int location) {
        return location >= 0 && location < unitsByLocation.length ? unitsByLocation[location] : null;
    }

    public boolean writesStorage() {
        for (int i = 0, n = resources.size(); i < n; i++) {
            if (resources.get(i).layout().active() && resources.get(i).layout().writable()) return true;
        }
        return false;
    }

    public void uniformBlockBinding(int block, int bindingPoint) {
        final UniformBlock target = uniformBlocks.get(block);
        if (target.bindingPoint == bindingPoint) return;
        target.bindingPoint = bindingPoint;
        blockBindingGeneration++;
    }

    public boolean isInactiveAt(int location) {
        return location >= 0 && location < inactiveByLocation.length && inactiveByLocation[location];
    }

    boolean isOpaqueArrayAt(int location) {
        return arrayByLocation[location];
    }

    void applyLayout(ProgramLayout layout) {
        final Map<String, int[]> unitsByName = new Object2ObjectOpenHashMap<>();
        final List<OpaqueBinding> opaque = new ArrayList<>(layout.resources().size());
        for (Binding b : layout.resources()) {
            final int[] units = b.kind().isStorageBuffer() ? initialUnits(b) : unitsByName.computeIfAbsent(b.glName(), _ -> initialUnits(b));
            opaque.add(new OpaqueBinding(b, units));
        }
        resources = List.copyOf(opaque);

        final List<BlockBinding> bindings = new ArrayList<>(layout.uniformBlocks().size());
        final List<UniformBlock> blocks = new ArrayList<>();
        for (Binding b : layout.uniformBlocks()) {
            if (b.kind() == Kind.DEFAULT_BLOCK) {
                bindings.add(new BlockBinding(b, -1));
                continue;
            }
            bindings.add(new BlockBinding(b, blocks.size()));
            final int[] points = initialUnits(b);
            for (int i = 0; i < points.length; i++) {
                blocks.add(new UniformBlock(b.array() ? b.name() + "[" + i + "]" : b.name(), b.size(), points[i]));
            }
        }
        blockBindings = List.copyOf(bindings);
        uniformBlocks = List.copyOf(blocks);
    }

    private static int[] initialUnits(Binding b) {
        final int[] units = new int[b.count()];
        if (b.explicitBinding() != StageLayout.NO_BINDING) {
            for (int i = 0; i < units.length; i++) {
                units[i] = b.explicitBinding() + i;
            }
        }
        return units;
    }

    void buildLocations(List<StageLayout> layouts, Set<String> bools) {
        final Object2IntOpenHashMap<String> lengths = newLocMap();
        final Set<String> order = new LinkedHashSet<>();
        for (StageProgram stage : stages) {
            for (UboMember member : stage.reflection.uboMembers()) {
                register(lengths, order, member.name(), member.arrayLen());
            }
        }
        for (OpaqueBinding b : resources) {
            if (!b.layout().kind().isStorageBuffer() && b.layout().active()) register(lengths, order, b.layout().glName(), b.layout().count());
        }
        for (String name : order) {
            if (bools.contains(UniformNames.withoutIndices(name))) boolUniforms.add(name);
        }
        final IntArrayList inactive = placeDeclared(layouts, lengths, order);
        for (String name : order) {
            ProgramLinker.ensureLocation(this, name, lengths.getInt(name));
        }

        for (StageProgram stage : stages) {
            stage.uboSize = stage.reflection.uboSize();
            for (UboMember member : stage.reflection.uboMembers()) {
                ProgramLinker.putUboMember(this, stage, nameToLocation.getInt(member.name()), member);
            }
        }
        buildUniformSlotArrays();

        inactiveByLocation = new boolean[uniformSlotCount];
        for (int i = 0; i < inactive.size(); i++) {
            inactiveByLocation[inactive.getInt(i)] = true;
        }
        unitsByLocation = new int[uniformSlotCount][];
        arrayByLocation = new boolean[uniformSlotCount];
        for (OpaqueBinding b : resources) {
            final int base = b.layout().kind().isStorageBuffer() ? -1 : nameToLocation.getInt(b.layout().glName());
            if (base < 0) continue;
            for (int i = 0; i < b.layout().count(); i++) {
                unitsByLocation[base + i] = b.units();
                arrayByLocation[base + i] = b.layout().array();
                locationKind[base + i] = b.layout().kind().isImage() ? LOCATION_KIND_IMAGE : LOCATION_KIND_SAMPLER;
            }
        }
    }

    private static void register(Object2IntOpenHashMap<String> lengths, Set<String> order, String name, int length) {
        lengths.put(name, length);
        order.add(name);
    }

    private IntArrayList placeDeclared(List<StageLayout> layouts, Object2IntOpenHashMap<String> lengths, Set<String> order) {
        final IntArrayList inactive = new IntArrayList();
        final Object2IntOpenHashMap<String> declared = newLocMap();
        for (StageLayout layout : layouts) {
            for (Map.Entry<String, Integer> e : layout.uniformLocations().entrySet()) {
                final int location = e.getValue();
                if (location == ExplicitLayouts.NOT_CONSTANT) throw new LinkRejectedException("The location of uniform '" + e.getKey() + "' is not a constant this backend can evaluate");
                final int other = declared.put(e.getKey(), location);
                if (other >= 0 && other != location) throw new LinkRejectedException("Uniform '" + e.getKey() + "' has layout(location = " + other + ") and layout(location = " + location + ")");
            }
        }
        final String[] owners = new String[MAX_UNIFORM_LOCATIONS];
        int end = 0;
        for (Object2IntOpenHashMap.Entry<String> e : declared.object2IntEntrySet()) {
            int location = e.getIntValue();
            boolean used = false;
            for (String name : order) {
                if (!isOrIsIn(name, e.getKey())) continue;
                used = true;
                final int length = lengths.getInt(name);
                claim(owners, name, location, length);
                nextUniformLocation = location;
                ProgramLinker.ensureLocation(this, name, length);
                location += length;
                end = Math.max(end, location);
            }
            if (used) continue;
            final int length = declaredLength(e.getKey());
            claim(owners, e.getKey(), location, length);
            for (int l = location; l < location + length; l++) {
                inactive.add(l);
            }
            end = Math.max(end, location + length);
        }
        nextUniformLocation = end;
        return inactive;
    }

    private static void claim(String[] owners, String name, int location, int length) {
        if (location + length > owners.length) {
            throw new LinkRejectedException("Uniform '" + name + "' takes " + length + " location(s) from " + location + ", there are " + owners.length);
        }
        for (int l = location; l < location + length; l++) {
            if (owners[l] != null) throw new LinkRejectedException("Uniforms '" + owners[l] + "' and '" + name + "' share location " + l);
            owners[l] = name;
        }
    }

    private int declaredLength(String name) {
        for (OpaqueBinding b : resources) {
            if (b.layout().glName().equals(name)) return b.layout().count();
        }
        return 1;
    }

    private static boolean isOrIsIn(String name, String declared) {
        return name.startsWith(declared) && (name.length() == declared.length() || name.charAt(declared.length()) == '.' || name.charAt(declared.length()) == '[');
    }
}
