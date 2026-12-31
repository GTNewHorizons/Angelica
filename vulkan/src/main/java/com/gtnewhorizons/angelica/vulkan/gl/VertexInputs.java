package com.gtnewhorizons.angelica.vulkan.gl;

import com.gtnewhorizons.angelica.glsm.GLContextState;
import com.gtnewhorizons.angelica.glsm.GLTypes;
import com.gtnewhorizons.angelica.glsm.ffp.VAOManager;
import com.gtnewhorizons.angelica.glsm.ffp.VAOManager.Attrib;
import com.gtnewhorizons.angelica.vulkan.device.DeviceCandidate;
import com.gtnewhorizons.angelica.vulkan.frame.Recorder;
import com.gtnewhorizons.angelica.vulkan.gl.AttributeConversion.Source;
import com.gtnewhorizons.angelica.vulkan.gl.VertexArrays.Contents;
import com.gtnewhorizons.angelica.vulkan.memory.StreamingRing;
import com.gtnewhorizons.angelica.vulkan.memory.StreamingRing.Slice;
import com.gtnewhorizons.angelica.vulkan.pipeline.PipelineState;
import com.gtnewhorizons.angelica.vulkan.pipeline.VertexInputBinder;
import com.gtnewhorizons.angelica.vulkan.pipeline.VertexInputLayout;
import com.gtnewhorizons.angelica.vulkan.pipeline.VertexInputLayout.Attribute;
import com.gtnewhorizons.angelica.vulkan.pipeline.VertexInputLayout.Binding;
import com.gtnewhorizons.angelica.vulkan.resource.BufferObject;
import com.gtnewhorizons.angelica.vulkan.resource.BufferVersion;
import com.gtnewhorizons.angelica.vulkan.resource.VertexFormats;
import com.gtnewhorizons.angelica.vulkan.shader.ProgramExecutable;
import com.gtnewhorizons.angelica.vulkan.shader.ProgramStages.Traits;
import it.unimi.dsi.fastutil.HashCommon;
import org.jetbrains.annotations.Nullable;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL12;
import org.lwjgl.opengl.GL30;
import org.lwjgl.opengl.GL41;
import org.lwjgl.system.MemoryUtil;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import org.lwjgl.vulkan.VK10;

final class VertexInputs {

    static final int UNKNOWN_COUNT = -1;

    private static final int LOCATIONS = VAOManager.MAX_ATTRIBS;
    private static final int BINDINGS = VAOManager.MAX_BINDINGS;
    private static final int LOCATION_MASK = (1 << LOCATIONS) - 1;
    private static final int MAX_SPAN = 2048;
    private static final int ZERO_BYTES = MAX_SPAN + 4 * Integer.BYTES;

    static final class Reads {
        private long inputs;
        private int revision;
        private @Nullable VertexInputLayout layout;
        private int bindings;
        private int convertedMask;
        private final BufferObject[] buffers = new BufferObject[BINDINGS];
        private final long[] offsets = new long[BINDINGS];
        private final int[] strides = new int[BINDINGS];
        private final int[] divisors = new int[BINDINGS];
        private final Source[] sources = new Source[BINDINGS];
    }

    private static final Reads NOTHING = new Reads();

    private final Buffers buffers;
    private final VertexArrays arrays;
    private final VertexFormats formats;
    private final VertexInputBinder binder;
    private final AttributeConversion conversion;
    private final int maxStride;
    private final int strideAlignment;
    private final int maxSpan;

    private @Nullable GLContextState context;
    private @Nullable ProgramExecutable executable;
    private long inputs;
    private @Nullable Contents contents;
    private Reads reads = NOTHING;
    private final BufferObject[] converted = new BufferObject[BINDINGS];
    private final BufferVersion[] versions = new BufferVersion[BINDINGS];

    private final long[] ends = new long[BINDINGS];
    private final int[] bindingOf = new int[LOCATIONS];
    private final int[] formatOf = new int[LOCATIONS];
    private final int[] bytesOf = new int[LOCATIONS];
    private final long[] offsetOf = new long[LOCATIONS];

    private record Known(long[] shape, VertexInputLayout layout) {}

    private final long[] shape = new long[1 + LOCATIONS + BINDINGS];
    private Known[] known = new Known[64];
    private int knownCount;

    private final Slice constants = new Slice();
    private @Nullable GLContextState constantsOf;
    private long constantsEpoch;
    private int constantsGeneration;
    private int constantsSlots;
    private int constantsWritten;
    private final Slice zeros = new Slice();
    private long zerosEpoch;

