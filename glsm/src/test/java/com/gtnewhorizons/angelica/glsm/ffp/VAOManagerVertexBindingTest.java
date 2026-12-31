package com.gtnewhorizons.angelica.glsm.ffp;

import org.junit.jupiter.api.Test;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL30;
import org.lwjgl.opengl.GL33;
import org.lwjgl.opengl.GL41;

import java.nio.ByteBuffer;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

public class VAOManagerVertexBindingTest extends VAOManagerFixture {

    private static final int ATTRIB = 3;
    private static final int BINDING = 5;
    private static final int POINTER_VBO = 7;
    private static final int BINDING_VBO = 9;
    private static final ByteBuffer CLIENT_ARRAY = ByteBuffer.allocateDirect(64);

    @Test
    void attribBindingResolvesTheEffectiveSourceThroughTheBindingPoint() {
        vaos.setAttribute(ATTRIB, 4, GL11.GL_FLOAT, false, 16, 0L, POINTER_VBO);
        vaos.bindVertexBuffer(BINDING, BINDING_VBO, 32L, 24);
        vaos.setAttribBinding(ATTRIB, BINDING);
        assertEquals(BINDING_VBO, vaos.effectiveBuffer(ATTRIB), "the effective buffer is the binding point's buffer");
        assertEquals(32L, vaos.effectiveOffset(ATTRIB), "the effective offset is the binding point's offset");
        assertEquals(24, vaos.attribEffectiveStride(ATTRIB), "the effective stride is the binding point's stride");
        vaos.setAttribute(ATTRIB, 4, GL11.GL_FLOAT, false, 16, 8L, POINTER_VBO);
        assertEquals(ATTRIB, vaos.attribBinding(ATTRIB), "a pointer call rebinds the attrib to its own binding point");
        assertEquals(POINTER_VBO, vaos.effectiveBuffer(ATTRIB), "a pointer call sets its own binding point's buffer");
        assertEquals(8L, vaos.effectiveOffset(ATTRIB), "a pointer call sets its own binding point's offset");
        assertEquals(BINDING_VBO, vaos.bindingBuffer(BINDING), "the other binding point keeps its buffer");
    }

    @Test
    void pointerWritesItsBindingPointWithTheElementSizeStride() {
        vaos.setAttribFormat(ATTRIB, 2, GL11.GL_SHORT, false, false, 6);
        vaos.setAttribute(ATTRIB, 3, GL11.GL_FLOAT, false, 0, 4L, POINTER_VBO);
        assertEquals(POINTER_VBO, vaos.bindingBuffer(ATTRIB), "the pointer's buffer lands on binding point = index");
        assertEquals(4L, vaos.bindingOffset(ATTRIB), "the pointer lands on the binding offset");
        assertEquals(12, vaos.bindingStride(ATTRIB), "stride 0 stores the element size on the binding point");
        assertEquals(0, vaos.attribRelativeOffset(ATTRIB), "a pointer call resets the relative offset");
    }

    @Test
    void attribDivisorRebindsTheAttribAndSetsItsBindingDivisor() {
        vaos.setAttribBinding(ATTRIB, BINDING);
        vaos.setDivisor(ATTRIB, 2);
        assertEquals(ATTRIB, vaos.attribBinding(ATTRIB), "glVertexAttribDivisor binds the attrib to binding point = index");
        assertEquals(2, vaos.bindingDivisor(ATTRIB), "glVertexAttribDivisor sets the divisor of binding point = index");
        assertEquals(0, vaos.bindingDivisor(BINDING), "the previous binding point keeps its divisor");
    }

