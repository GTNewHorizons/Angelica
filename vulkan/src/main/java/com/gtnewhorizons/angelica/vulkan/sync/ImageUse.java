package com.gtnewhorizons.angelica.vulkan.sync;

import lombok.Getter;
import lombok.experimental.Accessors;
import org.lwjgl.vulkan.KHRSwapchain;
import org.lwjgl.vulkan.VK10;
import org.lwjgl.vulkan.VK13;

import java.util.Arrays;

@Accessors(fluent = true)
public final class ImageUse {

    private static volatile ImageUse[] interned = new ImageUse[0];

    public static final long GRAPHICS_SHADER_STAGES = VK13.VK_PIPELINE_STAGE_2_PRE_RASTERIZATION_SHADERS_BIT | VK13.VK_PIPELINE_STAGE_2_FRAGMENT_SHADER_BIT;

    private static final long PRE_RASTERIZATION_STAGES = VK13.VK_PIPELINE_STAGE_2_VERTEX_SHADER_BIT | VK13.VK_PIPELINE_STAGE_2_GEOMETRY_SHADER_BIT;
    private static final long TRANSFER_STAGES = VK13.VK_PIPELINE_STAGE_2_COPY_BIT | VK13.VK_PIPELINE_STAGE_2_BLIT_BIT | VK13.VK_PIPELINE_STAGE_2_RESOLVE_BIT | VK13.VK_PIPELINE_STAGE_2_CLEAR_BIT;
    private static final long STAGE_GROUPS = VK13.VK_PIPELINE_STAGE_2_ALL_COMMANDS_BIT | VK13.VK_PIPELINE_STAGE_2_PRE_RASTERIZATION_SHADERS_BIT | VK13.VK_PIPELINE_STAGE_2_ALL_TRANSFER_BIT;

    static final long WRITE_ACCESS = VK13.VK_ACCESS_2_SHADER_WRITE_BIT | VK13.VK_ACCESS_2_SHADER_STORAGE_WRITE_BIT | VK13.VK_ACCESS_2_COLOR_ATTACHMENT_WRITE_BIT
        | VK13.VK_ACCESS_2_DEPTH_STENCIL_ATTACHMENT_WRITE_BIT | VK13.VK_ACCESS_2_TRANSFER_WRITE_BIT | VK13.VK_ACCESS_2_HOST_WRITE_BIT | VK13.VK_ACCESS_2_MEMORY_WRITE_BIT;

    public static final ImageUse UNDEFINED = of(VK10.VK_IMAGE_LAYOUT_UNDEFINED, VK13.VK_PIPELINE_STAGE_2_NONE, VK13.VK_ACCESS_2_NONE);

    public static final ImageUse COLOR_ATTACHMENT = of(VK10.VK_IMAGE_LAYOUT_COLOR_ATTACHMENT_OPTIMAL, VK13.VK_PIPELINE_STAGE_2_COLOR_ATTACHMENT_OUTPUT_BIT, VK13.VK_ACCESS_2_COLOR_ATTACHMENT_READ_BIT | VK13.VK_ACCESS_2_COLOR_ATTACHMENT_WRITE_BIT);

    public static final ImageUse DEPTH_STENCIL_ATTACHMENT = of(VK10.VK_IMAGE_LAYOUT_DEPTH_STENCIL_ATTACHMENT_OPTIMAL,
        VK13.VK_PIPELINE_STAGE_2_EARLY_FRAGMENT_TESTS_BIT | VK13.VK_PIPELINE_STAGE_2_LATE_FRAGMENT_TESTS_BIT,
        VK13.VK_ACCESS_2_DEPTH_STENCIL_ATTACHMENT_READ_BIT | VK13.VK_ACCESS_2_DEPTH_STENCIL_ATTACHMENT_WRITE_BIT);

