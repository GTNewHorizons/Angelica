package com.gtnewhorizons.angelica.glsm;

import com.gtnewhorizon.gtnhlib.bytebuf.MemoryUtilities;
import com.gtnewhorizon.gtnhlib.client.renderer.DirectTessellator;
import com.gtnewhorizons.angelica.glsm.DisplayListManager.RecordMode;
import com.gtnewhorizons.angelica.glsm.backend.GLDebugMessageListener;
import com.gtnewhorizons.angelica.glsm.ffp.FfpExtendedAttribs;
import com.gtnewhorizons.angelica.glsm.ffp.VAOManager;
import com.gtnewhorizons.angelica.glsm.hooks.BatchStateGuard;
import com.gtnewhorizons.angelica.glsm.recording.CommandRecorder;
import com.gtnewhorizons.angelica.glsm.recording.CompiledDisplayList;
import com.gtnewhorizons.angelica.glsm.recording.ImmediateModeRecorder;
import com.gtnewhorizons.angelica.glsm.recording.commands.IndexedDrawCapture;
import com.gtnewhorizons.angelica.glsm.shader.ConstantInts;
import com.gtnewhorizons.angelica.glsm.streaming.LineQuads;
import com.gtnewhorizons.angelica.glsm.streaming.TessellatorStreamingDrawer;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL32;
import org.lwjgl.opengl.GL40;
import org.lwjgl.opengl.GL43;
import org.lwjgl.opengl.KHRDebugCallback;
import java.nio.ByteBuffer;
import java.nio.FloatBuffer;
import java.nio.IntBuffer;
import java.nio.ShortBuffer;
import java.nio.CharBuffer;
import java.nio.charset.CharsetDecoder;

import static com.gtnewhorizons.angelica.glsm.GLContextState.GEN_RASTER;
import static com.gtnewhorizons.angelica.glsm.GLStateManager.LOGGER;
import static com.gtnewhorizons.angelica.glsm.GLStateManager.MainThread;
import static com.gtnewhorizons.angelica.glsm.GLStateManager.acquireDrawLock;
import static com.gtnewhorizons.angelica.glsm.GLStateManager.beforeUncapturedStateChange;
import static com.gtnewhorizons.angelica.glsm.GLStateManager.ctx;
import static com.gtnewhorizons.angelica.glsm.GLStateManager.guardUnsupportedFFP;
import static com.gtnewhorizons.angelica.glsm.GLStateManager.initConfig;
import static com.gtnewhorizons.angelica.glsm.GLStateManager.isCachingEnabled;
import static com.gtnewhorizons.angelica.glsm.GLStateManager.recordError;
import static com.gtnewhorizons.angelica.glsm.GLStateManager.rejectExitCapture;
import static com.gtnewhorizons.angelica.glsm.GLStateManager.releaseDrawLock;
import static com.gtnewhorizons.angelica.glsm.GLStateManager.warnOnce;
import static com.gtnewhorizons.angelica.glsm.backend.BackendManager.RENDER_BACKEND;

public final class GLSMDraws {

    private GLSMDraws() {}

    public static long drawCalls;
    public static long convertReadbackBytes;
    public static long convertRotatedBytes;

    public static boolean leaveOutUnbuiltDraws(boolean leaveOut) {
        final GLContextState glCtx = ctx();
        final boolean before = glCtx.leavesOutUnbuiltDraws;
        glCtx.leavesOutUnbuiltDraws = leaveOut;
        return before;
    }

    public static boolean preparesDraws() {
        return RENDER_BACKEND.preparesDraws();
    }

    public static void prepareDraw(int mode) {
        final GLContextState glCtx = ctx();
        final boolean locked = acquireDrawLock();
        try {
            preDraw(glCtx, mode);
            RENDER_BACKEND.prepareDraw(ConvertedDraws.issuedMode(glCtx, mode));
        } finally {
            if (locked) releaseDrawLock();
        }
    }

    /** The only convention the backend can draw with, or 0 when it honors {@link #glProvokingVertex}. */
    public static int fixedProvokingVertex() {
        return ProvokingVertexEmulation.FIXED_PROVOKING_VERTEX;
    }

    /**
     * Check if a display list exists (has been compiled and stored). Delegates to DisplayListManager.
     *
     * @param list The display list ID to check
     * @return true if the display list exists, false otherwise
     */
    public static boolean displayListExists(int list) {
        return DisplayListManager.displayListExists(list);
    }

    private static final String PIXELTRANSFER_MSG = "glPixelTransfer is not available in GL 3.3 core profile.";

    public static void glPixelTransferf(int pname, float param) {
        guardUnsupportedFFP("glPixelTransfer", PIXELTRANSFER_MSG);
    }

    public static void glPixelTransferi(int pname, int param) {
        guardUnsupportedFFP("glPixelTransfer", PIXELTRANSFER_MSG);
    }

    private static final String RASTERPOS_MSG = "glRasterPos is not available in GL 3.3 core profile.";

    public static void glRasterPos2f(float x, float y) { guardUnsupportedFFP("glRasterPos", RASTERPOS_MSG); }
    public static void glRasterPos2d(double x, double y) { guardUnsupportedFFP("glRasterPos", RASTERPOS_MSG); }
    public static void glRasterPos2i(int x, int y) { guardUnsupportedFFP("glRasterPos", RASTERPOS_MSG); }
    public static void glRasterPos3f(float x, float y, float z) { guardUnsupportedFFP("glRasterPos", RASTERPOS_MSG); }
    public static void glRasterPos3d(double x, double y, double z) { guardUnsupportedFFP("glRasterPos", RASTERPOS_MSG); }
    public static void glRasterPos3i(int x, int y, int z) { guardUnsupportedFFP("glRasterPos", RASTERPOS_MSG); }
    public static void glRasterPos4f(float x, float y, float z, float w) { guardUnsupportedFFP("glRasterPos", RASTERPOS_MSG); }
    public static void glRasterPos4d(double x, double y, double z, double w) { guardUnsupportedFFP("glRasterPos", RASTERPOS_MSG); }
    public static void glRasterPos4i(int x, int y, int z, int w) { guardUnsupportedFFP("glRasterPos", RASTERPOS_MSG); }

