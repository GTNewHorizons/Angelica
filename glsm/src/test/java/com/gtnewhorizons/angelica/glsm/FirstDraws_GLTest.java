package com.gtnewhorizons.angelica.glsm;

import com.gtnewhorizons.angelica.glsm.ffp.VAOManager;
import com.gtnewhorizons.angelica.glsm.profiling.SlowFrameLog;
import com.gtnewhorizons.angelica.glsm.stacks.ArrayStateStack;
import com.gtnewhorizons.angelica.glsm.texture.TextureInfoCache;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL30;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

@GLCoreTest
class FirstDraws_GLTest {

    private static final int PROGRAM = 900_001;
    private static final int COLOR_A = 900_011;
    private static final int COLOR_B = 900_012;
    private static final int COLOR_FLOAT = 900_013;
    private static final int DEPTH = 900_014;
    private static final String NOTHING = " | no new draw states in the last 4 frames";
    private static final String OPAQUE = "blend off; mask rgba; targets RGBA8; vertex 0:3xFLOAT@0/12; depth off, cull off)";

    private final FirstDraws draws = new FirstDraws();
    private GLContextState glCtx;
    private int mode = GL11.GL_TRIANGLES;

    @BeforeEach
    void setUp() {
        glCtx = GLStateManager.enterWorkerContext();
        glCtx.vaos.init(1);
        glCtx.vaos.setAttribute(0, 3, GL11.GL_FLOAT, false, 12, 0L, 7);
        glCtx.vaos.enableAttribute(0);
        texture(COLOR_A, GL11.GL_RGBA8);
        texture(COLOR_B, GL11.GL_RGBA8);
        texture(COLOR_FLOAT, GL30.GL_RGBA16F);
        texture(DEPTH, GL30.GL_DEPTH_COMPONENT32F);
        target(1, COLOR_A);
        program(PROGRAM);
    }

    @AfterEach
    void leaveContext() {
        SlowFrameLog.forgetProgram(PROGRAM);
        GLStateManager.exitWorkerContext();
    }

    private static void texture(int id, int format) {
        TextureInfoCache.INSTANCE.onTextureImage2D(id, GL11.GL_TEXTURE_2D, 0, format, 16, 16);
    }

    private void target(int framebuffer, int texture) {
        target(framebuffer, texture, 0);
    }

    private void target(int framebuffer, int texture, int depth) {
        final int[] slots = new int[18];
        slots[0] = texture;
        slots[GLSMTextureLifetime.DEPTH_SLOT] = depth;
        glCtx.framebufferTextures.put(framebuffer, slots);
        glCtx.drawFramebuffer = framebuffer;
        glCtx.drawBuffer.setCurrent(GLSMFramebuffer.framebufferState(glCtx, framebuffer));
        glCtx.generations[GLContextState.GEN_FRAMEBUFFER]++;
    }

    private void program(int program) {
        glCtx.effectiveProgram = program;
        glCtx.generations[GLContextState.GEN_SHADER]++;
    }

    private void blend(boolean enabled, int src, int dst) {
        glCtx.blendMode.storeEnabled(enabled);
        glCtx.blendState.setAll(src, dst, src, dst);
        glCtx.generations[GLContextState.GEN_BLEND]++;
    }

    private void frames(int count) {
        for (int i = 0; i < count; i++) draws.nextFrame();
    }

    private String drawn() {
        draws.note(glCtx, mode);
        return text(3);
    }

    private String text(int renderAhead) {
        final StringBuilder line = new StringBuilder();
        draws.append(line, renderAhead);
        return line.toString();
    }

    private static String states(String... states) {
        return " | new draw states (render-ahead 3): " + String.join("; ", states);
    }

    @Test
    void theFirstDrawNamesItsStateAndARepeatIsSilent() {
        assertEquals(states("0 frames ago 900001 (first draw; TRIANGLES; " + OPAQUE), drawn());
        frames(4);
        program(PROGRAM);
        assertEquals(NOTHING, drawn());
    }

    @Test
    void aNewBlendIsNamedAndFactorsOfADisabledBlendDoNotCount() {
        drawn();
        frames(4);
        blend(false, GL11.GL_ONE, GL11.GL_ONE);
        assertEquals(NOTHING, drawn());
        blend(true, GL11.GL_SRC_ALPHA, GL11.GL_ONE_MINUS_SRC_ALPHA);
        assertEquals(states("0 frames ago 900001 (new blend; TRIANGLES; blend SRC_ALPHA ONE_MINUS_SRC_ALPHA SRC_ALPHA ONE_MINUS_SRC_ALPHA; mask rgba; targets RGBA8; vertex 0:3xFLOAT@0/12; depth off, cull off)"), drawn());
    }

