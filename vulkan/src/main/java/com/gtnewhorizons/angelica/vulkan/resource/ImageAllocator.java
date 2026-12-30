package com.gtnewhorizons.angelica.vulkan.resource;

import com.gtnewhorizons.angelica.vulkan.debug.DebugNames;
import com.gtnewhorizons.angelica.vulkan.device.DeviceFeature;
import com.gtnewhorizons.angelica.vulkan.device.Vk;
import com.gtnewhorizons.angelica.vulkan.device.VulkanDevice;
import com.gtnewhorizons.angelica.vulkan.sync.TrackedImage;
import org.jetbrains.annotations.Nullable;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL12;
import org.lwjgl.opengl.GL13;
import org.lwjgl.opengl.GL30;
import org.lwjgl.opengl.GL31;
import org.lwjgl.opengl.GL40;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.vulkan.EXTImage2dViewOf3d;
import org.lwjgl.vulkan.VK10;
import org.lwjgl.vulkan.VK11;
import org.lwjgl.vulkan.VkImageCreateInfo;
import org.lwjgl.vulkan.VkImageFormatListCreateInfo;
import org.lwjgl.vulkan.VkImageViewCreateInfo;
import org.lwjgl.vulkan.VkImageViewUsageCreateInfo;

import java.nio.LongBuffer;
import java.util.function.Consumer;
import java.util.function.Predicate;

public final class ImageAllocator {

    private static final int ATTACHMENT_USAGE = VK10.VK_IMAGE_USAGE_COLOR_ATTACHMENT_BIT | VK10.VK_IMAGE_USAGE_DEPTH_STENCIL_ATTACHMENT_BIT;
    private static final int TRANSFER_USAGE = VK10.VK_IMAGE_USAGE_TRANSFER_SRC_BIT | VK10.VK_IMAGE_USAGE_TRANSFER_DST_BIT;
    private static final int SAMPLED_USAGE = TRANSFER_USAGE | VK10.VK_IMAGE_USAGE_SAMPLED_BIT;

    record Limits(int width, int height, int depth, int levels, int layers) {}

    interface Backing {
        int formatFeatures(int vkFormat);

        @Nullable Limits imageLimits(int format, int type, int usage, int flags);

        int createImage(VkImageCreateInfo info, long[] out);

        void destroyImage(long image, long allocation);

        int createView(VkImageViewCreateInfo info, LongBuffer out);

        void destroyView(long view);
    }

    private final Backing backing;
    private final Predicate<DeviceFeature> has;
    private final Consumer<TrackedImage> forget;

    public ImageAllocator(VulkanDevice device, Consumer<TrackedImage> forget) {
        this(new VmaImageBacking(device), device.caps()::has, forget);
    }

    ImageAllocator(Backing backing, Predicate<DeviceFeature> has, Consumer<TrackedImage> forget) {
        this.backing = backing;
        this.has = has;
        this.forget = forget;
    }

