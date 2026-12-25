package net.coderbot.iris.samplers;

import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableSet;
import com.gtnewhorizons.angelica.glsm.RenderSystem;
import com.gtnewhorizons.angelica.rendering.TextureSamplers;
import it.unimi.dsi.fastutil.objects.Object2ObjectMap;
import net.coderbot.iris.block_rendering.BlockRenderingSettings;
import net.coderbot.iris.compat.dh.DHCompat;
import net.coderbot.iris.gbuffer_overrides.matching.InputAvailability;
import net.coderbot.iris.gl.image.GlImage;
import net.coderbot.iris.gl.program.ProgramSamplers;
import net.coderbot.iris.gl.sampler.GlSampler;
import net.coderbot.iris.gl.sampler.SamplerHolder;
import net.coderbot.iris.gl.state.StateUpdateNotifiers;
import net.coderbot.iris.gl.texture.TextureAccess;
import com.gtnewhorizons.angelica.glsm.texture.TextureType;
import net.coderbot.iris.pipeline.DeferredWorldRenderingPipeline;
import net.coderbot.iris.pipeline.WorldRenderingPipeline;
import net.coderbot.iris.rendertarget.RenderTarget;
import net.coderbot.iris.rendertarget.RenderTargets;
import net.coderbot.iris.shaderpack.PackRenderTargetDirectives;
import net.coderbot.iris.shaderpack.PackShadowDirectives;
import net.coderbot.iris.shadows.ShadowRenderTargets;
import net.coderbot.iris.texture.format.TextureFormat;
import net.coderbot.iris.texture.pbr.PBRType;
import net.minecraft.client.renderer.texture.AbstractTexture;
import org.embeddedt.embeddium.impl.render.chunk.DefaultChunkRenderer;
import org.embeddedt.embeddium.impl.render.chunk.vertex.format.VertexFetchGenerator;

import java.util.Set;
import java.util.function.IntSupplier;
import java.util.function.Supplier;

public class IrisSamplers {
	public static final int ALBEDO_TEXTURE_UNIT = 0;
	public static final int LIGHTMAP_TEXTURE_UNIT = 1;

	public static final ImmutableSet<Integer> WORLD_RESERVED_TEXTURE_UNITS = ImmutableSet.of(0, 1);

	private static final ImmutableSet<Integer> PULLED_TERRAIN_RESERVED_TEXTURE_UNITS = ImmutableSet.of(0, 1, DefaultChunkRenderer.VERTEX_DATA_TEXTURE_UNIT);

	// TODO: In composite programs, there shouldn't be any reserved textures.
	// We need a way to restore these texture bindings.
	public static final ImmutableSet<Integer> COMPOSITE_RESERVED_TEXTURE_UNITS = ImmutableSet.of(1);

	public static final int USAGE_DEPTHTEX1 = 1;
	public static final int USAGE_DEPTHTEX2 = 2;
	public static final int USAGE_SHADOWTEX1 = 4;

	private static GlSampler SHADOW_SAMPLER_NEAREST;
	private static GlSampler SHADOW_SAMPLER_LINEAR;
	private static GlSampler MIPPED_NEAREST_NEAREST;
	private static GlSampler MIPPED_NEAREST_HW;
	private static GlSampler MIPPED_LINEAR_HW;

	private IrisSamplers() {
		// no construction allowed
	}

	public static ProgramSamplers.Builder terrainSamplerBuilder(int programId) {
		final boolean pulled = RenderSystem.getUniformLocation(programId, VertexFetchGenerator.VERTEX_DATA_SAMPLER) != -1;
		final ProgramSamplers.Builder builder = ProgramSamplers.builder(programId, pulled ? PULLED_TERRAIN_RESERVED_TEXTURE_UNITS : WORLD_RESERVED_TEXTURE_UNITS);
		if (pulled) builder.addExternalSampler(DefaultChunkRenderer.VERTEX_DATA_TEXTURE_UNIT, VertexFetchGenerator.VERTEX_DATA_SAMPLER);
		return builder;
	}

