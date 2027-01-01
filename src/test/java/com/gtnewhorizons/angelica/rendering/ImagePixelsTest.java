package com.gtnewhorizons.angelica.rendering;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

import java.awt.image.BufferedImage;
import java.util.Random;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;

class ImagePixelsTest {
    private static BufferedImage noise(int type) {
        final BufferedImage image = new BufferedImage(37, 21, type);
        final Random random = new Random(1);
        for (int y = 0; y < 21; y++) for (int x = 0; x < 37; x++) image.setRGB(x, y, random.nextInt());
        return image;
    }

    static Stream<Arguments> pictures() {
        return Stream.of(
            Arguments.of("rgba", noise(BufferedImage.TYPE_4BYTE_ABGR), true),
            Arguments.of("rgb", noise(BufferedImage.TYPE_3BYTE_BGR), true),
            Arguments.of("part of a larger one", noise(BufferedImage.TYPE_4BYTE_ABGR).getSubimage(9, 5, 20, 13), true),
            Arguments.of("premultiplied", noise(BufferedImage.TYPE_4BYTE_ABGR_PRE), false));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("pictures")
    void sameIntsAsGetRGB(String name, BufferedImage image, boolean fast) {
        final int[] out = new int[3 + 13 * 7];
        assertEquals(fast, ImagePixels.read(image, 2, 3, 11, 7, out, 3, 13));
        if (fast) assertArrayEquals(image.getRGB(2, 3, 11, 7, new int[out.length], 3, 13), out);
    }
}
