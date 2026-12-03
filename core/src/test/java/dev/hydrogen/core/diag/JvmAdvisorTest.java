package dev.hydrogen.core.diag;

import dev.hydrogen.core.gc.GcPolicy;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class JvmAdvisorTest {
	@Test
	void java25RecommendsCompactObjectHeadersAsProductFlagWithoutExperimentalUnlock() {
		JvmAdvisor.JvmSnapshot snap = new JvmAdvisor.JvmSnapshot(
				25, "25.0.1", GcPolicy.CollectorKind.G1,
				2048L, 4096L, 6, 12,
				List.of("-Xms2G", "-Xmx4G", "-XX:+UseG1GC"),
				false, false, false, false);

		JvmAdvisor.Advice advice = JvmAdvisor.analyze(snap);

		assertTrue(advice.recommendedFlags().contains("-XX:+UseCompactObjectHeaders"));
		assertFalse(advice.recommendedFlags().contains("-XX:+UnlockExperimentalVMOptions"),
				"Java 25+ must NOT emit -XX:+UnlockExperimentalVMOptions for compact object headers");
		assertTrue(advice.recommendedFlags().contains("-Xms4G -Xmx4G"));
		assertTrue(advice.recommendedFlags().contains("-XX:+ExplicitGCInvokesConcurrent"));
		assertTrue(advice.diagnostics().stream().anyMatch(s -> s.contains("does not match -Xmx")));
		assertTrue(advice.diagnostics().stream().anyMatch(s -> s.contains("ExplicitGCInvokesConcurrent")));
		assertTrue(advice.diagnostics().stream().anyMatch(s -> s.contains("standard product flag")));
	}

	@Test
	void java24DoesNotEmitProductCompactObjectHeadersAndRemovesZGenerational() {
		JvmAdvisor.JvmSnapshot snap = new JvmAdvisor.JvmSnapshot(
				24, "24.0.2", GcPolicy.CollectorKind.ZGC,
				6144L, 6144L, 8, 16,
				List.of("-Xms6G", "-Xmx6G", "-XX:+UseZGC", "-XX:+ZGenerational"),
				false, false, true, false);

		JvmAdvisor.Advice advice = JvmAdvisor.analyze(snap);

		assertFalse(advice.recommendedFlags().contains("-XX:+UseCompactObjectHeaders"),
				"Java 24 should not blindly emit experimental compact headers in default flags");
		assertFalse(advice.recommendedFlags().contains("-XX:+ZGenerational"),
				"Java 24+ must not emit removed/obsolete -XX:+ZGenerational");
		assertTrue(advice.recommendedFlags().contains("-XX:+UseZGC"));
		assertTrue(advice.diagnostics().stream().anyMatch(s -> s.contains("ZGenerational") && s.contains("obsolete")));
	}

	@Test
	void java21ZgcRecommendsZGenerationalWithoutCompactHeaders() {
		JvmAdvisor.JvmSnapshot snap = new JvmAdvisor.JvmSnapshot(
				21, "21.0.5", GcPolicy.CollectorKind.ZGC,
				4096L, 4096L, 4, 8,
				List.of("-Xms4G", "-Xmx4G", "-XX:+UseZGC"),
				false, false, true, false);

		JvmAdvisor.Advice advice = JvmAdvisor.analyze(snap);

		assertTrue(advice.recommendedFlags().contains("-XX:+ZGenerational"));
		assertFalse(advice.recommendedFlags().contains("UseCompactObjectHeaders"));
		assertTrue(advice.diagnostics().stream().anyMatch(s -> s.contains("-XX:+ZGenerational")));
	}

	@Test
	void flagsParallelGcAndRemovedLegacyFlagsAndParsesMemoryUnits() {
		assertEquals(4096L, JvmAdvisor.parseMemoryFlagMb(List.of("-Xmx4G"), "-Xmx"));
		assertEquals(6144L, JvmAdvisor.parseMemoryFlagMb(List.of("-Xms6144m"), "-Xms"));
		assertEquals(512L, JvmAdvisor.parseMemoryFlagMb(List.of("-Xms524288k"), "-Xms"));
		assertEquals(-1L, JvmAdvisor.parseMemoryFlagMb(List.of("-XX:+UseG1GC"), "-Xms"));

		JvmAdvisor.JvmSnapshot snap = new JvmAdvisor.JvmSnapshot(
				17, "17.0.10", GcPolicy.CollectorKind.PARALLEL,
				1024L, 1024L, 4, 8,
				List.of("-Xms1G", "-Xmx1G", "-XX:+UseParallelGC", "-XX:+UseBiasedLocking"),
				false, false, false, false);

		JvmAdvisor.Advice advice = JvmAdvisor.analyze(snap);
		assertTrue(advice.issueCount() >= 3);
		assertTrue(advice.diagnostics().stream().anyMatch(s -> s.contains("Parallel GC")));
		assertTrue(advice.diagnostics().stream().anyMatch(s -> s.contains("removed legacy")));
		assertFalse(advice.recommendedFlags().contains("UseCompactObjectHeaders"));
	}
}
