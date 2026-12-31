package com.gtnewhorizons.angelica.vulkan.gl;

import com.gtnewhorizons.angelica.glsm.testutil.Reflect;
import com.gtnewhorizons.angelica.vulkan.device.TestCaps;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL12;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL31;
import org.lwjgl.opengl.GL42;
import org.lwjgl.opengl.GL43;
import org.lwjgl.opengl.GL44;

import java.nio.FloatBuffer;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.params.provider.Arguments.arguments;

class GlLimitsTest {

    private final GlLimits limits = new GlLimits(TestCaps.without());
    private final Getters getters = new Getters(sessionWithoutAContext());

    private VulkanSession sessionWithoutAContext() {
        final VulkanSession session = Reflect.allocate(VulkanSession.class);
        Reflect.set(session, "limits", limits);
        Reflect.set(session, "contexts", new Contexts(session));
        return session;
    }

    static Stream<Arguments> namesOfTheStart() {
        return Stream.of(
            arguments("MAX_TEXTURE_IMAGE_UNITS", GL20.GL_MAX_TEXTURE_IMAGE_UNITS, new float[] {32}),
            arguments("MAX_COMBINED_TEXTURE_IMAGE_UNITS", GL20.GL_MAX_COMBINED_TEXTURE_IMAGE_UNITS, new float[] {80}),
            arguments("UNIFORM_BUFFER_OFFSET_ALIGNMENT", GL31.GL_UNIFORM_BUFFER_OFFSET_ALIGNMENT, new float[] {64}),
            arguments("SHADER_STORAGE_BUFFER_OFFSET_ALIGNMENT", GL43.GL_SHADER_STORAGE_BUFFER_OFFSET_ALIGNMENT, new float[] {16}),
            arguments("MAX_VERTEX_ATTRIB_RELATIVE_OFFSET", GL43.GL_MAX_VERTEX_ATTRIB_RELATIVE_OFFSET, new float[] {2047}),
            arguments("MAX_VERTEX_ATTRIB_STRIDE", GL44.GL_MAX_VERTEX_ATTRIB_STRIDE, new float[] {2048}),
            arguments("ALIASED_LINE_WIDTH_RANGE", GL12.GL_ALIASED_LINE_WIDTH_RANGE, new float[] {1, 64}),
            arguments("POINT_SIZE_RANGE", GL11.GL_POINT_SIZE_RANGE, new float[] {1, 2048}));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("namesOfTheStart")
    void answersWhatGlsmAsksDuringItsStartWithoutAContext(String name, int pname, float[] expected) {
        final FloatBuffer out = FloatBuffer.allocate(4).position(1);
        getters.getFloat(pname, out);
        final float[] whole = new float[4];
        System.arraycopy(expected, 0, whole, 1, expected.length);
        assertArrayEquals(whole, out.array());
        assertEquals(expected[0], getters.getInteger(pname));
    }

    @Test
    void aLargerLimitIsTheLargestInt() {
        assertEquals(Integer.MAX_VALUE, getters.getInteger(GL43.GL_MAX_SHADER_STORAGE_BLOCK_SIZE));
        assertEquals(0xFFFF_FFFFL, getters.getInteger64(GL43.GL_MAX_ELEMENT_INDEX));
    }

    @ParameterizedTest
    @ValueSource(ints = {GL43.GL_MAX_VERTEX_SHADER_STORAGE_BLOCKS, GL43.GL_MAX_FRAGMENT_SHADER_STORAGE_BLOCKS, GL43.GL_MAX_COMPUTE_SHADER_STORAGE_BLOCKS, GL42.GL_MAX_IMAGE_UNITS,
        GL42.GL_MAX_VERTEX_IMAGE_UNIFORMS, GL42.GL_MAX_FRAGMENT_IMAGE_UNIFORMS, GL43.GL_MAX_COMPUTE_IMAGE_UNIFORMS})
    void storageOfAStageIsWhatTheDeviceBindsInOne(int pname) {
        assertEquals(16, getters.getInteger(pname));
    }

    @Test
    void storageOfAProgramIsWhatASetHoldsUpToTheBindingPoints() {
        assertEquals(64, getters.getInteger(GL43.GL_MAX_COMBINED_SHADER_STORAGE_BLOCKS));
        assertEquals(32, getters.getInteger(GL42.GL_MAX_COMBINED_IMAGE_UNIFORMS));
    }
}
