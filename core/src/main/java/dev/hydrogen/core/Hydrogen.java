package dev.hydrogen.core;

import dev.hydrogen.core.audio.SoundGate;
import dev.hydrogen.core.chunk.ConePriority;
import dev.hydrogen.core.compat.CompatEntry;
import dev.hydrogen.core.compat.CompatState;
import dev.hydrogen.core.compat.Feature;
import dev.hydrogen.core.config.HConfig;
import dev.hydrogen.core.cpu.CoreBinder;
import dev.hydrogen.core.cpu.FrequencyGovernor;
import dev.hydrogen.core.cpu.ThreadRole;
import dev.hydrogen.core.cull.OcclusionCache;
import dev.hydrogen.core.cull.ParticleBudget;
import dev.hydrogen.core.cull.SubPixelCuller;
import dev.hydrogen.core.frame.FrameStats;
import dev.hydrogen.core.frame.FrameTimeline;
import dev.hydrogen.core.frame.IdleController;
import dev.hydrogen.core.gc.GcCoordinator;
import dev.hydrogen.core.gpu.CasPolicy;
import dev.hydrogen.core.gpu.EvictionController;
import dev.hydrogen.core.gpu.ResolutionController;
import dev.hydrogen.core.gpu.VramSnapshot;
import dev.hydrogen.core.hw.Budget;
import dev.hydrogen.core.hw.DisplayInfo;
import dev.hydrogen.core.hw.GpuInfo;
import dev.hydrogen.core.hw.HardwareProfile;
import dev.hydrogen.core.hw.Tuning;
import dev.hydrogen.core.mem.StringPool;
import dev.hydrogen.core.platform.NativePlatform;
import dev.hydrogen.core.sim.AiThrottle;
import dev.hydrogen.core.sim.HopperThrottle;
import dev.hydrogen.core.sim.SimulationController;
import dev.hydrogen.core.tune.Calibrator;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Holds every subsystem and the once-per-frame update. Version modules talk to
 * this and nothing else, which keeps the Minecraft-facing layer thin.
 */
public final class Hydrogen {
	private static volatile Hydrogen instance;

	private final HConfig config;
	private final NativePlatform platform;
	private final Path stateFile;
	private final boolean dedicatedServer;
	private final HardwareProfile hardware = new HardwareProfile();
	private final CompatState compat = new CompatState();
	private final Budget budget;

	private final FrameTimeline timeline = new FrameTimeline();
	private final Calibrator calibrator;
	private final CoreBinder binder;
	private final FrequencyGovernor governor;
	private final GcCoordinator gc;
	private final ResolutionController resolution;
	private final CasPolicy cas;
	private final EvictionController eviction;
	private final SubPixelCuller culler;
	private final OcclusionCache occlusion = new OcclusionCache();
	private final ParticleBudget particles;
	private final IdleController idle;
	private final ConePriority cone;
	private final SoundGate soundGate;
	private final SimulationController simulation;
	private final AiThrottle aiThrottle;
	private final HopperThrottle hopperThrottle;
	private final StringPool stringPool = new StringPool();

	private volatile VramSnapshot vram = VramSnapshot.UNKNOWN;
	private volatile FrameStats stats = FrameStats.EMPTY;
	private volatile EvictionController.Action pendingEviction = EvictionController.Action.NONE;
	private volatile boolean casActive;
	private volatile long shadowsCulled;
	private volatile long animateTicksSkipped;

	private long lastControlMs;
	private volatile long lastFrameNanos;
	private double appliedScale = 1.0D;

