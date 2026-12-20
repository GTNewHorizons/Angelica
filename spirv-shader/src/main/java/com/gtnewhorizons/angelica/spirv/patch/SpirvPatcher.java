package com.gtnewhorizons.angelica.spirv.patch;

import com.gtnewhorizons.angelica.spirv.link.BindingAssignment;
import com.gtnewhorizons.angelica.spirv.link.BindingPolicy;
import com.gtnewhorizons.angelica.spirv.reflect.FsInput;
import com.gtnewhorizons.angelica.spirv.reflect.SpirvReflector;
import com.gtnewhorizons.angelica.spirv.reflect.StageReflection;
import com.gtnewhorizons.angelica.spirv.reflect.VsInput;
import com.gtnewhorizons.angelica.spirv.reflect.VsOutput;
import it.unimi.dsi.fastutil.ints.Int2IntOpenHashMap;
import it.unimi.dsi.fastutil.ints.IntIterator;
import it.unimi.dsi.fastutil.objects.Object2IntOpenHashMap;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.lwjgl.util.spvc.Spv;

import java.nio.ByteBuffer;
import java.nio.IntBuffer;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;

public final class SpirvPatcher {

    private static final Logger LOG = LogManager.getLogger("Angelica-SPIRV");

    private SpirvPatcher() {}

    public static <M> M remap(ByteBuffer spirv, BindingPolicy<M> policy, int glShaderType) {
        keepFunctionSignaturesInNames(spirv.asIntBuffer());
        final BindingAssignment<M> assignment = SpirvReflector.withSpvc(spirv, null,
            (compiler, resources, stack) -> policy.assign(compiler, resources, stack, glShaderType));
        if (assignment == null) return policy.emptyMap();
        if (!assignment.newSet().isEmpty()) {
            patchSpirvDecorations(spirv.asIntBuffer(), assignment.newSet(), assignment.newBinding());
        }
        return assignment.map();
    }

    // SPIRV-Cross cuts a name at '(' and, for Metal (MoltenVK included), lets a function called bias or level hide the sample option
    private static void keepFunctionSignaturesInNames(IntBuffer words) {
        for (int i = SPIRV_HEADER_WORDS; i < words.limit(); i = nextInstruction(words, i)) {
            if ((words.get(i) & 0xFFFF) != Spv.SpvOpName) continue;
            for (int w = i + 2; w < nextInstruction(words, i); w++) {
                int chars = words.get(w);
                for (int shift = 0; shift < Integer.SIZE; shift += Byte.SIZE) {
                    if ((chars >>> shift & 0xFF) == '(') chars ^= ('(' ^ '_') << shift;
                }
                words.put(w, chars);
            }
        }
    }

    private static void patchSpirvDecorations(IntBuffer words, Int2IntOpenHashMap idToNewSet, Int2IntOpenHashMap idToNewBinding) {
        final int wordCount = words.limit();
        int i = 5; // skip header
        while (i < wordCount) {
            final int word0 = words.get(i);
            final int opcode = word0 & 0xFFFF;
            final int instrLen = (word0 >>> 16) & 0xFFFF;
            if (instrLen == 0) break; // malformed
            if (opcode == 71 && instrLen >= 4) { // OpDecorate
                final int targetId = words.get(i + 1);
                if (idToNewSet.containsKey(targetId)) {
                    final int decoration = words.get(i + 2);
                    if (decoration == Spv.SpvDecorationBinding) {
                        words.put(i + 3, idToNewBinding.get(targetId));
                    } else if (decoration == Spv.SpvDecorationDescriptorSet) {
                        words.put(i + 3, idToNewSet.get(targetId));
                    }
                }
            }
            i += instrLen;
        }
    }

    public static void applyVaryingMatch(ByteBuffer fragmentSpirv, StageReflection vs, StageReflection fs) {
        if (vs.vsOutputs().isEmpty() || fs.fsInputs().isEmpty() || fragmentSpirv == null) return;
        final HashMap<String, Integer> vsOutLocs = new HashMap<>(vs.vsOutputs().size() * 2);
        for (VsOutput o : vs.vsOutputs()) vsOutLocs.put(o.name(), o.originalLocation());
        final IntBuffer fsBuf = fragmentSpirv.asIntBuffer();
        for (FsInput fi : fs.fsInputs()) {
            final Integer vsLoc = vsOutLocs.get(fi.name());
            if (vsLoc == null || vsLoc == fi.originalLocation()) continue;
            if (fsBuf.get(fi.binaryOffset()) != fi.originalLocation()) {
                LOG.error("applyVaryingMatch: SPIR-V binary offset sanity check failed for '{}' (expected {}, got {})", fi.name(), fi.originalLocation(), fsBuf.get(fi.binaryOffset()));
                continue;
            }
            fsBuf.put(fi.binaryOffset(), vsLoc);
        }
    }

