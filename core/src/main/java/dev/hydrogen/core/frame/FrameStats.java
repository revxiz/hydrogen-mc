package dev.hydrogen.core.frame;

/** Immutable view of the frame timeline, safe to hand to other threads. */
public record FrameStats(
		double lastMs,
		double smoothedMs,
		double p50Ms,
		double p95Ms,
		double p99Ms,
		double stallRatio,
		int samples) {

	public static final FrameStats EMPTY = new FrameStats(0, 0, 0, 0, 0, 0, 0);

	public boolean usable() {
		return samples >= 32;
	}

	/** Smoothed average FPS derived from the exponential moving average frametime. */
	public double avgFps() {
		return smoothedMs > 0.0D ? 1000.0D / smoothedMs : 0.0D;
	}

	/** 1% low FPS (derived from the 99th-percentile frametime). */
	public double onePercentLowFps() {
		return p99Ms > 0.0D ? 1000.0D / p99Ms : 0.0D;
	}

	/**
	 * Frame pacing smoothness score from 0 to 100 based on how close p95 stays
	 * to p50 and how rarely frames stall.
	 */
	public int pacingScore() {
		if (!usable() || p95Ms <= 0.0D || p50Ms <= 0.0D) {
			return 100;
		}

		double consistency = Math.min(1.0D, p50Ms / p95Ms);
		double stallPenalty = Math.min(1.0D, stallRatio * 1.5D);
		double raw = (consistency * 0.7D + (1.0D - stallPenalty) * 0.3D) * 100.0D;
		return (int) Math.max(0L, Math.min(100L, Math.round(raw)));
	}
}
