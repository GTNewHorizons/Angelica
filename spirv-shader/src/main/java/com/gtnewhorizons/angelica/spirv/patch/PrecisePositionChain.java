package com.gtnewhorizons.angelica.spirv.patch;

import com.gtnewhorizons.angelica.glsm.shader.SpirvCompiler;
import it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.ints.IntArrayList;
import org.lwjgl.util.spvc.Spv;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.IntBuffer;
import java.util.Arrays;
import java.util.BitSet;

import static org.lwjgl.system.MemoryUtil.memAlloc;
import static org.lwjgl.system.MemoryUtil.memFree;

public final class PrecisePositionChain {

    private static final int HEADER_WORDS = 5;
    private static final int DECORATE_WORDS = 3;
    private static final String GLSL_STD_450 = "GLSL.std.450";

    private PrecisePositionChain() {}

    // Must run before the binding remap and reflection: reflection records word offsets that later patches write through.
    public static SpirvCompiler.Result chainPosition(SpirvCompiler.Result r, boolean positionChain) {
        return positionChain && r.spirv() != null ? new SpirvCompiler.Result(apply(r.spirv()), r.error(), r.dumpPath()) : r;
    }

    public static ByteBuffer apply(ByteBuffer spirv) {
        final IntBuffer words = spirv.slice().order(ByteOrder.nativeOrder()).asIntBuffer();
        if (words.limit() < HEADER_WORDS || words.get(0) != Spv.SpvMagicNumber) throw new IllegalArgumentException("not a SPIR-V module");
        final Module module = new Module(words);
        final IntArrayList marks = module.walk();
        if (marks.isEmpty()) return spirv;

        final ByteBuffer out = memAlloc((words.limit() + marks.size() * DECORATE_WORDS) * Integer.BYTES);
        final IntBuffer o = out.slice().order(ByteOrder.nativeOrder()).asIntBuffer();
        o.put(words.duplicate().limit(module.insertAt));
        for (int i = 0; i < marks.size(); i++) {
            o.put((DECORATE_WORDS << Spv.SpvWordCountShift) | Spv.SpvOpDecorate).put(marks.getInt(i)).put(Spv.SpvDecorationNoContraction);
        }
        o.put(words.duplicate().position(module.insertAt));
        memFree(spirv);
        return out;
    }

    private static final class Function {
        final IntArrayList params = new IntArrayList();
        final IntArrayList returns = new IntArrayList();
    }

    private static final class Module {
        final IntBuffer words;
        final int bound;
        final int[] def;
        final int[] parent;
        final BitSet decorated = new BitSet();
        final Int2ObjectOpenHashMap<Function> functions = new Int2ObjectOpenHashMap<>();
        final IntArrayList calls = new IntArrayList();
        final IntArrayList chains = new IntArrayList();
        final IntArrayList copyObjects = new IntArrayList();
        final IntArrayList storePointers = new IntArrayList();
        final IntArrayList storeObjects = new IntArrayList();
        final IntArrayList copyTargets = new IntArrayList();
        final IntArrayList copySources = new IntArrayList();
        final IntArrayList positionVariables = new IntArrayList();
        int glslStd450 = -1;
        int positionStruct = -1;
        int positionMember = -1;
        int insertAt = -1;
        int positionRoot = -1;
        Int2ObjectOpenHashMap<IntArrayList> storesByRoot;
        Int2ObjectOpenHashMap<IntArrayList> copiesByRoot;

        Module(IntBuffer words) {
            this.words = words;
            this.bound = words.get(3);
            this.def = new int[bound];
            this.parent = new int[bound];
            Arrays.fill(def, -1);
            for (int i = 0; i < bound; i++) parent[i] = i;
            index();
            link();
        }