    public static void glBegin(int mode) {
        rejectExitCapture();
        if (ImmediateModeRecorder.isDrawing()) {
            beginEndError();
            return;
        }
        ctx().unit23TexCoordSetDuringDraw = false;
        if (DisplayListManager.isRecording()) {
            ImmediateModeRecorder.begin(mode);
            return;
        }
        BatchStateGuard.beforeDraw();
        ImmediateModeRecorder.beginLive(mode);
    }

    public static void glEnd() {
        rejectExitCapture();
        if (!ImmediateModeRecorder.isDrawing()) {
            beginEndError();
            return;
        }
        final DirectTessellator result = ImmediateModeRecorder.end();
        if (result != null) {
            if (DisplayListManager.isRecording()) {
                if (DisplayListManager.isCompileAndExecute() && initConfig != null && initConfig.getDirectDrawer() != null) {
                    final CommandRecorder recorder = DisplayListManager.pauseRecording();
                    initConfig.getDirectDrawer().accept(result);
                    DisplayListManager.resumeRecording(recorder);
                }
                DisplayListManager.addImmediateModeDraw(result);
                return;
            }
            if (initConfig != null && initConfig.getDirectDrawer() != null) {
                initConfig.getDirectDrawer().accept(result);
            }
        }
    }

    private static void beginEndError() {
        if (DisplayListManager.isRecording()) {
            DisplayListManager.recordCompileError(GL11.GL_INVALID_OPERATION);
        } else {
            recordError(GL11.GL_INVALID_OPERATION);
        }
    }

    public static void glVertex2f(float x, float y) {
        if (DisplayListManager.isRecording() || ImmediateModeRecorder.isDrawing()) {
            ImmediateModeRecorder.vertex(x, y, 0.0f);
        }
    }

    public static void glVertex2i(int x, int y) {
        if (DisplayListManager.isRecording() || ImmediateModeRecorder.isDrawing()) {
            ImmediateModeRecorder.vertex((float) x, (float) y, 0.0f);
        }
    }

    public static void glVertex2d(double x, double y) {
        if (DisplayListManager.isRecording() || ImmediateModeRecorder.isDrawing()) {
            ImmediateModeRecorder.vertex((float) x, (float) y, 0.0f);
        }
    }

    public static void glVertex3f(float x, float y, float z) {
        if (DisplayListManager.isRecording() || ImmediateModeRecorder.isDrawing()) {
            ImmediateModeRecorder.vertex(x, y, z);
        }
    }

    public static void glVertex3d(double x, double y, double z) {
        if (DisplayListManager.isRecording() || ImmediateModeRecorder.isDrawing()) {
            ImmediateModeRecorder.vertex((float) x, (float) y, (float) z);
        }
    }

    public static void glVertex3i(int x, int y, int z) {
        if (DisplayListManager.isRecording() || ImmediateModeRecorder.isDrawing()) {
            ImmediateModeRecorder.vertex((float) x, (float) y, (float) z);
        }
    }

    public static void preDraw(GLContextState glCtx, int drawMode) {
        prepareLineEmulation(glCtx, drawMode);
        glCtx.ffp.preDraw(glCtx);
        GLSMVertexInput.prepareClientArrays(glCtx);
    }

    // Runs after preDraw: the FFP variant and line stipple chosen there decide whether provoking-vertex conversion applies.
    private static void drawClientElements(GLContextState glCtx, int mode, int count, int type, long indices) {
        if (ConvertedDraws.rejectsNegative(count)) return;
        if (!ConvertedDraws.isIndexType(type)) {
            recordError(GL11.GL_INVALID_ENUM);
            return;
        }
        ConvertedDraws.drawClientElements(glCtx, ConvertedDraws.DrawKind.PLAIN, mode, count, type, indices, 0, 1, 0);
    }

    private static boolean drawsConvertedElements(GLContextState glCtx, ConvertedDraws.DrawKind kind, int mode, int count, int type, long indices, int baseVertex, int primcount) {
        final ConvertedDraws.ElementPlan plan = ConvertedDraws.planElements(glCtx, mode, type, indices);
        if (plan == ConvertedDraws.ElementPlan.FORWARD) return false;
        if (ConvertedDraws.rejectsNegative(count)) return true;
        switch (plan) {
            case CLIENT -> recordError(GL11.GL_INVALID_OPERATION);
            case CONVERT -> ConvertedDraws.drawElements(glCtx, kind, mode, count, type, indices, baseVertex, primcount, 0);
            case FORWARD, SKIP -> {}
        }
        return true;
    }

    public static void glDrawElements(int mode, ByteBuffer indices) {
        if (DepthEcho.skipsCall()) return;
        rejectExitCapture();
        drawCalls++;
        CommandRecorder savedRecorder = null;
        final RecordMode recordMode = DisplayListManager.getRecordMode();
        if (recordMode != RecordMode.NONE) {
            final IndexedDrawCapture capture = IndexedDrawCapture.createFromClientIndices(mode, indices.remaining(), GL11.GL_UNSIGNED_BYTE, MemoryUtilities.memAddress(indices), indices.remaining());
            if (capture != null) DisplayListManager.recordIndexedDrawCapture(capture);
            if (recordMode == RecordMode.COMPILE) return;
            savedRecorder = DisplayListManager.pauseRecording();
        } else if (FeedbackManager.isFeedbackMode()) {
            FeedbackManager.processDrawElements(mode, indices);
            return;
        }
        final GLContextState glCtx = ctx();
        final boolean locked = acquireDrawLock();
        try {
            if (widensLineDraw(mode, indices.remaining())) {
                drawLinesAsQuads(glCtx, ImmediateModeRecorder.processDrawElementsFromAttribs(mode, indices.remaining(), GL11.GL_UNSIGNED_BYTE, MemoryUtilities.memAddress(indices)));
                return;
            }
            preDraw(glCtx, mode);
            drawClientElements(glCtx, mode, indices.remaining(), GL11.GL_UNSIGNED_BYTE, MemoryUtilities.memAddress(indices));
        } finally {
            if (locked) releaseDrawLock();
            if (savedRecorder != null) DisplayListManager.resumeRecording(savedRecorder);
            RENDER_BACKEND.keepAlive(indices);
        }
    }