    @Test
    void targetsCountByFormatNotByFramebuffer() {
        drawn();
        frames(4);
        target(2, COLOR_B);
        assertEquals(NOTHING, drawn());
        target(3, COLOR_FLOAT);
        assertEquals(states("0 frames ago 900001 (new targets; TRIANGLES; blend off; mask rgba; targets RGBA16F; vertex 0:3xFLOAT@0/12; depth off, cull off)"), drawn());
    }

    @Test
    void theDepthFormatIsPartOfTheTargets() {
        drawn();
        frames(4);
        target(2, COLOR_B, DEPTH);
        assertEquals(states("0 frames ago 900001 (new targets; TRIANGLES; blend off; mask rgba; targets RGBA8 and DEPTH32F; vertex 0:3xFLOAT@0/12; depth off, cull off)"), drawn());
    }

    @Test
    void thePrimitiveModeCounts() {
        drawn();
        frames(4);
        mode = GL11.GL_LINES;
        assertEquals(states("0 frames ago 900001 (new primitive mode; LINES; " + OPAQUE), drawn());
        frames(4);
        mode = GL11.GL_TRIANGLES;
        assertEquals(NOTHING, drawn());
    }

    private static void split(ArrayStateStack perBuffer, int first, int fourth) {
        perBuffer.prepareWrite(3);
        perBuffer.setInt(0, first);
        perBuffer.splitFromFirst(1);
        perBuffer.setInt(3, fourth);
    }

    @Test
    void blendAndMaskCountOnlyForDrawBuffersInUse() {
        drawn();
        frames(4);
        split(glCtx.bufferBlendEnables, 0, 1);
        split(glCtx.bufferColorMasks, 15, 0);
        assertEquals(NOTHING, drawn());
        glCtx.colorMask.setAll(true, false, false, false);
        glCtx.generations[GLContextState.GEN_COLOR_MASK]++;
        assertEquals(states("0 frames ago 900001 (new color mask; TRIANGLES; blend off; mask r; targets RGBA8; vertex 0:3xFLOAT@0/12; depth off, cull off)"), drawn());
    }

    @Test
    void aVertexArrayKeepsItsLayoutUntilAnAttributeChanges() {
        drawn();
        frames(4);
        glCtx.vaos.onBindVertexArrayPre(2);
        glCtx.generations[GLContextState.GEN_VERTEX_INPUT]++;
        glCtx.vaos.onBindVertexArrayPre(1);
        glCtx.generations[GLContextState.GEN_VERTEX_INPUT]++;
        assertEquals(NOTHING, drawn());
        glCtx.vaos.enableAttribute(1);
        glCtx.vaos.setAttribute(1, 2, GL11.GL_FLOAT, false, 24, 12L, 7);
        assertEquals(states("0 frames ago 900001 (new vertex layout; TRIANGLES; blend off; mask rgba; targets RGBA8; vertex 0:3xFLOAT@0/12 1:2xFLOAT@0/24; depth off, cull off)"), drawn());
        frames(4);
        glCtx.vaos.setAttribBinding(1, 5);
        glCtx.vaos.setBindingDivisor(5, 1);
        assertEquals(states("0 frames ago 900001 (new vertex layout; TRIANGLES; blend off; mask rgba; targets RGBA8; vertex 0:3xFLOAT@0/12 1:2xFLOAT@0/16 instanced buffer 1; depth off, cull off)"), drawn());
        frames(4);
        final VAOManager.ClientArrays saved = new VAOManager.ClientArrays();
        glCtx.vaos.saveClientArrays(saved);
        glCtx.vaos.disableAttribute(1);
        glCtx.vaos.layoutKey();
        glCtx.vaos.restoreClientArrays(saved);
        assertEquals(NOTHING, drawn());
    }

    @Test
    void layoutsCountByFormatNotByBuffer() {
        drawn();
        frames(4);
        glCtx.vaos.setAttribute(0, 3, GL11.GL_FLOAT, false, 12, 48L, 8);
        assertEquals(NOTHING, drawn());
        glCtx.vaos.setAttribute(0, 4, GL11.GL_UNSIGNED_BYTE, true, 24, 48L, 8);
        glCtx.vaos.setDivisor(0, 1);
        assertEquals(states("0 frames ago 900001 (new vertex layout; TRIANGLES; blend off; mask rgba; targets RGBA8; vertex 0:4xUNSIGNED_BYTE@0/24 normalized instanced; depth off, cull off)"), drawn());
    }

