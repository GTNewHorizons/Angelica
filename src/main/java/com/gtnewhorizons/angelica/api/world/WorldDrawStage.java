package com.gtnewhorizons.angelica.api.world;

import net.minecraftforge.client.MinecraftForgeClient;

import java.util.Arrays;

/**
 * Draw hook in the world pass, right after block entities and with their program bound. Unlike
 * {@code RenderWorldLastEvent} it runs before the pack's composite passes. Drawers can be registered from any thread,
 * they're called on the render thread.
 */
public final class WorldDrawStage {

    @FunctionalInterface
    public interface Drawer {

        /**
         * Once per Forge render pass the drawer wants, camera relative like a TESR. Restore any GL state you change.
         * Pass 1 runs with block entities, so before or after translucent terrain depending on the Tile Entities Before
         * Translucent Terrain option.
         *
         * @param pass 0 for solid and cutout, 1 for translucent
         */
        void draw(int pass, float partialTicks);

        /**
         * Whether to call {@link #draw} for this pass. Only checked when registering, so the answer must not change.
         * Leaving pass 1 out saves setting up the translucent block entity pass when nothing else draws in it.
         */
        default boolean drawsInPass(int pass) {
            return true;
        }
    }

    private static final Drawer[] NO_DRAWERS = new Drawer[0];
    // Copied on change so run can loop without allocating, and a drawer can unregister while it runs
    private static volatile Drawer[][] drawersByPass = { NO_DRAWERS, NO_DRAWERS };

    private WorldDrawStage() {}

    public static synchronized void register(Drawer drawer) {
        final Drawer[][] next = drawersByPass.clone();
        for (int pass = 0; pass < next.length; pass++) {
            if (drawer.drawsInPass(pass)) next[pass] = with(next[pass], drawer);
        }
        drawersByPass = next;
    }

    /**
     * The drawer can still be called once more after this returns, by a pass that's already running. Free what it
     * draws with after that pass, not in another drawer.
     */
    public static synchronized void unregister(Drawer drawer) {
        final Drawer[][] next = drawersByPass.clone();
        for (int pass = 0; pass < next.length; pass++) next[pass] = without(next[pass], drawer);
        drawersByPass = next;
    }

    private static Drawer[] with(Drawer[] old, Drawer drawer) {
        for (Drawer existing : old) {
            if (existing == drawer) return old;
        }
        final Drawer[] next = Arrays.copyOf(old, old.length + 1);
        next[next.length - 1] = drawer;
        return next;
    }

    private static Drawer[] without(Drawer[] old, Drawer drawer) {
        for (int i = 0; i < old.length; i++) {
            if (old[i] != drawer) continue;
            if (old.length == 1) return NO_DRAWERS;
            final Drawer[] next = new Drawer[old.length - 1];
            System.arraycopy(old, 0, next, 0, i);
            System.arraycopy(old, i + 1, next, i, old.length - i - 1);
            return next;
        }
        return old;
    }

    public static boolean hasDrawers() {
        final Drawer[][] byPass = drawersByPass;
        return byPass[0].length > 0 || byPass[1].length > 0;
    }

    public static boolean hasDrawers(int pass) {
        return pass >= 0 && pass < 2 && drawersByPass[pass].length > 0;
    }

    /** Called by the world renderer */
    public static void run(float partialTicks) {
        run(MinecraftForgeClient.getRenderPass(), partialTicks);
    }

    static void run(int pass, float partialTicks) {
        if (pass < 0 || pass >= 2) return;
        for (Drawer drawer : drawersByPass[pass]) drawer.draw(pass, partialTicks);
    }
}
