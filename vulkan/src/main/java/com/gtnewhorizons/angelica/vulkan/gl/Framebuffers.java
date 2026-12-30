package com.gtnewhorizons.angelica.vulkan.gl;

import com.gtnewhorizons.angelica.glsm.GLContextState;
import com.gtnewhorizons.angelica.glsm.GLStateManager;
import com.gtnewhorizons.angelica.glsm.IssuedState;
import com.gtnewhorizons.angelica.glsm.texture.TextureTargets;
import com.gtnewhorizons.angelica.vulkan.Approximation;
import com.gtnewhorizons.angelica.vulkan.gl.FramebufferObject.Attached;
import com.gtnewhorizons.angelica.vulkan.gl.FramebufferObject.Resolved;
import com.gtnewhorizons.angelica.vulkan.pipeline.RenderTargets;
import com.gtnewhorizons.angelica.vulkan.pipeline.RenderTargets.Attachment;
import com.gtnewhorizons.angelica.vulkan.resource.FormatInfo;
import com.gtnewhorizons.angelica.vulkan.resource.ImageVersion;
import org.jetbrains.annotations.Nullable;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL12;
import org.lwjgl.opengl.GL13;
import org.lwjgl.opengl.GL21;
import org.lwjgl.opengl.GL30;
import org.lwjgl.opengl.GL31;
import org.lwjgl.opengl.GL40;

final class Framebuffers {

    private static final int NO_TARGET = -1;
    private static final int CUBE_FACES = 6;

    private final VulkanSession session;
    private final NameTable<FramebufferObject> names = new NameTable<>();
    private final NameTable<RenderbufferObject> renderbuffers = new NameTable<>();

    Framebuffers(VulkanSession session) {
        this.session = session;
    }

    private GLContextState context() {
        session.requireContext();
        return GLStateManager.ctx();
    }

    int gen() {
        final int name = names.gen();
        names.putIfAbsent(name, new FramebufferObject(name));
        return name;
    }

    private @Nullable FramebufferObject get(int name) {
        return names.get(name);
    }

    boolean isFramebuffer(int name) {
        return get(name) != null;
    }

    private static int boundTo(GLContextState c, int target) {
        return switch (target) {
            case GL30.GL_FRAMEBUFFER, GL30.GL_DRAW_FRAMEBUFFER -> c.drawFramebuffer;
            case GL30.GL_READ_FRAMEBUFFER -> c.readFramebuffer;
            default -> NO_TARGET;
        };
    }

    void bind(int target, int name) {
        final GLContextState c = context();
        if (boundTo(c, target) == NO_TARGET) GlErrors.record(GL11.GL_INVALID_ENUM);
        else if (name != 0 && get(name) == null) GlErrors.record(GL11.GL_INVALID_OPERATION);
    }

    void delete(int name) {
        context();
        final FramebufferObject f = names.delete(name);
        if (f != null) f.delete(session.recorder().textureUploads);
    }

    void texture(int dimensions, int target, int attachment, int textureTarget, int texture, int level, int layer) {
        final GLContextState c = context();
        final int framebuffer = boundTo(c, target);
        final FramebufferObject f = get(framebuffer);
        final TextureObject t = session.textures.get(texture);
        int error = lookupError(framebuffer, texture, t);
        if (error == GL11.GL_NO_ERROR && t != null) error = imageError(session.textures.checks, t, dimensions, textureTarget, level, layer);
        if (error == GL11.GL_NO_ERROR) error = attachmentError(f, attachment);
        attach(f, attachment, error, t == null ? null : new Attached(t, null, TextureObject.faceOf(textureTarget), level, layer, false));
    }

    void textureLayer(int target, int attachment, int texture, int level, int layer) {
        final GLContextState c = context();
        final int framebuffer = boundTo(c, target);
        final FramebufferObject f = get(framebuffer);
        final TextureObject t = session.textures.get(texture);
        int error = lookupError(framebuffer, texture, t);
        if (error == GL11.GL_NO_ERROR) error = attachmentError(f, attachment);
        if (error == GL11.GL_NO_ERROR && t != null) error = layerError(session.textures.checks, t, level, layer);
        Attached attached = null;
        if (t != null) {
            final boolean cube = t.target == GL13.GL_TEXTURE_CUBE_MAP;
            attached = new Attached(t, null, cube ? layer : 0, level, cube ? 0 : layer, false);
        }
        attach(f, attachment, error, attached);
    }

    private static int lookupError(int framebuffer, int texture, @Nullable TextureObject t) {
        if (framebuffer == NO_TARGET) return GL11.GL_INVALID_ENUM;
        return t == null && texture != 0 ? GL11.GL_INVALID_OPERATION : GL11.GL_NO_ERROR;
    }

