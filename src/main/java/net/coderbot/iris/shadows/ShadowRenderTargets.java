package net.coderbot.iris.shadows;

import com.google.common.collect.ImmutableSet;
import com.gtnewhorizons.angelica.glsm.GLSMFramebuffer;
import com.gtnewhorizons.angelica.glsm.GLSMTextures;
import com.gtnewhorizons.angelica.glsm.RenderSystem;
import it.unimi.dsi.fastutil.ints.IntArrayList;
import it.unimi.dsi.fastutil.ints.IntList;
import net.coderbot.iris.gl.framebuffer.GlFramebuffer;
import com.gtnewhorizons.angelica.glsm.texture.DepthBufferFormat;
import net.coderbot.iris.gl.texture.DepthCopyStrategy;
import com.gtnewhorizons.angelica.glsm.texture.InternalTextureFormat;
import com.gtnewhorizons.angelica.glsm.texture.PixelType;
import net.coderbot.iris.rendertarget.DepthTexture;
import net.coderbot.iris.features.FeatureFlags;
import net.coderbot.iris.pipeline.WorldRenderingPipeline;
import net.coderbot.iris.rendertarget.RenderTarget;
import net.coderbot.iris.shaderpack.PackShadowDirectives;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL12;
import org.lwjgl.opengl.GL30;

import java.nio.ByteBuffer;

import java.util.ArrayList;
import java.util.List;

public class ShadowRenderTargets {
	private final RenderTarget[] targets;
	private final PackShadowDirectives shadowDirectives;
	private final DepthTexture mainDepth;
	private final DepthTexture noTranslucents;
	private final GlFramebuffer depthSourceFb;
	private final GlFramebuffer noTranslucentsDestFb;
	private final DepthCopyStrategy copyStrategy = DepthCopyStrategy.fastest(false);
	private final boolean[] flipped;

	private final List<GlFramebuffer> ownedFramebuffers;
	private final int resolution;

	private boolean fullClearRequired;
	private boolean translucentDepthDirty;
	private DepthTexture terrainDepthCache;
	private GlFramebuffer terrainDepthCacheFb;
	private int[] terrainColorCache;
	private GlFramebuffer[] terrainColorSrcFb;
	private GlFramebuffer[] terrainColorCacheFb;
	private boolean terrainSnapshotValid;
	private final boolean[] hardwareFiltered;
	private final boolean[] linearFiltered;
	private final boolean[] mipped;
	private final InternalTextureFormat[] formats;
	private final IntList buffersToBeCleared;

	public ShadowRenderTargets(WorldRenderingPipeline pipeline, int resolution, PackShadowDirectives shadowDirectives) {
		this.shadowDirectives = shadowDirectives;
		this.resolution = resolution;

		final int size = pipeline.hasFeature(FeatureFlags.HIGHER_SHADOWCOLOR) ? PackShadowDirectives.MAX_SHADOW_COLOR_BUFFERS_IRIS : PackShadowDirectives.MAX_SHADOW_COLOR_BUFFERS_OF;
		targets = new RenderTarget[size];
		formats = new InternalTextureFormat[size];
		flipped = new boolean[size];
		hardwareFiltered = new boolean[shadowDirectives.getDepthSamplingSettings().size()];
		linearFiltered = new boolean[shadowDirectives.getDepthSamplingSettings().size()];
		mipped = new boolean[shadowDirectives.getDepthSamplingSettings().size()];
		buffersToBeCleared = new IntArrayList();

		this.mainDepth = new DepthTexture(resolution, resolution, DepthBufferFormat.DEPTH);
		this.noTranslucents = new DepthTexture(resolution, resolution, DepthBufferFormat.DEPTH);

		this.ownedFramebuffers = new ArrayList<>();

		// Populate hardware/linear filtering settings from depth sampling settings
		for (int i = 0; i < shadowDirectives.getDepthSamplingSettings().size(); i++) {
			this.hardwareFiltered[i] = shadowDirectives.getDepthSamplingSettings().get(i).getHardwareFiltering();
			this.linearFiltered[i] = !shadowDirectives.getDepthSamplingSettings().get(i).getNearest();
			this.mipped[i] = shadowDirectives.getDepthSamplingSettings().get(i).getMipmap();
		}

		// NB: Make sure all buffers are cleared so that they don't contain undefined
		// data. Otherwise very weird things can happen.
		fullClearRequired = true;

		// Create target 0 eagerly - it's needed for framebuffer creation and almost always used
		createIfEmpty(0);

		this.depthSourceFb = createFramebufferWritingToMain(new int[] {0});

		this.noTranslucentsDestFb = createFramebufferWritingToMain(new int[] {0});
		this.noTranslucentsDestFb.addDepthAttachment(this.noTranslucents.getTextureId());

		this.translucentDepthDirty = true;
	}