	public static void initRenderer() {
		if (!RenderSystem.supportsSamplerObjects()) {
			// Leave as null - callers handle null gracefully
			return;
		}
		SHADOW_SAMPLER_NEAREST = new GlSampler(false, false, false, true, true, true);
		SHADOW_SAMPLER_LINEAR = new GlSampler(true, true, false, true, true, true);
		MIPPED_NEAREST_NEAREST = new GlSampler(false, false, true, false, false, true);
		MIPPED_NEAREST_HW = new GlSampler(false, true, true, true, true, true);
		MIPPED_LINEAR_HW = new GlSampler(true, true, true, true, true, true);
	}

	public static GlSampler hardwareShadowSampler(boolean linear, boolean mipped) {
		if (mipped) return linear ? MIPPED_LINEAR_HW : MIPPED_NEAREST_HW;
		return linear ? SHADOW_SAMPLER_LINEAR : SHADOW_SAMPLER_NEAREST;
	}

	public static GlSampler getTerrainSampler(int anisotropy) {
		if (BlockRenderingSettings.INSTANCE.breaksAnisotropy()) {
			anisotropy = 1;
		}
		return TextureSamplers.getTerrainSampler(false, anisotropy);
	}

	public static GlSampler getPbrSampler(TextureFormat format, PBRType type, int anisotropy) {
		if (format != null && !format.canInterpolateValues(type)) {
			return MIPPED_NEAREST_NEAREST;
		}
		return getTerrainSampler(anisotropy);
	}

	public static void addRenderTargetSamplers(SamplerHolder samplers, Supplier<ImmutableSet<Integer>> flipped,
											   RenderTargets renderTargets, boolean isFullscreenPass,
											   WorldRenderingPipeline pipeline) {
		// colortex0,1,2,3 are only able to be sampled from fullscreen passes.
		// Iris could lift this restriction, though I'm not sure if it could cause issues.
		final int startIndex = isFullscreenPass ? 0 : 4;

		for (int i = startIndex; i < renderTargets.getRenderTargetCount(); i++) {
			final int index = i;

			final IntSupplier texture = () -> {
				final ImmutableSet<Integer> flippedBuffers = flipped.get();
				final RenderTarget target = renderTargets.get(index);

				if (flippedBuffers.contains(index)) {
					return target.getAltTexture();
				} else {
					return target.getMainTexture();
				}
			};

			final String name = "colortex" + i;

			// TODO: How do custom textures interact with aliases?

			final boolean used;
			if (i < PackRenderTargetDirectives.LEGACY_RENDER_TARGETS.size()) {
				final String legacyName = PackRenderTargetDirectives.LEGACY_RENDER_TARGETS.get(i);

				// colortex0 is the default sampler in fullscreen passes
				if (i == 0 && isFullscreenPass) {
					used = samplers.addDefaultSampler(texture, name, legacyName);
				} else {
					used = samplers.addDynamicSampler(texture, name, legacyName);
				}
			} else {
				used = samplers.addDynamicSampler(texture, name);
			}

			if (used) {
				renderTargets.createIfUnsure(index);
			}
		}

		if (pipeline != null && DHCompat.isPresent()) {
			samplers.addDynamicSampler(TextureType.TEXTURE_2D, () -> pipeline.getDHCompat().getDepthTex(), "dhDepthTex", "dhDepthTex0");
			samplers.addDynamicSampler(TextureType.TEXTURE_2D, () -> pipeline.getDHCompat().getDepthTexNoTranslucent(), "dhDepthTex1");
		}
	}

	public static void addNoiseSampler(SamplerHolder samplers, TextureAccess sampler) {
		samplers.addDynamicSampler(sampler.getTextureId(), "noisetex");
	}

