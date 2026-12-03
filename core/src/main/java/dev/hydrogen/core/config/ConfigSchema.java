package dev.hydrogen.core.config;

import dev.hydrogen.core.Hydrogen;
import dev.hydrogen.core.compat.Feature;
import dev.hydrogen.core.gc.GcStats;

import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Structured metadata for the in-game configuration screen.
 *
 * Groups settings into clear categories with plain-English names, descriptions,
 * validation bounds, and live resolved readouts for {@code auto} values so
 * players always see what Hydrogen is actually using on their machine.
 */
public final class ConfigSchema {
	public enum Category {
		RENDERING("Rendering", "DRS, FidelityFX CAS, culling, and visual safeguards"),
		GC("GC & Memory", "Concurrent GC coordination, Old Gen triggers, and VRAM/RAM"),
		CALIBRATION("Calibration", "Settled frametime warm-up, auto recalibration, and baseline"),
		CPU_SIM("CPU & Sim", "Thread pinning, frequency governor, idle caps, and server sim"),
		DIAGNOSTICS("Diagnostics", "F3 telemetry, stutter profiler, logging, and compatibility");

		private final String title;
		private final String subtitle;

		Category(String title, String subtitle) {
			this.title = title;
			this.subtitle = subtitle;
		}

		public String title() {
			return title;
		}

		public String subtitle() {
			return subtitle;
		}
	}

	public enum Kind {
		BOOL,
		TRISTATE,
		CHOICE,
		DECIMAL,
		DECIMAL_OR_AUTO,
		INT,
		INT_OR_AUTO
	}

	public record Option(
			Category category,
			String key,
			String label,
			String description,
			Kind kind,
			double min,
			double max,
			double step,
			List<String> choices) {

		public Option(Category category, String key, String label, String description,
				Kind kind, double min, double max, double step) {
			this(category, key, label, description, kind, min, max, step, List.of());
		}

		public boolean allowAuto() {
			return kind == Kind.TRISTATE || kind == Kind.DECIMAL_OR_AUTO || kind == Kind.INT_OR_AUTO;
		}

		public boolean isNumeric() {
			return kind == Kind.DECIMAL || kind == Kind.DECIMAL_OR_AUTO || kind == Kind.INT || kind == Kind.INT_OR_AUTO;
		}

		public boolean isInteger() {
			return kind == Kind.INT || kind == Kind.INT_OR_AUTO;
		}
	}

	private static final List<Option> ALL;
	private static final Map<Category, List<Option>> BY_CATEGORY;
	private static final Map<String, Feature> KEY_FEATURES;

