package com.gtnewhorizons.angelica.glsm;

import com.gtnewhorizons.angelica.glsm.ffp.FragmentKey;
import com.gtnewhorizons.angelica.glsm.ffp.Uniforms;
import com.gtnewhorizons.angelica.glsm.stacks.FogStateStack;
import com.gtnewhorizons.angelica.glsm.stacks.LightStateStack;
import com.gtnewhorizons.angelica.glsm.states.ClipPlaneState;
import com.gtnewhorizons.angelica.glsm.states.LightModelState;
import com.gtnewhorizons.angelica.glsm.states.LightState;
import com.gtnewhorizons.angelica.glsm.states.MaterialState;
import it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap;

import static com.gtnewhorizons.angelica.glsm.backend.BackendManager.RENDER_BACKEND;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.joml.Matrix3f;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import org.joml.Vector4f;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL11;

import java.nio.FloatBuffer;
import java.util.Arrays;

import static com.gtnewhorizons.angelica.glsm.backend.BackendManager.RENDER_BACKEND;

/**
 * Per-program compat uniform location cache and upload manager.
 *
 * <p>Manages {@code angelica_*} uniforms injected by {@link CompatShaderTransformer} and {@code iris_*} matrix uniforms used by Iris/celeritas shader
 * programs.
 */
public class CompatUniformManager {

    // Uniform location indices within the cached array (package-private for tests)
    static final int LOC_MODELVIEW = 0;
    static final int LOC_MODELVIEW_INVERSE = 1;
    static final int LOC_PROJECTION = 2;
    static final int LOC_PROJECTION_INVERSE = 3;
    static final int LOC_NORMAL = 4;
    static final int LOC_LIGHTMAP_TEXTURE_MATRIX = 5;
    static final int LOC_FOG_DENSITY = 6;
    static final int LOC_FOG_START = 7;
    static final int LOC_FOG_END = 8;
    static final int LOC_FOG_COLOR = 9;
    static final int LOC_IRIS_MODELVIEW = 10;
    static final int LOC_IRIS_PROJECTION = 11;
    static final int LOC_IRIS_NORMAL = 12;
    static final int LOC_IRIS_LIGHTMAP_TEXTURE_MATRIX = 13;
    static final int LOC_IRIS_TEXTURE_MATRIX = 14;
    static final int LOC_ALPHA_TEST_REF = 15;
    static final int LOC_SCENE_COLOR = 16;
    static final int LOC_CLIP_PLANES = 17;
    static final int LOC_CLIP_PLANES_ENABLED = 18;

    static final int LIGHT_FIELDS = 12;
    static final int LF_AMBIENT = 0, LF_DIFFUSE = 1, LF_SPECULAR = 2, LF_POSITION = 3;
    static final int LF_HALF_VECTOR = 4, LF_SPOT_DIRECTION = 5, LF_SPOT_EXPONENT = 6;
    static final int LF_SPOT_CUTOFF = 7, LF_SPOT_COS_CUTOFF = 8;
    static final int LF_CONSTANT_ATTEN = 9, LF_LINEAR_ATTEN = 10, LF_QUADRATIC_ATTEN = 11;

    // Material fields: 5 locations
    static final int MF_EMISSION = 0, MF_AMBIENT = 1, MF_DIFFUSE = 2, MF_SPECULAR = 3, MF_SHININESS = 4;
    static final int MAT_FIELDS = 5;
    static final int LOC_MAT_BASE = 19;

    static final int LOC_IRIS_MODELVIEW_INVERSE = LOC_MAT_BASE + MAT_FIELDS;
    static final int LOC_IRIS_PROJECTION_INVERSE = LOC_IRIS_MODELVIEW_INVERSE + 1;

    static final int LOC_FOG_MODE = LOC_IRIS_PROJECTION_INVERSE + 1;
    static final int LOC_FOG_PARAMS = LOC_FOG_MODE + 1;
    static final int LOC_FOG_DISTANCE_MODE = LOC_FOG_PARAMS + 1;

