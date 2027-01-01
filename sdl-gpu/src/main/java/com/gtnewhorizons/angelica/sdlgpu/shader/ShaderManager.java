package com.gtnewhorizons.angelica.sdlgpu.shader;

import com.gtnewhorizons.angelica.config.SystemProperties;
import com.gtnewhorizons.angelica.glsm.hooks.PerFrameUniformBlock;
import com.gtnewhorizons.angelica.glsm.profiling.Tracy;
import com.gtnewhorizons.angelica.glsm.shader.GlslVulkanPreprocess;
import com.gtnewhorizons.angelica.glsm.shader.ShaderCacheIO;
import com.gtnewhorizons.angelica.glsm.shader.ShaderDiskCache;
import com.gtnewhorizons.angelica.glsm.shader.ShaderType;
import com.gtnewhorizons.angelica.glsm.shader.SpirvCompiler;
import com.gtnewhorizons.angelica.glsm.shader.UniformDefaults;
import com.gtnewhorizons.angelica.glsm.texture.StorageImageReads;
import com.gtnewhorizons.angelica.gpu.shader.LogicOpKey;
import com.gtnewhorizons.angelica.gpu.shader.LogicOpLowering;
import com.gtnewhorizons.angelica.sdlgpu.SDLGPUGate;
import com.gtnewhorizons.angelica.sdlgpu.compute.VertexWriteReplayer;
import com.gtnewhorizons.angelica.sdlgpu.device.Device;
import com.gtnewhorizons.angelica.sdlgpu.frame.ContextState;
import com.gtnewhorizons.angelica.sdlgpu.shader.cross.CrossCompileCache;
import com.gtnewhorizons.angelica.sdlgpu.shader.dxbc.DxbcCrossCompile;
import com.gtnewhorizons.angelica.sdlgpu.shader.msl.MslCrossCompile;
import com.gtnewhorizons.angelica.spirv.transform.ComputeSamplerAliasRewrite;
import com.gtnewhorizons.angelica.spirv.transform.TransformOptions;
import com.gtnewhorizons.angelica.spirv.transform.ShaderTransform;
import com.gtnewhorizons.angelica.spirv.transform.UscaledRetype;
import com.gtnewhorizons.angelica.spirv.link.BindingAssignment;
import com.gtnewhorizons.angelica.spirv.link.BindingPolicy;
import com.gtnewhorizons.angelica.spirv.link.LinkedProgram;
import com.gtnewhorizons.angelica.spirv.link.ProgramLinker;
import com.gtnewhorizons.angelica.spirv.link.StageProgram;
import com.gtnewhorizons.angelica.spirv.link.UniformNames;
import com.gtnewhorizons.angelica.spirv.link.UnwrittenInputs;
import com.gtnewhorizons.angelica.spirv.object.ShaderObject;
import com.gtnewhorizons.angelica.spirv.object.ShaderObjects;
import com.gtnewhorizons.angelica.spirv.object.StageCompiler;
import com.gtnewhorizons.angelica.spirv.patch.PrecisePositionChain;
import com.gtnewhorizons.angelica.spirv.patch.SpirvPatcher;
import com.gtnewhorizons.angelica.spirv.prewarm.PrewarmCache;
import com.gtnewhorizons.angelica.spirv.prewarm.StorePayloads;
import com.gtnewhorizons.angelica.spirv.reflect.ResourceCounts;
import com.gtnewhorizons.angelica.spirv.reflect.SpirvReflector;
import com.gtnewhorizons.angelica.spirv.reflect.SpvImageFormatMap;
import com.gtnewhorizons.angelica.spirv.reflect.StageReflection;
import com.gtnewhorizons.angelica.spirv.reflect.StageVariable;
import org.taumc.glsl.grammar.GLSLParser;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.jetbrains.annotations.Nullable;
import org.lwjgl.sdl.SDL_GPUComputePipelineCreateInfo;
import org.lwjgl.sdl.SDL_GPUShaderCreateInfo;
import org.lwjgl.sdl.SDLError;
import org.lwjgl.PointerBuffer;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.util.shaderc.Shaderc;
import org.lwjgl.util.spvc.Spv;
import org.lwjgl.util.spvc.Spvc;
import org.lwjgl.util.spvc.SpvcReflectedResource;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL43;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.IntBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Consumer;
import java.util.function.LongSupplier;

import static org.lwjgl.sdl.SDLGPU.*;
import static org.lwjgl.system.MemoryStack.*;
import static org.lwjgl.system.MemoryUtil.*;

import it.unimi.dsi.fastutil.booleans.BooleanArrayList;
import it.unimi.dsi.fastutil.ints.Int2IntOpenHashMap;
import it.unimi.dsi.fastutil.ints.IntArrayList;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import it.unimi.dsi.fastutil.objects.Object2IntOpenHashMap;

/**
 * Manages shader compilation: GLSL -> SPIR-V (via shaderc) -> per-backend (via SPIRV-Cross).
 */
public final class ShaderManager {

    private static final Logger LOG = LogManager.getLogger("Angelica-SDLGPU");
    private static final Tracy.ZoneId Z_SDL_VERTEX_VARIANT = Tracy.zoneId("sdlVertexVariant", Tracy.COLOR_CLIENT);
    private static final AtomicLong SERIALS = new AtomicLong();

    private final Device device;
    private final SdlStageStore stageStore;
    private final StageCompiler<GraphicsBindingMap> compiler;
    private final ShaderObjects<GraphicsBindingMap, ProgramObject> objects;
    private Consumer<ProgramObject> uniformReleaseListener;
    private Consumer<ProgramObject> shaderReleaseListener;

    public void setUniformReleaseListener(Consumer<ProgramObject> listener) { this.uniformReleaseListener = listener; }
    public void setShaderReleaseListener(Consumer<ProgramObject> listener) { this.shaderReleaseListener = listener; }

    private record VertexInputSetKey(int mask, int[] vecSize, int[] baseType) {
        @Override public boolean equals(Object o) {
            if (!(o instanceof VertexInputSetKey k)) return false;
            return mask == k.mask && Arrays.equals(vecSize, k.vecSize) && Arrays.equals(baseType, k.baseType);
        }
        @Override public int hashCode() {
            return (mask * 31 + Arrays.hashCode(vecSize)) * 31 + Arrays.hashCode(baseType);
        }
    }

    private final HashMap<VertexInputSetKey, Integer> vertexInputSetIds = new HashMap<>();
    private int nextVertexInputSetId = 1;

    private synchronized int internVertexInputSet(int mask, int[] vecSize, int[] baseType) {
        final VertexInputSetKey key = new VertexInputSetKey(mask, vecSize.clone(), baseType.clone());
        final Integer existing = vertexInputSetIds.get(key);
        if (existing != null) return existing;
        final int id = nextVertexInputSetId++;
        vertexInputSetIds.put(key, id);
        return id;
    }

    public static final ShaderType[] GRAPHICS_STAGES = { ShaderType.VERTEX, ShaderType.FRAGMENT };

    private static final TransformOptions TRANSFORM_OPTIONS = new TransformOptions(true, true, true, true,
        ContextState.MAX_SAMPLERS, ContextState.MAX_IMAGE_UNITS, true, SpirvCompiler.Options.vulkanForced460Core(),
        ShaderType.VERTEX, EnumSet.of(ShaderType.VERTEX, ShaderType.FRAGMENT), EnumSet.copyOf(Arrays.asList(GRAPHICS_STAGES)),
        EnumSet.of(ShaderType.VERTEX, ShaderType.FRAGMENT, ShaderType.COMPUTE), true, false);

    public static final int DEFAULT_UBO_BINDING = 0;

    private static final ShaderType[] TESSELLATION_STAGES = { ShaderType.TESSELATION_CONTROL, ShaderType.TESSELATION_EVAL };

    private static final BindingPolicy<GraphicsBindingMap> GRAPHICS_POLICY = new GraphicsBindingPolicy();
    private static final BindingPolicy<ComputeBindingMap> COMPUTE_POLICY = new ComputeBindingPolicy();
    private static final PrewarmCache<GraphicsBindingMap> PREWARM_CACHE = new PrewarmCache<>(GRAPHICS_POLICY, TRANSFORM_OPTIONS, DEFAULT_UBO_BINDING, new SdlStageStore(TRANSFORM_OPTIONS, SDLGPUGate::device));

    static void clearPrewarmCache() {
        PREWARM_CACHE.clear();
    }

    public void clearSourceCaches() {
        clearPrewarmCache();
        compiler.clearTransforms();
    }

    public ShaderManager(Device device) {
        this.device = device;
        this.stageStore = new SdlStageStore(TRANSFORM_OPTIONS, () -> device);
        this.compiler = new StageCompiler<>(PREWARM_CACHE, stageStore);
        this.objects = new ShaderObjects<>(compiler, ProgramObject::new);
    }

    public int createShader(int type) {
        return objects.createShader(type);
    }

    public @Nullable ShaderObject<GraphicsBindingMap> getShader(int shader) {
        return objects.shader(shader);
    }

    public void shaderSource(int shader, CharSequence source) {
        final ShaderObject<GraphicsBindingMap> obj = objects.shader(shader);
        if (obj != null) compiler.source(obj, source);
    }

    public static ShaderTransform.Transformed applyPrewarmTransformsFull(String transformedSource, int glShaderType, PerFrameUniformBlock perFrame, PerFrameUniformBlock perPass) {
        return ShaderTransform.applyPrewarmTransformsFull(TRANSFORM_OPTIONS, transformedSource, glShaderType, perFrame, perPass);
    }

