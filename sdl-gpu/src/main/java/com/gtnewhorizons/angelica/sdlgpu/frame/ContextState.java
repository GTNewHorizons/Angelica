package com.gtnewhorizons.angelica.sdlgpu.frame;

import com.gtnewhorizons.angelica.glsm.backend.CopyRectClip;
import com.gtnewhorizons.angelica.glsm.shader.ShaderType;
import com.gtnewhorizons.angelica.glsm.GLContextState;
import com.gtnewhorizons.angelica.glsm.texture.ProxyTexture;
import com.gtnewhorizons.angelica.glsm.threading.ThreadRegistry;
import com.gtnewhorizons.angelica.sdlgpu.SDLGPURenderBackend;
import com.gtnewhorizons.angelica.sdlgpu.pipeline.PipelineCache;
import com.gtnewhorizons.angelica.sdlgpu.resource.ColorSource;
import com.gtnewhorizons.angelica.sdlgpu.resource.MappedRange;
import com.gtnewhorizons.angelica.gpu.texture.PackState;
import com.gtnewhorizons.angelica.sdlgpu.shader.LogicOpVariant;
import com.gtnewhorizons.angelica.sdlgpu.shader.ShaderManager;
import com.gtnewhorizons.angelica.sdlgpu.shader.UniformStaging;
import it.unimi.dsi.fastutil.objects.Reference2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.ints.IntArrayList;
import it.unimi.dsi.fastutil.longs.Long2FloatOpenHashMap;
import it.unimi.dsi.fastutil.longs.Long2IntOpenHashMap;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.longs.LongArrayList;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import org.lwjgl.PointerBuffer;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL30;
import org.lwjgl.opengl.GL31;
import org.lwjgl.opengl.GL40;
import org.lwjgl.opengl.GL43;
import org.lwjgl.sdl.SDL_FColor;
import org.lwjgl.sdl.SDL_GPUBufferBinding;
import org.lwjgl.sdl.SDL_GPUTextureSamplerBinding;
import org.lwjgl.sdl.SDL_GPUViewport;
import org.lwjgl.sdl.SDL_Rect;
import org.lwjgl.system.MemoryUtil;

import java.nio.ByteBuffer;
import java.nio.FloatBuffer;
import java.util.Arrays;

/**
 * Per-thread (per-GL-context) client state for {@link SDLGPURenderBackend}.
 */
public final class ContextState extends ThreadRegistry.Owned {

    public static final int MAX_INDEXED_BUFFERS = 32;
    public static final int MAX_IMAGE_UNITS = 8;
    public static final int MAX_SAMPLERS = 16;
    public static final int MAX_STORAGE_BUFFERS_PER_STAGE = 8;
    public static final int MAX_COMPUTE_WRITE_BUFFERS = 8;
    public static final int MAX_VERTEX_ATTRIBS = 16;
    private static final int SHADER_STAGES = ShaderType.values().length;
    public static final int MAX_COLOR_ATTACHMENTS = 8;

    public static final class PixelStoreState {
        public int unpackAlignment = 4;
        public int unpackRowLength = 0;
        public int unpackSkipPixels = 0;
        public int unpackSkipRows = 0;
        public int packAlignment = 4;
        public int packRowLength = 0;
        public int packSkipPixels = 0;
        public int packSkipRows = 0;
        public boolean packSwapBytes;
    }

    public final PixelStoreState pixelStore = new PixelStoreState();
    public final PackState packState = new PackState();
    public final ColorSource readColor = new ColorSource();

    public final ProxyTexture proxyTexture = new ProxyTexture(SDLGPURenderBackend.MAX_TEXTURE_SIZE, SDLGPURenderBackend.MAX_3D_TEXTURE_SIZE,
        SDLGPURenderBackend.MAX_CUBE_MAP_TEXTURE_SIZE, SDLGPURenderBackend.MAX_ARRAY_TEXTURE_LAYERS);