    void wholeTexture(int target, int attachment, int texture, int level) {
        final GLContextState c = context();
        final int framebuffer = boundTo(c, target);
        if (framebuffer == NO_TARGET) GlErrors.record(GL11.GL_INVALID_ENUM);
        else wholeTexture(get(framebuffer), attachment, texture, level);
    }

    void namedWholeTexture(int framebuffer, int attachment, int texture, int level) {
        final FramebufferObject f = existing(framebuffer);
        if (f != null) wholeTexture(f, attachment, texture, level);
    }

    private void wholeTexture(@Nullable FramebufferObject f, int attachment, int texture, int level) {
        final TextureObject t = session.textures.get(texture);
        int error = t == null && texture != 0 ? GL11.GL_INVALID_VALUE : attachmentError(f, attachment);
        if (error == GL11.GL_NO_ERROR && t != null) error = t.target == GL31.GL_TEXTURE_BUFFER ? GL11.GL_INVALID_OPERATION : levelError(session.textures.checks, t, t.target, level);
        attach(f, attachment, error, t == null ? null : new Attached(t, null, 0, level, 0, TextureTargets.isLayered(t.target)));
    }

    void framebufferRenderbuffer(int target, int attachment, int renderbufferTarget, int renderbuffer) {
        final GLContextState c = context();
        final int framebuffer = boundTo(c, target);
        final FramebufferObject f = get(framebuffer);
        final RenderbufferObject rb = renderbuffers.get(renderbuffer);
        final int error;
        if (framebuffer == NO_TARGET || renderbufferTarget != GL30.GL_RENDERBUFFER) error = GL11.GL_INVALID_ENUM;
        else if (rb == null && renderbuffer != 0) error = GL11.GL_INVALID_OPERATION;
        else if (rb != null && attachment == GL30.GL_DEPTH_STENCIL_ATTACHMENT && rb.lacksDepthOrStencil()) error = GL11.GL_INVALID_OPERATION;
        else error = attachmentError(f, attachment);
        attach(f, attachment, error, rb == null ? null : Attached.of(rb));
    }

    private void attach(@Nullable FramebufferObject f, int attachment, int error, @Nullable Attached next) {
        if (!GlErrors.record(error)) f.attach(session.recorder().textureUploads, attachment, next);
    }

    private static int attachmentError(@Nullable FramebufferObject f, int attachment) {
        if (f == null) return GL11.GL_INVALID_OPERATION;
        final int point = FramebufferObject.point(attachment);
        return point < 0 ? -point : GL11.GL_NO_ERROR;
    }

    static int imageError(TextureChecks checks, TextureObject t, int dimensions, int textureTarget, int level, int layer) {
        final int expected = switch (textureTarget) {
            case GL11.GL_TEXTURE_1D, GL30.GL_TEXTURE_1D_ARRAY -> 1;
            case GL11.GL_TEXTURE_2D, GL30.GL_TEXTURE_2D_ARRAY, GL31.GL_TEXTURE_RECTANGLE -> 2;
            case GL12.GL_TEXTURE_3D -> 3;
            case GL13.GL_TEXTURE_CUBE_MAP, GL40.GL_TEXTURE_CUBE_MAP_ARRAY -> 0;
            default -> TextureChecks.isFace(textureTarget) ? 2 : -1;
        };
        if (expected < 0) return GL11.GL_INVALID_ENUM;
        if (expected != dimensions || t.target != TextureChecks.objectTarget(textureTarget)) return GL11.GL_INVALID_OPERATION;
        return layer < 0 || layer >= maxLayers(checks, t.target) ? GL11.GL_INVALID_VALUE : levelError(checks, t, textureTarget, level);
    }

    static int layerError(TextureChecks checks, TextureObject t, int level, int layer) {
        if (!TextureTargets.isLayered(t.target)) return GL11.GL_INVALID_OPERATION;
        return layer < 0 || layer >= maxLayers(checks, t.target) ? GL11.GL_INVALID_VALUE : levelError(checks, t, t.target, level);
    }

    private static int levelError(TextureChecks checks, TextureObject t, int target, int level) {
        final int levels = t.immutableLevels != 0 ? t.immutableLevels : checks.maxLevels(target);
        return level < 0 || level >= levels ? GL11.GL_INVALID_VALUE : GL11.GL_NO_ERROR;
    }

    private static int maxLayers(TextureChecks checks, int target) {
        return switch (target) {
            case GL12.GL_TEXTURE_3D -> checks.max3D();
            case GL13.GL_TEXTURE_CUBE_MAP -> CUBE_FACES;
            default -> checks.maxLayers();
        };
    }

