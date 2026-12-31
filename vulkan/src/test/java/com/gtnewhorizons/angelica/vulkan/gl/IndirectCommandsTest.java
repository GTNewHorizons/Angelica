package com.gtnewhorizons.angelica.vulkan.gl;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.lwjgl.opengl.GL11;

import static org.junit.jupiter.api.Assertions.assertEquals;

class IndirectCommandsTest {

    @ParameterizedTest(name = "{1} commands at {0}, stride {2}, in {3} bytes")
    @CsvSource({"0, 3, 32, 84, " + GL11.GL_NO_ERROR, "0, 3, 32, 83, " + GL11.GL_INVALID_OPERATION, "64, 0, 0, 16, " + GL11.GL_NO_ERROR, "-4, 1, 0, 1024, " + GL11.GL_INVALID_VALUE,
        "0, 1, -4, 1024, " + GL11.GL_INVALID_VALUE})
    void theCommandsHaveToFitWithoutTheirPadding(long offset, int count, int stride, long bytes, int error) {
        assertEquals(error, IndirectCommands.check(offset, count, stride, bytes));
    }
}