    static final int LOC_MODELVIEW_PROJECTION = LOC_FOG_DISTANCE_MODE + 1;

    static final int LOC_CURRENT_TEX_COORD_2 = LOC_MODELVIEW_PROJECTION + 1;
    static final int LOC_CURRENT_TEX_COORD_3 = LOC_CURRENT_TEX_COORD_2 + 1;

    static final int LOC_LIGHT_BASE = LOC_CURRENT_TEX_COORD_3 + 1;
    static final int LOC_COUNT = LOC_LIGHT_BASE + 2 * LIGHT_FIELDS;

    private static final String[] LIGHT_FIELD_NAMES = {
        "ambient", "diffuse", "specular", "position", "halfVector",
        "spotDirection", "spotExponent", "spotCutoff", "spotCosCutoff",
        "constantAttenuation", "linearAttenuation", "quadraticAttenuation",
    };
    private static final String[] MAT_FIELD_NAMES = {
        "emission", "ambient", "diffuse", "specular", "shininess",
    };

    private static final String[] UNIFORM_NAMES;

    static {
        UNIFORM_NAMES = new String[LOC_LIGHT_BASE + GLContextState.LIGHT_COUNT * LIGHT_FIELDS];
        UNIFORM_NAMES[LOC_MODELVIEW] = "angelica_ModelViewMatrix";
        UNIFORM_NAMES[LOC_MODELVIEW_INVERSE] = "angelica_ModelViewMatrixInverse";
        UNIFORM_NAMES[LOC_PROJECTION] = "angelica_ProjectionMatrix";
        UNIFORM_NAMES[LOC_MODELVIEW_PROJECTION] = "angelica_ModelViewProjectionMatrix";
        UNIFORM_NAMES[LOC_PROJECTION_INVERSE] = "angelica_ProjectionMatrixInverse";
        UNIFORM_NAMES[LOC_NORMAL] = "angelica_NormalMatrix";
        UNIFORM_NAMES[LOC_LIGHTMAP_TEXTURE_MATRIX] = "angelica_LightmapTextureMatrix";
        UNIFORM_NAMES[LOC_FOG_DENSITY] = "angelica_FogDensity";
        UNIFORM_NAMES[LOC_FOG_START] = "angelica_FogStart";
        UNIFORM_NAMES[LOC_FOG_END] = "angelica_FogEnd";
        UNIFORM_NAMES[LOC_FOG_COLOR] = "angelica_FogColor";
        UNIFORM_NAMES[LOC_IRIS_MODELVIEW] = "iris_ModelViewMatrix";
        UNIFORM_NAMES[LOC_IRIS_PROJECTION] = "iris_ProjectionMatrix";
        UNIFORM_NAMES[LOC_IRIS_NORMAL] = "iris_NormalMatrix";
        UNIFORM_NAMES[LOC_IRIS_LIGHTMAP_TEXTURE_MATRIX] = "iris_LightmapTextureMatrix";
        UNIFORM_NAMES[LOC_IRIS_TEXTURE_MATRIX] = "iris_TextureMatrix";
        UNIFORM_NAMES[LOC_IRIS_MODELVIEW_INVERSE] = "iris_ModelViewMatrixInverse";
        UNIFORM_NAMES[LOC_IRIS_PROJECTION_INVERSE] = "iris_ProjectionMatrixInverse";
        UNIFORM_NAMES[LOC_FOG_MODE] = "angelica_FogMode";
        UNIFORM_NAMES[LOC_FOG_PARAMS] = "angelica_FogParams";
        UNIFORM_NAMES[LOC_FOG_DISTANCE_MODE] = "angelica_FogDistanceMode";
        UNIFORM_NAMES[LOC_ALPHA_TEST_REF] = "angelica_currentAlphaTest";
        UNIFORM_NAMES[LOC_SCENE_COLOR] = "angelica_SceneColor";
        UNIFORM_NAMES[LOC_CLIP_PLANES] = "angelica_ClipPlane[0]";
        UNIFORM_NAMES[LOC_CLIP_PLANES_ENABLED] = "angelica_ClipPlanesEnabled";
        UNIFORM_NAMES[LOC_CURRENT_TEX_COORD_2] = "angelica_CurrentTexCoord2";
        UNIFORM_NAMES[LOC_CURRENT_TEX_COORD_3] = "angelica_CurrentTexCoord3";
        for (int li = 0; li < GLContextState.LIGHT_COUNT; li++) {
            for (int fi = 0; fi < LIGHT_FIELDS; fi++) {
                UNIFORM_NAMES[LOC_LIGHT_BASE + li * LIGHT_FIELDS + fi] = "angelica_LightSource[" + li + "]." + LIGHT_FIELD_NAMES[fi];
            }
        }
        for (int fi = 0; fi < MAT_FIELDS; fi++) {
            UNIFORM_NAMES[LOC_MAT_BASE + fi] = "angelica_FrontMaterial." + MAT_FIELD_NAMES[fi];
        }
    }

