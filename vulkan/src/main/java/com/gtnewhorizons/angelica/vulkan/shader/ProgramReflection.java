package com.gtnewhorizons.angelica.vulkan.shader;

import com.gtnewhorizons.angelica.glsm.shader.GlslVulkanPreprocess;
import com.gtnewhorizons.angelica.glsm.shader.ShaderType;
import com.gtnewhorizons.angelica.spirv.link.GlslTypes;
import com.gtnewhorizons.angelica.spirv.link.UniformMemberInfo;
import com.gtnewhorizons.angelica.vulkan.shader.StageLayout.Attribute;
import it.unimi.dsi.fastutil.objects.Object2IntMap;
import it.unimi.dsi.fastutil.objects.Object2IntOpenHashMap;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL12;
import org.lwjgl.opengl.GL13;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL30;
import org.lwjgl.opengl.GL31;
import org.lwjgl.opengl.GL32;
import org.lwjgl.opengl.GL40;
import org.lwjgl.opengl.GL42;
import org.lwjgl.util.spvc.Spv;
import org.lwjgl.util.spvc.Spvc;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

public final class ProgramReflection {

    public record Variable(String name, int location, int type, int size, boolean array, int locationsPerElement) {

        public String glName() {
            return array ? name + "[0]" : name;
        }
    }

    public final List<Variable> uniforms = new ArrayList<>();
    public final List<Variable> attributes = new ArrayList<>();
    public boolean geometry;
    public int geometryInput;

    private final Object2IntOpenHashMap<String> uniformLocations = new Object2IntOpenHashMap<>();
    private final Object2IntOpenHashMap<String> attributeLocations = new Object2IntOpenHashMap<>();

    static ProgramReflection of(ProgramExecutable executable, List<StageLayout> stages) {
        final ProgramReflection out = new ProgramReflection();
        final Set<String> read = new HashSet<>();
        for (StageLayout stage : stages) {
            read.addAll(stage.readUniforms());
            out.addStage(executable, stage);
        }
        out.addUniforms(executable, read);
        for (Variable v : out.uniforms) {
            if (v.type == GlslTypes.UNKNOWN) throw new LinkRejectedException("Uniform '" + v.name + "' has a type that the Vulkan backend does not support");
        }
        out.attributes.sort(Comparator.comparingInt(Variable::location));
        index(out.uniforms, out.uniformLocations);
        index(out.attributes, out.attributeLocations);
        return out;
    }

    private static void index(List<Variable> variables, Object2IntOpenHashMap<String> into) {
        into.defaultReturnValue(-1);
        for (Variable v : variables) {
            if (v.location >= 0) into.put(v.name, v.location);
        }
        for (Variable v : variables) {
            if (!v.array || v.location < 0) continue;
            for (int i = 0; i < v.size; i++) {
                into.putIfAbsent(v.name + "[" + i + "]", v.location + i * v.locationsPerElement);
            }
        }
    }

    public int uniformLocation(String name) {
        return uniformLocations.getInt(name);
    }

    public int attributeLocation(String name) {
        return attributeLocations.getInt(name);
    }

    private void addUniforms(ProgramExecutable executable, Set<String> read) {
        for (Object2IntMap.Entry<String> e : executable.nameToLocation.object2IntEntrySet()) {
            final String name = e.getKey();
            final int location = e.getIntValue();
            if (location < 0 || name.startsWith(GlslVulkanPreprocess.BUFFER_TEXTURE_COMPONENTS_PREFIX)) continue;
            final int size = executable.arrayLenBySlot[location];
            final int type;
            boolean array = size > 1;
            if (executable.unitsAt(location) != null) {
                final ProgramExecutable.OpaqueBinding binding = opaque(executable, name);
                type = opaqueType(binding.layout().image(), binding.layout().kind().isImage());
                array |= binding.layout().array();
            } else {
                final UniformMemberInfo info = executable.memberInfo(location);
                if (info == null || !read.contains(blockMember(name))) continue;
                type = GlslTypes.of(info.baseType(), info.vectorSize(), info.columns(), executable.boolUniforms.contains(name));
                array |= info.arrayStride() > 0;
            }
            uniforms.add(new Variable(originalName(name), location, type, size, array, 1));
        }
        uniforms.sort(Comparator.comparingInt(Variable::location));
    }

