package com.gtnewhorizons.angelica.glsm;

import com.gtnewhorizon.gtnhlib.client.renderer.stacks.IStateStack;
import it.unimi.dsi.fastutil.ints.Int2IntMap;
import it.unimi.dsi.fastutil.ints.Int2IntOpenHashMap;
import it.unimi.dsi.fastutil.ints.Int2ObjectMap;
import it.unimi.dsi.fastutil.ints.Int2ObjectMaps;
import it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap;
import com.gtnewhorizons.angelica.glsm.stacks.AlphaStateStack;
import com.gtnewhorizons.angelica.glsm.stacks.ArrayStateStack;
import com.gtnewhorizons.angelica.glsm.stacks.BlendStateStack;
import com.gtnewhorizons.angelica.glsm.stacks.BooleanStateStack;
import com.gtnewhorizons.angelica.glsm.stacks.Color4Stack;
import com.gtnewhorizons.angelica.glsm.stacks.ColorMaskStack;
import com.gtnewhorizons.angelica.glsm.stacks.CowDepths;
import com.gtnewhorizons.angelica.glsm.stacks.CowDispatch;
import com.gtnewhorizons.angelica.glsm.stacks.CowStateStack;
import com.gtnewhorizons.angelica.glsm.stacks.DepthStateStack;
import com.gtnewhorizons.angelica.glsm.stacks.FogStateStack;
import com.gtnewhorizons.angelica.glsm.stacks.DrawBuffersStack;
import com.gtnewhorizons.angelica.glsm.stacks.IntegerStateStack;
import com.gtnewhorizons.angelica.glsm.stacks.LightModelStateStack;
import com.gtnewhorizons.angelica.glsm.stacks.LightStateStack;
import com.gtnewhorizons.angelica.glsm.stacks.LineStateStack;
import com.gtnewhorizons.angelica.glsm.stacks.MaterialStateStack;
import com.gtnewhorizons.angelica.glsm.stacks.MatrixModeStack;
import com.gtnewhorizons.angelica.glsm.stacks.PointStateStack;
import com.gtnewhorizons.angelica.glsm.stacks.PolygonStateStack;
import com.gtnewhorizons.angelica.glsm.stacks.ReadBufferStack;
import com.gtnewhorizons.angelica.glsm.stacks.RetainedState;
import com.gtnewhorizons.angelica.glsm.stacks.ScissorStateStack;
import com.gtnewhorizons.angelica.glsm.stacks.StackIdAllocator;
import com.gtnewhorizons.angelica.glsm.stacks.StencilStateStack;
import com.gtnewhorizons.angelica.glsm.stacks.ViewPortStateStack;
import com.gtnewhorizons.angelica.glsm.states.AlphaState;
import com.gtnewhorizons.angelica.glsm.states.BlendState;
import com.gtnewhorizons.angelica.glsm.states.BooleanState;
import com.gtnewhorizons.angelica.glsm.states.ClipPlaneState;
import com.gtnewhorizons.angelica.glsm.states.Color4;
import com.gtnewhorizons.angelica.glsm.states.FramebufferState;
import com.gtnewhorizons.angelica.glsm.states.PixelStoreState;
import com.gtnewhorizons.angelica.glsm.states.ImageUnitArray;
import com.gtnewhorizons.angelica.glsm.states.SamplerUnitArray;
import com.gtnewhorizons.angelica.glsm.states.TextureUnitArray;
import com.gtnewhorizons.angelica.glsm.backend.convert.PrimitiveConverter;
import com.gtnewhorizons.angelica.glsm.ffp.InstancedAttribs;
import com.gtnewhorizons.angelica.glsm.ffp.Instancing;
import com.gtnewhorizons.angelica.glsm.ffp.ShaderManager;
import com.gtnewhorizons.angelica.glsm.ffp.VAOManager;
import com.gtnewhorizons.angelica.glsm.streaming.StreamingVaos;
import org.joml.Matrix4d;
import org.joml.Matrix4f;
import org.joml.Matrix4fStack;
import org.joml.Vector4f;
import org.jetbrains.annotations.Nullable;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL12;
import org.lwjgl.opengl.GL13;
import org.lwjgl.opengl.GL14;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL30;
import org.lwjgl.opengl.GL31;
import org.lwjgl.opengl.GL32;
import org.lwjgl.opengl.GL40;
import org.lwjgl.opengl.GL43;
import org.lwjgl.opengl.GL45;

import java.nio.CharBuffer;
import java.nio.DoubleBuffer;
import java.nio.FloatBuffer;
import java.nio.IntBuffer;
import java.nio.charset.CharsetDecoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

import static com.gtnewhorizons.angelica.glsm.backend.BackendManager.RENDER_BACKEND;

public class GLContextState {
    final ExitStateCapture exitCapture = new ExitStateCapture(this);
    private final List<IStateStack<?>> allStacksBuilder = new ArrayList<>();
    public IStateStack<?>[] allStacks;
    final List<BooleanStateStack> allBooleanStates = new ArrayList<>();

    private BooleanStateStack track(BooleanStateStack s) {
        s.setStackId(StackIdAllocator.nextId());
        allBooleanStates.add(s);
        allStacksBuilder.add(s);
        return s;
    }

    private <T extends IStateStack<?>> T member(T s) {
        allStacksBuilder.add(s);
        return s;
    }

