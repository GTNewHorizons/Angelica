package com.gtnewhorizons.angelica.spirv.link;

import com.gtnewhorizons.angelica.glsm.shader.ShaderType;
import it.unimi.dsi.fastutil.ints.Int2IntOpenHashMap;
import it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.ints.IntArrayList;
import it.unimi.dsi.fastutil.objects.Object2IntOpenHashMap;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL30;
import org.lwjgl.util.spvc.Spvc;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Map;

import static com.gtnewhorizons.angelica.spirv.transform.PerFrameBlockInjector.BLOCK_COUNT;
import static com.gtnewhorizons.angelica.spirv.transform.PerFrameBlockInjector.BLOCK_PER_FRAME;
import static com.gtnewhorizons.angelica.spirv.transform.PerFrameBlockInjector.BLOCK_PER_PASS;

public class LinkedProgram {
    public final StageProgram vertex;
    public final StageProgram tessControl;
    public final StageProgram tessEval;
    public final StageProgram geometry;
    public final StageProgram fragment;
    public final StageProgram compute;
    public final StageProgram[] stages;
    public StageProgram[] uniformStages = NO_STAGES;
    public boolean hasReadMovedSamplers;
    public final HashSet<String> allImageNames = new HashSet<>();
    public final IntArrayList attachedShaders = new IntArrayList();
    public boolean deletePending;
    public String infoLog = "";
    public boolean linked;
    public int glslVersion;
    public final Int2ObjectOpenHashMap<String> locationToName = new Int2ObjectOpenHashMap<>();
    public final Int2ObjectOpenHashMap<UniformMemberInfo> locationToMemberInfo = new Int2ObjectOpenHashMap<>();

    @SuppressWarnings("unchecked")
    public final Int2ObjectOpenHashMap<UniformMemberInfo>[] blockMemberInfo = new Int2ObjectOpenHashMap[] { new Int2ObjectOpenHashMap<>(), new Int2ObjectOpenHashMap<>() };
    public final UniformMemberInfo[][] blockInfoBySlot = { EMPTY_INFO, EMPTY_INFO };
    public final int[] blockSize = new int[BLOCK_COUNT];
    public final int[] blockBinding = { -1, -1 };

    public void failLink(String reason) {
        linked = false;
        infoLog = reason;
    }

    public UniformMemberInfo anyBlockMemberInfo(int loc) {
        final UniformMemberInfo m = blockMemberInfo[BLOCK_PER_FRAME].get(loc);
        return m != null ? m : blockMemberInfo[BLOCK_PER_PASS].get(loc);
    }

    public UniformMemberInfo memberInfo(int slot) {
        for (int b = 0; b < BLOCK_COUNT; b++) {
            final UniformMemberInfo info = blockInfoBySlot[b][slot];
            if (info != null) return info;
        }
        for (StageProgram stage : uniformStages) {
            final UniformMemberInfo info = stage.infoBySlot[slot];
            if (info != null) return info;
        }
        return null;
    }

    static final UniformMemberInfo[] EMPTY_INFO = new UniformMemberInfo[0];
    private static final StageProgram[] NO_STAGES = new StageProgram[0];

    public int uniformSlotCount;
    public final Int2IntOpenHashMap arrayLenByLocation = new Int2IntOpenHashMap();
    public int[] arrayIndexBySlot = EMPTY_UNITS;
    public int[] arrayLenBySlot = EMPTY_UNITS;
    public int[] floatLimitBySlot = EMPTY_UNITS;
    public final int[] vertexInputBaseType;
    public final int[] vertexInputVecSize;
    public final String[] vertexInputName;
    public final Object2IntOpenHashMap<String> attribLocationBindings = newLocMap();
    public final Object2IntOpenHashMap<String> resolvedAttribLocations = newLocMap();
    public final Object2IntOpenHashMap<String> nameToLocation = newLocMap();
    public final Object2IntOpenHashMap<String> imageTextureUnits = newLocMap();

