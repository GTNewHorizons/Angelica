package com.gtnewhorizons.angelica.vulkan.gl;

import com.gtnewhorizons.angelica.glsm.GLSMTextures;
import com.gtnewhorizons.angelica.glsm.states.ImageUnitBinding;
import com.gtnewhorizons.angelica.glsm.texture.TextureTargets;
import com.gtnewhorizons.angelica.gpu.texture.TexelLayout;
import com.gtnewhorizons.angelica.spirv.reflect.SpvImageFormatMap;
import com.gtnewhorizons.angelica.vulkan.Approximation;
import com.gtnewhorizons.angelica.vulkan.device.VulkanException;
import com.gtnewhorizons.angelica.vulkan.frame.CommandRecorder;
import com.gtnewhorizons.angelica.vulkan.frame.Recorder;
import com.gtnewhorizons.angelica.vulkan.resource.FormatInfo;
import com.gtnewhorizons.angelica.vulkan.resource.GlToVk;
import com.gtnewhorizons.angelica.vulkan.resource.ImageFailure;
import com.gtnewhorizons.angelica.vulkan.resource.ImageResult;
import com.gtnewhorizons.angelica.vulkan.resource.ImageVersion;
import com.gtnewhorizons.angelica.vulkan.resource.SamplerState;
import com.gtnewhorizons.angelica.vulkan.resource.Swizzle;
import com.gtnewhorizons.angelica.vulkan.shader.StageLayout.ImageType;
import com.gtnewhorizons.angelica.vulkan.sync.ImageUse;
import com.gtnewhorizons.angelica.vulkan.sync.SubresourceRange;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.experimental.Accessors;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL12;
import org.lwjgl.opengl.GL31;
import org.lwjgl.opengl.GL40;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.util.spvc.Spv;
import org.lwjgl.vulkan.EXTImage2dViewOf3d;
import org.lwjgl.vulkan.VK10;
import org.lwjgl.vulkan.VkClearColorValue;
import org.lwjgl.vulkan.VkImageSubresourceRange;

import java.util.ArrayList;

@Accessors(fluent = true)
final class StorageImages {

    private record Empty(int glTarget, int vkFormat, boolean written, ImageVersion image) {}

    private static final int CUBE_FACES = 6;
    private static final SamplerState BASE_LEVEL = new SamplerState();

    static {
        BASE_LEVEL.minFilter = BASE_LEVEL.magFilter = GL11.GL_NEAREST;
    }

    private final VulkanSession session;
    private final ArrayList<Empty> empties = new ArrayList<>();
    @Getter(AccessLevel.PACKAGE) private ImageVersion image;
    @Getter(AccessLevel.PACKAGE) private SubresourceRange range;
    private int viewType;
    private int vkFormat;
    private int level;
    private int baseLayer;
    private int layerCount;

    StorageImages(VulkanSession session) {
        this.session = session;
    }

    long view() {
        return image.view(viewType, vkFormat, VK10.VK_IMAGE_ASPECT_COLOR_BIT, level, 1, baseLayer, layerCount, Swizzle.IDENTITY);
    }

    boolean select(TextureObject t, ImageUnitBinding bound, ImageType type) {
        if (t.target == GL31.GL_TEXTURE_BUFFER) return false;
        final FormatInfo format = session.formats.resolve(bound.getFormat(), VK10.VK_FORMAT_FEATURE_STORAGE_IMAGE_BIT);
        if (format == null) {
            final FormatInfo any = session.formats.resolve(bound.getFormat());
            if (any != null && any.numeric().spvcType == type.sampledType()) Approximation.IMAGE_FORMAT.report();
            return false;
        }
        if (format.numeric().spvcType != type.sampledType()) return false;
        synchronized (t) {
            final ImageVersion v = t.chainImage();
            return v != null && t.complete(BASE_LEVEL) && bound.getLevel() >= t.baseLevel && bound.getLevel() <= Completeness.lastLevel(t) && select(v, t.target, bound, format, type);
        }
    }

