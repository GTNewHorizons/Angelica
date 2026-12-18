package net.coderbot.iris.layer;

import lombok.Getter;
import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import net.coderbot.iris.Iris;
import net.coderbot.iris.gbuffer_overrides.matching.SpecialCondition;
import com.gtnewhorizons.angelica.glsm.DisplayListManager;
import com.gtnewhorizons.angelica.glsm.GLSMCurrentAttribs;
import com.gtnewhorizons.angelica.glsm.GLSMDepthStencilAlpha;
import com.gtnewhorizons.angelica.glsm.GLSMTextures;
import com.gtnewhorizons.angelica.glsm.ffp.FfpExtendedAttribs;
import com.gtnewhorizons.angelica.iris.IrisDisplayListState;
import net.coderbot.iris.gl.shader.ProgramCreator;
import net.coderbot.iris.gl.state.StateUpdateNotifiers;
import net.coderbot.iris.pipeline.WorldRenderingPhase;
import net.coderbot.iris.pipeline.WorldRenderingPipeline;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL13;

import java.util.Arrays;

public class GbufferPrograms {
	private static boolean entities;
	private static boolean blockEntities;
	private static boolean particles;
	private static boolean outline;
	private static boolean entityLoop;
	private static Runnable phaseChangeListener;

	static {
		StateUpdateNotifiers.phaseChangeNotifier = listener -> phaseChangeListener = listener;
	}

	private static void checkReentrancy() {
		if (entities || blockEntities || outline) {
			throw new IllegalStateException("GbufferPrograms in weird state, tried to call begin function when entities = "
				+ entities + ", blockEntities = " + blockEntities + ", outline = " + outline);
		}
	}

	public static void beginEntities() {
		checkReentrancy();
		setPhase(WorldRenderingPhase.ENTITIES);
		setBlockEntityDefaults();
		entities = true;
	}

	public static void beginEntityLoop() {
		entityLoop = true;
		setPhase(WorldRenderingPhase.ENTITIES);
		setBlockEntityDefaults();
	}

	public static void endEntityLoop() {
		entityLoop = false;
		setPhase(WorldRenderingPhase.NONE);
	}

	public static boolean isEntityLoopActive() {
		return entityLoop;
	}

	public static void onEntityRenderBoundary() {
		final WorldRenderingPipeline pipeline = Iris.getPipelineManager().getPipelineNullable();

		if (pipeline != null) {
			pipeline.onEntityRenderBoundary();
		}
	}

	public static void endEntities() {
		if (!entities) {
			throw new IllegalStateException("GbufferPrograms in weird state, tried to call endEntities when entities = false");
		}

		entities = false;
		endPhase();
	}

	private static void endPhase() {
		if (particles) {
			setPhase(WorldRenderingPhase.PARTICLES);
		} else if (entityLoop) {
			setPhase(WorldRenderingPhase.ENTITIES);
		} else {
			setPhase(WorldRenderingPhase.NONE);
		}
	}

	public static void beginOutline() {
		checkReentrancy();
		setPhase(WorldRenderingPhase.OUTLINE);
		outline = true;
	}

	public static void endOutline() {
		if (!outline) {
			throw new IllegalStateException("GbufferPrograms in weird state, tried to call endOutline when outline = false");
		}

		outline = false;
		endPhase();
	}

	public static int beginParticles() {
		if (particleDepth == particlePhaseSaves.length) {
			particlePhaseSaves = Arrays.copyOf(particlePhaseSaves, particleDepth * 2);
			particleTranslucencySaves = Arrays.copyOf(particleTranslucencySaves, particleDepth * 2);
			particlePushedOverride = Arrays.copyOf(particlePushedOverride, particleDepth * 2);
		}

		particleTranslucencySaves[particleDepth] = beginTranslucencyDeclaration(Boolean.FALSE);

		// setPhase is hidden under an override phase, so push particles over it instead
		particlePushedOverride[particleDepth] = overridePhase != null;
		if (overridePhase != null) {
			applyPushOverridePhase(WorldRenderingPhase.PARTICLES);
		} else {
			particlePhaseSaves[particleDepth] = getCurrentPhase();
			setPhase(WorldRenderingPhase.PARTICLES);
		}
		particles = true;

		return particleDepth++;
	}