	static {
		List<Option> list = new ArrayList<>();

		// Rendering
		list.add(opt(Category.RENDERING, "enabled", "Master Switch",
				"Enable or disable all Hydrogen runtime optimisations.", Kind.BOOL, 0, 1, 1));
		list.add(opt(Category.RENDERING, "drs.enabled", "Dynamic Resolution Scaling",
				"Scale the 3D world viewport under GPU/VRAM load while keeping HUD and text native.", Kind.BOOL, 0, 1, 1));
		list.add(opt(Category.RENDERING, "drs.minScale", "DRS Min Scale",
				"Lowest allowed 3D viewport scale factor (0.40 to 1.00).", Kind.DECIMAL, 0.40D, 1.00D, 0.05D));
		list.add(opt(Category.RENDERING, "drs.maxScale", "DRS Max Scale",
				"Upper bound for viewport scaling (normally 1.00 native).", Kind.DECIMAL, 0.50D, 1.00D, 0.05D));
		list.add(opt(Category.RENDERING, "drs.cas.enabled", "FidelityFX CAS Sharpening",
				"Apply AMD FidelityFX Contrast-Adaptive Sharpening after DRS upscaling.", Kind.BOOL, 0, 1, 1));
		list.add(opt(Category.RENDERING, "drs.cas.sharpness", "CAS Sharpness",
				"Sharpening intensity [0.00-1.00] or auto (ramps smoothly with downscale).", Kind.DECIMAL_OR_AUTO, 0.0D, 1.0D, 0.1D));
		list.add(opt(Category.RENDERING, "drs.linearUpscale", "Linear Upscaling",
				"Use smooth bilinear filtering when upscaling (required for CAS).", Kind.BOOL, 0, 1, 1));
		list.add(opt(Category.RENDERING, "drs.allowNewBlaze3d", "Modern Blaze3D/RenderPearl DRS",
				"Allow viewport scaling on Minecraft 1.21.11+ and 26.x backends.", Kind.BOOL, 0, 1, 1));
		list.add(opt(Category.RENDERING, "drs.allowWithSodium", "DRS Alongside Sodium",
				"auto = enabled on OpenGL 1.20-1.21.1, paused on Blaze3D/RenderPearl with Sodium.", Kind.TRISTATE, 0, 1, 1));
		list.add(opt(Category.RENDERING, "compat.disableDrsOnVulkan", "Pause DRS on Vulkan",
				"Skip framebuffer scaling when a Vulkan rendering backend is active.", Kind.BOOL, 0, 1, 1));
		list.add(opt(Category.RENDERING, "drs.spikeGuard", "DRS Spike Guard",
				"Ignore isolated CPU/GC hitches when deciding downshifts; require sustained GPU pressure.", Kind.BOOL, 0, 1, 1));
		list.add(opt(Category.RENDERING, "cull.subpixel.enabled", "Sub-Pixel Culling",
				"Skip distant entities projecting smaller than one physical pixel.", Kind.BOOL, 0, 1, 1));
		list.add(opt(Category.RENDERING, "cull.occlusion.enabled", "Wall Occlusion Culling",
				"Skip entities, block entities, and particles hidden behind solid walls.", Kind.BOOL, 0, 1, 1));
		list.add(opt(Category.RENDERING, "cull.blockEntities.enabled", "Block Entity Culling",
				"Apply sub-pixel and wall occlusion culling to chests, signs, and item frames.", Kind.BOOL, 0, 1, 1));
		list.add(opt(Category.RENDERING, "cull.leaves.enabled", "Depth-2 Leaf Culling",
				"Cull deep interior leaf faces while keeping 2 full outer canopy layers (auto-deferred to Sodium).", Kind.BOOL, 0, 1, 1));
		list.add(opt(Category.RENDERING, "cull.shadows.enabled", "Distant Shadow Culling",
				"Skip distant entity ground shadows to avoid costly voxel shape lookups.", Kind.BOOL, 0, 1, 1));
		list.add(opt(Category.RENDERING, "particle.budget.enabled", "Adaptive Particle Budget",
				"Shed distant/behind-camera particle spawns during heavy explosions or farms.", Kind.BOOL, 0, 1, 1));
		list.add(opt(Category.RENDERING, "particle.cullRender", "Particle Render Culling",
				"Skip rendering particles behind the camera or hidden behind solid walls.", Kind.BOOL, 0, 1, 1));
		list.add(opt(Category.RENDERING, "world.animateTick.enabled", "Ambient Block Tick Thinning",
				"Thin outer-ring ambient block particles during frame spikes or idle.", Kind.BOOL, 0, 1, 1));

		// GC & Memory
		list.add(opt(Category.GC, "gc.enabled", "Proactive GC Coordination",
				"auto = active only on concurrent collectors (ZGC, Shenandoah, or G1 +ExplicitGCInvokesConcurrent). Never freezes STW G1.",
				Kind.TRISTATE, 0, 1, 1));
		list.add(opt(Category.GC, "gc.heapTriggerPercent", "Old Gen Trigger %",
				"Post-GC Old Gen occupancy % required before scheduling a concurrent sweep (or auto).",
				Kind.DECIMAL_OR_AUTO, 30.0D, 92.0D, 5.0D));
		list.add(opt(Category.GC, "gc.minIntervalSeconds", "Min GC Interval (s)",
				"Minimum seconds between Hydrogen GC requests (or auto).",
				Kind.DECIMAL_OR_AUTO, 5.0D, 300.0D, 5.0D));
		list.add(opt(Category.GC, "gc.combatLockoutMs", "Combat Lockout (ms)",
				"Never schedule a GC within this many milliseconds after combat or item use.",
				Kind.INT, 0.0D, 30_000.0D, 1_000.0D));
		list.add(opt(Category.GC, "gc.allowOnScreenOpen", "Collect on Screen Open",
				"Treat open inventory/chest screens as safe windows for concurrent GC.", Kind.BOOL, 0, 1, 1));
		list.add(opt(Category.GC, "gc.allowWhileIdle", "Collect While Standing Still",
				"auto = only when concurrent explicit GC is active.", Kind.TRISTATE, 0, 1, 1));
		list.add(opt(Category.GC, "vram.enabled", "VRAM Texture Eviction",
				"Release long-idle textures before GPU VRAM saturates.", Kind.BOOL, 0, 1, 1));
		list.add(opt(Category.GC, "vram.trimRenderDistance", "VRAM Render Distance Cap",
				"Temporarily cap effective render distance when VRAM is critical without altering options.txt.", Kind.BOOL, 0, 1, 1));
		list.add(opt(Category.GC, "mem.dedupStrings", "NBT String Deduplication",
				"Canonicalize repetitive NBT tag keys to lower GC churn (auto-deferred to FerriteCore/ModernFix).", Kind.BOOL, 0, 1, 1));

		// Calibration
		list.add(opt(Category.CALIBRATION, "calibration.enabled", "Auto Calibration",
				"Measure real warmed-up frametimes on world join to derive machine-specific thresholds.", Kind.BOOL, 0, 1, 1));
		list.add(opt(Category.CALIBRATION, "calibration.warmupSeconds", "Warmup Discard (s)",
				"Minimum seconds discarded after entering a world before stability checks begin.", Kind.DECIMAL, 0.5D, 20.0D, 0.5D));
		list.add(opt(Category.CALIBRATION, "calibration.maxSettleSeconds", "Max Settle Wait (s)",
				"Maximum extra seconds to wait for low-variance settled frametimes before sampling.", Kind.DECIMAL, 0.0D, 60.0D, 1.0D));
		list.add(opt(Category.CALIBRATION, "calibration.settleCv", "Settle Variance (CV)",
				"Relative frametime variance threshold (stddev/mean) required to begin sampling.", Kind.DECIMAL, 0.05D, 0.80D, 0.02D));
		list.add(opt(Category.CALIBRATION, "calibration.seconds", "Sampling Window (s)",
				"Duration of the settled frametime benchmark window.", Kind.DECIMAL, 2.0D, 20.0D, 1.0D));
		list.add(opt(Category.CALIBRATION, "calibration.recalibrateAfterSeconds", "Post-Warmup Recalibrate (s)",
				"Seconds of active play before one silent recalibration pass captures full JIT warm-up (0 disables).", Kind.DECIMAL, 0.0D, 300.0D, 5.0D));
		list.add(opt(Category.CALIBRATION, "calibration.persistBaseline", "Persist Best Baseline",
				"Save the best hardware-matched baseline in config/hydrogen-baseline.properties across sessions.", Kind.BOOL, 0, 1, 1));
		list.add(opt(Category.CALIBRATION, "calibration.recalibrateOnResize", "Recalibrate on Resize",
				"Re-run calibration automatically when window resolution or monitor refresh rate changes.", Kind.BOOL, 0, 1, 1));
		list.add(opt(Category.CALIBRATION, "target.frameTimeMs", "Target Frame Time (ms)",
				"auto = derived from monitor refresh rate, frame cap, and reachable calibrated baseline.", Kind.DECIMAL_OR_AUTO, 2.0D, 100.0D, 1.0D));
		list.add(opt(Category.CALIBRATION, "target.toleranceFactor", "Jitter Tolerance Factor",
				"Multiplier applied to target frame time before classifying stalls (or auto).", Kind.DECIMAL_OR_AUTO, 1.0D, 2.0D, 0.05D));

		// CPU & Simulation
		list.add(opt(Category.CPU_SIM, "cpu.affinity.enabled", "CPU Core Pinning",
				"Pin render/server threads to dedicated performance cores and sweep workers off them.", Kind.BOOL, 0, 1, 1));
		list.add(opt(Category.CPU_SIM, "cpu.affinity.pinBackground", "Sweep Background Threads",
				"Periodically move chunk builders, IO, and mod worker threads off render cores.", Kind.BOOL, 0, 1, 1));
		list.add(opt(Category.CPU_SIM, "cpu.priority.native", "Native Thread Priority",
				"Raise OS priority for the render thread when permitted by the operating system.", Kind.BOOL, 0, 1, 1));
		list.add(opt(Category.CPU_SIM, "cpu.governor.enabled", "CPU Frequency Governor",
				"Request peak CPU clocks while frames overrun target and restore when calm.", Kind.BOOL, 0, 1, 1));
		list.add(opt(Category.CPU_SIM, "governor.bottleneck.enabled", "CPU/GPU Bottleneck Split",
				"Measure CPU vs. GPU load separately with hysteresis so DRS only drops when GPU-bound.", Kind.BOOL, 0, 1, 1));
		list.add(opt(Category.CPU_SIM, "governor.cpuThrottle.enabled", "CPU-Bound Knob Throttling",
				"Gently dial back particles, entity distance, and chunk replay budget while CPU-bound.", Kind.BOOL, 0, 1, 1));
		list.add(opt(Category.CPU_SIM, "profile.activity.enabled", "Activity-Aware Profiles",
				"Lock native resolution while standing/building and react quicker during flight, combat, or chunk bursts.", Kind.BOOL, 0, 1, 1));
		list.add(opt(Category.CPU_SIM, "idle.enabled", "Idle/Unfocused Power Saver",
				"Cap FPS and pause non-essential sweeps when unfocused, minimized, or paused (auto-disabled with Dynamic FPS).", Kind.BOOL, 0, 1, 1));
		list.add(opt(Category.CPU_SIM, "idle.unfocusedFps", "Unfocused FPS Cap",
				"FPS cap while the Minecraft window is in the background.", Kind.INT, 5.0D, 60.0D, 5.0D));
		list.add(opt(Category.CPU_SIM, "idle.minimizedFps", "Minimized FPS Cap",
				"FPS cap while the Minecraft window is minimized.", Kind.INT, 1.0D, 30.0D, 1.0D));
		list.add(opt(Category.CPU_SIM, "idle.batterySaver", "Battery Power Saver",
				"Tighten unfocused FPS caps automatically when running on laptop battery power.", Kind.BOOL, 0, 1, 1));
		list.add(opt(Category.CPU_SIM, "idle.batteryUnfocusedFps", "Battery Unfocused Cap",
				"Unfocused FPS cap while unplugged on battery power.", Kind.INT, 5.0D, 60.0D, 5.0D));
		list.add(opt(Category.CPU_SIM, "idle.pauseMeshing", "Pause Meshing When Idle",
				"Pause background chunk meshing while minimized or long-unfocused.", Kind.BOOL, 0, 1, 1));
		list.add(opt(Category.CPU_SIM, "chunk.cone.enabled", "Forward-Cone Chunk Ordering",
				"Prioritize chunk meshing inside your forward view cone (auto-deferred to Sodium).", Kind.BOOL, 0, 1, 1));
		list.add(opt(Category.CPU_SIM, "sim.dynamic.enabled", "Dynamic Simulation Distance",
				"Step simulation distance down under sustained server MSPT lag without changing render distance.", Kind.BOOL, 0, 1, 1));
		list.add(opt(Category.CPU_SIM, "sim.dynamic.minDistance", "Min Simulation Distance",
				"Lowest chunk radius dynamic simulation distance may step down to.", Kind.INT, 2.0D, 32.0D, 1.0D));
		list.add(opt(Category.CPU_SIM, "sim.dynamic.targetMspt", "Dynamic Sim MSPT Target",
				"Server tick p95 threshold in milliseconds before tightening simulation distance.", Kind.DECIMAL, 25.0D, 48.0D, 1.0D));
		list.add(opt(Category.CPU_SIM, "audio.enabled", "Sound Pool Protection",
				"Protect player and hostile sounds when the 247-channel OpenAL pool nears saturation.", Kind.BOOL, 0, 1, 1));
		list.add(opt(Category.CPU_SIM, "math.fastBiome", "Fast Voronoi Biome Lookup",
				"Bit-exact early-pruned Voronoi biome math (auto-deferred to Lithium).", Kind.BOOL, 0, 1, 1));
		list.add(opt(Category.CPU_SIM, "math.fastTrig", "Cache-Friendly Trig LUT",
				"64 KB quadrant-folded sine/cosine lookup table (auto-deferred to Lithium).", Kind.BOOL, 0, 1, 1));
		list.add(opt(Category.CPU_SIM, "ai.throttle.enabled", "Distant Passive AI Throttle (Opt-In)",
				"Thin passive mob AI beyond ai.throttle.distance. Slightly alters far mob behaviour.", Kind.BOOL, 0, 1, 1));
		list.add(opt(Category.CPU_SIM, "hopper.throttle.enabled", "Idle Hopper Throttle (Opt-In)",
				"Thin empty hopper item-entity scans. Container pulls are never delayed.", Kind.BOOL, 0, 1, 1));

		// Diagnostics
		list.add(opt(Category.DIAGNOSTICS, "hud.overlay.enabled", "Live Mini-HUD Overlay",
				"Compact corner overlay showing FPS, 1% low, DRS %, CPU/GPU bottleneck, and frametime graph (auto-hides on F3).", Kind.BOOL, 0, 1, 1));
		list.add(choice(Category.DIAGNOSTICS, "hud.overlay.position", "Mini-HUD Placement",
				"Corner placement for the Mini-HUD overlay.", List.of("top_left", "top_right", "bottom_left", "bottom_right")));
		list.add(choice(Category.DIAGNOSTICS, "hud.overlay.keybind", "Mini-HUD Hotkey",
				"Optional key to toggle the live Mini-HUD overlay without opening chat.",
				List.of("none", "f8", "f9", "f10", "h", "o", "grave")));
		list.add(opt(Category.DIAGNOSTICS, "hud.f3.enabled", "F3 Status Summary Line",
				"Append a compact Hydrogen telemetry line to the right-hand F3 debug overlay.", Kind.BOOL, 0, 1, 1));
		list.add(opt(Category.DIAGNOSTICS, "hud.f3.detailed", "Detailed F3 Telemetry Line",
				"Add a second F3 line showing 1% low FPS, frame pacing, Old Gen %, alloc MB/s, and hitches.", Kind.BOOL, 0, 1, 1));
		list.add(opt(Category.DIAGNOSTICS, "diagnostics.stutterLog.enabled", "Log Stutters to latest.log",
				"Write a warning with root-cause attribution whenever a frame exceeds the stutter threshold.", Kind.BOOL, 0, 1, 1));
		list.add(opt(Category.DIAGNOSTICS, "diagnostics.stutterLog.thresholdMs", "Stutter Threshold (ms)",
				"Minimum single-frame duration tracked/logged as a hitch (or auto).", Kind.DECIMAL_OR_AUTO, 15.0D, 500.0D, 5.0D));
		list.add(opt(Category.DIAGNOSTICS, "log.verbose", "Verbose Decision Logging",
				"Log every DRS, governor, affinity, and eviction transition to latest.log.", Kind.BOOL, 0, 1, 1));
		list.add(opt(Category.DIAGNOSTICS, "compat.autoResolve", "Mod-Conflict Auto-Guard",
				"Automatically disable only overlapping Hydrogen modules when conflicting mods are detected (requires restart).", Kind.BOOL, 0, 1, 1));
		list.add(opt(Category.DIAGNOSTICS, "compat.ignoreConflictGuard", "Ignore Conflict Guard (Advanced)",
				"Override Mod-Conflict Auto-Guard and unlock all overlapping Hydrogen toggles (use with caution; restart for mixins).", Kind.BOOL, 0, 1, 1));

		ALL = Collections.unmodifiableList(list);
		EnumMap<Category, List<Option>> byCat = new EnumMap<>(Category.class);

		for (Category c : Category.values()) {
			byCat.put(c, new ArrayList<>());
		}

		for (Option o : ALL) {
			byCat.get(o.category()).add(o);
		}

		for (Category c : Category.values()) {
			byCat.put(c, Collections.unmodifiableList(byCat.get(c)));
		}

		BY_CATEGORY = Collections.unmodifiableMap(byCat);

		Map<String, Feature> featMap = new LinkedHashMap<>();
		featMap.put("drs.enabled", Feature.DRS);
		featMap.put("drs.minScale", Feature.DRS);
		featMap.put("drs.maxScale", Feature.DRS);
		featMap.put("drs.linearUpscale", Feature.DRS);
		featMap.put("drs.allowNewBlaze3d", Feature.DRS);
		featMap.put("drs.allowWithSodium", Feature.DRS);
		featMap.put("drs.spikeGuard", Feature.DRS);
		featMap.put("drs.cas.enabled", Feature.CAS_SHARPENING);
		featMap.put("drs.cas.sharpness", Feature.CAS_SHARPENING);
		featMap.put("vram.enabled", Feature.VRAM_EVICTION);
		featMap.put("vram.trimRenderDistance", Feature.VRAM_EVICTION);
		featMap.put("cull.occlusion.enabled", Feature.OCCLUSION_CULL);
		featMap.put("cull.leaves.enabled", Feature.LEAF_CULL);
		featMap.put("cull.shadows.enabled", Feature.SHADOW_CULL);
		featMap.put("particle.budget.enabled", Feature.PARTICLE_BUDGET);
		featMap.put("particle.cullRender", Feature.PARTICLE_RENDER_CULL);
		featMap.put("chunk.cone.enabled", Feature.CHUNK_ORDERING);
		featMap.put("idle.enabled", Feature.IDLE_THROTTLE);
		featMap.put("idle.unfocusedFps", Feature.IDLE_THROTTLE);
		featMap.put("idle.minimizedFps", Feature.IDLE_THROTTLE);
		featMap.put("idle.batterySaver", Feature.IDLE_THROTTLE);
		featMap.put("idle.batteryUnfocusedFps", Feature.IDLE_THROTTLE);
		featMap.put("idle.pauseMeshing", Feature.IDLE_MESH_PAUSE);
		featMap.put("sim.dynamic.enabled", Feature.DYNAMIC_SIM_DISTANCE);
		featMap.put("mem.dedupStrings", Feature.STRING_DEDUP);
		featMap.put("math.fastBiome", Feature.BIOME_FASTPATH);
		featMap.put("math.fastTrig", Feature.MATH_FASTPATH);
		featMap.put("hopper.throttle.enabled", Feature.HOPPER_THROTTLE);
		featMap.put("governor.cpuThrottle.enabled", Feature.CPU_THROTTLE);
		featMap.put("profile.activity.enabled", Feature.ACTIVITY_PROFILE);
		featMap.put("hud.overlay.enabled", Feature.MINI_HUD);
		featMap.put("hud.f3.enabled", Feature.F3_OVERLAY);
		KEY_FEATURES = Collections.unmodifiableMap(featMap);
	}