    private static String blockMember(String name) {
        int end = 0;
        while (end < name.length() && name.charAt(end) != '.' && name.charAt(end) != '[') {
            end++;
        }
        return name.substring(0, end);
    }

    private static String originalName(String name) {
        return name.replace(GlslVulkanPreprocess.RESERVED_RENAMED_PREFIX, "").replace(GlslVulkanPreprocess.SAMPLER_RENAMED, "sampler");
    }

    private static ProgramExecutable.OpaqueBinding opaque(ProgramExecutable executable, String name) {
        for (ProgramExecutable.OpaqueBinding b : executable.resources) {
            if (b.layout().glName().equals(name)) return b;
        }
        throw new IllegalStateException("No binding for the uniform " + name);
    }

    private void addStage(ProgramExecutable executable, StageLayout stage) {
        for (Attribute a : stage.attributes()) {
            final int location = executable.resolvedAttribLocations.getInt(a.name());
            if (location >= 0) attributes.add(new Variable(originalName(a.name()), location, GlslTypes.of(a.baseType(), a.rows(), a.columns(), false), a.size(), a.array(), a.columns()));
        }
        if (stage.stage() != ShaderType.GEOMETRY) return;
        geometry = true;
        if (stage.hasMode(Spv.SpvExecutionModeInputPoints)) geometryInput = GL11.GL_POINTS;
        else if (stage.hasMode(Spv.SpvExecutionModeInputLines)) geometryInput = GL11.GL_LINES;
        else if (stage.hasMode(Spv.SpvExecutionModeInputLinesAdjacency)) geometryInput = GL32.GL_LINES_ADJACENCY;
        else if (stage.hasMode(Spv.SpvExecutionModeInputTrianglesAdjacency)) geometryInput = GL32.GL_TRIANGLES_ADJACENCY;
        else geometryInput = GL11.GL_TRIANGLES;
    }

    static int opaqueType(StageLayout.ImageType image, boolean storage) {
        final boolean signed = image.sampledType() == Spvc.SPVC_BASETYPE_INT32;
        final boolean unsigned = image.sampledType() == Spvc.SPVC_BASETYPE_UINT32;
        final int target = image.glTarget();
        final int type = storage ? imageType(target, signed, unsigned) : samplerType(target, signed, unsigned, image.depth());
        if (type == 0) throw new UnsupportedOperationException("No GL uniform type for " + image);
        return type;
    }

    private static int typed(boolean signed, boolean unsigned, int ifSigned, int ifUnsigned, int otherwise) {
        if (signed) return ifSigned;
        return unsigned ? ifUnsigned : otherwise;
    }

