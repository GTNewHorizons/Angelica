package com.gtnewhorizons.angelica.glsm;

import com.gtnewhorizons.angelica.glsm.ffp.VAOManager;
import com.gtnewhorizons.angelica.glsm.profiling.SlowFrameLog;
import com.gtnewhorizons.angelica.glsm.states.ImageUnitBinding;
import com.gtnewhorizons.angelica.glsm.testutil.Reflect;
import it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL14;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL30;
import org.lwjgl.opengl.GL33;
import org.lwjgl.opengl.GL42;

import java.nio.ByteBuffer;
import java.nio.IntBuffer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

@GLCoreTest
class DrawState_GLTest {

    private static final String WINDOW = "4,1,0,1,0,0,15,0,1,0,3,5126,0,0,0,12,0,0 gbuffers_entities";

    private final int[] textures = new int[3];
    private int program;
    private int vertexArray;
    private int buffer;
    private int secondBuffer;
    private int framebuffer;
    private int depth;

    @BeforeEach
    void setUp() {
        depth = GLSMAttribStack.pushState(StateSet.forMask(GL11.GL_COLOR_BUFFER_BIT));
        program = GlTestSupport.program("""
            #version 330 core
            layout(location = 0) in vec3 position;
            layout(location = 1) in vec4 color;
            layout(location = 3) in ivec2 light;
            out vec4 tint;
            void main() { gl_Position = vec4(position, 1.0); tint = color + vec4(light, 0, 0); }
            """, """
            #version 330 core
            in vec4 tint;
            layout(location = 0) out vec4 first;
            layout(location = 2) out vec4 second;
            void main() { first = tint; second = tint; }
            """);
        SlowFrameLog.nameProgram(program, "gbuffers_entities translucent");
        vertexArray = GLSMVertexInput.glGenVertexArrays();
        GLSMVertexInput.glBindVertexArray(vertexArray);
        buffer = GLSMBuffers.glGenBuffers();
        GLSMBuffers.glBindBuffer(GL15.GL_ARRAY_BUFFER, buffer);
        GLSMBuffers.glBufferData(GL15.GL_ARRAY_BUFFER, BufferUtils.createByteBuffer(256), GL15.GL_STATIC_DRAW);
        GLSMVertexInput.glVertexAttribPointer(0, 3, GL11.GL_FLOAT, false, 24, 0L);
        GLSMVertexInput.glEnableVertexAttribArray(0);
        GLSMPrograms.glUseProgram(program);
    }

    @AfterEach
    void cleanup() {
        Reflect.setStatic(SlowFrameLog.class, "active", null);
        SlowFrameLog.recordDraws(false);
        GLSMPrograms.glUseProgram(0);
        GLSMPrograms.glDeleteProgram(program);
        GLSMVertexInput.glBindVertexArray(0);
        GLSMVertexInput.glDeleteVertexArrays(vertexArray);
        GLSMBuffers.glBindBuffer(GL15.GL_ARRAY_BUFFER, 0);
        GLSMBuffers.glDeleteBuffers(buffer);
        if (secondBuffer != 0) GLSMBuffers.glDeleteBuffers(secondBuffer);
        GLSMTextures.glBindTexture(GL11.GL_TEXTURE_2D, 0);
        GLSMFramebuffer.glBindFramebuffer(GL30.GL_FRAMEBUFFER, 0);
        GLSMAttribStack.popStateTo(depth);
        if (framebuffer != 0) GLSMFramebuffer.glDeleteFramebuffers(framebuffer);
        for (int texture : textures) {
            if (texture != 0) GLSMTextures.glDeleteTextures(texture);
        }
    }

    private static FirstDraws startRecording() {
        SlowFrameLog.install(() -> true, () -> 3, false, states -> {});
        SlowFrameLog.recordDraws(true);
        return Reflect.get(Reflect.getStatic(SlowFrameLog.class, "active"), "firstDraws");
    }

    private static DrawState recorded(Runnable draw) {
        final FirstDraws draws = startRecording();
        draw.run();
        final List<DrawState> states = draws.replayable(3);
        assertEquals(1, states.size());
        return states.get(0);
    }

