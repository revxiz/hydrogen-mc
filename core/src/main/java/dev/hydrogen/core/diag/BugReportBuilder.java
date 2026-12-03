package dev.hydrogen.core.diag;

import dev.hydrogen.core.Hydrogen;
import dev.hydrogen.core.compat.CompatEntry;
import dev.hydrogen.core.compat.Feature;
import dev.hydrogen.core.config.HConfig;
import dev.hydrogen.core.gc.GcStats;
import dev.hydrogen.core.tune.Baseline;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Builds a compact, anonymized Markdown bug report for {@code /hydrogen report}
 * and the Diagnostics tab export button.
 *
 * Strictly scrubs all personally identifiable data: Minecraft usernames, UUIDs,
 * OS usernames, home directory paths (replaced with {@code ~}), server IP
 * addresses, tokens, and world/save names.
 */
public final class BugReportBuilder {
	public record Context(
			String hydrogenVersion,
			String minecraftVersion,
			String loaderName,
			String loaderVersion,
			String mcUsername,
			String mcUuid,
			String osUsername,
			String userHome) {

		public static Context live(String hydrogenVersion, String minecraftVersion,
				String loaderName, String loaderVersion, String mcUsername, String mcUuid) {
			return new Context(
					orUnknown(hydrogenVersion),
					orUnknown(minecraftVersion),
					orUnknown(loaderName),
					orUnknown(loaderVersion),
					mcUsername == null ? "" : mcUsername,
					mcUuid == null ? "" : mcUuid,
					System.getProperty("user.name", ""),
					System.getProperty("user.home", ""));
		}
	}

	private static final int MAX_STUTTER_EVENTS = 12;

	private static final Pattern LINUX_HOME = Pattern.compile("/home/[^/\\s\"':;,)]+");
	private static final Pattern MAC_HOME = Pattern.compile("/Users/[^/\\s\"':;,)]+");
	private static final Pattern WIN_HOME = Pattern.compile("[A-Za-z]:[\\\\/]Users[\\\\/][^\\\\/\\s\"':;,)]+");
	private static final Pattern UUID_PATTERN = Pattern.compile(
			"\\b[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}\\b");
	private static final Pattern IPV4_PATTERN = Pattern.compile(
			"\\b(?:(?:25[0-5]|2[0-4]\\d|1?\\d?\\d)\\.){3}(?:25[0-5]|2[0-4]\\d|1?\\d?\\d)(?::\\d{1,5})?\\b");
	private static final Pattern IPV6_BRACKET_PATTERN = Pattern.compile(
			"\\[[0-9a-fA-F:]{2,}\\](?::\\d{1,5})?");
	private static final Pattern CLI_SENSITIVE_PAIR = Pattern.compile(
			"(--(?:username|uuid|accessToken|xuid|clientId|server|quickPlaySingleplayer|quickPlayMultiplayer|quickPlayRealms))(?:=|\\s+)(\\S+)");
	private static final Pattern JVM_SENSITIVE_PROP = Pattern.compile(
			"(-D(?:user\\.name|user\\.home|user\\.dir|java\\.io\\.tmpdir|minecraft\\.launcher\\.brand|http\\.proxyUser|http\\.proxyPassword|https\\.proxyUser|https\\.proxyPassword|javax\\.net\\.ssl\\.trustStorePassword)=)(\\S+)");
	private static final Pattern SAVES_WORLD_PATH = Pattern.compile(
			"(saves[/\\\\])([^/\\\\\\s\"']+)");

	private BugReportBuilder() {
	}

