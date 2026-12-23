package net.coderbot.iris.gl.program;

import com.gtnewhorizons.angelica.glsm.RenderSystem;
import net.coderbot.iris.Iris;
import net.coderbot.iris.gl.GlResource;
import net.coderbot.iris.gl.blending.DepthColorStorage;
import net.coderbot.iris.pipeline.WorldRenderingPipeline;
import net.coderbot.iris.gl.buffer.ShaderStorageBuffer;
import net.coderbot.iris.gl.buffer.ShaderStorageBufferHolder;
import net.coderbot.iris.shaderpack.ComputeSource;
import net.coderbot.iris.shaderpack.IndirectPointer;
import org.jetbrains.annotations.Nullable;
import org.joml.Vector2f;
import org.joml.Vector3i;
import org.lwjgl.BufferUtils;
import com.gtnewhorizons.angelica.glsm.GLSMPrograms;
import org.lwjgl.opengl.GL42;
import org.lwjgl.opengl.GL43;

import java.nio.IntBuffer;

public final class ComputeProgram extends GlResource {
	private final ProgramUniforms uniforms;
	private final ProgramSamplers samplers;
	private final ProgramImages images;
	private Vector3i absoluteWorkGroups;
	private Vector2f relativeWorkGroups;
	@Nullable private ShaderStorageBuffer indirectBuffer;
	private long indirectOffset;
	private final IntBuffer localSizeBuffer;
	private float cachedWidth;
	private float cachedHeight;
	private Vector3i cachedWorkGroups;

	@Nullable
	private final RetainedPrograms.Sources sources;

	ComputeProgram(int program, @Nullable RetainedPrograms.Sources sources, ProgramUniforms uniforms, ProgramSamplers samplers, ProgramImages images) {
		super(program);

		this.sources = sources;

        localSizeBuffer = BufferUtils.createIntBuffer(3);
		RenderSystem.getProgramiv(program, GL43.GL_COMPUTE_WORK_GROUP_SIZE, localSizeBuffer);
		this.uniforms = uniforms;
		this.samplers = samplers;
		this.images = images;

		DepthColorStorage.registerOwnedProgram(program);
	}

	public void setWorkGroupInfo(ComputeSource source, @Nullable ShaderStorageBufferHolder holder) {
		this.relativeWorkGroups = source.getWorkGroupRelative();
		this.absoluteWorkGroups = source.getWorkGroups();
		final IndirectPointer pointer = source.getIndirectPointer();
		if (holder != null && pointer != null) {
			this.indirectBuffer = holder.getBuffer(pointer.buffer());
			this.indirectOffset = pointer.offset();
		}
	}

	public Vector3i getWorkGroups(float width, float height) {
		if (indirectBuffer != null) return null;

		if (cachedWidth != width || cachedHeight != height || cachedWorkGroups == null) {
			this.cachedWidth = width;
			this.cachedHeight = height;
			if (this.absoluteWorkGroups != null) {
				this.cachedWorkGroups = this.absoluteWorkGroups;
			} else if (relativeWorkGroups != null) {
				// Do not use actual localSize here, apparently that's not what we want.
				this.cachedWorkGroups = new Vector3i((int) Math.ceil(Math.ceil((width * relativeWorkGroups.x)) / localSizeBuffer.get(0)), (int) Math.ceil(Math.ceil((height * relativeWorkGroups.y)) / localSizeBuffer.get(1)), 1);
			} else {
				this.cachedWorkGroups = new Vector3i((int) Math.ceil(width / localSizeBuffer.get(0)), (int) Math.ceil(height / localSizeBuffer.get(1)), 1);
			}
		}

		return cachedWorkGroups;
	}

    public void use() {
        GLSMPrograms.glUseProgram(getGlId());

        uniforms.update();
        samplers.update();
        images.update();
    }

	public void dispatch(float width, float height) {
		int barriers = 0;
		if (!Iris.getPipelineManager().getPipeline().map(WorldRenderingPipeline::allowConcurrentCompute).orElse(false)) {
			barriers |= GL42.GL_SHADER_IMAGE_ACCESS_BARRIER_BIT | GL42.GL_TEXTURE_FETCH_BARRIER_BIT | GL43.GL_SHADER_STORAGE_BARRIER_BIT;
		}
		if (indirectBuffer != null) {
			barriers |= GL42.GL_COMMAND_BARRIER_BIT;
		}
		if (barriers != 0) {
			RenderSystem.memoryBarrier(barriers);
		}

		if (indirectBuffer != null) {
			RenderSystem.bindBuffer(GL43.GL_DISPATCH_INDIRECT_BUFFER, indirectBuffer.getId());
			RenderSystem.dispatchComputeIndirect(indirectOffset);
		} else {
			RenderSystem.dispatchCompute(getWorkGroups(width, height));
		}
	}

	public static void unbind() {
		ProgramUniforms.clearActiveUniforms();
		ProgramSamplers.clearActiveSamplers();
		GLSMPrograms.glUseProgram(0);
	}

	@Override
    public void destroyInternal() {
		DepthColorStorage.unregisterOwnedProgram(getGlId());
		if (sources != null) {
			RetainedPrograms.retain(sources, getGlId());
		} else {
			GLSMPrograms.glDeleteProgram(getGlId());
		}
	}

	/**
	 * @return the OpenGL ID of this program.
	 * @deprecated this should be encapsulated eventually
	 */
	@Deprecated
	public int getProgramId() {
		return getGlId();
	}

	public int getActiveImages() {
		return images.getActiveImages();
	}
}