    public static int patchAttribLocations(ByteBuffer spirv, StageReflection vs, Object2IntOpenHashMap<String> bindings, int[] outVecSize, int[] outBaseType, String[] outName, Object2IntOpenHashMap<String> resolvedOut) {
        final int maxVertexAttribs = outVecSize.length;
        final IntBuffer vsBuf = spirv.asIntBuffer();
        final List<VsInput> inputs = vs.vsInputs();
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
            final int original = inputs.get(i).originalLocation();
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
                if (finalLoc[i] == -1 && (pick == -1 || inputs.get(i).originalLocation() < inputs.get(pick).originalLocation())) {
                    pick = i;
                }
            }
            final int free = Integer.numberOfTrailingZeros(~taken);
            if (free >= maxVertexAttribs) {
                LOG.error("applyAttribLocations: no free vertex attribute slot for '{}'; leaving it at {}", inputs.get(pick).name(), inputs.get(pick).originalLocation());
                finalLoc[pick] = inputs.get(pick).originalLocation();
            } else {
                finalLoc[pick] = free;
                taken |= 1 << free;
            }
        }

        int mask = 0;
        int seen = 0;
        if (outName != null) Arrays.fill(outName, null);
        for (int i = 0; i < count; i++) {
            final VsInput vi = inputs.get(i);
            int loc = finalLoc[i];
            if (loc != vi.originalLocation()) {
                if (vsBuf.get(vi.binaryOffset()) != vi.originalLocation()) {
                    LOG.error("applyAttribLocations: sanity check failed for '{}' (expected {}, got {})", vi.name(), vi.originalLocation(), vsBuf.get(vi.binaryOffset()));
                    loc = vi.originalLocation();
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

    private static String inputNameAtLocation(List<VsInput> inputs, int[] finalLoc, int limit, int loc) {
        for (int i = 0; i < limit; i++) {
            if (finalLoc[i] == loc) return inputs.get(i).name();
        }
        return "<unknown>";
    }

    private static final int SPIRV_HEADER_WORDS = 5; // magic, version, generator, bound, schema

    private static int nextInstruction(IntBuffer w, int i) {
        final int len = w.get(i) >>> 16;
        return len == 0 ? w.limit() : i + len;
    }

    public static boolean usesImageAtomics(ByteBuffer spirv) {
        final IntBuffer w = spirv.asIntBuffer();
        for (int i = SPIRV_HEADER_WORDS; i < w.limit(); i = nextInstruction(w, i)) {
            if ((w.get(i) & 0xFFFF) == Spv.SpvOpImageTexelPointer) return true;
        }
        return false;
    }

    public static int[] parseLocalSize(ByteBuffer spirv) {
        final IntBuffer w = spirv.asIntBuffer();
        int lx = 1, ly = 1, lz = 1;
        boolean foundLiteral = false;
        boolean sawExecutionModeId = false;
        for (int i = SPIRV_HEADER_WORDS; i < w.limit(); i = nextInstruction(w, i)) {
            final int word0 = w.get(i);
            final int opcode = word0 & 0xFFFF;
            final int instrLen = word0 >>> 16;
            if (opcode == 16 && instrLen >= 6) { // SpvOpExecutionMode
                final int mode = w.get(i + 2);
                if (mode == 17) { // SpvExecutionModeLocalSize
                    lx = w.get(i + 3);
                    ly = w.get(i + 4);
                    lz = w.get(i + 5);
                    foundLiteral = true;
                }
            } else if (opcode == 331) { // SpvOpExecutionModeId
                sawExecutionModeId = true;
            }
        }
        if (!foundLiteral && sawExecutionModeId) {
            LOG.warn("SPIR-V uses OpExecutionModeId (spec-constant LocalSizeId); falling back to {{1,1,1}} - not supported by parseLocalSize");
        }
        return new int[] { lx, ly, lz };
    }
}
