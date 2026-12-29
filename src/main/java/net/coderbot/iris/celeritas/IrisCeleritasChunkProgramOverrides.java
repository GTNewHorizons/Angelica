package net.coderbot.iris.celeritas;

import com.gtnewhorizons.angelica.client.StartupShaderProgress;
import com.gtnewhorizons.angelica.glsm.DrawState;
import com.gtnewhorizons.angelica.glsm.DrawState.Blend;
import com.gtnewhorizons.angelica.glsm.GLDebug;
import com.gtnewhorizons.angelica.glsm.RenderSystem;
import com.gtnewhorizons.angelica.glsm.profiling.SlowFrameLog;
import com.gtnewhorizons.angelica.glsm.shader.ProgramBinaryCache;
import com.gtnewhorizons.angelica.glsm.states.BlendState;
import com.gtnewhorizons.angelica.profiling.SlowDraws;
import com.gtnewhorizons.angelica.rendering.celeritas.TerrainVertexFormats;
import net.coderbot.iris.Iris;
import net.coderbot.iris.gl.blending.BufferBlendOverride;
import net.coderbot.iris.gl.program.ProgramSamplers;
import net.coderbot.iris.gl.program.RetainedPrograms;
import net.coderbot.iris.gl.shader.ShaderCompileException;
import net.coderbot.iris.pipeline.WorldRenderingPipeline;
import net.coderbot.iris.pipeline.transform.PatchShaderType;
import net.coderbot.iris.shadows.ShadowRenderingState;
import org.embeddedt.embeddium.impl.gl.GlObject;
import org.embeddedt.embeddium.impl.gl.attribute.GlVertexAttribute;
import org.embeddedt.embeddium.impl.gl.shader.GlProgram;
import org.embeddedt.embeddium.impl.gl.shader.GlShader;
import org.embeddedt.embeddium.impl.gl.shader.ShaderType;
import org.embeddedt.embeddium.impl.render.chunk.RenderPassConfiguration;
import org.embeddedt.embeddium.impl.render.chunk.shader.ChunkShaderInterface;
import org.embeddedt.embeddium.impl.render.chunk.terrain.TerrainRenderPass;
import org.embeddedt.embeddium.impl.render.chunk.vertex.format.ChunkVertexType;
import org.embeddedt.embeddium.impl.render.chunk.vertex.format.VertexFetchMode;
import org.embeddedt.embeddium.impl.gl.shader.ShaderBindingContext;
import org.jetbrains.annotations.Nullable;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.KHRDebug;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

public class IrisCeleritasChunkProgramOverrides {
    public static final String PROGRAM_PREFIX = "iris:celeritas-chunk-";

    private static final BlendState TRANSLUCENT_BLEND = new BlendState(GL11.GL_SRC_ALPHA, GL11.GL_ONE_MINUS_SRC_ALPHA, GL11.GL_ONE, GL11.GL_ZERO);

    private final EnumMap<IrisTerrainPass, GlProgram<ChunkShaderInterface>> programs = new EnumMap<>(IrisTerrainPass.class);
    private boolean shadersCreated = false;
    private int versionCounterForShaderReload = -1;

    @Nullable
    private static ProgramBinaryCache.Key cacheKey(RetainedPrograms.Sources sources) {
        if (!ProgramBinaryCache.isEnabled()) return null;
        final ProgramBinaryCache.Key key = ProgramBinaryCache.key();
        int attrIndex = 0;
        for (var attr : sources.terrainLayout().vertex().getAttributes()) {
            key.attribute(attr.getName(), attrIndex++);
        }
        key.stage(ShaderType.VERTEX.id, sources.vertex());
        if (sources.geometry() != null) key.stage(ShaderType.GEOM.id, sources.geometry());
        key.stage(ShaderType.FRAGMENT.id, sources.fragment());
        return key;
    }

    private static final class KeptProgram extends GlProgram<ChunkShaderInterface> {
        private final RetainedPrograms.Sources sources;

        KeptProgram(int program, RetainedPrograms.Sources sources, Function<ShaderBindingContext, ChunkShaderInterface> factory) {
            super(program, factory);
            this.sources = sources;
        }

        @Override
        protected void destroyInternal() {
            // Null when the factory failed, which runs inside the super constructor.
            if (sources == null) {
                super.destroyInternal();
            } else {
                RetainedPrograms.retain(sources, handle());
            }
        }
    }

