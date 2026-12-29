package com.gtnewhorizons.angelica.glsm;

import com.gtnewhorizons.angelica.glsm.ffp.VAOManager;
import com.gtnewhorizons.angelica.glsm.states.BlendState;
import com.gtnewhorizons.angelica.glsm.states.ImageUnitBinding;
import com.gtnewhorizons.angelica.glsm.texture.DepthBufferFormat;
import com.gtnewhorizons.angelica.glsm.texture.InternalTextureFormat;
import com.gtnewhorizons.angelica.glsm.texture.PixelFormat;
import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import org.jetbrains.annotations.Nullable;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL14;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL30;
import org.lwjgl.opengl.GL40;

import java.nio.ByteBuffer;
import java.util.List;
import java.util.function.Function;

public record DrawState(String program, int mode, boolean window, List<Target> targets, int depthFormat, List<Attribute> attributes) {

    public static final int ALL_CHANNELS = 0xF;
    static final int UNKNOWN_FORMAT = -1;

    private static final int VERTICES = 3;
    private static final int MAX_BUFFER_BYTES = 1 << 20;
    private static final InternalTextureFormat[] COLOR_FORMATS = InternalTextureFormat.values();

    public record Blend(int srcRgb, int dstRgb, int srcAlpha, int dstAlpha, int equationRgb, int equationAlpha) {

        public static @Nullable Blend of(@Nullable BlendState state) {
            return state == null ? null : new Blend(state.getSrcRgb(), state.getDstRgb(), state.getSrcAlpha(), state.getDstAlpha(), GL14.GL_FUNC_ADD, GL14.GL_FUNC_ADD);
        }
    }

    public record Target(int buffer, int format, int mask, @Nullable Blend blend) {}

    public record Attribute(int index, int size, int type, boolean normalized, boolean integer, int divisor, int stride, int buffer, int offset) {

        private long bufferBytes() {
            return offset + (VERTICES - 1L) * stride + GLTypes.vertexElementBytes(size, type);
        }
    }

    static DrawState of(GLContextState glCtx, int mode, String program) {
        final boolean window = glCtx.drawFramebuffer == 0;
        final int[] textures = window ? null : glCtx.framebufferTextures.get(glCtx.drawFramebuffer);
        final int[] drawBuffers = glCtx.drawBuffer.current().drawBuffers;
        final List<Target> targets = new ObjectArrayList<>();
        for (int i = 0; i < drawBuffers.length; i++) {
            if (drawBuffers[i] == GL11.GL_NONE) continue;
            targets.add(new Target(i, window ? 0 : FirstDraws.targetFormat(textures, drawBuffers[i]), GLSMBlend.bufferColorMask(glCtx, i), blend(glCtx, i)));
        }
        final List<Attribute> attributes = new ObjectArrayList<>();
        final int[] layout = new int[VAOManager.MAX_ATTRIBS * VAOManager.LAYOUT_FIELDS];
        final int end = glCtx.vaos.describeLayout(layout);
        for (int i = 0; i < end; i += VAOManager.LAYOUT_FIELDS) {
            final int flags = layout[i + VAOManager.LAYOUT_FLAGS];
            attributes.add(new Attribute(layout[i + VAOManager.LAYOUT_LOCATION], layout[i + VAOManager.LAYOUT_SIZE], layout[i + VAOManager.LAYOUT_TYPE],
                (flags & VAOManager.LAYOUT_NORMALIZED) != 0, (flags & VAOManager.LAYOUT_INTEGER) != 0, layout[i + VAOManager.LAYOUT_DIVISOR],
                layout[i + VAOManager.LAYOUT_STRIDE], layout[i + VAOManager.LAYOUT_BUFFER], layout[i + VAOManager.LAYOUT_OFFSET]));
        }
        return new DrawState(program, mode, window, targets, FirstDraws.depthFormat(textures), attributes);
    }

    private static @Nullable Blend blend(GLContextState glCtx, int buffer) {
        if (!GLSMEnable.isIndexedEnabled(glCtx, GL11.GL_BLEND, buffer)) return null;
        return new Blend(GLSMBlend.bufferBlendFunc(glCtx, buffer, GLSMBlend.SRC_RGB), GLSMBlend.bufferBlendFunc(glCtx, buffer, GLSMBlend.DST_RGB),
            GLSMBlend.bufferBlendFunc(glCtx, buffer, GLSMBlend.SRC_ALPHA), GLSMBlend.bufferBlendFunc(glCtx, buffer, GLSMBlend.DST_ALPHA),
            GLSMBlend.bufferBlendEquation(glCtx, buffer, false), GLSMBlend.bufferBlendEquation(glCtx, buffer, true));
    }

