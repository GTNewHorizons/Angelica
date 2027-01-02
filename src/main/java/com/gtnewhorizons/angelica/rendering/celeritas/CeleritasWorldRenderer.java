package com.gtnewhorizons.angelica.rendering.celeritas;

import java.util.Collection;
import java.util.List;

import com.gtnewhorizons.angelica.api.world.WorldDrawStage;
import com.gtnewhorizons.angelica.compat.bop.FogBiomeCache;
import com.gtnewhorizons.angelica.render.CloudRenderer;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.WorldClient;
import net.minecraft.client.renderer.RenderHelper;
import net.minecraft.client.renderer.tileentity.TileEntityRendererDispatcher;
import net.minecraft.client.renderer.tileentity.TileEntitySpecialRenderer;
import net.minecraft.entity.Entity;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.AxisAlignedBB;
import net.minecraftforge.client.ForgeHooksClient;
import net.minecraftforge.client.MinecraftForgeClient;

import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import it.unimi.dsi.fastutil.objects.Reference2ObjectOpenHashMap;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.embeddedt.embeddium.impl.gl.device.CommandList;
import org.embeddedt.embeddium.impl.gl.device.RenderDevice;
import org.embeddedt.embeddium.impl.render.chunk.ChunkRenderMatrices;
import org.embeddedt.embeddium.impl.render.chunk.RenderSection;
import org.embeddedt.embeddium.impl.render.chunk.map.ChunkTracker;
import org.embeddedt.embeddium.impl.render.chunk.map.ChunkTrackerHolder;
import org.embeddedt.embeddium.impl.render.chunk.vertex.format.ChunkVertexType;
import org.embeddedt.embeddium.impl.render.terrain.SimpleWorldRenderer;
import org.embeddedt.embeddium.impl.render.chunk.terrain.TerrainRenderPass;
import org.embeddedt.embeddium.impl.render.viewport.CameraTransform;
import org.embeddedt.embeddium.impl.render.viewport.Viewport;
import org.embeddedt.embeddium.impl.render.viewport.frustum.SimpleFrustum;
import org.joml.FrustumIntersection;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL13;

import com.gtnewhorizons.angelica.compat.ModStatus;
import com.gtnewhorizons.angelica.compat.cubicchunks.CubicChunksAPI;
import com.gtnewhorizons.angelica.compat.mojang.Camera;
import com.gtnewhorizons.angelica.config.AngelicaConfig;
import com.gtnewhorizons.angelica.dynamiclights.DynamicLights;
import com.gtnewhorizons.angelica.dynamiclights.IDynamicLightWorldRenderer;
import com.gtnewhorizons.angelica.glsm.DepthEcho;
import com.gtnewhorizons.angelica.glsm.GLSMAttribStack;
import com.gtnewhorizons.angelica.glsm.GLSMBlend;
import com.gtnewhorizons.angelica.glsm.GLSMCurrentAttribs;
import com.gtnewhorizons.angelica.glsm.GLSMDepthStencilAlpha;
import com.gtnewhorizons.angelica.glsm.GLSMMatrices;
import com.gtnewhorizons.angelica.glsm.GLSMRasterizer;
import com.gtnewhorizons.angelica.glsm.GLSMTextures;
import com.gtnewhorizons.angelica.glsm.StateSet;
import com.gtnewhorizons.angelica.glsm.ffp.FfpExtendedAttribs;
import com.gtnewhorizons.angelica.glsm.profiling.Tracy;
import com.gtnewhorizons.angelica.mixins.interfaces.ITileEntityBoundingBoxCache;
import com.gtnewhorizons.angelica.mixins.interfaces.OverridesShouldRenderInPass;
import com.gtnewhorizons.angelica.profiling.RenderClassTimings;
import com.gtnewhorizons.angelica.proxy.ClientProxy;
import com.gtnewhorizons.angelica.rendering.RenderingState;
import com.gtnewhorizons.angelica.rendering.TileEntityRenderBoundsRegistry;
import com.gtnewhorizons.angelica.rendering.culling.GpuCulling;
import com.gtnewhorizons.angelica.render.WeatherRenderer;
import com.gtnewhorizons.angelica.rendering.culling.GpuTerrainCuller;
import com.gtnewhorizons.angelica.rendering.tesr.AngelicaTesrMeshCache;
import com.gtnewhorizons.angelica.rendering.tesr.GlowReplayExclusions;
import com.gtnewhorizons.angelica.rendering.tesr.ImmediateDrawOrder;
import com.gtnewhorizons.angelica.rendering.tesr.ModelPartBatcher;
import com.gtnewhorizons.angelica.rendering.tesr.PendingTesrDraws;
import com.gtnewhorizons.angelica.rendering.tesr.SectionBuiltBlockEntity;
import com.gtnewhorizons.angelica.rendering.celeritas.api.IrisShaderProvider;
import com.gtnewhorizons.angelica.rendering.celeritas.api.IrisShaderProviderHolder;
import com.gtnewhorizons.angelica.rendering.tesr.TesrAttribution;
import com.gtnewhorizons.angelica.rendering.tesr.TesrBatchRenderer;
import com.gtnewhorizons.angelica.rendering.tesr.TesrLifecycle;
import com.gtnewhorizons.angelica.rendering.tesr.TesrProviderDispatch;
import com.gtnewhorizons.angelica.rendering.tesr.TranslucentPeel;
import com.gtnewhorizons.angelica.rendering.translucency.TranslucencyLayers;
import com.gtnewhorizons.angelica.rendering.translucency.TranslucentLayer;
import net.coderbot.iris.Iris;
import net.coderbot.iris.layer.GbufferPrograms;
import net.coderbot.iris.pipeline.ShadowRenderer;