    /** Per-program cached uniform locations + last-uploaded generations. Maps program ID -> state. */
    private static final Int2ObjectOpenHashMap<ProgramUniforms> programUniforms = new Int2ObjectOpenHashMap<>();

    private static final class ProgramUniforms {
        final int[] locs;
        GLContextState owner;
        int lastMvGen = -1, lastMvLinearGen = -1, lastProjGen = -1, lastTexMatGen = -1;
        int lastFragmentGen = -1, lastLightingGen = -1, lastClipPlaneGen = -1, lastTexCoordGen = -1;
        int lastFogMode = -1, lastFogDistanceMode = -1;
        final int lightCount;
        final boolean material;
        ProgramUniforms(int[] locs) {
            this.locs = locs;
            int end = locs.length;
            while (end > LOC_LIGHT_BASE && locs[end - 1] == -1) end--;
            this.lightCount = (end - LOC_LIGHT_BASE + LIGHT_FIELDS - 1) / LIGHT_FIELDS;
            this.material = locs[LOC_SCENE_COLOR] != -1 || anyLocated(locs, LOC_MAT_BASE, LOC_MAT_BASE + MAT_FIELDS);
        }
        private static boolean anyLocated(int[] locs, int from, int to) {
            for (int i = from; i < to; i++) if (locs[i] != -1) return true;
            return false;
        }
    }

    // Reusable NIO buffers for upload
    private static final FloatBuffer mat4Buf = BufferUtils.createFloatBuffer(16);
    private static final FloatBuffer mat3Buf = BufferUtils.createFloatBuffer(9);
    private static final FloatBuffer vec4Buf = BufferUtils.createFloatBuffer(4);
    private static final FloatBuffer clipPlaneBuf = BufferUtils.createFloatBuffer(32); // 8 planes * vec4
    private static final Matrix3f normalMatrix = new Matrix3f();
    private static final Matrix4f scratchMatrix = new Matrix4f();
    private static final Vector3f scratchCol = new Vector3f();

    private static final float LIGHTMAP_SCALE = 1.0f / 256.0f;
    private static final FloatBuffer lightmapMatrixBuf;

    static {
        lightmapMatrixBuf = BufferUtils.createFloatBuffer(16);
        new Matrix4f().scale(LIGHTMAP_SCALE).translate(8.0f, 8.0f, 8.0f).get(lightmapMatrixBuf);
    }

    private CompatUniformManager() {}

    /**
     * Normalize each column of a 3x3 matrix in place. Used to strip the residual 1/scale that
     * inverse-transpose introduces.
     */
    private static void normalizeColumnsInPlace(Matrix3f m) {
        m.setColumn(0, m.getColumn(0, scratchCol).normalize());
        m.setColumn(1, m.getColumn(1, scratchCol).normalize());
        m.setColumn(2, m.getColumn(2, scratchCol).normalize());
    }