    public int programGeneration;
    public int drawFramebufferGeneration;

    static final int LIGHT_COUNT = 8;

    public static final int GEN_BLEND = 0;
    public static final int GEN_DEPTH = 1;
    public static final int GEN_STENCIL = 2;
    public static final int GEN_RASTER = 3;
    public static final int GEN_VIEWPORT = 4;
    public static final int GEN_COLOR_MASK = 5;
    public static final int GEN_LOGIC_OP = 6;
    public static final int GEN_VERTEX_INPUT = 7;
    public static final int GEN_TEXTURE = 8;
    public static final int GEN_BUFFER = 9;
    public static final int GEN_FRAMEBUFFER = 10;
    public static final int GEN_SHADER = 11;
    public static final int GEN_COUNT = 12;
    public static final int GEN_ALL = (1 << GEN_COUNT) - 1;

    public final int[] generations = new int[GEN_COUNT];
    private final int[] savedGenerations = new int[GLStateManager.MAX_ATTRIB_STACK_DEPTH * GEN_COUNT];
    int[] genMaskById;

    public void bumpGenerations(int mask) {
        for (int bits = mask; bits != 0; bits &= bits - 1) generations[Integer.numberOfTrailingZeros(bits)]++;
    }

    void saveGenerations(int depth) {
        System.arraycopy(generations, 0, savedGenerations, depth * GEN_COUNT, GEN_COUNT);
    }

    void bumpMovedGenerations(int depth, int mask) {
        final int base = depth * GEN_COUNT;
        for (int bits = mask; bits != 0; bits &= bits - 1) {
            final int group = Integer.numberOfTrailingZeros(bits);
            if (generations[group] != savedGenerations[base + group]) generations[group]++;
        }
    }

    int generationMask(long[] members) {
        int mask = 0;
        for (int word = 0; word < members.length; word++) {
            for (long bits = members[word]; bits != 0; bits &= bits - 1) {
                final int id = (word << 6) + Long.numberOfTrailingZeros(bits);
                if (id < genMaskById.length) mask |= genMaskById[id];
            }
        }
        return mask;
    }

    public int effectiveProgram;

    public void setEffectiveProgram(int program) {
        if (effectiveProgram == program) return;
        bindEffectiveProgram(program, false, ProvokingVertexEmulation.hasFlatFragmentInputs(program));
    }

    public void setEffectiveFfpProgram(int program, boolean flatFragmentInputs) {
        if (effectiveProgram == program) return;
        bindEffectiveProgram(program, true, flatFragmentInputs);
    }

    private void bindEffectiveProgram(int program, boolean ffp, boolean flatFragmentInputs) {
        effectiveProgram = program;
        generations[GEN_SHADER]++;
        effectiveProgramFfp = ffp;
        effectiveProgramFlat = flatFragmentInputs;
        ProvokingVertexEmulation.update(this);
    }

    public boolean poppingAttributes;
    // modelview matrix changes (any: translation, rotation, scale)
    public int mvGeneration;
    public int mvLinearGeneration;
    // projection matrix changes
    public int projGeneration;
    // texture matrix changes
    public int texMatrixGeneration;
    public int lightingGeneration;
    // fog + alpha ref + overlay color
    public int fragmentGeneration;
    // current vertex color
    public int colorGeneration;
    // clip plane equation changes
    public int clipPlaneGeneration;
    public int clipPlaneEnabledMask;
    public float overlayR = 0.0f;
    public float overlayG = 0.0f;
    public float overlayB = 0.0f;
    public float overlayA = 0.0f;
    public float shaderColorR = 1.0f;
    public float shaderColorG = 1.0f;
    public float shaderColorB = 1.0f;
    public float shaderColorA = 1.0f;
    // Deferred vertex attribute upload flags - set when state changes, flushed before draw
    public boolean dirtyColorAttrib = true;
    public boolean dirtyNormalAttrib;
    public boolean dirtyTexCoordAttrib;
    public boolean dirtyLightmapAttrib = true;
    public long entityIds = InstancedAttribs.DEFAULT_ENTITY_IDS;
    public boolean dirtyEntityIdsAttrib = true;
    public boolean unit23TexCoordSetDuringDraw = false;
    public int maxBoundTextureUnit = 0;
    public int maxBoundImageUnit = 0;
    public final StateSet[] attribSets = new StateSet[GLStateManager.MAX_ATTRIB_STACK_DEPTH];
    public RetainedState retainedOwner;
    public int attribDepth = 0;

    public boolean savesState(int id) {
        for (int i = attribDepth - 1; i >= 0; i--) {
            if (attribSets[i].contains(id)) return true;
        }
        return false;
    }

