package com.gtnewhorizons.angelica.vulkan.debug;

import com.gtnewhorizons.angelica.vulkan.frame.CommandRecorder;
import org.jetbrains.annotations.Nullable;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.vulkan.EXTDebugUtils;
import org.lwjgl.vulkan.VkCommandBuffer;
import org.lwjgl.vulkan.VkDebugUtilsLabelEXT;

import java.util.ArrayList;

public final class DebugGroups implements CommandRecorder.Groups {

    private final ArrayList<String> stack = new ArrayList<>();
    private @Nullable VkCommandBuffer open;

    public DebugGroups(CommandRecorder commands) {
        commands.groups(this);
    }

    public void push(String name) {
        stack.add(name);
        if (open != null) begin(open, name);
    }

    public void pop() {
        if (stack.isEmpty()) return;
        stack.removeLast();
        if (open != null) EXTDebugUtils.vkCmdEndDebugUtilsLabelEXT(open);
    }

    @Override
    public void began(VkCommandBuffer cmd) {
        open = cmd;
        for (int i = 0; i < stack.size(); i++) {
            begin(cmd, stack.get(i));
        }
    }

    @Override
    public void ending() {
        for (int i = 0; i < stack.size(); i++) {
            EXTDebugUtils.vkCmdEndDebugUtilsLabelEXT(open);
        }
        open = null;
    }

    @Override
    public void abandoned() {
        open = null;
    }

    private static void begin(VkCommandBuffer cmd, String name) {
        try (MemoryStack stack = MemoryStack.stackPush()) {
            EXTDebugUtils.vkCmdBeginDebugUtilsLabelEXT(cmd, label(stack, name));
        }
    }

    public static void insert(VkCommandBuffer cmd, String name) {
        try (MemoryStack stack = MemoryStack.stackPush()) {
            EXTDebugUtils.vkCmdInsertDebugUtilsLabelEXT(cmd, label(stack, name));
        }
    }

    private static VkDebugUtilsLabelEXT label(MemoryStack stack, String name) {
        return VkDebugUtilsLabelEXT.calloc(stack).sType$Default().pLabelName(stack.UTF8(name));
    }
}