    public static void onLinkProgram(int program) {
        int[] locs = new int[LOC_COUNT];
        boolean hasAny = false;

        for (int i = 0; i < LOC_COUNT; i++) {
            locs[i] = RENDER_BACKEND.getUniformLocation(program, UNIFORM_NAMES[i]);
            if (locs[i] != -1) hasAny = true;
        }

        if (hasAny) {
            // Only lighting programs need the locations beyond Minecraft's two item lights.
            if (ProgramUniforms.anyLocated(locs, LOC_LIGHT_BASE, LOC_COUNT)) {
                locs = Arrays.copyOf(locs, UNIFORM_NAMES.length);
                for (int i = LOC_COUNT; i < locs.length; i++) {
                    locs[i] = RENDER_BACKEND.getUniformLocation(program, UNIFORM_NAMES[i]);
                }
            }
            final ProgramUniforms uniforms = new ProgramUniforms(locs);
            final boolean locked = GLStateManager.acquireDrawLock();
            try {
                programUniforms.put(program, uniforms);
            } finally {
                if (locked) GLStateManager.releaseDrawLock();
            }
            GLStateManager.LOGGER.debug("CompatUniformManager: program {} has compat uniforms", program);
        }
    }

    /**
     * Uploads the emulated uniforms.
     *
     * @return Whether the program needs emulation (FFP or Iris Program)
     */
    public static boolean refreshCompatUniforms(int program, GLContextState glCtx) {
        final ProgramUniforms pu = programUniforms.get(program);
        if (pu == null) return false;
        final int[] locs = pu.locs;
        if (pu.owner != glCtx) {
            pu.owner = glCtx;
            pu.lastMvGen = pu.lastMvLinearGen = pu.lastProjGen = pu.lastTexMatGen = -1;
            pu.lastFragmentGen = pu.lastLightingGen = pu.lastClipPlaneGen = pu.lastTexCoordGen = -1;
            pu.lastFogMode = pu.lastFogDistanceMode = -1;
        }

        // Matrix uniforms — skip if this program's storage already holds the current generation
        final int mvGen = glCtx.mvGeneration;
        final int mvLinearGen = glCtx.mvLinearGeneration;
        final int projGen = glCtx.projGeneration;
        final int texMatGen = glCtx.texMatrixGeneration;
        final boolean mvChanged = mvGen != pu.lastMvGen;
        final boolean mvLinearChanged = mvLinearGen != pu.lastMvLinearGen;
        final boolean projChanged = projGen != pu.lastProjGen;
        final boolean texMatChanged = texMatGen != pu.lastTexMatGen;
        if (mvChanged || projChanged || texMatChanged) {
            uploadMatrices(locs, mvChanged, mvLinearChanged, projChanged, texMatChanged);
            pu.lastMvGen = mvGen;
            pu.lastMvLinearGen = mvLinearGen;
            pu.lastProjGen = projGen;
            pu.lastTexMatGen = texMatGen;
        }

        // Fragment-category uniforms (fog, alpha) — skip if generation unchanged
        final int fragGen = glCtx.fragmentGeneration;
        if (fragGen != pu.lastFragmentGen) {
            pu.lastFragmentGen = fragGen;
            uploadFragmentUniforms(locs);
        }

        pu.lastFogMode = uploadIfChanged(locs[LOC_FOG_MODE], FragmentKey.activeFogMode(glCtx), pu.lastFogMode);
        pu.lastFogDistanceMode = uploadIfChanged(locs[LOC_FOG_DISTANCE_MODE], glCtx.fogState.effectiveDistanceMode(), pu.lastFogDistanceMode);

        // Lighting-derived uniforms (scene color, light sources, material)
        final boolean lightsChanged = glCtx.lightingGeneration != pu.lastLightingGen;
        if (pu.material && glCtx.colorMaterial.isEnabled()) GLSMLighting.bakeCurrentColorIntoTrackedMaterial(glCtx);
        final int litGen = glCtx.lightingGeneration;
        if (litGen != pu.lastLightingGen) {
            pu.lastLightingGen = litGen;
            if (locs[LOC_SCENE_COLOR] != -1) uploadSceneColor(locs);
            if (lightsChanged && pu.lightCount != 0) uploadLightSources(locs, pu.lightCount);
            if (pu.material) uploadMaterial(locs);
        }

        // Clip plane equations + enabled bool — uploaded when enable state or equations change
        if (locs[LOC_CLIP_PLANES] != -1 || locs[LOC_CLIP_PLANES_ENABLED] != -1) {
            final int cpGen = glCtx.clipPlaneGeneration;
            if (cpGen != pu.lastClipPlaneGen) {
                pu.lastClipPlaneGen = cpGen;
                uploadClipPlanes(locs, glCtx.clipPlaneEnabledMask);
            }
        }

        if (locs[LOC_CURRENT_TEX_COORD_2] != -1 || locs[LOC_CURRENT_TEX_COORD_3] != -1) {
            final int tcGen = glCtx.ffp.texCoordGeneration;
            if (tcGen != pu.lastTexCoordGen) {
                pu.lastTexCoordGen = tcGen;
                uploadCurrentTexCoord(locs[LOC_CURRENT_TEX_COORD_2], glCtx.ffp.currentTexCoords[2]);
                uploadCurrentTexCoord(locs[LOC_CURRENT_TEX_COORD_3], glCtx.ffp.currentTexCoords[3]);
            }
        }

        return true;
    }

