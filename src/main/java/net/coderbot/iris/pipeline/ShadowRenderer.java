package net.coderbot.iris.pipeline;

import com.google.common.collect.ImmutableList;
import com.gtnewhorizons.angelica.api.shadows.ShadowCasters;
import com.gtnewhorizons.angelica.api.shadows.ShadowStage;
import com.gtnewhorizons.angelica.compat.mojang.Camera;
import com.gtnewhorizons.angelica.compat.mojang.GameModeUtil;
import com.gtnewhorizons.angelica.compat.toremove.MatrixStack;
import com.gtnewhorizons.angelica.config.AngelicaConfig;
import com.gtnewhorizons.angelica.glsm.GLDebug;
import com.gtnewhorizons.angelica.glsm.GLSMCurrentAttribs;
import com.gtnewhorizons.angelica.glsm.GLSMDepthStencilAlpha;
import com.gtnewhorizons.angelica.glsm.GLSMDraws;
import com.gtnewhorizons.angelica.glsm.GLSMEnable;
import com.gtnewhorizons.angelica.glsm.GLSMMatrices;
import com.gtnewhorizons.angelica.glsm.GLSMAttribStack;
import com.gtnewhorizons.angelica.glsm.GLSMRasterizer;
import com.gtnewhorizons.angelica.glsm.GLSMTextures;
import com.gtnewhorizons.angelica.glsm.StateSet;
import com.gtnewhorizons.angelica.glsm.profiling.Tracy;
import com.gtnewhorizons.angelica.mixins.interfaces.OverridesShouldRenderInPass;
import com.gtnewhorizons.angelica.profiling.RenderClassTimings;
import com.gtnewhorizons.angelica.rendering.tesr.EntityShadowReplay;
import com.gtnewhorizons.angelica.rendering.tesr.ModelPartBatcher;
import com.gtnewhorizons.angelica.rendering.tesr.PendingTesrDraws;
import com.gtnewhorizons.angelica.rendering.tesr.SectionBuiltBlockEntity;
import com.gtnewhorizons.angelica.rendering.tesr.TesrBatchRenderer;
import com.gtnewhorizons.angelica.rendering.tesr.TileEntityLight;
import com.gtnewhorizons.angelica.glsm.RenderSystem;
import com.gtnewhorizons.angelica.rendering.DeferredEntityOverlay;
import com.gtnewhorizons.angelica.rendering.PlayerReflectionCapture;
import com.gtnewhorizons.angelica.rendering.RenderingState;
import com.gtnewhorizons.angelica.rendering.celeritas.AngelicaRenderSectionManager;
import com.gtnewhorizons.angelica.rendering.celeritas.CeleritasWorldRenderer;
import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import lombok.Setter;
import net.coderbot.iris.Iris;
import net.coderbot.iris.compat.dh.DHCompat;
import net.coderbot.iris.gui.option.IrisVideoSettings;
import net.coderbot.iris.layer.GbufferPrograms;
import net.coderbot.iris.shaderpack.PackDirectives;
import net.coderbot.iris.shaderpack.PackShadowDirectives;
import net.coderbot.iris.shaderpack.ProgramSource;
import net.coderbot.iris.shaderpack.ShadowCullState;
import net.coderbot.iris.shadow.ShadowMatrices;
import net.coderbot.iris.shadows.CullingDataCache;
import net.coderbot.iris.shadows.ShadowCompositeRenderer;
import net.coderbot.iris.shadows.ShadowGraphGate;
import net.coderbot.iris.shadows.ShadowRenderTargets;
import net.coderbot.iris.shadows.frustum.BoxCuller;
import net.coderbot.iris.shadows.frustum.CullEverythingFrustum;
import net.coderbot.iris.shadows.frustum.FrustumHolder;
import net.coderbot.iris.shadows.frustum.advanced.AdvancedShadowCullingFrustum;
import net.coderbot.iris.shadows.frustum.advanced.SafeZoneCullingFrustum;
import net.coderbot.iris.shadows.frustum.fallback.BoxCullingFrustum;
import net.coderbot.iris.shadows.frustum.fallback.NonCullingFrustum;
import net.coderbot.iris.uniforms.CapturedRenderingState;
import net.coderbot.iris.uniforms.CelestialUniforms;
import net.minecraft.block.Block;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.WorldClient;
import net.minecraft.client.renderer.EntityRenderer;
import net.minecraft.client.renderer.RenderGlobal;
import net.minecraft.client.renderer.culling.Frustrum;
import net.minecraft.client.renderer.entity.RenderManager;
import net.minecraft.client.renderer.texture.TextureMap;
import net.minecraft.client.renderer.tileentity.TileEntityRendererDispatcher;
import net.minecraft.entity.Entity;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.profiler.Profiler;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.tileentity.TileEntityBeacon;
import net.minecraft.world.World;
import org.embeddedt.embeddium.impl.render.viewport.Viewport;
import org.embeddedt.embeddium.impl.render.viewport.ViewportProvider;
import org.joml.Matrix4f;
import org.joml.Matrix4fc;
import org.joml.Vector3d;
import org.joml.Vector3f;
import org.joml.Vector4f;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.ARBTextureSwizzle;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL13;
import org.lwjgl.opengl.GL14;
import org.lwjgl.opengl.GL30;

import java.nio.FloatBuffer;
import java.nio.IntBuffer;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.function.BooleanSupplier;

public class ShadowRenderer {
	private static final long P_SHADOW_ENTITIES_RENDERED = Tracy.plotHandle("shadow.entitiesRendered");
	private static final Tracy.ZoneId Z_GEN_MIPMAP = Tracy.zoneId("genMipmap", Tracy.COLOR_IRIS);
	private static final Tracy.ZoneId Z_SHADOW_FRUSTUM = Tracy.zoneId("shadowFrustum", Tracy.COLOR_IRIS);
	private static final Tracy.ZoneId Z_SHADOW_VIEWPORT = Tracy.zoneId("shadowViewport", Tracy.COLOR_IRIS);
	private static final Tracy.ZoneId Z_SHADOW_MODEL_PARTS = Tracy.zoneId("shadowModelParts", Tracy.COLOR_IRIS);
	private static final Tracy.ZoneId Z_SHADOW_GRAPH_JOIN = Tracy.zoneId("shadowGraphJoin", Tracy.COLOR_IRIS);

	public static final Matrix4f MODELVIEW = new Matrix4f();
    public static final FloatBuffer MODELVIEW_BUFFER = BufferUtils.createFloatBuffer(16);
	public static final Matrix4f PROJECTION = new Matrix4f();
	public static final List<List<TileEntity>> visibleTileEntities = new ArrayList<>();
	public static final List<List<TileEntity>> globalTileEntities = new ArrayList<>();
	public static boolean ACTIVE = false;
	// Pack's block entity shadow settings for the current pass, read by ShadowCasters
	public static boolean BLOCK_ENTITIES = true, LIGHT_BLOCK_ENTITIES = true;

	public static Frustrum FRUSTUM;

	private static final Comparator<Entity> ENTITY_CLASS_COMPARATOR = Comparator.comparingInt(a -> System.identityHashCode(a.getClass()));
	private static final NonCullingFrustum NON_CULLING_FRUSTUM = new NonCullingFrustum();
	private static final CullEverythingFrustum CULL_EVERYTHING_FRUSTUM = new CullEverythingFrustum();

