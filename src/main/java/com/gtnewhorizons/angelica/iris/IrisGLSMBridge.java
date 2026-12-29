package com.gtnewhorizons.angelica.iris;

import com.gtnewhorizons.angelica.client.rendering.TextureTracker;
import com.gtnewhorizons.angelica.glsm.GLContextState;
import com.gtnewhorizons.angelica.glsm.hooks.DeferredAlphaHandler;
import com.gtnewhorizons.angelica.glsm.hooks.DeferredBlendHandler;
import com.gtnewhorizons.angelica.glsm.hooks.DeferredDepthColorHandler;
import com.gtnewhorizons.angelica.glsm.hooks.GLSMConfig;
import com.gtnewhorizons.angelica.glsm.hooks.GLSMHooks;
import com.gtnewhorizons.angelica.glsm.hooks.LineDrawHandler;
import com.gtnewhorizons.angelica.glsm.hooks.ShaderTransformPostProcessor;
import com.gtnewhorizons.angelica.glsm.shader.ShaderType;
import org.taumc.glsl.grammar.GLSLParser;
import com.gtnewhorizons.angelica.glsm.GLSMCurrentAttribs;
import com.gtnewhorizons.angelica.glsm.GLSMPrograms;
import com.gtnewhorizons.angelica.glsm.GLStateManager;
import com.gtnewhorizons.angelica.glsm.RenderSystem;
import net.coderbot.iris.Iris;
import net.coderbot.iris.gbuffer_overrides.state.StateTracker;
import net.coderbot.iris.gl.blending.AlphaTestStorage;
import net.coderbot.iris.gl.blending.BlendModeStorage;
import net.coderbot.iris.gl.blending.DepthColorStorage;
import net.coderbot.iris.gl.program.ProgramUniforms;
import net.coderbot.iris.gl.program.Program;
import net.coderbot.iris.gl.state.MultiListenerNotifier;
import net.coderbot.iris.gl.state.StateUpdateNotifiers;
import net.coderbot.iris.pipeline.DeferredWorldRenderingPipeline;
import net.coderbot.iris.pipeline.WorldRenderingPipeline;
import net.coderbot.iris.samplers.IrisSamplers;
import net.coderbot.iris.texture.pbr.PBRTextureManager;
import net.coderbot.iris.uniforms.CapturedRenderingState;
import net.coderbot.iris.uniforms.SystemTimeUniforms;
import it.unimi.dsi.fastutil.ints.Int2IntOpenHashMap;
import org.lwjgl.opengl.GL11;

public class IrisGLSMBridge {

    private static final MultiListenerNotifier alphaTestNotifier = new MultiListenerNotifier();
    private static Runnable alphaFuncListener = null;
    private static Runnable blendFuncListener = null;
    private static Runnable fogModeListener = null;
    private static Runnable fogStartListener = null;
    private static Runnable fogEndListener = null;
    private static Runnable fogDensityListener = null;
    private static Runnable colorModulatorListener = null;

    private static boolean programRestoreDeferred = false;

    private static final Int2IntOpenHashMap programLastUpdatedFrame = new Int2IntOpenHashMap();

    private static void refreshBlendCondition() {
        if (Iris.getPipelineManager().getPipelineNullable() instanceof DeferredWorldRenderingPipeline drp) {
            drp.onVanillaBlendChanged();
        }
    }

    static {
        programLastUpdatedFrame.defaultReturnValue(-1);
        StateUpdateNotifiers.alphaTestNotifier = alphaTestNotifier;
        StateUpdateNotifiers.alphaFuncNotifier = listener -> alphaFuncListener = listener;
        StateUpdateNotifiers.blendFuncNotifier = listener -> blendFuncListener = listener;
        StateUpdateNotifiers.fogModeNotifier = listener -> fogModeListener = listener;
        StateUpdateNotifiers.fogStartNotifier = listener -> fogStartListener = listener;
        StateUpdateNotifiers.fogEndNotifier = listener -> fogEndListener = listener;
        StateUpdateNotifiers.fogDensityNotifier = listener -> fogDensityListener = listener;
        StateUpdateNotifiers.colorModulatorNotifier = listener -> colorModulatorListener = listener;
    }

