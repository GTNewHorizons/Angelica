package com.gtnewhorizons.angelica.glsm;

import com.gtnewhorizons.angelica.glsm.DisplayListManager.RecordMode;
import com.gtnewhorizons.angelica.glsm.backend.ScreenCapture;
import com.gtnewhorizons.angelica.glsm.stacks.DrawBuffersStack;
import com.gtnewhorizons.angelica.glsm.states.FramebufferState;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL21;
import org.lwjgl.opengl.GL30;
import java.nio.ByteBuffer;
import java.nio.FloatBuffer;
import java.nio.IntBuffer;

import static com.gtnewhorizons.angelica.glsm.GLContextState.GEN_FRAMEBUFFER;
import static com.gtnewhorizons.angelica.glsm.GLStateManager.MainThread;
import static com.gtnewhorizons.angelica.glsm.GLStateManager.beforeUncapturedStateChange;
import static com.gtnewhorizons.angelica.glsm.GLStateManager.ctx;
import static com.gtnewhorizons.angelica.glsm.GLStateManager.isCachingEnabled;
import static com.gtnewhorizons.angelica.glsm.GLStateManager.mod;
import static com.gtnewhorizons.angelica.glsm.GLStateManager.recordError;
import static com.gtnewhorizons.angelica.glsm.GLStateManager.rejectExitCapture;
import static com.gtnewhorizons.angelica.glsm.GLStateManager.requireContext;
import static com.gtnewhorizons.angelica.glsm.backend.BackendManager.RENDER_BACKEND;

public final class GLSMFramebuffer {

    private GLSMFramebuffer() {}

    // This setting varies depending on driver, so it gets queried at runtime
    public static int DEFAULT_DRAW_BUFFER = GL11.GL_BACK;
    public static boolean framebufferCompletenessIsMeaningful() { return RENDER_BACKEND.framebufferCompletenessIsMeaningful(); }

    static int drawFramebufferBits(GLContextState glCtx, boolean stencil) {
        final int sizePname = stencil ? GL30.GL_FRAMEBUFFER_ATTACHMENT_STENCIL_SIZE : GL30.GL_FRAMEBUFFER_ATTACHMENT_DEPTH_SIZE;
        if (glCtx.drawFramebuffer == 0) {
            return RENDER_BACKEND.getFramebufferAttachmentParameteri(GL30.GL_DRAW_FRAMEBUFFER, stencil ? GL11.GL_STENCIL : GL11.GL_DEPTH, sizePname);
        }
        final int attachment = stencil ? GL30.GL_STENCIL_ATTACHMENT : GL30.GL_DEPTH_ATTACHMENT;
        if (RENDER_BACKEND.getFramebufferAttachmentParameteri(GL30.GL_DRAW_FRAMEBUFFER, attachment, GL30.GL_FRAMEBUFFER_ATTACHMENT_OBJECT_TYPE) == GL11.GL_NONE) {
            return 0;
        }
        return RENDER_BACKEND.getFramebufferAttachmentParameteri(GL30.GL_DRAW_FRAMEBUFFER, attachment, sizePname);
    }

    static void queryDefaultDrawBuffer() {
        DEFAULT_DRAW_BUFFER = RENDER_BACKEND.getInteger(GL11.GL_DRAW_BUFFER);
        final FramebufferState defaults = ctx().defaultFramebufferState;
        defaults.drawBuffers[0] = DEFAULT_DRAW_BUFFER;
        defaults.readBuffer = DEFAULT_DRAW_BUFFER;
    }

    public static void markRedrawnEachFrame(int framebuffer) {
        framebufferState(ctx(), framebuffer).redrawnEachFrame = true;
    }

    static FramebufferState framebufferState(GLContextState glCtx, int framebuffer) {
        if (framebuffer == 0) return glCtx.defaultFramebufferState;
        FramebufferState state = glCtx.framebufferStates.get(framebuffer);
        if (state == null) {
            state = new FramebufferState(GL30.GL_COLOR_ATTACHMENT0, GL30.GL_COLOR_ATTACHMENT0);
            final FramebufferState other = glCtx.framebufferStates.putIfAbsent(framebuffer, state);
            if (other != null) return other;
        }
        return state;
    }

    private static void syncBoundFramebufferStates(GLContextState glCtx, boolean draw, boolean read) {
        if (draw) {
            final FramebufferState state = framebufferState(glCtx, glCtx.drawFramebuffer);
            if (state != glCtx.drawBuffer.current()) mod(glCtx.drawBuffer).setCurrent(state);
        }
        if (read) {
            final FramebufferState state = framebufferState(glCtx, glCtx.readFramebuffer);
            if (state != glCtx.readBuffer.current()) mod(glCtx.readBuffer).setCurrent(state);
        }
    }

