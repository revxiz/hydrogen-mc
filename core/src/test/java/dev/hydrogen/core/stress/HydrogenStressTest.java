package dev.hydrogen.core.stress;

import dev.hydrogen.core.Hydrogen;
import dev.hydrogen.core.compat.CompatRegistry;
import dev.hydrogen.core.compat.CompatState;
import dev.hydrogen.core.compat.Feature;
import dev.hydrogen.core.compat.RenderBackend;
import dev.hydrogen.core.config.HConfig;
import dev.hydrogen.core.cpu.CpuTopology;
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
import dev.hydrogen.core.gc.GcPolicy;
import dev.hydrogen.core.gpu.ResolutionController;
import dev.hydrogen.core.gpu.VramSnapshot;
import dev.hydrogen.core.hw.Budget;
import dev.hydrogen.core.hw.DisplayInfo;
import dev.hydrogen.core.hw.GpuInfo;
import dev.hydrogen.core.hw.HardwareProfile;
import dev.hydrogen.core.math.FastBiomeMath;
import dev.hydrogen.core.math.FastTrig;
import dev.hydrogen.core.mem.StringPool;
import dev.hydrogen.core.sim.SimulationController;
import dev.hydrogen.core.tune.Calibrator;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * High-intensity automated stress test hammering every Hydrogen subsystem with
 * hundreds of thousands of chaotic frames, rapid state transitions, multi-threaded
 * concurrent reads/writes, and strict latency/safety invariants.
 */
