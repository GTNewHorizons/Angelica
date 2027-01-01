package com.gtnewhorizons.angelica.vulkan.shader;

import com.gtnewhorizons.angelica.glsm.shader.ShaderType;
import com.gtnewhorizons.angelica.spirv.transform.SamplerOverflow;
import com.gtnewhorizons.angelica.vulkan.device.DeviceFeature;
import it.unimi.dsi.fastutil.ints.IntList;
import it.unimi.dsi.fastutil.ints.IntLists;
import org.jetbrains.annotations.Nullable;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL12;
import org.lwjgl.opengl.GL13;
import org.lwjgl.opengl.GL30;
import org.lwjgl.opengl.GL31;
import org.lwjgl.opengl.GL40;
import org.lwjgl.util.spvc.Spv;
import org.lwjgl.util.spvc.Spvc;
import org.lwjgl.vulkan.VK10;

import java.util.List;
import java.util.Map;
import java.util.Set;

public record StageLayout(@Nullable ShaderType stage, List<Resource> resources, List<Varying> inputs, List<Varying> outputs, Map<String, Integer> uniformLocations, List<Attribute> attributes, Set<String> readUniforms, Set<DeviceFeature> features, IntList unknownCapabilities, int traits, long executionModes) {

    public static final int WRITES_POINT_SIZE = 1;
    public static final int GEOMETRY_FOR_PRIMITIVE_ID = 1 << 1;
    public static final int WRITES_VIEWPORT_INDEX = 1 << 2;
    public static final int READS_BASE_VERTEX = 1 << 3;
    public static final int READS_POINT_COORD = 1 << 4;
    private static final int CLIP_DISTANCES_SHIFT = 5;

    public static final int NO_BINDING = -1;
    public static final IntList NO_CAPABILITY = IntLists.emptyList();

    public static final StageLayout EMPTY = new StageLayout(null, List.of(), List.of(), List.of(), Map.of(), List.of(), Set.of(), Set.of(), NO_CAPABILITY, 0, 0L);

    public enum Kind {
        SAMPLER,
        BUFFER_TEXTURE,
        TEXTURE,
        STORAGE_IMAGE,
        BUFFER_IMAGE,
        STORAGE_BUFFER,
        ATOMIC_COUNTER,
        DEFAULT_BLOCK,
        UNIFORM_BLOCK;

        public boolean isTexture() {
            return this == SAMPLER || this == BUFFER_TEXTURE || this == TEXTURE;
        }

        public boolean isImage() {
            return this == STORAGE_IMAGE || this == BUFFER_IMAGE;
        }

        public boolean isStorageBuffer() {
            return this == STORAGE_BUFFER || this == ATOMIC_COUNTER;
        }

        public boolean isUniformBlock() {
            return this == DEFAULT_BLOCK || this == UNIFORM_BLOCK;
        }

        public boolean isBuffer() {
            return isStorageBuffer() || isUniformBlock();
        }

        int descriptorType() {
            return switch (this) {
                case SAMPLER -> VK10.VK_DESCRIPTOR_TYPE_COMBINED_IMAGE_SAMPLER;
                case BUFFER_TEXTURE -> VK10.VK_DESCRIPTOR_TYPE_UNIFORM_TEXEL_BUFFER;
                case TEXTURE -> VK10.VK_DESCRIPTOR_TYPE_SAMPLED_IMAGE;
                case STORAGE_IMAGE -> VK10.VK_DESCRIPTOR_TYPE_STORAGE_IMAGE;
                case BUFFER_IMAGE -> VK10.VK_DESCRIPTOR_TYPE_STORAGE_TEXEL_BUFFER;
                case STORAGE_BUFFER, ATOMIC_COUNTER -> VK10.VK_DESCRIPTOR_TYPE_STORAGE_BUFFER;
                case DEFAULT_BLOCK, UNIFORM_BLOCK -> VK10.VK_DESCRIPTOR_TYPE_UNIFORM_BUFFER;
            };
        }
    }

    public record ImageType(int dimension, boolean arrayed, boolean depth, boolean multisampled, int sampledType, int format) {