public class CeleritasWorldRenderer extends SimpleWorldRenderer<WorldClient, AngelicaRenderSectionManager, BlockRenderLayer, TileEntity, CeleritasWorldRenderer.TileEntityRenderContext> implements IDynamicLightWorldRenderer {
    private static final Logger LOGGER = LogManager.getLogger("Angelica");

    private static final Tracy.ZoneId Z_TESR_COLLECT = Tracy.zoneId("tesrCollect", Tracy.COLOR_CLIENT);
    private static final Tracy.ZoneId Z_TESR_DISPATCH = Tracy.zoneId("tesrDispatch", Tracy.COLOR_CLIENT);
    private static final Tracy.ZoneId Z_TESR_MODEL_PARTS = Tracy.zoneId("tesrModelParts", Tracy.COLOR_CLIENT);
    private static final Tracy.ZoneId Z_TESR_RENDER_TE = Tracy.zoneId("tesrRenderTE", Tracy.COLOR_CLIENT);
    private static final long P_BLOCK_ENTITIES_RENDERED = Tracy.plotHandle("blockEntitiesRendered");

    private static final float CAMERA_DISTANCE_SQ_EPSILON = 1.0e-3f;

    private final Minecraft mc;
    private static CeleritasWorldRenderer instance;

    /** Debug flag for wireframe rendering mode. Toggle via /angelica wireframe */
    public static boolean DEBUG_WIREFRAME_MODE = false;

    private final TileEntityRenderContext teRenderContext = new TileEntityRenderContext(false);
    private final TileEntityRenderContext shadowCollectContext = new TileEntityRenderContext(true);
    private Viewport shadowPassPlayerViewport;
    private CameraTransform thirdPersonFaceCamera;
    private float lastFov;
    private int lastThirdPersonView = -1;
    private float lastCameraDistanceSq;
    private boolean useEntityCulling = true;

    private FrustumIntersection teFrustum;
    private CameraTransform teTransform;
    private int teCullEpoch;
    private double teCamX, teCamY, teCamZ;

    private final ObjectArrayList<TileEntity> frameTEs = new ObjectArrayList<>();
    private final ObjectArrayList<TileEntity> frameOverride = new ObjectArrayList<>();
    private final ObjectArrayList<TileEntity> glowReplay = new ObjectArrayList<>();

    private final TileEntityDepthOrder depthOrder = new TileEntityDepthOrder();
    private final Matrix4f savedTextureMatrix = new Matrix4f();
    private final PassOneSchedule passOne = new PassOneSchedule();

    private CeleritasWorldRenderer(Minecraft mc) {
        // Private constructor for singleton
        this.mc = mc;
    }

    public static CeleritasWorldRenderer create(Minecraft mc) {
        instance = new CeleritasWorldRenderer(mc);
        return instance;
    }

    public static CeleritasWorldRenderer getInstance() {
        if (instance == null) {
            throw new IllegalStateException("CeleritasWorldRenderer not initialized");
        }
        return instance;
    }

    public static CeleritasWorldRenderer getInstanceOrNull() {
        return instance;
    }

    public AngelicaRenderSectionManager getRenderSectionManager() {
        return this.renderSectionManager;
    }

    public WorldClient getWorld() {
        return this.world;
    }

    private long asyncEwmaNanos;
    private long uploadEwmaNanos;

    private static long blendEwma(long ewmaNanos, long tookNanos) {
        return ewmaNanos == 0L ? tookNanos : (ewmaNanos * 3 + tookNanos) / 4;
    }

    public void runFrameIdleWork(long deadlineNanos) {
        final AngelicaRenderSectionManager rsm = this.renderSectionManager;
        if (rsm == null || this.world == null || rsm.isInShadowPass()) return;
        RenderDevice.enterManagedCode();
        try {
            long start = System.nanoTime();
            if (start + asyncEwmaNanos > deadlineNanos) return;
            rsm.runAsyncTasks();
            long now = System.nanoTime();
            asyncEwmaNanos = blendEwma(asyncEwmaNanos, now - start);

            start = now;
            if (start + uploadEwmaNanos > deadlineNanos) return;
            rsm.uploadChunks();
            now = System.nanoTime();
            uploadEwmaNanos = blendEwma(uploadEwmaNanos, now - start);
        } finally {
            RenderDevice.exitManagedCode();
        }
    }

