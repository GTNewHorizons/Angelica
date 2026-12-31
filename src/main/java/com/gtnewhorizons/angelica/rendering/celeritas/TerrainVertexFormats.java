package com.gtnewhorizons.angelica.rendering.celeritas;

import com.gtnewhorizons.angelica.api.terrain.TerrainRendering;
import com.gtnewhorizons.angelica.glsm.RenderSystem;
import com.gtnewhorizons.angelica.glsm.backend.BackendManager;
import com.gtnewhorizons.angelica.proxy.ClientProxy;
import com.gtnewhorizons.angelica.rendering.celeritas.iris.IrisExtendedChunkVertexType;
import com.gtnewhorizons.angelica.rendering.celeritas.iris.IrisQuadRelativeChunkVertexType;
import net.coderbot.iris.Iris;
import org.embeddedt.embeddium.impl.render.chunk.vertex.format.ChunkMeshFormats;
import org.embeddedt.embeddium.impl.render.chunk.vertex.format.ChunkVertexType;
import org.embeddedt.embeddium.impl.render.chunk.vertex.format.VertexFetchMode;

import java.io.IOException;

public final class TerrainVertexFormats {
    private static final ChunkVertexType IRIS_EXTENDED = new IrisExtendedChunkVertexType();
    private static final ChunkVertexType IRIS_QUAD_RELATIVE = new IrisQuadRelativeChunkVertexType();

    private static String attributesPack = "";
    private static boolean reloadPending;

    private TerrainVertexFormats() {
    }

    public static boolean pullingSupported() {
        return BackendManager.RENDER_BACKEND.vertexIdIncludesBaseVertex() && VertexFetchMode.isPullingSupported();
    }

    private static boolean pullingActive() {
        return ClientProxy.options().performance.useVertexPulling && pullingSupported();
    }

    public static ChunkVertexType forShaders() {
        return pullingActive() && !attributesPack.equals(Iris.getCurrentPackName()) ? IRIS_QUAD_RELATIVE : IRIS_EXTENDED;
    }

    public static void useAttributesForCurrentPack() {
        final String packName = Iris.getCurrentPackName();
        if (!reloadPending) Iris.logger.warn("Shader pack \"{}\" leaves no texture unit for vertex pulling, reloading it with vertex attributes", packName);
        attributesPack = packName;
        reloadPending = true;
    }

    public static void requestPackReload() {
        reloadPending = true;
    }

    public static void reloadPackIfPending() {
        if (!reloadPending) return;
        reloadPending = false;
        reloadPack();
    }

    private static void reloadPack() {
        if (Iris.getCurrentPack().isEmpty()) return;
        try {
            Iris.reload();
        } catch (IOException e) {
            Iris.logger.error("Error reloading shader pack for changed terrain settings", e);
        }
    }

    public static ChunkVertexType forVanilla() {
        if (TerrainRendering.isFullPrecision()) return ChunkMeshFormats.VANILLA_LIKE;
        if (pullingActive() && (RenderSystem.bufferTexturesAreStorageBuffers() || VertexFetchMode.select(ChunkMeshFormats.QUAD_RELATIVE.getLayout()) == VertexFetchMode.PULLED_STORAGE)) {
            return ChunkMeshFormats.QUAD_RELATIVE;
        }
        return ClientProxy.options().performance.useCompactVertexFormat ? ChunkMeshFormats.COMPACT : ChunkMeshFormats.VANILLA_LIKE;
    }
}
