package com.gtnewhorizons.angelica.profiling;

import com.gtnewhorizons.angelica.glsm.DrawShape;
import com.gtnewhorizons.angelica.glsm.DrawState;
import com.gtnewhorizons.angelica.glsm.RenderSystem;
import com.gtnewhorizons.angelica.glsm.shader.ProgramBinaryCache;
import com.gtnewhorizons.angelica.glsm.shader.ShaderDiskCache;
import com.gtnewhorizons.angelica.glsm.testutil.Reflect;
import net.coderbot.iris.gl.framebuffer.GlFramebuffer;
import net.coderbot.iris.pipeline.transform.PatchShaderType;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL30;

import java.nio.file.Path;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class SlowDrawsTest {

    @TempDir
    Path dir;

    @BeforeEach
    void setUp() {
        Reflect.setStatic(ProgramBinaryCache.class, "driverId", "driver");
        ShaderDiskCache.configure(dir, "t");
    }

    @AfterEach
    void tearDown() {
        Reflect.setStatic(ShaderDiskCache.class, "root", null);
        Reflect.setStatic(ProgramBinaryCache.class, "driverId", null);
        Reflect.setStatic(RenderSystem.class, "requiresEarlyDraws", false);
    }

    private static List<DrawState> states(IntStream programs) {
        return programs.mapToObj(i -> DrawState.decode("4,1,0,1,0,0,15,0,0 program " + i)).toList();
    }

    @Test
    void theNewest64StatesOfAPackAreKeptOnce() {
        SlowDraws.save("pack", states(IntStream.range(0, 62)));
        SlowDraws.save("pack", states(IntStream.of(5, 62, 63, 64, 65, 66)));
        assertEquals(states(IntStream.concat(IntStream.of(3, 4), IntStream.concat(IntStream.range(6, 62), IntStream.concat(IntStream.of(5), IntStream.range(62, 67))))), SlowDraws.load("pack"), "a state that is saved again is the newest");
        assertEquals(List.of(), SlowDraws.load("other pack"));
    }

    @Test
    void usedStatesMoveToTheEndAndTheSameOrderIsNotWrittenAgain() {
        SlowDraws.save("pack", states(IntStream.range(0, 4)));
        SlowDraws.save("pack", states(IntStream.of(2, 0)));
        assertEquals(states(IntStream.of(1, 3, 2, 0)), SlowDraws.load("pack"));
        final String marked = SlowDraws.load("pack").stream().map(DrawState::encode).collect(Collectors.joining("\n")) + "\nnot a state";
        ShaderDiskCache.putString(ShaderDiskCache.key("slow-draws").str("pack").str("driver"), marked);
        SlowDraws.save("pack", states(IntStream.of(2, 0)));
        SlowDraws.load("pack");
        assertEquals(marked, ShaderDiskCache.getString(ShaderDiskCache.key("slow-draws").str("pack").str("driver")));
    }

    @ParameterizedTest
    @CsvSource({ "true, 0, 3", "true, 3, 6", "true, 16, 19", "false, 0, 1", "false, 3, 4" })
    void builtInStatesFollowTheLearnedOnes(boolean requiresEarlyDraws, int learnedCount, int expectedCount) {
        Reflect.setStatic(RenderSystem.class, "requiresEarlyDraws", requiresEarlyDraws);
        final GlFramebuffer framebuffer = framebuffer(GL30.GL_DEPTH24_STENCIL8, GL11.GL_RGBA8);
        final SlowDraws.PackProgram pack = new SlowDraws.PackProgram(null, framebuffer, framebuffer);
        final List<DrawState> drawable = states(IntStream.range(0, learnedCount));
        final Map<String, SlowDraws.PackProgram> programs = new HashMap<>();
        for (DrawState state : drawable) programs.put(state.program(), pack);
        programs.put("gbuffers_hand [texture+lightmap]", pack);
        final List<DrawState> learned = states(IntStream.concat(IntStream.range(0, learnedCount), IntStream.of(99)));
        final List<DrawState> drawn = Reflect.invokeStatic(SlowDraws.class, "statesToDraw", new Class<?>[] { List.class, Map.class }, learned, programs);
        assertEquals(expectedCount, drawn.size());
        final List<DrawState> expected = requiresEarlyDraws ? states(IntStream.iterate(learnedCount - 1, i -> i - 1).limit(learnedCount)) : learned;
        assertEquals(expected, drawn.subList(0, expected.size()), "the newest first where a draw is slow, without programs the pack does not have");
    }

    @Test
    void refusedLinesAreSkipped() {
        final List<DrawState> valid = states(IntStream.of(1, 2));
        final String text = String.join("\n", Stream.of(valid.get(0).encode(), "", "99 program", valid.get(1).encode()).toList());
        ShaderDiskCache.putString(ShaderDiskCache.key("slow-draws").str("pack").str("driver"), text);
        assertEquals(valid, SlowDraws.load("pack"));
    }

    @Test
    void everyBuiltInLineIsADrawableStateThatPrintsTheSame() {
        final List<String> lines = Reflect.invokeStatic(SlowDraws.class, "builtInLines", new Class<?>[0]);
        assertEquals(45, new HashSet<>(lines).size());
        for (String line : lines) {
            final DrawShape shape = DrawShape.parse(line);
            assertNotNull(shape, line);
            final DrawState state = shape.on(new int[] { GL11.GL_RGBA8, GL30.GL_R11F_G11F_B10F }, GL30.GL_DEPTH24_STENCIL8);
            assertNotNull(state, line);
            assertEquals(line, shape.program() + "; " + state.text().replace("; targets RGBA8 R11F_G11F_B10F and DEPTH24_STENCIL8", ""));
            assertEquals(state, DrawState.decode(state.encode()));
        }
    }

    @ParameterizedTest
    @ValueSource(strings = { "", "a; TRIANGLES; blend off; mask rgba", "a; SQUARES; blend off; mask rgba; vertex", "a; TRIANGLES; blend on; mask rgba; vertex", "a; TRIANGLES; blend ONE TWO ONE ONE; mask rgba; vertex",
        "a; TRIANGLES; blend off; mask x; vertex", "a; TRIANGLES; blend off; mask ; vertex", "a; TRIANGLES; blend off; mask rgba; vertex 0:3xFLOAT", "a; TRIANGLES; blend off; mask rgba; vertex 0:3xFLOTE@0/12",
        "a; TRIANGLES; blend off; mask rgba; vertex 0:3xFLOAT@0/12 shiny" })
    void malformedShapesAreRefused(String line) {
        assertNull(DrawShape.parse(line));
    }

    private static GlFramebuffer framebuffer(int depthFormat, int... colorFormats) {
        final GlFramebuffer framebuffer = mock(GlFramebuffer.class);
        when(framebuffer.colorFormats()).thenReturn(colorFormats);
        when(framebuffer.depthFormat()).thenReturn(depthFormat);
        return framebuffer;
    }

    @Test
    void builtInStatesAreForTheProgramsAndTargetsOfThePack() {
        final GlFramebuffer before = framebuffer(GL30.GL_DEPTH24_STENCIL8, GL11.GL_RGBA8);
        final GlFramebuffer after = framebuffer(GL30.GL_DEPTH24_STENCIL8, GL11.GL_RGBA8, GL30.GL_R8);
        final List<DrawState> states = Reflect.invokeStatic(SlowDraws.class, "builtIn", new Class<?>[] { Map.class }, Map.of("gbuffers_hand [texture+lightmap]", new SlowDraws.PackProgram(null, before, after)));
        final String shape = "TRIANGLES; blend SRC_ALPHA ONE_MINUS_SRC_ALPHA ONE ZERO; mask rgba; targets %s and DEPTH24_STENCIL8; vertex 0:3xFLOAT@0/48 1:4xUNSIGNED_BYTE@12/48 normalized 2:2xFLOAT@16/48 "
            + "3:2xFLOAT@24/48 4:3xBYTE@32/48 normalized 12:2xFLOAT@36/48 13:4xBYTE@44/48 normalized";
        assertEquals(List.of(String.format(shape, "RGBA8"), String.format(shape, "RGBA8 R8")), states.stream().map(DrawState::text).filter(text -> text.contains("/48")).toList());
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
        "VERTEX | layout(std430, binding = 0) buffer B { int x; }; | true",
        "VERTEX | layout(std430, binding = 15) readonly buffer _VertexData { uint _vf_words[]; }; | false",
        "FRAGMENT | readonly buffer A { int x; }; layout(std430) buffer B { int y; }; | true",
        "FRAGMENT | layout(binding = 0) uniform atomic_uint hits; | true",
        "VERTEX | layout(r32ui) uniform uimage3D voxels; void main() { imageStore(voxels, ivec3(0), uvec4(1u)); } | false",
        "COMPUTE | buffer B { int x; }; | false"
    })
    void onlyImageStoresCanBeKeptFromThePack(PatchShaderType stage, String source, boolean stores) {
        assertEquals(stores, SlowDraws.storesOutsideImages(Map.of(stage, source)));
    }
}
