package com.gtnewhorizons.angelica.profiling;

import com.gtnewhorizons.angelica.glsm.RenderSystem;
import com.gtnewhorizons.angelica.glsm.profiling.SlowFrameLog;
import com.gtnewhorizons.angelica.glsm.testutil.Reflect;
import net.minecraft.client.renderer.texture.SimpleTexture;
import net.minecraft.util.ResourceLocation;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.junit.jupiter.api.Assertions.assertEquals;

class SlowFramesTest {

    @AfterEach
    void tearDown() {
        Reflect.setStatic(SlowFrameLog.class, "active", null);
        Reflect.setStatic(RenderSystem.class, "requiresEarlyDraws", false);
    }

    @ParameterizedTest
    @ValueSource(booleans = { true, false })
    void everyDrawIsSavedOnlyOnADriverThatRequiresEarlyDraws(boolean requiresEarlyDraws) {
        Reflect.setStatic(RenderSystem.class, "requiresEarlyDraws", requiresEarlyDraws);
        SlowFrames.install();
        final boolean everyDraw = Reflect.get(Reflect.getStatic(SlowFrameLog.class, "active"), "everyDraw");
        assertEquals(requiresEarlyDraws, everyDraw);
    }

    @Test
    void onlyGameAssetsAreNamed() {
        final ResourceLocation asset = new ResourceLocation("thaumcraft", "textures/misc/nodes.png");
        final ResourceLocation skin = new ResourceLocation("minecraft", "skins/SomePlayer");
        final SimpleTexture downloaded = new SimpleTexture(asset) {};
        assertEquals(asset, SlowFrames.textureName(asset, new SimpleTexture(asset)));
        assertEquals(SimpleTexture.class, SlowFrames.textureName(skin, new SimpleTexture(skin)));
        assertEquals(downloaded.getClass(), SlowFrames.textureName(asset, downloaded));
    }
}
