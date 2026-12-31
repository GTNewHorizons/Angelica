package com.gtnewhorizons.angelica.vulkan.gl;

import com.gtnewhorizons.angelica.glsm.GLContextState;
import com.gtnewhorizons.angelica.glsm.GLStateManager;
import com.gtnewhorizons.angelica.glsm.IssuedState;
import com.gtnewhorizons.angelica.glsm.texture.TextureTargets;
import com.gtnewhorizons.angelica.vulkan.gl.TextureObject.Level;
import com.gtnewhorizons.angelica.vulkan.resource.BufferObject;
import com.gtnewhorizons.angelica.vulkan.resource.FormatInfo;
import org.jetbrains.annotations.Nullable;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL21;
import org.lwjgl.vulkan.VK10;

final class Textures {

    static final long FROM_BUFFER = -1L;

    private final VulkanSession session;
    final TextureChecks checks;
    private final NameTable<TextureObject> names = new NameTable<>();
    private final TextureObject[] defaults = new TextureObject[TextureTargets.TARGET_COUNT];

    Textures(VulkanSession session) {
        this.session = session;
        checks = TextureChecks.of(session.limits);
        for (int i = 0; i < defaults.length; i++) {
            defaults[i] = new TextureObject(0, TextureTargets.target(i));
        }
    }

    int gen() {
        return names.gen();
    }

    int create(int target) {
        if (TextureTargets.index(target) < 0) {
            GlErrors.record(GL11.GL_INVALID_ENUM);
            return 0;
        }
        final int name = names.gen();
        names.putIfAbsent(name, new TextureObject(name, target));
        return name;
    }

    @Nullable TextureObject get(int name) {
        return names.get(name);
    }

    TextureObject bound(GLContextState c, int target) {
        return bound(c, c.activeTextureUnit.getValue(), target);
    }

    TextureObject bound(GLContextState c, int unit, int target) {
        final int index = TextureTargets.index(target);
        final TextureObject t = names.get(c.textures.getTextureUnitBindings(unit).getBindingAt(index));
        return t != null && t.target == target ? t : defaults[index];
    }

    void bind(int target, int name) {
        if (name == 0) return;
        session.requireContext();
        if (TextureTargets.index(target) < 0) GlErrors.record(GL11.GL_INVALID_ENUM);
        else named(name, target);
    }

    void bindUnit(int name) {
        if (name != 0 && names.get(name) == null) GlErrors.record(GL11.GL_INVALID_OPERATION);
    }

    void bindImage(int name, int format) {
        if (name == 0) return;
        session.requireContext();
        final TextureUploads uploads = session.operation().textureUploads;
        final TextureObject t = names.get(name);
        if (t == null) GlErrors.record(GL11.GL_INVALID_VALUE);
        else if (t.lastImageUnitFormat() != format || !t.provides(VK10.VK_FORMAT_FEATURE_STORAGE_IMAGE_BIT)) uploads.require(t, t.lastImageUnitFormat(format, uploads.storedAs(format)));
    }

    private @Nullable TextureObject named(int name, int target) {
        TextureObject t = names.get(name);
        if (t == null) t = names.putIfAbsent(name, new TextureObject(name, target));
        if (t != null && t.target == target) return t;
        GlErrors.record(GL11.GL_INVALID_OPERATION);
        return null;
    }

    void delete(int name) {
        final TextureUploads uploads = session.operation().textureUploads;
        final TextureObject t = names.get(name);
        final BufferObject buffer = t == null ? null : t.delete(uploads);
        names.delete(name);
        if (buffer != null) session.buffers.detach(buffer);
        session.releaseWithoutContext();
    }

