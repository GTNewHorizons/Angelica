package com.gtnewhorizons.angelica.vulkan.frame;

import com.gtnewhorizons.angelica.vulkan.sync.ImageUse;
import com.gtnewhorizons.angelica.vulkan.sync.SubresourceRange;
import com.gtnewhorizons.angelica.vulkan.sync.TrackedImage;
import org.lwjgl.vulkan.VkCommandBuffer;

public interface Commands {

    VkCommandBuffer cmd();

    void require(TrackedImage image, SubresourceRange range, ImageUse use);

    void discard(TrackedImage image, SubresourceRange range, ImageUse use);

    void flushBarriers();
}
