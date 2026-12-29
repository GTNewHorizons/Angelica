/*
 * This file is part of FalseTweaks.
 *
 * Copyright (C) 2022-2024 FalsePattern
 * All Rights Reserved
 *
 * Modifications by Angelica in accordance with LGPL v3.0
 *
 * The above copyright notice and this permission notice shall be included
 * in all copies or substantial portions of the Software.
 *
 * FalseTweaks is free software: you can redistribute it and/or modify
 * it under the terms of the GNU Lesser General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * FalseTweaks is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the
 * GNU Lesser General Public License for more details.
 *
 * You should have received a copy of the GNU Lesser General Public License
 * along with FalseTweaks. If not, see <https://www.gnu.org/licenses/>.
 */

package com.gtnewhorizons.angelica.rendering.items;

import com.gtnewhorizon.gtnhlib.client.renderer.DirectTessellator;
import com.gtnewhorizon.gtnhlib.client.renderer.TessellatorManager;
import com.gtnewhorizon.gtnhlib.client.renderer.vao.IVertexArrayObject;
import com.gtnewhorizon.gtnhlib.client.renderer.vao.IndexBuffer;
import com.gtnewhorizon.gtnhlib.client.renderer.vao.VAOManager;
import com.gtnewhorizon.gtnhlib.client.renderer.vertex.DefaultVertexFormat;
import com.gtnewhorizon.gtnhlib.client.renderer.vertex.VertexFormat;
import com.gtnewhorizons.angelica.config.AngelicaConfig;
import com.gtnewhorizons.angelica.glsm.streaming.ExtendedVertexFormats;
import com.gtnewhorizons.angelica.rendering.tesr.MeshBuffer;

import net.minecraft.client.Minecraft;
import net.minecraft.client.resources.IReloadableResourceManager;
import org.lwjgl.opengl.GL11;

import java.nio.ByteBuffer;

import static com.gtnewhorizon.gtnhlib.bytebuf.MemoryUtilities.memAddress0;

public class ItemRenderListManager {

    private static final ItemPropCache<CachedVBO> vboCache = new ItemPropCache<>(() -> AngelicaConfig.itemRendererCacheSize, CachedVBO::new, CachedVBO::delete);
    private static ByteBuffer widened;

    public static CachedVBO pre(float minU, float minV, float maxU, float maxV, int widthSubdivisions, int heightSubdivisions, float thickness) {
        final CachedVBO hit = vboCache.get(minU, minV, maxU, maxV, widthSubdivisions, heightSubdivisions, thickness);
        if (hit != null) {
            hit.render();
            return null;
        }
        return vboCache.insert();
    }

    public static void post(DirectTessellator tessellator, CachedVBO vbo) {
        vbo.allocate(tessellator);
        TessellatorManager.stopCapturingDirect();
        vbo.vertexBuffer.render();
    }

    public static void registerReloadListener(){
        IReloadableResourceManager resourceManager = (IReloadableResourceManager) Minecraft.getMinecraft()
            .getResourceManager();
        resourceManager.registerReloadListener(_ -> clearCache());
    }

    public static void clearCache() {
        vboCache.clear();
    }

    public static final class CachedVBO {
        private final VertexFormat format;
        private final IVertexArrayObject vertexBuffer;
        private final IndexBuffer ebo;

        public CachedVBO() {
            this.format = ExtendedVertexFormats.captured(DefaultVertexFormat.POSITION_TEXTURE_NORMAL);
            this.ebo = new IndexBuffer();
            this.vertexBuffer = VAOManager.createMutableVAO(format, GL11.GL_TRIANGLES, ebo);
        }

        private void allocate(DirectTessellator tessellator) {
            if (format == DefaultVertexFormat.POSITION_TEXTURE_NORMAL) {
                tessellator.allocateToVBO(vertexBuffer, ebo);
                return;
            }
            final int vertexCount = tessellator.getVertexCount();
            final ByteBuffer packed = tessellator.getWriteBuffer();
            final int bytes = vertexCount * format.getVertexSize();
            widened = MeshBuffer.ensureCapacity(widened, bytes, false);
            widened.clear().limit(bytes);
            final long address = memAddress0(widened);
            ExtendedVertexFormats.widen(DefaultVertexFormat.POSITION_TEXTURE_NORMAL, memAddress0(packed) + packed.position(), address, vertexCount);
            ExtendedVertexFormats.writeExtras(format, address, vertexCount, tessellator.getDrawMode(), true);
            vertexBuffer.getVBO().allocate(widened, vertexCount / 4 * 6);
            ebo.upload(vertexCount);
        }

        private void render() {
            vertexBuffer.render();
        }

        private void delete() {
            // EBO gets deleted by vertexBuffer.delete()
            vertexBuffer.delete();
        }
    }

}
