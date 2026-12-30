package com.gtnewhorizons.angelica.vulkan.shader;

import com.gtnewhorizons.angelica.glsm.shader.ShaderType;
import com.gtnewhorizons.angelica.spirv.link.StageProgram;
import com.gtnewhorizons.angelica.spirv.link.UniformMemberInfo;
import com.gtnewhorizons.angelica.spirv.uniform.MatrixMarshal;
import com.gtnewhorizons.angelica.spirv.uniform.Std140Writer;
import com.gtnewhorizons.angelica.spirv.util.GlReturns;
import com.gtnewhorizons.angelica.vulkan.frame.RecordingEpochs;
import com.gtnewhorizons.angelica.vulkan.memory.StreamingRing;
import org.lwjgl.opengl.GL11;
import org.lwjgl.system.MemoryUtil;
import org.lwjgl.util.spvc.Spvc;

import java.nio.ByteBuffer;
import java.nio.FloatBuffer;
import java.nio.IntBuffer;
import java.util.Map;

public final class ProgramUniforms {

    private static final int STAGES = ShaderType.values().length;
    private static final int MIN_SCRATCH = 16;
    private static final float TRUE_BITS = Float.intBitsToFloat(1);

    private final ProgramExecutable program;
    private final ByteBuffer[] blocks = new ByteBuffer[STAGES];
    private final FloatBuffer[] views = new FloatBuffer[STAGES];
    private final boolean[] dirty = new boolean[STAGES];
    private final StreamingRing.Slice[] slices = new StreamingRing.Slice[STAGES];
    private final RecordingEpochs[] uploadedIn = new RecordingEpochs[STAGES];
    private final long[] uploadedEpoch = new long[STAGES];
    private final float[] scratch;
    private UniformMemberInfo target;
    private final boolean[] bools;
    private final UniformMemberInfo[] members;
    private boolean boolTarget;
    public long uploads;

    private ProgramUniforms(ProgramExecutable program) {
        this.program = program;
        int largest = MIN_SCRATCH;
        for (StageProgram stage : program.uniformStages) {
            for (UniformMemberInfo info : stage.memberInfo.values()) {
                largest = Math.max(largest, info.arrayLen() * info.vectorSize() * info.columns());
            }
        }
        scratch = new float[largest];
        bools = new boolean[program.uniformSlotCount];
        members = new UniformMemberInfo[bools.length];
        for (int slot = 0; slot < bools.length; slot++) {
            final UniformMemberInfo info = members[slot] = program.memberInfo(slot);
            bools[slot] = info != null && info.baseType() == Spvc.SPVC_BASETYPE_UINT32 && program.boolUniforms.contains(program.locationName[slot - program.arrayIndexBySlot[slot]]);
        }
    }

    static ProgramUniforms allocate(ProgramExecutable program) {
        final ProgramUniforms uniforms = new ProgramUniforms(program);
        boolean done = false;
        try {
            for (StageProgram stage : program.uniformStages) {
                if (stage.uboSize <= 0) continue;
                final int i = stage.type.ordinal();
                uniforms.blocks[i] = MemoryUtil.memCalloc(stage.uboSize);
                uniforms.views[i] = uniforms.blocks[i].asFloatBuffer();
                uniforms.slices[i] = new StreamingRing.Slice();
                uniforms.dirty[i] = true;
            }
            for (Map.Entry<String, int[]> e : program.uniformDefaults.entrySet()) {
                uniforms.initialize(program.nameToLocation.getInt(e.getKey()), e.getValue());
            }
            done = true;
        } finally {
            if (!done) uniforms.free();
        }
        return uniforms;
    }

    private void initialize(int location, int[] words) {
        if (!find(location)) return;
        if (words.length != target.vectorSize() * target.columns() * target.arrayLen()) return;
        for (int i = 0; i < words.length; i++) {
            scratch[i] = Float.intBitsToFloat(words[i]);
        }
        write(location, target.arrayLen());
    }

    void free() {
        for (int i = 0; i < STAGES; i++) {
            MemoryUtil.memFree(blocks[i]);
            blocks[i] = null;
            views[i] = null;
        }
    }

    public StreamingRing.Slice upload(ShaderType stage, StreamingRing ring, RecordingEpochs epochs) {
        final int i = stage.ordinal();
        final ByteBuffer block = blocks[i];
        if (block == null) return null;
        final long epoch = epochs.begin();
        if (dirty[i] || uploadedIn[i] != epochs || uploadedEpoch[i] != epoch) {
            ring.alloc(block.capacity(), ring.uniformAlignment(), slices[i]);
            MemoryUtil.memCopy(MemoryUtil.memAddress(block), slices[i].address(), block.capacity());
            dirty[i] = false;
            uploadedIn[i] = epochs;
            uploadedEpoch[i] = epoch;
            uploads++;
        }
        return slices[i];
    }

    public int getfv(int location, FloatBuffer out) {
        return read(location, out, null);
    }

