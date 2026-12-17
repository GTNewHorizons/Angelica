package com.gtnewhorizons.angelica.rendering.celeritas;

import com.gtnewhorizons.angelica.glsm.testutil.Reflect;
import org.embeddedt.embeddium.impl.render.terrain.SimpleWorldRenderer.CameraState;
import org.embeddedt.embeddium.impl.render.viewport.CameraTransform;
import org.embeddedt.embeddium.impl.render.viewport.Viewport;
import org.joml.Matrix4f;
import org.joml.Vector3d;
import org.joml.Vector3f;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

class CameraTransformReuseTest {

    private static CameraTransform lookup(CeleritasWorldRenderer renderer, double x, double y, double z) {
        return Reflect.invoke(renderer, "cameraTransform", new Class<?>[] { double.class, double.class, double.class }, x, y, z);
    }

    @ParameterizedTest(name = "distance={0}")
    @ValueSource(floats = {4, 15})
    void rotatingAtFixedZoomDoesNotRequestExtraTerrainUpdates(float distance) {
        final CeleritasWorldRenderer renderer = Reflect.allocate(CeleritasWorldRenderer.class);
        final AngelicaRenderSectionManager manager = mock(AngelicaRenderSectionManager.class);
        Reflect.set(renderer, "renderSectionManager", manager);
        final Matrix4f modelView = new Matrix4f();
        final Vector3f offset = new Vector3f();
        for (int step = 0; step <= 1440; step++) {
            modelView.translation(0, 0, -distance)
                .rotateX((float) Math.toRadians(6))
                .rotateY((float) Math.toRadians(step * 0.25))
                .invert().transformPosition(offset.zero());
            renderer.updateCameraVisibilityState(70, 1, offset);
        }
        verify(manager).markGraphDirty();
    }

    @Test
    void slowZoomAccumulatesSinceLastTerrainUpdate() {
        final CeleritasWorldRenderer renderer = Reflect.allocate(CeleritasWorldRenderer.class);
        final AngelicaRenderSectionManager manager = mock(AngelicaRenderSectionManager.class);
        Reflect.set(renderer, "renderSectionManager", manager);
        final Vector3f offset = new Vector3f(0, 0, -4);
        renderer.updateCameraVisibilityState(70, 1, offset);
        // Each step changes squared distance by about 0.0004. Three steps cross the 0.001 threshold.
        renderer.updateCameraVisibilityState(70, 1, offset.set(0, 0, -4.00005f));
        renderer.updateCameraVisibilityState(70, 1, offset.set(0, 0, -4.00010f));
        verify(manager).markGraphDirty();

        renderer.updateCameraVisibilityState(70, 1, offset.set(0, 0, -4.00015f));
        renderer.updateCameraVisibilityState(70, 1, offset.set(0, 0, -4.00020f));
        verify(manager, times(2)).markGraphDirty();
    }

    @Test
    void faceCullingReusesOnlyMatchingIntegerCoordinates() {
        final CameraTransform origin = new CameraTransform(8.5, 65.5, -0.5);
        final Vector3f offset = new Vector3f(0, 0, -14.75f);
        final CameraTransform first = CeleritasWorldRenderer.faceCullingCamera(null, origin, offset);
        assertEquals(-15, first.intZ);
        offset.set(0.25f, 0.25f, -14.5f);
        assertSame(first, CeleritasWorldRenderer.faceCullingCamera(first, origin, offset));

        for (int axis = 0; axis < 3; axis++) {
            offset.set(0, 0, -14.75f).setComponent(axis, axis == 2 ? -14.25f : 0.5f);
            final CameraTransform moved = CeleritasWorldRenderer.faceCullingCamera(first, origin, offset);
            final CameraTransform expected = new CameraTransform(origin.x + offset.x, origin.y + offset.y, origin.z + offset.z);
            assertNotSame(first, moved);
            assertEquals(expected.intX, moved.intX);
            assertEquals(expected.intY, moved.intY);
            assertEquals(expected.intZ, moved.intZ);
        }
    }

    @Test
    void skippedTerrainSetupAtOriginClearsPreviousThirdPersonCamera() {
        final CeleritasWorldRenderer renderer = Reflect.allocate(CeleritasWorldRenderer.class);
        Reflect.set(renderer, "thirdPersonFaceCamera", new CameraTransform(0, 0, -14.99));
        final Viewport origin = new Viewport((minX, minY, minZ, maxX, maxY, maxZ) -> true, new Vector3d());

        renderer.setupTerrain(origin, new CameraState(0, 0, 0, 0, 0, 128), 1, false, false);

        assertNull(Reflect.get(renderer, "thirdPersonFaceCamera"));
    }

    @Test
    void identicalCoordinatesReuseImmutableUpstreamTransform() {
        final CeleritasWorldRenderer renderer = Reflect.allocate(CeleritasWorldRenderer.class);
        final CameraTransform original = lookup(renderer, 1475.7192986248613, 65.625, -935.8161276616005);
        assertSame(original, lookup(renderer, original.x, original.y, original.z));
        final CameraTransform movedX = lookup(renderer, original.x + 0.125, original.y, original.z);
        final CameraTransform movedY = lookup(renderer, movedX.x, movedX.y + 0.125, movedX.z);
        final CameraTransform movedZ = lookup(renderer, movedY.x, movedY.y, movedY.z + 0.125);
        assertNotSame(original, movedX);
        assertNotSame(movedX, movedY);
        assertNotSame(movedY, movedZ);
        assertEquals(1475.7192986248613, original.x);
        assertEquals(65.625, original.y);
        assertEquals(-935.8161276616005, original.z);
        assertSame(movedZ, lookup(renderer, movedZ.x, movedZ.y, movedZ.z));
        final CameraTransform expected = new CameraTransform(movedZ.x, movedZ.y, movedZ.z);
        assertEquals(expected.intX, movedZ.intX);
        assertEquals(expected.intY, movedZ.intY);
        assertEquals(expected.intZ, movedZ.intZ);
        assertEquals(expected.fracX, movedZ.fracX);
        assertEquals(expected.fracY, movedZ.fracY);
        assertEquals(expected.fracZ, movedZ.fracZ);
    }
}
