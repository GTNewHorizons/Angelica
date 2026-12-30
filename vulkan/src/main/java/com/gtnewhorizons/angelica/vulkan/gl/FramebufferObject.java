package com.gtnewhorizons.angelica.vulkan.gl;

import com.gtnewhorizons.angelica.glsm.GLContextState;
import com.gtnewhorizons.angelica.glsm.GLStateManager;
import com.gtnewhorizons.angelica.glsm.states.FramebufferState;
import com.gtnewhorizons.angelica.vulkan.device.VulkanException;
import com.gtnewhorizons.angelica.vulkan.frame.VersionUses;
import com.gtnewhorizons.angelica.vulkan.gl.TextureObject.Level;
import com.gtnewhorizons.angelica.vulkan.pipeline.RenderTargets;
import com.gtnewhorizons.angelica.vulkan.pipeline.RenderTargets.Attachment;
import com.gtnewhorizons.angelica.vulkan.resource.FormatInfo;
import com.gtnewhorizons.angelica.vulkan.resource.FramebufferCompleteness;
import com.gtnewhorizons.angelica.vulkan.resource.FramebufferCompleteness.Extent;
import com.gtnewhorizons.angelica.vulkan.resource.FramebufferCompleteness.Point;
import com.gtnewhorizons.angelica.vulkan.resource.FramebufferCompleteness.Status;
import com.gtnewhorizons.angelica.vulkan.resource.GlToVk;
import com.gtnewhorizons.angelica.vulkan.resource.ImageVersion;
import com.gtnewhorizons.angelica.vulkan.resource.Swizzle;
import com.gtnewhorizons.angelica.vulkan.sync.SubresourceRange;
import org.jetbrains.annotations.Nullable;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL12;
import org.lwjgl.opengl.GL13;
import org.lwjgl.opengl.GL30;
import org.lwjgl.opengl.GL32;
import org.lwjgl.vulkan.VK10;
import org.lwjgl.vulkan.VK11;

import java.util.Arrays;
import java.util.Objects;

import static com.gtnewhorizons.angelica.glsm.GLContextState.GEN_FRAMEBUFFER;

final class FramebufferObject {

    private static final int COLORS = GLStateManager.MAX_DRAW_BUFFERS;
    private static final int DEPTH = COLORS;
    private static final int STENCIL = COLORS + 1;
    private static final int POINTS = COLORS + 2;
    private static final int COLOR_ATTACHMENT_ENUMS = 16;
    private static final int ATTACHMENT_USAGE = VK10.VK_IMAGE_USAGE_COLOR_ATTACHMENT_BIT | VK10.VK_IMAGE_USAGE_DEPTH_STENCIL_ATTACHMENT_BIT;

    private static final FramebufferState INITIAL_BUFFERS = new FramebufferState(GL30.GL_COLOR_ATTACHMENT0, GL30.GL_COLOR_ATTACHMENT0);
    private static final Attached[] NOTHING = new Attached[POINTS];
    private static final Attached[] DELETED = new Attached[POINTS];

    record Attached(@Nullable TextureObject texture, @Nullable RenderbufferObject renderbuffer, int face, int level, int layer, boolean layered) {
        static Attached of(RenderbufferObject renderbuffer) {
            return new Attached(null, renderbuffer, 0, 0, 0, false);
        }

        private int stamp() {
            return texture != null ? texture.levelStamp : renderbuffer.stamp;
        }
    }

    private record Inputs(Attached[] points, int[] stamps, int[] drawBuffers, int readBuffer, boolean srgb) {
        boolean hasBuffers(FramebufferState now, boolean srgbNow) {
            return srgb == srgbNow && readBuffer == now.readBuffer && Arrays.equals(drawBuffers, now.drawBuffers);
        }
    }

    static final class Resolved {
        private final Inputs inputs;
        private final GLContextState context;
        private int generation;
        final Status status;
        final @Nullable RenderTargets targets;
        final @Nullable Attachment readColor;

        private Resolved(Inputs inputs, GLContextState context, Status status, @Nullable RenderTargets targets, @Nullable Attachment readColor) {
            this.inputs = inputs;
            this.context = context;
            this.generation = context.generations[GEN_FRAMEBUFFER];
            this.status = status;
            this.targets = targets;
            this.readColor = readColor;
        }
    }

    final int name;

    private volatile Attached[] points = NOTHING;
    private volatile @Nullable Resolved resolved;

    FramebufferObject(int name) {
        this.name = name;
    }

    static int point(int attachment) {
        return switch (attachment) {
            case GL30.GL_DEPTH_ATTACHMENT, GL30.GL_DEPTH_STENCIL_ATTACHMENT -> DEPTH;
            case GL30.GL_STENCIL_ATTACHMENT -> STENCIL;
            default -> {
                final int color = attachment - GL30.GL_COLOR_ATTACHMENT0;
                if (color < 0 || color >= COLOR_ATTACHMENT_ENUMS) yield -GL11.GL_INVALID_ENUM;
                yield color < COLORS ? color : -GL11.GL_INVALID_OPERATION;
            }
        };
    }

