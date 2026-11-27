package dev.hydrogen.mc;

import dev.hydrogen.core.Hydrogen;
import net.minecraft.client.Minecraft;

import java.util.Locale;

/**
 * Pure-client {@code /hydrogen} (alias {@code /hy}) command handler.
 *
 * Intercepted before the client sends a command packet, so it requires zero
 * Fabric API / NeoForge command boilerplate and works seamlessly on multiplayer
 * servers as well as singleplayer worlds.
 */
public final class HydrogenCommands {
	private HydrogenCommands() {
	}

	/**
	 * @param rawCommand command string without the leading slash
	 * @return true when handled by Hydrogen (caller should cancel sending to server)
	 */
	public static boolean tryHandle(Minecraft mc, String rawCommand) {
		if (rawCommand == null) {
			return false;
		}

		String trimmed = rawCommand.trim();

		if (trimmed.isEmpty()) {
			return false;
		}

		String[] parts = trimmed.split("\\s+");
		String root = parts[0].toLowerCase(Locale.ROOT);

		if (!"hydrogen".equals(root) && !"hy".equals(root)) {
			return false;
		}

		Hydrogen h = Hydrogen.get();

		if (h == null) {
			ClientBridge.sendChat(mc, "[Hydrogen] Core is not initialized.");
			return true;
		}

		String sub = parts.length >= 2 ? parts[1].toLowerCase(Locale.ROOT) : "status";

		switch (sub) {
			case "status", "stats", "info" -> {
				for (String line : h.statusLines()) {
					ClientBridge.sendChat(mc, line);
				}
			}
			case "compat", "compatibility", "mods" -> {
				for (String line : h.compatLines()) {
					ClientBridge.sendChat(mc, line);
				}
			}
			case "benchmark", "recalibrate", "cal" -> {
				h.calibrator().request(System.currentTimeMillis());
				ClientBridge.sendChat(mc, "[Hydrogen] Re-running silent 5s hardware calibration pass...");
			}
			case "reload" -> {
				h.config().reload();
				h.budget().refresh();
				ClientBridge.sendChat(mc, "[Hydrogen] Reloaded config/hydrogen.properties.");
			}
			case "toggle" -> handleToggle(mc, h, parts.length >= 3 ? parts[2].toLowerCase(Locale.ROOT) : "");
			default -> {
				ClientBridge.sendChat(mc, "=== Hydrogen Commands ===");
				ClientBridge.sendChat(mc, "/hydrogen status     - Live FPS, DRS/CAS, VRAM, CPU, GC & culling stats");
				ClientBridge.sendChat(mc, "/hydrogen compat     - Mod compatibility report & stepped-aside hooks");
				ClientBridge.sendChat(mc, "/hydrogen benchmark  - Re-run the 5-second calibration pass");
				ClientBridge.sendChat(mc, "/hydrogen reload     - Reload config/hydrogen.properties");
				ClientBridge.sendChat(mc, "/hydrogen toggle <all|drs|cas|cull|occlusion|leaves|shadows|particles|idle|sim|f3>");
			}
		}

		return true;
	}

	private static void handleToggle(Minecraft mc, Hydrogen h, String target) {
		String key = switch (target) {
			case "all", "master" -> "enabled";
			case "drs" -> "drs.enabled";
			case "cas" -> "drs.cas.enabled";
			case "cull", "subpixel" -> "cull.subpixel.enabled";
			case "occlusion", "wall" -> "cull.occlusion.enabled";
			case "leaves" -> "cull.leaves.enabled";
			case "shadows" -> "cull.shadows.enabled";
			case "particles" -> "particle.budget.enabled";
			case "idle" -> "idle.enabled";
			case "sim", "simulation" -> "sim.dynamic.enabled";
			case "f3", "hud" -> "hud.f3.enabled";
			default -> null;
		};

		if (key == null) {
			ClientBridge.sendChat(mc, "[Hydrogen] Unknown toggle '" + target
					+ "'. Valid: all, drs, cas, cull, occlusion, leaves, shadows, particles, idle, sim, f3");
			return;
		}

		boolean next = !h.config().bool(key);
		h.config().override(key, String.valueOf(next));
		h.budget().refresh();

		if ("drs.enabled".equals(key) && !next) {
			h.resolution().reset();
		}

		ClientBridge.sendChat(mc, "[Hydrogen] Session toggle " + key + " -> " + (next ? "ON" : "OFF")
				+ " (not written to config)");
	}
}
