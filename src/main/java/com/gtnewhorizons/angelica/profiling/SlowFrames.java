package com.gtnewhorizons.angelica.profiling;

import com.gtnewhorizons.angelica.glsm.DrawState;
import com.gtnewhorizons.angelica.glsm.GLStateManager;
import com.gtnewhorizons.angelica.glsm.RenderSystem;
import com.gtnewhorizons.angelica.glsm.profiling.SlowFrameLog;
import com.gtnewhorizons.angelica.proxy.ClientProxy;
import net.coderbot.iris.Iris;
import net.coderbot.iris.pipeline.DeferredWorldRenderingPipeline;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiDownloadTerrain;
import net.minecraft.client.gui.GuiScreenWorking;
import net.minecraft.client.renderer.texture.ITextureObject;
import net.minecraft.client.renderer.texture.SimpleTexture;
import net.minecraft.client.renderer.texture.TextureMap;
import net.minecraft.util.ResourceLocation;
import org.lwjgl.opengl.Display;

import java.util.List;
import java.util.Set;

public final class SlowFrames {

    private SlowFrames() {}

    public static void install() {
        SlowFrameLog.install(() -> !Display.isCreated() || Display.isActive() && Display.isVisible(),
            () -> GLStateManager.hasSwapchainBackpressure() ? 0 : ClientProxy.options().performance.cpuRenderAheadLimit,
            RenderSystem.requiresEarlyDraws(), SlowFrames::saveReplayable);
    }

    public static void shutdown() {
        SlowFrameLog.recordDraws(false);
        SlowDraws.finishWrites();
    }

    private static void saveReplayable(List<DrawState> states) {
        if (!(Iris.getPipelineManager().getPipelineNullable() instanceof DeferredWorldRenderingPipeline pipeline)) return;
        final Set<String> programs = pipeline.getReplayablePrograms().keySet();
        final List<DrawState> replayable = states.stream().filter(state -> programs.contains(state.program())).toList();
        if (!replayable.isEmpty()) SlowDraws.save(Iris.getCurrentPackName(), replayable);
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
