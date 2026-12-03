package dev.hydrogen.core.tune;

import dev.hydrogen.core.HLog;
import dev.hydrogen.core.config.HConfig;
import dev.hydrogen.core.hw.Budget;
import dev.hydrogen.core.hw.HardwareProfile;

import java.util.Arrays;

/**
 * Silent benchmark that learns the machine's true warmed-up frametime baseline.
 *
 * To avoid tuning against cold-start JIT compilation and initial chunk-load
 * bursts:
 * <ol>
 *   <li>Waits through a minimum {@code WARMUP} discard period.</li>
 *   <li>Enters {@code SETTLING} and monitors a sliding 60-frame window until
 *       frametime variance drops below {@code calibration.settleCv} and the
 *       median is no longer sharply falling (bounded by
 *       {@code calibration.maxSettleSeconds}).</li>
 *   <li>Samples {@code calibration.seconds} of settled gameplay frames.</li>
 *   <li>Schedules one automatic silent post-warmup recalibration pass after
 *       {@code calibration.recalibrateAfterSeconds} of active play to capture
 *       full C2 JIT warm-up improvements.</li>
 *   <li>Persists the best measured baseline per hardware/display fingerprint
 *       across sessions in {@code config/hydrogen-baseline.properties}, with
 *       explicit reset support.</li>
 * </ol>
 */
public final class Calibrator {
	public enum Phase {
		IDLE,
		WARMUP,
		SETTLING,
		SAMPLING,
		DONE
	}

	private static final int MAX_SAMPLES = 4096;
	private static final int SETTLE_WINDOW = 60;

	private final HConfig config;
	private final Budget budget;
	private final HardwareProfile hardware;
	private final BaselineStore store;

	private Phase phase = Phase.IDLE;
	private long phaseStartMs;
	private long lastFrameMs;
	private final double[] samples = new double[MAX_SAMPLES];
	private int sampleCount;

	// Sliding settle-detection window (ms).
	private final double[] settleRing = new double[SETTLE_WINDOW];
	private int settleCursor;
	private int settleFilled;
	private boolean settledCleanly;

	// Post-warmup automatic recalibration tracking.
	private boolean recalibrationPending;
	private boolean recalibrationDone;
	private boolean currentPassIsRecalibration;
	private boolean forceReplacePersisted;
	private long activePlaySinceDoneMs;
	private long lastActiveTickMs;

	private long heapUsedLast;
	private double heapGrowthMb;
	private long vramFreeAtStartKb;
	private long vramFreeNowKb;
	private int runs;
	private boolean loadedFromDisk;

	public Calibrator(HConfig config, Budget budget) {
		this(config, budget, null, null);
	}

	public Calibrator(HConfig config, Budget budget, HardwareProfile hardware, BaselineStore store) {
		this.config = config;
		this.budget = budget;
		this.hardware = hardware;
		this.store = store;
	}

	/** Loads any persisted baseline matching the current hardware immediately on startup/world join. */
	public boolean loadPersistedIfValid() {
		if (store == null || hardware == null || !config.bool("calibration.persistBaseline")) {
			return false;
		}

		Baseline saved = store.load(hardware.fingerprint());

		if (saved.valid()) {
			if (saved.isBetterThan(budget.baseline())) {
				budget.setBaseline(saved);
			}

			loadedFromDisk = true;
			HLog.once("baseline-loaded",
					"Hydrogen: loaded persisted " + saved.describe(budget.targetFrameMs()));
			return true;
		}

		return false;
	}

	/** Called when a level becomes visible. */
	public void request(long nowMs) {
		if (!config.bool("calibration.enabled")) {
			loadPersistedIfValid();
			phase = Phase.DONE;
			recalibrationPending = false;
			return;
		}

		loadPersistedIfValid();
		startPass(nowMs, false, false);
	}

