package net.coderbot.iris.gl.program;

import com.gtnewhorizons.angelica.client.StartupShaderProgress;
import com.gtnewhorizons.angelica.glsm.GLSMPrograms;
import com.gtnewhorizons.angelica.glsm.shader.ProgramBinaryCache;
import com.gtnewhorizons.angelica.glsm.shader.ShaderType;
import it.unimi.dsi.fastutil.ints.IntArrayList;
import net.coderbot.iris.gl.shader.GlShader;
import net.coderbot.iris.gl.shader.ProgramCreator;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.jetbrains.annotations.Nullable;
import org.lwjgl.opengl.GL20;

import java.util.ArrayDeque;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.locks.LockSupport;

public final class ProgramRequests {
	private static final Logger LOGGER = LogManager.getLogger("ProgramRequests");

	// Batches: AMD's driver blocks the loading screen's context while this one compiles
	private static final int LOADING_SCREEN_BATCH = 6;
	private static final long LOADING_SCREEN_PAUSE_NANOS = 17_000_000L;

	private static final GlShader[] ALREADY_LINKED = {};

	private static final Map<RetainedPrograms.Sources, ArrayDeque<Request>> pending = new HashMap<>();
	private static final IntArrayList batch = new IntArrayList();
	private static int compiled;
	private static int loaded;
	private static int kept;

	private record Request(int program, @Nullable ProgramBinaryCache.Key cacheKey, GlShader[] shaders) {
		void discard() {
			GLSMPrograms.glDeleteProgram(program);
			destroyShaders();
		}

		void destroyShaders() {
			for (GlShader shader : shaders) {
				shader.destroy();
			}
		}
	}

	private ProgramRequests() {}

	/** False if a shader does not compile. */
	public static boolean request(String name, @Nullable String vertexSource, @Nullable String geometrySource,
								  @Nullable String tessControlSource, @Nullable String tessEvalSource, @Nullable String fragmentSource) {
		final RetainedPrograms.Sources sources = new RetainedPrograms.Sources(vertexSource, geometrySource, tessControlSource, tessEvalSource, fragmentSource, null);
		final Request request;
		try {
			request = start(name, sources);
		} catch (RuntimeException e) {
			return false;
		}
		pending.computeIfAbsent(sources, key -> new ArrayDeque<>()).add(request);
		if (request.shaders() != ALREADY_LINKED && StartupShaderProgress.isOpen()) {
			batch.add(request.program());
			if (batch.size() == LOADING_SCREEN_BATCH) {
				for (int i = 0; i < batch.size(); i++) {
					GLSMPrograms.glGetProgrami(batch.getInt(i), GL20.GL_LINK_STATUS);
				}
				batch.clear();
				LockSupport.parkNanos(LOADING_SCREEN_PAUSE_NANOS);
			}
		}
		return true;
	}

	static int finish(String name, RetainedPrograms.Sources sources) {
		Request request = take(sources);
		if (request == null) request = start(name, sources);
		if (request.shaders() == ALREADY_LINKED) return request.program();
		try {
			ProgramCreator.finish(name, request.cacheKey(), request.program(), request.shaders());
			return request.program();
		} finally {
			request.destroyShaders();
		}
	}

	@Nullable
	private static Request take(RetainedPrograms.Sources sources) {
		final ArrayDeque<Request> requests = pending.get(sources);
		if (requests == null) return null;
		final Request request = requests.poll();
		if (requests.isEmpty()) pending.remove(sources);
		return request;
	}

	public static void discardLeftovers() {
		batch.clear();
		int unused = 0;
		for (ArrayDeque<Request> requests : pending.values()) {
			for (Request request : requests) {
				request.discard();
				unused++;
			}
		}
		pending.clear();
		if (unused > 0) LOGGER.warn("{} programs were compiled ahead but never used", unused);
	}

	public static void resetCounts() {
		compiled = loaded = kept = 0;
	}

	public static void logCounts() {
		LOGGER.info("Pack programs: {} compiled, {} loaded from disk, {} kept from the last pipeline; saving compiled programs is {}", compiled, loaded, kept, ProgramBinaryCache.isEnabled() ? "on" : "off");
	}

	private static Request start(String name, RetainedPrograms.Sources sources) {
		final int retained = RetainedPrograms.take(sources, () -> cacheKey(sources));
		if (retained != 0) {
			kept++;
			return new Request(retained, null, ALREADY_LINKED);
		}

		StartupShaderProgress.program(name);
		final ProgramBinaryCache.Key cacheKey = cacheKey(sources);
		if (cacheKey != null) {
			final int saved = ProgramCreator.load(name, cacheKey);
			if (saved != 0) {
				loaded++;
				return new Request(saved, null, ALREADY_LINKED);
			}
		}

		final GlShader[] shaders = sources.compute() != null
			? new GlShader[] { new GlShader(ShaderType.COMPUTE, name + ".csh", sources.compute()) }
			: ProgramCreator.compile(name, sources.vertex(), sources.geometry(), sources.tessControl(), sources.tessEval(), sources.fragment());
		compiled++;
		return new Request(ProgramCreator.request(shaders), cacheKey, shaders);
	}

	@Nullable
	private static ProgramBinaryCache.Key cacheKey(RetainedPrograms.Sources sources) {
		final ProgramBinaryCache.Key key = ProgramCreator.cacheKey();
		if (key == null) return null;
		addStage(key, ShaderType.VERTEX, sources.vertex());
		addStage(key, ShaderType.GEOMETRY, sources.geometry());
		addStage(key, ShaderType.TESSELATION_CONTROL, sources.tessControl());
		addStage(key, ShaderType.TESSELATION_EVAL, sources.tessEval());
		addStage(key, ShaderType.FRAGMENT, sources.fragment());
		addStage(key, ShaderType.COMPUTE, sources.compute());
		return key;
	}

	private static void addStage(ProgramBinaryCache.Key cacheKey, ShaderType type, @Nullable String source) {
		if (source != null) cacheKey.stage(type.id, source);
	}
}
