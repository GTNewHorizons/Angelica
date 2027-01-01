package com.gtnewhorizons.angelica.utils;

import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.client.resources.data.AnimationFrame;
import net.minecraft.client.resources.data.AnimationMetadataSection;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

class SkippedAnimationTicksTest {
    private static final class Sprite extends TextureAtlasSprite {
        Sprite(List<AnimationFrame> frames, int ticks) {
            super("sprite");
            animationMetadata = new AnimationMetadataSection(frames, 16, 16, 1);
            tick(ticks);
        }

        Sprite tick(int ticks) {
            for (int i = 0; i < ticks; i++) updateAnimation();
            return this;
        }
    }

    @ParameterizedTest(name = "frame times {0}")
    @ValueSource(strings = {"1", "3", "2 5 1", "0 4", "7 0 0 2"})
    void endWhereVanillaDoes(String times) {
        final List<AnimationFrame> frames = new ArrayList<>();
        for (String time : times.split(" ")) frames.add(new AnimationFrame(frames.size(), Integer.parseInt(time)));
        for (int start = 0; start < 12; start++) {
            for (int ticks = 0; ticks < 30; ticks++) {
                final Sprite expected = new Sprite(frames, start).tick(ticks);
                final Sprite skipped = new Sprite(frames, start);
                AnimationsRenderUtils.skipAnimationTicks(skipped, ticks);
                final String what = ticks + " ticks after " + start;
                assertEquals(expected.frameCounter, skipped.frameCounter, what);
                assertEquals(expected.tickCounter, skipped.tickCounter, what);
            }
        }
    }
}
