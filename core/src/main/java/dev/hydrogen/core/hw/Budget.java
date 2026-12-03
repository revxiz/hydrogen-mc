package dev.hydrogen.core.hw;

import dev.hydrogen.core.config.HConfig;
import dev.hydrogen.core.cpu.CpuTopology;
import dev.hydrogen.core.hud.MiniHudModel;
import dev.hydrogen.core.tune.Baseline;

/**
 * Every threshold Hydrogen acts on, derived from probed hardware and the
 * calibration baseline. Nothing here is a fixed constant tied to one machine:
 * the frame target comes from the panel, VRAM limits from the driver, pixel
 * limits from the framebuffer and DPI, and GC limits from measured churn.
 *
 * A user value in the config replaces the derived one for that key alone.
 */
public final class Budget {
	private final HConfig config;
	private final HardwareProfile hw;

	private volatile Baseline baseline = Baseline.NONE;
	private volatile Tuning tuning = Tuning.OFF;

	public Budget(HConfig config, HardwareProfile hw) {
		this.config = config;
		this.hw = hw;
	}

	public void setBaseline(Baseline baseline) {
		this.baseline = baseline == null ? Baseline.NONE : baseline;
		refresh();
	}

	/** Snapshot read by per-object hooks. Never null. */
	public Tuning tuning() {
		return tuning;
	}

	/** Re-resolves the hook snapshot. Cheap enough to call at the control rate. */
	public Tuning refresh() {
		double subPixelMin = subPixelMinDistance();
		double particleMin = config.number("particle.minCullDistance", Math.max(12.0D, subPixelMin * 0.5D));
		double audioDistance = config.number("audio.cullDistance", Math.max(16.0D, subPixelMin * 1.5D));
		double occlusionMin = clamp(config.fixed("cull.occlusion.minDistance"), 2.0D, 64.0D);
		double shadowMax = shadowMaxDistance();

		Tuning t = new Tuning(
				config.bool("enabled"),
				config.bool("cull.subpixel.enabled"),
				subPixelThreshold(),
				subPixelMin,
				config.bool("cull.blockEntities.enabled"),
				config.bool("cull.occlusion.enabled"),
				occlusionMin * occlusionMin,
				config.bool("cull.leaves.enabled"),
				config.bool("cull.leaves.sameTypeOnly"),
				config.bool("cull.shadows.enabled"),
				shadowMax * shadowMax,
				config.bool("particle.cullPhysics"),
				config.bool("particle.cullBehindOnly"),
				particleMin * particleMin,
				config.bool("particle.cullRender"),
				config.bool("world.animateTick.enabled"),
				config.bool("audio.enabled"),
				Math.max(16, (int) config.fixed("audio.poolSize")),
				clamp(config.fixed("audio.pressureAt"), 0.05D, 1.0D),
				audioDistance * audioDistance,
				config.bool("chunk.cone.enabled"),
				Math.cos(Math.toRadians(coneDegrees() * 0.5D)),
				conePenalty(),
				config.bool("chunk.cone.deferBehind"),
				coneDeferFrameMs(),
				config.bool("math.fastBiome"),
				config.bool("math.fastTrig"),
				config.bool("mem.dedupStrings"),
				config.bool("ai.throttle.enabled"),
				Math.max(16.0D, config.fixed("ai.throttle.distance")),
				Math.max(2, (int) config.fixed("ai.throttle.interval")),
				config.bool("hopper.throttle.enabled"),
				Math.max(2, (int) config.fixed("hopper.throttle.interval")),
				config.bool("hud.f3.enabled"),
				config.bool("hud.f3.detailed"),
				config.bool("hud.overlay.enabled"),
				MiniHudModel.Position.parse(config.raw("hud.overlay.position")),
				config.raw("hud.overlay.keybind").toLowerCase(java.util.Locale.ROOT),
				targetFrameMs());

		tuning = t;
		return t;
	}

	public Baseline baseline() {
		return baseline;
	}

	// ---------------------------------------------------------------- frame

	/**
	 * Frame time the tuner aims at.
	 *
	 * Normally the panel's own rate. When calibration shows the machine cannot
	 * hold that even with scaling at its floor, the target steps down through
	 * refresh divisors (144 to 72 to 48) and settles on the fastest one it can
	 * actually keep. Chasing an impossible number would just pin the governor on
	 * and park resolution at the floor for no gain.
	 */
	public double targetFrameMs() {
		if (!config.isAuto("target.frameTimeMs")) {
			return config.number("target.frameTimeMs", hw.display().targetFrameMs());
		}

		double panel = hw.display().targetFrameMs();

		if (!baseline.valid()) {
			return panel;
		}

		double reachable = reachableMs();

		if (reachable <= panel) {
			return panel;
		}

		for (int divisor = 2; divisor <= 4; divisor++) {
			if (reachable <= panel * divisor) {
				return panel * divisor;
			}
		}

		return panel * 4.0D;
	}