    @Override
    public boolean isActive() {
        return this.world != null;
    }

    @Override
    protected void loadWorld(WorldClient world) {
        super.loadWorld(world);
        DynamicLights.setActiveRenderer(this);
    }

    @Override
    protected void unloadWorld() {
        DynamicLights.setActiveRenderer(null);
        this.frameTEs.clear();
        this.frameOverride.clear();
        ShadowRenderer.visibleTileEntities.clear();
        ShadowRenderer.globalTileEntities.clear();
        TesrLifecycle.reset();
        WeatherRenderer.clear();
        GpuCulling.onWorldUnload();
        FfpExtendedAttribs.reset();
        FogBiomeCache.invalidate();
        CloudRenderer.getCloudRenderer().invalidateWorld();
        super.unloadWorld();
    }

    @Override
    public int getEffectiveRenderDistance() {
        return mc.gameSettings.renderDistanceChunks;
    }

    @Override
    public int getMinimumBuildHeight() {
        if (ModStatus.isCubicChunksLoaded) {
            return CubicChunksAPI.getMinHeight(this.world);
        } else {
            return 0;
        }
    }

    @Override
    public int getMaximumBuildHeight() {
        if (ModStatus.isCubicChunksLoaded) {
            return CubicChunksAPI.getMaxHeight(this.world);
        } else {
            return 256;
        }
    }

    private final Matrix4f mainPassModelView = new Matrix4f();
    private ChunkRenderMatrices mainPassMatrices;
    private ChunkRenderMatrices shadowPassMatrices;

    @Override
    protected ChunkRenderMatrices createChunkRenderMatrices() {
        if (renderSectionManager.isInShadowPass()) {
            ChunkRenderMatrices matrices = shadowPassMatrices;
            if (matrices == null) {
                matrices = shadowPassMatrices = new ChunkRenderMatrices(ShadowRenderer.PROJECTION, ShadowRenderer.MODELVIEW);
            }
            return matrices;
        }
        // Minecraft's setupCameraTransform bakes translate(0, -eyeHeight, 0) into the modelview.
        // Chunk rendering passes eye position to drawChunkLayer so vertices arrive at
        // the shader as (vert_world - eye).
        mainPassModelView.set(RenderingState.INSTANCE.getModelViewMatrix());
        final Entity view = mc.renderViewEntity;
        if (view != null) {
            mainPassModelView.translate(0f, view.getEyeHeight(), 0f);
        }
        ChunkRenderMatrices matrices = mainPassMatrices;
        if (matrices == null) {
            matrices = mainPassMatrices = new ChunkRenderMatrices(RenderingState.INSTANCE.getProjectionMatrix(), mainPassModelView);
        }
        return matrices;
    }

    private ChunkVertexType chooseVertexType() {
        final ChunkVertexType vanilla = TerrainVertexFormats.forVanilla();
        final IrisShaderProvider provider = IrisShaderProviderHolder.getProvider();
        if (provider != null) {
            return provider.getVertexType(vanilla);
        }
        return vanilla;
    }

    @Override
    protected AngelicaRenderSectionManager createRenderSectionManager(CommandList commandList) {
        return AngelicaRenderSectionManager.create(chooseVertexType(), this.world, this.renderDistance, commandList);
    }

    @Override
    protected void renderBlockEntityList(List<TileEntity> list, boolean global, TileEntityRenderContext context) {
        collectVisibleBlockEntities(list);
    }

    private int collectVisibleBlockEntities(List<TileEntity> blockEntities) {
        int count = 0;
        for (int i = 0; i < blockEntities.size(); i++) {
            final TileEntity te = blockEntities.get(i);
            if (isTileEntityVisible(te)) {
                frameTEs.add(te);
                count++;
            }
        }
        return count;
    }

    public void updateCameraVisibilityState(float fov, int thirdPersonView, Vector3f offset) {
        // Zoom and camera collisions can change the frustum without moving the view entity.
        final float distanceSq = thirdPersonView == 0 ? 0.0f : offset.lengthSquared();
        // Ignore rotation roundoff, but accumulate small zoom steps since the last update.
        if (fov != lastFov
            || thirdPersonView != lastThirdPersonView
            || Math.abs(distanceSq - lastCameraDistanceSq) > CAMERA_DISTANCE_SQ_EPSILON) {
            scheduleTerrainUpdate();
            lastFov = fov;
            lastThirdPersonView = thirdPersonView;
            lastCameraDistanceSq = distanceSq;
        }
    }

