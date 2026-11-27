package dev.hydrogen.mc.mixin;

import com.mojang.blaze3d.platform.FramerateLimitTracker;
import dev.hydrogen.core.Hydrogen;
import dev.hydrogen.core.compat.Feature;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Extends vanilla's FramerateLimitTracker on 1.21.11 and 26.x to also cap FPS
 * on unfocused windowed/borderless windows and static pause menus, never
 * raising any stricter limit vanilla already chose. Stepped aside when Dynamic
 * FPS is installed.
 */
@Mixin(FramerateLimitTracker.class)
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
