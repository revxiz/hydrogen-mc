package dev.hydrogen.core.gpu;

import dev.hydrogen.core.config.HConfig;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class CasPolicyTest {
	@Test
	void nativeScaleBypassesSharpening() {
		CasPolicy cas = new CasPolicy(new HConfig(null));
		assertEquals(0.0F, cas.sharpnessFor(1.0D), 1.0E-6F);
	}

	@Test
	void downscaleRampsSharpnessSmoothly() {
		CasPolicy cas = new CasPolicy(new HConfig(null));
		float mild = cas.sharpnessFor(0.92D);
		float deep = cas.sharpnessFor(0.70D);

		assertTrue(mild > 0.15F && mild < deep);
		assertTrue(deep >= 0.70F && deep <= 0.90F);
		assertTrue(CasPolicy.peakWeight(deep) < CasPolicy.peakWeight(mild));
	}

	@Test
	void userCanPinOrDisableCas() {
		HConfig cfg = new HConfig(null);
		cfg.set("drs.cas.sharpness", "0.55");
		CasPolicy cas = new CasPolicy(cfg);
		assertEquals(0.55F, cas.sharpnessFor(0.80D), 1.0E-5F);

		cfg.set("drs.cas.enabled", "false");
		assertEquals(0.0F, cas.sharpnessFor(0.80D), 1.0E-6F);
	}
}