    public String text() {
        final StringBuilder text = new StringBuilder(GLDebug.getPrimitiveModeName(mode));
        if (!targets.isEmpty()) {
            text.append("; blend ");
            appendPerTarget(text, " / ", DrawState::blendText);
            text.append("; mask ");
            appendPerTarget(text, "/", DrawState::maskText);
        }
        text.append("; targets");
        if (window) {
            text.append(" window");
        } else {
            if (targets.isEmpty()) text.append(" no color");
            for (Target target : targets) text.append(' ').append(target.format == UNKNOWN_FORMAT ? "unknown" : GLDebug.getInternalFormatName(target.format));
        }
        if (depthFormat != 0) {
            final DepthBufferFormat depth = DepthBufferFormat.fromGlEnum(depthFormat);
            text.append(" and ").append(depth != null ? depth.name() : GLDebug.getInternalFormatName(depthFormat));
        }
        text.append("; vertex");
        for (Attribute a : attributes) {
            text.append(' ').append(a.index).append(':').append(a.size).append('x').append(GLTypes.name(a.type)).append('@').append(a.offset).append('/').append(a.stride);
            if (a.normalized) text.append(" normalized");
            if (a.integer) text.append(" integer");
            if (a.divisor != 0) text.append(" instanced");
            if (a.buffer != 0) text.append(" buffer ").append(a.buffer);
        }
        return text.toString();
    }

    private void appendPerTarget(StringBuilder text, String separator, Function<Target, String> describe) {
        final List<String> texts = new ObjectArrayList<>();
        for (Target target : targets) texts.add(describe.apply(target));
        text.append(texts.stream().distinct().count() == 1 ? texts.get(0) : String.join(separator, texts));
    }

    private static String blendText(Target target) {
        final Blend blend = target.blend;
        if (blend == null) return "off";
        final String factors = GLDebug.getBlendFactorName(blend.srcRgb) + ' ' + GLDebug.getBlendFactorName(blend.dstRgb) + ' '
            + GLDebug.getBlendFactorName(blend.srcAlpha) + ' ' + GLDebug.getBlendFactorName(blend.dstAlpha);
        if (blend.equationRgb == GL14.GL_FUNC_ADD && blend.equationAlpha == GL14.GL_FUNC_ADD) return factors;
        return factors + String.format(" equation 0x%X 0x%X", blend.equationRgb, blend.equationAlpha);
    }

    private static String maskText(Target target) {
        if (target.mask == 0) return "none";
        return (has(target, GLSMBlend.MASK_RED) ? "r" : "") + (has(target, GLSMBlend.MASK_GREEN) ? "g" : "")
            + (has(target, GLSMBlend.MASK_BLUE) ? "b" : "") + (has(target, GLSMBlend.MASK_ALPHA) ? "a" : "");
    }

    private static boolean has(Target target, int bit) {
        return (target.mask & bit) != 0;
    }

    public String encode() {
        final StringBuilder text = new StringBuilder();
        put(text, mode, window ? 1 : 0, depthFormat, targets.size());
        for (Target target : targets) {
            final Blend blend = target.blend;
            put(text, target.buffer, target.format, target.mask, blend != null ? 1 : 0);
            if (blend != null) put(text, blend.srcRgb, blend.dstRgb, blend.srcAlpha, blend.dstAlpha, blend.equationRgb, blend.equationAlpha);
        }
        put(text, attributes.size());
        for (Attribute a : attributes) put(text, a.index, a.size, a.type, a.normalized ? 1 : 0, a.integer ? 1 : 0, a.divisor, a.stride, a.buffer, a.offset);
        text.setCharAt(text.length() - 1, ' ');
        return text.append(program).toString();
    }

    private static void put(StringBuilder text, int... values) {
        for (int value : values) text.append(value).append(',');
    }

    private static final class Fields {
        private final String[] values;
        private int next;

        Fields(String text) {
            values = text.split(",", -1);
        }

        int next() {
            return Integer.parseInt(values[next++]);
        }

        boolean flag() {
            final int value = next();
            if (value != 0 && value != 1) throw new IllegalArgumentException("not a flag: " + value);
            return value == 1;
        }

        boolean isAtEnd() {
            return next == values.length;
        }
    }

