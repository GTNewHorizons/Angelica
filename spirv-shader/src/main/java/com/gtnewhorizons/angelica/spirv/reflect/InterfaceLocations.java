package com.gtnewhorizons.angelica.spirv.reflect;

import com.gtnewhorizons.angelica.glsm.shader.ShaderType;
import com.gtnewhorizons.angelica.spirv.util.SpirvWords;
import it.unimi.dsi.fastutil.ints.Int2IntOpenHashMap;
import it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap;
import org.lwjgl.util.spvc.Spv;

import java.nio.ByteBuffer;
import java.nio.IntBuffer;
import java.util.Arrays;

public final class InterfaceLocations {

    private static final int DOUBLE_WIDTH = 64;
    private static final int NO_LOCATION = -1;
    private static final int MAX_ID_BOUND = 4_194_303;

    private final Int2IntOpenHashMap inputs = newCountMap();
    private final Int2IntOpenHashMap outputs = newCountMap();
    private boolean flatInputs;

    private InterfaceLocations() {}

    public boolean hasFlatInputs() {
        return flatInputs;
    }

    public int inputCount(int location) {
        return inputs.get(location);
    }

    public int outputCount(int location) {
        return outputs.get(location);
    }

    public static InterfaceLocations scan(ByteBuffer spirv, ShaderType stage) {
        final InterfaceLocations out = new InterfaceLocations();
        final IntBuffer w = spirv.asIntBuffer();
        if (w.limit() <= SpirvWords.HEADER_WORDS) return out;
        final int bound = w.get(SpirvWords.BOUND_WORD);
        if (bound <= 0 || bound > MAX_ID_BOUND) throw new IllegalArgumentException("SPIR-V id bound " + bound + " is outside 1.." + MAX_ID_BOUND);
        final int[] op = new int[bound];
        final int[] first = new int[bound];
        final int[] second = new int[bound];
        final int[] location = new int[bound];
        Arrays.fill(location, NO_LOCATION);
        final boolean[] patch = new boolean[bound];
        final boolean[] flat = new boolean[bound];
        final boolean[] flatMember = new boolean[bound];
        final Int2ObjectOpenHashMap<int[]> structMembers = new Int2ObjectOpenHashMap<>();
        final Int2IntOpenHashMap variableStorage = new Int2IntOpenHashMap();
        final Int2IntOpenHashMap variableType = new Int2IntOpenHashMap();

        for (int i = SpirvWords.HEADER_WORDS; i < w.limit(); i = SpirvWords.next(w, i)) {
            final int opcode = SpirvWords.opcode(w, i);
            switch (opcode) {
                case Spv.SpvOpTypeInt, Spv.SpvOpTypeFloat -> define(op, first, second, w.get(i + 1), opcode, w.get(i + 2), 0);
                case Spv.SpvOpTypeVector, Spv.SpvOpTypeMatrix, Spv.SpvOpTypeArray, Spv.SpvOpTypePointer ->
                    define(op, first, second, w.get(i + 1), opcode, w.get(i + 2), w.get(i + 3));
                case Spv.SpvOpTypeStruct -> {
                    final int[] members = new int[SpirvWords.length(w.get(i)) - 2];
                    for (int m = 0; m < members.length; m++) members[m] = w.get(i + 2 + m);
                    structMembers.put(w.get(i + 1), members);
                    define(op, first, second, w.get(i + 1), opcode, 0, 0);
                }
                case Spv.SpvOpConstant -> define(op, first, second, w.get(i + 2), opcode, w.get(i + 3), 0);
                case Spv.SpvOpVariable -> {
                    variableType.put(w.get(i + 2), w.get(i + 1));
                    variableStorage.put(w.get(i + 2), w.get(i + 3));
                }
                case Spv.SpvOpDecorate -> {
                    final int target = w.get(i + 1);
                    final int decoration = w.get(i + 2);
                    if (target >= bound) break;
                    if (decoration == Spv.SpvDecorationLocation) location[target] = w.get(i + 3);
                    else if (decoration == Spv.SpvDecorationPatch) patch[target] = true;
                    else if (decoration == Spv.SpvDecorationFlat) flat[target] = true;
                }
                case Spv.SpvOpMemberDecorate -> {
                    final int target = w.get(i + 1);
                    if (target < bound && w.get(i + 3) == Spv.SpvDecorationFlat) flatMember[target] = true;
                }
                default -> {}
            }
        }

        for (var it = variableStorage.int2IntEntrySet().fastIterator(); it.hasNext(); ) {
            final var e = it.next();
            final int id = e.getIntKey();
            final int storage = e.getIntValue();
            final int pointer = variableType.get(id);
            if (storage == Spv.SpvStorageClassInput) {
                final int pointee = op[pointer] == Spv.SpvOpTypePointer ? second[pointer] : pointer;
                final int block = op[pointee] == Spv.SpvOpTypeArray ? first[pointee] : pointee;
                if (flatMember[block] && op[block] == Spv.SpvOpTypeStruct) out.flatInputs = true;
            }
            if (location[id] == NO_LOCATION) continue;
            final boolean input = storage == Spv.SpvStorageClassInput;
            if (!input && storage != Spv.SpvStorageClassOutput) continue;
            if (input && flat[id]) out.flatInputs = true;
            int type = op[pointer] == Spv.SpvOpTypePointer ? second[pointer] : pointer;
            if (!patch[id] && arrayedPerVertex(stage, input) && op[type] == Spv.SpvOpTypeArray) type = first[type];
            final int count = locationsOf(type, op, first, second, structMembers);
            final Int2IntOpenHashMap target = input ? out.inputs : out.outputs;
            target.put(location[id], Math.max(target.get(location[id]), count));
        }
        return out;
    }

    private static boolean arrayedPerVertex(ShaderType stage, boolean input) {
        return switch (stage) {
            case TESSELATION_CONTROL -> true;
            case TESSELATION_EVAL, GEOMETRY -> input;
            default -> false;
        };
    }

    private static int locationsOf(int type, int[] op, int[] first, int[] second, Int2ObjectOpenHashMap<int[]> structMembers) {
        return switch (op[type]) {
            case Spv.SpvOpTypeVector -> {
                final int component = first[type];
                yield first[component] == DOUBLE_WIDTH && second[type] > 2 ? 2 : 1;
            }
            case Spv.SpvOpTypeMatrix -> second[type] * locationsOf(first[type], op, first, second, structMembers);
            case Spv.SpvOpTypeArray -> {
                final int length = second[type];
                yield (op[length] == Spv.SpvOpConstant ? first[length] : 1) * locationsOf(first[type], op, first, second, structMembers);
            }
            case Spv.SpvOpTypeStruct -> {
                int sum = 0;
                for (int member : structMembers.get(type)) sum += locationsOf(member, op, first, second, structMembers);
                yield sum;
            }
            default -> 1;
        };
    }

    private static void define(int[] op, int[] first, int[] second, int id, int opcode, int a, int b) {
        op[id] = opcode;
        first[id] = a;
        second[id] = b;
    }

    private static Int2IntOpenHashMap newCountMap() {
        final Int2IntOpenHashMap m = new Int2IntOpenHashMap();
        m.defaultReturnValue(1);
        return m;
    }
}
