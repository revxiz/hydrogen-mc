package dev.hydrogen.mc;

import net.minecraft.client.Minecraft;

/** Wakes the 1.20.1 ChunkRenderDispatcher after idle meshing pause ends. */
public final class ChunkMeshingBridge {
	private ChunkMeshingBridge() {
	}

	public static void resume(Minecraft mc) {
		if (mc != null && mc.levelRenderer != null
				&& mc.levelRenderer.getChunkRenderDispatcher() instanceof ChunkMeshingControl ctrl) {
			ctrl.hydrogen$resumeMeshing();
		}
	}
}
