package com.gtnewhorizons.angelica.vulkan.present;

import com.gtnewhorizons.angelica.glsm.backend.VSyncMode;
import org.lwjgl.vulkan.KHRSurface;

import java.util.function.IntPredicate;

public final class PresentModes {

    private PresentModes() {}

    private static int preferred(VSyncMode mode) {
        return switch (mode) {
            case ON -> KHRSurface.VK_PRESENT_MODE_FIFO_KHR;
            case OFF -> KHRSurface.VK_PRESENT_MODE_IMMEDIATE_KHR;
            case MAILBOX -> KHRSurface.VK_PRESENT_MODE_MAILBOX_KHR;
        };
    }

    public static boolean supports(VSyncMode mode, IntPredicate offered) {
        return offered.test(preferred(mode));
    }

    public static int choose(VSyncMode mode, IntPredicate offered) {
        return supports(mode, offered) ? preferred(mode) : KHRSurface.VK_PRESENT_MODE_FIFO_KHR;
    }

    public static VSyncMode effective(VSyncMode wanted, IntPredicate offered) {
        return supports(wanted, offered) ? wanted : VSyncMode.ON;
    }
}