    VertexInputs(VulkanSession session, RecorderState r) {
        buffers = session.buffers;
        arrays = session.vertexArrays;
        formats = session.vertexFormats;
        binder = r.vertexBuffers;
        conversion = new AttributeConversion(session.allocations, r.buffers);
        r.recorder.addLayer(conversion);
        final DeviceCandidate.Limits limits = session.caps.limits();
        maxStride = limits.maxVertexInputBindingStride();
        strideAlignment = limits.minVertexInputBindingStrideAlignment();
        maxSpan = Math.min(MAX_SPAN, limits.maxVertexInputAttributeOffset());
    }

    boolean update(int moved, GLContextState c, ProgramExecutable e, PipelineState out) {
        final boolean sameInputs = e == executable;
        if (!sameInputs) {
            executable = e;
            inputs = e.pipelineStages.traits.vertexInputs();
        }
        if (!sameInputs || contents == null || !arrays.isSettled(contents) || (moved & 1 << GLContextState.GEN_VERTEX_INPUT) != 0) {
            context = c;
            contents = arrays.current(c);
            reads = inputs == 0L ? NOTHING : reads(c);
        }
        if (out.vertexInput == reads.layout) return false;
        out.vertexInput = reads.layout;
        return true;
    }

    private int typeAt(int location) {
        return (int) (inputs >>> Traits.INPUT_TYPE_SHIFT + 2 * location) & 3;
    }

    private Reads reads(GLContextState c) {
        final Contents contents = this.contents;
        final Reads[] all = contents.reads;
        Reads found = null;
        for (int i = 0; i < all.length && all[i] != null; i++) {
            if (all[i].inputs != inputs) continue;
            found = all[i];
            if (found.revision == contents.revision) return found;
            break;
        }
        if (found == null) {
            final int slot = contents.nextReads;
            contents.nextReads = (slot + 1) % all.length;
            if (all[slot] == null) all[slot] = new Reads();
            found = all[slot];
        }
        found.inputs = inputs;
        found.revision = contents.revision;
        resolve(c.vaos, contents, found);
        return found;
    }

    private void resolve(VAOManager vaos, Contents contents, Reads out) {
        out.bindings = 0;
        out.convertedMask = 0;
        int constantMask = 0;
        for (int rest = (int) inputs & LOCATION_MASK; rest != 0; rest &= rest - 1) {
            final int location = Integer.numberOfTrailingZeros(rest);
            final Attrib a = vaos.attrib(location);
            if (a != null && a.enabled && array(vaos, contents, out, location, a)) continue;
            constantMask |= 1 << location;
            formatOf[location] = words(typeAt(location), 4);
            bytesOf[location] = VertexInputLayout.CONST_SLOT_BYTES;
        }
        Arrays.fill(out.buffers, out.bindings, BINDINGS, null);
        out.layout = layout(out, constantMask);
    }

    private boolean array(VAOManager vaos, Contents contents, Reads out, int location, Attrib a) {
        final int wanted = typeAt(location);
        final boolean integer = wanted != Traits.FLOAT;
        int size = a.size == 0 ? 4 : a.size;
        int type = a.size == 0 ? GL11.GL_FLOAT : a.type;
        if (integer) {
            type = withSignOfShader(type, wanted == Traits.SINT);
            if (type == GL11.GL_NONE) return false;
            if (size == GL12.GL_BGRA) size = 4;
        }
        final boolean normalized = !integer && !a.integer && a.normalized;
        final int vkFormat = formats.resolve(size, type, normalized, integer);

        final int index = a.binding == Attrib.IDENTITY_BINDING ? location : a.binding;
        final Attrib source = a.binding == Attrib.IDENTITY_BINDING ? a : vaos.generic(index);
        BufferObject buffer = null;
        if (a.hasClientPointer()) buffer = buffers.get(vaos.effectiveBuffer(location));
        else if (source != null) buffer = contents.buffer(source, index);
        final long offset = buffer == null ? 0L : vaos.effectiveOffset(location);
        final int stride = buffer == null ? 0 : vaos.attribEffectiveStride(location);
        final int divisor = buffer == null ? 0 : source.divisor;
        final int bytes = GLTypes.vertexElementBytes(size, type);
        final int alignment = GLTypes.vertexAlignBytes(type);

        formatOf[location] = vkFormat;
        bytesOf[location] = bytes;
        offsetOf[location] = offset;
        if (vkFormat != VK10.VK_FORMAT_UNDEFINED && divisor <= 1 && (offset | stride) % alignment == 0L && stride % strideAlignment == 0 && stride <= maxStride && (stride == 0 || stride >= bytes)) {
            bindingOf[location] = binding(out, buffer, offset, bytes, stride, divisor);
            return true;
        }
        final int components = AttributeConversion.components(size);
        formatOf[location] = words(wanted, components);
        bytesOf[location] = components * AttributeConversion.COMPONENT_BYTES;
        if (buffer == null) {
            bindingOf[location] = binding(out, null, 0L, bytesOf[location], 0, 0);
            return true;
        }
        final int binding = out.bindings++;
        Source s = out.sources[binding];
        if (s == null) s = out.sources[binding] = new Source();
        s.buffer = buffer;
        s.offset = offset;
        s.stride = stride;
        s.size = size;
        s.type = type;
        s.normalized = normalized;
        s.integer = integer;
        s.repeat = Math.max(divisor, 1);
        out.convertedMask |= 1 << binding;
        out.buffers[binding] = null;
        out.offsets[binding] = 0L;
        out.strides[binding] = s.convertedStride();
        out.divisors[binding] = Math.min(divisor, 1);
        offsetOf[location] = 0L;
        bindingOf[location] = binding;
        return true;
    }

