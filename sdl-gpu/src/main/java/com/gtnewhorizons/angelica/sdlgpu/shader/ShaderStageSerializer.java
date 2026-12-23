package com.gtnewhorizons.angelica.sdlgpu.shader;

import com.gtnewhorizons.angelica.glsm.shader.ShaderCacheIO;
import com.gtnewhorizons.angelica.sdlgpu.shader.ShaderManager.GraphicsBindingMap;
import com.gtnewhorizons.angelica.spirv.prewarm.PrewarmCache;
import com.gtnewhorizons.angelica.spirv.transform.ShaderTransform;
import com.gtnewhorizons.angelica.spirv.reflect.BlockReflection;
import com.gtnewhorizons.angelica.spirv.reflect.ResourceCounts;
import com.gtnewhorizons.angelica.spirv.reflect.StageReflection;
import com.gtnewhorizons.angelica.spirv.reflect.StageVariable;
import com.gtnewhorizons.angelica.spirv.reflect.UboMember;

import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static com.gtnewhorizons.angelica.glsm.shader.ShaderCacheIO.readBytes;
import static com.gtnewhorizons.angelica.glsm.shader.ShaderCacheIO.readCount;
import static com.gtnewhorizons.angelica.glsm.shader.ShaderCacheIO.readInts;
import static com.gtnewhorizons.angelica.glsm.shader.ShaderCacheIO.readIntsByName;
import static com.gtnewhorizons.angelica.glsm.shader.ShaderCacheIO.readStr;
import static com.gtnewhorizons.angelica.glsm.shader.ShaderCacheIO.readStrSet;
import static com.gtnewhorizons.angelica.glsm.shader.ShaderCacheIO.writeBytes;
import static com.gtnewhorizons.angelica.glsm.shader.ShaderCacheIO.writeInts;
import static com.gtnewhorizons.angelica.glsm.shader.ShaderCacheIO.writeIntsByName;
import static com.gtnewhorizons.angelica.glsm.shader.ShaderCacheIO.writeSortedStrs;
import static com.gtnewhorizons.angelica.glsm.shader.ShaderCacheIO.writeStr;

final class ShaderStageSerializer {

    static final int FORMAT_VERSION = 3;

    private interface Reader<T> {
        T read(ByteBuffer in);
    }

    private interface Writer<T> {
        void write(DataOutputStream out, T value) throws IOException;
    }

    private ShaderStageSerializer() {}

