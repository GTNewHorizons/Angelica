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
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL30;
import org.lwjgl.opengl.GL33;
import org.lwjgl.opengl.GL41;
import org.lwjgl.opengl.GL43;
import org.lwjgl.opengl.GL44;

import java.nio.ByteBuffer;
import java.util.Objects;
import java.util.function.IntSupplier;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

@GLCoreTest
public class GLSM_ErrorLatch_GLTest {

    private static final int INVALID_CAP = 0xFFFF;
    private static final int PROBED_ATTRIB = 1;
    private static final int UNSPECIFIED = -1;
    private static final Runnable NOTHING = () -> {};
    private static final IntSupplier NO_PROBE = () -> 0;
    private static final ByteBuffer CLIENT_POINTER = BufferUtils.createByteBuffer(64);

    private static int savedMode;
    private static int savedDepth;
    private static int savedName;
    private static int scratchName;
    private static int scratchList;

    private record Producer(String label, int expected, Runnable setup, Runnable trigger, IntSupplier probe, Runnable cleanup) {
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
            new Producer("glDepthRangeArrayv first near Integer.MAX_VALUE", GL11.GL_INVALID_VALUE, NOTHING, () -> GLSMDepthStencilAlpha.glDepthRangeArrayv(Integer.MAX_VALUE - 1, new double[] {0.25, 0.75, 0.25, 0.75}), () -> Float.floatToIntBits(GLSMQueries.glGetFloat(GL11.GL_DEPTH_RANGE)), NOTHING),
            new Producer("glViewportArrayv with one negative width applies none", GL11.GL_INVALID_VALUE, NOTHING, () -> GLSMRasterizer.glViewportArrayv(0, new float[] {1.0f, 2.0f, 3.0f, 4.0f, 5.0f, 6.0f, -1.0f, 8.0f}), () -> GLSMQueries.glGetInteger(GL11.GL_VIEWPORT), NOTHING),
            new Producer("glViewportIndexedf index past MAX_VIEWPORTS", GL11.GL_INVALID_VALUE, NOTHING, () -> GLSMRasterizer.glViewportIndexedf(GLStateManager.MAX_VIEWPORTS, 1.0f, 2.0f, 3.0f, 4.0f), () -> GLSMQueries.glGetInteger(GL11.GL_VIEWPORT), NOTHING),
            new Producer("glPopDebugGroup underflow", GL11.GL_STACK_UNDERFLOW, NOTHING, GLSMDraws::glPopDebugGroup, () -> GLSMQueries.glGetInteger(GL43.GL_DEBUG_GROUP_STACK_DEPTH), NOTHING)
        );
    }

    @AfterEach
    void drainErrors() {
        while (GLSMQueries.glGetError() != GL11.GL_NO_ERROR) {}
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("producers")
    void producerLatchesItsError(Producer p) {
        try {
            p.setup().run();
            final int before = p.probe().getAsInt();
            p.trigger().run();
            final int after = p.probe().getAsInt();
            assertEquals(p.expected(), GLSMQueries.glGetError(), () -> p.label() + " must latch 0x" + Integer.toHexString(p.expected()));
            assertEquals(GL11.GL_NO_ERROR, GLSMQueries.glGetError(), "reading the latched error must clear it");
            assertEquals(before, after, () -> p.label() + " must leave the targeted state unchanged");
        } finally {
            p.cleanup().run();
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

    private static int probedBinding() {
        return Objects.hash(GLSMQueries.glGetIntegeri(GLSMQueries.GL_VERTEX_BINDING_BUFFER, PROBED_ATTRIB), GLSMQueries.glGetInteger64i(GL43.GL_VERTEX_BINDING_OFFSET, PROBED_ATTRIB),
            GLSMQueries.glGetIntegeri(GL43.GL_VERTEX_BINDING_STRIDE, PROBED_ATTRIB), GLSMQueries.glGetIntegeri(GL43.GL_VERTEX_BINDING_DIVISOR, PROBED_ATTRIB));
    }

    private static int probedAttribSource() {
        return Objects.hash(probedAttribFormat(), GLSMQueries.glGetVertexAttribi(PROBED_ATTRIB, GL43.GL_VERTEX_ATTRIB_BINDING), GLSMQueries.glGetVertexAttribi(PROBED_ATTRIB, GL43.GL_VERTEX_ATTRIB_RELATIVE_OFFSET));
    }

    private static int probedAttribFormat() {
        return format(Reflect.invoke(GLStateManager.ctx().vaos, "generic", new Class<?>[] {int.class}, PROBED_ATTRIB));
    }

    private static int probedColorFormat() {
        return format(GLStateManager.ctx().vaos.conventional(VAOManager.CONV_COLOR));
    }

    private static int probedPositionFormat() {
        return format(GLStateManager.ctx().vaos.conventional(VAOManager.CONV_POSITION));
    }

    private static int format(VAOManager.Attrib a) {
        return a == null ? UNSPECIFIED : Objects.hash(a.size, a.type, a.stride);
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
