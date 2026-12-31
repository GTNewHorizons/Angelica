package com.gtnewhorizons.angelica.api.terrain;

import com.gtnewhorizons.angelica.rendering.celeritas.AngelicaChunkBuilderMeshingTask;
import net.minecraft.block.Block;
import net.minecraft.client.renderer.RenderBlocks;
import net.minecraft.world.IBlockAccess;

/** Called on mesh workers and during deferred main-thread capture. Do not retain the renderer or block access. */
public interface BlockMeshHook {
    /** Register during client initialization, before terrain workers start. */
    static void register(BlockMeshHook hook) {
        AngelicaChunkBuilderMeshingTask.registerMeshHook(hook);
    }

    /** Only queried for passes declined by the block. Shader pack layer overrides take priority. */
    default boolean extraPass(IBlockAccess world, Block block, int x, int y, int z, int pass) {
        return false;
    }

    /** Return true if the draw needs a matching end call. */
    boolean begin(RenderBlocks renderer, Block block, int x, int y, int z, int pass);

    void end();
}
