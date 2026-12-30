package com.gtnewhorizons.angelica.vulkan.gl;

import com.gtnewhorizons.angelica.glsm.texture.TextureInfo;
import com.gtnewhorizons.angelica.vulkan.resource.BufferObject;
import com.gtnewhorizons.angelica.vulkan.resource.FormatInfo;
import com.gtnewhorizons.angelica.vulkan.resource.ImageFailure;
import com.gtnewhorizons.angelica.vulkan.resource.ImageResult;
import com.gtnewhorizons.angelica.vulkan.resource.ImageVersion;
import com.gtnewhorizons.angelica.vulkan.resource.SamplerState;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.experimental.Accessors;
import org.jetbrains.annotations.Nullable;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL12;
import org.lwjgl.opengl.GL13;
import org.lwjgl.opengl.GL30;
import org.lwjgl.opengl.GL31;
import org.lwjgl.opengl.GL40;
import org.lwjgl.vulkan.VK10;

import java.util.function.Consumer;

@Accessors(fluent = true)
final class TextureObject {

    static final int MAX_LEVELS = 17;
    static final int DEFAULT_MAX_LEVEL = 1000;
    static final long WHOLE_BUFFER = -1L;
    private static final int CUBE_FACES = 6;

    record Level(int width, int height, int depth, int internalFormat, FormatInfo format, @Nullable ImageVersion image, int imageLevel, int baseLayer) {
        boolean isEmpty() {
            return width == 0 || height == 0 || depth == 0;
        }

        private Level in(ImageVersion image, int imageLevel, int baseLayer) {
            return new Level(width, height, depth, internalFormat, format, image, imageLevel, baseLayer);
        }

        private boolean sameShape(Level other) {
            return width == other.width && height == other.height && depth == other.depth && format == other.format;
        }
    }

    final int name;
    final int target;
    volatile int levelStamp;
    volatile int parameterStamp;

    final SamplerState sampler = new SamplerState();
    final int[] swizzle = {GL11.GL_RED, GL11.GL_GREEN, GL11.GL_BLUE, GL11.GL_ALPHA};
    int baseLevel;
    int maxLevel = DEFAULT_MAX_LEVEL;
    int depthStencilMode = GL11.GL_DEPTH_COMPONENT;
    private @Nullable BufferObject texelBuffer;
    int texelFormat = GL30.GL_R8;
    long texelOffset;
    long texelSize;
    int immutableLevels;
    volatile long completeness;

    private final Level[] levels;
    @Getter(AccessLevel.PACKAGE) private volatile @Nullable ImageVersion chainImage;
    private int requiredFeatures;
    private volatile int providedFeatures;
    @Getter(AccessLevel.PACKAGE) private volatile int lastImageUnitFormat;
    private boolean needsGather;
    private boolean deleted;
    private boolean shortUploadReported;

    TextureObject(int name, int target) {
        this.name = name;
        this.target = target;
        levels = new Level[target == GL13.GL_TEXTURE_CUBE_MAP ? CUBE_FACES * MAX_LEVELS : MAX_LEVELS];
        if (target == GL31.GL_TEXTURE_RECTANGLE) {
            sampler.minFilter = GL11.GL_LINEAR;
            sampler.wrapS = sampler.wrapT = sampler.wrapR = GL12.GL_CLAMP_TO_EDGE;
        }
    }

    synchronized @Nullable BufferObject texelBuffer() {
        return texelBuffer;
    }

    synchronized @Nullable BufferObject texelBuffer(@Nullable BufferObject buffer, int format, long offset, long size) {
        if (deleted) return buffer;
        final BufferObject old = texelBuffer;
        texelBuffer = buffer;
        texelFormat = format;
        texelOffset = offset;
        texelSize = size;
        changed();
        return old;
    }

    boolean complete(SamplerState s) {
        return Completeness.complete(this, s);
    }

    int faces() {
        return levels.length / MAX_LEVELS;
    }

    static int faceOf(int target) {
        return TextureChecks.isFace(target) ? target - GL13.GL_TEXTURE_CUBE_MAP_POSITIVE_X : 0;
    }

    @Nullable Level level(int face, int level) {
        return level >= 0 && level < MAX_LEVELS ? levels[face * MAX_LEVELS + level] : null;
    }