    public int batchStateGeneration;
    public final int[] savedBatchStateGen = new int[GLStateManager.MAX_ATTRIB_STACK_DEPTH];
    public CowStateStack<?>[] stackById;
    public CowDepths[] depthsById;
    public int[] restoreBitById;
    public int[] restoreUnitById;
    public byte[] kindById;
    public int[][] modifiedIds;
    public int[] modifiedCount;
    public final int[] savedMvGen = new int[GLStateManager.MAX_ATTRIB_STACK_DEPTH];
    public final int[] savedMvLinearGen = new int[GLStateManager.MAX_ATTRIB_STACK_DEPTH];
    public final int[] savedProjGen = new int[GLStateManager.MAX_ATTRIB_STACK_DEPTH];
    public final int[] savedTexMatGen = new int[GLStateManager.MAX_ATTRIB_STACK_DEPTH];
    public final int[] savedLightingGen = new int[GLStateManager.MAX_ATTRIB_STACK_DEPTH];
    public final int[] savedFragmentGen = new int[GLStateManager.MAX_ATTRIB_STACK_DEPTH];
    public final int[] savedColorGen = new int[GLStateManager.MAX_ATTRIB_STACK_DEPTH];
    public final int[] savedNormalGen = new int[GLStateManager.MAX_ATTRIB_STACK_DEPTH];
    public final int[] savedTexCoordGen = new int[GLStateManager.MAX_ATTRIB_STACK_DEPTH];
    public final IntegerStateStack activeTextureUnit = member(new IntegerStateStack(0, StackIdAllocator.nextId()).restoreBit(StateSet.R_ACTIVE_UNIT));
    public int clientActiveTextureUnit = 0;
    public final IntegerStateStack shadeModelState = member(new IntegerStateStack(GL11.GL_SMOOTH, StackIdAllocator.nextId()));
    public final TextureUnitArray textures = new TextureUnitArray();
    public final ImageUnitArray imageUnits = new ImageUnitArray();
    public final SamplerUnitArray samplerUnits = new SamplerUnitArray();
    public final BlendStateStack blendState = member(new BlendStateStack(StackIdAllocator.nextId()));
    public final BooleanStateStack blendMode = track(new BooleanStateStack(GL11.GL_BLEND));
    public final BooleanStateStack scissorTest = track(new BooleanStateStack(GL11.GL_SCISSOR_TEST));
    public final BooleanStateStack rasterizerDiscard = track(new BooleanStateStack(GL30.GL_RASTERIZER_DISCARD));
    public final DepthStateStack depthState = member(new DepthStateStack(StackIdAllocator.nextId()));
    public final BooleanStateStack depthTest = track(new BooleanStateStack(GL11.GL_DEPTH_TEST));
    public final FogStateStack fogState = member(new FogStateStack(StackIdAllocator.nextId()));
    public final BooleanStateStack fogMode = track(new BooleanStateStack(GL11.GL_FOG, false, true));
    public final Color4Stack color = member(new Color4Stack(StackIdAllocator.nextId()));
    // GL_CURRENT_SECONDARY_COLOR - alpha is always 1 and unused, the color sum only adds RGB
    public final Color4Stack secondaryColor = member(new Color4Stack(StackIdAllocator.nextId(), new Color4(0.0F, 0.0F, 0.0F, 1.0F)).restoreBit(StateSet.R_SECONDARY_COLOR));
    public final BooleanStateStack colorSumState = track(new BooleanStateStack(GL14.GL_COLOR_SUM, false, true));
    public final Color4Stack clearColor = member(new Color4Stack(StackIdAllocator.nextId(), new Color4(0.0F, 0.0F, 0.0F, 0.0F)).restoreBit(StateSet.R_CLEAR_COLOR));
    public final ColorMaskStack colorMask = member(new ColorMaskStack(StackIdAllocator.nextId()));
    public final FramebufferState defaultFramebufferState = new FramebufferState(GLSMFramebuffer.DEFAULT_DRAW_BUFFER, GLSMFramebuffer.DEFAULT_DRAW_BUFFER);
    public final Int2ObjectMap<FramebufferState> framebufferStates;
    public final DrawBuffersStack drawBuffer = member(new DrawBuffersStack(StackIdAllocator.nextId(), StateSet.R_DRAW_BUFFER, defaultFramebufferState));
    public final ReadBufferStack readBuffer = member(new ReadBufferStack(StackIdAllocator.nextId(), StateSet.R_READ_BUFFER, defaultFramebufferState));
    public final IntegerStateStack logicOpMode = member(new IntegerStateStack(GL11.GL_COPY, StackIdAllocator.nextId()).restoreBit(StateSet.R_LOGIC_OP));
    public final BooleanStateStack cullState = track(new BooleanStateStack(GL11.GL_CULL_FACE));
    public final AlphaState restoredAlphaScratch = new AlphaState();
    public final AlphaStateStack alphaState = member(new AlphaStateStack(StackIdAllocator.nextId()));
    public final BooleanStateStack alphaTest = track(new BooleanStateStack(GL11.GL_ALPHA_TEST, false, true));
    public final BooleanStateStack lightingState = track(new BooleanStateStack(GL11.GL_LIGHTING, false, true));
    public final BooleanStateStack rescaleNormalState = track(new BooleanStateStack(GL12.GL_RESCALE_NORMAL, false, true));
    public final BooleanStateStack normalizeState = track(new BooleanStateStack(GL11.GL_NORMALIZE, false, true));
    public final BooleanStateStack ditherState = track(new BooleanStateStack(GL11.GL_DITHER, true));
    public final BooleanStateStack stencilTest = track(new BooleanStateStack(GL11.GL_STENCIL_TEST));
    public final BooleanStateStack lineSmoothState = track(new BooleanStateStack(GL11.GL_LINE_SMOOTH));
    public final BooleanStateStack lineStippleState = track(new BooleanStateStack(GL11.GL_LINE_STIPPLE, false, true));
    public final BooleanStateStack pointSmoothState = track(new BooleanStateStack(GL11.GL_POINT_SMOOTH, false, true));
    public final BooleanStateStack pointSpriteState = track(new BooleanStateStack(GL20.GL_POINT_SPRITE, false, true));
    public final BooleanStateStack vertexProgramTwoSideState = track(new BooleanStateStack(GL20.GL_VERTEX_PROGRAM_TWO_SIDE, false, true));
    public final BooleanStateStack edgeFlagState = track(new BooleanStateStack(GL11.GL_EDGE_FLAG, true, true));
    public final BooleanStateStack polygonSmoothState = track(new BooleanStateStack(GL11.GL_POLYGON_SMOOTH));
    public final BooleanStateStack polygonStippleState = track(new BooleanStateStack(GL11.GL_POLYGON_STIPPLE, false, true));
    public final BooleanStateStack multisampleState = track(new BooleanStateStack(GL13.GL_MULTISAMPLE, true));
    public final BooleanStateStack sampleAlphaToCoverageState = track(new BooleanStateStack(GL13.GL_SAMPLE_ALPHA_TO_COVERAGE));
    public final BooleanStateStack sampleAlphaToOneState = track(new BooleanStateStack(GL13.GL_SAMPLE_ALPHA_TO_ONE));
    public final BooleanStateStack sampleCoverageState = track(new BooleanStateStack(GL13.GL_SAMPLE_COVERAGE));
    public final BooleanStateStack colorLogicOpState = track(new BooleanStateStack(GL11.GL_COLOR_LOGIC_OP));
    public final BooleanStateStack indexLogicOpState = track(new BooleanStateStack(GL11.GL_INDEX_LOGIC_OP, false, true));
    public final BooleanStateStack polygonOffsetPointState = track(new BooleanStateStack(GL11.GL_POLYGON_OFFSET_POINT));
    public final BooleanStateStack polygonOffsetLineState = track(new BooleanStateStack(GL11.GL_POLYGON_OFFSET_LINE));
    public final BooleanStateStack polygonOffsetFillState = track(new BooleanStateStack(GL11.GL_POLYGON_OFFSET_FILL));
    public final LineStateStack lineState = member(new LineStateStack(StackIdAllocator.nextId()));
    public final PointStateStack pointState = member(new PointStateStack(StackIdAllocator.nextId()));
    public final IntegerStateStack hintState = member(new IntegerStateStack(0, StackIdAllocator.nextId()).restoreBit(StateSet.R_HINT));
    public final PolygonStateStack polygonState = member(new PolygonStateStack(StackIdAllocator.nextId()));
    public final StencilStateStack stencilState = member(new StencilStateStack(StackIdAllocator.nextId()));
    public int stencilBitMask = 0xFFFFFFFF;
    public final BooleanStateStack autoNormalState = track(new BooleanStateStack(GL11.GL_AUTO_NORMAL, false, true));
    public final BooleanStateStack map1Color4State = track(new BooleanStateStack(GL11.GL_MAP1_COLOR_4, false, true));
    public final BooleanStateStack map1IndexState = track(new BooleanStateStack(GL11.GL_MAP1_INDEX, false, true));
    public final BooleanStateStack map1NormalState = track(new BooleanStateStack(GL11.GL_MAP1_NORMAL, false, true));
    public final BooleanStateStack map1TextureCoord1State = track(new BooleanStateStack(GL11.GL_MAP1_TEXTURE_COORD_1, false, true));
    public final BooleanStateStack map1TextureCoord2State = track(new BooleanStateStack(GL11.GL_MAP1_TEXTURE_COORD_2, false, true));
    public final BooleanStateStack map1TextureCoord3State = track(new BooleanStateStack(GL11.GL_MAP1_TEXTURE_COORD_3, false, true));
    public final BooleanStateStack map1TextureCoord4State = track(new BooleanStateStack(GL11.GL_MAP1_TEXTURE_COORD_4, false, true));
    public final BooleanStateStack map1Vertex3State = track(new BooleanStateStack(GL11.GL_MAP1_VERTEX_3, false, true));
    public final BooleanStateStack map1Vertex4State = track(new BooleanStateStack(GL11.GL_MAP1_VERTEX_4, false, true));
    public final BooleanStateStack map2Color4State = track(new BooleanStateStack(GL11.GL_MAP2_COLOR_4, false, true));
    public final BooleanStateStack map2IndexState = track(new BooleanStateStack(GL11.GL_MAP2_INDEX, false, true));
    public final BooleanStateStack map2NormalState = track(new BooleanStateStack(GL11.GL_MAP2_NORMAL, false, true));
    public final BooleanStateStack map2TextureCoord1State = track(new BooleanStateStack(GL11.GL_MAP2_TEXTURE_COORD_1, false, true));
    public final BooleanStateStack map2TextureCoord2State = track(new BooleanStateStack(GL11.GL_MAP2_TEXTURE_COORD_2, false, true));
    public final BooleanStateStack map2TextureCoord3State = track(new BooleanStateStack(GL11.GL_MAP2_TEXTURE_COORD_3, false, true));
    public final BooleanStateStack map2TextureCoord4State = track(new BooleanStateStack(GL11.GL_MAP2_TEXTURE_COORD_4, false, true));
    public final BooleanStateStack map2Vertex3State = track(new BooleanStateStack(GL11.GL_MAP2_VERTEX_3, false, true));
    public final BooleanStateStack map2Vertex4State = track(new BooleanStateStack(GL11.GL_MAP2_VERTEX_4, false, true));
    public final BooleanStateStack[] clipPlaneStates = new BooleanStateStack[GLStateManager.MAX_CLIP_PLANES];
    public final ClipPlaneState clipPlaneState = new ClipPlaneState();
    public final FloatBuffer queryScratch = BufferUtils.createFloatBuffer(16);
    public final DoubleBuffer queryScratchDouble = BufferUtils.createDoubleBuffer(16);
    public final double[] indexedQueryScratch = new double[4];
    public final IntBuffer integer64Scratch = BufferUtils.createIntBuffer(16);
    public final IntBuffer drawBuffersScratch = BufferUtils.createIntBuffer(GLStateManager.MAX_DRAW_BUFFERS);
    public final FloatBuffer patchScratch = BufferUtils.createFloatBuffer(4);
    public final FloatBuffer viewportScratch = BufferUtils.createFloatBuffer(GLStateManager.MAX_VIEWPORTS * 4);
    public final IntBuffer scissorScratch = BufferUtils.createIntBuffer(GLStateManager.MAX_VIEWPORTS * 4);
    public final DoubleBuffer depthRangeScratch = BufferUtils.createDoubleBuffer(GLStateManager.MAX_VIEWPORTS * 2);
    public final MatrixModeStack matrixMode = member(new MatrixModeStack(StackIdAllocator.nextId()));
    public final Matrix4fStack modelViewMatrix = new Matrix4fStack(GLStateManager.MAX_MODELVIEW_STACK_DEPTH);
    public final Matrix4fStack projectionMatrix = new Matrix4fStack(GLStateManager.MAX_PROJECTION_STACK_DEPTH);
    public final BooleanStateStack[] lightStates = new BooleanStateStack[LIGHT_COUNT];
    public final LightStateStack[] lightDataStates = new LightStateStack[LIGHT_COUNT];
    public final BooleanStateStack colorMaterial = track(new BooleanStateStack(GL11.GL_COLOR_MATERIAL, false, true));
    public final IntegerStateStack colorMaterialFace = member(new IntegerStateStack(GL11.GL_FRONT_AND_BACK, StackIdAllocator.nextId()));
    public final IntegerStateStack colorMaterialParameter = member(new IntegerStateStack(GL11.GL_AMBIENT_AND_DIFFUSE, StackIdAllocator.nextId()));
    public final LightModelStateStack lightModel = member(new LightModelStateStack(StackIdAllocator.nextId()));
    public final MaterialStateStack frontMaterial = member(new MaterialStateStack(GL11.GL_FRONT, StackIdAllocator.nextId()));
    public final MaterialStateStack backMaterial = member(new MaterialStateStack(GL11.GL_BACK, StackIdAllocator.nextId()));
    public final ViewPortStateStack viewportState = member(new ViewPortStateStack(StackIdAllocator.nextId()));
    public final ScissorStateStack scissorState = member(new ScissorStateStack(StackIdAllocator.nextId()));
    public final ArrayStateStack bufferBlendEnables = member(ArrayStateStack.indexed(StackIdAllocator.nextId(), GLStateManager.MAX_DRAW_BUFFERS, StateSet.R_BUFFER_BLEND));
    public final ArrayStateStack bufferBlendFuncs = member(ArrayStateStack.indexed(StackIdAllocator.nextId(), GLStateManager.MAX_DRAW_BUFFERS * 4, StateSet.R_BUFFER_BLEND));
    public final ArrayStateStack bufferBlendEquations = member(ArrayStateStack.indexed(StackIdAllocator.nextId(), GLStateManager.MAX_DRAW_BUFFERS * 2, StateSet.R_BUFFER_BLEND));
    public final ArrayStateStack bufferColorMasks = member(ArrayStateStack.indexed(StackIdAllocator.nextId(), GLStateManager.MAX_DRAW_BUFFERS, StateSet.R_BUFFER_BLEND));
    public final ArrayStateStack viewportFloats = member(ArrayStateStack.plain(StackIdAllocator.nextId(), 4, StateSet.R_VIEWPORT_ARRAY));
    public final ArrayStateStack viewportRects = member(ArrayStateStack.indexed(StackIdAllocator.nextId(), GLStateManager.MAX_VIEWPORTS * 4, StateSet.R_VIEWPORT_ARRAY));
    public final ArrayStateStack depthRanges = member(ArrayStateStack.indexed(StackIdAllocator.nextId(), GLStateManager.MAX_VIEWPORTS * 2, StateSet.R_VIEWPORT_ARRAY));
    public final ArrayStateStack scissorRects = member(ArrayStateStack.indexed(StackIdAllocator.nextId(), GLStateManager.MAX_VIEWPORTS * 4, StateSet.R_SCISSOR_ARRAY));
    public final ArrayStateStack scissorEnables = member(ArrayStateStack.indexed(StackIdAllocator.nextId(), GLStateManager.MAX_VIEWPORTS, StateSet.R_SCISSOR_ARRAY));
    public final ArrayStateStack clipControl = member(ArrayStateStack.plain(StackIdAllocator.nextId(), 2, StateSet.R_CLIP_CONTROL));
    public final ArrayStateStack sampleCoverage = member(ArrayStateStack.plain(StackIdAllocator.nextId(), 2, StateSet.R_SAMPLE_COVERAGE));
    public static final int GENERIC_CURRENT_VALUE_SLOTS = VAOManager.MAX_ATTRIBS * 4;
    public static final int GENERIC_CURRENT_SLOTS = GENERIC_CURRENT_VALUE_SLOTS + VAOManager.MAX_ATTRIBS;
    public final ArrayStateStack genericCurrent = member(ArrayStateStack.plain(StackIdAllocator.nextId(), GENERIC_CURRENT_SLOTS, StateSet.R_GENERIC_CURRENT));
    public final IntegerStateStack clampReadColor = member(new IntegerStateStack(GL30.GL_FIXED_ONLY, StackIdAllocator.nextId()).restoreBit(StateSet.R_CLAMP_COLOR));
    public final BooleanStateStack depthClampState = track(new BooleanStateStack(GL32.GL_DEPTH_CLAMP));
    public final BooleanStateStack framebufferSrgbState = track(new BooleanStateStack(GL30.GL_FRAMEBUFFER_SRGB));
    public final BooleanStateStack programPointSizeState = track(new BooleanStateStack(GL32.GL_PROGRAM_POINT_SIZE));
    public final BooleanState cubeMapSeamlessState = new BooleanState(GL32.GL_TEXTURE_CUBE_MAP_SEAMLESS);
    public final BooleanState sampleShadingState = new BooleanState(GL40.GL_SAMPLE_SHADING);
    public final BooleanState sampleMaskState = new BooleanState(GL32.GL_SAMPLE_MASK);
    public final BooleanState primitiveRestartState = new RestartCap(GL31.GL_PRIMITIVE_RESTART);
    public final BooleanState primitiveRestartFixedIndexState = new RestartCap(GL43.GL_PRIMITIVE_RESTART_FIXED_INDEX);
    public final BooleanState debugOutputState = new BooleanState(GL43.GL_DEBUG_OUTPUT);
    public final BooleanState debugOutputSynchronousState = new BooleanState(GL43.GL_DEBUG_OUTPUT_SYNCHRONOUS);
    public int primitiveRestartIndex;
    private final int[] restartIndexBySize = new int[GLTypes.INDEX_TYPE_SLOTS];
    private int restartActiveMask;
    public int provokingVertex = GL32.GL_LAST_VERTEX_CONVENTION;
    boolean effectiveProgramFfp;
    boolean effectiveProgramFlat;
    int seenLinkEpoch;
    boolean provokingConversion;
    int provokingIn = GL32.GL_LAST_VERTEX_CONVENTION;
    int provokingOut = GL32.GL_LAST_VERTEX_CONVENTION;
    final ConvertedDraws.Scratch convertedDraws = new ConvertedDraws.Scratch();
    public static final int ALL_SAMPLES_MASK = ~0;
    public int sampleMaskValue = ALL_SAMPLES_MASK;
    public float minSampleShadingValue;
    public int patchVertices = 3;
    public final float[] patchDefaultOuterLevel = {1.0f, 1.0f, 1.0f, 1.0f};
    public final float[] patchDefaultInnerLevel = {1.0f, 1.0f};
    public int boundRenderbuffer;
    public int debugGroupDepth;
    public CharBuffer debugMessageChars;
    public final CharsetDecoder debugMessageDecoder = StandardCharsets.UTF_8.newDecoder();
    public int activeProgram = 0;
    public final IntegerStateStack programStack = member(new IntegerStateStack(0, StackIdAllocator.nextId()));
    public int listBase = 0;
    public int boundVBO;
    public int boundVAO;
    public int boundPixelUnpackBuffer;
    public int boundPixelPackBuffer;
    int suspendedPixelUnpackBuffer;
    int suspendedPixelPackBuffer;
    public int boundCopyReadBuffer;
    public int boundCopyWriteBuffer;
    public final Int2IntMap boundOtherBuffers = new Int2IntOpenHashMap();
    public final int[] uniformBufferBindings = new int[GLStateManager.INDEXED_BUFFER_SLOTS];
    public final int[] storageBufferBindings = new int[GLStateManager.INDEXED_BUFFER_SLOTS];
    public final int[] atomicCounterBufferBindings = new int[GLStateManager.INDEXED_BUFFER_SLOTS];
    public final int[] transformFeedbackBufferBindings = new int[GLStateManager.INDEXED_BUFFER_SLOTS];
    public final long[] uniformBufferRanges = new long[GLStateManager.INDEXED_BUFFER_SLOTS * 2];
    public final long[] storageBufferRanges = new long[GLStateManager.INDEXED_BUFFER_SLOTS * 2];
    public final long[] atomicCounterBufferRanges = new long[GLStateManager.INDEXED_BUFFER_SLOTS * 2];
    public final long[] transformFeedbackBufferRanges = new long[GLStateManager.INDEXED_BUFFER_SLOTS * 2];
    public PixelStoreState pixelUnpackState = PixelStoreState.DEFAULT;
    public PixelStoreState pixelPackState = PixelStoreState.DEFAULT;
    public final int[] clientAttribSavedMask = new int[GLSMAttribStack.CLIENT_ATTRIB_STACK_DEPTH];
    public final PixelStoreState[] clientAttribSavedPixelUnpack = new PixelStoreState[GLSMAttribStack.CLIENT_ATTRIB_STACK_DEPTH];
    public final PixelStoreState[] clientAttribSavedPixelPack = new PixelStoreState[GLSMAttribStack.CLIENT_ATTRIB_STACK_DEPTH];
    public final int[] clientAttribSavedUnpackBuffer = new int[GLSMAttribStack.CLIENT_ATTRIB_STACK_DEPTH];
    public final int[] clientAttribSavedPackBuffer = new int[GLSMAttribStack.CLIENT_ATTRIB_STACK_DEPTH];
    public final VAOManager.ClientArrays[] clientAttribSavedArrays = new VAOManager.ClientArrays[GLSMAttribStack.CLIENT_ATTRIB_STACK_DEPTH];
    public final int[] clientAttribSavedRestart = new int[GLSMAttribStack.CLIENT_ATTRIB_STACK_DEPTH];
    public final int[] clientAttribSavedRestartIndex = new int[GLSMAttribStack.CLIENT_ATTRIB_STACK_DEPTH];
    public int clientAttribStackPointer = 0;
    public int errorValue = GL11.GL_NO_ERROR;
    public int restoreChangedMask;
    public long restoreUnitChangedMask;
    public final BlendState vanillaBlendBefore = new BlendState();
    public final BlendState vanillaBlendAfter = new BlendState();
    public boolean vanillaBlendEnabledBefore;
    public int drawFramebuffer = 0;
    public int readFramebuffer = 0;
    public final Int2ObjectMap<int[]> framebufferTextures;
    boolean leavesOutUnbuiltDraws;

