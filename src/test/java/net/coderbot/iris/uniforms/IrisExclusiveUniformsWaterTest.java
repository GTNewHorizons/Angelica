package net.coderbot.iris.uniforms;

import net.minecraft.block.Block;
import net.minecraft.block.material.Material;
import net.minecraft.util.AxisAlignedBB;
import net.minecraft.world.World;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.CALLS_REAL_METHODS;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.withSettings;

class IrisExclusiveUniformsWaterTest {
    private static final double BOAT_HEIGHT = 0.5625;

    private static World waterLayerAtY5() {
        final World world = mock(World.class, withSettings().defaultAnswer(CALLS_REAL_METHODS));
        final Block water = mock(Block.class);
        when(water.getMaterial()).thenReturn(Material.water);
        final Block air = mock(Block.class);
        when(air.getMaterial()).thenReturn(Material.air);
        doAnswer(invocation -> invocation.<Integer>getArgument(1) == 5 ? water : air).when(world).getBlock(anyInt(), anyInt(), anyInt());
        doReturn(0).when(world).getBlockMetadata(anyInt(), anyInt(), anyInt());
        return world;
    }

    private static boolean floating(World world, double minY) {
        return IrisExclusiveUniforms.isBoatInShallowWater(world, AxisAlignedBB.getBoundingBox(-0.6875, minY, -0.6875, 0.6875, minY + BOAT_HEIGHT, 0.6875));
    }

    @Test
    void boatsFloatingAtTheirRestHeightAreInShallowWater() {
        final World world = waterLayerAtY5();
        assertTrue(floating(world, 5.634), "Et Futurum's boat rests 0.366 deep");
        assertTrue(floating(world, 5.885), "a vanilla boat rests 0.115 deep");
        assertTrue(floating(world, 5.44), "the hull top is still above the surface");
    }

    @Test
    void sunkOrClearBoatsAreNotInShallowWater() {
        final World world = waterLayerAtY5();
        assertFalse(floating(world, 5.43), "sunk: water above the hull top");
        assertFalse(floating(world, 6.01), "above the water");
        assertFalse(floating(world, 6.0), "resting exactly on the surface does not touch it");
    }
}