	public static ShadowRenderTargets CURRENT_TARGETS = null;
	private final float halfPlaneLength;
	private final float voxelDistance;
	private final float renderDistanceMultiplier;
	private final float entityShadowDistanceMultiplier;
	private final int resolution;
	private final float intervalSize;
	private final Float fov;
	private final ShadowRenderTargets targets;
	private final ShadowCullState packCullingState;
	private final ShadowCompositeRenderer compositeRenderer;
	private boolean packHasVoxelization;
	@Setter
    private boolean playerReflectionCaptureEnabled = true;
	private final boolean shouldRenderTerrain;
	private final boolean shouldRenderTranslucent;
	private final boolean shouldRenderEntities;
	private final boolean shouldRenderPlayer;
	private final boolean shouldRenderBlockEntities;
	private final boolean shouldRenderLightBlockEntities;
	private final boolean shouldRenderBeaconBeams;
	private final float sunPathRotation;
	private final List<MipmapPass> mipmapPasses = new ArrayList<>();
	private final String debugStringOverall;
	private FrustumHolder terrainFrustumHolder;
	private FrustumHolder entityFrustumHolder;
	private int renderedShadowEntities = 0;
	private int renderedShadowTileEntities = 0;
	private Profiler profiler;
	private final ObjectArrayList<Entity> renderedEntitiesList = new ObjectArrayList<>(64);
	private final MatrixStack shadowModelView = new MatrixStack();
	private final CelestialUniforms celestialUniforms;


	private static final class MemoizedBoxCuller {
		private BoxCuller culler;
		private double lastDistance;

		BoxCuller get(double distance) {
			if (culler == null) {
				culler = new BoxCuller(distance);
				lastDistance = distance;
			} else if (lastDistance != distance) {
				culler.setMaxDistance(distance);
				lastDistance = distance;
			}
			return culler;
		}
	}

	private static final class FrustumCaches {
		final AdvancedShadowCullingFrustum advancedFrustum = new AdvancedShadowCullingFrustum();
		final MemoizedBoxCuller boxCuller = new MemoizedBoxCuller();
		final MemoizedBoxCuller advancedBoxCuller = new MemoizedBoxCuller();
		final MemoizedBoxCuller safeZoneDistanceCuller = new MemoizedBoxCuller();
		SafeZoneCullingFrustum safeZoneFrustum;
		BoxCullingFrustum boxCullingFrustum;
		String distanceInfo = "(unavailable)";
		String cullingInfo = "(unavailable)";
		int infoBranch = -1;
		double infoDistance = Double.NaN;
		int infoRenderDistanceBlocks = -1;
		boolean infoHasSafeZone;
		boolean infoPackSetter;
	}

	private static final int INFO_BRANCH_DISTANCE_ONLY = 0;
	private static final int INFO_BRANCH_ADVANCED = 1;

	private static final long SHADOW_RELAY_MAX_AGE_NANOS = 250_000_000L;

	public static boolean SHADOW_TERRAIN_RELAID = true;
	private static float activeShadowAngle = Float.NaN;

	private final FrustumCaches terrainFrustumCaches = new FrustumCaches();
	private final FrustumCaches entityFrustumCaches = new FrustumCaches();
	private float lastGraphShadowAngle = Float.NaN;
	private float relayShadowAngle = Float.NaN;
	/** A shadow search was submitted by the last shadow pass; with async occlusion its lists are published by this pass's join. */
	private boolean shadowSearchPending;
	private float searchedShadowAngle = Float.NaN;

	private float shadowAngleDelta() {
		final Vector4f light = celestialUniforms.getShadowLightPositionInWorldSpace();
		final float x = light.x(), y = light.y(), z = light.z();
		final float length = (float) Math.sqrt(x * x + y * y + z * z);
		return ShadowGraphGate.deltaForElevation(length > 0.0f ? y / length : 1.0f,
			ShadowGraphGate.degreesToRotation(AngelicaConfig.shadowGraphAngleDelta),
			AngelicaConfig.shadowGraphHorizonScale);
	}

	private long lastRelayNanos;
	private final Vector3f shadowLightVectorCache = new Vector3f();
	private final MemoizedBoxCuller tileEntityCuller = new MemoizedBoxCuller();
	private final boolean shouldRenderDH;
	private final float nearPlane, farPlane;
	private final BooleanSupplier packUsesShadowtex1;

	public ShadowRenderer(ProgramSource shadow, PackDirectives directives, ShadowRenderTargets shadowRenderTargets, ShadowCompositeRenderer compositeRenderer, BooleanSupplier packUsesShadowtex1) {

		this.profiler = Minecraft.getMinecraft().mcProfiler;
		SHADOW_TERRAIN_RELAID = true;
		activeShadowAngle = Float.NaN;

		final PackShadowDirectives shadowDirectives = directives.getShadowDirectives();
		this.nearPlane = shadowDirectives.getNearPlane();
		this.farPlane = shadowDirectives.getFarPlane();

		this.halfPlaneLength = shadowDirectives.getDistance();
		this.voxelDistance = shadowDirectives.getVoxelDistance();
		this.renderDistanceMultiplier = shadowDirectives.getDistanceRenderMul();
		this.entityShadowDistanceMultiplier = shadowDirectives.getEntityShadowDistanceMul();
		this.resolution = shadowDirectives.getResolution();
		this.intervalSize = shadowDirectives.getIntervalSize();
		this.shouldRenderTerrain = shadowDirectives.shouldRenderTerrain();
		this.shouldRenderTranslucent = shadowDirectives.shouldRenderTranslucent();
		this.shouldRenderEntities = shadowDirectives.shouldRenderEntities();
		this.shouldRenderPlayer = shadowDirectives.shouldRenderPlayer();
		this.shouldRenderBlockEntities = shadowDirectives.shouldRenderBlockEntities();
		this.shouldRenderLightBlockEntities = shadowDirectives.shouldRenderLightBlockEntities();
		this.shouldRenderBeaconBeams = directives.isBeaconBeamShadow();
		this.shouldRenderDH = shadowDirectives.isDhShadowEnabled().orElse(false);
		this.packUsesShadowtex1 = packUsesShadowtex1;

		this.compositeRenderer = compositeRenderer;

		debugStringOverall = "half plane = " + halfPlaneLength + " meters @ " + resolution + "x" + resolution;

		this.terrainFrustumHolder = new FrustumHolder("terrain");
		this.entityFrustumHolder = new FrustumHolder("entity");

		this.fov = shadowDirectives.getFov();
		this.targets = shadowRenderTargets;

		if (shadow != null) {
			// Assume that the shader pack is doing voxelization if a geometry shader is detected.
			// Also assume voxelization if image load / store is detected.
			this.packHasVoxelization = shadow.getGeometrySource().isPresent();
			this.packCullingState = shadowDirectives.getCullingState();
		} else {
			this.packHasVoxelization = false;
			this.packCullingState = ShadowCullState.DEFAULT;
		}

		this.sunPathRotation = directives.getSunPathRotation();
		this.celestialUniforms = new CelestialUniforms(this.sunPathRotation);

//		this.buffers = new RenderBuffers();
//
//		if (this.buffers instanceof RenderBuffersExt) {
//			this.renderBuffersExt = (RenderBuffersExt) buffers;
//		} else {
//			this.renderBuffersExt = null;
//		}

		configureSamplingSettings(shadowDirectives);
	}