    @Test
    void theAttribVersionStandsWhileOtherArraysAndElementBuffersAreBound() {
        vaos.setAttribute(ATTRIB, 4, GL11.GL_FLOAT, false, 16, 0L, POINTER_VBO);
        final int first = vaos.attribVersion();
        vaos.setAttribute(ATTRIB, 4, GL11.GL_FLOAT, false, 16, 0L, POINTER_VBO);
        vaos.onBindEBO(BINDING_VBO);
        assertEquals(first, vaos.attribVersion());
        vaos.onBindVertexArrayPre(8);
        assertEquals(first, vaos.vaoMap.get(DEFAULT_VAO).attribVersion);
        vaos.setAttribute(ATTRIB, 4, GL11.GL_FLOAT, false, 16, 8L, POINTER_VBO);
        assertTrue(vaos.attribVersion() != first);
        vaos.onBindVertexArrayPre(DEFAULT_VAO);
        assertEquals(first, vaos.attribVersion());
        vaos.enableAttribute(ATTRIB);
        assertTrue(vaos.attribVersion() != first);
    }

    @Test
    void separateFormatSettersBumpOnlyOnChange() {
        int before = vertexInputGeneration();
        vaos.bindVertexBuffer(BINDING, BINDING_VBO, 32L, 24);
        assertEquals(before + 1, vertexInputGeneration(), "a new vertex buffer binding bumps once");
        vaos.bindVertexBuffer(BINDING, BINDING_VBO, 32L, 24);
        assertEquals(before + 1, vertexInputGeneration(), "the same vertex buffer binding does not bump");
        before = vertexInputGeneration();
        vaos.setAttribFormat(ATTRIB, 3, GL11.GL_UNSIGNED_BYTE, true, false, 4);
        assertEquals(before + 1, vertexInputGeneration(), "a new attrib format bumps once");
        vaos.setAttribFormat(ATTRIB, 3, GL11.GL_UNSIGNED_BYTE, true, false, 4);
        assertEquals(before + 1, vertexInputGeneration(), "the same attrib format does not bump");
        before = vertexInputGeneration();
        vaos.setAttribBinding(ATTRIB, BINDING);
        assertEquals(before + 1, vertexInputGeneration(), "a new attrib binding bumps once");
        vaos.setAttribBinding(ATTRIB, BINDING);
        assertEquals(before + 1, vertexInputGeneration(), "the same attrib binding does not bump");
        before = vertexInputGeneration();
        vaos.setBindingDivisor(BINDING, 1);
        assertEquals(before + 1, vertexInputGeneration(), "a new binding divisor bumps once");
        vaos.setBindingDivisor(BINDING, 1);
        assertEquals(before + 1, vertexInputGeneration(), "the same binding divisor does not bump");
    }

    @Test
    void bindingStateIsPerVaoAndRestoredByClientArrays() {
        final VAOManager.ClientArrays saved = new VAOManager.ClientArrays();
        vaos.bindVertexBuffer(BINDING, BINDING_VBO, 32L, 24);
        vaos.setAttribBinding(ATTRIB, BINDING);
        vaos.saveClientArrays(saved);
        vaos.bindVertexBuffer(BINDING, POINTER_VBO, 0L, 16);
        vaos.setAttribBinding(ATTRIB, ATTRIB);
        final int before = vertexInputGeneration();
        vaos.restoreClientArrays(saved);
        assertEquals(BINDING_VBO, vaos.bindingBuffer(BINDING), "client-array restore brings back the binding buffer");
        assertEquals(32L, vaos.bindingOffset(BINDING), "client-array restore brings back the binding offset");
        assertEquals(BINDING, vaos.attribBinding(ATTRIB), "client-array restore brings back the attrib binding");
        assertTrue(vertexInputGeneration() != before, "a restore that changes bindings bumps the generation");
        bindVao(1);
        assertEquals(0, vaos.bindingBuffer(BINDING), "a new VAO starts with an empty binding point");
        assertEquals(ATTRIB, vaos.attribBinding(ATTRIB), "a new VAO starts with the identity attrib binding");
        bindVao(DEFAULT_VAO);
        assertEquals(BINDING_VBO, vaos.bindingBuffer(BINDING), "rebinding the VAO brings back its binding point");
    }

