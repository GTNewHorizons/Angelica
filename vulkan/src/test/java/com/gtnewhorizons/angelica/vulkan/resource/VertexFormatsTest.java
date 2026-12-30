package com.gtnewhorizons.angelica.vulkan.resource;

import com.gtnewhorizons.angelica.glsm.GLTypes;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL12;
import org.lwjgl.opengl.GL30;
import org.lwjgl.opengl.GL33;
import org.lwjgl.vulkan.VK10;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.params.provider.Arguments.arguments;

class VertexFormatsTest {

    private static final int VERTEX = VK10.VK_FORMAT_FEATURE_VERTEX_BUFFER_BIT;
    private static final VertexFormats FULL = new VertexFormats(_ -> VERTEX);

    static Stream<Arguments> componentTypes() {
        final List<Arguments> rows = new ArrayList<>();
        final int[] integers = {GL11.GL_BYTE, GL11.GL_UNSIGNED_BYTE, GL11.GL_SHORT, GL11.GL_UNSIGNED_SHORT, GL11.GL_INT, GL11.GL_UNSIGNED_INT};
        for (int size = 1; size <= 4; size++) {
            for (int type : integers) {
                final boolean signed = type == GL11.GL_BYTE || type == GL11.GL_SHORT || type == GL11.GL_INT;
                rows.add(arguments(size, type, false, true, signed ? "SINT" : "UINT"));
                if (GLTypes.sizeBytes(type) == 4) continue;
                rows.add(arguments(size, type, true, false, signed ? "SNORM" : "UNORM"));
                rows.add(arguments(size, type, false, false, signed ? "SSCALED" : "USCALED"));
            }
            for (int type : new int[] {GL30.GL_HALF_FLOAT, GL11.GL_FLOAT}) {
                rows.add(arguments(size, type, false, false, "SFLOAT"));
                rows.add(arguments(size, type, true, false, "SFLOAT"));
            }
        }
        return rows.stream();
    }

    @ParameterizedTest
    @MethodSource("componentTypes")
    void theFormatHasTheAttributesComponents(int size, int type, boolean normalized, boolean integer, String suffix) {
        final int format = FULL.resolve(size, type, normalized, integer);
        final List<Integer> bits = VkFormatNames.components(format).stream().map(VkFormatNames.Component::bits).toList();
        assertEquals(List.of(suffix, Collections.nCopies(size, GLTypes.sizeBytes(type) * 8)), List.of(VkFormatNames.numericSuffix(format), bits));
    }

    static Stream<Arguments> packedTypes() {
        final int bgra = GL12.GL_BGRA;
        final int ubyte = GL11.GL_UNSIGNED_BYTE;
        final int unsigned = GL12.GL_UNSIGNED_INT_2_10_10_10_REV;
        final int signed = GL33.GL_INT_2_10_10_10_REV;
        final int floats = GL30.GL_UNSIGNED_INT_10F_11F_11F_REV;
        return Stream.of(
            arguments(4, unsigned, true, false, VK10.VK_FORMAT_A2B10G10R10_UNORM_PACK32),
            arguments(bgra, ubyte, true, false, VK10.VK_FORMAT_B8G8R8A8_UNORM),
            arguments(3, floats, false, false, VK10.VK_FORMAT_B10G11R11_UFLOAT_PACK32),
            arguments(4, signed, false, false, VK10.VK_FORMAT_A2B10G10R10_SSCALED_PACK32),
            arguments(bgra, signed, true, false, VK10.VK_FORMAT_A2R10G10B10_SNORM_PACK32));
    }

    @ParameterizedTest
    @MethodSource("packedTypes")
    void aPackedTypeHasItsOwnFormat(int size, int type, boolean normalized, boolean integer, int expected) {
        assertEquals(expected, FULL.resolve(size, type, normalized, integer));
    }

    @Test
    void aFormatTheDeviceLacksNeedsConversion() {
        final VertexFormats formats = new VertexFormats(format -> format == VK10.VK_FORMAT_R8G8B8_UNORM ? 0 : VERTEX);
        assertEquals(VK10.VK_FORMAT_UNDEFINED, formats.resolve(3, GL11.GL_UNSIGNED_BYTE, true, false));
        assertEquals(VK10.VK_FORMAT_R8G8B8A8_UNORM, formats.resolve(4, GL11.GL_UNSIGNED_BYTE, true, false));
    }
}
