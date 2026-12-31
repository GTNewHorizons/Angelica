package net.coderbot.iris.postprocess;


import com.gtnewhorizon.gtnhlib.client.renderer.vertex.DefaultVertexFormat;
import com.gtnewhorizons.angelica.glsm.GLSMAttribStack;
import com.gtnewhorizons.angelica.glsm.GLSMBlend;
import com.gtnewhorizons.angelica.glsm.GLSMBuffers;
import com.gtnewhorizons.angelica.glsm.GLSMCurrentAttribs;
import com.gtnewhorizons.angelica.glsm.GLSMDepthStencilAlpha;
import com.gtnewhorizons.angelica.glsm.GLSMDraws;
import com.gtnewhorizons.angelica.glsm.GLSMFramebuffer;
import com.gtnewhorizons.angelica.glsm.GLSMMatrices;
import com.gtnewhorizons.angelica.glsm.GLSMPrograms;
import com.gtnewhorizons.angelica.glsm.GLSMQueries;
import com.gtnewhorizons.angelica.glsm.GLSMRasterizer;
import com.gtnewhorizons.angelica.glsm.GLSMVertexInput;
import com.gtnewhorizons.angelica.glsm.GLStateManager;
import com.gtnewhorizons.angelica.glsm.RenderSystem;
import com.gtnewhorizons.angelica.glsm.StateSet;
import it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap;
import net.coderbot.iris.gl.blending.BlendModeOverride;
import net.coderbot.iris.gl.framebuffer.GlFramebuffer;
import net.coderbot.iris.gl.program.Program;
import org.jetbrains.annotations.Nullable;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL30;

import java.nio.FloatBuffer;

/**
 * Renders a full-screen textured quad to the screen. Used in composite / deferred rendering.
 */
public class FullScreenQuadRenderer {
	private static boolean leftOut;
	private int vao;

	public static final FullScreenQuadRenderer INSTANCE = new FullScreenQuadRenderer();

	private FullScreenQuadRenderer() {}

	// Not in the constructor: that runs in the loading screen's context, which does not share vertex arrays
	private void createVertexArray() {
		this.vao = GLSMVertexInput.glGenVertexArrays();
		GLSMVertexInput.glBindVertexArray(vao);
		final int quadBuffer = createQuad();
		GLSMBuffers.glBindBuffer(GL15.GL_ARRAY_BUFFER, quadBuffer);
		DefaultVertexFormat.POSITION_TEXTURE.setupBufferState(0L);
		GLSMBuffers.glBindBuffer(GL15.GL_ARRAY_BUFFER, 0);
		GLSMVertexInput.glBindVertexArray(0);
	}

	public void render() {
		begin();

		renderQuad();

		end();
	}