        private void index() {
            final int end = words.limit();
            Function current = null;
            int off = HEADER_WORDS;
            while (off < end) {
                final int word0 = words.get(off);
                final int op = word0 & Spv.SpvOpCodeMask;
                final int len = word0 >>> Spv.SpvWordCountShift;
                if (len == 0 || off + len > end) throw new IllegalArgumentException("malformed SPIR-V instruction at word " + off);
                if (insertAt < 0 && !isPreamble(op)) insertAt = off;
                switch (op) {
                    case Spv.SpvOpExtInstImport -> {
                        if (GLSL_STD_450.equals(literalString(off + 2, off + len))) glslStd450 = words.get(off + 1);
                    }
                    case Spv.SpvOpDecorate -> {
                        final int decoration = words.get(off + 2);
                        if (decoration == Spv.SpvDecorationNoContraction) decorated.set(words.get(off + 1));
                        else if (decoration == Spv.SpvDecorationBuiltIn && len > 3 && words.get(off + 3) == Spv.SpvBuiltInPosition) positionVariables.add(words.get(off + 1));
                    }
                    case Spv.SpvOpMemberDecorate -> {
                        if (len > 4 && words.get(off + 3) == Spv.SpvDecorationBuiltIn && words.get(off + 4) == Spv.SpvBuiltInPosition) {
                            positionStruct = words.get(off + 1);
                            positionMember = words.get(off + 2);
                        }
                    }
                    case Spv.SpvOpTypePointer -> define(words.get(off + 1), off);
                    case Spv.SpvOpFunction -> {
                        current = new Function();
                        functions.put(words.get(off + 2), current);
                    }
                    case Spv.SpvOpFunctionParameter -> {
                        define(words.get(off + 2), off);
                        if (current != null) current.params.add(words.get(off + 2));
                    }
                    case Spv.SpvOpReturnValue -> {
                        if (current != null) current.returns.add(words.get(off + 1));
                    }
                    case Spv.SpvOpFunctionEnd -> current = null;
                    case Spv.SpvOpVariable -> {
                        define(words.get(off + 2), off);
                        if (len > 4) addStore(words.get(off + 2), words.get(off + 4));
                    }
                    case Spv.SpvOpStore -> addStore(words.get(off + 1), words.get(off + 2));
                    case Spv.SpvOpCopyMemory -> {
                        copyTargets.add(words.get(off + 1));
                        copySources.add(words.get(off + 2));
                    }
                    case Spv.SpvOpAccessChain, Spv.SpvOpInBoundsAccessChain -> {
                        define(words.get(off + 2), off);
                        chains.add(off);
                    }
                    case Spv.SpvOpCopyObject -> {
                        define(words.get(off + 2), off);
                        copyObjects.add(off);
                    }
                    case Spv.SpvOpFunctionCall -> {
                        define(words.get(off + 2), off);
                        calls.add(off);
                    }
                    case Spv.SpvOpConstant, Spv.SpvOpLoad -> define(words.get(off + 2), off);
                    default -> {
                        if (isFloatArithmetic(op) || isIdOperandOp(op) || isLiteralCarryingOp(op)) define(words.get(off + 2), off);
                    }
                }
                off += len;
            }
            if (insertAt < 0) insertAt = end;
        }

        private void link() {
            int position = -1;
            for (int i = 0; i < positionVariables.size(); i++) position = join(position, positionVariables.getInt(i));
            for (int i = 0; i < chains.size(); i++) {
                final int off = chains.getInt(i);
                final int result = words.get(off + 2);
                final int base = words.get(off + 3);
                final int len = words.get(off) >>> Spv.SpvWordCountShift;
                if (len > 4 && isPositionBlock(base) && isConstant(words.get(off + 4), positionMember)) position = join(position, result);
                else union(result, base);
            }
            for (int i = 0; i < copyObjects.size(); i++) {
                final int off = copyObjects.getInt(i);
                union(words.get(off + 2), words.get(off + 3));
            }
            for (int i = 0; i < calls.size(); i++) {
                final int off = calls.getInt(i);
                final Function callee = functions.get(words.get(off + 3));
                if (callee == null) continue;
                final int args = (words.get(off) >>> Spv.SpvWordCountShift) - 4;
                final int n = Math.min(args, callee.params.size());
                for (int k = 0; k < n; k++) union(words.get(off + 4 + k), callee.params.getInt(k));
            }
            storesByRoot = group(storePointers, storeObjects);
            copiesByRoot = group(copyTargets, copySources);
            positionRoot = position < 0 ? -1 : find(position);
        }