	private void create(int index) {
		if (index >= targets.length) {
			throw new IllegalStateException("Tried to create shadow color buffer " + index + " but only " + targets.length + " are supported.");
		}

		PackShadowDirectives.SamplingSettings settings = shadowDirectives.getColorSamplingSettings().get(index);
		targets[index] = RenderTarget.builder()
			.setDimensions(resolution, resolution)
			.setInternalFormat(settings.getFormat())
			.setPixelFormat(settings.getFormat().getPixelFormat()).build();
		formats[index] = settings.getFormat();

		if (settings.getClear()) {
			buffersToBeCleared.add(index);
		}

		fullClearRequired = true;
		terrainSnapshotValid = false;
	}

	public void createIfEmpty(int index) {
		if (targets[index] == null) {
			create(index);
		}
	}

	public RenderTarget getOrCreate(int index) {
		createIfEmpty(index);
		return targets[index];
	}

	// TODO: Actually flip. This is required for shadow composites!
	public void flip(int target) {
		flipped[target] = !flipped[target];
	}

	public boolean isFlipped(int target) {
		return flipped[target];
	}

	public void destroy() {
		for (GlFramebuffer owned : ownedFramebuffers) {
			owned.destroy();
		}

		for (RenderTarget target : targets) {
			if (target != null) {
				target.destroy();
			}
		}

		mainDepth.destroy();
		noTranslucents.destroy();
		if (terrainDepthCache != null) {
			terrainDepthCache.destroy();
			terrainDepthCache = null;
		}
		if (terrainColorCache != null) {
			for (int tex : terrainColorCache) {
				if (tex != 0) GLSMTextures.glDeleteTextures(tex);
			}
			terrainColorCache = null;
		}
		terrainSnapshotValid = false;
	}

	public int getRenderTargetCount() {
		return targets.length;
	}

	public RenderTarget get(int index) {
		return targets[index];
	}

	public int getResolution() {
		return resolution;
	}

	public DepthTexture getDepthTexture() {
		return mainDepth;
	}

	public DepthTexture getDepthTextureNoTranslucents() {
		return noTranslucents;
	}

	public GlFramebuffer getDepthSourceFb() {
		return depthSourceFb;
	}

	public void copyPreTranslucentDepth() {
		if (translucentDepthDirty) {
			translucentDepthDirty = false;
			RenderSystem.blitFramebuffer(depthSourceFb.getId(), noTranslucentsDestFb.getId(), 0, 0, resolution, resolution,
				0, 0, resolution, resolution, GL11.GL_DEPTH_BUFFER_BIT, GL11.GL_NEAREST);
		} else {
			copyStrategy.copy(depthSourceFb, mainDepth.getTextureId(), noTranslucentsDestFb, noTranslucents.getTextureId(),
				resolution, resolution);
		}
	}

	public boolean isTerrainSnapshotValid() {
		return terrainSnapshotValid;
	}

	public void captureTerrainSnapshot() {
		ensureTerrainCaches();
		RenderSystem.blitFramebuffer(depthSourceFb.getId(), terrainDepthCacheFb.getId(), 0, 0, resolution, resolution, 0, 0, resolution, resolution, GL11.GL_DEPTH_BUFFER_BIT, GL11.GL_NEAREST);
		for (int i = 0; i < targets.length; i++) {
			if (targets[i] == null) continue;
			RenderSystem.blitFramebuffer(terrainColorSrcFb[i].getId(), terrainColorCacheFb[i].getId(), 0, 0, resolution, resolution, 0, 0, resolution, resolution, GL11.GL_COLOR_BUFFER_BIT, GL11.GL_NEAREST);
		}
		terrainSnapshotValid = true;
	}

