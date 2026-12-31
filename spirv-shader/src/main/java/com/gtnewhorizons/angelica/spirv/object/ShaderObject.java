package com.gtnewhorizons.angelica.spirv.object;

import com.gtnewhorizons.angelica.glsm.shader.ShaderType;
import com.gtnewhorizons.angelica.spirv.reflect.StageReflection;
import com.gtnewhorizons.angelica.spirv.transform.ShaderTransform;

import java.nio.ByteBuffer;
import java.util.Map;
import java.util.Set;

public final class ShaderObject<M> {
    public final int id;
    public final int type;
    public final ShaderType stage;
    public String label = "";
    public String rawSource = "";
    public String source = "";
    public Set<String> boolUniforms = Set.of();
    public Map<String, int[]> uniformDefaults = Map.of();
    public boolean compiled;
    public String compiledSource = "";
    public int compiledVersion;
    public Set<String> compiledBoolUniforms = Set.of();
    public Map<String, int[]> compiledUniformDefaults = Map.of();
    public String infoLog = "";
    public ByteBuffer spirv;
    public StageReflection reflection = StageReflection.EMPTY;
    public M bindingMap;

    PendingCompile<M> pending;
    int attachCount;
    boolean deletePending;

    ShaderObject(int id, int type) {
        this.id = id;
        this.type = type;
        this.stage = ShaderTransform.shaderTypeFor(type);
    }

    public boolean isDeletePending() {
        return deletePending;
    }
}
