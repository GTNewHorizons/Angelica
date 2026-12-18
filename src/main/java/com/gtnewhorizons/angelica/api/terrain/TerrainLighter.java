package com.gtnewhorizons.angelica.api.terrain;

import com.gtnewhorizons.angelica.rendering.celeritas.VertexArrayQuadView;
import com.gtnewhorizons.angelica.rendering.celeritas.light.LightDataCache;
import com.gtnewhorizons.angelica.rendering.celeritas.light.VanillaDiffuseProvider;
import net.minecraft.block.Block;
import net.minecraft.client.Minecraft;
import net.minecraft.world.IBlockAccess;
import org.embeddedt.embeddium.impl.model.light.LightPipeline;
import org.embeddedt.embeddium.impl.model.light.data.QuadLightData;
import org.embeddedt.embeddium.impl.model.light.flat.FlatLightPipeline;
import org.embeddedt.embeddium.impl.model.light.smooth.SmoothLightPipeline;
import org.embeddedt.embeddium.impl.model.quad.properties.ModelQuadFacing;
import org.embeddedt.embeddium.impl.model.quad.properties.ModelQuadFlags;
import org.embeddedt.embeddium.impl.render.chunk.vertex.format.ChunkVertexEncoder;
import org.embeddedt.embeddium.impl.util.QuadUtil;

/**
 * Per vertex AO and lightmap for block quads, using the chunk mesher's light pipelines over any block access. RGB tint
 * from a {@code BlockLightProvider} isn't applied, and dynamic lights aren't in the result (the mesher adds those per
 * vertex afterwards).
 * <p>
 * Render thread only. Call {@link #reset} with the block access before each bake and {@link #release} after it, so the
 * lighter doesn't keep the world alive. It holds up to 16 regions of light data (about 32 KB each), so keep one per
 * renderer rather than one per bake.
 */
public final class TerrainLighter {

    // Cached 16 block regions, so a bake that moves between them doesn't redo a 20^3 clear each time. Covers a 256
    // block row with x innermost.
    private static final int REGIONS = 16;

    private final Region[] regions = new Region[REGIONS];
    // Consecutive quads are nearly always in the same region
    private Region lastRegion;
    private IBlockAccess world;
    private long useCounter;
    private final ChunkVertexEncoder.Vertex[] vertices = ChunkVertexEncoder.Vertex.uninitializedQuad();
    private final VertexArrayQuadView quad = new VertexArrayQuadView(vertices);
    private final QuadLightData out = new QuadLightData();
    // Last fluid quad, to detect the flipped back face vanilla emits right after it
    private ModelQuadFacing fluidLightFace;
    private final float[] fluidXyz = new float[12];
    private static final int[] REVERSED = { 0, 3, 2, 1 };

    /** Starts a bake over this block access, dropping cached light data */
    public void reset(IBlockAccess world) {
        TerrainRendering.requireRenderThread();
        this.world = world;
        for (Region region : regions) {
            if (region == null) continue;
            region.cache.setWorld(world);
            region.x = Integer.MIN_VALUE;
        }
        lastRegion = null;
        fluidLightFace = null;
    }

    /** Drops the block access and cached light data */
    public void release() {
        reset(null);
    }

    /**
     * Lights one quad of the block at x, y, z.
     *
     * @param xyz        corners as x y z in vertex order, relative to the block at x, y, z (a full top face is y = 1)
     * @param shade      multiply in directional face shading, false for AO only
     * @param fluid      the block is a fluid (see {@link TerrainRendering#isFluid}), quads passed in emit order. Use
     *                   only the light for fluids, not the brightness, the mesher gives them no AO
     * @param brightness out, per vertex AO (times shading if requested), 0 to 1. Not for fluids, see fluid
     * @param light      out, per vertex lightmap, {@code sky << 16 | block}, each 0-240
     */
    public void light(float[] xyz, int x, int y, int z, boolean shade, boolean fluid, float[] brightness,
        int[] light) {
        if (world == null) throw new IllegalStateException("TerrainLighter used outside reset and release");
        light(world.getBlock(x, y, z), xyz, x, y, z, shade, fluid, brightness, light);
    }