    public static final class VAOState {
        public final boolean[] attribEnabled = new boolean[MAX_VERTEX_ATTRIBS];
        public int attribEnabledMask;
        public final int[] attribSize = new int[MAX_VERTEX_ATTRIBS];
        public final int[] attribType = new int[MAX_VERTEX_ATTRIBS];
        public final boolean[] attribNormalized = new boolean[MAX_VERTEX_ATTRIBS];
        public final boolean[] attribIsInteger = new boolean[MAX_VERTEX_ATTRIBS];
        public final int[] attribStride = new int[MAX_VERTEX_ATTRIBS];
        public final long[] attribOffset = new long[MAX_VERTEX_ATTRIBS];
        public final int[] attribVBO = new int[MAX_VERTEX_ATTRIBS];
        public final int[] attribRelativeOffset = new int[MAX_VERTEX_ATTRIBS];
        public final int[] attribBinding = new int[MAX_VERTEX_ATTRIBS];
        public final int[] bindingBuffer = new int[MAX_VERTEX_ATTRIBS];
        public final long[] bindingOffset = new long[MAX_VERTEX_ATTRIBS];
        public final int[] bindingStride = new int[MAX_VERTEX_ATTRIBS];
        public final int[] bindingDivisor = new int[MAX_VERTEX_ATTRIBS];
        public int elementBuffer;

        public static final int INPUT_HASH_SLOTS = 8;
        public final int[] slotInputSetId = new int[INPUT_HASH_SLOTS];
        public final int[] slotEnabledMask = new int[INPUT_HASH_SLOTS];
        public final int[] slotMaxAttribs = new int[INPUT_HASH_SLOTS];
        public final long[] slotHash = new long[INPUT_HASH_SLOTS];
        public int slotsLivenessGen;
        public int slotCursor;
        public void invalidateInputHash() { Arrays.fill(slotInputSetId, 0); }

        public VAOState() { for (int i = 0; i < MAX_VERTEX_ATTRIBS; i++) attribBinding[i] = i; }
    }

    public float clearR, clearG, clearB, clearA;
    public float viewportX, viewportY, viewportW, viewportH;
    public float viewportDepthNear = 0.0f;
    public float viewportDepthFar = 1.0f;
    public int scissorX, scissorY, scissorW, scissorH;
    public boolean scissorEnabled;
    public boolean rasterizerDiscard;
    public int activeTextureUnit;
    public int boundProgram;
    public int autoPushedProgram;

    public final PipelineCache pipeline = new PipelineCache();

    public int slotWrites;
    public int slotWritesElided;
    public int ssboBinds;

    public float blendColorR, blendColorG, blendColorB, blendColorA;
    public boolean logicOpEnabled;
    public int logicOpMode = GL11.GL_COPY;
    public long appliedLogicOpKey;
    public LogicOpVariant activeLogicOpVariant;
    public final int[] blitRect = new int[8];
    public final CopyRectClip.Rect copyRect = new CopyRectClip.Rect();
    public final long[] logicOpScratch = new long[MAX_COLOR_ATTACHMENTS];
    public final int[] logicOpScratchFormat = new int[MAX_COLOR_ATTACHMENTS];
    public final int[] logicOpScratchWidth = new int[MAX_COLOR_ATTACHMENTS];
    public final int[] logicOpScratchHeight = new int[MAX_COLOR_ATTACHMENTS];
    public long readbackDepthScratch;
    public int readbackDepthScratchWidth;
    public int readbackDepthScratchHeight;
    public long readbackStencilScratch;
    public int readbackStencilScratchWidth;
    public int readbackStencilScratchHeight;
    public int stencilRef;
    public float depthClearValue = 1.0f;
    public int stencilClearValue;
    public boolean primitiveRestartEnabled;
    public int primitiveRestartSentinel;

    public boolean viewportDirty = true;
    public boolean scissorDirty = true;
    public boolean blendColorDirty = true;
    public long lastBoundPipeline;
    public long lastAppliedRenderPassGen;

