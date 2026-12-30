package com.gtnewhorizons.angelica.vulkan.pipeline;

import com.gtnewhorizons.angelica.glsm.ffp.VAOManager;
import com.gtnewhorizons.angelica.glsm.shader.ShaderCacheIO;
import lombok.Getter;
import lombok.experimental.Accessors;
import org.lwjgl.vulkan.VK10;

import java.io.DataOutput;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

@Accessors(fluent = true)
public final class VertexInputLayout {

    static final int MAX_BINDINGS = VAOManager.MAX_BINDINGS;
    public static final int NO_CONSTANTS = -1;
    public static final int CONST_SLOT_BYTES = 16;

    public record Binding(int binding, boolean perInstance) {

        int inputRate() {
            return perInstance ? VK10.VK_VERTEX_INPUT_RATE_INSTANCE : VK10.VK_VERTEX_INPUT_RATE_VERTEX;
        }
    }

    public record Attribute(int location, int binding, int vkFormat, int formatBytes, int offset) {}

    private record Key(List<Binding> bindings, List<Attribute> attributes, int constantMask) {}

    private static final Interner<Key, VertexInputLayout> INTERNED = new Interner<>();

    public final int id;
    private final Key key;
    @Getter private final int constantBinding;
    private final int[] extents = new int[MAX_BINDINGS];

    private VertexInputLayout(int id, Key key, int constantBinding) {
        this.id = id;
        this.key = key;
        this.constantBinding = constantBinding;
        for (Attribute attribute : key.attributes) {
            extents[attribute.binding] = Math.max(extents[attribute.binding], attribute.offset + attribute.formatBytes);
        }
    }

    public static VertexInputLayout of(List<Binding> bindings, List<Attribute> attributes, int constantMask) {
        final int constantBinding = constantMask == 0 ? NO_CONSTANTS : unusedBinding(bindings);
        final List<Binding> allBindings = new ArrayList<>(bindings);
        if (constantMask != 0) allBindings.add(new Binding(constantBinding, false));
        allBindings.sort(Comparator.comparingInt(Binding::binding));
        final List<Attribute> placed = new ArrayList<>(attributes);
        placed.replaceAll(a -> (constantMask >>> a.location & 1) == 0 ? a : new Attribute(a.location, constantBinding, a.vkFormat, a.formatBytes, a.offset));
        placed.sort(Comparator.comparingInt(Attribute::location));
        final Key key = new Key(List.copyOf(allBindings), List.copyOf(placed), constantMask);
        return INTERNED.intern(key, id -> new VertexInputLayout(id, key, constantBinding));
    }

    void write(DataOutput out) throws IOException {
        out.writeInt(key.constantMask);
        out.writeInt(key.bindings.size() - (constantBinding == NO_CONSTANTS ? 0 : 1));
        for (Binding binding : key.bindings) {
            if (binding.binding == constantBinding) continue;
            out.writeInt(binding.binding);
            out.writeBoolean(binding.perInstance);
        }
        out.writeInt(key.attributes.size());
        for (Attribute attribute : key.attributes) {
            out.writeInt(attribute.location);
            out.writeInt(attribute.binding);
            out.writeInt(attribute.vkFormat);
            out.writeInt(attribute.formatBytes);
            out.writeInt(attribute.offset);
        }
    }

    static VertexInputLayout read(ByteBuffer in) {
        final int constantMask = in.getInt();
        final int bindingCount = ShaderCacheIO.readCount(in);
        final List<Binding> bindings = new ArrayList<>(bindingCount);
        for (int i = 0; i < bindingCount; i++) {
            bindings.add(new Binding(in.getInt(), in.get() != 0));
        }
        final int attributeCount = ShaderCacheIO.readCount(in);
        final List<Attribute> attributes = new ArrayList<>(attributeCount);
        for (int i = 0; i < attributeCount; i++) {
            attributes.add(new Attribute(in.getInt(), in.getInt(), in.getInt(), in.getInt(), in.getInt()));
        }
        return of(bindings, attributes, constantMask);
    }

    private static int unusedBinding(List<Binding> bindings) {
        int unused = (1 << MAX_BINDINGS) - 1;
        for (Binding binding : bindings) {
            unused &= ~(1 << binding.binding);
        }
        if (unused == 0) throw new IllegalArgumentException("Constant attributes, but all " + MAX_BINDINGS + " bindings are listed: list only those that attributes read");
        return Integer.SIZE - 1 - Integer.numberOfLeadingZeros(unused);
    }

    public List<Binding> bindings() {
        return key.bindings;
    }

    public List<Attribute> attributes() {
        return key.attributes;
    }

    public int constantMask() {
        return key.constantMask;
    }

    int extent(int binding) {
        return extents[binding];
    }
}