    public static void prewarmSpirv(String transformedSource, int glShaderType) {
        prewarmSpirv(transformedSource, null, 0, glShaderType);
    }

    public static void prewarmSpirv(String transformedSource, GLSLParser.Translation_unitContext bodyTree, int headerLen, int glShaderType) {
        PREWARM_CACHE.prewarm(transformedSource, bodyTree, headerLen, glShaderType);
    }

    public void compileShader(int shader) {
        final ShaderObject<GraphicsBindingMap> obj = objects.shader(shader);
        if (obj != null) compiler.compile(obj);
    }

    public void deleteShader(int shader) {
        objects.deleteShader(shader);
    }

    public int createProgram() {
        return objects.createProgram();
    }

    public void attachShader(int program, int shader) {
        objects.attach(program, shader);
    }

    public void detachShader(int program, int shader) {
        objects.detach(program, shader);
    }

    public int attachedCount(int program) {
        return objects.attachedCount(program);
    }

    public int copyAttached(int program, IntBuffer out) {
        return objects.copyAttached(program, out);
    }

    private static String stageLinkError(String stage, PrewarmCache.Stage<GraphicsBindingMap> input) {
        return stage + (input == null ? " shader missing" : " shader not compiled");
    }

    private static PrewarmCache.Stage<GraphicsBindingMap> linkInput(ShaderObject<GraphicsBindingMap> shader) {
        return new PrewarmCache.Stage<>(shader.compiled ? ShaderCacheIO.toHeap(shader.spirv) : null, shader.reflection, shader.bindingMap, shader.compiledBoolUniforms, shader.compiledUniformDefaults, shader.compiledSource);
    }

    public void linkProgram(int program) {
        final ProgramObject prog = objects.program(program);
        if (prog == null) return;
        prog.uniformEntries = null;
        @SuppressWarnings("unchecked")
        final PrewarmCache.Stage<GraphicsBindingMap>[] inputs = objects.copyStagesOrFailLink(prog, PrewarmCache.Stage[]::new, ShaderManager::linkInput);
        if (inputs == null) return;

        final PrewarmCache.Stage<GraphicsBindingMap> vs = inputs[ShaderType.VERTEX.ordinal()];
        PrewarmCache.Stage<GraphicsBindingMap> fs = inputs[ShaderType.FRAGMENT.ordinal()];
        final PrewarmCache.Stage<GraphicsBindingMap> gs = inputs[ShaderType.GEOMETRY.ordinal()];
        final PrewarmCache.Stage<GraphicsBindingMap> cs = inputs[ShaderType.COMPUTE.ordinal()];
        if (cs != null && vs == null && fs == null) {
            linkComputeProgram(program, prog, cs);
            return;
        }

        final boolean vertexBad = vs == null || vs.spirv() == null;
        final boolean fragmentBad = fs == null || fs.spirv() == null;
        if (vertexBad || fragmentBad) {
            prog.failLink(!fragmentBad ? stageLinkError("Vertex", vs) : !vertexBad ? stageLinkError("Fragment", fs) : stageLinkError("Vertex", vs) + "; " + stageLinkError("Fragment", fs));
            return;
        }

        if (gs != null && gs.spirv() == null) {
            prog.failLink("Geometry shader not compiled");
            return;
        }

        final Map<String, int[]> defaults = new HashMap<>();
        for (PrewarmCache.Stage<GraphicsBindingMap> input : inputs) {
            final String conflict = input == null ? null : UniformDefaults.mergeOrConflict(defaults, input.uniformDefaults());
            if (conflict == null) continue;
            rejectLink(program, prog, conflict);
            return;
        }

        final boolean vertexFeedsFragment = gs == null && inputs[ShaderType.TESSELATION_CONTROL.ordinal()] == null && inputs[ShaderType.TESSELATION_EVAL.ordinal()] == null;
        if (vertexFeedsFragment && !UnwrittenInputs.everyNameMatches(vs.reflection(), fs.reflection())) {
            fs = withoutUnwrittenInputsOrFailLink(program, prog, vs, fs);
            if (fs == null) return;
        }

        releaseProgramGpuResources(prog);

        prog.serial = SERIALS.incrementAndGet();
        prog.allSamplerNames.clear();
        prog.allImageNames.clear();
        prog.hasReadMovedSamplers = false;
        prog.imageTextureUnits.clear();
        prog.boolUniforms.clear();
        prog.uniformDefaults = defaults;
        linkStage(prog, ShaderType.VERTEX, vs);
        linkStage(prog, ShaderType.FRAGMENT, fs);
        for (ShaderType type : GRAPHICS_STAGES) prog.allSamplerNames.addAll(prog.stages[type.ordinal()].samplerNames);
        for (ShaderType type : GRAPHICS_STAGES) ProgramLinker.applyStageImages(prog, prog.stages[type.ordinal()].reflection, type);
        prog.samplerUnitsDirty = true;
        prog.collectBufferTextureNames();
        prog.maxFragOutputLocation = fs.reflection().maxOutputLocation();
        dumpLinkedSource(program, vs.source(), fs.source());

        ProgramLinker.linkVaryings(prog);
        ProgramLinker.applyAttribLocationsAndInputMask(prog, vs.reflection());
        prog.vertexInputSetId = internVertexInputSet(prog.vertexInputMask, prog.vertexInputVecSize, prog.vertexInputBaseType);

        if (gs != null) prog.boolUniforms.addAll(gs.boolUniforms());
        LOG.debug("Program {} resources: VS={} FS={} vsSamplers={} fsSamplers={}", program,
            prog.vertex.resources, prog.fragment.resources, prog.vertex.samplerNames, prog.fragment.samplerNames);
        if (gs != null) {
            LOG.warn("Program {} has geometry shader attached -- GS emulation not yet implemented, GS will be ignored", program);
        }
        for (ShaderType type : TESSELLATION_STAGES) {
            if (inputs[type.ordinal()] != null) LOG.warn("Program {} has a {} shader attached; SDL_GPU has no tessellation stage, so it is ignored", program, type);
        }
        for (ShaderType type : GRAPHICS_STAGES) {
            if (prog.sdl(type).bindingMap.rwStorageTextureGlSlots().length == 0) continue;
            LOG.error("Program {} has a graphics-stage RW storage image (SDL_GPU unsupported); ensure RwImageStoreExtractor stripped it. Rejecting link.", program);
            prog.failLink("graphics-stage RW storage image present");
            return;
        }
        for (ShaderType type : GRAPHICS_STAGES) {
            final StageProgram stage = prog.stages[type.ordinal()];
            final String overBudget = slotBudgetError(type.name().toLowerCase(Locale.ROOT), stage.resources, stage.imageIsMovedSampler);
            if (overBudget != null) {
                rejectLink(program, prog, overBudget);
                return;
            }
        }

        prog.linked = true;
        prog.infoLog = "";

        for (ShaderType type : GRAPHICS_STAGES) ProgramLinker.applyUboMembers(prog, prog.stages[type.ordinal()].reflection, type);
        for (ShaderType type : GRAPHICS_STAGES) ProgramLinker.applyBlockMembers(prog, prog.stages[type.ordinal()].reflection);
        for (ShaderType type : GRAPHICS_STAGES) ProgramLinker.registerExtraNames(prog, prog.stages[type.ordinal()].reflection);

        ProgramLinker.registerSamplerLocations(prog);
        for (final String name : prog.allImageNames) ProgramLinker.ensureLocation(prog, name);
        for (final String name : prog.allBufferTextureNames) ProgramLinker.ensureLocation(prog, name);
        for (ShaderType type : GRAPHICS_STAGES) {
            final StageProgram stage = prog.stages[type.ordinal()];
            ProgramLinker.registerMovedSamplerLocations(prog, stage.imageNames, stage.movedSamplerRead);
        }

        prog.buildUniformSlotArrays();
        prog.resolveBufferTextureComponentSlots();
    }

    private PrewarmCache.@Nullable Stage<GraphicsBindingMap> withoutUnwrittenInputsOrFailLink(int program, ProgramObject prog, PrewarmCache.Stage<GraphicsBindingMap> vs, PrewarmCache.Stage<GraphicsBindingMap> fs) {
        final ByteBuffer spirv = ShaderCacheIO.toNative(fs.spirv());
        try {
            final UnwrittenInputs.Resolution resolution = UnwrittenInputs.resolve(new UnwrittenInputs.Stage(ShaderType.VERTEX, vs.reflection(), vs.source()),
                new UnwrittenInputs.Stage(ShaderType.FRAGMENT, fs.reflection(), fs.source()), spirv, prog.glslVersion);
            if (resolution == null) return fs;
            if (resolution.error() != null) {
                prog.failLink(resolution.error());
                return null;
            }
            LOG.warn("Program {}: no earlier stage writes the fragment shader inputs {}; they read zero", program, resolution.zeroed());
            return compiler.compileEdited(resolution.source(), fs.boolUniforms(), GL20.GL_FRAGMENT_SHADER, program);
        } catch (UnsupportedOperationException | IllegalStateException e) {
            rejectLink(program, prog, "Fragment shader inputs no earlier stage writes cannot be set to zero: " + e.getMessage());
            return null;
        } finally {
            memFree(spirv);
        }
    }

