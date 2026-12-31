package com.gtnewhorizons.angelica.spirv.patch;

import com.gtnewhorizons.angelica.spirv.link.BindingAssignment;
import com.gtnewhorizons.angelica.spirv.link.BindingPolicy;
import com.gtnewhorizons.angelica.spirv.reflect.SpirvReflector;
import com.gtnewhorizons.angelica.spirv.reflect.StageReflection;
import com.gtnewhorizons.angelica.spirv.reflect.StageVariable;
import com.gtnewhorizons.angelica.spirv.util.SpirvWords;
import it.unimi.dsi.fastutil.ints.Int2IntOpenHashMap;
import it.unimi.dsi.fastutil.ints.IntIterator;
import it.unimi.dsi.fastutil.ints.IntOpenHashSet;
import it.unimi.dsi.fastutil.objects.Object2IntOpenHashMap;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.lwjgl.util.spvc.Spv;

import java.nio.ByteBuffer;
import java.nio.IntBuffer;
import java.util.Arrays;
import java.util.BitSet;
import java.util.List;

public final class SpirvPatcher {

    private static final Logger LOG = LogManager.getLogger("Angelica-SPIRV");

    private static final int NO_LOCATION = Integer.MIN_VALUE;

    private SpirvPatcher() {}

    public static <M> M remap(ByteBuffer spirv, BindingPolicy<M> policy, int glShaderType) {
        keepFunctionSignaturesInNames(spirv.asIntBuffer());
        final BindingAssignment<M> assignment = SpirvReflector.withSpvc(spirv, null,
            (compiler, resources, stack) -> policy.assign(compiler, resources, stack, glShaderType));
        if (assignment == null) return policy.emptyMap();
        if (!assignment.newSet().isEmpty()) {
            patchBindings(spirv, assignment.newSet(), assignment.newBinding());
        }
        return assignment.map();
    }

    /** Lowers the limit of {@code spirv}. */
    public static void dropForbiddenLocations(ByteBuffer spirv) {
        final IntBuffer words = spirv.asIntBuffer();
        final IntOpenHashSet located = new IntOpenHashSet();
        final Int2IntOpenHashMap pointees = new Int2IntOpenHashMap();
        final IntOpenHashSet variables = new IntOpenHashSet();
        for (int i = SpirvWords.HEADER_WORDS; i < words.limit(); i = SpirvWords.next(words, i)) {
            switch (SpirvWords.opcode(words, i)) {
                case Spv.SpvOpMemberDecorate -> {
                    if (words.get(i + 3) == Spv.SpvDecorationLocation) located.add(words.get(i + 1));
                }
                case Spv.SpvOpTypeArray -> pointees.put(words.get(i + 1), words.get(i + 2));
                case Spv.SpvOpTypePointer -> pointees.put(words.get(i + 1), words.get(i + 3));
                case Spv.SpvOpVariable -> {
                    int type = words.get(i + 1);
                    while (pointees.containsKey(type)) type = pointees.get(type);
                    if (words.get(i + 3) == Spv.SpvStorageClassUniformConstant || located.contains(type)) variables.add(words.get(i + 2));
                }
                default -> {}
            }
        }
        int end = SpirvWords.HEADER_WORDS;
        for (int i = SpirvWords.HEADER_WORDS, next; i < words.limit(); i = next) {
            next = SpirvWords.next(words, i);
            if (SpirvWords.opcode(words, i) == Spv.SpvOpDecorate && words.get(i + 2) == Spv.SpvDecorationLocation && variables.contains(words.get(i + 1))) continue;
            for (int w = i; w < next; w++) words.put(end++, words.get(w));
        }
        spirv.limit(end * Integer.BYTES);
    }

    // SPIRV-Cross cuts a name at '(' and, for Metal (MoltenVK included), lets a function called bias or level hide the sample option
    private static void keepFunctionSignaturesInNames(IntBuffer words) {
        for (int i = SpirvWords.HEADER_WORDS; i < words.limit(); i = SpirvWords.next(words, i)) {
            if (SpirvWords.opcode(words, i) != Spv.SpvOpName) continue;
            for (int w = i + 2; w < SpirvWords.next(words, i); w++) {
                int chars = words.get(w);
                for (int shift = 0; shift < Integer.SIZE; shift += Byte.SIZE) {
                    if ((chars >>> shift & 0xFF) == '(') chars ^= ('(' ^ '_') << shift;
                }
                words.put(w, chars);
            }
        }
    }

