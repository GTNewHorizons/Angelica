package com.gtnewhorizons.angelica.sdlgpu.pipeline;

import com.gtnewhorizons.angelica.sdlgpu.frame.ContextState;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.lwjgl.BufferUtils;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.system.MemoryUtil;

import java.nio.ByteBuffer;
import java.util.Arrays;
import java.util.function.Consumer;
import java.util.function.ObjIntConsumer;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.*;
import static org.lwjgl.sdl.SDLGPU.*;

class PipelineCacheKeyTest {

    @BeforeEach
    void setUp() {
        PipelineCache.setSwapchainFormats(new int[]{SDL_GPU_TEXTUREFORMAT_B8G8R8A8_UNORM});
    }

    private PipelineCache createCache() {
        return new PipelineCache();
    }

    @Test
    void freshContextStateRequestsSeeding() {
        final ContextState st = new ContextState();
        assertTrue(st.needsSeed, "a fresh recording stream must request a state seed");
        assertEquals(SDL_GPU_COMPAREOP_LESS, st.pipeline.depthCompareOp);
    }

    private static final Consumer<PipelineCache> NONE = c -> {};
    private static final Consumer<PipelineCache> BLEND = c -> Arrays.fill(c.blendEnabledPerDrawBuffer, true);

    private static Arguments change(String name, Consumer<PipelineCache> shared, Consumer<PipelineCache> onlyB) {
        return Arguments.of(name, shared, onlyB);
    }