    private int words(int type, int components) {
        final int glType = switch (type) {
            case Traits.FLOAT -> GL11.GL_FLOAT;
            case Traits.SINT -> GL11.GL_INT;
            default -> GL11.GL_UNSIGNED_INT;
        };
        return formats.resolve(components, glType, false, type != Traits.FLOAT);
    }

    private static int withSignOfShader(int type, boolean signed) {
        return switch (type) {
            case GL11.GL_BYTE, GL11.GL_UNSIGNED_BYTE -> signed ? GL11.GL_BYTE : GL11.GL_UNSIGNED_BYTE;
            case GL11.GL_SHORT, GL11.GL_UNSIGNED_SHORT, GL30.GL_HALF_FLOAT -> signed ? GL11.GL_SHORT : GL11.GL_UNSIGNED_SHORT;
            case GL11.GL_INT, GL11.GL_UNSIGNED_INT, GL11.GL_FLOAT, GL41.GL_FIXED -> signed ? GL11.GL_INT : GL11.GL_UNSIGNED_INT;
            default -> GL11.GL_NONE;
        };
    }

    private int binding(Reads out, @Nullable BufferObject buffer, long offset, int bytes, int stride, int divisor) {
        final int span = stride == 0 ? maxSpan : Math.min(stride, maxSpan);
        for (int i = 0; i < out.bindings; i++) {
            if ((out.convertedMask >>> i & 1) != 0 || out.buffers[i] != buffer || out.strides[i] != stride || out.divisors[i] != divisor) continue;
            final long start = Math.min(out.offsets[i], offset);
            final long end = Math.max(ends[i], offset + bytes);
            if (end - start > span) continue;
            out.offsets[i] = start;
            ends[i] = end;
            return i;
        }
        final int added = out.bindings++;
        out.buffers[added] = buffer;
        out.offsets[added] = offset;
        out.strides[added] = stride;
        out.divisors[added] = divisor;
        ends[added] = offset + bytes;
        return added;
    }

    private int attributeOffset(Reads out, int constantMask, int location) {
        if ((constantMask >>> location & 1) != 0) return location * VertexInputLayout.CONST_SLOT_BYTES;
        return (int) (offsetOf[location] - out.offsets[bindingOf[location]]);
    }

    private VertexInputLayout layout(Reads out, int constantMask) {
        final int mask = (int) inputs & LOCATION_MASK;
        int n = 0;
        shape[n++] = mask | (long) constantMask << LOCATIONS;
        for (int rest = mask; rest != 0; rest &= rest - 1) {
            final int location = Integer.numberOfTrailingZeros(rest);
            final int binding = (constantMask >>> location & 1) != 0 ? 0 : bindingOf[location];
            shape[n++] = formatOf[location] | (long) binding << 32 | (long) attributeOffset(out, constantMask, location) << 40;
        }
        for (int i = 0; i < out.bindings; i++) {
            shape[n++] = out.divisors[i];
        }
        int slot = hash(shape, n) & known.length - 1;
        for (Known k; (k = known[slot]) != null; slot = slot + 1 & known.length - 1) {
            if (Arrays.equals(k.shape, 0, k.shape.length, shape, 0, n)) return k.layout;
        }
        final Known added = new Known(Arrays.copyOf(shape, n), describe(out, mask, constantMask));
        known[slot] = added;
        if (++knownCount > known.length / 2) grow();
        return added.layout;
    }

    private static int hash(long[] words, int n) {
        long hash = n;
        for (int i = 0; i < n; i++) {
            hash = HashCommon.mix(hash ^ words[i]);
        }
        return (int) hash;
    }