	public void setUsesImages(boolean usesImages) {
		this.packHasVoxelization = packHasVoxelization || usesImages;
		this.shadowWritesImages = usesImages;
	}

	private boolean shadowWritesImages;

	public boolean shadowTerrainAlwaysRelays() {
		return !shouldRenderTerrain || voxelizationActive() || shadowWritesImages;
	}

	public static boolean shadowGraphGateIsNotBypassed() {
		return !(Iris.getPipelineManager().getPipelineNullable() instanceof DeferredWorldRenderingPipeline deferred)
            || deferred.getShadowRenderer() == null || !deferred.getShadowRenderer().shadowTerrainAlwaysRelays();
	}

    public static MatrixStack createShadowModelView(float sunPathRotation, float intervalSize) {
		// Use entity position for shadow matrix
		final Vector3d entityPos = Camera.INSTANCE.getEntityPos();

		final float angle = Float.isNaN(activeShadowAngle) ? getShadowAngle() : activeShadowAngle;

		// Set up our modelview matrix stack
		final MatrixStack modelView = new MatrixStack();
		ShadowMatrices.createModelViewMatrix(modelView, angle, intervalSize, sunPathRotation, entityPos.x, entityPos.y, entityPos.z);

		return modelView;
	}

	private MatrixStack getShadowModelView(float shadowAngle) {
		final Vector3d entityPos = Camera.INSTANCE.getEntityPos();

		shadowModelView.reset();
		ShadowMatrices.createModelViewMatrix(shadowModelView, shadowAngle, this.intervalSize, this.sunPathRotation, entityPos.x, entityPos.y, entityPos.z);
		return shadowModelView;
	}

	private static WorldClient getLevel() {
		return Objects.requireNonNull(Minecraft.getMinecraft().theWorld);
	}

	private static float getSkyAngle() {
        return Minecraft.getMinecraft().theWorld.getCelestialAngle(CapturedRenderingState.INSTANCE.getTickDelta());
	}

	private static float getSunAngle() {
		final float skyAngle = getSkyAngle();

		if (skyAngle < 0.75F) {
			return skyAngle + 0.25F;
		} else {
			return skyAngle - 0.75F;
		}
	}

	private static float getShadowAngle() {
		float shadowAngle = getSunAngle();

		if (!CelestialUniforms.isDay()) {
			shadowAngle -= 0.5F;
		}

		return shadowAngle;
	}

	private void configureSamplingSettings(PackShadowDirectives shadowDirectives) {
		final ImmutableList<PackShadowDirectives.DepthSamplingSettings> depthSamplingSettings =
			shadowDirectives.getDepthSamplingSettings();

		final ImmutableList<PackShadowDirectives.SamplingSettings> colorSamplingSettings =
			shadowDirectives.getColorSamplingSettings();

		GLSMTextures.glActiveTexture(GL13.GL_TEXTURE4);

		configureDepthSampler(targets.getDepthTexture().getTextureId(), depthSamplingSettings.get(0));

		configureDepthSampler(targets.getDepthTextureNoTranslucents().getTextureId(), depthSamplingSettings.get(1));

		for (int i = 0; i < Math.min(colorSamplingSettings.size(), targets.getNumColorTextures()); i++) {
			if (targets.get(i) == null) continue;
			int glTextureId = targets.get(i).getMainTexture();

			configureSampler(glTextureId, colorSamplingSettings.get(i));
		}

		GLSMTextures.glActiveTexture(GL13.GL_TEXTURE0);
	}

    private final IntBuffer swizzleBuf = BufferUtils.createIntBuffer(4);
	private void configureDepthSampler(int glTextureId, PackShadowDirectives.DepthSamplingSettings settings) {
		if (settings.getHardwareFiltering()) {
			// We have to do this or else shadow hardware filtering breaks entirely!
			RenderSystem.texParameteri(glTextureId, GL11.GL_TEXTURE_2D, GL14.GL_TEXTURE_COMPARE_MODE, GL30.GL_COMPARE_REF_TO_TEXTURE);
		}

		// Workaround for issues with old shader packs like Chocapic v4.
		// They expected the driver to put the depth value in z, but it's supposed to only
		// be available in r. So we set up the swizzle to fix that.
        swizzleBuf.rewind();
        swizzleBuf.put(new int[] { GL11.GL_RED, GL11.GL_RED, GL11.GL_RED, GL11.GL_ONE }).rewind();
		RenderSystem.texParameteriv(glTextureId, GL11.GL_TEXTURE_2D, ARBTextureSwizzle.GL_TEXTURE_SWIZZLE_RGBA, swizzleBuf);

		configureSampler(glTextureId, settings);
	}

	private void configureSampler(int glTextureId, PackShadowDirectives.SamplingSettings settings) {
		if (settings.getMipmap()) {
			final int filteringMode = settings.getNearest() ? GL11.GL_NEAREST_MIPMAP_LINEAR : GL11.GL_LINEAR_MIPMAP_LINEAR;
			mipmapPasses.add(new MipmapPass(glTextureId, filteringMode));
		}

		if (!settings.getNearest()) {
			// Make sure that things are smoothed
			RenderSystem.texParameteri(glTextureId, GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MIN_FILTER, GL11.GL_LINEAR);
			RenderSystem.texParameteri(glTextureId, GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MAG_FILTER, GL11.GL_LINEAR);
		} else {
			RenderSystem.texParameteri(glTextureId, GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MIN_FILTER, GL11.GL_NEAREST);
			RenderSystem.texParameteri(glTextureId, GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MAG_FILTER, GL11.GL_NEAREST);
		}
	}

	private void generateMipmaps() {
		GLSMTextures.glActiveTexture(GL13.GL_TEXTURE4);

		for (MipmapPass mipmapPass : mipmapPasses) {
			setupMipmappingForTexture(mipmapPass.getTexture(), mipmapPass.getTargetFilteringMode());
		}

		GLSMTextures.glActiveTexture(GL13.GL_TEXTURE0);
	}

	private void setupMipmappingForTexture(int texture, int filteringMode) {
		if (Tracy.ENABLED) {
			Tracy.beginZone(Z_GEN_MIPMAP);
			Tracy.zoneValue(texture);
		}
		try {
			RenderSystem.generateMipmaps(texture, GL11.GL_TEXTURE_2D);
		} finally {
			if (Tracy.ENABLED) Tracy.endZone();
		}
		RenderSystem.texParameteri(texture, GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MIN_FILTER, filteringMode);
	}