    public static void glDrawElements(int mode, IntBuffer indices) {
        if (DepthEcho.skipsCall()) return;
        rejectExitCapture();
        drawCalls++;
        CommandRecorder savedRecorder = null;
        final RecordMode recordMode = DisplayListManager.getRecordMode();
        if (recordMode != RecordMode.NONE) {
            final IndexedDrawCapture capture = IndexedDrawCapture.createFromClientIndices(mode, indices.remaining(), GL11.GL_UNSIGNED_INT, MemoryUtilities.memAddress(indices), (long) indices.remaining() << 2);
            if (capture != null) DisplayListManager.recordIndexedDrawCapture(capture);
            if (recordMode == RecordMode.COMPILE) return;
            savedRecorder = DisplayListManager.pauseRecording();
        } else if (FeedbackManager.isFeedbackMode()) {
            FeedbackManager.processDrawElements(mode, indices);
            return;
        }
        final GLContextState glCtx = ctx();
        final boolean locked = acquireDrawLock();
        try {
            if (widensLineDraw(mode, indices.remaining())) {
                drawLinesAsQuads(glCtx, ImmediateModeRecorder.processDrawElementsFromAttribs(mode, indices.remaining(), GL11.GL_UNSIGNED_INT, MemoryUtilities.memAddress(indices)));
                return;
            }
            preDraw(glCtx, mode);
            drawClientElements(glCtx, mode, indices.remaining(), GL11.GL_UNSIGNED_INT, MemoryUtilities.memAddress(indices));
        } finally {
            if (locked) releaseDrawLock();
            if (savedRecorder != null) DisplayListManager.resumeRecording(savedRecorder);
            RENDER_BACKEND.keepAlive(indices);
        }
    }

    public static void glDrawElements(int mode, ShortBuffer indices) {
        if (DepthEcho.skipsCall()) return;
        rejectExitCapture();
        drawCalls++;
        CommandRecorder savedRecorder = null;
        final RecordMode recordMode = DisplayListManager.getRecordMode();
        if (recordMode != RecordMode.NONE) {
            final IndexedDrawCapture capture = IndexedDrawCapture.createFromClientIndices(mode, indices.remaining(), GL11.GL_UNSIGNED_SHORT, MemoryUtilities.memAddress(indices), (long) indices.remaining() << 1);
            if (capture != null) DisplayListManager.recordIndexedDrawCapture(capture);
            if (recordMode == RecordMode.COMPILE) return;
            savedRecorder = DisplayListManager.pauseRecording();
        } else if (FeedbackManager.isFeedbackMode()) {
            FeedbackManager.processDrawElements(mode, indices);
            return;
        }
        final GLContextState glCtx = ctx();
        final boolean locked = acquireDrawLock();
        try {
            if (widensLineDraw(mode, indices.remaining())) {
                drawLinesAsQuads(glCtx, ImmediateModeRecorder.processDrawElementsFromAttribs(mode, indices.remaining(), GL11.GL_UNSIGNED_SHORT, MemoryUtilities.memAddress(indices)));
                return;
            }
            preDraw(glCtx, mode);
            drawClientElements(glCtx, mode, indices.remaining(), GL11.GL_UNSIGNED_SHORT, MemoryUtilities.memAddress(indices));
        } finally {
            if (locked) releaseDrawLock();
            if (savedRecorder != null) DisplayListManager.resumeRecording(savedRecorder);
            RENDER_BACKEND.keepAlive(indices);
        }
    }

    public static void glDrawElements(int mode, int count, int type, ByteBuffer indices) {
        if (DepthEcho.skipsCall()) return;
        rejectExitCapture();
        drawCalls++;
        CommandRecorder savedRecorder = null;
        final RecordMode recordMode = DisplayListManager.getRecordMode();
        if (recordMode != RecordMode.NONE) {
            final IndexedDrawCapture capture = IndexedDrawCapture.createFromClientIndices(mode, count, type, MemoryUtilities.memAddress(indices), indices.remaining());
            if (capture != null) DisplayListManager.recordIndexedDrawCapture(capture);
            if (recordMode == RecordMode.COMPILE) return;
            savedRecorder = DisplayListManager.pauseRecording();
        } else if (FeedbackManager.isFeedbackMode()) {
            FeedbackManager.processDrawElements(mode, count, type, indices);
            return;
        }
        final GLContextState glCtx = ctx();
        final boolean locked = acquireDrawLock();
        try {
            if (widensLineDraw(mode, count)) {
                drawLinesAsQuads(glCtx, ImmediateModeRecorder.processDrawElementsFromAttribs(mode, count, type, MemoryUtilities.memAddress(indices)));
                return;
            }
            preDraw(glCtx, mode);
            drawClientElements(glCtx, mode, count, type, MemoryUtilities.memAddress(indices));
        } finally {
            if (locked) releaseDrawLock();
            if (savedRecorder != null) DisplayListManager.resumeRecording(savedRecorder);
            RENDER_BACKEND.keepAlive(indices);
        }
    }

