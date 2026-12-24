package net.coderbot.iris.celeritas;

import com.gtnewhorizons.angelica.glsm.GLDebug;
import com.gtnewhorizons.angelica.glsm.shader.ProgramBinaryCache;
import com.gtnewhorizons.angelica.rendering.celeritas.TerrainVertexFormats;
import net.coderbot.iris.Iris;
import net.coderbot.iris.gl.blending.BlendModeOverride;
import net.coderbot.iris.gl.blending.BufferBlendOverride;
import net.coderbot.iris.gl.program.ProgramSamplers;
import net.coderbot.iris.gl.shader.ShaderCompileException;
import net.coderbot.iris.pipeline.WorldRenderingPipeline;
import net.coderbot.iris.pipeline.transform.PatchShaderType;
import net.coderbot.iris.shadows.ShadowRenderingState;
import org.embeddedt.embeddium.impl.gl.GlObject;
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
import org.lwjgl.opengl.KHRDebug;

import java.util.EnumMap;
import java.util.List;
import java.util.Optional;
import java.util.function.Function;

public class IrisCeleritasChunkProgramOverrides {
    private final EnumMap<IrisTerrainPass, GlProgram<ChunkShaderInterface>> programs = new EnumMap<>(IrisTerrainPass.class);
    private boolean shadersCreated = false;
    private int versionCounterForShaderReload = -1;

    @Nullable
    private GlShader createVertexShader(IrisTerrainPass pass, CeleritasTerrainPipeline pipeline) {
        final CeleritasTerrainPipeline.PassInfo info = pipeline.getPassInfo(pass);
        final Optional<String> source = info.sources().get(PatchShaderType.VERTEX);

        return source.map(s -> new GlShader(ShaderType.VERTEX,
            info.sourceName() + ".vsh", s))
            .orElse(null);
    }

    @Nullable
    private GlShader createGeometryShader(IrisTerrainPass pass, CeleritasTerrainPipeline pipeline) {
        final CeleritasTerrainPipeline.PassInfo info = pipeline.getPassInfo(pass);
        final Optional<String> source = info.sources().get(PatchShaderType.GEOMETRY);

        return source.map(s -> new GlShader(ShaderType.GEOM,
            info.sourceName() + ".gsh", s))
            .orElse(null);
    }

    @Nullable
    private GlShader createFragmentShader(IrisTerrainPass pass, CeleritasTerrainPipeline pipeline) {
        final CeleritasTerrainPipeline.PassInfo info = pipeline.getPassInfo(pass);
        final Optional<String> source = info.sources().get(PatchShaderType.FRAGMENT);

        return source.map(s -> new GlShader(ShaderType.FRAGMENT,
            info.sourceName() + ".fsh", s))
            .orElse(null);
    }

    @Nullable
    private static ProgramBinaryCache.Key cacheKey(CeleritasTerrainPipeline.PassInfo passInfo, ChunkVertexType vertexType) {
        if (!ProgramBinaryCache.isEnabled()) return null;
        final String vertex = passInfo.sources().get(PatchShaderType.VERTEX).orElse(null);
        final String geometry = passInfo.sources().get(PatchShaderType.GEOMETRY).orElse(null);
        final String fragment = passInfo.sources().get(PatchShaderType.FRAGMENT).orElse(null);
        if (vertex == null || fragment == null) return null;

        final ProgramBinaryCache.Key key = ProgramBinaryCache.key();
        int attrIndex = 0;
        for (var attr : vertexType.getLayout().vertex().getAttributes()) {
            key.attribute(attr.getName(), attrIndex++);
        }
        key.stage(ShaderType.VERTEX.id, vertex);
        if (geometry != null) key.stage(ShaderType.GEOM.id, geometry);
        key.stage(ShaderType.FRAGMENT.id, fragment);
        return key;
    }

    private static final class SavedProgram extends GlProgram<ChunkShaderInterface> {
        SavedProgram(int program, Function<ShaderBindingContext, ChunkShaderInterface> factory) {
            super(program, factory);
        }
    }

    @Nullable
    private GlProgram<ChunkShaderInterface> createShader(IrisTerrainPass pass, CeleritasTerrainPipeline pipeline, ChunkVertexType vertexType) {
        final VertexFetchMode fetchMode = VertexFetchMode.select(vertexType.getLayout());
        final CeleritasTerrainPipeline.PassInfo passInfo = pipeline.getPassInfo(pass);
        final String name = "iris:celeritas-chunk-" + pass.getName();
        final BlendModeOverride blendOverride = passInfo.blendModeOverride();
        final List<BufferBlendOverride> bufferOverrides = passInfo.bufferBlendOverrides();
        final Function<ShaderBindingContext, ChunkShaderInterface> factory = context -> {
            final GlObject program = (GlObject) context;
            try {
                return new IrisCeleritasChunkShaderInterface(program.handle(), context, pipeline, pass.isShadow(), blendOverride, bufferOverrides, pipeline.getCustomUniforms());
            } catch (RuntimeException e) {
                program.delete();
                throw e;
            }
        };

        final ProgramBinaryCache.Key cacheKey = cacheKey(passInfo, vertexType);
        if (cacheKey != null) {
            final int saved = ProgramBinaryCache.load(cacheKey);
            if (saved != 0) {
                GLDebug.nameObject(KHRDebug.GL_PROGRAM, saved, name);
                return new SavedProgram(saved, factory);
            }
        }

        GlShader vertShader = null;
        GlShader geomShader = null;
        GlShader fragShader = null;
        try {
            vertShader = createVertexShader(pass, pipeline);
            geomShader = createGeometryShader(pass, pipeline);
            fragShader = createFragmentShader(pass, pipeline);
            if (vertShader == null || fragShader == null) return null;

            final GlProgram.Builder builder = GlProgram.builder(name);

            builder.attachShader(vertShader);
            if (geomShader != null) {
                builder.attachShader(geomShader);
            }
            builder.attachShader(fragShader);

            if (fetchMode == VertexFetchMode.ATTRIBUTES) {
                builder.bindAttributes(vertexType.getLayout().vertex(), 0);
            }

            final GlProgram<ChunkShaderInterface> program = builder.link(factory);
            GLDebug.nameObject(KHRDebug.GL_PROGRAM, program.handle(), name);
            if (cacheKey != null) {
                ProgramBinaryCache.save(cacheKey, program.handle());
            }
            return program;
        } finally {
            if (vertShader != null) vertShader.delete();
            if (geomShader != null) geomShader.delete();
            if (fragShader != null) fragShader.delete();
        }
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

    public void createShaders(CeleritasTerrainPipeline pipeline, ChunkVertexType vertexType) {
        createShaders(pipeline, pass -> createShader(pass, pipeline, vertexType));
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
