package dev.hydrogen.mc.mixin;

import dev.hydrogen.core.Hydrogen;
import dev.hydrogen.core.compat.Feature;
import net.minecraft.client.server.IntegratedServer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

/**
 * Applies Hydrogen's adaptive simulation distance cap on the integrated server
 * while keeping visual render distance and saved {@code options.txt} untouched.
 *
 * Verified identical bytecode across 1.20.1 through 26.3:
 * ordinal 0 is {@code Math.max(2, options.renderDistance().get())},
 * ordinal 1 is {@code Math.max(2, options.simulationDistance().get())}.
 */
@Mixin(IntegratedServer.class)
public abstract class DynamicSimDistanceMixin {
	@Redirect(
			method = "tickServer(Ljava/util/function/BooleanSupplier;)V",
			at = @At(value = "INVOKE", target = "Ljava/lang/Math;max(II)I", ordinal = 1),
			require = 0)
	private int hydrogen$clampSimulationDistance(int minVanilla, int userDistance) {
		int base = Math.max(minVanilla, userDistance);
		Hydrogen h = Hydrogen.get();

		if (h == null || !h.enabled() || !h.compat().allowed(Feature.DYNAMIC_SIM_DISTANCE)) {
			return base;
		}

		return Math.max(minVanilla, h.simulation().effectiveDistance(base));
	}
}