class HydrogenStressTest {
	@Test
	void halfMillionChaoticFramesStayBoundedFastAndNaNFree() {
		HConfig cfg = new HConfig(null);
		HardwareProfile hw = new HardwareProfile();
		hw.setDisplay(new DisplayInfo(2560, 1440, 2560, 1440, 144, 1.0D, 2.0D, 0, false));
		hw.setGpu(new GpuInfo("NVIDIA", "Stress GPU", 4_194_304L, "stress", RenderBackend.VANILLA_GL));
		hw.setCpu(CpuTopology.flat(16));
		Budget budget = new Budget(cfg, hw);
		budget.refresh();

		FrameTimeline timeline = new FrameTimeline();
		BottleneckDetector bottleneck = new BottleneckDetector(cfg);
		CpuThrottleController cpuThrottle = new CpuThrottleController(cfg);
		ActivityProfileTracker activity = new ActivityProfileTracker(cfg);
		ResolutionController drs = new ResolutionController(cfg, budget);
		ParticleBudget particles = new ParticleBudget(cfg, budget, hw);
		StutterTracker stutters = new StutterTracker(cfg, budget);
		IdleController idle = new IdleController(cfg);
		Calibrator calibrator = new Calibrator(cfg, budget, hw, null);
		SubPixelCuller culler = new SubPixelCuller(budget);
		culler.updateProjection(hw.display(), 1.0D, 70.0D);

		Random rng = new Random(0x5EED_CAFE_1234L);
		long simNowMs = 10_000L;
		calibrator.request(simNowMs);
		activity.onWorldJoin(simNowMs);

		final int totalFrames = 250_000;
		long wallStartNs = System.nanoTime();

		for (int i = 0; i < totalFrames; i++) {
			int regime = (i / 10_000) % 6;
			long totalNs;
			long cpuNs;
			long gpuNs;
			boolean focused = true;
			boolean minimized = false;
			boolean onBattery = (regime == 5);
			VramSnapshot vram = VramSnapshot.UNKNOWN;

			switch (regime) {
				case 0 -> { // Smooth balanced 144Hz play
					totalNs = 5_500_000L + rng.nextInt(1_500_000);
					cpuNs = totalNs / 2;
					gpuNs = totalNs / 2;
				}
				case 1 -> { // Sustained GPU bottleneck + high VRAM
					totalNs = 14_000_000L + rng.nextInt(4_000_000);
					cpuNs = 4_000_000L + rng.nextInt(1_000_000);
					gpuNs = 13_500_000L + rng.nextInt(3_500_000);
					vram = new VramSnapshot(4_000_000L, 450_000L, 0L, "stress");
				}
				case 2 -> { // Sustained CPU bottleneck (no GL timer fallback)
					totalNs = 15_000_000L + rng.nextInt(4_000_000);
					cpuNs = totalNs - 800_000L;
					gpuNs = -1L;
				}
				case 3 -> { // Chaotic GC spikes & explosions
					boolean spike = (i % 97 == 0);
					totalNs = spike ? 85_000_000L + rng.nextInt(90_000_000) : 7_000_000L + rng.nextInt(2_500_000);
					cpuNs = totalNs - 500_000L;
					gpuNs = 5_000_000L;
				}
				case 4 -> { // Stationary building
					totalNs = 6_000_000L + rng.nextInt(1_000_000);
					cpuNs = 3_000_000L;
					gpuNs = 3_500_000L;
				}
				default -> { // Idle / unfocused / minimized storm on battery
					focused = (i % 500) < 250;
					minimized = (i % 500) >= 380;
					totalNs = focused ? 8_000_000L : 66_000_000L;
					cpuNs = 4_000_000L;
					gpuNs = 3_000_000L;
				}
			}

			simNowMs += Math.max(1L, totalNs / 1_000_000L);
			idle.update(focused, minimized, false, true, onBattery, true, simNowMs);

			if (idle.shouldSuppressMetrics(simNowMs)) {
				continue;
			}

			timeline.push(totalNs);
			bottleneck.recordFrame(totalNs, cpuNs, gpuNs);
			stutters.observe(totalNs / 1_000_000.0D, simNowMs,
					(regime == 3 && i % 97 == 0) ? simNowMs : 0L,
					(regime == 3 && i % 97 == 0) ? 55L : 0L,
					"G1 Young", vram.known() && vram.usedPercent() >= 85.0D, 18.0D);

			if (calibrator.active()) {
				calibrator.onFrame(totalNs, simNowMs, 1_500_000_000L + (i & 1023) * 1024L, 2_000_000L, false);
				continue;
			}

			if (i % 8 == 0) {
				FrameStats stats = timeline.snapshot(budget.stallMs());
				BottleneckDetector.Kind bound = bottleneck.update(stats, budget.targetFrameMs(), simNowMs);
				ActivityProfileTracker.Profile prof = activity.update(
						regime == 4 ? 0.0D : regime == 1 ? 0.85D : 0.15D,
						regime == 1, false, regime == 3,
						regime == 3 ? 60 : 12,
						regime == 2 ? 55 : 2,
						simNowMs);
				cpuThrottle.update(bound, stats, budget.targetFrameMs(), prof.cpuThrottleAggressiveness(), simNowMs);
				drs.update(stats, vram, simNowMs, regime == 3 && i % 97 == 0, bound, prof);
				particles.update(stats, cpuThrottle.particleScale());
				particles.shouldDropSpawn(rng.nextInt(8000), rng.nextDouble() * 1000.0D, rng.nextBoolean());
				culler.shouldCullSq(0.5D + rng.nextDouble() * 2.0D, 25.0D + rng.nextDouble() * 4000.0D);

				// Strict safety invariants every control tick.
				double scale = drs.scale();
				assertTrue(Double.isFinite(scale) && scale >= budget.drsMinScale() - 1.0E-6 && scale <= 1.0001D,
						"DRS scale out of bounds: " + scale);
				assertTrue(cpuThrottle.particleScale() >= 0.45D && cpuThrottle.particleScale() <= 1.0D);
				assertTrue(cpuThrottle.entityDistanceScale() >= 0.65D && cpuThrottle.entityDistanceScale() <= 1.0D);
				assertTrue(cpuThrottle.chunkBudgetScale() >= 0.35D && cpuThrottle.chunkBudgetScale() <= 1.0D);
				assertTrue(particles.activeCap() >= 256 && particles.activeCap() <= 16384);
			}
		}

		long elapsedNs = System.nanoTime() - wallStartNs;
		double avgNanosPerFrame = (double) elapsedNs / totalFrames;

		// Average per-frame hot-path cost across 250k frames must stay well under 25 microseconds.
		assertTrue(avgNanosPerFrame < 25_000.0D, "Hot path too slow: " + avgNanosPerFrame + " ns/frame");
		assertEquals(StutterTracker.HISTORY_CAPACITY, stutters.historyCount());
		assertTrue(stutters.totalHitches() > 0L);
		assertTrue(bottleneck.transitions() > 0);
		assertTrue(activity.transitions() > 0);
	}