    static void applyRestoredDrawBuffers(GLContextState glCtx, int[] saved) {
        boolean multiple = false;
        for (int i = 1; i < saved.length; i++) multiple |= saved[i] != GL11.GL_NONE;
        final int framebuffer = glCtx.drawFramebuffer;
        if (!multiple) {
            if (!validDrawBuffer(framebuffer, saved[0])) return;
        } else {
            final IntBuffer scratch = glCtx.drawBuffersScratch;
            scratch.clear();
            scratch.put(saved).flip();
            if (!validDrawBuffers(framebuffer, scratch, 0)) return;
        }
        System.arraycopy(saved, 0, glCtx.drawBuffer.current().drawBuffers, 0, saved.length);
        issueDrawBuffers(glCtx);
    }

    static void applyRestoredReadBuffer(GLContextState glCtx, int saved) {
        if (!validReadBuffer(glCtx.readFramebuffer, saved)) return;
        glCtx.readBuffer.current().readBuffer = saved;
        RENDER_BACKEND.readBuffer(saved);
    }

    private static void issueSingleDrawBuffer(int mode) {
        if (RenderSystem.isGLES()) {
            RENDER_BACKEND.drawBuffers(mode);
        } else {
            RENDER_BACKEND.drawBuffer(mode);
        }
    }

    static void issueDrawBuffers(GLContextState glCtx) {
        final int[] buffers = glCtx.drawBuffer.current().drawBuffers;
        int last = 0;
        for (int i = 1; i < buffers.length; i++) {
            if (buffers[i] != GL11.GL_NONE) last = i;
        }
        if (last == 0) {
            issueSingleDrawBuffer(buffers[0]);
            return;
        }
        final IntBuffer scratch = glCtx.drawBuffersScratch;
        scratch.clear();
        for (int i = 0; i <= last; i++) scratch.put(i, buffers[i]);
        scratch.limit(last + 1);
        RENDER_BACKEND.drawBuffers(scratch);
    }

    private static int drawBufferAt(IntBuffer bufs, int single, int count, int pos, int i) {
        return i >= count ? GL11.GL_NONE : bufs == null ? single : bufs.get(pos + i);
    }

    private static void changeDrawBuffers(GLContextState glCtx, int framebuffer, IntBuffer bufs, int single) {
        if (!isCachingEnabled()) {
            beforeUncapturedStateChange();
            return;
        }
        final FramebufferState state = framebufferState(glCtx, framebuffer);
        final int[] buffers = state.drawBuffers;
        final int count = bufs == null ? 1 : bufs.remaining();
        final int pos = bufs == null ? 0 : bufs.position();
        boolean same = true;
        for (int i = 0; i < buffers.length && same; i++) same = buffers[i] == drawBufferAt(bufs, single, count, pos, i);
        if (same) return;
        glCtx.generations[GEN_FRAMEBUFFER]++;
        if (state == glCtx.drawBuffer.current()) {
            beforeUncapturedStateChange();
            mod(glCtx.drawBuffer);
        }
        for (int i = 0; i < buffers.length; i++) buffers[i] = drawBufferAt(bufs, single, count, pos, i);
    }

    static boolean validDrawBufferIndex(int buf) {
        if (buf >= 0 && buf < GLStateManager.MAX_DRAW_BUFFERS) return true;
        recordError(GL11.GL_INVALID_VALUE);
        return false;
    }

    private static boolean validDrawBufferCount(int count) {
        if (count >= 0 && count <= GLStateManager.MAX_DRAW_BUFFERS) return true;
        recordError(GL11.GL_INVALID_VALUE);
        return false;
    }

    private static final int FRONT_LEFT_BIT = 1;
    private static final int BACK_LEFT_BIT = 1 << 1;
    private static final int FRONT_RIGHT_BIT = 1 << 2;
    private static final int BACK_RIGHT_BIT = 1 << 3;
    private static final int COLOR0_SHIFT = 4;
    private static final int UNSUPPORTED_BIT = 1 << (COLOR0_SHIFT + GLStateManager.MAX_DRAW_BUFFERS);
    private static final int BAD_MASK = -1;
    private static final int COLOR_ATTACHMENT_ENUMS = 32;

    private static boolean defaultSingleBuffered() {
        return DEFAULT_DRAW_BUFFER != GL11.GL_BACK && DEFAULT_DRAW_BUFFER != GL11.GL_BACK_LEFT;
    }

    private static int backToFront(int framebuffer, int buffer) {
        if (framebuffer != 0 || !defaultSingleBuffered()) return buffer;
        return switch (buffer) {
            case GL11.GL_BACK -> GL11.GL_FRONT;
            case GL11.GL_BACK_RIGHT -> GL11.GL_FRONT_RIGHT;
            case GL11.GL_BACK_LEFT -> GL11.GL_FRONT_LEFT;
            default -> buffer;
        };
    }