    public int lastAppliedStencilRef = Integer.MIN_VALUE;
    public long lastBoundEboHandle;
    public int lastBoundEboIndexSize = -1;
    public int lastBoundEboOffset;
    public int samplerBindGen;
    public int lastAppliedSamplerBindGen = -1;
    public int lastAppliedSamplerProgram;
    public long lastAppliedSamplerCb;
    public int lastAppliedStorageTexBindGen = -1;
    public int lastAppliedStorageTexProgram;
    public long lastAppliedStorageTexCb;
    public ShaderManager.ProgramObject lastPreparedMovedSamplerProgram;
    public final int[] lastPreparedVertexMovedSamplerTextures = new int[MAX_IMAGE_UNITS];
    public final int[] lastPreparedFragmentMovedSamplerTextures = new int[MAX_IMAGE_UNITS];
    public int lastPreparedMovedSamplerUnitsGen = -1;
    public long lastPreparedMovedSamplerWriteGen = -1;
    public long lastPreparedMovedSamplerPass = -1;
    public int ssboBindGen;
    public int lastAppliedStorageBufBindGen = -1;
    public int lastAppliedStorageBufProgram;
    public long lastAppliedStorageBufCb;
    public int pendingMutationGen;
    public int lastFlushedSamplerBindGen = -1;
    public int lastFlushedProgram = -1;
    public int lastFlushedPendingMutationGen = -1;
    public int lastFlushedImageBindGen = -1;
    public final long[] lastPushedCb = new long[SHADER_STAGES];
    public final int[] lastPushedProgram = new int[SHADER_STAGES];
    public int uboRangeGen;
    public final int[] lastPushedUboGen = new int[SHADER_STAGES];
    public ShaderManager.ProgramObject boundProgramObj;

    private final Reference2ObjectOpenHashMap<ShaderManager.ProgramObject, UniformStaging> uniformStagingByProgram = new Reference2ObjectOpenHashMap<>();
    private ShaderManager.ProgramObject stagingProg;
    private UniformStaging currentUniformStaging;
    public final Int2ObjectOpenHashMap<float[]> uniformArrayScratch = new Int2ObjectOpenHashMap<>();

    public UniformStaging uniformStaging(ShaderManager.ProgramObject prog) {
        if (prog == stagingProg) return currentUniformStaging;
        UniformStaging us = uniformStagingByProgram.get(prog);
        if (us == null) {
            us = new UniformStaging();
            us.allocate(prog);
            uniformStagingByProgram.put(prog, us);
        }
        stagingProg = prog;
        currentUniformStaging = us;
        return us;
    }

    public void releaseUniformStaging(ShaderManager.ProgramObject prog) {
        final UniformStaging us = uniformStagingByProgram.remove(prog);
        if (us != null) us.free();
        if (stagingProg == prog) { stagingProg = null; currentUniformStaging = null; }
    }

    public static final class UniformBlockState {
        private ByteBuffer buf;
        public FloatBuffer fb;
        public boolean dirty;
        public int glId;
        public int allocSize;
        public int size;
        public boolean flushedThisFrame;

        private long[] valueHash;

        public FloatBuffer staging(int sizeBytes) {
            if (buf == null || buf.capacity() < sizeBytes) {
                if (buf != null) MemoryUtil.memFree(buf);
                buf = MemoryUtil.memCalloc(sizeBytes);
                fb = buf.asFloatBuffer();
                valueHash = new long[(sizeBytes >> 2) + 1];
            }
            return fb;
        }

        public int hashSlot(int byteOffset) {
            final long[] h = valueHash;
            if (h == null) return -1;
            final int i = byteOffset >> 2;
            return (i >= 0 && i < h.length) ? i : -1;
        }

        public long hash(int slot) {
            return valueHash[slot];
        }

        public void setHash(int slot, long value) {
            valueHash[slot] = value;
        }

        public ByteBuffer bytes() {
            return buf;
        }

        public void free() {
            if (buf != null) {
                MemoryUtil.memFree(buf);
                buf = null;
                fb = null;
            }
        }
    }

    public final UniformBlockState[] uniformBlocks = { new UniformBlockState(), new UniformBlockState() };

