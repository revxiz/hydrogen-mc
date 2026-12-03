package dev.hydrogen.mc;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import dev.hydrogen.core.Hydrogen;
import dev.hydrogen.core.diag.JvmAdvisor;
import dev.hydrogen.core.hud.MiniHudModel;
import net.minecraft.client.Minecraft;

import java.util.Locale;

/**
 * Pure-client {@code /hydrogen} (alias {@code /hy}) command handler.
 *
 * Registers full Brigadier literal trees directly into the client's
 * {@code CommandDispatcher} (giving proper tab completion and white/cyan syntax
 * highlighting with zero Fabric API / NeoForge command boilerplate) and
 * intercepts execution across normal chat submit AND clickable chat links before
 * any packet leaves the client.
 */
public final class HydrogenCommands {
	private static final String[] TOGGLE_TARGETS = {
			"all", "drs", "cas", "cull", "occlusion", "leaves", "shadows",
			"particles", "idle", "sim", "f3", "f3detail", "hud", "minihud",
			"bottleneck", "cputhrottle", "profile", "batterysaver", "stutterlog"
	};

	private static final String[] HUD_ARGS = {
			"on", "off", "toggle", "top_left", "top_right", "bottom_left", "bottom_right"
	};

	private HydrogenCommands() {
	}

	/**
	 * Registers {@code /hydrogen} and {@code /hy} Brigadier nodes into the client
	 * dispatcher so Minecraft shows tab-completion and valid command highlighting
	 * instead of "Unknown or incomplete command".
	 */
	public static <S> void registerNodes(CommandDispatcher<S> dispatcher) {
		if (dispatcher == null) {
			return;
		}

		registerRoot(dispatcher, "hydrogen");
		registerRoot(dispatcher, "hy");
	}

	private static <S> void registerRoot(CommandDispatcher<S> dispatcher, String name) {
		LiteralArgumentBuilder<S> root = LiteralArgumentBuilder.<S>literal(name).executes(ctx -> 1);

		for (String leaf : new String[] {
				"status", "stats", "info",
				"config", "settings", "ui", "gui",
				"memory", "mem", "gc",
				"doctor", "diagnose", "check",
				"compat", "compatibility", "mods",
				"report",
				"reload",
				"resetbaseline",
				"help"
		}) {
			root.then(LiteralArgumentBuilder.<S>literal(leaf).executes(ctx -> 1));
		}

		LiteralArgumentBuilder<S> stutters = LiteralArgumentBuilder.<S>literal("stutters").executes(ctx -> 1);
		stutters.then(LiteralArgumentBuilder.<S>literal("clear").executes(ctx -> 1));
		root.then(stutters);

		LiteralArgumentBuilder<S> benchmark = LiteralArgumentBuilder.<S>literal("benchmark").executes(ctx -> 1);
		benchmark.then(LiteralArgumentBuilder.<S>literal("reset").executes(ctx -> 1));
		root.then(benchmark);
		root.then(LiteralArgumentBuilder.<S>literal("recalibrate").executes(ctx -> 1));

		LiteralArgumentBuilder<S> hud = LiteralArgumentBuilder.<S>literal("hud").executes(ctx -> 1);

		for (String arg : HUD_ARGS) {
			hud.then(LiteralArgumentBuilder.<S>literal(arg).executes(ctx -> 1));
		}

		root.then(hud);

		LiteralArgumentBuilder<S> toggle = LiteralArgumentBuilder.<S>literal("toggle").executes(ctx -> 1);

		for (String target : TOGGLE_TARGETS) {
			toggle.then(LiteralArgumentBuilder.<S>literal(target).executes(ctx -> 1));
		}

		root.then(toggle);

		dispatcher.register(root);
	}

