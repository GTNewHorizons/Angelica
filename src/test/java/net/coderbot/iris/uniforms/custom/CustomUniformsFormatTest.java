package net.coderbot.iris.uniforms.custom;

import kroppeb.stareval.function.FunctionReturn;
import kroppeb.stareval.function.Type;
import net.coderbot.iris.parsing.VectorType;
import org.joml.Vector2i;
import org.joml.Vector3f;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class CustomUniformsFormatTest {

    @Test
    void eachTypePrintsItsOwnField() {
        final FunctionReturn value = new FunctionReturn();
        value.booleanReturn = true;
        value.intReturn = 1612;
        value.floatReturn = 0.5f;
        assertEquals("true", CustomUniforms.format(Type.Boolean, value));
        assertEquals("1612", CustomUniforms.format(Type.Int, value));
        assertEquals("0.5", CustomUniforms.format(Type.Float, value));
        value.objectReturn = new Vector3f(1, 2.5f, -3);
        assertEquals("(1.0, 2.5, -3.0)", CustomUniforms.format(VectorType.VEC3, value));
        value.objectReturn = new Vector2i(4, 5);
        assertEquals("(4, 5)", CustomUniforms.format(VectorType.I_VEC2, value));
    }
}
