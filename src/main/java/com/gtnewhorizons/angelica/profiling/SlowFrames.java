package com.gtnewhorizons.angelica.profiling;

import com.gtnewhorizons.angelica.glsm.profiling.SlowFrameLog;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiDownloadTerrain;
import net.minecraft.client.gui.GuiScreenWorking;
import net.minecraft.client.renderer.texture.ITextureObject;
import net.minecraft.client.renderer.texture.SimpleTexture;
import net.minecraft.client.renderer.texture.TextureMap;
import net.minecraft.util.ResourceLocation;
import org.lwjgl.opengl.Display;

public final class SlowFrames {

    private SlowFrames() {}

    public static void install() {
        SlowFrameLog.install(() -> !Display.isCreated() || Display.isActive() && Display.isVisible());
    }

    public static void loopStart(Minecraft mc) {
        if (!SlowFrameLog.isActive()) return;
        final boolean blocked = mc.isGamePaused() || mc.currentScreen instanceof GuiDownloadTerrain || mc.currentScreen instanceof GuiScreenWorking;
        SlowFrameLog.onLoopStart(mc.theWorld == null ? 0 : System.identityHashCode(mc.theWorld), blocked);
    }

    // Skins, downloads and dynamic textures can identify a player or a world.
    public static Object textureName(ResourceLocation location, ITextureObject texture) {
        final boolean asset = (texture.getClass() == SimpleTexture.class || texture instanceof TextureMap) && !location.getResourcePath().startsWith("skins/");
        return asset ? location : texture.getClass();
    }
}
