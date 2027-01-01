package com.gtnewhorizons.angelica.rendering.celeritas.iris;

import com.gtnewhorizon.gtnhlib.bytebuf.MemoryUtilities;
import com.gtnewhorizons.angelica.glsm.testutil.Reflect;
import com.gtnewhorizons.angelica.rendering.celeritas.AngelicaChunkBuilderMeshingTask;
import net.minecraft.block.Block;
import net.minecraft.world.IBlockAccess;
import net.coderbot.iris.vertices.ExtendedDataHelper;
import net.coderbot.iris.vertices.NormI8;
import net.coderbot.iris.vertices.NormalHelper;
import net.coderbot.iris.vertices.TriView;
import org.embeddedt.embeddium.impl.render.chunk.compile.sorting.QuadPrimitiveType;
import org.embeddedt.embeddium.impl.render.chunk.terrain.TerrainRenderPass;
import org.embeddedt.embeddium.impl.render.chunk.terrain.material.Material;
import org.embeddedt.embeddium.impl.render.chunk.terrain.material.parameters.AlphaCutoffParameter;
import org.embeddedt.embeddium.impl.render.chunk.vertex.format.ChunkMeshFormats;
import org.embeddedt.embeddium.impl.render.chunk.vertex.format.ChunkVertexEncoder;
import org.embeddedt.embeddium.impl.render.chunk.vertex.format.VertexFetchGenerator;
import org.embeddedt.embeddium.impl.render.chunk.vertex.format.impl.QuadRelativeChunkVertex;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class IrisChunkVertexEncoderTest {

    private static final Material MATERIAL = new Material(new TerrainRenderPass("iris_encoder", null, false, false, false, false, 0, ChunkMeshFormats.VANILLA_LIKE, QuadPrimitiveType.TRIANGULATED, Map.of()), AlphaCutoffParameter.ZERO, true);

    private static final float[][] POSITIONS = {{2.25f, 5f, 0.5f}, {3f, 5f, 0.5f}, {3f, 6f, 0.5f}, {2.25f, 6f, 0.5f}};
    private static final float[][] UVS = {{0.25f, 0.5f}, {0.5f, 0.5f}, {0.5f, 0.75f}, {0.25f, 0.75f}};

    private static ChunkVertexEncoder.Vertex[] quad() {
        final ChunkVertexEncoder.Vertex[] vertices = ChunkVertexEncoder.Vertex.uninitializedQuad();
        for (int i = 0; i < 4; i++) {
            vertices[i].x = POSITIONS[i][0];
            vertices[i].y = POSITIONS[i][1];
            vertices[i].z = POSITIONS[i][2];
            vertices[i].u = UVS[i][0];
            vertices[i].v = UVS[i][1];
            vertices[i].color = -1;
        }
        return vertices;
    }

    private static BlockRenderContext context(int localX, int localY, int localZ, short blockId, short renderType, byte lightValue) {
        final BlockRenderContext ctx = new BlockRenderContext();
        ctx.set(localX, localY, localZ, blockId, renderType, lightValue);
        return ctx;
    }

    private final List<ByteBuffer> buffers = new ArrayList<>();

    private long encode(ContextAwareChunkVertexEncoder encoder, BlockRenderContext ctx, ByteBuffer buffer) {
        buffers.add(buffer);
        encoder.setContext(ctx);
        final long ptr = MemoryUtilities.memAddress(buffer);
        assertEquals(ptr + buffer.capacity(), encoder.writePrimitive(ptr, MATERIAL, quad(), 0));
        return ptr;
    }

    @ParameterizedTest(name = "blockId={0} renderType={1} light={2} local={4},{5},{6}")
    @CsvSource({"42, 0, 7, 7, 2, 4, 1, 1, 2, 0", "-300, -1, 200, 15, 5, 0, 0, 0, 3, 1"})
    void quadRelativeHeaderCarriesExtensionBits(short blockId, short renderType, int light, int expectedLight, int localX, int localY, int localZ, int expectedX, int expectedY, int expectedZ) {
        final ByteBuffer buffer = ByteBuffer.allocateDirect(IrisQuadRelativeChunkVertexType.LAYOUT.bytesPerPrimitive(QuadPrimitiveType.TRIANGULATED));
        final long ptr = encode(new IrisQuadRelativeChunkVertexEncoder(), context(localX, localY, localZ, blockId, renderType, (byte) light), buffer);

        final int extension = MemoryUtilities.memGetInt(ptr + 4) >>> QuadRelativeChunkVertex.EXTENSION_SHIFT;
        assertEquals(expectedX, field(extension, IrisQuadRelativeChunkVertexType.BLOCK_OFFSET_SHIFT, IrisQuadRelativeChunkVertexType.BLOCK_OFFSET_BITS), "x block offset");
        assertEquals(expectedY, field(extension, IrisQuadRelativeChunkVertexType.BLOCK_OFFSET_SHIFT + IrisQuadRelativeChunkVertexType.BLOCK_OFFSET_BITS, IrisQuadRelativeChunkVertexType.BLOCK_OFFSET_BITS), "y block offset");
        assertEquals(expectedZ, field(extension, IrisQuadRelativeChunkVertexType.BLOCK_OFFSET_SHIFT + 2 * IrisQuadRelativeChunkVertexType.BLOCK_OFFSET_BITS, IrisQuadRelativeChunkVertexType.BLOCK_OFFSET_BITS), "z block offset");
        assertEquals(expectedLight, field(extension, IrisQuadRelativeChunkVertexType.LIGHT_SHIFT, IrisQuadRelativeChunkVertexType.LIGHT_BITS), "light");
        assertEquals(renderType & 1, field(extension, IrisQuadRelativeChunkVertexType.RENDER_TYPE_SHIFT, IrisQuadRelativeChunkVertexType.RENDER_TYPE_BITS), "render type");
        assertEquals(blockId, (short) field(extension, IrisQuadRelativeChunkVertexType.BLOCK_ID_SHIFT, IrisQuadRelativeChunkVertexType.BLOCK_ID_BITS), "block id");
    }

    private static int field(int extension, int shift, int bits) {
        return (extension >>> shift) & ((1 << bits) - 1);
    }

    @Test
    void extendedVerticesCarryQuadFields() {
        final ByteBuffer buffer = ByteBuffer.allocateDirect(IrisExtendedChunkVertexType.STRIDE * 4);
        final short blockId = 42;
        final long ptr = encode(new IrisExtendedChunkVertexEncoder(), context(2, 4, 0, blockId, (short) 1, (byte) 7), buffer);

        final int midTex = IrisExtendedChunkVertexType.encodeMidTexture(0.375f, 0.625f);
        final int normal = NormI8.pack(0f, 0f, 1f, 0f);
        final int tangent = NormalHelper.computeTangent(0f, 0f, 1f, new TriView() {
            @Override public float x(int index) { return POSITIONS[index][0]; }
            @Override public float y(int index) { return POSITIONS[index][1]; }
            @Override public float z(int index) { return POSITIONS[index][2]; }
            @Override public float u(int index) { return UVS[index][0]; }
            @Override public float v(int index) { return UVS[index][1]; }
        });
        final int entity = ((blockId + 1) << 1) | 1;
        for (int i = 0; i < 4; i++) {
            final long vertex = ptr + (long) IrisExtendedChunkVertexType.STRIDE * i;
            assertEquals(midTex, MemoryUtilities.memGetInt(vertex + offset("mc_midTexCoord")), "midTex " + i);
            assertEquals(normal, MemoryUtilities.memGetInt(vertex + offset("iris_Normal")), "normal " + i);
            assertEquals(tangent, MemoryUtilities.memGetInt(vertex + offset("at_tangent")), "tangent " + i);
            assertEquals(entity, MemoryUtilities.memGetInt(vertex + offset("mc_Entity")), "entity " + i);
            final int midBlock = ExtendedDataHelper.packMidBlock(2.5f - POSITIONS[i][0], 4.5f - POSITIONS[i][1], 0.5f - POSITIONS[i][2]);
            assertEquals(midBlock | (7 << 24), MemoryUtilities.memGetInt(vertex + offset("at_midBlock")), "midBlock " + i);
        }
    }

    @ParameterizedTest(name = "world={0} cellHoldsBlock={1} -> {2}")
    @CsvSource({"12, true, 12", "40, true, 15", "-3, true, 0", "12, false, 3", ", true, 3"})
    void packLightValueDependsOnThePosition(Integer world, boolean cellHoldsBlock, int expected) {
        final IBlockAccess access = mock(IBlockAccess.class);
        final Block block = new Block(net.minecraft.block.material.Material.rock) {
            @Override
            public int getLightValue(IBlockAccess at, int x, int y, int z) {
                return world;
            }
        }.setLightLevel(0.2f);
        when(access.getBlock(0, 0, 0)).thenReturn(cellHoldsBlock ? block : null);

        final Class<?>[] signature = {Block.class, IBlockAccess.class, int.class, int.class, int.class};
        assertEquals((byte) expected, Reflect.<Byte>invokeStatic(AngelicaChunkBuilderMeshingTask.class, "resolveLightValue", signature, block, access, 0, 0, 0));
    }

    @Test
    void quadRelativeHeaderMatchesExtendedQuadFields() {
        final BlockRenderContext ctx = context(2, 4, 1, (short) 42, (short) 0, (byte) 7);
        final long extended = encode(new IrisExtendedChunkVertexEncoder(), ctx, ByteBuffer.allocateDirect(IrisExtendedChunkVertexType.STRIDE * 4));
        final long header = encode(new IrisQuadRelativeChunkVertexEncoder(), ctx, ByteBuffer.allocateDirect(IrisQuadRelativeChunkVertexType.LAYOUT.bytesPerPrimitive(QuadPrimitiveType.TRIANGULATED)));

        assertArrayEquals(decodeSnorm8(MemoryUtilities.memGetInt(extended + offset("iris_Normal")), 3), decodeHeader(header, "iris_Normal"), "normal");
        assertArrayEquals(decodeSnorm8(MemoryUtilities.memGetInt(extended + offset("at_tangent")), 4), decodeHeader(header, "at_tangent"), "tangent");

        final int extendedMid = MemoryUtilities.memGetInt(extended + offset("mc_midTexCoord"));
        final float[] expectedMid = {(extendedMid & 0xFFFF) * IrisExtendedChunkVertexType.MID_TEX_SCALE, (extendedMid >>> 16) * IrisExtendedChunkVertexType.MID_TEX_SCALE};
        assertArrayEquals(expectedMid, decodeHeader(header, "mc_midTexCoord"), 0.5f / 65535, "midTexCoord");
    }

    private static float[] decodeHeader(long header, String name) {
        final VertexFetchGenerator.Element element = VertexFetchGenerator.plan(IrisQuadRelativeChunkVertexType.LAYOUT).stream()
            .filter(e -> e.name().equals(name)).findFirst().orElseThrow();
        final float[] decoded = new float[element.components().size()];
        for (int i = 0; i < decoded.length; i++) {
            final VertexFetchGenerator.Component c = element.components().get(i);
            assertEquals(VertexFetchGenerator.Scope.HEADER, c.scope(), name);
            final int raw = (int) ((MemoryUtilities.memGetInt(header + 4L * c.word()) >>> c.shift()) & ((1L << c.bits()) - 1));
            decoded[i] = switch (c.conversion()) {
                case UNORM -> raw / (float) ((1L << c.bits()) - 1);
                case SNORM -> Math.max(((raw << (32 - c.bits())) >> (32 - c.bits())) / (float) ((1 << (c.bits() - 1)) - 1), -1f);
                default -> throw new AssertionError(name + " decodes as " + c.conversion());
            };
        }
        return decoded;
    }

    private static float[] decodeSnorm8(int word, int count) {
        final float[] decoded = new float[count];
        for (int i = 0; i < count; i++) {
            decoded[i] = Math.max((byte) (word >>> (8 * i)) / 127f, -1f);
        }
        return decoded;
    }

    private static int offset(String attribute) {
        return IrisExtendedChunkVertexType.VERTEX_FORMAT.getAttribute(attribute).getPointer();
    }
}