	private FrustumHolder createShadowFrustum(float renderMultiplier, FrustumHolder holder, FrustumCaches caches) {
		// TODO: Cull entities / block entities with Advanced Frustum Culling even if voxelization is detected.
		final int renderDistanceBlocks = Minecraft.getMinecraft().gameSettings.renderDistanceChunks * 16;

		if ((packCullingState == ShadowCullState.DISTANCE || packHasVoxelization) && packCullingState != ShadowCullState.ADVANCED && packCullingState != ShadowCullState.SAFE_ZONE) {
			final double distance = halfPlaneLength * renderMultiplier;
			final boolean packSetter = packCullingState == ShadowCullState.DISTANCE;
			final boolean capped = distance <= 0 || distance > renderDistanceBlocks;

			if (infoInputsChanged(caches, INFO_BRANCH_DISTANCE_ONLY, distance, renderDistanceBlocks, false, packSetter)) {
				final String reason = packSetter ? "(set by shader pack)" : "(voxelization detected)";

				if (capped) {
					caches.distanceInfo = renderDistanceBlocks + " blocks (capped by normal render distance)";
					caches.cullingInfo = "disabled " + reason;
				} else {
					caches.distanceInfo = distance + " blocks (set by shader pack)";
					caches.cullingInfo = "distance only " + reason;
				}
			}

			if (capped) {
				return applyInfo(holder, NON_CULLING_FRUSTUM, caches);
			}

			return applyInfo(holder, getOrCreateBoxCullingFrustum(distance, caches), caches);
		} else {
			final boolean hasSafeZone = packCullingState == ShadowCullState.SAFE_ZONE;

			if (hasSafeZone && renderMultiplier < 0) renderMultiplier = 1.0f;

			final boolean userSetter = renderMultiplier < 0;
			double distance = (hasSafeZone ? voxelDistance : halfPlaneLength) * renderMultiplier;

			if (userSetter) {
                // TODO: GUI
				distance = IrisVideoSettings.shadowDistance * 16; // can be zero :(
			}

			final boolean capped = distance >= renderDistanceBlocks && !hasSafeZone;
			final boolean cullEverything = !capped && distance == 0.0 && !hasSafeZone;

			if (infoInputsChanged(caches, INFO_BRANCH_ADVANCED, distance, renderDistanceBlocks, hasSafeZone, !userSetter)) {
				if (capped) {
					caches.distanceInfo = renderDistanceBlocks + " blocks (capped by normal render distance)";
				} else {
					caches.distanceInfo = distance + " blocks " + (userSetter ? "(set by user)" : "(set by shader pack)");
				}

				if (cullEverything) {
					caches.cullingInfo = "no shadows rendered";
				} else {
					caches.cullingInfo = hasSafeZone ? "Safe Zone Frustum Culling enabled" : "Advanced Occlusion Culling enabled";
				}
			}

			if (cullEverything) {
				return applyInfo(holder, CULL_EVERYTHING_FRUSTUM, caches);
			}

			final BoxCuller boxCuller = capped ? null : caches.advancedBoxCuller.get(distance);

			final Vector4f shadowLightPosition = celestialUniforms.getShadowLightPositionInWorldSpace();
			shadowLightVectorCache.set(shadowLightPosition.x(), shadowLightPosition.y(), shadowLightPosition.z());
			shadowLightVectorCache.normalize();

			final Matrix4fc projView = ((shouldRenderDH && DHCompat.hasRenderingEnabled()) ? DHCompat.getProjection() : RenderingState.INSTANCE.getProjectionMatrix());

			if (hasSafeZone) {
				if (caches.safeZoneFrustum == null) {
					caches.safeZoneFrustum = new SafeZoneCullingFrustum();
				}
				caches.safeZoneFrustum.init(RenderingState.INSTANCE.getModelViewMatrix(), projView, shadowLightVectorCache,
					boxCuller, caches.safeZoneDistanceCuller.get(halfPlaneLength * renderMultiplier));
				return applyInfo(holder, caches.safeZoneFrustum, caches);
			} else {
				caches.advancedFrustum.init(RenderingState.INSTANCE.getModelViewMatrix(), projView, shadowLightVectorCache, boxCuller);
				return applyInfo(holder, caches.advancedFrustum, caches);
			}
		}
	}

	private static boolean infoInputsChanged(FrustumCaches caches, int branch, double distance, int renderDistanceBlocks, boolean hasSafeZone, boolean packSetter) {
		if (caches.infoBranch == branch && caches.infoDistance == distance
			&& caches.infoRenderDistanceBlocks == renderDistanceBlocks
			&& caches.infoHasSafeZone == hasSafeZone && caches.infoPackSetter == packSetter) {
			return false;
		}

		caches.infoBranch = branch;
		caches.infoDistance = distance;
		caches.infoRenderDistanceBlocks = renderDistanceBlocks;
		caches.infoHasSafeZone = hasSafeZone;
		caches.infoPackSetter = packSetter;
		return true;
	}

	private static FrustumHolder applyInfo(FrustumHolder holder, Frustrum frustum, FrustumCaches caches) {
		final boolean changed = !caches.cullingInfo.equals(holder.getCullingInfo())
			|| !caches.distanceInfo.equals(holder.getDistanceInfo());
		holder.setInfo(frustum, caches.distanceInfo, caches.cullingInfo);

		if (changed) {
			Iris.logger.info("Shadow culling ({}): {}, {}", holder.getRole(), caches.cullingInfo, caches.distanceInfo);
		}

		return holder;
	}

	private static BoxCullingFrustum getOrCreateBoxCullingFrustum(double distance, FrustumCaches caches) {
		final BoxCuller culler = caches.boxCuller.get(distance);

		if (caches.boxCullingFrustum == null) {
			caches.boxCullingFrustum = new BoxCullingFrustum(culler);
		}
		return caches.boxCullingFrustum;
	}

	private void setupGlState(Matrix4f projMatrix) {
		GLSMRasterizer.glViewport(0, 0, resolution, resolution);

		// Set up our projection matrix and load it into the legacy matrix stack
		RenderSystem.setupProjectionMatrix(projMatrix);

		// Disable backface culling
		// This partially works around an issue where if the front face of a mountain isn't visible, it casts no
		// shadow.
		//
		// However, it only partially resolves issues of light leaking into caves.
		//
		// TODO: Better way of preventing light from leaking into places where it shouldn't
		GLSMRasterizer.disableCull();
	}

	private void restoreGlState() {
		// Restore backface culling
        GLSMRasterizer.enableCull();

		// Make sure to unload the projection matrix
		RenderSystem.restoreProjectionMatrix();

		GLSMDepthStencilAlpha.glDepthFunc(GL11.GL_LEQUAL);
		GLSMDepthStencilAlpha.glClearDepth(1.0);

		// Restore main framebuffer and viewport
		Minecraft mc = Minecraft.getMinecraft();
		mc.getFramebuffer().bindFramebuffer(false);
		GLSMRasterizer.glViewport(0, 0, mc.displayWidth, mc.displayHeight);
	}

	private void copyPreTranslucentDepth() {
		if (!packUsesShadowtex1.getAsBoolean()) {
			return;
		}

		profiler.endStartSection("iris_shadow_translucent_depth_copy");

		targets.copyPreTranslucentDepth();
	}