	private ConfigSchema() {
	}

	private static Option opt(Category cat, String key, String label, String desc, Kind kind,
			double min, double max, double step) {
		return new Option(cat, key, label, desc, kind, min, max, step, List.of());
	}

	private static Option choice(Category cat, String key, String label, String desc, List<String> choices) {
		return new Option(cat, key, label, desc, Kind.CHOICE, 0, choices.size() - 1, 1, List.copyOf(choices));
	}

	public static Feature featureForKey(String key) {
		return KEY_FEATURES.get(key);
	}

	public static List<Option> all() {
		return ALL;
	}

	public static List<Option> forCategory(Category category) {
		return BY_CATEGORY.getOrDefault(category, List.of());
	}

	public static List<String> keysForCategory(Category category) {
		List<Option> opts = forCategory(category);
		List<String> keys = new ArrayList<>(opts.size());

		for (Option o : opts) {
			keys.add(o.key());
		}

		return keys;
	}

	/** Cycles boolean or tri-state values cleanly. */
	public static String cycle(Option opt, String currentRaw) {
		String cur = currentRaw == null ? "" : currentRaw.trim().toLowerCase(Locale.ROOT);

		if (opt.kind() == Kind.BOOL) {
			return "true".equals(cur) ? "false" : "true";
		}

		if (opt.kind() == Kind.TRISTATE) {
			return switch (cur) {
				case "auto" -> "true";
				case "true" -> "false";
				default -> HConfig.AUTO;
			};
		}

		if (opt.kind() == Kind.CHOICE && !opt.choices().isEmpty()) {
			List<String> choices = opt.choices();
			int idx = -1;

			for (int i = 0; i < choices.size(); i++) {
				if (choices.get(i).equalsIgnoreCase(cur)) {
					idx = i;
					break;
				}
			}

			return choices.get((idx + 1) % choices.size());
		}

		return currentRaw;
	}

