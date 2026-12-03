package dev.hydrogen.core.diag;

import dev.hydrogen.core.Hydrogen;
import dev.hydrogen.core.compat.RenderBackend;
import dev.hydrogen.core.gc.GcPolicy;
import dev.hydrogen.core.hw.DisplayInfo;
import dev.hydrogen.core.hw.GpuInfo;
import dev.hydrogen.core.platform.NativePlatform;
import dev.hydrogen.core.cpu.CpuTopology;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class BugReportBuilderTest {
	@Test
	void scrubsAllPersonalDataFromReportAndJvmFlags() {
		BugReportBuilder.Context ctx = new BugReportBuilder.Context(
				"1.3.0",
				"1.21.11",
				"Fabric",
				"0.20.1",
				"SecretPlayer99",
				"12345678-1234-5678-9abc-def012345678",
				"alice_dev",
				"/home/alice_dev");

		String raw = "User SecretPlayer99 (12345678-1234-5678-9abc-def012345678) at "
				+ "/home/alice_dev/.local/share/PrismLauncher/instances/MyPack/saves/MyPrivateWorld "
				+ "C:\\Users\\alice_dev\\AppData\\Roaming\\.minecraft "
				+ "/Users/bob_mac/Library/Application Support/minecraft "
				+ "connecting to 192.168.1.42:25565 and [2001:db8::1]:25565 "
				+ "--username SecretPlayer99 --accessToken super_secret_token_xyz "
				+ "-Duser.name=alice_dev -Duser.home=/home/alice_dev";

		String cleaned = BugReportBuilder.sanitize(raw, ctx);

		assertFalse(cleaned.contains("SecretPlayer99"), "Minecraft username must be scrubbed");
		assertFalse(cleaned.contains("12345678-1234-5678-9abc-def012345678"), "UUID must be scrubbed");
		assertFalse(cleaned.contains("alice_dev"), "OS username must be scrubbed");
		assertFalse(cleaned.contains("bob_mac"), "macOS username must be scrubbed");
		assertFalse(cleaned.contains("192.168.1.42"), "IPv4 address must be scrubbed");
		assertFalse(cleaned.contains("2001:db8::1"), "IPv6 address must be scrubbed");
		assertFalse(cleaned.contains("MyPrivateWorld"), "World save name must be scrubbed");
		assertFalse(cleaned.contains("super_secret_token_xyz"), "Access token must be scrubbed");
		assertTrue(cleaned.contains("~"), "Home directories must be collapsed to ~");
	}

	@Test
	void reportIncludesMetadataConfigDiffsGuardStatusAndStutters() {
		Hydrogen h = Hydrogen.boot(null, stubPlatform(), false);
		h.onGraphicsReady(
				new DisplayInfo(2560, 1440, 2560, 1440, 144, 1.0D, 2.0D, 0, false),
				new GpuInfo("NVIDIA", "RTX Test GPU", 8_388_608L, "test", RenderBackend.VANILLA_GL));
		h.compat().applyDiscovery(Map.of("dynamic_fps", "3.9.0", "polypheides", "1.0.0"),
				false, false, false, false);
		h.config().override("hud.overlay.enabled", "true");
		h.stutters().observe(85.0D, System.currentTimeMillis(), 0L, 0L, "", false, 12.0D);

		BugReportBuilder.Context ctx = new BugReportBuilder.Context(
				"1.3.0", "26.3", "Fabric", "0.20.1",
				"PlayerOne", "aaaaaaaa-bbbb-cccc-dddd-eeeeeeeeeeee",
				"testuser", "/home/testuser");
		JvmAdvisor.JvmSnapshot jvm = new JvmAdvisor.JvmSnapshot(
				25, "25.0.1", GcPolicy.CollectorKind.G1, 4096L, 4096L, 8, 16,
				List.of("-Xms4G", "-Xmx4G", "-XX:+UseCompactObjectHeaders", "-Duser.home=/home/testuser",
						"-javaagent:/home/testuser/agent.jar", "-DsecretToken=abc123"),
				true, false, true, false);

		String report = BugReportBuilder.build(h, ctx, jvm);

		assertTrue(report.contains("## Hydrogen Bug Report"));
		assertTrue(report.contains("| Minecraft | `26.3` |"));
		assertTrue(report.contains("-XX:+UseCompactObjectHeaders"));
		assertTrue(report.contains("hud.overlay.enabled=true"));
		assertTrue(report.contains("Mod-Conflict Auto-Guard"));
		assertTrue(report.contains("polypheides"));
		assertTrue(report.contains("dynamic_fps"));
		assertTrue(report.contains("85.0 ms"));
		assertFalse(report.contains("testuser"));
		assertFalse(report.contains("PlayerOne"));
		assertFalse(report.contains("abc123"));
		assertTrue(report.contains("~/agent.jar"));
		h.config().clearOverride("hud.overlay.enabled");
	}

	private static NativePlatform stubPlatform() {
		return new NativePlatform() {
			@Override public String name() { return "test"; }
			@Override public boolean available() { return false; }
			@Override public CpuTopology topology() { return CpuTopology.flat(8); }
			@Override public boolean bindCurrentThread(long[] mask) { return false; }
			@Override public boolean setCurrentThreadPriority(int level) { return false; }
			@Override public boolean setProcessPriority(int level) { return false; }
			@Override public boolean requestBoost(boolean on) { return false; }
			@Override public boolean onBattery() { return false; }
			@Override public void restore() {}
		};
	}
}