    static Stream<Arguments> keyChangingState() {
        return Stream.of(
            change("blend enable", NONE, b -> b.blendEnabledPerDrawBuffer[0] = true),
            change("depth test with a depth target", c -> c.hasDepthTarget = true, b -> b.depthTestEnabled = true),
            change("cull enable", NONE, b -> b.cullEnabled = true),
            change("cull face with culling on", c -> c.cullEnabled = true, b -> b.cullFaceMode = SDL_GPU_CULLMODE_FRONT),
            change("depth clamp", NONE, b -> b.depthClampEnabled = true),
            change("primitive type", NONE, b -> b.primitiveType = SDL_GPU_PRIMITIVETYPE_LINELIST),
            change("blend factors", BLEND, b -> b.setBlendFactors(SDL_GPU_BLENDFACTOR_SRC_ALPHA, SDL_GPU_BLENDFACTOR_ONE_MINUS_SRC_ALPHA, SDL_GPU_BLENDFACTOR_ONE, SDL_GPU_BLENDFACTOR_ZERO)),
            change("color write mask", NONE, b -> b.setColorWriteMask(SDL_GPU_COLORCOMPONENT_R | SDL_GPU_COLORCOMPONENT_G | SDL_GPU_COLORCOMPONENT_B)),
            change("blend equation", BLEND, b -> b.setBlendOps(SDL_GPU_BLENDOP_SUBTRACT, SDL_GPU_BLENDOP_ADD)),
            change("alpha blend equation", BLEND, b -> b.setBlendOps(SDL_GPU_BLENDOP_ADD, SDL_GPU_BLENDOP_MAX)),
            change("shaders", NONE, b -> {
                b.vertexShader = 12345L;
                b.fragmentShader = 67890L;
            }),
            change("depth compare op", c -> c.hasDepthTarget = c.depthTestEnabled = true, b -> b.depthCompareOp = SDL_GPU_COMPAREOP_LESS_OR_EQUAL),
            change("color target format", NONE, b -> b.setColorTargetFormats(new int[]{SDL_GPU_TEXTUREFORMAT_R16G16B16A16_FLOAT})),
            change("depth bias with polygon offset on", c -> c.polygonOffsetFillEnabled = true, b -> {
                b.depthBiasConstant = 1.0f;
                b.depthBiasSlopeFactor = 2.0f;
            }),
            change("depth bias clamp with polygon offset on", c -> {
                c.polygonOffsetFillEnabled = true;
                c.depthBiasConstant = 1.0f;
                c.depthBiasSlopeFactor = 2.0f;
            }, b -> b.depthBiasClamp = 0.5f));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("keyChangingState")
    void stateChangeProducesDifferentKey(String name, Consumer<PipelineCache> shared, Consumer<PipelineCache> onlyB) {
        final PipelineCache a = createCache();
        final PipelineCache b = createCache();
        shared.accept(a);
        shared.accept(b);
        onlyB.accept(b);

        assertNotEquals(computeKey(a), computeKey(b), name + " must change the pipeline key");
    }

    static Stream<Arguments> stateOfDisabledFeatures() {
        return Stream.of(
            change("blend factors and equation", NONE, b -> {
                b.setBlendFactors(SDL_GPU_BLENDFACTOR_SRC_ALPHA, SDL_GPU_BLENDFACTOR_ONE, SDL_GPU_BLENDFACTOR_SRC_ALPHA, SDL_GPU_BLENDFACTOR_ONE);
                b.setBlendOps(SDL_GPU_BLENDOP_SUBTRACT, SDL_GPU_BLENDOP_MAX);
            }),
            change("depth compare op", c -> c.hasDepthTarget = true, b -> b.depthCompareOp = SDL_GPU_COMPAREOP_GREATER),
            change("depth write", c -> c.hasDepthTarget = true, b -> b.depthWriteEnabled = false),
            change("depth test without a depth target", NONE, b -> b.depthTestEnabled = true),
            change("stencil", c -> c.hasDepthTarget = true, b -> {
                b.stencilFrontCompareOp = b.stencilBackCompareOp = SDL_GPU_COMPAREOP_LESS;
                b.stencilFrontPassOp = b.stencilBackPassOp = SDL_GPU_STENCILOP_REPLACE;
                b.stencilCompareMask = 0x0F;
                b.stencilWriteMask = 0xF0;
            }),
            change("cull face", NONE, b -> b.cullFaceMode = SDL_GPU_CULLMODE_FRONT),
            change("depth bias", NONE, b -> {
                b.depthBiasConstant = 1.0f;
                b.depthBiasSlopeFactor = 2.0f;
                b.depthBiasClamp = 0.5f;
            }));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("stateOfDisabledFeatures")
    void stateOfADisabledFeatureKeepsKeyAndDescription(String name, Consumer<PipelineCache> shared, Consumer<PipelineCache> onlyB) {
        final PipelineCache a = createCache();
        final PipelineCache b = createCache();
        shared.accept(a);
        shared.accept(b);
        onlyB.accept(b);

        assertEquals(computeKey(a), computeKey(b), name + " must keep the key");
        final ByteBuffer memory = BufferUtils.createByteBuffer(4096);
        assertArrayEquals(description(a, memory), description(b, memory), name + " must keep what SDL gets");
    }

    private static byte[] description(PipelineCache cache, ByteBuffer memory) {
        MemoryUtil.memSet(memory, 0);
        cache.vertexShader = 1L;
        cache.fragmentShader = 2L;
        cache.describe(null, null, MemoryStack.create(memory).push(), false);
        final byte[] bytes = new byte[memory.capacity()];
        memory.get(0, bytes);
        return bytes;
    }

    private static Arguments indexed(String name, ObjIntConsumer<PipelineCache> setOnSlot) {
        return Arguments.of(name, setOnSlot);
    }

    static Stream<Arguments> indexedState() {
        return Stream.of(
            indexed("blend factors", (c, slot) -> c.setBlendFactors(slot, SDL_GPU_BLENDFACTOR_SRC_ALPHA, SDL_GPU_BLENDFACTOR_ONE_MINUS_SRC_ALPHA, SDL_GPU_BLENDFACTOR_ONE, SDL_GPU_BLENDFACTOR_ZERO)),
            indexed("blend equation", (c, slot) -> c.setBlendOps(slot, SDL_GPU_BLENDOP_REVERSE_SUBTRACT, SDL_GPU_BLENDOP_MAX)),
            indexed("color write mask", (c, slot) -> c.setColorWriteMask(slot, SDL_GPU_COLORCOMPONENT_R)));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("indexedState")
    void indexedStateOnLiveSlotChangesKey(String name, ObjIntConsumer<PipelineCache> setOnSlot) {
        final PipelineCache a = createCache();
        final PipelineCache b = createCache();
        BLEND.accept(a);
        BLEND.accept(b);
        setOnSlot.accept(b, 0);

        assertNotEquals(computeKey(a), computeKey(b), name + " on the only color target must change the key");
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("indexedState")
    void indexedStateOnUnusedSlotKeepsKey(String name, ObjIntConsumer<PipelineCache> setOnSlot) {
        final PipelineCache a = createCache();
        final PipelineCache b = createCache();
        setOnSlot.accept(b, 1);

        assertEquals(computeKey(a), computeKey(b), name + " on a draw buffer with no color target must keep the key");
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("indexedState")
    void indexedStateIsKeyedPerSlot(String name, ObjIntConsumer<PipelineCache> setOnSlot) {
        final int[] twoTargets = {SDL_GPU_TEXTUREFORMAT_B8G8R8A8_UNORM, SDL_GPU_TEXTUREFORMAT_B8G8R8A8_UNORM};
        final PipelineCache slot0 = createCache();
        final PipelineCache slot1 = createCache();
        slot0.setColorTargetFormats(twoTargets);
        slot1.setColorTargetFormats(twoTargets);
        BLEND.accept(slot0);
        BLEND.accept(slot1);
        setOnSlot.accept(slot0, 0);
        setOnSlot.accept(slot1, 1);

        assertNotEquals(computeKey(slot0), computeKey(slot1), name + " on draw buffer 0 and on draw buffer 1 must build different pipelines");
    }

    @Test
    void globalSettersAfterIndexedSetsMatchFreshCache() {
        final PipelineCache fresh = createCache();
        final PipelineCache b = createCache();
        b.setBlendFactors(0, SDL_GPU_BLENDFACTOR_ONE, SDL_GPU_BLENDFACTOR_ONE, SDL_GPU_BLENDFACTOR_ONE, SDL_GPU_BLENDFACTOR_ONE);
        b.setBlendFactors(3, SDL_GPU_BLENDFACTOR_SRC_ALPHA, SDL_GPU_BLENDFACTOR_ONE, SDL_GPU_BLENDFACTOR_ONE, SDL_GPU_BLENDFACTOR_ONE);
        b.setBlendOps(1, SDL_GPU_BLENDOP_SUBTRACT, SDL_GPU_BLENDOP_MIN);
        b.setColorWriteMask(2, SDL_GPU_COLORCOMPONENT_A);
        b.setBlendFactors(SDL_GPU_BLENDFACTOR_ONE, SDL_GPU_BLENDFACTOR_ZERO, SDL_GPU_BLENDFACTOR_ONE, SDL_GPU_BLENDFACTOR_ZERO);
        b.setBlendOps(SDL_GPU_BLENDOP_ADD, SDL_GPU_BLENDOP_ADD);
        b.setColorWriteMask(PipelineCache.COLOR_WRITE_ALL);

        final int[] fourTargets = new int[4];
        Arrays.fill(fourTargets, SDL_GPU_TEXTUREFORMAT_B8G8R8A8_UNORM);
        BLEND.accept(fresh);
        BLEND.accept(b);
        fresh.setColorTargetFormats(fourTargets);
        b.setColorTargetFormats(fourTargets);
        assertEquals(computeKey(fresh), computeKey(b), "global blend func, equation and color mask must overwrite every indexed entry");
    }

    @Test
    void blendFactorSettersReportNoChangeForIdenticalValues() {
        final PipelineCache c = createCache();
        assertFalse(c.setBlendFactors(SDL_GPU_BLENDFACTOR_ONE, SDL_GPU_BLENDFACTOR_ZERO, SDL_GPU_BLENDFACTOR_ONE, SDL_GPU_BLENDFACTOR_ZERO));
        assertFalse(c.setBlendFactors(2, SDL_GPU_BLENDFACTOR_ONE, SDL_GPU_BLENDFACTOR_ZERO, SDL_GPU_BLENDFACTOR_ONE, SDL_GPU_BLENDFACTOR_ZERO));
        assertTrue(c.setBlendFactors(2, SDL_GPU_BLENDFACTOR_SRC_ALPHA, SDL_GPU_BLENDFACTOR_ZERO, SDL_GPU_BLENDFACTOR_ONE, SDL_GPU_BLENDFACTOR_ZERO));
        assertFalse(c.setBlendFactors(2, SDL_GPU_BLENDFACTOR_SRC_ALPHA, SDL_GPU_BLENDFACTOR_ZERO, SDL_GPU_BLENDFACTOR_ONE, SDL_GPU_BLENDFACTOR_ZERO));
        assertTrue(c.setBlendFactors(SDL_GPU_BLENDFACTOR_ONE, SDL_GPU_BLENDFACTOR_ZERO, SDL_GPU_BLENDFACTOR_ONE, SDL_GPU_BLENDFACTOR_ZERO));
    }

    @Test
    void blendEnableIsIndexedByDrawBufferNotAttachment() {
        final int[] twoTargets = {SDL_GPU_TEXTUREFORMAT_B8G8R8A8_UNORM, SDL_GPU_TEXTUREFORMAT_R16G16B16A16_FLOAT};
        final PipelineCache base = createCache();
        base.setColorTargetFormats(twoTargets);
        base.setDrawBuffers(new int[]{3, 5});

        final PipelineCache slot0 = createCache();
        slot0.setColorTargetFormats(twoTargets);
        slot0.setDrawBuffers(new int[]{3, 5});
        slot0.blendEnabledPerDrawBuffer[0] = true;

        final PipelineCache attachment3 = createCache();
        attachment3.setColorTargetFormats(twoTargets);
        attachment3.setDrawBuffers(new int[]{3, 5});
        attachment3.blendEnabledPerDrawBuffer[3] = true;

        assertNotEquals(computeKey(base), computeKey(slot0), "draw buffer 0 is the first color target");
        assertEquals(computeKey(base), computeKey(attachment3), "index 3 is a draw buffer past the two targets");
    }

    @Test
    void polygonOffsetEnableChangesKeyForFilledTrianglesOnly() {
        final PipelineCache a = createCache();
        final PipelineCache b = createCache();
        b.polygonOffsetFillEnabled = true;
        for (int primitive : new int[]{SDL_GPU_PRIMITIVETYPE_TRIANGLELIST, SDL_GPU_PRIMITIVETYPE_TRIANGLESTRIP}) {
            a.primitiveType = b.primitiveType = primitive;
            assertNotEquals(computeKey(a), computeKey(b), "filled triangle offset needs a distinct pipeline");
        }
        for (int primitive : new int[]{SDL_GPU_PRIMITIVETYPE_LINELIST, SDL_GPU_PRIMITIVETYPE_LINESTRIP, SDL_GPU_PRIMITIVETYPE_POINTLIST}) {
            a.primitiveType = b.primitiveType = primitive;
            assertEquals(computeKey(a), computeKey(b), "polygon offset fill must not bias lines or points");
        }
        a.primitiveType = b.primitiveType = SDL_GPU_PRIMITIVETYPE_TRIANGLELIST;
        a.fillMode = b.fillMode = SDL_GPU_FILLMODE_LINE;
        assertEquals(computeKey(a), computeKey(b), "polygon offset fill must not bias wireframe polygons");
    }

    private static long computeKey(PipelineCache cache) {
        return cache.computeKey(null, null);
    }
}
