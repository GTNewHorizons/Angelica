package com.gtnewhorizons.angelica.vulkan.gl;

import com.gtnewhorizons.angelica.vulkan.device.VulkanException;
import com.gtnewhorizons.angelica.vulkan.memory.Destroyable;
import com.gtnewhorizons.angelica.vulkan.resource.FormatInfo;
import com.gtnewhorizons.angelica.vulkan.resource.ImageFailure;
import com.gtnewhorizons.angelica.vulkan.resource.ImageResult;
import com.gtnewhorizons.angelica.vulkan.resource.ImageVersion;
import org.jetbrains.annotations.Nullable;
import org.lwjgl.opengl.GL11;
import org.lwjgl.vulkan.VK10;

final class ScratchImage implements Destroyable {

    private static final int FRAMES_KEPT = 120;

    private final VulkanSession session;
    private final String name;
    private @Nullable ImageVersion image;
    private int unusedFrames;

    ScratchImage(VulkanSession session, String name) {
        this.session = session;
        this.name = name;
    }

    ImageVersion get(Surface like) {
        return get(like, like.isLine() ? GL11.GL_TEXTURE_1D : GL11.GL_TEXTURE_2D);
    }

    ImageVersion get(Surface like, int target) {
        unusedFrames = 0;
        final FormatInfo format = like.image.format();
        if (image != null && image.format() == format && image.glTarget() == target && image.width() >= like.width && image.height() >= like.height) return image;
        final boolean grows = image != null && image.format() == format && image.glTarget() == target;
        final int width = grows ? Math.max(image.width(), like.width) : like.width;
        final int height = grows ? Math.max(image.height(), like.height) : like.height;
        retire();
        ImageResult result = session.images.create(name, target, format, width, height, 1, 1);
        if (result == ImageFailure.OUT_OF_MEMORY) {
            session.recorders.finish();
            result = session.images.create(name, target, format, width, height, 1, 1);
        }
        if (result instanceof ImageVersion created) return image = created;
        if (result == ImageFailure.OUT_OF_MEMORY) throw new VulkanException(name, VK10.VK_ERROR_OUT_OF_DEVICE_MEMORY);
        throw new UnsupportedOperationException("The device cannot make a " + name + " like " + like.image + ": " + result);
    }

    void rolled() {
        if (image != null && ++unusedFrames > FRAMES_KEPT) retire();
    }

    private void retire() {
        if (image != null) session.recorders.retire(image, image);
        image = null;
    }

    @Override
    public void destroy() {
        if (image != null) image.destroy();
        image = null;
    }
}
