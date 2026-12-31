package com.gtnewhorizons.angelica.vulkan.pipeline;

import com.gtnewhorizons.angelica.vulkan.shader.ProgramStages.RasterPrimitive;
import org.jetbrains.annotations.Nullable;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL32;
import org.lwjgl.vulkan.VK10;

public final class Topology {

    public static final int CLASS_POINT = VK10.VK_PRIMITIVE_TOPOLOGY_POINT_LIST;
    public static final int CLASS_LINE = VK10.VK_PRIMITIVE_TOPOLOGY_LINE_LIST;
    public static final int CLASS_TRIANGLE = VK10.VK_PRIMITIVE_TOPOLOGY_TRIANGLE_LIST;
    public static final int CLASS_LINE_ADJACENCY = VK10.VK_PRIMITIVE_TOPOLOGY_LINE_LIST_WITH_ADJACENCY;
    public static final int CLASS_TRIANGLE_ADJACENCY = VK10.VK_PRIMITIVE_TOPOLOGY_TRIANGLE_LIST_WITH_ADJACENCY;

    private Topology() {}

    public static int vk(int mode) {
        return switch (mode) {
            case GL11.GL_POINTS -> VK10.VK_PRIMITIVE_TOPOLOGY_POINT_LIST;
            case GL11.GL_LINES -> VK10.VK_PRIMITIVE_TOPOLOGY_LINE_LIST;
            case GL11.GL_LINE_STRIP -> VK10.VK_PRIMITIVE_TOPOLOGY_LINE_STRIP;
            case GL11.GL_TRIANGLES -> VK10.VK_PRIMITIVE_TOPOLOGY_TRIANGLE_LIST;
            case GL11.GL_TRIANGLE_STRIP -> VK10.VK_PRIMITIVE_TOPOLOGY_TRIANGLE_STRIP;
            case GL11.GL_TRIANGLE_FAN -> VK10.VK_PRIMITIVE_TOPOLOGY_TRIANGLE_FAN;
            case GL32.GL_LINES_ADJACENCY -> VK10.VK_PRIMITIVE_TOPOLOGY_LINE_LIST_WITH_ADJACENCY;
            case GL32.GL_LINE_STRIP_ADJACENCY -> VK10.VK_PRIMITIVE_TOPOLOGY_LINE_STRIP_WITH_ADJACENCY;
            case GL32.GL_TRIANGLES_ADJACENCY -> VK10.VK_PRIMITIVE_TOPOLOGY_TRIANGLE_LIST_WITH_ADJACENCY;
            case GL32.GL_TRIANGLE_STRIP_ADJACENCY -> VK10.VK_PRIMITIVE_TOPOLOGY_TRIANGLE_STRIP_WITH_ADJACENCY;
            default -> throw new UnsupportedOperationException("GL primitive mode without a Vulkan topology: 0x" + Integer.toHexString(mode));
        };
    }

    public static int topologyClass(int vkTopology) {
        return switch (vkTopology) {
            case VK10.VK_PRIMITIVE_TOPOLOGY_POINT_LIST -> CLASS_POINT;
            case VK10.VK_PRIMITIVE_TOPOLOGY_LINE_LIST, VK10.VK_PRIMITIVE_TOPOLOGY_LINE_STRIP -> CLASS_LINE;
            case VK10.VK_PRIMITIVE_TOPOLOGY_TRIANGLE_LIST, VK10.VK_PRIMITIVE_TOPOLOGY_TRIANGLE_STRIP, VK10.VK_PRIMITIVE_TOPOLOGY_TRIANGLE_FAN -> CLASS_TRIANGLE;
            case VK10.VK_PRIMITIVE_TOPOLOGY_LINE_LIST_WITH_ADJACENCY, VK10.VK_PRIMITIVE_TOPOLOGY_LINE_STRIP_WITH_ADJACENCY -> CLASS_LINE_ADJACENCY;
            case VK10.VK_PRIMITIVE_TOPOLOGY_TRIANGLE_LIST_WITH_ADJACENCY, VK10.VK_PRIMITIVE_TOPOLOGY_TRIANGLE_STRIP_WITH_ADJACENCY -> CLASS_TRIANGLE_ADJACENCY;
            default -> throw new IllegalArgumentException("Unknown topology " + vkTopology);
        };
    }

    public static int rasterClass(@Nullable RasterPrimitive emitted, int topologyClass) {
        if (emitted == null) {
            return switch (topologyClass) {
                case CLASS_LINE_ADJACENCY -> CLASS_LINE;
                case CLASS_TRIANGLE_ADJACENCY -> CLASS_TRIANGLE;
                default -> topologyClass;
            };
        }
        return switch (emitted) {
            case POINTS -> CLASS_POINT;
            case LINES -> CLASS_LINE;
            case TRIANGLES -> CLASS_TRIANGLE;
        };
    }
}