    void image(int dimensions, int target, int level, int internalFormat, int width, int height, int depth, int border, int format, int type, long pixels, long bytes) {
        final TextureUploads uploads = session.contextOperation().textureUploads;
        if (!TextureChecks.isImageTarget(dimensions, target)) {
            GlErrors.record(GL11.GL_INVALID_ENUM);
            return;
        }
        final TextureObject t = TextureTargets.isProxyTarget(target) ? null : bound(GLStateManager.ctx(), TextureChecks.objectTarget(target));
        image(uploads, t, dimensions, target, level, internalFormat, width, height, depth, border, format, type, pixels, bytes);
    }

    void namedImage2D(int name, int target, int level, int internalFormat, int width, int height, int border, int format, int type, long pixels, long bytes) {
        final TextureUploads uploads = session.operation().textureUploads;
        if (!TextureChecks.isImageTarget(2, target)) {
            GlErrors.record(GL11.GL_INVALID_ENUM);
            return;
        }
        final int objectTarget = TextureChecks.objectTarget(target);
        final TextureObject t;
        if (TextureTargets.isProxyTarget(target)) {
            if (name != 0) {
                GlErrors.record(GL11.GL_INVALID_OPERATION);
                return;
            }
            t = null;
        } else {
            t = name == 0 ? defaults[TextureTargets.index(objectTarget)] : named(name, objectTarget);
            if (t == null) return;
        }
        image(uploads, t, 2, target, level, internalFormat, width, height, 1, border, format, type, pixels, bytes);
    }

    private void image(TextureUploads uploads, @Nullable TextureObject t, int dimensions, int target, int level, int internalFormat, int width, int height, int depth, int border, int format, int type, long pixels, long bytes) {
        int error = checks.imageErrorBeforeBuffer(target, level, internalFormat, width, height, depth, border, format, type);
        if (GlErrors.record(error)) return;
        final BufferObject buffer = bytes == FROM_BUFFER ? unpackBuffer() : null;
        final boolean empty = width == 0 || height == 0 || depth == 0;
        if (!layout(uploads, dimensions, width, height, depth, empty, format, type, buffer, pixels, bytes)) return;
        final int face = TextureObject.faceOf(target);
        final FormatInfo info = uploads.format(t, face, level, internalFormat, type);
        error = TextureChecks.imageFormats(target, internalFormat, info != null && info.isInteger(), format, t != null && t.immutableLevels != 0);
        if (GlErrors.record(error)) return;
        if (!admit(uploads, t, target, level, internalFormat, width, height, depth, info)) return;
        if (!uploads.define(t, face, level, width, height, depth, internalFormat, info) || empty) return;
        upload(uploads, t, face, level, 0, 0, 0, width, height, depth, format, type, buffer, pixels, bytes);
    }

    private boolean admit(TextureUploads uploads, @Nullable TextureObject t, int target, int level, int internalFormat, int width, int height, int depth, @Nullable FormatInfo info) {
        final boolean legalSize = checks.isLegalSize(target, level, width, height, depth);
        if (t == null) {
            if (legalSize && width != 0 && height != 0 && depth != 0) uploads.proxy.record(target, level, internalFormat, width, height, depth, info != null);
            else uploads.proxy.reject(target);
            return false;
        }
        if (!legalSize || info == null) {
            return GlErrors.reject(legalSize ? GL11.GL_OUT_OF_MEMORY : GL11.GL_INVALID_VALUE);
        }
        return true;
    }

    void subImage(int dimensions, int target, int level, int x, int y, int z, int width, int height, int depth, int format, int type, long pixels, long bytes) {
        final TextureUploads uploads = session.contextOperation().textureUploads;
        if (!TextureChecks.isSubImageTarget(dimensions, target)) {
            GlErrors.record(GL11.GL_INVALID_ENUM);
            return;
        }
        subImage(uploads, bound(GLStateManager.ctx(), TextureChecks.objectTarget(target)), dimensions, target, level, x, y, z, width, height, depth, format, type, pixels, bytes);
    }

