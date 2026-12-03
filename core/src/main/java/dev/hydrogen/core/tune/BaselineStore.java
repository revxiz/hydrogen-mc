package dev.hydrogen.core.tune;

import dev.hydrogen.core.HLog;

import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Properties;

/**
 * Persists the best measured {@link Baseline} across game sessions in
 * {@code config/hydrogen-baseline.properties}, tagged with the hardware,
 * display, and render-distance fingerprint so stale numbers from a different
 * resolution, GPU, or render distance are never reused.
 */
public final class BaselineStore {
	private static final int SCHEMA_VERSION = 1;

	private final Path path;

	public BaselineStore(Path path) {
		this.path = path;
	}

	public Path path() {
		return path;
	}

	public boolean exists() {
		return path != null && Files.isRegularFile(path);
	}

	/**
	 * Loads the stored baseline only if it matches {@code expectedFingerprint}
	 * and parses to a valid {@link Baseline}. Returns {@link Baseline#NONE} otherwise.
	 */
	public Baseline load(String expectedFingerprint) {
		if (path == null || expectedFingerprint == null || expectedFingerprint.isEmpty() || !Files.isRegularFile(path)) {
			return Baseline.NONE;
		}

		Properties p = new Properties();

		try (BufferedReader r = Files.newBufferedReader(path, StandardCharsets.UTF_8)) {
			p.load(r);
		} catch (IOException | IllegalArgumentException e) {
			HLog.warnOnce("baseline-load", "Hydrogen: saved baseline unreadable, will recalibrate", e);
			return Baseline.NONE;
		}

		if (!String.valueOf(SCHEMA_VERSION).equals(p.getProperty("schema"))) {
			return Baseline.NONE;
		}

		if (!expectedFingerprint.equals(p.getProperty("fingerprint"))) {
			return Baseline.NONE;
		}

		try {
			Baseline b = new Baseline(
					Double.parseDouble(p.getProperty("p50Ms", "0")),
					Double.parseDouble(p.getProperty("p95Ms", "0")),
					Double.parseDouble(p.getProperty("p99Ms", "0")),
					Double.parseDouble(p.getProperty("jitterMs", "0")),
					Double.parseDouble(p.getProperty("churnMbPerSec", "0")),
					Long.parseLong(p.getProperty("vramGrowthKb", "0")),
					Integer.parseInt(p.getProperty("samples", "0")));
			return b.valid() ? b : Baseline.NONE;
		} catch (NumberFormatException e) {
			return Baseline.NONE;
		}
	}

	/** Writes the baseline atomically to disk. */
	public void save(String fingerprint, Baseline baseline) {
		if (path == null || fingerprint == null || fingerprint.isEmpty() || baseline == null || !baseline.valid()) {
			return;
		}

		try {
			if (path.getParent() != null) {
				Files.createDirectories(path.getParent());
			}

			Path tmp = path.resolveSibling(path.getFileName() + ".tmp");

			try (BufferedWriter w = Files.newBufferedWriter(tmp, StandardCharsets.UTF_8)) {
				Properties p = new Properties();
				p.setProperty("schema", String.valueOf(SCHEMA_VERSION));
				p.setProperty("fingerprint", fingerprint);
				p.setProperty("p50Ms", String.valueOf(baseline.p50Ms()));
				p.setProperty("p95Ms", String.valueOf(baseline.p95Ms()));
				p.setProperty("p99Ms", String.valueOf(baseline.p99Ms()));
				p.setProperty("jitterMs", String.valueOf(baseline.jitterMs()));
				p.setProperty("churnMbPerSec", String.valueOf(baseline.churnMbPerSec()));
				p.setProperty("vramGrowthKb", String.valueOf(baseline.vramGrowthKb()));
				p.setProperty("samples", String.valueOf(baseline.samples()));
				p.setProperty("savedAtMs", String.valueOf(System.currentTimeMillis()));
				p.store(w, "Hydrogen persisted best calibration baseline (reset via /hydrogen benchmark reset or Config UI)");
			}

			try {
				Files.move(tmp, path, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
			} catch (IOException e) {
				Files.move(tmp, path, StandardCopyOption.REPLACE_EXISTING);
			}
		} catch (IOException e) {
			HLog.warnOnce("baseline-save", "Hydrogen: could not save calibration baseline", e);
		}
	}

	/** Deletes the persisted baseline file, if any. */
	public boolean clear() {
		if (path == null) {
			return false;
		}

		try {
			return Files.deleteIfExists(path);
		} catch (IOException e) {
			HLog.warnOnce("baseline-clear", "Hydrogen: could not delete saved baseline", e);
			return false;
		}
	}
}