	private void renderEntities(EntityRenderer levelRenderer, Frustrum frustum, Object bufferSource, MatrixStack modelView, double cameraX, double cameraY, double cameraZ, float tickDelta) {
		profiler.startSection("iris_shadow_cull");

		renderedEntitiesList.clear();

		final boolean playerIsSpectator = GameModeUtil.isSpectator();
		final EntityPlayer player = Minecraft.getMinecraft().thePlayer;

		final List<Entity> weatherEffects = getLevel().weatherEffects;
		for (int i = 0; i < weatherEffects.size(); i++) {
			final Entity entity = weatherEffects.get(i);
			if (!hiddenInBothPasses(entity) && entity.isInRangeToRender3d(cameraX, cameraY, cameraZ)) renderedEntitiesList.add(entity);
		}

		for (Entity entity : getLevel().loadedEntityList) {
			if (playerIsSpectator && entity == player) continue;

			if (!entity.ignoreFrustumCheck && !frustum.isBoundingBoxInFrustum(entity.boundingBox)) continue;

			if (hiddenInBothPasses(entity)) continue;

			renderedEntitiesList.add(entity);
		}

		profiler.endStartSection("iris_shadow_sort");

		renderedEntitiesList.unstableSort(ENTITY_CLASS_COMPARATOR);

		profiler.endStartSection("iris_shadow_build_geometry");

		setupEntityShadowState(modelView, cameraX, cameraY, cameraZ);
		ModelPartBatcher.INSTANCE.begin(ModelPartBatcher.Mode.ENTITIES, true);
		try {
			if (playerReflectionCaptureEnabled) {
				PlayerReflectionCapture.begin(player);
			}
			for (Entity entity : renderedEntitiesList) {
				final long start = Tracy.ENABLED ? System.nanoTime() : 0L;
				final boolean recording = AngelicaConfig.entityShadowReplayEnabled() && EntityShadowReplay.beginEntity(entity, tickDelta);
				boolean completed = false;
				try {
					completed = RenderManager.instance.renderEntitySimple(entity, tickDelta);
				} finally {
					if (recording) EntityShadowReplay.endEntity(completed);
					if (Tracy.ENABLED) RenderClassTimings.SHADOW_ENTITY.add(entity.getClass(), System.nanoTime() - start);
				}
			}
		} finally {
			flushShadowModelParts();
			PlayerReflectionCapture.end();
			teardownEntityShadowState();
		}

		renderedShadowEntities = renderedEntitiesList.size();
		renderedEntitiesList.clear();
		if (Tracy.ENABLED) Tracy.plotInt(P_SHADOW_ENTITIES_RENDERED, renderedShadowEntities);

		profiler.endSection();
	}

	private boolean entityFrustumConstrained;

	private Frustrum createEntityShadowFrustum(double entityX, double entityY, double entityZ) {
        // Shader packs can shrink the entity shadow distance so faraway entities skip the shadow pass
        entityFrustumConstrained = false;
		if (Tracy.ENABLED) Tracy.beginZone(Z_SHADOW_FRUSTUM);
		try {
			if (entityShadowDistanceMultiplier == 1.0F || entityShadowDistanceMultiplier < 0.0F) {
				entityFrustumHolder.setInfo(terrainFrustumHolder.getFrustum(), terrainFrustumHolder.getDistanceInfo(), terrainFrustumHolder.getCullingInfo());
				return entityFrustumHolder.getFrustum();
			}

			entityFrustumConstrained = true;
			entityFrustumHolder = createShadowFrustum(renderDistanceMultiplier * entityShadowDistanceMultiplier, entityFrustumHolder, entityFrustumCaches);
			final Frustrum frustum = entityFrustumHolder.getFrustum();
			frustum.setPosition(entityX, entityY, entityZ);
			return frustum;
		} finally {
			if (Tracy.ENABLED) Tracy.endZone();
		}
	}

	private void applyEntityShadowViewport(Frustrum entityShadowFrustum) {
		if (Tracy.ENABLED) Tracy.beginZone(Z_SHADOW_VIEWPORT);
		try {
			CeleritasWorldRenderer.getInstance().setCurrentViewport(((ViewportProvider) entityShadowFrustum).sodium$createViewport());
		} finally {
			if (Tracy.ENABLED) Tracy.endZone();
		}
	}

	private void renderShadowEntitiesAndPlayer(EntityRenderer levelRenderer, Frustrum entityShadowFrustum, MatrixStack modelView, double entityX, double entityY, double entityZ, float tickDelta) {
		if (shouldRenderEntities) {
			renderEntities(levelRenderer, entityShadowFrustum, null, modelView, entityX, entityY, entityZ, tickDelta);
		} else if (shouldRenderPlayer) {
			renderPlayerEntity(levelRenderer, entityShadowFrustum, null, modelView, entityX, entityY, entityZ, tickDelta);
		}
	}

	private static boolean voxelizationActive() {
		return Iris.getPipelineManager().getPipelineNullable() instanceof DeferredWorldRenderingPipeline deferred && deferred.getShadowVoxelizationCompute() != null;
	}

	private void renderSolidShadowTerrain(Minecraft mc, RenderGlobal rg, Camera playerCamera) {
		// Render all opaque terrain unless pack requests not to
		if (shouldRenderTerrain) {
			mc.renderEngine.bindTexture(TextureMap.locationBlocksTexture);
			final boolean leftOut = GLSMDraws.leaveOutUnbuiltDraws(false);
			try {
				rg.sortAndRender(mc.renderViewEntity, 0, playerCamera.getPartialTicks());
			} finally {
				GLSMDraws.leaveOutUnbuiltDraws(leftOut);
			}
		}

		// Reset viewport in case terrain rendering changed it
		GLSMRasterizer.glViewport(0, 0, resolution, resolution);
	}

	// Saved RenderManager position for shadow pass
    private double savedRenderPosX, savedRenderPosY, savedRenderPosZ;

    /** Flushes deferred shadow-pass geometry while GL_POLYGON_OFFSET_FILL is still enabled. */
    private static void flushShadowModelParts() {
        if (Tracy.ENABLED) Tracy.beginZone(Z_SHADOW_MODEL_PARTS);
        try {
            ModelPartBatcher.INSTANCE.flush();
            PlayerReflectionCapture.flush();
            DeferredEntityOverlay.flush();
        } finally {
            if (Tracy.ENABLED) Tracy.endZone();
        }
    }

    private void setupEntityShadowState(MatrixStack modelView, double cameraX, double cameraY, double cameraZ) {
        savedRenderPosX = RenderManager.renderPosX;
        savedRenderPosY = RenderManager.renderPosY;
        savedRenderPosZ = RenderManager.renderPosZ;

        RenderManager.renderPosX = cameraX;
        RenderManager.renderPosY = cameraY;
        RenderManager.renderPosZ = cameraZ;

        GLSMEnable.glEnable(GL11.GL_POLYGON_OFFSET_FILL);
        GLSMRasterizer.glPolygonOffset(1.0f, 1.0f);

        GLSMMatrices.glPushMatrix();
        MODELVIEW_BUFFER.clear().rewind();
        modelView.peek().getModel().get(MODELVIEW_BUFFER);
        GLSMMatrices.glLoadMatrix(MODELVIEW_BUFFER);

        GbufferPrograms.beginEntities();
    }

    private void teardownEntityShadowState() {
        GbufferPrograms.endEntities();

        GLSMMatrices.glPopMatrix();

        GLSMEnable.glDisable(GL11.GL_POLYGON_OFFSET_FILL);
        GLSMRasterizer.glPolygonOffset(0.0f, 0.0f);

        RenderManager.renderPosX = savedRenderPosX;
        RenderManager.renderPosY = savedRenderPosY;
        RenderManager.renderPosZ = savedRenderPosZ;
    }