	public void restoreTerrainSnapshot() {
		RenderSystem.blitFramebuffer(terrainDepthCacheFb.getId(), depthSourceFb.getId(), 0, 0, resolution, resolution, 0, 0, resolution, resolution, GL11.GL_DEPTH_BUFFER_BIT, GL11.GL_NEAREST);
		for (int i = 0; i < targets.length; i++) {
			if (targets[i] == null || terrainColorCacheFb == null || terrainColorCacheFb[i] == null) continue;
			RenderSystem.blitFramebuffer(terrainColorCacheFb[i].getId(), terrainColorSrcFb[i].getId(), 0, 0, resolution, resolution, 0, 0, resolution, resolution, GL11.GL_COLOR_BUFFER_BIT, GL11.GL_NEAREST);
		}
	}

	private void ensureTerrainCaches() {
		if (terrainDepthCache == null) {
			terrainDepthCache = new DepthTexture(resolution, resolution, DepthBufferFormat.DEPTH);
			terrainDepthCacheFb = new GlFramebuffer();
			ownedFramebuffers.add(terrainDepthCacheFb);
			terrainDepthCacheFb.addDepthAttachment(terrainDepthCache.getTextureId());
		}
		if (terrainColorCache == null) {
			terrainColorCache = new int[targets.length];
			terrainColorSrcFb = new GlFramebuffer[targets.length];
			terrainColorCacheFb = new GlFramebuffer[targets.length];
		}
		for (int i = 0; i < targets.length; i++) {
			if (targets[i] == null || terrainColorCache[i] != 0) continue;
			terrainColorCache[i] = createCacheTexture(formats[i]);
			terrainColorSrcFb[i] = new GlFramebuffer();
			ownedFramebuffers.add(terrainColorSrcFb[i]);
			terrainColorSrcFb[i].addColorAttachment(0, targets[i].getMainTexture());
			terrainColorCacheFb[i] = new GlFramebuffer();
			ownedFramebuffers.add(terrainColorCacheFb[i]);
			terrainColorCacheFb[i].addColorAttachment(0, terrainColorCache[i]);
		}
	}

	private int createCacheTexture(InternalTextureFormat format) {
		final int tex = GLSMTextures.glGenTextures();
		RenderSystem.texImage2D(tex, GL11.GL_TEXTURE_2D, 0, format.getGlFormat(), resolution, resolution, 0, format.getPixelFormat().getGlFormat(), PixelType.UNSIGNED_BYTE.getGlFormat(), (ByteBuffer) null);
		RenderSystem.texParameteri(tex, GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MIN_FILTER, GL11.GL_NEAREST);
		RenderSystem.texParameteri(tex, GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MAG_FILTER, GL11.GL_NEAREST);
		RenderSystem.texParameteri(tex, GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_S, GL12.GL_CLAMP_TO_EDGE);
		RenderSystem.texParameteri(tex, GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_T, GL12.GL_CLAMP_TO_EDGE);
		return tex;
	}

	public boolean isFullClearRequired() {
		return fullClearRequired;
	}

	public void onFullClear() {
		fullClearRequired = false;
	}

	public GlFramebuffer createFramebufferWritingToMain(int[] drawBuffers) {
		return createFullFramebuffer(false, drawBuffers);
	}

	public GlFramebuffer createFramebufferWritingToAlt(int[] drawBuffers) {
		return createFullFramebuffer(true, drawBuffers);
	}

	private ImmutableSet<Integer> invert(ImmutableSet<Integer> base, int[] relevant) {
		ImmutableSet.Builder<Integer> inverted = ImmutableSet.builder();

		for (int i : relevant) {
			if (!base.contains(i)) {
				inverted.add(i);
			}
		}

		return inverted.build();
	}

	private GlFramebuffer createEmptyFramebuffer() {
		GlFramebuffer framebuffer = new GlFramebuffer();
		ownedFramebuffers.add(framebuffer);

		framebuffer.addDepthAttachment(mainDepth.getTextureId());

		// NB: Before OpenGL 3.0, all framebuffers are required to have a color
		// attachment no matter what.
		framebuffer.addColorAttachment(0, getOrCreate(0).getMainTexture());
		framebuffer.noDrawBuffers();

		return framebuffer;
	}

	public GlFramebuffer createDHFramebuffer(ImmutableSet<Integer> stageWritesToAlt, int[] drawBuffers) {
		if (drawBuffers.length == 0) {
			return createEmptyFramebuffer();
		}

		ImmutableSet<Integer> stageWritesToMain = invert(stageWritesToAlt, drawBuffers);

		GlFramebuffer framebuffer = createColorFramebuffer(stageWritesToMain, drawBuffers);

		framebuffer.addDepthAttachment(mainDepth.getTextureId());

		return framebuffer;
	}