    public static void installImmediateExtendedHandler() {
        GLSMHooks.immediateExtendedHandler = new ImmediateExtendedAttribs();
        final CapturedRenderingState state = CapturedRenderingState.INSTANCE;
        state.setEntityIdsListener(() -> {
            final boolean suspended = GLStateManager.suspendExitCapture();
            try {
                GLSMCurrentAttribs.setEntityIds(
                    state.getCurrentRenderedEntity(), state.getCurrentRenderedBlockEntity(), state.getCurrentRenderedItem());
            } finally {
                GLStateManager.resumeExitCapture(suspended);
            }
        });
    }

    public static void installPostTransformHook() {
        if (GLSMHooks.postTransformProcessor != null) return;
        GLSMHooks.postTransformProcessor = new ShaderTransformPostProcessor() {
            @Override
            public void onTransformed(String src, ShaderType shaderType) {
                onTransformed(src, null, 0, shaderType);
            }

            @Override
            public void onTransformed(String src, GLSLParser.Translation_unitContext bodyTree, int headerLen, ShaderType shaderType) {
                if (Iris.ShaderTransformExecutor.isOnWorker()) {
                    RenderSystem.prewarmShader(src, bodyTree, headerLen, shaderType.id);
                } else {
                    Iris.ShaderTransformExecutor.submitTracked(() -> {
                        RenderSystem.prewarmShader(src, bodyTree, headerLen, shaderType.id);
                    });
                }
            }
        };
    }

    static void installVanillaStateLayers() {
        // Forge initializes mods with the splash screen's shared drawable current.
        // Iris overrides belong to the display context used for world rendering.
        final GLContextState context = GLStateManager.primaryContext();
        context.blendMode.setVanillaLayer(BlendModeStorage.ENABLE_LAYER);
        context.blendState.setVanillaLayer(BlendModeStorage.FUNC_LAYER);
        context.alphaTest.setVanillaLayer(AlphaTestStorage.ENABLE_LAYER);
        context.alphaState.setVanillaLayer(AlphaTestStorage.FUNC_LAYER);
        context.depthState.setVanillaLayer(DepthColorStorage.DEPTH_LAYER);
        context.colorMask.setVanillaLayer(DepthColorStorage.COLOR_LAYER);
    }

