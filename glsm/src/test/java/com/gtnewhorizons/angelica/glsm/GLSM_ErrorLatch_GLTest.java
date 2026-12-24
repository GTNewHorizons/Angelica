package com.gtnewhorizons.angelica.glsm;

import com.gtnewhorizon.gtnhlib.client.renderer.DirectTessellator;
import com.gtnewhorizons.angelica.glsm.ffp.VAOManager;
import com.gtnewhorizons.angelica.glsm.hooks.GLSMInitConfig;
import com.gtnewhorizons.angelica.glsm.recording.ImmediateModeRecorder;
import com.gtnewhorizons.angelica.glsm.testutil.Reflect;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.lwjgl.BufferUtils;
import org.lwjgl.PointerBuffer;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL12;
import org.lwjgl.opengl.GL13;
import org.lwjgl.opengl.GL14;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL30;
import org.lwjgl.opengl.GL31;
import org.lwjgl.opengl.GL33;
import org.lwjgl.opengl.GL40;
import org.lwjgl.opengl.GL41;
import org.lwjgl.opengl.GL42;
import org.lwjgl.opengl.GL43;
import org.lwjgl.opengl.GL44;

import java.nio.ByteBuffer;
import java.nio.DoubleBuffer;
import java.nio.FloatBuffer;
import java.nio.IntBuffer;
import java.util.Arrays;
import java.util.Set;
import java.util.function.Supplier;
import java.util.stream.IntStream;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

@GLCoreTest
public class GLSM_ErrorLatch_GLTest {

    private static final int INVALID_CAP = 0xFFFF;
    private static final int PROBED_ATTRIB = 1;
    private static final int UNSPECIFIED = -1;
    private static final Runnable NOTHING = () -> {};
    private static final Supplier<Object> NO_PROBE = () -> 0;
    private static final ByteBuffer CLIENT_POINTER = BufferUtils.createByteBuffer(64);
    private static final int BAD = INVALID_CAP;
    private static final int SLOT = 3;
    private static final int MIRROR_CLAMP_EXT = 0x8742;
    private static final int MIRROR_CLAMP_TO_BORDER_EXT = 0x8912;
    private static final long RANGE = 64L;
    private static final double[] PLANE = {1.0, 0.0, 0.0, 0.5};
    private static final double[] OTHER_PLANE = {0.0, 1.0, 0.0, 0.25};

    private static int savedMode;
    private static int savedDepth;
    private static int savedName;
    private static int scratchName;
    private static int scratchList;
    private static int bufferA;
    private static int bufferB;

    private record Producer(String label, int expected, Runnable setup, Runnable trigger, Supplier<Object> probe, Runnable cleanup) {
        @Override
        public String toString() {
            return label;
        }
    }