	private void renderPlayerEntity(EntityRenderer levelRenderer, Frustrum frustum, Object bufferSource, MatrixStack modelView, double cameraX, double cameraY, double cameraZ, float tickDelta) {
		profiler.startSection("iris_shadow_cull");

		EntityPlayer player = Minecraft.getMinecraft().thePlayer;

		// Skip if spectating or outside frustum
		if (GameModeUtil.isSpectator()) {
			profiler.endSection();
			renderedShadowEntities = 0;
			return;
		}

		if (!player.ignoreFrustumCheck && !frustum.isBoundingBoxInFrustum(player.boundingBox)) {
			profiler.endSection();
			renderedShadowEntities = 0;
			return;
		}

		profiler.endStartSection("iris_shadow_build_geometry");

		int shadowEntities = 0;

		setupEntityShadowState(modelView, cameraX, cameraY, cameraZ);
		ModelPartBatcher.INSTANCE.begin(ModelPartBatcher.Mode.ENTITIES, true);
		try {
			if (player.riddenByEntity != null && !hiddenInBothPasses(player.riddenByEntity)) {
				RenderManager.instance.renderEntitySimple(player.riddenByEntity, tickDelta);
				shadowEntities++;
			}

			if (player.ridingEntity != null && !hiddenInBothPasses(player.ridingEntity)) {
				RenderManager.instance.renderEntitySimple(player.ridingEntity, tickDelta);
				shadowEntities++;
			}

			if (playerReflectionCaptureEnabled) {
				PlayerReflectionCapture.begin(player);
			}
			if (!hiddenInBothPasses(player)) {
				RenderManager.instance.renderEntitySimple(player, tickDelta);
				shadowEntities++;
			}
		} finally {
			flushShadowModelParts();
			PlayerReflectionCapture.end();
			teardownEntityShadowState();
		}

		renderedShadowEntities = shadowEntities;

		profiler.endSection();
	}

    private boolean renderTileEntity(TileEntity tile, double cameraX, double cameraY, double cameraZ, float partialTicks) {
        // The beacon renderer draws nothing but the beam, so skipping the tile entity skips only the beam
        final boolean beaconBeam = tile instanceof TileEntityBeacon;
        if (beaconBeam && !shouldRenderBeaconBeams) {
            return false;
        }
        final double distSq = tile.getDistanceFrom(cameraX, cameraY, cameraZ);
        if (distSq >= tile.getMaxRenderDistanceSquared()) {
            return false;
        }
        if (!beaconBeam && AngelicaConfig.cullShadowTileEntities) {
            final int maxD = AngelicaConfig.shadowTileEntityMaxDistance;
            if (distSq >= (double) maxD * maxD) {
                return false;
            }
            if (AngelicaConfig.shadowSkipInMeshTileEntities) {
                final Block block = tile.getBlockType();
                if (block != null && block.getRenderType() != -1) {
                    return false;
                }
            }
        }
        if (tile instanceof OverridesShouldRenderInPass && !tile.shouldRenderInPass(0) && !tile.shouldRenderInPass(1)) {
            return false;
        }
        if (tile instanceof SectionBuiltBlockEntity built && built.angelica$drawBuilt(
            (double) tile.xCoord - cameraX, (double) tile.yCoord - cameraY, (double) tile.zCoord - cameraZ)) {
            return true;
        }
        final World world = tile.getWorldObj();
        int brightness = TileEntityLight.packedLight(world, tile.xCoord, tile.yCoord, tile.zCoord, world.getLightBrightnessForSkyBlocks(tile.xCoord, tile.yCoord, tile.zCoord, 0));
        PendingTesrDraws.beforeTileEntity(tile);
        GLSMCurrentAttribs.setLightmapTextureCoords(GL13.GL_TEXTURE1, (float) brightness % 65536, (float) brightness / 65536);
        GLSMCurrentAttribs.glColor4f(1.0F, 1.0F, 1.0F, 1.0F);
        TileEntityRendererDispatcher.instance.renderTileEntityAt(tile,
            (double)tile.xCoord - cameraX,
            (double)tile.yCoord - cameraY,
            (double)tile.zCoord - cameraZ,
            partialTicks
        );
        return true;
    }

	private static boolean hiddenInBothPasses(Entity entity) {
		return !entity.shouldRenderInPass(0) && !entity.shouldRenderInPass(1);
	}

	private static boolean emitsLight(TileEntity tile) {
		return tile.getBlockType().getLightValue(tile.getWorldObj(), tile.xCoord, tile.yCoord, tile.zCoord) > 0;
	}

	private void renderTileEntities(Object bufferSource, MatrixStack modelView, double cameraX, double cameraY, double cameraZ, float partialTicks, boolean hasEntityFrustum, boolean lightsOnly) {
		profiler.startSection("iris_shadow_build_blockentities");

		int shadowTileEntities = 0;
		BoxCuller culler = null;
		if (hasEntityFrustum) {
			double distance = halfPlaneLength * (renderDistanceMultiplier * entityShadowDistanceMultiplier);
			culler = tileEntityCuller.get(distance);
			culler.setPosition(cameraX, cameraY, cameraZ);
		}

        GLSMMatrices.glPushMatrix();
        MODELVIEW_BUFFER.clear().rewind();
        modelView.peek().getModel().get(MODELVIEW_BUFFER);
        GLSMMatrices.glLoadMatrix(MODELVIEW_BUFFER);

        TesrBatchRenderer.INSTANCE.beginPass(TesrBatchRenderer.PASS_SHADOW, modelView.peek().getModel(), cameraX, cameraY, cameraZ);

        GbufferPrograms.beginBlockEntities();
        GbufferPrograms.setBlockEntityDefaults();
        ModelPartBatcher.INSTANCE.begin(ModelPartBatcher.Mode.BLOCK_ENTITIES, true);
        PendingTesrDraws.beginPass();

		for (int b = 0, bn = visibleTileEntities.size(); b < bn; b++) {
			final List<TileEntity> bucket = visibleTileEntities.get(b);
			for (int i = 0, n = bucket.size(); i < n; i++) {
				final TileEntity tileEntity = bucket.get(i);
				if (hasEntityFrustum && (culler.isCulled(tileEntity.xCoord - 1, tileEntity.yCoord - 1, tileEntity.zCoord - 1, tileEntity.xCoord + 1, tileEntity.yCoord + 1, tileEntity.zCoord + 1))) {
					continue;
				}
				if (lightsOnly && !emitsLight(tileEntity)) {
					continue;
				}
				if (renderTileEntity(tileEntity, cameraX, cameraY, cameraZ, partialTicks)) shadowTileEntities++;
			}
		}
		for (int b = 0, bn = globalTileEntities.size(); b < bn; b++) {
			final List<TileEntity> bucket = globalTileEntities.get(b);
			for (int i = 0, n = bucket.size(); i < n; i++) {
				final TileEntity tileEntity = bucket.get(i);
				if (hasEntityFrustum && (culler.isCulled(tileEntity.xCoord - 1, tileEntity.yCoord - 1, tileEntity.zCoord - 1, tileEntity.xCoord + 1, tileEntity.yCoord + 1, tileEntity.zCoord + 1))) {
					continue;
				}
				if (lightsOnly && !emitsLight(tileEntity)) {
					continue;
				}
				if (renderTileEntity(tileEntity, cameraX, cameraY, cameraZ, partialTicks)) shadowTileEntities++;
			}
		}

        PendingTesrDraws.endPass();
        flushShadowModelParts();
        TesrBatchRenderer.INSTANCE.flush();

        GbufferPrograms.endBlockEntities();
        GLSMMatrices.glPopMatrix();

		renderedShadowTileEntities = shadowTileEntities;

		profiler.endSection();
	}