	private Hydrogen(Path configFile, NativePlatform platform, boolean dedicatedServer) {
		this.config = new HConfig(configFile);
		this.platform = platform;
		this.dedicatedServer = dedicatedServer;
		this.stateFile = configFile == null ? null : configFile.resolveSibling("hydrogen-restore.state");
		this.budget = new Budget(config, hardware);
		this.calibrator = new Calibrator(config, budget);
		this.binder = new CoreBinder(platform, config, budget);
		this.governor = new FrequencyGovernor(platform, config, budget);
		this.gc = new GcCoordinator(config, budget);
		this.resolution = new ResolutionController(config, budget);
		this.cas = new CasPolicy(config);
		this.eviction = new EvictionController(config, budget);
		this.culler = new SubPixelCuller(budget);
		this.particles = new ParticleBudget(config, budget, hardware);
		this.idle = new IdleController(config);
		this.cone = new ConePriority(budget);
		this.soundGate = new SoundGate(budget);
		this.simulation = new SimulationController(config);
		this.aiThrottle = new AiThrottle(budget);
		this.hopperThrottle = new HopperThrottle(budget);
	}

	/**
	 * @param configFile      config/hydrogen.properties
	 * @param platform        native layer for this OS
	 * @param dedicatedServer true when no client will ever exist in this process
	 */
	public static Hydrogen boot(Path configFile, NativePlatform platform, boolean dedicatedServer) {
		Hydrogen h = instance;

		if (h == null) {
			synchronized (Hydrogen.class) {
				h = instance;

				if (h == null) {
					h = new Hydrogen(configFile, platform, dedicatedServer);
					h.start();
					instance = h;
				}
			}
		}

		return h;
	}

	public static Hydrogen get() {
		return instance;
	}

	private void start() {
		hardware.setCpu(platform.topology());
		hardware.refreshHeap();
		budget.refresh();

		// A previous session killed while boosted left the power plan or governor
		// changed. Put it back before anything else touches it.
		if (stateFile != null) {
			platform.recoverState(stateFile);
		}

		binder.buildPlan(dedicatedServer);

		// When native calls are missing, the platform layer has already said why.
		HLog.LOG.info("Hydrogen on {} | {}", platform.name(), hardware.cpu().describe());

		if (config.bool("cpu.priority.native")) {
			platform.setProcessPriority(NativePlatform.PRIORITY_HIGH);
		}

		if (config.bool("cpu.governor.enabled") && platform.disablePowerThrottling() && config.bool("log.verbose")) {
			HLog.LOG.info("Hydrogen: opted out of OS power throttling for this process");
		}

		gc.install();
	}

	public boolean enabled() {
		return budget.tuning().enabled();
	}

	/** Hook snapshot. Hot paths read this instead of the config. */
	public Tuning tuning() {
		return budget.tuning();
	}

	/** Called after the GL context exists and the window is known. */
	public void onGraphicsReady(DisplayInfo display, GpuInfo gpu) {
		hardware.setDisplay(display);
		hardware.setGpu(gpu);
		dev.hydrogen.core.compat.RenderBackend detected = gpu.backend();

		if (detected == dev.hydrogen.core.compat.RenderBackend.VANILLA_GL && compat.sodium()) {
			detected = dev.hydrogen.core.compat.RenderBackend.SODIUM_GL;
		}

		compat.setBackend(detected);
		compat.setGpu(gpu.vendor(), gpu.renderer());
		culler.updateProjection(display, resolution.scale(), hardware.fovDegrees());
		binder.buildPlan(dedicatedServer);
		budget.refresh();
		particles.update(stats);
		HLog.LOG.info("Hydrogen: {} | {}", gpu.describe(), display.describe());
		HLog.LOG.info("Hydrogen: {} | gc {}", budget.describe(), gc.collector());
	}

	/**
	 * @param display  freshly probed display
	 * @param geometry the framebuffer size or refresh rate changed, as opposed to
	 *                 only the frame limiter or vsync setting
	 */
	public void onDisplayChanged(DisplayInfo display, boolean geometry) {
		hardware.setDisplay(display);
		culler.updateProjection(display, resolution.scale(), hardware.fovDegrees());
		budget.refresh();

		if (geometry) {
			calibrator.onResize(System.currentTimeMillis());
		}
	}