        boolean sameTypeAs(ImageType other) {
            return dimension == other.dimension && arrayed == other.arrayed && depth == other.depth && multisampled == other.multisampled && sampledType == other.sampledType;
        }

        public int glTarget() {
            return switch (dimension) {
                case Spv.SpvDim1D -> arrayed ? GL30.GL_TEXTURE_1D_ARRAY : GL11.GL_TEXTURE_1D;
                case Spv.SpvDim2D -> arrayed ? GL30.GL_TEXTURE_2D_ARRAY : GL11.GL_TEXTURE_2D;
                case Spv.SpvDim3D -> GL12.GL_TEXTURE_3D;
                case Spv.SpvDimCube -> arrayed ? GL40.GL_TEXTURE_CUBE_MAP_ARRAY : GL13.GL_TEXTURE_CUBE_MAP;
                case Spv.SpvDimBuffer -> GL31.GL_TEXTURE_BUFFER;
                default -> throw new UnsupportedOperationException("SPIR-V image dimension " + dimension + " has no GL texture target");
            };
        }

        String glslName(boolean image) {
            final String prefix = switch (sampledType) {
                case Spvc.SPVC_BASETYPE_INT32 -> "i";
                case Spvc.SPVC_BASETYPE_UINT32 -> "u";
                default -> "";
            };
            final String shape = switch (dimension) {
                case Spv.SpvDim1D -> "1D";
                case Spv.SpvDim2D -> "2D";
                case Spv.SpvDim3D -> "3D";
                case Spv.SpvDimCube -> "Cube";
                case Spv.SpvDimBuffer -> "Buffer";
                default -> "Dim" + dimension;
            };
            return prefix + (image ? "image" : "sampler") + shape + (multisampled ? "MS" : "") + (arrayed ? "Array" : "") + (depth ? "Shadow" : "");
        }
    }

    public record Resource(int spirvId, Kind kind, String name, int dimensions, int count, int size, int signature, @Nullable ImageType image, int explicitBinding, boolean readable, boolean writable, boolean active) {

        public boolean array() {
            return dimensions > 0;
        }

        public String glName() {
            return StageLayout.glName(kind, name);
        }
    }

    public record Varying(String name, boolean block, int component, int index, boolean located, boolean active, int signature, long memberLocations) {}

    public record Attribute(String name, int baseType, int rows, int columns, int size, boolean array) {}

    static String glName(Kind kind, String name) {
        return kind == Kind.TEXTURE ? SamplerOverflow.originalName(name) : name;
    }

    public boolean has(int trait) {
        return (traits & trait) != 0;
    }

    static int clipDistancesTrait(int count) {
        return count << CLIP_DISTANCES_SHIFT;
    }

    public int clipDistances() {
        return traits >>> CLIP_DISTANCES_SHIFT;
    }

    public boolean hasMode(int spvExecutionMode) {
        return (executionModes >>> spvExecutionMode & 1L) != 0L;
    }

    public static String stageName(ShaderType stage) {
        return switch (stage) {
            case VERTEX -> "vertex";
            case TESSELATION_CONTROL -> "tessellation control";
            case TESSELATION_EVAL -> "tessellation evaluation";
            case GEOMETRY -> "geometry";
            case FRAGMENT -> "fragment";
            case COMPUTE -> "compute";
        };
    }

    public static int vkStage(ShaderType stage) {
        return switch (stage) {
            case VERTEX -> VK10.VK_SHADER_STAGE_VERTEX_BIT;
            case TESSELATION_CONTROL -> VK10.VK_SHADER_STAGE_TESSELLATION_CONTROL_BIT;
            case TESSELATION_EVAL -> VK10.VK_SHADER_STAGE_TESSELLATION_EVALUATION_BIT;
            case GEOMETRY -> VK10.VK_SHADER_STAGE_GEOMETRY_BIT;
            case FRAGMENT -> VK10.VK_SHADER_STAGE_FRAGMENT_BIT;
            case COMPUTE -> VK10.VK_SHADER_STAGE_COMPUTE_BIT;
        };
    }
}