    private static String newLayout(String arrays) {
        return states("0 frames ago 900001 (new vertex layout; TRIANGLES; blend off; mask rgba; targets RGBA8; vertex " + arrays + "; depth off, cull off)");
    }

    @Test
    void theSameArraysWithANewStrideAreANewLayout() {
        drawn();
        frames(4);
        glCtx.vaos.setAttribute(0, 3, GL11.GL_FLOAT, false, 24, 0L, 7);
        assertEquals(newLayout("0:3xFLOAT@0/24"), drawn());
        frames(4);
        glCtx.vaos.setAttribute(0, 3, GL11.GL_FLOAT, false, 0, 0L, 7);
        assertEquals(NOTHING, drawn(), "a stride of 0 means tightly packed");
    }

    private void interleaved(long position, long uv, int uvBuffer) {
        glCtx.vaos.setAttribute(0, 3, GL11.GL_FLOAT, false, 24, position, 7);
        glCtx.vaos.setAttribute(1, 2, GL11.GL_FLOAT, false, 24, uv, uvBuffer);
        glCtx.vaos.enableAttribute(1);
    }

    @Test
    void aLayoutCountsByTheOffsetsInsideTheVertexAndTheirAlignment() {
        interleaved(0L, 12L, 7);
        drawn();
        frames(4);
        interleaved(240L, 252L, 7);
        assertEquals(NOTHING, drawn(), "another place of the buffer");
        interleaved(240L, 256L, 7);
        assertEquals(newLayout("0:3xFLOAT@0/24 1:2xFLOAT@16/24"), drawn());
        frames(4);
        interleaved(241L, 253L, 7);
        assertEquals(newLayout("0:3xFLOAT@1/24 1:2xFLOAT@13/24"), drawn());
        frames(4);
        interleaved(240L, 252L, 8);
        assertEquals(newLayout("0:3xFLOAT@0/24 1:2xFLOAT@0/24 buffer 1"), drawn());
    }

    private void positionsThenColors(int vertices) {
        glCtx.vaos.setAttribute(0, 3, GL11.GL_FLOAT, false, 12, 0L, 7);
        glCtx.vaos.setAttribute(1, 3, GL11.GL_FLOAT, false, 12, vertices * 12L, 7);
        glCtx.vaos.enableAttribute(1);
    }

    @Test
    void theVertexCountOfSeparateArraysInOneBufferDoesNotCount() {
        drawn();
        frames(4);
        positionsThenColors(4);
        assertEquals(newLayout("0:3xFLOAT@0/12 1:3xFLOAT@0/12 buffer 1"), drawn());
        frames(4);
        positionsThenColors(8);
        assertEquals(NOTHING, drawn());
    }

    @Test
    void knownPartsInANewMixAreANewCombination() {
        drawn();
        blend(true, GL11.GL_ONE, GL11.GL_ONE);
        drawn();
        blend(false, GL11.GL_ONE, GL11.GL_ONE);
        target(3, COLOR_FLOAT);
        drawn();
        frames(4);
        blend(true, GL11.GL_ONE, GL11.GL_ONE);
        assertEquals(states("0 frames ago 900001 (new combination; TRIANGLES; blend ONE ONE ONE ONE; mask rgba; targets RGBA16F; vertex 0:3xFLOAT@0/12; depth off, cull off)"), drawn());
    }

    @Test
    void onlyDrawsAsOldAsTheRenderAheadLimitAreShown() {
        draws.note(glCtx, mode);
        frames(3);
        assertEquals(states("3 frames ago 900001 (first draw; TRIANGLES; " + OPAQUE), text(3));
        frames(1);
        assertEquals(NOTHING, text(3));
        assertEquals(" | new draw states (render-ahead 0): 4 frames ago 900001 (first draw; TRIANGLES; " + OPAQUE, text(0));
        frames(7);
        assertEquals(" | no new draw states in the last 11 frames", text(0));
    }