    static Stream<Producer> producers() {
        return Stream.of(
            new Producer("glPushMatrix overflow", GL11.GL_STACK_OVERFLOW, GLSM_ErrorLatch_GLTest::fillProjectionStack, GLSMMatrices::glPushMatrix, GLSM_ErrorLatch_GLTest::projectionDepth, GLSM_ErrorLatch_GLTest::restoreProjection),
            new Producer("glPopMatrix underflow", GL11.GL_STACK_UNDERFLOW, GLSM_ErrorLatch_GLTest::emptyProjectionStack, GLSMMatrices::glPopMatrix, GLSM_ErrorLatch_GLTest::projectionDepth, GLSM_ErrorLatch_GLTest::restoreProjection),
            new Producer("glPushAttrib overflow", GL11.GL_STACK_OVERFLOW, GLSM_ErrorLatch_GLTest::fillAttribStack, () -> GLSMAttribStack.glPushAttrib(GL11.GL_ENABLE_BIT), GLSMAttribStack::getAttribDepth, GLSM_ErrorLatch_GLTest::drainAttribStack),
            new Producer("glPopAttrib underflow", GL11.GL_STACK_UNDERFLOW, GLSM_ErrorLatch_GLTest::emptyAttribStack, GLSMAttribStack::glPopAttrib, GLSMAttribStack::getAttribDepth, GLSM_ErrorLatch_GLTest::drainAttribStack),
            new Producer("glPushClientAttrib overflow", GL11.GL_STACK_OVERFLOW, GLSM_ErrorLatch_GLTest::fillClientAttribStack, () -> GLSMAttribStack.glPushClientAttrib(GL11.GL_CLIENT_PIXEL_STORE_BIT), GLSM_ErrorLatch_GLTest::clientAttribDepth, GLSM_ErrorLatch_GLTest::drainClientAttribStack),
            new Producer("glPopClientAttrib underflow", GL11.GL_STACK_UNDERFLOW, GLSM_ErrorLatch_GLTest::emptyClientAttribStack, GLSMAttribStack::glPopClientAttrib, GLSM_ErrorLatch_GLTest::clientAttribDepth, GLSM_ErrorLatch_GLTest::drainClientAttribStack),
            new Producer("glActiveTexture non-unit enum", GL11.GL_INVALID_ENUM, NOTHING, () -> GLSMTextures.glActiveTexture(GL11.GL_TEXTURE_2D), GLSMTextures::getActiveTextureUnit, NOTHING),
            new Producer("glActiveTexture past the combined unit limit", GL11.GL_INVALID_ENUM, NOTHING, () -> GLSMTextures.glActiveTexture(GL13.GL_TEXTURE0 + GLStateManager.MAX_ACTIVE_TEXTURE_UNITS), GLSMTextures::getActiveTextureUnit, NOTHING),
            new Producer("glClientActiveTexture past MAX_TEXTURE_COORDS", GL11.GL_INVALID_ENUM, NOTHING, () -> GLSMTextures.glClientActiveTexture(GL13.GL_TEXTURE0 + GLStateManager.MAX_TEXTURE_COORDS), GLSMTextures::getClientActiveTextureUnit, NOTHING),
            new Producer("glBindTextures past MAX_COMBINED_TEXTURE_IMAGE_UNITS", GL11.GL_INVALID_OPERATION, NOTHING, () -> GLSMTextures.glBindTextures(RenderSystem.getMaxCombinedTextureImageUnits() - 1, new int[] {0, 0}), GLSMTextures::getActiveTextureUnit, NOTHING),
            new Producer("glBindTextures negative first", GL11.GL_INVALID_OPERATION, NOTHING, () -> GLSMTextures.glBindTextures(-1, new int[] {0}), GLSMTextures::getActiveTextureUnit, NOTHING),
            new Producer("glBindTextureUnit past the combined unit limit", GL11.GL_INVALID_VALUE, NOTHING, () -> GLSMTextures.glBindTextureUnit(GLStateManager.MAX_ACTIVE_TEXTURE_UNITS, 0), GLSMTextures::getActiveTextureUnit, NOTHING),
            new Producer("glBindTextureUnit deleted name", GL11.GL_INVALID_OPERATION, GLSM_ErrorLatch_GLTest::deleteScratchTexture, () -> GLSMTextures.glBindTextureUnit(1, scratchName), GLSM_ErrorLatch_GLTest::unitOneBinding, NOTHING),
            new Producer("glBindTextures deleted name", GL11.GL_INVALID_OPERATION, GLSM_ErrorLatch_GLTest::deleteScratchTexture, () -> GLSMTextures.glBindTextures(1, new int[] {scratchName}), GLSM_ErrorLatch_GLTest::unitOneBinding, NOTHING),
            new Producer("glBindTexture non-target enum", GL11.GL_INVALID_ENUM, NOTHING, () -> GLSMTextures.glBindTexture(GL13.GL_TEXTURE_CUBE_MAP_POSITIVE_X, 0), GLSM_ErrorLatch_GLTest::activeUnitBinding, NOTHING),
            new Producer("glTexGeni on a unit without texgen state", GL11.GL_INVALID_OPERATION, GLSM_ErrorLatch_GLTest::activateUnitBeyondCoordUnits, () -> GLSMTexEnvGen.glTexGeni(GL11.GL_S, GL11.GL_TEXTURE_GEN_MODE, GL11.GL_OBJECT_LINEAR), GLSMTextures::getActiveTextureUnit, GLSM_ErrorLatch_GLTest::restoreActiveUnit),
            new Producer("glVertexAttribPointer negative stride", GL11.GL_INVALID_VALUE, GLSM_ErrorLatch_GLTest::bindScratchVao, () -> GLSMVertexInput.glVertexAttribPointer(PROBED_ATTRIB, 4, GL11.GL_FLOAT, false, -4, CLIENT_POINTER), GLSM_ErrorLatch_GLTest::probedAttribFormat, GLSM_ErrorLatch_GLTest::deleteScratchVao),
            new Producer("glVertexAttribPointer size 5", GL11.GL_INVALID_VALUE, GLSM_ErrorLatch_GLTest::bindScratchVao, () -> GLSMVertexInput.glVertexAttribPointer(PROBED_ATTRIB, 5, GL11.GL_FLOAT, false, 0, 0L), GLSM_ErrorLatch_GLTest::probedAttribFormat, GLSM_ErrorLatch_GLTest::deleteScratchVao),
            new Producer("glVertexAttribPointer illegal type", GL11.GL_INVALID_ENUM, GLSM_ErrorLatch_GLTest::bindScratchVao, () -> GLSMVertexInput.glVertexAttribPointer(PROBED_ATTRIB, 4, GL11.GL_BITMAP, false, 0, 0L), GLSM_ErrorLatch_GLTest::probedAttribFormat, GLSM_ErrorLatch_GLTest::deleteScratchVao),
            new Producer("glVertexAttribPointer index past max", GL11.GL_INVALID_VALUE, GLSM_ErrorLatch_GLTest::bindScratchVao, () -> GLSMVertexInput.glVertexAttribPointer(VAOManager.MAX_ATTRIBS, 4, GL11.GL_FLOAT, false, 0, 0L), GLSM_ErrorLatch_GLTest::probedAttribFormat, GLSM_ErrorLatch_GLTest::deleteScratchVao),
            new Producer("glVertexAttribPointer BGRA with a float type", GL11.GL_INVALID_OPERATION, GLSM_ErrorLatch_GLTest::bindScratchVao, () -> GLSMVertexInput.glVertexAttribPointer(PROBED_ATTRIB, GL12.GL_BGRA, GL11.GL_FLOAT, true, 0, 0L), GLSM_ErrorLatch_GLTest::probedAttribFormat, GLSM_ErrorLatch_GLTest::deleteScratchVao),
            new Producer("glVertexAttribPointer BGRA unnormalized", GL11.GL_INVALID_OPERATION, GLSM_ErrorLatch_GLTest::bindScratchVao, () -> GLSMVertexInput.glVertexAttribPointer(PROBED_ATTRIB, GL12.GL_BGRA, GL11.GL_UNSIGNED_BYTE, false, 0, 0L), GLSM_ErrorLatch_GLTest::probedAttribFormat, GLSM_ErrorLatch_GLTest::deleteScratchVao),
            new Producer("glVertexAttribPointer 2_10_10_10 size 3", GL11.GL_INVALID_OPERATION, GLSM_ErrorLatch_GLTest::bindScratchVao, () -> GLSMVertexInput.glVertexAttribPointer(PROBED_ATTRIB, 3, GL33.GL_INT_2_10_10_10_REV, true, 0, 0L), GLSM_ErrorLatch_GLTest::probedAttribFormat, GLSM_ErrorLatch_GLTest::deleteScratchVao),
            new Producer("glVertexAttribPointer 10F_11F_11F size 4", GL11.GL_INVALID_OPERATION, GLSM_ErrorLatch_GLTest::bindScratchVao, () -> GLSMVertexInput.glVertexAttribPointer(PROBED_ATTRIB, 4, GL30.GL_UNSIGNED_INT_10F_11F_11F_REV, false, 0, 0L), GLSM_ErrorLatch_GLTest::probedAttribFormat, GLSM_ErrorLatch_GLTest::deleteScratchVao),
            new Producer("glVertexAttribIPointer float type", GL11.GL_INVALID_ENUM, GLSM_ErrorLatch_GLTest::bindScratchVao, () -> GLSMVertexInput.glVertexAttribIPointer(PROBED_ATTRIB, 4, GL11.GL_FLOAT, 0, 0L), GLSM_ErrorLatch_GLTest::probedAttribFormat, GLSM_ErrorLatch_GLTest::deleteScratchVao),
            new Producer("glVertexAttribDivisor index past max", GL11.GL_INVALID_VALUE, GLSM_ErrorLatch_GLTest::bindScratchVao, () -> GLSMVertexInput.glVertexAttribDivisor(VAOManager.MAX_ATTRIBS, 1), GLSM_ErrorLatch_GLTest::probedBinding, GLSM_ErrorLatch_GLTest::deleteScratchVao),
            new Producer("glBindVertexBuffer binding index past max", GL11.GL_INVALID_VALUE, GLSM_ErrorLatch_GLTest::bindScratchVao, () -> GLSMVertexInput.glBindVertexBuffer(VAOManager.MAX_ATTRIBS, 0, 0L, 16), GLSM_ErrorLatch_GLTest::probedBinding, GLSM_ErrorLatch_GLTest::deleteScratchVao),
            new Producer("glBindVertexBuffer negative offset", GL11.GL_INVALID_VALUE, GLSM_ErrorLatch_GLTest::bindScratchVao, () -> GLSMVertexInput.glBindVertexBuffer(PROBED_ATTRIB, 0, -4L, 16), GLSM_ErrorLatch_GLTest::probedBinding, GLSM_ErrorLatch_GLTest::deleteScratchVao),
            new Producer("glBindVertexBuffer negative stride", GL11.GL_INVALID_VALUE, GLSM_ErrorLatch_GLTest::bindScratchVao, () -> GLSMVertexInput.glBindVertexBuffer(PROBED_ATTRIB, 0, 0L, -4), GLSM_ErrorLatch_GLTest::probedBinding, GLSM_ErrorLatch_GLTest::deleteScratchVao),
            new Producer("glBindVertexBuffer stride past MAX_VERTEX_ATTRIB_STRIDE", GL11.GL_INVALID_VALUE, GLSM_ErrorLatch_GLTest::bindScratchVaoOnGL44, () -> GLSMVertexInput.glBindVertexBuffer(PROBED_ATTRIB, 0, 0L, maxVertexAttribStride() + 1), GLSM_ErrorLatch_GLTest::probedBinding, GLSM_ErrorLatch_GLTest::deleteScratchVao),
            new Producer("glBindVertexBuffers past MAX_VERTEX_ATTRIB_BINDINGS", GL11.GL_INVALID_OPERATION, GLSM_ErrorLatch_GLTest::bindScratchVao, () -> GLSMVertexInput.glBindVertexBuffers(PROBED_ATTRIB, VAOManager.MAX_ATTRIBS, null, null, null), GLSM_ErrorLatch_GLTest::probedBinding, GLSM_ErrorLatch_GLTest::deleteScratchVao),
            new Producer("glBindVertexBuffers negative offset", GL11.GL_INVALID_VALUE, GLSM_ErrorLatch_GLTest::bindScratchVao, () -> GLSMVertexInput.glBindVertexBuffers(PROBED_ATTRIB, new int[] {0}, pointers(-4L), new int[] {16}), GLSM_ErrorLatch_GLTest::probedBinding, GLSM_ErrorLatch_GLTest::deleteScratchVao),
            new Producer("glBindVertexBuffers negative stride", GL11.GL_INVALID_VALUE, GLSM_ErrorLatch_GLTest::bindScratchVao, () -> GLSMVertexInput.glBindVertexBuffers(PROBED_ATTRIB, new int[] {0}, pointers(0L), new int[] {-4}), GLSM_ErrorLatch_GLTest::probedBinding, GLSM_ErrorLatch_GLTest::deleteScratchVao),
            new Producer("glBindVertexBuffers stride past MAX_VERTEX_ATTRIB_STRIDE", GL11.GL_INVALID_VALUE, GLSM_ErrorLatch_GLTest::bindScratchVaoOnGL44, () -> GLSMVertexInput.glBindVertexBuffers(PROBED_ATTRIB, new int[] {0}, pointers(0L), new int[] {maxVertexAttribStride() + 1}), GLSM_ErrorLatch_GLTest::probedBinding, GLSM_ErrorLatch_GLTest::deleteScratchVao),
            new Producer("glVertexBindingDivisor binding index past max", GL11.GL_INVALID_VALUE, GLSM_ErrorLatch_GLTest::bindScratchVao, () -> GLSMVertexInput.glVertexBindingDivisor(VAOManager.MAX_ATTRIBS, 1), GLSM_ErrorLatch_GLTest::probedBinding, GLSM_ErrorLatch_GLTest::deleteScratchVao),
            new Producer("glVertexAttribFormat index past max", GL11.GL_INVALID_VALUE, GLSM_ErrorLatch_GLTest::bindScratchVao, () -> GLSMVertexInput.glVertexAttribFormat(VAOManager.MAX_ATTRIBS, 4, GL11.GL_FLOAT, false, 0), GLSM_ErrorLatch_GLTest::probedAttribSource, GLSM_ErrorLatch_GLTest::deleteScratchVao),
            new Producer("glVertexAttribFormat illegal type", GL11.GL_INVALID_ENUM, GLSM_ErrorLatch_GLTest::bindScratchVao, () -> GLSMVertexInput.glVertexAttribFormat(PROBED_ATTRIB, 4, GL11.GL_BITMAP, false, 0), GLSM_ErrorLatch_GLTest::probedAttribSource, GLSM_ErrorLatch_GLTest::deleteScratchVao),
            new Producer("glVertexAttribFormat size 5", GL11.GL_INVALID_VALUE, GLSM_ErrorLatch_GLTest::bindScratchVao, () -> GLSMVertexInput.glVertexAttribFormat(PROBED_ATTRIB, 5, GL11.GL_FLOAT, false, 0), GLSM_ErrorLatch_GLTest::probedAttribSource, GLSM_ErrorLatch_GLTest::deleteScratchVao),
            new Producer("glVertexAttribFormat BGRA unnormalized", GL11.GL_INVALID_OPERATION, GLSM_ErrorLatch_GLTest::bindScratchVao, () -> GLSMVertexInput.glVertexAttribFormat(PROBED_ATTRIB, GL12.GL_BGRA, GL11.GL_UNSIGNED_BYTE, false, 0), GLSM_ErrorLatch_GLTest::probedAttribSource, GLSM_ErrorLatch_GLTest::deleteScratchVao),
            new Producer("glVertexAttribFormat relative offset past max", GL11.GL_INVALID_VALUE, GLSM_ErrorLatch_GLTest::bindScratchVao, () -> GLSMVertexInput.glVertexAttribFormat(PROBED_ATTRIB, 4, GL11.GL_FLOAT, false, Integer.MAX_VALUE), GLSM_ErrorLatch_GLTest::probedAttribSource, GLSM_ErrorLatch_GLTest::deleteScratchVao),
            new Producer("glVertexAttribIFormat float type", GL11.GL_INVALID_ENUM, GLSM_ErrorLatch_GLTest::bindScratchVao, () -> GLSMVertexInput.glVertexAttribIFormat(PROBED_ATTRIB, 4, GL11.GL_FLOAT, 0), GLSM_ErrorLatch_GLTest::probedAttribSource, GLSM_ErrorLatch_GLTest::deleteScratchVao),
            new Producer("glVertexAttribIFormat BGRA size", GL11.GL_INVALID_VALUE, GLSM_ErrorLatch_GLTest::bindScratchVao, () -> GLSMVertexInput.glVertexAttribIFormat(PROBED_ATTRIB, GL12.GL_BGRA, GL11.GL_UNSIGNED_BYTE, 0), GLSM_ErrorLatch_GLTest::probedAttribSource, GLSM_ErrorLatch_GLTest::deleteScratchVao),
            new Producer("glVertexAttribBinding attrib index past max", GL11.GL_INVALID_VALUE, GLSM_ErrorLatch_GLTest::bindScratchVao, () -> GLSMVertexInput.glVertexAttribBinding(VAOManager.MAX_ATTRIBS, 0), GLSM_ErrorLatch_GLTest::probedAttribSource, GLSM_ErrorLatch_GLTest::deleteScratchVao),
            new Producer("glVertexAttribBinding binding index past max", GL11.GL_INVALID_VALUE, GLSM_ErrorLatch_GLTest::bindScratchVao, () -> GLSMVertexInput.glVertexAttribBinding(PROBED_ATTRIB, VAOManager.MAX_ATTRIBS), GLSM_ErrorLatch_GLTest::probedAttribSource, GLSM_ErrorLatch_GLTest::deleteScratchVao),
            new Producer("glColorPointer illegal type", GL11.GL_INVALID_ENUM, GLSM_ErrorLatch_GLTest::bindScratchVao, () -> GLSMVertexInput.glColorPointer(4, GL41.GL_FIXED, 0, 0L), GLSM_ErrorLatch_GLTest::probedColorFormat, GLSM_ErrorLatch_GLTest::deleteScratchVao),
            new Producer("glColorPointer BGRA with a float type", GL11.GL_INVALID_OPERATION, GLSM_ErrorLatch_GLTest::bindScratchVao, () -> GLSMVertexInput.glColorPointer(GL12.GL_BGRA, GL11.GL_FLOAT, 0, 0L), GLSM_ErrorLatch_GLTest::probedColorFormat, GLSM_ErrorLatch_GLTest::deleteScratchVao),
            new Producer("glVertexPointer size 1", GL11.GL_INVALID_VALUE, GLSM_ErrorLatch_GLTest::bindScratchVao, () -> GLSMVertexInput.glVertexPointer(1, GL11.GL_FLOAT, 0, 0L), GLSM_ErrorLatch_GLTest::probedPositionFormat, GLSM_ErrorLatch_GLTest::deleteScratchVao),
            new Producer("glVertexAttrib4f past the attrib limit", GL11.GL_INVALID_VALUE, NOTHING, () -> GLSMCurrentAttribs.glVertexAttrib4f(GLSMVertexInput.maxVertexAttribs, 1.0f, 2.0f, 3.0f, 4.0f), GLSM_ErrorLatch_GLTest::probedAttribFormat, NOTHING),
            new Producer("glVertexAttribI4i past the attrib limit", GL11.GL_INVALID_VALUE, NOTHING, () -> GLSMCurrentAttribs.glVertexAttribI4i(GLSMVertexInput.maxVertexAttribs, 1, 2, 3, 4), GLSM_ErrorLatch_GLTest::probedAttribFormat, NOTHING),
            new Producer("glEnableVertexAttribArray past the attrib limit", GL11.GL_INVALID_VALUE, GLSM_ErrorLatch_GLTest::bindScratchVao, () -> GLSMVertexInput.glEnableVertexAttribArray(GLSMVertexInput.maxVertexAttribs), GLSM_ErrorLatch_GLTest::probedAttribFormat, GLSM_ErrorLatch_GLTest::deleteScratchVao),
            new Producer("glDisableVertexAttribArray past the attrib limit", GL11.GL_INVALID_VALUE, GLSM_ErrorLatch_GLTest::bindScratchVao, () -> GLSMVertexInput.glDisableVertexAttribArray(GLSMVertexInput.maxVertexAttribs), GLSM_ErrorLatch_GLTest::probedAttribFormat, GLSM_ErrorLatch_GLTest::deleteScratchVao),
            new Producer("deferred-delete rescue with another target", GL11.GL_INVALID_OPERATION, GLSM_ErrorLatch_GLTest::deferDeleteScratch2D, () -> GLSMTextures.glBindTexture(GL12.GL_TEXTURE_3D, scratchName), GLSM_ErrorLatch_GLTest::activeUnitBinding, GLSMTextureLifetime::flushDeferredTextureDeletes),
            new Producer("glBindBuffer unknown target", GL11.GL_INVALID_ENUM, NOTHING, () -> GLSMBuffers.glBindBuffer(BAD, 1), () -> GLStateManager.ctx().boundOtherBuffers.get(BAD), NOTHING),
            new Producer("glClear of an unknown buffer under rasterizer discard", GL11.GL_INVALID_VALUE, () -> GLSMEnable.glEnable(GL30.GL_RASTERIZER_DISCARD), () -> GLSMFramebuffer.glClear(GL11.GL_COLOR_BUFFER_BIT | GL11.GL_ACCUM_BUFFER_BIT), NO_PROBE, () -> GLSMEnable.glDisable(GL30.GL_RASTERIZER_DISCARD)),
            new Producer("glEndList outside a list", GL11.GL_INVALID_OPERATION, NOTHING, GLSMDraws::glEndList, NO_PROBE, NOTHING),
            new Producer("nested glBegin is ignored", GL11.GL_INVALID_OPERATION, GLSM_ErrorLatch_GLTest::beginTriangle, GLSM_ErrorLatch_GLTest::nestedBeginIgnored, NO_PROBE, GLSM_ErrorLatch_GLTest::endIfInsideBegin),
            new Producer("glEnd outside glBegin", GL11.GL_INVALID_OPERATION, NOTHING, GLSMDraws::glEnd, NO_PROBE, NOTHING),
            new Producer("glGetError inside glBegin", GL11.GL_INVALID_OPERATION, GLSM_ErrorLatch_GLTest::beginTriangle, GLSM_ErrorLatch_GLTest::readErrorThenEnd, NO_PROBE, GLSM_ErrorLatch_GLTest::endIfInsideBegin),
            new Producer("glDrawElements client indices negative count", GL11.GL_INVALID_VALUE, NOTHING, () -> GLSMDraws.glDrawElements(GL11.GL_TRIANGLES, -3, GL11.GL_UNSIGNED_INT, CLIENT_POINTER), NO_PROBE, NOTHING),
            new Producer("converted glDrawElementsBaseVertex negative count", GL11.GL_INVALID_VALUE, NOTHING, () -> GLSMDraws.glDrawElementsBaseVertex(GL11.GL_QUADS, -4, GL11.GL_UNSIGNED_SHORT, 0L, 0), NO_PROBE, NOTHING),
            new Producer("glDrawBuffer bogus enum", GL11.GL_INVALID_ENUM, NOTHING, () -> GLSMFramebuffer.glDrawBuffer(INVALID_CAP), GLSM_ErrorLatch_GLTest::drawBuffer0, NOTHING),
            new Producer("glDrawBuffer GL_BACK on a framebuffer object", GL11.GL_INVALID_OPERATION, GLSM_ErrorLatch_GLTest::bindScratchFramebuffer, () -> GLSMFramebuffer.glDrawBuffer(GL11.GL_BACK), GLSM_ErrorLatch_GLTest::drawBuffer0, GLSM_ErrorLatch_GLTest::deleteScratchFramebuffer),
            new Producer("glDrawBuffers more than MAX_DRAW_BUFFERS", GL11.GL_INVALID_VALUE, GLSM_ErrorLatch_GLTest::bindScratchFramebuffer, () -> GLSMFramebuffer.glDrawBuffers(new int[GLStateManager.MAX_DRAW_BUFFERS + 1]), GLSM_ErrorLatch_GLTest::drawBuffer0, GLSM_ErrorLatch_GLTest::deleteScratchFramebuffer),
            new Producer("glDrawBuffers GL_FRONT", GL11.GL_INVALID_ENUM, NOTHING, () -> GLSMFramebuffer.glDrawBuffers(new int[] { GL11.GL_FRONT }), GLSM_ErrorLatch_GLTest::drawBuffer0, NOTHING),
            new Producer("glDrawBuffers duplicate attachment", GL11.GL_INVALID_OPERATION, GLSM_ErrorLatch_GLTest::bindScratchFramebuffer, () -> GLSMFramebuffer.glDrawBuffers(new int[] { GL30.GL_COLOR_ATTACHMENT1, GL30.GL_COLOR_ATTACHMENT1 }), GLSM_ErrorLatch_GLTest::drawBuffer0, GLSM_ErrorLatch_GLTest::deleteScratchFramebuffer),
            new Producer("glDrawBuffers attachment past MAX_DRAW_BUFFERS", GL11.GL_INVALID_OPERATION, GLSM_ErrorLatch_GLTest::bindScratchFramebuffer, () -> GLSMFramebuffer.glDrawBuffers(new int[] { GL30.GL_COLOR_ATTACHMENT0 + GLStateManager.MAX_DRAW_BUFFERS }), GLSM_ErrorLatch_GLTest::drawBuffer0, GLSM_ErrorLatch_GLTest::deleteScratchFramebuffer),
            new Producer("glReadBuffer bogus enum", GL11.GL_INVALID_ENUM, NOTHING, () -> GLSMFramebuffer.glReadBuffer(INVALID_CAP), GLSM_ErrorLatch_GLTest::readBuffer, NOTHING),
            new Producer("glReadBuffer GL_BACK on a framebuffer object", GL11.GL_INVALID_OPERATION, GLSM_ErrorLatch_GLTest::bindScratchFramebuffer, () -> GLSMFramebuffer.glReadBuffer(GL11.GL_BACK), GLSM_ErrorLatch_GLTest::readBuffer, GLSM_ErrorLatch_GLTest::deleteScratchFramebuffer),
            new Producer("glBlendFuncSeparatei buffer past MAX_DRAW_BUFFERS", GL11.GL_INVALID_VALUE, NOTHING, () -> GLSMBlend.glBlendFuncSeparatei(GLStateManager.MAX_DRAW_BUFFERS, GL11.GL_ONE, GL11.GL_ONE, GL11.GL_ONE, GL11.GL_ONE), () -> GLSMQueries.glGetInteger(GL14.GL_BLEND_SRC_RGB), NOTHING),
            new Producer("glEnablei non-indexed cap", GL11.GL_INVALID_ENUM, NOTHING, () -> GLSMEnable.glEnablei(GL11.GL_CULL_FACE, 0), () -> GLSMEnable.glIsEnabled(GL11.GL_CULL_FACE) ? 1 : 0, NOTHING),
            new Producer("glViewportIndexedf index near Integer.MAX_VALUE", GL11.GL_INVALID_VALUE, NOTHING, () -> GLSMRasterizer.glViewportIndexedf(Integer.MAX_VALUE, 1.0f, 2.0f, 3.0f, 4.0f), () -> GLSMQueries.glGetInteger(GL11.GL_VIEWPORT), NOTHING),
            new Producer("glScissorArrayv first near Integer.MAX_VALUE", GL11.GL_INVALID_VALUE, NOTHING, () -> GLSMRasterizer.glScissorArrayv(Integer.MAX_VALUE - 1, new int[] {1, 2, 3, 4, 5, 6, 7, 8}), () -> GLSMQueries.glGetInteger(GL11.GL_SCISSOR_BOX), NOTHING),
            new Producer("glDepthRangeArrayv first near Integer.MAX_VALUE", GL11.GL_INVALID_VALUE, NOTHING, () -> GLSMDepthStencilAlpha.glDepthRangeArrayv(Integer.MAX_VALUE - 1, new double[] {0.25, 0.75, 0.25, 0.75}), () -> GLSMQueries.glGetFloat(GL11.GL_DEPTH_RANGE), NOTHING),
            new Producer("glViewportArrayv with one negative width applies none", GL11.GL_INVALID_VALUE, NOTHING, () -> GLSMRasterizer.glViewportArrayv(0, new float[] {1.0f, 2.0f, 3.0f, 4.0f, 5.0f, 6.0f, -1.0f, 8.0f}), () -> GLSMQueries.glGetInteger(GL11.GL_VIEWPORT), NOTHING),
            new Producer("glViewportIndexedf index past MAX_VIEWPORTS", GL11.GL_INVALID_VALUE, NOTHING, () -> GLSMRasterizer.glViewportIndexedf(GLStateManager.MAX_VIEWPORTS, 1.0f, 2.0f, 3.0f, 4.0f), () -> GLSMQueries.glGetInteger(GL11.GL_VIEWPORT), NOTHING),
            new Producer("glPopDebugGroup underflow", GL11.GL_STACK_UNDERFLOW, NOTHING, GLSMDraws::glPopDebugGroup, () -> GLSMQueries.glGetInteger(GL43.GL_DEBUG_GROUP_STACK_DEPTH), NOTHING)
        );
    }