    public int getiv(int location, IntBuffer out) {
        return read(location, null, out);
    }

    private int read(int location, FloatBuffer floats, IntBuffer ints) {
        if (program.isInactiveAt(location)) return GL11.GL_NO_ERROR;
        final int room = floats != null ? floats.remaining() : ints.remaining();
        final int[] units = program.unitsAt(location);
        if (units != null) {
            if (room < 1) return GL11.GL_INVALID_OPERATION;
            final int unit = units[program.arrayIndexBySlot[location]];
            if (floats != null) floats.put(floats.position(), unit);
            else ints.put(ints.position(), unit);
            return GL11.GL_NO_ERROR;
        }
        if (!find(location)) return GL11.GL_INVALID_OPERATION;
        final int rows = target.vectorSize();
        final int columns = target.columns();
        if (room < rows * columns) return GL11.GL_INVALID_OPERATION;
        final int baseType = target.baseType();
        for (StageProgram stage : program.uniformStages) {
            final UniformMemberInfo info = stage.infoBySlot[location];
            final ByteBuffer block = blocks[stage.type.ordinal()];
            if (info == null || block == null) continue;
            for (int i = 0; i < rows * columns; i++) {
                final int raw = MemoryUtil.memGetInt(MemoryUtil.memAddress(block, info.offset() + i / rows * Std140Writer.MAT_COLUMN_STRIDE_BYTES + i % rows * Float.BYTES));
                if (floats != null) floats.put(floats.position() + i, asFloat(raw, baseType));
                else ints.put(ints.position() + i, asInt(raw, baseType));
            }
            break;
        }
        return GL11.GL_NO_ERROR;
    }

    private static float asFloat(int raw, int baseType) {
        return switch (baseType) {
            case Spvc.SPVC_BASETYPE_FP32 -> Float.intBitsToFloat(raw);
            case Spvc.SPVC_BASETYPE_UINT32 -> Integer.toUnsignedLong(raw);
            default -> raw;
        };
    }

    private static int asInt(int raw, int baseType) {
        return baseType == Spvc.SPVC_BASETYPE_FP32 ? GlReturns.roundHalfAwayFromZero(Float.intBitsToFloat(raw)) : raw;
    }

    public int uniform1f(int location, float v0) {
        scratch[0] = v0;
        return scalars(location, 1, Spvc.SPVC_BASETYPE_FP32);
    }

    public int uniform2f(int location, float v0, float v1) {
        scratch[0] = v0;
        scratch[1] = v1;
        return scalars(location, 2, Spvc.SPVC_BASETYPE_FP32);
    }

    public int uniform3f(int location, float v0, float v1, float v2) {
        scratch[0] = v0;
        scratch[1] = v1;
        scratch[2] = v2;
        return scalars(location, 3, Spvc.SPVC_BASETYPE_FP32);
    }

    public int uniform4f(int location, float v0, float v1, float v2, float v3) {
        scratch[0] = v0;
        scratch[1] = v1;
        scratch[2] = v2;
        scratch[3] = v3;
        return scalars(location, 4, Spvc.SPVC_BASETYPE_FP32);
    }

    public int uniform1i(int location, int v0, int unitLimit) {
        final int[] units = program.unitsAt(location);
        if (units != null) {
            if (v0 < 0 || v0 >= unitLimit) return GL11.GL_INVALID_VALUE;
            setUnit(units, program.arrayIndexBySlot[location], v0);
            return GL11.GL_NO_ERROR;
        }
        scratch[0] = Float.intBitsToFloat(v0);
        return scalars(location, 1, Spvc.SPVC_BASETYPE_INT32);
    }

    public int uniform2i(int location, int v0, int v1) {
        scratch[0] = Float.intBitsToFloat(v0);
        scratch[1] = Float.intBitsToFloat(v1);
        return scalars(location, 2, Spvc.SPVC_BASETYPE_INT32);
    }

    public int uniform3i(int location, int v0, int v1, int v2) {
        scratch[0] = Float.intBitsToFloat(v0);
        scratch[1] = Float.intBitsToFloat(v1);
        scratch[2] = Float.intBitsToFloat(v2);
        return scalars(location, 3, Spvc.SPVC_BASETYPE_INT32);
    }

    public int uniform4i(int location, int v0, int v1, int v2, int v3) {
        scratch[0] = Float.intBitsToFloat(v0);
        scratch[1] = Float.intBitsToFloat(v1);
        scratch[2] = Float.intBitsToFloat(v2);
        scratch[3] = Float.intBitsToFloat(v3);
        return scalars(location, 4, Spvc.SPVC_BASETYPE_INT32);
    }

    public int uniformfv(int location, int components, FloatBuffer values) {
        final int count = values.remaining() / components;
        final int error = select(location, components, Spvc.SPVC_BASETYPE_FP32, count);
        if (error != GL11.GL_NO_ERROR || target == null) return error;
        final int elements = Math.min(count, target.arrayLen());
        values.get(values.position(), scratch, 0, elements * components);
        commit(location, elements, components, Spvc.SPVC_BASETYPE_FP32);
        return GL11.GL_NO_ERROR;
    }

