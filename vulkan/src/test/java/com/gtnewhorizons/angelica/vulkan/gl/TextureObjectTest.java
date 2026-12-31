package com.gtnewhorizons.angelica.vulkan.gl;

import com.gtnewhorizons.angelica.glsm.testutil.Reflect;
import com.gtnewhorizons.angelica.vulkan.frame.Recorder;
import com.gtnewhorizons.angelica.vulkan.gl.TextureObject.Level;
import com.gtnewhorizons.angelica.vulkan.memory.DeferredDestroyQueue;
import com.gtnewhorizons.angelica.vulkan.resource.FakeImages;
import com.gtnewhorizons.angelica.vulkan.resource.FormatInfo;
import com.gtnewhorizons.angelica.vulkan.resource.ImageVersion;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL12;
import org.lwjgl.opengl.GL13;
import org.lwjgl.opengl.GL30;
import org.lwjgl.opengl.GL31;
import org.lwjgl.opengl.GL40;

import java.util.HashSet;
import java.util.Random;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;

class TextureObjectTest {

    private final FakeTextureSession fake = new FakeTextureSession();
    private final FakeImages images = fake.images;
    private final DeferredDestroyQueue retired = fake.retired;
    private Recorder recorder;
    private TextureUploads uploads;
    private TextureObject texture;

    @BeforeEach
    void open() {
        recorder = Reflect.get(fake.state, "recorder");
        uploads = fake.uploads;
        use(GL11.GL_TEXTURE_2D);
    }

    @AfterEach
    void close() {
        texture.destroy();
        fake.close();
    }

    private void use(int target) {
        if (texture != null) texture.destroy();
        texture = new TextureObject(1, target);
    }

    private FormatInfo format(int internalFormat) {
        return images.formats.resolve(internalFormat);
    }

    private void define(int face, int level, int width, int height, int depth, int internalFormat) {
        final int error = texture.define(uploads, face, level, width, height, depth, internalFormat, format(internalFormat));
        assertEquals(GL11.GL_NO_ERROR, error, () -> "level " + level + " of " + width + "x" + height + "x" + depth);
        uploads.gather(texture);
    }

    private void define(int level, int size) {
        define(0, level, size, size, 1, GL11.GL_RGBA8);
    }

    private Level level(int level) {
        return texture.level(0, level);
    }

    private void assertInPlace(int level) {
        final Level l = level(level);
        assertSame(texture.chainImage(), l.image(), "level " + level);
        assertEquals(level, l.imageLevel());
    }

    private int live() {
        retired.drainAll();
        return images.live();
    }

    @Test
    void mipmapsStayInsideImmutableStorage() {
        assertEquals(GL11.GL_NO_ERROR, texture.storage(uploads, 3, 64, 64, GL11.GL_RGBA8, format(GL11.GL_RGBA8)));
        assertEquals(2, uploads.defineMipmaps(texture));
        assertNull(level(3));
    }

    @Test
    void aFailedAllocationLeavesTheLevel() {
        define(0, 64);
        final Level before = level(0);
        images.outOfMemory(true);
        assertEquals(GL11.GL_OUT_OF_MEMORY, texture.define(uploads, 0, 0, 128, 128, 1, GL11.GL_RGBA8, format(GL11.GL_RGBA8)));
        images.outOfMemory(false);
        assertSame(before, level(0));
        assertInPlace(0);
    }

    @Test
    void aFailedStorageLeavesTheLevels() {
        define(0, 64);
        final Level before = level(0);
        images.outOfMemory(true);
        assertEquals(GL11.GL_OUT_OF_MEMORY, texture.storage(uploads, 2, 32, 32, GL11.GL_RGBA8, format(GL11.GL_RGBA8)));
        images.outOfMemory(false);
        assertSame(before, level(0));
        assertEquals(0, texture.immutableLevels);
        assertInPlace(0);
    }