    private static void uploadMatrices(int[] locs, boolean mvChanged, boolean mvLinearChanged, boolean projChanged, boolean texMatChanged) {
        final Matrix4f mv = GLSMMatrices.getModelViewMatrix();
        final Matrix4f proj = GLSMMatrices.getProjectionMatrix();

        if (mvChanged) {
            // ModelView
            if (locs[LOC_MODELVIEW] != -1 || locs[LOC_IRIS_MODELVIEW] != -1) {
                mv.get(mat4Buf);
                if (locs[LOC_MODELVIEW] != -1) {
                    RENDER_BACKEND.uniformMatrix4(locs[LOC_MODELVIEW], false, mat4Buf);
                }
                if (locs[LOC_IRIS_MODELVIEW] != -1) {
                    RENDER_BACKEND.uniformMatrix4(locs[LOC_IRIS_MODELVIEW], false, mat4Buf);
                }
            }

            // ModelView Inverse
            if (locs[LOC_MODELVIEW_INVERSE] != -1 || locs[LOC_IRIS_MODELVIEW_INVERSE] != -1) {
                mv.invert(scratchMatrix);
                scratchMatrix.get(mat4Buf);
                if (locs[LOC_MODELVIEW_INVERSE] != -1) {
                    RENDER_BACKEND.uniformMatrix4(locs[LOC_MODELVIEW_INVERSE], false, mat4Buf);
                }
                if (locs[LOC_IRIS_MODELVIEW_INVERSE] != -1) {
                    RENDER_BACKEND.uniformMatrix4(locs[LOC_IRIS_MODELVIEW_INVERSE], false, mat4Buf);
                }
            }
        }

        if ((mvChanged || projChanged) && locs[LOC_MODELVIEW_PROJECTION] != -1) {
            Uniforms.modelViewProjection(proj, mv, scratchMatrix).get(mat4Buf);
            RENDER_BACKEND.uniformMatrix4(locs[LOC_MODELVIEW_PROJECTION], false, mat4Buf);
        }

        if (mvLinearChanged) {
            // Normal Matrix (inverse-transpose of upper-left 3x3 of ModelView)
            if (locs[LOC_NORMAL] != -1 || locs[LOC_IRIS_NORMAL] != -1) {
                mv.normal(normalMatrix);
                if (locs[LOC_NORMAL] != -1) {
                    normalMatrix.get(mat3Buf);
                    RENDER_BACKEND.uniformMatrix3(locs[LOC_NORMAL], false, mat3Buf);
                }
                // Column-normalized to unit magnitude
                if (locs[LOC_IRIS_NORMAL] != -1) {
                    normalizeColumnsInPlace(normalMatrix);
                    normalMatrix.get(mat3Buf);
                    RENDER_BACKEND.uniformMatrix3(locs[LOC_IRIS_NORMAL], false, mat3Buf);
                }
            }
        }

        if (projChanged) {
            // Projection
            if (locs[LOC_PROJECTION] != -1 || locs[LOC_IRIS_PROJECTION] != -1) {
                proj.get(mat4Buf);
                if (locs[LOC_PROJECTION] != -1) {
                    RENDER_BACKEND.uniformMatrix4(locs[LOC_PROJECTION], false, mat4Buf);
                }
                if (locs[LOC_IRIS_PROJECTION] != -1) {
                    RENDER_BACKEND.uniformMatrix4(locs[LOC_IRIS_PROJECTION], false, mat4Buf);
                }
            }

            // Projection Inverse
            if (locs[LOC_PROJECTION_INVERSE] != -1 || locs[LOC_IRIS_PROJECTION_INVERSE] != -1) {
                proj.invert(scratchMatrix);
                scratchMatrix.get(mat4Buf);
                if (locs[LOC_PROJECTION_INVERSE] != -1) {
                    RENDER_BACKEND.uniformMatrix4(locs[LOC_PROJECTION_INVERSE], false, mat4Buf);
                }
                if (locs[LOC_IRIS_PROJECTION_INVERSE] != -1) {
                    RENDER_BACKEND.uniformMatrix4(locs[LOC_IRIS_PROJECTION_INVERSE], false, mat4Buf);
                }
            }
        }

        if (texMatChanged) {
            // Iris lightmap texture matrix (constant)
            if (locs[LOC_IRIS_LIGHTMAP_TEXTURE_MATRIX] != -1) {
                RENDER_BACKEND.uniformMatrix4(locs[LOC_IRIS_LIGHTMAP_TEXTURE_MATRIX], false, lightmapMatrixBuf);
            }

            // angelica_LightmapTextureMatrix — actual GLSM texture unit 1 matrix (set by enableLightmap())
            if (locs[LOC_LIGHTMAP_TEXTURE_MATRIX] != -1) {
                GLSMTextures.getTextures().getTextureUnitMatrix(1).get(mat4Buf);
                RENDER_BACKEND.uniformMatrix4(locs[LOC_LIGHTMAP_TEXTURE_MATRIX], false, mat4Buf);
            }

            // iris_TextureMatrix — texture unit 0 matrix (animated by glints, etc.)
            if (locs[LOC_IRIS_TEXTURE_MATRIX] != -1) {
                GLSMTextures.getTextures().getTextureUnitMatrix(0).get(mat4Buf);
                RENDER_BACKEND.uniformMatrix4(locs[LOC_IRIS_TEXTURE_MATRIX], false, mat4Buf);
            }
        }
    }

