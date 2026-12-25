package com.gtnewhorizons.angelica.spirv.reflect;

import com.gtnewhorizons.angelica.glsm.shader.ShaderCacheIO;

import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.List;

import static com.gtnewhorizons.angelica.glsm.shader.ShaderCacheIO.readCount;
import static com.gtnewhorizons.angelica.glsm.shader.ShaderCacheIO.readStr;
import static com.gtnewhorizons.angelica.glsm.shader.ShaderCacheIO.writeStr;

public final class StageReflectionCodec {

    private interface Reader<T> {
        T read(ByteBuffer in);
    }

    private interface Writer<T> {
        void write(DataOutputStream out, T value) throws IOException;
    }

    private StageReflectionCodec() {}

    public static void write(DataOutputStream out, StageReflection r) throws IOException {
        out.writeInt(r.counts().numSamplers());
        out.writeInt(r.counts().numUBOs());
        out.writeInt(r.counts().numStorageBuffers());
        out.writeInt(r.counts().numStorageTextures());
        writeStrList(out, r.samplerNames());
        writeStrList(out, r.unusedSamplerNames());
        writeStrList(out, r.extraUniformNames());
        writeStrList(out, r.storageImageNames());
        out.writeInt(r.uboSize());
        writeList(out, r.uboMembers(), StageReflectionCodec::writeMember);
        writeList(out, r.inputs(), StageReflectionCodec::writeVariable);
        writeList(out, r.outputs(), StageReflectionCodec::writeVariable);
        out.writeInt(r.maxOutputLocation());
        out.writeInt(r.numReadonlyStorageBuffers());
        out.writeInt(r.numReadwriteStorageBuffers());
        out.writeInt(r.numReadonlyStorageTextures());
        out.writeInt(r.numReadwriteStorageTextures());
        out.writeInt(r.blocks().length);
        for (BlockReflection b : r.blocks()) {
            out.writeInt(b.size());
            out.writeInt(b.binding());
            writeList(out, b.members(), StageReflectionCodec::writeMember);
            out.writeBoolean(b.readOnly());
        }
        writeStrList(out, r.bufferTextureNames());
        out.writeBoolean(r.hasFlatInputs());
    }

    public static StageReflection read(ByteBuffer in) {
        final ResourceCounts counts = new ResourceCounts(in.getInt(), in.getInt(), in.getInt(), in.getInt());
        final List<String> samplerNames = readStrList(in);
        final List<String> unusedSamplerNames = readStrList(in);
        final List<String> extraNames = readStrList(in);
        final List<String> storageImageNames = readStrList(in);
        final int uboSize = in.getInt();
        final List<UboMember> uboMembers = readList(in, StageReflectionCodec::readMember);
        final List<StageVariable> inputs = readList(in, StageReflectionCodec::readVariable);
        final List<StageVariable> outputs = readList(in, StageReflectionCodec::readVariable);
        final int maxOutputLocation = in.getInt();
        final int roBuf = in.getInt();
        final int rwBuf = in.getInt();
        final int roTex = in.getInt();
        final int rwTex = in.getInt();
        final int blockCount = readCount(in);
        final BlockReflection[] blocks = new BlockReflection[blockCount];
        for (int b = 0; b < blockCount; b++) {
            blocks[b] = new BlockReflection(in.getInt(), in.getInt(), readList(in, StageReflectionCodec::readMember), in.get() != 0);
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