    private @Nullable FramebufferObject existing(int framebuffer) {
        context();
        final FramebufferObject f = get(framebuffer);
        if (f == null) GlErrors.record(GL11.GL_INVALID_OPERATION);
        return f;
    }

    void namedBuffers(int framebuffer) {
        final FramebufferObject f = framebuffer == 0 ? null : existing(framebuffer);
        if (f != null) f.buffersChanged(GLStateManager.ctx());
    }

    void drawBuffersChanged() {
        final GLContextState c = GLStateManager.ctx();
        final FramebufferObject f = get(c.drawFramebuffer);
        if (f != null) f.buffersChanged(c);
    }

    void readBufferChanged() {
        final GLContextState c = GLStateManager.ctx();
        final FramebufferObject f = get(c.readFramebuffer);
        if (f != null) f.buffersChanged(c);
    }

    @Nullable RenderTargets draw(GLContextState c, int framebuffer) {
        session.requireContext();
        return framebuffer == 0 ? defaultTargets(c) : targets(c, get(framebuffer));
    }

    boolean show(int texture) {
        final GLContextState c = context();
        final TextureObject t = session.textures.get(texture);
        final ImageVersion image = t == null || t.target != GL11.GL_TEXTURE_2D ? null : t.chainImage();
        if (image == null || image.levels() != 1 || c.drawFramebuffer != 0 || !isPlainCopy(c, image)) return false;
        session.operation();
        return session.contexts.show(image);
    }

    private static boolean isPlainCopy(GLContextState c, ImageVersion image) {
        return c.activeProgram == 0 && !IssuedState.scissorEnabled(c, 0) && !DynamicInputs.stencilCounts(c) && !(c.colorLogicOpState.isEnabled() && c.logicOpMode.getValue() != GL11.GL_COPY)
            && IssuedState.viewport(c, 0, 0) == 0f && IssuedState.viewport(c, 0, 1) == 0f && IssuedState.viewport(c, 0, 2) == image.width() && IssuedState.viewport(c, 0, 3) == image.height();
    }

    @Nullable RenderTargets drawDepthStencil(GLContextState c) {
        return c.drawFramebuffer == 0 ? session.contexts.defaultDepthStencil(c) : draw(c, c.drawFramebuffer);
    }

    @Nullable RenderTargets read(GLContextState c, int framebuffer) {
        return framebuffer == 0 ? session.contexts.defaultSource(c) : targets(c, get(framebuffer));
    }

    @Nullable Attachment readColor(GLContextState c, int framebuffer) {
        if (framebuffer == 0) return c.defaultFramebufferState.readBuffer == GL11.GL_NONE ? null : session.contexts.defaultSource(c).color(0);
        final FramebufferObject f = get(framebuffer);
        return f == null ? null : resolved(c, f).readColor;
    }

    static ImageVersion image(Attachment a) {
        return (ImageVersion) a.version();
    }

    private @Nullable RenderTargets targets(GLContextState c, @Nullable FramebufferObject f) {
        final RenderTargets targets = f == null ? null : resolved(c, f).targets;
        if (targets == null) GlErrors.record(GL30.GL_INVALID_FRAMEBUFFER_OPERATION);
        return targets;
    }

    private Resolved resolved(GLContextState c, FramebufferObject f) {
        final Resolved r = f.resolved(c);
        return r != null ? r : f.resolve(c, session.operation().textureUploads);
    }

    private RenderTargets defaultTargets(GLContextState c) {
        final int[] buffers = c.defaultFramebufferState.drawBuffers;
        if (buffers[0] != GL11.GL_NONE) return session.contexts.defaultTarget(c);
        int slot = buffers.length - 1;
        while (slot >= 0 && buffers[slot] == GL11.GL_NONE) {
            slot--;
        }
        return session.contexts.movedTarget(c, slot);
    }

    int status(int target) {
        final GLContextState c = context();
        final int framebuffer = boundTo(c, target);
        if (framebuffer == NO_TARGET) {
            GlErrors.record(GL11.GL_INVALID_ENUM);
            return 0;
        }
        final FramebufferObject f = get(framebuffer);
        if (f != null) return resolved(c, f).status.gl();
        return framebuffer == 0 ? GL30.GL_FRAMEBUFFER_COMPLETE : GL30.GL_FRAMEBUFFER_UNDEFINED;
    }

    int attachmentParameter(int target, int attachment, int pname) {
        final GLContextState c = GLStateManager.ctx();
        final int framebuffer = boundTo(c, target);
        final int value = framebuffer == NO_TARGET ? -GL11.GL_INVALID_ENUM : attachmentParameter(c, framebuffer, attachment, pname);
        if (value >= 0) return value;
        GlErrors.record(-value);
        return 0;
    }