    static byte[] encode(byte[] spirv, StageReflection reflection, GraphicsBindingMap bindingMap, Set<String> boolUniforms, Map<String, int[]> uniformDefaults, String source) {
        final ByteArrayOutputStream bytes = new ByteArrayOutputStream(spirv.length + (source == null ? 0 : source.length()) + 4096);
        try (DataOutputStream out = new DataOutputStream(bytes)) {
            out.writeInt(FORMAT_VERSION);
            writeBytes(out, spirv);
            writeReflection(out, reflection);
            writeInts(out, bindingMap.roStorageTextureGlSlots());
            writeInts(out, bindingMap.rwStorageTextureGlSlots());
            writeInts(out, bindingMap.roSsboGlSlots());
            writeSortedStrs(out, boolUniforms);
            writeIntsByName(out, uniformDefaults);
            writeStr(out, source);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return bytes.toByteArray();
    }

    static PrewarmCache.Stage<GraphicsBindingMap> decode(byte[] data) {
        try {
            final ByteBuffer in = ByteBuffer.wrap(data);
            if (in.getInt() != FORMAT_VERSION) return null;
            final byte[] spirv = readBytes(in);
            final StageReflection reflection = readReflection(in);
            final GraphicsBindingMap bindingMap = new GraphicsBindingMap(readInts(in), readInts(in), readInts(in));
            final Set<String> bools = readStrSet(in);
            final Map<String, int[]> defaults = readIntsByName(in);
            final String source = readStr(in);
            return new PrewarmCache.Stage<>(spirv, reflection, bindingMap, bools, defaults, source);
        } catch (RuntimeException e) {
            return null;
        }
    }

    static byte[] encodeTransform(String source, Set<String> boolUniforms, Map<String, int[]> uniformDefaults) {
        final ByteArrayOutputStream bytes = new ByteArrayOutputStream(source.length() + 256);
        try (DataOutputStream out = new DataOutputStream(bytes)) {
            out.writeInt(FORMAT_VERSION);
            writeStr(out, source);
            writeSortedStrs(out, boolUniforms);
            writeIntsByName(out, uniformDefaults);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return bytes.toByteArray();
    }

    static ShaderTransform.Transformed decodeTransform(byte[] data) {
        try {
            final ByteBuffer in = ByteBuffer.wrap(data);
            if (in.getInt() != FORMAT_VERSION) return null;
            final String source = readStr(in);
            final Set<String> bools = readStrSet(in);
            final Map<String, int[]> defaults = readIntsByName(in);
            return new ShaderTransform.Transformed(source, bools, defaults);
        } catch (RuntimeException e) {
            return null;
        }
    }

    private static void writeReflection(DataOutputStream out, StageReflection r) throws IOException {
        out.writeInt(r.counts().numSamplers());
        out.writeInt(r.counts().numUBOs());
        out.writeInt(r.counts().numStorageBuffers());
        out.writeInt(r.counts().numStorageTextures());
        writeStrList(out, r.samplerNames());
        writeStrList(out, r.unusedSamplerNames());
        writeStrList(out, r.extraUniformNames());
        writeStrList(out, r.storageImageNames());
        out.writeInt(r.uboSize());
        writeList(out, r.uboMembers(), ShaderStageSerializer::writeMember);
        writeList(out, r.inputs(), ShaderStageSerializer::writeVariable);
        writeList(out, r.outputs(), ShaderStageSerializer::writeVariable);
        out.writeInt(r.maxOutputLocation());
        out.writeInt(r.numReadonlyStorageBuffers());
        out.writeInt(r.numReadwriteStorageBuffers());
        out.writeInt(r.numReadonlyStorageTextures());
        out.writeInt(r.numReadwriteStorageTextures());
        out.writeInt(r.blocks().length);
        for (BlockReflection b : r.blocks()) {
            out.writeInt(b.size());
            out.writeInt(b.binding());
            writeList(out, b.members(), ShaderStageSerializer::writeMember);
            out.writeBoolean(b.readOnly());
        }
        writeStrList(out, r.bufferTextureNames());
        out.writeBoolean(r.hasFlatInputs());
    }

    private static StageReflection readReflection(ByteBuffer in) {
        final ResourceCounts counts = new ResourceCounts(in.getInt(), in.getInt(), in.getInt(), in.getInt());
        final List<String> samplerNames = readStrList(in);
        final List<String> unusedSamplerNames = readStrList(in);
        final List<String> extraNames = readStrList(in);
        final List<String> storageImageNames = readStrList(in);
        final int uboSize = in.getInt();
        final List<UboMember> uboMembers = readList(in, ShaderStageSerializer::readMember);
        final List<StageVariable> inputs = readList(in, ShaderStageSerializer::readVariable);
        final List<StageVariable> outputs = readList(in, ShaderStageSerializer::readVariable);
        final int maxOutputLocation = in.getInt();
        final int roBuf = in.getInt();
        final int rwBuf = in.getInt();
        final int roTex = in.getInt();
        final int rwTex = in.getInt();
        final int blockCount = readCount(in);
        final BlockReflection[] blocks = new BlockReflection[blockCount];
        for (int b = 0; b < blockCount; b++) {
            blocks[b] = new BlockReflection(in.getInt(), in.getInt(), readList(in, ShaderStageSerializer::readMember), in.get() != 0);
        }
        final List<String> bufferTextureNames = readStrList(in);
        return new StageReflection(counts, samplerNames, unusedSamplerNames, extraNames, storageImageNames, uboSize, uboMembers, inputs, outputs,
            maxOutputLocation, roBuf, rwBuf, roTex, rwTex, blocks, bufferTextureNames, in.get() != 0);
    }

    private static void writeVariable(DataOutputStream out, StageVariable v) throws IOException {
        writeStr(out, v.name());
        out.writeInt(v.location());
        out.writeInt(v.locationCount());
        out.writeInt(v.binaryOffset());
        out.writeBoolean(v.patch());
        out.writeInt(v.vecSize());
        out.writeInt(v.baseType());
    }

    private static StageVariable readVariable(ByteBuffer in) {
        return new StageVariable(readStr(in), in.getInt(), in.getInt(), in.getInt(), in.get() != 0, in.getInt(), in.getInt());
    }

    private static void writeMember(DataOutputStream out, UboMember m) throws IOException {
        writeStr(out, m.name());
        out.writeInt(m.offset());
        out.writeInt(m.size());
        out.writeInt(m.arrayStride());
        out.writeInt(m.vectorSize());
        out.writeInt(m.columns());
        out.writeInt(m.baseType());
        out.writeInt(m.arrayLen());
    }

    private static UboMember readMember(ByteBuffer in) {
        return new UboMember(readStr(in), in.getInt(), in.getInt(), in.getInt(), in.getInt(), in.getInt(), in.getInt(), in.getInt());
    }

    private static <T> void writeList(DataOutputStream out, List<T> list, Writer<T> writer) throws IOException {
        out.writeInt(list.size());
        for (T t : list) writer.write(out, t);
    }

    private static <T> List<T> readList(ByteBuffer in, Reader<T> reader) {
        final int n = readCount(in);
        final List<T> out = new ArrayList<>(n);
        for (int i = 0; i < n; i++) out.add(reader.read(in));
        return out;
    }

    private static void writeStrList(DataOutputStream out, List<String> list) throws IOException {
        writeList(out, list, ShaderCacheIO::writeStr);
    }

    private static List<String> readStrList(ByteBuffer in) {
        return readList(in, ShaderCacheIO::readStr);
    }
}