    private static void linkStage(ProgramObject prog, ShaderType type, PrewarmCache.Stage<GraphicsBindingMap> input) {
        final StageProgram stage = prog.stages[type.ordinal()];
        final StageReflection refl = input.reflection();
        stage.spirv = ShaderCacheIO.toNative(input.spirv());
        stage.reflection = refl;
        stage.resources = refl.counts();
        stage.samplerNames = refl.samplerNames();
        stage.applyBufferTextures(refl.bufferTextureNames());
        prog.sdl(type).source = input.source();
        prog.sdl(type).bindingMap = input.bindingMap();
        prog.boolUniforms.addAll(input.boolUniforms());
    }

    public void ensureSdlShaders(ProgramObject prog) {
        for (ShaderType type : GRAPHICS_STAGES) {
            final StageProgram stage = prog.stages[type.ordinal()];
            final SdlStage sdl = prog.sdl(type);
            if (sdl.sdlShader != 0 || stage.spirv == null) continue;
            final ResourceCounts r = stage.resources;
            sdl.sdlShader = createSDLShader(stage.spirv, type == ShaderType.VERTEX ? SDL_GPU_SHADERSTAGE_VERTEX : SDL_GPU_SHADERSTAGE_FRAGMENT,
                r.numSamplers(), r.numUBOs(), r.numStorageBuffers(), r.numStorageTextures());
        }
    }

    private static @Nullable String slotBudgetError(String stage, ResourceCounts counts, boolean[] movedSamplers) {
        if (counts.numSamplers() > ContextState.MAX_SAMPLERS) {
            int moved = 0;
            for (boolean m : movedSamplers) if (m) moved++;
            final String limit = "Too many " + stage + " shader texture samplers (" + counts.numSamplers() + ", maximum " + ContextState.MAX_SAMPLERS + ")";
            return moved == 0 ? limit : limit + ", even after moving " + moved + " that are only read through texelFetch/textureSize to texture slots";
        }
        if (counts.numStorageTextures() > ContextState.MAX_IMAGE_UNITS) {
            return stage + " shader reads " + counts.numStorageTextures() + " images and textures without a sampler but SDL_GPU binds at most "
                + ContextState.MAX_IMAGE_UNITS + " per stage";
        }
        if (counts.numStorageBuffers() > ContextState.MAX_STORAGE_BUFFERS_PER_STAGE) {
            return stage + " shader reads " + counts.numStorageBuffers() + " storage buffers but SDL_GPU binds at most "
                + ContextState.MAX_STORAGE_BUFFERS_PER_STAGE + " per stage";
        }
        return null;
    }

    private static @Nullable String computeSlotBudgetError(StageReflection refl) {
        if (refl.numReadonlyStorageBuffers() > ContextState.MAX_STORAGE_BUFFERS_PER_STAGE) {
            return "compute shader reads " + refl.numReadonlyStorageBuffers() + " readonly storage buffers but SDL_GPU binds at most "
                + ContextState.MAX_STORAGE_BUFFERS_PER_STAGE;
        }
        if (refl.numReadwriteStorageBuffers() > ContextState.MAX_COMPUTE_WRITE_BUFFERS) {
            return "compute shader writes " + refl.numReadwriteStorageBuffers() + " storage buffers but SDL_GPU binds at most "
                + ContextState.MAX_COMPUTE_WRITE_BUFFERS;
        }
        if (refl.numReadonlyStorageTextures() > ContextState.MAX_IMAGE_UNITS) {
            return "compute shader reads " + refl.numReadonlyStorageTextures() + " readonly storage images but SDL_GPU binds at most " + ContextState.MAX_IMAGE_UNITS;
        }
        if (refl.numReadwriteStorageTextures() > ContextState.MAX_IMAGE_UNITS) {
            return "compute shader writes " + refl.numReadwriteStorageTextures() + " storage images but SDL_GPU binds at most " + ContextState.MAX_IMAGE_UNITS;
        }
        if (refl.counts().numSamplers() > ContextState.MAX_SAMPLERS) {
            return "compute shader samples " + refl.counts().numSamplers() + " textures but SDL_GPU binds at most " + ContextState.MAX_SAMPLERS;
        }
        return null;
    }

    private static void rejectLink(int program, ProgramObject prog, String reason) {
        LOG.error("Program {}: {}. Rejecting link.", program, reason);
        prog.failLink(reason);
    }

    private void linkComputeProgram(int program, ProgramObject prog, PrewarmCache.Stage<GraphicsBindingMap> cs) {
        if (cs.spirv() == null) {
            prog.failLink("Compute shader not compiled");
            return;
        }

        releaseProgramGpuResources(prog);

        prog.compute.spirv = ShaderCacheIO.toNative(cs.spirv());
        prog.computeBindingMap = remapSpirvForComputeSDLGPU(prog.compute.spirv);
        final StageReflection refl = cs.reflection() != StageReflection.EMPTY ? cs.reflection() : reflectStage(prog.compute.spirv, ShaderType.COMPUTE);
        final String computeOverBudget = computeSlotBudgetError(refl);
        if (computeOverBudget != null) {
            rejectLink(program, prog, computeOverBudget);
            return;
        }
        if (!validateComputeBindingMap(prog.computeBindingMap, program, refl.bufferTextureNames())) {
            prog.failLink("Compute shader has out-of-range layout(binding=N); see prior log for details");
            return;
        }

        final ResourceCounts counts = refl.counts();
        prog.compute.resources = counts;

        prog.samplerUnitsDirty = true;
        ProgramLinker.linkCompute(prog, refl, cs.boolUniforms(), cs.uniformDefaults());
        prog.resolveBufferTextureComponentSlots();

        final long handle = createComputePipeline(program, prog.compute.spirv, refl);
        if (handle == 0) {
            LOG.error("Failed to create SDL GPU compute pipeline for program {}: {}", program, SDLError.SDL_GetError());
            prog.failLink("Compute pipeline creation failed: " + SDLError.SDL_GetError());
            return;
        }
        prog.sdlComputePipeline = handle;
        prog.sdl(ShaderType.COMPUTE).source = cs.source();

        prog.linked = true;
        prog.infoLog = "";
    }

    private long createComputePipeline(int program, ByteBuffer spirv, StageReflection refl) {
        final ResourceCounts counts = refl.counts();
        final int[] localSize = SpirvPatcher.parseLocalSize(spirv);
        final CrossCompiled cc = crossCompile(spirv, GL43.GL_COMPUTE_SHADER);

        try (var stack = stackPush()) {
            final SDL_GPUComputePipelineCreateInfo ci = SDL_GPUComputePipelineCreateInfo.calloc(stack)
                .code(cc.code())
                .entrypoint(stack.ASCII(cc.entrypoint()))
                .format(cc.targetFormat())
                .num_samplers(counts.numSamplers())
                .num_readonly_storage_textures(refl.numReadonlyStorageTextures())
                .num_readonly_storage_buffers(refl.numReadonlyStorageBuffers())
                .num_readwrite_storage_textures(refl.numReadwriteStorageTextures())
                .num_readwrite_storage_buffers(refl.numReadwriteStorageBuffers())
                .num_uniform_buffers(counts.numUBOs())
                .threadcount_x(localSize[0]).threadcount_y(localSize[1]).threadcount_z(localSize[2]);

            LOG.debug("Creating SDL compute pipeline: program={} fmt=0x{} entry={} samplers={} ubos={} ssbo(ro/rw)={}/{} storTex(ro/rw)={}/{} localSize={}x{}x{}",
                program, Integer.toHexString(cc.targetFormat()), cc.entrypoint(),
                counts.numSamplers(), counts.numUBOs(),
                refl.numReadonlyStorageBuffers(), refl.numReadwriteStorageBuffers(),
                refl.numReadonlyStorageTextures(), refl.numReadwriteStorageTextures(),
                localSize[0], localSize[1], localSize[2]);

            return SDL_CreateGPUComputePipeline(device.getDevice(), ci);
        } finally {
            if (cc.ownsCode()) memFree(cc.code());
        }
    }

    public ComputeAliasVariant getOrBuildComputeAliasVariant(int program, ProgramObject prog, int[] imageBySampler, int samplers, int[] formatByImage, int images) {
        final ArrayList<ComputeAliasVariant> variants = prog.computeAliasVariants;
        for (int i = 0; i < variants.size(); i++) {
            final ComputeAliasVariant v = variants.get(i);
            if (v.matches(imageBySampler, samplers, formatByImage, images)) return v;
        }
        final ComputeAliasVariant built = new ComputeAliasVariant(imageBySampler, samplers, formatByImage, images);
        buildComputeAliasVariant(program, prog, built);
        variants.add(built);
        return built;
    }

