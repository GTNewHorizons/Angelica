package com.gtnewhorizons.angelica.vulkan.resource;

import com.gtnewhorizons.angelica.vulkan.device.DeviceFeature;
import org.lwjgl.vulkan.VK10;
import org.lwjgl.vulkan.VkImageCreateInfo;
import org.lwjgl.vulkan.VkImageViewCreateInfo;
import org.lwjgl.vulkan.VkImageViewUsageCreateInfo;

import java.nio.LongBuffer;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.function.IntPredicate;
import java.util.function.IntUnaryOperator;

public final class FakeImages implements ImageAllocator.Backing {

    public static final int ALL = -1;

    record Made(int flags, int type, int width, int height, int depth, int layers, int usage, boolean listsFormats) {}

    final List<Made> images = new ArrayList<>();
    final List<Integer> viewUsages = new ArrayList<>();
    final EnumSet<DeviceFeature> features = EnumSet.allOf(DeviceFeature.class);
    IntPredicate supportedUsage = _ -> true;
    int liveViews;
    private final IntUnaryOperator formatFeatures;
    private int destroyed;
    private long handles;
    private int createResult = VK10.VK_SUCCESS;

    public final ImageAllocator allocator = new ImageAllocator(this, features::contains, _ -> {});
    public final FormatTable formats;

    public FakeImages(IntUnaryOperator formatFeatures) {
        this.formatFeatures = formatFeatures;
        formats = new FormatTable(formatFeatures);
    }

    public FakeImages() {
        this(format -> format >= VK10.VK_FORMAT_D16_UNORM && format <= VK10.VK_FORMAT_D32_SFLOAT_S8_UINT ? ALL & ~VK10.VK_FORMAT_FEATURE_STORAGE_IMAGE_BIT : ALL);
    }

    public int live() {
        return images.size() - destroyed;
    }

    public void outOfMemory(boolean now) {
        createResult = now ? VK10.VK_ERROR_OUT_OF_DEVICE_MEMORY : VK10.VK_SUCCESS;
    }

    @Override
    public int formatFeatures(int vkFormat) {
        return formatFeatures.applyAsInt(vkFormat);
    }

    @Override
    public ImageAllocator.Limits imageLimits(int format, int type, int usage, int flags) {
        return supportedUsage.test(usage) ? new ImageAllocator.Limits(16384, 16384, 2048, 15, 2048) : null;
    }

    @Override
    public int createImage(VkImageCreateInfo info, long[] out) {
        if (createResult != VK10.VK_SUCCESS) return createResult;
        images.add(new Made(info.flags(), info.imageType(), info.extent().width(), info.extent().height(), info.extent().depth(), info.arrayLayers(), info.usage(), info.pNext() != 0L));
        out[0] = ++handles;
        out[1] = ++handles;
        return VK10.VK_SUCCESS;
    }

    @Override
    public void destroyImage(long image, long allocation) {
        destroyed++;
    }

    @Override
    public int createView(VkImageViewCreateInfo info, LongBuffer out) {
        viewUsages.add(info.pNext() == 0L ? 0 : VkImageViewUsageCreateInfo.create(info.pNext()).usage());
        liveViews++;
        out.put(0, ++handles);
        return VK10.VK_SUCCESS;
    }

    @Override
    public void destroyView(long view) {
        liveViews--;
    }
}
