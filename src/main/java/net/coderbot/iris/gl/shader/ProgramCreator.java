// This file is based on code from Sodium by JellySquid, licensed under the LGPLv3 license.

package net.coderbot.iris.gl.shader;

import com.gtnewhorizons.angelica.glsm.GLDebug;
import com.gtnewhorizons.angelica.glsm.GLSMPrograms;
import com.gtnewhorizons.angelica.glsm.RenderSystem;
import com.gtnewhorizons.angelica.glsm.ffp.InstancedAttribs;
import com.gtnewhorizons.angelica.glsm.ffp.ParticleInstancedAttribs;
import com.gtnewhorizons.angelica.glsm.hooks.ImmediateExtendedAttribHandler;
import com.gtnewhorizons.angelica.glsm.shader.ProgramBinaryCache;
import com.gtnewhorizons.angelica.glsm.shader.ShaderType;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.jetbrains.annotations.Nullable;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.KHRDebug;

import java.util.ArrayList;
import java.util.List;

public class ProgramCreator {

	private static final Logger LOGGER = LogManager.getLogger("ProgramCreator");

	public static final int MC_ENTITY = ImmediateExtendedAttribHandler.LOC_MC_ENTITY;
	public static final int MC_MID_TEX_COORD = ImmediateExtendedAttribHandler.LOC_MID_TEX;
	public static final int AT_TANGENT = ImmediateExtendedAttribHandler.LOC_TANGENT;
	public static final int AT_MIDBLOCK = ImmediateExtendedAttribHandler.LOC_MIDBLOCK;

	// TODO: This is *really* hardcoded, we need to refactor this to support external calls to glBindAttribLocation
	private static final String[] ATTRIBUTE_NAMES = { "iris_InstEntity", "iris_InstParticleIds", "mc_Entity", "mc_midTexCoord", "iris_CubeTangent", "at_tangent", "at_midBlock" };
	private static final int[] ATTRIBUTE_LOCATIONS = { InstancedAttribs.LOC_ENTITY, ParticleInstancedAttribs.LOC_IDS, MC_ENTITY, MC_MID_TEX_COORD, AT_TANGENT, AT_TANGENT, AT_MIDBLOCK };

	@Nullable
	public static ProgramBinaryCache.Key cacheKey() {
		if (!ProgramBinaryCache.isEnabled()) return null;
		final ProgramBinaryCache.Key key = ProgramBinaryCache.key();
		for (int i = 0; i < ATTRIBUTE_NAMES.length; i++) {
			key.attribute(ATTRIBUTE_NAMES[i], ATTRIBUTE_LOCATIONS[i]);
		}
		return key;
	}

	public static int load(String name, ProgramBinaryCache.Key cacheKey) {
		final int program = ProgramBinaryCache.load(cacheKey);
		if (program != 0) {
			GLDebug.nameObject(KHRDebug.GL_PROGRAM, program, name);
		}
		return program;
	}

	public static int create(String name, GlShader... shaders) {
		final int program = request(shaders);
		finish(name, null, program, shaders);
		return program;
	}

	/** Extra attributes are bound to consecutive locations from 0. */
	public static int create(String name, String vertex, @Nullable String geometry, @Nullable String tessControl,
							 @Nullable String tessEval, String fragment, String... extraAttributes) {
		final GlShader[] shaders = compile(name, vertex, geometry, tessControl, tessEval, fragment);
		try {
			final int program = request(shaders, extraAttributes);
			finish(name, null, program, shaders);
			return program;
		} finally {
			for (GlShader shader : shaders) {
				shader.destroy();
			}
		}
	}

	public static GlShader[] compile(String name, String vertex, @Nullable String geometry, @Nullable String tessControl,
									 @Nullable String tessEval, String fragment) {
		final List<GlShader> shaders = new ArrayList<>(5);
		try {
			shaders.add(new GlShader(ShaderType.VERTEX, name + ".vsh", vertex));
			if (geometry != null) shaders.add(new GlShader(ShaderType.GEOMETRY, name + ".gsh", geometry));
			if (tessControl != null) shaders.add(new GlShader(ShaderType.TESSELATION_CONTROL, name + ".tcs", tessControl));
			if (tessEval != null) shaders.add(new GlShader(ShaderType.TESSELATION_EVAL, name + ".tes", tessEval));
			shaders.add(new GlShader(ShaderType.FRAGMENT, name + ".fsh", fragment));
			return shaders.toArray(new GlShader[0]);
		} catch (RuntimeException e) {
			shaders.forEach(GlShader::destroy);
			throw e;
		}
	}

	public static int request(GlShader[] shaders, String... extraAttributes) {
		int program = GLSMPrograms.glCreateProgram();

		for (int i = 0; i < ATTRIBUTE_NAMES.length; i++) {
			RenderSystem.bindAttributeLocation(program, ATTRIBUTE_LOCATIONS[i], ATTRIBUTE_NAMES[i]);
		}
		for (int i = 0; i < extraAttributes.length; i++) {
			RenderSystem.bindAttributeLocation(program, i, extraAttributes[i]);
		}

		for (GlShader shader : shaders) {
            GLSMPrograms.glAttachShader(program, shader.getHandle());
		}

        GLSMPrograms.requestLink(program);
		return program;
	}

	public static void finish(String name, @Nullable ProgramBinaryCache.Key cacheKey, int program, GlShader... shaders) {
		GLSMPrograms.finishLink(program);

		GLDebug.nameObject(KHRDebug.GL_PROGRAM, program, name);

		//Always detach shaders according to https://www.khronos.org/opengl/wiki/Shader_Compilation#Cleanup
        for (GlShader shader : shaders) {
            RenderSystem.detachShader(program, shader.getHandle());
        }

		String log = RenderSystem.getProgramInfoLog(program);

		if (!log.isEmpty()) {
			LOGGER.warn("Program link log for " + name + ": " + log);
		}

		int result = GLSMPrograms.glGetProgrami(program, GL20.GL_LINK_STATUS);

		if (result != GL11.GL_TRUE) {
			GLSMPrograms.glDeleteProgram(program);
			throw new ShaderCompileException(name, log);
		}

		if (cacheKey != null) {
			ProgramBinaryCache.save(cacheKey, program);
		}
	}
}