    private void buildComputeAliasVariant(int program, ProgramObject prog, ComputeAliasVariant v) {
        final ComputeBindingMap base = prog.computeBindingMap;
        final List<ComputeSamplerAliasRewrite.Alias> aliases = new ArrayList<>();
        for (int i = 0; i < v.imageBySampler.length; i++) {
            final int j = v.imageBySampler[i];
            if (j < 0) continue;
            final String sampler = base.samplerNames()[i];
            final String format = StorageImageReads.formatQualifier(v.formatByImage[j]);
            if (format == null) {
                warnComputeAlias(program, base, i, "its texture's format 0x" + Integer.toHexString(v.formatByImage[j]) + " has no GLSL image format");
                return;
            }
            aliases.add(new ComputeSamplerAliasRewrite.Alias(sampler, base.rwStorageTextureNames()[j], format));
        }
        int first = 0;
        while (v.imageBySampler[first] < 0) first++;
        final String preprocessed = SpirvCompiler.preprocess(prog.sdl(ShaderType.COMPUTE).source, Shaderc.shaderc_compute_shader, "alias" + program, TRANSFORM_OPTIONS.compileOptions());
        if (preprocessed == null) {
            warnComputeAlias(program, base, first, "the compute source failed to preprocess");
            return;
        }
        final ComputeSamplerAliasRewrite.Result rewritten = ComputeSamplerAliasRewrite.rewrite(preprocessed, aliases);
        if (rewritten.source() == null) {
            final int failed = Arrays.asList(base.samplerNames()).indexOf(rewritten.sampler());
            warnComputeAlias(program, base, failed >= 0 ? failed : first, rewritten.reason());
            return;
        }
        if (SystemProperties.dumpShaders()) dumpPatched("computealias_" + program + "_" + prog.computeAliasVariants.size() + ".csh", rewritten.source(), "compute sampler alias variant", program);
        final SpirvCompiler.Result r = SpirvCompiler.compile(rewritten.source(), Shaderc.shaderc_compute_shader, "alias" + program, TRANSFORM_OPTIONS.compileOptions());
        if (r.spirv() == null) {
            warnComputeAlias(program, base, first, "the rewritten shader failed to compile: " + r.error());
            return;
        }
        try {
            final ComputeBindingMap map = aliasBindingMap(base, remapSpirvForComputeSDLGPU(r.spirv()), v.imageBySampler);
            if (map == null) {
                warnComputeAlias(program, base, first, "the rewritten shader binds resources other than the original minus its aliased samplers");
                return;
            }
            final long pipeline = createComputePipeline(program, r.spirv(), reflectStage(r.spirv(), ShaderType.COMPUTE));
            if (pipeline == 0) {
                warnComputeAlias(program, base, first, "its pipeline creation failed: " + SDLError.SDL_GetError());
                return;
            }
            v.pipeline = pipeline;
            v.bindingMap = map;
            LOG.debug("Compute program {} reads {} through the read-write images bound to the same textures", program, aliases);
        } finally {
            memFree(r.spirv());
        }
    }

    private static @Nullable ComputeBindingMap aliasBindingMap(ComputeBindingMap base, ComputeBindingMap compiled, int[] imageBySampler) {
        int aliased = 0;
        for (int j : imageBySampler) if (j >= 0) aliased++;
        final int[] samplerSlots = baseSlotsByName(base.samplerNames(), base.samplerGlSlots(), compiled.samplerNames(), imageBySampler);
        final int[] roSlots = baseSlotsByName(base.roStorageTextureNames(), base.roStorageTextureGlSlots(), compiled.roStorageTextureNames(), null);
        final int[] rwSlots = baseSlotsByName(base.rwStorageTextureNames(), base.rwStorageTextureGlSlots(), compiled.rwStorageTextureNames(), null);
        if (samplerSlots == null || roSlots == null || rwSlots == null
                || compiled.samplerNames().length != base.samplerNames().length - aliased
                || compiled.roStorageTextureNames().length != base.roStorageTextureNames().length
                || compiled.rwStorageTextureNames().length != base.rwStorageTextureNames().length
                || !Arrays.equals(compiled.roSsboGlSlots(), base.roSsboGlSlots())
                || !Arrays.equals(compiled.rwSsboGlSlots(), base.rwSsboGlSlots())
                || !Arrays.equals(compiled.uboIsDefaultBlock(), base.uboIsDefaultBlock())
                || !Arrays.equals(compiled.uboSizes(), base.uboSizes())) {
            return null;
        }
        for (int i = 0; i < base.uboGlSlots().length; i++) {
            if (!base.uboIsDefaultBlock()[i] && base.uboGlSlots()[i] != compiled.uboGlSlots()[i]) return null;
        }
        return new ComputeBindingMap(samplerSlots, roSlots, rwSlots, compiled.roSsboGlSlots(), compiled.rwSsboGlSlots(), compiled.uboGlSlots(),
            compiled.samplerNames(), compiled.roStorageTextureNames(), compiled.rwStorageTextureNames(), compiled.uboIsDefaultBlock(), compiled.uboSizes(),
            compiled.roStorageTextureFormats(), compiled.rwStorageTextureFormats(), compiled.roStorageTextureTargets(), compiled.rwStorageTextureTargets());
    }

    private static int @Nullable [] baseSlotsByName(String[] baseNames, int[] baseSlots, String[] names, int @Nullable [] excluded) {
        final int[] slots = new int[names.length];
        for (int i = 0; i < names.length; i++) {
            int k = 0;
            while (k < baseNames.length && !baseNames[k].equals(names[i])) k++;
            if (k == baseNames.length || excluded != null && excluded[k] >= 0) return null;
            slots[i] = baseSlots[k];
        }
        return slots;
    }

    private final LongOpenHashSet computeAliasWarned = new LongOpenHashSet();

    public void warnComputeAlias(int program, ComputeBindingMap map, int sampler, String reason) {
        if (!computeAliasWarned.add((long) program << 32 | sampler)) return;
        LOG.warn("Compute program {} samples '{}' from a texture it also binds as a read-write image; keeping the original shader, so Vulkan reads it in the wrong layout, because {}",
            program, map.samplerNames()[sampler], reason);
    }

    public @Nullable VertexVariant vertexVariant(int program, long key, List<UscaledRetype.Attrib> attribs) {
        final ProgramObject prog = objects.program(program);
        if (prog == null || !prog.linked || prog.sdl(ShaderType.VERTEX).source.isEmpty()) return null;
        VertexVariant variant = prog.vertexVariants.get(key);
        if (variant == null) {
            final Object2IntOpenHashMap<String> bindings = new Object2IntOpenHashMap<>(prog.attribLocationBindings);
            variant = new VertexVariant(() -> buildVertexVariant(program, prog, attribs, bindings));
            prog.vertexVariants.put(key, variant);
        }
        return variant;
    }

    private static ShaderDiskCache.Key variantKey(String vertexSource, List<UscaledRetype.Attrib> attribs, boolean positionChain) {
        final ShaderDiskCache.Key key = ShaderDiskCache.key("sdl-vertex-variant").str(SpirvCompiler.toolchainId()).str(StorePayloads.spvcId())
            .str(vertexSource).b(positionChain).i(attribs.size());
        for (UscaledRetype.Attrib a : attribs) {
            key.str(a.name()).i(a.location()).i(a.declVecSize()).i(a.boundVecSize()).i(a.signed() ? 1 : 0);
        }
        return key;
    }

    private long buildVertexVariant(int program, ProgramObject prog, List<UscaledRetype.Attrib> attribs, Object2IntOpenHashMap<String> bindings) {
        final boolean positionChain = stageStore.positionChain(GL20.GL_VERTEX_SHADER);
        final ShaderDiskCache.Key diskKey = ShaderDiskCache.isEnabled() ? variantKey(prog.sdl(ShaderType.VERTEX).source, attribs, positionChain) : null;
        final PrewarmCache.Stage<GraphicsBindingMap> cached = diskKey != null ? stageStore.loadVariant(diskKey) : null;
        final PrewarmCache.Stage<GraphicsBindingMap> stage = cached != null ? cached : compileVertexVariant(program, prog.sdl(ShaderType.VERTEX).source, attribs, diskKey, positionChain);
        if (stage == null) return 0L;

        final StageReflection refl = stage.reflection();
        if (!sameVaryingLayout(prog.vertex.reflection.outputs(), refl.outputs())) {
            LOG.error("Vertex attribute conversion: program {} variant changed VS output locations; the fragment stage is patched against the base layout. Falling back to normalized coercion.", program);
            return 0L;
        }
        final ByteBuffer spirv = ShaderCacheIO.toNative(stage.spirv());
        try {
            bindings.defaultReturnValue(-1);
            for (UscaledRetype.Attrib a : attribs) bindings.put(a.name() + UscaledRetype.SUFFIX, a.location());
            final int inputMask = SpirvPatcher.patchAttribLocations(spirv, refl, bindings, new int[ContextState.MAX_VERTEX_ATTRIBS], new int[ContextState.MAX_VERTEX_ATTRIBS], null, null);
            if (inputMask != prog.vertexInputMask) {
                LOG.error("Vertex attribute conversion: program {} variant resolved inputs to 0x{} but the program binds 0x{}; a renamed input landed on the wrong location. Falling back to normalized coercion.",
                    program, Integer.toHexString(inputMask), Integer.toHexString(prog.vertexInputMask));
                return 0L;
            }
            final long shader = createSDLShader(spirv, SDL_GPU_SHADERSTAGE_VERTEX, prog.vertex.resources.numSamplers(), prog.vertex.resources.numUBOs(), prog.vertex.resources.numStorageBuffers(), prog.vertex.resources.numStorageTextures());
            if (shader == 0) {
                LOG.error("Vertex attribute conversion: program {} variant shader creation failed: {}", program, SDLError.SDL_GetError());
                return 0L;
            }
            LOG.info("Vertex attribute conversion: program {} converted {}", program, attribs);
            if (SystemProperties.dumpShaders()) dumpPatched("variant_" + program + ".vsh", stage.source(), "vertex attribute conversion variant", program);
            return shader;
        } finally {
            memFree(spirv);
        }
    }

