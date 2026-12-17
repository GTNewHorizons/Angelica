package net.coderbot.iris.pipeline.transform.parameter;

import net.coderbot.iris.pipeline.transform.Patch;
import net.coderbot.iris.shaderpack.texture.TextureStage;
import org.embeddedt.embeddium.impl.render.chunk.vertex.format.ChunkVertexType;
import org.embeddedt.embeddium.impl.render.chunk.vertex.format.VertexFetchMode;

public class CeleritasTerrainParameters extends Parameters {
	public final ChunkVertexType vertexType;
	public final VertexFetchMode vertexFetchMode;
	// WARNING: adding new fields requires updating hashCode and equals methods!

	public CeleritasTerrainParameters(Patch patch, ChunkVertexType vertexType, VertexFetchMode vertexFetchMode) {
		super(patch, null);
		this.vertexType = vertexType;
		this.vertexFetchMode = vertexFetchMode;
	}

	@Override
	public TextureStage getTextureStage() {
		return TextureStage.GBUFFERS_AND_SHADOW;
	}

	@Override
	public int hashCode() {
		final int prime = 31;
		int result = super.hashCode();
		result = prime * result + vertexType.hashCode();
		result = prime * result + vertexFetchMode.hashCode();
		return result;
	}

	@Override
	public boolean equals(Object obj) {
		if (this == obj)
			return true;
		if (!super.equals(obj))
			return false;
		final CeleritasTerrainParameters other = (CeleritasTerrainParameters) obj;
		return vertexType == other.vertexType && vertexFetchMode == other.vertexFetchMode;
	}
}
