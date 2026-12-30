package com.gtnewhorizons.angelica.vulkan.resource;

import com.gtnewhorizons.angelica.gpu.texture.PixelCodec;
import com.gtnewhorizons.angelica.gpu.texture.TexelLayout;
import it.unimi.dsi.fastutil.ints.Int2IntMap;
import it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap;
import org.jetbrains.annotations.Nullable;
import org.lwjgl.opengl.GL30;
import org.lwjgl.util.spvc.Spvc;
import org.lwjgl.vulkan.VK10;
import org.lwjgl.vulkan.VkPhysicalDevice;

import java.util.function.IntUnaryOperator;

public final class TexelFormats {

    public record Texel(int vkFormat, TexelLayout layout, boolean sampled, boolean storage) {

        public int bytes() {
            return layout.texelBytes();
        }

        public int sampledType() {
            return switch (layout.kind()) {
                case PixelCodec.K_UINT -> Spvc.SPVC_BASETYPE_UINT32;
                case PixelCodec.K_SINT -> Spvc.SPVC_BASETYPE_INT32;
                default -> Spvc.SPVC_BASETYPE_FP32;
            };
        }
    }

    private final Int2ObjectOpenHashMap<Texel> formats = new Int2ObjectOpenHashMap<>();
    private final boolean oneUsageViews;

    public static TexelFormats of(VkPhysicalDevice device, FormatTable table, boolean oneUsageViews) {
        return new TexelFormats(table, oneUsageViews, format -> FormatTable.bufferFeatures(device, format));
    }

    public TexelFormats(FormatTable table, boolean oneUsageViews, IntUnaryOperator bufferFeatures) {
        this.oneUsageViews = oneUsageViews;
        for (Int2IntMap.Entry format : table.bitExactFormats().int2IntEntrySet()) {
            add(bufferFeatures, format.getIntKey(), format.getIntValue());
        }
        add(bufferFeatures, GL30.GL_RGB32F, VK10.VK_FORMAT_R32G32B32_SFLOAT);
        add(bufferFeatures, GL30.GL_RGB32I, VK10.VK_FORMAT_R32G32B32_SINT);
        add(bufferFeatures, GL30.GL_RGB32UI, VK10.VK_FORMAT_R32G32B32_UINT);
    }

    private void add(IntUnaryOperator features, int gl, int vk) {
        final int has = features.applyAsInt(vk);
        boolean sampled = (has & VK10.VK_FORMAT_FEATURE_UNIFORM_TEXEL_BUFFER_BIT) != 0;
        boolean storage = (has & VK10.VK_FORMAT_FEATURE_STORAGE_TEXEL_BUFFER_BIT) != 0;
        if (!oneUsageViews) sampled = storage = sampled && storage;
        formats.put(gl, new Texel(vk, TexelLayout.ofSized(gl), sampled, storage));
    }

    public @Nullable Texel buffer(int glInternalFormat) {
        return TexelLayout.ofTexelBuffer(glInternalFormat) == null ? null : formats.get(glInternalFormat);
    }

    public @Nullable Texel image(int glInternalFormat) {
        return formats.get(glInternalFormat);
    }
}