	public static void endParticles(int depth) {
		particleDepth = depth;

		endTranslucencyDeclaration(particleTranslucencySaves[depth]);
		particleTranslucencySaves[depth] = null;

		if (particlePushedOverride[depth]) {
			applyPopOverridePhase();
		} else {
			setPhase(particlePhaseSaves[depth]);
			particlePhaseSaves[depth] = null;
		}

		particles = particleDepth > 0;
	}

	/** Open {@link #beginParticles} scopes */
	public static int getParticleDepth() {
		return particleDepth;
	}

	private static WorldRenderingPhase[] particlePhaseSaves = new WorldRenderingPhase[4];
	private static Boolean[] particleTranslucencySaves = new Boolean[4];
	private static boolean[] particlePushedOverride = new boolean[4];
	private static int particleDepth;

	public static void beginBlockEntities() {
		checkReentrancy();
		setPhase(WorldRenderingPhase.BLOCK_ENTITIES);
		setBlockEntityDefaults();
		blockEntities = true;
	}

	public static void endBlockEntities() {
		if (!blockEntities) {
			throw new IllegalStateException("GbufferPrograms in weird state, tried to call endBlockEntities when blockEntities = false");
		}

		blockEntities = false;
		endPhase();
	}

	public static void setCutoutDefaults() {
		GLSMDepthStencilAlpha.enableAlphaTest();
		GLSMDepthStencilAlpha.glAlphaFunc(GL11.GL_GREATER, 0.1F);

		if (DisplayListManager.getRecordMode() == DisplayListManager.RecordMode.NONE) {
			GLSMTextures.getTextures().getTextureUnitStates(1).enable();
			return;
		}
		final int previousUnit = GLSMTextures.getActiveTextureUnitForServerState();
		GLSMTextures.glActiveTexture(GL13.GL_TEXTURE1);
		GLSMTextures.enableTexture();
		GLSMTextures.glActiveTexture(GL13.GL_TEXTURE0 + previousUnit);
	}

	public static void setBlockEntityDefaults() {
		GLSMCurrentAttribs.glVertexAttrib2s(ProgramCreator.MC_ENTITY, (short)-1, (short)-1);
		FfpExtendedAttribs.setNeutralCurrentValues();
		GLSMCurrentAttribs.glVertexAttrib4f(ProgramCreator.AT_MIDBLOCK, 0.0f, 0.0f, 0.0f, 0.0f);
	}

	public static WorldRenderingPhase getCurrentPhase() {
		final WorldRenderingPipeline pipeline = Iris.getPipelineManager().getPipelineNullable();

		if (pipeline != null) {
			return pipeline.getPhase();
		} else {
			return WorldRenderingPhase.NONE;
		}
	}

	private static void setPhase(WorldRenderingPhase phase) {
		final WorldRenderingPipeline pipeline = Iris.getPipelineManager().getPipelineNullable();

		if (pipeline != null) {
			pipeline.setPhase(phase);
		}
	}

	public static boolean beginNestedEntityPhase() {
		IrisDisplayListState.recordNestedEntityScope(true);
		if (getCurrentPhase() != WorldRenderingPhase.BLOCK_ENTITIES) {
			return false;
		}
		applyPushOverridePhase(WorldRenderingPhase.ENTITIES);
		return true;
	}

	public static void endNestedEntityPhase(boolean pushed) {
		IrisDisplayListState.recordNestedEntityScope(false);
		if (pushed) {
			applyPopOverridePhase();
		}
	}

	public static void setOverridePhase(WorldRenderingPhase phase) {
		IrisDisplayListState.recordOverridePhase(phase);
		applyOverridePhase(phase);
	}

