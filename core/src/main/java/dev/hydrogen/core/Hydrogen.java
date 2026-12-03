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
import dev.hydrogen.core.diag.BugReportBuilder;
import dev.hydrogen.core.diag.JvmAdvisor;
import dev.hydrogen.core.diag.StutterTracker;
import dev.hydrogen.core.frame.ActivityProfileTracker;
import dev.hydrogen.core.frame.BottleneckDetector;
import dev.hydrogen.core.frame.CpuThrottleController;
import dev.hydrogen.core.frame.FrameStats;
import dev.hydrogen.core.frame.FrameTimeline;
import dev.hydrogen.core.frame.IdleController;
import dev.hydrogen.core.gc.GcCoordinator;
import dev.hydrogen.core.gc.GcStats;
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
import dev.hydrogen.core.tune.Baseline;
import dev.hydrogen.core.tune.BaselineStore;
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
	private final BottleneckDetector bottleneck;
	private final CpuThrottleController cpuThrottle;
	private final ActivityProfileTracker activity;
	private final BaselineStore baselineStore;
	private final Calibrator calibrator;
	private final StutterTracker stutters;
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
	private boolean cachedOnBattery;
	private long batteryCheckedMs;

	private Hydrogen(Path configFile, NativePlatform platform, boolean dedicatedServer) {
		this.config = new HConfig(configFile);
		this.platform = platform;
		this.dedicatedServer = dedicatedServer;
		this.stateFile = configFile == null ? null : configFile.resolveSibling("hydrogen-restore.state");
		this.budget = new Budget(config, hardware);
		this.bottleneck = new BottleneckDetector(config);
		this.cpuThrottle = new CpuThrottleController(config);
		this.activity = new ActivityProfileTracker(config);
		this.baselineStore = configFile == null ? null : new BaselineStore(configFile.resolveSibling("hydrogen-baseline.properties"));
		this.calibrator = new Calibrator(config, budget, hardware, baselineStore);
		this.stutters = new StutterTracker(config, budget);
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
		syncConflictGuardFlag();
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
			try {
				platform.recoverState(stateFile);
			} catch (Throwable t) {
				HLog.warnOnce("recover-state", "Hydrogen: failed to recover previous OS state", t);
			}
		}

		binder.buildPlan(dedicatedServer);

		// When native calls are missing, the platform layer has already said why.
		HLog.LOG.info("Hydrogen on {} | {}", platform.name(), hardware.cpu().describe());

		if (config.bool("cpu.priority.native")) {
			try {
				platform.setProcessPriority(NativePlatform.PRIORITY_HIGH);
			} catch (Throwable t) {
				HLog.warnOnce("proc-priority", "Hydrogen: failed to set process priority", t);
			}
		}

		if (config.bool("cpu.governor.enabled")) {
			try {
				if (platform.disablePowerThrottling() && config.bool("log.verbose")) {
					HLog.LOG.info("Hydrogen: opted out of OS power throttling for this process");
				}
			} catch (Throwable t) {
				HLog.warnOnce("power-throttle", "Hydrogen: failed to disable OS power throttling", t);
			}
		}

		try {
			gc.install();
		} catch (Throwable t) {
			HLog.warnOnce("gc-install", "Hydrogen: GC monitor install failed; continuing without GC telemetry", t);
		}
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
		calibrator.loadPersistedIfValid();
		budget.refresh();
		particles.update(stats);
		HLog.LOG.info("Hydrogen: {} | {}", gpu.describe(), display.describe());
		HLog.LOG.info("Hydrogen: {} | gc {} [{}]", budget.describe(), gc.collector(), gc.modeNote());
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

	public void syncConflictGuardFlag() {
		boolean ignore = config.bool("compat.ignoreConflictGuard") || !config.bool("compat.autoResolve");
		compat.setIgnoreConflictGuard(ignore);
	}

	/** Cached battery query (10 s TTL) so power state never blocks the render thread. */
	public boolean onBattery(long nowMs) {
		if (batteryCheckedMs == 0L || nowMs - batteryCheckedMs >= 10_000L) {
			batteryCheckedMs = nowMs;

			try {
				cachedOnBattery = platform.onBattery();
			} catch (Throwable ignored) {
				cachedOnBattery = false;
			}
		}

		return cachedOnBattery;
	}

	public void onWorldJoin() {
		long now = System.currentTimeMillis();
		resolution.reset();
		timeline.reset();
		bottleneck.reset();
		cpuThrottle.reset();
		activity.onWorldJoin(now);
		eviction.clearCap();
		occlusion.clear();
		simulation.reset();
		stutters.onWorldJoin(now);
		calibrator.request(now);
	}

	public void onDimensionChange() {
		occlusion.clear();
		activity.onWorldJoin(System.currentTimeMillis());
		gc.onWorldTransition();
	}

	public void onWorldLeave() {
		calibrator.abort();
		resolution.reset();
		bottleneck.reset();
		cpuThrottle.reset();
		activity.reset();
		eviction.clearCap();
		occlusion.clear();
		simulation.reset();
		governor.release(System.currentTimeMillis());
		binder.setSweepPaused(false);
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
		onFrameEnd(frameNanos, frameNanos, -1L, inWorld, screenOpen);
	}

	/**
	 * Extended per-frame timing hook carrying separated CPU work time and optional
	 * non-blocking GPU timer query time. Hot path allocates nothing.
	 */
	public void onFrameEnd(long frameNanos, long cpuWorkNanos, long gpuWorkNanos, boolean inWorld, boolean screenOpen) {
		long now = System.currentTimeMillis();

		// When idle/unfocused throttling is capping FPS, pause background sweeps and
		// calibration, release CPU boost at once, and never feed slowed frames into metrics.
		boolean idlePauseBg = idle.shouldPauseBackgroundWork();
		binder.setSweepPaused(idlePauseBg);

		if (idle.shouldSuppressMetrics(now)) {
			governor.release(now);
			return;
		}

		lastFrameNanos = frameNanos;
		timeline.push(frameNanos);
		bottleneck.recordFrame(frameNanos, cpuWorkNanos, gpuWorkNanos);

		if (inWorld && !screenOpen) {
			boolean vramHigh = vram.known() && vram.usedPercent() >= budget.drsVramHighPercent();
			stutters.observe(frameNanos / 1_000_000.0D, now,
					gc.lastPauseAtMs(), gc.lastPauseDurationMs(), gc.lastPauseName(),
					vramHigh, simulation.stats().p95Ms());
		}

		if (calibrator.active()) {
			// Hold every adaptive feature still so the baseline is honest.
			calibrator.onFrame(frameNanos, now, gc.heapUsedBytes(), vram.freeKb(), !inWorld || screenOpen);
			return;
		}

		if (!inWorld) {
			return;
		}

		if (calibrator.checkAutoRecalibrate(now, screenOpen)) {
			resolution.reset();
			cpuThrottle.reset();
			appliedScale = resolution.scale();
			return;
		}

		// Controllers run at roughly 20 Hz; per-frame cost stays a ring buffer write.
		if (now - lastControlMs < 50L) {
			return;
		}

		lastControlMs = now;
		syncConflictGuardFlag();
		budget.refresh();
		stats = timeline.snapshot(budget.stallMs());

		boolean gcJustPaused = gc.lastPauseAtMs() > 0L && now - gc.lastPauseAtMs() <= 400L;
		BottleneckDetector.Kind bound = bottleneck.update(stats, budget.targetFrameMs(), now);
		ActivityProfileTracker.Profile profile = compat.allowed(Feature.ACTIVITY_PROFILE)
				? activity.profile()
				: ActivityProfileTracker.Profile.EXPLORING;

		governor.update(stats, now);

		if (compat.allowed(Feature.CPU_THROTTLE)) {
			cpuThrottle.update(bound, stats, budget.targetFrameMs(), profile.cpuThrottleAggressiveness(), now);
		} else {
			cpuThrottle.reset();
		}

		resolution.update(stats, vram, now, gcJustPaused, bound, profile);
		particles.update(stats, cpuThrottle.particleScale());

		if (Math.abs(resolution.scale() - appliedScale) > 1.0E-4D) {
			appliedScale = resolution.scale();
			stutters.onDrsTransition(now);
			culler.updateProjection(hardware.display(), appliedScale, hardware.fovDegrees());

			if (config.bool("log.verbose")) {
				HLog.LOG.info("Hydrogen: world scale {}% ({}, bottleneck={}, profile={})",
						Math.round(appliedScale * 100.0D), resolution.reason(), bound.tag(), profile.label());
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
			String stage = calibrator.phase() == Calibrator.Phase.SETTLING ? "settling"
					: calibrator.isRecalibrating() ? "recalibrating" : "calibrating";
			sb.append(String.format(Locale.ROOT, "%s %d%%", stage, Math.round(calibrator.progress() * 100.0D)));
			return sb.toString();
		}

		sb.append("DRS ").append(scalePct).append('%');

		if (scalePct < 100 && casActive) {
			sb.append("+CAS");
		}

		sb.append(" [").append(bottleneck.tag()).append('/').append(activity.profile().label()).append(']');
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

	/** Optional second F3 line when {@code hud.f3.detailed=true}. */
	public String f3DetailedSummary() {
		GcStats gs = gc.stats();
		return String.format(Locale.ROOT,
				"Hy+: 1%%Low:%.0f FPS (pace %d%%) | OldGen:%d%% (%d/%dMB) %.0fMB/s | Hitches:%d",
				stats.onePercentLowFps(), stats.pacingScore(),
				Math.round(gs.oldGenPercent()), gs.oldGenUsedMb(), gs.oldGenMaxMb(),
				gs.allocationRateMbPerSec(), stutters.totalHitches());
	}

	/** Multi-line report printed by {@code /hydrogen status}. */
	public List<String> statusLines() {
		GcStats gs = gc.stats();
		Baseline b = budget.baseline();
		List<String> lines = new ArrayList<>();
		lines.add("=== Hydrogen 1.3 Status (" + (enabled() ? "ACTIVE" : "DISABLED") + ") ===");
		lines.add("Hardware: " + hardware.describe());
		lines.add(String.format(Locale.ROOT,
				"Target: %.2fms (%dHz/%d) | Frame p50=%.2f p95=%.2f p99=%.2fms | %.0f FPS (1%% low %.0f, pace %d%%)",
				budget.targetFrameMs(), hardware.display().effectiveTargetHz(), budget.refreshDivisor(),
				stats.p50Ms(), stats.p95Ms(), stats.p99Ms(), timeline.fps(), stats.onePercentLowFps(), stats.pacingScore()));
		lines.add(String.format(Locale.ROOT,
				"Baseline: %s | Phase: %s%s",
				b.valid() ? String.format(Locale.ROOT, "p50=%.2fms p95=%.2fms (%s)",
						b.p50Ms(), b.p95Ms(), calibrator.loadedFromDisk() ? "persisted" : "live") : "pending",
				calibrator.phase().name().toLowerCase(Locale.ROOT),
				calibrator.recalibrationDone() ? " (post-warmup verified)" : ""));
		lines.add(String.format(Locale.ROOT,
				"DRS: %d%% (%s) | CAS: %s | VRAM: %s | RD Cap: %s",
				Math.round(resolution.scale() * 100.0D), resolution.reason(),
				cas.enabled() ? (casActive ? String.format(Locale.ROOT, "active (%.2f)", cas.sharpnessFor(resolution.scale())) : "standby") : "off",
				vram.known() ? String.format(Locale.ROOT, "%.0f%% (%d/%d MB)", vram.usedPercent(), vram.usedKb() / 1024L, vram.totalKb() / 1024L) : "n/a",
				eviction.renderDistanceCap() > 0 ? eviction.renderDistanceCap() + " chunks" : "none"));
		lines.add(String.format(Locale.ROOT,
				"Bottleneck: %s (cpu %.1fms, %s %.1fms) | Profile: %s | CPU Throttle: L%d (ent %.0f%%, part %.0f%%, chunk %.0f%%)",
				bottleneck.tag(), bottleneck.cpuMs(),
				bottleneck.gpuTimerActive() ? "gpu" : "wait", bottleneck.gpuMs(),
				activity.profile().label(),
				cpuThrottle.level(),
				cpuThrottle.entityDistanceScale() * 100.0D,
				cpuThrottle.particleScale() * 100.0D,
				cpuThrottle.chunkBudgetScale() * 100.0D));
		lines.add(String.format(Locale.ROOT,
				"CPU: %s | Governor: %s (%s) | GC: %s [%s]",
				binder.note(), governor.mode(), governor.boosted() ? "boosted" : "calm",
				gc.collector(), gs.modeNote()));
		lines.add(String.format(Locale.ROOT,
				"Memory: OldGen %.0f%% (%d/%d MB) | Heap %.0f%% | Alloc %.0f MB/s | Pauses %d (worst %.0fms) | Hitches %d",
				gs.oldGenPercent(), gs.oldGenUsedMb(), gs.oldGenMaxMb(),
				gs.heapPercent(), gs.allocationRateMbPerSec(),
				gs.observedPauses(), gs.worstPauseMs(), stutters.totalHitches()));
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

	/** Detailed memory & GC report printed by {@code /hydrogen memory}. */
	public List<String> memoryLines() {
		GcStats gs = gc.stats();
		List<String> lines = new ArrayList<>();
		lines.add("=== Hydrogen Memory & GC Telemetry ===");
		lines.add("Collector: " + gc.collector() + " | Mode: " + gs.modeNote());
		lines.add(String.format(Locale.ROOT,
				"Post-GC Old Gen: %.1f%% (%d / %d MB) | Trigger threshold: %.0f%%",
				gs.oldGenPercent(), gs.oldGenUsedMb(), gs.oldGenMaxMb(), budget.gcHeapTriggerPercent()));
		lines.add(String.format(Locale.ROOT,
				"Live Total Heap: %.1f%% | Estimated Alloc Rate: %.0f MB/s",
				gs.heapPercent(), gs.allocationRateMbPerSec()));
		lines.add(String.format(Locale.ROOT,
				"Observed Pauses: %d (mean %.1fms, worst %.1fms, during combat %d)",
				gs.observedPauses(), gs.meanPauseMs(), gs.worstPauseMs(), gs.pausesDuringAction()));
		lines.add(String.format(Locale.ROOT,
				"Hydrogen Sweeps: %d (last pause %.1fms, reclaimed %d MB)",
				gs.scheduledSweeps(), gs.lastTriggeredPauseMs(), gs.reclaimedMb()));

		if (!gc.environment().explicitGcSafe()) {
			String reason = gc.environment().reportingOnlyReason();

			if (!reason.isEmpty()) {
				lines.add("Note: " + reason);
			}
		}

		return lines;
	}

	/** Recent frame hitches and root-cause attribution for {@code /hydrogen stutters}. */
	public List<String> stutterLines() {
		List<String> lines = new ArrayList<>();
		long total = stutters.totalHitches();
		lines.add(String.format(Locale.ROOT,
				"=== Hydrogen Stutter Profiler (threshold >= %.1fms | total %d | worst %.1fms) ===",
				budget.stutterThresholdMs(), total, stutters.worstHitchMs()));

		if (total == 0L) {
			lines.add("No frame hitches recorded above threshold in this session.");
			return lines;
		}

		StringBuilder summary = new StringBuilder("Causes: ");
		boolean first = true;

		for (var entry : stutters.breakdown().entrySet()) {
			if (!first) {
				summary.append(", ");
			}

			first = false;
			summary.append(entry.getKey().label()).append('=').append(entry.getValue());
		}

		lines.add(summary.toString());
		long now = System.currentTimeMillis();

		for (StutterTracker.Event e : stutters.recent(8)) {
			lines.add(e.format(now));
		}

		return lines;
	}

	/** Captures live JVM diagnostics and tailored Java 25-aware flags for {@code /hydrogen doctor}. */
	public JvmAdvisor.Advice doctorAdvice() {
		JvmAdvisor.JvmSnapshot snap = JvmAdvisor.captureLive(gc.environment(), hardware.cpu());
		return JvmAdvisor.analyze(snap);
	}

	/** Actionable self-diagnostics printed by {@code /hydrogen doctor}. */
	public List<String> doctorLines() {
		return doctorLines(doctorAdvice());
	}

	public List<String> doctorLines(JvmAdvisor.Advice advice) {
		List<String> lines = new ArrayList<>();
		lines.add("=== Hydrogen Doctor ===");
		lines.add(advice.summaryLine());
		lines.addAll(advice.diagnostics());

		GcStats gs = gc.stats();
		int issues = advice.issueCount();

		if (gs.worstPauseMs() >= 100.0D) {
			issues++;
			lines.add(String.format(Locale.ROOT,
					"[WARN] Observed a %.0fms GC pause (Old Gen currently %.0f%%). Check heap flags and mods.",
					gs.worstPauseMs(), gs.oldGenPercent()));
		}

		if (compat.sodium() && !compat.backend().isGl()) {
			lines.add("[INFO] Non-GL backend (" + compat.backend().name() + ") active; framebuffer DRS paused.");
		}

		if (compat.ignoreConflictGuard()) {
			lines.add("[WARN] compat.ignoreConflictGuard=true is active; overlapping mod guards are bypassed.");
		}

		if (calibrator.active()) {
			lines.add("[INFO] Calibration in progress (" + calibrator.phase().name().toLowerCase(Locale.ROOT)
					+ "). Run /hydrogen benchmark reset if you changed graphics settings.");
		}

		StutterTracker.Cause top = stutters.topCause();

		if (top != null && stutters.totalHitches() >= 3L) {
			issues++;
			lines.add("[INFO] Most common hitch cause: " + top.label() + " (" + stutters.totalHitches()
					+ " hitches, worst " + String.format(Locale.ROOT, "%.1fms", stutters.worstHitchMs()) + ").");
		}

		if (issues == 0) {
			lines.add("[OK] No configuration hazards or recurring stutter sources detected.");
		}

		lines.add("Recommended JVM flags: " + advice.recommendedFlags());
		return lines;
	}

	/** Builds an anonymized Markdown bug report ready for clipboard/file export. */
	public String buildBugReport(BugReportBuilder.Context ctx) {
		JvmAdvisor.JvmSnapshot snap = JvmAdvisor.captureLive(gc.environment(), hardware.cpu());
		return BugReportBuilder.build(this, ctx, snap);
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

	public BaselineStore baselineStore() {
		return baselineStore;
	}

	public StutterTracker stutters() {
		return stutters;
	}

	public CompatState compat() {
		return compat;
	}

	public FrameTimeline timeline() {
		return timeline;
	}

	public BottleneckDetector bottleneck() {
		return bottleneck;
	}

	public CpuThrottleController cpuThrottle() {
		return cpuThrottle;
	}

	public ActivityProfileTracker activity() {
		return activity;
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