    public static void glDrawElements(int mode, int indices_count, int type, long indices_buffer_offset) {
        if (DepthEcho.skipsCall()) return;
        rejectExitCapture();
        final GLContextState glCtx = ctx();
        drawCalls++;
        CommandRecorder savedRecorder = null;
        final RecordMode recordMode = DisplayListManager.getRecordMode();
        if (recordMode != RecordMode.NONE) {
            // Core profile: a default VAO is generated at init and glBindVertexArray(0)
            // is redirected to it, so a VAO is always bound here -- no fallback branches.
            final IndexedDrawCapture capture = IndexedDrawCapture.create(mode, indices_count, type, indices_buffer_offset, glCtx.vaos.boundEBO);
            if (capture != null) {
                DisplayListManager.recordIndexedDrawCapture(capture);
            }
            if (recordMode == RecordMode.COMPILE) {
                return;
            }
            savedRecorder = DisplayListManager.pauseRecording();
        } else if (FeedbackManager.isFeedbackMode()) {
            FeedbackManager.processDrawElements(mode, indices_count, type, indices_buffer_offset);
            return;
        }
        final boolean locked = acquireDrawLock();
        try {
            if (widensLineDraw(mode, indices_count)) {
                drawLinesAsQuads(glCtx, lineElementsFromBuffer(glCtx, mode, indices_count, type, indices_buffer_offset));
                return;
            }
            final boolean ffpExt = FfpExtendedAttribs.maybeBindIndexed(glCtx, mode, indices_count, type, indices_buffer_offset);
            try {
                preDraw(glCtx, mode);
                if (drawsConvertedElements(glCtx, ConvertedDraws.DrawKind.PLAIN, mode, indices_count, type, indices_buffer_offset, 0, 1)) return;
                RENDER_BACKEND.drawElements(mode, indices_count, type, indices_buffer_offset);
            } finally {
                if (ffpExt) FfpExtendedAttribs.unbind();
            }
        } finally {
            if (locked) releaseDrawLock();
            if (savedRecorder != null) DisplayListManager.resumeRecording(savedRecorder);
        }
    }

    public static void glMultiDrawElementsIndirect(int mode, int type, long indirect, int drawcount, int stride) {
        rejectExitCapture();
        drawCalls += drawcount;
        final GLContextState glCtx = ctx();
        if (ConvertedDraws.convertsElementsIndirect(glCtx, mode, type, false)) {
            ConvertedDraws.drawElementsIndirect(glCtx, mode, type, indirect, drawcount, stride);
            return;
        }
        RENDER_BACKEND.multiDrawElementsIndirect(mode, type, indirect, drawcount, stride);
    }

    public static void glMultiDrawElementsBaseVertex(int mode, long pCount, int type, long pIndices, int drawcount, long pBaseVertex) {
        rejectExitCapture();
        drawCalls += drawcount;
        multiDrawElementsBaseVertex(mode, pCount, type, pIndices, drawcount, pBaseVertex);
    }

    private static void multiDrawElementsBaseVertex(int mode, long pCount, int type, long pIndices, int drawcount, long pBaseVertex) {
        final GLContextState glCtx = ctx();
        if (ConvertedDraws.splitsMultiElements(glCtx, mode, type, pIndices, drawcount)) {
            ConvertedDraws.multiDrawElementsBaseVertex(glCtx, mode, pCount, type, pIndices, drawcount, pBaseVertex);
            return;
        }
        RENDER_BACKEND.multiDrawElementsBaseVertex(mode, pCount, type, pIndices, drawcount, pBaseVertex);
    }

    public static void glDrawElementsBaseVertex(int mode, int count, int type, long indices, int basevertex) {
        if (DepthEcho.skipsCall()) return;
        rejectExitCapture();
        drawCalls++;
        if (drawsConvertedElements(ctx(), ConvertedDraws.DrawKind.BASE_VERTEX, mode, count, type, indices, basevertex, 1)) return;
        RENDER_BACKEND.drawElementsBaseVertex(mode, count, type, indices, basevertex);
    }

    public static void glDrawElementsInstanced(int mode, int count, int type, long indices, int primcount) {
        if (DepthEcho.skipsCall()) return;
        rejectExitCapture();
        drawCalls++;
        final GLContextState glCtx = ctx();
        final boolean locked = acquireDrawLock();
        try {
            warnIfInstancedWideLines(mode);
            preDraw(glCtx, mode);
            if (drawsConvertedElements(glCtx, ConvertedDraws.DrawKind.INSTANCED, mode, count, type, indices, 0, primcount)) return;
            RENDER_BACKEND.drawElementsInstanced(mode, count, type, indices, primcount);
        } finally {
            if (locked) releaseDrawLock();
        }
    }

    public static void glDrawArraysInstanced(int mode, int first, int count, int primcount) {
        if (DepthEcho.skipsCall()) return;
        rejectExitCapture();
        drawCalls++;
        final GLContextState glCtx = ctx();
        final boolean locked = acquireDrawLock();
        try {
            warnIfInstancedWideLines(mode);
            preDraw(glCtx, mode);
            if (ConvertedDraws.convertsMode(glCtx, mode)) {
                if (!ConvertedDraws.rejectsNegative(count)) ConvertedDraws.drawArrays(glCtx, mode, first, count, primcount, 0, true);
            } else {
                RENDER_BACKEND.drawArraysInstanced(mode, first, count, primcount);
            }
        } finally {
            if (locked) releaseDrawLock();
        }
    }

    public static void glDrawRangeElements(int mode, int start, int end, int count, int type, long indices) {
        if (DepthEcho.skipsCall()) return;
        rejectExitCapture();
        final GLContextState glCtx = ctx();
        final boolean locked = acquireDrawLock();
        try {
            if (widensLineDraw(mode, count)) {
                drawLinesAsQuads(glCtx, lineElementsFromBuffer(glCtx, mode, count, type, indices));
                return;
            }
            preDraw(glCtx, mode);
            if (drawsConvertedElements(glCtx, ConvertedDraws.DrawKind.PLAIN, mode, count, type, indices, 0, 1)) return;
            RENDER_BACKEND.drawRangeElements(mode, start, end, count, type, indices);
        } finally {
            if (locked) releaseDrawLock();
        }
    }

    public static void glDrawRangeElementsBaseVertex(int mode, int start, int end, int count, int type, long indices, int baseVertex) {
        if (DepthEcho.skipsCall()) return;
        rejectExitCapture();
        if (drawsConvertedElements(ctx(), ConvertedDraws.DrawKind.BASE_VERTEX, mode, count, type, indices, baseVertex, 1)) return;
        RENDER_BACKEND.drawRangeElementsBaseVertex(mode, start, end, count, type, indices, baseVertex);
    }