    private int attachmentParameter(GLContextState c, int framebuffer, int attachment, int pname) {
        if (framebuffer != 0) {
            final FramebufferObject f = get(framebuffer);
            return f == null ? -GL11.GL_INVALID_OPERATION : f.parameter(attachment, pname);
        }
        final Fbo0Target target = session.contexts.fbo0(c);
        return defaultAttachmentParameter(target.color().format(), target.depthStencil().format(), attachment, pname);
    }

    static int defaultAttachmentParameter(FormatInfo color, FormatInfo depthStencil, int attachment, int pname) {
        final FormatInfo format;
        switch (attachment) {
            case GL11.GL_FRONT, GL11.GL_FRONT_LEFT, GL11.GL_BACK, GL11.GL_BACK_LEFT -> format = color;
            case GL11.GL_DEPTH, GL11.GL_STENCIL -> format = depthStencil;
            default -> {
                return -GL11.GL_INVALID_ENUM;
            }
        }
        return pname == GL30.GL_FRAMEBUFFER_ATTACHMENT_OBJECT_TYPE ? GL30.GL_FRAMEBUFFER_DEFAULT : formatParameter(format, pname);
    }

    static int formatParameter(FormatInfo format, int pname) {
        return switch (pname) {
            case GL30.GL_FRAMEBUFFER_ATTACHMENT_RED_SIZE -> format.sizes().red();
            case GL30.GL_FRAMEBUFFER_ATTACHMENT_GREEN_SIZE -> format.sizes().green();
            case GL30.GL_FRAMEBUFFER_ATTACHMENT_BLUE_SIZE -> format.sizes().blue();
            case GL30.GL_FRAMEBUFFER_ATTACHMENT_ALPHA_SIZE -> format.sizes().alpha();
            case GL30.GL_FRAMEBUFFER_ATTACHMENT_DEPTH_SIZE -> format.sizes().depth();
            case GL30.GL_FRAMEBUFFER_ATTACHMENT_STENCIL_SIZE -> format.sizes().stencil();
            case GL30.GL_FRAMEBUFFER_ATTACHMENT_COMPONENT_TYPE -> format.glComponentType();
            case GL30.GL_FRAMEBUFFER_ATTACHMENT_COLOR_ENCODING -> format.isSrgb() ? GL21.GL_SRGB : GL11.GL_LINEAR;
            default -> -GL11.GL_INVALID_ENUM;
        };
    }

    int genRenderbuffer() {
        return renderbuffers.gen();
    }

    @Nullable RenderbufferObject renderbuffer(int name) {
        return renderbuffers.get(name);
    }

    void bindRenderbuffer(int name) {
        if (name != 0 && renderbuffers.get(name) == null && renderbuffers.putIfAbsent(name, new RenderbufferObject(name)) == null) GlErrors.record(GL11.GL_INVALID_OPERATION);
    }

    void deleteRenderbuffer(int name) {
        final TextureUploads uploads = session.recorder().textureUploads;
        final RenderbufferObject rb = renderbuffers.delete(name);
        if (rb != null) delete(uploads, rb);
        session.releaseWithoutContext();
    }

    private void delete(TextureUploads uploads, RenderbufferObject rb) {
        if (session.contexts.isCurrent()) {
            final GLContextState c = GLStateManager.ctx();
            final FramebufferObject draw = get(c.drawFramebuffer);
            final FramebufferObject read = get(c.readFramebuffer);
            if (draw != null) draw.detach(uploads, rb);
            if (read != null) read.detach(uploads, rb);
        }
        rb.delete(uploads);
    }

    void renderbufferStorage(int target, int samples, int internalFormat, int width, int height) {
        final TextureUploads uploads = session.contextOperation().textureUploads;
        final RenderbufferObject rb = renderbuffers.get(context().boundRenderbuffer);
        int error;
        if (target != GL30.GL_RENDERBUFFER) error = GL11.GL_INVALID_ENUM;
        else if (rb == null) error = GL11.GL_INVALID_OPERATION;
        else error = RenderbufferObject.check(internalFormat, width, height, samples, (int) session.limits.get(GL30.GL_MAX_RENDERBUFFER_SIZE, 0));
        if (error == GL11.GL_NO_ERROR) {
            if (samples > 1) Approximation.MULTISAMPLING.report();
            error = rb.define(uploads, session.formats, internalFormat, width, height);
            if (error == GL11.GL_OUT_OF_MEMORY) {
                session.recorders.finish();
                error = rb.define(uploads, session.formats, internalFormat, width, height);
            }
        }
        GlErrors.record(error);
    }

    void destroy() {
        renderbuffers.forEach(RenderbufferObject::destroy);
        renderbuffers.clear();
        names.forEach(FramebufferObject::destroyRenderbuffers);
        names.clear();
    }
}