    private static int supportedBufferMask(int framebuffer) {
        if (framebuffer != 0) return ((1 << GLStateManager.MAX_DRAW_BUFFERS) - 1) << COLOR0_SHIFT;
        return defaultSingleBuffered() ? FRONT_LEFT_BIT : FRONT_LEFT_BIT | BACK_LEFT_BIT;
    }

    private static int drawBufferMask(int framebuffer, int buffer) {
        return switch (backToFront(framebuffer, buffer)) {
            case GL11.GL_NONE -> 0;
            case GL11.GL_FRONT -> FRONT_LEFT_BIT | FRONT_RIGHT_BIT;
            case GL11.GL_BACK -> BACK_LEFT_BIT | BACK_RIGHT_BIT;
            case GL11.GL_RIGHT -> FRONT_RIGHT_BIT | BACK_RIGHT_BIT;
            case GL11.GL_FRONT_RIGHT -> FRONT_RIGHT_BIT;
            case GL11.GL_BACK_RIGHT -> BACK_RIGHT_BIT;
            case GL11.GL_BACK_LEFT -> BACK_LEFT_BIT;
            case GL11.GL_FRONT_AND_BACK -> FRONT_LEFT_BIT | BACK_LEFT_BIT | FRONT_RIGHT_BIT | BACK_RIGHT_BIT;
            case GL11.GL_LEFT -> FRONT_LEFT_BIT | BACK_LEFT_BIT;
            case GL11.GL_FRONT_LEFT -> FRONT_LEFT_BIT;
            case GL11.GL_AUX0, GL11.GL_AUX1, GL11.GL_AUX2, GL11.GL_AUX3 -> UNSUPPORTED_BIT;
            default -> {
                final int attachment = buffer - GL30.GL_COLOR_ATTACHMENT0;
                if (attachment >= 0 && attachment < GLStateManager.MAX_DRAW_BUFFERS) yield 1 << (COLOR0_SHIFT + attachment);
                yield attachment >= 0 && attachment < COLOR_ATTACHMENT_ENUMS ? UNSUPPORTED_BIT : BAD_MASK;
            }
        };
    }

    private static int readBufferBit(int framebuffer, int buffer) {
        return switch (backToFront(framebuffer, buffer)) {
            case GL11.GL_FRONT, GL11.GL_LEFT, GL11.GL_FRONT_LEFT, GL11.GL_FRONT_AND_BACK -> FRONT_LEFT_BIT;
            case GL11.GL_BACK, GL11.GL_BACK_LEFT -> BACK_LEFT_BIT;
            case GL11.GL_RIGHT, GL11.GL_FRONT_RIGHT -> FRONT_RIGHT_BIT;
            case GL11.GL_BACK_RIGHT -> BACK_RIGHT_BIT;
            case GL11.GL_AUX0, GL11.GL_AUX1, GL11.GL_AUX2, GL11.GL_AUX3 -> UNSUPPORTED_BIT;
            default -> {
                final int attachment = buffer - GL30.GL_COLOR_ATTACHMENT0;
                if (attachment >= 0 && attachment < GLStateManager.MAX_DRAW_BUFFERS) yield 1 << (COLOR0_SHIFT + attachment);
                yield attachment >= 0 && attachment < COLOR_ATTACHMENT_ENUMS ? UNSUPPORTED_BIT : 0;
            }
        };
    }

    private static boolean validDrawBuffer(int framebuffer, int buffer) {
        if (buffer == GL11.GL_NONE) return true;
        final int mask = drawBufferMask(framebuffer, buffer);
        if (mask == BAD_MASK) {
            recordError(GL11.GL_INVALID_ENUM);
            return false;
        }
        if ((mask & supportedBufferMask(framebuffer)) == 0) {
            recordError(GL11.GL_INVALID_OPERATION);
            return false;
        }
        return true;
    }

    private static boolean backIsSingleDrawBuffer() {
        return GLStateManager.capabilities == null || GLStateManager.capabilities.OpenGL40;
    }

