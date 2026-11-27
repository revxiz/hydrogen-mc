package dev.hydrogen.mc;

import dev.hydrogen.core.Hydrogen;
import dev.hydrogen.core.hw.GpuInfo;
import dev.hydrogen.mc.gl.DisplayProbe;
import dev.hydrogen.mc.gl.VramProbe;
import dev.hydrogen.mc.mixin.ParticleEngineAccessor;
import net.minecraft.client.Camera;
import net.minecraft.client.GraphicsStatus;
import net.minecraft.client.Minecraft;
import net.minecraft.client.particle.Particle;
import net.minecraft.client.particle.ParticleEngine;
import net.minecraft.network.chat.Component;
import net.minecraft.world.phys.Vec3;

import java.util.Queue;

/** Client accessors for 1.20.x and 1.21.1, the OpenGL render-target era. */
public final class ClientBridge {
	private ClientBridge() {
	}

	public static boolean screenOpen(Minecraft mc) {
		return mc.screen != null;
	}

	public static long windowHandle(Minecraft mc) {
		return mc.getWindow().getWindow();
	}

	public static boolean isWindowFocused(Minecraft mc) {
		return mc.isWindowActive();
	}

	public static boolean isWindowMinimized(Minecraft mc) {
		Hydrogen h = Hydrogen.get();

		if (h != null && h.compat().ixeris()) {
			return false;
		}

		return DisplayProbe.isMinimized(windowHandle(mc));
	}

	public static void sendChat(Minecraft mc, String message) {
		if (mc != null && mc.gui != null && mc.gui.getChat() != null) {
			mc.gui.getChat().addMessage(Component.literal(message));
		}
	}

	public static int activeParticleCount(ParticleEngine engine) {
		if (!(engine instanceof ParticleEngineAccessor acc)) {
			return 0;
		}

		int total = 0;

		for (Queue<Particle> q : acc.hydrogen$particles().values()) {
			total += q.size();
		}

		return total;
	}

	public static void resumeChunkMeshing(Minecraft mc) {
		ChunkMeshingBridge.resume(mc);
	}

	/** Fills x, y, z, yaw, pitch of the live camera. False before the first frame. */
	public static boolean camera(Minecraft mc, double[] out) {
		Camera cam = mc.gameRenderer.getMainCamera();

		if (cam == null || !cam.isInitialized()) {
			return false;
		}

		Vec3 pos = cam.getPosition();
		out[0] = pos.x;
		out[1] = pos.y;
		out[2] = pos.z;
		out[3] = cam.getYRot();
		out[4] = cam.getXRot();
		return true;
	}

	public static GpuInfo probeGpu(VramProbe probe, boolean vulkanMod) {
		return probe.probe(vulkanMod);
	}

	/** Fabulous draws through full-size targets a scaled world cannot feed. */
	public static boolean fabulous(Minecraft mc) {
		return mc.options.graphicsMode().get() == GraphicsStatus.FABULOUS;
	}
}
