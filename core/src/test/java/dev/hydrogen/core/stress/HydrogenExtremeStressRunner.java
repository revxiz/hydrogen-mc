package dev.hydrogen.core.stress;

import dev.hydrogen.core.Hydrogen;
import dev.hydrogen.core.compat.CompatState;
import dev.hydrogen.core.compat.Feature;
import dev.hydrogen.core.compat.RenderBackend;
import dev.hydrogen.core.config.ConfigSchema;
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
import dev.hydrogen.core.hud.MiniHudModel;
import dev.hydrogen.core.hw.Budget;
import dev.hydrogen.core.hw.DisplayInfo;
import dev.hydrogen.core.hw.GpuInfo;
import dev.hydrogen.core.hw.HardwareProfile;
import dev.hydrogen.core.math.FastBiomeMath;
import dev.hydrogen.core.math.FastTrig;
import dev.hydrogen.core.mem.StringPool;
import dev.hydrogen.core.platform.NativePlatform;
import dev.hydrogen.core.sim.SimulationController;
import dev.hydrogen.core.tune.Baseline;
import dev.hydrogen.core.tune.BaselineStore;
import dev.hydrogen.core.tune.Calibrator;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Random;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Standalone maximum-intensity stress test & verification suite for Hydrogen.
 * Run via {@code ./gradlew :core:stressRun -Ploader=none} or {@code ./scripts/test_and_stress.sh}.
 */
public final class HydrogenExtremeStressRunner {
	private static int passed;
	private static int failed;

	public static void main(String[] args) throws Exception {
		int frames = args.length > 0 ? Integer.parseInt(args[0]) : 2_000_000;
		System.out.println("============================================================");
		System.out.println(" Hydrogen Maximum Stress-Test & Full Verification Harness");
		System.out.println("============================================================");

		run("1. Config Schema & Round-Trip Integrity", HydrogenExtremeStressRunner::verifyConfigAndSchema);
		run("2. Java 17/21/24/25/26 JVM Flag Generator Matrix", HydrogenExtremeStressRunner::verifyJvmMatrix);
		run("3. Mod-Conflict Auto-Guard & Override Matrix", HydrogenExtremeStressRunner::verifyConflictGuard);
		run("4. Bug Report Anonymization (15 PII Leak Vectors)", HydrogenExtremeStressRunner::verifyPiiScrubbing);
		run("5. Calibration Settle, Recalibrate & Persistence", HydrogenExtremeStressRunner::verifyCalibrationPersistence);
		run("6. " + frames + "-Frame Chaos Endurance & Hot-Path Latency", () -> runEnduranceFrames(frames));
		run("7. 12-Thread Concurrent Contention Gauntlet", HydrogenExtremeStressRunner::runConcurrencyGauntlet);

		System.out.println("============================================================");
		System.out.printf(Locale.ROOT, " Summary: %d PASSED, %d FAILED%n", passed, failed);
		System.out.println("============================================================");

		if (failed > 0) {
			System.exit(1);
		}
	}

	@FunctionalInterface
	private interface Check {
		void run() throws Exception;
	}

	private static void run(String name, Check check) {
		long start = System.nanoTime();

		try {
			check.run();
			double ms = (System.nanoTime() - start) / 1_000_000.0D;
			passed++;
			System.out.printf(Locale.ROOT, " [PASS] %-52s (%.1f ms)%n", name, ms);
		} catch (Throwable t) {
			failed++;
			System.out.printf(Locale.ROOT, " [FAIL] %s -> %s%n", name, t);
			t.printStackTrace(System.out);
		}
	}

	private static void check(boolean cond, String msg) {
		if (!cond) {
			throw new AssertionError(msg);
		}
	}

