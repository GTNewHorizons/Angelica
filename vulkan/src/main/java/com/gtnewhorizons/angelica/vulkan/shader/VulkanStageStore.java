package com.gtnewhorizons.angelica.vulkan.shader;

import com.gtnewhorizons.angelica.glsm.shader.ShaderType;
import com.gtnewhorizons.angelica.spirv.prewarm.StageStore;
import com.gtnewhorizons.angelica.spirv.transform.TransformOptions;
import com.gtnewhorizons.angelica.vulkan.device.DeviceFeature;
import com.gtnewhorizons.angelica.vulkan.shader.StageLayout.Attribute;
import com.gtnewhorizons.angelica.vulkan.shader.StageLayout.ImageType;
import com.gtnewhorizons.angelica.vulkan.shader.StageLayout.Kind;
import com.gtnewhorizons.angelica.vulkan.shader.StageLayout.Resource;
import com.gtnewhorizons.angelica.vulkan.shader.StageLayout.Varying;
import it.unimi.dsi.fastutil.ints.IntArrayList;
import it.unimi.dsi.fastutil.ints.IntList;

import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

import static com.gtnewhorizons.angelica.glsm.shader.ShaderCacheIO.readCount;
import static com.gtnewhorizons.angelica.glsm.shader.ShaderCacheIO.readStr;
import static com.gtnewhorizons.angelica.glsm.shader.ShaderCacheIO.readStrSet;
import static com.gtnewhorizons.angelica.glsm.shader.ShaderCacheIO.writeSortedStrs;
import static com.gtnewhorizons.angelica.glsm.shader.ShaderCacheIO.writeStr;

public final class VulkanStageStore extends StageStore<StageLayout> {

    private static final int FORMAT_VERSION = 2;

    public VulkanStageStore(TransformOptions options) {
        super("vk", FORMAT_VERSION, options);
    }

    private static void writeVaryings(DataOutputStream out, List<Varying> varyings) throws IOException {
        out.writeInt(varyings.size());
        for (Varying v : varyings) {
            writeStr(out, v.name());
            out.writeBoolean(v.block());
            out.writeInt(v.component());
            out.writeInt(v.index());
            out.writeBoolean(v.located());
            out.writeBoolean(v.active());
            out.writeInt(v.signature());
            out.writeLong(v.memberLocations());
        }
    }

    private static List<Varying> readVaryings(ByteBuffer in) {
        final int count = readCount(in);
        final List<Varying> varyings = new ArrayList<>(count);
        for (int i = 0; i < count; i++) {
            varyings.add(new Varying(readStr(in), in.get() != 0, in.getInt(), in.getInt(), in.get() != 0, in.get() != 0, in.getInt(), in.getLong()));
        }
        return List.copyOf(varyings);
    }

    @Override
    protected void writeBindings(DataOutputStream out, StageLayout layout) throws IOException {
        writeStr(out, layout.stage() == null ? null : layout.stage().name());
        out.writeInt(layout.resources().size());
        for (Resource r : layout.resources()) {
            out.writeInt(r.spirvId());
            writeStr(out, r.kind().name());
            writeStr(out, r.name());
            out.writeInt(r.dimensions());
            out.writeInt(r.count());
            out.writeInt(r.size());
            out.writeInt(r.signature());
            final ImageType image = r.image();
            out.writeBoolean(image != null);
            if (image != null) {
                out.writeInt(image.dimension());
                out.writeBoolean(image.arrayed());
                out.writeBoolean(image.depth());
                out.writeBoolean(image.multisampled());
                out.writeInt(image.sampledType());
                out.writeInt(image.format());
            }
            out.writeInt(r.explicitBinding());
            out.writeBoolean(r.readable());
            out.writeBoolean(r.writable());
            out.writeBoolean(r.active());
        }
        writeVaryings(out, layout.inputs());
        writeVaryings(out, layout.outputs());
        out.writeInt(layout.uniformLocations().size());
        for (Map.Entry<String, Integer> e : new TreeMap<>(layout.uniformLocations()).entrySet()) {
            writeStr(out, e.getKey());
            out.writeInt(e.getValue());
        }
        out.writeInt(layout.attributes().size());
        for (Attribute a : layout.attributes()) {
            writeStr(out, a.name());
            out.writeInt(a.baseType());
            out.writeInt(a.rows());
            out.writeInt(a.columns());
            out.writeInt(a.size());
            out.writeBoolean(a.array());
        }
        writeSortedStrs(out, layout.readUniforms());
        out.writeInt(layout.features().size());
        for (DeviceFeature feature : layout.features()) {
            writeStr(out, feature.name());
        }
        out.writeInt(layout.unknownCapabilities().size());
        for (int i = 0; i < layout.unknownCapabilities().size(); i++) {
            out.writeInt(layout.unknownCapabilities().getInt(i));
        }
        out.writeInt(layout.traits());
        out.writeLong(layout.executionModes());
    }

    @Override
    protected StageLayout readBindings(ByteBuffer in) {
        final String stage = readStr(in);
        final int resourceCount = readCount(in);
        final List<Resource> resources = new ArrayList<>(resourceCount);
        for (int i = 0; i < resourceCount; i++) {
            final int id = in.getInt();
            final Kind kind = Kind.valueOf(readStr(in));
            final String name = readStr(in);
            final int dimensions = in.getInt();
            final int count = in.getInt();
            final int size = in.getInt();
            final int signature = in.getInt();
            final ImageType image = in.get() == 0 ? null : new ImageType(in.getInt(), in.get() != 0, in.get() != 0, in.get() != 0, in.getInt(), in.getInt());
            resources.add(new Resource(id, kind, name, dimensions, count, size, signature, image, in.getInt(), in.get() != 0, in.get() != 0, in.get() != 0));
        }
        final List<Varying> inputs = readVaryings(in);
        final List<Varying> outputs = readVaryings(in);
        final Map<String, Integer> uniformLocations = new HashMap<>();
        for (int i = readCount(in); i > 0; i--) {
            uniformLocations.put(readStr(in), in.getInt());
        }
        final int attributeCount = readCount(in);
        final List<Attribute> attributes = new ArrayList<>(attributeCount);
        for (int i = 0; i < attributeCount; i++) {
            attributes.add(new Attribute(readStr(in), in.getInt(), in.getInt(), in.getInt(), in.getInt(), in.get() != 0));
        }
        final Set<String> readUniforms = readStrSet(in);
        final Set<DeviceFeature> features = EnumSet.noneOf(DeviceFeature.class);
        for (int i = readCount(in); i > 0; i--) {
            features.add(DeviceFeature.valueOf(readStr(in)));
        }
        final IntList unknownCapabilities = new IntArrayList();
        for (int i = readCount(in); i > 0; i--) {
            unknownCapabilities.add(in.getInt());
        }
        return new StageLayout(stage == null ? null : ShaderType.valueOf(stage), List.copyOf(resources), inputs, outputs, Map.copyOf(uniformLocations), List.copyOf(attributes), readUniforms,
            Collections.unmodifiableSet(features), unknownCapabilities, in.getInt(), in.getLong());
    }
}