    synchronized void attach(TextureUploads u, int attachment, @Nullable Attached next) {
        final Attached[] old = points;
        final int point = point(attachment);
        final int last = attachment == GL30.GL_DEPTH_STENCIL_ATTACHMENT ? STENCIL : point;
        if (old == DELETED || Objects.equals(old[point], next) && Objects.equals(old[last], next)) return;
        final Attached[] changed = old.clone();
        for (int i = point; i <= last; i++) {
            set(u, changed, i, next);
        }
        points = changed;
    }

    private static void set(TextureUploads u, Attached[] points, int point, @Nullable Attached next) {
        final Attached old = points[point];
        if (next != null && next.renderbuffer != null) next.renderbuffer.attached();
        points[point] = next;
        if (old != null && old.renderbuffer != null) old.renderbuffer.detached(u);
    }

    synchronized void detach(TextureUploads u, RenderbufferObject deleted) {
        final Attached[] changed = points.clone();
        for (int i = 0; i < POINTS; i++) {
            if (changed[i] != null && changed[i].renderbuffer == deleted) set(u, changed, i, null);
        }
        if (points != DELETED) points = changed;
    }

    synchronized void delete(TextureUploads u) {
        final Attached[] last = points.clone();
        points = DELETED;
        for (int i = 0; i < POINTS; i++) {
            set(u, last, i, null);
        }
    }

    synchronized void buffersChanged(GLContextState c) {
        final Resolved r = resolved;
        if (points != DELETED && (r == null || r.inputs.points != points || !r.inputs.hasBuffers(buffers(c), r.inputs.srgb))) points = points.clone();
    }

    void destroyRenderbuffers() {
        for (Attached a : points) {
            if (a != null && a.renderbuffer != null) a.renderbuffer.destroy();
        }
    }

    @Nullable Resolved resolved(GLContextState c) {
        Resolved r = resolved;
        if (r == null || r.inputs.points != points) return null;
        for (int i = 0; i < POINTS; i++) {
            final Attached a = r.inputs.points[i];
            if (a != null && a.stamp() != r.inputs.stamps[i]) return null;
        }
        final int now = c.generations[GEN_FRAMEBUFFER];
        if (r.context == c && r.generation == now) return r;
        if (!r.inputs.hasBuffers(buffers(c), c.framebufferSrgbState.isEnabled())) return null;
        if (r.context == c) r.generation = now;
        else resolved = r = new Resolved(r.inputs, c, r.status, r.targets, r.readColor);
        return r;
    }

    private FramebufferState buffers(GLContextState c) {
        final FramebufferState state = c.framebufferStates.get(name);
        return state != null ? state : INITIAL_BUFFERS;
    }

    Resolved resolve(GLContextState c, TextureUploads u) {
        final Attached[] points = this.points;
        for (int i = 0; i < POINTS; i++) {
            final TextureObject t = points[i] == null ? null : points[i].texture;
            if (t != null) u.require(t, i < DEPTH ? VK10.VK_FORMAT_FEATURE_COLOR_ATTACHMENT_BIT : VK10.VK_FORMAT_FEATURE_DEPTH_STENCIL_ATTACHMENT_BIT);
        }
        final Extent extent = new Extent();
        final Source[] sources = new Source[POINTS];
        final Point[] colors = new Point[COLORS];
        while (true) {
            final Inputs in = inputs(points, c);
            for (int i = 0; i < POINTS; i++) {
                sources[i] = new Source(points[i]);
            }
            for (int i = 0; i < COLORS; i++) {
                colors[i] = sources[i].point;
            }
            final Status status = FramebufferCompleteness.evaluate(sources[DEPTH].point, sources[STENCIL].point, Objects.equals(points[DEPTH], points[STENCIL]), colors, extent);
            if (status == Status.UNSUPPORTED_FORMAT) return new Resolved(in, c, status, null, null);
            if (status != Status.COMPLETE) return resolved = new Resolved(in, c, status, null, null);
            if (!pin(sources)) {
                Thread.onSpinWait();
                continue;
            }
            try {
                final Resolved last = resolved;
                final RenderTargets next = build(in, sources, extent);
                final int read = in.readBuffer - GL30.GL_COLOR_ATTACHMENT0;
                final Attachment readColor = read >= 0 && read < COLORS && points[read] != null ? sources[read].attachment(in.srgb) : null;
                return resolved = new Resolved(in, c, status, last != null && isSame(last.targets, next) ? last.targets : next, readColor);
            } catch (VulkanException e) {
                GlErrors.reportOutOfMemory(e);
                return new Resolved(in, c, Status.UNSUPPORTED, null, null);
            } finally {
                unpin(sources, POINTS);
            }
        }
    }