    private static void uploadCurrentTexCoord(int location, Vector4f texCoord) {
        if (location != -1) RENDER_BACKEND.uniform4f(location, texCoord.x, texCoord.y, texCoord.z, texCoord.w);
    }

    private static int uploadIfChanged(int location, int value, int last) {
        if (location != -1 && value != last) RENDER_BACKEND.uniform1i(location, value);
        return value;
    }

    private static void uploadFragmentUniforms(int[] locs) {
        // Fog uniforms
        FogStateStack fog = GLSMFog.getFogState();
        if (locs[LOC_FOG_DENSITY] != -1) {
            RENDER_BACKEND.uniform1f(locs[LOC_FOG_DENSITY], Math.max(0.0f, fog.getDensity()));
        }
        if (locs[LOC_FOG_START] != -1) {
            RENDER_BACKEND.uniform1f(locs[LOC_FOG_START], fog.getStart());
        }
        if (locs[LOC_FOG_END] != -1) {
            RENDER_BACKEND.uniform1f(locs[LOC_FOG_END], fog.getEnd());
        }
        if (locs[LOC_FOG_PARAMS] != -1) {
            RENDER_BACKEND.uniform4f(locs[LOC_FOG_PARAMS], fog.linearScale(), fog.linearBias(), fog.expScale(), fog.exp2Scale());
        }
        if (locs[LOC_FOG_COLOR] != -1) {
            vec4Buf.clear();
            vec4Buf.put((float) fog.getFogColor().x).put((float) fog.getFogColor().y).put((float) fog.getFogColor().z).put(fog.getFogAlpha());
            vec4Buf.flip();
            RENDER_BACKEND.uniform4(locs[LOC_FOG_COLOR], vec4Buf);
        }

        // Alpha test reference — core profile replacement for GL_ALPHA_TEST
        // Return -1.0f for ALWAYS or disabled so `alpha <= ref` never discards.
        if (locs[LOC_ALPHA_TEST_REF] != -1) {
            final float ref;
            if (!GLSMDepthStencilAlpha.getAlphaTest().isEnabled() || GLSMDepthStencilAlpha.getAlphaState().getFunction() == GL11.GL_ALWAYS) {
                ref = -1.0f;
            } else {
                ref = GLSMDepthStencilAlpha.getAlphaState().getReference();
            }
            RENDER_BACKEND.uniform1f(locs[LOC_ALPHA_TEST_REF], ref);
        }
    }