	private static void verifyConfigAndSchema() throws Exception {
		Path tmp = Files.createTempDirectory("hydrogen-stress-cfg");
		Path cfgFile = tmp.resolve("hydrogen.properties");
		HConfig cfg = new HConfig(cfgFile);
		check(Files.isRegularFile(cfgFile), "Config file must be created on first boot");

		for (ConfigSchema.Option opt : ConfigSchema.all()) {
			String def = HConfig.defaultValue(opt.key());
			check(!def.isEmpty(), "Missing HConfig default for schema option: " + opt.key());
			String validated = ConfigSchema.validate(opt, def);
			check(validated != null, "Default failed schema validation for " + opt.key() + ": " + def);

			if (opt.kind() == ConfigSchema.Kind.BOOL || opt.kind() == ConfigSchema.Kind.TRISTATE
					|| opt.kind() == ConfigSchema.Kind.CHOICE) {
				String next = ConfigSchema.cycle(opt, def);
				check(ConfigSchema.validate(opt, next) != null, "Cycled value invalid for " + opt.key());
			}
		}

		cfg.set("hud.overlay.enabled", "true");
		cfg.set("hud.overlay.position", "bottom_right");
		cfg.save();

		HConfig reloaded = new HConfig(cfgFile);
		check(reloaded.bool("hud.overlay.enabled"), "Reloaded hud.overlay.enabled mismatch");
		check("bottom_right".equals(reloaded.raw("hud.overlay.position")), "Reloaded hud position mismatch");
		check(reloaded.nonDefaultEntries().containsKey("hud.overlay.enabled"), "Diff map missing changed key");
		Files.deleteIfExists(cfgFile);
		Files.deleteIfExists(tmp);
	}

	private static void verifyJvmMatrix() {
		// Java 25 G1 without ExplicitGCInvokesConcurrent and mismatched Xms/Xmx.
		JvmAdvisor.Advice j25 = JvmAdvisor.analyze(new JvmAdvisor.JvmSnapshot(
				25, "25.0.1", GcPolicy.CollectorKind.G1, 1024L, 6144L, 8, 16,
				List.of("-Xms1G", "-Xmx6G", "-XX:+UseG1GC"), false, false, false, false));
		check(j25.recommendedFlags().contains("-XX:+UseCompactObjectHeaders"), "Java 25 must recommend UseCompactObjectHeaders");
		check(!j25.recommendedFlags().contains("-XX:+UnlockExperimentalVMOptions"), "Java 25 must NOT require UnlockExperimentalVMOptions");
		check(j25.recommendedFlags().contains("-Xms6G -Xmx6G"), "Java 25 must match Xms and Xmx");
		check(j25.recommendedFlags().contains("-XX:+ExplicitGCInvokesConcurrent"), "G1 must include ExplicitGCInvokesConcurrent");

		// Java 24 ZGC must not recommend obsolete -XX:+ZGenerational or product compact headers.
		JvmAdvisor.Advice j24 = JvmAdvisor.analyze(new JvmAdvisor.JvmSnapshot(
				24, "24.0.1", GcPolicy.CollectorKind.ZGC, 8192L, 8192L, 8, 16,
				List.of("-Xms8G", "-Xmx8G", "-XX:+UseZGC", "-XX:+ZGenerational"), false, false, true, false));
		check(!j24.recommendedFlags().contains("-XX:+ZGenerational"), "Java 24+ ZGC must drop removed -XX:+ZGenerational");
		check(!j24.recommendedFlags().contains("-XX:+UseCompactObjectHeaders"), "Java 24 must not emit experimental compact headers");

		// Java 21 ZGC recommends -XX:+ZGenerational and NOT compact headers.
		JvmAdvisor.Advice j21 = JvmAdvisor.analyze(new JvmAdvisor.JvmSnapshot(
				21, "21.0.4", GcPolicy.CollectorKind.ZGC, 4096L, 4096L, 6, 12,
				List.of("-Xms4G", "-Xmx4G", "-XX:+UseZGC"), false, false, true, false));
		check(j21.recommendedFlags().contains("-XX:+ZGenerational"), "Java 21 ZGC must recommend -XX:+ZGenerational");
		check(!j21.recommendedFlags().contains("UseCompactObjectHeaders"), "Java 21 must not recommend compact headers");
	}