    @Override
    public void setupTerrain(Viewport viewport, CameraState cameraState, int frame, boolean spectator, boolean updateChunksImmediately) {
        this.shadowPassPlayerViewport = null;

        final CameraTransform transform = viewport.getTransform();
        if (transform.x == 0 && transform.y == 0 && transform.z == 0) {
            thirdPersonFaceCamera = null;
            return;
        }

        this.useEntityCulling = ClientProxy.options().performance.useEntityCulling;

        // Same inputs as the shadow pass's state; reusing it keeps a fog-end change made while rendering shadows from
        // dirtying the graph a second time this frame.
        if (renderSectionManager.didShadowPassRunThisFrame() && this.lastCameraState != null) {
            cameraState = this.lastCameraState;
        }

        super.setupTerrain(viewport, cameraState, frame, spectator, updateChunksImmediately);

        // The viewport is entity-relative. Only face selection needs the third-person modelview offset.
        thirdPersonFaceCamera = Camera.INSTANCE.isThirdPerson()
            ? faceCullingCamera(thirdPersonFaceCamera, transform, Camera.INSTANCE.getOffset())
            : null;

        final GpuTerrainCuller terrainCuller = GpuTerrainCuller.activeInstance();
        if (terrainCuller != null) {
            terrainCuller.prepareAllPasses(createChunkRenderMatrices(), renderSectionManager.getRenderLists(),
                thirdPersonFaceCamera != null ? thirdPersonFaceCamera : transform,
                cameraTransform(cameraState.x(), cameraState.y(), cameraState.z()),
                IrisShaderProviderHolder.shouldUseFaceCulling());
        }

        if (DynamicLights.isEnabled() && DynamicLights.FrustumCullingEnabled) {
            DynamicLights.get().processChunkRebuilds(viewport);
        }
    }

    /** Captured before the shadow pass; the shadow pass's clipRenderersByFrustum only sees the shadow frustum. */
    public void setShadowPassPlayerViewport(Viewport viewport) {
        this.shadowPassPlayerViewport = viewport;
    }

    /** Shadow-pass entry from clipRenderersByFrustum; falls back to the last terrain viewport if none was captured. */
    public void setupShadowTerrain(Viewport shadowViewport, CameraState cameraState, int frame, boolean spectator) {
        Viewport playerViewport = this.shadowPassPlayerViewport;
        this.shadowPassPlayerViewport = null;
        if (playerViewport == null) {
            playerViewport = this.getLastViewport();
        }
        if (playerViewport != null) {
            this.setupShadowTerrain(playerViewport, shadowViewport, cameraState, frame, spectator);
        }
    }

    @Override
    public void setupShadowTerrain(Viewport playerViewport, Viewport shadowViewport, CameraState cameraState, int frame, boolean spectator) {
        final CameraTransform transform = playerViewport.getTransform();
        if (transform.x == 0 && transform.y == 0 && transform.z == 0) {
            return;
        }

        this.useEntityCulling = ClientProxy.options().performance.useEntityCulling;

        super.setupShadowTerrain(playerViewport, shadowViewport, cameraState, frame, spectator);

        if (DynamicLights.isEnabled() && DynamicLights.FrustumCullingEnabled) {
            DynamicLights.get().processChunkRebuilds(shadowViewport);
        }

        if (IrisShaderProviderHolder.isActive()) {
            super.renderBlockEntities(this.shadowCollectContext);
        }
    }

    @Override
    protected void processChunkEvents() {
        final ChunkTracker tracker = ChunkTrackerHolder.get(this.world);
        if (tracker instanceof CubeStatusTracker cubic) {
            cubic.forEachEvent(this.renderSectionManager);
            return;
        }
        syncChunkTrackingMode(tracker);
        super.processChunkEvents();
    }

    @Override
    protected void initRenderer(CommandList commandList) {
        final ChunkTracker tracker = ChunkTrackerHolder.get(this.world);
        if (!(tracker instanceof CubeStatusTracker)) {
            syncChunkTrackingMode(tracker);
        }
        super.initRenderer(commandList);
        if (tracker instanceof CubeStatusTracker cubic) {
            cubic.forEachReady(this.renderSectionManager);
        }
    }

    private static void syncChunkTrackingMode(ChunkTracker tracker) {
        tracker.setRequiredNeighborRadius(AngelicaConfig.useVanillaChunkTracking ? 0 : 1);
    }

    public void setCurrentViewport(Viewport viewport) {
        this.currentViewport = viewport;
    }

    static CameraTransform faceCullingCamera(CameraTransform previous, CameraTransform origin, Vector3f offset) {
        // Face masks only use intX/Y/Z. Match CameraTransform's truncation, including at negative coordinates.
        final int x = (int) (origin.x + offset.x);
        final int y = (int) (origin.y + offset.y);
        final int z = (int) (origin.z + offset.z);
        if (previous != null && previous.intX == x && previous.intY == y && previous.intZ == z) {
            return previous;
        }
        return new CameraTransform(x, y, z);
    }

    private CameraTransform cachedCameraTransform;
    private double cachedCamX, cachedCamY, cachedCamZ;

    private CameraTransform cameraTransform(double x, double y, double z) {
        CameraTransform camera = cachedCameraTransform;
        if (camera == null || cachedCamX != x || cachedCamY != y || cachedCamZ != z) {
            camera = cachedCameraTransform = new CameraTransform(x, y, z);
            cachedCamX = x;
            cachedCamY = y;
            cachedCamZ = z;
        }
        return camera;
    }