	public void onWorldJoin() {
		resolution.reset();
		timeline.reset();
		eviction.clearCap();
		occlusion.clear();
		simulation.reset();
		calibrator.request(System.currentTimeMillis());
	}

	public void onDimensionChange() {
		occlusion.clear();
		gc.onWorldTransition();
	}

	public void onWorldLeave() {
		calibrator.abort();
		resolution.reset();
		eviction.clearCap();
		occlusion.clear();
		simulation.reset();
		governor.release(System.currentTimeMillis());
		gc.onWorldTransition();
	}

	/**
	 * Called at the end of every rendered frame from the render thread.
	 *
	 * @param frameNanos wall time the frame took
	 * @param inWorld    a level is loaded; menus alone never boost clocks or scale anything
	 * @param screenOpen a screen covers the world, so calibration should not sample
	 */
	public void onFrameEnd(long frameNanos, boolean inWorld, boolean screenOpen) {
		long now = System.currentTimeMillis();

		// When idle/unfocused throttling is capping FPS, do not feed slowed frames
		// into the frame timeline or calibrator, and release any CPU boost at once.
		if (idle.shouldSuppressMetrics(now)) {
			governor.release(now);
			return;
		}

		lastFrameNanos = frameNanos;
		timeline.push(frameNanos);

		if (calibrator.active()) {
			// Hold every adaptive feature still so the baseline is honest.
			calibrator.onFrame(frameNanos, now, gc.heapUsedBytes(), vram.freeKb(), !inWorld || screenOpen);
			return;
		}

		if (!inWorld) {
			return;
		}

		// Controllers run at roughly 20 Hz; per-frame cost stays a ring buffer write.
		if (now - lastControlMs < 50L) {
			return;
		}

		lastControlMs = now;
		budget.refresh();
		stats = timeline.snapshot(budget.stallMs());

		governor.update(stats, now);
		resolution.update(stats, vram, now);
		particles.update(stats);

		if (Math.abs(resolution.scale() - appliedScale) > 1.0E-4D) {
			appliedScale = resolution.scale();
			culler.updateProjection(hardware.display(), appliedScale, hardware.fovDegrees());

			if (config.bool("log.verbose")) {
				HLog.LOG.info("Hydrogen: world scale {}% ({})", Math.round(appliedScale * 100.0D), resolution.reason());
			}
		}

		EvictionController.Action action = eviction.decide(vram, now);

		if (action == EvictionController.Action.HARD) {
			resolution.emergencyDrop(now);
		}

		if (action != EvictionController.Action.NONE) {
			pendingEviction = action;
		}
	}

	/** Called at the end of each server tick (integrated or dedicated). */
	public void onServerTick(long tickNanos, int configuredSimDistance) {
		if (!compat.allowed(Feature.DYNAMIC_SIM_DISTANCE)) {
			return;
		}

		simulation.onServerTick(tickNanos, configuredSimDistance, System.currentTimeMillis());
	}

	/** Consumed by the render module, which owns the GL context. */
	public EvictionController.Action takeEvictionAction() {
		EvictionController.Action a = pendingEviction;
		pendingEviction = EvictionController.Action.NONE;
		return a;
	}

	public void bindCurrentThread(ThreadRole role) {
		binder.bindCurrent(role);

		if (role == (dedicatedServer ? ThreadRole.SERVER : ThreadRole.RENDER)) {
			binder.startSweeper();
		}
	}

	public void setVram(VramSnapshot snapshot) {
		this.vram = snapshot == null ? VramSnapshot.UNKNOWN : snapshot;
	}

	public void setCasActive(boolean active) {
		this.casActive = active;
	}

	public boolean casActive() {
		return casActive;
	}

	public void recordShadowCull() {
		shadowsCulled++;
	}

	public long shadowsCulled() {
		return shadowsCulled;
	}