    private static List<List<Long>> pointers() {
        final List<List<Long>> pointers = new ArrayList<>();
        final List<Integer> buffers = new ArrayList<>();
        for (int i = 0; i < VAOManager.MAX_ATTRIBS; i++) {
            if (GLSMQueries.glGetVertexAttribi(i, GL20.GL_VERTEX_ATTRIB_ARRAY_ENABLED) == 0) continue;
            final int buffer = GLSMQueries.glGetVertexAttribi(i, GL15.GL_VERTEX_ATTRIB_ARRAY_BUFFER_BINDING);
            if (!buffers.contains(buffer)) buffers.add(buffer);
            final List<Long> pointer = new ArrayList<>(List.of((long) i, (long) buffers.indexOf(buffer), GLSMQueries.glGetVertexAttribPointer(i, GL20.GL_VERTEX_ATTRIB_ARRAY_POINTER)));
            for (int name : new int[] { GL20.GL_VERTEX_ATTRIB_ARRAY_SIZE, GL20.GL_VERTEX_ATTRIB_ARRAY_TYPE, GL20.GL_VERTEX_ATTRIB_ARRAY_NORMALIZED, GL30.GL_VERTEX_ATTRIB_ARRAY_INTEGER,
                GL33.GL_VERTEX_ATTRIB_ARRAY_DIVISOR, GL20.GL_VERTEX_ATTRIB_ARRAY_STRIDE }) {
                pointer.add((long) GLSMQueries.glGetVertexAttribi(i, name));
            }
            pointers.add(pointer);
        }
        return pointers;
    }

    // The recorder looks its program up right before the draw call, while the arrays of the draw are bound.
    private static List<List<Long>> pointersDuring(Runnable draw) {
        final List<List<List<Long>>> perDraw = new ArrayList<>();
        Reflect.set(startRecording(), "seenByProgram", new Int2ObjectOpenHashMap<Object>() {
            @Override
            public Object get(int program) {
                perDraw.add(pointers());
                return super.get(program);
            }
        });
        draw.run();
        assertEquals(1, perDraw.size());
        return perDraw.get(0);
    }

    private static List<Object> state() {
        final GLContextState glCtx = GLStateManager.ctx();
        final List<Object> state = new ArrayList<>(List.of(glCtx.activeProgram, glCtx.boundVAO, glCtx.boundVBO, glCtx.drawFramebuffer, glCtx.readFramebuffer, glCtx.attribDepth,
            GLSMTextures.getBoundTextureForServerState(), Arrays.toString(glCtx.drawBuffer.current().drawBuffers), glCtx.readBuffer.current().readBuffer));
        for (int i = 0; i < GLStateManager.MAX_DRAW_BUFFERS; i++) {
            state.add(GLSMEnable.isIndexedEnabled(glCtx, GL11.GL_BLEND, i));
            for (int field = 0; field < GLSMBlend.FUNC_FIELDS; field++) state.add(GLSMBlend.bufferBlendFunc(glCtx, i, field));
            state.add(GLSMBlend.bufferBlendEquation(glCtx, i, false));
            state.add(GLSMBlend.bufferBlendEquation(glCtx, i, true));
            state.add(GLSMBlend.bufferColorMask(glCtx, i));
        }
        for (int name : new int[] { GL20.GL_CURRENT_PROGRAM, GL30.GL_VERTEX_ARRAY_BINDING, GL15.GL_ARRAY_BUFFER_BINDING, GL30.GL_DRAW_FRAMEBUFFER_BINDING, GL30.GL_READ_FRAMEBUFFER_BINDING,
            GL11.GL_TEXTURE_BINDING_2D, GL20.GL_DRAW_BUFFER0, GL20.GL_DRAW_BUFFER0 + 2, GL11.GL_READ_BUFFER, GL14.GL_BLEND_SRC_RGB, GL14.GL_BLEND_DST_RGB, GL14.GL_BLEND_SRC_ALPHA, GL14.GL_BLEND_DST_ALPHA }) {
            state.add(GL11.glGetInteger(name));
        }
        state.add(GL30.glIsEnabledi(GL11.GL_BLEND, 0));
        state.add(GL30.glIsEnabledi(GL11.GL_BLEND, 2));
        return state;
    }

