package net.coderbot.iris.pipeline;

import com.gtnewhorizons.angelica.glsm.GLSMAttribStack;
import com.gtnewhorizons.angelica.glsm.GLSMBlend;
import com.gtnewhorizons.angelica.glsm.GLSMDepthStencilAlpha;
import com.gtnewhorizons.angelica.glsm.GLSMFramebuffer;
import com.gtnewhorizons.angelica.glsm.GLSMMatrices;
import com.gtnewhorizons.angelica.glsm.GLSMPrograms;
import com.gtnewhorizons.angelica.glsm.GLSMVertexInput;
import com.gtnewhorizons.angelica.glsm.StateSet;
import net.coderbot.iris.layer.GbufferPrograms;
import org.joml.Matrix4f;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL30;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

final class EffectsOverPack {
	private final List<Runnable> effects = new ArrayList<>();
	private final List<Matrix4f> matrices = new ArrayList<>();

	boolean isEmpty() {
		return effects.isEmpty();
	}

	void clear() {
		effects.clear();
	}

	void add(Runnable effect) {
		final int at = effects.size() * 2;
		if (at == matrices.size()) Collections.addAll(matrices, new Matrix4f(), new Matrix4f());
		matrices.get(at).set(GLSMMatrices.getModelViewMatrix());
		matrices.get(at + 1).set(GLSMMatrices.getProjectionMatrix());
		effects.add(effect);
	}

	void draw(int target, int main) {
		final int modelViewDepth = GLSMMatrices.getMatrixStackDepth(GLSMMatrices.getModelViewMatrix());
		final int projectionDepth = GLSMMatrices.getMatrixStackDepth(GLSMMatrices.getProjectionMatrix());
		try {
			for (int i = 0; i < effects.size(); i++) {
				final int stateDepth = GLSMAttribStack.pushState(StateSet.forMask(GL11.GL_ALL_ATTRIB_BITS));
				try {
					GLSMFramebuffer.glBindFramebuffer(GL30.GL_FRAMEBUFFER, target);
					GLSMDepthStencilAlpha.enableDepthTest();
					GLSMDepthStencilAlpha.glDepthFunc(GL11.GL_LEQUAL);
					GLSMDepthStencilAlpha.glDepthMask(true);
					GbufferPrograms.setCutoutDefaults();
					GLSMBlend.defaultBlendFunc();
					GLSMMatrices.glMatrixMode(GL11.GL_PROJECTION);
					GLSMMatrices.glPushMatrix();
					GLSMMatrices.setProjectionMatrix(matrices.get(i * 2 + 1));
					GLSMMatrices.glMatrixMode(GL11.GL_MODELVIEW);
					GLSMMatrices.glPushMatrix();
					GLSMMatrices.setModelViewMatrix(matrices.get(i * 2));
					effects.get(i).run();
				} finally {
					GLSMPrograms.glUseProgram(0);
					GLSMVertexInput.glBindVertexArray(0);
					GLSMFramebuffer.glBindFramebuffer(GL30.GL_FRAMEBUFFER, main);
					popMatrices(GL11.GL_PROJECTION, projectionDepth);
					popMatrices(GL11.GL_MODELVIEW, modelViewDepth);
					GLSMAttribStack.popStateTo(stateDepth);
				}
			}
		} finally {
			effects.clear();
		}
	}

	private static void popMatrices(int mode, int depth) {
		GLSMMatrices.glMatrixMode(mode);
		while (GLSMMatrices.getMatrixStackDepth(GLSMMatrices.getMatrixStack()) > depth) GLSMMatrices.glPopMatrix();
	}
}