    public boolean hasVisibleLayer(BlockRenderLayer renderLayer) {
        final Collection<TerrainRenderPass> passes = this.renderSectionManager.getRenderPassConfiguration().vanillaRenderStages().get(renderLayer);
        if (passes == null) return false;
        for (final TerrainRenderPass pass : passes) {
            if (this.renderSectionManager.getRenderLists().hasPass(pass)) return true;
        }
        return false;
    }

    @Override
    public void drawChunkLayer(BlockRenderLayer renderLayer, double x, double y, double z) {
        if (DEBUG_WIREFRAME_MODE) {
            GLSMRasterizer.glPolygonMode(GL11.GL_FRONT_AND_BACK, GL11.GL_LINE);
        }

        final ChunkRenderMatrices matrices = createChunkRenderMatrices();
        final Collection<TerrainRenderPass> passes = this.renderSectionManager.getRenderPassConfiguration().vanillaRenderStages().get(renderLayer);
        if (passes != null && !passes.isEmpty()) {
            final CameraTransform realCamera = cameraTransform(x, y, z);
            final CameraTransform occlusionCamera = thirdPersonFaceCamera != null && !renderSectionManager.isInShadowPass()
                ? thirdPersonFaceCamera : this.getLastViewport().getTransform();
            for (final TerrainRenderPass pass : passes) {
                this.renderSectionManager.renderLayer(matrices, pass, occlusionCamera, realCamera);
            }
        }

        if (DEBUG_WIREFRAME_MODE) {
            GLSMRasterizer.glPolygonMode(GL11.GL_FRONT_AND_BACK, GL11.GL_FILL);
        }

        GLSMCurrentAttribs.glColor4f(1, 1, 1, 1);
    }

    public void renderBlockEntitiesBeforeTranslucent(float partialTicks) {
        if (!passOne.claimEarly()) return;
        glowReplay.clear();
        // Claimed, so pass 1 drawers have to run here even with no block entities
        final boolean blockEntities = anyRendersInPassOne();
        if (!PassOneSchedule.earlyHasWork(blockEntities, WorldDrawStage.hasDrawers(1))) return;
        final Minecraft mc = Minecraft.getMinecraft();
        final boolean layered = TranslucencyLayers.INSTANCE.active();
        final int previousPass = MinecraftForgeClient.getRenderPass();
        final int depth = GLSMAttribStack.pushState(StateSet.BLOCK_ENTITY_PASS);
        savedTextureMatrix.set(GLSMTextures.getTextures().getTextureUnitMatrix(0));
        GLSMMatrices.glMatrixMode(GL11.GL_MODELVIEW);
        GLSMMatrices.glPushMatrix();
        try {
            GLSMDepthStencilAlpha.glDepthMask(true);
            GLSMDepthStencilAlpha.enableAlphaTest();
            GLSMTextures.glActiveTexture(GL13.GL_TEXTURE0);
            GLSMTextures.enableTexture();
            GLSMCurrentAttribs.glColor4f(1f, 1f, 1f, 1f);
            // A layer reads its color as premultiplied, which a blend-disabled draw does not write (TranslucencyLayers).
            if (layered) {
                GLSMBlend.enableBlend();
                GLSMBlend.glBlendFunc(GL11.GL_SRC_ALPHA, GL11.GL_ONE_MINUS_SRC_ALPHA);
            } else if (mc.gameSettings.fancyGraphics) {
                GLSMBlend.disableBlend();
            }
            if (mc.gameSettings.fancyGraphics) GLSMRasterizer.glShadeModel(GL11.GL_FLAT);
            RenderHelper.enableStandardItemLighting();
            mc.entityRenderer.enableLightmap(partialTicks);
            ForgeHooksClient.setRenderPass(1);
            if (layered) TranslucencyLayers.INSTANCE.begin(TranslucentLayer.BLOCK_ENTITIES);
            try {
                renderBlockEntitiesInPhase(partialTicks, blockEntities);
                if (layered) replayGlowDepth(partialTicks);
            } finally {
                if (layered) TranslucencyLayers.INSTANCE.end();
            }
        } finally {
            ForgeHooksClient.setRenderPass(previousPass);
            GLSMMatrices.glMatrixMode(GL11.GL_MODELVIEW);
            GLSMMatrices.glPopMatrix();
            GLSMMatrices.setTextureMatrix(0, savedTextureMatrix);
            GLSMAttribStack.popStateTo(depth);
        }
    }

    private void replayGlowDepth(float partialTicks) {
        if (glowReplay.isEmpty()) return;
        try {
            if (!TranslucencyLayers.INSTANCE.beginGlowReplay()) return;
            try {
                for (int i = 0; i < glowReplay.size(); i++) {
                    replayTE(glowReplay.get(i), partialTicks);
                }
            } finally {
                TranslucencyLayers.INSTANCE.endGlowReplay();
            }
        } finally {
            glowReplay.clear();
        }
    }