	public GlFramebuffer createShadowFramebuffer(ImmutableSet<Integer> stageWritesToAlt, int[] drawBuffers) {
		if (drawBuffers.length == 0) {
			return createEmptyFramebuffer();
		}

		ImmutableSet<Integer> stageWritesToMain = invert(stageWritesToAlt, drawBuffers);
        GlFramebuffer framebuffer =  createColorFramebuffer(stageWritesToMain, drawBuffers);
        framebuffer.addDepthAttachment(mainDepth.getTextureId());

		return framebuffer;
	}

	private GlFramebuffer createFullFramebuffer(boolean clearsAlt, int[] drawBuffers) {
		if (drawBuffers.length == 0) {
			return createEmptyFramebuffer();
		}

		ImmutableSet<Integer> stageWritesToMain = ImmutableSet.of();

		if (!clearsAlt) {
			stageWritesToMain = invert(ImmutableSet.of(), drawBuffers);
		}

		return createColorFramebufferWithDepth(stageWritesToMain, drawBuffers);
	}

	public GlFramebuffer createColorFramebufferWithDepth(ImmutableSet<Integer> stageWritesToMain, int[] drawBuffers) {
		GlFramebuffer framebuffer = createColorFramebuffer(stageWritesToMain, drawBuffers);

		framebuffer.addDepthAttachment(mainDepth.getTextureId());

		return framebuffer;
	}

	public GlFramebuffer createColorFramebuffer(ImmutableSet<Integer> stageWritesToMain, int[] drawBuffers) {
		if (drawBuffers.length == 0) {
			throw new IllegalArgumentException("Framebuffer must have at least one color buffer");
		}

		GlFramebuffer framebuffer = new GlFramebuffer();
		ownedFramebuffers.add(framebuffer);

		int[] actualDrawBuffers = new int[drawBuffers.length];

		for (int i = 0; i < drawBuffers.length; i++) {
			actualDrawBuffers[i] = i;

			if (drawBuffers[i] >= getRenderTargetCount()) {
				// TODO: This causes resource leaks, also we should really verify this in the shaderpack parser...
				throw new IllegalStateException("Render target with index " + drawBuffers[i] + " is not supported, only "
					+ getRenderTargetCount() + " render targets are supported.");
			}

			RenderTarget target = this.getOrCreate(drawBuffers[i]);

			int textureId = stageWritesToMain.contains(drawBuffers[i]) ? target.getMainTexture() : target.getAltTexture();

			framebuffer.addColorAttachment(i, textureId);
		}

		framebuffer.drawBuffers(actualDrawBuffers);
		framebuffer.readBuffer(0);

		if (GLSMFramebuffer.framebufferCompletenessIsMeaningful()) {
			final int status = framebuffer.getStatus();
			if (status != GL30.GL_FRAMEBUFFER_COMPLETE) {
				throw new IllegalStateException(String.format("Unexpected error while creating shadow framebuffer: glCheckFramebufferStatus=0x%X, resolution=%d, drawBuffers=%d", status, resolution, drawBuffers.length));
			}
		}

		return framebuffer;
	}

	public int getColorTextureId(int i) {
		RenderTarget target = get(i);
		if (target == null) {
			return 0;
		}
		return isFlipped(i) ? target.getAltTexture() : target.getMainTexture();
	}

	public boolean isHardwareFiltered(int i) {
		return hardwareFiltered[i];
	}

	public boolean isMipped(int i) {
		return mipped[i];
	}

	public boolean isLinearFiltered(int i) {
		return linearFiltered[i];
	}

	public int getNumColorTextures() {
		return targets.length;
	}

	public InternalTextureFormat getColorTextureFormat(int index) {
		return formats[index];
	}

	public ImmutableSet<Integer> snapshot() {
		ImmutableSet.Builder<Integer> builder = ImmutableSet.builder();
		for (int i = 0; i < flipped.length; i++) {
			if (flipped[i]) {
				builder.add(i);
			}
		}

		return builder.build();
	}

	public IntList getBuffersToBeCleared() {
		return buffersToBeCleared;
	}
}