        IntArrayList walk() {
            final IntArrayList marks = new IntArrayList();
            if (positionRoot < 0) return marks;
            final BitSet seen = new BitSet(bound);
            final BitSet seenClass = new BitSet(bound);
            final IntArrayList stack = new IntArrayList();
            visitClass(positionRoot, seenClass, stack);
            while (!stack.isEmpty()) {
                final int v = stack.popInt();
                if (v <= 0 || v >= bound || seen.get(v)) continue;
                seen.set(v);
                final int off = def[v];
                if (off < 0) continue;
                final int op = words.get(off) & Spv.SpvOpCodeMask;
                final int len = words.get(off) >>> Spv.SpvWordCountShift;
                if (isFloatArithmetic(op)) {
                    if (!decorated.get(v)) marks.add(v);
                    pushRange(stack, off + 3, off + len);
                } else if (isIdOperandOp(op)) {
                    pushRange(stack, off + 3, off + len);
                } else {
                    switch (op) {
                        case Spv.SpvOpCompositeExtract -> stack.add(words.get(off + 3));
                        case Spv.SpvOpCompositeInsert, Spv.SpvOpVectorShuffle -> pushRange(stack, off + 3, off + 5);
                        case Spv.SpvOpExtInst -> {
                            if (words.get(off + 3) == glslStd450) pushRange(stack, off + 5, off + len);
                        }
                        case Spv.SpvOpPhi -> {
                            for (int i = off + 3; i < off + len; i += 2) stack.add(words.get(i));
                        }
                        case Spv.SpvOpLoad -> visitClass(find(words.get(off + 3)), seenClass, stack);
                        case Spv.SpvOpFunctionCall -> {
                            final Function callee = functions.get(words.get(off + 3));
                            if (callee != null) stack.addAll(callee.returns);
                        }
                    }
                }
            }
            return marks;
        }

        private void visitClass(int root, BitSet seenClass, IntArrayList stack) {
            if (seenClass.get(root)) return;
            seenClass.set(root);
            final IntArrayList objects = storesByRoot.get(root);
            if (objects != null) stack.addAll(objects);
            final IntArrayList sources = copiesByRoot.get(root);
            if (sources != null) {
                for (int i = 0; i < sources.size(); i++) visitClass(find(sources.getInt(i)), seenClass, stack);
            }
        }

        private void pushRange(IntArrayList stack, int from, int to) {
            for (int i = from; i < to; i++) stack.add(words.get(i));
        }

        private void define(int id, int off) {
            if (id > 0 && id < bound) def[id] = off;
        }

        private void addStore(int pointer, int object) {
            storePointers.add(pointer);
            storeObjects.add(object);
        }

        private Int2ObjectOpenHashMap<IntArrayList> group(IntArrayList keys, IntArrayList values) {
            final Int2ObjectOpenHashMap<IntArrayList> byRoot = new Int2ObjectOpenHashMap<>();
            for (int i = 0; i < keys.size(); i++) {
                final int key = keys.getInt(i);
                if (key <= 0 || key >= bound) continue;
                byRoot.computeIfAbsent(find(key), k -> new IntArrayList()).add(values.getInt(i));
            }
            return byRoot;
        }

        private boolean isPositionBlock(int base) {
            if (positionStruct < 0 || !definedAs(base, Spv.SpvOpVariable)) return false;
            final int type = words.get(def[base] + 1);
            return definedAs(type, Spv.SpvOpTypePointer) && words.get(def[type] + 3) == positionStruct;
        }

        private boolean isConstant(int id, int value) {
            return definedAs(id, Spv.SpvOpConstant) && words.get(def[id] + 3) == value;
        }