    synchronized int requiredFeatures(boolean color) {
        return requiredFeatures & (color ? ~VK10.VK_FORMAT_FEATURE_DEPTH_STENCIL_ATTACHMENT_BIT : ~(VK10.VK_FORMAT_FEATURE_COLOR_ATTACHMENT_BIT | VK10.VK_FORMAT_FEATURE_STORAGE_IMAGE_BIT | FormatInfo.VIEWED_AS_OTHER_FORMAT));
    }

    boolean stillRequires(FormatInfo format, int feature) {
        return (requiredFeatures(format.isColor()) & feature) != 0;
    }

    void changed() {
        providedFeatures = 0;
        levelStamp = levelStamp + 1;
    }

    void parametersChanged() {
        parameterStamp = parameterStamp + 1;
    }

    private static boolean layersInHeight(int target) {
        return target == GL30.GL_TEXTURE_1D_ARRAY;
    }

    static int mipHeight(int target, int height, int level) {
        return layersInHeight(target) ? height : TextureInfo.mipLevelSize(height, level);
    }

    static int mipDepth(int target, int depth, int level) {
        return target == GL12.GL_TEXTURE_3D ? TextureInfo.mipLevelSize(depth, level) : depth;
    }

    static int layers(int target, Level l) {
        return switch (target) {
            case GL30.GL_TEXTURE_1D_ARRAY -> l.height;
            case GL30.GL_TEXTURE_2D_ARRAY, GL40.GL_TEXTURE_CUBE_MAP_ARRAY -> l.depth;
            default -> 1;
        };
    }

    static int extentHeight(int target, Level l) {
        return layersInHeight(target) ? 1 : l.height;
    }

    static int extentDepth(int target, Level l) {
        return target == GL12.GL_TEXTURE_3D ? l.depth : 1;
    }

    static int glHeight(ImageVersion v) {
        return layersInHeight(v.glTarget()) ? v.layers() : v.height();
    }

    static int glDepth(ImageVersion v) {
        return v.glTarget() == GL30.GL_TEXTURE_2D_ARRAY || v.glTarget() == GL40.GL_TEXTURE_CUBE_MAP_ARRAY ? v.layers() : v.depth();
    }

    static int fullChain(int target, int width, int height, int depth) {
        return switch (target) {
            case GL31.GL_TEXTURE_RECTANGLE -> 1;
            case GL11.GL_TEXTURE_1D, GL30.GL_TEXTURE_1D_ARRAY -> TextureInfo.defaultMipLevels(width, 1);
            case GL12.GL_TEXTURE_3D -> TextureInfo.defaultMipLevels(Math.max(width, height), depth);
            default -> TextureInfo.defaultMipLevels(width, height);
        };
    }

    private static int baseWidth(Level l, int level) {
        return l.width << level;
    }

    private int baseHeight(Level l, int level) {
        return target == GL11.GL_TEXTURE_1D || layersInHeight(target) ? l.height : l.height << level;
    }

    private int baseDepth(Level l, int level) {
        return target == GL12.GL_TEXTURE_3D ? l.depth << level : l.depth;
    }

    private boolean isMip(Level l, int level, int width, int height, int depth) {
        return l.width == TextureInfo.mipLevelSize(width, level) && l.height == mipHeight(target, height, level) && l.depth == mipDepth(target, depth, level) && level < fullChain(target, width, height, depth);
    }

    private boolean holds(@Nullable ImageVersion v, int level, Level l) {
        return v != null && level < v.levels() && v.format() == l.format && isMip(l, level, v.width(), glHeight(v), glDepth(v));
    }

    synchronized int define(TextureUploads u, int face, int level, int width, int height, int depth, int internalFormat, FormatInfo format) {
        if (deleted) return GL11.GL_NO_ERROR;
        final int index = face * MAX_LEVELS + level;
        final Level old = levels[index];
        if (old != null && old.image != null && old.image == chainImage && old.width == width && old.height == height && old.depth == depth && old.internalFormat == internalFormat && old.format == format) return GL11.GL_NO_ERROR;
        final Level wanted = new Level(width, height, depth, internalFormat, format, null, 0, 0);
        final ImageVersion previous = chainImage;
        final Level next;
        if (wanted.isEmpty()) {
            next = wanted;
        } else if (holds(previous, level, wanted)) {
            next = wanted.in(previous, level, face);
        } else if (belongsToChain(face, level, wanted)) {
            final int error = createChain(u, face, level, wanted);
            if (error != GL11.GL_NO_ERROR) return error;
            next = wanted.in(chainImage, level, face);
        } else if (old != null && old.image != null && old.sameShape(wanted)) {
            next = wanted.in(old.image, old.imageLevel, old.baseLayer);
        } else {
            final ImageResult single = u.create(label(), target == GL13.GL_TEXTURE_CUBE_MAP ? GL11.GL_TEXTURE_2D : target, format, width, height, depth, 1);
            if (!(single instanceof ImageVersion created)) return error(single);
            next = wanted.in(created, 0, 0);
        }
        if (next.equals(old)) return GL11.GL_NO_ERROR;
        levels[index] = next;
        if (chainImage != null && !isUsed(chainImage, 0)) chainImage = null;
        if (previous != chainImage) release(u, previous);
        if (old != null && old.image != previous) release(u, old.image);
        changed();
        return GL11.GL_NO_ERROR;
    }