    /**
     * Scene color = emission + ambient * lightModel.ambient, alpha = diffuse.a Same computation as {@code Uniforms.uploadLightingPreComputed()}.
     */
    private static void uploadSceneColor(int[] locs) {
        final MaterialState mat = GLSMLighting.getFrontMaterial();
        final LightModelState lm = GLSMLighting.getLightModel();
        vec4Buf.clear();
        vec4Buf.put(mat.emission.x + mat.ambient.x * lm.ambient.x)
               .put(mat.emission.y + mat.ambient.y * lm.ambient.y)
               .put(mat.emission.z + mat.ambient.z * lm.ambient.z)
               .put(mat.diffuse.w);
        vec4Buf.flip();
        RENDER_BACKEND.uniform4(locs[LOC_SCENE_COLOR], vec4Buf);
    }

    private static void uploadLightSources(int[] locs, int lightCount) {
        final LightStateStack[] lights = GLSMLighting.getLightDataStates();
        for (int li = 0; li < lightCount; li++) {
            final int base = LOC_LIGHT_BASE + li * LIGHT_FIELDS;
            final LightState light = lights[li];

            if (locs[base + LF_AMBIENT] != -1)
                RENDER_BACKEND.uniform4f(locs[base + LF_AMBIENT], light.ambient.x, light.ambient.y, light.ambient.z, light.ambient.w);
            if (locs[base + LF_DIFFUSE] != -1)
                RENDER_BACKEND.uniform4f(locs[base + LF_DIFFUSE], light.diffuse.x, light.diffuse.y, light.diffuse.z, light.diffuse.w);
            if (locs[base + LF_SPECULAR] != -1)
                RENDER_BACKEND.uniform4f(locs[base + LF_SPECULAR], light.specular.x, light.specular.y, light.specular.z, light.specular.w);
            if (locs[base + LF_POSITION] != -1)
                RENDER_BACKEND.uniform4f(locs[base + LF_POSITION], light.position.x, light.position.y, light.position.z, light.position.w);
            if (locs[base + LF_HALF_VECTOR] != -1) {
                // halfVector = normalize(normalize(position.xyz) + eye), eye=(0,0,1) for infinite viewer
                float hx, hy, hz;
                if (light.position.w == 0.0f) {
                    final float len = (float) Math.sqrt(light.position.x * light.position.x
                            + light.position.y * light.position.y
                            + light.position.z * light.position.z);
                    if (len > 0) {
                        hx = light.position.x / len;
                        hy = light.position.y / len;
                        hz = light.position.z / len + 1.0f;
                    } else {
                        hx = 0; hy = 0; hz = 1;
                    }
                } else {
                    hx = 0; hy = 0; hz = 1;
                }
                final float hlen = (float) Math.sqrt(hx * hx + hy * hy + hz * hz);
                if (hlen > 0) { hx /= hlen; hy /= hlen; hz /= hlen; }
                RENDER_BACKEND.uniform4f(locs[base + LF_HALF_VECTOR], hx, hy, hz, 0.0f);
            }
            if (locs[base + LF_SPOT_DIRECTION] != -1) RENDER_BACKEND.uniform3f(locs[base + LF_SPOT_DIRECTION], light.spotDirection.x, light.spotDirection.y, light.spotDirection.z);
            if (locs[base + LF_SPOT_EXPONENT] != -1) RENDER_BACKEND.uniform1f(locs[base + LF_SPOT_EXPONENT], light.spotExponent);
            if (locs[base + LF_SPOT_CUTOFF] != -1) RENDER_BACKEND.uniform1f(locs[base + LF_SPOT_CUTOFF], light.spotCutoff);
            if (locs[base + LF_SPOT_COS_CUTOFF] != -1) RENDER_BACKEND.uniform1f(locs[base + LF_SPOT_COS_CUTOFF], light.spotCosCutoff);
            if (locs[base + LF_CONSTANT_ATTEN] != -1) RENDER_BACKEND.uniform1f(locs[base + LF_CONSTANT_ATTEN], light.constantAttenuation);
            if (locs[base + LF_LINEAR_ATTEN] != -1) RENDER_BACKEND.uniform1f(locs[base + LF_LINEAR_ATTEN], light.linearAttenuation);
            if (locs[base + LF_QUADRATIC_ATTEN] != -1) RENDER_BACKEND.uniform1f(locs[base + LF_QUADRATIC_ATTEN], light.quadraticAttenuation);
        }
    }