    private record Indexed(int target, int binding, int start, int size, int generic, int max) {}

    private static final Indexed UNIFORM = new Indexed(GL31.GL_UNIFORM_BUFFER, GL31.GL_UNIFORM_BUFFER_BINDING, GL31.GL_UNIFORM_BUFFER_START,
        GL31.GL_UNIFORM_BUFFER_SIZE, GL31.GL_UNIFORM_BUFFER_BINDING, GL31.GL_MAX_UNIFORM_BUFFER_BINDINGS);
    private static final Indexed STORAGE = new Indexed(GL43.GL_SHADER_STORAGE_BUFFER, GL43.GL_SHADER_STORAGE_BUFFER_BINDING, GL43.GL_SHADER_STORAGE_BUFFER_START,
        GL43.GL_SHADER_STORAGE_BUFFER_SIZE, GL43.GL_SHADER_STORAGE_BUFFER_BINDING, GL43.GL_MAX_SHADER_STORAGE_BUFFER_BINDINGS);
    private static final Indexed ATOMIC = new Indexed(GL42.GL_ATOMIC_COUNTER_BUFFER, GL42.GL_ATOMIC_COUNTER_BUFFER_BINDING, GL42.GL_ATOMIC_COUNTER_BUFFER_START,
        GL42.GL_ATOMIC_COUNTER_BUFFER_SIZE, GL42.GL_ATOMIC_COUNTER_BUFFER_BINDING, GL42.GL_MAX_ATOMIC_COUNTER_BUFFER_BINDINGS);
    private static final Indexed FEEDBACK = new Indexed(GL30.GL_TRANSFORM_FEEDBACK_BUFFER, GL30.GL_TRANSFORM_FEEDBACK_BUFFER_BINDING, GL30.GL_TRANSFORM_FEEDBACK_BUFFER_START,
        GL30.GL_TRANSFORM_FEEDBACK_BUFFER_SIZE, GL30.GL_TRANSFORM_FEEDBACK_BUFFER_BINDING, GL40.GL_MAX_TRANSFORM_FEEDBACK_BUFFERS);

    static Stream<Producer> rejectedValues() {
        return Stream.of(
            restoring("glDepthFunc", GL11.GL_INVALID_ENUM, () -> GLSMDepthStencilAlpha.glDepthFunc(GL11.GL_GREATER), () -> GLSMDepthStencilAlpha.glDepthFunc(BAD), () -> GLSMQueries.glGetInteger(GL11.GL_DEPTH_FUNC)),
            restoring("glAlphaFunc", GL11.GL_INVALID_ENUM, () -> GLSMDepthStencilAlpha.glAlphaFunc(GL11.GL_GREATER, 0.5f), () -> GLSMDepthStencilAlpha.glAlphaFunc(BAD, 0.25f), () -> values(GLSMQueries.glGetInteger(GL11.GL_ALPHA_TEST_FUNC), GLSMQueries.glGetFloat(GL11.GL_ALPHA_TEST_REF))),
            stencilFunc("glStencilFunc func", () -> GLSMDepthStencilAlpha.glStencilFunc(BAD, 2, 0x0F)),
            stencilFunc("glStencilFuncSeparate func", () -> GLSMDepthStencilAlpha.glStencilFuncSeparate(GL11.GL_FRONT, BAD, 2, 0x0F)),
            stencilFunc("glStencilFuncSeparate face", () -> GLSMDepthStencilAlpha.glStencilFuncSeparate(BAD, GL11.GL_LESS, 2, 0x0F)),
            stencilOp("glStencilOp sfail", () -> GLSMDepthStencilAlpha.glStencilOp(BAD, GL11.GL_KEEP, GL11.GL_KEEP)),
            stencilOp("glStencilOp dpfail", () -> GLSMDepthStencilAlpha.glStencilOp(GL11.GL_KEEP, BAD, GL11.GL_KEEP)),
            stencilOp("glStencilOp dppass", () -> GLSMDepthStencilAlpha.glStencilOp(GL11.GL_KEEP, GL11.GL_KEEP, BAD)),
            stencilOp("glStencilOpSeparate dpfail", () -> GLSMDepthStencilAlpha.glStencilOpSeparate(GL11.GL_BACK, GL11.GL_KEEP, BAD, GL11.GL_KEEP)),
            stencilOp("glStencilOpSeparate sfail", () -> GLSMDepthStencilAlpha.glStencilOpSeparate(GL11.GL_FRONT, BAD, GL11.GL_KEEP, GL11.GL_KEEP)),
            stencilOp("glStencilOpSeparate dppass", () -> GLSMDepthStencilAlpha.glStencilOpSeparate(GL11.GL_FRONT, GL11.GL_KEEP, GL11.GL_KEEP, BAD)),
            stencilOp("glStencilOpSeparate face", () -> GLSMDepthStencilAlpha.glStencilOpSeparate(BAD, GL11.GL_ZERO, GL11.GL_ZERO, GL11.GL_ZERO)),
            restoring("glStencilMaskSeparate face", GL11.GL_INVALID_ENUM, () -> GLSMDepthStencilAlpha.glStencilMaskSeparate(GL11.GL_FRONT_AND_BACK, 0x0F), () -> GLSMDepthStencilAlpha.glStencilMaskSeparate(BAD, 0xF0), GLSM_ErrorLatch_GLTest::stencilMasks),
            blendEquation("glBlendEquation", () -> GLSMBlend.glBlendEquation(BAD)),
            blendEquation("glBlendEquationSeparate rgb", () -> GLSMBlend.glBlendEquationSeparate(BAD, GL14.GL_FUNC_ADD)),
            blendEquation("glBlendEquationSeparate alpha", () -> GLSMBlend.glBlendEquationSeparate(GL14.GL_FUNC_ADD, BAD)),
            blendFunc("tryBlendFuncSeparate srcRGB", () -> GLSMBlend.tryBlendFuncSeparate(BAD, GL11.GL_ZERO, GL11.GL_ONE, GL11.GL_ZERO)),
            blendFunc("tryBlendFuncSeparate dstRGB", () -> GLSMBlend.tryBlendFuncSeparate(GL11.GL_ONE, BAD, GL11.GL_ONE, GL11.GL_ZERO)),
            blendFunc("tryBlendFuncSeparate srcAlpha", () -> GLSMBlend.tryBlendFuncSeparate(GL11.GL_ONE, GL11.GL_ZERO, BAD, GL11.GL_ZERO)),
            blendFunc("tryBlendFuncSeparate dstAlpha", () -> GLSMBlend.tryBlendFuncSeparate(GL11.GL_ONE, GL11.GL_ZERO, GL11.GL_ONE, -1)),
            restoring("glLogicOp", GL11.GL_INVALID_ENUM, () -> GLSMBlend.glLogicOp(GL11.GL_XOR), () -> GLSMBlend.glLogicOp(BAD), () -> GLSMQueries.glGetInteger(GL11.GL_LOGIC_OP_MODE)),
            pointFloat("glPointParameter negative GL_POINT_SIZE_MIN", GL14.GL_POINT_SIZE_MIN, -1.0f),
            pointFloat("glPointParameter negative GL_POINT_SIZE_MAX", GL14.GL_POINT_SIZE_MAX, -1.0f),
            pointFloat("glPointParameter negative GL_POINT_FADE_THRESHOLD_SIZE", GL14.GL_POINT_FADE_THRESHOLD_SIZE, -1.0f),
            restoring("glPointParameter sprite origin value", GL11.GL_INVALID_VALUE, () -> GLSMRasterizer.glPointParameteri(GL20.GL_POINT_SPRITE_COORD_ORIGIN, GL20.GL_LOWER_LEFT), () -> GLSMRasterizer.glPointParameteri(GL20.GL_POINT_SPRITE_COORD_ORIGIN, BAD), () -> GLSMQueries.glGetInteger(GL20.GL_POINT_SPRITE_COORD_ORIGIN)),
            restoring("glPointParameter pname", GL11.GL_INVALID_ENUM, NOTHING, () -> GLSMRasterizer.glPointParameterf(BAD, 1.0f), () -> GLSMQueries.glGetFloat(GL14.GL_POINT_SIZE_MIN)),
            lineWidth("glLineWidth zero", 0.0f),
            lineWidth("glLineWidth negative", -1.0f),
            pointSize("glPointSize zero", 0.0f),
            pointSize("glPointSize negative", -1.0f),
            restoring("glCullFace", GL11.GL_INVALID_ENUM, () -> GLSMRasterizer.glCullFace(GL11.GL_FRONT), () -> GLSMRasterizer.glCullFace(BAD), () -> GLSMQueries.glGetInteger(GL11.GL_CULL_FACE_MODE)),
            restoring("glFrontFace", GL11.GL_INVALID_ENUM, () -> GLSMRasterizer.glFrontFace(GL11.GL_CW), () -> GLSMRasterizer.glFrontFace(BAD), () -> GLSMQueries.glGetInteger(GL11.GL_FRONT_FACE)),
            hint("glHint mode", () -> GLSMRasterizer.glHint(GL11.GL_FOG_HINT, BAD)),
            hint("glHint target", () -> GLSMRasterizer.glHint(BAD, GL11.GL_FASTEST)),
            viewport("glViewport negative width", () -> GLSMRasterizer.glViewport(5, 6, -1, 8)),
            viewport("glViewport negative height", () -> GLSMRasterizer.glViewport(5, 6, 7, -1)),
            scissor("glScissor negative width", () -> GLSMRasterizer.glScissor(5, 6, -1, 8)),
            scissor("glScissor negative height", () -> GLSMRasterizer.glScissor(5, 6, 7, -1)),
            restoring("glClipPlane past MAX_CLIP_PLANES", GL11.GL_INVALID_ENUM, () -> GLSMRasterizer.glClipPlane(GL11.GL_CLIP_PLANE0, doubles(PLANE)), () -> GLSMRasterizer.glClipPlane(GL11.GL_CLIP_PLANE0 + GLStateManager.MAX_CLIP_PLANES, doubles(OTHER_PLANE)), GLSM_ErrorLatch_GLTest::clipPlane0),
            polygonMode("glPolygonMode mode", () -> GLSMRasterizer.glPolygonMode(GL11.GL_FRONT_AND_BACK, BAD)),
            polygonMode("glPolygonMode face", () -> GLSMRasterizer.glPolygonMode(BAD, GL11.GL_POINT)),
            new Producer("glPatchParameteri past GL_MAX_PATCH_VERTICES", GL11.GL_INVALID_VALUE, GLSM_ErrorLatch_GLTest::setPatchVertices, () -> GLSMDraws.glPatchParameteri(GL40.GL_PATCH_VERTICES, GLSMQueries.glGetInteger(GL40.GL_MAX_PATCH_VERTICES) + 1), () -> GLSMQueries.glGetInteger(GL40.GL_PATCH_VERTICES), GLSM_ErrorLatch_GLTest::restorePatchVertices),

            arrayTarget("glBindBufferBase non-indexed target", () -> GLSMBuffers.glBindBufferBase(GL15.GL_ARRAY_BUFFER, 0, bufferB)),
            arrayTarget("glBindBufferRange non-indexed target", () -> GLSMBuffers.glBindBufferRange(GL15.GL_ARRAY_BUFFER, 0, bufferB, 0L, RANGE)),
            indexed("glBindBufferBase uniform index", UNIFORM, () -> GLSMBuffers.glBindBufferBase(UNIFORM.target(), GLSMQueries.glGetInteger(UNIFORM.max()), bufferB)),
            indexed("glBindBufferBase uniform negative index", UNIFORM, () -> GLSMBuffers.glBindBufferBase(UNIFORM.target(), -1, bufferB)),
            indexed("glBindBufferRange uniform index", UNIFORM, () -> GLSMBuffers.glBindBufferRange(UNIFORM.target(), GLSMQueries.glGetInteger(UNIFORM.max()), bufferB, 0L, RANGE)),
            indexed("glBindBufferRange zero size", UNIFORM, () -> GLSMBuffers.glBindBufferRange(UNIFORM.target(), SLOT, bufferB, 0L, 0L)),
            indexed("glBindBufferRange negative size", UNIFORM, () -> GLSMBuffers.glBindBufferRange(UNIFORM.target(), SLOT, bufferB, 0L, -4L)),
            indexed("glBindBufferRange uniform offset alignment", UNIFORM, () -> GLSMBuffers.glBindBufferRange(UNIFORM.target(), SLOT, bufferB, 1L, RANGE)),
            indexed("glBindBufferRange negative aligned offset", UNIFORM, () -> GLSMBuffers.glBindBufferRange(UNIFORM.target(), SLOT, bufferB, -uniformAlignment(), RANGE)),
            indexed("glBindBufferBase storage index", STORAGE, () -> GLSMBuffers.glBindBufferBase(STORAGE.target(), GLSMQueries.glGetInteger(STORAGE.max()), bufferB)),
            indexed("glBindBufferRange storage offset alignment", STORAGE, () -> GLSMBuffers.glBindBufferRange(STORAGE.target(), SLOT, bufferB, 1L, RANGE)),
            indexed("glBindBufferBase atomic index", ATOMIC, () -> GLSMBuffers.glBindBufferBase(ATOMIC.target(), GLSMQueries.glGetInteger(ATOMIC.max()), bufferB)),
            indexed("glBindBufferRange atomic offset alignment", ATOMIC, () -> GLSMBuffers.glBindBufferRange(ATOMIC.target(), SLOT, bufferB, 2L, RANGE)),
            indexed("glBindBufferBase feedback index", FEEDBACK, () -> GLSMBuffers.glBindBufferBase(FEEDBACK.target(), GLSMQueries.glGetInteger(FEEDBACK.max()), bufferB)),
            indexed("glBindBufferRange feedback offset alignment", FEEDBACK, () -> GLSMBuffers.glBindBufferRange(FEEDBACK.target(), SLOT, bufferB, 2L, RANGE)),
            indexed("glBindBufferRange feedback size alignment", FEEDBACK, () -> GLSMBuffers.glBindBufferRange(FEEDBACK.target(), SLOT, bufferB, 0L, RANGE - 2)),

            texParameter("GL_TEXTURE_MIN_FILTER", GL11.GL_TEXTURE_MIN_FILTER, GL11.GL_LINEAR, BAD),
            texParameter("GL_TEXTURE_MAG_FILTER mipmap filter", GL11.GL_TEXTURE_MAG_FILTER, GL11.GL_NEAREST, GL11.GL_LINEAR_MIPMAP_LINEAR),
            texParameter("GL_TEXTURE_WRAP_S", GL11.GL_TEXTURE_WRAP_S, GL12.GL_CLAMP_TO_EDGE, BAD),
            texParameter("GL_TEXTURE_WRAP_T", GL11.GL_TEXTURE_WRAP_T, GL12.GL_CLAMP_TO_EDGE, GL11.GL_LINEAR),
            texParameter("GL_TEXTURE_WRAP_R", GL12.GL_TEXTURE_WRAP_R, GL12.GL_CLAMP_TO_EDGE, BAD),
            texParameter("GL_TEXTURE_COMPARE_MODE", GL14.GL_TEXTURE_COMPARE_MODE, GL14.GL_COMPARE_R_TO_TEXTURE, BAD),
            texParameter("GL_TEXTURE_COMPARE_FUNC", GL14.GL_TEXTURE_COMPARE_FUNC, GL11.GL_GREATER, BAD),
            texParameter("GL_TEXTURE_SWIZZLE_R", GL33.GL_TEXTURE_SWIZZLE_R, GL11.GL_BLUE, BAD),
            minFilter("glTexParameterf filter", () -> GLSMTextures.glTexParameterf(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MIN_FILTER, BAD)),
            minFilter("glTexParameter int buffer filter", () -> GLSMTextures.glTexParameter(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MIN_FILTER, ints(BAD))),
            minFilter("glTexParameter float buffer filter", () -> GLSMTextures.glTexParameter(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MIN_FILTER, GlTestSupport.floats(BAD, 0, 0, 0))),
            swizzleVector("swizzle int vector with a bad component", () -> GLSMTextures.glTexParameter(GL11.GL_TEXTURE_2D, GL33.GL_TEXTURE_SWIZZLE_RGBA, ints(GL11.GL_GREEN, GL11.GL_RED, BAD, GL11.GL_ONE))),
            swizzleVector("swizzle float vector with a bad component", () -> GLSMTextures.glTexParameter(GL11.GL_TEXTURE_2D, GL33.GL_TEXTURE_SWIZZLE_RGBA, GlTestSupport.floats(GL11.GL_GREEN, GL11.GL_RED, BAD, GL11.GL_ONE))),
            targetRejects("rectangle mipmap filter", GL31.GL_TEXTURE_RECTANGLE, GL11.GL_TEXTURE_MIN_FILTER, GL11.GL_LINEAR,
                () -> GLSMTextures.glTexParameteri(GL31.GL_TEXTURE_RECTANGLE, GL11.GL_TEXTURE_MIN_FILTER, GL11.GL_LINEAR_MIPMAP_LINEAR)),
            targetRejects("rectangle mipmap filter as float", GL31.GL_TEXTURE_RECTANGLE, GL11.GL_TEXTURE_MIN_FILTER, GL11.GL_LINEAR,
                () -> GLSMTextures.glTexParameterf(GL31.GL_TEXTURE_RECTANGLE, GL11.GL_TEXTURE_MIN_FILTER, GL11.GL_NEAREST_MIPMAP_NEAREST)),
            targetRejects("rectangle repeat int buffer", GL31.GL_TEXTURE_RECTANGLE, GL11.GL_TEXTURE_WRAP_S, GL12.GL_CLAMP_TO_EDGE,
                () -> GLSMTextures.glTexParameter(GL31.GL_TEXTURE_RECTANGLE, GL11.GL_TEXTURE_WRAP_S, ints(GL11.GL_REPEAT))),
            targetRejects("cube map wrap", GL13.GL_TEXTURE_CUBE_MAP, GL11.GL_TEXTURE_WRAP_S, GL12.GL_CLAMP_TO_EDGE,
                () -> GLSMTextures.glTexParameteri(GL13.GL_TEXTURE_CUBE_MAP, GL11.GL_TEXTURE_WRAP_S, BAD)),
            targetRejects("cube map filter float buffer", GL13.GL_TEXTURE_CUBE_MAP, GL11.GL_TEXTURE_MIN_FILTER, GL11.GL_LINEAR,
                () -> GLSMTextures.glTexParameter(GL13.GL_TEXTURE_CUBE_MAP, GL11.GL_TEXTURE_MIN_FILTER, GlTestSupport.floats(BAD, 0, 0, 0)))
        );
    }