    static int error(ImageResult result) {
        return result == ImageFailure.DIMENSIONS ? GL11.GL_INVALID_VALUE : GL11.GL_OUT_OF_MEMORY;
    }

    private @Nullable Level base(int face) {
        final Level base = level(face, baseLevel);
        return base == null || base.isEmpty() ? null : base;
    }

    private boolean belongsToChain(int face, int level, Level wanted) {
        if (level == baseLevel) return true;
        final Level base = base(face);
        if (base == null) return (chainImage == null || chainImage.levels() == 1) && tellsBaseSize(level, wanted);
        return base.format == wanted.format && isMip(wanted, level, baseWidth(base, baseLevel), baseHeight(base, baseLevel), baseDepth(base, baseLevel));
    }

    private boolean tellsBaseSize(int level, Level l) {
        return level == 0 || switch (target) {
            case GL11.GL_TEXTURE_2D, GL30.GL_TEXTURE_2D_ARRAY -> l.width > 1 && l.height > 1;
            case GL12.GL_TEXTURE_3D -> l.width > 1 && l.height > 1 && l.depth > 1;
            default -> true;
        };
    }

    private int createChain(TextureUploads u, int face, int level, Level wanted) {
        final Level base = level == baseLevel ? wanted : base(face);
        final Level from = base == null ? wanted : base;
        final int shift = base == null ? level : baseLevel;
        final int width = baseWidth(from, shift);
        final int height = baseHeight(from, shift);
        final int depth = baseDepth(from, shift);
        final boolean mipmapped = level > 0 || wantsMipmaps(from.format) || hasMipOf(width, height, depth, from.format);
        final ImageResult result = u.create(label(), target, from.format, width, height, depth, mipmapped ? fullChain(target, width, height, depth) : 1);
        if (!(result instanceof ImageVersion created)) return error(result);
        chainImage = created;
        needsGather = true;
        return GL11.GL_NO_ERROR;
    }

    private boolean wantsMipmaps(FormatInfo format) {
        if (maxLevel < DEFAULT_MAX_LEVEL && maxLevel > baseLevel) return true;
        if (!format.isColor() || baseLevel == 0 && maxLevel == 0 || target == GL12.GL_TEXTURE_3D) return false;
        return switch (sampler.minFilter) {
            case GL11.GL_NEAREST, GL11.GL_LINEAR, GL11.GL_NEAREST_MIPMAP_LINEAR -> false;
            default -> true;
        };
    }

    private boolean hasMipOf(int width, int height, int depth, FormatInfo format) {
        for (int i = 0; i < levels.length; i++) {
            final Level l = levels[i];
            if (i % MAX_LEVELS != 0 && l != null && !l.isEmpty() && l.format == format && isMip(l, i % MAX_LEVELS, width, height, depth)) return true;
        }
        return false;
    }

    String label() {
        return "texture " + name;
    }

    synchronized int storage(TextureUploads u, int count, int width, int height, int internalFormat, FormatInfo format) {
        if (deleted) return GL11.GL_NO_ERROR;
        final ImageResult result = u.create(label(), target, format, width, height, 1, count);
        if (!(result instanceof ImageVersion created)) return error(result);
        drop(u::retire);
        chainImage = created;
        for (int i = 0; i < levels.length; i++) {
            final int level = i % MAX_LEVELS;
            if (level < count) {
                levels[i] = new Level(TextureInfo.mipLevelSize(width, level), mipHeight(target, height, level), 1, internalFormat, format, created, level, i / MAX_LEVELS);
            }
        }
        immutableLevels = count;
        changed();
        return GL11.GL_NO_ERROR;
    }