    private static void uploadMaterial(int[] locs) {
        final MaterialState mat = GLSMLighting.getFrontMaterial();
        if (locs[LOC_MAT_BASE + MF_EMISSION] != -1)
            RENDER_BACKEND.uniform4f(locs[LOC_MAT_BASE + MF_EMISSION], mat.emission.x, mat.emission.y, mat.emission.z, mat.emission.w);
        if (locs[LOC_MAT_BASE + MF_AMBIENT] != -1)
            RENDER_BACKEND.uniform4f(locs[LOC_MAT_BASE + MF_AMBIENT], mat.ambient.x, mat.ambient.y, mat.ambient.z, mat.ambient.w);
        if (locs[LOC_MAT_BASE + MF_DIFFUSE] != -1)
            RENDER_BACKEND.uniform4f(locs[LOC_MAT_BASE + MF_DIFFUSE], mat.diffuse.x, mat.diffuse.y, mat.diffuse.z, mat.diffuse.w);
        if (locs[LOC_MAT_BASE + MF_SPECULAR] != -1)
            RENDER_BACKEND.uniform4f(locs[LOC_MAT_BASE + MF_SPECULAR], mat.specular.x, mat.specular.y, mat.specular.z, mat.specular.w);
        if (locs[LOC_MAT_BASE + MF_SHININESS] != -1)
            RENDER_BACKEND.uniform1f(locs[LOC_MAT_BASE + MF_SHININESS], mat.shininess);
    }

    private static void uploadClipPlanes(int[] locs, int enabledMask) {
        if (locs[LOC_CLIP_PLANES_ENABLED] != -1) {
            RENDER_BACKEND.uniform1i(locs[LOC_CLIP_PLANES_ENABLED], enabledMask != 0 ? 1 : 0);
        }
        if (locs[LOC_CLIP_PLANES] != -1) {
            final ClipPlaneState cps = GLSMRasterizer.getClipPlaneState();
            clipPlaneBuf.clear();
            cps.putEffectivePlanes(enabledMask, clipPlaneBuf);
            clipPlaneBuf.flip();
            RENDER_BACKEND.uniform4(locs[LOC_CLIP_PLANES], clipPlaneBuf);
        }
    }

    public static void onDeleteProgram(int program) {
        final boolean locked = GLStateManager.acquireDrawLock();
        try {
            programUniforms.remove(program);
        } finally {
            if (locked) GLStateManager.releaseDrawLock();
        }
    }

    public static boolean hasProgram(int program) {
        return programUniforms.containsKey(program);
    }

    public static int[] getLocations(int program) {
        final ProgramUniforms pu = programUniforms.get(program);
        return pu == null ? null : pu.locs;
    }
}