	private static final ObjectArrayList<WorldRenderingPhase> phaseStack = new ObjectArrayList<>();

	public static void pushOverridePhase(WorldRenderingPhase phase) {
		IrisDisplayListState.recordPhaseScope(phase, true);
		applyPushOverridePhase(phase);
	}

	private static void applyPushOverridePhase(WorldRenderingPhase phase) {
		phaseStack.add(overridePhase);
		applyOverridePhase(phase);
	}

	public static void popOverridePhase() {
		IrisDisplayListState.recordPhaseScope(null, false);
		applyPopOverridePhase();
	}

	private static void applyPopOverridePhase() {
		applyOverridePhase(phaseStack.pop());
	}

	private static void applyOverridePhase(WorldRenderingPhase phase) {
		overridePhase = phase;

		final WorldRenderingPipeline pipeline = Iris.getPipelineManager().getPipelineNullable();

		if (pipeline != null) {
			pipeline.setOverridePhase(phase);
		}
	}

    @Getter
    private static WorldRenderingPhase overridePhase;

    public static Boolean beginTranslucencyDeclaration(Boolean translucent) {
		IrisDisplayListState.recordTranslucencyScope(translucent, true);
		final Boolean previous = declaredTranslucent;
		declaredTranslucent = translucent;
		applyTranslucencyDeclaration();
		return previous;
	}

	public static void endTranslucencyDeclaration(Boolean previous) {
		IrisDisplayListState.recordTranslucencyScope(null, false);
		declaredTranslucent = previous;
		applyTranslucencyDeclaration();
	}

	public static void setTranslucencyDeclaration(Boolean translucent) {
		IrisDisplayListState.recordTranslucency(translucent);
		declaredTranslucent = translucent;
		applyTranslucencyDeclaration();
	}

	private static Boolean declaredTranslucent;

	private static void applyTranslucencyDeclaration() {
		final WorldRenderingPipeline pipeline = Iris.getPipelineManager().getPipelineNullable();

		if (pipeline != null) {
			pipeline.setDeclaredTranslucency(declaredTranslucent);
		}
	}

	private static SpecialCondition currentSpecial;
	private static final ObjectArrayList<SpecialCondition> specialStack = new ObjectArrayList<>();

	public static SpecialCondition getSpecialCondition() {
		return currentSpecial;
	}

	public static Boolean getDeclaredTranslucency() {
		return declaredTranslucent;
	}

	public static void setupSpecialRenderCondition(SpecialCondition override) {
		IrisDisplayListState.recordSpecialCondition(override, true);
		specialStack.add(currentSpecial);
		applySpecialCondition(override);
	}

	private static void applySpecialCondition(SpecialCondition override) {
		currentSpecial = override;
		final WorldRenderingPipeline pipeline = Iris.getPipelineManager().getPipelineNullable();

		if (pipeline != null) {
			pipeline.setSpecialCondition(override);
		}
	}

	public static void teardownSpecialRenderCondition() {
		IrisDisplayListState.recordSpecialCondition(null, false);
		applySpecialCondition(specialStack.pop());
	}

	public static void runPhaseChangeNotifier() {
		if (phaseChangeListener != null) {
			phaseChangeListener.run();
		}
	}

	/**
	 * Called after a crash recovery, once the pipeline is gone. Drops phase scopes a draw left open when it threw, so
	 * the next pipeline doesn't pick them up.
	 */
	public static void resetAfterCrash() {
		entities = false;
		blockEntities = false;
		particles = false;
		outline = false;
		entityLoop = false;
		overridePhase = null;
		phaseStack.clear();
		particleDepth = 0;
		Arrays.fill(particlePhaseSaves, null);
		Arrays.fill(particleTranslucencySaves, null);
		Arrays.fill(particlePushedOverride, false);
		declaredTranslucent = null;
		currentSpecial = null;
		specialStack.clear();
	}

	public static void init() {
		// Empty initializer to run static
	}
}