    synchronized int settle(TextureUploads u) {
        if (deleted || immutableLevels != 0) return GL11.GL_NO_ERROR;
        for (int face = 0; face < faces(); face++) {
            final Level base = base(face);
            if (base == null || holds(chainImage, baseLevel, base)) continue;
            final ImageVersion previous = chainImage;
            final int error = createChain(u, face, baseLevel, base);
            if (error != GL11.GL_NO_ERROR) return error;
            release(u, previous);
            changed();
            break;
        }
        return GL11.GL_NO_ERROR;
    }

    private void release(TextureUploads u, @Nullable ImageVersion v) {
        if (v != null && v != chainImage && !isUsed(v, 0)) u.retire(v);
    }

    private boolean isUsed(ImageVersion v, int from) {
        for (int i = from; i < levels.length; i++) {
            if (levels[i] != null && levels[i].image == v) return true;
        }
        return false;
    }

    synchronized boolean takeNeedsGather() {
        final boolean was = needsGather;
        needsGather = false;
        return was;
    }

    int slots() {
        return levels.length;
    }

    @Nullable Level slot(int slot) {
        return levels[slot];
    }

    synchronized @Nullable Level levelOutsideChain(int slot) {
        final Level l = levels[slot];
        return l != null && l.image != null && l.image != chainImage && holds(chainImage, slot % MAX_LEVELS, l) ? l : null;
    }

    synchronized void moved(TextureUploads u, int slot, Level from, ImageVersion to) {
        if (levels[slot] != from || chainImage != to) return;
        levels[slot] = from.in(to, slot % MAX_LEVELS, slot / MAX_LEVELS);
        release(u, from.image);
        changed();
    }

    boolean provides(int features) {
        return (providedFeatures & features) == features;
    }

    synchronized @Nullable Level require(int features) {
        requiredFeatures |= features;
        for (Level l : levels) {
            if (l != null && !hasFeatures(l.format, features)) return l;
        }
        providedFeatures |= features;
        return null;
    }

    synchronized int lastImageUnitFormat(int glFormat, int vkFormat) {
        boolean other = lastImageUnitFormat != 0 && lastImageUnitFormat != glFormat;
        lastImageUnitFormat = glFormat;
        for (Level l : levels) {
            other |= l != null && l.format.vkFormat() != vkFormat;
        }
        return VK10.VK_FORMAT_FEATURE_STORAGE_IMAGE_BIT | (other ? FormatInfo.VIEWED_AS_OTHER_FORMAT : 0);
    }

    synchronized void cannotHave(int features) {
        requiredFeatures &= ~features;
    }

    private static boolean hasFeatures(FormatInfo format, int features) {
        return (format.features() & features) == features;
    }

    synchronized void replace(TextureUploads u, ImageVersion old, ImageVersion next, FormatInfo from, FormatInfo to) {
        if (setFormat(old, next, from, to)) {
            if (chainImage == old) chainImage = next;
            release(u, old);
        } else {
            u.retire(next);
        }
        changed();
    }

    synchronized void setFormatOfEmptyLevels(FormatInfo from, FormatInfo to) {
        setFormat(null, null, from, to);
        changed();
    }

    private boolean setFormat(@Nullable ImageVersion old, @Nullable ImageVersion next, FormatInfo from, FormatInfo to) {
        boolean used = false;
        for (int i = 0; i < levels.length; i++) {
            final Level l = levels[i];
            if (l == null || l.image != old || l.format != from) continue;
            levels[i] = new Level(l.width, l.height, l.depth, l.internalFormat, to, next, l.imageLevel, l.baseLayer);
            used = true;
        }
        return used;
    }

    synchronized boolean reportShortUpload() {
        final boolean first = !shortUploadReported;
        shortUploadReported = true;
        return first;
    }

    synchronized @Nullable BufferObject delete(TextureUploads u) {
        deleted = true;
        drop(u::retire);
        final BufferObject buffer = texelBuffer;
        texelBuffer = null;
        changed();
        return buffer;
    }

    synchronized void destroy() {
        deleted = true;
        drop(ImageVersion::destroy);
    }

    private void drop(Consumer<ImageVersion> free) {
        final ImageVersion last = chainImage;
        chainImage = null;
        if (last != null && !isUsed(last, 0)) free.accept(last);
        for (int i = 0; i < levels.length; i++) {
            final Level l = levels[i];
            levels[i] = null;
            if (l != null && l.image != null && !isUsed(l.image, i + 1)) free.accept(l.image);
        }
    }
}