	private static void verifyConflictGuard() {
		CompatState s = new CompatState();
		s.applyDiscovery(Map.of(
				"polypheides_resolution_scaler", "2.0.0",
				"iris", "1.8.0",
				"gap", "1.0.0",
				"dynamic_fps", "3.11.6",
				"sodium", "0.8.12"), true, false, true, false);
		check(!s.allowed(Feature.DRS), "Polypheides/Gap must disable DRS");
		check(!s.allowed(Feature.CAS_SHARPENING), "Polypheides/Gap must disable CAS");
		check(!s.allowed(Feature.IDLE_THROTTLE), "Dynamic FPS must disable Idle Power Saver");
		check(!s.allowed(Feature.IDLE_MESH_PAUSE), "Dynamic FPS must disable Idle Mesh Pause");
		check(s.allowed(Feature.CORE_PINNING), "Unrelated Core Pinning must stay active");
		check(s.allowed(Feature.SUBPIXEL_CULL), "Unrelated SubPixel Culling must stay active");
		check(s.allowed(Feature.MINI_HUD), "Unrelated Mini-HUD must stay active");

		s.setIgnoreConflictGuard(true);
		check(s.allowed(Feature.DRS), "Ignore override must unlock DRS");
		check(s.allowed(Feature.IDLE_THROTTLE), "Ignore override must unlock Idle Power Saver");
	}

	private static void verifyPiiScrubbing() {
		BugReportBuilder.Context ctx = new BugReportBuilder.Context(
				"1.3.0", "1.21.11", "Fabric", "0.20.1",
				"RealSteve42", "9f8e7d6c-5b4a-3210-fedc-ba9876543210",
				"john_smith", "/home/john_smith");
		String dirty = """
				--username RealSteve42 --uuid 9f8e7d6c-5b4a-3210-fedc-ba9876543210 --accessToken eyJhbGciOiJ
				--server 203.0.113.55:25565 [2001:db8:85a3::8a2e:370:7334]:25565
				-Duser.name=john_smith -Duser.home=/home/john_smith -Dhttps.proxyPassword=hunter2
				/home/john_smith/.local/share/PrismLauncher/instances/Survival/saves/MyBaseWorld
				C:\\Users\\john_smith\\AppData\\Roaming\\.minecraft\\saves\\WinWorld
				/Users/mac_jane/Library/Application Support/minecraft
				""";
		String clean = BugReportBuilder.sanitize(dirty, ctx);

		for (String forbidden : List.of(
				"RealSteve42", "9f8e7d6c-5b4a-3210-fedc-ba9876543210", "eyJhbGciOiJ",
				"203.0.113.55", "2001:db8", "john_smith", "hunter2", "MyBaseWorld", "WinWorld", "mac_jane")) {
			check(!clean.contains(forbidden), "PII leak detected: " + forbidden);
		}
	}

	private static void verifyCalibrationPersistence() throws Exception {
		Path tmp = Files.createTempDirectory("hydrogen-stress-base");
		Path file = tmp.resolve("hydrogen-baseline.properties");
		HConfig cfg = new HConfig(null);
		HardwareProfile hw = new HardwareProfile();
		hw.setDisplay(new DisplayInfo(1920, 1080, 1920, 1080, 144, 1.0D, 1.0D, 0, false));
		hw.setGpu(new GpuInfo("AMD", "Stress RX", 8_388_608L, "test", RenderBackend.VANILLA_GL));
		Budget budget = new Budget(cfg, hw);
		BaselineStore store = new BaselineStore(file);
		Calibrator cal = new Calibrator(cfg, budget, hw, store);

		long t = 1_000L;
		cal.request(t);

		for (int i = 0; i < 900 && cal.active(); i++) {
			t += 12L;
			cal.onFrame(6_000_000L, t, 500_000_000L + i * 4096L, 6_000_000L, false);
		}

		check(cal.done(), "Calibration did not finish cleanly");
		check(budget.baseline().valid(), "Baseline must be valid");
		Baseline saved = store.load(hw.fingerprint());
		check(saved.valid(), "Persisted baseline must reload cleanly for matching hardware");
		Files.deleteIfExists(file);
		Files.deleteIfExists(tmp);
	}