    private void texture(int slot, int attachment, int internalFormat, int format, int type) {
        textures[slot] = GLSMTextures.glGenTextures();
        GLSMTextures.glBindTexture(GL11.GL_TEXTURE_2D, textures[slot]);
        GLSMTextures.glTexImage2D(GL11.GL_TEXTURE_2D, 0, internalFormat, 16, 16, 0, format, type, (ByteBuffer) null);
        GLSMFramebuffer.glFramebufferTexture2D(GL30.GL_FRAMEBUFFER, attachment, GL11.GL_TEXTURE_2D, textures[slot], 0);
    }

    private void blendedInstancedTargets() {
        framebuffer = GLSMFramebuffer.glGenFramebuffers();
        GLSMFramebuffer.glBindFramebuffer(GL30.GL_FRAMEBUFFER, framebuffer);
        texture(0, GL30.GL_COLOR_ATTACHMENT0, GL11.GL_RGBA8, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE);
        texture(1, GL30.GL_COLOR_ATTACHMENT0 + 1, GL30.GL_RGBA16F, GL11.GL_RGBA, GL11.GL_FLOAT);
        texture(2, GL30.GL_DEPTH_ATTACHMENT, GL14.GL_DEPTH_COMPONENT24, GL11.GL_DEPTH_COMPONENT, GL11.GL_UNSIGNED_INT);
        GLSMFramebuffer.glDrawBuffers(new int[] { GL30.GL_COLOR_ATTACHMENT0, GL11.GL_NONE, GL30.GL_COLOR_ATTACHMENT0 + 1 });
        GLSMEnable.glEnablei(GL11.GL_BLEND, 0);
        GLSMEnable.glDisablei(GL11.GL_BLEND, 2);
        GLSMBlend.glBlendFuncSeparate(GL11.GL_SRC_ALPHA, GL11.GL_ONE_MINUS_SRC_ALPHA, GL11.GL_ONE, GL11.GL_ZERO);
        GLSMBlend.glColorMaski(2, true, true, false, false);
        GLSMVertexInput.glVertexAttribPointer(1, 4, GL11.GL_UNSIGNED_BYTE, true, 24, 12L);
        GLSMVertexInput.glVertexAttribDivisor(1, 1);
        GLSMVertexInput.glEnableVertexAttribArray(1);
        GLSMVertexInput.glVertexAttribIPointer(3, 2, GL11.GL_SHORT, 24, 16L);
        GLSMVertexInput.glEnableVertexAttribArray(3);
    }

    private void useOtherState() {
        GLSMFramebuffer.glBindFramebuffer(GL30.GL_FRAMEBUFFER, 0);
        GLSMVertexInput.glBindVertexArray(0);
        GLSMPrograms.glUseProgram(0);
        GLSMEnable.glEnable(GL11.GL_BLEND);
        GLSMBlend.glBlendFuncSeparate(GL11.GL_ONE, GL11.GL_ONE, GL11.GL_ZERO, GL11.GL_ONE);
        GLSMBlend.glColorMask(true, false, true, false);
    }

    private void assertDrawnAgainAsRecorded(DrawState first) {
        assertEquals(first, DrawState.decode(first.encode()));
        assertEquals(first, unchanged(first), "over the recorded state");
        useOtherState();
        assertEquals(first, unchanged(first), "over another state");
        assertEquals(GL11.GL_NO_ERROR, GLSMQueries.glGetError());
    }

    private DrawState unchanged(DrawState first) {
        final List<Object> before = state();
        final DrawState again = recorded(() -> first.draw(program));
        assertEquals(before, state());
        return again;
    }