	/** Active integer divisor (1 = native refresh, 2 = half refresh, etc.). */
	public int refreshDivisor() {
		double panel = hw.display().targetFrameMs();

		if (panel <= 0.1D) {
			return 1;
		}

		return Math.max(1, (int) Math.round(targetFrameMs() / panel));
	}

	/**
	 * Best frame time the machine could plausibly reach. GPU cost tracks pixel
	 * count, so scaling to the floor buys back roughly scale^1.5 once the CPU
	 * side is accounted for.
	 */
	private double reachableMs() {
		double p95 = baseline.p95Ms();

		if (!config.bool("drs.enabled")) {
			return p95;
		}

		return p95 * Math.pow(drsMinScale(), 1.5D);
	}

	/**
	 * Multiplier applied to the target before a frame counts as a stall.
	 * A machine with noisy frame pacing gets more slack, so the governor does not
	 * chase normal variance.
	 */
	public double toleranceFactor() {
		double derived = 1.15D;

		if (baseline.valid()) {
			double relJitter = baseline.jitterMs() / Math.max(0.5D, baseline.p50Ms());
			derived = 1.05D + Math.min(0.30D, relJitter * 1.5D);
		}

		return config.number("target.toleranceFactor", derived);
	}

	/**
	 * Frame time resolution scaling works against.
	 *
	 * Deliberately tighter than the governor's stall threshold: jitter slack
	 * belongs to power decisions, not to picture quality. Widening this too would
	 * double-discount the target and leave scaling asleep on a machine that needs
	 * it.
	 */
	public double drsBudgetMs() {
		return targetFrameMs() * 1.05D;
	}

	/** Frame time above which the governor asks for peak clocks. */
	public double stallMs() {
		return targetFrameMs() * toleranceFactor();
	}

	/** Frame time below which the governor lets the clocks fall back. */
	public double releaseMs() {
		return targetFrameMs() * Math.max(0.80D, toleranceFactor() - 0.25D);
	}

	/** Fraction of the window allowed to overrun before acting. */
	public double stallRatio() {
		return baseline.valid() && baseline.headroom(targetFrameMs()) < 1.0D ? 0.25D : 0.12D;
	}

	public long governorDwellMs() {
		return (long) config.number("cpu.governor.minDwellMs", targetFrameMs() * 24.0D);
	}

	// ------------------------------------------------------------------ cpu

	/**
	 * How many performance cores the frame path gets. Scales with what is
	 * actually present instead of assuming a desktop part.
	 */
	public int renderCores() {
		CpuTopology topo = hw.cpu();
		int fast = topo.fastPrimaries().size();
		int derived;

		if (fast <= 2) {
			derived = 1;
		} else if (fast <= 4) {
			derived = 2;
		} else if (fast <= 8) {
			derived = 3;
		} else {
			derived = 4;
		}

		return Math.max(1, Math.min(config.integer("cpu.affinity.renderCores", derived), Math.max(1, fast - 1)));
	}

	// ------------------------------------------------------------------- gc

	/**
	 * Heap fill level that makes a sweep worthwhile. Heavy allocators sweep
	 * earlier because they will reach the wall sooner.
	 */
	public double gcHeapTriggerPercent() {
		double derived = 65.0D;

		if (baseline.valid() && baseline.churnMbPerSec() > 0.0D) {
			double heapMb = hw.heapMaxBytes() / 1048576.0D;
			double secondsToFill = heapMb / Math.max(1.0D, baseline.churnMbPerSec());

			// Under 8 s of runway means collections are frequent; get ahead of them.
			derived = secondsToFill < 8.0D ? 52.0D : secondsToFill < 25.0D ? 62.0D : 72.0D;
		}

		return clamp(config.number("gc.heapTriggerPercent", derived), 30.0D, 92.0D);
	}

	public double gcMinIntervalSeconds() {
		double derived = 25.0D;

		if (baseline.valid() && baseline.churnMbPerSec() > 0.0D) {
			double heapMb = hw.heapMaxBytes() / 1048576.0D;
			derived = clamp(heapMb / Math.max(1.0D, baseline.churnMbPerSec()) * 0.5D, 8.0D, 90.0D);
		}

		return clamp(config.number("gc.minIntervalSeconds", derived), 5.0D, 300.0D);
	}

	// ------------------------------------------------------------------ drs

	/** User floor is authoritative; auto-tuning never dips below it. */
	public double drsMinScale() {
		return clamp(config.fixed("drs.minScale"), 0.40D, 1.0D);
	}

	public double drsMaxScale() {
		return clamp(config.fixed("drs.maxScale"), drsMinScale(), 1.0D);
	}