    /// Calls the renderer directly, since a depth-only replay must not feed the dispatcher's lighting or
    /// batch-eligibility tracking.
    private static void replayTE(TileEntity tileEntity, float partialTicks) {
        final TileEntitySpecialRenderer renderer = TileEntityRendererDispatcher.instance.getSpecialRenderer(tileEntity);
        if (renderer == null) return;
        final double x = tileEntity.xCoord - TileEntityRendererDispatcher.staticPlayerX;
        final double y = tileEntity.yCoord - TileEntityRendererDispatcher.staticPlayerY;
        final double z = tileEntity.zCoord - TileEntityRendererDispatcher.staticPlayerZ;
        final int depth = GLSMAttribStack.pushState(StateSet.BLEND);
        GLSMCurrentAttribs.glColor4f(1f, 1f, 1f, 1f);
        GLSMTextures.glActiveTexture(GL13.GL_TEXTURE0);
        TesrBatchRenderer.INSTANCE.beginScope();
        try {
            if (AngelicaConfig.enableTESRProviderDispatch && TesrProviderDispatch.tryRender(renderer, tileEntity, x, y, z)) return;
            renderer.renderTileEntityAt(tileEntity, x, y, z, partialTicks);
        } catch (RuntimeException e) {
            if (!tileEntity.isInvalid()) throw e;
        } finally {
            TesrBatchRenderer.INSTANCE.endScope();
            GLSMAttribStack.popStateTo(depth);
        }
    }

    private boolean anyRendersInPassOne() {
        for (int i = 0; i < frameOverride.size(); i++) {
            if (frameOverride.get(i).shouldRenderInPass(1)) return true;
        }
        return false;
    }

    public boolean takeLatePassOne() {
        return passOne.takeLate();
    }

    public void renderBlockEntitiesInPhase(float partialTicks) {
        renderBlockEntitiesInPhase(partialTicks, true);
    }

    /// With blockEntities false only the mod drawers run
    private void renderBlockEntitiesInPhase(float partialTicks, boolean blockEntities) {
        if (Iris.enabled) {
            GbufferPrograms.beginBlockEntities();
            GbufferPrograms.setBlockEntityDefaults();
        }
        try {
            if (blockEntities) {
                final int rendered = renderBlockEntities(partialTicks);
                if (Tracy.ENABLED) Tracy.plotInt(P_BLOCK_ENTITIES_RENDERED, rendered);
            }
            // Inside the block entity phase so the pack lights mod geometry
            WorldDrawStage.run(partialTicks);
        } finally {
            if (Iris.enabled) GbufferPrograms.endBlockEntities();
        }
    }

    public int renderBlockEntities(float partialTicks) {
        AngelicaTesrMeshCache.INSTANCE.tick();
        final int pass = MinecraftForgeClient.getRenderPass();

        TesrBatchRenderer.INSTANCE.beginPass(
            pass == 0 ? TesrBatchRenderer.PASS_MAIN_0 : TesrBatchRenderer.PASS_MAIN_1,
            GLSMMatrices.getModelViewMatrix(),
            TileEntityRendererDispatcher.staticPlayerX,
            TileEntityRendererDispatcher.staticPlayerY,
            TileEntityRendererDispatcher.staticPlayerZ);
        ModelPartBatcher.INSTANCE.begin(ModelPartBatcher.Mode.BLOCK_ENTITIES);
        PendingTesrDraws.beginPass();
        ImmediateDrawOrder.beginPass();
        TranslucentPeel.beginPass();
        int count = 0;
        try {
            if (pass == 0) {
                teRenderContext.set(partialTicks, pass);
                final Viewport viewport = this.currentViewport;
                this.teTransform = viewport != null ? viewport.getTransform() : null;
                this.teFrustum = viewport != null && ClientProxy.options().performance.sectionGatedTesrCulling && viewport.getFrustum() instanceof SimpleFrustum simpleFrustum ? simpleFrustum.getFrustumIntersection() : null;
                this.teCullEpoch++;
                this.teCamX = TileEntityRendererDispatcher.staticPlayerX;
                this.teCamY = TileEntityRendererDispatcher.staticPlayerY;
                this.teCamZ = TileEntityRendererDispatcher.staticPlayerZ;
                frameTEs.clear();
                frameOverride.clear();
                if (Tracy.ENABLED) Tracy.beginZone(Z_TESR_COLLECT);
                try {
                    super.renderBlockEntities(teRenderContext);
                } finally {
                    if (Tracy.ENABLED) Tracy.endZone();
                }
                this.teFrustum = null;
                this.teTransform = null;
                if (Tracy.ENABLED) Tracy.beginZone(Z_TESR_DISPATCH);
                try {
                    if (ClientProxy.options().performance.translucencyMode.sorts()) {
                        depthOrder.sortBackToFront(frameTEs, teCamX, teCamY, teCamZ);
                    }
                    for (int i = 0; i < frameTEs.size(); i++) {
                        final TileEntity te = frameTEs.get(i);
                        if (!(te instanceof OverridesShouldRenderInPass)) {
                            dispatchTE(te, partialTicks);
                            count++;
                            continue;
                        }
                        frameOverride.add(te);
                        if (te.shouldRenderInPass(0)) {
                            dispatchTE(te, partialTicks);
                            count++;
                        }
                    }
                } finally {
                    if (Tracy.ENABLED) Tracy.endZone();
                }
                passOne.markPending();
            } else {
                if (Tracy.ENABLED) Tracy.beginZone(Z_TESR_DISPATCH);
                try {
                    for (int i = 0; i < frameOverride.size(); i++) {
                        final TileEntity te = frameOverride.get(i);
                        if (te.shouldRenderInPass(pass)) {
                            dispatchTE(te, partialTicks);
                            count++;
                        }
                    }
                } finally {
                    if (Tracy.ENABLED) Tracy.endZone();
                }
            }
        } finally {
            ImmediateDrawOrder.endPass();
        }
        PendingTesrDraws.endPass();
        TranslucentPeel.flush();
        if (Tracy.ENABLED) Tracy.beginZone(Z_TESR_MODEL_PARTS);
        try {
            ModelPartBatcher.INSTANCE.flush();
        } finally {
            if (Tracy.ENABLED) Tracy.endZone();
        }
        TesrBatchRenderer.INSTANCE.flush();
        return count;
    }