	/**
	 * @param rawCommand command string (with or without leading slash)
	 * @return true when handled by Hydrogen (caller should cancel sending to server)
	 */
	public static boolean tryHandle(Minecraft mc, String rawCommand) {
		if (rawCommand == null) {
			return false;
		}

		String trimmed = rawCommand.trim();

		if (trimmed.startsWith("/")) {
			trimmed = trimmed.substring(1).trim();
		}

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
			case "memory", "mem", "gc" -> {
				for (String line : h.memoryLines()) {
					ClientBridge.sendChat(mc, line);
				}
			}
			case "stutters", "stutter", "hitches" -> {
				if (parts.length >= 3 && "clear".equalsIgnoreCase(parts[2])) {
					h.stutters().reset();
					ClientBridge.sendChat(mc, "[Hydrogen] Cleared recorded stutter history.");
				} else {
					for (String line : h.stutterLines()) {
						ClientBridge.sendChat(mc, line);
					}
				}
			}
			case "doctor", "diagnose", "check" -> {
				JvmAdvisor.Advice advice = h.doctorAdvice();

				for (String line : h.doctorLines(advice)) {
					ClientBridge.sendChat(mc, line);
				}

				ClientBridge.sendCopyableChat(mc,
						"[Hydrogen] Click here to copy recommended JVM flags",
						advice.recommendedFlags(),
						"Copy tailored JVM arguments to clipboard:\n" + advice.recommendedFlags());
			}
			case "hud", "overlay" -> handleHud(mc, h, parts.length >= 3 ? parts[2].toLowerCase(Locale.ROOT) : "toggle");
			case "report", "bugreport" -> {
				String notice = HydrogenClient.exportBugReport(mc);
				ClientBridge.sendChat(mc, "[Hydrogen] " + notice);
			}
			case "config", "settings", "ui", "gui" -> {
				// Defer to the next client tick so closing ChatScreen never dismisses the config screen.
				HydrogenClient.requestConfigScreen();
			}
			case "benchmark", "recalibrate", "cal" -> {
				if (parts.length >= 3 && "reset".equalsIgnoreCase(parts[2])) {
					h.calibrator().resetAndRecalibrate(System.currentTimeMillis());
					ClientBridge.sendChat(mc, "[Hydrogen] Cleared saved baseline and started a fresh settled calibration pass...");
				} else {
					h.calibrator().request(System.currentTimeMillis());
					ClientBridge.sendChat(mc, "[Hydrogen] Re-running silent settled calibration pass...");
				}
			}
			case "resetbaseline" -> {
				h.calibrator().resetAndRecalibrate(System.currentTimeMillis());
				ClientBridge.sendChat(mc, "[Hydrogen] Cleared saved baseline and started a fresh settled calibration pass...");
			}
			case "reload" -> {
				h.config().reload();
				h.syncConflictGuardFlag();
				h.budget().refresh();
				ClientBridge.sendChat(mc, "[Hydrogen] Reloaded config/hydrogen.properties.");
			}
			case "toggle" -> handleToggle(mc, h, parts.length >= 3 ? parts[2].toLowerCase(Locale.ROOT) : "");
			default -> {
				ClientBridge.sendChat(mc, "=== Hydrogen Commands (/hydrogen or /hy) ===");
				ClientBridge.sendChat(mc, "/hydrogen config           - Open the in-game configuration screen");
				ClientBridge.sendChat(mc, "/hydrogen status           - Live FPS, 1% low, bottleneck, profile, DRS, VRAM & GC");
				ClientBridge.sendChat(mc, "/hydrogen hud [on|off|pos] - Toggle or move the live Mini-HUD & frametime graph");
				ClientBridge.sendChat(mc, "/hydrogen doctor           - Live JVM audit & Java 25 flag generator (clickable copy)");
				ClientBridge.sendChat(mc, "/hydrogen report           - Copy anonymized Markdown bug report to clipboard");
				ClientBridge.sendChat(mc, "/hydrogen memory           - Collector mode, Old Gen %, alloc MB/s & GC pauses");
				ClientBridge.sendChat(mc, "/hydrogen stutters [clear] - Recent frame hitches with root-cause attribution");
				ClientBridge.sendChat(mc, "/hydrogen compat           - Mod-Conflict Auto-Guard report & stepped-aside hooks");
				ClientBridge.sendChat(mc, "/hydrogen benchmark [reset]- Re-run calibration (add 'reset' to clear saved baseline)");
				ClientBridge.sendChat(mc, "/hydrogen reload           - Reload config/hydrogen.properties");
				ClientBridge.sendChat(mc, "/hydrogen toggle <all|drs|cas|cull|occlusion|leaves|shadows|particles|idle|sim|f3|f3detail|hud|bottleneck|cputhrottle|profile|stutterlog>");
			}
		}

		return true;
	}

	private static void handleHud(Minecraft mc, Hydrogen h, String arg) {
		switch (arg) {
			case "on", "true", "enable" -> {
				h.config().set("hud.overlay.enabled", "true");
				h.config().save();
				h.budget().refresh();
				ClientBridge.sendChat(mc, "[Hydrogen] Mini-HUD enabled (" + h.tuning().miniHudPosition().configValue() + ").");
			}
			case "off", "false", "disable" -> {
				h.config().set("hud.overlay.enabled", "false");
				h.config().save();
				h.budget().refresh();
				ClientBridge.sendChat(mc, "[Hydrogen] Mini-HUD disabled.");
			}
			case "toggle" -> HydrogenClient.toggleMiniHud(mc, true);
			case "top_left", "tl", "topleft",
					"top_right", "tr", "topright",
					"bottom_left", "bl", "bottomleft",
					"bottom_right", "br", "bottomright" -> {
				MiniHudModel.Position pos = MiniHudModel.Position.parse(arg);
				h.config().set("hud.overlay.position", pos.configValue());
				h.config().set("hud.overlay.enabled", "true");
				h.config().save();
				h.budget().refresh();
				ClientBridge.sendChat(mc, "[Hydrogen] Mini-HUD moved to " + pos.configValue() + ".");
			}
			default -> ClientBridge.sendChat(mc,
					"[Hydrogen] Usage: /hydrogen hud [on|off|toggle|top_left|top_right|bottom_left|bottom_right]");
		}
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
			case "batterysaver", "battery" -> "idle.batterySaver";
			case "sim", "simulation" -> "sim.dynamic.enabled";
			case "f3" -> "hud.f3.enabled";
			case "f3detail", "f3+" -> "hud.f3.detailed";
			case "hud", "minihud", "overlay" -> "hud.overlay.enabled";
			case "bottleneck" -> "governor.bottleneck.enabled";
			case "cputhrottle" -> "governor.cpuThrottle.enabled";
			case "profile", "profiles", "activity" -> "profile.activity.enabled";
			case "stutterlog", "stutters" -> "diagnostics.stutterLog.enabled";
			default -> null;
		};

		if (key == null) {
			ClientBridge.sendChat(mc, "[Hydrogen] Unknown toggle '" + target
					+ "'. Valid: all, drs, cas, cull, occlusion, leaves, shadows, particles, idle, batterysaver, sim, f3, f3detail, hud, bottleneck, cputhrottle, profile, stutterlog");
			return;
		}

		boolean next = !h.config().bool(key);
		h.config().override(key, String.valueOf(next));
		h.budget().refresh();

		if ("drs.enabled".equals(key) && !next) {
			h.resolution().reset();
		}

		if ("governor.cpuThrottle.enabled".equals(key) && !next) {
			h.cpuThrottle().reset();
		}

		ClientBridge.sendChat(mc, "[Hydrogen] Session toggle " + key + " -> " + (next ? "ON" : "OFF")
				+ " (not written to config)");
	}
}
