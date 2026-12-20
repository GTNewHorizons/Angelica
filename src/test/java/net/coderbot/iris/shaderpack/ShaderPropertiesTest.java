package net.coderbot.iris.shaderpack;

import com.google.common.collect.ImmutableList;
import net.coderbot.iris.shaderpack.include.AbsolutePackPath;
import net.coderbot.iris.shaderpack.include.IncludeGraph;
import net.coderbot.iris.shaderpack.option.ShaderPackOptions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Properties;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

class ShaderPropertiesTest {
    @TempDir
    Path root;

    private ShaderProperties parse(String contents, StringPair... defines) throws IOException {
        Files.writeString(root.resolve("final.fsh"), "void main() {}\n");
        final IncludeGraph graph = new IncludeGraph(root, ImmutableList.of(AbsolutePackPath.fromAbsolutePath("/final.fsh")));
        return new ShaderProperties(contents, new ShaderPackOptions(graph, Map.of(), new Properties(), Map.of()), List.of(defines));
    }

    @Test
    void oneAndZeroAreBooleans() throws IOException {
        final ShaderProperties properties = parse("sky = 0\nsun = 1\nflip.composite.colortex0 = 0\nflip.composite.colortex1 = 1\n");

        assertEquals(OptionalBoolean.FALSE, properties.getSky());
        assertEquals(OptionalBoolean.TRUE, properties.getSun());
        assertEquals(Map.of("colortex0", false, "colortex1", true), properties.getExplicitFlips().get("composite"));
    }

    @Test
    void bufferObjectKeepsItsFileName() throws IOException {
        final ShaderProperties properties = parse("bufferObject.3 = 64 data/table.bin\nbufferObject.4 = 16 true 0.5 0.25\n");

        assertEquals("data/table.bin", properties.getBufferObjects().get(3).name());
        assertEquals(64, properties.getBufferObjects().get(3).size());
        assertNull(properties.getBufferObjects().get(4).name());
    }

    @Test
    void ifAcceptsADefineWithoutAValue() throws IOException {
        assertEquals(OptionalBoolean.FALSE, parse("#if FEATURE\nsky = false\n#endif\n", new StringPair("FEATURE", "")).getSky());
    }
}