    private record Accepted(String label, Runnable setup, Runnable call, Supplier<Object> probe, Supplier<Object> expected, Runnable cleanup) {
        @Override
        public String toString() {
            return label;
        }
    }

    static Stream<Accepted> acceptedValues() {
        final int[] factors = {GL11.GL_ZERO, GL11.GL_ONE, GL11.GL_SRC_COLOR, GL11.GL_ONE_MINUS_SRC_COLOR, GL11.GL_DST_COLOR, GL11.GL_ONE_MINUS_DST_COLOR,
            GL11.GL_SRC_ALPHA, GL11.GL_ONE_MINUS_SRC_ALPHA, GL11.GL_DST_ALPHA, GL11.GL_ONE_MINUS_DST_ALPHA, GL11.GL_CONSTANT_COLOR,
            GL11.GL_ONE_MINUS_CONSTANT_COLOR, GL11.GL_CONSTANT_ALPHA, GL11.GL_ONE_MINUS_CONSTANT_ALPHA, GL11.GL_SRC_ALPHA_SATURATE,
            GL33.GL_SRC1_COLOR, GL33.GL_ONE_MINUS_SRC1_COLOR, GL15.GL_SRC1_ALPHA, GL33.GL_ONE_MINUS_SRC1_ALPHA};
        final int[] equations = {GL14.GL_FUNC_ADD, GL14.GL_FUNC_SUBTRACT, GL14.GL_FUNC_REVERSE_SUBTRACT, GL14.GL_MIN, GL14.GL_MAX};
        final Stream<Accepted> blend = Stream.concat(
            IntStream.of(factors).mapToObj(f -> restored("blend factor 0x" + Integer.toHexString(f), () -> GLSMBlend.tryBlendFuncSeparate(f, f, f, f), GLSM_ErrorLatch_GLTest::blendFactors, () -> values(f, f, f, f))),
            IntStream.of(equations).mapToObj(e -> restored("glBlendEquation 0x" + Integer.toHexString(e), () -> GLSMBlend.glBlendEquation(e == GL14.GL_FUNC_ADD ? GL14.GL_FUNC_SUBTRACT : GL14.GL_FUNC_ADD),
                () -> GLSMBlend.glBlendEquation(e), GLSM_ErrorLatch_GLTest::blendEquations, () -> values(e, e))));
        return Stream.of(blend, enumValues(), Stream.of(
            restored("glBlendEquationSeparate min max", () -> GLSMBlend.glBlendEquationSeparate(GL14.GL_MIN, GL14.GL_MAX), GLSM_ErrorLatch_GLTest::blendEquations, () -> values(GL14.GL_MIN, GL14.GL_MAX)),
            restored("glPolygonMode GL_FRONT", () -> GLSMRasterizer.glPolygonMode(GL11.GL_FRONT, GL11.GL_LINE), GLSM_ErrorLatch_GLTest::polygonModes, () -> values(GL11.GL_LINE, GL11.GL_FILL)),
            restored("glPolygonMode GL_BACK", () -> GLSMRasterizer.glPolygonMode(GL11.GL_BACK, GL11.GL_POINT), GLSM_ErrorLatch_GLTest::polygonModes, () -> values(GL11.GL_FILL, GL11.GL_POINT)),
            restored("glLineWidth below one", () -> GLSMRasterizer.glLineWidth(0.5f), () -> GLSMQueries.glGetFloat(GL11.GL_LINE_WIDTH), () -> 0.5f),
            restored("glViewport zero size", () -> GLSMRasterizer.glViewport(5, 6, 0, 0), () -> rectangle(GL11.GL_VIEWPORT), () -> values(5, 6, 0, 0)),
            restored("glViewport negative origin", () -> GLSMRasterizer.glViewport(-5, -6, 7, 8), () -> rectangle(GL11.GL_VIEWPORT), () -> values(-5, -6, 7, 8)),
            restored("glScissor zero size", () -> GLSMRasterizer.glScissor(5, 6, 0, 0), () -> rectangle(GL11.GL_SCISSOR_BOX), () -> values(5, 6, 0, 0)),
            restored("glScissor negative origin", () -> GLSMRasterizer.glScissor(-5, -6, 7, 8), () -> rectangle(GL11.GL_SCISSOR_BOX), () -> values(-5, -6, 7, 8)),
            new Accepted("glPatchParameteri GL_MAX_PATCH_VERTICES", GLSM_ErrorLatch_GLTest::setPatchVertices, () -> GLSMDraws.glPatchParameteri(GL40.GL_PATCH_VERTICES, GLSMQueries.glGetInteger(GL40.GL_MAX_PATCH_VERTICES)),
                () -> GLSMQueries.glGetInteger(GL40.GL_PATCH_VERTICES), () -> GLSMQueries.glGetInteger(GL40.GL_MAX_PATCH_VERTICES), GLSM_ErrorLatch_GLTest::restorePatchVertices),
            wrap("GL_CLAMP wrap S", GL11.GL_TEXTURE_WRAP_S, () -> GLSMTextures.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_S, GL11.GL_CLAMP)),
            wrap("GL_CLAMP wrap T", GL11.GL_TEXTURE_WRAP_T, () -> GLSMTextures.glTexParameterf(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_T, GL11.GL_CLAMP)),
            wrap("GL_CLAMP wrap R", GL12.GL_TEXTURE_WRAP_R, () -> GLSMTextures.glTexParameter(GL11.GL_TEXTURE_2D, GL12.GL_TEXTURE_WRAP_R, ints(GL11.GL_CLAMP))),
            new Accepted("mirror clamp to edge", GLSM_ErrorLatch_GLTest::bindScratchTextureWithMirrorClamp, () -> GLSMTextures.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_S, GL44.GL_MIRROR_CLAMP_TO_EDGE),
                () -> GLSMTextures.glGetTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_S), () -> GL44.GL_MIRROR_CLAMP_TO_EDGE, GLSM_ErrorLatch_GLTest::deleteBoundScratchTexture),
            unbinding("uniform buffer 0 with an unaligned offset", UNIFORM, 13L, 0L),
            unbinding("uniform buffer 0 with a negative size", UNIFORM, 0L, -1L),
            unbinding("storage buffer 0 with an unaligned offset", STORAGE, 13L, 0L),
            unbinding("atomic buffer 0 with an unaligned offset", ATOMIC, 13L, 0L),
            unbinding("feedback buffer 0 with an unaligned offset", FEEDBACK, 13L, 0L),
            new Accepted("aligned uniform range at the last binding", () -> bindScratchRange(UNIFORM), () -> GLSMBuffers.glBindBufferRange(UNIFORM.target(), Math.min(GLSMQueries.glGetInteger(UNIFORM.max()), GLStateManager.INDEXED_BUFFER_SLOTS) - 1, bufferB, uniformAlignment(), RANGE),
                () -> GLSMQueries.glGetInteger(UNIFORM.generic()), () -> bufferB, () -> deleteScratchRange(UNIFORM))
        )).flatMap(rows -> rows);
    }

    private static Stream<Accepted> enumValues() {
        final Stream.Builder<Accepted> rows = Stream.builder();
        for (int func : new int[] {GL11.GL_NEVER, GL11.GL_ALWAYS}) {
            final String hex = " 0x" + Integer.toHexString(func);
            rows.add(restored("glDepthFunc" + hex, () -> GLSMDepthStencilAlpha.glDepthFunc(GL11.GL_GREATER), () -> GLSMDepthStencilAlpha.glDepthFunc(func),
                () -> GLSMQueries.glGetInteger(GL11.GL_DEPTH_FUNC), () -> func));
            rows.add(restored("glAlphaFunc" + hex, () -> GLSMDepthStencilAlpha.glAlphaFunc(GL11.GL_GREATER, 0.5f), () -> GLSMDepthStencilAlpha.glAlphaFunc(func, 0.25f),
                () -> values(GLSMQueries.glGetInteger(GL11.GL_ALPHA_TEST_FUNC), GLSMQueries.glGetFloat(GL11.GL_ALPHA_TEST_REF)), () -> values(func, 0.25f)));
            rows.add(restored("glStencilFunc" + hex, GLSM_ErrorLatch_GLTest::priorStencilFunc, () -> GLSMDepthStencilAlpha.glStencilFunc(func, 2, 0x0F),
                GLSM_ErrorLatch_GLTest::stencilFuncs, () -> values(func, 2, func, 2)));
        }
        rows.add(stencilFuncFace("front", GL11.GL_FRONT, GL11.GL_NEVER, values(GL11.GL_NEVER, 2, GL11.GL_GREATER, 1)));
        rows.add(stencilFuncFace("back", GL11.GL_BACK, GL11.GL_ALWAYS, values(GL11.GL_GREATER, 1, GL11.GL_ALWAYS, 2)));
        rows.add(stencilFuncFace("both faces", GL11.GL_FRONT_AND_BACK, GL11.GL_LESS, values(GL11.GL_LESS, 2, GL11.GL_LESS, 2)));

        for (int op : new int[] {GL11.GL_KEEP, GL11.GL_ZERO, GL11.GL_REPLACE, GL11.GL_INCR, GL11.GL_DECR, GL11.GL_INVERT, GL14.GL_INCR_WRAP, GL14.GL_DECR_WRAP}) {
            final int prior = op == GL11.GL_ZERO ? GL11.GL_REPLACE : GL11.GL_ZERO;
            rows.add(restored("glStencilOp 0x" + Integer.toHexString(op), () -> GLSMDepthStencilAlpha.glStencilOp(prior, prior, prior), () -> GLSMDepthStencilAlpha.glStencilOp(op, op, op),
                GLSM_ErrorLatch_GLTest::stencilOps, () -> values(op, op, op, op, op, op)));
        }
        rows.add(stencilOpFace("front", GL11.GL_FRONT, GL14.GL_INCR_WRAP, GL14.GL_DECR_WRAP, GL11.GL_INVERT,
            values(GL14.GL_INCR_WRAP, GL14.GL_DECR_WRAP, GL11.GL_INVERT, GL11.GL_REPLACE, GL11.GL_REPLACE, GL11.GL_REPLACE)));
        rows.add(stencilOpFace("back", GL11.GL_BACK, GL11.GL_KEEP, GL11.GL_ZERO, GL11.GL_INCR,
            values(GL11.GL_REPLACE, GL11.GL_REPLACE, GL11.GL_REPLACE, GL11.GL_KEEP, GL11.GL_ZERO, GL11.GL_INCR)));
        rows.add(stencilOpFace("both faces", GL11.GL_FRONT_AND_BACK, GL11.GL_INCR, GL11.GL_DECR, GL11.GL_KEEP,
            values(GL11.GL_INCR, GL11.GL_DECR, GL11.GL_KEEP, GL11.GL_INCR, GL11.GL_DECR, GL11.GL_KEEP)));
        rows.add(stencilMaskFace("front", GL11.GL_FRONT, values(0xF0, 0x0F)));
        rows.add(stencilMaskFace("back", GL11.GL_BACK, values(0x0F, 0xF0)));
        rows.add(stencilMaskFace("both faces", GL11.GL_FRONT_AND_BACK, values(0xF0, 0xF0)));

        rows.add(restored("glStencilFunc over a different back face", () -> {
            priorStencilFunc();
            GLSMDepthStencilAlpha.glStencilFuncSeparate(GL11.GL_BACK, GL11.GL_NEVER, 2, 0x0F);
        }, GLSM_ErrorLatch_GLTest::priorStencilFunc, GLSM_ErrorLatch_GLTest::stencilFuncs, () -> values(GL11.GL_GREATER, 1, GL11.GL_GREATER, 1)));
        rows.add(restored("glStencilOp over a different back face", () -> {
            GLSMDepthStencilAlpha.glStencilOp(GL11.GL_REPLACE, GL11.GL_REPLACE, GL11.GL_REPLACE);
            GLSMDepthStencilAlpha.glStencilOpSeparate(GL11.GL_BACK, GL11.GL_KEEP, GL11.GL_ZERO, GL11.GL_INCR);
        }, () -> GLSMDepthStencilAlpha.glStencilOp(GL11.GL_REPLACE, GL11.GL_REPLACE, GL11.GL_REPLACE), GLSM_ErrorLatch_GLTest::stencilOps,
            () -> values(GL11.GL_REPLACE, GL11.GL_REPLACE, GL11.GL_REPLACE, GL11.GL_REPLACE, GL11.GL_REPLACE, GL11.GL_REPLACE)));
        rows.add(restored("glStencilMask over a different back face", () -> {
            GLSMDepthStencilAlpha.glStencilMask(0x0F);
            GLSMDepthStencilAlpha.glStencilMaskSeparate(GL11.GL_BACK, 0xF0);
        }, () -> GLSMDepthStencilAlpha.glStencilMask(0x0F), GLSM_ErrorLatch_GLTest::stencilMasks, () -> values(0x0F, 0x0F)));

        rows.add(floatThenInitial("GL_TEXTURE_MIN_LOD", GL12.GL_TEXTURE_MIN_LOD, -1000));
        rows.add(floatThenInitial("GL_TEXTURE_MAX_LOD", GL12.GL_TEXTURE_MAX_LOD, 1000));
        rows.add(floatThenInitial("GL_TEXTURE_BASE_LEVEL", GL12.GL_TEXTURE_BASE_LEVEL, 0));
        rows.add(floatThenInitial("GL_TEXTURE_MAX_LEVEL", GL12.GL_TEXTURE_MAX_LEVEL, 1000));
        rows.add(new Accepted("glTexParameterf GL_TEXTURE_MAX_LOD fraction", GLSM_ErrorLatch_GLTest::bindScratchTexture, () -> GLSMTextures.glTexParameterf(GL11.GL_TEXTURE_2D, GL12.GL_TEXTURE_MAX_LOD, 2.5f),
            () -> values(GLSMTextures.glGetTexParameteri(GL11.GL_TEXTURE_2D, GL12.GL_TEXTURE_MAX_LOD), GLSMTextures.glGetTexParameterf(GL11.GL_TEXTURE_2D, GL12.GL_TEXTURE_MAX_LOD)),
            () -> values(3, 2.5f), GLSM_ErrorLatch_GLTest::deleteBoundScratchTexture));

        for (int op : new int[] {GL11.GL_CLEAR, GL11.GL_SET}) {
            rows.add(restored("glLogicOp 0x" + Integer.toHexString(op), () -> GLSMBlend.glLogicOp(GL11.GL_XOR), () -> GLSMBlend.glLogicOp(op),
                () -> GLSMQueries.glGetInteger(GL11.GL_LOGIC_OP_MODE), () -> op));
        }
        for (int face : new int[] {GL11.GL_FRONT, GL11.GL_BACK, GL11.GL_FRONT_AND_BACK}) {
            final int prior = face == GL11.GL_FRONT ? GL11.GL_BACK : GL11.GL_FRONT;
            rows.add(restored("glCullFace 0x" + Integer.toHexString(face), () -> GLSMRasterizer.glCullFace(prior), () -> GLSMRasterizer.glCullFace(face),
                () -> GLSMQueries.glGetInteger(GL11.GL_CULL_FACE_MODE), () -> face));
        }
        for (int mode : new int[] {GL11.GL_CW, GL11.GL_CCW}) {
            final int prior = mode == GL11.GL_CW ? GL11.GL_CCW : GL11.GL_CW;
            rows.add(restored("glFrontFace 0x" + Integer.toHexString(mode), () -> GLSMRasterizer.glFrontFace(prior), () -> GLSMRasterizer.glFrontFace(mode),
                () -> GLSMQueries.glGetInteger(GL11.GL_FRONT_FACE), () -> mode));
        }
        for (int mode : new int[] {GL11.GL_POINT, GL11.GL_LINE, GL11.GL_FILL}) {
            final int prior = mode == GL11.GL_LINE ? GL11.GL_POINT : GL11.GL_LINE;
            rows.add(restored("glPolygonMode 0x" + Integer.toHexString(mode), () -> GLSMRasterizer.glPolygonMode(GL11.GL_FRONT_AND_BACK, prior),
                () -> GLSMRasterizer.glPolygonMode(GL11.GL_FRONT_AND_BACK, mode), GLSM_ErrorLatch_GLTest::polygonModes, () -> values(mode, mode)));
        }
        for (int mode : new int[] {GL11.GL_NICEST, GL11.GL_FASTEST, GL11.GL_DONT_CARE}) {
            final int prior = mode == GL11.GL_NICEST ? GL11.GL_FASTEST : GL11.GL_NICEST;
            rows.add(hintRow("mode", GL11.GL_FOG_HINT, prior, mode));
        }
        for (int target : new int[] {GL11.GL_PERSPECTIVE_CORRECTION_HINT, GL11.GL_POINT_SMOOTH_HINT, GL11.GL_LINE_SMOOTH_HINT, GL11.GL_POLYGON_SMOOTH_HINT,
            GL11.GL_FOG_HINT, GL13.GL_TEXTURE_COMPRESSION_HINT, GL14.GL_GENERATE_MIPMAP_HINT, GL20.GL_FRAGMENT_SHADER_DERIVATIVE_HINT}) {
            rows.add(hintRow("target", target, GL11.GL_DONT_CARE, GL11.GL_NICEST));
        }

        for (int pname : new int[] {GL14.GL_POINT_SIZE_MIN, GL14.GL_POINT_SIZE_MAX, GL14.GL_POINT_FADE_THRESHOLD_SIZE}) {
            rows.add(restored("glPointParameter zero 0x" + Integer.toHexString(pname), () -> GLSMRasterizer.glPointParameterf(pname, 2.0f),
                () -> GLSMRasterizer.glPointParameterf(pname, 0.0f), () -> GLSMQueries.glGetFloat(pname), () -> 0.0f));
        }
        for (int origin : new int[] {GL20.GL_LOWER_LEFT, GL20.GL_UPPER_LEFT}) {
            final int prior = origin == GL20.GL_LOWER_LEFT ? GL20.GL_UPPER_LEFT : GL20.GL_LOWER_LEFT;
            rows.add(restored("sprite origin 0x" + Integer.toHexString(origin), () -> GLSMRasterizer.glPointParameteri(GL20.GL_POINT_SPRITE_COORD_ORIGIN, prior),
                () -> GLSMRasterizer.glPointParameteri(GL20.GL_POINT_SPRITE_COORD_ORIGIN, origin), () -> GLSMQueries.glGetInteger(GL20.GL_POINT_SPRITE_COORD_ORIGIN), () -> origin));
        }
        rows.add(new Accepted("glClipPlane last plane", () -> {
            GLSMAttribStack.glPushAttrib(GL11.GL_ALL_ATTRIB_BITS);
            GLSMMatrices.glMatrixMode(GL11.GL_MODELVIEW);
            GLSMMatrices.glPushMatrix();
            GLSMMatrices.glLoadIdentity();
        }, () -> GLSMRasterizer.glClipPlane(lastClipPlane(), doubles(PLANE)), () -> clipPlane(lastClipPlane()), () -> values(PLANE[0], PLANE[1], PLANE[2], PLANE[3]), () -> {
            GLSMMatrices.glPopMatrix();
            GLSMAttribStack.glPopAttrib();
        }));

        for (int filter : new int[] {GL11.GL_NEAREST, GL11.GL_LINEAR, GL11.GL_NEAREST_MIPMAP_NEAREST, GL11.GL_LINEAR_MIPMAP_NEAREST,
            GL11.GL_NEAREST_MIPMAP_LINEAR, GL11.GL_LINEAR_MIPMAP_LINEAR}) {
            rows.add(texture("min filter", GL11.GL_TEXTURE_MIN_FILTER, filter == GL11.GL_LINEAR ? GL11.GL_NEAREST : GL11.GL_LINEAR, filter, NOTHING));
        }
        rows.add(texture("mag filter", GL11.GL_TEXTURE_MAG_FILTER, GL11.GL_LINEAR, GL11.GL_NEAREST, NOTHING));
        rows.add(texture("mag filter", GL11.GL_TEXTURE_MAG_FILTER, GL11.GL_NEAREST, GL11.GL_LINEAR, NOTHING));
        for (int wrap : new int[] {GL12.GL_CLAMP_TO_EDGE, GL13.GL_CLAMP_TO_BORDER, GL11.GL_REPEAT, GL14.GL_MIRRORED_REPEAT}) {
            rows.add(texture("wrap S", GL11.GL_TEXTURE_WRAP_S, wrap == GL12.GL_CLAMP_TO_EDGE ? GL11.GL_REPEAT : GL12.GL_CLAMP_TO_EDGE, wrap, NOTHING));
        }
        rows.add(texture("wrap T", GL11.GL_TEXTURE_WRAP_T, GL12.GL_CLAMP_TO_EDGE, GL14.GL_MIRRORED_REPEAT, NOTHING));
        rows.add(texture("wrap R", GL12.GL_TEXTURE_WRAP_R, GL12.GL_CLAMP_TO_EDGE, GL13.GL_CLAMP_TO_BORDER, NOTHING));
        for (int wrap : new int[] {MIRROR_CLAMP_EXT, MIRROR_CLAMP_TO_BORDER_EXT}) {
            rows.add(texture("wrap S", GL11.GL_TEXTURE_WRAP_S, GL12.GL_CLAMP_TO_EDGE, wrap,
                () -> assumeTrue(RenderSystem.hasExtension("GL_EXT_texture_mirror_clamp"), "no GL_EXT_texture_mirror_clamp on this context")));
        }
        rows.add(texture("compare mode", GL14.GL_TEXTURE_COMPARE_MODE, GL30.GL_COMPARE_REF_TO_TEXTURE, GL11.GL_NONE, NOTHING));
        rows.add(texture("compare mode", GL14.GL_TEXTURE_COMPARE_MODE, GL11.GL_NONE, GL30.GL_COMPARE_REF_TO_TEXTURE, NOTHING));
        rows.add(texture("compare func", GL14.GL_TEXTURE_COMPARE_FUNC, GL11.GL_GREATER, GL11.GL_NEVER, NOTHING));
        rows.add(texture("compare func", GL14.GL_TEXTURE_COMPARE_FUNC, GL11.GL_GREATER, GL11.GL_ALWAYS, NOTHING));
        for (int value : new int[] {GL11.GL_RED, GL11.GL_GREEN, GL11.GL_BLUE, GL11.GL_ALPHA, GL11.GL_ZERO, GL11.GL_ONE}) {
            rows.add(texture("swizzle R", GL33.GL_TEXTURE_SWIZZLE_R, value == GL11.GL_ZERO ? GL11.GL_ONE : GL11.GL_ZERO, value, NOTHING));
        }
        for (int pname : new int[] {GL33.GL_TEXTURE_SWIZZLE_G, GL33.GL_TEXTURE_SWIZZLE_B, GL33.GL_TEXTURE_SWIZZLE_A}) {
            rows.add(texture("swizzle 0x" + Integer.toHexString(pname), pname, GL11.GL_ZERO, GL11.GL_ONE, NOTHING));
        }
        for (int mode : new int[] {GL11.GL_DEPTH_COMPONENT, GL11.GL_STENCIL_INDEX}) {
            rows.add(texture("depth stencil mode", GL43.GL_DEPTH_STENCIL_TEXTURE_MODE, mode == GL11.GL_STENCIL_INDEX ? GL11.GL_DEPTH_COMPONENT : GL11.GL_STENCIL_INDEX, mode,
                () -> assumeTrue(GLStateManager.capabilities.OpenGL43, "depth stencil texture mode needs GL 4.3")));
        }
        rows.add(swizzleVectorStored("swizzle int vector", () -> GLSMTextures.glTexParameter(GL11.GL_TEXTURE_2D, GL33.GL_TEXTURE_SWIZZLE_RGBA, ints(GL11.GL_ALPHA, GL11.GL_BLUE, GL11.GL_ZERO, GL11.GL_ONE))));
        rows.add(swizzleVectorStored("swizzle float vector", () -> GLSMTextures.glTexParameter(GL11.GL_TEXTURE_2D, GL33.GL_TEXTURE_SWIZZLE_RGBA, GlTestSupport.floats(GL11.GL_ALPHA, GL11.GL_BLUE, GL11.GL_ZERO, GL11.GL_ONE))));

        final int rect = GL31.GL_TEXTURE_RECTANGLE;
        final int cube = GL13.GL_TEXTURE_CUBE_MAP;
        rows.add(targetStores("rectangle nearest filter", rect, GL11.GL_TEXTURE_MIN_FILTER, GL11.GL_LINEAR, GL11.GL_NEAREST,
            () -> GLSMTextures.glTexParameteri(rect, GL11.GL_TEXTURE_MIN_FILTER, GL11.GL_NEAREST)));
        rows.add(targetStores("rectangle linear filter as float", rect, GL11.GL_TEXTURE_MAG_FILTER, GL11.GL_NEAREST, GL11.GL_LINEAR,
            () -> GLSMTextures.glTexParameterf(rect, GL11.GL_TEXTURE_MAG_FILTER, GL11.GL_LINEAR)));
        rows.add(targetStores("rectangle clamp to border int buffer", rect, GL11.GL_TEXTURE_WRAP_S, GL12.GL_CLAMP_TO_EDGE, GL13.GL_CLAMP_TO_BORDER,
            () -> GLSMTextures.glTexParameter(rect, GL11.GL_TEXTURE_WRAP_S, ints(GL13.GL_CLAMP_TO_BORDER))));
        rows.add(targetStores("cube map mipmap filter", cube, GL11.GL_TEXTURE_MIN_FILTER, GL11.GL_LINEAR, GL11.GL_LINEAR_MIPMAP_LINEAR,
            () -> GLSMTextures.glTexParameteri(cube, GL11.GL_TEXTURE_MIN_FILTER, GL11.GL_LINEAR_MIPMAP_LINEAR)));
        rows.add(targetStores("cube map repeat float buffer", cube, GL11.GL_TEXTURE_WRAP_S, GL12.GL_CLAMP_TO_EDGE, GL11.GL_REPEAT,
            () -> GLSMTextures.glTexParameter(cube, GL11.GL_TEXTURE_WRAP_S, GlTestSupport.floats(GL11.GL_REPEAT, 0, 0, 0))));

        for (int format : new int[] {GL30.GL_RGBA32F, GL30.GL_RGBA16F, GL30.GL_RG32F, GL30.GL_RG16F, GL30.GL_R11F_G11F_B10F, GL30.GL_R32F, GL30.GL_R16F,
            GL30.GL_RGBA32UI, GL30.GL_RGBA16UI, GL33.GL_RGB10_A2UI, GL30.GL_RGBA8UI, GL30.GL_RG32UI, GL30.GL_RG16UI, GL30.GL_RG8UI, GL30.GL_R32UI, GL30.GL_R16UI, GL30.GL_R8UI,
            GL30.GL_RGBA32I, GL30.GL_RGBA16I, GL30.GL_RGBA8I, GL30.GL_RG32I, GL30.GL_RG16I, GL30.GL_RG8I, GL30.GL_R32I, GL30.GL_R16I, GL30.GL_R8I,
            GL11.GL_RGBA16, GL11.GL_RGB10_A2, GL11.GL_RGBA8, GL30.GL_RG16, GL30.GL_RG8, GL30.GL_R16, GL30.GL_R8,
            GL31.GL_RGBA16_SNORM, GL31.GL_RGBA8_SNORM, GL31.GL_RG16_SNORM, GL31.GL_RG8_SNORM, GL31.GL_R16_SNORM, GL31.GL_R8_SNORM}) {
            rows.add(image(GL15.GL_READ_WRITE, format));
        }
        rows.add(image(GL15.GL_READ_ONLY, GL11.GL_RGBA8));
        rows.add(image(GL15.GL_WRITE_ONLY, GL11.GL_RGBA8));

        for (Indexed target : new Indexed[] {UNIFORM, STORAGE, ATOMIC, FEEDBACK}) {
            final String hex = " 0x" + Integer.toHexString(target.target());
            rows.add(new Accepted("glBindBufferBase" + hex, () -> bindScratchRange(target), () -> GLSMBuffers.glBindBufferBase(target.target(), SLOT, bufferB),
                () -> GLSMQueries.glGetIntegeri(target.binding(), SLOT), () -> bufferB, () -> deleteScratchRange(target)));
            rows.add(new Accepted("glBindBufferRange" + hex, () -> bindScratchRange(target), () -> GLSMBuffers.glBindBufferRange(target.target(), SLOT, bufferB, 256L, RANGE),
                () -> indexedState(target), () -> values(bufferB, 256L, RANGE, bufferB), () -> deleteScratchRange(target)));
        }
        return rows.build();
    }

    private static Accepted stencilFuncFace(String label, int face, int func, Object expected) {
        return restored("glStencilFuncSeparate " + label, GLSM_ErrorLatch_GLTest::priorStencilFunc, () -> GLSMDepthStencilAlpha.glStencilFuncSeparate(face, func, 2, 0x0F),
            GLSM_ErrorLatch_GLTest::stencilFuncs, () -> expected);
    }

    private static Accepted stencilOpFace(String label, int face, int sfail, int dpfail, int dppass, Object expected) {
        return restored("glStencilOpSeparate " + label, () -> GLSMDepthStencilAlpha.glStencilOp(GL11.GL_REPLACE, GL11.GL_REPLACE, GL11.GL_REPLACE),
            () -> GLSMDepthStencilAlpha.glStencilOpSeparate(face, sfail, dpfail, dppass), GLSM_ErrorLatch_GLTest::stencilOps, () -> expected);
    }

    private static Accepted stencilMaskFace(String label, int face, Object expected) {
        return restored("glStencilMaskSeparate " + label, () -> GLSMDepthStencilAlpha.glStencilMaskSeparate(GL11.GL_FRONT_AND_BACK, 0x0F),
            () -> GLSMDepthStencilAlpha.glStencilMaskSeparate(face, 0xF0), GLSM_ErrorLatch_GLTest::stencilMasks, () -> expected);
    }

    private static Accepted hintRow(String label, int target, int prior, int mode) {
        return restored("glHint " + label + " 0x" + Integer.toHexString(target) + " 0x" + Integer.toHexString(mode), () -> GLSMRasterizer.glHint(target, prior),
            () -> GLSMRasterizer.glHint(target, mode), () -> GLSMQueries.glGetInteger(target), () -> mode);
    }

    private static Accepted texture(String label, int pname, int prior, int value, Runnable requirement) {
        return new Accepted(label + " 0x" + Integer.toHexString(value), () -> {
            bindScratchTexture();
            requirement.run();
            GLSMTextures.glTexParameteri(GL11.GL_TEXTURE_2D, pname, prior);
        }, () -> GLSMTextures.glTexParameteri(GL11.GL_TEXTURE_2D, pname, value),
            () -> GLSMTextures.glGetTexParameteri(GL11.GL_TEXTURE_2D, pname), () -> value, GLSM_ErrorLatch_GLTest::deleteBoundScratchTexture);
    }

    private static Accepted floatThenInitial(String label, int pname, int initial) {
        return new Accepted("glTexParameteri " + label + " after glTexParameterf", () -> {
            bindScratchTexture();
            GLSMTextures.glTexParameteri(GL11.GL_TEXTURE_2D, pname, initial);
            GLSMTextures.glTexParameterf(GL11.GL_TEXTURE_2D, pname, 3.0f);
            assertEquals(3, GLSMTextures.glGetTexParameteri(GL11.GL_TEXTURE_2D, pname), label);
        }, () -> GLSMTextures.glTexParameteri(GL11.GL_TEXTURE_2D, pname, initial),
            () -> GL11.glGetTexParameteri(GL11.GL_TEXTURE_2D, pname), () -> initial, GLSM_ErrorLatch_GLTest::deleteBoundScratchTexture);
    }

    private static Accepted swizzleVectorStored(String label, Runnable call) {
        return new Accepted(label, GLSM_ErrorLatch_GLTest::bindScratchTexture, call, GLSM_ErrorLatch_GLTest::swizzles,
            () -> values(GL11.GL_ALPHA, GL11.GL_BLUE, GL11.GL_ZERO, GL11.GL_ONE), GLSM_ErrorLatch_GLTest::deleteBoundScratchTexture);
    }

    private static Producer swizzleVector(String label, Runnable invalid) {
        return new Producer(label, GL11.GL_INVALID_ENUM, GLSM_ErrorLatch_GLTest::bindScratchTexture, invalid, GLSM_ErrorLatch_GLTest::swizzles,
            GLSM_ErrorLatch_GLTest::deleteBoundScratchTexture);
    }

    private static Accepted targetStores(String label, int target, int pname, int prior, int value, Runnable call) {
        return new Accepted(label, () -> bindTargetTexture(target, pname, prior), call, () -> GLSMTextures.glGetTexParameteri(target, pname),
            () -> value, () -> deleteTargetTexture(target));
    }

    private static Producer targetRejects(String label, int target, int pname, int prior, Runnable invalid) {
        return new Producer(label, GL11.GL_INVALID_ENUM, () -> bindTargetTexture(target, pname, prior), invalid,
            () -> GLSMTextures.glGetTexParameteri(target, pname), () -> deleteTargetTexture(target));
    }

    private static Accepted image(int access, int format) {
        return new Accepted("image access 0x" + Integer.toHexString(access) + " format 0x" + Integer.toHexString(format),
            () -> GLSMTextures.glBindImageTexture(0, 0, 0, false, 0, GL15.GL_READ_ONLY, GL30.GL_R8),
            () -> GLSMTextures.glBindImageTexture(0, 0, 0, false, 0, access, format),
            () -> values(GLSMQueries.glGetInteger(GL42.GL_IMAGE_BINDING_ACCESS, 0), GLSMQueries.glGetInteger(GL42.GL_IMAGE_BINDING_FORMAT, 0)),
            () -> values(access, format),
            () -> GLSMTextures.glBindImageTexture(0, 0, 0, false, 0, GL15.GL_READ_ONLY, GL30.GL_R8));
    }

    private static void bindTargetTexture(int target, int pname, int prior) {
        scratchName = GLSMTextures.glGenTextures();
        GLSMTextures.glBindTexture(target, scratchName);
        GLSMTextures.glTexParameteri(target, pname, prior);
    }

    private static void deleteTargetTexture(int target) {
        GLSMTextures.glBindTexture(target, 0);
        GLSMTextures.glDeleteTextures(scratchName);
    }

    private static Object swizzles() {
        return values(GLSMTextures.glGetTexParameteri(GL11.GL_TEXTURE_2D, GL33.GL_TEXTURE_SWIZZLE_R), GLSMTextures.glGetTexParameteri(GL11.GL_TEXTURE_2D, GL33.GL_TEXTURE_SWIZZLE_G),
            GLSMTextures.glGetTexParameteri(GL11.GL_TEXTURE_2D, GL33.GL_TEXTURE_SWIZZLE_B), GLSMTextures.glGetTexParameteri(GL11.GL_TEXTURE_2D, GL33.GL_TEXTURE_SWIZZLE_A));
    }

    private static void priorStencilFunc() {
        GLSMDepthStencilAlpha.glStencilFunc(GL11.GL_GREATER, 1, 0xFF);
    }

    private static Object stencilFuncs() {
        return values(GLSMQueries.glGetInteger(GL11.GL_STENCIL_FUNC), GLSMQueries.glGetInteger(GL11.GL_STENCIL_REF),
            GLSMQueries.glGetInteger(GL20.GL_STENCIL_BACK_FUNC), GLSMQueries.glGetInteger(GL20.GL_STENCIL_BACK_REF));
    }

    private static Object stencilOps() {
        return values(GLSMQueries.glGetInteger(GL11.GL_STENCIL_FAIL), GLSMQueries.glGetInteger(GL11.GL_STENCIL_PASS_DEPTH_FAIL),
            GLSMQueries.glGetInteger(GL11.GL_STENCIL_PASS_DEPTH_PASS), GLSMQueries.glGetInteger(GL20.GL_STENCIL_BACK_FAIL),
            GLSMQueries.glGetInteger(GL20.GL_STENCIL_BACK_PASS_DEPTH_FAIL), GLSMQueries.glGetInteger(GL20.GL_STENCIL_BACK_PASS_DEPTH_PASS));
    }

    private static Object stencilMasks() {
        return values(GLSMQueries.glGetInteger(GL11.GL_STENCIL_WRITEMASK), GLSMQueries.glGetInteger(GL20.GL_STENCIL_BACK_WRITEMASK));
    }

    private static int lastClipPlane() {
        return GL11.GL_CLIP_PLANE0 + GLStateManager.MAX_CLIP_PLANES - 1;
    }

    private static String values(Object... values) {
        return Arrays.toString(values);
    }

    private static Stream<Producer> oneRejectedValuePerSetterFile() {
        final Set<String> labels = Set.of("glDepthFunc", "tryBlendFuncSeparate srcRGB", "glCullFace", "glPatchParameteri past GL_MAX_PATCH_VERTICES",
            "glBindBufferRange uniform offset alignment", "glTexParameteri GL_TEXTURE_MIN_FILTER");
        return rejectedValues().filter(p -> labels.contains(p.label()));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("acceptedValues")
    void validValueIsStored(Accepted a) {
        try {
            a.setup().run();
            a.call().run();
            assertEquals(GL11.GL_NO_ERROR, GLSMQueries.glGetError(), () -> a.label() + " must record no error");
            assertEquals(a.expected().get(), a.probe().get(), () -> a.label() + " must be stored");
        } finally {
            a.cleanup().run();
        }
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("oneRejectedValuePerSetterFile")
    void invalidValueIsNotStoredWithoutErrorChecks(Producer p) {
        final GLSMInitConfig config = GLStateManager.initConfig;
        final boolean original = config.isNoErrorChecks();
        try {
            p.setup().run();
            final Object before = p.probe().get();
            Reflect.set(config, "noErrorChecks", true);
            try {
                p.trigger().run();
            } finally {
                Reflect.set(config, "noErrorChecks", original);
            }
            assertEquals(before, p.probe().get(), () -> p.label() + " must not be stored");
        } finally {
            p.cleanup().run();
        }
    }

    private static Producer restoring(String label, int expected, Runnable valid, Runnable invalid, Supplier<Object> probe) {
        return new Producer(label, expected, () -> {
            GLSMAttribStack.glPushAttrib(GL11.GL_ALL_ATTRIB_BITS);
            valid.run();
        }, invalid, probe, GLSMAttribStack::glPopAttrib);
    }

    private static Accepted restored(String label, Runnable call, Supplier<Object> probe, Supplier<Object> expected) {
        return new Accepted(label, () -> GLSMAttribStack.glPushAttrib(GL11.GL_ALL_ATTRIB_BITS), call, probe, expected, GLSMAttribStack::glPopAttrib);
    }

    private static Accepted restored(String label, Runnable prior, Runnable call, Supplier<Object> probe, Supplier<Object> expected) {
        return new Accepted(label, () -> {
            GLSMAttribStack.glPushAttrib(GL11.GL_ALL_ATTRIB_BITS);
            prior.run();
        }, call, probe, expected, GLSMAttribStack::glPopAttrib);
    }

    private static Producer stencilFunc(String label, Runnable invalid) {
        return restoring(label, GL11.GL_INVALID_ENUM, () -> GLSMDepthStencilAlpha.glStencilFunc(GL11.GL_GREATER, 1, 0xFF), invalid,
            GLSM_ErrorLatch_GLTest::stencilFuncs);
    }

    private static Producer stencilOp(String label, Runnable invalid) {
        return restoring(label, GL11.GL_INVALID_ENUM, () -> GLSMDepthStencilAlpha.glStencilOp(GL11.GL_REPLACE, GL11.GL_INCR, GL11.GL_DECR), invalid,
            GLSM_ErrorLatch_GLTest::stencilOps);
    }

    private static Object blendFactors() {
        return values(GLSMQueries.glGetInteger(GL14.GL_BLEND_SRC_RGB), GLSMQueries.glGetInteger(GL14.GL_BLEND_DST_RGB),
            GLSMQueries.glGetInteger(GL14.GL_BLEND_SRC_ALPHA), GLSMQueries.glGetInteger(GL14.GL_BLEND_DST_ALPHA));
    }

    private static Object blendEquations() {
        return values(GLSMQueries.glGetInteger(GL14.GL_BLEND_EQUATION), GLSMQueries.glGetInteger(GL20.GL_BLEND_EQUATION_ALPHA));
    }

    private static Producer blendFunc(String label, Runnable invalid) {
        return restoring(label, GL11.GL_INVALID_ENUM, () -> GLSMBlend.tryBlendFuncSeparate(GL11.GL_SRC_ALPHA, GL11.GL_ONE_MINUS_SRC_ALPHA, GL11.GL_ONE, GL11.GL_ONE),
            invalid, GLSM_ErrorLatch_GLTest::blendFactors);
    }

    private static Producer blendEquation(String label, Runnable invalid) {
        return restoring(label, GL11.GL_INVALID_ENUM, () -> GLSMBlend.glBlendEquation(GL14.GL_FUNC_SUBTRACT), invalid, GLSM_ErrorLatch_GLTest::blendEquations);
    }

    private static Producer pointFloat(String label, int pname, float invalid) {
        return restoring(label, GL11.GL_INVALID_VALUE, () -> GLSMRasterizer.glPointParameterf(pname, 2.0f), () -> GLSMRasterizer.glPointParameterf(pname, invalid),
            () -> GLSMQueries.glGetFloat(pname));
    }

    private static Producer lineWidth(String label, float invalid) {
        return restoring(label, GL11.GL_INVALID_VALUE, () -> GLSMRasterizer.glLineWidth(0.5f), () -> GLSMRasterizer.glLineWidth(invalid),
            () -> GLSMQueries.glGetFloat(GL11.GL_LINE_WIDTH));
    }

    private static Producer pointSize(String label, float invalid) {
        return restoring(label, GL11.GL_INVALID_VALUE, () -> GLSMRasterizer.glPointSize(3.0f), () -> GLSMRasterizer.glPointSize(invalid),
            () -> GLSMQueries.glGetFloat(GL11.GL_POINT_SIZE));
    }

    private static Producer hint(String label, Runnable invalid) {
        return restoring(label, GL11.GL_INVALID_ENUM, () -> GLSMRasterizer.glHint(GL11.GL_FOG_HINT, GL11.GL_NICEST), invalid,
            () -> GLSMQueries.glGetInteger(GL11.GL_FOG_HINT));
    }

    private static Producer polygonMode(String label, Runnable invalid) {
        return restoring(label, GL11.GL_INVALID_ENUM, () -> GLSMRasterizer.glPolygonMode(GL11.GL_FRONT_AND_BACK, GL11.GL_LINE), invalid,
            GLSM_ErrorLatch_GLTest::polygonModes);
    }

    private static Producer viewport(String label, Runnable invalid) {
        return restoring(label, GL11.GL_INVALID_VALUE, () -> GLSMRasterizer.glViewport(1, 2, 3, 4), invalid, () -> rectangle(GL11.GL_VIEWPORT));
    }

    private static Producer scissor(String label, Runnable invalid) {
        return restoring(label, GL11.GL_INVALID_VALUE, () -> GLSMRasterizer.glScissor(1, 2, 3, 4), invalid, () -> rectangle(GL11.GL_SCISSOR_BOX));
    }

    private static Object rectangle(int pname) {
        final IntBuffer box = BufferUtils.createIntBuffer(16);
        GLSMQueries.glGetInteger(pname, box);
        return values(box.get(0), box.get(1), box.get(2), box.get(3));
    }

    private static Object polygonModes() {
        final IntBuffer modes = BufferUtils.createIntBuffer(16);
        GLSMQueries.glGetInteger(GL11.GL_POLYGON_MODE, modes);
        return values(modes.get(0), modes.get(1));
    }

    private static DoubleBuffer doubles(double[] values) {
        final DoubleBuffer buffer = BufferUtils.createDoubleBuffer(values.length);
        buffer.put(values).flip();
        return buffer;
    }

    private static IntBuffer ints(int... values) {
        final IntBuffer buffer = BufferUtils.createIntBuffer(4);
        buffer.put(values).rewind();
        return buffer;
    }

    private static Object clipPlane0() {
        return clipPlane(GL11.GL_CLIP_PLANE0);
    }

    private static Object clipPlane(int plane) {
        final DoubleBuffer equation = BufferUtils.createDoubleBuffer(4);
        GLSMRasterizer.glGetClipPlane(plane, equation);
        return values(equation.get(0), equation.get(1), equation.get(2), equation.get(3));
    }

    private static void setPatchVertices() {
        assumeTrue(GLStateManager.capabilities.OpenGL40, "patches need GL 4.0");
        GLSMDraws.glPatchParameteri(GL40.GL_PATCH_VERTICES, 4);
    }

    private static void restorePatchVertices() {
        if (GLStateManager.capabilities.OpenGL40) GLSMDraws.glPatchParameteri(GL40.GL_PATCH_VERTICES, 3);
    }

    private static boolean supports(Indexed target) {
        if (target == STORAGE) return GLStateManager.capabilities.OpenGL43;
        if (target == ATOMIC) return GLStateManager.capabilities.OpenGL42;
        return target != FEEDBACK || GLStateManager.capabilities.OpenGL40;
    }

    private static int scratchBuffer() {
        final int buffer = GLSMBuffers.glGenBuffers();
        GLSMBuffers.glBindBuffer(GL15.GL_ARRAY_BUFFER, buffer);
        GLSMBuffers.glBufferData(GL15.GL_ARRAY_BUFFER, 1024L, GL15.GL_STATIC_DRAW);
        GLSMBuffers.glBindBuffer(GL15.GL_ARRAY_BUFFER, 0);
        return buffer;
    }

    private static void bindScratchRange(Indexed target) {
        assumeTrue(supports(target), "no such buffer target on this context");
        bufferA = scratchBuffer();
        bufferB = scratchBuffer();
        GLSMBuffers.glBindBufferRange(target.target(), SLOT, bufferA, 0L, RANGE);
    }

    private static void deleteScratchRange(Indexed target) {
        if (bufferA == 0) return;
        GLSMBuffers.glBindBufferBase(target.target(), SLOT, 0);
        GLSMBuffers.glBindBuffer(target.target(), 0);
        GLSMBuffers.glDeleteBuffers(bufferA);
        GLSMBuffers.glDeleteBuffers(bufferB);
        bufferA = 0;
        bufferB = 0;
    }

    private static Object indexedState(Indexed target) {
        return values(GLSMQueries.glGetIntegeri(target.binding(), SLOT), GLSMQueries.glGetInteger64i(target.start(), SLOT),
            GLSMQueries.glGetInteger64i(target.size(), SLOT), GLSMQueries.glGetInteger(target.generic()));
    }

    private static Producer indexed(String label, Indexed target, Runnable invalid) {
        return new Producer(label, GL11.GL_INVALID_VALUE, () -> bindScratchRange(target), invalid, () -> indexedState(target), () -> deleteScratchRange(target));
    }

    private static Accepted unbinding(String label, Indexed target, long offset, long size) {
        return new Accepted(label, () -> bindScratchRange(target), () -> GLSMBuffers.glBindBufferRange(target.target(), SLOT, 0, offset, size),
            () -> GLSMQueries.glGetIntegeri(target.binding(), SLOT), () -> 0, () -> deleteScratchRange(target));
    }

    private static long uniformAlignment() {
        return GLSMQueries.glGetInteger(GL31.GL_UNIFORM_BUFFER_OFFSET_ALIGNMENT);
    }

    private static Producer arrayTarget(String label, Runnable invalid) {
        return new Producer(label, GL11.GL_INVALID_ENUM, () -> {
            bufferA = scratchBuffer();
            bufferB = scratchBuffer();
            GLSMBuffers.glBindBuffer(GL15.GL_ARRAY_BUFFER, bufferA);
        }, invalid, () -> GLSMQueries.glGetInteger(GL15.GL_ARRAY_BUFFER_BINDING), () -> {
            GLSMBuffers.glBindBuffer(GL15.GL_ARRAY_BUFFER, 0);
            GLSMBuffers.glDeleteBuffers(bufferA);
            GLSMBuffers.glDeleteBuffers(bufferB);
            bufferA = 0;
            bufferB = 0;
        });
    }

    private static void bindScratchTexture() {
        savedName = activeUnitBinding();
        scratchName = GLSMTextures.glGenTextures();
        GLSMTextures.glBindTexture(GL11.GL_TEXTURE_2D, scratchName);
    }

    private static void bindScratchTextureWithMirrorClamp() {
        bindScratchTexture();
        assumeTrue(GLStateManager.capabilities.OpenGL44 || RenderSystem.hasExtension("GL_ARB_texture_mirror_clamp_to_edge"), "no mirror clamp to edge on this context");
    }

    private static void deleteBoundScratchTexture() {
        GLSMTextures.glBindTexture(GL11.GL_TEXTURE_2D, savedName);
        GLSMTextures.glDeleteTextures(scratchName);
    }

    private static Producer texParameter(String label, int pname, int valid, int invalid) {
        return new Producer("glTexParameteri " + label, GL11.GL_INVALID_ENUM, () -> {
            bindScratchTexture();
            GLSMTextures.glTexParameteri(GL11.GL_TEXTURE_2D, pname, valid);
        }, () -> GLSMTextures.glTexParameteri(GL11.GL_TEXTURE_2D, pname, invalid),
            () -> GLSMTextures.glGetTexParameteri(GL11.GL_TEXTURE_2D, pname), GLSM_ErrorLatch_GLTest::deleteBoundScratchTexture);
    }

    private static Producer minFilter(String label, Runnable invalid) {
        return new Producer(label, GL11.GL_INVALID_ENUM, () -> {
            bindScratchTexture();
            GLSMTextures.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MIN_FILTER, GL11.GL_LINEAR);
        }, invalid, () -> GLSMTextures.glGetTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MIN_FILTER), GLSM_ErrorLatch_GLTest::deleteBoundScratchTexture);
    }

    private static Accepted wrap(String label, int pname, Runnable call) {
        return new Accepted(label, GLSM_ErrorLatch_GLTest::bindScratchTexture, call, () -> GLSMTextures.glGetTexParameteri(GL11.GL_TEXTURE_2D, pname),
            () -> GL12.GL_CLAMP_TO_EDGE, GLSM_ErrorLatch_GLTest::deleteBoundScratchTexture);
    }

    @AfterEach
    void drainErrors() {
        GlTestSupport.drainGlsmErrors();
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource({"producers", "rejectedValues"})
    void producerLatchesItsError(Producer p) {
        try {
            p.setup().run();
            final Object before = p.probe().get();
            GlTestSupport.drainErrors();
            p.trigger().run();
            assertEquals(GL11.GL_NO_ERROR, GL11.glGetError(), () -> p.label() + " must not reach the driver");
            final Object after = p.probe().get();
            assertEquals(p.expected(), GLSMQueries.glGetError(), () -> p.label() + " must latch 0x" + Integer.toHexString(p.expected()));
            assertEquals(GL11.GL_NO_ERROR, GLSMQueries.glGetError(), "reading the latched error must clear it");
            assertEquals(before, after, () -> p.label() + " must leave the targeted state unchanged");
        } finally {
            p.cleanup().run();
        }
    }

    @Test
    void anUnsupportedIndexedTargetIsRejectedWithoutADriverError() {
        assumeTrue(!RenderSystem.supportsSSBO() && !supports(ATOMIC) && !GLStateManager.capabilities.GL_ARB_shader_atomic_counters, "both targets must be unsupported");
        for (Indexed target : new Indexed[] {STORAGE, ATOMIC}) {
            final String name = "0x" + Integer.toHexString(target.target());
            GLSMBuffers.glBindBufferBase(target.target(), 0, 0);
            assertEquals(GL11.GL_INVALID_VALUE, GLSMQueries.glGetError(), name);
            assertEquals(GL11.GL_NO_ERROR, GLSMQueries.glGetError(), name + " must not reach the driver");
        }
    }

    @Test
    void aDeletedBufferLeavesTheTransformFeedbackBindingAndRange() {
        bindScratchRange(FEEDBACK);
        try {
            GLSMBuffers.glBindBufferRange(FEEDBACK.target(), SLOT, bufferA, 16L, 32L);
            assertEquals(values(bufferA, 16L, 32L, bufferA), indexedState(FEEDBACK), "the range must be bound before the delete");
            GLSMBuffers.glDeleteBuffers(bufferA);
            assertEquals(values(0, 0L, 0L, 0), indexedState(FEEDBACK), "[indexed, start, size, generic] after the delete");
        } finally {
            deleteScratchRange(FEEDBACK);
        }
    }

    @Test
    void firstErrorWins() {
        GLSMTextures.glActiveTexture(GL11.GL_TEXTURE_2D);
        GLSMDraws.glEndList();
        assertEquals(GL11.GL_INVALID_ENUM, GLSMQueries.glGetError(), "the first recorded error must win over later ones");
        assertEquals(GL11.GL_NO_ERROR, GLSMQueries.glGetError(), "later errors must be discarded once the first is latched");
    }

    @Test
    void latchBeforeDriver() {
        GLSMDraws.glEndList();
        GLSMEnable.glEnable(INVALID_CAP);
        assertEquals(GL11.GL_INVALID_OPERATION, GLSMQueries.glGetError(), "the GLSM latch must be reported before the driver error");
        assertEquals(GL11.GL_INVALID_ENUM, GLSMQueries.glGetError(), "the driver error must follow once the latch is clear");
        assertEquals(GL11.GL_NO_ERROR, GLSMQueries.glGetError());
    }

    @Test
    void noErrorChecksRecordsNothing() {
        final GLSMInitConfig config = GLStateManager.initConfig;
        final boolean original = config.isNoErrorChecks();
        Reflect.set(config, "noErrorChecks", true);
        try {
            GLSMDraws.glEndList();
            assertEquals(GL11.GL_NO_ERROR, GLSMQueries.glGetError(), "noErrorChecks must report no error");
        } finally {
            Reflect.set(config, "noErrorChecks", original);
        }
        assertEquals(GL11.GL_NO_ERROR, GLSMQueries.glGetError(), "an error raised under noErrorChecks must not be recorded");
    }

    @Test
    void outOfRangeViewportArrayRecordsAndErrsAtExecute() {
        newScratchList(GL11.GL_COMPILE);
        try {
            GLSMRasterizer.glViewportArrayv(GLStateManager.MAX_VIEWPORTS - 1, new float[] {1.0f, 2.0f, 3.0f, 4.0f, 5.0f, 6.0f, 7.0f, 8.0f});
            assertEquals(GL11.GL_NO_ERROR, GLSMQueries.glGetError(), "compiling an out-of-range glViewportArrayv must not latch an error");
        } finally {
            endScratchList();
        }
        try {
            final int before = GLSMQueries.glGetInteger(GL11.GL_VIEWPORT);
            final float lastBefore = GLSMQueries.glGetFloati(GL11.GL_VIEWPORT, GLStateManager.MAX_VIEWPORTS - 1);
            GLSMDraws.glCallList(scratchList);
            assertEquals(GL11.GL_INVALID_VALUE, GLSMQueries.glGetError(), "executing the recorded out-of-range glViewportArrayv must latch GL_INVALID_VALUE");
            assertEquals(before, GLSMQueries.glGetInteger(GL11.GL_VIEWPORT), "the failed viewport array must leave the viewport unchanged");
            assertEquals(lastBefore, GLSMQueries.glGetFloati(GL11.GL_VIEWPORT, GLStateManager.MAX_VIEWPORTS - 1), "the in-range entry of a failed viewport array must not apply");
        } finally {
            GLSMDraws.glDeleteLists(scratchList, 1);
        }
    }

    @ParameterizedTest(name = "mode 0x{0}")
    @ValueSource(ints = {GL11.GL_COMPILE, GL11.GL_COMPILE_AND_EXECUTE})
    void compiledViewportArrayWithANegativeWidthAppliesNone(int mode) {
        final int before = GLSMQueries.glGetInteger(GL11.GL_VIEWPORT);
        newScratchList(mode);
        try {
            GLSMRasterizer.glViewportArrayv(0, new float[] {1.0f, 2.0f, 3.0f, 4.0f, 5.0f, 6.0f, -1.0f, 8.0f});
            endScratchList();
            assertEquals(mode == GL11.GL_COMPILE ? GL11.GL_NO_ERROR : GL11.GL_INVALID_VALUE, GLSMQueries.glGetError(), "only GL_COMPILE_AND_EXECUTE latches the negative width while compiling");
            assertEquals(before, GLSMQueries.glGetInteger(GL11.GL_VIEWPORT), "compiling must not apply the entry before the negative width");
            GLSMDraws.glCallList(scratchList);
            assertEquals(GL11.GL_INVALID_VALUE, GLSMQueries.glGetError(), "glCallList must latch the negative width");
            assertEquals(before, GLSMQueries.glGetInteger(GL11.GL_VIEWPORT), "playback must not apply the entry before the negative width");
        } finally {
            GLSMDraws.glDeleteLists(scratchList, 1);
        }
    }

    @ParameterizedTest(name = "mode 0x{0}")
    @ValueSource(ints = {GL11.GL_COMPILE, GL11.GL_COMPILE_AND_EXECUTE})
    void compiledNestedBeginLatchesAtPlayback(int mode) {
        newScratchList(mode);
        try {
            beginTriangle();
            GLSMDraws.glBegin(GL11.GL_TRIANGLES);
            endScratchList();
            assertEquals(mode == GL11.GL_COMPILE ? GL11.GL_NO_ERROR : GL11.GL_INVALID_OPERATION, GLSMQueries.glGetError(), "only GL_COMPILE_AND_EXECUTE latches a nested glBegin while compiling");
            GLSMDraws.glCallList(scratchList);
            assertEquals(GL11.GL_INVALID_OPERATION, GLSMQueries.glGetError(), "glCallList must latch the nested glBegin recorded in the list");
        } finally {
            GLSMDraws.glDeleteLists(scratchList, 1);
        }
    }

    @Test
    void compiledStrayEndLatchesAtPlayback() {
        newScratchList(GL11.GL_COMPILE);
        try {
            GLSMDraws.glEnd();
            endScratchList();
            assertEquals(GL11.GL_NO_ERROR, GLSMQueries.glGetError(), "GL_COMPILE must not latch a stray glEnd");
            GLSMDraws.glCallList(scratchList);
            assertEquals(GL11.GL_INVALID_OPERATION, GLSMQueries.glGetError(), "glCallList must latch the stray glEnd recorded in the list");
        } finally {
            GLSMDraws.glDeleteLists(scratchList, 1);
        }
    }

    @Test
    void resetEndsAnOpenPrimitive() {
        GLStateManager.enterWorkerContext();
        try {
            beginTriangle();
            GLStateManager.reset();
            GLSMDraws.glBegin(GL11.GL_QUADS);
            final DirectTessellator t = recorderTessellator();
            assertEquals(GL11.GL_QUADS, t.getDrawMode(), "the glBegin after reset must start a new primitive");
            assertEquals(0, t.getVertexCount(), "reset must discard the open primitive");
            GLSMDraws.glEnd();
            assertEquals(GL11.GL_NO_ERROR, GLSMQueries.glGetError(), "glBegin/glEnd after reset must not latch an error");
        } finally {
            endIfInsideBegin();
            GLStateManager.exitWorkerContext();
            GLSMAttribStack.replayStateToBackend();
        }
    }

    @Test
    void perContextIsolation() {
        GLStateManager.enterWorkerContext();
        try {
            GLSMMatrices.glPopMatrix();
        } finally {
            GLStateManager.exitWorkerContext();
        }
        assertEquals(GL11.GL_NO_ERROR, GLSMQueries.glGetError(), "a worker context error must not reach the primary context");

        GLSMTextures.glActiveTexture(GL11.GL_TEXTURE_2D);
        GLStateManager.enterWorkerContext();
        try {
            assertEquals(GL11.GL_NO_ERROR, GLSMQueries.glGetError(), "a primary context error must not reach a worker context");
        } finally {
            GLStateManager.exitWorkerContext();
        }
        assertEquals(GL11.GL_INVALID_ENUM, GLSMQueries.glGetError(), "the primary context must keep its own latched error");
        assertEquals(GL11.GL_NO_ERROR, GLSMQueries.glGetError());
    }

    private static int drawBuffer0() {
        return GLSMQueries.glGetInteger(GL20.GL_DRAW_BUFFER0);
    }

    private static int readBuffer() {
        return GLSMQueries.glGetInteger(GL11.GL_READ_BUFFER);
    }

    private static void bindScratchFramebuffer() {
        scratchName = GLSMFramebuffer.glGenFramebuffers();
        GLSMFramebuffer.glBindFramebuffer(GL30.GL_FRAMEBUFFER, scratchName);
    }

    private static void deleteScratchFramebuffer() {
        GLSMFramebuffer.glBindFramebuffer(GL30.GL_FRAMEBUFFER, 0);
        GLSMFramebuffer.glDeleteFramebuffers(scratchName);
    }

    private static int projectionDepth() {
        return GLSMMatrices.getMatrixStackDepth(GLStateManager.ctx().projectionMatrix);
    }

    private static void selectProjection() {
        savedMode = GLStateManager.ctx().matrixMode.getMode();
        GLSMMatrices.glMatrixMode(GL11.GL_PROJECTION);
        savedDepth = projectionDepth();
    }

    private static void fillProjectionStack() {
        selectProjection();
        while (projectionDepth() < GLStateManager.MAX_PROJECTION_STACK_DEPTH) GLSMMatrices.glPushMatrix();
    }

    private static void emptyProjectionStack() {
        selectProjection();
        assertEquals(1, savedDepth, "test must start with only the base projection matrix");
    }

    private static void restoreProjection() {
        GLSMMatrices.glMatrixMode(GL11.GL_PROJECTION);
        while (projectionDepth() > savedDepth) GLSMMatrices.glPopMatrix();
        GLSMMatrices.glMatrixMode(savedMode);
    }

    private static void fillAttribStack() {
        savedDepth = GLSMAttribStack.getAttribDepth();
        while (GLSMAttribStack.getAttribDepth() < GLStateManager.MAX_ATTRIB_STACK_DEPTH) GLSMAttribStack.glPushAttrib(GL11.GL_ENABLE_BIT);
    }

    private static void emptyAttribStack() {
        savedDepth = GLSMAttribStack.getAttribDepth();
        assertEquals(0, savedDepth, "test must start with an empty attrib stack");
    }

    private static void drainAttribStack() {
        while (GLSMAttribStack.getAttribDepth() > savedDepth) GLSMAttribStack.glPopAttrib();
    }

    private static int clientAttribDepth() {
        return GLStateManager.ctx().clientAttribStackPointer;
    }

    private static void fillClientAttribStack() {
        savedDepth = clientAttribDepth();
        while (clientAttribDepth() < GLSMAttribStack.CLIENT_ATTRIB_STACK_DEPTH) GLSMAttribStack.glPushClientAttrib(GL11.GL_CLIENT_PIXEL_STORE_BIT);
    }

    private static void emptyClientAttribStack() {
        savedDepth = clientAttribDepth();
        assertEquals(0, savedDepth, "test must start with an empty client attrib stack");
    }

    private static void drainClientAttribStack() {
        while (clientAttribDepth() > savedDepth) GLSMAttribStack.glPopClientAttrib();
    }

    private static void bindScratchVao() {
        savedName = GLStateManager.ctx().boundVAO;
        scratchName = GLSMVertexInput.glGenVertexArrays();
        GLSMVertexInput.glBindVertexArray(scratchName);
    }

    private static void deleteScratchVao() {
        GLSMVertexInput.glBindVertexArray(savedName);
        GLSMVertexInput.glDeleteVertexArrays(scratchName);
    }

    private static void bindScratchVaoOnGL44() {
        bindScratchVao();
        assumeTrue(GLSMVertexInput.checksVertexAttribStride, "MAX_VERTEX_ATTRIB_STRIDE is checked from GL 4.4");
    }

    private static int maxVertexAttribStride() {
        return GLSMQueries.glGetInteger(GL44.GL_MAX_VERTEX_ATTRIB_STRIDE);
    }

    private static PointerBuffer pointers(long value) {
        final PointerBuffer out = BufferUtils.createPointerBuffer(1);
        out.put(0, value);
        return out;
    }

    private static Object probedBinding() {
        return values(GLSMQueries.glGetIntegeri(GLSMQueries.GL_VERTEX_BINDING_BUFFER, PROBED_ATTRIB), GLSMQueries.glGetInteger64i(GL43.GL_VERTEX_BINDING_OFFSET, PROBED_ATTRIB),
            GLSMQueries.glGetIntegeri(GL43.GL_VERTEX_BINDING_STRIDE, PROBED_ATTRIB), GLSMQueries.glGetIntegeri(GL43.GL_VERTEX_BINDING_DIVISOR, PROBED_ATTRIB));
    }

    private static Object probedAttribSource() {
        return values(probedAttribFormat(), GLSMQueries.glGetVertexAttribi(PROBED_ATTRIB, GL43.GL_VERTEX_ATTRIB_BINDING), GLSMQueries.glGetVertexAttribi(PROBED_ATTRIB, GL43.GL_VERTEX_ATTRIB_RELATIVE_OFFSET));
    }

    private static Object probedAttribFormat() {
        return format(Reflect.invoke(GLStateManager.ctx().vaos, "generic", new Class<?>[] {int.class}, PROBED_ATTRIB));
    }

    private static Object probedColorFormat() {
        return format(GLStateManager.ctx().vaos.conventional(VAOManager.CONV_COLOR));
    }

    private static Object probedPositionFormat() {
        return format(GLStateManager.ctx().vaos.conventional(VAOManager.CONV_POSITION));
    }

    private static Object format(VAOManager.Attrib a) {
        return a == null ? UNSPECIFIED : values(a.size, a.type, a.stride);
    }

    private static void deferDeleteScratch2D() {
        savedName = activeUnitBinding();
        scratchName = GLSMTextures.glGenTextures();
        GLSMTextures.glBindTexture(GL11.GL_TEXTURE_2D, scratchName);
        GLSMTextures.glBindTexture(GL11.GL_TEXTURE_2D, savedName);
        GLSMTextures.glDeleteTextures(scratchName);
    }

    private static int activeUnitBinding() {
        return GLSMTextures.getBoundTextureForServerState(GLSMTextures.getActiveTextureUnit());
    }

    private static void activateUnitBeyondCoordUnits() {
        GLSMTextures.glActiveTexture(GL13.GL_TEXTURE0 + GLStateManager.MAX_TEXTURE_COORDS);
    }

    private static void restoreActiveUnit() {
        GLSMTextures.glActiveTexture(GL13.GL_TEXTURE0);
    }

    private static void deleteScratchTexture() {
        scratchName = GLSMTextures.glGenTextures();
        GLSMTextures.glActiveTexture(GL13.GL_TEXTURE1);
        GLSMTextures.glBindTexture(GL11.GL_TEXTURE_2D, scratchName);
        GLSMTextures.glActiveTexture(GL13.GL_TEXTURE0);
        GLSMTextures.glDeleteTextures(scratchName);
    }

    private static int unitOneBinding() {
        return GLSMTextures.getBoundTextureForServerState(1);
    }

    private static void newScratchList(int mode) {
        scratchList = GLSMDraws.glGenLists(1);
        GLSMDraws.glNewList(scratchList, mode);
    }

    private static void endScratchList() {
        if (ImmediateModeRecorder.isDrawing()) GLSMDraws.glEnd();
        GLSMDraws.glEndList();
    }

    private static void beginTriangle() {
        GLSMDraws.glBegin(GL11.GL_TRIANGLES);
        GLSMDraws.glVertex3f(0.0f, 0.0f, 0.0f);
    }

    private static DirectTessellator recorderTessellator() {
        return Reflect.invokeStatic(ImmediateModeRecorder.class, "tessellator", new Class<?>[0]);
    }

    private static void nestedBeginIgnored() {
        GLSMDraws.glBegin(GL11.GL_QUADS);
        final DirectTessellator t = recorderTessellator();
        assertEquals(GL11.GL_TRIANGLES, t.getDrawMode(), "a nested glBegin must not replace the open primitive");
        assertEquals(1, t.getVertexCount(), "a nested glBegin must keep the open primitive's vertices");
        GLSMDraws.glEnd();
    }

    private static void readErrorThenEnd() {
        assertEquals(GL11.GL_NO_ERROR, GLSMQueries.glGetError(), "glGetError inside glBegin/glEnd must return no error");
        GLSMDraws.glEnd();
    }

    private static void endIfInsideBegin() {
        if (ImmediateModeRecorder.isInsideBegin()) GLSMDraws.glEnd();
    }
}