    public ImageResult create(String name, int glTarget, FormatInfo format, int width, int height, int depth, int levels) {
        int type = VK10.VK_IMAGE_TYPE_2D;
        int layers = 1;
        int extentHeight = height;
        int extentDepth = 1;
        int flags = 0;
        boolean renderbuffer = false;
        boolean valid = width >= 1 && height >= 1 && depth >= 1 && levels >= 1;
        switch (glTarget) {
            case GL11.GL_TEXTURE_1D -> {
                type = VK10.VK_IMAGE_TYPE_1D;
                valid &= height == 1 && depth == 1;
            }
            case GL30.GL_TEXTURE_1D_ARRAY -> {
                type = VK10.VK_IMAGE_TYPE_1D;
                layers = height;
                extentHeight = 1;
                valid &= depth == 1;
            }
            case GL11.GL_TEXTURE_2D -> valid &= depth == 1;
            case GL31.GL_TEXTURE_RECTANGLE -> valid &= depth == 1 && levels == 1;
            case GL30.GL_TEXTURE_2D_ARRAY -> layers = depth;
            case GL12.GL_TEXTURE_3D -> {
                type = VK10.VK_IMAGE_TYPE_3D;
                extentDepth = depth;
            }
            case GL13.GL_TEXTURE_CUBE_MAP -> {
                layers = 6;
                flags = VK10.VK_IMAGE_CREATE_CUBE_COMPATIBLE_BIT;
                valid &= width == height && depth == 1;
            }
            case GL40.GL_TEXTURE_CUBE_MAP_ARRAY -> {
                layers = depth;
                flags = VK10.VK_IMAGE_CREATE_CUBE_COMPATIBLE_BIT;
                valid &= width == height && depth % 6 == 0;
            }
            case GL30.GL_RENDERBUFFER -> {
                renderbuffer = true;
                valid &= depth == 1 && levels == 1;
            }
            default -> throw new IllegalArgumentException("Not an image target: 0x" + Integer.toHexString(glTarget));
        }
        if (!valid || levels > Integer.SIZE - Integer.numberOfLeadingZeros(Math.max(width, Math.max(extentHeight, extentDepth)))) {
            return ImageFailure.DIMENSIONS;
        }

        final boolean color = format.isColor();
        int usage = format.usage();
        if (renderbuffer) {
            usage &= SAMPLED_USAGE | (color ? VK10.VK_IMAGE_USAGE_COLOR_ATTACHMENT_BIT : VK10.VK_IMAGE_USAGE_DEPTH_STENCIL_ATTACHMENT_BIT);
            if ((usage & ATTACHMENT_USAGE) == 0) return ImageFailure.UNSUPPORTED;
        }

        final int vkFormat = format.vkFormat();
        final int linear = FormatInfo.linearVkFormat(vkFormat);
        final boolean srgb = linear != vkFormat;
        if (color && (srgb || format.isViewedAsOtherFormat())) flags |= VK10.VK_IMAGE_CREATE_MUTABLE_FORMAT_BIT;
        if (type == VK10.VK_IMAGE_TYPE_3D) {
            if ((usage & ATTACHMENT_USAGE) != 0 && has.test(DeviceFeature.IMAGE_VIEW_2D_ON_3D_IMAGE)) flags |= VK11.VK_IMAGE_CREATE_2D_ARRAY_COMPATIBLE_BIT;
            if ((usage & VK10.VK_IMAGE_USAGE_STORAGE_BIT) != 0 && has.test(DeviceFeature.IMAGE_2D_VIEW_OF_3D)) {
                flags |= EXTImage2dViewOf3d.VK_IMAGE_CREATE_2D_VIEW_COMPATIBLE_BIT_EXT;
            }
        }

        Limits limits = backing.imageLimits(vkFormat, type, usage, flags);
        if (limits == null && !renderbuffer) {
            usage &= SAMPLED_USAGE;
            flags &= VK10.VK_IMAGE_CREATE_CUBE_COMPATIBLE_BIT | VK10.VK_IMAGE_CREATE_MUTABLE_FORMAT_BIT;
            limits = backing.imageLimits(vkFormat, type, usage, flags);
        }
        if (limits == null) return ImageFailure.UNSUPPORTED;
        if (width > limits.width() || extentHeight > limits.height() || extentDepth > limits.depth() || levels > limits.levels() || layers > limits.layers()) {
            return ImageFailure.DIMENSIONS;
        }

        final long[] out = new long[2];
        try (MemoryStack stack = MemoryStack.stackPush()) {
            final VkImageCreateInfo info = VkImageCreateInfo.calloc(stack)
                .sType$Default()
                .flags(flags)
                .imageType(type)
                .format(vkFormat)
                .mipLevels(levels)
                .arrayLayers(layers)
                .samples(VK10.VK_SAMPLE_COUNT_1_BIT)
                .tiling(VK10.VK_IMAGE_TILING_OPTIMAL)
                .usage(usage)
                .sharingMode(VK10.VK_SHARING_MODE_EXCLUSIVE)
                .initialLayout(VK10.VK_IMAGE_LAYOUT_UNDEFINED);
            info.extent().set(width, extentHeight, extentDepth);
            if (srgb) {
                info.pNext(VkImageFormatListCreateInfo.calloc(stack).sType$Default().pViewFormats(stack.ints(linear, vkFormat)));
            }
            final int result = backing.createImage(info, out);
            if (Vk.isOutOfMemory(result)) return ImageFailure.OUT_OF_MEMORY;
            Vk.check(result, "vmaCreateImage");
        }
        DebugNames.name(VK10.VK_OBJECT_TYPE_IMAGE, out[0], name);
        final TrackedImage image = new TrackedImage(out[0], format.storageAspects(), name, levels, layers);
        return new ImageVersion(this, image, out[1], format, glTarget, width, extentHeight, extentDepth, usage, flags);
    }

    long createView(ImageVersion image, int viewType, int format, int aspect, int baseLevel, int levelCount, int baseLayer, int layerCount, int swizzle) {
        final boolean swizzled = swizzle != Swizzle.IDENTITY;
        int usage = image.usage();
        if (format != image.format().vkFormat()) usage &= usageOf(backing.formatFeatures(format));
        if (swizzled) usage &= SAMPLED_USAGE;
        try (MemoryStack stack = MemoryStack.stackPush()) {
            final VkImageViewCreateInfo info = VkImageViewCreateInfo.calloc(stack)
                .sType$Default()
                .image(image.handle())
                .viewType(viewType)
                .format(format);
            if (usage != image.usage()) info.pNext(VkImageViewUsageCreateInfo.calloc(stack).sType$Default().usage(usage));
            info.components().r(Swizzle.component(swizzle, 0)).g(Swizzle.component(swizzle, 1)).b(Swizzle.component(swizzle, 2)).a(Swizzle.component(swizzle, 3));
            info.subresourceRange().aspectMask(aspect).baseMipLevel(baseLevel).levelCount(levelCount).baseArrayLayer(baseLayer).layerCount(layerCount);
            final LongBuffer view = stack.mallocLong(1);
            Vk.check(backing.createView(info, view), "vkCreateImageView");
            if (DebugNames.enabled()) DebugNames.name(VK10.VK_OBJECT_TYPE_IMAGE_VIEW, view.get(0), image.image().name() + "/view");
            return view.get(0);
        }
    }

    void destroyView(long view) {
        backing.destroyView(view);
    }

    void destroy(ImageVersion image, long allocation) {
        backing.destroyImage(image.handle(), allocation);
        forget.accept(image.image());
    }

    private static int usageOf(int features) {
        int usage = TRANSFER_USAGE | FormatInfo.attachmentUsage(features);
        if ((features & VK10.VK_FORMAT_FEATURE_SAMPLED_IMAGE_BIT) != 0) usage |= VK10.VK_IMAGE_USAGE_SAMPLED_BIT;
        if ((features & VK10.VK_FORMAT_FEATURE_STORAGE_IMAGE_BIT) != 0) usage |= VK10.VK_IMAGE_USAGE_STORAGE_BIT;
        return usage;
    }
}