    private static int link(String name, String sourceName, RetainedPrograms.Sources sources) {
        final List<GlShader> shaders = new ArrayList<>(3);
        try {
            shaders.add(new GlShader(ShaderType.VERTEX, sourceName + ".vsh", sources.vertex()));
            if (sources.geometry() != null) shaders.add(new GlShader(ShaderType.GEOM, sourceName + ".gsh", sources.geometry()));
            shaders.add(new GlShader(ShaderType.FRAGMENT, sourceName + ".fsh", sources.fragment()));

            final GlProgram.Builder builder = GlProgram.builder(name);
            shaders.forEach(builder::attachShader);
            if (VertexFetchMode.select(sources.terrainLayout()) == VertexFetchMode.ATTRIBUTES) {
                builder.bindAttributes(sources.terrainLayout().vertex(), 0);
            }
            return builder.link(context -> null).handle();
        } finally {
            shaders.forEach(GlShader::delete);
        }
    }

    private static int takeOrLink(String name, IrisTerrainPass pass, String sourceName, RetainedPrograms.Sources sources) {
        final int retained = RetainedPrograms.take(sources, () -> cacheKey(sources));
        if (retained != 0) return retained;
        StartupShaderProgress.program(pass.getName());
        final ProgramBinaryCache.Key cacheKey = cacheKey(sources);
        final int saved = cacheKey != null ? ProgramBinaryCache.load(cacheKey) : 0;
        if (saved != 0) return saved;
        final int linked = link(name, sourceName, sources);
        if (cacheKey != null) ProgramBinaryCache.save(cacheKey, linked);
        return linked;
    }

    @Nullable
    private GlProgram<ChunkShaderInterface> createShader(IrisTerrainPass pass, CeleritasTerrainPipeline pipeline, ChunkVertexType vertexType) {
        final CeleritasTerrainPipeline.PassInfo passInfo = pipeline.getPassInfo(pass);
        final String vertex = passInfo.sources().get(PatchShaderType.VERTEX).orElse(null);
        final String geometry = passInfo.sources().get(PatchShaderType.GEOMETRY).orElse(null);
        final String fragment = passInfo.sources().get(PatchShaderType.FRAGMENT).orElse(null);
        if (vertex == null || fragment == null) return null;

        final RetainedPrograms.Sources sources = new RetainedPrograms.Sources(vertex, geometry, null, null, fragment, null, vertexType.getLayout());
        final String name = PROGRAM_PREFIX + pass.getName();
        final int program = takeOrLink(name, pass, passInfo.sourceName(), sources);
        GLDebug.nameObject(KHRDebug.GL_PROGRAM, program, name);
        return new KeptProgram(program, sources, context -> {
            try {
                return new IrisCeleritasChunkShaderInterface(program, context, pipeline, pass.isShadow(), passInfo.blendModeOverride(), passInfo.bufferBlendOverrides(), pipeline.getCustomUniforms());
            } catch (RuntimeException e) {
                ((GlObject) context).delete();
                throw e;
            }
        });
    }

    @Nullable
    private GlProgram<ChunkShaderInterface> createShaderOrFallBack(IrisTerrainPass pass, CeleritasTerrainPipeline pipeline, ChunkVertexType vertexType) {
        try {
            return createShader(pass, pipeline, vertexType);
        } catch (ProgramSamplers.OutOfTextureUnitsException e) {
            if (VertexFetchMode.select(vertexType.getLayout()) != VertexFetchMode.PULLED) throw e;
            TerrainVertexFormats.useAttributesForCurrentPack();
            return null;
        }
    }

    /**
     * Create shaders for all Iris terrain passes.
     */
    public void createShaders(CeleritasTerrainPipeline pipeline, RenderPassConfiguration<?> configuration) {
        createShaders(pipeline, pass -> createShaderOrFallBack(pass, pipeline, pass.toTerrainPass(configuration).vertexType()));
    }

    void createShaders(CeleritasTerrainPipeline pipeline) {
        final ChunkVertexType vertexType = TerrainVertexFormats.forShaders();
        createShaders(pipeline, pass -> createShaderOrFallBack(pass, pipeline, vertexType));
        if (TerrainVertexFormats.forShaders() == vertexType) return;
        deleteShaders();
        createShaders(pipeline);
    }

    private void createShaders(CeleritasTerrainPipeline pipeline, Function<IrisTerrainPass, GlProgram<ChunkShaderInterface>> create) {
        if (pipeline != null) {
            for (IrisTerrainPass pass : IrisTerrainPass.VALUES) {
                if (pass.isShadow() && !pipeline.hasShadowPass()) {
                    this.programs.put(pass, null);
                    continue;
                }
                try {
                    this.programs.put(pass, create.apply(pass));
                } catch (RuntimeException e) {
                    throw new ShaderCompileException(pipeline.getPassInfo(pass).sourceName(), e);
                }
            }
        } else {
            deleteShaders();
        }
        shadersCreated = true;
    }

