package com.gtnewhorizons.angelica.vulkan.pipeline;

import it.unimi.dsi.fastutil.HashCommon;
import org.lwjgl.vulkan.EXTGraphicsPipelineLibrary;

import java.util.Arrays;

public final class PipelineKey {

    static final int STAGES = 0;
    private static final int VERTEX_INPUT = 1;
    private static final int TOPOLOGY = 2;
    private static final int RASTER = 3;
    static final int FORMATS = 4;
    private static final int BLEND = 5;
    private static final int COLOR_WRITE = BLEND + PipelineState.MAX_SLOTS / 2;
    private static final int LOGIC_OP = COLOR_WRITE + 1;
    private static final int LIBRARY = LOGIC_OP + 1;
    private static final int WORDS = LIBRARY + 1;

    private static final long RASTER_DEPTH_CLAMP = 1L << 2;
    private static final long RASTER_PROVOKING = 1L << 3;
    private static final int RASTER_LINE_MODE_SHIFT = 4;
    private static final long RASTER_CLIP_RANGE = 1L << 6;
    private static final int RASTER_CLIP_PLANES_SHIFT = 8;
    private static final int RASTER_POINT_SIZE_SHIFT = 32;

    private static final long LOGIC_OP_ENABLE = 1L;

    enum Library {
        VERTEX_INPUT(EXTGraphicsPipelineLibrary.VK_GRAPHICS_PIPELINE_LIBRARY_VERTEX_INPUT_INTERFACE_BIT_EXT, 1 << PipelineKey.VERTEX_INPUT | 1 << TOPOLOGY),
        PRE_RASTERIZATION(EXTGraphicsPipelineLibrary.VK_GRAPHICS_PIPELINE_LIBRARY_PRE_RASTERIZATION_SHADERS_BIT_EXT, 1 << STAGES | 1 << RASTER),
        FRAGMENT_SHADER(EXTGraphicsPipelineLibrary.VK_GRAPHICS_PIPELINE_LIBRARY_FRAGMENT_SHADER_BIT_EXT, 1 << STAGES),
        FRAGMENT_OUTPUT(EXTGraphicsPipelineLibrary.VK_GRAPHICS_PIPELINE_LIBRARY_FRAGMENT_OUTPUT_INTERFACE_BIT_EXT, 1 << FORMATS | (1 << LIBRARY) - (1 << BLEND));

        final int flag;
        private final int words;

        Library(int flag, int words) {
            this.flag = flag;
            this.words = words;
        }
    }

    final long[] words = new long[WORDS];

    public PipelineKey encode(PipelineState s) {
        final long[] w = words;
        Arrays.fill(w, 0L);
        w[STAGES] = s.stages.serial;
        w[VERTEX_INPUT] = s.vertexInput == null ? 0 : s.vertexInput.id;
        w[TOPOLOGY] = s.topologyClass;
        w[RASTER] = s.polygonMode
            | (s.depthClamp ? RASTER_DEPTH_CLAMP : 0L)
            | (s.provokingLast ? RASTER_PROVOKING : 0L)
            | (long) s.lineMode << RASTER_LINE_MODE_SHIFT
            | (s.negativeOneToOne ? RASTER_CLIP_RANGE : 0L)
            | (long) s.disabledClipPlanes << RASTER_CLIP_PLANES_SHIFT
            | (long) Float.floatToRawIntBits(s.pointSize) << RASTER_POINT_SIZE_SHIFT;
        w[FORMATS] = s.formats.id;
        for (int i = 0, slots = s.formats.colorCount(); i < slots; i++) {
            w[BLEND + i / 2] |= (long) s.blend[i] << (i % 2 * 32);
            w[COLOR_WRITE] |= (long) s.writeMask[i] << (i * 4);
        }
        if (s.logicOpEnable) w[LOGIC_OP] = LOGIC_OP_ENABLE | (long) s.logicOp << 1;
        return this;
    }

    PipelineKey library(Library library) {
        final PipelineKey key = new PipelineKey();
        for (int i = 0; i < LIBRARY; i++) {
            if ((library.words >>> i & 1) != 0) key.words[i] = words[i];
        }
        key.words[LIBRARY] = library.ordinal() + 1;
        return key;
    }

    public PipelineKey copy() {
        final PipelineKey copy = new PipelineKey();
        System.arraycopy(words, 0, copy.words, 0, WORDS);
        return copy;
    }

    public long stagesSerial() {
        return words[STAGES];
    }

    @Override
    public boolean equals(Object o) {
        return o instanceof PipelineKey k && Arrays.equals(k.words, words);
    }

    @Override
    public int hashCode() {
        return HashCommon.mix(Arrays.hashCode(words));
    }

    @Override
    public String toString() {
        return "PipelineKey" + Arrays.toString(words);
    }
}
