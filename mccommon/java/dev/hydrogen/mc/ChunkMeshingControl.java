package dev.hydrogen.mc;

/** Duck interface on ChunkRenderDispatcher / SectionRenderDispatcher to wake meshing after idle pause. */
public interface ChunkMeshingControl {
	void hydrogen$resumeMeshing();
}