	private void renderShadowCasters(ShadowStage stage, MatrixStack modelView, double cameraX, double cameraY, double cameraZ, float partialTicks) {
		if (!ShadowCasters.hasCasters()) return;
		try (GLDebug.Scope s = GLDebug.scope("shadow:casters")) {
			GLSMMatrices.glPushMatrix();
			MODELVIEW_BUFFER.clear().rewind();
			modelView.peek().getModel().get(MODELVIEW_BUFFER);
			GLSMMatrices.glLoadMatrix(MODELVIEW_BUFFER);
			// Off like for shadow terrain, whatever entities or translucent terrain left it at
			final int cullDepth = GLSMAttribStack.pushState(StateSet.CULL);
			GLSMRasterizer.disableCull();
			GbufferPrograms.beginBlockEntities();
			GbufferPrograms.setBlockEntityDefaults();
			// Block entities get shadow_block (shadow if the pack has none), shadow_water is only for translucent terrain
			final boolean translucent = stage == ShadowStage.TRANSLUCENT;
			if (translucent) GbufferPrograms.pushOverridePhase(WorldRenderingPhase.TERRAIN_TRANSLUCENT);
			try {
				ShadowCasters.renderAll(stage, cameraX, cameraY, cameraZ, partialTicks);
			} finally {
				if (translucent) GbufferPrograms.popOverridePhase();
				GbufferPrograms.endBlockEntities();
				GLSMAttribStack.popStateTo(cullDepth);
				GLSMMatrices.glPopMatrix();
			}
		}
	}

	public void renderShadows(EntityRenderer levelRenderer, Camera playerCamera) {
        final Minecraft mc = Minecraft.getMinecraft();
        final RenderGlobal rg = mc.renderGlobal;

        // We have to re-query this each frame since this changes based on whether the profiler is active
		// If the profiler is inactive, it will return InactiveProfiler.INSTANCE
		this.profiler = Minecraft.getMinecraft().mcProfiler;

		profiler.endStartSection("iris_shadows");

		final AngelicaRenderSectionManager rsm = CeleritasWorldRenderer.getInstance().getRenderSectionManager();
		// The in-flight shadow search reads terrainFrustumHolder's frustum, which createShadowFrustum re-inits below.
		if (Tracy.ENABLED) Tracy.beginZone(Z_SHADOW_GRAPH_JOIN);
		try {
			rsm.finishAllGraphUpdates();
		} finally {
			if (Tracy.ENABLED) Tracy.endZone();
		}

		ACTIVE = true;
		BLOCK_ENTITIES = shouldRenderBlockEntities;
		LIGHT_BLOCK_ENTITIES = shouldRenderLightBlockEntities;
		CURRENT_TARGETS = this.targets;
		// ACTIVE routes clipRenderersByFrustum into the shadow path; a leak would send every main pass there.
		try {

		// NB: We store the previous player buffers in order to be able to allow mods rendering entities in the shadow pass (Flywheel) to use the shadow buffers instead.
        // TODO: Render
//		RenderBuffers playerBuffers = levelRenderer.getRenderBuffers();
//		levelRenderer.setRenderBuffers(buffers);

		visibleTileEntities.clear();
		globalTileEntities.clear();
		// A mob drawn in a GUI leaves its overlay queued
		DeferredEntityOverlay.clear();

		final boolean newShadowLists = shadowSearchPending;
		shadowSearchPending = false;

		final float currentShadowAngle = getShadowAngle();
		if (ShadowGraphGate.shouldMarkDirty(lastGraphShadowAngle, currentShadowAngle, shadowAngleDelta())) {
			rsm.markShadowGraphDirty();
			lastGraphShadowAngle = currentShadowAngle;
		}

		final boolean alwaysRelay = shadowTerrainAlwaysRelays();
		final long frameNanos = System.nanoTime();
		final boolean shadowGraphDirty = rsm.isShadowGraphDirty();

		final boolean relayTerrain = alwaysRelay
			|| !targets.isTerrainSnapshotValid()
			|| newShadowLists
			|| shadowGraphDirty
			|| frameNanos - lastRelayNanos >= SHADOW_RELAY_MAX_AGE_NANOS;
		if (relayTerrain) {
			// New lists draw at the angle they were searched at, unless the gate already wants a newer search.
			relayShadowAngle = newShadowLists && !shadowGraphDirty ? searchedShadowAngle : currentShadowAngle;
		}
		activeShadowAngle = relayShadowAngle;
		SHADOW_TERRAIN_RELAID = relayTerrain;

		// Create our camera
		final MatrixStack modelView = getShadowModelView(relayShadowAngle);
		MODELVIEW.set(modelView.peek().getModel());

		final Matrix4f shadowProjection;
		if (this.fov != null) {
			// If FOV is not null, the pack wants a perspective based projection matrix. (This is to support legacy packs)
			shadowProjection = ShadowMatrices.createPerspectiveMatrix(this.fov);
		} else {
			shadowProjection = ShadowMatrices.createOrthoMatrix(halfPlaneLength, nearPlane < 0 ? -DHCompat.getRenderDistance() : nearPlane, farPlane < 0 ? DHCompat.getRenderDistance() : farPlane);
		}

		PROJECTION.set(shadowProjection);

		profiler.startSection("iris_shadow_terrain_setup");

		if (levelRenderer instanceof CullingDataCache) {
			((CullingDataCache) levelRenderer).saveState();
		}

		profiler.startSection("iris_shadow_initialize_frustum");

		terrainFrustumHolder = createShadowFrustum(renderDistanceMultiplier, terrainFrustumHolder, terrainFrustumCaches);
		FRUSTUM = terrainFrustumHolder.getFrustum();

		// Use the player/entity position for shadow rendering
		final Vector3d entityPos = playerCamera.getEntityPos();
		final double entityX = entityPos.x;
		final double entityY = entityPos.y;
		final double entityZ = entityPos.z;

		// Center the frustum on the player position
		terrainFrustumHolder.getFrustum().setPosition(entityX, entityY, entityZ);

		profiler.endSection();

		// clipRenderersByFrustum -> setupShadowTerrain sets currentViewport to the shadow frustum; restore the last
		// terrain viewport so entity culling never sees the shadow one if the main setupTerrain doesn't run.
		final Viewport savedViewport = CeleritasWorldRenderer.getInstance().getLastViewport();

		// Pair setupGlState / restoreGlState with try-finally so any throw between them
		// (translucent terrain, entity rendering, mipmaps, etc.) still unwinds the
		// projection push and the shadow framebuffer binding. Without this, a single
		// mid-pass throw strands shadow GL state into the next frame's vanilla rendering.
		boolean setupGlStateRan = false;
		try {
		// Execute the vanilla terrain setup / culling routines using our shadow frustum.
		final int shadowSearchesBefore = rsm.getShadowSearchSubmissions();
        mc.renderGlobal.clipRenderersByFrustum(terrainFrustumHolder.getFrustum(), playerCamera.getPartialTicks());
		if (rsm.getShadowSearchSubmissions() != shadowSearchesBefore) {
			shadowSearchPending = true;
			// createShadowFrustum built the search's light vector from the current light
			searchedShadowAngle = currentShadowAngle;
		}

		// Don't forget to increment the frame counter! This variable is arbitrary and only used in terrain setup,
		// and if it's not incremented, the vanilla culling code will get confused and think that it's already seen
		// chunks during traversal, and break rendering in concerning ways.
//		levelRenderer.setFrameId(levelRenderer.getFrameId() + 1);

		setupGlState(PROJECTION);
		setupGlStateRan = true;

		// Get the current tick delta. Normally this is the same as client.getTickDelta(), but when the game is paused,
		// it is set to a fixed value.
		final float tickDelta = CapturedRenderingState.INSTANCE.getTickDelta();

		profiler.endStartSection("iris_shadow_terrain");
		if (relayTerrain) {
			try (GLDebug.Scope s = GLDebug.scope("shadow:terrain")) {
				renderSolidShadowTerrain(mc, rg, playerCamera);
			}
			lastRelayNanos = frameNanos;
			final boolean nextPassRelays = alwaysRelay || shadowSearchPending || rsm.isShadowGraphDirty();
			if (nextPassRelays) {
				targets.discardTerrainSnapshot();
			} else {
				targets.captureTerrainSnapshot();
			}
		} else {
			try (GLDebug.Scope s = GLDebug.scope("shadow:terrain_restore")) {
				targets.restoreTerrainSnapshot();
			}
		}

		profiler.endStartSection("iris_shadow_entities");
		TileEntityRendererDispatcher.instance.cacheActiveRenderInfo(mc.theWorld, mc.getTextureManager(), mc.fontRenderer, mc.renderViewEntity, tickDelta);
		RenderManager.instance.cacheActiveRenderInfo(mc.theWorld, mc.getTextureManager(), mc.fontRenderer, mc.renderViewEntity, mc.pointedEntity, mc.gameSettings, tickDelta);
		final Entity viewer = mc.renderViewEntity;
		TileEntityRendererDispatcher.staticPlayerX = viewer.lastTickPosX + (viewer.posX - viewer.lastTickPosX) * tickDelta;
		TileEntityRendererDispatcher.staticPlayerY = viewer.lastTickPosY + (viewer.posY - viewer.lastTickPosY) * tickDelta;
		TileEntityRendererDispatcher.staticPlayerZ = viewer.lastTickPosZ + (viewer.posZ - viewer.lastTickPosZ) * tickDelta;
		final Frustrum entityShadowFrustum = createEntityShadowFrustum(entityX, entityY, entityZ);
		applyEntityShadowViewport(entityShadowFrustum);
		try (GLDebug.Scope s = GLDebug.scope("shadow:entities")) {
			renderShadowEntitiesAndPlayer(levelRenderer, entityShadowFrustum, modelView, entityX, entityY, entityZ, tickDelta);
		}

		if (shouldRenderBlockEntities || shouldRenderLightBlockEntities) {
			try (GLDebug.Scope s = GLDebug.scope("shadow:block_entities")) {
				renderTileEntities(null, modelView, entityX, entityY, entityZ, tickDelta, entityFrustumConstrained, !shouldRenderBlockEntities);
			}
		}

		// Not gated on shadowBlockEntities, casters can stand in for terrain
		renderShadowCasters(ShadowStage.SOLID, modelView, entityX, entityY, entityZ, tickDelta);

		profiler.endStartSection("iris_shadow_draw_entities");

		// NB: Don't try to draw the translucent parts of entities afterwards. It'll cause problems since some
		// shader packs assume that everything drawn afterwards is actually translucent and should cast a colored
		// shadow...

		copyPreTranslucentDepth();

		profiler.endStartSection("iris_shadow_translucent_terrain");

		// TODO (Iris): Prevent these calls from scheduling translucent sorting...
		// It doesn't matter a ton, since this just means that they won't be sorted in the getNormal rendering pass.
		// Just something to watch out for, however...
		if (shouldRenderTranslucent) {
			try (GLDebug.Scope s = GLDebug.scope("shadow:translucent")) {
				rg.sortAndRender(mc.renderViewEntity, 1, playerCamera.getPartialTicks());
			}
			renderShadowCasters(ShadowStage.TRANSLUCENT, modelView, entityX, entityY, entityZ, tickDelta);
		}

		// Note: Apparently tripwire isn't rendered in the shadow pass.
		// worldRenderer.invokeRenderType(RenderType.getTripwire(), modelView, cameraX, cameraY, cameraZ);

//		if (renderBuffersExt != null) {
//			renderBuffersExt.endLevelRendering();
//		}

		profiler.endStartSection("iris_shadow_generate_mipmaps");

		generateMipmaps();

		profiler.endStartSection("iris_shadow_restore_gl_state");
		} finally {
			if (setupGlStateRan) {
				restoreGlState();
			}
			if (savedViewport != null) {
				CeleritasWorldRenderer.getInstance().setCurrentViewport(savedViewport);
			}
		}

		if (levelRenderer instanceof CullingDataCache) {
			((CullingDataCache) levelRenderer).restoreState();
		}

		profiler.endStartSection("iris_shadowcomp");

		if (compositeRenderer != null) compositeRenderer.renderAll();
		} finally {
			ACTIVE = false;
			CURRENT_TARGETS = null;
		}
		profiler.endSection();
		profiler.endStartSection("culling");
	}