    public static final byte LOCATION_KIND_PLAIN = 0;
    public static final byte LOCATION_KIND_SAMPLER = 1;
    public static final byte LOCATION_KIND_IMAGE = 2;
    public static final byte LOCATION_KIND_BUFFER_TEXTURE = 3;

    public final HashSet<String> allBufferTextureNames = new HashSet<>();

    public void collectBufferTextureNames() {
        allBufferTextureNames.clear();
        for (StageProgram stage : stages) {
            for (String name : stage.bufferTextureNames) if (!name.isEmpty()) allBufferTextureNames.add(name);
        }
    }

    public void setBufferTextureUnit(String name, int unit) {
        for (StageProgram stage : stages) {
            final int k = stage.bufferTextureNames.indexOf(name);
            if (k >= 0) stage.bufferTextureUnits[k] = unit;
        }
    }

    public byte[] locationKind = EMPTY_KIND;
    public String[] locationName = EMPTY_NAMES;
    public int[] locationSamplerUnit = EMPTY_UNITS;

    public static final int[] EMPTY_UNITS = new int[0];
    public static final boolean[] NO_FLAGS = new boolean[0];
    private static final byte[] EMPTY_KIND = new byte[0];
    private static final String[] EMPTY_NAMES = new String[0];

    protected static Object2IntOpenHashMap<String> newLocMap() {
        final Object2IntOpenHashMap<String> m = new Object2IntOpenHashMap<>();
        m.defaultReturnValue(-1);
        return m;
    }
    public final HashSet<String> allSamplerNames = new HashSet<>();
    public final HashSet<String> boolUniforms = new HashSet<>();
    public Map<String, int[]> uniformDefaults = Map.of();
    public List<String> activeUniformNames;
    public List<String> activeAttribNames;

    public List<String> getActiveUniformNames() {
        if (activeUniformNames == null) {
            activeUniformNames = new ArrayList<>(nameToLocation.keySet());
            Collections.sort(activeUniformNames);
        }
        return activeUniformNames;
    }
    public List<String> getActiveAttribNames() {
        if (activeAttribNames == null) {
            activeAttribNames = new ArrayList<>(linked ? resolvedAttribLocations.keySet() : attribLocationBindings.keySet());
            Collections.sort(activeAttribNames);
        }
        return activeAttribNames;
    }

    public int getAttribGlType(String name) {
        final int loc = resolvedAttribLocations.getInt(name);
        if (loc < 0 || loc >= vertexInputVecSize.length) return GL20.GL_FLOAT_VEC4;
        final int vec = Math.max(1, vertexInputVecSize[loc]);
        final int base = vertexInputBaseType[loc];
        if (base == Spvc.SPVC_BASETYPE_INT32) {
            return switch (vec) {
                case 1 -> GL11.GL_INT;
                case 2 -> GL20.GL_INT_VEC2;
                case 3 -> GL20.GL_INT_VEC3;
                default -> GL20.GL_INT_VEC4;
            };
        }
        if (base == Spvc.SPVC_BASETYPE_UINT32) {
            return switch (vec) {
                case 1 -> GL11.GL_UNSIGNED_INT;
                case 2 -> GL30.GL_UNSIGNED_INT_VEC2;
                case 3 -> GL30.GL_UNSIGNED_INT_VEC3;
                default -> GL30.GL_UNSIGNED_INT_VEC4;
            };
        }
        return switch (vec) {
            case 1 -> GL11.GL_FLOAT;
            case 2 -> GL20.GL_FLOAT_VEC2;
            case 3 -> GL20.GL_FLOAT_VEC3;
            default -> GL20.GL_FLOAT_VEC4;
        };
    }
    public int nextUniformLocation = 0;
    public int vertexInputMask;

