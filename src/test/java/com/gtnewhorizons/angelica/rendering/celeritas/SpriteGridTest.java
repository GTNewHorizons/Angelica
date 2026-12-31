package com.gtnewhorizons.angelica.rendering.celeritas;

import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import org.embeddedt.embeddium.impl.util.collections.quadtree.QuadTree;
import org.embeddedt.embeddium.impl.util.collections.quadtree.Rect2i;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;

class SpriteGridTest {

    private static final class Sprite extends TextureAtlasSprite {
        Sprite(int atlasSize, int x, int y, int width, int height) {
            super(x + "," + y);
            setIconWidth(width);
            setIconHeight(height);
            initSprite(atlasSize, atlasSize, x, y, false);
        }
    }

    @Test
    void matchesQuadTreeOnGutteredAtlas() {
        final int size = 512;
        final int gutter = 4;
        final Random random = new Random(1);
        final List<TextureAtlasSprite> sprites = new ArrayList<>();
        for (int y = 0, row; y < size; y += row + gutter * 2) {
            row = 16 << random.nextInt(3);
            for (int x = 0, w; x < size; x += w + gutter * 2) {
                w = 16 << random.nextInt(3);
                if (x + w + gutter * 2 > size || y + row + gutter * 2 > size) break;
                if (random.nextInt(5) != 0) sprites.add(new Sprite(size, x + gutter, y + gutter, w, row));
            }
        }

        final SpriteGrid grid = new SpriteGrid(size, size, sprites);
        final QuadTree<TextureAtlasSprite> tree = new QuadTree<>(new Rect2i(0, 0, size, size), 16, sprites,
            s -> new Rect2i(s.getOriginX(), s.getOriginY(), s.getIconWidth(), s.getIconHeight()));
        for (int y = 0; y < size; y++) {
            for (int x = 0; x < size; x++) assertSame(tree.find(x, y), grid.find(x, y));
        }
        assertNull(grid.find(size, 0));
        assertNull(grid.find(0, -1));
    }
}