	public void addDebugText(List<String> messages) {
		messages.add("[" + Iris.MODNAME + " - Shadow Pass]");
		messages.add("  Shadow Maps: " + debugStringOverall);
		messages.add("  Shadow Distance Terrain: " + terrainFrustumHolder.getDistanceInfo() + " Entity: " + entityFrustumHolder.getDistanceInfo());
		messages.add("  Shadow Culling Terrain: " + terrainFrustumHolder.getCullingInfo() + " Entity: " + entityFrustumHolder.getCullingInfo());
		messages.add("  Shadow Terrain: " + CeleritasWorldRenderer.getInstance().getChunksDebugString() + (shouldRenderTerrain ? "" : " (no terrain) ") + (shouldRenderTranslucent ? "" : "(no translucent)"));
		messages.add("  Shadow Entities: " + getEntitiesDebugString());
		messages.add("  Shadow Block Entities: " + getTileEntitiesDebugString());

//		if (buffers instanceof DrawCallTrackingRenderBuffers drawCallTracker && (shouldRenderEntities || shouldRenderPlayer)) {
//            messages.add("[" + Iris.MODNAME + "] Shadow Entity Batching: " + BatchingDebugMessageHelper.getDebugMessage(drawCallTracker));
//		}
	}

	private String getEntitiesDebugString() {
		return (shouldRenderEntities || shouldRenderPlayer) ? (renderedShadowEntities + "/" + Minecraft.getMinecraft().theWorld.loadedEntityList.size()) : "disabled by pack";
	}

	private String getTileEntitiesDebugString() {
		return (shouldRenderBlockEntities || shouldRenderLightBlockEntities) ? (renderedShadowTileEntities + "/" + Minecraft.getMinecraft().theWorld.loadedTileEntityList.size()) : "disabled by pack";
	}

	private static class MipmapPass {
		private final int texture;
		private final int targetFilteringMode;

		public MipmapPass(int texture, int targetFilteringMode) {
			this.texture = texture;
			this.targetFilteringMode = targetFilteringMode;
		}

		public int getTexture() {
			return texture;
		}

		public int getTargetFilteringMode() {
			return targetFilteringMode;
		}
	}
}