	/** Clears any saved baseline and runs a clean calibration from scratch. */
	public void resetAndRecalibrate(long nowMs) {
		if (store != null) {
			store.clear();
		}

		loadedFromDisk = false;
		budget.setBaseline(Baseline.NONE);
		recalibrationDone = false;
		recalibrationPending = false;

		if (config.bool("calibration.enabled")) {
			startPass(nowMs, false, true);
		} else {
			phase = Phase.DONE;
		}
	}

	private void startPass(long nowMs, boolean recalibration, boolean replacePersisted) {
		phase = recalibration ? Phase.SETTLING : Phase.WARMUP;
		phaseStartMs = nowMs;
		lastFrameMs = nowMs;
		sampleCount = 0;
		settleCursor = 0;
		settleFilled = 0;
		settledCleanly = false;
		heapGrowthMb = 0.0D;
		heapUsedLast = 0L;
		vramFreeAtStartKb = 0L;
		currentPassIsRecalibration = recalibration;
		forceReplacePersisted = replacePersisted;
		activePlaySinceDoneMs = 0L;
		lastActiveTickMs = nowMs;
	}

	public void onResize(long nowMs) {
		if (config.bool("calibration.recalibrateOnResize") && phase == Phase.DONE) {
			recalibrationDone = false;
			request(nowMs);
		}
	}

	public void abort() {
		if (active()) {
			phase = Phase.IDLE;
		}

		recalibrationPending = false;
		activePlaySinceDoneMs = 0L;
	}

	/** True while adaptive features should hold still for an initial or manual pass. */
	public boolean active() {
		return phase == Phase.WARMUP || phase == Phase.SETTLING || phase == Phase.SAMPLING;
	}

	public boolean done() {
		return phase == Phase.DONE;
	}

	public Phase phase() {
		return phase;
	}

	public boolean isRecalibrating() {
		return active() && currentPassIsRecalibration;
	}

	public boolean settledCleanly() {
		return settledCleanly;
	}

	public boolean recalibrationDone() {
		return recalibrationDone;
	}

	public boolean loadedFromDisk() {
		return loadedFromDisk;
	}

	public double progress() {
		if (!active()) {
			return phase == Phase.DONE ? 1.0D : 0.0D;
		}

		double warmup = Math.max(0.1D, config.fixed("calibration.warmupSeconds"));
		double sample = Math.max(0.5D, config.fixed("calibration.seconds"));
		double settleEst = 2.0D;
		double total = (currentPassIsRecalibration ? 0.0D : warmup) + settleEst + sample;
		double elapsed = Math.max(0.0D, (System.currentTimeMillis() - phaseStartMs) / 1000.0D);

		double offset = switch (phase) {
			case WARMUP -> Math.min(warmup, elapsed);
			case SETTLING -> (currentPassIsRecalibration ? 0.0D : warmup) + Math.min(settleEst, elapsed * 0.5D);
			case SAMPLING -> (currentPassIsRecalibration ? 0.0D : warmup) + settleEst + Math.min(sample, elapsed);
			default -> total;
		};

		return Math.max(0.0D, Math.min(1.0D, offset / Math.max(0.1D, total)));
	}

	public int runs() {
		return runs;
	}

	/**
	 * Called on post-calibration gameplay frames to drive the one-shot automatic
	 * post-warmup recalibration pass after {@code calibration.recalibrateAfterSeconds}
	 * of active unpaused gameplay.
	 *
	 * @return true if a post-warmup recalibration pass was just started
	 */
	public boolean checkAutoRecalibrate(long nowMs, boolean held) {
		if (phase != Phase.DONE || !recalibrationPending || recalibrationDone || !config.bool("calibration.enabled")) {
			return false;
		}

		double delaySec = config.fixed("calibration.recalibrateAfterSeconds");

		if (delaySec <= 0.0D) {
			recalibrationPending = false;
			return false;
		}

		if (lastActiveTickMs == 0L) {
			lastActiveTickMs = nowMs;
			return false;
		}

		long delta = Math.max(0L, Math.min(250L, nowMs - lastActiveTickMs));
		lastActiveTickMs = nowMs;

		if (held) {
			return false;
		}

		activePlaySinceDoneMs += delta;

		if (activePlaySinceDoneMs >= (long) (delaySec * 1000.0D)) {
			recalibrationPending = false;
			HLog.LOG.info("Hydrogen: running silent post-warmup recalibration pass after {}s of play",
					Math.round(delaySec));
			startPass(nowMs, true, false);
			return true;
		}

		return false;
	}

