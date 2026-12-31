package com.gtnewhorizons.angelica.vulkan.shader;

import com.gtnewhorizons.angelica.glsm.shader.ShaderType;
import com.gtnewhorizons.angelica.spirv.reflect.StageVariable;
import com.gtnewhorizons.angelica.vulkan.shader.StageLayout.Varying;
import org.jetbrains.annotations.Nullable;
import org.lwjgl.util.spvc.Spvc;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;

record InterfaceVariable(String name, int location, int component, int index, int count, int vecSize, int baseType, int binaryOffset, boolean located, boolean active, int signature) {

    static final int UNPLACED = -1;

    record Placed(int location, int component) {}

    static List<InterfaceVariable> of(List<StageVariable> variables, List<Varying> varyings) {
        final List<InterfaceVariable> out = new ArrayList<>(variables.size());
        for (StageVariable v : variables) {
            if (v.binaryOffset() == StageVariable.NO_BINARY_OFFSET) continue;
            for (Varying y : varyings) {
                if (!y.name().equals(v.name())) continue;
                out.add(new InterfaceVariable(v.name(), v.location(), y.component(), y.index(), v.locationCount(), v.vecSize(), v.baseType(), v.binaryOffset(), y.located(), y.active(), y.signature()));
                break;
            }
        }
        return out;
    }

    InterfaceVariable at(int newLocation) {
        return new InterfaceVariable(name, newLocation, component, index, count, vecSize, baseType, binaryOffset, located, active, signature);
    }

    static InterfaceVariable[] owners(int limit, List<Varying> outputs, String what) {
        final InterfaceVariable[] owners = new InterfaceVariable[limit];
        for (Varying y : outputs) {
            if (y.memberLocations() == 0L) continue;
            final int end = Long.SIZE - Long.numberOfLeadingZeros(y.memberLocations());
            if (end > limit) throw new LinkRejectedException(what + " '" + y.name() + "' has a member at location " + (end - 1) + ", there are " + limit);
            final InterfaceVariable block = new InterfaceVariable(y.name(), 0, 0, 0, 0, 0, Spvc.SPVC_BASETYPE_STRUCT, StageVariable.NO_BINARY_OFFSET, true, true, y.signature());
            for (int l = 0; l < end; l++) {
                if ((y.memberLocations() >>> l & 1L) != 0L) owners[l] = block;
            }
        }
        return owners;
    }

    private int end() {
        return location + count;
    }

    private String type() {
        final String scalar = switch (baseType) {
            case Spvc.SPVC_BASETYPE_FP32 -> "float";
            case Spvc.SPVC_BASETYPE_INT32 -> "int";
            case Spvc.SPVC_BASETYPE_UINT32 -> "uint";
            case Spvc.SPVC_BASETYPE_FP64 -> "double";
            case Spvc.SPVC_BASETYPE_STRUCT -> "a structure or block";
            default -> "SPIRV-Cross type " + baseType;
        };
        return scalar + (vecSize > 1 ? " x " + vecSize : "") + (count > 1 ? " in " + count + " locations" : "");
    }

    private boolean overlaps(InterfaceVariable o) {
        return location < o.end() && o.location < end() && component < o.component + o.vecSize && o.component < component + vecSize;
    }

    private boolean covers(InterfaceVariable in) {
        return baseType == in.baseType && signature == in.signature && location <= in.location && in.end() <= end() && component <= in.component && in.component + in.vecSize <= component + vecSize;
    }

    @Nullable Placed fedBy(List<InterfaceVariable> outputs, ShaderType producer, ShaderType consumer) {
        for (InterfaceVariable out : outputs) {
            if (!located || !out.located || !overlaps(out)) continue;
            if (out.covers(this)) return new Placed(location, component);
            return rejectType(out, producer, consumer);
        }
        for (InterfaceVariable out : outputs) {
            if (!name.equals(out.name) || located && out.located) continue;
            if (baseType == out.baseType && signature == out.signature && count == out.count && vecSize <= out.vecSize) return new Placed(out.location, out.component);
            return rejectType(out, producer, consumer);
        }
        return null;
    }

    private @Nullable Placed rejectType(InterfaceVariable out, ShaderType producer, ShaderType consumer) {
        if (!active) return null;
        throw new LinkRejectedException("The " + StageLayout.stageName(consumer) + " shader reads '" + name + "' as " + type() + ", the " + StageLayout.stageName(producer)
            + " shader writes '" + out.name + "' as " + out.type() + (signature == out.signature ? "" : " with other members"));
    }

    static int[] place(List<InterfaceVariable> variables, int[] wanted, InterfaceVariable[] owners, String what, boolean unusedMayBeDropped) {
        final int limit = owners.length;
        final int[] result = new int[wanted.length];
        Arrays.fill(result, UNPLACED);
        final List<Integer> free = new ArrayList<>();
        for (boolean active : new boolean[] {true, false}) {
            for (int i = 0; i < wanted.length; i++) {
                final InterfaceVariable v = variables.get(i);
                if (v.active != active) continue;
                if (wanted[i] == UNPLACED || !claim(v, wanted[i], owners, what)) free.add(i);
                else result[i] = wanted[i];
            }
        }
        final Comparator<Integer> largeFirst = Comparator.<Integer>comparingInt(i -> -variables.get(i).count).thenComparingInt(i -> variables.get(i).location);
        free.sort(unusedMayBeDropped ? Comparator.<Integer, Boolean>comparing(i -> !variables.get(i).active).thenComparing(largeFirst) : largeFirst);
        for (int i : free) {
            final InterfaceVariable v = variables.get(i);
            int at = 0;
            while (at + v.count <= limit && !isFree(owners, at, v.count)) {
                at++;
            }
            if (at + v.count > limit) {
                if (unusedMayBeDropped && !v.active) continue;
                throw new LinkRejectedException(what + " '" + v.name + "' needs " + v.count + " location(s), none of the " + limit + " are left for it");
            }
            Arrays.fill(owners, at, at + v.count, v);
            result[i] = at;
        }
        return result;
    }

    private static boolean claim(InterfaceVariable v, int at, InterfaceVariable[] owners, String what) {
        if (at + v.count > owners.length) {
            if (!v.active) return false;
            throw new LinkRejectedException(what + " '" + v.name + "' takes " + v.count + " location(s) from " + at + ", there are " + owners.length);
        }
        for (int l = at; l < at + v.count; l++) {
            final InterfaceVariable owner = owners[l];
            if (owner == null || owner.located && v.located) continue;
            if (!v.active) return false;
            throw new LinkRejectedException(what + " '" + v.name + "' and '" + owner.name + "' share location " + l);
        }
        Arrays.fill(owners, at, at + v.count, v);
        return true;
    }

    private static boolean isFree(InterfaceVariable[] owners, int at, int count) {
        for (int l = at; l < at + count; l++) {
            if (owners[l] != null) return false;
        }
        return true;
    }
}
