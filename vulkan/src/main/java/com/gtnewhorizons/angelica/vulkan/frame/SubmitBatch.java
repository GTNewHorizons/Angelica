package com.gtnewhorizons.angelica.vulkan.frame;

import com.gtnewhorizons.angelica.vulkan.sync.CommandBufferLayouts;
import com.gtnewhorizons.angelica.vulkan.sync.TrackedImage;
import org.lwjgl.vulkan.VkCommandBuffer;

final class SubmitBatch {

    private VkCommandBuffer uploads;
    private CommandBufferLayouts uploadLayouts;
    private VkCommandBuffer commands;
    private CommandBufferLayouts commandLayouts;

    void setUploads(VkCommandBuffer cmd, CommandBufferLayouts layouts) {
        uploads = cmd;
        uploadLayouts = layouts;
    }

    void setCommands(VkCommandBuffer cmd, CommandBufferLayouts layouts) {
        commands = cmd;
        commandLayouts = layouts;
    }

    int count() {
        return (uploads == null ? 0 : 1) + (commands == null ? 0 : 1);
    }

    VkCommandBuffer commands(int i) {
        return i == 0 && uploads != null ? uploads : commands;
    }

    CommandBufferLayouts layouts(int i) {
        return i == 0 && uploads != null ? uploadLayouts : commandLayouts;
    }

    boolean uses(TrackedImage image) {
        for (int i = 0, count = count(); i < count; i++) {
            if (layouts(i).contains(image)) return true;
        }
        return false;
    }

    boolean isEmpty() {
        return count() == 0;
    }

    void clear() {
        if (uploads != null) uploadLayouts.clear();
        if (commands != null) commandLayouts.clear();
        uploads = null;
        commands = null;
    }
}