    private static boolean validDrawBuffers(int framebuffer, IntBuffer bufs, int single) {
        final int count = bufs == null ? 1 : bufs.remaining();
        if (!validDrawBufferCount(count)) return false;
        final int pos = bufs == null ? 0 : bufs.position();
        final boolean gles = RenderSystem.isGLES();
        if (gles && framebuffer == 0) {
            final int first = count == 1 ? (bufs == null ? single : bufs.get(pos)) : GL11.GL_NONE;
            if (count != 1 || (first != GL11.GL_NONE && first != GL11.GL_BACK)) {
                recordError(GL11.GL_INVALID_OPERATION);
                return false;
            }
        }
        final int supported = supportedBufferMask(framebuffer);
        int used = 0;
        for (int i = 0; i < count; i++) {
            final int buffer = bufs == null ? single : bufs.get(pos + i);
            if (!gles && buffer == GL11.GL_BACK && framebuffer == 0 && backIsSingleDrawBuffer()) {
                if (count != 1) {
                    recordError(GL11.GL_INVALID_OPERATION);
                    return false;
                }
            } else if (buffer == GL11.GL_FRONT || buffer == GL11.GL_LEFT || buffer == GL11.GL_RIGHT || buffer == GL11.GL_FRONT_AND_BACK
                || (buffer == GL11.GL_BACK && !gles)) {
                recordError(GL11.GL_INVALID_ENUM);
                return false;
            }
            int mask = drawBufferMask(framebuffer, buffer);
            if (mask == BAD_MASK) {
                recordError(GL11.GL_INVALID_ENUM);
                return false;
            }
            if (buffer == GL11.GL_NONE) continue;
            if (framebuffer != 0 && buffer >= GL30.GL_COLOR_ATTACHMENT0 + GLStateManager.MAX_DRAW_BUFFERS) {
                recordError(GL11.GL_INVALID_OPERATION);
                return false;
            }
            mask &= supported;
            if (mask == 0 || (gles && framebuffer != 0 && buffer != GL30.GL_COLOR_ATTACHMENT0 + i) || (mask & used) != 0) {
                recordError(GL11.GL_INVALID_OPERATION);
                return false;
            }
            used |= mask;
        }
        return true;
    }

    private static boolean validReadBuffer(int framebuffer, int buffer) {
        if (buffer == GL11.GL_NONE) return true;
        final boolean legal = !RenderSystem.isGLES() || buffer == GL11.GL_BACK
            || (buffer >= GL30.GL_COLOR_ATTACHMENT0 && buffer < GL30.GL_COLOR_ATTACHMENT0 + COLOR_ATTACHMENT_ENUMS);
        final int bit = legal ? readBufferBit(framebuffer, buffer) : 0;
        if (bit == 0) {
            recordError(GL11.GL_INVALID_ENUM);
            return false;
        }
        if ((bit & supportedBufferMask(framebuffer)) == 0) {
            recordError(GL11.GL_INVALID_OPERATION);
            return false;
        }
        return true;
    }

    static void armFirstClear() {
        firstClearPending = true;
    }

    public static void glDrawBuffer(int mode) {
        rejectExitCapture();
        final RecordMode recordMode = DisplayListManager.getRecordMode();
        if (recordMode != RecordMode.NONE) {
            DisplayListManager.recordDrawBuffer(mode);
            if (recordMode == RecordMode.COMPILE) {
                return;
            }
        }
        final GLContextState glCtx = ctx();
        if (!validDrawBuffer(glCtx.drawFramebuffer, mode)) return;
        changeDrawBuffers(glCtx, glCtx.drawFramebuffer, null, mode);
        issueSingleDrawBuffer(mode);
    }

    private static boolean firstClearPending;
    private static long firstClearBlockNanos;

    public static void glClear(int mask) {
        if (DepthEcho.replaying() && !DisplayListManager.isRecording()) return;
        rejectExitCapture();
        final RecordMode mode = DisplayListManager.getRecordMode();
        if (mode != RecordMode.NONE) {
            DisplayListManager.recordClear(mask);
            if (mode == RecordMode.COMPILE) {
                return;
            }
        }
        if (ctx().rasterizerDiscard.isEnabled() || FeedbackManager.getRenderMode() != GL11.GL_RENDER) {
            if ((mask & ~(GL11.GL_COLOR_BUFFER_BIT | GL11.GL_DEPTH_BUFFER_BIT | GL11.GL_STENCIL_BUFFER_BIT)) != 0) recordError(GL11.GL_INVALID_VALUE);
            return;
        }
        if (firstClearPending && Thread.currentThread() == MainThread && getDrawFramebuffer() == 0) {
            firstClearPending = false;
            final long start = System.nanoTime();
            RENDER_BACKEND.clear(mask);
            final long end = System.nanoTime();
            if (end - start > 0) {
                firstClearBlockNanos += end - start;
                RENDER_BACKEND.recordGate(end - start, end);
            }
            return;
        }
        RENDER_BACKEND.clear(mask);
    }

    public static long takeFirstClearBlockNanos() {
        final long value = firstClearBlockNanos;
        firstClearBlockNanos = 0L;
        return value;
    }

