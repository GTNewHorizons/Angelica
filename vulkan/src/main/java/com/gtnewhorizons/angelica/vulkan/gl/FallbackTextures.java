package com.gtnewhorizons.angelica.vulkan.gl;

import com.gtnewhorizons.angelica.vulkan.frame.CommandRecorder;
import com.gtnewhorizons.angelica.vulkan.frame.Recorder;
import com.gtnewhorizons.angelica.vulkan.frame.Recorders;
import com.gtnewhorizons.angelica.vulkan.resource.FormatInfo;
import com.gtnewhorizons.angelica.vulkan.resource.FormatTable;
import com.gtnewhorizons.angelica.vulkan.resource.GlToVk;
import com.gtnewhorizons.angelica.vulkan.resource.ImageAllocator;
import com.gtnewhorizons.angelica.vulkan.resource.ImageFailure;
import com.gtnewhorizons.angelica.vulkan.resource.ImageResult;
import com.gtnewhorizons.angelica.vulkan.resource.ImageVersion;
import com.gtnewhorizons.angelica.vulkan.resource.SamplerCache;
import com.gtnewhorizons.angelica.vulkan.resource.SamplerMapping;
import com.gtnewhorizons.angelica.vulkan.resource.SamplerState;
import com.gtnewhorizons.angelica.vulkan.resource.Swizzle;
import com.gtnewhorizons.angelica.vulkan.shader.StageLayout.ImageType;
import com.gtnewhorizons.angelica.vulkan.sync.ImageUse;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL12;
import org.lwjgl.opengl.GL13;
import org.lwjgl.opengl.GL30;
import org.lwjgl.opengl.GL40;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.util.spvc.Spvc;
import org.lwjgl.vulkan.VK10;
import org.lwjgl.vulkan.VkClearColorValue;
import org.lwjgl.vulkan.VkClearDepthStencilValue;
import org.lwjgl.vulkan.VkImageSubresourceRange;

import java.util.ArrayList;
import java.util.List;

public final class FallbackTextures {

    public enum Sampled {
        FLOAT, INT, UINT, SHADOW;

        public static Sampled of(int spvcBaseType, boolean depth) {
            if (depth) return SHADOW;
            return switch (spvcBaseType) {
                case Spvc.SPVC_BASETYPE_INT32 -> INT;
                case Spvc.SPVC_BASETYPE_UINT32 -> UINT;
                case Spvc.SPVC_BASETYPE_FP32 -> FLOAT;
                default -> throw new UnsupportedOperationException("Sampler of SPIRV-Cross base type " + spvcBaseType);
            };
        }
    }

    public record Fallback(ImageVersion image, long view, long sampler) {}

    private static final int TARGETS = 7;

    private final ImageAllocator images;
    private final Fallback[] fallbacks = new Fallback[TARGETS * Sampled.values().length];
    private final List<ImageVersion> owned = new ArrayList<>();
    private final long sampler;
    private final long compareSampler;

    public FallbackTextures(ImageAllocator images, FormatTable formats, Recorders recorders, SamplerMapping mapping, SamplerCache samplers) {
        this.images = images;
        boolean complete = false;
        try {
            final FormatInfo rgba = formats.resolve(GL11.GL_RGBA8);
            final FormatInfo depth = formats.resolve(GL30.GL_DEPTH_COMPONENT32F);
            sampler = sampler(mapping, samplers, rgba, VK10.VK_IMAGE_ASPECT_COLOR_BIT);
            compareSampler = sampler(mapping, samplers, depth, VK10.VK_IMAGE_ASPECT_DEPTH_BIT);
            create(rgba, Sampled.FLOAT);
            create(formats.resolve(GL30.GL_RGBA32I), Sampled.INT);
            create(formats.resolve(GL30.GL_RGBA32UI), Sampled.UINT);
            create(depth, Sampled.SHADOW);
            clear(recorders);
            complete = true;
        } finally {
            if (!complete) destroy();
        }
    }

    public boolean has(ImageType type) {
        return fallbacks[slot(type.glTarget(), Sampled.of(type.sampledType(), type.depth()))] != null;
    }

    public Fallback get(int glTarget, Sampled sampled) {
        final Fallback fallback = fallbacks[slot(glTarget, sampled)];
        if (fallback == null) throw new UnsupportedOperationException("The device has no " + sampled + " texture of target 0x" + Integer.toHexString(glTarget));
        return fallback;
    }

    public void destroy() {
        for (int i = 0; i < owned.size(); i++) {
            owned.get(i).destroy();
        }
        owned.clear();
    }