    public boolean anyUniformBlockDirty() {
        return uniformBlocks[0].dirty || uniformBlocks[1].dirty;
    }

    public int boundArrayBuffer;
    public int boundIndirectBuffer;
    public int boundDispatchIndirectBuffer;
    public int boundUniformBuffer;
    public int boundCopyReadBuffer;
    public int boundCopyWriteBuffer;
    public int boundSSBO;
    public int boundPixelUnpackBuffer;
    public int boundPixelPackBuffer;

    public int getBoundBuffer(int target) {
        return switch (target) {
            case GL15.GL_ARRAY_BUFFER -> boundArrayBuffer;
            case GL15.GL_ELEMENT_ARRAY_BUFFER -> currentVao.elementBuffer;
            case GL31.GL_UNIFORM_BUFFER -> boundUniformBuffer;
            case GL30.GL_PIXEL_UNPACK_BUFFER -> boundPixelUnpackBuffer;
            case GL30.GL_PIXEL_PACK_BUFFER -> boundPixelPackBuffer;
            case GL40.GL_DRAW_INDIRECT_BUFFER -> boundIndirectBuffer;
            case GL43.GL_DISPATCH_INDIRECT_BUFFER -> boundDispatchIndirectBuffer;
            case GL31.GL_COPY_READ_BUFFER -> boundCopyReadBuffer;
            case GL31.GL_COPY_WRITE_BUFFER -> boundCopyWriteBuffer;
            case GL43.GL_SHADER_STORAGE_BUFFER -> boundSSBO;
            case GL31.GL_TEXTURE_BUFFER -> boundTextureBuffer;
            default -> 0;
        };
    }
    public final int[] boundUboByIndex = new int[MAX_INDEXED_BUFFERS];
    public final int[] uboRangeOffset = new int[MAX_INDEXED_BUFFERS];
    public final int[] uboRangeSize = new int[MAX_INDEXED_BUFFERS];
    public final int[] boundSsboByIndex = new int[MAX_INDEXED_BUFFERS];
    public final int[] boundStorageTextureByUnit = new int[MAX_IMAGE_UNITS];
    public final int[] boundStorageTextureLevel = new int[MAX_IMAGE_UNITS];
    public final boolean[] boundStorageTextureLayered = new boolean[MAX_IMAGE_UNITS];
    public final int[] boundStorageTextureLayer = new int[MAX_IMAGE_UNITS];
    public final int[] boundStorageTextureAccess = new int[MAX_IMAGE_UNITS];
    public final int[] boundStorageTextureFormat = new int[MAX_IMAGE_UNITS];
    public int imageBindGen;
    public final int[] boundTextures = new int[32];
    public final int[] boundBufferTextures = new int[32];
    public int boundTextureBuffer;

    public int boundTexture(int unit) {
        return unit >= 0 && unit < boundTextures.length ? boundTextures[unit] : 0;
    }
    public final int[] boundSamplerObjects = new int[32];

    public boolean computeBatchRequested;
    public long computeBatchPass;
    public int computeBatchProgram;
    public int computeBatchRwBufCount = -1;
    public int computeBatchRwTexCount = -1;
    public final long[] computeBatchRwBufs = new long[MAX_INDEXED_BUFFERS];
    public final long[] computeBatchRwTexs = new long[MAX_IMAGE_UNITS];
    public final int[] computeBatchRwTexLevels = new int[MAX_IMAGE_UNITS];
    public ShaderManager.ComputeAliasVariant computeBatchVariant;
    public ShaderManager.ComputeBindingMap computeAliasMap;
    public int computeAliasSamplerGen;
    public int computeAliasImageGen;
    public ShaderManager.ComputeAliasVariant computeAliasVariant;
    public final int[] computeAliasImageUnits = new int[MAX_IMAGE_UNITS];
    public final int[] computeAliasImageBySampler = new int[boundTextures.length];
    public final int[] computeAliasFormatByImage = new int[MAX_IMAGE_UNITS];
    public final int[] computeFlushGlIds = new int[MAX_SAMPLERS + 2 * MAX_IMAGE_UNITS];