    public static void glReadPixels(int x, int y, int width, int height, int format, int type, ByteBuffer pixels) {
        rejectExitCapture();
        type = GLSMTextures.remapPixelTypeForGLES(format, type);
        GLSMBuffers.suspendPixelPackBuffer();
        RENDER_BACKEND.readPixels(x, y, width, height, format, type, pixels);
        GLSMBuffers.restorePixelPackBuffer(pixels);
    }
    public static void glReadPixels(int x, int y, int width, int height, int format, int type, FloatBuffer pixels) {
        rejectExitCapture();
        type = GLSMTextures.remapPixelTypeForGLES(format, type);
        GLSMBuffers.suspendPixelPackBuffer();
        RENDER_BACKEND.readPixels(x, y, width, height, format, type, pixels);
        GLSMBuffers.restorePixelPackBuffer(pixels);
    }
    public static void glReadPixels(int x, int y, int width, int height, int format, int type, IntBuffer pixels) {
        rejectExitCapture();
        type = GLSMTextures.remapPixelTypeForGLES(format, type);
        GLSMBuffers.suspendPixelPackBuffer();
        RENDER_BACKEND.readPixels(x, y, width, height, format, type, pixels);
        GLSMBuffers.restorePixelPackBuffer(pixels);
    }

    public static void glReadBuffer(int mode) {
        rejectExitCapture();
        if (DisplayListManager.isRecording()) {
            throw DisplayListManager.unsupportedInList("glReadBuffer");
        }
        final GLContextState glCtx = ctx();
        if (!validReadBuffer(glCtx.readFramebuffer, mode)) return;
        storeReadBuffer(glCtx, glCtx.readFramebuffer, mode);
        RENDER_BACKEND.readBuffer(mode);
    }

    public static void glDrawBuffers(int buffer) {
        rejectExitCapture();
        final RecordMode mode = DisplayListManager.getRecordMode();
        if (mode != RecordMode.NONE) {
            DisplayListManager.recordDrawBuffers(1, buffer);
            if (mode == RecordMode.COMPILE) {
                return;
            }
        }
        final GLContextState glCtx = ctx();
        if (!validDrawBuffers(glCtx.drawFramebuffer, null, buffer)) return;
        changeDrawBuffers(glCtx, glCtx.drawFramebuffer, null, buffer);
        RENDER_BACKEND.drawBuffers(buffer);
    }

    public static void glDrawBuffers(IntBuffer bufs) {
        rejectExitCapture();
        final RecordMode mode = DisplayListManager.getRecordMode();
        if (mode != RecordMode.NONE) {
            DisplayListManager.recordDrawBuffers(bufs.remaining(), bufs);
            if (mode == RecordMode.COMPILE) {
                return;
            }
        }
        final GLContextState glCtx = ctx();
        if (!validDrawBuffers(glCtx.drawFramebuffer, bufs, 0)) return;
        changeDrawBuffers(glCtx, glCtx.drawFramebuffer, bufs, 0);
        RENDER_BACKEND.drawBuffers(bufs);
        RENDER_BACKEND.keepAlive(bufs);
    }

    public static void glDrawBuffers(int[] bufs) {
        if (!validDrawBufferCount(bufs.length)) return;
        final IntBuffer scratch = ctx().drawBuffersScratch;
        scratch.clear();
        scratch.put(bufs).flip();
        glDrawBuffers(scratch);
    }

    private static void storeReadBuffer(GLContextState glCtx, int framebuffer, int mode) {
        if (!isCachingEnabled()) return;
        final FramebufferState state = framebufferState(glCtx, framebuffer);
        if (state.readBuffer == mode) return;
        if (state == glCtx.readBuffer.current()) mod(glCtx.readBuffer);
        state.readBuffer = mode;
        glCtx.generations[GEN_FRAMEBUFFER]++;
    }

    public static void glNamedFramebufferReadBuffer(int framebuffer, int mode) {
        rejectExitCapture();
        if (!validReadBuffer(framebuffer, mode)) return;
        storeReadBuffer(ctx(), framebuffer, mode);
        RENDER_BACKEND.namedFramebufferReadBuffer(framebuffer, mode);
    }

    public static void editFramebufferDrawBuffers(int framebuffer, IntBuffer bufs) {
        rejectExitCapture();
        if (!validDrawBuffers(framebuffer, bufs, 0)) return;
        final GLContextState glCtx = ctx();
        changeDrawBuffers(glCtx, framebuffer, bufs, 0);
        final int bound = glCtx.drawFramebuffer;
        if (bound != framebuffer) bindFramebufferInternal(glCtx, GL30.GL_DRAW_FRAMEBUFFER, framebuffer);
        RENDER_BACKEND.drawBuffers(bufs);
        RENDER_BACKEND.keepAlive(bufs);
        if (bound != framebuffer) bindFramebufferInternal(glCtx, GL30.GL_DRAW_FRAMEBUFFER, bound);
    }

    public static void editFramebufferReadBuffer(int framebuffer, int mode) {
        rejectExitCapture();
        if (!validReadBuffer(framebuffer, mode)) return;
        final GLContextState glCtx = ctx();
        storeReadBuffer(glCtx, framebuffer, mode);
        final int bound = glCtx.readFramebuffer;
        if (bound != framebuffer) bindFramebufferInternal(glCtx, GL30.GL_READ_FRAMEBUFFER, framebuffer);
        RENDER_BACKEND.readBuffer(mode);
        if (bound != framebuffer) bindFramebufferInternal(glCtx, GL30.GL_READ_FRAMEBUFFER, bound);
    }