	/**
	 * @param frameNanos    duration of the frame just finished
	 * @param nowMs         current timestamp in milliseconds
	 * @param heapUsedBytes current heap occupancy
	 * @param vramFreeKb    free video memory, 0 when unknown
	 * @param held          a screen covers the world (loading, pause, inventory)
	 */
	public void onFrame(long frameNanos, long nowMs, long heapUsedBytes, long vramFreeKb, boolean held) {
		if (!active()) {
			return;
		}

		long sinceLast = nowMs - lastFrameMs;
		lastFrameMs = nowMs;

		if (held) {
			phaseStartMs += Math.max(0L, sinceLast);
			heapUsedLast = 0L;
			return;
		}

		// Positive heap deltas approximate allocation; negative ones are collections.
		if (heapUsedLast > 0L && heapUsedBytes > heapUsedLast) {
			heapGrowthMb += (heapUsedBytes - heapUsedLast) / 1048576.0D;
		}

		heapUsedLast = heapUsedBytes;
		vramFreeNowKb = vramFreeKb;

		if (vramFreeAtStartKb == 0L) {
			vramFreeAtStartKb = vramFreeKb;
		}

		double frameMs = frameNanos / 1_000_000.0D;
		double elapsed = (nowMs - phaseStartMs) / 1000.0D;

		if (phase == Phase.WARMUP) {
			if (elapsed >= config.fixed("calibration.warmupSeconds")) {
				phase = Phase.SETTLING;
				phaseStartMs = nowMs;
				settleCursor = 0;
				settleFilled = 0;
			}

			return;
		}

		if (phase == Phase.SETTLING) {
			if (frameMs > 0.0D && frameMs < 1_000.0D) {
				settleRing[settleCursor] = frameMs;
				settleCursor = (settleCursor + 1) % SETTLE_WINDOW;

				if (settleFilled < SETTLE_WINDOW) {
					settleFilled++;
				}
			}

			double maxSettle = Math.max(0.0D, config.fixed("calibration.maxSettleSeconds"));
			boolean settled = isWindowSettled();

			if (settled || elapsed >= maxSettle) {
				settledCleanly = settled;
				phase = Phase.SAMPLING;
				phaseStartMs = nowMs;
				heapGrowthMb = 0.0D;
				vramFreeAtStartKb = vramFreeKb;
			}

			return;
		}

		if (sampleCount < MAX_SAMPLES && frameMs > 0.0D && frameMs < 2_000.0D) {
			samples[sampleCount++] = frameMs;
		}

		if (elapsed >= config.fixed("calibration.seconds")) {
			finish(elapsed, nowMs);
		}
	}