    @Test
    void depthAndCullingAreNamedAndPartsWithoutEffectDoNotCount() {
        drawn();
        frames(4);
        glCtx.depthState.setFunc(GL11.GL_LEQUAL);
        glCtx.generations[GLContextState.GEN_DEPTH]++;
        assertEquals(NOTHING, drawn(), "a depth function without a depth test");
        glCtx.depthTest.storeEnabled(true);
        glCtx.cullState.storeEnabled(true);
        glCtx.generations[GLContextState.GEN_DEPTH]++;
        assertEquals(states("0 frames ago 900001 (new fixed state; TRIANGLES; blend off; mask rgba; targets RGBA8; vertex 0:3xFLOAT@0/12; depth LEQUAL, cull BACK)"), drawn());
        frames(4);
        glCtx.depthState.setEnabled(false);
        glCtx.polygonOffsetFillState.storeEnabled(true);
        glCtx.generations[GLContextState.GEN_DEPTH]++;
        assertTrue(drawn().endsWith("; depth LEQUAL read-only, cull BACK, polygon offset)"));
        frames(4);
        glCtx.depthClampState.storeEnabled(true);
        glCtx.generations[GLContextState.GEN_DEPTH]++;
        assertTrue(drawn().endsWith("; depth LEQUAL read-only, cull BACK, polygon offset, depth clamp)"));
        frames(4);
        glCtx.clipPlaneEnabledMask = 0x85;
        assertTrue(drawn().endsWith("; depth LEQUAL read-only, cull BACK, polygon offset, clip planes 0x85, depth clamp)"));
    }

    @Test
    void aStateThatWasAlreadyDrawnAtLoadSaysSo() {
        draws.drawnAtLoad(List.of(DrawState.of(glCtx, GL11.GL_TRIANGLES, String.valueOf(PROGRAM))), List.of());
        assertTrue(drawn().contains(" 900001 (first draw, drawn at load; "));
        blend(true, GL11.GL_ONE, GL11.GL_ONE);
        assertTrue(drawn().contains(" 900001 (new blend; "));
    }

    @Test
    void onlyAnUnsavedStateIsHandedOverBeforeTheEndAndTheFirstOneUsedComesLast() {
        SlowFrameLog.nameProgram(PROGRAM, "shadow");
        final DrawState learned = DrawState.of(glCtx, mode, "shadow");
        draws.drawnAtLoad(List.of(learned), List.of(learned));
        draws.note(glCtx, mode);
        assertEquals(List.of(), draws.takeUnsaved(false));
        assertEquals(List.of(learned), draws.takeUnsaved(true));
        assertEquals(List.of(), draws.takeUnsaved(true));
        blend(true, GL11.GL_ONE, GL11.GL_ONE);
        draws.note(glCtx, mode);
        assertEquals(List.of(DrawState.of(glCtx, mode, "shadow"), learned), draws.takeUnsaved(false));
        assertEquals(List.of(), draws.takeUnsaved(true));
    }

    @Test
    void aBuiltInStateIsSavedOnlyWhenItIsUsed() {
        SlowFrameLog.nameProgram(PROGRAM, "shadow");
        final DrawState used = DrawState.of(glCtx, mode, "shadow");
        final DrawState unused = DrawState.of(glCtx, GL11.GL_LINES, "shadow");
        draws.drawnAtLoad(List.of(used, unused), List.of());
        assertEquals(List.of(), draws.takeUnsaved(true));
        draws.note(glCtx, mode);
        assertEquals(List.of(used), draws.takeUnsaved(false));
    }

    @Test
    void aDeletedProgramStartsOver() {
        drawn();
        frames(4);
        draws.forget(PROGRAM);
        assertEquals(states("0 frames ago 900001 (first draw; TRIANGLES; " + OPAQUE), drawn(), "a new program with the same id moves no generation");
    }

    @Test
    void aDispatchCountsOnce() {
        draws.noteDispatch(PROGRAM);
        draws.noteDispatch(PROGRAM);
        draws.noteDispatch(0);
        assertEquals(states("0 frames ago 900001 (first dispatch)"), text(3));
    }

    @Test
    void statesAfterTheEighthArePrintedByName() {
        for (int i = 0; i < 11; i++) draws.noteDispatch(PROGRAM + i);
        final DrawState atLoad = DrawState.of(glCtx, GL11.GL_TRIANGLES, Integer.toString(PROGRAM));
        draws.drawnAtLoad(List.of(atLoad), List.of());
        draws.note(glCtx, GL11.GL_TRIANGLES);
        final String text = text(3);
        assertEquals(states("0 frames ago 900001 (first dispatch)"), text.substring(0, text.indexOf(';')));
        assertEquals("0 frames ago 900008 (first dispatch); 900009 (first dispatch); 900010 (first dispatch); 900011 (first dispatch); 900001 (first draw, drawn at load)", text.substring(text.indexOf("0 frames ago 900008")));
    }
}
