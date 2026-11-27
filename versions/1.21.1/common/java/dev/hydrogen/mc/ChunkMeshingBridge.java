package dev.hydrogen.mc;

import net.minecraft.client.Minecraft;

/** Wakes the 1.21.1 SectionRenderDispatcher after idle meshing pause ends. */
public final class ChunkMeshingBridge {
	private ChunkMeshingBridge() {
	}

	public static void resume(Minecraft mc) {
		if (mc != null && mc.levelRenderer != null
				&& mc.levelRenderer.getSectionRenderDispatcher() instanceof ChunkMeshingControl ctrl) {
			ctrl.hydrogen$resumeMeshing();
		}
	}
}
