package com.gtnewhorizons.angelica.vulkan.gl;

import com.gtnewhorizons.angelica.vulkan.frame.CommandRecorder;
import com.gtnewhorizons.angelica.vulkan.sync.CommandBufferLayouts;
import com.gtnewhorizons.angelica.vulkan.sync.ImageUse;
import com.gtnewhorizons.angelica.vulkan.sync.ResourceAccessTracker;
import com.gtnewhorizons.angelica.vulkan.sync.SubresourceRange;
import com.gtnewhorizons.angelica.vulkan.sync.TrackedImage;
import org.lwjgl.vulkan.VK10;

import java.util.Arrays;

final class ImageUses {

    private TrackedImage[] images = new TrackedImage[8];
    private SubresourceRange[] ranges = new SubresourceRange[8];
    private ImageUse[] uses = new ImageUse[8];
    private CommandBufferLayouts.Entry[] entries = new CommandBufferLayouts.Entry[8];
    private int count;
    private int stored;
    private boolean general;

    void clear() {
        Arrays.fill(images, 0, count, null);
        Arrays.fill(entries, 0, count, null);
        count = 0;
        stored = 0;
        general = false;
    }

    void add(TrackedImage image, SubresourceRange range, ImageUse use) {
        general |= use.layout() == VK10.VK_IMAGE_LAYOUT_GENERAL;
        ImageUse all = use;
        int same = -1;
        for (int i = 0; i < count; i++) {
            if (images[i] != image || uses[i].layout() != use.layout() || !ranges[i].overlaps(range)) continue;
            uses[i] = uses[i].plus(use);
            all = all.plus(uses[i]);
            if (ranges[i].equals(range)) same = i;
        }
        if (same >= 0) {
            uses[same] = all;
            return;
        }
        if (count == images.length) {
            images = Arrays.copyOf(images, count * 2);
            ranges = Arrays.copyOf(ranges, count * 2);
            uses = Arrays.copyOf(uses, count * 2);
            entries = Arrays.copyOf(entries, count * 2);
        }
        images[count] = image;
        ranges[count] = range;
        uses[count++] = all;
    }

    void storageImagesEnd() {
        stored = count;
    }

    boolean isStorageImage(TrackedImage image, SubresourceRange range) {
        for (int i = 0; i < stored; i++) {
            if (images[i] == image && ranges[i].overlaps(range)) return true;
        }
        return false;
    }

    boolean anyInGeneralLayout() {
        return general;
    }

    boolean fitScope(CommandRecorder commands, long scope) {
        final ResourceAccessTracker storage = commands.storage();
        for (int i = 0; i < count; i++) {
            entries[i] = commands.layout(images[i]);
            if (storage.explicitlyOrdered(images[i], uses[i], scope) || !entries[i].mergeable(ranges[i], uses[i], scope)) return false;
        }
        return true;
    }

    void merge() {
        for (int i = 0; i < count; i++) {
            entries[i].merge(ranges[i], uses[i]);
        }
    }

    void require(CommandRecorder commands) {
        for (int i = 0; i < count; i++) {
            commands.require(images[i], ranges[i], uses[i]);
            entries[i] = commands.layout(images[i]);
        }
    }

    void recorded(CommandRecorder commands, long scope) {
        for (int i = 0; i < count; i++) {
            commands.imageUsed(entries[i], ranges[i], uses[i].writes(), scope);
            if (uses[i].layout() == VK10.VK_IMAGE_LAYOUT_GENERAL) entries[i].merge(ranges[i], uses[i]);
        }
    }
}