	/** Steps a numeric or numeric-or-auto option by {@code direction * opt.step()} within bounds. */
	public static String stepNumeric(Option opt, String currentRaw, int direction, double fallbackBase) {
		double base = fallbackBase;

		if (!HConfig.AUTO.equalsIgnoreCase(currentRaw)) {
			try {
				base = Double.parseDouble(currentRaw.trim());
			} catch (NumberFormatException ignored) {
			}
		}

		double next = Math.max(opt.min(), Math.min(opt.max(), base + direction * opt.step()));

		if (opt.isInteger()) {
			return String.valueOf((int) Math.round(next));
		}

		return formatDecimal(next, opt.step());
	}

	/** Validates user text input for an option; returns normalized string or null if invalid. */
	public static String validate(Option opt, String raw) {
		if (raw == null) {
			return null;
		}

		String trimmed = raw.trim();

		if (trimmed.isEmpty()) {
			return null;
		}

		if (opt.allowAuto() && HConfig.AUTO.equalsIgnoreCase(trimmed)) {
			return HConfig.AUTO;
		}

		if (opt.kind() == Kind.CHOICE) {
			for (String c : opt.choices()) {
				if (c.equalsIgnoreCase(trimmed)) {
					return c;
				}
			}

			return null;
		}

		if (opt.kind() == Kind.BOOL || opt.kind() == Kind.TRISTATE) {
			if ("true".equalsIgnoreCase(trimmed) || "on".equalsIgnoreCase(trimmed)) {
				return "true";
			}

			if ("false".equalsIgnoreCase(trimmed) || "off".equalsIgnoreCase(trimmed)) {
				return "false";
			}

			return null;
		}

		try {
			double v = Double.parseDouble(trimmed);

			if (!Double.isFinite(v) || v < opt.min() || v > opt.max()) {
				return null;
			}

			return opt.isInteger() ? String.valueOf((int) Math.round(v)) : formatDecimal(v, opt.step());
		} catch (NumberFormatException e) {
			return null;
		}
	}