    private VertexInputLayout describe(Reads out, int mask, int constantMask) {
        final List<Binding> bindings = new ArrayList<>();
        for (int i = 0; i < out.bindings; i++) {
            bindings.add(new Binding(i, out.divisors[i] != 0));
        }
        final List<Attribute> attributes = new ArrayList<>();
        for (int location = 0; location < LOCATIONS; location++) {
            if ((mask >>> location & 1) == 0) continue;
            final int binding = (constantMask >>> location & 1) != 0 ? VertexInputLayout.NO_CONSTANTS : bindingOf[location];
            attributes.add(new Attribute(location, binding, formatOf[location], bytesOf[location], attributeOffset(out, constantMask, location)));
        }
        return VertexInputLayout.of(bindings, attributes, constantMask);
    }

    private void grow() {
        final Known[] old = known;
        known = new Known[old.length * 2];
        for (Known k : old) {
            if (k == null) continue;
            int slot = hash(k.shape, k.shape.length) & known.length - 1;
            while (known[slot] != null) {
                slot = slot + 1 & known.length - 1;
            }
            known[slot] = k;
        }
    }

    boolean converts() {
        return reads.convertedMask != 0;
    }

    void convert(int firstVertex, int vertexCount, int firstInstance, int instanceCount) {
        conversion.trim();
        for (int rest = reads.convertedMask; rest != 0; rest &= rest - 1) {
            final int binding = Integer.numberOfTrailingZeros(rest);
            final Source s = reads.sources[binding];
            final boolean perVertex = reads.divisors[binding] == 0;
            final int count = perVertex ? vertexCount : instanceCount;
            converted[binding] = conversion.convert(s, perVertex ? firstVertex : firstInstance, count == UNKNOWN_COUNT ? AttributeConversion.REST : count);
        }
    }

    void mark(Recorder r) {
        for (int i = 0; i < reads.bindings; i++) {
            final BufferObject buffer = (reads.convertedMask >>> i & 1) != 0 ? converted[i] : reads.buffers[i];
            versions[i] = buffer == null ? null : buffer.read(r);
        }
    }

    int bindingCount() {
        return reads.bindings;
    }

    @Nullable BufferVersion version(int binding) {
        return versions[binding];
    }

    void bind(Recorder r) {
        final VertexInputLayout layout = reads.layout;
        for (int i = 0; i < reads.bindings; i++) {
            final BufferVersion version = versions[i];
            if (version != null && reads.offsets[i] < version.size()) {
                binder.buffer(i, version.handle(), reads.offsets[i], reads.strides[i]);
            } else {
                zeros(r);
                binder.buffer(i, zeros.buffer().handle(), zeros.offset(), 0);
            }
        }
        if (layout != null && layout.constantMask() != 0) {
            constants(r, layout.constantMask());
            binder.buffer(layout.constantBinding(), constants.buffer().handle(), constants.offset(), 0);
        }
        binder.bind(layout);
    }

    private void zeros(Recorder r) {
        final long epoch = r.epochs().begin();
        if (epoch == zerosEpoch) return;
        r.uniforms().alloc(ZERO_BYTES, StreamingRing.DEFAULT_ALIGNMENT, zeros);
        MemoryUtil.memSet(zeros.address(), 0, ZERO_BYTES);
        zerosEpoch = epoch;
    }

    private void constants(Recorder r, int mask) {
        final GLContextState c = context;
        final long epoch = r.epochs().begin();
        final int slots = Integer.SIZE - Integer.numberOfLeadingZeros(mask);
        if (epoch != constantsEpoch || c != constantsOf || c.genericIssuedGeneration != constantsGeneration || slots > constantsSlots) {
            r.uniforms().alloc((long) slots * VertexInputLayout.CONST_SLOT_BYTES, StreamingRing.DEFAULT_ALIGNMENT, constants);
            constantsEpoch = epoch;
            constantsOf = c;
            constantsGeneration = c.genericIssuedGeneration;
            constantsSlots = slots;
            constantsWritten = 0;
        }
        for (int rest = mask & ~constantsWritten; rest != 0; rest &= rest - 1) {
            final int location = Integer.numberOfTrailingZeros(rest);
            final long slot = constants.address() + (long) location * VertexInputLayout.CONST_SLOT_BYTES;
            for (int i = 0; i < 4; i++) {
                MemoryUtil.memPutInt(slot + (long) i * Integer.BYTES, c.genericCurrentIssued[location * 4 + i]);
            }
        }
        constantsWritten |= mask;
    }
}