	public static boolean hasShadowSamplers(SamplerHolder samplers) {
		// TODO: Keep this up to date with the actual definitions.
		// TODO: Don't query image presence using the sampler interface even though the current underlying implementation
		//       is the same.
		final ImmutableList.Builder<String> shadowSamplers = ImmutableList.<String>builder()
			.add("shadowtex0", "shadowtex0HW", "shadowtex0DH", "shadowtex1", "shadowtex1HW", "shadowtex1DH", "shadow", "watershadow", "shadowcolor");

		for (int i = 0; i < PackShadowDirectives.MAX_SHADOW_COLOR_BUFFERS_IRIS; i++) {
			shadowSamplers.add("shadowcolor" + i);
			shadowSamplers.add("shadowcolorimg" + i);
		}

		for (String samplerName : shadowSamplers.build()) {
			if (samplers.hasSampler(samplerName)) {
				return true;
			}
		}

		return false;
	}

	public static int addShadowSamplers(SamplerHolder samplers, ShadowRenderTargets shadowRenderTargets, ImmutableSet<Integer> flipped, boolean separateHardwareSamplers) {
		int usage = 0;

		// TODO: figure this out from parsing the shader source code to be 100% compatible with the legacy
		// shader packs that rely on this behavior.
		final boolean waterShadowEnabled = samplers.hasSampler("watershadow");

		// Get the appropriate sampler for hardware filtering
		// If separateHardwareSamplers is true, we don't apply HW filtering to the main samplers
		final GlSampler sampler0 = separateHardwareSamplers ? null : (shadowRenderTargets.isHardwareFiltered(0) ? hardwareShadowSampler(shadowRenderTargets.isLinearFiltered(0), shadowRenderTargets.isMipped(0)) : null);
		final GlSampler sampler1 = separateHardwareSamplers ? null : (shadowRenderTargets.isHardwareFiltered(1) ? hardwareShadowSampler(shadowRenderTargets.isLinearFiltered(1), shadowRenderTargets.isMipped(1)) : null);

		if (waterShadowEnabled) {
			samplers.addDynamicSampler(TextureType.TEXTURE_2D, shadowRenderTargets.getDepthTexture()::getTextureId, () -> sampler0, "shadowtex0", "watershadow");
			if (samplers.addDynamicSampler(TextureType.TEXTURE_2D, shadowRenderTargets.getDepthTextureNoTranslucents()::getTextureId, () -> sampler1, "shadowtex1", "shadow")) {
				usage |= USAGE_SHADOWTEX1;
			}
		} else {
			samplers.addDynamicSampler(TextureType.TEXTURE_2D, shadowRenderTargets.getDepthTexture()::getTextureId, () -> sampler0, "shadowtex0", "shadow");
			if (samplers.addDynamicSampler(TextureType.TEXTURE_2D, shadowRenderTargets.getDepthTextureNoTranslucents()::getTextureId, () -> sampler1, "shadowtex1")) {
				usage |= USAGE_SHADOWTEX1;
			}
		}

		// Shadow color textures with flip support
		if (flipped == null) {
			// No flip tracking - use getColorTextureId which handles internal flip state
			if (samplers.addDynamicSampler(() -> shadowRenderTargets.getColorTextureId(0), "shadowcolor")) {
				shadowRenderTargets.createIfEmpty(0);
			}
			for (int i = 0; i < shadowRenderTargets.getRenderTargetCount(); i++) {
				final int finalI = i;
				if (samplers.addDynamicSampler(() -> shadowRenderTargets.getColorTextureId(finalI), "shadowcolor" + i)) {
					shadowRenderTargets.createIfEmpty(finalI);
				}
			}
		} else {
			// With flip tracking - check provided flipped set
			if (samplers.addDynamicSampler(() -> flipped.contains(0) ? shadowRenderTargets.get(0).getAltTexture() : shadowRenderTargets.get(0).getMainTexture(), "shadowcolor")) {
				shadowRenderTargets.createIfEmpty(0);
			}
			for (int i = 0; i < shadowRenderTargets.getRenderTargetCount(); i++) {
				final int finalI = i;
				if (samplers.addDynamicSampler(() -> flipped.contains(finalI) ? shadowRenderTargets.get(finalI).getAltTexture() : shadowRenderTargets.get(finalI).getMainTexture(), "shadowcolor" + finalI)) {
					shadowRenderTargets.createIfEmpty(finalI);
				}
			}
		}

		// Hardware-filtered shadow samplers for separate HW sampler access
		if (shadowRenderTargets.isHardwareFiltered(0) && separateHardwareSamplers) {
			final GlSampler hwSampler0 = hardwareShadowSampler(shadowRenderTargets.isLinearFiltered(0), shadowRenderTargets.isMipped(0));
			samplers.addDynamicSampler(TextureType.TEXTURE_2D, shadowRenderTargets.getDepthTexture()::getTextureId, () -> hwSampler0, "shadowtex0HW");
		}

		if (shadowRenderTargets.isHardwareFiltered(1) && separateHardwareSamplers) {
			final GlSampler hwSampler1 = hardwareShadowSampler(shadowRenderTargets.isLinearFiltered(1), shadowRenderTargets.isMipped(1));
			if (samplers.addDynamicSampler(TextureType.TEXTURE_2D, shadowRenderTargets.getDepthTextureNoTranslucents()::getTextureId, () -> hwSampler1, "shadowtex1HW")) {
				usage |= USAGE_SHADOWTEX1;
			}
		}

		return usage;
	}

