package com.gtnewhorizons.angelica.profiling;

import net.minecraft.client.renderer.texture.SimpleTexture;
import net.minecraft.util.ResourceLocation;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class SlowFramesTest {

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