	/**
	 * Step size in scale units. Large framebuffers can afford finer steps because
	 * each step still frees a lot of pixels.
	 */
	public double drsStep() {
		long px = hw.display().pixels();
		double derived = px >= 7_000_000L ? 0.025D : px >= 3_500_000L ? 0.04D : 0.06D;
		return clamp(config.number("drs.step", derived), 0.01D, 0.25D);
	}

	/**
	 * VRAM fill level that starts pulling resolution down. Small cards react
	 * earlier because the fall off a full card is much steeper.
	 */
	public double drsVramHighPercent() {
		GpuInfo gpu = hw.gpu();
		double derived = gpu.tightVram() ? 82.0D : gpu.roomyVram() ? 92.0D : 88.0D;
		return clamp(config.number("drs.vramHighPercent", derived), 50.0D, 99.0D);
	}

	// ----------------------------------------------------------------- vram

	public double vramEvictPercent() {
		GpuInfo gpu = hw.gpu();
		double derived = gpu.tightVram() ? 85.0D : gpu.roomyVram() ? 94.0D : 90.0D;
		return clamp(config.number("vram.evictAtPercent", derived), 55.0D, 99.0D);
	}

	public double vramReleaseTargetPercent() {
		double margin = hw.gpu().tightVram() ? 10.0D : 6.0D;
		return clamp(config.number("vram.releaseTargetPercent", vramEvictPercent() - margin),
				40.0D, vramEvictPercent());
	}

	public double vramTextureIdleSeconds() {
		double derived = hw.gpu().tightVram() ? 25.0D : 60.0D;
		return clamp(config.number("vram.textureIdleSeconds", derived), 5.0D, 600.0D);
	}

	// --------------------------------------------------------------- culling

	/**
	 * Minimum on-screen size worth drawing, in framebuffer pixels.
	 *
	 * The test runs in physical pixels, so a HiDPI panel needs a proportionally
	 * larger figure to represent the same perceived size. Anything below one
	 * physical pixel cannot alter the image.
	 */
	public double subPixelThreshold() {
		DisplayInfo d = hw.display();
		double derived = Math.max(1.0D, d.contentScale());
		return clamp(config.number("cull.subpixel.minPixels", derived), 0.25D, 8.0D);
	}

	/** Never cull anything nearer than this, in blocks. */
	public double subPixelMinDistance() {
		double derived = Math.max(16.0D, hw.renderDistanceChunks() * 16.0D * 0.25D);
		return clamp(config.number("cull.subpixel.minDistance", derived), 4.0D, 512.0D);
	}

	/** Entity drop-shadow cutoff distance in blocks. */
	public double shadowMaxDistance() {
		double derived = hw.gpu().tightVram() ? 28.0D : hw.display().highResolution() ? 48.0D : 36.0D;
		return clamp(config.number("cull.shadows.maxDistance", derived), 12.0D, 128.0D);
	}

	// ---------------------------------------------------------------- chunks

	/**
	 * How hard sections outside the sight cone are pushed back. More worker
	 * threads and shorter view distances mean the queue drains fast enough that a
	 * gentler penalty already keeps the cone ahead.
	 */
	public double conePenalty() {
		int workers = Math.max(1, hw.cpu().backgroundPool().size());
		int rd = hw.renderDistanceChunks();
		double derived = rd >= 24 ? 8.0D : rd >= 16 ? 6.0D : 4.0D;
		derived /= workers >= 8 ? 1.6D : workers >= 4 ? 1.2D : 1.0D;
		return clamp(config.number("chunk.cone.behindPenalty", derived), 1.0D, 20.0D);
	}

	public double coneDegrees() {
		return clamp(config.fixed("chunk.cone.degrees"), 15.0D, 360.0D);
	}

	/** Frame time above which work behind the player is postponed. */
	public double coneDeferFrameMs() {
		return stallMs();
	}

	// ------------------------------------------------------------ diagnostics

	/** Minimum single-frame duration in ms counted as a stutter/hitch. */
	public double stutterThresholdMs() {
		double derived = Math.max(35.0D, targetFrameMs() * 2.5D);
		return clamp(config.number("diagnostics.stutterLog.thresholdMs", derived), 15.0D, 500.0D);
	}

	// ----------------------------------------------------------------- misc

	public String describe() {
		return String.format(
				"target %.2fms stall %.2fms | drs %.2f-%.2f step %.3f | vram evict %.0f%% | subpixel %.2fpx | cone %.1fx",
				targetFrameMs(), stallMs(), drsMinScale(), drsMaxScale(), drsStep(),
				vramEvictPercent(), subPixelThreshold(), conePenalty());
	}

	private static double clamp(double v, double lo, double hi) {
		return v < lo ? lo : Math.min(v, hi);
	}
}
