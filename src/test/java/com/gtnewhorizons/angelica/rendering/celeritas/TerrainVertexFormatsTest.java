package com.gtnewhorizons.angelica.rendering.celeritas;

import com.gtnewhorizons.angelica.glsm.GLCoreTest;
import com.gtnewhorizons.angelica.glsm.testutil.Reflect;
import com.gtnewhorizons.angelica.proxy.ClientProxy;
import com.gtnewhorizons.angelica.rendering.celeritas.iris.IrisExtendedChunkVertexType;
import com.gtnewhorizons.angelica.rendering.celeritas.iris.IrisQuadRelativeChunkVertexType;
import me.jellysquid.mods.sodium.client.gui.SodiumGameOptions;
import net.coderbot.iris.Iris;
import net.coderbot.iris.config.IrisConfig;
import net.coderbot.iris.shaderpack.ShaderPack;
import org.embeddedt.embeddium.impl.gl.buffer.GlBufferTarget;
import org.embeddedt.embeddium.impl.gl.device.CommandList;
import org.embeddedt.embeddium.impl.gl.device.RenderDevice;
import org.embeddedt.embeddium.impl.render.chunk.RenderPassConfiguration;
import org.embeddedt.embeddium.impl.render.chunk.compile.sorting.QuadPrimitiveType;
import org.embeddedt.embeddium.impl.render.chunk.region.RenderRegionManager;
import org.embeddedt.embeddium.impl.render.chunk.terrain.TerrainRenderPass;
import org.embeddedt.embeddium.impl.render.chunk.terrain.material.Material;
import org.embeddedt.embeddium.impl.render.chunk.terrain.material.parameters.AlphaCutoffParameter;
import org.embeddedt.embeddium.impl.render.chunk.terrain.sampling.TerrainSampling;
import org.embeddedt.embeddium.impl.render.chunk.vertex.format.ChunkMeshFormats;
import org.embeddedt.embeddium.impl.render.chunk.vertex.format.ChunkVertexType;
import org.embeddedt.embeddium.impl.render.chunk.vertex.format.VertexFetchMode;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.util.Arrays;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assumptions.assumeTrue;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

@GLCoreTest
class TerrainVertexFormatsTest {

    private Object savedOptions, savedPack, savedPackName, savedIrisConfig;

    @BeforeEach
    void save() {
        savedOptions = Reflect.getStatic(ClientProxy.class, "CONFIG");
        savedPack = Reflect.getStatic(Iris.class, "currentPack");
        savedPackName = Reflect.getStatic(Iris.class, "currentPackName");
        savedIrisConfig = Reflect.getStatic(Iris.class, "irisConfig");
    }

    @AfterEach
    void restore() {
        Reflect.setStatic(ClientProxy.class, "CONFIG", savedOptions);
        Reflect.setStatic(Iris.class, "currentPack", savedPack);
        Reflect.setStatic(Iris.class, "currentPackName", savedPackName);
        Reflect.setStatic(Iris.class, "irisConfig", savedIrisConfig);
        Reflect.setStatic(TerrainVertexFormats.class, "attributesPack", "");
        Reflect.setStatic(TerrainVertexFormats.class, "attributesReloadPending", false);
    }

    @Test
    void withoutAPackOnlyStorageBufferPullingReplacesAttributes() {
        assumeTrue(TerrainVertexFormats.pullingSupported(), "vertex pulling unsupported");
        final SodiumGameOptions options = new SodiumGameOptions();
        Reflect.setStatic(ClientProxy.class, "CONFIG", options);

        final boolean storage = RenderDevice.INSTANCE.getDeviceFunctions().supportsStorageVertexFetch();
        assertEquals(storage, TerrainVertexFormats.forVanilla() == ChunkMeshFormats.QUAD_RELATIVE);
        assertInstanceOf(IrisQuadRelativeChunkVertexType.class, TerrainVertexFormats.forShaders());

        options.performance.useVertexPulling = false;
        assertInstanceOf(IrisExtendedChunkVertexType.class, TerrainVertexFormats.forShaders());
    }

    @Test
    void regionManagerSizesAndTargetsItsArenasForTheFetchMode() {
        assumeTrue(TerrainVertexFormats.pullingSupported(), "vertex pulling unsupported");
        final long limit = RenderDevice.INSTANCE.getDeviceFunctions().vertexDataLimit(VertexFetchMode.select(ChunkMeshFormats.QUAD_RELATIVE.getLayout()));

        assertGeometryLayout(limit, GlBufferTarget.TEXTURE_BUFFER, ChunkMeshFormats.QUAD_RELATIVE);
        assertGeometryLayout(Long.MAX_VALUE, GlBufferTarget.ARRAY_BUFFER, ChunkMeshFormats.VANILLA_LIKE);
        assertGeometryLayout(limit, GlBufferTarget.ARRAY_BUFFER, ChunkMeshFormats.VANILLA_LIKE, ChunkMeshFormats.QUAD_RELATIVE);
    }

    private static void assertGeometryLayout(long maximumBytes, GlBufferTarget target, ChunkVertexType... types) {
        final List<TerrainRenderPass> passes = Arrays.stream(types).map(type -> new TerrainRenderPass("layout", null, false, false, false, false, 0, type, QuadPrimitiveType.TRIANGULATED, Map.of())).toList();
        final Material material = new Material(passes.get(0), AlphaCutoffParameter.ZERO, false);
        final RenderPassConfiguration<String> config = new RenderPassConfiguration<>(Map.of("layout", material), Map.of("layout", passes), material, material, material, TerrainSampling.NATIVE);
        RenderDevice.enterManagedCode();
        try {
            final CommandList commandList = RenderDevice.INSTANCE.createCommandList();
            final RenderRegionManager manager = new RenderRegionManager(commandList, config);
            final Object layout = Reflect.get(manager, "geometryLayout");
            manager.delete(commandList);
            assertEquals(maximumBytes, Reflect.<Long>get(layout, "maximumBytes"));
            assertEquals(target, Reflect.get(layout, "target"));
        } finally {
            RenderDevice.exitManagedCode();
        }
    }

    @Test
    void attributeFallbackReloadsThePackOnce() throws IOException {
        assumeTrue(TerrainVertexFormats.pullingSupported(), "vertex pulling unsupported");
        final IrisConfig config = mock(IrisConfig.class);
        doThrow(new IOException("reload")).when(config).initialize();
        Reflect.setStatic(Iris.class, "irisConfig", config);
        Reflect.setStatic(Iris.class, "currentPack", Reflect.allocate(ShaderPack.class));
        Reflect.setStatic(Iris.class, "currentPackName", "pack");
        Reflect.setStatic(ClientProxy.class, "CONFIG", new SodiumGameOptions());
        assertInstanceOf(IrisQuadRelativeChunkVertexType.class, TerrainVertexFormats.forShaders());

        TerrainVertexFormats.reloadPackIfPending();
        verify(config, never()).initialize();

        TerrainVertexFormats.useAttributesForCurrentPack();
        assertInstanceOf(IrisExtendedChunkVertexType.class, TerrainVertexFormats.forShaders());
        TerrainVertexFormats.reloadPackIfPending();
        TerrainVertexFormats.reloadPackIfPending();
        verify(config, times(1)).initialize();
        assertInstanceOf(IrisExtendedChunkVertexType.class, TerrainVertexFormats.forShaders());

        Reflect.setStatic(Iris.class, "currentPackName", "other");
        assertInstanceOf(IrisQuadRelativeChunkVertexType.class, TerrainVertexFormats.forShaders());
    }
}