	public void prepare(GlFramebuffer framebuffer, Program program, @Nullable BlendModeOverride blendModeOverride) {
		if (!GLSMDraws.preparesDraws() || GLStateManager.ctx() != GLStateManager.primaryContext()) return;
		final int drawFramebuffer = GLSMFramebuffer.getDrawFramebuffer();
		final int readFramebuffer = GLSMFramebuffer.getReadFramebuffer();
		final int activeProgram = GLSMPrograms.getActiveProgram();
		final int activeVao = GLSMQueries.glGetInteger(GL30.GL_VERTEX_ARRAY_BINDING);
		final int depth = GLSMAttribStack.pushState(StateSet.forMask(GL11.GL_COLOR_BUFFER_BIT | GL11.GL_POLYGON_BIT));
		try {
			GLSMRasterizer.enableCull();
			GLSMBlend.disableBlend();
			GLSMBlend.glColorMask(true, true, true, true);
			if (vao == 0) createVertexArray();
			GLSMVertexInput.glBindVertexArray(vao);
			framebuffer.bind();
			GLSMPrograms.glUseProgram(program.getProgramId());
			if (blendModeOverride != null) blendModeOverride.apply();
			GLSMDraws.prepareDraw(GL11.GL_TRIANGLE_STRIP);
		} finally {
			if (blendModeOverride != null) BlendModeOverride.restore();
			GLSMVertexInput.glBindVertexArray(activeVao);
			GLSMPrograms.glUseProgram(activeProgram);
			GLSMFramebuffer.glBindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER, drawFramebuffer);
			GLSMFramebuffer.glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER, readFramebuffer);
			GLSMAttribStack.popStateTo(depth);
		}
	}

	public void begin() {
		if (vao == 0) createVertexArray();

        leftOut = GLSMDraws.leaveOutUnbuiltDraws(false);
        GLSMDepthStencilAlpha.disableDepthTest();

        GLSMMatrices.glMatrixMode(GL11.GL_PROJECTION);
        GLSMMatrices.glPushMatrix();
        GLSMMatrices.glLoadIdentity();
		// scale the quad from [0, 1] to [-1, 1]
		GLSMMatrices.glTranslatef(-1.0F, -1.0F, 0.0F);
        GLSMMatrices.glScalef(2.0F, 2.0F, 1.0F);

        GLSMMatrices.glMatrixMode(GL11.GL_MODELVIEW);
        GLSMMatrices.glPushMatrix();
        GLSMMatrices.glLoadIdentity();

		GLSMCurrentAttribs.glColor4f(1.0F, 1.0F, 1.0F, 1.0F);

        GLSMVertexInput.glBindVertexArray(vao);
	}

	public void renderQuad() {
        GLSMDraws.glDrawArrays(GL11.GL_TRIANGLE_STRIP, 0, 4);
	}

	public static void end() {
        GLSMDraws.leaveOutUnbuiltDraws(leftOut);
        GLSMVertexInput.glBindVertexArray(0);

        GLSMDepthStencilAlpha.enableDepthTest();

        GLSMMatrices.glMatrixMode(GL11.GL_PROJECTION);
		GLSMMatrices.glPopMatrix();
        GLSMMatrices.glMatrixMode(GL11.GL_MODELVIEW);
        GLSMMatrices.glPopMatrix();
	}

	private static final FloatBuffer matBuf = BufferUtils.createFloatBuffer(16);

	/** Per-program cached uniform locations: [mvLoc, projLoc]. Populated on first miss. */
	private static final Int2ObjectOpenHashMap<int[]> compositeLocCache = new Int2ObjectOpenHashMap<>();

	/** Clear cached uniform locations. Must be called when composite programs are destroyed (e.g. shader reload). */
	public static void clearLocCache() {
		compositeLocCache.clear();
	}

	public static void uploadCompositeMatrices() {
		final int program = GLSMQueries.glGetInteger(GL20.GL_CURRENT_PROGRAM);
		if (program == 0) return;

		int[] locs = compositeLocCache.get(program);
		if (locs == null) {
			locs = new int[] {
				GLSMPrograms.glGetUniformLocation(program, "iris_ModelViewMatrix"),
				GLSMPrograms.glGetUniformLocation(program, "iris_ProjectionMatrix")
			};
			compositeLocCache.put(program, locs);
		}

		if (locs[0] != -1) {
			GLSMMatrices.getModelViewMatrix().get(matBuf);
			matBuf.rewind();
			GLSMPrograms.glUniformMatrix4(locs[0], false, matBuf);
		}

		if (locs[1] != -1) {
			GLSMMatrices.getProjectionMatrix().get(matBuf);
			matBuf.rewind();
			GLSMPrograms.glUniformMatrix4(locs[1], false, matBuf);
		}
	}

	/**
	 * Creates and uploads a vertex buffer containing a single full-screen quad
	 */
	private static int createQuad() {
        final FloatBuffer vertices = BufferUtils.createFloatBuffer(20);
        vertices.put(new float[] {
                // Vertex 0: Top right corner
                1.0F, 1.0F, 0.0F, 1.0F, 1.0F,
                // Vertex 1: Top left corner
                0.0F, 1.0F, 0.0F, 0.0F, 1.0F,
                // Vertex 2: Bottom right corner
                1.0F, 0.0F, 0.0F, 1.0F, 0.0F,
                // Vertex 3: Bottom left corner
                0.0F, 0.0F, 0.0F, 0.0F, 0.0F }).rewind();

		return RenderSystem.bufferStorage(GL15.GL_ARRAY_BUFFER, vertices, GL15.GL_STATIC_DRAW);
	}
}