    public boolean mayLeaveOutDraw() {
        return leavesOutUnbuiltDraws && GLSMFramebuffer.framebufferState(this, drawFramebuffer).redrawnEachFrame;
    }

    public int texGenGeneration;
    public int defaultVAO;
    public final VAOManager vaos = new VAOManager(generations);
    public final StreamingVaos streamingVaos = new StreamingVaos();
    public int fontVao;
    public boolean lockBindCallback;
    public int foreignDrawDepth;
    public int internalGlDepth;
    public int internalDrawDepth;
    public int savedFilterTextureId;
    public int savedFilterMin = -1;
    public int savedFilterMag = -1;
    public float savedFilterAniso = -1.0f;
    public boolean lineQuadsActive = false;
    public boolean lineStippleActive = false;
    public int textureSupersamplingSamples = 1;
    public Instancing ffpInstancing = Instancing.NONE;
    public float lastBrightnessX;
    public float lastBrightnessY;
    public final Matrix4f multMatrix = new Matrix4f();
    public final Matrix4d conversionMatrix4d = new Matrix4d();
    public final Matrix4f conversionMatrix4f = new Matrix4f();
    public final Matrix4f gluMatrix = new Matrix4f();
    public final Matrix4f gluMatrix2 = new Matrix4f();
    public final Vector4f gluVec4 = new Vector4f();
    public final FloatBuffer gluBuffer = BufferUtils.createFloatBuffer(16);
    public final float[] texGenTempPlane = new float[4];
    public final IntBuffer shaderBuf = BufferUtils.createIntBuffer(8);
    public final FloatBuffer projectionMatrixBuffer = BufferUtils.createFloatBuffer(16);
    public final ShaderManager ffp = new ShaderManager();
    public final int[] genericCurrentIssued = new int[GENERIC_CURRENT_SLOTS];
    public int genericIssuedGeneration;