	/**
	 * Checks whether the sliding 60-frame window has both low relative variance
	 * (CV <= {@code calibration.settleCv}) and a stable trend (not still dropping
	 * rapidly from JIT compilation or initial chunk meshing).
	 */
	private boolean isWindowSettled() {
		if (settleFilled < SETTLE_WINDOW) {
			return false;
		}

		int half = SETTLE_WINDOW / 2;
		double sumAll = 0.0D;
		double sumFirst = 0.0D;
		double sumSecond = 0.0D;

		// Walk oldest -> newest so first half is older than second half.
		for (int i = 0; i < SETTLE_WINDOW; i++) {
			double v = settleRing[(settleCursor + i) % SETTLE_WINDOW];
			sumAll += v;

			if (i < half) {
				sumFirst += v;
			} else {
				sumSecond += v;
			}
		}

		double mean = sumAll / SETTLE_WINDOW;

		if (mean <= 0.1D) {
			return false;
		}

		double var = 0.0D;

		for (int i = 0; i < SETTLE_WINDOW; i++) {
			double d = settleRing[i] - mean;
			var += d * d;
		}

		double cv = Math.sqrt(var / SETTLE_WINDOW) / mean;
		double maxCv = Math.max(0.05D, Math.min(1.0D, config.fixed("calibration.settleCv")));

		if (cv > maxCv) {
			return false;
		}

		double meanFirst = sumFirst / half;
		double meanSecond = sumSecond / half;

		// If the second half is >12% faster than the first half, JIT/chunks are still warming up.
		return meanFirst <= 0.1D || (meanFirst - meanSecond) / meanFirst <= 0.12D;
	}

	private void finish(double elapsedSeconds, long nowMs) {
		phase = Phase.DONE;
		runs++;
		lastActiveTickMs = nowMs;

		if (currentPassIsRecalibration) {
			recalibrationDone = true;
			recalibrationPending = false;
		} else if (!recalibrationDone && config.fixed("calibration.recalibrateAfterSeconds") > 0.0D) {
			recalibrationPending = true;
			activePlaySinceDoneMs = 0L;
		}

		if (sampleCount < 30) {
			HLog.LOG.info("Hydrogen: calibration collected only {} frames, keeping derived defaults", sampleCount);
			return;
		}

		double[] sorted = Arrays.copyOf(samples, sampleCount);
		Arrays.sort(sorted);

		double mean = 0.0D;

		for (int i = 0; i < sampleCount; i++) {
			mean += sorted[i];
		}

		mean /= sampleCount;

		double variance = 0.0D;

		for (int i = 0; i < sampleCount; i++) {
			double d = sorted[i] - mean;
			variance += d * d;
		}

		double jitter = Math.sqrt(variance / sampleCount);
		double churn = heapGrowthMb / Math.max(0.5D, elapsedSeconds);
		long vramGrowth = vramFreeAtStartKb > 0L && vramFreeNowKb > 0L
				? Math.max(0L, vramFreeAtStartKb - vramFreeNowKb)
				: 0L;

		Baseline measured = new Baseline(
				pick(sorted, 0.50D),
				pick(sorted, 0.95D),
				pick(sorted, 0.99D),
				jitter,
				churn,
				vramGrowth,
				sampleCount);

		Baseline current = budget.baseline();
		Baseline chosen = measured;

		if (!forceReplacePersisted && current.valid() && !measured.isBetterThan(current)) {
			// Keep the cleaner / warmer existing baseline (e.g. from disk or prior pass).
			chosen = current;
			HLog.LOG.info("Hydrogen: {} (kept better baseline p50={}ms p95={}ms)",
					measured.describe(budget.targetFrameMs()),
					String.format("%.2f", current.p50Ms()),
					String.format("%.2f", current.p95Ms()));
		} else {
			budget.setBaseline(measured);
			HLog.LOG.info("Hydrogen: {}{} ({})",
					currentPassIsRecalibration ? "recalibrated " : "",
					measured.describe(budget.targetFrameMs()),
					settledCleanly ? "settled" : "timeout");
			HLog.LOG.info("Hydrogen: tuned to {}", budget.describe());
		}

		if (store != null && hardware != null && config.bool("calibration.persistBaseline") && chosen.valid()) {
			String fp = hardware.fingerprint();
			Baseline onDisk = forceReplacePersisted ? Baseline.NONE : store.load(fp);

			if (!onDisk.valid() || chosen.isBetterThan(onDisk)) {
				store.save(fp, chosen);
			}
		}

		forceReplacePersisted = false;
	}

	private static double pick(double[] sorted, double q) {
		int idx = (int) Math.round(q * (sorted.length - 1));
		return sorted[Math.max(0, Math.min(sorted.length - 1, idx))];
	}
}