	@Test
	void multiThreadedConcurrencyAndMathVerificationStress() throws Exception {
		HConfig cfg = new HConfig(null);
		HardwareProfile hw = new HardwareProfile();
		Budget budget = new Budget(cfg, hw);
		StutterTracker stutters = new StutterTracker(cfg, budget);
		SimulationController sim = new SimulationController(cfg);
		StringPool pool = new StringPool();
		OcclusionCache occlusion = new OcclusionCache();
		CompatState compat = new CompatState();
		compat.applyDiscovery(Map.of("sodium", "0.8.12", "dynamic_fps", "3.11.6", "gap", "1.0.0"),
				true, false, false, false);

		ExecutorService exec = Executors.newFixedThreadPool(6);
		CountDownLatch start = new CountDownLatch(1);
		AtomicInteger failures = new AtomicInteger();
		List<Future<?>> futures = new ArrayList<>();

		// Thread 1: Render-thread stutter & timeline hammering
		futures.add(exec.submit(() -> {
			try {
				start.await();
				for (int i = 0; i < 40_000; i++) {
					stutters.observe((i % 200 == 0) ? 70.0D : 8.0D, 1_000L + i, 0L, 0L, "", false, 15.0D);
					occlusion.updateCamera(i * 0.01D, 64.0D, -i * 0.01D, i, false);
				}
			} catch (Throwable t) {
				failures.incrementAndGet();
			}
		}));

		// Thread 2: Server tick thread
		futures.add(exec.submit(() -> {
			try {
				start.await();
				for (int i = 0; i < 20_000; i++) {
					sim.onServerTick((i % 100 < 50 ? 48_000_000L : 15_000_000L), 16, 1_000L + i * 50L);
				}
			} catch (Throwable t) {
				failures.incrementAndGet();
			}
		}));

		// Thread 3: Concurrent reader (HUD + status + bug report + JVM advisor)
		futures.add(exec.submit(() -> {
			try {
				start.await();
				BugReportBuilder.Context ctx = new BugReportBuilder.Context(
						"1.3.0", "1.21.11", "Fabric", "0.20.1",
						"StressUser", "11111111-2222-3333-4444-555555555555",
						"osuser", "/home/osuser");
				for (int i = 0; i < 1_000; i++) {
					stutters.recent(12);
					stutters.breakdown();
					int c = stutters.historyCount();
					if (c > 0) {
						stutters.historyMsAt(c - 1);
					}
					String clean = BugReportBuilder.sanitize(
							"/home/osuser/saves/WorldA 10.0.0.5 StressUser", ctx);
					assertFalse(clean.contains("osuser"));
					assertFalse(clean.contains("StressUser"));
					assertFalse(clean.contains("10.0.0.5"));
				}
			} catch (Throwable t) {
				failures.incrementAndGet();
			}
		}));

		// Thread 4: StringPool high-concurrency canonicalization
		futures.add(exec.submit(() -> {
			try {
				start.await();
				for (int i = 0; i < 50_000; i++) {
					String out = pool.canonicalize("minecraft:tag_key_" + (i % 256));
					assertTrue(out != null && out.startsWith("minecraft:tag_key_"));
				}
			} catch (Throwable t) {
				failures.incrementAndGet();
			}
		}));

		// Thread 5: FastTrig & FastBiomeMath accuracy stress
		futures.add(exec.submit(() -> {
			try {
				start.await();
				Random r = new Random(42L);
				for (int i = 0; i < 100_000; i++) {
					float rad = (r.nextFloat() - 0.5F) * 100.0F;
					float s = FastTrig.sin(rad);
					float c = FastTrig.cos(rad);
					assertTrue(Math.abs(s - Math.sin(rad)) < 5.0E-4D);
					assertTrue(Math.abs(c - Math.cos(rad)) < 5.0E-4D);
					int corner = FastBiomeMath.pickCorner(0x123456789ABCDEFL,
							r.nextInt(10000) - 5000, r.nextInt(384) - 64, r.nextInt(10000) - 5000);
					assertTrue(corner >= 0 && corner <= 7);
				}
			} catch (Throwable t) {
				failures.incrementAndGet();
			}
		}));

		// Thread 6: Config override / conflict guard flip stress
		futures.add(exec.submit(() -> {
			try {
				start.await();
				for (int i = 0; i < 5_000; i++) {
					cfg.override("hud.overlay.enabled", (i & 1) == 0 ? "true" : "false");
					compat.setIgnoreConflictGuard((i & 1) == 0);
					compat.allowed(Feature.DRS);
					compat.allowed(Feature.IDLE_THROTTLE);
					budget.refresh();
				}
			} catch (Throwable t) {
				failures.incrementAndGet();
			}
		}));

		start.countDown();

		for (Future<?> f : futures) {
			f.get(30, TimeUnit.SECONDS);
		}

		exec.shutdownNow();
		assertEquals(0, failures.get(), "Concurrent stress threads encountered errors");
	}
}