    @Test
    void anUnsizedFormatFollowsTheLevelBelow() {
        final FormatInfo first = uploads.format(texture, 0, 0, GL11.GL_RGBA, GL11.GL_UNSIGNED_SHORT);
        assertEquals(8, first.texelBytes());
        assertEquals(GL11.GL_NO_ERROR, texture.define(uploads, 0, 0, 4, 4, 1, GL11.GL_RGBA, first));
        assertSame(first, uploads.format(texture, 0, 1, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE));
        assertNotSame(first, uploads.format(texture, 0, 1, GL11.GL_RGBA8, GL11.GL_UNSIGNED_BYTE));
    }

    @Test
    void aDeletedTextureTakesNoMoreLevels() {
        define(0, 64);
        define(1, 64);
        texture.delete(uploads);
        assertEquals(0, live());
        define(0, 64);
        assertNull(texture.chainImage());
        assertEquals(0, live());
    }

    @ParameterizedTest
    @ValueSource(ints = {GL11.GL_TEXTURE_1D, GL11.GL_TEXTURE_2D, GL12.GL_TEXTURE_3D, GL13.GL_TEXTURE_CUBE_MAP, GL30.GL_TEXTURE_1D_ARRAY, GL30.GL_TEXTURE_2D_ARRAY,
        GL31.GL_TEXTURE_RECTANGLE, GL40.GL_TEXTURE_CUBE_MAP_ARRAY})
    void whateverTheOrderTheChainOfTheBaseLevelIsInTheImage(int target) {
        final Random random = new Random(target);
        final int[] formats = {GL11.GL_RGBA8, GL11.GL_RGBA8, GL11.GL_RGBA8, GL30.GL_R32F};
        use(target);
        for (int step = 0; step < 3000; step++) {
            if (random.nextInt(40) == 0 && target != GL31.GL_TEXTURE_RECTANGLE) {
                texture.baseLevel = random.nextInt(3);
                uploads.settle(texture);
            } else {
                defineRandom(target, random, formats[random.nextInt(formats.length)]);
            }
            assertChain(step);
        }
    }

    private void defineRandom(int target, Random random, int internalFormat) {
        final int level = target == GL31.GL_TEXTURE_RECTANGLE ? 0 : random.nextInt(4);
        int size = 0;
        if (random.nextInt(12) != 0) size = (random.nextInt(4) == 0 ? 16 : 32) >> level;
        final int height = switch (target) {
            case GL11.GL_TEXTURE_1D -> 1;
            case GL30.GL_TEXTURE_1D_ARRAY -> 3;
            case GL13.GL_TEXTURE_CUBE_MAP, GL40.GL_TEXTURE_CUBE_MAP_ARRAY -> size;
            default -> Math.max(1, size >> random.nextInt(2));
        };
        final int depth = switch (target) {
            case GL12.GL_TEXTURE_3D -> Math.max(1, size);
            case GL30.GL_TEXTURE_2D_ARRAY -> 3;
            case GL40.GL_TEXTURE_CUBE_MAP_ARRAY -> 6;
            default -> 1;
        };
        define(random.nextInt(texture.faces()), level, size, height, depth, internalFormat);
    }

    private void assertChain(int step) {
        final Set<ImageVersion> used = new HashSet<>();
        for (int face = 0; face < texture.faces(); face++) {
            for (int level = 0; level < TextureObject.MAX_LEVELS; level++) {
                final Level l = texture.level(face, level);
                if (l == null || l.isEmpty()) continue;
                used.add(l.image());
                assertEquals(l.width(), l.image().levelWidth(l.imageLevel()), "step " + step);
                assertSame(l.format(), l.image().format(), "step " + step);
            }
        }
        for (int slot = 0; slot < texture.slots(); slot++) {
            assertNull(texture.levelOutsideChain(slot), "step " + step + " slot " + slot);
        }
        final Level base = texture.level(0, texture.baseLevel);
        if (texture.faces() == 1 && base != null && !base.isEmpty()) assertSame(texture.chainImage(), base.image(), "step " + step);
        assertEquals(used.size(), live(), "step " + step);
    }
}