    public static final ImageUse COLOR_ATTACHMENT_FEEDBACK = of(VK10.VK_IMAGE_LAYOUT_GENERAL,
        VK13.VK_PIPELINE_STAGE_2_COLOR_ATTACHMENT_OUTPUT_BIT | VK13.VK_PIPELINE_STAGE_2_FRAGMENT_SHADER_BIT,
        VK13.VK_ACCESS_2_COLOR_ATTACHMENT_READ_BIT | VK13.VK_ACCESS_2_COLOR_ATTACHMENT_WRITE_BIT | VK13.VK_ACCESS_2_SHADER_SAMPLED_READ_BIT);

    public static final ImageUse DEPTH_STENCIL_READ_ONLY = of(VK10.VK_IMAGE_LAYOUT_DEPTH_STENCIL_READ_ONLY_OPTIMAL,
        VK13.VK_PIPELINE_STAGE_2_EARLY_FRAGMENT_TESTS_BIT | VK13.VK_PIPELINE_STAGE_2_LATE_FRAGMENT_TESTS_BIT | VK13.VK_PIPELINE_STAGE_2_FRAGMENT_SHADER_BIT,
        VK13.VK_ACCESS_2_DEPTH_STENCIL_ATTACHMENT_READ_BIT | VK13.VK_ACCESS_2_SHADER_SAMPLED_READ_BIT);

    public static final ImageUse DEPTH_STENCIL_FEEDBACK = of(VK10.VK_IMAGE_LAYOUT_GENERAL,
        VK13.VK_PIPELINE_STAGE_2_EARLY_FRAGMENT_TESTS_BIT | VK13.VK_PIPELINE_STAGE_2_LATE_FRAGMENT_TESTS_BIT | VK13.VK_PIPELINE_STAGE_2_FRAGMENT_SHADER_BIT,
        VK13.VK_ACCESS_2_DEPTH_STENCIL_ATTACHMENT_READ_BIT | VK13.VK_ACCESS_2_DEPTH_STENCIL_ATTACHMENT_WRITE_BIT | VK13.VK_ACCESS_2_SHADER_SAMPLED_READ_BIT);

    public static final ImageUse TRANSFER_SRC = of(VK10.VK_IMAGE_LAYOUT_TRANSFER_SRC_OPTIMAL, VK13.VK_PIPELINE_STAGE_2_ALL_TRANSFER_BIT, VK13.VK_ACCESS_2_TRANSFER_READ_BIT);

    public static final ImageUse TRANSFER_DST = of(VK10.VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL, VK13.VK_PIPELINE_STAGE_2_ALL_TRANSFER_BIT, VK13.VK_ACCESS_2_TRANSFER_WRITE_BIT);

    public static final ImageUse SAMPLED = of(VK13.VK_IMAGE_LAYOUT_READ_ONLY_OPTIMAL, VK13.VK_PIPELINE_STAGE_2_ALL_COMMANDS_BIT, VK13.VK_ACCESS_2_SHADER_SAMPLED_READ_BIT);

    public static final ImageUse SWAPCHAIN_ACQUIRED = of(VK10.VK_IMAGE_LAYOUT_UNDEFINED, VK13.VK_PIPELINE_STAGE_2_BLIT_BIT, VK13.VK_ACCESS_2_NONE);
    public static final ImageUse SWAPCHAIN_BLIT_DST = of(VK10.VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL, VK13.VK_PIPELINE_STAGE_2_BLIT_BIT, VK13.VK_ACCESS_2_TRANSFER_WRITE_BIT);
    public static final ImageUse SWAPCHAIN_PRESENT = of(KHRSwapchain.VK_IMAGE_LAYOUT_PRESENT_SRC_KHR, VK13.VK_PIPELINE_STAGE_2_NONE, VK13.VK_ACCESS_2_NONE);

    @Getter private final int layout;
    @Getter private final long stages;
    @Getter private final long access;
    private final long reachStages;
    private final long reachAccess;
    private ImageUse undefined;
    private ImageUse unaccessed;

