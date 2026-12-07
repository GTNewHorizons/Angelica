package com.gtnewhorizons.angelica.rendering.celeritas;

import static org.taumc.celeritas.lwjgl.LWJGLServiceProvider.LWJGL;
import static org.taumc.celeritas.lwjgl.LWJGLServiceProvider.POINTER_SIZE;

import org.embeddedt.embeddium.impl.gl.device.CommandList;
import org.embeddedt.embeddium.impl.gl.device.DirectMultiDrawBatch;
import org.embeddedt.embeddium.impl.gl.device.DrawCommandList;
import org.embeddedt.embeddium.impl.gl.tessellation.GlIndexType;
import org.embeddedt.embeddium.impl.gl.tessellation.GlPrimitiveType;
import org.embeddedt.embeddium.impl.gl.tessellation.GlTessellation;

public final class IndividualDraws {
    private IndividualDraws() {}

    public static void execute(CommandList commandList, DirectMultiDrawBatch direct, GlTessellation tessellation, GlPrimitiveType primitiveType) {
        try (DrawCommandList ignored = commandList.beginTessellating(tessellation)) {
            final int mode = primitiveType.getId();
            final int type = GlIndexType.UNSIGNED_INT.getFormatId();
            final int commands = direct.size();

            for (int i = 0; i < commands; i++) {
                final int count = LWJGL.memGetInt(direct.pElementCount + (long) i * Integer.BYTES);
                LWJGL.glDrawElementsBaseVertex(mode, count, type, LWJGL.memGetAddress(direct.pElementPointer + (long) i * POINTER_SIZE), LWJGL.memGetInt(direct.pBaseVertex + (long) i * Integer.BYTES));
            }
        }
    }
}