    public static @Nullable DrawState decode(String text) {
        final int space = text.indexOf(' ');
        if (space < 0 || space == text.length() - 1) return null;
        try {
            final Fields in = new Fields(text.substring(0, space));
            final int mode = in.next();
            final boolean window = in.flag();
            final int depthFormat = in.next();
            final List<Target> targets = new ObjectArrayList<>();
            for (int left = in.next(); left > 0; left--) {
                targets.add(new Target(in.next(), in.next(), in.next(), in.flag() ? new Blend(in.next(), in.next(), in.next(), in.next(), in.next(), in.next()) : null));
            }
            final List<Attribute> attributes = new ObjectArrayList<>();
            for (int left = in.next(); left > 0; left--) {
                attributes.add(new Attribute(in.next(), in.next(), in.next(), in.flag(), in.flag(), in.next(), in.next(), in.next(), in.next()));
            }
            final DrawState state = new DrawState(text.substring(space + 1), mode, window, targets, depthFormat, attributes);
            return in.isAtEnd() && state.isDrawable() ? state : null;
        } catch (IllegalArgumentException | IndexOutOfBoundsException malformed) {
            return null;
        }
    }

    boolean isDrawable() {
        if (mode < GL11.GL_POINTS || mode > GL40.GL_PATCHES) return false;
        if (window ? targets.size() > 1 || depthFormat != 0 : depthFormat != 0 && DepthBufferFormat.fromGlEnum(depthFormat) == null) return false;
        int previous = -1;
        for (Target target : targets) {
            if (target.buffer <= previous || target.buffer >= GLStateManager.MAX_DRAW_BUFFERS || (target.mask & ~ALL_CHANNELS) != 0) return false;
            previous = target.buffer;
            if (window ? target.format != 0 : pixelFormat(target.format) == null) return false;
            final Blend blend = target.blend;
            if (blend != null && !(GLSMBlend.areBlendFactors(blend.srcRgb, blend.dstRgb, blend.srcAlpha, blend.dstAlpha)
                && GLSMBlend.isBlendEquation(blend.equationRgb) && GLSMBlend.isBlendEquation(blend.equationAlpha))) return false;
        }
        for (Attribute a : attributes) {
            if (a.index < 0 || a.index >= VAOManager.MAX_ATTRIBS || a.divisor < 0) return false;
            if (VAOManager.genericFormatError(a.size, a.type, a.normalized, a.integer) != GL11.GL_NO_ERROR) return false;
            // A pointer cannot express a real stride of 0: there it means tightly packed.
            if (a.stride <= 0 || a.offset < 0 || a.buffer < 0 || a.buffer >= VAOManager.MAX_ATTRIBS || a.bufferBytes() > MAX_BUFFER_BYTES) return false;
        }
        return true;
    }

    private static @Nullable PixelFormat pixelFormat(int internalFormat) {
        if (internalFormat == GL11.GL_RGBA) return PixelFormat.RGBA;
        if (internalFormat == GL11.GL_RGB) return PixelFormat.RGB;
        for (InternalTextureFormat format : COLOR_FORMATS) {
            if (format.getGlFormat() == internalFormat) return format.getPixelFormat();
        }
        return null;
    }

    public DrawState withLongerVertices(int bytes) {
        final List<Attribute> longer = new ObjectArrayList<>();
        for (Attribute a : attributes) longer.add(new Attribute(a.index, a.size, a.type, a.normalized, a.integer, a.divisor, a.stride + bytes, a.buffer, a.offset));
        return new DrawState(program, mode, window, targets, depthFormat, longer);
    }

    public DrawState withBlendFlipped() {
        final Blend alpha = new Blend(GL11.GL_SRC_ALPHA, GL11.GL_ONE_MINUS_SRC_ALPHA, GL11.GL_ONE, GL11.GL_ONE_MINUS_SRC_ALPHA, GL14.GL_FUNC_ADD, GL14.GL_FUNC_ADD);
        final List<Target> flipped = new ObjectArrayList<>();
        for (Target target : targets) flipped.add(new Target(target.buffer, target.format, target.mask, target.blend == null ? alpha : null));
        return new DrawState(program, mode, window, flipped, depthFormat, attributes);
    }

    // A store to an image unit without a texture has no effect: with its images bound, the program would write into the shader pack's data.
    private static ImageUnitBinding[] unbindImages(GLContextState glCtx) {
        final ImageUnitBinding[] images = new ImageUnitBinding[glCtx.maxBoundImageUnit + 1];
        for (int unit = 0; unit < images.length; unit++) {
            final ImageUnitBinding image = glCtx.imageUnits.get(unit);
            if (image == null || image.getTexture() == 0) continue;
            images[unit] = image.copy();
            GLSMTextures.glBindImageTexture(unit, 0, 0, false, 0, GL15.GL_READ_ONLY, GL30.GL_R8);
        }
        return images;
    }

