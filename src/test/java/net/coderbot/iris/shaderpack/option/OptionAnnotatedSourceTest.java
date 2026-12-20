package net.coderbot.iris.shaderpack.option;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import static org.junit.jupiter.api.Assertions.assertEquals;

class OptionAnnotatedSourceTest {

    @ParameterizedTest(name = "{0} is an option: {1}")
    @CsvSource({
        "voxelDistance, true",
        "shadowtex0Nearest, true",
        "shadowHardwareFiltering1, true",
        "shadowHardwareFiltering7, true",
        "shadowcolor0MinMagNearest, true",
        "shadowColor2Nearest, true",
        "shadowcolor7Mipmap, true",
        "shadowcolor8Mipmap, false",
    })
    void recognizesConstOptionNames(String name, boolean expected) {
        final OptionAnnotatedSource source = new OptionAnnotatedSource("const bool " + name + " = true;\nconst float " + name + " = 32.0; // [32.0 64.0]");

        assertEquals(expected, source.getBooleanOptions().containsKey(0), source.getDiagnostics().toString());
        assertEquals(expected, source.getStringOptions().containsKey(1), source.getDiagnostics().toString());
    }
}
