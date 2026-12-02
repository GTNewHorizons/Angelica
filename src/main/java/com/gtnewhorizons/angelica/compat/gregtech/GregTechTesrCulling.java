package com.gtnewhorizons.angelica.compat.gregtech;

import com.gtnewhorizons.angelica.api.tesr.TesrMeshProvider;
import net.minecraft.client.renderer.tileentity.TileEntityRendererDispatcher;
import net.minecraft.client.renderer.tileentity.TileEntitySpecialRenderer;
import net.minecraft.tileentity.TileEntity;

import java.lang.reflect.Method;

public final class GregTechTesrCulling {
    private static final boolean ENABLED = Boolean.getBoolean("angelica.skipEmptyGregTechTesr");

    private static final class Access {
        private final Method getMetaTileEntity;
        private final Class<?> renderer;
        private final Class<?> metaRenderer;

        private Access(Method getMetaTileEntity, Class<?> renderer, Class<?> metaRenderer) {
            this.getMetaTileEntity = getMetaTileEntity;
            this.renderer = renderer;
            this.metaRenderer = metaRenderer;
        }
    }

    private static final ClassValue<Access> ACCESS = new ClassValue<Access>() {
        @Override
        protected Access computeValue(Class<?> type) {
            if (!type.getName().equals("gregtech.api.metatileentity.BaseMetaTileEntity")) return null;

            final ClassLoader loader = type.getClassLoader();
            try {
                return new Access(
                    type.getMethod("getMetaTileEntity"),
                    Class.forName("gregtech.common.render.BaseMetaTileEntityRenderer", false, loader),
                    Class.forName("gregtech.common.render.IMTERenderer", false, loader));
            } catch (ReflectiveOperationException | LinkageError e) {
                return null;
            }
        }
    };

    private GregTechTesrCulling() {}

    public static boolean canSkip(TileEntityRendererDispatcher dispatcher, TileEntity tileEntity) {
        if (!ENABLED) return false;

        final Access access = ACCESS.get(tileEntity.getClass());
        if (access == null) return false;

        final TileEntitySpecialRenderer renderer = dispatcher.getSpecialRenderer(tileEntity);
        if (renderer == null || renderer.getClass() != access.renderer || renderer instanceof TesrMeshProvider) return false;

        try {
            final Object metaTileEntity = access.getMetaTileEntity.invoke(tileEntity);
            return metaTileEntity != null && !access.metaRenderer.isInstance(metaTileEntity);
        } catch (ReflectiveOperationException e) {
            return false;
        }
    }
}