	public void recordAnimateTickSkip() {
		animateTicksSkipped++;
	}

	public long animateTicksSkipped() {
		return animateTicksSkipped;
	}

	/** Concise single line for the right-hand F3 debug overlay. */
	public String f3Summary() {
		int scalePct = (int) Math.round(resolution.scale() * 100.0D);
		int hz = hardware.display().effectiveTargetHz();
		int div = budget.refreshDivisor();
		String targetText = div > 1 ? hz + "/" + div + "Hz" : hz + "Hz";

		StringBuilder sb = new StringBuilder(96);
		sb.append("Hydrogen: ");

		if (!enabled()) {
			sb.append("OFF");
			return sb.toString();
		}

		if (calibrator.active()) {
			sb.append(String.format(Locale.ROOT, "calibrating %d%%", Math.round(calibrator.progress() * 100.0D)));
			return sb.toString();
		}

		sb.append("DRS ").append(scalePct).append('%');

		if (scalePct < 100 && casActive) {
			sb.append("+CAS");
		}

		sb.append(" | ").append(targetText);

		if (stats.usable()) {
			sb.append(String.format(Locale.ROOT, " p50:%.1f p95:%.1fms", stats.p50Ms(), stats.p95Ms()));
		}

		if (vram.known()) {
			sb.append(String.format(Locale.ROOT, " | VRAM %d%%", Math.round(vram.usedPercent())));
		}

		if (simulation.capChunks() > 0) {
			sb.append(" | Sim ").append(simulation.capChunks());
		}

		if (idle.throttled()) {
			sb.append(" | ").append(idle.mode().name().toLowerCase(Locale.ROOT));
		}

		int adapted = compat.adaptedCount();

		if (adapted > 0) {
			sb.append(" | Compat:").append(adapted);
		}

		return sb.toString();
	}

	/** Multi-line report printed by {@code /hydrogen status}. */
	public List<String> statusLines() {
		List<String> lines = new ArrayList<>();
		lines.add("=== Hydrogen Status (" + (enabled() ? "ACTIVE" : "DISABLED") + ") ===");
		lines.add("Hardware: " + hardware.describe());
		lines.add(String.format(Locale.ROOT,
				"Target: %.2fms (%dHz/%d) | Frame p50=%.2fms p95=%.2fms p99=%.2fms (%.0f FPS)",
				budget.targetFrameMs(), hardware.display().effectiveTargetHz(), budget.refreshDivisor(),
				stats.p50Ms(), stats.p95Ms(), stats.p99Ms(), timeline.fps()));
		lines.add(String.format(Locale.ROOT,
				"DRS: %d%% (%s) | CAS: %s | VRAM: %s | RD Cap: %s",
				Math.round(resolution.scale() * 100.0D), resolution.reason(),
				cas.enabled() ? (casActive ? String.format(Locale.ROOT, "active (%.2f)", cas.sharpnessFor(resolution.scale())) : "standby") : "off",
				vram.known() ? String.format(Locale.ROOT, "%.0f%% (%d/%d MB)", vram.usedPercent(), vram.usedKb() / 1024L, vram.totalKb() / 1024L) : "n/a",
				eviction.renderDistanceCap() > 0 ? eviction.renderDistanceCap() + " chunks" : "none"));
		lines.add(String.format(Locale.ROOT,
				"CPU: %s | Governor: %s (%s) | GC: %s (heap %.0f%%, %d sweeps)",
				binder.note(), governor.mode(), governor.boosted() ? "boosted" : "calm",
				gc.collector(), gc.heapPercent(), gc.stats().scheduledSweeps()));
		lines.add(String.format(Locale.ROOT,
				"Culling: SubPx=%d | WallOcc=%d (hits %d) | Shadows=%d | Particles=%d/%d (dropped %d, rCull %d)",
				culler.culled(), occlusion.culled(), occlusion.cacheHits(), shadowsCulled,
				particles.observedCount(), particles.activeCap(), particles.dropped(), particles.renderCulled()));
		lines.add(String.format(Locale.ROOT,
				"Sim & Mem: MSPT p95=%.1fms | SimCap=%s | StringsDedup=%d | Idle=%s | Compat=%d rules",
				simulation.stats().p95Ms(),
				simulation.capChunks() > 0 ? simulation.capChunks() + " chunks" : "native",
				stringPool.deduplicatedCount(),
				idle.mode().name().toLowerCase(Locale.ROOT),
				compat.adaptedCount()));
		return lines;
	}