    public void resetGenericCurrent() {
        for (int i = 0; i < GENERIC_CURRENT_SLOTS; i++) genericCurrent.setInt(i, genericCurrentDefault(i));
    }

    private static int genericCurrentDefault(int slot) {
        return slot < GENERIC_CURRENT_VALUE_SLOTS && (slot & 3) == 3 ? GENERIC_CURRENT_ONE : 0;
    }

    static final int GENERIC_CURRENT_ONE = Float.floatToRawIntBits(1.0f);

    GLContextState(@Nullable GLContextState framebuffersOf) {
        final boolean shared = RENDER_BACKEND.sharesFramebuffers();
        framebufferStates = framebuffersOf != null ? framebuffersOf.framebufferStates : shared ? Int2ObjectMaps.synchronize(new Int2ObjectOpenHashMap<>()) : new Int2ObjectOpenHashMap<>();
        framebufferTextures = framebuffersOf != null ? framebuffersOf.framebufferTextures : shared ? Int2ObjectMaps.synchronize(new Int2ObjectOpenHashMap<>()) : new Int2ObjectOpenHashMap<>();
        resetGenericCurrent();
        for (int i = 0; i < GENERIC_CURRENT_SLOTS; i++) genericCurrentIssued[i] = genericCurrentDefault(i);
        clipControl.setInt(0, GL20.GL_LOWER_LEFT);
        clipControl.setInt(1, GL45.GL_NEGATIVE_ONE_TO_ONE);
        sampleCoverage.setFloat(0, 1.0f);
        allStacksBuilder.addAll(textures.idStacks());
        for (int i = 0; i < lightStates.length; i++) {
            lightStates[i] = track(new BooleanStateStack(GL11.GL_LIGHT0 + i, false, true));
        }
        for (int i = 0; i < GLStateManager.MAX_CLIP_PLANES; i++) {
            clipPlaneStates[i] = track(new ClipPlaneBooleanState(this, i, GL11.GL_CLIP_PLANE0 + i));
        }
    }

