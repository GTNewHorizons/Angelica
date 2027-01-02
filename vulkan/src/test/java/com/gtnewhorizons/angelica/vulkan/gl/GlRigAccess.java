package com.gtnewhorizons.angelica.vulkan.gl;

import com.gtnewhorizons.angelica.glsm.GLStateManager;
import com.gtnewhorizons.angelica.glsm.backend.WindowOutput;
import com.gtnewhorizons.angelica.glsm.testutil.Reflect;
import com.gtnewhorizons.angelica.vulkan.pipeline.RenderTargets;
import com.gtnewhorizons.angelica.vulkan.present.SwapchainPresenter;
import com.gtnewhorizons.angelica.vulkan.resource.BufferObject;
import com.gtnewhorizons.angelica.vulkan.resource.BufferVersion;
import com.gtnewhorizons.angelica.vulkan.resource.ImageVersion;
import org.lwjgl.opengl.GLCapabilities;

import java.lang.reflect.Field;
import java.util.Arrays;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.atomic.AtomicBoolean;

public final class GlRigAccess {

    private GlRigAccess() {}

    public static BufferObject buffer(VulkanSession session, int buffer) {
        return session.buffers.get(buffer);
    }

    public static BufferVersion version(VulkanSession session, int buffer) {
        return buffer(session, buffer).current();
    }

    public static Set<String> flags(GLCapabilities capabilities) {
        final Set<String> flags = new TreeSet<>();
        for (Field flag : GLCapabilities.class.getFields()) {
            if ((flag.getName().startsWith("OpenGL") || flag.getName().startsWith("GL_")) && Boolean.TRUE.equals(Reflect.get(capabilities, flag.getName()))) flags.add(flag.getName());
        }
        return flags;
    }

    public static RenderTargets drawTargets(VulkanSession session) {
        return session.framebuffers.draw(GLStateManager.ctx(), GLStateManager.ctx().drawFramebuffer);
    }

    public static long frameNumber(VulkanSession session) {
        return session.recorder().recorder.frameNumber();
    }

    public static Object newPasses(VulkanSession session) {
        return new InternalPasses(session);
    }

    public static SwapchainPresenter presenter(VulkanSession session) {
        return Reflect.get(session.frames, "presenter");
    }

    public static SwapchainPresenter presenter(WindowOutput output) {
        return Reflect.get(output, "presenter");
    }

    public static ImageVersion picture(WindowOutput output) {
        return Reflect.get(output, "picture");
    }

    public static Object imageBeingPresented(VulkanSession session) {
        return Reflect.get(session.recorders, "presenting");
    }

    public static boolean isAlone(VulkanSession session) {
        return session.recorder().recorder.isAlone();
    }

    public static void forgetSharedContexts(VulkanSession session) {
        final Contexts contexts = session.contexts;
        contexts.retireShared();
        for (int unused = Reflect.<Integer>get(contexts, "neverEntered"); unused > 0; unused--) {
            session.recorders.sharedContextDestroyed();
        }
        Reflect.set(contexts, "neverEntered", 0);
        final Object[] all = Reflect.get(contexts, "contexts");
        final Object[] rest = Arrays.stream(all).filter(held -> !Reflect.<Boolean>get(held, "shared") || Reflect.<Boolean>get(held, "counted")).toArray(n -> Arrays.copyOf(all, n));
        Reflect.set(contexts, "contexts", rest);
    }

    public static void forgetOutOfMemory() {
        Reflect.<AtomicBoolean>getStatic(GlErrors.class, "OUT_OF_MEMORY_REPORTED").set(false);
    }

    public static ImageVersion image(VulkanSession session, int texture) {
        return session.textures.get(texture).chainImage();
    }
}