    public static void glMultiDrawArrays(int mode, IntBuffer firsts, IntBuffer counts) {
        if (DepthEcho.skipsCall()) return;
        rejectExitCapture();
        final GLContextState glCtx = ctx();
        final boolean locked = acquireDrawLock();
        try {
            if (LineQuads.isLineMode(mode) && ffpWidensLineQuads()) {
                for (int i = firsts.position(); i < firsts.limit(); i++) {
                    final int count = counts.get(counts.position() + i - firsts.position());
                    if (LineQuads.segmentCount(mode, count) == 0) continue;
                    drawLinesAsQuads(glCtx, ImmediateModeRecorder.processDrawArraysFromAttribs(mode, firsts.get(i), count));
                }
                return;
            }
            preDraw(glCtx, mode);
            if (ConvertedDraws.convertsMode(glCtx, mode)) {
                for (int i = counts.position(); i < counts.position() + firsts.remaining(); i++) {
                    if (ConvertedDraws.rejectsNegative(counts.get(i))) return;
                }
                for (int i = firsts.position(); i < firsts.limit(); i++) {
                    ConvertedDraws.drawArrays(glCtx, mode, firsts.get(i), counts.get(counts.position() + i - firsts.position()), 1, 0, false);
                }
                return;
            }
            RENDER_BACKEND.multiDrawArrays(mode, firsts, counts);
            RENDER_BACKEND.keepAlive(firsts);
            RENDER_BACKEND.keepAlive(counts);
        } finally {
            if (locked) releaseDrawLock();
        }
    }

    public static void glPrimitiveRestartIndex(int index) {
        rejectExitCapture();
        if (!isCachingEnabled()) {
            RENDER_BACKEND.primitiveRestartIndex(index);
            return;
        }
        restorePrimitiveRestartIndex(ctx(), index);
    }

    static void restorePrimitiveRestartIndex(GLContextState glCtx, int index) {
        if (glCtx.primitiveRestartIndex == index) return;
        beforeUncapturedStateChange();
        glCtx.primitiveRestartIndex = index;
        glCtx.updatePrimitiveRestart();
        glCtx.generations[GEN_RASTER]++;
        RENDER_BACKEND.primitiveRestartIndex(index);
    }

    public static void glProvokingVertex(int mode) {
        rejectExitCapture();
        final RecordMode recordMode = DisplayListManager.getRecordMode();
        if (recordMode != RecordMode.NONE) {
            DisplayListManager.recordProvokingVertex(mode);
            if (recordMode == RecordMode.COMPILE) return;
        }
        if (mode != GL32.GL_FIRST_VERTEX_CONVENTION && mode != GL32.GL_LAST_VERTEX_CONVENTION) {
            recordError(GL11.GL_INVALID_ENUM);
            return;
        }
        if (!isCachingEnabled()) {
            RENDER_BACKEND.provokingVertex(mode);
            return;
        }
        final GLContextState glCtx = ctx();
        if (glCtx.provokingVertex == mode) return;
        beforeUncapturedStateChange();
        glCtx.provokingVertex = mode;
        glCtx.generations[GEN_RASTER]++;
        ProvokingVertexEmulation.update(glCtx);
        if (!glCtx.lineStippleActive) RENDER_BACKEND.provokingVertex(mode);
    }

    static int issuedProvokingVertex(GLContextState glCtx) {
        return glCtx.lineStippleActive ? GL32.GL_FIRST_VERTEX_CONVENTION : glCtx.provokingVertex;
    }

    static void issueProvokingVertex(GLContextState glCtx) {
        ProvokingVertexEmulation.update(glCtx);
        RENDER_BACKEND.provokingVertex(issuedProvokingVertex(glCtx));
    }

    public static void glPatchParameteri(int pname, int value) {
        rejectExitCapture();
        final RecordMode recordMode = DisplayListManager.getRecordMode();
        if (recordMode != RecordMode.NONE) {
            DisplayListManager.recordPatchParameteri(pname, value);
            if (recordMode == RecordMode.COMPILE) return;
        }
        if (pname != GL40.GL_PATCH_VERTICES) {
            recordError(GL11.GL_INVALID_ENUM);
            return;
        }
        if (value <= 0) {
            recordError(GL11.GL_INVALID_VALUE);
            return;
        }
        final boolean caching = isCachingEnabled();
        final GLContextState glCtx = ctx();
        if (caching && glCtx.patchVertices == value) return;
        if (value > ConstantInts.MAX_PATCH_VERTICES) {
            recordError(GL11.GL_INVALID_VALUE);
            return;
        }
        beforeUncapturedStateChange();
        RENDER_BACKEND.patchParameteri(pname, value);
        if (caching) {
            glCtx.patchVertices = value;
            glCtx.generations[GEN_RASTER]++;
        }
    }

    private static float[] patchLevels(GLContextState glCtx, int pname) {
        return switch (pname) {
            case GL40.GL_PATCH_DEFAULT_OUTER_LEVEL -> glCtx.patchDefaultOuterLevel;
            case GL40.GL_PATCH_DEFAULT_INNER_LEVEL -> glCtx.patchDefaultInnerLevel;
            default -> null;
        };
    }

    public static void glPatchParameterfv(int pname, FloatBuffer values) {
        rejectExitCapture();
        final RecordMode recordMode = DisplayListManager.getRecordMode();
        if (recordMode != RecordMode.NONE) {
            DisplayListManager.recordPatchParameterfv(pname, values);
            if (recordMode == RecordMode.COMPILE) return;
        }
        final GLContextState glCtx = ctx();
        final float[] levels = patchLevels(glCtx, pname);
        if (levels == null) {
            recordError(GL11.GL_INVALID_ENUM);
            return;
        }
        final boolean caching = isCachingEnabled();
        if (caching && matchesLevels(levels, values)) return;
        beforeUncapturedStateChange();
        RENDER_BACKEND.patchParameterfv(pname, values);
        RENDER_BACKEND.keepAlive(values);
        if (caching) {
            final int pos = values.position();
            for (int i = 0; i < levels.length; i++) levels[i] = values.get(pos + i);
            glCtx.generations[GEN_RASTER]++;
        }
    }

