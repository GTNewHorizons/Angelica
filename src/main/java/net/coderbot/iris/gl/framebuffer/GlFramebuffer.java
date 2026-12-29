package net.coderbot.iris.gl.framebuffer;

import static com.gtnewhorizon.gtnhlib.bytebuf.MemoryStack.*;

import com.gtnewhorizon.gtnhlib.bytebuf.MemoryStack;
import com.gtnewhorizons.angelica.glsm.GLSMFramebuffer;
import com.gtnewhorizons.angelica.glsm.GLSMQueries;
import com.gtnewhorizons.angelica.glsm.RenderSystem;
import com.gtnewhorizons.angelica.glsm.texture.TextureInfoCache;
import it.unimi.dsi.fastutil.ints.Int2IntArrayMap;
import it.unimi.dsi.fastutil.ints.Int2IntMap;
import java.nio.IntBuffer;
import net.coderbot.iris.gl.GlResource;
import com.gtnewhorizons.angelica.glsm.texture.DepthBufferFormat;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL30;

public class GlFramebuffer extends GlResource {
	private final Int2IntMap attachments;
	private final int maxDrawBuffers;
	private final int maxColorAttachments;
	private boolean hasDepthAttachment;
	private int depthTexture;
	private int[] drawBuffers = { 0 };

	public GlFramebuffer() {
		super(RenderSystem.createFramebuffer());

		this.attachments = new Int2IntArrayMap();
		this.maxDrawBuffers = GLSMQueries.glGetInteger(GL20.GL_MAX_DRAW_BUFFERS);
		this.maxColorAttachments = GLSMQueries.glGetInteger(GL30.GL_MAX_COLOR_ATTACHMENTS);
		this.hasDepthAttachment = false;
	}

	public void addDepthAttachment(int texture) {
		final int internalFormat = TextureInfoCache.INSTANCE.getInfo(texture).getInternalFormat();
        final DepthBufferFormat depthBufferFormat = DepthBufferFormat.fromGlEnumOrDefault(internalFormat);

        final int fb = getGlId();

		if (depthBufferFormat.isCombinedStencil()) {
			RenderSystem.framebufferTexture2D(fb, GL30.GL_FRAMEBUFFER, GL30.GL_DEPTH_STENCIL_ATTACHMENT, GL11.GL_TEXTURE_2D, texture, 0);
		} else {
			RenderSystem.framebufferTexture2D(fb, GL30.GL_FRAMEBUFFER, GL30.GL_DEPTH_ATTACHMENT, GL11.GL_TEXTURE_2D, texture, 0);
		}

		this.hasDepthAttachment = true;
		this.depthTexture = texture;
	}

	public void addDepthAttachmentBypass(int texture) {
		final int fb = getGlId();
		RenderSystem.framebufferTexture2D(fb, GL30.GL_FRAMEBUFFER, GL30.GL_DEPTH_ATTACHMENT, GL11.GL_TEXTURE_2D, texture, 0);
		// Detach any stale stencil left over from a prior combined-stencil attach; otherwise drivers
		// reject the FBO as UNSUPPORTED when the depth attachment no longer matches the stencil.
		RenderSystem.framebufferTexture2D(fb, GL30.GL_FRAMEBUFFER, GL30.GL_STENCIL_ATTACHMENT, GL11.GL_TEXTURE_2D, 0, 0);
		this.hasDepthAttachment = true;
		this.depthTexture = texture;
	}

	public void addColorAttachment(int index, int texture) {
        final int fb = getGlId();

		RenderSystem.framebufferTexture2D(fb, GL30.GL_FRAMEBUFFER, GL30.GL_COLOR_ATTACHMENT0 + index, GL11.GL_TEXTURE_2D, texture, 0);
		attachments.put(index, texture);
	}

	public void noDrawBuffers() {
        try (MemoryStack stack = stackPush()) {
            final IntBuffer buffer = stack.mallocInt(1);
            buffer.put(GL11.GL_NONE);
            RenderSystem.drawBuffers(getGlId(), buffer);
        }
		drawBuffers = new int[0];
	}

	public void drawBuffers(int[] buffers) {
        try (MemoryStack stack = stackPush()) {
            final IntBuffer glBuffers = stack.mallocInt(buffers.length);
            int index = 0;

            if (buffers.length > maxDrawBuffers) {
                throw new IllegalArgumentException("Cannot write to more than " + maxDrawBuffers + " draw buffers on this GPU");
            }
            for (int buffer : buffers) {
                if (buffer >= maxColorAttachments) {
                    throw new IllegalArgumentException("Only " + maxColorAttachments + " color attachments are supported on this GPU, but an attempt was made to write to a color attachment with index " + buffer);
                }
                glBuffers.put(index++, GL30.GL_COLOR_ATTACHMENT0 + buffer);
            }
            RenderSystem.drawBuffers(getGlId(), glBuffers);
        }
		drawBuffers = buffers.clone();
	}

	public void readBuffer(int buffer) {
		RenderSystem.readBuffer(getGlId(), GL30.GL_COLOR_ATTACHMENT0 + buffer);
	}

	public int getColorAttachment(int index) {
		return attachments.get(index);
	}

	/** The internal format of the texture behind each draw buffer. */
	public int[] colorFormats() {
		final int[] formats = new int[drawBuffers.length];
		for (int i = 0; i < formats.length; i++) {
			formats[i] = TextureInfoCache.INSTANCE.getInfo(attachments.get(drawBuffers[i])).getInternalFormat();
		}
		return formats;
	}

	public int depthFormat() {
		return depthTexture == 0 ? 0 : TextureInfoCache.INSTANCE.getInfo(depthTexture).getInternalFormat();
	}

	public boolean hasDepthAttachment() {
		return hasDepthAttachment;
	}

	public void bind() {
		GLSMFramebuffer.glBindFramebuffer(GL30.GL_FRAMEBUFFER, getGlId());
	}

	public void bindAsReadBuffer() {
		GLSMFramebuffer.glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER, getGlId());
	}

	public void bindAsDrawBuffer() {
		GLSMFramebuffer.glBindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER, getGlId());
	}

	@Override
    protected void destroyInternal() {
		GLSMFramebuffer.glDeleteFramebuffers(getGlId());
	}

	public int getStatus() {
		bind();
		return GLSMFramebuffer.glCheckFramebufferStatus(GL30.GL_FRAMEBUFFER);
	}

	public boolean isComplete() {
		return getStatus() == GL30.GL_FRAMEBUFFER_COMPLETE;
	}

	public int getId() {
		return getGlId();
	}
}
