package dev.hydrogen.mc;

import dev.hydrogen.core.hw.GpuInfo;
import dev.hydrogen.mc.gl.VramProbe;
import dev.hydrogen.mc.mixin.ParticleEngineAccessor;
import dev.hydrogen.mc.ui.HydrogenConfigScreen;
import net.minecraft.ChatFormatting;
import net.minecraft.SharedConstants;
import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.particle.ParticleEngine;
import net.minecraft.client.particle.ParticleGroup;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.HoverEvent;
import net.minecraft.world.phys.Vec3;

/** Client accessors for 26.2: screen and hud chat moved onto Gui. */
public final class ClientBridge {
	private ClientBridge() {
	}

	public static boolean screenOpen(Minecraft mc) {
		return mc.gui.screen() != null;
	}

	public static void openScreen(Minecraft mc, Screen screen) {
		if (mc != null && mc.gui != null) {
			mc.gui.setScreen(screen);
		}
	}

	public static void openConfigScreen(Minecraft mc, Screen parent) {
		openScreen(mc, new HydrogenConfigScreen(parent));
	}

	public static long windowHandle(Minecraft mc) {
		return mc.getWindow().handle();
	}

	public static boolean isWindowFocused(Minecraft mc) {
		return mc.isWindowActive();
	}

	public static boolean isWindowMinimized(Minecraft mc) {
		return mc.getWindow().isIconified();
	}

	public static void sendChat(Minecraft mc, String message) {
		if (mc != null && mc.gui != null && mc.gui.hud != null && mc.gui.hud.getChat() != null) {
			mc.gui.hud.getChat().addClientSystemMessage(Component.literal(message));
		}
	}

	public static void sendCopyableChat(Minecraft mc, String label, String copyValue, String hoverText) {
		if (mc == null || mc.gui == null || mc.gui.hud == null || mc.gui.hud.getChat() == null) {
			return;
		}

		Component comp = Component.literal(label).withStyle(style -> style
				.withColor(ChatFormatting.AQUA)
				.withUnderlined(true)
				.withClickEvent(new ClickEvent.CopyToClipboard(copyValue))
				.withHoverEvent(new HoverEvent.ShowText(Component.literal(hoverText))));
		mc.gui.hud.getChat().addClientSystemMessage(comp);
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
			return SharedConstants.getCurrentVersion().name();
		} catch (Throwable ignored) {
			return "26.2";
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

		for (ParticleGroup<?> g : acc.hydrogen$particles().values()) {
			total += g.size();
		}

		return total;
	}

	public static void resumeChunkMeshing(Minecraft mc) {
		if (mc != null && mc.levelRenderer != null
				&& mc.levelRenderer.sectionRenderDispatcher() instanceof ChunkMeshingControl ctrl) {
			ctrl.hydrogen$resumeMeshing();
		}
	}

	/** Fills x, y, z, yaw, pitch of the live camera. False before the first frame. */
	public static boolean camera(Minecraft mc, double[] out) {
		Camera cam = mc.gameRenderer.mainCamera();

		if (cam == null || !cam.isInitialized()) {
			return false;
		}

		Vec3 pos = cam.position();
		out[0] = pos.x;
		out[1] = pos.y;
		out[2] = pos.z;
		out[3] = cam.yRot();
		out[4] = cam.xRot();
		return true;
	}

	public static GpuInfo probeGpu(VramProbe probe, boolean vulkanMod) {
		return probe.probe(vulkanMod);
	}

	/** Improved transparency still draws through full-size targets. */
	public static boolean fabulous(Minecraft mc) {
		return mc.options.improvedTransparency().get();
	}
}