    public int uniformfv(int location, int components, float[] values) {
        final int count = values.length / components;
        final int error = select(location, components, Spvc.SPVC_BASETYPE_FP32, count);
        if (error != GL11.GL_NO_ERROR || target == null) return error;
        final int elements = Math.min(count, target.arrayLen());
        System.arraycopy(values, 0, scratch, 0, elements * components);
        commit(location, elements, components, Spvc.SPVC_BASETYPE_FP32);
        return GL11.GL_NO_ERROR;
    }

    public int uniformiv(int location, int components, IntBuffer values, int unitLimit) {
        final int[] units = program.unitsAt(location);
        if (units != null) return setUnits(units, location, components, values, unitLimit);
        final int count = values.remaining() / components;
        final int error = select(location, components, Spvc.SPVC_BASETYPE_INT32, count);
        if (error != GL11.GL_NO_ERROR || target == null) return error;
        final int elements = Math.min(count, target.arrayLen());
        final int position = values.position();
        for (int i = 0; i < elements * components; i++) {
            scratch[i] = Float.intBitsToFloat(values.get(position + i));
        }
        commit(location, elements, components, Spvc.SPVC_BASETYPE_INT32);
        return GL11.GL_NO_ERROR;
    }

    public int uniformMatrixfv(int location, int size, boolean transpose, FloatBuffer values) {
        if (location == -1 || program.isInactiveAt(location)) return GL11.GL_NO_ERROR;
        final int count = values.remaining() / (size * size);
        if (!find(location)) return GL11.GL_INVALID_OPERATION;
        if (target.columns() != size || target.vectorSize() != size || target.baseType() != Spvc.SPVC_BASETYPE_FP32 || count > 1 && target.arrayStride() == 0) {
            return GL11.GL_INVALID_OPERATION;
        }
        final int elements = Math.min(count, target.arrayLen());
        MatrixMarshal.marshalMatrixToColumnMajor(values, values.position(), elements, size, transpose, scratch, 0);
        write(location, elements);
        return GL11.GL_NO_ERROR;
    }

    private int scalars(int location, int components, int sourceType) {
        final int error = select(location, components, sourceType, 1);
        if (error != GL11.GL_NO_ERROR || target == null) return error;
        commit(location, 1, components, sourceType);
        return GL11.GL_NO_ERROR;
    }

    private int select(int location, int components, int sourceType, int count) {
        target = null;
        if (location == -1 || program.isInactiveAt(location)) return GL11.GL_NO_ERROR;
        if (!find(location)) return GL11.GL_INVALID_OPERATION;
        final UniformMemberInfo info = target;
        boolTarget = bools[location];
        if (info.columns() != 1 || info.vectorSize() != components || !boolTarget && info.baseType() != sourceType || count > 1 && info.arrayStride() == 0) {
            target = null;
            return GL11.GL_INVALID_OPERATION;
        }
        return GL11.GL_NO_ERROR;
    }

    private boolean find(int location) {
        target = location < 0 || location >= members.length ? null : members[location];
        return target != null;
    }

    private void commit(int location, int elements, int components, int sourceType) {
        if (boolTarget) {
            final boolean floats = sourceType == Spvc.SPVC_BASETYPE_FP32;
            for (int i = 0; i < elements * components; i++) {
                final boolean set = floats ? scratch[i] != 0f : Float.floatToRawIntBits(scratch[i]) != 0;
                scratch[i] = set ? TRUE_BITS : 0f;
            }
        }
        write(location, elements);
    }

    private void write(int location, int elements) {
        for (StageProgram stage : program.uniformStages) {
            final UniformMemberInfo info = stage.infoBySlot[location];
            final int i = stage.type.ordinal();
            final FloatBuffer view = views[i];
            if (info == null || view == null || Std140Writer.matches(view, info, scratch, elements)) continue;
            Std140Writer.write(view, info, scratch, elements);
            dirty[i] = true;
        }
    }

    private int setUnits(int[] units, int location, int components, IntBuffer values, int unitLimit) {
        final int count = values.remaining();
        if (components != 1 || count > 1 && !program.isOpaqueArrayAt(location)) return GL11.GL_INVALID_OPERATION;
        final int position = values.position();
        for (int i = 0; i < count; i++) {
            final int unit = values.get(position + i);
            if (unit < 0 || unit >= unitLimit) return GL11.GL_INVALID_VALUE;
        }
        final int first = program.arrayIndexBySlot[location];
        for (int i = 0; i < Math.min(count, units.length - first); i++) {
            setUnit(units, first + i, values.get(position + i));
        }
        return GL11.GL_NO_ERROR;
    }

    private void setUnit(int[] units, int index, int unit) {
        if (units[index] == unit) return;
        units[index] = unit;
        program.unitsGeneration++;
    }
}