    @Test
    void aBlendedInstancedDrawToSeveralTargetsIsDrawnAgain() {
        blendedInstancedTargets();
        final DrawState first = recorded(() -> GLSMDraws.glDrawArraysInstanced(GL11.GL_TRIANGLES, 0, 3, 2));
        assertEquals("gbuffers_entities translucent", first.program());
        assertEquals("TRIANGLES; blend SRC_ALPHA ONE_MINUS_SRC_ALPHA ONE ZERO / off; mask rgba/rg; targets RGBA8 RGBA16F and DEPTH24; vertex 0:3xFLOAT@0/24 1:4xUNSIGNED_BYTE@12/24 normalized instanced 3:2xSHORT@16/24 integer", first.text());
        assertDrawnAgainAsRecorded(first);
    }

    @Test
    void aDrawToTheWindowIsDrawnAgain() {
        final DrawState first = recorded(() -> GLSMDraws.glDrawArrays(GL11.GL_TRIANGLE_STRIP, 0, 3));
        assertTrue(first.text().startsWith("TRIANGLE_STRIP; "), first.text());
        assertTrue(first.text().endsWith("; targets window; vertex 0:3xFLOAT@0/24"), first.text());
        assertDrawnAgainAsRecorded(first);
    }

    @Test
    void anInterleavedLayoutIsDrawnAgainWithTheSamePointers() {
        GLSMVertexInput.glVertexAttribPointer(0, 3, GL11.GL_FLOAT, false, 28, 0L);
        GLSMVertexInput.glVertexAttribPointer(1, 4, GL11.GL_UNSIGNED_BYTE, true, 28, 12L);
        GLSMVertexInput.glVertexAttribIPointer(3, 2, GL11.GL_SHORT, 28, 16L);
        GLSMVertexInput.glVertexAttribPointer(4, 3, GL11.GL_BYTE, true, 28, 20L);
        secondBuffer = GLSMBuffers.glGenBuffers();
        GLSMBuffers.glBindBuffer(GL15.GL_ARRAY_BUFFER, secondBuffer);
        GLSMBuffers.glBufferData(GL15.GL_ARRAY_BUFFER, BufferUtils.createByteBuffer(64), GL15.GL_STATIC_DRAW);
        GLSMVertexInput.glVertexAttribPointer(5, 2, GL30.GL_HALF_FLOAT, false, 8, 2L);
        GLSMVertexInput.glVertexAttribDivisor(5, 1);
        for (int location : new int[] { 1, 3, 4, 5 }) GLSMVertexInput.glEnableVertexAttribArray(location);
        final Runnable draw = () -> GLSMDraws.glDrawArraysInstanced(GL11.GL_TRIANGLES, 0, 3, 2);
        final DrawState first = recorded(draw);
        final List<List<Long>> pointers = pointersDuring(draw);
        assertEquals(5, pointers.size());
        assertEquals(pointers, pointersDuring(() -> DrawState.decode(first.encode()).draw(program)));
        assertTrue(first.text().endsWith("; vertex 0:3xFLOAT@0/28 1:4xUNSIGNED_BYTE@12/28 normalized 3:2xSHORT@16/28 integer 4:3xBYTE@20/28 normalized 5:2xHALF_FLOAT@2/8 instanced buffer 1"), first.text());
        assertDrawnAgainAsRecorded(first);
    }

    @Test
    void clientArraysAreDrawnAgainFromBuffersOfTheirOwn() {
        GLSMBuffers.glBindBuffer(GL15.GL_ARRAY_BUFFER, 0);
        GLSMVertexInput.glVertexAttribPointer(0, 3, GL11.GL_FLOAT, false, 24, BufferUtils.createByteBuffer(74));
        GLSMVertexInput.glVertexAttribPointer(1, 4, GL11.GL_UNSIGNED_BYTE, true, 24, BufferUtils.createByteBuffer(72));
        GLSMVertexInput.glEnableVertexAttribArray(1);
        final DrawState first = recorded(() -> GLSMDraws.glDrawArrays(GL11.GL_TRIANGLES, 0, 3));
        assertTrue(first.text().endsWith("; vertex 0:3xFLOAT@0/24 1:4xUNSIGNED_BYTE@2/24 normalized buffer 1"), first.text());
        assertDrawnAgainAsRecorded(first);
    }