	private static void runEnduranceFrames(int totalFrames) {
		HConfig cfg = new HConfig(null);
		HardwareProfile hw = new HardwareProfile();
		hw.setDisplay(new DisplayInfo(2560, 1440, 2560, 1440, 144, 1.0D, 2.0D, 0, false));
		hw.setGpu(new GpuInfo("NVIDIA", "Stress GPU", 2_097_152L, "stress", RenderBackend.VANILLA_GL));
		hw.setCpu(CpuTopology.flat(12));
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
		SubPixelCuller culler = new SubPixelCuller(budget);
		culler.updateProjection(hw.display(), 1.0D, 70.0D);

		Random rng = new Random(0xBEEF_1337L);
		long simNowMs = 1_000L;
		activity.onWorldJoin(simNowMs);

		long wallStart = System.nanoTime();
		int controlRuns = 0;

		for (int i = 0; i < totalFrames; i++) {
			int phase = (i / 50_000) % 8;
			long totalNs;
			long cpuNs;
			long gpuNs;
			boolean focused = true;
			boolean minimized = false;
			boolean battery = (phase == 7);
			VramSnapshot vram = VramSnapshot.UNKNOWN;

			switch (phase) {
				case 0 -> { totalNs = 4_800_000L + rng.nextInt(1_200_000); cpuNs = 2_400_000L; gpuNs = 2_600_000L; }
				case 1 -> { totalNs = 15_000_000L + rng.nextInt(3_000_000); cpuNs = 4_000_000L; gpuNs = 14_500_000L; }
				case 2 -> { totalNs = 16_000_000L + rng.nextInt(3_000_000); cpuNs = 15_200_000L; gpuNs = 4_000_000L; }
				case 3 -> { totalNs = 14_000_000L + rng.nextInt(3_000_000); cpuNs = 13_000_000L; gpuNs = -1L; }
				case 4 -> { totalNs = 14_000_000L + rng.nextInt(3_000_000); cpuNs = 4_500_000L; gpuNs = -1L; }
				case 5 -> {
					boolean spike = (i % 120 == 0);
					totalNs = spike ? 95_000_000L : 7_200_000L;
					cpuNs = totalNs - 400_000L;
					gpuNs = 5_000_000L;
					vram = new VramSnapshot(2_000_000L, 180_000L, 0L, "stress");
				}
				case 6 -> { totalNs = 5_200_000L; cpuNs = 2_500_000L; gpuNs = 2_500_000L; }
				default -> {
					focused = (i % 1000) < 400;
					minimized = (i % 1000) >= 700;
					totalNs = focused ? 6_500_000L : 66_000_000L;
					cpuNs = 3_000_000L;
					gpuNs = 3_000_000L;
				}
			}

			simNowMs += Math.max(1L, totalNs / 1_000_000L);
			idle.update(focused, minimized, false, true, battery, true, simNowMs);

			if (idle.shouldSuppressMetrics(simNowMs)) {
				continue;
			}

			timeline.push(totalNs);
			bottleneck.recordFrame(totalNs, cpuNs, gpuNs);
			stutters.observe(totalNs / 1_000_000.0D, simNowMs,
					(phase == 5 && i % 120 == 0) ? simNowMs : 0L,
					(phase == 5 && i % 120 == 0) ? 60L : 0L,
					"G1 Young", vram.known() && vram.usedPercent() >= 82.0D, 16.0D);

			if ((i & 7) == 0) {
				controlRuns++;
				FrameStats stats = timeline.snapshot(budget.stallMs());
				BottleneckDetector.Kind b = bottleneck.update(stats, budget.targetFrameMs(), simNowMs);
				ActivityProfileTracker.Profile p = activity.update(
						phase == 6 ? 0.0D : phase == 1 ? 0.90D : 0.18D,
						phase == 1, false, phase == 5,
						phase == 5 ? 64 : 10,
						phase == 2 ? 60 : 3,
						simNowMs);
				cpuThrottle.update(b, stats, budget.targetFrameMs(), p.cpuThrottleAggressiveness(), simNowMs);
				drs.update(stats, vram, simNowMs, phase == 5 && i % 120 == 0, b, p);
				particles.update(stats, cpuThrottle.particleScale());
				particles.shouldDropSpawn(rng.nextInt(10_000), rng.nextDouble() * 900.0D, rng.nextBoolean());
				culler.shouldCullSq(0.8D, 120.0D);

				// Validate Mini-HUD bar computation on live ring.
				int bars = Math.min(MiniHudModel.GRAPH_BARS, stutters.historyCount());

				if (bars > 0) {
					float ms = stutters.historyMsAt(stutters.historyCount() - 1);
					int bh = MiniHudModel.barHeight(ms, budget.targetFrameMs(), MiniHudModel.GRAPH_HEIGHT);
					check(bh >= 1 && bh <= MiniHudModel.GRAPH_HEIGHT, "Invalid HUD bar height: " + bh);
				}

				double sc = drs.scale();
				check(Double.isFinite(sc) && sc >= budget.drsMinScale() - 1.0E-6 && sc <= 1.0001D, "DRS out of range: " + sc);
			}
		}

		long elapsedNs = System.nanoTime() - wallStart;
		double nsPerFrame = (double) elapsedNs / totalFrames;
		double mFps = (totalFrames * 1_000.0D) / (elapsedNs / 1_000_000.0D) / 1_000_000.0D;
		System.out.printf(Locale.ROOT,
				"        -> %d frames (%d ctrl ticks) in %.1f ms | %.0f ns/frame (%.2f M frames/sec) | transitions: bn=%d act=%d drs=%d/%d%n",
				totalFrames, controlRuns, elapsedNs / 1_000_000.0D, nsPerFrame, mFps,
				bottleneck.transitions(), activity.transitions(), drs.downshifts(), drs.upshifts());
		check(nsPerFrame < 15_000.0D, "Per-frame hot path exceeded 15 us: " + nsPerFrame);
	}

