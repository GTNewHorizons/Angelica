package com.gtnewhorizons.angelica.spirv.link;


import com.gtnewhorizons.angelica.glsm.shader.ShaderType;
import com.gtnewhorizons.angelica.spirv.reflect.BlockReflection;
import com.gtnewhorizons.angelica.spirv.reflect.ResourceCounts;
import com.gtnewhorizons.angelica.spirv.reflect.SpirvReflector;
import com.gtnewhorizons.angelica.spirv.reflect.StageReflection;
import com.gtnewhorizons.angelica.spirv.reflect.StageVariable;
import org.junit.jupiter.api.Test;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL20;
import org.lwjgl.system.MemoryUtil;
import org.lwjgl.util.shaderc.Shaderc;
import org.lwjgl.util.spvc.Spvc;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import static com.gtnewhorizons.angelica.spirv.SpirvTestShaders.compileOrFail;
import static org.junit.jupiter.api.Assertions.*;

class AttribLocationReflectionTest {

    private static StageReflection reflectionWith(StageVariable... inputs) {
        return new StageReflection(
            ResourceCounts.EMPTY, List.of(), List.of(), List.of(), List.of(), 0, List.of(),
            List.of(inputs), List.of(), -1, 0, 0, 0, 0, BlockReflection.emptyBlocks(), List.of(), false);
    }

    private static ByteBuffer spirvWithWord(int offset, int value) {
        final ByteBuffer buf = ByteBuffer.allocateDirect((offset + 1) * 4).order(ByteOrder.nativeOrder());
        buf.asIntBuffer().put(offset, value);
        return buf;
    }

    @Test
    void autoMappedAttributeIsResolved() {
        final LinkedProgram prog = new LinkedProgram(16);
        prog.vertex.spirv = spirvWithWord(2, 0);
        ProgramLinker.applyAttribLocationsAndInputMask(prog, reflectionWith(new StageVariable("vertexId", 0, 1, 2, false, 1, Spvc.SPVC_BASETYPE_FP32)));

        assertEquals(0, prog.resolvedAttribLocations.getInt("vertexId"));
        assertEquals(1, prog.vertexInputMask);
        assertEquals(-1, prog.resolvedAttribLocations.getInt("doesNotExist"));
    }

    @Test
    void explicitBindingPatchesSpirvAndResolvedMap() {
        final LinkedProgram prog = new LinkedProgram(16);
        prog.attribLocationBindings.put("vertexId", 5);
        prog.vertex.spirv = spirvWithWord(2, 0);
        ProgramLinker.applyAttribLocationsAndInputMask(prog, reflectionWith(new StageVariable("vertexId", 0, 1, 2, false, 1, Spvc.SPVC_BASETYPE_FP32)));

        assertEquals(5, prog.vertex.spirv.asIntBuffer().get(2));
        assertEquals(5, prog.resolvedAttribLocations.getInt("vertexId"));
        assertEquals(1 << 5, prog.vertexInputMask);
    }

    @Test
    void relinkRefreshesResolvedLocations() {
        final LinkedProgram prog = new LinkedProgram(16);
        prog.vertex.spirv = spirvWithWord(2, 0);
        final StageReflection vs = reflectionWith(new StageVariable("vertexId", 0, 1, 2, false, 1, Spvc.SPVC_BASETYPE_FP32));
        ProgramLinker.applyAttribLocationsAndInputMask(prog, vs);
        assertEquals(0, prog.resolvedAttribLocations.getInt("vertexId"));

        prog.attribLocationBindings.put("vertexId", 3);
        prog.vertex.spirv = spirvWithWord(2, 0);
        ProgramLinker.applyAttribLocationsAndInputMask(prog, vs);
        assertEquals(3, prog.resolvedAttribLocations.getInt("vertexId"));
        assertEquals(1 << 3, prog.vertexInputMask);
    }

    @Test
    void activeAttribNamesComeFromReflectionOnceLinked() {
        final LinkedProgram prog = new LinkedProgram(16);
        prog.vertex.spirv = spirvWithWord(6, 1);
        final ByteBuffer buf = prog.vertex.spirv;
        buf.asIntBuffer().put(3, 0);
        ProgramLinker.applyAttribLocationsAndInputMask(prog, reflectionWith(
            new StageVariable("a_Pos", 0, 1, 3, false, 3, Spvc.SPVC_BASETYPE_FP32),
            new StageVariable("vertexId", 1, 1, 6, false, 1, Spvc.SPVC_BASETYPE_FP32)));
        prog.linked = true;

        assertEquals(List.of("a_Pos", "vertexId"), prog.getActiveAttribNames());
    }

    @Test
    void activeAttribNamesCacheInvalidatedOnRelink() {
        final LinkedProgram prog = new LinkedProgram(16);
        prog.vertex.spirv = spirvWithWord(2, 0);
        ProgramLinker.applyAttribLocationsAndInputMask(
            prog, reflectionWith(new StageVariable("first", 0, 1, 2, false, 1, Spvc.SPVC_BASETYPE_FP32)));
        prog.linked = true;
        assertEquals(List.of("first"), prog.getActiveAttribNames());

        prog.vertex.spirv = spirvWithWord(2, 0);
        ProgramLinker.applyAttribLocationsAndInputMask(
            prog, reflectionWith(new StageVariable("second", 0, 1, 2, false, 1, Spvc.SPVC_BASETYPE_FP32)));
        assertEquals(List.of("second"), prog.getActiveAttribNames());
    }

    @Test
    void variablesSharingALocationKeepTheirOwnLocationCount() {
        final ByteBuffer spirv = compileOrFail("""
            #version 450 core
            layout(location = 0) out vec2 wide[3];
            layout(location = 0, component = 2) out vec2 narrow;
            void main() {
                wide[0] = wide[1] = wide[2] = narrow = vec2(1.0);
                gl_Position = vec4(0.0);
            }
            """, Shaderc.shaderc_vertex_shader);
        try {
            final Map<String, Integer> counts = SpirvReflector.reflectStage(spirv, ShaderType.VERTEX, 0).outputs().stream()
                .collect(Collectors.toMap(StageVariable::name, StageVariable::locationCount));
            assertEquals(Map.of("wide", 3, "narrow", 1), counts);
        } finally {
            MemoryUtil.memFree(spirv);
        }
    }

    @Test
    void attribGlTypeFromReflection() {
        final LinkedProgram prog = new LinkedProgram(16);
        prog.vertex.spirv = spirvWithWord(6, 1);
        prog.vertex.spirv.asIntBuffer().put(3, 0);
        ProgramLinker.applyAttribLocationsAndInputMask(prog, reflectionWith(
            new StageVariable("vertexId", 0, 1, 3, false, 1, Spvc.SPVC_BASETYPE_FP32),
            new StageVariable("cell", 1, 1, 6, false, 3, Spvc.SPVC_BASETYPE_INT32)));

        assertEquals(GL11.GL_FLOAT, prog.getAttribGlType("vertexId"));
        assertEquals(GL20.GL_INT_VEC3, prog.getAttribGlType("cell"));
        assertEquals(GL20.GL_FLOAT_VEC4, prog.getAttribGlType("unknown"));
    }
}