    private static int samplerType(int target, boolean signed, boolean unsigned, boolean shadow) {
        return switch (target) {
            case GL11.GL_TEXTURE_1D -> typed(signed, unsigned, GL30.GL_INT_SAMPLER_1D, GL30.GL_UNSIGNED_INT_SAMPLER_1D, shadow ? GL20.GL_SAMPLER_1D_SHADOW : GL20.GL_SAMPLER_1D);
            case GL11.GL_TEXTURE_2D -> typed(signed, unsigned, GL30.GL_INT_SAMPLER_2D, GL30.GL_UNSIGNED_INT_SAMPLER_2D, shadow ? GL20.GL_SAMPLER_2D_SHADOW : GL20.GL_SAMPLER_2D);
            case GL12.GL_TEXTURE_3D -> typed(signed, unsigned, GL30.GL_INT_SAMPLER_3D, GL30.GL_UNSIGNED_INT_SAMPLER_3D, GL20.GL_SAMPLER_3D);
            case GL13.GL_TEXTURE_CUBE_MAP -> typed(signed, unsigned, GL30.GL_INT_SAMPLER_CUBE, GL30.GL_UNSIGNED_INT_SAMPLER_CUBE, shadow ? GL30.GL_SAMPLER_CUBE_SHADOW : GL20.GL_SAMPLER_CUBE);
            case GL31.GL_TEXTURE_BUFFER -> typed(signed, unsigned, GL31.GL_INT_SAMPLER_BUFFER, GL31.GL_UNSIGNED_INT_SAMPLER_BUFFER, GL31.GL_SAMPLER_BUFFER);
            case GL30.GL_TEXTURE_1D_ARRAY -> typed(signed, unsigned, GL30.GL_INT_SAMPLER_1D_ARRAY, GL30.GL_UNSIGNED_INT_SAMPLER_1D_ARRAY, shadow ? GL30.GL_SAMPLER_1D_ARRAY_SHADOW : GL30.GL_SAMPLER_1D_ARRAY);
            case GL30.GL_TEXTURE_2D_ARRAY -> typed(signed, unsigned, GL30.GL_INT_SAMPLER_2D_ARRAY, GL30.GL_UNSIGNED_INT_SAMPLER_2D_ARRAY, shadow ? GL30.GL_SAMPLER_2D_ARRAY_SHADOW : GL30.GL_SAMPLER_2D_ARRAY);
            case GL40.GL_TEXTURE_CUBE_MAP_ARRAY -> typed(signed, unsigned, GL40.GL_INT_SAMPLER_CUBE_MAP_ARRAY, GL40.GL_UNSIGNED_INT_SAMPLER_CUBE_MAP_ARRAY, shadow ? GL40.GL_SAMPLER_CUBE_MAP_ARRAY_SHADOW : GL40.GL_SAMPLER_CUBE_MAP_ARRAY);
            default -> 0;
        };
    }

    private static int imageType(int target, boolean signed, boolean unsigned) {
        return switch (target) {
            case GL11.GL_TEXTURE_1D -> typed(signed, unsigned, GL42.GL_INT_IMAGE_1D, GL42.GL_UNSIGNED_INT_IMAGE_1D, GL42.GL_IMAGE_1D);
            case GL11.GL_TEXTURE_2D -> typed(signed, unsigned, GL42.GL_INT_IMAGE_2D, GL42.GL_UNSIGNED_INT_IMAGE_2D, GL42.GL_IMAGE_2D);
            case GL12.GL_TEXTURE_3D -> typed(signed, unsigned, GL42.GL_INT_IMAGE_3D, GL42.GL_UNSIGNED_INT_IMAGE_3D, GL42.GL_IMAGE_3D);
            case GL13.GL_TEXTURE_CUBE_MAP -> typed(signed, unsigned, GL42.GL_INT_IMAGE_CUBE, GL42.GL_UNSIGNED_INT_IMAGE_CUBE, GL42.GL_IMAGE_CUBE);
            case GL31.GL_TEXTURE_BUFFER -> typed(signed, unsigned, GL42.GL_INT_IMAGE_BUFFER, GL42.GL_UNSIGNED_INT_IMAGE_BUFFER, GL42.GL_IMAGE_BUFFER);
            case GL30.GL_TEXTURE_1D_ARRAY -> typed(signed, unsigned, GL42.GL_INT_IMAGE_1D_ARRAY, GL42.GL_UNSIGNED_INT_IMAGE_1D_ARRAY, GL42.GL_IMAGE_1D_ARRAY);
            case GL30.GL_TEXTURE_2D_ARRAY -> typed(signed, unsigned, GL42.GL_INT_IMAGE_2D_ARRAY, GL42.GL_UNSIGNED_INT_IMAGE_2D_ARRAY, GL42.GL_IMAGE_2D_ARRAY);
            case GL40.GL_TEXTURE_CUBE_MAP_ARRAY -> typed(signed, unsigned, GL42.GL_INT_IMAGE_CUBE_MAP_ARRAY, GL42.GL_UNSIGNED_INT_IMAGE_CUBE_MAP_ARRAY, GL42.GL_IMAGE_CUBE_MAP_ARRAY);
            default -> 0;
        };
    }
}