    private static boolean matchesLevels(float[] levels, FloatBuffer values) {
        final int pos = values.position();
        for (int i = 0; i < levels.length; i++) {
            if (Float.compare(levels[i], values.get(pos + i)) != 0) return false;
        }
        return true;
    }

    public static void glPatchParameterfv(int pname, float[] values) {
        final FloatBuffer scratch = ctx().patchScratch;
        scratch.clear();
        scratch.put(values, 0, Math.min(values.length, scratch.capacity())).flip();
        glPatchParameterfv(pname, scratch);
    }

    public static void glPatchParameter(int pname, FloatBuffer values) {
        glPatchParameterfv(pname, values);
    }

    static void replayPatchParameters(GLContextState glCtx) {
        if (glCtx.patchVertices != 3) RENDER_BACKEND.patchParameteri(GL40.GL_PATCH_VERTICES, glCtx.patchVertices);
        replayPatchLevels(glCtx, GL40.GL_PATCH_DEFAULT_OUTER_LEVEL, glCtx.patchDefaultOuterLevel);
        replayPatchLevels(glCtx, GL40.GL_PATCH_DEFAULT_INNER_LEVEL, glCtx.patchDefaultInnerLevel);
    }

    private static void replayPatchLevels(GLContextState glCtx, int pname, float[] levels) {
        boolean defaults = true;
        for (float level : levels) defaults &= level == 1.0f;
        if (defaults) return;
        final FloatBuffer scratch = glCtx.patchScratch;
        scratch.clear();
        scratch.put(levels).flip();
        RENDER_BACKEND.patchParameterfv(pname, scratch);
    }

    public static void glDrawArrays(int mode, int first, int count) {
        if (DepthEcho.skipsCall()) return;
        rejectExitCapture();
        drawCalls++;
        CommandRecorder savedRecorder = null;
        final RecordMode recordMode = DisplayListManager.getRecordMode();
        if (recordMode != RecordMode.NONE) {
            final DirectTessellator result = ImmediateModeRecorder.processDrawArraysFromAttribs(mode, first, count);
            if (result != null) {
                DisplayListManager.addImmediateModeDraw(result);
            }
            if (recordMode == RecordMode.COMPILE) {
                return;
            }
            DisplayListManager.flushAll();
            savedRecorder = DisplayListManager.pauseRecording();
        } else if (FeedbackManager.isFeedbackMode()) {
            FeedbackManager.processDrawArrays(mode, first, count);
            return;
        }
        final GLContextState glCtx = ctx();
        final boolean locked = acquireDrawLock();
        try {
            if (widensLineDraw(mode, count)) {
                drawLinesAsQuads(glCtx, ImmediateModeRecorder.processDrawArraysFromAttribs(mode, first, count));
                return;
            }
            final boolean ffpExt = FfpExtendedAttribs.maybeBind(glCtx, mode, first, count);
            try {
                preDraw(glCtx, mode);
                if (ConvertedDraws.convertsMode(glCtx, mode)) {
                    if (!ConvertedDraws.rejectsNegative(count)) ConvertedDraws.drawArrays(glCtx, mode, first, count, 1, 0, false);
                } else {
                    RENDER_BACKEND.drawArrays(mode, first, count);
                }
            } finally {
                if (ffpExt) FfpExtendedAttribs.unbind();
            }
        } finally {
            if (locked) releaseDrawLock();
            if (savedRecorder != null) DisplayListManager.resumeRecording(savedRecorder);
        }
    }

    public static void glNewList(int list, int mode) {
        rejectExitCapture();
        DisplayListManager.glNewList(list, mode);
    }

    public static void glEndList() {
        rejectExitCapture();
        DisplayListManager.glEndList();
    }

    static final DisplayListIDAllocator displayListIdAllocator = new DisplayListIDAllocator();

    public static int glGenLists(int range) {
        rejectExitCapture();
        return displayListIdAllocator.allocRange(range);
    }

    public static boolean glIsList(int list) {
        rejectExitCapture();
        return displayListIdAllocator.isAllocated(list);
    }

    /**
     * Delete display lists and free their VBO resources.
     */
    public static void glDeleteLists(int list, int range) {
        rejectExitCapture();
        final boolean locked = acquireDrawLock();
        try {
            synchronized (displayListIdAllocator) {
                DisplayListManager.glDeleteLists(list, range);
                displayListIdAllocator.freeRange(list, range);
            }
        } finally {
            if (locked) releaseDrawLock();
        }
    }

    /**
     * Get a compiled display list from the cache. Used for executing nested display lists.
     *
     * @param list The display list ID
     * @return The CompiledDisplayList, or null if not found
     */
    public static CompiledDisplayList getDisplayList(int list) {
        return DisplayListManager.getDisplayList(list);
    }

    public static void glCallList(int list) {
        rejectExitCapture();
        if (!DisplayListManager.isRecording()) BatchStateGuard.beforeDraw();
        if (!GLDebug.isActive()) {
            DisplayListManager.glCallList(list);
            return;
        }
        GLDebug.pushGroup("glCallList ", list);
        try {
            DisplayListManager.glCallList(list);
        } finally {
            GLDebug.popGroup();
        }
    }

    public static int getListMode() {
        return DisplayListManager.getListMode();
    }

    public static boolean ffpWidensLineQuads() {
        final GLContextState glCtx = ctx();
        return GLSMRasterizer.wideLineEmulationEnabled && glCtx.activeProgram == 0 && glCtx.lineState.getWidth() > 1.0f
            && !DisplayListManager.isRecording();
    }

    private static boolean widensLineDraw(int mode, int count) {
        return LineQuads.isLineMode(mode) && LineQuads.segmentCount(mode, count) > 0 && ffpWidensLineQuads();
    }