    private Inputs inputs(Attached[] points, GLContextState c) {
        final int[] stamps = new int[POINTS];
        for (int i = 0; i < POINTS; i++) {
            if (points[i] != null) stamps[i] = points[i].stamp();
        }
        final FramebufferState buffers = buffers(c);
        return new Inputs(points, stamps, buffers.drawBuffers.clone(), buffers.readBuffer, c.framebufferSrgbState.isEnabled());
    }

    private static boolean pin(Source[] sources) {
        for (int i = 0; i < POINTS; i++) {
            if (sources[i].image == null || VersionUses.pin(sources[i].image)) continue;
            unpin(sources, i);
            return false;
        }
        return true;
    }

    private static void unpin(Source[] sources, int count) {
        for (int i = 0; i < count; i++) {
            if (sources[i].image != null) VersionUses.unpin(sources[i].image);
        }
    }

    private static RenderTargets build(Inputs in, Source[] sources, Extent extent) {
        final Attached[] points = in.points;
        final Attachment[] colors = new Attachment[COLORS];
        int count = 0;
        boolean oneSize = true;
        for (int slot = 0; slot < COLORS; slot++) {
            final int point = in.drawBuffers[slot] - GL30.GL_COLOR_ATTACHMENT0;
            if (in.drawBuffers[slot] == GL11.GL_NONE || points[point] == null) continue;
            final Source source = sources[point];
            colors[slot] = source.attachment(in.srgb);
            oneSize &= source.hasSize(extent);
            count = slot + 1;
        }
        Source source = null;
        if (points[DEPTH] != null) source = sources[DEPTH];
        else if (points[STENCIL] != null) source = sources[STENCIL];
        final Attachment depthStencil = source == null ? null : source.attachment(in.srgb);
        if (source != null) oneSize &= source.hasSize(extent);
        return new RenderTargets(Arrays.copyOf(colors, count), points[DEPTH] == null ? null : depthStencil, points[STENCIL] == null ? null : depthStencil, extent.width, extent.height, oneSize);
    }

    private static boolean isSame(@Nullable RenderTargets a, RenderTargets b) {
        if (a == null || a.formats != b.formats || a.width != b.width || a.height != b.height || a.oneSize != b.oneSize) return false;
        for (int i = 0; i < b.formats.colorCount(); i++) {
            if (!Objects.equals(a.color(i), b.color(i))) return false;
        }
        return Objects.equals(a.depth, b.depth) && Objects.equals(a.stencil, b.stencil);
    }

    private static final class Source {
        final Point point = new Point();
        private @Nullable ImageVersion image;
        private int level;
        private int baseLayer;

        Source(@Nullable Attached a) {
            if (a == null) return;
            point.attached = true;
            point.layer = a.layer;
            point.layered = a.layered;
            if (a.texture != null) texture(a, a.texture);
            else renderbuffer(a.renderbuffer.storage());
        }

        private void texture(Attached a, TextureObject t) {
            point.target = t.target;
            final Level l = t.level(a.face, a.level);
            if (l == null || l.image() == null) return;
            image = l.image();
            level = l.imageLevel();
            baseLayer = l.baseLayer();
            point.defined = true;
            point.width = l.width();
            point.height = t.target == GL30.GL_TEXTURE_1D_ARRAY ? 1 : l.height();
            point.layers = switch (t.target) {
                case GL30.GL_TEXTURE_1D_ARRAY -> l.height();
                case GL13.GL_TEXTURE_CUBE_MAP -> 1;
                default -> l.depth();
            };
            point.format = l.format();
            point.usage = usage(image);
            point.mipmapIncomplete = a.level > t.baseLevel && !Completeness.mipmapComplete(t);
        }

        private static int usage(ImageVersion image) {
            final boolean noSlices = image.glTarget() == GL12.GL_TEXTURE_3D && (image.createFlags() & VK11.VK_IMAGE_CREATE_2D_ARRAY_COMPATIBLE_BIT) == 0;
            return noSlices ? image.usage() & ~ATTACHMENT_USAGE : image.usage();
        }

        private void renderbuffer(@Nullable RenderbufferObject.Storage s) {
            point.target = GL30.GL_RENDERBUFFER;
            if (s == null || s.format() == null) return;
            image = s.image();
            point.defined = true;
            point.width = s.width();
            point.height = s.height();
            point.layers = 1;
            point.format = s.format();
            point.usage = image == null ? 0 : image.usage();
        }

        boolean hasSize(Extent extent) {
            return point.width == extent.width && point.height == extent.height;
        }

