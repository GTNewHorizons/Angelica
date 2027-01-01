package net.coderbot.iris.texture.pbr.loader;

import net.minecraft.client.resources.IResourceManager;
import net.minecraft.client.resources.data.AnimationFrame;
import net.minecraft.client.resources.data.AnimationMetadataSection;
import net.minecraft.util.ResourceLocation;
import org.junit.jupiter.api.Test;

import java.io.FileNotFoundException;
import java.io.IOException;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class AtlasPBRLoaderTest {
    private static final AnimationMetadataSection BLINK = new AnimationMetadataSection(
        List.of(new AnimationFrame(1, 9), new AnimationFrame(0, -1), new AnimationFrame(1, 70)), 16, 16, 3);

    @Test
    void followsTheBaseTexture() {
        final AnimationMetadataSection animation = AtlasPBRLoader.defaultAnimation(BLINK, 2);
        assertEquals(3, animation.getFrameCount());
        assertEquals(1, animation.getFrameIndex(0));
        assertEquals(9, animation.getFrameTimeSingle(0));
        assertEquals(3, animation.getFrameTimeSingle(1), "the default time of the base texture");
        assertEquals(-1, animation.getFrameWidth(), "the PBR texture can have another resolution");
    }

    @Test
    void plainAnimationWhenFramesAreMissing() {
        final AnimationMetadataSection shortStrip = AtlasPBRLoader.defaultAnimation(BLINK, 1);
        assertEquals(0, shortStrip.getFrameCount());
        assertEquals(3, shortStrip.getFrameTime(), "the speed of the base texture");

        final AnimationMetadataSection noBase = AtlasPBRLoader.defaultAnimation(null, 2);
        assertEquals(0, noBase.getFrameCount());
        assertEquals(1, noBase.getFrameTime());
    }

    @Test
    void missingBaseImageMeansNoAnimation() throws IOException {
        final IResourceManager manager = mock(IResourceManager.class);
        when(manager.getResource(any())).thenThrow(new FileNotFoundException());
        assertNull(AtlasPBRLoader.baseAnimation(manager, new ResourceLocation("textures/blocks/generated.png")));
    }
}