	/** Builds the full anonymized Markdown report. */
	public static String build(Hydrogen h, Context ctx, JvmAdvisor.JvmSnapshot jvm) {
		StringBuilder sb = new StringBuilder(2048);
		long now = System.currentTimeMillis();
		GcStats gs = h.gc().stats();
		Baseline base = h.budget().baseline();

		sb.append("## Hydrogen Bug Report\n\n");
		sb.append("| Field | Value |\n");
		sb.append("|---|---|\n");
		sb.append("| Hydrogen | `").append(orUnknown(ctx.hydrogenVersion())).append("` |\n");
		sb.append("| Minecraft | `").append(orUnknown(ctx.minecraftVersion())).append("` |\n");
		sb.append("| Loader | `").append(orUnknown(ctx.loaderName())).append(' ')
				.append(orUnknown(ctx.loaderVersion())).append("` |\n");
		sb.append("| Graphics Backend | `").append(h.compat().backend().name()).append("` |\n");
		sb.append("| GPU | `").append(h.hardware().gpu().describe()).append("` |\n");
		sb.append("| CPU | `").append(h.hardware().cpu().describe()).append("` |\n");
		sb.append("| Display | `").append(h.hardware().display().describe()).append("` |\n");
		sb.append("| Java | `Java ").append(jvm.javaMajor()).append(" (").append(jvm.javaVersion()).append(")` |\n");
		sb.append("| GC | `").append(h.gc().collector()).append(" [").append(gs.modeNote()).append("]` |\n");
		sb.append("| Bottleneck / Profile | `").append(h.bottleneck().kind().name())
				.append("` / `").append(h.activity().profile().name()).append("` |\n\n");

		// Sanitized JVM flags.
		sb.append("### JVM Flags (Sanitized)\n");
		List<String> cleanFlags = sanitizeJvmArgs(jvm.inputArgs(), ctx);

		if (cleanFlags.isEmpty()) {
			sb.append("_(none captured)_\n\n");
		} else {
			sb.append("```text\n");
			sb.append(String.join(" ", cleanFlags)).append('\n');
			sb.append("```\n\n");
		}

		// Config diffs from shipped defaults.
		sb.append("### Active Config Diffs (vs Defaults)\n");
		Map<String, String> diffs = h.config().nonDefaultEntries();

		if (diffs.isEmpty()) {
			sb.append("_(all settings at shipped defaults)_\n\n");
		} else {
			for (Map.Entry<String, String> e : diffs.entrySet()) {
				String key = e.getKey();
				String overrideTag = h.config().hasOverride(key) ? " _(session override)_" : "";
				sb.append("- `").append(key).append('=').append(e.getValue())
						.append("` (default: `").append(HConfig.defaultValue(key)).append("`)")
						.append(overrideTag).append('\n');
			}

			sb.append('\n');
		}

		// Calibration baseline.
		sb.append("### Calibration Baseline\n");

		if (base.valid()) {
			sb.append(String.format(Locale.ROOT,
					"- Live: `p50=%.2fms p95=%.2fms p99=%.2fms jitter=%.2fms churn=%.0fMB/s samples=%d` (%s, phase=%s)\n",
					base.p50Ms(), base.p95Ms(), base.p99Ms(), base.jitterMs(), base.churnMbPerSec(),
					base.samples(), h.calibrator().loadedFromDisk() ? "persisted" : "live",
					h.calibrator().phase().name().toLowerCase(Locale.ROOT)));
		} else {
			sb.append("- Live: `pending` (phase=`")
					.append(h.calibrator().phase().name().toLowerCase(Locale.ROOT)).append("`)\n");
		}

		boolean hasPersisted = h.baselineStore() != null && h.baselineStore().exists();
		sb.append("- Persisted file present: `").append(hasPersisted).append("`\n");
		sb.append(String.format(Locale.ROOT,
				"- Frame pacing: `target=%.2fms p50=%.2fms p95=%.2fms p99=%.2fms 1%%Low=%.0f FPS DRS=%d%%`\n\n",
				h.budget().targetFrameMs(), h.stats().p50Ms(), h.stats().p95Ms(), h.stats().p99Ms(),
				h.stats().onePercentLowFps(), Math.round(h.resolution().scale() * 100.0D)));

		// Mod-conflict auto-guard status.
		sb.append("### Mod-Conflict Auto-Guard\n");
		sb.append("- Guard mode: `")
				.append(h.compat().ignoreConflictGuard() ? "OVERRIDDEN (compat.ignoreConflictGuard=true)" : "ACTIVE")
				.append("` (").append(h.compat().plan().totalModsScanned()).append(" mods scanned)\n");
		Set<Feature> disabled = h.compat().disabledFeatures();

		if (disabled.isEmpty()) {
			sb.append("- Guard-disabled features: _(none)_\n");
		} else {
			for (Feature f : disabled) {
				sb.append("- Disabled `").append(f.name()).append("`: ")
						.append(h.compat().disableReason(f)).append('\n');
			}
		}

		List<CompatEntry> entries = h.compat().allEntries();

		if (!entries.isEmpty()) {
			sb.append("- Detected compatibility entries:\n");

			for (CompatEntry e : entries) {
				sb.append("  - `").append(e.modId()).append("` (").append(e.displayName())
						.append("): ").append(e.status().name()).append('\n');
			}
		}

		sb.append('\n');

		// Last N stutter events.
		sb.append("### Recent Stutter Events (last ").append(MAX_STUTTER_EVENTS).append(")\n");
		List<StutterTracker.Event> events = h.stutters().recent(MAX_STUTTER_EVENTS);

		if (events.isEmpty()) {
			sb.append("_(no hitches above ")
					.append(String.format(Locale.ROOT, "%.1fms", h.budget().stutterThresholdMs()))
					.append(" recorded)_\n");
		} else {
			sb.append(String.format(Locale.ROOT, "Total hitches: `%d` | Worst: `%.1fms` | Threshold: `%.1fms`\n",
					h.stutters().totalHitches(), h.stutters().worstHitchMs(), h.budget().stutterThresholdMs()));

			for (StutterTracker.Event ev : events) {
				sb.append(ev.format(now)).append('\n');
			}
		}

		return sanitize(sb.toString(), ctx);
	}