        Attachment attachment(boolean srgb) {
            final FormatInfo format = image.format();
            final int vkFormat = srgb ? format.vkFormat() : FormatInfo.linearVkFormat(format.vkFormat());
            final int layer = baseLayer + point.layer;
            final boolean volume = point.target == GL12.GL_TEXTURE_3D;
            final SubresourceRange range = volume ? image.levelRange(level) : image.layerRange(level, layer);
            final long view = image.view(viewType(), vkFormat, format.storageAspects(), level, 1, layer, 1, Swizzle.IDENTITY);
            return new Attachment(image.image(), image, range, volume ? layer : 0, view, vkFormat);
        }

        private int viewType() {
            return point.target == GL30.GL_RENDERBUFFER ? VK10.VK_IMAGE_VIEW_TYPE_2D : GlToVk.imageViewType(point.target, false);
        }
    }

    int parameter(int attachment, int pname) {
        final Attached[] points = this.points;
        final int point = point(attachment);
        if (point < 0) return point;
        final Attached a = points[point];
        if (attachment == GL30.GL_DEPTH_STENCIL_ATTACHMENT && (pname == GL30.GL_FRAMEBUFFER_ATTACHMENT_COMPONENT_TYPE || !Objects.equals(a, points[STENCIL]))) return -GL11.GL_INVALID_OPERATION;
        final TextureObject t = a == null ? null : a.texture;
        return switch (pname) {
            case GL30.GL_FRAMEBUFFER_ATTACHMENT_OBJECT_TYPE -> {
                if (a == null) yield GL11.GL_NONE;
                yield t != null ? GL11.GL_TEXTURE : GL30.GL_RENDERBUFFER;
            }
            case GL30.GL_FRAMEBUFFER_ATTACHMENT_OBJECT_NAME -> {
                if (a == null) yield 0;
                yield t != null ? t.name : a.renderbuffer.name;
            }
            case GL30.GL_FRAMEBUFFER_ATTACHMENT_TEXTURE_LEVEL, GL30.GL_FRAMEBUFFER_ATTACHMENT_TEXTURE_CUBE_MAP_FACE, GL30.GL_FRAMEBUFFER_ATTACHMENT_TEXTURE_LAYER, GL32.GL_FRAMEBUFFER_ATTACHMENT_LAYERED -> {
                if (a == null) yield -GL11.GL_INVALID_OPERATION;
                yield t == null ? -GL11.GL_INVALID_ENUM : place(a, pname);
            }
            case GL30.GL_FRAMEBUFFER_ATTACHMENT_RED_SIZE, GL30.GL_FRAMEBUFFER_ATTACHMENT_GREEN_SIZE, GL30.GL_FRAMEBUFFER_ATTACHMENT_BLUE_SIZE, GL30.GL_FRAMEBUFFER_ATTACHMENT_ALPHA_SIZE,
                 GL30.GL_FRAMEBUFFER_ATTACHMENT_DEPTH_SIZE, GL30.GL_FRAMEBUFFER_ATTACHMENT_STENCIL_SIZE, GL30.GL_FRAMEBUFFER_ATTACHMENT_COLOR_ENCODING,
                 GL30.GL_FRAMEBUFFER_ATTACHMENT_COMPONENT_TYPE -> a == null ? -GL11.GL_INVALID_OPERATION : format(a, point, pname);
            default -> -GL11.GL_INVALID_ENUM;
        };
    }

    private static int place(Attached a, int pname) {
        return switch (pname) {
            case GL30.GL_FRAMEBUFFER_ATTACHMENT_TEXTURE_LEVEL -> a.level;
            case GL30.GL_FRAMEBUFFER_ATTACHMENT_TEXTURE_CUBE_MAP_FACE -> a.texture.target == GL13.GL_TEXTURE_CUBE_MAP ? GL13.GL_TEXTURE_CUBE_MAP_POSITIVE_X + a.face : 0;
            case GL30.GL_FRAMEBUFFER_ATTACHMENT_TEXTURE_LAYER -> a.layer;
            default -> a.layered ? GL11.GL_TRUE : GL11.GL_FALSE;
        };
    }

    private static int format(Attached a, int point, int pname) {
        final FormatInfo format;
        if (a.texture != null) {
            final Level l = a.texture.level(a.face, a.level);
            format = l == null ? null : l.format();
        } else {
            final RenderbufferObject.Storage s = a.renderbuffer.storage();
            format = s == null ? null : s.format();
        }
        if (format == null) return pname == GL30.GL_FRAMEBUFFER_ATTACHMENT_COLOR_ENCODING ? GL11.GL_LINEAR : 0;
        final boolean index = format.hasStencil() && (!format.hasDepth() || point == STENCIL && format.glNumeric() == FormatInfo.NumericType.FLOAT);
        return pname == GL30.GL_FRAMEBUFFER_ATTACHMENT_COMPONENT_TYPE && index ? GL30.GL_INDEX : Framebuffers.formatParameter(format, pname);
    }
}