    public static void glNamedFramebufferDrawBuffers(int framebuffer, IntBuffer bufs) {
        rejectExitCapture();
        if (!validDrawBuffers(framebuffer, bufs, 0)) return;
        changeDrawBuffers(ctx(), framebuffer, bufs, 0);
        RENDER_BACKEND.namedFramebufferDrawBuffers(framebuffer, bufs);
        RENDER_BACKEND.keepAlive(bufs);
    }
    public static boolean glIsFramebuffer(int framebuffer) { rejectExitCapture(); return RENDER_BACKEND.isFramebuffer(framebuffer); }
    public static boolean glIsRenderbuffer(int renderbuffer) { rejectExitCapture(); return RENDER_BACKEND.isRenderbuffer(renderbuffer); }

    public static void glBindFramebuffer(int target, int framebuffer) {
        rejectExitCapture();
        final GLContextState glCtx = ctx();
        if (target == GL30.GL_FRAMEBUFFER) {
            if (glCtx.drawFramebuffer == framebuffer && glCtx.readFramebuffer == framebuffer) return;
            if (glCtx.drawFramebuffer != framebuffer) glCtx.drawFramebufferGeneration++;
            glCtx.generations[GEN_FRAMEBUFFER]++;
            glCtx.drawFramebuffer = framebuffer;
            glCtx.readFramebuffer = framebuffer;
        } else if (target == GL30.GL_DRAW_FRAMEBUFFER) {
            if (glCtx.drawFramebuffer == framebuffer) return;
            glCtx.drawFramebufferGeneration++;
            glCtx.generations[GEN_FRAMEBUFFER]++;
            glCtx.drawFramebuffer = framebuffer;
        } else if (target == GL30.GL_READ_FRAMEBUFFER) {
            if (glCtx.readFramebuffer == framebuffer) return;
            glCtx.generations[GEN_FRAMEBUFFER]++;
            glCtx.readFramebuffer = framebuffer;
        }
        syncBoundFramebufferStates(glCtx, target != GL30.GL_READ_FRAMEBUFFER, target != GL30.GL_DRAW_FRAMEBUFFER);
        RENDER_BACKEND.bindFramebuffer(target, framebuffer);
    }

    static void bindFramebufferInternal(GLContextState glCtx, int target, int framebuffer) {
        if (isCachingEnabled()) {
            final boolean draw = target == GL30.GL_FRAMEBUFFER || target == GL30.GL_DRAW_FRAMEBUFFER;
            final boolean read = target == GL30.GL_FRAMEBUFFER || target == GL30.GL_READ_FRAMEBUFFER;
            if ((draw && glCtx.drawFramebuffer != framebuffer) || (read && glCtx.readFramebuffer != framebuffer)) {
                if (draw) glCtx.drawFramebuffer = framebuffer;
                if (read) glCtx.readFramebuffer = framebuffer;
                glCtx.generations[GEN_FRAMEBUFFER]++;
                syncBoundFramebufferStates(glCtx, draw, read);
            }
        }
        RENDER_BACKEND.bindFramebuffer(target, framebuffer);
    }

    public static void glDeleteFramebuffers(int framebuffer) {
        rejectExitCapture();
        final GLContextState glCtx = ctx();
        if (framebuffer != 0 && (glCtx.drawFramebuffer == framebuffer || glCtx.readFramebuffer == framebuffer)) glCtx.generations[GEN_FRAMEBUFFER]++;
        if (glCtx.drawFramebuffer == framebuffer) { glCtx.drawFramebuffer = 0; glCtx.drawFramebufferGeneration++; }
        if (glCtx.readFramebuffer == framebuffer) glCtx.readFramebuffer = 0;
        if (framebuffer != 0) glCtx.framebufferStates.remove(framebuffer);
        syncBoundFramebufferStates(glCtx, true, true);
        releaseAttachedTextures(glCtx, framebuffer);
        RENDER_BACKEND.deleteFramebuffers(framebuffer);
    }

    private static void releaseAttachedTextures(GLContextState glCtx, int framebuffer) {
        final int[] slots = glCtx.framebufferTextures.remove(framebuffer);
        if (slots == null) return;
        for (int slot = 0; slot < slots.length; slot++) GLSMTextureLifetime.setFramebufferSlot(slots, slot, 0);
    }

    public static void glDeleteFramebuffers(IntBuffer framebuffers) {
        for (int i = framebuffers.position(); i < framebuffers.limit(); i++) glDeleteFramebuffers(framebuffers.get(i));
    }

    public static void glDeleteFramebuffers(int[] framebuffers) {
        for (int framebuffer : framebuffers) glDeleteFramebuffers(framebuffer);
    }