    public final MappedRange mappingScratch = new MappedRange();

    public final SDL_GPUTextureSamplerBinding.Buffer fragSamplerBindings = SDL_GPUTextureSamplerBinding.calloc(MAX_SAMPLERS);
    public final SDL_GPUTextureSamplerBinding.Buffer vertSamplerBindings = SDL_GPUTextureSamplerBinding.calloc(MAX_SAMPLERS);
    public final long[] lastFragSamplerTex = new long[MAX_SAMPLERS];
    public final long[] lastFragSamplerSmp = new long[MAX_SAMPLERS];
    public final long[] lastVertSamplerTex = new long[MAX_SAMPLERS];
    public final long[] lastVertSamplerSmp = new long[MAX_SAMPLERS];
    public int lastFragSamplerProgram;
    public LogicOpVariant lastFragSamplerVariant;
    public int lastVertSamplerProgram;

    public final PointerBuffer fragStorageTexBindings = PointerBuffer.allocateDirect(MAX_IMAGE_UNITS);
    public final PointerBuffer vertStorageTexBindings = PointerBuffer.allocateDirect(MAX_IMAGE_UNITS);
    public final long[] lastFragStorageTex = new long[MAX_IMAGE_UNITS];
    public final long[] lastVertStorageTex = new long[MAX_IMAGE_UNITS];
    public int lastFragStorageTexProgram;
    public int lastVertStorageTexProgram;

    public final PointerBuffer fragStorageBufBindings = PointerBuffer.allocateDirect(MAX_STORAGE_BUFFERS_PER_STAGE);
    public final PointerBuffer vertStorageBufBindings = PointerBuffer.allocateDirect(MAX_STORAGE_BUFFERS_PER_STAGE);
    public final long[] lastFragStorageBuf = new long[MAX_STORAGE_BUFFERS_PER_STAGE];
    public final long[] lastVertStorageBuf = new long[MAX_STORAGE_BUFFERS_PER_STAGE];
    public int lastFragStorageBufProgram;
    public int lastVertStorageBufProgram;

    public boolean deferUploads;
    public final LongOpenHashSet frameUses = new LongOpenHashSet();
    public final LongOpenHashSet arenaWrites = new LongOpenHashSet();
    public final LongOpenHashSet transferUses = new LongOpenHashSet();

    public void clearBufferUses() {
        frameUses.clear();
        arenaWrites.clear();
        transferUses.clear();
    }

    public int drawsSincePersistentDrain;

    public boolean needsSeed = true;
    public long frameHighestEnqueuedSeq;

    public int boundFboId;
    public int boundReadFboId;
    public int defaultFboId;
    public GLContextState mirroredContext;

    public final LongOpenHashSet pendingColorTextures = new LongOpenHashSet();
    public final Long2ObjectOpenHashMap<float[]> pendingColorValues = new Long2ObjectOpenHashMap<>();
    public final LongOpenHashSet pendingDepthTextures = new LongOpenHashSet();
    public final Long2FloatOpenHashMap pendingDepthValues = new Long2FloatOpenHashMap();
    public final LongOpenHashSet pendingStencilTextures = new LongOpenHashSet();
    public final Long2IntOpenHashMap pendingStencilValues = new Long2IntOpenHashMap();
    public boolean pendingSwapchainClear;
    public float pendingSwapchainR, pendingSwapchainG, pendingSwapchainB, pendingSwapchainA;
    public boolean pendingSwapchainDepthClear;
    public boolean pendingSwapchainStencilClear;
    public float pendingSwapchainDepth;
    public int pendingSwapchainStencil;

    public final LongArrayList samplerFlushColorHandles = new LongArrayList();
    public final IntArrayList samplerFlushColorGlIds = new IntArrayList();
    public final LongArrayList samplerFlushDepthHandles = new LongArrayList();
    public final IntArrayList samplerFlushDepthGlIds = new IntArrayList();

    public boolean[] materializeFlushConsumed = new boolean[MAX_COLOR_ATTACHMENTS * 4];
    public final int[] materializeFlushBatchIdx = new int[MAX_COLOR_ATTACHMENTS];

