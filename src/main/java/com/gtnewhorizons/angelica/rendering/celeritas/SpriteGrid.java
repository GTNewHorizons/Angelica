package com.gtnewhorizons.angelica.rendering.celeritas;

import net.minecraft.client.renderer.texture.TextureAtlasSprite;

import java.util.Collection;

/**
 * Finds atlas sprites by pixel. Gutters keep sprites off power-of-two boundaries, which leaves a quadtree with long
 * lists in its upper nodes; a cell here holds at most the few sprites that touch it.
 */
public final class SpriteGrid {
    private static final int CELL_SHIFT = 4;

    private final int width;
    private final int height;
    private final int stride;
    // Sprites of cell i are sprites[cellStart[i]] up to sprites[cellStart[i + 1]]
    private final int[] cellStart;
    private final TextureAtlasSprite[] sprites;

    public SpriteGrid(int width, int height, Collection<TextureAtlasSprite> atlas) {
        this.width = width;
        this.height = height;
        this.stride = (width + (1 << CELL_SHIFT) - 1) >> CELL_SHIFT;
        this.cellStart = new int[stride * ((height + (1 << CELL_SHIFT) - 1) >> CELL_SHIFT) + 1];

        for (TextureAtlasSprite sprite : atlas) visit(sprite, null);
        int total = 0;
        for (int i = 0; i < cellStart.length; i++) {
            total += cellStart[i];
            cellStart[i] = total;
        }
        this.sprites = new TextureAtlasSprite[total];
        // Filling backwards from each cell's end leaves cellStart at its start
        for (TextureAtlasSprite sprite : atlas) visit(sprite, sprites);
    }

    private void visit(TextureAtlasSprite sprite, TextureAtlasSprite[] out) {
        final int x0 = Math.max(sprite.getOriginX(), 0) >> CELL_SHIFT;
        final int y0 = Math.max(sprite.getOriginY(), 0) >> CELL_SHIFT;
        final int x1 = (Math.min(sprite.getOriginX() + sprite.getIconWidth(), width) - 1) >> CELL_SHIFT;
        final int y1 = (Math.min(sprite.getOriginY() + sprite.getIconHeight(), height) - 1) >> CELL_SHIFT;
        for (int y = y0; y <= y1; y++) {
            for (int x = x0; x <= x1; x++) {
                if (out == null) cellStart[y * stride + x]++;
                else out[--cellStart[y * stride + x]] = sprite;
            }
        }
    }

    public TextureAtlasSprite find(int x, int y) {
        if (x < 0 || y < 0 || x >= width || y >= height) return null;
        final int cell = (y >> CELL_SHIFT) * stride + (x >> CELL_SHIFT);
        for (int i = cellStart[cell], end = cellStart[cell + 1]; i < end; i++) {
            final TextureAtlasSprite sprite = sprites[i];
            final int dx = x - sprite.getOriginX();
            final int dy = y - sprite.getOriginY();
            if (dx >= 0 && dy >= 0 && dx < sprite.getIconWidth() && dy < sprite.getIconHeight()) return sprite;
        }
        return null;
    }
}
