package com.gtnewhorizons.angelica.glsm;

import com.gtnewhorizons.angelica.glsm.backend.convert.PrimitiveSupport;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.lwjgl.opengl.GL11;

import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;

class ConvertedDrawsTest {
    private static final int FIXED_INDEX_ONLY = PrimitiveSupport.ALL & ~PrimitiveSupport.ANY_RESTART_INDEX;
    private static final int UB = GL11.GL_UNSIGNED_BYTE;
    private static final int US = GL11.GL_UNSIGNED_SHORT;
    private static final int UI = GL11.GL_UNSIGNED_INT;

    static Stream<Arguments> indexTypeSlots() {
        return Stream.of(
            Arguments.of("ubyte", UB, 0),
            Arguments.of("ushort", US, 1),
            Arguments.of("uint", UI, 2),
            Arguments.of("byte", GL11.GL_BYTE, -1),
            Arguments.of("short", GL11.GL_SHORT, -1),
            Arguments.of("int", GL11.GL_INT, -1),
            Arguments.of("float", GL11.GL_FLOAT, -1),
            Arguments.of("2 bytes", GL11.GL_2_BYTES, -1)
        );
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("indexTypeSlots")
    void mapsIndexTypesToSlots(String name, int type, int slot) {
        assertEquals(slot, GLTypes.indexTypeSlot(type), "slot");
        if (slot >= 0) assertEquals(type, GLTypes.indexTypeOfSlot(slot), "type of slot");
    }

    static Stream<Arguments> restartRewrites() {
        return Stream.of(
            Arguments.of("fixed-index backend rewrites ushort index 7", FIXED_INDEX_ONLY, true, 7, US, true),
            Arguments.of("fixed-index backend rewrites uint index 0xFFFF", FIXED_INDEX_ONLY, true, 0xFFFF, UI, true),
            Arguments.of("fixed-index backend rewrites ubyte index 5", FIXED_INDEX_ONLY, true, 5, UB, true),
            Arguments.of("fixed-index backend forwards ushort all-ones", FIXED_INDEX_ONLY, true, 0xFFFF, US, false),
            Arguments.of("fixed-index backend forwards ubyte all-ones", FIXED_INDEX_ONLY, true, 0xFF, UB, false),
            Arguments.of("fixed-index backend forwards with restart inactive", FIXED_INDEX_ONLY, false, 7, US, false),
            Arguments.of("any-index backend forwards ushort index 7", PrimitiveSupport.ALL, true, 7, US, false)
        );
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("restartRewrites")
    void rewritesRestartIndexPerSupportTable(String name, int support, boolean restartActive, int restartIndex, int type, boolean expected) {
        final int action = ConvertedDraws.indexActions(support)[GLTypes.indexTypeSlot(type)];
        assertEquals(expected, ConvertedDraws.rewritesRestartIndex(action, type, restartActive, restartIndex));
    }
}