        private boolean definedAs(int id, int op) {
            return id > 0 && id < bound && def[id] >= 0 && (words.get(def[id]) & Spv.SpvOpCodeMask) == op;
        }

        private int join(int rep, int id) {
            if (id <= 0 || id >= bound) return rep;
            if (rep < 0) return id;
            union(rep, id);
            return rep;
        }

        private int find(int id) {
            if (id <= 0 || id >= bound) return 0;
            while (parent[id] != id) {
                parent[id] = parent[parent[id]];
                id = parent[id];
            }
            return id;
        }

        private void union(int a, int b) {
            final int ra = find(a);
            final int rb = find(b);
            if (ra != 0 && rb != 0 && ra != rb) parent[ra] = rb;
        }

        private String literalString(int from, int to) {
            final StringBuilder sb = new StringBuilder();
            for (int i = from; i < to; i++) {
                final int w = words.get(i);
                for (int shift = 0; shift < 32; shift += 8) {
                    final int c = (w >>> shift) & 0xFF;
                    if (c == 0) return sb.toString();
                    sb.append((char) c);
                }
            }
            return sb.toString();
        }
    }

    private static boolean isPreamble(int op) {
        return switch (op) {
            case Spv.SpvOpCapability, Spv.SpvOpExtension, Spv.SpvOpExtInstImport, Spv.SpvOpMemoryModel, Spv.SpvOpEntryPoint, Spv.SpvOpExecutionMode, Spv.SpvOpExecutionModeId,
                Spv.SpvOpString, Spv.SpvOpSourceExtension, Spv.SpvOpSource, Spv.SpvOpSourceContinued, Spv.SpvOpName, Spv.SpvOpMemberName, Spv.SpvOpModuleProcessed,
                Spv.SpvOpDecorate, Spv.SpvOpMemberDecorate, Spv.SpvOpDecorationGroup, Spv.SpvOpGroupDecorate, Spv.SpvOpGroupMemberDecorate, Spv.SpvOpDecorateId,
                Spv.SpvOpDecorateString, Spv.SpvOpMemberDecorateString -> true;
            default -> false;
        };
    }

    private static boolean isFloatArithmetic(int op) {
        return switch (op) {
            case Spv.SpvOpFNegate, Spv.SpvOpFAdd, Spv.SpvOpFSub, Spv.SpvOpFMul, Spv.SpvOpFDiv, Spv.SpvOpFRem, Spv.SpvOpFMod, Spv.SpvOpVectorTimesScalar, Spv.SpvOpMatrixTimesScalar,
                Spv.SpvOpVectorTimesMatrix, Spv.SpvOpMatrixTimesVector, Spv.SpvOpMatrixTimesMatrix, Spv.SpvOpOuterProduct, Spv.SpvOpDot -> true;
            default -> false;
        };
    }

    private static boolean isIdOperandOp(int op) {
        return switch (op) {
            case Spv.SpvOpConvertFToS, Spv.SpvOpConvertFToU, Spv.SpvOpConvertSToF, Spv.SpvOpConvertUToF, Spv.SpvOpFConvert, Spv.SpvOpSConvert, Spv.SpvOpUConvert, Spv.SpvOpBitcast,
                Spv.SpvOpCompositeConstruct, Spv.SpvOpCopyObject, Spv.SpvOpSelect, Spv.SpvOpTranspose, Spv.SpvOpIAdd, Spv.SpvOpISub, Spv.SpvOpIMul, Spv.SpvOpSDiv, Spv.SpvOpUDiv,
                Spv.SpvOpSRem, Spv.SpvOpSMod, Spv.SpvOpUMod, Spv.SpvOpSNegate, Spv.SpvOpVectorExtractDynamic -> true;
            default -> false;
        };
    }

    private static boolean isLiteralCarryingOp(int op) {
        return op == Spv.SpvOpCompositeExtract || op == Spv.SpvOpCompositeInsert || op == Spv.SpvOpVectorShuffle || op == Spv.SpvOpExtInst || op == Spv.SpvOpPhi;
    }
}