    @Override
    protected int renderSectionBlockEntities(RenderSection section, List<TileEntity> blockEntities, boolean culled, TileEntityRenderContext renderContext) {
        if (renderContext.shadowCollect) {
            (culled ? ShadowRenderer.visibleTileEntities : ShadowRenderer.globalTileEntities).add(blockEntities);
            return blockEntities.size();
        }

        if (culled) {
            if (section.getBuiltContext() instanceof AngelicaBuiltRenderSectionData angelicaData) {
                if (TeDistanceMath.distSqToSection(teCamX, teCamY, teCamZ,
                    section.getOriginX(), section.getOriginY(), section.getOriginZ()) >= angelicaData.maxTeRenderDistSq) {
                    return 0;
                }
                if (teFrustum != null) {
                    return collectGatedSectionBlockEntities(section, angelicaData, blockEntities);
                }
            }

            return collectVisibleBlockEntities(blockEntities);
        }

        int count = 0;
        for (int i = 0; i < blockEntities.size(); i++) {
            final TileEntity te = blockEntities.get(i);
            if (!(te.getDistanceFrom(teCamX, teCamY, teCamZ) < te.getMaxRenderDistanceSquared())) continue;
            if (isTileEntityVisible(te)) {
                frameTEs.add(te);
                count++;
            }
        }
        return count;
    }

    private int collectGatedSectionBlockEntities(RenderSection section, AngelicaBuiltRenderSectionData angelicaData, List<TileEntity> blockEntities) {
        final CameraTransform t = this.teTransform;
        final float ox = (section.getOriginX() - t.intX) - t.fracX;
        final float oy = (section.getOriginY() - t.intY) - t.fracY;
        final float oz = (section.getOriginZ() - t.intZ) - t.fracZ;

        final int verdict = sectionVerdict(angelicaData, ox, oy, oz);
        if (verdict >= 0) {
            return 0;
        }

        if (verdict == FrustumIntersection.INSIDE) {
            for (int i = 0; i < blockEntities.size(); i++) frameTEs.add(blockEntities.get(i));
            return blockEntities.size();
        }

        final float[] bounds = angelicaData.culledBlockEntityBounds;
        if (bounds.length != blockEntities.size() * 6) {
            throw new IllegalStateException("culledBlockEntityBounds desync: " + bounds.length + " floats for " + blockEntities.size() + " tile entities");
        }

        int count = 0;
        for (int i = 0, b = 0; i < blockEntities.size(); i++, b += 6) {
            if (teFrustum.testAab(ox + bounds[b], oy + bounds[b + 1], oz + bounds[b + 2],
                ox + bounds[b + 3], oy + bounds[b + 4], oz + bounds[b + 5])) {
                frameTEs.add(blockEntities.get(i));
                count++;
            }
        }
        return count;
    }

    private int sectionVerdict(AngelicaBuiltRenderSectionData angelicaData, float ox, float oy, float oz) {
        if (angelicaData.cullEpoch == this.teCullEpoch) {
            return angelicaData.cullVerdict;
        }
        final int verdict = this.teFrustum.intersectAab(ox, oy, oz, ox + 16.0f, oy + 16.0f, oz + 16.0f);
        angelicaData.cullEpoch = this.teCullEpoch;
        angelicaData.cullVerdict = verdict;
        return verdict;
    }

    private boolean isTileEntityVisible(TileEntity tileEntity) {
        final ITileEntityBoundingBoxCache teCache = (ITileEntityBoundingBoxCache) tileEntity;

        final byte boundsClass = teCache.angelica$boundsClass();
        if (boundsClass != TileEntityRenderBoundsRegistry.INFINITE) {
            final AxisAlignedBB aabb = boundsClass == TileEntityRenderBoundsRegistry.DYNAMIC ? tileEntity.getRenderBoundingBox() : teCache.angelica$getCachedRenderBoundingBox();
            return aabb == null || isAabbVisible(aabb);
        }
        return true;
    }