    private static int slot(int glTarget, Sampled sampled) {
        final int target = switch (glTarget) {
            case GL11.GL_TEXTURE_1D -> 0;
            case GL30.GL_TEXTURE_1D_ARRAY -> 1;
            case GL11.GL_TEXTURE_2D -> 2;
            case GL30.GL_TEXTURE_2D_ARRAY -> 3;
            case GL12.GL_TEXTURE_3D -> 4;
            case GL13.GL_TEXTURE_CUBE_MAP -> 5;
            case GL40.GL_TEXTURE_CUBE_MAP_ARRAY -> 6;
            default -> throw new UnsupportedOperationException("No fallback texture for target 0x" + Integer.toHexString(glTarget));
        };
        return sampled.ordinal() * TARGETS + target;
    }

    private static long sampler(SamplerMapping mapping, SamplerCache samplers, FormatInfo format, int aspect) {
        final SamplerState state = new SamplerState();
        state.minFilter = state.magFilter = GL11.GL_NEAREST;
        state.compareFunc = GL11.GL_NEVER;
        final SamplerMapping.Desc desc = new SamplerMapping.Desc();
        mapping.map(state, false, true, GL11.GL_TEXTURE_2D, format, aspect, Swizzle.IDENTITY, desc);
        return samplers.get(desc);
    }

    private void create(FormatInfo format, Sampled sampled) {
        create(format, sampled, GL11.GL_TEXTURE_1D, GL30.GL_TEXTURE_1D_ARRAY);
        create(format, sampled, GL11.GL_TEXTURE_2D, GL30.GL_TEXTURE_2D_ARRAY);
        create(format, sampled, GL13.GL_TEXTURE_CUBE_MAP, GL40.GL_TEXTURE_CUBE_MAP_ARRAY);
        if (sampled != Sampled.SHADOW) create(format, sampled, GL12.GL_TEXTURE_3D);
    }

    private void create(FormatInfo format, Sampled sampled, int... glTargets) {
        final ImageResult result = images.create("fallback " + sampled + " 0x" + Integer.toHexString(glTargets[0]), glTargets[0], format, 1, 1, 1, 1);
        if (result instanceof ImageVersion image) {
            owned.add(image);
            for (int glTarget : glTargets) {
                add(image, glTarget, sampled);
            }
        } else if (result == ImageFailure.OUT_OF_MEMORY || result == ImageFailure.DIMENSIONS) {
            throw new IllegalStateException("fallback texture: " + result);
        }
    }

    private void add(ImageVersion image, int glTarget, Sampled sampled) {
        final int aspect = image.format().isColor() ? VK10.VK_IMAGE_ASPECT_COLOR_BIT : VK10.VK_IMAGE_ASPECT_DEPTH_BIT;
        final long view = image.view(GlToVk.imageViewType(glTarget, true), image.format().vkFormat(), aspect, 0, 1, 0, image.layers(), Swizzle.IDENTITY);
        fallbacks[slot(glTarget, sampled)] = new Fallback(image, view, sampled == Sampled.SHADOW ? compareSampler : sampler);
    }

    private void clear(Recorders recorders) {
        final Recorder recorder = recorders.current();
        final CommandRecorder commands = recorder.commands();
        for (ImageVersion image : owned) {
            commands.discard(image.image(), image.image().whole(), ImageUse.TRANSFER_DST);
        }
        commands.flushBarriers();
        try (MemoryStack stack = MemoryStack.stackPush()) {
            final VkImageSubresourceRange range = VkImageSubresourceRange.calloc(stack).levelCount(1);
            final VkClearColorValue floats = VkClearColorValue.calloc(stack).float32(3, 1.0f);
            final VkClearColorValue integers = VkClearColorValue.calloc(stack).int32(3, 1);
            final VkClearDepthStencilValue zero = VkClearDepthStencilValue.calloc(stack);
            for (ImageVersion image : owned) {
                range.aspectMask(image.image().aspectMask()).layerCount(image.layers());
                if (image.format().isColor()) {
                    VK10.vkCmdClearColorImage(commands.cmd(), image.handle(), VK10.VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL, image.format().isInteger() ? integers : floats, range);
                } else {
                    VK10.vkCmdClearDepthStencilImage(commands.cmd(), image.handle(), VK10.VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL, zero, range);
                }
            }
        }
        for (ImageVersion image : owned) {
            commands.require(image.image(), image.image().whole(), ImageUse.SAMPLED);
        }
        recorders.flush(recorder, "fallback textures");
    }
}
