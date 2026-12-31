package com.gtnewhorizons.angelica.spirv.prewarm;

import com.gtnewhorizons.angelica.glsm.hooks.PerFrameUniformBlock;
import com.gtnewhorizons.angelica.glsm.hooks.PerFrameUniformBlock.Member;
import com.gtnewhorizons.angelica.glsm.shader.ShaderCacheIO;
import com.gtnewhorizons.angelica.glsm.shader.ShaderDiskCache;
import com.gtnewhorizons.angelica.glsm.shader.UniformType;
import com.gtnewhorizons.angelica.spirv.SpirvTestShaders;
import com.gtnewhorizons.angelica.spirv.reflect.StageReflection;
import com.gtnewhorizons.angelica.spirv.transform.ShaderTransform.Transformed;
import com.gtnewhorizons.angelica.spirv.transform.ShaderTransformChain;
import com.gtnewhorizons.angelica.spirv.transform.TransformOptions;
import org.junit.jupiter.api.Test;
import org.lwjgl.opengl.GL20;

import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

class StageStoreTest {

    private static final class Ints extends StageStore<int[]> {
        Ints(int formatVersion, TransformOptions options) { super("test", formatVersion, options); }

        @Override protected void writeBindings(DataOutputStream out, int[] bindings) throws IOException { ShaderCacheIO.writeInts(out, bindings); }

        @Override protected int[] readBindings(ByteBuffer in) { return ShaderCacheIO.readInts(in); }
    }

    private static final int VS = GL20.GL_VERTEX_SHADER;
    private static final byte[] SPIRV = {1, 2, 3, 4};
    private static final String STABLE_STAGE =
        "0000000300000004010203040000000100000002000000030000000400000001000000017300000001000000017500000001000000017800000001"
        + "00000001690000004000000001000000016d0000000100000002000000030000000400000005000000060000000700000001"
        + "00000002696e00000001000000020000000301000000040000000500000001000000036f757400000006000000070000000800000000"
        + "090000000a0000000b0000000c0000000d0000000e0000000f00000001000000100000001100000001000000016d"
        + "0000000100000002000000030000000400000005000000060000000701000000010000000174010000000100000015"
        + "000000010000000162000000010000000164000000010000000700000003737263";

    private final Ints store = new Ints(3, ShaderTransformChain.SDL_OPTIONS);
    private final Ints nextVersion = new Ints(4, ShaderTransformChain.SDL_OPTIONS);

    private byte[] stage() {
        return store.encode(SPIRV, SpirvTestShaders.fullReflection(), new int[] {21}, Set.of("b"), Map.of("d", new int[] {7}), "src");
    }

    @Test
    void theBytesOfAStageAreStable() {
        assertEquals(STABLE_STAGE, HexFormat.of().formatHex(stage()), "bump the format version of every store");
    }

    @Test
    void aStageRoundTrips() {
        final PrewarmCache.Stage<int[]> read = store.decode(stage());
        assertArrayEquals(SPIRV, read.spirv());
        SpirvTestShaders.assertReflectionEquals(SpirvTestShaders.fullReflection(), read.reflection());
        assertArrayEquals(new int[] {21}, read.bindingMap());
        assertEquals(Set.of("b"), read.boolUniforms());
        assertEquals(Set.of("d"), read.uniformDefaults().keySet());
        assertArrayEquals(new int[] {7}, read.uniformDefaults().get("d"));
        assertEquals("src", read.source());
    }

    @Test
    void whatAStageLacksIsReadAsEmpty() {
        final PrewarmCache.Stage<int[]> read = store.decode(store.encode(SPIRV, StageReflection.EMPTY, new int[0], null, null, null));
        SpirvTestShaders.assertReflectionEquals(StageReflection.EMPTY, read.reflection());
        assertNull(read.source());
        assertEquals(Set.of(), read.boolUniforms());
        assertEquals(Map.of(), read.uniformDefaults());
    }