    private boolean isAabbVisible(AxisAlignedBB aabb) {
        final FrustumIntersection frustum = this.teFrustum;
        if (frustum == null) {
            return this.currentViewport.isBoxVisible(aabb.minX, aabb.minY, aabb.minZ, aabb.maxX, aabb.maxY, aabb.maxZ);
        }
        final CameraTransform t = this.teTransform;
        return frustum.testAab(
            (float) (aabb.minX - t.intX) - t.fracX,
            (float) (aabb.minY - t.intY) - t.fracY,
            (float) (aabb.minZ - t.intZ) - t.fracZ,
            (float) (aabb.maxX - t.intX) - t.fracX,
            (float) (aabb.maxY - t.intY) - t.fracY,
            (float) (aabb.maxZ - t.intZ) - t.fracZ);
    }

    private final Reference2ObjectOpenHashMap<Class<?>, Class<?>> teLabelClasses = new Reference2ObjectOpenHashMap<>();

    private Class<?> teLabelClass(TileEntity tileEntity) {
        final Class<?> teClass = tileEntity.getClass();
        Class<?> label = teLabelClasses.get(teClass);
        if (label == null) {
            final TileEntitySpecialRenderer renderer = TileEntityRendererDispatcher.instance.getSpecialRenderer(tileEntity);
            label = renderer != null ? renderer.getClass() : teClass;
            teLabelClasses.put(teClass, label);
        }
        return label;
    }

    private void dispatchTE(TileEntity tileEntity, float partialTicks) {
        if (tileEntity instanceof SectionBuiltBlockEntity built) {
            final TileEntityRendererDispatcher dispatcher = TileEntityRendererDispatcher.instance;
            if (!(tileEntity.getDistanceFrom(dispatcher.field_147560_j, dispatcher.field_147561_k, dispatcher.field_147558_l) < tileEntity.getMaxRenderDistanceSquared())) {
                return;
            }
            if (built.angelica$drawBuilt(
                tileEntity.xCoord - TileEntityRendererDispatcher.staticPlayerX,
                tileEntity.yCoord - TileEntityRendererDispatcher.staticPlayerY,
                tileEntity.zCoord - TileEntityRendererDispatcher.staticPlayerZ)) {
                return;
            }
        }
        PendingTesrDraws.beforeTileEntity(tileEntity);
        TranslucentPeel.beforeBlockEntity();
        try {
            final long start = Tracy.ENABLED ? System.nanoTime() : 0L;
            final boolean attribute = Tracy.ENABLED && TesrAttribution.currentRenderable == null;
            if (attribute) TesrAttribution.currentRenderable = tileEntity.getClass();
            if (Tracy.ENABLED) Tracy.beginZone(Z_TESR_RENDER_TE);
            if (DepthEcho.armed() && !GlowReplayExclusions.excludes(tileEntity)) DepthEcho.beginTracking();
            try {
                TileEntityRendererDispatcher.instance.renderTileEntity(tileEntity, partialTicks);
            } finally {
                if (DepthEcho.endTracking()) glowReplay.add(tileEntity);
                if (Tracy.ENABLED) Tracy.endZone();
                if (attribute) TesrAttribution.currentRenderable = null;
                if (Tracy.ENABLED) RenderClassTimings.TESR.add(teLabelClass(tileEntity), System.nanoTime() - start);
            }
        } catch (RuntimeException e) {
            if (tileEntity.isInvalid()) {
                LOGGER.warn("Suppressed exception rendering invalid TileEntity {} at ({}, {}, {})", tileEntity.getClass().getName(), tileEntity.xCoord, tileEntity.yCoord, tileEntity.zCoord, e);
            } else {
                throw e;
            }
        }
    }

    public boolean isEntityVisible(Entity entity) {
        // During shadow pass, don't cull entities - shadow rendering uses different frustum
        if (!this.useEntityCulling || this.renderSectionManager.isInShadowPass()) {
            return true;
        }

        AxisAlignedBB box = entity.getBoundingBox();
        if (box == null) {
            box = entity.boundingBox;
        }

        if (TileEntityRenderBoundsRegistry.isInfiniteExtentsBox(box)) {
            return true;
        }

        return this.isBoxVisible(box.minX, box.minY, box.minZ, box.maxX, box.maxY, box.maxZ);
    }

    public static class TileEntityRenderContext {
        /** Collects shadow-pass block entity lists for ShadowRenderer instead of rendering. */
        final boolean shadowCollect;
        public float partialTicks;
        public int pass;

        TileEntityRenderContext(boolean shadowCollect) {
            this.shadowCollect = shadowCollect;
        }

        public TileEntityRenderContext set(float partialTicks, int pass) {
            this.partialTicks = partialTicks;
            this.pass = pass;
            return this;
        }
    }
}