	public static boolean hasPBRSamplers(SamplerHolder samplers) {
		return samplers.hasSampler("normals") || samplers.hasSampler("specular");
	}

	public static void addLevelSamplers(SamplerHolder samplers, WorldRenderingPipeline pipeline, AbstractTexture whitePixel, InputAvailability availability) {
		if (availability.texture) {
			samplers.addExternalSampler(ALBEDO_TEXTURE_UNIT, "tex", "texture", "gtexture");
		} else {
			// TODO: Rebind unbound sampler IDs instead of hardcoding a list...
			samplers.addDynamicSampler(whitePixel::getGlTextureId, "tex", "texture", "gtexture", "gcolor", "colortex0");
		}

		if (availability.lightmap) {
			samplers.addExternalSampler(LIGHTMAP_TEXTURE_UNIT, "lightmap");
		} else {
			samplers.addDynamicSampler(whitePixel::getGlTextureId, "lightmap");
		}

		if (pipeline instanceof DeferredWorldRenderingPipeline deferred) {
			samplers.addDynamicSampler(TextureType.TEXTURE_2D, pipeline::getCurrentNormalTexture,
				StateUpdateNotifiers.normalTextureChangeNotifier, deferred::getNormalSampler, "normals");
			samplers.addDynamicSampler(TextureType.TEXTURE_2D, pipeline::getCurrentSpecularTexture,
				StateUpdateNotifiers.specularTextureChangeNotifier, deferred::getSpecularSampler, "specular");
		}
	}

	public static int addWorldDepthSamplers(SamplerHolder samplers, RenderTargets renderTargets) {
		samplers.addDynamicSampler(renderTargets::getDepthTexture, "depthtex0");
		return addDepthCopySamplers(samplers, renderTargets);
	}

	private static int addDepthCopySamplers(SamplerHolder samplers, RenderTargets renderTargets) {
		int usage = 0;
		if (samplers.addDynamicSampler(renderTargets.getDepthTextureNoTranslucents()::getTextureId, "depthtex1")) {
			usage |= USAGE_DEPTHTEX1;
		}
		if (samplers.addDynamicSampler(renderTargets.getDepthTextureNoHand()::getTextureId, "depthtex2")) {
			usage |= USAGE_DEPTHTEX2;
		}
		return usage;
	}

	public static int addCompositeSamplers(SamplerHolder samplers, RenderTargets renderTargets) {
		samplers.addDynamicSampler(renderTargets::getDepthTexture, "gdepthtex", "depthtex0");
		return addDepthCopySamplers(samplers, renderTargets);
	}

	public static void addCustomTextures(SamplerHolder samplers, Object2ObjectMap<String, TextureAccess> irisCustomTextures) {
		irisCustomTextures.forEach((name, texture) -> {
			samplers.addDynamicSampler(texture.getType(), texture.getTextureId(), name);
		});
	}

	public static void addCustomImages(SamplerHolder images, Set<GlImage> customImages) {
		customImages.forEach(image -> {
			if (image.getSamplerName() != null) {
				images.addDynamicSampler(image.getTarget(), image::getId, image.getSamplerName());
			}
		});
	}
}