    private PrewarmCache.Stage<GraphicsBindingMap> compileVertexVariant(int program, String vertexSource, List<UscaledRetype.Attrib> attribs, ShaderDiskCache.Key diskKey, boolean positionChain) {
        final String preprocessed = SpirvCompiler.preprocess(vertexSource, Shaderc.shaderc_vertex_shader, "variant" + program, TRANSFORM_OPTIONS.compileOptions());
        if (preprocessed == null) {
            LOG.warn("Vertex attribute conversion: program {} preprocessing failed; falling back to normalized coercion, values will be scaled", program);
            return null;
        }
        final String src = UscaledRetype.retype(preprocessed, attribs);
        if (src == null) {
            LOG.warn("Vertex attribute conversion: program {} source rewrite failed for {}; falling back to normalized coercion, values will be scaled", program, attribs);
            return null;
        }
        final SpirvCompiler.Result r = PrecisePositionChain.chainPosition(SpirvCompiler.compile(src, Shaderc.shaderc_vertex_shader, "variant" + program, TRANSFORM_OPTIONS.compileOptions()), positionChain);
        if (r.spirv() == null) {
            LOG.warn("Vertex attribute conversion: program {} variant failed to compile ({}); falling back to normalized coercion, values will be scaled", program, r.error());
            return null;
        }
        try {
            remapSpirvForSDLGPU(r.spirv(), GL20.GL_VERTEX_SHADER);
            final StageReflection refl = reflectStage(r.spirv(), ShaderType.VERTEX);
            final byte[] heap = ShaderCacheIO.toHeap(r.spirv());
            if (diskKey != null && refl != StageReflection.EMPTY) {
                stageStore.save(diskKey, heap, refl, GraphicsBindingMap.EMPTY, null, null, src);
            }
            return new PrewarmCache.Stage<>(heap, refl, GraphicsBindingMap.EMPTY, Set.of(), Map.of(), src);
        } finally {
            memFree(r.spirv());
        }
    }

    public LogicOpVariant getOrBuildLogicOpVariant(int program, long key) {
        final ProgramObject prog = objects.program(program);
        if (prog == null || !prog.linked || prog.sdl(ShaderType.FRAGMENT).source.isEmpty()) {
            throw new IllegalStateException("glLogicOp variant: program " + program + " is not a linked graphics program");
        }
        final LogicOpVariant hit = prog.logicOpVariants.get(key);
        if (hit != null) return hit;
        final LogicOpVariant built = buildLogicOpVariant(program, prog, key);
        prog.logicOpVariants.put(key, built);
        return built;
    }

    private LogicOpVariant buildLogicOpVariant(int program, ProgramObject prog, long key) {
        final String preprocessed = SpirvCompiler.preprocess(prog.sdl(ShaderType.FRAGMENT).source, Shaderc.shaderc_fragment_shader, "logicop" + program, TRANSFORM_OPTIONS.compileOptions());
        if (preprocessed == null) throw new IllegalStateException("glLogicOp variant: program " + program + " fragment preprocessing failed");
        final String src = LogicOpLowering.lower(preprocessed, key, program);
        if (SystemProperties.dumpShaders()) dumpPatched("logicop_" + program + "_" + Long.toHexString(key) + ".fsh", src, "glLogicOp variant", program);
        final SpirvCompiler.Result r = SpirvCompiler.compile(src, Shaderc.shaderc_fragment_shader, "logicop" + program, TRANSFORM_OPTIONS.compileOptions());
        if (r.spirv() == null) throw new IllegalStateException("glLogicOp variant: program " + program + " failed to compile: " + r.error());
        try {
            final GraphicsBindingMap bindingMap = remapSpirvForSDLGPU(r.spirv(), GL20.GL_FRAGMENT_SHADER);
            final StageReflection refl = reflectStage(r.spirv(), ShaderType.FRAGMENT);
            final ResourceCounts base = prog.fragment.resources;
            final ResourceCounts counts = refl.counts();
            if (counts.numUBOs() != base.numUBOs() || counts.numStorageBuffers() != base.numStorageBuffers() || counts.numStorageTextures() != base.numStorageTextures()
                    || !Arrays.equals(bindingMap.roStorageTextureGlSlots(), prog.sdl(ShaderType.FRAGMENT).bindingMap.roStorageTextureGlSlots())
                    || !Arrays.equals(bindingMap.roSsboGlSlots(), prog.sdl(ShaderType.FRAGMENT).bindingMap.roSsboGlSlots())) {
                throw new IllegalStateException("glLogicOp variant: program " + program + " variant resources " + counts + " differ from base " + base);
            }
            final List<String> names = refl.samplerNames();
            final List<String> baseNames = prog.fragment.samplerNames;
            final int extra = names.size() - baseNames.size();
            if (extra < 0 || !names.subList(0, baseNames.size()).equals(baseNames)) {
                throw new IllegalStateException("glLogicOp variant: program " + program + " sampler order " + names + " does not extend base " + baseNames);
            }
            final byte[] dstLocation = new byte[extra];
            int prev = -1;
            for (int i = 0; i < extra; i++) {
                final String name = names.get(baseNames.size() + i);
                if (!name.startsWith(LogicOpLowering.DST_SAMPLER_PREFIX)) {
                    throw new IllegalStateException("glLogicOp variant: program " + program + " unexpected appended sampler " + name);
                }
                final int loc = Integer.parseInt(name.substring(LogicOpLowering.DST_SAMPLER_PREFIX.length()));
                if (loc <= prev || LogicOpKey.classAt(key, loc) == 0) {
                    throw new IllegalStateException("glLogicOp variant: program " + program + " appended samplers " + names.subList(baseNames.size(), names.size()) + " are not in location order");
                }
                prev = loc;
                dstLocation[i] = (byte) loc;
            }
            SpirvPatcher.applyVaryingMatch(r.spirv(), prog.vertex.reflection, refl);
            final long shader = createSDLShader(r.spirv(), SDL_GPU_SHADERSTAGE_FRAGMENT, counts.numSamplers(), counts.numUBOs(), counts.numStorageBuffers(), counts.numStorageTextures());
            if (shader == 0) throw new IllegalStateException("glLogicOp variant: program " + program + " shader creation failed: " + SDLError.SDL_GetError());
            final LogicOpVariant v = new LogicOpVariant();
            v.sdlShader = shader;
            v.numSamplers = names.size();
            v.baseSamplers = baseNames.size();
            v.dstLocation = dstLocation;
            return v;
        } finally {
            memFree(r.spirv());
        }
    }

    private static void dumpPatched(String fileName, String src, String what, int program) {
        try {
            final Path dir = Path.of("patched_shaders");
            Files.createDirectories(dir);
            Files.writeString(dir.resolve(fileName), src);
        } catch (IOException e) {
            LOG.warn("Failed to dump {} for program {}: {}", what, program, e.toString());
        }
    }

    private static boolean linkDumpDirCleared;

    private static void dumpLinkedSource(int program, String vertexSrc, String fragmentSrc) {
        final Path dir = SystemProperties.shaderDumpDir("link");
        if (dir == null) return;
        try {
            Files.createDirectories(dir);
            if (!linkDumpDirCleared) {
                linkDumpDirCleared = true;
                try (var entries = Files.list(dir)) {
                    for (Path p : entries.toList()) Files.deleteIfExists(p);
                }
            }
            Files.writeString(dir.resolve("prog" + program + "_vs.glsl"), vertexSrc);
            Files.writeString(dir.resolve("prog" + program + "_fs.glsl"), fragmentSrc);
        } catch (IOException e) {
            LOG.warn("Failed to dump linked source for program {}: {}", program, e.toString());
        }
    }

    private static boolean sameVaryingLayout(List<StageVariable> base, List<StageVariable> variant) {
        if (base.size() != variant.size()) return false;
        for (StageVariable b : base) {
            boolean matched = false;
            for (StageVariable v : variant) {
                if (b.name().equals(v.name())) {
                    if (b.location() != v.location()) return false;
                    matched = true;
                    break;
                }
            }
            if (!matched) return false;
        }
        return true;
    }

    private void releaseProgramGpuResources(ProgramObject prog) {
        if (shaderReleaseListener != null && prog.hasSdlShaders()) shaderReleaseListener.accept(prog);
        final long dev = device.getDevice();
        for (VertexVariant v : prog.vertexVariants.values()) {
            if (v.sdlShader != 0) SDL_ReleaseGPUShader(dev, v.sdlShader);
        }
        prog.vertexVariants.clear();
        for (LogicOpVariant v : prog.logicOpVariants.values()) {
            if (v.sdlShader != 0) SDL_ReleaseGPUShader(dev, v.sdlShader);
        }
        prog.logicOpVariants.clear();
        for (ComputeAliasVariant v : prog.computeAliasVariants) {
            if (v.pipeline != 0) SDL_ReleaseGPUComputePipeline(dev, v.pipeline);
        }
        prog.computeAliasVariants.clear();
        for (SdlStage sdl : prog.sdlStages) {
            if (sdl.sdlShader != 0) {
                SDL_ReleaseGPUShader(dev, sdl.sdlShader);
                sdl.sdlShader = 0;
            }
        }
        if (prog.sdlComputePipeline != 0) { SDL_ReleaseGPUComputePipeline(dev, prog.sdlComputePipeline); prog.sdlComputePipeline = 0; }
        for (StageProgram stage : prog.stages) {
            if (stage.spirv != null) {
                memFree(stage.spirv);
                stage.spirv = null;
            }
            stage.reset();
        }
        if (uniformReleaseListener != null) uniformReleaseListener.accept(prog);
    }

    public void deleteProgram(int program, boolean current) {
        releaseRemoved(objects.deleteProgram(program, current));
    }