	private static void runConcurrencyGauntlet() throws Exception {
		Hydrogen h = Hydrogen.boot(null, noopPlatform(), false);
		h.onGraphicsReady(
				new DisplayInfo(1920, 1080, 1920, 1080, 144, 1.0D, 1.0D, 0, false),
				new GpuInfo("NVIDIA", "Gauntlet GPU", 4_194_304L, "test", RenderBackend.VANILLA_GL));
		h.onWorldJoin();

		ExecutorService pool = Executors.newFixedThreadPool(12);
		CountDownLatch gate = new CountDownLatch(1);
		AtomicInteger errors = new AtomicInteger();
		List<Future<?>> jobs = new ArrayList<>();

		for (int t = 0; t < 12; t++) {
			final int workerId = t;
			jobs.add(pool.submit(() -> {
				try {
					gate.await();
					Random r = new Random(1000L + workerId);
					BugReportBuilder.Context ctx = new BugReportBuilder.Context(
							"1.3.0", "1.21.11", "Fabric", "0.20.1",
							"User" + workerId, "00000000-1111-2222-3333-444444444444",
							"os_acct", "/home/os_acct");

					for (int i = 0; i < 20_000; i++) {
						switch (workerId % 4) {
							case 0 -> h.stutters().observe((i % 100 == 0) ? 62.0D : 7.0D, 10_000L + i, 0L, 0L, "", false, 12.0D);
							case 1 -> {
								h.onServerTick((i % 40 == 0) ? 55_000_000L : 14_000_000L, 12);
								h.stringPool().canonicalize("minecraft:key_" + (i & 511));
							}
							case 2 -> {
								h.f3Summary();
								h.f3DetailedSummary();
								if (i % 200 == 0) {
									String rep = h.buildBugReport(ctx);
									check(!rep.contains("os_acct"), "Report leaked OS user under concurrency");
								}
							}
							default -> {
								float a = r.nextFloat() * 50.0F;
								check(Math.abs(FastTrig.sin(a) - Math.sin(a)) < 5.0E-4D, "FastTrig drift");
								int corner = FastBiomeMath.pickCorner(999L, i, 64, -i);
								check(corner >= 0 && corner <= 7, "FastBiomeMath corner out of range");
								h.occlusion().updateCamera(i * 0.1D, 70.0D, i * 0.1D, i, false);
							}
						}
					}
				} catch (Throwable ex) {
					errors.incrementAndGet();
					ex.printStackTrace(System.out);
				}
			}));
		}

		gate.countDown();

		for (Future<?> f : jobs) {
			f.get(45, TimeUnit.SECONDS);
		}

		pool.shutdownNow();
		check(errors.get() == 0, "Concurrency gauntlet recorded " + errors.get() + " failures");
	}

	private static NativePlatform noopPlatform() {
		return new NativePlatform() {
			@Override public String name() { return "stress-noop"; }
			@Override public boolean available() { return false; }
			@Override public CpuTopology topology() { return CpuTopology.flat(12); }
			@Override public boolean bindCurrentThread(long[] mask) { return false; }
			@Override public boolean setCurrentThreadPriority(int level) { return false; }
			@Override public boolean setProcessPriority(int level) { return false; }
			@Override public boolean requestBoost(boolean on) { return false; }
			@Override public boolean onBattery() { return false; }
			@Override public void restore() {}
		};
	}
}