    boolean select(ImageVersion v, int target, ImageUnitBinding bound, FormatInfo format, ImageType type) {
        final boolean volume = target == GL12.GL_TEXTURE_3D;
        final boolean layered = TextureTargets.isLayered(target) && bound.isLayered();
        final int layer = TextureTargets.isLayered(target) && !layered ? bound.getLayer() : 0;
        if (layer >= (volume ? v.levelDepth(bound.getLevel()) : v.layers()) || !haveOneSize(v.format(), format)) return false;
        final int wanted = GlToVk.imageViewType(target, layered);
        if (wanted != GlToVk.imageViewType(type.glTarget(), true)) return false;
        if (volume && !layered && (v.createFlags() & EXTImage2dViewOf3d.VK_IMAGE_CREATE_2D_VIEW_COMPATIBLE_BIT_EXT) == 0
            || format.vkFormat() != v.format().vkFormat() && !hasOtherViews(v, format) || (v.usage() & VK10.VK_IMAGE_USAGE_STORAGE_BIT) == 0) {
            Approximation.IMAGE_UNIT.report();
            return false;
        }
        image = v;
        viewType = wanted;
        vkFormat = format.vkFormat();
        level = bound.getLevel();
        baseLayer = layer;
        layerCount = !layered || volume ? 1 : v.layers();
        range = v.range(level, layer, layerCount);
        return true;
    }

    private static boolean haveOneSize(FormatInfo texture, FormatInfo bound) {
        return GLSMTextures.isImageFormat(texture.glFormat()) && GLSMTextures.isImageFormat(bound.glFormat()) && TexelLayout.ofSized(texture.glFormat()).texelBytes() == TexelLayout.ofSized(bound.glFormat()).texelBytes();
    }

    private static boolean hasOtherViews(ImageVersion v, FormatInfo format) {
        return !v.format().isSubstitute() && v.format().texelBytes() == format.texelBytes() && (v.createFlags() & VK10.VK_IMAGE_CREATE_MUTABLE_FORMAT_BIT) != 0;
    }

    void selectEmpty(Recorder r, ImageType type, boolean written, boolean clears) {
        final int glTarget = type.glTarget();
        final FormatInfo format = formatOf(type);
        viewType = GlToVk.imageViewType(glTarget, true);
        vkFormat = format.vkFormat();
        level = 0;
        baseLayer = 0;
        image = empty(r, glTarget, format, written, clears);
        layerCount = image.layers();
        range = image.levelRange(0);
    }

    private FormatInfo formatOf(ImageType type) {
        final int plain = SpvImageFormatMap.glFormatForSampledType(type.sampledType());
        final int declared = type.format() == Spv.SpvImageFormatUnknown ? plain : SpvImageFormatMap.glInternalFormat(type.format());
        final FormatInfo format = session.formats.resolve(declared, VK10.VK_FORMAT_FEATURE_STORAGE_IMAGE_BIT);
        return format != null ? format : session.formats.resolve(plain, VK10.VK_FORMAT_FEATURE_STORAGE_IMAGE_BIT);
    }

    private ImageVersion empty(Recorder r, int glTarget, FormatInfo format, boolean written, boolean clears) {
        for (int i = 0; i < empties.size(); i++) {
            final Empty e = empties.get(i);
            if (e.glTarget != glTarget || e.vkFormat != format.vkFormat() || e.written != written) continue;
            if (clears) clear(r, e.image);
            return e.image;
        }
        final int depth = glTarget == GL40.GL_TEXTURE_CUBE_MAP_ARRAY ? CUBE_FACES : 1;
        final ImageResult result = session.images.create("empty image unit", glTarget, format, 1, 1, depth, 1);
        if (result == ImageFailure.OUT_OF_MEMORY) throw new VulkanException("empty image unit", VK10.VK_ERROR_OUT_OF_DEVICE_MEMORY);
        if (!(result instanceof ImageVersion created)) {
            throw new UnsupportedOperationException("The device has no storage image of target 0x" + Integer.toHexString(glTarget) + " and " + format);
        }
        empties.add(new Empty(glTarget, format.vkFormat(), written, created));
        clear(r, created);
        return created;
    }

    private static void clear(Recorder r, ImageVersion image) {
        r.uses().write(image);
        final CommandRecorder commands = r.commands();
        commands.discard(image.image(), image.image().whole(), ImageUse.TRANSFER_DST);
        try (MemoryStack stack = MemoryStack.stackPush()) {
            final VkImageSubresourceRange whole = VkImageSubresourceRange.calloc(stack).aspectMask(VK10.VK_IMAGE_ASPECT_COLOR_BIT).levelCount(1).layerCount(image.layers());
            VK10.vkCmdClearColorImage(commands.outsideRendering(), image.handle(), VK10.VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL, VkClearColorValue.calloc(stack), whole);
        }
        r.worked(1);
    }

    void destroy() {
        for (int i = 0; i < empties.size(); i++) {
            empties.get(i).image.destroy();
        }
        empties.clear();
    }
}
