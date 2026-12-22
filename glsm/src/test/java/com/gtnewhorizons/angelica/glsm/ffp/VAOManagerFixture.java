package com.gtnewhorizons.angelica.glsm.ffp;

import com.gtnewhorizons.angelica.glsm.GLContextState;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;

import static org.junit.jupiter.api.Assertions.assertEquals;

abstract class VAOManagerFixture {

    static final int DEFAULT_VAO = 0;
    final int[] generations = new int[GLContextState.GEN_COUNT];
    final VAOManager vaos = new VAOManager(generations);

    @BeforeEach
    void initVaos() {
        drainVaos();
        vaos.init(DEFAULT_VAO);
    }

    @AfterEach
    void drainVaos() {
        for (int vao : vaos.vaoMap.keySet().toIntArray()) {
            vaos.onDeleteVertexArray(vao);
        }
        vaos.boundEBO = 0;
        assertEquals(0, vaos.eboOwners.size(), "draining every VAO left entries in the index");
    }

    void bindVao(int vao) {
        vaos.onBindVertexArrayPre(vao);
    }

    int vertexInputGeneration() {
        return generations[GLContextState.GEN_VERTEX_INPUT];
    }

    void bindEbo(int ebo) {
        vaos.onBindEBO(ebo);
    }
}