    public long vboBindingsAddr;
    public SDL_GPUBufferBinding eboBinding;
    public SDL_GPUViewport cachedViewport;
    public SDL_Rect cachedScissor;
    public SDL_FColor cachedBlendColor;

    public long attribStateGen = 1;
    public long nextAttribStateGen = 1;
    public void bumpAttribStateGen() { attribStateGen = ++nextAttribStateGen; }
    public long lastAppliedVboBindGen;
    public int lastAppliedVboBindProgram;
    public long lastAppliedVboBindCb;
    public int boundVAO;
    public final VAOState defaultVaoState = new VAOState();
    public VAOState currentVao = defaultVaoState;

    public long fanIndexBuffer;
    public int fanIndexBufferCapacity;
    public int fanIndexBufferOffset;

    public int[] eboSplitFirsts = new int[16];
    public int[] eboSplitCounts = new int[16];

    public void ensureEboSplitScratch(int min) {
        if (eboSplitFirsts.length < min) {
            final int n = Math.max(min, eboSplitFirsts.length * 2);
            eboSplitFirsts = new int[n];
            eboSplitCounts = new int[n];
        }
    }

    public int attribDefaultsDirtyMask;
    public final float[] attribDefaults = new float[MAX_VERTEX_ATTRIBS * 4];
    public int attribDefaultsRingBase;
    public int ringAdvancesThisFrame;
    public int ringChunkBaseOffset;
    public int ringChunkUsedBlocks;
    public ByteBuffer ringChunkStaging;

    public ContextState() {
        Arrays.fill(lastPushedUboGen, -1);
        vboBindingsAddr = MemoryUtil.nmemCalloc(MAX_VERTEX_ATTRIBS, SDL_GPUBufferBinding.SIZEOF);
        eboBinding = SDL_GPUBufferBinding.calloc();
        cachedViewport = SDL_GPUViewport.calloc();
        cachedScissor = SDL_Rect.calloc();
        cachedBlendColor = SDL_FColor.calloc();
    }

    public void invalidateMirror() {
        boundFboId = -1;
        boundReadFboId = -1;
        viewportDirty = true;
        scissorDirty = true;
        blendColorDirty = true;
        lastBoundPipeline = 0;
        lastAppliedRenderPassGen = 0;
        lastAppliedStencilRef = Integer.MIN_VALUE;
        lastBoundEboHandle = 0;
        lastBoundEboIndexSize = -1;
        lastBoundEboOffset = 0;
        lastAppliedSamplerBindGen = -1;
        lastAppliedSamplerProgram = 0;
        lastAppliedSamplerCb = 0;
        lastFragSamplerProgram = 0;
        lastFragSamplerVariant = null;
        computeAliasVariant = null;
        computeAliasMap = null;
        lastVertSamplerProgram = 0;
        lastAppliedStorageTexBindGen = -1;
        lastAppliedStorageTexProgram = 0;
        lastAppliedStorageTexCb = 0;
        lastFragStorageTexProgram = 0;
        lastVertStorageTexProgram = 0;
        lastAppliedStorageBufBindGen = -1;
        lastAppliedStorageBufProgram = 0;
        lastAppliedStorageBufCb = 0;
        lastFragStorageBufProgram = 0;
        lastVertStorageBufProgram = 0;
        lastAppliedVboBindGen = -1;
        lastAppliedVboBindProgram = 0;
        lastAppliedVboBindCb = 0;
        lastFlushedSamplerBindGen = -1;
        lastFlushedProgram = -1;
        lastFlushedPendingMutationGen = -1;
        lastFlushedImageBindGen = -1;
        Arrays.fill(lastPushedCb, 0L);
        Arrays.fill(lastPushedProgram, -1);
        Arrays.fill(lastPushedUboGen, -1);
        pipeline.markInputDirty();
        pipeline.markOutputDirty();
        pipeline.markShaderDirty();
        currentVao.invalidateInputHash();
        needsSeed = true;
    }
}