    @Test
    void aFailedDrawLeavesTheStateAsItWas() {
        useOtherState();
        final List<Object> before = state();
        final DrawState unknownFormat = new DrawState("x", GL11.GL_TRIANGLES, false, List.of(new DrawState.Target(0, DrawState.UNKNOWN_FORMAT, 15, null)), 0, List.of());
        assertThrows(NullPointerException.class, () -> unknownFormat.draw(program));
        assertEquals(before, state());
    }

    private static List<Integer> texels(int texture) {
        final IntBuffer texels = BufferUtils.createIntBuffer(4);
        RenderSystem.memoryBarrier(GL42.GL_TEXTURE_UPDATE_BARRIER_BIT);
        GLSMTextures.glBindTexture(GL11.GL_TEXTURE_2D, texture);
        GLSMTextures.glGetTexImage(GL11.GL_TEXTURE_2D, 0, GL30.GL_RED_INTEGER, GL11.GL_UNSIGNED_INT, texels);
        return List.of(texels.get(0), texels.get(1), texels.get(2), texels.get(3));
    }

    @Test
    void aProgramThatStoresToAnImageIsDrawnWithoutChangingIt() {
        assumeTrue(GLStateManager.capabilities.OpenGL42 && GL11.glGetInteger(GL42.GL_MAX_VERTEX_IMAGE_UNIFORMS) > 0, "no image stores in the vertex stage");
        final int storing = GlTestSupport.program("""
            #version 420 core
            layout(location = 0) in vec3 position;
            layout(r32ui, binding = 1) uniform uimage2D voxels;
            void main() { imageStore(voxels, ivec2(gl_VertexID, 0), uvec4(7u)); gl_Position = vec4(position, 1.0); }
            """, GlTestSupport.TRIVIAL_FS);
        textures[0] = GLSMTextures.glGenTextures();
        GLSMTextures.glBindTexture(GL11.GL_TEXTURE_2D, textures[0]);
        GLSMTextures.glTexStorage2D(GL11.GL_TEXTURE_2D, 1, GL30.GL_R32UI, 4, 1);
        GLSMTextures.glTexSubImage2D(GL11.GL_TEXTURE_2D, 0, 0, 0, 4, 1, GL30.GL_RED_INTEGER, GL11.GL_UNSIGNED_INT, BufferUtils.createIntBuffer(4));
        GLSMTextures.glBindImageTexture(1, textures[0], 0, true, 0, GL15.GL_READ_WRITE, GL30.GL_R32UI);
        try {
            final ImageUnitBinding bound = GLSMTextures.getImageUnitBinding(1).copy();
            DrawState.decode(WINDOW).draw(storing);
            assertEquals(List.of(0, 0, 0, 0), texels(textures[0]));
            assertTrue(bound.sameAs(GLSMTextures.getImageUnitBinding(1)));
            assertEquals(textures[0], GL30.glGetInteger(GL42.GL_IMAGE_BINDING_NAME, 1));
            assertEquals(GL15.GL_READ_WRITE, GL30.glGetInteger(GL42.GL_IMAGE_BINDING_ACCESS, 1));
            GLSMPrograms.glUseProgram(storing);
            GLSMDraws.glDrawArrays(GL11.GL_TRIANGLES, 0, 3);
            assertEquals(List.of(7, 7, 7, 0), texels(textures[0]), "an ordinary draw stores");
        } finally {
            GLSMTextures.glBindImageTexture(1, 0, 0, false, 0, GL15.GL_READ_ONLY, GL30.GL_R8);
            GLSMPrograms.glUseProgram(0);
            GLSMPrograms.glDeleteProgram(storing);
        }
    }