    private static void rebindImages(ImageUnitBinding[] images) {
        for (int unit = 0; unit < images.length; unit++) {
            final ImageUnitBinding image = images[unit];
            if (image != null) GLSMTextures.glBindImageTexture(unit, image.getTexture(), image.getLevel(), image.isLayered(), image.getLayer(), image.getAccess(), image.getFormat());
        }
    }

    public void draw(int program) {
        final GLContextState glCtx = GLStateManager.ctx();
        final int previousProgram = glCtx.activeProgram;
        final int previousVertexArray = glCtx.boundVAO;
        final int previousBuffer = glCtx.boundVBO;
        final int previousFramebuffer = glCtx.drawFramebuffer;
        final int previousTexture = GLSMTextures.getBoundTextureForServerState();
        final int[] textures = new int[targets.size() + 1];
        final int[] buffers = new int[bufferCount()];
        int framebuffer = 0;
        int vertexArray = 0;
        final ImageUnitBinding[] images = unbindImages(glCtx);
        final int depth = GLSMAttribStack.pushState(StateSet.forMask(GL11.GL_COLOR_BUFFER_BIT));
        try {
            if (!window) {
                framebuffer = GLSMFramebuffer.glGenFramebuffers();
                GLSMFramebuffer.glBindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER, framebuffer);
                attachTargets(framebuffer, textures);
                GLSMTextures.glBindTexture(GL11.GL_TEXTURE_2D, previousTexture);
            } else {
                GLSMFramebuffer.glBindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER, 0);
            }
            vertexArray = GLSMVertexInput.glGenVertexArrays();
            GLSMVertexInput.glBindVertexArray(vertexArray);
            createBuffers(buffers);
            final boolean instanced = pointAttributes(buffers);
            applyBlend();
            applyMasks();
            GLSMPrograms.glUseProgram(program);
            if (instanced) {
                GLSMDraws.glDrawArraysInstanced(mode, 0, VERTICES, 1);
            } else {
                GLSMDraws.glDrawArrays(mode, 0, VERTICES);
            }
        } finally {
            GLSMPrograms.glUseProgram(previousProgram);
            GLSMVertexInput.glBindVertexArray(previousVertexArray);
            GLSMBuffers.glBindBuffer(GL15.GL_ARRAY_BUFFER, previousBuffer);
            GLSMTextures.glBindTexture(GL11.GL_TEXTURE_2D, previousTexture);
            // Before the pop: it applies the saved draw buffers to the framebuffer bound at that time.
            GLSMFramebuffer.glBindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER, previousFramebuffer);
            GLSMAttribStack.popStateTo(depth);
            rebindImages(images);
            if (vertexArray != 0) GLSMVertexInput.glDeleteVertexArrays(vertexArray);
            GLSMBuffers.glDeleteBuffers(buffers);
            if (framebuffer != 0) GLSMFramebuffer.glDeleteFramebuffers(framebuffer);
            for (int texture : textures) {
                if (texture != 0) GLSMTextures.glDeleteTextures(texture);
            }
        }
    }

    private void attachTargets(int framebuffer, int[] textures) {
        final int[] drawBuffers = new int[targets.isEmpty() ? 1 : targets.get(targets.size() - 1).buffer + 1];
        for (int i = 0; i < targets.size(); i++) {
            final Target target = targets.get(i);
            drawBuffers[target.buffer] = GL30.GL_COLOR_ATTACHMENT0 + target.buffer;
            textures[i] = GLSMTextures.glGenTextures();
            attach(textures[i], drawBuffers[target.buffer], target.format, pixelFormat(target.format).getGlFormat(), GL11.GL_UNSIGNED_BYTE);
        }
        final DepthBufferFormat depth = DepthBufferFormat.fromGlEnum(depthFormat);
        if (depth != null) {
            textures[targets.size()] = GLSMTextures.glGenTextures();
            attach(textures[targets.size()], depth.isCombinedStencil() ? GL30.GL_DEPTH_STENCIL_ATTACHMENT : GL30.GL_DEPTH_ATTACHMENT, depthFormat, depth.getGlType(), depth.getGlFormat());
        }
        GLSMFramebuffer.glDrawBuffers(drawBuffers);
        // Desktop GL calls a framebuffer incomplete when its read buffer names an attachment without an image.
        GLSMFramebuffer.editFramebufferReadBuffer(framebuffer, GL11.GL_NONE);
    }

    private static void attach(int texture, int attachment, int internalFormat, int format, int type) {
        GLSMTextures.glBindTexture(GL11.GL_TEXTURE_2D, texture);
        GLSMTextures.glTexImage2D(GL11.GL_TEXTURE_2D, 0, internalFormat, 1, 1, 0, format, type, (ByteBuffer) null);
        GLSMFramebuffer.glFramebufferTexture2D(GL30.GL_DRAW_FRAMEBUFFER, attachment, GL11.GL_TEXTURE_2D, texture, 0);
    }

    private int bufferCount() {
        int count = 0;
        for (Attribute a : attributes) count = Math.max(count, a.buffer + 1);
        return count;
    }

    // One buffer object per number: the driver's key names the binding of each array, and arrays with one buffer and stride can share a binding.
    private void createBuffers(int[] buffers) {
        long bytes = 0;
        for (Attribute a : attributes) bytes = Math.max(bytes, a.bufferBytes());
        final ByteBuffer zeros = BufferUtils.createByteBuffer((int) bytes);
        for (int i = 0; i < buffers.length; i++) {
            buffers[i] = GLSMBuffers.glGenBuffers();
            GLSMBuffers.glBindBuffer(GL15.GL_ARRAY_BUFFER, buffers[i]);
            GLSMBuffers.glBufferData(GL15.GL_ARRAY_BUFFER, zeros, GL15.GL_STATIC_DRAW);
        }
    }

    private boolean pointAttributes(int[] buffers) {
        boolean instanced = false;
        for (Attribute a : attributes) {
            GLSMBuffers.glBindBuffer(GL15.GL_ARRAY_BUFFER, buffers[a.buffer]);
            if (a.integer) {
                GLSMVertexInput.glVertexAttribIPointer(a.index, a.size, a.type, a.stride, (long) a.offset);
            } else {
                GLSMVertexInput.glVertexAttribPointer(a.index, a.size, a.type, a.normalized, a.stride, (long) a.offset);
            }
            if (a.divisor != 0) {
                GLSMVertexInput.glVertexAttribDivisor(a.index, a.divisor);
                instanced = true;
            }
            GLSMVertexInput.glEnableVertexAttribArray(a.index);
        }
        return instanced;
    }

    // Per-buffer factors need GL 4.0, so they are only for states that had them when recorded.
    private void applyBlend() {
        Blend shared = null;
        boolean same = true;
        int blended = 0;
        for (Target target : targets) {
            if (target.blend == null) continue;
            blended++;
            if (shared == null) shared = target.blend;
            same &= shared.equals(target.blend);
        }
        if (blended == 0) {
            GLSMEnable.glDisable(GL11.GL_BLEND);
            return;
        }
        if (blended == targets.size()) {
            GLSMEnable.glEnable(GL11.GL_BLEND);
        } else {
            for (Target target : targets) {
                if (target.blend == null) {
                    GLSMEnable.glDisablei(GL11.GL_BLEND, target.buffer);
                } else {
                    GLSMEnable.glEnablei(GL11.GL_BLEND, target.buffer);
                }
            }
        }
        if (same) {
            GLSMBlend.glBlendFuncSeparate(shared.srcRgb, shared.dstRgb, shared.srcAlpha, shared.dstAlpha);
            GLSMBlend.glBlendEquationSeparate(shared.equationRgb, shared.equationAlpha);
            return;
        }
        for (Target target : targets) {
            final Blend blend = target.blend;
            if (blend == null) continue;
            GLSMBlend.glBlendFuncSeparatei(target.buffer, blend.srcRgb, blend.dstRgb, blend.srcAlpha, blend.dstAlpha);
            GLSMBlend.glBlendEquationSeparatei(target.buffer, blend.equationRgb, blend.equationAlpha);
        }
    }

    private void applyMasks() {
        if (targets.isEmpty()) return;
        final Target first = targets.get(0);
        boolean same = true;
        for (Target target : targets) same &= first.mask == target.mask;
        if (same) {
            GLSMBlend.glColorMask(has(first, GLSMBlend.MASK_RED), has(first, GLSMBlend.MASK_GREEN), has(first, GLSMBlend.MASK_BLUE), has(first, GLSMBlend.MASK_ALPHA));
            return;
        }
        for (Target target : targets) {
            GLSMBlend.glColorMaski(target.buffer, has(target, GLSMBlend.MASK_RED), has(target, GLSMBlend.MASK_GREEN), has(target, GLSMBlend.MASK_BLUE), has(target, GLSMBlend.MASK_ALPHA));
        }
    }
}