	/** Multi-line report printed by {@code /hydrogen compat}. */
	public List<String> compatLines() {
		List<String> lines = new ArrayList<>();
		lines.add("=== Hydrogen Compatibility (" + compat.plan().totalModsScanned() + " mods scanned, backend "
				+ compat.backend().name().toLowerCase(Locale.ROOT) + ") ===");

		List<CompatEntry> entries = compat.allEntries();

		if (entries.isEmpty()) {
			lines.add("All Hydrogen hooks active; no overlapping or conflicting mods detected.");
			return lines;
		}

		for (CompatEntry e : entries) {
			lines.add(" - " + e.formatLine());
		}

		var disabled = compat.disabledFeatures();

		if (!disabled.isEmpty()) {
			StringBuilder sb = new StringBuilder("Stepped-aside hooks: ");
			boolean first = true;

			for (Feature f : disabled) {
				if (!first) {
					sb.append(", ");
				}

				first = false;
				sb.append(f.name().toLowerCase(Locale.ROOT));
			}

			lines.add(sb.toString());
		}

		return lines;
	}

	public void shutdown() {
		binder.stopSweeper();
		governor.shutdown();
		gc.shutdown();
		platform.setProcessPriority(NativePlatform.PRIORITY_NORMAL);
		HLog.LOG.info("Hydrogen stopped: {} clock switches, {} DRS downshifts, {} GC requests, {} textures released, {} wall-occluded, {} particles shed",
				governor.switchCount(), resolution.downshifts(), gc.stats().scheduledSweeps(),
				eviction.releasedTextures(), occlusion.culled(), particles.dropped());
	}

	public boolean dedicatedServer() {
		return dedicatedServer;
	}

	public HConfig config() {
		return config;
	}

	public NativePlatform platform() {
		return platform;
	}

	public HardwareProfile hardware() {
		return hardware;
	}

	public Budget budget() {
		return budget;
	}

	public Calibrator calibrator() {
		return calibrator;
	}

	public CompatState compat() {
		return compat;
	}

	public FrameTimeline timeline() {
		return timeline;
	}

	public FrameStats stats() {
		return stats;
	}

	public double lastFrameMs() {
		return lastFrameNanos / 1_000_000.0D;
	}

	public CoreBinder binder() {
		return binder;
	}

	public FrequencyGovernor governor() {
		return governor;
	}

	public GcCoordinator gc() {
		return gc;
	}

	public ResolutionController resolution() {
		return resolution;
	}

	public CasPolicy cas() {
		return cas;
	}

	public EvictionController eviction() {
		return eviction;
	}

	public SubPixelCuller culler() {
		return culler;
	}

	public OcclusionCache occlusion() {
		return occlusion;
	}

	public ParticleBudget particles() {
		return particles;
	}

	public IdleController idle() {
		return idle;
	}

	public ConePriority cone() {
		return cone;
	}

	public SoundGate soundGate() {
		return soundGate;
	}

	public SimulationController simulation() {
		return simulation;
	}

	public AiThrottle aiThrottle() {
		return aiThrottle;
	}

	public HopperThrottle hopperThrottle() {
		return hopperThrottle;
	}

	public StringPool stringPool() {
		return stringPool;
	}

	public VramSnapshot vram() {
		return vram;
	}
}
