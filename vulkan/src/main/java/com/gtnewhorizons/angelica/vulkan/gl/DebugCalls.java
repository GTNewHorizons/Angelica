package com.gtnewhorizons.angelica.vulkan.gl;

import com.gtnewhorizons.angelica.glsm.backend.DebugMessageHandler;
import com.gtnewhorizons.angelica.glsm.backend.GLDebugMessageListener;
import com.gtnewhorizons.angelica.gpu.debug.DebugMessageRelay;
import com.gtnewhorizons.angelica.spirv.object.ShaderObject;
import com.gtnewhorizons.angelica.vulkan.debug.DebugGroups;
import com.gtnewhorizons.angelica.vulkan.debug.DebugNames;
import com.gtnewhorizons.angelica.vulkan.debug.RepeatLimit;
import com.gtnewhorizons.angelica.vulkan.resource.BufferObject;
import com.gtnewhorizons.angelica.vulkan.resource.BufferVersion;
import com.gtnewhorizons.angelica.vulkan.resource.ImageVersion;
import com.gtnewhorizons.angelica.vulkan.shader.StageLayout;
import com.gtnewhorizons.angelica.vulkan.shader.VulkanProgram;
import org.jetbrains.annotations.Nullable;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL43;
import org.lwjgl.system.MemoryUtil;
import org.lwjgl.vulkan.VK10;

final class DebugCalls {

    private final VulkanSession session;
    private final boolean toolAttached = DebugNames.enabled();
    private volatile @Nullable GLDebugMessageListener listener;

    DebugCalls(VulkanSession session) {
        this.session = session;
    }

    void label(int identifier, int name, @Nullable CharSequence label) {
        final String text = label == null ? "" : label.toString();
        switch (identifier) {
            case GL43.GL_PROGRAM -> {
                final VulkanProgram program = session.programs.get(name);
                if (program != null) program.label = text;
            }
            case GL43.GL_SHADER -> {
                final ShaderObject<StageLayout> shader = session.programs.shader(name);
                if (shader != null) shader.label = text;
            }
            case GL43.GL_BUFFER -> {
                final BufferObject buffer = session.buffers.get(name);
                final BufferVersion version = buffer == null ? null : buffer.current();
                if (version != null) DebugNames.name(VK10.VK_OBJECT_TYPE_BUFFER, version.handle(), text);
            }
            case GL11.GL_TEXTURE -> {
                final TextureObject texture = session.textures.get(name);
                final ImageVersion image = texture == null ? null : texture.chainImage();
                if (image != null) DebugNames.name(VK10.VK_OBJECT_TYPE_IMAGE, image.handle(), text);
            }
            default -> {}
        }
    }

    String label(int identifier, int name) {
        if (identifier == GL43.GL_PROGRAM) {
            final VulkanProgram program = session.programs.get(name);
            return program == null ? "" : program.label;
        }
        if (identifier == GL43.GL_SHADER) {
            final ShaderObject<StageLayout> shader = session.programs.shader(name);
            return shader == null ? "" : shader.label;
        }
        throw new UnsupportedOperationException("glGetObjectLabel of 0x" + Integer.toHexString(identifier) + ": only programs and shaders keep their label");
    }

    void push(CharSequence message) {
        if (!toolAttached) return;
        final RecorderState r = session.recorder();
        if (r.groups == null) r.groups = new DebugGroups(r.recorder.commands());
        r.groups.push(message.toString());
    }

    void pop() {
        if (!toolAttached) return;
        final DebugGroups open = session.recorder().groups;
        if (open != null) open.pop();
    }

    int setHandler(DebugMessageHandler handler) {
        if (!toolAttached) return 0;
        final RepeatLimit repeats = new RepeatLimit();
        listen((source, type, id, severity, length, message, _) -> {
            if (severity != GL43.GL_DEBUG_SEVERITY_HIGH || source == GL43.GL_DEBUG_SOURCE_API) return;
            final String text = MemoryUtil.memUTF8(message, length);
            if (repeats.count(true, id, text) != 0) handler.handleMessage(source, type, id, severity, text);
        }, 0L);
        return 1;
    }

    int removeHandler() {
        if (!toolAttached) return 0;
        listen(null, 0L);
        return 1;
    }

    void listen(@Nullable GLDebugMessageListener listener, long userParam) {
        this.listener = listener;
        DebugMessageRelay.setListener(listener, userParam);
    }

    void shutdown() {
        DebugMessageRelay.release(listener);
    }

    void insert(int type, CharSequence message) {
        if (toolAttached && type == GL43.GL_DEBUG_TYPE_MARKER) DebugGroups.insert(session.operation().recorder.commands().cmd(), message.toString());
    }
}