    void init() {
        for (int i = 0; i < lightDataStates.length; i++) {
            lightDataStates[i] = member(new LightStateStack(GL11.GL_LIGHT0 + i, StackIdAllocator.nextId()));
        }
        allStacksBuilder.add(ffp.normalStack);
        allStacksBuilder.add(ffp.texCoordStack);
        allStacks = allStacksBuilder.toArray(new IStateStack<?>[0]);

        final int capacity = StackIdAllocator.allocated();
        stackById = new CowStateStack<?>[capacity];
        depthsById = new CowDepths[capacity];
        restoreBitById = new int[capacity];
        restoreUnitById = new int[capacity];
        kindById = new byte[capacity];
        for (final IStateStack<?> stack : allStacks) {
            final CowStateStack<?> s = (CowStateStack<?>) stack;
            final int id = s.stackId();
            stackById[id] = s;
            depthsById[id] = s.cowDepths();
            depthsById[id].owner = this;
            restoreBitById[id] = s.restoreBit();
            restoreUnitById[id] = s.restoreUnit();
            kindById[id] = CowDispatch.kindOf(s);
        }

        genMaskById = new int[capacity];
        group(GEN_BLEND, blendState, blendMode, bufferBlendFuncs, bufferBlendEquations);
        group(GEN_COLOR_MASK, colorMask, bufferColorMasks);
        group(GEN_DEPTH, depthState, depthTest, depthClampState, depthRanges);
        group(GEN_VIEWPORT, viewportFloats, viewportRects, scissorState, scissorTest, scissorRects);
        group(GEN_STENCIL, stencilState, stencilTest);
        group(GEN_RASTER, polygonState, cullState, polygonOffsetPointState, polygonOffsetLineState, polygonOffsetFillState,
            lineState, pointState, programPointSizeState, rasterizerDiscard, clipControl, sampleCoverage, multisampleState,
            sampleAlphaToCoverageState, sampleAlphaToOneState, sampleCoverageState, ditherState, lineSmoothState, polygonSmoothState);
        group(GEN_LOGIC_OP, logicOpMode, colorLogicOpState);
        for (int i = 0; i < GLStateManager.MAX_ACTIVE_TEXTURE_UNITS; i++) group(GEN_TEXTURE, textures.getTextureUnitBindings(i));
        group(GEN_FRAMEBUFFER, drawBuffer, readBuffer, framebufferSrgbState);
        genMaskById[viewportState.stackId()] = 1 << GEN_VIEWPORT | 1 << GEN_DEPTH;
        // No trackGeneration: index 0 is stored in blendMode/scissorTest, which already bump.
        genMaskById[bufferBlendEnables.stackId()] = 1 << GEN_BLEND;
        genMaskById[scissorEnables.stackId()] = 1 << GEN_VIEWPORT;
        sampleShadingState.trackGeneration(generations, GEN_RASTER);
        sampleMaskState.trackGeneration(generations, GEN_RASTER);
        primitiveRestartState.trackGeneration(generations, GEN_RASTER);
        primitiveRestartFixedIndexState.trackGeneration(generations, GEN_RASTER);
        cubeMapSeamlessState.trackGeneration(generations, GEN_TEXTURE);

        modifiedIds = new int[GLStateManager.MAX_ATTRIB_STACK_DEPTH][allStacks.length];
        modifiedCount = new int[GLStateManager.MAX_ATTRIB_STACK_DEPTH];
    }