    public static void patchBindings(ByteBuffer spirv, Int2IntOpenHashMap idToNewSet, Int2IntOpenHashMap idToNewBinding) {
        final IntBuffer words = spirv.asIntBuffer();
        for (int i = SpirvWords.HEADER_WORDS; i < words.limit(); i = SpirvWords.next(words, i)) {
            if (SpirvWords.opcode(words, i) == Spv.SpvOpDecorate && SpirvWords.length(words.get(i)) >= 4) {
                final int targetId = words.get(i + 1);
                final int decoration = words.get(i + 2);
                if (decoration == Spv.SpvDecorationBinding && idToNewBinding.containsKey(targetId)) {
                    words.put(i + 3, idToNewBinding.get(targetId));
                } else if (decoration == Spv.SpvDecorationDescriptorSet && idToNewSet.containsKey(targetId)) {
                    words.put(i + 3, idToNewSet.get(targetId));
                }
            }
        }
    }

    public static void applyVaryingMatch(ByteBuffer consumerSpirv, StageReflection producer, StageReflection consumer) {
        if (producer.outputs().isEmpty() || consumer.inputs().isEmpty() || consumerSpirv == null) return;
        final Object2IntOpenHashMap<String> producerLocs = newLocationMap(producer.outputs().size());
        final Object2IntOpenHashMap<String> producerPatchLocs = newLocationMap(producer.outputs().size());
        int usedEnd = 0;
        for (StageVariable o : producer.outputs()) {
            (o.patch() ? producerPatchLocs : producerLocs).put(o.name(), o.location());
            usedEnd = Math.max(usedEnd, o.location() + o.locationCount());
        }
        final List<StageVariable> inputs = consumer.inputs();
        final int count = inputs.size();
        final int[] finalLoc = new int[count];
        final BitSet matched = new BitSet();
        for (int i = 0; i < count; i++) {
            final StageVariable in = inputs.get(i);
            finalLoc[i] = (in.patch() ? producerPatchLocs : producerLocs).getInt(in.name());
            if (finalLoc[i] != NO_LOCATION) {
                matched.set(finalLoc[i], finalLoc[i] + in.locationCount());
                usedEnd = Math.max(usedEnd, finalLoc[i] + in.locationCount());
            }
            usedEnd = Math.max(usedEnd, in.location() + in.locationCount());
        }
        int nextFree = usedEnd;
        for (int i = 0; i < count; i++) {
            if (finalLoc[i] != NO_LOCATION) continue;
            final StageVariable in = inputs.get(i);
            final int next = matched.nextSetBit(in.location());
            if (next >= 0 && next < in.location() + in.locationCount()) {
                finalLoc[i] = nextFree;
                nextFree += in.locationCount();
            } else {
                finalLoc[i] = in.location();
            }
        }
        final IntBuffer buf = consumerSpirv.asIntBuffer();
        for (int i = 0; i < count; i++) {
            final StageVariable in = inputs.get(i);
            if (finalLoc[i] == in.location()) continue;
            if (buf.get(in.binaryOffset()) != in.location()) {
                LOG.error("applyVaryingMatch: SPIR-V binary offset sanity check failed for '{}' (expected {}, got {})", in.name(), in.location(), buf.get(in.binaryOffset()));
                continue;
            }
            buf.put(in.binaryOffset(), finalLoc[i]);
        }
    }

    private static Object2IntOpenHashMap<String> newLocationMap(int expected) {
        final Object2IntOpenHashMap<String> m = new Object2IntOpenHashMap<>(expected);
        m.defaultReturnValue(NO_LOCATION);
        return m;
    }