    void namedSubImage2D(int name, int level, int x, int y, int width, int height, int format, int type, long pixels, long bytes) {
        final TextureUploads uploads = session.operation().textureUploads;
        final TextureObject t = names.get(name);
        if (t == null || !TextureChecks.isSubImageTarget(2, t.target)) {
            GlErrors.record(GL11.GL_INVALID_OPERATION);
            return;
        }
        subImage(uploads, t, 2, t.target, level, x, y, 0, width, height, 1, format, type, pixels, bytes);
    }

    private void subImage(TextureUploads uploads, TextureObject t, int dimensions, int target, int level, int x, int y, int z, int width, int height, int depth, int format, int type, long pixels, long bytes) {
        final int face = TextureObject.faceOf(target);
        final Level image = t.level(face, level);
        int error = checks.subImageErrorBeforeBuffer(target, level, image, width, height, depth, format, type);
        if (GlErrors.record(error)) return;
        final BufferObject buffer = bytes == FROM_BUFFER ? unpackBuffer() : null;
        final boolean empty = width == 0 || height == 0 || depth == 0;
        if (!layout(uploads, dimensions, width, height, depth, empty, format, type, buffer, pixels, bytes)) return;
        error = TextureChecks.subImageErrorAfterBuffer(image, x, y, z, width, height, depth, format);
        if (GlErrors.record(error)) return;
        if (!empty) upload(uploads, t, face, level, x, y, z, width, height, depth, format, type, buffer, pixels, bytes);
    }

    private static void upload(TextureUploads uploads, TextureObject t, int face, int level, int x, int y, int z, int width, int height, int depth, int format, int type, @Nullable BufferObject buffer, long pixels, long bytes) {
        if (buffer != null) uploads.uploadBuffer(t, face, level, x, y, z, width, height, depth, format, type, buffer, pixels);
        else if (pixels != 0L) uploads.uploadClient(t, face, level, x, y, z, width, height, depth, format, type, pixels, bytes);
    }

    private @Nullable BufferObject unpackBuffer() {
        return session.buffers.get(IssuedState.boundBuffer(GLStateManager.ctx(), GL21.GL_PIXEL_UNPACK_BUFFER));
    }

    private static boolean layout(TextureUploads uploads, int dimensions, int width, int height, int depth, boolean empty, int format, int type, @Nullable BufferObject buffer, long pixels, long bytes) {
        uploads.layout(uploads.pixelStore.unpack(GLStateManager.ctx()), dimensions, width, height, depth, format, type);
        if (bytes != FROM_BUFFER || (buffer == null ? pixels == 0L : uploads.client.fits(buffer, pixels, empty))) return true;
        return GlErrors.reject(GL11.GL_INVALID_OPERATION);
    }

    void storage2D(int target, int levels, int internalFormat, int width, int height) {
        final TextureUploads uploads = session.contextOperation().textureUploads;
        if (!TextureChecks.isStorage2DTarget(target) || !TextureChecks.isStorageFormat(internalFormat)) {
            GlErrors.record(GL11.GL_INVALID_ENUM);
            return;
        }
        final TextureObject t = TextureTargets.isProxyTarget(target) ? null : bound(GLStateManager.ctx(), target);
        final int error = checks.storageArguments(target, levels, internalFormat, width, height, t != null && t.name == 0, t != null && t.immutableLevels != 0);
        if (GlErrors.record(error)) return;
        final FormatInfo info = uploads.format(t, 0, 0, internalFormat, GL11.GL_NONE);
        if (admit(uploads, t, target, 0, internalFormat, width, height, 1, info)) uploads.storage(t, levels, width, height, internalFormat, info);
    }

    void pixelStore(int pname, int param) {
        final int error = PixelStore.check(pname, param);
        if (!GlErrors.record(error)) session.recorder().textureUploads.pixelStore.set(GLStateManager.ctx(), pname, param);
    }

    void destroy() {
        names.forEach(TextureObject::destroy);
        names.clear();
        for (TextureObject t : defaults) {
            t.destroy();
        }
    }
}
