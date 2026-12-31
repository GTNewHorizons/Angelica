package com.gtnewhorizons.angelica.vulkan.gl;

import com.gtnewhorizons.angelica.glsm.GLStateManager;
import com.gtnewhorizons.angelica.vulkan.device.VulkanException;
import com.gtnewhorizons.angelica.vulkan.frame.CommandRecorder;
import com.gtnewhorizons.angelica.vulkan.frame.Recorder;
import com.gtnewhorizons.angelica.vulkan.gl.TextureObject.Level;
import com.gtnewhorizons.angelica.vulkan.resource.BlitRect;
import com.gtnewhorizons.angelica.vulkan.resource.FormatInfo;
import com.gtnewhorizons.angelica.vulkan.resource.ImageUploader;
import com.gtnewhorizons.angelica.vulkan.resource.ImageVersion;
import com.gtnewhorizons.angelica.vulkan.sync.ImageUse;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL12;
import org.lwjgl.opengl.GL13;
import org.lwjgl.opengl.GL30;
import org.lwjgl.opengl.GL40;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.vulkan.VK10;
import org.lwjgl.vulkan.VkCommandBuffer;
import org.lwjgl.vulkan.VkImageBlit;
import org.lwjgl.vulkan.VkOffset3D;

final class Mipmaps {

    private final VulkanSession session;
    private final RecorderState r;
    private final Recorder recorder;
    private final BlitRect rect = new BlitRect();

    Mipmaps(VulkanSession session, RecorderState r) {
        this.session = session;
        this.r = r;
        recorder = r.recorder;
    }

    void generateMipmap(int target) {
        if (hasMipmaps(target)) generate(session.textures.bound(GLStateManager.ctx(), target));
        else GlErrors.record(GL11.GL_INVALID_ENUM);
    }

    void generateTextureMipmap(int texture) {
        final TextureObject t = session.textures.get(texture);
        if (t == null) {
            GlErrors.record(GL11.GL_INVALID_OPERATION);
        } else if (!hasMipmaps(t.target)) {
            GlErrors.record(GL11.GL_INVALID_ENUM);
        } else {
            generate(t);
        }
    }

    private static boolean hasMipmaps(int target) {
        return switch (target) {
            case GL11.GL_TEXTURE_1D, GL11.GL_TEXTURE_2D, GL12.GL_TEXTURE_3D, GL13.GL_TEXTURE_CUBE_MAP, GL30.GL_TEXTURE_1D_ARRAY, GL30.GL_TEXTURE_2D_ARRAY, GL40.GL_TEXTURE_CUBE_MAP_ARRAY -> true;
            default -> false;
        };
    }

    private void generate(TextureObject t) {
        final int base = t.baseLevel;
        if (base >= t.maxLevel) return;
        final Level first = t.level(0, base);
        if (first == null || !facesAgree(t, first, base) || !canFilter(first)) {
            GlErrors.record(GL11.GL_INVALID_OPERATION);
            return;
        }
        if (first.isEmpty()) return;
        try {
            final int last = r.textureUploads.defineMipmaps(t);
            boolean done = last <= base;
            while (!done) {
                done = fill(t, base, last);
            }
        } catch (VulkanException e) {
            GlErrors.reportOutOfMemory(e);
        }
    }

    private static boolean facesAgree(TextureObject t, Level first, int base) {
        if (t.faces() > 1 && first.isEmpty()) return false;
        for (int face = 1; face < t.faces(); face++) {
            final Level l = t.level(face, base);
            if (l == null || l.width() != first.width() || l.height() != first.height() || l.internalFormat() != first.internalFormat()) return false;
        }
        return true;
    }

    private static boolean canFilter(Level l) {
        final int base = TextureChecks.baseFormat(l.internalFormat());
        return base != GL30.GL_DEPTH_STENCIL && base != GL11.GL_STENCIL_INDEX && !l.format().isInteger();
    }

    private boolean fill(TextureObject t, int base, int last) {
        final Level l = t.level(0, base);
        final ImageVersion image = t.chainImage();
        if (l == null || image == null || l.image() != image || last >= image.levels()) return true;
        final FormatInfo format = image.format();
        final boolean blits = format.isColor() && format.blittable() && format.filterable() && !ImageBlits.misreadsSlices(image, base, last);
        final int feature = format.attachmentFeature();
        if (!blits && (format.features() & feature) == 0) {
            if (r.textureUploads.require(t, feature)) return false;
            if (t.stillRequires(format, feature)) return true;
        }
        session.recorders.awaitWriters(recorder, image);
        return blits ? blit(image, base, last) : draw(image, base, last);
    }

    boolean blit(ImageVersion image, int base, int last) {
        if (!recorder.uses().write(image)) return false;
        recorder.worked(last - base);
        final CommandRecorder commands = recorder.commands();
        commands.require(image.image(), image.levelRange(base), ImageUse.TRANSFER_SRC);
        for (int level = base + 1; level <= last; level++) {
            commands.discard(image.image(), image.levelRange(level), ImageUse.TRANSFER_DST);
        }
        try (MemoryStack stack = MemoryStack.stackPush()) {
            final long region = stack.nmalloc(VkImageBlit.ALIGNOF, VkImageBlit.SIZEOF);
            for (int level = base + 1; level <= last; level++) {
                if (level > base + 1) commands.require(image.image(), image.levelRange(level - 1), ImageUse.TRANSFER_SRC);
                final VkCommandBuffer cmd = commands.outsideRendering();
                whole(region + VkImageBlit.SRCSUBRESOURCE, region + VkImageBlit.SRCOFFSETS, image, level - 1);
                whole(region + VkImageBlit.DSTSUBRESOURCE, region + VkImageBlit.DSTOFFSETS, image, level);
                VK10.nvkCmdBlitImage(cmd, image.handle(), ImageUse.TRANSFER_SRC.layout(), image.handle(), ImageUse.TRANSFER_DST.layout(), 1, region, VK10.VK_FILTER_LINEAR);
            }
        }
        return true;
    }

    private static void whole(long subresource, long offsets, ImageVersion image, int level) {
        ImageUploader.layers(subresource, VK10.VK_IMAGE_ASPECT_COLOR_BIT, level, 0, image.layers());
        ImageUploader.offset(offsets, 0, 0, 0);
        ImageUploader.offset(offsets + VkOffset3D.SIZEOF, image.levelWidth(level), image.levelHeight(level), image.levelDepth(level));
    }

    private boolean draw(ImageVersion image, int base, int last) {
        final ImageBlits blits = r.blits.images;
        final int vkFormat = image.format().vkFormat();
        final boolean volume = image.glTarget() == GL12.GL_TEXTURE_3D;
        for (int level = base + 1; level <= last; level++) {
            final int width = image.levelWidth(level - 1);
            final int height = image.levelHeight(level - 1);
            final int toWidth = image.levelWidth(level);
            final int toHeight = image.levelHeight(level);
            rect.set(0, 0, width, height, 0, 0, toWidth, toHeight, width, height, toWidth, toHeight, false, 0, 0, 0, 0);
            final int slices = image.levelDepth(level);
            final float step = (float) image.levelDepth(level - 1) / slices;
            for (int i = 0, count = volume ? slices : image.layers(); i < count; i++) {
                final Surface from = blits.surface(image, level - 1, volume ? 0 : i, vkFormat);
                if (!blits.drawLevel(from, blits.surface(image, level, i, vkFormat), rect, (i + 0.5f) * step)) return false;
            }
        }
        return true;
    }
}