    public void programNoLongerCurrent(int program) {
        releaseRemoved(objects.programNoLongerCurrent(program));
    }

    private void releaseRemoved(@Nullable ProgramObject prog) {
        if (prog != null) releaseProgramGpuResources(prog);
    }

    public String getProgramInfoLog(int program) {
        final ProgramObject prog = objects.program(program);
        return prog != null ? prog.infoLog : "";
    }

    public ProgramObject getProgram(int program) {
        return objects.program(program);
    }

    public long createSDLShader(ByteBuffer spirv, int stage, int numSamplers, int numUniformBuffers, int numStorageBuffers, int numStorageTextures) {
        final CrossCompiled cc = crossCompile(spirv, glShaderTypeForSdlStage(stage));
        try (var stack = stackPush()) {
            final SDL_GPUShaderCreateInfo ci = SDL_GPUShaderCreateInfo.calloc(stack)
                .code(cc.code())
                .entrypoint(stack.ASCII(cc.entrypoint()))
                .format(cc.targetFormat())
                .stage(stage)
                .num_samplers(numSamplers)
                .num_uniform_buffers(numUniformBuffers)
                .num_storage_buffers(numStorageBuffers)
                .num_storage_textures(numStorageTextures);

            LOG.debug("Creating SDL shader: stage={} samplers={} ubos={} ssbos={} storTex={} fmt=0x{} entry={} code=[pos={} lim={} rem={}]",
                stage, numSamplers, numUniformBuffers, numStorageBuffers, numStorageTextures,
                Integer.toHexString(cc.targetFormat()), cc.entrypoint(),
                cc.code().position(), cc.code().limit(), cc.code().remaining());

            final long handle = SDL_CreateGPUShader(device.getDevice(), ci);
            if (handle == 0) {
                LOG.error("Failed to create SDL GPU shader: {}", SDLError.SDL_GetError());
            }
            return handle;
        } finally {
            if (cc.ownsCode()) memFree(cc.code());
        }
    }

    private record CrossCompiled(int targetFormat, ByteBuffer code, String entrypoint, boolean ownsCode) {}

    private CrossCompiled crossCompile(ByteBuffer spirv, int glShaderType) {
        if (device.supportsSpirv()) {
            return new CrossCompiled(SDL_GPU_SHADERFORMAT_SPIRV, spirv, "main", false);
        }
        if (device.supportsMsl()) {
            final CrossCompileCache.Output out = MslCrossCompile.compile(spirv, glShaderType, device.metalTextureAtomics());
            return new CrossCompiled(SDL_GPU_SHADERFORMAT_MSL, out.code(), out.entrypoint(), true);
        }
        if (device.supportsDxbc()) {
            final CrossCompileCache.Output out = DxbcCrossCompile.compile(spirv, glShaderType);
            return new CrossCompiled(SDL_GPU_SHADERFORMAT_DXBC, out.code(), out.entrypoint(), true);
        }
        if (device.supportsDxil()) {
            throw new UnsupportedOperationException("SPIR-V -> DXIL cross-compilation not yet implemented");
        }
        throw new RuntimeException("No supported shader format available");
    }

    private static int glShaderTypeForSdlStage(int sdlStage) {
        if (sdlStage == SDL_GPU_SHADERSTAGE_VERTEX) return GL20.GL_VERTEX_SHADER;
        if (sdlStage == SDL_GPU_SHADERSTAGE_FRAGMENT) return GL20.GL_FRAGMENT_SHADER;
        throw new IllegalArgumentException("Unsupported SDL_GPU shader stage: " + sdlStage);
    }

    public int getUniformLocation(int program, String name) {
        final ProgramObject prog = objects.program(program);
        if (prog == null || !prog.linked) return -1;
        final int exact = prog.nameToLocation.getInt(name);
        if (exact != -1) return exact;
        final int index = UniformNames.arrayIndex(name);
        if (index < 0) return -1;
        final int base = prog.nameToLocation.getInt(name.substring(0, name.lastIndexOf('[')));
        if (base < 0 || base >= prog.uniformSlotCount || index >= prog.arrayLenBySlot[base]) return -1;
        return base + index;
    }

    /**
     * Remap SPIR-V descriptor set/binding numbers to match SDL GPU's expected layout.
     */
    public static GraphicsBindingMap remapSpirvForSDLGPU(ByteBuffer spirv, int shaderType) {
        final boolean isVertex = (shaderType == GL20.GL_VERTEX_SHADER);
        final boolean isFragment = (shaderType == GL20.GL_FRAGMENT_SHADER);
        if (!isVertex && !isFragment) return GraphicsBindingMap.EMPTY;
        return SpirvPatcher.remap(spirv, GRAPHICS_POLICY, shaderType);
    }

    private static final class GraphicsBindingPolicy implements BindingPolicy<GraphicsBindingMap> {
        @Override
        public BindingAssignment<GraphicsBindingMap> assign(long compiler, long resources, MemoryStack stack, int shaderType) {
            final boolean isVertex = (shaderType == GL20.GL_VERTEX_SHADER);
            final int resourceSet = isVertex ? 0 : 2;
            final int uboSet = isVertex ? 1 : 3;

            final Int2IntOpenHashMap idToNewSet = new Int2IntOpenHashMap();
            final Int2IntOpenHashMap idToNewBinding = new Int2IntOpenHashMap();
            final IntArrayList roStorageTextureGlSlots = new IntArrayList();
            final IntArrayList rwStorageTextureGlSlots = new IntArrayList();
            final IntArrayList roSsboGlSlots = new IntArrayList();

            int n = 0;
            n = collectResourceIds(resources, compiler, Spvc.SPVC_RESOURCE_TYPE_SAMPLED_IMAGE,    idToNewSet, idToNewBinding, resourceSet, n, stack);
            n = collectGraphicsStorageImages(resources, compiler, idToNewSet, idToNewBinding, resourceSet, n, roStorageTextureGlSlots, rwStorageTextureGlSlots, stack);
            n = collectComputeBindings(resources, compiler, Spvc.SPVC_RESOURCE_TYPE_STORAGE_BUFFER, idToNewSet, idToNewBinding, roSsboGlSlots, resourceSet, n, stack);
            final int[] externalUbo = collectGraphicsUbos(resources, compiler, idToNewSet, idToNewBinding, uboSet, stack);
            warnOnSeparateSamplers(resources, stack, isVertex ? "vertex" : "fragment");

            if (idToNewSet.isEmpty()) return new BindingAssignment<>(idToNewSet, idToNewBinding, GraphicsBindingMap.EMPTY);
            LOG.debug("Remapped {} SPIR-V resources for {} shader (resourceSet={}, uboSet={})", idToNewSet.size(), isVertex ? "vertex" : "fragment", resourceSet, uboSet);
            return new BindingAssignment<>(idToNewSet, idToNewBinding,
                new GraphicsBindingMap(roStorageTextureGlSlots.toIntArray(), rwStorageTextureGlSlots.toIntArray(), roSsboGlSlots.toIntArray(), externalUbo[0], externalUbo[1]));
        }

        @Override
        public GraphicsBindingMap emptyMap() {
            return GraphicsBindingMap.EMPTY;
        }
    }

    private static void warnOnSeparateSamplers(long resources, MemoryStack stack, String stage) {
        if (SpirvReflector.countResources(resources, Spvc.SPVC_RESOURCE_TYPE_SEPARATE_SAMPLERS, stack) > 0) warnSeparateSampler(stage);
    }

    static void warnSeparateSampler(String stage) {
        if (separateSamplerWarned.compareAndSet(false, true)) {
            LOG.error("{} shader declares a separate sampler; SDL_GPU cannot bind one and its descriptor will be left unremapped", stage);
        }
    }

    private static final AtomicBoolean separateSamplerWarned = new AtomicBoolean();

    private static int collectGraphicsStorageImages(long resources, long compiler, Int2IntOpenHashMap idToNewSet, Int2IntOpenHashMap idToNewBinding, int targetSet, int nextBinding, IntArrayList roOut, IntArrayList rwOut, MemoryStack stack) {
        final int[] next = { nextBinding };
        SpirvReflector.forEachResource(resources, Spvc.SPVC_RESOURCE_TYPE_SEPARATE_IMAGE, stack, (j, res) -> {
            final int spvId = res.id();
            roOut.add(Spvc.spvc_compiler_get_decoration(compiler, spvId, Spv.SpvDecorationBinding));
            idToNewSet.put(spvId, targetSet);
            idToNewBinding.put(spvId, next[0]++);
        });
        SpirvReflector.forEachResource(resources, Spvc.SPVC_RESOURCE_TYPE_STORAGE_IMAGE, stack, (j, res) -> {
            final int spvId = res.id();
            final int oldBinding = Spvc.spvc_compiler_get_decoration(compiler, spvId, Spv.SpvDecorationBinding);
            idToNewSet.put(spvId, targetSet);
            idToNewBinding.put(spvId, next[0]++);
            if (Spvc.spvc_compiler_has_decoration(compiler, spvId, Spv.SpvDecorationNonWritable)) {
                roOut.add(oldBinding);
            } else {
                rwOut.add(oldBinding);
            }
        });
        return next[0];
    }

    public static ComputeBindingMap remapSpirvForComputeSDLGPU(ByteBuffer spirv) {
        return SpirvPatcher.remap(spirv, COMPUTE_POLICY, GL43.GL_COMPUTE_SHADER);
    }