	/** Sanitizes every JVM input argument, scrubbing paths, agents, tokens, and personal properties. */
	public static List<String> sanitizeJvmArgs(List<String> args, Context ctx) {
		if (args == null || args.isEmpty()) {
			return List.of();
		}

		List<String> out = new ArrayList<>(args.size());

		for (String arg : args) {
			if (arg == null || arg.isEmpty()) {
				continue;
			}

			String lower = arg.toLowerCase(Locale.ROOT);

			if (lower.contains("accesstoken") || lower.contains("password") || lower.contains("secret")
					|| lower.contains("token=")) {
				int eq = arg.indexOf('=');
				out.add(eq > 0 ? arg.substring(0, eq + 1) + "<redacted>" : "<redacted>");
				continue;
			}

			out.add(sanitize(arg, ctx));
		}

		return out;
	}

	/** Strictly scrubs all personally identifiable data from any text snippet. */
	public static String sanitize(String input, Context ctx) {
		if (input == null || input.isEmpty()) {
			return "";
		}

		String s = input;

		// 1. Replace explicit user home path (both separator styles) first so longer paths collapse cleanly to ~.
		if (ctx != null && ctx.userHome() != null && ctx.userHome().length() >= 3) {
			String home = ctx.userHome();
			s = s.replace(home, "~");
			String fwd = home.replace('\\', '/');
			String back = home.replace('/', '\\');
			s = s.replace(fwd, "~");
			s = s.replace(back, "~");
		}

		// 2. Replace generic Linux, macOS, and Windows home directory prefixes.
		s = LINUX_HOME.matcher(s).replaceAll("~");
		s = MAC_HOME.matcher(s).replaceAll("~");
		s = WIN_HOME.matcher(s).replaceAll("~");

		// 3. Scrub CLI auth/server arguments and sensitive JVM system properties.
		s = CLI_SENSITIVE_PAIR.matcher(s).replaceAll("$1=<redacted>");
		s = JVM_SENSITIVE_PROP.matcher(s).replaceAll("$1<redacted>");
		s = SAVES_WORLD_PATH.matcher(s).replaceAll("$1<world>");

		// 4. Scrub UUIDs, IPv4, and IPv6 addresses.
		s = UUID_PATTERN.matcher(s).replaceAll("<uuid>");
		s = IPV4_PATTERN.matcher(s).replaceAll("<ip>");
		s = IPV6_BRACKET_PATTERN.matcher(s).replaceAll("<ip>");

		// 5. Scrub explicit Minecraft username, UUID, and OS username tokens.
		if (ctx != null) {
			s = scrubLiteralToken(s, ctx.mcUuid(), "<uuid>");
			s = scrubLiteralToken(s, ctx.mcUsername(), "<player>");
			s = scrubLiteralToken(s, ctx.osUsername(), "<user>");
		}

		return s;
	}

	private static String scrubLiteralToken(String text, String secret, String replacement) {
		if (secret == null || secret.trim().length() < 3) {
			return text;
		}

		String trimmed = secret.trim();
		Pattern p = Pattern.compile("(?i)(?<![A-Za-z0-9_])" + Pattern.quote(trimmed) + "(?![A-Za-z0-9_])");
		return p.matcher(text).replaceAll(replacement);
	}

	private static String orUnknown(String value) {
		return value == null || value.isEmpty() ? "unknown" : value;
	}
}
