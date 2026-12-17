package com.gtnewhorizons.angelica.rendering;

import com.gtnewhorizons.angelica.glsm.testutil.Reflect;
import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import org.embeddedt.embeddium.impl.gl.arena.GlBufferArena;
import org.embeddedt.embeddium.impl.gl.buffer.GlBufferTarget;
import org.embeddedt.embeddium.impl.render.chunk.compile.sorting.QuadPrimitiveType;
import org.embeddedt.embeddium.impl.render.chunk.region.RenderRegion;
import org.embeddedt.embeddium.impl.render.chunk.vertex.format.ChunkMeshFormats;

import java.lang.reflect.Constructor;
import java.util.Arrays;

public final class RenderRegionKeys {

    private static final int COMMON_VERTEX_STRIDE = ChunkMeshFormats.VANILLA_LIKE.getLayout().bytesPerPrimitive(QuadPrimitiveType.TRIANGULATED);

    private RenderRegionKeys() {
    }

    private static Class<?> nested(String name) {
        return Arrays.stream(RenderRegion.class.getDeclaredClasses()).filter(type -> type.getSimpleName().equals(name)).findFirst().orElseThrow(AssertionError::new);
    }

    private static Object geometryLayout() throws ReflectiveOperationException {
        final Constructor<?> ctor = nested("GeometryLayout").getDeclaredConstructors()[0];
        ctor.setAccessible(true);
        return ctor.newInstance(COMMON_VERTEX_STRIDE, Long.MAX_VALUE, GlBufferTarget.ARRAY_BUFFER);
    }

    public static void setPages(RenderRegion region, GlBufferArena... arenas) {
        final ObjectArrayList<Object> pages = new ObjectArrayList<>();
        for (GlBufferArena arena : arenas) {
            final Object page = Reflect.allocate(nested("GeometryPage"));
            Reflect.set(page, "arena", arena);
            pages.add(page);
        }
        final RenderRegion.DeviceResources resources = Reflect.allocate(RenderRegion.DeviceResources.class);
        Reflect.set(resources, "geometryPages", pages);
        Reflect.set(region, "resources", resources);
    }

    public static RenderRegion create(int x, int y, int z, int id) {
        try {
            for (Constructor<?> ctor : RenderRegion.class.getDeclaredConstructors()) {
                if (ctor.getParameterCount() == 6) {
                    ctor.setAccessible(true);
                    return (RenderRegion) ctor.newInstance(x, y, z, id, null, geometryLayout());
                }
            }
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
        throw new IllegalStateException("RenderRegion constructor shape changed");
    }
}