    @Test
    void aTransformRoundTrips() {
        final Transformed read = store.decodeTransform(store.encodeTransform(new Transformed("source", Set.of("a", "b"), Map.of("u", new int[] {1, -2}, "open", new int[0]))));
        assertEquals("source", read.source());
        assertEquals(Set.of("a", "b"), read.boolUniforms());
        assertEquals(Set.of("u", "open"), read.uniformDefaults().keySet());
        assertArrayEquals(new int[] {1, -2}, read.uniformDefaults().get("u"));
        assertArrayEquals(new int[0], read.uniformDefaults().get("open"));
        assertEquals(Set.of(), store.decodeTransform(store.encodeTransform(new Transformed("", null, null))).boolUniforms());
    }

    @Test
    void theOrderOfASetDoesNotChangeTheBytes() {
        final Set<String> forward = new LinkedHashSet<>(List.of("a", "b", "c"));
        final Set<String> backward = new LinkedHashSet<>(List.of("c", "b", "a"));
        assertArrayEquals(store.encode(SPIRV, StageReflection.EMPTY, new int[0], forward, null, "s"), store.encode(SPIRV, StageReflection.EMPTY, new int[0], backward, null, "s"));
        assertArrayEquals(store.encodeTransform(new Transformed("s", forward, Map.of())), store.encodeTransform(new Transformed("s", backward, Map.of())));
    }

    @Test
    void damagedPayloadsAndOtherVersionsAreNotRead() {
        final byte[] stage = stage();
        final byte[] transform = store.encodeTransform(new Transformed("source", Set.of("a"), Map.of("u", new int[] {7})));
        assertNull(nextVersion.decode(stage));
        assertNull(nextVersion.decodeTransform(transform));
        for (int length = 0; length < stage.length; length++) assertNull(store.decode(Arrays.copyOf(stage, length)), "prefix of " + length + " bytes");
        for (int length = 0; length < transform.length; length++) assertNull(store.decodeTransform(Arrays.copyOf(transform, length)), "prefix of " + length + " bytes");
        ByteBuffer.wrap(stage).putInt(Integer.BYTES, Integer.MAX_VALUE);
        assertNull(store.decode(stage), "a length that no payload has");
    }

    private static PerFrameUniformBlock block(String name, UniformType type) {
        return new PerFrameUniformBlock(List.of(new Member(name, type)));
    }

    @Test
    void everythingThatChangesAStageIsInItsKey() {
        final Ints others = new Ints(3, new TransformOptions(true, true, true, true, 16, 8, false, ShaderTransformChain.SDL_OPTIONS.compileOptions(), ShaderTransformChain.SDL_OPTIONS.clipZStage(),
            ShaderTransformChain.SDL_OPTIONS.injectedStages(), ShaderTransformChain.SDL_OPTIONS.reflectedStages(), ShaderTransformChain.SDL_OPTIONS.prewarmedStages(), true, false));
        final PerFrameUniformBlock m = block("m", UniformType.VEC3);
        assertEquals(store.transformKey("a", VS, m, null).hex(), store.transformKey("a", VS, block("m", UniformType.VEC3), null).hex());
        final List<String> keys = Stream.of(store.stageKey("a", VS, false), store.stageKey("b", VS, false), store.stageKey("a", GL20.GL_FRAGMENT_SHADER, false), store.stageKey("a", VS, true),
            others.stageKey("a", VS, false), store.prewarmKey("a", VS, null, null, false), store.prewarmKey("b", VS, null, null, false), store.prewarmKey("a", GL20.GL_FRAGMENT_SHADER, null, null, false),
            store.prewarmKey("a", VS, null, null, true), others.prewarmKey("a", VS, null, null, false), store.prewarmKey("a", VS, m, null, false), store.prewarmKey("a", VS, null, m, false),
            store.prewarmKey("a", VS, block("n", UniformType.VEC3), null, false), store.prewarmKey("a", VS, block("m", UniformType.INT), null, false),
            store.transformKey("a", VS, null, null), store.transformKey("b", VS, null, null), store.transformKey("a", GL20.GL_FRAGMENT_SHADER, null, null), others.transformKey("a", VS, null, null),
            store.transformKey("a", VS, m, null), store.transformKey("a", VS, null, m)).map(ShaderDiskCache.Key::hex).toList();
        assertEquals(keys.size(), Set.copyOf(keys).size());
    }
}