    /** Each program with the state the renderer draws it in, for {@link SlowDraws#drawAtLoad}. */
    List<SlowDraws.EarlyDraw> earlyDraws(CeleritasTerrainPipeline pipeline, ChunkVertexType vertexType) {
        if (!RenderSystem.requiresEarlyDraws()) return List.of();
        final List<DrawState.Attribute> attributes = new ArrayList<>();
        if (VertexFetchMode.select(vertexType.getLayout()) == VertexFetchMode.ATTRIBUTES) {
            for (GlVertexAttribute a : vertexType.getLayout().vertex().getAttributes()) {
                attributes.add(new DrawState.Attribute(attributes.size(), a.getCount(), a.getFormat().typeId(), a.isNormalized(), a.isIntType(), 0, a.getStride(), 0, a.getPointer()));
            }
        }
        final List<SlowDraws.EarlyDraw> draws = new ArrayList<>();
        programs.forEach((pass, program) -> {
            if (program == null) return;
            final CeleritasTerrainPipeline.PassInfo info = pipeline.getPassInfo(pass);
            final Map<PatchShaderType, String> stages = new EnumMap<>(PatchShaderType.class);
            info.sources().forEach((type, source) -> stages.put(type, source.orElse(null)));
            if (SlowDraws.storesOutsideImages(stages)) return;

            final int[] formats = info.framebuffer().colorFormats();
            final BlendState[] blends = new BlendState[formats.length];
            Arrays.fill(blends, info.blendModeOverride() != null ? info.blendModeOverride().getBlendMode() : pass == IrisTerrainPass.GBUFFER_TRANSLUCENT ? TRANSLUCENT_BLEND : null);
            for (BufferBlendOverride override : info.bufferBlendOverrides()) blends[override.getDrawBuffer()] = override.getBlendMode();
            final List<DrawState.Target> targets = new ArrayList<>();
            for (int i = 0; i < formats.length; i++) targets.add(new DrawState.Target(i, formats[i], DrawState.ALL_CHANNELS, Blend.of(blends[i])));

            ((IrisCeleritasChunkShaderInterface) program.getInterface()).getIrisProgramSamplers().assignUnits(program.handle());
            draws.add(new SlowDraws.EarlyDraw(new DrawState(SlowFrameLog.describeProgram(program.handle(), false), GL11.GL_TRIANGLES, false, targets, info.framebuffer().depthFormat(), attributes), program.handle()));
        });
        return draws;
    }

    public void prepareShaders(CeleritasTerrainPipeline pipeline) {
        versionCounterForShaderReload = Iris.getPipelineManager().getVersionCounterForSodiumShaderReload();
        deleteShaders();
        final long start = System.nanoTime();
        final ChunkVertexType vertexType = TerrainVertexFormats.forShaders();
        try {
            createShaders(pipeline, pass -> createShaderOrFallBack(pass, pipeline, vertexType));
        } catch (RuntimeException e) {
            deleteShaders();
            Iris.logger.warn("Failed to build the terrain programs, trying again at the first terrain draw", e);
            return;
        }
        // A texture unit fallback changes the format the renderer is built with, so these no longer match it
        if (TerrainVertexFormats.forShaders() != vertexType) deleteShaders();
        Iris.logger.info("[Load #{}] DWRP phase=terrain elapsed_ms={}", Iris.getShaderPackLoadId(), String.format("%.1f", (System.nanoTime() - start) / 1_000_000.0));
    }

    @Nullable
    public GlProgram<ChunkShaderInterface> getProgramOverride(TerrainRenderPass pass, RenderPassConfiguration<?> configuration) {
        // Check for shader pack reload
        if (versionCounterForShaderReload != Iris.getPipelineManager().getVersionCounterForSodiumShaderReload()) {
            versionCounterForShaderReload = Iris.getPipelineManager().getVersionCounterForSodiumShaderReload();
            deleteShaders();
        }

        final WorldRenderingPipeline worldPipeline = Iris.getPipelineManager().getPipelineNullable();
        CeleritasTerrainPipeline celeritasPipeline = null;
        if (worldPipeline != null) {
            celeritasPipeline = worldPipeline.getCeleritasTerrainPipeline();
        }

        if (!shadersCreated) {
            try {
                createShaders(celeritasPipeline, configuration);
            } catch (RuntimeException e) {
                deleteShaders();
                shadersCreated = true;
                Iris.terrainFailed(e);
            }
        }

        final boolean isShadow = ShadowRenderingState.areShadowsCurrentlyBeingRendered();
        if (isShadow) {
            if (celeritasPipeline != null && !celeritasPipeline.hasShadowPass()) {
                throw new IllegalStateException("Shadow program requested, but shader pack has no shadow pass");
            }
        }
        return programs.get(IrisTerrainPass.fromTerrainPass(pass, isShadow));
    }

    public void deleteShaders() {
        for (GlProgram<?> program : programs.values()) {
            if (program != null) {
                program.delete();
            }
        }
        programs.clear();
        shadersCreated = false;
    }
}