    @Test
    void packedAndFixedPointersDeriveTheWholeElementStride() {
        vaos.setAttribute(ATTRIB, 4, GL33.GL_INT_2_10_10_10_REV, true, 0, 0L, POINTER_VBO);
        assertEquals(4, vaos.bindingStride(ATTRIB), "a packed 2_10_10_10 element is 4 bytes");
        vaos.setAttribute(ATTRIB, 3, GL30.GL_UNSIGNED_INT_10F_11F_11F_REV, false, 0, 0L, POINTER_VBO);
        assertEquals(4, vaos.attribEffectiveStride(ATTRIB), "a packed 10F_11F_11F element is 4 bytes");
        vaos.setAttribute(ATTRIB, 2, GL41.GL_FIXED, false, 0, 0L, POINTER_VBO);
        assertEquals(8, vaos.bindingStride(ATTRIB), "a FIXED component is 4 bytes");
    }

    @Test
    void pointerQueryKeepsTheAttribPointerAcrossBindVertexBuffer() {
        vaos.setAttribute(ATTRIB, 4, GL11.GL_FLOAT, false, 16, 8L, POINTER_VBO);
        vaos.bindVertexBuffer(ATTRIB, BINDING_VBO, 64L, 16);
        assertEquals(8L, vaos.attribPointer(ATTRIB), "VERTEX_ATTRIB_ARRAY_POINTER keeps the pointer call's value");
        assertEquals(64L, vaos.bindingOffset(ATTRIB), "the binding point takes the new offset");
    }

    @Test
    void clientPointerStopsBeingTheSourceOnceTheAttribIsRebound() {
        vaos.setAttribute(ATTRIB, 4, GL11.GL_FLOAT, false, 16, CLIENT_ARRAY);
        assertEquals(CLIENT_ARRAY, vaos.attribClientPointer(ATTRIB), "a client pointer is the attrib's source on its own binding point");
        vaos.setAttribBinding(ATTRIB, BINDING);
        assertEquals(null, vaos.attribClientPointer(ATTRIB), "an attrib bound to another binding point does not read the client pointer");
    }

    @Test
    void distantHorizonsSeparateFormatSequenceResolvesThroughBindingZero() {
        final int vbo = 21, nextVbo = 22;
        bindVao(1);
        vaos.setAttribFormat(0, 4, GL11.GL_UNSIGNED_SHORT, false, true, 0);
        vaos.setAttribBinding(0, 0);
        vaos.enableAttribute(0);
        vaos.setAttribFormat(1, 4, GL11.GL_UNSIGNED_BYTE, true, false, 8);
        vaos.setAttribBinding(1, 0);
        vaos.enableAttribute(1);
        vaos.setAttribFormat(2, 4, GL11.GL_UNSIGNED_BYTE, false, true, 12);
        vaos.setAttribBinding(2, 0);
        vaos.enableAttribute(2);
        bindVao(DEFAULT_VAO);

        bindVao(1);
        vaos.bindVertexBuffer(0, vbo, 0L, 16);
        final long[] offsets = {0L, 8L, 12L};
        final boolean[] integer = {true, false, true};
        for (int i = 0; i < 3; i++) {
            assertEquals(vbo, vaos.attribVBO(i), "attrib " + i + " reads binding 0's buffer");
            assertEquals(offsets[i], vaos.attribOffset(i), "attrib " + i + " offset is binding offset plus relative offset");
            assertEquals(16, vaos.attribEffectiveStride(i), "attrib " + i + " strides by binding 0");
            assertEquals(integer[i], vaos.generic(i).integer, "attrib " + i + " integer flag");
            assertTrue(vaos.isAttribEnabled(i), "attrib " + i + " stays enabled");
        }
        vaos.bindVertexBuffer(0, 0, 0L, 0);
        assertEquals(0, vaos.attribVBO(1), "unbinding binding 0 detaches every attrib on it");
        vaos.bindVertexBuffer(0, nextVbo, 0L, 16);
        assertEquals(nextVbo, vaos.attribVBO(2), "rebinding binding 0 moves every attrib on it");
        assertEquals(12L, vaos.attribOffset(2), "the relative offset survives the rebind");
    }
}