    void updatePrimitiveRestart() {
        final boolean fixed = primitiveRestartFixedIndexState.isEnabled();
        final boolean on = fixed || primitiveRestartState.isEnabled();
        int active = 0;
        for (int slot = 0; slot < GLTypes.INDEX_TYPE_SLOTS; slot++) {
            final int type = GLTypes.indexTypeOfSlot(slot);
            final int index = PrimitiveConverter.restartIndex(fixed, primitiveRestartIndex, type);
            restartIndexBySize[slot] = index;
            if (on && PrimitiveConverter.restartReachable(index, type)) active |= 1 << slot;
        }
        restartActiveMask = active;
    }

    public boolean restartEnabled() {
        return restartActiveMask != 0;
    }

    public boolean restartActive(int indexType) {
        return (restartActiveMask & (1 << GLTypes.indexTypeSlot(indexType))) != 0;
    }

    public int restartIndex(int indexType) {
        return restartIndexBySize[GLTypes.indexTypeSlot(indexType)];
    }

    private final class RestartCap extends BooleanState {
        RestartCap(int glCap) {
            super(glCap);
        }

        @Override
        protected void onEnabledChanged() {
            updatePrimitiveRestart();
        }
    }

    private void group(int group, CowStateStack<?>... stacks) {
        for (final CowStateStack<?> s : stacks) {
            genMaskById[s.stackId()] = 1 << group;
            if (s instanceof BooleanState b) b.trackGeneration(generations, group);
            else if (s instanceof ArrayStateStack a) a.trackGeneration(generations, group);
        }
    }
}
