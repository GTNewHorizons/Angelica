package com.gtnewhorizons.angelica.commands;

import net.coderbot.iris.Iris;
import net.coderbot.iris.pipeline.DeferredWorldRenderingPipeline;
import net.coderbot.iris.uniforms.custom.CustomUniforms;
import net.minecraft.client.Minecraft;
import net.minecraft.util.ChatComponentText;
import net.minecraft.util.EnumChatFormatting;
import org.jetbrains.annotations.Nullable;

import java.util.List;
import java.util.Objects;

public final class UniformReadout {
    private static @Nullable List<String> watched;
    private static String[] lastValues;

    private UniformReadout() {
    }

    static @Nullable CustomUniforms current() {
        return Iris.getPipelineManager().getPipelineNullable() instanceof DeferredWorldRenderingPipeline pipeline ? pipeline.getCustomUniforms() : null;
    }

    static String describe(String name, @Nullable String value) {
        return value == null ? name + ": not a uniform of this pack" : name + " = " + value;
    }

    static void watch(@Nullable List<String> names) {
        watched = names;
        lastValues = names == null ? null : new String[names.size()];
    }

    public static void onClientTick(Minecraft mc) {
        final List<String> names = watched;
        if (names == null || mc.thePlayer == null) return;
        final CustomUniforms uniforms = current();
        if (uniforms == null) return;
        for (int i = 0; i < names.size(); i++) {
            final String value = uniforms.valueOf(names.get(i));
            if (Objects.equals(value, lastValues[i])) continue;
            lastValues[i] = value;
            final String line = describe(names.get(i), value);
            Iris.logger.info("Uniform watch: {}", line);
            mc.thePlayer.addChatMessage(new ChatComponentText(EnumChatFormatting.AQUA + "[Angelica] " + EnumChatFormatting.WHITE + line));
        }
    }
}