    public static int patchAttribLocations(ByteBuffer spirv, StageReflection vs, Object2IntOpenHashMap<String> bindings, int[] outVecSize, int[] outBaseType, String[] outName, Object2IntOpenHashMap<String> resolvedOut) {
        final int maxVertexAttribs = outVecSize.length;
        final IntBuffer vsBuf = spirv.asIntBuffer();
        final List<StageVariable> inputs = vs.inputs();
        final int count = inputs.size();
        final int[] finalLoc = new int[count];
        int taken = 0;

        for (final IntIterator it = bindings.values().iterator(); it.hasNext(); ) {
            final int bound = it.nextInt();
            if (bound >= 0 && bound < maxVertexAttribs) taken |= 1 << bound;
        }
        for (int i = 0; i < count; i++) {
            finalLoc[i] = bindings.getInt(inputs.get(i).name());
        }

        int movers = 0;
        for (int i = 0; i < count; i++) {
            if (finalLoc[i] != -1) continue;
            final int original = inputs.get(i).location();
            if (original >= 0 && original < maxVertexAttribs && (taken & (1 << original)) == 0) {
                finalLoc[i] = original;
                taken |= 1 << original;
            } else {
                movers++;
            }
        }

        for (int n = 0; n < movers; n++) {
            int pick = -1;
            for (int i = 0; i < count; i++) {
                if (finalLoc[i] == -1 && (pick == -1 || inputs.get(i).location() < inputs.get(pick).location())) {
                    pick = i;
                }
            }
            final int free = Integer.numberOfTrailingZeros(~taken);
            if (free >= maxVertexAttribs) {
                LOG.error("applyAttribLocations: no free vertex attribute slot for '{}'; leaving it at {}", inputs.get(pick).name(), inputs.get(pick).location());
                finalLoc[pick] = inputs.get(pick).location();
            } else {
                finalLoc[pick] = free;
                taken |= 1 << free;
            }
        }

        int mask = 0;
        int seen = 0;
        if (outName != null) Arrays.fill(outName, null);
        for (int i = 0; i < count; i++) {
            final StageVariable vi = inputs.get(i);
            int loc = finalLoc[i];
            if (loc != vi.location()) {
                if (vsBuf.get(vi.binaryOffset()) != vi.location()) {
                    LOG.error("applyAttribLocations: sanity check failed for '{}' (expected {}, got {})", vi.name(), vi.location(), vsBuf.get(vi.binaryOffset()));
                    loc = vi.location();
                } else {
                    vsBuf.put(vi.binaryOffset(), loc);
                }
            }
            finalLoc[i] = loc;
            if (resolvedOut != null) resolvedOut.put(vi.name(), loc);
            if (loc < 0 || loc >= maxVertexAttribs) continue;
            if ((seen & (1 << loc)) != 0) {
                LOG.error("applyAttribLocations: '{}' and '{}' both resolved to location {}", inputNameAtLocation(inputs, finalLoc, i, loc), vi.name(), loc);
            }
            seen |= 1 << loc;
            mask |= 1 << loc;
            outVecSize[loc] = vi.vecSize();
            outBaseType[loc] = vi.baseType();
            if (outName != null) outName[loc] = vi.name();
        }
        return mask;
    }

    private static String inputNameAtLocation(List<StageVariable> inputs, int[] finalLoc, int limit, int loc) {
        for (int i = 0; i < limit; i++) {
            if (finalLoc[i] == loc) return inputs.get(i).name();
        }
        return "<unknown>";
    }

    public static boolean usesImageAtomics(ByteBuffer spirv) {
        final IntBuffer w = spirv.asIntBuffer();
        for (int i = SpirvWords.HEADER_WORDS; i < w.limit(); i = SpirvWords.next(w, i)) {
            if (SpirvWords.opcode(w, i) == Spv.SpvOpImageTexelPointer) return true;
        }
        return false;
    }

    public static int[] parseLocalSize(ByteBuffer spirv) {
        final IntBuffer w = spirv.asIntBuffer();
        int lx = 1, ly = 1, lz = 1;
        boolean foundLiteral = false;
        boolean sawExecutionModeId = false;
        for (int i = SpirvWords.HEADER_WORDS; i < w.limit(); i = SpirvWords.next(w, i)) {
            final int opcode = SpirvWords.opcode(w, i);
            if (opcode == Spv.SpvOpExecutionMode && SpirvWords.length(w.get(i)) >= 6) {
                final int mode = w.get(i + 2);
                if (mode == Spv.SpvExecutionModeLocalSize) {
                    lx = w.get(i + 3);
                    ly = w.get(i + 4);
                    lz = w.get(i + 5);
                    foundLiteral = true;
                }
            } else if (opcode == Spv.SpvOpExecutionModeId) {
                sawExecutionModeId = true;
            }
        }
        if (!foundLiteral && sawExecutionModeId) {
            LOG.warn("SPIR-V uses OpExecutionModeId (spec-constant LocalSizeId); falling back to {{1,1,1}} - not supported by parseLocalSize");
        }
        return new int[] { lx, ly, lz };
    }
}