    /**
     * Same as {@link #light(float[], int, int, int, boolean, boolean, float[], int[])} for the block being drawn, which
     * can differ from the one at x, y, z (a fluid stored in another block). Saves a block lookup per quad.
     */
    public void light(Block block, float[] xyz, int x, int y, int z, boolean shade, boolean fluid, float[] brightness,
        int[] light) {
        if (world == null) throw new IllegalStateException("TerrainLighter used outside reset and release");
        final Region region = regionFor(x & ~15, y & ~15, z & ~15);
        for (int i = 0; i < 4; i++) {
            vertices[i].x = xyz[i * 3];
            vertices[i].y = xyz[i * 3 + 1];
            vertices[i].z = xyz[i * 3 + 2];
        }
        // The mesher lights a fluid's flipped back face from the front face's side
        final boolean flippedCopy = fluid && fluidLightFace != null && isReversedFluidQuad(xyz);
        // Corners are already block relative, so the quad's block origin is 0
        quad.setup(QuadUtil.calculateNormal(vertices), 0, 0, 0, fluid ? ModelQuadFlags.IS_VANILLA_SHADED : 0,
            flippedCopy ? fluidLightFace : null);
        // Same rule as the mesher: smooth lighting on and the block isn't a light source
        final boolean smoothLighting = Minecraft.isAmbientOcclusionEnabled() && block.getLightValue() == 0;
        final LightPipeline pipeline = smoothLighting ? region.smooth : region.flat;
        pipeline.calculate(quad, x, y, z, out, quad.getCullFace(), quad.getLightFace(), shade, true);
        System.arraycopy(out.br, 0, brightness, 0, 4);
        System.arraycopy(out.lm, 0, light, 0, 4);
        if (fluid && !flippedCopy) {
            fluidLightFace = quad.getLightFace();
            System.arraycopy(xyz, 0, fluidXyz, 0, 12);
        } else if (!fluid) {
            fluidLightFace = null;
        }
    }

    private Region regionFor(int rx, int ry, int rz) {
        final Region last = lastRegion;
        if (last != null && last.x == rx && last.y == ry && last.z == rz) return last;
        return lastRegion = findRegion(rx, ry, rz);
    }

    private Region findRegion(int rx, int ry, int rz) {
        Region unused = null, oldest = null;
        int free = -1;
        for (int i = 0; i < REGIONS; i++) {
            final Region region = regions[i];
            if (region == null) {
                if (free < 0) free = i;
                continue;
            }
            if (region.x == rx && region.y == ry && region.z == rz) {
                region.lastUse = ++useCounter;
                return region;
            }
            if (region.x == Integer.MIN_VALUE) {
                if (unused == null) unused = region;
            } else if (oldest == null || region.lastUse < oldest.lastUse) {
                oldest = region;
            }
        }
        final Region region;
        if (unused != null) {
            region = unused;
        } else if (free >= 0) {
            region = regions[free] = new Region();
            region.cache.setWorld(world);
        } else {
            region = oldest;
        }
        region.x = rx;
        region.y = ry;
        region.z = rz;
        region.lastUse = ++useCounter;
        // Once per region like the mesher does per section, so the pipelines' face caches carry between quads
        region.cache.reset(rx, ry, rz);
        region.smooth.reset();
        region.flat.reset();
        return region;
    }

    private boolean isReversedFluidQuad(float[] xyz) {
        for (int i = 0; i < 4; i++) {
            final int src = REVERSED[i] * 3;
            if (xyz[i * 3] != fluidXyz[src] || xyz[i * 3 + 1] != fluidXyz[src + 1]
                || xyz[i * 3 + 2] != fluidXyz[src + 2]) {
                return false;
            }
        }
        return true;
    }

    private static final class Region {

        final LightDataCache cache = rgbFreeCache();
        final SmoothLightPipeline smooth = new SmoothLightPipeline(cache, VanillaDiffuseProvider.INSTANCE, true);
        final FlatLightPipeline flat = new FlatLightPipeline(cache, VanillaDiffuseProvider.INSTANCE, true);
        int x = Integer.MIN_VALUE, y, z;
        long lastUse;

        // RGB tint isn't returned, so don't let the pipelines work it out per quad
        private static LightDataCache rgbFreeCache() {
            final LightDataCache cache = new LightDataCache();
            cache.setRgbDisabled(true);
            return cache;
        }
    }
}