    private static void drawLinesAsQuads(GLContextState glCtx, DirectTessellator lines) {
        if (lines == null) return;
        if (readsBufferObject(glCtx.vaos)) {
            warnOnce("line-readback", "Wide GL_LINES drawn from a buffer object; widening them reads the buffer back, which can wait for the GPU");
        }
        final int vao = glCtx.boundVAO;
        final int vbo = glCtx.boundVBO;
        TessellatorStreamingDrawer.drawDirect(lines);
        GLSMVertexInput.glBindVertexArray(vao);
        GLSMBuffers.glBindBuffer(GL15.GL_ARRAY_BUFFER, vbo);
    }

    private static DirectTessellator lineElementsFromBuffer(GLContextState glCtx, int mode, int count, int type, long offset) {
        if (glCtx.vaos.boundEBO == 0) return null;
        final ByteBuffer indices = MemoryUtilities.memAlloc(count * GLTypes.sizeBytes(type));
        try {
            GLSMBuffers.glGetBufferSubData(GL15.GL_ELEMENT_ARRAY_BUFFER, offset, indices);
            return ImmediateModeRecorder.processDrawElementsFromAttribs(mode, count, type, MemoryUtilities.memAddress0(indices));
        } finally {
            MemoryUtilities.memFree(indices);
        }
    }

    private static void warnIfInstancedWideLines(int mode) {
        if (LineQuads.isLineMode(mode) && ffpWidensLineQuads()) {
            warnOnce("instanced-wide-lines", "Instanced wide GL_LINES are not widened and draw 1 px wide");
        }
    }

    private static boolean readsBufferObject(VAOManager vaos) {
        for (int i = 0; i < VAOManager.MAX_ATTRIBS; i++) {
            if (vaos.isAttribEnabled(i) && vaos.attribVBO(i) != 0) return true;
        }
        return false;
    }

    private static void prepareLineEmulation(GLContextState glCtx, int drawMode) {
        setLineStippleActive(glCtx, (LineQuads.isLineMode(drawMode) || glCtx.lineQuadsActive) && glCtx.lineStippleState.isEnabled());
    }

    private static void setLineStippleActive(GLContextState glCtx, boolean active) {
        if (glCtx.lineStippleActive == active) return;
        glCtx.lineStippleActive = active;
        glCtx.generations[GEN_RASTER]++;
        issueProvokingVertex(glCtx);
    }

    public static void glFlush() {
        rejectExitCapture();
        RENDER_BACKEND.flush();
    }

    public static void glFinish() {
        rejectExitCapture();
        RENDER_BACKEND.finish();
    }

    public static void glMultiDrawArraysIndirectCount(int mode, long indirect, long drawcount, int maxdrawcount, int stride) {
        rejectExitCapture();
        final GLContextState glCtx = ctx();
        if (ConvertedDraws.convertsArraysIndirectCount(glCtx, mode)) {
            if (ConvertedDraws.rejectsNegative(maxdrawcount)) return;
            ConvertedDraws.drawArraysIndirect(glCtx, mode, indirect, ConvertedDraws.readDrawCount(glCtx, drawcount, maxdrawcount), stride);
            return;
        }
        RENDER_BACKEND.multiDrawArraysIndirectCount(mode, indirect, drawcount, maxdrawcount, stride);
    }

    public static void glMultiDrawElementsIndirectCount(int mode, int type, long indirect, long drawcount, int maxdrawcount, int stride) {
        rejectExitCapture();
        final GLContextState glCtx = ctx();
        if (ConvertedDraws.convertsElementsIndirect(glCtx, mode, type, true)) {
            if (ConvertedDraws.rejectsNegative(maxdrawcount)) return;
            ConvertedDraws.drawElementsIndirect(glCtx, mode, type, indirect, ConvertedDraws.readDrawCount(glCtx, drawcount, maxdrawcount), stride);
            return;
        }
        RENDER_BACKEND.multiDrawElementsIndirectCount(mode, type, indirect, drawcount, maxdrawcount, stride);
    }

    public static void glCallLists(IntBuffer lists) {
        while (lists.hasRemaining()) {
            final int listId = lists.get() + ctx().listBase;
            glCallList(listId);
        }
    }

    public static void glCallLists(ShortBuffer lists) {
        while (lists.hasRemaining()) {
            final int listId = (lists.get() & 0xFFFF) + ctx().listBase;
            glCallList(listId);
        }
    }

    public static void glCallLists(ByteBuffer lists) {
        while (lists.hasRemaining()) {
            final int listId = (lists.get() & 0xFF) + ctx().listBase;
            glCallList(listId);
        }
    }

    public static void glListBase(int base) {
        rejectExitCapture();
        ctx().listBase = base;
    }
    public static void nglMultiDrawElementsBaseVertex(int mode, long count, int type, long indices, int primcount, long basevertex) {
        rejectExitCapture();
        multiDrawElementsBaseVertex(mode, count, type, indices, primcount, basevertex);
    }

    public static void glObjectLabel(int identifier, int name, CharSequence label) { RENDER_BACKEND.objectLabel(identifier, name, label); }
    public static String glGetObjectLabel(int identifier, int name, int bufSize) { rejectExitCapture(); return RENDER_BACKEND.getObjectLabel(identifier, name); }
    private static final int FALLBACK_DEBUG_MESSAGE_LENGTH = 1024;
    private static final int FALLBACK_DEBUG_GROUP_STACK_DEPTH = 64;
    private static int maxDebugMessageLength = FALLBACK_DEBUG_MESSAGE_LENGTH;
    private static int maxDebugGroupStackDepth = FALLBACK_DEBUG_GROUP_STACK_DEPTH;

    static void probeDebugLimits() {
        final int messageLimit = RENDER_BACKEND.getInteger(GL43.GL_MAX_DEBUG_MESSAGE_LENGTH);
        final int depthLimit = RENDER_BACKEND.getInteger(GL43.GL_MAX_DEBUG_GROUP_STACK_DEPTH);
        maxDebugMessageLength = messageLimit > 0 ? messageLimit : FALLBACK_DEBUG_MESSAGE_LENGTH;
        maxDebugGroupStackDepth = depthLimit > 0 ? depthLimit : FALLBACK_DEBUG_GROUP_STACK_DEPTH;
    }

