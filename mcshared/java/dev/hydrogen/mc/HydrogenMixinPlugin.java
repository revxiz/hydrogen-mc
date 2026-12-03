package dev.hydrogen.mc;

import dev.hydrogen.core.HLog;
import dev.hydrogen.core.Hydrogen;
import dev.hydrogen.core.compat.CompatEntry;
import dev.hydrogen.core.compat.CompatRegistry;
import dev.hydrogen.core.compat.CompatStatus;
import dev.hydrogen.core.compat.Feature;
import dev.hydrogen.mc.compat.ModProbe;
import dev.hydrogen.mc.loader.LoaderBridge;
import org.objectweb.asm.tree.ClassNode;
import org.spongepowered.asm.mixin.extensibility.IMixinConfigPlugin;
import org.spongepowered.asm.mixin.extensibility.IMixinInfo;
import org.spongepowered.asm.service.MixinService;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.Set;
import java.util.concurrent.ConcurrentLinkedQueue;

/**
 * Proactive compatibility gate executed at class-load time before mixins apply.
 *
 * Every optional optimisation mixin is mapped to a {@link Feature}. Before
 * Mixin transforms a target class, this plugin:
 * <ol>
 *   <li>Evaluates all loaded mods against {@link CompatRegistry}.</li>
 *   <li>Skips any mixin whose feature was stepped aside by an overlapping or
 *       conflicting mod (Sodium, VulkanMod, OptiFine, EntityCulling,
 *       MoreCulling, Dynamic FPS, FerriteCore, Lithium, Distant Horizons, etc.).</li>
 *   <li>Checks target class bytecode availability so an unexpected mod fork or
 *       missing class never crashes startup—only that hook steps aside cleanly.</li>
 * </ol>
 */
public final class HydrogenMixinPlugin implements IMixinConfigPlugin {
	private static final Map<String, Feature> MIXIN_FEATURES = Map.ofEntries(
			Map.entry("GameRendererDrsMixin", Feature.DRS),
			Map.entry("MainTargetAccessor", Feature.DRS),
			Map.entry("SkyRendererTargetMixin", Feature.DRS),
			Map.entry("CompileTaskQueueMixin", Feature.CHUNK_ORDERING),
			Map.entry("SectionTaskQueueMixin", Feature.CHUNK_ORDERING),
			Map.entry("LevelRendererDeferMixin", Feature.CHUNK_DEFERRAL),
			Map.entry("LeavesCullMixin", Feature.LEAF_CULL),
			Map.entry("IdleFpsMixin", Feature.IDLE_THROTTLE),
			Map.entry("ChunkMeshingPauseMixin", Feature.IDLE_MESH_PAUSE),
			Map.entry("ParticleBudgetMixin", Feature.PARTICLE_BUDGET),
			Map.entry("ParticleRenderMixin", Feature.PARTICLE_RENDER_CULL),
			Map.entry("ParticleCullMixin", Feature.PARTICLE_PHYSICS),
			Map.entry("EntityShadowCullMixin", Feature.SHADOW_CULL),
			Map.entry("AnimateTickThrottleMixin", Feature.ANIMATE_TICK_THROTTLE),
			Map.entry("DynamicSimDistanceMixin", Feature.DYNAMIC_SIM_DISTANCE),
			Map.entry("BiomeFastPathMixin", Feature.BIOME_FASTPATH),
			Map.entry("FastTrigMixin", Feature.MATH_FASTPATH),
			Map.entry("NbtStringDedupMixin", Feature.STRING_DEDUP),
			Map.entry("IdentifierDedupMixin", Feature.STRING_DEDUP),
			Map.entry("HopperIdleMixin", Feature.HOPPER_THROTTLE),
			Map.entry("MobAiThrottleMixin", Feature.AI_THROTTLE),
			Map.entry("DebugOverlayMixin", Feature.F3_OVERLAY),
			Map.entry("MiniHudMixin", Feature.MINI_HUD),
			Map.entry("HudKeyMixin", Feature.MINI_HUD),
			Map.entry("ClientCommandMixin", Feature.CLIENT_COMMANDS)
	);

	private record SkippedMixin(Feature feature, String name, String reason) {
	}

	private static final ConcurrentLinkedQueue<SkippedMixin> PENDING_SKIPS = new ConcurrentLinkedQueue<>();

