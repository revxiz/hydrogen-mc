package dev.hydrogen.mc.mixin;

import dev.hydrogen.core.Hydrogen;
import dev.hydrogen.core.compat.Feature;
import net.minecraft.client.Minecraft;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Caps FPS when minimized, unfocused, or paused on 1.20.x and 1.21.1. */
@Mixin(Minecraft.class)
public abstract class IdleFpsMixin {
	@Inject(method = "getFramerateLimit()I", at = @At("RETURN"), cancellable = true)
	private void hydrogen$clampIdleFps(CallbackInfoReturnable<Integer> cir) {
		Hydrogen h = Hydrogen.get();

		if (h == null || !h.enabled() || !h.compat().allowed(Feature.IDLE_THROTTLE)) {
			return;
		}

		int current = cir.getReturnValueI();
		int clamped = h.idle().clampLimit(current);

		if (clamped != current) {
			cir.setReturnValue(clamped);
		}
	}
}