    public static int glGenFramebuffers() {
        requireContext("glGenFramebuffers");
        return resetReissuedFramebuffer(RENDER_BACKEND.genFramebuffers());
    }

    /** The driver refused the bind of a name the cache holds before it is issued; without the unbind the next bind is skipped. */
    public static int resetReissuedFramebuffer(int framebuffer) {
        final GLContextState glCtx = ctx();
        if (glCtx.drawFramebuffer == framebuffer) glBindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER, 0);
        if (glCtx.readFramebuffer == framebuffer) glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER, 0);
        glCtx.framebufferStates.remove(framebuffer);
        releaseAttachedTextures(glCtx, framebuffer);
        return framebuffer;
    }

    public static int glCheckFramebufferStatus(int target) {
        rejectExitCapture();
        return RENDER_BACKEND.checkFramebufferStatus(target);
    }

    public static int glGetFramebufferAttachmentParameteri(int target, int attachment, int pname) {
        rejectExitCapture();
        return RENDER_BACKEND.getFramebufferAttachmentParameteri(target, attachment, pname);
    }

    public static void glFramebufferTexture2D(int target, int attachment, int textarget, int texture, int level) {
        rejectExitCapture();
        if (!GLSMTextureLifetime.beginAttach(target, attachment, texture)) return;
        RENDER_BACKEND.framebufferTexture2D(target, attachment, textarget, texture, level);
    }

    public static void glFramebufferTexture1D(int target, int attachment, int textarget, int texture, int level) {
        rejectExitCapture();
        if (!GLSMTextureLifetime.beginAttach(target, attachment, texture)) return;
        RENDER_BACKEND.framebufferTexture1D(target, attachment, textarget, texture, level);
    }

    public static void glFramebufferTexture3D(int target, int attachment, int textarget, int texture, int level, int zoffset) {
        rejectExitCapture();
        if (!GLSMTextureLifetime.beginAttach(target, attachment, texture)) return;
        RENDER_BACKEND.framebufferTexture3D(target, attachment, textarget, texture, level, zoffset);
    }

    public static void glFramebufferTextureLayer(int target, int attachment, int texture, int level, int layer) {
        rejectExitCapture();
        if (!GLSMTextureLifetime.beginAttach(target, attachment, texture)) return;
        RENDER_BACKEND.framebufferTextureLayer(target, attachment, texture, level, layer);
    }

    public static void glFramebufferTexture(int target, int attachment, int texture, int level) {
        rejectExitCapture();
        if (!GLSMTextureLifetime.beginAttach(target, attachment, texture)) return;
        RENDER_BACKEND.framebufferTexture(target, attachment, texture, level);
    }

    public static void glFramebufferTextureFace(int target, int attachment, int texture, int level, int face) {
        glFramebufferTexture2D(target, attachment, face, texture, level);
    }

    public static void glNamedFramebufferTexture(int framebuffer, int attachment, int texture, int level) {
        rejectExitCapture();
        if (!GLSMTextureLifetime.beginAttach(ctx(), framebuffer, attachment, texture)) return;
        RENDER_BACKEND.namedFramebufferTexture(framebuffer, attachment, texture, level);
    }

    private static int swapDrawFramebuffer(int framebuffer) {
        final GLContextState glCtx = ctx();
        final int previous = glCtx.drawFramebuffer;
        bindFramebufferInternal(glCtx, GL30.GL_DRAW_FRAMEBUFFER, framebuffer);
        return previous;
    }

    public static void glNamedFramebufferTextureLayer(int framebuffer, int attachment, int texture, int level, int layer) {
        final int previous = swapDrawFramebuffer(framebuffer);
        glFramebufferTextureLayer(GL30.GL_DRAW_FRAMEBUFFER, attachment, texture, level, layer);
        swapDrawFramebuffer(previous);
    }

    public static void glNamedFramebufferRenderbuffer(int framebuffer, int attachment, int renderbuffertarget, int renderbuffer) {
        final int previous = swapDrawFramebuffer(framebuffer);
        glFramebufferRenderbuffer(GL30.GL_DRAW_FRAMEBUFFER, attachment, renderbuffertarget, renderbuffer);
        swapDrawFramebuffer(previous);
    }

    public static void glNamedFramebufferTexture1DEXT(int framebuffer, int attachment, int textarget, int texture, int level) {
        final int previous = swapDrawFramebuffer(framebuffer);
        glFramebufferTexture1D(GL30.GL_DRAW_FRAMEBUFFER, attachment, textarget, texture, level);
        swapDrawFramebuffer(previous);
    }

    public static void glNamedFramebufferTexture2DEXT(int framebuffer, int attachment, int textarget, int texture, int level) {
        final int previous = swapDrawFramebuffer(framebuffer);
        glFramebufferTexture2D(GL30.GL_DRAW_FRAMEBUFFER, attachment, textarget, texture, level);
        swapDrawFramebuffer(previous);
    }

    public static void glNamedFramebufferTexture3DEXT(int framebuffer, int attachment, int textarget, int texture, int level, int zoffset) {
        final int previous = swapDrawFramebuffer(framebuffer);
        glFramebufferTexture3D(GL30.GL_DRAW_FRAMEBUFFER, attachment, textarget, texture, level, zoffset);
        swapDrawFramebuffer(previous);
    }

    public static void glNamedFramebufferTextureEXT(int framebuffer, int attachment, int texture, int level) {
        final int previous = swapDrawFramebuffer(framebuffer);
        glFramebufferTexture(GL30.GL_DRAW_FRAMEBUFFER, attachment, texture, level);
        swapDrawFramebuffer(previous);
    }

    public static void glNamedFramebufferTextureFaceEXT(int framebuffer, int attachment, int texture, int level, int face) {
        glNamedFramebufferTexture2DEXT(framebuffer, attachment, face, texture, level);
    }

    public static void attachTextureForReading(int attachment, int texture) {
        if (GLSMTextureLifetime.isDeferredDelete(texture)) return;
        final GLContextState glCtx = ctx();
        GLSMTextureLifetime.trackFramebufferAttachment(glCtx, glCtx.readFramebuffer, attachment, texture);
        if (glCtx.readFramebuffer != 0) glCtx.generations[GEN_FRAMEBUFFER]++;
        RENDER_BACKEND.framebufferTexture2D(GL30.GL_READ_FRAMEBUFFER, attachment, GL11.GL_TEXTURE_2D, texture, 0);
    }

    public static int glGenRenderbuffers() {
        requireContext("glGenRenderbuffers");
        return RENDER_BACKEND.genRenderbuffers();
    }
    public static void glDeleteRenderbuffers(int renderbuffer) {
        rejectExitCapture();
        final GLContextState glCtx = ctx();
        if (renderbuffer != 0 && glCtx.boundRenderbuffer == renderbuffer) glCtx.boundRenderbuffer = 0;
        RENDER_BACKEND.deleteRenderbuffers(renderbuffer);
    }

    public static void glBindRenderbuffer(int target, int renderbuffer) {
        rejectExitCapture();
        if (target != GL30.GL_RENDERBUFFER) {
            recordError(GL11.GL_INVALID_ENUM);
            return;
        }
        if (isCachingEnabled()) ctx().boundRenderbuffer = renderbuffer;
        RENDER_BACKEND.bindRenderbuffer(target, renderbuffer);
    }
    public static void glRenderbufferStorage(int target, int internalformat, int width, int height) { rejectExitCapture(); RENDER_BACKEND.renderbufferStorage(target, internalformat, width, height); }
    public static void glRenderbufferStorageMultisample(int target, int samples, int internalformat, int width, int height) { rejectExitCapture(); RENDER_BACKEND.renderbufferStorageMultisample(target, samples, internalformat, width, height); }
    public static void glFramebufferRenderbuffer(int target, int attachment, int renderbuffertarget, int renderbuffer) {
        rejectExitCapture();
        GLSMTextureLifetime.beginAttach(target, attachment, 0);
        RENDER_BACKEND.framebufferRenderbuffer(target, attachment, renderbuffertarget, renderbuffer);
    }

    public static boolean tryShowTexture(int texture) {
        rejectExitCapture();
        return !DisplayListManager.isRecording() && RENDER_BACKEND.tryShowTexture(texture);
    }

    public static void glBlitFramebuffer(int srcX0, int srcY0, int srcX1, int srcY1, int dstX0, int dstY0, int dstX1, int dstY1, int mask, int filter) {
        if (DepthEcho.replaying() && !DisplayListManager.isRecording()) return;
        rejectExitCapture();
        RENDER_BACKEND.blitFramebuffer(srcX0, srcY0, srcX1, srcY1, dstX0, dstY0, dstX1, dstY1, mask, filter);
    }

    public static boolean isFramebufferEnabled() {
        return true;
    }
    public static void glReadPixels(int x, int y, int width, int height, int format, int type, long pixels) {
        rejectExitCapture();
        RENDER_BACKEND.readPixels(x, y, width, height, format, GLSMTextures.remapPixelTypeForGLES(format, type), pixels);
        GLSMBuffers.wrote(GL21.GL_PIXEL_PACK_BUFFER);
    }

    public static ScreenCapture createScreenCapture(int width, int height) {
        rejectExitCapture();
        return RENDER_BACKEND.createScreenCapture(width, height);
    }

    public static int getDrawFramebufferGeneration() {
        return ctx().drawFramebufferGeneration;
    }

    public static DrawBuffersStack getDrawBuffer() {
        return ctx().drawBuffer;
    }

    public static int getDrawFramebuffer() {
        return ctx().drawFramebuffer;
    }

    public static int getReadFramebuffer() {
        return ctx().readFramebuffer;
    }
}
