package com.gtnewhorizons.angelica.glsm;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class GLVersionParseTest {

    @Test
    void parseMajorMinor() {
        assertEquals(43, RenderSystem.parseMajorMinor("4.3.0 - Build 20.19.15.4835"));
        assertEquals(46, RenderSystem.parseMajorMinor("4.6.0 NVIDIA 551.61"));
        assertEquals(41, RenderSystem.parseMajorMinor("4.1 Metal - 88"));
        assertEquals(33, RenderSystem.parseMajorMinor("3.3"));
        assertEquals(46, RenderSystem.parseMajorMinor("4.6 (Core Profile) Mesa 24.0.3"));
        assertEquals(-1, RenderSystem.parseMajorMinor(null));
        assertEquals(-1, RenderSystem.parseMajorMinor(""));
        assertEquals(-1, RenderSystem.parseMajorMinor("garbage"));
        assertEquals(-1, RenderSystem.parseMajorMinor("OpenGL ES 3.2"));
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
        "4.60|460",
        "4.60 NVIDIA 551.61|460",
        "4.10|410",
        "3.30 - Build 31.0.101.2111|330",
        "OpenGL ES GLSL ES 3.20|320",
        "4.6|460",
    })
    void parseGlslVersion(String info, int expected) {
        assertEquals(expected, RenderSystem.parseGlslVersion(info));
    }

    @Test
    void detectsLtwWrapper() {
        assertTrue(LTWWorkaround.isLtwVersionString("3.3 OpenLTW (Built on: May 21 2026/12:38:14)"));
        assertFalse(LTWWorkaround.isLtwVersionString(null));
        assertFalse(LTWWorkaround.isLtwVersionString(""));
        assertFalse(LTWWorkaround.isLtwVersionString("4.6.0 NVIDIA 551.61"));
        assertFalse(LTWWorkaround.isLtwVersionString("4.6 (Core Profile) Mesa 24.0.3"));
        assertFalse(LTWWorkaround.isLtwVersionString("4.1 Metal - 88"));
        assertFalse(LTWWorkaround.isLtwVersionString("OpenGL ES 3.2 ANGLE (Vulkan)"));
        assertFalse(LTWWorkaround.isLtwVersionString("2.1 gl4es wrapper"));
    }

    @Test
    void isContextValid() {
        assertTrue(RenderSystem.isContextValid(4, 4, 46, true));
        assertTrue(RenderSystem.isContextValid(4, 4, 44, true));
        assertFalse(RenderSystem.isContextValid(4, 4, 43, true));
        assertFalse(RenderSystem.isContextValid(4, 4, 44, false));
        assertTrue(RenderSystem.isContextValid(4, 4, -1, true));
        assertFalse(RenderSystem.isContextValid(4, 4, -1, false));
        assertTrue(RenderSystem.isContextValid(3, 3, 33, true));
    }

    @Test
    void probeCapAfterRejection() {
        assertEquals(41, RenderSystem.probeCapAfterRejection(46, 41));
        assertEquals(33, RenderSystem.probeCapAfterRejection(46, 11));
        assertEquals(33, RenderSystem.probeCapAfterRejection(46, 21));
        assertEquals(32, RenderSystem.probeCapAfterRejection(33, 11));
        assertEquals(45, RenderSystem.probeCapAfterRejection(46, 46));
        assertEquals(45, RenderSystem.probeCapAfterRejection(46, -1));
        assertEquals(33, RenderSystem.probeCapAfterRejection(46, 33));
    }
}
