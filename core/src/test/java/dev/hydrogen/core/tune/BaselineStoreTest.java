package dev.hydrogen.core.tune;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class BaselineStoreTest {
	@Test
	void savesLoadsAndClearsMatchingFingerprint(@TempDir Path dir) {
		Path file = dir.resolve("hydrogen-baseline.properties");
		BaselineStore store = new BaselineStore(file);
		String fp = "cpu=12|gpu=RTX4070|res=2560x1440@144|rd=16";
		Baseline warm = new Baseline(8.1D, 14.6D, 18.2D, 1.3D, 420.0D, 0L, 480);

		store.save(fp, warm);
		assertTrue(store.exists());

		Baseline loaded = store.load(fp);
		assertTrue(loaded.valid());
		assertEquals(8.1D, loaded.p50Ms(), 1.0E-6);
		assertEquals(14.6D, loaded.p95Ms(), 1.0E-6);
		assertEquals(480, loaded.samples());

		// Different display / hardware / render distance fingerprint must be rejected.
		assertFalse(store.load("cpu=12|gpu=RTX4070|res=3840x2160@60|rd=16").valid());

		// Clearing removes the persisted file cleanly.
		assertTrue(store.clear());
		assertFalse(store.exists());
		assertFalse(store.load(fp).valid());
	}
}
