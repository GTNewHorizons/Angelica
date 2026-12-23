package net.coderbot.iris.gl.buffer;

import com.gtnewhorizons.angelica.glsm.GLSMBuffers;
import com.gtnewhorizons.angelica.glsm.RenderSystem;
import it.unimi.dsi.fastutil.ints.Int2ObjectArrayMap;
import net.coderbot.iris.gl.sampler.SamplerLimits;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL30;
import org.lwjgl.opengl.GL43;
import org.lwjgl.opengl.GL44;

import java.nio.ByteBuffer;
import java.util.Collections;

import static com.gtnewhorizon.gtnhlib.bytebuf.MemoryUtilities.memCalloc;
import static com.gtnewhorizon.gtnhlib.bytebuf.MemoryUtilities.memFree;

public class ShaderStorageBufferHolder {
	private int cachedWidth;
	private int cachedHeight;
	private ShaderStorageBuffer[] buffers;
	private boolean destroyed;

	public ShaderStorageBufferHolder(Int2ObjectArrayMap<BuiltShaderStorageInfo> overrides, int width, int height) {
		destroyed = false;
		cachedWidth = width;
		cachedHeight = height;
		buffers = new ShaderStorageBuffer[Collections.max(overrides.keySet()) + 1];
		try {
			overrides.forEach((index, bufferInfo) -> {
				if (bufferInfo.size() > RenderSystem.getVRAM()) {
					throw new OutOfVideoMemoryError("We only have " + toMib(RenderSystem.getVRAM()) + "MiB of RAM to work with, but the pack is requesting " + bufferInfo.size() + "! Can't continue.");
				}

				if (index >= SamplerLimits.get().getMaxShaderStorageUnits()) {
					throw new IllegalStateException("We don't have enough SSBO units??? (index: " + index + ", max: " + SamplerLimits.get().getMaxShaderStorageUnits());
				}

				buffers[index] = new ShaderStorageBuffer(index, bufferInfo);
				int buffer = buffers[index].getId();

				if (bufferInfo.relative()) {
					buffers[index].resizeIfRelative(width, height);
				} else {
					GLSMBuffers.glBindBuffer(GL43.GL_SHADER_STORAGE_BUFFER, buffer);
					final byte[] content = bufferInfo.content();
					RenderSystem.bufferStorage(GL43.GL_SHADER_STORAGE_BUFFER, bufferInfo.size(), content == null ? 0 : GL44.GL_DYNAMIC_STORAGE_BIT);
					long filled = 0;
					if (content != null) {
						filled = Math.min(content.length + 3 & ~3, bufferInfo.size());
						final ByteBuffer data = memCalloc((int) filled);
						data.put(content);
						data.rewind();
						GLSMBuffers.glBufferSubData(GL43.GL_SHADER_STORAGE_BUFFER, 0, data);
						memFree(data);
					}
					if (filled < bufferInfo.size()) {
						RenderSystem.clearBufferSubData(GL43.GL_SHADER_STORAGE_BUFFER, GL30.GL_R8, filled, bufferInfo.size() - filled, GL11.GL_RED, GL11.GL_BYTE, new int[]{0});
					}
					RenderSystem.bindBufferBase(GL43.GL_SHADER_STORAGE_BUFFER, index, buffer);
				}
			});
		} catch (RuntimeException e) {
			// The pipeline never receives this holder, so buffers created before the failure are freed here
			destroyBuffers();
			throw e;
		} finally {
			GLSMBuffers.glBindBuffer(GL43.GL_SHADER_STORAGE_BUFFER, 0);
		}
	}

	private static long toMib(long x) {
		return x / 1024L / 1024L;
	}

	public void hasResizedScreen(int width, int height) {
		if (width != cachedWidth || height != cachedHeight) {
			cachedWidth = width;
			cachedHeight = height;
			for (ShaderStorageBuffer buffer : buffers) {
				if (buffer != null) {
					buffer.resizeIfRelative(width, height);
				}
			}
		}
	}

	public void setupBuffers() {
		if (destroyed) {
			throw new IllegalStateException("Tried to use destroyed buffer objects");
		}

		for (ShaderStorageBuffer buffer : buffers) {
			if (buffer != null) {
				buffer.bind();
			}
		}
	}

	public ShaderStorageBuffer getBuffer(int index) {
		if (index >= buffers.length || buffers[index] == null)
			throw new RuntimeException("Tried to query a buffer for indirect dispatch that doesn't exist!");

		return buffers[index];
	}

	public void destroyBuffers() {
		for (ShaderStorageBuffer buffer : buffers) {
			if (buffer != null) {
				buffer.destroy();
			}
		}
		buffers = null;
		destroyed = true;
	}

	private static class OutOfVideoMemoryError extends RuntimeException {
		public OutOfVideoMemoryError(String s) {
			super(s);
		}
	}
}