    @ParameterizedTest
    @ValueSource(booleans = { true, false })
    void newStatesAreSavedWithoutASlowFrameOnlyWhereEveryDrawIsSaved(boolean everyDraw) {
        final List<List<Integer>> savedModes = new ArrayList<>();
        SlowFrameLog.install(() -> false, () -> 3, everyDraw, states -> savedModes.add(states.stream().map(DrawState::mode).toList()));
        SlowFrameLog.recordDraws(true);
        GLSMDraws.glDrawArrays(GL11.GL_TRIANGLES, 0, 3);
        SlowFrameLog.onLoopStart(0, false);
        GLSMDraws.glDrawArrays(GL11.GL_TRIANGLES, 0, 3);
        SlowFrameLog.onLoopStart(0, false);
        final List<Integer> first = List.of(GL11.GL_TRIANGLES);
        assertEquals(everyDraw ? List.of(first) : List.of(), savedModes);
        GLSMDraws.glDrawArrays(GL11.GL_TRIANGLE_STRIP, 0, 3);
        SlowFrameLog.recordDraws(false);
        assertEquals(everyDraw ? List.of(first, List.of(GL11.GL_TRIANGLE_STRIP, GL11.GL_TRIANGLES)) : List.of(), savedModes, "recording stops before the next frame");
    }

    @Test
    void fixedFunctionAndUnnamedProgramsAreNotReplayable() {
        SlowFrameLog.install(() -> true, () -> 3, false, states -> {});
        SlowFrameLog.recordDraws(true);
        SlowFrameLog.forgetProgram(program);
        GLSMDraws.glDrawArrays(GL11.GL_TRIANGLES, 0, 3);
        GLSMPrograms.glUseProgram(0);
        GLSMDraws.glDrawArrays(GL11.GL_TRIANGLES, 0, 3);
        final FirstDraws draws = Reflect.get(Reflect.getStatic(SlowFrameLog.class, "active"), "firstDraws");
        final StringBuilder line = new StringBuilder();
        draws.append(line, 3);
        assertTrue(line.toString().contains("frames ago " + program + " (first draw; ") && line.toString().contains("fixed function (first draw; "), line.toString());
        assertEquals(List.of(), draws.replayable(3));
    }

    @ParameterizedTest
    @ValueSource(strings = { "", "gbuffers_entities", "4,1,0,1,0,0,15,0,0", "4,1,0,1,0,0,15,0,0 ", "4,1,0,1,0,0,15,0 gbuffers_entities", "4,1,0,1,0,0,15,0,0,7 gbuffers_entities",
        "4,1,x,1,0,0,15,0,0 gbuffers_entities", "4,2,0,1,0,0,15,0,0 gbuffers_entities", "99,1,0,1,0,0,15,0,0 gbuffers_entities", "4,0,0,1,0,12345,15,0,0 gbuffers_entities",
        "4,0,0,1,8,32856,15,0,0 gbuffers_entities", "4,1,0,1,0,0,15,1,5,1,1,1,32774,32774,0 gbuffers_entities", "4,1,0,1,0,0,15,0,1,16,3,5126,0,0,0,12,0,0 gbuffers_entities", "4,1,0,1,0,0,15,0,1,0,5,5126,0,0,0,12,0,0 gbuffers_entities",
        "4,1,0,1,0,0,15,0,1,0,3,5126,0,0,0,0,0,0 gbuffers_entities", "4,1,0,1,0,0,15,0,1,0,3,5126,0,0,0,12,16,0 gbuffers_entities", "4,1,0,1,0,0,15,0,1,0,3,5126,0,0,0,12,0,-1 gbuffers_entities",
        "4,1,0,1,0,0,15,0,1,0,3,5126,0,0,0,12,0,1048576 gbuffers_entities", "4,1,0,1,0,0,15,0,1,0,3,5126,0,0,0 gbuffers_entities",
        "4,1,0,1,0,0,15,0,3,0,3,5126,0,0,0,1,4,5121,1,0,0,2,2,5126,0,0,0 gbuffers_entities" })
    void malformedTextIsRefused(String text) {
        assertNull(DrawState.decode(text));
        assertEquals(WINDOW, DrawState.decode(WINDOW).encode());
    }
}