    private ImageUse(int layout, long stages, long access) {
        this.layout = layout;
        this.stages = stages;
        this.access = access;
        this.reachStages = reachStages(stages);
        this.reachAccess = reachAccess(access);
    }

    static long reachStages(long stages) {
        long reach = stages & ~STAGE_GROUPS;
        if ((stages & VK13.VK_PIPELINE_STAGE_2_ALL_COMMANDS_BIT) != 0L) reach |= ~VK13.VK_PIPELINE_STAGE_2_HOST_BIT;
        if ((stages & VK13.VK_PIPELINE_STAGE_2_PRE_RASTERIZATION_SHADERS_BIT) != 0L) reach |= PRE_RASTERIZATION_STAGES;
        if ((stages & VK13.VK_PIPELINE_STAGE_2_ALL_TRANSFER_BIT) != 0L) reach |= TRANSFER_STAGES;
        return reach;
    }

    static long reachAccess(long access) {
        long reach = access;
        if ((access & VK13.VK_ACCESS_2_MEMORY_READ_BIT) != 0L) reach |= ~WRITE_ACCESS;
        if ((access & VK13.VK_ACCESS_2_MEMORY_WRITE_BIT) != 0L) reach |= WRITE_ACCESS;
        return reach;
    }

    public static ImageUse of(int layout, long stages, long access) {
        final ImageUse use = find(interned, layout, stages, access);
        return use != null ? use : intern(layout, stages, access);
    }

    private static synchronized ImageUse intern(int layout, long stages, long access) {
        final ImageUse[] all = interned;
        ImageUse use = find(all, layout, stages, access);
        if (use == null) {
            use = new ImageUse(layout, stages, access);
            final ImageUse[] grown = Arrays.copyOf(all, all.length + 1);
            grown[all.length] = use;
            interned = grown;
        }
        return use;
    }

    private static ImageUse find(ImageUse[] all, int layout, long stages, long access) {
        for (ImageUse use : all) {
            if (use.layout == layout && use.stages == stages && use.access == access) return use;
        }
        return null;
    }

    public static ImageUse storage(long stages, boolean read, boolean write, boolean sampled) {
        long access = 0L;
        if (read || !write) access |= VK13.VK_ACCESS_2_SHADER_STORAGE_READ_BIT;
        if (write) access |= VK13.VK_ACCESS_2_SHADER_STORAGE_WRITE_BIT;
        if (sampled) access |= VK13.VK_ACCESS_2_SHADER_SAMPLED_READ_BIT;
        return of(VK10.VK_IMAGE_LAYOUT_GENERAL, stages, access);
    }

    public ImageUse unaccessed() {
        ImageUse use = unaccessed;
        if (use == null) unaccessed = use = of(layout, stages, VK13.VK_ACCESS_2_NONE);
        return use;
    }

    public ImageUse undefined() {
        ImageUse use = undefined;
        if (use == null) undefined = use = of(VK10.VK_IMAGE_LAYOUT_UNDEFINED, stages, access);
        return use;
    }

    public ImageUse withLayout(int newLayout) {
        return newLayout == layout ? this : of(newLayout, stages, access);
    }

    public ImageUse plus(ImageUse other) {
        return covers(other) ? this : of(layout, stages | other.stages, access | other.access);
    }

    public boolean covers(ImageUse other) {
        return coversStages(other) && (other.reachAccess & ~reachAccess) == 0L;
    }

    public boolean coversStages(ImageUse other) {
        return (other.reachStages & ~reachStages) == 0L;
    }

    public boolean writes() {
        return (access & WRITE_ACCESS) != 0;
    }

    public static boolean needsBarrier(ImageUse before, ImageUse after) {
        return before.layout != after.layout || before.writes() || after.writes() || !before.covers(after);
    }

    @Override
    public String toString() {
        return "ImageUse[layout=" + layout + ", stages=0x" + Long.toHexString(stages) + ", access=0x" + Long.toHexString(access) + "]";
    }
}