    private static boolean validDebugGroupPush(GLContextState glCtx, int source, int messageBytes) {
        if (source != GL43.GL_DEBUG_SOURCE_APPLICATION && source != GL43.GL_DEBUG_SOURCE_THIRD_PARTY) {
            recordError(GL11.GL_INVALID_ENUM);
            return false;
        }
        if (messageBytes >= maxDebugMessageLength) {
            recordError(GL11.GL_INVALID_VALUE);
            return false;
        }
        if (1 + glCtx.debugGroupDepth >= maxDebugGroupStackDepth) {
            recordError(GL11.GL_STACK_OVERFLOW);
            return false;
        }
        return true;
    }

    private static int utf8Length(CharSequence text) {
        int bytes = 0;
        for (int i = 0, n = text.length(); i < n; i++) {
            final char c = text.charAt(i);
            if (c < 0x80) {
                bytes++;
            } else if (c < 0x800) {
                bytes += 2;
            } else if (Character.isHighSurrogate(c) && i + 1 < n && Character.isLowSurrogate(text.charAt(i + 1))) {
                bytes += 4;
                i++;
            } else {
                bytes += 3;
            }
        }
        return bytes;
    }

    public static void glPushDebugGroup(int source, int id, CharSequence message) {
        rejectExitCapture();
        if (Thread.currentThread() != MainThread && !RENDER_BACKEND.hasContextOnThread()) return;
        final GLContextState glCtx = ctx();
        if (!validDebugGroupPush(glCtx, source, utf8Length(message))) return;
        glCtx.debugGroupDepth++;
        RENDER_BACKEND.pushDebugGroup(source, id, message);
    }

    public static void glPushDebugGroup(int source, int id, ByteBuffer message) {
        rejectExitCapture();
        if (Thread.currentThread() != MainThread && !RENDER_BACKEND.hasContextOnThread()) return;
        final GLContextState glCtx = ctx();
        if (!validDebugGroupPush(glCtx, source, message.remaining())) return;
        CharBuffer chars = glCtx.debugMessageChars;
        if (chars == null || chars.capacity() < maxDebugMessageLength) chars = glCtx.debugMessageChars = CharBuffer.allocate(maxDebugMessageLength);
        final CharsetDecoder decoder = glCtx.debugMessageDecoder;
        chars.clear();
        decoder.reset();
        decoder.decode(message.duplicate(), chars, true);
        decoder.flush(chars);
        chars.flip();
        glCtx.debugGroupDepth++;
        RENDER_BACKEND.pushDebugGroup(source, id, chars);
    }

    public static void glPopDebugGroup() {
        rejectExitCapture();
        if (Thread.currentThread() != MainThread && !RENDER_BACKEND.hasContextOnThread()) return;
        final GLContextState glCtx = ctx();
        if (glCtx.debugGroupDepth == 0) {
            recordError(GL11.GL_STACK_UNDERFLOW);
            return;
        }
        glCtx.debugGroupDepth--;
        RENDER_BACKEND.popDebugGroup();
    }
    public static void glDebugMessageInsert(int source, int type, int id, int severity, CharSequence buf) { RENDER_BACKEND.debugMessageInsert(source, type, id, severity, buf); }
    public static void glDebugMessageControl(int source, int type, int severity, IntBuffer ids, boolean enabled) { RENDER_BACKEND.debugMessageControl(source, type, severity, ids, enabled); RENDER_BACKEND.keepAlive(ids); }

    public static int glGetDebugMessageLog(int count, IntBuffer sources, IntBuffer types, IntBuffer ids, IntBuffer severities, IntBuffer lengths, ByteBuffer messageLog) {
        rejectExitCapture();
        return RENDER_BACKEND.getDebugMessageLog(count, sources, types, ids, severities, lengths, messageLog);
    }

    public static void registerDebugMessageListener(GLDebugMessageListener listener, long userParam) {
        RENDER_BACKEND.debugMessageCallback(listener, userParam);
    }

    public static void glDebugMessageCallback(KHRDebugCallback callback) {
        RENDER_BACKEND.debugMessageCallback(GLDebug.adaptDebugCallback(callback), 0L);
    }

    public static void glAccum(int op, float value) {
        guardUnsupportedFFP("glAccum", "The accumulation buffer is not available in GL 3.3 core profile.");
    }

    public static void glFeedbackBuffer(int type, FloatBuffer buffer) {
        rejectExitCapture();
        FeedbackManager.glFeedbackBuffer(type, buffer);
    }

    public static int glRenderMode(int mode) {
        rejectExitCapture();
        return FeedbackManager.glRenderMode(mode);
    }

    public static void glPassThrough(float token) {
        rejectExitCapture();
        FeedbackManager.glPassThrough(token);
    }

    private static boolean selectWarned = false;

    public static void glSelectBuffer(IntBuffer buffer) {
        rejectExitCapture();
        if (!selectWarned) {
            LOGGER.warn("glSelectBuffer: selection mode not emulated");
            selectWarned = true;
        }
    }

    public static void glInitNames() { /* no-op: ignored outside GL_SELECT */ }

    public static void glPushName(int name) { /* no-op */ }

    public static void glPopName() { /* no-op */ }

    public static void glLoadName(int name) { /* no-op */ }

    /**
     * Draw modes that rely on the previous vertex data cannot be merged currently.
     * It is possible to merge them using Index Buffers, but currently unimplemented.
     */
    public static boolean isContinuousDraw(int drawMode) {
        return drawMode == GL11.GL_TRIANGLE_STRIP || drawMode == GL11.GL_TRIANGLE_FAN
            || drawMode == GL11.GL_LINE_STRIP || drawMode == GL11.GL_LINE_LOOP
            || drawMode == GL11.GL_QUAD_STRIP || drawMode == GL11.GL_POLYGON;
    }
}