	private CompatRegistry.Plan plan = CompatRegistry.Plan.empty();
	private boolean autoResolve = true;

	/** Replays any pre-boot skipped mixins into CompatState once Hydrogen starts. */
	public static void flushSkippedTo(Hydrogen hydrogen) {
		SkippedMixin skipped;

		while ((skipped = PENDING_SKIPS.poll()) != null) {
			hydrogen.compat().recordMixinSkip(skipped.feature(), skipped.name(), skipped.reason());
		}
	}

	@Override
	public void onLoad(String mixinPackage) {
		autoResolve = readAutoResolveConfig();
		plan = CompatRegistry.evaluate(ModProbe.loadedMods());

		if (!autoResolve) {
			HLog.once("compat-manual", "Hydrogen compat: Mod-Conflict Auto-Guard overridden by config; all mixins left enabled");
			return;
		}

		// Emit one concise startup message summarizing every overlapping module turned off and why.
		var disabled = plan.disabledFeatures();

		if (!disabled.isEmpty()) {
			StringBuilder sb = new StringBuilder("Hydrogen Mod-Conflict Auto-Guard disabled ");
			sb.append(disabled.size()).append(" overlapping module(s): ");
			boolean first = true;

			for (Feature f : disabled) {
				if (!first) {
					sb.append("; ");
				}

				first = false;
				sb.append(f.label()).append(" [").append(plan.reasonFor(f)).append(']');
			}

			sb.append(". Unrelated Hydrogen features stay active.");
			HLog.once("compat-guard-mixin", sb.toString());
		}
	}

	@Override
	public boolean shouldApplyMixin(String targetClassName, String mixinClassName) {
		String simple = mixinClassName.substring(mixinClassName.lastIndexOf('.') + 1);
		Feature feature = MIXIN_FEATURES.get(simple);

		if (autoResolve && feature != null && plan.isDisabled(feature)) {
			return false;
		}

		// Bytecode existence guard for optional mixins: if an invasive mod or future
		// snapshot removed/renamed the target class, skip cleanly instead of crashing.
		if (feature != null && !targetClassExists(targetClassName)) {
			String reason = "target class " + targetClassName + " not found";
			Hydrogen h = Hydrogen.get();

			if (h != null) {
				h.compat().recordMixinSkip(feature, simple, reason);
			} else {
				PENDING_SKIPS.add(new SkippedMixin(feature, simple, reason));
				HLog.once("compat-missing-" + simple, "Hydrogen compat: skipped " + simple + " (" + reason + ")");
			}

			return false;
		}

		return true;
	}

	private static boolean targetClassExists(String targetClassName) {
		try {
			ClassNode node = MixinService.getService().getBytecodeProvider().getClassNode(targetClassName, false);
			return node != null;
		} catch (Throwable t) {
			return false;
		}
	}

	private static boolean readAutoResolveConfig() {
		try {
			Path cfg = LoaderBridge.configDir().resolve("hydrogen.properties");

			if (!Files.isRegularFile(cfg)) {
				return true;
			}

			Properties p = new Properties();

			try (var r = Files.newBufferedReader(cfg)) {
				p.load(r);
			}

			String rawAuto = p.getProperty("compat.autoResolve");
			String rawIgnore = p.getProperty("compat.ignoreConflictGuard");
			boolean autoOn = rawAuto == null || !"false".equalsIgnoreCase(rawAuto.trim().split("\\s+#")[0].trim());
			boolean ignored = rawIgnore != null && "true".equalsIgnoreCase(rawIgnore.trim().split("\\s+#")[0].trim());
			return autoOn && !ignored;
		} catch (Throwable t) {
			return true;
		}
	}

	@Override
	public String getRefMapperConfig() {
		return null;
	}

	@Override
	public void acceptTargets(Set<String> myTargets, Set<String> otherTargets) {
	}

	@Override
	public List<String> getMixins() {
		return null;
	}

	@Override
	public void preApply(String targetClassName, ClassNode targetClass, String mixinClassName, IMixinInfo mixinInfo) {
	}

	@Override
	public void postApply(String targetClassName, ClassNode targetClass, String mixinClassName, IMixinInfo mixinInfo) {
	}
}
