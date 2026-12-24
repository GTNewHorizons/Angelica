package net.coderbot.iris.texture.pbr.loader;

import net.minecraft.client.resources.data.AnimationFrame;
import net.minecraft.client.resources.data.AnimationMetadataSection;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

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
        for (final AnimationMetadataSection animation : List.of(AtlasPBRLoader.defaultAnimation(BLINK, 1), AtlasPBRLoader.defaultAnimation(null, 2))) {
            assertEquals(0, animation.getFrameCount());
            assertEquals(1, animation.getFrameTime());
        }
    }
}