	/** Returns a short live resolved description for {@code auto} options (or empty string). */
	public static String effectiveHint(Hydrogen h, String key) {
		if (h == null || !h.config().isAuto(key)) {
			return "";
		}

		return switch (key) {
			case "gc.enabled" -> {
				GcStats gs = h.gc().stats();
				yield gs.active() ? "ON (" + h.gc().collector() + ")" : "OFF (" + gs.modeNote() + ")";
			}
			case "gc.allowWhileIdle" -> h.gc().environment().concurrentExplicitGc() ? "ON" : "OFF";
			case "gc.heapTriggerPercent" -> String.format(Locale.ROOT, "%.0f%%", h.budget().gcHeapTriggerPercent());
			case "gc.minIntervalSeconds" -> String.format(Locale.ROOT, "%.0fs", h.budget().gcMinIntervalSeconds());
			case "target.frameTimeMs" -> String.format(Locale.ROOT, "%.2fms", h.budget().targetFrameMs());
			case "target.toleranceFactor" -> String.format(Locale.ROOT, "%.2fx", h.budget().toleranceFactor());
			case "drs.cas.sharpness" -> String.format(Locale.ROOT, "%.2f", h.cas().sharpnessFor(Math.min(0.85D, h.resolution().scale())));
			case "drs.allowWithSodium" -> h.compat().sodium() ? "safe default" : "n/a";
			case "diagnostics.stutterLog.thresholdMs" -> String.format(Locale.ROOT, "%.1fms", h.budget().stutterThresholdMs());
			default -> "";
		};
	}

	/** Reasonable starting value when stepping away from {@code auto}. */
	public static double defaultStepSeed(Hydrogen h, Option opt) {
		if (h == null) {
			return (opt.min() + opt.max()) * 0.5D;
		}

		return switch (opt.key()) {
			case "gc.heapTriggerPercent" -> h.budget().gcHeapTriggerPercent();
			case "gc.minIntervalSeconds" -> h.budget().gcMinIntervalSeconds();
			case "target.frameTimeMs" -> h.budget().targetFrameMs();
			case "target.toleranceFactor" -> h.budget().toleranceFactor();
			case "drs.cas.sharpness" -> 0.50D;
			case "diagnostics.stutterLog.thresholdMs" -> h.budget().stutterThresholdMs();
			default -> (opt.min() + opt.max()) * 0.5D;
		};
	}

	private static String formatDecimal(double v, double step) {
		if (step < 0.09D) {
			return String.format(Locale.ROOT, "%.2f", v);
		}

		return String.format(Locale.ROOT, "%.1f", v);
	}
}