    public void buildUniformSlotArrays() {
        final int n = nextUniformLocation;
        uniformSlotCount = n;
        for (StageProgram stage : stages) stage.infoBySlot = stage.memberInfo.isEmpty() ? EMPTY_INFO : new UniformMemberInfo[n];
        locationKind = new byte[n];
        locationName = new String[n];
        locationSamplerUnit = new int[n];
        Arrays.fill(locationSamplerUnit, -1);
        for (int loc = 0; loc < n; loc++) {
            final String name = locationToName.get(loc);
            locationName[loc] = name;
            if (name != null && allBufferTextureNames.contains(name)) {
                locationKind[loc] = LOCATION_KIND_BUFFER_TEXTURE;
            } else if (name != null && allSamplerNames.contains(name)) {
                locationKind[loc] = LOCATION_KIND_SAMPLER;
            } else if (name != null && allImageNames.contains(name)) {
                locationKind[loc] = LOCATION_KIND_IMAGE;
            } else {
                locationKind[loc] = LOCATION_KIND_PLAIN;
            }
        }
        arrayIndexBySlot = new int[n];
        arrayLenBySlot = new int[n];
        Arrays.fill(arrayLenBySlot, 1);
        for (var it = arrayLenByLocation.int2IntEntrySet().fastIterator(); it.hasNext(); ) {
            final var e = it.next();
            final int base = e.getIntKey();
            final int len = e.getIntValue();
            for (int i = 0; i < len; i++) {
                arrayLenBySlot[base + i] = len;
                arrayIndexBySlot[base + i] = i;
            }
        }
        for (int b = 0; b < BLOCK_COUNT; b++) {
            blockInfoBySlot[b] = new UniformMemberInfo[n];
            for (var it = blockMemberInfo[b].int2ObjectEntrySet().fastIterator(); it.hasNext(); ) {
                final var e = it.next();
                fillSlots(blockInfoBySlot[b], e.getIntKey(), e.getValue());
            }
        }
        int withMembers = 0;
        for (StageProgram stage : stages) if (!stage.memberInfo.isEmpty()) withMembers++;
        uniformStages = withMembers == 0 ? NO_STAGES : new StageProgram[withMembers];
        withMembers = 0;
        for (StageProgram stage : stages) if (!stage.memberInfo.isEmpty()) uniformStages[withMembers++] = stage;
        for (StageProgram stage : uniformStages) {
            for (var it = stage.memberInfo.int2ObjectEntrySet().fastIterator(); it.hasNext(); ) {
                final var e = it.next();
                fillSlots(stage.infoBySlot, e.getIntKey(), e.getValue());
            }
        }
        floatLimitBySlot = new int[n];
        for (int slot = 0; slot < n; slot++) {
            if (arrayLenBySlot[slot] > 1) {
                floatLimitBySlot[slot] = -1;
                continue;
            }
            final UniformMemberInfo info = memberInfo(slot);
            final int floats = info == null || info.arrayStride() > 0 ? 0 : info.vectorSize() * info.columns();
            floatLimitBySlot[slot] = floats > 0 ? floats : Integer.MAX_VALUE;
        }
    }

    private void fillSlots(UniformMemberInfo[] bySlot, int base, UniformMemberInfo info) {
        final int n = bySlot.length;
        if (base < 0 || base >= n) return;
        bySlot[base] = info;
        final int len = arrayLenBySlot[base];
        for (int i = 1; i < len; i++) bySlot[base + i] = info.element(i);
    }

    public LinkedProgram(int maxVertexAttribs) {
        final ShaderType[] types = ShaderType.values();
        stages = new StageProgram[types.length];
        for (ShaderType type : types) stages[type.ordinal()] = new StageProgram(type);
        vertex = stages[ShaderType.VERTEX.ordinal()];
        tessControl = stages[ShaderType.TESSELATION_CONTROL.ordinal()];
        tessEval = stages[ShaderType.TESSELATION_EVAL.ordinal()];
        geometry = stages[ShaderType.GEOMETRY.ordinal()];
        fragment = stages[ShaderType.FRAGMENT.ordinal()];
        compute = stages[ShaderType.COMPUTE.ordinal()];
        vertexInputBaseType = new int[maxVertexAttribs];
        vertexInputVecSize = new int[maxVertexAttribs];
        vertexInputName = new String[maxVertexAttribs];
    }
}