    private static final class ComputeBindingPolicy implements BindingPolicy<ComputeBindingMap> {
        @Override
        public BindingAssignment<ComputeBindingMap> assign(long compiler, long resources, MemoryStack stack, int glShaderType) {
            final Int2IntOpenHashMap idToNewSet = new Int2IntOpenHashMap();
            final Int2IntOpenHashMap idToNewBinding = new Int2IntOpenHashMap();
            final IntArrayList samplerSlots = new IntArrayList();
            final IntArrayList roTexSlots = new IntArrayList();
            final IntArrayList rwTexSlots = new IntArrayList();
            final IntArrayList roBufSlots = new IntArrayList();
            final IntArrayList rwBufSlots = new IntArrayList();
            final IntArrayList uboSlots = new IntArrayList();

            final List<String> samplerNames = new ArrayList<>();
            final List<String> roTexNames = new ArrayList<>();
            final List<String> rwTexNames = new ArrayList<>();
            final BooleanArrayList uboDefault = new BooleanArrayList();
            final IntArrayList uboSizes = new IntArrayList();
            final IntArrayList roTexFormats = new IntArrayList();
            final IntArrayList rwTexFormats = new IntArrayList();
            final IntArrayList roTexTargets = new IntArrayList();
            final IntArrayList rwTexTargets = new IntArrayList();

            final StorageSplitOut roTex = new StorageSplitOut(roTexSlots, roTexNames, roTexFormats, roTexTargets);
            final StorageSplitOut rwTex = new StorageSplitOut(rwTexSlots, rwTexNames, rwTexFormats, rwTexTargets);

            int s0 = 0, s1 = 0;
            s0 = collectComputeBindings(resources, compiler, Spvc.SPVC_RESOURCE_TYPE_SAMPLED_IMAGE,  idToNewSet, idToNewBinding, samplerSlots, 0, s0, stack, samplerNames);
            final int[] sepSplit = collectComputeStorageSplit(resources, compiler, Spvc.SPVC_RESOURCE_TYPE_SEPARATE_IMAGE, idToNewSet, idToNewBinding, roTex, rwTex, s0, s1, stack, (c, id, st) -> true);
            s0 = sepSplit[0]; s1 = sepSplit[1];
            final int[] imgSplit = collectComputeStorageSplit(resources, compiler, Spvc.SPVC_RESOURCE_TYPE_STORAGE_IMAGE, idToNewSet, idToNewBinding, roTex, rwTex, s0, s1, stack, (c, id, st) -> Spvc.spvc_compiler_has_decoration(c, id, Spv.SpvDecorationNonWritable));
            s0 = imgSplit[0]; s1 = imgSplit[1];
            final int[] bufSplit = collectComputeStorageSplit(resources, compiler, Spvc.SPVC_RESOURCE_TYPE_STORAGE_BUFFER, idToNewSet, idToNewBinding, StorageSplitOut.slotsOnly(roBufSlots), StorageSplitOut.slotsOnly(rwBufSlots), s0, s1, stack, SpirvReflector::isStorageBufferReadOnly);
            s0 = bufSplit[0]; s1 = bufSplit[1];
            collectComputeUbos(resources, compiler, idToNewSet, idToNewBinding, uboSlots, uboDefault, uboSizes, stack);
            warnOnSeparateSamplers(resources, stack, "compute");

            return new BindingAssignment<>(idToNewSet, idToNewBinding, new ComputeBindingMap(
                samplerSlots.toIntArray(),
                roTexSlots.toIntArray(),
                rwTexSlots.toIntArray(),
                roBufSlots.toIntArray(),
                rwBufSlots.toIntArray(),
                uboSlots.toIntArray(),
                samplerNames.toArray(new String[0]),
                roTexNames.toArray(new String[0]),
                rwTexNames.toArray(new String[0]),
                uboDefault.toBooleanArray(),
                uboSizes.toIntArray(),
                roTexFormats.toIntArray(),
                rwTexFormats.toIntArray(),
                roTexTargets.toIntArray(),
                rwTexTargets.toIntArray()));
        }

        @Override
        public ComputeBindingMap emptyMap() {
            return ComputeBindingMap.EMPTY;
        }
    }

    private static boolean isDefaultUniformBlock(long compiler, SpvcReflectedResource res) {
        final String resName = res.nameString();
        final String typeName = Spvc.spvc_compiler_get_name(compiler, res.base_type_id());
        return (resName != null && resName.endsWith("DefaultUniformBlock")) || (typeName != null && typeName.endsWith("DefaultUniformBlock"));
    }

    private static int declaredStructSize(long compiler, SpvcReflectedResource res, PointerBuffer pSize) {
        final long typeHandle = Spvc.spvc_compiler_get_type_handle(compiler, res.base_type_id());
        return Spvc.spvc_compiler_get_declared_struct_size(compiler, typeHandle, pSize) == Spvc.SPVC_SUCCESS ? (int) pSize.get(0) : 0;
    }

    /** Loose uniforms go to DEFAULT_UBO_BINDING, where they are reflected, and named blocks follow. Returns the slot and size of the first named block. */
    private static int[] collectGraphicsUbos(long resources, long compiler, Int2IntOpenHashMap idToNewSet, Int2IntOpenHashMap idToNewBinding, int uboSet, MemoryStack stack) {
        final int[] external = { -1, 0 };
        final int[] next = { DEFAULT_UBO_BINDING };
        final PointerBuffer pSize = stack.pointers(0);
        for (boolean loose : new boolean[] { true, false }) {
            SpirvReflector.forEachResource(resources, Spvc.SPVC_RESOURCE_TYPE_UNIFORM_BUFFER, stack, (j, res) -> {
                if (isDefaultUniformBlock(compiler, res) != loose) return;
                final int slot = next[0]++;
                idToNewSet.put(res.id(), uboSet);
                idToNewBinding.put(res.id(), slot);
                if (loose || external[0] >= 0) return;
                external[0] = slot;
                external[1] = declaredStructSize(compiler, res, pSize);
            });
        }
        return external;
    }

    private static void collectComputeUbos(long resources, long compiler, Int2IntOpenHashMap idToNewSet, Int2IntOpenHashMap idToNewBinding, IntArrayList glSlotsOut, BooleanArrayList isDefaultOut, IntArrayList sizesOut, MemoryStack stack) {
        final int[] next = { 0 };
        final PointerBuffer pSize = stack.pointers(0);
        SpirvReflector.forEachResource(resources, Spvc.SPVC_RESOURCE_TYPE_UNIFORM_BUFFER, stack, (j, res) -> {
            final int spvId = res.id();
            final int oldBinding = Spvc.spvc_compiler_get_decoration(compiler, spvId, Spv.SpvDecorationBinding);
            idToNewSet.put(spvId, 2);
            idToNewBinding.put(spvId, next[0]++);
            glSlotsOut.add(oldBinding);
            isDefaultOut.add(isDefaultUniformBlock(compiler, res));
            sizesOut.add(declaredStructSize(compiler, res, pSize));
        });
    }

    @FunctionalInterface
    private interface ReadOnlyClassifier { boolean isReadOnly(long compiler, int spvId, MemoryStack stack); }

    private static int collectComputeBindings(long resources, long compiler, int resourceType, Int2IntOpenHashMap idToNewSet, Int2IntOpenHashMap idToNewBinding, IntArrayList glSlotsOut, int targetSet, int nextBinding, MemoryStack stack) {
        return collectComputeBindings(resources, compiler, resourceType, idToNewSet, idToNewBinding, glSlotsOut, targetSet, nextBinding, stack, null);
    }

    private static int collectComputeBindings(long resources, long compiler, int resourceType, Int2IntOpenHashMap idToNewSet, Int2IntOpenHashMap idToNewBinding, IntArrayList glSlotsOut, int targetSet, int nextBinding, MemoryStack stack, List<String> namesOut) {
        final int[] next = { nextBinding };
        SpirvReflector.forEachResource(resources, resourceType, stack, (j, res) -> {
            final int spvId = res.id();
            final int oldBinding = Spvc.spvc_compiler_get_decoration(compiler, spvId, Spv.SpvDecorationBinding);
            idToNewSet.put(spvId, targetSet);
            idToNewBinding.put(spvId, next[0]++);
            glSlotsOut.add(oldBinding);
            if (namesOut != null) namesOut.add(res.nameString());
        });
        return next[0];
    }

    private static boolean validateComputeBindingMap(ComputeBindingMap map, int program, List<String> bufferTextures) {
        final int maxIndexed = ContextState.MAX_INDEXED_BUFFERS;
        return checkRoSsboSlots(map.roSsboGlSlots(), maxIndexed, bufferTextures, program)
            && checkSlots(map.rwSsboGlSlots(), maxIndexed, "readwrite SSBO", program)
            && checkSlots(map.uboGlSlots(), maxIndexed, "UBO", program);
    }

    private static boolean checkRoSsboSlots(int[] slots, int maxIndexed, List<String> bufferTextures, int program) {
        for (int s : slots) {
            final int k = s - GlslVulkanPreprocess.TBO_SLOT_BASE;
            if (s >= 0 && s < maxIndexed || k >= 0 && k < Math.min(bufferTextures.size(), ContextState.MAX_STORAGE_BUFFERS_PER_STAGE) && !bufferTextures.get(k).isEmpty()) continue;
            LOG.error("Compute program {}: readonly SSBO layout(binding={}) is neither an indexed binding [0,{}) nor a buffer texture; rejecting link", program, s, maxIndexed);
            return false;
        }
        return true;
    }