    public static void register() {
        GLSMConfig.expandVertexFormats = Iris.enabled;
        IrisSamplers.initRenderer();
        installPostTransformHook();
        GLSMHooks.lineDrawHandler = new LineDrawHandler() {
            private DeferredWorldRenderingPipeline linePipeline;

            @Override
            public boolean bindLineProgram() {
                if (!Iris.enabled || !(Iris.getPipelineManager().getPipelineNullable() instanceof DeferredWorldRenderingPipeline drp) || !drp.bindLineProgram()) {
                    return false;
                }
                linePipeline = drp;
                return true;
            }

            @Override
            public void restoreProgram() {
                linePipeline.restoreAfterLines();
                linePipeline = null;
            }
        };
        GLSMHooks.blendHandler = new DeferredBlendHandler() {
            @Override
            public boolean isBlendLocked() {
                return Iris.enabled && BlendModeStorage.isBlendLocked();
            }

            @Override
            public boolean isOverrideHeld() {
                return Iris.enabled && BlendModeStorage.isOverrideHeld();
            }

            @Override
            public void deferBlendModeToggle(boolean enabled) {
                BlendModeStorage.deferBlendModeToggle(enabled);
            }

            @Override
            public void deferBlendFunc(int srcRgb, int dstRgb, int srcAlpha, int dstAlpha) {
                BlendModeStorage.deferBlendFunc(srcRgb, dstRgb, srcAlpha, dstAlpha);
            }

            @Override
            public void flushDeferredBlend() {
                BlendModeStorage.flushDeferredBlend();
            }
        };

        installVanillaStateLayers();

        GLSMHooks.alphaHandler = new DeferredAlphaHandler() {
            @Override
            public boolean isAlphaTestLocked() {
                return Iris.enabled && AlphaTestStorage.isAlphaTestLocked();
            }

            @Override
            public boolean isOverrideHeld() {
                return Iris.enabled && AlphaTestStorage.isOverrideHeld();
            }

            @Override
            public boolean deferAlphaTestToggle(boolean enabled) {
                return AlphaTestStorage.deferAlphaTestToggle(enabled);
            }

            @Override
            public boolean deferAlphaFunc(int function, float reference) {
                return AlphaTestStorage.deferAlphaFunc(function, reference);
            }
        };

        GLSMHooks.depthColorHandler = new DeferredDepthColorHandler() {
            @Override
            public boolean isDepthColorLocked() {
                return Iris.enabled && DepthColorStorage.isDepthColorLocked();
            }

            @Override
            public boolean isOverrideHeld() {
                return Iris.enabled && DepthColorStorage.isOverrideHeld();
            }

            @Override
            public void deferDepthEnable(boolean enabled) {
                DepthColorStorage.deferDepthEnable(enabled);
            }

            @Override
            public void deferColorMask(boolean r, boolean g, boolean b, boolean a) {
                DepthColorStorage.deferColorMask(r, g, b, a);
            }
        };

        GLSMHooks.ALPHA_STATE_CHANGE.addListener(event -> {
            if (Iris.enabled) {
                if (alphaFuncListener != null) alphaFuncListener.run();
                alphaTestNotifier.run();
            }
        });

        GLSMHooks.BLEND_FUNC_CHANGE.addListener(event -> {
            if (Iris.enabled) {
                if (blendFuncListener != null) blendFuncListener.run();
            }
        });

        GLSMHooks.SHADER_COLOR_CHANGE.addListener(event -> {
            if (Iris.enabled && colorModulatorListener != null) colorModulatorListener.run();
        });

        GLSMHooks.FOG_STATE_CHANGE.addListener(event -> {
            if (Iris.enabled) {
                if (fogModeListener != null) fogModeListener.run();
                if (fogStartListener != null) fogStartListener.run();
                if (fogEndListener != null) fogEndListener.run();
                if (fogDensityListener != null) fogDensityListener.run();
            }
        });

        GLSMHooks.TEXTURE_BIND.addListener(event -> {
            if (Iris.enabled) {
                TextureTracker.INSTANCE.onBindTexture();
                final WorldRenderingPipeline pipeline = Iris.getPipelineManager().getPipelineNullable();
                if (pipeline != null) {
                    pipeline.onBindTexture(event.textureId);
                }
            }
        });

        GLSMHooks.TEXTURE_DELETE.addListener(event -> {
            if (Iris.enabled) {
                PBRTextureManager.INSTANCE.onDeleteTexture(event.textureId);
            }
        });

        GLSMHooks.TEXTURE_UNIT_STATE.addListener(event -> {
            if (!Iris.enabled) return;
            if (event.cap != GL11.GL_TEXTURE_2D) return;
            boolean updatePipeline = false;
            if (event.unit == IrisSamplers.ALBEDO_TEXTURE_UNIT) {
                StateTracker.INSTANCE.albedoSampler = event.enabled;
                updatePipeline = true;
            } else if (event.unit == IrisSamplers.LIGHTMAP_TEXTURE_UNIT) {
                StateTracker.INSTANCE.lightmapSampler = event.enabled;
                updatePipeline = true;
            }
            if (!updatePipeline) return;

            final WorldRenderingPipeline pipeline = Iris.getPipelineManager().getPipelineNullable();
            if (pipeline != null) {
                pipeline.setInputs(StateTracker.INSTANCE.getInputs());
            }
        });

        GLSMHooks.VANILLA_BLEND_CHANGE.addListener(event -> {
            if (!Iris.enabled) return;
            refreshBlendCondition();
        });

        GLSMHooks.CLIP_PLANES_IN_USE.addListener(event -> {
            if (!Iris.enabled) return;
            if (Iris.getPipelineManager().getPipelineNullable() instanceof DeferredWorldRenderingPipeline drp) {
                drp.onClipPlanesInUseChanged();
            }
        });

        GLSMHooks.FOREIGN_DRAW_END.addListener(event -> {
            if (!Iris.enabled) return;
            if (programRestoreDeferred) {
                programRestoreDeferred = false;
                final WorldRenderingPipeline pipeline = Iris.getPipelineManager().getPipelineNullable();
                if (pipeline instanceof DeferredWorldRenderingPipeline drp && drp.shouldOverrideShaders()) {
                    drp.restorePassAfterModProgram(GLSMPrograms.getActiveProgram());
                }
            }
        });

        GLSMHooks.PROGRAM_CHANGE.addListener(event -> {
            // The loading screen's thread binds its font program while the pack compiles on the main thread.
            if (Iris.enabled && event.postBind && GLStateManager.isMainThread()) {
                ImmediateExtendedAttribs.onProgramBound(event.newProgram);
            }
        });

        GLSMHooks.PROGRAM_DELETE.addListener(event -> ImmediateExtendedAttribs.onProgramDeleted(event.program));

        GLSMHooks.PROGRAM_CHANGE.addListener(event -> {
            if (!Iris.enabled || !GLStateManager.isMainThread()) return;
            if (event.postBind) return;
            ProgramUniforms.clearActiveUniforms();
        });

        GLSMHooks.PROGRAM_CHANGE.addListener(event -> {
            if (!Iris.enabled) return;
            if (event.postBind) return;

            final WorldRenderingPipeline pipeline = Iris.getPipelineManager().getPipelineNullable();
            if (!(pipeline instanceof DeferredWorldRenderingPipeline drp)) return;
            if (!drp.shouldOverrideShaders()) return;
            DepthColorStorage.unlockDepthColor();

            if (event.newProgram != 0 && !Program.isManagedBind(event.newProgram) && !DepthColorStorage.isOwnedProgram(event.newProgram)) {
                drp.onModProgramOverride();
            }
        });

        GLSMHooks.PROGRAM_CHANGE.addListener(event -> {
            if (!Iris.enabled) return;
            if (!event.postBind) return;

            final WorldRenderingPipeline pipeline = Iris.getPipelineManager().getPipelineNullable();
            if (!(pipeline instanceof DeferredWorldRenderingPipeline drp)) return;
            if (!drp.shouldOverrideShaders()) return;

            if (GLStateManager.isForeignDraw()) {
                programRestoreDeferred = true;
                return;
            }

            drp.restorePassAfterModProgram(event.newProgram);
        });

        GLSMHooks.PROGRAM_CHANGE.addListener(event -> {
            if (!Iris.enabled) return;
            if (!event.postBind) return;
            if (Program.isManagedBind(event.newProgram)) return;
            WorldRenderingPipeline pipeline = Iris.getPipelineManager().getPipelineNullable();
            if (pipeline instanceof DeferredWorldRenderingPipeline drp) {
                DeferredWorldRenderingPipeline.Pass activePass = drp.getActivePassProgram();
                final Program bound = activePass != null ? activePass.boundProgram() : null;
                if (bound != null && bound.getProgramId() == event.newProgram) {
                    final int frame = SystemTimeUniforms.COUNTER.getAsInt();
                    if (programLastUpdatedFrame.get(event.newProgram) != frame
                        || !ProgramUniforms.isActiveProgramBound()
                        || ProgramUniforms.activeHasDeferredUploads()) {
                        bound.getUniforms().update();
                        programLastUpdatedFrame.put(event.newProgram, frame);
                    }
                }
            }
        });

        GLSMHooks.PROGRAM_DELETE.addListener(event -> programLastUpdatedFrame.remove(event.program));
    }
}
