package dev.hydrogen.mc;

import dev.hydrogen.core.Hydrogen;
import dev.hydrogen.core.hw.GpuInfo;
import dev.hydrogen.mc.gl.DisplayProbe;
import dev.hydrogen.mc.gl.VramProbe;
import dev.hydrogen.mc.mixin.ParticleEngineAccessor;
import dev.hydrogen.mc.ui.HydrogenConfigScreen;
import net.minecraft.ChatFormatting;
import net.minecraft.SharedConstants;
import net.minecraft.client.Camera;
import net.minecraft.client.GraphicsStatus;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.particle.Particle;
import net.minecraft.client.particle.ParticleEngine;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.HoverEvent;
import net.minecraft.world.phys.Vec3;

import java.util.Queue;

/** Client accessors for 1.20.x and 1.21.1, the OpenGL render-target era. */
public final class ClientBridge {
	private ClientBridge() {
	}

	public static boolean screenOpen(Minecraft mc) {
		return mc.screen != null;
	}

	public static void openScreen(Minecraft mc, Screen screen) {
		if (mc != null) {
			mc.setScreen(screen);
		}
	}

	public static void openConfigScreen(Minecraft mc, Screen parent) {
		openScreen(mc, new HydrogenConfigScreen(parent));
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

	public static void sendCopyableChat(Minecraft mc, String label, String copyValue, String hoverText) {
		if (mc == null || mc.gui == null || mc.gui.getChat() == null) {
			return;
		}

		Component comp = Component.literal(label).withStyle(style -> style
				.withColor(ChatFormatting.AQUA)
				.withUnderlined(true)
				.withClickEvent(new ClickEvent(ClickEvent.Action.COPY_TO_CLIPBOARD, copyValue))
				.withHoverEvent(new HoverEvent(HoverEvent.Action.SHOW_TEXT, Component.literal(hoverText))));
		mc.gui.getChat().addMessage(comp);
	}

	public static boolean setClipboard(Minecraft mc, String text) {
		try {
			if (mc != null && mc.keyboardHandler != null) {
				mc.keyboardHandler.setClipboard(text);
				return true;
			}
		} catch (Throwable ignored) {
		}

		return false;
	}

	public static String minecraftVersion() {
		try {
			return SharedConstants.getCurrentVersion().getName();
		} catch (Throwable ignored) {
			return "unknown";
		}
	}

	public static String sessionUsername(Minecraft mc) {
		try {
			return mc != null && mc.getUser() != null ? mc.getUser().getName() : "";
		} catch (Throwable ignored) {
			return "";
		}
	}

	public static String sessionUuid(Minecraft mc) {
		try {
			if (mc != null && mc.getUser() != null && mc.getUser().getProfileId() != null) {
				return mc.getUser().getProfileId().toString();
			}
		} catch (Throwable ignored) {
		}

		return "";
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