    private static boolean checkSlots(int[] slots, int max, String kind, int program) {
        for (int s : slots) {
            if (s < 0 || s >= max) {
                LOG.error("Compute program {}: {} layout(binding={}) is out of range [0,{}); rejecting link", program, kind, s, max);
                return false;
            }
        }
        return true;
    }

    private record StorageSplitOut(IntArrayList glSlots, List<String> names, IntArrayList glFormats, IntArrayList glTargets) {
        static StorageSplitOut slotsOnly(IntArrayList glSlots) {
            return new StorageSplitOut(glSlots, null, null, null);
        }

        void add(long compiler, SpvcReflectedResource res, int oldBinding) {
            glSlots.add(oldBinding);
            if (names == null) return;
            names.add(res.nameString());
            final long imageType = Spvc.spvc_compiler_get_type_handle(compiler, res.base_type_id());
            int glFormat = SpvImageFormatMap.glInternalFormat(Spvc.spvc_type_get_image_storage_format(imageType));
            if (glFormat == 0) {
                final long sampled = Spvc.spvc_compiler_get_type_handle(compiler, Spvc.spvc_type_get_image_sampled_type(imageType));
                glFormat = SpvImageFormatMap.glFormatForSampledType(Spvc.spvc_type_get_basetype(sampled));
            }
            glFormats.add(glFormat);
            glTargets.add(SpvImageFormatMap.glTextureTarget(
                Spvc.spvc_type_get_image_dimension(imageType), Spvc.spvc_type_get_image_arrayed(imageType)));
        }
    }

    private static int[] collectComputeStorageSplit(long resources, long compiler, int resourceType, Int2IntOpenHashMap idToNewSet, Int2IntOpenHashMap idToNewBinding, StorageSplitOut ro, StorageSplitOut rw, int set0Binding, int set1Binding, MemoryStack stack, ReadOnlyClassifier classifier) {
        final int[] split = { set0Binding, set1Binding };
        SpirvReflector.forEachResource(resources, resourceType, stack, (j, res) -> {
            final int spvId = res.id();
            final int oldBinding = Spvc.spvc_compiler_get_decoration(compiler, spvId, Spv.SpvDecorationBinding);
            if (classifier.isReadOnly(compiler, spvId, stack)) {
                idToNewSet.put(spvId, 0);
                idToNewBinding.put(spvId, split[0]++);
                ro.add(compiler, res, oldBinding);
            } else {
                idToNewSet.put(spvId, 1);
                idToNewBinding.put(spvId, split[1]++);
                rw.add(compiler, res, oldBinding);
            }
        });
        return split;
    }

    private static int collectResourceIds(long resources, long compiler, int resourceType, Int2IntOpenHashMap idToNewSet, Int2IntOpenHashMap idToNewBinding, int targetSet, int nextBinding, MemoryStack stack) {
        final PointerBuffer pList = stack.pointers(0);
        final PointerBuffer pCount = stack.pointers(0);
        if (Spvc.spvc_resources_get_resource_list_for_type(resources, resourceType, pList, pCount) != Spvc.SPVC_SUCCESS) return nextBinding;
        final int count = (int) pCount.get(0);
        if (count == 0) return nextBinding;
        final SpvcReflectedResource.Buffer list = SpvcReflectedResource.create(pList.get(0), count);
        int next = nextBinding;
        for (int j = 0; j < count; j++) {
            final int spvId = list.get(j).id();
            idToNewSet.put(spvId, targetSet);
            idToNewBinding.put(spvId, next++);
        }
        return next;
    }

    public void shutdown() {
        objects.releaseAll(this::releaseProgramGpuResources);
    }

    public record ComputeBindingMap(
        int[] samplerGlSlots,
        int[] roStorageTextureGlSlots,
        int[] rwStorageTextureGlSlots,
        int[] roSsboGlSlots,
        int[] rwSsboGlSlots,
        int[] uboGlSlots,
        String[] samplerNames,
        String[] roStorageTextureNames,
        String[] rwStorageTextureNames,
        boolean[] uboIsDefaultBlock,
        int[] uboSizes,
        int[] roStorageTextureFormats,
        int[] rwStorageTextureFormats,
        int[] roStorageTextureTargets,
        int[] rwStorageTextureTargets
    ) {
        public static final ComputeBindingMap EMPTY = new ComputeBindingMap(
            new int[0], new int[0], new int[0], new int[0], new int[0], new int[0],
            new String[0], new String[0], new String[0],
            new boolean[0], new int[0],
            new int[0], new int[0], new int[0], new int[0]);
    }

    public record GraphicsBindingMap(int[] roStorageTextureGlSlots, int[] rwStorageTextureGlSlots, int[] roSsboGlSlots, int externalUboSlot, int externalUboSize) {
        public static final GraphicsBindingMap EMPTY = new GraphicsBindingMap(new int[0], new int[0], new int[0], -1, 0);
    }

    public static StageReflection reflectStage(ByteBuffer spirv, ShaderType type) {
        return SpirvReflector.reflectStage(spirv, type, DEFAULT_UBO_BINDING);
    }

    public static final class VertexVariant {
        private @Nullable LongSupplier build;
        private long sdlShader;

        public VertexVariant(LongSupplier build) {
            this.build = build;
        }

        public synchronized long sdlShader() {
            if (build == null) return sdlShader;
            final LongSupplier once = build;
            build = null;
            Tracy.beginCpuZone(Z_SDL_VERTEX_VARIANT);
            try {
                sdlShader = once.getAsLong();
            } finally {
                Tracy.endZone();
            }
            return sdlShader;
        }
    }

    public static final class ComputeAliasVariant {
        public final int[] imageBySampler;
        public final int[] formatByImage;
        public long pipeline;
        public ComputeBindingMap bindingMap = ComputeBindingMap.EMPTY;

        ComputeAliasVariant(int[] imageBySampler, int samplers, int[] formatByImage, int images) {
            this.imageBySampler = Arrays.copyOf(imageBySampler, samplers);
            this.formatByImage = Arrays.copyOf(formatByImage, images);
        }

        boolean matches(int[] imageBySampler, int samplers, int[] formatByImage, int images) {
            return Arrays.equals(this.imageBySampler, 0, this.imageBySampler.length, imageBySampler, 0, samplers)
                && Arrays.equals(this.formatByImage, 0, this.formatByImage.length, formatByImage, 0, images);
        }
    }

    public static final class SdlStage {
        public GraphicsBindingMap bindingMap = GraphicsBindingMap.EMPTY;
        public String source = "";
        public long sdlShader;
        public int[] samplerUnits = LinkedProgram.EMPTY_UNITS;
        public int[] movedSamplerUnits = LinkedProgram.EMPTY_UNITS;
        public int[] imageUnits = LinkedProgram.EMPTY_UNITS;
        public int[] bufferTextureComponentSlots = LinkedProgram.EMPTY_UNITS;
    }

    public record UniformEntry(String name, int glType, int arrayLen) {}

    public static final class ProgramObject extends LinkedProgram {
        public List<UniformEntry> uniformEntries;
        public final ArrayList<ComputeAliasVariant> computeAliasVariants = new ArrayList<>();
        public ComputeBindingMap computeBindingMap = ComputeBindingMap.EMPTY;
        public final SdlStage[] sdlStages = new SdlStage[ShaderType.values().length];
        public int externalUboBinding = -1;
        public int maxFragOutputLocation = -1;
        public final Long2ObjectOpenHashMap<VertexVariant> vertexVariants = new Long2ObjectOpenHashMap<>();
        public final Long2ObjectOpenHashMap<LogicOpVariant> logicOpVariants = new Long2ObjectOpenHashMap<>();
        public final Object2IntOpenHashMap<String> samplerTextureUnits = newLocMap();

        public boolean samplerUnitsDirty = true;
        public int samplerUnitsGeneration;
        public int vertexInputSetId;
        public long serial;
        public long sdlComputePipeline;
        public VertexWriteReplayer.Replay vertexWriteReplay;
        public long lastComputeCb;
        public long lastComputeFrame;
        public long[] lastComputeUboHash;

        public ProgramObject() {
            super(ContextState.MAX_VERTEX_ATTRIBS);
            for (int i = 0; i < sdlStages.length; i++) sdlStages[i] = new SdlStage();
        }

        public SdlStage sdl(ShaderType type) {
            return sdlStages[type.ordinal()];
        }

        boolean hasSdlShaders() {
            return sdl(ShaderType.VERTEX).sdlShader != 0 || sdl(ShaderType.FRAGMENT).sdlShader != 0;
        }

        public boolean writesStorage() {
            return vertex.reflection.numReadwriteStorageBuffers() > 0 || fragment.reflection.numReadwriteStorageBuffers() > 0;
        }

        public void resolveBufferTextureComponentSlots() {
            for (StageProgram stage : stages) sdlStages[stage.type.ordinal()].bufferTextureComponentSlots = componentSlots(stage.bufferTextureNames);
        }

        private int[] componentSlots(List<String> names) {
            if (names.isEmpty()) return EMPTY_UNITS;
            final int[] slots = new int[names.size()];
            for (int k = 0; k < slots.length; k++) {
                final String name = names.get(k);
                final int slot = name.isEmpty() ? -1 : nameToLocation.getInt(GlslVulkanPreprocess.BUFFER_TEXTURE_COMPONENTS_PREFIX + name);
                slots[k] = slot < uniformSlotCount ? slot : -1;
            }
            return slots;
        }
    }
}
